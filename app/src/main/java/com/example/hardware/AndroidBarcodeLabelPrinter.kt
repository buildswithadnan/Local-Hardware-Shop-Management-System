package com.example.hardware

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import com.thsms.shared.business.BarcodeEngine
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.domain.model.BarcodeLabelSpec
import java.io.FileOutputStream

object AndroidBarcodeLabelPrinter {
  fun printLabel(context: Context, label: BarcodeLabelSpec): AppResult<Unit> {
    val encoded = BarcodeEngine.encodeModules(label.barcode, label.barcodeFormat)
      ?: return AppResult.Failure(AppError.Validation("Barcode '${label.barcode}' is invalid for ${label.barcodeFormat.displayName}."))

    val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
      ?: return AppResult.Failure(AppError.Unknown("Android PrintManager is unavailable on this device."))

    val jobName = "THSMS_Label_${label.sku}"
    val adapter = object : PrintDocumentAdapter() {
      private var pdfDocument: PrintedPdfDocument? = null
      private val pageCount = label.copies.coerceIn(1, 100)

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
          .setPageCount(pageCount)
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
          for (i in 0 until pageCount) {
            if (cancellationSignal?.isCanceled == true) {
              callback.onWriteCancelled()
              return
            }
            val page = doc.startPage(i)
            drawLabelPage(page.canvas, page.info.pageWidth.toFloat(), page.info.pageHeight.toFloat(), label, encoded.modules)
            doc.finishPage(page)
          }
          FileOutputStream(destination.fileDescriptor).use { out ->
            doc.writeTo(out)
          }
          callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        } catch (e: Exception) {
          callback.onWriteFailed(e.localizedMessage ?: "Unable to render barcode PDF.")
        } finally {
          doc.close()
          pdfDocument = null
        }
      }
    }

    printManager.print(jobName, adapter, PrintAttributes.Builder().build())
    return AppResult.Success(Unit)
  }

  private fun drawLabelPage(
    canvas: android.graphics.Canvas,
    pageWidth: Float,
    pageHeight: Float,
    label: BarcodeLabelSpec,
    modules: List<Boolean>,
  ) {
    canvas.drawColor(Color.WHITE)

    val margin = 24f
    val labelWidth = minOf(pageWidth - margin * 2f, 288f)
    val labelHeight = minOf(pageHeight - margin * 2f, 168f)
    val left = margin
    val top = margin

    val borderPaint = Paint().apply {
      color = Color.DKGRAY
      style = Paint.Style.STROKE
      strokeWidth = 1.2f
    }
    canvas.drawRect(left, top, left + labelWidth, top + labelHeight, borderPaint)

    val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.DKGRAY
      textSize = 9f
      typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.BLACK
      textSize = 12f
      typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    val pricePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.BLACK
      textSize = 16f
      typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
      textAlign = Paint.Align.RIGHT
    }
    val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.BLACK
      textSize = 10f
      typeface = Typeface.MONOSPACE
      textAlign = Paint.Align.CENTER
    }
    val barPaint = Paint().apply {
      color = Color.BLACK
      style = Paint.Style.FILL
    }

    canvas.drawText(label.storeName.uppercase(), left + 10f, top + 18f, headerPaint)
    canvas.drawText(label.productName.take(28), left + 10f, top + 36f, titlePaint)
    canvas.drawText("SKU: ${label.sku}", left + 10f, top + 50f, headerPaint)
    canvas.drawText(label.priceFormatted, left + labelWidth - 10f, top + 46f, pricePaint)

    val barcodeTop = top + 64f
    val barcodeHeight = 58f
    val barcodeAreaWidth = labelWidth - 28f
    val quietModules = 10
    val totalModules = modules.size + quietModules * 2
    val moduleWidth = barcodeAreaWidth / totalModules.toFloat()

    modules.forEachIndexed { idx, isBar ->
      if (isBar) {
        val x = (left + 14f) + (idx + quietModules) * moduleWidth
        canvas.drawRect(x, barcodeTop, x + moduleWidth, barcodeTop + barcodeHeight, barPaint)
      }
    }

    canvas.drawText(label.barcode, left + labelWidth / 2f, barcodeTop + barcodeHeight + 16f, monoPaint)
  }
}
