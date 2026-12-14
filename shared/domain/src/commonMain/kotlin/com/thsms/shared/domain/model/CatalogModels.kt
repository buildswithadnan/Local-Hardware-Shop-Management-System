package com.thsms.shared.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class BarcodeFormat(val displayName: String, val wireName: String) {
  CODE_128("Code 128", "CODE_128"),
  EAN_13("EAN-13", "EAN_13");

  companion object {
    fun fromWire(raw: String?): BarcodeFormat = when (raw?.trim()?.uppercase()?.replace('-', '_')) {
      "EAN_13", "EAN13" -> EAN_13
      else -> CODE_128
    }
  }
}

@Serializable
data class ProductCategory(
  val id: String,
  val storeId: String,
  val name: String,
  val code: String,
  val description: String = "",
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
  val updatedAtEpochMs: Long = 0L,
)

@Serializable
data class Brand(
  val id: String,
  val storeId: String,
  val name: String,
  val code: String,
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
  val updatedAtEpochMs: Long = 0L,
)

@Serializable
data class Product(
  val id: String,
  val storeId: String,
  val sku: String,
  val name: String,
  val description: String = "",
  val categoryId: String = "",
  val categoryName: String = "",
  val brandId: String = "",
  val brandName: String = "",
  val barcode: String,
  val barcodeFormat: BarcodeFormat = BarcodeFormat.CODE_128,
  val unitPriceCents: Long = 0L,
  val wholesalePriceCents: Long = 0L,
  val costPriceCents: Long = 0L,
  val currencyCode: String = "USD",
  val imageUrl: String? = null,
  val initialStockQty: Int = 0,
  val currentStockQty: Int = 0,
  val reorderPoint: Int = 0,
  val stockLocation: String = "",
  val stockInitialized: Boolean = false,
  val isActive: Boolean = true,
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
  val updatedAtEpochMs: Long = 0L,
)

@Serializable
data class ProductUpsertInput(
  val existingProductId: String? = null,
  val sku: String,
  val name: String,
  val description: String = "",
  val categoryId: String = "",
  val categoryName: String = "",
  val brandId: String = "",
  val brandName: String = "",
  val barcode: String,
  val barcodeFormat: BarcodeFormat,
  val unitPriceCents: Long,
  val wholesalePriceCents: Long = 0L,
  val costPriceCents: Long,
  val currencyCode: String,
  val imageUrl: String? = null,
  val initialStockQty: Int = 0,
  val reorderPoint: Int = 0,
  val stockLocation: String = "",
  val stockNote: String = "Initial stock setup",
  val priceChangeReason: String = "Catalog update",
  val isActive: Boolean = true,
)

@Serializable
data class PriceHistoryEntry(
  val id: String,
  val storeId: String,
  val productId: String,
  val sku: String,
  val previousPriceCents: Long,
  val newPriceCents: Long,
  val previousCostCents: Long,
  val newCostCents: Long,
  val currencyCode: String,
  val reason: String,
  val changedByUid: String,
  val changedByEmail: String,
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
)

@Serializable
data class StockInitializationRecord(
  val id: String,
  val storeId: String,
  val productId: String,
  val sku: String,
  val quantity: Int,
  val reorderPoint: Int,
  val location: String,
  val note: String,
  val initializedByUid: String,
  val initializedByEmail: String,
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
)

@Serializable
data class BarcodeLabelSpec(
  val storeName: String,
  val productName: String,
  val sku: String,
  val barcode: String,
  val barcodeFormat: BarcodeFormat,
  val priceFormatted: String,
  val copies: Int = 1,
)

@Serializable
data class CsvImportRowError(
  val rowNumber: Int,
  val identifier: String,
  val reason: String,
)

@Serializable
data class CsvImportSummary(
  val createdCount: Int,
  val updatedCount: Int,
  val skippedCount: Int,
  val errors: List<CsvImportRowError> = emptyList(),
)

@Serializable
data class CatalogSyncSnapshot(
  val categories: List<ProductCategory> = emptyList(),
  val brands: List<Brand> = emptyList(),
  val products: List<Product> = emptyList(),
  val priceHistory: List<PriceHistoryEntry> = emptyList(),
  val stockInitializations: List<StockInitializationRecord> = emptyList(),
)
