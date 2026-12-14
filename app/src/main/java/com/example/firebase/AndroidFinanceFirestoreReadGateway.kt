package com.example.firebase

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await

/**
 * Strictly read-only Android Firestore gateway for Phase 5 suppliers, POs,
 * supplier invoices/payments/ledgers, returns, expenses, cashbook, and daily closings.
 */
class AndroidFinanceFirestoreReadGateway(
  private val db: FirebaseFirestore,
) : FinanceReadGateway {
  constructor(context: Context) : this(
    FirebaseFirestore.getInstance(
      context.applicationContext.getString(R.string.firestore_database_id)
    )
  )

  private fun requireUid(): String =
    Firebase.auth.currentUser?.uid
      ?: throw IllegalStateException("User must be signed in before reading finance records.")

  override suspend fun fetchFinanceSnapshot(
    session: AuthSession,
    store: Store,
  ): AppResult<FinanceSyncSnapshot> {
    val uid = runCatching { requireUid() }.getOrElse {
      return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated"))
    }
    val storeRef = db.collection("stores").document(store.id)
    return try {
      coroutineScope {
        val supDef = async { storeRef.collection("suppliers").whereArrayContains("memberUids", uid).get().await() }
        val poDef = async { storeRef.collection("purchase_orders").whereArrayContains("memberUids", uid).get().await() }
        val sinvDef = async { storeRef.collection("supplier_invoices").whereArrayContains("memberUids", uid).get().await() }
        val spayDef = async { storeRef.collection("supplier_payments").whereArrayContains("memberUids", uid).get().await() }
        val sledDef = async { storeRef.collection("supplier_ledger").whereArrayContains("memberUids", uid).get().await() }
        val sretDef = async { storeRef.collection("sales_returns").whereArrayContains("memberUids", uid).get().await() }
        val pretDef = async { storeRef.collection("purchase_returns").whereArrayContains("memberUids", uid).get().await() }
        val expDef = async { storeRef.collection("expenses").whereArrayContains("memberUids", uid).get().await() }
        val cbDef = async { storeRef.collection("cashbook_entries").whereArrayContains("memberUids", uid).get().await() }
        val dcDef = async { storeRef.collection("daily_closings").whereArrayContains("memberUids", uid).get().await() }

        AppResult.Success(
          FinanceSyncSnapshot(
            suppliers = supDef.await().documents.map { it.toSupplier(store.id) }.sortedBy { it.name.lowercase() },
            purchaseOrders = poDef.await().documents.map { it.toPo(store.id) }.sortedByDescending { it.createdAtEpochMs },
            supplierInvoices = sinvDef.await().documents.map { it.toSupplierInvoice(store.id) }.sortedByDescending { it.createdAtEpochMs },
            supplierPayments = spayDef.await().documents.map { it.toSupplierPayment(store.id) }.sortedByDescending { it.createdAtEpochMs },
            supplierLedger = sledDef.await().documents.map { it.toSupplierLedger(store.id) }.sortedByDescending { it.createdAtEpochMs },
            salesReturns = sretDef.await().documents.map { it.toSalesReturn(store.id) }.sortedByDescending { it.createdAtEpochMs },
            purchaseReturns = pretDef.await().documents.map { it.toPurchaseReturn(store.id) }.sortedByDescending { it.createdAtEpochMs },
            expenses = expDef.await().documents.map { it.toExpense(store.id) }.sortedByDescending { it.createdAtEpochMs },
            cashbookEntries = cbDef.await().documents.map { it.toCashbookEntry(store.id) }.sortedByDescending { it.createdAtEpochMs },
            dailyClosings = dcDef.await().documents.map { it.toDailyClosing(store.id) }.sortedByDescending { it.createdAtEpochMs },
          )
        )
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.LIST, "stores/${store.id}/cashbook_entries")
      val msg = e.localizedMessage ?: "Failed to read finance data from Firestore"
      if (e is FirebaseFirestoreException && e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
        AppResult.Failure(AppError.Authorization(msg, e))
      } else {
        AppResult.Failure(AppError.Network(msg, e))
      }
    }
  }

  private fun DocumentSnapshot.str(key: String): String = getString(key).orEmpty()
  private fun DocumentSnapshot.lng(key: String): Long = (get(key) as? Number)?.toLong() ?: 0L
  private fun DocumentSnapshot.uids(): List<String> =
    (get("memberUids") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
  private fun DocumentSnapshot.tsMs(key: String): Long = getTimestamp(key)?.toDate()?.time ?: 0L
  private fun DocumentSnapshot.maps(key: String): List<Map<*, *>> =
    (get(key) as? List<*>)?.mapNotNull { it as? Map<*, *> }.orEmpty()

  private fun DocumentSnapshot.toSupplier(defaultStoreId: String) = Supplier(
    id = id,
    storeId = str("storeId").ifBlank { defaultStoreId },
    name = str("name"),
    contactName = str("contactName"),
    phone = str("phone"),
    email = str("email"),
    address = str("address"),
    taxId = str("taxId"),
    paymentTermsDays = lng("paymentTermsDays").toInt().takeIf { get("paymentTermsDays") != null } ?: 30,
    payableBalanceCents = lng("payableBalanceCents"),
    totalPurchasedCents = lng("totalPurchasedCents"),
    notes = str("notes"),
    isActive = getBoolean("isActive") ?: true,
    memberUids = uids(),
    createdAtEpochMs = tsMs("createdAt"),
    updatedAtEpochMs = tsMs("updatedAt"),
  )

  private fun DocumentSnapshot.toPo(defaultStoreId: String) = PurchaseOrder(
    id = id,
    storeId = str("storeId").ifBlank { defaultStoreId },
    branchId = str("branchId"),
    branchName = str("branchName"),
    branchCode = str("branchCode"),
    poNumber = str("poNumber"),
    sequenceNumber = lng("sequenceNumber"),
    supplierId = str("supplierId"),
    supplierName = str("supplierName"),
    status = PurchaseOrderStatus.fromWire(str("status")),
    lines = maps("lines").map { m ->
      PurchaseOrderLine(
        productId = m["productId"]?.toString().orEmpty(),
        sku = m["sku"]?.toString().orEmpty(),
        productName = m["productName"]?.toString().orEmpty(),
        unitOfMeasure = UnitOfMeasure.fromWire(m["unitOfMeasure"]?.toString()),
        orderedScaled = (m["orderedScaled"] as? Number)?.toLong() ?: 0L,
        receivedScaled = (m["receivedScaled"] as? Number)?.toLong() ?: 0L,
        returnedScaled = (m["returnedScaled"] as? Number)?.toLong() ?: 0L,
        unitCostCents = (m["unitCostCents"] as? Number)?.toLong() ?: 0L,
        lineTotalCents = (m["lineTotalCents"] as? Number)?.toLong() ?: 0L,
      )
    },
    subtotalCents = lng("subtotalCents"),
    taxCents = lng("taxCents"),
    totalCents = lng("totalCents"),
    receivedTotalCents = lng("receivedTotalCents"),
    note = str("note"),
    actorUid = str("actorUid"),
    actorEmail = str("actorEmail"),
    idempotencyKey = str("idempotencyKey"),
    memberUids = uids(),
    createdAtEpochMs = tsMs("createdAt"),
    updatedAtEpochMs = tsMs("updatedAt"),
  )

  private fun DocumentSnapshot.toSupplierInvoice(defaultStoreId: String) = SupplierInvoice(
    id = id,
    storeId = str("storeId").ifBlank { defaultStoreId },
    branchId = str("branchId"),
    branchName = str("branchName"),
    supplierId = str("supplierId"),
    supplierName = str("supplierName"),
    purchaseOrderId = getString("purchaseOrderId")?.takeIf { it.isNotBlank() },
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
    memberUids = uids(),
    createdAtEpochMs = tsMs("createdAt"),
    updatedAtEpochMs = tsMs("updatedAt"),
  )

  private fun DocumentSnapshot.toSupplierPayment(defaultStoreId: String) = SupplierPaymentRecord(
    id = id,
    storeId = str("storeId").ifBlank { defaultStoreId },
    branchId = str("branchId"),
    supplierId = str("supplierId"),
    supplierName = str("supplierName"),
    method = PaymentMethod.fromWire(str("method")),
    amountCents = lng("amountCents"),
    allocatedCents = lng("allocatedCents"),
    reference = str("reference"),
    allocations = maps("allocations").map { m ->
      PaymentAllocation(
        targetInvoiceId = (m["targetId"] ?: m["targetInvoiceId"])?.toString().orEmpty(),
        invoiceNumber = (m["targetNumber"] ?: m["invoiceNumber"])?.toString().orEmpty(),
        amountCents = (m["amountCents"] as? Number)?.toLong() ?: 0L,
      )
    },
    note = str("note"),
    actorUid = str("actorUid"),
    actorEmail = str("actorEmail"),
    idempotencyKey = str("idempotencyKey"),
    memberUids = uids(),
    createdAtEpochMs = tsMs("createdAt"),
  )

  private fun DocumentSnapshot.toSupplierLedger(defaultStoreId: String) = SupplierLedgerEntry(
    id = id,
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
    memberUids = uids(),
    createdAtEpochMs = tsMs("createdAt"),
  )

  private fun DocumentSnapshot.toSalesReturn(defaultStoreId: String) = SalesReturnRecord(
    id = id,
    storeId = str("storeId").ifBlank { defaultStoreId },
    branchId = str("branchId"),
    branchName = str("branchName"),
    returnNumber = str("returnNumber"),
    invoiceId = str("invoiceId"),
    invoiceNumber = str("invoiceNumber"),
    customerId = getString("customerId")?.takeIf { it.isNotBlank() },
    customerName = str("customerName").ifBlank { "Walk-in Customer" },
    refundMethod = ReturnRefundMethod.fromWire(str("refundMethod")),
    reference = str("reference"),
    lines = maps("lines").map { m ->
      SalesReturnLine(
        productId = m["productId"]?.toString().orEmpty(),
        sku = m["sku"]?.toString().orEmpty(),
        productName = m["productName"]?.toString().orEmpty(),
        unitOfMeasure = UnitOfMeasure.fromWire(m["unitOfMeasure"]?.toString()),
        qtyScaled = (m["qtyScaled"] as? Number)?.toLong() ?: 0L,
        unitPriceCents = (m["unitPriceCents"] as? Number)?.toLong() ?: 0L,
        lineRefundCents = (m["lineRefundCents"] as? Number)?.toLong() ?: 0L,
        condition = ReturnItemCondition.fromWire(m["condition"]?.toString()),
      )
    },
    totalRefundCents = lng("totalRefundCents"),
    currencyCode = str("currencyCode").ifBlank { "USD" },
    reason = str("reason"),
    note = str("note"),
    actorUid = str("actorUid"),
    actorEmail = str("actorEmail"),
    idempotencyKey = str("idempotencyKey"),
    memberUids = uids(),
    createdAtEpochMs = tsMs("createdAt"),
  )

  private fun DocumentSnapshot.toPurchaseReturn(defaultStoreId: String) = PurchaseReturnRecord(
    id = id,
    storeId = str("storeId").ifBlank { defaultStoreId },
    branchId = str("branchId"),
    branchName = str("branchName"),
    returnNumber = str("returnNumber"),
    supplierId = str("supplierId"),
    supplierName = str("supplierName"),
    purchaseOrderId = str("purchaseOrderId"),
    poNumber = str("poNumber"),
    supplierInvoiceId = getString("supplierInvoiceId")?.takeIf { it.isNotBlank() },
    refundMethod = ReturnRefundMethod.fromWire(str("refundMethod")),
    reference = str("reference"),
    lines = maps("lines").map { m ->
      PurchaseReturnLine(
        productId = m["productId"]?.toString().orEmpty(),
        sku = m["sku"]?.toString().orEmpty(),
        productName = m["productName"]?.toString().orEmpty(),
        unitOfMeasure = UnitOfMeasure.fromWire(m["unitOfMeasure"]?.toString()),
        qtyScaled = (m["qtyScaled"] as? Number)?.toLong() ?: 0L,
        unitCostCents = (m["unitCostCents"] as? Number)?.toLong() ?: 0L,
        lineTotalCents = (m["lineTotalCents"] as? Number)?.toLong() ?: 0L,
      )
    },
    totalCreditCents = lng("totalCreditCents"),
    currencyCode = str("currencyCode").ifBlank { "USD" },
    reason = str("reason"),
    note = str("note"),
    actorUid = str("actorUid"),
    actorEmail = str("actorEmail"),
    idempotencyKey = str("idempotencyKey"),
    memberUids = uids(),
    createdAtEpochMs = tsMs("createdAt"),
  )

  private fun DocumentSnapshot.toExpense(defaultStoreId: String) = ExpenseRecord(
    id = id,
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
    memberUids = uids(),
    createdAtEpochMs = tsMs("createdAt"),
  )

  private fun DocumentSnapshot.toCashbookEntry(defaultStoreId: String) = CashbookEntry(
    id = id,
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
    memberUids = uids(),
    createdAtEpochMs = tsMs("createdAt"),
  )

  private fun DocumentSnapshot.toDailyClosing(defaultStoreId: String) = DailyClosingRecord(
    id = id,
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
    entryCount = lng("entryCount").toInt(),
    currencyCode = str("currencyCode").ifBlank { "USD" },
    note = str("note"),
    closedByUid = str("closedByUid"),
    closedByEmail = str("closedByEmail"),
    idempotencyKey = str("idempotencyKey"),
    memberUids = uids(),
    createdAtEpochMs = tsMs("createdAt"),
  )
}
