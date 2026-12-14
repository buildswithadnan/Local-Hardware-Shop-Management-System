package com.thsms.shared.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class UnitOfMeasure(
  val code: String,
  val label: String,
  val allowDecimal: Boolean,
) {
  UNIT("UNIT", "Units", allowDecimal = false),
  KG("KG", "Kilograms", allowDecimal = true),
  G("G", "Grams", allowDecimal = true),
  LITER("L", "Liters", allowDecimal = true),
  ML("ML", "Milliliters", allowDecimal = true),
  METER("M", "Meters", allowDecimal = true),
  BOX("BOX", "Boxes", allowDecimal = true);

  companion object {
    fun fromWire(raw: String?): UnitOfMeasure = when (raw?.trim()?.uppercase()) {
      "KG" -> KG
      "G" -> G
      "L", "LITER" -> LITER
      "ML" -> ML
      "M", "METER" -> METER
      "BOX" -> BOX
      else -> UNIT
    }
  }
}

@Serializable
enum class MovementType(val label: String, val wireName: String) {
  OPENING("Opening Stock", "OPENING"),
  RECEIVING("Receiving", "RECEIVING"),
  ADJUSTMENT_IN("Adjustment (+)", "ADJUSTMENT_IN"),
  ADJUSTMENT_OUT("Adjustment (-)", "ADJUSTMENT_OUT"),
  DAMAGED("Damaged Write-Off", "DAMAGED"),
  COUNT_VARIANCE("Count Variance", "COUNT_VARIANCE"),
  TRANSFER_OUT("Transfer Out", "TRANSFER_OUT"),
  TRANSFER_IN("Transfer In", "TRANSFER_IN"),
  SALE("POS Sale", "SALE"),
  SALES_RETURN("Sales Return (+)", "SALES_RETURN"),
  SALES_RETURN_DAMAGED("Damaged Return (Quarantine)", "SALES_RETURN_DAMAGED"),
  PURCHASE_RETURN("Purchase Return (-)", "PURCHASE_RETURN");

  companion object {
    fun fromWire(raw: String?): MovementType =
      entries.firstOrNull { it.wireName.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
        ?: ADJUSTMENT_IN
  }
}

@Serializable
data class Branch(
  val id: String,
  val storeId: String,
  val code: String,
  val name: String,
  val address: String = "",
  val isDefault: Boolean = false,
  val isActive: Boolean = true,
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
  val updatedAtEpochMs: Long = 0L,
)

@Serializable
data class InventoryBalance(
  val id: String,
  val storeId: String,
  val branchId: String,
  val branchName: String,
  val productId: String,
  val sku: String,
  val productName: String,
  val unitOfMeasure: UnitOfMeasure = UnitOfMeasure.UNIT,
  val onHandScaled: Long = 0L,
  val reservedScaled: Long = 0L,
  val damagedScaled: Long = 0L,
  val reorderPointScaled: Long = 0L,
  val weightedAvgCostCents: Long = 0L,
  val valuationCents: Long = 0L,
  val currencyCode: String = "USD",
  val isLowStock: Boolean = false,
  val version: Long = 0L,
  val lastMovementId: String = "",
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
  val updatedAtEpochMs: Long = 0L,
)

@Serializable
data class InventoryMovement(
  val id: String,
  val storeId: String,
  val branchId: String,
  val branchName: String,
  val productId: String,
  val sku: String,
  val productName: String,
  val unitOfMeasure: UnitOfMeasure = UnitOfMeasure.UNIT,
  val type: MovementType,
  val deltaScaled: Long,
  val balanceBeforeScaled: Long,
  val balanceAfterScaled: Long,
  val unitCostCents: Long,
  val wacBeforeCents: Long,
  val wacAfterCents: Long,
  val totalValueDeltaCents: Long,
  val currencyCode: String = "USD",
  val referenceId: String = "",
  val reason: String = "",
  val note: String = "",
  val actorUid: String,
  val actorEmail: String,
  val idempotencyKey: String = "",
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
)

@Serializable
data class StockCountRecord(
  val id: String,
  val storeId: String,
  val branchId: String,
  val branchName: String,
  val productId: String,
  val sku: String,
  val productName: String,
  val unitOfMeasure: UnitOfMeasure = UnitOfMeasure.UNIT,
  val expectedScaled: Long,
  val countedScaled: Long,
  val varianceScaled: Long,
  val unitCostCents: Long,
  val varianceValueCents: Long,
  val currencyCode: String = "USD",
  val note: String = "",
  val movementId: String = "",
  val actorUid: String,
  val actorEmail: String,
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
)

@Serializable
data class StockTransferRecord(
  val id: String,
  val storeId: String,
  val fromBranchId: String,
  val fromBranchName: String,
  val toBranchId: String,
  val toBranchName: String,
  val productId: String,
  val sku: String,
  val productName: String,
  val unitOfMeasure: UnitOfMeasure = UnitOfMeasure.UNIT,
  val qtyScaled: Long,
  val unitCostCents: Long,
  val totalValueCents: Long,
  val currencyCode: String = "USD",
  val note: String = "",
  val outMovementId: String = "",
  val inMovementId: String = "",
  val actorUid: String,
  val actorEmail: String,
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
)

@Serializable
data class ReconciliationMismatch(
  val productId: String,
  val sku: String,
  val productName: String,
  val balanceOnHandScaled: Long,
  val ledgerSumScaled: Long,
  val deltaScaled: Long,
  val expectedValuationCents: Long,
  val recordedValuationCents: Long,
)

@Serializable
data class ReconciliationReport(
  val id: String,
  val storeId: String,
  val branchId: String,
  val branchName: String,
  val checkedBalanceCount: Int,
  val checkedMovementCount: Int,
  val isClean: Boolean,
  val discrepancies: List<ReconciliationMismatch> = emptyList(),
  val actorUid: String,
  val actorEmail: String,
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
)

@Serializable
data class InventorySyncSnapshot(
  val branches: List<Branch> = emptyList(),
  val balances: List<InventoryBalance> = emptyList(),
  val movements: List<InventoryMovement> = emptyList(),
  val stockCounts: List<StockCountRecord> = emptyList(),
  val stockTransfers: List<StockTransferRecord> = emptyList(),
  val reconciliations: List<ReconciliationReport> = emptyList(),
)

@Serializable
data class InventoryValuationSummary(
  val totalProducts: Int = 0,
  val totalOnHandScaled: Long = 0L,
  val totalDamagedScaled: Long = 0L,
  val totalValuationCents: Long = 0L,
  val lowStockCount: Int = 0,
  val currencyCode: String = "USD",
)
