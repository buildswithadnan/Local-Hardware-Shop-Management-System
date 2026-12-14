package com.thsms.shared.database

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.core.ThsmsJson
import com.thsms.shared.database.sqldelight.PendingSyncOperationRecord
import com.thsms.shared.database.sqldelight.SyncCheckpointRecord
import com.thsms.shared.domain.model.PendingSyncOperation
import com.thsms.shared.domain.model.SyncCheckpoint
import com.thsms.shared.domain.model.SyncConflictDetails
import com.thsms.shared.domain.model.SyncConflictType
import com.thsms.shared.domain.model.SyncOperationStatus
import com.thsms.shared.domain.model.SyncOperationType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

class ThsmsSyncLocalDataSource(
  localDataSource: ThsmsLocalDataSource,
  private val dispatchers: AppDispatchers,
) {
  private val database = localDataSource.database
  private val queries = database.thsmsQueries

  fun observePendingOperations(storeId: String): Flow<List<PendingSyncOperation>> =
    queries.selectPendingSyncByStore(storeId)
      .asFlow()
      .mapToList(dispatchers.io)
      .map { rows -> rows.map { it.toDomain() } }

  fun observeSyncCheckpoint(storeId: String): Flow<SyncCheckpoint?> =
    queries.selectSyncCheckpointByStore(storeId)
      .asFlow()
      .mapToOneOrNull(dispatchers.io)
      .map { it?.toDomain() }

  suspend fun listPendingOperations(storeId: String): List<PendingSyncOperation> =
    withContext(dispatchers.io) {
      queries.selectPendingSyncByStore(storeId).executeAsList().map { it.toDomain() }
    }

  suspend fun listDueOperations(storeId: String, nowEpochMs: Long): List<PendingSyncOperation> =
    withContext(dispatchers.io) {
      queries.selectDueSyncByStore(storeId, nowEpochMs).executeAsList().map { it.toDomain() }
    }

  suspend fun enqueueOperation(op: PendingSyncOperation) = withContext(dispatchers.io) {
    val conflictJson = op.conflictDetails?.let { ThsmsJson.encodeToString(it) } ?: ""
    queries.upsertPendingSyncOperation(
      id = op.id,
      store_id = op.storeId,
      branch_id = op.branchId,
      operation_type = op.operationType.name,
      idempotency_key = op.idempotencyKey,
      payload_json = op.payloadJson,
      summary_title = op.summaryTitle,
      summary_subtitle = op.summarySubtitle,
      status = op.status.name,
      attempt_count = op.attemptCount.toLong(),
      next_retry_at_ms = op.nextRetryAtEpochMs,
      conflict_type = op.conflictType.name,
      conflict_details_json = conflictJson,
      last_error = op.lastError,
      actor_uid = op.actorUid,
      created_at_ms = op.createdAtEpochMs,
      updated_at_ms = op.updatedAtEpochMs,
    )
  }

  suspend fun updateOperationState(
    id: String,
    status: SyncOperationStatus,
    attemptCount: Int,
    nextRetryAtEpochMs: Long,
    conflictDetails: SyncConflictDetails?,
    lastError: String,
    updatedAtEpochMs: Long,
  ) = withContext(dispatchers.io) {
    val conflictType = conflictDetails?.conflictType ?: SyncConflictType.NONE
    val conflictJson = conflictDetails?.let { ThsmsJson.encodeToString(it) } ?: ""
    queries.updatePendingSyncState(
      status = status.name,
      attempt_count = attemptCount.toLong(),
      next_retry_at_ms = nextRetryAtEpochMs,
      conflict_type = conflictType.name,
      conflict_details_json = conflictJson,
      last_error = lastError,
      updated_at_ms = updatedAtEpochMs,
      id = id,
    )
  }

  suspend fun updateOperationPayloadAndRetry(
    id: String,
    newIdempotencyKey: String,
    newPayloadJson: String,
    newSummarySubtitle: String,
    updatedAtEpochMs: Long,
  ) = withContext(dispatchers.io) {
    queries.updatePendingSyncPayloadAndRetry(
      idempotency_key = newIdempotencyKey,
      payload_json = newPayloadJson,
      summary_subtitle = newSummarySubtitle,
      updated_at_ms = updatedAtEpochMs,
      id = id,
    )
  }

  suspend fun removeOperation(id: String) = withContext(dispatchers.io) {
    queries.deletePendingSyncById(id)
  }

  suspend fun removeOperationByIdempotencyKey(idempotencyKey: String) =
    withContext(dispatchers.io) {
      queries.deletePendingSyncByIdempotencyKey(idempotencyKey)
    }

  suspend fun getCheckpoint(storeId: String): SyncCheckpoint? = withContext(dispatchers.io) {
    queries.selectSyncCheckpointByStore(storeId).executeAsOneOrNull()?.toDomain()
  }

  suspend fun upsertCheckpoint(checkpoint: SyncCheckpoint) = withContext(dispatchers.io) {
    queries.upsertSyncCheckpoint(
      store_id = checkpoint.storeId,
      device_id = checkpoint.deviceId,
      last_pull_at_ms = checkpoint.lastPullAtEpochMs,
      last_push_at_ms = checkpoint.lastPushAtEpochMs,
      last_sync_status = checkpoint.lastSyncStatus,
      last_sync_message = checkpoint.lastSyncMessage,
      pending_count = checkpoint.pendingCount.toLong(),
      conflict_count = checkpoint.conflictCount.toLong(),
    )
  }

  suspend fun clearStoreQueue(storeId: String) = withContext(dispatchers.io) {
    queries.deletePendingSyncByStore(storeId)
  }

  suspend fun clearAllSyncState() = withContext(dispatchers.io) {
    database.transaction {
      queries.deleteAllPendingSync()
      queries.deleteAllSyncCheckpoints()
    }
  }

  private fun PendingSyncOperationRecord.toDomain(): PendingSyncOperation {
    val parsedConflict = if (conflict_details_json.isBlank()) {
      null
    } else {
      runCatching { ThsmsJson.decodeFromString<SyncConflictDetails>(conflict_details_json) }.getOrNull()
    }
    return PendingSyncOperation(
      id = id,
      storeId = store_id,
      branchId = branch_id,
      operationType = SyncOperationType.fromWire(operation_type),
      idempotencyKey = idempotency_key,
      payloadJson = payload_json,
      summaryTitle = summary_title,
      summarySubtitle = summary_subtitle,
      status = SyncOperationStatus.fromWire(status),
      attemptCount = attempt_count.toInt(),
      nextRetryAtEpochMs = next_retry_at_ms,
      conflictType = SyncConflictType.fromWire(conflict_type),
      conflictDetails = parsedConflict,
      lastError = last_error,
      actorUid = actor_uid,
      createdAtEpochMs = created_at_ms,
      updatedAtEpochMs = updated_at_ms,
    )
  }

  private fun SyncCheckpointRecord.toDomain() = SyncCheckpoint(
    storeId = store_id,
    deviceId = device_id,
    lastPullAtEpochMs = last_pull_at_ms,
    lastPushAtEpochMs = last_push_at_ms,
    lastSyncStatus = last_sync_status,
    lastSyncMessage = last_sync_message,
    pendingCount = pending_count.toInt(),
    conflictCount = conflict_count.toInt(),
  )
}
