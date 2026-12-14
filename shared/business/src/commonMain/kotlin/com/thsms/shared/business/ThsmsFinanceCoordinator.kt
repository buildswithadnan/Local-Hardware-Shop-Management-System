package com.thsms.shared.business

import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.currentEpochMillis
import com.thsms.shared.core.generateUuid
import com.thsms.shared.domain.gateway.FinanceRepository
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.Branch
import com.thsms.shared.domain.model.CashbookDirection
import com.thsms.shared.domain.model.CashbookEntry
import com.thsms.shared.domain.model.CashbookEntryType
import com.thsms.shared.domain.model.CloseDailyRegisterRequest
import com.thsms.shared.domain.model.CreatePurchaseOrderLineInput
import com.thsms.shared.domain.model.CreatePurchaseOrderRequest
import com.thsms.shared.domain.model.CreatePurchaseReturnRequest
import com.thsms.shared.domain.model.CreateSalesReturnRequest
import com.thsms.shared.domain.model.CreateSupplierInvoiceRequest
import com.thsms.shared.domain.model.DailyClosingRecord
import com.thsms.shared.domain.model.ExpenseCategory
import com.thsms.shared.domain.model.ExpenseRecord
import com.thsms.shared.domain.model.PaymentAllocationInput
import com.thsms.shared.domain.model.PaymentMethod
import com.thsms.shared.domain.model.PurchaseOrder
import com.thsms.shared.domain.model.PurchaseReturnLineInput
import com.thsms.shared.domain.model.PurchaseReturnRecord
import com.thsms.shared.domain.model.ReceivePurchaseOrderLineInput
import com.thsms.shared.domain.model.ReceivePurchaseOrderRequest
import com.thsms.shared.domain.model.RecordCashbookAdjustmentRequest
import com.thsms.shared.domain.model.RecordExpenseRequest
import com.thsms.shared.domain.model.RecordSupplierPaymentRequest
import com.thsms.shared.domain.model.ReturnRefundMethod
import com.thsms.shared.domain.model.SalesReturnLineInput
import com.thsms.shared.domain.model.SalesReturnRecord
import com.thsms.shared.domain.model.Store
import com.thsms.shared.domain.model.Supplier
import com.thsms.shared.domain.model.SupplierInvoice
import com.thsms.shared.domain.model.SupplierLedgerEntry
import com.thsms.shared.domain.model.SupplierPaymentRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Converts UTC epoch millis to YYYY-MM-DD (Howard Hinnant civil-from-days algorithm). */
fun epochMillisToBusinessDate(epochMs: Long): String {
  val day = 86_400_000L
  val epochDays = if (epochMs >= 0L) epochMs / day else (epochMs - (day - 1L)) / day
  val z = epochDays + 719_468L
  val era = (if (z >= 0L) z else z - 146_096L) / 146_097L
  val doe = z - era * 146_097L
  val yoe = (doe - doe / 1460L + doe / 36524L - doe / 146096L) / 365L
  var y = yoe + era * 400L
  val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
  val mp = (5L * doy + 2L) / 153L
  val d = doy - (153L * mp + 2L) / 5L + 1L
  val m = mp + (if (mp < 10L) 3L else -9L)
  if (m <= 2L) y += 1L
  val yr = y.toString().padStart(4, '0')
  val mo = m.toString().padStart(2, '0')
  val da = d.toString().padStart(2, '0')
  return "$yr-$mo-$da"
}

data class ThsmsFinanceState(
  val activeStoreId: String? = null,
  val currencyCode: String = "USD",
  val selectedBranchId: String? = null,
  val activeBusinessDate: String = epochMillisToBusinessDate(currentEpochMillis()),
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
  val totalPayableCents: Long = 0L,
  val todayCashInCents: Long = 0L,
  val todayCashOutCents: Long = 0L,
  val todayOpeningFloatCents: Long = 0L,
  val todayExpectedCashCents: Long = 0L,
  val todayDigitalNetCents: Long = 0L,
  val todayExpensesCents: Long = 0L,
  val isBusy: Boolean = false,
  val bannerError: String? = null,
  val bannerInfo: String? = null,
)

class ThsmsFinanceCoordinator(
  private val financeRepository: FinanceRepository,
  dispatchers: AppDispatchers,
  private val syncCoordinator: ThsmsSyncCoordinator? = null,
) {
  private val scope = CoroutineScope(SupervisorJob() + dispatchers.main)
  private val observerJobs = mutableListOf<Job>()

  private val _state = MutableStateFlow(ThsmsFinanceState())
  val state: StateFlow<ThsmsFinanceState> = _state.asStateFlow()

  fun bindStore(session: AuthSession, store: Store, defaultBranchId: String? = null) {
    if (_state.value.activeStoreId != store.id) {
      observeStoreFinance(store.id)
      _state.update {
        ThsmsFinanceState(
          activeStoreId = store.id,
          currencyCode = store.currencyCode,
          selectedBranchId = defaultBranchId,
        )
      }
    } else if (_state.value.selectedBranchId == null && defaultBranchId != null) {
      _state.update { recomputeSummary(it.copy(selectedBranchId = defaultBranchId)) }
    }
    syncFinance(session, store)
  }

  fun syncFinance(session: AuthSession, store: Store) {
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null) }
      when (val res = financeRepository.syncFinance(session, store)) {
        is AppResult.Success -> {
          val snap = res.value
          _state.update { current ->
            recomputeSummary(
              current.copy(
                isBusy = false,
                currencyCode = store.currencyCode,
                suppliers = snap.suppliers,
                purchaseOrders = snap.purchaseOrders,
                supplierInvoices = snap.supplierInvoices,
                supplierPayments = snap.supplierPayments,
                supplierLedger = snap.supplierLedger,
                salesReturns = snap.salesReturns,
                purchaseReturns = snap.purchaseReturns,
                expenses = snap.expenses,
                cashbookEntries = snap.cashbookEntries,
                dailyClosings = snap.dailyClosings,
              )
            )
          }
        }
        is AppResult.Failure -> _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
      }
    }
  }

  fun selectBranch(branch: Branch) {
    _state.update { recomputeSummary(it.copy(selectedBranchId = branch.id)) }
  }

  fun ensureBranchSelected(branches: List<Branch>) {
    val active = _state.value.selectedBranchId
    if (active != null && branches.any { it.id == active }) return
    val resolved = branches.firstOrNull { it.isDefault }?.id ?: branches.firstOrNull()?.id ?: return
    _state.update { recomputeSummary(it.copy(selectedBranchId = resolved)) }
  }

  fun saveSupplier(
    session: AuthSession,
    store: Store,
    supplierId: String?,
    name: String,
    contactName: String,
    phone: String,
    email: String,
    address: String,
    taxId: String,
    paymentTermsDays: Int,
    notes: String,
    isActive: Boolean = true,
  ) {
    if (name.trim().length < 2) {
      _state.update { it.copy(bannerError = "Supplier name must be at least 2 characters.") }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      when (
        val res = financeRepository.upsertSupplier(
          session = session,
          store = store,
          supplierId = supplierId,
          name = name.trim(),
          contactName = contactName.trim(),
          phone = phone.trim(),
          email = email.trim(),
          address = address.trim(),
          taxId = taxId.trim(),
          paymentTermsDays = paymentTermsDays,
          notes = notes.trim(),
          isActive = isActive,
        )
      ) {
        is AppResult.Success -> {
          val saved = res.value
          _state.update { current ->
            recomputeSummary(
              current.copy(
                isBusy = false,
                suppliers = (current.suppliers.filterNot { it.id == saved.id } + saved).sortedBy { it.name.lowercase() },
                bannerInfo = "Saved supplier '${saved.name}'.",
              )
            )
          }
        }
        is AppResult.Failure -> _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
      }
    }
  }

  fun createPurchaseOrder(
    session: AuthSession,
    store: Store,
    supplierId: String,
    lines: List<CreatePurchaseOrderLineInput>,
    taxCents: Long,
    note: String,
    branchIdOverride: String? = null,
  ) {
    val branchId = branchIdOverride ?: _state.value.selectedBranchId
    if (branchId.isNullOrBlank() || supplierId.isBlank() || lines.isEmpty()) {
      _state.update { it.copy(bannerError = "Branch, supplier, and at least one line item are required.") }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      val req = CreatePurchaseOrderRequest(
        branchId = branchId,
        supplierId = supplierId,
        lines = lines,
        taxCents = taxCents.coerceAtLeast(0L),
        note = note.trim(),
        idempotencyKey = generateUuid("po"),
      )
      val subtitle = "Supplier $supplierId • ${lines.size} item(s)"
      val sc = syncCoordinator
      if (sc != null && !sc.isNetworkOnline()) {
        sc.enqueueCreatePurchaseOrder(session, store, req, subtitle)
        _state.update { it.copy(isBusy = false, bannerInfo = "Offline: purchase order queued (${req.idempotencyKey.takeLast(6)}).") }
        return@launch
      }
      when (val res = financeRepository.createPurchaseOrder(session, store, req)) {
        is AppResult.Success -> {
          val po = res.value
          _state.update { current ->
            recomputeSummary(
              current.copy(
                isBusy = false,
                purchaseOrders = listOf(po) + current.purchaseOrders.filterNot { it.id == po.id },
                bannerInfo = "Created purchase order ${po.poNumber}.",
              )
            )
          }
        }
        is AppResult.Failure -> {
          if (sc != null && shouldQueueOffline(res.error)) {
            sc.enqueueCreatePurchaseOrder(session, store, req, subtitle)
            _state.update { it.copy(isBusy = false, bannerInfo = "Connection interrupted: purchase order queued (${req.idempotencyKey.takeLast(6)}).") }
          } else {
            _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
          }
        }
      }
    }
  }

  fun receivePurchaseOrder(
    session: AuthSession,
    store: Store,
    purchaseOrderId: String,
    lines: List<ReceivePurchaseOrderLineInput>,
    autoCreateInvoice: Boolean,
    vendorInvoiceNumber: String,
    invoiceTaxCents: Long,
    note: String,
    onInventoryMutated: () -> Unit = {},
  ) {
    if (lines.isEmpty()) {
      _state.update { it.copy(bannerError = "Enter at least one quantity to receive.") }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      val req = ReceivePurchaseOrderRequest(
        purchaseOrderId = purchaseOrderId,
        lines = lines,
        autoCreateInvoice = autoCreateInvoice,
        vendorInvoiceNumber = vendorInvoiceNumber.trim(),
        invoiceTaxCents = invoiceTaxCents.coerceAtLeast(0L),
        note = note.trim(),
        idempotencyKey = generateUuid("porcv"),
      )
      val branchId = _state.value.purchaseOrders.firstOrNull { it.id == purchaseOrderId }?.branchId
        ?: _state.value.selectedBranchId.orEmpty()
      val subtitle = "PO $purchaseOrderId • ${lines.size} line(s)"
      val sc = syncCoordinator
      if (sc != null && !sc.isNetworkOnline()) {
        sc.enqueueReceivePurchaseOrder(session, store, branchId, req, subtitle)
        _state.update { it.copy(isBusy = false, bannerInfo = "Offline: PO receipt queued (${req.idempotencyKey.takeLast(6)}).") }
        return@launch
      }
      when (val res = financeRepository.receivePurchaseOrder(session, store, req)) {
        is AppResult.Success -> {
          val (po, inv) = res.value
          _state.update { current ->
            recomputeSummary(
              current.copy(
                isBusy = false,
                purchaseOrders = current.purchaseOrders.map { if (it.id == po.id) po else it },
                supplierInvoices = if (inv != null) {
                  listOf(inv) + current.supplierInvoices.filterNot { it.id == inv.id }
                } else {
                  current.supplierInvoices
                },
                bannerInfo = if (inv != null) {
                  "Received ${po.poNumber} and created bill ${inv.invoiceNumber}."
                } else {
                  "Received ${po.poNumber} (${po.status.label})."
                },
              )
            )
          }
          syncFinance(session, store)
          onInventoryMutated()
        }
        is AppResult.Failure -> {
          if (sc != null && shouldQueueOffline(res.error)) {
            sc.enqueueReceivePurchaseOrder(session, store, branchId, req, subtitle)
            _state.update { it.copy(isBusy = false, bannerInfo = "Connection interrupted: PO receipt queued (${req.idempotencyKey.takeLast(6)}).") }
          } else {
            _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
          }
        }
      }
    }
  }

  fun cancelPurchaseOrder(
    session: AuthSession,
    store: Store,
    purchaseOrderId: String,
    reason: String,
  ) {
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      when (val res = financeRepository.cancelPurchaseOrder(session, store, purchaseOrderId, reason.trim())) {
        is AppResult.Success -> {
          val po = res.value
          _state.update { current ->
            current.copy(
              isBusy = false,
              purchaseOrders = current.purchaseOrders.map { if (it.id == po.id) po else it },
              bannerInfo = "Cancelled ${po.poNumber}.",
            )
          }
        }
        is AppResult.Failure -> _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
      }
    }
  }

  fun createSupplierInvoice(
    session: AuthSession,
    store: Store,
    supplierId: String,
    purchaseOrderId: String?,
    vendorInvoiceNumber: String,
    subtotalCents: Long,
    taxCents: Long,
    note: String,
    branchIdOverride: String? = null,
  ) {
    val branchId = branchIdOverride ?: _state.value.selectedBranchId
    if (branchId.isNullOrBlank() || subtotalCents <= 0L) {
      _state.update { it.copy(bannerError = "Branch and positive invoice subtotal are required.") }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      val req = CreateSupplierInvoiceRequest(
        branchId = branchId,
        supplierId = supplierId,
        purchaseOrderId = purchaseOrderId,
        vendorInvoiceNumber = vendorInvoiceNumber.trim(),
        subtotalCents = subtotalCents,
        taxCents = taxCents.coerceAtLeast(0L),
        note = note.trim(),
        idempotencyKey = generateUuid("sinv"),
      )
      val billSubtitle = "Supplier $supplierId • ${PriceFormatter.formatMinorUnits(subtotalCents + req.taxCents, store.currencyCode)}"
      val scBill = syncCoordinator
      if (scBill != null && !scBill.isNetworkOnline()) {
        scBill.enqueueSupplierInvoice(session, store, req, billSubtitle)
        _state.update { it.copy(isBusy = false, bannerInfo = "Offline: supplier bill queued (${req.idempotencyKey.takeLast(6)}).") }
        return@launch
      }
      when (val res = financeRepository.createSupplierInvoice(session, store, req)) {
        is AppResult.Success -> {
          val (inv, sup, led) = res.value
          _state.update { current ->
            recomputeSummary(
              current.copy(
                isBusy = false,
                supplierInvoices = listOf(inv) + current.supplierInvoices.filterNot { it.id == inv.id },
                suppliers = current.suppliers.map { if (it.id == sup.id) sup else it },
                supplierLedger = listOf(led) + current.supplierLedger,
                bannerInfo = "Recorded supplier invoice ${inv.invoiceNumber}.",
              )
            )
          }
        }
        is AppResult.Failure -> {
          if (scBill != null && shouldQueueOffline(res.error)) {
            scBill.enqueueSupplierInvoice(session, store, req, billSubtitle)
            _state.update { it.copy(isBusy = false, bannerInfo = "Connection interrupted: supplier bill queued (${req.idempotencyKey.takeLast(6)}).") }
          } else {
            _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
          }
        }
      }
    }
  }

  fun recordSupplierPayment(
    session: AuthSession,
    store: Store,
    supplierId: String,
    amountCents: Long,
    method: PaymentMethod,
    reference: String,
    allocations: List<PaymentAllocationInput>,
    autoAllocateFifo: Boolean,
    note: String,
    branchIdOverride: String? = null,
  ) {
    val branchId = branchIdOverride ?: _state.value.selectedBranchId
    if (branchId.isNullOrBlank() || amountCents <= 0L || reference.isBlank()) {
      _state.update { it.copy(bannerError = "Branch, positive payment amount, and transaction reference are required.") }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      val req = RecordSupplierPaymentRequest(
        branchId = branchId,
        supplierId = supplierId,
        amountCents = amountCents,
        method = method,
        reference = reference.trim(),
        allocations = allocations.filter { it.amountCents > 0L },
        autoAllocateFifo = autoAllocateFifo,
        note = note.trim(),
        idempotencyKey = generateUuid("spay"),
      )
      val paySubtitle = "${PriceFormatter.formatMinorUnits(amountCents, store.currencyCode)} • ${req.reference}"
      val scPay = syncCoordinator
      if (scPay != null && !scPay.isNetworkOnline()) {
        scPay.enqueueSupplierPayment(session, store, req, paySubtitle)
        _state.update { it.copy(isBusy = false, bannerInfo = "Offline: supplier payment queued (${req.idempotencyKey.takeLast(6)}).") }
        return@launch
      }
      when (val res = financeRepository.recordSupplierPayment(session, store, req)) {
        is AppResult.Success -> {
          val (pay, sup, led) = res.value
          _state.update { current ->
            recomputeSummary(
              current.copy(
                isBusy = false,
                supplierPayments = listOf(pay) + current.supplierPayments,
                suppliers = current.suppliers.map { if (it.id == sup.id) sup else it },
                supplierLedger = listOf(led) + current.supplierLedger,
                bannerInfo = "Recorded supplier payment ${PriceFormatter.formatMinorUnits(pay.amountCents, store.currencyCode)} (${pay.reference}).",
              )
            )
          }
          syncFinance(session, store)
        }
        is AppResult.Failure -> {
          if (scPay != null && shouldQueueOffline(res.error)) {
            scPay.enqueueSupplierPayment(session, store, req, paySubtitle)
            _state.update { it.copy(isBusy = false, bannerInfo = "Connection interrupted: supplier payment queued (${req.idempotencyKey.takeLast(6)}).") }
          } else {
            _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
          }
        }
      }
    }
  }

  fun createSalesReturn(
    session: AuthSession,
    store: Store,
    invoiceId: String,
    lines: List<SalesReturnLineInput>,
    refundMethod: ReturnRefundMethod,
    reference: String,
    reason: String,
    note: String,
    onCompleted: () -> Unit = {},
  ) {
    if (lines.isEmpty() || reason.isBlank()) {
      _state.update { it.copy(bannerError = "Select at least one return line and enter a return reason.") }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      val req = CreateSalesReturnRequest(
        invoiceId = invoiceId,
        lines = lines,
        refundMethod = refundMethod,
        reference = reference.trim(),
        reason = reason.trim(),
        note = note.trim(),
        idempotencyKey = generateUuid("sret"),
      )
      val branchId = _state.value.selectedBranchId.orEmpty()
      val srSubtitle = "Invoice $invoiceId • ${lines.size} line(s)"
      val scSr = syncCoordinator
      if (scSr != null && !scSr.isNetworkOnline()) {
        scSr.enqueueSalesReturn(session, store, branchId, req, srSubtitle)
        _state.update { it.copy(isBusy = false, bannerInfo = "Offline: sales return queued (${req.idempotencyKey.takeLast(6)}).") }
        return@launch
      }
      when (val res = financeRepository.createSalesReturn(session, store, req)) {
        is AppResult.Success -> {
          val sr = res.value
          _state.update { current ->
            recomputeSummary(
              current.copy(
                isBusy = false,
                salesReturns = listOf(sr) + current.salesReturns.filterNot { it.id == sr.id },
                bannerInfo = "Processed return ${sr.returnNumber} (${PriceFormatter.formatMinorUnits(sr.totalRefundCents, sr.currencyCode)}).",
              )
            )
          }
          syncFinance(session, store)
          onCompleted()
        }
        is AppResult.Failure -> {
          if (scSr != null && shouldQueueOffline(res.error)) {
            scSr.enqueueSalesReturn(session, store, branchId, req, srSubtitle)
            _state.update { it.copy(isBusy = false, bannerInfo = "Connection interrupted: sales return queued (${req.idempotencyKey.takeLast(6)}).") }
          } else {
            _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
          }
        }
      }
    }
  }

  fun createPurchaseReturn(
    session: AuthSession,
    store: Store,
    purchaseOrderId: String,
    supplierInvoiceId: String?,
    lines: List<PurchaseReturnLineInput>,
    refundMethod: ReturnRefundMethod,
    reference: String,
    reason: String,
    note: String,
    onInventoryMutated: () -> Unit = {},
  ) {
    if (lines.isEmpty() || reason.isBlank()) {
      _state.update { it.copy(bannerError = "Select at least one item and enter a purchase return reason.") }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      val req = CreatePurchaseReturnRequest(
        purchaseOrderId = purchaseOrderId,
        supplierInvoiceId = supplierInvoiceId,
        lines = lines,
        refundMethod = refundMethod,
        reference = reference.trim(),
        reason = reason.trim(),
        note = note.trim(),
        idempotencyKey = generateUuid("pret"),
      )
      val branchId = _state.value.purchaseOrders.firstOrNull { it.id == purchaseOrderId }?.branchId
        ?: _state.value.selectedBranchId.orEmpty()
      val prSubtitle = "PO $purchaseOrderId • ${lines.size} line(s)"
      val scPr = syncCoordinator
      if (scPr != null && !scPr.isNetworkOnline()) {
        scPr.enqueuePurchaseReturn(session, store, branchId, req, prSubtitle)
        _state.update { it.copy(isBusy = false, bannerInfo = "Offline: purchase return queued (${req.idempotencyKey.takeLast(6)}).") }
        return@launch
      }
      when (val res = financeRepository.createPurchaseReturn(session, store, req)) {
        is AppResult.Success -> {
          val pr = res.value
          _state.update { current ->
            recomputeSummary(
              current.copy(
                isBusy = false,
                purchaseReturns = listOf(pr) + current.purchaseReturns.filterNot { it.id == pr.id },
                bannerInfo = "Recorded purchase return ${pr.returnNumber}.",
              )
            )
          }
          syncFinance(session, store)
          onInventoryMutated()
        }
        is AppResult.Failure -> {
          if (scPr != null && shouldQueueOffline(res.error)) {
            scPr.enqueuePurchaseReturn(session, store, branchId, req, prSubtitle)
            _state.update { it.copy(isBusy = false, bannerInfo = "Connection interrupted: purchase return queued (${req.idempotencyKey.takeLast(6)}).") }
          } else {
            _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
          }
        }
      }
    }
  }

  fun recordExpense(
    session: AuthSession,
    store: Store,
    category: ExpenseCategory,
    vendorName: String,
    description: String,
    amountCents: Long,
    paymentMethod: PaymentMethod,
    reference: String,
    branchIdOverride: String? = null,
  ) {
    val branchId = branchIdOverride ?: _state.value.selectedBranchId
    if (branchId.isNullOrBlank() || amountCents <= 0L || description.isBlank()) {
      _state.update { it.copy(bannerError = "Branch, description, and positive expense amount are required.") }
      return
    }
    if (paymentMethod == PaymentMethod.DIGITAL && reference.isBlank()) {
      _state.update { it.copy(bannerError = "Transaction reference is required for digital expenses.") }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      val req = RecordExpenseRequest(
        branchId = branchId,
        category = category,
        vendorName = vendorName.trim(),
        description = description.trim(),
        amountCents = amountCents,
        paymentMethod = paymentMethod,
        reference = reference.trim(),
        idempotencyKey = generateUuid("exp"),
      )
      val expSubtitle = "${category.label} • ${PriceFormatter.formatMinorUnits(amountCents, store.currencyCode)}"
      val scExp = syncCoordinator
      if (scExp != null && !scExp.isNetworkOnline()) {
        scExp.enqueueRecordExpense(session, store, req, expSubtitle)
        _state.update { it.copy(isBusy = false, bannerInfo = "Offline: expense queued (${req.idempotencyKey.takeLast(6)}).") }
        return@launch
      }
      when (val res = financeRepository.recordExpense(session, store, req)) {
        is AppResult.Success -> {
          val (exp, cb) = res.value
          _state.update { current ->
            recomputeSummary(
              current.copy(
                isBusy = false,
                expenses = listOf(exp) + current.expenses.filterNot { it.id == exp.id },
                cashbookEntries = listOf(cb) + current.cashbookEntries.filterNot { it.id == cb.id },
                bannerInfo = "Recorded expense ${exp.expenseNumber} (${PriceFormatter.formatMinorUnits(exp.amountCents, exp.currencyCode)}).",
              )
            )
          }
        }
        is AppResult.Failure -> {
          if (scExp != null && shouldQueueOffline(res.error)) {
            scExp.enqueueRecordExpense(session, store, req, expSubtitle)
            _state.update { it.copy(isBusy = false, bannerInfo = "Connection interrupted: expense queued (${req.idempotencyKey.takeLast(6)}).") }
          } else {
            _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
          }
        }
      }
    }
  }

  fun recordCashbookAdjustment(
    session: AuthSession,
    store: Store,
    entryType: CashbookEntryType,
    method: PaymentMethod,
    amountCents: Long,
    transactionReference: String,
    counterpartyName: String,
    note: String,
    branchIdOverride: String? = null,
  ) {
    val branchId = branchIdOverride ?: _state.value.selectedBranchId
    if (branchId.isNullOrBlank() || amountCents <= 0L) {
      _state.update { it.copy(bannerError = "Branch and positive adjustment amount are required.") }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      val req = RecordCashbookAdjustmentRequest(
        branchId = branchId,
        entryType = entryType,
        method = method,
        amountCents = amountCents,
        transactionReference = transactionReference.trim(),
        counterpartyName = counterpartyName.trim(),
        note = note.trim(),
        businessDate = _state.value.activeBusinessDate,
        idempotencyKey = generateUuid("cb"),
      )
      val cbSubtitle = "${entryType.label} • ${PriceFormatter.formatMinorUnits(amountCents, store.currencyCode)}"
      val scCb = syncCoordinator
      if (scCb != null && !scCb.isNetworkOnline()) {
        scCb.enqueueCashbookAdjustment(session, store, req, cbSubtitle)
        _state.update { it.copy(isBusy = false, bannerInfo = "Offline: cashbook entry queued (${req.idempotencyKey.takeLast(6)}).") }
        return@launch
      }
      when (val res = financeRepository.recordCashbookAdjustment(session, store, req)) {
        is AppResult.Success -> {
          val cb = res.value
          _state.update { current ->
            recomputeSummary(
              current.copy(
                isBusy = false,
                cashbookEntries = listOf(cb) + current.cashbookEntries.filterNot { it.id == cb.id },
                bannerInfo = "Recorded ${cb.entryType.label} (${PriceFormatter.formatMinorUnits(cb.amountCents, store.currencyCode)}).",
              )
            )
          }
        }
        is AppResult.Failure -> {
          if (scCb != null && shouldQueueOffline(res.error)) {
            scCb.enqueueCashbookAdjustment(session, store, req, cbSubtitle)
            _state.update { it.copy(isBusy = false, bannerInfo = "Connection interrupted: cashbook entry queued (${req.idempotencyKey.takeLast(6)}).") }
          } else {
            _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
          }
        }
      }
    }
  }

  fun closeDailyRegister(
    session: AuthSession,
    store: Store,
    businessDate: String,
    openingCashCents: Long,
    countedCashCents: Long,
    note: String,
    branchIdOverride: String? = null,
  ) {
    val branchId = branchIdOverride ?: _state.value.selectedBranchId
    if (branchId.isNullOrBlank() || businessDate.isBlank()) {
      _state.update { it.copy(bannerError = "Select an active branch and valid business date.") }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      val req = CloseDailyRegisterRequest(
        branchId = branchId,
        businessDate = businessDate.trim(),
        openingCashCents = openingCashCents.coerceAtLeast(0L),
        countedCashCents = countedCashCents.coerceAtLeast(0L),
        note = note.trim(),
        idempotencyKey = generateUuid("close"),
      )
      val closeSubtitle = "${req.businessDate} • Counted ${PriceFormatter.formatMinorUnits(countedCashCents, store.currencyCode)}"
      val scClose = syncCoordinator
      if (scClose != null && !scClose.isNetworkOnline()) {
        scClose.enqueueCloseDailyRegister(session, store, req, closeSubtitle)
        _state.update { it.copy(isBusy = false, bannerInfo = "Offline: daily closing queued (${req.idempotencyKey.takeLast(6)}).") }
        return@launch
      }
      when (val res = financeRepository.closeDailyRegister(session, store, req)) {
        is AppResult.Success -> {
          val closing = res.value
          _state.update { current ->
            recomputeSummary(
              current.copy(
                isBusy = false,
                dailyClosings = listOf(closing) + current.dailyClosings.filterNot { it.id == closing.id },
                bannerInfo = "Finalized ${closing.closingNumber} (variance ${PriceFormatter.formatMinorUnits(closing.varianceCents, closing.currencyCode)}).",
              )
            )
          }
        }
        is AppResult.Failure -> {
          if (scClose != null && shouldQueueOffline(res.error)) {
            scClose.enqueueCloseDailyRegister(session, store, req, closeSubtitle)
            _state.update { it.copy(isBusy = false, bannerInfo = "Connection interrupted: daily closing queued (${req.idempotencyKey.takeLast(6)}).") }
          } else {
            _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
          }
        }
      }
    }
  }

  private fun shouldQueueOffline(error: AppError): Boolean =
    syncCoordinator != null && (!syncCoordinator.isNetworkOnline() || ThsmsSyncCoordinator.isTransientNetworkError(error))

  fun clearBanners() {
    _state.update { it.copy(bannerError = null, bannerInfo = null) }
  }

  fun clearSessionData() {
    observerJobs.forEach { it.cancel() }
    observerJobs.clear()
    scope.launch { financeRepository.clearCache() }
    _state.value = ThsmsFinanceState()
  }

  private fun observeStoreFinance(storeId: String) {
    observerJobs.forEach { it.cancel() }
    observerJobs.clear()
    observerJobs += scope.launch {
      financeRepository.observeSuppliers(storeId).collect { list ->
        _state.update { recomputeSummary(it.copy(suppliers = list)) }
      }
    }
    observerJobs += scope.launch {
      financeRepository.observePurchaseOrders(storeId).collect { list ->
        _state.update { recomputeSummary(it.copy(purchaseOrders = list)) }
      }
    }
    observerJobs += scope.launch {
      financeRepository.observeSupplierInvoices(storeId).collect { list ->
        _state.update { recomputeSummary(it.copy(supplierInvoices = list)) }
      }
    }
    observerJobs += scope.launch {
      financeRepository.observeSupplierPayments(storeId).collect { list ->
        _state.update { recomputeSummary(it.copy(supplierPayments = list)) }
      }
    }
    observerJobs += scope.launch {
      financeRepository.observeSupplierLedger(storeId, null).collect { list ->
        _state.update { recomputeSummary(it.copy(supplierLedger = list)) }
      }
    }
    observerJobs += scope.launch {
      financeRepository.observeSalesReturns(storeId).collect { list ->
        _state.update { recomputeSummary(it.copy(salesReturns = list)) }
      }
    }
    observerJobs += scope.launch {
      financeRepository.observePurchaseReturns(storeId).collect { list ->
        _state.update { recomputeSummary(it.copy(purchaseReturns = list)) }
      }
    }
    observerJobs += scope.launch {
      financeRepository.observeExpenses(storeId).collect { list ->
        _state.update { recomputeSummary(it.copy(expenses = list)) }
      }
    }
    observerJobs += scope.launch {
      financeRepository.observeCashbookEntries(storeId, null).collect { list ->
        _state.update { recomputeSummary(it.copy(cashbookEntries = list)) }
      }
    }
    observerJobs += scope.launch {
      financeRepository.observeDailyClosings(storeId, null).collect { list ->
        _state.update { recomputeSummary(it.copy(dailyClosings = list)) }
      }
    }
  }

  private fun recomputeSummary(state: ThsmsFinanceState): ThsmsFinanceState {
    val branchId = state.selectedBranchId
    val today = state.activeBusinessDate
    val totalPayable = state.suppliers.sumOf { it.payableBalanceCents }
    val todayEntries = state.cashbookEntries.filter {
      (branchId == null || it.branchId == branchId) &&
        (it.businessDate.isBlank() || it.businessDate == today)
    }
    val opening = todayEntries
      .filter { it.entryType == CashbookEntryType.OPENING_FLOAT && it.method == PaymentMethod.CASH }
      .sumOf { it.amountCents }
    val cashIn = todayEntries
      .filter { it.entryType != CashbookEntryType.OPENING_FLOAT && it.method == PaymentMethod.CASH && it.direction == CashbookDirection.IN }
      .sumOf { it.amountCents }
    val cashOut = todayEntries
      .filter { it.method == PaymentMethod.CASH && it.direction == CashbookDirection.OUT }
      .sumOf { it.amountCents }
    val digitalIn = todayEntries
      .filter { it.method == PaymentMethod.DIGITAL && it.direction == CashbookDirection.IN }
      .sumOf { it.amountCents }
    val digitalOut = todayEntries
      .filter { it.method == PaymentMethod.DIGITAL && it.direction == CashbookDirection.OUT }
      .sumOf { it.amountCents }
    val expensesTotal = state.expenses
      .filter { branchId == null || it.branchId == branchId }
      .sumOf { it.amountCents }

    return state.copy(
      totalPayableCents = totalPayable,
      todayOpeningFloatCents = opening,
      todayCashInCents = cashIn,
      todayCashOutCents = cashOut,
      todayExpectedCashCents = opening + cashIn - cashOut,
      todayDigitalNetCents = digitalIn - digitalOut,
      todayExpensesCents = expensesTotal,
    )
  }
}
