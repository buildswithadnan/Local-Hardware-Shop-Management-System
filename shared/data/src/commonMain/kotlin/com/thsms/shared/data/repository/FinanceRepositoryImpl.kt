package com.thsms.shared.data.repository

import com.thsms.shared.core.AppResult
import com.thsms.shared.core.onSuccess
import com.thsms.shared.database.ThsmsFinanceLocalDataSource
import com.thsms.shared.domain.gateway.CloudFunctionsGateway
import com.thsms.shared.domain.gateway.FinanceReadGateway
import com.thsms.shared.domain.gateway.FinanceRepository
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.CashbookEntry
import com.thsms.shared.domain.model.CloseDailyRegisterRequest
import com.thsms.shared.domain.model.CreatePurchaseOrderRequest
import com.thsms.shared.domain.model.CreatePurchaseReturnRequest
import com.thsms.shared.domain.model.CreateSalesReturnRequest
import com.thsms.shared.domain.model.CreateSupplierInvoiceRequest
import com.thsms.shared.domain.model.DailyClosingRecord
import com.thsms.shared.domain.model.ExpenseRecord
import com.thsms.shared.domain.model.FinanceSyncSnapshot
import com.thsms.shared.domain.model.PurchaseOrder
import com.thsms.shared.domain.model.PurchaseReturnRecord
import com.thsms.shared.domain.model.ReceivePurchaseOrderRequest
import com.thsms.shared.domain.model.RecordCashbookAdjustmentRequest
import com.thsms.shared.domain.model.RecordExpenseRequest
import com.thsms.shared.domain.model.RecordSupplierPaymentRequest
import com.thsms.shared.domain.model.SalesReturnRecord
import com.thsms.shared.domain.model.Store
import com.thsms.shared.domain.model.Supplier
import com.thsms.shared.domain.model.SupplierInvoice
import com.thsms.shared.domain.model.SupplierLedgerEntry
import com.thsms.shared.domain.model.SupplierPaymentRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class FinanceRepositoryImpl(
  private val financeReadGateway: FinanceReadGateway,
  private val cloudFunctionsGateway: CloudFunctionsGateway,
  private val localDataSource: ThsmsFinanceLocalDataSource,
) : FinanceRepository {

  override fun observeSuppliers(storeId: String): Flow<List<Supplier>> =
    localDataSource.observeSuppliers(storeId)

  override fun observePurchaseOrders(storeId: String): Flow<List<PurchaseOrder>> =
    localDataSource.observePurchaseOrders(storeId)

  override fun observeSupplierInvoices(storeId: String): Flow<List<SupplierInvoice>> =
    localDataSource.observeSupplierInvoices(storeId)

  override fun observeSupplierPayments(storeId: String): Flow<List<SupplierPaymentRecord>> =
    localDataSource.observeSupplierPayments(storeId)

  override fun observeSupplierLedger(storeId: String, supplierId: String?): Flow<List<SupplierLedgerEntry>> =
    localDataSource.observeSupplierLedger(storeId).map { list ->
      if (supplierId.isNullOrBlank()) list else list.filter { it.supplierId == supplierId }
    }

  override fun observeSalesReturns(storeId: String): Flow<List<SalesReturnRecord>> =
    localDataSource.observeSalesReturns(storeId)

  override fun observePurchaseReturns(storeId: String): Flow<List<PurchaseReturnRecord>> =
    localDataSource.observePurchaseReturns(storeId)

  override fun observeExpenses(storeId: String): Flow<List<ExpenseRecord>> =
    localDataSource.observeExpenses(storeId)

  override fun observeCashbookEntries(storeId: String, branchId: String?): Flow<List<CashbookEntry>> =
    localDataSource.observeCashbookEntries(storeId).map { list ->
      if (branchId.isNullOrBlank()) list else list.filter { it.branchId == branchId }
    }

  override fun observeDailyClosings(storeId: String, branchId: String?): Flow<List<DailyClosingRecord>> =
    localDataSource.observeDailyClosings(storeId).map { list ->
      if (branchId.isNullOrBlank()) list else list.filter { it.branchId == branchId }
    }

  override suspend fun syncFinance(session: AuthSession, store: Store): AppResult<FinanceSyncSnapshot> =
    financeReadGateway.fetchFinanceSnapshot(session, store).onSuccess { snapshot ->
      localDataSource.replaceFinanceSnapshot(store.id, snapshot)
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
  ): AppResult<Supplier> =
    cloudFunctionsGateway.upsertSupplier(
      session = session,
      store = store,
      supplierId = supplierId,
      name = name,
      contactName = contactName,
      phone = phone,
      email = email,
      address = address,
      taxId = taxId,
      paymentTermsDays = paymentTermsDays,
      notes = notes,
      isActive = isActive,
    ).onSuccess { localDataSource.upsertSupplierLocally(it) }

  override suspend fun createPurchaseOrder(
    session: AuthSession,
    store: Store,
    request: CreatePurchaseOrderRequest,
  ): AppResult<PurchaseOrder> =
    cloudFunctionsGateway.createPurchaseOrder(session, store, request).onSuccess {
      localDataSource.upsertPurchaseOrderAndInvoice(it, null)
    }

  override suspend fun receivePurchaseOrder(
    session: AuthSession,
    store: Store,
    request: ReceivePurchaseOrderRequest,
  ): AppResult<Pair<PurchaseOrder, SupplierInvoice?>> =
    cloudFunctionsGateway.receivePurchaseOrder(session, store, request).onSuccess { (po, inv) ->
      localDataSource.upsertPurchaseOrderAndInvoice(po, inv)
    }

  override suspend fun cancelPurchaseOrder(
    session: AuthSession,
    store: Store,
    purchaseOrderId: String,
    reason: String,
  ): AppResult<PurchaseOrder> =
    cloudFunctionsGateway.cancelPurchaseOrder(session, store, purchaseOrderId, reason).onSuccess {
      localDataSource.upsertPurchaseOrderAndInvoice(it, null)
    }

  override suspend fun createSupplierInvoice(
    session: AuthSession,
    store: Store,
    request: CreateSupplierInvoiceRequest,
  ): AppResult<Triple<SupplierInvoice, Supplier, SupplierLedgerEntry>> =
    cloudFunctionsGateway.createSupplierInvoice(session, store, request).onSuccess { (inv, sup, led) ->
      localDataSource.recordSupplierInvoiceLocally(inv, sup, led)
    }

  override suspend fun recordSupplierPayment(
    session: AuthSession,
    store: Store,
    request: RecordSupplierPaymentRequest,
  ): AppResult<Triple<SupplierPaymentRecord, Supplier, SupplierLedgerEntry>> =
    cloudFunctionsGateway.recordSupplierPayment(session, store, request).onSuccess { (pay, sup, led) ->
      localDataSource.recordSupplierPaymentLocally(pay, sup, led)
    }

  override suspend fun createSalesReturn(
    session: AuthSession,
    store: Store,
    request: CreateSalesReturnRequest,
  ): AppResult<SalesReturnRecord> =
    cloudFunctionsGateway.createSalesReturn(session, store, request).onSuccess {
      localDataSource.recordSalesReturnLocally(it)
    }

  override suspend fun createPurchaseReturn(
    session: AuthSession,
    store: Store,
    request: CreatePurchaseReturnRequest,
  ): AppResult<PurchaseReturnRecord> =
    cloudFunctionsGateway.createPurchaseReturn(session, store, request).onSuccess {
      localDataSource.recordPurchaseReturnLocally(it)
    }

  override suspend fun recordExpense(
    session: AuthSession,
    store: Store,
    request: RecordExpenseRequest,
  ): AppResult<Pair<ExpenseRecord, CashbookEntry>> =
    cloudFunctionsGateway.recordExpense(session, store, request).onSuccess { (exp, cb) ->
      localDataSource.recordExpenseLocally(exp, cb)
    }

  override suspend fun recordCashbookAdjustment(
    session: AuthSession,
    store: Store,
    request: RecordCashbookAdjustmentRequest,
  ): AppResult<CashbookEntry> =
    cloudFunctionsGateway.recordCashbookAdjustment(session, store, request).onSuccess {
      localDataSource.recordCashbookEntryLocally(it)
    }

  override suspend fun closeDailyRegister(
    session: AuthSession,
    store: Store,
    request: CloseDailyRegisterRequest,
  ): AppResult<DailyClosingRecord> =
    cloudFunctionsGateway.closeDailyRegister(session, store, request).onSuccess {
      localDataSource.recordDailyClosingLocally(it)
    }

  override suspend fun clearCache() {
    localDataSource.clearFinanceCache()
  }
}
