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
  isLowStockBalance,
  balanceDocId,
} = require("./inventory_helpers");

const POS_OPERATOR_ROLES = new Set(["OWNER", "MANAGER", "CASHIER"]);
const VALID_TIERS = new Set(["RETAIL", "WHOLESALE"]);
const VALID_METHODS = new Set(["CASH", "DIGITAL"]);

function toSafeInt(value, fallback = 0) {
  const num = Number(value);
  if (!Number.isFinite(num)) return fallback;
  return Math.trunc(num);
}

function normalizeTier(raw) {
  const clean = String(raw || "RETAIL").trim().toUpperCase();
  return VALID_TIERS.has(clean) ? clean : "RETAIL";
}

function normalizeMethod(raw) {
  const clean = String(raw || "CASH").trim().toUpperCase();
  if (clean === "DIGITAL" || clean === "CARD" || clean === "QR" || clean === "BANK_TRANSFER") {
    return "DIGITAL";
  }
  return VALID_METHODS.has(clean) ? clean : "CASH";
}

function serializeTimestampMs(ts) {
  if (!ts) return Date.now();
  if (typeof ts === "number") return ts;
  if (typeof ts.toMillis === "function") return ts.toMillis();
  return Date.now();
}

function todayBusinessDate() {
  return new Date().toISOString().slice(0, 10);
}

function resolveTierUnitPriceCents(productData, tier) {
  const normTier = normalizeTier(tier);
  const retail = Math.max(0, toSafeInt(productData?.unitPriceCents, 0));
  const wholesale = Math.max(0, toSafeInt(productData?.wholesalePriceCents, 0));
  if (normTier === "WHOLESALE" && wholesale > 0) {
    return wholesale;
  }
  return retail;
}

function computeLineSubtotalCents(qtyScaled, unitPriceCents) {
  const qtyBig = BigInt(Math.max(0, toSafeInt(qtyScaled, 0)));
  const priceBig = BigInt(Math.max(0, toSafeInt(unitPriceCents, 0)));
  if (qtyBig <= 0n || priceBig <= 0n) return 0;
  return Number((qtyBig * priceBig + QTY_SCALE / 2n) / QTY_SCALE);
}

function formatInvoiceNumber(branchCode, sequenceNumber) {
  const cleanCode = String(branchCode || "MAIN")
    .trim()
    .toUpperCase()
    .replace(/[^A-Z0-9_\-]/g, "")
    .slice(0, 8) || "MAIN";
  const seq = Math.max(1, toSafeInt(sequenceNumber, 1));
  return `INV-${cleanCode}-${String(seq).padStart(6, "0")}`;
}

function computeSaleTotals(lines, orderDiscountCents, taxCents, payments) {
  let subtotalCents = 0;
  let lineDiscountsCents = 0;
  for (const line of lines) {
    const sub = computeLineSubtotalCents(line.qtyScaled, line.unitPriceCents);
    const clampedDisc = Math.max(0, Math.min(toSafeInt(line.lineDiscountCents, 0), sub));
    subtotalCents += sub;
    lineDiscountsCents += clampedDisc;
  }
  const afterLineDiscounts = Math.max(0, subtotalCents - lineDiscountsCents);
  const clampedOrderDiscount = Math.max(0, Math.min(toSafeInt(orderDiscountCents, 0), afterLineDiscounts));
  const safeTax = Math.max(0, toSafeInt(taxCents, 0));
  const totalCents = Math.max(0, afterLineDiscounts - clampedOrderDiscount + safeTax);

  const normalizedPayments = (Array.isArray(payments) ? payments : [])
    .map((p) => ({
      method: normalizeMethod(p?.method),
      amountCents: Math.max(0, toSafeInt(p?.amountCents, 0)),
      reference: String(p?.reference || "").trim().slice(0, 80),
    }))
    .filter((p) => p.amountCents > 0);

  const tenderedCents = normalizedPayments.reduce((acc, p) => acc + p.amountCents, 0);
  const paidCents = Math.min(tenderedCents, totalCents);
  const dueCents = Math.max(0, totalCents - paidCents);
  const changeCents = Math.max(0, tenderedCents - totalCents);

  let paymentStatus = "PAID";
  if (dueCents > 0) {
    paymentStatus = paidCents > 0 ? "PARTIAL" : "CREDIT";
  }

  return {
    subtotalCents,
    lineDiscountsCents,
    orderDiscountCents: clampedOrderDiscount,
    discountCents: lineDiscountsCents + clampedOrderDiscount,
    taxCents: safeTax,
    totalCents,
    tenderedCents,
    paidCents,
    dueCents,
    changeCents,
    paymentStatus,
    normalizedPayments,
  };
}

function serializeCustomer(id, data) {
  return {
    id,
    storeId: data.storeId || "",
    name: data.name || "",
    phone: data.phone || "",
    email: data.email || "",
    address: data.address || "",
    defaultPricingTier: normalizeTier(data.defaultPricingTier),
    creditLimitCents: toSafeInt(data.creditLimitCents, 0),
    outstandingBalanceCents: toSafeInt(data.outstandingBalanceCents, 0),
    totalSpentCents: toSafeInt(data.totalSpentCents, 0),
    notes: data.notes || "",
    isActive: data.isActive !== false,
    memberUids: Array.isArray(data.memberUids) ? data.memberUids : [],
    createdAtEpochMs: serializeTimestampMs(data.createdAt),
    updatedAtEpochMs: serializeTimestampMs(data.updatedAt),
  };
}

function serializeInvoice(id, data) {
  return {
    id,
    storeId: data.storeId || "",
    branchId: data.branchId || "",
    branchName: data.branchName || "",
    branchCode: data.branchCode || "",
    invoiceNumber: data.invoiceNumber || "",
    sequenceNumber: toSafeInt(data.sequenceNumber, 0),
    customerId: data.customerId || null,
    customerName: data.customerName || "Walk-in Customer",
    customerPhone: data.customerPhone || "",
    pricingTier: normalizeTier(data.pricingTier),
    lineItems: Array.isArray(data.lineItems) ? data.lineItems : [],
    subtotalCents: toSafeInt(data.subtotalCents, 0),
    discountCents: toSafeInt(data.discountCents, 0),
    taxCents: toSafeInt(data.taxCents, 0),
    totalCents: toSafeInt(data.totalCents, 0),
    paidCents: toSafeInt(data.paidCents, 0),
    dueCents: toSafeInt(data.dueCents, 0),
    changeCents: toSafeInt(data.changeCents, 0),
    currencyCode: data.currencyCode || "USD",
    paymentStatus: data.paymentStatus || "PAID",
    payments: Array.isArray(data.payments) ? data.payments : [],
    returnedQtyByProduct: data.returnedQtyByProduct && typeof data.returnedQtyByProduct === "object"
      ? data.returnedQtyByProduct
      : {},
    returnedTotalCents: toSafeInt(data.returnedTotalCents, 0),
    note: data.note || "",
    cashierUid: data.cashierUid || "",
    cashierEmail: data.cashierEmail || "",
    idempotencyKey: data.idempotencyKey || "",
    memberUids: Array.isArray(data.memberUids) ? data.memberUids : [],
    createdAtEpochMs: serializeTimestampMs(data.createdAt),
    updatedAtEpochMs: serializeTimestampMs(data.updatedAt),
  };
}

function serializeLedgerEntry(id, data) {
  return {
    id,
    storeId: data.storeId || "",
    customerId: data.customerId || "",
    customerName: data.customerName || "",
    invoiceId: data.invoiceId || "",
    invoiceNumber: data.invoiceNumber || "",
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

function createPosService(db, FieldValue, requireStoreMembership) {
  function requirePosRole(membership) {
    const role = membership.effectiveRole || "VIEWER";
    if (!POS_OPERATOR_ROLES.has(role)) {
      throw new HttpsError(
        "permission-denied",
        `Role ${role} is not permitted to perform POS operations.`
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

  async function upsertCustomer(uid, email, params) {
    const {
      storeId,
      customerId,
      name,
      phone,
      email: custEmail,
      address,
      defaultPricingTier,
      creditLimitCents,
      notes,
      isActive,
    } = params || {};

    const membership = await requireStoreMembership(storeId, uid, false);
    requirePosRole(membership);
    const { storeRef, storeData, memberUids } = membership;

    const cleanName = String(name || "").trim();
    const cleanPhone = String(phone || "").trim();
    const cleanCustEmail = String(custEmail || "").trim();
    const cleanAddress = String(address || "").trim();
    const cleanNotes = String(notes || "").trim();
    const cleanLimit = toSafeInt(creditLimitCents, 0);
    const tier = normalizeTier(defaultPricingTier);

    if (cleanName.length < 2 || cleanName.length > 100) {
      throw new HttpsError("invalid-argument", "Customer name must be 2–100 characters.");
    }
    if (cleanPhone.length > 32) {
      throw new HttpsError("invalid-argument", "Phone number must be 32 characters or fewer.");
    }
    if (cleanCustEmail && !/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(cleanCustEmail)) {
      throw new HttpsError("invalid-argument", "Enter a valid customer email address.");
    }
    if (cleanLimit < 0) {
      throw new HttpsError("invalid-argument", "Credit limit cannot be negative.");
    }

    const targetId = customerId ? String(customerId) : db.collection("_ids").doc().id;
    const custRef = storeRef.collection("customers").doc(targetId);

    const saved = await db.runTransaction(async (tx) => {
      const existingSnap = await tx.get(custRef);
      const existing = existingSnap.exists ? existingSnap.data() : null;

      const payload = {
        storeId,
        name: cleanName,
        phone: cleanPhone,
        email: cleanCustEmail,
        address: cleanAddress,
        defaultPricingTier: tier,
        creditLimitCents: cleanLimit,
        outstandingBalanceCents: existing ? toSafeInt(existing.outstandingBalanceCents, 0) : 0,
        totalSpentCents: existing ? toSafeInt(existing.totalSpentCents, 0) : 0,
        notes: cleanNotes.slice(0, 300),
        isActive: isActive !== false,
        memberUids,
        createdAt: existing?.createdAt || FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      };
      tx.set(custRef, payload);
      writeAuditLog(
        tx,
        storeRef,
        storeData,
        uid,
        email,
        existing ? "CUSTOMER_UPDATED" : "CUSTOMER_CREATED",
        `${cleanName} (${tier})`
      );
      return payload;
    });

    return { customer: serializeCustomer(targetId, saved) };
  }

  async function createSale(uid, email, params) {
    const {
      storeId,
      branchId,
      customerId,
      pricingTier,
      lines,
      orderDiscountCents,
      taxCents,
      payments,
      allowCredit,
      note,
      idempotencyKey,
    } = params || {};

    const membership = await requireStoreMembership(storeId, uid, false);
    requirePosRole(membership);
    const { storeRef, storeData, memberUids } = membership;

    if (!branchId || typeof branchId !== "string") {
      throw new HttpsError("invalid-argument", "branchId is required.");
    }
    if (!Array.isArray(lines) || lines.length === 0) {
      throw new HttpsError("invalid-argument", "Sale must contain at least one line item.");
    }
    if (!idempotencyKey || typeof idempotencyKey !== "string") {
      throw new HttpsError("invalid-argument", "idempotencyKey is required.");
    }

    const cleanIdem = toFirestoreSafeId(idempotencyKey);
    const idemRef = storeRef.collection("sale_idempotency").doc(`sale_${cleanIdem}`);
    const branchRef = storeRef.collection("branches").doc(branchId);
    const seqRef = storeRef.collection("counters").doc("invoice_seq");
    const custRef = customerId ? storeRef.collection("customers").doc(String(customerId)) : null;

    // Aggregate distinct product IDs in deterministic sorted order to keep transaction reads canonical
    const productIds = Array.from(
      new Set(lines.map((l) => String(l?.productId || "").trim()).filter(Boolean))
    ).sort();
    if (productIds.length === 0) {
      throw new HttpsError("invalid-argument", "Each sale line must specify a valid productId.");
    }

    const invoiceResult = await db.runTransaction(async (tx) => {
      const readPromises = [tx.get(idemRef), tx.get(branchRef), tx.get(seqRef)];
      if (custRef) readPromises.push(tx.get(custRef));
      const prodRefs = productIds.map((pid) => storeRef.collection("products").doc(pid));
      const balRefs = productIds.map((pid) =>
        storeRef.collection("inventory_balances").doc(balanceDocId(branchId, pid))
      );
      prodRefs.forEach((r) => readPromises.push(tx.get(r)));
      balRefs.forEach((r) => readPromises.push(tx.get(r)));

      const snaps = await Promise.all(readPromises);
      let cursor = 0;
      const idemSnap = snaps[cursor++];
      const branchSnap = snaps[cursor++];
      const seqSnap = snaps[cursor++];
      const custSnap = custRef ? snaps[cursor++] : null;
      const prodSnaps = productIds.map(() => snaps[cursor++]);
      const balSnaps = productIds.map(() => snaps[cursor++]);

      // Idempotency replay protection
      if (idemSnap.exists) {
        return idemSnap.data().cachedResult;
      }

      if (!branchSnap.exists) {
        throw new HttpsError("not-found", "Selected branch does not exist.");
      }
      const branchData = { id: branchSnap.id, ...branchSnap.data() };
      if (branchData.isActive === false) {
        throw new HttpsError("failed-precondition", "Selected branch is inactive.");
      }

      let custData = null;
      if (custRef) {
        if (!custSnap.exists) {
          throw new HttpsError("not-found", "Selected customer does not exist.");
        }
        custData = custSnap.data();
        if (custData.isActive === false) {
          throw new HttpsError("failed-precondition", "Selected customer is inactive.");
        }
      }

      const prodMap = new Map();
      const balMap = new Map();
      for (let i = 0; i < productIds.length; i++) {
        const pid = productIds[i];
        const pSnap = prodSnaps[i];
        const bSnap = balSnaps[i];
        if (!pSnap.exists) {
          throw new HttpsError("not-found", `Product '${pid}' does not exist.`);
        }
        const pData = pSnap.data();
        if (pData.isActive === false) {
          throw new HttpsError("failed-precondition", `Product '${pData.name || pid}' is inactive.`);
        }
        if (!bSnap.exists) {
          throw new HttpsError(
            "failed-precondition",
            `No stock balance for '${pData.name || pData.sku}' in ${branchData.name}.`
          );
        }
        prodMap.set(pid, pData);
        balMap.set(pid, bSnap.data());
      }

      // Consolidate line quantities per product and compute server-authoritative line items
      const totalQtyByProduct = new Map();
      const resolvedLines = [];
      const defaultTier = normalizeTier(pricingTier || custData?.defaultPricingTier || "RETAIL");

      for (const rawLine of lines) {
        const pid = String(rawLine?.productId || "").trim();
        const prodData = prodMap.get(pid);
        const balData = balMap.get(pid);
        if (!prodData || !balData) {
          throw new HttpsError("invalid-argument", "Invalid product in sale lines.");
        }
        const qtyScaled = toSafeInt(rawLine?.qtyScaled, 0);
        if (qtyScaled <= 0) {
          throw new HttpsError("invalid-argument", `Quantity for ${prodData.sku} must be greater than zero.`);
        }
        const lineTier = normalizeTier(rawLine?.pricingTier || defaultTier);
        const authoritativePrice = resolveTierUnitPriceCents(prodData, lineTier);
        const lineSubtotal = computeLineSubtotalCents(qtyScaled, authoritativePrice);
        const lineDiscount = Math.max(0, Math.min(toSafeInt(rawLine?.lineDiscountCents, 0), lineSubtotal));
        const lineTotal = lineSubtotal - lineDiscount;
        const unitCostCents = toSafeInt(balData.weightedAvgCostCents, prodData.costPriceCents || 0);

        totalQtyByProduct.set(pid, (totalQtyByProduct.get(pid) || 0) + qtyScaled);
        resolvedLines.push({
          productId: pid,
          sku: prodData.sku || "",
          productName: prodData.name || "",
          unitOfMeasure: normalizeUom(balData.unitOfMeasure || "UNIT"),
          pricingTier: lineTier,
          qtyScaled,
          unitPriceCents: authoritativePrice,
          lineDiscountCents: lineDiscount,
          lineSubtotalCents: lineSubtotal,
          lineTotalCents: lineTotal,
          unitCostCents,
        });
      }

      // Verify atomic stock availability for every distinct product
      for (const [pid, requiredQty] of totalQtyByProduct.entries()) {
        const balData = balMap.get(pid);
        const prodData = prodMap.get(pid);
        const onHand = toSafeInt(balData.onHandScaled, 0);
        if (onHand < requiredQty) {
          throw new HttpsError(
            "failed-precondition",
            `Insufficient stock for ${prodData.name} (${prodData.sku}) in ${branchData.name}. On hand: ${(onHand / 10000).toFixed(4)}, requested: ${(requiredQty / 10000).toFixed(4)}.`
          );
        }
      }

      const totals = computeSaleTotals(resolvedLines, orderDiscountCents, taxCents, payments);
      const creditRequested = totals.dueCents > 0;
      if (creditRequested) {
        if (!allowCredit) {
          throw new HttpsError(
            "failed-precondition",
            `Payment is short by ${totals.dueCents} minor units. Collect full payment or enable credit/partial sale.`
          );
        }
        if (!custRef || !custData) {
          throw new HttpsError(
            "failed-precondition",
            "Partial or credit sales require selecting a registered customer."
          );
        }
        const creditLimit = toSafeInt(custData.creditLimitCents, 0);
        const oldOutstanding = toSafeInt(custData.outstandingBalanceCents, 0);
        if (creditLimit > 0 && oldOutstanding + totals.dueCents > creditLimit) {
          throw new HttpsError(
            "failed-precondition",
            `Credit limit exceeded for ${custData.name}. Available credit: ${Math.max(0, creditLimit - oldOutstanding)}.`
          );
        }
      }

      // Allocate sequential invoice number safely inside transaction
      const sequenceNumber = seqSnap.exists ? Math.max(1, toSafeInt(seqSnap.data().next, 1)) : 1;
      const invoiceNumber = formatInvoiceNumber(branchData.code, sequenceNumber);
      const invRef = storeRef.collection("invoices").doc();

      tx.set(
        seqRef,
        {
          next: sequenceNumber + 1,
          lastInvoiceNumber: invoiceNumber,
          updatedAt: FieldValue.serverTimestamp(),
        },
        { merge: true }
      );

      // Atomic stock deduction & immutable movement records per distinct product
      for (let i = 0; i < productIds.length; i++) {
        const pid = productIds[i];
        const deductScaled = totalQtyByProduct.get(pid) || 0;
        const prodData = prodMap.get(pid);
        const balData = balMap.get(pid);
        const balRef = balRefs[i];
        const movRef = storeRef.collection("inventory_movements").doc();

        const oldOnHand = toSafeInt(balData.onHandScaled, 0);
        const newOnHand = oldOnHand - deductScaled;
        const wac = toSafeInt(balData.weightedAvgCostCents, prodData.costPriceCents || 0);
        const oldValuation = computeValuationCents(oldOnHand, wac);
        const newValuation = computeValuationCents(newOnHand, wac);
        const reorderScaled = toSafeInt(balData.reorderPointScaled, 0);
        const uom = normalizeUom(balData.unitOfMeasure || "UNIT");

        tx.set(movRef, {
          storeId,
          branchId: branchData.id,
          branchName: branchData.name || "",
          productId: pid,
          sku: prodData.sku || "",
          productName: prodData.name || "",
          unitOfMeasure: uom,
          type: "SALE",
          deltaScaled: -deductScaled,
          balanceBeforeScaled: oldOnHand,
          balanceAfterScaled: newOnHand,
          unitCostCents: wac,
          wacBeforeCents: wac,
          wacAfterCents: wac,
          totalValueDeltaCents: newValuation - oldValuation,
          currencyCode: prodData.currencyCode || storeData.currencyCode || "USD",
          referenceId: invRef.id,
          reason: `POS Sale ${invoiceNumber}`,
          note: String(note || "").slice(0, 240),
          actorUid: uid,
          actorEmail: email || "",
          idempotencyKey: cleanIdem,
          memberUids,
          createdAt: FieldValue.serverTimestamp(),
        });

        tx.set(balRef, {
          storeId,
          branchId: branchData.id,
          branchName: branchData.name || "",
          productId: pid,
          sku: prodData.sku || "",
          productName: prodData.name || "",
          unitOfMeasure: uom,
          onHandScaled: newOnHand,
          reservedScaled: toSafeInt(balData.reservedScaled, 0),
          damagedScaled: toSafeInt(balData.damagedScaled, 0),
          reorderPointScaled: reorderScaled,
          weightedAvgCostCents: wac,
          valuationCents: newValuation,
          currencyCode: balData.currencyCode || storeData.currencyCode || "USD",
          isLowStock: isLowStockBalance(newOnHand, reorderScaled),
          version: toSafeInt(balData.version, 0) + 1,
          lastMovementId: movRef.id,
          memberUids,
          createdAt: balData.createdAt || FieldValue.serverTimestamp(),
          updatedAt: FieldValue.serverTimestamp(),
        });
      }

      const customerName = custData?.name || "Walk-in Customer";
      const customerPhone = custData?.phone || "";
      const currencyCode = storeData.currencyCode || "USD";

      const invoicePayload = {
        storeId,
        branchId: branchData.id,
        branchName: branchData.name || "",
        branchCode: branchData.code || "",
        invoiceNumber,
        sequenceNumber,
        customerId: custRef ? custRef.id : null,
        customerName,
        customerPhone,
        pricingTier: defaultTier,
        lineItems: resolvedLines,
        subtotalCents: totals.subtotalCents,
        discountCents: totals.discountCents,
        taxCents: totals.taxCents,
        totalCents: totals.totalCents,
        paidCents: totals.paidCents,
        dueCents: totals.dueCents,
        changeCents: totals.changeCents,
        currencyCode,
        paymentStatus: totals.paymentStatus,
        payments: totals.normalizedPayments,
        returnedQtyByProduct: {},
        returnedTotalCents: 0,
        businessDate: todayBusinessDate(),
        note: String(note || "").slice(0, 240),
        cashierUid: uid,
        cashierEmail: email || "",
        idempotencyKey: cleanIdem,
        memberUids,
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      };
      tx.set(invRef, invoicePayload);

      // Allocate net applied tender (DIGITAL first, then CASH net of change) for accurate drawer accounting
      const digitalTenders = totals.normalizedPayments.filter((p) => p.method === "DIGITAL");
      const cashTenders = totals.normalizedPayments.filter((p) => p.method === "CASH");
      let remainingToAllocate = totals.paidCents;
      const netCashbookByMethod = new Map();
      const firstRefByMethod = new Map();

      for (const pay of [...digitalTenders, ...cashTenders]) {
        if (remainingToAllocate <= 0) break;
        const applied = Math.min(pay.amountCents, remainingToAllocate);
        remainingToAllocate -= applied;
        if (applied > 0) {
          const payRef = storeRef.collection("payments").doc();
          tx.set(payRef, {
            storeId,
            branchId: branchData.id,
            businessDate: invoicePayload.businessDate,
            invoiceId: invRef.id,
            invoiceNumber,
            customerId: custRef ? custRef.id : null,
            customerName,
            method: pay.method,
            amountCents: applied,
            reference: pay.reference,
            note: `Payment for ${invoiceNumber}`,
            actorUid: uid,
            actorEmail: email || "",
            memberUids,
            createdAt: FieldValue.serverTimestamp(),
          });
          netCashbookByMethod.set(pay.method, (netCashbookByMethod.get(pay.method) || 0) + applied);
          if (!firstRefByMethod.has(pay.method) && pay.reference) {
            firstRefByMethod.set(pay.method, pay.reference);
          }
        }
      }

      for (const [payMethod, netAmount] of netCashbookByMethod.entries()) {
        if (netAmount <= 0) continue;
        const cbRef = storeRef.collection("cashbook_entries").doc();
        tx.set(cbRef, {
          storeId,
          branchId: branchData.id,
          branchName: branchData.name || "",
          businessDate: invoicePayload.businessDate,
          entryType: "SALE_IN",
          direction: "IN",
          method: payMethod,
          amountCents: netAmount,
          referenceId: invRef.id,
          referenceNumber: invoiceNumber,
          transactionReference: firstRefByMethod.get(payMethod) || invoiceNumber,
          counterpartyName: customerName,
          note: `POS sale ${invoiceNumber}`,
          actorUid: uid,
          actorEmail: email || "",
          idempotencyKey: `cb_${cleanIdem}_${payMethod}`,
          memberUids,
          createdAt: FieldValue.serverTimestamp(),
        });
      }

      // Customer balance & ledger update
      if (custRef && custData) {
        const oldOutstanding = toSafeInt(custData.outstandingBalanceCents, 0);
        const newOutstanding = oldOutstanding + totals.dueCents;
        const oldTotalSpent = toSafeInt(custData.totalSpentCents, 0);
        const newTotalSpent = oldTotalSpent + totals.totalCents;

        tx.update(custRef, {
          outstandingBalanceCents: newOutstanding,
          totalSpentCents: newTotalSpent,
          updatedAt: FieldValue.serverTimestamp(),
        });

        const ledgerRef = storeRef.collection("customer_ledger").doc();
        tx.set(ledgerRef, {
          storeId,
          customerId: custRef.id,
          customerName,
          invoiceId: invRef.id,
          invoiceNumber,
          entryType: totals.dueCents > 0 ? "CREDIT_SALE" : "SALE_PAID",
          deltaCents: totals.dueCents,
          balanceAfterCents: newOutstanding,
          paymentMethod: totals.normalizedPayments.map((p) => p.method).join("+") || "CREDIT",
          reference: totals.normalizedPayments[0]?.reference || "",
          note: `Invoice ${invoiceNumber} (${totals.paymentStatus})`,
          actorUid: uid,
          actorEmail: email || "",
          memberUids,
          createdAt: FieldValue.serverTimestamp(),
        });
      }

      writeAuditLog(
        tx,
        storeRef,
        storeData,
        uid,
        email,
        "SALE_COMPLETED",
        `${invoiceNumber} @ ${branchData.code}: total=${totals.totalCents} paid=${totals.paidCents} due=${totals.dueCents} [${totals.paymentStatus}]`
      );

      const responseObj = { invoice: serializeInvoice(invRef.id, invoicePayload) };
      tx.set(idemRef, {
        cachedResult: responseObj,
        createdAt: FieldValue.serverTimestamp(),
      });
      return responseObj;
    });

    return invoiceResult;
  }

  async function recordCustomerPayment(uid, email, params) {
    const {
      storeId,
      customerId,
      invoiceId,
      allocations,
      branchId,
      amountCents,
      method,
      reference,
      note,
      idempotencyKey,
    } = params || {};

    const membership = await requireStoreMembership(storeId, uid, false);
    requirePosRole(membership);
    const { storeRef, storeData, memberUids } = membership;

    const cleanAmount = toSafeInt(amountCents, 0);
    if (!customerId || typeof customerId !== "string") {
      throw new HttpsError("invalid-argument", "customerId is required.");
    }
    if (cleanAmount <= 0) {
      throw new HttpsError("invalid-argument", "Payment amount must be greater than zero.");
    }
    if (!idempotencyKey || typeof idempotencyKey !== "string") {
      throw new HttpsError("invalid-argument", "idempotencyKey is required.");
    }

    const cleanIdem = toFirestoreSafeId(idempotencyKey);
    const idemRef = storeRef.collection("sale_idempotency").doc(`cpay_${cleanIdem}`);
    const custRef = storeRef.collection("customers").doc(customerId);
    const invRef = invoiceId ? storeRef.collection("invoices").doc(String(invoiceId)) : null;
    const custInvsPreSnap = await storeRef
      .collection("invoices")
      .where("customerId", "==", customerId)
      .get();
    const explicitAllocIds = Array.isArray(allocations)
      ? allocations.map((a) => String(a?.targetId || a?.invoiceId || "").trim()).filter(Boolean)
      : [];
    const candidateInvIds = Array.from(
      new Set([
        ...custInvsPreSnap.docs.map((d) => d.id),
        ...explicitAllocIds,
        ...(invoiceId ? [String(invoiceId)] : []),
      ])
    ).sort();
    const candidateInvRefs = candidateInvIds.map((id) => storeRef.collection("invoices").doc(id));

    const branchRef = branchId ? storeRef.collection("branches").doc(String(branchId)) : null;
    const branchesPreSnap = !branchRef ? await storeRef.collection("branches").limit(5).get() : null;
    const fallbackBranchRefs = branchesPreSnap ? branchesPreSnap.docs.map((d) => d.ref) : [];
    const payMethod = normalizeMethod(method);
    const cleanRef = String(reference || "").trim().slice(0, 80);
    const cleanNote = String(note || "").trim().slice(0, 240);

    return db.runTransaction(async (tx) => {
      const reads = [
        tx.get(idemRef),
        tx.get(custRef),
        ...candidateInvRefs.map((r) => tx.get(r)),
      ];
      if (branchRef) reads.push(tx.get(branchRef));
      fallbackBranchRefs.forEach((r) => reads.push(tx.get(r)));
      const snaps = await Promise.all(reads);

      let sIdx = 0;
      const idemSnap = snaps[sIdx++];
      const custSnap = snaps[sIdx++];
      const custInvSnaps = candidateInvRefs.map(() => snaps[sIdx++]);
      const explicitBranchSnap = branchRef ? snaps[sIdx++] : null;
      const fallbackBranchDocs = fallbackBranchRefs.map(() => snaps[sIdx++]).filter((d) => d.exists);

      if (idemSnap.exists) {
        return idemSnap.data().cachedResult;
      }
      if (!custSnap.exists) {
        throw new HttpsError("not-found", "Customer does not exist.");
      }

      const custData = custSnap.data();
      const oldBalance = toSafeInt(custData.outstandingBalanceCents, 0);
      if (oldBalance <= 0) {
        throw new HttpsError("failed-precondition", "Customer has no outstanding credit balance.");
      }
      if (cleanAmount > oldBalance) {
        throw new HttpsError(
          "failed-precondition",
          `Payment (${cleanAmount}) exceeds outstanding customer balance (${oldBalance}).`
        );
      }

      const invMap = new Map();
      const openInvoices = [];
      for (const doc of custInvSnaps) {
        if (!doc.exists) continue;
        const d = doc.data();
        invMap.set(doc.id, { ref: doc.ref, data: d });
        if (d.customerId === customerId && toSafeInt(d.dueCents, 0) > 0) {
          openInvoices.push({ id: doc.id, ref: doc.ref, data: d });
        }
      }
      openInvoices.sort(
        (a, b) => serializeTimestampMs(a.data.createdAt) - serializeTimestampMs(b.data.createdAt)
      );

      let updatedInvoiceObj = null;
      let applyAmount = cleanAmount;
      const appliedAllocations = [];
      const explicitAllocList = Array.isArray(allocations)
        ? allocations.filter((a) => toSafeInt(a?.amountCents, 0) > 0)
        : [];

      if (explicitAllocList.length > 0) {
        const seen = new Set();
        let sumAlloc = 0;
        for (const alloc of explicitAllocList) {
          const targetId = String(alloc.targetId || alloc.invoiceId || "").trim();
          const allocAmt = toSafeInt(alloc.amountCents, 0);
          if (!targetId || allocAmt <= 0 || seen.has(targetId)) {
            throw new HttpsError("invalid-argument", "Invalid or duplicate invoice allocation.");
          }
          seen.add(targetId);
          const entry = invMap.get(targetId);
          if (!entry || entry.data.customerId !== customerId) {
            throw new HttpsError("not-found", "Target invoice does not belong to customer.");
          }
          const invDue = toSafeInt(entry.data.dueCents, 0);
          if (allocAmt > invDue) {
            throw new HttpsError(
              "failed-precondition",
              `Allocation (${allocAmt}) exceeds due balance (${invDue}) on ${entry.data.invoiceNumber}.`
            );
          }
          sumAlloc += allocAmt;
          appliedAllocations.push({ entry, amountCents: allocAmt });
        }
        if (sumAlloc > applyAmount) {
          throw new HttpsError("invalid-argument", "Allocated sum exceeds payment amount.");
        }
      } else if (invRef) {
        const invEntry = invMap.get(invRef.id);
        if (!invEntry) {
          throw new HttpsError("not-found", "Target invoice does not exist.");
        }
        const invData = invEntry.data;
        if (invData.customerId !== customerId) {
          throw new HttpsError("failed-precondition", "Invoice does not belong to the selected customer.");
        }
        const invDue = toSafeInt(invData.dueCents, 0);
        if (invDue <= 0) {
          throw new HttpsError("failed-precondition", "Invoice has no remaining due balance.");
        }
        applyAmount = Math.min(applyAmount, invDue);
        appliedAllocations.push({ entry: invEntry, amountCents: applyAmount });
      } else if (openInvoices.length > 0) {
        let remaining = applyAmount;
        for (const inv of openInvoices) {
          if (remaining <= 0) break;
          const invDue = toSafeInt(inv.data.dueCents, 0);
          const amt = Math.min(remaining, invDue);
          if (amt > 0) {
            remaining -= amt;
            appliedAllocations.push({ entry: inv, amountCents: amt });
          }
        }
      }

      for (const item of appliedAllocations) {
        const invData = item.entry.data;
        const invDue = toSafeInt(invData.dueCents, 0);
        const nextPaid = toSafeInt(invData.paidCents, 0) + item.amountCents;
        const nextDue = invDue - item.amountCents;
        const nextStatus = nextDue === 0 ? "PAID" : "PARTIAL";
        const nextPayments = [
          ...(Array.isArray(invData.payments) ? invData.payments : []),
          { method: payMethod, amountCents: item.amountCents, reference: cleanRef },
        ];
        tx.update(item.entry.ref, {
          paidCents: nextPaid,
          dueCents: nextDue,
          paymentStatus: nextStatus,
          payments: nextPayments,
          updatedAt: FieldValue.serverTimestamp(),
        });
        if (!updatedInvoiceObj) {
          updatedInvoiceObj = serializeInvoice(item.entry.ref.id, {
            ...invData,
            paidCents: nextPaid,
            dueCents: nextDue,
            paymentStatus: nextStatus,
            payments: nextPayments,
          });
        }
      }

      const firstInv = appliedAllocations[0]?.entry;
      const invNumber =
        appliedAllocations.length === 1
          ? firstInv?.data?.invoiceNumber || ""
          : appliedAllocations.map((a) => a.entry.data.invoiceNumber).filter(Boolean).join(", ").slice(0, 64);

      const newBalance = Math.max(0, oldBalance - applyAmount);
      tx.update(custRef, {
        outstandingBalanceCents: newBalance,
        updatedAt: FieldValue.serverTimestamp(),
      });

      const fallbackBranch =
        explicitBranchSnap && explicitBranchSnap.exists
          ? { id: explicitBranchSnap.id, ...explicitBranchSnap.data() }
          : (() => {
              const defDoc = fallbackBranchDocs.find((d) => d.data().isDefault) || fallbackBranchDocs[0];
              return defDoc ? { id: defDoc.id, ...defDoc.data() } : null;
            })();
      const effectiveBranchId = firstInv?.data?.branchId || fallbackBranch?.id || "";
      const effectiveBranchName = firstInv?.data?.branchName || fallbackBranch?.name || "";
      const businessDate = todayBusinessDate();

      const payRef = storeRef.collection("payments").doc();
      tx.set(payRef, {
        storeId,
        branchId: effectiveBranchId,
        businessDate,
        invoiceId: firstInv ? firstInv.ref.id : "",
        invoiceNumber: invNumber,
        customerId,
        customerName: custData.name || "",
        method: payMethod,
        amountCents: applyAmount,
        reference: cleanRef,
        allocations: appliedAllocations.map((a) => ({
          targetId: a.entry.ref.id,
          targetNumber: a.entry.data.invoiceNumber || "",
          amountCents: a.amountCents,
        })),
        note: cleanNote || "Customer credit repayment",
        actorUid: uid,
        actorEmail: email || "",
        memberUids,
        createdAt: FieldValue.serverTimestamp(),
      });

      if (effectiveBranchId) {
        const cbRef = storeRef.collection("cashbook_entries").doc();
        tx.set(cbRef, {
          storeId,
          branchId: effectiveBranchId,
          branchName: effectiveBranchName,
          businessDate,
          entryType: "CUSTOMER_PAYMENT_IN",
          direction: "IN",
          method: payMethod,
          amountCents: applyAmount,
          referenceId: payRef.id,
          referenceNumber: invNumber || cleanRef || "CUST-PAY",
          transactionReference: cleanRef || invNumber || "CUST-PAY",
          counterpartyName: custData.name || "",
          note: cleanNote || `Customer repayment (${custData.name})`,
          actorUid: uid,
          actorEmail: email || "",
          idempotencyKey: `cb_${cleanIdem}`,
          memberUids,
          createdAt: FieldValue.serverTimestamp(),
        });
      }

      const ledgerRef = storeRef.collection("customer_ledger").doc();
      const ledgerPayload = {
        storeId,
        customerId,
        customerName: custData.name || "",
        invoiceId: firstInv ? firstInv.ref.id : "",
        invoiceNumber: invNumber,
        entryType: "PAYMENT",
        deltaCents: -applyAmount,
        balanceAfterCents: newBalance,
        paymentMethod: payMethod,
        reference: cleanRef,
        note: cleanNote || (invNumber ? `Repayment for ${invNumber}` : "Account credit repayment"),
        actorUid: uid,
        actorEmail: email || "",
        memberUids,
        createdAt: FieldValue.serverTimestamp(),
      };
      tx.set(ledgerRef, ledgerPayload);

      writeAuditLog(
        tx,
        storeRef,
        storeData,
        uid,
        email,
        "CUSTOMER_PAYMENT",
        `${custData.name}: paid ${applyAmount}c (${payMethod}) -> balance ${newBalance}c`
      );

      const responseObj = {
        customer: serializeCustomer(custRef.id, {
          ...custData,
          outstandingBalanceCents: newBalance,
        }),
        ledgerEntry: serializeLedgerEntry(ledgerRef.id, ledgerPayload),
        invoice: updatedInvoiceObj,
      };
      tx.set(idemRef, {
        cachedResult: responseObj,
        createdAt: FieldValue.serverTimestamp(),
      });
      return responseObj;
    });
  }

  return {
    upsertCustomer,
    createSale,
    recordCustomerPayment,
  };
}

module.exports = {
  POS_OPERATOR_ROLES,
  resolveTierUnitPriceCents,
  computeLineSubtotalCents,
  formatInvoiceNumber,
  computeSaleTotals,
  serializeCustomer,
  serializeInvoice,
  createPosService,
};
