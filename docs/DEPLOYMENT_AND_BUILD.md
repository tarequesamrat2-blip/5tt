# NEXUS AI — Build, Deployment & Architecture Guide

## 1. Architecture Summary

- **Android Mobile Client (`/app`)**: Native Kotlin + Jetpack Compose + Material 3 application (`applicationId = com.aistudio.nexusai.krmzpq`) featuring:
  - Isolated multi-tab Android `WebView` research browser (HTTPS-first, domain allow/blocklist, zero JS credential/session bridge).
  - Live market connectors (Binance Spot REST/WebSocket, CoinGecko OHLC fallback, Frankfurter ECB Forex REST) + clearly labeled `DEMO_FIXTURE` fallback.
  - Local Technical Indicator Engine (`SMA`, `EMA 20/50/200`, `RSI`, `MACD`, `Bollinger Bands`, `ATR`, `Stochastic`, Support/Resistance, Volume Ratio), Walk-Forward 60/20/20 Backtester, Fail-Closed Risk Engine, and Analytics Calculator.
  - Firebase Authentication (Google Sign-In via Credential Manager), Cloud Firestore (`ai-studio-android-nexusai-5c5295ac-6b09-42ad-949c-44f4b70d9fee`), Firebase App Check, and Firebase AI Logic (`Gemini` structured market research).
- **Companion Backend (`/backend`)**: Python FastAPI + SQLAlchemy + Alembic (26 PostgreSQL tables across `001_initial_schema` and `002_sports_extension`) + Redis + Background Worker + WebSocket channels (`/ws/realtime`, `/ws/sports`), ready for web dashboard expansion and self-hosted synchronization.
- **Sports Analysis & Virtual Betting Intelligence (`/app` + `/backend`)**:
  - Covers Football, Cricket, Tennis, Basketball, and Other major sports (NHL, MLB, UFC) via authorized ESPN Public Scoreboard/Standings/Pickcenter feeds and optional **The Odds API** (`THE_ODDS_API_KEY`) / **API-Sports** (`API_SPORTS_KEY`) configured in the **Secrets panel in AI Studio** (never hardcoded; no betting passwords, cookies, or CAPTCHA/2FA bypasses).
  - Calibrated **Sports AI Prediction Engine** strictly caps single-outcome probabilities and model confidence below **90%**, explicitly distinguishes model confidence and uncertainty from outcome probabilities, detects positive value edges vs. market implied odds, and displays **Insufficient Data** / **Live Data Unavailable** rather than fabricating scores or statistics.
  - **Virtual Betting Simulator** deducts and settles purely in **Virtual USD** with bankroll risk controls (max stake, max open bets, daily loss cap, kill switch), Daily/Weekly/Monthly ROI reports, and atomic Firestore / PostgreSQL ledger recording.

---

## 2. Running the Companion Backend (Docker Compose)

1. Navigate to the backend directory and configure environment variables:
   ```bash
   cd backend
   cp .env.example .env
   ```
   Set `GOOGLE_APPLICATION_CREDENTIALS` if verifying Firebase ID tokens against your Firebase project, optionally set `GEMINI_API_KEY` for server-side Gemini routing, and optionally set `THE_ODDS_API_KEY` / `API_SPORTS_KEY` for multi-bookmaker odds comparison.

2. Start PostgreSQL 16, Redis 7, FastAPI API (`:8000`), and the background worker:
   ```bash
   docker compose up --build -d
   ```
   The `api` service automatically runs `alembic upgrade head` (applying both `001_initial_schema` and `002_sports_extension`) before starting `uvicorn app.main:app`.

3. Verify backend health & Sports endpoints:
   ```bash
   curl http://localhost:8000/health
   # Sports endpoints (require Firebase Bearer token):
   # GET  /api/v1/sports/matches?sport=FOOTBALL
   # GET  /api/v1/sports/matches/{match_id}
   # GET  /api/v1/sports/odds/{match_id}
   # POST /api/v1/sports/predict
   # GET/POST /api/v1/sports/virtual-bets
   # POST /api/v1/sports/virtual-bets/{bet_id}/settle
   # GET  /api/v1/sports/reports
   # GET/PUT /api/v1/sports/providers
   # WS   /ws/sports?sport=FOOTBALL
   ```

4. Run backend unit tests:
   ```bash
   python3 -m unittest discover -s tests -v
   ```

5. Connecting the Android app to your HTTPS backend:
   Open **Settings → Companion FastAPI Backend**, enter your `https://` backend URL, and tap **Save & Check Health**.

---

## 3. Building & Installing the Android APK

1. Build the debug APK:
   ```bash
   ./gradlew :app:assembleDebug
   ```
   Output path: `app/build/outputs/apk/debug/app-debug.apk`

2. Build a release APK or Android App Bundle (AAB):
   ```bash
   ./gradlew :app:assembleRelease
   ./gradlew :app:bundleRelease
   ```

3. Run all Android JVM unit and Robolectric Compose UI tests:
   ```bash
   ./gradlew :app:testDebugUnitTest
   ```

4. Install on an Android device via ADB (if developing locally):
   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

---

## 4. Safety & Compliance Notice

- NEXUS AI is strictly a **market research, sports analytics, and virtual paper simulation platform** ($10,000 Virtual USD default).
- No real-money brokerage execution, real-money wagering, deposits, withdrawals, or automated browser clicks on trading/betting sites are implemented or permitted.
- Predictions never claim or guarantee >= 90% win probability.
