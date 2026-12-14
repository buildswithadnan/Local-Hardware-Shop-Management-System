package com.thsms.shared.business

import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.data.repository.CatalogRepositoryImpl
import com.thsms.shared.data.repository.FinanceRepositoryImpl
import com.thsms.shared.data.repository.InventoryRepositoryImpl
import com.thsms.shared.data.repository.PosRepositoryImpl
import com.thsms.shared.data.repository.SyncRepositoryImpl
import com.thsms.shared.database.SqlDriverFactory
import com.thsms.shared.database.ThsmsFinanceLocalDataSource
import com.thsms.shared.database.ThsmsInventoryLocalDataSource
import com.thsms.shared.database.ThsmsLocalDataSource
import com.thsms.shared.database.ThsmsPosLocalDataSource
import com.thsms.shared.database.ThsmsSyncLocalDataSource
import com.thsms.shared.domain.gateway.CatalogGateway
import com.thsms.shared.domain.gateway.CloudFunctionsGateway
import com.thsms.shared.domain.gateway.FinanceReadGateway
import com.thsms.shared.domain.gateway.InventoryReadGateway
import com.thsms.shared.domain.gateway.NetworkMonitor
import com.thsms.shared.domain.gateway.PosReadGateway
import com.thsms.shared.domain.gateway.SyncScheduler
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.AuthUser
import com.thsms.shared.domain.model.BarcodeFormat
import com.thsms.shared.domain.model.Branch
import com.thsms.shared.domain.model.Brand
import com.thsms.shared.domain.model.CashbookDirection
import com.thsms.shared.domain.model.CashbookEntry
import com.thsms.shared.domain.model.CashbookEntryType
import com.thsms.shared.domain.model.CatalogSyncSnapshot
import com.thsms.shared.domain.model.CloseDailyRegisterRequest
import com.thsms.shared.domain.model.CreatePurchaseOrderRequest
import com.thsms.shared.domain.model.CreatePurchaseReturnRequest
import com.thsms.shared.domain.model.CreateSaleRequest
import com.thsms.shared.domain.model.CreateSalesReturnRequest
import com.thsms.shared.domain.model.CreateSupplierInvoiceRequest
import com.thsms.shared.domain.model.CsvImportSummary
import com.thsms.shared.domain.model.Customer
import com.thsms.shared.domain.model.CustomerLedgerEntry
import com.thsms.shared.domain.model.DailyClosingRecord
import com.thsms.shared.domain.model.ExpenseCategory
import com.thsms.shared.domain.model.ExpenseRecord
import com.thsms.shared.domain.model.FinanceSyncSnapshot
import com.thsms.shared.domain.model.InventoryBalance
import com.thsms.shared.domain.model.InventoryMovement
import com.thsms.shared.domain.model.InventorySyncSnapshot
import com.thsms.shared.domain.model.MovementType
import com.thsms.shared.domain.model.PaymentAllocationInput
import com.thsms.shared.domain.model.PaymentMethod
import com.thsms.shared.domain.model.PaymentStatus
import com.thsms.shared.domain.model.PosSyncSnapshot
import com.thsms.shared.domain.model.PriceHistoryEntry
import com.thsms.shared.domain.model.PricingTier
import com.thsms.shared.domain.model.Product
import com.thsms.shared.domain.model.ProductCategory
import com.thsms.shared.domain.model.ProductUpsertInput
import com.thsms.shared.domain.model.PurchaseOrder
import com.thsms.shared.domain.model.PurchaseReturnRecord
import com.thsms.shared.domain.model.ReceivePurchaseOrderRequest
import com.thsms.shared.domain.model.ReconciliationReport
import com.thsms.shared.domain.model.RecordCashbookAdjustmentRequest
import com.thsms.shared.domain.model.RecordExpenseRequest
import com.thsms.shared.domain.model.RecordSupplierPaymentRequest
import com.thsms.shared.domain.model.ReportPeriod
import com.thsms.shared.domain.model.ReportSection
import com.thsms.shared.domain.model.ReturnItemCondition
import com.thsms.shared.domain.model.ReturnRefundMethod
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.SaleLineInput
import com.thsms.shared.domain.model.SaleLineItem
import com.thsms.shared.domain.model.SalePaymentInput
import com.thsms.shared.domain.model.SalePaymentRecord
import com.thsms.shared.domain.model.SalesReturnLine
import com.thsms.shared.domain.model.SalesReturnLineInput
import com.thsms.shared.domain.model.SalesReturnRecord
import com.thsms.shared.domain.model.StockCountRecord
import com.thsms.shared.domain.model.StockInitializationRecord
import com.thsms.shared.domain.model.StockTransferRecord
import com.thsms.shared.domain.model.Store
import com.thsms.shared.domain.model.Supplier
import com.thsms.shared.domain.model.SupplierInvoice
import com.thsms.shared.domain.model.SupplierInvoiceStatus
import com.thsms.shared.domain.model.SupplierLedgerEntry
import com.thsms.shared.domain.model.SupplierPaymentRecord
import com.thsms.shared.domain.model.SyncConflictType
import com.thsms.shared.domain.model.SyncOperationStatus
import com.thsms.shared.domain.model.UnitOfMeasure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ReportsAndOfflineSyncTests {
  private val testDispatcher = StandardTestDispatcher()

  private val baseNow = 1_796_889_600_000L // 2026-12-10T08:00:00Z
  private val dayMs = 86_400_000L

  private val sessionA = AuthSession(
    user = AuthUser("user_a", "cashier_a@thsms.dev", "Cashier A"),
    idToken = "jwt_a",
    refreshToken = "ref_a",
    expiresAtEpochMs = Long.MAX_VALUE,
    environment = EnvironmentMode.DEV,
    platformLabel = "Android",
  )

  private val sessionB = AuthSession(
    user = AuthUser("user_b", "manager_b@thsms.dev", "Manager B"),
    idToken = "jwt_b",
    refreshToken = "ref_b",
    expiresAtEpochMs = Long.MAX_VALUE,
    environment = EnvironmentMode.DEV,
    platformLabel = "Windows",
  )

  private val store = Store(
    id = "store_1",
    name = "Roastery Flagship",
    code = "ROAST",
    currencyCode = "USD",
    timezone = "UTC",
    ownerUid = "user_b",
    environment = EnvironmentMode.DEV,
    initialized = true,
    memberUids = listOf("user_a", "user_b"),
  )

  @BeforeTest
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
  }

  @AfterTest
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun `analytics engine computes P&L, COGS, valuation, AR AP aging, and CSV plus multi-page PDF exports`() {
    val branch = Branch("br_main", "store_1", "MAIN", "Main Branch", "101 Roastery Ave", isDefault = true)
    val beans = Product(
      id = "p_beans",
      storeId = "store_1",
      sku = "COF-001",
      name = "Single Origin Espresso, Reserve",
      categoryId = "cat_1",
      categoryName = "Coffee",
      barcode = "4006381333931",
      barcodeFormat = BarcodeFormat.EAN_13,
      unitPriceCents = 2_000L,
      wholesalePriceCents = 1_500L,
      costPriceCents = 1_000L,
      isActive = true,
    )
    val filter = AnalyticsEngine.resolveFilterDates(ReportPeriod.LAST_30_DAYS, nowEpochMs = baseNow)
    val bal = InventoryBalance(
      id = "br_main__p_beans",
      storeId = "store_1",
      branchId = branch.id,
      branchName = branch.name,
      productId = beans.id,
      sku = beans.sku,
      productName = beans.name,
      unitOfMeasure = UnitOfMeasure.UNIT,
      onHandScaled = 30_000L, // 3 units
      damagedScaled = 10_000L,
      reorderPointScaled = 50_000L, // low stock! shortage = 2 units
      weightedAvgCostCents = 1_000L,
      valuationCents = 3_000L,
      isLowStock = true,
    )
    val inv1 = SaleInvoice(
      id = "inv_1",
      storeId = "store_1",
      branchId = branch.id,
      branchName = branch.name,
      branchCode = branch.code,
      invoiceNumber = "INV-MAIN-000001",
      sequenceNumber = 1L,
      customerId = "cust_1",
      customerName = "Cafe North",
      pricingTier = PricingTier.RETAIL,
      lineItems = listOf(
        SaleLineItem(
          productId = beans.id,
          sku = beans.sku,
          productName = beans.name,
          unitOfMeasure = UnitOfMeasure.UNIT,
          pricingTier = PricingTier.RETAIL,
          qtyScaled = 50_000L, // 5 units @ $20, cost $10 -> $100 sale, $50 COGS
          unitPriceCents = 2_000L,
          lineSubtotalCents = 10_000L,
          lineTotalCents = 10_000L,
          unitCostCents = 1_000L,
        )
      ),
      subtotalCents = 10_000L,
      totalCents = 10_000L,
      paidCents = 6_000L,
      dueCents = 4_000L,
      paymentStatus = PaymentStatus.PARTIAL,
      payments = listOf(SalePaymentInput(PaymentMethod.CASH, 6_000L)),
      cashierUid = "user_a",
      cashierEmail = "a@thsms.dev",
      idempotencyKey = "k_1",
      createdAtEpochMs = baseNow - 5L * dayMs, // 0-30d bucket
    )
    val invOld = SaleInvoice(
      id = "inv_old",
      storeId = "store_1",
      branchId = branch.id,
      branchName = branch.name,
      branchCode = branch.code,
      invoiceNumber = "INV-MAIN-000000",
      sequenceNumber = 0L,
      customerId = "cust_1",
      customerName = "Cafe North",
      pricingTier = PricingTier.WHOLESALE,
      totalCents = 5_000L,
      paidCents = 0L,
      dueCents = 5_000L,
      paymentStatus = PaymentStatus.CREDIT,
      cashierUid = "user_a",
      cashierEmail = "a@thsms.dev",
      idempotencyKey = "k_old",
      createdAtEpochMs = baseNow - 70L * dayMs, // 61+d aging bucket
    )
    val sr = SalesReturnRecord(
      id = "sr_1",
      storeId = "store_1",
      branchId = branch.id,
      branchName = branch.name,
      returnNumber = "SRET-1",
      invoiceId = inv1.id,
      invoiceNumber = inv1.invoiceNumber,
      refundMethod = ReturnRefundMethod.CASH,
      lines = listOf(
        SalesReturnLine(
          productId = beans.id,
          sku = beans.sku,
          productName = beans.name,
          unitOfMeasure = UnitOfMeasure.UNIT,
          qtyScaled = 10_000L, // 1 resellable unit returned -> $20 refund, $10 COGS credit
          unitPriceCents = 2_000L,
          lineRefundCents = 2_000L,
          condition = ReturnItemCondition.RESELLABLE,
        )
      ),
      totalRefundCents = 2_000L,
      createdAtEpochMs = baseNow - 2L * dayMs,
    )
    val expense = ExpenseRecord(
      id = "exp_1",
      storeId = "store_1",
      branchId = branch.id,
      branchName = branch.name,
      expenseNumber = "EXP-1",
      category = ExpenseCategory.UTILITIES,
      description = "Electricity",
      amountCents = 1_200L,
      createdAtEpochMs = baseNow - 1L * dayMs,
    )
    val dmgMov = InventoryMovement(
      id = "mov_dmg",
      storeId = "store_1",
      branchId = branch.id,
      branchName = branch.name,
      productId = beans.id,
      sku = beans.sku,
      productName = beans.name,
      unitOfMeasure = UnitOfMeasure.UNIT,
      type = MovementType.DAMAGED,
      deltaScaled = -10_000L,
      balanceBeforeScaled = 40_000L,
      balanceAfterScaled = 30_000L,
      unitCostCents = 1_000L,
      wacBeforeCents = 1_000L,
      wacAfterCents = 1_000L,
      totalValueDeltaCents = -1_000L,
      actorUid = "user_b",
      actorEmail = "b@thsms.dev",
      createdAtEpochMs = baseNow - 1L * dayMs,
    )
    val cust = Customer("cust_1", "store_1", "Cafe North", "555-1000", outstandingBalanceCents = 9_000L)
    val sup = Supplier("sup_1", "store_1", "Nordic Growers", payableBalanceCents = 7_500L, totalPurchasedCents = 20_000L)
    val bill = SupplierInvoice(
      id = "bill_1",
      storeId = "store_1",
      branchId = branch.id,
      branchName = branch.name,
      supplierId = sup.id,
      supplierName = sup.name,
      invoiceNumber = "BILL-1",
      subtotalCents = 7_500L,
      totalCents = 7_500L,
      dueCents = 7_500L,
      status = SupplierInvoiceStatus.OPEN,
      createdAtEpochMs = baseNow - 40L * dayMs, // 31-60d bucket
    )
    val closing = DailyClosingRecord(
      id = "close_1",
      storeId = "store_1",
      branchId = branch.id,
      branchName = branch.name,
      branchCode = branch.code,
      closingNumber = "CLOSE-1",
      businessDate = "2026-12-09",
      openingCashCents = 10_000L,
      expectedCashCents = 16_000L,
      countedCashCents = 15_900L,
      varianceCents = -100L,
      createdAtEpochMs = baseNow - 1L * dayMs,
    )

    val dashboard = AnalyticsEngine.buildDashboard(
      store = store,
      filter = filter,
      products = listOf(beans),
      balances = listOf(bal),
      movements = listOf(dmgMov),
      invoices = listOf(inv1, invOld),
      salesReturns = listOf(sr),
      expenses = listOf(expense),
      customers = listOf(cust),
      suppliers = listOf(sup),
      supplierInvoices = listOf(bill),
      dailyClosings = listOf(closing),
      nowEpochMs = baseNow,
    )

    // Period LAST_30_DAYS excludes invOld from revenue/COGS, includes inv1 + sr
    assertEquals(10_000L, dashboard.profitAndLoss.grossSalesCents)
    assertEquals(2_000L, dashboard.profitAndLoss.salesReturnsCents)
    assertEquals(8_000L, dashboard.profitAndLoss.netRevenueCents)
    assertEquals(5_000L, dashboard.profitAndLoss.grossCogsCents)
    assertEquals(1_000L, dashboard.profitAndLoss.returnedCogsCreditCents)
    assertEquals(4_000L, dashboard.profitAndLoss.netCogsCents)
    assertEquals(4_000L, dashboard.profitAndLoss.grossProfitCents)
    assertEquals(1_200L, dashboard.profitAndLoss.operatingExpensesCents)
    assertEquals(1_000L, dashboard.profitAndLoss.damagedWriteOffLossCents)
    assertEquals(1_800L, dashboard.profitAndLoss.netProfitCents) // 40 - 12 - 10 = $18.00

    // Low stock & valuation
    assertEquals(3_000L, dashboard.inventoryValuation.totalCostValuationCents)
    assertEquals(6_000L, dashboard.inventoryValuation.totalPotentialRetailCents)
    assertEquals(1, dashboard.lowStock.totalLowStockItems)
    assertEquals(2_000L, dashboard.lowStock.totalEstimatedRestockCostCents) // 2 units * $10

    // AR / AP aging (always across open docs regardless of P&L window)
    assertEquals(4_000L, dashboard.receivables.aging.current0To30Cents)
    assertEquals(5_000L, dashboard.receivables.aging.days61PlusCents)
    assertEquals(7_500L, dashboard.payables.aging.days31To60Cents)

    // CSV quoting & content verification
    val productCsv = ReportsExportGenerator.generateCsv(dashboard, ReportSection.PRODUCTS)
    assertTrue(productCsv.contains("\"Single Origin Espresso, Reserve\""))
    assertTrue(productCsv.contains("COF-001"))

    // Multi-page PDF verification (> 46 lines triggers Page 2 of 2)
    val manyProducts = (1..60).map { idx ->
      beans.copy(id = "p_$idx", sku = "SKU-$idx", name = "Product Item $idx")
    }
    val largeDash = AnalyticsEngine.buildDashboard(
      store = store,
      filter = filter,
      products = manyProducts,
      balances = listOf(bal),
      movements = emptyList(),
      invoices = listOf(inv1),
      salesReturns = emptyList(),
      expenses = emptyList(),
      customers = listOf(cust),
      suppliers = listOf(sup),
      supplierInvoices = listOf(bill),
      dailyClosings = listOf(closing),
      nowEpochMs = baseNow,
    )
    val pdfText = ReportsExportGenerator.generateReportPdfBytes(largeDash, ReportSection.PRODUCTS).decodeToString()
    assertTrue(pdfText.startsWith("%PDF-1.4\n"))
    assertTrue(pdfText.contains("Page 1 of 2"))
    assertTrue(pdfText.contains("Page 2 of 2"))
    assertTrue(pdfText.trimEnd().endsWith("%%EOF"))
  }

  @Test
  fun `network interruption queues mutations and retries cleanly after exponential backoff elapses`() = runTest(testDispatcher) {
    val server = CrossDeviceFakeServer()
    val prod = Product(
      id = "p_1",
      storeId = store.id,
      sku = "SKU-001",
      name = "Cold Brew",
      barcode = "4006381333931",
      barcodeFormat = BarcodeFormat.EAN_13,
      unitPriceCents = 500L,
      costPriceCents = 250L,
    )
    val branch = Branch("br_1", store.id, "MAIN", "Main", "HQ", isDefault = true)
    server.seedProductAndStock(branch, prod, onHandScaled = 100_000L, unitCostCents = 250L)

    var fakeNow = baseNow
    val net = TestNetworkMonitor(initialOnline = true)
    val scheduler = RecordingSyncScheduler()
    val stack = createDeviceStack(server, net, scheduler, nowProvider = { fakeNow })
    stack.bindAll(sessionA, store, branch.id)
    advanceUntilIdle()

    // Online initially, but server drops connection mid-request (2 transient failures before success)
    server.transientNetworkFailuresRemaining = 2

    stack.pos.addProductToCart(prod, stack.inventory.state.value.allBalances.single(), qtyIncrementScaled = 20_000L)
    stack.pos.completeSale(
      session = sessionA,
      store = store,
      payments = listOf(SalePaymentInput(PaymentMethod.CASH, 1_000L)),
      allowCredit = false,
      note = "Drop test",
    )
    advanceUntilIdle()

    // Queued due to transient error
    assertEquals(1, stack.sync.state.value.pendingCount)
    assertEquals(1, scheduler.immediateSyncRequests.size)

    // Sync #1 hits the 2nd transient failure -> stays PENDING with attemptCount=1 & nextRetryAt = fakeNow + 5_000
    val rep1 = stack.sync.syncStoreNow(sessionA, store, ignoreBackoff = false)
    advanceUntilIdle()
    assertEquals(1, rep1.deferredNetworkCount)
    assertEquals(1, stack.sync.state.value.pendingOperations.single().attemptCount)
    assertEquals(fakeNow + 5_000L, stack.sync.state.value.pendingOperations.single().nextRetryAtEpochMs)

    // Sync #2 before backoff expires (t + 2s): due query skips it cleanly
    fakeNow += 2_000L
    val repSkipped = stack.sync.syncStoreNow(sessionA, store, ignoreBackoff = false)
    advanceUntilIdle()
    assertEquals(0, repSkipped.processedCount)
    assertEquals(1, stack.sync.state.value.pendingCount)

    // Sync #3 after backoff expires (t + 6s) and server network recovered -> succeeds!
    fakeNow += 4_000L
    val repSuccess = stack.sync.syncStoreNow(sessionA, store, ignoreBackoff = false)
    advanceUntilIdle()
    assertEquals(1, repSuccess.succeededCount)
    assertEquals(0, repSuccess.deferredNetworkCount)
    assertEquals(0, stack.sync.state.value.totalQueuedCount)
    assertEquals("SYNCED", stack.sync.state.value.checkpoint?.lastSyncStatus)
    assertEquals(80_000L, server.balanceScaled(branch.id, prod.id))
  }

  @Test
  fun `duplicate submissions after timeout commit reuse idempotencyKey and execute once`() = runTest(testDispatcher) {
    val server = CrossDeviceFakeServer()
    val prod = Product(
      id = "p_1",
      storeId = store.id,
      sku = "SKU-001",
      name = "Matcha Tin",
      barcode = "4006381333931",
      barcodeFormat = BarcodeFormat.EAN_13,
      unitPriceCents = 1_200L,
      costPriceCents = 600L,
    )
    val branch = Branch("br_1", store.id, "MAIN", "Main", "HQ", isDefault = true)
    server.seedProductAndStock(branch, prod, onHandScaled = 50_000L, unitCostCents = 600L)

    val net = TestNetworkMonitor(initialOnline = true)
    val scheduler = RecordingSyncScheduler()
    val stack = createDeviceStack(server, net, scheduler)
    stack.bindAll(sessionA, store, branch.id)
    advanceUntilIdle()

    // Simulate client timeout AFTER server atomically committed the sale (classic duplicate submission hazard)
    server.timeoutAfterSaleCommit = true
    stack.pos.addProductToCart(prod, stack.inventory.state.value.balances.single(), qtyIncrementScaled = 10_000L)
    stack.pos.completeSale(
      session = sessionA,
      store = store,
      payments = listOf(SalePaymentInput(PaymentMethod.DIGITAL, 1_200L)),
      allowCredit = false,
      note = "Timeout test",
    )
    advanceUntilIdle()

    val queuedOp = stack.sync.state.value.pendingOperations.single()
    val originalKey = queuedOp.idempotencyKey
    assertEquals(1, server.serverSaleExecutionCount)
    assertEquals(40_000L, server.balanceScaled(branch.id, prod.id))

    // Network stabilizes; queue replays with the EXACT stored idempotencyKey
    server.timeoutAfterSaleCommit = false
    val report = stack.sync.syncStoreNow(sessionA, store, ignoreBackoff = true)
    advanceUntilIdle()
    assertEquals(1, report.succeededCount)
    assertEquals(0, stack.sync.state.value.totalQueuedCount)

    // Verify server deduplicated: still only 1 sale execution, 1 invoice, stock 4 units (not 3!)
    assertEquals(1, server.serverSaleExecutionCount)
    assertEquals(1, server.invoicesCount())
    assertEquals(40_000L, server.balanceScaled(branch.id, prod.id))
    assertEquals(originalKey, stack.pos.state.value.invoices.single().idempotencyKey)
  }

  @Test
  fun `stock conflict across devices captures server balance, adjusts sale quantity, and recovers cleanly`() = runTest(testDispatcher) {
    val server = CrossDeviceFakeServer()
    val prod = Product(
      id = "p_1",
      storeId = store.id,
      sku = "SKU-001",
      name = "Pour Over Kettle",
      barcode = "4006381333931",
      barcodeFormat = BarcodeFormat.EAN_13,
      unitPriceCents = 3_000L,
      costPriceCents = 1_500L,
    )
    val branch = Branch("br_1", store.id, "MAIN", "Main", "HQ", isDefault = true)
    server.seedProductAndStock(branch, prod, onHandScaled = 50_000L, unitCostCents = 1_500L) // 5 units

    val netA = TestNetworkMonitor(initialOnline = true)
    val netB = TestNetworkMonitor(initialOnline = true)
    val stackA = createDeviceStack(server, netA, RecordingSyncScheduler())
    val stackB = createDeviceStack(server, netB, RecordingSyncScheduler())

    stackA.bindAll(sessionA, store, branch.id)
    stackB.bindAll(sessionB, store, branch.id)
    advanceUntilIdle()

    // Device A goes offline with cached balance of 5 units, sells all 5 offline ($150.00 cash)
    netA.setOnline(false)
    stackA.pos.addProductToCart(prod, stackA.inventory.state.value.balances.single(), qtyIncrementScaled = 50_000L)
    stackA.pos.completeSale(
      session = sessionA,
      store = store,
      payments = listOf(SalePaymentInput(PaymentMethod.CASH, 15_000L)),
      allowCredit = false,
      note = "Offline full stock sale",
    )
    advanceUntilIdle()
    assertEquals(1, stackA.sync.state.value.pendingCount)

    // Meanwhile Device B (online) sells 3 units, leaving only 2 units on server
    stackB.pos.addProductToCart(prod, stackB.inventory.state.value.balances.single(), qtyIncrementScaled = 30_000L)
    stackB.pos.completeSale(
      session = sessionB,
      store = store,
      payments = listOf(SalePaymentInput(PaymentMethod.CASH, 9_000L)),
      allowCredit = false,
      note = "Online sale on B",
    )
    advanceUntilIdle()
    assertEquals(20_000L, server.balanceScaled(branch.id, prod.id))

    // Device A reconnects -> connectivity observer triggers syncStoreNow -> server rejects with INSUFFICIENT_STOCK
    netA.setOnline(true)
    advanceUntilIdle()

    val conflictOp = stackA.sync.state.value.pendingOperations.single()
    assertEquals(SyncOperationStatus.CONFLICT, conflictOp.status)
    assertEquals(SyncConflictType.INSUFFICIENT_STOCK, conflictOp.conflictType)
    assertNotNull(conflictOp.conflictDetails)
    assertTrue(conflictOp.conflictDetails!!.canAutoAdjustToAvailable)
    val conflictLine = conflictOp.conflictDetails!!.affectedLines.single()
    assertEquals(50_000L, conflictLine.requestedScaled)
    assertEquals(20_000L, conflictLine.availableOnServerScaled)

    // Operator chooses "Adjust Qty & Retry" -> clamps qty to 2 units ($60.00), trims tender to $60.00, syncs cleanly
    stackA.sync.adjustConflictToAvailableStockAndRetry(sessionA, store, conflictOp.id)
    advanceUntilIdle()

    assertEquals(0, stackA.sync.state.value.totalQueuedCount)
    assertEquals(0L, server.balanceScaled(branch.id, prod.id))
    assertEquals(2, server.invoicesCount())
    val adjustedInv = server.latestInvoiceByActor(sessionA.user.uid)
    assertNotNull(adjustedInv)
    assertEquals(20_000L, adjustedInv.lineItems.single().qtyScaled)
    assertEquals(6_000L, adjustedInv.totalCents)
    assertEquals(6_000L, adjustedInv.paidCents)

    // Also verify manual discard removes an unrecoverable queued operation cleanly
    netA.setOnline(false)
    stackA.finance.recordExpense(
      session = sessionA,
      store = store,
      category = ExpenseCategory.OTHER,
      vendorName = "Courier",
      description = "Cancelled delivery",
      amountCents = 500L,
      paymentMethod = PaymentMethod.CASH,
      reference = "EXP-CANCEL",
    )
    advanceUntilIdle()
    val discardTarget = stackA.sync.state.value.pendingOperations.single()
    netA.setOnline(true)
    advanceUntilIdle()
    // Ensure we can enqueue again and explicitly test discard while offline
    netA.setOnline(false)
    stackA.finance.recordExpense(
      session = sessionA,
      store = store,
      category = ExpenseCategory.OTHER,
      vendorName = "Courier 2",
      description = "Draft expense",
      amountCents = 400L,
      paymentMethod = PaymentMethod.CASH,
      reference = "EXP-DRAFT",
    )
    advanceUntilIdle()
    val opToDiscard = stackA.sync.state.value.pendingOperations.single()
    stackA.sync.discardOperation(sessionA, store, opToDiscard.id)
    advanceUntilIdle()
    assertEquals(0, stackA.sync.state.value.totalQueuedCount)
  }

  @Test
  fun `cross-device synchronization converges identically across Android and Windows local caches`() = runTest(testDispatcher) {
    val server = CrossDeviceFakeServer()
    val prod = Product(
      id = "p_1",
      storeId = store.id,
      sku = "COF-100",
      name = "House Blend 1kg",
      barcode = "4006381333931",
      barcodeFormat = BarcodeFormat.EAN_13,
      unitPriceCents = 2_500L,
      costPriceCents = 1_000L,
    )
    val branch = Branch("br_1", store.id, "MAIN", "Main", "HQ", isDefault = true)
    server.seedProductAndStock(branch, prod, onHandScaled = 100_000L, unitCostCents = 1_000L) // 10 units

    val netA = TestNetworkMonitor(initialOnline = true)
    val netB = TestNetworkMonitor(initialOnline = true)
    val deviceA = createDeviceStack(server, netA, RecordingSyncScheduler())
    val deviceB = createDeviceStack(server, netB, RecordingSyncScheduler())

    deviceA.bindAll(sessionA, store, branch.id)
    deviceB.bindAll(sessionB, store, branch.id)
    advanceUntilIdle()

    // Device A goes offline and sells 4 units ($100 revenue, $40 COGS)
    netA.setOnline(false)
    deviceA.pos.addProductToCart(prod, deviceA.inventory.state.value.balances.single(), qtyIncrementScaled = 40_000L)
    deviceA.pos.completeSale(
      session = sessionA,
      store = store,
      payments = listOf(SalePaymentInput(PaymentMethod.CASH, 10_000L)),
      allowCredit = false,
      note = "Offline A",
    )
    advanceUntilIdle()

    // Device B (online) receives +5 units @ $12.00 AND records a $15.00 utility expense
    deviceB.inventory.receiveStock(
      session = sessionB,
      store = store,
      branchId = branch.id,
      productId = prod.id,
      qtyInput = "5",
      unitCostCents = 1_200L,
      reorderPointInput = "3",
      unitOfMeasure = UnitOfMeasure.UNIT,
      note = "Restock B",
    )
    deviceB.finance.recordExpense(
      session = sessionB,
      store = store,
      category = ExpenseCategory.UTILITIES,
      vendorName = "City Power",
      description = "Power",
      amountCents = 1_500L,
      paymentMethod = PaymentMethod.DIGITAL,
      reference = "ELEC-12",
    )
    advanceUntilIdle()

    // Device A reconnects, replays offline sale, pulls all snapshots; then Device B refreshes
    netA.setOnline(true)
    advanceUntilIdle()
    deviceB.sync.syncStoreNow(sessionB, store, ignoreBackoff = true)
    advanceUntilIdle()

    // Both devices must hold identical state and identical computed analytics!
    val stockA = deviceA.inventory.state.value.balances.single().onHandScaled
    val stockB = deviceB.inventory.state.value.balances.single().onHandScaled
    assertEquals(stockA, stockB)
    assertEquals(110_000L, stockA) // 10 + 5 - 4 = 11 units

    val dashA = deviceA.reports.state.value.dashboard
    val dashB = deviceB.reports.state.value.dashboard
    assertEquals(dashA.sales.invoiceCount, dashB.sales.invoiceCount)
    assertEquals(1, dashA.sales.invoiceCount)
    assertEquals(dashA.profitAndLoss.netRevenueCents, dashB.profitAndLoss.netRevenueCents)
    assertEquals(10_000L, dashA.profitAndLoss.netRevenueCents)
    assertEquals(dashA.profitAndLoss.operatingExpensesCents, dashB.profitAndLoss.operatingExpensesCents)
    assertEquals(1_500L, dashA.profitAndLoss.operatingExpensesCents)
    assertEquals(dashA.profitAndLoss.netProfitCents, dashB.profitAndLoss.netProfitCents)
    assertEquals(dashA.inventoryValuation.totalCostValuationCents, dashB.inventoryValuation.totalCostValuationCents)
  }

  private class TestNetworkMonitor(initialOnline: Boolean) : NetworkMonitor {
    private val _isOnline = MutableStateFlow(initialOnline)
    override val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()
    override fun checkIsOnlineNow(): Boolean = _isOnline.value
    fun setOnline(online: Boolean) {
      _isOnline.value = online
    }
  }

  private class RecordingSyncScheduler : SyncScheduler {
    val immediateSyncRequests = mutableListOf<String>()
    val periodicSyncRequests = mutableListOf<String>()
    override fun enqueueImmediateSync(storeId: String) {
      immediateSyncRequests += storeId
    }
    override fun schedulePeriodicSync(storeId: String) {
      periodicSyncRequests += storeId
    }
    override fun cancelSync(storeId: String) {}
  }

  private data class DeviceStack(
    val sync: ThsmsSyncCoordinator,
    val inventory: ThsmsInventoryCoordinator,
    val pos: ThsmsPosCoordinator,
    val finance: ThsmsFinanceCoordinator,
    val reports: ThsmsReportsCoordinator,
  ) {
    fun bindAll(session: AuthSession, store: Store, branchId: String) {
      sync.bindStore(session, store)
      inventory.bindStore(session, store)
      pos.bindStore(session, store, branchId)
      finance.bindStore(session, store, branchId)
      reports.bindStore(store)
    }
  }

  private fun createDeviceStack(
    server: CrossDeviceFakeServer,
    networkMonitor: NetworkMonitor,
    scheduler: SyncScheduler,
    nowProvider: () -> Long = { baseNow },
  ): DeviceStack {
    val dispatchers = AppDispatchers(testDispatcher, testDispatcher, testDispatcher)
    val core = ThsmsLocalDataSource(SqlDriverFactory.inMemory(), dispatchers)
    val invLocal = ThsmsInventoryLocalDataSource(core, dispatchers)
    val posLocal = ThsmsPosLocalDataSource(core, dispatchers)
    val finLocal = ThsmsFinanceLocalDataSource(core, dispatchers)
    val syncLocal = ThsmsSyncLocalDataSource(core, dispatchers)

    val catalogRepo = CatalogRepositoryImpl(server, server, core)
    val invRepo = InventoryRepositoryImpl(server, server, invLocal)
    val posRepo = PosRepositoryImpl(server, server, posLocal)
    val finRepo = FinanceRepositoryImpl(server, server, finLocal)
    val syncRepo = SyncRepositoryImpl(syncLocal)

    val sync = ThsmsSyncCoordinator(
      syncRepository = syncRepo,
      catalogRepository = catalogRepo,
      inventoryRepository = invRepo,
      posRepository = posRepo,
      financeRepository = finRepo,
      networkMonitor = networkMonitor,
      syncScheduler = scheduler,
      dispatchers = dispatchers,
      nowProvider = nowProvider,
    )
    val inventory = ThsmsInventoryCoordinator(invRepo, dispatchers, sync)
    val pos = ThsmsPosCoordinator(posRepo, dispatchers, sync)
    val finance = ThsmsFinanceCoordinator(finRepo, dispatchers, sync)
    val reports = ThsmsReportsCoordinator(catalogRepo, invRepo, posRepo, finRepo, dispatchers)
    return DeviceStack(sync, inventory, pos, finance, reports)
  }

  private inner class CrossDeviceFakeServer :
    CatalogGateway,
    InventoryReadGateway,
    PosReadGateway,
    FinanceReadGateway,
    CloudFunctionsGateway {

    private val mutex = Mutex()
    private val branches = linkedMapOf<String, Branch>()
    private val products = linkedMapOf<String, Product>()
    private val balances = linkedMapOf<String, InventoryBalance>()
    private val movements = mutableListOf<InventoryMovement>()
    private val invoicesById = linkedMapOf<String, SaleInvoice>()
    private val idempotencyResults = mutableMapOf<String, Any>()
    private val payments = mutableListOf<SalePaymentRecord>()
    private val customers = linkedMapOf<String, Customer>()
    private val expenses = mutableListOf<ExpenseRecord>()
    private val cashbook = mutableListOf<CashbookEntry>()

    var transientNetworkFailuresRemaining: Int = 0
    var timeoutAfterSaleCommit: Boolean = false
    var serverSaleExecutionCount: Int = 0
    private var seq = 1

    fun seedProductAndStock(branch: Branch, product: Product, onHandScaled: Long, unitCostCents: Long) {
      branches[branch.id] = branch
      products[product.id] = product
      val key = "${branch.id}__${product.id}"
      balances[key] = InventoryBalance(
        id = key,
        storeId = branch.storeId,
        branchId = branch.id,
        branchName = branch.name,
        productId = product.id,
        sku = product.sku,
        productName = product.name,
        unitOfMeasure = UnitOfMeasure.UNIT,
        onHandScaled = onHandScaled,
        weightedAvgCostCents = unitCostCents,
        valuationCents = (onHandScaled * unitCostCents) / 10_000L,
        currencyCode = "USD",
      )
    }

    fun balanceScaled(branchId: String, productId: String): Long =
      balances["${branchId}__$productId"]?.onHandScaled ?: 0L

    fun invoicesCount(): Int = invoicesById.size

    fun latestInvoiceByActor(uid: String): SaleInvoice? =
      invoicesById.values.lastOrNull { it.cashierUid == uid }

    private fun checkTransientFailure(): AppError.Network? {
      if (transientNetworkFailuresRemaining > 0) {
        transientNetworkFailuresRemaining -= 1
        return AppError.Network("Simulated socket timeout")
      }
      return null
    }

    override suspend fun fetchCatalogSnapshot(session: AuthSession, store: Store): AppResult<CatalogSyncSnapshot> =
      mutex.withLock {
        AppResult.Success(CatalogSyncSnapshot(products = products.values.toList()))
      }

    override suspend fun fetchInventorySnapshot(session: AuthSession, store: Store): AppResult<InventorySyncSnapshot> =
      mutex.withLock {
        AppResult.Success(
          InventorySyncSnapshot(
            branches = branches.values.toList(),
            balances = balances.values.toList(),
            movements = movements.toList(),
          )
        )
      }

    override suspend fun fetchPosSnapshot(session: AuthSession, store: Store): AppResult<PosSyncSnapshot> =
      mutex.withLock {
        AppResult.Success(
          PosSyncSnapshot(
            customers = customers.values.toList(),
            invoices = invoicesById.values.toList().reversed(),
            payments = payments.toList(),
          )
        )
      }

    override suspend fun fetchFinanceSnapshot(session: AuthSession, store: Store): AppResult<FinanceSyncSnapshot> =
      mutex.withLock {
        AppResult.Success(
          FinanceSyncSnapshot(
            expenses = expenses.toList(),
            cashbookEntries = cashbook.toList(),
          )
        )
      }

    override suspend fun createSale(session: AuthSession, store: Store, request: CreateSaleRequest): AppResult<SaleInvoice> =
      mutex.withLock {
        checkTransientFailure()?.let { return@withLock AppResult.Failure(it) }

        val existing = idempotencyResults["sale_${request.idempotencyKey}"] as? SaleInvoice
        if (existing != null) {
          return@withLock AppResult.Success(existing)
        }

        val branch = branches[request.branchId] ?: return@withLock AppResult.Failure(AppError.NotFound("Missing branch"))
        val updatedBalances = mutableMapOf<String, InventoryBalance>()
        val saleLines = mutableListOf<SaleLineItem>()

        for (line in request.lines) {
          val key = "${request.branchId}__${line.productId}"
          val bal = balances[key] ?: return@withLock AppResult.Failure(AppError.Validation("No balance for ${line.productId}"))
          if (bal.onHandScaled < line.qtyScaled) {
            return@withLock AppResult.Failure(
              AppError.Validation("Insufficient stock for ${bal.productName}: requested ${line.qtyScaled}, available ${bal.onHandScaled}")
            )
          }
          val nextOnHand = bal.onHandScaled - line.qtyScaled
          updatedBalances[key] = bal.copy(
            onHandScaled = nextOnHand,
            valuationCents = (nextOnHand * bal.weightedAvgCostCents) / 10_000L,
          )
          val lineSub = (line.qtyScaled * line.unitPriceCents) / 10_000L
          saleLines += SaleLineItem(
            productId = line.productId,
            sku = bal.sku,
            productName = bal.productName,
            unitOfMeasure = bal.unitOfMeasure,
            pricingTier = line.pricingTier,
            qtyScaled = line.qtyScaled,
            unitPriceCents = line.unitPriceCents,
            lineDiscountCents = line.lineDiscountCents,
            lineSubtotalCents = lineSub,
            lineTotalCents = lineSub - line.lineDiscountCents,
            unitCostCents = bal.weightedAvgCostCents,
          )
        }

        updatedBalances.forEach { (k, v) -> balances[k] = v }
        val total = saleLines.sumOf { it.lineTotalCents } - request.orderDiscountCents + request.taxCents
        val paid = request.payments.sumOf { it.amountCents }.coerceAtMost(total)
        val n = seq++.toLong()
        val inv = SaleInvoice(
          id = "inv_$n",
          storeId = store.id,
          branchId = branch.id,
          branchName = branch.name,
          branchCode = branch.code,
          invoiceNumber = "INV-${branch.code}-${n.toString().padStart(6, '0')}",
          sequenceNumber = n,
          customerId = request.customerId,
          pricingTier = request.pricingTier,
          lineItems = saleLines,
          subtotalCents = saleLines.sumOf { it.lineSubtotalCents },
          discountCents = request.orderDiscountCents,
          taxCents = request.taxCents,
          totalCents = total,
          paidCents = paid,
          dueCents = total - paid,
          currencyCode = store.currencyCode,
          paymentStatus = if (paid >= total) PaymentStatus.PAID else PaymentStatus.PARTIAL,
          payments = request.payments,
          cashierUid = session.user.uid,
          cashierEmail = session.user.email,
          idempotencyKey = request.idempotencyKey,
          createdAtEpochMs = baseNow,
          updatedAtEpochMs = baseNow,
        )
        invoicesById[inv.id] = inv
        idempotencyResults["sale_${request.idempotencyKey}"] = inv
        serverSaleExecutionCount += 1

        if (timeoutAfterSaleCommit) {
          return@withLock AppResult.Failure(AppError.Network("HTTP 504 timeout after server commit"))
        }
        AppResult.Success(inv)
      }

    override suspend fun receiveInventoryStock(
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
    ): AppResult<Pair<InventoryBalance, InventoryMovement>> = mutex.withLock {
      checkTransientFailure()?.let { return@withLock AppResult.Failure(it) }
      val key = "${branchId}__$productId"
      val bal = balances[key] ?: return@withLock AppResult.Failure(AppError.NotFound("Missing balance"))
      val nextOnHand = bal.onHandScaled + qtyScaled
      val totalValue = bal.valuationCents + (qtyScaled * unitCostCents) / 10_000L
      val nextWac = if (nextOnHand > 0L) (totalValue * 10_000L) / nextOnHand else bal.weightedAvgCostCents
      val nextBal = bal.copy(
        onHandScaled = nextOnHand,
        weightedAvgCostCents = nextWac,
        valuationCents = totalValue,
      )
      balances[key] = nextBal
      val mov = InventoryMovement(
        id = "mov_${seq++}",
        storeId = store.id,
        branchId = branchId,
        branchName = bal.branchName,
        productId = productId,
        sku = bal.sku,
        productName = bal.productName,
        unitOfMeasure = unitOfMeasure,
        type = MovementType.RECEIVING,
        deltaScaled = qtyScaled,
        balanceBeforeScaled = bal.onHandScaled,
        balanceAfterScaled = nextOnHand,
        unitCostCents = unitCostCents,
        wacBeforeCents = bal.weightedAvgCostCents,
        wacAfterCents = nextWac,
        totalValueDeltaCents = (qtyScaled * unitCostCents) / 10_000L,
        actorUid = session.user.uid,
        actorEmail = session.user.email,
        idempotencyKey = idempotencyKey,
        createdAtEpochMs = baseNow,
      )
      movements.add(0, mov)
      AppResult.Success(nextBal to mov)
    }

    override suspend fun recordExpense(
      session: AuthSession,
      store: Store,
      request: RecordExpenseRequest,
    ): AppResult<Pair<ExpenseRecord, CashbookEntry>> = mutex.withLock {
      checkTransientFailure()?.let { return@withLock AppResult.Failure(it) }
      @Suppress("UNCHECKED_CAST")
      val existing = idempotencyResults["exp_${request.idempotencyKey}"] as? Pair<ExpenseRecord, CashbookEntry>
      if (existing != null) return@withLock AppResult.Success(existing)

      val n = seq++
      val exp = ExpenseRecord(
        id = "exp_$n",
        storeId = store.id,
        branchId = request.branchId,
        branchName = "Main",
        expenseNumber = "EXP-MAIN-$n",
        category = request.category,
        vendorName = request.vendorName,
        description = request.description,
        amountCents = request.amountCents,
        paymentMethod = request.paymentMethod,
        reference = request.reference,
        currencyCode = store.currencyCode,
        actorUid = session.user.uid,
        actorEmail = session.user.email,
        idempotencyKey = request.idempotencyKey,
        createdAtEpochMs = baseNow,
      )
      val cb = CashbookEntry(
        id = "cb_$n",
        storeId = store.id,
        branchId = request.branchId,
        branchName = "Main",
        businessDate = "2026-12-10",
        entryType = CashbookEntryType.EXPENSE_OUT,
        direction = CashbookDirection.OUT,
        method = request.paymentMethod,
        amountCents = request.amountCents,
        referenceId = exp.id,
        referenceNumber = exp.expenseNumber,
        transactionReference = request.reference,
        counterpartyName = request.vendorName,
        note = request.description,
        createdAtEpochMs = baseNow,
      )
      expenses.add(0, exp)
      cashbook.add(0, cb)
      val pair = exp to cb
      idempotencyResults["exp_${request.idempotencyKey}"] = pair
      AppResult.Success(pair)
    }

    private fun unused() = AppResult.Failure(AppError.NotFound("Unused in test"))
    override suspend fun upsertCategory(session: AuthSession, store: Store, categoryId: String?, name: String, code: String, description: String) = unused()
    override suspend fun deleteCategory(session: AuthSession, store: Store, categoryId: String) = unused()
    override suspend fun upsertBrand(session: AuthSession, store: Store, brandId: String?, name: String, code: String) = unused()
    override suspend fun deleteBrand(session: AuthSession, store: Store, brandId: String) = unused()
    override suspend fun isBarcodeAvailable(session: AuthSession, storeId: String, barcode: String, excludingProductId: String?) = AppResult.Success(true)
    override suspend fun upsertProduct(session: AuthSession, store: Store, input: ProductUpsertInput, existingProduct: Product?) = unused()
    override suspend fun deleteProduct(session: AuthSession, store: Store, product: Product) = unused()
    override suspend fun fetchPriceHistory(session: AuthSession, store: Store, productId: String): AppResult<List<PriceHistoryEntry>> = AppResult.Success(emptyList())
    override suspend fun initializeStock(session: AuthSession, store: Store, product: Product, quantity: Int, reorderPoint: Int, location: String, note: String) = unused()
    override suspend fun allocateSku(session: AuthSession, storeId: String, storeCode: String, categoryCode: String?, brandCode: String?, productName: String) = unused()
    override suspend fun upsertProductWithBarcodeCheck(session: AuthSession, store: Store, input: ProductUpsertInput) = unused()
    override suspend fun lookupProductByBarcode(session: AuthSession, storeId: String, barcode: String) = AppResult.Success(null)
    override suspend fun importCatalogCsvBatch(session: AuthSession, store: Store, rows: List<ProductUpsertInput>) = unused()
    override suspend fun initializeProductStock(session: AuthSession, storeId: String, productId: String, quantity: Int, reorderPoint: Int, location: String, note: String) = unused()
    override suspend fun upsertBranch(session: AuthSession, store: Store, branchId: String?, code: String, name: String, address: String, isDefault: Boolean, isActive: Boolean) = unused()
    override suspend fun adjustInventoryStock(session: AuthSession, store: Store, branchId: String, productId: String, deltaScaled: Long, unitOfMeasure: UnitOfMeasure, reason: String, note: String, idempotencyKey: String) = unused()
    override suspend fun recordDamagedStock(session: AuthSession, store: Store, branchId: String, productId: String, qtyScaled: Long, deductFromOnHand: Boolean, unitOfMeasure: UnitOfMeasure, reason: String, note: String, idempotencyKey: String) = unused()
    override suspend fun submitStockCount(session: AuthSession, store: Store, branchId: String, productId: String, countedScaled: Long, unitOfMeasure: UnitOfMeasure, note: String, idempotencyKey: String) = unused()
    override suspend fun transferInventoryStock(session: AuthSession, store: Store, fromBranchId: String, toBranchId: String, productId: String, qtyScaled: Long, note: String, idempotencyKey: String) = unused()
    override suspend fun reconcileBranchInventory(session: AuthSession, store: Store, branchId: String) = unused()
    override suspend fun upsertCustomer(session: AuthSession, store: Store, customerId: String?, name: String, phone: String, email: String, address: String, defaultPricingTier: PricingTier, creditLimitCents: Long, notes: String, isActive: Boolean) = unused()
    override suspend fun recordCustomerPayment(session: AuthSession, store: Store, customerId: String, invoiceId: String?, amountCents: Long, method: PaymentMethod, reference: String, note: String, idempotencyKey: String, allocations: List<PaymentAllocationInput>) = unused()
    override suspend fun upsertSupplier(session: AuthSession, store: Store, supplierId: String?, name: String, contactName: String, phone: String, email: String, address: String, taxId: String, paymentTermsDays: Int, notes: String, isActive: Boolean) = unused()
    override suspend fun createPurchaseOrder(session: AuthSession, store: Store, request: CreatePurchaseOrderRequest) = unused()
    override suspend fun receivePurchaseOrder(session: AuthSession, store: Store, request: ReceivePurchaseOrderRequest) = unused()
    override suspend fun cancelPurchaseOrder(session: AuthSession, store: Store, purchaseOrderId: String, reason: String) = unused()
    override suspend fun createSupplierInvoice(session: AuthSession, store: Store, request: CreateSupplierInvoiceRequest) = unused()
    override suspend fun recordSupplierPayment(session: AuthSession, store: Store, request: RecordSupplierPaymentRequest) = unused()
    override suspend fun createSalesReturn(session: AuthSession, store: Store, request: CreateSalesReturnRequest) = unused()
    override suspend fun createPurchaseReturn(session: AuthSession, store: Store, request: CreatePurchaseReturnRequest) = unused()
    override suspend fun recordCashbookAdjustment(session: AuthSession, store: Store, request: RecordCashbookAdjustmentRequest) = unused()
    override suspend fun closeDailyRegister(session: AuthSession, store: Store, request: CloseDailyRegisterRequest) = unused()
  }
}
