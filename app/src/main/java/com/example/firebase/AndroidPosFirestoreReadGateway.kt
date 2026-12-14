package com.example.firebase

import android.content.Context
import androidx.annotation.Keep
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.IgnoreExtraProperties
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await

@Keep
@IgnoreExtraProperties
data class FirestoreCustomerDoc(
  @DocumentId val id: String = "",
  val storeId: String = "",
  val name: String = "",
  val phone: String = "",
  val email: String = "",
  val address: String = "",
  val defaultPricingTier: String = "RETAIL",
  val creditLimitCents: Long = 0L,
  val outstandingBalanceCents: Long = 0L,
  val totalSpentCents: Long = 0L,
  val notes: String = "",
  val isActive: Boolean = true,
  val memberUids: List<String> = emptyList(),
  val createdAt: Timestamp? = null,
  val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirestorePaymentDoc(
  @DocumentId val id: String = "",
  val storeId: String = "",
  val invoiceId: String = "",
  val invoiceNumber: String = "",
  val customerId: String? = null,
  val customerName: String = "Walk-in Customer",
  val method: String = "CASH",
  val amountCents: Long = 0L,
  val reference: String = "",
  val note: String = "",
  val actorUid: String = "",
  val actorEmail: String = "",
  val memberUids: List<String> = emptyList(),
  val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirestoreCustomerLedgerDoc(
  @DocumentId val id: String = "",
  val storeId: String = "",
  val customerId: String = "",
  val customerName: String = "",
  val invoiceId: String = "",
  val invoiceNumber: String = "",
  val entryType: String = "",
  val deltaCents: Long = 0L,
  val balanceAfterCents: Long = 0L,
  val paymentMethod: String = "",
  val reference: String = "",
  val note: String = "",
  val actorUid: String = "",
  val actorEmail: String = "",
  val memberUids: List<String> = emptyList(),
  val createdAt: Timestamp? = null,
)

/**
 * Strictly read-only Android Firestore gateway for Phase 4 POS customers,
 * immutable invoices, payment records, and customer credit ledger entries.
 */
class AndroidPosFirestoreReadGateway(
  private val db: FirebaseFirestore,
) : PosReadGateway {
  constructor(context: Context) : this(
    FirebaseFirestore.getInstance(
      context.applicationContext.getString(R.string.firestore_database_id)
    )
  )

  private fun requireUid(): String =
    Firebase.auth.currentUser?.uid
      ?: throw IllegalStateException("User must be signed in before reading POS data.")

  override suspend fun fetchPosSnapshot(
    session: AuthSession,
    store: Store,
  ): AppResult<PosSyncSnapshot> {
    val uid = runCatching { requireUid() }.getOrElse {
      return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated"))
    }
    val storeRef = db.collection("stores").document(store.id)
    return try {
      coroutineScope {
        val custDef = async { storeRef.collection("customers").whereArrayContains("memberUids", uid).get().await() }
        val invDef = async { storeRef.collection("invoices").whereArrayContains("memberUids", uid).get().await() }
        val payDef = async { storeRef.collection("payments").whereArrayContains("memberUids", uid).get().await() }
        val ledDef = async { storeRef.collection("customer_ledger").whereArrayContains("memberUids", uid).get().await() }

        val customers = custDef.await()
          .toObjects(FirestoreCustomerDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          .map { it.toDomain(store.id) }
          .sortedBy { it.name.lowercase() }

        val invoices = invDef.await().documents.map { doc ->
          doc.toDomainInvoice(store.id)
        }.sortedByDescending { it.createdAtEpochMs }

        val payments = payDef.await()
          .toObjects(FirestorePaymentDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          .map { it.toDomain(store.id) }
          .sortedByDescending { it.createdAtEpochMs }

        val ledgerEntries = ledDef.await()
          .toObjects(FirestoreCustomerLedgerDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          .map { it.toDomain(store.id) }
          .sortedByDescending { it.createdAtEpochMs }

        AppResult.Success(
          PosSyncSnapshot(
            customers = customers,
            invoices = invoices,
            payments = payments,
            ledgerEntries = ledgerEntries,
          )
        )
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.LIST, "stores/${store.id}/invoices")
      val msg = e.localizedMessage ?: "Failed to read POS data from Firestore"
      if (e is FirebaseFirestoreException && e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
        AppResult.Failure(AppError.Authorization(msg, e))
      } else {
        AppResult.Failure(AppError.Network(msg, e))
      }
    }
  }

  private fun DocumentSnapshot.toDomainInvoice(defaultStoreId: String): SaleInvoice {
    val lineItems = (get("lineItems") as? List<*>)?.mapNotNull { item ->
      val m = item as? Map<*, *> ?: return@mapNotNull null
      SaleLineItem(
        productId = m["productId"]?.toString().orEmpty(),
        sku = m["sku"]?.toString().orEmpty(),
        productName = m["productName"]?.toString().orEmpty(),
        unitOfMeasure = UnitOfMeasure.fromWire(m["unitOfMeasure"]?.toString()),
        pricingTier = PricingTier.fromWire(m["pricingTier"]?.toString()),
        qtyScaled = (m["qtyScaled"] as? Number)?.toLong() ?: 0L,
        unitPriceCents = (m["unitPriceCents"] as? Number)?.toLong() ?: 0L,
        lineDiscountCents = (m["lineDiscountCents"] as? Number)?.toLong() ?: 0L,
        lineSubtotalCents = (m["lineSubtotalCents"] as? Number)?.toLong() ?: 0L,
        lineTotalCents = (m["lineTotalCents"] as? Number)?.toLong() ?: 0L,
        unitCostCents = (m["unitCostCents"] as? Number)?.toLong() ?: 0L,
      )
    }.orEmpty()

    val payments = (get("payments") as? List<*>)?.mapNotNull { item ->
      val m = item as? Map<*, *> ?: return@mapNotNull null
      SalePaymentInput(
        method = PaymentMethod.fromWire(m["method"]?.toString()),
        amountCents = (m["amountCents"] as? Number)?.toLong() ?: 0L,
        reference = m["reference"]?.toString().orEmpty(),
      )
    }.orEmpty()

    return SaleInvoice(
      id = id,
      storeId = getString("storeId") ?: defaultStoreId,
      branchId = getString("branchId").orEmpty(),
      branchName = getString("branchName").orEmpty(),
      branchCode = getString("branchCode").orEmpty(),
      invoiceNumber = getString("invoiceNumber").orEmpty(),
      sequenceNumber = (get("sequenceNumber") as? Number)?.toLong() ?: 0L,
      customerId = getString("customerId")?.takeIf { it.isNotBlank() },
      customerName = getString("customerName")?.ifBlank { "Walk-in Customer" } ?: "Walk-in Customer",
      customerPhone = getString("customerPhone").orEmpty(),
      pricingTier = PricingTier.fromWire(getString("pricingTier")),
      lineItems = lineItems,
      subtotalCents = (get("subtotalCents") as? Number)?.toLong() ?: 0L,
      discountCents = (get("discountCents") as? Number)?.toLong() ?: 0L,
      taxCents = (get("taxCents") as? Number)?.toLong() ?: 0L,
      totalCents = (get("totalCents") as? Number)?.toLong() ?: 0L,
      paidCents = (get("paidCents") as? Number)?.toLong() ?: 0L,
      dueCents = (get("dueCents") as? Number)?.toLong() ?: 0L,
      changeCents = (get("changeCents") as? Number)?.toLong() ?: 0L,
      currencyCode = getString("currencyCode")?.ifBlank { "USD" } ?: "USD",
      paymentStatus = PaymentStatus.fromWire(getString("paymentStatus")),
      payments = payments,
      returnedQtyByProduct = (get("returnedQtyByProduct") as? Map<*, *>)
        ?.entries
        ?.mapNotNull { (k, v) ->
          val pid = k?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
          pid to ((v as? Number)?.toLong() ?: 0L)
        }?.toMap().orEmpty(),
      returnedTotalCents = (get("returnedTotalCents") as? Number)?.toLong() ?: 0L,
      note = getString("note").orEmpty(),
      cashierUid = getString("cashierUid").orEmpty(),
      cashierEmail = getString("cashierEmail").orEmpty(),
      idempotencyKey = getString("idempotencyKey").orEmpty(),
      memberUids = (get("memberUids") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty(),
      createdAtEpochMs = getTimestamp("createdAt")?.toDate()?.time ?: 0L,
      updatedAtEpochMs = getTimestamp("updatedAt")?.toDate()?.time ?: 0L,
    )
  }

  private fun FirestoreCustomerDoc.toDomain(defaultStoreId: String) = Customer(
    id = id,
    storeId = storeId.ifBlank { defaultStoreId },
    name = name,
    phone = phone,
    email = email,
    address = address,
    defaultPricingTier = PricingTier.fromWire(defaultPricingTier),
    creditLimitCents = creditLimitCents,
    outstandingBalanceCents = outstandingBalanceCents,
    totalSpentCents = totalSpentCents,
    notes = notes,
    isActive = isActive,
    memberUids = memberUids,
    createdAtEpochMs = createdAt?.toDate()?.time ?: 0L,
    updatedAtEpochMs = updatedAt?.toDate()?.time ?: 0L,
  )

  private fun FirestorePaymentDoc.toDomain(defaultStoreId: String) = SalePaymentRecord(
    id = id,
    storeId = storeId.ifBlank { defaultStoreId },
    invoiceId = invoiceId,
    invoiceNumber = invoiceNumber,
    customerId = customerId?.takeIf { it.isNotBlank() },
    customerName = customerName.ifBlank { "Walk-in Customer" },
    method = PaymentMethod.fromWire(method),
    amountCents = amountCents,
    reference = reference,
    note = note,
    actorUid = actorUid,
    actorEmail = actorEmail,
    memberUids = memberUids,
    createdAtEpochMs = createdAt?.toDate()?.time ?: 0L,
  )

  private fun FirestoreCustomerLedgerDoc.toDomain(defaultStoreId: String) = CustomerLedgerEntry(
    id = id,
    storeId = storeId.ifBlank { defaultStoreId },
    customerId = customerId,
    customerName = customerName,
    invoiceId = invoiceId,
    invoiceNumber = invoiceNumber,
    entryType = entryType,
    deltaCents = deltaCents,
    balanceAfterCents = balanceAfterCents,
    paymentMethod = paymentMethod,
    reference = reference,
    note = note,
    actorUid = actorUid,
    actorEmail = actorEmail,
    memberUids = memberUids,
    createdAtEpochMs = createdAt?.toDate()?.time ?: 0L,
  )
}
