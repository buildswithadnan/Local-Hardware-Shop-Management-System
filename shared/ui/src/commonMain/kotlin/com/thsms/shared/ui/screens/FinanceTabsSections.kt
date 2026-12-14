package com.thsms.shared.ui.screens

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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddBusiness
import androidx.compose.material.icons.filled.AssignmentReturn
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thsms.shared.business.PriceFormatter
import com.thsms.shared.business.QuantityFixedPoint
import com.thsms.shared.business.ThsmsFinanceState
import com.thsms.shared.domain.model.DailyClosingRecord
import com.thsms.shared.domain.model.PurchaseOrder
import com.thsms.shared.domain.model.PurchaseOrderStatus
import com.thsms.shared.domain.model.Supplier
import com.thsms.shared.domain.model.SupplierInvoice
import com.thsms.shared.domain.model.SupplierInvoiceStatus

@Composable
fun DailyCloseTabContent(
  financeState: ThsmsFinanceState,
  canManageFinance: Boolean,
  canCloseRegister: Boolean,
  hasActiveBranch: Boolean,
  onOpenCashbookAdjustment: () -> Unit,
  onOpenRecordExpense: () -> Unit,
  onOpenCloseRegister: () -> Unit,
) {
  val currency = financeState.currencyCode
  val closings = financeState.dailyClosings.filter {
    financeState.selectedBranchId == null || it.branchId == financeState.selectedBranchId
  }

  LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("daily_close_formula_card"),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "Register Drawer Summary • ${financeState.activeBusinessDate}",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
          )
          SummaryLineRow("Opening Float", PriceFormatter.formatMinorUnits(financeState.todayOpeningFloatCents, currency))
          SummaryLineRow("+ Cash Sales & Collections", PriceFormatter.formatMinorUnits(financeState.todayCashInCents, currency))
          SummaryLineRow("- Cash Expenses, Returns & Payouts", PriceFormatter.formatMinorUnits(financeState.todayCashOutCents, currency))
          HorizontalDivider()
          SummaryLineRow(
            label = "Expected Drawer Cash",
            value = PriceFormatter.formatMinorUnits(financeState.todayExpectedCashCents, currency),
            highlight = true,
          )
          SummaryLineRow("Digital Net Settlement", PriceFormatter.formatMinorUnits(financeState.todayDigitalNetCents, currency))
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            if (canCloseRegister || canManageFinance) {
              OutlinedButton(
                onClick = onOpenCashbookAdjustment,
                enabled = !financeState.isBusy && hasActiveBranch,
                modifier = Modifier.weight(1f).height(48.dp).testTag("open_cashbook_adjustment_button"),
              ) {
                Icon(Icons.Filled.Add, contentDescription = "Cash adjustment", modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Float / Drawer", maxLines = 1)
              }
            }
            if (canManageFinance) {
              OutlinedButton(
                onClick = onOpenRecordExpense,
                enabled = !financeState.isBusy && hasActiveBranch,
                modifier = Modifier.weight(1f).height(48.dp).testTag("daily_open_expense_button"),
              ) {
                Icon(Icons.Filled.Receipt, contentDescription = "Record expense", modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Expense", maxLines = 1)
              }
            }
          }
          if (canCloseRegister) {
            Button(
              onClick = onOpenCloseRegister,
              enabled = !financeState.isBusy && hasActiveBranch,
              modifier = Modifier.fillMaxWidth().height(48.dp).testTag("open_close_register_button"),
            ) {
              Icon(Icons.Filled.Lock, contentDescription = "Close register", modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text("Close Register", maxLines = 1)
            }
          }
        }
      }
    }

    item {
      Text(
        text = "Daily Closing History (${closings.size})",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
      )
    }

    if (closings.isEmpty()) {
      item {
        Card(modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("No Closings Finalized Yet", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
              text = "Close the register at the end of a shift to lock expected cash, digital net totals, and counted variance.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    } else {
      items(closings, key = { it.id }) { closing ->
        DailyClosingCard(closing)
      }
    }
  }
}

@Composable
private fun SummaryLineRow(label: String, value: String, highlight: Boolean = false) {
  Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    Text(
      text = label,
      style = if (highlight) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall,
      fontWeight = if (highlight) FontWeight.Bold else FontWeight.Normal,
    )
    Text(
      text = value,
      style = if (highlight) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall,
      fontWeight = FontWeight.Bold,
      color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
    )
  }
}

@Composable
private fun DailyClosingCard(closing: DailyClosingRecord) {
  val statusLabel = when {
    closing.varianceCents == 0L -> "BALANCED"
    closing.varianceCents > 0L -> "OVER"
    else -> "SHORT"
  }
  val (bg, fg) = when {
    closing.varianceCents == 0L -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
    else -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
  }
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    modifier = Modifier.fillMaxWidth().testTag("closing_card_${closing.closingNumber}"),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text("${closing.closingNumber} • ${closing.businessDate}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Surface(color = bg, contentColor = fg, shape = MaterialTheme.shapes.extraSmall) {
          Text(
            text = statusLabel,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
          )
        }
      }
      Text(
        text = "Expected ${PriceFormatter.formatMinorUnits(closing.expectedCashCents, closing.currencyCode)} • Counted ${
          PriceFormatter.formatMinorUnits(closing.countedCashCents, closing.currencyCode)
        } • Variance ${PriceFormatter.formatMinorUnits(closing.varianceCents, closing.currencyCode)}",
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.SemiBold,
      )
      Text(
        text = "Gross Sales ${PriceFormatter.formatMinorUnits(closing.grossSalesCents, closing.currencyCode)} • Returns ${
          PriceFormatter.formatMinorUnits(closing.salesReturnsCents, closing.currencyCode)
        } • Expenses ${PriceFormatter.formatMinorUnits(closing.expensesCents, closing.currencyCode)}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        text = "${closing.branchName} • Closed by ${closing.closedByEmail}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
fun PurchasingTabContent(
  financeState: ThsmsFinanceState,
  canManagePurchasing: Boolean,
  canManageFinance: Boolean,
  hasProducts: Boolean,
  onNewSupplier: () -> Unit,
  onEditSupplier: (Supplier) -> Unit,
  onNewPo: () -> Unit,
  onReceivePo: (PurchaseOrder) -> Unit,
  onPurchaseReturnPo: (PurchaseOrder) -> Unit,
  onCancelPo: (PurchaseOrder) -> Unit,
  onNewSupplierInvoice: (Supplier) -> Unit,
  onPaySupplier: (Supplier, SupplierInvoice?) -> Unit,
) {
  val currency = financeState.currencyCode
  val posFiltered = financeState.purchaseOrders.filter {
    financeState.selectedBranchId == null || it.branchId == financeState.selectedBranchId
  }

  LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
    if (canManagePurchasing) {
      item {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          OutlinedButton(
            onClick = onNewSupplier,
            enabled = !financeState.isBusy,
            modifier = Modifier.weight(1f).height(48.dp).testTag("finance_new_supplier_button"),
          ) {
            Icon(Icons.Filled.AddBusiness, contentDescription = "New supplier", modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Supplier")
          }
          Button(
            onClick = onNewPo,
            enabled = !financeState.isBusy && financeState.suppliers.any { it.isActive } && hasProducts,
            modifier = Modifier.weight(1f).height(48.dp).testTag("finance_new_po_button"),
          ) {
            Icon(Icons.Filled.ShoppingBag, contentDescription = "New purchase order", modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Purchase Order")
          }
        }
      }
    }

    item {
      Text("Suppliers (${financeState.suppliers.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
    if (financeState.suppliers.isEmpty()) {
      item {
        Card(modifier = Modifier.fillMaxWidth()) {
          Text(
            text = "Add suppliers to create purchase orders, receive stock, and track vendor bills and payments.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(16.dp),
          )
        }
      }
    } else {
      items(financeState.suppliers, key = { it.id }) { sup ->
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth().testTag("supplier_card_${sup.id}"),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
              Column(modifier = Modifier.weight(1f)) {
                Text(sup.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                  text = listOf(sup.contactName, sup.phone, "Net ${sup.paymentTermsDays}d")
                    .filter { it.isNotBlank() }.joinToString(" • "),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Text(
                text = PriceFormatter.formatMinorUnits(sup.payableBalanceCents, currency),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = if (sup.payableBalanceCents > 0L) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
              )
            }
            if (canManagePurchasing || canManageFinance) {
              Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                if (canManageFinance) {
                  OutlinedButton(
                    onClick = { onNewSupplierInvoice(sup) },
                    modifier = Modifier.height(48.dp).testTag("supplier_add_bill_${sup.id}"),
                  ) {
                    Text("+ Bill")
                  }
                  if (sup.payableBalanceCents > 0L) {
                    Button(
                      onClick = { onPaySupplier(sup, null) },
                      modifier = Modifier.height(48.dp).testTag("supplier_pay_${sup.id}"),
                    ) {
                      Icon(Icons.Filled.Payments, contentDescription = "Pay supplier", modifier = Modifier.size(16.dp))
                      Spacer(Modifier.width(4.dp))
                      Text("Pay")
                    }
                  }
                }
                if (canManagePurchasing) {
                  IconButton(onClick = { onEditSupplier(sup) }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.Edit, contentDescription = "Edit ${sup.name}")
                  }
                }
              }
            }
          }
        }
      }
    }

    item {
      Text("Purchase Orders (${posFiltered.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
    items(posFiltered, key = { it.id }) { po ->
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("po_card_${po.poNumber}"),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
              Text("${po.poNumber} • ${po.supplierName}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
              Text("${po.branchCode} • ${po.lines.size} lines", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.extraSmall) {
              Text(
                text = po.status.label.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
              )
            }
          }
          po.lines.forEach { line ->
            Text(
              text = "${line.sku}: ordered ${QuantityFixedPoint.formatScaled(line.orderedScaled, line.unitOfMeasure, true)} • received ${
                QuantityFixedPoint.formatScaled(line.receivedScaled, line.unitOfMeasure, true)
              }",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Text(
            text = "Total ${PriceFormatter.formatMinorUnits(po.totalCents, currency)} • Received ${PriceFormatter.formatMinorUnits(po.receivedTotalCents, currency)}",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
          )
          if (canManagePurchasing) {
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              if (po.status == PurchaseOrderStatus.ORDERED || po.status == PurchaseOrderStatus.PARTIALLY_RECEIVED) {
                Button(
                  onClick = { onReceivePo(po) },
                  modifier = Modifier.height(48.dp).testTag("po_receive_button_${po.poNumber}"),
                ) {
                  Text("Receive Goods")
                }
              }
              if (po.lines.any { it.returnableScaled > 0L }) {
                OutlinedButton(
                  onClick = { onPurchaseReturnPo(po) },
                  modifier = Modifier.height(48.dp).testTag("po_return_button_${po.poNumber}"),
                ) {
                  Icon(Icons.Filled.AssignmentReturn, contentDescription = "Return to supplier", modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("Return")
                }
              }
              if (po.status == PurchaseOrderStatus.ORDERED && po.receivedTotalCents == 0L) {
                TextButton(
                  onClick = { onCancelPo(po) },
                  modifier = Modifier.height(48.dp).testTag("po_cancel_button_${po.poNumber}"),
                ) {
                  Text("Cancel PO", color = MaterialTheme.colorScheme.error)
                }
              }
            }
          }
        }
      }
    }

    item {
      Text("Supplier Bills (${financeState.supplierInvoices.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
    items(financeState.supplierInvoices, key = { it.id }) { bill ->
      val supplier = financeState.suppliers.firstOrNull { it.id == bill.supplierId }
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("supplier_bill_card_${bill.invoiceNumber}"),
      ) {
        Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text("${bill.invoiceNumber} • ${bill.supplierName}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
              text = "Total ${PriceFormatter.formatMinorUnits(bill.totalCents, bill.currencyCode)} • Due ${
                PriceFormatter.formatMinorUnits(bill.dueCents, bill.currencyCode)
              } • ${bill.status.label}",
              style = MaterialTheme.typography.bodySmall,
              color = if (bill.dueCents > 0L) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          if (canManageFinance && bill.status != SupplierInvoiceStatus.PAID && bill.dueCents > 0L && supplier != null) {
            Button(
              onClick = { onPaySupplier(supplier, bill) },
              modifier = Modifier.height(48.dp).testTag("pay_bill_${bill.invoiceNumber}"),
            ) {
              Text("Pay")
            }
          }
        }
      }
    }
  }
}
