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
const {
  QTY_SCALE,
  normalizeUom,
  computeValuationCents,
  computeWeightedAverageCostCents,
  isLowStockBalance,
  balanceDocId,
} = require("./inventory_helpers");
const { computeLineSubtotalCents } = require("./pos_helpers");

const PURCHASING_ROLES = new Set(["OWNER", "MANAGER", "INVENTORY_CLERK"]);
const FINANCE_ADMIN_ROLES = new Set(["OWNER", "MANAGER"]);
const FINANCE_OPS_ROLES = new Set(["OWNER", "MANAGER", "CASHIER"]);

const VALID_METHODS = new Set(["CASH", "DIGITAL"]);
const VALID_CONDITIONS = new Set(["RESELLABLE", "DAMAGED"]);
const VALID_SALES_REFUND_METHODS = new Set(["CASH", "DIGITAL", "CUSTOMER_CREDIT"]);
const VALID_PURCHASE_REFUND_METHODS = new Set(["SUPPLIER_CREDIT", "CASH", "DIGITAL"]);
const VALID_EXPENSE_CATEGORIES = new Set([
  "RENT",
  "UTILITIES",
  "PAYROLL",
  "SUPPLIES",
  "SHIPPING",
  "MARKETING",
  "MAINTENANCE",
  "OTHER",
]);
const VALID_ADJUSTMENT_TYPES = new Set(["OPENING_FLOAT", "CASH_IN", "CASH_OUT"]);

function toSafeInt(value, fallback = 0) {
  const num = Number(value);
  if (!Number.isFinite(num)) return fallback;
  return Math.trunc(num);
}

function serializeTimestampMs(ts) {
  if (!ts) return Date.now();
  if (typeof ts === "number") return ts;
  if (typeof ts.toMillis === "function") return ts.toMillis();
  return Date.now();
}

function toBusinessDate(tsOrDate) {
  if (typeof tsOrDate === "string" && /^\d{4}-\d{2}-\d{2}$/.test(tsOrDate.trim())) {
    return tsOrDate.trim();
  }
  const ms = tsOrDate ? serializeTimestampMs(tsOrDate) : Date.now();
  return new Date(ms).toISOString().slice(0, 10);
}

function normalizeMethod(raw) {
  const clean = String(raw || "CASH").trim().toUpperCase();
  if (clean === "DIGITAL" || clean === "CARD" || clean === "QR" || clean === "BANK_TRANSFER") {
    return "DIGITAL";
  }
  return VALID_METHODS.has(clean) ? clean : "CASH";
}

function formatPrefixedNumber(prefix, branchCode, seqNum) {
  const cleanBranch = String(branchCode || "MAIN")
    .trim()
    .toUpperCase()
    .replace(/[^A-Z0-9_\-]/g, "")
    .slice(0, 8) || "MAIN";
  const seq = Math.max(1, toSafeInt(seqNum, 1));
  return `${prefix}-${cleanBranch}-${String(seq).padStart(6, "0")}`;
}

function formatClosingNumber(branchCode, businessDate) {
  const cleanBranch = String(branchCode || "MAIN")
    .trim()
    .toUpperCase()
    .replace(/[^A-Z0-9_\-]/g, "")
    .slice(0, 8) || "MAIN";
  const compactDate = String(businessDate || toBusinessDate()).replace(/-/g, "");
  return `CLOSE-${cleanBranch}-${compactDate}`;
}

function serializeSupplier(id, data) {
  return {
    id,
    storeId: data.storeId || "",
    name: data.name || "",
    contactName: data.contactName || "",
    phone: data.phone || "",
    email: data.email || "",
    address: data.address || "",
    taxId: data.taxId || "",
    paymentTermsDays: toSafeInt(data.paymentTermsDays, 30),
    payableBalanceCents: toSafeInt(data.payableBalanceCents, 0),
    totalPurchasedCents: toSafeInt(data.totalPurchasedCents, 0),
    notes: data.notes || "",
    isActive: data.isActive !== false,
    memberUids: Array.isArray(data.memberUids) ? data.memberUids : [],
    createdAtEpochMs: serializeTimestampMs(data.createdAt),
    updatedAtEpochMs: serializeTimestampMs(data.updatedAt),
  };
}

function serializePurchaseOrder(id, data) {
  return {
    id,
    storeId: data.storeId || "",
    branchId: data.branchId || "",
    branchName: data.branchName || "",
    branchCode: data.branchCode || "",
    poNumber: data.poNumber || "",
    sequenceNumber: toSafeInt(data.sequenceNumber, 0),
    supplierId: data.supplierId || "",
    supplierName: data.supplierName || "",
    status: data.status || "ORDERED",
    lines: Array.isArray(data.lines) ? data.lines : [],
    subtotalCents: toSafeInt(data.subtotalCents, 0),
    taxCents: toSafeInt(data.taxCents, 0),
    totalCents: toSafeInt(data.totalCents, 0),
    receivedTotalCents: toSafeInt(data.receivedTotalCents, 0),
    note: data.note || "",
    actorUid: data.actorUid || "",
    actorEmail: data.actorEmail || "",
    idempotencyKey: data.idempotencyKey || "",
    memberUids: Array.isArray(data.memberUids) ? data.memberUids : [],
    createdAtEpochMs: serializeTimestampMs(data.createdAt),
    updatedAtEpochMs: serializeTimestampMs(data.updatedAt),
  };
}

function serializeSupplierInvoice(id, data) {
  return {
    id,
    storeId: data.storeId || "",
    branchId: data.branchId || "",
    branchName: data.branchName || "",
    supplierId: data.supplierId || "",
    supplierName: data.supplierName || "",
    purchaseOrderId: data.purchaseOrderId || null,
    poNumber: data.poNumber || "",
    invoiceNumber: data.invoiceNumber || "",
    vendorInvoiceNumber: data.vendorInvoiceNumber || "",
    subtotalCents: toSafeInt(data.subtotalCents, 0),
    taxCents: toSafeInt(data.taxCents, 0),
    totalCents: toSafeInt(data.totalCents, 0),
    paidCents: toSafeInt(data.paidCents, 0),
    dueCents: toSafeInt(data.dueCents, 0),
    currencyCode: data.currencyCode || "USD",
    status: data.status || "OPEN",
    note: data.note || "",
    actorUid: data.actorUid || "",
    actorEmail: data.actorEmail || "",
    idempotencyKey: data.idempotencyKey || "",
    memberUids: Array.isArray(data.memberUids) ? data.memberUids : [],
    createdAtEpochMs: serializeTimestampMs(data.createdAt),
    updatedAtEpochMs: serializeTimestampMs(data.updatedAt),
  };
}

function serializeSupplierPayment(id, data) {
  return {
    id,
    storeId: data.storeId || "",
    branchId: data.branchId || "",
    supplierId: data.supplierId || "",
    supplierName: data.supplierName || "",
    method: normalizeMethod(data.method),
    amountCents: toSafeInt(data.amountCents, 0),
    allocatedCents: toSafeInt(data.allocatedCents, 0),
    reference: data.reference || "",
    allocations: Array.isArray(data.allocations) ? data.allocations : [],
    note: data.note || "",
    actorUid: data.actorUid || "",
    actorEmail: data.actorEmail || "",
    idempotencyKey: data.idempotencyKey || "",
    memberUids: Array.isArray(data.memberUids) ? data.memberUids : [],
    createdAtEpochMs: serializeTimestampMs(data.createdAt),
  };
}

function serializeSupplierLedger(id, data) {
  return {
    id,
    storeId: data.storeId || "",
    supplierId: data.supplierId || "",
    supplierName: data.supplierName || "",
    referenceId: data.referenceId || "",
    referenceNumber: data.referenceNumber || "",
    entryType: data.entryType || "",
    deltaCents: toSafeInt(data.deltaCents, 0),
    balanceAfterCents: toSafeInt(data.balanceAfterCents, 0),
    paymentMethod: data.paymentMethod || "",
    reference: data.reference || "",
    note: data.note || "",
    actorUid: data.actorUid || "",
    actorEmail: data.actorEmail || "",
    memberUids: Array.isArray(data.memberUids) ? data.memberUids : [],
    createdAtEpochMs: serializeTimestampMs(data.createdAt),
  };
}

function serializeSalesReturn(id, data) {
  return {
    id,
    storeId: data.storeId || "",
    branchId: data.branchId || "",
    branchName: data.branchName || "",
    returnNumber: data.returnNumber || "",
    invoiceId: data.invoiceId || "",
    invoiceNumber: data.invoiceNumber || "",
    customerId: data.customerId || null,
    customerName: data.customerName || "Walk-in Customer",
    refundMethod: data.refundMethod || "CASH",
    reference: data.reference || "",
    lines: Array.isArray(data.lines) ? data.lines : [],
    totalRefundCents: toSafeInt(data.totalRefundCents, 0),
    currencyCode: data.currencyCode || "USD",
    reason: data.reason || "",
    note: data.note || "",
    actorUid: data.actorUid || "",
    actorEmail: data.actorEmail || "",
    idempotencyKey: data.idempotencyKey || "",
    memberUids: Array.isArray(data.memberUids) ? data.memberUids : [],
    createdAtEpochMs: serializeTimestampMs(data.createdAt),
  };
}

function serializePurchaseReturn(id, data) {
  return {
    id,
    storeId: data.storeId || "",
    branchId: data.branchId || "",
    branchName: data.branchName || "",
    returnNumber: data.returnNumber || "",
    supplierId: data.supplierId || "",
    supplierName: data.supplierName || "",
    purchaseOrderId: data.purchaseOrderId || "",
    poNumber: data.poNumber || "",
    supplierInvoiceId: data.supplierInvoiceId || null,
    refundMethod: data.refundMethod || "SUPPLIER_CREDIT",
    reference: data.reference || "",
    lines: Array.isArray(data.lines) ? data.lines : [],
    totalCreditCents: toSafeInt(data.totalCreditCents, 0),
    currencyCode: data.currencyCode || "USD",
    reason: data.reason || "",
    note: data.note || "",
    actorUid: data.actorUid || "",
    actorEmail: data.actorEmail || "",
    idempotencyKey: data.idempotencyKey || "",
    memberUids: Array.isArray(data.memberUids) ? data.memberUids : [],
    createdAtEpochMs: serializeTimestampMs(data.createdAt),
  };
}

function serializeExpense(id, data) {
  return {
    id,
    storeId: data.storeId || "",
    branchId: data.branchId || "",
    branchName: data.branchName || "",
    expenseNumber: data.expenseNumber || "",
    category: data.category || "OTHER",
    vendorName: data.vendorName || "",
    description: data.description || "",
    amountCents: toSafeInt(data.amountCents, 0),
    paymentMethod: normalizeMethod(data.paymentMethod),
    reference: data.reference || "",
    currencyCode: data.currencyCode || "USD",
    actorUid: data.actorUid || "",
    actorEmail: data.actorEmail || "",
    idempotencyKey: data.idempotencyKey || "",
    memberUids: Array.isArray(data.memberUids) ? data.memberUids : [],
    createdAtEpochMs: serializeTimestampMs(data.createdAt),
  };
}

function serializeCashbookEntry(id, data) {
  return {
    id,
    storeId: data.storeId || "",
    branchId: data.branchId || "",
    branchName: data.branchName || "",
    businessDate: data.businessDate || toBusinessDate(data.createdAt),
    entryType: data.entryType || "CASH_IN",
    direction: data.direction || "IN",
    method: normalizeMethod(data.method),
    amountCents: toSafeInt(data.amountCents, 0),
    referenceId: data.referenceId || "",
    referenceNumber: data.referenceNumber || "",
    transactionReference: data.transactionReference || "",
    counterpartyName: data.counterpartyName || "",
    note: data.note || "",
    actorUid: data.actorUid || "",
    actorEmail: data.actorEmail || "",
    idempotencyKey: data.idempotencyKey || "",
    memberUids: Array.isArray(data.memberUids) ? data.memberUids : [],
    createdAtEpochMs: serializeTimestampMs(data.createdAt),
  };
}

function serializeDailyClosing(id, data) {
  return {
    id,
    storeId: data.storeId || "",
    branchId: data.branchId || "",
    branchName: data.branchName || "",
    branchCode: data.branchCode || "",
    closingNumber: data.closingNumber || "",
    businessDate: data.businessDate || "",
    openingCashCents: toSafeInt(data.openingCashCents, 0),
    cashInCents: toSafeInt(data.cashInCents, 0),
    cashOutCents: toSafeInt(data.cashOutCents, 0),
    expectedCashCents: toSafeInt(data.expectedCashCents, 0),
    countedCashCents: toSafeInt(data.countedCashCents, 0),
    varianceCents: toSafeInt(data.varianceCents, 0),
    digitalInCents: toSafeInt(data.digitalInCents, 0),
    digitalOutCents: toSafeInt(data.digitalOutCents, 0),
    grossSalesCents: toSafeInt(data.grossSalesCents, 0),
    salesReturnsCents: toSafeInt(data.salesReturnsCents, 0),
    expensesCents: toSafeInt(data.expensesCents, 0),
    supplierPaymentsCents: toSafeInt(data.supplierPaymentsCents, 0),
    customerCollectionsCents: toSafeInt(data.customerCollectionsCents, 0),
    entryCount: toSafeInt(data.entryCount, 0),
    currencyCode: data.currencyCode || "USD",
    note: data.note || "",
    closedByUid: data.closedByUid || "",
    closedByEmail: data.closedByEmail || "",
    idempotencyKey: data.idempotencyKey || "",
    memberUids: Array.isArray(data.memberUids) ? data.memberUids : [],
    createdAtEpochMs: serializeTimestampMs(data.createdAt),
  };
}

function createFinanceService(db, FieldValue, requireStoreMembership) {
  function requireRole(membership, allowedRoles, area) {
    const role = membership.effectiveRole || "VIEWER";
    if (!allowedRoles.has(role)) {
      throw new HttpsError(
        "permission-denied",
        `Role ${role} is not permitted to perform ${area} operations.`
      );
    }
  }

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

  async function nextCounter(tx, storeRef, counterId) {
    const seqRef = storeRef.collection("counters").doc(counterId);
    const snap = await tx.get(seqRef);
    const next = snap.exists ? Math.max(1, toSafeInt(snap.data().next, 1)) : 1;
    return { seqRef, next };
  }

  // 1. Suppliers
  async function upsertSupplier(uid, email, params) {
    const {
      storeId,
      supplierId,
      name,
      contactName,
      phone,
      email: supEmail,
      address,
      taxId,
      paymentTermsDays,
      notes,
      isActive,
    } = params || {};

    const membership = await requireStoreMembership(storeId, uid, false);
    requireRole(membership, PURCHASING_ROLES, "purchasing");
    const { storeRef, storeData, memberUids } = membership;

    const cleanName = String(name || "").trim();
    const cleanContact = String(contactName || "").trim();
    const cleanPhone = String(phone || "").trim();
    const cleanEmail = String(supEmail || "").trim();
    const cleanAddress = String(address || "").trim();
    const cleanTaxId = String(taxId || "").trim();
    const cleanNotes = String(notes || "").trim();
    const cleanTerms = Math.max(0, Math.min(365, toSafeInt(paymentTermsDays, 30)));

    if (cleanName.length < 2 || cleanName.length > 100) {
      throw new HttpsError("invalid-argument", "Supplier name must be 2–100 characters.");
    }
    if (cleanEmail && !/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(cleanEmail)) {
      throw new HttpsError("invalid-argument", "Enter a valid supplier email address.");
    }

    const targetId = supplierId ? String(supplierId) : db.collection("_ids").doc().id;
    const supRef = storeRef.collection("suppliers").doc(targetId);

    const saved = await db.runTransaction(async (tx) => {
      const snap = await tx.get(supRef);
      const existing = snap.exists ? snap.data() : null;
      const payload = {
        storeId,
        name: cleanName,
        contactName: cleanContact.slice(0, 80),
        phone: cleanPhone.slice(0, 32),
        email: cleanEmail.slice(0, 120),
        address: cleanAddress.slice(0, 240),
        taxId: cleanTaxId.slice(0, 48),
        paymentTermsDays: cleanTerms,
        payableBalanceCents: existing ? toSafeInt(existing.payableBalanceCents, 0) : 0,
        totalPurchasedCents: existing ? toSafeInt(existing.totalPurchasedCents, 0) : 0,
        notes: cleanNotes.slice(0, 300),
        isActive: isActive !== false,
        memberUids,
        createdAt: existing?.createdAt || FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      };
      tx.set(supRef, payload);
      writeAuditLog(
        tx,
        storeRef,
        storeData,
        uid,
        email,
        existing ? "SUPPLIER_UPDATED" : "SUPPLIER_CREATED",
        `${cleanName} (terms ${cleanTerms}d)`
      );
      return payload;
    });

    return { supplier: serializeSupplier(targetId, saved) };
  }

  // 2. Purchase Orders
  async function createPurchaseOrder(uid, email, params) {
    const { storeId, branchId, supplierId, lines, taxCents, note, idempotencyKey } = params || {};
    const membership = await requireStoreMembership(storeId, uid, false);
    requireRole(membership, PURCHASING_ROLES, "purchasing");
    const { storeRef, storeData, memberUids } = membership;

    if (!branchId || !supplierId || !Array.isArray(lines) || lines.length === 0 || !idempotencyKey) {
      throw new HttpsError(
        "invalid-argument",
        "branchId, supplierId, lines, and idempotencyKey are required."
      );
    }

    const cleanIdem = toFirestoreSafeId(idempotencyKey);
    const idemRef = storeRef.collection("finance_idempotency").doc(`po_${cleanIdem}`);
    const branchRef = storeRef.collection("branches").doc(branchId);
    const supRef = storeRef.collection("suppliers").doc(supplierId);
    const seqRef = storeRef.collection("counters").doc("po_seq");

    const productIds = Array.from(
      new Set(lines.map((l) => String(l?.productId || "").trim()).filter(Boolean))
    ).sort();
    if (productIds.length === 0) {
      throw new HttpsError("invalid-argument", "Each PO line must include productId.");
    }

    return db.runTransaction(async (tx) => {
      const prodRefs = productIds.map((pid) => storeRef.collection("products").doc(pid));
      const balRefs = productIds.map((pid) =>
        storeRef.collection("inventory_balances").doc(balanceDocId(branchId, pid))
      );
      const snaps = await Promise.all([
        tx.get(idemRef),
        tx.get(branchRef),
        tx.get(supRef),
        tx.get(seqRef),
        ...prodRefs.map((r) => tx.get(r)),
        ...balRefs.map((r) => tx.get(r)),
      ]);
      let idx = 0;
      const idemSnap = snaps[idx++];
      const branchSnap = snaps[idx++];
      const supSnap = snaps[idx++];
      const seqSnap = snaps[idx++];
      const prodSnaps = productIds.map(() => snaps[idx++]);
      const balSnaps = productIds.map(() => snaps[idx++]);

      if (idemSnap.exists) return idemSnap.data().cachedResult;
      if (!branchSnap.exists || branchSnap.data().isActive === false) {
        throw new HttpsError("failed-precondition", "Target branch is unavailable.");
      }
      if (!supSnap.exists || supSnap.data().isActive === false) {
        throw new HttpsError("failed-precondition", "Selected supplier is unavailable.");
      }

      const prodMap = new Map();
      const balMap = new Map();
      for (let i = 0; i < productIds.length; i++) {
        if (!prodSnaps[i].exists) {
          throw new HttpsError("not-found", `Product '${productIds[i]}' does not exist.`);
        }
        prodMap.set(productIds[i], prodSnaps[i].data());
        balMap.set(productIds[i], balSnaps[i].exists ? balSnaps[i].data() : null);
      }

      // Merge duplicate products cleanly per PO
      const lineByProd = new Map();
      for (const raw of lines) {
        const pid = String(raw?.productId || "").trim();
        const orderedScaled = toSafeInt(raw?.orderedScaled, 0);
        const unitCostCents = toSafeInt(raw?.unitCostCents, -1);
        if (!pid || orderedScaled <= 0 || unitCostCents < 0) {
          throw new HttpsError("invalid-argument", "Each PO line requires positive quantity and valid unit cost.");
        }
        const prod = prodMap.get(pid);
        const bal = balMap.get(pid);
        const prev = lineByProd.get(pid);
        const mergedQty = (prev ? prev.orderedScaled : 0) + orderedScaled;
        lineByProd.set(pid, {
          productId: pid,
          sku: prod.sku || "",
          productName: prod.name || "",
          unitOfMeasure: normalizeUom(bal?.unitOfMeasure || "UNIT"),
          orderedScaled: mergedQty,
          receivedScaled: 0,
          returnedScaled: 0,
          unitCostCents,
          lineTotalCents: computeLineSubtotalCents(mergedQty, unitCostCents),
        });
      }

      const resolvedLines = Array.from(lineByProd.values());
      const subtotalCents = resolvedLines.reduce((acc, l) => acc + l.lineTotalCents, 0);
      const cleanTax = Math.max(0, toSafeInt(taxCents, 0));
      const totalCents = subtotalCents + cleanTax;

      const branchData = branchSnap.data();
      const supData = supSnap.data();
      const sequenceNumber = seqSnap.exists ? Math.max(1, toSafeInt(seqSnap.data().next, 1)) : 1;
      const poNumber = formatPrefixedNumber("PO", branchData.code, sequenceNumber);
      const poRef = storeRef.collection("purchase_orders").doc();

      const payload = {
        storeId,
        branchId,
        branchName: branchData.name || "",
        branchCode: branchData.code || "",
        poNumber,
        sequenceNumber,
        supplierId,
        supplierName: supData.name || "",
        status: "ORDERED",
        lines: resolvedLines,
        subtotalCents,
        taxCents: cleanTax,
        totalCents,
        receivedTotalCents: 0,
        note: String(note || "").trim().slice(0, 240),
        actorUid: uid,
        actorEmail: email || "",
        idempotencyKey: cleanIdem,
        memberUids,
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      };

      tx.set(seqRef, { next: sequenceNumber + 1, updatedAt: FieldValue.serverTimestamp() }, { merge: true });
      tx.set(poRef, payload);
      writeAuditLog(
        tx,
        storeRef,
        storeData,
        uid,
        email,
        "PO_CREATED",
        `${poNumber} from ${supData.name} (${resolvedLines.length} lines, total=${totalCents})`
      );

      const res = { purchaseOrder: serializePurchaseOrder(poRef.id, payload) };
      tx.set(idemRef, { cachedResult: res, createdAt: FieldValue.serverTimestamp() });
      return res;
    });
  }

  // 3. Partial or Full PO Goods Receiving
  async function receivePurchaseOrder(uid, email, params) {
    const {
      storeId,
      purchaseOrderId,
      lines,
      autoCreateInvoice,
      vendorInvoiceNumber,
      invoiceTaxCents,
      note,
      idempotencyKey,
    } = params || {};

    const membership = await requireStoreMembership(storeId, uid, false);
    requireRole(membership, PURCHASING_ROLES, "purchasing");
    const { storeRef, storeData, memberUids } = membership;

    if (!purchaseOrderId || !Array.isArray(lines) || lines.length === 0 || !idempotencyKey) {
      throw new HttpsError(
        "invalid-argument",
        "purchaseOrderId, lines, and idempotencyKey are required."
      );
    }

    const cleanIdem = toFirestoreSafeId(idempotencyKey);
    const idemRef = storeRef.collection("finance_idempotency").doc(`porcv_${cleanIdem}`);
    const poRef = storeRef.collection("purchase_orders").doc(purchaseOrderId);
    const sinvSeqRef = storeRef.collection("counters").doc("sinv_seq");

    return db.runTransaction(async (tx) => {
      const [idemSnap, poSnap, sinvSeqSnap] = await Promise.all([
        tx.get(idemRef),
        tx.get(poRef),
        tx.get(sinvSeqRef),
      ]);
      if (idemSnap.exists) return idemSnap.data().cachedResult;
      if (!poSnap.exists) {
        throw new HttpsError("not-found", "Purchase order does not exist.");
      }

      const poData = poSnap.data();
      if (poData.status === "CANCELLED" || poData.status === "RECEIVED") {
        throw new HttpsError("failed-precondition", `Purchase order is already ${poData.status}.`);
      }

      const branchRef = storeRef.collection("branches").doc(poData.branchId);
      const supRef = storeRef.collection("suppliers").doc(poData.supplierId);
      const poLines = Array.isArray(poData.lines) ? poData.lines : [];
      const lineProductIds = poLines.map((l) => l.productId);
      const balRefs = lineProductIds.map((pid) =>
        storeRef.collection("inventory_balances").doc(balanceDocId(poData.branchId, pid))
      );
      const prodRefs = lineProductIds.map((pid) => storeRef.collection("products").doc(pid));

      const extraSnaps = await Promise.all([
        tx.get(branchRef),
        tx.get(supRef),
        ...balRefs.map((r) => tx.get(r)),
        ...prodRefs.map((r) => tx.get(r)),
      ]);
      let idx = 0;
      const branchSnap = extraSnaps[idx++];
      const supSnap = extraSnaps[idx++];
      const balSnaps = lineProductIds.map(() => extraSnaps[idx++]);
      const prodSnaps = lineProductIds.map(() => extraSnaps[idx++]);

      if (!branchSnap.exists || !supSnap.exists) {
        throw new HttpsError("not-found", "PO branch or supplier record missing.");
      }
      const branchData = branchSnap.data();
      const supData = supSnap.data();

      const receiveByProd = new Map();
      for (const reqLine of lines) {
        const pid = String(reqLine?.productId || "").trim();
        const rcvQty = toSafeInt(reqLine?.receiveScaled, 0);
        if (!pid || rcvQty <= 0) {
          throw new HttpsError("invalid-argument", "Each received line requires productId and positive quantity.");
        }
        if (receiveByProd.has(pid)) {
          throw new HttpsError("invalid-argument", `Duplicate product '${pid}' in receive payload.`);
        }
        receiveByProd.set(pid, {
          receiveScaled: rcvQty,
          unitCostCents: reqLine.unitCostCents != null ? Math.max(0, toSafeInt(reqLine.unitCostCents, 0)) : null,
        });
      }

      const poProdSet = new Set(lineProductIds);
      for (const pid of receiveByProd.keys()) {
        if (!poProdSet.has(pid)) {
          throw new HttpsError("invalid-argument", `Product '${pid}' is not on purchase order ${poData.poNumber}.`);
        }
      }

      let receiptSubtotalCents = 0;
      const updatedLines = poLines.map((line, i) => {
        const req = receiveByProd.get(line.productId);
        if (!req) return line;

        const remaining = toSafeInt(line.orderedScaled, 0) - toSafeInt(line.receivedScaled, 0);
        if (req.receiveScaled > remaining) {
          throw new HttpsError(
            "failed-precondition",
            `Cannot receive more than remaining quantity for ${line.productName} (${line.sku}).`
          );
        }

        const effectiveCost = req.unitCostCents != null ? req.unitCostCents : toSafeInt(line.unitCostCents, 0);
        receiptSubtotalCents += computeLineSubtotalCents(req.receiveScaled, effectiveCost);

        // Inventory balance + WAC update
        const balRef = balRefs[i];
        const balSnap = balSnaps[i];
        const prodSnap = prodSnaps[i];
        const existingBal = balSnap.exists ? balSnap.data() : null;
        const prodData = prodSnap.exists ? prodSnap.data() : null;

        const oldOnHand = existingBal ? toSafeInt(existingBal.onHandScaled, 0) : 0;
        const oldWac = existingBal ? toSafeInt(existingBal.weightedAvgCostCents, 0) : 0;
        const newOnHand = oldOnHand + req.receiveScaled;
        const newWac = computeWeightedAverageCostCents(oldOnHand, oldWac, req.receiveScaled, effectiveCost);
        const oldVal = computeValuationCents(oldOnHand, oldWac);
        const newVal = computeValuationCents(newOnHand, newWac);
        const uom = normalizeUom(existingBal?.unitOfMeasure || line.unitOfMeasure || "UNIT");
        const reorderScaled = existingBal
          ? toSafeInt(existingBal.reorderPointScaled, 0)
          : toSafeInt(prodData?.reorderPoint, 0) * Number(QTY_SCALE);

        const movRef = storeRef.collection("inventory_movements").doc();
        tx.set(movRef, {
          storeId,
          branchId: poData.branchId,
          branchName: poData.branchName || branchData.name || "",
          productId: line.productId,
          sku: line.sku,
          productName: line.productName,
          unitOfMeasure: uom,
          type: "RECEIVING",
          deltaScaled: req.receiveScaled,
          balanceBeforeScaled: oldOnHand,
          balanceAfterScaled: newOnHand,
          unitCostCents: effectiveCost,
          wacBeforeCents: oldWac,
          wacAfterCents: newWac,
          totalValueDeltaCents: newVal - oldVal,
          currencyCode: storeData.currencyCode || "USD",
          referenceId: poRef.id,
          reason: `PO Receipt ${poData.poNumber}`,
          note: String(note || "").trim().slice(0, 240),
          actorUid: uid,
          actorEmail: email || "",
          idempotencyKey: cleanIdem,
          memberUids,
          createdAt: FieldValue.serverTimestamp(),
        });

        tx.set(balRef, {
          storeId,
          branchId: poData.branchId,
          branchName: poData.branchName || branchData.name || "",
          productId: line.productId,
          sku: line.sku,
          productName: line.productName,
          unitOfMeasure: uom,
          onHandScaled: newOnHand,
          reservedScaled: existingBal ? toSafeInt(existingBal.reservedScaled, 0) : 0,
          damagedScaled: existingBal ? toSafeInt(existingBal.damagedScaled, 0) : 0,
          reorderPointScaled: reorderScaled,
          weightedAvgCostCents: newWac,
          valuationCents: newVal,
          currencyCode: storeData.currencyCode || "USD",
          isLowStock: isLowStockBalance(newOnHand, reorderScaled),
          version: (existingBal ? toSafeInt(existingBal.version, 0) : 0) + 1,
          lastMovementId: movRef.id,
          memberUids,
          createdAt: existingBal?.createdAt || FieldValue.serverTimestamp(),
          updatedAt: FieldValue.serverTimestamp(),
        });

        return {
          ...line,
          receivedScaled: toSafeInt(line.receivedScaled, 0) + req.receiveScaled,
        };
      });

      const allReceived = updatedLines.every(
        (l) => toSafeInt(l.receivedScaled, 0) >= toSafeInt(l.orderedScaled, 0)
      );
      const nextStatus = allReceived ? "RECEIVED" : "PARTIALLY_RECEIVED";
      const nextReceivedTotal = toSafeInt(poData.receivedTotalCents, 0) + receiptSubtotalCents;

      const updatedPoPayload = {
        ...poData,
        status: nextStatus,
        lines: updatedLines,
        receivedTotalCents: nextReceivedTotal,
        updatedAt: FieldValue.serverTimestamp(),
      };
      tx.set(poRef, updatedPoPayload);

      let createdInvoiceObj = null;
      if (autoCreateInvoice && receiptSubtotalCents > 0) {
        const seqNum = sinvSeqSnap.exists ? Math.max(1, toSafeInt(sinvSeqSnap.data().next, 1)) : 1;
        const billNumber = formatPrefixedNumber("BILL", branchData.code, seqNum);
        const tax = Math.max(0, toSafeInt(invoiceTaxCents, 0));
        const total = receiptSubtotalCents + tax;
        const sinvRef = storeRef.collection("supplier_invoices").doc();
        const sinvPayload = {
          storeId,
          branchId: poData.branchId,
          branchName: poData.branchName || branchData.name || "",
          supplierId: poData.supplierId,
          supplierName: supData.name || poData.supplierName || "",
          purchaseOrderId: poRef.id,
          poNumber: poData.poNumber,
          invoiceNumber: billNumber,
          vendorInvoiceNumber: String(vendorInvoiceNumber || billNumber).trim().slice(0, 64),
          subtotalCents: receiptSubtotalCents,
          taxCents: tax,
          totalCents: total,
          paidCents: 0,
          dueCents: total,
          currencyCode: storeData.currencyCode || "USD",
          status: "OPEN",
          note: String(note || `Goods receipt for ${poData.poNumber}`).slice(0, 240),
          actorUid: uid,
          actorEmail: email || "",
          idempotencyKey: cleanIdem,
          memberUids,
          createdAt: FieldValue.serverTimestamp(),
          updatedAt: FieldValue.serverTimestamp(),
        };
        tx.set(sinvSeqRef, { next: seqNum + 1, updatedAt: FieldValue.serverTimestamp() }, { merge: true });
        tx.set(sinvRef, sinvPayload);

        const newPayable = toSafeInt(supData.payableBalanceCents, 0) + total;
        const newPurchased = toSafeInt(supData.totalPurchasedCents, 0) + total;
        tx.update(supRef, {
          payableBalanceCents: newPayable,
          totalPurchasedCents: newPurchased,
          updatedAt: FieldValue.serverTimestamp(),
        });

        const ledRef = storeRef.collection("supplier_ledger").doc();
        tx.set(ledRef, {
          storeId,
          supplierId: supRef.id,
          supplierName: supData.name || "",
          referenceId: sinvRef.id,
          referenceNumber: billNumber,
          entryType: "SUPPLIER_INVOICE",
          deltaCents: total,
          balanceAfterCents: newPayable,
          paymentMethod: "CREDIT",
          reference: sinvPayload.vendorInvoiceNumber,
          note: `Supplier bill ${billNumber} (${poData.poNumber})`,
          actorUid: uid,
          actorEmail: email || "",
          memberUids,
          createdAt: FieldValue.serverTimestamp(),
        });

        createdInvoiceObj = serializeSupplierInvoice(sinvRef.id, sinvPayload);
      }

      writeAuditLog(
        tx,
        storeRef,
        storeData,
        uid,
        email,
        "PO_RECEIVED",
        `${poData.poNumber} -> ${nextStatus}, value=${receiptSubtotalCents}`
      );

      const res = {
        purchaseOrder: serializePurchaseOrder(poRef.id, updatedPoPayload),
        supplierInvoice: createdInvoiceObj,
      };
      tx.set(idemRef, { cachedResult: res, createdAt: FieldValue.serverTimestamp() });
      return res;
    });
  }

  // 4. Cancel PO
  async function cancelPurchaseOrder(uid, email, params) {
    const { storeId, purchaseOrderId, reason } = params || {};
    const membership = await requireStoreMembership(storeId, uid, false);
    requireRole(membership, PURCHASING_ROLES, "purchasing");
    const { storeRef, storeData } = membership;

    if (!purchaseOrderId) {
      throw new HttpsError("invalid-argument", "purchaseOrderId is required.");
    }
    const poRef = storeRef.collection("purchase_orders").doc(purchaseOrderId);
    const saved = await db.runTransaction(async (tx) => {
      const snap = await tx.get(poRef);
      if (!snap.exists) throw new HttpsError("not-found", "Purchase order not found.");
      const data = snap.data();
      const anyReceived = (data.lines || []).some((l) => toSafeInt(l.receivedScaled, 0) > 0);
      if (anyReceived || data.status === "RECEIVED" || data.status === "PARTIALLY_RECEIVED") {
        throw new HttpsError("failed-precondition", "Cannot cancel a purchase order with received items.");
      }
      if (data.status === "CANCELLED") return data;
      const updated = {
        ...data,
        status: "CANCELLED",
        note: `${data.note ? data.note + " | " : ""}Cancelled: ${String(reason || "").trim()}`.slice(0, 240),
        updatedAt: FieldValue.serverTimestamp(),
      };
      tx.set(poRef, updated);
      writeAuditLog(tx, storeRef, storeData, uid, email, "PO_CANCELLED", `${data.poNumber}: ${reason || ""}`);
      return updated;
    });
    return { purchaseOrder: serializePurchaseOrder(purchaseOrderId, saved) };
  }

  // 5. Create Supplier Invoice
  async function createSupplierInvoice(uid, email, params) {
    const {
      storeId,
      branchId,
      supplierId,
      purchaseOrderId,
      vendorInvoiceNumber,
      subtotalCents,
      taxCents,
      note,
      idempotencyKey,
    } = params || {};

    const membership = await requireStoreMembership(storeId, uid, false);
    requireRole(membership, PURCHASING_ROLES, "purchasing");
    const { storeRef, storeData, memberUids } = membership;

    const cleanSub = toSafeInt(subtotalCents, 0);
    const cleanTax = Math.max(0, toSafeInt(taxCents, 0));
    if (!branchId || !supplierId || cleanSub <= 0 || !idempotencyKey) {
      throw new HttpsError(
        "invalid-argument",
        "branchId, supplierId, positive subtotalCents, and idempotencyKey are required."
      );
    }

    const cleanIdem = toFirestoreSafeId(idempotencyKey);
    const idemRef = storeRef.collection("finance_idempotency").doc(`sinv_${cleanIdem}`);
    const branchRef = storeRef.collection("branches").doc(branchId);
    const supRef = storeRef.collection("suppliers").doc(supplierId);
    const poRef = purchaseOrderId ? storeRef.collection("purchase_orders").doc(purchaseOrderId) : null;
    const seqRef = storeRef.collection("counters").doc("sinv_seq");

    return db.runTransaction(async (tx) => {
      const reads = [tx.get(idemRef), tx.get(branchRef), tx.get(supRef), tx.get(seqRef)];
      if (poRef) reads.push(tx.get(poRef));
      const [idemSnap, branchSnap, supSnap, seqSnap, poSnap] = await Promise.all(reads);

      if (idemSnap.exists) return idemSnap.data().cachedResult;
      if (!branchSnap.exists || !supSnap.exists) {
        throw new HttpsError("not-found", "Branch or supplier does not exist.");
      }
      if (poRef && (!poSnap || !poSnap.exists)) {
        throw new HttpsError("not-found", "Referenced purchase order does not exist.");
      }

      const branchData = branchSnap.data();
      const supData = supSnap.data();
      const poData = poSnap ? poSnap.data() : null;
      const seqNum = seqSnap.exists ? Math.max(1, toSafeInt(seqSnap.data().next, 1)) : 1;
      const invoiceNumber = formatPrefixedNumber("BILL", branchData.code, seqNum);
      const totalCents = cleanSub + cleanTax;

      const sinvRef = storeRef.collection("supplier_invoices").doc();
      const invoicePayload = {
        storeId,
        branchId,
        branchName: branchData.name || "",
        supplierId,
        supplierName: supData.name || "",
        purchaseOrderId: poRef ? poRef.id : null,
        poNumber: poData ? poData.poNumber || "" : "",
        invoiceNumber,
        vendorInvoiceNumber: String(vendorInvoiceNumber || invoiceNumber).trim().slice(0, 64),
        subtotalCents: cleanSub,
        taxCents: cleanTax,
        totalCents,
        paidCents: 0,
        dueCents: totalCents,
        currencyCode: storeData.currencyCode || "USD",
        status: "OPEN",
        note: String(note || "").trim().slice(0, 240),
        actorUid: uid,
        actorEmail: email || "",
        idempotencyKey: cleanIdem,
        memberUids,
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      };

      const newPayable = toSafeInt(supData.payableBalanceCents, 0) + totalCents;
      const newPurchased = toSafeInt(supData.totalPurchasedCents, 0) + totalCents;
      const ledRef = storeRef.collection("supplier_ledger").doc();
      const ledPayload = {
        storeId,
        supplierId,
        supplierName: supData.name || "",
        referenceId: sinvRef.id,
        referenceNumber: invoiceNumber,
        entryType: "SUPPLIER_INVOICE",
        deltaCents: totalCents,
        balanceAfterCents: newPayable,
        paymentMethod: "CREDIT",
        reference: invoicePayload.vendorInvoiceNumber,
        note: `Supplier invoice ${invoiceNumber} (${invoicePayload.vendorInvoiceNumber})`,
        actorUid: uid,
        actorEmail: email || "",
        memberUids,
        createdAt: FieldValue.serverTimestamp(),
      };

      tx.set(seqRef, { next: seqNum + 1, updatedAt: FieldValue.serverTimestamp() }, { merge: true });
      tx.set(sinvRef, invoicePayload);
      tx.update(supRef, {
        payableBalanceCents: newPayable,
        totalPurchasedCents: newPurchased,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(ledRef, ledPayload);
      writeAuditLog(
        tx,
        storeRef,
        storeData,
        uid,
        email,
        "SUPPLIER_INVOICE_CREATED",
        `${invoiceNumber} (${supData.name}): total=${totalCents}`
      );

      const res = {
        supplierInvoice: serializeSupplierInvoice(sinvRef.id, invoicePayload),
        supplier: serializeSupplier(supplierId, {
          ...supData,
          payableBalanceCents: newPayable,
          totalPurchasedCents: newPurchased,
        }),
        ledgerEntry: serializeSupplierLedger(ledRef.id, ledPayload),
      };
      tx.set(idemRef, { cachedResult: res, createdAt: FieldValue.serverTimestamp() });
      return res;
    });
  }

  // 6. Supplier Payment with Accurate Multi-Invoice Allocation & Cashbook Entry
  async function recordSupplierPayment(uid, email, params) {
    const {
      storeId,
      branchId,
      supplierId,
      amountCents,
      method,
      reference,
      allocations,
      autoAllocateFifo,
      note,
      idempotencyKey,
    } = params || {};

    const membership = await requireStoreMembership(storeId, uid, false);
    requireRole(membership, FINANCE_ADMIN_ROLES, "finance");
    const { storeRef, storeData, memberUids } = membership;

    const cleanAmount = toSafeInt(amountCents, 0);
    const cleanRef = String(reference || "").trim().slice(0, 80);
    if (!branchId || !supplierId || cleanAmount <= 0 || !idempotencyKey) {
      throw new HttpsError(
        "invalid-argument",
        "branchId, supplierId, positive amountCents, and idempotencyKey are required."
      );
    }
    if (!cleanRef) {
      throw new HttpsError("invalid-argument", "Transaction reference is required for supplier payments.");
    }

    const payMethod = normalizeMethod(method);
    const cleanIdem = toFirestoreSafeId(idempotencyKey);
    const idemRef = storeRef.collection("finance_idempotency").doc(`spay_${cleanIdem}`);
    const branchRef = storeRef.collection("branches").doc(branchId);
    const supRef = storeRef.collection("suppliers").doc(supplierId);
    const supInvPreSnap = await storeRef
      .collection("supplier_invoices")
      .where("supplierId", "==", supplierId)
      .get();
    const explicitTargetIds = Array.isArray(allocations)
      ? allocations.map((a) => String(a?.targetId || a?.invoiceId || "").trim()).filter(Boolean)
      : [];
    const candidateInvIds = Array.from(
      new Set([
        ...supInvPreSnap.docs.map((d) => d.id),
        ...explicitTargetIds,
      ])
    ).sort();
    const candidateInvRefs = candidateInvIds.map((id) =>
      storeRef.collection("supplier_invoices").doc(id)
    );

    return db.runTransaction(async (tx) => {
      const snaps = await Promise.all([
        tx.get(idemRef),
        tx.get(branchRef),
        tx.get(supRef),
        ...candidateInvRefs.map((r) => tx.get(r)),
      ]);
      const idemSnap = snaps[0];
      const branchSnap = snaps[1];
      const supSnap = snaps[2];
      const supInvDocs = snaps.slice(3).filter((d) => d.exists && d.data().supplierId === supplierId);

      if (idemSnap.exists) return idemSnap.data().cachedResult;
      if (!branchSnap.exists || !supSnap.exists) {
        throw new HttpsError("not-found", "Branch or supplier does not exist.");
      }

      const branchData = branchSnap.data();
      const supData = supSnap.data();
      const oldPayable = toSafeInt(supData.payableBalanceCents, 0);
      if (oldPayable <= 0) {
        throw new HttpsError("failed-precondition", "Supplier has no outstanding payable balance.");
      }
      if (cleanAmount > oldPayable) {
        throw new HttpsError(
          "failed-precondition",
          `Payment (${cleanAmount}) exceeds outstanding supplier payable (${oldPayable}).`
        );
      }

      const invoiceDocsById = new Map();
      const openInvoices = [];
      for (const doc of supInvDocs) {
        const d = doc.data();
        invoiceDocsById.set(doc.id, { ref: doc.ref, data: d });
        if (toSafeInt(d.dueCents, 0) > 0) {
          openInvoices.push({ id: doc.id, ref: doc.ref, data: d });
        }
      }
      openInvoices.sort(
        (a, b) => serializeTimestampMs(a.data.createdAt) - serializeTimestampMs(b.data.createdAt)
      );

      const resolvedAllocations = [];
      const explicitList = Array.isArray(allocations) ? allocations.filter((a) => toSafeInt(a?.amountCents, 0) > 0) : [];

      if (explicitList.length > 0) {
        const seenIds = new Set();
        let sumAllocated = 0;
        for (const alloc of explicitList) {
          const targetId = String(alloc.targetId || alloc.invoiceId || "").trim();
          const allocAmt = toSafeInt(alloc.amountCents, 0);
          if (!targetId || allocAmt <= 0 || seenIds.has(targetId)) {
            throw new HttpsError("invalid-argument", "Invalid or duplicate invoice allocation.");
          }
          seenIds.add(targetId);
          const entry = invoiceDocsById.get(targetId);
          if (!entry) {
            throw new HttpsError("not-found", `Supplier invoice '${targetId}' does not belong to supplier.`);
          }
          const due = toSafeInt(entry.data.dueCents, 0);
          if (allocAmt > due) {
            throw new HttpsError(
              "failed-precondition",
              `Allocation (${allocAmt}) exceeds due amount (${due}) on ${entry.data.invoiceNumber}.`
            );
          }
          sumAllocated += allocAmt;
          resolvedAllocations.push({
            targetId,
            targetNumber: entry.data.invoiceNumber || "",
            amountCents: allocAmt,
          });
        }
        if (sumAllocated > cleanAmount) {
          throw new HttpsError(
            "invalid-argument",
            `Allocated total (${sumAllocated}) exceeds payment amount (${cleanAmount}).`
          );
        }
      } else if (autoAllocateFifo !== false && openInvoices.length > 0) {
        let remaining = cleanAmount;
        for (const inv of openInvoices) {
          if (remaining <= 0) break;
          const due = toSafeInt(inv.data.dueCents, 0);
          const apply = Math.min(remaining, due);
          if (apply > 0) {
            remaining -= apply;
            resolvedAllocations.push({
              targetId: inv.id,
              targetNumber: inv.data.invoiceNumber || "",
              amountCents: apply,
            });
          }
        }
      }

      const allocatedCents = resolvedAllocations.reduce((acc, a) => acc + a.amountCents, 0);
      const newPayable = oldPayable - cleanAmount;

      for (const alloc of resolvedAllocations) {
        const entry = invoiceDocsById.get(alloc.targetId);
        const oldPaid = toSafeInt(entry.data.paidCents, 0);
        const oldDue = toSafeInt(entry.data.dueCents, 0);
        const nextPaid = oldPaid + alloc.amountCents;
        const nextDue = oldDue - alloc.amountCents;
        const nextStatus = nextDue === 0 ? "PAID" : "PARTIAL";
        tx.update(entry.ref, {
          paidCents: nextPaid,
          dueCents: nextDue,
          status: nextStatus,
          updatedAt: FieldValue.serverTimestamp(),
        });
      }

      const payRef = storeRef.collection("supplier_payments").doc();
      const payPayload = {
        storeId,
        branchId,
        supplierId,
        supplierName: supData.name || "",
        method: payMethod,
        amountCents: cleanAmount,
        allocatedCents,
        reference: cleanRef,
        allocations: resolvedAllocations,
        note: String(note || "").trim().slice(0, 240),
        actorUid: uid,
        actorEmail: email || "",
        idempotencyKey: cleanIdem,
        memberUids,
        createdAt: FieldValue.serverTimestamp(),
      };

      const ledRef = storeRef.collection("supplier_ledger").doc();
      const ledPayload = {
        storeId,
        supplierId,
        supplierName: supData.name || "",
        referenceId: payRef.id,
        referenceNumber: cleanRef,
        entryType: "SUPPLIER_PAYMENT",
        deltaCents: -cleanAmount,
        balanceAfterCents: newPayable,
        paymentMethod: payMethod,
        reference: cleanRef,
        note: String(note || `Supplier payment (${resolvedAllocations.length} bill(s))`).slice(0, 240),
        actorUid: uid,
        actorEmail: email || "",
        memberUids,
        createdAt: FieldValue.serverTimestamp(),
      };

      const cbRef = storeRef.collection("cashbook_entries").doc();
      const businessDate = toBusinessDate();
      tx.set(cbRef, {
        storeId,
        branchId,
        branchName: branchData.name || "",
        businessDate,
        entryType: "SUPPLIER_PAYMENT_OUT",
        direction: "OUT",
        method: payMethod,
        amountCents: cleanAmount,
        referenceId: payRef.id,
        referenceNumber: cleanRef,
        transactionReference: cleanRef,
        counterpartyName: supData.name || "",
        note: String(note || `Payment to ${supData.name}`).slice(0, 240),
        actorUid: uid,
        actorEmail: email || "",
        idempotencyKey: `cb_${cleanIdem}`,
        memberUids,
        createdAt: FieldValue.serverTimestamp(),
      });

      tx.update(supRef, {
        payableBalanceCents: newPayable,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.set(payRef, payPayload);
      tx.set(ledRef, ledPayload);
      writeAuditLog(
        tx,
        storeRef,
        storeData,
        uid,
        email,
        "SUPPLIER_PAYMENT",
        `${supData.name}: paid ${cleanAmount}c ref=${cleanRef}, bal=${newPayable}c`
      );

      const res = {
        supplierPayment: serializeSupplierPayment(payRef.id, payPayload),
        supplier: serializeSupplier(supplierId, { ...supData, payableBalanceCents: newPayable }),
        ledgerEntry: serializeSupplierLedger(ledRef.id, ledPayload),
      };
      tx.set(idemRef, { cachedResult: res, createdAt: FieldValue.serverTimestamp() });
      return res;
    });
  }

  // 7. Sales Returns (strict original-sale qty cap + damaged goods NEVER enter sellable stock)
  async function createSalesReturn(uid, email, params) {
    const {
      storeId,
      invoiceId,
      lines,
      refundMethod,
      reference,
      reason,
      note,
      idempotencyKey,
    } = params || {};

    const membership = await requireStoreMembership(storeId, uid, false);
    requireRole(membership, FINANCE_OPS_ROLES, "sales return");
    const { storeRef, storeData, memberUids } = membership;

    const cleanReason = String(reason || "").trim();
    const cleanMethod = String(refundMethod || "CASH").trim().toUpperCase();
    if (!invoiceId || !Array.isArray(lines) || lines.length === 0 || !idempotencyKey || !cleanReason) {
      throw new HttpsError(
        "invalid-argument",
        "invoiceId, lines, reason, and idempotencyKey are required."
      );
    }
    if (!VALID_SALES_REFUND_METHODS.has(cleanMethod)) {
      throw new HttpsError("invalid-argument", `Invalid refund method '${refundMethod}'.`);
    }

    const cleanIdem = toFirestoreSafeId(idempotencyKey);
    const idemRef = storeRef.collection("finance_idempotency").doc(`sret_${cleanIdem}`);
    const invRef = storeRef.collection("invoices").doc(invoiceId);
    const seqRef = storeRef.collection("counters").doc("sales_return_seq");

    const requestedByProd = new Map();
    for (const raw of lines) {
      const pid = String(raw?.productId || "").trim();
      const qtyScaled = toSafeInt(raw?.qtyScaled, 0);
      const cond = String(raw?.condition || "RESELLABLE").trim().toUpperCase();
      if (!pid || qtyScaled <= 0 || !VALID_CONDITIONS.has(cond)) {
        throw new HttpsError("invalid-argument", "Each return line requires valid productId, positive quantity, and condition.");
      }
      const prev = requestedByProd.get(pid) || { resellableScaled: 0, damagedScaled: 0 };
      if (cond === "DAMAGED") {
        prev.damagedScaled += qtyScaled;
      } else {
        prev.resellableScaled += qtyScaled;
      }
      requestedByProd.set(pid, prev);
    }

    const distinctProductIds = Array.from(requestedByProd.keys()).sort();

    return db.runTransaction(async (tx) => {
      const [idemSnap, invSnap, seqSnap] = await Promise.all([
        tx.get(idemRef),
        tx.get(invRef),
        tx.get(seqRef),
      ]);
      if (idemSnap.exists) return idemSnap.data().cachedResult;
      if (!invSnap.exists) {
        throw new HttpsError("not-found", "Original invoice does not exist.");
      }

      const invData = invSnap.data();
      const balRefs = distinctProductIds.map((pid) =>
        storeRef.collection("inventory_balances").doc(balanceDocId(invData.branchId, pid))
      );
      const prodRefs = distinctProductIds.map((pid) => storeRef.collection("products").doc(pid));
      const custRef = invData.customerId ? storeRef.collection("customers").doc(invData.customerId) : null;

      const reads = [
        ...balRefs.map((r) => tx.get(r)),
        ...prodRefs.map((r) => tx.get(r)),
      ];
      if (custRef) reads.push(tx.get(custRef));
      const extraSnaps = await Promise.all(reads);

      let cursor = 0;
      const balSnaps = distinctProductIds.map(() => extraSnaps[cursor++]);
      const prodSnaps = distinctProductIds.map(() => extraSnaps[cursor++]);
      const custSnap = custRef ? extraSnaps[cursor++] : null;

      if (cleanMethod === "CUSTOMER_CREDIT" && (!custRef || !custSnap || !custSnap.exists)) {
        throw new HttpsError(
          "failed-precondition",
          "Customer credit refunds require a registered customer on the invoice."
        );
      }

      // Compute total sold per product across all lines on the original invoice
      const soldQtyByProd = new Map();
      const soldNetByProd = new Map();
      for (const invLine of invData.lineItems || []) {
        const pid = invLine.productId;
        soldQtyByProd.set(pid, (soldQtyByProd.get(pid) || 0) + toSafeInt(invLine.qtyScaled, 0));
        soldNetByProd.set(pid, (soldNetByProd.get(pid) || 0) + toSafeInt(invLine.lineTotalCents, 0));
      }

      const prevReturnedMap = { ...(invData.returnedQtyByProduct || {}) };
      const resolvedReturnLines = [];
      let totalRefundCents = 0;

      for (const raw of lines) {
        const pid = String(raw.productId).trim();
        const qtyScaled = toSafeInt(raw.qtyScaled, 0);
        const cond = String(raw.condition || "RESELLABLE").trim().toUpperCase();

        const soldQty = soldQtyByProd.get(pid) || 0;
        if (soldQty <= 0) {
          throw new HttpsError(
            "failed-precondition",
            `Product '${pid}' was not sold on invoice ${invData.invoiceNumber}.`
          );
        }

        const alreadyReturned = toSafeInt(prevReturnedMap[pid], 0);
        const nextReturnedTotal = alreadyReturned + qtyScaled;
        if (nextReturnedTotal > soldQty) {
          throw new HttpsError(
            "failed-precondition",
            `Return quantity exceeds original sale quantity for product '${pid}' on ${invData.invoiceNumber}.`
          );
        }
        prevReturnedMap[pid] = nextReturnedTotal;

        const origLine = (invData.lineItems || []).find((l) => l.productId === pid);
        const totalNetForProd = soldNetByProd.get(pid) || 0;
        const unitEffectiveCents = Math.round((totalNetForProd * Number(QTY_SCALE)) / soldQty);
        const refundLineCents = computeLineSubtotalCents(qtyScaled, unitEffectiveCents);
        totalRefundCents += refundLineCents;

        resolvedReturnLines.push({
          productId: pid,
          sku: origLine?.sku || "",
          productName: origLine?.productName || "",
          unitOfMeasure: normalizeUom(origLine?.unitOfMeasure || "UNIT"),
          qtyScaled,
          unitPriceCents: unitEffectiveCents,
          lineRefundCents: refundLineCents,
          condition: cond,
        });
      }

      // Cap total cumulative refunds against invoice totalCents in case of order-level discount
      const prevReturnedMoney = toSafeInt(invData.returnedTotalCents, 0);
      const maxRemainingRefund = Math.max(0, toSafeInt(invData.totalCents, 0) - prevReturnedMoney);
      if (totalRefundCents > maxRemainingRefund) {
        totalRefundCents = maxRemainingRefund;
      }

      const seqNum = seqSnap.exists ? Math.max(1, toSafeInt(seqSnap.data().next, 1)) : 1;
      const returnNumber = formatPrefixedNumber("SR", invData.branchCode || "MAIN", seqNum);
      const srRef = storeRef.collection("sales_returns").doc();

      // Update inventory balances per product:
      // RESELLABLE -> adds to onHandScaled with SALES_RETURN movement
      // DAMAGED    -> adds to damagedScaled with deltaScaled = 0 & SALES_RETURN_DAMAGED movement (NEVER enters sellable stock!)
      for (let i = 0; i < distinctProductIds.length; i++) {
        const pid = distinctProductIds[i];
        const reqTotals = requestedByProd.get(pid);
        const balRef = balRefs[i];
        const existingBal = balSnaps[i].exists ? balSnaps[i].data() : null;
        const prodData = prodSnaps[i].exists ? prodSnaps[i].data() : null;
        const origLine = (invData.lineItems || []).find((l) => l.productId === pid);

        let currOnHand = existingBal ? toSafeInt(existingBal.onHandScaled, 0) : 0;
        let currDamaged = existingBal ? toSafeInt(existingBal.damagedScaled, 0) : 0;
        const wac = existingBal
          ? toSafeInt(existingBal.weightedAvgCostCents, origLine?.unitCostCents || 0)
          : toSafeInt(origLine?.unitCostCents, prodData?.costPriceCents || 0);
        const reorderScaled = existingBal
          ? toSafeInt(existingBal.reorderPointScaled, 0)
          : toSafeInt(prodData?.reorderPoint, 0) * Number(QTY_SCALE);
        const uom = normalizeUom(existingBal?.unitOfMeasure || origLine?.unitOfMeasure || "UNIT");
        let lastMovementId = existingBal?.lastMovementId || "";
        let nextVersion = existingBal ? toSafeInt(existingBal.version, 0) : 0;

        if (reqTotals.resellableScaled > 0) {
          const oldVal = computeValuationCents(currOnHand, wac);
          const nextOnHand = currOnHand + reqTotals.resellableScaled;
          const nextVal = computeValuationCents(nextOnHand, wac);
          const movRef = storeRef.collection("inventory_movements").doc();
          tx.set(movRef, {
            storeId,
            branchId: invData.branchId,
            branchName: invData.branchName || "",
            productId: pid,
            sku: origLine?.sku || "",
            productName: origLine?.productName || "",
            unitOfMeasure: uom,
            type: "SALES_RETURN",
            deltaScaled: reqTotals.resellableScaled,
            balanceBeforeScaled: currOnHand,
            balanceAfterScaled: nextOnHand,
            unitCostCents: wac,
            wacBeforeCents: wac,
            wacAfterCents: wac,
            totalValueDeltaCents: nextVal - oldVal,
            currencyCode: invData.currencyCode || storeData.currencyCode || "USD",
            referenceId: srRef.id,
            reason: `Sales Return ${returnNumber} (${invData.invoiceNumber})`,
            note: cleanReason.slice(0, 240),
            actorUid: uid,
            actorEmail: email || "",
            idempotencyKey: cleanIdem,
            memberUids,
            createdAt: FieldValue.serverTimestamp(),
          });
          currOnHand = nextOnHand;
          lastMovementId = movRef.id;
          nextVersion += 1;
        }

        if (reqTotals.damagedScaled > 0) {
          currDamaged += reqTotals.damagedScaled;
          const dmgMovRef = storeRef.collection("inventory_movements").doc();
          tx.set(dmgMovRef, {
            storeId,
            branchId: invData.branchId,
            branchName: invData.branchName || "",
            productId: pid,
            sku: origLine?.sku || "",
            productName: origLine?.productName || "",
            unitOfMeasure: uom,
            type: "SALES_RETURN_DAMAGED",
            deltaScaled: 0,
            balanceBeforeScaled: currOnHand,
            balanceAfterScaled: currOnHand,
            unitCostCents: wac,
            wacBeforeCents: wac,
            wacAfterCents: wac,
            totalValueDeltaCents: 0,
            currencyCode: invData.currencyCode || storeData.currencyCode || "USD",
            referenceId: srRef.id,
            reason: `Damaged Sales Return ${returnNumber} (${invData.invoiceNumber})`,
            note: `Excluded from sellable stock: ${cleanReason}`.slice(0, 240),
            actorUid: uid,
            actorEmail: email || "",
            idempotencyKey: cleanIdem,
            memberUids,
            createdAt: FieldValue.serverTimestamp(),
          });
          lastMovementId = dmgMovRef.id;
          nextVersion += 1;
        }

        tx.set(balRef, {
          storeId,
          branchId: invData.branchId,
          branchName: invData.branchName || "",
          productId: pid,
          sku: origLine?.sku || "",
          productName: origLine?.productName || "",
          unitOfMeasure: uom,
          onHandScaled: currOnHand,
          reservedScaled: existingBal ? toSafeInt(existingBal.reservedScaled, 0) : 0,
          damagedScaled: currDamaged,
          reorderPointScaled: reorderScaled,
          weightedAvgCostCents: wac,
          valuationCents: computeValuationCents(currOnHand, wac),
          currencyCode: invData.currencyCode || storeData.currencyCode || "USD",
          isLowStock: isLowStockBalance(currOnHand, reorderScaled),
          version: nextVersion,
          lastMovementId,
          memberUids,
          createdAt: existingBal?.createdAt || FieldValue.serverTimestamp(),
          updatedAt: FieldValue.serverTimestamp(),
        });
      }

      // Invoice update (returnedQtyByProduct, returnedTotalCents, plus dueCents reduction if credited)
      const invUpdates = {
        returnedQtyByProduct: prevReturnedMap,
        returnedTotalCents: prevReturnedMoney + totalRefundCents,
        updatedAt: FieldValue.serverTimestamp(),
      };

      const cleanRef = String(reference || returnNumber).trim().slice(0, 80);
      if (cleanMethod === "CUSTOMER_CREDIT" && custRef && custSnap) {
        const custData = custSnap.data();
        const oldBal = toSafeInt(custData.outstandingBalanceCents, 0);
        const creditApplied = Math.min(oldBal, totalRefundCents);
        const nextBal = oldBal - creditApplied;
        const oldDue = toSafeInt(invData.dueCents, 0);
        if (oldDue > 0 && creditApplied > 0) {
          const invDueReduction = Math.min(oldDue, creditApplied);
          const nextDue = oldDue - invDueReduction;
          invUpdates.dueCents = nextDue;
          invUpdates.paymentStatus = nextDue === 0 ? "PAID" : "PARTIAL";
        }
        tx.update(custRef, {
          outstandingBalanceCents: nextBal,
          updatedAt: FieldValue.serverTimestamp(),
        });
        const clRef = storeRef.collection("customer_ledger").doc();
        tx.set(clRef, {
          storeId,
          customerId: custRef.id,
          customerName: custData.name || invData.customerName || "",
          invoiceId: invRef.id,
          invoiceNumber: invData.invoiceNumber || "",
          entryType: "SALES_RETURN_CREDIT",
          deltaCents: -creditApplied,
          balanceAfterCents: nextBal,
          paymentMethod: "CUSTOMER_CREDIT",
          reference: returnNumber,
          note: `Return credit ${returnNumber}: ${cleanReason}`.slice(0, 240),
          actorUid: uid,
          actorEmail: email || "",
          memberUids,
          createdAt: FieldValue.serverTimestamp(),
        });
      } else if ((cleanMethod === "CASH" || cleanMethod === "DIGITAL") && totalRefundCents > 0) {
        const cbRef = storeRef.collection("cashbook_entries").doc();
        tx.set(cbRef, {
          storeId,
          branchId: invData.branchId,
          branchName: invData.branchName || "",
          businessDate: toBusinessDate(),
          entryType: "SALES_RETURN_OUT",
          direction: "OUT",
          method: cleanMethod,
          amountCents: totalRefundCents,
          referenceId: srRef.id,
          referenceNumber: returnNumber,
          transactionReference: cleanRef,
          counterpartyName: invData.customerName || "Walk-in Customer",
          note: `Sales return ${returnNumber} (${invData.invoiceNumber})`.slice(0, 240),
          actorUid: uid,
          actorEmail: email || "",
          idempotencyKey: `cb_${cleanIdem}`,
          memberUids,
          createdAt: FieldValue.serverTimestamp(),
        });
        if (custRef && custSnap && custSnap.exists) {
          const custData = custSnap.data();
          const clRef = storeRef.collection("customer_ledger").doc();
          tx.set(clRef, {
            storeId,
            customerId: custRef.id,
            customerName: custData.name || "",
            invoiceId: invRef.id,
            invoiceNumber: invData.invoiceNumber || "",
            entryType: "SALES_RETURN_REFUND",
            deltaCents: 0,
            balanceAfterCents: toSafeInt(custData.outstandingBalanceCents, 0),
            paymentMethod: cleanMethod,
            reference: cleanRef,
            note: `Cash/Digital return refund ${returnNumber} (${totalRefundCents}c)`.slice(0, 240),
            actorUid: uid,
            actorEmail: email || "",
            memberUids,
            createdAt: FieldValue.serverTimestamp(),
          });
        }
      }

      const srPayload = {
        storeId,
        branchId: invData.branchId,
        branchName: invData.branchName || "",
        businessDate: toBusinessDate(),
        returnNumber,
        invoiceId: invRef.id,
        invoiceNumber: invData.invoiceNumber || "",
        customerId: invData.customerId || null,
        customerName: invData.customerName || "Walk-in Customer",
        refundMethod: cleanMethod,
        reference: cleanRef,
        lines: resolvedReturnLines,
        totalRefundCents,
        currencyCode: invData.currencyCode || storeData.currencyCode || "USD",
        reason: cleanReason.slice(0, 160),
        note: String(note || "").trim().slice(0, 240),
        actorUid: uid,
        actorEmail: email || "",
        idempotencyKey: cleanIdem,
        memberUids,
        createdAt: FieldValue.serverTimestamp(),
      };

      tx.set(seqRef, { next: seqNum + 1, updatedAt: FieldValue.serverTimestamp() }, { merge: true });
      tx.update(invRef, invUpdates);
      tx.set(srRef, srPayload);
      writeAuditLog(
        tx,
        storeRef,
        storeData,
        uid,
        email,
        "SALES_RETURN_CREATED",
        `${returnNumber} on ${invData.invoiceNumber}: refund=${totalRefundCents} (${cleanMethod})`
      );

      const res = { salesReturn: serializeSalesReturn(srRef.id, srPayload) };
      tx.set(idemRef, { cachedResult: res, createdAt: FieldValue.serverTimestamp() });
      return res;
    });
  }

  // 8. Purchase Returns
  async function createPurchaseReturn(uid, email, params) {
    const {
      storeId,
      purchaseOrderId,
      supplierInvoiceId,
      lines,
      refundMethod,
      reference,
      reason,
      note,
      idempotencyKey,
    } = params || {};

    const membership = await requireStoreMembership(storeId, uid, false);
    requireRole(membership, PURCHASING_ROLES, "purchase return");
    const { storeRef, storeData, memberUids } = membership;

    const cleanReason = String(reason || "").trim();
    const cleanMethod = String(refundMethod || "SUPPLIER_CREDIT").trim().toUpperCase();
    if (!purchaseOrderId || !Array.isArray(lines) || lines.length === 0 || !idempotencyKey || !cleanReason) {
      throw new HttpsError(
        "invalid-argument",
        "purchaseOrderId, lines, reason, and idempotencyKey are required."
      );
    }
    if (!VALID_PURCHASE_REFUND_METHODS.has(cleanMethod)) {
      throw new HttpsError("invalid-argument", `Invalid purchase return refund method '${refundMethod}'.`);
    }

    const cleanIdem = toFirestoreSafeId(idempotencyKey);
    const idemRef = storeRef.collection("finance_idempotency").doc(`pret_${cleanIdem}`);
    const poRef = storeRef.collection("purchase_orders").doc(purchaseOrderId);
    const seqRef = storeRef.collection("counters").doc("purchase_return_seq");
    const sinvRef = supplierInvoiceId ? storeRef.collection("supplier_invoices").doc(supplierInvoiceId) : null;

    return db.runTransaction(async (tx) => {
      const topReads = [tx.get(idemRef), tx.get(poRef), tx.get(seqRef)];
      if (sinvRef) topReads.push(tx.get(sinvRef));
      const [idemSnap, poSnap, seqSnap, sinvSnap] = await Promise.all(topReads);

      if (idemSnap.exists) return idemSnap.data().cachedResult;
      if (!poSnap.exists) throw new HttpsError("not-found", "Purchase order does not exist.");
      if (sinvRef && (!sinvSnap || !sinvSnap.exists)) {
        throw new HttpsError("not-found", "Linked supplier invoice does not exist.");
      }

      const poData = poSnap.data();
      const supRef = storeRef.collection("suppliers").doc(poData.supplierId);
      const poLines = Array.isArray(poData.lines) ? poData.lines : [];
      const reqByProd = new Map();
      for (const raw of lines) {
        const pid = String(raw?.productId || "").trim();
        const qty = toSafeInt(raw?.qtyScaled, 0);
        if (!pid || qty <= 0) {
          throw new HttpsError("invalid-argument", "Each purchase return line requires valid productId and positive quantity.");
        }
        reqByProd.set(pid, (reqByProd.get(pid) || 0) + qty);
      }

      const distinctPids = Array.from(reqByProd.keys()).sort();
      const balRefs = distinctPids.map((pid) =>
        storeRef.collection("inventory_balances").doc(balanceDocId(poData.branchId, pid))
      );
      const extraSnaps = await Promise.all([tx.get(supRef), ...balRefs.map((r) => tx.get(r))]);
      const supSnap = extraSnaps[0];
      const balSnaps = extraSnaps.slice(1);
      if (!supSnap.exists) throw new HttpsError("not-found", "Supplier record missing.");

      const supData = supSnap.data();
      const balByPid = new Map();
      distinctPids.forEach((pid, idx) => {
        balByPid.set(pid, {
          ref: balRefs[idx],
          data: balSnaps[idx].exists ? balSnaps[idx].data() : null,
        });
      });

      const poLineMap = new Map(poLines.map((l) => [l.productId, l]));
      for (const [pid, retQty] of reqByProd.entries()) {
        const poLine = poLineMap.get(pid);
        if (!poLine) {
          throw new HttpsError("failed-precondition", `Product '${pid}' is not part of PO ${poData.poNumber}.`);
        }
        const received = toSafeInt(poLine.receivedScaled, 0);
        const alreadyReturned = toSafeInt(poLine.returnedScaled, 0);
        if (alreadyReturned + retQty > received) {
          throw new HttpsError(
            "failed-precondition",
            `Return quantity exceeds received quantity for ${poLine.productName} on ${poData.poNumber}.`
          );
        }
        const balEntry = balByPid.get(pid);
        const onHand = balEntry?.data ? toSafeInt(balEntry.data.onHandScaled, 0) : 0;
        if (onHand < retQty) {
          throw new HttpsError(
            "failed-precondition",
            `Insufficient branch on-hand stock for purchase return of ${poLine.productName}.`
          );
        }
      }

      const seqNum = seqSnap.exists ? Math.max(1, toSafeInt(seqSnap.data().next, 1)) : 1;
      const returnNumber = formatPrefixedNumber("PR", poData.branchCode || "MAIN", seqNum);
      const prRef = storeRef.collection("purchase_returns").doc();

      const resolvedLines = [];
      let totalCreditCents = 0;

      for (const pid of distinctPids) {
        const retQty = reqByProd.get(pid);
        const poLine = poLineMap.get(pid);
        const unitCostCents = toSafeInt(poLine.unitCostCents, 0);
        const lineTotal = computeLineSubtotalCents(retQty, unitCostCents);
        totalCreditCents += lineTotal;

        const balEntry = balByPid.get(pid);
        const balData = balEntry.data;
        const oldOnHand = toSafeInt(balData.onHandScaled, 0);
        const newOnHand = oldOnHand - retQty;
        const wac = toSafeInt(balData.weightedAvgCostCents, unitCostCents);
        const oldVal = computeValuationCents(oldOnHand, wac);
        const newVal = computeValuationCents(newOnHand, wac);
        const uom = normalizeUom(balData.unitOfMeasure || poLine.unitOfMeasure || "UNIT");
        const reorderScaled = toSafeInt(balData.reorderPointScaled, 0);

        const movRef = storeRef.collection("inventory_movements").doc();
        tx.set(movRef, {
          storeId,
          branchId: poData.branchId,
          branchName: poData.branchName || "",
          productId: pid,
          sku: poLine.sku,
          productName: poLine.productName,
          unitOfMeasure: uom,
          type: "PURCHASE_RETURN",
          deltaScaled: -retQty,
          balanceBeforeScaled: oldOnHand,
          balanceAfterScaled: newOnHand,
          unitCostCents: wac,
          wacBeforeCents: wac,
          wacAfterCents: wac,
          totalValueDeltaCents: newVal - oldVal,
          currencyCode: storeData.currencyCode || "USD",
          referenceId: prRef.id,
          reason: `Purchase Return ${returnNumber} (${poData.poNumber})`,
          note: cleanReason.slice(0, 240),
          actorUid: uid,
          actorEmail: email || "",
          idempotencyKey: cleanIdem,
          memberUids,
          createdAt: FieldValue.serverTimestamp(),
        });

        tx.set(balEntry.ref, {
          ...balData,
          onHandScaled: newOnHand,
          valuationCents: newVal,
          isLowStock: isLowStockBalance(newOnHand, reorderScaled),
          version: toSafeInt(balData.version, 0) + 1,
          lastMovementId: movRef.id,
          updatedAt: FieldValue.serverTimestamp(),
        });

        resolvedLines.push({
          productId: pid,
          sku: poLine.sku,
          productName: poLine.productName,
          unitOfMeasure: uom,
          qtyScaled: retQty,
          unitCostCents,
          lineTotalCents: lineTotal,
        });
      }

      const updatedPoLines = poLines.map((l) => {
        const ret = reqByProd.get(l.productId);
        return ret ? { ...l, returnedScaled: toSafeInt(l.returnedScaled, 0) + ret } : l;
      });
      tx.update(poRef, { lines: updatedPoLines, updatedAt: FieldValue.serverTimestamp() });

      const cleanRef = String(reference || returnNumber).trim().slice(0, 80);
      if (cleanMethod === "SUPPLIER_CREDIT") {
        const oldPayable = toSafeInt(supData.payableBalanceCents, 0);
        const appliedDebit = Math.min(oldPayable, totalCreditCents);
        const newPayable = oldPayable - appliedDebit;
        if (sinvRef && sinvSnap && appliedDebit > 0) {
          const sData = sinvSnap.data();
          const oldDue = toSafeInt(sData.dueCents, 0);
          const reduce = Math.min(oldDue, appliedDebit);
          const nextDue = oldDue - reduce;
          tx.update(sinvRef, {
            dueCents: nextDue,
            status: nextDue === 0 ? "PAID" : (toSafeInt(sData.paidCents, 0) > 0 ? "PARTIAL" : "OPEN"),
            updatedAt: FieldValue.serverTimestamp(),
          });
        }
        tx.update(supRef, {
          payableBalanceCents: newPayable,
          updatedAt: FieldValue.serverTimestamp(),
        });
        const ledRef = storeRef.collection("supplier_ledger").doc();
        tx.set(ledRef, {
          storeId,
          supplierId: poData.supplierId,
          supplierName: supData.name || poData.supplierName || "",
          referenceId: prRef.id,
          referenceNumber: returnNumber,
          entryType: "PURCHASE_RETURN_DEBIT",
          deltaCents: -appliedDebit,
          balanceAfterCents: newPayable,
          paymentMethod: "SUPPLIER_CREDIT",
          reference: cleanRef,
          note: `Purchase return ${returnNumber} (${poData.poNumber}): ${cleanReason}`.slice(0, 240),
          actorUid: uid,
          actorEmail: email || "",
          memberUids,
          createdAt: FieldValue.serverTimestamp(),
        });
      } else {
        const cbRef = storeRef.collection("cashbook_entries").doc();
        tx.set(cbRef, {
          storeId,
          branchId: poData.branchId,
          branchName: poData.branchName || "",
          businessDate: toBusinessDate(),
          entryType: "PURCHASE_RETURN_IN",
          direction: "IN",
          method: normalizeMethod(cleanMethod),
          amountCents: totalCreditCents,
          referenceId: prRef.id,
          referenceNumber: returnNumber,
          transactionReference: cleanRef,
          counterpartyName: supData.name || poData.supplierName || "",
          note: `Supplier refund ${returnNumber} (${poData.poNumber})`.slice(0, 240),
          actorUid: uid,
          actorEmail: email || "",
          idempotencyKey: `cb_${cleanIdem}`,
          memberUids,
          createdAt: FieldValue.serverTimestamp(),
        });
      }

      const prPayload = {
        storeId,
        branchId: poData.branchId,
        branchName: poData.branchName || "",
        returnNumber,
        supplierId: poData.supplierId,
        supplierName: supData.name || poData.supplierName || "",
        purchaseOrderId: poRef.id,
        poNumber: poData.poNumber || "",
        supplierInvoiceId: sinvRef ? sinvRef.id : null,
        refundMethod: cleanMethod,
        reference: cleanRef,
        lines: resolvedLines,
        totalCreditCents,
        currencyCode: storeData.currencyCode || "USD",
        reason: cleanReason.slice(0, 160),
        note: String(note || "").trim().slice(0, 240),
        actorUid: uid,
        actorEmail: email || "",
        idempotencyKey: cleanIdem,
        memberUids,
        createdAt: FieldValue.serverTimestamp(),
      };

      tx.set(seqRef, { next: seqNum + 1, updatedAt: FieldValue.serverTimestamp() }, { merge: true });
      tx.set(prRef, prPayload);
      writeAuditLog(
        tx,
        storeRef,
        storeData,
        uid,
        email,
        "PURCHASE_RETURN_CREATED",
        `${returnNumber} on ${poData.poNumber}: credit=${totalCreditCents} (${cleanMethod})`
      );

      const res = { purchaseReturn: serializePurchaseReturn(prRef.id, prPayload) };
      tx.set(idemRef, { cachedResult: res, createdAt: FieldValue.serverTimestamp() });
      return res;
    });
  }

  // 9. Expenses + Immutable Cashbook Entry
  async function recordExpense(uid, email, params) {
    const {
      storeId,
      branchId,
      category,
      vendorName,
      description,
      amountCents,
      paymentMethod,
      reference,
      idempotencyKey,
    } = params || {};

    const membership = await requireStoreMembership(storeId, uid, false);
    requireRole(membership, FINANCE_OPS_ROLES, "expense");
    const { storeRef, storeData, memberUids } = membership;

    const cleanAmount = toSafeInt(amountCents, 0);
    const cleanDesc = String(description || "").trim();
    const cleanVendor = String(vendorName || "").trim();
    const cleanCat = String(category || "OTHER").trim().toUpperCase();
    const cleanMethod = normalizeMethod(paymentMethod);
    const cleanRef = String(reference || "").trim().slice(0, 80);

    if (!branchId || cleanAmount <= 0 || !cleanDesc || !idempotencyKey) {
      throw new HttpsError(
        "invalid-argument",
        "branchId, positive amountCents, description, and idempotencyKey are required."
      );
    }
    if (!VALID_EXPENSE_CATEGORIES.has(cleanCat)) {
      throw new HttpsError("invalid-argument", `Invalid expense category '${category}'.`);
    }
    if (cleanMethod === "DIGITAL" && !cleanRef) {
      throw new HttpsError("invalid-argument", "Transaction reference is required for digital expenses.");
    }

    const cleanIdem = toFirestoreSafeId(idempotencyKey);
    const idemRef = storeRef.collection("finance_idempotency").doc(`exp_${cleanIdem}`);
    const branchRef = storeRef.collection("branches").doc(branchId);
    const seqRef = storeRef.collection("counters").doc("expense_seq");

    return db.runTransaction(async (tx) => {
      const [idemSnap, branchSnap, seqSnap] = await Promise.all([
        tx.get(idemRef),
        tx.get(branchRef),
        tx.get(seqRef),
      ]);
      if (idemSnap.exists) return idemSnap.data().cachedResult;
      if (!branchSnap.exists) throw new HttpsError("not-found", "Branch does not exist.");

      const branchData = branchSnap.data();
      const seqNum = seqSnap.exists ? Math.max(1, toSafeInt(seqSnap.data().next, 1)) : 1;
      const expenseNumber = formatPrefixedNumber("EXP", branchData.code, seqNum);
      const expRef = storeRef.collection("expenses").doc();
      const cbRef = storeRef.collection("cashbook_entries").doc();
      const effectiveRef = cleanRef || expenseNumber;
      const businessDate = toBusinessDate();

      const expPayload = {
        storeId,
        branchId,
        branchName: branchData.name || "",
        businessDate,
        expenseNumber,
        category: cleanCat,
        vendorName: cleanVendor.slice(0, 80),
        description: cleanDesc.slice(0, 200),
        amountCents: cleanAmount,
        paymentMethod: cleanMethod,
        reference: effectiveRef,
        currencyCode: storeData.currencyCode || "USD",
        actorUid: uid,
        actorEmail: email || "",
        idempotencyKey: cleanIdem,
        memberUids,
        createdAt: FieldValue.serverTimestamp(),
      };

      const cbPayload = {
        storeId,
        branchId,
        branchName: branchData.name || "",
        businessDate,
        entryType: "EXPENSE_OUT",
        direction: "OUT",
        method: cleanMethod,
        amountCents: cleanAmount,
        referenceId: expRef.id,
        referenceNumber: expenseNumber,
        transactionReference: effectiveRef,
        counterpartyName: cleanVendor || cleanCat,
        note: cleanDesc.slice(0, 200),
        actorUid: uid,
        actorEmail: email || "",
        idempotencyKey: `cb_${cleanIdem}`,
        memberUids,
        createdAt: FieldValue.serverTimestamp(),
      };

      tx.set(seqRef, { next: seqNum + 1, updatedAt: FieldValue.serverTimestamp() }, { merge: true });
      tx.set(expRef, expPayload);
      tx.set(cbRef, cbPayload);
      writeAuditLog(
        tx,
        storeRef,
        storeData,
        uid,
        email,
        "EXPENSE_RECORDED",
        `${expenseNumber} [${cleanCat}] ${cleanAmount}c (${cleanMethod})`
      );

      const res = {
        expense: serializeExpense(expRef.id, expPayload),
        cashbookEntry: serializeCashbookEntry(cbRef.id, cbPayload),
      };
      tx.set(idemRef, { cachedResult: res, createdAt: FieldValue.serverTimestamp() });
      return res;
    });
  }

  // 10. Cashbook Drawer Adjustments (Opening Float, Cash In Deposit, Cash Out Drop)
  async function recordCashbookAdjustment(uid, email, params) {
    const {
      storeId,
      branchId,
      entryType,
      method,
      amountCents,
      transactionReference,
      counterpartyName,
      note,
      businessDate,
      idempotencyKey,
    } = params || {};

    const membership = await requireStoreMembership(storeId, uid, false);
    requireRole(membership, FINANCE_OPS_ROLES, "cashbook");
    const { storeRef, storeData, memberUids } = membership;

    const cleanType = String(entryType || "OPENING_FLOAT").trim().toUpperCase();
    const cleanAmount = toSafeInt(amountCents, 0);
    const cleanRef = String(transactionReference || "").trim().slice(0, 80);
    if (!branchId || cleanAmount <= 0 || !idempotencyKey || !VALID_ADJUSTMENT_TYPES.has(cleanType)) {
      throw new HttpsError(
        "invalid-argument",
        "branchId, valid adjustment entryType, positive amountCents, and idempotencyKey are required."
      );
    }

    const cleanMethod = normalizeMethod(method || "CASH");
    const direction = cleanType === "CASH_OUT" ? "OUT" : "IN";
    const cleanDate = toBusinessDate(businessDate);
    const cleanIdem = toFirestoreSafeId(idempotencyKey);
    const idemRef = storeRef.collection("finance_idempotency").doc(`cb_${cleanIdem}`);
    const branchRef = storeRef.collection("branches").doc(branchId);

    return db.runTransaction(async (tx) => {
      const [idemSnap, branchSnap] = await Promise.all([tx.get(idemRef), tx.get(branchRef)]);
      if (idemSnap.exists) return idemSnap.data().cachedResult;
      if (!branchSnap.exists) throw new HttpsError("not-found", "Branch does not exist.");

      const branchData = branchSnap.data();
      const cbRef = storeRef.collection("cashbook_entries").doc();
      const payload = {
        storeId,
        branchId,
        branchName: branchData.name || "",
        businessDate: cleanDate,
        entryType: cleanType,
        direction,
        method: cleanMethod,
        amountCents: cleanAmount,
        referenceId: cbRef.id,
        referenceNumber: cleanRef || `${cleanType}-${cleanDate}`,
        transactionReference: cleanRef || `${cleanType}-${cleanDate}`,
        counterpartyName: String(counterpartyName || branchData.name || "").trim().slice(0, 80),
        note: String(note || "").trim().slice(0, 240),
        actorUid: uid,
        actorEmail: email || "",
        idempotencyKey: cleanIdem,
        memberUids,
        createdAt: FieldValue.serverTimestamp(),
      };
      tx.set(cbRef, payload);
      writeAuditLog(
        tx,
        storeRef,
        storeData,
        uid,
        email,
        "CASHBOOK_ADJUSTMENT",
        `${cleanType} ${direction} ${cleanAmount}c @ ${branchData.code}`
      );
      const res = { cashbookEntry: serializeCashbookEntry(cbRef.id, payload) };
      tx.set(idemRef, { cachedResult: res, createdAt: FieldValue.serverTimestamp() });
      return res;
    });
  }

  // 11. Daily Closing (Expected Cash vs Counted Variance, Server-Aggregated per Branch + BusinessDate)
  async function closeDailyRegister(uid, email, params) {
    const {
      storeId,
      branchId,
      businessDate,
      openingCashCents,
      countedCashCents,
      note,
      idempotencyKey,
    } = params || {};

    const membership = await requireStoreMembership(storeId, uid, false);
    requireRole(membership, FINANCE_OPS_ROLES, "daily closing");
    const { storeRef, storeData, memberUids } = membership;

    if (!branchId || !/^\d{4}-\d{2}-\d{2}$/.test(String(businessDate || "").trim()) || !idempotencyKey) {
      throw new HttpsError(
        "invalid-argument",
        "branchId, businessDate (YYYY-MM-DD), and idempotencyKey are required."
      );
    }

    const cleanDate = String(businessDate).trim();
    const cleanOpeningInput = Math.max(0, toSafeInt(openingCashCents, 0));
    const cleanCounted = Math.max(0, toSafeInt(countedCashCents, 0));
    const cleanIdem = toFirestoreSafeId(idempotencyKey);
    const idemRef = storeRef.collection("finance_idempotency").doc(`close_${cleanIdem}`);
    const closingDocId = `${toFirestoreSafeId(branchId)}_${cleanDate.replace(/-/g, "")}`.slice(0, 128);
    const closingRef = storeRef.collection("daily_closings").doc(closingDocId);
    const branchRef = storeRef.collection("branches").doc(branchId);

    const [cbPre, invPre, srPre, expPre, spayPre] = await Promise.all([
      storeRef.collection("cashbook_entries").where("branchId", "==", branchId).get(),
      storeRef.collection("invoices").where("branchId", "==", branchId).get(),
      storeRef.collection("sales_returns").where("branchId", "==", branchId).get(),
      storeRef.collection("expenses").where("branchId", "==", branchId).get(),
      storeRef.collection("supplier_payments").where("branchId", "==", branchId).get(),
    ]);

    const cbRefs = cbPre.docs.map((d) => d.ref);
    const invRefs = invPre.docs.map((d) => d.ref);
    const srRefs = srPre.docs.map((d) => d.ref);
    const expRefs = expPre.docs.map((d) => d.ref);
    const spayRefs = spayPre.docs.map((d) => d.ref);

    return db.runTransaction(async (tx) => {
      const snaps = await Promise.all([
        tx.get(idemRef),
        tx.get(closingRef),
        tx.get(branchRef),
        ...cbRefs.map((r) => tx.get(r)),
        ...invRefs.map((r) => tx.get(r)),
        ...srRefs.map((r) => tx.get(r)),
        ...expRefs.map((r) => tx.get(r)),
        ...spayRefs.map((r) => tx.get(r)),
      ]);
      let sCursor = 0;
      const idemSnap = snaps[sCursor++];
      const existingClosingSnap = snaps[sCursor++];
      const branchSnap = snaps[sCursor++];
      const cbDocs = cbRefs.map(() => snaps[sCursor++]).filter((d) => d.exists);
      const invDocs = invRefs.map(() => snaps[sCursor++]).filter((d) => d.exists);
      const srDocs = srRefs.map(() => snaps[sCursor++]).filter((d) => d.exists);
      const expDocs = expRefs.map(() => snaps[sCursor++]).filter((d) => d.exists);
      const spayDocs = spayRefs.map(() => snaps[sCursor++]).filter((d) => d.exists);

      if (idemSnap.exists) return idemSnap.data().cachedResult;
      if (existingClosingSnap.exists) {
        throw new HttpsError(
          "failed-precondition",
          `Daily closing for branch on ${cleanDate} is already finalized.`
        );
      }
      if (!branchSnap.exists) throw new HttpsError("not-found", "Branch does not exist.");

      const branchData = branchSnap.data();
      let recordedOpeningFloat = 0;
      let cashInCents = 0;
      let cashOutCents = 0;
      let digitalInCents = 0;
      let digitalOutCents = 0;
      let customerCollectionsCents = 0;
      let entryCount = 0;

      for (const doc of cbDocs) {
        const d = doc.data();
        const entryDate = d.businessDate || toBusinessDate(d.createdAt);
        if (entryDate !== cleanDate) continue;
        entryCount += 1;
        const amt = toSafeInt(d.amountCents, 0);
        const method = normalizeMethod(d.method);
        const dir = String(d.direction || "IN").toUpperCase();

        if (d.entryType === "OPENING_FLOAT" && method === "CASH") {
          recordedOpeningFloat += amt;
          continue;
        }
        if (d.entryType === "CUSTOMER_PAYMENT_IN") {
          customerCollectionsCents += amt;
        }
        if (method === "CASH") {
          if (dir === "OUT") cashOutCents += amt;
          else cashInCents += amt;
        } else {
          if (dir === "OUT") digitalOutCents += amt;
          else digitalInCents += amt;
        }
      }

      let grossSalesCents = 0;
      for (const doc of invDocs) {
        const d = doc.data();
        if ((d.businessDate || toBusinessDate(d.createdAt)) === cleanDate) {
          grossSalesCents += toSafeInt(d.totalCents, 0);
        }
      }

      let salesReturnsCents = 0;
      for (const doc of srDocs) {
        const d = doc.data();
        if ((d.businessDate || toBusinessDate(d.createdAt)) === cleanDate) {
          salesReturnsCents += toSafeInt(d.totalRefundCents, 0);
        }
      }

      let expensesCents = 0;
      for (const doc of expDocs) {
        const d = doc.data();
        if ((d.businessDate || toBusinessDate(d.createdAt)) === cleanDate) {
          expensesCents += toSafeInt(d.amountCents, 0);
        }
      }

      let supplierPaymentsCents = 0;
      for (const doc of spayDocs) {
        const d = doc.data();
        if ((d.businessDate || toBusinessDate(d.createdAt)) === cleanDate) {
          supplierPaymentsCents += toSafeInt(d.amountCents, 0);
        }
      }

      const effectiveOpeningCash = recordedOpeningFloat > 0 ? recordedOpeningFloat : cleanOpeningInput;
      const expectedCashCents = effectiveOpeningCash + cashInCents - cashOutCents;
      const varianceCents = cleanCounted - expectedCashCents;
      const closingNumber = formatClosingNumber(branchData.code, cleanDate);

      const payload = {
        storeId,
        branchId,
        branchName: branchData.name || "",
        branchCode: branchData.code || "",
        closingNumber,
        businessDate: cleanDate,
        openingCashCents: effectiveOpeningCash,
        cashInCents,
        cashOutCents,
        expectedCashCents,
        countedCashCents: cleanCounted,
        varianceCents,
        digitalInCents,
        digitalOutCents,
        grossSalesCents,
        salesReturnsCents,
        expensesCents,
        supplierPaymentsCents,
        customerCollectionsCents,
        entryCount,
        currencyCode: storeData.currencyCode || "USD",
        note: String(note || "").trim().slice(0, 240),
        closedByUid: uid,
        closedByEmail: email || "",
        idempotencyKey: cleanIdem,
        memberUids,
        createdAt: FieldValue.serverTimestamp(),
      };

      tx.set(closingRef, payload);
      writeAuditLog(
        tx,
        storeRef,
        storeData,
        uid,
        email,
        "DAILY_CLOSING",
        `${closingNumber}: expected=${expectedCashCents} counted=${cleanCounted} var=${varianceCents}`
      );

      const res = { dailyClosing: serializeDailyClosing(closingRef.id, payload) };
      tx.set(idemRef, { cachedResult: res, createdAt: FieldValue.serverTimestamp() });
      return res;
    });
  }

  return {
    upsertSupplier,
    createPurchaseOrder,
    receivePurchaseOrder,
    cancelPurchaseOrder,
    createSupplierInvoice,
    recordSupplierPayment,
    createSalesReturn,
    createPurchaseReturn,
    recordExpense,
    recordCashbookAdjustment,
    closeDailyRegister,
  };
}

module.exports = {
  PURCHASING_ROLES,
  FINANCE_ADMIN_ROLES,
  FINANCE_OPS_ROLES,
  toBusinessDate,
  createFinanceService,
};
