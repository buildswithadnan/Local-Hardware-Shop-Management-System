package com.thsms.shared.ui.components

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.QrCodeScanner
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thsms.shared.business.BarcodeEngine
import com.thsms.shared.business.PriceFormatter
import com.thsms.shared.business.ThsmsCatalogCoordinator
import com.thsms.shared.core.AppResult
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.BarcodeFormat
import com.thsms.shared.domain.model.Brand
import com.thsms.shared.domain.model.Product
import com.thsms.shared.domain.model.ProductCategory
import com.thsms.shared.domain.model.ProductUpsertInput
import com.thsms.shared.domain.model.Store
import com.thsms.shared.ui.platform.CatalogPlatformActions
import com.thsms.shared.ui.platform.ProductImageThumbnail
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ProductEditorDialog(
  session: AuthSession,
  store: Store,
  existingProduct: Product?,
  categories: List<ProductCategory>,
  brands: List<Brand>,
  catalogCoordinator: ThsmsCatalogCoordinator,
  platformActions: CatalogPlatformActions,
  isBusy: Boolean,
  onOpenCategoryBrandManager: () -> Unit,
  onDismiss: () -> Unit,
  onSave: (ProductUpsertInput) -> Unit,
) {
  val scope = rememberCoroutineScope()
  var name by remember(existingProduct) { mutableStateOf(existingProduct?.name.orEmpty()) }
  var description by remember(existingProduct) { mutableStateOf(existingProduct?.description.orEmpty()) }
  var selectedCategoryId by remember(existingProduct) { mutableStateOf(existingProduct?.categoryId.orEmpty()) }
  var selectedBrandId by remember(existingProduct) { mutableStateOf(existingProduct?.brandId.orEmpty()) }
  var sku by remember(existingProduct) { mutableStateOf(existingProduct?.sku.orEmpty()) }
  var barcodeFormat by remember(existingProduct) { mutableStateOf(existingProduct?.barcodeFormat ?: BarcodeFormat.EAN_13) }
  var barcode by remember(existingProduct) { mutableStateOf(existingProduct?.barcode.orEmpty()) }
  var unitPriceText by remember(existingProduct) {
    mutableStateOf(
      existingProduct?.let { PriceFormatter.formatDecimalOnly(it.unitPriceCents) } ?: "",
    )
  }
  var wholesalePriceText by remember(existingProduct) {
    mutableStateOf(
      existingProduct?.takeIf { it.wholesalePriceCents > 0L }
        ?.let { PriceFormatter.formatDecimalOnly(it.wholesalePriceCents) } ?: "",
    )
  }
  var costPriceText by remember(existingProduct) {
    mutableStateOf(
      existingProduct?.let { PriceFormatter.formatDecimalOnly(it.costPriceCents) } ?: "0.00",
    )
  }
  var priceChangeReason by remember(existingProduct) {
    mutableStateOf(if (existingProduct == null) "Initial catalog price" else "Catalog price adjustment")
  }
  var initialStockText by remember(existingProduct) {
    mutableStateOf((existingProduct?.initialStockQty ?: 0).toString())
  }
  var reorderPointText by remember(existingProduct) {
    mutableStateOf((existingProduct?.reorderPoint ?: 0).toString())
  }
  var stockLocation by remember(existingProduct) { mutableStateOf(existingProduct?.stockLocation.orEmpty()) }
  var imageUrl by remember(existingProduct) { mutableStateOf(existingProduct?.imageUrl.orEmpty()) }
  var localError by remember { mutableStateOf<String?>(null) }

  var barcodeUniqueState by remember { mutableStateOf<Boolean?>(null) }
  var checkingBarcode by remember { mutableStateOf(false) }

  LaunchedEffect(barcode, barcodeFormat) {
    val clean = BarcodeEngine.normalizeBarcode(barcode, barcodeFormat)
    if (clean.isBlank()) {
      barcodeUniqueState = null
      checkingBarcode = false
      return@LaunchedEffect
    }
    checkingBarcode = true
    delay(250)
    barcodeUniqueState = when (
      val res = catalogCoordinator.checkBarcodeUnique(
        session = session,
        store = store,
        barcode = clean,
        excludingProductId = existingProduct?.id,
      )
    ) {
      is AppResult.Success -> res.value
      is AppResult.Failure -> null
    }
    checkingBarcode = false
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        text = if (existingProduct == null) "New Product" else "Edit ${existingProduct.name}",
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
      )
    },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 520.dp)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        if (localError != null) {
          Surface(
            color = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
            shape = MaterialTheme.shapes.small,
          ) {
            Text(
              text = localError.orEmpty(),
              style = MaterialTheme.typography.bodySmall,
              modifier = Modifier.padding(10.dp),
            )
          }
        }

        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          ProductImageThumbnail(
            imageUrl = imageUrl.ifBlank { null },
            contentDescription = name.ifBlank { "Product image preview" },
            modifier = Modifier.size(64.dp),
          )
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
              value = imageUrl,
              onValueChange = { imageUrl = it },
              label = { Text("Image URL (optional)") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("product_image_url_input"),
            )
            OutlinedButton(
              onClick = {
                scope.launch {
                  when (val res = platformActions.pickProductImage()) {
                    is AppResult.Success -> if (!res.value.isNullOrBlank()) imageUrl = res.value!!
                    is AppResult.Failure -> localError = res.error.message
                  }
                }
              },
              modifier = Modifier.height(48.dp).testTag("pick_product_image_button"),
            ) {
              Icon(Icons.Filled.PhotoLibrary, contentDescription = "Pick image", modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Choose Image")
            }
          }
        }

        OutlinedTextField(
          value = name,
          onValueChange = {
            name = it
            localError = null
          },
          label = { Text("Product Name *") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("product_name_input"),
        )

        OutlinedTextField(
          value = description,
          onValueChange = { description = it },
          label = { Text("Description") },
          maxLines = 2,
          modifier = Modifier.fillMaxWidth().testTag("product_description_input"),
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Category", style = MaterialTheme.typography.labelLarge)
          TextButton(onClick = onOpenCategoryBrandManager) {
            Text("Manage Categories & Brands")
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilterChip(
            selected = selectedCategoryId.isBlank(),
            onClick = { selectedCategoryId = "" },
            label = { Text("None") },
          )
          categories.forEach { cat ->
            FilterChip(
              selected = selectedCategoryId == cat.id,
              onClick = { selectedCategoryId = cat.id },
              label = { Text(cat.name) },
            )
          }
        }

        Text("Brand", style = MaterialTheme.typography.labelLarge)
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilterChip(
            selected = selectedBrandId.isBlank(),
            onClick = { selectedBrandId = "" },
            label = { Text("None") },
          )
          brands.forEach { brand ->
            FilterChip(
              selected = selectedBrandId == brand.id,
              onClick = { selectedBrandId = brand.id },
              label = { Text(brand.name) },
            )
          }
        }

        HorizontalDivider()

        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          OutlinedTextField(
            value = sku,
            onValueChange = { sku = it.uppercase() },
            label = { Text("SKU *") },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("product_sku_input"),
          )
          OutlinedButton(
            onClick = {
              scope.launch {
                sku = catalogCoordinator.generateNextSku(
                  session = session,
                  store = store,
                  categoryId = selectedCategoryId.ifBlank { null },
                  brandId = selectedBrandId.ifBlank { null },
                  productName = name.ifBlank { "ITEM" },
                )
              }
            },
            modifier = Modifier.height(48.dp).testTag("generate_sku_button"),
          ) {
            Icon(Icons.Filled.AutoAwesome, contentDescription = "Generate SKU", modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Auto")
          }
        }

        Text("Barcode Format & Value", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          BarcodeFormat.entries.forEach { fmt ->
            FilterChip(
              selected = barcodeFormat == fmt,
              onClick = { barcodeFormat = fmt },
              label = { Text(fmt.displayName) },
              modifier = Modifier.testTag("barcode_format_${fmt.wireName.lowercase()}"),
            )
          }
        }

        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          OutlinedTextField(
            value = barcode,
            onValueChange = { barcode = it },
            label = { Text("Barcode *") },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("product_barcode_input"),
          )
          OutlinedButton(
            onClick = {
              barcode = catalogCoordinator.generateNextBarcode(store, sku.ifBlank { name }, barcodeFormat)
            },
            modifier = Modifier.height(48.dp).testTag("generate_barcode_button"),
          ) {
            Text("Generate")
          }
          if (platformActions.supportsCameraScanner) {
            IconButton(
              onClick = {
                platformActions.openCameraBarcodeScanner { scanned ->
                  barcode = scanned
                  barcodeFormat = BarcodeEngine.autoDetectFormat(scanned)
                }
              },
              modifier = Modifier.size(48.dp).testTag("product_scan_barcode_button"),
            ) {
              Icon(Icons.Filled.QrCodeScanner, contentDescription = "Scan barcode")
            }
          }
        }

        if (barcode.isNotBlank()) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            when {
              checkingBarcode -> Text("Checking barcode uniqueness...", style = MaterialTheme.typography.bodySmall)
              barcodeUniqueState == false -> {
                Icon(Icons.Filled.ErrorOutline, contentDescription = "Duplicate barcode", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                Text("Duplicate barcode exists in this store.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
              }
              barcodeUniqueState == true -> {
                Icon(Icons.Filled.CheckCircle, contentDescription = "Unique barcode", tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(16.dp))
                Text("Barcode is unique in store.", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
              }
            }
          }
          BarcodeCanvasPreview(value = BarcodeEngine.normalizeBarcode(barcode, barcodeFormat), format = barcodeFormat)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          OutlinedTextField(
            value = unitPriceText,
            onValueChange = { unitPriceText = it },
            label = { Text("Retail (${store.currencyCode}) *") },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("product_unit_price_input"),
          )
          OutlinedTextField(
            value = wholesalePriceText,
            onValueChange = { wholesalePriceText = it },
            label = { Text("Wholesale (${store.currencyCode})") },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("product_wholesale_price_input"),
          )
          OutlinedTextField(
            value = costPriceText,
            onValueChange = { costPriceText = it },
            label = { Text("Cost (${store.currencyCode})") },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("product_cost_price_input"),
          )
        }

        OutlinedTextField(
          value = priceChangeReason,
          onValueChange = { priceChangeReason = it },
          label = { Text("Price Reason / Audit Note") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("product_price_reason_input"),
        )

        if (existingProduct == null) {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
              value = initialStockText,
              onValueChange = { initialStockText = it.filter { ch -> ch.isDigit() } },
              label = { Text("Initial Stock") },
              singleLine = true,
              modifier = Modifier.weight(1f).testTag("product_initial_stock_input"),
            )
            OutlinedTextField(
              value = reorderPointText,
              onValueChange = { reorderPointText = it.filter { ch -> ch.isDigit() } },
              label = { Text("Reorder Point") },
              singleLine = true,
              modifier = Modifier.weight(1f).testTag("product_reorder_point_input"),
            )
          }
          OutlinedTextField(
            value = stockLocation,
            onValueChange = { stockLocation = it },
            label = { Text("Shelf / Bin Location") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("product_stock_location_input"),
          )
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val unitCents = PriceFormatter.parseToMinorUnits(unitPriceText)
          val wholesaleCents = PriceFormatter.parseToMinorUnits(wholesalePriceText.ifBlank { "0" })
          val costCents = PriceFormatter.parseToMinorUnits(costPriceText.ifBlank { "0" })
          if (unitCents == null || wholesaleCents == null || costCents == null) {
            localError = "Enter valid non-negative decimal prices (e.g. 19.99)."
            return@Button
          }
          if (barcodeUniqueState == false) {
            localError = "This barcode is already assigned to another product."
            return@Button
          }
          val cat = categories.firstOrNull { it.id == selectedCategoryId }
          val brand = brands.firstOrNull { it.id == selectedBrandId }
          onSave(
            ProductUpsertInput(
              existingProductId = existingProduct?.id,
              sku = sku,
              name = name,
              description = description,
              categoryId = cat?.id.orEmpty(),
              categoryName = cat?.name.orEmpty(),
              brandId = brand?.id.orEmpty(),
              brandName = brand?.name.orEmpty(),
              barcode = barcode,
              barcodeFormat = barcodeFormat,
              unitPriceCents = unitCents,
              wholesalePriceCents = wholesaleCents,
              costPriceCents = costCents,
              currencyCode = store.currencyCode,
              imageUrl = imageUrl.ifBlank { null },
              initialStockQty = initialStockText.toIntOrNull() ?: 0,
              reorderPoint = reorderPointText.toIntOrNull() ?: 0,
              stockLocation = stockLocation,
              priceChangeReason = priceChangeReason.ifBlank { "Catalog update" },
            ),
          )
        },
        enabled = !isBusy,
        modifier = Modifier.height(48.dp).testTag("save_product_button"),
      ) {
        Text(if (existingProduct == null) "Create Product" else "Save Changes")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
        Text("Cancel")
      }
    },
  )
}
