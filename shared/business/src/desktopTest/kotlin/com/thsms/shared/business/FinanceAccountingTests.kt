package com.thsms.shared.business

import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.data.repository.FinanceRepositoryImpl
import com.thsms.shared.database.SqlDriverFactory
import com.thsms.shared.database.ThsmsFinanceLocalDataSource
import com.thsms.shared.database.ThsmsLocalDataSource
import com.thsms.shared.domain.gateway.CloudFunctionsGateway
import com.thsms.shared.domain.gateway.FinanceReadGateway
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.AuthUser
import com.thsms.shared.domain.model.BarcodeFormat
import com.thsms.shared.domain.model.Branch
import com.thsms.shared.domain.model.CashbookDirection
import com.thsms.shared.domain.model.CashbookEntry
import com.thsms.shared.domain.model.CashbookEntryType
import com.thsms.shared.domain.model.CloseDailyRegisterRequest
import com.thsms.shared.domain.model.CreatePurchaseOrderLineInput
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
import com.thsms.shared.domain.model.PaymentAllocation
import com.thsms.shared.domain.model.PaymentAllocationInput
import com.thsms.shared.domain.model.PaymentMethod
import com.thsms.shared.domain.model.PaymentStatus
import com.thsms.shared.domain.model.PricingTier
import com.thsms.shared.domain.model.Product
import com.thsms.shared.domain.model.ProductUpsertInput
import com.thsms.shared.domain.model.PurchaseOrder
import com.thsms.shared.domain.model.PurchaseOrderLine
import com.thsms.shared.domain.model.PurchaseOrderStatus
import com.thsms.shared.domain.model.PurchaseReturnLine
import com.thsms.shared.domain.model.PurchaseReturnLineInput
import com.thsms.shared.domain.model.PurchaseReturnRecord
import com.thsms.shared.domain.model.ReceivePurchaseOrderLineInput
import com.thsms.shared.domain.model.ReceivePurchaseOrderRequest
import com.thsms.shared.domain.model.ReconciliationReport
import com.thsms.shared.domain.model.RecordCashbookAdjustmentRequest
import com.thsms.shared.domain.model.RecordExpenseRequest
import com.thsms.shared.domain.model.RecordSupplierPaymentRequest
import com.thsms.shared.domain.model.ReturnItemCondition
import com.thsms.shared.domain.model.ReturnRefundMethod
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.SaleLineItem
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
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FinanceAccountingTests {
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
  fun `epochMillisToBusinessDate converts UTC timestamps including leap years`() {
    assertEquals("1970-01-01", epochMillisToBusinessDate(0L))
    // 2024-02-29T12:00:00Z = 1709208000000 ms
    assertEquals("2024-02-29", epochMillisToBusinessDate(1709208000000L))
    // 2026-12-10T08:00:00Z = 1796889600000 ms
    assertEquals("2026-12-10", epochMillisToBusinessDate(1796889600000L))
  }

  @Test
  fun `finance coordinator handles partial PO receiving, explicit vs FIFO supplier payments, returns, cashbook, and daily closing`() = runTest(testDispatcher) {
    val dispatchers = AppDispatchers(testDispatcher, testDispatcher, testDispatcher)
    val localCore = ThsmsLocalDataSource(SqlDriverFactory.inMemory(), dispatchers)
    val localFinance = ThsmsFinanceLocalDataSource(localCore, dispatchers)
    val backend = TransactionalInMemoryFinanceBackend()
    val repo = FinanceRepositoryImpl(backend, backend, localFinance)
    val coordinator = ThsmsFinanceCoordinator(repo, dispatchers)

    val session = AuthSession(
      user = AuthUser("mgr_1", "manager@thsms.dev", "Store Manager"),
      idToken = "jwt",
      refreshToken = "ref",
      expiresAtEpochMs = Long.MAX_VALUE,
      environment = EnvironmentMode.DEV,
      platformLabel = "Test",
    )
    val store = Store("s1", "THSMS Roast", "ROAST", "USD", "UTC", "owner_1", EnvironmentMode.DEV, true, listOf("owner_1", "mgr_1"))
    val branch = Branch("br_main", "s1", "MAIN", "Main Branch", "Dock 1", isDefault = true, isActive = true)
    val product = Product(
      id = "prod_1",
      storeId = "s1",
      sku = "COF-001",
      name = "Espresso Beans",
      barcode = "4006381333931",
      barcodeFormat = BarcodeFormat.EAN_13,
      unitPriceCents = 2000L,
      wholesalePriceCents = 1500L,
      costPriceCents = 1000L,
    )
    val invoice = SaleInvoice(
      id = "inv_1",
      storeId = "s1",
      branchId = branch.id,
      branchName = branch.name,
      branchCode = branch.code,
      invoiceNumber = "INV-MAIN-000001",
      sequenceNumber = 1L,
      customerId = "cust_1",
      customerName = "Bistro Partner",
      pricingTier = PricingTier.RETAIL,
      lineItems = listOf(
        SaleLineItem(
          productId = product.id,
          sku = product.sku,
          productName = product.name,
          unitOfMeasure = UnitOfMeasure.UNIT,
          pricingTier = PricingTier.RETAIL,
          qtyScaled = 30_000L, // 3 units sold
          unitPriceCents = 2000L,
          lineDiscountCents = 0L,
          lineSubtotalCents = 6000L,
          lineTotalCents = 6000L,
        )
      ),
      subtotalCents = 6000L,
      totalCents = 6000L,
      paidCents = 6000L,
      dueCents = 0L,
      currencyCode = "USD",
      paymentStatus = PaymentStatus.PAID,
      cashierUid = "mgr_1",
      cashierEmail = "manager@thsms.dev",
      idempotencyKey = "sale_1",
    )
    backend.seed(branch, product, invoice, onHandScaled = 10_000L) // 1 unit initially in stock

    coordinator.bindStore(session, store, branch.id)
    advanceUntilIdle()

    // 1. Save supplier
    coordinator.saveSupplier(
      session = session,
      store = store,
      supplierId = null,
      name = "Origin Roasters",
      contactName = "Elena",
      phone = "555-3344",
      email = "ap@origin.test",
      address = "Pier 4",
      taxId = "TIN-44",
      paymentTermsDays = 30,
      notes = "Net 30",
    )
    advanceUntilIdle()
    val supplier = coordinator.state.value.suppliers.single()

    // 2. Create PO for 4 units @ $10.00 ($40.00 total)
    coordinator.createPurchaseOrder(
      session = session,
      store = store,
      supplierId = supplier.id,
      lines = listOf(CreatePurchaseOrderLineInput(product.id, 40_000L, 1000L)),
      taxCents = 0L,
      note = "Restock beans",
    )
    advanceUntilIdle()
    val po = coordinator.state.value.purchaseOrders.single()
    assertEquals(PurchaseOrderStatus.ORDERED, po.status)

    // 3. Partial receipt #1: receive 2 units with autoCreateInvoice=true -> PARTIALLY_RECEIVED + BILL 1 ($20.00)
    coordinator.receivePurchaseOrder(
      session = session,
      store = store,
      purchaseOrderId = po.id,
      lines = listOf(ReceivePurchaseOrderLineInput(product.id, 20_000L, 1000L)),
      autoCreateInvoice = true,
      vendorInvoiceNumber = "V-001",
      invoiceTaxCents = 0L,
      note = "Truck 1",
    )
    advanceUntilIdle()
    val poAfterFirst = coordinator.state.value.purchaseOrders.single()
    assertEquals(PurchaseOrderStatus.PARTIALLY_RECEIVED, poAfterFirst.status)
    assertEquals(20_000L, poAfterFirst.lines.single().receivedScaled)
    assertEquals(30_000L, backend.onHandScaled(branch.id, product.id)) // 1 + 2 = 3 units
    assertEquals(2000L, coordinator.state.value.totalPayableCents)

    // 4. Partial receipt #2: receive remaining 2 units -> RECEIVED + BILL 2 ($20.00)
    coordinator.receivePurchaseOrder(
      session = session,
      store = store,
      purchaseOrderId = po.id,
      lines = listOf(ReceivePurchaseOrderLineInput(product.id, 20_000L, 1000L)),
      autoCreateInvoice = true,
      vendorInvoiceNumber = "V-002",
      invoiceTaxCents = 0L,
      note = "Truck 2",
    )
    advanceUntilIdle()
    val poAfterSecond = coordinator.state.value.purchaseOrders.single()
    assertEquals(PurchaseOrderStatus.RECEIVED, poAfterSecond.status)
    assertEquals(40_000L, poAfterSecond.lines.single().receivedScaled)
    assertEquals(50_000L, backend.onHandScaled(branch.id, product.id)) // 3 + 2 = 5 units
    assertEquals(4000L, coordinator.state.value.totalPayableCents)
    assertEquals(2, coordinator.state.value.supplierInvoices.size)

    // 5. Explicit supplier payment targeting BILL-2 for $15.00
    val bill2 = coordinator.state.value.supplierInvoices.first { it.vendorInvoiceNumber == "V-002" }
    coordinator.recordSupplierPayment(
      session = session,
      store = store,
      supplierId = supplier.id,
      amountCents = 1500L,
      method = PaymentMethod.DIGITAL,
      reference = "WIRE-101",
      allocations = listOf(PaymentAllocationInput(bill2.id, 1500L)),
      autoAllocateFifo = false,
      note = "Pay bill 2 partial",
    )
    advanceUntilIdle()
    assertEquals(2500L, coordinator.state.value.suppliers.single().payableBalanceCents)
    assertEquals(500L, coordinator.state.value.supplierInvoices.first { it.id == bill2.id }.dueCents)

    // 6. FIFO supplier payment for remaining $25.00 clears BILL-1 ($20.00) and BILL-2 ($5.00)
    coordinator.recordSupplierPayment(
      session = session,
      store = store,
      supplierId = supplier.id,
      amountCents = 2500L,
      method = PaymentMethod.CASH,
      reference = "CASH-SUP-2",
      allocations = emptyList(),
      autoAllocateFifo = true,
      note = "Settle all",
    )
    advanceUntilIdle()
    assertEquals(0L, coordinator.state.value.suppliers.single().payableBalanceCents)
    assertTrue(coordinator.state.value.supplierInvoices.all { it.status == SupplierInvoiceStatus.PAID && it.dueCents == 0L })

    // 7. Purchase return strictly enforces returnQty <= received - returned
    val badPr = repo.createPurchaseReturn(
      session,
      store,
      CreatePurchaseReturnRequest(
        purchaseOrderId = po.id,
        supplierInvoiceId = null,
        lines = listOf(PurchaseReturnLineInput(product.id, 50_000L)), // ordered/received 4, requested 5 -> fail
        refundMethod = ReturnRefundMethod.SUPPLIER_CREDIT,
        reference = "RMA-BAD",
        reason = "Over-return",
        idempotencyKey = "pret_bad",
      ),
    )
    assertIs<AppResult.Failure>(badPr)

    coordinator.createPurchaseReturn(
      session = session,
      store = store,
      purchaseOrderId = po.id,
      supplierInvoiceId = null,
      lines = listOf(PurchaseReturnLineInput(product.id, 10_000L)), // 1 unit back to supplier
      refundMethod = ReturnRefundMethod.CASH,
      reference = "CASH-RMA-1",
      reason = "Excess stock",
      note = "",
    )
    advanceUntilIdle()
    assertEquals(40_000L, backend.onHandScaled(branch.id, product.id)) // 5 - 1 = 4 units

    // 8. Sales return strictly enforces returned <= sold across concurrent attempts AND damaged does NOT enter sellable stock
    val beforeSellable = backend.onHandScaled(branch.id, product.id) // 40_000L (4 units)
    assertEquals(0L, backend.damagedScaled(branch.id, product.id))

    // Return 1 DAMAGED unit -> sellable stays 40_000L, damaged becomes 10_000L!
    coordinator.createSalesReturn(
      session = session,
      store = store,
      invoiceId = invoice.id,
      lines = listOf(SalesReturnLineInput(product.id, 10_000L, ReturnItemCondition.DAMAGED)),
      refundMethod = ReturnRefundMethod.CASH,
      reference = "CASH-SRET-DMG",
      reason = "Damaged seal",
      note = "",
    )
    advanceUntilIdle()
    assertEquals(beforeSellable, backend.onHandScaled(branch.id, product.id))
    assertEquals(10_000L, backend.damagedScaled(branch.id, product.id))

    // Concurrently attempt two returns of 2 units each when only 2 of 3 sold units remain returnable -> strictly 1 succeeds, 1 fails
    val raceReturns = (1..2).map { idx ->
      async {
        repo.createSalesReturn(
          session,
          store,
          CreateSalesReturnRequest(
            invoiceId = invoice.id,
            lines = listOf(SalesReturnLineInput(product.id, 20_000L, ReturnItemCondition.RESELLABLE)),
            refundMethod = ReturnRefundMethod.CASH,
            reference = "CASH-SRET-R$idx",
            reason = "Customer changed mind",
            idempotencyKey = "sret_race_$idx",
          ),
        )
      }
    }.awaitAll()
    assertEquals(1, raceReturns.count { it is AppResult.Success })
    assertEquals(1, raceReturns.count { it is AppResult.Failure })
    // Resellable return of 2 units increases onHandScaled from 4 -> 6 units
    assertEquals(60_000L, backend.onHandScaled(branch.id, product.id))
    // Damaged remained isolated at 1 unit
    assertEquals(10_000L, backend.damagedScaled(branch.id, product.id))

    // 9. Cashbook opening float ($100), operating cash expense ($15), and daily closing verification
    coordinator.recordCashbookAdjustment(
      session = session,
      store = store,
      entryType = CashbookEntryType.OPENING_FLOAT,
      method = PaymentMethod.CASH,
      amountCents = 10_000L,
      transactionReference = "FLOAT-1",
      counterpartyName = "Safe",
      note = "Morning drawer",
    )
    advanceUntilIdle()

    coordinator.recordExpense(
      session = session,
      store = store,
      category = ExpenseCategory.SUPPLIES,
      vendorName = "Paper Co",
      description = "Receipt rolls",
      amountCents = 1500L,
      paymentMethod = PaymentMethod.CASH,
      reference = "PETTY-1",
    )
    advanceUntilIdle()

    val today = coordinator.state.value.activeBusinessDate
    // Cash inflows: $10.00 (purchase return refund) = 1000
    // Cash outflows: $25.00 (supplier FIFO cash pay) + $20.00 (damaged sales return) + $40.00 (resellable sales return) + $15.00 (expense) = 10_000
    // Expected cash = 10_000 (float) + 1000 - 10_000 = 1000 cents ($10.00)
    coordinator.closeDailyRegister(
      session = session,
      store = store,
      businessDate = today,
      openingCashCents = 10_000L,
      countedCashCents = 900L, // $1.00 short
      note = "Verified count",
    )
    advanceUntilIdle()

    val closing = coordinator.state.value.dailyClosings.single()
    assertEquals(1000L, closing.expectedCashCents)
    assertEquals(-100L, closing.varianceCents)
    assertNotNull(closing.closingNumber)
  }

  private class TransactionalInMemoryFinanceBackend : FinanceReadGateway, CloudFunctionsGateway {
    private val mutex = Mutex()
    private val branches = linkedMapOf<String, Branch>()
    private val products = linkedMapOf<String, Product>()
    private val invoices = linkedMapOf<String, SaleInvoice>()
    private val onHand = linkedMapOf<String, Long>()
    private val damaged = linkedMapOf<String, Long>()
    private val suppliers = linkedMapOf<String, Supplier>()
    private val purchaseOrders = linkedMapOf<String, PurchaseOrder>()
    private val supplierInvoices = linkedMapOf<String, SupplierInvoice>()
    private val supplierPayments = mutableListOf<SupplierPaymentRecord>()
    private val supplierLedger = mutableListOf<SupplierLedgerEntry>()
    private val salesReturns = mutableListOf<SalesReturnRecord>()
    private val purchaseReturns = mutableListOf<PurchaseReturnRecord>()
    private val expenses = mutableListOf<ExpenseRecord>()
    private val cashbook = mutableListOf<CashbookEntry>()
    private val closings = mutableListOf<DailyClosingRecord>()
    private var idSeq = 1

    fun seed(branch: Branch, product: Product, invoice: SaleInvoice, onHandScaled: Long) {
      branches[branch.id] = branch
      products[product.id] = product
      invoices[invoice.id] = invoice
      onHand["${branch.id}__${product.id}"] = onHandScaled
      damaged["${branch.id}__${product.id}"] = 0L
    }

    fun onHandScaled(branchId: String, productId: String): Long = onHand["${branchId}__$productId"] ?: 0L
    fun damagedScaled(branchId: String, productId: String): Long = damaged["${branchId}__$productId"] ?: 0L

    override suspend fun fetchFinanceSnapshot(session: AuthSession, store: Store): AppResult<FinanceSyncSnapshot> = mutex.withLock {
      AppResult.Success(
        FinanceSyncSnapshot(
          suppliers = suppliers.values.toList(),
          purchaseOrders = purchaseOrders.values.toList(),
          supplierInvoices = supplierInvoices.values.toList(),
          supplierPayments = supplierPayments.toList(),
          supplierLedger = supplierLedger.toList(),
          salesReturns = salesReturns.toList(),
          purchaseReturns = purchaseReturns.toList(),
          expenses = expenses.toList(),
          cashbookEntries = cashbook.toList(),
          dailyClosings = closings.toList(),
        )
      )
    }

    override suspend fun upsertSupplier(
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
      isActive: Boolean,
    ): AppResult<Supplier> = mutex.withLock {
      val id = supplierId ?: "sup_${idSeq++}"
      val old = suppliers[id]
      val saved = Supplier(
        id = id,
        storeId = store.id,
        name = name,
        contactName = contactName,
        phone = phone,
        email = email,
        address = address,
        taxId = taxId,
        paymentTermsDays = paymentTermsDays,
        payableBalanceCents = old?.payableBalanceCents ?: 0L,
        totalPurchasedCents = old?.totalPurchasedCents ?: 0L,
        notes = notes,
        isActive = isActive,
        memberUids = store.memberUids,
      )
      suppliers[id] = saved
      AppResult.Success(saved)
    }

    override suspend fun createPurchaseOrder(
      session: AuthSession,
      store: Store,
      request: CreatePurchaseOrderRequest,
    ): AppResult<PurchaseOrder> = mutex.withLock {
      val branch = branches[request.branchId] ?: return@withLock AppResult.Failure(AppError.NotFound("Missing branch"))
      val supplier = suppliers[request.supplierId] ?: return@withLock AppResult.Failure(AppError.NotFound("Missing supplier"))
      val seq = idSeq++.toLong()
      val lines = request.lines.map { l ->
        val prod = products[l.productId] ?: return@withLock AppResult.Failure(AppError.NotFound("Missing product"))
        val lineTot = (l.orderedScaled * l.unitCostCents) / 10_000L
        PurchaseOrderLine(prod.id, prod.sku, prod.name, UnitOfMeasure.UNIT, l.orderedScaled, 0L, 0L, l.unitCostCents, lineTot)
      }
      val sub = lines.sumOf { it.lineTotalCents }
      val po = PurchaseOrder(
        id = "po_$seq",
        storeId = store.id,
        branchId = branch.id,
        branchName = branch.name,
        branchCode = branch.code,
        poNumber = "PO-${branch.code}-${seq.toString().padStart(6, '0')}",
        sequenceNumber = seq,
        supplierId = supplier.id,
        supplierName = supplier.name,
        status = PurchaseOrderStatus.ORDERED,
        lines = lines,
        subtotalCents = sub,
        taxCents = request.taxCents,
        totalCents = sub + request.taxCents,
        receivedTotalCents = 0L,
        note = request.note,
        idempotencyKey = request.idempotencyKey,
        memberUids = store.memberUids,
      )
      purchaseOrders[po.id] = po
      AppResult.Success(po)
    }

    override suspend fun receivePurchaseOrder(
      session: AuthSession,
      store: Store,
      request: ReceivePurchaseOrderRequest,
    ): AppResult<Pair<PurchaseOrder, SupplierInvoice?>> = mutex.withLock {
      val po = purchaseOrders[request.purchaseOrderId] ?: return@withLock AppResult.Failure(AppError.NotFound("Missing PO"))
      val rcvMap = request.lines.associateBy { it.productId }
      var batchValue = 0L
      val updatedLines = po.lines.map { line ->
        val reqLine = rcvMap[line.productId]
        if (reqLine == null) {
          line
        } else {
          if (reqLine.receiveScaled > line.remainingToReceiveScaled) {
            return@withLock AppResult.Failure(AppError.Validation("Exceeds remaining PO quantity"))
          }
          val key = "${po.branchId}__${line.productId}"
          onHand[key] = (onHand[key] ?: 0L) + reqLine.receiveScaled
          val cost = reqLine.unitCostCents ?: line.unitCostCents
          batchValue += (reqLine.receiveScaled * cost) / 10_000L
          line.copy(receivedScaled = line.receivedScaled + reqLine.receiveScaled)
        }
      }
      val allDone = updatedLines.all { it.receivedScaled >= it.orderedScaled }
      val nextPo = po.copy(
        lines = updatedLines,
        status = if (allDone) PurchaseOrderStatus.RECEIVED else PurchaseOrderStatus.PARTIALLY_RECEIVED,
        receivedTotalCents = po.receivedTotalCents + batchValue,
      )
      purchaseOrders[po.id] = nextPo

      val bill = if (request.autoCreateInvoice && batchValue > 0L) {
        val seq = idSeq++
        val sup = suppliers[po.supplierId]!!
        val total = batchValue + request.invoiceTaxCents
        val inv = SupplierInvoice(
          id = "sinv_$seq",
          storeId = store.id,
          branchId = po.branchId,
          branchName = po.branchName,
          supplierId = sup.id,
          supplierName = sup.name,
          purchaseOrderId = po.id,
          poNumber = po.poNumber,
          invoiceNumber = "BILL-${po.branchCode}-${seq.toString().padStart(6, '0')}",
          vendorInvoiceNumber = request.vendorInvoiceNumber,
          subtotalCents = batchValue,
          taxCents = request.invoiceTaxCents,
          totalCents = total,
          paidCents = 0L,
          dueCents = total,
          currencyCode = store.currencyCode,
          status = SupplierInvoiceStatus.OPEN,
          idempotencyKey = request.idempotencyKey,
        )
        supplierInvoices[inv.id] = inv
        val nextSup = sup.copy(
          payableBalanceCents = sup.payableBalanceCents + total,
          totalPurchasedCents = sup.totalPurchasedCents + total,
        )
        suppliers[sup.id] = nextSup
        supplierLedger.add(0, SupplierLedgerEntry("sled_$seq", store.id, sup.id, sup.name, inv.id, inv.invoiceNumber, "SUPPLIER_INVOICE", total, nextSup.payableBalanceCents))
        inv
      } else {
        null
      }
      AppResult.Success(nextPo to bill)
    }

    override suspend fun cancelPurchaseOrder(session: AuthSession, store: Store, purchaseOrderId: String, reason: String): AppResult<PurchaseOrder> =
      AppResult.Failure(AppError.NotFound("Unused"))

    override suspend fun createSupplierInvoice(session: AuthSession, store: Store, request: CreateSupplierInvoiceRequest): AppResult<Triple<SupplierInvoice, Supplier, SupplierLedgerEntry>> =
      AppResult.Failure(AppError.NotFound("Unused"))

    override suspend fun recordSupplierPayment(
      session: AuthSession,
      store: Store,
      request: RecordSupplierPaymentRequest,
    ): AppResult<Triple<SupplierPaymentRecord, Supplier, SupplierLedgerEntry>> = mutex.withLock {
      val sup = suppliers[request.supplierId] ?: return@withLock AppResult.Failure(AppError.NotFound("Missing supplier"))
      if (request.amountCents > sup.payableBalanceCents) {
        return@withLock AppResult.Failure(AppError.Validation("Payment exceeds payable"))
      }
      val resolved = mutableListOf<PaymentAllocation>()
      if (request.allocations.isNotEmpty()) {
        for (a in request.allocations) {
          val inv = supplierInvoices[a.invoiceId] ?: return@withLock AppResult.Failure(AppError.NotFound("Missing bill"))
          val nextDue = inv.dueCents - a.amountCents
          supplierInvoices[inv.id] = inv.copy(
            paidCents = inv.paidCents + a.amountCents,
            dueCents = nextDue,
            status = if (nextDue == 0L) SupplierInvoiceStatus.PAID else SupplierInvoiceStatus.PARTIAL,
          )
          resolved += PaymentAllocation(inv.id, inv.invoiceNumber, a.amountCents)
        }
      } else if (request.autoAllocateFifo) {
        var rem = request.amountCents
        val open = supplierInvoices.values.filter { it.supplierId == sup.id && it.dueCents > 0L }.sortedBy { it.id }
        for (inv in open) {
          if (rem <= 0L) break
          val apply = minOf(rem, inv.dueCents)
          val nextDue = inv.dueCents - apply
          supplierInvoices[inv.id] = inv.copy(
            paidCents = inv.paidCents + apply,
            dueCents = nextDue,
            status = if (nextDue == 0L) SupplierInvoiceStatus.PAID else SupplierInvoiceStatus.PARTIAL,
          )
          resolved += PaymentAllocation(inv.id, inv.invoiceNumber, apply)
          rem -= apply
        }
      }
      val nextSup = sup.copy(payableBalanceCents = sup.payableBalanceCents - request.amountCents)
      suppliers[sup.id] = nextSup
      val seq = idSeq++
      val pay = SupplierPaymentRecord("spay_$seq", store.id, request.branchId, sup.id, sup.name, request.method, request.amountCents, resolved.sumOf { it.amountCents }, request.reference, resolved, request.note, session.user.uid, session.user.email, request.idempotencyKey)
      supplierPayments.add(0, pay)
      val led = SupplierLedgerEntry("sled_$seq", store.id, sup.id, sup.name, pay.id, request.reference, "SUPPLIER_PAYMENT", -request.amountCents, nextSup.payableBalanceCents, request.method.name, request.reference, request.note)
      supplierLedger.add(0, led)
      cashbook.add(0, CashbookEntry("cb_$seq", store.id, request.branchId, "Main", epochMillisToBusinessDate(0L).let { "" }, CashbookEntryType.SUPPLIER_PAYMENT_OUT, CashbookDirection.OUT, request.method, request.amountCents, pay.id, request.reference, request.reference, sup.name, request.note))
      AppResult.Success(Triple(pay, nextSup, led))
    }

    override suspend fun createSalesReturn(
      session: AuthSession,
      store: Store,
      request: CreateSalesReturnRequest,
    ): AppResult<SalesReturnRecord> = mutex.withLock {
      val inv = invoices[request.invoiceId] ?: return@withLock AppResult.Failure(AppError.NotFound("Missing invoice"))
      val soldMap = inv.lineItems.associateBy { it.productId }
      val nextReturnedMap = inv.returnedQtyByProduct.toMutableMap()
      val srLines = mutableListOf<SalesReturnLine>()
      for (line in request.lines) {
        val sold = soldMap[line.productId] ?: return@withLock AppResult.Failure(AppError.Validation("Item not on invoice"))
        val already = nextReturnedMap[line.productId] ?: 0L
        if (already + line.qtyScaled > sold.qtyScaled) {
          return@withLock AppResult.Failure(AppError.Validation("Return quantity exceeds original sale quantity"))
        }
        nextReturnedMap[line.productId] = already + line.qtyScaled
        val key = "${inv.branchId}__${line.productId}"
        if (line.condition == ReturnItemCondition.RESELLABLE) {
          onHand[key] = (onHand[key] ?: 0L) + line.qtyScaled
        } else {
          // DAMAGED: quarantine only, never add to onHand!
          damaged[key] = (damaged[key] ?: 0L) + line.qtyScaled
        }
        val refund = (line.qtyScaled * sold.unitPriceCents) / 10_000L
        srLines += SalesReturnLine(line.productId, sold.sku, sold.productName, sold.unitOfMeasure, line.qtyScaled, sold.unitPriceCents, refund, line.condition)
      }
      val tot = srLines.sumOf { it.lineRefundCents }
      invoices[inv.id] = inv.copy(returnedQtyByProduct = nextReturnedMap, returnedTotalCents = inv.returnedTotalCents + tot)
      val seq = idSeq++
      val sr = SalesReturnRecord("sret_$seq", store.id, inv.branchId, inv.branchName, "SRET-${inv.branchCode}-$seq", inv.id, inv.invoiceNumber, inv.customerId, inv.customerName, request.refundMethod, request.reference, srLines, tot, store.currencyCode, request.reason, request.note, session.user.uid, session.user.email, request.idempotencyKey)
      salesReturns.add(0, sr)
      if (request.refundMethod == ReturnRefundMethod.CASH || request.refundMethod == ReturnRefundMethod.DIGITAL) {
        val method = if (request.refundMethod == ReturnRefundMethod.CASH) PaymentMethod.CASH else PaymentMethod.DIGITAL
        cashbook.add(0, CashbookEntry("cb_$seq", store.id, inv.branchId, inv.branchName, "", CashbookEntryType.SALES_RETURN_OUT, CashbookDirection.OUT, method, tot, sr.id, sr.returnNumber, request.reference, inv.customerName, request.reason))
      }
      AppResult.Success(sr)
    }

    override suspend fun createPurchaseReturn(
      session: AuthSession,
      store: Store,
      request: CreatePurchaseReturnRequest,
    ): AppResult<PurchaseReturnRecord> = mutex.withLock {
      val po = purchaseOrders[request.purchaseOrderId] ?: return@withLock AppResult.Failure(AppError.NotFound("Missing PO"))
      val reqMap = request.lines.associateBy { it.productId }
      val prLines = mutableListOf<PurchaseReturnLine>()
      val updatedLines = po.lines.map { line ->
        val reqLine = reqMap[line.productId]
        if (reqLine == null) {
          line
        } else {
          if (reqLine.qtyScaled > line.returnableScaled) {
            return@withLock AppResult.Failure(AppError.Validation("Return quantity exceeds returnable PO quantity"))
          }
          val key = "${po.branchId}__${line.productId}"
          val cur = onHand[key] ?: 0L
          if (reqLine.qtyScaled > cur) return@withLock AppResult.Failure(AppError.Validation("Insufficient stock"))
          onHand[key] = cur - reqLine.qtyScaled
          val lineTot = (reqLine.qtyScaled * line.unitCostCents) / 10_000L
          prLines += PurchaseReturnLine(line.productId, line.sku, line.productName, line.unitOfMeasure, reqLine.qtyScaled, line.unitCostCents, lineTot)
          line.copy(returnedScaled = line.returnedScaled + reqLine.qtyScaled)
        }
      }
      purchaseOrders[po.id] = po.copy(lines = updatedLines)
      val tot = prLines.sumOf { it.lineTotalCents }
      val seq = idSeq++
      val pr = PurchaseReturnRecord("pret_$seq", store.id, po.branchId, po.branchName, "PRET-${po.branchCode}-$seq", po.supplierId, po.supplierName, po.id, po.poNumber, request.supplierInvoiceId, request.refundMethod, request.reference, prLines, tot, store.currencyCode, request.reason, request.note, session.user.uid, session.user.email, request.idempotencyKey)
      purchaseReturns.add(0, pr)
      if (request.refundMethod == ReturnRefundMethod.CASH || request.refundMethod == ReturnRefundMethod.DIGITAL) {
        val method = if (request.refundMethod == ReturnRefundMethod.CASH) PaymentMethod.CASH else PaymentMethod.DIGITAL
        cashbook.add(0, CashbookEntry("cb_$seq", store.id, po.branchId, po.branchName, "", CashbookEntryType.PURCHASE_RETURN_IN, CashbookDirection.IN, method, tot, pr.id, pr.returnNumber, request.reference, po.supplierName, request.reason))
      }
      AppResult.Success(pr)
    }

    override suspend fun recordExpense(session: AuthSession, store: Store, request: RecordExpenseRequest): AppResult<Pair<ExpenseRecord, CashbookEntry>> = mutex.withLock {
      val seq = idSeq++
      val exp = ExpenseRecord("exp_$seq", store.id, request.branchId, "Main Branch", "EXP-MAIN-$seq", request.category, request.vendorName, request.description, request.amountCents, request.paymentMethod, request.reference, store.currencyCode, session.user.uid, session.user.email, request.idempotencyKey)
      expenses.add(0, exp)
      val cb = CashbookEntry("cb_$seq", store.id, request.branchId, "Main Branch", "", CashbookEntryType.EXPENSE_OUT, CashbookDirection.OUT, request.paymentMethod, request.amountCents, exp.id, exp.expenseNumber, request.reference, request.vendorName, request.description)
      cashbook.add(0, cb)
      AppResult.Success(exp to cb)
    }

    override suspend fun recordCashbookAdjustment(session: AuthSession, store: Store, request: RecordCashbookAdjustmentRequest): AppResult<CashbookEntry> = mutex.withLock {
      val seq = idSeq++
      val dir = if (request.entryType == CashbookEntryType.CASH_OUT) CashbookDirection.OUT else CashbookDirection.IN
      val cb = CashbookEntry("cb_$seq", store.id, request.branchId, "Main Branch", request.businessDate, request.entryType, dir, request.method, request.amountCents, "cb_$seq", "ADJ-$seq", request.transactionReference, request.counterpartyName, request.note)
      cashbook.add(0, cb)
      AppResult.Success(cb)
    }

    override suspend fun closeDailyRegister(session: AuthSession, store: Store, request: CloseDailyRegisterRequest): AppResult<DailyClosingRecord> = mutex.withLock {
      val cashIn = cashbook.filter { it.branchId == request.branchId && it.method == PaymentMethod.CASH && it.entryType != CashbookEntryType.OPENING_FLOAT && it.direction == CashbookDirection.IN }.sumOf { it.amountCents }
      val cashOut = cashbook.filter { it.branchId == request.branchId && it.method == PaymentMethod.CASH && it.direction == CashbookDirection.OUT }.sumOf { it.amountCents }
      val expected = request.openingCashCents + cashIn - cashOut
      val variance = request.countedCashCents - expected
      val closing = DailyClosingRecord(
        id = "close_${request.branchId}_${request.businessDate}",
        storeId = store.id,
        branchId = request.branchId,
        branchName = "Main Branch",
        branchCode = "MAIN",
        closingNumber = "CLOSE-MAIN-${request.businessDate.replace("-", "")}",
        businessDate = request.businessDate,
        openingCashCents = request.openingCashCents,
        cashInCents = cashIn,
        cashOutCents = cashOut,
        expectedCashCents = expected,
        countedCashCents = request.countedCashCents,
        varianceCents = variance,
        entryCount = cashbook.size,
        currencyCode = store.currencyCode,
        note = request.note,
      )
      closings.add(0, closing)
      AppResult.Success(closing)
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
    override suspend fun upsertCustomer(session: AuthSession, store: Store, customerId: String?, name: String, phone: String, email: String, address: String, defaultPricingTier: PricingTier, creditLimitCents: Long, notes: String, isActive: Boolean): AppResult<Customer> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun createSale(session: AuthSession, store: Store, request: CreateSaleRequest): AppResult<SaleInvoice> = AppResult.Failure(AppError.NotFound("Unused"))
    override suspend fun recordCustomerPayment(session: AuthSession, store: Store, customerId: String, invoiceId: String?, amountCents: Long, method: PaymentMethod, reference: String, note: String, idempotencyKey: String, allocations: List<PaymentAllocationInput>): AppResult<Triple<Customer, CustomerLedgerEntry, SaleInvoice?>> = AppResult.Failure(AppError.NotFound("Unused"))
  }
}
