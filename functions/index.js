const { onCall, HttpsError } = require("firebase-functions/v2/https");
const { initializeApp, getApps } = require("firebase-admin/app");
const { getFirestore, FieldValue } = require("firebase-admin/firestore");
const {
  CATALOG_MANAGER_ROLES,
  barcodeIndexKey,
  skuIndexKey,
  isValidEan13,
  isValidCode128,
  buildSkuPrefix,
} = require("./catalog_helpers");

const FIRESTORE_DATABASE_ID =
  process.env.THSMS_FIRESTORE_DB_ID ||
  "ai-studio-android-thsms-afeafc6a-68b1-488b-9485-a2b80f1ab4cd";

if (getApps().length === 0) {
  initializeApp();
}

const db = getFirestore(FIRESTORE_DATABASE_ID);

async function requireStoreMembership(storeId, uid, requireCatalogManager) {
  if (!storeId || typeof storeId !== "string") {
    throw new HttpsError("invalid-argument", "storeId is required.");
  }
  const storeRef = db.collection("stores").doc(storeId);
  const storeSnap = await storeRef.get();
  if (!storeSnap.exists) {
    throw new HttpsError("not-found", "Store does not exist.");
  }
  const storeData = storeSnap.data();
  const isOwner = storeData.ownerUid === uid;
  const memberUids = Array.isArray(storeData.memberUids) ? storeData.memberUids : [storeData.ownerUid];
  const memberSnap = await storeRef.collection("members").doc(uid).get();
  const memberData = memberSnap.exists ? memberSnap.data() : null;

  const isMember = isOwner || memberUids.includes(uid) || (memberData && memberData.status === "ACTIVE");
  if (!isMember) {
    throw new HttpsError("permission-denied", "You are not an active member of this store.");
  }

  const effectiveRole = isOwner ? "OWNER" : memberData?.role || "VIEWER";
  if (requireCatalogManager && !CATALOG_MANAGER_ROLES.has(effectiveRole)) {
    throw new HttpsError(
      "permission-denied",
      `Role ${effectiveRole} is not permitted to modify catalog records.`
    );
  }
  return { storeRef, storeData, memberUids, effectiveRole };
}

function serializeProduct(id, data) {
  return {
    id,
    storeId: data.storeId || "",
    sku: data.sku || "",
    name: data.name || "",
    description: data.description || "",
    categoryId: data.categoryId || "",
    categoryName: data.categoryName || "",
    brandId: data.brandId || "",
    brandName: data.brandName || "",
    barcode: data.barcode || "",
    barcodeFormat: data.barcodeFormat || "CODE_128",
    unitPriceCents: Number(data.unitPriceCents || 0),
    wholesalePriceCents: Number(data.wholesalePriceCents || 0),
    costPriceCents: Number(data.costPriceCents || 0),
    currencyCode: data.currencyCode || "USD",
    imageUrl: data.imageUrl || null,
    initialStockQty: Number(data.initialStockQty || 0),
    currentStockQty: Number(data.currentStockQty || 0),
    reorderPoint: Number(data.reorderPoint || 0),
    stockLocation: data.stockLocation || "",
    stockInitialized: Boolean(data.stockInitialized),
    isActive: data.isActive !== false,
    memberUids: Array.isArray(data.memberUids) ? data.memberUids : [],
    createdAtEpochMs: data.createdAt?.toMillis ? data.createdAt.toMillis() : Date.now(),
    updatedAtEpochMs: data.updatedAt?.toMillis ? data.updatedAt.toMillis() : Date.now(),
  };
}

exports.allocateSku = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  const { storeId, storeCode, categoryCode, brandCode, productName } = request.data || {};
  const { storeRef, storeData } = await requireStoreMembership(storeId, request.auth.uid, true);

  const prefix = buildSkuPrefix(storeCode || storeData.code, categoryCode, brandCode, productName);
  const seqRef = storeRef.collection("sequences").doc("sku_counter");

  const sku = await db.runTransaction(async (tx) => {
    const seqSnap = await tx.get(seqRef);
    const nextNum = (seqSnap.exists ? Number(seqSnap.data().next || 1) : 1);
    let candidate = `${prefix}-${String(nextNum).padStart(3, "0")}`.slice(0, 32);
    let cursor = nextNum;

    for (let i = 0; i < 20; i++) {
      const idxSnap = await tx.get(storeRef.collection("sku_index").doc(skuIndexKey(candidate)));
      if (!idxSnap.exists) break;
      cursor += 1;
      candidate = `${prefix}-${String(cursor).padStart(3, "0")}`.slice(0, 32);
    }

    tx.set(seqRef, { next: cursor + 1, updatedAt: FieldValue.serverTimestamp() }, { merge: true });
    return candidate;
  });

  return { sku };
});

exports.upsertProductWithBarcodeCheck = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  const { storeId, product } = request.data || {};
  if (!product || typeof product !== "object") {
    throw new HttpsError("invalid-argument", "Product payload is required.");
  }
  const { storeRef, memberUids } = await requireStoreMembership(storeId, request.auth.uid, true);

  const sku = String(product.sku || "").trim().toUpperCase();
  const name = String(product.name || "").trim();
  const barcode = String(product.barcode || "").trim();
  const barcodeFormat = product.barcodeFormat === "EAN_13" ? "EAN_13" : "CODE_128";

  if (name.length < 2 || name.length > 120) {
    throw new HttpsError("invalid-argument", "Product name must be 2–120 characters.");
  }
  if (!/^[A-Z0-9_\-]{2,32}$/.test(sku)) {
    throw new HttpsError("invalid-argument", "Invalid SKU format.");
  }
  if (barcodeFormat === "EAN_13" && !isValidEan13(barcode)) {
    throw new HttpsError("invalid-argument", `Invalid EAN-13 barcode '${barcode}'.`);
  }
  if (barcodeFormat === "CODE_128" && !isValidCode128(barcode)) {
    throw new HttpsError("invalid-argument", `Invalid Code 128 barcode '${barcode}'.`);
  }

  const productId = product.existingProductId || db.collection("_ids").doc().id;
  const prodRef = storeRef.collection("products").doc(productId);
  const newBcRef = storeRef.collection("barcode_index").doc(barcodeIndexKey(barcode));
  const newSkuRef = storeRef.collection("sku_index").doc(skuIndexKey(sku));

  const saved = await db.runTransaction(async (tx) => {
    const [existingSnap, bcSnap, skuSnap] = await Promise.all([
      tx.get(prodRef),
      tx.get(newBcRef),
      tx.get(newSkuRef),
    ]);

    if (bcSnap.exists && bcSnap.data().productId !== productId) {
      throw new HttpsError("already-exists", `Barcode '${barcode}' is already assigned to another product.`);
    }
    if (skuSnap.exists && skuSnap.data().productId !== productId) {
      throw new HttpsError("already-exists", `SKU '${sku}' is already assigned to another product.`);
    }

    const existing = existingSnap.exists ? existingSnap.data() : null;
    if (existing && existing.barcode && existing.barcode !== barcode) {
      tx.delete(storeRef.collection("barcode_index").doc(barcodeIndexKey(existing.barcode)));
    }
    if (existing && existing.sku && existing.sku !== sku) {
      tx.delete(storeRef.collection("sku_index").doc(skuIndexKey(existing.sku)));
    }

    const unitPriceCents = Math.max(0, Math.round(Number(product.unitPriceCents || 0)));
    const wholesalePriceCents = Math.max(0, Math.round(Number(product.wholesalePriceCents || 0)));
    const costPriceCents = Math.max(0, Math.round(Number(product.costPriceCents || 0)));
    const initialStockQty = existing
      ? Number(existing.initialStockQty || 0)
      : Math.max(0, Math.round(Number(product.initialStockQty || 0)));
    const currentStockQty = existing
      ? Number(existing.currentStockQty || 0)
      : initialStockQty;
    const reorderPoint = Math.max(0, Math.round(Number(product.reorderPoint || 0)));
    const stockLocation = String(product.stockLocation || "").trim();
    const stockInitialized = existing
      ? Boolean(existing.stockInitialized)
      : initialStockQty > 0 || stockLocation.length > 0;

    const docPayload = {
      storeId,
      sku,
      name,
      description: String(product.description || "").trim(),
      categoryId: String(product.categoryId || ""),
      categoryName: String(product.categoryName || ""),
      brandId: String(product.brandId || ""),
      brandName: String(product.brandName || ""),
      barcode,
      barcodeFormat,
      unitPriceCents,
      wholesalePriceCents,
      costPriceCents,
      currencyCode: String(product.currencyCode || "USD").trim().toUpperCase(),
      ...(product.imageUrl ? { imageUrl: String(product.imageUrl) } : {}),
      initialStockQty,
      currentStockQty,
      reorderPoint,
      stockLocation,
      stockInitialized,
      isActive: product.isActive !== false,
      memberUids,
      createdAt: existing?.createdAt || FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    };

    tx.set(prodRef, docPayload);
    tx.set(newBcRef, {
      storeId,
      barcode,
      barcodeFormat,
      productId,
      sku,
      memberUids,
      createdAt: bcSnap.exists ? bcSnap.data().createdAt : FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });
    tx.set(newSkuRef, {
      storeId,
      sku,
      productId,
      memberUids,
      createdAt: skuSnap.exists ? skuSnap.data().createdAt : FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });

    if (
      !existing ||
      Number(existing.unitPriceCents) !== unitPriceCents ||
      Number(existing.costPriceCents) !== costPriceCents
    ) {
      const histRef = prodRef.collection("price_history").doc();
      tx.set(histRef, {
        storeId,
        productId,
        sku,
        previousPriceCents: existing ? Number(existing.unitPriceCents || 0) : 0,
        newPriceCents: unitPriceCents,
        previousCostCents: existing ? Number(existing.costPriceCents || 0) : 0,
        newCostCents: costPriceCents,
        currencyCode: docPayload.currencyCode,
        reason: String(product.priceChangeReason || (existing ? "Price updated" : "Initial catalog price")),
        changedByUid: request.auth.uid,
        changedByEmail: request.auth.token.email || "",
        memberUids,
        createdAt: FieldValue.serverTimestamp(),
      });
    }

    if (!existing && stockInitialized) {
      const stockRef = storeRef.collection("stock_inits").doc();
      tx.set(stockRef, {
        storeId,
        productId,
        sku,
        quantity: initialStockQty,
        reorderPoint,
        location: stockLocation,
        note: String(product.stockNote || "Initial stock setup"),
        initializedByUid: request.auth.uid,
        initializedByEmail: request.auth.token.email || "",
        memberUids,
        createdAt: FieldValue.serverTimestamp(),
      });
    }

    return docPayload;
  });

  return { product: serializeProduct(productId, saved) };
});

exports.lookupProductByBarcode = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  const { storeId, barcode } = request.data || {};
  const { storeRef } = await requireStoreMembership(storeId, request.auth.uid, false);
  const clean = String(barcode || "").trim();
  if (!clean) {
    throw new HttpsError("invalid-argument", "Barcode is required.");
  }
  const bcSnap = await storeRef.collection("barcode_index").doc(barcodeIndexKey(clean)).get();
  if (!bcSnap.exists) {
    return { product: null };
  }
  const productId = bcSnap.data().productId;
  const prodSnap = await storeRef.collection("products").doc(productId).get();
  if (!prodSnap.exists) {
    return { product: null };
  }
  return { product: serializeProduct(prodSnap.id, prodSnap.data()) };
});

exports.importCatalogCsv = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  const { storeId, rows } = request.data || {};
  if (!Array.isArray(rows)) {
    throw new HttpsError("invalid-argument", "rows must be an array.");
  }
  const { storeRef, memberUids } = await requireStoreMembership(storeId, request.auth.uid, true);

  let createdCount = 0;
  let skippedCount = 0;
  const errors = [];

  for (let i = 0; i < rows.length; i++) {
    const row = rows[i];
    try {
      const sku = String(row.sku || "").trim().toUpperCase();
      const barcode = String(row.barcode || "").trim();
      const format = row.barcodeFormat === "EAN_13" ? "EAN_13" : "CODE_128";
      if (!sku || !barcode) throw new Error("SKU and barcode are required.");
      if (format === "EAN_13" && !isValidEan13(barcode)) throw new Error("Invalid EAN-13 check digit.");

      await db.runTransaction(async (tx) => {
        const bcRef = storeRef.collection("barcode_index").doc(barcodeIndexKey(barcode));
        const skuRef = storeRef.collection("sku_index").doc(skuIndexKey(sku));
        const [bcSnap, skuSnap] = await Promise.all([tx.get(bcRef), tx.get(skuRef)]);
        if (bcSnap.exists) throw new Error(`Duplicate barcode '${barcode}'`);
        if (skuSnap.exists) throw new Error(`Duplicate SKU '${sku}'`);

        const prodRef = storeRef.collection("products").doc();
        const unitPriceCents = Math.max(0, Math.round(Number(row.unitPriceCents || 0)));
        const wholesalePriceCents = Math.max(0, Math.round(Number(row.wholesalePriceCents || 0)));
        const costPriceCents = Math.max(0, Math.round(Number(row.costPriceCents || 0)));
        const initialStockQty = Math.max(0, Math.round(Number(row.initialStockQty || 0)));
        const reorderPoint = Math.max(0, Math.round(Number(row.reorderPoint || 0)));
        const stockLocation = String(row.stockLocation || "");
        const stockInitialized = initialStockQty > 0 || stockLocation.length > 0;

        tx.set(prodRef, {
          storeId,
          sku,
          name: String(row.name || "").trim(),
          description: String(row.description || "").trim(),
          categoryId: String(row.categoryId || ""),
          categoryName: String(row.categoryName || ""),
          brandId: String(row.brandId || ""),
          brandName: String(row.brandName || ""),
          barcode,
          barcodeFormat: format,
          unitPriceCents,
          wholesalePriceCents,
          costPriceCents,
          currencyCode: String(row.currencyCode || "USD").trim().toUpperCase(),
          initialStockQty,
          currentStockQty: initialStockQty,
          reorderPoint,
          stockLocation,
          stockInitialized,
          isActive: row.isActive !== false,
          memberUids,
          createdAt: FieldValue.serverTimestamp(),
          updatedAt: FieldValue.serverTimestamp(),
        });
        tx.set(bcRef, {
          storeId,
          barcode,
          barcodeFormat: format,
          productId: prodRef.id,
          sku,
          memberUids,
          createdAt: FieldValue.serverTimestamp(),
          updatedAt: FieldValue.serverTimestamp(),
        });
        tx.set(skuRef, {
          storeId,
          sku,
          productId: prodRef.id,
          memberUids,
          createdAt: FieldValue.serverTimestamp(),
          updatedAt: FieldValue.serverTimestamp(),
        });
      });
      createdCount += 1;
    } catch (err) {
      skippedCount += 1;
      errors.push({
        rowNumber: i + 2,
        identifier: String(row?.sku || row?.barcode || `Row ${i + 2}`),
        reason: err.message || "Import failed",
      });
    }
  }

  return { createdCount, updatedCount: 0, skippedCount, errors };
});

exports.initializeProductStock = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  const { storeId, productId, quantity, reorderPoint, location, note } = request.data || {};
  const { storeRef, memberUids } = await requireStoreMembership(storeId, request.auth.uid, true);

  const qty = Math.max(0, Math.round(Number(quantity || 0)));
  const reorder = Math.max(0, Math.round(Number(reorderPoint || 0)));
  const cleanLocation = String(location || "").trim();
  const cleanNote = String(note || "Stock initialized").trim();

  const prodRef = storeRef.collection("products").doc(productId);
  const stockRef = storeRef.collection("stock_inits").doc();

  const result = await db.runTransaction(async (tx) => {
    const prodSnap = await tx.get(prodRef);
    if (!prodSnap.exists) {
      throw new HttpsError("not-found", "Product does not exist.");
    }
    const existing = prodSnap.data();
    const updatedProduct = {
      ...existing,
      initialStockQty: qty,
      currentStockQty: qty,
      reorderPoint: reorder,
      stockLocation: cleanLocation,
      stockInitialized: true,
      updatedAt: FieldValue.serverTimestamp(),
    };
    const stockPayload = {
      storeId,
      productId,
      sku: existing.sku,
      quantity: qty,
      reorderPoint: reorder,
      location: cleanLocation,
      note: cleanNote,
      initializedByUid: request.auth.uid,
      initializedByEmail: request.auth.token.email || "",
      memberUids,
      createdAt: FieldValue.serverTimestamp(),
    };
    tx.update(prodRef, {
      initialStockQty: qty,
      currentStockQty: qty,
      reorderPoint: reorder,
      stockLocation: cleanLocation,
      stockInitialized: true,
      updatedAt: FieldValue.serverTimestamp(),
    });
    tx.set(stockRef, stockPayload);
    return { updatedProduct, stockPayload };
  });

  return {
    product: serializeProduct(productId, result.updatedProduct),
    stockRecord: {
      id: stockRef.id,
      ...result.stockPayload,
      createdAtEpochMs: Date.now(),
    },
  };
});

// --- Phase 3: Server-Authoritative Branch Inventory Cloud Functions ---
const { createInventoryService } = require("./inventory_helpers");

const inventoryService = createInventoryService(db, FieldValue, requireStoreMembership);

exports.upsertBranch = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  return inventoryService.upsertBranch(
    request.auth.uid,
    request.auth.token.email || "",
    request.data
  );
});

exports.receiveInventoryStock = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  return inventoryService.receiveInventoryStock(
    request.auth.uid,
    request.auth.token.email || "",
    request.data
  );
});

exports.adjustInventoryStock = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  return inventoryService.adjustInventoryStock(
    request.auth.uid,
    request.auth.token.email || "",
    request.data
  );
});

exports.recordDamagedStock = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  return inventoryService.recordDamagedStock(
    request.auth.uid,
    request.auth.token.email || "",
    request.data
  );
});

exports.submitStockCount = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  return inventoryService.submitStockCount(
    request.auth.uid,
    request.auth.token.email || "",
    request.data
  );
});

exports.transferInventoryStock = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  return inventoryService.transferInventoryStock(
    request.auth.uid,
    request.auth.token.email || "",
    request.data
  );
});

exports.reconcileBranchInventory = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  return inventoryService.reconcileBranchInventory(
    request.auth.uid,
    request.auth.token.email || "",
    request.data
  );
});

// --- Phase 4: Server-Authoritative POS, Sequential Invoices & Customer Ledger ---
const { createPosService } = require("./pos_helpers");

const posService = createPosService(db, FieldValue, requireStoreMembership);

exports.upsertCustomer = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  return posService.upsertCustomer(
    request.auth.uid,
    request.auth.token.email || "",
    request.data
  );
});

exports.createSale = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  return posService.createSale(
    request.auth.uid,
    request.auth.token.email || "",
    request.data
  );
});

exports.recordCustomerPayment = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  return posService.recordCustomerPayment(
    request.auth.uid,
    request.auth.token.email || "",
    request.data
  );
});

// --- Phase 5: Purchasing, Returns, Expenses, Cashbook, Supplier/Customer Ledgers & Daily Closing ---
const { createFinanceService } = require("./finance_helpers");

const financeService = createFinanceService(db, FieldValue, requireStoreMembership);

exports.upsertSupplier = onCall(async (request) => {
  if (!request.auth) throw new HttpsError("unauthenticated", "Authentication is required.");
  return financeService.upsertSupplier(request.auth.uid, request.auth.token.email || "", request.data);
});

exports.createPurchaseOrder = onCall(async (request) => {
  if (!request.auth) throw new HttpsError("unauthenticated", "Authentication is required.");
  return financeService.createPurchaseOrder(request.auth.uid, request.auth.token.email || "", request.data);
});

exports.receivePurchaseOrder = onCall(async (request) => {
  if (!request.auth) throw new HttpsError("unauthenticated", "Authentication is required.");
  return financeService.receivePurchaseOrder(request.auth.uid, request.auth.token.email || "", request.data);
});

exports.cancelPurchaseOrder = onCall(async (request) => {
  if (!request.auth) throw new HttpsError("unauthenticated", "Authentication is required.");
  return financeService.cancelPurchaseOrder(request.auth.uid, request.auth.token.email || "", request.data);
});

exports.createSupplierInvoice = onCall(async (request) => {
  if (!request.auth) throw new HttpsError("unauthenticated", "Authentication is required.");
  return financeService.createSupplierInvoice(request.auth.uid, request.auth.token.email || "", request.data);
});

exports.recordSupplierPayment = onCall(async (request) => {
  if (!request.auth) throw new HttpsError("unauthenticated", "Authentication is required.");
  return financeService.recordSupplierPayment(request.auth.uid, request.auth.token.email || "", request.data);
});

exports.createSalesReturn = onCall(async (request) => {
  if (!request.auth) throw new HttpsError("unauthenticated", "Authentication is required.");
  return financeService.createSalesReturn(request.auth.uid, request.auth.token.email || "", request.data);
});

exports.createPurchaseReturn = onCall(async (request) => {
  if (!request.auth) throw new HttpsError("unauthenticated", "Authentication is required.");
  return financeService.createPurchaseReturn(request.auth.uid, request.auth.token.email || "", request.data);
});

exports.recordExpense = onCall(async (request) => {
  if (!request.auth) throw new HttpsError("unauthenticated", "Authentication is required.");
  return financeService.recordExpense(request.auth.uid, request.auth.token.email || "", request.data);
});

exports.recordCashbookAdjustment = onCall(async (request) => {
  if (!request.auth) throw new HttpsError("unauthenticated", "Authentication is required.");
  return financeService.recordCashbookAdjustment(request.auth.uid, request.auth.token.email || "", request.data);
});

exports.closeDailyRegister = onCall(async (request) => {
  if (!request.auth) throw new HttpsError("unauthenticated", "Authentication is required.");
  return financeService.closeDailyRegister(request.auth.uid, request.auth.token.email || "", request.data);
});
