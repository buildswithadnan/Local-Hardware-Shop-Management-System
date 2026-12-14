const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const OWNER_UID = "owner_uid_100";
const OWNER_EMAIL = "owner@thsms.dev";
const MANAGER_UID = "manager_uid_200";
const MANAGER_EMAIL = "manager@thsms.dev";
const CASHIER_UID = "cashier_uid_300";
const CASHIER_EMAIL = "cashier@thsms.dev";
const OUTSIDER_UID = "outsider_uid_999";
const OUTSIDER_EMAIL = "outsider@thsms.dev";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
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

function pastDate(offsetMs = 2000) {
  return new Date(Date.now() - offsetMs);
}

test("Unauthenticated requests are denied on all collections", async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauth.collection("users").doc(OWNER_UID).get());
  await assertFails(unauth.collection("stores").doc("store_1").get());
  await assertFails(unauth.collection("stores").where("memberUids", "array-contains", OWNER_UID).get());
  await assertFails(unauth.collection("invites").doc("inv_1").get());
});

test("User profile isolation: owner can create/update own profile; cross-user and ghost fields fail", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, { email: OWNER_EMAIL, email_verified: true }).firestore();
  const outsiderDb = testEnv.authenticatedContext(OUTSIDER_UID, { email: OUTSIDER_EMAIL, email_verified: true }).firestore();
  const ts = pastDate();

  await assertSucceeds(
    ownerDb.collection("users").doc(OWNER_UID).set({
      userId: OWNER_UID,
      email: OWNER_EMAIL,
      displayName: "Owner One",
      environment: "DEV",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Ghost field rejected
  await assertFails(
    ownerDb.collection("users").doc(OWNER_UID).update({
      isAdmin: true,
      updatedAt: pastDate(500),
    })
  );

  // Cross-user read rejected
  await assertFails(outsiderDb.collection("users").doc(OWNER_UID).get());
  // Unfiltered list on users rejected
  await assertFails(ownerDb.collection("users").get());
});

test("Store initialization & OWNER bootstrap succeed atomically and enforce memberUids query filter", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, { email: OWNER_EMAIL, email_verified: true }).firestore();
  const outsiderDb = testEnv.authenticatedContext(OUTSIDER_UID, { email: OUTSIDER_EMAIL, email_verified: true }).firestore();
  const ts = pastDate();

  const batch = ownerDb.batch();
  const storeRef = ownerDb.collection("stores").doc("store_main");
  const ownerMemberRef = storeRef.collection("members").doc(OWNER_UID);
  const auditRef = storeRef.collection("audit_logs").doc("log_init_1");

  batch.set(storeRef, {
    name: "THSMS Flagship",
    code: "THSMS_01",
    currencyCode: "USD",
    timezone: "UTC",
    ownerUid: OWNER_UID,
    environment: "DEV",
    initialized: true,
    memberUids: [OWNER_UID],
    createdAt: ts,
    updatedAt: ts,
  });

  batch.set(ownerMemberRef, {
    storeId: "store_main",
    userId: OWNER_UID,
    email: OWNER_EMAIL,
    displayName: "Owner One",
    role: "OWNER",
    status: "ACTIVE",
    invitedByUid: OWNER_UID,
    memberUids: [OWNER_UID],
    createdAt: ts,
    updatedAt: ts,
  });

  batch.set(auditRef, {
    storeId: "store_main",
    storeOwnerUid: OWNER_UID,
    actorUid: OWNER_UID,
    actorEmail: OWNER_EMAIL,
    action: "STORE_INITIALIZED",
    details: "Initialized THSMS Flagship (THSMS_01)",
    createdAt: ts,
  });

  await assertSucceeds(batch.commit());

  // Filtered query matching rule succeeds
  await assertSucceeds(
    ownerDb.collection("stores").where("memberUids", "array-contains", OWNER_UID).get()
  );

  // Unfiltered query fails
  await assertFails(ownerDb.collection("stores").get());
  // Outsider read fails
  await assertFails(outsiderDb.collection("stores").doc("store_main").get());
  // Audit log cannot be updated or deleted
  await assertFails(auditRef.update({ action: "TAMPERED" }));
  await assertFails(auditRef.delete());
});

test("Role escalation & email spoofing protections", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, { email: OWNER_EMAIL, email_verified: true }).firestore();
  const cashierDb = testEnv.authenticatedContext(CASHIER_UID, { email: CASHIER_EMAIL, email_verified: true }).firestore();
  const unverifiedSpoofDb = testEnv.authenticatedContext(OUTSIDER_UID, { email: CASHIER_EMAIL, email_verified: false }).firestore();
  const ts = pastDate();

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("stores").doc("store_sec").set({
      name: "Security Store",
      code: "SEC_01",
      currencyCode: "USD",
      timezone: "UTC",
      ownerUid: OWNER_UID,
      environment: "DEV",
      initialized: true,
      memberUids: [OWNER_UID, CASHIER_UID],
      createdAt: ts,
      updatedAt: ts,
    });
    await db.collection("stores").doc("store_sec").collection("members").doc(CASHIER_UID).set({
      storeId: "store_sec",
      userId: CASHIER_UID,
      email: CASHIER_EMAIL,
      displayName: "Cashier",
      role: "CASHIER",
      status: "ACTIVE",
      invitedByUid: OWNER_UID,
      memberUids: [OWNER_UID, CASHIER_UID],
      createdAt: ts,
      updatedAt: ts,
    });
    await db.collection("invites").doc("inv_cashier").set({
      storeId: "store_sec",
      storeName: "Security Store",
      storeCode: "SEC_01",
      memberDocId: "inv_doc_1",
      email: CASHIER_EMAIL,
      role: "CASHIER",
      status: "PENDING",
      invitedByUid: OWNER_UID,
      createdAt: ts,
      updatedAt: ts,
    });
  });

  // Cashier cannot promote themselves to OWNER or MANAGER
  await assertFails(
    cashierDb.collection("stores").doc("store_sec").collection("members").doc(CASHIER_UID).update({
      role: "OWNER",
      updatedAt: pastDate(500),
    })
  );

  // Owner cannot create another OWNER
  await assertFails(
    ownerDb.collection("stores").doc("store_sec").collection("members").doc(MANAGER_UID).set({
      storeId: "store_sec",
      userId: MANAGER_UID,
      email: MANAGER_EMAIL,
      displayName: "Second Owner",
      role: "OWNER",
      status: "ACTIVE",
      invitedByUid: OWNER_UID,
      memberUids: [OWNER_UID, CASHIER_UID, MANAGER_UID],
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Owner CAN create a MANAGER
  await assertSucceeds(
    ownerDb.collection("stores").doc("store_sec").collection("members").doc(MANAGER_UID).set({
      storeId: "store_sec",
      userId: MANAGER_UID,
      email: MANAGER_EMAIL,
      displayName: "Manager Two",
      role: "MANAGER",
      status: "ACTIVE",
      invitedByUid: OWNER_UID,
      memberUids: [OWNER_UID, CASHIER_UID, MANAGER_UID],
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Unverified email spoofing cannot read or accept invite
  await assertFails(unverifiedSpoofDb.collection("invites").doc("inv_cashier").get());
  await assertFails(
    unverifiedSpoofDb.collection("invites").where("email", "==", CASHIER_EMAIL).get()
  );

  // Verified cashier CAN read and accept their invite
  await assertSucceeds(cashierDb.collection("invites").doc("inv_cashier").get());
  await assertSucceeds(
    cashierDb.collection("invites").doc("inv_cashier").update({
      status: "ACCEPTED",
      acceptedByUid: CASHIER_UID,
      updatedAt: pastDate(500),
    })
  );

  // Members list query aligned with denormalized memberUids succeeds; unfiltered fails
  await assertSucceeds(
    cashierDb
      .collection("stores")
      .doc("store_sec")
      .collection("members")
      .where("memberUids", "array-contains", CASHIER_UID)
      .get()
  );
  await assertFails(
    cashierDb.collection("stores").doc("store_sec").collection("members").get()
  );
});

test("Catalog CRUD, barcode uniqueness, immutable price history, and role restrictions", async () => {
  const clerkUid = "clerk_uid_400";
  const clerkEmail = "clerk@thsms.dev";
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, { email: OWNER_EMAIL, email_verified: true }).firestore();
  const clerkDb = testEnv.authenticatedContext(clerkUid, { email: clerkEmail, email_verified: true }).firestore();
  const cashierDb = testEnv.authenticatedContext(CASHIER_UID, { email: CASHIER_EMAIL, email_verified: true }).firestore();
  const outsiderDb = testEnv.authenticatedContext(OUTSIDER_UID, { email: OUTSIDER_EMAIL, email_verified: true }).firestore();
  const ts = pastDate();

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("stores").doc("store_cat").set({
      name: "Catalog Store",
      code: "CAT_01",
      currencyCode: "USD",
      timezone: "UTC",
      ownerUid: OWNER_UID,
      environment: "DEV",
      initialized: true,
      memberUids: [OWNER_UID, clerkUid, CASHIER_UID],
      createdAt: ts,
      updatedAt: ts,
    });
    await db.collection("stores").doc("store_cat").collection("members").doc(clerkUid).set({
      storeId: "store_cat",
      userId: clerkUid,
      email: clerkEmail,
      displayName: "Inventory Clerk",
      role: "INVENTORY_CLERK",
      status: "ACTIVE",
      invitedByUid: OWNER_UID,
      memberUids: [OWNER_UID, clerkUid, CASHIER_UID],
      createdAt: ts,
      updatedAt: ts,
    });
    await db.collection("stores").doc("store_cat").collection("members").doc(CASHIER_UID).set({
      storeId: "store_cat",
      userId: CASHIER_UID,
      email: CASHIER_EMAIL,
      displayName: "Cashier",
      role: "CASHIER",
      status: "ACTIVE",
      invitedByUid: OWNER_UID,
      memberUids: [OWNER_UID, clerkUid, CASHIER_UID],
      createdAt: ts,
      updatedAt: ts,
    });
  });

  const storeRef = clerkDb.collection("stores").doc("store_cat");

  // Clerk can create category, brand, product, barcode_index, sku_index, price_history, stock_inits atomically
  const batch = clerkDb.batch();
  batch.set(storeRef.collection("categories").doc("cat_bev"), {
    storeId: "store_cat",
    name: "Beverages",
    code: "BEV",
    description: "Hot and cold beverages",
    memberUids: [OWNER_UID, clerkUid, CASHIER_UID],
    createdAt: ts,
    updatedAt: ts,
  });
  batch.set(storeRef.collection("brands").doc("brand_acme"), {
    storeId: "store_cat",
    name: "Acme Roasters",
    code: "ACME",
    memberUids: [OWNER_UID, clerkUid, CASHIER_UID],
    createdAt: ts,
    updatedAt: ts,
  });
  batch.set(storeRef.collection("products").doc("prod_1"), {
    storeId: "store_cat",
    sku: "CAT-BEV-ACME-001",
    name: "Espresso Beans 1kg",
    description: "Single origin roast",
    categoryId: "cat_bev",
    categoryName: "Beverages",
    brandId: "brand_acme",
    brandName: "Acme Roasters",
    barcode: "4006381333931",
    barcodeFormat: "EAN_13",
    unitPriceCents: 2499,
    costPriceCents: 1200,
    currencyCode: "USD",
    initialStockQty: 25,
    currentStockQty: 25,
    reorderPoint: 5,
    stockLocation: "Aisle 1",
    stockInitialized: true,
    isActive: true,
    memberUids: [OWNER_UID, clerkUid, CASHIER_UID],
    createdAt: ts,
    updatedAt: ts,
  });
  batch.set(storeRef.collection("barcode_index").doc("bc_4006381333931"), {
    storeId: "store_cat",
    barcode: "4006381333931",
    barcodeFormat: "EAN_13",
    productId: "prod_1",
    sku: "CAT-BEV-ACME-001",
    memberUids: [OWNER_UID, clerkUid, CASHIER_UID],
    createdAt: ts,
    updatedAt: ts,
  });
  batch.set(storeRef.collection("sku_index").doc("sku_cat_bev_acme_001"), {
    storeId: "store_cat",
    sku: "CAT-BEV-ACME-001",
    productId: "prod_1",
    memberUids: [OWNER_UID, clerkUid, CASHIER_UID],
    createdAt: ts,
    updatedAt: ts,
  });
  batch.set(storeRef.collection("products").doc("prod_1").collection("price_history").doc("ph_1"), {
    storeId: "store_cat",
    productId: "prod_1",
    sku: "CAT-BEV-ACME-001",
    previousPriceCents: 0,
    newPriceCents: 2499,
    previousCostCents: 0,
    newCostCents: 1200,
    currencyCode: "USD",
    reason: "Initial catalog price",
    changedByUid: clerkUid,
    changedByEmail: clerkEmail,
    memberUids: [OWNER_UID, clerkUid, CASHIER_UID],
    createdAt: ts,
  });
  batch.set(storeRef.collection("stock_inits").doc("si_1"), {
    storeId: "store_cat",
    productId: "prod_1",
    sku: "CAT-BEV-ACME-001",
    quantity: 25,
    reorderPoint: 5,
    location: "Aisle 1",
    note: "Initial shelf stock",
    initializedByUid: clerkUid,
    initializedByEmail: clerkEmail,
    memberUids: [OWNER_UID, clerkUid, CASHIER_UID],
    createdAt: ts,
  });
  await assertSucceeds(batch.commit());

  // Duplicate barcode hijack (changing productId on existing barcode_index) MUST FAIL
  await assertFails(
    ownerDb.collection("stores").doc("store_cat").collection("barcode_index").doc("bc_4006381333931").set({
      storeId: "store_cat",
      barcode: "4006381333931",
      barcodeFormat: "EAN_13",
      productId: "prod_2",
      sku: "CAT-BEV-ACME-002",
      memberUids: [OWNER_UID, clerkUid, CASHIER_UID],
      createdAt: ts,
      updatedAt: pastDate(500),
    })
  );

  // Cashier can query products with aligned memberUids filter, cannot create or delete products
  await assertSucceeds(
    cashierDb.collection("stores").doc("store_cat").collection("products").where("memberUids", "array-contains", CASHIER_UID).get()
  );
  await assertFails(
    cashierDb.collection("stores").doc("store_cat").collection("products").get()
  );
  await assertFails(
    cashierDb.collection("stores").doc("store_cat").collection("products").doc("prod_2").set({
      storeId: "store_cat",
      sku: "UNAUTHORIZED",
      name: "Unauthorized",
      description: "",
      categoryId: "",
      categoryName: "",
      brandId: "",
      brandName: "",
      barcode: "4006381333948",
      barcodeFormat: "EAN_13",
      unitPriceCents: 100,
      costPriceCents: 50,
      currencyCode: "USD",
      initialStockQty: 0,
      currentStockQty: 0,
      reorderPoint: 0,
      stockLocation: "",
      stockInitialized: false,
      isActive: true,
      memberUids: [OWNER_UID, clerkUid, CASHIER_UID],
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Price history and stock_inits cannot be tampered or deleted
  await assertFails(
    ownerDb.collection("stores").doc("store_cat").collection("products").doc("prod_1").collection("price_history").doc("ph_1").update({
      newPriceCents: 100,
    })
  );
  await assertFails(
    ownerDb.collection("stores").doc("store_cat").collection("stock_inits").doc("si_1").delete()
  );

  // Outsider cannot read catalog
  await assertFails(
    outsiderDb.collection("stores").doc("store_cat").collection("products").doc("prod_1").get()
  );
});

test("Phase 3 inventory collections forbid all direct client writes and allow memberUids-scoped reads", async () => {
  const clerkUid = "clerk_inv_1";
  const clerkEmail = "clerk.inv@thsms.dev";
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, { email: OWNER_EMAIL, email_verified: true }).firestore();
  const clerkDb = testEnv.authenticatedContext(clerkUid, { email: clerkEmail, email_verified: true }).firestore();
  const outsiderDb = testEnv.authenticatedContext(OUTSIDER_UID, { email: OUTSIDER_EMAIL, email_verified: true }).firestore();
  const ts = pastDate();

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("stores").doc("store_inv").set({
      name: "Inventory Store",
      code: "INV_01",
      currencyCode: "USD",
      timezone: "UTC",
      ownerUid: OWNER_UID,
      environment: "DEV",
      initialized: true,
      memberUids: [OWNER_UID, clerkUid],
      createdAt: ts,
      updatedAt: ts,
    });
    await db.collection("stores").doc("store_inv").collection("branches").doc("br_main").set({
      storeId: "store_inv",
      code: "MAIN",
      name: "Main Warehouse",
      address: "100 Harbor Way",
      isDefault: true,
      isActive: true,
      memberUids: [OWNER_UID, clerkUid],
      createdAt: ts,
      updatedAt: ts,
    });
    await db.collection("stores").doc("store_inv").collection("inventory_balances").doc("br_main_prod_1").set({
      storeId: "store_inv",
      branchId: "br_main",
      branchName: "Main Warehouse",
      productId: "prod_1",
      sku: "INV-001",
      productName: "Coffee Beans",
      unitOfMeasure: "KG",
      onHandScaled: 25000,
      reservedScaled: 0,
      damagedScaled: 0,
      reorderPointScaled: 5000,
      weightedAvgCostCents: 1200,
      valuationCents: 3000,
      currencyCode: "USD",
      isLowStock: false,
      version: 1,
      lastMovementId: "mov_1",
      memberUids: [OWNER_UID, clerkUid],
      createdAt: ts,
      updatedAt: ts,
    });
    await db.collection("stores").doc("store_inv").collection("inventory_movements").doc("mov_1").set({
      storeId: "store_inv",
      branchId: "br_main",
      productId: "prod_1",
      type: "RECEIVING",
      deltaScaled: 25000,
      balanceBeforeScaled: 0,
      balanceAfterScaled: 25000,
      unitCostCents: 1200,
      wacBeforeCents: 0,
      wacAfterCents: 1200,
      totalValueDeltaCents: 3000,
      actorUid: clerkUid,
      memberUids: [OWNER_UID, clerkUid],
      createdAt: ts,
    });
    await db.collection("stores").doc("store_inv").collection("inventory_idempotency").doc("idem_1").set({
      createdAt: ts,
    });
  });

  const storeRef = ownerDb.collection("stores").doc("store_inv");

  // Even store OWNER cannot directly create, update, or delete stock balances, movements, branches, counts, transfers, or reconciliations
  await assertFails(
    storeRef.collection("inventory_balances").doc("br_main_prod_1").update({ onHandScaled: 999999 })
  );
  await assertFails(
    storeRef.collection("inventory_balances").doc("br_main_prod_2").set({ storeId: "store_inv", onHandScaled: 10000 })
  );
  await assertFails(
    storeRef.collection("inventory_balances").doc("br_main_prod_1").delete()
  );
  await assertFails(
    storeRef.collection("inventory_movements").doc("mov_2").set({ storeId: "store_inv", deltaScaled: 10000 })
  );
  await assertFails(
    storeRef.collection("inventory_movements").doc("mov_1").update({ deltaScaled: 0 })
  );
  await assertFails(
    storeRef.collection("branches").doc("br_new").set({ storeId: "store_inv", code: "B2", name: "Rogue" })
  );
  await assertFails(
    storeRef.collection("stock_counts").doc("cnt_1").set({ storeId: "store_inv", countedScaled: 10000 })
  );
  await assertFails(
    storeRef.collection("stock_transfers").doc("trf_1").set({ storeId: "store_inv", qtyScaled: 10000 })
  );
  await assertFails(
    storeRef.collection("inventory_reconciliations").doc("rec_1").set({ storeId: "store_inv", isClean: true })
  );
  await assertFails(
    storeRef.collection("inventory_idempotency").doc("idem_1").get()
  );

  // Members CAN read/list inventory collections when properly scoped by memberUids
  await assertSucceeds(
    clerkDb.collection("stores").doc("store_inv").collection("inventory_balances").where("memberUids", "array-contains", clerkUid).get()
  );
  await assertSucceeds(
    clerkDb.collection("stores").doc("store_inv").collection("inventory_movements").where("memberUids", "array-contains", clerkUid).get()
  );
  await assertSucceeds(
    clerkDb.collection("stores").doc("store_inv").collection("branches").where("memberUids", "array-contains", clerkUid).get()
  );

  // Unfiltered list or outsider read fails
  await assertFails(
    clerkDb.collection("stores").doc("store_inv").collection("inventory_balances").get()
  );
  await assertFails(
    outsiderDb.collection("stores").doc("store_inv").collection("inventory_balances").doc("br_main_prod_1").get()
  );
});

test("Phase 4 POS collections forbid all direct client writes and allow memberUids-scoped reads", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, { email: OWNER_EMAIL, email_verified: true }).firestore();
  const cashierDb = testEnv.authenticatedContext(CASHIER_UID, { email: CASHIER_EMAIL, email_verified: true }).firestore();
  const outsiderDb = testEnv.authenticatedContext(OUTSIDER_UID, { email: OUTSIDER_EMAIL, email_verified: true }).firestore();
  const ts = pastDate();

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("stores").doc("store_pos").set({
      name: "POS Store",
      code: "POS_01",
      currencyCode: "USD",
      timezone: "UTC",
      ownerUid: OWNER_UID,
      environment: "DEV",
      initialized: true,
      memberUids: [OWNER_UID, CASHIER_UID],
      createdAt: ts,
      updatedAt: ts,
    });
    await db.collection("stores").doc("store_pos").collection("customers").doc("cust_1").set({
      storeId: "store_pos",
      name: "Acme Wholesale",
      phone: "555-0100",
      email: "buyer@acme.test",
      defaultPricingTier: "WHOLESALE",
      creditLimitCents: 100000,
      outstandingBalanceCents: 2500,
      totalSpentCents: 2500,
      isActive: true,
      memberUids: [OWNER_UID, CASHIER_UID],
      createdAt: ts,
      updatedAt: ts,
    });
    await db.collection("stores").doc("store_pos").collection("invoices").doc("inv_1").set({
      storeId: "store_pos",
      branchId: "br_main",
      invoiceNumber: "INV-MAIN-000001",
      sequenceNumber: 1,
      customerId: "cust_1",
      customerName: "Acme Wholesale",
      pricingTier: "WHOLESALE",
      totalCents: 2500,
      paidCents: 0,
      dueCents: 2500,
      paymentStatus: "CREDIT",
      memberUids: [OWNER_UID, CASHIER_UID],
      createdAt: ts,
    });
    await db.collection("stores").doc("store_pos").collection("payments").doc("pay_1").set({
      storeId: "store_pos",
      invoiceId: "inv_1",
      method: "CASH",
      amountCents: 1000,
      memberUids: [OWNER_UID, CASHIER_UID],
      createdAt: ts,
    });
    await db.collection("stores").doc("store_pos").collection("customer_ledger").doc("led_1").set({
      storeId: "store_pos",
      customerId: "cust_1",
      entryType: "CREDIT_SALE",
      deltaCents: 2500,
      balanceAfterCents: 2500,
      memberUids: [OWNER_UID, CASHIER_UID],
      createdAt: ts,
    });
    await db.collection("stores").doc("store_pos").collection("counters").doc("invoice_seq").set({ next: 2 });
    await db.collection("stores").doc("store_pos").collection("sale_idempotency").doc("sale_1").set({ createdAt: ts });
  });

  const ownerStore = ownerDb.collection("stores").doc("store_pos");
  const cashierStore = cashierDb.collection("stores").doc("store_pos");

  // Direct client writes blocked even for OWNER and CASHIER
  await assertFails(ownerStore.collection("customers").doc("cust_1").update({ outstandingBalanceCents: 0 }));
  await assertFails(cashierStore.collection("customers").doc("cust_2").set({ storeId: "store_pos", name: "Rogue" }));
  await assertFails(ownerStore.collection("invoices").doc("inv_1").update({ dueCents: 0 }));
  await assertFails(cashierStore.collection("invoices").doc("inv_2").set({ storeId: "store_pos", invoiceNumber: "FAKE" }));
  await assertFails(ownerStore.collection("invoices").doc("inv_1").delete());
  await assertFails(cashierStore.collection("payments").doc("pay_2").set({ storeId: "store_pos", amountCents: 500 }));
  await assertFails(ownerStore.collection("customer_ledger").doc("led_1").delete());
  await assertFails(ownerStore.collection("counters").doc("invoice_seq").get());
  await assertFails(ownerStore.collection("counters").doc("invoice_seq").set({ next: 99 }));
  await assertFails(cashierStore.collection("sale_idempotency").doc("sale_1").get());

  // Member-scoped reads succeed
  await assertSucceeds(
    cashierStore.collection("customers").where("memberUids", "array-contains", CASHIER_UID).get()
  );
  await assertSucceeds(
    cashierStore.collection("invoices").where("memberUids", "array-contains", CASHIER_UID).get()
  );
  await assertSucceeds(
    cashierStore.collection("payments").where("memberUids", "array-contains", CASHIER_UID).get()
  );
  await assertSucceeds(
    cashierStore.collection("customer_ledger").where("memberUids", "array-contains", CASHIER_UID).get()
  );

  // Unfiltered or outsider reads fail
  await assertFails(cashierStore.collection("invoices").get());
  await assertFails(outsiderDb.collection("stores").doc("store_pos").collection("invoices").doc("inv_1").get());
});

test("Phase 5 finance collections forbid direct client writes and allow memberUids-scoped reads", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, { email: OWNER_EMAIL, email_verified: true }).firestore();
  const cashierDb = testEnv.authenticatedContext(CASHIER_UID, { email: CASHIER_EMAIL, email_verified: true }).firestore();
  const outsiderDb = testEnv.authenticatedContext(OUTSIDER_UID, { email: OUTSIDER_EMAIL, email_verified: true }).firestore();
  const ts = pastDate();

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("stores").doc("store_fin").set({
      name: "Finance Store",
      code: "FIN_01",
      currencyCode: "USD",
      timezone: "UTC",
      ownerUid: OWNER_UID,
      environment: "DEV",
      initialized: true,
      memberUids: [OWNER_UID, CASHIER_UID],
      createdAt: ts,
      updatedAt: ts,
    });
    const baseStore = db.collection("stores").doc("store_fin");
    await baseStore.collection("suppliers").doc("sup_1").set({
      storeId: "store_fin",
      name: "Roast Co",
      payableBalanceCents: 10000,
      memberUids: [OWNER_UID, CASHIER_UID],
      createdAt: ts,
    });
    await baseStore.collection("purchase_orders").doc("po_1").set({
      storeId: "store_fin",
      branchId: "br_main",
      poNumber: "PO-MAIN-000001",
      supplierId: "sup_1",
      status: "ORDERED",
      totalCents: 10000,
      memberUids: [OWNER_UID, CASHIER_UID],
      createdAt: ts,
    });
    await baseStore.collection("supplier_invoices").doc("sinv_1").set({
      storeId: "store_fin",
      supplierId: "sup_1",
      invoiceNumber: "BILL-MAIN-000001",
      totalCents: 10000,
      dueCents: 10000,
      status: "OPEN",
      memberUids: [OWNER_UID, CASHIER_UID],
      createdAt: ts,
    });
    await baseStore.collection("cashbook_entries").doc("cb_1").set({
      storeId: "store_fin",
      branchId: "br_main",
      entryType: "OPENING_FLOAT",
      direction: "IN",
      method: "CASH",
      amountCents: 5000,
      memberUids: [OWNER_UID, CASHIER_UID],
      createdAt: ts,
    });
    await baseStore.collection("daily_closings").doc("dc_1").set({
      storeId: "store_fin",
      branchId: "br_main",
      closingNumber: "CLOSE-MAIN-20261210",
      businessDate: "2026-12-10",
      expectedCashCents: 5000,
      countedCashCents: 5000,
      memberUids: [OWNER_UID, CASHIER_UID],
      createdAt: ts,
    });
    await baseStore.collection("finance_idempotency").doc("k_1").set({ createdAt: ts });
  });

  const ownerStore = ownerDb.collection("stores").doc("store_fin");
  const cashierStore = cashierDb.collection("stores").doc("store_fin");

  await assertFails(ownerStore.collection("suppliers").doc("sup_1").update({ payableBalanceCents: 0 }));
  await assertFails(ownerStore.collection("purchase_orders").doc("po_2").set({ storeId: "store_fin", poNumber: "PO-ROGUE" }));
  await assertFails(ownerStore.collection("supplier_invoices").doc("sinv_1").delete());
  await assertFails(ownerStore.collection("supplier_payments").doc("sp_1").set({ storeId: "store_fin", amountCents: 100 }));
  await assertFails(ownerStore.collection("supplier_ledger").doc("sl_1").set({ storeId: "store_fin", deltaCents: -100 }));
  await assertFails(cashierStore.collection("sales_returns").doc("sr_1").set({ storeId: "store_fin", totalRefundCents: 500 }));
  await assertFails(ownerStore.collection("purchase_returns").doc("pr_1").set({ storeId: "store_fin", totalCreditCents: 500 }));
  await assertFails(cashierStore.collection("expenses").doc("ex_1").set({ storeId: "store_fin", amountCents: 500 }));
  await assertFails(ownerStore.collection("cashbook_entries").doc("cb_1").update({ amountCents: 99999 }));
  await assertFails(ownerStore.collection("daily_closings").doc("dc_1").delete());
  await assertFails(ownerStore.collection("finance_idempotency").doc("k_1").get());

  await assertSucceeds(
    cashierStore.collection("suppliers").where("memberUids", "array-contains", CASHIER_UID).get()
  );
  await assertSucceeds(
    cashierStore.collection("cashbook_entries").where("memberUids", "array-contains", CASHIER_UID).get()
  );
  await assertSucceeds(
    cashierStore.collection("daily_closings").where("memberUids", "array-contains", CASHIER_UID).get()
  );
  await assertFails(outsiderDb.collection("stores").doc("store_fin").collection("daily_closings").doc("dc_1").get());
});
