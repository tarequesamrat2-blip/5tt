package com.example.domain

enum class AssetCategory {
    FOREX,
    CRYPTO
}

enum class Timeframe(
    val code: String,
    val binanceInterval: String,
    val yahooInterval: String,
    val yahooRange: String,
    val krakenIntervalMinutes: Int,
    val durationMs: Long,
    val staleThresholdMs: Long
) {
    M1("1m", "1m", "1m", "1d", 1, 60_000L, 180_000L),
    M5("5m", "5m", "5m", "5d", 5, 300_000L, 600_000L),
    M15("15m", "15m", "15m", "5d", 15, 900_000L, 1_800_000L),
    H1("1h", "1h", "60m", "1mo", 60, 3_600_000L, 7_200_000L),
    H4("4h", "4h", "60m", "3mo", 240, 14_400_000L, 28_800_000L),
    D1("1d", "1d", "1d", "1y", 1440, 86_400_000L, 345_600_000L);

    fun higherConfluenceTimeframe(): Timeframe = when (this) {
        M1 -> M15
        M5 -> H1
        M15 -> H4
        H1 -> H4
        H4 -> D1
        D1 -> D1
    }

    companion object {
        fun fromCode(code: String): Timeframe? =
            entries.firstOrNull { it.code.equals(code.trim(), ignoreCase = true) }
    }
}

enum class MarketDataStatus(val label: String, val isLive: Boolean) {
    WEBSOCKET_LIVE("Live WebSocket", true),
    LIVE_API("Live Market API", true),
    HISTORICAL_SAMPLE("Demo Data (Historical Sample)", false),
    STALE("Stale Market Data", false),
    ERROR("Market Feed Unavailable", false)
}

data class MarketAsset(
    val symbol: String,
    val displayName: String,
    val category: AssetCategory,
    val baseCurrency: String,
    val quoteCurrency: String,
    val binanceSymbol: String? = null,
    val krakenPair: String? = null,
    val yahooSymbol: String? = null,
    val frankfurterBase: String? = null,
    val frankfurterQuote: String? = null,
    val defaultSpreadBps: Double = 2.0,
    val pipPrecision: Int = 4
)

object SupportedMarkets {
    val forexAssets = listOf(
        MarketAsset("EUR/USD", "Euro / US Dollar", AssetCategory.FOREX, "EUR", "USD", yahooSymbol = "EURUSD=X", frankfurterBase = "EUR", frankfurterQuote = "USD", defaultSpreadBps = 1.2, pipPrecision = 5),
        MarketAsset("GBP/USD", "British Pound / US Dollar", AssetCategory.FOREX, "GBP", "USD", yahooSymbol = "GBPUSD=X", frankfurterBase = "GBP", frankfurterQuote = "USD", defaultSpreadBps = 1.6, pipPrecision = 5),
        MarketAsset("USD/JPY", "US Dollar / Japanese Yen", AssetCategory.FOREX, "USD", "JPY", yahooSymbol = "USDJPY=X", frankfurterBase = "USD", frankfurterQuote = "JPY", defaultSpreadBps = 1.4, pipPrecision = 3),
        MarketAsset("USD/CHF", "US Dollar / Swiss Franc", AssetCategory.FOREX, "USD", "CHF", yahooSymbol = "USDCHF=X", frankfurterBase = "USD", frankfurterQuote = "CHF", defaultSpreadBps = 1.8, pipPrecision = 5),
        MarketAsset("AUD/USD", "Australian Dollar / US Dollar", AssetCategory.FOREX, "AUD", "USD", yahooSymbol = "AUDUSD=X", frankfurterBase = "AUD", frankfurterQuote = "USD", defaultSpreadBps = 1.7, pipPrecision = 5),
        MarketAsset("USD/CAD", "US Dollar / Canadian Dollar", AssetCategory.FOREX, "USD", "CAD", yahooSymbol = "USDCAD=X", frankfurterBase = "USD", frankfurterQuote = "CAD", defaultSpreadBps = 1.8, pipPrecision = 5),
        MarketAsset("NZD/USD", "New Zealand Dollar / US Dollar", AssetCategory.FOREX, "NZD", "USD", yahooSymbol = "NZDUSD=X", frankfurterBase = "NZD", frankfurterQuote = "USD", defaultSpreadBps = 2.2, pipPrecision = 5),
    )

    val cryptoAssets = listOf(
        MarketAsset("BTC/USDT", "Bitcoin / Tether", AssetCategory.CRYPTO, "BTC", "USDT", binanceSymbol = "BTCUSDT", krakenPair = "XBTUSDT", defaultSpreadBps = 1.5, pipPrecision = 2),
        MarketAsset("ETH/USDT", "Ethereum / Tether", AssetCategory.CRYPTO, "ETH", "USDT", binanceSymbol = "ETHUSDT", krakenPair = "ETHUSDT", defaultSpreadBps = 1.8, pipPrecision = 2),
        MarketAsset("BNB/USDT", "BNB / Tether", AssetCategory.CRYPTO, "BNB", "USDT", binanceSymbol = "BNBUSDT", krakenPair = null, defaultSpreadBps = 2.2, pipPrecision = 2),
        MarketAsset("SOL/USDT", "Solana / Tether", AssetCategory.CRYPTO, "SOL", "USDT", binanceSymbol = "SOLUSDT", krakenPair = "SOLUSD", defaultSpreadBps = 2.5, pipPrecision = 2),
        MarketAsset("XRP/USDT", "XRP / Tether", AssetCategory.CRYPTO, "XRP", "USDT", binanceSymbol = "XRPUSDT", krakenPair = "XRPUSDT", defaultSpreadBps = 2.8, pipPrecision = 4),
    )

    val allAssets: List<MarketAsset> = cryptoAssets + forexAssets

    fun bySymbol(symbol: String): MarketAsset =
        allAssets.firstOrNull {
            it.symbol.equals(symbol.trim(), ignoreCase = true) ||
                it.binanceSymbol?.equals(symbol.trim(), ignoreCase = true) == true
        } ?: cryptoAssets.first()

    fun findExactOrNull(query: String): MarketAsset? {
        val norm = query.trim().uppercase().replace(" ", "")
        return allAssets.firstOrNull {
            it.symbol.uppercase() == norm ||
                it.symbol.uppercase().replace("/", "") == norm ||
                it.baseCurrency.uppercase() == norm ||
                it.binanceSymbol?.uppercase() == norm
        }
    }
}

data class Candle(
    val timestampMs: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double = 0.0,
    val bid: Double = close,
    val ask: Double = close,
    val spreadBps: Double = 0.0,
    val sourceLabel: String = "",
    val isDemoFixture: Boolean = false
) {
    init {
        require(open > 0.0 && high > 0.0 && low > 0.0 && close > 0.0) { "OHLC prices must be positive." }
        require(high >= low) { "Candle high ($high) cannot be less than low ($low)." }
        require(volume >= 0.0) { "Volume cannot be negative." }
    }
}

data class MarketSnapshot(
    val asset: MarketAsset,
    val timeframe: Timeframe,
    val candles: List<Candle>,
    val lastPrice: Double,
    val bid: Double,
    val ask: Double,
    val spreadBps: Double,
    val changePct: Double,
    val updatedAtMs: Long,
    val status: MarketDataStatus,
    val sourceName: String,
    val errorMessage: String? = null,
    val isDelayed: Boolean = false,
    val volume24hOrLast: Double = 0.0
)

data class WatchlistQuote(
    val asset: MarketAsset,
    val lastPrice: Double,
    val changePct: Double,
    val status: MarketDataStatus,
    val sourceName: String,
    val updatedAtMs: Long
)

data class MarketConditionAlertEvent(
    val id: String,
    val symbol: String,
    val title: String,
    val message: String,
    val severity: String,
    val timestampMs: Long
)
