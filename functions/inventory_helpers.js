let HttpsError;
try {
  ({ HttpsError } = require("firebase-functions/v2/https"));
} catch {
  HttpsError = class HttpsError extends Error {
    constructor(code, message) {
      super(message);
      this.code = code;
      this.name = "HttpsError";
    }
  };
}
const { toFirestoreSafeId } = require("./catalog_helpers");

const QTY_SCALE = 10000n;
const VALID_UOMS = new Set(["UNIT", "KG", "G", "L", "ML", "M", "BOX"]);

function normalizeUom(raw) {
  const clean = String(raw || "UNIT").trim().toUpperCase();
  if (clean === "LITER") return "L";
  if (clean === "METER") return "M";
  return VALID_UOMS.has(clean) ? clean : "UNIT";
}

function toSafeInt(value, fallback = 0) {
  const num = Number(value);
  if (!Number.isFinite(num)) return fallback;
  return Math.trunc(num);
}

function mulDivRoundHalfUpBigInt(aBig, bBig, divisorBig) {
  if (divisorBig <= 0n) throw new Error("Divisor must be positive");
  if (aBig === 0n || bBig === 0n) return 0n;
  const negative = (aBig < 0n) !== (bBig < 0n);
  const absA = aBig < 0n ? -aBig : aBig;
  const absB = bBig < 0n ? -bBig : bBig;
  const absProduct = absA * absB;
  const quotient = (absProduct + divisorBig / 2n) / divisorBig;
  return negative ? -quotient : quotient;
}

function computeValuationCents(onHandScaled, wacCents) {
  const qtyBig = BigInt(toSafeInt(onHandScaled, 0));
  const wacBig = BigInt(Math.max(0, toSafeInt(wacCents, 0)));
  if (qtyBig <= 0n || wacBig <= 0n) return 0;
  return Number(mulDivRoundHalfUpBigInt(qtyBig, wacBig, QTY_SCALE));
}

function computeWeightedAverageCostCents(
  oldQtyScaled,
  oldWacCents,
  addedQtyScaled,
  addedUnitCostCents
) {
  const oldQty = BigInt(toSafeInt(oldQtyScaled, 0));
  const addedQty = BigInt(toSafeInt(addedQtyScaled, 0));
  const oldWac = BigInt(Math.max(0, toSafeInt(oldWacCents, 0)));
  const addedCost = BigInt(Math.max(0, toSafeInt(addedUnitCostCents, 0)));

  if (addedQty <= 0n) return Number(oldWac);
  if (oldQty <= 0n) return Number(addedCost);

  const totalQty = oldQty + addedQty;
  const totalCostNumerator = oldQty * oldWac + addedQty * addedCost;
  const newWac = (totalCostNumerator + totalQty / 2n) / totalQty;
  return Number(newWac);
}

function isLowStockBalance(onHandScaled, reorderPointScaled) {
  const onHand = toSafeInt(onHandScaled, 0);
  const reorder = toSafeInt(reorderPointScaled, 0);
  if (onHand <= 0) return true;
  return reorder > 0 && onHand <= reorder;
}

function balanceDocId(branchId, productId) {
  return `${toFirestoreSafeId(branchId)}_${toFirestoreSafeId(productId)}`.slice(0, 128);
}

function serializeTimestampMs(ts) {
  if (!ts) return Date.now();
  if (typeof ts === "number") return ts;
  if (typeof ts.toMillis === "function") return ts.toMillis();
  return Date.now();
}

function serializeBranch(id, data) {
  return {
    id,
    storeId: data.storeId || "",
    code: data.code || "",
    name: data.name || "",
    address: data.address || "",
    isDefault: Boolean(data.isDefault),
    isActive: data.isActive !== false,
    memberUids: Array.isArray(data.memberUids) ? data.memberUids : [],
    createdAtEpochMs: serializeTimestampMs(data.createdAt),
    updatedAtEpochMs: serializeTimestampMs(data.updatedAt),
  };
}

function serializeBalance(id, data) {
  return {
    id,
    storeId: data.storeId || "",
    branchId: data.branchId || "",
    branchName: data.branchName || "",
    productId: data.productId || "",
    sku: data.sku || "",
    productName: data.productName || "",
    unitOfMeasure: normalizeUom(data.unitOfMeasure),
    onHandScaled: toSafeInt(data.onHandScaled, 0),
    reservedScaled: toSafeInt(data.reservedScaled, 0),
    damagedScaled: toSafeInt(data.damagedScaled, 0),
    reorderPointScaled: toSafeInt(data.reorderPointScaled, 0),
    weightedAvgCostCents: toSafeInt(data.weightedAvgCostCents, 0),
    valuationCents: toSafeInt(data.valuationCents, 0),
    currencyCode: data.currencyCode || "USD",
    isLowStock: Boolean(data.isLowStock),
    version: toSafeInt(data.version, 0),
    lastMovementId: data.lastMovementId || "",
    memberUids: Array.isArray(data.memberUids) ? data.memberUids : [],
    createdAtEpochMs: serializeTimestampMs(data.createdAt),
    updatedAtEpochMs: serializeTimestampMs(data.updatedAt),
  };
}

function serializeMovement(id, data) {
  return {
    id,
    storeId: data.storeId || "",
    branchId: data.branchId || "",
    branchName: data.branchName || "",
    productId: data.productId || "",
    sku: data.sku || "",
    productName: data.productName || "",
    unitOfMeasure: normalizeUom(data.unitOfMeasure),
    type: data.type || "ADJUSTMENT_IN",
    deltaScaled: toSafeInt(data.deltaScaled, 0),
    balanceBeforeScaled: toSafeInt(data.balanceBeforeScaled, 0),
    balanceAfterScaled: toSafeInt(data.balanceAfterScaled, 0),
    unitCostCents: toSafeInt(data.unitCostCents, 0),
    wacBeforeCents: toSafeInt(data.wacBeforeCents, 0),
    wacAfterCents: toSafeInt(data.wacAfterCents, 0),
    totalValueDeltaCents: toSafeInt(data.totalValueDeltaCents, 0),
    currencyCode: data.currencyCode || "USD",
    referenceId: data.referenceId || "",
    reason: data.reason || "",
    note: data.note || "",
    actorUid: data.actorUid || "",
    actorEmail: data.actorEmail || "",
    idempotencyKey: data.idempotencyKey || "",
    memberUids: Array.isArray(data.memberUids) ? data.memberUids : [],
    createdAtEpochMs: serializeTimestampMs(data.createdAt),
  };
}

function serializeStockCount(id, data) {
  return {
    id,
    storeId: data.storeId || "",
    branchId: data.branchId || "",
    branchName: data.branchName || "",
    productId: data.productId || "",
    sku: data.sku || "",
    productName: data.productName || "",
    unitOfMeasure: normalizeUom(data.unitOfMeasure),
    expectedScaled: toSafeInt(data.expectedScaled, 0),
    countedScaled: toSafeInt(data.countedScaled, 0),
    varianceScaled: toSafeInt(data.varianceScaled, 0),
    unitCostCents: toSafeInt(data.unitCostCents, 0),
    varianceValueCents: toSafeInt(data.varianceValueCents, 0),
    currencyCode: data.currencyCode || "USD",
    note: data.note || "",
    movementId: data.movementId || "",
    actorUid: data.actorUid || "",
    actorEmail: data.actorEmail || "",
    memberUids: Array.isArray(data.memberUids) ? data.memberUids : [],
    createdAtEpochMs: serializeTimestampMs(data.createdAt),
  };
}

function serializeTransfer(id, data) {
  return {
    id,
    storeId: data.storeId || "",
    fromBranchId: data.fromBranchId || "",
    fromBranchName: data.fromBranchName || "",
    toBranchId: data.toBranchId || "",
    toBranchName: data.toBranchName || "",
    productId: data.productId || "",
    sku: data.sku || "",
    productName: data.productName || "",
    unitOfMeasure: normalizeUom(data.unitOfMeasure),
    qtyScaled: toSafeInt(data.qtyScaled, 0),
    unitCostCents: toSafeInt(data.unitCostCents, 0),
    totalValueCents: toSafeInt(data.totalValueCents, 0),
    currencyCode: data.currencyCode || "USD",
    note: data.note || "",
    outMovementId: data.outMovementId || "",
    inMovementId: data.inMovementId || "",
    actorUid: data.actorUid || "",
    actorEmail: data.actorEmail || "",
    memberUids: Array.isArray(data.memberUids) ? data.memberUids : [],
    createdAtEpochMs: serializeTimestampMs(data.createdAt),
  };
}

function verifyBranchLedgerReconciliation(balances, movements) {
  const movementSumByProduct = new Map();
  for (const m of movements) {
    const prodId = m.productId;
    const prev = movementSumByProduct.get(prodId) || 0n;
    movementSumByProduct.set(prodId, prev + BigInt(toSafeInt(m.deltaScaled, 0)));
  }

  const discrepancies = [];
  const seenProducts = new Set();

  for (const bal of balances) {
    seenProducts.add(bal.productId);
    const onHand = BigInt(toSafeInt(bal.onHandScaled, 0));
    const ledgerSum = movementSumByProduct.get(bal.productId) || 0n;
    const expectedValuation = computeValuationCents(onHand, bal.weightedAvgCostCents);
    const recordedValuation = toSafeInt(bal.valuationCents, 0);

    if (onHand !== ledgerSum || expectedValuation !== recordedValuation || onHand < 0n) {
      discrepancies.push({
        productId: bal.productId,
        sku: bal.sku || "",
        productName: bal.productName || "",
        balanceOnHandScaled: Number(onHand),
        ledgerSumScaled: Number(ledgerSum),
        deltaScaled: Number(onHand - ledgerSum),
        expectedValuationCents: expectedValuation,
        recordedValuationCents: recordedValuation,
      });
    }
  }

  for (const [productId, ledgerSum] of movementSumByProduct.entries()) {
    if (!seenProducts.has(productId) && ledgerSum !== 0n) {
      const sample = movements.find((m) => m.productId === productId);
      discrepancies.push({
        productId,
        sku: sample?.sku || "",
        productName: sample?.productName || "",
        balanceOnHandScaled: 0,
        ledgerSumScaled: Number(ledgerSum),
        deltaScaled: Number(-ledgerSum),
        expectedValuationCents: 0,
        recordedValuationCents: 0,
      });
    }
  }

  return {
    isClean: discrepancies.length === 0,
    checkedBalanceCount: balances.length,
    checkedMovementCount: movements.length,
    discrepancies,
  };
}

function createInventoryService(db, FieldValue, requireStoreMembership) {
  function writeAuditLog(tx, storeRef, storeData, actorUid, actorEmail, action, details) {
    const auditRef = storeRef.collection("audit_logs").doc();
    tx.set(auditRef, {
      storeId: storeRef.id,
      storeOwnerUid: storeData.ownerUid || actorUid,
      actorUid,
      actorEmail: actorEmail || "",
      action,
      details: String(details || "").slice(0, 300),
      createdAt: FieldValue.serverTimestamp(),
    });
  }

  function newMovementPayload({
    storeId,
    branch,
    productId,
    product,
    uom,
    type,
    deltaScaled,
    balanceBeforeScaled,
    balanceAfterScaled,
    unitCostCents,
    wacBeforeCents,
    wacAfterCents,
    totalValueDeltaCents,
    referenceId,
    reason,
    note,
    actorUid,
    actorEmail,
    idempotencyKey,
    memberUids,
  }) {
    return {
      storeId,
      branchId: branch.id,
      branchName: branch.name,
      productId,
      sku: product.sku,
      productName: product.name,
      unitOfMeasure: uom,
      type,
      deltaScaled,
      balanceBeforeScaled,
      balanceAfterScaled,
      unitCostCents,
      wacBeforeCents,
      wacAfterCents,
      totalValueDeltaCents,
      currencyCode: product.currencyCode || "USD",
      referenceId: referenceId || "",
      reason: String(reason || "").slice(0, 160),
      note: String(note || "").slice(0, 240),
      actorUid,
      actorEmail: actorEmail || "",
      idempotencyKey: idempotencyKey || "",
      memberUids,
      createdAt: FieldValue.serverTimestamp(),
    };
  }

  async function upsertBranch(uid, email, params) {
    const { storeId, branchId, code, name, address, isDefault, isActive } = params || {};
    const { storeRef, storeData, memberUids } = await requireStoreMembership(storeId, uid, true);
    const cleanCode = String(code || "").trim().toUpperCase();
    const cleanName = String(name || "").trim();
    const cleanAddress = String(address || "").trim();

    if (cleanName.length < 2 || cleanName.length > 80) {
      throw new HttpsError("invalid-argument", "Branch name must be 2–80 characters.");
    }
    if (!/^[A-Z0-9_\-]{2,16}$/.test(cleanCode)) {
      throw new HttpsError("invalid-argument", "Branch code must be 2–16 uppercase letters, digits, '_' or '-'.");
    }

    const targetBranchId = branchId ? String(branchId) : toFirestoreSafeId(`br_${cleanCode}`);
    const branchRef = storeRef.collection("branches").doc(targetBranchId);

    const saved = await db.runTransaction(async (tx) => {
      const existingSnap = await tx.get(branchRef);
      const sameCodeQuery = await tx.get(
        storeRef.collection("branches").where("code", "==", cleanCode)
      );
      for (const doc of sameCodeQuery.docs) {
        if (doc.id !== targetBranchId) {
          throw new HttpsError("already-exists", `Branch code '${cleanCode}' already exists in this store.`);
        }
      }

      if (Boolean(isDefault)) {
        const defaultQuery = await tx.get(
          storeRef.collection("branches").where("isDefault", "==", true)
        );
        for (const doc of defaultQuery.docs) {
          if (doc.id !== targetBranchId) {
            tx.update(doc.ref, { isDefault: false, updatedAt: FieldValue.serverTimestamp() });
          }
        }
      }

      const existing = existingSnap.exists ? existingSnap.data() : null;
      const payload = {
        storeId,
        code: cleanCode,
        name: cleanName,
        address: cleanAddress,
        isDefault: Boolean(isDefault),
        isActive: isActive !== false,
        memberUids,
        createdAt: existing?.createdAt || FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      };
      tx.set(branchRef, payload);
      writeAuditLog(
        tx,
        storeRef,
        storeData,
        uid,
        email,
        existing ? "BRANCH_UPDATED" : "BRANCH_CREATED",
        `${cleanName} (${cleanCode})${isDefault ? " [Default]" : ""}`
      );
      return payload;
    });

    return { branch: serializeBranch(targetBranchId, saved) };
  }

  async function receiveInventoryStock(uid, email, params) {
    const {
      storeId,
      branchId,
      productId,
      qtyScaled,
      unitCostCents,
      reorderPointScaled,
      unitOfMeasure,
      note,
      idempotencyKey,
    } = params || {};
    const { storeRef, storeData, memberUids } = await requireStoreMembership(storeId, uid, true);
    const cleanQty = toSafeInt(qtyScaled, 0);
    const cleanCost = toSafeInt(unitCostCents, -1);
    if (cleanQty <= 0) {
      throw new HttpsError("invalid-argument", "Received quantity must be greater than zero.");
    }
    if (cleanCost < 0) {
      throw new HttpsError("invalid-argument", "Unit cost cannot be negative.");
    }
    if (!branchId || !productId) {
      throw new HttpsError("invalid-argument", "branchId and productId are required.");
    }

    const balId = balanceDocId(branchId, productId);
    const branchRef = storeRef.collection("branches").doc(branchId);
    const prodRef = storeRef.collection("products").doc(productId);
    const balRef = storeRef.collection("inventory_balances").doc(balId);
    const idemId = idempotencyKey ? toFirestoreSafeId(idempotencyKey) : "";
    const idemRef = idemId ? storeRef.collection("inventory_idempotency").doc(idemId) : null;

    const result = await db.runTransaction(async (tx) => {
      const reads = [tx.get(branchRef), tx.get(prodRef), tx.get(balRef)];
      if (idemRef) reads.push(tx.get(idemRef));
      const [branchSnap, prodSnap, balSnap, idemSnap] = await Promise.all(reads);

      if (idemSnap && idemSnap.exists) {
        return idemSnap.data().cachedResult;
      }
      if (!branchSnap.exists) throw new HttpsError("not-found", "Target branch does not exist.");
      if (!prodSnap.exists) throw new HttpsError("not-found", "Product does not exist.");

      const branchData = { id: branchSnap.id, ...branchSnap.data() };
      const prodData = prodSnap.data();
      const existing = balSnap.exists ? balSnap.data() : null;

      const uom = normalizeUom(unitOfMeasure || existing?.unitOfMeasure || "UNIT");
      const oldOnHand = toSafeInt(existing?.onHandScaled, 0);
      const oldWac = toSafeInt(existing?.weightedAvgCostCents, prodData.costPriceCents || 0);
      const oldValuation = computeValuationCents(oldOnHand, oldWac);
      const oldVersion = toSafeInt(existing?.version, 0);
      const oldReorder = existing
        ? toSafeInt(existing.reorderPointScaled, 0)
        : toSafeInt(prodData.reorderPoint, 0) * Number(QTY_SCALE);
      const nextReorder =
        reorderPointScaled !== undefined && reorderPointScaled !== null
          ? Math.max(0, toSafeInt(reorderPointScaled, 0))
          : oldReorder;

      const newOnHand = oldOnHand + cleanQty;
      const newWac = computeWeightedAverageCostCents(oldOnHand, oldWac, cleanQty, cleanCost);
      const newValuation = computeValuationCents(newOnHand, newWac);
      const valueDelta = newValuation - oldValuation;

      const movRef = storeRef.collection("inventory_movements").doc();
      const movPayload = newMovementPayload({
        storeId,
        branch: branchData,
        productId,
        product: prodData,
        uom,
        type: "RECEIVING",
        deltaScaled: cleanQty,
        balanceBeforeScaled: oldOnHand,
        balanceAfterScaled: newOnHand,
        unitCostCents: cleanCost,
        wacBeforeCents: oldWac,
        wacAfterCents: newWac,
        totalValueDeltaCents: valueDelta,
        referenceId: movRef.id,
        reason: "Stock received",
        note,
        actorUid: uid,
        actorEmail: email,
        idempotencyKey: idemId,
        memberUids,
      });

      const balPayload = {
        storeId,
        branchId: branchData.id,
        branchName: branchData.name,
        productId,
        sku: prodData.sku,
        productName: prodData.name,
        unitOfMeasure: uom,
        onHandScaled: newOnHand,
        reservedScaled: toSafeInt(existing?.reservedScaled, 0),
        damagedScaled: toSafeInt(existing?.damagedScaled, 0),
        reorderPointScaled: nextReorder,
        weightedAvgCostCents: newWac,
        valuationCents: newValuation,
        currencyCode: prodData.currencyCode || "USD",
        isLowStock: isLowStockBalance(newOnHand, nextReorder),
        version: oldVersion + 1,
        lastMovementId: movRef.id,
        memberUids,
        createdAt: existing?.createdAt || FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      };

      tx.set(balRef, balPayload);
      tx.set(movRef, movPayload);
      writeAuditLog(
        tx,
        storeRef,
        storeData,
        uid,
        email,
        "STOCK_RECEIVED",
        `${prodData.sku} @ ${branchData.code}: +${(cleanQty / 10000).toFixed(4)} @ ${cleanCost}c -> WAC ${newWac}c`
      );

      const responseObj = {
        balance: serializeBalance(balRef.id, balPayload),
        movement: serializeMovement(movRef.id, movPayload),
      };
      if (idemRef) {
        tx.set(idemRef, {
          cachedResult: responseObj,
          createdAt: FieldValue.serverTimestamp(),
        });
      }
      return responseObj;
    });

    return result;
  }

  async function adjustInventoryStock(uid, email, params) {
    const {
      storeId,
      branchId,
      productId,
      deltaScaled,
      unitOfMeasure,
      reason,
      note,
      idempotencyKey,
    } = params || {};
    const { storeRef, storeData, memberUids } = await requireStoreMembership(storeId, uid, true);
    const cleanDelta = toSafeInt(deltaScaled, 0);
    if (cleanDelta === 0) {
      throw new HttpsError("invalid-argument", "Adjustment delta cannot be zero.");
    }
    if (!branchId || !productId) {
      throw new HttpsError("invalid-argument", "branchId and productId are required.");
    }

    const balId = balanceDocId(branchId, productId);
    const branchRef = storeRef.collection("branches").doc(branchId);
    const prodRef = storeRef.collection("products").doc(productId);
    const balRef = storeRef.collection("inventory_balances").doc(balId);
    const idemId = idempotencyKey ? toFirestoreSafeId(idempotencyKey) : "";
    const idemRef = idemId ? storeRef.collection("inventory_idempotency").doc(idemId) : null;

    return db.runTransaction(async (tx) => {
      const reads = [tx.get(branchRef), tx.get(prodRef), tx.get(balRef)];
      if (idemRef) reads.push(tx.get(idemRef));
      const [branchSnap, prodSnap, balSnap, idemSnap] = await Promise.all(reads);

      if (idemSnap && idemSnap.exists) return idemSnap.data().cachedResult;
      if (!branchSnap.exists) throw new HttpsError("not-found", "Branch does not exist.");
      if (!prodSnap.exists) throw new HttpsError("not-found", "Product does not exist.");

      const branchData = { id: branchSnap.id, ...branchSnap.data() };
      const prodData = prodSnap.data();
      const existing = balSnap.exists ? balSnap.data() : null;
      const oldOnHand = toSafeInt(existing?.onHandScaled, 0);
      const newOnHand = oldOnHand + cleanDelta;

      if (newOnHand < 0) {
        throw new HttpsError(
          "failed-precondition",
          `Insufficient stock for ${prodData.sku} in ${branchData.name}. On hand: ${(oldOnHand / 10000).toFixed(4)}.`
        );
      }

      const uom = normalizeUom(unitOfMeasure || existing?.unitOfMeasure || "UNIT");
      const wac = toSafeInt(existing?.weightedAvgCostCents, prodData.costPriceCents || 0);
      const oldValuation = computeValuationCents(oldOnHand, wac);
      const newValuation = computeValuationCents(newOnHand, wac);
      const reorder = existing
        ? toSafeInt(existing.reorderPointScaled, 0)
        : toSafeInt(prodData.reorderPoint, 0) * Number(QTY_SCALE);

      const movRef = storeRef.collection("inventory_movements").doc();
      const movPayload = newMovementPayload({
        storeId,
        branch: branchData,
        productId,
        product: prodData,
        uom,
        type: cleanDelta > 0 ? "ADJUSTMENT_IN" : "ADJUSTMENT_OUT",
        deltaScaled: cleanDelta,
        balanceBeforeScaled: oldOnHand,
        balanceAfterScaled: newOnHand,
        unitCostCents: wac,
        wacBeforeCents: wac,
        wacAfterCents: wac,
        totalValueDeltaCents: newValuation - oldValuation,
        referenceId: movRef.id,
        reason: reason || "Manual stock adjustment",
        note,
        actorUid: uid,
        actorEmail: email,
        idempotencyKey: idemId,
        memberUids,
      });

      const balPayload = {
        storeId,
        branchId: branchData.id,
        branchName: branchData.name,
        productId,
        sku: prodData.sku,
        productName: prodData.name,
        unitOfMeasure: uom,
        onHandScaled: newOnHand,
        reservedScaled: toSafeInt(existing?.reservedScaled, 0),
        damagedScaled: toSafeInt(existing?.damagedScaled, 0),
        reorderPointScaled: reorder,
        weightedAvgCostCents: wac,
        valuationCents: newValuation,
        currencyCode: prodData.currencyCode || "USD",
        isLowStock: isLowStockBalance(newOnHand, reorder),
        version: toSafeInt(existing?.version, 0) + 1,
        lastMovementId: movRef.id,
        memberUids,
        createdAt: existing?.createdAt || FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      };

      tx.set(balRef, balPayload);
      tx.set(movRef, movPayload);
      writeAuditLog(
        tx,
        storeRef,
        storeData,
        uid,
        email,
        "STOCK_ADJUSTED",
        `${prodData.sku} @ ${branchData.code}: ${cleanDelta > 0 ? "+" : ""}${(cleanDelta / 10000).toFixed(4)} (${reason || "Adjustment"})`
      );

      const responseObj = {
        balance: serializeBalance(balRef.id, balPayload),
        movement: serializeMovement(movRef.id, movPayload),
      };
      if (idemRef) {
        tx.set(idemRef, { cachedResult: responseObj, createdAt: FieldValue.serverTimestamp() });
      }
      return responseObj;
    });
  }

  async function recordDamagedStock(uid, email, params) {
    const {
      storeId,
      branchId,
      productId,
      qtyScaled,
      deductFromOnHand,
      unitOfMeasure,
      reason,
      note,
      idempotencyKey,
    } = params || {};
    const { storeRef, storeData, memberUids } = await requireStoreMembership(storeId, uid, true);
    const cleanQty = toSafeInt(qtyScaled, 0);
    if (cleanQty <= 0) {
      throw new HttpsError("invalid-argument", "Damaged quantity must be greater than zero.");
    }
    const shouldDeduct = deductFromOnHand !== false;

    const balId = balanceDocId(branchId, productId);
    const branchRef = storeRef.collection("branches").doc(branchId);
    const prodRef = storeRef.collection("products").doc(productId);
    const balRef = storeRef.collection("inventory_balances").doc(balId);
    const idemId = idempotencyKey ? toFirestoreSafeId(idempotencyKey) : "";
    const idemRef = idemId ? storeRef.collection("inventory_idempotency").doc(idemId) : null;

    return db.runTransaction(async (tx) => {
      const reads = [tx.get(branchRef), tx.get(prodRef), tx.get(balRef)];
      if (idemRef) reads.push(tx.get(idemRef));
      const [branchSnap, prodSnap, balSnap, idemSnap] = await Promise.all(reads);

      if (idemSnap && idemSnap.exists) return idemSnap.data().cachedResult;
      if (!branchSnap.exists) throw new HttpsError("not-found", "Branch does not exist.");
      if (!prodSnap.exists) throw new HttpsError("not-found", "Product does not exist.");

      const branchData = { id: branchSnap.id, ...branchSnap.data() };
      const prodData = prodSnap.data();
      const existing = balSnap.exists ? balSnap.data() : null;
      const oldOnHand = toSafeInt(existing?.onHandScaled, 0);
      const oldDamaged = toSafeInt(existing?.damagedScaled, 0);

      if (shouldDeduct && oldOnHand < cleanQty) {
        throw new HttpsError(
          "failed-precondition",
          `Cannot write off ${(cleanQty / 10000).toFixed(4)} damaged units; only ${(oldOnHand / 10000).toFixed(4)} on hand.`
        );
      }

      const delta = shouldDeduct ? -cleanQty : 0;
      const newOnHand = oldOnHand + delta;
      const newDamaged = oldDamaged + cleanQty;
      const uom = normalizeUom(unitOfMeasure || existing?.unitOfMeasure || "UNIT");
      const wac = toSafeInt(existing?.weightedAvgCostCents, prodData.costPriceCents || 0);
      const oldValuation = computeValuationCents(oldOnHand, wac);
      const newValuation = computeValuationCents(newOnHand, wac);
      const reorder = existing
        ? toSafeInt(existing.reorderPointScaled, 0)
        : toSafeInt(prodData.reorderPoint, 0) * Number(QTY_SCALE);

      const movRef = storeRef.collection("inventory_movements").doc();
      const movPayload = newMovementPayload({
        storeId,
        branch: branchData,
        productId,
        product: prodData,
        uom,
        type: "DAMAGED",
        deltaScaled: delta,
        balanceBeforeScaled: oldOnHand,
        balanceAfterScaled: newOnHand,
        unitCostCents: wac,
        wacBeforeCents: wac,
        wacAfterCents: wac,
        totalValueDeltaCents: newValuation - oldValuation,
        referenceId: movRef.id,
        reason: reason || "Damaged stock write-off",
        note,
        actorUid: uid,
        actorEmail: email,
        idempotencyKey: idemId,
        memberUids,
      });

      const balPayload = {
        storeId,
        branchId: branchData.id,
        branchName: branchData.name,
        productId,
        sku: prodData.sku,
        productName: prodData.name,
        unitOfMeasure: uom,
        onHandScaled: newOnHand,
        reservedScaled: toSafeInt(existing?.reservedScaled, 0),
        damagedScaled: newDamaged,
        reorderPointScaled: reorder,
        weightedAvgCostCents: wac,
        valuationCents: newValuation,
        currencyCode: prodData.currencyCode || "USD",
        isLowStock: isLowStockBalance(newOnHand, reorder),
        version: toSafeInt(existing?.version, 0) + 1,
        lastMovementId: movRef.id,
        memberUids,
        createdAt: existing?.createdAt || FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      };

      tx.set(balRef, balPayload);
      tx.set(movRef, movPayload);
      writeAuditLog(
        tx,
        storeRef,
        storeData,
        uid,
        email,
        "STOCK_DAMAGED",
        `${prodData.sku} @ ${branchData.code}: ${(cleanQty / 10000).toFixed(4)} damaged (${reason || "Damaged"})`
      );

      const responseObj = {
        balance: serializeBalance(balRef.id, balPayload),
        movement: serializeMovement(movRef.id, movPayload),
      };
      if (idemRef) {
        tx.set(idemRef, { cachedResult: responseObj, createdAt: FieldValue.serverTimestamp() });
      }
      return responseObj;
    });
  }

  async function submitStockCount(uid, email, params) {
    const {
      storeId,
      branchId,
      productId,
      countedScaled,
      unitOfMeasure,
      note,
      idempotencyKey,
    } = params || {};
    const { storeRef, storeData, memberUids } = await requireStoreMembership(storeId, uid, true);
    const cleanCounted = toSafeInt(countedScaled, -1);
    if (cleanCounted < 0) {
      throw new HttpsError("invalid-argument", "Counted quantity cannot be negative.");
    }

    const balId = balanceDocId(branchId, productId);
    const branchRef = storeRef.collection("branches").doc(branchId);
    const prodRef = storeRef.collection("products").doc(productId);
    const balRef = storeRef.collection("inventory_balances").doc(balId);
    const idemId = idempotencyKey ? toFirestoreSafeId(idempotencyKey) : "";
    const idemRef = idemId ? storeRef.collection("inventory_idempotency").doc(idemId) : null;

    return db.runTransaction(async (tx) => {
      const reads = [tx.get(branchRef), tx.get(prodRef), tx.get(balRef)];
      if (idemRef) reads.push(tx.get(idemRef));
      const [branchSnap, prodSnap, balSnap, idemSnap] = await Promise.all(reads);

      if (idemSnap && idemSnap.exists) return idemSnap.data().cachedResult;
      if (!branchSnap.exists) throw new HttpsError("not-found", "Branch does not exist.");
      if (!prodSnap.exists) throw new HttpsError("not-found", "Product does not exist.");

      const branchData = { id: branchSnap.id, ...branchSnap.data() };
      const prodData = prodSnap.data();
      const existing = balSnap.exists ? balSnap.data() : null;
      const expectedScaled = toSafeInt(existing?.onHandScaled, 0);
      const varianceScaled = cleanCounted - expectedScaled;
      const uom = normalizeUom(unitOfMeasure || existing?.unitOfMeasure || "UNIT");
      const wac = toSafeInt(existing?.weightedAvgCostCents, prodData.costPriceCents || 0);
      const oldValuation = computeValuationCents(expectedScaled, wac);
      const newValuation = computeValuationCents(cleanCounted, wac);
      const varianceValueCents = newValuation - oldValuation;
      const reorder = existing
        ? toSafeInt(existing.reorderPointScaled, 0)
        : toSafeInt(prodData.reorderPoint, 0) * Number(QTY_SCALE);

      const countRef = storeRef.collection("stock_counts").doc();
      let movRef = null;
      let movPayload = null;

      if (varianceScaled !== 0) {
        movRef = storeRef.collection("inventory_movements").doc();
        movPayload = newMovementPayload({
          storeId,
          branch: branchData,
          productId,
          product: prodData,
          uom,
          type: "COUNT_VARIANCE",
          deltaScaled: varianceScaled,
          balanceBeforeScaled: expectedScaled,
          balanceAfterScaled: cleanCounted,
          unitCostCents: wac,
          wacBeforeCents: wac,
          wacAfterCents: wac,
          totalValueDeltaCents: varianceValueCents,
          referenceId: countRef.id,
          reason: "Physical stock count reconciliation",
          note,
          actorUid: uid,
          actorEmail: email,
          idempotencyKey: idemId,
          memberUids,
        });
        tx.set(movRef, movPayload);
      }

      const balPayload = {
        storeId,
        branchId: branchData.id,
        branchName: branchData.name,
        productId,
        sku: prodData.sku,
        productName: prodData.name,
        unitOfMeasure: uom,
        onHandScaled: cleanCounted,
        reservedScaled: toSafeInt(existing?.reservedScaled, 0),
        damagedScaled: toSafeInt(existing?.damagedScaled, 0),
        reorderPointScaled: reorder,
        weightedAvgCostCents: wac,
        valuationCents: newValuation,
        currencyCode: prodData.currencyCode || "USD",
        isLowStock: isLowStockBalance(cleanCounted, reorder),
        version: toSafeInt(existing?.version, 0) + 1,
        lastMovementId: movRef ? movRef.id : existing?.lastMovementId || "",
        memberUids,
        createdAt: existing?.createdAt || FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      };
      tx.set(balRef, balPayload);

      const countPayload = {
        storeId,
        branchId: branchData.id,
        branchName: branchData.name,
        productId,
        sku: prodData.sku,
        productName: prodData.name,
        unitOfMeasure: uom,
        expectedScaled,
        countedScaled: cleanCounted,
        varianceScaled,
        unitCostCents: wac,
        varianceValueCents,
        currencyCode: prodData.currencyCode || "USD",
        note: String(note || "").slice(0, 240),
        movementId: movRef ? movRef.id : "",
        actorUid: uid,
        actorEmail: email || "",
        memberUids,
        createdAt: FieldValue.serverTimestamp(),
      };
      tx.set(countRef, countPayload);
      writeAuditLog(
        tx,
        storeRef,
        storeData,
        uid,
        email,
        "STOCK_COUNT_POSTED",
        `${prodData.sku} @ ${branchData.code}: counted ${(cleanCounted / 10000).toFixed(4)} (variance ${(varianceScaled / 10000).toFixed(4)})`
      );

      const responseObj = {
        balance: serializeBalance(balRef.id, balPayload),
        stockCount: serializeStockCount(countRef.id, countPayload),
        movement: movPayload ? serializeMovement(movRef.id, movPayload) : null,
      };
      if (idemRef) {
        tx.set(idemRef, { cachedResult: responseObj, createdAt: FieldValue.serverTimestamp() });
      }
      return responseObj;
    });
  }

  async function transferInventoryStock(uid, email, params) {
    const {
      storeId,
      fromBranchId,
      toBranchId,
      productId,
      qtyScaled,
      note,
      idempotencyKey,
    } = params || {};
    const { storeRef, storeData, memberUids } = await requireStoreMembership(storeId, uid, true);
    const cleanQty = toSafeInt(qtyScaled, 0);
    if (!fromBranchId || !toBranchId || fromBranchId === toBranchId) {
      throw new HttpsError("invalid-argument", "Source and destination branches must be distinct.");
    }
    if (cleanQty <= 0) {
      throw new HttpsError("invalid-argument", "Transfer quantity must be greater than zero.");
    }

    const fromBalId = balanceDocId(fromBranchId, productId);
    const toBalId = balanceDocId(toBranchId, productId);
    const fromBranchRef = storeRef.collection("branches").doc(fromBranchId);
    const toBranchRef = storeRef.collection("branches").doc(toBranchId);
    const prodRef = storeRef.collection("products").doc(productId);
    const fromBalRef = storeRef.collection("inventory_balances").doc(fromBalId);
    const toBalRef = storeRef.collection("inventory_balances").doc(toBalId);
    const idemId = idempotencyKey ? toFirestoreSafeId(idempotencyKey) : "";
    const idemRef = idemId ? storeRef.collection("inventory_idempotency").doc(idemId) : null;

    return db.runTransaction(async (tx) => {
      // Canonical lock/read ordering prevents deadlocks during concurrent bidirectional transfers
      const firstIsFrom = fromBalId < toBalId;
      const firstBalRef = firstIsFrom ? fromBalRef : toBalRef;
      const secondBalRef = firstIsFrom ? toBalRef : fromBalRef;
      const firstBranchRef = fromBranchId < toBranchId ? fromBranchRef : toBranchRef;
      const secondBranchRef = fromBranchId < toBranchId ? toBranchRef : fromBranchRef;

      const reads = [
        tx.get(prodRef),
        tx.get(firstBranchRef),
        tx.get(secondBranchRef),
        tx.get(firstBalRef),
        tx.get(secondBalRef),
      ];
      if (idemRef) reads.push(tx.get(idemRef));

      const [prodSnap, b1Snap, b2Snap, bal1Snap, bal2Snap, idemSnap] = await Promise.all(reads);
      if (idemSnap && idemSnap.exists) return idemSnap.data().cachedResult;
      if (!prodSnap.exists) throw new HttpsError("not-found", "Product does not exist.");

      const fromBranchSnap = fromBranchId < toBranchId ? b1Snap : b2Snap;
      const toBranchSnap = fromBranchId < toBranchId ? b2Snap : b1Snap;
      if (!fromBranchSnap.exists || !toBranchSnap.exists) {
        throw new HttpsError("not-found", "Source or destination branch does not exist.");
      }

      const fromBalSnap = firstIsFrom ? bal1Snap : bal2Snap;
      const toBalSnap = firstIsFrom ? bal2Snap : bal1Snap;
      const prodData = prodSnap.data();
      const fromBranch = { id: fromBranchSnap.id, ...fromBranchSnap.data() };
      const toBranch = { id: toBranchSnap.id, ...toBranchSnap.data() };

      const fromExisting = fromBalSnap.exists ? fromBalSnap.data() : null;
      const toExisting = toBalSnap.exists ? toBalSnap.data() : null;
      const fromOldOnHand = toSafeInt(fromExisting?.onHandScaled, 0);

      if (fromOldOnHand < cleanQty) {
        throw new HttpsError(
          "failed-precondition",
          `Insufficient stock in ${fromBranch.name}. Available: ${(fromOldOnHand / 10000).toFixed(4)}.`
        );
      }

      const uom = normalizeUom(fromExisting?.unitOfMeasure || toExisting?.unitOfMeasure || "UNIT");
      const sourceWac = toSafeInt(fromExisting?.weightedAvgCostCents, prodData.costPriceCents || 0);
      const fromNewOnHand = fromOldOnHand - cleanQty;
      const fromOldVal = computeValuationCents(fromOldOnHand, sourceWac);
      const fromNewVal = computeValuationCents(fromNewOnHand, sourceWac);

      const toOldOnHand = toSafeInt(toExisting?.onHandScaled, 0);
      const toOldWac = toSafeInt(toExisting?.weightedAvgCostCents, sourceWac);
      const toOldVal = computeValuationCents(toOldOnHand, toOldWac);
      const toNewOnHand = toOldOnHand + cleanQty;
      const toNewWac = computeWeightedAverageCostCents(toOldOnHand, toOldWac, cleanQty, sourceWac);
      const toNewVal = computeValuationCents(toNewOnHand, toNewWac);

      const trfRef = storeRef.collection("stock_transfers").doc();
      const outMovRef = storeRef.collection("inventory_movements").doc();
      const inMovRef = storeRef.collection("inventory_movements").doc();
      const transferVal = computeValuationCents(cleanQty, sourceWac);

      const outMovPayload = newMovementPayload({
        storeId,
        branch: fromBranch,
        productId,
        product: prodData,
        uom,
        type: "TRANSFER_OUT",
        deltaScaled: -cleanQty,
        balanceBeforeScaled: fromOldOnHand,
        balanceAfterScaled: fromNewOnHand,
        unitCostCents: sourceWac,
        wacBeforeCents: sourceWac,
        wacAfterCents: sourceWac,
        totalValueDeltaCents: fromNewVal - fromOldVal,
        referenceId: trfRef.id,
        reason: `Transfer out to ${toBranch.name}`,
        note,
        actorUid: uid,
        actorEmail: email,
        idempotencyKey: idemId,
        memberUids,
      });

      const inMovPayload = newMovementPayload({
        storeId,
        branch: toBranch,
        productId,
        product: prodData,
        uom,
        type: "TRANSFER_IN",
        deltaScaled: cleanQty,
        balanceBeforeScaled: toOldOnHand,
        balanceAfterScaled: toNewOnHand,
        unitCostCents: sourceWac,
        wacBeforeCents: toOldWac,
        wacAfterCents: toNewWac,
        totalValueDeltaCents: toNewVal - toOldVal,
        referenceId: trfRef.id,
        reason: `Transfer in from ${fromBranch.name}`,
        note,
        actorUid: uid,
        actorEmail: email,
        idempotencyKey: idemId,
        memberUids,
      });

      const fromReorder = fromExisting
        ? toSafeInt(fromExisting.reorderPointScaled, 0)
        : toSafeInt(prodData.reorderPoint, 0) * Number(QTY_SCALE);
      const toReorder = toExisting
        ? toSafeInt(toExisting.reorderPointScaled, 0)
        : toSafeInt(prodData.reorderPoint, 0) * Number(QTY_SCALE);

      const fromBalPayload = {
        storeId,
        branchId: fromBranch.id,
        branchName: fromBranch.name,
        productId,
        sku: prodData.sku,
        productName: prodData.name,
        unitOfMeasure: uom,
        onHandScaled: fromNewOnHand,
        reservedScaled: toSafeInt(fromExisting?.reservedScaled, 0),
        damagedScaled: toSafeInt(fromExisting?.damagedScaled, 0),
        reorderPointScaled: fromReorder,
        weightedAvgCostCents: sourceWac,
        valuationCents: fromNewVal,
        currencyCode: prodData.currencyCode || "USD",
        isLowStock: isLowStockBalance(fromNewOnHand, fromReorder),
        version: toSafeInt(fromExisting?.version, 0) + 1,
        lastMovementId: outMovRef.id,
        memberUids,
        createdAt: fromExisting?.createdAt || FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      };

      const toBalPayload = {
        storeId,
        branchId: toBranch.id,
        branchName: toBranch.name,
        productId,
        sku: prodData.sku,
        productName: prodData.name,
        unitOfMeasure: uom,
        onHandScaled: toNewOnHand,
        reservedScaled: toSafeInt(toExisting?.reservedScaled, 0),
        damagedScaled: toSafeInt(toExisting?.damagedScaled, 0),
        reorderPointScaled: toReorder,
        weightedAvgCostCents: toNewWac,
        valuationCents: toNewVal,
        currencyCode: prodData.currencyCode || "USD",
        isLowStock: isLowStockBalance(toNewOnHand, toReorder),
        version: toSafeInt(toExisting?.version, 0) + 1,
        lastMovementId: inMovRef.id,
        memberUids,
        createdAt: toExisting?.createdAt || FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      };

      const trfPayload = {
        storeId,
        fromBranchId: fromBranch.id,
        fromBranchName: fromBranch.name,
        toBranchId: toBranch.id,
        toBranchName: toBranch.name,
        productId,
        sku: prodData.sku,
        productName: prodData.name,
        unitOfMeasure: uom,
        qtyScaled: cleanQty,
        unitCostCents: sourceWac,
        totalValueCents: transferVal,
        currencyCode: prodData.currencyCode || "USD",
        note: String(note || "").slice(0, 240),
        outMovementId: outMovRef.id,
        inMovementId: inMovRef.id,
        actorUid: uid,
        actorEmail: email || "",
        memberUids,
        createdAt: FieldValue.serverTimestamp(),
      };

      tx.set(fromBalRef, fromBalPayload);
      tx.set(toBalRef, toBalPayload);
      tx.set(outMovRef, outMovPayload);
      tx.set(inMovRef, inMovPayload);
      tx.set(trfRef, trfPayload);
      writeAuditLog(
        tx,
        storeRef,
        storeData,
        uid,
        email,
        "STOCK_TRANSFERRED",
        `${prodData.sku}: ${(cleanQty / 10000).toFixed(4)} ${fromBranch.code} -> ${toBranch.code}`
      );

      const responseObj = {
        transfer: serializeTransfer(trfRef.id, trfPayload),
        fromBalance: serializeBalance(fromBalRef.id, fromBalPayload),
        toBalance: serializeBalance(toBalRef.id, toBalPayload),
      };
      if (idemRef) {
        tx.set(idemRef, { cachedResult: responseObj, createdAt: FieldValue.serverTimestamp() });
      }
      return responseObj;
    });
  }

  async function reconcileBranchInventory(uid, email, params) {
    const { storeId, branchId } = params || {};
    const { storeRef, storeData, memberUids } = await requireStoreMembership(storeId, uid, false);
    if (!branchId) {
      throw new HttpsError("invalid-argument", "branchId is required.");
    }

    const branchRef = storeRef.collection("branches").doc(branchId);
    const reportRef = storeRef.collection("inventory_reconciliations").doc();

    const saved = await db.runTransaction(async (tx) => {
      const [branchSnap, balQuery, movQuery] = await Promise.all([
        tx.get(branchRef),
        tx.get(storeRef.collection("inventory_balances").where("branchId", "==", branchId)),
        tx.get(storeRef.collection("inventory_movements").where("branchId", "==", branchId)),
      ]);
      if (!branchSnap.exists) throw new HttpsError("not-found", "Branch does not exist.");

      const branchData = branchSnap.data();
      const balances = balQuery.docs.map((d) => ({ id: d.id, ...d.data() }));
      const movements = movQuery.docs.map((d) => ({ id: d.id, ...d.data() }));
      const check = verifyBranchLedgerReconciliation(balances, movements);

      const reportPayload = {
        storeId,
        branchId,
        branchName: branchData.name || "",
        checkedBalanceCount: check.checkedBalanceCount,
        checkedMovementCount: check.checkedMovementCount,
        isClean: check.isClean,
        discrepancies: check.discrepancies,
        actorUid: uid,
        actorEmail: email || "",
        memberUids,
        createdAt: FieldValue.serverTimestamp(),
      };
      tx.set(reportRef, reportPayload);
      writeAuditLog(
        tx,
        storeRef,
        storeData,
        uid,
        email,
        "INVENTORY_RECONCILED",
        `${branchData.code || branchId}: ${check.isClean ? "CLEAN" : check.discrepancies.length + " discrepancies"} (${check.checkedBalanceCount} balances, ${check.checkedMovementCount} movements)`
      );
      return reportPayload;
    });

    return {
      report: {
        id: reportRef.id,
        ...saved,
        createdAtEpochMs: Date.now(),
      },
    };
  }

  return {
    upsertBranch,
    receiveInventoryStock,
    adjustInventoryStock,
    recordDamagedStock,
    submitStockCount,
    transferInventoryStock,
    reconcileBranchInventory,
  };
}

module.exports = {
  QTY_SCALE,
  VALID_UOMS,
  normalizeUom,
  computeValuationCents,
  computeWeightedAverageCostCents,
  isLowStockBalance,
  balanceDocId,
  verifyBranchLedgerReconciliation,
  createInventoryService,
};
