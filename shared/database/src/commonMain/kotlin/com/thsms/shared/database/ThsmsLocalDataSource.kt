package com.thsms.shared.database

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.core.currentEpochMillis
import com.thsms.shared.database.sqldelight.BrandRecord
import com.thsms.shared.database.sqldelight.CategoryRecord
import com.thsms.shared.database.sqldelight.MembershipRecord
import com.thsms.shared.database.sqldelight.PriceHistoryRecord
import com.thsms.shared.database.sqldelight.ProductRecord
import com.thsms.shared.database.sqldelight.SessionRecord
import com.thsms.shared.database.sqldelight.StockInitRecord
import com.thsms.shared.database.sqldelight.StoreRecord
import com.thsms.shared.database.sqldelight.ThsmsDatabase
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.AuthUser
import com.thsms.shared.domain.model.BarcodeFormat
import com.thsms.shared.domain.model.Brand
import com.thsms.shared.domain.model.CatalogSyncSnapshot
import com.thsms.shared.domain.model.EmployeeMembership
import com.thsms.shared.domain.model.EmployeeRole
import com.thsms.shared.domain.model.MembershipStatus
import com.thsms.shared.domain.model.PriceHistoryEntry
import com.thsms.shared.domain.model.Product
import com.thsms.shared.domain.model.ProductCategory
import com.thsms.shared.domain.model.StockInitializationRecord
import com.thsms.shared.domain.model.Store
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class ThsmsLocalDataSource(
  driverFactory: SqlDriverFactory,
  private val dispatchers: AppDispatchers,
) {
  val database: ThsmsDatabase = ThsmsDatabase(driverFactory.createDriver())
  private val queries = database.thsmsQueries

  suspend fun getSession(environment: EnvironmentMode): AuthSession? =
    withContext(dispatchers.io) {
      queries.selectSessionById(sessionKey(environment)).executeAsOneOrNull()?.toDomain()
    }

  suspend fun saveSession(session: AuthSession) = withContext(dispatchers.io) {
    queries.upsertSession(
      id = sessionKey(session.environment),
      uid = session.user.uid,
      email = session.user.email,
      display_name = session.user.displayName,
      photo_url = session.user.photoUrl,
      email_verified = if (session.user.emailVerified) 1L else 0L,
      id_token = session.idToken,
      refresh_token = session.refreshToken,
      expires_at_ms = session.expiresAtEpochMs,
      environment = session.environment.name,
      platform_label = session.platformLabel,
      updated_at_ms = currentEpochMillis(),
    )
  }

  suspend fun clearSessions() = withContext(dispatchers.io) {
    queries.deleteAllSessions()
  }

  suspend fun getSelectedEnvironment(): EnvironmentMode = withContext(dispatchers.io) {
    val raw = queries.selectEnvironmentConfig().executeAsOneOrNull()?.environment
    EnvironmentMode.fromTag(raw)
  }

  suspend fun saveSelectedEnvironment(
    environment: EnvironmentMode,
    projectId: String,
    databaseId: String,
  ) = withContext(dispatchers.io) {
    queries.upsertEnvironmentConfig(
      environment = environment.name,
      project_id = projectId,
      database_id = databaseId,
      updated_at_ms = currentEpochMillis(),
    )
  }

  fun observeStores(): Flow<List<Store>> =
    queries.selectAllStores()
      .asFlow()
      .mapToList(dispatchers.io)
      .map { rows -> rows.map { it.toDomain() } }

  suspend fun replaceStores(stores: List<Store>) = withContext(dispatchers.io) {
    database.transaction {
      queries.deleteAllStores()
      stores.forEach { store ->
        queries.upsertStore(
          id = store.id,
          name = store.name,
          code = store.code,
          currency_code = store.currencyCode,
          timezone = store.timezone,
          owner_uid = store.ownerUid,
          environment = store.environment.name,
          initialized = if (store.initialized) 1L else 0L,
          member_uids_csv = store.memberUids.joinToString(","),
          created_at_ms = store.createdAtEpochMs,
          updated_at_ms = store.updatedAtEpochMs,
        )
      }
    }
  }

  suspend fun upsertStore(store: Store) = withContext(dispatchers.io) {
    queries.upsertStore(
      id = store.id,
      name = store.name,
      code = store.code,
      currency_code = store.currencyCode,
      timezone = store.timezone,
      owner_uid = store.ownerUid,
      environment = store.environment.name,
      initialized = if (store.initialized) 1L else 0L,
      member_uids_csv = store.memberUids.joinToString(","),
      created_at_ms = store.createdAtEpochMs,
      updated_at_ms = store.updatedAtEpochMs,
    )
  }

  suspend fun clearStores() = withContext(dispatchers.io) {
    queries.deleteAllStores()
  }

  fun observeMembers(storeId: String): Flow<List<EmployeeMembership>> =
    queries.selectMembersByStore(storeId)
      .asFlow()
      .mapToList(dispatchers.io)
      .map { rows -> rows.map { it.toDomain() } }

  suspend fun replaceMembers(storeId: String, members: List<EmployeeMembership>) =
    withContext(dispatchers.io) {
      database.transaction {
        queries.deleteMembersByStore(storeId)
        members.forEach { member ->
          queries.upsertMembership(
            id = member.id,
            store_id = member.storeId,
            user_id = member.userId,
            email = member.email,
            display_name = member.displayName,
            role = member.role.name,
            status = member.status.name,
            invited_by_uid = member.invitedByUid,
            member_uids_csv = member.memberUids.joinToString(","),
            created_at_ms = member.createdAtEpochMs,
            updated_at_ms = member.updatedAtEpochMs,
          )
        }
      }
    }

  suspend fun upsertMember(member: EmployeeMembership) = withContext(dispatchers.io) {
    queries.upsertMembership(
      id = member.id,
      store_id = member.storeId,
      user_id = member.userId,
      email = member.email,
      display_name = member.displayName,
      role = member.role.name,
      status = member.status.name,
      invited_by_uid = member.invitedByUid,
      member_uids_csv = member.memberUids.joinToString(","),
      created_at_ms = member.createdAtEpochMs,
      updated_at_ms = member.updatedAtEpochMs,
    )
  }

  suspend fun clearMembers() = withContext(dispatchers.io) {
    queries.deleteAllMembers()
  }

  // --- Phase 2: Catalog, Barcodes, Price History, Stock ---

  fun observeCategories(storeId: String): Flow<List<ProductCategory>> =
    queries.selectCategoriesByStore(storeId)
      .asFlow()
      .mapToList(dispatchers.io)
      .map { rows -> rows.map { it.toDomain() } }

  fun observeBrands(storeId: String): Flow<List<Brand>> =
    queries.selectBrandsByStore(storeId)
      .asFlow()
      .mapToList(dispatchers.io)
      .map { rows -> rows.map { it.toDomain() } }

  fun observeProducts(storeId: String): Flow<List<Product>> =
    queries.selectProductsByStore(storeId)
      .asFlow()
      .mapToList(dispatchers.io)
      .map { rows -> rows.map { it.toDomain() } }

  suspend fun replaceCatalog(storeId: String, snapshot: CatalogSyncSnapshot) =
    withContext(dispatchers.io) {
      database.transaction {
        queries.deleteCategoriesByStore(storeId)
        snapshot.categories.forEach { cat ->
          queries.upsertCategory(
            id = cat.id,
            store_id = cat.storeId,
            name = cat.name,
            code = cat.code,
            description = cat.description,
            member_uids_csv = cat.memberUids.joinToString(","),
            created_at_ms = cat.createdAtEpochMs,
            updated_at_ms = cat.updatedAtEpochMs,
          )
        }

        queries.deleteBrandsByStore(storeId)
        snapshot.brands.forEach { brand ->
          queries.upsertBrand(
            id = brand.id,
            store_id = brand.storeId,
            name = brand.name,
            code = brand.code,
            member_uids_csv = brand.memberUids.joinToString(","),
            created_at_ms = brand.createdAtEpochMs,
            updated_at_ms = brand.updatedAtEpochMs,
          )
        }

        queries.deleteProductsByStore(storeId)
        snapshot.products.forEach { product ->
          upsertProductRow(product)
        }

        queries.deletePriceHistoryByStore(storeId)
        snapshot.priceHistory.forEach { entry ->
          upsertPriceHistoryRow(entry)
        }

        queries.deleteStockInitsByStore(storeId)
        snapshot.stockInitializations.forEach { rec ->
          upsertStockInitRow(rec)
        }
      }
    }

  suspend fun upsertCategory(category: ProductCategory) = withContext(dispatchers.io) {
    queries.upsertCategory(
      id = category.id,
      store_id = category.storeId,
      name = category.name,
      code = category.code,
      description = category.description,
      member_uids_csv = category.memberUids.joinToString(","),
      created_at_ms = category.createdAtEpochMs,
      updated_at_ms = category.updatedAtEpochMs,
    )
  }

  suspend fun deleteCategory(categoryId: String) = withContext(dispatchers.io) {
    queries.deleteCategoryById(categoryId)
  }

  suspend fun upsertBrand(brand: Brand) = withContext(dispatchers.io) {
    queries.upsertBrand(
      id = brand.id,
      store_id = brand.storeId,
      name = brand.name,
      code = brand.code,
      member_uids_csv = brand.memberUids.joinToString(","),
      created_at_ms = brand.createdAtEpochMs,
      updated_at_ms = brand.updatedAtEpochMs,
    )
  }

  suspend fun deleteBrand(brandId: String) = withContext(dispatchers.io) {
    queries.deleteBrandById(brandId)
  }

  suspend fun getProducts(storeId: String): List<Product> = withContext(dispatchers.io) {
    queries.selectProductsByStore(storeId).executeAsList().map { it.toDomain() }
  }

  suspend fun findProductByBarcode(storeId: String, barcode: String): Product? =
    withContext(dispatchers.io) {
      queries.selectProductByBarcode(storeId, barcode.trim()).executeAsOneOrNull()?.toDomain()
    }

  suspend fun findProductBySku(storeId: String, sku: String): Product? =
    withContext(dispatchers.io) {
      queries.selectProductBySku(storeId, sku.trim().uppercase()).executeAsOneOrNull()?.toDomain()
    }

  suspend fun searchProducts(
    storeId: String,
    query: String,
    categoryId: String?,
    brandId: String?,
  ): List<Product> = withContext(dispatchers.io) {
    val cleanQuery = query.trim()
    val base = if (cleanQuery.isEmpty()) {
      queries.selectProductsByStore(storeId).executeAsList()
    } else {
      queries.searchProductsByStore(
        storeId = storeId,
        query = cleanQuery,
      ).executeAsList()
    }.map { it.toDomain() }

    base.filter { product ->
      (categoryId.isNullOrBlank() || product.categoryId == categoryId) &&
        (brandId.isNullOrBlank() || product.brandId == brandId)
    }
  }

  suspend fun upsertProduct(product: Product) = withContext(dispatchers.io) {
    upsertProductRow(product)
  }

  suspend fun deleteProduct(productId: String) = withContext(dispatchers.io) {
    queries.deleteProductById(productId)
  }

  suspend fun getPriceHistory(storeId: String, productId: String): List<PriceHistoryEntry> =
    withContext(dispatchers.io) {
      queries.selectPriceHistoryByProduct(storeId, productId).executeAsList().map { it.toDomain() }
    }

  suspend fun upsertPriceHistory(entry: PriceHistoryEntry) = withContext(dispatchers.io) {
    upsertPriceHistoryRow(entry)
  }

  suspend fun replacePriceHistoryForProduct(
    storeId: String,
    productId: String,
    entries: List<PriceHistoryEntry>,
  ) = withContext(dispatchers.io) {
    database.transaction {
      entries.forEach { upsertPriceHistoryRow(it) }
    }
  }

  suspend fun upsertStockInit(record: StockInitializationRecord) = withContext(dispatchers.io) {
    upsertStockInitRow(record)
  }

  suspend fun getStockInitsByStore(storeId: String): List<StockInitializationRecord> =
    withContext(dispatchers.io) {
      queries.selectStockInitsByStore(storeId).executeAsList().map { it.toDomain() }
    }

  suspend fun clearCatalog() = withContext(dispatchers.io) {
    database.transaction {
      queries.deleteAllCategories()
      queries.deleteAllBrands()
      queries.deleteAllProducts()
      queries.deleteAllPriceHistory()
      queries.deleteAllStockInits()
    }
  }

  private fun upsertProductRow(product: Product) {
    queries.upsertProduct(
      id = product.id,
      store_id = product.storeId,
      sku = product.sku,
      name = product.name,
      description = product.description,
      category_id = product.categoryId,
      category_name = product.categoryName,
      brand_id = product.brandId,
      brand_name = product.brandName,
      barcode = product.barcode,
      barcode_format = product.barcodeFormat.wireName,
      unit_price_cents = product.unitPriceCents,
      wholesale_price_cents = product.wholesalePriceCents,
      cost_price_cents = product.costPriceCents,
      currency_code = product.currencyCode,
      image_url = product.imageUrl,
      initial_stock_qty = product.initialStockQty.toLong(),
      current_stock_qty = product.currentStockQty.toLong(),
      reorder_point = product.reorderPoint.toLong(),
      stock_location = product.stockLocation,
      stock_initialized = if (product.stockInitialized) 1L else 0L,
      is_active = if (product.isActive) 1L else 0L,
      member_uids_csv = product.memberUids.joinToString(","),
      created_at_ms = product.createdAtEpochMs,
      updated_at_ms = product.updatedAtEpochMs,
    )
  }

  private fun upsertPriceHistoryRow(entry: PriceHistoryEntry) {
    queries.upsertPriceHistory(
      id = entry.id,
      store_id = entry.storeId,
      product_id = entry.productId,
      sku = entry.sku,
      previous_price_cents = entry.previousPriceCents,
      new_price_cents = entry.newPriceCents,
      previous_cost_cents = entry.previousCostCents,
      new_cost_cents = entry.newCostCents,
      currency_code = entry.currencyCode,
      reason = entry.reason,
      changed_by_uid = entry.changedByUid,
      changed_by_email = entry.changedByEmail,
      member_uids_csv = entry.memberUids.joinToString(","),
      created_at_ms = entry.createdAtEpochMs,
    )
  }

  private fun upsertStockInitRow(record: StockInitializationRecord) {
    queries.upsertStockInit(
      id = record.id,
      store_id = record.storeId,
      product_id = record.productId,
      sku = record.sku,
      quantity = record.quantity.toLong(),
      reorder_point = record.reorderPoint.toLong(),
      location = record.location,
      note = record.note,
      initialized_by_uid = record.initializedByUid,
      initialized_by_email = record.initializedByEmail,
      member_uids_csv = record.memberUids.joinToString(","),
      created_at_ms = record.createdAtEpochMs,
    )
  }

  private fun sessionKey(environment: EnvironmentMode): String = "active_${environment.name}"

  private fun SessionRecord.toDomain(): AuthSession = AuthSession(
    user = AuthUser(
      uid = uid,
      email = email,
      displayName = display_name,
      photoUrl = photo_url,
      emailVerified = email_verified == 1L,
    ),
    idToken = id_token,
    refreshToken = refresh_token,
    expiresAtEpochMs = expires_at_ms,
    environment = EnvironmentMode.fromTag(environment),
    platformLabel = platform_label,
    isRestored = true,
  )

  private fun StoreRecord.toDomain(): Store = Store(
    id = id,
    name = name,
    code = code,
    currencyCode = currency_code,
    timezone = timezone,
    ownerUid = owner_uid,
    environment = EnvironmentMode.fromTag(environment),
    initialized = initialized == 1L,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
    updatedAtEpochMs = updated_at_ms,
  )

  private fun MembershipRecord.toDomain(): EmployeeMembership = EmployeeMembership(
    id = id,
    storeId = store_id,
    userId = user_id,
    email = email,
    displayName = display_name,
    role = EmployeeRole.fromWire(role),
    status = MembershipStatus.fromWire(status),
    invitedByUid = invited_by_uid,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
    updatedAtEpochMs = updated_at_ms,
  )

  private fun CategoryRecord.toDomain(): ProductCategory = ProductCategory(
    id = id,
    storeId = store_id,
    name = name,
    code = code,
    description = description,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
    updatedAtEpochMs = updated_at_ms,
  )

  private fun BrandRecord.toDomain(): Brand = Brand(
    id = id,
    storeId = store_id,
    name = name,
    code = code,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
    updatedAtEpochMs = updated_at_ms,
  )

  private fun ProductRecord.toDomain(): Product = Product(
    id = id,
    storeId = store_id,
    sku = sku,
    name = name,
    description = description,
    categoryId = category_id,
    categoryName = category_name,
    brandId = brand_id,
    brandName = brand_name,
    barcode = barcode,
    barcodeFormat = BarcodeFormat.fromWire(barcode_format),
    unitPriceCents = unit_price_cents,
    wholesalePriceCents = wholesale_price_cents,
    costPriceCents = cost_price_cents,
    currencyCode = currency_code,
    imageUrl = image_url,
    initialStockQty = initial_stock_qty.toInt(),
    currentStockQty = current_stock_qty.toInt(),
    reorderPoint = reorder_point.toInt(),
    stockLocation = stock_location,
    stockInitialized = stock_initialized == 1L,
    isActive = is_active == 1L,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
    updatedAtEpochMs = updated_at_ms,
  )

  private fun PriceHistoryRecord.toDomain(): PriceHistoryEntry = PriceHistoryEntry(
    id = id,
    storeId = store_id,
    productId = product_id,
    sku = sku,
    previousPriceCents = previous_price_cents,
    newPriceCents = new_price_cents,
    previousCostCents = previous_cost_cents,
    newCostCents = new_cost_cents,
    currencyCode = currency_code,
    reason = reason,
    changedByUid = changed_by_uid,
    changedByEmail = changed_by_email,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
  )

  private fun StockInitRecord.toDomain(): StockInitializationRecord = StockInitializationRecord(
    id = id,
    storeId = store_id,
    productId = product_id,
    sku = sku,
    quantity = quantity.toInt(),
    reorderPoint = reorder_point.toInt(),
    location = location,
    note = note,
    initializedByUid = initialized_by_uid,
    initializedByEmail = initialized_by_email,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
  )
}
