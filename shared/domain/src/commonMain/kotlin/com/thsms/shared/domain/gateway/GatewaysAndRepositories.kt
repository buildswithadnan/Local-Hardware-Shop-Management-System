package com.thsms.shared.domain.gateway

import com.thsms.shared.core.AppResult
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.domain.model.AuditLogEntry
import com.thsms.shared.domain.model.AuthSession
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
import com.thsms.shared.domain.model.EmployeeMembership
import com.thsms.shared.domain.model.EmployeeRole
import com.thsms.shared.domain.model.ExpenseRecord
import com.thsms.shared.domain.model.FinanceSyncSnapshot
import com.thsms.shared.domain.model.InventoryBalance
import com.thsms.shared.domain.model.InventoryMovement
import com.thsms.shared.domain.model.InventorySyncSnapshot
import com.thsms.shared.domain.model.MembershipStatus
import com.thsms.shared.domain.model.PaymentAllocationInput
import com.thsms.shared.domain.model.PaymentMethod
import com.thsms.shared.domain.model.PendingSyncOperation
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
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.SalePaymentRecord
import com.thsms.shared.domain.model.SalesReturnRecord
import com.thsms.shared.domain.model.StockCountRecord
import com.thsms.shared.domain.model.StockInitializationRecord
import com.thsms.shared.domain.model.StockTransferRecord
import com.thsms.shared.domain.model.Store
import com.thsms.shared.domain.model.StoreInvite
import com.thsms.shared.domain.model.Supplier
import com.thsms.shared.domain.model.SupplierInvoice
import com.thsms.shared.domain.model.SupplierLedgerEntry
import com.thsms.shared.domain.model.SupplierPaymentRecord
import com.thsms.shared.domain.model.SyncCheckpoint
import com.thsms.shared.domain.model.SyncConflictDetails
import com.thsms.shared.domain.model.SyncOperationStatus
import com.thsms.shared.domain.model.SyncPassReport
import com.thsms.shared.domain.model.UnitOfMeasure
import com.thsms.shared.domain.model.UserProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

sealed interface AuthCredentialInput {
  data object PlatformInteractiveGoogleSignIn : AuthCredentialInput
  data object PlatformSilentAutoSignIn : AuthCredentialInput
  data class EmailPasswordSignIn(val email: String, val password: String) : AuthCredentialInput
  data class EmailPasswordSignUp(
    val email: String,
    val password: String,
    val displayName: String,
  ) : AuthCredentialInput
  data class GoogleIdToken(val idToken: String) : AuthCredentialInput
  data class RefreshToken(val refreshToken: String) : AuthCredentialInput
}

interface AuthGateway {
  val platformName: String
  val supportsInteractiveBrowserOAuth: Boolean

  suspend fun signIn(
    input: AuthCredentialInput,
    environment: EnvironmentMode,
  ): AppResult<AuthSession>

  suspend fun refreshSession(session: AuthSession): AppResult<AuthSession>

  suspend fun sendPasswordResetEmail(email: String): AppResult<Unit>

  suspend fun sendEmailVerification(session: AuthSession): AppResult<Unit>

  suspend fun getCurrentSession(): AuthSession?

  suspend fun signOut(): AppResult<Unit>
}

interface StoreGateway {
  suspend fun ensureUserProfile(session: AuthSession): AppResult<UserProfile>

  suspend fun updateUserEnvironment(
    session: AuthSession,
    environment: EnvironmentMode,
    activeStoreId: String?,
  ): AppResult<UserProfile>

  suspend fun fetchAccessibleStores(session: AuthSession): AppResult<List<Store>>

  suspend fun initializeStore(
    session: AuthSession,
    name: String,
    code: String,
    currencyCode: String,
    timezone: String,
  ): AppResult<Pair<Store, EmployeeMembership>>

  suspend fun updateStore(
    session: AuthSession,
    store: Store,
    name: String,
    code: String,
    currencyCode: String,
    timezone: String,
  ): AppResult<Store>

  suspend fun fetchStoreMembers(
    session: AuthSession,
    store: Store,
  ): AppResult<List<EmployeeMembership>>

  suspend fun addOrInviteMember(
    session: AuthSession,
    store: Store,
    email: String,
    displayName: String,
    role: EmployeeRole,
    employeeUid: String?,
  ): AppResult<EmployeeMembership>

  suspend fun updateMemberRoleAndStatus(
    session: AuthSession,
    store: Store,
    member: EmployeeMembership,
    newRole: EmployeeRole,
    newStatus: MembershipStatus,
  ): AppResult<EmployeeMembership>

  suspend fun fetchPendingInvites(session: AuthSession): AppResult<List<StoreInvite>>

  suspend fun acceptInvite(
    session: AuthSession,
    invite: StoreInvite,
  ): AppResult<Unit>

  suspend fun fetchAuditLogs(
    session: AuthSession,
    store: Store,
  ): AppResult<List<AuditLogEntry>>
}

interface CatalogGateway {
  suspend fun fetchCatalogSnapshot(
    session: AuthSession,
    store: Store,
  ): AppResult<CatalogSyncSnapshot>

  suspend fun upsertCategory(
    session: AuthSession,
    store: Store,
    categoryId: String?,
    name: String,
    code: String,
    description: String,
  ): AppResult<ProductCategory>

  suspend fun deleteCategory(
    session: AuthSession,
    store: Store,
    categoryId: String,
  ): AppResult<Unit>

  suspend fun upsertBrand(
    session: AuthSession,
    store: Store,
    brandId: String?,
    name: String,
    code: String,
  ): AppResult<Brand>

  suspend fun deleteBrand(
    session: AuthSession,
    store: Store,
    brandId: String,
  ): AppResult<Unit>

  suspend fun isBarcodeAvailable(
    session: AuthSession,
    storeId: String,
    barcode: String,
    excludingProductId: String?,
  ): AppResult<Boolean>

  suspend fun upsertProduct(
    session: AuthSession,
    store: Store,
    input: ProductUpsertInput,
    existingProduct: Product?,
  ): AppResult<Product>

  suspend fun deleteProduct(
    session: AuthSession,
    store: Store,
    product: Product,
  ): AppResult<Unit>

  suspend fun lookupProductByBarcode(
    session: AuthSession,
    storeId: String,
    barcode: String,
  ): AppResult<Product?>

  suspend fun fetchPriceHistory(
    session: AuthSession,
    store: Store,
    productId: String,
  ): AppResult<List<PriceHistoryEntry>>

  suspend fun initializeStock(
    session: AuthSession,
    store: Store,
    product: Product,
    quantity: Int,
    reorderPoint: Int,
    location: String,
    note: String,
  ): AppResult<Pair<Product, StockInitializationRecord>>
}

interface CloudFunctionsGateway {
  suspend fun allocateSku(
    session: AuthSession,
    storeId: String,
    storeCode: String,
    categoryCode: String?,
    brandCode: String?,
    productName: String,
  ): AppResult<String>

  suspend fun upsertProductWithBarcodeCheck(
    session: AuthSession,
    store: Store,
    input: ProductUpsertInput,
  ): AppResult<Product>

  suspend fun lookupProductByBarcode(
    session: AuthSession,
    storeId: String,
    barcode: String,
  ): AppResult<Product?>

  suspend fun importCatalogCsvBatch(
    session: AuthSession,
    store: Store,
    rows: List<ProductUpsertInput>,
  ): AppResult<CsvImportSummary>

  suspend fun initializeProductStock(
    session: AuthSession,
    storeId: String,
    productId: String,
    quantity: Int,
    reorderPoint: Int,
    location: String,
    note: String,
  ): AppResult<Pair<Product, StockInitializationRecord>>

  // --- Phase 3: Server-Authoritative Branch Inventory Mutations ---

  suspend fun upsertBranch(
    session: AuthSession,
    store: Store,
    branchId: String?,
    code: String,
    name: String,
    address: String,
    isDefault: Boolean,
    isActive: Boolean,
  ): AppResult<Branch>

  suspend fun receiveInventoryStock(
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
  ): AppResult<Pair<InventoryBalance, InventoryMovement>>

  suspend fun adjustInventoryStock(
    session: AuthSession,
    store: Store,
    branchId: String,
    productId: String,
    deltaScaled: Long,
    unitOfMeasure: UnitOfMeasure,
    reason: String,
    note: String,
    idempotencyKey: String,
  ): AppResult<Pair<InventoryBalance, InventoryMovement>>

  suspend fun recordDamagedStock(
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
  ): AppResult<Pair<InventoryBalance, InventoryMovement>>

  suspend fun submitStockCount(
    session: AuthSession,
    store: Store,
    branchId: String,
    productId: String,
    countedScaled: Long,
    unitOfMeasure: UnitOfMeasure,
    note: String,
    idempotencyKey: String,
  ): AppResult<Triple<InventoryBalance, StockCountRecord, InventoryMovement?>>

  suspend fun transferInventoryStock(
    session: AuthSession,
    store: Store,
    fromBranchId: String,
    toBranchId: String,
    productId: String,
    qtyScaled: Long,
    note: String,
    idempotencyKey: String,
  ): AppResult<Triple<StockTransferRecord, InventoryBalance, InventoryBalance>>

  suspend fun reconcileBranchInventory(
    session: AuthSession,
    store: Store,
    branchId: String,
  ): AppResult<ReconciliationReport>

  // --- Phase 4: Server-Authoritative POS & Customer Ledger Mutations ---

  suspend fun upsertCustomer(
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
  ): AppResult<Customer>

  suspend fun createSale(
    session: AuthSession,
    store: Store,
    request: CreateSaleRequest,
  ): AppResult<SaleInvoice>

  suspend fun recordCustomerPayment(
    session: AuthSession,
    store: Store,
    customerId: String,
    invoiceId: String?,
    amountCents: Long,
    method: PaymentMethod,
    reference: String,
    note: String,
    idempotencyKey: String,
    allocations: List<PaymentAllocationInput> = emptyList(),
  ): AppResult<Triple<Customer, CustomerLedgerEntry, SaleInvoice?>>

  // --- Phase 5: Suppliers, Purchasing, Returns, Expenses, Cashbook & Daily Closing ---

  suspend fun upsertSupplier(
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
  ): AppResult<Supplier>

  suspend fun createPurchaseOrder(
    session: AuthSession,
    store: Store,
    request: CreatePurchaseOrderRequest,
  ): AppResult<PurchaseOrder>

  suspend fun receivePurchaseOrder(
    session: AuthSession,
    store: Store,
    request: ReceivePurchaseOrderRequest,
  ): AppResult<Pair<PurchaseOrder, SupplierInvoice?>>

  suspend fun cancelPurchaseOrder(
    session: AuthSession,
    store: Store,
    purchaseOrderId: String,
    reason: String,
  ): AppResult<PurchaseOrder>

  suspend fun createSupplierInvoice(
    session: AuthSession,
    store: Store,
    request: CreateSupplierInvoiceRequest,
  ): AppResult<Triple<SupplierInvoice, Supplier, SupplierLedgerEntry>>

  suspend fun recordSupplierPayment(
    session: AuthSession,
    store: Store,
    request: RecordSupplierPaymentRequest,
  ): AppResult<Triple<SupplierPaymentRecord, Supplier, SupplierLedgerEntry>>

  suspend fun createSalesReturn(
    session: AuthSession,
    store: Store,
    request: CreateSalesReturnRequest,
  ): AppResult<SalesReturnRecord>

  suspend fun createPurchaseReturn(
    session: AuthSession,
    store: Store,
    request: CreatePurchaseReturnRequest,
  ): AppResult<PurchaseReturnRecord>

  suspend fun recordExpense(
    session: AuthSession,
    store: Store,
    request: RecordExpenseRequest,
  ): AppResult<Pair<ExpenseRecord, CashbookEntry>>

  suspend fun recordCashbookAdjustment(
    session: AuthSession,
    store: Store,
    request: RecordCashbookAdjustmentRequest,
  ): AppResult<CashbookEntry>

  suspend fun closeDailyRegister(
    session: AuthSession,
    store: Store,
    request: CloseDailyRegisterRequest,
  ): AppResult<DailyClosingRecord>
}

/**
 * Strictly read-only Firestore gateway for branch balances, immutable movements,
 * stock counts, transfers, and reconciliation reports. Clients never write balances directly.
 */
interface InventoryReadGateway {
  suspend fun fetchInventorySnapshot(
    session: AuthSession,
    store: Store,
  ): AppResult<InventorySyncSnapshot>
}

/**
 * Strictly read-only Firestore gateway for POS invoices, payments, customers, and credit ledger entries.
 */
interface PosReadGateway {
  suspend fun fetchPosSnapshot(
    session: AuthSession,
    store: Store,
  ): AppResult<PosSyncSnapshot>
}

/**
 * Strictly read-only Firestore gateway for Phase 5 suppliers, purchase orders,
 * supplier invoices/payments/ledgers, sales/purchase returns, expenses, cashbook, and daily closings.
 */
interface FinanceReadGateway {
  suspend fun fetchFinanceSnapshot(
    session: AuthSession,
    store: Store,
  ): AppResult<FinanceSyncSnapshot>
}

interface SessionRepository {
  val currentSession: StateFlow<AuthSession?>

  suspend fun loadCachedSession(environment: EnvironmentMode): AuthSession?

  suspend fun saveSession(session: AuthSession)

  suspend fun clearSession()

  suspend fun getSelectedEnvironment(): EnvironmentMode

  suspend fun setSelectedEnvironment(environment: EnvironmentMode)
}

interface StoreRepository {
  fun observeCachedStores(): Flow<List<Store>>

  suspend fun syncStores(session: AuthSession): AppResult<List<Store>>

  suspend fun initializeStore(
    session: AuthSession,
    name: String,
    code: String,
    currencyCode: String,
    timezone: String,
  ): AppResult<Pair<Store, EmployeeMembership>>

  suspend fun updateStore(
    session: AuthSession,
    store: Store,
    name: String,
    code: String,
    currencyCode: String,
    timezone: String,
  ): AppResult<Store>

  suspend fun clearCache()
}

interface MembershipRepository {
  fun observeCachedMembers(storeId: String): Flow<List<EmployeeMembership>>

  suspend fun syncMembers(
    session: AuthSession,
    store: Store,
  ): AppResult<List<EmployeeMembership>>

  suspend fun addOrInviteMember(
    session: AuthSession,
    store: Store,
    email: String,
    displayName: String,
    role: EmployeeRole,
    employeeUid: String?,
  ): AppResult<EmployeeMembership>

  suspend fun updateMember(
    session: AuthSession,
    store: Store,
    member: EmployeeMembership,
    newRole: EmployeeRole,
    newStatus: MembershipStatus,
  ): AppResult<EmployeeMembership>

  suspend fun fetchPendingInvites(session: AuthSession): AppResult<List<StoreInvite>>

  suspend fun acceptInvite(session: AuthSession, invite: StoreInvite): AppResult<Unit>

  suspend fun fetchAuditLogs(session: AuthSession, store: Store): AppResult<List<AuditLogEntry>>

  suspend fun clearCache()
}

interface CatalogRepository {
  fun observeProducts(storeId: String): Flow<List<Product>>
  fun observeCategories(storeId: String): Flow<List<ProductCategory>>
  fun observeBrands(storeId: String): Flow<List<Brand>>

  suspend fun syncCatalog(session: AuthSession, store: Store): AppResult<CatalogSyncSnapshot>

  suspend fun allocateSku(
    session: AuthSession,
    store: Store,
    categoryCode: String?,
    brandCode: String?,
    productName: String,
  ): AppResult<String>

  suspend fun upsertCategory(
    session: AuthSession,
    store: Store,
    categoryId: String?,
    name: String,
    code: String,
    description: String,
  ): AppResult<ProductCategory>

  suspend fun deleteCategory(
    session: AuthSession,
    store: Store,
    categoryId: String,
  ): AppResult<Unit>

  suspend fun upsertBrand(
    session: AuthSession,
    store: Store,
    brandId: String?,
    name: String,
    code: String,
  ): AppResult<Brand>

  suspend fun deleteBrand(
    session: AuthSession,
    store: Store,
    brandId: String,
  ): AppResult<Unit>

  suspend fun validateBarcodeUnique(
    session: AuthSession,
    storeId: String,
    barcode: String,
    excludingProductId: String?,
  ): AppResult<Boolean>

  suspend fun upsertProduct(
    session: AuthSession,
    store: Store,
    input: ProductUpsertInput,
  ): AppResult<Product>

  suspend fun deleteProduct(
    session: AuthSession,
    store: Store,
    product: Product,
  ): AppResult<Unit>

  suspend fun lookupByBarcode(
    session: AuthSession,
    storeId: String,
    barcode: String,
  ): AppResult<Product?>

  suspend fun searchProducts(
    storeId: String,
    query: String,
    categoryId: String?,
    brandId: String?,
  ): List<Product>

  suspend fun fetchPriceHistory(
    session: AuthSession,
    store: Store,
    productId: String,
  ): AppResult<List<PriceHistoryEntry>>

  suspend fun initializeStock(
    session: AuthSession,
    store: Store,
    product: Product,
    quantity: Int,
    reorderPoint: Int,
    location: String,
    note: String,
  ): AppResult<Pair<Product, StockInitializationRecord>>

  suspend fun importProducts(
    session: AuthSession,
    store: Store,
    rows: List<ProductUpsertInput>,
  ): AppResult<CsvImportSummary>

  suspend fun clearCache()
}

interface InventoryRepository {
  fun observeBranches(storeId: String): Flow<List<Branch>>
  fun observeBalances(storeId: String, branchId: String?): Flow<List<InventoryBalance>>
  fun observeMovements(storeId: String, branchId: String?): Flow<List<InventoryMovement>>
  fun observeStockCounts(storeId: String, branchId: String?): Flow<List<StockCountRecord>>
  fun observeStockTransfers(storeId: String): Flow<List<StockTransferRecord>>

  suspend fun syncInventory(session: AuthSession, store: Store): AppResult<InventorySyncSnapshot>

  suspend fun upsertBranch(
    session: AuthSession,
    store: Store,
    branchId: String?,
    code: String,
    name: String,
    address: String,
    isDefault: Boolean,
    isActive: Boolean,
  ): AppResult<Branch>

  suspend fun receiveStock(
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
  ): AppResult<Pair<InventoryBalance, InventoryMovement>>

  suspend fun adjustStock(
    session: AuthSession,
    store: Store,
    branchId: String,
    productId: String,
    deltaScaled: Long,
    unitOfMeasure: UnitOfMeasure,
    reason: String,
    note: String,
    idempotencyKey: String,
  ): AppResult<Pair<InventoryBalance, InventoryMovement>>

  suspend fun recordDamagedStock(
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
  ): AppResult<Pair<InventoryBalance, InventoryMovement>>

  suspend fun submitStockCount(
    session: AuthSession,
    store: Store,
    branchId: String,
    productId: String,
    countedScaled: Long,
    unitOfMeasure: UnitOfMeasure,
    note: String,
    idempotencyKey: String,
  ): AppResult<Triple<InventoryBalance, StockCountRecord, InventoryMovement?>>

  suspend fun transferStock(
    session: AuthSession,
    store: Store,
    fromBranchId: String,
    toBranchId: String,
    productId: String,
    qtyScaled: Long,
    note: String,
    idempotencyKey: String,
  ): AppResult<Triple<StockTransferRecord, InventoryBalance, InventoryBalance>>

  suspend fun reconcileBranchInventory(
    session: AuthSession,
    store: Store,
    branchId: String,
  ): AppResult<ReconciliationReport>

  suspend fun clearCache()
}

interface PosRepository {
  fun observeCustomers(storeId: String): Flow<List<Customer>>
  fun observeInvoices(storeId: String): Flow<List<SaleInvoice>>
  fun observePayments(storeId: String): Flow<List<SalePaymentRecord>>
  fun observeCustomerLedger(storeId: String, customerId: String?): Flow<List<CustomerLedgerEntry>>

  suspend fun syncPos(session: AuthSession, store: Store): AppResult<PosSyncSnapshot>

  suspend fun upsertCustomer(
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
  ): AppResult<Customer>

  suspend fun createSale(
    session: AuthSession,
    store: Store,
    request: CreateSaleRequest,
  ): AppResult<SaleInvoice>

  suspend fun recordCustomerPayment(
    session: AuthSession,
    store: Store,
    customerId: String,
    invoiceId: String?,
    amountCents: Long,
    method: PaymentMethod,
    reference: String,
    note: String,
    idempotencyKey: String,
    allocations: List<PaymentAllocationInput> = emptyList(),
  ): AppResult<Triple<Customer, CustomerLedgerEntry, SaleInvoice?>>

  suspend fun clearCache()
}

interface FinanceRepository {
  fun observeSuppliers(storeId: String): Flow<List<Supplier>>
  fun observePurchaseOrders(storeId: String): Flow<List<PurchaseOrder>>
  fun observeSupplierInvoices(storeId: String): Flow<List<SupplierInvoice>>
  fun observeSupplierPayments(storeId: String): Flow<List<SupplierPaymentRecord>>
  fun observeSupplierLedger(storeId: String, supplierId: String?): Flow<List<SupplierLedgerEntry>>
  fun observeSalesReturns(storeId: String): Flow<List<SalesReturnRecord>>
  fun observePurchaseReturns(storeId: String): Flow<List<PurchaseReturnRecord>>
  fun observeExpenses(storeId: String): Flow<List<ExpenseRecord>>
  fun observeCashbookEntries(storeId: String, branchId: String?): Flow<List<CashbookEntry>>
  fun observeDailyClosings(storeId: String, branchId: String?): Flow<List<DailyClosingRecord>>

  suspend fun syncFinance(session: AuthSession, store: Store): AppResult<FinanceSyncSnapshot>

  suspend fun upsertSupplier(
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
  ): AppResult<Supplier>

  suspend fun createPurchaseOrder(
    session: AuthSession,
    store: Store,
    request: CreatePurchaseOrderRequest,
  ): AppResult<PurchaseOrder>

  suspend fun receivePurchaseOrder(
    session: AuthSession,
    store: Store,
    request: ReceivePurchaseOrderRequest,
  ): AppResult<Pair<PurchaseOrder, SupplierInvoice?>>

  suspend fun cancelPurchaseOrder(
    session: AuthSession,
    store: Store,
    purchaseOrderId: String,
    reason: String,
  ): AppResult<PurchaseOrder>

  suspend fun createSupplierInvoice(
    session: AuthSession,
    store: Store,
    request: CreateSupplierInvoiceRequest,
  ): AppResult<Triple<SupplierInvoice, Supplier, SupplierLedgerEntry>>

  suspend fun recordSupplierPayment(
    session: AuthSession,
    store: Store,
    request: RecordSupplierPaymentRequest,
  ): AppResult<Triple<SupplierPaymentRecord, Supplier, SupplierLedgerEntry>>

  suspend fun createSalesReturn(
    session: AuthSession,
    store: Store,
    request: CreateSalesReturnRequest,
  ): AppResult<SalesReturnRecord>

  suspend fun createPurchaseReturn(
    session: AuthSession,
    store: Store,
    request: CreatePurchaseReturnRequest,
  ): AppResult<PurchaseReturnRecord>

  suspend fun recordExpense(
    session: AuthSession,
    store: Store,
    request: RecordExpenseRequest,
  ): AppResult<Pair<ExpenseRecord, CashbookEntry>>

  suspend fun recordCashbookAdjustment(
    session: AuthSession,
    store: Store,
    request: RecordCashbookAdjustmentRequest,
  ): AppResult<CashbookEntry>

  suspend fun closeDailyRegister(
    session: AuthSession,
    store: Store,
    request: CloseDailyRegisterRequest,
  ): AppResult<DailyClosingRecord>

  suspend fun clearCache()
}

interface NetworkMonitor {
  val isOnline: StateFlow<Boolean>
  fun checkIsOnlineNow(): Boolean
}

interface SyncScheduler {
  fun enqueueImmediateSync(storeId: String)
  fun schedulePeriodicSync(storeId: String)
  fun cancelSync(storeId: String)
}

interface SyncRepository {
  fun observePendingOperations(storeId: String): Flow<List<PendingSyncOperation>>
  fun observeSyncCheckpoint(storeId: String): Flow<SyncCheckpoint?>

  suspend fun listPendingOperations(storeId: String): List<PendingSyncOperation>
  suspend fun listDueOperations(storeId: String, nowEpochMs: Long): List<PendingSyncOperation>
  suspend fun enqueueOperation(operation: PendingSyncOperation)
  suspend fun updateOperationState(
    id: String,
    status: SyncOperationStatus,
    attemptCount: Int,
    nextRetryAtEpochMs: Long,
    conflictDetails: SyncConflictDetails?,
    lastError: String,
    updatedAtEpochMs: Long,
  )
  suspend fun updateOperationPayloadAndRetry(
    id: String,
    newIdempotencyKey: String,
    newPayloadJson: String,
    newSummarySubtitle: String,
    updatedAtEpochMs: Long,
  )
  suspend fun removeOperation(id: String)
  suspend fun removeOperationByIdempotencyKey(idempotencyKey: String)
  suspend fun getCheckpoint(storeId: String): SyncCheckpoint?
  suspend fun upsertCheckpoint(checkpoint: SyncCheckpoint)
  suspend fun clearStoreQueue(storeId: String)
  suspend fun clearAllSyncState()
}

