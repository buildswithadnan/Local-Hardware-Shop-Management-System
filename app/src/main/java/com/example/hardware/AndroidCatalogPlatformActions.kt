package com.example.hardware

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.domain.model.BarcodeLabelSpec
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.Store
import com.thsms.shared.ui.platform.CatalogPlatformActions
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AndroidCatalogPlatformActions(
  private val activity: ComponentActivity,
  private val onRequestCameraScan: ((String) -> Unit) -> Unit,
) : CatalogPlatformActions {
  override val supportsCameraScanner: Boolean = true
  override val supportsLabelPrinting: Boolean = true

  private var pendingImagePicker: CompletableDeferred<Uri?>? = null
  private var pendingCsvExportContent: String? = null
  private var pendingCsvExportResult: CompletableDeferred<String?>? = null
  private var pendingCsvImportResult: CompletableDeferred<String?>? = null

  private val photoPickerLauncher: ActivityResultLauncher<PickVisualMediaRequest> =
    activity.registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
      pendingImagePicker?.complete(uri)
      pendingImagePicker = null
    }

  private val csvCreateLauncher: ActivityResultLauncher<String> =
    activity.registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
      val content = pendingCsvExportContent.orEmpty()
      val deferred = pendingCsvExportResult
      pendingCsvExportContent = null
      pendingCsvExportResult = null
      if (uri == null) {
        deferred?.complete(null)
      } else {
        val resultPath = runCatching {
          activity.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(content) }
          uri.toString()
        }.getOrNull()
        deferred?.complete(resultPath)
      }
    }

  private val csvOpenLauncher: ActivityResultLauncher<Array<String>> =
    activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      val deferred = pendingCsvImportResult
      pendingCsvImportResult = null
      if (uri == null) {
        deferred?.complete(null)
      } else {
        val text = runCatching {
          activity.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull()
        deferred?.complete(text)
      }
    }

  override suspend fun pickProductImage(): AppResult<String?> {
    val deferred = CompletableDeferred<Uri?>()
    pendingImagePicker = deferred
    photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    val uri = deferred.await() ?: return AppResult.Success(null)
    return withContext(Dispatchers.IO) {
      runCatching { encodeScaledImageDataUri(activity, uri) }
        .fold(
          onSuccess = { dataUri ->
            if (dataUri != null) AppResult.Success(dataUri)
            else AppResult.Failure(AppError.Validation("Selected image could not be decoded."))
          },
          onFailure = { AppResult.Failure(AppError.Unknown(it.message ?: "Failed to read selected image.", it)) },
        )
    }
  }

  override fun openCameraBarcodeScanner(onScanned: (String) -> Unit) {
    onRequestCameraScan(onScanned)
  }

  override suspend fun printBarcodeLabel(label: BarcodeLabelSpec): AppResult<Unit> =
    AndroidBarcodeLabelPrinter.printLabel(activity, label)

  override suspend fun exportCsvFile(
    suggestedFileName: String,
    csvContent: String,
  ): AppResult<String?> {
    val deferred = CompletableDeferred<String?>()
    pendingCsvExportContent = csvContent
    pendingCsvExportResult = deferred
    csvCreateLauncher.launch(suggestedFileName)
    return AppResult.Success(deferred.await())
  }

  override suspend fun importCsvFile(): AppResult<String?> {
    val deferred = CompletableDeferred<String?>()
    pendingCsvImportResult = deferred
    csvOpenLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "*/*"))
    return AppResult.Success(deferred.await())
  }

  override suspend fun exportInvoicePdf(invoice: SaleInvoice, store: Store): AppResult<String?> =
    withContext(Dispatchers.IO) {
      AndroidPosReceiptPrinterAndShare.exportInvoicePdf(activity, invoice, store)
    }

  override suspend fun exportReportPdf(
    suggestedFileName: String,
    reportTitle: String,
    pdfBytes: ByteArray,
  ): AppResult<String?> =
    withContext(Dispatchers.IO) {
      AndroidPosReceiptPrinterAndShare.exportReportPdf(activity, suggestedFileName, reportTitle, pdfBytes)
    }

  override suspend fun printSaleReceipt(invoice: SaleInvoice, store: Store): AppResult<Unit> =
    AndroidPosReceiptPrinterAndShare.printSaleReceipt(activity, invoice, store)

  override suspend fun shareInvoiceOnWhatsApp(invoice: SaleInvoice, store: Store): AppResult<Unit> =
    AndroidPosReceiptPrinterAndShare.shareInvoiceOnWhatsApp(activity, invoice, store)

  private fun encodeScaledImageDataUri(context: Context, uri: Uri): String? {
    val original = context.contentResolver.openInputStream(uri)?.use {
      BitmapFactory.decodeStream(it)
    } ?: return null

    val maxDim = 320
    val scale = minOf(
      maxDim.toFloat() / original.width.coerceAtLeast(1),
      maxDim.toFloat() / original.height.coerceAtLeast(1),
      1f,
    )
    val targetW = (original.width * scale).toInt().coerceAtLeast(1)
    val targetH = (original.height * scale).toInt().coerceAtLeast(1)
    val scaled = if (targetW < original.width || targetH < original.height) {
      Bitmap.createScaledBitmap(original, targetW, targetH, true)
    } else {
      original
    }

    val out = ByteArrayOutputStream()
    scaled.compress(Bitmap.CompressFormat.JPEG, 72, out)
    if (scaled !== original) scaled.recycle()
    original.recycle()
    val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    return "data:image/jpeg;base64,$b64"
  }
}
