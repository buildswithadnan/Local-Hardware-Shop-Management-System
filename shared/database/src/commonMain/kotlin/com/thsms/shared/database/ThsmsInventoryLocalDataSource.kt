package com.thsms.shared.database

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.database.sqldelight.BranchRecord
import com.thsms.shared.database.sqldelight.InventoryBalanceRecord
import com.thsms.shared.database.sqldelight.InventoryMovementRecord
import com.thsms.shared.database.sqldelight.StockCountRecord as SqlStockCountRecord
import com.thsms.shared.database.sqldelight.StockTransferRecord as SqlStockTransferRecord
import com.thsms.shared.domain.model.Branch
import com.thsms.shared.domain.model.InventoryBalance
import com.thsms.shared.domain.model.InventoryMovement
import com.thsms.shared.domain.model.InventorySyncSnapshot
import com.thsms.shared.domain.model.MovementType
import com.thsms.shared.domain.model.StockCountRecord
import com.thsms.shared.domain.model.StockTransferRecord
import com.thsms.shared.domain.model.UnitOfMeasure
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class ThsmsInventoryLocalDataSource(
  localDataSource: ThsmsLocalDataSource,
  private val dispatchers: AppDispatchers,
) {
  private val database = localDataSource.database
  private val queries = database.thsmsQueries

  fun observeBranches(storeId: String): Flow<List<Branch>> =
    queries.selectBranchesByStore(storeId)
      .asFlow()
      .mapToList(dispatchers.io)
      .map { rows -> rows.map { it.toDomain() } }

  fun observeBalances(storeId: String, branchId: String?): Flow<List<InventoryBalance>> {
    val q = if (branchId.isNullOrBlank()) {
      queries.selectBalancesByStore(storeId)
    } else {
      queries.selectBalancesByBranch(storeId, branchId)
    }
    return q.asFlow()
      .mapToList(dispatchers.io)
      .map { rows -> rows.map { it.toDomain() } }
  }

  fun observeMovements(storeId: String, branchId: String?): Flow<List<InventoryMovement>> {
    val q = if (branchId.isNullOrBlank()) {
      queries.selectMovementsByStore(storeId)
    } else {
      queries.selectMovementsByBranch(storeId, branchId)
    }
    return q.asFlow()
      .mapToList(dispatchers.io)
      .map { rows -> rows.map { it.toDomain() } }
  }

  fun observeStockCounts(storeId: String, branchId: String?): Flow<List<StockCountRecord>> {
    val q = if (branchId.isNullOrBlank()) {
      queries.selectStockCountsByStore(storeId)
    } else {
      queries.selectStockCountsByBranch(storeId, branchId)
    }
    return q.asFlow()
      .mapToList(dispatchers.io)
      .map { rows -> rows.map { it.toDomain() } }
  }

  fun observeStockTransfers(storeId: String): Flow<List<StockTransferRecord>> =
    queries.selectStockTransfersByStore(storeId)
      .asFlow()
      .mapToList(dispatchers.io)
      .map { rows -> rows.map { it.toDomain() } }

  suspend fun replaceInventorySnapshot(storeId: String, snapshot: InventorySyncSnapshot) =
    withContext(dispatchers.io) {
      database.transaction {
        queries.deleteBranchesByStore(storeId)
        snapshot.branches.forEach { insertBranchRow(it) }

        queries.deleteBalancesByStore(storeId)
        snapshot.balances.forEach { insertBalanceRow(it) }

        queries.deleteMovementsByStore(storeId)
        snapshot.movements.forEach { insertMovementRow(it) }

        queries.deleteStockCountsByStore(storeId)
        snapshot.stockCounts.forEach { insertStockCountRow(it) }

        queries.deleteStockTransfersByStore(storeId)
        snapshot.stockTransfers.forEach { insertStockTransferRow(it) }
      }
    }

  suspend fun upsertBranch(branch: Branch) = withContext(dispatchers.io) {
    insertBranchRow(branch)
  }

  suspend fun upsertBalanceAndMovement(
    balance: InventoryBalance,
    movement: InventoryMovement?,
  ) = withContext(dispatchers.io) {
    database.transaction {
      insertBalanceRow(balance)
      if (movement != null) insertMovementRow(movement)
    }
  }

  suspend fun upsertStockCountAndBalance(
    balance: InventoryBalance,
    countRecord: StockCountRecord,
    movement: InventoryMovement?,
  ) = withContext(dispatchers.io) {
    database.transaction {
      insertBalanceRow(balance)
      insertStockCountRow(countRecord)
      if (movement != null) insertMovementRow(movement)
    }
  }

  suspend fun upsertTransferAndBalances(
    transfer: StockTransferRecord,
    fromBalance: InventoryBalance,
    toBalance: InventoryBalance,
  ) = withContext(dispatchers.io) {
    database.transaction {
      insertStockTransferRow(transfer)
      insertBalanceRow(fromBalance)
      insertBalanceRow(toBalance)
    }
  }

  suspend fun clearInventoryCache() = withContext(dispatchers.io) {
    database.transaction {
      queries.deleteAllBranches()
      queries.deleteAllBalances()
      queries.deleteAllMovements()
      queries.deleteAllStockCounts()
      queries.deleteAllStockTransfers()
    }
  }

  private fun insertBranchRow(branch: Branch) {
    queries.upsertBranch(
      id = branch.id,
      store_id = branch.storeId,
      code = branch.code,
      name = branch.name,
      address = branch.address,
      is_default = if (branch.isDefault) 1L else 0L,
      is_active = if (branch.isActive) 1L else 0L,
      member_uids_csv = branch.memberUids.joinToString(","),
      created_at_ms = branch.createdAtEpochMs,
      updated_at_ms = branch.updatedAtEpochMs,
    )
  }

  private fun insertBalanceRow(b: InventoryBalance) {
    queries.upsertInventoryBalance(
      id = b.id,
      store_id = b.storeId,
      branch_id = b.branchId,
      branch_name = b.branchName,
      product_id = b.productId,
      sku = b.sku,
      product_name = b.productName,
      unit_of_measure = b.unitOfMeasure.code,
      on_hand_scaled = b.onHandScaled,
      reserved_scaled = b.reservedScaled,
      damaged_scaled = b.damagedScaled,
      reorder_point_scaled = b.reorderPointScaled,
      weighted_avg_cost_cents = b.weightedAvgCostCents,
      valuation_cents = b.valuationCents,
      currency_code = b.currencyCode,
      is_low_stock = if (b.isLowStock) 1L else 0L,
      version = b.version,
      last_movement_id = b.lastMovementId,
      member_uids_csv = b.memberUids.joinToString(","),
      created_at_ms = b.createdAtEpochMs,
      updated_at_ms = b.updatedAtEpochMs,
    )
  }

  private fun insertMovementRow(m: InventoryMovement) {
    queries.upsertInventoryMovement(
      id = m.id,
      store_id = m.storeId,
      branch_id = m.branchId,
      branch_name = m.branchName,
      product_id = m.productId,
      sku = m.sku,
      product_name = m.productName,
      unit_of_measure = m.unitOfMeasure.code,
      movement_type = m.type.wireName,
      delta_scaled = m.deltaScaled,
      balance_before_scaled = m.balanceBeforeScaled,
      balance_after_scaled = m.balanceAfterScaled,
      unit_cost_cents = m.unitCostCents,
      wac_before_cents = m.wacBeforeCents,
      wac_after_cents = m.wacAfterCents,
      total_value_delta_cents = m.totalValueDeltaCents,
      currency_code = m.currencyCode,
      reference_id = m.referenceId,
      reason = m.reason,
      note = m.note,
      actor_uid = m.actorUid,
      actor_email = m.actorEmail,
      idempotency_key = m.idempotencyKey,
      member_uids_csv = m.memberUids.joinToString(","),
      created_at_ms = m.createdAtEpochMs,
    )
  }

  private fun insertStockCountRow(c: StockCountRecord) {
    queries.upsertStockCount(
      id = c.id,
      store_id = c.storeId,
      branch_id = c.branchId,
      branch_name = c.branchName,
      product_id = c.productId,
      sku = c.sku,
      product_name = c.productName,
      unit_of_measure = c.unitOfMeasure.code,
      expected_scaled = c.expectedScaled,
      counted_scaled = c.countedScaled,
      variance_scaled = c.varianceScaled,
      unit_cost_cents = c.unitCostCents,
      variance_value_cents = c.varianceValueCents,
      currency_code = c.currencyCode,
      note = c.note,
      movement_id = c.movementId,
      actor_uid = c.actorUid,
      actor_email = c.actorEmail,
      member_uids_csv = c.memberUids.joinToString(","),
      created_at_ms = c.createdAtEpochMs,
    )
  }

  private fun insertStockTransferRow(t: StockTransferRecord) {
    queries.upsertStockTransfer(
      id = t.id,
      store_id = t.storeId,
      from_branch_id = t.fromBranchId,
      from_branch_name = t.fromBranchName,
      to_branch_id = t.toBranchId,
      to_branch_name = t.toBranchName,
      product_id = t.productId,
      sku = t.sku,
      product_name = t.productName,
      unit_of_measure = t.unitOfMeasure.code,
      qty_scaled = t.qtyScaled,
      unit_cost_cents = t.unitCostCents,
      total_value_cents = t.totalValueCents,
      currency_code = t.currencyCode,
      note = t.note,
      out_movement_id = t.outMovementId,
      in_movement_id = t.inMovementId,
      actor_uid = t.actorUid,
      actor_email = t.actorEmail,
      member_uids_csv = t.memberUids.joinToString(","),
      created_at_ms = t.createdAtEpochMs,
    )
  }

  private fun BranchRecord.toDomain() = Branch(
    id = id,
    storeId = store_id,
    code = code,
    name = name,
    address = address,
    isDefault = is_default == 1L,
    isActive = is_active == 1L,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
    updatedAtEpochMs = updated_at_ms,
  )

  private fun InventoryBalanceRecord.toDomain() = InventoryBalance(
    id = id,
    storeId = store_id,
    branchId = branch_id,
    branchName = branch_name,
    productId = product_id,
    sku = sku,
    productName = product_name,
    unitOfMeasure = UnitOfMeasure.fromWire(unit_of_measure),
    onHandScaled = on_hand_scaled,
    reservedScaled = reserved_scaled,
    damagedScaled = damaged_scaled,
    reorderPointScaled = reorder_point_scaled,
    weightedAvgCostCents = weighted_avg_cost_cents,
    valuationCents = valuation_cents,
    currencyCode = currency_code,
    isLowStock = is_low_stock == 1L,
    version = version,
    lastMovementId = last_movement_id,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
    updatedAtEpochMs = updated_at_ms,
  )

  private fun InventoryMovementRecord.toDomain() = InventoryMovement(
    id = id,
    storeId = store_id,
    branchId = branch_id,
    branchName = branch_name,
    productId = product_id,
    sku = sku,
    productName = product_name,
    unitOfMeasure = UnitOfMeasure.fromWire(unit_of_measure),
    type = MovementType.fromWire(movement_type),
    deltaScaled = delta_scaled,
    balanceBeforeScaled = balance_before_scaled,
    balanceAfterScaled = balance_after_scaled,
    unitCostCents = unit_cost_cents,
    wacBeforeCents = wac_before_cents,
    wacAfterCents = wac_after_cents,
    totalValueDeltaCents = total_value_delta_cents,
    currencyCode = currency_code,
    referenceId = reference_id,
    reason = reason,
    note = note,
    actorUid = actor_uid,
    actorEmail = actor_email,
    idempotencyKey = idempotency_key,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
  )

  private fun SqlStockCountRecord.toDomain() = StockCountRecord(
    id = id,
    storeId = store_id,
    branchId = branch_id,
    branchName = branch_name,
    productId = product_id,
    sku = sku,
    productName = product_name,
    unitOfMeasure = UnitOfMeasure.fromWire(unit_of_measure),
    expectedScaled = expected_scaled,
    countedScaled = counted_scaled,
    varianceScaled = variance_scaled,
    unitCostCents = unit_cost_cents,
    varianceValueCents = variance_value_cents,
    currencyCode = currency_code,
    note = note,
    movementId = movement_id,
    actorUid = actor_uid,
    actorEmail = actor_email,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
  )

  private fun SqlStockTransferRecord.toDomain() = StockTransferRecord(
    id = id,
    storeId = store_id,
    fromBranchId = from_branch_id,
    fromBranchName = from_branch_name,
    toBranchId = to_branch_id,
    to_branch_name.let { it },
    productId = product_id,
    sku = sku,
    productName = product_name,
    unitOfMeasure = UnitOfMeasure.fromWire(unit_of_measure),
    qtyScaled = qty_scaled,
    unitCostCents = unit_cost_cents,
    totalValueCents = total_value_cents,
    currencyCode = currency_code,
    note = note,
    outMovementId = out_movement_id,
    inMovementId = in_movement_id,
    actorUid = actor_uid,
    actorEmail = actor_email,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
  )
}
