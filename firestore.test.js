const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";
const CHARLIE_UID = "charlie_789";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastDate(msOffset = 2000) {
  return new Date(Date.now() - msOffset);
}

function makeChatPayload(overrides = {}) {
  const now = pastDate(5000);
  return {
    chatType: "direct",
    title: "",
    createdBy: ALICE_UID,
    memberUids: [ALICE_UID, BOB_UID],
    adminUids: [ALICE_UID, BOB_UID],
    memberNames: { [ALICE_UID]: "Alice", [BOB_UID]: "Bob" },
    lastMessageText: "Hey Bob",
    lastMessageSenderId: ALICE_UID,
    lastMessageSenderName: "Alice",
    lastMessageType: "text",
    lastMessageAt: now,
    disappearingHours: 0,
    typingUids: [],
    readAtMap: { [ALICE_UID]: now },
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function makeMessagePayload(chatId, overrides = {}) {
  const now = pastDate(3000);
  return {
    chatId,
    senderId: ALICE_UID,
    senderName: "Alice",
    memberUids: [ALICE_UID, BOB_UID],
    messageType: "text",
    text: "Hello from Relay",
    reactions: {},
    edited: false,
    deleted: false,
    createdAt: now,
    updatedAt: now,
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
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users are rejected on all collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("publicProfiles").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("chats").where("memberUids", "array-contains", ALICE_UID).get());
  await assertFails(
    unauthDb.collection("publicProfiles").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      handle: "alice",
      statusNote: "Available",
      online: true,
      createdAt: pastDate(),
      updatedAt: pastDate(),
    })
  );
});

test("Public profiles & private user PII isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = pastDate();

  // Owner can create public profile and private account doc
  await assertSucceeds(
    aliceDb.collection("publicProfiles").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice Chen",
      handle: "alice",
      statusNote: "In Focus",
      online: true,
      lastSeenAt: now,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "alice@example.com",
      readReceipts: true,
      themeMode: "system",
      mutedChatIds: [],
      pinnedChatIds: [],
      archivedChatIds: [],
      createdAt: now,
      updatedAt: now,
    })
  );

  // Bob can read Alice's public profile (no PII) but CANNOT read or write Alice's private /users/{uid} PII
  await assertSucceeds(bobDb.collection("publicProfiles").doc(ALICE_UID).get());
  await assertSucceeds(bobDb.collection("publicProfiles").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(aliceDb.collection("users").get());
  await assertFails(
    bobDb.collection("publicProfiles").doc(ALICE_UID).update({
      displayName: "Hacked",
      updatedAt: pastDate(500),
    })
  );

  // Reject ghost fields and future timestamps
  await assertFails(
    bobDb.collection("publicProfiles").doc(BOB_UID).set({
      userId: BOB_UID,
      displayName: "Bob",
      handle: "bob",
      statusNote: "",
      online: true,
      isAdmin: true,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(
    bobDb.collection("publicProfiles").doc(BOB_UID).set({
      userId: BOB_UID,
      displayName: "Bob",
      handle: "bob",
      statusNote: "",
      online: true,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: now,
    })
  );
});

test("Chats: member-scoped queries, action updates, and outsider denial", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const chatId = "direct_alice_bob";

  await assertSucceeds(aliceDb.collection("chats").doc(chatId).set(makeChatPayload()));

  // Filtered member query succeeds for Alice & Bob; unfiltered query fails; Charlie denied
  await assertSucceeds(aliceDb.collection("chats").where("memberUids", "array-contains", ALICE_UID).get());
  await assertSucceeds(bobDb.collection("chats").doc(chatId).get());
  await assertFails(aliceDb.collection("chats").get());
  await assertFails(charlieDb.collection("chats").doc(chatId).get());
  await assertFails(charlieDb.collection("chats").where("memberUids", "array-contains", ALICE_UID).get());

  // Bob can mark read and update typing
  await assertSucceeds(
    bobDb.collection("chats").doc(chatId).update({
      readAtMap: { [ALICE_UID]: pastDate(5000), [BOB_UID]: pastDate(500) },
      updatedAt: pastDate(500),
    })
  );

  // Reject immutable createdBy modification or ghost field
  await assertFails(
    bobDb.collection("chats").doc(chatId).update({
      createdBy: BOB_UID,
      updatedAt: pastDate(400),
    })
  );
});

test("Messages: create, quote-reply, edit/unsend, reactions, poll voting, and security bounds", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const chatId = "chat_room_1";
  const msgId = "msg_1";
  const pollId = "poll_1";

  await assertSucceeds(aliceDb.collection("chats").doc(chatId).set(makeChatPayload()));

  // Alice creates a message
  await assertSucceeds(
    aliceDb.collection("chats").doc(chatId).collection("messages").doc(msgId).set(makeMessagePayload(chatId))
  );

  // Bob reads via memberUids-filtered query; unfiltered subcollection list fails; Charlie denied
  await assertSucceeds(
    bobDb.collection("chats").doc(chatId).collection("messages").where("memberUids", "array-contains", BOB_UID).get()
  );
  await assertFails(bobDb.collection("chats").doc(chatId).collection("messages").get());
  await assertFails(charlieDb.collection("chats").doc(chatId).collection("messages").doc(msgId).get());

  // Bob can react to Alice's message, but CANNOT edit Alice's message text
  await assertSucceeds(
    bobDb.collection("chats").doc(chatId).collection("messages").doc(msgId).update({
      reactions: { "👍": [BOB_UID] },
      updatedAt: pastDate(500),
    })
  );
  await assertFails(
    bobDb.collection("chats").doc(chatId).collection("messages").doc(msgId).update({
      text: "Tampered text",
      edited: true,
      updatedAt: pastDate(400),
    })
  );

  // Alice can edit her own message
  await assertSucceeds(
    aliceDb.collection("chats").doc(chatId).collection("messages").doc(msgId).update({
      text: "Hello from Relay (updated)",
      edited: true,
      updatedAt: pastDate(300),
    })
  );

  // Poll message creation and Bob voting
  await assertSucceeds(
    aliceDb.collection("chats").doc(chatId).collection("messages").doc(pollId).set(
      makeMessagePayload(chatId, {
        messageType: "poll",
        text: "Lunch spot?",
        pollQuestion: "Lunch spot?",
        pollOptions: ["Ramen", "Tacos", "Sushi"],
        pollVotes: { "0": [ALICE_UID] },
      })
    )
  );
  await assertSucceeds(
    bobDb.collection("chats").doc(chatId).collection("messages").doc(pollId).update({
      pollVotes: { "0": [ALICE_UID], "2": [BOB_UID] },
      updatedAt: pastDate(200),
    })
  );

  // Reject @DocumentId `id` field inside payload
  await assertFails(
    aliceDb.collection("chats").doc(chatId).collection("messages").doc("msg_bad_id").set(
      makeMessagePayload(chatId, { id: "msg_bad_id" })
    )
  );
});
