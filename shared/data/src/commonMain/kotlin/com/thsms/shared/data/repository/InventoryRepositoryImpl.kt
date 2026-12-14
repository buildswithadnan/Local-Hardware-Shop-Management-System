package com.thsms.shared.data.repository

import com.thsms.shared.core.AppResult
import com.thsms.shared.core.onSuccess
import com.thsms.shared.database.ThsmsInventoryLocalDataSource
import com.thsms.shared.domain.gateway.CloudFunctionsGateway
import com.thsms.shared.domain.gateway.InventoryReadGateway
import com.thsms.shared.domain.gateway.InventoryRepository
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.Branch
import com.thsms.shared.domain.model.InventoryBalance
import com.thsms.shared.domain.model.InventoryMovement
import com.thsms.shared.domain.model.InventorySyncSnapshot
import com.thsms.shared.domain.model.ReconciliationReport
import com.thsms.shared.domain.model.StockCountRecord
import com.thsms.shared.domain.model.StockTransferRecord
import com.thsms.shared.domain.model.Store
import com.thsms.shared.domain.model.UnitOfMeasure
import kotlinx.coroutines.flow.Flow

/**
 * Coordinates server-authoritative Cloud Functions for all inventory mutations
 * with read-only Firestore sync and SQLDelight local cache.
 * No direct client writes to stock balances are permitted or implemented.
 */
class InventoryRepositoryImpl(
  private val inventoryReadGateway: InventoryReadGateway,
  private val cloudFunctionsGateway: CloudFunctionsGateway,
  private val localDataSource: ThsmsInventoryLocalDataSource,
) : InventoryRepository {

  override fun observeBranches(storeId: String): Flow<List<Branch>> =
    localDataSource.observeBranches(storeId)

  override fun observeBalances(storeId: String, branchId: String?): Flow<List<InventoryBalance>> =
    localDataSource.observeBalances(storeId, branchId)

  override fun observeMovements(storeId: String, branchId: String?): Flow<List<InventoryMovement>> =
    localDataSource.observeMovements(storeId, branchId)

  override fun observeStockCounts(storeId: String, branchId: String?): Flow<List<StockCountRecord>> =
    localDataSource.observeStockCounts(storeId, branchId)

  override fun observeStockTransfers(storeId: String): Flow<List<StockTransferRecord>> =
    localDataSource.observeStockTransfers(storeId)

  override suspend fun syncInventory(
    session: AuthSession,
    store: Store,
  ): AppResult<InventorySyncSnapshot> =
    inventoryReadGateway.fetchInventorySnapshot(session, store).onSuccess { snapshot ->
      localDataSource.replaceInventorySnapshot(store.id, snapshot)
    }

  override suspend fun upsertBranch(
    session: AuthSession,
    store: Store,
    branchId: String?,
    code: String,
    name: String,
    address: String,
    isDefault: Boolean,
    isActive: Boolean,
  ): AppResult<Branch> =
    cloudFunctionsGateway.upsertBranch(
      session = session,
      store = store,
      branchId = branchId,
      code = code,
      name = name,
      address = address,
      isDefault = isDefault,
      isActive = isActive,
    ).onSuccess { localDataSource.upsertBranch(it) }

  override suspend fun receiveStock(
    session: AuthSession,
    store: Store,
    branchId: String,
    productId: String,
    qtyScaled: Long,
    unitCostCents: Long,
    reorderPointScaled: Long?,
    unitOfMeasure: UnitOfMeasure,
    note: String,
    idempotencyKey: String,
  ): AppResult<Pair<InventoryBalance, InventoryMovement>> =
    cloudFunctionsGateway.receiveInventoryStock(
      session = session,
      store = store,
      branchId = branchId,
      productId = productId,
      qtyScaled = qtyScaled,
      unitCostCents = unitCostCents,
      reorderPointScaled = reorderPointScaled,
      unitOfMeasure = unitOfMeasure,
      note = note,
      idempotencyKey = idempotencyKey,
    ).onSuccess { (balance, movement) ->
      localDataSource.upsertBalanceAndMovement(balance, movement)
    }

  override suspend fun adjustStock(
    session: AuthSession,
    store: Store,
    branchId: String,
    productId: String,
    deltaScaled: Long,
    unitOfMeasure: UnitOfMeasure,
    reason: String,
    note: String,
    idempotencyKey: String,
  ): AppResult<Pair<InventoryBalance, InventoryMovement>> =
    cloudFunctionsGateway.adjustInventoryStock(
      session = session,
      store = store,
      branchId = branchId,
      productId = productId,
      deltaScaled = deltaScaled,
      unitOfMeasure = unitOfMeasure,
      reason = reason,
      note = note,
      idempotencyKey = idempotencyKey,
    ).onSuccess { (balance, movement) ->
      localDataSource.upsertBalanceAndMovement(balance, movement)
    }

  override suspend fun recordDamagedStock(
    session: AuthSession,
    store: Store,
    branchId: String,
    productId: String,
    qtyScaled: Long,
    deductFromOnHand: Boolean,
    unitOfMeasure: UnitOfMeasure,
    reason: String,
    note: String,
    idempotencyKey: String,
  ): AppResult<Pair<InventoryBalance, InventoryMovement>> =
    cloudFunctionsGateway.recordDamagedStock(
      session = session,
      store = store,
      branchId = branchId,
      productId = productId,
      qtyScaled = qtyScaled,
      deductFromOnHand = deductFromOnHand,
      unitOfMeasure = unitOfMeasure,
      reason = reason,
      note = note,
      idempotencyKey = idempotencyKey,
    ).onSuccess { (balance, movement) ->
      localDataSource.upsertBalanceAndMovement(balance, movement)
    }

  override suspend fun submitStockCount(
    session: AuthSession,
    store: Store,
    branchId: String,
    productId: String,
    countedScaled: Long,
    unitOfMeasure: UnitOfMeasure,
    note: String,
    idempotencyKey: String,
  ): AppResult<Triple<InventoryBalance, StockCountRecord, InventoryMovement?>> =
    cloudFunctionsGateway.submitStockCount(
      session = session,
      store = store,
      branchId = branchId,
      productId = productId,
      countedScaled = countedScaled,
      unitOfMeasure = unitOfMeasure,
      note = note,
      idempotencyKey = idempotencyKey,
    ).onSuccess { (balance, countRecord, movement) ->
      localDataSource.upsertStockCountAndBalance(balance, countRecord, movement)
    }

  override suspend fun transferStock(
    session: AuthSession,
    store: Store,
    fromBranchId: String,
    toBranchId: String,
    productId: String,
    qtyScaled: Long,
    note: String,
    idempotencyKey: String,
  ): AppResult<Triple<StockTransferRecord, InventoryBalance, InventoryBalance>> =
    cloudFunctionsGateway.transferInventoryStock(
      session = session,
      store = store,
      fromBranchId = fromBranchId,
      toBranchId = toBranchId,
      productId = productId,
      qtyScaled = qtyScaled,
      note = note,
      idempotencyKey = idempotencyKey,
    ).onSuccess { (transfer, fromBal, toBal) ->
      localDataSource.upsertTransferAndBalances(transfer, fromBal, toBal)
    }

  override suspend fun reconcileBranchInventory(
    session: AuthSession,
    store: Store,
    branchId: String,
  ): AppResult<ReconciliationReport> =
    cloudFunctionsGateway.reconcileBranchInventory(session, store, branchId)

  override suspend fun clearCache() {
    localDataSource.clearInventoryCache()
  }
}
