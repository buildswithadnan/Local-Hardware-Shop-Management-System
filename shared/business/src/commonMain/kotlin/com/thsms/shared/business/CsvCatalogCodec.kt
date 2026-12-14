package com.thsms.shared.business

import com.thsms.shared.domain.model.BarcodeFormat
import com.thsms.shared.domain.model.CsvImportRowError
import com.thsms.shared.domain.model.Product
import com.thsms.shared.domain.model.ProductUpsertInput

data class CsvParsedBatch(
  val validRows: List<ProductUpsertInput>,
  val errors: List<CsvImportRowError>,
)

object CsvCatalogCodec {
  private val HEADERS = listOf(
    "sku",
    "name",
    "description",
    "category",
    "brand",
    "barcode",
    "barcode_format",
    "unit_price",
    "wholesale_price",
    "cost_price",
    "currency",
    "initial_stock",
    "current_stock",
    "reorder_point",
    "stock_location",
    "active",
  )

  fun exportProductsToCsv(products: List<Product>): String = buildString {
    appendLine(HEADERS.joinToString(","))
    products.forEach { product ->
      val row = listOf(
        escapeCsvCell(sanitizeForSpreadsheet(product.sku)),
        escapeCsvCell(sanitizeForSpreadsheet(product.name)),
        escapeCsvCell(sanitizeForSpreadsheet(product.description)),
        escapeCsvCell(sanitizeForSpreadsheet(product.categoryName)),
        escapeCsvCell(sanitizeForSpreadsheet(product.brandName)),
        escapeCsvCell(product.barcode),
        escapeCsvCell(product.barcodeFormat.wireName),
        PriceFormatter.formatDecimalOnly(product.unitPriceCents),
        PriceFormatter.formatDecimalOnly(product.wholesalePriceCents),
        PriceFormatter.formatDecimalOnly(product.costPriceCents),
        escapeCsvCell(product.currencyCode),
        product.initialStockQty.toString(),
        product.currentStockQty.toString(),
        product.reorderPoint.toString(),
        escapeCsvCell(sanitizeForSpreadsheet(product.stockLocation)),
        product.isActive.toString(),
      )
      appendLine(row.joinToString(","))
    }
  }

  fun parseProductsCsv(
    csvText: String,
    storeCode: String,
    defaultCurrency: String,
    existingSkus: Set<String> = emptySet(),
    existingBarcodes: Set<String> = emptySet(),
  ): CsvParsedBatch {
    val rows = parseRfc4180Rows(csvText)
    if (rows.isEmpty()) {
      return CsvParsedBatch(
        validRows = emptyList(),
        errors = listOf(CsvImportRowError(1, "CSV", "CSV file is empty.")),
      )
    }

    val headerMap = rows.first()
      .mapIndexed { index, raw -> raw.trim().lowercase().replace(" ", "_") to index }
      .toMap()

    if ("name" !in headerMap) {
      return CsvParsedBatch(
        validRows = emptyList(),
        errors = listOf(CsvImportRowError(1, "Header", "Required column 'name' is missing.")),
      )
    }

    val validRows = mutableListOf<ProductUpsertInput>()
    val errors = mutableListOf<CsvImportRowError>()
    val seenSkus = existingSkus.map { it.trim().uppercase() }.toMutableSet()
    val seenBarcodes = existingBarcodes.map { it.trim() }.toMutableSet()

    rows.drop(1).forEachIndexed { idx, cells ->
      val rowNum = idx + 2
      if (cells.all { it.isBlank() }) return@forEachIndexed

      fun cell(key: String): String = headerMap[key]?.let { col -> cells.getOrNull(col)?.trim() }.orEmpty()

      val name = cell("name")
      if (name.length !in 1..120) {
        errors.add(CsvImportRowError(rowNum, name.ifBlank { "Row $rowNum" }, "Product name must be 1–120 characters."))
        return@forEachIndexed
      }

      val categoryName = cell("category")
      val brandName = cell("brand")
      val rawSku = cell("sku").uppercase()
      val sku = if (rawSku.isNotBlank()) {
        rawSku
      } else {
        SkuGenerator.generate(
          storeCode = storeCode,
          categoryCode = categoryName.take(4),
          brandCode = brandName.take(4),
          productName = name,
          existingSkus = seenSkus,
        )
      }

      if (sku in seenSkus) {
        errors.add(CsvImportRowError(rowNum, sku, "Duplicate SKU '$sku'."))
        return@forEachIndexed
      }

      val rawFormat = cell("barcode_format")
      val rawBarcode = cell("barcode")
      val format = if (rawFormat.isNotBlank()) {
        BarcodeFormat.fromWire(rawFormat)
      } else if (rawBarcode.length == 13 && rawBarcode.all { it.isDigit() }) {
        BarcodeFormat.EAN_13
      } else {
        BarcodeFormat.CODE_128
      }

      val barcode = if (rawBarcode.isNotBlank()) {
        BarcodeEngine.normalizeBarcode(rawBarcode, format)
      } else {
        when (format) {
          BarcodeFormat.EAN_13 -> BarcodeEngine.generateValidEan13(storeCode, rowNum, seenBarcodes)
          BarcodeFormat.CODE_128 -> BarcodeEngine.generateCode128Value(storeCode, sku, seenBarcodes)
        }
      }

      val barcodeValid = when (format) {
        BarcodeFormat.EAN_13 -> BarcodeEngine.isValidEan13(barcode)
        BarcodeFormat.CODE_128 -> BarcodeEngine.isValidCode128(barcode)
      }
      if (!barcodeValid) {
        errors.add(CsvImportRowError(rowNum, barcode.ifBlank { sku }, "Invalid ${format.displayName} barcode '$barcode'."))
        return@forEachIndexed
      }
      if (barcode in seenBarcodes) {
        errors.add(CsvImportRowError(rowNum, barcode, "Duplicate barcode '$barcode'."))
        return@forEachIndexed
      }

      val unitPriceStr = cell("unit_price").ifBlank { "0.00" }
      val unitPriceCents = PriceFormatter.parseToMinorUnits(unitPriceStr)
      if (unitPriceCents == null) {
        errors.add(CsvImportRowError(rowNum, sku, "Invalid unit price '$unitPriceStr'."))
        return@forEachIndexed
      }

      val wholesalePriceStr = cell("wholesale_price").ifBlank { "0.00" }
      val wholesalePriceCents = PriceFormatter.parseToMinorUnits(wholesalePriceStr)
      if (wholesalePriceCents == null) {
        errors.add(CsvImportRowError(rowNum, sku, "Invalid wholesale price '$wholesalePriceStr'."))
        return@forEachIndexed
      }

      val costPriceStr = cell("cost_price").ifBlank { "0.00" }
      val costPriceCents = PriceFormatter.parseToMinorUnits(costPriceStr)
      if (costPriceCents == null) {
        errors.add(CsvImportRowError(rowNum, sku, "Invalid cost price '$costPriceStr'."))
        return@forEachIndexed
      }

      val initialStockStr = cell("initial_stock").ifBlank { "0" }
      val initialStock = initialStockStr.toIntOrNull()?.takeIf { it >= 0 }
      if (initialStock == null) {
        errors.add(CsvImportRowError(rowNum, sku, "Invalid initial stock '$initialStockStr'."))
        return@forEachIndexed
      }

      val reorderPointStr = cell("reorder_point").ifBlank { "0" }
      val reorderPoint = reorderPointStr.toIntOrNull()?.takeIf { it >= 0 }
      if (reorderPoint == null) {
        errors.add(CsvImportRowError(rowNum, sku, "Invalid reorder point '$reorderPointStr'."))
        return@forEachIndexed
      }

      val currency = cell("currency").uppercase().take(3).ifBlank { defaultCurrency }
      val activeRaw = cell("active")
      val isActive = if (activeRaw.isBlank()) true else activeRaw.equals("true", ignoreCase = true) || activeRaw == "1"

      seenSkus.add(sku)
      seenBarcodes.add(barcode)
      validRows.add(
        ProductUpsertInput(
          sku = sku,
          name = name,
          description = cell("description"),
          categoryName = categoryName,
          brandName = brandName,
          barcode = barcode,
          barcodeFormat = format,
          unitPriceCents = unitPriceCents,
          wholesalePriceCents = wholesalePriceCents,
          costPriceCents = costPriceCents,
          currencyCode = currency,
          initialStockQty = initialStock,
          reorderPoint = reorderPoint,
          stockLocation = cell("stock_location"),
          stockNote = "Imported via CSV",
          priceChangeReason = "Imported via CSV",
          isActive = isActive,
        )
      )
    }

    return CsvParsedBatch(validRows = validRows, errors = errors)
  }

  private fun sanitizeForSpreadsheet(value: String): String {
    val trimmed = value.trimStart()
    return if (trimmed.isNotEmpty() && trimmed[0] in listOf('=', '+', '-', '@', '\t', '\r')) {
      "'$value"
    } else {
      value
    }
  }

  private fun escapeCsvCell(value: String): String {
    val needsQuotes = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
    return if (!needsQuotes) {
      value
    } else {
      "\"${value.replace("\"", "\"\"")}\""
    }
  }

  internal fun parseRfc4180Rows(input: String): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    var currentRow = mutableListOf<String>()
    val currentCell = StringBuilder()
    var inQuotes = false
    var i = 0
    val cleanInput = input.trimStart('\uFEFF')

    while (i < cleanInput.length) {
      val ch = cleanInput[i]
      if (inQuotes) {
        if (ch == '"') {
          if (i + 1 < cleanInput.length && cleanInput[i + 1] == '"') {
            currentCell.append('"')
            i += 2
            continue
          } else {
            inQuotes = false
          }
        } else {
          currentCell.append(ch)
        }
      } else {
        when (ch) {
          '"' -> inQuotes = true
          ',' -> {
            currentRow.add(currentCell.toString())
            currentCell.clear()
          }
          '\r' -> {
            if (i + 1 < cleanInput.length && cleanInput[i + 1] == '\n') {
              i++
            }
            currentRow.add(currentCell.toString())
            currentCell.clear()
            rows.add(currentRow)
            currentRow = mutableListOf()
          }
          '\n' -> {
            currentRow.add(currentCell.toString())
            currentCell.clear()
            rows.add(currentRow)
            currentRow = mutableListOf()
          }
          else -> currentCell.append(ch)
        }
      }
      i++
    }

    if (currentCell.isNotEmpty() || currentRow.isNotEmpty()) {
      currentRow.add(currentCell.toString())
      rows.add(currentRow)
    }
    return rows
  }
}
