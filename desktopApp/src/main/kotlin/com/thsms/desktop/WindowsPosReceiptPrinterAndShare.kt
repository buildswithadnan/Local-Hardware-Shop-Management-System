package com.thsms.desktop

import com.thsms.shared.business.InvoicePdfGenerator
import com.thsms.shared.business.PriceFormatter
import com.thsms.shared.business.QuantityFixedPoint
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.Store
import java.awt.Color
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Font
import java.awt.Frame
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.print.PageFormat
import java.awt.print.Printable
import java.awt.print.PrinterJob
import java.io.File
import java.net.URI

object WindowsPosReceiptPrinterAndShare {

  fun printSaleReceipt(invoice: SaleInvoice, store: Store): AppResult<Unit> {
    val job = PrinterJob.getPrinterJob().apply {
      jobName = "THSMS_Receipt_${invoice.invoiceNumber}"
      setPrintable { graphics: Graphics, pageFormat: PageFormat, pageIndex: Int ->
        if (pageIndex > 0) {
          Printable.NO_SUCH_PAGE
        } else {
          drawReceipt(graphics as Graphics2D, pageFormat, invoice, store)
          Printable.PAGE_EXISTS
        }
      }
    }
    return runCatching {
      if (job.printDialog()) {
        job.print()
      }
      AppResult.Success(Unit)
    }.getOrElse { err ->
      AppResult.Failure(AppError.Unknown(err.message ?: "Desktop receipt printing failed.", err))
    }
  }

  fun exportInvoicePdf(
    windowProvider: () -> Frame?,
    invoice: SaleInvoice,
    store: Store,
  ): AppResult<String?> = runCatching {
    val dialog = FileDialog(windowProvider(), "Save Invoice PDF", FileDialog.SAVE).apply {
      file = "${invoice.invoiceNumber}.pdf"
      isVisible = true
    }
    val dir = dialog.directory ?: return@runCatching null
    val rawName = dialog.file ?: return@runCatching null
    val fileName = if (rawName.lowercase().endsWith(".pdf")) rawName else "$rawName.pdf"
    val file = File(dir, fileName)
    file.writeBytes(InvoicePdfGenerator.generateInvoicePdfBytes(invoice, store))
    if (Desktop.isDesktopSupported()) {
      runCatching { Desktop.getDesktop().open(file) }
    }
    file.absolutePath
  }.fold(
    onSuccess = { AppResult.Success(it) },
    onFailure = { AppResult.Failure(AppError.Unknown(it.message ?: "Failed to save invoice PDF.", it)) },
  )

  fun shareInvoiceOnWhatsApp(invoice: SaleInvoice, store: Store): AppResult<Unit> = runCatching {
    val receiptText = InvoicePdfGenerator.formatReceiptText(invoice, store)
    runCatching {
      Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(receiptText), null)
    }
    val url = InvoicePdfGenerator.buildWhatsAppUrl(invoice.customerPhone, receiptText)
    if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
      Desktop.getDesktop().browse(URI(url))
    }
    Unit
  }.fold(
    onSuccess = { AppResult.Success(Unit) },
    onFailure = { AppResult.Failure(AppError.Unknown(it.message ?: "Failed to launch WhatsApp share.", it)) },
  )

  private fun drawReceipt(
    g2d: Graphics2D,
    pageFormat: PageFormat,
    invoice: SaleInvoice,
    store: Store,
  ) {
    g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
    val left = pageFormat.imageableX.toInt() + 14
    val width = minOf(pageFormat.imageableWidth.toInt() - 28, 250)
    val right = left + width
    var y = pageFormat.imageableY.toInt() + 24

    g2d.color = Color.BLACK
    g2d.font = Font("SansSerif", Font.BOLD, 13)
    g2d.drawString(store.name.uppercase(), left, y)
    y += 16

    g2d.font = Font("Monospaced", Font.PLAIN, 9)
    g2d.drawString("${invoice.branchName} (${invoice.branchCode})", left, y)
    y += 12
    g2d.drawString("INV: ${invoice.invoiceNumber}", left, y)
    y += 12
    g2d.drawString("CUST: ${invoice.customerName}", left, y)
    y += 12
    g2d.drawString("TIER: ${invoice.pricingTier.label} | ${invoice.paymentStatus.label}", left, y)
    y += 8
    g2d.drawLine(left, y, right, y)
    y += 14

    for (item in invoice.lineItems) {
      g2d.font = Font("Monospaced", Font.BOLD, 9)
      g2d.drawString(item.productName.take(32), left, y)
      y += 11
      g2d.font = Font("Monospaced", Font.PLAIN, 9)
      val qty = QuantityFixedPoint.formatScaled(item.qtyScaled, item.unitOfMeasure, true)
      val unit = PriceFormatter.formatMinorUnits(item.unitPriceCents, invoice.currencyCode)
      val total = PriceFormatter.formatMinorUnits(item.lineTotalCents, invoice.currencyCode)
      g2d.drawString("  $qty x $unit", left, y)
      val w = g2d.fontMetrics.stringWidth(total)
      g2d.drawString(total, right - w, y)
      y += 13
    }

    g2d.drawLine(left, y, right, y)
    y += 14
    drawSummaryRow(g2d, "Subtotal", PriceFormatter.formatMinorUnits(invoice.subtotalCents, invoice.currencyCode), left, right, y, bold = false)
    y += 12
    if (invoice.discountCents > 0L) {
      drawSummaryRow(g2d, "Discount", "-${PriceFormatter.formatMinorUnits(invoice.discountCents, invoice.currencyCode)}", left, right, y, bold = false)
      y += 12
    }
    if (invoice.taxCents > 0L) {
      drawSummaryRow(g2d, "Tax", PriceFormatter.formatMinorUnits(invoice.taxCents, invoice.currencyCode), left, right, y, bold = false)
      y += 12
    }
    drawSummaryRow(g2d, "TOTAL", PriceFormatter.formatMinorUnits(invoice.totalCents, invoice.currencyCode), left, right, y, bold = true)
    y += 14
    drawSummaryRow(g2d, "Paid", PriceFormatter.formatMinorUnits(invoice.paidCents, invoice.currencyCode), left, right, y, bold = false)
    y += 12
    if (invoice.dueCents > 0L) {
      drawSummaryRow(g2d, "Balance Due", PriceFormatter.formatMinorUnits(invoice.dueCents, invoice.currencyCode), left, right, y, bold = false)
      y += 12
    }
    if (invoice.changeCents > 0L) {
      drawSummaryRow(g2d, "Change", PriceFormatter.formatMinorUnits(invoice.changeCents, invoice.currencyCode), left, right, y, bold = false)
      y += 12
    }
    y += 8
    g2d.font = Font("Monospaced", Font.PLAIN, 8)
    g2d.drawString("Cashier: ${invoice.cashierEmail}", left, y)
  }

  private fun drawSummaryRow(
    g2d: Graphics2D,
    label: String,
    value: String,
    left: Int,
    right: Int,
    y: Int,
    bold: Boolean,
  ) {
    g2d.font = Font("Monospaced", if (bold) Font.BOLD else Font.PLAIN, if (bold) 11 else 9)
    g2d.drawString(label, left, y)
    val w = g2d.fontMetrics.stringWidth(value)
    g2d.drawString(value, right - w, y)
  }
}
