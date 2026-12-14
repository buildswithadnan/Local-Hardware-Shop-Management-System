package com.thsms.shared.business

import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.data.repository.PosRepositoryImpl
import com.thsms.shared.database.SqlDriverFactory
import com.thsms.shared.database.ThsmsLocalDataSource
import com.thsms.shared.database.ThsmsPosLocalDataSource
import com.thsms.shared.domain.gateway.CloudFunctionsGateway
import com.thsms.shared.domain.gateway.PosReadGateway
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.AuthUser
import com.thsms.shared.domain.model.BarcodeFormat
import com.thsms.shared.domain.model.Branch
import com.thsms.shared.domain.model.CartLineItem
import com.thsms.shared.domain.model.CreateSaleRequest
import com.thsms.shared.domain.model.CsvImportSummary
import com.thsms.shared.domain.model.Customer
import com.thsms.shared.domain.model.CustomerLedgerEntry
import com.thsms.shared.domain.model.InventoryBalance
import com.thsms.shared.domain.model.InventoryMovement
import com.thsms.shared.domain.model.PaymentMethod
import com.thsms.shared.domain.model.PaymentStatus
import com.thsms.shared.domain.model.PaymentAllocationInput
import com.thsms.shared.domain.model.PosSyncSnapshot
import com.thsms.shared.domain.model.PricingTier
import com.thsms.shared.domain.model.Product
import com.thsms.shared.domain.model.ProductUpsertInput
import com.thsms.shared.domain.model.PurchaseOrder
import com.thsms.shared.domain.model.PurchaseReturnRecord
import com.thsms.shared.domain.model.ReceivePurchaseOrderRequest
import com.thsms.shared.domain.model.ReconciliationReport
import com.thsms.shared.domain.model.RecordCashbookAdjustmentRequest
import com.thsms.shared.domain.model.RecordExpenseRequest
import com.thsms.shared.domain.model.RecordSupplierPaymentRequest
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.SaleLineItem
import com.thsms.shared.domain.model.SalePaymentInput
import com.thsms.shared.domain.model.SalePaymentRecord
import com.thsms.shared.domain.model.SalesReturnRecord
import com.thsms.shared.domain.model.StockCountRecord
import com.thsms.shared.domain.model.StockInitializationRecord
import com.thsms.shared.domain.model.StockTransferRecord
import com.thsms.shared.domain.model.Store
import com.thsms.shared.domain.model.Supplier
import com.thsms.shared.domain.model.SupplierInvoice
import com.thsms.shared.domain.model.SupplierLedgerEntry
import com.thsms.shared.domain.model.SupplierPaymentRecord
import com.thsms.shared.domain.model.CloseDailyRegisterRequest
import com.thsms.shared.domain.model.CashbookEntry
import com.thsms.shared.domain.model.CreatePurchaseOrderRequest
import com.thsms.shared.domain.model.CreatePurchaseReturnRequest
import com.thsms.shared.domain.model.CreateSalesReturnRequest
import com.thsms.shared.domain.model.CreateSupplierInvoiceRequest
import com.thsms.shared.domain.model.DailyClosingRecord
import com.thsms.shared.domain.model.ExpenseRecord
import com.thsms.shared.domain.model.UnitOfMeasure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PosCheckoutTests {
  private val testDispatcher = StandardTestDispatcher()

  @BeforeTest
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
  }

  @AfterTest
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun `pricing calculator handles retail wholesale tiers, discounts, tax, split tenders, and change`() {
    val product = Product(
      id = "p1",
      storeId = "s1",
      sku = "COF-1",
      name = "Espresso Beans",
      barcode = "4006381333931",
      barcodeFormat = BarcodeFormat.EAN_13,
      unitPriceCents = 2000L,
      wholesalePriceCents = 1500L,
      costPriceCents = 900L,
    )
    assertEquals(2000L, PosPricingCalculator.resolveTierUnitPriceCents(product, PricingTier.RETAIL))
    assertEquals(1500L, PosPricingCalculator.resolveTierUnitPriceCents(product, PricingTier.WHOLESALE))

    val wholesaleFallback = product.copy(wholesalePriceCents = 0L)
    assertEquals(2000L, PosPricingCalculator.resolveTierUnitPriceCents(wholesaleFallback, PricingTier.WHOLESALE))

    val line = CartLineItem(
      product = product,
      unitOfMeasure = UnitOfMeasure.KG,
      availableOnHandScaled = 100_000L,
      qtyScaled = 25_000L, // 2.5 kg
      pricingTier = PricingTier.WHOLESALE,
      unitPriceCents = 1500L,
      lineDiscountCents = 150L,
    )
    // 2.5 * 1500 = 3750 - 150 lineDisc - 100 orderDisc + 200 tax = 3700 total
    val totals = PosPricingCalculator.computeCartTotals(
      lines = listOf(line),
      orderDiscountCents = 100L,
      taxCents = 200L,
      payments = listOf(
        SalePaymentInput(PaymentMethod.CASH, 2000L),
        SalePaymentInput(PaymentMethod.DIGITAL, 2500L, "TX-99"),
      ),
    )
    assertEquals(3750L, totals.subtotalCents)
    assertEquals(250L, totals.totalDiscountCents)
    assertEquals(3700L, totals.totalCents)
    assertEquals(3700L, totals.paidCents)
    assertEquals(0L, totals.dueCents)
    assertEquals(800L, totals.changeCents)
  }

  @Test
  fun `invoice PDF generator produces valid PDF-1_4 structure and WhatsApp deep link`() {
    val store = Store("s1", "THSMS Roast", "ROAST", "USD", "UTC", "u1", EnvironmentMode.DEV, true, listOf("u1"))
    val invoice = SaleInvoice(
      id = "inv_1",
      storeId = "s1",
      branchId = "br_main",
      branchName = "Main Branch",
      branchCode = "MAIN",
      invoiceNumber = "INV-MAIN-000001",
      sequenceNumber = 1L,
      customerName = "Bistro Partner",
      customerPhone = "+1 (555) 123-4567",
      pricingTier = PricingTier.WHOLESALE,
      lineItems = listOf(
        SaleLineItem("p1", "COF-1", "Espresso Beans", UnitOfMeasure.UNIT, PricingTier.WHOLESALE, 20_000L, 1500L, 0L, 3000L, 3000L),
      ),
      subtotalCents = 3000L,
      totalCents = 3000L,
      paidCents = 2000L,
      dueCents = 1000L,
      currencyCode = "USD",
      paymentStatus = PaymentStatus.PARTIAL,
      payments = listOf(SalePaymentInput(PaymentMethod.CASH, 2000L)),
      cashierUid = "u1",
      cashierEmail = "cashier@thsms.dev",
      idempotencyKey = "idem_1",
    )

    val pdfText = InvoicePdfGenerator.generateInvoicePdfBytes(invoice, store).decodeToString()
    assertTrue(pdfText.startsWith("%PDF-1.4\n"))
    assertTrue(pdfText.contains("INV-MAIN-000001"))
    assertTrue(pdfText.contains("%%EOF"))

    val receipt = InvoicePdfGenerator.formatReceiptText(invoice, store)
    assertTrue(receipt.contains("INV-MAIN-000001"))
    assertTrue(receipt.contains("Balance Due: USD 10.00"))

    val waUrl = InvoicePdfGenerator.buildWhatsAppUrl(invoice.customerPhone, receipt)
    assertTrue(waUrl.startsWith("https://wa.me/15551234567?text="))
  }

  @Test
  fun `pos coordinator handles barcode scan, wholesale pricing, credit limit, idempotency, concurrency, and repayments`() = runTest(testDispatcher) {
    val dispatchers = AppDispatchers(testDispatcher, testDispatcher, testDispatcher)
    val localCore = ThsmsLocalDataSource(SqlDriverFactory.inMemory(), dispatchers)
    val localPos = ThsmsPosLocalDataSource(localCore, dispatchers)
    val backend = TransactionalInMemoryPosBackend()
    val repo = PosRepositoryImpl(backend, backend, localPos)
    val coordinator = ThsmsPosCoordinator(repo, dispatchers)

    val session = AuthSession(
      user = AuthUser("cashier_1", "cashier@thsms.dev", "Cashier One"),
      idToken = "jwt",
      refreshToken = "ref",
      expiresAtEpochMs = Long.MAX_VALUE,
      environment = EnvironmentMode.DEV,
      platformLabel = "Test",
    )
    val store = Store("s1", "THSMS Flagship", "FLAG", "USD", "UTC", "owner_1", EnvironmentMode.DEV, true, listOf("owner_1", "cashier_1"))
    val branch = Branch("br_main", "s1", "MAIN", "Main Register", "Front", isDefault = true, isActive = true)
    val product = Product(
      id = "prod_1",
      storeId = "s1",
      sku = "COF-001",
      name = "Espresso Beans",
      barcode = "4006381333931",
      barcodeFormat = BarcodeFormat.EAN_13,
      unitPriceCents = 2000L,
      wholesalePriceCents = 1500L,
      costPriceCents = 900L,
      currentStockQty = 5,
    )
    val balance = InventoryBalance(
      id = "br_main__prod_1",
      storeId = "s1",
      branchId = "br_main",
      branchName = "Main Register",
      productId = "prod_1",
      sku = "COF-001",
      productName = "Espresso Beans",
      unitOfMeasure = UnitOfMeasure.UNIT,
      onHandScaled = 50_000L, // 5 units on hand
    )
    backend.seedStock(branch, product, onHandScaled = 50_000L)

    coordinator.bindStore(session, store, branch.id)
    advanceUntilIdle()

    // Save wholesale customer with $30.00 credit limit
    coordinator.saveCustomer(
      session = session,
      store = store,
      customerId = null,
      name = "Bistro Partner",
      phone = "555-7788",
      email = "ap@bistro.test",
      address = "100 Coffee Way",
      defaultPricingTier = PricingTier.WHOLESALE,
      creditLimitCents = 3000L,
      notes = "Net 15",
    )
    advanceUntilIdle()
    val cust = coordinator.state.value.customers.single()

    // Select customer -> switches register to WHOLESALE pricing
    coordinator.selectCustomer(cust)
    assertEquals(PricingTier.WHOLESALE, coordinator.state.value.pricingTier)

    // Scan barcode twice -> 2 units * $15.00 wholesale = $30.00
    assertTrue(coordinator.addProductByBarcode("4006381333931", listOf(product), listOf(balance)))
    assertTrue(coordinator.addProductByBarcode("4006381333931", listOf(product), listOf(balance)))
    assertEquals(3000L, coordinator.state.value.cartTotals.totalCents)

    // Partial payment: $10.00 Digital, $20.00 credit due (within $30.00 limit)
    var completedInvoice: SaleInvoice? = null
    coordinator.completeSale(
      session = session,
      store = store,
      payments = listOf(SalePaymentInput(PaymentMethod.DIGITAL, 1000L, "QR-001")),
      allowCredit = true,
      note = "First partial order",
      onCompleted = { completedInvoice = it },
    )
    advanceUntilIdle()
    assertNotNull(completedInvoice)
    assertEquals("INV-MAIN-000001", completedInvoice.invoiceNumber)
    assertEquals(2000L, completedInvoice.dueCents)
    assertEquals(PaymentStatus.PARTIAL, completedInvoice.paymentStatus)
    assertEquals(2000L, coordinator.state.value.customers.single().outstandingBalanceCents)

    // Duplicate submission at repository/backend layer with same idempotencyKey returns cached invoice without extra deduction
    val req = CreateSaleRequest(
      branchId = branch.id,
      customerId = cust.id,
      pricingTier = PricingTier.WHOLESALE,
      lines = listOf(com.thsms.shared.domain.model.SaleLineInput(product.id, PricingTier.WHOLESALE, 10_000L, 1500L)),
      payments = listOf(SalePaymentInput(PaymentMethod.CASH, 1500L)),
      allowCredit = false,
      idempotencyKey = "dup_sale_1",
    )
    val s1 = assertIs<AppResult.Success<SaleInvoice>>(repo.createSale(session, store, req)).value
    val s2 = assertIs<AppResult.Success<SaleInvoice>>(repo.createSale(session, store, req)).value
    assertEquals(s1.invoiceNumber, s2.invoiceNumber)
    assertEquals("INV-MAIN-000002", s1.invoiceNumber)
    // Remaining stock is now 5 - 2 - 1 = 2 units (20_000 scaled)
    assertEquals(20_000L, backend.getOnHandScaled(branch.id, product.id))

    // Concurrent checkouts racing for last 2 units (4 callers each requesting 1 unit -> strictly 2 succeed, 2 rejected)
    val raceResults = (1..4).map { idx ->
      async {
        repo.createSale(
          session,
          store,
          CreateSaleRequest(
            branchId = branch.id,
            pricingTier = PricingTier.RETAIL,
            lines = listOf(com.thsms.shared.domain.model.SaleLineInput(product.id, PricingTier.RETAIL, 10_000L, 2000L)),
            payments = listOf(SalePaymentInput(PaymentMethod.CASH, 2000L)),
            allowCredit = false,
            idempotencyKey = "race_$idx",
          ),
        )
      }
    }.awaitAll()
    assertEquals(2, raceResults.count { it is AppResult.Success })
    assertEquals(2, raceResults.count { it is AppResult.Failure })
    assertEquals(0L, backend.getOnHandScaled(branch.id, product.id))

    // Repay customer's remaining $20.00 balance
    coordinator.recordCustomerPayment(
      session = session,
      store = store,
      customerId = cust.id,
      invoiceId = completedInvoice.id,
      amountCents = 2000L,
      method = PaymentMethod.CASH,
      reference = "CASH-SETTLE",
      note = "Settled",
    )
    advanceUntilIdle()
    assertEquals(0L, coordinator.state.value.customers.single().outstandingBalanceCents)
    assertEquals(PaymentStatus.PAID, coordinator.state.value.invoices.first { it.id == completedInvoice.id }.paymentStatus)
  }

  private class TransactionalInMemoryPosBackend : PosReadGateway, CloudFunctionsGateway {
    private val mutex = Mutex()
    private val branches = linkedMapOf<String, Branch>()
    private val products = linkedMapOf<String, Product>()
    private val stockScaled = linkedMapOf<String, Long>()
    private val customers = linkedMapOf<String, Customer>()
    private val invoices = mutableListOf<SaleInvoice>()
    private val payments = mutableListOf<SalePaymentRecord>()
    private val ledger = mutableListOf<CustomerLedgerEntry>()
    private val saleIdemCache = linkedMapOf<String, SaleInvoice>()
    private var invSeq = 1
    private var idSeq = 1

    fun seedStock(branch: Branch, product: Product, onHandScaled: Long) {
      branches[branch.id] = branch
      products[product.id] = product
      stockScaled["${branch.id}__${product.id}"] = onHandScaled
    }

    fun getOnHandScaled(branchId: String, productId: String): Long = stockScaled["${branchId}__$productId"] ?: 0L

    override suspend fun fetchPosSnapshot(session: AuthSession, store: Store): AppResult<PosSyncSnapshot> = mutex.withLock {
      AppResult.Success(PosSyncSnapshot(customers.values.toList(), invoices.toList(), payments.toList(), ledger.toList()))
    }

    override suspend fun upsertCustomer(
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
      isActive: Boolean,
    ): AppResult<Customer> = mutex.withLock {
      val id = customerId ?: "cust_${idSeq++}"
      val existing = customers[id]
      val saved = Customer(
        id = id,
        storeId = store.id,
        name = name,
        phone = phone,
        email = email,
        address = address,
        defaultPricingTier = defaultPricingTier,
        creditLimitCents = creditLimitCents,
        outstandingBalanceCents = existing?.outstandingBalanceCents ?: 0L,
        totalSpentCents = existing?.totalSpentCents ?: 0L,
        notes = notes,
        isActive = isActive,
        memberUids = store.memberUids,
      )
      customers[id] = saved
      AppResult.Success(saved)
    }

    override suspend fun createSale(
      session: AuthSession,
      store: Store,
      request: CreateSaleRequest,
    ): AppResult<SaleInvoice> = mutex.withLock {
      saleIdemCache[request.idempotencyKey]?.let { return@withLock AppResult.Success(it) }
      val branch = branches[request.branchId] ?: return@withLock AppResult.Failure(AppError.NotFound("Missing branch"))
      val cust = request.customerId?.let { customers[it] }

      val lineItems = request.lines.map { l ->
        val prod = products[l.productId] ?: return@withLock AppResult.Failure(AppError.NotFound("Missing product"))
        val key = "${branch.id}__${prod.id}"
        val onHand = stockScaled[key] ?: 0L
        if (onHand < l.qtyScaled) {
          return@withLock AppResult.Failure(AppError.Validation("Insufficient stock"))
        }
        val price = PosPricingCalculator.resolveTierUnitPriceCents(prod, l.pricingTier)
        val sub = PosPricingCalculator.computeLineSubtotalCents(l.qtyScaled, price)
        val tot = (sub - l.lineDiscountCents).coerceAtLeast(0L)
        SaleLineItem(prod.id, prod.sku, prod.name, UnitOfMeasure.UNIT, l.pricingTier, l.qtyScaled, price, l.lineDiscountCents, sub, tot)
      }

      val cartDummy = lineItems.map { li ->
        CartLineItem(products[li.productId]!!, UnitOfMeasure.UNIT, 999_999L, li.qtyScaled, li.pricingTier, li.unitPriceCents, li.lineDiscountCents)
      }
      val totals = PosPricingCalculator.computeCartTotals(cartDummy, request.orderDiscountCents, request.taxCents, request.payments)
      if (totals.dueCents > 0L) {
        if (!request.allowCredit || cust == null) {
          return@withLock AppResult.Failure(AppError.Validation("Credit requires customer"))
        }
        if (cust.creditLimitCents > 0L && cust.outstandingBalanceCents + totals.dueCents > cust.creditLimitCents) {
          return@withLock AppResult.Failure(AppError.Validation("Credit limit exceeded"))
        }
      }

      // Deduct stock
      request.lines.forEach { l ->
        val key = "${branch.id}__${l.productId}"
        stockScaled[key] = (stockScaled[key] ?: 0L) - l.qtyScaled
      }

      val seq = invSeq++
      val invNum = "INV-${branch.code}-${seq.toString().padStart(6, '0')}"
      val status = when {
        totals.dueCents == 0L -> PaymentStatus.PAID
        totals.paidCents > 0L -> PaymentStatus.PARTIAL
        else -> PaymentStatus.CREDIT
      }
      val invoice = SaleInvoice(
        id = "inv_$seq",
        storeId = store.id,
        branchId = branch.id,
        branchName = branch.name,
        branchCode = branch.code,
        invoiceNumber = invNum,
        sequenceNumber = seq.toLong(),
        customerId = cust?.id,
        customerName = cust?.name ?: "Walk-in Customer",
        customerPhone = cust?.phone.orEmpty(),
        pricingTier = request.pricingTier,
        lineItems = lineItems,
        subtotalCents = totals.subtotalCents,
        discountCents = totals.totalDiscountCents,
        taxCents = totals.taxCents,
        totalCents = totals.totalCents,
        paidCents = totals.paidCents,
        dueCents = totals.dueCents,
        changeCents = totals.changeCents,
        currencyCode = store.currencyCode,
        paymentStatus = status,
        payments = request.payments,
        note = request.note,
        cashierUid = session.user.uid,
        cashierEmail = session.user.email,
        idempotencyKey = request.idempotencyKey,
        memberUids = store.memberUids,
      )
      invoices.add(0, invoice)
      if (cust != null) {
        val nextBal = cust.outstandingBalanceCents + totals.dueCents
        customers[cust.id] = cust.copy(outstandingBalanceCents = nextBal, totalSpentCents = cust.totalSpentCents + totals.totalCents)
        ledger.add(0, CustomerLedgerEntry("led_${idSeq++}", store.id, cust.id, cust.name, invoice.id, invNum, if (totals.dueCents > 0L) "CREDIT_SALE" else "SALE_PAID", totals.dueCents, nextBal, "POS", "", invNum, session.user.uid, session.user.email))
      }
      saleIdemCache[request.idempotencyKey] = invoice
      AppResult.Success(invoice)
    }

    override suspend fun recordCustomerPayment(
      session: AuthSession,
      store: Store,
      customerId: String,
      invoiceId: String?,
      amountCents: Long,
      method: PaymentMethod,
      reference: String,
      note: String,
      idempotencyKey: String,
      allocations: List<PaymentAllocationInput>,
    ): AppResult<Triple<Customer, CustomerLedgerEntry, SaleInvoice?>> = mutex.withLock {
      val cust = customers[customerId] ?: return@withLock AppResult.Failure(AppError.NotFound("Missing customer"))
      val applied = minOf(amountCents, cust.outstandingBalanceCents)
      val nextBal = cust.outstandingBalanceCents - applied
      val updatedCust = cust.copy(outstandingBalanceCents = nextBal)
      customers[customerId] = updatedCust
      val updatedInv = invoiceId?.let { id ->
        val idx = invoices.indexOfFirst { it.id == id }
        if (idx >= 0) {
          val old = invoices[idx]
          val nextDue = (old.dueCents - applied).coerceAtLeast(0L)
          val nextInv = old.copy(
            paidCents = old.paidCents + applied,
            dueCents = nextDue,
            paymentStatus = if (nextDue == 0L) PaymentStatus.PAID else PaymentStatus.PARTIAL,
          )
          invoices[idx] = nextInv
          nextInv
        } else {
          null
        }
      }
      val entry = CustomerLedgerEntry("led_${idSeq++}", store.id, customerId, cust.name, invoiceId.orEmpty(), updatedInv?.invoiceNumber.orEmpty(), "PAYMENT", -applied, nextBal, method.name, reference, note, session.user.uid, session.user.email)
      ledger.add(0, entry)
      AppResult.Success(Triple(updatedCust, entry, updatedInv))
    }

    override suspend fun allocateSku(session: AuthSession, storeId: String, storeCode: String, categoryCode: String?, brandCode: String?, productName: String): AppResult<String> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun upsertProductWithBarcodeCheck(session: AuthSession, store: Store, input: ProductUpsertInput): AppResult<Product> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun lookupProductByBarcode(session: AuthSession, storeId: String, barcode: String): AppResult<Product?> = AppResult.Success(null)
    override suspend fun importCatalogCsvBatch(session: AuthSession, store: Store, rows: List<ProductUpsertInput>): AppResult<CsvImportSummary> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun initializeProductStock(session: AuthSession, storeId: String, productId: String, quantity: Int, reorderPoint: Int, location: String, note: String): AppResult<Pair<Product, StockInitializationRecord>> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun upsertBranch(session: AuthSession, store: Store, branchId: String?, code: String, name: String, address: String, isDefault: Boolean, isActive: Boolean): AppResult<Branch> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun receiveInventoryStock(session: AuthSession, store: Store, branchId: String, productId: String, qtyScaled: Long, unitCostCents: Long, reorderPointScaled: Long?, unitOfMeasure: UnitOfMeasure, note: String, idempotencyKey: String): AppResult<Pair<InventoryBalance, InventoryMovement>> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun adjustInventoryStock(session: AuthSession, store: Store, branchId: String, productId: String, deltaScaled: Long, unitOfMeasure: UnitOfMeasure, reason: String, note: String, idempotencyKey: String): AppResult<Pair<InventoryBalance, InventoryMovement>> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun recordDamagedStock(session: AuthSession, store: Store, branchId: String, productId: String, qtyScaled: Long, deductFromOnHand: Boolean, unitOfMeasure: UnitOfMeasure, reason: String, note: String, idempotencyKey: String): AppResult<Pair<InventoryBalance, InventoryMovement>> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun submitStockCount(session: AuthSession, store: Store, branchId: String, productId: String, countedScaled: Long, unitOfMeasure: UnitOfMeasure, note: String, idempotencyKey: String): AppResult<Triple<InventoryBalance, StockCountRecord, InventoryMovement?>> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun transferInventoryStock(session: AuthSession, store: Store, fromBranchId: String, toBranchId: String, productId: String, qtyScaled: Long, note: String, idempotencyKey: String): AppResult<Triple<StockTransferRecord, InventoryBalance, InventoryBalance>> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun reconcileBranchInventory(session: AuthSession, store: Store, branchId: String): AppResult<ReconciliationReport> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun upsertSupplier(session: AuthSession, store: Store, supplierId: String?, name: String, contactName: String, phone: String, email: String, address: String, taxId: String, paymentTermsDays: Int, notes: String, isActive: Boolean): AppResult<Supplier> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun createPurchaseOrder(session: AuthSession, store: Store, request: CreatePurchaseOrderRequest): AppResult<PurchaseOrder> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun receivePurchaseOrder(session: AuthSession, store: Store, request: ReceivePurchaseOrderRequest): AppResult<Pair<PurchaseOrder, SupplierInvoice?>> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun cancelPurchaseOrder(session: AuthSession, store: Store, purchaseOrderId: String, reason: String): AppResult<PurchaseOrder> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun createSupplierInvoice(session: AuthSession, store: Store, request: CreateSupplierInvoiceRequest): AppResult<Triple<SupplierInvoice, Supplier, SupplierLedgerEntry>> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun recordSupplierPayment(session: AuthSession, store: Store, request: RecordSupplierPaymentRequest): AppResult<Triple<SupplierPaymentRecord, Supplier, SupplierLedgerEntry>> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun createSalesReturn(session: AuthSession, store: Store, request: CreateSalesReturnRequest): AppResult<SalesReturnRecord> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun createPurchaseReturn(session: AuthSession, store: Store, request: CreatePurchaseReturnRequest): AppResult<PurchaseReturnRecord> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun recordExpense(session: AuthSession, store: Store, request: RecordExpenseRequest): AppResult<Pair<ExpenseRecord, CashbookEntry>> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun recordCashbookAdjustment(session: AuthSession, store: Store, request: RecordCashbookAdjustmentRequest): AppResult<CashbookEntry> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun closeDailyRegister(session: AuthSession, store: Store, request: CloseDailyRegisterRequest): AppResult<DailyClosingRecord> = AppResult.Failure(AppError.NotFound("Unused"))
  }
}
