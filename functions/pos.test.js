const { test, before, after, beforeEach } = require("node:test");
const assert = require("node:assert/strict");
const { initializeTestEnvironment } = require("@firebase/rules-unit-testing");
const {
  QTY_SCALE,
  verifyBranchLedgerReconciliation,
} = require("./inventory_helpers");
const {
  createPosService,
  resolveTierUnitPriceCents,
  computeSaleTotals,
  formatInvoiceNumber,
} = require("./pos_helpers");

const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

let testEnv;

const FieldValueShim = {
  serverTimestamp() {
    return new Date();
  },
};

before(async () => {
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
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

function withAdminDb(fn) {
  return testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const requireStoreMembership = async (storeId, uid) => {
      const storeRef = db.collection("stores").doc(storeId);
      const snap = await storeRef.get();
      if (!snap.exists) throw new Error("Store not found");
      const storeData = snap.data();
      const memberSnap = await storeRef.collection("members").doc(uid).get();
      const effectiveRole =
        storeData.ownerUid === uid
          ? "OWNER"
          : memberSnap.exists
          ? memberSnap.data().role
          : "VIEWER";
      return {
        storeRef,
        storeData,
        memberUids: storeData.memberUids,
        effectiveRole,
      };
    };
    const pos = createPosService(db, FieldValueShim, requireStoreMembership);
    await fn(db, pos);
  });
}

async function seedPosStore(db, initialUnits = 10) {
  const storeRef = db.collection("stores").doc("store_pos_1");
  await storeRef.set({
    name: "THSMS POS Flagship",
    code: "POS01",
    currencyCode: "USD",
    timezone: "UTC",
    ownerUid: "owner_1",
    memberUids: ["owner_1", "cashier_1", "viewer_1"],
  });
  await storeRef.collection("members").doc("cashier_1").set({
    role: "CASHIER",
    status: "ACTIVE",
  });
  await storeRef.collection("members").doc("viewer_1").set({
    role: "VIEWER",
    status: "ACTIVE",
  });
  await storeRef.collection("branches").doc("br_main").set({
    storeId: "store_pos_1",
    code: "MAIN",
    name: "Main Register Branch",
    isDefault: true,
    isActive: true,
    memberUids: ["owner_1", "cashier_1", "viewer_1"],
  });
  await storeRef.collection("products").doc("prod_beans").set({
    storeId: "store_pos_1",
    sku: "COF-001",
    name: "Espresso Beans",
    unitPriceCents: 2000,
    wholesalePriceCents: 1500,
    costPriceCents: 900,
    currencyCode: "USD",
    reorderPoint: 2,
    isActive: true,
    memberUids: ["owner_1", "cashier_1", "viewer_1"],
  });
  const onHandScaled = initialUnits * Number(QTY_SCALE);
  await storeRef.collection("inventory_balances").doc("br_main_prod_beans").set({
    storeId: "store_pos_1",
    branchId: "br_main",
    branchName: "Main Register Branch",
    productId: "prod_beans",
    sku: "COF-001",
    productName: "Espresso Beans",
    unitOfMeasure: "UNIT",
    onHandScaled,
    reservedScaled: 0,
    damagedScaled: 0,
    reorderPointScaled: 2 * Number(QTY_SCALE),
    weightedAvgCostCents: 900,
    valuationCents: initialUnits * 900,
    currencyCode: "USD",
    isLowStock: false,
    version: 1,
    lastMovementId: "mov_seed",
    memberUids: ["owner_1", "cashier_1", "viewer_1"],
  });
  await storeRef.collection("inventory_movements").doc("mov_seed").set({
    storeId: "store_pos_1",
    branchId: "br_main",
    productId: "prod_beans",
    sku: "COF-001",
    productName: "Espresso Beans",
    unitOfMeasure: "UNIT",
    type: "RECEIVING",
    deltaScaled: onHandScaled,
    balanceBeforeScaled: 0,
    balanceAfterScaled: onHandScaled,
    unitCostCents: 900,
    wacBeforeCents: 0,
    wacAfterCents: 900,
    totalValueDeltaCents: initialUnits * 900,
    actorUid: "owner_1",
    memberUids: ["owner_1", "cashier_1", "viewer_1"],
  });
  return storeRef;
}

test("Pure POS pricing math enforces retail/wholesale tiers, discounts, split tenders, and sequential format", () => {
  const prod = { unitPriceCents: 2000, wholesalePriceCents: 1550 };
  assert.equal(resolveTierUnitPriceCents(prod, "RETAIL"), 2000);
  assert.equal(resolveTierUnitPriceCents(prod, "WHOLESALE"), 1550);
  assert.equal(formatInvoiceNumber("main", 42), "INV-MAIN-000042");

  const totals = computeSaleTotals(
    [{ qtyScaled: 25000, unitPriceCents: 1550, lineDiscountCents: 75 }],
    100,
    300,
    [
      { method: "CASH", amountCents: 2000 },
      { method: "DIGITAL", amountCents: 2500 },
    ]
  );
  // 2.5 * 1550 = 3875 subtotal - 75 lineDisc = 3800 - 100 orderDisc = 3700 + 300 tax = 4000
  assert.equal(totals.subtotalCents, 3875);
  assert.equal(totals.discountCents, 175);
  assert.equal(totals.totalCents, 4000);
  assert.equal(totals.paidCents, 4000);
  assert.equal(totals.dueCents, 0);
  assert.equal(totals.changeCents, 500);
  assert.equal(totals.paymentStatus, "PAID");
});

test("createSale idempotency rejects duplicate submission without double stock deduction or extra invoice", async () => {
  await withAdminDb(async (db, pos) => {
    const storeRef = await seedPosStore(db, 10);

    const request = {
      storeId: "store_pos_1",
      branchId: "br_main",
      pricingTier: "RETAIL",
      lines: [{ productId: "prod_beans", pricingTier: "RETAIL", qtyScaled: 30000, lineDiscountCents: 0 }],
      orderDiscountCents: 0,
      taxCents: 0,
      payments: [{ method: "CASH", amountCents: 6000, reference: "" }],
      allowCredit: false,
      note: "First checkout",
      idempotencyKey: "sale-retry-001",
    };

    const first = await pos.createSale("cashier_1", "cashier@thsms.dev", request);
    const second = await pos.createSale("cashier_1", "cashier@thsms.dev", request);

    assert.equal(first.invoice.invoiceNumber, "INV-MAIN-000001");
    assert.equal(second.invoice.invoiceNumber, "INV-MAIN-000001");
    assert.equal(first.invoice.totalCents, 6000);

    const balSnap = await storeRef.collection("inventory_balances").doc("br_main_prod_beans").get();
    assert.equal(balSnap.data().onHandScaled, 70000);

    const invDocs = await storeRef.collection("invoices").get();
    assert.equal(invDocs.size, 1);

    const payDocs = await storeRef.collection("payments").get();
    assert.equal(payDocs.size, 1);
  });
});

test("Concurrent checkouts racing for limited stock serialize atomically without overselling and keep gap-free sequential invoices", async () => {
  await withAdminDb(async (db, pos) => {
    const storeRef = await seedPosStore(db, 5); // 5 units available

    // 5 parallel cashiers each attempting to buy 2 units (10 units total > 5 available)
    const outcomes = await Promise.allSettled(
      [1, 2, 3, 4, 5].map((n) =>
        pos.createSale("cashier_1", "cashier@thsms.dev", {
          storeId: "store_pos_1",
          branchId: "br_main",
          pricingTier: "RETAIL",
          lines: [{ productId: "prod_beans", pricingTier: "RETAIL", qtyScaled: 20000, lineDiscountCents: 0 }],
          orderDiscountCents: 0,
          taxCents: 0,
          payments: [{ method: "CASH", amountCents: 4000 }],
          allowCredit: false,
          idempotencyKey: `race_sale_${n}`,
        })
      )
    );

    const fulfilled = outcomes.filter((o) => o.status === "fulfilled").map((o) => o.value.invoice);
    const rejected = outcomes.filter((o) => o.status === "rejected");

    // With 5 units and 2 units per sale, strictly 2 sales can succeed and 3 must fail
    assert.equal(fulfilled.length, 2);
    assert.equal(rejected.length, 3);

    const invNumbers = fulfilled.map((inv) => inv.invoiceNumber).sort();
    assert.deepEqual(invNumbers, ["INV-MAIN-000001", "INV-MAIN-000002"]);

    const balSnap = await storeRef.collection("inventory_balances").doc("br_main_prod_beans").get();
    assert.equal(balSnap.data().onHandScaled, 10000); // 5 - 4 = 1 unit left

    const balList = (await storeRef.collection("inventory_balances").get()).docs.map((d) => d.data());
    const movList = (await storeRef.collection("inventory_movements").get()).docs.map((d) => d.data());
    const recon = verifyBranchLedgerReconciliation(balList, movList);
    assert.equal(recon.isClean, true);
  });
});

test("Wholesale pricing, partial/credit sales, credit limit enforcement, and customer repayments update ledger cleanly", async () => {
  await withAdminDb(async (db, pos) => {
    const storeRef = await seedPosStore(db, 20);

    const { customer } = await pos.upsertCustomer("owner_1", "owner@thsms.dev", {
      storeId: "store_pos_1",
      name: "Bistro Partner LLC",
      phone: "555-7788",
      email: "ap@bistro.test",
      defaultPricingTier: "WHOLESALE",
      creditLimitCents: 5000,
    });

    // Viewer cannot operate POS
    await assert.rejects(() =>
      pos.upsertCustomer("viewer_1", "viewer@thsms.dev", {
        storeId: "store_pos_1",
        name: "Unauthorized",
      })
    );

    // 3 units at wholesale 1500 = 4500, pay 1500 digital, 3000 due (within 5000 credit limit)
    const { invoice } = await pos.createSale("cashier_1", "cashier@thsms.dev", {
      storeId: "store_pos_1",
      branchId: "br_main",
      customerId: customer.id,
      pricingTier: "WHOLESALE",
      lines: [{ productId: "prod_beans", pricingTier: "WHOLESALE", qtyScaled: 30000, lineDiscountCents: 0 }],
      orderDiscountCents: 0,
      taxCents: 0,
      payments: [{ method: "DIGITAL", amountCents: 1500, reference: "QR-889" }],
      allowCredit: true,
      idempotencyKey: "wholesale_credit_1",
    });

    assert.equal(invoice.totalCents, 4500);
    assert.equal(invoice.paidCents, 1500);
    assert.equal(invoice.dueCents, 3000);
    assert.equal(invoice.paymentStatus, "PARTIAL");

    // Second credit sale adding 3000 due would push balance to 6000 > 5000 limit -> rejected
    await assert.rejects(
      () =>
        pos.createSale("cashier_1", "cashier@thsms.dev", {
          storeId: "store_pos_1",
          branchId: "br_main",
          customerId: customer.id,
          pricingTier: "WHOLESALE",
          lines: [{ productId: "prod_beans", pricingTier: "WHOLESALE", qtyScaled: 20000 }],
          payments: [],
          allowCredit: true,
          idempotencyKey: "wholesale_credit_over_limit",
        }),
      /Credit limit exceeded/
    );

    // Record 3000 cash repayment settling the invoice
    const repay = await pos.recordCustomerPayment("cashier_1", "cashier@thsms.dev", {
      storeId: "store_pos_1",
      customerId: customer.id,
      invoiceId: invoice.id,
      amountCents: 3000,
      method: "CASH",
      reference: "CASH-SETTLE",
      note: "Final settlement",
      idempotencyKey: "repay_1",
    });

    assert.equal(repay.customer.outstandingBalanceCents, 0);
    assert.equal(repay.ledgerEntry.deltaCents, -3000);
    assert.equal(repay.invoice.dueCents, 0);
    assert.equal(repay.invoice.paymentStatus, "PAID");
  });
});
