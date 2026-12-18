package com.example.data

import android.util.Log
import com.example.BuildConfig
import com.example.domain.sports.MatchHistoricalContext
import com.example.domain.sports.MatchLifecycleStatus
import com.example.domain.sports.MatchLiveStats
import com.example.domain.sports.OddsProviderSource
import com.example.domain.sports.OddsQuote
import com.example.domain.sports.SportCategory
import com.example.domain.sports.SportMatch
import com.example.domain.sports.TeamStandingForm
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

enum class SportsFeedState(val label: String) {
    LIVE_CONNECTED("Authorized Live Feed"),
    PARTIAL_FEED("Partial Feed (Some Providers Empty)"),
    UNAVAILABLE("Live Data Unavailable")
}

data class SportsFeedSnapshot(
    val sport: SportCategory,
    val matches: List<SportMatch>,
    val standingsRows: List<String>,
    val feedState: SportsFeedState,
    val statusMessage: String,
    val fetchedAtMs: Long = System.currentTimeMillis()
)

class SportsDataRepository(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()
) {
    private val _feedState = MutableStateFlow(SportsFeedState.UNAVAILABLE)
    val feedState: StateFlow<SportsFeedState> = _feedState.asStateFlow()

    // Tracks previously observed decimal odds per (matchId|provider|outcome) to compute odds movement
    private val previousOddsCache = ConcurrentHashMap<String, Double>()

    fun configuredOddsApiKey(): String? =
        BuildConfig.THE_ODDS_API_KEY.trim().takeIf { it.isNotBlank() && !it.startsWith("OPTIONAL_") && !it.startsWith("MY_") }

    fun configuredApiSportsKey(): String? =
        BuildConfig.API_SPORTS_KEY.trim().takeIf { it.isNotBlank() && !it.startsWith("OPTIONAL_") && !it.startsWith("MY_") }

    suspend fun fetchMatches(
        sport: SportCategory,
        selectedProviders: Set<String>
    ): SportsFeedSnapshot = withContext(Dispatchers.IO) {
        val oddsApiKey = configuredOddsApiKey()
        val oddsByMatchTitle = if (OddsProviderSource.THE_ODDS_API.id in selectedProviders && oddsApiKey != null) {
            fetchTheOddsApiQuotes(sport, oddsApiKey)
        } else emptyMap()

        val espnPaths = espnScoreboardPathsFor(sport)
        val collected = mutableListOf<SportMatch>()
        var anyHttpSuccess = false
        var lastError: String? = null

        if (OddsProviderSource.ESPN_PUBLIC.id in selectedProviders || collected.isEmpty()) {
            for ((leagueName, path) in espnPaths) {
                try {
                    val url = "https://site.api.espn.com/apis/site/v2/sports/$path/scoreboard"
                    val req = Request.Builder().url(url).build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            anyHttpSuccess = true
                            val body = resp.body?.string().orEmpty()
                            val parsed = parseEspnScoreboard(body, sport, leagueName, path, oddsByMatchTitle)
                            collected.addAll(parsed)
                        } else {
                            lastError = "ESPN $leagueName HTTP ${resp.code}"
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e.message ?: "Network unreachable"
                    Log.w(TAG, "Sports feed fetch failed for $path: ${e.message}")
                }
            }
        }

        // Also include standalone Odds API fixtures when ESPN returned nothing for a sport
        if (collected.isEmpty() && oddsByMatchTitle.isNotEmpty()) {
            oddsByMatchTitle.forEach { (titleKey, quotes) ->
                val parts = titleKey.split(" vs ")
                if (parts.size == 2) {
                    collected.add(
                        SportMatch(
                            id = "odds_${titleKey.hashCode()}",
                            sport = sport,
                            league = "${sport.displayName} (Odds Feed)",
                            homeTeam = parts[0],
                            awayTeam = parts[1],
                            venue = "Venue unavailable from odds-only feed",
                            status = MatchLifecycleStatus.UPCOMING,
                            startTimeMs = quotes.firstOrNull()?.timestampMs ?: System.currentTimeMillis(),
                            homeScore = "",
                            awayScore = "",
                            clockOrPeriod = "Scheduled",
                            homeMetrics = TeamStandingForm(parts[0]),
                            awayMetrics = TeamStandingForm(parts[1]),
                            liveStats = MatchLiveStats(),
                            historical = MatchHistoricalContext(),
                            oddsQuotes = quotes,
                            dataSource = "The Odds API",
                            isLiveFeedAvailable = true,
                            unavailableReason = "Odds available; team form/lineups require stats feed."
                        )
                    )
                }
            }
        }

        val standings = if (espnPaths.isNotEmpty()) {
            fetchStandingsSummary(espnPaths.first().second)
        } else emptyList()

        val sorted = collected.distinctBy { it.id }.sortedWith(
            compareBy<SportMatch> {
                when (it.status) {
                    MatchLifecycleStatus.LIVE -> 0
                    MatchLifecycleStatus.UPCOMING -> 1
                    MatchLifecycleStatus.FINISHED -> 2
                }
            }.thenBy { it.startTimeMs }
        )

        val state = when {
            sorted.isNotEmpty() -> SportsFeedState.LIVE_CONNECTED
            anyHttpSuccess -> SportsFeedState.PARTIAL_FEED
            else -> SportsFeedState.UNAVAILABLE
        }
        _feedState.value = state

        val msg = when {
            sorted.isNotEmpty() -> "Loaded ${sorted.size} authorized ${sport.displayName} fixtures (${sorted.count { it.status == MatchLifecycleStatus.LIVE }} live)."
            anyHttpSuccess -> "No active ${sport.displayName} fixtures returned by the authorized feed right now."
            else -> "Live ${sport.displayName} data unavailable (${lastError ?: "network or API error"}). No synthetic matches generated."
        }

        SportsFeedSnapshot(
            sport = sport,
            matches = sorted,
            standingsRows = standings,
            feedState = state,
            statusMessage = msg
        )
    }

    suspend fun enrichMatchDetail(match: SportMatch): SportMatch = withContext(Dispatchers.IO) {
        val path = espnScoreboardPathsFor(match.sport)
            .firstOrNull { match.league.contains(it.first, ignoreCase = true) }?.second
            ?: espnScoreboardPathsFor(match.sport).firstOrNull()?.second
            ?: return@withContext match

        if (match.id.startsWith("odds_")) return@withContext match

        try {
            val url = "https://site.api.espn.com/apis/site/v2/sports/$path/summary?event=${match.id}"
            httpClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext match
                val root = JSONObject(resp.body?.string().orEmpty())

                // Parse Boxscore Team Stats
                val boxTeams = root.optJSONObject("boxscore")?.optJSONArray("teams")
                var homePoss: Double? = null
                var awayPoss: Double? = null
                var homeShots: Int? = null
                var awayShots: Int? = null
                var homeSot: Int? = null
                var awaySot: Int? = null
                val extra = mutableMapOf<String, String>()

                if (boxTeams != null && boxTeams.length() >= 2) {
                    val t0Stats = extractTeamStatsMap(boxTeams.getJSONObject(0))
                    val t1Stats = extractTeamStatsMap(boxTeams.getJSONObject(1))
                    homePoss = t0Stats["possessionPct"]?.removeSuffix("%")?.toDoubleOrNull()
                    awayPoss = t1Stats["possessionPct"]?.removeSuffix("%")?.toDoubleOrNull()
                    homeShots = t0Stats["totalShots"]?.toIntOrNull()
                    awayShots = t1Stats["totalShots"]?.toIntOrNull()
                    homeSot = t0Stats["shotsOnTarget"]?.toIntOrNull()
                    awaySot = t1Stats["shotsOnTarget"]?.toIntOrNull()
                    t0Stats.entries.take(4).forEach { (k, v) ->
                        val v2 = t1Stats[k] ?: "-"
                        extra[k] = "$v vs $v2"
                    }
                }

                // Parse Venue & Conditions
                val gameInfo = root.optJSONObject("gameInfo")
                val venueName = gameInfo?.optJSONObject("venue")?.optString("fullName").orEmpty()
                val weather = gameInfo?.optJSONObject("weather")?.optString("displayValue").orEmpty()
                val attendance = gameInfo?.optInt("attendance", 0) ?: 0
                val cond = listOfNotNull(
                    venueName.takeIf { it.isNotBlank() },
                    weather.takeIf { it.isNotBlank() },
                    if (attendance > 0) "Att: $attendance" else null
                ).joinToString(" • ")

                // Parse Injuries / Lineups
                val injuriesArr = root.optJSONArray("injuries")
                val injuryNotes = mutableListOf<String>()
                if (injuriesArr != null) {
                    for (i in 0 until injuriesArr.length()) {
                        val teamBlock = injuriesArr.getJSONObject(i)
                        val tName = teamBlock.optJSONObject("team")?.optString("shortDisplayName").orEmpty()
                        val items = teamBlock.optJSONArray("injuries") ?: continue
                        for (j in 0 until minOf(items.length(), 4)) {
                            val inj = items.getJSONObject(j)
                            val player = inj.optJSONObject("athlete")?.optString("displayName").orEmpty()
                            val status = inj.optString("status")
                            if (player.isNotBlank()) {
                                injuryNotes.add("$tName: $player ($status)")
                            }
                        }
                    }
                }

                // Parse Head-to-Head / Recent Meetings
                val h2hArr = root.optJSONArray("headToHeadGames")
                val h2hList = mutableListOf<String>()
                if (h2hArr != null && h2hArr.length() > 0) {
                    val events = h2hArr.getJSONObject(0).optJSONArray("events")
                    if (events != null) {
                        for (i in 0 until minOf(events.length(), 5)) {
                            val ev = events.getJSONObject(i)
                            val score = ev.optString("score").ifBlank { ev.optString("shortName") }
                            val dt = ev.optString("gameDate").take(10)
                            if (score.isNotBlank()) h2hList.add("$dt: $score")
                        }
                    }
                }

                // Momentum estimate from live stats/score
                val scoreMomentum = ((match.homeScore.toIntOrNull() ?: 0) - (match.awayScore.toIntOrNull() ?: 0)) * 22
                val shotMomentum = ((homeSot ?: 0) - (awaySot ?: 0)) * 8
                val possMomentum = if (homePoss != null && awayPoss != null) ((homePoss - awayPoss) * 0.7).toInt() else 0
                val momentum = (scoreMomentum + shotMomentum + possMomentum).coerceIn(-100, 100)

                match.copy(
                    liveStats = match.liveStats.copy(
                        matchConditions = cond.ifBlank { match.liveStats.matchConditions },
                        homePossessionPct = homePoss ?: match.liveStats.homePossessionPct,
                        awayPossessionPct = awayPoss ?: match.liveStats.awayPossessionPct,
                        homeShots = homeShots ?: match.liveStats.homeShots,
                        awayShots = awayShots ?: match.liveStats.awayShots,
                        homeShotsOnTarget = homeSot ?: match.liveStats.homeShotsOnTarget,
                        awayShotsOnTarget = awaySot ?: match.liveStats.awayShotsOnTarget,
                        extraMetrics = extra,
                        momentumHomeMinusAway = momentum
                    ),
                    historical = match.historical.copy(
                        headToHeadSummary = if (h2hList.isNotEmpty()) "${h2hList.size} recent H2H meetings retrieved" else match.historical.headToHeadSummary,
                        recentMeetings = if (h2hList.isNotEmpty()) h2hList else match.historical.recentMeetings,
                        injuriesAndLineups = if (injuryNotes.isNotEmpty()) injuryNotes else match.historical.injuriesAndLineups
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Match detail enrichment warning for ${match.id}: ${e.message}")
            match
        }
    }

    fun observeLiveSportsPolling(
        sport: SportCategory,
        selectedProviders: Set<String>,
        intervalMs: Long = 20_000L
    ): Flow<SportsFeedSnapshot> = flow {
        while (currentCoroutineContext().isActive) {
            emit(fetchMatches(sport, selectedProviders))
            delay(intervalMs)
        }
    }

    private fun parseEspnScoreboard(
        jsonBody: String,
        sport: SportCategory,
        leagueName: String,
        path: String,
        externalOdds: Map<String, List<OddsQuote>>
    ): List<SportMatch> {
        if (jsonBody.isBlank()) return emptyList()
        val root = JSONObject(jsonBody)
        val events = root.optJSONArray("events") ?: return emptyList()
        val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

        val out = mutableListOf<SportMatch>()
        for (i in 0 until events.length()) {
            val ev = events.getJSONObject(i)
            val id = ev.optString("id")
            val comp = ev.optJSONArray("competitions")?.optJSONObject(0) ?: continue
            val competitors = comp.optJSONArray("competitors") ?: continue
            if (competitors.length() < 2) continue

            val homeObj = (0 until competitors.length())
                .map { competitors.getJSONObject(it) }
                .firstOrNull { it.optString("homeAway") == "home" } ?: competitors.getJSONObject(0)
            val awayObj = (0 until competitors.length())
                .map { competitors.getJSONObject(it) }
                .firstOrNull { it != homeObj } ?: competitors.getJSONObject(1)

            val homeTeam = homeObj.optJSONObject("team")?.optString("displayName")
                ?: homeObj.optJSONObject("athlete")?.optString("displayName")
                ?: "Home"
            val awayTeam = awayObj.optJSONObject("team")?.optString("displayName")
                ?: awayObj.optJSONObject("athlete")?.optString("displayName")
                ?: "Away"

            val statusObj = ev.optJSONObject("status") ?: comp.optJSONObject("status")
            val stateStr = statusObj?.optJSONObject("type")?.optString("state").orEmpty().lowercase()
            val status = when (stateStr) {
                "in" -> MatchLifecycleStatus.LIVE
                "post" -> MatchLifecycleStatus.FINISHED
                else -> MatchLifecycleStatus.UPCOMING
            }
            val clockText = statusObj?.optJSONObject("type")?.optString("shortDetail")
                ?: statusObj?.optString("displayClock")
                ?: status.label

            val startDateRaw = ev.optString("date").take(16)
            val startMs = runCatching { isoFormat.parse(startDateRaw)?.time }.getOrNull() ?: System.currentTimeMillis()
            val venue = comp.optJSONObject("venue")?.optString("fullName").orEmpty()

            val homeForm = parseTeamStandingForm(homeTeam, homeObj)
            val awayForm = parseTeamStandingForm(awayTeam, awayObj)

            val matchOdds = mutableListOf<OddsQuote>()
            // Parse embedded ESPN Pickcenter / DraftKings odds if provided
            val oddsArr = comp.optJSONArray("odds")
            if (oddsArr != null) {
                for (oIdx in 0 until oddsArr.length()) {
                    val oObj = oddsArr.getJSONObject(oIdx)
                    val provName = oObj.optJSONObject("provider")?.optString("name")?.ifBlank { "ESPN Pickcenter" }
                        ?: "ESPN Pickcenter"
                    addAmericanOddsQuote(matchOdds, id, provName, "Moneyline / 1X2", "$homeTeam Win", oObj.optJSONObject("homeTeamOdds")?.optDouble("moneyLine", Double.NaN))
                    addAmericanOddsQuote(matchOdds, id, provName, "Moneyline / 1X2", "$awayTeam Win", oObj.optJSONObject("awayTeamOdds")?.optDouble("moneyLine", Double.NaN))
                    addAmericanOddsQuote(matchOdds, id, provName, "Moneyline / 1X2", "Draw", oObj.optJSONObject("drawOdds")?.optDouble("moneyLine", Double.NaN))
                }
            }

            // Merge external odds from The Odds API if matched
            externalOdds.entries.firstOrNull { (k, _) ->
                k.contains(homeTeam, ignoreCase = true) || k.contains(awayTeam, ignoreCase = true)
            }?.let { matchOdds.addAll(it.value) }

            val hScore = homeObj.optString("score")
            val aScore = awayObj.optString("score")
            val scoringNote = if (homeForm.hasHistoricalData || awayForm.hasHistoricalData) {
                "$leagueName season record & recent form parsed from ESPN ($path)."
            } else {
                "Limited historical record returned for this fixture."
            }

            out.add(
                SportMatch(
                    id = id,
                    sport = sport,
                    league = leagueName,
                    homeTeam = homeTeam,
                    awayTeam = awayTeam,
                    venue = venue,
                    status = status,
                    startTimeMs = startMs,
                    homeScore = hScore,
                    awayScore = aScore,
                    clockOrPeriod = clockText,
                    homeMetrics = homeForm,
                    awayMetrics = awayForm,
                    liveStats = MatchLiveStats(
                        matchConditions = venue.ifBlank { "Standard match conditions" },
                        momentumHomeMinusAway = ((hScore.toIntOrNull() ?: 0) - (aScore.toIntOrNull() ?: 0)).coerceIn(-4, 4) * 18
                    ),
                    historical = MatchHistoricalContext(
                        standingsNote = "$homeTeam (${homeForm.wins}-${homeForm.draws}-${homeForm.losses}) vs $awayTeam (${awayForm.wins}-${awayForm.draws}-${awayForm.losses})",
                        scoringPatternNote = scoringNote
                    ),
                    oddsQuotes = matchOdds,
                    dataSource = if (externalOdds.isNotEmpty()) "ESPN Public + The Odds API" else "ESPN Public Scoreboard ($path)",
                    isLiveFeedAvailable = true
                )
            )
        }
        return out
    }

    private fun parseTeamStandingForm(teamName: String, compObj: JSONObject): TeamStandingForm {
        val formStr = compObj.optString("form").filter { it.uppercaseChar() in setOf('W', 'D', 'L') }
        val records = compObj.optJSONArray("records")
        var wins = 0
        var draws = 0
        var losses = 0
        var homeRec = ""
        var awayRec = ""

        if (records != null) {
            for (i in 0 until records.length()) {
                val r = records.getJSONObject(i)
                val type = r.optString("type").lowercase()
                val summary = r.optString("summary")
                if (type == "total" || i == 0) {
                    val parts = summary.split("-").mapNotNull { it.trim().toIntOrNull() }
                    when (parts.size) {
                        3 -> {
                            wins = parts[0]; draws = parts[1]; losses = parts[2]
                        }
                        2 -> {
                            wins = parts[0]; losses = parts[1]
                        }
                    }
                } else if (type == "home") {
                    homeRec = summary
                } else if (type == "road" || type == "away") {
                    awayRec = summary
                }
            }
        }
        if (wins + draws + losses == 0 && formStr.isNotEmpty()) {
            wins = formStr.count { it.uppercaseChar() == 'W' }
            draws = formStr.count { it.uppercaseChar() == 'D' }
            losses = formStr.count { it.uppercaseChar() == 'L' }
        }
        return TeamStandingForm(
            teamName = teamName,
            wins = wins,
            draws = draws,
            losses = losses,
            homeRecord = homeRec,
            awayRecord = awayRec,
            recentForm = formStr
        )
    }

    private fun addAmericanOddsQuote(
        target: MutableList<OddsQuote>,
        matchId: String,
        provider: String,
        market: String,
        outcomeLabel: String,
        americanOdds: Double?
    ) {
        if (americanOdds == null || americanOdds.isNaN() || americanOdds == 0.0) return
        val decimal = if (americanOdds > 0) 1.0 + (americanOdds / 100.0) else 1.0 + (100.0 / abs(americanOdds))
        if (decimal <= 1.01) return
        val cacheKey = "$matchId|$provider|$outcomeLabel"
        val prev = previousOddsCache.put(cacheKey, decimal)
        target.add(
            OddsQuote(
                providerName = provider,
                market = market,
                outcomeLabel = outcomeLabel,
                decimalOdds = kotlin.math.round(decimal * 100.0) / 100.0,
                impliedProbPct = kotlin.math.round((100.0 / decimal) * 10.0) / 10.0,
                timestampMs = System.currentTimeMillis(),
                previousOdds = prev
            )
        )
    }

    private fun fetchTheOddsApiQuotes(sport: SportCategory, apiKey: String): Map<String, List<OddsQuote>> {
        val sportKey = when (sport) {
            SportCategory.FOOTBALL -> "soccer_epl"
            SportCategory.BASKETBALL -> "basketball_nba"
            SportCategory.TENNIS -> "tennis_atp"
            SportCategory.CRICKET -> "cricket_ipl"
            SportCategory.OTHER -> "baseball_mlb"
        }
        val url = "https://api.the-odds-api.com/v4/sports/$sportKey/odds/?regions=us,uk,eu&markets=h2h&oddsFormat=decimal&apiKey=$apiKey"
        val result = mutableMapOf<String, MutableList<OddsQuote>>()
        try {
            httpClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) return emptyMap()
                val arr = org.json.JSONArray(resp.body?.string().orEmpty())
                for (i in 0 until arr.length()) {
                    val ev = arr.getJSONObject(i)
                    val home = ev.optString("home_team")
                    val away = ev.optString("away_team")
                    val keyTitle = "$home vs $away"
                    val books = ev.optJSONArray("bookmakers") ?: continue
                    val list = result.getOrPut(keyTitle) { mutableListOf() }
                    for (b in 0 until books.length()) {
                        val book = books.getJSONObject(b)
                        val bookName = book.optString("title")
                        val h2h = book.optJSONArray("markets")?.optJSONObject(0) ?: continue
                        val outcomes = h2h.optJSONArray("outcomes") ?: continue
                        for (o in 0 until outcomes.length()) {
                            val outObj = outcomes.getJSONObject(o)
                            val name = outObj.optString("name")
                            val label = when {
                                name.equals(home, ignoreCase = true) -> "$home Win"
                                name.equals(away, ignoreCase = true) -> "$away Win"
                                else -> name
                            }
                            val price = outObj.optDouble("price", 0.0)
                            if (price > 1.01) {
                                val cacheKey = "$keyTitle|$bookName|$label"
                                val prev = previousOddsCache.put(cacheKey, price)
                                list.add(
                                    OddsQuote(
                                        providerName = bookName,
                                        market = "Moneyline / 1X2",
                                        outcomeLabel = label,
                                        decimalOdds = price,
                                        impliedProbPct = kotlin.math.round((100.0 / price) * 10.0) / 10.0,
                                        timestampMs = System.currentTimeMillis(),
                                        previousOdds = prev
                                    )
                                )
                            }
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "The Odds API fetch failed: ${e.message}")
        }
        return result
    }

    private fun fetchStandingsSummary(path: String): List<String> {
        val url = "https://site.api.espn.com/apis/v2/sports/$path/standings"
        return try {
            httpClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val root = JSONObject(resp.body?.string().orEmpty())
                val entries = root.optJSONArray("children")
                    ?.optJSONObject(0)
                    ?.optJSONObject("standings")
                    ?.optJSONArray("entries")
                    ?: root.optJSONObject("standings")?.optJSONArray("entries")
                    ?: return emptyList()

                val rows = mutableListOf<String>()
                for (i in 0 until minOf(entries.length(), 8)) {
                    val e = entries.getJSONObject(i)
                    val team = e.optJSONObject("team")?.optString("shortDisplayName").orEmpty()
                    val stats = e.optJSONArray("stats")
                    var pts = ""
                    var rec = ""
                    if (stats != null) {
                        for (s in 0 until stats.length()) {
                            val st = stats.getJSONObject(s)
                            when (st.optString("name")) {
                                "points" -> pts = st.optString("displayValue")
                                "overall" -> rec = st.optString("displayValue")
                            }
                        }
                    }
                    if (team.isNotBlank()) {
                        rows.add("#${i + 1} $team ${if (rec.isNotBlank()) "($rec)" else ""} ${if (pts.isNotBlank()) "• $pts pts" else ""}".trim())
                    }
                }
                rows
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun extractTeamStatsMap(teamBlock: JSONObject): Map<String, String> {
        val out = mutableMapOf<String, String>()
        val stats = teamBlock.optJSONArray("statistics") ?: return out
        for (i in 0 until stats.length()) {
            val s = stats.getJSONObject(i)
            val name = s.optString("name")
            val valStr = s.optString("displayValue")
            if (name.isNotBlank() && valStr.isNotBlank()) out[name] = valStr
        }
        return out
    }

    private fun espnScoreboardPathsFor(sport: SportCategory): List<Pair<String, String>> = when (sport) {
        SportCategory.FOOTBALL -> listOf(
            "Premier League" to "soccer/eng.1",
            "UEFA Champions League" to "soccer/uefa.champions",
            "LaLiga" to "soccer/esp.1"
        )
        SportCategory.BASKETBALL -> listOf(
            "NBA" to "basketball/nba"
        )
        SportCategory.TENNIS -> listOf(
            "ATP Tour" to "tennis/atp",
            "WTA Tour" to "tennis/wta"
        )
        SportCategory.CRICKET -> listOf(
            "International Cricket" to "cricket/8676",
            "ICC Champions / T20" to "cricket/8048"
        )
        SportCategory.OTHER -> listOf(
            "NHL Hockey" to "hockey/nhl",
            "MLB Baseball" to "baseball/mlb",
            "UFC MMA" to "mma/ufc"
        )
    }

    companion object {
        private const val TAG = "SportsDataRepo"
    }
}
