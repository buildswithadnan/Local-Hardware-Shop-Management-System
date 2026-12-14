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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await

@Keep
@IgnoreExtraProperties
data class FirestoreBranchDoc(
  @DocumentId val id: String = "",
  val storeId: String = "",
  val code: String = "",
  val name: String = "",
  val address: String = "",
  val isDefault: Boolean = false,
  val isActive: Boolean = true,
  val memberUids: List<String> = emptyList(),
  val createdAt: Timestamp? = null,
  val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirestoreInventoryBalanceDoc(
  @DocumentId val id: String = "",
  val storeId: String = "",
  val branchId: String = "",
  val branchName: String = "",
  val productId: String = "",
  val sku: String = "",
  val productName: String = "",
  val unitOfMeasure: String = "UNIT",
  val onHandScaled: Long = 0L,
  val reservedScaled: Long = 0L,
  val damagedScaled: Long = 0L,
  val reorderPointScaled: Long = 0L,
  val weightedAvgCostCents: Long = 0L,
  val valuationCents: Long = 0L,
  val currencyCode: String = "USD",
  val isLowStock: Boolean = false,
  val version: Long = 0L,
  val lastMovementId: String = "",
  val memberUids: List<String> = emptyList(),
  val createdAt: Timestamp? = null,
  val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirestoreInventoryMovementDoc(
  @DocumentId val id: String = "",
  val storeId: String = "",
  val branchId: String = "",
  val branchName: String = "",
  val productId: String = "",
  val sku: String = "",
  val productName: String = "",
  val unitOfMeasure: String = "UNIT",
  val type: String = "ADJUSTMENT_IN",
  val deltaScaled: Long = 0L,
  val balanceBeforeScaled: Long = 0L,
  val balanceAfterScaled: Long = 0L,
  val unitCostCents: Long = 0L,
  val wacBeforeCents: Long = 0L,
  val wacAfterCents: Long = 0L,
  val totalValueDeltaCents: Long = 0L,
  val currencyCode: String = "USD",
  val referenceId: String = "",
  val reason: String = "",
  val note: String = "",
  val actorUid: String = "",
  val actorEmail: String = "",
  val idempotencyKey: String = "",
  val memberUids: List<String> = emptyList(),
  val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirestoreStockCountDoc(
  @DocumentId val id: String = "",
  val storeId: String = "",
  val branchId: String = "",
  val branchName: String = "",
  val productId: String = "",
  val sku: String = "",
  val productName: String = "",
  val unitOfMeasure: String = "UNIT",
  val expectedScaled: Long = 0L,
  val countedScaled: Long = 0L,
  val varianceScaled: Long = 0L,
  val unitCostCents: Long = 0L,
  val varianceValueCents: Long = 0L,
  val currencyCode: String = "USD",
  val note: String = "",
  val movementId: String = "",
  val actorUid: String = "",
  val actorEmail: String = "",
  val memberUids: List<String> = emptyList(),
  val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirestoreStockTransferDoc(
  @DocumentId val id: String = "",
  val storeId: String = "",
  val fromBranchId: String = "",
  val fromBranchName: String = "",
  val toBranchId: String = "",
  val toBranchName: String = "",
  val productId: String = "",
  val sku: String = "",
  val productName: String = "",
  val unitOfMeasure: String = "UNIT",
  val qtyScaled: Long = 0L,
  val unitCostCents: Long = 0L,
  val totalValueCents: Long = 0L,
  val currencyCode: String = "USD",
  val note: String = "",
  val outMovementId: String = "",
  val inMovementId: String = "",
  val actorUid: String = "",
  val actorEmail: String = "",
  val memberUids: List<String> = emptyList(),
  val createdAt: Timestamp? = null,
)

/**
 * Strictly read-only Android Firestore gateway for Phase 3 branch balances, immutable movements,
 * stock counts, transfers, and reconciliation reports. No direct balance writes are permitted.
 */
class AndroidInventoryFirestoreReadGateway(
  private val db: FirebaseFirestore,
) : InventoryReadGateway {
  constructor(context: Context) : this(
    FirebaseFirestore.getInstance(
      context.applicationContext.getString(R.string.firestore_database_id)
    )
  )

  private fun requireUid(): String =
    Firebase.auth.currentUser?.uid
      ?: throw IllegalStateException("User must be signed in before reading inventory.")

  override suspend fun fetchInventorySnapshot(
    session: AuthSession,
    store: Store,
  ): AppResult<InventorySyncSnapshot> {
    val uid = runCatching { requireUid() }.getOrElse {
      return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated"))
    }
    val storeRef = db.collection("stores").document(store.id)
    return try {
      coroutineScope {
        val branchDef = async { storeRef.collection("branches").whereArrayContains("memberUids", uid).get().await() }
        val balDef = async { storeRef.collection("inventory_balances").whereArrayContains("memberUids", uid).get().await() }
        val movDef = async { storeRef.collection("inventory_movements").whereArrayContains("memberUids", uid).get().await() }
        val cntDef = async { storeRef.collection("stock_counts").whereArrayContains("memberUids", uid).get().await() }
        val trfDef = async { storeRef.collection("stock_transfers").whereArrayContains("memberUids", uid).get().await() }
        val recDef = async { storeRef.collection("inventory_reconciliations").whereArrayContains("memberUids", uid).get().await() }

        val branches = branchDef.await()
          .toObjects(FirestoreBranchDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          .map { it.toDomain(store.id) }
          .sortedWith(compareByDescending<Branch> { it.isDefault }.thenBy { it.name.lowercase() })

        val balances = balDef.await()
          .toObjects(FirestoreInventoryBalanceDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          .map { it.toDomain(store.id) }
          .sortedBy { it.productName.lowercase() }

        val movements = movDef.await()
          .toObjects(FirestoreInventoryMovementDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          .map { it.toDomain(store.id) }
          .sortedByDescending { it.createdAtEpochMs }

        val counts = cntDef.await()
          .toObjects(FirestoreStockCountDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          .map { it.toDomain(store.id) }
          .sortedByDescending { it.createdAtEpochMs }

        val transfers = trfDef.await()
          .toObjects(FirestoreStockTransferDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          .map { it.toDomain(store.id) }
          .sortedByDescending { it.createdAtEpochMs }

        val recs = recDef.await().documents.map { doc ->
          val rawList = (doc.get("discrepancies") as? List<*>)?.mapNotNull { item ->
            val m = item as? Map<*, *> ?: return@mapNotNull null
            ReconciliationMismatch(
              productId = m["productId"]?.toString().orEmpty(),
              sku = m["sku"]?.toString().orEmpty(),
              productName = m["productName"]?.toString().orEmpty(),
              balanceOnHandScaled = (m["balanceOnHandScaled"] as? Number)?.toLong() ?: 0L,
              ledgerSumScaled = (m["ledgerSumScaled"] as? Number)?.toLong() ?: 0L,
              deltaScaled = (m["deltaScaled"] as? Number)?.toLong() ?: 0L,
              expectedValuationCents = (m["expectedValuationCents"] as? Number)?.toLong() ?: 0L,
              recordedValuationCents = (m["recordedValuationCents"] as? Number)?.toLong() ?: 0L,
            )
          }.orEmpty()
          ReconciliationReport(
            id = doc.id,
            storeId = doc.getString("storeId") ?: store.id,
            branchId = doc.getString("branchId").orEmpty(),
            branchName = doc.getString("branchName").orEmpty(),
            checkedBalanceCount = (doc.get("checkedBalanceCount") as? Number)?.toInt() ?: 0,
            checkedMovementCount = (doc.get("checkedMovementCount") as? Number)?.toInt() ?: 0,
            isClean = doc.getBoolean("isClean") ?: true,
            discrepancies = rawList,
            actorUid = doc.getString("actorUid").orEmpty(),
            actorEmail = doc.getString("actorEmail").orEmpty(),
            memberUids = (doc.get("memberUids") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty(),
            createdAtEpochMs = doc.getTimestamp("createdAt")?.toDate()?.time ?: 0L,
          )
        }.sortedByDescending { it.createdAtEpochMs }

        AppResult.Success(
          InventorySyncSnapshot(
            branches = branches,
            balances = balances,
            movements = movements,
            stockCounts = counts,
            stockTransfers = transfers,
            reconciliations = recs,
          )
        )
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.LIST, "stores/${store.id}/inventory_balances")
      val msg = e.localizedMessage ?: "Failed to read inventory from Firestore"
      if (e is FirebaseFirestoreException && e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
        AppResult.Failure(AppError.Authorization(msg, e))
      } else {
        AppResult.Failure(AppError.Network(msg, e))
      }
    }
  }

  private fun FirestoreBranchDoc.toDomain(storeId: String) = Branch(
    id = id,
    storeId = this.storeId.ifBlank { storeId },
    code = code,
    name = name,
    address = address,
    isDefault = isDefault,
    isActive = isActive,
    memberUids = memberUids,
    createdAtEpochMs = createdAt?.toDate()?.time ?: 0L,
    updatedAtEpochMs = updatedAt?.toDate()?.time ?: 0L,
  )

  private fun FirestoreInventoryBalanceDoc.toDomain(storeId: String) = InventoryBalance(
    id = id,
    storeId = this.storeId.ifBlank { storeId },
    branchId = branchId,
    branchName = branchName,
    productId = productId,
    sku = sku,
    productName = productName,
    unitOfMeasure = UnitOfMeasure.fromWire(unitOfMeasure),
    onHandScaled = onHandScaled,
    reservedScaled = reservedScaled,
    damagedScaled = damagedScaled,
    reorderPointScaled = reorderPointScaled,
    weightedAvgCostCents = weightedAvgCostCents,
    valuationCents = valuationCents,
    currencyCode = currencyCode.ifBlank { "USD" },
    isLowStock = isLowStock,
    version = version,
    lastMovementId = lastMovementId,
    memberUids = memberUids,
    createdAtEpochMs = createdAt?.toDate()?.time ?: 0L,
    updatedAtEpochMs = updatedAt?.toDate()?.time ?: 0L,
  )

  private fun FirestoreInventoryMovementDoc.toDomain(storeId: String) = InventoryMovement(
    id = id,
    storeId = this.storeId.ifBlank { storeId },
    branchId = branchId,
    branchName = branchName,
    productId = productId,
    sku = sku,
    productName = productName,
    unitOfMeasure = UnitOfMeasure.fromWire(unitOfMeasure),
    type = MovementType.fromWire(type),
    deltaScaled = deltaScaled,
    balanceBeforeScaled = balanceBeforeScaled,
    balanceAfterScaled = balanceAfterScaled,
    unitCostCents = unitCostCents,
    wacBeforeCents = wacBeforeCents,
    wacAfterCents = wacAfterCents,
    totalValueDeltaCents = totalValueDeltaCents,
    currencyCode = currencyCode.ifBlank { "USD" },
    referenceId = referenceId,
    reason = reason,
    note = note,
    actorUid = actorUid,
    actorEmail = actorEmail,
    idempotencyKey = idempotencyKey,
    memberUids = memberUids,
    createdAtEpochMs = createdAt?.toDate()?.time ?: 0L,
  )

  private fun FirestoreStockCountDoc.toDomain(storeId: String) = StockCountRecord(
    id = id,
    storeId = this.storeId.ifBlank { storeId },
    branchId = branchId,
    branchName = branchName,
    productId = productId,
    sku = sku,
    productName = productName,
    unitOfMeasure = UnitOfMeasure.fromWire(unitOfMeasure),
    expectedScaled = expectedScaled,
    countedScaled = countedScaled,
    varianceScaled = varianceScaled,
    unitCostCents = unitCostCents,
    varianceValueCents = varianceValueCents,
    currencyCode = currencyCode.ifBlank { "USD" },
    note = note,
    movementId = movementId,
    actorUid = actorUid,
    actorEmail = actorEmail,
    memberUids = memberUids,
    createdAtEpochMs = createdAt?.toDate()?.time ?: 0L,
  )

  private fun FirestoreStockTransferDoc.toDomain(storeId: String) = StockTransferRecord(
    id = id,
    storeId = this.storeId.ifBlank { storeId },
    fromBranchId = fromBranchId,
    fromBranchName = fromBranchName,
    toBranchId = toBranchId,
    toBranchName = toBranchName,
    productId = productId,
    sku = sku,
    productName = productName,
    unitOfMeasure = UnitOfMeasure.fromWire(unitOfMeasure),
    qtyScaled = qtyScaled,
    unitCostCents = unitCostCents,
    totalValueCents = totalValueCents,
    currencyCode = currencyCode.ifBlank { "USD" },
    note = note,
    outMovementId = outMovementId,
    inMovementId = inMovementId,
    actorUid = actorUid,
    actorEmail = actorEmail,
    memberUids = memberUids,
    createdAtEpochMs = createdAt?.toDate()?.time ?: 0L,
  )
}
