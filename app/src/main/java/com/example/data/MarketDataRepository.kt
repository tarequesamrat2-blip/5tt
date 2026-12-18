package com.example.data

import android.util.Log
import com.example.domain.AssetCategory
import com.example.domain.Candle
import com.example.domain.MarketAsset
import com.example.domain.MarketDataStatus
import com.example.domain.MarketSnapshot
import com.example.domain.Timeframe
import com.example.domain.WatchlistQuote
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

enum class WebSocketState(val label: String) {
    CONNECTED("WebSocket Connected"),
    RECONNECTING("Reconnecting..."),
    DISCONNECTED("REST Polling / Offline"),
    DEMO_MODE("Demo Fixture Mode")
}

interface MarketDataProvider {
    val wsState: StateFlow<WebSocketState>
    suspend fun fetchSnapshot(asset: MarketAsset, timeframe: Timeframe, forceDemo: Boolean): MarketSnapshot
    suspend fun fetchWatchlistQuotes(assets: List<MarketAsset>, forceDemo: Boolean): Map<String, WatchlistQuote>
    fun observeLiveCryptoTicker(asset: MarketAsset, timeframe: Timeframe, forceDemo: Boolean): Flow<Candle>
    fun observePollingMarketMonitor(
        asset: MarketAsset,
        timeframe: Timeframe,
        forceDemo: Boolean,
        intervalMs: Long = 15_000L
    ): Flow<MarketSnapshot>
}

class MarketDataRepository(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()
) : MarketDataProvider {

    private val _wsState = MutableStateFlow(WebSocketState.DISCONNECTED)
    override val wsState: StateFlow<WebSocketState> = _wsState.asStateFlow()

    private val cache = ConcurrentHashMap<String, Pair<Long, MarketSnapshot>>()
    private val lastRequestTimes = ConcurrentHashMap<String, Long>()

    override suspend fun fetchSnapshot(
        asset: MarketAsset,
        timeframe: Timeframe,
        forceDemo: Boolean
    ): MarketSnapshot = withContext(Dispatchers.IO) {
        val cacheKey = "${asset.symbol}_${timeframe.code}_$forceDemo"
        val now = System.currentTimeMillis()
        val cached = cache[cacheKey]
        if (cached != null && (now - cached.first) < 8_000L) {
            return@withContext cached.second
        }

        val lastReq = lastRequestTimes[cacheKey] ?: 0L
        if (now - lastReq < 1_000L && cached != null) {
            return@withContext cached.second
        }
        lastRequestTimes[cacheKey] = now

        if (forceDemo) {
            _wsState.value = WebSocketState.DEMO_MODE
            val demo = HistoricalDemoFixtureProvider.buildSnapshot(asset, timeframe, reason = null)
            cache[cacheKey] = now to demo
            return@withContext demo
        }

        var errorDetails: String? = null
        val liveResult = try {
            when (asset.category) {
                AssetCategory.CRYPTO -> fetchCryptoLive(asset, timeframe) { err -> errorDetails = err }
                AssetCategory.FOREX -> fetchForexLive(asset, timeframe) { err -> errorDetails = err }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Live market fetch failed for ${asset.symbol}: ${e.message}")
            errorDetails = e.localizedMessage ?: "Live provider unreachable"
            null
        }

        // Strict Live Mode integrity: NEVER fall back silently to synthetic demo data when forceDemo == false.
        val snapshot = if (liveResult != null && liveResult.candles.size >= 10) {
            cache[cacheKey] = now to liveResult
            liveResult
        } else {
            MarketSnapshot(
                asset = asset,
                timeframe = timeframe,
                candles = emptyList(),
                lastPrice = 0.0,
                bid = 0.0,
                ask = 0.0,
                spreadBps = asset.defaultSpreadBps,
                changePct = 0.0,
                updatedAtMs = now,
                status = MarketDataStatus.ERROR,
                sourceName = "Live Feed Unavailable",
                errorMessage = errorDetails ?: "Unable to fetch live ${asset.symbol} (${timeframe.code}) candles from public market feeds."
            )
        }
        snapshot
    }

    override suspend fun fetchWatchlistQuotes(
        assets: List<MarketAsset>,
        forceDemo: Boolean
    ): Map<String, WatchlistQuote> = withContext(Dispatchers.IO) {
        if (assets.isEmpty()) return@withContext emptyMap()
        if (forceDemo) {
            return@withContext assets.associate { asset ->
                val demo = HistoricalDemoFixtureProvider.buildSnapshot(asset, Timeframe.H1, reason = null)
                asset.symbol to WatchlistQuote(
                    asset = asset,
                    lastPrice = demo.lastPrice,
                    changePct = demo.changePct,
                    status = MarketDataStatus.HISTORICAL_SAMPLE,
                    sourceName = "Demo Fixture",
                    updatedAtMs = demo.updatedAtMs
                )
            }
        }

        coroutineScope {
            assets.distinctBy { it.symbol }.map { asset ->
                async {
                    val snap = try {
                        fetchSnapshot(asset, Timeframe.H1, forceDemo = false)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (snap != null && snap.status != MarketDataStatus.ERROR && snap.lastPrice > 0.0) {
                        asset.symbol to WatchlistQuote(
                            asset = asset,
                            lastPrice = snap.lastPrice,
                            changePct = snap.changePct,
                            status = snap.status,
                            sourceName = snap.sourceName,
                            updatedAtMs = snap.updatedAtMs
                        )
                    } else {
                        null
                    }
                }
            }.awaitAll().filterNotNull().toMap()
        }
    }

    private fun fetchCryptoLive(
        asset: MarketAsset,
        timeframe: Timeframe,
        onError: (String) -> Unit
    ): MarketSnapshot? {
        val errors = mutableListOf<String>()

        // 1. Primary: Binance public spot klines
        val symbol = asset.binanceSymbol
        if (symbol != null) {
            try {
                val binanceUrl = "https://api.binance.com/api/v3/klines?symbol=$symbol&interval=${timeframe.binanceInterval}&limit=120"
                val req = Request.Builder().url(binanceUrl).header("User-Agent", "NexusAI-Research/1.0").build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val arr = JSONArray(resp.body?.string().orEmpty())
                        val candles = mutableListOf<Candle>()
                        for (i in 0 until arr.length()) {
                            val row = arr.getJSONArray(i)
                            val ts = row.getLong(0)
                            val o = row.getString(1).toDoubleOrNull() ?: continue
                            val h = row.getString(2).toDoubleOrNull() ?: continue
                            val l = row.getString(3).toDoubleOrNull() ?: continue
                            val c = row.getString(4).toDoubleOrNull() ?: continue
                            val v = row.getString(5).toDoubleOrNull() ?: 0.0
                            if (o > 0 && h >= l && l > 0 && c > 0) {
                                val halfSpread = c * (asset.defaultSpreadBps / 20_000.0)
                                candles.add(
                                    Candle(
                                        timestampMs = ts,
                                        open = o,
                                        high = maxOf(h, o, c),
                                        low = minOf(l, o, c),
                                        close = c,
                                        volume = max(0.0, v),
                                        bid = c - halfSpread,
                                        ask = c + halfSpread,
                                        spreadBps = asset.defaultSpreadBps,
                                        sourceLabel = "Binance Public Spot API",
                                        isDemoFixture = false
                                    )
                                )
                            }
                        }
                        val deduped = deduplicateAndSort(candles)
                        if (deduped.size >= 10) {
                            return buildSnapshotFromCandles(asset, timeframe, deduped, "Binance Public Spot REST")
                        }
                    } else {
                        errors.add("Binance HTTP ${resp.code}")
                    }
                }
            } catch (e: Exception) {
                errors.add("Binance: ${e.message}")
            }
        }

        // 2. Secondary: Kraken public OHLC API
        val krakenPair = asset.krakenPair
        if (krakenPair != null) {
            try {
                val krakenUrl = "https://api.kraken.com/0/public/OHLC?pair=$krakenPair&interval=${timeframe.krakenIntervalMinutes}"
                val req = Request.Builder().url(krakenUrl).header("User-Agent", "NexusAI-Research/1.0").build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val root = JSONObject(resp.body?.string().orEmpty())
                        val resObj = root.optJSONObject("result")
                        val pairKey = resObj?.keys()?.asSequence()?.firstOrNull { it != "last" }
                        val arr = if (pairKey != null) resObj.optJSONArray(pairKey) else null
                        if (arr != null && arr.length() >= 10) {
                            val candles = mutableListOf<Candle>()
                            val startIdx = max(0, arr.length() - 120)
                            for (i in startIdx until arr.length()) {
                                val row = arr.getJSONArray(i)
                                val ts = row.getLong(0) * 1000L
                                val o = row.getString(1).toDoubleOrNull() ?: continue
                                val h = row.getString(2).toDoubleOrNull() ?: continue
                                val l = row.getString(3).toDoubleOrNull() ?: continue
                                val c = row.getString(4).toDoubleOrNull() ?: continue
                                val v = row.getString(6).toDoubleOrNull() ?: 0.0
                                if (o > 0 && h >= l && l > 0 && c > 0) {
                                    val halfSpread = c * (asset.defaultSpreadBps / 20_000.0)
                                    candles.add(
                                        Candle(
                                            timestampMs = ts,
                                            open = o,
                                            high = maxOf(h, o, c),
                                            low = minOf(l, o, c),
                                            close = c,
                                            volume = max(0.0, v),
                                            bid = c - halfSpread,
                                            ask = c + halfSpread,
                                            spreadBps = asset.defaultSpreadBps,
                                            sourceLabel = "Kraken Public OHLC",
                                            isDemoFixture = false
                                        )
                                    )
                                }
                            }
                            val deduped = deduplicateAndSort(candles)
                            if (deduped.size >= 10) {
                                return buildSnapshotFromCandles(asset, timeframe, deduped, "Kraken Public OHLC REST")
                            }
                        }
                    } else {
                        errors.add("Kraken HTTP ${resp.code}")
                    }
                }
            } catch (e: Exception) {
                errors.add("Kraken: ${e.message}")
            }
        }

        // 3. Tertiary: CoinGecko public OHLC API
        val cgId = when (asset.baseCurrency) {
            "BTC" -> "bitcoin"
            "ETH" -> "ethereum"
            "BNB" -> "binancecoin"
            "SOL" -> "solana"
            "XRP" -> "ripple"
            else -> null
        }
        if (cgId != null) {
            try {
                val cgUrl = "https://api.coingecko.com/api/v3/coins/$cgId/ohlc?vs_currency=usd&days=7"
                httpClient.newCall(Request.Builder().url(cgUrl).header("User-Agent", "NexusAI-Research/1.0").build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val arr = JSONArray(resp.body?.string().orEmpty())
                        val candles = mutableListOf<Candle>()
                        for (i in 0 until arr.length()) {
                            val row = arr.getJSONArray(i)
                            val ts = row.getLong(0)
                            val o = row.getDouble(1)
                            val h = row.getDouble(2)
                            val l = row.getDouble(3)
                            val c = row.getDouble(4)
                            if (o > 0 && h >= l && l > 0 && c > 0) {
                                val halfSpread = c * (asset.defaultSpreadBps / 20_000.0)
                                candles.add(
                                    Candle(
                                        timestampMs = ts,
                                        open = o,
                                        high = maxOf(h, o, c),
                                        low = minOf(l, o, c),
                                        close = c,
                                        volume = 0.0,
                                        bid = c - halfSpread,
                                        ask = c + halfSpread,
                                        spreadBps = asset.defaultSpreadBps,
                                        sourceLabel = "CoinGecko Public API",
                                        isDemoFixture = false
                                    )
                                )
                            }
                        }
                        val deduped = deduplicateAndSort(candles)
                        if (deduped.size >= 10) {
                            return buildSnapshotFromCandles(asset, timeframe, deduped, "CoinGecko Public OHLC")
                        }
                    } else {
                        errors.add("CoinGecko HTTP ${resp.code}")
                    }
                }
            } catch (e: Exception) {
                errors.add("CoinGecko: ${e.message}")
            }
        }

        if (errors.isNotEmpty()) onError(errors.joinToString(" | "))
        return null
    }

    private fun fetchForexLive(
        asset: MarketAsset,
        timeframe: Timeframe,
        onError: (String) -> Unit
    ): MarketSnapshot? {
        val errors = mutableListOf<String>()

        // 1. Primary Intraday & Multi-Timeframe Forex Feed: Yahoo Finance Chart API
        val yahooSym = asset.yahooSymbol
        if (yahooSym != null) {
            try {
                val url = "https://query1.finance.yahoo.com/v8/finance/chart/$yahooSym?interval=${timeframe.yahooInterval}&range=${timeframe.yahooRange}"
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Mozilla/5.0 NexusAI/1.0")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val root = JSONObject(resp.body?.string().orEmpty())
                        val chart = root.optJSONObject("chart")
                        val resultArr = chart?.optJSONArray("result")
                        val first = resultArr?.optJSONObject(0)
                        val timestamps = first?.optJSONArray("timestamp")
                        val quoteObj = first?.optJSONObject("indicators")?.optJSONArray("quote")?.optJSONObject(0)
                        if (timestamps != null && quoteObj != null) {
                            val opens = quoteObj.optJSONArray("open")
                            val highs = quoteObj.optJSONArray("high")
                            val lows = quoteObj.optJSONArray("low")
                            val closes = quoteObj.optJSONArray("close")
                            val vols = quoteObj.optJSONArray("volume")
                            val candles = mutableListOf<Candle>()
                            for (i in 0 until timestamps.length()) {
                                val ts = timestamps.optLong(i, 0L) * 1000L
                                val o = opens?.optDouble(i, Double.NaN) ?: Double.NaN
                                val h = highs?.optDouble(i, Double.NaN) ?: Double.NaN
                                val l = lows?.optDouble(i, Double.NaN) ?: Double.NaN
                                val c = closes?.optDouble(i, Double.NaN) ?: Double.NaN
                                val v = vols?.optDouble(i, 0.0)?.takeIf { !it.isNaN() } ?: 0.0
                                if (ts > 0L && !o.isNaN() && !h.isNaN() && !l.isNaN() && !c.isNaN() &&
                                    o > 0.0 && h >= l && l > 0.0 && c > 0.0
                                ) {
                                    val halfSpread = c * (asset.defaultSpreadBps / 20_000.0)
                                    candles.add(
                                        Candle(
                                            timestampMs = ts,
                                            open = o,
                                            high = maxOf(h, o, c),
                                            low = minOf(l, o, c),
                                            close = c,
                                            volume = max(0.0, v),
                                            bid = c - halfSpread,
                                            ask = c + halfSpread,
                                            spreadBps = asset.defaultSpreadBps,
                                            sourceLabel = "Yahoo Finance FX Chart API",
                                            isDemoFixture = false
                                        )
                                    )
                                }
                            }
                            val deduped = deduplicateAndSort(candles)
                            if (deduped.size >= 10) {
                                return buildSnapshotFromCandles(
                                    asset = asset,
                                    timeframe = timeframe,
                                    deduped = deduped.takeLast(120),
                                    sourceName = "Yahoo Finance FX (${timeframe.yahooInterval})",
                                    isDelayed = timeframe == Timeframe.H4
                                )
                            }
                        }
                    } else {
                        errors.add("YahooFX HTTP ${resp.code}")
                    }
                }
            } catch (e: Exception) {
                errors.add("YahooFX: ${e.message}")
            }
        }

        // 2. Fallback Reference Rate Series: Frankfurter ECB Reference API
        val base = asset.frankfurterBase ?: return null
        val quote = asset.frankfurterQuote ?: return null
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val endMs = System.currentTimeMillis()
        val startMs = endMs - 120L * 86_400_000L
        val url = "https://api.frankfurter.dev/v1/${sdf.format(Date(startMs))}..${sdf.format(Date(endMs))}?from=$base&to=$quote"

        try {
            httpClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    errors.add("Frankfurter HTTP ${resp.code}")
                    onError(errors.joinToString(" | "))
                    return null
                }
                val root = JSONObject(resp.body?.string().orEmpty())
                val ratesObj = root.getJSONObject("rates")
                val dateKeys = ratesObj.keys().asSequence().toList().sorted()
                val rawSeries = dateKeys.mapNotNull { day ->
                    val rate = ratesObj.optJSONObject(day)?.optDouble(quote, -1.0) ?: -1.0
                    if (rate > 0.0) day to rate else null
                }
                if (rawSeries.size < 10) {
                    errors.add("Frankfurter returned fewer than 10 daily rates")
                    onError(errors.joinToString(" | "))
                    return null
                }

                val candles = mutableListOf<Candle>()
                for (i in rawSeries.indices) {
                    val (dayStr, close) = rawSeries[i]
                    val prevClose = if (i > 0) rawSeries[i - 1].second else close
                    val ts = sdf.parse(dayStr)?.time ?: (endMs - (rawSeries.size - i) * 86_400_000L)
                    val range = max(abs(close - prevClose) * 1.35, close * 0.0018)
                    val high = maxOf(prevClose, close) + range * 0.35
                    val low = minOf(prevClose, close) - range * 0.35
                    val halfSpread = close * (asset.defaultSpreadBps / 20_000.0)
                    candles.add(
                        Candle(
                            timestampMs = ts,
                            open = prevClose,
                            high = high,
                            low = max(0.0001, low),
                            close = close,
                            volume = 0.0,
                            bid = close - halfSpread,
                            ask = close + halfSpread,
                            spreadBps = asset.defaultSpreadBps,
                            sourceLabel = "Frankfurter ECB Daily Reference",
                            isDemoFixture = false
                        )
                    )
                }
                val deduped = deduplicateAndSort(candles)
                val last = deduped.last()
                val first = deduped.first()
                val chgPct = if (first.close > 0.0) ((last.close - first.close) / first.close) * 100.0 else 0.0
                val ageMs = endMs - last.timestampMs
                val isStale = ageMs > Timeframe.D1.staleThresholdMs
                return MarketSnapshot(
                    asset = asset,
                    timeframe = timeframe,
                    candles = deduped,
                    lastPrice = last.close,
                    bid = last.bid,
                    ask = last.ask,
                    spreadBps = asset.defaultSpreadBps,
                    changePct = chgPct,
                    updatedAtMs = endMs,
                    status = if (isStale) MarketDataStatus.STALE else MarketDataStatus.LIVE_API,
                    sourceName = "Frankfurter ECB Reference (Daily Close)",
                    isDelayed = timeframe != Timeframe.D1
                )
            }
        } catch (e: Exception) {
            errors.add("Frankfurter: ${e.message}")
            onError(errors.joinToString(" | "))
            return null
        }
    }

    private fun buildSnapshotFromCandles(
        asset: MarketAsset,
        timeframe: Timeframe,
        deduped: List<Candle>,
        sourceName: String,
        isDelayed: Boolean = false
    ): MarketSnapshot {
        val last = deduped.last()
        val first = deduped.first()
        val now = System.currentTimeMillis()
        val chgPct = if (first.close > 0.0) ((last.close - first.close) / first.close) * 100.0 else 0.0
        val age = now - last.timestampMs
        val maxAllowedAge = if (asset.category == AssetCategory.FOREX) {
            max(timeframe.staleThresholdMs * 4L, 260_000_000L) // allow weekend FX market closure tolerance for latest closed candle
        } else {
            timeframe.staleThresholdMs * 2L
        }
        val isStale = age > maxAllowedAge
        return MarketSnapshot(
            asset = asset,
            timeframe = timeframe,
            candles = deduped,
            lastPrice = last.close,
            bid = last.bid,
            ask = last.ask,
            spreadBps = asset.defaultSpreadBps,
            changePct = chgPct,
            updatedAtMs = now,
            status = if (isStale) MarketDataStatus.STALE else MarketDataStatus.LIVE_API,
            sourceName = sourceName,
            isDelayed = isDelayed,
            volume24hOrLast = last.volume
        )
    }

    /**
     * Resilient Binance WebSocket kline stream for crypto assets with unbounded exponential-backoff auto-reconnect.
     */
    override fun observeLiveCryptoTicker(asset: MarketAsset, timeframe: Timeframe, forceDemo: Boolean): Flow<Candle> = callbackFlow {
        val binanceSym = asset.binanceSymbol?.lowercase(Locale.US)
        if (forceDemo || binanceSym == null) {
            _wsState.value = if (forceDemo) WebSocketState.DEMO_MODE else WebSocketState.DISCONNECTED
            awaitClose { }
            return@callbackFlow
        }

        var activeSocket: WebSocket? = null
        var closed = false
        var reconnectAttempt = 0

        fun connect() {
            if (closed) return
            val wsUrl = "wss://stream.binance.com:9443/ws/${binanceSym}@kline_${timeframe.binanceInterval}"
            val req = Request.Builder().url(wsUrl).build()
            activeSocket = httpClient.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    reconnectAttempt = 0
                    _wsState.value = WebSocketState.CONNECTED
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    try {
                        val root = JSONObject(text)
                        val k = root.optJSONObject("k") ?: return
                        val ts = k.getLong("t")
                        val o = k.getString("o").toDoubleOrNull() ?: return
                        val h = k.getString("h").toDoubleOrNull() ?: return
                        val l = k.getString("l").toDoubleOrNull() ?: return
                        val c = k.getString("c").toDoubleOrNull() ?: return
                        val v = k.getString("v").toDoubleOrNull() ?: 0.0
                        if (o > 0 && h >= l && l > 0 && c > 0) {
                            val halfSpread = c * (asset.defaultSpreadBps / 20_000.0)
                            trySend(
                                Candle(
                                    timestampMs = ts,
                                    open = o,
                                    high = maxOf(h, o, c),
                                    low = minOf(l, o, c),
                                    close = c,
                                    volume = max(0.0, v),
                                    bid = c - halfSpread,
                                    ask = c + halfSpread,
                                    spreadBps = asset.defaultSpreadBps,
                                    sourceLabel = "Binance WebSocket Live",
                                    isDemoFixture = false
                                )
                            )
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "WebSocket parse warning: ${e.message}")
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (!closed) {
                        _wsState.value = WebSocketState.RECONNECTING
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (!closed) {
                        _wsState.value = WebSocketState.RECONNECTING
                    }
                }
            })
        }

        connect()
        while (!closed) {
            delay(3_000L)
            if (!closed && _wsState.value == WebSocketState.RECONNECTING) {
                reconnectAttempt++
                val backoff = (1_500L * (1 shl reconnectAttempt.coerceAtMost(4))).coerceAtMost(30_000L)
                delay(backoff)
                if (!closed) {
                    activeSocket?.cancel()
                    connect()
                }
            }
        }

        awaitClose {
            closed = true
            activeSocket?.cancel()
            _wsState.value = WebSocketState.DISCONNECTED
        }
    }

    /**
     * Continuous REST monitoring loop for Forex assets and WebSocket fallback resilience.
     */
    override fun observePollingMarketMonitor(
        asset: MarketAsset,
        timeframe: Timeframe,
        forceDemo: Boolean,
        intervalMs: Long
    ): Flow<MarketSnapshot> = flow {
        while (currentCoroutineContext().isActive) {
            delay(intervalMs)
            val snap = fetchSnapshot(asset, timeframe, forceDemo)
            emit(snap)
        }
    }

    private fun deduplicateAndSort(candles: List<Candle>): List<Candle> {
        val map = LinkedHashMap<Long, Candle>()
        for (c in candles.sortedBy { it.timestampMs }) {
            map[c.timestampMs] = c
        }
        return map.values.toList()
    }

    companion object {
        private const val TAG = "MarketDataRepo"
    }
}

/**
 * Deterministic historical sample fixtures used ONLY when Demo Mode is explicitly selected.
 * Always explicitly labeled as Demo Data (never mixed into live market mode).
 */
object HistoricalDemoFixtureProvider {
    private val anchorPrices = mapOf(
        "BTC/USDT" to 84_250.0,
        "ETH/USDT" to 3_180.0,
        "BNB/USDT" to 612.0,
        "SOL/USDT" to 168.5,
        "XRP/USDT" to 0.642,
        "EUR/USD" to 1.0845,
        "GBP/USD" to 1.2680,
        "USD/JPY" to 153.40,
        "USD/CHF" to 0.8842,
        "AUD/USD" to 0.6540,
        "USD/CAD" to 1.3895,
        "NZD/USD" to 0.5985
    )

    fun buildSnapshot(asset: MarketAsset, timeframe: Timeframe, reason: String?): MarketSnapshot {
        val base = anchorPrices[asset.symbol] ?: 100.0
        val volScale = if (asset.category == AssetCategory.CRYPTO) 0.0085 else 0.0022
        val count = 100
        val now = System.currentTimeMillis()
        val candles = mutableListOf<Candle>()
        var price = base * 0.96

        for (i in 0 until count) {
            val ts = now - (count - i) * timeframe.durationMs
            val wave = sin(i * 0.24) * volScale + cos(i * 0.11) * (volScale * 0.6) + (volScale * 0.08)
            val open = price
            val close = max(base * 0.2, open * (1.0 + wave))
            val wick = max(abs(close - open) * 0.8, open * volScale * 0.55)
            val high = maxOf(open, close) + wick
            val low = max(base * 0.1, minOf(open, close) - wick)
            val halfSpread = close * (asset.defaultSpreadBps / 20_000.0)
            val volume = if (asset.category == AssetCategory.CRYPTO) 1_200.0 + abs(sin(i * 0.5)) * 2_400.0 else 0.0
            candles.add(
                Candle(
                    timestampMs = ts,
                    open = open,
                    high = high,
                    low = low,
                    close = close,
                    volume = volume,
                    bid = close - halfSpread,
                    ask = close + halfSpread,
                    spreadBps = asset.defaultSpreadBps,
                    sourceLabel = "Demo Historical Fixture",
                    isDemoFixture = true
                )
            )
            price = close
        }

        val last = candles.last()
        val first = candles.first()
        val chgPct = ((last.close - first.close) / first.close) * 100.0
        return MarketSnapshot(
            asset = asset,
            timeframe = timeframe,
            candles = candles,
            lastPrice = last.close,
            bid = last.bid,
            ask = last.ask,
            spreadBps = asset.defaultSpreadBps,
            changePct = chgPct,
            updatedAtMs = now,
            status = MarketDataStatus.HISTORICAL_SAMPLE,
            sourceName = "Demo Historical Fixture (Not Live)",
            errorMessage = reason
        )
    }
}
