package com.thsms.shared.data.remote

import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.FirebaseEnvironmentConfig
import com.thsms.shared.core.ThsmsJson
import com.thsms.shared.core.safeSuspendCall
import com.thsms.shared.domain.gateway.CloudFunctionsGateway
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.BarcodeFormat
import com.thsms.shared.domain.model.Branch
import com.thsms.shared.domain.model.CashbookEntry
import com.thsms.shared.domain.model.CloseDailyRegisterRequest
import com.thsms.shared.domain.model.CreatePurchaseOrderRequest
import com.thsms.shared.domain.model.CreatePurchaseReturnRequest
import com.thsms.shared.domain.model.CreateSaleRequest
import com.thsms.shared.domain.model.CreateSalesReturnRequest
import com.thsms.shared.domain.model.CreateSupplierInvoiceRequest
import com.thsms.shared.domain.model.CsvImportRowError
import com.thsms.shared.domain.model.CsvImportSummary
import com.thsms.shared.domain.model.Customer
import com.thsms.shared.domain.model.CustomerLedgerEntry
import com.thsms.shared.domain.model.DailyClosingRecord
import com.thsms.shared.domain.model.ExpenseRecord
import com.thsms.shared.domain.model.InventoryBalance
import com.thsms.shared.domain.model.InventoryMovement
import com.thsms.shared.domain.model.MovementType
import com.thsms.shared.domain.model.PaymentAllocationInput
import com.thsms.shared.domain.model.PaymentMethod
import com.thsms.shared.domain.model.PaymentStatus
import com.thsms.shared.domain.model.PricingTier
import com.thsms.shared.domain.model.Product
import com.thsms.shared.domain.model.ProductUpsertInput
import com.thsms.shared.domain.model.PurchaseOrder
import com.thsms.shared.domain.model.PurchaseReturnRecord
import com.thsms.shared.domain.model.ReceivePurchaseOrderRequest
import com.thsms.shared.domain.model.ReconciliationMismatch
import com.thsms.shared.domain.model.ReconciliationReport
import com.thsms.shared.domain.model.RecordCashbookAdjustmentRequest
import com.thsms.shared.domain.model.RecordExpenseRequest
import com.thsms.shared.domain.model.RecordSupplierPaymentRequest
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.SaleLineItem
import com.thsms.shared.domain.model.SalePaymentInput
import com.thsms.shared.domain.model.SalesReturnRecord
import com.thsms.shared.domain.model.StockCountRecord
import com.thsms.shared.domain.model.StockInitializationRecord
import com.thsms.shared.domain.model.StockTransferRecord
import com.thsms.shared.domain.model.Store
import com.thsms.shared.domain.model.Supplier
import com.thsms.shared.domain.model.SupplierInvoice
import com.thsms.shared.domain.model.SupplierLedgerEntry
import com.thsms.shared.domain.model.SupplierPaymentRecord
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
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

@Serializable
private data class CallableRequestEnvelope<T>(val data: T)

@Serializable
private data class AllocateSkuPayload(
  val storeId: String,
  val storeCode: String,
  val categoryCode: String?,
  val brandCode: String?,
  val productName: String,
)

@Serializable
private data class LookupBarcodePayload(
  val storeId: String,
  val barcode: String,
)

@Serializable
private data class InitStockPayload(
  val storeId: String,
  val productId: String,
  val quantity: Int,
  val reorderPoint: Int,
  val location: String,
  val note: String,
)

/**
 * Authenticated Firebase Cloud Functions v2 (HTTPS Callable protocol) REST client
 * shared across Android and Windows Compose Desktop via Ktor.
 */
class FirebaseFunctionsRestClient(
  private val httpClient: HttpClient,
  private val configProvider: () -> FirebaseEnvironmentConfig,
) : CloudFunctionsGateway {

  override suspend fun allocateSku(
    session: AuthSession,
    storeId: String,
    storeCode: String,
    categoryCode: String?,
    brandCode: String?,
    productName: String,
  ): AppResult<String> = callFunction(
    session = session,
    functionName = "allocateSku",
    payload = ThsmsJson.encodeToJsonElement(
      AllocateSkuPayload(
        storeId = storeId,
        storeCode = storeCode,
        categoryCode = categoryCode,
        brandCode = brandCode,
        productName = productName,
      )
    ),
  ) { resultObj ->
    val sku = resultObj["sku"]?.jsonPrimitive?.content.orEmpty()
    if (sku.isBlank()) throw IllegalStateException("Cloud Function returned empty SKU.")
    sku
  }

  override suspend fun upsertProductWithBarcodeCheck(
    session: AuthSession,
    store: Store,
    input: ProductUpsertInput,
  ): AppResult<Product> {
    val payload = buildJsonObject {
      put("storeId", store.id)
      put("product", ThsmsJson.encodeToJsonElement(input))
    }
    return callFunction(
      session = session,
      functionName = "upsertProductWithBarcodeCheck",
      payload = payload,
    ) { resultObj ->
      resultObj["product"]?.jsonObject?.toDomainProduct(store.id)
        ?: throw IllegalStateException("Cloud Function response missing product object.")
    }
  }

  override suspend fun lookupProductByBarcode(
    session: AuthSession,
    storeId: String,
    barcode: String,
  ): AppResult<Product?> = callFunction(
    session = session,
    functionName = "lookupProductByBarcode",
    payload = ThsmsJson.encodeToJsonElement(LookupBarcodePayload(storeId = storeId, barcode = barcode)),
  ) { resultObj ->
    val productEl = resultObj["product"]
    if (productEl == null || productEl !is JsonObject) null else productEl.toDomainProduct(storeId)
  }

  override suspend fun importCatalogCsvBatch(
    session: AuthSession,
    store: Store,
    rows: List<ProductUpsertInput>,
  ): AppResult<CsvImportSummary> {
    val payload = buildJsonObject {
      put("storeId", store.id)
      put("rows", ThsmsJson.encodeToJsonElement(rows))
    }
    return callFunction(
      session = session,
      functionName = "importCatalogCsv",
      payload = payload,
    ) { resultObj ->
      val errors = (resultObj["errors"] as? JsonArray)?.mapNotNull { el ->
        val obj = el as? JsonObject ?: return@mapNotNull null
        CsvImportRowError(
          rowNumber = obj["rowNumber"]?.jsonPrimitive?.intOrNull ?: 0,
          identifier = obj["identifier"]?.jsonPrimitive?.content ?: "",
          reason = obj["reason"]?.jsonPrimitive?.content ?: "",
        )
      }.orEmpty()
      CsvImportSummary(
        createdCount = resultObj["createdCount"]?.jsonPrimitive?.intOrNull ?: 0,
        updatedCount = resultObj["updatedCount"]?.jsonPrimitive?.intOrNull ?: 0,
        skippedCount = resultObj["skippedCount"]?.jsonPrimitive?.intOrNull ?: 0,
        errors = errors,
      )
    }
  }

  override suspend fun initializeProductStock(
    session: AuthSession,
    storeId: String,
    productId: String,
    quantity: Int,
    reorderPoint: Int,
    location: String,
    note: String,
  ): AppResult<Pair<Product, StockInitializationRecord>> = callFunction(
    session = session,
    functionName = "initializeProductStock",
    payload = ThsmsJson.encodeToJsonElement(
      InitStockPayload(
        storeId = storeId,
        productId = productId,
        quantity = quantity,
        reorderPoint = reorderPoint,
        location = location,
        note = note,
      )
    ),
  ) { resultObj ->
    val product = resultObj["product"]?.jsonObject?.toDomainProduct(storeId)
      ?: throw IllegalStateException("Cloud Function response missing updated product.")
    val stockObj = resultObj["stockRecord"]?.jsonObject
      ?: throw IllegalStateException("Cloud Function response missing stock initialization record.")
    val stockRecord = StockInitializationRecord(
      id = stockObj["id"]?.jsonPrimitive?.content.orEmpty(),
      storeId = stockObj["storeId"]?.jsonPrimitive?.content ?: storeId,
      productId = stockObj["productId"]?.jsonPrimitive?.content ?: productId,
      sku = stockObj["sku"]?.jsonPrimitive?.content ?: product.sku,
      quantity = stockObj["quantity"]?.jsonPrimitive?.intOrNull ?: quantity,
      reorderPoint = stockObj["reorderPoint"]?.jsonPrimitive?.intOrNull ?: reorderPoint,
      location = stockObj["location"]?.jsonPrimitive?.content ?: location,
      note = stockObj["note"]?.jsonPrimitive?.content ?: note,
      initializedByUid = stockObj["initializedByUid"]?.jsonPrimitive?.content ?: session.user.uid,
      initializedByEmail = stockObj["initializedByEmail"]?.jsonPrimitive?.content ?: session.user.email,
      memberUids = product.memberUids,
      createdAtEpochMs = stockObj["createdAtEpochMs"]?.jsonPrimitive?.longOrNull ?: 0L,
    )
    product to stockRecord
  }

  override suspend fun upsertBranch(
    session: AuthSession,
    store: Store,
    branchId: String?,
    code: String,
    name: String,
    address: String,
    isDefault: Boolean,
    isActive: Boolean,
  ): AppResult<Branch> = callFunction(
    session = session,
    functionName = "upsertBranch",
    payload = buildJsonObject {
      put("storeId", store.id)
      if (!branchId.isNullOrBlank()) put("branchId", branchId)
      put("code", code)
      put("name", name)
      put("address", address)
      put("isDefault", isDefault)
      put("isActive", isActive)
    },
  ) { resultObj ->
    resultObj["branch"]?.jsonObject?.toDomainBranch(store.id)
      ?: throw IllegalStateException("Cloud Function response missing branch object.")
  }

  override suspend fun receiveInventoryStock(
    session: AuthSession,
    store: Store,
    branchId: String,
    productId: String,
    qtyScaled: Long,
    unitCostCents: Long,
    reorderPointScaled: Long?,
    unitOfMeasure: UnitOfMeasure,
    note: String,
    idempotencyKey: String,
  ): AppResult<Pair<InventoryBalance, InventoryMovement>> = callFunction(
    session = session,
    functionName = "receiveInventoryStock",
    payload = buildJsonObject {
      put("storeId", store.id)
      put("branchId", branchId)
      put("productId", productId)
      put("qtyScaled", qtyScaled)
      put("unitCostCents", unitCostCents)
      if (reorderPointScaled != null) put("reorderPointScaled", reorderPointScaled)
      put("unitOfMeasure", unitOfMeasure.code)
      put("note", note)
      put("idempotencyKey", idempotencyKey)
    },
  ) { resultObj ->
    val balance = resultObj["balance"]?.jsonObject?.toDomainBalance(store.id)
      ?: throw IllegalStateException("Cloud Function response missing inventory balance.")
    val movement = resultObj["movement"]?.jsonObject?.toDomainMovement(store.id)
      ?: throw IllegalStateException("Cloud Function response missing inventory movement.")
    balance to movement
  }

  override suspend fun adjustInventoryStock(
    session: AuthSession,
    store: Store,
    branchId: String,
    productId: String,
    deltaScaled: Long,
    unitOfMeasure: UnitOfMeasure,
    reason: String,
    note: String,
    idempotencyKey: String,
  ): AppResult<Pair<InventoryBalance, InventoryMovement>> = callFunction(
    session = session,
    functionName = "adjustInventoryStock",
    payload = buildJsonObject {
      put("storeId", store.id)
      put("branchId", branchId)
      put("productId", productId)
      put("deltaScaled", deltaScaled)
      put("unitOfMeasure", unitOfMeasure.code)
      put("reason", reason)
      put("note", note)
      put("idempotencyKey", idempotencyKey)
    },
  ) { resultObj ->
    val balance = resultObj["balance"]?.jsonObject?.toDomainBalance(store.id)
      ?: throw IllegalStateException("Cloud Function response missing inventory balance.")
    val movement = resultObj["movement"]?.jsonObject?.toDomainMovement(store.id)
      ?: throw IllegalStateException("Cloud Function response missing inventory movement.")
    balance to movement
  }

  override suspend fun recordDamagedStock(
    session: AuthSession,
    store: Store,
    branchId: String,
    productId: String,
    qtyScaled: Long,
    deductFromOnHand: Boolean,
    unitOfMeasure: UnitOfMeasure,
    reason: String,
    note: String,
    idempotencyKey: String,
  ): AppResult<Pair<InventoryBalance, InventoryMovement>> = callFunction(
    session = session,
    functionName = "recordDamagedStock",
    payload = buildJsonObject {
      put("storeId", store.id)
      put("branchId", branchId)
      put("productId", productId)
      put("qtyScaled", qtyScaled)
      put("deductFromOnHand", deductFromOnHand)
      put("unitOfMeasure", unitOfMeasure.code)
      put("reason", reason)
      put("note", note)
      put("idempotencyKey", idempotencyKey)
    },
  ) { resultObj ->
    val balance = resultObj["balance"]?.jsonObject?.toDomainBalance(store.id)
      ?: throw IllegalStateException("Cloud Function response missing inventory balance.")
    val movement = resultObj["movement"]?.jsonObject?.toDomainMovement(store.id)
      ?: throw IllegalStateException("Cloud Function response missing inventory movement.")
    balance to movement
  }

  override suspend fun submitStockCount(
    session: AuthSession,
    store: Store,
    branchId: String,
    productId: String,
    countedScaled: Long,
    unitOfMeasure: UnitOfMeasure,
    note: String,
    idempotencyKey: String,
  ): AppResult<Triple<InventoryBalance, StockCountRecord, InventoryMovement?>> = callFunction(
    session = session,
    functionName = "submitStockCount",
    payload = buildJsonObject {
      put("storeId", store.id)
      put("branchId", branchId)
      put("productId", productId)
      put("countedScaled", countedScaled)
      put("unitOfMeasure", unitOfMeasure.code)
      put("note", note)
      put("idempotencyKey", idempotencyKey)
    },
  ) { resultObj ->
    val balance = resultObj["balance"]?.jsonObject?.toDomainBalance(store.id)
      ?: throw IllegalStateException("Cloud Function response missing inventory balance.")
    val countRecord = resultObj["stockCount"]?.jsonObject?.toDomainStockCount(store.id)
      ?: throw IllegalStateException("Cloud Function response missing stock count record.")
    val movement = (resultObj["movement"] as? JsonObject)?.toDomainMovement(store.id)
    Triple(balance, countRecord, movement)
  }

  override suspend fun transferInventoryStock(
    session: AuthSession,
    store: Store,
    fromBranchId: String,
    toBranchId: String,
    productId: String,
    qtyScaled: Long,
    note: String,
    idempotencyKey: String,
  ): AppResult<Triple<StockTransferRecord, InventoryBalance, InventoryBalance>> = callFunction(
    session = session,
    functionName = "transferInventoryStock",
    payload = buildJsonObject {
      put("storeId", store.id)
      put("fromBranchId", fromBranchId)
      put("toBranchId", toBranchId)
      put("productId", productId)
      put("qtyScaled", qtyScaled)
      put("note", note)
      put("idempotencyKey", idempotencyKey)
    },
  ) { resultObj ->
    val transfer = resultObj["transfer"]?.jsonObject?.toDomainTransfer(store.id)
      ?: throw IllegalStateException("Cloud Function response missing transfer record.")
    val fromBal = resultObj["fromBalance"]?.jsonObject?.toDomainBalance(store.id)
      ?: throw IllegalStateException("Cloud Function response missing source balance.")
    val toBal = resultObj["toBalance"]?.jsonObject?.toDomainBalance(store.id)
      ?: throw IllegalStateException("Cloud Function response missing destination balance.")
    Triple(transfer, fromBal, toBal)
  }

  override suspend fun reconcileBranchInventory(
    session: AuthSession,
    store: Store,
    branchId: String,
  ): AppResult<ReconciliationReport> = callFunction(
    session = session,
    functionName = "reconcileBranchInventory",
    payload = buildJsonObject {
      put("storeId", store.id)
      put("branchId", branchId)
    },
  ) { resultObj ->
    resultObj["report"]?.jsonObject?.toDomainReconciliation(store.id)
      ?: throw IllegalStateException("Cloud Function response missing reconciliation report.")
  }

  override suspend fun upsertCustomer(
    session: AuthSession,
    store: Store,
    customerId: String?,
    name: String,
    phone: String,
    email: String,
    address: String,
    defaultPricingTier: PricingTier,
    creditLimitCents: Long,
    notes: String,
    isActive: Boolean,
  ): AppResult<Customer> = callFunction(
    session = session,
    functionName = "upsertCustomer",
    payload = buildJsonObject {
      put("storeId", store.id)
      if (!customerId.isNullOrBlank()) put("customerId", customerId)
      put("name", name)
      put("phone", phone)
      put("email", email)
      put("address", address)
      put("defaultPricingTier", defaultPricingTier.name)
      put("creditLimitCents", creditLimitCents)
      put("notes", notes)
      put("isActive", isActive)
    },
  ) { resultObj ->
    resultObj["customer"]?.jsonObject?.toDomainCustomer(store.id)
      ?: throw IllegalStateException("Cloud Function response missing customer object.")
  }

  override suspend fun createSale(
    session: AuthSession,
    store: Store,
    request: CreateSaleRequest,
  ): AppResult<SaleInvoice> = callFunction(
    session = session,
    functionName = "createSale",
    payload = buildJsonObject {
      put("storeId", store.id)
      put("branchId", request.branchId)
      if (!request.customerId.isNullOrBlank()) put("customerId", request.customerId)
      put("pricingTier", request.pricingTier.name)
      put("lines", ThsmsJson.encodeToJsonElement(request.lines))
      put("orderDiscountCents", request.orderDiscountCents)
      put("taxCents", request.taxCents)
      put("payments", ThsmsJson.encodeToJsonElement(request.payments))
      put("allowCredit", request.allowCredit)
      put("note", request.note)
      put("idempotencyKey", request.idempotencyKey)
    },
  ) { resultObj ->
    resultObj["invoice"]?.jsonObject?.toDomainInvoice(store.id)
      ?: throw IllegalStateException("Cloud Function response missing invoice object.")
  }

  override suspend fun recordCustomerPayment(
    session: AuthSession,
    store: Store,
    customerId: String,
    invoiceId: String?,
    amountCents: Long,
    method: PaymentMethod,
    reference: String,
    note: String,
    idempotencyKey: String,
    allocations: List<PaymentAllocationInput>,
  ): AppResult<Triple<Customer, CustomerLedgerEntry, SaleInvoice?>> = callFunction(
    session = session,
    functionName = "recordCustomerPayment",
    payload = buildJsonObject {
      put("storeId", store.id)
      put("customerId", customerId)
      if (!invoiceId.isNullOrBlank()) put("invoiceId", invoiceId)
      put("amountCents", amountCents)
      put("method", method.name)
      put("reference", reference)
      put("note", note)
      put("idempotencyKey", idempotencyKey)
      if (allocations.isNotEmpty()) {
        put("allocations", ThsmsJson.encodeToJsonElement(allocations))
      }
    },
  ) { resultObj ->
    val customer = resultObj["customer"]?.jsonObject?.toDomainCustomer(store.id)
      ?: throw IllegalStateException("Cloud Function response missing updated customer.")
    val ledgerEntry = resultObj["ledgerEntry"]?.jsonObject?.toDomainLedgerEntry(store.id)
      ?: throw IllegalStateException("Cloud Function response missing customer ledger entry.")
    val invoice = (resultObj["invoice"] as? JsonObject)?.toDomainInvoice(store.id)
    Triple(customer, ledgerEntry, invoice)
  }

  // --- Phase 5: Suppliers, Purchasing, Returns, Expenses, Cashbook & Daily Closing ---

  override suspend fun upsertSupplier(
    session: AuthSession,
    store: Store,
    supplierId: String?,
    name: String,
    contactName: String,
    phone: String,
    email: String,
    address: String,
    taxId: String,
    paymentTermsDays: Int,
    notes: String,
    isActive: Boolean,
  ): AppResult<Supplier> = callFunction(
    session = session,
    functionName = "upsertSupplier",
    payload = buildJsonObject {
      put("storeId", store.id)
      if (!supplierId.isNullOrBlank()) put("supplierId", supplierId)
      put("name", name)
      put("contactName", contactName)
      put("phone", phone)
      put("email", email)
      put("address", address)
      put("taxId", taxId)
      put("paymentTermsDays", paymentTermsDays)
      put("notes", notes)
      put("isActive", isActive)
    },
  ) { resultObj ->
    resultObj["supplier"]?.jsonObject?.toDomainSupplier(store.id)
      ?: throw IllegalStateException("Cloud Function response missing supplier.")
  }

  override suspend fun createPurchaseOrder(
    session: AuthSession,
    store: Store,
    request: CreatePurchaseOrderRequest,
  ): AppResult<PurchaseOrder> = callFunction(
    session = session,
    functionName = "createPurchaseOrder",
    payload = buildJsonObject {
      put("storeId", store.id)
      put("branchId", request.branchId)
      put("supplierId", request.supplierId)
      put("lines", ThsmsJson.encodeToJsonElement(request.lines))
      put("taxCents", request.taxCents)
      put("note", request.note)
      put("idempotencyKey", request.idempotencyKey)
    },
  ) { resultObj ->
    resultObj["purchaseOrder"]?.jsonObject?.toDomainPurchaseOrder(store.id)
      ?: throw IllegalStateException("Cloud Function response missing purchaseOrder.")
  }

  override suspend fun receivePurchaseOrder(
    session: AuthSession,
    store: Store,
    request: ReceivePurchaseOrderRequest,
  ): AppResult<Pair<PurchaseOrder, SupplierInvoice?>> = callFunction(
    session = session,
    functionName = "receivePurchaseOrder",
    payload = buildJsonObject {
      put("storeId", store.id)
      put("purchaseOrderId", request.purchaseOrderId)
      put("lines", ThsmsJson.encodeToJsonElement(request.lines))
      put("autoCreateInvoice", request.autoCreateInvoice)
      put("vendorInvoiceNumber", request.vendorInvoiceNumber)
      put("invoiceTaxCents", request.invoiceTaxCents)
      put("note", request.note)
      put("idempotencyKey", request.idempotencyKey)
    },
  ) { resultObj ->
    val po = resultObj["purchaseOrder"]?.jsonObject?.toDomainPurchaseOrder(store.id)
      ?: throw IllegalStateException("Cloud Function response missing purchaseOrder.")
    val inv = (resultObj["supplierInvoice"] as? JsonObject)?.toDomainSupplierInvoice(store.id)
    po to inv
  }

  override suspend fun cancelPurchaseOrder(
    session: AuthSession,
    store: Store,
    purchaseOrderId: String,
    reason: String,
  ): AppResult<PurchaseOrder> = callFunction(
    session = session,
    functionName = "cancelPurchaseOrder",
    payload = buildJsonObject {
      put("storeId", store.id)
      put("purchaseOrderId", purchaseOrderId)
      put("reason", reason)
    },
  ) { resultObj ->
    resultObj["purchaseOrder"]?.jsonObject?.toDomainPurchaseOrder(store.id)
      ?: throw IllegalStateException("Cloud Function response missing purchaseOrder.")
  }

  override suspend fun createSupplierInvoice(
    session: AuthSession,
    store: Store,
    request: CreateSupplierInvoiceRequest,
  ): AppResult<Triple<SupplierInvoice, Supplier, SupplierLedgerEntry>> = callFunction(
    session = session,
    functionName = "createSupplierInvoice",
    payload = buildJsonObject {
      put("storeId", store.id)
      put("branchId", request.branchId)
      put("supplierId", request.supplierId)
      if (!request.purchaseOrderId.isNullOrBlank()) put("purchaseOrderId", request.purchaseOrderId)
      put("vendorInvoiceNumber", request.vendorInvoiceNumber)
      put("subtotalCents", request.subtotalCents)
      put("taxCents", request.taxCents)
      put("note", request.note)
      put("idempotencyKey", request.idempotencyKey)
    },
  ) { resultObj ->
    val inv = resultObj["supplierInvoice"]?.jsonObject?.toDomainSupplierInvoice(store.id)
      ?: throw IllegalStateException("Cloud Function response missing supplierInvoice.")
    val sup = resultObj["supplier"]?.jsonObject?.toDomainSupplier(store.id)
      ?: throw IllegalStateException("Cloud Function response missing supplier.")
    val led = resultObj["ledgerEntry"]?.jsonObject?.toDomainSupplierLedger(store.id)
      ?: throw IllegalStateException("Cloud Function response missing ledgerEntry.")
    Triple(inv, sup, led)
  }

  override suspend fun recordSupplierPayment(
    session: AuthSession,
    store: Store,
    request: RecordSupplierPaymentRequest,
  ): AppResult<Triple<SupplierPaymentRecord, Supplier, SupplierLedgerEntry>> = callFunction(
    session = session,
    functionName = "recordSupplierPayment",
    payload = buildJsonObject {
      put("storeId", store.id)
      put("branchId", request.branchId)
      put("supplierId", request.supplierId)
      put("amountCents", request.amountCents)
      put("method", request.method.name)
      put("reference", request.reference)
      if (request.allocations.isNotEmpty()) {
        put("allocations", ThsmsJson.encodeToJsonElement(request.allocations))
      }
      put("autoAllocateFifo", request.autoAllocateFifo)
      put("note", request.note)
      put("idempotencyKey", request.idempotencyKey)
    },
  ) { resultObj ->
    val pay = resultObj["supplierPayment"]?.jsonObject?.toDomainSupplierPayment(store.id)
      ?: throw IllegalStateException("Cloud Function response missing supplierPayment.")
    val sup = resultObj["supplier"]?.jsonObject?.toDomainSupplier(store.id)
      ?: throw IllegalStateException("Cloud Function response missing supplier.")
    val led = resultObj["ledgerEntry"]?.jsonObject?.toDomainSupplierLedger(store.id)
      ?: throw IllegalStateException("Cloud Function response missing ledgerEntry.")
    Triple(pay, sup, led)
  }

  override suspend fun createSalesReturn(
    session: AuthSession,
    store: Store,
    request: CreateSalesReturnRequest,
  ): AppResult<SalesReturnRecord> = callFunction(
    session = session,
    functionName = "createSalesReturn",
    payload = buildJsonObject {
      put("storeId", store.id)
      put("invoiceId", request.invoiceId)
      put("lines", ThsmsJson.encodeToJsonElement(request.lines))
      put("refundMethod", request.refundMethod.name)
      put("reference", request.reference)
      put("reason", request.reason)
      put("note", request.note)
      put("idempotencyKey", request.idempotencyKey)
    },
  ) { resultObj ->
    resultObj["salesReturn"]?.jsonObject?.toDomainSalesReturn(store.id)
      ?: throw IllegalStateException("Cloud Function response missing salesReturn.")
  }

  override suspend fun createPurchaseReturn(
    session: AuthSession,
    store: Store,
    request: CreatePurchaseReturnRequest,
  ): AppResult<PurchaseReturnRecord> = callFunction(
    session = session,
    functionName = "createPurchaseReturn",
    payload = buildJsonObject {
      put("storeId", store.id)
      put("purchaseOrderId", request.purchaseOrderId)
      if (!request.supplierInvoiceId.isNullOrBlank()) put("supplierInvoiceId", request.supplierInvoiceId)
      put("lines", ThsmsJson.encodeToJsonElement(request.lines))
      put("refundMethod", request.refundMethod.name)
      put("reference", request.reference)
      put("reason", request.reason)
      put("note", request.note)
      put("idempotencyKey", request.idempotencyKey)
    },
  ) { resultObj ->
    resultObj["purchaseReturn"]?.jsonObject?.toDomainPurchaseReturn(store.id)
      ?: throw IllegalStateException("Cloud Function response missing purchaseReturn.")
  }

  override suspend fun recordExpense(
    session: AuthSession,
    store: Store,
    request: RecordExpenseRequest,
  ): AppResult<Pair<ExpenseRecord, CashbookEntry>> = callFunction(
    session = session,
    functionName = "recordExpense",
    payload = buildJsonObject {
      put("storeId", store.id)
      put("branchId", request.branchId)
      put("category", request.category.name)
      put("vendorName", request.vendorName)
      put("description", request.description)
      put("amountCents", request.amountCents)
      put("paymentMethod", request.paymentMethod.name)
      put("reference", request.reference)
      put("idempotencyKey", request.idempotencyKey)
    },
  ) { resultObj ->
    val exp = resultObj["expense"]?.jsonObject?.toDomainExpense(store.id)
      ?: throw IllegalStateException("Cloud Function response missing expense.")
    val cb = resultObj["cashbookEntry"]?.jsonObject?.toDomainCashbookEntry(store.id)
      ?: throw IllegalStateException("Cloud Function response missing cashbookEntry.")
    exp to cb
  }

  override suspend fun recordCashbookAdjustment(
    session: AuthSession,
    store: Store,
    request: RecordCashbookAdjustmentRequest,
  ): AppResult<CashbookEntry> = callFunction(
    session = session,
    functionName = "recordCashbookAdjustment",
    payload = buildJsonObject {
      put("storeId", store.id)
      put("branchId", request.branchId)
      put("entryType", request.entryType.name)
      put("method", request.method.name)
      put("amountCents", request.amountCents)
      put("transactionReference", request.transactionReference)
      put("counterpartyName", request.counterpartyName)
      put("note", request.note)
      if (request.businessDate.isNotBlank()) put("businessDate", request.businessDate)
      put("idempotencyKey", request.idempotencyKey)
    },
  ) { resultObj ->
    resultObj["cashbookEntry"]?.jsonObject?.toDomainCashbookEntry(store.id)
      ?: throw IllegalStateException("Cloud Function response missing cashbookEntry.")
  }

  override suspend fun closeDailyRegister(
    session: AuthSession,
    store: Store,
    request: CloseDailyRegisterRequest,
  ): AppResult<DailyClosingRecord> = callFunction(
    session = session,
    functionName = "closeDailyRegister",
    payload = buildJsonObject {
      put("storeId", store.id)
      put("branchId", request.branchId)
      put("businessDate", request.businessDate)
      put("openingCashCents", request.openingCashCents)
      put("countedCashCents", request.countedCashCents)
      put("note", request.note)
      put("idempotencyKey", request.idempotencyKey)
    },
  ) { resultObj ->
    resultObj["dailyClosing"]?.jsonObject?.toDomainDailyClosing(store.id)
      ?: throw IllegalStateException("Cloud Function response missing dailyClosing.")
  }

  private suspend fun <R> callFunction(
    session: AuthSession,
    functionName: String,
    payload: JsonElement,
    decode: (JsonObject) -> R,
  ): AppResult<R> = safeSuspendCall(
    mapError = { err -> mapFunctionError(err) },
  ) {
    val cfg = configProvider()
    val url = cfg.cloudFunctionUrl(functionName)
    val envelope = buildJsonObject {
      put("data", payload)
    }
    val response = httpClient.post(url) {
      header(HttpHeaders.Authorization, "Bearer ${session.idToken}")
      contentType(ContentType.Application.Json)
      setBody(envelope)
    }
    val raw = response.bodyAsText()
    val root = runCatching { ThsmsJson.parseToJsonElement(raw).jsonObject }.getOrNull()
    val errorObj = root?.get("error") as? JsonObject
    if (!response.status.isSuccess() || errorObj != null) {
      val statusCode = errorObj?.get("status")?.jsonPrimitive?.content ?: response.status.value.toString()
      val message = errorObj?.get("message")?.jsonPrimitive?.content
        ?: "Cloud Function $functionName failed (${response.status.value})"
      throw CloudFunctionHttpException(response.status.value, statusCode, message)
    }
    val resultEl = root?.get("result") ?: root?.get("data")
      ?: throw IllegalStateException("Cloud Function $functionName returned an empty result.")
    decode(resultEl.jsonObject)
  }

  private fun mapFunctionError(err: Throwable): AppError {
    if (err is CloudFunctionHttpException) {
      return when {
        err.statusCode.equals("ALREADY_EXISTS", ignoreCase = true) ||
          err.statusCode.equals("INVALID_ARGUMENT", ignoreCase = true) ||
          err.statusCode.equals("FAILED_PRECONDITION", ignoreCase = true) ->
          AppError.Validation(err.message, err)
        err.statusCode.equals("PERMISSION_DENIED", ignoreCase = true) || err.httpStatus == 403 ->
          AppError.Authorization(err.message, err)
        err.statusCode.equals("UNAUTHENTICATED", ignoreCase = true) || err.httpStatus == 401 ->
          AppError.Authentication(err.message, err)
        err.httpStatus == 404 || err.statusCode.equals("NOT_FOUND", ignoreCase = true) ||
          err.statusCode.equals("UNIMPLEMENTED", ignoreCase = true) ->
          AppError.NotFound(err.message, err)
        else -> AppError.Network(err.message, err)
      }
    }
    return AppError.Network(err.message ?: "Cloud Function request failed", err)
  }

  private fun JsonObject.toDomainProduct(defaultStoreId: String): Product = Product(
    id = this["id"]?.jsonPrimitive?.content.orEmpty(),
    storeId = this["storeId"]?.jsonPrimitive?.content ?: defaultStoreId,
    sku = this["sku"]?.jsonPrimitive?.content.orEmpty(),
    name = this["name"]?.jsonPrimitive?.content.orEmpty(),
    description = this["description"]?.jsonPrimitive?.content.orEmpty(),
    categoryId = this["categoryId"]?.jsonPrimitive?.content.orEmpty(),
    categoryName = this["categoryName"]?.jsonPrimitive?.content.orEmpty(),
    brandId = this["brandId"]?.jsonPrimitive?.content.orEmpty(),
    brandName = this["brandName"]?.jsonPrimitive?.content.orEmpty(),
    barcode = this["barcode"]?.jsonPrimitive?.content.orEmpty(),
    barcodeFormat = BarcodeFormat.fromWire(this["barcodeFormat"]?.jsonPrimitive?.content),
    unitPriceCents = this["unitPriceCents"]?.jsonPrimitive?.longOrNull ?: 0L,
    wholesalePriceCents = this["wholesalePriceCents"]?.jsonPrimitive?.longOrNull ?: 0L,
    costPriceCents = this["costPriceCents"]?.jsonPrimitive?.longOrNull ?: 0L,
    currencyCode = this["currencyCode"]?.jsonPrimitive?.content ?: "USD",
    imageUrl = this["imageUrl"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() },
    initialStockQty = this["initialStockQty"]?.jsonPrimitive?.intOrNull ?: 0,
    currentStockQty = this["currentStockQty"]?.jsonPrimitive?.intOrNull ?: 0,
    reorderPoint = this["reorderPoint"]?.jsonPrimitive?.intOrNull ?: 0,
    stockLocation = this["stockLocation"]?.jsonPrimitive?.content.orEmpty(),
    stockInitialized = this["stockInitialized"]?.jsonPrimitive?.booleanOrNull ?: false,
    isActive = this["isActive"]?.jsonPrimitive?.booleanOrNull ?: true,
    memberUids = (this["memberUids"] as? JsonArray)
      ?.mapNotNull { (it as? JsonPrimitive)?.content }
      .orEmpty(),
    createdAtEpochMs = this["createdAtEpochMs"]?.jsonPrimitive?.longOrNull ?: 0L,
    updatedAtEpochMs = this["updatedAtEpochMs"]?.jsonPrimitive?.longOrNull ?: 0L,
  )

  private fun JsonObject.toDomainBranch(defaultStoreId: String) = Branch(
    id = this["id"]?.jsonPrimitive?.content.orEmpty(),
    storeId = this["storeId"]?.jsonPrimitive?.content ?: defaultStoreId,
    code = this["code"]?.jsonPrimitive?.content.orEmpty(),
    name = this["name"]?.jsonPrimitive?.content.orEmpty(),
    address = this["address"]?.jsonPrimitive?.content.orEmpty(),
    isDefault = this["isDefault"]?.jsonPrimitive?.booleanOrNull ?: false,
    isActive = this["isActive"]?.jsonPrimitive?.booleanOrNull ?: true,
    memberUids = (this["memberUids"] as? JsonArray)
      ?.mapNotNull { (it as? JsonPrimitive)?.content }
      .orEmpty(),
    createdAtEpochMs = this["createdAtEpochMs"]?.jsonPrimitive?.longOrNull ?: 0L,
    updatedAtEpochMs = this["updatedAtEpochMs"]?.jsonPrimitive?.longOrNull ?: 0L,
  )

  private fun JsonObject.toDomainBalance(defaultStoreId: String) = InventoryBalance(
    id = this["id"]?.jsonPrimitive?.content.orEmpty(),
    storeId = this["storeId"]?.jsonPrimitive?.content ?: defaultStoreId,
    branchId = this["branchId"]?.jsonPrimitive?.content.orEmpty(),
    branchName = this["branchName"]?.jsonPrimitive?.content.orEmpty(),
    productId = this["productId"]?.jsonPrimitive?.content.orEmpty(),
    sku = this["sku"]?.jsonPrimitive?.content.orEmpty(),
    productName = this["productName"]?.jsonPrimitive?.content.orEmpty(),
    unitOfMeasure = UnitOfMeasure.fromWire(this["unitOfMeasure"]?.jsonPrimitive?.content),
    onHandScaled = this["onHandScaled"]?.jsonPrimitive?.longOrNull ?: 0L,
    reservedScaled = this["reservedScaled"]?.jsonPrimitive?.longOrNull ?: 0L,
    damagedScaled = this["damagedScaled"]?.jsonPrimitive?.longOrNull ?: 0L,
    reorderPointScaled = this["reorderPointScaled"]?.jsonPrimitive?.longOrNull ?: 0L,
    weightedAvgCostCents = this["weightedAvgCostCents"]?.jsonPrimitive?.longOrNull ?: 0L,
    valuationCents = this["valuationCents"]?.jsonPrimitive?.longOrNull ?: 0L,
    currencyCode = this["currencyCode"]?.jsonPrimitive?.content ?: "USD",
    isLowStock = this["isLowStock"]?.jsonPrimitive?.booleanOrNull ?: false,
    version = this["version"]?.jsonPrimitive?.longOrNull ?: 0L,
    lastMovementId = this["lastMovementId"]?.jsonPrimitive?.content.orEmpty(),
    memberUids = (this["memberUids"] as? JsonArray)
      ?.mapNotNull { (it as? JsonPrimitive)?.content }
      .orEmpty(),
    createdAtEpochMs = this["createdAtEpochMs"]?.jsonPrimitive?.longOrNull ?: 0L,
    updatedAtEpochMs = this["updatedAtEpochMs"]?.jsonPrimitive?.longOrNull ?: 0L,
  )

  private fun JsonObject.toDomainMovement(defaultStoreId: String) = InventoryMovement(
    id = this["id"]?.jsonPrimitive?.content.orEmpty(),
    storeId = this["storeId"]?.jsonPrimitive?.content ?: defaultStoreId,
    branchId = this["branchId"]?.jsonPrimitive?.content.orEmpty(),
    branchName = this["branchName"]?.jsonPrimitive?.content.orEmpty(),
    productId = this["productId"]?.jsonPrimitive?.content.orEmpty(),
    sku = this["sku"]?.jsonPrimitive?.content.orEmpty(),
    productName = this["productName"]?.jsonPrimitive?.content.orEmpty(),
    unitOfMeasure = UnitOfMeasure.fromWire(this["unitOfMeasure"]?.jsonPrimitive?.content),
    type = MovementType.fromWire(this["type"]?.jsonPrimitive?.content),
    deltaScaled = this["deltaScaled"]?.jsonPrimitive?.longOrNull ?: 0L,
    balanceBeforeScaled = this["balanceBeforeScaled"]?.jsonPrimitive?.longOrNull ?: 0L,
    balanceAfterScaled = this["balanceAfterScaled"]?.jsonPrimitive?.longOrNull ?: 0L,
    unitCostCents = this["unitCostCents"]?.jsonPrimitive?.longOrNull ?: 0L,
    wacBeforeCents = this["wacBeforeCents"]?.jsonPrimitive?.longOrNull ?: 0L,
    wacAfterCents = this["wacAfterCents"]?.jsonPrimitive?.longOrNull ?: 0L,
    totalValueDeltaCents = this["totalValueDeltaCents"]?.jsonPrimitive?.longOrNull ?: 0L,
    currencyCode = this["currencyCode"]?.jsonPrimitive?.content ?: "USD",
    referenceId = this["referenceId"]?.jsonPrimitive?.content.orEmpty(),
    reason = this["reason"]?.jsonPrimitive?.content.orEmpty(),
    note = this["note"]?.jsonPrimitive?.content.orEmpty(),
    actorUid = this["actorUid"]?.jsonPrimitive?.content.orEmpty(),
    actorEmail = this["actorEmail"]?.jsonPrimitive?.content.orEmpty(),
    idempotencyKey = this["idempotencyKey"]?.jsonPrimitive?.content.orEmpty(),
    memberUids = (this["memberUids"] as? JsonArray)
      ?.mapNotNull { (it as? JsonPrimitive)?.content }
      .orEmpty(),
    createdAtEpochMs = this["createdAtEpochMs"]?.jsonPrimitive?.longOrNull ?: 0L,
  )

  private fun JsonObject.toDomainStockCount(defaultStoreId: String) = StockCountRecord(
    id = this["id"]?.jsonPrimitive?.content.orEmpty(),
    storeId = this["storeId"]?.jsonPrimitive?.content ?: defaultStoreId,
    branchId = this["branchId"]?.jsonPrimitive?.content.orEmpty(),
    branchName = this["branchName"]?.jsonPrimitive?.content.orEmpty(),
    productId = this["productId"]?.jsonPrimitive?.content.orEmpty(),
    sku = this["sku"]?.jsonPrimitive?.content.orEmpty(),
    productName = this["productName"]?.jsonPrimitive?.content.orEmpty(),
    unitOfMeasure = UnitOfMeasure.fromWire(this["unitOfMeasure"]?.jsonPrimitive?.content),
    expectedScaled = this["expectedScaled"]?.jsonPrimitive?.longOrNull ?: 0L,
    countedScaled = this["countedScaled"]?.jsonPrimitive?.longOrNull ?: 0L,
    varianceScaled = this["varianceScaled"]?.jsonPrimitive?.longOrNull ?: 0L,
    unitCostCents = this["unitCostCents"]?.jsonPrimitive?.longOrNull ?: 0L,
    varianceValueCents = this["varianceValueCents"]?.jsonPrimitive?.longOrNull ?: 0L,
    currencyCode = this["currencyCode"]?.jsonPrimitive?.content ?: "USD",
    note = this["note"]?.jsonPrimitive?.content.orEmpty(),
    movementId = this["movementId"]?.jsonPrimitive?.content.orEmpty(),
    actorUid = this["actorUid"]?.jsonPrimitive?.content.orEmpty(),
    actorEmail = this["actorEmail"]?.jsonPrimitive?.content.orEmpty(),
    memberUids = (this["memberUids"] as? JsonArray)
      ?.mapNotNull { (it as? JsonPrimitive)?.content }
      .orEmpty(),
    createdAtEpochMs = this["createdAtEpochMs"]?.jsonPrimitive?.longOrNull ?: 0L,
  )

  private fun JsonObject.toDomainTransfer(defaultStoreId: String) = StockTransferRecord(
    id = this["id"]?.jsonPrimitive?.content.orEmpty(),
    storeId = this["storeId"]?.jsonPrimitive?.content ?: defaultStoreId,
    fromBranchId = this["fromBranchId"]?.jsonPrimitive?.content.orEmpty(),
    fromBranchName = this["fromBranchName"]?.jsonPrimitive?.content.orEmpty(),
    toBranchId = this["toBranchId"]?.jsonPrimitive?.content.orEmpty(),
    toBranchName = this["toBranchName"]?.jsonPrimitive?.content.orEmpty(),
    productId = this["productId"]?.jsonPrimitive?.content.orEmpty(),
    sku = this["sku"]?.jsonPrimitive?.content.orEmpty(),
    productName = this["productName"]?.jsonPrimitive?.content.orEmpty(),
    unitOfMeasure = UnitOfMeasure.fromWire(this["unitOfMeasure"]?.jsonPrimitive?.content),
    qtyScaled = this["qtyScaled"]?.jsonPrimitive?.longOrNull ?: 0L,
    unitCostCents = this["unitCostCents"]?.jsonPrimitive?.longOrNull ?: 0L,
    totalValueCents = this["totalValueCents"]?.jsonPrimitive?.longOrNull ?: 0L,
    currencyCode = this["currencyCode"]?.jsonPrimitive?.content ?: "USD",
    note = this["note"]?.jsonPrimitive?.content.orEmpty(),
    outMovementId = this["outMovementId"]?.jsonPrimitive?.content.orEmpty(),
    inMovementId = this["inMovementId"]?.jsonPrimitive?.content.orEmpty(),
    actorUid = this["actorUid"]?.jsonPrimitive?.content.orEmpty(),
    actorEmail = this["actorEmail"]?.jsonPrimitive?.content.orEmpty(),
    memberUids = (this["memberUids"] as? JsonArray)
      ?.mapNotNull { (it as? JsonPrimitive)?.content }
      .orEmpty(),
    createdAtEpochMs = this["createdAtEpochMs"]?.jsonPrimitive?.longOrNull ?: 0L,
  )

  private fun JsonObject.toDomainReconciliation(defaultStoreId: String): ReconciliationReport {
    val discrepancies = (this["discrepancies"] as? JsonArray)?.mapNotNull { el ->
      val m = el as? JsonObject ?: return@mapNotNull null
      ReconciliationMismatch(
        productId = m["productId"]?.jsonPrimitive?.content.orEmpty(),
        sku = m["sku"]?.jsonPrimitive?.content.orEmpty(),
        productName = m["productName"]?.jsonPrimitive?.content.orEmpty(),
        balanceOnHandScaled = m["balanceOnHandScaled"]?.jsonPrimitive?.longOrNull ?: 0L,
        ledgerSumScaled = m["ledgerSumScaled"]?.jsonPrimitive?.longOrNull ?: 0L,
        deltaScaled = m["deltaScaled"]?.jsonPrimitive?.longOrNull ?: 0L,
        expectedValuationCents = m["expectedValuationCents"]?.jsonPrimitive?.longOrNull ?: 0L,
        recordedValuationCents = m["recordedValuationCents"]?.jsonPrimitive?.longOrNull ?: 0L,
      )
    }.orEmpty()
    return ReconciliationReport(
      id = this["id"]?.jsonPrimitive?.content.orEmpty(),
      storeId = this["storeId"]?.jsonPrimitive?.content ?: defaultStoreId,
      branchId = this["branchId"]?.jsonPrimitive?.content.orEmpty(),
      branchName = this["branchName"]?.jsonPrimitive?.content.orEmpty(),
      checkedBalanceCount = this["checkedBalanceCount"]?.jsonPrimitive?.intOrNull ?: 0,
      checkedMovementCount = this["checkedMovementCount"]?.jsonPrimitive?.intOrNull ?: 0,
      isClean = this["isClean"]?.jsonPrimitive?.booleanOrNull ?: true,
      discrepancies = discrepancies,
      actorUid = this["actorUid"]?.jsonPrimitive?.content.orEmpty(),
      actorEmail = this["actorEmail"]?.jsonPrimitive?.content.orEmpty(),
      memberUids = (this["memberUids"] as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.content }
        .orEmpty(),
      createdAtEpochMs = this["createdAtEpochMs"]?.jsonPrimitive?.longOrNull ?: 0L,
    )
  }

  private fun JsonObject.toDomainCustomer(defaultStoreId: String) = Customer(
    id = this["id"]?.jsonPrimitive?.content.orEmpty(),
    storeId = this["storeId"]?.jsonPrimitive?.content ?: defaultStoreId,
    name = this["name"]?.jsonPrimitive?.content.orEmpty(),
    phone = this["phone"]?.jsonPrimitive?.content.orEmpty(),
    email = this["email"]?.jsonPrimitive?.content.orEmpty(),
    address = this["address"]?.jsonPrimitive?.content.orEmpty(),
    defaultPricingTier = PricingTier.fromWire(this["defaultPricingTier"]?.jsonPrimitive?.content),
    creditLimitCents = this["creditLimitCents"]?.jsonPrimitive?.longOrNull ?: 0L,
    outstandingBalanceCents = this["outstandingBalanceCents"]?.jsonPrimitive?.longOrNull ?: 0L,
    totalSpentCents = this["totalSpentCents"]?.jsonPrimitive?.longOrNull ?: 0L,
    notes = this["notes"]?.jsonPrimitive?.content.orEmpty(),
    isActive = this["isActive"]?.jsonPrimitive?.booleanOrNull ?: true,
    memberUids = (this["memberUids"] as? JsonArray)
      ?.mapNotNull { (it as? JsonPrimitive)?.content }
      .orEmpty(),
    createdAtEpochMs = this["createdAtEpochMs"]?.jsonPrimitive?.longOrNull ?: 0L,
    updatedAtEpochMs = this["updatedAtEpochMs"]?.jsonPrimitive?.longOrNull ?: 0L,
  )

  private fun JsonObject.toDomainInvoice(defaultStoreId: String): SaleInvoice {
    val lines = (this["lineItems"] as? JsonArray)?.mapNotNull { el ->
      val m = el as? JsonObject ?: return@mapNotNull null
      SaleLineItem(
        productId = m["productId"]?.jsonPrimitive?.content.orEmpty(),
        sku = m["sku"]?.jsonPrimitive?.content.orEmpty(),
        productName = m["productName"]?.jsonPrimitive?.content.orEmpty(),
        unitOfMeasure = UnitOfMeasure.fromWire(m["unitOfMeasure"]?.jsonPrimitive?.content),
        pricingTier = PricingTier.fromWire(m["pricingTier"]?.jsonPrimitive?.content),
        qtyScaled = m["qtyScaled"]?.jsonPrimitive?.longOrNull ?: 0L,
        unitPriceCents = m["unitPriceCents"]?.jsonPrimitive?.longOrNull ?: 0L,
        lineDiscountCents = m["lineDiscountCents"]?.jsonPrimitive?.longOrNull ?: 0L,
        lineSubtotalCents = m["lineSubtotalCents"]?.jsonPrimitive?.longOrNull ?: 0L,
        lineTotalCents = m["lineTotalCents"]?.jsonPrimitive?.longOrNull ?: 0L,
        unitCostCents = m["unitCostCents"]?.jsonPrimitive?.longOrNull ?: 0L,
      )
    }.orEmpty()

    val payments = (this["payments"] as? JsonArray)?.mapNotNull { el ->
      val m = el as? JsonObject ?: return@mapNotNull null
      SalePaymentInput(
        method = PaymentMethod.fromWire(m["method"]?.jsonPrimitive?.content),
        amountCents = m["amountCents"]?.jsonPrimitive?.longOrNull ?: 0L,
        reference = m["reference"]?.jsonPrimitive?.content.orEmpty(),
      )
    }.orEmpty()

    return SaleInvoice(
      id = this["id"]?.jsonPrimitive?.content.orEmpty(),
      storeId = this["storeId"]?.jsonPrimitive?.content ?: defaultStoreId,
      branchId = this["branchId"]?.jsonPrimitive?.content.orEmpty(),
      branchName = this["branchName"]?.jsonPrimitive?.content.orEmpty(),
      branchCode = this["branchCode"]?.jsonPrimitive?.content.orEmpty(),
      invoiceNumber = this["invoiceNumber"]?.jsonPrimitive?.content.orEmpty(),
      sequenceNumber = this["sequenceNumber"]?.jsonPrimitive?.longOrNull ?: 0L,
      customerId = (this["customerId"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() && it != "null" },
      customerName = this["customerName"]?.jsonPrimitive?.content ?: "Walk-in Customer",
      customerPhone = this["customerPhone"]?.jsonPrimitive?.content.orEmpty(),
      pricingTier = PricingTier.fromWire(this["pricingTier"]?.jsonPrimitive?.content),
      lineItems = lines,
      subtotalCents = this["subtotalCents"]?.jsonPrimitive?.longOrNull ?: 0L,
      discountCents = this["discountCents"]?.jsonPrimitive?.longOrNull ?: 0L,
      taxCents = this["taxCents"]?.jsonPrimitive?.longOrNull ?: 0L,
      totalCents = this["totalCents"]?.jsonPrimitive?.longOrNull ?: 0L,
      paidCents = this["paidCents"]?.jsonPrimitive?.longOrNull ?: 0L,
      dueCents = this["dueCents"]?.jsonPrimitive?.longOrNull ?: 0L,
      changeCents = this["changeCents"]?.jsonPrimitive?.longOrNull ?: 0L,
      currencyCode = this["currencyCode"]?.jsonPrimitive?.content ?: "USD",
      paymentStatus = PaymentStatus.fromWire(this["paymentStatus"]?.jsonPrimitive?.content),
      payments = payments,
      returnedQtyByProduct = (this["returnedQtyByProduct"] as? JsonObject)
        ?.entries
        ?.associate { (k, v) -> k to ((v as? JsonPrimitive)?.longOrNull ?: 0L) }
        .orEmpty(),
      returnedTotalCents = this["returnedTotalCents"]?.jsonPrimitive?.longOrNull ?: 0L,
      note = this["note"]?.jsonPrimitive?.content.orEmpty(),
      cashierUid = this["cashierUid"]?.jsonPrimitive?.content.orEmpty(),
      cashierEmail = this["cashierEmail"]?.jsonPrimitive?.content.orEmpty(),
      idempotencyKey = this["idempotencyKey"]?.jsonPrimitive?.content.orEmpty(),
      memberUids = (this["memberUids"] as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.content }
        .orEmpty(),
      createdAtEpochMs = this["createdAtEpochMs"]?.jsonPrimitive?.longOrNull ?: 0L,
      updatedAtEpochMs = this["updatedAtEpochMs"]?.jsonPrimitive?.longOrNull ?: 0L,
    )
  }

  private fun JsonObject.toDomainLedgerEntry(defaultStoreId: String) = CustomerLedgerEntry(
    id = this["id"]?.jsonPrimitive?.content.orEmpty(),
    storeId = this["storeId"]?.jsonPrimitive?.content ?: defaultStoreId,
    customerId = this["customerId"]?.jsonPrimitive?.content.orEmpty(),
    customerName = this["customerName"]?.jsonPrimitive?.content.orEmpty(),
    invoiceId = this["invoiceId"]?.jsonPrimitive?.content.orEmpty(),
    invoiceNumber = this["invoiceNumber"]?.jsonPrimitive?.content.orEmpty(),
    entryType = this["entryType"]?.jsonPrimitive?.content.orEmpty(),
    deltaCents = this["deltaCents"]?.jsonPrimitive?.longOrNull ?: 0L,
    balanceAfterCents = this["balanceAfterCents"]?.jsonPrimitive?.longOrNull ?: 0L,
    paymentMethod = this["paymentMethod"]?.jsonPrimitive?.content.orEmpty(),
    reference = this["reference"]?.jsonPrimitive?.content.orEmpty(),
    note = this["note"]?.jsonPrimitive?.content.orEmpty(),
    actorUid = this["actorUid"]?.jsonPrimitive?.content.orEmpty(),
    actorEmail = this["actorEmail"]?.jsonPrimitive?.content.orEmpty(),
    memberUids = (this["memberUids"] as? JsonArray)
      ?.mapNotNull { (it as? JsonPrimitive)?.content }
      .orEmpty(),
    createdAtEpochMs = this["createdAtEpochMs"]?.jsonPrimitive?.longOrNull ?: 0L,
  )
}

private class CloudFunctionHttpException(
  val httpStatus: Int,
  val statusCode: String,
  override val message: String,
) : RuntimeException(message)
