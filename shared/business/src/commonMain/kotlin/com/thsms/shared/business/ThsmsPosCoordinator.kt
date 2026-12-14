package com.thsms.shared.business

import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.generateUuid
import com.thsms.shared.domain.gateway.PosRepository
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.Branch
import com.thsms.shared.domain.model.CartLineItem
import com.thsms.shared.domain.model.CreateSaleRequest
import com.thsms.shared.domain.model.Customer
import com.thsms.shared.domain.model.CustomerLedgerEntry
import com.thsms.shared.domain.model.CustomerPaymentQueuePayload
import com.thsms.shared.domain.model.InventoryBalance
import com.thsms.shared.domain.model.PaymentAllocationInput
import com.thsms.shared.domain.model.PaymentMethod
import com.thsms.shared.domain.model.PaymentStatus
import com.thsms.shared.domain.model.PricingTier
import com.thsms.shared.domain.model.Product
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.SaleLineInput
import com.thsms.shared.domain.model.SalePaymentInput
import com.thsms.shared.domain.model.SalePaymentRecord
import com.thsms.shared.domain.model.Store
import com.thsms.shared.domain.model.UnitOfMeasure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ThsmsPosState(
  val activeStoreId: String? = null,
  val currencyCode: String = "USD",
  val selectedBranchId: String? = null,
  val pricingTier: PricingTier = PricingTier.RETAIL,
  val selectedCustomerId: String? = null,
  val cartLines: List<CartLineItem> = emptyList(),
  val orderDiscountCents: Long = 0L,
  val taxCents: Long = 0L,
  val cartTotals: CartTotals = CartTotals(),
  val searchQuery: String = "",
  val invoiceSearchQuery: String = "",
  val invoiceStatusFilter: PaymentStatus? = null,
  val customers: List<Customer> = emptyList(),
  val invoices: List<SaleInvoice> = emptyList(),
  val filteredInvoices: List<SaleInvoice> = emptyList(),
  val paymentsHistory: List<SalePaymentRecord> = emptyList(),
  val ledgerEntries: List<CustomerLedgerEntry> = emptyList(),
  val lastCompletedInvoice: SaleInvoice? = null,
  val activeCheckoutIdempotencyKey: String = "",
  val isBusy: Boolean = false,
  val bannerError: String? = null,
  val bannerInfo: String? = null,
) {
  val selectedCustomer: Customer?
    get() = selectedCustomerId?.let { id -> customers.firstOrNull { it.id == id } }
}

class ThsmsPosCoordinator(
  private val posRepository: PosRepository,
  dispatchers: AppDispatchers,
  private val syncCoordinator: ThsmsSyncCoordinator? = null,
) {
  private val scope = CoroutineScope(SupervisorJob() + dispatchers.main)
  private var customersJob: Job? = null
  private var invoicesJob: Job? = null
  private var paymentsJob: Job? = null
  private var ledgerJob: Job? = null

  private val _state = MutableStateFlow(ThsmsPosState())
  val state: StateFlow<ThsmsPosState> = _state.asStateFlow()

  fun bindStore(session: AuthSession, store: Store, defaultBranchId: String? = null) {
    if (_state.value.activeStoreId != store.id) {
      observeStorePos(store.id)
      _state.update {
        ThsmsPosState(
          activeStoreId = store.id,
          currencyCode = store.currencyCode,
          selectedBranchId = defaultBranchId,
        )
      }
    } else if (_state.value.selectedBranchId == null && defaultBranchId != null) {
      _state.update { it.copy(selectedBranchId = defaultBranchId) }
    }
    syncPos(session, store)
  }

  fun syncPos(session: AuthSession, store: Store) {
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null) }
      when (val res = posRepository.syncPos(session, store)) {
        is AppResult.Success -> {
          val snap = res.value
          _state.update { current ->
            recomputeDerived(
              current.copy(
                isBusy = false,
                currencyCode = store.currencyCode,
                customers = snap.customers,
                invoices = snap.invoices,
                paymentsHistory = snap.payments,
                ledgerEntries = snap.ledgerEntries,
              )
            )
          }
        }
        is AppResult.Failure -> {
          _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
        }
      }
    }
  }

  fun selectBranch(branch: Branch) {
    if (branch.id == _state.value.selectedBranchId) return
    _state.update { current ->
      recomputeDerived(
        current.copy(
          selectedBranchId = branch.id,
          cartLines = emptyList(),
          orderDiscountCents = 0L,
          taxCents = 0L,
          activeCheckoutIdempotencyKey = "",
          bannerInfo = "Switched register branch to ${branch.name} (${branch.code}).",
        )
      )
    }
  }

  fun ensureBranchSelected(branches: List<Branch>) {
    val activeId = _state.value.selectedBranchId
    if (activeId != null && branches.any { it.id == activeId }) return
    val resolved = branches.firstOrNull { it.isDefault }?.id ?: branches.firstOrNull()?.id ?: return
    _state.update { it.copy(selectedBranchId = resolved) }
  }

  fun updateSearchQuery(query: String) {
    _state.update { it.copy(searchQuery = query) }
  }

  fun updateInvoiceFilter(query: String, status: PaymentStatus?) {
    _state.update { current ->
      recomputeDerived(
        current.copy(
          invoiceSearchQuery = query,
          invoiceStatusFilter = status,
        )
      )
    }
  }

  fun setPricingTier(tier: PricingTier) {
    _state.update { current ->
      val updatedLines = current.cartLines.map { line ->
        val unitPrice = PosPricingCalculator.resolveTierUnitPriceCents(line.product, tier)
        val sub = PosPricingCalculator.computeLineSubtotalCents(line.qtyScaled, unitPrice)
        line.copy(
          pricingTier = tier,
          unitPriceCents = unitPrice,
          lineDiscountCents = line.lineDiscountCents.coerceIn(0L, sub),
        )
      }
      recomputeDerived(
        current.copy(
          pricingTier = tier,
          cartLines = updatedLines,
          activeCheckoutIdempotencyKey = "",
        )
      )
    }
  }

  fun selectCustomer(customer: Customer?) {
    _state.update { current ->
      val targetTier = customer?.defaultPricingTier ?: PricingTier.RETAIL
      val updatedLines = current.cartLines.map { line ->
        val unitPrice = PosPricingCalculator.resolveTierUnitPriceCents(line.product, targetTier)
        val sub = PosPricingCalculator.computeLineSubtotalCents(line.qtyScaled, unitPrice)
        line.copy(
          pricingTier = targetTier,
          unitPriceCents = unitPrice,
          lineDiscountCents = line.lineDiscountCents.coerceIn(0L, sub),
        )
      }
      recomputeDerived(
        current.copy(
          selectedCustomerId = customer?.id,
          pricingTier = targetTier,
          cartLines = updatedLines,
          activeCheckoutIdempotencyKey = "",
          bannerInfo = if (customer != null) {
            "Customer selected: ${customer.name} (${targetTier.label} pricing)."
          } else {
            "Switched to Walk-in Customer (Retail pricing)."
          },
        )
      )
    }
  }

  fun addProductToCart(
    product: Product,
    branchBalance: InventoryBalance?,
    qtyIncrementScaled: Long = QuantityFixedPoint.SCALE,
  ) {
    if (!product.isActive) {
      _state.update { it.copy(bannerError = "${product.name} is inactive and cannot be sold.") }
      return
    }
    if (qtyIncrementScaled <= 0L) return
    val uom = branchBalance?.unitOfMeasure ?: UnitOfMeasure.UNIT
    val available = branchBalance?.onHandScaled ?: (product.currentStockQty.toLong() * QuantityFixedPoint.SCALE)
    if (available <= 0L) {
      _state.update { it.copy(bannerError = "${product.name} is out of stock in the selected branch.") }
      return
    }

    _state.update { current ->
      val existingIdx = current.cartLines.indexOfFirst { it.product.id == product.id }
      val tier = current.pricingTier
      val unitPrice = PosPricingCalculator.resolveTierUnitPriceCents(product, tier)
      if (existingIdx >= 0) {
        val existing = current.cartLines[existingIdx]
        val nextQty = existing.qtyScaled + qtyIncrementScaled
        if (nextQty > available) {
          return@update current.copy(
            bannerError = "Insufficient stock for ${product.name}. Available: ${QuantityFixedPoint.formatScaled(available, uom, true)}.",
          )
        }
        val mutable = current.cartLines.toMutableList()
        mutable[existingIdx] = existing.copy(
          availableOnHandScaled = available,
          qtyScaled = nextQty,
          unitPriceCents = unitPrice,
          pricingTier = tier,
        )
        recomputeDerived(
          current.copy(
            cartLines = mutable,
            activeCheckoutIdempotencyKey = "",
            bannerError = null,
          )
        )
      } else {
        if (qtyIncrementScaled > available) {
          return@update current.copy(
            bannerError = "Insufficient stock for ${product.name}. Available: ${QuantityFixedPoint.formatScaled(available, uom, true)}.",
          )
        }
        val newLine = CartLineItem(
          product = product,
          unitOfMeasure = uom,
          availableOnHandScaled = available,
          qtyScaled = qtyIncrementScaled,
          pricingTier = tier,
          unitPriceCents = unitPrice,
          lineDiscountCents = 0L,
        )
        recomputeDerived(
          current.copy(
            cartLines = current.cartLines + newLine,
            activeCheckoutIdempotencyKey = "",
            bannerError = null,
          )
        )
      }
    }
  }

  fun addProductByBarcode(
    barcode: String,
    products: List<Product>,
    balances: List<InventoryBalance>,
  ): Boolean {
    val normalized = barcode.trim()
    if (normalized.isBlank()) return false
    val match = products.firstOrNull {
      it.barcode.equals(normalized, ignoreCase = true) || it.sku.equals(normalized, ignoreCase = true)
    }
    if (match == null) {
      _state.update { it.copy(bannerError = "No product found matching barcode or SKU '$normalized'.") }
      return false
    }
    val branchId = _state.value.selectedBranchId
    val bal = balances.firstOrNull { it.productId == match.id && (branchId == null || it.branchId == branchId) }
    addProductToCart(match, bal)
    return true
  }

  fun updateCartLine(
    productId: String,
    qtyInput: String,
    lineDiscountCents: Long,
  ) {
    val line = _state.value.cartLines.firstOrNull { it.product.id == productId } ?: return
    val parsedQty = QuantityFixedPoint.parsePositiveToScaled(qtyInput, line.unitOfMeasure.allowDecimal)
    if (parsedQty == null || parsedQty <= 0L) {
      _state.update { it.copy(bannerError = "Quantity must be greater than zero.") }
      return
    }
    if (parsedQty > line.availableOnHandScaled) {
      _state.update {
        it.copy(
          bannerError = "Requested quantity exceeds available branch stock (${QuantityFixedPoint.formatScaled(line.availableOnHandScaled, line.unitOfMeasure, true)})."
        )
      }
      return
    }
    val lineSubtotal = PosPricingCalculator.computeLineSubtotalCents(parsedQty, line.unitPriceCents)
    if (lineDiscountCents < 0L || lineDiscountCents > lineSubtotal) {
      _state.update { it.copy(bannerError = "Line discount must be between 0 and line subtotal.") }
      return
    }
    _state.update { current ->
      val updated = current.cartLines.map { item ->
        if (item.product.id == productId) {
          item.copy(qtyScaled = parsedQty, lineDiscountCents = lineDiscountCents)
        } else {
          item
        }
      }
      recomputeDerived(
        current.copy(
          cartLines = updated,
          activeCheckoutIdempotencyKey = "",
          bannerError = null,
        )
      )
    }
  }

  fun removeCartLine(productId: String) {
    _state.update { current ->
      recomputeDerived(
        current.copy(
          cartLines = current.cartLines.filterNot { it.product.id == productId },
          activeCheckoutIdempotencyKey = "",
        )
      )
    }
  }

  fun setOrderDiscountAndTax(orderDiscountCents: Long, taxCents: Long) {
    if (orderDiscountCents < 0L || taxCents < 0L) {
      _state.update { it.copy(bannerError = "Discount and tax cannot be negative.") }
      return
    }
    _state.update { current ->
      recomputeDerived(
        current.copy(
          orderDiscountCents = orderDiscountCents,
          taxCents = taxCents,
          activeCheckoutIdempotencyKey = "",
          bannerError = null,
        )
      )
    }
  }

  fun clearCart() {
    _state.update { current ->
      recomputeDerived(
        current.copy(
          cartLines = emptyList(),
          orderDiscountCents = 0L,
          taxCents = 0L,
          activeCheckoutIdempotencyKey = "",
          bannerError = null,
        )
      )
    }
  }

  fun saveCustomer(
    session: AuthSession,
    store: Store,
    customerId: String?,
    name: String,
    phone: String,
    email: String,
    address: String,
    defaultPricingTier: PricingTier,
    creditLimitCents: Long,
    notes: String,
    isActive: Boolean = true,
  ) {
    val validation = ThsmsValidators.validateCustomerInput(name, phone, email, creditLimitCents)
    if (validation != null) {
      _state.update { it.copy(bannerError = validation.message) }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      when (
        val res = posRepository.upsertCustomer(
          session = session,
          store = store,
          customerId = customerId,
          name = name.trim(),
          phone = phone.trim(),
          email = email.trim(),
          address = address.trim(),
          defaultPricingTier = defaultPricingTier,
          creditLimitCents = creditLimitCents,
          notes = notes.trim(),
          isActive = isActive,
        )
      ) {
        is AppResult.Success -> {
          val saved = res.value
          _state.update { current ->
            val updated = (current.customers.filterNot { it.id == saved.id } + saved)
              .sortedBy { it.name.lowercase() }
            current.copy(
              isBusy = false,
              customers = updated,
              selectedCustomerId = current.selectedCustomerId ?: saved.id,
              bannerInfo = "Saved customer '${saved.name}'.",
            )
          }
        }
        is AppResult.Failure -> _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
      }
    }
  }

  fun completeSale(
    session: AuthSession,
    store: Store,
    payments: List<SalePaymentInput>,
    allowCredit: Boolean,
    note: String,
    onCompleted: ((SaleInvoice) -> Unit)? = null,
  ) {
    val snapState = _state.value
    if (snapState.isBusy) return
    val branchId = snapState.selectedBranchId
    if (branchId.isNullOrBlank()) {
      _state.update { it.copy(bannerError = "Select an active branch before completing a sale.") }
      return
    }
    if (snapState.cartLines.isEmpty()) {
      _state.update { it.copy(bannerError = "Add at least one product to the cart.") }
      return
    }

    val totals = PosPricingCalculator.computeCartTotals(
      lines = snapState.cartLines,
      orderDiscountCents = snapState.orderDiscountCents,
      taxCents = snapState.taxCents,
      payments = payments,
    )
    if (totals.dueCents > 0L) {
      if (!allowCredit) {
        _state.update {
          it.copy(
            bannerError = "Payment is short by ${PriceFormatter.formatMinorUnits(totals.dueCents, store.currencyCode)}. Collect full payment or enable credit/partial sale."
          )
        }
        return
      }
      val customer = snapState.selectedCustomer
      if (customer == null) {
        _state.update { it.copy(bannerError = "Select a registered customer before recording a partial or credit sale.") }
        return
      }
      if (customer.creditLimitCents > 0L && customer.outstandingBalanceCents + totals.dueCents > customer.creditLimitCents) {
        _state.update {
          it.copy(
            bannerError = "Credit limit exceeded for ${customer.name} (limit ${PriceFormatter.formatMinorUnits(customer.creditLimitCents, store.currencyCode)})."
          )
        }
        return
      }
    }

    val idemKey = snapState.activeCheckoutIdempotencyKey.ifBlank {
      val generated = generateUuid("sale")
      _state.update { it.copy(activeCheckoutIdempotencyKey = generated) }
      generated
    }

    val request = CreateSaleRequest(
      branchId = branchId,
      customerId = snapState.selectedCustomerId,
      pricingTier = snapState.pricingTier,
      lines = snapState.cartLines.map { line ->
        SaleLineInput(
          productId = line.product.id,
          pricingTier = line.pricingTier,
          qtyScaled = line.qtyScaled,
          unitPriceCents = line.unitPriceCents,
          lineDiscountCents = line.lineDiscountCents,
        )
      },
      orderDiscountCents = snapState.orderDiscountCents,
      taxCents = snapState.taxCents,
      payments = payments.filter { it.amountCents > 0L },
      allowCredit = allowCredit,
      note = note.trim(),
      idempotencyKey = idemKey,
    )

    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      val subtitle = "${snapState.selectedCustomer?.name ?: "Walk-in"} • ${PriceFormatter.formatMinorUnits(totals.totalCents, store.currencyCode)}"
      val sc = syncCoordinator
      if (sc != null && !sc.isNetworkOnline()) {
        sc.enqueueCreateSale(session, store, request, subtitle)
        _state.update { current ->
          recomputeDerived(
            current.copy(
              isBusy = false,
              cartLines = emptyList(),
              orderDiscountCents = 0L,
              taxCents = 0L,
              selectedCustomerId = null,
              pricingTier = PricingTier.RETAIL,
              activeCheckoutIdempotencyKey = "",
              bannerInfo = "Offline: sale queued (${request.idempotencyKey.takeLast(6)}). It will sync automatically when connected.",
            )
          )
        }
        return@launch
      }

      when (val res = posRepository.createSale(session, store, request)) {
        is AppResult.Success -> {
          val invoice = res.value
          _state.update { current ->
            recomputeDerived(
              current.copy(
                isBusy = false,
                cartLines = emptyList(),
                orderDiscountCents = 0L,
                taxCents = 0L,
                selectedCustomerId = null,
                pricingTier = PricingTier.RETAIL,
                activeCheckoutIdempotencyKey = "",
                lastCompletedInvoice = invoice,
                invoices = listOf(invoice) + current.invoices.filterNot { it.id == invoice.id },
                bannerInfo = "Completed sale ${invoice.invoiceNumber} (${PriceFormatter.formatMinorUnits(invoice.totalCents, invoice.currencyCode)}).",
              )
            )
          }
          syncPos(session, store)
          onCompleted?.invoke(invoice)
        }
        is AppResult.Failure -> {
          if (sc != null && shouldQueueOffline(res.error)) {
            sc.enqueueCreateSale(session, store, request, subtitle)
            _state.update { current ->
              recomputeDerived(
                current.copy(
                  isBusy = false,
                  cartLines = emptyList(),
                  orderDiscountCents = 0L,
                  taxCents = 0L,
                  selectedCustomerId = null,
                  pricingTier = PricingTier.RETAIL,
                  activeCheckoutIdempotencyKey = "",
                  bannerInfo = "Connection interrupted: sale queued with key ${request.idempotencyKey.takeLast(6)} for idempotent sync.",
                )
              )
            }
          } else {
            // Keep activeCheckoutIdempotencyKey so safe retries on transient errors hit server idempotency
            _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
          }
        }
      }
    }
  }

  fun recordCustomerPayment(
    session: AuthSession,
    store: Store,
    customerId: String,
    invoiceId: String?,
    amountCents: Long,
    method: PaymentMethod,
    reference: String,
    note: String,
    allocations: List<PaymentAllocationInput> = emptyList(),
  ) {
    if (amountCents <= 0L) {
      _state.update { it.copy(bannerError = "Payment amount must be greater than zero.") }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      val idemKey = generateUuid("cpay")
      val cleanAllocations = allocations.filter { it.amountCents > 0L }
      val branchId = _state.value.selectedBranchId.orEmpty()
      val custName = _state.value.customers.firstOrNull { it.id == customerId }?.name ?: customerId
      val subtitle = "$custName • ${PriceFormatter.formatMinorUnits(amountCents, store.currencyCode)}"
      val sc = syncCoordinator
      if (sc != null && !sc.isNetworkOnline()) {
        sc.enqueueCustomerPayment(
          session = session,
          store = store,
          branchId = branchId,
          payload = CustomerPaymentQueuePayload(
            customerId = customerId,
            invoiceId = invoiceId,
            amountCents = amountCents,
            method = method,
            reference = reference.trim(),
            note = note.trim(),
            idempotencyKey = idemKey,
            allocations = cleanAllocations,
          ),
          summarySubtitle = subtitle,
        )
        _state.update {
          it.copy(
            isBusy = false,
            bannerInfo = "Offline: customer payment queued (${idemKey.takeLast(6)}) for automatic sync.",
          )
        }
        return@launch
      }

      when (
        val res = posRepository.recordCustomerPayment(
          session = session,
          store = store,
          customerId = customerId,
          invoiceId = invoiceId,
          amountCents = amountCents,
          method = method,
          reference = reference.trim(),
          note = note.trim(),
          idempotencyKey = idemKey,
          allocations = cleanAllocations,
        )
      ) {
        is AppResult.Success -> {
          val (customer, ledgerEntry, updatedInvoice) = res.value
          _state.update { current ->
            val updatedCustomers = (current.customers.filterNot { it.id == customer.id } + customer)
              .sortedBy { it.name.lowercase() }
            val updatedInvoices = if (updatedInvoice != null) {
              current.invoices.map { if (it.id == updatedInvoice.id) updatedInvoice else it }
            } else {
              current.invoices
            }
            val updatedLedger = listOf(ledgerEntry) + current.ledgerEntries.filterNot { it.id == ledgerEntry.id }
            recomputeDerived(
              current.copy(
                isBusy = false,
                customers = updatedCustomers,
                invoices = updatedInvoices,
                ledgerEntries = updatedLedger,
                bannerInfo = "Recorded ${PriceFormatter.formatMinorUnits(amountCents, store.currencyCode)} payment for ${customer.name}.",
              )
            )
          }
          syncPos(session, store)
        }
        is AppResult.Failure -> {
          if (sc != null && shouldQueueOffline(res.error)) {
            sc.enqueueCustomerPayment(
              session = session,
              store = store,
              branchId = branchId,
              payload = CustomerPaymentQueuePayload(
                customerId = customerId,
                invoiceId = invoiceId,
                amountCents = amountCents,
                method = method,
                reference = reference.trim(),
                note = note.trim(),
                idempotencyKey = idemKey,
                allocations = cleanAllocations,
              ),
              summarySubtitle = subtitle,
            )
            _state.update {
              it.copy(
                isBusy = false,
                bannerInfo = "Connection interrupted: customer payment queued (${idemKey.takeLast(6)}) for sync.",
              )
            }
          } else {
            _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
          }
        }
      }
    }
  }

  private fun shouldQueueOffline(error: AppError): Boolean =
    syncCoordinator != null && (!syncCoordinator.isNetworkOnline() || ThsmsSyncCoordinator.isTransientNetworkError(error))

  fun dismissCompletedInvoice() {
    _state.update { it.copy(lastCompletedInvoice = null) }
  }

  fun selectInvoiceForPreview(invoice: SaleInvoice) {
    _state.update { it.copy(lastCompletedInvoice = invoice) }
  }

  fun clearBanners() {
    _state.update { it.copy(bannerError = null, bannerInfo = null) }
  }

  fun setErrorBanner(message: String) {
    _state.update { it.copy(bannerError = message) }
  }

  fun setInfoBanner(message: String) {
    _state.update { it.copy(bannerInfo = message) }
  }

  fun clearSessionData() {
    customersJob?.cancel()
    invoicesJob?.cancel()
    paymentsJob?.cancel()
    ledgerJob?.cancel()
    scope.launch { posRepository.clearCache() }
    _state.value = ThsmsPosState()
  }

  private fun observeStorePos(storeId: String) {
    customersJob?.cancel()
    invoicesJob?.cancel()
    paymentsJob?.cancel()
    ledgerJob?.cancel()

    customersJob = scope.launch {
      posRepository.observeCustomers(storeId).collect { list ->
        _state.update { it.copy(customers = list) }
      }
    }
    invoicesJob = scope.launch {
      posRepository.observeInvoices(storeId).collect { list ->
        _state.update { current -> recomputeDerived(current.copy(invoices = list)) }
      }
    }
    paymentsJob = scope.launch {
      posRepository.observePayments(storeId).collect { list ->
        _state.update { it.copy(paymentsHistory = list) }
      }
    }
    ledgerJob = scope.launch {
      posRepository.observeCustomerLedger(storeId, customerId = null).collect { list ->
        _state.update { it.copy(ledgerEntries = list) }
      }
    }
  }

  private fun recomputeDerived(state: ThsmsPosState): ThsmsPosState {
    val totals = PosPricingCalculator.computeCartTotals(
      lines = state.cartLines,
      orderDiscountCents = state.orderDiscountCents,
      taxCents = state.taxCents,
      payments = emptyList(),
    )
    val q = state.invoiceSearchQuery.trim().lowercase()
    val filteredInvoices = state.invoices.filter { inv ->
      val matchesStatus = state.invoiceStatusFilter == null || inv.paymentStatus == state.invoiceStatusFilter
      val matchesQuery = q.isEmpty() ||
        inv.invoiceNumber.lowercase().contains(q) ||
        inv.customerName.lowercase().contains(q) ||
        inv.customerPhone.lowercase().contains(q) ||
        inv.branchName.lowercase().contains(q)
      matchesStatus && matchesQuery
    }
    return state.copy(
      cartTotals = totals,
      filteredInvoices = filteredInvoices,
    )
  }
}
