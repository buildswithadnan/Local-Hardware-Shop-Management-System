package com.thsms.shared.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class Supplier(
  val id: String,
  val storeId: String,
  val name: String,
  val contactName: String = "",
  val phone: String = "",
  val email: String = "",
  val address: String = "",
  val taxId: String = "",
  val paymentTermsDays: Int = 30,
  val payableBalanceCents: Long = 0L,
  val totalPurchasedCents: Long = 0L,
  val notes: String = "",
  val isActive: Boolean = true,
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
  val updatedAtEpochMs: Long = 0L,
)

@Serializable
enum class PurchaseOrderStatus(val label: String) {
  ORDERED("Ordered"),
  PARTIALLY_RECEIVED("Partial Receipt"),
  RECEIVED("Received"),
  CANCELLED("Cancelled");

  companion object {
    fun fromWire(raw: String?): PurchaseOrderStatus =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: ORDERED
  }
}

@Serializable
data class PurchaseOrderLine(
  val productId: String,
  val sku: String,
  val productName: String,
  val unitOfMeasure: UnitOfMeasure = UnitOfMeasure.UNIT,
  val orderedScaled: Long,
  val receivedScaled: Long = 0L,
  val returnedScaled: Long = 0L,
  val unitCostCents: Long,
  val lineTotalCents: Long,
) {
  val remainingToReceiveScaled: Long
    get() = (orderedScaled - receivedScaled).coerceAtLeast(0L)

  val returnableScaled: Long
    get() = (receivedScaled - returnedScaled).coerceAtLeast(0L)
}

@Serializable
data class PurchaseOrder(
  val id: String,
  val storeId: String,
  val branchId: String,
  val branchName: String,
  val branchCode: String,
  val poNumber: String,
  val sequenceNumber: Long,
  val supplierId: String,
  val supplierName: String,
  val status: PurchaseOrderStatus = PurchaseOrderStatus.ORDERED,
  val lines: List<PurchaseOrderLine> = emptyList(),
  val subtotalCents: Long = 0L,
  val taxCents: Long = 0L,
  val totalCents: Long = 0L,
  val receivedTotalCents: Long = 0L,
  val note: String = "",
  val actorUid: String = "",
  val actorEmail: String = "",
  val idempotencyKey: String = "",
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
  val updatedAtEpochMs: Long = 0L,
)

@Serializable
enum class SupplierInvoiceStatus(val label: String) {
  OPEN("Open"),
  PARTIAL("Partial"),
  PAID("Paid");

  companion object {
    fun fromWire(raw: String?): SupplierInvoiceStatus = when (raw?.trim()?.uppercase()) {
      "PARTIAL" -> PARTIAL
      "PAID" -> PAID
      else -> OPEN
    }
  }
}

@Serializable
data class SupplierInvoice(
  val id: String,
  val storeId: String,
  val branchId: String,
  val branchName: String,
  val supplierId: String,
  val supplierName: String,
  val purchaseOrderId: String? = null,
  val poNumber: String = "",
  val invoiceNumber: String,
  val vendorInvoiceNumber: String = "",
  val subtotalCents: Long = 0L,
  val taxCents: Long = 0L,
  val totalCents: Long = 0L,
  val paidCents: Long = 0L,
  val dueCents: Long = 0L,
  val currencyCode: String = "USD",
  val status: SupplierInvoiceStatus = SupplierInvoiceStatus.OPEN,
  val note: String = "",
  val actorUid: String = "",
  val actorEmail: String = "",
  val idempotencyKey: String = "",
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
  val updatedAtEpochMs: Long = 0L,
)

@Serializable
data class PaymentAllocation(
  val targetInvoiceId: String,
  val invoiceNumber: String,
  val amountCents: Long,
)

@Serializable
data class PaymentAllocationInput(
  val invoiceId: String,
  val amountCents: Long,
)

@Serializable
data class SupplierPaymentRecord(
  val id: String,
  val storeId: String,
  val branchId: String = "",
  val supplierId: String,
  val supplierName: String,
  val method: PaymentMethod = PaymentMethod.DIGITAL,
  val amountCents: Long,
  val allocatedCents: Long = amountCents,
  val reference: String = "",
  val allocations: List<PaymentAllocation> = emptyList(),
  val note: String = "",
  val actorUid: String = "",
  val actorEmail: String = "",
  val idempotencyKey: String = "",
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
)

@Serializable
data class SupplierLedgerEntry(
  val id: String,
  val storeId: String,
  val supplierId: String,
  val supplierName: String,
  val referenceId: String = "",
  val referenceNumber: String = "",
  val entryType: String,
  val deltaCents: Long,
  val balanceAfterCents: Long,
  val paymentMethod: String = "",
  val reference: String = "",
  val note: String = "",
  val actorUid: String = "",
  val actorEmail: String = "",
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
)

@Serializable
enum class ReturnItemCondition(val label: String) {
  RESELLABLE("Resellable (Restock)"),
  DAMAGED("Damaged (Quarantine)");

  companion object {
    fun fromWire(raw: String?): ReturnItemCondition = when (raw?.trim()?.uppercase()) {
      "DAMAGED" -> DAMAGED
      else -> RESELLABLE
    }
  }
}

@Serializable
enum class ReturnRefundMethod(val label: String) {
  CASH("Cash Refund"),
  DIGITAL("Digital Refund"),
  CUSTOMER_CREDIT("Customer Credit"),
  SUPPLIER_CREDIT("Supplier Debit/Credit");

  companion object {
    fun fromWire(raw: String?): ReturnRefundMethod =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: CASH
  }
}

@Serializable
data class SalesReturnLine(
  val productId: String,
  val sku: String,
  val productName: String,
  val unitOfMeasure: UnitOfMeasure = UnitOfMeasure.UNIT,
  val qtyScaled: Long,
  val unitPriceCents: Long,
  val lineRefundCents: Long,
  val condition: ReturnItemCondition = ReturnItemCondition.RESELLABLE,
)

@Serializable
data class SalesReturnLineInput(
  val productId: String,
  val qtyScaled: Long,
  val condition: ReturnItemCondition = ReturnItemCondition.RESELLABLE,
)

@Serializable
data class SalesReturnRecord(
  val id: String,
  val storeId: String,
  val branchId: String,
  val branchName: String,
  val returnNumber: String,
  val invoiceId: String,
  val invoiceNumber: String,
  val customerId: String? = null,
  val customerName: String = "Walk-in Customer",
  val refundMethod: ReturnRefundMethod = ReturnRefundMethod.CASH,
  val reference: String = "",
  val lines: List<SalesReturnLine> = emptyList(),
  val totalRefundCents: Long = 0L,
  val currencyCode: String = "USD",
  val reason: String = "",
  val note: String = "",
  val actorUid: String = "",
  val actorEmail: String = "",
  val idempotencyKey: String = "",
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
)

@Serializable
data class PurchaseReturnLine(
  val productId: String,
  val sku: String,
  val productName: String,
  val unitOfMeasure: UnitOfMeasure = UnitOfMeasure.UNIT,
  val qtyScaled: Long,
  val unitCostCents: Long,
  val lineTotalCents: Long,
)

@Serializable
data class PurchaseReturnLineInput(
  val productId: String,
  val qtyScaled: Long,
)

@Serializable
data class PurchaseReturnRecord(
  val id: String,
  val storeId: String,
  val branchId: String,
  val branchName: String,
  val returnNumber: String,
  val supplierId: String,
  val supplierName: String,
  val purchaseOrderId: String,
  val poNumber: String,
  val supplierInvoiceId: String? = null,
  val refundMethod: ReturnRefundMethod = ReturnRefundMethod.SUPPLIER_CREDIT,
  val reference: String = "",
  val lines: List<PurchaseReturnLine> = emptyList(),
  val totalCreditCents: Long = 0L,
  val currencyCode: String = "USD",
  val reason: String = "",
  val note: String = "",
  val actorUid: String = "",
  val actorEmail: String = "",
  val idempotencyKey: String = "",
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
)

@Serializable
enum class ExpenseCategory(val label: String) {
  RENT("Rent"),
  UTILITIES("Utilities"),
  PAYROLL("Payroll"),
  SUPPLIES("Store Supplies"),
  SHIPPING("Freight & Delivery"),
  MARKETING("Marketing"),
  MAINTENANCE("Maintenance"),
  OTHER("Other");

  companion object {
    fun fromWire(raw: String?): ExpenseCategory =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: OTHER
  }
}

@Serializable
data class ExpenseRecord(
  val id: String,
  val storeId: String,
  val branchId: String,
  val branchName: String,
  val expenseNumber: String,
  val category: ExpenseCategory = ExpenseCategory.OTHER,
  val vendorName: String = "",
  val description: String = "",
  val amountCents: Long = 0L,
  val paymentMethod: PaymentMethod = PaymentMethod.CASH,
  val reference: String = "",
  val currencyCode: String = "USD",
  val actorUid: String = "",
  val actorEmail: String = "",
  val idempotencyKey: String = "",
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
)

@Serializable
enum class CashbookDirection(val label: String) {
  IN("Cash In (+)"),
  OUT("Cash Out (-)");

  companion object {
    fun fromWire(raw: String?): CashbookDirection = when (raw?.trim()?.uppercase()) {
      "OUT" -> OUT
      else -> IN
    }
  }
}

@Serializable
enum class CashbookEntryType(val label: String) {
  SALE_IN("POS Sale"),
  CUSTOMER_PAYMENT_IN("Customer Payment"),
  SUPPLIER_PAYMENT_OUT("Supplier Payment"),
  SALES_RETURN_OUT("Sales Return Refund"),
  PURCHASE_RETURN_IN("Purchase Return Refund"),
  EXPENSE_OUT("Operating Expense"),
  OPENING_FLOAT("Opening Float"),
  CASH_IN("Cash Drawer Deposit"),
  CASH_OUT("Cash Drawer Drop");

  companion object {
    fun fromWire(raw: String?): CashbookEntryType =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: CASH_IN
  }
}

@Serializable
data class CashbookEntry(
  val id: String,
  val storeId: String,
  val branchId: String,
  val branchName: String,
  val businessDate: String = "",
  val entryType: CashbookEntryType = CashbookEntryType.SALE_IN,
  val direction: CashbookDirection = CashbookDirection.IN,
  val method: PaymentMethod = PaymentMethod.CASH,
  val amountCents: Long = 0L,
  val referenceId: String = "",
  val referenceNumber: String = "",
  val transactionReference: String = "",
  val counterpartyName: String = "",
  val note: String = "",
  val actorUid: String = "",
  val actorEmail: String = "",
  val idempotencyKey: String = "",
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
)

@Serializable
data class DailyClosingRecord(
  val id: String,
  val storeId: String,
  val branchId: String,
  val branchName: String,
  val branchCode: String,
  val closingNumber: String,
  val businessDate: String,
  val openingCashCents: Long = 0L,
  val cashInCents: Long = 0L,
  val cashOutCents: Long = 0L,
  val expectedCashCents: Long = 0L,
  val countedCashCents: Long = 0L,
  val varianceCents: Long = 0L,
  val digitalInCents: Long = 0L,
  val digitalOutCents: Long = 0L,
  val grossSalesCents: Long = 0L,
  val salesReturnsCents: Long = 0L,
  val expensesCents: Long = 0L,
  val supplierPaymentsCents: Long = 0L,
  val customerCollectionsCents: Long = 0L,
  val entryCount: Int = 0,
  val currencyCode: String = "USD",
  val note: String = "",
  val closedByUid: String = "",
  val closedByEmail: String = "",
  val idempotencyKey: String = "",
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
)

@Serializable
data class CreatePurchaseOrderLineInput(
  val productId: String,
  val orderedScaled: Long,
  val unitCostCents: Long,
)

@Serializable
data class CreatePurchaseOrderRequest(
  val branchId: String,
  val supplierId: String,
  val lines: List<CreatePurchaseOrderLineInput>,
  val taxCents: Long = 0L,
  val note: String = "",
  val idempotencyKey: String,
)

@Serializable
data class ReceivePurchaseOrderLineInput(
  val productId: String,
  val receiveScaled: Long,
  val unitCostCents: Long? = null,
)

@Serializable
data class ReceivePurchaseOrderRequest(
  val purchaseOrderId: String,
  val lines: List<ReceivePurchaseOrderLineInput>,
  val autoCreateInvoice: Boolean = false,
  val vendorInvoiceNumber: String = "",
  val invoiceTaxCents: Long = 0L,
  val note: String = "",
  val idempotencyKey: String,
)

@Serializable
data class CreateSupplierInvoiceRequest(
  val branchId: String,
  val supplierId: String,
  val purchaseOrderId: String? = null,
  val vendorInvoiceNumber: String,
  val subtotalCents: Long,
  val taxCents: Long = 0L,
  val note: String = "",
  val idempotencyKey: String,
)

@Serializable
data class RecordSupplierPaymentRequest(
  val branchId: String,
  val supplierId: String,
  val amountCents: Long,
  val method: PaymentMethod,
  val reference: String,
  val allocations: List<PaymentAllocationInput> = emptyList(),
  val autoAllocateFifo: Boolean = true,
  val note: String = "",
  val idempotencyKey: String,
)

@Serializable
data class CreateSalesReturnRequest(
  val invoiceId: String,
  val lines: List<SalesReturnLineInput>,
  val refundMethod: ReturnRefundMethod,
  val reference: String = "",
  val reason: String,
  val note: String = "",
  val idempotencyKey: String,
)

@Serializable
data class CreatePurchaseReturnRequest(
  val purchaseOrderId: String,
  val supplierInvoiceId: String? = null,
  val lines: List<PurchaseReturnLineInput>,
  val refundMethod: ReturnRefundMethod = ReturnRefundMethod.SUPPLIER_CREDIT,
  val reference: String = "",
  val reason: String,
  val note: String = "",
  val idempotencyKey: String,
)

@Serializable
data class RecordExpenseRequest(
  val branchId: String,
  val category: ExpenseCategory,
  val vendorName: String,
  val description: String,
  val amountCents: Long,
  val paymentMethod: PaymentMethod,
  val reference: String,
  val idempotencyKey: String,
)

@Serializable
data class RecordCashbookAdjustmentRequest(
  val branchId: String,
  val entryType: CashbookEntryType,
  val method: PaymentMethod = PaymentMethod.CASH,
  val amountCents: Long,
  val transactionReference: String,
  val counterpartyName: String = "",
  val note: String = "",
  val businessDate: String = "",
  val idempotencyKey: String,
)

@Serializable
data class CloseDailyRegisterRequest(
  val branchId: String,
  val businessDate: String,
  val openingCashCents: Long,
  val countedCashCents: Long,
  val note: String = "",
  val idempotencyKey: String,
)

@Serializable
data class FinanceSyncSnapshot(
  val suppliers: List<Supplier> = emptyList(),
  val purchaseOrders: List<PurchaseOrder> = emptyList(),
  val supplierInvoices: List<SupplierInvoice> = emptyList(),
  val supplierPayments: List<SupplierPaymentRecord> = emptyList(),
  val supplierLedger: List<SupplierLedgerEntry> = emptyList(),
  val salesReturns: List<SalesReturnRecord> = emptyList(),
  val purchaseReturns: List<PurchaseReturnRecord> = emptyList(),
  val expenses: List<ExpenseRecord> = emptyList(),
  val cashbookEntries: List<CashbookEntry> = emptyList(),
  val dailyClosings: List<DailyClosingRecord> = emptyList(),
)
