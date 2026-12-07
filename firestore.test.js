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

function validBotConfigPayload(uid) {
  const now = new Date(Date.now() - 1000);
  return {
    userId: uid,
    affiliateId: "1839201920",
    affiliateId2: "1948572019",
    subId: "whatsapp_vip",
    shopeeAppId: "",
    shopeeAppId2: "",
    whatsappChannel: "INTENT",
    whatsappRecipient: "5511999999999",
    whatsappRecipient2: "1203630123456789@g.us",
    whatsappRecipient3: "",
    whatsappPhoneNumberId: "",
    webhookUrl: "",
    minDiscountPercent: 20,
    checkIntervalMinutes: 15,
    botEnabled: true,
    messageTemplate: "🔥 {TITLE}\n💰 Por R$ {PRICE} ({DISCOUNT}% OFF)\n👉 {LINK}",
    createdAt: now,
    updatedAt: now,
  };
}

function validProductPayload(uid) {
  const now = new Date(Date.now() - 1000);
  return {
    userId: uid,
    title: "Fone Bluetooth TWS Pro",
    productUrl: "https://shopee.com.br/Fone-Bluetooth-i.12345.67890",
    affiliateUrl: "https://s.shopee.com.br/an_redir?origin_link=https%3A%2F%2Fshopee.com.br%2FFone-Bluetooth-i.12345.67890&affiliate_id=1839201920",
    imageUrl: "https://cf.shopee.com.br/file/sample.jpg",
    category: "Eletrônicos",
    currentPrice: 79.9,
    originalPrice: 149.9,
    targetPrice: 89.9,
    discountPercent: 47,
    commissionPercent: 8.5,
    status: "RESERVED",
    autoSend: true,
    generatedCopy: "Oferta imperdível!",
    accountSlot: 2,
    targetRecipient: "1203630123456789@g.us",
    clicksCount: 0,
    purchasesCount: 0,
    earnedProfit: 0.0,
    createdAt: now,
    updatedAt: now,
  };
}

function validDispatchLogPayload(uid, productId) {
  return {
    userId: uid,
    productId,
    productTitle: "Fone Bluetooth TWS Pro",
    affiliateUrl: "https://s.shopee.com.br/an_redir?origin_link=test",
    channel: "WHATSAPP_INTENT",
    recipient: "Grupo VIP",
    messagePreview: "🔥 Fone Bluetooth TWS Pro por R$ 79,90!",
    status: "OPENED_WHATSAPP",
    errorMessage: "",
    createdAt: new Date(Date.now() - 1000),
  };
}

test("Unauthenticated access: denied across all collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("products").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("botConfig").doc("settings").set(validBotConfigPayload(ALICE_UID)));
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("products").doc("prod_1").set(validProductPayload(ALICE_UID)));
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("dispatchLogs").doc("log_1").set(validDispatchLogPayload(ALICE_UID, "prod_1")));
});

test("BotConfig: owner create, partial update, list, and negative bounds", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const docRef = aliceDb.collection("users").doc(ALICE_UID).collection("botConfig").doc("settings");

  await assertSucceeds(docRef.set(validBotConfigPayload(ALICE_UID)));
  await assertSucceeds(docRef.get());
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("botConfig").get());

  // Partial update succeeds (including secondary Shopee account fields)
  await assertSucceeds(
    docRef.update({
      affiliateId2: "2233445566",
      shopeeAppId2: "998877",
      whatsappRecipient2: "1203630987654321@g.us",
      whatsappRecipient3: "1203630111222333@g.us",
      botEnabled: false,
      minDiscountPercent: 35,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Immutable createdAt change rejected
  await assertFails(
    docRef.update({
      createdAt: new Date(Date.now() - 200),
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Invalid channel rejected
  await assertFails(
    docRef.update({
      whatsappChannel: "SMS",
      updatedAt: new Date(Date.now() - 200),
    })
  );
});

test("TrackedProduct: owner CRUD, status transition, and ghost field rejection", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const prodRef = aliceDb.collection("users").doc(ALICE_UID).collection("products").doc("prod_1");

  await assertSucceeds(prodRef.set(validProductPayload(ALICE_UID)));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("products").get());

  // Price check update with lastCheckedAt + lastSentAt
  await assertSucceeds(
    prodRef.update({
      currentPrice: 69.9,
      discountPercent: 53,
      status: "TARGET_HIT",
      lastCheckedAt: new Date(Date.now() - 500),
      lastSentAt: new Date(Date.now() - 400),
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // Metrics update (clicks, purchases, earnedProfit) succeeds and negative values fail
  await assertSucceeds(
    prodRef.update({
      clicksCount: 142,
      purchasesCount: 9,
      earnedProfit: 53.45,
      updatedAt: new Date(Date.now() - 300),
    })
  );
  await assertFails(
    prodRef.update({
      clicksCount: -5,
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Reject @DocumentId 'id' inside payload
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("products").doc("prod_2").set({
      ...validProductPayload(ALICE_UID),
      id: "prod_2",
    })
  );

  // Reject ghost field
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("products").doc("prod_3").set({
      ...validProductPayload(ALICE_UID),
      isAdmin: true,
    })
  );

  // Reject future timestamp
  await assertFails(
    prodRef.update({
      currentPrice: 59.9,
      updatedAt: new Date(Date.now() + 120000),
    })
  );

  await assertSucceeds(prodRef.delete());
});

test("DispatchLog: owner create, list, delete; reject update", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const logRef = aliceDb.collection("users").doc(ALICE_UID).collection("dispatchLogs").doc("log_1");

  await assertSucceeds(logRef.set(validDispatchLogPayload(ALICE_UID, "prod_1")));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("dispatchLogs").get());
  await assertFails(logRef.update({ status: "SENT" }));
  await assertSucceeds(logRef.delete());
});

test("Cross-user isolation: Bob cannot read or write Alice's data", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("users").doc(ALICE_UID).collection("products").doc("prod_alice").set(validProductPayload(ALICE_UID));
    await ctx.firestore().collection("users").doc(ALICE_UID).collection("botConfig").doc("settings").set(validBotConfigPayload(ALICE_UID));
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("products").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("products").doc("prod_alice").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("products").doc("prod_alice").update({
    title: "Hijacked",
    updatedAt: new Date(Date.now() - 500),
  }));
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("botConfig").doc("settings").set(validBotConfigPayload(BOB_UID)));
});

test("System app_update: requires verified admin email and strict https URL", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice@gmail.com",
    email_verified: true,
  }).firestore();
  const unverifiedAdminDb = testEnv.authenticatedContext("admin_uid", {
    email: "ranox853@gmail.com",
    email_verified: false,
  }).firestore();
  const verifiedAdminDb = testEnv.authenticatedContext("admin_uid", {
    email: "ranox853@gmail.com",
    email_verified: true,
  }).firestore();

  const validUpdatePayload = {
    versionCode: 2,
    versionName: "1.1",
    apkUrl: "https://github.com/user/repo/releases/download/v1.1/app.apk",
    changelog: "Melhorias de segurança",
    isMandatory: false,
    publishedAt: new Date(Date.now() - 1000),
    publishedBy: "ranox853@gmail.com",
  };

  // Unauthenticated read/write blocked
  await assertFails(unauthDb.collection("system").doc("app_update").get());
  await assertFails(unauthDb.collection("system").doc("app_update").set(validUpdatePayload));

  // Unverified email claim blocked even with admin email
  await assertFails(unverifiedAdminDb.collection("system").doc("app_update").set(validUpdatePayload));

  // Non-admin user blocked from writing, even with verified email
  await assertFails(aliceDb.collection("system").doc("app_update").set(validUpdatePayload));

  // Insecure non-HTTPS apkUrl blocked even for verified admin
  await assertFails(
    verifiedAdminDb.collection("system").doc("app_update").set({
      ...validUpdatePayload,
      apkUrl: "http://malicious.example.com/app.apk",
    })
  );

  // Verified admin with HTTPS apkUrl succeeds, and regular signed-in user can read it
  await assertSucceeds(verifiedAdminDb.collection("system").doc("app_update").set(validUpdatePayload));
  await assertSucceeds(aliceDb.collection("system").doc("app_update").get());
});

test("URL scheme validation: rejects non-https webhookUrl and productUrl", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("botConfig").doc("settings").set({
      ...validBotConfigPayload(ALICE_UID),
      webhookUrl: "http://192.168.1.50/hook",
    })
  );

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("products").doc("prod_bad_url").set({
      ...validProductPayload(ALICE_UID),
      productUrl: "http://shopee.com.br/item",
    })
  );
});

test("ManagedApps Central ADM: enforces verified admin write/delete, signed-in read/list, and strict validation", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice@gmail.com",
    email_verified: true,
  }).firestore();
  const unverifiedAdminDb = testEnv.authenticatedContext("admin_uid", {
    email: "ranox853@gmail.com",
    email_verified: false,
  }).firestore();
  const verifiedAdminDb = testEnv.authenticatedContext("admin_uid", {
    email: "ranox853@gmail.com",
    email_verified: true,
  }).firestore();

  const validManagedApp = {
    appName: "Outro App VIP",
    packageName: "com.suaempresa.outroapp",
    versionCode: 2,
    versionName: "1.1",
    apkUrl: "https://github.com/user/repo/releases/latest/download/outro.apk",
    changelog: "Correções rápidas e nova interface",
    isMandatory: false,
    updatedAt: new Date(Date.now() - 1000),
    updatedBy: "ranox853@gmail.com",
  };

  // Unauthenticated read/list/write blocked
  await assertFails(unauthDb.collection("managedApps").get());
  await assertFails(unauthDb.collection("managedApps").doc("app_1").set(validManagedApp));

  // Unverified admin email blocked
  await assertFails(unverifiedAdminDb.collection("managedApps").doc("app_1").set(validManagedApp));

  // Regular user cannot create/update/delete
  await assertFails(aliceDb.collection("managedApps").doc("app_1").set(validManagedApp));

  // Reject invalid Android packageName even from verified admin
  await assertFails(
    verifiedAdminDb.collection("managedApps").doc("app_bad_pkg").set({
      ...validManagedApp,
      packageName: "invalid_pkg",
    })
  );

  // Reject insecure http:// apkUrl even from verified admin
  await assertFails(
    verifiedAdminDb.collection("managedApps").doc("app_bad_url").set({
      ...validManagedApp,
      apkUrl: "http://example.com/outro.apk",
    })
  );

  // Verified admin creates and updates, signed-in users can read & list
  await assertSucceeds(verifiedAdminDb.collection("managedApps").doc("app_1").set(validManagedApp));
  await assertSucceeds(aliceDb.collection("managedApps").doc("app_1").get());
  await assertSucceeds(aliceDb.collection("managedApps").get());
  await assertSucceeds(
    verifiedAdminDb.collection("managedApps").doc("app_1").update({
      versionCode: 3,
      versionName: "1.2",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Regular user cannot delete; verified admin can delete
  await assertFails(aliceDb.collection("managedApps").doc("app_1").delete());
  await assertSucceeds(verifiedAdminDb.collection("managedApps").doc("app_1").delete());
});


