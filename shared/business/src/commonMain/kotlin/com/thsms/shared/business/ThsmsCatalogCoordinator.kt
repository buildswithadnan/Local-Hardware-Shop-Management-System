package com.thsms.shared.business

import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.core.AppResult
import com.thsms.shared.domain.gateway.CatalogRepository
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.BarcodeFormat
import com.thsms.shared.domain.model.Brand
import com.thsms.shared.domain.model.CsvImportSummary
import com.thsms.shared.domain.model.PriceHistoryEntry
import com.thsms.shared.domain.model.Product
import com.thsms.shared.domain.model.ProductCategory
import com.thsms.shared.domain.model.ProductUpsertInput
import com.thsms.shared.domain.model.StockInitializationRecord
import com.thsms.shared.domain.model.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ThsmsCatalogState(
  val activeStoreId: String? = null,
  val products: List<Product> = emptyList(),
  val filteredProducts: List<Product> = emptyList(),
  val categories: List<ProductCategory> = emptyList(),
  val brands: List<Brand> = emptyList(),
  val stockInitializations: List<StockInitializationRecord> = emptyList(),
  val selectedProduct: Product? = null,
  val selectedPriceHistory: List<PriceHistoryEntry> = emptyList(),
  val searchQuery: String = "",
  val selectedCategoryId: String? = null,
  val selectedBrandId: String? = null,
  val highlightedProductId: String? = null,
  val lastScannedBarcode: String? = null,
  val isBusy: Boolean = false,
  val bannerError: String? = null,
  val bannerInfo: String? = null,
  val lastImportSummary: CsvImportSummary? = null,
)

class ThsmsCatalogCoordinator(
  private val catalogRepository: CatalogRepository,
  dispatchers: AppDispatchers,
) {
  private val scope = CoroutineScope(SupervisorJob() + dispatchers.main)
  private var productsObserverJob: Job? = null
  private var categoriesObserverJob: Job? = null
  private var brandsObserverJob: Job? = null

  private val _state = MutableStateFlow(ThsmsCatalogState())
  val state: StateFlow<ThsmsCatalogState> = _state.asStateFlow()

  fun bindStore(session: AuthSession, store: Store) {
    if (_state.value.activeStoreId != store.id) {
      observeStoreData(store.id)
      _state.update {
        it.copy(
          activeStoreId = store.id,
          selectedProduct = null,
          selectedPriceHistory = emptyList(),
          highlightedProductId = null,
          bannerError = null,
          bannerInfo = null,
        )
      }
    }
    syncCatalog(session, store)
  }

  fun syncCatalog(session: AuthSession, store: Store) {
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null) }
      when (val res = catalogRepository.syncCatalog(session, store)) {
        is AppResult.Success -> {
          val snapshot = res.value
          _state.update { current ->
            val updated = current.copy(
              isBusy = false,
              categories = snapshot.categories,
              brands = snapshot.brands,
              products = snapshot.products,
              stockInitializations = snapshot.stockInitializations,
            )
            updated.copy(filteredProducts = applyFilters(updated))
          }
        }
        is AppResult.Failure -> {
          _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
        }
      }
    }
  }

  fun updateSearchQuery(query: String) {
    _state.update { current ->
      val next = current.copy(searchQuery = query, highlightedProductId = null)
      next.copy(filteredProducts = applyFilters(next))
    }
  }

  fun selectCategoryFilter(categoryId: String?) {
    _state.update { current ->
      val next = current.copy(selectedCategoryId = categoryId)
      next.copy(filteredProducts = applyFilters(next))
    }
  }

  fun selectBrandFilter(brandId: String?) {
    _state.update { current ->
      val next = current.copy(selectedBrandId = brandId)
      next.copy(filteredProducts = applyFilters(next))
    }
  }

  fun handleScannedBarcodeLookup(
    session: AuthSession,
    store: Store,
    rawBarcode: String,
  ) {
    val clean = rawBarcode.trim()
    if (clean.isEmpty()) return
    scope.launch {
      _state.update {
        it.copy(
          isBusy = true,
          lastScannedBarcode = clean,
          searchQuery = clean,
          bannerError = null,
          bannerInfo = null,
        )
      }
      when (val res = catalogRepository.lookupByBarcode(session, store.id, clean)) {
        is AppResult.Success -> {
          val found = res.value
          _state.update { current ->
            val next = current.copy(
              isBusy = false,
              selectedProduct = found ?: current.selectedProduct,
              highlightedProductId = found?.id,
              bannerInfo = if (found != null) {
                "Found ${found.name} (${found.sku}) — ${PriceFormatter.formatMinorUnits(found.unitPriceCents, found.currencyCode)}"
              } else {
                null
              },
              bannerError = if (found == null) "No product found with barcode '$clean'." else null,
            )
            next.copy(filteredProducts = applyFilters(next))
          }
          if (found != null) {
            loadPriceHistory(session, store, found.id)
          }
        }
        is AppResult.Failure -> {
          _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
        }
      }
    }
  }

  suspend fun generateNextSku(
    session: AuthSession,
    store: Store,
    categoryId: String?,
    brandId: String?,
    productName: String,
  ): String {
    val catCode = _state.value.categories.firstOrNull { it.id == categoryId }?.code
    val brandCode = _state.value.brands.firstOrNull { it.id == brandId }?.code
    return when (val res = catalogRepository.allocateSku(session, store, catCode, brandCode, productName)) {
      is AppResult.Success -> res.value
      is AppResult.Failure -> SkuGenerator.generate(
        storeCode = store.code,
        categoryCode = catCode,
        brandCode = brandCode,
        productName = productName,
        existingSkus = _state.value.products.map { it.sku }.toSet(),
      )
    }
  }

  fun generateNextBarcode(
    store: Store,
    sku: String,
    format: BarcodeFormat,
  ): String {
    val existing = _state.value.products.map { it.barcode }.toSet()
    return when (format) {
      BarcodeFormat.EAN_13 -> BarcodeEngine.generateValidEan13(
        storeSeed = store.code,
        sequenceNumber = _state.value.products.size + 1,
        existingBarcodes = existing,
      )
      BarcodeFormat.CODE_128 -> BarcodeEngine.generateCode128Value(
        storeCode = store.code,
        sku = sku,
        existingBarcodes = existing,
      )
    }
  }

  suspend fun checkBarcodeUnique(
    session: AuthSession,
    store: Store,
    barcode: String,
    excludingProductId: String?,
  ): AppResult<Boolean> =
    catalogRepository.validateBarcodeUnique(session, store.id, barcode, excludingProductId)

  fun upsertCategory(
    session: AuthSession,
    store: Store,
    categoryId: String?,
    name: String,
    code: String,
    description: String,
  ) {
    val validation = ThsmsValidators.validateCategoryInput(name, code, description)
    if (validation != null) {
      _state.update { it.copy(bannerError = validation.message) }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      when (val res = catalogRepository.upsertCategory(session, store, categoryId, name, code, description)) {
        is AppResult.Success -> {
          _state.update { it.copy(isBusy = false, bannerInfo = "Saved category '${res.value.name}'.") }
        }
        is AppResult.Failure -> {
          _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
        }
      }
    }
  }

  fun deleteCategory(session: AuthSession, store: Store, categoryId: String) {
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      when (val res = catalogRepository.deleteCategory(session, store, categoryId)) {
        is AppResult.Success -> _state.update { it.copy(isBusy = false, bannerInfo = "Category removed.") }
        is AppResult.Failure -> _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
      }
    }
  }

  fun upsertBrand(
    session: AuthSession,
    store: Store,
    brandId: String?,
    name: String,
    code: String,
  ) {
    val validation = ThsmsValidators.validateBrandInput(name, code)
    if (validation != null) {
      _state.update { it.copy(bannerError = validation.message) }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      when (val res = catalogRepository.upsertBrand(session, store, brandId, name, code)) {
        is AppResult.Success -> {
          _state.update { it.copy(isBusy = false, bannerInfo = "Saved brand '${res.value.name}'.") }
        }
        is AppResult.Failure -> {
          _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
        }
      }
    }
  }

  fun deleteBrand(session: AuthSession, store: Store, brandId: String) {
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      when (val res = catalogRepository.deleteBrand(session, store, brandId)) {
        is AppResult.Success -> _state.update { it.copy(isBusy = false, bannerInfo = "Brand removed.") }
        is AppResult.Failure -> _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
      }
    }
  }

  fun saveProduct(
    session: AuthSession,
    store: Store,
    input: ProductUpsertInput,
    onSaved: (Product) -> Unit = {},
  ) {
    val validation = ThsmsValidators.validateProductInput(input)
    if (validation != null) {
      _state.update { it.copy(bannerError = validation.message) }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      val normalized = input.copy(
        sku = input.sku.trim().uppercase(),
        barcode = BarcodeEngine.normalizeBarcode(input.barcode, input.barcodeFormat),
        currencyCode = input.currencyCode.trim().uppercase(),
      )
      when (val res = catalogRepository.upsertProduct(session, store, normalized)) {
        is AppResult.Success -> {
          _state.update {
            it.copy(
              isBusy = false,
              selectedProduct = res.value,
              highlightedProductId = res.value.id,
              bannerInfo = "Saved product '${res.value.name}' (${res.value.sku}).",
            )
          }
          loadPriceHistory(session, store, res.value.id)
          onSaved(res.value)
        }
        is AppResult.Failure -> {
          _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
        }
      }
    }
  }

  fun deleteProduct(session: AuthSession, store: Store, product: Product) {
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      when (val res = catalogRepository.deleteProduct(session, store, product)) {
        is AppResult.Success -> {
          _state.update {
            it.copy(
              isBusy = false,
              selectedProduct = if (it.selectedProduct?.id == product.id) null else it.selectedProduct,
              bannerInfo = "Deleted '${product.name}'.",
            )
          }
        }
        is AppResult.Failure -> {
          _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
        }
      }
    }
  }

  fun selectProductForDetails(session: AuthSession, store: Store, product: Product) {
    _state.update { it.copy(selectedProduct = product, highlightedProductId = product.id) }
    loadPriceHistory(session, store, product.id)
  }

  fun loadPriceHistory(session: AuthSession, store: Store, productId: String) {
    scope.launch {
      when (val res = catalogRepository.fetchPriceHistory(session, store, productId)) {
        is AppResult.Success -> _state.update { it.copy(selectedPriceHistory = res.value) }
        is AppResult.Failure -> Unit
      }
    }
  }

  fun initializeProductStock(
    session: AuthSession,
    store: Store,
    product: Product,
    quantity: Int,
    reorderPoint: Int,
    location: String,
    note: String,
  ) {
    val validation = ThsmsValidators.validateStockInit(quantity, reorderPoint, location)
    if (validation != null) {
      _state.update { it.copy(bannerError = validation.message) }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      when (
        val res = catalogRepository.initializeStock(
          session = session,
          store = store,
          product = product,
          quantity = quantity,
          reorderPoint = reorderPoint,
          location = location,
          note = note,
        )
      ) {
        is AppResult.Success -> {
          val (updatedProduct, record) = res.value
          _state.update { current ->
            current.copy(
              isBusy = false,
              selectedProduct = updatedProduct,
              stockInitializations = listOf(record) + current.stockInitializations,
              bannerInfo = "Stock initialized for ${updatedProduct.sku}: $quantity units.",
            )
          }
        }
        is AppResult.Failure -> {
          _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
        }
      }
    }
  }

  fun exportCsv(): String = CsvCatalogCodec.exportProductsToCsv(_state.value.products)

  fun importCsv(session: AuthSession, store: Store, csvText: String) {
    val parsed = CsvCatalogCodec.parseProductsCsv(
      csvText = csvText,
      storeCode = store.code,
      defaultCurrency = store.currencyCode,
      existingSkus = _state.value.products.map { it.sku }.toSet(),
      existingBarcodes = _state.value.products.map { it.barcode }.toSet(),
    )
    if (parsed.validRows.isEmpty()) {
      val firstErr = parsed.errors.firstOrNull()?.let { "Row ${it.rowNumber}: ${it.reason}" } ?: "No valid product rows found."
      _state.update {
        it.copy(
          bannerError = firstErr,
          lastImportSummary = CsvImportSummary(0, 0, parsed.errors.size, parsed.errors),
        )
      }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      when (val res = catalogRepository.importProducts(session, store, parsed.validRows)) {
        is AppResult.Success -> {
          val summary = res.value.copy(
            skippedCount = res.value.skippedCount + parsed.errors.size,
            errors = parsed.errors + res.value.errors,
          )
          _state.update {
            it.copy(
              isBusy = false,
              lastImportSummary = summary,
              bannerInfo = "Imported ${summary.createdCount} products (${summary.skippedCount} skipped).",
            )
          }
          syncCatalog(session, store)
        }
        is AppResult.Failure -> {
          _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
        }
      }
    }
  }

  fun clearBanners() {
    _state.update { it.copy(bannerError = null, bannerInfo = null) }
  }

  fun clearSessionData() {
    productsObserverJob?.cancel()
    categoriesObserverJob?.cancel()
    brandsObserverJob?.cancel()
    productsObserverJob = null
    categoriesObserverJob = null
    brandsObserverJob = null
    scope.launch { catalogRepository.clearCache() }
    _state.value = ThsmsCatalogState()
  }

  private fun observeStoreData(storeId: String) {
    productsObserverJob?.cancel()
    categoriesObserverJob?.cancel()
    brandsObserverJob?.cancel()

    productsObserverJob = scope.launch {
      catalogRepository.observeProducts(storeId).collect { list ->
        _state.update { current ->
          val next = current.copy(products = list)
          next.copy(filteredProducts = applyFilters(next))
        }
      }
    }
    categoriesObserverJob = scope.launch {
      catalogRepository.observeCategories(storeId).collect { list ->
        _state.update { it.copy(categories = list) }
      }
    }
    brandsObserverJob = scope.launch {
      catalogRepository.observeBrands(storeId).collect { list ->
        _state.update { it.copy(brands = list) }
      }
    }
  }

  private fun applyFilters(state: ThsmsCatalogState): List<Product> {
    val q = state.searchQuery.trim().lowercase()
    return state.products.filter { product ->
      val matchesCat = state.selectedCategoryId.isNullOrBlank() || product.categoryId == state.selectedCategoryId
      val matchesBrand = state.selectedBrandId.isNullOrBlank() || product.brandId == state.selectedBrandId
      val matchesQuery = q.isEmpty() ||
        product.name.lowercase().contains(q) ||
        product.sku.lowercase().contains(q) ||
        product.barcode.lowercase().contains(q) ||
        product.categoryName.lowercase().contains(q) ||
        product.brandName.lowercase().contains(q)
      matchesCat && matchesBrand && matchesQuery
    }
  }
}
