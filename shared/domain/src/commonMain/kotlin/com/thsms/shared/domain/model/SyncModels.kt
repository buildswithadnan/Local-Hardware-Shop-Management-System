package com.thsms.shared.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class SyncOperationType(val label: String) {
  CREATE_SALE("POS Sale"),
  CUSTOMER_PAYMENT("Customer Payment"),
  RECEIVE_STOCK("Stock Receiving"),
  ADJUST_STOCK("Stock Adjustment"),
  DAMAGED_STOCK("Damaged Write-Off"),
  STOCK_COUNT("Stock Count"),
  TRANSFER_STOCK("Stock Transfer"),
  CREATE_PURCHASE_ORDER("Purchase Order"),
  RECEIVE_PURCHASE_ORDER("Receive PO"),
  CREATE_SUPPLIER_INVOICE("Supplier Bill"),
  RECORD_SUPPLIER_PAYMENT("Supplier Payment"),
  CREATE_SALES_RETURN("Sales Return"),
  CREATE_PURCHASE_RETURN("Purchase Return"),
  RECORD_EXPENSE("Operating Expense"),
  CASHBOOK_ADJUSTMENT("Cashbook Entry"),
  CLOSE_DAILY_REGISTER("Daily Closing");

  companion object {
    fun fromWire(raw: String?): SyncOperationType =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: RECORD_EXPENSE
  }
}

@Serializable
enum class SyncOperationStatus(val label: String) {
  PENDING("Queued"),
  SYNCING("Syncing"),
  CONFLICT("Conflict"),
  FAILED("Retry Needed");

  companion object {
    fun fromWire(raw: String?): SyncOperationStatus =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: PENDING
  }
}

@Serializable
enum class SyncConflictType(val label: String) {
  NONE("None"),
  INSUFFICIENT_STOCK("Stock Conflict"),
  CREDIT_LIMIT("Credit Limit Exceeded"),
  DUPLICATE_OR_CLOSED("Already Closed / Duplicate"),
  VALIDATION_OR_STATE("State Conflict");

  companion object {
    fun fromWire(raw: String?): SyncConflictType =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NONE
  }
}

@Serializable
data class StockConflictLine(
  val productId: String,
  val sku: String = "",
  val productName: String,
  val unitOfMeasure: UnitOfMeasure = UnitOfMeasure.UNIT,
  val requestedScaled: Long,
  val availableOnServerScaled: Long,
)

@Serializable
data class SyncConflictDetails(
  val conflictType: SyncConflictType = SyncConflictType.NONE,
  val serverMessage: String = "",
  val branchId: String = "",
  val affectedLines: List<StockConflictLine> = emptyList(),
  val canAutoAdjustToAvailable: Boolean = false,
)

@Serializable
data class CustomerPaymentQueuePayload(
  val customerId: String,
  val invoiceId: String? = null,
  val amountCents: Long,
  val method: PaymentMethod,
  val reference: String = "",
  val note: String = "",
  val idempotencyKey: String,
  val allocations: List<PaymentAllocationInput> = emptyList(),
)

@Serializable
data class ReceiveStockQueuePayload(
  val branchId: String,
  val productId: String,
  val qtyScaled: Long,
  val unitCostCents: Long,
  val reorderPointScaled: Long? = null,
  val unitOfMeasure: UnitOfMeasure,
  val note: String = "",
  val idempotencyKey: String,
)

@Serializable
data class AdjustStockQueuePayload(
  val branchId: String,
  val productId: String,
  val deltaScaled: Long,
  val unitOfMeasure: UnitOfMeasure,
  val reason: String,
  val note: String = "",
  val idempotencyKey: String,
)

@Serializable
data class DamagedStockQueuePayload(
  val branchId: String,
  val productId: String,
  val qtyScaled: Long,
  val deductFromOnHand: Boolean,
  val unitOfMeasure: UnitOfMeasure,
  val reason: String,
  val note: String = "",
  val idempotencyKey: String,
)

@Serializable
data class StockCountQueuePayload(
  val branchId: String,
  val productId: String,
  val countedScaled: Long,
  val unitOfMeasure: UnitOfMeasure,
  val note: String = "",
  val idempotencyKey: String,
)

@Serializable
data class TransferStockQueuePayload(
  val fromBranchId: String,
  val toBranchId: String,
  val productId: String,
  val qtyScaled: Long,
  val note: String = "",
  val idempotencyKey: String,
)

@Serializable
data class PendingSyncOperation(
  val id: String,
  val storeId: String,
  val branchId: String,
  val operationType: SyncOperationType,
  val idempotencyKey: String,
  val payloadJson: String,
  val summaryTitle: String,
  val summarySubtitle: String,
  val status: SyncOperationStatus = SyncOperationStatus.PENDING,
  val attemptCount: Int = 0,
  val nextRetryAtEpochMs: Long = 0L,
  val conflictType: SyncConflictType = SyncConflictType.NONE,
  val conflictDetails: SyncConflictDetails? = null,
  val lastError: String = "",
  val actorUid: String = "",
  val createdAtEpochMs: Long = 0L,
  val updatedAtEpochMs: Long = 0L,
)

@Serializable
data class SyncCheckpoint(
  val storeId: String,
  val deviceId: String = "",
  val lastPullAtEpochMs: Long = 0L,
  val lastPushAtEpochMs: Long = 0L,
  val lastSyncStatus: String = "IDLE",
  val lastSyncMessage: String = "",
  val pendingCount: Int = 0,
  val conflictCount: Int = 0,
)

@Serializable
data class SyncPassReport(
  val processedCount: Int = 0,
  val succeededCount: Int = 0,
  val deferredNetworkCount: Int = 0,
  val conflictCount: Int = 0,
  val failedCount: Int = 0,
  val snapshotRefreshed: Boolean = false,
  val message: String = "",
)
