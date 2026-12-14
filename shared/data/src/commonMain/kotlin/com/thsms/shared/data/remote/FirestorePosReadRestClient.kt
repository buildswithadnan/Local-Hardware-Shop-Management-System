package com.thsms.shared.data.remote

import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.FirebaseEnvironmentConfig
import com.thsms.shared.core.ThsmsJson
import com.thsms.shared.core.safeSuspendCall
import com.thsms.shared.domain.gateway.PosReadGateway
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.Customer
import com.thsms.shared.domain.model.CustomerLedgerEntry
import com.thsms.shared.domain.model.PaymentMethod
import com.thsms.shared.domain.model.PaymentStatus
import com.thsms.shared.domain.model.PosSyncSnapshot
import com.thsms.shared.domain.model.PricingTier
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.SaleLineItem
import com.thsms.shared.domain.model.SalePaymentInput
import com.thsms.shared.domain.model.SalePaymentRecord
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
 * Strictly read-only Firestore REST v1 client for POS customers, immutable invoices,
 * payment records, and customer credit ledger entries.
 */
class FirestorePosReadRestClient(
  private val httpClient: HttpClient,
  private val configProvider: () -> FirebaseEnvironmentConfig,
) : PosReadGateway {

  override suspend fun fetchPosSnapshot(
    session: AuthSession,
    store: Store,
  ): AppResult<PosSyncSnapshot> = safeSuspendCall(
    mapError = { err ->
      val msg = err.message ?: "Failed to load POS data."
      when {
        msg.contains("403") || msg.contains("PERMISSION_DENIED", ignoreCase = true) ->
          AppError.Authorization(msg, err)
        msg.contains("401") || msg.contains("UNAUTHENTICATED", ignoreCase = true) ->
          AppError.Authentication(msg, err)
        else -> AppError.Network(msg, err)
      }
    },
  ) {
    val cfg = configProvider()
    val parent = "stores/${store.id}"
    val customers = queryMemberCollection(cfg, session, parent, "customers")
      .map { it.toCustomer(store.id) }
      .sortedBy { it.name.lowercase() }
    val invoices = queryMemberCollection(cfg, session, parent, "invoices")
      .map { it.toInvoice(store.id) }
      .sortedByDescending { it.createdAtEpochMs }
    val payments = queryMemberCollection(cfg, session, parent, "payments")
      .map { it.toPayment(store.id) }
      .sortedByDescending { it.createdAtEpochMs }
    val ledgerEntries = queryMemberCollection(cfg, session, parent, "customer_ledger")
      .map { it.toLedgerEntry(store.id) }
      .sortedByDescending { it.createdAtEpochMs }

    PosSyncSnapshot(
      customers = customers,
      invoices = invoices,
      payments = payments,
      ledgerEntries = ledgerEntries,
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
      throw IllegalStateException("Firestore POS query ($collectionId) failed (${response.status.value}): $raw")
    }
    return ThsmsJson.parseToJsonElement(raw).jsonArray.mapNotNull { el ->
      el.jsonObject["document"]?.jsonObject
    }
  }

  private fun JsonObject.docId(): String =
    this["name"]?.jsonPrimitive?.content?.substringAfterLast('/') ?: ""

  private fun JsonObject.fieldString(key: String): String =
    this["fields"]?.jsonObject?.get(key)?.jsonObject?.get("stringValue")?.jsonPrimitive?.content ?: ""

  private fun JsonObject.fieldNullableString(key: String): String? =
    this["fields"]?.jsonObject?.get(key)?.jsonObject?.get("stringValue")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }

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

  private fun JsonObject.toCustomer(storeId: String) = Customer(
    id = docId(),
    storeId = fieldString("storeId").ifBlank { storeId },
    name = fieldString("name"),
    phone = fieldString("phone"),
    email = fieldString("email"),
    address = fieldString("address"),
    defaultPricingTier = PricingTier.fromWire(fieldString("defaultPricingTier")),
    creditLimitCents = fieldLong("creditLimitCents"),
    outstandingBalanceCents = fieldLong("outstandingBalanceCents"),
    totalSpentCents = fieldLong("totalSpentCents"),
    notes = fieldString("notes"),
    isActive = fieldBool("isActive", true),
    memberUids = fieldStringList("memberUids"),
    createdAtEpochMs = fieldTimestampMs("createdAt"),
    updatedAtEpochMs = fieldTimestampMs("updatedAt"),
  )

  private fun JsonObject.toInvoice(storeId: String): SaleInvoice {
    val rawLines = this["fields"]?.jsonObject
      ?.get("lineItems")?.jsonObject
      ?.get("arrayValue")?.jsonObject
      ?.get("values") as? JsonArray
    val lines = rawLines?.mapNotNull { el ->
      val m = el.jsonObject["mapValue"]?.jsonObject ?: return@mapNotNull null
      SaleLineItem(
        productId = m.fieldString("productId"),
        sku = m.fieldString("sku"),
        productName = m.fieldString("productName"),
        unitOfMeasure = UnitOfMeasure.fromWire(m.fieldString("unitOfMeasure")),
        pricingTier = PricingTier.fromWire(m.fieldString("pricingTier")),
        qtyScaled = m.fieldLong("qtyScaled"),
        unitPriceCents = m.fieldLong("unitPriceCents"),
        lineDiscountCents = m.fieldLong("lineDiscountCents"),
        lineSubtotalCents = m.fieldLong("lineSubtotalCents"),
        lineTotalCents = m.fieldLong("lineTotalCents"),
        unitCostCents = m.fieldLong("unitCostCents"),
      )
    }.orEmpty()

    val rawPays = this["fields"]?.jsonObject
      ?.get("payments")?.jsonObject
      ?.get("arrayValue")?.jsonObject
      ?.get("values") as? JsonArray
    val payments = rawPays?.mapNotNull { el ->
      val m = el.jsonObject["mapValue"]?.jsonObject ?: return@mapNotNull null
      SalePaymentInput(
        method = PaymentMethod.fromWire(m.fieldString("method")),
        amountCents = m.fieldLong("amountCents"),
        reference = m.fieldString("reference"),
      )
    }.orEmpty()

    val returnedQtyByProduct = this["fields"]?.jsonObject
      ?.get("returnedQtyByProduct")?.jsonObject
      ?.get("mapValue")?.jsonObject
      ?.get("fields")?.jsonObject
      ?.entries?.associate { (k, v) ->
        k to (v.jsonObject["integerValue"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L)
      }.orEmpty()

    return SaleInvoice(
      id = docId(),
      storeId = fieldString("storeId").ifBlank { storeId },
      branchId = fieldString("branchId"),
      branchName = fieldString("branchName"),
      branchCode = fieldString("branchCode"),
      invoiceNumber = fieldString("invoiceNumber"),
      sequenceNumber = fieldLong("sequenceNumber"),
      customerId = fieldNullableString("customerId"),
      customerName = fieldString("customerName").ifBlank { "Walk-in Customer" },
      customerPhone = fieldString("customerPhone"),
      pricingTier = PricingTier.fromWire(fieldString("pricingTier")),
      lineItems = lines,
      subtotalCents = fieldLong("subtotalCents"),
      discountCents = fieldLong("discountCents"),
      taxCents = fieldLong("taxCents"),
      totalCents = fieldLong("totalCents"),
      paidCents = fieldLong("paidCents"),
      dueCents = fieldLong("dueCents"),
      changeCents = fieldLong("changeCents"),
      currencyCode = fieldString("currencyCode").ifBlank { "USD" },
      paymentStatus = PaymentStatus.fromWire(fieldString("paymentStatus")),
      payments = payments,
      returnedQtyByProduct = returnedQtyByProduct,
      returnedTotalCents = fieldLong("returnedTotalCents"),
      note = fieldString("note"),
      cashierUid = fieldString("cashierUid"),
      cashierEmail = fieldString("cashierEmail"),
      idempotencyKey = fieldString("idempotencyKey"),
      memberUids = fieldStringList("memberUids"),
      createdAtEpochMs = fieldTimestampMs("createdAt"),
      updatedAtEpochMs = fieldTimestampMs("updatedAt"),
    )
  }

  private fun JsonObject.toPayment(storeId: String) = SalePaymentRecord(
    id = docId(),
    storeId = fieldString("storeId").ifBlank { storeId },
    invoiceId = fieldString("invoiceId"),
    invoiceNumber = fieldString("invoiceNumber"),
    customerId = fieldNullableString("customerId"),
    customerName = fieldString("customerName").ifBlank { "Walk-in Customer" },
    method = PaymentMethod.fromWire(fieldString("method")),
    amountCents = fieldLong("amountCents"),
    reference = fieldString("reference"),
    note = fieldString("note"),
    actorUid = fieldString("actorUid"),
    actorEmail = fieldString("actorEmail"),
    memberUids = fieldStringList("memberUids"),
    createdAtEpochMs = fieldTimestampMs("createdAt"),
  )

  private fun JsonObject.toLedgerEntry(storeId: String) = CustomerLedgerEntry(
    id = docId(),
    storeId = fieldString("storeId").ifBlank { storeId },
    customerId = fieldString("customerId"),
    customerName = fieldString("customerName"),
    invoiceId = fieldString("invoiceId"),
    invoiceNumber = fieldString("invoiceNumber"),
    entryType = fieldString("entryType"),
    deltaCents = fieldLong("deltaCents"),
    balanceAfterCents = fieldLong("balanceAfterCents"),
    paymentMethod = fieldString("paymentMethod"),
    reference = fieldString("reference"),
    note = fieldString("note"),
    actorUid = fieldString("actorUid"),
    actorEmail = fieldString("actorEmail"),
    memberUids = fieldStringList("memberUids"),
    createdAtEpochMs = fieldTimestampMs("createdAt"),
  )
}
