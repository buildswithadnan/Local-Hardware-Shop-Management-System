package com.thsms.shared.ui.screens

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AssignmentReturn
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thsms.shared.business.PriceFormatter
import com.thsms.shared.business.QuantityFixedPoint
import com.thsms.shared.business.ThsmsFinanceState
import com.thsms.shared.business.ThsmsPosState
import com.thsms.shared.domain.model.CashbookDirection
import com.thsms.shared.domain.model.Customer
import com.thsms.shared.domain.model.ReturnItemCondition
import com.thsms.shared.domain.model.Supplier

@Composable
fun ReturnsTabContent(
  financeState: ThsmsFinanceState,
  hasReturnableInvoices: Boolean,
  hasReturnablePos: Boolean,
  canProcessReturns: Boolean,
  canManagePurchasing: Boolean,
  onNewSalesReturn: () -> Unit,
  onNewPurchaseReturn: () -> Unit,
) {
  LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
    item {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        if (canProcessReturns) {
          Button(
            onClick = onNewSalesReturn,
            enabled = !financeState.isBusy && hasReturnableInvoices,
            modifier = Modifier.weight(1f).height(48.dp).testTag("finance_new_sales_return_button"),
          ) {
            Icon(Icons.Filled.AssignmentReturn, contentDescription = "New sales return", modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Sales Return")
          }
        }
        if (canManagePurchasing) {
          OutlinedButton(
            onClick = onNewPurchaseReturn,
            enabled = !financeState.isBusy && hasReturnablePos,
            modifier = Modifier.weight(1f).height(48.dp).testTag("finance_new_purchase_return_button"),
          ) {
            Icon(Icons.Filled.AssignmentReturn, contentDescription = "New purchase return", modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Purchase Return")
          }
        }
      }
    }

    item {
      Text("Sales Returns (${financeState.salesReturns.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
    if (financeState.salesReturns.isEmpty()) {
      item {
        Card(modifier = Modifier.fillMaxWidth()) {
          Text(
            text = "Sales returns validate remaining sold quantities per invoice and isolate damaged items from sellable stock.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(16.dp),
          )
        }
      }
    } else {
      items(financeState.salesReturns, key = { it.id }) { sr ->
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth().testTag("sales_return_card_${sr.returnNumber}"),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
              Text("${sr.returnNumber} • ${sr.invoiceNumber}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
              Text(
                text = PriceFormatter.formatMinorUnits(sr.totalRefundCents, sr.currencyCode),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.error,
              )
            }
            Text("${sr.customerName} • ${sr.refundMethod.label} • ${sr.reason}", style = MaterialTheme.typography.bodySmall)
            sr.lines.forEach { line ->
              val tag = if (line.condition == ReturnItemCondition.DAMAGED) "DAMAGED QUARANTINE" else "RESTOCKED"
              Text(
                text = "${line.sku} x ${QuantityFixedPoint.formatScaled(line.qtyScaled, line.unitOfMeasure, true)} ($tag)",
                style = MaterialTheme.typography.labelSmall,
                color = if (line.condition == ReturnItemCondition.DAMAGED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }

    item {
      Text("Purchase Returns (${financeState.purchaseReturns.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
    items(financeState.purchaseReturns, key = { it.id }) { pr ->
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("purchase_return_card_${pr.returnNumber}"),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${pr.returnNumber} • ${pr.poNumber}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
              text = PriceFormatter.formatMinorUnits(pr.totalCreditCents, pr.currencyCode),
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.Bold,
            )
          }
          Text("${pr.supplierName} • ${pr.refundMethod.label} • ${pr.reason}", style = MaterialTheme.typography.bodySmall)
        }
      }
    }
  }
}

@Composable
fun CashbookAndExpensesTabContent(
  financeState: ThsmsFinanceState,
  canManageFinance: Boolean,
  hasActiveBranch: Boolean,
  onOpenRecordExpense: () -> Unit,
  onOpenCashbookAdjustment: () -> Unit,
) {
  val branchId = financeState.selectedBranchId
  val expenses = financeState.expenses.filter { branchId == null || it.branchId == branchId }
  val entries = financeState.cashbookEntries.filter { branchId == null || it.branchId == branchId }
  val currency = financeState.currencyCode

  LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
    if (canManageFinance) {
      item {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          Button(
            onClick = onOpenRecordExpense,
            enabled = !financeState.isBusy && hasActiveBranch,
            modifier = Modifier.weight(1f).height(48.dp).testTag("cashbook_record_expense_button"),
          ) {
            Icon(Icons.Filled.Receipt, contentDescription = "Record expense", modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Record Expense")
          }
          OutlinedButton(
            onClick = onOpenCashbookAdjustment,
            enabled = !financeState.isBusy && hasActiveBranch,
            modifier = Modifier.weight(1f).height(48.dp).testTag("cashbook_adjustment_button"),
          ) {
            Icon(Icons.Filled.Add, contentDescription = "Cashbook entry", modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Drawer Entry")
          }
        }
      }
    }

    item {
      Text("Operating Expenses (${expenses.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
    if (expenses.isEmpty()) {
      item {
        Text("No branch operating expenses recorded.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    } else {
      items(expenses.take(20), key = { it.id }) { exp ->
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth().testTag("expense_card_${exp.expenseNumber}"),
        ) {
          Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
              Text("${exp.expenseNumber} • ${exp.category.label}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
              Text("${exp.description} (${exp.paymentMethod.label})", style = MaterialTheme.typography.bodySmall)
            }
            Text(
              text = "-${PriceFormatter.formatMinorUnits(exp.amountCents, exp.currencyCode)}",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.error,
            )
          }
        }
      }
    }

    item {
      Text("Cashbook Ledger (${entries.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
    items(entries.take(40), key = { it.id }) { entry ->
      val isIn = entry.direction == CashbookDirection.IN
      Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth().testTag("cashbook_entry_${entry.id}"),
      ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${entry.entryType.label} • ${entry.method.label}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            Text(
              text = "${if (isIn) "+" else "-"}${PriceFormatter.formatMinorUnits(entry.amountCents, currency)}",
              style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.Bold,
              color = if (isIn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
          }
          Text(
            text = listOf(entry.referenceNumber, entry.counterpartyName, entry.transactionReference)
              .filter { it.isNotBlank() }.joinToString(" • ").ifBlank { entry.note },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}

@Composable
fun LedgersTabContent(
  financeState: ThsmsFinanceState,
  posState: ThsmsPosState,
  canManageFinance: Boolean,
  canManageCustomers: Boolean,
  onPaySupplier: (Supplier) -> Unit,
  onCollectCustomer: (Customer) -> Unit,
) {
  var ledgerMode by remember { mutableIntStateOf(0) } // 0 = Suppliers, 1 = Customers
  val currency = financeState.currencyCode

  Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
      FilterChip(
        selected = ledgerMode == 0,
        onClick = { ledgerMode = 0 },
        label = { Text("Supplier Ledger (${financeState.supplierLedger.size})") },
        modifier = Modifier.weight(1f).height(48.dp).testTag("ledger_mode_suppliers"),
      )
      FilterChip(
        selected = ledgerMode == 1,
        onClick = { ledgerMode = 1 },
        label = { Text("Customer Ledger (${posState.ledgerEntries.size})") },
        modifier = Modifier.weight(1f).height(48.dp).testTag("ledger_mode_customers"),
      )
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
      if (ledgerMode == 0) {
        if (canManageFinance) {
          items(financeState.suppliers.filter { it.payableBalanceCents > 0L }, key = { "bal_${it.id}" }) { sup ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth()) {
              Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(sup.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                  Text("Payable: ${PriceFormatter.formatMinorUnits(sup.payableBalanceCents, currency)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Button(onClick = { onPaySupplier(sup) }, modifier = Modifier.height(48.dp)) {
                  Icon(Icons.Filled.Payments, contentDescription = "Pay supplier", modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("Pay")
                }
              }
            }
          }
        }
        items(financeState.supplierLedger, key = { it.id }) { entry ->
          Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${entry.supplierName} • ${entry.entryType}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                val prefix = if (entry.deltaCents > 0L) "+" else ""
                Text(
                  text = "$prefix${PriceFormatter.formatMinorUnits(entry.deltaCents, currency)}",
                  style = MaterialTheme.typography.labelLarge,
                  fontWeight = FontWeight.Bold,
                  color = if (entry.deltaCents > 0L) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
              }
              Text(
                text = "${entry.referenceNumber} • Balance after: ${PriceFormatter.formatMinorUnits(entry.balanceAfterCents, currency)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      } else {
        if (canManageCustomers) {
          items(posState.customers.filter { it.outstandingBalanceCents > 0L }, key = { "cbal_${it.id}" }) { cust ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth()) {
              Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(cust.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                  Text("Receivable: ${PriceFormatter.formatMinorUnits(cust.outstandingBalanceCents, currency)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Button(onClick = { onCollectCustomer(cust) }, modifier = Modifier.height(48.dp)) {
                  Icon(Icons.Filled.Payments, contentDescription = "Collect customer payment", modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("Collect")
                }
              }
            }
          }
        }
        items(posState.ledgerEntries, key = { it.id }) { entry ->
          Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${entry.customerName} • ${entry.entryType}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                val prefix = if (entry.deltaCents > 0L) "+" else ""
                Text(
                  text = "$prefix${PriceFormatter.formatMinorUnits(entry.deltaCents, currency)}",
                  style = MaterialTheme.typography.labelLarge,
                  fontWeight = FontWeight.Bold,
                  color = if (entry.deltaCents > 0L) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
              }
              Text(
                text = "${entry.note} • Balance after: ${PriceFormatter.formatMinorUnits(entry.balanceAfterCents, currency)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }
  }
}
