package com.thsms.shared.business

import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.Store

/**
 * Pure-Kotlin PDF 1.4 invoice generator and WhatsApp/text receipt formatter working on both
 * Android and Windows Compose Desktop without external PDF dependencies.
 */
object InvoicePdfGenerator {

  fun formatReceiptText(invoice: SaleInvoice, store: Store): String = buildString {
    appendLine(store.name.uppercase())
    appendLine("Branch: ${invoice.branchName} (${invoice.branchCode})")
    appendLine("Invoice: ${invoice.invoiceNumber}")
    appendLine("Customer: ${invoice.customerName}")
    if (invoice.customerPhone.isNotBlank()) {
      appendLine("Phone: ${invoice.customerPhone}")
    }
    appendLine("Pricing: ${invoice.pricingTier.label} • Status: ${invoice.paymentStatus.label}")
    appendLine("--------------------------------")
    invoice.lineItems.forEach { item ->
      val qtyStr = QuantityFixedPoint.formatScaled(item.qtyScaled, item.unitOfMeasure, includeUom = true)
      val unitStr = PriceFormatter.formatMinorUnits(item.unitPriceCents, invoice.currencyCode)
      val totalStr = PriceFormatter.formatMinorUnits(item.lineTotalCents, invoice.currencyCode)
      appendLine("${item.productName} (${item.sku})")
      appendLine("  $qtyStr x $unitStr = $totalStr")
      if (item.lineDiscountCents > 0L) {
        appendLine("  Discount: -${PriceFormatter.formatMinorUnits(item.lineDiscountCents, invoice.currencyCode)}")
      }
    }
    appendLine("--------------------------------")
    appendLine("Subtotal: ${PriceFormatter.formatMinorUnits(invoice.subtotalCents, invoice.currencyCode)}")
    if (invoice.discountCents > 0L) {
      appendLine("Discount: -${PriceFormatter.formatMinorUnits(invoice.discountCents, invoice.currencyCode)}")
    }
    if (invoice.taxCents > 0L) {
      appendLine("Tax: ${PriceFormatter.formatMinorUnits(invoice.taxCents, invoice.currencyCode)}")
    }
    appendLine("TOTAL: ${PriceFormatter.formatMinorUnits(invoice.totalCents, invoice.currencyCode)}")
    appendLine("Paid: ${PriceFormatter.formatMinorUnits(invoice.paidCents, invoice.currencyCode)}")
    if (invoice.dueCents > 0L) {
      appendLine("Balance Due: ${PriceFormatter.formatMinorUnits(invoice.dueCents, invoice.currencyCode)}")
    }
    if (invoice.changeCents > 0L) {
      appendLine("Change: ${PriceFormatter.formatMinorUnits(invoice.changeCents, invoice.currencyCode)}")
    }
    if (invoice.payments.isNotEmpty()) {
      appendLine("Tenders:")
      invoice.payments.forEach { p ->
        val ref = if (p.reference.isNotBlank()) " (${p.reference})" else ""
        appendLine("  - ${p.method.label}$ref: ${PriceFormatter.formatMinorUnits(p.amountCents, invoice.currencyCode)}")
      }
    }
    appendLine("Cashier: ${invoice.cashierEmail}")
    if (invoice.note.isNotBlank()) {
      appendLine("Note: ${invoice.note}")
    }
  }.trimEnd()

  fun buildWhatsAppUrl(phoneRaw: String, message: String): String {
    val digits = phoneRaw.filter { it.isDigit() }
    val encoded = urlEncodeUtf8(message)
    return if (digits.length >= 6) {
      "https://wa.me/$digits?text=$encoded"
    } else {
      "https://wa.me/?text=$encoded"
    }
  }

  /**
   * Generates a standards-compliant multi-line PDF 1.4 invoice byte array (US Letter 612x792 pt)
   * using built-in Type1 Helvetica and Courier fonts so every PDF viewer renders crisp vector text.
   */
  fun generateInvoicePdfBytes(invoice: SaleInvoice, store: Store): ByteArray {
    val lines = buildPdfLines(invoice, store)
    val contentStream = buildString {
      appendLine("BT")
      appendLine("/F2 14 Tf")
      appendLine("48 748 Td")
      appendLine("(${escapePdfText(store.name.uppercase())} — TAX / SALES INVOICE) Tj")
      appendLine("/F1 9.5 Tf")
      var yOffset = -20
      for (line in lines) {
        appendLine("0 $yOffset Td")
        appendLine("(${escapePdfText(line)}) Tj")
        yOffset = -14
      }
      appendLine("ET")
    }
    val streamBytes = contentStream.encodeToByteArray()

    val objects = listOf(
      "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
      "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
      "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 4 0 R /F2 5 0 R >> >> /Contents 6 0 R >>\nendobj\n",
      "4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Courier >>\nendobj\n",
      "5 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold >>\nendobj\n",
      "6 0 obj\n<< /Length ${streamBytes.size} >>\nstream\n$contentStream\nendstream\nendobj\n",
    )

    val doc = StringBuilder()
    doc.append("%PDF-1.4\n")
    val offsets = mutableListOf<Int>()
    for (obj in objects) {
      offsets.add(doc.toString().encodeToByteArray().size)
      doc.append(obj)
    }
    val xrefStart = doc.toString().encodeToByteArray().size
    doc.append("xref\n")
    doc.append("0 ${objects.size + 1}\n")
    doc.append("0000000000 65535 f \n")
    for (offset in offsets) {
      doc.append(offset.toString().padStart(10, '0')).append(" 00000 n \n")
    }
    doc.append("trailer\n")
    doc.append("<< /Size ${objects.size + 1} /Root 1 0 R >>\n")
    doc.append("startxref\n")
    doc.append("$xrefStart\n")
    doc.append("%%EOF\n")
    return doc.toString().encodeToByteArray()
  }

  private fun buildPdfLines(invoice: SaleInvoice, store: Store): List<String> {
    val out = mutableListOf<String>()
    out += "Invoice #: ${invoice.invoiceNumber}    Status: ${invoice.paymentStatus.label}"
    out += "Branch: ${invoice.branchName} (${invoice.branchCode})    Tier: ${invoice.pricingTier.label}"
    out += "Customer: ${invoice.customerName}${if (invoice.customerPhone.isNotBlank()) "  |  Tel: ${invoice.customerPhone}" else ""}"
    out += "Cashier: ${invoice.cashierEmail}    Store Code: ${store.code}"
    out += "--------------------------------------------------------------------------"
    out += "ITEM                        QTY            UNIT PRICE         LINE TOTAL"
    out += "--------------------------------------------------------------------------"
    invoice.lineItems.forEach { item ->
      val title = "${item.productName} (${item.sku})".take(26).padEnd(27, ' ')
      val qty = QuantityFixedPoint.formatScaled(item.qtyScaled, item.unitOfMeasure, true).take(14).padEnd(15, ' ')
      val unit = PriceFormatter.formatMinorUnits(item.unitPriceCents, invoice.currencyCode).take(16).padEnd(17, ' ')
      val total = PriceFormatter.formatMinorUnits(item.lineTotalCents, invoice.currencyCode)
      out += "$title $qty $unit $total"
      if (item.lineDiscountCents > 0L) {
        out += "   Line Discount: -${PriceFormatter.formatMinorUnits(item.lineDiscountCents, invoice.currencyCode)}"
      }
    }
    out += "--------------------------------------------------------------------------"
    out += "Subtotal:     ${PriceFormatter.formatMinorUnits(invoice.subtotalCents, invoice.currencyCode)}"
    if (invoice.discountCents > 0L) {
      out += "Discounts:   -${PriceFormatter.formatMinorUnits(invoice.discountCents, invoice.currencyCode)}"
    }
    if (invoice.taxCents > 0L) {
      out += "Tax:          ${PriceFormatter.formatMinorUnits(invoice.taxCents, invoice.currencyCode)}"
    }
    out += "TOTAL:        ${PriceFormatter.formatMinorUnits(invoice.totalCents, invoice.currencyCode)}"
    out += "Paid:         ${PriceFormatter.formatMinorUnits(invoice.paidCents, invoice.currencyCode)}"
    if (invoice.dueCents > 0L) {
      out += "Balance Due:  ${PriceFormatter.formatMinorUnits(invoice.dueCents, invoice.currencyCode)}"
    }
    if (invoice.changeCents > 0L) {
      out += "Change:       ${PriceFormatter.formatMinorUnits(invoice.changeCents, invoice.currencyCode)}"
    }
    if (invoice.payments.isNotEmpty()) {
      out += "Payments:"
      invoice.payments.forEach { p ->
        val ref = if (p.reference.isNotBlank()) " [Ref: ${p.reference}]" else ""
        out += "  * ${p.method.label}$ref: ${PriceFormatter.formatMinorUnits(p.amountCents, invoice.currencyCode)}"
      }
    }
    if (invoice.note.isNotBlank()) {
      out += "Note: ${invoice.note}"
    }
    return out.take(48)
  }

  private fun escapePdfText(raw: String): String = buildString {
    for (ch in raw) {
      when {
        ch == '\\' -> append("\\\\")
        ch == '(' -> append("\\(")
        ch == ')' -> append("\\)")
        ch.code in 32..126 -> append(ch)
        else -> append(' ')
      }
    }
  }

  private fun urlEncodeUtf8(raw: String): String {
    val bytes = raw.encodeToByteArray()
    val hex = "0123456789ABCDEF"
    return buildString(bytes.size * 2) {
      for (b in bytes) {
        val c = b.toInt() and 0xFF
        val isUnreserved = (c in 'A'.code..'Z'.code) ||
          (c in 'a'.code..'z'.code) ||
          (c in '0'.code..'9'.code) ||
          c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
        if (isUnreserved) {
          append(c.toChar())
        } else {
          append('%')
          append(hex[c ushr 4])
          append(hex[c and 0x0F])
        }
      }
    }
  }
}
