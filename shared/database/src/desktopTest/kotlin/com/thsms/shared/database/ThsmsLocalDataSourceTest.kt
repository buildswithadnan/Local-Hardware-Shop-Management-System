package com.thsms.shared.database

import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.AuthUser
import com.thsms.shared.domain.model.EmployeeMembership
import com.thsms.shared.domain.model.EmployeeRole
import com.thsms.shared.domain.model.MembershipStatus
import com.thsms.shared.domain.model.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ThsmsLocalDataSourceTest {
  private val dispatchers = AppDispatchers(
    main = Dispatchers.Unconfined,
    io = Dispatchers.Unconfined,
    default = Dispatchers.Unconfined,
  )

  @Test
  fun `persists and clears session, stores, memberships, and environment`() = runTest {
    val dataSource = ThsmsLocalDataSource(SqlDriverFactory.inMemory(), dispatchers)

    dataSource.saveSelectedEnvironment(EnvironmentMode.STAGING, "proj-1", "db-1")
    assertEquals(EnvironmentMode.STAGING, dataSource.getSelectedEnvironment())

    val session = AuthSession(
      user = AuthUser(uid = "u1", email = "u1@thsms.dev", displayName = "User One"),
      idToken = "jwt_1",
      refreshToken = "ref_1",
      expiresAtEpochMs = 9_999_999_999_999L,
      environment = EnvironmentMode.STAGING,
      platformLabel = "Desktop",
    )
    dataSource.saveSession(session)
    val loaded = dataSource.getSession(EnvironmentMode.STAGING)
    assertNotNull(loaded)
    assertEquals("u1", loaded.user.uid)

    val store = Store(
      id = "store_1",
      name = "North Hub",
      code = "NORTH_01",
      currencyCode = "USD",
      timezone = "UTC",
      ownerUid = "u1",
      environment = EnvironmentMode.STAGING,
      memberUids = listOf("u1"),
    )
    dataSource.upsertStore(store)
    assertEquals(1, dataSource.observeStores().first().size)

    val member = EmployeeMembership(
      id = "u1",
      storeId = "store_1",
      userId = "u1",
      email = "u1@thsms.dev",
      displayName = "User One",
      role = EmployeeRole.OWNER,
      status = MembershipStatus.ACTIVE,
      invitedByUid = "u1",
      memberUids = listOf("u1"),
    )
    dataSource.upsertMembershipForTest(member)
    assertEquals(1, dataSource.observeMembers("store_1").first().size)

    dataSource.clearSessions()
    assertNull(dataSource.getSession(EnvironmentMode.STAGING))
  }

  @Test
  fun `persists and queries catalog categories, brands, products, barcode lookup, and price history`() = runTest {
    val dataSource = ThsmsLocalDataSource(SqlDriverFactory.inMemory(), dispatchers)
    val category = com.thsms.shared.domain.model.ProductCategory(
      id = "cat_1",
      storeId = "store_1",
      name = "Beverages",
      code = "BEV",
      description = "Coffee & Tea",
      memberUids = listOf("u1"),
    )
    val brand = com.thsms.shared.domain.model.Brand(
      id = "br_1",
      storeId = "store_1",
      name = "Acme",
      code = "ACME",
      memberUids = listOf("u1"),
    )
    val product = com.thsms.shared.domain.model.Product(
      id = "prod_1",
      storeId = "store_1",
      sku = "MAIN-BEV-001",
      name = "Cold Brew Bottle",
      categoryId = "cat_1",
      categoryName = "Beverages",
      brandId = "br_1",
      brandName = "Acme",
      barcode = "4006381333931",
      barcodeFormat = com.thsms.shared.domain.model.BarcodeFormat.EAN_13,
      unitPriceCents = 499L,
      costPriceCents = 210L,
      currencyCode = "USD",
      initialStockQty = 30,
      currentStockQty = 30,
      reorderPoint = 8,
      stockLocation = "Cooler 1",
      stockInitialized = true,
      memberUids = listOf("u1"),
    )
    val priceEntry = com.thsms.shared.domain.model.PriceHistoryEntry(
      id = "ph_1",
      storeId = "store_1",
      productId = "prod_1",
      sku = "MAIN-BEV-001",
      previousPriceCents = 0L,
      newPriceCents = 499L,
      previousCostCents = 0L,
      newCostCents = 210L,
      currencyCode = "USD",
      reason = "Initial catalog price",
      changedByUid = "u1",
      changedByEmail = "u1@thsms.dev",
      memberUids = listOf("u1"),
    )

    dataSource.upsertCategory(category)
    dataSource.upsertBrand(brand)
    dataSource.upsertProduct(product)
    dataSource.upsertPriceHistory(priceEntry)

    assertEquals(1, dataSource.observeCategories("store_1").first().size)
    assertEquals(1, dataSource.observeBrands("store_1").first().size)
    assertEquals("prod_1", dataSource.findProductByBarcode("store_1", "4006381333931")?.id)
    assertEquals("prod_1", dataSource.findProductBySku("store_1", "main-bev-001")?.id)
    assertEquals(1, dataSource.searchProducts("store_1", "Cold Brew", "cat_1", "br_1").size)
    assertEquals(1, dataSource.getPriceHistory("store_1", "prod_1").size)

    dataSource.clearCatalog()
    assertNull(dataSource.findProductByBarcode("store_1", "4006381333931"))
  }

  @Test
  fun `persists and queries branch inventory balances, immutable movements, counts, and transfers`() = runTest {
    val dataSource = ThsmsLocalDataSource(SqlDriverFactory.inMemory(), dispatchers)
    val invLocal = ThsmsInventoryLocalDataSource(dataSource, dispatchers)

    val branch = com.thsms.shared.domain.model.Branch(
      id = "br_1",
      storeId = "store_1",
      code = "MAIN",
      name = "Main Warehouse",
      address = "Dock 1",
      isDefault = true,
      isActive = true,
      memberUids = listOf("u1"),
    )
    val balance = com.thsms.shared.domain.model.InventoryBalance(
      id = "br_1__prod_1",
      storeId = "store_1",
      branchId = "br_1",
      branchName = "Main Warehouse",
      productId = "prod_1",
      sku = "MAIN-COF-001",
      productName = "Espresso Beans",
      unitOfMeasure = com.thsms.shared.domain.model.UnitOfMeasure.KG,
      onHandScaled = 25_000L,
      damagedScaled = 2_500L,
      reorderPointScaled = 30_000L,
      weightedAvgCostCents = 1200L,
      valuationCents = 3000L,
      currencyCode = "USD",
      isLowStock = true,
      version = 2L,
      lastMovementId = "mov_1",
      memberUids = listOf("u1"),
    )
    val movement = com.thsms.shared.domain.model.InventoryMovement(
      id = "mov_1",
      storeId = "store_1",
      branchId = "br_1",
      branchName = "Main Warehouse",
      productId = "prod_1",
      sku = "MAIN-COF-001",
      productName = "Espresso Beans",
      unitOfMeasure = com.thsms.shared.domain.model.UnitOfMeasure.KG,
      type = com.thsms.shared.domain.model.MovementType.RECEIVING,
      deltaScaled = 25_000L,
      balanceBeforeScaled = 0L,
      balanceAfterScaled = 25_000L,
      unitCostCents = 1200L,
      wacBeforeCents = 0L,
      wacAfterCents = 1200L,
      totalValueDeltaCents = 3000L,
      currencyCode = "USD",
      actorUid = "u1",
      actorEmail = "u1@thsms.dev",
      idempotencyKey = "idem_1",
      memberUids = listOf("u1"),
    )
    val count = com.thsms.shared.domain.model.StockCountRecord(
      id = "cnt_1",
      storeId = "store_1",
      branchId = "br_1",
      branchName = "Main Warehouse",
      productId = "prod_1",
      sku = "MAIN-COF-001",
      productName = "Espresso Beans",
      unitOfMeasure = com.thsms.shared.domain.model.UnitOfMeasure.KG,
      expectedScaled = 25_000L,
      countedScaled = 25_000L,
      varianceScaled = 0L,
      unitCostCents = 1200L,
      varianceValueCents = 0L,
      currencyCode = "USD",
      actorUid = "u1",
      actorEmail = "u1@thsms.dev",
      memberUids = listOf("u1"),
    )
    val transfer = com.thsms.shared.domain.model.StockTransferRecord(
      id = "trf_1",
      storeId = "store_1",
      fromBranchId = "br_1",
      fromBranchName = "Main Warehouse",
      toBranchId = "br_2",
      toBranchName = "Downtown",
      productId = "prod_1",
      sku = "MAIN-COF-001",
      productName = "Espresso Beans",
      unitOfMeasure = com.thsms.shared.domain.model.UnitOfMeasure.KG,
      qtyScaled = 5_000L,
      unitCostCents = 1200L,
      totalValueCents = 600L,
      currencyCode = "USD",
      actorUid = "u1",
      actorEmail = "u1@thsms.dev",
      memberUids = listOf("u1"),
    )

    invLocal.replaceInventorySnapshot(
      storeId = "store_1",
      snapshot = com.thsms.shared.domain.model.InventorySyncSnapshot(
        branches = listOf(branch),
        balances = listOf(balance),
        movements = listOf(movement),
        stockCounts = listOf(count),
        stockTransfers = listOf(transfer),
      ),
    )

    assertEquals(1, invLocal.observeBranches("store_1").first().size)
    assertEquals(25_000L, invLocal.observeBalances("store_1", "br_1").first().single().onHandScaled)
    assertEquals(1, invLocal.observeMovements("store_1", "br_1").first().size)
    assertEquals(1, invLocal.observeStockCounts("store_1", "br_1").first().size)
    assertEquals(1, invLocal.observeStockTransfers("store_1").first().size)

    invLocal.clearInventoryCache()
    assertEquals(0, invLocal.observeBalances("store_1", null).first().size)
  }

  @Test
  fun `persists and clears POS customers, invoices, payments, and customer ledger`() = runTest {
    val dataSource = ThsmsLocalDataSource(SqlDriverFactory.inMemory(), dispatchers)
    val posLocal = ThsmsPosLocalDataSource(dataSource, dispatchers)

    val cust = com.thsms.shared.domain.model.Customer(
      id = "cust_1",
      storeId = "store_1",
      name = "Wholesale Coffee Co",
      phone = "555-0101",
      email = "ap@coffee.test",
      defaultPricingTier = com.thsms.shared.domain.model.PricingTier.WHOLESALE,
      creditLimitCents = 100_000L,
      outstandingBalanceCents = 2_500L,
      totalSpentCents = 5_000L,
      memberUids = listOf("u1"),
    )
    val invoice = com.thsms.shared.domain.model.SaleInvoice(
      id = "inv_1",
      storeId = "store_1",
      branchId = "br_1",
      branchName = "Main Branch",
      branchCode = "MAIN",
      invoiceNumber = "INV-MAIN-000001",
      sequenceNumber = 1L,
      customerId = "cust_1",
      customerName = "Wholesale Coffee Co",
      customerPhone = "555-0101",
      pricingTier = com.thsms.shared.domain.model.PricingTier.WHOLESALE,
      lineItems = listOf(
        com.thsms.shared.domain.model.SaleLineItem(
          productId = "prod_1",
          sku = "COF-1",
          productName = "Beans",
          unitOfMeasure = com.thsms.shared.domain.model.UnitOfMeasure.KG,
          pricingTier = com.thsms.shared.domain.model.PricingTier.WHOLESALE,
          qtyScaled = 20_000L,
          unitPriceCents = 2_500L,
          lineDiscountCents = 0L,
          lineSubtotalCents = 5_000L,
          lineTotalCents = 5_000L,
        ),
      ),
      subtotalCents = 5_000L,
      totalCents = 5_000L,
      paidCents = 2_500L,
      dueCents = 2_500L,
      currencyCode = "USD",
      paymentStatus = com.thsms.shared.domain.model.PaymentStatus.PARTIAL,
      payments = listOf(com.thsms.shared.domain.model.SalePaymentInput(com.thsms.shared.domain.model.PaymentMethod.CASH, 2_500L)),
      cashierUid = "u1",
      cashierEmail = "u1@thsms.dev",
      idempotencyKey = "idem_sale_1",
      memberUids = listOf("u1"),
    )
    val pay = com.thsms.shared.domain.model.SalePaymentRecord(
      id = "pay_1",
      storeId = "store_1",
      invoiceId = "inv_1",
      invoiceNumber = "INV-MAIN-000001",
      customerId = "cust_1",
      customerName = "Wholesale Coffee Co",
      method = com.thsms.shared.domain.model.PaymentMethod.CASH,
      amountCents = 2_500L,
      actorUid = "u1",
      actorEmail = "u1@thsms.dev",
      memberUids = listOf("u1"),
    )
    val ledger = com.thsms.shared.domain.model.CustomerLedgerEntry(
      id = "led_1",
      storeId = "store_1",
      customerId = "cust_1",
      customerName = "Wholesale Coffee Co",
      invoiceId = "inv_1",
      invoiceNumber = "INV-MAIN-000001",
      entryType = "CREDIT_SALE",
      deltaCents = 2_500L,
      balanceAfterCents = 2_500L,
      paymentMethod = "CASH",
      note = "INV-MAIN-000001",
      actorUid = "u1",
      actorEmail = "u1@thsms.dev",
      memberUids = listOf("u1"),
    )

    posLocal.replacePosSnapshot(
      storeId = "store_1",
      snapshot = com.thsms.shared.domain.model.PosSyncSnapshot(
        customers = listOf(cust),
        invoices = listOf(invoice),
        payments = listOf(pay),
        ledgerEntries = listOf(ledger),
      ),
    )

    assertEquals(1, posLocal.observeCustomers("store_1").first().size)
    val loadedInv = posLocal.observeInvoices("store_1").first().single()
    assertEquals("INV-MAIN-000001", loadedInv.invoiceNumber)
    assertEquals(1, loadedInv.lineItems.size)
    assertEquals(1, posLocal.observePayments("store_1").first().size)
    assertEquals(1, posLocal.observeLedgerEntries("store_1").first().count { it.customerId == "cust_1" })

    posLocal.clearPosCache()
    assertEquals(0, posLocal.observeInvoices("store_1").first().size)
  }

  @Test
  fun `persists and clears Phase 5 suppliers, POs, invoices, returns, expenses, cashbook, and closings`() = runTest {
    val dataSource = ThsmsLocalDataSource(SqlDriverFactory.inMemory(), dispatchers)
    val financeLocal = ThsmsFinanceLocalDataSource(dataSource, dispatchers)

    val supplier = com.thsms.shared.domain.model.Supplier(
      id = "sup_1",
      storeId = "store_1",
      name = "Nordic Beans",
      payableBalanceCents = 5_000L,
      totalPurchasedCents = 12_000L,
      memberUids = listOf("u1"),
    )
    val po = com.thsms.shared.domain.model.PurchaseOrder(
      id = "po_1",
      storeId = "store_1",
      branchId = "br_1",
      branchName = "Main",
      branchCode = "MAIN",
      poNumber = "PO-MAIN-000001",
      sequenceNumber = 1L,
      supplierId = "sup_1",
      supplierName = "Nordic Beans",
      status = com.thsms.shared.domain.model.PurchaseOrderStatus.PARTIALLY_RECEIVED,
      lines = listOf(
        com.thsms.shared.domain.model.PurchaseOrderLine("prod_1", "COF-1", "Beans", com.thsms.shared.domain.model.UnitOfMeasure.KG, 10_000L, 4_000L, 0L, 1200L, 12_000L)
      ),
      subtotalCents = 12_000L,
      totalCents = 12_000L,
      receivedTotalCents = 4_800L,
      memberUids = listOf("u1"),
    )
    val bill = com.thsms.shared.domain.model.SupplierInvoice(
      id = "sbill_1",
      storeId = "store_1",
      branchId = "br_1",
      branchName = "Main",
      supplierId = "sup_1",
      supplierName = "Nordic Beans",
      purchaseOrderId = "po_1",
      poNumber = "PO-MAIN-000001",
      invoiceNumber = "BILL-MAIN-000001",
      subtotalCents = 5_000L,
      totalCents = 5_000L,
      dueCents = 5_000L,
      memberUids = listOf("u1"),
    )
    val sr = com.thsms.shared.domain.model.SalesReturnRecord(
      id = "sr_1",
      storeId = "store_1",
      branchId = "br_1",
      branchName = "Main",
      returnNumber = "SR-MAIN-000001",
      invoiceId = "inv_1",
      invoiceNumber = "INV-MAIN-000001",
      refundMethod = com.thsms.shared.domain.model.ReturnRefundMethod.CASH,
      lines = listOf(
        com.thsms.shared.domain.model.SalesReturnLine("prod_1", "COF-1", "Beans", com.thsms.shared.domain.model.UnitOfMeasure.KG, 1_000L, 2_500L, 2_500L, com.thsms.shared.domain.model.ReturnItemCondition.DAMAGED)
      ),
      totalRefundCents = 2_500L,
      reason = "Torn bag",
      memberUids = listOf("u1"),
    )
    val exp = com.thsms.shared.domain.model.ExpenseRecord(
      id = "exp_1",
      storeId = "store_1",
      branchId = "br_1",
      branchName = "Main",
      expenseNumber = "EXP-MAIN-000001",
      category = com.thsms.shared.domain.model.ExpenseCategory.UTILITIES,
      description = "Power bill",
      amountCents = 3_200L,
      paymentMethod = com.thsms.shared.domain.model.PaymentMethod.DIGITAL,
      reference = "WIRE-991",
      memberUids = listOf("u1"),
    )
    val cb = com.thsms.shared.domain.model.CashbookEntry(
      id = "cb_1",
      storeId = "store_1",
      branchId = "br_1",
      branchName = "Main",
      businessDate = "2026-12-10",
      entryType = com.thsms.shared.domain.model.CashbookEntryType.OPENING_FLOAT,
      direction = com.thsms.shared.domain.model.CashbookDirection.IN,
      method = com.thsms.shared.domain.model.PaymentMethod.CASH,
      amountCents = 10_000L,
      transactionReference = "FLOAT-AM",
      memberUids = listOf("u1"),
    )
    val closing = com.thsms.shared.domain.model.DailyClosingRecord(
      id = "close_1",
      storeId = "store_1",
      branchId = "br_1",
      branchName = "Main",
      branchCode = "MAIN",
      closingNumber = "CLOSE-MAIN-000001",
      businessDate = "2026-12-10",
      openingCashCents = 10_000L,
      expectedCashCents = 10_000L,
      countedCashCents = 10_000L,
      varianceCents = 0L,
      memberUids = listOf("u1"),
    )

    financeLocal.replaceFinanceSnapshot(
      storeId = "store_1",
      snapshot = com.thsms.shared.domain.model.FinanceSyncSnapshot(
        suppliers = listOf(supplier),
        purchaseOrders = listOf(po),
        supplierInvoices = listOf(bill),
        salesReturns = listOf(sr),
        expenses = listOf(exp),
        cashbookEntries = listOf(cb),
        dailyClosings = listOf(closing),
      ),
    )

    assertEquals(1, financeLocal.observeSuppliers("store_1").first().size)
    assertEquals("PO-MAIN-000001", financeLocal.observePurchaseOrders("store_1").first().single().poNumber)
    assertEquals("BILL-MAIN-000001", financeLocal.observeSupplierInvoices("store_1").first().single().invoiceNumber)
    assertEquals(
      com.thsms.shared.domain.model.ReturnItemCondition.DAMAGED,
      financeLocal.observeSalesReturns("store_1").first().single().lines.single().condition,
    )
    assertEquals(3_200L, financeLocal.observeExpenses("store_1").first().single().amountCents)
    assertEquals(10_000L, financeLocal.observeCashbookEntries("store_1").first().single().amountCents)
    assertEquals("CLOSE-MAIN-000001", financeLocal.observeDailyClosings("store_1").first().single().closingNumber)

    financeLocal.clearFinanceCache()
    assertEquals(0, financeLocal.observeSuppliers("store_1").first().size)
    assertEquals(0, financeLocal.observeCashbookEntries("store_1").first().size)
  }

  @Test
  fun `persists FIFO pending sync queue, backoff schedule, conflict details, and store checkpoints`() = runTest {
    val dataSource = ThsmsLocalDataSource(SqlDriverFactory.inMemory(), dispatchers)
    val syncLocal = ThsmsSyncLocalDataSource(dataSource, dispatchers)

    val op1 = com.thsms.shared.domain.model.PendingSyncOperation(
      id = "op_1",
      storeId = "store_1",
      branchId = "br_1",
      operationType = com.thsms.shared.domain.model.SyncOperationType.CREATE_SALE,
      idempotencyKey = "idem_sale_1",
      payloadJson = """{"branchId":"br_1"}""",
      summaryTitle = "POS Sale (1 item)",
      summarySubtitle = "Walk-in • $10.00",
      status = com.thsms.shared.domain.model.SyncOperationStatus.PENDING,
      attemptCount = 0,
      nextRetryAtEpochMs = 0L,
      createdAtEpochMs = 1_000L,
      updatedAtEpochMs = 1_000L,
    )
    val op2 = com.thsms.shared.domain.model.PendingSyncOperation(
      id = "op_2",
      storeId = "store_1",
      branchId = "br_1",
      operationType = com.thsms.shared.domain.model.SyncOperationType.RECORD_EXPENSE,
      idempotencyKey = "idem_exp_2",
      payloadJson = """{"branchId":"br_1"}""",
      summaryTitle = "Operating Expense",
      summarySubtitle = "$5.00 • Cash",
      status = com.thsms.shared.domain.model.SyncOperationStatus.PENDING,
      attemptCount = 1,
      nextRetryAtEpochMs = 10_000L,
      createdAtEpochMs = 2_000L,
      updatedAtEpochMs = 2_000L,
    )

    // Enqueue out of chronological order and verify FIFO by created_at_ms
    syncLocal.enqueueOperation(op2)
    syncLocal.enqueueOperation(op1)
    val all = syncLocal.listPendingOperations("store_1")
    assertEquals(listOf("op_1", "op_2"), all.map { it.id })

    // At t=5000, only op_1 is due; op_2 has nextRetryAtEpochMs=10_000
    assertEquals(listOf("op_1"), syncLocal.listDueOperations("store_1", 5_000L).map { it.id })
    assertEquals(listOf("op_1", "op_2"), syncLocal.listDueOperations("store_1", 10_000L).map { it.id })

    // Persist structured stock conflict details
    val conflict = com.thsms.shared.domain.model.SyncConflictDetails(
      conflictType = com.thsms.shared.domain.model.SyncConflictType.INSUFFICIENT_STOCK,
      serverMessage = "Insufficient stock on server",
      branchId = "br_1",
      affectedLines = listOf(
        com.thsms.shared.domain.model.StockConflictLine(
          productId = "prod_1",
          sku = "COF-1",
          productName = "Beans",
          unitOfMeasure = com.thsms.shared.domain.model.UnitOfMeasure.UNIT,
          requestedScaled = 50_000L,
          availableOnServerScaled = 20_000L,
        )
      ),
      canAutoAdjustToAvailable = true,
    )
    syncLocal.updateOperationState(
      id = "op_1",
      status = com.thsms.shared.domain.model.SyncOperationStatus.CONFLICT,
      attemptCount = 1,
      nextRetryAtEpochMs = Long.MAX_VALUE,
      conflictDetails = conflict,
      lastError = "Insufficient stock",
      updatedAtEpochMs = 5_500L,
    )

    val loadedConflict = syncLocal.listPendingOperations("store_1").first { it.id == "op_1" }
    assertEquals(com.thsms.shared.domain.model.SyncOperationStatus.CONFLICT, loadedConflict.status)
    assertEquals(com.thsms.shared.domain.model.SyncConflictType.INSUFFICIENT_STOCK, loadedConflict.conflictType)
    assertEquals(20_000L, loadedConflict.conflictDetails?.affectedLines?.single()?.availableOnServerScaled)

    // Payload adjustment resets conflict & schedules immediate retry
    syncLocal.updateOperationPayloadAndRetry(
      id = "op_1",
      newIdempotencyKey = "idem_sale_1_adj",
      newPayloadJson = """{"branchId":"br_1","qty":2}""",
      newSummarySubtitle = "Adjusted • $4.00",
      updatedAtEpochMs = 6_000L,
    )
    val retried = syncLocal.listPendingOperations("store_1").first { it.id == "op_1" }
    assertEquals(com.thsms.shared.domain.model.SyncOperationStatus.PENDING, retried.status)
    assertEquals("idem_sale_1_adj", retried.idempotencyKey)
    assertEquals(0, retried.attemptCount)

    // Remove by idempotency key
    syncLocal.removeOperationByIdempotencyKey("idem_sale_1_adj")
    assertEquals(listOf("op_2"), syncLocal.listPendingOperations("store_1").map { it.id })

    // Checkpoint upsert & observation
    syncLocal.upsertCheckpoint(
      com.thsms.shared.domain.model.SyncCheckpoint(
        storeId = "store_1",
        deviceId = "dev_a",
        lastPullAtEpochMs = 7_000L,
        lastPushAtEpochMs = 6_500L,
        lastSyncStatus = "PENDING",
        lastSyncMessage = "1 item waiting",
        pendingCount = 1,
        conflictCount = 0,
      )
    )
    val cp = syncLocal.observeSyncCheckpoint("store_1").first()
    assertNotNull(cp)
    assertEquals("dev_a", cp.deviceId)
    assertEquals(1, cp.pendingCount)

    syncLocal.clearAllSyncState()
    assertEquals(0, syncLocal.listPendingOperations("store_1").size)
    assertNull(syncLocal.getCheckpoint("store_1"))
  }

  private suspend fun ThsmsLocalDataSource.upsertMembershipForTest(member: EmployeeMembership) {
    upsertMember(member)
  }
}
