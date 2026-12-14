package com.thsms.shared.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thsms.shared.business.PriceFormatter
import com.thsms.shared.business.QuantityFixedPoint
import com.thsms.shared.domain.model.CreatePurchaseOrderLineInput
import com.thsms.shared.domain.model.PaymentAllocationInput
import com.thsms.shared.domain.model.PaymentMethod
import com.thsms.shared.domain.model.Product
import com.thsms.shared.domain.model.PurchaseOrder
import com.thsms.shared.domain.model.ReceivePurchaseOrderLineInput
import com.thsms.shared.domain.model.Supplier
import com.thsms.shared.domain.model.SupplierInvoice
import com.thsms.shared.domain.model.SupplierInvoiceStatus

@Composable
fun SupplierEditorDialog(
  existing: Supplier?,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onSave: (
    name: String,
    contactName: String,
    phone: String,
    email: String,
    address: String,
    taxId: String,
    paymentTermsDays: Int,
    notes: String,
  ) -> Unit,
) {
  var name by remember(existing) { mutableStateOf(existing?.name.orEmpty()) }
  var contactName by remember(existing) { mutableStateOf(existing?.contactName.orEmpty()) }
  var phone by remember(existing) { mutableStateOf(existing?.phone.orEmpty()) }
  var email by remember(existing) { mutableStateOf(existing?.email.orEmpty()) }
  var address by remember(existing) { mutableStateOf(existing?.address.orEmpty()) }
  var taxId by remember(existing) { mutableStateOf(existing?.taxId.orEmpty()) }
  var termsText by remember(existing) { mutableStateOf((existing?.paymentTermsDays ?: 30).toString()) }
  var notes by remember(existing) { mutableStateOf(existing?.notes.orEmpty()) }
  var localError by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        text = if (existing == null) "New Supplier" else "Edit ${existing.name}",
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
      )
    },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (localError != null) {
          Text(localError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(
          value = name,
          onValueChange = { name = it; localError = null },
          label = { Text("Supplier Name *") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("supplier_name_input"),
        )
        OutlinedTextField(
          value = contactName,
          onValueChange = { contactName = it },
          label = { Text("Contact Person") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("supplier_contact_input"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          OutlinedTextField(
            value = phone,
            onValueChange = { phone = it },
            label = { Text("Phone") },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("supplier_phone_input"),
          )
          OutlinedTextField(
            value = termsText,
            onValueChange = { termsText = it.filter { ch -> ch.isDigit() } },
            label = { Text("Terms (days)") },
            singleLine = true,
            modifier = Modifier.weight(0.75f).testTag("supplier_terms_input"),
          )
        }
        OutlinedTextField(
          value = email,
          onValueChange = { email = it },
          label = { Text("Email") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("supplier_email_input"),
        )
        OutlinedTextField(
          value = address,
          onValueChange = { address = it },
          label = { Text("Address") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = taxId,
          onValueChange = { taxId = it },
          label = { Text("Tax / Registration ID") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = notes,
          onValueChange = { notes = it },
          label = { Text("Notes") },
          maxLines = 2,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          if (name.trim().length < 2) {
            localError = "Enter a supplier name (at least 2 characters)."
            return@Button
          }
          val days = termsText.toIntOrNull()?.coerceIn(0, 365) ?: 30
          onSave(name, contactName, phone, email, address, taxId, days, notes)
        },
        enabled = !isBusy,
        modifier = Modifier.height(48.dp).testTag("save_supplier_button"),
      ) {
        Text(if (existing == null) "Create Supplier" else "Save Changes")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel") }
    },
  )
}

private data class DraftPoLine(
  val product: Product,
  val qtyText: String,
  val costText: String,
)

@Composable
fun CreatePurchaseOrderDialog(
  suppliers: List<Supplier>,
  products: List<Product>,
  currencyCode: String,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onSubmit: (
    supplierId: String,
    lines: List<CreatePurchaseOrderLineInput>,
    taxCents: Long,
    note: String,
  ) -> Unit,
) {
  var selectedSupplier by remember(suppliers) { mutableStateOf(suppliers.firstOrNull { it.isActive }) }
  var supplierMenuExpanded by remember { mutableStateOf(false) }
  var productMenuExpanded by remember { mutableStateOf(false) }
  var selectedProduct by remember(products) { mutableStateOf(products.firstOrNull { it.isActive }) }
  var qtyInput by remember { mutableStateOf("10") }
  var costInput by remember(selectedProduct) {
    mutableStateOf(PriceFormatter.formatDecimalOnly(selectedProduct?.costPriceCents ?: 0L))
  }
  val draftLines = remember { mutableStateMapOf<String, DraftPoLine>() }
  var taxInput by remember { mutableStateOf("0.00") }
  var note by remember { mutableStateOf("") }
  var localError by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("New Purchase Order", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        if (localError != null) {
          Text(localError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        Box {
          OutlinedButton(
            onClick = { supplierMenuExpanded = true },
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("po_supplier_picker"),
          ) {
            Text("Supplier: ${selectedSupplier?.name ?: "Select Supplier"}")
          }
          DropdownMenu(expanded = supplierMenuExpanded, onDismissRequest = { supplierMenuExpanded = false }) {
            suppliers.filter { it.isActive }.forEach { sup ->
              DropdownMenuItem(
                text = { Text(sup.name) },
                onClick = {
                  selectedSupplier = sup
                  supplierMenuExpanded = false
                },
              )
            }
          }
        }

        Surface(
          color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
          shape = MaterialTheme.shapes.small,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Add Order Line", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Box {
              OutlinedButton(
                onClick = { productMenuExpanded = true },
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("po_product_picker"),
              ) {
                Text(selectedProduct?.let { "${it.sku} • ${it.name}" } ?: "Select Product")
              }
              DropdownMenu(expanded = productMenuExpanded, onDismissRequest = { productMenuExpanded = false }) {
                products.filter { it.isActive }.forEach { p ->
                  DropdownMenuItem(
                    text = { Text("${p.sku} • ${p.name}") },
                    onClick = {
                      selectedProduct = p
                      costInput = PriceFormatter.formatDecimalOnly(p.costPriceCents)
                      productMenuExpanded = false
                    },
                  )
                }
              }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
              OutlinedTextField(
                value = qtyInput,
                onValueChange = { qtyInput = it; localError = null },
                label = { Text("Qty") },
                singleLine = true,
                modifier = Modifier.weight(1f).testTag("po_line_qty_input"),
              )
              OutlinedTextField(
                value = costInput,
                onValueChange = { costInput = it; localError = null },
                label = { Text("Unit Cost ($currencyCode)") },
                singleLine = true,
                modifier = Modifier.weight(1.2f).testTag("po_line_cost_input"),
              )
              OutlinedButton(
                onClick = {
                  val prod = selectedProduct ?: return@OutlinedButton
                  val qty = QuantityFixedPoint.parsePositiveToScaled(qtyInput, allowDecimal = true)
                  val cost = PriceFormatter.parseToMinorUnits(costInput)
                  if (qty == null || qty <= 0L || cost == null || cost <= 0L) {
                    localError = "Enter positive quantity and unit cost."
                    return@OutlinedButton
                  }
                  draftLines[prod.id] = DraftPoLine(prod, qtyInput.trim(), costInput.trim())
                  localError = null
                },
                modifier = Modifier.height(48.dp).testTag("po_add_line_button"),
              ) {
                Text("Add")
              }
            }
          }
        }

        if (draftLines.isNotEmpty()) {
          Text("Order Lines (${draftLines.size})", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
          draftLines.values.forEach { line ->
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text("${line.product.sku} • ${line.product.name}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                Text("Qty ${line.qtyText} @ ${line.costText} $currencyCode", style = MaterialTheme.typography.labelSmall)
              }
              TextButton(
                onClick = { draftLines.remove(line.product.id) },
                modifier = Modifier.height(48.dp),
              ) {
                Text("Remove")
              }
            }
          }
        }

        OutlinedTextField(
          value = taxInput,
          onValueChange = { taxInput = it },
          label = { Text("Estimated Tax ($currencyCode)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("po_tax_input"),
        )
        OutlinedTextField(
          value = note,
          onValueChange = { note = it },
          label = { Text("Order Note (optional)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val sup = selectedSupplier
          if (sup == null) {
            localError = "Select a supplier."
            return@Button
          }
          if (draftLines.isEmpty()) {
            localError = "Add at least one product line to the purchase order."
            return@Button
          }
          val lines = draftLines.values.mapNotNull { line ->
            val q = QuantityFixedPoint.parsePositiveToScaled(line.qtyText, allowDecimal = true)
            val c = PriceFormatter.parseToMinorUnits(line.costText)
            if (q != null && q > 0L && c != null && c > 0L) {
              CreatePurchaseOrderLineInput(line.product.id, q, c)
            } else {
              null
            }
          }
          if (lines.isEmpty()) {
            localError = "Verify line quantities and unit costs."
            return@Button
          }
          val tax = PriceFormatter.parseToMinorUnits(taxInput.ifBlank { "0" }) ?: 0L
          onSubmit(sup.id, lines, tax, note)
        },
        enabled = !isBusy,
        modifier = Modifier.height(48.dp).testTag("submit_po_button"),
      ) {
        Text("Create PO")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel") }
    },
  )
}

@Composable
fun ReceivePurchaseOrderDialog(
  po: PurchaseOrder,
  currencyCode: String,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onSubmit: (
    lines: List<ReceivePurchaseOrderLineInput>,
    autoCreateInvoice: Boolean,
    vendorInvoiceNumber: String,
    invoiceTaxCents: Long,
    note: String,
  ) -> Unit,
) {
  val remainingLines = remember(po) { po.lines.filter { it.remainingToReceiveScaled > 0L } }
  val qtyByProduct = remember(po) {
    mutableStateMapOf<String, String>().apply {
      remainingLines.forEach {
        put(it.productId, QuantityFixedPoint.formatScaled(it.remainingToReceiveScaled, it.unitOfMeasure, includeUom = false))
      }
    }
  }
  val costByProduct = remember(po) {
    mutableStateMapOf<String, String>().apply {
      remainingLines.forEach { put(it.productId, PriceFormatter.formatDecimalOnly(it.unitCostCents)) }
    }
  }
  var autoCreateInvoice by remember { mutableStateOf(true) }
  var vendorInvNo by remember { mutableStateOf("") }
  var invoiceTaxInput by remember { mutableStateOf(PriceFormatter.formatDecimalOnly(po.taxCents)) }
  var note by remember { mutableStateOf("") }
  var localError by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Receive ${po.poNumber}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text("${po.supplierName} • ${po.branchName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (localError != null) {
          Text(localError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        remainingLines.forEach { line ->
          val remStr = QuantityFixedPoint.formatScaled(line.remainingToReceiveScaled, line.unitOfMeasure, true)
          Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), shape = MaterialTheme.shapes.small) {
            Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Text("${line.sku} • ${line.productName}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
              Text("Remaining to receive: $remStr", style = MaterialTheme.typography.labelSmall)
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                  value = qtyByProduct[line.productId].orEmpty(),
                  onValueChange = { qtyByProduct[line.productId] = it; localError = null },
                  label = { Text("Receive Qty") },
                  singleLine = true,
                  modifier = Modifier.weight(1f).testTag("po_receive_qty_${line.productId}"),
                )
                OutlinedTextField(
                  value = costByProduct[line.productId].orEmpty(),
                  onValueChange = { costByProduct[line.productId] = it },
                  label = { Text("Unit Cost ($currencyCode)") },
                  singleLine = true,
                  modifier = Modifier.weight(1f),
                )
              }
            }
          }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          Checkbox(
            checked = autoCreateInvoice,
            onCheckedChange = { autoCreateInvoice = it },
            modifier = Modifier.testTag("po_auto_invoice_checkbox"),
          )
          Spacer(Modifier.width(4.dp))
          Text("Create supplier invoice automatically for received goods", style = MaterialTheme.typography.bodySmall)
        }
        if (autoCreateInvoice) {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = vendorInvNo,
              onValueChange = { vendorInvNo = it },
              label = { Text("Vendor Bill #") },
              singleLine = true,
              modifier = Modifier.weight(1.2f).testTag("po_vendor_invoice_input"),
            )
            OutlinedTextField(
              value = invoiceTaxInput,
              onValueChange = { invoiceTaxInput = it },
              label = { Text("Tax ($currencyCode)") },
              singleLine = true,
              modifier = Modifier.weight(1f),
            )
          }
        }
        OutlinedTextField(
          value = note,
          onValueChange = { note = it },
          label = { Text("Receipt Note") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val parsedLines = mutableListOf<ReceivePurchaseOrderLineInput>()
          for (line in remainingLines) {
            val rawQty = qtyByProduct[line.productId].orEmpty().trim()
            if (rawQty.isBlank() || rawQty == "0" || rawQty == "0.0" || rawQty == "0.000") continue
            val scaled = QuantityFixedPoint.parsePositiveToScaled(rawQty, line.unitOfMeasure.allowDecimal)
            if (scaled == null || scaled <= 0L) {
              localError = "Invalid quantity for ${line.productName}."
              return@Button
            }
            if (scaled > line.remainingToReceiveScaled) {
              localError = "Receive quantity for ${line.productName} cannot exceed remaining ordered quantity."
              return@Button
            }
            val costCents = PriceFormatter.parseToMinorUnits(costByProduct[line.productId].orEmpty())
            parsedLines += ReceivePurchaseOrderLineInput(line.productId, scaled, costCents)
          }
          if (parsedLines.isEmpty()) {
            localError = "Enter at least one positive receive quantity."
            return@Button
          }
          val tax = PriceFormatter.parseToMinorUnits(invoiceTaxInput.ifBlank { "0" }) ?: 0L
          onSubmit(parsedLines, autoCreateInvoice, vendorInvNo, tax, note)
        },
        enabled = !isBusy,
        modifier = Modifier.height(48.dp).testTag("submit_receive_po_button"),
      ) {
        Text("Confirm Receipt")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel") }
    },
  )
}

@Composable
fun CreateSupplierInvoiceDialog(
  supplier: Supplier,
  currencyCode: String,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onSubmit: (vendorInvoiceNumber: String, subtotalCents: Long, taxCents: Long, note: String) -> Unit,
) {
  var vendorInvNo by remember { mutableStateOf("") }
  var subtotalText by remember { mutableStateOf("") }
  var taxText by remember { mutableStateOf("0.00") }
  var note by remember { mutableStateOf("") }
  var localError by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("New Bill • ${supplier.name}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        if (localError != null) {
          Text(localError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(
          value = vendorInvNo,
          onValueChange = { vendorInvNo = it },
          label = { Text("Vendor Invoice #") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("supplier_bill_ref_input"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = subtotalText,
            onValueChange = { subtotalText = it; localError = null },
            label = { Text("Subtotal ($currencyCode) *") },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("supplier_bill_subtotal_input"),
          )
          OutlinedTextField(
            value = taxText,
            onValueChange = { taxText = it },
            label = { Text("Tax ($currencyCode)") },
            singleLine = true,
            modifier = Modifier.weight(0.9f),
          )
        }
        OutlinedTextField(
          value = note,
          onValueChange = { note = it },
          label = { Text("Notes") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val sub = PriceFormatter.parseToMinorUnits(subtotalText)
          val tax = PriceFormatter.parseToMinorUnits(taxText.ifBlank { "0" }) ?: 0L
          if (sub == null || sub <= 0L) {
            localError = "Enter a valid positive subtotal."
            return@Button
          }
          onSubmit(vendorInvNo, sub, tax, note)
        },
        enabled = !isBusy,
        modifier = Modifier.height(48.dp).testTag("submit_supplier_bill_button"),
      ) {
        Text("Record Bill")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel") }
    },
  )
}

@Composable
fun RecordSupplierPaymentDialog(
  supplier: Supplier,
  openInvoices: List<SupplierInvoice>,
  preselectedInvoice: SupplierInvoice?,
  currencyCode: String,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onSubmit: (
    amountCents: Long,
    method: PaymentMethod,
    reference: String,
    allocations: List<PaymentAllocationInput>,
    autoAllocateFifo: Boolean,
    note: String,
  ) -> Unit,
) {
  val initialAmount = preselectedInvoice?.dueCents ?: supplier.payableBalanceCents
  var amountText by remember(supplier.id, preselectedInvoice?.id) {
    mutableStateOf(PriceFormatter.formatDecimalOnly(initialAmount.coerceAtLeast(0L)))
  }
  var method by remember { mutableStateOf(PaymentMethod.DIGITAL) }
  var reference by remember { mutableStateOf("") }
  var note by remember { mutableStateOf("") }
  var autoAllocateFifo by remember(preselectedInvoice?.id) { mutableStateOf(preselectedInvoice == null) }
  val allocationMap = remember(supplier.id, preselectedInvoice?.id) {
    mutableStateMapOf<String, String>().apply {
      if (preselectedInvoice != null) {
        put(preselectedInvoice.id, PriceFormatter.formatDecimalOnly(preselectedInvoice.dueCents))
      }
    }
  }
  var localError by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Pay Supplier", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
          text = "${supplier.name} • Payable: ${PriceFormatter.formatMinorUnits(supplier.payableBalanceCents, currencyCode)}",
          style = MaterialTheme.typography.bodySmall,
          fontWeight = FontWeight.SemiBold,
        )
        if (localError != null) {
          Text(localError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(
          value = amountText,
          onValueChange = { amountText = it; localError = null },
          label = { Text("Payment Amount ($currencyCode) *") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("supplier_payment_amount_input"),
        )
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
          label = { Text("Transaction Reference *") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("supplier_payment_ref_input"),
        )

        if (openInvoices.any { it.status != SupplierInvoiceStatus.PAID && it.dueCents > 0L }) {
          HorizontalDivider()
          Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
              checked = autoAllocateFifo,
              onCheckedChange = { autoAllocateFifo = it },
              modifier = Modifier.testTag("supplier_payment_fifo_checkbox"),
            )
            Spacer(Modifier.width(4.dp))
            Text("Auto-allocate across oldest open bills (FIFO)", style = MaterialTheme.typography.bodySmall)
          }
          if (!autoAllocateFifo) {
            openInvoices.filter { it.dueCents > 0L }.forEach { inv ->
              OutlinedTextField(
                value = allocationMap[inv.id].orEmpty(),
                onValueChange = { allocationMap[inv.id] = it; localError = null },
                label = {
                  Text("${inv.invoiceNumber} (Due ${PriceFormatter.formatMinorUnits(inv.dueCents, currencyCode)})")
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("supplier_alloc_${inv.id}"),
              )
            }
          }
        }

        OutlinedTextField(
          value = note,
          onValueChange = { note = it },
          label = { Text("Payment Note") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val amount = PriceFormatter.parseToMinorUnits(amountText)
          if (amount == null || amount <= 0L) {
            localError = "Enter a positive payment amount."
            return@Button
          }
          if (reference.isBlank()) {
            localError = "Transaction reference is required for supplier payments."
            return@Button
          }
          val explicitAllocs = if (autoAllocateFifo) {
            emptyList()
          } else {
            allocationMap.entries.mapNotNull { (invId, raw) ->
              val cents = PriceFormatter.parseToMinorUnits(raw.ifBlank { "0" }) ?: return@mapNotNull null
              if (cents > 0L) PaymentAllocationInput(invId, cents) else null
            }
          }
          if (!autoAllocateFifo && explicitAllocs.sumOf { it.amountCents } > amount) {
            localError = "Allocated invoice amounts cannot exceed the total payment amount."
            return@Button
          }
          onSubmit(amount, method, reference, explicitAllocs, autoAllocateFifo, note)
        },
        enabled = !isBusy,
        modifier = Modifier.height(48.dp).testTag("submit_supplier_payment_button"),
      ) {
        Text("Record Payment")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel") }
    },
  )
}
