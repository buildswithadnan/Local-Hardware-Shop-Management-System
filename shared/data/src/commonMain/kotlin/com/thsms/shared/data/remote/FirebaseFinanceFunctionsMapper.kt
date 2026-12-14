package com.thsms.shared.data.remote

import com.thsms.shared.domain.model.CashbookDirection
import com.thsms.shared.domain.model.CashbookEntry
import com.thsms.shared.domain.model.CashbookEntryType
import com.thsms.shared.domain.model.DailyClosingRecord
import com.thsms.shared.domain.model.ExpenseCategory
import com.thsms.shared.domain.model.ExpenseRecord
import com.thsms.shared.domain.model.PaymentAllocation
import com.thsms.shared.domain.model.PaymentMethod
import com.thsms.shared.domain.model.PurchaseOrder
import com.thsms.shared.domain.model.PurchaseOrderLine
import com.thsms.shared.domain.model.PurchaseOrderStatus
import com.thsms.shared.domain.model.PurchaseReturnLine
import com.thsms.shared.domain.model.PurchaseReturnRecord
import com.thsms.shared.domain.model.ReturnItemCondition
import com.thsms.shared.domain.model.ReturnRefundMethod
import com.thsms.shared.domain.model.SalesReturnLine
import com.thsms.shared.domain.model.SalesReturnRecord
import com.thsms.shared.domain.model.Supplier
import com.thsms.shared.domain.model.SupplierInvoice
import com.thsms.shared.domain.model.SupplierInvoiceStatus
import com.thsms.shared.domain.model.SupplierLedgerEntry
import com.thsms.shared.domain.model.SupplierPaymentRecord
import com.thsms.shared.domain.model.UnitOfMeasure
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

internal fun JsonObject.toDomainSupplier(defaultStoreId: String) = Supplier(
  id = this["id"]?.let { (it as? JsonPrimitive)?.content }.orEmpty(),
  storeId = this["storeId"]?.let { (it as? JsonPrimitive)?.content } ?: defaultStoreId,
  name = this["name"]?.let { (it as? JsonPrimitive)?.content }.orEmpty(),
  contactName = this["contactName"]?.let { (it as? JsonPrimitive)?.content }.orEmpty(),
  phone = this["phone"]?.let { (it as? JsonPrimitive)?.content }.orEmpty(),
  email = this["email"]?.let { (it as? JsonPrimitive)?.content }.orEmpty(),
  address = this["address"]?.let { (it as? JsonPrimitive)?.content }.orEmpty(),
  taxId = this["taxId"]?.let { (it as? JsonPrimitive)?.content }.orEmpty(),
  paymentTermsDays = this["paymentTermsDays"]?.let { (it as? JsonPrimitive)?.intOrNull } ?: 30,
  payableBalanceCents = this["payableBalanceCents"]?.let { (it as? JsonPrimitive)?.longOrNull } ?: 0L,
  totalPurchasedCents = this["totalPurchasedCents"]?.let { (it as? JsonPrimitive)?.longOrNull } ?: 0L,
  notes = this["notes"]?.let { (it as? JsonPrimitive)?.content }.orEmpty(),
  isActive = this["isActive"]?.let { (it as? JsonPrimitive)?.booleanOrNull } ?: true,
  memberUids = stringArray("memberUids"),
  createdAtEpochMs = this["createdAtEpochMs"]?.let { (it as? JsonPrimitive)?.longOrNull } ?: 0L,
  updatedAtEpochMs = this["updatedAtEpochMs"]?.let { (it as? JsonPrimitive)?.longOrNull } ?: 0L,
)

internal fun JsonObject.toDomainPurchaseOrder(defaultStoreId: String): PurchaseOrder {
  val lines = (this["lines"] as? JsonArray)?.mapNotNull { el ->
    val m = el as? JsonObject ?: return@mapNotNull null
    PurchaseOrderLine(
      productId = m["productId"]?.let { (it as? JsonPrimitive)?.content }.orEmpty(),
      sku = m["sku"]?.let { (it as? JsonPrimitive)?.content }.orEmpty(),
      productName = m["productName"]?.let { (it as? JsonPrimitive)?.content }.orEmpty(),
      unitOfMeasure = UnitOfMeasure.fromWire(m["unitOfMeasure"]?.let { (it as? JsonPrimitive)?.content }),
      orderedScaled = m["orderedScaled"]?.let { (it as? JsonPrimitive)?.longOrNull } ?: 0L,
      receivedScaled = m["receivedScaled"]?.let { (it as? JsonPrimitive)?.longOrNull } ?: 0L,
      returnedScaled = m["returnedScaled"]?.let { (it as? JsonPrimitive)?.longOrNull } ?: 0L,
      unitCostCents = m["unitCostCents"]?.let { (it as? JsonPrimitive)?.longOrNull } ?: 0L,
      lineTotalCents = m["lineTotalCents"]?.let { (it as? JsonPrimitive)?.longOrNull } ?: 0L,
    )
  }.orEmpty()
  return PurchaseOrder(
    id = str("id"),
    storeId = str("storeId").ifBlank { defaultStoreId },
    branchId = str("branchId"),
    branchName = str("branchName"),
    branchCode = str("branchCode"),
    poNumber = str("poNumber"),
    sequenceNumber = lng("sequenceNumber"),
    supplierId = str("supplierId"),
    supplierName = str("supplierName"),
    status = PurchaseOrderStatus.fromWire(str("status")),
    lines = lines,
    subtotalCents = lng("subtotalCents"),
    taxCents = lng("taxCents"),
    totalCents = lng("totalCents"),
    receivedTotalCents = lng("receivedTotalCents"),
    note = str("note"),
    actorUid = str("actorUid"),
    actorEmail = str("actorEmail"),
    idempotencyKey = str("idempotencyKey"),
    memberUids = stringArray("memberUids"),
    createdAtEpochMs = lng("createdAtEpochMs"),
    updatedAtEpochMs = lng("updatedAtEpochMs"),
  )
}

internal fun JsonObject.toDomainSupplierInvoice(defaultStoreId: String) = SupplierInvoice(
  id = str("id"),
  storeId = str("storeId").ifBlank { defaultStoreId },
  branchId = str("branchId"),
  branchName = str("branchName"),
  supplierId = str("supplierId"),
  supplierName = str("supplierName"),
  purchaseOrderId = str("purchaseOrderId").takeIf { it.isNotBlank() && it != "null" },
  poNumber = str("poNumber"),
  invoiceNumber = str("invoiceNumber"),
  vendorInvoiceNumber = str("vendorInvoiceNumber"),
  subtotalCents = lng("subtotalCents"),
  taxCents = lng("taxCents"),
  totalCents = lng("totalCents"),
  paidCents = lng("paidCents"),
  dueCents = lng("dueCents"),
  currencyCode = str("currencyCode").ifBlank { "USD" },
  status = SupplierInvoiceStatus.fromWire(str("status")),
  note = str("note"),
  actorUid = str("actorUid"),
  actorEmail = str("actorEmail"),
  idempotencyKey = str("idempotencyKey"),
  memberUids = stringArray("memberUids"),
  createdAtEpochMs = lng("createdAtEpochMs"),
  updatedAtEpochMs = lng("updatedAtEpochMs"),
)

internal fun JsonObject.toDomainSupplierPayment(defaultStoreId: String): SupplierPaymentRecord {
  val allocs = (this["allocations"] as? JsonArray)?.mapNotNull { el ->
    val m = el as? JsonObject ?: return@mapNotNull null
    PaymentAllocation(
      targetInvoiceId = m.str("targetId").ifBlank { m.str("targetInvoiceId") },
      invoiceNumber = m.str("targetNumber").ifBlank { m.str("invoiceNumber") },
      amountCents = m.lng("amountCents"),
    )
  }.orEmpty()
  return SupplierPaymentRecord(
    id = str("id"),
    storeId = str("storeId").ifBlank { defaultStoreId },
    branchId = str("branchId"),
    supplierId = str("supplierId"),
    supplierName = str("supplierName"),
    method = PaymentMethod.fromWire(str("method")),
    amountCents = lng("amountCents"),
    allocatedCents = lng("allocatedCents"),
    reference = str("reference"),
    allocations = allocs,
    note = str("note"),
    actorUid = str("actorUid"),
    actorEmail = str("actorEmail"),
    idempotencyKey = str("idempotencyKey"),
    memberUids = stringArray("memberUids"),
    createdAtEpochMs = lng("createdAtEpochMs"),
  )
}

internal fun JsonObject.toDomainSupplierLedger(defaultStoreId: String) = SupplierLedgerEntry(
  id = str("id"),
  storeId = str("storeId").ifBlank { defaultStoreId },
  supplierId = str("supplierId"),
  supplierName = str("supplierName"),
  referenceId = str("referenceId"),
  referenceNumber = str("referenceNumber"),
  entryType = str("entryType"),
  deltaCents = lng("deltaCents"),
  balanceAfterCents = lng("balanceAfterCents"),
  paymentMethod = str("paymentMethod"),
  reference = str("reference"),
  note = str("note"),
  actorUid = str("actorUid"),
  actorEmail = str("actorEmail"),
  memberUids = stringArray("memberUids"),
  createdAtEpochMs = lng("createdAtEpochMs"),
)

internal fun JsonObject.toDomainSalesReturn(defaultStoreId: String): SalesReturnRecord {
  val lines = (this["lines"] as? JsonArray)?.mapNotNull { el ->
    val m = el as? JsonObject ?: return@mapNotNull null
    SalesReturnLine(
      productId = m.str("productId"),
      sku = m.str("sku"),
      productName = m.str("productName"),
      unitOfMeasure = UnitOfMeasure.fromWire(m.str("unitOfMeasure")),
      qtyScaled = m.lng("qtyScaled"),
      unitPriceCents = m.lng("unitPriceCents"),
      lineRefundCents = m.lng("lineRefundCents"),
      condition = ReturnItemCondition.fromWire(m.str("condition")),
    )
  }.orEmpty()
  return SalesReturnRecord(
    id = str("id"),
    storeId = str("storeId").ifBlank { defaultStoreId },
    branchId = str("branchId"),
    branchName = str("branchName"),
    returnNumber = str("returnNumber"),
    invoiceId = str("invoiceId"),
    invoiceNumber = str("invoiceNumber"),
    customerId = str("customerId").takeIf { it.isNotBlank() && it != "null" },
    customerName = str("customerName").ifBlank { "Walk-in Customer" },
    refundMethod = ReturnRefundMethod.fromWire(str("refundMethod")),
    reference = str("reference"),
    lines = lines,
    totalRefundCents = lng("totalRefundCents"),
    currencyCode = str("currencyCode").ifBlank { "USD" },
    reason = str("reason"),
    note = str("note"),
    actorUid = str("actorUid"),
    actorEmail = str("actorEmail"),
    idempotencyKey = str("idempotencyKey"),
    memberUids = stringArray("memberUids"),
    createdAtEpochMs = lng("createdAtEpochMs"),
  )
}

internal fun JsonObject.toDomainPurchaseReturn(defaultStoreId: String): PurchaseReturnRecord {
  val lines = (this["lines"] as? JsonArray)?.mapNotNull { el ->
    val m = el as? JsonObject ?: return@mapNotNull null
    PurchaseReturnLine(
      productId = m.str("productId"),
      sku = m.str("sku"),
      productName = m.str("productName"),
      unitOfMeasure = UnitOfMeasure.fromWire(m.str("unitOfMeasure")),
      qtyScaled = m.lng("qtyScaled"),
      unitCostCents = m.lng("unitCostCents"),
      lineTotalCents = m.lng("lineTotalCents"),
    )
  }.orEmpty()
  return PurchaseReturnRecord(
    id = str("id"),
    storeId = str("storeId").ifBlank { defaultStoreId },
    branchId = str("branchId"),
    branchName = str("branchName"),
    returnNumber = str("returnNumber"),
    supplierId = str("supplierId"),
    supplierName = str("supplierName"),
    purchaseOrderId = str("purchaseOrderId"),
    poNumber = str("poNumber"),
    supplierInvoiceId = str("supplierInvoiceId").takeIf { it.isNotBlank() && it != "null" },
    refundMethod = ReturnRefundMethod.fromWire(str("refundMethod")),
    reference = str("reference"),
    lines = lines,
    totalCreditCents = lng("totalCreditCents"),
    currencyCode = str("currencyCode").ifBlank { "USD" },
    reason = str("reason"),
    note = str("note"),
    actorUid = str("actorUid"),
    actorEmail = str("actorEmail"),
    idempotencyKey = str("idempotencyKey"),
    memberUids = stringArray("memberUids"),
    createdAtEpochMs = lng("createdAtEpochMs"),
  )
}

internal fun JsonObject.toDomainExpense(defaultStoreId: String) = ExpenseRecord(
  id = str("id"),
  storeId = str("storeId").ifBlank { defaultStoreId },
  branchId = str("branchId"),
  branchName = str("branchName"),
  expenseNumber = str("expenseNumber"),
  category = ExpenseCategory.fromWire(str("category")),
  vendorName = str("vendorName"),
  description = str("description"),
  amountCents = lng("amountCents"),
  paymentMethod = PaymentMethod.fromWire(str("paymentMethod")),
  reference = str("reference"),
  currencyCode = str("currencyCode").ifBlank { "USD" },
  actorUid = str("actorUid"),
  actorEmail = str("actorEmail"),
  idempotencyKey = str("idempotencyKey"),
  memberUids = stringArray("memberUids"),
  createdAtEpochMs = lng("createdAtEpochMs"),
)

internal fun JsonObject.toDomainCashbookEntry(defaultStoreId: String) = CashbookEntry(
  id = str("id"),
  storeId = str("storeId").ifBlank { defaultStoreId },
  branchId = str("branchId"),
  branchName = str("branchName"),
  businessDate = str("businessDate"),
  entryType = CashbookEntryType.fromWire(str("entryType")),
  direction = CashbookDirection.fromWire(str("direction")),
  method = PaymentMethod.fromWire(str("method")),
  amountCents = lng("amountCents"),
  referenceId = str("referenceId"),
  referenceNumber = str("referenceNumber"),
  transactionReference = str("transactionReference"),
  counterpartyName = str("counterpartyName"),
  note = str("note"),
  actorUid = str("actorUid"),
  actorEmail = str("actorEmail"),
  idempotencyKey = str("idempotencyKey"),
  memberUids = stringArray("memberUids"),
  createdAtEpochMs = lng("createdAtEpochMs"),
)

internal fun JsonObject.toDomainDailyClosing(defaultStoreId: String) = DailyClosingRecord(
  id = str("id"),
  storeId = str("storeId").ifBlank { defaultStoreId },
  branchId = str("branchId"),
  branchName = str("branchName"),
  branchCode = str("branchCode"),
  closingNumber = str("closingNumber"),
  businessDate = str("businessDate"),
  openingCashCents = lng("openingCashCents"),
  cashInCents = lng("cashInCents"),
  cashOutCents = lng("cashOutCents"),
  expectedCashCents = lng("expectedCashCents"),
  countedCashCents = lng("countedCashCents"),
  varianceCents = lng("varianceCents"),
  digitalInCents = lng("digitalInCents"),
  digitalOutCents = lng("digitalOutCents"),
  grossSalesCents = lng("grossSalesCents"),
  salesReturnsCents = lng("salesReturnsCents"),
  expensesCents = lng("expensesCents"),
  supplierPaymentsCents = lng("supplierPaymentsCents"),
  customerCollectionsCents = lng("customerCollectionsCents"),
  entryCount = this["entryCount"]?.let { (it as? JsonPrimitive)?.intOrNull } ?: 0,
  currencyCode = str("currencyCode").ifBlank { "USD" },
  note = str("note"),
  closedByUid = str("closedByUid"),
  closedByEmail = str("closedByEmail"),
  idempotencyKey = str("idempotencyKey"),
  memberUids = stringArray("memberUids"),
  createdAtEpochMs = lng("createdAtEpochMs"),
)

private fun JsonObject.str(key: String): String =
  this[key]?.let { (it as? JsonPrimitive)?.content }?.takeIf { it != "null" }.orEmpty()

private fun JsonObject.lng(key: String): Long =
  this[key]?.let { (it as? JsonPrimitive)?.longOrNull } ?: 0L

private fun JsonObject.stringArray(key: String): List<String> =
  (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
