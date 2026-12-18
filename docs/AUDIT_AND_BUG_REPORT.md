# NEXUS AI — Complete Technical Audit & Bug Report

Generated as part of the full debugging, live-data integration, and AI activation audit for **NEXUS AI** (`/app/applet`).

---

## Audit Scope
- **Android Client (`/app/src/main/java/com/example/`)**: Compose UI screens, `NexusViewModel`, `SportsViewModel`, `MarketDataRepository`, `AiResearchRepository`, `SportsAiRepository`, `WorkspaceRepository`, `NotificationHelper`, `StrategyBacktester`, `RiskEngine`, `BackendSyncClient`, `AndroidManifest.xml`.
- **Firebase Schema & Security (`/firestore.rules`, `/firebase-blueprint.json`, `/firestore.test.js`)**: Persistence entities, access control, watchlist & price alert rules deployed to Firebase project `gen-lang-client-0037385509`.
- **Companion Backend (`/backend/`)**: FastAPI endpoints, `market_data.py`, `ai_provider.py`, `paper_engine.py`, `worker.py`, `sports_service.py`, `sports_analytics.py`.

---

## Verification Summary
| Suite | Scope Verified | Result |
| :--- | :--- | :--- |
| Android Compilation (`compile_applet`) | Full Debug Kotlin + Compose + Google Services + KSP build | **PASSED** (`Build succeeded`) |
| Android JVM + Robolectric (`./gradlew :app:testDebugUnitTest`) | 25 unit & UI tests (`NexusCoreEngineTest`, `NexusBugFixVerificationTest`, `SportsCoreEngineTest`, `NexusUiRobolectricTest`, `ExampleUnitTest`, `ExampleRobolectricTest`) | **PASSED** (25 / 25 passed) |
| Firestore Rules Emulator (`node --test firestore.test.js`) | Deployed & tested owner isolation, terminal order/bet locks, `< 90%` sports cap, `watchlistSymbols`, and `priceAlerts` rules | **PASSED** (6 / 6 passed) |
| Backend Python Core (`unittest discover`) | 15 tests (`test_backend_core.py`, `test_sports_extension.py`): live Binance/Yahoo/Frankfurter parsing, non-demo error gating, Gemini REST JSON & error handling, risk/settlement math, `py_compile` on all modules | **PASSED** (14 passed, 1 FastAPI `TestClient` integration test skipped in stdlib-only container) |

---

## Identified Bugs & Applied Fixes

### BUG-01: Interactive AI Assistant Chat & Command Runner Missing; Errors Not Actionable
- **Affected Feature**: AI Assistant Chat, AI Quick Commands, Market Report Q&A (`AiResearchRepository.kt`, `AiEngineScreen.kt`, `NexusViewModel.kt`).
- **Bug Description**: The app only supported a one-shot structured market JSON summary (`analyzeMarket`). Users could not ask conversational questions, run natural commands (e.g. switch asset/timeframe, explain RSI/MACD/volatility, evaluate risk), or receive streaming analytical explanations.
- **Root Cause**: `AiResearchRepository` lacked conversational `Firebase.ai` `startChat` + `sendMessageStream` integration; `NexusViewModel` and `AiEngineScreen` had no chat state, prompt command routing (and initial naive token matching collided `USD` inside `NZD/USD`), or persistent error card when AI services fail.
- **Fix Applied**: Added `AiChatMessage`, `AiChatContext`, two-pass `AiCommandInterpreter`, and `AiAnalysisProvider.streamChat` implemented in `FirebaseGeminiAiProvider` using `gemini-4-hydrogen` (`ThinkingLevel.LOW`) with failover to `gemini-3.5-flash-lite` (`ThinkingLevel.MINIMAL`). Injected live multi-timeframe market + position + watchlist context, wired command execution, and surfaced explicit `aiError` / `chatError` cards (`ai_chat_error_box`, `ai_provider_error_card`) with zero hardcoded fallback text.
- **Test Result**: **PASSED** — Verified by `NexusBugFixVerificationTest.ai command interpreter resolves crypto, forex, timeframes, and analyze trigger` (two-pass matching resolves `NZD/USD` cleanly without `USD/JPY` collision) and `NexusUiRobolectricTest.ai engine screen shows Analyze Now, live feed error card, signal card, and interactive AI chat`.

### BUG-02: Silent Fabricated Demo Data Fallback in Live Market Mode
- **Affected Feature**: Live Forex & Crypto Market Data, Charts, Technical Indicators, Strategy Signals (`MarketDataRepository.kt`, `NexusViewModel.kt`).
- **Bug Description**: When `MarketFeedMode.LIVE_PUBLIC_API` was active and live HTTP endpoints failed, timed out, or returned incomplete candles, `MarketDataRepository.fetchSnapshot` silently fell back to `HistoricalDemoFixtureProvider` synthetic data. `NexusViewModel` then computed RSI/MACD/Bollinger/Signals on fabricated prices as if they were live.
- **Root Cause**: Unconditional fallback block inside `MarketDataRepository.fetchSnapshot` regardless of `forceDemo` flag, plus missing multi-provider redundancy for Crypto and intraday Forex OHLC.
- **Fix Applied**: Added `MarketDataStatus.ERROR`, removed silent synthetic fallback when `forceDemo == false`, implemented multi-provider Crypto (`Binance` -> `Kraken` -> `CoinGecko` with staleness check) and all 7 Forex pairs (`EUR/USD`, `GBP/USD`, `USD/JPY`, `USD/CHF`, `AUD/USD`, `USD/CAD`, `NZD/USD` via `Yahoo Finance FX` -> `Frankfurter ECB Reference` with delayed/stale markers), and blocked directional strategy signals on `ERROR` or `STALE` live snapshots.
- **Test Result**: **PASSED** — Verified by `NexusBugFixVerificationTest.supported markets expose all 7 required forex pairs and 5 crypto pairs`, `NexusBugFixVerificationTest.market data repository returns explicit ERROR in live mode when upstream APIs fail`, and `NexusUiRobolectricTest` `market_error_card` verification.

### BUG-03: "Analyze Now" Single-Timeframe Only & Missing Entry Zone / Data Timestamp
- **Affected Feature**: Functional AI Trading Analysis & Strategy Signals (`NexusViewModel.kt`, `StrategyBacktester.kt`, `MarketModels.kt`, `AiEngineScreen.kt`, `AppStrings.kt`).
- **Bug Description**: Tapping analysis only evaluated a single timeframe, omitted explicit Entry Zone (`entryZoneLow..entryZoneHigh`), did not display validated snapshot timestamps prominently alongside recommendations, used a stale button label with leading-space concatenation, and `AiEngineScreen` category tabs could desync from `selectedAsset`.
- **Root Cause**: `runSingleAnalysisCycle` only fetched `_uiState.value.selectedTimeframe`, `StrategySignal` lacked `entryZoneLow`/`entryZoneHigh`, `higherTimeframeSummary`, and `dataTimestampMs`, and `AiEngineScreen` stored `selectedCategory` unkeyed.
- **Fix Applied**: Updated label to `"Analyze Now"` (`AppStrings.startAnalysis` + `Spacer`), upgraded `startAiAnalysis()` and `StrategyBacktester.evaluateMultiTimeframeSignal` to fetch primary + higher confluence timeframe (`higherConfluenceTimeframe()`), validate freshness & completeness, compute RSI, MACD, EMA, SMA, Bollinger Bands, ATR, Stochastic & S/R, emit `BUY` / `SELL` / `WAIT` (`SignalAction.HOLD.displayLabel`) with Entry Zone, Stop-Loss, Take-Profit, HTF confluence, confidence, and data timestamp, and keyed `selectedCategory` on `uiState.selectedAsset.symbol`.
- **Test Result**: **PASSED** — Verified by `NexusBugFixVerificationTest.multi timeframe signal evaluator enforces validation gate, entry zone, and HTF confluence` and `NexusUiRobolectricTest.ai engine screen shows Analyze Now, live feed error card, signal card, and interactive AI chat`.

### BUG-04: WebSocket Reconnect Ceiling & Missing Forex/Fallback Continuous Monitoring
- **Affected Feature**: Real-Time Market Monitoring, Connection Status, Live Ticker Loop (`MarketDataRepository.kt`, `NexusViewModel.kt`, `HomeScreen.kt`).
- **Bug Description**: `observeLiveCryptoTicker` stopped permanently after `reconnectAttempt >= 6`. Forex pairs and disconnected Crypto feeds had zero periodic polling, no Start/Pause monitoring control, no Last Successful Update timestamp, and no significant market condition alerts.
- **Root Cause**: Bounded `while (currentCoroutineContext().isActive && reconnectAttempt < 6)` loop in WebSocket listener and lack of `observePollingMarketMonitor` for non-WS assets/fallbacks.
- **Fix Applied**: Removed the 6-attempt retry ceiling in `observeLiveCryptoTicker` (exponential backoff capped at 30s), added `observePollingMarketMonitor` on `MarketDataProvider` for continuous Forex & Crypto REST polling, added `toggleLiveMonitoring()` controls, `lastSuccessfulUpdateMs`, and market condition alert detection (target hits, RSI `<=30`/`>=70`, `>=2.5%` move).
- **Test Result**: **PASSED** — Verified by `NexusUiRobolectricTest.home screen renders watchlist card, monitor toggle, and price alerts card` (`home_toggle_monitor_button` callback and status rendering).

### BUG-05: Missing Watchlist, Price Alerts & Alert Notifications
- **Affected Feature**: Dashboard Watchlist, Price Alerts, Push/Local Notifications (`FirestoreModels.kt`, `WorkspaceRepository.kt`, `NotificationHelper.kt`, `AndroidManifest.xml`, `HomeScreen.kt`, `AiEngineScreen.kt`, `firestore.rules`).
- **Bug Description**: Users had no persistent multi-asset Watchlist ticker strip, no ability to create `ABOVE`/`BELOW` price alerts, and no notification channel/permission flow when alerts or market conditions triggered.
- **Root Cause**: Watchlist symbols and `users/{userId}/priceAlerts/{alertId}` schema, Firestore rules, notification permission (`POST_NOTIFICATIONS`), and UI panels were not implemented.
- **Fix Applied**: Added optional `watchlistSymbols` to `UserWorkspaceDoc` and `PriceAlertDoc` subcollection with zero-trust Firestore rules (`firestore.rules` + `firebase-blueprint.json`, deployed via `DeployRules`), `POST_NOTIFICATIONS` manifest permission + runtime prompt, `AndroidAlertNotifier` (`NotificationHelper.kt`), live watchlist quote refresh, and Watchlist + Price Alert management UI.
- **Test Result**: **PASSED** — Verified by `firestore.test.js` (`Workspace watchlistSymbols and owner-isolated priceAlerts enforce validation rules`) and `NexusUiRobolectricTest.home screen renders watchlist card, monitor toggle, and price alerts card`.

### BUG-06: Sports AI Silently Masks AI Service Failures
- **Affected Feature**: Sports Prediction AI & Error Reporting (`SportsAiRepository.kt`, `SportsViewModel.kt`, `SportsAiScreen.kt`).
- **Bug Description**: When Firebase Gemini failed, `FirebaseGeminiSportsProvider.generatePrediction` swallowed the exception and returned `Result.success(...)` disguised with a fallback label; furthermore `SportsAiScreen` hid `aiErrorMessage` when no match was selected.
- **Root Cause**: `catch (e: Exception)` block returned `Result.success` masking failure cause, and `sports_ai_error_card` was nested inside the `match != null` branch.
- **Fix Applied**: Returned `Result.failure(...)` from `FirebaseGeminiSportsProvider` on Gemini failure while preserving `< 90%` win probability cap & `"Insufficient Data"` guard, surfaced `aiErrorMessage` in `SportsUiState`, and rendered `sports_ai_error_card` prominently above the match panel.
- **Test Result**: **PASSED** — Verified by `SportsCoreEngineTest` and `NexusUiRobolectricTest.sports ai screen surfaces explicit error card when AI service fails`.

### BUG-07: Companion Backend Mock-Only Market Feeds, Fake-Only AI Provider & Missing Endpoints
- **Affected Feature**: Companion FastAPI Service (`/backend/app/main.py`, `market_data.py`, `ai_provider.py`, `worker.py`, `schemas.py`, `config.py`).
- **Bug Description**:
  1. `GET /api/v1/markets/{symbol}/snapshot`, `/ws/realtime`, `/api/v1/ai/analyze`, and `worker.py` returned deterministic sine-wave demo candles instead of live Binance/Kraken/CoinGecko/Yahoo/Frankfurter prices, and `ALLOW_DEMO_FALLBACK` defaulted to `"true"`.
  2. `ai_provider.py` only had `RuleCalibratedResearchProvider` returning hardcoded strings with zero Gemini API requests and no `/api/v1/ai/chat` endpoint.
  3. Paper trading lacked `POST /api/v1/paper/orders/{order_id}/close` and `GET /api/v1/paper/orders` even though `settle_simulated_close()` existed.
- **Root Cause**: Initial backend prototype shipped with stub generators and lacked async HTTP clients for market APIs and Gemini REST, plus incomplete paper/AI route wiring.
- **Fix Applied**: Set `ALLOW_DEMO_FALLBACK` default to `"false"`, implemented async live market data fetching in `market_data.py` (Binance/Kraken/CoinGecko + Yahoo/Frankfurter with `is_live` / `is_stale` and strict non-demo outage gating), real `GeminiRestAiProvider` (`analyze` + `chat`) raising `AiServiceUnavailableError` (HTTP 503) when unconfigured/unreachable, updated `worker.py` & `/ws/realtime` to stream live ticks/errors, and added `/api/v1/ai/chat`, `/api/v1/paper/orders`, and `/api/v1/paper/orders/{order_id}/close`.
- **Test Result**: **PASSED** — Verified by `backend/tests/test_backend_core.py` (`test_live_mode_market_feed_never_substitutes_demo_candles_on_outage`, `test_live_market_feed_parses_binance_and_yahoo_forex_real_schemas`, `test_gemini_rest_provider_raises_without_key_and_parses_live_json`, and `test_backend_python_modules_compile_cleanly`).
