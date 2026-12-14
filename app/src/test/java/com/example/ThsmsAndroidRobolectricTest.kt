package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.di.buildAndroidFirebaseConfig
import com.thsms.shared.business.ThsmsAppState
import com.thsms.shared.core.FirebaseEnvironmentConfig
import com.thsms.shared.domain.model.SessionState
import com.thsms.shared.ui.screens.LoginScreen
import com.thsms.shared.ui.theme.ThsmsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ThsmsAndroidRobolectricTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun `android Firebase config matches shared project and database ID`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val config = buildAndroidFirebaseConfig(context)
    assertEquals(FirebaseEnvironmentConfig.DEFAULT_PROJECT_ID, config.projectId)
    assertEquals(FirebaseEnvironmentConfig.DEFAULT_FIRESTORE_DATABASE_ID, config.firestoreDatabaseId)
    assertTrue(context.getString(R.string.default_web_client_id).isNotBlank())
  }

  @Test
  fun `login screen renders Email Password fields, Create Account toggle, and Google Sign-In`() {
    composeTestRule.setContent {
      ThsmsTheme {
        LoginScreen(
          state = ThsmsAppState(
            sessionState = SessionState.Unauthenticated(),
            platformName = "Android",
            supportsBrowserOAuth = false,
          ),
          onSelectEnvironment = {},
          onSignIn = {},
          onEmailPasswordSignIn = { _, _ -> },
          onEmailPasswordSignUp = { _, _, _, _ -> },
          onSendPasswordReset = {},
          onDismissBanner = {},
        )
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("auth_email_input").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("auth_password_input").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("email_password_submit_button").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("google_sign_in_button").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("auth_mode_create_account").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("toggle_environment_options").performScrollTo().assertIsDisplayed()
  }

  @Test
  fun `barcode preview and retail label card render valid EAN-13 and Code 128`() {
    composeTestRule.setContent {
      ThsmsTheme {
        com.thsms.shared.ui.components.RetailBarcodeLabelCard(
          label = com.thsms.shared.domain.model.BarcodeLabelSpec(
            storeName = "Main Store",
            productName = "Single Origin Espresso",
            sku = "MAIN-BEV-001",
            barcode = "4006381333931",
            barcodeFormat = com.thsms.shared.domain.model.BarcodeFormat.EAN_13,
            priceFormatted = "$18.50",
          ),
        )
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("retail_barcode_label_card").assertIsDisplayed()
    composeTestRule.onNodeWithTag("barcode_canvas_preview").assertIsDisplayed()
  }

  @Test
  fun `inventory screen displays branch selector, valuation, fractional units, and low stock badge`() {
    val dispatchers = com.thsms.shared.core.AppDispatchers(
      main = kotlinx.coroutines.Dispatchers.Unconfined,
      io = kotlinx.coroutines.Dispatchers.Unconfined,
      default = kotlinx.coroutines.Dispatchers.Unconfined,
    )
    val localCore = com.thsms.shared.database.ThsmsLocalDataSource(
      com.thsms.shared.database.SqlDriverFactory(ApplicationProvider.getApplicationContext()),
      dispatchers,
    )
    val localInv = com.thsms.shared.database.ThsmsInventoryLocalDataSource(localCore, dispatchers)

    val user = com.thsms.shared.domain.model.AuthUser("u1", "clerk@thsms.dev", "Inventory Clerk")
    val session = com.thsms.shared.domain.model.AuthSession(
      user = user,
      idToken = "jwt_1",
      refreshToken = "ref_1",
      expiresAtEpochMs = Long.MAX_VALUE,
      environment = com.thsms.shared.core.EnvironmentMode.DEV,
      platformLabel = "Android",
    )
    val store = com.thsms.shared.domain.model.Store("store_1", "Main Store", "MAIN", "USD", "UTC", "u1", com.thsms.shared.core.EnvironmentMode.DEV, initialized = true, memberUids = listOf("u1"))
    val branch = com.thsms.shared.domain.model.Branch("br_1", "store_1", "MAIN", "Main Warehouse", "Dock 1", isDefault = true, isActive = true)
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
      reorderPointScaled = 30_000L,
      weightedAvgCostCents = 1200L,
      valuationCents = 3000L,
      currencyCode = "USD",
      isLowStock = true,
    )

    val snapshot = com.thsms.shared.domain.model.InventorySyncSnapshot(
      branches = listOf(branch),
      balances = listOf(balance),
    )

    val readGateway = object : com.thsms.shared.domain.gateway.InventoryReadGateway {
      override suspend fun fetchInventorySnapshot(
        session: com.thsms.shared.domain.model.AuthSession,
        store: com.thsms.shared.domain.model.Store,
      ): com.thsms.shared.core.AppResult<com.thsms.shared.domain.model.InventorySyncSnapshot> =
        com.thsms.shared.core.AppResult.Success(snapshot)
    }

    val fnGateway = object : com.thsms.shared.domain.gateway.CloudFunctionsGateway {
      private fun err() = com.thsms.shared.core.AppResult.Failure(com.thsms.shared.core.AppError.NotFound("Stub"))
      override suspend fun allocateSku(session: com.thsms.shared.domain.model.AuthSession, storeId: String, storeCode: String, categoryCode: String?, brandCode: String?, productName: String) = err()
      override suspend fun upsertProductWithBarcodeCheck(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, input: com.thsms.shared.domain.model.ProductUpsertInput) = err()
      override suspend fun lookupProductByBarcode(session: com.thsms.shared.domain.model.AuthSession, storeId: String, barcode: String) = err()
      override suspend fun importCatalogCsvBatch(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, rows: List<com.thsms.shared.domain.model.ProductUpsertInput>) = err()
      override suspend fun initializeProductStock(session: com.thsms.shared.domain.model.AuthSession, storeId: String, productId: String, quantity: Int, reorderPoint: Int, location: String, note: String) = err()
      override suspend fun upsertBranch(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String?, code: String, name: String, address: String, isDefault: Boolean, isActive: Boolean) = err()
      override suspend fun receiveInventoryStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String, productId: String, qtyScaled: Long, unitCostCents: Long, reorderPointScaled: Long?, unitOfMeasure: com.thsms.shared.domain.model.UnitOfMeasure, note: String, idempotencyKey: String) = err()
      override suspend fun adjustInventoryStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String, productId: String, deltaScaled: Long, unitOfMeasure: com.thsms.shared.domain.model.UnitOfMeasure, reason: String, note: String, idempotencyKey: String) = err()
      override suspend fun recordDamagedStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String, productId: String, qtyScaled: Long, deductFromOnHand: Boolean, unitOfMeasure: com.thsms.shared.domain.model.UnitOfMeasure, reason: String, note: String, idempotencyKey: String) = err()
      override suspend fun submitStockCount(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String, productId: String, countedScaled: Long, unitOfMeasure: com.thsms.shared.domain.model.UnitOfMeasure, note: String, idempotencyKey: String) = err()
      override suspend fun transferInventoryStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, fromBranchId: String, toBranchId: String, productId: String, qtyScaled: Long, note: String, idempotencyKey: String) = err()
      override suspend fun reconcileBranchInventory(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String) = err()
      override suspend fun upsertCustomer(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, customerId: String?, name: String, phone: String, email: String, address: String, defaultPricingTier: com.thsms.shared.domain.model.PricingTier, creditLimitCents: Long, notes: String, isActive: Boolean) = err()
      override suspend fun createSale(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreateSaleRequest) = err()
      override suspend fun recordCustomerPayment(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, customerId: String, invoiceId: String?, amountCents: Long, method: com.thsms.shared.domain.model.PaymentMethod, reference: String, note: String, idempotencyKey: String, allocations: List<com.thsms.shared.domain.model.PaymentAllocationInput>) = err()
      override suspend fun upsertSupplier(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, supplierId: String?, name: String, contactName: String, phone: String, email: String, address: String, taxId: String, paymentTermsDays: Int, notes: String, isActive: Boolean) = err()
      override suspend fun createPurchaseOrder(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreatePurchaseOrderRequest) = err()
      override suspend fun receivePurchaseOrder(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.ReceivePurchaseOrderRequest) = err()
      override suspend fun cancelPurchaseOrder(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, purchaseOrderId: String, reason: String) = err()
      override suspend fun createSupplierInvoice(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreateSupplierInvoiceRequest) = err()
      override suspend fun recordSupplierPayment(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.RecordSupplierPaymentRequest) = err()
      override suspend fun createSalesReturn(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreateSalesReturnRequest) = err()
      override suspend fun createPurchaseReturn(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreatePurchaseReturnRequest) = err()
      override suspend fun recordExpense(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.RecordExpenseRequest) = err()
      override suspend fun recordCashbookAdjustment(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.RecordCashbookAdjustmentRequest) = err()
      override suspend fun closeDailyRegister(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CloseDailyRegisterRequest) = err()
    }

    val invCoordinator = com.thsms.shared.business.ThsmsInventoryCoordinator(
      com.thsms.shared.data.repository.InventoryRepositoryImpl(readGateway, fnGateway, localInv),
      dispatchers,
    )
    val catCoordinator = com.thsms.shared.business.ThsmsCatalogCoordinator(
      com.thsms.shared.data.repository.CatalogRepositoryImpl(
        catalogGateway = object : com.thsms.shared.domain.gateway.CatalogGateway {
          private fun err() = com.thsms.shared.core.AppResult.Failure(com.thsms.shared.core.AppError.NotFound("Stub"))
          override suspend fun fetchCatalogSnapshot(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store) =
            com.thsms.shared.core.AppResult.Success(com.thsms.shared.domain.model.CatalogSyncSnapshot())
          override suspend fun upsertCategory(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, categoryId: String?, name: String, code: String, description: String) = err()
          override suspend fun deleteCategory(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, categoryId: String) = err()
          override suspend fun upsertBrand(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, brandId: String?, name: String, code: String) = err()
          override suspend fun deleteBrand(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, brandId: String) = err()
          override suspend fun isBarcodeAvailable(session: com.thsms.shared.domain.model.AuthSession, storeId: String, barcode: String, excludingProductId: String?) = com.thsms.shared.core.AppResult.Success(true)
          override suspend fun upsertProduct(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, input: com.thsms.shared.domain.model.ProductUpsertInput, existingProduct: com.thsms.shared.domain.model.Product?) = err()
          override suspend fun deleteProduct(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, product: com.thsms.shared.domain.model.Product) = err()
          override suspend fun lookupProductByBarcode(session: com.thsms.shared.domain.model.AuthSession, storeId: String, barcode: String) = com.thsms.shared.core.AppResult.Success(null)
          override suspend fun fetchPriceHistory(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, productId: String) = com.thsms.shared.core.AppResult.Success(emptyList<com.thsms.shared.domain.model.PriceHistoryEntry>())
          override suspend fun initializeStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, product: com.thsms.shared.domain.model.Product, quantity: Int, reorderPoint: Int, location: String, note: String) = err()
        },
        cloudFunctionsGateway = fnGateway,
        localDataSource = localCore,
      ),
      dispatchers,
    )
    invCoordinator.bindStore(session, store)

    val membership = com.thsms.shared.domain.model.EmployeeMembership(
      id = "u1",
      storeId = "store_1",
      userId = "u1",
      email = "clerk@thsms.dev",
      displayName = "Inventory Clerk",
      role = com.thsms.shared.domain.model.EmployeeRole.INVENTORY_CLERK,
      status = com.thsms.shared.domain.model.MembershipStatus.ACTIVE,
      invitedByUid = "u1",
    )
    val authState = SessionState.Authenticated(
      session = session,
      profile = com.thsms.shared.domain.model.UserProfile("u1", "clerk@thsms.dev", "Inventory Clerk"),
      availableStores = listOf(store),
      activeStore = store,
      activeMembership = membership,
      capabilities = com.thsms.shared.business.RoleNavigationResolver.resolve(membership.role),
    )

    composeTestRule.setContent {
      ThsmsTheme {
        com.thsms.shared.ui.screens.InventoryScreen(
          authState = authState,
          inventoryCoordinator = invCoordinator,
          catalogCoordinator = catCoordinator,
        )
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("branch_chip_MAIN").assertIsDisplayed()
    composeTestRule.onNodeWithTag("inventory_total_valuation").assertIsDisplayed()
    composeTestRule.onNodeWithTag("inventory_low_stock_chip").assertIsDisplayed()
    composeTestRule.onNodeWithTag("inventory_balance_card_prod_1").assertIsDisplayed()
    composeTestRule.onNodeWithTag("inventory_receive_button").assertIsDisplayed()
  }

  @Test
  fun `pos screen renders register tabs, search, branch chips, and invoice PDF generator`() {
    val dispatchers = com.thsms.shared.core.AppDispatchers(
      main = kotlinx.coroutines.Dispatchers.Unconfined,
      io = kotlinx.coroutines.Dispatchers.Unconfined,
      default = kotlinx.coroutines.Dispatchers.Unconfined,
    )
    val localCore = com.thsms.shared.database.ThsmsLocalDataSource(
      com.thsms.shared.database.SqlDriverFactory(ApplicationProvider.getApplicationContext()),
      dispatchers,
    )
    val localInv = com.thsms.shared.database.ThsmsInventoryLocalDataSource(localCore, dispatchers)
    val localPos = com.thsms.shared.database.ThsmsPosLocalDataSource(localCore, dispatchers)

    val user = com.thsms.shared.domain.model.AuthUser("u1", "cashier@thsms.dev", "Cashier")
    val session = com.thsms.shared.domain.model.AuthSession(
      user = user,
      idToken = "jwt_1",
      refreshToken = "ref_1",
      expiresAtEpochMs = Long.MAX_VALUE,
      environment = com.thsms.shared.core.EnvironmentMode.DEV,
      platformLabel = "Android",
    )
    val store = com.thsms.shared.domain.model.Store("store_1", "Main Store", "MAIN", "USD", "UTC", "u1", com.thsms.shared.core.EnvironmentMode.DEV, initialized = true, memberUids = listOf("u1"))
    val branch = com.thsms.shared.domain.model.Branch("br_1", "store_1", "MAIN", "Main Register", "Front", isDefault = true, isActive = true)

    val fnGateway = object : com.thsms.shared.domain.gateway.CloudFunctionsGateway {
      private fun err() = com.thsms.shared.core.AppResult.Failure(com.thsms.shared.core.AppError.NotFound("Stub"))
      override suspend fun allocateSku(session: com.thsms.shared.domain.model.AuthSession, storeId: String, storeCode: String, categoryCode: String?, brandCode: String?, productName: String) = err()
      override suspend fun upsertProductWithBarcodeCheck(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, input: com.thsms.shared.domain.model.ProductUpsertInput) = err()
      override suspend fun lookupProductByBarcode(session: com.thsms.shared.domain.model.AuthSession, storeId: String, barcode: String) = err()
      override suspend fun importCatalogCsvBatch(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, rows: List<com.thsms.shared.domain.model.ProductUpsertInput>) = err()
      override suspend fun initializeProductStock(session: com.thsms.shared.domain.model.AuthSession, storeId: String, productId: String, quantity: Int, reorderPoint: Int, location: String, note: String) = err()
      override suspend fun upsertBranch(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String?, code: String, name: String, address: String, isDefault: Boolean, isActive: Boolean) = err()
      override suspend fun receiveInventoryStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String, productId: String, qtyScaled: Long, unitCostCents: Long, reorderPointScaled: Long?, unitOfMeasure: com.thsms.shared.domain.model.UnitOfMeasure, note: String, idempotencyKey: String) = err()
      override suspend fun adjustInventoryStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String, productId: String, deltaScaled: Long, unitOfMeasure: com.thsms.shared.domain.model.UnitOfMeasure, reason: String, note: String, idempotencyKey: String) = err()
      override suspend fun recordDamagedStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String, productId: String, qtyScaled: Long, deductFromOnHand: Boolean, unitOfMeasure: com.thsms.shared.domain.model.UnitOfMeasure, reason: String, note: String, idempotencyKey: String) = err()
      override suspend fun submitStockCount(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String, productId: String, countedScaled: Long, unitOfMeasure: com.thsms.shared.domain.model.UnitOfMeasure, note: String, idempotencyKey: String) = err()
      override suspend fun transferInventoryStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, fromBranchId: String, toBranchId: String, productId: String, qtyScaled: Long, note: String, idempotencyKey: String) = err()
      override suspend fun reconcileBranchInventory(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String) = err()
      override suspend fun upsertCustomer(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, customerId: String?, name: String, phone: String, email: String, address: String, defaultPricingTier: com.thsms.shared.domain.model.PricingTier, creditLimitCents: Long, notes: String, isActive: Boolean) = err()
      override suspend fun createSale(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreateSaleRequest) = err()
      override suspend fun recordCustomerPayment(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, customerId: String, invoiceId: String?, amountCents: Long, method: com.thsms.shared.domain.model.PaymentMethod, reference: String, note: String, idempotencyKey: String, allocations: List<com.thsms.shared.domain.model.PaymentAllocationInput>) = err()
      override suspend fun upsertSupplier(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, supplierId: String?, name: String, contactName: String, phone: String, email: String, address: String, taxId: String, paymentTermsDays: Int, notes: String, isActive: Boolean) = err()
      override suspend fun createPurchaseOrder(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreatePurchaseOrderRequest) = err()
      override suspend fun receivePurchaseOrder(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.ReceivePurchaseOrderRequest) = err()
      override suspend fun cancelPurchaseOrder(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, purchaseOrderId: String, reason: String) = err()
      override suspend fun createSupplierInvoice(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreateSupplierInvoiceRequest) = err()
      override suspend fun recordSupplierPayment(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.RecordSupplierPaymentRequest) = err()
      override suspend fun createSalesReturn(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreateSalesReturnRequest) = err()
      override suspend fun createPurchaseReturn(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreatePurchaseReturnRequest) = err()
      override suspend fun recordExpense(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.RecordExpenseRequest) = err()
      override suspend fun recordCashbookAdjustment(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.RecordCashbookAdjustmentRequest) = err()
      override suspend fun closeDailyRegister(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CloseDailyRegisterRequest) = err()
    }

    val invCoordinator = com.thsms.shared.business.ThsmsInventoryCoordinator(
      com.thsms.shared.data.repository.InventoryRepositoryImpl(
        object : com.thsms.shared.domain.gateway.InventoryReadGateway {
          override suspend fun fetchInventorySnapshot(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store) =
            com.thsms.shared.core.AppResult.Success(com.thsms.shared.domain.model.InventorySyncSnapshot(branches = listOf(branch)))
        },
        fnGateway,
        localInv,
      ),
      dispatchers,
    )
    val catCoordinator = com.thsms.shared.business.ThsmsCatalogCoordinator(
      com.thsms.shared.data.repository.CatalogRepositoryImpl(
        catalogGateway = object : com.thsms.shared.domain.gateway.CatalogGateway {
          private fun err() = com.thsms.shared.core.AppResult.Failure(com.thsms.shared.core.AppError.NotFound("Stub"))
          override suspend fun fetchCatalogSnapshot(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store) =
            com.thsms.shared.core.AppResult.Success(com.thsms.shared.domain.model.CatalogSyncSnapshot())
          override suspend fun upsertCategory(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, categoryId: String?, name: String, code: String, description: String) = err()
          override suspend fun deleteCategory(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, categoryId: String) = err()
          override suspend fun upsertBrand(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, brandId: String?, name: String, code: String) = err()
          override suspend fun deleteBrand(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, brandId: String) = err()
          override suspend fun isBarcodeAvailable(session: com.thsms.shared.domain.model.AuthSession, storeId: String, barcode: String, excludingProductId: String?) = com.thsms.shared.core.AppResult.Success(true)
          override suspend fun upsertProduct(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, input: com.thsms.shared.domain.model.ProductUpsertInput, existingProduct: com.thsms.shared.domain.model.Product?) = err()
          override suspend fun deleteProduct(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, product: com.thsms.shared.domain.model.Product) = err()
          override suspend fun lookupProductByBarcode(session: com.thsms.shared.domain.model.AuthSession, storeId: String, barcode: String) = com.thsms.shared.core.AppResult.Success(null)
          override suspend fun fetchPriceHistory(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, productId: String) = com.thsms.shared.core.AppResult.Success(emptyList<com.thsms.shared.domain.model.PriceHistoryEntry>())
          override suspend fun initializeStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, product: com.thsms.shared.domain.model.Product, quantity: Int, reorderPoint: Int, location: String, note: String) = err()
        },
        cloudFunctionsGateway = fnGateway,
        localDataSource = localCore,
      ),
      dispatchers,
    )
    val posCoordinator = com.thsms.shared.business.ThsmsPosCoordinator(
      com.thsms.shared.data.repository.PosRepositoryImpl(
        object : com.thsms.shared.domain.gateway.PosReadGateway {
          override suspend fun fetchPosSnapshot(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store) =
            com.thsms.shared.core.AppResult.Success(com.thsms.shared.domain.model.PosSyncSnapshot())
        },
        fnGateway,
        localPos,
      ),
      dispatchers,
    )
    invCoordinator.bindStore(session, store)
    posCoordinator.bindStore(session, store, branch.id)

    val membership = com.thsms.shared.domain.model.EmployeeMembership(
      id = "u1", storeId = "store_1", userId = "u1", email = "cashier@thsms.dev", displayName = "Cashier",
      role = com.thsms.shared.domain.model.EmployeeRole.CASHIER, status = com.thsms.shared.domain.model.MembershipStatus.ACTIVE, invitedByUid = "u1",
    )
    val authState = SessionState.Authenticated(
      session = session,
      profile = com.thsms.shared.domain.model.UserProfile("u1", "cashier@thsms.dev", "Cashier"),
      availableStores = listOf(store),
      activeStore = store,
      activeMembership = membership,
      capabilities = com.thsms.shared.business.RoleNavigationResolver.resolve(membership.role),
    )

    composeTestRule.setContent {
      ThsmsTheme {
        com.thsms.shared.ui.screens.PosScreen(
          authState = authState,
          posCoordinator = posCoordinator,
          catalogCoordinator = catCoordinator,
          inventoryCoordinator = invCoordinator,
          platformActions = com.thsms.shared.ui.platform.NoOpCatalogPlatformActions,
          onSaleCompleted = {},
        )
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("pos_branch_MAIN").assertIsDisplayed()
    composeTestRule.onNodeWithTag("pos_tab_register").assertIsDisplayed()
    composeTestRule.onNodeWithTag("pos_tab_invoices").assertIsDisplayed()
    composeTestRule.onNodeWithTag("pos_tab_customers").assertIsDisplayed()
    composeTestRule.onNodeWithTag("pos_search_input").assertIsDisplayed()
  }

  @Test
  fun `finance screen renders daily closing summary, purchasing, returns, cashbook, and ledgers tabs`() {
    val dispatchers = com.thsms.shared.core.AppDispatchers(
      main = kotlinx.coroutines.Dispatchers.Unconfined,
      io = kotlinx.coroutines.Dispatchers.Unconfined,
      default = kotlinx.coroutines.Dispatchers.Unconfined,
    )
    val localCore = com.thsms.shared.database.ThsmsLocalDataSource(
      com.thsms.shared.database.SqlDriverFactory(ApplicationProvider.getApplicationContext()),
      dispatchers,
    )
    val localInv = com.thsms.shared.database.ThsmsInventoryLocalDataSource(localCore, dispatchers)
    val localPos = com.thsms.shared.database.ThsmsPosLocalDataSource(localCore, dispatchers)
    val localFin = com.thsms.shared.database.ThsmsFinanceLocalDataSource(localCore, dispatchers)

    val user = com.thsms.shared.domain.model.AuthUser("u1", "manager@thsms.dev", "Manager")
    val session = com.thsms.shared.domain.model.AuthSession(
      user = user, idToken = "jwt_1", refreshToken = "ref_1", expiresAtEpochMs = Long.MAX_VALUE,
      environment = com.thsms.shared.core.EnvironmentMode.DEV, platformLabel = "Android",
    )
    val store = com.thsms.shared.domain.model.Store("store_1", "Main Store", "MAIN", "USD", "UTC", "u1", com.thsms.shared.core.EnvironmentMode.DEV, initialized = true, memberUids = listOf("u1"))
    val branch = com.thsms.shared.domain.model.Branch("br_1", "store_1", "MAIN", "Main Branch", "HQ", isDefault = true, isActive = true)
    val fnGateway = object : com.thsms.shared.domain.gateway.CloudFunctionsGateway {
      private fun err() = com.thsms.shared.core.AppResult.Failure(com.thsms.shared.core.AppError.NotFound("Stub"))
      override suspend fun allocateSku(session: com.thsms.shared.domain.model.AuthSession, storeId: String, storeCode: String, categoryCode: String?, brandCode: String?, productName: String) = err()
      override suspend fun upsertProductWithBarcodeCheck(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, input: com.thsms.shared.domain.model.ProductUpsertInput) = err()
      override suspend fun lookupProductByBarcode(session: com.thsms.shared.domain.model.AuthSession, storeId: String, barcode: String) = err()
      override suspend fun importCatalogCsvBatch(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, rows: List<com.thsms.shared.domain.model.ProductUpsertInput>) = err()
      override suspend fun initializeProductStock(session: com.thsms.shared.domain.model.AuthSession, storeId: String, productId: String, quantity: Int, reorderPoint: Int, location: String, note: String) = err()
      override suspend fun upsertBranch(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String?, code: String, name: String, address: String, isDefault: Boolean, isActive: Boolean) = err()
      override suspend fun receiveInventoryStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String, productId: String, qtyScaled: Long, unitCostCents: Long, reorderPointScaled: Long?, unitOfMeasure: com.thsms.shared.domain.model.UnitOfMeasure, note: String, idempotencyKey: String) = err()
      override suspend fun adjustInventoryStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String, productId: String, deltaScaled: Long, unitOfMeasure: com.thsms.shared.domain.model.UnitOfMeasure, reason: String, note: String, idempotencyKey: String) = err()
      override suspend fun recordDamagedStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String, productId: String, qtyScaled: Long, deductFromOnHand: Boolean, unitOfMeasure: com.thsms.shared.domain.model.UnitOfMeasure, reason: String, note: String, idempotencyKey: String) = err()
      override suspend fun submitStockCount(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String, productId: String, countedScaled: Long, unitOfMeasure: com.thsms.shared.domain.model.UnitOfMeasure, note: String, idempotencyKey: String) = err()
      override suspend fun transferInventoryStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, fromBranchId: String, toBranchId: String, productId: String, qtyScaled: Long, note: String, idempotencyKey: String) = err()
      override suspend fun reconcileBranchInventory(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String) = err()
      override suspend fun upsertCustomer(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, customerId: String?, name: String, phone: String, email: String, address: String, defaultPricingTier: com.thsms.shared.domain.model.PricingTier, creditLimitCents: Long, notes: String, isActive: Boolean) = err()
      override suspend fun createSale(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreateSaleRequest) = err()
      override suspend fun recordCustomerPayment(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, customerId: String, invoiceId: String?, amountCents: Long, method: com.thsms.shared.domain.model.PaymentMethod, reference: String, note: String, idempotencyKey: String, allocations: List<com.thsms.shared.domain.model.PaymentAllocationInput>) = err()
      override suspend fun upsertSupplier(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, supplierId: String?, name: String, contactName: String, phone: String, email: String, address: String, taxId: String, paymentTermsDays: Int, notes: String, isActive: Boolean) = err()
      override suspend fun createPurchaseOrder(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreatePurchaseOrderRequest) = err()
      override suspend fun receivePurchaseOrder(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.ReceivePurchaseOrderRequest) = err()
      override suspend fun cancelPurchaseOrder(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, purchaseOrderId: String, reason: String) = err()
      override suspend fun createSupplierInvoice(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreateSupplierInvoiceRequest) = err()
      override suspend fun recordSupplierPayment(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.RecordSupplierPaymentRequest) = err()
      override suspend fun createSalesReturn(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreateSalesReturnRequest) = err()
      override suspend fun createPurchaseReturn(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreatePurchaseReturnRequest) = err()
      override suspend fun recordExpense(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.RecordExpenseRequest) = err()
      override suspend fun recordCashbookAdjustment(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.RecordCashbookAdjustmentRequest) = err()
      override suspend fun closeDailyRegister(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CloseDailyRegisterRequest) = err()
    }

    val invCoordinator = com.thsms.shared.business.ThsmsInventoryCoordinator(
      com.thsms.shared.data.repository.InventoryRepositoryImpl(
        object : com.thsms.shared.domain.gateway.InventoryReadGateway {
          override suspend fun fetchInventorySnapshot(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store) =
            com.thsms.shared.core.AppResult.Success(com.thsms.shared.domain.model.InventorySyncSnapshot(branches = listOf(branch)))
        },
        fnGateway,
        localInv,
      ),
      dispatchers,
    )
    val catCoordinator = com.thsms.shared.business.ThsmsCatalogCoordinator(
      com.thsms.shared.data.repository.CatalogRepositoryImpl(
        catalogGateway = object : com.thsms.shared.domain.gateway.CatalogGateway {
          private fun err() = com.thsms.shared.core.AppResult.Failure(com.thsms.shared.core.AppError.NotFound("Stub"))
          override suspend fun fetchCatalogSnapshot(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store) =
            com.thsms.shared.core.AppResult.Success(com.thsms.shared.domain.model.CatalogSyncSnapshot())
          override suspend fun upsertCategory(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, categoryId: String?, name: String, code: String, description: String) = err()
          override suspend fun deleteCategory(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, categoryId: String) = err()
          override suspend fun upsertBrand(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, brandId: String?, name: String, code: String) = err()
          override suspend fun deleteBrand(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, brandId: String) = err()
          override suspend fun isBarcodeAvailable(session: com.thsms.shared.domain.model.AuthSession, storeId: String, barcode: String, excludingProductId: String?) = com.thsms.shared.core.AppResult.Success(true)
          override suspend fun upsertProduct(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, input: com.thsms.shared.domain.model.ProductUpsertInput, existingProduct: com.thsms.shared.domain.model.Product?) = err()
          override suspend fun deleteProduct(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, product: com.thsms.shared.domain.model.Product) = err()
          override suspend fun lookupProductByBarcode(session: com.thsms.shared.domain.model.AuthSession, storeId: String, barcode: String) = com.thsms.shared.core.AppResult.Success(null)
          override suspend fun fetchPriceHistory(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, productId: String) = com.thsms.shared.core.AppResult.Success(emptyList<com.thsms.shared.domain.model.PriceHistoryEntry>())
          override suspend fun initializeStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, product: com.thsms.shared.domain.model.Product, quantity: Int, reorderPoint: Int, location: String, note: String) = err()
        },
        cloudFunctionsGateway = fnGateway,
        localDataSource = localCore,
      ),
      dispatchers,
    )
    val posCoordinator = com.thsms.shared.business.ThsmsPosCoordinator(
      com.thsms.shared.data.repository.PosRepositoryImpl(
        object : com.thsms.shared.domain.gateway.PosReadGateway {
          override suspend fun fetchPosSnapshot(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store) =
            com.thsms.shared.core.AppResult.Success(com.thsms.shared.domain.model.PosSyncSnapshot())
        },
        fnGateway,
        localPos,
      ),
      dispatchers,
    )
    val financeCoordinator = com.thsms.shared.business.ThsmsFinanceCoordinator(
      com.thsms.shared.data.repository.FinanceRepositoryImpl(
        object : com.thsms.shared.domain.gateway.FinanceReadGateway {
          override suspend fun fetchFinanceSnapshot(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store) =
            com.thsms.shared.core.AppResult.Success(
              com.thsms.shared.domain.model.FinanceSyncSnapshot(
                suppliers = listOf(com.thsms.shared.domain.model.Supplier("sup_1", "store_1", "Roastery Supply", payableBalanceCents = 15_000L)),
              )
            )
        },
        fnGateway,
        localFin,
      ),
      dispatchers,
    )
    invCoordinator.bindStore(session, store)
    posCoordinator.bindStore(session, store, branch.id)
    financeCoordinator.bindStore(session, store, branch.id)

    val membership = com.thsms.shared.domain.model.EmployeeMembership(
      id = "u1", storeId = "store_1", userId = "u1", email = "manager@thsms.dev", displayName = "Manager",
      role = com.thsms.shared.domain.model.EmployeeRole.MANAGER, status = com.thsms.shared.domain.model.MembershipStatus.ACTIVE, invitedByUid = "u1",
    )
    val authState = SessionState.Authenticated(
      session = session,
      profile = com.thsms.shared.domain.model.UserProfile("u1", "manager@thsms.dev", "Manager"),
      availableStores = listOf(store),
      activeStore = store,
      activeMembership = membership,
      capabilities = com.thsms.shared.business.RoleNavigationResolver.resolve(membership.role),
    )

    composeTestRule.setContent {
      ThsmsTheme {
        com.thsms.shared.ui.screens.FinanceScreen(
          authState = authState,
          financeCoordinator = financeCoordinator,
          posCoordinator = posCoordinator,
          catalogCoordinator = catCoordinator,
          inventoryCoordinator = invCoordinator,
        )
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("finance_branch_MAIN").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("finance_tab_daily_close").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("finance_tab_purchasing").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("finance_tab_returns").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("finance_tab_cashbook").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("finance_tab_ledgers").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("daily_close_formula_card").assertIsDisplayed()
    composeTestRule.onNodeWithTag("open_close_register_button").performScrollTo().assertIsDisplayed()

    composeTestRule.onNodeWithTag("finance_tab_purchasing").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("finance_new_po_button").assertIsDisplayed()

    composeTestRule.onNodeWithTag("finance_tab_ledgers").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("ledger_mode_suppliers").assertIsDisplayed()
  }

  @Test
  fun `reports screen displays analytics, export actions, and sync conflict recovery controls`() {
    val dispatchers = com.thsms.shared.core.AppDispatchers(
      main = kotlinx.coroutines.Dispatchers.Unconfined,
      io = kotlinx.coroutines.Dispatchers.Unconfined,
      default = kotlinx.coroutines.Dispatchers.Unconfined,
    )
    val core = com.thsms.shared.database.ThsmsLocalDataSource(
      com.thsms.shared.database.SqlDriverFactory(ApplicationProvider.getApplicationContext()),
      dispatchers,
    )
    val invLocal = com.thsms.shared.database.ThsmsInventoryLocalDataSource(core, dispatchers)
    val posLocal = com.thsms.shared.database.ThsmsPosLocalDataSource(core, dispatchers)
    val finLocal = com.thsms.shared.database.ThsmsFinanceLocalDataSource(core, dispatchers)
    val syncLocal = com.thsms.shared.database.ThsmsSyncLocalDataSource(core, dispatchers)

    val user = com.thsms.shared.domain.model.AuthUser("u1", "owner@thsms.dev", "Owner")
    val session = com.thsms.shared.domain.model.AuthSession(
      user = user,
      idToken = "jwt_1",
      refreshToken = "ref_1",
      expiresAtEpochMs = Long.MAX_VALUE,
      environment = com.thsms.shared.core.EnvironmentMode.DEV,
      platformLabel = "Android",
    )
    val store = com.thsms.shared.domain.model.Store("store_1", "Main Store", "MAIN", "USD", "UTC", "u1", com.thsms.shared.core.EnvironmentMode.DEV, initialized = true, memberUids = listOf("u1"))
    val branch = com.thsms.shared.domain.model.Branch("br_1", "store_1", "MAIN", "Main Branch", "HQ", isDefault = true, isActive = true)

    val fnGateway = object : com.thsms.shared.domain.gateway.CloudFunctionsGateway {
      private fun err() = com.thsms.shared.core.AppResult.Failure(com.thsms.shared.core.AppError.NotFound("Stub"))
      override suspend fun allocateSku(session: com.thsms.shared.domain.model.AuthSession, storeId: String, storeCode: String, categoryCode: String?, brandCode: String?, productName: String) = err()
      override suspend fun upsertProductWithBarcodeCheck(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, input: com.thsms.shared.domain.model.ProductUpsertInput) = err()
      override suspend fun lookupProductByBarcode(session: com.thsms.shared.domain.model.AuthSession, storeId: String, barcode: String) = err()
      override suspend fun importCatalogCsvBatch(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, rows: List<com.thsms.shared.domain.model.ProductUpsertInput>) = err()
      override suspend fun initializeProductStock(session: com.thsms.shared.domain.model.AuthSession, storeId: String, productId: String, quantity: Int, reorderPoint: Int, location: String, note: String) = err()
      override suspend fun upsertBranch(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String?, code: String, name: String, address: String, isDefault: Boolean, isActive: Boolean) = err()
      override suspend fun receiveInventoryStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String, productId: String, qtyScaled: Long, unitCostCents: Long, reorderPointScaled: Long?, unitOfMeasure: com.thsms.shared.domain.model.UnitOfMeasure, note: String, idempotencyKey: String) = err()
      override suspend fun adjustInventoryStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String, productId: String, deltaScaled: Long, unitOfMeasure: com.thsms.shared.domain.model.UnitOfMeasure, reason: String, note: String, idempotencyKey: String) = err()
      override suspend fun recordDamagedStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String, productId: String, qtyScaled: Long, deductFromOnHand: Boolean, unitOfMeasure: com.thsms.shared.domain.model.UnitOfMeasure, reason: String, note: String, idempotencyKey: String) = err()
      override suspend fun submitStockCount(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String, productId: String, countedScaled: Long, unitOfMeasure: com.thsms.shared.domain.model.UnitOfMeasure, note: String, idempotencyKey: String) = err()
      override suspend fun transferInventoryStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, fromBranchId: String, toBranchId: String, productId: String, qtyScaled: Long, note: String, idempotencyKey: String) = err()
      override suspend fun reconcileBranchInventory(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String) = err()
      override suspend fun upsertCustomer(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, customerId: String?, name: String, phone: String, email: String, address: String, defaultPricingTier: com.thsms.shared.domain.model.PricingTier, creditLimitCents: Long, notes: String, isActive: Boolean) = err()
      override suspend fun createSale(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreateSaleRequest) = err()
      override suspend fun recordCustomerPayment(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, customerId: String, invoiceId: String?, amountCents: Long, method: com.thsms.shared.domain.model.PaymentMethod, reference: String, note: String, idempotencyKey: String, allocations: List<com.thsms.shared.domain.model.PaymentAllocationInput>) = err()
      override suspend fun upsertSupplier(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, supplierId: String?, name: String, contactName: String, phone: String, email: String, address: String, taxId: String, paymentTermsDays: Int, notes: String, isActive: Boolean) = err()
      override suspend fun createPurchaseOrder(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreatePurchaseOrderRequest) = err()
      override suspend fun receivePurchaseOrder(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.ReceivePurchaseOrderRequest) = err()
      override suspend fun cancelPurchaseOrder(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, purchaseOrderId: String, reason: String) = err()
      override suspend fun createSupplierInvoice(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreateSupplierInvoiceRequest) = err()
      override suspend fun recordSupplierPayment(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.RecordSupplierPaymentRequest) = err()
      override suspend fun createSalesReturn(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreateSalesReturnRequest) = err()
      override suspend fun createPurchaseReturn(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreatePurchaseReturnRequest) = err()
      override suspend fun recordExpense(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.RecordExpenseRequest) = err()
      override suspend fun recordCashbookAdjustment(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.RecordCashbookAdjustmentRequest) = err()
      override suspend fun closeDailyRegister(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CloseDailyRegisterRequest) = err()
    }

    val catalogRepo = com.thsms.shared.data.repository.CatalogRepositoryImpl(
      catalogGateway = object : com.thsms.shared.domain.gateway.CatalogGateway {
        private fun err() = com.thsms.shared.core.AppResult.Failure(com.thsms.shared.core.AppError.NotFound("Stub"))
        override suspend fun fetchCatalogSnapshot(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store) =
          com.thsms.shared.core.AppResult.Success(com.thsms.shared.domain.model.CatalogSyncSnapshot())
        override suspend fun upsertCategory(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, categoryId: String?, name: String, code: String, description: String) = err()
        override suspend fun deleteCategory(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, categoryId: String) = err()
        override suspend fun upsertBrand(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, brandId: String?, name: String, code: String) = err()
        override suspend fun deleteBrand(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, brandId: String) = err()
        override suspend fun isBarcodeAvailable(session: com.thsms.shared.domain.model.AuthSession, storeId: String, barcode: String, excludingProductId: String?) = com.thsms.shared.core.AppResult.Success(true)
        override suspend fun upsertProduct(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, input: com.thsms.shared.domain.model.ProductUpsertInput, existingProduct: com.thsms.shared.domain.model.Product?) = err()
        override suspend fun deleteProduct(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, product: com.thsms.shared.domain.model.Product) = err()
        override suspend fun lookupProductByBarcode(session: com.thsms.shared.domain.model.AuthSession, storeId: String, barcode: String) = com.thsms.shared.core.AppResult.Success(null)
        override suspend fun fetchPriceHistory(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, productId: String) = com.thsms.shared.core.AppResult.Success(emptyList<com.thsms.shared.domain.model.PriceHistoryEntry>())
        override suspend fun initializeStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, product: com.thsms.shared.domain.model.Product, quantity: Int, reorderPoint: Int, location: String, note: String) = err()
      },
      cloudFunctionsGateway = fnGateway,
      localDataSource = core,
    )
    val invRepo = com.thsms.shared.data.repository.InventoryRepositoryImpl(
      object : com.thsms.shared.domain.gateway.InventoryReadGateway {
        override suspend fun fetchInventorySnapshot(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store) =
          com.thsms.shared.core.AppResult.Success(com.thsms.shared.domain.model.InventorySyncSnapshot(branches = listOf(branch)))
      },
      fnGateway,
      invLocal,
    )
    val posRepo = com.thsms.shared.data.repository.PosRepositoryImpl(
      object : com.thsms.shared.domain.gateway.PosReadGateway {
        override suspend fun fetchPosSnapshot(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store) =
          com.thsms.shared.core.AppResult.Success(com.thsms.shared.domain.model.PosSyncSnapshot())
      },
      fnGateway,
      posLocal,
    )
    val finRepo = com.thsms.shared.data.repository.FinanceRepositoryImpl(
      object : com.thsms.shared.domain.gateway.FinanceReadGateway {
        override suspend fun fetchFinanceSnapshot(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store) =
          com.thsms.shared.core.AppResult.Success(com.thsms.shared.domain.model.FinanceSyncSnapshot())
      },
      fnGateway,
      finLocal,
    )
    val syncRepo = com.thsms.shared.data.repository.SyncRepositoryImpl(syncLocal)

    val netMonitor = object : com.thsms.shared.domain.gateway.NetworkMonitor {
      override val isOnline = kotlinx.coroutines.flow.MutableStateFlow(true)
      override fun checkIsOnlineNow(): Boolean = true
    }
    val scheduler = object : com.thsms.shared.domain.gateway.SyncScheduler {
      override fun enqueueImmediateSync(storeId: String) {}
      override fun schedulePeriodicSync(storeId: String) {}
      override fun cancelSync(storeId: String) {}
    }

    val syncCoordinator = com.thsms.shared.business.ThsmsSyncCoordinator(
      syncRepository = syncRepo,
      catalogRepository = catalogRepo,
      inventoryRepository = invRepo,
      posRepository = posRepo,
      financeRepository = finRepo,
      networkMonitor = netMonitor,
      syncScheduler = scheduler,
      dispatchers = dispatchers,
    )
    val reportsCoordinator = com.thsms.shared.business.ThsmsReportsCoordinator(
      catalogRepository = catalogRepo,
      inventoryRepository = invRepo,
      posRepository = posRepo,
      financeRepository = finRepo,
      dispatchers = dispatchers,
    )

    // Seed a conflict operation directly in SQLDelight before binding
    kotlinx.coroutines.runBlocking {
      syncLocal.enqueueOperation(
        com.thsms.shared.domain.model.PendingSyncOperation(
          id = "op_conflict_1",
          storeId = store.id,
          branchId = branch.id,
          operationType = com.thsms.shared.domain.model.SyncOperationType.CREATE_SALE,
          idempotencyKey = "idem_c_1",
          payloadJson = "{}",
          summaryTitle = "POS Sale (1 item)",
          summarySubtitle = "Walk-in • $40.00",
          status = com.thsms.shared.domain.model.SyncOperationStatus.CONFLICT,
          attemptCount = 1,
          conflictType = com.thsms.shared.domain.model.SyncConflictType.INSUFFICIENT_STOCK,
          conflictDetails = com.thsms.shared.domain.model.SyncConflictDetails(
            conflictType = com.thsms.shared.domain.model.SyncConflictType.INSUFFICIENT_STOCK,
            serverMessage = "Insufficient stock on server",
            branchId = branch.id,
            affectedLines = listOf(
              com.thsms.shared.domain.model.StockConflictLine("p1", "SKU-1", "Beans", com.thsms.shared.domain.model.UnitOfMeasure.UNIT, 20_000L, 10_000L)
            ),
            canAutoAdjustToAvailable = true,
          ),
        )
      )
    }
    syncCoordinator.bindStore(session, store)
    reportsCoordinator.bindStore(store)

    val membership = com.thsms.shared.domain.model.EmployeeMembership(
      id = "u1", storeId = "store_1", userId = "u1", email = "owner@thsms.dev", displayName = "Owner",
      role = com.thsms.shared.domain.model.EmployeeRole.OWNER, status = com.thsms.shared.domain.model.MembershipStatus.ACTIVE, invitedByUid = "u1",
    )
    val authState = SessionState.Authenticated(
      session = session,
      profile = com.thsms.shared.domain.model.UserProfile("u1", "owner@thsms.dev", "Owner"),
      availableStores = listOf(store),
      activeStore = store,
      activeMembership = membership,
      capabilities = com.thsms.shared.business.RoleNavigationResolver.resolve(membership.role),
    )

    composeTestRule.setContent {
      ThsmsTheme {
        com.thsms.shared.ui.screens.ReportsScreen(
          authState = authState,
          reportsCoordinator = reportsCoordinator,
          syncCoordinator = syncCoordinator,
          platformActions = com.thsms.shared.ui.platform.NoOpCatalogPlatformActions,
        )
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("report_period_last_30_days").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("report_tab_overview").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("reports_export_csv_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("reports_export_pdf_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("reports_pnl_card").assertIsDisplayed()

    composeTestRule.onNodeWithTag("report_tab_sync_queue").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("sync_status_summary_card").assertIsDisplayed()
    composeTestRule.onNodeWithTag("reports_sync_now_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("sync_adjust_retry_op_conflict_1").assertIsDisplayed()
    composeTestRule.onNodeWithTag("sync_retry_op_conflict_1").assertIsDisplayed()
    composeTestRule.onNodeWithTag("sync_discard_op_conflict_1").assertIsDisplayed()
  }

  @Test
  fun `ThsmsSyncWorker runs offline queue sync and returns retry when transient network error defers items`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)

    val dispatchers = com.thsms.shared.core.AppDispatchers(
      main = kotlinx.coroutines.Dispatchers.Unconfined,
      io = kotlinx.coroutines.Dispatchers.Unconfined,
      default = kotlinx.coroutines.Dispatchers.Unconfined,
    )
    val core = com.thsms.shared.database.ThsmsLocalDataSource(
      com.thsms.shared.database.SqlDriverFactory(context),
      dispatchers,
    )
    val invLocal = com.thsms.shared.database.ThsmsInventoryLocalDataSource(core, dispatchers)
    val posLocal = com.thsms.shared.database.ThsmsPosLocalDataSource(core, dispatchers)
    val finLocal = com.thsms.shared.database.ThsmsFinanceLocalDataSource(core, dispatchers)
    val syncLocal = com.thsms.shared.database.ThsmsSyncLocalDataSource(core, dispatchers)

    val store = com.thsms.shared.domain.model.Store("store_w", "Worker Store", "WRK", "USD", "UTC", "u1", com.thsms.shared.core.EnvironmentMode.DEV, initialized = true, memberUids = listOf("u1"))
    val session = com.thsms.shared.domain.model.AuthSession(
      user = com.thsms.shared.domain.model.AuthUser("u1", "w@thsms.dev", "Worker"),
      idToken = "jwt_w",
      refreshToken = "ref_w",
      expiresAtEpochMs = Long.MAX_VALUE,
      environment = com.thsms.shared.core.EnvironmentMode.DEV,
      platformLabel = "Android",
    )

    var failNetwork = true
    val fnGateway = object : com.thsms.shared.domain.gateway.CloudFunctionsGateway {
      private fun err() = com.thsms.shared.core.AppResult.Failure(com.thsms.shared.core.AppError.NotFound("Stub"))
      override suspend fun recordExpense(
        session: com.thsms.shared.domain.model.AuthSession,
        store: com.thsms.shared.domain.model.Store,
        request: com.thsms.shared.domain.model.RecordExpenseRequest,
      ): com.thsms.shared.core.AppResult<Pair<com.thsms.shared.domain.model.ExpenseRecord, com.thsms.shared.domain.model.CashbookEntry>> {
        if (failNetwork) {
          return com.thsms.shared.core.AppResult.Failure(com.thsms.shared.core.AppError.Network("Timeout"))
        }
        val exp = com.thsms.shared.domain.model.ExpenseRecord("exp_1", store.id, request.branchId, "Main", "EXP-1", request.category, request.vendorName, request.description, request.amountCents, request.paymentMethod, request.reference)
        val cb = com.thsms.shared.domain.model.CashbookEntry("cb_1", store.id, request.branchId, "Main", "2026-12-10", com.thsms.shared.domain.model.CashbookEntryType.EXPENSE_OUT, com.thsms.shared.domain.model.CashbookDirection.OUT, request.paymentMethod, request.amountCents)
        return com.thsms.shared.core.AppResult.Success(exp to cb)
      }
      override suspend fun allocateSku(session: com.thsms.shared.domain.model.AuthSession, storeId: String, storeCode: String, categoryCode: String?, brandCode: String?, productName: String) = err()
      override suspend fun upsertProductWithBarcodeCheck(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, input: com.thsms.shared.domain.model.ProductUpsertInput) = err()
      override suspend fun lookupProductByBarcode(session: com.thsms.shared.domain.model.AuthSession, storeId: String, barcode: String) = err()
      override suspend fun importCatalogCsvBatch(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, rows: List<com.thsms.shared.domain.model.ProductUpsertInput>) = err()
      override suspend fun initializeProductStock(session: com.thsms.shared.domain.model.AuthSession, storeId: String, productId: String, quantity: Int, reorderPoint: Int, location: String, note: String) = err()
      override suspend fun upsertBranch(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String?, code: String, name: String, address: String, isDefault: Boolean, isActive: Boolean) = err()
      override suspend fun receiveInventoryStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String, productId: String, qtyScaled: Long, unitCostCents: Long, reorderPointScaled: Long?, unitOfMeasure: com.thsms.shared.domain.model.UnitOfMeasure, note: String, idempotencyKey: String) = err()
      override suspend fun adjustInventoryStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String, productId: String, deltaScaled: Long, unitOfMeasure: com.thsms.shared.domain.model.UnitOfMeasure, reason: String, note: String, idempotencyKey: String) = err()
      override suspend fun recordDamagedStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String, productId: String, qtyScaled: Long, deductFromOnHand: Boolean, unitOfMeasure: com.thsms.shared.domain.model.UnitOfMeasure, reason: String, note: String, idempotencyKey: String) = err()
      override suspend fun submitStockCount(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String, productId: String, countedScaled: Long, unitOfMeasure: com.thsms.shared.domain.model.UnitOfMeasure, note: String, idempotencyKey: String) = err()
      override suspend fun transferInventoryStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, fromBranchId: String, toBranchId: String, productId: String, qtyScaled: Long, note: String, idempotencyKey: String) = err()
      override suspend fun reconcileBranchInventory(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, branchId: String) = err()
      override suspend fun upsertCustomer(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, customerId: String?, name: String, phone: String, email: String, address: String, defaultPricingTier: com.thsms.shared.domain.model.PricingTier, creditLimitCents: Long, notes: String, isActive: Boolean) = err()
      override suspend fun createSale(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreateSaleRequest) = err()
      override suspend fun recordCustomerPayment(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, customerId: String, invoiceId: String?, amountCents: Long, method: com.thsms.shared.domain.model.PaymentMethod, reference: String, note: String, idempotencyKey: String, allocations: List<com.thsms.shared.domain.model.PaymentAllocationInput>) = err()
      override suspend fun upsertSupplier(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, supplierId: String?, name: String, contactName: String, phone: String, email: String, address: String, taxId: String, paymentTermsDays: Int, notes: String, isActive: Boolean) = err()
      override suspend fun createPurchaseOrder(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreatePurchaseOrderRequest) = err()
      override suspend fun receivePurchaseOrder(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.ReceivePurchaseOrderRequest) = err()
      override suspend fun cancelPurchaseOrder(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, purchaseOrderId: String, reason: String) = err()
      override suspend fun createSupplierInvoice(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreateSupplierInvoiceRequest) = err()
      override suspend fun recordSupplierPayment(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.RecordSupplierPaymentRequest) = err()
      override suspend fun createSalesReturn(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreateSalesReturnRequest) = err()
      override suspend fun createPurchaseReturn(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CreatePurchaseReturnRequest) = err()
      override suspend fun recordCashbookAdjustment(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.RecordCashbookAdjustmentRequest) = err()
      override suspend fun closeDailyRegister(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, request: com.thsms.shared.domain.model.CloseDailyRegisterRequest) = err()
    }

    val catalogRepo = com.thsms.shared.data.repository.CatalogRepositoryImpl(
      catalogGateway = object : com.thsms.shared.domain.gateway.CatalogGateway {
        private fun err() = com.thsms.shared.core.AppResult.Failure(com.thsms.shared.core.AppError.NotFound("Stub"))
        override suspend fun fetchCatalogSnapshot(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store) = com.thsms.shared.core.AppResult.Success(com.thsms.shared.domain.model.CatalogSyncSnapshot())
        override suspend fun upsertCategory(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, categoryId: String?, name: String, code: String, description: String) = err()
        override suspend fun deleteCategory(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, categoryId: String) = err()
        override suspend fun upsertBrand(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, brandId: String?, name: String, code: String) = err()
        override suspend fun deleteBrand(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, brandId: String) = err()
        override suspend fun isBarcodeAvailable(session: com.thsms.shared.domain.model.AuthSession, storeId: String, barcode: String, excludingProductId: String?) = com.thsms.shared.core.AppResult.Success(true)
        override suspend fun upsertProduct(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, input: com.thsms.shared.domain.model.ProductUpsertInput, existingProduct: com.thsms.shared.domain.model.Product?) = err()
        override suspend fun deleteProduct(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, product: com.thsms.shared.domain.model.Product) = err()
        override suspend fun lookupProductByBarcode(session: com.thsms.shared.domain.model.AuthSession, storeId: String, barcode: String) = com.thsms.shared.core.AppResult.Success(null)
        override suspend fun fetchPriceHistory(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, productId: String) = com.thsms.shared.core.AppResult.Success(emptyList<com.thsms.shared.domain.model.PriceHistoryEntry>())
        override suspend fun initializeStock(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, product: com.thsms.shared.domain.model.Product, quantity: Int, reorderPoint: Int, location: String, note: String) = err()
      },
      cloudFunctionsGateway = fnGateway,
      localDataSource = core,
    )
    val invRepo = com.thsms.shared.data.repository.InventoryRepositoryImpl(
      object : com.thsms.shared.domain.gateway.InventoryReadGateway {
        override suspend fun fetchInventorySnapshot(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store) =
          com.thsms.shared.core.AppResult.Success(com.thsms.shared.domain.model.InventorySyncSnapshot())
      },
      fnGateway,
      invLocal,
    )
    val posRepo = com.thsms.shared.data.repository.PosRepositoryImpl(
      object : com.thsms.shared.domain.gateway.PosReadGateway {
        override suspend fun fetchPosSnapshot(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store) =
          com.thsms.shared.core.AppResult.Success(com.thsms.shared.domain.model.PosSyncSnapshot())
      },
      fnGateway,
      posLocal,
    )
    val finRepo = com.thsms.shared.data.repository.FinanceRepositoryImpl(
      object : com.thsms.shared.domain.gateway.FinanceReadGateway {
        override suspend fun fetchFinanceSnapshot(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store) =
          com.thsms.shared.core.AppResult.Success(com.thsms.shared.domain.model.FinanceSyncSnapshot())
      },
      fnGateway,
      finLocal,
    )
    val syncRepo = com.thsms.shared.data.repository.SyncRepositoryImpl(syncLocal)
    val syncCoordinator = com.thsms.shared.business.ThsmsSyncCoordinator(
      syncRepository = syncRepo,
      catalogRepository = catalogRepo,
      inventoryRepository = invRepo,
      posRepository = posRepo,
      financeRepository = finRepo,
      networkMonitor = object : com.thsms.shared.domain.gateway.NetworkMonitor {
        override val isOnline = kotlinx.coroutines.flow.MutableStateFlow(true)
        override fun checkIsOnlineNow(): Boolean = true
      },
      syncScheduler = object : com.thsms.shared.domain.gateway.SyncScheduler {
        override fun enqueueImmediateSync(storeId: String) {}
        override fun schedulePeriodicSync(storeId: String) {}
        override fun cancelSync(storeId: String) {}
      },
      dispatchers = dispatchers,
      nowProvider = { 100_000L },
    )

    val authGateway = object : com.thsms.shared.domain.gateway.AuthGateway {
      override val platformName = "Android"
      override val supportsInteractiveBrowserOAuth = false
      override suspend fun signIn(input: com.thsms.shared.domain.gateway.AuthCredentialInput, environment: com.thsms.shared.core.EnvironmentMode) =
        com.thsms.shared.core.AppResult.Success(session)
      override suspend fun refreshSession(session: com.thsms.shared.domain.model.AuthSession) = com.thsms.shared.core.AppResult.Success(session)
      override suspend fun sendPasswordResetEmail(email: String) = com.thsms.shared.core.AppResult.Success(Unit)
      override suspend fun sendEmailVerification(session: com.thsms.shared.domain.model.AuthSession) = com.thsms.shared.core.AppResult.Success(Unit)
      override suspend fun getCurrentSession() = session
      override suspend fun signOut() = com.thsms.shared.core.AppResult.Success(Unit)
    }
    val storeRepo = com.thsms.shared.data.repository.StoreRepositoryImpl(
      storeGateway = object : com.thsms.shared.domain.gateway.StoreGateway {
        private fun err() = com.thsms.shared.core.AppResult.Failure(com.thsms.shared.core.AppError.NotFound("Stub"))
        override suspend fun ensureUserProfile(session: com.thsms.shared.domain.model.AuthSession) = err()
        override suspend fun updateUserEnvironment(session: com.thsms.shared.domain.model.AuthSession, environment: com.thsms.shared.core.EnvironmentMode, activeStoreId: String?) = err()
        override suspend fun fetchAccessibleStores(session: com.thsms.shared.domain.model.AuthSession) = com.thsms.shared.core.AppResult.Success(listOf(store))
        override suspend fun initializeStore(session: com.thsms.shared.domain.model.AuthSession, name: String, code: String, currencyCode: String, timezone: String) = err()
        override suspend fun updateStore(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, name: String, code: String, currencyCode: String, timezone: String) = err()
        override suspend fun fetchStoreMembers(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store) = com.thsms.shared.core.AppResult.Success(emptyList<com.thsms.shared.domain.model.EmployeeMembership>())
        override suspend fun addOrInviteMember(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, email: String, displayName: String, role: com.thsms.shared.domain.model.EmployeeRole, employeeUid: String?) = err()
        override suspend fun updateMemberRoleAndStatus(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store, member: com.thsms.shared.domain.model.EmployeeMembership, newRole: com.thsms.shared.domain.model.EmployeeRole, newStatus: com.thsms.shared.domain.model.MembershipStatus) = err()
        override suspend fun fetchPendingInvites(session: com.thsms.shared.domain.model.AuthSession) = com.thsms.shared.core.AppResult.Success(emptyList<com.thsms.shared.domain.model.StoreInvite>())
        override suspend fun acceptInvite(session: com.thsms.shared.domain.model.AuthSession, invite: com.thsms.shared.domain.model.StoreInvite) = err()
        override suspend fun fetchAuditLogs(session: com.thsms.shared.domain.model.AuthSession, store: com.thsms.shared.domain.model.Store) = com.thsms.shared.core.AppResult.Success(emptyList<com.thsms.shared.domain.model.AuditLogEntry>())
      },
      localDataSource = core,
    )
    val sessionRepo = com.thsms.shared.data.repository.SessionRepositoryImpl(
      localDataSource = core,
      configProvider = { com.thsms.shared.core.FirebaseEnvironmentConfig() },
    )

    val testModule = org.koin.dsl.module {
      single { syncCoordinator }
      single<com.thsms.shared.domain.gateway.AuthGateway> { authGateway }
      single<com.thsms.shared.domain.gateway.SessionRepository> { sessionRepo }
      single<com.thsms.shared.domain.gateway.StoreRepository> { storeRepo }
    }
    org.koin.core.context.stopKoin()
    org.koin.core.context.startKoin { modules(testModule) }
    try {
      kotlinx.coroutines.runBlocking {
        core.saveSession(session)
        core.upsertStore(store)
        syncCoordinator.enqueueRecordExpense(
          session = session,
          store = store,
          request = com.thsms.shared.domain.model.RecordExpenseRequest(
            branchId = "br_1",
            category = com.thsms.shared.domain.model.ExpenseCategory.SUPPLIES,
            vendorName = "Office Supply",
            description = "Worker expense",
            amountCents = 800L,
            paymentMethod = com.thsms.shared.domain.model.PaymentMethod.CASH,
            reference = "EXP-WRK-1",
            idempotencyKey = "idem_worker_exp",
          ),
          summarySubtitle = "$8.00",
        )
      }

      val worker1 = androidx.work.testing.TestListenableWorkerBuilder<com.example.sync.ThsmsSyncWorker>(context)
        .setInputData(androidx.work.workDataOf(com.example.sync.ThsmsSyncWorker.KEY_STORE_ID to store.id))
        .build()
      val res1 = kotlinx.coroutines.runBlocking { worker1.doWork() }
      assertEquals(androidx.work.ListenableWorker.Result.retry(), res1)

      // Next run succeeds when network recovers and backoff window has passed
      failNetwork = false
      kotlinx.coroutines.runBlocking {
        syncLocal.updateOperationState(
          id = syncLocal.listPendingOperations(store.id).single().id,
          status = com.thsms.shared.domain.model.SyncOperationStatus.PENDING,
          attemptCount = 1,
          nextRetryAtEpochMs = 0L,
          conflictDetails = null,
          lastError = "",
          updatedAtEpochMs = 100_000L,
        )
      }
      val worker2 = androidx.work.testing.TestListenableWorkerBuilder<com.example.sync.ThsmsSyncWorker>(context)
        .setInputData(androidx.work.workDataOf(com.example.sync.ThsmsSyncWorker.KEY_STORE_ID to store.id))
        .build()
      val res2 = kotlinx.coroutines.runBlocking { worker2.doWork() }
      assertEquals(androidx.work.ListenableWorker.Result.success(), res2)
      kotlinx.coroutines.runBlocking {
        assertEquals(0, syncLocal.listPendingOperations(store.id).size)
      }
    } finally {
      org.koin.core.context.stopKoin()
    }
  }
}
