package com.example.ui.i18n

data class AppLocalizedStrings(
    val homeTab: String,
    val browserTab: String,
    val aiEngineTab: String,
    val sportsTab: String,
    val historyTab: String,
    val settingsTab: String,
    val virtualBalanceLabel: String,
    val todayPnlLabel: String,
    val totalPnlLabel: String,
    val openPositionsLabel: String,
    val completedTradesLabel: String,
    val winRateLabel: String,
    val startAnalysis: String,
    val startPaperAuto: String,
    val stopEngine: String,
    val emergencyStop: String,
    val simulationBanner: String,
)

object AppStrings {
    private val english = AppLocalizedStrings(
        homeTab = "Home",
        browserTab = "Browser",
        aiEngineTab = "AI Engine",
        sportsTab = "Sports",
        historyTab = "History",
        settingsTab = "Settings",
        virtualBalanceLabel = "Virtual Portfolio Balance",
        todayPnlLabel = "Today's Sim P/L",
        totalPnlLabel = "Total Sim P/L",
        openPositionsLabel = "Active Positions",
        completedTradesLabel = "Completed Trades",
        winRateLabel = "Win Rate",
        startAnalysis = "Analyze Now",
        startPaperAuto = "START PAPER AUTO MODE",
        stopEngine = "STOP ENGINE",
        emergencyStop = "EMERGENCY STOP",
        simulationBanner = "SIMULATION ONLY • Virtual Portfolio • No Real-Money Orders"
    )

    private val bengali = AppLocalizedStrings(
        homeTab = "হোম",
        browserTab = "ব্রাউজার",
        aiEngineTab = "এআই ইঞ্জিন",
        sportsTab = "স্পোর্টস",
        historyTab = "ইতিহাস",
        settingsTab = "সেটিংস",
        virtualBalanceLabel = "ভার্চুয়াল পোর্টফোলিও ব্যালেন্স",
        todayPnlLabel = "আজকের সিমুলেটেড P/L",
        totalPnlLabel = "মোট সিমুলেটেড P/L",
        openPositionsLabel = "সক্রিয় পজিশন",
        completedTradesLabel = "সম্পন্ন ট্রেড",
        winRateLabel = "উইন রেট",
        startAnalysis = "বিশ্লেষণ শুরু করুন",
        startPaperAuto = "পেপার অটো মোড চালু",
        stopEngine = "ইঞ্জিন বন্ধ করুন",
        emergencyStop = "জরুরি স্টপ",
        simulationBanner = "শুধুমাত্র সিমুলেশন • ভার্চুয়াল অ্যাকাউন্ট • কোনো বাস্তব ট্রেড নয়"
    )

    fun forLanguage(langCode: String): AppLocalizedStrings =
        if (langCode.lowercase() == "bn") bengali else english
}
