package com.thsms.shared.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thsms.shared.business.PriceFormatter
import com.thsms.shared.business.ThsmsCatalogCoordinator
import com.thsms.shared.business.ThsmsFinanceCoordinator
import com.thsms.shared.business.ThsmsInventoryCoordinator
import com.thsms.shared.business.ThsmsPosCoordinator
import com.thsms.shared.domain.model.Customer
import com.thsms.shared.domain.model.PurchaseOrder
import com.thsms.shared.domain.model.SessionState
import com.thsms.shared.domain.model.Supplier
import com.thsms.shared.domain.model.SupplierInvoice
import com.thsms.shared.ui.components.StatusBanner

@Composable
fun FinanceScreen(
  authState: SessionState.Authenticated,
  financeCoordinator: ThsmsFinanceCoordinator,
  posCoordinator: ThsmsPosCoordinator,
  catalogCoordinator: ThsmsCatalogCoordinator,
  inventoryCoordinator: ThsmsInventoryCoordinator,
  modifier: Modifier = Modifier,
) {
  val financeState by financeCoordinator.state.collectAsState()
  val posState by posCoordinator.state.collectAsState()
  val catalogState by catalogCoordinator.state.collectAsState()
  val inventoryState by inventoryCoordinator.state.collectAsState()

  val session = authState.session
  val store = authState.activeStore
  val caps = authState.capabilities

  LaunchedEffect(inventoryState.branches) {
    financeCoordinator.ensureBranchSelected(inventoryState.branches)
  }

  var activeTab by remember { mutableIntStateOf(0) }
  var supplierEditorTarget by remember { mutableStateOf<Pair<Boolean, Supplier?>>(false to null) }
  var showCreatePoDialog by remember { mutableStateOf(false) }
  var receivePoTarget by remember { mutableStateOf<PurchaseOrder?>(null) }
  var createBillSupplier by remember { mutableStateOf<Supplier?>(null) }
  var paySupplierTarget by remember { mutableStateOf<Pair<Supplier, SupplierInvoice?>?>(null) }
  var salesReturnDialogOpen by remember { mutableStateOf(false) }
  var purchaseReturnTarget by remember { mutableStateOf<Pair<Boolean, PurchaseOrder?>>(false to null) }
  var showExpenseDialog by remember { mutableStateOf(false) }
  var showCashbookDialog by remember { mutableStateOf(false) }
  var showCloseRegisterDialog by remember { mutableStateOf(false) }
  var customerCollectTarget by remember { mutableStateOf<Customer?>(null) }

  val activeBranch = inventoryState.branches.firstOrNull { it.id == financeState.selectedBranchId }
    ?: inventoryState.branches.firstOrNull { it.isDefault }
    ?: inventoryState.branches.firstOrNull()

  val returnableInvoices = remember(posState.invoices) {
    posState.invoices.filter { inv ->
      inv.lineItems.any { line -> (line.qtyScaled - (inv.returnedQtyByProduct[line.productId] ?: 0L)) > 0L }
    }
  }
  val returnablePos = remember(financeState.purchaseOrders) {
    financeState.purchaseOrders.filter { po -> po.lines.any { it.returnableScaled > 0L } }
  }

  Column(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    StatusBanner(
      error = financeState.bannerError,
      info = financeState.bannerInfo,
      onDismiss = financeCoordinator::clearBanners,
    )

    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      inventoryState.branches.forEach { branch ->
        FilterChip(
          selected = activeBranch?.id == branch.id,
          onClick = { financeCoordinator.selectBranch(branch) },
          label = { Text("${branch.code} • ${branch.name}") },
          modifier = Modifier.testTag("finance_branch_${branch.code}"),
        )
      }
      Spacer(Modifier.weight(1f, fill = false))
      IconButton(
        onClick = {
          financeCoordinator.syncFinance(session, store)
          posCoordinator.syncPos(session, store)
        },
        enabled = !financeState.isBusy,
        modifier = Modifier.size(48.dp).testTag("finance_refresh_button"),
      ) {
        Icon(Icons.Filled.Refresh, contentDescription = "Refresh finance data")
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      FinanceKpiPill("Expected Drawer", PriceFormatter.formatMinorUnits(financeState.todayExpectedCashCents, store.currencyCode))
      FinanceKpiPill("Digital Net", PriceFormatter.formatMinorUnits(financeState.todayDigitalNetCents, store.currencyCode))
      FinanceKpiPill("Expenses", PriceFormatter.formatMinorUnits(financeState.todayExpensesCents, store.currencyCode))
      FinanceKpiPill("Vendor Payables", PriceFormatter.formatMinorUnits(financeState.totalPayableCents, store.currencyCode))
    }

    PrimaryScrollableTabRow(selectedTabIndex = activeTab, edgePadding = 0.dp) {
      Tab(
        selected = activeTab == 0,
        onClick = { activeTab = 0 },
        text = { Text("Daily Close") },
        modifier = Modifier.testTag("finance_tab_daily_close"),
      )
      Tab(
        selected = activeTab == 1,
        onClick = { activeTab = 1 },
        text = { Text("Purchasing") },
        modifier = Modifier.testTag("finance_tab_purchasing"),
      )
      Tab(
        selected = activeTab == 2,
        onClick = { activeTab = 2 },
        text = { Text("Returns") },
        modifier = Modifier.testTag("finance_tab_returns"),
      )
      Tab(
        selected = activeTab == 3,
        onClick = { activeTab = 3 },
        text = { Text("Cashbook") },
        modifier = Modifier.testTag("finance_tab_cashbook"),
      )
      Tab(
        selected = activeTab == 4,
        onClick = { activeTab = 4 },
        text = { Text("Ledgers") },
        modifier = Modifier.testTag("finance_tab_ledgers"),
      )
    }

    when (activeTab) {
      0 -> DailyCloseTabContent(
        financeState = financeState,
        canManageFinance = caps.canManageFinance,
        canCloseRegister = caps.canCloseRegister,
        hasActiveBranch = activeBranch != null,
        onOpenCashbookAdjustment = { showCashbookDialog = true },
        onOpenRecordExpense = { showExpenseDialog = true },
        onOpenCloseRegister = { showCloseRegisterDialog = true },
      )
      1 -> PurchasingTabContent(
        financeState = financeState,
        canManagePurchasing = caps.canManagePurchasing,
        canManageFinance = caps.canManageFinance,
        hasProducts = catalogState.products.any { it.isActive },
        onNewSupplier = { supplierEditorTarget = true to null },
        onEditSupplier = { supplierEditorTarget = true to it },
        onNewPo = { showCreatePoDialog = true },
        onReceivePo = { receivePoTarget = it },
        onPurchaseReturnPo = { purchaseReturnTarget = true to it },
        onCancelPo = { po -> financeCoordinator.cancelPurchaseOrder(session, store, po.id, "Cancelled by staff") },
        onNewSupplierInvoice = { createBillSupplier = it },
        onPaySupplier = { sup, bill -> paySupplierTarget = sup to bill },
      )
      2 -> ReturnsTabContent(
        financeState = financeState,
        hasReturnableInvoices = returnableInvoices.isNotEmpty(),
        hasReturnablePos = returnablePos.isNotEmpty(),
        canProcessReturns = caps.canProcessReturns,
        canManagePurchasing = caps.canManagePurchasing,
        onNewSalesReturn = { salesReturnDialogOpen = true },
        onNewPurchaseReturn = { purchaseReturnTarget = true to null },
      )
      3 -> CashbookAndExpensesTabContent(
        financeState = financeState,
        canManageFinance = caps.canManageFinance,
        hasActiveBranch = activeBranch != null,
        onOpenRecordExpense = { showExpenseDialog = true },
        onOpenCashbookAdjustment = { showCashbookDialog = true },
      )
      else -> LedgersTabContent(
        financeState = financeState,
        posState = posState,
        canManageFinance = caps.canManageFinance,
        canManageCustomers = caps.canManageCustomers,
        onPaySupplier = { sup -> paySupplierTarget = sup to null },
        onCollectCustomer = { cust -> customerCollectTarget = cust },
      )
    }
  }

  if (supplierEditorTarget.first) {
    val existing = supplierEditorTarget.second
    SupplierEditorDialog(
      existing = existing,
      isBusy = financeState.isBusy,
      onDismiss = { supplierEditorTarget = false to null },
      onSave = { name, contact, phone, email, address, taxId, terms, notes ->
        financeCoordinator.saveSupplier(session, store, existing?.id, name, contact, phone, email, address, taxId, terms, notes)
        supplierEditorTarget = false to null
      },
    )
  }

  if (showCreatePoDialog) {
    CreatePurchaseOrderDialog(
      suppliers = financeState.suppliers,
      products = catalogState.products,
      currencyCode = store.currencyCode,
      isBusy = financeState.isBusy,
      onDismiss = { showCreatePoDialog = false },
      onSubmit = { supId, lines, tax, note ->
        financeCoordinator.createPurchaseOrder(session, store, supId, lines, tax, note, activeBranch?.id)
        showCreatePoDialog = false
      },
    )
  }

  receivePoTarget?.let { po ->
    ReceivePurchaseOrderDialog(
      po = po,
      currencyCode = store.currencyCode,
      isBusy = financeState.isBusy,
      onDismiss = { receivePoTarget = null },
      onSubmit = { lines, autoInv, vendorInvNo, tax, note ->
        financeCoordinator.receivePurchaseOrder(
          session = session,
          store = store,
          purchaseOrderId = po.id,
          lines = lines,
          autoCreateInvoice = autoInv,
          vendorInvoiceNumber = vendorInvNo,
          invoiceTaxCents = tax,
          note = note,
          onInventoryMutated = { inventoryCoordinator.syncInventory(session, store) },
        )
        receivePoTarget = null
      },
    )
  }

  createBillSupplier?.let { sup ->
    CreateSupplierInvoiceDialog(
      supplier = sup,
      currencyCode = store.currencyCode,
      isBusy = financeState.isBusy,
      onDismiss = { createBillSupplier = null },
      onSubmit = { vendorInv, sub, tax, note ->
        financeCoordinator.createSupplierInvoice(session, store, sup.id, null, vendorInv, sub, tax, note, activeBranch?.id)
        createBillSupplier = null
      },
    )
  }

  paySupplierTarget?.let { (sup, bill) ->
    val supInvoices = financeState.supplierInvoices.filter { it.supplierId == sup.id && it.dueCents > 0L }
    RecordSupplierPaymentDialog(
      supplier = sup,
      openInvoices = supInvoices,
      preselectedInvoice = bill,
      currencyCode = store.currencyCode,
      isBusy = financeState.isBusy,
      onDismiss = { paySupplierTarget = null },
      onSubmit = { amount, method, ref, allocs, autoFifo, note ->
        financeCoordinator.recordSupplierPayment(session, store, sup.id, amount, method, ref, allocs, autoFifo, note, activeBranch?.id)
        paySupplierTarget = null
      },
    )
  }

  if (salesReturnDialogOpen) {
    CreateSalesReturnDialog(
      availableInvoices = returnableInvoices,
      initialInvoice = null,
      currencyCode = store.currencyCode,
      isBusy = financeState.isBusy,
      onDismiss = { salesReturnDialogOpen = false },
      onSubmit = { invId, lines, refundMethod, ref, reason, note ->
        financeCoordinator.createSalesReturn(
          session = session,
          store = store,
          invoiceId = invId,
          lines = lines,
          refundMethod = refundMethod,
          reference = ref,
          reason = reason,
          note = note,
          onCompleted = {
            posCoordinator.syncPos(session, store)
            inventoryCoordinator.syncInventory(session, store)
          },
        )
        salesReturnDialogOpen = false
      },
    )
  }

  if (purchaseReturnTarget.first) {
    CreatePurchaseReturnDialog(
      eligiblePurchaseOrders = returnablePos,
      initialPo = purchaseReturnTarget.second,
      currencyCode = store.currencyCode,
      isBusy = financeState.isBusy,
      onDismiss = { purchaseReturnTarget = false to null },
      onSubmit = { poId, lines, refundMethod, ref, reason, note ->
        financeCoordinator.createPurchaseReturn(
          session = session,
          store = store,
          purchaseOrderId = poId,
          supplierInvoiceId = null,
          lines = lines,
          refundMethod = refundMethod,
          reference = ref,
          reason = reason,
          note = note,
          onInventoryMutated = { inventoryCoordinator.syncInventory(session, store) },
        )
        purchaseReturnTarget = false to null
      },
    )
  }

  if (showExpenseDialog) {
    RecordExpenseDialog(
      currencyCode = store.currencyCode,
      isBusy = financeState.isBusy,
      onDismiss = { showExpenseDialog = false },
      onSubmit = { category, vendor, desc, amount, method, ref ->
        financeCoordinator.recordExpense(session, store, category, vendor, desc, amount, method, ref, activeBranch?.id)
        showExpenseDialog = false
      },
    )
  }

  if (showCashbookDialog) {
    CashbookAdjustmentDialog(
      currencyCode = store.currencyCode,
      isBusy = financeState.isBusy,
      onDismiss = { showCashbookDialog = false },
      onSubmit = { entryType, method, amount, ref, counterparty, note ->
        financeCoordinator.recordCashbookAdjustment(session, store, entryType, method, amount, ref, counterparty, note, activeBranch?.id)
        showCashbookDialog = false
      },
    )
  }

  if (showCloseRegisterDialog) {
    CloseDailyRegisterDialog(
      businessDate = financeState.activeBusinessDate,
      openingCashCents = financeState.todayOpeningFloatCents,
      cashInCents = financeState.todayCashInCents,
      cashOutCents = financeState.todayCashOutCents,
      currencyCode = store.currencyCode,
      isBusy = financeState.isBusy,
      onDismiss = { showCloseRegisterDialog = false },
      onSubmit = { date, opening, counted, note ->
        financeCoordinator.closeDailyRegister(session, store, date, opening, counted, note, activeBranch?.id)
        showCloseRegisterDialog = false
      },
    )
  }

  customerCollectTarget?.let { cust ->
    val custInvoices = posState.invoices.filter { it.customerId == cust.id && it.dueCents > 0L }
    RecordCustomerPaymentDialog(
      customer = cust,
      targetInvoice = null,
      openInvoices = custInvoices,
      currencyCode = store.currencyCode,
      isBusy = posState.isBusy,
      onDismiss = { customerCollectTarget = null },
      onSubmit = { amount, method, ref, note, allocs ->
        posCoordinator.recordCustomerPayment(session, store, cust.id, allocs.firstOrNull()?.invoiceId, amount, method, ref, note, allocs)
        financeCoordinator.syncFinance(session, store)
        customerCollectTarget = null
      },
    )
  }
}

@Composable
private fun FinanceKpiPill(label: String, value: String) {
  Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
      Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
  }
}
