package com.thsms.desktop

import com.thsms.shared.business.BarcodeEngine
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.domain.model.BarcodeLabelSpec
import java.awt.Color
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Rectangle2D
import java.awt.print.PageFormat
import java.awt.print.Printable
import java.awt.print.PrinterJob

object WindowsBarcodeLabelPrinter {
  fun printLabel(label: BarcodeLabelSpec): AppResult<Unit> {
    val encoded = BarcodeEngine.encodeModules(label.barcode, label.barcodeFormat)
      ?: return AppResult.Failure(
        AppError.Validation("Barcode '${label.barcode}' is invalid for ${label.barcodeFormat.displayName}.")
      )

    val copies = label.copies.coerceIn(1, 100)
    val job = PrinterJob.getPrinterJob().apply {
      jobName = "THSMS_Label_${label.sku}"
      setPrintable { graphics: Graphics, pageFormat: PageFormat, pageIndex: Int ->
        if (pageIndex >= copies) {
          Printable.NO_SUCH_PAGE
        } else {
          drawLabel(graphics as Graphics2D, pageFormat, label, encoded.modules)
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
      AppResult.Failure(AppError.Unknown(err.message ?: "Desktop printing failed.", err))
    }
  }

  private fun drawLabel(
    g2d: Graphics2D,
    pageFormat: PageFormat,
    label: BarcodeLabelSpec,
    modules: List<Boolean>,
  ) {
    g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)

    val left = pageFormat.imageableX + 16.0
    val top = pageFormat.imageableY + 16.0
    val labelWidth = minOf(pageFormat.imageableWidth - 32.0, 288.0)
    val labelHeight = minOf(pageFormat.imageableHeight - 32.0, 168.0)

    g2d.color = Color.WHITE
    g2d.fill(Rectangle2D.Double(left, top, labelWidth, labelHeight))
    g2d.color = Color.DARK_GRAY
    g2d.draw(Rectangle2D.Double(left, top, labelWidth, labelHeight))

    g2d.font = Font("SansSerif", Font.BOLD, 9)
    g2d.drawString(label.storeName.uppercase(), (left + 10).toInt(), (top + 18).toInt())

    g2d.color = Color.BLACK
    g2d.font = Font("SansSerif", Font.BOLD, 12)
    g2d.drawString(label.productName.take(28), (left + 10).toInt(), (top + 36).toInt())

    g2d.color = Color.DARK_GRAY
    g2d.font = Font("Monospaced", Font.PLAIN, 9)
    g2d.drawString("SKU: ${label.sku}", (left + 10).toInt(), (top + 50).toInt())

    g2d.color = Color.BLACK
    g2d.font = Font("SansSerif", Font.BOLD, 15)
    val priceWidth = g2d.fontMetrics.stringWidth(label.priceFormatted)
    g2d.drawString(label.priceFormatted, (left + labelWidth - 10 - priceWidth).toInt(), (top + 46).toInt())

    val barcodeTop = top + 64.0
    val barcodeHeight = 58.0
    val barcodeAreaWidth = labelWidth - 28.0
    val quietModules = 10
    val totalModules = modules.size + quietModules * 2
    val moduleWidth = barcodeAreaWidth / totalModules.toDouble()

    g2d.color = Color.BLACK
    modules.forEachIndexed { idx, isBar ->
      if (isBar) {
        val x = (left + 14.0) + (idx + quietModules) * moduleWidth
        g2d.fill(Rectangle2D.Double(x, barcodeTop, moduleWidth, barcodeHeight))
      }
    }

    g2d.font = Font("Monospaced", Font.BOLD, 10)
    val codeWidth = g2d.fontMetrics.stringWidth(label.barcode)
    g2d.drawString(
      label.barcode,
      (left + (labelWidth - codeWidth) / 2.0).toInt(),
      (barcodeTop + barcodeHeight + 16.0).toInt(),
    )
  }
}
