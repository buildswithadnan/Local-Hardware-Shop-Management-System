package com.thsms.shared.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thsms.shared.business.PriceFormatter
import com.thsms.shared.business.QuantityFixedPoint
import com.thsms.shared.domain.model.CashbookEntryType
import com.thsms.shared.domain.model.ExpenseCategory
import com.thsms.shared.domain.model.PaymentMethod
import com.thsms.shared.domain.model.PurchaseOrder
import com.thsms.shared.domain.model.PurchaseReturnLineInput
import com.thsms.shared.domain.model.ReturnItemCondition
import com.thsms.shared.domain.model.ReturnRefundMethod
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.SalesReturnLineInput

@Composable
fun CreateSalesReturnDialog(
  availableInvoices: List<SaleInvoice>,
  initialInvoice: SaleInvoice?,
  currencyCode: String,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onSubmit: (
    invoiceId: String,
    lines: List<SalesReturnLineInput>,
    refundMethod: ReturnRefundMethod,
    reference: String,
    reason: String,
    note: String,
  ) -> Unit,
) {
  var selectedInvoice by remember(initialInvoice, availableInvoices) {
    mutableStateOf(initialInvoice ?: availableInvoices.firstOrNull { inv ->
      inv.lineItems.any { line -> (line.qtyScaled - (inv.returnedQtyByProduct[line.productId] ?: 0L)) > 0L }
    })
  }
  var invoiceMenuExpanded by remember { mutableStateOf(false) }
  val qtyByProduct = remember(selectedInvoice?.id) { mutableStateMapOf<String, String>() }
  val conditionByProduct = remember(selectedInvoice?.id) { mutableStateMapOf<String, ReturnItemCondition>() }
  var refundMethod by remember(selectedInvoice?.id) {
    mutableStateOf(
      if (selectedInvoice?.customerId != null && (selectedInvoice?.dueCents ?: 0L) > 0L) {
        ReturnRefundMethod.CUSTOMER_CREDIT
      } else {
        ReturnRefundMethod.CASH
      }
    )
  }
  var reference by remember { mutableStateOf("") }
  var reason by remember { mutableStateOf("") }
  var note by remember { mutableStateOf("") }
  var localError by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Process Sales Return", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        if (localError != null) {
          Text(localError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (initialInvoice == null) {
          Box {
            OutlinedButton(
              onClick = { invoiceMenuExpanded = true },
              modifier = Modifier.fillMaxWidth().height(48.dp).testTag("sales_return_invoice_picker"),
            ) {
              Text(selectedInvoice?.let { "${it.invoiceNumber} • ${it.customerName}" } ?: "Select Invoice")
            }
            DropdownMenu(expanded = invoiceMenuExpanded, onDismissRequest = { invoiceMenuExpanded = false }) {
              availableInvoices.filter { inv ->
                inv.lineItems.any { line -> (line.qtyScaled - (inv.returnedQtyByProduct[line.productId] ?: 0L)) > 0L }
              }.forEach { inv ->
                DropdownMenuItem(
                  text = { Text("${inv.invoiceNumber} (${inv.customerName})") },
                  onClick = {
                    selectedInvoice = inv
                    invoiceMenuExpanded = false
                  },
                )
              }
            }
          }
        } else {
          Text(
            text = "${initialInvoice.invoiceNumber} • ${initialInvoice.customerName} (${initialInvoice.branchName})",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
          )
        }

        val activeInv = selectedInvoice
        if (activeInv == null) {
          Text("No invoices have remaining returnable quantities.", style = MaterialTheme.typography.bodySmall)
        } else {
          activeInv.lineItems.forEach { line ->
            val alreadyReturned = activeInv.returnedQtyByProduct[line.productId] ?: 0L
            val maxReturnable = (line.qtyScaled - alreadyReturned).coerceAtLeast(0L)
            if (maxReturnable > 0L) {
              val condition = conditionByProduct[line.productId] ?: ReturnItemCondition.RESELLABLE
              Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), shape = MaterialTheme.shapes.small) {
                Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                  Text("${line.sku} • ${line.productName}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                  Text(
                    text = "Sold ${QuantityFixedPoint.formatScaled(line.qtyScaled, line.unitOfMeasure, true)} • Max Returnable ${
                      QuantityFixedPoint.formatScaled(maxReturnable, line.unitOfMeasure, true)
                    } • Unit ${PriceFormatter.formatMinorUnits(line.unitPriceCents, activeInv.currencyCode)}",
                    style = MaterialTheme.typography.labelSmall,
                  )
                  OutlinedTextField(
                    value = qtyByProduct[line.productId].orEmpty(),
                    onValueChange = { qtyByProduct[line.productId] = it; localError = null },
                    label = { Text("Return Qty (0 to skip)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("sales_return_qty_${line.productId}"),
                  )
                  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReturnItemCondition.entries.forEach { cond ->
                      FilterChip(
                        selected = condition == cond,
                        onClick = { conditionByProduct[line.productId] = cond },
                        label = { Text(if (cond == ReturnItemCondition.RESELLABLE) "Resellable" else "Damaged") },
                        modifier = Modifier.height(48.dp).testTag("sales_return_cond_${line.productId}_${cond.name.lowercase()}"),
                      )
                    }
                  }
                  if (condition == ReturnItemCondition.DAMAGED) {
                    Text(
                      text = "Damaged items are recorded in quarantine and will NOT enter sellable stock.",
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.error,
                    )
                  }
                }
              }
            }
          }

          Text("Refund Method", style = MaterialTheme.typography.labelLarge)
          Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val allowedMethods = buildList {
              add(ReturnRefundMethod.CASH)
              add(ReturnRefundMethod.DIGITAL)
              if (activeInv.customerId != null) add(ReturnRefundMethod.CUSTOMER_CREDIT)
            }
            allowedMethods.forEach { m ->
              FilterChip(
                selected = refundMethod == m,
                onClick = { refundMethod = m },
                label = { Text(m.label) },
                modifier = Modifier.height(48.dp).testTag("sales_return_refund_${m.name.lowercase()}"),
              )
            }
          }

          if (refundMethod == ReturnRefundMethod.DIGITAL) {
            OutlinedTextField(
              value = reference,
              onValueChange = { reference = it; localError = null },
              label = { Text("Refund Transaction Reference *") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("sales_return_ref_input"),
            )
          }
          OutlinedTextField(
            value = reason,
            onValueChange = { reason = it; localError = null },
            label = { Text("Return Reason *") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("sales_return_reason_input"),
          )
          OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            label = { Text("Notes (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val inv = selectedInvoice ?: return@Button
          if (reason.isBlank()) {
            localError = "Enter a reason for this sales return."
            return@Button
          }
          if (refundMethod == ReturnRefundMethod.DIGITAL && reference.isBlank()) {
            localError = "Transaction reference is required for digital refunds."
            return@Button
          }
          val lines = mutableListOf<SalesReturnLineInput>()
          for (line in inv.lineItems) {
            val raw = qtyByProduct[line.productId].orEmpty().trim()
            if (raw.isBlank() || raw == "0" || raw == "0.0" || raw == "0.000") continue
            val scaled = QuantityFixedPoint.parsePositiveToScaled(raw, line.unitOfMeasure.allowDecimal)
            val maxReturnable = (line.qtyScaled - (inv.returnedQtyByProduct[line.productId] ?: 0L)).coerceAtLeast(0L)
            if (scaled == null || scaled <= 0L) {
              localError = "Enter a valid return quantity for ${line.productName}."
              return@Button
            }
            if (scaled > maxReturnable) {
              localError = "Return quantity for ${line.productName} cannot exceed remaining sold quantity (${
                QuantityFixedPoint.formatScaled(maxReturnable, line.unitOfMeasure, true)
              })."
              return@Button
            }
            lines += SalesReturnLineInput(
              productId = line.productId,
              qtyScaled = scaled,
              condition = conditionByProduct[line.productId] ?: ReturnItemCondition.RESELLABLE,
            )
          }
          if (lines.isEmpty()) {
            localError = "Enter at least one positive return quantity."
            return@Button
          }
          onSubmit(inv.id, lines, refundMethod, reference, reason, note)
        },
        enabled = !isBusy && selectedInvoice != null,
        modifier = Modifier.height(48.dp).testTag("submit_sales_return_button"),
      ) {
        Text("Complete Return")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel") }
    },
  )
}

@Composable
fun CreatePurchaseReturnDialog(
  eligiblePurchaseOrders: List<PurchaseOrder>,
  initialPo: PurchaseOrder?,
  currencyCode: String,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onSubmit: (
    purchaseOrderId: String,
    lines: List<PurchaseReturnLineInput>,
    refundMethod: ReturnRefundMethod,
    reference: String,
    reason: String,
    note: String,
  ) -> Unit,
) {
  var selectedPo by remember(initialPo, eligiblePurchaseOrders) {
    mutableStateOf(initialPo ?: eligiblePurchaseOrders.firstOrNull { po -> po.lines.any { it.returnableScaled > 0L } })
  }
  var poMenuExpanded by remember { mutableStateOf(false) }
  val qtyByProduct = remember(selectedPo?.id) { mutableStateMapOf<String, String>() }
  var refundMethod by remember { mutableStateOf(ReturnRefundMethod.SUPPLIER_CREDIT) }
  var reference by remember { mutableStateOf("") }
  var reason by remember { mutableStateOf("") }
  var note by remember { mutableStateOf("") }
  var localError by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Purchase Return to Supplier", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        if (localError != null) {
          Text(localError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (initialPo == null) {
          Box {
            OutlinedButton(
              onClick = { poMenuExpanded = true },
              modifier = Modifier.fillMaxWidth().height(48.dp).testTag("purchase_return_po_picker"),
            ) {
              Text(selectedPo?.let { "${it.poNumber} • ${it.supplierName}" } ?: "Select Purchase Order")
            }
            DropdownMenu(expanded = poMenuExpanded, onDismissRequest = { poMenuExpanded = false }) {
              eligiblePurchaseOrders.filter { po -> po.lines.any { it.returnableScaled > 0L } }.forEach { po ->
                DropdownMenuItem(
                  text = { Text("${po.poNumber} (${po.supplierName})") },
                  onClick = {
                    selectedPo = po
                    poMenuExpanded = false
                  },
                )
              }
            }
          }
        } else {
          Text("${initialPo.poNumber} • ${initialPo.supplierName}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
        }

        val activePo = selectedPo
        if (activePo == null) {
          Text("No received purchase orders are eligible for return.", style = MaterialTheme.typography.bodySmall)
        } else {
          activePo.lines.filter { it.returnableScaled > 0L }.forEach { line ->
            Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), shape = MaterialTheme.shapes.small) {
              Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${line.sku} • ${line.productName}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Text(
                  text = "Returnable: ${QuantityFixedPoint.formatScaled(line.returnableScaled, line.unitOfMeasure, true)} • Unit Cost ${
                    PriceFormatter.formatMinorUnits(line.unitCostCents, currencyCode)
                  }",
                  style = MaterialTheme.typography.labelSmall,
                )
                OutlinedTextField(
                  value = qtyByProduct[line.productId].orEmpty(),
                  onValueChange = { qtyByProduct[line.productId] = it; localError = null },
                  label = { Text("Return Qty (0 to skip)") },
                  singleLine = true,
                  modifier = Modifier.fillMaxWidth().testTag("purchase_return_qty_${line.productId}"),
                )
              }
            }
          }

          Text("Settlement Method", style = MaterialTheme.typography.labelLarge)
          Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(ReturnRefundMethod.SUPPLIER_CREDIT, ReturnRefundMethod.CASH, ReturnRefundMethod.DIGITAL).forEach { m ->
              FilterChip(
                selected = refundMethod == m,
                onClick = { refundMethod = m },
                label = { Text(m.label) },
                modifier = Modifier.height(48.dp),
              )
            }
          }
          OutlinedTextField(
            value = reference,
            onValueChange = { reference = it },
            label = { Text("RMA / Reference") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = reason,
            onValueChange = { reason = it; localError = null },
            label = { Text("Return Reason *") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("purchase_return_reason_input"),
          )
          OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            label = { Text("Notes") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val po = selectedPo ?: return@Button
          if (reason.isBlank()) {
            localError = "Enter a reason for this purchase return."
            return@Button
          }
          val lines = mutableListOf<PurchaseReturnLineInput>()
          for (line in po.lines) {
            val raw = qtyByProduct[line.productId].orEmpty().trim()
            if (raw.isBlank() || raw == "0" || raw == "0.0" || raw == "0.000") continue
            val scaled = QuantityFixedPoint.parsePositiveToScaled(raw, line.unitOfMeasure.allowDecimal)
            if (scaled == null || scaled <= 0L || scaled > line.returnableScaled) {
              localError = "Return quantity for ${line.productName} must not exceed received returnable quantity."
              return@Button
            }
            lines += PurchaseReturnLineInput(line.productId, scaled)
          }
          if (lines.isEmpty()) {
            localError = "Enter at least one positive return quantity."
            return@Button
          }
          onSubmit(po.id, lines, refundMethod, reference, reason, note)
        },
        enabled = !isBusy && selectedPo != null,
        modifier = Modifier.height(48.dp).testTag("submit_purchase_return_button"),
      ) {
        Text("Submit Return")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel") }
    },
  )
}

@Composable
fun RecordExpenseDialog(
  currencyCode: String,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onSubmit: (
    category: ExpenseCategory,
    vendorName: String,
    description: String,
    amountCents: Long,
    paymentMethod: PaymentMethod,
    reference: String,
  ) -> Unit,
) {
  var category by remember { mutableStateOf(ExpenseCategory.SUPPLIES) }
  var vendorName by remember { mutableStateOf("") }
  var description by remember { mutableStateOf("") }
  var amountText by remember { mutableStateOf("") }
  var method by remember { mutableStateOf(PaymentMethod.CASH) }
  var reference by remember { mutableStateOf("") }
  var localError by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Record Expense", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (localError != null) {
          Text(localError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Text("Category", style = MaterialTheme.typography.labelLarge)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          ExpenseCategory.entries.forEach { cat ->
            FilterChip(
              selected = category == cat,
              onClick = { category = cat },
              label = { Text(cat.label) },
              modifier = Modifier.height(48.dp),
            )
          }
        }
        OutlinedTextField(
          value = vendorName,
          onValueChange = { vendorName = it },
          label = { Text("Payee / Vendor") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("expense_vendor_input"),
        )
        OutlinedTextField(
          value = description,
          onValueChange = { description = it; localError = null },
          label = { Text("Description *") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("expense_desc_input"),
        )
        OutlinedTextField(
          value = amountText,
          onValueChange = { amountText = it; localError = null },
          label = { Text("Amount ($currencyCode) *") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("expense_amount_input"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          PaymentMethod.entries.forEach { m ->
            FilterChip(
              selected = method == m,
              onClick = { method = m },
              label = { Text(m.label) },
              modifier = Modifier.height(48.dp),
            )
          }
        }
        OutlinedTextField(
          value = reference,
          onValueChange = { reference = it; localError = null },
          label = { Text(if (method == PaymentMethod.DIGITAL) "Transaction Reference *" else "Receipt / Voucher #") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("expense_ref_input"),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val amount = PriceFormatter.parseToMinorUnits(amountText)
          if (description.isBlank() || amount == null || amount <= 0L) {
            localError = "Enter a description and positive expense amount."
            return@Button
          }
          if (method == PaymentMethod.DIGITAL && reference.isBlank()) {
            localError = "Transaction reference is required for digital expenses."
            return@Button
          }
          onSubmit(category, vendorName, description, amount, method, reference)
        },
        enabled = !isBusy,
        modifier = Modifier.height(48.dp).testTag("submit_expense_button"),
      ) {
        Text("Save Expense")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel") }
    },
  )
}

@Composable
fun CashbookAdjustmentDialog(
  currencyCode: String,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onSubmit: (
    entryType: CashbookEntryType,
    method: PaymentMethod,
    amountCents: Long,
    transactionReference: String,
    counterpartyName: String,
    note: String,
  ) -> Unit,
) {
  var entryType by remember { mutableStateOf(CashbookEntryType.OPENING_FLOAT) }
  var method by remember { mutableStateOf(PaymentMethod.CASH) }
  var amountText by remember { mutableStateOf("") }
  var reference by remember { mutableStateOf("") }
  var counterparty by remember { mutableStateOf("") }
  var note by remember { mutableStateOf("") }
  var localError by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Cashbook Entry", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        if (localError != null) {
          Text(localError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          listOf(CashbookEntryType.OPENING_FLOAT, CashbookEntryType.CASH_IN, CashbookEntryType.CASH_OUT).forEach { type ->
            FilterChip(
              selected = entryType == type,
              onClick = { entryType = type },
              label = { Text(type.label) },
              modifier = Modifier.height(48.dp),
            )
          }
        }
        OutlinedTextField(
          value = amountText,
          onValueChange = { amountText = it; localError = null },
          label = { Text("Amount ($currencyCode) *") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("cashbook_amount_input"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          PaymentMethod.entries.forEach { m ->
            FilterChip(
              selected = method == m,
              onClick = { method = m },
              label = { Text(m.label) },
              modifier = Modifier.height(48.dp),
            )
          }
        }
        OutlinedTextField(
          value = reference,
          onValueChange = { reference = it },
          label = { Text("Reference / Slip #") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("cashbook_ref_input"),
        )
        OutlinedTextField(
          value = counterparty,
          onValueChange = { counterparty = it },
          label = { Text("Counterparty / Register") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = note,
          onValueChange = { note = it },
          label = { Text("Note") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val cents = PriceFormatter.parseToMinorUnits(amountText)
          if (cents == null || cents <= 0L) {
            localError = "Enter a valid positive amount."
            return@Button
          }
          onSubmit(entryType, method, cents, reference, counterparty, note)
        },
        enabled = !isBusy,
        modifier = Modifier.height(48.dp).testTag("submit_cashbook_button"),
      ) {
        Text("Post Entry")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel") }
    },
  )
}

@Composable
fun CloseDailyRegisterDialog(
  businessDate: String,
  openingCashCents: Long,
  cashInCents: Long,
  cashOutCents: Long,
  currencyCode: String,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onSubmit: (businessDate: String, openingCashCents: Long, countedCashCents: Long, note: String) -> Unit,
) {
  var dateText by remember(businessDate) { mutableStateOf(businessDate) }
  var openingText by remember(openingCashCents) { mutableStateOf(PriceFormatter.formatDecimalOnly(openingCashCents)) }
  val parsedOpening = PriceFormatter.parseToMinorUnits(openingText.ifBlank { "0" }) ?: openingCashCents
  val expectedCash = parsedOpening + cashInCents - cashOutCents
  var countedText by remember { mutableStateOf(PriceFormatter.formatDecimalOnly(expectedCash.coerceAtLeast(0L))) }
  var note by remember { mutableStateOf("") }
  var localError by remember { mutableStateOf<String?>(null) }

  val parsedCounted = PriceFormatter.parseToMinorUnits(countedText.ifBlank { "0" }) ?: 0L
  val previewVariance = parsedCounted - expectedCash

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Close Daily Register", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        if (localError != null) {
          Text(localError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(
          value = dateText,
          onValueChange = { dateText = it },
          label = { Text("Business Date (YYYY-MM-DD)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("closing_date_input"),
        )
        OutlinedTextField(
          value = openingText,
          onValueChange = { openingText = it },
          label = { Text("Opening Float ($currencyCode)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("closing_opening_input"),
        )
        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
          Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
              text = "Cash In: +${PriceFormatter.formatMinorUnits(cashInCents, currencyCode)} • Cash Out: -${
                PriceFormatter.formatMinorUnits(cashOutCents, currencyCode)
              }",
              style = MaterialTheme.typography.bodySmall,
            )
            Text(
              text = "Expected Drawer Cash: ${PriceFormatter.formatMinorUnits(expectedCash, currencyCode)}",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.Bold,
            )
          }
        }
        OutlinedTextField(
          value = countedText,
          onValueChange = { countedText = it; localError = null },
          label = { Text("Physical Counted Cash ($currencyCode) *") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("closing_counted_input"),
        )
        Text(
          text = "Projected Variance: ${PriceFormatter.formatMinorUnits(previewVariance, currencyCode)}",
          style = MaterialTheme.typography.labelMedium,
          fontWeight = FontWeight.SemiBold,
          color = if (previewVariance == 0L) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
        OutlinedTextField(
          value = note,
          onValueChange = { note = it },
          label = { Text("Shift Closing Note") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val open = PriceFormatter.parseToMinorUnits(openingText.ifBlank { "0" })
          val counted = PriceFormatter.parseToMinorUnits(countedText)
          if (dateText.trim().length != 10 || open == null || counted == null) {
            localError = "Enter a valid YYYY-MM-DD date and cash amounts."
            return@Button
          }
          onSubmit(dateText.trim(), open, counted, note)
        },
        enabled = !isBusy,
        modifier = Modifier.height(48.dp).testTag("submit_daily_closing_button"),
      ) {
        Text("Finalize Closing")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel") }
    },
  )
}
