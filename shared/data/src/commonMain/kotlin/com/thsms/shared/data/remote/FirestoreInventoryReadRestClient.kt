package com.thsms.shared.data.remote

import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.FirebaseEnvironmentConfig
import com.thsms.shared.core.ThsmsJson
import com.thsms.shared.core.safeSuspendCall
import com.thsms.shared.domain.gateway.InventoryReadGateway
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.Branch
import com.thsms.shared.domain.model.InventoryBalance
import com.thsms.shared.domain.model.InventoryMovement
import com.thsms.shared.domain.model.InventorySyncSnapshot
import com.thsms.shared.domain.model.MovementType
import com.thsms.shared.domain.model.ReconciliationMismatch
import com.thsms.shared.domain.model.ReconciliationReport
import com.thsms.shared.domain.model.StockCountRecord
import com.thsms.shared.domain.model.StockTransferRecord
import com.thsms.shared.domain.model.Store
import com.thsms.shared.domain.model.UnitOfMeasure
import io.ktor.client.HttpClient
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
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.Instant

/**
 * Strictly read-only Firestore REST v1 client for inventory data.
 * Never performs client writes to branches, stock balances, movements, counts, transfers, or reconciliations.
 */
class FirestoreInventoryReadRestClient(
  private val httpClient: HttpClient,
  private val configProvider: () -> FirebaseEnvironmentConfig,
) : InventoryReadGateway {

  override suspend fun fetchInventorySnapshot(
    session: AuthSession,
    store: Store,
  ): AppResult<InventorySyncSnapshot> = safeSuspendCall(
    mapError = { err ->
      val msg = err.message ?: "Failed to load inventory data."
      when {
        msg.contains("403") || msg.contains("PERMISSION_DENIED", ignoreCase = true) -> AppError.Authorization(msg, err)
        msg.contains("401") || msg.contains("UNAUTHENTICATED", ignoreCase = true) -> AppError.Authentication(msg, err)
        else -> AppError.Network(msg, err)
      }
    },
  ) {
    val cfg = configProvider()
    val parent = "stores/${store.id}"
    val branches = queryMemberCollection(cfg, session, parent, "branches")
      .map { it.toBranch(store.id) }
      .sortedWith(compareByDescending<Branch> { it.isDefault }.thenBy { it.name.lowercase() })
    val balances = queryMemberCollection(cfg, session, parent, "inventory_balances")
      .map { it.toBalance(store.id) }
      .sortedBy { it.productName.lowercase() }
    val movements = queryMemberCollection(cfg, session, parent, "inventory_movements")
      .map { it.toMovement(store.id) }
      .sortedByDescending { it.createdAtEpochMs }
    val stockCounts = queryMemberCollection(cfg, session, parent, "stock_counts")
      .map { it.toStockCount(store.id) }
      .sortedByDescending { it.createdAtEpochMs }
    val stockTransfers = queryMemberCollection(cfg, session, parent, "stock_transfers")
      .map { it.toStockTransfer(store.id) }
      .sortedByDescending { it.createdAtEpochMs }
    val reconciliations = queryMemberCollection(cfg, session, parent, "inventory_reconciliations")
      .map { it.toReconciliation(store.id) }
      .sortedByDescending { it.createdAtEpochMs }

    InventorySyncSnapshot(
      branches = branches,
      balances = balances,
      movements = movements,
      stockCounts = stockCounts,
      stockTransfers = stockTransfers,
      reconciliations = reconciliations,
    )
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
                  put("value", buildJsonObject { put("stringValue", session.user.uid) })
                },
              )
            },
          )
        },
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
      throw IllegalStateException("Firestore inventory query ($collectionId) failed (${response.status.value}): $raw")
    }
    return ThsmsJson.parseToJsonElement(raw).jsonArray.mapNotNull { el ->
      el.jsonObject["document"]?.jsonObject
    }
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

  private fun JsonObject.toBranch(storeId: String) = Branch(
    id = docId(),
    storeId = fieldString("storeId").ifBlank { storeId },
    code = fieldString("code"),
    name = fieldString("name"),
    address = fieldString("address"),
    isDefault = fieldBool("isDefault", false),
    isActive = fieldBool("isActive", true),
    memberUids = fieldStringList("memberUids"),
    createdAtEpochMs = fieldTimestampMs("createdAt"),
    updatedAtEpochMs = fieldTimestampMs("updatedAt"),
  )

  private fun JsonObject.toBalance(storeId: String) = InventoryBalance(
    id = docId(),
    storeId = fieldString("storeId").ifBlank { storeId },
    branchId = fieldString("branchId"),
    branchName = fieldString("branchName"),
    productId = fieldString("productId"),
    sku = fieldString("sku"),
    productName = fieldString("productName"),
    unitOfMeasure = UnitOfMeasure.fromWire(fieldString("unitOfMeasure")),
    onHandScaled = fieldLong("onHandScaled"),
    reservedScaled = fieldLong("reservedScaled"),
    damagedScaled = fieldLong("damagedScaled"),
    reorderPointScaled = fieldLong("reorderPointScaled"),
    weightedAvgCostCents = fieldLong("weightedAvgCostCents"),
    valuationCents = fieldLong("valuationCents"),
    currencyCode = fieldString("currencyCode").ifBlank { "USD" },
    isLowStock = fieldBool("isLowStock", false),
    version = fieldLong("version"),
    lastMovementId = fieldString("lastMovementId"),
    memberUids = fieldStringList("memberUids"),
    createdAtEpochMs = fieldTimestampMs("createdAt"),
    updatedAtEpochMs = fieldTimestampMs("updatedAt"),
  )

  private fun JsonObject.toMovement(storeId: String) = InventoryMovement(
    id = docId(),
    storeId = fieldString("storeId").ifBlank { storeId },
    branchId = fieldString("branchId"),
    branchName = fieldString("branchName"),
    productId = fieldString("productId"),
    sku = fieldString("sku"),
    productName = fieldString("productName"),
    unitOfMeasure = UnitOfMeasure.fromWire(fieldString("unitOfMeasure")),
    type = MovementType.fromWire(fieldString("type")),
    deltaScaled = fieldLong("deltaScaled"),
    balanceBeforeScaled = fieldLong("balanceBeforeScaled"),
    balanceAfterScaled = fieldLong("balanceAfterScaled"),
    unitCostCents = fieldLong("unitCostCents"),
    wacBeforeCents = fieldLong("wacBeforeCents"),
    wacAfterCents = fieldLong("wacAfterCents"),
    totalValueDeltaCents = fieldLong("totalValueDeltaCents"),
    currencyCode = fieldString("currencyCode").ifBlank { "USD" },
    referenceId = fieldString("referenceId"),
    reason = fieldString("reason"),
    note = fieldString("note"),
    actorUid = fieldString("actorUid"),
    actorEmail = fieldString("actorEmail"),
    idempotencyKey = fieldString("idempotencyKey"),
    memberUids = fieldStringList("memberUids"),
    createdAtEpochMs = fieldTimestampMs("createdAt"),
  )

  private fun JsonObject.toStockCount(storeId: String) = StockCountRecord(
    id = docId(),
    storeId = fieldString("storeId").ifBlank { storeId },
    branchId = fieldString("branchId"),
    branchName = fieldString("branchName"),
    productId = fieldString("productId"),
    sku = fieldString("sku"),
    productName = fieldString("productName"),
    unitOfMeasure = UnitOfMeasure.fromWire(fieldString("unitOfMeasure")),
    expectedScaled = fieldLong("expectedScaled"),
    countedScaled = fieldLong("countedScaled"),
    varianceScaled = fieldLong("varianceScaled"),
    unitCostCents = fieldLong("unitCostCents"),
    varianceValueCents = fieldLong("varianceValueCents"),
    currencyCode = fieldString("currencyCode").ifBlank { "USD" },
    note = fieldString("note"),
    movementId = fieldString("movementId"),
    actorUid = fieldString("actorUid"),
    actorEmail = fieldString("actorEmail"),
    memberUids = fieldStringList("memberUids"),
    createdAtEpochMs = fieldTimestampMs("createdAt"),
  )

  private fun JsonObject.toStockTransfer(storeId: String) = StockTransferRecord(
    id = docId(),
    storeId = fieldString("storeId").ifBlank { storeId },
    fromBranchId = fieldString("fromBranchId"),
    fromBranchName = fieldString("fromBranchName"),
    toBranchId = fieldString("toBranchId"),
    toBranchName = fieldString("toBranchName"),
    productId = fieldString("productId"),
    sku = fieldString("sku"),
    productName = fieldString("productName"),
    unitOfMeasure = UnitOfMeasure.fromWire(fieldString("unitOfMeasure")),
    qtyScaled = fieldLong("qtyScaled"),
    unitCostCents = fieldLong("unitCostCents"),
    totalValueCents = fieldLong("totalValueCents"),
    currencyCode = fieldString("currencyCode").ifBlank { "USD" },
    note = fieldString("note"),
    outMovementId = fieldString("outMovementId"),
    inMovementId = fieldString("inMovementId"),
    actorUid = fieldString("actorUid"),
    actorEmail = fieldString("actorEmail"),
    memberUids = fieldStringList("memberUids"),
    createdAtEpochMs = fieldTimestampMs("createdAt"),
  )

  private fun JsonObject.toReconciliation(storeId: String): ReconciliationReport {
    val rawDiscrepancies = this["fields"]?.jsonObject
      ?.get("discrepancies")?.jsonObject
      ?.get("arrayValue")?.jsonObject
      ?.get("values") as? JsonArray
    val discrepancies = rawDiscrepancies?.mapNotNull { el ->
      val m = el.jsonObject["mapValue"]?.jsonObject ?: return@mapNotNull null
      ReconciliationMismatch(
        productId = m.fieldString("productId"),
        sku = m.fieldString("sku"),
        productName = m.fieldString("productName"),
        balanceOnHandScaled = m.fieldLong("balanceOnHandScaled"),
        ledgerSumScaled = m.fieldLong("ledgerSumScaled"),
        deltaScaled = m.fieldLong("deltaScaled"),
        expectedValuationCents = m.fieldLong("expectedValuationCents"),
        recordedValuationCents = m.fieldLong("recordedValuationCents"),
      )
    }.orEmpty()

    return ReconciliationReport(
      id = docId(),
      storeId = fieldString("storeId").ifBlank { storeId },
      branchId = fieldString("branchId"),
      branchName = fieldString("branchName"),
      checkedBalanceCount = fieldLong("checkedBalanceCount").toInt(),
      checkedMovementCount = fieldLong("checkedMovementCount").toInt(),
      isClean = fieldBool("isClean", true),
      discrepancies = discrepancies,
      actorUid = fieldString("actorUid"),
      actorEmail = fieldString("actorEmail"),
      memberUids = fieldStringList("memberUids"),
      createdAtEpochMs = fieldTimestampMs("createdAt"),
    )
  }
}
