package com.thsms.shared.data.repository

import com.thsms.shared.database.ThsmsSyncLocalDataSource
import com.thsms.shared.domain.gateway.SyncRepository
import com.thsms.shared.domain.model.PendingSyncOperation
import com.thsms.shared.domain.model.SyncCheckpoint
import com.thsms.shared.domain.model.SyncConflictDetails
import com.thsms.shared.domain.model.SyncOperationStatus
import kotlinx.coroutines.flow.Flow

class SyncRepositoryImpl(
  private val localDataSource: ThsmsSyncLocalDataSource,
) : SyncRepository {

  override fun observePendingOperations(storeId: String): Flow<List<PendingSyncOperation>> =
    localDataSource.observePendingOperations(storeId)

  override fun observeSyncCheckpoint(storeId: String): Flow<SyncCheckpoint?> =
    localDataSource.observeSyncCheckpoint(storeId)

  override suspend fun listPendingOperations(storeId: String): List<PendingSyncOperation> =
    localDataSource.listPendingOperations(storeId)

  override suspend fun listDueOperations(storeId: String, nowEpochMs: Long): List<PendingSyncOperation> =
    localDataSource.listDueOperations(storeId, nowEpochMs)

  override suspend fun enqueueOperation(operation: PendingSyncOperation) {
    localDataSource.enqueueOperation(operation)
  }

  override suspend fun updateOperationState(
    id: String,
    status: SyncOperationStatus,
    attemptCount: Int,
    nextRetryAtEpochMs: Long,
    conflictDetails: SyncConflictDetails?,
    lastError: String,
    updatedAtEpochMs: Long,
  ) {
    localDataSource.updateOperationState(
      id = id,
      status = status,
      attemptCount = attemptCount,
      nextRetryAtEpochMs = nextRetryAtEpochMs,
      conflictDetails = conflictDetails,
      lastError = lastError,
      updatedAtEpochMs = updatedAtEpochMs,
    )
  }

  override suspend fun updateOperationPayloadAndRetry(
    id: String,
    newIdempotencyKey: String,
    newPayloadJson: String,
    newSummarySubtitle: String,
    updatedAtEpochMs: Long,
  ) {
    localDataSource.updateOperationPayloadAndRetry(
      id = id,
      newIdempotencyKey = newIdempotencyKey,
      newPayloadJson = newPayloadJson,
      newSummarySubtitle = newSummarySubtitle,
      updatedAtEpochMs = updatedAtEpochMs,
    )
  }

  override suspend fun removeOperation(id: String) {
    localDataSource.removeOperation(id)
  }

  override suspend fun removeOperationByIdempotencyKey(idempotencyKey: String) {
    localDataSource.removeOperationByIdempotencyKey(idempotencyKey)
  }

  override suspend fun getCheckpoint(storeId: String): SyncCheckpoint? =
    localDataSource.getCheckpoint(storeId)

  override suspend fun upsertCheckpoint(checkpoint: SyncCheckpoint) {
    localDataSource.upsertCheckpoint(checkpoint)
  }

  override suspend fun clearStoreQueue(storeId: String) {
    localDataSource.clearStoreQueue(storeId)
  }

  override suspend fun clearAllSyncState() {
    localDataSource.clearAllSyncState()
  }
}
