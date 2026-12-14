package com.thsms.shared.business

import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.data.repository.CatalogRepositoryImpl
import com.thsms.shared.database.SqlDriverFactory
import com.thsms.shared.database.ThsmsLocalDataSource
import com.thsms.shared.domain.gateway.CatalogGateway
import com.thsms.shared.domain.gateway.CloudFunctionsGateway
import com.thsms.shared.domain.model.AppDestination
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.AuthUser
import com.thsms.shared.domain.model.BarcodeFormat
import com.thsms.shared.domain.model.Branch
import com.thsms.shared.domain.model.Brand
import com.thsms.shared.domain.model.CashbookEntry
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
import com.thsms.shared.domain.model.EmployeeRole
import com.thsms.shared.domain.model.ExpenseRecord
import com.thsms.shared.domain.model.InventoryBalance
import com.thsms.shared.domain.model.InventoryMovement
import com.thsms.shared.domain.model.PaymentAllocationInput
import com.thsms.shared.domain.model.PaymentMethod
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
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CatalogAndBarcodeTests {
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
  fun `ean13 check digit validation and 95-module encoding match GS1 vectors`() {
    assertEquals(1, BarcodeEngine.computeEan13CheckDigit("400638133393"))
    assertEquals(7, BarcodeEngine.computeEan13CheckDigit("590123412345"))
    assertEquals("4006381333931", BarcodeEngine.completeEan13("400638133393"))
    assertTrue(BarcodeEngine.isValidEan13("4006381333931"))
    assertTrue(BarcodeEngine.isValidEan13("5901234123457"))
    assertFalse(BarcodeEngine.isValidEan13("4006381333939"))
    assertFalse(BarcodeEngine.isValidEan13("123"))

    val modules = BarcodeEngine.encodeEan13Modules("4006381333931")
    assertEquals(95, modules.size)
    // Start guard 101
    assertEquals(listOf(true, false, true), modules.subList(0, 3))
    // Center guard 01010
    assertEquals(listOf(false, true, false, true, false), modules.subList(45, 50))
    // End guard 101
    assertEquals(listOf(true, false, true), modules.subList(92, 95))

    val first = BarcodeEngine.generateValidEan13("MAIN_01", 1)
    assertTrue(BarcodeEngine.isValidEan13(first))
    val second = BarcodeEngine.generateValidEan13("MAIN_01", 1, existingBarcodes = setOf(first))
    assertTrue(BarcodeEngine.isValidEan13(second))
    assertNotEquals(first, second)
  }

  @Test
  fun `code128 generation and encoding produce valid non-empty bar modules`() {
    assertTrue(BarcodeEngine.isValidCode128("THS-ESP-001"))
    assertFalse(BarcodeEngine.isValidCode128(""))
    assertFalse(BarcodeEngine.isValidCode128("A".repeat(49)))

    val first = BarcodeEngine.generateCode128Value("MAIN_01", "MAIN-BEV-001")
    val second = BarcodeEngine.generateCode128Value("MAIN_01", "MAIN-BEV-001", existingBarcodes = setOf(first))
    assertNotEquals(first, second)

    val encoded = BarcodeEngine.encodeModules(first, BarcodeFormat.CODE_128)
    assertNotNull(encoded)
    assertTrue(encoded.modules.isNotEmpty())
    // Stop pattern ends with final 2-module bar and total module count matches 11n + 35
    assertEquals((first.length * 11) + 35, encoded.modules.size)
  }

  @Test
  fun `sku generator normalizes tokens and increments on collision`() {
    val first = SkuGenerator.generate("MAIN_01", "BEV", "ACME", "Espresso Beans", emptySet())
    assertEquals("MAIN-BEV-ACME-ESPBEA-001", first)
    val second = SkuGenerator.generate("MAIN_01", "BEV", "ACME", "Espresso Beans", setOf(first))
    assertEquals("MAIN-BEV-ACME-ESPBEA-002", second)
  }

  @Test
  fun `csv codec rejects duplicate barcodes and neutralizes formula injection`() {
    val csvInput = """
      sku,name,category,brand,barcode,barcode_format,unit_price,cost_price,currency,stock_qty,reorder_point,location
      SKU-001,Whole Bean Coffee,Beverages,Acme,4006381333931,EAN_13,18.50,9.00,USD,20,5,A1
      SKU-002,Duplicate Barcode Item,Beverages,Acme,4006381333931,EAN_13,12.00,6.00,USD,10,2,A2
      SKU-003,Bad Checksum Item,Beverages,Acme,4006381333939,EAN_13,12.00,6.00,USD,10,2,A3
    """.trimIndent()

    val parsed = CsvCatalogCodec.parseProductsCsv(
      csvText = csvInput,
      storeCode = "MAIN",
      defaultCurrency = "USD",
    )
    assertEquals(1, parsed.validRows.size)
    assertEquals(2, parsed.errors.size)
    assertTrue(parsed.errors[0].reason.contains("Duplicate barcode", ignoreCase = true))
    assertTrue(parsed.errors[1].reason.contains("EAN-13", ignoreCase = true))

    val maliciousProduct = Product(
      id = "p1",
      storeId = "s1",
      sku = "SKU-9",
      name = "=CMD('calc')",
      barcode = "THS-99",
      barcodeFormat = BarcodeFormat.CODE_128,
      unitPriceCents = 500,
    )
    val exported = CsvCatalogCodec.exportProductsToCsv(listOf(maliciousProduct))
    assertTrue(exported.contains("'=CMD('calc')"))
  }

  @Test
  fun `keyboard wedge detector captures fast burst scans and ignores slow manual typing`() {
    val detector = KeyboardWedgeScannerDetector(maxInterKeyDelayMs = 80L, minBarcodeLength = 4)
    var t = 1000L
    "4006381333931".forEach { ch ->
      assertNull(detector.onCharacter(ch, t))
      t += 12L
    }
    assertEquals("4006381333931", detector.onCharacter('\n', t))

    // Slow typing should reset and not emit a barcode
    t = 5000L
    "12345".forEach { ch ->
      assertNull(detector.onCharacter(ch, t))
      t += 220L
    }
    assertNull(detector.onTerminator(t))
  }

  @Test
  fun `role capabilities allow catalog management only for owner manager and inventory clerk`() {
    assertTrue(RoleNavigationResolver.resolve(EmployeeRole.OWNER).canManageCatalog)
    assertTrue(RoleNavigationResolver.resolve(EmployeeRole.MANAGER).canManageCatalog)
    assertTrue(RoleNavigationResolver.resolve(EmployeeRole.INVENTORY_CLERK).canManageCatalog)
    assertFalse(RoleNavigationResolver.resolve(EmployeeRole.CASHIER).canManageCatalog)
    assertFalse(RoleNavigationResolver.resolve(EmployeeRole.VIEWER).canManageCatalog)
    assertTrue(AppDestination.CATALOG in RoleNavigationResolver.resolve(EmployeeRole.CASHIER).allowedDestinations)
  }

  @Test
  fun `coordinator detects duplicate barcodes, supports lookup, price history, and stock init`() = runTest(testDispatcher) {
    val dispatchers = AppDispatchers(testDispatcher, testDispatcher, testDispatcher)
    val local = ThsmsLocalDataSource(SqlDriverFactory.inMemory(), dispatchers)
    val gateway = InMemoryCatalogGateway()
    val functions = UnavailableFunctionsGateway()
    val repo = CatalogRepositoryImpl(gateway, functions, local)
    val coordinator = ThsmsCatalogCoordinator(repo, dispatchers)

    val session = AuthSession(
      user = AuthUser(uid = "uid_1", email = "clerk@thsms.dev", displayName = "Clerk"),
      idToken = "tok",
      refreshToken = "ref",
      expiresAtEpochMs = 9_999_999_999_999L,
      environment = EnvironmentMode.DEV,
      platformLabel = "Test",
    )
    val store = Store(
      id = "store_1",
      name = "Main Store",
      code = "MAIN",
      currencyCode = "USD",
      timezone = "UTC",
      ownerUid = "uid_1",
      environment = EnvironmentMode.DEV,
      memberUids = listOf("uid_1"),
    )

    coordinator.bindStore(session, store)
    advanceUntilIdle()

    coordinator.saveProduct(
      session,
      store,
      ProductUpsertInput(
        sku = "MAIN-COF-001",
        name = "House Roast",
        barcode = "4006381333931",
        barcodeFormat = BarcodeFormat.EAN_13,
        unitPriceCents = 1599L,
        costPriceCents = 800L,
        currencyCode = "USD",
        initialStockQty = 12,
        reorderPoint = 4,
        stockLocation = "Shelf A",
      ),
    )
    advanceUntilIdle()
    assertEquals(1, coordinator.state.value.products.size)
    val saved = coordinator.state.value.products.first()

    // Duplicate barcode on another product MUST fail with validation banner
    coordinator.saveProduct(
      session,
      store,
      ProductUpsertInput(
        sku = "MAIN-COF-002",
        name = "Another Roast",
        barcode = "4006381333931",
        barcodeFormat = BarcodeFormat.EAN_13,
        unitPriceCents = 1799L,
        costPriceCents = 900L,
        currencyCode = "USD",
      ),
    )
    advanceUntilIdle()
    assertEquals(1, coordinator.state.value.products.size)
    assertTrue(coordinator.state.value.bannerError?.contains("4006381333931") == true)

    // Barcode uniqueness check allows same product ID, blocks different product ID
    val sameProdUnique = assertIs<AppResult.Success<Boolean>>(
      coordinator.checkBarcodeUnique(session, store, "4006381333931", saved.id)
    )
    assertTrue(sameProdUnique.value)
    val otherProdUnique = assertIs<AppResult.Success<Boolean>>(
      coordinator.checkBarcodeUnique(session, store, "4006381333931", null)
    )
    assertFalse(otherProdUnique.value)

    // Lookup by barcode finds the product and loads price history
    coordinator.handleScannedBarcodeLookup(session, store, "4006381333931")
    advanceUntilIdle()
    assertEquals(saved.id, coordinator.state.value.highlightedProductId)
    assertEquals(1, coordinator.state.value.selectedPriceHistory.size)

    // Stock initialization updates quantity and records audit entry
    coordinator.initializeProductStock(session, store, saved, quantity = 50, reorderPoint = 10, location = "Vault 2", note = "Restock")
    advanceUntilIdle()
    val updated = coordinator.state.value.products.first { it.id == saved.id }
    assertEquals(50, updated.currentStockQty)
    assertEquals("Vault 2", updated.stockLocation)
    assertTrue(coordinator.state.value.stockInitializations.any { it.productId == saved.id && it.quantity == 50 })
  }

  private class UnavailableFunctionsGateway : CloudFunctionsGateway {
    override suspend fun allocateSku(session: AuthSession, storeId: String, storeCode: String, categoryCode: String?, brandCode: String?, productName: String): AppResult<String> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun upsertProductWithBarcodeCheck(session: AuthSession, store: Store, input: ProductUpsertInput): AppResult<Product> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun lookupProductByBarcode(session: AuthSession, storeId: String, barcode: String): AppResult<Product?> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun importCatalogCsvBatch(session: AuthSession, store: Store, rows: List<ProductUpsertInput>): AppResult<CsvImportSummary> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun initializeProductStock(session: AuthSession, storeId: String, productId: String, quantity: Int, reorderPoint: Int, location: String, note: String): AppResult<Pair<Product, StockInitializationRecord>> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun upsertBranch(session: AuthSession, store: Store, branchId: String?, code: String, name: String, address: String, isDefault: Boolean, isActive: Boolean): AppResult<Branch> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun receiveInventoryStock(session: AuthSession, store: Store, branchId: String, productId: String, qtyScaled: Long, unitCostCents: Long, reorderPointScaled: Long?, unitOfMeasure: UnitOfMeasure, note: String, idempotencyKey: String): AppResult<Pair<InventoryBalance, InventoryMovement>> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun adjustInventoryStock(session: AuthSession, store: Store, branchId: String, productId: String, deltaScaled: Long, unitOfMeasure: UnitOfMeasure, reason: String, note: String, idempotencyKey: String): AppResult<Pair<InventoryBalance, InventoryMovement>> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun recordDamagedStock(session: AuthSession, store: Store, branchId: String, productId: String, qtyScaled: Long, deductFromOnHand: Boolean, unitOfMeasure: UnitOfMeasure, reason: String, note: String, idempotencyKey: String): AppResult<Pair<InventoryBalance, InventoryMovement>> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun submitStockCount(session: AuthSession, store: Store, branchId: String, productId: String, countedScaled: Long, unitOfMeasure: UnitOfMeasure, note: String, idempotencyKey: String): AppResult<Triple<InventoryBalance, StockCountRecord, InventoryMovement?>> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun transferInventoryStock(session: AuthSession, store: Store, fromBranchId: String, toBranchId: String, productId: String, qtyScaled: Long, note: String, idempotencyKey: String): AppResult<Triple<StockTransferRecord, InventoryBalance, InventoryBalance>> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun reconcileBranchInventory(session: AuthSession, store: Store, branchId: String): AppResult<ReconciliationReport> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun upsertCustomer(session: AuthSession, store: Store, customerId: String?, name: String, phone: String, email: String, address: String, defaultPricingTier: PricingTier, creditLimitCents: Long, notes: String, isActive: Boolean): AppResult<Customer> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun createSale(session: AuthSession, store: Store, request: CreateSaleRequest): AppResult<SaleInvoice> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun recordCustomerPayment(session: AuthSession, store: Store, customerId: String, invoiceId: String?, amountCents: Long, method: PaymentMethod, reference: String, note: String, idempotencyKey: String, allocations: List<PaymentAllocationInput>): AppResult<Triple<Customer, CustomerLedgerEntry, SaleInvoice?>> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun upsertSupplier(session: AuthSession, store: Store, supplierId: String?, name: String, contactName: String, phone: String, email: String, address: String, taxId: String, paymentTermsDays: Int, notes: String, isActive: Boolean): AppResult<Supplier> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun createPurchaseOrder(session: AuthSession, store: Store, request: CreatePurchaseOrderRequest): AppResult<PurchaseOrder> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun receivePurchaseOrder(session: AuthSession, store: Store, request: ReceivePurchaseOrderRequest): AppResult<Pair<PurchaseOrder, SupplierInvoice?>> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun cancelPurchaseOrder(session: AuthSession, store: Store, purchaseOrderId: String, reason: String): AppResult<PurchaseOrder> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun createSupplierInvoice(session: AuthSession, store: Store, request: CreateSupplierInvoiceRequest): AppResult<Triple<SupplierInvoice, Supplier, SupplierLedgerEntry>> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun recordSupplierPayment(session: AuthSession, store: Store, request: RecordSupplierPaymentRequest): AppResult<Triple<SupplierPaymentRecord, Supplier, SupplierLedgerEntry>> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun createSalesReturn(session: AuthSession, store: Store, request: CreateSalesReturnRequest): AppResult<SalesReturnRecord> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun createPurchaseReturn(session: AuthSession, store: Store, request: CreatePurchaseReturnRequest): AppResult<PurchaseReturnRecord> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun recordExpense(session: AuthSession, store: Store, request: RecordExpenseRequest): AppResult<Pair<ExpenseRecord, CashbookEntry>> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun recordCashbookAdjustment(session: AuthSession, store: Store, request: RecordCashbookAdjustmentRequest): AppResult<CashbookEntry> =
      AppResult.Failure(AppError.NotFound("Not deployed"))

    override suspend fun closeDailyRegister(session: AuthSession, store: Store, request: CloseDailyRegisterRequest): AppResult<DailyClosingRecord> =
      AppResult.Failure(AppError.NotFound("Not deployed"))
  }

  private class InMemoryCatalogGateway : CatalogGateway {
    private val categories = mutableListOf<ProductCategory>()
    private val brands = mutableListOf<Brand>()
    private val products = mutableListOf<Product>()
    private val history = mutableListOf<PriceHistoryEntry>()
    private val stockInits = mutableListOf<StockInitializationRecord>()

    override suspend fun fetchCatalogSnapshot(session: AuthSession, store: Store): AppResult<CatalogSyncSnapshot> =
      AppResult.Success(CatalogSyncSnapshot(categories.toList(), brands.toList(), products.toList(), emptyList(), stockInits.toList()))

    override suspend fun upsertCategory(session: AuthSession, store: Store, categoryId: String?, name: String, code: String, description: String): AppResult<ProductCategory> {
      val item = ProductCategory(categoryId ?: "cat_${categories.size + 1}", store.id, name, code, description, store.memberUids)
      categories.removeAll { it.id == item.id }
      categories.add(item)
      return AppResult.Success(item)
    }

    override suspend fun deleteCategory(session: AuthSession, store: Store, categoryId: String): AppResult<Unit> {
      categories.removeAll { it.id == categoryId }
      return AppResult.Success(Unit)
    }

    override suspend fun upsertBrand(session: AuthSession, store: Store, brandId: String?, name: String, code: String): AppResult<Brand> {
      val item = Brand(brandId ?: "br_${brands.size + 1}", store.id, name, code, store.memberUids)
      brands.removeAll { it.id == item.id }
      brands.add(item)
      return AppResult.Success(item)
    }

    override suspend fun deleteBrand(session: AuthSession, store: Store, brandId: String): AppResult<Unit> {
      brands.removeAll { it.id == brandId }
      return AppResult.Success(Unit)
    }

    override suspend fun isBarcodeAvailable(session: AuthSession, storeId: String, barcode: String, excludingProductId: String?): AppResult<Boolean> {
      val match = products.firstOrNull { it.storeId == storeId && it.barcode == barcode }
      return AppResult.Success(match == null || match.id == excludingProductId)
    }

    override suspend fun upsertProduct(session: AuthSession, store: Store, input: ProductUpsertInput, existingProduct: Product?): AppResult<Product> {
      val id = existingProduct?.id ?: "prod_${products.size + 1}"
      val item = Product(
        id = id,
        storeId = store.id,
        sku = input.sku,
        name = input.name,
        description = input.description,
        categoryId = input.categoryId,
        categoryName = input.categoryName,
        brandId = input.brandId,
        brandName = input.brandName,
        barcode = input.barcode,
        barcodeFormat = input.barcodeFormat,
        unitPriceCents = input.unitPriceCents,
        costPriceCents = input.costPriceCents,
        currencyCode = input.currencyCode,
        initialStockQty = existingProduct?.initialStockQty ?: input.initialStockQty,
        currentStockQty = existingProduct?.currentStockQty ?: input.initialStockQty,
        reorderPoint = input.reorderPoint,
        stockLocation = input.stockLocation,
        stockInitialized = input.initialStockQty > 0 || input.stockLocation.isNotBlank(),
      )
      products.removeAll { it.id == id }
      products.add(item)
      history.add(
        PriceHistoryEntry(
          id = "ph_${history.size + 1}",
          storeId = store.id,
          productId = id,
          sku = item.sku,
          previousPriceCents = existingProduct?.unitPriceCents ?: 0L,
          newPriceCents = item.unitPriceCents,
          previousCostCents = existingProduct?.costPriceCents ?: 0L,
          newCostCents = item.costPriceCents,
          currencyCode = item.currencyCode,
          reason = input.priceChangeReason,
          changedByUid = session.user.uid,
          changedByEmail = session.user.email,
        )
      )
      return AppResult.Success(item)
    }

    override suspend fun deleteProduct(session: AuthSession, store: Store, product: Product): AppResult<Unit> {
      products.removeAll { it.id == product.id }
      return AppResult.Success(Unit)
    }

    override suspend fun lookupProductByBarcode(session: AuthSession, storeId: String, barcode: String): AppResult<Product?> =
      AppResult.Success(products.firstOrNull { it.storeId == storeId && it.barcode == barcode })

    override suspend fun fetchPriceHistory(session: AuthSession, store: Store, productId: String): AppResult<List<PriceHistoryEntry>> =
      AppResult.Success(history.filter { it.productId == productId })

    override suspend fun initializeStock(session: AuthSession, store: Store, product: Product, quantity: Int, reorderPoint: Int, location: String, note: String): AppResult<Pair<Product, StockInitializationRecord>> {
      val updated = product.copy(initialStockQty = quantity, currentStockQty = quantity, reorderPoint = reorderPoint, stockLocation = location, stockInitialized = true)
      products.removeAll { it.id == product.id }
      products.add(updated)
      val rec = StockInitializationRecord("si_${stockInits.size + 1}", store.id, product.id, product.sku, quantity, reorderPoint, location, note, session.user.uid, session.user.email)
      stockInits.add(rec)
      return AppResult.Success(updated to rec)
    }
  }
}
