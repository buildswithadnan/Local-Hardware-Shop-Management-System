package com.thsms.desktop

import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.domain.model.BarcodeLabelSpec
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.Store
import com.thsms.shared.ui.platform.CatalogPlatformActions
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class DesktopCatalogPlatformActions(
  private val windowProvider: () -> Frame?,
) : CatalogPlatformActions {
  override val supportsCameraScanner: Boolean = false
  override val supportsLabelPrinting: Boolean = true

  override suspend fun pickProductImage(): AppResult<String?> = withContext(Dispatchers.IO) {
    runCatching {
      val dialog = FileDialog(windowProvider(), "Select Product Image", FileDialog.LOAD).apply {
        isMultipleMode = false
        isVisible = true
      }
      val dir = dialog.directory ?: return@runCatching null
      val fileName = dialog.file ?: return@runCatching null
      val file = File(dir, fileName)
      encodeScaledImageDataUri(file)
    }.fold(
      onSuccess = { AppResult.Success(it) },
      onFailure = { AppResult.Failure(AppError.Unknown(it.message ?: "Failed to read image file.", it)) },
    )
  }

  override fun openCameraBarcodeScanner(onScanned: (String) -> Unit) = Unit

  override suspend fun printBarcodeLabel(label: BarcodeLabelSpec): AppResult<Unit> =
    withContext(Dispatchers.IO) {
      WindowsBarcodeLabelPrinter.printLabel(label)
    }

  override suspend fun exportCsvFile(
    suggestedFileName: String,
    csvContent: String,
  ): AppResult<String?> = withContext(Dispatchers.IO) {
    runCatching {
      val dialog = FileDialog(windowProvider(), "Export Catalog CSV", FileDialog.SAVE).apply {
        file = suggestedFileName
        isVisible = true
      }
      val dir = dialog.directory ?: return@runCatching null
      val fileName = dialog.file ?: return@runCatching null
      val file = File(dir, fileName)
      file.writeText(csvContent, Charsets.UTF_8)
      file.absolutePath
    }.fold(
      onSuccess = { AppResult.Success(it) },
      onFailure = { AppResult.Failure(AppError.Unknown(it.message ?: "Failed to export CSV.", it)) },
    )
  }

  override suspend fun importCsvFile(): AppResult<String?> = withContext(Dispatchers.IO) {
    runCatching {
      val dialog = FileDialog(windowProvider(), "Import Catalog CSV", FileDialog.LOAD).apply {
        isMultipleMode = false
        isVisible = true
      }
      val dir = dialog.directory ?: return@runCatching null
      val fileName = dialog.file ?: return@runCatching null
      File(dir, fileName).readText(Charsets.UTF_8)
    }.fold(
      onSuccess = { AppResult.Success(it) },
      onFailure = { AppResult.Failure(AppError.Unknown(it.message ?: "Failed to read CSV file.", it)) },
    )
  }

  override suspend fun exportInvoicePdf(invoice: SaleInvoice, store: Store): AppResult<String?> =
    withContext(Dispatchers.IO) {
      WindowsPosReceiptPrinterAndShare.exportInvoicePdf(windowProvider, invoice, store)
    }

  override suspend fun exportReportPdf(
    suggestedFileName: String,
    reportTitle: String,
    pdfBytes: ByteArray,
  ): AppResult<String?> = withContext(Dispatchers.IO) {
    runCatching {
      val dialog = FileDialog(windowProvider(), "Export $reportTitle", FileDialog.SAVE).apply {
        file = if (suggestedFileName.endsWith(".pdf", ignoreCase = true)) suggestedFileName else "$suggestedFileName.pdf"
        isVisible = true
      }
      val dir = dialog.directory ?: return@runCatching null
      val fileName = dialog.file ?: return@runCatching null
      val outFile = File(dir, fileName)
      outFile.writeBytes(pdfBytes)
      runCatching {
        if (Desktop.isDesktopSupported()) {
          Desktop.getDesktop().open(outFile)
        }
      }
      outFile.absolutePath
    }.fold(
      onSuccess = { AppResult.Success(it) },
      onFailure = { AppResult.Failure(AppError.Unknown(it.message ?: "Failed to export report PDF.", it)) },
    )
  }

  override suspend fun printSaleReceipt(invoice: SaleInvoice, store: Store): AppResult<Unit> =
    withContext(Dispatchers.IO) {
      WindowsPosReceiptPrinterAndShare.printSaleReceipt(invoice, store)
    }

  override suspend fun shareInvoiceOnWhatsApp(invoice: SaleInvoice, store: Store): AppResult<Unit> =
    withContext(Dispatchers.IO) {
      WindowsPosReceiptPrinterAndShare.shareInvoiceOnWhatsApp(invoice, store)
    }

  private fun encodeScaledImageDataUri(file: File): String? {
    val original = ImageIO.read(file) ?: return null
    val maxDim = 320
    val scale = minOf(
      maxDim.toDouble() / original.width.coerceAtLeast(1),
      maxDim.toDouble() / original.height.coerceAtLeast(1),
      1.0,
    )
    val targetW = (original.width * scale).toInt().coerceAtLeast(1)
    val targetH = (original.height * scale).toInt().coerceAtLeast(1)

    val rgbImage = BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_RGB)
    val g2d = rgbImage.createGraphics()
    g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
    g2d.drawImage(original, 0, 0, targetW, targetH, null)
    g2d.dispose()

    val out = ByteArrayOutputStream()
    ImageIO.write(rgbImage, "jpeg", out)
    val b64 = Base64.getEncoder().encodeToString(out.toByteArray())
    return "data:image/jpeg;base64,$b64"
  }
}
