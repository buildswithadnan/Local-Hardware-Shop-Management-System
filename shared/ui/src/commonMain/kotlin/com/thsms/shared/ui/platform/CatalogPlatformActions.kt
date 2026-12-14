package com.thsms.shared.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.domain.model.BarcodeLabelSpec
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.Store

interface CatalogPlatformActions {
  val supportsCameraScanner: Boolean
  val supportsLabelPrinting: Boolean
  suspend fun pickProductImage(): AppResult<String?>
  fun openCameraBarcodeScanner(onScanned: (String) -> Unit)
  suspend fun printBarcodeLabel(label: BarcodeLabelSpec): AppResult<Unit>
  suspend fun exportCsvFile(suggestedFileName: String, csvContent: String): AppResult<String?>
  suspend fun importCsvFile(): AppResult<String?>
  suspend fun exportInvoicePdf(invoice: SaleInvoice, store: Store): AppResult<String?>
  suspend fun exportReportPdf(suggestedFileName: String, reportTitle: String, pdfBytes: ByteArray): AppResult<String?>
  suspend fun printSaleReceipt(invoice: SaleInvoice, store: Store): AppResult<Unit>
  suspend fun shareInvoiceOnWhatsApp(invoice: SaleInvoice, store: Store): AppResult<Unit>
}

object NoOpCatalogPlatformActions : CatalogPlatformActions {
  override val supportsCameraScanner: Boolean = false
  override val supportsLabelPrinting: Boolean = false

  override suspend fun pickProductImage(): AppResult<String?> = AppResult.Success(null)

  override fun openCameraBarcodeScanner(onScanned: (String) -> Unit) = Unit

  override suspend fun printBarcodeLabel(label: BarcodeLabelSpec): AppResult<Unit> =
    AppResult.Failure(AppError.Validation("Label printing is unavailable in this host."))

  override suspend fun exportCsvFile(
    suggestedFileName: String,
    csvContent: String,
  ): AppResult<String?> = AppResult.Success(null)

  override suspend fun importCsvFile(): AppResult<String?> = AppResult.Success(null)

  override suspend fun exportInvoicePdf(invoice: SaleInvoice, store: Store): AppResult<String?> =
    AppResult.Success(null)

  override suspend fun exportReportPdf(
    suggestedFileName: String,
    reportTitle: String,
    pdfBytes: ByteArray,
  ): AppResult<String?> = AppResult.Success(null)

  override suspend fun printSaleReceipt(invoice: SaleInvoice, store: Store): AppResult<Unit> =
    AppResult.Failure(AppError.Validation("Receipt printing is unavailable in this host."))

  override suspend fun shareInvoiceOnWhatsApp(invoice: SaleInvoice, store: Store): AppResult<Unit> =
    AppResult.Failure(AppError.Validation("WhatsApp sharing is unavailable in this host."))
}

@Composable
expect fun PlatformBackHandler(
  enabled: Boolean = true,
  onBack: () -> Unit,
)

@Composable
expect fun ProductImageThumbnail(
  imageUrl: String?,
  contentDescription: String?,
  modifier: Modifier = Modifier,
)
