package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.SportsAiPredictionProvider
import com.example.data.SportsConfigDoc
import com.example.data.SportsDataRepository
import com.example.data.SportsFeedState
import com.example.data.SportsPredictionDoc
import com.example.data.UserWorkspaceDoc
import com.example.data.VirtualBetDoc
import com.example.data.WorkspaceRepository
import com.example.domain.sports.OddsProviderSource
import com.example.domain.sports.SportCategory
import com.example.domain.sports.SportMatch
import com.example.domain.sports.SportPredictionReport
import com.example.domain.sports.SportsPerformanceCalculator
import com.example.domain.sports.SportsPerformanceSummary
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.TimeZone
import java.util.UUID

data class SportsUiState(
    val selectedSport: SportCategory = SportCategory.FOOTBALL,
    val matches: List<SportMatch> = emptyList(),
    val standingsRows: List<String> = emptyList(),
    val selectedMatch: SportMatch? = null,
    val currentPrediction: SportPredictionReport? = null,
    val isFeedLoading: Boolean = false,
    val isPredicting: Boolean = false,
    val liveAutoRefresh: Boolean = true,
    val feedState: SportsFeedState = SportsFeedState.UNAVAILABLE,
    val feedStatusMessage: String = "Connecting to authorized sports feeds...",
    val oddsApiKeyConfigured: Boolean = false,
    val apiSportsKeyConfigured: Boolean = false,
    val aiErrorMessage: String? = null,
    val bannerMessage: String? = null,
    val isBannerError: Boolean = false
)

class SportsViewModel(
    private val workspaceRepo: WorkspaceRepository,
    private val sportsRepo: SportsDataRepository,
    private val sportsAiProvider: SportsAiPredictionProvider,
    private val currentUserId: String
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        SportsUiState(
            oddsApiKeyConfigured = sportsRepo.configuredOddsApiKey() != null,
            apiSportsKeyConfigured = sportsRepo.configuredApiSportsKey() != null
        )
    )
    val uiState: StateFlow<SportsUiState> = _uiState.asStateFlow()

    private fun <T> Flow<T>.toStreamState(tagName: String, fallback: String): StateFlow<StreamState<T>> =
        this.map<T, StreamState<T>> { StreamState.Success(it) }
            .catch { err ->
                val fsErr = generateSequence(err) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (fsErr == null && err is CancellationException) throw err
                val root = fsErr ?: err
                Log.w(TAG, "$tagName stream error", root)
                emit(StreamState.Error(root.message ?: fallback))
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), StreamState.Loading)

    val sportsConfigState: StateFlow<StreamState<SportsConfigDoc?>> =
        workspaceRepo.observeSportsConfig(currentUserId)
            .toStreamState("sportsConfig", "Failed to load sports settings")

    val predictionsState: StateFlow<StreamState<List<SportsPredictionDoc>>> =
        workspaceRepo.observeSportsPredictions(currentUserId)
            .toStreamState("sportsPredictions", "Failed to load prediction history")

    val virtualBetsState: StateFlow<StreamState<List<VirtualBetDoc>>> =
        workspaceRepo.observeVirtualBets(currentUserId)
            .toStreamState("virtualBets", "Failed to load virtual bets")

    val performanceState: StateFlow<SportsPerformanceSummary> =
        virtualBetsState.map { stream ->
            val list = (stream as? StreamState.Success)?.data.orEmpty()
            SportsPerformanceCalculator.summarize(list)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = SportsPerformanceCalculator.summarize(emptyList())
        )

    private var livePollingJob: Job? = null
    private var feedRefreshJob: Job? = null
    private var predictJob: Job? = null

    init {
        refreshSportsFeed()
    }

    fun selectSport(sport: SportCategory) {
        _uiState.update {
            it.copy(
                selectedSport = sport,
                selectedMatch = null,
                currentPrediction = null
            )
        }
        refreshSportsFeed()
    }

    fun refreshSportsFeed() {
        val sport = _uiState.value.selectedSport
        val cfg = (sportsConfigState.value as? StreamState.Success)?.data
        val providers = cfg?.selectedProviders?.toSet()
            ?.takeIf { it.isNotEmpty() }
            ?: setOf(OddsProviderSource.ESPN_PUBLIC.id, OddsProviderSource.THE_ODDS_API.id)

        livePollingJob?.cancel()
        feedRefreshJob?.cancel()
        feedRefreshJob = viewModelScope.launch {
            _uiState.update { it.copy(isFeedLoading = true) }
            val snap = sportsRepo.fetchMatches(sport, providers)
            val prevSelId = _uiState.value.selectedMatch?.id
            val nextSelected = snap.matches.firstOrNull { it.id == prevSelId } ?: snap.matches.firstOrNull()
            val enriched = if (nextSelected != null) sportsRepo.enrichMatchDetail(nextSelected) else null

            _uiState.update {
                it.copy(
                    matches = snap.matches,
                    standingsRows = snap.standingsRows,
                    selectedMatch = enriched,
                    isFeedLoading = false,
                    feedState = snap.feedState,
                    feedStatusMessage = snap.statusMessage
                )
            }
            if (_uiState.value.liveAutoRefresh) {
                startPollingLoop(sport, providers)
            }
        }
    }

    private fun startPollingLoop(sport: SportCategory, providers: Set<String>) {
        livePollingJob?.cancel()
        livePollingJob = viewModelScope.launch {
            sportsRepo.observeLiveSportsPolling(sport, providers, intervalMs = 25_000L).collect { snap ->
                val curId = _uiState.value.selectedMatch?.id
                val updatedSelected = snap.matches.firstOrNull { it.id == curId }?.let {
                    sportsRepo.enrichMatchDetail(it)
                }
                _uiState.update {
                    it.copy(
                        matches = snap.matches,
                        standingsRows = if (snap.standingsRows.isNotEmpty()) snap.standingsRows else it.standingsRows,
                        selectedMatch = updatedSelected ?: it.selectedMatch,
                        feedState = snap.feedState,
                        feedStatusMessage = snap.statusMessage
                    )
                }
            }
        }
    }

    fun selectMatch(match: SportMatch) {
        viewModelScope.launch {
            _uiState.update { it.copy(selectedMatch = match, currentPrediction = null, aiErrorMessage = null) }
            val enriched = sportsRepo.enrichMatchDetail(match)
            _uiState.update { it.copy(selectedMatch = enriched) }
        }
    }

    fun toggleLiveAutoRefresh() {
        val next = !_uiState.value.liveAutoRefresh
        _uiState.update { it.copy(liveAutoRefresh = next) }
        if (next) refreshSportsFeed() else livePollingJob?.cancel()
    }

    fun runAiPredictionForSelectedMatch() {
        if (_uiState.value.isPredicting) return
        val match = _uiState.value.selectedMatch ?: run {
            showBanner("Select a match first.", isError = true)
            return
        }
        predictJob = viewModelScope.launch {
            _uiState.update { it.copy(isPredicting = true, aiErrorMessage = null) }
            val enriched = sportsRepo.enrichMatchDetail(match)
            val result = sportsAiProvider.generatePrediction(enriched)
            result.onSuccess { report ->
                _uiState.update {
                    it.copy(
                        selectedMatch = enriched,
                        currentPrediction = report,
                        isPredicting = false,
                        aiErrorMessage = null
                    )
                }
                workspaceRepo.saveSportsPrediction(report)
                showBanner(
                    "Sports AI prediction saved (${report.sufficiency.label}, confidence ${report.modelConfidencePct}%).",
                    isError = false
                )
            }.onFailure { err ->
                val errMsg = err.localizedMessage ?: "Sports AI prediction unavailable"
                _uiState.update { it.copy(isPredicting = false, aiErrorMessage = errMsg) }
                showBanner(errMsg, isError = true)
            }
        }
    }

    fun placeVirtualBet(
        workspace: UserWorkspaceDoc?,
        match: SportMatch,
        market: String,
        selectedOutcome: String,
        oddsProvider: String,
        oddsDecimal: Double,
        stakeUsd: Double
    ) {
        if (workspace == null) {
            showBanner("Workspace not initialized yet.", isError = true)
            return
        }
        val cfg = (sportsConfigState.value as? StreamState.Success)?.data
        val existing = (virtualBetsState.value as? StreamState.Success)?.data.orEmpty()
        val pred = _uiState.value.currentPrediction?.takeIf { it.matchId == match.id }
        val predProb = pred?.outcomes?.firstOrNull {
            it.outcomeLabel.equals(selectedOutcome, ignoreCase = true)
        }?.modelProbPct ?: 0.0
        val latestSavedPredId = (predictionsState.value as? StreamState.Success)?.data
            ?.firstOrNull { it.matchId == match.id }?.id.orEmpty()

        val tzId = workspace.timezone.ifBlank { "Asia/Dhaka" }
        val cal = Calendar.getInstance(TimeZone.getTimeZone(tzId)).apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        viewModelScope.launch {
            workspaceRepo.placeVirtualBet(
                workspace = workspace,
                sportsConfig = cfg,
                matchId = match.id,
                matchTitle = match.title,
                sportCode = match.sport.code,
                market = market,
                selectedOutcome = selectedOutcome,
                oddsProvider = oddsProvider,
                oddsDecimal = oddsDecimal,
                stakeUsd = stakeUsd,
                predictedProbPct = predProb,
                predictionId = latestSavedPredId,
                idempotencyKey = "vbet_${UUID.randomUUID().toString().take(12)}",
                existingBets = existing,
                predictionSufficiency = pred?.sufficiency,
                todayStartMs = cal.timeInMillis,
                notes = "Simulated paper bet via ${oddsProvider.ifBlank { "Authorized Feed" }}"
            ).onSuccess {
                showBanner(
                    "Virtual bet placed: $selectedOutcome ($${"%.2f".format(stakeUsd)} @ ${"%.2f".format(oddsDecimal)}).",
                    isError = false
                )
            }.onFailure { err ->
                showBanner(err.message ?: "Risk check rejected virtual bet", isError = true)
            }
        }
    }

    fun settleVirtualBet(workspace: UserWorkspaceDoc?, bet: VirtualBetDoc, outcomeStatus: String) {
        if (workspace == null) return
        viewModelScope.launch {
            workspaceRepo.settleVirtualBet(workspace, bet, outcomeStatus)
                .onSuccess { pnl ->
                    showBanner(
                        "Settled virtual bet ($outcomeStatus): ${if (pnl >= 0) "+" else ""}$${"%.2f".format(pnl)} Virtual USD.",
                        isError = false
                    )
                }
                .onFailure { err ->
                    showBanner(err.localizedMessage ?: "Failed to settle bet", isError = true)
                }
        }
    }

    fun updateProviderAndBankrollConfig(
        selectedProviders: List<String>,
        maxStakeUsd: Double,
        maxOpenBets: Long,
        maxDailyLossUsd: Double
    ) {
        val currentCfg = (sportsConfigState.value as? StreamState.Success)?.data
        viewModelScope.launch {
            workspaceRepo.saveSportsConfig(
                selectedProviders = selectedProviders,
                preferredSports = currentCfg?.preferredSports ?: SportCategory.entries.map { it.code },
                maxBetStakeUsd = maxStakeUsd,
                maxOpenVirtualBets = maxOpenBets,
                maxSportsDailyLossUsd = maxDailyLossUsd,
                liveAutoRefresh = _uiState.value.liveAutoRefresh
            ).onSuccess {
                showBanner("Sports provider & bankroll rules saved.", isError = false)
                refreshSportsFeed()
            }.onFailure { err ->
                showBanner(err.localizedMessage ?: "Failed to save sports settings", isError = true)
            }
        }
    }

    fun clearBanner() {
        _uiState.update { it.copy(bannerMessage = null, isBannerError = false) }
    }

    private fun showBanner(msg: String, isError: Boolean) {
        _uiState.update { it.copy(bannerMessage = msg, isBannerError = isError) }
    }

    override fun onCleared() {
        super.onCleared()
        livePollingJob?.cancel()
        feedRefreshJob?.cancel()
        predictJob?.cancel()
    }

    companion object {
        private const val TAG = "SportsViewModel"
    }
}
