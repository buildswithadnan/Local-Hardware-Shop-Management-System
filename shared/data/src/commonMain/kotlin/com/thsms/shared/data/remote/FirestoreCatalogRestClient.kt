package com.thsms.shared.data.remote

import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.FirebaseEnvironmentConfig
import com.thsms.shared.core.ThsmsJson
import com.thsms.shared.core.currentEpochMillis
import com.thsms.shared.core.generateUuid
import com.thsms.shared.core.safeSuspendCall
import com.thsms.shared.core.toFirestoreSafeId
import com.thsms.shared.domain.gateway.CatalogGateway
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.BarcodeFormat
import com.thsms.shared.domain.model.Brand
import com.thsms.shared.domain.model.CatalogSyncSnapshot
import com.thsms.shared.domain.model.PriceHistoryEntry
import com.thsms.shared.domain.model.Product
import com.thsms.shared.domain.model.ProductCategory
import com.thsms.shared.domain.model.ProductUpsertInput
import com.thsms.shared.domain.model.StockInitializationRecord
import com.thsms.shared.domain.model.Store
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.Instant

/**
 * Authenticated Firestore REST v1 catalog gateway for Windows Compose Desktop
 * and shared KMP tests, matching the Android Firestore catalog collections & rules 1:1.
 */
class FirestoreCatalogRestClient(
  private val httpClient: HttpClient,
  private val configProvider: () -> FirebaseEnvironmentConfig,
) : CatalogGateway {

  override suspend fun fetchCatalogSnapshot(
    session: AuthSession,
    store: Store,
  ): AppResult<CatalogSyncSnapshot> = safeCatalogCall("fetchCatalogSnapshot") {
    val cfg = configProvider()
    val parent = "stores/${store.id}"
    val categories = queryMemberCollection(cfg, session, parent, "categories")
      .map { it.toCategory(store.id) }
      .sortedBy { it.name.lowercase() }
    val brands = queryMemberCollection(cfg, session, parent, "brands")
      .map { it.toBrand(store.id) }
      .sortedBy { it.name.lowercase() }
    val products = queryMemberCollection(cfg, session, parent, "products")
      .map { it.toProduct(store.id) }
      .sortedByDescending { it.updatedAtEpochMs }
    val stockInits = queryMemberCollection(cfg, session, parent, "stock_inits")
      .map { it.toStockInit(store.id) }
      .sortedByDescending { it.createdAtEpochMs }

    CatalogSyncSnapshot(
      categories = categories,
      brands = brands,
      products = products,
      stockInitializations = stockInits,
    )
  }

  override suspend fun upsertCategory(
    session: AuthSession,
    store: Store,
    categoryId: String?,
    name: String,
    code: String,
    description: String,
  ): AppResult<ProductCategory> = safeCatalogCall("upsertCategory") {
    val cfg = configProvider()
    val id = categoryId ?: generateUuid("cat")
    val cleanName = name.trim()
    val cleanCode = code.trim().uppercase()
    val cleanDesc = description.trim()
    val docName = "${documentPrefix(cfg)}/stores/${store.id}/categories/$id"
    val memberUids = ensureUidInMembers(store.memberUids, session.user.uid)

    val fields = buildJsonObject {
      put("storeId", strVal(store.id))
      put("name", strVal(cleanName))
      put("code", strVal(cleanCode))
      put("description", strVal(cleanDesc))
      put("memberUids", strArrayVal(memberUids))
    }
    val write = if (categoryId == null) {
      buildWrite(docName, fields, exists = false, serverTimestampFields = listOf("createdAt", "updatedAt"))
    } else {
      buildWrite(
        docName = docName,
        fields = fields,
        exists = true,
        updateMaskPaths = listOf("name", "code", "description", "memberUids"),
        serverTimestampFields = listOf("updatedAt"),
      )
    }
    commitWrites(cfg, session.idToken, listOf(write))
    val now = currentEpochMillis()
    ProductCategory(
      id = id,
      storeId = store.id,
      name = cleanName,
      code = cleanCode,
      description = cleanDesc,
      memberUids = memberUids,
      createdAtEpochMs = now,
      updatedAtEpochMs = now,
    )
  }

  override suspend fun deleteCategory(
    session: AuthSession,
    store: Store,
    categoryId: String,
  ): AppResult<Unit> = safeCatalogCall("deleteCategory") {
    val cfg = configProvider()
    val docName = "${documentPrefix(cfg)}/stores/${store.id}/categories/$categoryId"
    commitWrites(cfg, session.idToken, listOf(buildDelete(docName)))
  }

  override suspend fun upsertBrand(
    session: AuthSession,
    store: Store,
    brandId: String?,
    name: String,
    code: String,
  ): AppResult<Brand> = safeCatalogCall("upsertBrand") {
    val cfg = configProvider()
    val id = brandId ?: generateUuid("brand")
    val cleanName = name.trim()
    val cleanCode = code.trim().uppercase()
    val docName = "${documentPrefix(cfg)}/stores/${store.id}/brands/$id"
    val memberUids = ensureUidInMembers(store.memberUids, session.user.uid)

    val fields = buildJsonObject {
      put("storeId", strVal(store.id))
      put("name", strVal(cleanName))
      put("code", strVal(cleanCode))
      put("memberUids", strArrayVal(memberUids))
    }
    val write = if (brandId == null) {
      buildWrite(docName, fields, exists = false, serverTimestampFields = listOf("createdAt", "updatedAt"))
    } else {
      buildWrite(
        docName = docName,
        fields = fields,
        exists = true,
        updateMaskPaths = listOf("name", "code", "memberUids"),
        serverTimestampFields = listOf("updatedAt"),
      )
    }
    commitWrites(cfg, session.idToken, listOf(write))
    val now = currentEpochMillis()
    Brand(
      id = id,
      storeId = store.id,
      name = cleanName,
      code = cleanCode,
      memberUids = memberUids,
      createdAtEpochMs = now,
      updatedAtEpochMs = now,
    )
  }

  override suspend fun deleteBrand(
    session: AuthSession,
    store: Store,
    brandId: String,
  ): AppResult<Unit> = safeCatalogCall("deleteBrand") {
    val cfg = configProvider()
    val docName = "${documentPrefix(cfg)}/stores/${store.id}/brands/$brandId"
    commitWrites(cfg, session.idToken, listOf(buildDelete(docName)))
  }

  override suspend fun isBarcodeAvailable(
    session: AuthSession,
    storeId: String,
    barcode: String,
    excludingProductId: String?,
  ): AppResult<Boolean> = safeCatalogCall("isBarcodeAvailable") {
    val cfg = configProvider()
    val key = barcodeIndexKey(barcode)
    val url = "${cfg.firestoreDocumentsRootUrl}/stores/$storeId/barcode_index/$key"
    val response = httpClient.get(url) {
      header(HttpHeaders.Authorization, "Bearer ${session.idToken}")
    }
    when {
      response.status.value == 404 -> true
      response.status.isSuccess() -> {
        val obj = ThsmsJson.parseToJsonElement(response.bodyAsText()).jsonObject
        val ownerProductId = obj.fieldString("productId")
        excludingProductId != null && ownerProductId == excludingProductId
      }
      else -> throw IllegalStateException("Barcode uniqueness check failed (${response.status.value})")
    }
  }

  override suspend fun upsertProduct(
    session: AuthSession,
    store: Store,
    input: ProductUpsertInput,
    existingProduct: Product?,
  ): AppResult<Product> = safeCatalogCall("upsertProduct") {
    val cfg = configProvider()
    val prefix = documentPrefix(cfg)
    val isCreate = existingProduct == null
    val productId = existingProduct?.id ?: generateUuid("prod")
    val cleanSku = input.sku.trim().uppercase()
    val cleanBarcode = input.barcode.trim()
    val cleanCurrency = input.currencyCode.trim().uppercase()
    val memberUids = ensureUidInMembers(store.memberUids, session.user.uid)

    // Pre-verify uniqueness cleanly to provide a friendly validation message before commit
    val barcodeKey = barcodeIndexKey(cleanBarcode)
    val skuKey = skuIndexKey(cleanSku)
    val barcodeIndexUrl = "${cfg.firestoreDocumentsRootUrl}/stores/${store.id}/barcode_index/$barcodeKey"
    val barcodeSnap = httpClient.get(barcodeIndexUrl) {
      header(HttpHeaders.Authorization, "Bearer ${session.idToken}")
    }
    if (barcodeSnap.status.isSuccess()) {
      val ownerProd = ThsmsJson.parseToJsonElement(barcodeSnap.bodyAsText()).jsonObject.fieldString("productId")
      if (ownerProd != productId) {
        throw DuplicateBarcodeException("Barcode '$cleanBarcode' is already assigned to another product.")
      }
    }

    val skuIndexUrl = "${cfg.firestoreDocumentsRootUrl}/stores/${store.id}/sku_index/$skuKey"
    val skuSnap = httpClient.get(skuIndexUrl) {
      header(HttpHeaders.Authorization, "Bearer ${session.idToken}")
    }
    if (skuSnap.status.isSuccess()) {
      val ownerProd = ThsmsJson.parseToJsonElement(skuSnap.bodyAsText()).jsonObject.fieldString("productId")
      if (ownerProd != productId) {
        throw DuplicateBarcodeException("SKU '$cleanSku' is already assigned to another product.")
      }
    }

    val productDocName = "$prefix/stores/${store.id}/products/$productId"
    val stockQty = existingProduct?.currentStockQty ?: input.initialStockQty
    val initialStock = existingProduct?.initialStockQty ?: input.initialStockQty
    val stockInitialized = existingProduct?.stockInitialized ?: (input.initialStockQty > 0 || input.stockLocation.isNotBlank())

    val productFields = buildJsonObject {
      put("storeId", strVal(store.id))
      put("sku", strVal(cleanSku))
      put("name", strVal(input.name.trim()))
      put("description", strVal(input.description.trim()))
      put("categoryId", strVal(input.categoryId))
      put("categoryName", strVal(input.categoryName))
      put("brandId", strVal(input.brandId))
      put("brandName", strVal(input.brandName))
      put("barcode", strVal(cleanBarcode))
      put("barcodeFormat", strVal(input.barcodeFormat.wireName))
      put("unitPriceCents", intVal(input.unitPriceCents))
      put("wholesalePriceCents", intVal(input.wholesalePriceCents))
      put("costPriceCents", intVal(input.costPriceCents))
      put("currencyCode", strVal(cleanCurrency))
      val cleanImageUrl = input.imageUrl?.takeIf { it.isNotBlank() }
      if (cleanImageUrl != null) {
        put("imageUrl", strVal(cleanImageUrl))
      }
      put("initialStockQty", intVal(initialStock.toLong()))
      put("currentStockQty", intVal(stockQty.toLong()))
      put("reorderPoint", intVal(input.reorderPoint.toLong()))
      put("stockLocation", strVal(input.stockLocation.trim()))
      put("stockInitialized", boolVal(stockInitialized))
      put("isActive", boolVal(input.isActive))
      put("memberUids", strArrayVal(memberUids))
    }

    val writes = mutableListOf<JsonObject>()
    if (isCreate) {
      writes.add(
        buildWrite(
          docName = productDocName,
          fields = productFields,
          exists = false,
          serverTimestampFields = listOf("createdAt", "updatedAt"),
        )
      )
    } else {
      val mask = mutableListOf(
        "sku", "name", "description", "categoryId", "categoryName", "brandId", "brandName",
        "barcode", "barcodeFormat", "unitPriceCents", "wholesalePriceCents", "costPriceCents", "currencyCode",
        "initialStockQty", "currentStockQty", "reorderPoint", "stockLocation", "stockInitialized",
        "isActive", "memberUids",
      )
      if (!input.imageUrl.isNullOrBlank()) mask.add("imageUrl")
      writes.add(
        buildWrite(
          docName = productDocName,
          fields = productFields,
          exists = true,
          updateMaskPaths = mask,
          serverTimestampFields = listOf("updatedAt"),
        )
      )
    }

    // Barcode index maintenance (atomic uniqueness)
    if (existingProduct != null && existingProduct.barcode != cleanBarcode) {
      val oldBarcodeDoc = "$prefix/stores/${store.id}/barcode_index/${barcodeIndexKey(existingProduct.barcode)}"
      writes.add(buildDelete(oldBarcodeDoc))
    }
    val barcodeChangedOrNew = existingProduct == null || existingProduct.barcode != cleanBarcode
    writes.add(
      buildWrite(
        docName = "$prefix/stores/${store.id}/barcode_index/$barcodeKey",
        fields = buildJsonObject {
          put("storeId", strVal(store.id))
          put("barcode", strVal(cleanBarcode))
          put("barcodeFormat", strVal(input.barcodeFormat.wireName))
          put("productId", strVal(productId))
          put("sku", strVal(cleanSku))
          put("memberUids", strArrayVal(memberUids))
        },
        exists = if (barcodeChangedOrNew) false else null,
        serverTimestampFields = listOf("createdAt", "updatedAt"),
      )
    )

    // SKU index maintenance
    if (existingProduct != null && existingProduct.sku != cleanSku) {
      val oldSkuDoc = "$prefix/stores/${store.id}/sku_index/${skuIndexKey(existingProduct.sku)}"
      writes.add(buildDelete(oldSkuDoc))
    }
    val skuChangedOrNew = existingProduct == null || existingProduct.sku != cleanSku
    writes.add(
      buildWrite(
        docName = "$prefix/stores/${store.id}/sku_index/$skuKey",
        fields = buildJsonObject {
          put("storeId", strVal(store.id))
          put("sku", strVal(cleanSku))
          put("productId", strVal(productId))
          put("memberUids", strArrayVal(memberUids))
        },
        exists = if (skuChangedOrNew) false else null,
        serverTimestampFields = listOf("createdAt", "updatedAt"),
      )
    )

    // Price history log if new product or prices changed
    val priceChanged = existingProduct == null ||
      existingProduct.unitPriceCents != input.unitPriceCents ||
      existingProduct.costPriceCents != input.costPriceCents
    if (priceChanged) {
      val historyId = generateUuid("price")
      writes.add(
        buildWrite(
          docName = "$prefix/stores/${store.id}/products/$productId/price_history/$historyId",
          fields = buildJsonObject {
            put("storeId", strVal(store.id))
            put("productId", strVal(productId))
            put("sku", strVal(cleanSku))
            put("previousPriceCents", intVal(existingProduct?.unitPriceCents ?: 0L))
            put("newPriceCents", intVal(input.unitPriceCents))
            put("previousCostCents", intVal(existingProduct?.costPriceCents ?: 0L))
            put("newCostCents", intVal(input.costPriceCents))
            put("currencyCode", strVal(cleanCurrency))
            put("reason", strVal(input.priceChangeReason.trim().ifBlank { if (isCreate) "Initial catalog price" else "Price updated" }))
            put("changedByUid", strVal(session.user.uid))
            put("changedByEmail", strVal(session.user.email))
            put("memberUids", strArrayVal(memberUids))
          },
          exists = false,
          serverTimestampFields = listOf("createdAt"),
        )
      )
    }

    // Initial stock initialization audit record when creating with stock
    if (isCreate && stockInitialized) {
      val stockInitId = generateUuid("stock")
      writes.add(
        buildWrite(
          docName = "$prefix/stores/${store.id}/stock_inits/$stockInitId",
          fields = buildJsonObject {
            put("storeId", strVal(store.id))
            put("productId", strVal(productId))
            put("sku", strVal(cleanSku))
            put("quantity", intVal(initialStock.toLong()))
            put("reorderPoint", intVal(input.reorderPoint.toLong()))
            put("location", strVal(input.stockLocation.trim()))
            put("note", strVal(input.stockNote.trim().ifBlank { "Initial stock setup" }))
            put("initializedByUid", strVal(session.user.uid))
            put("initializedByEmail", strVal(session.user.email))
            put("memberUids", strArrayVal(memberUids))
          },
          exists = false,
          serverTimestampFields = listOf("createdAt"),
        )
      )
    }

    commitWrites(cfg, session.idToken, writes)
    val now = currentEpochMillis()
    Product(
      id = productId,
      storeId = store.id,
      sku = cleanSku,
      name = input.name.trim(),
      description = input.description.trim(),
      categoryId = input.categoryId,
      categoryName = input.categoryName,
      brandId = input.brandId,
      brandName = input.brandName,
      barcode = cleanBarcode,
      barcodeFormat = input.barcodeFormat,
      unitPriceCents = input.unitPriceCents,
      wholesalePriceCents = input.wholesalePriceCents,
      costPriceCents = input.costPriceCents,
      currencyCode = cleanCurrency,
      imageUrl = input.imageUrl?.takeIf { it.isNotBlank() },
      initialStockQty = initialStock,
      currentStockQty = stockQty,
      reorderPoint = input.reorderPoint,
      stockLocation = input.stockLocation.trim(),
      stockInitialized = stockInitialized,
      isActive = input.isActive,
      memberUids = memberUids,
      createdAtEpochMs = existingProduct?.createdAtEpochMs ?: now,
      updatedAtEpochMs = now,
    )
  }

  override suspend fun deleteProduct(
    session: AuthSession,
    store: Store,
    product: Product,
  ): AppResult<Unit> = safeCatalogCall("deleteProduct") {
    val cfg = configProvider()
    val prefix = documentPrefix(cfg)
    val writes = listOf(
      buildDelete("$prefix/stores/${store.id}/products/${product.id}"),
      buildDelete("$prefix/stores/${store.id}/barcode_index/${barcodeIndexKey(product.barcode)}"),
      buildDelete("$prefix/stores/${store.id}/sku_index/${skuIndexKey(product.sku)}"),
    )
    commitWrites(cfg, session.idToken, writes)
  }

  override suspend fun lookupProductByBarcode(
    session: AuthSession,
    storeId: String,
    barcode: String,
  ): AppResult<Product?> = safeCatalogCall("lookupProductByBarcode") {
    val cfg = configProvider()
    val key = barcodeIndexKey(barcode)
    val indexResp = httpClient.get("${cfg.firestoreDocumentsRootUrl}/stores/$storeId/barcode_index/$key") {
      header(HttpHeaders.Authorization, "Bearer ${session.idToken}")
    }
    if (indexResp.status.value == 404) return@safeCatalogCall null
    if (!indexResp.status.isSuccess()) {
      throw IllegalStateException("Barcode index lookup failed (${indexResp.status.value})")
    }
    val indexObj = ThsmsJson.parseToJsonElement(indexResp.bodyAsText()).jsonObject
    val productId = indexObj.fieldString("productId").takeIf { it.isNotBlank() } ?: return@safeCatalogCall null
    val prodResp = httpClient.get("${cfg.firestoreDocumentsRootUrl}/stores/$storeId/products/$productId") {
      header(HttpHeaders.Authorization, "Bearer ${session.idToken}")
    }
    if (prodResp.status.value == 404) return@safeCatalogCall null
    if (!prodResp.status.isSuccess()) {
      throw IllegalStateException("Product fetch failed (${prodResp.status.value})")
    }
    ThsmsJson.parseToJsonElement(prodResp.bodyAsText()).jsonObject.toProduct(storeId)
  }

  override suspend fun fetchPriceHistory(
    session: AuthSession,
    store: Store,
    productId: String,
  ): AppResult<List<PriceHistoryEntry>> = safeCatalogCall("fetchPriceHistory") {
    val cfg = configProvider()
    queryMemberCollection(cfg, session, "stores/${store.id}/products/$productId", "price_history")
      .map { it.toPriceHistory(store.id, productId) }
      .sortedByDescending { it.createdAtEpochMs }
  }

  override suspend fun initializeStock(
    session: AuthSession,
    store: Store,
    product: Product,
    quantity: Int,
    reorderPoint: Int,
    location: String,
    note: String,
  ): AppResult<Pair<Product, StockInitializationRecord>> = safeCatalogCall("initializeStock") {
    val cfg = configProvider()
    val prefix = documentPrefix(cfg)
    val memberUids = ensureUidInMembers(store.memberUids, session.user.uid)
    val initId = generateUuid("stock")
    val cleanLocation = location.trim()
    val cleanNote = note.trim().ifBlank { "Stock initialized" }

    val prodUpdate = buildWrite(
      docName = "$prefix/stores/${store.id}/products/${product.id}",
      fields = buildJsonObject {
        put("initialStockQty", intVal(quantity.toLong()))
        put("currentStockQty", intVal(quantity.toLong()))
        put("reorderPoint", intVal(reorderPoint.toLong()))
        put("stockLocation", strVal(cleanLocation))
        put("stockInitialized", boolVal(true))
      },
      exists = true,
      updateMaskPaths = listOf("initialStockQty", "currentStockQty", "reorderPoint", "stockLocation", "stockInitialized"),
      serverTimestampFields = listOf("updatedAt"),
    )
    val stockInitWrite = buildWrite(
      docName = "$prefix/stores/${store.id}/stock_inits/$initId",
      fields = buildJsonObject {
        put("storeId", strVal(store.id))
        put("productId", strVal(product.id))
        put("sku", strVal(product.sku))
        put("quantity", intVal(quantity.toLong()))
        put("reorderPoint", intVal(reorderPoint.toLong()))
        put("location", strVal(cleanLocation))
        put("note", strVal(cleanNote))
        put("initializedByUid", strVal(session.user.uid))
        put("initializedByEmail", strVal(session.user.email))
        put("memberUids", strArrayVal(memberUids))
      },
      exists = false,
      serverTimestampFields = listOf("createdAt"),
    )
    commitWrites(cfg, session.idToken, listOf(prodUpdate, stockInitWrite))

    val now = currentEpochMillis()
    val updatedProduct = product.copy(
      initialStockQty = quantity,
      currentStockQty = quantity,
      reorderPoint = reorderPoint,
      stockLocation = cleanLocation,
      stockInitialized = true,
      updatedAtEpochMs = now,
    )
    val record = StockInitializationRecord(
      id = initId,
      storeId = store.id,
      productId = product.id,
      sku = product.sku,
      quantity = quantity,
      reorderPoint = reorderPoint,
      location = cleanLocation,
      note = cleanNote,
      initializedByUid = session.user.uid,
      initializedByEmail = session.user.email,
      memberUids = memberUids,
      createdAtEpochMs = now,
    )
    updatedProduct to record
  }

  private suspend fun queryMemberCollection(
    cfg: FirebaseEnvironmentConfig,
    session: AuthSession,
    parentDocPath: String,
    collectionId: String,
  ): List<JsonObject> {
    val queryBody = buildJsonObject {
      put(
        "structuredQuery",
        buildJsonObject {
          put("from", buildJsonArray { add(buildJsonObject { put("collectionId", collectionId) }) })
          put(
            "where",
            buildJsonObject {
              put(
                "fieldFilter",
                buildJsonObject {
                  put("field", buildJsonObject { put("fieldPath", "memberUids") })
                  put("op", "ARRAY_CONTAINS")
                  put("value", strVal(session.user.uid))
                }
              )
            }
          )
        }
      )
    }
    val url = "${cfg.firestoreDocumentsRootUrl}/$parentDocPath:runQuery"
    val response = httpClient.post(url) {
      header(HttpHeaders.Authorization, "Bearer ${session.idToken}")
      contentType(ContentType.Application.Json)
      setBody(queryBody)
    }
    val raw = response.bodyAsText()
    if (!response.status.isSuccess()) {
      throw IllegalStateException("Firestore catalog query failed (${response.status.value}): $raw")
    }
    return ThsmsJson.parseToJsonElement(raw).jsonArray.mapNotNull { el ->
      el.jsonObject["document"]?.jsonObject
    }
  }

  private suspend fun commitWrites(
    cfg: FirebaseEnvironmentConfig,
    idToken: String,
    writes: List<JsonObject>,
  ) {
    val url = "${cfg.firestoreDocumentsRootUrl}:commit"
    val response = httpClient.post(url) {
      header(HttpHeaders.Authorization, "Bearer $idToken")
      contentType(ContentType.Application.Json)
      setBody(buildJsonObject { put("writes", JsonArray(writes)) })
    }
    if (!response.status.isSuccess()) {
      throw IllegalStateException("Firestore catalog commit failed (${response.status.value}): ${response.bodyAsText()}")
    }
  }

  private fun documentPrefix(cfg: FirebaseEnvironmentConfig): String =
    "projects/${cfg.projectId}/databases/${cfg.firestoreDatabaseId}/documents"

  private fun barcodeIndexKey(barcode: String): String =
    "bc_${barcode.trim().toFirestoreSafeId()}".take(120)

  private fun skuIndexKey(sku: String): String =
    "sku_${sku.trim().uppercase().toFirestoreSafeId()}".take(120)

  private fun ensureUidInMembers(memberUids: List<String>, uid: String): List<String> =
    if (uid in memberUids) memberUids else memberUids + uid

  private fun buildWrite(
    docName: String,
    fields: JsonObject,
    exists: Boolean?,
    updateMaskPaths: List<String>? = null,
    serverTimestampFields: List<String> = emptyList(),
  ): JsonObject = buildJsonObject {
    put(
      "update",
      buildJsonObject {
        put("name", docName)
        put("fields", fields)
      }
    )
    if (updateMaskPaths != null) {
      put(
        "updateMask",
        buildJsonObject {
          put("fieldPaths", JsonArray(updateMaskPaths.map { JsonPrimitive(it) }))
        }
      )
    }
    if (serverTimestampFields.isNotEmpty()) {
      put(
        "updateTransforms",
        JsonArray(
          serverTimestampFields.map { field ->
            buildJsonObject {
              put("fieldPath", field)
              put("setToServerValue", "REQUEST_TIME")
            }
          }
        )
      )
    }
    if (exists != null) {
      put("currentDocument", buildJsonObject { put("exists", exists) })
    }
  }

  private fun buildDelete(docName: String): JsonObject = buildJsonObject {
    put("delete", docName)
  }

  private suspend inline fun <T> safeCatalogCall(
    opName: String,
    crossinline block: suspend () -> T,
  ): AppResult<T> = safeSuspendCall(
    mapError = { err ->
      val msg = err.message ?: "Catalog error during $opName"
      when {
        err is DuplicateBarcodeException -> AppError.Validation(msg, err)
        msg.contains("ALREADY_EXISTS", ignoreCase = true) || msg.contains("409") ->
          AppError.Validation("This barcode or SKU is already assigned to another product.", err)
        msg.contains("403") || msg.contains("PERMISSION_DENIED", ignoreCase = true) ->
          AppError.Authorization(msg, err)
        msg.contains("401") || msg.contains("UNAUTHENTICATED", ignoreCase = true) ->
          AppError.Authentication(msg, err)
        else -> AppError.Network(msg, err)
      }
    },
    block = block,
  )

  private fun strVal(value: String): JsonObject = buildJsonObject { put("stringValue", value) }
  private fun boolVal(value: Boolean): JsonObject = buildJsonObject { put("booleanValue", value) }
  private fun intVal(value: Long): JsonObject = buildJsonObject { put("integerValue", value.toString()) }
  private fun strArrayVal(values: List<String>): JsonObject = buildJsonObject {
    put("arrayValue", buildJsonObject { put("values", JsonArray(values.map { strVal(it) })) })
  }

  private fun JsonObject.docId(): String =
    this["name"]?.jsonPrimitive?.content?.substringAfterLast('/') ?: ""

  private fun JsonObject.fieldString(key: String): String =
    this["fields"]?.jsonObject?.get(key)?.jsonObject?.get("stringValue")?.jsonPrimitive?.content ?: ""

  private fun JsonObject.fieldBool(key: String, default: Boolean = false): Boolean =
    this["fields"]?.jsonObject?.get(key)?.jsonObject?.get("booleanValue")?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: default

  private fun JsonObject.fieldLong(key: String): Long =
    this["fields"]?.jsonObject?.get(key)?.jsonObject?.get("integerValue")?.jsonPrimitive?.content?.toLongOrNull() ?: 0L

  private fun JsonObject.fieldStringList(key: String): List<String> =
    this["fields"]?.jsonObject?.get(key)?.jsonObject
      ?.get("arrayValue")?.jsonObject
      ?.get("values")?.jsonArray
      ?.mapNotNull { it.jsonObject["stringValue"]?.jsonPrimitive?.content }
      ?: emptyList()

  private fun JsonObject.fieldTimestampMs(key: String): Long {
    val iso = this["fields"]?.jsonObject?.get(key)?.jsonObject?.get("timestampValue")?.jsonPrimitive?.content
      ?: return 0L
    return runCatching { Instant.parse(iso).toEpochMilli() }.getOrDefault(0L)
  }

  private fun JsonObject.toCategory(storeId: String) = ProductCategory(
    id = docId(),
    storeId = fieldString("storeId").ifBlank { storeId },
    name = fieldString("name"),
    code = fieldString("code"),
    description = fieldString("description"),
    memberUids = fieldStringList("memberUids"),
    createdAtEpochMs = fieldTimestampMs("createdAt"),
    updatedAtEpochMs = fieldTimestampMs("updatedAt"),
  )

  private fun JsonObject.toBrand(storeId: String) = Brand(
    id = docId(),
    storeId = fieldString("storeId").ifBlank { storeId },
    name = fieldString("name"),
    code = fieldString("code"),
    memberUids = fieldStringList("memberUids"),
    createdAtEpochMs = fieldTimestampMs("createdAt"),
    updatedAtEpochMs = fieldTimestampMs("updatedAt"),
  )

  private fun JsonObject.toProduct(storeId: String) = Product(
    id = docId(),
    storeId = fieldString("storeId").ifBlank { storeId },
    sku = fieldString("sku"),
    name = fieldString("name"),
    description = fieldString("description"),
    categoryId = fieldString("categoryId"),
    categoryName = fieldString("categoryName"),
    brandId = fieldString("brandId"),
    brandName = fieldString("brandName"),
    barcode = fieldString("barcode"),
    barcodeFormat = BarcodeFormat.fromWire(fieldString("barcodeFormat")),
    unitPriceCents = fieldLong("unitPriceCents"),
    wholesalePriceCents = fieldLong("wholesalePriceCents"),
    costPriceCents = fieldLong("costPriceCents"),
    currencyCode = fieldString("currencyCode").ifBlank { "USD" },
    imageUrl = fieldString("imageUrl").takeIf { it.isNotBlank() },
    initialStockQty = fieldLong("initialStockQty").toInt(),
    currentStockQty = fieldLong("currentStockQty").toInt(),
    reorderPoint = fieldLong("reorderPoint").toInt(),
    stockLocation = fieldString("stockLocation"),
    stockInitialized = fieldBool("stockInitialized", false),
    isActive = fieldBool("isActive", true),
    memberUids = fieldStringList("memberUids"),
    createdAtEpochMs = fieldTimestampMs("createdAt"),
    updatedAtEpochMs = fieldTimestampMs("updatedAt"),
  )

  private fun JsonObject.toPriceHistory(storeId: String, productId: String) = PriceHistoryEntry(
    id = docId(),
    storeId = fieldString("storeId").ifBlank { storeId },
    productId = fieldString("productId").ifBlank { productId },
    sku = fieldString("sku"),
    previousPriceCents = fieldLong("previousPriceCents"),
    newPriceCents = fieldLong("newPriceCents"),
    previousCostCents = fieldLong("previousCostCents"),
    newCostCents = fieldLong("newCostCents"),
    currencyCode = fieldString("currencyCode").ifBlank { "USD" },
    reason = fieldString("reason"),
    changedByUid = fieldString("changedByUid"),
    changedByEmail = fieldString("changedByEmail"),
    memberUids = fieldStringList("memberUids"),
    createdAtEpochMs = fieldTimestampMs("createdAt"),
  )

  private fun JsonObject.toStockInit(storeId: String) = StockInitializationRecord(
    id = docId(),
    storeId = fieldString("storeId").ifBlank { storeId },
    productId = fieldString("productId"),
    sku = fieldString("sku"),
    quantity = fieldLong("quantity").toInt(),
    reorderPoint = fieldLong("reorderPoint").toInt(),
    location = fieldString("location"),
    note = fieldString("note"),
    initializedByUid = fieldString("initializedByUid"),
    initializedByEmail = fieldString("initializedByEmail"),
    memberUids = fieldStringList("memberUids"),
    createdAtEpochMs = fieldTimestampMs("createdAt"),
  )
}

private class DuplicateBarcodeException(override val message: String) : RuntimeException(message)
