package com.thsms.shared.business

import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.generateUuid
import com.thsms.shared.domain.gateway.InventoryRepository
import com.thsms.shared.domain.model.AdjustStockQueuePayload
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.Branch
import com.thsms.shared.domain.model.DamagedStockQueuePayload
import com.thsms.shared.domain.model.InventoryBalance
import com.thsms.shared.domain.model.InventoryMovement
import com.thsms.shared.domain.model.InventoryValuationSummary
import com.thsms.shared.domain.model.ReceiveStockQueuePayload
import com.thsms.shared.domain.model.ReconciliationReport
import com.thsms.shared.domain.model.StockCountQueuePayload
import com.thsms.shared.domain.model.StockCountRecord
import com.thsms.shared.domain.model.StockTransferRecord
import com.thsms.shared.domain.model.Store
import com.thsms.shared.domain.model.TransferStockQueuePayload
import com.thsms.shared.domain.model.UnitOfMeasure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ThsmsInventoryState(
  val activeStoreId: String? = null,
  val selectedBranchId: String? = null,
  val branches: List<Branch> = emptyList(),
  val allBalances: List<InventoryBalance> = emptyList(),
  val filteredBalances: List<InventoryBalance> = emptyList(),
  val movements: List<InventoryMovement> = emptyList(),
  val stockCounts: List<StockCountRecord> = emptyList(),
  val stockTransfers: List<StockTransferRecord> = emptyList(),
  val reconciliations: List<ReconciliationReport> = emptyList(),
  val latestReconciliation: ReconciliationReport? = null,
  val valuationSummary: InventoryValuationSummary = InventoryValuationSummary(),
  val searchQuery: String = "",
  val lowStockOnly: Boolean = false,
  val isBusy: Boolean = false,
  val bannerError: String? = null,
  val bannerInfo: String? = null,
) {
  val selectedBranch: Branch?
    get() = branches.firstOrNull { it.id == selectedBranchId }
      ?: branches.firstOrNull { it.isDefault }
      ?: branches.firstOrNull()
}

class ThsmsInventoryCoordinator(
  private val inventoryRepository: InventoryRepository,
  dispatchers: AppDispatchers,
  private val syncCoordinator: ThsmsSyncCoordinator? = null,
) {
  private val scope = CoroutineScope(SupervisorJob() + dispatchers.main)
  private var branchesJob: Job? = null
  private var balancesJob: Job? = null
  private var movementsJob: Job? = null
  private var countsJob: Job? = null
  private var transfersJob: Job? = null

  private val _state = MutableStateFlow(ThsmsInventoryState())
  val state: StateFlow<ThsmsInventoryState> = _state.asStateFlow()

  fun bindStore(session: AuthSession, store: Store) {
    if (_state.value.activeStoreId != store.id) {
      observeStoreInventory(store.id, branchId = null)
      _state.update {
        ThsmsInventoryState(
          activeStoreId = store.id,
          valuationSummary = InventoryValuationSummary(currencyCode = store.currencyCode),
        )
      }
    }
    syncInventory(session, store)
  }

  fun syncInventory(session: AuthSession, store: Store) {
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null) }
      when (val res = inventoryRepository.syncInventory(session, store)) {
        is AppResult.Success -> {
          val snap = res.value
          _state.update { current ->
            val resolvedBranchId = current.selectedBranchId
              ?.takeIf { id -> snap.branches.any { it.id == id } }
              ?: snap.branches.firstOrNull { it.isDefault }?.id
              ?: snap.branches.firstOrNull()?.id
            val next = current.copy(
              isBusy = false,
              branches = snap.branches,
              selectedBranchId = resolvedBranchId,
              allBalances = snap.balances,
              movements = snap.movements,
              stockCounts = snap.stockCounts,
              stockTransfers = snap.stockTransfers,
              reconciliations = snap.reconciliations,
              latestReconciliation = snap.reconciliations.firstOrNull(),
            )
            recomputeDerived(next, store.currencyCode)
          }
        }
        is AppResult.Failure -> {
          _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
        }
      }
    }
  }

  fun selectBranch(branchId: String?, currencyCode: String) {
    _state.update { current ->
      val next = current.copy(selectedBranchId = branchId)
      recomputeDerived(next, currencyCode)
    }
  }

  fun updateSearchQuery(query: String, currencyCode: String) {
    _state.update { current ->
      val next = current.copy(searchQuery = query)
      recomputeDerived(next, currencyCode)
    }
  }

  fun toggleLowStockOnly(lowStockOnly: Boolean, currencyCode: String) {
    _state.update { current ->
      val next = current.copy(lowStockOnly = lowStockOnly)
      recomputeDerived(next, currencyCode)
    }
  }

  fun saveBranch(
    session: AuthSession,
    store: Store,
    branchId: String?,
    code: String,
    name: String,
    address: String,
    isDefault: Boolean,
    isActive: Boolean = true,
  ) {
    val validation = ThsmsValidators.validateBranchInput(code, name, address)
    if (validation != null) {
      _state.update { it.copy(bannerError = validation.message) }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      when (
        val res = inventoryRepository.upsertBranch(
          session = session,
          store = store,
          branchId = branchId,
          code = code.trim().uppercase(),
          name = name.trim(),
          address = address.trim(),
          isDefault = isDefault,
          isActive = isActive,
        )
      ) {
        is AppResult.Success -> {
          val saved = res.value
          _state.update { current ->
            val updatedBranches = (current.branches.filterNot { it.id == saved.id } + saved)
              .sortedWith(compareByDescending<Branch> { it.isDefault }.thenBy { it.name.lowercase() })
            val next = current.copy(
              isBusy = false,
              branches = updatedBranches,
              selectedBranchId = current.selectedBranchId ?: saved.id,
              bannerInfo = "Saved branch '${saved.name}' (${saved.code}).",
            )
            recomputeDerived(next, store.currencyCode)
          }
        }
        is AppResult.Failure -> {
          _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
        }
      }
    }
  }

  fun receiveStock(
    session: AuthSession,
    store: Store,
    branchId: String,
    productId: String,
    qtyInput: String,
    unitCostCents: Long,
    reorderPointInput: String?,
    unitOfMeasure: UnitOfMeasure,
    note: String,
  ) {
    val qtyScaled = QuantityFixedPoint.parsePositiveToScaled(qtyInput, unitOfMeasure.allowDecimal)
    val validation = ThsmsValidators.validatePositiveQtyScaled(qtyScaled, "Received quantity")
    if (validation != null) {
      _state.update { it.copy(bannerError = validation.message) }
      return
    }
    if (unitCostCents < 0L) {
      _state.update { it.copy(bannerError = "Unit cost cannot be negative.") }
      return
    }
    val reorderScaled = reorderPointInput?.takeIf { it.isNotBlank() }?.let { raw ->
      val parsed = QuantityFixedPoint.parseToScaled(raw, unitOfMeasure.allowDecimal)
      if (parsed == null) {
        _state.update { it.copy(bannerError = "Reorder point must be a valid non-negative decimal.") }
        return
      }
      parsed
    }

    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      val idemKey = generateUuid("rcv")
      val queuePayload = ReceiveStockQueuePayload(
        branchId = branchId,
        productId = productId,
        qtyScaled = qtyScaled!!,
        unitCostCents = unitCostCents,
        reorderPointScaled = reorderScaled,
        unitOfMeasure = unitOfMeasure,
        note = note.trim(),
        idempotencyKey = idemKey,
      )
      val subtitle = "${QuantityFixedPoint.formatScaled(qtyScaled, unitOfMeasure, true)} • Product $productId"
      val sc = syncCoordinator
      if (sc != null && !sc.isNetworkOnline()) {
        sc.enqueueReceiveStock(session, store, queuePayload, subtitle)
        _state.update { it.copy(isBusy = false, bannerInfo = "Offline: stock receiving queued (${idemKey.takeLast(6)}).") }
        return@launch
      }
      when (
        val res = inventoryRepository.receiveStock(
          session = session,
          store = store,
          branchId = branchId,
          productId = productId,
          qtyScaled = qtyScaled,
          unitCostCents = unitCostCents,
          reorderPointScaled = reorderScaled,
          unitOfMeasure = unitOfMeasure,
          note = note.trim(),
          idempotencyKey = idemKey,
        )
      ) {
        is AppResult.Success -> {
          val (balance, movement) = res.value
          applySingleBalanceMutation(
            balance = balance,
            movement = movement,
            currencyCode = store.currencyCode,
            infoMessage = "Received ${QuantityFixedPoint.formatScaled(movement.deltaScaled, balance.unitOfMeasure, true)} into ${balance.branchName}. WAC: ${PriceFormatter.formatMinorUnits(balance.weightedAvgCostCents, store.currencyCode)}",
          )
        }
        is AppResult.Failure -> {
          if (sc != null && shouldQueueOffline(res.error)) {
            sc.enqueueReceiveStock(session, store, queuePayload, subtitle)
            _state.update { it.copy(isBusy = false, bannerInfo = "Connection interrupted: stock receiving queued (${idemKey.takeLast(6)}).") }
          } else {
            _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
          }
        }
      }
    }
  }

  fun adjustStock(
    session: AuthSession,
    store: Store,
    branchId: String,
    productId: String,
    deltaInput: String,
    unitOfMeasure: UnitOfMeasure,
    reason: String,
    note: String,
  ) {
    val deltaScaled = QuantityFixedPoint.parseSignedToScaled(deltaInput, unitOfMeasure.allowDecimal)
    val validation = ThsmsValidators.validateNonZeroDeltaScaled(deltaScaled)
    if (validation != null) {
      _state.update { it.copy(bannerError = validation.message) }
      return
    }
    if (reason.isBlank()) {
      _state.update { it.copy(bannerError = "Provide a reason for the stock adjustment.") }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      val idemKey = generateUuid("adj")
      val queuePayload = AdjustStockQueuePayload(
        branchId = branchId,
        productId = productId,
        deltaScaled = deltaScaled!!,
        unitOfMeasure = unitOfMeasure,
        reason = reason.trim(),
        note = note.trim(),
        idempotencyKey = idemKey,
      )
      val subtitle = "${QuantityFixedPoint.formatScaled(deltaScaled, unitOfMeasure, true)} • ${reason.trim()}"
      val sc = syncCoordinator
      if (sc != null && !sc.isNetworkOnline()) {
        sc.enqueueAdjustStock(session, store, queuePayload, subtitle)
        _state.update { it.copy(isBusy = false, bannerInfo = "Offline: stock adjustment queued (${idemKey.takeLast(6)}).") }
        return@launch
      }
      when (
        val res = inventoryRepository.adjustStock(
          session = session,
          store = store,
          branchId = branchId,
          productId = productId,
          deltaScaled = deltaScaled,
          unitOfMeasure = unitOfMeasure,
          reason = reason.trim(),
          note = note.trim(),
          idempotencyKey = idemKey,
        )
      ) {
        is AppResult.Success -> {
          val (balance, movement) = res.value
          applySingleBalanceMutation(
            balance = balance,
            movement = movement,
            currencyCode = store.currencyCode,
            infoMessage = "Adjusted ${balance.sku} by ${QuantityFixedPoint.formatScaled(movement.deltaScaled, balance.unitOfMeasure, true)}. New on-hand: ${QuantityFixedPoint.formatScaled(balance.onHandScaled, balance.unitOfMeasure, true)}.",
          )
        }
        is AppResult.Failure -> {
          if (sc != null && shouldQueueOffline(res.error)) {
            sc.enqueueAdjustStock(session, store, queuePayload, subtitle)
            _state.update { it.copy(isBusy = false, bannerInfo = "Connection interrupted: stock adjustment queued (${idemKey.takeLast(6)}).") }
          } else {
            _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
          }
        }
      }
    }
  }

  fun recordDamagedStock(
    session: AuthSession,
    store: Store,
    branchId: String,
    productId: String,
    qtyInput: String,
    deductFromOnHand: Boolean,
    unitOfMeasure: UnitOfMeasure,
    reason: String,
    note: String,
  ) {
    val qtyScaled = QuantityFixedPoint.parsePositiveToScaled(qtyInput, unitOfMeasure.allowDecimal)
    val validation = ThsmsValidators.validatePositiveQtyScaled(qtyScaled, "Damaged quantity")
    if (validation != null) {
      _state.update { it.copy(bannerError = validation.message) }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      val idemKey = generateUuid("dmg")
      val cleanReason = reason.trim().ifBlank { "Damaged goods" }
      val queuePayload = DamagedStockQueuePayload(
        branchId = branchId,
        productId = productId,
        qtyScaled = qtyScaled!!,
        deductFromOnHand = deductFromOnHand,
        unitOfMeasure = unitOfMeasure,
        reason = cleanReason,
        note = note.trim(),
        idempotencyKey = idemKey,
      )
      val subtitle = "${QuantityFixedPoint.formatScaled(qtyScaled, unitOfMeasure, true)} • $cleanReason"
      val sc = syncCoordinator
      if (sc != null && !sc.isNetworkOnline()) {
        sc.enqueueDamagedStock(session, store, queuePayload, subtitle)
        _state.update { it.copy(isBusy = false, bannerInfo = "Offline: damaged write-off queued (${idemKey.takeLast(6)}).") }
        return@launch
      }
      when (
        val res = inventoryRepository.recordDamagedStock(
          session = session,
          store = store,
          branchId = branchId,
          productId = productId,
          qtyScaled = qtyScaled,
          deductFromOnHand = deductFromOnHand,
          unitOfMeasure = unitOfMeasure,
          reason = cleanReason,
          note = note.trim(),
          idempotencyKey = idemKey,
        )
      ) {
        is AppResult.Success -> {
          val (balance, movement) = res.value
          applySingleBalanceMutation(
            balance = balance,
            movement = movement,
            currencyCode = store.currencyCode,
            infoMessage = "Recorded ${QuantityFixedPoint.formatScaled(qtyScaled, balance.unitOfMeasure, true)} damaged for ${balance.sku}.",
          )
        }
        is AppResult.Failure -> {
          if (sc != null && shouldQueueOffline(res.error)) {
            sc.enqueueDamagedStock(session, store, queuePayload, subtitle)
            _state.update { it.copy(isBusy = false, bannerInfo = "Connection interrupted: damaged write-off queued (${idemKey.takeLast(6)}).") }
          } else {
            _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
          }
        }
      }
    }
  }

  fun submitStockCount(
    session: AuthSession,
    store: Store,
    branchId: String,
    productId: String,
    countedInput: String,
    unitOfMeasure: UnitOfMeasure,
    note: String,
  ) {
    val countedScaled = QuantityFixedPoint.parseToScaled(countedInput, unitOfMeasure.allowDecimal)
    if (countedScaled == null) {
      _state.update { it.copy(bannerError = "Counted quantity must be a valid non-negative decimal (up to 4 decimal places).") }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      val idemKey = generateUuid("cnt")
      val queuePayload = StockCountQueuePayload(
        branchId = branchId,
        productId = productId,
        countedScaled = countedScaled,
        unitOfMeasure = unitOfMeasure,
        note = note.trim(),
        idempotencyKey = idemKey,
      )
      val subtitle = "Counted ${QuantityFixedPoint.formatScaled(countedScaled, unitOfMeasure, true)}"
      val sc = syncCoordinator
      if (sc != null && !sc.isNetworkOnline()) {
        sc.enqueueStockCount(session, store, queuePayload, subtitle)
        _state.update { it.copy(isBusy = false, bannerInfo = "Offline: stock count queued (${idemKey.takeLast(6)}).") }
        return@launch
      }
      when (
        val res = inventoryRepository.submitStockCount(
          session = session,
          store = store,
          branchId = branchId,
          productId = productId,
          countedScaled = countedScaled,
          unitOfMeasure = unitOfMeasure,
          note = note.trim(),
          idempotencyKey = idemKey,
        )
      ) {
        is AppResult.Success -> {
          val (balance, countRecord, movement) = res.value
          _state.update { current ->
            val updatedBalances = (current.allBalances.filterNot { it.id == balance.id } + balance)
              .sortedBy { it.productName.lowercase() }
            val updatedMovements = if (movement != null) {
              listOf(movement) + current.movements.filterNot { it.id == movement.id }
            } else {
              current.movements
            }
            val updatedCounts = listOf(countRecord) + current.stockCounts.filterNot { it.id == countRecord.id }
            val next = current.copy(
              isBusy = false,
              allBalances = updatedBalances,
              movements = updatedMovements,
              stockCounts = updatedCounts,
              bannerInfo = "Stock count posted for ${balance.sku}: variance ${QuantityFixedPoint.formatScaled(countRecord.varianceScaled, balance.unitOfMeasure, true)}.",
            )
            recomputeDerived(next, store.currencyCode)
          }
        }
        is AppResult.Failure -> {
          if (sc != null && shouldQueueOffline(res.error)) {
            sc.enqueueStockCount(session, store, queuePayload, subtitle)
            _state.update { it.copy(isBusy = false, bannerInfo = "Connection interrupted: stock count queued (${idemKey.takeLast(6)}).") }
          } else {
            _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
          }
        }
      }
    }
  }

  fun transferStock(
    session: AuthSession,
    store: Store,
    fromBranchId: String,
    toBranchId: String,
    productId: String,
    qtyInput: String,
    allowDecimal: Boolean,
    note: String,
  ) {
    val qtyScaled = QuantityFixedPoint.parsePositiveToScaled(qtyInput, allowDecimal)
    val validation = ThsmsValidators.validateTransferInput(fromBranchId, toBranchId, qtyScaled)
    if (validation != null) {
      _state.update { it.copy(bannerError = validation.message) }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      val idemKey = generateUuid("trf")
      val queuePayload = TransferStockQueuePayload(
        fromBranchId = fromBranchId,
        toBranchId = toBranchId,
        productId = productId,
        qtyScaled = qtyScaled!!,
        note = note.trim(),
        idempotencyKey = idemKey,
      )
      val subtitle = "${QuantityFixedPoint.formatScaled(qtyScaled, UnitOfMeasure.UNIT, false)} • $fromBranchId -> $toBranchId"
      val sc = syncCoordinator
      if (sc != null && !sc.isNetworkOnline()) {
        sc.enqueueTransferStock(session, store, queuePayload, subtitle)
        _state.update { it.copy(isBusy = false, bannerInfo = "Offline: stock transfer queued (${idemKey.takeLast(6)}).") }
        return@launch
      }
      when (
        val res = inventoryRepository.transferStock(
          session = session,
          store = store,
          fromBranchId = fromBranchId,
          toBranchId = toBranchId,
          productId = productId,
          qtyScaled = qtyScaled,
          note = note.trim(),
          idempotencyKey = idemKey,
        )
      ) {
        is AppResult.Success -> {
          val (transfer, fromBal, toBal) = res.value
          _state.update { current ->
            val updatedBalances = (current.allBalances.filterNot { it.id == fromBal.id || it.id == toBal.id } + fromBal + toBal)
              .sortedBy { it.productName.lowercase() }
            val updatedTransfers = listOf(transfer) + current.stockTransfers.filterNot { it.id == transfer.id }
            val next = current.copy(
              isBusy = false,
              allBalances = updatedBalances,
              stockTransfers = updatedTransfers,
              bannerInfo = "Transferred ${QuantityFixedPoint.formatScaled(transfer.qtyScaled, transfer.unitOfMeasure, true)} from ${transfer.fromBranchName} to ${transfer.toBranchName}.",
            )
            recomputeDerived(next, store.currencyCode)
          }
          // Refresh movements ledger so both TRANSFER_OUT and TRANSFER_IN entries appear immediately
          syncInventory(session, store)
        }
        is AppResult.Failure -> {
          if (sc != null && shouldQueueOffline(res.error)) {
            sc.enqueueTransferStock(session, store, queuePayload, subtitle)
            _state.update { it.copy(isBusy = false, bannerInfo = "Connection interrupted: stock transfer queued (${idemKey.takeLast(6)}).") }
          } else {
            _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
          }
        }
      }
    }
  }

  private fun shouldQueueOffline(error: AppError): Boolean =
    syncCoordinator != null && (!syncCoordinator.isNetworkOnline() || ThsmsSyncCoordinator.isTransientNetworkError(error))

  fun runReconciliation(session: AuthSession, store: Store, branchId: String) {
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      when (val res = inventoryRepository.reconcileBranchInventory(session, store, branchId)) {
        is AppResult.Success -> {
          val report = res.value
          _state.update { current ->
            current.copy(
              isBusy = false,
              latestReconciliation = report,
              reconciliations = listOf(report) + current.reconciliations.filterNot { it.id == report.id },
              bannerInfo = if (report.isClean) {
                "Reconciliation passed cleanly for ${report.branchName} (${report.checkedBalanceCount} balances verified against ${report.checkedMovementCount} movements)."
              } else {
                "Reconciliation detected ${report.discrepancies.size} discrepancy(ies) in ${report.branchName}."
              },
            )
          }
        }
        is AppResult.Failure -> _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
      }
    }
  }

  fun clearBanners() {
    _state.update { it.copy(bannerError = null, bannerInfo = null) }
  }

  fun clearSessionData() {
    branchesJob?.cancel()
    balancesJob?.cancel()
    movementsJob?.cancel()
    countsJob?.cancel()
    transfersJob?.cancel()
    scope.launch { inventoryRepository.clearCache() }
    _state.value = ThsmsInventoryState()
  }

  private fun applySingleBalanceMutation(
    balance: InventoryBalance,
    movement: InventoryMovement,
    currencyCode: String,
    infoMessage: String,
  ) {
    _state.update { current ->
      val updatedBalances = (current.allBalances.filterNot { it.id == balance.id } + balance)
        .sortedBy { it.productName.lowercase() }
      val updatedMovements = listOf(movement) + current.movements.filterNot { it.id == movement.id }
      val next = current.copy(
        isBusy = false,
        allBalances = updatedBalances,
        movements = updatedMovements,
        bannerInfo = infoMessage,
      )
      recomputeDerived(next, currencyCode)
    }
  }

  private fun observeStoreInventory(storeId: String, branchId: String?) {
    branchesJob?.cancel()
    balancesJob?.cancel()
    movementsJob?.cancel()
    countsJob?.cancel()
    transfersJob?.cancel()

    val currency = _state.value.valuationSummary.currencyCode
    branchesJob = scope.launch {
      inventoryRepository.observeBranches(storeId).collect { list ->
        _state.update { current ->
          val resolved = current.selectedBranchId?.takeIf { id -> list.any { it.id == id } }
            ?: list.firstOrNull { it.isDefault }?.id
            ?: list.firstOrNull()?.id
          recomputeDerived(current.copy(branches = list, selectedBranchId = resolved), currency)
        }
      }
    }
    balancesJob = scope.launch {
      inventoryRepository.observeBalances(storeId, branchId).collect { list ->
        _state.update { current -> recomputeDerived(current.copy(allBalances = list), currency) }
      }
    }
    movementsJob = scope.launch {
      inventoryRepository.observeMovements(storeId, branchId).collect { list ->
        _state.update { it.copy(movements = list) }
      }
    }
    countsJob = scope.launch {
      inventoryRepository.observeStockCounts(storeId, branchId).collect { list ->
        _state.update { it.copy(stockCounts = list) }
      }
    }
    transfersJob = scope.launch {
      inventoryRepository.observeStockTransfers(storeId).collect { list ->
        _state.update { it.copy(stockTransfers = list) }
      }
    }
  }

  private fun recomputeDerived(
    state: ThsmsInventoryState,
    currencyCode: String,
  ): ThsmsInventoryState {
    val activeBranchId = state.selectedBranch?.id
    val branchBalances = if (activeBranchId != null) {
      state.allBalances.filter { it.branchId == activeBranchId }
    } else {
      state.allBalances
    }
    val q = state.searchQuery.trim().lowercase()
    val filtered = branchBalances.filter { bal ->
      val matchesLow = !state.lowStockOnly || bal.isLowStock
      val matchesQuery = q.isEmpty() ||
        bal.productName.lowercase().contains(q) ||
        bal.sku.lowercase().contains(q) ||
        bal.branchName.lowercase().contains(q)
      matchesLow && matchesQuery
    }
    val summary = InventoryValuationSummary(
      totalProducts = branchBalances.size,
      totalOnHandScaled = branchBalances.sumOf { it.onHandScaled },
      totalDamagedScaled = branchBalances.sumOf { it.damagedScaled },
      totalValuationCents = branchBalances.sumOf { it.valuationCents },
      lowStockCount = branchBalances.count { it.isLowStock },
      currencyCode = currencyCode,
    )
    return state.copy(
      filteredBalances = filtered,
      valuationSummary = summary,
    )
  }
}
