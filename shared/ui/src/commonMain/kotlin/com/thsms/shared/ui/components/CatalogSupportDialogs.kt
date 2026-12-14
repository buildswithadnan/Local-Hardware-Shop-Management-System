package com.thsms.shared.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thsms.shared.business.PriceFormatter
import com.thsms.shared.core.AppResult
import com.thsms.shared.domain.model.BarcodeLabelSpec
import com.thsms.shared.domain.model.Brand
import com.thsms.shared.domain.model.CsvImportSummary
import com.thsms.shared.domain.model.PriceHistoryEntry
import com.thsms.shared.domain.model.Product
import com.thsms.shared.domain.model.ProductCategory
import com.thsms.shared.domain.model.Store
import com.thsms.shared.ui.platform.CatalogPlatformActions
import kotlinx.coroutines.launch

@Composable
fun CategoryBrandManagerDialog(
  categories: List<ProductCategory>,
  brands: List<Brand>,
  isBusy: Boolean,
  onSaveCategory: (id: String?, name: String, code: String, description: String) -> Unit,
  onDeleteCategory: (String) -> Unit,
  onSaveBrand: (id: String?, name: String, code: String) -> Unit,
  onDeleteBrand: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var showBrandsTab by remember { mutableStateOf(false) }
  var catName by remember { mutableStateOf("") }
  var catCode by remember { mutableStateOf("") }
  var catDesc by remember { mutableStateOf("") }
  var brandName by remember { mutableStateOf("") }
  var brandCode by remember { mutableStateOf("") }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Categories & Brands", fontWeight = FontWeight.Bold) },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(
            selected = !showBrandsTab,
            onClick = { showBrandsTab = false },
            label = { Text("Categories (${categories.size})") },
          )
          FilterChip(
            selected = showBrandsTab,
            onClick = { showBrandsTab = true },
            label = { Text("Brands (${brands.size})") },
          )
        }

        if (!showBrandsTab) {
          OutlinedTextField(
            value = catName,
            onValueChange = { catName = it },
            label = { Text("Category Name *") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("category_name_input"),
          )
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = catCode,
              onValueChange = { catCode = it.uppercase() },
              label = { Text("Code (e.g. BEV) *") },
              singleLine = true,
              modifier = Modifier.weight(1f).testTag("category_code_input"),
            )
            OutlinedTextField(
              value = catDesc,
              onValueChange = { catDesc = it },
              label = { Text("Description") },
              singleLine = true,
              modifier = Modifier.weight(1.4f),
            )
          }
          Button(
            onClick = {
              onSaveCategory(null, catName, catCode, catDesc)
              catName = ""
              catCode = ""
              catDesc = ""
            },
            enabled = !isBusy && catName.isNotBlank() && catCode.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("save_category_button"),
          ) {
            Text("Add Category")
          }
          HorizontalDivider()
          LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(categories, key = { it.id }) { cat ->
              Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth(),
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Column(modifier = Modifier.weight(1f)) {
                    Text("${cat.name} (${cat.code})", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    if (cat.description.isNotBlank()) {
                      Text(cat.description, style = MaterialTheme.typography.bodySmall)
                    }
                  }
                  IconButton(
                    onClick = { onDeleteCategory(cat.id) },
                    enabled = !isBusy,
                    modifier = Modifier.size(48.dp),
                  ) {
                    Icon(Icons.Filled.Delete, contentDescription = "Delete category ${cat.name}")
                  }
                }
              }
            }
          }
        } else {
          OutlinedTextField(
            value = brandName,
            onValueChange = { brandName = it },
            label = { Text("Brand Name *") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("brand_name_input"),
          )
          OutlinedTextField(
            value = brandCode,
            onValueChange = { brandCode = it.uppercase() },
            label = { Text("Brand Code (e.g. ACME) *") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("brand_code_input"),
          )
          Button(
            onClick = {
              onSaveBrand(null, brandName, brandCode)
              brandName = ""
              brandCode = ""
            },
            enabled = !isBusy && brandName.isNotBlank() && brandCode.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("save_brand_button"),
          ) {
            Text("Add Brand")
          }
          HorizontalDivider()
          LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(brands, key = { it.id }) { brand ->
              Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth(),
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Text(
                    text = "${brand.name} (${brand.code})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                  )
                  IconButton(
                    onClick = { onDeleteBrand(brand.id) },
                    enabled = !isBusy,
                    modifier = Modifier.size(48.dp),
                  ) {
                    Icon(Icons.Filled.Delete, contentDescription = "Delete brand ${brand.name}")
                  }
                }
              }
            }
          }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
        Text("Done")
      }
    },
  )
}

@Composable
fun PriceHistoryAndStockDialog(
  product: Product,
  priceHistory: List<PriceHistoryEntry>,
  canManageCatalog: Boolean,
  isBusy: Boolean,
  onInitializeStock: (quantity: Int, reorderPoint: Int, location: String, note: String) -> Unit,
  onDismiss: () -> Unit,
) {
  var showStockTab by remember { mutableStateOf(false) }
  var qtyText by remember(product.id) { mutableStateOf(product.currentStockQty.toString()) }
  var reorderText by remember(product.id) { mutableStateOf(product.reorderPoint.toString()) }
  var location by remember(product.id) { mutableStateOf(product.stockLocation) }
  var note by remember(product.id) { mutableStateOf("Physical count stock initialization") }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("${product.name} (${product.sku})", fontWeight = FontWeight.Bold) },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(
            selected = !showStockTab,
            onClick = { showStockTab = false },
            label = { Text("Price History (${priceHistory.size})") },
          )
          if (canManageCatalog) {
            FilterChip(
              selected = showStockTab,
              onClick = { showStockTab = true },
              label = { Text("Initialize Stock") },
            )
          }
        }

        if (!showStockTab) {
          if (priceHistory.isEmpty()) {
            Text(
              text = "No price history entries recorded yet.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              items(priceHistory, key = { it.id }) { entry ->
                Surface(
                  color = MaterialTheme.colorScheme.surfaceVariant,
                  shape = MaterialTheme.shapes.small,
                  modifier = Modifier.fillMaxWidth(),
                ) {
                  Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                      text = "Price: ${PriceFormatter.formatMinorUnits(entry.previousPriceCents, entry.currencyCode)} → ${PriceFormatter.formatMinorUnits(entry.newPriceCents, entry.currencyCode)}",
                      style = MaterialTheme.typography.labelLarge,
                      fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                      text = "Cost: ${PriceFormatter.formatMinorUnits(entry.previousCostCents, entry.currencyCode)} → ${PriceFormatter.formatMinorUnits(entry.newCostCents, entry.currencyCode)}",
                      style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                      text = "${entry.reason} • ${entry.changedByEmail}",
                      style = MaterialTheme.typography.bodySmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
              }
            }
          }
        } else {
          Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            OutlinedTextField(
              value = qtyText,
              onValueChange = { qtyText = it.filter { ch -> ch.isDigit() } },
              label = { Text("Stock Quantity *") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("stock_init_qty_input"),
            )
            OutlinedTextField(
              value = reorderText,
              onValueChange = { reorderText = it.filter { ch -> ch.isDigit() } },
              label = { Text("Reorder Point") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("stock_init_reorder_input"),
            )
            OutlinedTextField(
              value = location,
              onValueChange = { location = it },
              label = { Text("Bin / Shelf Location") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("stock_init_location_input"),
            )
            OutlinedTextField(
              value = note,
              onValueChange = { note = it },
              label = { Text("Initialization Note") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("stock_init_note_input"),
            )
            Button(
              onClick = {
                onInitializeStock(
                  qtyText.toIntOrNull() ?: 0,
                  reorderText.toIntOrNull() ?: 0,
                  location,
                  note,
                )
              },
              enabled = !isBusy,
              modifier = Modifier.fillMaxWidth().height(48.dp).testTag("submit_stock_init_button"),
            ) {
              Text("Initialize Stock")
            }
          }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
        Text("Close")
      }
    },
  )
}

@Composable
fun BarcodeLabelPrintDialog(
  store: Store,
  product: Product,
  platformActions: CatalogPlatformActions,
  onDismiss: () -> Unit,
  onStatusMessage: (String) -> Unit,
) {
  val scope = rememberCoroutineScope()
  var copies by remember { mutableIntStateOf(1) }
  val labelSpec = BarcodeLabelSpec(
    storeName = store.name,
    productName = product.name,
    sku = product.sku,
    barcode = product.barcode,
    barcodeFormat = product.barcodeFormat,
    priceFormatted = PriceFormatter.formatMinorUnits(product.unitPriceCents, product.currencyCode),
    copies = copies,
  )

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Barcode Label Preview", fontWeight = FontWeight.Bold) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RetailBarcodeLabelCard(label = labelSpec)
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text("Label Copies", style = MaterialTheme.typography.labelLarge)
          Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
              onClick = { if (copies > 1) copies-- },
              modifier = Modifier.size(48.dp),
            ) {
              Icon(Icons.Filled.Remove, contentDescription = "Decrease copies")
            }
            Text(
              text = copies.toString(),
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
              modifier = Modifier.padding(horizontal = 8.dp),
            )
            IconButton(
              onClick = { if (copies < 100) copies++ },
              modifier = Modifier.size(48.dp),
            ) {
              Icon(Icons.Filled.Add, contentDescription = "Increase copies")
            }
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          scope.launch {
            when (val res = platformActions.printBarcodeLabel(labelSpec)) {
              is AppResult.Success -> onStatusMessage("Sent $copies label(s) for ${product.sku} to printer.")
              is AppResult.Failure -> onStatusMessage(res.error.message)
            }
          }
        },
        enabled = platformActions.supportsLabelPrinting,
        modifier = Modifier.height(48.dp).testTag("print_barcode_label_button"),
      ) {
        Icon(Icons.Filled.Print, contentDescription = "Print barcode label", modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Print Label")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
        Text("Close")
      }
    },
  )
}

@Composable
fun CsvCatalogDialog(
  store: Store,
  csvExportText: String,
  lastImportSummary: CsvImportSummary?,
  platformActions: CatalogPlatformActions,
  isBusy: Boolean,
  onImportCsv: (String) -> Unit,
  onStatusMessage: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val scope = rememberCoroutineScope()
  var importText by remember { mutableStateOf("") }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("CSV Import & Export", fontWeight = FontWeight.Bold) },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 480.dp)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        OutlinedButton(
          onClick = {
            scope.launch {
              val fileName = "${store.code.lowercase()}_catalog.csv"
              when (val res = platformActions.exportCsvFile(fileName, csvExportText)) {
                is AppResult.Success -> {
                  val path = res.value
                  onStatusMessage(if (path != null) "Catalog exported to $path" else "Catalog CSV prepared.")
                }
                is AppResult.Failure -> onStatusMessage(res.error.message)
              }
            }
          },
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag("export_csv_button"),
        ) {
          Icon(Icons.Filled.Download, contentDescription = "Export CSV", modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(8.dp))
          Text("Export Catalog CSV")
        }

        HorizontalDivider()

        OutlinedButton(
          onClick = {
            scope.launch {
              when (val res = platformActions.importCsvFile()) {
                is AppResult.Success -> {
                  val text = res.value
                  if (!text.isNullOrBlank()) {
                    importText = text
                  }
                }
                is AppResult.Failure -> onStatusMessage(res.error.message)
              }
            }
          },
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag("pick_csv_file_button"),
        ) {
          Icon(Icons.Filled.UploadFile, contentDescription = "Choose CSV file", modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(8.dp))
          Text("Load CSV File")
        }

        OutlinedTextField(
          value = importText,
          onValueChange = { importText = it },
          label = { Text("CSV Content (sku,name,category,brand,barcode,barcode_format,unit_price,cost_price,...)") },
          minLines = 4,
          maxLines = 6,
          modifier = Modifier.fillMaxWidth().testTag("import_csv_text_input"),
        )

        if (lastImportSummary != null) {
          Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text(
                text = "Created: ${lastImportSummary.createdCount}, Updated: ${lastImportSummary.updatedCount}, Skipped: ${lastImportSummary.skippedCount}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
              )
              lastImportSummary.errors.take(5).forEach { err ->
                Text(
                  text = "Row ${err.rowNumber} (${err.identifier}): ${err.reason}",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.error,
                )
              }
            }
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = { onImportCsv(importText) },
        enabled = !isBusy && importText.isNotBlank(),
        modifier = Modifier.height(48.dp).testTag("run_csv_import_button"),
      ) {
        Text("Import Rows")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
        Text("Close")
      }
    },
  )
}
