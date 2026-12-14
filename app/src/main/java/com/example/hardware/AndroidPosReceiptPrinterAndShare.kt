package com.example.hardware

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import androidx.core.content.FileProvider
import com.thsms.shared.business.InvoicePdfGenerator
import com.thsms.shared.business.PriceFormatter
import com.thsms.shared.business.QuantityFixedPoint
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.Store
import java.io.File
import java.io.FileOutputStream

object AndroidPosReceiptPrinterAndShare {

  fun printSaleReceipt(context: Context, invoice: SaleInvoice, store: Store): AppResult<Unit> {
    val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
      ?: return AppResult.Failure(AppError.Unknown("Android PrintManager is unavailable on this device."))

    val jobName = "THSMS_Receipt_${invoice.invoiceNumber}"
    val adapter = object : PrintDocumentAdapter() {
      private var pdfDocument: PrintedPdfDocument? = null

      override fun onLayout(
        oldAttributes: PrintAttributes?,
        newAttributes: PrintAttributes,
        cancellationSignal: CancellationSignal?,
        callback: LayoutResultCallback,
        extras: Bundle?,
      ) {
        pdfDocument = PrintedPdfDocument(context, newAttributes)
        if (cancellationSignal?.isCanceled == true) {
          callback.onLayoutCancelled()
          return
        }
        val info = PrintDocumentInfo.Builder("$jobName.pdf")
          .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
          .setPageCount(1)
          .build()
        callback.onLayoutFinished(info, true)
      }

      override fun onWrite(
        pages: Array<out PageRange>,
        destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal?,
        callback: WriteResultCallback,
      ) {
        val doc = pdfDocument ?: return callback.onWriteFailed("Print document was not initialized.")
        try {
          if (cancellationSignal?.isCanceled == true) {
            callback.onWriteCancelled()
            return
          }
          val page = doc.startPage(0)
          drawReceiptPage(
            canvas = page.canvas,
            pageWidth = page.info.pageWidth.toFloat(),
            pageHeight = page.info.pageHeight.toFloat(),
            invoice = invoice,
            store = store,
          )
          doc.finishPage(page)
          FileOutputStream(destination.fileDescriptor).use { out ->
            doc.writeTo(out)
          }
          callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        } catch (e: Exception) {
          callback.onWriteFailed(e.localizedMessage ?: "Unable to render receipt PDF.")
        } finally {
          doc.close()
          pdfDocument = null
        }
      }
    }

    printManager.print(jobName, adapter, PrintAttributes.Builder().build())
    return AppResult.Success(Unit)
  }

  fun exportInvoicePdf(context: Context, invoice: SaleInvoice, store: Store): AppResult<String?> {
    return runCatching {
      val pdfFile = writePdfToCache(context, invoice, store)
      val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        pdfFile,
      )
      val viewIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/pdf")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
      val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, "${store.name} Invoice ${invoice.invoiceNumber}")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
      try {
        context.startActivity(viewIntent)
      } catch (_: ActivityNotFoundException) {
        try {
          context.startActivity(Intent.createChooser(shareIntent, "Open or Share Invoice PDF"))
        } catch (_: ActivityNotFoundException) {
          // PDF file is still saved in cache even if no PDF viewer is installed
        }
      }
      pdfFile.absolutePath
    }.fold(
      onSuccess = { AppResult.Success(it) },
      onFailure = { AppErrorResult("Failed to export invoice PDF.", it) },
    )
  }

  fun exportReportPdf(
    context: Context,
    suggestedFileName: String,
    reportTitle: String,
    pdfBytes: ByteArray,
  ): AppResult<String?> {
    return runCatching {
      val dir = File(context.cacheDir, "reports").apply { mkdirs() }
      val safeName = suggestedFileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
      val finalName = if (safeName.endsWith(".pdf", ignoreCase = true)) safeName else "$safeName.pdf"
      val pdfFile = File(dir, finalName)
      pdfFile.writeBytes(pdfBytes)
      val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        pdfFile,
      )
      val viewIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/pdf")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
      val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, reportTitle)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
      try {
        context.startActivity(viewIntent)
      } catch (_: ActivityNotFoundException) {
        try {
          context.startActivity(Intent.createChooser(shareIntent, "Open or Share Report PDF"))
        } catch (_: ActivityNotFoundException) {
          // PDF saved cleanly in app cache directory
        }
      }
      pdfFile.absolutePath
    }.fold(
      onSuccess = { AppResult.Success(it) },
      onFailure = { AppErrorResult("Failed to export report PDF.", it) },
    )
  }

  fun shareInvoiceOnWhatsApp(context: Context, invoice: SaleInvoice, store: Store): AppResult<Unit> {
    return runCatching {
      val text = InvoicePdfGenerator.formatReceiptText(invoice, store)
      val pdfFile = writePdfToCache(context, invoice, store)
      val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        pdfFile,
      )

      val whatsappSend = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        setPackage("com.whatsapp")
        putExtra(Intent.EXTRA_TEXT, text)
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
      try {
        context.startActivity(whatsappSend)
        return@runCatching Unit
      } catch (_: ActivityNotFoundException) {
        // Fallback to wa.me deep link or standard share chooser
      }

      val waUrl = InvoicePdfGenerator.buildWhatsAppUrl(invoice.customerPhone, text)
      val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(waUrl))
      try {
        context.startActivity(browserIntent)
      } catch (_: ActivityNotFoundException) {
        val fallbackChooser = Intent.createChooser(
          Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Invoice ${invoice.invoiceNumber}")
            putExtra(Intent.EXTRA_TEXT, text)
          },
          "Share Invoice Receipt",
        )
        context.startActivity(fallbackChooser)
      }
    }.fold(
      onSuccess = { AppResult.Success(Unit) },
      onFailure = { AppErrorResult("Failed to share invoice on WhatsApp.", it) },
    )
  }

  private fun writePdfToCache(context: Context, invoice: SaleInvoice, store: Store): File {
    val dir = File(context.cacheDir, "invoices").apply { mkdirs() }
    val safeName = invoice.invoiceNumber.replace(Regex("[^A-Za-z0-9_-]"), "_")
    val file = File(dir, "$safeName.pdf")
    file.writeBytes(InvoicePdfGenerator.generateInvoicePdfBytes(invoice, store))
    return file
  }

  private fun drawReceiptPage(
    canvas: android.graphics.Canvas,
    pageWidth: Float,
    pageHeight: Float,
    invoice: SaleInvoice,
    store: Store,
  ) {
    canvas.drawColor(Color.WHITE)
    val receiptWidth = minOf(pageWidth - 32f, 240f)
    val left = 16f
    val right = left + receiptWidth
    var y = 26f

    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.BLACK
      textSize = 13f
      typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.DKGRAY
      textSize = 8.5f
      typeface = Typeface.MONOSPACE
    }
    val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.BLACK
      textSize = 9f
      typeface = Typeface.MONOSPACE
    }
    val rightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.BLACK
      textSize = 9f
      typeface = Typeface.MONOSPACE
      textAlign = Paint.Align.RIGHT
    }
    val boldTotalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.BLACK
      textSize = 11f
      typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
      textAlign = Paint.Align.RIGHT
    }
    val rulePaint = Paint().apply {
      color = Color.GRAY
      strokeWidth = 0.8f
    }

    canvas.drawText(store.name.uppercase().take(28), left, y, titlePaint)
    y += 14f
    canvas.drawText("${invoice.branchName} (${invoice.branchCode})", left, y, subPaint)
    y += 12f
    canvas.drawText("INV: ${invoice.invoiceNumber}", left, y, bodyPaint)
    y += 12f
    canvas.drawText("CUST: ${invoice.customerName.take(26)}", left, y, subPaint)
    y += 12f
    canvas.drawText("TIER: ${invoice.pricingTier.label} | ${invoice.paymentStatus.label}", left, y, subPaint)
    y += 8f
    canvas.drawLine(left, y, right, y, rulePaint)
    y += 14f

    for (item in invoice.lineItems) {
      if (y > pageHeight - 90f) break
      canvas.drawText(item.productName.take(30), left, y, bodyPaint)
      y += 11f
      val qty = QuantityFixedPoint.formatScaled(item.qtyScaled, item.unitOfMeasure, true)
      val unit = PriceFormatter.formatMinorUnits(item.unitPriceCents, invoice.currencyCode)
      val lineTotal = PriceFormatter.formatMinorUnits(item.lineTotalCents, invoice.currencyCode)
      canvas.drawText("  $qty x $unit", left, y, subPaint)
      canvas.drawText(lineTotal, right, y, rightPaint)
      y += 13f
    }

    canvas.drawLine(left, y, right, y, rulePaint)
    y += 14f
    canvas.drawText("Subtotal", left, y, bodyPaint)
    canvas.drawText(PriceFormatter.formatMinorUnits(invoice.subtotalCents, invoice.currencyCode), right, y, rightPaint)
    y += 12f
    if (invoice.discountCents > 0L) {
      canvas.drawText("Discount", left, y, bodyPaint)
      canvas.drawText("-${PriceFormatter.formatMinorUnits(invoice.discountCents, invoice.currencyCode)}", right, y, rightPaint)
      y += 12f
    }
    if (invoice.taxCents > 0L) {
      canvas.drawText("Tax", left, y, bodyPaint)
      canvas.drawText(PriceFormatter.formatMinorUnits(invoice.taxCents, invoice.currencyCode), right, y, rightPaint)
      y += 12f
    }
    canvas.drawText("TOTAL", left, y, titlePaint)
    canvas.drawText(PriceFormatter.formatMinorUnits(invoice.totalCents, invoice.currencyCode), right, y, boldTotalPaint)
    y += 14f
    canvas.drawText("Paid", left, y, bodyPaint)
    canvas.drawText(PriceFormatter.formatMinorUnits(invoice.paidCents, invoice.currencyCode), right, y, rightPaint)
    y += 12f
    if (invoice.dueCents > 0L) {
      canvas.drawText("Due", left, y, bodyPaint)
      canvas.drawText(PriceFormatter.formatMinorUnits(invoice.dueCents, invoice.currencyCode), right, y, rightPaint)
      y += 12f
    }
    if (invoice.changeCents > 0L) {
      canvas.drawText("Change", left, y, bodyPaint)
      canvas.drawText(PriceFormatter.formatMinorUnits(invoice.changeCents, invoice.currencyCode), right, y, rightPaint)
      y += 12f
    }
    y += 6f
    canvas.drawText("Cashier: ${invoice.cashierEmail.take(28)}", left, y, subPaint)
  }

  private fun AppErrorResult(fallback: String, err: Throwable): AppResult.Failure =
    AppResult.Failure(AppError.Unknown(err.message ?: fallback, err))
}
