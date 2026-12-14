package com.thsms.shared.business

import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.ThsmsJson
import com.thsms.shared.core.currentEpochMillis
import com.thsms.shared.core.generateUuid
import com.thsms.shared.domain.gateway.CatalogRepository
import com.thsms.shared.domain.gateway.FinanceRepository
import com.thsms.shared.domain.gateway.InventoryRepository
import com.thsms.shared.domain.gateway.NetworkMonitor
import com.thsms.shared.domain.gateway.PosRepository
import com.thsms.shared.domain.gateway.SyncRepository
import com.thsms.shared.domain.gateway.SyncScheduler
import com.thsms.shared.domain.model.AdjustStockQueuePayload
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.CloseDailyRegisterRequest
import com.thsms.shared.domain.model.CreatePurchaseOrderRequest
import com.thsms.shared.domain.model.CreatePurchaseReturnRequest
import com.thsms.shared.domain.model.CreateSaleRequest
import com.thsms.shared.domain.model.CreateSalesReturnRequest
import com.thsms.shared.domain.model.CreateSupplierInvoiceRequest
import com.thsms.shared.domain.model.CustomerPaymentQueuePayload
import com.thsms.shared.domain.model.DamagedStockQueuePayload
import com.thsms.shared.domain.model.InventoryBalance
import com.thsms.shared.domain.model.PaymentMethod
import com.thsms.shared.domain.model.PendingSyncOperation
import com.thsms.shared.domain.model.ReceivePurchaseOrderRequest
import com.thsms.shared.domain.model.ReceiveStockQueuePayload
import com.thsms.shared.domain.model.RecordCashbookAdjustmentRequest
import com.thsms.shared.domain.model.RecordExpenseRequest
import com.thsms.shared.domain.model.RecordSupplierPaymentRequest
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.StockConflictLine
import com.thsms.shared.domain.model.StockCountQueuePayload
import com.thsms.shared.domain.model.Store
import com.thsms.shared.domain.model.SyncCheckpoint
import com.thsms.shared.domain.model.SyncConflictDetails
import com.thsms.shared.domain.model.SyncConflictType
import com.thsms.shared.domain.model.SyncOperationStatus
import com.thsms.shared.domain.model.SyncOperationType
import com.thsms.shared.domain.model.SyncPassReport
import com.thsms.shared.domain.model.TransferStockQueuePayload
import com.thsms.shared.domain.model.UnitOfMeasure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString

data class ThsmsSyncState(
  val activeStoreId: String? = null,
  val isOnline: Boolean = true,
  val isSyncing: Boolean = false,
  val pendingOperations: List<PendingSyncOperation> = emptyList(),
  val checkpoint: SyncCheckpoint? = null,
  val lastReport: SyncPassReport? = null,
  val bannerError: String? = null,
  val bannerInfo: String? = null,
) {
  val pendingCount: Int
    get() = pendingOperations.count { it.status == SyncOperationStatus.PENDING || it.status == SyncOperationStatus.SYNCING || it.status == SyncOperationStatus.FAILED }

  val conflictCount: Int
    get() = pendingOperations.count { it.status == SyncOperationStatus.CONFLICT }

  val totalQueuedCount: Int
    get() = pendingOperations.size
}

class ThsmsSyncCoordinator(
  private val syncRepository: SyncRepository,
  private val catalogRepository: CatalogRepository,
  private val inventoryRepository: InventoryRepository,
  private val posRepository: PosRepository,
  private val financeRepository: FinanceRepository,
  private val networkMonitor: NetworkMonitor,
  private val syncScheduler: SyncScheduler,
  dispatchers: AppDispatchers,
  private val nowProvider: () -> Long = ::currentEpochMillis,
  private val deviceId: String = generateUuid("dev"),
) {
  private val scope = CoroutineScope(SupervisorJob() + dispatchers.main)
  private val syncMutex = Mutex()
  private var queueJob: Job? = null
  private var checkpointJob: Job? = null
  private var connectivityJob: Job? = null

  private var boundSession: AuthSession? = null
  private var boundStore: Store? = null

  private val _state = MutableStateFlow(ThsmsSyncState(isOnline = networkMonitor.checkIsOnlineNow()))
  val state: StateFlow<ThsmsSyncState> = _state.asStateFlow()

  companion object {
    const val MAX_AUTO_ATTEMPTS = 5

    fun computeBackoffMs(attemptCount: Int): Long {
      val exp = (attemptCount - 1).coerceIn(0, 4)
      return when (exp) {
        0 -> 5_000L
        1 -> 15_000L
        2 -> 45_000L
        3 -> 120_000L
        else -> 300_000L
      }
    }

    fun isTransientNetworkError(error: AppError): Boolean = when (error) {
      is AppError.Network -> true
      is AppError.Unknown -> {
        val msg = error.message.lowercase()
        msg.contains("timeout") ||
          msg.contains("connect") ||
          msg.contains("network") ||
          msg.contains("unable to resolve") ||
          msg.contains("unknownhost") ||
          msg.contains("socket") ||
          msg.contains("offline") ||
          msg.contains("502") ||
          msg.contains("503") ||
          msg.contains("504")
      }
      else -> false
    }

    fun classifyConflict(error: AppError): SyncConflictType {
      val msg = error.message.lowercase()
      return when {
        msg.contains("insufficient stock") ||
          msg.contains("insufficient on-hand") ||
          msg.contains("negative stock") ||
          msg.contains("exceeds available") ||
          msg.contains("out of stock") -> SyncConflictType.INSUFFICIENT_STOCK
        msg.contains("credit limit") -> SyncConflictType.CREDIT_LIMIT
        msg.contains("already closed") ||
          msg.contains("duplicate") ||
          msg.contains("already received") ||
          msg.contains("cancelled") -> SyncConflictType.DUPLICATE_OR_CLOSED
        else -> SyncConflictType.VALIDATION_OR_STATE
      }
    }
  }

  fun isNetworkOnline(): Boolean {
    val online = networkMonitor.checkIsOnlineNow()
    _state.update { it.copy(isOnline = online) }
    return online
  }

  fun bindStore(session: AuthSession, store: Store) {
    val storeChanged = boundStore?.id != store.id
    boundSession = session
    boundStore = store
    if (storeChanged) {
      observeStoreSync(store.id)
      _state.update {
        ThsmsSyncState(
          activeStoreId = store.id,
          isOnline = networkMonitor.checkIsOnlineNow(),
        )
      }
      syncScheduler.schedulePeriodicSync(store.id)
      scope.launch {
        if (networkMonitor.checkIsOnlineNow() &&
          syncRepository.listDueOperations(store.id, nowProvider()).isNotEmpty()
        ) {
          syncStoreNow(session, store, ignoreBackoff = false)
        }
      }
    }
    if (connectivityJob == null) {
      connectivityJob = scope.launch {
        var wasOnline = networkMonitor.checkIsOnlineNow()
        networkMonitor.isOnline.collect { nowOnline ->
          _state.update { it.copy(isOnline = nowOnline) }
          if (!wasOnline && nowOnline) {
            val activeSess = boundSession
            val activeStore = boundStore
            if (activeSess != null && activeStore != null) {
              syncStoreNow(activeSess, activeStore)
            }
          }
          wasOnline = nowOnline
        }
      }
    }
  }

  suspend fun enqueueOperation(
    session: AuthSession,
    store: Store,
    branchId: String,
    operationType: SyncOperationType,
    idempotencyKey: String,
    payloadJson: String,
    summaryTitle: String,
    summarySubtitle: String,
  ): PendingSyncOperation {
    val now = nowProvider()
    val op = PendingSyncOperation(
      id = generateUuid("sync"),
      storeId = store.id,
      branchId = branchId,
      operationType = operationType,
      idempotencyKey = idempotencyKey,
      payloadJson = payloadJson,
      summaryTitle = summaryTitle,
      summarySubtitle = summarySubtitle,
      status = SyncOperationStatus.PENDING,
      attemptCount = 0,
      nextRetryAtEpochMs = 0L,
      conflictType = SyncConflictType.NONE,
      conflictDetails = null,
      lastError = "",
      actorUid = session.user.uid,
      createdAtEpochMs = now,
      updatedAtEpochMs = now,
    )
    syncRepository.enqueueOperation(op)
    updateCheckpointCounts(store.id, lastStatus = "QUEUED", message = "Queued: $summaryTitle")
    syncScheduler.enqueueImmediateSync(store.id)
    return op
  }

  suspend fun enqueueCreateSale(
    session: AuthSession,
    store: Store,
    request: CreateSaleRequest,
    summarySubtitle: String,
  ): PendingSyncOperation = enqueueOperation(
    session = session,
    store = store,
    branchId = request.branchId,
    operationType = SyncOperationType.CREATE_SALE,
    idempotencyKey = request.idempotencyKey,
    payloadJson = ThsmsJson.encodeToString(request),
    summaryTitle = "POS Sale (${request.lines.size} item${if (request.lines.size == 1) "" else "s"})",
    summarySubtitle = summarySubtitle,
  )

  suspend fun enqueueCustomerPayment(
    session: AuthSession,
    store: Store,
    branchId: String,
    payload: CustomerPaymentQueuePayload,
    summarySubtitle: String,
  ): PendingSyncOperation = enqueueOperation(
    session = session,
    store = store,
    branchId = branchId,
    operationType = SyncOperationType.CUSTOMER_PAYMENT,
    idempotencyKey = payload.idempotencyKey,
    payloadJson = ThsmsJson.encodeToString(payload),
    summaryTitle = "Customer Payment",
    summarySubtitle = summarySubtitle,
  )

  suspend fun enqueueReceiveStock(
    session: AuthSession,
    store: Store,
    payload: ReceiveStockQueuePayload,
    summarySubtitle: String,
  ): PendingSyncOperation = enqueueOperation(
    session = session,
    store = store,
    branchId = payload.branchId,
    operationType = SyncOperationType.RECEIVE_STOCK,
    idempotencyKey = payload.idempotencyKey,
    payloadJson = ThsmsJson.encodeToString(payload),
    summaryTitle = "Stock Receiving",
    summarySubtitle = summarySubtitle,
  )

  suspend fun enqueueAdjustStock(
    session: AuthSession,
    store: Store,
    payload: AdjustStockQueuePayload,
    summarySubtitle: String,
  ): PendingSyncOperation = enqueueOperation(
    session = session,
    store = store,
    branchId = payload.branchId,
    operationType = SyncOperationType.ADJUST_STOCK,
    idempotencyKey = payload.idempotencyKey,
    payloadJson = ThsmsJson.encodeToString(payload),
    summaryTitle = "Stock Adjustment",
    summarySubtitle = summarySubtitle,
  )

  suspend fun enqueueDamagedStock(
    session: AuthSession,
    store: Store,
    payload: DamagedStockQueuePayload,
    summarySubtitle: String,
  ): PendingSyncOperation = enqueueOperation(
    session = session,
    store = store,
    branchId = payload.branchId,
    operationType = SyncOperationType.DAMAGED_STOCK,
    idempotencyKey = payload.idempotencyKey,
    payloadJson = ThsmsJson.encodeToString(payload),
    summaryTitle = "Damaged Write-Off",
    summarySubtitle = summarySubtitle,
  )

  suspend fun enqueueStockCount(
    session: AuthSession,
    store: Store,
    payload: StockCountQueuePayload,
    summarySubtitle: String,
  ): PendingSyncOperation = enqueueOperation(
    session = session,
    store = store,
    branchId = payload.branchId,
    operationType = SyncOperationType.STOCK_COUNT,
    idempotencyKey = payload.idempotencyKey,
    payloadJson = ThsmsJson.encodeToString(payload),
    summaryTitle = "Stock Count",
    summarySubtitle = summarySubtitle,
  )

  suspend fun enqueueTransferStock(
    session: AuthSession,
    store: Store,
    payload: TransferStockQueuePayload,
    summarySubtitle: String,
  ): PendingSyncOperation = enqueueOperation(
    session = session,
    store = store,
    branchId = payload.fromBranchId,
    operationType = SyncOperationType.TRANSFER_STOCK,
    idempotencyKey = payload.idempotencyKey,
    payloadJson = ThsmsJson.encodeToString(payload),
    summaryTitle = "Stock Transfer",
    summarySubtitle = summarySubtitle,
  )

  suspend fun enqueueCreatePurchaseOrder(
    session: AuthSession,
    store: Store,
    request: CreatePurchaseOrderRequest,
    summarySubtitle: String,
  ): PendingSyncOperation = enqueueOperation(
    session = session,
    store = store,
    branchId = request.branchId,
    operationType = SyncOperationType.CREATE_PURCHASE_ORDER,
    idempotencyKey = request.idempotencyKey,
    payloadJson = ThsmsJson.encodeToString(request),
    summaryTitle = "Purchase Order",
    summarySubtitle = summarySubtitle,
  )

  suspend fun enqueueReceivePurchaseOrder(
    session: AuthSession,
    store: Store,
    branchId: String,
    request: ReceivePurchaseOrderRequest,
    summarySubtitle: String,
  ): PendingSyncOperation = enqueueOperation(
    session = session,
    store = store,
    branchId = branchId,
    operationType = SyncOperationType.RECEIVE_PURCHASE_ORDER,
    idempotencyKey = request.idempotencyKey,
    payloadJson = ThsmsJson.encodeToString(request),
    summaryTitle = "Receive Purchase Order",
    summarySubtitle = summarySubtitle,
  )

  suspend fun enqueueSupplierInvoice(
    session: AuthSession,
    store: Store,
    request: CreateSupplierInvoiceRequest,
    summarySubtitle: String,
  ): PendingSyncOperation = enqueueOperation(
    session = session,
    store = store,
    branchId = request.branchId,
    operationType = SyncOperationType.CREATE_SUPPLIER_INVOICE,
    idempotencyKey = request.idempotencyKey,
    payloadJson = ThsmsJson.encodeToString(request),
    summaryTitle = "Supplier Invoice",
    summarySubtitle = summarySubtitle,
  )

  suspend fun enqueueSupplierPayment(
    session: AuthSession,
    store: Store,
    request: RecordSupplierPaymentRequest,
    summarySubtitle: String,
  ): PendingSyncOperation = enqueueOperation(
    session = session,
    store = store,
    branchId = request.branchId,
    operationType = SyncOperationType.RECORD_SUPPLIER_PAYMENT,
    idempotencyKey = request.idempotencyKey,
    payloadJson = ThsmsJson.encodeToString(request),
    summaryTitle = "Supplier Payment",
    summarySubtitle = summarySubtitle,
  )

  suspend fun enqueueSalesReturn(
    session: AuthSession,
    store: Store,
    branchId: String,
    request: CreateSalesReturnRequest,
    summarySubtitle: String,
  ): PendingSyncOperation = enqueueOperation(
    session = session,
    store = store,
    branchId = branchId,
    operationType = SyncOperationType.CREATE_SALES_RETURN,
    idempotencyKey = request.idempotencyKey,
    payloadJson = ThsmsJson.encodeToString(request),
    summaryTitle = "Sales Return",
    summarySubtitle = summarySubtitle,
  )

  suspend fun enqueuePurchaseReturn(
    session: AuthSession,
    store: Store,
    branchId: String,
    request: CreatePurchaseReturnRequest,
    summarySubtitle: String,
  ): PendingSyncOperation = enqueueOperation(
    session = session,
    store = store,
    branchId = branchId,
    operationType = SyncOperationType.CREATE_PURCHASE_RETURN,
    idempotencyKey = request.idempotencyKey,
    payloadJson = ThsmsJson.encodeToString(request),
    summaryTitle = "Purchase Return",
    summarySubtitle = summarySubtitle,
  )

  suspend fun enqueueRecordExpense(
    session: AuthSession,
    store: Store,
    request: RecordExpenseRequest,
    summarySubtitle: String,
  ): PendingSyncOperation = enqueueOperation(
    session = session,
    store = store,
    branchId = request.branchId,
    operationType = SyncOperationType.RECORD_EXPENSE,
    idempotencyKey = request.idempotencyKey,
    payloadJson = ThsmsJson.encodeToString(request),
    summaryTitle = "Operating Expense",
    summarySubtitle = summarySubtitle,
  )

  suspend fun enqueueCashbookAdjustment(
    session: AuthSession,
    store: Store,
    request: RecordCashbookAdjustmentRequest,
    summarySubtitle: String,
  ): PendingSyncOperation = enqueueOperation(
    session = session,
    store = store,
    branchId = request.branchId,
    operationType = SyncOperationType.CASHBOOK_ADJUSTMENT,
    idempotencyKey = request.idempotencyKey,
    payloadJson = ThsmsJson.encodeToString(request),
    summaryTitle = "Cashbook Adjustment",
    summarySubtitle = summarySubtitle,
  )

  suspend fun enqueueCloseDailyRegister(
    session: AuthSession,
    store: Store,
    request: CloseDailyRegisterRequest,
    summarySubtitle: String,
  ): PendingSyncOperation = enqueueOperation(
    session = session,
    store = store,
    branchId = request.branchId,
    operationType = SyncOperationType.CLOSE_DAILY_REGISTER,
    idempotencyKey = request.idempotencyKey,
    payloadJson = ThsmsJson.encodeToString(request),
    summaryTitle = "Daily Register Closing",
    summarySubtitle = summarySubtitle,
  )

  fun triggerSyncInBackground(session: AuthSession, store: Store, ignoreBackoff: Boolean = true) {
    scope.launch {
      syncStoreNow(session, store, ignoreBackoff = ignoreBackoff)
    }
  }

  /**
   * Executes one deterministic, mutex-protected synchronization pass:
   * 1) Pushes eligible queued transactions in FIFO order using stored idempotency keys.
   * 2) Handles network failures via exponential backoff without losing queue items.
   * 3) Detects stock/state conflicts, pulls latest server snapshot, and captures structured recovery details.
   * 4) Pulls authoritative cross-device snapshots (catalog, inventory, POS, finance).
   */
  suspend fun syncStoreNow(
    session: AuthSession,
    store: Store,
    ignoreBackoff: Boolean = true,
  ): SyncPassReport = syncMutex.withLock {
    val online = networkMonitor.checkIsOnlineNow()
    _state.update { it.copy(isOnline = online, isSyncing = true, bannerError = null) }
    if (!online) {
      val report = SyncPassReport(
        message = "Device is offline. Queued items will sync automatically when connectivity returns.",
      )
      _state.update { it.copy(isSyncing = false, lastReport = report, bannerInfo = report.message) }
      return@withLock report
    }

    val now = nowProvider()
    val candidates = if (ignoreBackoff) {
      syncRepository.listPendingOperations(store.id)
        .filter { it.status == SyncOperationStatus.PENDING || it.status == SyncOperationStatus.FAILED }
    } else {
      syncRepository.listDueOperations(store.id, now)
    }

    var processed = 0
    var succeeded = 0
    var deferredNetwork = 0
    var conflicts = 0
    var failed = 0

    for (op in candidates) {
      processed += 1
      syncRepository.updateOperationState(
        id = op.id,
        status = SyncOperationStatus.SYNCING,
        attemptCount = op.attemptCount,
        nextRetryAtEpochMs = op.nextRetryAtEpochMs,
        conflictDetails = op.conflictDetails,
        lastError = op.lastError,
        updatedAtEpochMs = nowProvider(),
      )

      when (val result = replayOperation(session, store, op)) {
        is AppResult.Success -> {
          syncRepository.removeOperation(op.id)
          succeeded += 1
        }
        is AppResult.Failure -> {
          val err = result.error
          val nextAttempt = op.attemptCount + 1
          val updateNow = nowProvider()
          if (isTransientNetworkError(err)) {
            deferredNetwork += 1
            val nextStatus = if (nextAttempt >= MAX_AUTO_ATTEMPTS) SyncOperationStatus.FAILED else SyncOperationStatus.PENDING
            if (nextStatus == SyncOperationStatus.FAILED) failed += 1
            syncRepository.updateOperationState(
              id = op.id,
              status = nextStatus,
              attemptCount = nextAttempt,
              nextRetryAtEpochMs = updateNow + computeBackoffMs(nextAttempt),
              conflictDetails = null,
              lastError = err.message,
              updatedAtEpochMs = updateNow,
            )
          } else {
            conflicts += 1
            // Pull authoritative server inventory & finance snapshots so user sees real on-hand stock from other devices
            pullAllSnapshotsInternal(session, store)
            val details = buildConflictDetails(store.id, op, err)
            syncRepository.updateOperationState(
              id = op.id,
              status = SyncOperationStatus.CONFLICT,
              attemptCount = nextAttempt,
              nextRetryAtEpochMs = Long.MAX_VALUE,
              conflictDetails = details,
              lastError = err.message,
              updatedAtEpochMs = updateNow,
            )
          }
        }
      }
    }

    val pulledCleanly = pullAllSnapshotsInternal(session, store)
    val remaining = syncRepository.listPendingOperations(store.id)
    val remainingPending = remaining.count { it.status != SyncOperationStatus.CONFLICT }
    val remainingConflicts = remaining.count { it.status == SyncOperationStatus.CONFLICT }

    val summaryMessage = when {
      conflicts > 0 -> "$conflicts conflict(s) detected and require review; $succeeded synced."
      deferredNetwork > 0 -> "Network interrupted during sync ($deferredNetwork queued for retry)."
      succeeded > 0 -> "Synced $succeeded queued transaction(s) cleanly across devices."
      pulledCleanly -> "Store cache is up to date across devices."
      else -> "Offline sync completed with warnings."
    }

    val existingCp = syncRepository.getCheckpoint(store.id)
    val syncNow = nowProvider()
    syncRepository.upsertCheckpoint(
      SyncCheckpoint(
        storeId = store.id,
        deviceId = existingCp?.deviceId?.ifBlank { deviceId } ?: deviceId,
        lastPullAtEpochMs = if (pulledCleanly) syncNow else (existingCp?.lastPullAtEpochMs ?: 0L),
        lastPushAtEpochMs = if (succeeded > 0) syncNow else (existingCp?.lastPushAtEpochMs ?: 0L),
        lastSyncStatus = when {
          remainingConflicts > 0 -> "CONFLICT"
          remainingPending > 0 -> "PENDING"
          pulledCleanly -> "SYNCED"
          else -> "DEGRADED"
        },
        lastSyncMessage = summaryMessage,
        pendingCount = remainingPending,
        conflictCount = remainingConflicts,
      )
    )

    val report = SyncPassReport(
      processedCount = processed,
      succeededCount = succeeded,
      deferredNetworkCount = deferredNetwork,
      conflictCount = conflicts,
      failedCount = failed,
      snapshotRefreshed = pulledCleanly,
      message = summaryMessage,
    )

    _state.update {
      it.copy(
        isSyncing = false,
        lastReport = report,
        bannerInfo = if (conflicts == 0 && deferredNetwork == 0) summaryMessage else null,
        bannerError = if (conflicts > 0) summaryMessage else null,
      )
    }
    report
  }

  fun retryOperation(session: AuthSession, store: Store, operationId: String, regenerateKey: Boolean = false) {
    scope.launch {
      val op = syncRepository.listPendingOperations(store.id).firstOrNull { it.id == operationId } ?: return@launch
      if (regenerateKey) {
        val nextKey = generateUuid("retry")
        val nextPayload = replaceIdempotencyKeyInPayload(op, nextKey)
        syncRepository.updateOperationPayloadAndRetry(
          id = op.id,
          newIdempotencyKey = nextKey,
          newPayloadJson = nextPayload,
          newSummarySubtitle = op.summarySubtitle,
          updatedAtEpochMs = nowProvider(),
        )
      } else {
        syncRepository.updateOperationState(
          id = op.id,
          status = SyncOperationStatus.PENDING,
          attemptCount = 0,
          nextRetryAtEpochMs = 0L,
          conflictDetails = null,
          lastError = "",
          updatedAtEpochMs = nowProvider(),
        )
      }
      syncStoreNow(session, store, ignoreBackoff = true)
    }
  }

  /**
   * Resolves a stock-conflict sale or transfer by clamping quantities to the latest
   * server-confirmed available stock in SQLDelight, updating payments safely, issuing
   * a fresh idempotency key for the modified payload, and replaying immediately.
   */
  fun adjustConflictToAvailableStockAndRetry(session: AuthSession, store: Store, operationId: String) {
    scope.launch {
      val op = syncRepository.listPendingOperations(store.id).firstOrNull { it.id == operationId } ?: return@launch
      val balances = inventoryRepository.observeBalances(store.id, branchId = null).first()

      when (op.operationType) {
        SyncOperationType.CREATE_SALE -> {
          val req = runCatching { ThsmsJson.decodeFromString<CreateSaleRequest>(op.payloadJson) }.getOrNull() ?: return@launch
          val adjustedLines = req.lines.mapNotNull { line ->
            val available = balances.firstOrNull { it.branchId == req.branchId && it.productId == line.productId }?.onHandScaled ?: 0L
            val clamped = minOf(line.qtyScaled, available).coerceAtLeast(0L)
            if (clamped <= 0L) null else line.copy(qtyScaled = clamped)
          }
          if (adjustedLines.isEmpty()) {
            _state.update {
              it.copy(
                bannerError = "All items in this queued sale now have zero stock on server. Discard it or replenish inventory first."
              )
            }
            return@launch
          }
          val newGross = adjustedLines.sumOf { line ->
            val sub = ((line.qtyScaled.toDouble() * line.unitPriceCents.toDouble()) / QuantityFixedPoint.SCALE.toDouble()).toLong()
            (sub - line.lineDiscountCents).coerceAtLeast(0L)
          }
          val adjustedTotal = (newGross - req.orderDiscountCents.coerceAtMost(newGross) + req.taxCents).coerceAtLeast(0L)
          val totalPaid = req.payments.sumOf { it.amountCents }
          val adjustedPayments = if (totalPaid > adjustedTotal && req.payments.isNotEmpty()) {
            // Keep tenders proportional / trim last tender to match lower total
            var remaining = adjustedTotal
            req.payments.mapNotNull { p ->
              if (remaining <= 0L) null
              else {
                val use = minOf(p.amountCents, remaining)
                remaining -= use
                p.copy(amountCents = use)
              }
            }
          } else {
            req.payments
          }
          val newKey = generateUuid("sale")
          val updatedReq = req.copy(
            lines = adjustedLines,
            payments = adjustedPayments,
            allowCredit = req.allowCredit || adjustedPayments.sumOf { it.amountCents } < adjustedTotal,
            idempotencyKey = newKey,
          )
          syncRepository.updateOperationPayloadAndRetry(
            id = op.id,
            newIdempotencyKey = newKey,
            newPayloadJson = ThsmsJson.encodeToString(updatedReq),
            newSummarySubtitle = "${adjustedLines.size} line(s) adjusted • ${PriceFormatter.formatMinorUnits(adjustedTotal, store.currencyCode)}",
            updatedAtEpochMs = nowProvider(),
          )
          syncStoreNow(session, store, ignoreBackoff = true)
        }

        SyncOperationType.TRANSFER_STOCK -> {
          val payload = runCatching { ThsmsJson.decodeFromString<TransferStockQueuePayload>(op.payloadJson) }.getOrNull() ?: return@launch
          val available = balances.firstOrNull { it.branchId == payload.fromBranchId && it.productId == payload.productId }?.onHandScaled ?: 0L
          if (available <= 0L) {
            _state.update { it.copy(bannerError = "Source branch now has zero available stock for transfer.") }
            return@launch
          }
          val newQty = minOf(payload.qtyScaled, available)
          val newKey = generateUuid("trf")
          val updatedPayload = payload.copy(qtyScaled = newQty, idempotencyKey = newKey)
          syncRepository.updateOperationPayloadAndRetry(
            id = op.id,
            newIdempotencyKey = newKey,
            newPayloadJson = ThsmsJson.encodeToString(updatedPayload),
            newSummarySubtitle = "Adjusted transfer qty to ${QuantityFixedPoint.formatScaled(newQty, UnitOfMeasure.UNIT, false)}",
            updatedAtEpochMs = nowProvider(),
          )
          syncStoreNow(session, store, ignoreBackoff = true)
        }

        else -> {
          _state.update { it.copy(bannerError = "Automatic quantity adjustment is only supported for sales and transfers.") }
        }
      }
    }
  }

  fun discardOperation(session: AuthSession, store: Store, operationId: String) {
    scope.launch {
      syncRepository.removeOperation(operationId)
      pullAllSnapshotsInternal(session, store)
      updateCheckpointCounts(store.id, lastStatus = "DISCARDED", message = "Discarded queued operation.")
      _state.update { it.copy(bannerInfo = "Discarded queued transaction and restored server state.") }
    }
  }

  fun clearBanners() {
    _state.update { it.copy(bannerError = null, bannerInfo = null) }
  }

  fun clearSessionData() {
    queueJob?.cancel()
    checkpointJob?.cancel()
    connectivityJob?.cancel()
    queueJob = null
    checkpointJob = null
    connectivityJob = null
    boundStore?.id?.let { syncScheduler.cancelSync(it) }
    boundSession = null
    boundStore = null
    scope.launch { syncRepository.clearAllSyncState() }
    _state.value = ThsmsSyncState(isOnline = networkMonitor.checkIsOnlineNow())
  }

  private suspend fun replayOperation(
    session: AuthSession,
    store: Store,
    op: PendingSyncOperation,
  ): AppResult<Unit> {
    return when (op.operationType) {
      SyncOperationType.CREATE_SALE -> {
        val req = ThsmsJson.decodeFromString<CreateSaleRequest>(op.payloadJson)
        when (val res = posRepository.createSale(session, store, req)) {
          is AppResult.Success -> AppResult.Success(Unit)
          is AppResult.Failure -> res
        }
      }
      SyncOperationType.CUSTOMER_PAYMENT -> {
        val p = ThsmsJson.decodeFromString<CustomerPaymentQueuePayload>(op.payloadJson)
        when (
          val res = posRepository.recordCustomerPayment(
            session, store, p.customerId, p.invoiceId, p.amountCents, p.method, p.reference, p.note, p.idempotencyKey, p.allocations
          )
        ) {
          is AppResult.Success -> AppResult.Success(Unit)
          is AppResult.Failure -> res
        }
      }
      SyncOperationType.RECEIVE_STOCK -> {
        val p = ThsmsJson.decodeFromString<ReceiveStockQueuePayload>(op.payloadJson)
        when (
          val res = inventoryRepository.receiveStock(
            session, store, p.branchId, p.productId, p.qtyScaled, p.unitCostCents, p.reorderPointScaled, p.unitOfMeasure, p.note, p.idempotencyKey
          )
        ) {
          is AppResult.Success -> AppResult.Success(Unit)
          is AppResult.Failure -> res
        }
      }
      SyncOperationType.ADJUST_STOCK -> {
        val p = ThsmsJson.decodeFromString<AdjustStockQueuePayload>(op.payloadJson)
        when (
          val res = inventoryRepository.adjustStock(
            session, store, p.branchId, p.productId, p.deltaScaled, p.unitOfMeasure, p.reason, p.note, p.idempotencyKey
          )
        ) {
          is AppResult.Success -> AppResult.Success(Unit)
          is AppResult.Failure -> res
        }
      }
      SyncOperationType.DAMAGED_STOCK -> {
        val p = ThsmsJson.decodeFromString<DamagedStockQueuePayload>(op.payloadJson)
        when (
          val res = inventoryRepository.recordDamagedStock(
            session, store, p.branchId, p.productId, p.qtyScaled, p.deductFromOnHand, p.unitOfMeasure, p.reason, p.note, p.idempotencyKey
          )
        ) {
          is AppResult.Success -> AppResult.Success(Unit)
          is AppResult.Failure -> res
        }
      }
      SyncOperationType.STOCK_COUNT -> {
        val p = ThsmsJson.decodeFromString<StockCountQueuePayload>(op.payloadJson)
        when (
          val res = inventoryRepository.submitStockCount(
            session, store, p.branchId, p.productId, p.countedScaled, p.unitOfMeasure, p.note, p.idempotencyKey
          )
        ) {
          is AppResult.Success -> AppResult.Success(Unit)
          is AppResult.Failure -> res
        }
      }
      SyncOperationType.TRANSFER_STOCK -> {
        val p = ThsmsJson.decodeFromString<TransferStockQueuePayload>(op.payloadJson)
        when (
          val res = inventoryRepository.transferStock(
            session, store, p.fromBranchId, p.toBranchId, p.productId, p.qtyScaled, p.note, p.idempotencyKey
          )
        ) {
          is AppResult.Success -> AppResult.Success(Unit)
          is AppResult.Failure -> res
        }
      }
      SyncOperationType.CREATE_PURCHASE_ORDER -> {
        val req = ThsmsJson.decodeFromString<CreatePurchaseOrderRequest>(op.payloadJson)
        when (val res = financeRepository.createPurchaseOrder(session, store, req)) {
          is AppResult.Success -> AppResult.Success(Unit)
          is AppResult.Failure -> res
        }
      }
      SyncOperationType.RECEIVE_PURCHASE_ORDER -> {
        val req = ThsmsJson.decodeFromString<ReceivePurchaseOrderRequest>(op.payloadJson)
        when (val res = financeRepository.receivePurchaseOrder(session, store, req)) {
          is AppResult.Success -> AppResult.Success(Unit)
          is AppResult.Failure -> res
        }
      }
      SyncOperationType.CREATE_SUPPLIER_INVOICE -> {
        val req = ThsmsJson.decodeFromString<CreateSupplierInvoiceRequest>(op.payloadJson)
        when (val res = financeRepository.createSupplierInvoice(session, store, req)) {
          is AppResult.Success -> AppResult.Success(Unit)
          is AppResult.Failure -> res
        }
      }
      SyncOperationType.RECORD_SUPPLIER_PAYMENT -> {
        val req = ThsmsJson.decodeFromString<RecordSupplierPaymentRequest>(op.payloadJson)
        when (val res = financeRepository.recordSupplierPayment(session, store, req)) {
          is AppResult.Success -> AppResult.Success(Unit)
          is AppResult.Failure -> res
        }
      }
      SyncOperationType.CREATE_SALES_RETURN -> {
        val req = ThsmsJson.decodeFromString<CreateSalesReturnRequest>(op.payloadJson)
        when (val res = financeRepository.createSalesReturn(session, store, req)) {
          is AppResult.Success -> AppResult.Success(Unit)
          is AppResult.Failure -> res
        }
      }
      SyncOperationType.CREATE_PURCHASE_RETURN -> {
        val req = ThsmsJson.decodeFromString<CreatePurchaseReturnRequest>(op.payloadJson)
        when (val res = financeRepository.createPurchaseReturn(session, store, req)) {
          is AppResult.Success -> AppResult.Success(Unit)
          is AppResult.Failure -> res
        }
      }
      SyncOperationType.RECORD_EXPENSE -> {
        val req = ThsmsJson.decodeFromString<RecordExpenseRequest>(op.payloadJson)
        when (val res = financeRepository.recordExpense(session, store, req)) {
          is AppResult.Success -> AppResult.Success(Unit)
          is AppResult.Failure -> res
        }
      }
      SyncOperationType.CASHBOOK_ADJUSTMENT -> {
        val req = ThsmsJson.decodeFromString<RecordCashbookAdjustmentRequest>(op.payloadJson)
        when (val res = financeRepository.recordCashbookAdjustment(session, store, req)) {
          is AppResult.Success -> AppResult.Success(Unit)
          is AppResult.Failure -> res
        }
      }
      SyncOperationType.CLOSE_DAILY_REGISTER -> {
        val req = ThsmsJson.decodeFromString<CloseDailyRegisterRequest>(op.payloadJson)
        when (val res = financeRepository.closeDailyRegister(session, store, req)) {
          is AppResult.Success -> AppResult.Success(Unit)
          is AppResult.Failure -> res
        }
      }
    }
  }

  private suspend fun pullAllSnapshotsInternal(session: AuthSession, store: Store): Boolean {
    val c = catalogRepository.syncCatalog(session, store) is AppResult.Success
    val i = inventoryRepository.syncInventory(session, store) is AppResult.Success
    val p = posRepository.syncPos(session, store) is AppResult.Success
    val f = financeRepository.syncFinance(session, store) is AppResult.Success
    return c && i && p && f
  }

  private suspend fun buildConflictDetails(
    storeId: String,
    op: PendingSyncOperation,
    error: AppError,
  ): SyncConflictDetails {
    val conflictType = classifyConflict(error)
    val balances: List<InventoryBalance> = runCatching {
      inventoryRepository.observeBalances(storeId, branchId = null).first()
    }.getOrDefault(emptyList())

    val affectedLines = when (op.operationType) {
      SyncOperationType.CREATE_SALE -> {
        val req = runCatching { ThsmsJson.decodeFromString<CreateSaleRequest>(op.payloadJson) }.getOrNull()
        req?.lines?.mapNotNull { line ->
          val bal = balances.firstOrNull { it.branchId == req.branchId && it.productId == line.productId }
          val avail = bal?.onHandScaled ?: 0L
          if (avail < line.qtyScaled) {
            StockConflictLine(
              productId = line.productId,
              sku = bal?.sku ?: "",
              productName = bal?.productName ?: line.productId,
              unitOfMeasure = bal?.unitOfMeasure ?: UnitOfMeasure.UNIT,
              requestedScaled = line.qtyScaled,
              availableOnServerScaled = avail,
            )
          } else {
            null
          }
        }.orEmpty()
      }
      SyncOperationType.TRANSFER_STOCK -> {
        val p = runCatching { ThsmsJson.decodeFromString<TransferStockQueuePayload>(op.payloadJson) }.getOrNull()
        if (p != null) {
          val bal = balances.firstOrNull { it.branchId == p.fromBranchId && it.productId == p.productId }
          val avail = bal?.onHandScaled ?: 0L
          if (avail < p.qtyScaled) {
            listOf(
              StockConflictLine(
                productId = p.productId,
                sku = bal?.sku ?: "",
                productName = bal?.productName ?: p.productId,
                unitOfMeasure = bal?.unitOfMeasure ?: UnitOfMeasure.UNIT,
                requestedScaled = p.qtyScaled,
                availableOnServerScaled = avail,
              )
            )
          } else emptyList()
        } else emptyList()
      }
      else -> emptyList()
    }

    val canAutoAdjust = affectedLines.any { it.availableOnServerScaled > 0L } &&
      (op.operationType == SyncOperationType.CREATE_SALE || op.operationType == SyncOperationType.TRANSFER_STOCK)

    return SyncConflictDetails(
      conflictType = conflictType,
      serverMessage = error.message,
      branchId = op.branchId,
      affectedLines = affectedLines,
      canAutoAdjustToAvailable = canAutoAdjust,
    )
  }

  private fun replaceIdempotencyKeyInPayload(op: PendingSyncOperation, newKey: String): String =
    when (op.operationType) {
      SyncOperationType.CREATE_SALE ->
        ThsmsJson.encodeToString(ThsmsJson.decodeFromString<CreateSaleRequest>(op.payloadJson).copy(idempotencyKey = newKey))
      SyncOperationType.CUSTOMER_PAYMENT ->
        ThsmsJson.encodeToString(ThsmsJson.decodeFromString<CustomerPaymentQueuePayload>(op.payloadJson).copy(idempotencyKey = newKey))
      SyncOperationType.RECEIVE_STOCK ->
        ThsmsJson.encodeToString(ThsmsJson.decodeFromString<ReceiveStockQueuePayload>(op.payloadJson).copy(idempotencyKey = newKey))
      SyncOperationType.ADJUST_STOCK ->
        ThsmsJson.encodeToString(ThsmsJson.decodeFromString<AdjustStockQueuePayload>(op.payloadJson).copy(idempotencyKey = newKey))
      SyncOperationType.DAMAGED_STOCK ->
        ThsmsJson.encodeToString(ThsmsJson.decodeFromString<DamagedStockQueuePayload>(op.payloadJson).copy(idempotencyKey = newKey))
      SyncOperationType.STOCK_COUNT ->
        ThsmsJson.encodeToString(ThsmsJson.decodeFromString<StockCountQueuePayload>(op.payloadJson).copy(idempotencyKey = newKey))
      SyncOperationType.TRANSFER_STOCK ->
        ThsmsJson.encodeToString(ThsmsJson.decodeFromString<TransferStockQueuePayload>(op.payloadJson).copy(idempotencyKey = newKey))
      SyncOperationType.CREATE_PURCHASE_ORDER ->
        ThsmsJson.encodeToString(ThsmsJson.decodeFromString<CreatePurchaseOrderRequest>(op.payloadJson).copy(idempotencyKey = newKey))
      SyncOperationType.RECEIVE_PURCHASE_ORDER ->
        ThsmsJson.encodeToString(ThsmsJson.decodeFromString<ReceivePurchaseOrderRequest>(op.payloadJson).copy(idempotencyKey = newKey))
      SyncOperationType.CREATE_SUPPLIER_INVOICE ->
        ThsmsJson.encodeToString(ThsmsJson.decodeFromString<CreateSupplierInvoiceRequest>(op.payloadJson).copy(idempotencyKey = newKey))
      SyncOperationType.RECORD_SUPPLIER_PAYMENT ->
        ThsmsJson.encodeToString(ThsmsJson.decodeFromString<RecordSupplierPaymentRequest>(op.payloadJson).copy(idempotencyKey = newKey))
      SyncOperationType.CREATE_SALES_RETURN ->
        ThsmsJson.encodeToString(ThsmsJson.decodeFromString<CreateSalesReturnRequest>(op.payloadJson).copy(idempotencyKey = newKey))
      SyncOperationType.CREATE_PURCHASE_RETURN ->
        ThsmsJson.encodeToString(ThsmsJson.decodeFromString<CreatePurchaseReturnRequest>(op.payloadJson).copy(idempotencyKey = newKey))
      SyncOperationType.RECORD_EXPENSE ->
        ThsmsJson.encodeToString(ThsmsJson.decodeFromString<RecordExpenseRequest>(op.payloadJson).copy(idempotencyKey = newKey))
      SyncOperationType.CASHBOOK_ADJUSTMENT ->
        ThsmsJson.encodeToString(ThsmsJson.decodeFromString<RecordCashbookAdjustmentRequest>(op.payloadJson).copy(idempotencyKey = newKey))
      SyncOperationType.CLOSE_DAILY_REGISTER ->
        ThsmsJson.encodeToString(ThsmsJson.decodeFromString<CloseDailyRegisterRequest>(op.payloadJson).copy(idempotencyKey = newKey))
    }

  private suspend fun updateCheckpointCounts(storeId: String, lastStatus: String, message: String) {
    val all = syncRepository.listPendingOperations(storeId)
    val existing = syncRepository.getCheckpoint(storeId)
    syncRepository.upsertCheckpoint(
      SyncCheckpoint(
        storeId = storeId,
        deviceId = existing?.deviceId?.ifBlank { deviceId } ?: deviceId,
        lastPullAtEpochMs = existing?.lastPullAtEpochMs ?: 0L,
        lastPushAtEpochMs = existing?.lastPushAtEpochMs ?: 0L,
        lastSyncStatus = lastStatus,
        lastSyncMessage = message,
        pendingCount = all.count { it.status != SyncOperationStatus.CONFLICT },
        conflictCount = all.count { it.status == SyncOperationStatus.CONFLICT },
      )
    )
  }

  private fun observeStoreSync(storeId: String) {
    queueJob?.cancel()
    checkpointJob?.cancel()
    queueJob = scope.launch {
      syncRepository.observePendingOperations(storeId).collect { list ->
        _state.update { it.copy(pendingOperations = list) }
      }
    }
    checkpointJob = scope.launch {
      syncRepository.observeSyncCheckpoint(storeId).collect { cp ->
        _state.update { it.copy(checkpoint = cp) }
      }
    }
  }
}
