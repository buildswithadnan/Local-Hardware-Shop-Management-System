package com.thsms.shared.data.repository

import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.onSuccess
import com.thsms.shared.database.ThsmsLocalDataSource
import com.thsms.shared.domain.gateway.CatalogGateway
import com.thsms.shared.domain.gateway.CatalogRepository
import com.thsms.shared.domain.gateway.CloudFunctionsGateway
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.Brand
import com.thsms.shared.domain.model.CatalogSyncSnapshot
import com.thsms.shared.domain.model.CsvImportRowError
import com.thsms.shared.domain.model.CsvImportSummary
import com.thsms.shared.domain.model.PriceHistoryEntry
import com.thsms.shared.domain.model.Product
import com.thsms.shared.domain.model.ProductCategory
import com.thsms.shared.domain.model.ProductUpsertInput
import com.thsms.shared.domain.model.StockInitializationRecord
import com.thsms.shared.domain.model.Store
import kotlinx.coroutines.flow.Flow

/**
 * Coordinates Firebase Cloud Functions, Firestore, and SQLDelight local storage.
 * Uses Cloud Functions for authoritative atomic operations when deployed, and falls back
 * directly to authenticated Firestore transactions/batches when Cloud Functions are unavailable.
 */
class CatalogRepositoryImpl(
  private val catalogGateway: CatalogGateway,
  private val cloudFunctionsGateway: CloudFunctionsGateway,
  private val localDataSource: ThsmsLocalDataSource,
) : CatalogRepository {

  override fun observeProducts(storeId: String): Flow<List<Product>> =
    localDataSource.observeProducts(storeId)

  override fun observeCategories(storeId: String): Flow<List<ProductCategory>> =
    localDataSource.observeCategories(storeId)

  override fun observeBrands(storeId: String): Flow<List<Brand>> =
    localDataSource.observeBrands(storeId)

  override suspend fun syncCatalog(
    session: AuthSession,
    store: Store,
  ): AppResult<CatalogSyncSnapshot> =
    catalogGateway.fetchCatalogSnapshot(session, store).onSuccess { snapshot ->
      localDataSource.replaceCatalog(store.id, snapshot)
    }

  override suspend fun allocateSku(
    session: AuthSession,
    store: Store,
    categoryCode: String?,
    brandCode: String?,
    productName: String,
  ): AppResult<String> {
    val remoteRes = cloudFunctionsGateway.allocateSku(
      session = session,
      storeId = store.id,
      storeCode = store.code,
      categoryCode = categoryCode,
      brandCode = brandCode,
      productName = productName,
    )
    if (remoteRes is AppResult.Success) return remoteRes
    if (remoteRes is AppResult.Failure && remoteRes.error !is AppError.NotFound && remoteRes.error !is AppError.Network) {
      return remoteRes
    }
    // Local + Firestore-aware deterministic conflict-free allocation fallback
    val existingSkus = localDataSource.getProducts(store.id).map { it.sku.uppercase() }.toSet()
    val storeToken = store.code.uppercase().filter { it.isLetterOrDigit() }.take(4).ifBlank { "STR" }
    val catToken = categoryCode.orEmpty().uppercase().filter { it.isLetterOrDigit() }.take(4)
    val brandToken = brandCode.orEmpty().uppercase().filter { it.isLetterOrDigit() }.take(4)
    val nameToken = productName.uppercase().split(Regex("[^A-Z0-9]+")).filter { it.isNotBlank() }
      .let { words ->
        when {
          words.isEmpty() -> "ITEM"
          words.size == 1 -> words[0].take(6)
          else -> words.take(2).joinToString("") { it.take(3) }.take(6)
        }
      }
    val prefix = listOfNotNull(
      storeToken,
      catToken.takeIf { it.isNotBlank() },
      brandToken.takeIf { it.isNotBlank() },
      nameToken,
    ).joinToString("-").take(24)
    for (seq in 1..9999) {
      val candidate = "$prefix-${seq.toString().padStart(3, '0')}".take(32)
      if (candidate !in existingSkus) return AppResult.Success(candidate)
    }
    return AppResult.Failure(AppError.Unknown("Unable to allocate unique SKU."))
  }

  override suspend fun upsertCategory(
    session: AuthSession,
    store: Store,
    categoryId: String?,
    name: String,
    code: String,
    description: String,
  ): AppResult<ProductCategory> =
    catalogGateway.upsertCategory(session, store, categoryId, name, code, description)
      .onSuccess { localDataSource.upsertCategory(it) }

  override suspend fun deleteCategory(
    session: AuthSession,
    store: Store,
    categoryId: String,
  ): AppResult<Unit> =
    catalogGateway.deleteCategory(session, store, categoryId)
      .onSuccess { localDataSource.deleteCategory(categoryId) }

  override suspend fun upsertBrand(
    session: AuthSession,
    store: Store,
    brandId: String?,
    name: String,
    code: String,
  ): AppResult<Brand> =
    catalogGateway.upsertBrand(session, store, brandId, name, code)
      .onSuccess { localDataSource.upsertBrand(it) }

  override suspend fun deleteBrand(
    session: AuthSession,
    store: Store,
    brandId: String,
  ): AppResult<Unit> =
    catalogGateway.deleteBrand(session, store, brandId)
      .onSuccess { localDataSource.deleteBrand(brandId) }

  override suspend fun validateBarcodeUnique(
    session: AuthSession,
    storeId: String,
    barcode: String,
    excludingProductId: String?,
  ): AppResult<Boolean> {
    val cleanBarcode = barcode.trim()
    val localMatch = localDataSource.findProductByBarcode(storeId, cleanBarcode)
    if (localMatch != null && localMatch.id != excludingProductId) {
      return AppResult.Success(false)
    }
    return catalogGateway.isBarcodeAvailable(session, storeId, cleanBarcode, excludingProductId)
  }

  override suspend fun upsertProduct(
    session: AuthSession,
    store: Store,
    input: ProductUpsertInput,
  ): AppResult<Product> {
    val cleanBarcode = input.barcode.trim()
    val cleanSku = input.sku.trim().uppercase()

    // Check local uniqueness first to catch conflicts immediately
    val localByBarcode = localDataSource.findProductByBarcode(store.id, cleanBarcode)
    if (localByBarcode != null && localByBarcode.id != input.existingProductId) {
      return AppResult.Failure(
        AppError.Validation("Barcode '$cleanBarcode' is already used by ${localByBarcode.name} (${localByBarcode.sku}).")
      )
    }
    val localBySku = localDataSource.findProductBySku(store.id, cleanSku)
    if (localBySku != null && localBySku.id != input.existingProductId) {
      return AppResult.Failure(
        AppError.Validation("SKU '$cleanSku' is already used by ${localBySku.name}.")
      )
    }

    val cloudRes = cloudFunctionsGateway.upsertProductWithBarcodeCheck(session, store, input)
    if (cloudRes is AppResult.Success) {
      localDataSource.upsertProduct(cloudRes.value)
      return cloudRes
    }
    if (cloudRes is AppResult.Failure && !shouldFallbackToFirestore(cloudRes.error)) {
      return cloudRes
    }

    val existingProduct = input.existingProductId?.let { id ->
      localDataSource.getProducts(store.id).firstOrNull { it.id == id }
    }
    return catalogGateway.upsertProduct(session, store, input, existingProduct)
      .onSuccess { localDataSource.upsertProduct(it) }
  }

  override suspend fun deleteProduct(
    session: AuthSession,
    store: Store,
    product: Product,
  ): AppResult<Unit> =
    catalogGateway.deleteProduct(session, store, product)
      .onSuccess { localDataSource.deleteProduct(product.id) }

  override suspend fun lookupByBarcode(
    session: AuthSession,
    storeId: String,
    barcode: String,
  ): AppResult<Product?> {
    val clean = barcode.trim()
    val local = localDataSource.findProductByBarcode(storeId, clean)
    if (local != null) return AppResult.Success(local)

    val cloudRes = cloudFunctionsGateway.lookupProductByBarcode(session, storeId, clean)
    if (cloudRes is AppResult.Success) {
      cloudRes.value?.let { localDataSource.upsertProduct(it) }
      return cloudRes
    }
    if (cloudRes is AppResult.Failure && !shouldFallbackToFirestore(cloudRes.error)) {
      return cloudRes
    }

    return catalogGateway.lookupProductByBarcode(session, storeId, clean).onSuccess { found ->
      found?.let { localDataSource.upsertProduct(it) }
    }
  }

  override suspend fun searchProducts(
    storeId: String,
    query: String,
    categoryId: String?,
    brandId: String?,
  ): List<Product> = localDataSource.searchProducts(storeId, query, categoryId, brandId)

  override suspend fun fetchPriceHistory(
    session: AuthSession,
    store: Store,
    productId: String,
  ): AppResult<List<PriceHistoryEntry>> {
    val remote = catalogGateway.fetchPriceHistory(session, store, productId)
    return when (remote) {
      is AppResult.Success -> {
        localDataSource.replacePriceHistoryForProduct(store.id, productId, remote.value)
        remote
      }
      is AppResult.Failure -> {
        val cached = localDataSource.getPriceHistory(store.id, productId)
        if (cached.isNotEmpty()) AppResult.Success(cached) else remote
      }
    }
  }

  override suspend fun initializeStock(
    session: AuthSession,
    store: Store,
    product: Product,
    quantity: Int,
    reorderPoint: Int,
    location: String,
    note: String,
  ): AppResult<Pair<Product, StockInitializationRecord>> {
    val cloudRes = cloudFunctionsGateway.initializeProductStock(
      session = session,
      storeId = store.id,
      productId = product.id,
      quantity = quantity,
      reorderPoint = reorderPoint,
      location = location,
      note = note,
    )
    if (cloudRes is AppResult.Success) {
      localDataSource.upsertProduct(cloudRes.value.first)
      localDataSource.upsertStockInit(cloudRes.value.second)
      return cloudRes
    }
    if (cloudRes is AppResult.Failure && !shouldFallbackToFirestore(cloudRes.error)) {
      return cloudRes
    }

    return catalogGateway.initializeStock(session, store, product, quantity, reorderPoint, location, note)
      .onSuccess { (updatedProduct, record) ->
        localDataSource.upsertProduct(updatedProduct)
        localDataSource.upsertStockInit(record)
      }
  }

  override suspend fun importProducts(
    session: AuthSession,
    store: Store,
    rows: List<ProductUpsertInput>,
  ): AppResult<CsvImportSummary> {
    if (rows.isEmpty()) {
      return AppResult.Success(CsvImportSummary(createdCount = 0, updatedCount = 0, skippedCount = 0))
    }
    val cloudRes = cloudFunctionsGateway.importCatalogCsvBatch(session, store, rows)
    if (cloudRes is AppResult.Success) {
      syncCatalog(session, store)
      return cloudRes
    }
    if (cloudRes is AppResult.Failure && !shouldFallbackToFirestore(cloudRes.error)) {
      return cloudRes
    }

    var created = 0
    var skipped = 0
    val errors = mutableListOf<CsvImportRowError>()
    rows.forEachIndexed { idx, row ->
      when (val res = upsertProduct(session, store, row)) {
        is AppResult.Success -> created++
        is AppResult.Failure -> {
          skipped++
          errors.add(CsvImportRowError(idx + 2, row.sku.ifBlank { row.barcode }, res.error.message))
        }
      }
    }
    return AppResult.Success(
      CsvImportSummary(
        createdCount = created,
        updatedCount = 0,
        skippedCount = skipped,
        errors = errors,
      )
    )
  }

  override suspend fun clearCache() {
    localDataSource.clearCatalog()
  }

  private fun shouldFallbackToFirestore(error: AppError): Boolean =
    error is AppError.NotFound || error is AppError.Network
}
