package com.thsms.shared.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thsms.shared.business.CartTotals
import com.thsms.shared.business.InvoicePdfGenerator
import com.thsms.shared.business.PosPricingCalculator
import com.thsms.shared.business.PriceFormatter
import com.thsms.shared.business.QuantityFixedPoint
import com.thsms.shared.domain.model.CartLineItem
import com.thsms.shared.domain.model.Customer
import com.thsms.shared.domain.model.PaymentMethod
import com.thsms.shared.domain.model.PaymentStatus
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.SalePaymentInput
import com.thsms.shared.domain.model.Store

@Composable
fun PosCheckoutDialog(
  currencyCode: String,
  branchName: String,
  cartLines: List<CartLineItem>,
  orderDiscountCents: Long,
  taxCents: Long,
  baseTotals: CartTotals,
  selectedCustomer: Customer?,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onConfirmSale: (payments: List<SalePaymentInput>, allowCredit: Boolean, note: String) -> Unit,
) {
  var cashText by remember(baseTotals.totalCents) {
    mutableStateOf(PriceFormatter.formatDecimalOnly(baseTotals.totalCents))
  }
  var digitalText by remember { mutableStateOf("") }
  var digitalRef by remember { mutableStateOf("") }
  var allowCredit by remember { mutableStateOf(false) }
  var note by remember { mutableStateOf("") }
  var localError by remember { mutableStateOf<String?>(null) }

  val cashCents = PriceFormatter.parseToMinorUnits(cashText.ifBlank { "0" }) ?: 0L
  val digitalCents = PriceFormatter.parseToMinorUnits(digitalText.ifBlank { "0" }) ?: 0L
  val paymentsPreview = buildList {
    if (cashCents > 0L) add(SalePaymentInput(PaymentMethod.CASH, cashCents, ""))
    if (digitalCents > 0L) add(SalePaymentInput(PaymentMethod.DIGITAL, digitalCents, digitalRef.trim()))
  }
  val liveTotals = PosPricingCalculator.computeCartTotals(
    lines = cartLines,
    orderDiscountCents = orderDiscountCents,
    taxCents = taxCents,
    payments = paymentsPreview,
  )

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        text = "Checkout • $branchName",
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
      )
    },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 500.dp)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        if (localError != null) {
          Surface(
            color = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
            shape = MaterialTheme.shapes.small,
          ) {
            Text(localError.orEmpty(), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(10.dp))
          }
        }

        Surface(
          color = MaterialTheme.colorScheme.surfaceVariant,
          shape = MaterialTheme.shapes.small,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CheckoutSummaryRow("Subtotal", PriceFormatter.formatMinorUnits(liveTotals.subtotalCents, currencyCode))
            if (liveTotals.totalDiscountCents > 0L) {
              CheckoutSummaryRow("Discounts", "-${PriceFormatter.formatMinorUnits(liveTotals.totalDiscountCents, currencyCode)}")
            }
            if (liveTotals.taxCents > 0L) {
              CheckoutSummaryRow("Tax", PriceFormatter.formatMinorUnits(liveTotals.taxCents, currencyCode))
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            CheckoutSummaryRow("Total Due", PriceFormatter.formatMinorUnits(liveTotals.totalCents, currencyCode), bold = true)
          }
        }

        Surface(
          color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
          shape = MaterialTheme.shapes.small,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
              text = "Customer: ${selectedCustomer?.name ?: "Walk-in Customer"}",
              style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.SemiBold,
            )
            if (selectedCustomer != null) {
              val avail = if (selectedCustomer.creditLimitCents > 0L) {
                PriceFormatter.formatMinorUnits(
                  (selectedCustomer.creditLimitCents - selectedCustomer.outstandingBalanceCents).coerceAtLeast(0L),
                  currencyCode,
                )
              } else {
                "Unlimited"
              }
              Text(
                text = "Balance: ${PriceFormatter.formatMinorUnits(selectedCustomer.outstandingBalanceCents, currencyCode)} • Available Credit: $avail",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          OutlinedTextField(
            value = cashText,
            onValueChange = {
              cashText = it
              localError = null
            },
            label = { Text("Cash Tender ($currencyCode)") },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("checkout_cash_input"),
          )
          OutlinedButton(
            onClick = {
              cashText = PriceFormatter.formatDecimalOnly(liveTotals.totalCents)
              digitalText = ""
              allowCredit = false
            },
            modifier = Modifier.height(48.dp),
          ) {
            Text("Exact")
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          OutlinedTextField(
            value = digitalText,
            onValueChange = {
              digitalText = it
              localError = null
            },
            label = { Text("Digital / Card ($currencyCode)") },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("checkout_digital_input"),
          )
          OutlinedTextField(
            value = digitalRef,
            onValueChange = { digitalRef = it },
            label = { Text("Reference / Auth #") },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("checkout_digital_ref_input"),
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          OutlinedButton(
            onClick = {
              cashText = ""
              digitalText = PriceFormatter.formatDecimalOnly(liveTotals.totalCents)
              allowCredit = false
            },
            modifier = Modifier.weight(1f).height(48.dp),
          ) {
            Text("Full Digital")
          }
          OutlinedButton(
            onClick = {
              cashText = ""
              digitalText = ""
              allowCredit = true
            },
            enabled = selectedCustomer != null,
            modifier = Modifier.weight(1f).height(48.dp),
          ) {
            Text("Full Credit")
          }
        }

        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Checkbox(
            checked = allowCredit,
            onCheckedChange = { allowCredit = it },
            enabled = selectedCustomer != null,
            modifier = Modifier.testTag("checkout_allow_credit_checkbox"),
          )
          Spacer(Modifier.width(4.dp))
          Text(
            text = if (selectedCustomer != null) {
              "Allow partial payment or credit sale"
            } else {
              "Select a registered customer to enable credit/partial sales"
            },
            style = MaterialTheme.typography.bodySmall,
          )
        }

        Surface(
          color = if (liveTotals.dueCents > 0L) {
            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f)
          } else {
            MaterialTheme.colorScheme.surfaceVariant
          },
          shape = MaterialTheme.shapes.small,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            CheckoutSummaryRow("Applied Paid", PriceFormatter.formatMinorUnits(liveTotals.paidCents, currencyCode))
            CheckoutSummaryRow("Balance Due", PriceFormatter.formatMinorUnits(liveTotals.dueCents, currencyCode), bold = liveTotals.dueCents > 0L)
            if (liveTotals.changeCents > 0L) {
              CheckoutSummaryRow("Change Due", PriceFormatter.formatMinorUnits(liveTotals.changeCents, currencyCode), bold = true)
            }
          }
        }

        OutlinedTextField(
          value = note,
          onValueChange = { note = it },
          label = { Text("Sale Note (optional)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("checkout_note_input"),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val parsedCash = PriceFormatter.parseToMinorUnits(cashText.ifBlank { "0" })
          val parsedDigital = PriceFormatter.parseToMinorUnits(digitalText.ifBlank { "0" })
          if (parsedCash == null || parsedDigital == null) {
            localError = "Enter valid payment amounts (e.g. 25.00)."
            return@Button
          }
          val submitted = buildList {
            if (parsedCash > 0L) add(SalePaymentInput(PaymentMethod.CASH, parsedCash, ""))
            if (parsedDigital > 0L) add(SalePaymentInput(PaymentMethod.DIGITAL, parsedDigital, digitalRef.trim()))
          }
          onConfirmSale(submitted, allowCredit, note)
        },
        enabled = !isBusy,
        modifier = Modifier.height(48.dp).testTag("confirm_sale_button"),
      ) {
        Text(if (isBusy) "Processing..." else "Complete Sale")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
        Text("Cancel")
      }
    },
  )
}

@Composable
private fun CheckoutSummaryRow(label: String, value: String, bold: Boolean = false) {
  Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    Text(
      text = label,
      style = if (bold) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall,
      fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
    )
    Text(
      text = value,
      style = if (bold) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall,
      fontWeight = if (bold) FontWeight.Bold else FontWeight.SemiBold,
    )
  }
}

@Composable
fun CartLineEditDialog(
  line: CartLineItem,
  currencyCode: String,
  onDismiss: () -> Unit,
  onSave: (qtyInput: String, discountCents: Long) -> Unit,
  onRemove: () -> Unit,
) {
  var qtyText by remember(line) {
    mutableStateOf(QuantityFixedPoint.formatScaled(line.qtyScaled, line.unitOfMeasure, includeUom = false))
  }
  var discountText by remember(line) {
    mutableStateOf(PriceFormatter.formatDecimalOnly(line.lineDiscountCents))
  }
  var localError by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(line.product.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        if (localError != null) {
          Text(localError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Text(
          text = "Unit Price (${line.pricingTier.label}): ${PriceFormatter.formatMinorUnits(line.unitPriceCents, currencyCode)} • On hand: ${
            QuantityFixedPoint.formatScaled(line.availableOnHandScaled, line.unitOfMeasure, true)
          }",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
          value = qtyText,
          onValueChange = { qtyText = it },
          label = { Text("Quantity (${line.unitOfMeasure.code})") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("edit_line_qty_input"),
        )
        OutlinedTextField(
          value = discountText,
          onValueChange = { discountText = it },
          label = { Text("Line Discount ($currencyCode)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("edit_line_discount_input"),
        )
        TextButton(onClick = onRemove, modifier = Modifier.height(48.dp)) {
          Text("Remove Item from Cart", color = MaterialTheme.colorScheme.error)
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val disc = PriceFormatter.parseToMinorUnits(discountText.ifBlank { "0" })
          if (disc == null) {
            localError = "Enter a valid non-negative discount."
            return@Button
          }
          onSave(qtyText, disc)
        },
        modifier = Modifier.height(48.dp).testTag("save_line_edit_button"),
      ) {
        Text("Apply")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
        Text("Cancel")
      }
    },
  )
}

@Composable
fun OrderDiscountTaxDialog(
  currencyCode: String,
  currentOrderDiscountCents: Long,
  currentTaxCents: Long,
  onDismiss: () -> Unit,
  onSave: (orderDiscountCents: Long, taxCents: Long) -> Unit,
) {
  var discText by remember { mutableStateOf(PriceFormatter.formatDecimalOnly(currentOrderDiscountCents)) }
  var taxText by remember { mutableStateOf(PriceFormatter.formatDecimalOnly(currentTaxCents)) }
  var localError by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Order Discount & Tax", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        if (localError != null) {
          Text(localError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(
          value = discText,
          onValueChange = { discText = it },
          label = { Text("Order Discount ($currencyCode)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("order_discount_input"),
        )
        OutlinedTextField(
          value = taxText,
          onValueChange = { taxText = it },
          label = { Text("Tax ($currencyCode)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("order_tax_input"),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val d = PriceFormatter.parseToMinorUnits(discText.ifBlank { "0" })
          val t = PriceFormatter.parseToMinorUnits(taxText.ifBlank { "0" })
          if (d == null || t == null) {
            localError = "Enter valid non-negative decimal amounts."
            return@Button
          }
          onSave(d, t)
        },
        modifier = Modifier.height(48.dp).testTag("save_order_discount_tax_button"),
      ) {
        Text("Apply")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
        Text("Cancel")
      }
    },
  )
}

@Composable
fun SaleInvoiceReceiptDialog(
  invoice: SaleInvoice,
  store: Store,
  onExportPdf: () -> Unit,
  onPrintReceipt: () -> Unit,
  onShareWhatsApp: () -> Unit,
  onRecordDuePayment: (() -> Unit)?,
  onDismiss: () -> Unit,
) {
  val formattedReceipt = remember(invoice, store) {
    InvoicePdfGenerator.formatReceiptText(invoice, store)
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(invoice.invoiceNumber, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        PaymentStatusChip(invoice.paymentStatus)
      }
    },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 460.dp)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Surface(
          color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
          shape = MaterialTheme.shapes.small,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = formattedReceipt,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.padding(12.dp),
          )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          OutlinedButton(
            onClick = onExportPdf,
            modifier = Modifier.weight(1f).height(48.dp).testTag("invoice_export_pdf_button"),
          ) {
            Icon(Icons.Filled.PictureAsPdf, contentDescription = "Export PDF", modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("PDF")
          }
          OutlinedButton(
            onClick = onPrintReceipt,
            modifier = Modifier.weight(1f).height(48.dp).testTag("invoice_print_receipt_button"),
          ) {
            Icon(Icons.Filled.Print, contentDescription = "Print Receipt", modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("Print")
          }
        }

        Button(
          onClick = onShareWhatsApp,
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag("invoice_share_whatsapp_button"),
        ) {
          Icon(Icons.Filled.Share, contentDescription = "Share via WhatsApp", modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Share on WhatsApp")
        }

        if (invoice.dueCents > 0L && onRecordDuePayment != null) {
          OutlinedButton(
            onClick = onRecordDuePayment,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("invoice_collect_balance_button"),
          ) {
            Icon(Icons.Filled.Payments, contentDescription = "Record balance payment", modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Collect Balance (${PriceFormatter.formatMinorUnits(invoice.dueCents, invoice.currencyCode)})")
          }
        }
      }
    },
    confirmButton = {
      Button(onClick = onDismiss, modifier = Modifier.height(48.dp).testTag("close_receipt_dialog_button")) {
        Text("Done")
      }
    },
  )
}

@Composable
fun PaymentStatusChip(status: PaymentStatus) {
  val (bg, fg) = when (status) {
    PaymentStatus.PAID -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
    PaymentStatus.PARTIAL -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    PaymentStatus.CREDIT -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
  }
  Surface(color = bg, contentColor = fg, shape = MaterialTheme.shapes.extraSmall) {
    Text(
      text = status.label.uppercase(),
      style = MaterialTheme.typography.labelSmall,
      fontWeight = FontWeight.Bold,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
    )
  }
}
