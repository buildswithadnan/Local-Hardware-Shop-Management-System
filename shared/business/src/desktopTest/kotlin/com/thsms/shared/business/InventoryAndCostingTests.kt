package com.thsms.shared.business

import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.data.repository.InventoryRepositoryImpl
import com.thsms.shared.database.SqlDriverFactory
import com.thsms.shared.database.ThsmsInventoryLocalDataSource
import com.thsms.shared.database.ThsmsLocalDataSource
import com.thsms.shared.domain.gateway.CloudFunctionsGateway
import com.thsms.shared.domain.gateway.InventoryReadGateway
import com.thsms.shared.domain.model.AppDestination
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.AuthUser
import com.thsms.shared.domain.model.Branch
import com.thsms.shared.domain.model.CashbookEntry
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
import com.thsms.shared.domain.model.EmployeeRole
import com.thsms.shared.domain.model.ExpenseRecord
import com.thsms.shared.domain.model.InventoryBalance
import com.thsms.shared.domain.model.InventoryMovement
import com.thsms.shared.domain.model.InventorySyncSnapshot
import com.thsms.shared.domain.model.MovementType
import com.thsms.shared.domain.model.PaymentAllocationInput
import com.thsms.shared.domain.model.PaymentMethod
import com.thsms.shared.domain.model.PricingTier
import com.thsms.shared.domain.model.Product
import com.thsms.shared.domain.model.ProductUpsertInput
import com.thsms.shared.domain.model.PurchaseOrder
import com.thsms.shared.domain.model.PurchaseReturnRecord
import com.thsms.shared.domain.model.ReceivePurchaseOrderRequest
import com.thsms.shared.domain.model.ReconciliationMismatch
import com.thsms.shared.domain.model.ReconciliationReport
import com.thsms.shared.domain.model.RecordCashbookAdjustmentRequest
import com.thsms.shared.domain.model.RecordExpenseRequest
import com.thsms.shared.domain.model.RecordSupplierPaymentRequest
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.SalesReturnRecord
import com.thsms.shared.domain.model.StockCountRecord
import com.thsms.shared.domain.model.StockInitializationRecord
import com.thsms.shared.domain.model.StockTransferRecord
import com.thsms.shared.domain.model.Store
import com.thsms.shared.domain.model.Supplier
import com.thsms.shared.domain.model.SupplierInvoice
import com.thsms.shared.domain.model.SupplierLedgerEntry
import com.thsms.shared.domain.model.SupplierPaymentRecord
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class InventoryAndCostingTests {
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
  fun `fixed point parsing, formatting, WAC, and valuation preserve exact 4-decimal math`() {
    assertEquals(25_000L, QuantityFixedPoint.parsePositiveToScaled("2.5", allowDecimal = true))
    assertEquals(1_250L, QuantityFixedPoint.parsePositiveToScaled("0.125", allowDecimal = true))
    assertEquals(null, QuantityFixedPoint.parsePositiveToScaled("2.5", allowDecimal = false))
    assertEquals(30_000L, QuantityFixedPoint.parsePositiveToScaled("3", allowDecimal = false))
    assertEquals(null, QuantityFixedPoint.parsePositiveToScaled("1.12345", allowDecimal = true))
    assertEquals(-15_000L, QuantityFixedPoint.parseSignedToScaled("-1.5", allowDecimal = true))

    assertEquals("2.5 KG", QuantityFixedPoint.formatScaled(25_000L, UnitOfMeasure.KG, includeUom = true))
    assertEquals("3 UNIT", QuantityFixedPoint.formatScaled(30_000L, UnitOfMeasure.UNIT, includeUom = true))
    assertEquals("-1.5 KG", QuantityFixedPoint.formatScaled(-15_000L, UnitOfMeasure.KG, includeUom = true))

    // 2.5 KG @ $10.00 (1000 cents) + 1.5 KG @ $14.00 (1400 cents) => 4.0 KG @ $11.50 (1150 cents)
    val wac = QuantityFixedPoint.computeWeightedAverageCostCents(
      oldQtyScaled = 25_000L,
      oldWacCents = 1000L,
      addedQtyScaled = 15_000L,
      addedUnitCostCents = 1400L,
    )
    assertEquals(1150L, wac)
    assertEquals(4600L, QuantityFixedPoint.computeValuationCents(40_000L, wac))
  }

  @Test
  fun `role navigation exposes Inventory to all roles and restricts mutations to inventory managers`() {
    assertTrue(AppDestination.INVENTORY in RoleNavigationResolver.resolve(EmployeeRole.OWNER).allowedDestinations)
    assertTrue(RoleNavigationResolver.resolve(EmployeeRole.OWNER).canManageInventory)
    assertTrue(RoleNavigationResolver.resolve(EmployeeRole.INVENTORY_CLERK).canManageInventory)
    assertTrue(AppDestination.INVENTORY in RoleNavigationResolver.resolve(EmployeeRole.CASHIER).allowedDestinations)
    assertFalse(RoleNavigationResolver.resolve(EmployeeRole.CASHIER).canManageInventory)
    assertFalse(RoleNavigationResolver.resolve(EmployeeRole.VIEWER).canManageInventory)
  }

  @Test
  fun `concurrent transactions, idempotency, transfers, counts, and reconciliation stay balanced`() = runTest(testDispatcher) {
    val dispatchers = AppDispatchers(testDispatcher, testDispatcher, testDispatcher)
    val coreLocal = ThsmsLocalDataSource(SqlDriverFactory.inMemory(), dispatchers)
    val invLocal = ThsmsInventoryLocalDataSource(coreLocal, dispatchers)
    val backend = TransactionalInMemoryInventoryBackend()
    val repo = InventoryRepositoryImpl(
      inventoryReadGateway = backend,
      cloudFunctionsGateway = backend,
      localDataSource = invLocal,
    )
    val coordinator = ThsmsInventoryCoordinator(repo, dispatchers)

    val session = AuthSession(
      user = AuthUser("u1", "clerk@thsms.dev", "Inventory Clerk"),
      idToken = "jwt_1",
      refreshToken = "ref_1",
      expiresAtEpochMs = Long.MAX_VALUE,
      environment = EnvironmentMode.DEV,
      platformLabel = "Desktop",
    )
    val store = Store("store_1", "Hub Store", "HUB", "USD", "UTC", "u1", EnvironmentMode.DEV, initialized = true, memberUids = listOf("u1"))

    val mainBranch = assertIs<AppResult.Success<Branch>>(
      repo.upsertBranch(session, store, null, "MAIN", "Main Warehouse", "Dock 1", isDefault = true, isActive = true),
    ).value
    val retailBranch = assertIs<AppResult.Success<Branch>>(
      repo.upsertBranch(session, store, null, "RETAIL", "Downtown Retail", "Floor 1", isDefault = false, isActive = true),
    ).value

    // 8 concurrent fractional stock receipts of 0.375 KG each => total 3.0000 KG (30_000 scaled)
    val receipts = (1..8).map { idx ->
      async {
        repo.receiveStock(
          session = session,
          store = store,
          branchId = mainBranch.id,
          productId = "prod_coffee",
          qtyScaled = 3_750L,
          unitCostCents = if (idx <= 4) 1000L else 1200L,
          reorderPointScaled = 10_000L,
          unitOfMeasure = UnitOfMeasure.KG,
          note = "Batch $idx",
          idempotencyKey = "idem_$idx",
        )
      }
    }.awaitAll()
    assertTrue(receipts.all { it is AppResult.Success })

    // Duplicate idempotency key does NOT double-credit stock
    val replay = repo.receiveStock(
      session = session,
      store = store,
      branchId = mainBranch.id,
      productId = "prod_coffee",
      qtyScaled = 3_750L,
      unitCostCents = 1000L,
      reorderPointScaled = 10_000L,
      unitOfMeasure = UnitOfMeasure.KG,
      note = "Batch 1 replay",
      idempotencyKey = "idem_1",
    )
    assertIs<AppResult.Success<*>>(replay)

    // Inter-branch transfer of 1.25 KG from MAIN to RETAIL
    val transferRes = assertIs<AppResult.Success<Triple<StockTransferRecord, InventoryBalance, InventoryBalance>>>(
      repo.transferStock(
        session = session,
        store = store,
        fromBranchId = mainBranch.id,
        toBranchId = retailBranch.id,
        productId = "prod_coffee",
        qtyScaled = 12_500L,
        note = "Daily replenishment",
        idempotencyKey = "trf_1",
      ),
    ).value
    assertEquals(17_500L, transferRes.second.onHandScaled) // 3.0 - 1.25 = 1.75 KG
    assertEquals(12_500L, transferRes.third.onHandScaled) // 1.25 KG

    // Record 0.5 KG damaged in MAIN (remaining sellable: 1.25 KG)
    val dmg = assertIs<AppResult.Success<Pair<InventoryBalance, InventoryMovement>>>(
      repo.recordDamagedStock(
        session = session,
        store = store,
        branchId = mainBranch.id,
        productId = "prod_coffee",
        qtyScaled = 5_000L,
        deductFromOnHand = true,
        unitOfMeasure = UnitOfMeasure.KG,
        reason = "Moisture damage",
        note = "Shelf B",
        idempotencyKey = "dmg_1",
      ),
    ).value
    assertEquals(12_500L, dmg.first.onHandScaled)
    assertEquals(5_000L, dmg.first.damagedScaled)

    // Physical stock count in MAIN: expected 1.25 KG, counted 0.80 KG -> variance -0.45 KG, triggers low stock (< 1.0 KG reorder)
    val countRes = assertIs<AppResult.Success<Triple<InventoryBalance, StockCountRecord, InventoryMovement?>>>(
      repo.submitStockCount(
        session = session,
        store = store,
        branchId = mainBranch.id,
        productId = "prod_coffee",
        countedScaled = 8_000L,
        unitOfMeasure = UnitOfMeasure.KG,
        note = "Cycle count",
        idempotencyKey = "cnt_1",
      ),
    ).value
    assertEquals(-4_500L, countRes.second.varianceScaled)
    assertTrue(countRes.first.isLowStock)

    // Reconcile both branches cleanly
    val recMain = assertIs<AppResult.Success<ReconciliationReport>>(
      repo.reconcileBranchInventory(session, store, mainBranch.id),
    ).value
    val recRetail = assertIs<AppResult.Success<ReconciliationReport>>(
      repo.reconcileBranchInventory(session, store, retailBranch.id),
    ).value
    assertTrue(recMain.isClean)
    assertTrue(recRetail.isClean)

    // Coordinator reflects branch selection, low-stock count, and valuation
    coordinator.bindStore(session, store)
    advanceUntilIdle()
    coordinator.selectBranch(mainBranch.id, store.currencyCode)
    assertEquals(1, coordinator.state.value.valuationSummary.lowStockCount)
    assertEquals(8_000L, coordinator.state.value.filteredBalances.single().onHandScaled)

    // Tamper balance directly in backend and verify reconciliation flags discrepancy
    backend.tamperBalance(mainBranch.id, "prod_coffee", newOnHandScaled = 99_999L)
    val recTampered = assertIs<AppResult.Success<ReconciliationReport>>(
      repo.reconcileBranchInventory(session, store, mainBranch.id),
    ).value
    assertFalse(recTampered.isClean)
    assertEquals(1, recTampered.discrepancies.size)
    assertEquals(8_000L, recTampered.discrepancies.single().ledgerSumScaled)
  }

  private class TransactionalInMemoryInventoryBackend : InventoryReadGateway, CloudFunctionsGateway {
    private val mutex = Mutex()
    private val branches = linkedMapOf<String, Branch>()
    private val balances = linkedMapOf<String, InventoryBalance>()
    private val movements = mutableListOf<InventoryMovement>()
    private val counts = mutableListOf<StockCountRecord>()
    private val transfers = mutableListOf<StockTransferRecord>()
    private val reconciliations = mutableListOf<ReconciliationReport>()
    private val seenKeys = mutableSetOf<String>()
    private var seq = 1

    fun tamperBalance(branchId: String, productId: String, newOnHandScaled: Long) {
      val key = "${branchId}__$productId"
      val bal = balances[key] ?: return
      balances[key] = bal.copy(onHandScaled = newOnHandScaled)
    }

    override suspend fun fetchInventorySnapshot(session: AuthSession, store: Store): AppResult<InventorySyncSnapshot> =
      mutex.withLock {
        AppResult.Success(
          InventorySyncSnapshot(
            branches = branches.values.toList(),
            balances = balances.values.toList(),
            movements = movements.reversed(),
            stockCounts = counts.reversed(),
            stockTransfers = transfers.reversed(),
            reconciliations = reconciliations.reversed(),
          ),
        )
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
    ): AppResult<Branch> = mutex.withLock {
      val id = branchId ?: "br_${seq++}"
      val branch = Branch(id, store.id, code, name, address, isDefault, isActive, store.memberUids)
      branches[id] = branch
      AppResult.Success(branch)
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
      val key = "${branchId}__$productId"
      if (!seenKeys.add("rcv:$idempotencyKey")) {
        val existingBal = balances[key]!!
        val existingMov = movements.last { it.idempotencyKey == idempotencyKey }
        return@withLock AppResult.Success(existingBal to existingMov)
      }
      val branch = branches[branchId] ?: return@withLock AppResult.Failure(AppError.NotFound("Branch missing"))
      val cur = balances[key]
      val oldQty = cur?.onHandScaled ?: 0L
      val oldWac = cur?.weightedAvgCostCents ?: 0L
      val newQty = oldQty + qtyScaled
      val newWac = QuantityFixedPoint.computeWeightedAverageCostCents(oldQty, oldWac, qtyScaled, unitCostCents)
      val reorder = reorderPointScaled ?: cur?.reorderPointScaled ?: 0L
      val movId = "mov_${seq++}"
      val newBal = InventoryBalance(
        id = key,
        storeId = store.id,
        branchId = branchId,
        branchName = branch.name,
        productId = productId,
        sku = "SKU-${productId.uppercase()}",
        productName = productId,
        unitOfMeasure = unitOfMeasure,
        onHandScaled = newQty,
        damagedScaled = cur?.damagedScaled ?: 0L,
        reorderPointScaled = reorder,
        weightedAvgCostCents = newWac,
        valuationCents = QuantityFixedPoint.computeValuationCents(newQty, newWac),
        currencyCode = store.currencyCode,
        isLowStock = reorder > 0L && newQty <= reorder,
        version = (cur?.version ?: 0L) + 1L,
        lastMovementId = movId,
      )
      val mov = InventoryMovement(
        id = movId,
        storeId = store.id,
        branchId = branchId,
        branchName = branch.name,
        productId = productId,
        sku = newBal.sku,
        productName = newBal.productName,
        unitOfMeasure = unitOfMeasure,
        type = if (cur == null) MovementType.OPENING else MovementType.RECEIVING,
        deltaScaled = qtyScaled,
        balanceBeforeScaled = oldQty,
        balanceAfterScaled = newQty,
        unitCostCents = unitCostCents,
        wacBeforeCents = oldWac,
        wacAfterCents = newWac,
        totalValueDeltaCents = QuantityFixedPoint.computeValuationCents(qtyScaled, unitCostCents),
        currencyCode = store.currencyCode,
        reason = "Stock receipt",
        note = note,
        actorUid = session.user.uid,
        actorEmail = session.user.email,
        idempotencyKey = idempotencyKey,
      )
      balances[key] = newBal
      movements.add(mov)
      AppResult.Success(newBal to mov)
    }

    override suspend fun adjustInventoryStock(
      session: AuthSession,
      store: Store,
      branchId: String,
      productId: String,
      deltaScaled: Long,
      unitOfMeasure: UnitOfMeasure,
      reason: String,
      note: String,
      idempotencyKey: String,
    ): AppResult<Pair<InventoryBalance, InventoryMovement>> = AppResult.Failure(AppError.Validation("Unused"))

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
    ): AppResult<Pair<InventoryBalance, InventoryMovement>> = mutex.withLock {
      val key = "${branchId}__$productId"
      val cur = balances[key] ?: return@withLock AppResult.Failure(AppError.NotFound("Missing balance"))
      val delta = if (deductFromOnHand) -qtyScaled else 0L
      val newOnHand = cur.onHandScaled + delta
      if (newOnHand < 0L) return@withLock AppResult.Failure(AppError.Validation("Insufficient stock"))
      val movId = "mov_${seq++}"
      val newBal = cur.copy(
        onHandScaled = newOnHand,
        damagedScaled = cur.damagedScaled + qtyScaled,
        valuationCents = QuantityFixedPoint.computeValuationCents(newOnHand, cur.weightedAvgCostCents),
        isLowStock = cur.reorderPointScaled > 0L && newOnHand <= cur.reorderPointScaled,
        version = cur.version + 1L,
        lastMovementId = movId,
      )
      val mov = InventoryMovement(
        id = movId,
        storeId = store.id,
        branchId = branchId,
        branchName = cur.branchName,
        productId = productId,
        sku = cur.sku,
        productName = cur.productName,
        unitOfMeasure = cur.unitOfMeasure,
        type = MovementType.DAMAGED,
        deltaScaled = delta,
        balanceBeforeScaled = cur.onHandScaled,
        balanceAfterScaled = newOnHand,
        unitCostCents = cur.weightedAvgCostCents,
        wacBeforeCents = cur.weightedAvgCostCents,
        wacAfterCents = cur.weightedAvgCostCents,
        totalValueDeltaCents = QuantityFixedPoint.computeValuationCents(delta, cur.weightedAvgCostCents),
        currencyCode = cur.currencyCode,
        reason = reason,
        note = note,
        actorUid = session.user.uid,
        actorEmail = session.user.email,
        idempotencyKey = idempotencyKey,
      )
      balances[key] = newBal
      movements.add(mov)
      AppResult.Success(newBal to mov)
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
    ): AppResult<Triple<InventoryBalance, StockCountRecord, InventoryMovement?>> = mutex.withLock {
      val key = "${branchId}__$productId"
      val cur = balances[key] ?: return@withLock AppResult.Failure(AppError.NotFound("Missing balance"))
      val variance = countedScaled - cur.onHandScaled
      val movId = if (variance != 0L) "mov_${seq++}" else ""
      val mov = if (variance != 0L) {
        InventoryMovement(
          id = movId,
          storeId = store.id,
          branchId = branchId,
          branchName = cur.branchName,
          productId = productId,
          sku = cur.sku,
          productName = cur.productName,
          unitOfMeasure = cur.unitOfMeasure,
          type = MovementType.COUNT_VARIANCE,
          deltaScaled = variance,
          balanceBeforeScaled = cur.onHandScaled,
          balanceAfterScaled = countedScaled,
          unitCostCents = cur.weightedAvgCostCents,
          wacBeforeCents = cur.weightedAvgCostCents,
          wacAfterCents = cur.weightedAvgCostCents,
          totalValueDeltaCents = QuantityFixedPoint.computeValuationCents(variance, cur.weightedAvgCostCents),
          currencyCode = cur.currencyCode,
          reason = "Physical stock count",
          note = note,
          actorUid = session.user.uid,
          actorEmail = session.user.email,
          idempotencyKey = idempotencyKey,
        )
      } else {
        null
      }
      val newBal = cur.copy(
        onHandScaled = countedScaled,
        valuationCents = QuantityFixedPoint.computeValuationCents(countedScaled, cur.weightedAvgCostCents),
        isLowStock = cur.reorderPointScaled > 0L && countedScaled <= cur.reorderPointScaled,
        version = cur.version + 1L,
        lastMovementId = movId.ifBlank { cur.lastMovementId },
      )
      val countRec = StockCountRecord(
        id = "cnt_${seq++}",
        storeId = store.id,
        branchId = branchId,
        branchName = cur.branchName,
        productId = productId,
        sku = cur.sku,
        productName = cur.productName,
        unitOfMeasure = cur.unitOfMeasure,
        expectedScaled = cur.onHandScaled,
        countedScaled = countedScaled,
        varianceScaled = variance,
        unitCostCents = cur.weightedAvgCostCents,
        varianceValueCents = QuantityFixedPoint.computeValuationCents(variance, cur.weightedAvgCostCents),
        currencyCode = cur.currencyCode,
        note = note,
        movementId = movId,
        actorUid = session.user.uid,
        actorEmail = session.user.email,
      )
      balances[key] = newBal
      counts.add(countRec)
      if (mov != null) movements.add(mov)
      AppResult.Success(Triple(newBal, countRec, mov))
    }

    override suspend fun transferInventoryStock(
      session: AuthSession,
      store: Store,
      fromBranchId: String,
      toBranchId: String,
      productId: String,
      qtyScaled: Long,
      note: String,
      idempotencyKey: String,
    ): AppResult<Triple<StockTransferRecord, InventoryBalance, InventoryBalance>> = mutex.withLock {
      val srcKey = "${fromBranchId}__$productId"
      val dstKey = "${toBranchId}__$productId"
      val src = balances[srcKey] ?: return@withLock AppResult.Failure(AppError.NotFound("Source empty"))
      val dstBranch = branches[toBranchId] ?: return@withLock AppResult.Failure(AppError.NotFound("Dest branch missing"))
      if (src.onHandScaled < qtyScaled) return@withLock AppResult.Failure(AppError.Validation("Insufficient stock"))
      val dst = balances[dstKey]
      val dstOldQty = dst?.onHandScaled ?: 0L
      val dstNewQty = dstOldQty + qtyScaled
      val dstNewWac = QuantityFixedPoint.computeWeightedAverageCostCents(dstOldQty, dst?.weightedAvgCostCents ?: 0L, qtyScaled, src.weightedAvgCostCents)

      val outMovId = "mov_${seq++}"
      val inMovId = "mov_${seq++}"
      val newSrc = src.copy(
        onHandScaled = src.onHandScaled - qtyScaled,
        valuationCents = QuantityFixedPoint.computeValuationCents(src.onHandScaled - qtyScaled, src.weightedAvgCostCents),
        lastMovementId = outMovId,
      )
      val newDst = InventoryBalance(
        id = dstKey,
        storeId = store.id,
        branchId = toBranchId,
        branchName = dstBranch.name,
        productId = productId,
        sku = src.sku,
        productName = src.productName,
        unitOfMeasure = src.unitOfMeasure,
        onHandScaled = dstNewQty,
        reorderPointScaled = dst?.reorderPointScaled ?: src.reorderPointScaled,
        weightedAvgCostCents = dstNewWac,
        valuationCents = QuantityFixedPoint.computeValuationCents(dstNewQty, dstNewWac),
        currencyCode = src.currencyCode,
        isLowStock = false,
        version = (dst?.version ?: 0L) + 1L,
        lastMovementId = inMovId,
      )
      val trf = StockTransferRecord(
        id = "trf_${seq++}",
        storeId = store.id,
        fromBranchId = fromBranchId,
        fromBranchName = src.branchName,
        toBranchId = toBranchId,
        toBranchName = dstBranch.name,
        productId = productId,
        sku = src.sku,
        productName = src.productName,
        unitOfMeasure = src.unitOfMeasure,
        qtyScaled = qtyScaled,
        unitCostCents = src.weightedAvgCostCents,
        totalValueCents = QuantityFixedPoint.computeValuationCents(qtyScaled, src.weightedAvgCostCents),
        currencyCode = src.currencyCode,
        note = note,
        outMovementId = outMovId,
        inMovementId = inMovId,
        actorUid = session.user.uid,
        actorEmail = session.user.email,
      )
      balances[srcKey] = newSrc
      balances[dstKey] = newDst
      movements.add(
        InventoryMovement(
          id = outMovId, storeId = store.id, branchId = fromBranchId, branchName = src.branchName,
          productId = productId, sku = src.sku, productName = src.productName, unitOfMeasure = src.unitOfMeasure,
          type = MovementType.TRANSFER_OUT, deltaScaled = -qtyScaled, balanceBeforeScaled = src.onHandScaled,
          balanceAfterScaled = newSrc.onHandScaled, unitCostCents = src.weightedAvgCostCents,
          wacBeforeCents = src.weightedAvgCostCents, wacAfterCents = src.weightedAvgCostCents,
          totalValueDeltaCents = -trf.totalValueCents, currencyCode = src.currencyCode,
          reason = "Transfer out", actorUid = session.user.uid, actorEmail = session.user.email, idempotencyKey = idempotencyKey,
        ),
      )
      movements.add(
        InventoryMovement(
          id = inMovId, storeId = store.id, branchId = toBranchId, branchName = dstBranch.name,
          productId = productId, sku = src.sku, productName = src.productName, unitOfMeasure = src.unitOfMeasure,
          type = MovementType.TRANSFER_IN, deltaScaled = qtyScaled, balanceBeforeScaled = dstOldQty,
          balanceAfterScaled = dstNewQty, unitCostCents = src.weightedAvgCostCents,
          wacBeforeCents = dst?.weightedAvgCostCents ?: 0L, wacAfterCents = dstNewWac,
          totalValueDeltaCents = trf.totalValueCents, currencyCode = src.currencyCode,
          reason = "Transfer in", actorUid = session.user.uid, actorEmail = session.user.email, idempotencyKey = idempotencyKey,
        ),
      )
      transfers.add(trf)
      AppResult.Success(Triple(trf, newSrc, newDst))
    }

    override suspend fun reconcileBranchInventory(session: AuthSession, store: Store, branchId: String): AppResult<ReconciliationReport> = mutex.withLock {
      val branch = branches[branchId] ?: return@withLock AppResult.Failure(AppError.NotFound("Missing branch"))
      val brBalances = balances.values.filter { it.branchId == branchId }
      val brMovs = movements.filter { it.branchId == branchId }
      val sumsByProd = brMovs.groupBy { it.productId }.mapValues { (_, list) -> list.sumOf { it.deltaScaled } }
      val mismatches = brBalances.mapNotNull { bal ->
        val sum = sumsByProd[bal.productId] ?: 0L
        val expectedVal = QuantityFixedPoint.computeValuationCents(bal.onHandScaled, bal.weightedAvgCostCents)
        if (bal.onHandScaled != sum || bal.valuationCents != expectedVal) {
          ReconciliationMismatch(bal.productId, bal.sku, bal.productName, bal.onHandScaled, sum, bal.onHandScaled - sum, expectedVal, bal.valuationCents)
        } else {
          null
        }
      }
      val report = ReconciliationReport(
        id = "rec_${seq++}",
        storeId = store.id,
        branchId = branchId,
        branchName = branch.name,
        checkedBalanceCount = brBalances.size,
        checkedMovementCount = brMovs.size,
        isClean = mismatches.isEmpty(),
        discrepancies = mismatches,
        actorUid = session.user.uid,
        actorEmail = session.user.email,
      )
      reconciliations.add(report)
      AppResult.Success(report)
    }

    override suspend fun allocateSku(session: AuthSession, storeId: String, storeCode: String, categoryCode: String?, brandCode: String?, productName: String): AppResult<String> =
      AppResult.Failure(AppError.NotFound("Unused"))

    override suspend fun upsertProductWithBarcodeCheck(session: AuthSession, store: Store, input: ProductUpsertInput): AppResult<Product> =
      AppResult.Failure(AppError.NotFound("Unused"))

    override suspend fun lookupProductByBarcode(session: AuthSession, storeId: String, barcode: String): AppResult<Product?> =
      AppResult.Success(null)

    override suspend fun importCatalogCsvBatch(session: AuthSession, store: Store, rows: List<ProductUpsertInput>): AppResult<CsvImportSummary> =
      AppResult.Failure(AppError.NotFound("Unused"))

    override suspend fun initializeProductStock(session: AuthSession, storeId: String, productId: String, quantity: Int, reorderPoint: Int, location: String, note: String): AppResult<Pair<Product, StockInitializationRecord>> =
      AppResult.Failure(AppError.NotFound("Unused"))

    override suspend fun upsertCustomer(session: AuthSession, store: Store, customerId: String?, name: String, phone: String, email: String, address: String, defaultPricingTier: PricingTier, creditLimitCents: Long, notes: String, isActive: Boolean): AppResult<Customer> =
      AppResult.Failure(AppError.NotFound("Unused"))

    override suspend fun createSale(session: AuthSession, store: Store, request: CreateSaleRequest): AppResult<SaleInvoice> =
      AppResult.Failure(AppError.NotFound("Unused"))

    override suspend fun recordCustomerPayment(session: AuthSession, store: Store, customerId: String, invoiceId: String?, amountCents: Long, method: PaymentMethod, reference: String, note: String, idempotencyKey: String, allocations: List<PaymentAllocationInput>): AppResult<Triple<Customer, CustomerLedgerEntry, SaleInvoice?>> =
      AppResult.Failure(AppError.NotFound("Unused"))

    override suspend fun upsertSupplier(session: AuthSession, store: Store, supplierId: String?, name: String, contactName: String, phone: String, email: String, address: String, taxId: String, paymentTermsDays: Int, notes: String, isActive: Boolean): AppResult<Supplier> =
      AppResult.Failure(AppError.NotFound("Unused"))

    override suspend fun createPurchaseOrder(session: AuthSession, store: Store, request: CreatePurchaseOrderRequest): AppResult<PurchaseOrder> =
      AppResult.Failure(AppError.NotFound("Unused"))

    override suspend fun receivePurchaseOrder(session: AuthSession, store: Store, request: ReceivePurchaseOrderRequest): AppResult<Pair<PurchaseOrder, SupplierInvoice?>> =
      AppResult.Failure(AppError.NotFound("Unused"))

    override suspend fun cancelPurchaseOrder(session: AuthSession, store: Store, purchaseOrderId: String, reason: String): AppResult<PurchaseOrder> =
      AppResult.Failure(AppError.NotFound("Unused"))

    override suspend fun createSupplierInvoice(session: AuthSession, store: Store, request: CreateSupplierInvoiceRequest): AppResult<Triple<SupplierInvoice, Supplier, SupplierLedgerEntry>> =
      AppResult.Failure(AppError.NotFound("Unused"))

    override suspend fun recordSupplierPayment(session: AuthSession, store: Store, request: RecordSupplierPaymentRequest): AppResult<Triple<SupplierPaymentRecord, Supplier, SupplierLedgerEntry>> =
      AppResult.Failure(AppError.NotFound("Unused"))

    override suspend fun createSalesReturn(session: AuthSession, store: Store, request: CreateSalesReturnRequest): AppResult<SalesReturnRecord> =
      AppResult.Failure(AppError.NotFound("Unused"))

    override suspend fun createPurchaseReturn(session: AuthSession, store: Store, request: CreatePurchaseReturnRequest): AppResult<PurchaseReturnRecord> =
      AppResult.Failure(AppError.NotFound("Unused"))

    override suspend fun recordExpense(session: AuthSession, store: Store, request: RecordExpenseRequest): AppResult<Pair<ExpenseRecord, CashbookEntry>> =
      AppResult.Failure(AppError.NotFound("Unused"))

    override suspend fun recordCashbookAdjustment(session: AuthSession, store: Store, request: RecordCashbookAdjustmentRequest): AppResult<CashbookEntry> =
      AppResult.Failure(AppError.NotFound("Unused"))

    override suspend fun closeDailyRegister(session: AuthSession, store: Store, request: CloseDailyRegisterRequest): AppResult<DailyClosingRecord> =
      AppResult.Failure(AppError.NotFound("Unused"))
  }
}
