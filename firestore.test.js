const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_101";
const BOB_UID = "bob_uid_202";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validWorkspacePayload(uid, overrides = {}) {
  const past = new Date(Date.now() - 2000);
  return {
    userId: uid,
    displayName: "Alice Trader",
    email: "alice@example.com",
    startingBalanceUsd: 10000.0,
    virtualBalanceUsd: 10000.0,
    realizedPnlUsd: 0.0,
    totalFeesUsd: 0.0,
    emergencyStopActive: false,
    paperAutoModeActive: false,
    consecutiveLosses: 0,
    timezone: "Asia/Dhaka",
    language: "en",
    themeMode: "DARK",
    backendBaseUrl: "",
    aiProviderLabel: "Gemini AI Logic",
    marketDataMode: "LIVE_PUBLIC_API",
    httpsOnlyBrowser: true,
    domainPolicyMode: "ALLOW_ALL_HTTPS",
    allowedDomains: ["tradingview.com"],
    blockedDomains: [],
    maxDailyLossUsd: 500.0,
    maxPositionSizeUsd: 1500.0,
    maxOpenPositions: 5,
    maxPortfolioExposurePct: 40.0,
    maxConsecutiveLosses: 3,
    requireStopLoss: true,
    createdAt: past,
    updatedAt: past,
    ...overrides,
  };
}

function validOrderPayload(uid, overrides = {}) {
  const past = new Date(Date.now() - 2000);
  return {
    userId: uid,
    symbol: "BTC/USDT",
    category: "CRYPTO",
    side: "BUY",
    orderType: "MARKET",
    status: "OPEN",
    quantity: 0.015,
    notionalUsd: 1000.0,
    entryPrice: 66666.67,
    exitPrice: 0.0,
    stopLossPrice: 65000.0,
    takeProfitPrice: 70000.0,
    feeUsd: 1.0,
    spreadBps: 2.0,
    slippageBps: 3.0,
    realizedPnlUsd: 0.0,
    strategyName: "Trend Following",
    analysisId: "ana_1",
    idempotencyKey: "idem_key_1",
    notes: "Simulated breakout entry",
    executedAtMs: Date.now() - 2000,
    closedAtMs: 0,
    createdAt: past,
    updatedAt: past,
    ...overrides,
  };
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  if (testEnv) await testEnv.clearFirestore();
});

test("Unauthenticated user cannot read or write workspace or orders", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set(validWorkspacePayload(ALICE_UID))
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("orders").get()
  );
});

test("Owner can create and update workspace; ghost fields and cross-user writes fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set(validWorkspacePayload(ALICE_UID))
  );

  // Partial update succeeds
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      emergencyStopActive: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Shadow update with ghost field fails
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Cross-user read & write fail
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      virtualBalanceUsd: 99999.0,
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Orders enforce terminal status locking and immutability of ledger transactions", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const orderRef = aliceDb.collection("users").doc(ALICE_UID).collection("orders").doc("ord_1");

  await assertSucceeds(orderRef.set(validOrderPayload(ALICE_UID)));

  // Closing an OPEN order succeeds
  await assertSucceeds(
    orderRef.update({
      status: "CLOSED",
      exitPrice: 68000.0,
      feeUsd: 2.0,
      realizedPnlUsd: 18.0,
      closedAtMs: Date.now() - 500,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Mutating a CLOSED order fails (terminal state lock)
  await assertFails(
    orderRef.update({
      status: "OPEN",
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Deleting an order fails
  await assertFails(orderRef.delete());

  // Immutable transaction ledger allows create, rejects update and delete
  const txRef = aliceDb.collection("users").doc(ALICE_UID).collection("transactions").doc("tx_1");
  await assertSucceeds(
    txRef.set({
      userId: ALICE_UID,
      txType: "VIRTUAL_DEPOSIT",
      amountUsd: 10000.0,
      balanceAfterUsd: 10000.0,
      referenceId: "init",
      description: "Initial virtual balance",
      createdAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(txRef.update({ amountUsd: 50000.0 }));
  await assertFails(txRef.delete());
});

test("Bookmarks, history, analyses, strategies, and audit logs isolate per user", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const past = new Date(Date.now() - 1500);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("bookmarks").doc("bm_1").set({
      userId: ALICE_UID,
      title: "TradingView",
      url: "https://www.tradingview.com",
      category: "Charts",
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("bookmarks").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("bookmarks").get()
  );

  // Reject @DocumentId `id` inside payload
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("bookmarks").doc("bm_2").set({
      id: "bm_2",
      userId: ALICE_UID,
      title: "Bad",
      url: "https://example.com",
      category: "Research",
      createdAt: past,
      updatedAt: past,
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("auditLogs").doc("log_1").set({
      userId: ALICE_UID,
      eventType: "KILL_SWITCH",
      severity: "CRITICAL",
      message: "Future timestamp attack",
      createdAt: new Date(Date.now() + 60000),
    })
  );
});

test("Sports predictions reject >=90% certainty claims and virtual bets lock after settlement", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const past = new Date(Date.now() - 1500);

  // SportsConfig create & update
  const cfgRef = aliceDb.collection("users").doc(ALICE_UID).collection("sportsConfig").doc("default");
  await assertSucceeds(
    cfgRef.set({
      userId: ALICE_UID,
      selectedProviders: ["ESPN_PUBLIC", "THE_ODDS_API"],
      preferredSports: ["FOOTBALL", "CRICKET", "TENNIS", "BASKETBALL"],
      maxBetStakeUsd: 250.0,
      maxOpenVirtualBets: 6,
      maxSportsDailyLossUsd: 500.0,
      liveAutoRefresh: true,
      createdAt: past,
      updatedAt: past,
    })
  );
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("sportsConfig").doc("default").get());

  // Valid prediction passes
  const predRef = aliceDb.collection("users").doc(ALICE_UID).collection("sportsPredictions").doc("pred_1");
  await assertSucceeds(
    predRef.set({
      userId: ALICE_UID,
      matchId: "espn_401",
      matchTitle: "Arsenal vs Chelsea",
      sport: "FOOTBALL",
      league: "Premier League",
      predictedOutcome: "Arsenal Win",
      homeProbPct: 52.4,
      drawProbPct: 24.1,
      awayProbPct: 23.5,
      modelConfidencePct: 68,
      uncertaintyPct: 14.5,
      sufficiencyStatus: "SUFFICIENT",
      valueSummary: "Positive value vs 2.15 decimal odds",
      reasoning: ["Home unbeaten in 5 matches", "Superior expected-goal differential"],
      uncertaintyNote: "Injury rotation risk remains.",
      oddsProvider: "ESPN Pickcenter",
      dataSource: "ESPN Public Scoreboard",
      providerUsed: "Gemini 4 Hydrogen",
      createdAt: past,
      updatedAt: past,
    })
  );

  // Prediction claiming >= 90% winning probability is rejected by Firestore rules
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("sportsPredictions").doc("pred_bad").set({
      userId: ALICE_UID,
      matchId: "espn_402",
      matchTitle: "Team A vs Team B",
      sport: "FOOTBALL",
      league: "Premier League",
      predictedOutcome: "Team A Win",
      homeProbPct: 92.0,
      drawProbPct: 4.0,
      awayProbPct: 4.0,
      modelConfidencePct: 95,
      uncertaintyPct: 2.0,
      sufficiencyStatus: "SUFFICIENT",
      valueSummary: "Guaranteed win claim",
      reasoning: ["Forbidden certainty"],
      uncertaintyNote: "None",
      oddsProvider: "Test",
      dataSource: "Test",
      providerUsed: "Test",
      createdAt: past,
      updatedAt: past,
    })
  );

  // Virtual bet lifecycle: create OPEN -> settle WON -> further mutation fails
  const betRef = aliceDb.collection("users").doc(ALICE_UID).collection("virtualBets").doc("bet_1");
  await assertSucceeds(
    betRef.set({
      userId: ALICE_UID,
      matchId: "espn_401",
      matchTitle: "Arsenal vs Chelsea",
      sport: "FOOTBALL",
      market: "1X2",
      selectedOutcome: "Arsenal Win",
      oddsProvider: "ESPN Pickcenter",
      oddsDecimal: 2.15,
      stakeUsd: 100.0,
      potentialReturnUsd: 215.0,
      predictedProbPct: 52.4,
      status: "OPEN",
      settledPnlUsd: 0.0,
      predictionId: "pred_1",
      idempotencyKey: "bet_idem_1",
      notes: "Value edge +5.9%",
      placedAtMs: Date.now() - 1000,
      settledAtMs: 0,
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    betRef.update({
      status: "WON",
      settledPnlUsd: 115.0,
      settledAtMs: Date.now() - 200,
      updatedAt: new Date(Date.now() - 200),
    })
  );

  await assertFails(
    betRef.update({
      status: "OPEN",
      updatedAt: new Date(Date.now() - 100),
    })
  );
  await assertFails(betRef.delete());
});

test("Workspace watchlistSymbols and owner-isolated priceAlerts enforce validation rules", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const past = new Date(Date.now() - 1500);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set(
      validWorkspacePayload(ALICE_UID, { watchlistSymbols: ["BTC/USDT", "EUR/USD"] })
    )
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      watchlistSymbols: ["BTC/USDT", "ETH/USDT", "EUR/USD", "GBP/USD"],
      updatedAt: new Date(Date.now() - 300),
    })
  );

  const alertRef = aliceDb.collection("users").doc(ALICE_UID).collection("priceAlerts").doc("alert_1");
  await assertSucceeds(
    alertRef.set({
      userId: ALICE_UID,
      symbol: "BTC/USDT",
      direction: "ABOVE",
      targetPrice: 90000.0,
      enabled: true,
      triggered: false,
      triggeredAtMs: 0,
      note: "Breakout level",
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    alertRef.update({
      triggered: true,
      enabled: false,
      triggeredAtMs: Date.now() - 200,
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Invalid targetPrice <= 0 rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("priceAlerts").doc("alert_bad_price").set({
      userId: ALICE_UID,
      symbol: "EUR/USD",
      direction: "BELOW",
      targetPrice: 0.0,
      enabled: true,
      triggered: false,
      triggeredAtMs: 0,
      note: "",
      createdAt: past,
      updatedAt: past,
    })
  );

  // Invalid direction rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("priceAlerts").doc("alert_bad_dir").set({
      userId: ALICE_UID,
      symbol: "EUR/USD",
      direction: "SIDEWAYS",
      targetPrice: 1.05,
      enabled: true,
      triggered: false,
      triggeredAtMs: 0,
      note: "",
      createdAt: past,
      updatedAt: past,
    })
  );

  // Cross-user access fails
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("priceAlerts").doc("alert_1").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("priceAlerts").doc("alert_1").delete()
  );

  // Owner delete succeeds
  await assertSucceeds(alertRef.delete());
});

