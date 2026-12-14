package com.thsms.shared.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddBusiness
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Inventory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.thsms.shared.business.PriceFormatter
import com.thsms.shared.business.QuantityFixedPoint
import com.thsms.shared.business.ThsmsCatalogCoordinator
import com.thsms.shared.business.ThsmsInventoryCoordinator
import com.thsms.shared.business.ThsmsInventoryState
import com.thsms.shared.domain.model.Branch
import com.thsms.shared.domain.model.InventoryBalance
import com.thsms.shared.domain.model.InventoryMovement
import com.thsms.shared.domain.model.ReconciliationReport
import com.thsms.shared.domain.model.SessionState
import com.thsms.shared.domain.model.StockCountRecord
import com.thsms.shared.domain.model.StockTransferRecord
import com.thsms.shared.ui.components.StatusBanner

@Composable
fun InventoryScreen(
  authState: SessionState.Authenticated,
  inventoryCoordinator: ThsmsInventoryCoordinator,
  catalogCoordinator: ThsmsCatalogCoordinator,
  modifier: Modifier = Modifier,
) {
  val inventoryState by inventoryCoordinator.state.collectAsState()
  val catalogState by catalogCoordinator.state.collectAsState()
  val session = authState.session
  val store = authState.activeStore
  val canManage = authState.capabilities.canManageInventory

  var activeTab by remember { mutableIntStateOf(0) }
  var branchDialogTarget by remember { mutableStateOf<Pair<Boolean, Branch?>>(false to null) }
  var receiveProductId by remember { mutableStateOf<Pair<Boolean, String?>>(false to null) }
  var adjustBalanceTarget by remember { mutableStateOf<InventoryBalance?>(null) }
  var damagedBalanceTarget by remember { mutableStateOf<InventoryBalance?>(null) }
  var countDialogTarget by remember { mutableStateOf<Pair<Boolean, InventoryBalance?>>(false to null) }
  var transferProductTarget by remember { mutableStateOf<Pair<Boolean, String?>>(false to null) }

  val selectedBranch = inventoryState.selectedBranch
  val branchMovements = remember(inventoryState.movements, selectedBranch?.id, inventoryState.searchQuery) {
    val q = inventoryState.searchQuery.trim().lowercase()
    inventoryState.movements.filter { m ->
      val branchMatch = selectedBranch == null || m.branchId == selectedBranch.id
      val queryMatch = q.isEmpty() ||
        m.sku.lowercase().contains(q) ||
        m.productName.lowercase().contains(q) ||
        m.reason.lowercase().contains(q)
      branchMatch && queryMatch
    }
  }
  val branchCounts = remember(inventoryState.stockCounts, selectedBranch?.id) {
    inventoryState.stockCounts.filter { selectedBranch == null || it.branchId == selectedBranch.id }
  }

  Column(
    modifier = modifier.fillMaxSize(),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    StatusBanner(
      error = inventoryState.bannerError,
      info = inventoryState.bannerInfo,
      onDismiss = inventoryCoordinator::clearBanners,
    )

    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      inventoryState.branches.forEach { branch ->
        FilterChip(
          selected = selectedBranch?.id == branch.id,
          onClick = { inventoryCoordinator.selectBranch(branch.id, store.currencyCode) },
          label = { Text("${branch.code} • ${branch.name}") },
          modifier = Modifier.testTag("branch_chip_${branch.code}"),
        )
      }
      if (canManage) {
        OutlinedButton(
          onClick = { branchDialogTarget = true to null },
          enabled = !inventoryState.isBusy,
          modifier = Modifier.height(48.dp).testTag("inventory_new_branch_button"),
        ) {
          Icon(Icons.Filled.AddBusiness, contentDescription = "Create branch", modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Branch")
        }
        if (selectedBranch != null) {
          IconButton(
            onClick = { branchDialogTarget = true to selectedBranch },
            enabled = !inventoryState.isBusy,
            modifier = Modifier.size(48.dp).testTag("inventory_edit_branch_button"),
          ) {
            Icon(Icons.Filled.Edit, contentDescription = "Edit active branch")
          }
        }
      }
      IconButton(
        onClick = { inventoryCoordinator.syncInventory(session, store) },
        enabled = !inventoryState.isBusy,
        modifier = Modifier.size(48.dp).testTag("inventory_sync_button"),
      ) {
        Icon(Icons.Filled.Refresh, contentDescription = "Refresh inventory")
      }
      if (selectedBranch != null) {
        OutlinedButton(
          onClick = { inventoryCoordinator.runReconciliation(session, store, selectedBranch.id) },
          enabled = !inventoryState.isBusy,
          modifier = Modifier.height(48.dp).testTag("inventory_reconcile_button"),
        ) {
          Icon(Icons.Filled.Verified, contentDescription = "Reconcile ledger", modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Reconcile")
        }
      }
    }

    ValuationSummaryStrip(
      state = inventoryState,
      onToggleLowStock = {
        inventoryCoordinator.toggleLowStockOnly(!inventoryState.lowStockOnly, store.currencyCode)
      },
    )

    PrimaryTabRow(selectedTabIndex = activeTab) {
      Tab(
        selected = activeTab == 0,
        onClick = { activeTab = 0 },
        text = { Text("Balances (${inventoryState.filteredBalances.size})") },
        modifier = Modifier.testTag("inventory_tab_balances"),
      )
      Tab(
        selected = activeTab == 1,
        onClick = { activeTab = 1 },
        text = { Text("Movements (${branchMovements.size})") },
        modifier = Modifier.testTag("inventory_tab_movements"),
      )
      Tab(
        selected = activeTab == 2,
        onClick = { activeTab = 2 },
        text = { Text("Counts & Transfers") },
        modifier = Modifier.testTag("inventory_tab_counts_transfers"),
      )
    }

    when (activeTab) {
      0 -> BalancesTabContent(
        inventoryState = inventoryState,
        canManage = canManage,
        hasCatalogProducts = catalogState.products.isNotEmpty(),
        onSearchChanged = { inventoryCoordinator.updateSearchQuery(it, store.currencyCode) },
        onToggleLowStock = { inventoryCoordinator.toggleLowStockOnly(!inventoryState.lowStockOnly, store.currencyCode) },
        onReceiveNew = { receiveProductId = true to null },
        onReceiveForBalance = { bal -> receiveProductId = true to bal.productId },
        onAdjustBalance = { bal -> adjustBalanceTarget = bal },
        onDamagedBalance = { bal -> damagedBalanceTarget = bal },
        onCountBalance = { bal -> countDialogTarget = true to bal },
        onTransferBalance = { bal -> transferProductTarget = true to bal.productId },
      )
      1 -> MovementsTabContent(movements = branchMovements)
      else -> CountsAndTransfersTabContent(
        latestReconciliation = inventoryState.latestReconciliation,
        counts = branchCounts,
        transfers = inventoryState.stockTransfers,
        canManage = canManage,
        hasBranchesForTransfer = inventoryState.branches.size >= 2,
        hasBalances = inventoryState.filteredBalances.isNotEmpty(),
        selectedBranchId = selectedBranch?.id,
        isBusy = inventoryState.isBusy,
        onRunReconcile = { branchId -> inventoryCoordinator.runReconciliation(session, store, branchId) },
        onOpenCount = { countDialogTarget = true to null },
        onOpenTransfer = { transferProductTarget = true to null },
      )
    }
  }

  if (branchDialogTarget.first) {
    val existing = branchDialogTarget.second
    BranchFormDialog(
      existing = existing,
      isBusy = inventoryState.isBusy,
      onDismiss = { branchDialogTarget = false to null },
      onSubmit = { code, name, address, isDefault, isActive ->
        inventoryCoordinator.saveBranch(
          session = session,
          store = store,
          branchId = existing?.id,
          code = code,
          name = name,
          address = address,
          isDefault = isDefault,
          isActive = isActive,
        )
        branchDialogTarget = false to null
      },
    )
  }

  if (receiveProductId.first && selectedBranch != null) {
    ReceiveStockDialog(
      branches = inventoryState.branches,
      products = catalogState.products,
      initialBranchId = selectedBranch.id,
      initialProductId = receiveProductId.second,
      currencyCode = store.currencyCode,
      isBusy = inventoryState.isBusy,
      onDismiss = { receiveProductId = false to null },
      onSubmit = { branchId, productId, qtyInput, unitCostCents, reorderInput, uom, note ->
        inventoryCoordinator.receiveStock(
          session = session,
          store = store,
          branchId = branchId,
          productId = productId,
          qtyInput = qtyInput,
          unitCostCents = unitCostCents,
          reorderPointInput = reorderInput,
          unitOfMeasure = uom,
          note = note,
        )
        receiveProductId = false to null
      },
    )
  }

  adjustBalanceTarget?.let { target ->
    AdjustStockDialog(
      balance = target,
      isBusy = inventoryState.isBusy,
      onDismiss = { adjustBalanceTarget = null },
      onSubmit = { deltaInput, reason, note ->
        inventoryCoordinator.adjustStock(
          session = session,
          store = store,
          branchId = target.branchId,
          productId = target.productId,
          deltaInput = deltaInput,
          unitOfMeasure = target.unitOfMeasure,
          reason = reason,
          note = note,
        )
        adjustBalanceTarget = null
      },
    )
  }

  damagedBalanceTarget?.let { target ->
    DamagedStockDialog(
      balance = target,
      isBusy = inventoryState.isBusy,
      onDismiss = { damagedBalanceTarget = null },
      onSubmit = { qtyInput, deductFromOnHand, reason, note ->
        inventoryCoordinator.recordDamagedStock(
          session = session,
          store = store,
          branchId = target.branchId,
          productId = target.productId,
          qtyInput = qtyInput,
          deductFromOnHand = deductFromOnHand,
          unitOfMeasure = target.unitOfMeasure,
          reason = reason,
          note = note,
        )
        damagedBalanceTarget = null
      },
    )
  }

  if (countDialogTarget.first) {
    StockCountDialog(
      balances = inventoryState.filteredBalances,
      initialBalance = countDialogTarget.second,
      isBusy = inventoryState.isBusy,
      onDismiss = { countDialogTarget = false to null },
      onSubmit = { bal, countedInput, note ->
        inventoryCoordinator.submitStockCount(
          session = session,
          store = store,
          branchId = bal.branchId,
          productId = bal.productId,
          countedInput = countedInput,
          unitOfMeasure = bal.unitOfMeasure,
          note = note,
        )
        countDialogTarget = false to null
      },
    )
  }

  if (transferProductTarget.first && selectedBranch != null) {
    TransferStockDialog(
      branches = inventoryState.branches,
      balances = inventoryState.allBalances,
      initialFromBranchId = selectedBranch.id,
      initialProductId = transferProductTarget.second,
      isBusy = inventoryState.isBusy,
      onDismiss = { transferProductTarget = false to null },
      onSubmit = { fromBranchId, toBranchId, productId, qtyInput, allowDecimal, note ->
        inventoryCoordinator.transferStock(
          session = session,
          store = store,
          fromBranchId = fromBranchId,
          toBranchId = toBranchId,
          productId = productId,
          qtyInput = qtyInput,
          allowDecimal = allowDecimal,
          note = note,
        )
        transferProductTarget = false to null
      },
    )
  }
}

@Composable
private fun ValuationSummaryStrip(
  state: ThsmsInventoryState,
  onToggleLowStock: () -> Unit,
) {
  val summary = state.valuationSummary
  Row(
    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    KpiPillCard(
      label = "Branch Valuation",
      value = PriceFormatter.formatMinorUnits(summary.totalValuationCents, summary.currencyCode),
      modifier = Modifier.testTag("inventory_total_valuation"),
    )
    KpiPillCard(
      label = "Stocked SKUs",
      value = "${summary.totalProducts} (${QuantityFixedPoint.formatScaled(summary.totalOnHandScaled)})",
    )
    KpiPillCard(
      label = "Damaged Units",
      value = QuantityFixedPoint.formatScaled(summary.totalDamagedScaled),
    )
    FilterChip(
      selected = state.lowStockOnly,
      onClick = onToggleLowStock,
      leadingIcon = {
        Icon(
          imageVector = Icons.Filled.WarningAmber,
          contentDescription = "Low stock alerts",
          tint = if (summary.lowStockCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(18.dp),
        )
      },
      label = { Text("Low Stock (${summary.lowStockCount})") },
      modifier = Modifier.height(48.dp).testTag("inventory_low_stock_chip"),
    )
  }
}

@Composable
private fun KpiPillCard(
  label: String,
  value: String,
  modifier: Modifier = Modifier,
) {
  Surface(
    color = MaterialTheme.colorScheme.surfaceVariant,
    shape = MaterialTheme.shapes.small,
    modifier = modifier,
  ) {
    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
      Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
  }
}

@Composable
private fun BalancesTabContent(
  inventoryState: ThsmsInventoryState,
  canManage: Boolean,
  hasCatalogProducts: Boolean,
  onSearchChanged: (String) -> Unit,
  onToggleLowStock: () -> Unit,
  onReceiveNew: () -> Unit,
  onReceiveForBalance: (InventoryBalance) -> Unit,
  onAdjustBalance: (InventoryBalance) -> Unit,
  onDamagedBalance: (InventoryBalance) -> Unit,
  onCountBalance: (InventoryBalance) -> Unit,
  onTransferBalance: (InventoryBalance) -> Unit,
) {
  Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      OutlinedTextField(
        value = inventoryState.searchQuery,
        onValueChange = onSearchChanged,
        label = { Text("Filter SKU, product, or branch") },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "Filter inventory") },
        singleLine = true,
        modifier = Modifier.weight(1f).testTag("inventory_search_input"),
      )
      if (canManage) {
        Button(
          onClick = onReceiveNew,
          enabled = !inventoryState.isBusy && inventoryState.selectedBranch != null && hasCatalogProducts,
          modifier = Modifier.height(48.dp).testTag("inventory_receive_button"),
        ) {
          Icon(Icons.Filled.Add, contentDescription = "Receive stock", modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Receive")
        }
      }
    }

    if (inventoryState.branches.isEmpty()) {
      Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text("No Active Branches", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          Text(
            text = "Create your first store branch before receiving inventory or tracking weighted-average costs.",
            style = MaterialTheme.typography.bodySmall,
          )
        }
      }
    } else if (inventoryState.filteredBalances.isEmpty()) {
      Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = if (inventoryState.lowStockOnly) "No Low-Stock Alerts" else "No Balances Recorded",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
          )
          Text(
            text = if (inventoryState.lowStockOnly) {
              "All stocked items in ${inventoryState.selectedBranch?.name ?: "this branch"} are above reorder points."
            } else {
              "Receive stock via Cloud Functions to create branch balances and initialize weighted-average costing."
            },
            style = MaterialTheme.typography.bodySmall,
          )
          if (inventoryState.lowStockOnly) {
            OutlinedButton(onClick = onToggleLowStock, modifier = Modifier.height(48.dp)) {
              Text("Show All Balances")
            }
          }
        }
      }
    } else {
      LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
        items(inventoryState.filteredBalances, key = { it.id }) { bal ->
          BalanceCard(
            balance = bal,
            canManage = canManage,
            hasTransferTargets = inventoryState.branches.size >= 2,
            onReceive = { onReceiveForBalance(bal) },
            onAdjust = { onAdjustBalance(bal) },
            onDamaged = { onDamagedBalance(bal) },
            onCount = { onCountBalance(bal) },
            onTransfer = { onTransferBalance(bal) },
          )
        }
      }
    }
  }
}

@Composable
private fun BalanceCard(
  balance: InventoryBalance,
  canManage: Boolean,
  hasTransferTargets: Boolean,
  onReceive: () -> Unit,
  onAdjust: () -> Unit,
  onDamaged: () -> Unit,
  onCount: () -> Unit,
  onTransfer: () -> Unit,
) {
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    border = if (balance.isLowStock) BorderStroke(1.dp, MaterialTheme.colorScheme.error) else null,
    modifier = Modifier.fillMaxWidth().testTag("inventory_balance_card_${balance.productId}"),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = balance.productName,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "SKU: ${balance.sku} • ${balance.branchName}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        if (balance.isLowStock) {
          Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.small) {
            Text(
              text = "LOW STOCK",
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.onErrorContainer,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
          }
        }
      }

      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Column {
          Text("On Hand", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          Text(
            text = QuantityFixedPoint.formatScaled(balance.onHandScaled, balance.unitOfMeasure, true),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
          )
        }
        Column {
          Text("WAC", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          Text(
            text = PriceFormatter.formatMinorUnits(balance.weightedAvgCostCents, balance.currencyCode),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
          )
        }
        Column(horizontalAlignment = Alignment.End) {
          Text("Valuation", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          Text(
            text = PriceFormatter.formatMinorUnits(balance.valuationCents, balance.currencyCode),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
          )
        }
      }

      if (balance.damagedScaled > 0L || balance.reorderPointScaled > 0L) {
        Text(
          text = buildString {
            if (balance.reorderPointScaled > 0L) {
              append("Reorder point: ${QuantityFixedPoint.formatScaled(balance.reorderPointScaled, balance.unitOfMeasure, true)}")
            }
            if (balance.damagedScaled > 0L) {
              if (isNotEmpty()) append(" • ")
              append("Damaged: ${QuantityFixedPoint.formatScaled(balance.damagedScaled, balance.unitOfMeasure, true)}")
            }
          },
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      if (canManage) {
        HorizontalDivider()
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          OutlinedButton(onClick = onReceive, modifier = Modifier.height(48.dp)) {
            Icon(Icons.Filled.Add, contentDescription = "Receive", modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Receive")
          }
          OutlinedButton(onClick = onAdjust, modifier = Modifier.height(48.dp)) {
            Icon(Icons.Filled.Tune, contentDescription = "Adjust", modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Adjust")
          }
          OutlinedButton(onClick = onDamaged, modifier = Modifier.height(48.dp)) {
            Icon(Icons.Filled.ReportProblem, contentDescription = "Damaged", modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Damaged")
          }
          OutlinedButton(onClick = onCount, modifier = Modifier.height(48.dp)) {
            Icon(Icons.AutoMirrored.Filled.FactCheck, contentDescription = "Count", modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Count")
          }
          if (hasTransferTargets && balance.onHandScaled > 0L) {
            OutlinedButton(onClick = onTransfer, modifier = Modifier.height(48.dp)) {
              Icon(Icons.Filled.SwapHoriz, contentDescription = "Transfer", modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text("Transfer")
            }
          }
        }
      }
    }
  }
}

@Composable
private fun MovementsTabContent(movements: List<InventoryMovement>) {
  if (movements.isEmpty()) {
    Card(modifier = Modifier.fillMaxWidth()) {
      Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("No Inventory Movements Yet", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
          text = "All stock receipts, adjustments, counts, write-offs, and transfers are recorded as immutable ledger entries.",
          style = MaterialTheme.typography.bodySmall,
        )
      }
    }
  } else {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
      items(movements, key = { it.id }) { mov ->
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth().testTag("movement_card_${mov.id}"),
        ) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text("${mov.sku} • ${mov.productName}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
              Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                Text(
                  text = mov.type.label,
                  style = MaterialTheme.typography.labelSmall,
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
              }
            }
            val signPrefix = if (mov.deltaScaled > 0L) "+" else ""
            Text(
              text = "Delta: $signPrefix${QuantityFixedPoint.formatScaled(mov.deltaScaled, mov.unitOfMeasure, true)} • Balance: ${
                QuantityFixedPoint.formatScaled(mov.balanceBeforeScaled, mov.unitOfMeasure, false)
              } → ${QuantityFixedPoint.formatScaled(mov.balanceAfterScaled, mov.unitOfMeasure, true)}",
              style = MaterialTheme.typography.bodySmall,
              fontWeight = FontWeight.Medium,
            )
            Text(
              text = "WAC: ${PriceFormatter.formatMinorUnits(mov.wacBeforeCents, mov.currencyCode)} → ${
                PriceFormatter.formatMinorUnits(mov.wacAfterCents, mov.currencyCode)
              } • Value Δ: ${PriceFormatter.formatMinorUnits(mov.totalValueDeltaCents, mov.currencyCode)}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (mov.reason.isNotBlank() || mov.note.isNotBlank()) {
              Text(
                text = listOf(mov.reason, mov.note).filter { it.isNotBlank() }.joinToString(" — "),
                style = MaterialTheme.typography.bodySmall,
              )
            }
            Text(
              text = "By ${mov.actorEmail} • ${mov.branchName}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun CountsAndTransfersTabContent(
  latestReconciliation: ReconciliationReport?,
  counts: List<StockCountRecord>,
  transfers: List<StockTransferRecord>,
  canManage: Boolean,
  hasBranchesForTransfer: Boolean,
  hasBalances: Boolean,
  selectedBranchId: String?,
  isBusy: Boolean,
  onRunReconcile: (String) -> Unit,
  onOpenCount: () -> Unit,
  onOpenTransfer: () -> Unit,
) {
  LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("reconciliation_status_card"),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Ledger Reconciliation", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
          if (latestReconciliation == null) {
            Text(
              text = "Verify branch stock balances against the immutable movement ledger.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          } else {
            Text(
              text = if (latestReconciliation.isClean) {
                "Clean • ${latestReconciliation.checkedBalanceCount} balances matched ${latestReconciliation.checkedMovementCount} movements (${latestReconciliation.branchName})"
              } else {
                "Attention: ${latestReconciliation.discrepancies.size} discrepancies detected in ${latestReconciliation.branchName}"
              },
              style = MaterialTheme.typography.bodySmall,
              color = if (latestReconciliation.isClean) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
              fontWeight = FontWeight.SemiBold,
            )
            latestReconciliation.discrepancies.forEach { d ->
              Text(
                text = "${d.sku}: balance ${QuantityFixedPoint.formatScaled(d.balanceOnHandScaled)} vs ledger ${
                  QuantityFixedPoint.formatScaled(d.ledgerSumScaled)
                }",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
              )
            }
          }
          if (selectedBranchId != null) {
            OutlinedButton(
              onClick = { onRunReconcile(selectedBranchId) },
              enabled = !isBusy,
              modifier = Modifier.height(48.dp).testTag("inventory_run_reconcile_card_button"),
            ) {
              Icon(Icons.Filled.Verified, contentDescription = "Run reconciliation", modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Run Reconciliation")
            }
          }
        }
      }
    }

    if (canManage) {
      item {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          Button(
            onClick = onOpenCount,
            enabled = !isBusy && hasBalances,
            modifier = Modifier.weight(1f).height(48.dp).testTag("inventory_new_count_button"),
          ) {
            Icon(Icons.AutoMirrored.Filled.FactCheck, contentDescription = "Post stock count", modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Post Count")
          }
          OutlinedButton(
            onClick = onOpenTransfer,
            enabled = !isBusy && hasBranchesForTransfer,
            modifier = Modifier.weight(1f).height(48.dp).testTag("inventory_new_transfer_button"),
          ) {
            Icon(Icons.Filled.SwapHoriz, contentDescription = "Transfer stock", modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Transfer")
          }
        }
      }
    }

    item {
      Text("Physical Stock Counts (${counts.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
    if (counts.isEmpty()) {
      item {
        Text("No physical stock counts recorded yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    } else {
      items(counts, key = { it.id }) { cnt ->
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${cnt.sku} • ${cnt.productName}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
              text = "Expected: ${QuantityFixedPoint.formatScaled(cnt.expectedScaled, cnt.unitOfMeasure, true)} • Counted: ${
                QuantityFixedPoint.formatScaled(cnt.countedScaled, cnt.unitOfMeasure, true)
              } • Variance: ${QuantityFixedPoint.formatScaled(cnt.varianceScaled, cnt.unitOfMeasure, true)}",
              style = MaterialTheme.typography.bodySmall,
            )
            Text(
              text = "Variance Value: ${PriceFormatter.formatMinorUnits(cnt.varianceValueCents, cnt.currencyCode)} • By ${cnt.actorEmail}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }

    item {
      Text("Inter-Branch Transfers (${transfers.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
    if (transfers.isEmpty()) {
      item {
        Text("No inter-branch transfers recorded yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    } else {
      items(transfers, key = { it.id }) { trf ->
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${trf.sku} • ${trf.productName}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
              text = "${trf.fromBranchName} → ${trf.toBranchName}: ${
                QuantityFixedPoint.formatScaled(trf.qtyScaled, trf.unitOfMeasure, true)
              }",
              style = MaterialTheme.typography.bodySmall,
              fontWeight = FontWeight.Medium,
            )
            Text(
              text = "Transfer Value: ${PriceFormatter.formatMinorUnits(trf.totalValueCents, trf.currencyCode)} • By ${trf.actorEmail}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
  }
}
