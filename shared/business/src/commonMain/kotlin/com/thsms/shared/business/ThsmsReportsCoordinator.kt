package com.thsms.shared.business

import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.core.currentEpochMillis
import com.thsms.shared.domain.gateway.CatalogRepository
import com.thsms.shared.domain.gateway.FinanceRepository
import com.thsms.shared.domain.gateway.InventoryRepository
import com.thsms.shared.domain.gateway.PosRepository
import com.thsms.shared.domain.model.Branch
import com.thsms.shared.domain.model.Customer
import com.thsms.shared.domain.model.DailyClosingRecord
import com.thsms.shared.domain.model.DateRangeFilter
import com.thsms.shared.domain.model.ExpenseRecord
import com.thsms.shared.domain.model.InventoryBalance
import com.thsms.shared.domain.model.InventoryMovement
import com.thsms.shared.domain.model.Product
import com.thsms.shared.domain.model.ReportPeriod
import com.thsms.shared.domain.model.ReportSection
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.SalesReturnRecord
import com.thsms.shared.domain.model.Store
import com.thsms.shared.domain.model.StoreAnalyticsDashboard
import com.thsms.shared.domain.model.Supplier
import com.thsms.shared.domain.model.SupplierInvoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ThsmsReportsState(
  val activeStoreId: String? = null,
  val selectedSection: ReportSection = ReportSection.OVERVIEW,
  val selectedPeriod: ReportPeriod = ReportPeriod.LAST_30_DAYS,
  val selectedBranchId: String? = null,
  val branches: List<Branch> = emptyList(),
  val dashboard: StoreAnalyticsDashboard = StoreAnalyticsDashboard(),
  val isBusy: Boolean = false,
  val bannerError: String? = null,
  val bannerInfo: String? = null,
)

class ThsmsReportsCoordinator(
  private val catalogRepository: CatalogRepository,
  private val inventoryRepository: InventoryRepository,
  private val posRepository: PosRepository,
  private val financeRepository: FinanceRepository,
  dispatchers: AppDispatchers,
) {
  private val scope = CoroutineScope(SupervisorJob() + dispatchers.main)
  private var observeJob: Job? = null
  private var boundStore: Store? = null

  private val filterFlow = MutableStateFlow(AnalyticsEngine.resolveFilterDates(ReportPeriod.LAST_30_DAYS))

  private val _state = MutableStateFlow(ThsmsReportsState())
  val state: StateFlow<ThsmsReportsState> = _state.asStateFlow()

  private data class SnapshotBundle(
    val products: List<Product>,
    val branches: List<Branch>,
    val balances: List<InventoryBalance>,
    val movements: List<InventoryMovement>,
    val invoices: List<SaleInvoice>,
    val salesReturns: List<SalesReturnRecord>,
    val expenses: List<ExpenseRecord>,
    val customers: List<Customer>,
    val suppliers: List<Supplier>,
    val supplierInvoices: List<SupplierInvoice>,
    val dailyClosings: List<DailyClosingRecord>,
    val filter: DateRangeFilter,
  )

  fun bindStore(store: Store) {
    val previousId = boundStore?.id
    boundStore = store
    if (previousId == store.id && observeJob != null) return

    observeJob?.cancel()
    val defaultFilter = AnalyticsEngine.resolveFilterDates(_state.value.selectedPeriod, branchId = null)
    filterFlow.value = defaultFilter
    _state.update {
      ThsmsReportsState(
        activeStoreId = store.id,
        selectedSection = it.selectedSection,
        selectedPeriod = it.selectedPeriod,
        dashboard = StoreAnalyticsDashboard(
          storeName = store.name,
          storeCode = store.code,
          currencyCode = store.currencyCode,
          filter = defaultFilter,
        ),
      )
    }

    val storeId = store.id
    val catalogAndInventoryFlow = combine(
      catalogRepository.observeProducts(storeId),
      inventoryRepository.observeBranches(storeId),
      inventoryRepository.observeBalances(storeId, branchId = null),
      inventoryRepository.observeMovements(storeId, branchId = null),
    ) { products, branches, balances, movements ->
      listOf(products, branches, balances, movements)
    }

    val posAndReturnsFlow = combine(
      posRepository.observeInvoices(storeId),
      posRepository.observeCustomers(storeId),
      financeRepository.observeSalesReturns(storeId),
      financeRepository.observeExpenses(storeId),
    ) { invoices, customers, returns, expenses ->
      listOf(invoices, customers, returns, expenses)
    }

    val apAndClosingsFlow = combine(
      financeRepository.observeSuppliers(storeId),
      financeRepository.observeSupplierInvoices(storeId),
      financeRepository.observeDailyClosings(storeId, branchId = null),
      filterFlow,
    ) { suppliers, supplierInvoices, closings, filter ->
      listOf(suppliers, supplierInvoices, closings, filter)
    }

    observeJob = scope.launch {
      combine(catalogAndInventoryFlow, posAndReturnsFlow, apAndClosingsFlow) { catInv, posFin, apClose ->
        @Suppress("UNCHECKED_CAST")
        SnapshotBundle(
          products = catInv[0] as List<Product>,
          branches = catInv[1] as List<Branch>,
          balances = catInv[2] as List<InventoryBalance>,
          movements = catInv[3] as List<InventoryMovement>,
          invoices = posFin[0] as List<SaleInvoice>,
          customers = posFin[1] as List<Customer>,
          salesReturns = posFin[2] as List<SalesReturnRecord>,
          expenses = posFin[3] as List<ExpenseRecord>,
          suppliers = apClose[0] as List<Supplier>,
          supplierInvoices = apClose[1] as List<SupplierInvoice>,
          dailyClosings = apClose[2] as List<DailyClosingRecord>,
          filter = apClose[3] as DateRangeFilter,
        )
      }.collect { bundle ->
        val currentStore = boundStore ?: store
        val dashboard = AnalyticsEngine.buildDashboard(
          store = currentStore,
          filter = bundle.filter,
          products = bundle.products,
          balances = bundle.balances,
          movements = bundle.movements,
          invoices = bundle.invoices,
          salesReturns = bundle.salesReturns,
          expenses = bundle.expenses,
          customers = bundle.customers,
          suppliers = bundle.suppliers,
          supplierInvoices = bundle.supplierInvoices,
          dailyClosings = bundle.dailyClosings,
          nowEpochMs = currentEpochMillis(),
        )
        _state.update { current ->
          current.copy(
            branches = bundle.branches,
            selectedPeriod = bundle.filter.period,
            selectedBranchId = bundle.filter.branchId,
            dashboard = dashboard,
          )
        }
      }
    }
  }

  fun selectSection(section: ReportSection) {
    _state.update { it.copy(selectedSection = section) }
  }

  fun selectPeriod(period: ReportPeriod) {
    val branchId = _state.value.selectedBranchId
    filterFlow.value = AnalyticsEngine.resolveFilterDates(period, branchId = branchId)
  }

  fun selectBranch(branchId: String?) {
    val period = _state.value.selectedPeriod
    filterFlow.value = AnalyticsEngine.resolveFilterDates(period, branchId = branchId)
  }

  fun setInfoBanner(message: String) {
    _state.update { it.copy(bannerInfo = message, bannerError = null) }
  }

  fun setErrorBanner(message: String) {
    _state.update { it.copy(bannerError = message) }
  }

  fun clearBanners() {
    _state.update { it.copy(bannerError = null, bannerInfo = null) }
  }

  fun clearSessionData() {
    observeJob?.cancel()
    observeJob = null
    boundStore = null
    _state.value = ThsmsReportsState()
  }
}
