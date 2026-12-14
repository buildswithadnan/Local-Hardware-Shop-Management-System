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
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.core.currentEpochMillis
import com.thsms.shared.core.generateUuid
import com.thsms.shared.core.toFirestoreSafeId
import com.thsms.shared.domain.gateway.StoreGateway
import com.thsms.shared.domain.model.AuditLogEntry
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.EmployeeMembership
import com.thsms.shared.domain.model.EmployeeRole
import com.thsms.shared.domain.model.InviteStatus
import com.thsms.shared.domain.model.MembershipStatus
import com.thsms.shared.domain.model.Store
import com.thsms.shared.domain.model.StoreInvite
import com.thsms.shared.domain.model.UserProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

@Keep
@IgnoreExtraProperties
data class FirestoreUserDoc(
  @DocumentId val id: String = "",
  val userId: String = "",
  val email: String = "",
  val displayName: String = "",
  val environment: String = "DEV",
  val activeStoreId: String? = null,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirestoreStoreDoc(
  @DocumentId val id: String = "",
  val name: String = "",
  val code: String = "",
  val currencyCode: String = "USD",
  val timezone: String = "UTC",
  val ownerUid: String = "",
  val environment: String = "DEV",
  val initialized: Boolean = true,
  val memberUids: List<String> = emptyList(),
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirestoreMemberDoc(
  @DocumentId val id: String = "",
  val storeId: String = "",
  val userId: String = "",
  val email: String = "",
  val displayName: String = "",
  val role: String = "VIEWER",
  val status: String = "INVITED",
  val invitedByUid: String = "",
  val memberUids: List<String> = emptyList(),
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirestoreInviteDoc(
  @DocumentId val id: String = "",
  val storeId: String = "",
  val storeName: String = "",
  val storeCode: String = "",
  val memberDocId: String = "",
  val email: String = "",
  val role: String = "VIEWER",
  val status: String = "PENDING",
  val invitedByUid: String = "",
  val acceptedByUid: String? = null,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirestoreAuditLogDoc(
  @DocumentId val id: String = "",
  val storeId: String = "",
  val storeOwnerUid: String = "",
  val actorUid: String = "",
  val actorEmail: String = "",
  val action: String = "",
  val details: String = "",
  @ServerTimestamp val createdAt: Timestamp? = null,
)

class AndroidFirestoreStoreGateway(
  private val db: FirebaseFirestore,
) : StoreGateway {
  constructor(context: Context) : this(
    FirebaseFirestore.getInstance(
      context.applicationContext.getString(R.string.firestore_database_id)
    )
  )

  private fun requireUserId(): String =
    Firebase.auth.currentUser?.uid
      ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

  override suspend fun ensureUserProfile(session: AuthSession): AppResult<UserProfile> {
    val uid = runCatching { requireUserId() }.getOrElse { return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated")) }
    val docPath = "users/$uid"
    return try {
      val docRef = db.collection("users").document(uid)
      val snap = docRef.get().await()
      if (snap.exists()) {
        val model = snap.toObject(FirestoreUserDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          ?: FirestoreUserDoc(userId = uid, email = session.user.email, displayName = session.user.displayName)
        return AppResult.Success(model.toDomain(uid))
      }
      val payload = mapOf(
        "userId" to uid,
        "email" to session.user.email,
        "displayName" to session.user.displayName.ifBlank { session.user.email.substringBefore('@') },
        "environment" to session.environment.name,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp(),
      )
      docRef.set(payload).await()
      val now = currentEpochMillis()
      AppResult.Success(
        UserProfile(
          userId = uid,
          email = session.user.email,
          displayName = session.user.displayName,
          environment = session.environment,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, docPath)
      AppResult.Failure(mapFirestoreException(e))
    }
  }

  override suspend fun updateUserEnvironment(
    session: AuthSession,
    environment: EnvironmentMode,
    activeStoreId: String?,
  ): AppResult<UserProfile> {
    val uid = runCatching { requireUserId() }.getOrElse { return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated")) }
    val docPath = "users/$uid"
    return try {
      val updates = buildMap<String, Any> {
        put("displayName", session.user.displayName.ifBlank { session.user.email.substringBefore('@') })
        put("environment", environment.name)
        if (!activeStoreId.isNullOrBlank()) {
          put("activeStoreId", activeStoreId)
        }
        put("updatedAt", FieldValue.serverTimestamp())
      }
      db.collection("users").document(uid).update(updates).await()
      AppResult.Success(
        UserProfile(
          userId = uid,
          email = session.user.email,
          displayName = session.user.displayName,
          environment = environment,
          activeStoreId = activeStoreId,
          updatedAtEpochMs = currentEpochMillis(),
        )
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, docPath)
      AppResult.Failure(mapFirestoreException(e))
    }
  }

  override suspend fun fetchAccessibleStores(session: AuthSession): AppResult<List<Store>> {
    val uid = runCatching { requireUserId() }.getOrElse { return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated")) }
    val path = "stores"
    return try {
      val snapshot = db.collection(path)
        .whereArrayContains("memberUids", uid)
        .get()
        .await()
      val stores = snapshot.toObjects(
        FirestoreStoreDoc::class.java,
        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
      ).map { it.toDomain() }
      AppResult.Success(stores)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.LIST, path)
      AppResult.Failure(mapFirestoreException(e))
    }
  }

  override suspend fun initializeStore(
    session: AuthSession,
    name: String,
    code: String,
    currencyCode: String,
    timezone: String,
  ): AppResult<Pair<Store, EmployeeMembership>> {
    val uid = runCatching { requireUserId() }.getOrElse { return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated")) }
    val storeId = generateUuid("store")
    val logId = generateUuid("log")
    val cleanName = name.trim()
    val cleanCode = code.trim().uppercase()
    val cleanCurrency = currencyCode.trim().uppercase()
    val cleanTimezone = timezone.trim()
    val displayName = session.user.displayName.ifBlank { session.user.email.substringBefore('@') }
    val storeRef = db.collection("stores").document(storeId)
    val memberRef = storeRef.collection("members").document(uid)
    val auditRef = storeRef.collection("audit_logs").document(logId)
    val userRef = db.collection("users").document(uid)

    return try {
      val batch = db.batch()
      batch.set(
        storeRef,
        mapOf(
          "name" to cleanName,
          "code" to cleanCode,
          "currencyCode" to cleanCurrency,
          "timezone" to cleanTimezone,
          "ownerUid" to uid,
          "environment" to session.environment.name,
          "initialized" to true,
          "memberUids" to listOf(uid),
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp(),
        ),
      )
      batch.set(
        memberRef,
        mapOf(
          "storeId" to storeId,
          "userId" to uid,
          "email" to session.user.email,
          "displayName" to displayName,
          "role" to EmployeeRole.OWNER.name,
          "status" to MembershipStatus.ACTIVE.name,
          "invitedByUid" to uid,
          "memberUids" to listOf(uid),
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp(),
        ),
      )
      batch.set(
        auditRef,
        mapOf(
          "storeId" to storeId,
          "storeOwnerUid" to uid,
          "actorUid" to uid,
          "actorEmail" to session.user.email,
          "action" to "STORE_INITIALIZED",
          "details" to "Initialized $cleanName ($cleanCode) from ${session.platformLabel}",
          "createdAt" to FieldValue.serverTimestamp(),
        ),
      )
      batch.update(
        userRef,
        mapOf(
          "activeStoreId" to storeId,
          "updatedAt" to FieldValue.serverTimestamp(),
        ),
      )
      batch.commit().await()

      val now = currentEpochMillis()
      val store = Store(
        id = storeId,
        name = cleanName,
        code = cleanCode,
        currencyCode = cleanCurrency,
        timezone = cleanTimezone,
        ownerUid = uid,
        environment = session.environment,
        initialized = true,
        memberUids = listOf(uid),
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
      )
      val membership = EmployeeMembership(
        id = uid,
        storeId = storeId,
        userId = uid,
        email = session.user.email,
        displayName = displayName,
        role = EmployeeRole.OWNER,
        status = MembershipStatus.ACTIVE,
        invitedByUid = uid,
        memberUids = listOf(uid),
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
      )
      AppResult.Success(store to membership)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, storeRef.path)
      AppResult.Failure(mapFirestoreException(e))
    }
  }

  override suspend fun updateStore(
    session: AuthSession,
    store: Store,
    name: String,
    code: String,
    currencyCode: String,
    timezone: String,
  ): AppResult<Store> {
    runCatching { requireUserId() }.getOrElse { return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated")) }
    val storeRef = db.collection("stores").document(store.id)
    val cleanName = name.trim()
    val cleanCode = code.trim().uppercase()
    val cleanCurrency = currencyCode.trim().uppercase()
    val cleanTimezone = timezone.trim()
    return try {
      storeRef.update(
        mapOf(
          "name" to cleanName,
          "code" to cleanCode,
          "currencyCode" to cleanCurrency,
          "timezone" to cleanTimezone,
          "environment" to session.environment.name,
          "updatedAt" to FieldValue.serverTimestamp(),
        )
      ).await()
      AppResult.Success(
        store.copy(
          name = cleanName,
          code = cleanCode,
          currencyCode = cleanCurrency,
          timezone = cleanTimezone,
          environment = session.environment,
          updatedAtEpochMs = currentEpochMillis(),
        )
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, storeRef.path)
      AppResult.Failure(mapFirestoreException(e))
    }
  }

  override suspend fun fetchStoreMembers(
    session: AuthSession,
    store: Store,
  ): AppResult<List<EmployeeMembership>> {
    val uid = runCatching { requireUserId() }.getOrElse { return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated")) }
    val path = "stores/${store.id}/members"
    return try {
      val snapshot = db.collection("stores").document(store.id)
        .collection("members")
        .whereArrayContains("memberUids", uid)
        .get()
        .await()
      val members = snapshot.toObjects(
        FirestoreMemberDoc::class.java,
        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
      ).map { it.toDomain(store.id) }
      AppResult.Success(members)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.LIST, path)
      AppResult.Failure(mapFirestoreException(e))
    }
  }

  override suspend fun addOrInviteMember(
    session: AuthSession,
    store: Store,
    email: String,
    displayName: String,
    role: EmployeeRole,
    employeeUid: String?,
  ): AppResult<EmployeeMembership> {
    val uid = runCatching { requireUserId() }.getOrElse { return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated")) }
    val cleanEmail = email.trim().lowercase()
    val cleanUid = employeeUid?.trim().orEmpty()
    val memberDocId = if (cleanUid.isNotBlank()) cleanUid else "inv_${cleanEmail.toFirestoreSafeId()}"
    val status = if (cleanUid.isNotBlank()) MembershipStatus.ACTIVE else MembershipStatus.INVITED
    val nextMemberUids = if (cleanUid.isNotBlank() && cleanUid !in store.memberUids) {
      store.memberUids + cleanUid
    } else {
      store.memberUids
    }
    val resolvedName = displayName.trim().ifBlank { cleanEmail.substringBefore('@') }
    val storeRef = db.collection("stores").document(store.id)
    val memberRef = storeRef.collection("members").document(memberDocId)
    val auditRef = storeRef.collection("audit_logs").document(generateUuid("log"))

    return try {
      val batch = db.batch()
      batch.set(
        memberRef,
        mapOf(
          "storeId" to store.id,
          "userId" to cleanUid,
          "email" to cleanEmail,
          "displayName" to resolvedName,
          "role" to role.name,
          "status" to status.name,
          "invitedByUid" to uid,
          "memberUids" to nextMemberUids,
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp(),
        ),
      )
      batch.set(
        auditRef,
        mapOf(
          "storeId" to store.id,
          "storeOwnerUid" to store.ownerUid,
          "actorUid" to uid,
          "actorEmail" to session.user.email,
          "action" to "MEMBER_ADDED",
          "details" to "Added $cleanEmail as ${role.name} (${status.name})",
          "createdAt" to FieldValue.serverTimestamp(),
        ),
      )
      if (cleanUid.isNotBlank() && cleanUid !in store.memberUids) {
        batch.update(
          storeRef,
          mapOf(
            "memberUids" to nextMemberUids,
            "updatedAt" to FieldValue.serverTimestamp(),
          ),
        )
      } else if (cleanUid.isBlank()) {
        val inviteId = "${store.id}_${cleanEmail.toFirestoreSafeId()}".take(120)
        val inviteRef = db.collection("invites").document(inviteId)
        batch.set(
          inviteRef,
          mapOf(
            "storeId" to store.id,
            "storeName" to store.name,
            "storeCode" to store.code,
            "memberDocId" to memberDocId,
            "email" to cleanEmail,
            "role" to role.name,
            "status" to InviteStatus.PENDING.name,
            "invitedByUid" to uid,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp(),
          ),
        )
      }
      batch.commit().await()
      val now = currentEpochMillis()
      AppResult.Success(
        EmployeeMembership(
          id = memberDocId,
          storeId = store.id,
          userId = cleanUid,
          email = cleanEmail,
          displayName = resolvedName,
          role = role,
          status = status,
          invitedByUid = uid,
          memberUids = nextMemberUids,
          createdAtEpochMs = now,
          updatedAtEpochMs = now,
        )
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, memberRef.path)
      AppResult.Failure(mapFirestoreException(e))
    }
  }

  override suspend fun updateMemberRoleAndStatus(
    session: AuthSession,
    store: Store,
    member: EmployeeMembership,
    newRole: EmployeeRole,
    newStatus: MembershipStatus,
  ): AppResult<EmployeeMembership> {
    val uid = runCatching { requireUserId() }.getOrElse { return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated")) }
    val storeRef = db.collection("stores").document(store.id)
    val memberRef = storeRef.collection("members").document(member.id)
    val auditRef = storeRef.collection("audit_logs").document(generateUuid("log"))
    return try {
      val batch = db.batch()
      batch.update(
        memberRef,
        mapOf(
          "role" to newRole.name,
          "status" to newStatus.name,
          "updatedAt" to FieldValue.serverTimestamp(),
        ),
      )
      batch.set(
        auditRef,
        mapOf(
          "storeId" to store.id,
          "storeOwnerUid" to store.ownerUid,
          "actorUid" to uid,
          "actorEmail" to session.user.email,
          "action" to "MEMBER_UPDATED",
          "details" to "Updated ${member.email} -> role=${newRole.name}, status=${newStatus.name}",
          "createdAt" to FieldValue.serverTimestamp(),
        ),
      )
      batch.commit().await()
      AppResult.Success(member.copy(role = newRole, status = newStatus, updatedAtEpochMs = currentEpochMillis()))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, memberRef.path)
      AppResult.Failure(mapFirestoreException(e))
    }
  }

  override suspend fun fetchPendingInvites(session: AuthSession): AppResult<List<StoreInvite>> {
    runCatching { requireUserId() }.getOrElse { return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated")) }
    val path = "invites"
    return try {
      val snapshot = db.collection(path)
        .whereEqualTo("email", session.user.email.lowercase())
        .get()
        .await()
      val invites = snapshot.toObjects(
        FirestoreInviteDoc::class.java,
        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
      ).map { it.toDomain() }.filter { it.status == InviteStatus.PENDING }
      AppResult.Success(invites)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.LIST, path)
      AppResult.Failure(mapFirestoreException(e))
    }
  }

  override suspend fun acceptInvite(session: AuthSession, invite: StoreInvite): AppResult<Unit> {
    val uid = runCatching { requireUserId() }.getOrElse { return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated")) }
    val inviteRef = db.collection("invites").document(invite.id)
    val memberRef = db.collection("stores").document(invite.storeId).collection("members").document(invite.memberDocId)
    return try {
      val existingMember = memberRef.get().await()
      val currentUids = existingMember.toObject(
        FirestoreMemberDoc::class.java,
        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
      )?.memberUids ?: emptyList()
      val nextUids = (currentUids + uid).distinct()

      val batch = db.batch()
      batch.update(
        inviteRef,
        mapOf(
          "status" to InviteStatus.ACCEPTED.name,
          "acceptedByUid" to uid,
          "updatedAt" to FieldValue.serverTimestamp(),
        ),
      )
      batch.update(
        memberRef,
        mapOf(
          "userId" to uid,
          "displayName" to session.user.displayName.ifBlank { session.user.email.substringBefore('@') },
          "status" to MembershipStatus.ACTIVE.name,
          "memberUids" to nextUids,
          "updatedAt" to FieldValue.serverTimestamp(),
        ),
      )
      batch.commit().await()
      AppResult.Success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, inviteRef.path)
      AppResult.Failure(mapFirestoreException(e))
    }
  }

  override suspend fun fetchAuditLogs(session: AuthSession, store: Store): AppResult<List<AuditLogEntry>> {
    val uid = runCatching { requireUserId() }.getOrElse { return AppResult.Failure(AppError.Authentication(it.message ?: "Unauthenticated")) }
    val path = "stores/${store.id}/audit_logs"
    val filterField = if (store.ownerUid == uid) "storeOwnerUid" else "actorUid"
    return try {
      val snapshot = db.collection("stores").document(store.id)
        .collection("audit_logs")
        .whereEqualTo(filterField, uid)
        .get()
        .await()
      val logs = snapshot.toObjects(
        FirestoreAuditLogDoc::class.java,
        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
      ).map { it.toDomain(store.id) }.sortedByDescending { it.createdAtEpochMs }
      AppResult.Success(logs)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.LIST, path)
      AppResult.Failure(mapFirestoreException(e))
    }
  }

  private fun mapFirestoreException(e: Exception): AppError {
    val msg = e.localizedMessage ?: "Firestore operation failed"
    return if (e is FirebaseFirestoreException && e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
      AppError.Authorization(msg, e)
    } else {
      AppError.Network(msg, e)
    }
  }

  private fun FirestoreUserDoc.toDomain(uid: String) = UserProfile(
    userId = userId.ifBlank { uid },
    email = email,
    displayName = displayName,
    environment = EnvironmentMode.fromTag(environment),
    activeStoreId = activeStoreId,
    createdAtEpochMs = createdAt?.toDate()?.time ?: 0L,
    updatedAtEpochMs = updatedAt?.toDate()?.time ?: 0L,
  )

  private fun FirestoreStoreDoc.toDomain() = Store(
    id = id,
    name = name,
    code = code,
    currencyCode = currencyCode,
    timezone = timezone,
    ownerUid = ownerUid,
    environment = EnvironmentMode.fromTag(environment),
    initialized = initialized,
    memberUids = memberUids,
    createdAtEpochMs = createdAt?.toDate()?.time ?: 0L,
    updatedAtEpochMs = updatedAt?.toDate()?.time ?: 0L,
  )

  private fun FirestoreMemberDoc.toDomain(expectedStoreId: String) = EmployeeMembership(
    id = id,
    storeId = storeId.ifBlank { expectedStoreId },
    userId = userId,
    email = email,
    displayName = displayName,
    role = EmployeeRole.fromWire(role),
    status = MembershipStatus.fromWire(status),
    invitedByUid = invitedByUid,
    memberUids = memberUids,
    createdAtEpochMs = createdAt?.toDate()?.time ?: 0L,
    updatedAtEpochMs = updatedAt?.toDate()?.time ?: 0L,
  )

  private fun FirestoreInviteDoc.toDomain() = StoreInvite(
    id = id,
    storeId = storeId,
    storeName = storeName,
    storeCode = storeCode,
    memberDocId = memberDocId,
    email = email,
    role = EmployeeRole.fromWire(role),
    status = InviteStatus.fromWire(status),
    invitedByUid = invitedByUid,
    acceptedByUid = acceptedByUid,
    createdAtEpochMs = createdAt?.toDate()?.time ?: 0L,
    updatedAtEpochMs = updatedAt?.toDate()?.time ?: 0L,
  )

  private fun FirestoreAuditLogDoc.toDomain(expectedStoreId: String) = AuditLogEntry(
    id = id,
    storeId = storeId.ifBlank { expectedStoreId },
    storeOwnerUid = storeOwnerUid,
    actorUid = actorUid,
    actorEmail = actorEmail,
    action = action,
    details = details,
    createdAtEpochMs = createdAt?.toDate()?.time ?: 0L,
  )
}
