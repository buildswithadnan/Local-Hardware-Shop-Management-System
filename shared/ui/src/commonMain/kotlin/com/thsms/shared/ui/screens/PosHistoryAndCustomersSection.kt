package com.thsms.shared.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AssignmentReturn
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.thsms.shared.business.ThsmsPosState
import com.thsms.shared.domain.model.Customer
import com.thsms.shared.domain.model.CustomerLedgerEntry
import com.thsms.shared.domain.model.PaymentAllocationInput
import com.thsms.shared.domain.model.PaymentMethod
import com.thsms.shared.domain.model.PaymentStatus
import com.thsms.shared.domain.model.PricingTier
import com.thsms.shared.domain.model.SaleInvoice

@Composable
fun PosInvoicesTab(
  posState: ThsmsPosState,
  canProcessReturns: Boolean = false,
  onSearchOrFilter: (query: String, status: PaymentStatus?) -> Unit,
  onOpenReceipt: (SaleInvoice) -> Unit,
  onExportPdf: (SaleInvoice) -> Unit,
  onPrintReceipt: (SaleInvoice) -> Unit,
  onShareWhatsApp: (SaleInvoice) -> Unit,
  onCollectDue: (SaleInvoice) -> Unit,
  onReturnInvoice: (SaleInvoice) -> Unit = {},
) {
  Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    OutlinedTextField(
      value = posState.invoiceSearchQuery,
      onValueChange = { onSearchOrFilter(it, posState.invoiceStatusFilter) },
      label = { Text("Search invoice #, customer, or branch") },
      leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "Search invoices") },
      singleLine = true,
      modifier = Modifier.fillMaxWidth().testTag("pos_invoice_search_input"),
    )

    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      FilterChip(
        selected = posState.invoiceStatusFilter == null,
        onClick = { onSearchOrFilter(posState.invoiceSearchQuery, null) },
        label = { Text("All (${posState.invoices.size})") },
      )
      PaymentStatus.entries.forEach { status ->
        FilterChip(
          selected = posState.invoiceStatusFilter == status,
          onClick = {
            val next = if (posState.invoiceStatusFilter == status) null else status
            onSearchOrFilter(posState.invoiceSearchQuery, next)
          },
          label = { Text(status.label) },
        )
      }
    }

    if (posState.filteredInvoices.isEmpty()) {
      Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text("No Invoices Found", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          Text(
            text = "Completed sales generate sequential branch invoices with immutable pricing and tax snapshots.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    } else {
      LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
        items(posState.filteredInvoices, key = { it.id }) { inv ->
          Card(
            onClick = { onOpenReceipt(inv) },
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth().testTag("invoice_card_${inv.invoiceNumber}"),
          ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(inv.invoiceNumber, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                  Text(
                    text = "${inv.customerName} • ${inv.branchCode} • ${inv.pricingTier.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                PaymentStatusChip(inv.paymentStatus)
              }

              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                  text = "Total: ${PriceFormatter.formatMinorUnits(inv.totalCents, inv.currencyCode)}",
                  style = MaterialTheme.typography.titleSmall,
                  fontWeight = FontWeight.Bold,
                )
                Text(
                  text = if (inv.dueCents > 0L) {
                    "Paid ${PriceFormatter.formatMinorUnits(inv.paidCents, inv.currencyCode)} • Due ${PriceFormatter.formatMinorUnits(inv.dueCents, inv.currencyCode)}"
                  } else {
                    "Paid in Full (${inv.lineItems.size} items)"
                  },
                  style = MaterialTheme.typography.bodySmall,
                  color = if (inv.dueCents > 0L) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }

              if (inv.returnedTotalCents > 0L) {
                Text(
                  text = "Returned: ${PriceFormatter.formatMinorUnits(inv.returnedTotalCents, inv.currencyCode)}",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.error,
                  fontWeight = FontWeight.SemiBold,
                )
              }

              val hasReturnableQty = inv.lineItems.any { line ->
                (line.qtyScaled - (inv.returnedQtyByProduct[line.productId] ?: 0L)) > 0L
              }

              Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                OutlinedButton(onClick = { onOpenReceipt(inv) }, modifier = Modifier.height(48.dp)) {
                  Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = "View receipt", modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("Receipt")
                }
                OutlinedButton(onClick = { onExportPdf(inv) }, modifier = Modifier.height(48.dp)) {
                  Icon(Icons.Filled.PictureAsPdf, contentDescription = "Export PDF", modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("PDF")
                }
                OutlinedButton(onClick = { onPrintReceipt(inv) }, modifier = Modifier.height(48.dp)) {
                  Icon(Icons.Filled.Print, contentDescription = "Print", modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("Print")
                }
                OutlinedButton(onClick = { onShareWhatsApp(inv) }, modifier = Modifier.height(48.dp)) {
                  Icon(Icons.Filled.Share, contentDescription = "WhatsApp", modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(4.dp))
                  Text("WhatsApp")
                }
                if (canProcessReturns && hasReturnableQty) {
                  OutlinedButton(
                    onClick = { onReturnInvoice(inv) },
                    modifier = Modifier.height(48.dp).testTag("invoice_return_${inv.invoiceNumber}"),
                  ) {
                    Icon(Icons.Filled.AssignmentReturn, contentDescription = "Return items", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Return")
                  }
                }
                if (inv.dueCents > 0L && inv.customerId != null) {
                  Button(onClick = { onCollectDue(inv) }, modifier = Modifier.height(48.dp)) {
                    Icon(Icons.Filled.Payments, contentDescription = "Collect balance", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Collect")
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
fun PosCustomersTab(
  posState: ThsmsPosState,
  canManageCustomers: Boolean,
  currencyCode: String,
  onSelectCustomerForRegister: (Customer) -> Unit,
  onNewCustomer: () -> Unit,
  onEditCustomer: (Customer) -> Unit,
  onRecordPayment: (Customer) -> Unit,
) {
  var query by remember { mutableStateOf("") }
  val filtered = remember(posState.customers, query) {
    val q = query.trim().lowercase()
    if (q.isEmpty()) posState.customers
    else posState.customers.filter {
      it.name.lowercase().contains(q) || it.phone.lowercase().contains(q) || it.email.lowercase().contains(q)
    }
  }

  Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        label = { Text("Search customers by name, phone, email") },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "Search customers") },
        singleLine = true,
        modifier = Modifier.weight(1f).testTag("pos_customer_search_input"),
      )
      if (canManageCustomers) {
        Button(
          onClick = onNewCustomer,
          enabled = !posState.isBusy,
          modifier = Modifier.height(48.dp).testTag("pos_add_customer_button"),
        ) {
          Icon(Icons.Filled.PersonAdd, contentDescription = "Add customer", modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Customer")
        }
      }
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
      if (filtered.isEmpty()) {
        item {
          Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Text("No Customers Yet", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
              Text(
                text = "Create retail or wholesale customer profiles to enable credit limits, partial payments, and ledger history.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      } else {
        items(filtered, key = { it.id }) { cust ->
          Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth().testTag("customer_card_${cust.id}"),
          ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(cust.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                  Text(
                    text = listOf(cust.phone, cust.email).filter { it.isNotBlank() }.joinToString(" • ").ifBlank { "No contact details" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.extraSmall) {
                  Text(
                    text = cust.defaultPricingTier.label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                  )
                }
              }

              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                  text = "Outstanding: ${PriceFormatter.formatMinorUnits(cust.outstandingBalanceCents, currencyCode)}",
                  style = MaterialTheme.typography.bodySmall,
                  fontWeight = FontWeight.SemiBold,
                  color = if (cust.outstandingBalanceCents > 0L) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                  text = "Limit: ${if (cust.creditLimitCents > 0L) PriceFormatter.formatMinorUnits(cust.creditLimitCents, currencyCode) else "Unlimited"}",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }

              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                OutlinedButton(
                  onClick = { onSelectCustomerForRegister(cust) },
                  modifier = Modifier.height(48.dp),
                ) {
                  Text("Use in Register")
                }
                if (cust.outstandingBalanceCents > 0L) {
                  Button(
                    onClick = { onRecordPayment(cust) },
                    modifier = Modifier.height(48.dp),
                  ) {
                    Icon(Icons.Filled.Payments, contentDescription = "Record repayment", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Pay")
                  }
                }
                if (canManageCustomers) {
                  Spacer(Modifier.weight(1f))
                  IconButton(onClick = { onEditCustomer(cust) }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.Edit, contentDescription = "Edit ${cust.name}")
                  }
                }
              }
            }
          }
        }
      }

      if (posState.ledgerEntries.isNotEmpty()) {
        item {
          HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
          Text("Customer Credit Ledger (${posState.ledgerEntries.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
        items(posState.ledgerEntries.take(25), key = { it.id }) { entry: CustomerLedgerEntry ->
          Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${entry.customerName} • ${entry.entryType}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                val prefix = if (entry.deltaCents > 0L) "+" else ""
                Text(
                  text = "$prefix${PriceFormatter.formatMinorUnits(entry.deltaCents, currencyCode)}",
                  style = MaterialTheme.typography.labelLarge,
                  fontWeight = FontWeight.Bold,
                  color = if (entry.deltaCents > 0L) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                )
              }
              Text(
                text = "${entry.note} • Balance after: ${PriceFormatter.formatMinorUnits(entry.balanceAfterCents, currencyCode)}",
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

@Composable
fun CustomerEditorDialog(
  existing: Customer?,
  currencyCode: String,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onSave: (
    name: String,
    phone: String,
    email: String,
    address: String,
    tier: PricingTier,
    creditLimitCents: Long,
    notes: String,
  ) -> Unit,
) {
  var name by remember(existing) { mutableStateOf(existing?.name.orEmpty()) }
  var phone by remember(existing) { mutableStateOf(existing?.phone.orEmpty()) }
  var email by remember(existing) { mutableStateOf(existing?.email.orEmpty()) }
  var address by remember(existing) { mutableStateOf(existing?.address.orEmpty()) }
  var tier by remember(existing) { mutableStateOf(existing?.defaultPricingTier ?: PricingTier.RETAIL) }
  var creditLimitText by remember(existing) {
    mutableStateOf(existing?.let { PriceFormatter.formatDecimalOnly(it.creditLimitCents) } ?: "0.00")
  }
  var notes by remember(existing) { mutableStateOf(existing?.notes.orEmpty()) }
  var localError by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        text = if (existing == null) "New Customer" else "Edit ${existing.name}",
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
      )
    },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        if (localError != null) {
          Text(localError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(
          value = name,
          onValueChange = { name = it },
          label = { Text("Customer Name *") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("customer_name_input"),
        )
        OutlinedTextField(
          value = phone,
          onValueChange = { phone = it },
          label = { Text("Phone (used for WhatsApp)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("customer_phone_input"),
        )
        OutlinedTextField(
          value = email,
          onValueChange = { email = it },
          label = { Text("Email") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("customer_email_input"),
        )
        OutlinedTextField(
          value = address,
          onValueChange = { address = it },
          label = { Text("Address") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Text("Default Pricing Tier", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          PricingTier.entries.forEach { t ->
            FilterChip(
              selected = tier == t,
              onClick = { tier = t },
              label = { Text(t.label) },
              modifier = Modifier.testTag("customer_tier_${t.name.lowercase()}"),
            )
          }
        }
        OutlinedTextField(
          value = creditLimitText,
          onValueChange = { creditLimitText = it },
          label = { Text("Credit Limit ($currencyCode, 0 = Unlimited)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("customer_credit_limit_input"),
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
          val limitCents = PriceFormatter.parseToMinorUnits(creditLimitText.ifBlank { "0" })
          if (limitCents == null) {
            localError = "Enter a valid non-negative credit limit."
            return@Button
          }
          onSave(name, phone, email, address, tier, limitCents, notes)
        },
        enabled = !isBusy,
        modifier = Modifier.height(48.dp).testTag("save_customer_button"),
      ) {
        Text(if (existing == null) "Create Customer" else "Save Changes")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel") }
    },
  )
}

@Composable
fun RecordCustomerPaymentDialog(
  customer: Customer,
  targetInvoice: SaleInvoice?,
  openInvoices: List<SaleInvoice> = emptyList(),
  currencyCode: String,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onSubmit: (
    amountCents: Long,
    method: PaymentMethod,
    reference: String,
    note: String,
    allocations: List<PaymentAllocationInput>,
  ) -> Unit,
) {
  val suggestedAmount = targetInvoice?.dueCents ?: customer.outstandingBalanceCents
  var amountText by remember(customer.id, targetInvoice?.id) {
    mutableStateOf(PriceFormatter.formatDecimalOnly(suggestedAmount))
  }
  var method by remember { mutableStateOf(PaymentMethod.CASH) }
  var reference by remember { mutableStateOf("") }
  var note by remember { mutableStateOf("") }
  var autoAllocateFifo by remember(targetInvoice?.id) { mutableStateOf(targetInvoice == null) }
  val allocationMap = remember(customer.id, targetInvoice?.id) {
    mutableStateMapOf<String, String>().apply {
      if (targetInvoice != null) {
        put(targetInvoice.id, PriceFormatter.formatDecimalOnly(targetInvoice.dueCents))
      }
    }
  }
  var localError by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Record Credit Payment", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
    text = {
      Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
      ) {
        if (localError != null) {
          Text(localError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Text(
          text = "${customer.name} • Outstanding: ${PriceFormatter.formatMinorUnits(customer.outstandingBalanceCents, currencyCode)}",
          style = MaterialTheme.typography.bodySmall,
        )
        if (targetInvoice != null) {
          Text(
            text = "Settling ${targetInvoice.invoiceNumber} (Due: ${PriceFormatter.formatMinorUnits(targetInvoice.dueCents, currencyCode)})",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
          )
        }
        OutlinedTextField(
          value = amountText,
          onValueChange = { amountText = it; localError = null },
          label = { Text("Payment Amount ($currencyCode)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("repayment_amount_input"),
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
          label = { Text(if (method == PaymentMethod.DIGITAL) "Transaction Reference *" else "Reference (optional)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("repayment_ref_input"),
        )
        if (openInvoices.isNotEmpty()) {
          HorizontalDivider()
          Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
              checked = autoAllocateFifo,
              onCheckedChange = { autoAllocateFifo = it },
              modifier = Modifier.testTag("repayment_fifo_checkbox"),
            )
            Spacer(Modifier.width(4.dp))
            Text("Auto-allocate oldest invoices first (FIFO)", style = MaterialTheme.typography.bodySmall)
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
                modifier = Modifier.fillMaxWidth().testTag("repayment_alloc_${inv.id}"),
              )
            }
          }
        }
        OutlinedTextField(
          value = note,
          onValueChange = { note = it },
          label = { Text("Note (optional)") },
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
            localError = "Enter a valid positive payment amount."
            return@Button
          }
          if (method == PaymentMethod.DIGITAL && reference.isBlank()) {
            localError = "Transaction reference is required for digital payments."
            return@Button
          }
          val explicitAllocs = if (autoAllocateFifo) {
            emptyList()
          } else {
            allocationMap.entries.mapNotNull { (invId, raw) ->
              val v = PriceFormatter.parseToMinorUnits(raw.ifBlank { "0" }) ?: return@mapNotNull null
              if (v > 0L) PaymentAllocationInput(invId, v) else null
            }
          }
          if (!autoAllocateFifo && explicitAllocs.sumOf { it.amountCents } > cents) {
            localError = "Allocated invoice amounts cannot exceed the total payment."
            return@Button
          }
          onSubmit(cents, method, reference, note, explicitAllocs)
        },
        enabled = !isBusy,
        modifier = Modifier.height(48.dp).testTag("submit_repayment_button"),
      ) {
        Text("Record Payment")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel") }
    },
  )
}
