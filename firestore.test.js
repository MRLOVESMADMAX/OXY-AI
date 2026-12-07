const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_123";
const BOB_UID = "bob_uid_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users cannot read or write any OXY 4.1 collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const past = new Date(Date.now() - 2000);

  await assertFails(unauthDb.collection(`users/${ALICE_UID}/conversations`).get());
  await assertFails(unauthDb.collection(`users/${ALICE_UID}/personas`).get());
  await assertFails(unauthDb.collection(`users/${ALICE_UID}/templates`).get());
  await assertFails(unauthDb.collection(`users/${ALICE_UID}/memories`).get());
  await assertFails(
    unauthDb.doc(`users/${ALICE_UID}/conversations/conv_1`).set({
      userId: ALICE_UID,
      title: "Hack",
      personaId: "oxy_core",
      pinned: false,
      lastMessagePreview: "Hi",
      createdAt: past,
      updatedAt: past,
    })
  );
});

test("Owner can create, list, update, and delete conversations & nested messages (Kotlin-mirrored)", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);
  const updated = new Date(Date.now() - 1000);

  // Create conversation (matches OxyFirestoreRepository payload; NO `id` field)
  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/conversations/conv_1`).set({
      userId: ALICE_UID,
      title: "Build Android Agent",
      personaId: "oxy_core",
      pinned: false,
      lastMessagePreview: "Hello OXY",
      createdAt: created,
      updatedAt: created,
    })
  );

  // List conversations (matches Kotlin .orderBy("updatedAt", DESC))
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/conversations`).orderBy("updatedAt", "desc").get()
  );

  // Partial update conversation (pin + rename + preview)
  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/conversations/conv_1`).update({
      title: "OXY 4.1 Architecture",
      pinned: true,
      lastMessagePreview: "Done!",
      updatedAt: updated,
    })
  );

  // Reject ghost field / @DocumentId `id` injection
  await assertFails(
    aliceDb.doc(`users/${ALICE_UID}/conversations/conv_bad`).set({
      id: "conv_bad",
      userId: ALICE_UID,
      title: "Invalid",
      personaId: "oxy_core",
      pinned: false,
      lastMessagePreview: "",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Reject immutable createdAt modification
  await assertFails(
    aliceDb.doc(`users/${ALICE_UID}/conversations/conv_1`).update({
      createdAt: updated,
      updatedAt: updated,
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.doc(`users/${ALICE_UID}/conversations/conv_future`).set({
      userId: ALICE_UID,
      title: "Future",
      personaId: "oxy_core",
      pinned: false,
      lastMessagePreview: "",
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // Create user message & assistant message with traceSteps and sources
  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/conversations/conv_1/messages/msg_1`).set({
      userId: ALICE_UID,
      role: "user",
      content: "Explain https://github.com/tashfeenahmed/freellmapi",
      toolMode: "GITHUB",
      engineUsed: "OXY Cloud",
      attachmentSummary: "Attached: MainActivity.kt (2 KB)",
      createdAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/conversations/conv_1/messages/msg_2`).set({
      userId: ALICE_UID,
      role: "assistant",
      content: "Here is the repo analysis...",
      toolMode: "GITHUB",
      engineUsed: "gemini-4-hydrogen",
      traceSteps: [{ title: "GitHub Explorer", detail: "Fetched README", status: "DONE", durationMs: 420 }],
      sources: [{ title: "freellmapi", url: "https://github.com/tashfeenahmed/freellmapi" }],
      createdAt: updated,
    })
  );

  // List messages ordered by createdAt
  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/conversations/conv_1/messages`).orderBy("createdAt", "asc").get()
  );

  // Delete conversation
  await assertSucceeds(aliceDb.doc(`users/${ALICE_UID}/conversations/conv_1`).delete());
});

test("Cross-user isolation blocks Bob from reading or modifying Alice's data", async () => {
  const past = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.doc(`users/${ALICE_UID}/conversations/conv_a`).set({
      userId: ALICE_UID,
      title: "Alice Private Chat",
      personaId: "oxy_core",
      pinned: false,
      lastMessagePreview: "Secret",
      createdAt: past,
      updatedAt: past,
    });
    await db.doc(`users/${ALICE_UID}/memories/mem_a`).set({
      userId: ALICE_UID,
      fact: "Lives in Ahmedabad",
      category: "Profile",
      enabled: true,
      createdAt: past,
    });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.doc(`users/${ALICE_UID}/conversations/conv_a`).get());
  await assertFails(bobDb.collection(`users/${ALICE_UID}/conversations`).get());
  await assertFails(
    bobDb.doc(`users/${ALICE_UID}/conversations/conv_a`).update({ title: "Hijacked", updatedAt: new Date(Date.now() - 1000) })
  );
  await assertFails(bobDb.doc(`users/${ALICE_UID}/memories/mem_a`).get());
  await assertFails(
    bobDb.doc(`users/${ALICE_UID}/memories/mem_b`).set({
      userId: BOB_UID,
      fact: "Injected",
      category: "Hack",
      enabled: true,
      createdAt: past,
    })
  );
});

test("Owner can manage personas, templates, and memories with strict schema validation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const past = new Date(Date.now() - 3000);

  // Persona CRUD
  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/personas/p_1`).set({
      userId: ALICE_UID,
      name: "Kotlin Architect",
      tagline: "Compose & Coroutines expert",
      systemPrompt: "You are a senior Android architect.",
      defaultToolMode: "AUTO",
      accentColorKey: "CYAN",
      createdAt: past,
      updatedAt: past,
    })
  );
  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/personas/p_1`).update({
      name: "Kotlin Pro",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  // Invalid enum rejected
  await assertFails(
    aliceDb.doc(`users/${ALICE_UID}/personas/p_bad`).set({
      userId: ALICE_UID,
      name: "Bad",
      tagline: "",
      systemPrompt: "Hi",
      defaultToolMode: "INVALID_MODE",
      accentColorKey: "CYAN",
      createdAt: past,
      updatedAt: past,
    })
  );

  // Template CRUD
  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/templates/t_1`).set({
      userId: ALICE_UID,
      title: "Code Review",
      category: "Coding",
      promptText: "Review this code for bugs and performance.",
      recommendedTool: "AUTO",
      createdAt: past,
    })
  );

  // Memory CRUD
  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/memories/m_1`).set({
      userId: ALICE_UID,
      fact: "Prefer Hinglish explanations with Kotlin code",
      category: "Preference",
      enabled: true,
      createdAt: past,
    })
  );
  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/memories/m_1`).update({ enabled: false })
  );
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/memories`).get());
  await assertSucceeds(aliceDb.doc(`users/${ALICE_UID}/memories/m_1`).delete());
});

test("Owner can use DEEP_RESEARCH mode and edit sent message content", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const past = new Date(Date.now() - 2000);

  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/conversations/conv_dr`).set({
      userId: ALICE_UID,
      title: "Research Thread",
      personaId: "builtin_deep_researcher",
      pinned: false,
      lastMessagePreview: "Initial",
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/conversations/conv_dr/messages/msg_u1`).set({
      userId: ALICE_UID,
      role: "user",
      content: "Original research query",
      toolMode: "DEEP_RESEARCH",
      engineUsed: "OXY 4.1 Local",
      createdAt: past,
    })
  );

  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/conversations/conv_dr/messages/msg_u1`).update({
      content: "Edited research query",
    })
  );
});

test("Owner can save assistant messages with branches and activeBranchIndex (Kotlin-mirrored) and bounds are enforced", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const past = new Date(Date.now() - 2000);

  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/conversations/conv_br`).set({
      userId: ALICE_UID,
      title: "Nearby Bank",
      personaId: "builtin_oxy_core",
      pinned: false,
      lastMessagePreview: "find me nearest bank",
      createdAt: past,
      updatedAt: past,
    })
  );

  // Exact payload from OxyFirestoreRepository.addMessage for assistant role
  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/conversations/conv_br/messages/msg_a1`).set({
      userId: ALICE_UID,
      role: "assistant",
      content: "Here are the nearest banks with distances in km.",
      toolMode: "SEARCH",
      engineUsed: "OXY 4.1 Flagship • 18 tok/s • 1.2s",
      traceSteps: [{ title: "Local Search", detail: "Found 3 banks", status: "DONE", durationMs: 320 }],
      sources: [{ title: "SBI Branch", url: "https://www.openstreetmap.org/?mlat=22.98&mlon=72.59" }],
      branches: [
        {
          content: "Here are the nearest banks with distances in km.",
          engineUsed: "OXY 4.1 Flagship • 18 tok/s • 1.2s",
          traceSteps: [{ title: "Local Search", detail: "Found 3 banks", status: "DONE", durationMs: 320 }],
          sources: [{ title: "SBI Branch", url: "https://www.openstreetmap.org/?mlat=22.98&mlon=72.59" }],
          createdAtMs: Date.now() - 1000,
        },
      ],
      activeBranchIndex: 0,
      createdAt: past,
    })
  );

  // Exact payload from OxyFirestoreRepository.updateMessageBranches
  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/conversations/conv_br/messages/msg_a1`).update({
      content: "Regenerated bank answer.",
      engineUsed: "OXY 4.1 Flagship • 20 tok/s • 1.0s",
      traceSteps: [],
      sources: [],
      branches: [
        { content: "Here are the nearest banks with distances in km.", engineUsed: "OXY 4.1", traceSteps: [], sources: [], createdAtMs: 1 },
        { content: "Regenerated bank answer.", engineUsed: "OXY 4.1", traceSteps: [], sources: [], createdAtMs: 2 },
      ],
      activeBranchIndex: 1,
    })
  );

  // Reject out-of-range activeBranchIndex and oversized branches list (>10)
  await assertFails(
    aliceDb.doc(`users/${ALICE_UID}/conversations/conv_br/messages/msg_a1`).update({
      activeBranchIndex: -1,
    })
  );
  await assertFails(
    aliceDb.doc(`users/${ALICE_UID}/conversations/conv_br/messages/msg_a1`).update({
      activeBranchIndex: 10,
    })
  );
  await assertFails(
    aliceDb.doc(`users/${ALICE_UID}/conversations/conv_br/messages/msg_a1`).update({
      branches: Array.from({ length: 11 }, (_, idx) => ({ content: `b${idx}` })),
    })
  );
});

test("ServerAccessGrants: only ffonlypro@gmail.com can manage grants; users can only check their own verified email", async () => {
  const ownerDb = testEnv
    .authenticatedContext("owner_uid", { email: "ffonlypro@gmail.com", email_verified: true })
    .firestore();
  const friendDb = testEnv
    .authenticatedContext("friend_uid", { email: "friend@gmail.com", email_verified: true })
    .firestore();
  const unverifiedFriendDb = testEnv
    .authenticatedContext("unverified_uid", { email: "friend@gmail.com", email_verified: false })
    .firestore();
  const strangerDb = testEnv
    .authenticatedContext("stranger_uid", { email: "stranger@gmail.com", email_verified: true })
    .firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  const created = new Date(Date.now() - 5000);
  const updated = new Date(Date.now() - 1000);

  // Unauthenticated and non-owner users CANNOT create, list, or delete server access grants
  await assertFails(unauthDb.collection("serverAccessGrants").get());
  await assertFails(strangerDb.collection("serverAccessGrants").get());
  await assertFails(
    strangerDb.doc("serverAccessGrants/stranger@gmail.com").set({
      email: "stranger@gmail.com",
      grantedBy: "ffonlypro@gmail.com",
      note: "Self-escalation attempt",
      active: true,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Super-owner ffonlypro@gmail.com CAN grant, list, update, and revoke server creation access
  await assertSucceeds(
    ownerDb.doc("serverAccessGrants/friend@gmail.com").set({
      email: "friend@gmail.com",
      grantedBy: "ffonlypro@gmail.com",
      note: "Co-host phone",
      active: true,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(ownerDb.collection("serverAccessGrants").orderBy("updatedAt", "desc").get());
  await assertSucceeds(
    ownerDb.doc("serverAccessGrants/friend@gmail.com").update({
      note: "Updated host",
      active: true,
      updatedAt: updated,
    })
  );

  // Verified friend CAN check their own grant doc, but CANNOT list others or read stranger's doc
  await assertSucceeds(friendDb.doc("serverAccessGrants/friend@gmail.com").get());
  await assertFails(friendDb.collection("serverAccessGrants").get());
  await assertFails(strangerDb.doc("serverAccessGrants/friend@gmail.com").get());
  await assertFails(unverifiedFriendDb.doc("serverAccessGrants/friend@gmail.com").get());

  // Non-owner CANNOT update or revoke grants
  await assertFails(
    friendDb.doc("serverAccessGrants/friend@gmail.com").update({
      note: "Tampered",
      updatedAt: updated,
    })
  );
  await assertFails(friendDb.doc("serverAccessGrants/friend@gmail.com").delete());

  // Super-owner CAN revoke grant
  await assertSucceeds(ownerDb.doc("serverAccessGrants/friend@gmail.com").delete());
});

test("TokenUsageMetrics: owner can sync & reset token counters; unauthenticated and cross-user access blocked", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const past = new Date(Date.now() - 2000);

  // Unauthenticated blocked
  await assertFails(unauthDb.doc(`users/${ALICE_UID}/metrics/token_usage`).get());
  await assertFails(
    unauthDb.doc(`users/${ALICE_UID}/metrics/token_usage`).set({
      userId: ALICE_UID,
      lifetimeInputTokens: 100,
      lifetimeOutputTokens: 250,
      lifetimeTurns: 3,
      dailyUsage: "2026-12-06:100,250",
      updatedAt: past,
    })
  );

  // Owner create (exact Kotlin payload)
  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/metrics/token_usage`).set({
      userId: ALICE_UID,
      lifetimeInputTokens: 1200,
      lifetimeOutputTokens: 3400,
      lifetimeTurns: 8,
      dailyUsage: "2026-12-06:1200,3400",
      updatedAt: past,
    })
  );

  // Owner read & overwrite/update sync
  await assertSucceeds(aliceDb.doc(`users/${ALICE_UID}/metrics/token_usage`).get());
  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/metrics/token_usage`).set({
      userId: ALICE_UID,
      lifetimeInputTokens: 1500,
      lifetimeOutputTokens: 4200,
      lifetimeTurns: 9,
      dailyUsage: "2026-12-06:1500,4200",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Owner reset to zero
  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/metrics/token_usage`).set({
      userId: ALICE_UID,
      lifetimeInputTokens: 0,
      lifetimeOutputTokens: 0,
      lifetimeTurns: 0,
      dailyUsage: "",
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Reject negative tokens or future timestamp or unexpected fields
  await assertFails(
    aliceDb.doc(`users/${ALICE_UID}/metrics/token_usage`).set({
      userId: ALICE_UID,
      lifetimeInputTokens: -5,
      lifetimeOutputTokens: 0,
      lifetimeTurns: 0,
      dailyUsage: "",
      updatedAt: past,
    })
  );
  await assertFails(
    aliceDb.doc(`users/${ALICE_UID}/metrics/token_usage`).set({
      userId: ALICE_UID,
      lifetimeInputTokens: 10,
      lifetimeOutputTokens: 10,
      lifetimeTurns: 1,
      dailyUsage: "",
      updatedAt: new Date(Date.now() + 60000),
    })
  );
  await assertFails(
    aliceDb.doc(`users/${ALICE_UID}/metrics/token_usage`).set({
      userId: ALICE_UID,
      lifetimeInputTokens: 10,
      lifetimeOutputTokens: 10,
      lifetimeTurns: 1,
      dailyUsage: "",
      extraField: "hack",
      updatedAt: past,
    })
  );

  // Cross-user isolation: Bob cannot read, write, or delete Alice's token usage
  await assertFails(bobDb.doc(`users/${ALICE_UID}/metrics/token_usage`).get());
  await assertFails(
    bobDb.doc(`users/${ALICE_UID}/metrics/token_usage`).set({
      userId: ALICE_UID,
      lifetimeInputTokens: 999999,
      lifetimeOutputTokens: 999999,
      lifetimeTurns: 999,
      dailyUsage: "",
      updatedAt: past,
    })
  );
  await assertFails(bobDb.doc(`users/${ALICE_UID}/metrics/token_usage`).delete());
});



