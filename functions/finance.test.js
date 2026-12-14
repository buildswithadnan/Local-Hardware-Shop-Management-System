const { test, before, after, beforeEach } = require("node:test");
const assert = require("node:assert/strict");
const { initializeTestEnvironment } = require("@firebase/rules-unit-testing");
const {
  QTY_SCALE,
  verifyBranchLedgerReconciliation,
} = require("./inventory_helpers");
const { createPosService } = require("./pos_helpers");
const { createFinanceService, toBusinessDate } = require("./finance_helpers");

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

function withServices(fn) {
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
    const finance = createFinanceService(db, FieldValueShim, requireStoreMembership);
    await fn(db, pos, finance);
  });
}

async function seedFinanceStore(db) {
  const storeRef = db.collection("stores").doc("store_fin_1");
  await storeRef.set({
    name: "THSMS Flagship",
    code: "FIN01",
    currencyCode: "USD",
    timezone: "UTC",
    ownerUid: "owner_1",
    memberUids: ["owner_1", "cashier_1", "clerk_1"],
  });
  await storeRef.collection("members").doc("cashier_1").set({ role: "CASHIER", status: "ACTIVE" });
  await storeRef.collection("members").doc("clerk_1").set({ role: "INVENTORY_CLERK", status: "ACTIVE" });
  await storeRef.collection("branches").doc("br_main").set({
    storeId: "store_fin_1",
    code: "MAIN",
    name: "Main Store",
    isDefault: true,
    isActive: true,
    memberUids: ["owner_1", "cashier_1", "clerk_1"],
  });
  await storeRef.collection("products").doc("prod_a").set({
    storeId: "store_fin_1",
    sku: "SKU-A",
    name: "Arabica Roast 1kg",
    unitPriceCents: 2500,
    wholesalePriceCents: 2000,
    costPriceCents: 1000,
    currencyCode: "USD",
    reorderPoint: 2,
    isActive: true,
    memberUids: ["owner_1", "cashier_1", "clerk_1"],
  });
  await storeRef.collection("products").doc("prod_b").set({
    storeId: "store_fin_1",
    sku: "SKU-B",
    name: "Ceramic Dripper",
    unitPriceCents: 4000,
    wholesalePriceCents: 3200,
    costPriceCents: 1800,
    currencyCode: "USD",
    reorderPoint: 1,
    isActive: true,
    memberUids: ["owner_1", "cashier_1", "clerk_1"],
  });
  return storeRef;
}

test("Purchase orders support partial receiving, WAC calculation, auto supplier invoice, and multi-invoice payment allocation", async () => {
  await withServices(async (db, _pos, finance) => {
    const storeRef = await seedFinanceStore(db);

    const { supplier } = await finance.upsertSupplier("clerk_1", "clerk@thsms.dev", {
      storeId: "store_fin_1",
      name: "Origin Coffee Imports",
      contactName: "Elena",
      phone: "555-0199",
      email: "billing@origin.test",
      paymentTermsDays: 14,
    });

    // Order 10 units @ 1000c = 10000c
    const { purchaseOrder } = await finance.createPurchaseOrder("clerk_1", "clerk@thsms.dev", {
      storeId: "store_fin_1",
      branchId: "br_main",
      supplierId: supplier.id,
      lines: [{ productId: "prod_a", orderedScaled: 10 * Number(QTY_SCALE), unitCostCents: 1000 }],
      taxCents: 0,
      idempotencyKey: "po_1",
    });
    assert.equal(purchaseOrder.poNumber, "PO-MAIN-000001");
    assert.equal(purchaseOrder.status, "ORDERED");

    // Partial receive 4 units @ 1000c with auto-created supplier invoice
    const rcv1 = await finance.receivePurchaseOrder("clerk_1", "clerk@thsms.dev", {
      storeId: "store_fin_1",
      purchaseOrderId: purchaseOrder.id,
      lines: [{ productId: "prod_a", receiveScaled: 4 * Number(QTY_SCALE) }],
      autoCreateInvoice: true,
      vendorInvoiceNumber: "ORIG-INV-01",
      idempotencyKey: "rcv_1",
    });
    assert.equal(rcv1.purchaseOrder.status, "PARTIALLY_RECEIVED");
    assert.equal(rcv1.supplierInvoice.totalCents, 4000);
    assert.equal(rcv1.supplierInvoice.dueCents, 4000);

    // Over-receiving remaining 7 (> 6) must fail atomically
    await assert.rejects(
      () =>
        finance.receivePurchaseOrder("clerk_1", "clerk@thsms.dev", {
          storeId: "store_fin_1",
          purchaseOrderId: purchaseOrder.id,
          lines: [{ productId: "prod_a", receiveScaled: 7 * Number(QTY_SCALE) }],
          idempotencyKey: "rcv_over",
        }),
      /Cannot receive more than remaining/
    );

    // Partial receive remaining 6 units @ higher cost 1500c -> WAC = (4*1000 + 6*1500)/10 = 1300c
    const rcv2 = await finance.receivePurchaseOrder("clerk_1", "clerk@thsms.dev", {
      storeId: "store_fin_1",
      purchaseOrderId: purchaseOrder.id,
      lines: [{ productId: "prod_a", receiveScaled: 6 * Number(QTY_SCALE), unitCostCents: 1500 }],
      autoCreateInvoice: true,
      vendorInvoiceNumber: "ORIG-INV-02",
      idempotencyKey: "rcv_2",
    });
    assert.equal(rcv2.purchaseOrder.status, "RECEIVED");
    assert.equal(rcv2.supplierInvoice.totalCents, 9000);

    const balSnap = await storeRef.collection("inventory_balances").doc("br_main_prod_a").get();
    assert.equal(balSnap.data().onHandScaled, 10 * Number(QTY_SCALE));
    assert.equal(balSnap.data().weightedAvgCostCents, 1300);
    assert.equal(balSnap.data().valuationCents, 13000);

    // Supplier payment requires transaction reference and allocates accurately across bills
    await assert.rejects(
      () =>
        finance.recordSupplierPayment("owner_1", "owner@thsms.dev", {
          storeId: "store_fin_1",
          branchId: "br_main",
          supplierId: supplier.id,
          amountCents: 5000,
          method: "DIGITAL",
          reference: "",
          idempotencyKey: "spay_no_ref",
        }),
      /Transaction reference is required/
    );

    // Cashier role cannot record supplier payments
    await assert.rejects(
      () =>
        finance.recordSupplierPayment("cashier_1", "cashier@thsms.dev", {
          storeId: "store_fin_1",
          branchId: "br_main",
          supplierId: supplier.id,
          amountCents: 5000,
          method: "DIGITAL",
          reference: "WIRE-001",
          idempotencyKey: "spay_cashier_denied",
        })
    );

    // Explicit allocation: settle bill 1 (4000) + pay 1000 toward bill 2 (9000)
    const payRes = await finance.recordSupplierPayment("owner_1", "owner@thsms.dev", {
      storeId: "store_fin_1",
      branchId: "br_main",
      supplierId: supplier.id,
      amountCents: 5000,
      method: "DIGITAL",
      reference: "WIRE-2026-001",
      allocations: [
        { targetId: rcv1.supplierInvoice.id, amountCents: 4000 },
        { targetId: rcv2.supplierInvoice.id, amountCents: 1000 },
      ],
      idempotencyKey: "spay_1",
    });
    assert.equal(payRes.supplier.payableBalanceCents, 8000);
    assert.equal(payRes.ledgerEntry.deltaCents, -5000);

    const inv1Snap = await storeRef.collection("supplier_invoices").doc(rcv1.supplierInvoice.id).get();
    const inv2Snap = await storeRef.collection("supplier_invoices").doc(rcv2.supplierInvoice.id).get();
    assert.equal(inv1Snap.data().status, "PAID");
    assert.equal(inv1Snap.data().dueCents, 0);
    assert.equal(inv2Snap.data().status, "PARTIAL");
    assert.equal(inv2Snap.data().dueCents, 8000);
  });
});

test("Sales returns enforce original sale qty cap across partial returns and keep damaged items out of sellable stock", async () => {
  await withServices(async (db, pos, finance) => {
    const storeRef = await seedFinanceStore(db);
    const { supplier } = await finance.upsertSupplier("owner_1", "owner@thsms.dev", {
      storeId: "store_fin_1",
      name: "Supplier One",
    });
    const { purchaseOrder } = await finance.createPurchaseOrder("owner_1", "owner@thsms.dev", {
      storeId: "store_fin_1",
      branchId: "br_main",
      supplierId: supplier.id,
      lines: [
        { productId: "prod_a", orderedScaled: 10 * Number(QTY_SCALE), unitCostCents: 1000 },
        { productId: "prod_b", orderedScaled: 10 * Number(QTY_SCALE), unitCostCents: 1800 },
      ],
      idempotencyKey: "po_seed_sr",
    });
    await finance.receivePurchaseOrder("owner_1", "owner@thsms.dev", {
      storeId: "store_fin_1",
      purchaseOrderId: purchaseOrder.id,
      lines: [
        { productId: "prod_a", receiveScaled: 10 * Number(QTY_SCALE) },
        { productId: "prod_b", receiveScaled: 10 * Number(QTY_SCALE) },
      ],
      idempotencyKey: "rcv_seed_sr",
    });

    // Sell 3x prod_a (@ 2500 = 7500) and 2x prod_b (@ 4000 = 8000) -> Total 15500
    const { invoice } = await pos.createSale("cashier_1", "cashier@thsms.dev", {
      storeId: "store_fin_1",
      branchId: "br_main",
      pricingTier: "RETAIL",
      lines: [
        { productId: "prod_a", pricingTier: "RETAIL", qtyScaled: 3 * Number(QTY_SCALE) },
        { productId: "prod_b", pricingTier: "RETAIL", qtyScaled: 2 * Number(QTY_SCALE) },
      ],
      payments: [{ method: "CASH", amountCents: 15500 }],
      allowCredit: false,
      idempotencyKey: "sale_for_return",
    });

    // Return 1x prod_a (RESELLABLE -> enters sellable stock) and 1x prod_b (DAMAGED -> MUST NOT enter sellable stock)
    const sr1 = await finance.createSalesReturn("cashier_1", "cashier@thsms.dev", {
      storeId: "store_fin_1",
      invoiceId: invoice.id,
      lines: [
        { productId: "prod_a", qtyScaled: 1 * Number(QTY_SCALE), condition: "RESELLABLE" },
        { productId: "prod_b", qtyScaled: 1 * Number(QTY_SCALE), condition: "DAMAGED" },
      ],
      refundMethod: "CASH",
      reference: "CASH-REF-1",
      reason: "Customer changed mind + cracked handle",
      idempotencyKey: "sret_1",
    });
    assert.equal(sr1.salesReturn.totalRefundCents, 6500);

    const balA = (await storeRef.collection("inventory_balances").doc("br_main_prod_a").get()).data();
    const balB = (await storeRef.collection("inventory_balances").doc("br_main_prod_b").get()).data();
    // prod_a: started 10, sold 3 -> 7, returned 1 RESELLABLE -> 8 sellable, 0 damaged
    assert.equal(balA.onHandScaled, 8 * Number(QTY_SCALE));
    assert.equal(balA.damagedScaled, 0);
    // prod_b: started 10, sold 2 -> 8, returned 1 DAMAGED -> STILL 8 sellable, 1 damaged!
    assert.equal(balB.onHandScaled, 8 * Number(QTY_SCALE));
    assert.equal(balB.damagedScaled, 1 * Number(QTY_SCALE));

    // Attempt to return 3x prod_a (already returned 1 of 3 -> only 2 remaining!) MUST FAIL
    await assert.rejects(
      () =>
        finance.createSalesReturn("cashier_1", "cashier@thsms.dev", {
          storeId: "store_fin_1",
          invoiceId: invoice.id,
          lines: [{ productId: "prod_a", qtyScaled: 3 * Number(QTY_SCALE), condition: "RESELLABLE" }],
          refundMethod: "CASH",
          reason: "Over-return attempt",
          idempotencyKey: "sret_over",
        }),
      /exceeds original sale quantity/
    );

    // Reconciliation stays 100% clean because damaged return recorded deltaScaled = 0
    const balList = (await storeRef.collection("inventory_balances").get()).docs.map((d) => d.data());
    const movList = (await storeRef.collection("inventory_movements").get()).docs.map((d) => d.data());
    const recon = verifyBranchLedgerReconciliation(balList, movList);
    assert.equal(recon.isClean, true);
  });
});

test("Purchase returns, customer FIFO payments, expenses, cashbook, and daily closing variance compute accurately", async () => {
  await withServices(async (db, pos, finance) => {
    const storeRef = await seedFinanceStore(db);
    const { supplier } = await finance.upsertSupplier("owner_1", "owner@thsms.dev", {
      storeId: "store_fin_1",
      name: "Roaster Direct",
    });
    const { customer } = await pos.upsertCustomer("cashier_1", "cashier@thsms.dev", {
      storeId: "store_fin_1",
      name: "Cafe Nova",
      creditLimitCents: 50000,
    });

    const { purchaseOrder } = await finance.createPurchaseOrder("owner_1", "owner@thsms.dev", {
      storeId: "store_fin_1",
      branchId: "br_main",
      supplierId: supplier.id,
      lines: [{ productId: "prod_a", orderedScaled: 10 * Number(QTY_SCALE), unitCostCents: 1000 }],
      idempotencyKey: "po_pr",
    });
    const rcv = await finance.receivePurchaseOrder("owner_1", "owner@thsms.dev", {
      storeId: "store_fin_1",
      purchaseOrderId: purchaseOrder.id,
      lines: [{ productId: "prod_a", receiveScaled: 10 * Number(QTY_SCALE) }],
      autoCreateInvoice: true,
      vendorInvoiceNumber: "RD-100",
      idempotencyKey: "rcv_pr",
    });

    // Purchase return 2 units -> deducts stock to 8, credits supplier payable by 2000 (10000 -> 8000)
    const pr = await finance.createPurchaseReturn("owner_1", "owner@thsms.dev", {
      storeId: "store_fin_1",
      purchaseOrderId: purchaseOrder.id,
      supplierInvoiceId: rcv.supplierInvoice.id,
      lines: [{ productId: "prod_a", qtyScaled: 2 * Number(QTY_SCALE) }],
      refundMethod: "SUPPLIER_CREDIT",
      reason: "Wrong roast batch",
      idempotencyKey: "pret_1",
    });
    assert.equal(pr.purchaseReturn.totalCreditCents, 2000);
    assert.equal(
      (await storeRef.collection("suppliers").doc(supplier.id).get()).data().payableBalanceCents,
      8000
    );

    // Opening cash float = 10000c
    const today = toBusinessDate();
    await finance.recordCashbookAdjustment("cashier_1", "cashier@thsms.dev", {
      storeId: "store_fin_1",
      branchId: "br_main",
      entryType: "OPENING_FLOAT",
      method: "CASH",
      amountCents: 10000,
      transactionReference: "FLOAT-AM",
      businessDate: today,
      idempotencyKey: "cb_float",
    });

    // Credit sale 1 (due 2500) + Credit sale 2 (due 2500)
    await pos.createSale("cashier_1", "cashier@thsms.dev", {
      storeId: "store_fin_1",
      branchId: "br_main",
      customerId: customer.id,
      lines: [{ productId: "prod_a", qtyScaled: 1 * Number(QTY_SCALE) }],
      payments: [],
      allowCredit: true,
      idempotencyKey: "sale_c1",
    });
    await pos.createSale("cashier_1", "cashier@thsms.dev", {
      storeId: "store_fin_1",
      branchId: "br_main",
      customerId: customer.id,
      lines: [{ productId: "prod_a", qtyScaled: 1 * Number(QTY_SCALE) }],
      payments: [],
      allowCredit: true,
      idempotencyKey: "sale_c2",
    });

    // Customer pays 3000 CASH via FIFO (settles inv 1 for 2500 + partial 500 on inv 2) -> +3000 cash in
    const cpay = await pos.recordCustomerPayment("cashier_1", "cashier@thsms.dev", {
      storeId: "store_fin_1",
      customerId: customer.id,
      branchId: "br_main",
      amountCents: 3000,
      method: "CASH",
      reference: "CASH-RCP-01",
      idempotencyKey: "cpay_fifo",
    });
    assert.equal(cpay.customer.outstandingBalanceCents, 2000);

    // Record cash expense 1200 -> -1200 cash out
    await finance.recordExpense("cashier_1", "cashier@thsms.dev", {
      storeId: "store_fin_1",
      branchId: "br_main",
      category: "SUPPLIES",
      vendorName: "Paper Mart",
      description: "Receipt paper rolls",
      amountCents: 1200,
      paymentMethod: "CASH",
      reference: "PETTY-01",
      idempotencyKey: "exp_1",
    });

    // Expected cash = 10000 (float) + 3000 (cash collection) - 1200 (expense) = 11800
    // Counted cash = 11700 -> Variance = -100
    const closing = await finance.closeDailyRegister("cashier_1", "cashier@thsms.dev", {
      storeId: "store_fin_1",
      branchId: "br_main",
      businessDate: today,
      openingCashCents: 10000,
      countedCashCents: 11700,
      note: "End of shift count",
      idempotencyKey: "close_today",
    });
    assert.equal(closing.dailyClosing.openingCashCents, 10000);
    assert.equal(closing.dailyClosing.cashInCents, 3000);
    assert.equal(closing.dailyClosing.cashOutCents, 1200);
    assert.equal(closing.dailyClosing.expectedCashCents, 11800);
    assert.equal(closing.dailyClosing.varianceCents, -100);
    assert.equal(closing.dailyClosing.expensesCents, 1200);
    assert.equal(closing.dailyClosing.customerCollectionsCents, 3000);

    // Duplicate closing on same branch + date is blocked even with a new idempotencyKey
    await assert.rejects(
      () =>
        finance.closeDailyRegister("owner_1", "owner@thsms.dev", {
          storeId: "store_fin_1",
          branchId: "br_main",
          businessDate: today,
          openingCashCents: 10000,
          countedCashCents: 11800,
          idempotencyKey: "close_duplicate",
        }),
      /already finalized/
    );
  });
});
