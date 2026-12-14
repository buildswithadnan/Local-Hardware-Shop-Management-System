package com.thsms.shared.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.ImportExport
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.thsms.shared.business.KeyboardWedgeScannerDetector
import com.thsms.shared.business.PriceFormatter
import com.thsms.shared.business.ThsmsCatalogCoordinator
import com.thsms.shared.business.ThsmsCatalogState
import com.thsms.shared.core.currentEpochMillis
import com.thsms.shared.domain.model.BarcodeLabelSpec
import com.thsms.shared.domain.model.Product
import com.thsms.shared.domain.model.SessionState
import com.thsms.shared.ui.components.BarcodeLabelPrintDialog
import com.thsms.shared.ui.components.CategoryBrandManagerDialog
import com.thsms.shared.ui.components.CsvCatalogDialog
import com.thsms.shared.ui.components.PriceHistoryAndStockDialog
import com.thsms.shared.ui.components.ProductEditorDialog
import com.thsms.shared.ui.components.RetailBarcodeLabelCard
import com.thsms.shared.ui.components.StatusBanner
import com.thsms.shared.ui.platform.CatalogPlatformActions
import com.thsms.shared.ui.platform.ProductImageThumbnail

@Composable
fun CatalogScreen(
  authState: SessionState.Authenticated,
  catalogCoordinator: ThsmsCatalogCoordinator,
  platformActions: CatalogPlatformActions,
  modifier: Modifier = Modifier,
) {
  val catalogState by catalogCoordinator.state.collectAsState()
  val session = authState.session
  val store = authState.activeStore
  val canManageCatalog = authState.capabilities.canManageCatalog
  val wedgeDetector = remember { KeyboardWedgeScannerDetector() }

  var showEditorForProduct by remember { mutableStateOf<Pair<Boolean, Product?>>(false to null) }
  var showCategoryBrandDialog by remember { mutableStateOf(false) }
  var showHistoryStockProduct by remember { mutableStateOf<Product?>(null) }
  var showLabelProduct by remember { mutableStateOf<Product?>(null) }
  var showCsvDialog by remember { mutableStateOf(false) }
  var localBannerInfo by remember { mutableStateOf<String?>(null) }

  Column(
    modifier = modifier
      .fillMaxSize()
      .onPreviewKeyEvent { keyEvent ->
        if (keyEvent.type == KeyEventType.KeyDown) {
          val now = currentEpochMillis()
          when {
            keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter || keyEvent.key == Key.Tab -> {
              val scanned = wedgeDetector.onTerminator(now)
              if (scanned != null) {
                catalogCoordinator.handleScannedBarcodeLookup(session, store, scanned)
                true
              } else {
                false
              }
            }
            keyEvent.utf16CodePoint in 32..126 -> {
              wedgeDetector.onCharacter(keyEvent.utf16CodePoint.toChar(), now)
              false
            }
            else -> false
          }
        } else {
          false
        }
      },
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    StatusBanner(
      error = catalogState.bannerError,
      info = localBannerInfo ?: catalogState.bannerInfo,
      onDismiss = {
        localBannerInfo = null
        catalogCoordinator.clearBanners()
      },
    )

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      OutlinedTextField(
        value = catalogState.searchQuery,
        onValueChange = catalogCoordinator::updateSearchQuery,
        label = { Text("Search product, SKU, or scan barcode") },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "Search catalog") },
        trailingIcon = {
          if (platformActions.supportsCameraScanner) {
            IconButton(
              onClick = {
                platformActions.openCameraBarcodeScanner { scanned ->
                  catalogCoordinator.handleScannedBarcodeLookup(session, store, scanned)
                }
              },
              modifier = Modifier.size(48.dp).testTag("catalog_camera_scan_button"),
            ) {
              Icon(Icons.Filled.QrCodeScanner, contentDescription = "Scan barcode with camera")
            }
          }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(
          onSearch = {
            if (catalogState.searchQuery.isNotBlank()) {
              catalogCoordinator.handleScannedBarcodeLookup(session, store, catalogState.searchQuery)
            }
          },
        ),
        modifier = Modifier.weight(1f).testTag("catalog_search_input"),
      )

      IconButton(
        onClick = { catalogCoordinator.syncCatalog(session, store) },
        enabled = !catalogState.isBusy,
        modifier = Modifier.size(48.dp).testTag("catalog_refresh_button"),
      ) {
        Icon(Icons.Filled.Refresh, contentDescription = "Refresh catalog")
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (canManageCatalog) {
        Button(
          onClick = { showEditorForProduct = true to null },
          enabled = !catalogState.isBusy,
          modifier = Modifier.height(48.dp).testTag("add_product_button"),
        ) {
          Icon(Icons.Filled.Add, contentDescription = "Add product", modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("New Product")
        }
        OutlinedButton(
          onClick = { showCategoryBrandDialog = true },
          enabled = !catalogState.isBusy,
          modifier = Modifier.height(48.dp).testTag("manage_categories_brands_button"),
        ) {
          Icon(Icons.Filled.Category, contentDescription = "Categories and brands", modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Categories & Brands")
        }
        OutlinedButton(
          onClick = { showCsvDialog = true },
          enabled = !catalogState.isBusy,
          modifier = Modifier.height(48.dp).testTag("open_csv_dialog_button"),
        ) {
          Icon(Icons.Filled.ImportExport, contentDescription = "CSV Import Export", modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("CSV")
        }
      }
    }

    if (catalogState.categories.isNotEmpty() || catalogState.brands.isNotEmpty()) {
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        FilterChip(
          selected = catalogState.selectedCategoryId == null && catalogState.selectedBrandId == null,
          onClick = {
            catalogCoordinator.selectCategoryFilter(null)
            catalogCoordinator.selectBrandFilter(null)
          },
          label = { Text("All (${catalogState.products.size})") },
        )
        catalogState.categories.forEach { cat ->
          FilterChip(
            selected = catalogState.selectedCategoryId == cat.id,
            onClick = {
              catalogCoordinator.selectCategoryFilter(if (catalogState.selectedCategoryId == cat.id) null else cat.id)
            },
            label = { Text(cat.name) },
          )
        }
        catalogState.brands.forEach { brand ->
          FilterChip(
            selected = catalogState.selectedBrandId == brand.id,
            onClick = {
              catalogCoordinator.selectBrandFilter(if (catalogState.selectedBrandId == brand.id) null else brand.id)
            },
            label = { Text(brand.name) },
          )
        }
      }
    }

    BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
      val showTwoPane = maxWidth >= 820.dp && catalogState.selectedProduct != null

      Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        LazyColumn(
          verticalArrangement = Arrangement.spacedBy(10.dp),
          modifier = Modifier.weight(if (showTwoPane) 1.25f else 1f).fillMaxHeight(),
        ) {
          if (catalogState.filteredProducts.isEmpty()) {
            item {
              Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth().testTag("empty_catalog_card"),
              ) {
                Column(
                  modifier = Modifier.padding(24.dp),
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Icon(
                    imageVector = Icons.Filled.Inventory2,
                    contentDescription = "Empty catalog",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(36.dp),
                  )
                  Text(
                    text = if (catalogState.products.isEmpty()) {
                      "Your store catalog is empty"
                    } else {
                      "No matching products"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                  )
                  Text(
                    text = if (catalogState.products.isEmpty()) {
                      "Add your first product, scan a barcode, or import a CSV file."
                    } else {
                      "Try clearing your search or category filter."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  if (canManageCatalog && catalogState.products.isEmpty()) {
                    Button(
                      onClick = { showEditorForProduct = true to null },
                      modifier = Modifier.height(48.dp),
                    ) {
                      Text("Add First Product")
                    }
                  }
                }
              }
            }
          } else {
            items(catalogState.filteredProducts, key = { it.id }) { product ->
              ProductCatalogCard(
                product = product,
                isHighlighted = catalogState.highlightedProductId == product.id,
                canManageCatalog = canManageCatalog,
                onSelect = { catalogCoordinator.selectProductForDetails(session, store, product) },
                onPreviewLabel = { showLabelProduct = product },
                onHistoryStock = {
                  catalogCoordinator.loadPriceHistory(session, store, product.id)
                  showHistoryStockProduct = product
                },
                onEdit = { showEditorForProduct = true to product },
                onDelete = { catalogCoordinator.deleteProduct(session, store, product) },
              )
            }
          }
        }

        if (showTwoPane && catalogState.selectedProduct != null) {
          ProductDetailSidePane(
            storeName = store.name,
            product = catalogState.selectedProduct!!,
            catalogState = catalogState,
            canManageCatalog = canManageCatalog,
            supportsLabelPrinting = platformActions.supportsLabelPrinting,
            onEdit = { showEditorForProduct = true to catalogState.selectedProduct },
            onHistoryStock = {
              catalogCoordinator.loadPriceHistory(session, store, catalogState.selectedProduct!!.id)
              showHistoryStockProduct = catalogState.selectedProduct
            },
            onOpenLabelDialog = { showLabelProduct = catalogState.selectedProduct },
            modifier = Modifier.weight(1f).fillMaxHeight(),
          )
        }
      }
    }
  }

  if (showEditorForProduct.first) {
    ProductEditorDialog(
      session = session,
      store = store,
      existingProduct = showEditorForProduct.second,
      categories = catalogState.categories,
      brands = catalogState.brands,
      catalogCoordinator = catalogCoordinator,
      platformActions = platformActions,
      isBusy = catalogState.isBusy,
      onOpenCategoryBrandManager = { showCategoryBrandDialog = true },
      onDismiss = { showEditorForProduct = false to null },
      onSave = { input ->
        catalogCoordinator.saveProduct(session, store, input) {
          showEditorForProduct = false to null
        }
      },
    )
  }

  if (showCategoryBrandDialog) {
    CategoryBrandManagerDialog(
      categories = catalogState.categories,
      brands = catalogState.brands,
      isBusy = catalogState.isBusy,
      onSaveCategory = { id, name, code, desc ->
        catalogCoordinator.upsertCategory(session, store, id, name, code, desc)
      },
      onDeleteCategory = { id -> catalogCoordinator.deleteCategory(session, store, id) },
      onSaveBrand = { id, name, code ->
        catalogCoordinator.upsertBrand(session, store, id, name, code)
      },
      onDeleteBrand = { id -> catalogCoordinator.deleteBrand(session, store, id) },
      onDismiss = { showCategoryBrandDialog = false },
    )
  }

  showHistoryStockProduct?.let { product ->
    val currentProduct = catalogState.products.firstOrNull { it.id == product.id } ?: product
    PriceHistoryAndStockDialog(
      product = currentProduct,
      priceHistory = catalogState.selectedPriceHistory,
      canManageCatalog = canManageCatalog,
      isBusy = catalogState.isBusy,
      onInitializeStock = { qty, reorder, location, note ->
        catalogCoordinator.initializeProductStock(session, store, currentProduct, qty, reorder, location, note)
      },
      onDismiss = { showHistoryStockProduct = null },
    )
  }

  showLabelProduct?.let { product ->
    BarcodeLabelPrintDialog(
      store = store,
      product = product,
      platformActions = platformActions,
      onDismiss = { showLabelProduct = null },
      onStatusMessage = { localBannerInfo = it },
    )
  }

  if (showCsvDialog) {
    CsvCatalogDialog(
      store = store,
      csvExportText = catalogCoordinator.exportCsv(),
      lastImportSummary = catalogState.lastImportSummary,
      platformActions = platformActions,
      isBusy = catalogState.isBusy,
      onImportCsv = { csv -> catalogCoordinator.importCsv(session, store, csv) },
      onStatusMessage = { localBannerInfo = it },
      onDismiss = { showCsvDialog = false },
    )
  }
}

@Composable
private fun ProductCatalogCard(
  product: Product,
  isHighlighted: Boolean,
  canManageCatalog: Boolean,
  onSelect: () -> Unit,
  onPreviewLabel: () -> Unit,
  onHistoryStock: () -> Unit,
  onEdit: () -> Unit,
  onDelete: () -> Unit,
) {
  Card(
    onClick = onSelect,
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    border = if (isHighlighted) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
    modifier = Modifier.fillMaxWidth().testTag("product_card_${product.sku}"),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ProductImageThumbnail(
          imageUrl = product.imageUrl,
          contentDescription = product.name,
          modifier = Modifier.size(52.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = product.name,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "SKU: ${product.sku} • ${product.barcodeFormat.displayName}: ${product.barcode}",
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          val metaParts = listOfNotNull(
            product.categoryName.takeIf { it.isNotBlank() },
            product.brandName.takeIf { it.isNotBlank() },
          ).joinToString(" • ")
          if (metaParts.isNotBlank()) {
            Text(
              text = metaParts,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.secondary,
            )
          }
        }
        Column(horizontalAlignment = Alignment.End) {
          Text(
            text = PriceFormatter.formatMinorUnits(product.unitPriceCents, product.currencyCode),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
          )
          if (product.wholesalePriceCents > 0L) {
            Text(
              text = "W: ${PriceFormatter.formatMinorUnits(product.wholesalePriceCents, product.currencyCode)}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.secondary,
            )
          }
          val lowStock = product.stockInitialized && product.currentStockQty <= product.reorderPoint
          Surface(
            color = if (lowStock) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (lowStock) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            shape = MaterialTheme.shapes.extraSmall,
          ) {
            Text(
              text = if (product.stockInitialized) "Qty: ${product.currentStockQty}" else "Stock Unset",
              style = MaterialTheme.typography.labelSmall,
              modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(onClick = onPreviewLabel, modifier = Modifier.size(48.dp).testTag("label_btn_${product.sku}")) {
          Icon(Icons.Filled.QrCode2, contentDescription = "Preview barcode label for ${product.name}")
        }
        IconButton(onClick = onHistoryStock, modifier = Modifier.size(48.dp).testTag("history_btn_${product.sku}")) {
          Icon(Icons.Filled.History, contentDescription = "Price history and stock for ${product.name}")
        }
        if (canManageCatalog) {
          IconButton(onClick = onEdit, modifier = Modifier.size(48.dp).testTag("edit_btn_${product.sku}")) {
            Icon(Icons.Filled.Edit, contentDescription = "Edit ${product.name}")
          }
          IconButton(onClick = onDelete, modifier = Modifier.size(48.dp).testTag("delete_btn_${product.sku}")) {
            Icon(Icons.Filled.Delete, contentDescription = "Delete ${product.name}")
          }
        }
      }
    }
  }
}

@Composable
private fun ProductDetailSidePane(
  storeName: String,
  product: Product,
  catalogState: ThsmsCatalogState,
  canManageCatalog: Boolean,
  supportsLabelPrinting: Boolean,
  onEdit: () -> Unit,
  onHistoryStock: () -> Unit,
  onOpenLabelDialog: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    modifier = modifier,
  ) {
    Column(
      modifier = Modifier.padding(16.dp).verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ProductImageThumbnail(
          imageUrl = product.imageUrl,
          contentDescription = product.name,
          modifier = Modifier.size(64.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
          Text(product.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          val wholesalePart = if (product.wholesalePriceCents > 0L) {
            " • Wholesale: ${PriceFormatter.formatMinorUnits(product.wholesalePriceCents, product.currencyCode)}"
          } else {
            ""
          }
          Text(
            text = "Cost: ${PriceFormatter.formatMinorUnits(product.costPriceCents, product.currencyCode)}$wholesalePart • Stock: ${product.currentStockQty}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      if (product.description.isNotBlank()) {
        Text(product.description, style = MaterialTheme.typography.bodySmall)
      }

      RetailBarcodeLabelCard(
        label = BarcodeLabelSpec(
          storeName = storeName,
          productName = product.name,
          sku = product.sku,
          barcode = product.barcode,
          barcodeFormat = product.barcodeFormat,
          priceFormatted = PriceFormatter.formatMinorUnits(product.unitPriceCents, product.currencyCode),
        ),
      )

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = onHistoryStock, modifier = Modifier.weight(1f).height(48.dp)) {
          Icon(Icons.Filled.History, contentDescription = "Price history", modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("History (${catalogState.selectedPriceHistory.size})")
        }
        Button(
          onClick = onOpenLabelDialog,
          enabled = supportsLabelPrinting,
          modifier = Modifier.weight(1f).height(48.dp),
        ) {
          Icon(Icons.Filled.Print, contentDescription = "Print label", modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Print Label")
        }
      }
      if (canManageCatalog) {
        HorizontalDivider()
        OutlinedButton(onClick = onEdit, modifier = Modifier.fillMaxWidth().height(48.dp)) {
          Icon(Icons.Filled.Edit, contentDescription = "Edit product", modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text("Edit Product & Stock")
        }
      }
    }
  }
}
