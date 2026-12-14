package com.thsms.shared.data.remote

import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.FirebaseEnvironmentConfig
import com.thsms.shared.core.ThsmsJson
import com.thsms.shared.core.safeSuspendCall
import com.thsms.shared.domain.gateway.FinanceReadGateway
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.CashbookDirection
import com.thsms.shared.domain.model.CashbookEntry
import com.thsms.shared.domain.model.CashbookEntryType
import com.thsms.shared.domain.model.DailyClosingRecord
import com.thsms.shared.domain.model.ExpenseCategory
import com.thsms.shared.domain.model.ExpenseRecord
import com.thsms.shared.domain.model.FinanceSyncSnapshot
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
import com.thsms.shared.domain.model.Store
import com.thsms.shared.domain.model.Supplier
import com.thsms.shared.domain.model.SupplierInvoice
import com.thsms.shared.domain.model.SupplierInvoiceStatus
import com.thsms.shared.domain.model.SupplierLedgerEntry
import com.thsms.shared.domain.model.SupplierPaymentRecord
import com.thsms.shared.domain.model.UnitOfMeasure
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.Instant

/**
 * Strictly read-only Firestore REST v1 client for Phase 5 suppliers, purchasing,
 * returns, expenses, cashbook, ledgers, and daily closings.
 */
class FirestoreFinanceReadRestClient(
  private val httpClient: HttpClient,
  private val configProvider: () -> FirebaseEnvironmentConfig,
) : FinanceReadGateway {

  override suspend fun fetchFinanceSnapshot(
    session: AuthSession,
    store: Store,
  ): AppResult<FinanceSyncSnapshot> = safeSuspendCall(
    mapError = { err ->
      val msg = err.message ?: "Failed to load finance data."
      when {
        msg.contains("403") || msg.contains("PERMISSION_DENIED", ignoreCase = true) ->
          AppError.Authorization(msg, err)
        msg.contains("401") || msg.contains("UNAUTHENTICATED", ignoreCase = true) ->
          AppError.Authentication(msg, err)
        else -> AppError.Network(msg, err)
      }
    },
  ) {
    val cfg = configProvider()
    val parent = "stores/${store.id}"
    coroutineScope {
      val supDef = async { queryCollection(cfg, session, parent, "suppliers") }
      val poDef = async { queryCollection(cfg, session, parent, "purchase_orders") }
      val sinvDef = async { queryCollection(cfg, session, parent, "supplier_invoices") }
      val spayDef = async { queryCollection(cfg, session, parent, "supplier_payments") }
      val sledDef = async { queryCollection(cfg, session, parent, "supplier_ledger") }
      val sretDef = async { queryCollection(cfg, session, parent, "sales_returns") }
      val pretDef = async { queryCollection(cfg, session, parent, "purchase_returns") }
      val expDef = async { queryCollection(cfg, session, parent, "expenses") }
      val cbDef = async { queryCollection(cfg, session, parent, "cashbook_entries") }
      val dcDef = async { queryCollection(cfg, session, parent, "daily_closings") }

      FinanceSyncSnapshot(
        suppliers = supDef.await().map { it.toSupplier(store.id) }.sortedBy { it.name.lowercase() },
        purchaseOrders = poDef.await().map { it.toPurchaseOrder(store.id) }.sortedByDescending { it.createdAtEpochMs },
        supplierInvoices = sinvDef.await().map { it.toSupplierInvoice(store.id) }.sortedByDescending { it.createdAtEpochMs },
        supplierPayments = spayDef.await().map { it.toSupplierPayment(store.id) }.sortedByDescending { it.createdAtEpochMs },
        supplierLedger = sledDef.await().map { it.toSupplierLedger(store.id) }.sortedByDescending { it.createdAtEpochMs },
        salesReturns = sretDef.await().map { it.toSalesReturn(store.id) }.sortedByDescending { it.createdAtEpochMs },
        purchaseReturns = pretDef.await().map { it.toPurchaseReturn(store.id) }.sortedByDescending { it.createdAtEpochMs },
        expenses = expDef.await().map { it.toExpense(store.id) }.sortedByDescending { it.createdAtEpochMs },
        cashbookEntries = cbDef.await().map { it.toCashbookEntry(store.id) }.sortedByDescending { it.createdAtEpochMs },
        dailyClosings = dcDef.await().map { it.toDailyClosing(store.id) }.sortedByDescending { it.createdAtEpochMs },
      )
    }
  }

  private suspend fun queryCollection(
    cfg: FirebaseEnvironmentConfig,
    session: AuthSession,
    parentDocPath: String,
    collectionId: String,
  ): List<JsonObject> {
    val queryBody = buildJsonObject {
      put(
        "structuredQuery",
        buildJsonObject {
          put("from", buildJsonArray { add(buildJsonObject { put("collectionId", collectionId) }) })
          put(
            "where",
            buildJsonObject {
              put(
                "fieldFilter",
                buildJsonObject {
                  put("field", buildJsonObject { put("fieldPath", "memberUids") })
                  put("op", "ARRAY_CONTAINS")
                  put("value", buildJsonObject { put("stringValue", session.user.uid) })
                },
              )
            },
          )
        },
      )
    }
    val url = "${cfg.firestoreDocumentsRootUrl}/$parentDocPath:runQuery"
    val response = httpClient.post(url) {
      header(HttpHeaders.Authorization, "Bearer ${session.idToken}")
      contentType(ContentType.Application.Json)
      setBody(queryBody)
    }
    val raw = response.bodyAsText()
    if (!response.status.isSuccess()) {
      throw IllegalStateException("Firestore Finance query ($collectionId) failed (${response.status.value}): $raw")
    }
    return ThsmsJson.parseToJsonElement(raw).jsonArray.mapNotNull { it.jsonObject["document"]?.jsonObject }
  }

  private fun JsonObject.docId(): String = this["name"]?.jsonPrimitive?.content?.substringAfterLast('/') ?: ""

  private fun JsonObject.fStr(key: String): String =
    this["fields"]?.jsonObject?.get(key)?.jsonObject?.get("stringValue")?.jsonPrimitive?.content ?: ""

  private fun JsonObject.fNullStr(key: String): String? = fStr(key).takeIf { it.isNotBlank() }

  private fun JsonObject.fBool(key: String, default: Boolean = false): Boolean =
    this["fields"]?.jsonObject?.get(key)?.jsonObject?.get("booleanValue")?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: default

  private fun JsonObject.fLong(key: String): Long =
    this["fields"]?.jsonObject?.get(key)?.jsonObject?.get("integerValue")?.jsonPrimitive?.content?.toLongOrNull() ?: 0L

  private fun JsonObject.fStrList(key: String): List<String> =
    this["fields"]?.jsonObject?.get(key)?.jsonObject?.get("arrayValue")?.jsonObject
      ?.get("values")?.jsonArray?.mapNotNull { it.jsonObject["stringValue"]?.jsonPrimitive?.content }.orEmpty()

  private fun JsonObject.fMaps(key: String): List<JsonObject> =
    (this["fields"]?.jsonObject?.get(key)?.jsonObject?.get("arrayValue")?.jsonObject?.get("values") as? JsonArray)
      ?.mapNotNull { it.jsonObject["mapValue"]?.jsonObject }.orEmpty()

  private fun JsonObject.fTsMs(key: String): Long {
    val iso = this["fields"]?.jsonObject?.get(key)?.jsonObject?.get("timestampValue")?.jsonPrimitive?.content ?: return 0L
    return runCatching { Instant.parse(iso).toEpochMilli() }.getOrDefault(0L)
  }

  private fun JsonObject.toSupplier(storeId: String) = Supplier(
    id = docId(),
    storeId = fStr("storeId").ifBlank { storeId },
    name = fStr("name"),
    contactName = fStr("contactName"),
    phone = fStr("phone"),
    email = fStr("email"),
    address = fStr("address"),
    taxId = fStr("taxId"),
    paymentTermsDays = fLong("paymentTermsDays").toInt(),
    payableBalanceCents = fLong("payableBalanceCents"),
    totalPurchasedCents = fLong("totalPurchasedCents"),
    notes = fStr("notes"),
    isActive = fBool("isActive", true),
    memberUids = fStrList("memberUids"),
    createdAtEpochMs = fTsMs("createdAt"),
    updatedAtEpochMs = fTsMs("updatedAt"),
  )

  private fun JsonObject.toPurchaseOrder(storeId: String) = PurchaseOrder(
    id = docId(),
    storeId = fStr("storeId").ifBlank { storeId },
    branchId = fStr("branchId"),
    branchName = fStr("branchName"),
    branchCode = fStr("branchCode"),
    poNumber = fStr("poNumber"),
    sequenceNumber = fLong("sequenceNumber"),
    supplierId = fStr("supplierId"),
    supplierName = fStr("supplierName"),
    status = PurchaseOrderStatus.fromWire(fStr("status")),
    lines = fMaps("lines").map { m ->
      PurchaseOrderLine(
        productId = m.fStr("productId"),
        sku = m.fStr("sku"),
        productName = m.fStr("productName"),
        unitOfMeasure = UnitOfMeasure.fromWire(m.fStr("unitOfMeasure")),
        orderedScaled = m.fLong("orderedScaled"),
        receivedScaled = m.fLong("receivedScaled"),
        returnedScaled = m.fLong("returnedScaled"),
        unitCostCents = m.fLong("unitCostCents"),
        lineTotalCents = m.fLong("lineTotalCents"),
      )
    },
    subtotalCents = fLong("subtotalCents"),
    taxCents = fLong("taxCents"),
    totalCents = fLong("totalCents"),
    receivedTotalCents = fLong("receivedTotalCents"),
    note = fStr("note"),
    actorUid = fStr("actorUid"),
    actorEmail = fStr("actorEmail"),
    idempotencyKey = fStr("idempotencyKey"),
    memberUids = fStrList("memberUids"),
    createdAtEpochMs = fTsMs("createdAt"),
    updatedAtEpochMs = fTsMs("updatedAt"),
  )

  private fun JsonObject.toSupplierInvoice(storeId: String) = SupplierInvoice(
    id = docId(),
    storeId = fStr("storeId").ifBlank { storeId },
    branchId = fStr("branchId"),
    branchName = fStr("branchName"),
    supplierId = fStr("supplierId"),
    supplierName = fStr("supplierName"),
    purchaseOrderId = fNullStr("purchaseOrderId"),
    poNumber = fStr("poNumber"),
    invoiceNumber = fStr("invoiceNumber"),
    vendorInvoiceNumber = fStr("vendorInvoiceNumber"),
    subtotalCents = fLong("subtotalCents"),
    taxCents = fLong("taxCents"),
    totalCents = fLong("totalCents"),
    paidCents = fLong("paidCents"),
    dueCents = fLong("dueCents"),
    currencyCode = fStr("currencyCode").ifBlank { "USD" },
    status = SupplierInvoiceStatus.fromWire(fStr("status")),
    note = fStr("note"),
    actorUid = fStr("actorUid"),
    actorEmail = fStr("actorEmail"),
    idempotencyKey = fStr("idempotencyKey"),
    memberUids = fStrList("memberUids"),
    createdAtEpochMs = fTsMs("createdAt"),
    updatedAtEpochMs = fTsMs("updatedAt"),
  )

  private fun JsonObject.toSupplierPayment(storeId: String) = SupplierPaymentRecord(
    id = docId(),
    storeId = fStr("storeId").ifBlank { storeId },
    branchId = fStr("branchId"),
    supplierId = fStr("supplierId"),
    supplierName = fStr("supplierName"),
    method = PaymentMethod.fromWire(fStr("method")),
    amountCents = fLong("amountCents"),
    allocatedCents = fLong("allocatedCents"),
    reference = fStr("reference"),
    allocations = fMaps("allocations").map { m ->
      PaymentAllocation(
        targetInvoiceId = m.fStr("targetId").ifBlank { m.fStr("targetInvoiceId") },
        invoiceNumber = m.fStr("targetNumber").ifBlank { m.fStr("invoiceNumber") },
        amountCents = m.fLong("amountCents"),
      )
    },
    note = fStr("note"),
    actorUid = fStr("actorUid"),
    actorEmail = fStr("actorEmail"),
    idempotencyKey = fStr("idempotencyKey"),
    memberUids = fStrList("memberUids"),
    createdAtEpochMs = fTsMs("createdAt"),
  )

  private fun JsonObject.toSupplierLedger(storeId: String) = SupplierLedgerEntry(
    id = docId(),
    storeId = fStr("storeId").ifBlank { storeId },
    supplierId = fStr("supplierId"),
    supplierName = fStr("supplierName"),
    referenceId = fStr("referenceId"),
    referenceNumber = fStr("referenceNumber"),
    entryType = fStr("entryType"),
    deltaCents = fLong("deltaCents"),
    balanceAfterCents = fLong("balanceAfterCents"),
    paymentMethod = fStr("paymentMethod"),
    reference = fStr("reference"),
    note = fStr("note"),
    actorUid = fStr("actorUid"),
    actorEmail = fStr("actorEmail"),
    memberUids = fStrList("memberUids"),
    createdAtEpochMs = fTsMs("createdAt"),
  )

  private fun JsonObject.toSalesReturn(storeId: String) = SalesReturnRecord(
    id = docId(),
    storeId = fStr("storeId").ifBlank { storeId },
    branchId = fStr("branchId"),
    branchName = fStr("branchName"),
    returnNumber = fStr("returnNumber"),
    invoiceId = fStr("invoiceId"),
    invoiceNumber = fStr("invoiceNumber"),
    customerId = fNullStr("customerId"),
    customerName = fStr("customerName").ifBlank { "Walk-in Customer" },
    refundMethod = ReturnRefundMethod.fromWire(fStr("refundMethod")),
    reference = fStr("reference"),
    lines = fMaps("lines").map { m ->
      SalesReturnLine(
        productId = m.fStr("productId"),
        sku = m.fStr("sku"),
        productName = m.fStr("productName"),
        unitOfMeasure = UnitOfMeasure.fromWire(m.fStr("unitOfMeasure")),
        qtyScaled = m.fLong("qtyScaled"),
        unitPriceCents = m.fLong("unitPriceCents"),
        lineRefundCents = m.fLong("lineRefundCents"),
        condition = ReturnItemCondition.fromWire(m.fStr("condition")),
      )
    },
    totalRefundCents = fLong("totalRefundCents"),
    currencyCode = fStr("currencyCode").ifBlank { "USD" },
    reason = fStr("reason"),
    note = fStr("note"),
    actorUid = fStr("actorUid"),
    actorEmail = fStr("actorEmail"),
    idempotencyKey = fStr("idempotencyKey"),
    memberUids = fStrList("memberUids"),
    createdAtEpochMs = fTsMs("createdAt"),
  )

  private fun JsonObject.toPurchaseReturn(storeId: String) = PurchaseReturnRecord(
    id = docId(),
    storeId = fStr("storeId").ifBlank { storeId },
    branchId = fStr("branchId"),
    branchName = fStr("branchName"),
    returnNumber = fStr("returnNumber"),
    supplierId = fStr("supplierId"),
    supplierName = fStr("supplierName"),
    purchaseOrderId = fStr("purchaseOrderId"),
    poNumber = fStr("poNumber"),
    supplierInvoiceId = fNullStr("supplierInvoiceId"),
    refundMethod = ReturnRefundMethod.fromWire(fStr("refundMethod")),
    reference = fStr("reference"),
    lines = fMaps("lines").map { m ->
      PurchaseReturnLine(
        productId = m.fStr("productId"),
        sku = m.fStr("sku"),
        productName = m.fStr("productName"),
        unitOfMeasure = UnitOfMeasure.fromWire(m.fStr("unitOfMeasure")),
        qtyScaled = m.fLong("qtyScaled"),
        unitCostCents = m.fLong("unitCostCents"),
        lineTotalCents = m.fLong("lineTotalCents"),
      )
    },
    totalCreditCents = fLong("totalCreditCents"),
    currencyCode = fStr("currencyCode").ifBlank { "USD" },
    reason = fStr("reason"),
    note = fStr("note"),
    actorUid = fStr("actorUid"),
    actorEmail = fStr("actorEmail"),
    idempotencyKey = fStr("idempotencyKey"),
    memberUids = fStrList("memberUids"),
    createdAtEpochMs = fTsMs("createdAt"),
  )

  private fun JsonObject.toExpense(storeId: String) = ExpenseRecord(
    id = docId(),
    storeId = fStr("storeId").ifBlank { storeId },
    branchId = fStr("branchId"),
    branchName = fStr("branchName"),
    expenseNumber = fStr("expenseNumber"),
    category = ExpenseCategory.fromWire(fStr("category")),
    vendorName = fStr("vendorName"),
    description = fStr("description"),
    amountCents = fLong("amountCents"),
    paymentMethod = PaymentMethod.fromWire(fStr("paymentMethod")),
    reference = fStr("reference"),
    currencyCode = fStr("currencyCode").ifBlank { "USD" },
    actorUid = fStr("actorUid"),
    actorEmail = fStr("actorEmail"),
    idempotencyKey = fStr("idempotencyKey"),
    memberUids = fStrList("memberUids"),
    createdAtEpochMs = fTsMs("createdAt"),
  )

  private fun JsonObject.toCashbookEntry(storeId: String) = CashbookEntry(
    id = docId(),
    storeId = fStr("storeId").ifBlank { storeId },
    branchId = fStr("branchId"),
    branchName = fStr("branchName"),
    businessDate = fStr("businessDate"),
    entryType = CashbookEntryType.fromWire(fStr("entryType")),
    direction = CashbookDirection.fromWire(fStr("direction")),
    method = PaymentMethod.fromWire(fStr("method")),
    amountCents = fLong("amountCents"),
    referenceId = fStr("referenceId"),
    referenceNumber = fStr("referenceNumber"),
    transactionReference = fStr("transactionReference"),
    counterpartyName = fStr("counterpartyName"),
    note = fStr("note"),
    actorUid = fStr("actorUid"),
    actorEmail = fStr("actorEmail"),
    idempotencyKey = fStr("idempotencyKey"),
    memberUids = fStrList("memberUids"),
    createdAtEpochMs = fTsMs("createdAt"),
  )

  private fun JsonObject.toDailyClosing(storeId: String) = DailyClosingRecord(
    id = docId(),
    storeId = fStr("storeId").ifBlank { storeId },
    branchId = fStr("branchId"),
    branchName = fStr("branchName"),
    branchCode = fStr("branchCode"),
    closingNumber = fStr("closingNumber"),
    businessDate = fStr("businessDate"),
    openingCashCents = fLong("openingCashCents"),
    cashInCents = fLong("cashInCents"),
    cashOutCents = fLong("cashOutCents"),
    expectedCashCents = fLong("expectedCashCents"),
    countedCashCents = fLong("countedCashCents"),
    varianceCents = fLong("varianceCents"),
    digitalInCents = fLong("digitalInCents"),
    digitalOutCents = fLong("digitalOutCents"),
    grossSalesCents = fLong("grossSalesCents"),
    salesReturnsCents = fLong("salesReturnsCents"),
    expensesCents = fLong("expensesCents"),
    supplierPaymentsCents = fLong("supplierPaymentsCents"),
    customerCollectionsCents = fLong("customerCollectionsCents"),
    entryCount = fLong("entryCount").toInt(),
    currencyCode = fStr("currencyCode").ifBlank { "USD" },
    note = fStr("note"),
    closedByUid = fStr("closedByUid"),
    closedByEmail = fStr("closedByEmail"),
    idempotencyKey = fStr("idempotencyKey"),
    memberUids = fStrList("memberUids"),
    createdAtEpochMs = fTsMs("createdAt"),
  )
}
