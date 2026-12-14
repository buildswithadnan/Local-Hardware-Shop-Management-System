package com.example.firebase

import android.content.Context
import androidx.annotation.Keep
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.currentEpochMillis
import com.thsms.shared.core.generateUuid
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await

@Keep
@IgnoreExtraProperties
data class FirestoreCategoryDoc(
  @DocumentId val id: String = "",
  val storeId: String = "",
  val name: String = "",
  val code: String = "",
  val description: String = "",
  val memberUids: List<String> = emptyList(),
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirestoreBrandDoc(
  @DocumentId val id: String = "",
  val storeId: String = "",
  val name: String = "",
  val code: String = "",
  val memberUids: List<String> = emptyList(),
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirestoreProductDoc(
  @DocumentId val id: String = "",
  val storeId: String = "",
  val sku: String = "",
  val name: String = "",
  val description: String = "",
  val categoryId: String = "",
  val categoryName: String = "",
  val brandId: String = "",
  val brandName: String = "",
  val barcode: String = "",
  val barcodeFormat: String = "CODE_128",
  val unitPriceCents: Long = 0L,
  val wholesalePriceCents: Long = 0L,
  val costPriceCents: Long = 0L,
  val currencyCode: String = "USD",
  val imageUrl: String? = null,
  val initialStockQty: Long = 0L,
  val currentStockQty: Long = 0L,
  val reorderPoint: Long = 0L,
  val stockLocation: String = "",
  val stockInitialized: Boolean = false,
  val isActive: Boolean = true,
  val memberUids: List<String> = emptyList(),
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirestorePriceHistoryDoc(
  @DocumentId val id: String = "",
  val storeId: String = "",
  val productId: String = "",
  val sku: String = "",
  val previousPriceCents: Long = 0L,
  val newPriceCents: Long = 0L,
  val previousCostCents: Long = 0L,
  val newCostCents: Long = 0L,
  val currencyCode: String = "USD",
  val reason: String = "",
  val changedByUid: String = "",
  val changedByEmail: String = "",
  val memberUids: List<String> = emptyList(),
  @ServerTimestamp val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirestoreStockInitDoc(
  @DocumentId val id: String = "",
  val storeId: String = "",
  val productId: String = "",
  val sku: String = "",
  val quantity: Long = 0L,
  val reorderPoint: Long = 0L,
  val location: String = "",
  val note: String = "",
  val initializedByUid: String = "",
  val initializedByEmail: String = "",
  val memberUids: List<String> = emptyList(),
  @ServerTimestamp val createdAt: Timestamp? = null,
)

class AndroidCatalogFirestoreGateway(
  private val db: FirebaseFirestore,
) : CatalogGateway {
  constructor(context: Context) : this(
    FirebaseFirestore.getInstance(
      context.applicationContext.getString(R.string.firestore_database_id)
    )
  )

  private fun requireUserId(): String =
    Firebase.auth.currentUser?.uid
      ?: throw IllegalStateException("User must be signed in before accessing catalog data.")

  override suspend fun fetchCatalogSnapshot(
    session: AuthSession,
    store: Store,
  ): AppResult<CatalogSyncSnapshot> {
    val uid = runCatching { requireUserId() }.getOrElse {
      return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated"))
    }
    val storeRef = db.collection("stores").document(store.id)
    return try {
      coroutineScope {
        val catDeferred = async {
          storeRef.collection("categories").whereArrayContains("memberUids", uid).get().await()
        }
        val brandDeferred = async {
          storeRef.collection("brands").whereArrayContains("memberUids", uid).get().await()
        }
        val prodDeferred = async {
          storeRef.collection("products").whereArrayContains("memberUids", uid).get().await()
        }
        val stockDeferred = async {
          storeRef.collection("stock_inits").whereArrayContains("memberUids", uid).get().await()
        }

        val categories = catDeferred.await()
          .toObjects(FirestoreCategoryDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          .map { it.toDomain(store.id) }
          .sortedBy { it.name.lowercase() }
        val brands = brandDeferred.await()
          .toObjects(FirestoreBrandDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          .map { it.toDomain(store.id) }
          .sortedBy { it.name.lowercase() }
        val products = prodDeferred.await()
          .toObjects(FirestoreProductDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          .map { it.toDomain(store.id) }
          .sortedByDescending { it.updatedAtEpochMs }
        val stockInits = stockDeferred.await()
          .toObjects(FirestoreStockInitDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          .map { it.toDomain(store.id) }
          .sortedByDescending { it.createdAtEpochMs }

        AppResult.Success(
          CatalogSyncSnapshot(
            categories = categories,
            brands = brands,
            products = products,
            stockInitializations = stockInits,
          )
        )
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.LIST, "stores/${store.id}/products")
      AppResult.Failure(mapException(e))
    }
  }

  override suspend fun upsertCategory(
    session: AuthSession,
    store: Store,
    categoryId: String?,
    name: String,
    code: String,
    description: String,
  ): AppResult<ProductCategory> {
    val uid = runCatching { requireUserId() }.getOrElse {
      return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated"))
    }
    val id = categoryId ?: generateUuid("cat")
    val cleanName = name.trim()
    val cleanCode = code.trim().uppercase()
    val cleanDesc = description.trim()
    val memberUids = (store.memberUids + uid).distinct()
    val ref = db.collection("stores").document(store.id).collection("categories").document(id)
    return try {
      if (categoryId == null) {
        ref.set(
          mapOf(
            "storeId" to store.id,
            "name" to cleanName,
            "code" to cleanCode,
            "description" to cleanDesc,
            "memberUids" to memberUids,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp(),
          )
        ).await()
      } else {
        ref.update(
          mapOf(
            "name" to cleanName,
            "code" to cleanCode,
            "description" to cleanDesc,
            "memberUids" to memberUids,
            "updatedAt" to FieldValue.serverTimestamp(),
          )
        ).await()
      }
      val now = currentEpochMillis()
      AppResult.Success(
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
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, ref.path)
      AppResult.Failure(mapException(e))
    }
  }

  override suspend fun deleteCategory(
    session: AuthSession,
    store: Store,
    categoryId: String,
  ): AppResult<Unit> {
    runCatching { requireUserId() }.getOrElse {
      return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated"))
    }
    val ref = db.collection("stores").document(store.id).collection("categories").document(categoryId)
    return try {
      ref.delete().await()
      AppResult.Success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.DELETE, ref.path)
      AppResult.Failure(mapException(e))
    }
  }

  override suspend fun upsertBrand(
    session: AuthSession,
    store: Store,
    brandId: String?,
    name: String,
    code: String,
  ): AppResult<Brand> {
    val uid = runCatching { requireUserId() }.getOrElse {
      return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated"))
    }
    val id = brandId ?: generateUuid("brand")
    val cleanName = name.trim()
    val cleanCode = code.trim().uppercase()
    val memberUids = (store.memberUids + uid).distinct()
    val ref = db.collection("stores").document(store.id).collection("brands").document(id)
    return try {
      if (brandId == null) {
        ref.set(
          mapOf(
            "storeId" to store.id,
            "name" to cleanName,
            "code" to cleanCode,
            "memberUids" to memberUids,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp(),
          )
        ).await()
      } else {
        ref.update(
          mapOf(
            "name" to cleanName,
            "code" to cleanCode,
            "memberUids" to memberUids,
            "updatedAt" to FieldValue.serverTimestamp(),
          )
        ).await()
      }
      val now = currentEpochMillis()
      AppResult.Success(
        Brand(
          id = id,
          storeId = store.id,
          name = cleanName,
          code = cleanCode,
          memberUids = memberUids,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, ref.path)
      AppResult.Failure(mapException(e))
    }
  }

  override suspend fun deleteBrand(
    session: AuthSession,
    store: Store,
    brandId: String,
  ): AppResult<Unit> {
    runCatching { requireUserId() }.getOrElse {
      return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated"))
    }
    val ref = db.collection("stores").document(store.id).collection("brands").document(brandId)
    return try {
      ref.delete().await()
      AppResult.Success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.DELETE, ref.path)
      AppResult.Failure(mapException(e))
    }
  }

  override suspend fun isBarcodeAvailable(
    session: AuthSession,
    storeId: String,
    barcode: String,
    excludingProductId: String?,
  ): AppResult<Boolean> {
    runCatching { requireUserId() }.getOrElse {
      return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated"))
    }
    val key = barcodeIndexKey(barcode)
    val ref = db.collection("stores").document(storeId).collection("barcode_index").document(key)
    return try {
      val snap = ref.get().await()
      if (!snap.exists()) {
        AppResult.Success(true)
      } else {
        val ownerProductId = snap.getString("productId")
        AppResult.Success(excludingProductId != null && ownerProductId == excludingProductId)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.GET, ref.path)
      AppResult.Failure(mapException(e))
    }
  }

  override suspend fun upsertProduct(
    session: AuthSession,
    store: Store,
    input: ProductUpsertInput,
    existingProduct: Product?,
  ): AppResult<Product> {
    val uid = runCatching { requireUserId() }.getOrElse {
      return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated"))
    }
    val storeRef = db.collection("stores").document(store.id)
    val isCreate = existingProduct == null
    val productId = existingProduct?.id ?: generateUuid("prod")
    val cleanSku = input.sku.trim().uppercase()
    val cleanBarcode = input.barcode.trim()
    val cleanCurrency = input.currencyCode.trim().uppercase()
    val memberUids = (store.memberUids + uid).distinct()
    val barcodeKey = barcodeIndexKey(cleanBarcode)
    val skuKey = skuIndexKey(cleanSku)
    val productRef = storeRef.collection("products").document(productId)
    val barcodeIndexRef = storeRef.collection("barcode_index").document(barcodeKey)
    val skuIndexRef = storeRef.collection("sku_index").document(skuKey)

    return try {
      val savedProduct = db.runTransaction { tx ->
        val existingDoc = if (!isCreate) tx.get(productRef) else null
        val oldBarcode = existingDoc?.getString("barcode") ?: existingProduct?.barcode
        val oldSku = existingDoc?.getString("sku") ?: existingProduct?.sku
        val oldUnitPrice = existingDoc?.getLong("unitPriceCents") ?: existingProduct?.unitPriceCents ?: 0L
        val oldCostPrice = existingDoc?.getLong("costPriceCents") ?: existingProduct?.costPriceCents ?: 0L
        val initialStock = existingDoc?.getLong("initialStockQty")?.toInt()
          ?: existingProduct?.initialStockQty
          ?: input.initialStockQty
        val currentStock = existingDoc?.getLong("currentStockQty")?.toInt()
          ?: existingProduct?.currentStockQty
          ?: input.initialStockQty
        val stockInitialized = existingDoc?.getBoolean("stockInitialized")
          ?: existingProduct?.stockInitialized
          ?: (input.initialStockQty > 0 || input.stockLocation.isNotBlank())

        val bcSnap = tx.get(barcodeIndexRef)
        if (bcSnap.exists() && bcSnap.getString("productId") != productId) {
          throw DuplicateCatalogConflictException("Barcode '$cleanBarcode' is already assigned to another product.")
        }

        val skuSnap = tx.get(skuIndexRef)
        if (skuSnap.exists() && skuSnap.getString("productId") != productId) {
          throw DuplicateCatalogConflictException("SKU '$cleanSku' is already assigned to another product.")
        }

        val productPayload = buildMap<String, Any> {
          put("storeId", store.id)
          put("sku", cleanSku)
          put("name", input.name.trim())
          put("description", input.description.trim())
          put("categoryId", input.categoryId)
          put("categoryName", input.categoryName)
          put("brandId", input.brandId)
          put("brandName", input.brandName)
          put("barcode", cleanBarcode)
          put("barcodeFormat", input.barcodeFormat.wireName)
          put("unitPriceCents", input.unitPriceCents)
          put("wholesalePriceCents", input.wholesalePriceCents)
          put("costPriceCents", input.costPriceCents)
          put("currencyCode", cleanCurrency)
          val cleanImageUrl = input.imageUrl?.takeIf { it.isNotBlank() }
          if (cleanImageUrl != null) {
            put("imageUrl", cleanImageUrl)
          }
          put("initialStockQty", initialStock)
          put("currentStockQty", currentStock)
          put("reorderPoint", input.reorderPoint)
          put("stockLocation", input.stockLocation.trim())
          put("stockInitialized", stockInitialized)
          put("isActive", input.isActive)
          put("memberUids", memberUids)
          put("updatedAt", FieldValue.serverTimestamp())
          if (isCreate) {
            put("createdAt", FieldValue.serverTimestamp())
          }
        }

        if (isCreate) {
          tx.set(productRef, productPayload)
        } else {
          tx.update(productRef, productPayload)
        }

        if (!oldBarcode.isNullOrBlank() && oldBarcode != cleanBarcode) {
          tx.delete(storeRef.collection("barcode_index").document(barcodeIndexKey(oldBarcode)))
        }
        val barcodeIndexPayload = buildMap<String, Any> {
          put("storeId", store.id)
          put("barcode", cleanBarcode)
          put("barcodeFormat", input.barcodeFormat.wireName)
          put("productId", productId)
          put("sku", cleanSku)
          put("memberUids", memberUids)
          put("updatedAt", FieldValue.serverTimestamp())
          if (!bcSnap.exists()) {
            put("createdAt", FieldValue.serverTimestamp())
          }
        }
        if (bcSnap.exists()) {
          tx.update(barcodeIndexRef, barcodeIndexPayload)
        } else {
          tx.set(barcodeIndexRef, barcodeIndexPayload)
        }

        if (!oldSku.isNullOrBlank() && oldSku != cleanSku) {
          tx.delete(storeRef.collection("sku_index").document(skuIndexKey(oldSku)))
        }
        val skuIndexPayload = buildMap<String, Any> {
          put("storeId", store.id)
          put("sku", cleanSku)
          put("productId", productId)
          put("memberUids", memberUids)
          put("updatedAt", FieldValue.serverTimestamp())
          if (!skuSnap.exists()) {
            put("createdAt", FieldValue.serverTimestamp())
          }
        }
        if (skuSnap.exists()) {
          tx.update(skuIndexRef, skuIndexPayload)
        } else {
          tx.set(skuIndexRef, skuIndexPayload)
        }

        val priceChanged = isCreate || oldUnitPrice != input.unitPriceCents || oldCostPrice != input.costPriceCents
        if (priceChanged) {
          val phRef = productRef.collection("price_history").document(generateUuid("price"))
          tx.set(
            phRef,
            mapOf(
              "storeId" to store.id,
              "productId" to productId,
              "sku" to cleanSku,
              "previousPriceCents" to oldUnitPrice,
              "newPriceCents" to input.unitPriceCents,
              "previousCostCents" to oldCostPrice,
              "newCostCents" to input.costPriceCents,
              "currencyCode" to cleanCurrency,
              "reason" to input.priceChangeReason.trim().ifBlank { if (isCreate) "Initial catalog price" else "Price updated" },
              "changedByUid" to uid,
              "changedByEmail" to session.user.email,
              "memberUids" to memberUids,
              "createdAt" to FieldValue.serverTimestamp(),
            )
          )
        }

        if (isCreate && stockInitialized) {
          val siRef = storeRef.collection("stock_inits").document(generateUuid("stock"))
          tx.set(
            siRef,
            mapOf(
              "storeId" to store.id,
              "productId" to productId,
              "sku" to cleanSku,
              "quantity" to initialStock,
              "reorderPoint" to input.reorderPoint,
              "location" to input.stockLocation.trim(),
              "note" to input.stockNote.trim().ifBlank { "Initial stock setup" },
              "initializedByUid" to uid,
              "initializedByEmail" to session.user.email,
              "memberUids" to memberUids,
              "createdAt" to FieldValue.serverTimestamp(),
            )
          )
        }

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
          currentStockQty = currentStock,
          reorderPoint = input.reorderPoint,
          stockLocation = input.stockLocation.trim(),
          stockInitialized = stockInitialized,
          isActive = input.isActive,
          memberUids = memberUids,
          createdAtEpochMs = existingProduct?.createdAtEpochMs ?: now,
          updatedAtEpochMs = now,
        )
      }.await()

      AppResult.Success(savedProduct)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, productRef.path)
      AppResult.Failure(mapException(e))
    }
  }

  override suspend fun deleteProduct(
    session: AuthSession,
    store: Store,
    product: Product,
  ): AppResult<Unit> {
    runCatching { requireUserId() }.getOrElse {
      return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated"))
    }
    val storeRef = db.collection("stores").document(store.id)
    val prodRef = storeRef.collection("products").document(product.id)
    return try {
      val batch = db.batch()
      batch.delete(prodRef)
      batch.delete(storeRef.collection("barcode_index").document(barcodeIndexKey(product.barcode)))
      batch.delete(storeRef.collection("sku_index").document(skuIndexKey(product.sku)))
      batch.commit().await()
      AppResult.Success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.DELETE, prodRef.path)
      AppResult.Failure(mapException(e))
    }
  }

  override suspend fun lookupProductByBarcode(
    session: AuthSession,
    storeId: String,
    barcode: String,
  ): AppResult<Product?> {
    val uid = runCatching { requireUserId() }.getOrElse {
      return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated"))
    }
    val clean = barcode.trim()
    val storeRef = db.collection("stores").document(storeId)
    val indexRef = storeRef.collection("barcode_index").document(barcodeIndexKey(clean))
    return try {
      val indexSnap = indexRef.get().await()
      val productId = if (indexSnap.exists()) indexSnap.getString("productId") else null
      if (!productId.isNullOrBlank()) {
        val prodSnap = storeRef.collection("products").document(productId).get().await()
        if (prodSnap.exists()) {
          val doc = prodSnap.toObject(
            FirestoreProductDoc::class.java,
            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
          )
          return AppResult.Success(doc?.toDomain(storeId))
        }
      }
      val fallbackSnap = storeRef.collection("products")
        .whereArrayContains("memberUids", uid)
        .whereEqualTo("barcode", clean)
        .limit(1)
        .get()
        .await()
      val doc = fallbackSnap.toObjects(
        FirestoreProductDoc::class.java,
        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
      ).firstOrNull()
      AppResult.Success(doc?.toDomain(storeId))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.GET, indexRef.path)
      AppResult.Failure(mapException(e))
    }
  }

  override suspend fun fetchPriceHistory(
    session: AuthSession,
    store: Store,
    productId: String,
  ): AppResult<List<PriceHistoryEntry>> {
    val uid = runCatching { requireUserId() }.getOrElse {
      return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated"))
    }
    val path = "stores/${store.id}/products/$productId/price_history"
    return try {
      val snap = db.collection("stores").document(store.id)
        .collection("products").document(productId)
        .collection("price_history")
        .whereArrayContains("memberUids", uid)
        .get()
        .await()
      val entries = snap.toObjects(
        FirestorePriceHistoryDoc::class.java,
        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
      ).map { it.toDomain(store.id, productId) }
        .sortedByDescending { it.createdAtEpochMs }
      AppResult.Success(entries)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.LIST, path)
      AppResult.Failure(mapException(e))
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
    val uid = runCatching { requireUserId() }.getOrElse {
      return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated"))
    }
    val storeRef = db.collection("stores").document(store.id)
    val prodRef = storeRef.collection("products").document(product.id)
    val initId = generateUuid("stock")
    val initRef = storeRef.collection("stock_inits").document(initId)
    val memberUids = (store.memberUids + uid).distinct()
    val cleanLocation = location.trim()
    val cleanNote = note.trim().ifBlank { "Stock initialized" }

    return try {
      val batch = db.batch()
      batch.update(
        prodRef,
        mapOf(
          "initialStockQty" to quantity,
          "currentStockQty" to quantity,
          "reorderPoint" to reorderPoint,
          "stockLocation" to cleanLocation,
          "stockInitialized" to true,
          "updatedAt" to FieldValue.serverTimestamp(),
        ),
      )
      batch.set(
        initRef,
        mapOf(
          "storeId" to store.id,
          "productId" to product.id,
          "sku" to product.sku,
          "quantity" to quantity,
          "reorderPoint" to reorderPoint,
          "location" to cleanLocation,
          "note" to cleanNote,
          "initializedByUid" to uid,
          "initializedByEmail" to session.user.email,
          "memberUids" to memberUids,
          "createdAt" to FieldValue.serverTimestamp(),
        ),
      )
      batch.commit().await()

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
        initializedByUid = uid,
        initializedByEmail = session.user.email,
        memberUids = memberUids,
        createdAtEpochMs = now,
      )
      AppResult.Success(updatedProduct to record)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, prodRef.path)
      AppResult.Failure(mapException(e))
    }
  }

  private fun barcodeIndexKey(barcode: String): String =
    "bc_${barcode.trim().toFirestoreSafeId()}".take(120)

  private fun skuIndexKey(sku: String): String =
    "sku_${sku.trim().uppercase().toFirestoreSafeId()}".take(120)

  private fun mapException(e: Exception): AppError {
    val msg = e.localizedMessage ?: "Firestore catalog operation failed"
    return when {
      e is DuplicateCatalogConflictException -> AppError.Validation(msg, e)
      e is FirebaseFirestoreException && e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ->
        AppError.Authorization(msg, e)
      e is FirebaseFirestoreException && e.code == FirebaseFirestoreException.Code.ALREADY_EXISTS ->
        AppError.Validation("Barcode or SKU is already registered to another product.", e)
      else -> AppError.Network(msg, e)
    }
  }

  private fun FirestoreCategoryDoc.toDomain(storeId: String) = ProductCategory(
    id = id,
    storeId = this.storeId.ifBlank { storeId },
    name = name,
    code = code,
    description = description,
    memberUids = memberUids,
    createdAtEpochMs = createdAt?.toDate()?.time ?: 0L,
    updatedAtEpochMs = updatedAt?.toDate()?.time ?: 0L,
  )

  private fun FirestoreBrandDoc.toDomain(storeId: String) = Brand(
    id = id,
    storeId = this.storeId.ifBlank { storeId },
    name = name,
    code = code,
    memberUids = memberUids,
    createdAtEpochMs = createdAt?.toDate()?.time ?: 0L,
    updatedAtEpochMs = updatedAt?.toDate()?.time ?: 0L,
  )

  private fun FirestoreProductDoc.toDomain(storeId: String) = Product(
    id = id,
    storeId = this.storeId.ifBlank { storeId },
    sku = sku,
    name = name,
    description = description,
    categoryId = categoryId,
    categoryName = categoryName,
    brandId = brandId,
    brandName = brandName,
    barcode = barcode,
    barcodeFormat = BarcodeFormat.fromWire(barcodeFormat),
    unitPriceCents = unitPriceCents,
    wholesalePriceCents = wholesalePriceCents,
    costPriceCents = costPriceCents,
    currencyCode = currencyCode.ifBlank { "USD" },
    imageUrl = imageUrl?.takeIf { it.isNotBlank() },
    initialStockQty = initialStockQty.toInt(),
    currentStockQty = currentStockQty.toInt(),
    reorderPoint = reorderPoint.toInt(),
    stockLocation = stockLocation,
    stockInitialized = stockInitialized,
    isActive = isActive,
    memberUids = memberUids,
    createdAtEpochMs = createdAt?.toDate()?.time ?: 0L,
    updatedAtEpochMs = updatedAt?.toDate()?.time ?: 0L,
  )

  private fun FirestorePriceHistoryDoc.toDomain(storeId: String, productId: String) = PriceHistoryEntry(
    id = id,
    storeId = this.storeId.ifBlank { storeId },
    productId = this.productId.ifBlank { productId },
    sku = sku,
    previousPriceCents = previousPriceCents,
    newPriceCents = newPriceCents,
    previousCostCents = previousCostCents,
    newCostCents = newCostCents,
    currencyCode = currencyCode.ifBlank { "USD" },
    reason = reason,
    changedByUid = changedByUid,
    changedByEmail = changedByEmail,
    memberUids = memberUids,
    createdAtEpochMs = createdAt?.toDate()?.time ?: 0L,
  )

  private fun FirestoreStockInitDoc.toDomain(storeId: String) = StockInitializationRecord(
    id = id,
    storeId = this.storeId.ifBlank { storeId },
    productId = productId,
    sku = sku,
    quantity = quantity.toInt(),
    reorderPoint = reorderPoint.toInt(),
    location = location,
    note = note,
    initializedByUid = initializedByUid,
    initializedByEmail = initializedByEmail,
    memberUids = memberUids,
    createdAtEpochMs = createdAt?.toDate()?.time ?: 0L,
  )
}

private class DuplicateCatalogConflictException(override val message: String) : RuntimeException(message)
