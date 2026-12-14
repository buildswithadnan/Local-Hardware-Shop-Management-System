package com.thsms.shared.data.remote

import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.core.FirebaseEnvironmentConfig
import com.thsms.shared.core.ThsmsJson
import com.thsms.shared.core.currentEpochMillis
import com.thsms.shared.core.generateUuid
import com.thsms.shared.core.safeSuspendCall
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
import kotlinx.serialization.json.JsonElement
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
 * Authenticated Firestore REST v1 gateway used by Windows Compose Desktop (and KMP tests)
 * to read/write the exact same Firebase project & named database as Android's Firestore SDK.
 */
class FirestoreRestClient(
  private val httpClient: HttpClient,
  private val configProvider: () -> FirebaseEnvironmentConfig,
) : StoreGateway {

  override suspend fun ensureUserProfile(session: AuthSession): AppResult<UserProfile> =
    safeFirestoreCall("ensureUserProfile") {
      val cfg = configProvider()
      val docName = "${documentPrefix(cfg)}/users/${session.user.uid}"
      val getUrl = "${cfg.firestoreDocumentsRootUrl}/users/${session.user.uid}"
      val existing = httpClient.get(getUrl) {
        header(HttpHeaders.Authorization, "Bearer ${session.idToken}")
      }
      if (existing.status.isSuccess()) {
        val docObj = ThsmsJson.parseToJsonElement(existing.bodyAsText()).jsonObject
        return@safeFirestoreCall docObj.toUserProfile(session.user.uid)
      }
      if (existing.status.value != 404) {
        throw IllegalStateException("Firestore profile read failed (${existing.status.value}): ${existing.bodyAsText()}")
      }

      val fields = buildJsonObject {
        put("userId", strVal(session.user.uid))
        put("email", strVal(session.user.email))
        put("displayName", strVal(session.user.displayName.ifBlank { session.user.email.substringBefore('@') }))
        put("environment", strVal(session.environment.name))
      }
      commitWrites(
        cfg = cfg,
        idToken = session.idToken,
        writes = listOf(
          buildWrite(
            docName = docName,
            fields = fields,
            exists = false,
            serverTimestampFields = listOf("createdAt", "updatedAt"),
          )
        ),
      )
      val now = currentEpochMillis()
      UserProfile(
        userId = session.user.uid,
        email = session.user.email,
        displayName = session.user.displayName,
        environment = session.environment,
        activeStoreId = null,
        createdAtEpochMs = now,
        updatedAtEpochMs = now,
      )
    }

  override suspend fun updateUserEnvironment(
    session: AuthSession,
    environment: EnvironmentMode,
    activeStoreId: String?,
  ): AppResult<UserProfile> = safeFirestoreCall("updateUserEnvironment") {
    val cfg = configProvider()
    val docName = "${documentPrefix(cfg)}/users/${session.user.uid}"
    val fields = buildJsonObject {
      put("displayName", strVal(session.user.displayName.ifBlank { session.user.email.substringBefore('@') }))
      put("environment", strVal(environment.name))
      if (!activeStoreId.isNullOrBlank()) {
        put("activeStoreId", strVal(activeStoreId))
      }
    }
    val maskPaths = buildList {
      add("displayName")
      add("environment")
      if (!activeStoreId.isNullOrBlank()) add("activeStoreId")
    }
    commitWrites(
      cfg = cfg,
      idToken = session.idToken,
      writes = listOf(
        buildWrite(
          docName = docName,
          fields = fields,
          exists = true,
          updateMaskPaths = maskPaths,
          serverTimestampFields = listOf("updatedAt"),
        )
      ),
    )
    UserProfile(
      userId = session.user.uid,
      email = session.user.email,
      displayName = session.user.displayName,
      environment = environment,
      activeStoreId = activeStoreId,
      updatedAtEpochMs = currentEpochMillis(),
    )
  }

  override suspend fun fetchAccessibleStores(session: AuthSession): AppResult<List<Store>> =
    safeFirestoreCall("fetchAccessibleStores") {
      val cfg = configProvider()
      val queryBody = buildJsonObject {
        put(
          "structuredQuery",
          buildJsonObject {
            put("from", buildJsonArray { add(buildJsonObject { put("collectionId", "stores") }) })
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
      runStructuredQuery(cfg, session.idToken, parentDocPath = null, queryBody = queryBody)
        .map { it.toStore() }
    }

  override suspend fun initializeStore(
    session: AuthSession,
    name: String,
    code: String,
    currencyCode: String,
    timezone: String,
  ): AppResult<Pair<Store, EmployeeMembership>> = safeFirestoreCall("initializeStore") {
    val cfg = configProvider()
    val storeId = generateUuid("store")
    val logId = generateUuid("log")
    val prefix = documentPrefix(cfg)
    val storeDocName = "$prefix/stores/$storeId"
    val ownerMemberDocName = "$storeDocName/members/${session.user.uid}"
    val auditDocName = "$storeDocName/audit_logs/$logId"
    val userDocName = "$prefix/users/${session.user.uid}"
    val normalizedCode = code.trim().uppercase()
    val normalizedCurrency = currencyCode.trim().uppercase()

    val storeFields = buildJsonObject {
      put("name", strVal(name.trim()))
      put("code", strVal(normalizedCode))
      put("currencyCode", strVal(normalizedCurrency))
      put("timezone", strVal(timezone.trim()))
      put("ownerUid", strVal(session.user.uid))
      put("environment", strVal(session.environment.name))
      put("initialized", boolVal(true))
      put("memberUids", strArrayVal(listOf(session.user.uid)))
    }
    val memberFields = buildJsonObject {
      put("storeId", strVal(storeId))
      put("userId", strVal(session.user.uid))
      put("email", strVal(session.user.email))
      put("displayName", strVal(session.user.displayName.ifBlank { session.user.email.substringBefore('@') }))
      put("role", strVal(EmployeeRole.OWNER.name))
      put("status", strVal(MembershipStatus.ACTIVE.name))
      put("invitedByUid", strVal(session.user.uid))
      put("memberUids", strArrayVal(listOf(session.user.uid)))
    }
    val auditFields = buildJsonObject {
      put("storeId", strVal(storeId))
      put("storeOwnerUid", strVal(session.user.uid))
      put("actorUid", strVal(session.user.uid))
      put("actorEmail", strVal(session.user.email))
      put("action", strVal("STORE_INITIALIZED"))
      put("details", strVal("Initialized ${name.trim()} ($normalizedCode) from ${session.platformLabel}"))
    }
    val userUpdateFields = buildJsonObject {
      put("activeStoreId", strVal(storeId))
    }

    commitWrites(
      cfg = cfg,
      idToken = session.idToken,
      writes = listOf(
        buildWrite(storeDocName, storeFields, exists = false, serverTimestampFields = listOf("createdAt", "updatedAt")),
        buildWrite(ownerMemberDocName, memberFields, exists = false, serverTimestampFields = listOf("createdAt", "updatedAt")),
        buildWrite(auditDocName, auditFields, exists = false, serverTimestampFields = listOf("createdAt")),
        buildWrite(
          userDocName,
          userUpdateFields,
          exists = true,
          updateMaskPaths = listOf("activeStoreId"),
          serverTimestampFields = listOf("updatedAt"),
        ),
      ),
    )

    val now = currentEpochMillis()
    val store = Store(
      id = storeId,
      name = name.trim(),
      code = normalizedCode,
      currencyCode = normalizedCurrency,
      timezone = timezone.trim(),
      ownerUid = session.user.uid,
      environment = session.environment,
      initialized = true,
      memberUids = listOf(session.user.uid),
      createdAtEpochMs = now,
      updatedAtEpochMs = now,
    )
    val membership = EmployeeMembership(
      id = session.user.uid,
      storeId = storeId,
      userId = session.user.uid,
      email = session.user.email,
      displayName = session.user.displayName,
      role = EmployeeRole.OWNER,
      status = MembershipStatus.ACTIVE,
      invitedByUid = session.user.uid,
      memberUids = listOf(session.user.uid),
      createdAtEpochMs = now,
      updatedAtEpochMs = now,
    )
    store to membership
  }

  override suspend fun updateStore(
    session: AuthSession,
    store: Store,
    name: String,
    code: String,
    currencyCode: String,
    timezone: String,
  ): AppResult<Store> = safeFirestoreCall("updateStore") {
    val cfg = configProvider()
    val prefix = documentPrefix(cfg)
    val storeDocName = "$prefix/stores/${store.id}"
    val normalizedCode = code.trim().uppercase()
    val normalizedCurrency = currencyCode.trim().uppercase()

    val fields = buildJsonObject {
      put("name", strVal(name.trim()))
      put("code", strVal(normalizedCode))
      put("currencyCode", strVal(normalizedCurrency))
      put("timezone", strVal(timezone.trim()))
      put("environment", strVal(session.environment.name))
    }
    commitWrites(
      cfg = cfg,
      idToken = session.idToken,
      writes = listOf(
        buildWrite(
          docName = storeDocName,
          fields = fields,
          exists = true,
          updateMaskPaths = listOf("name", "code", "currencyCode", "timezone", "environment"),
          serverTimestampFields = listOf("updatedAt"),
        )
      ),
    )
    store.copy(
      name = name.trim(),
      code = normalizedCode,
      currencyCode = normalizedCurrency,
      timezone = timezone.trim(),
      environment = session.environment,
      updatedAtEpochMs = currentEpochMillis(),
    )
  }

  override suspend fun fetchStoreMembers(
    session: AuthSession,
    store: Store,
  ): AppResult<List<EmployeeMembership>> = safeFirestoreCall("fetchStoreMembers") {
    val cfg = configProvider()
    val queryBody = buildJsonObject {
      put(
        "structuredQuery",
        buildJsonObject {
          put("from", buildJsonArray { add(buildJsonObject { put("collectionId", "members") }) })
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
    runStructuredQuery(cfg, session.idToken, parentDocPath = "stores/${store.id}", queryBody = queryBody)
      .map { it.toMembership(store.id) }
  }

  override suspend fun addOrInviteMember(
    session: AuthSession,
    store: Store,
    email: String,
    displayName: String,
    role: EmployeeRole,
    employeeUid: String?,
  ): AppResult<EmployeeMembership> = safeFirestoreCall("addOrInviteMember") {
    val cfg = configProvider()
    val prefix = documentPrefix(cfg)
    val cleanEmail = email.trim().lowercase()
    val cleanUid = employeeUid?.trim().orEmpty()
    val memberDocId = if (cleanUid.isNotBlank()) cleanUid else "inv_${cleanEmail.toFirestoreSafeId()}"
    val status = if (cleanUid.isNotBlank()) MembershipStatus.ACTIVE else MembershipStatus.INVITED
    val updatedMemberUids = if (cleanUid.isNotBlank() && cleanUid !in store.memberUids) {
      store.memberUids + cleanUid
    } else {
      store.memberUids
    }

    val memberDocName = "$prefix/stores/${store.id}/members/$memberDocId"
    val storeDocName = "$prefix/stores/${store.id}"
    val auditDocName = "$prefix/stores/${store.id}/audit_logs/${generateUuid("log")}"

    val memberFields = buildJsonObject {
      put("storeId", strVal(store.id))
      put("userId", strVal(cleanUid))
      put("email", strVal(cleanEmail))
      put("displayName", strVal(displayName.trim().ifBlank { cleanEmail.substringBefore('@') }))
      put("role", strVal(role.name))
      put("status", strVal(status.name))
      put("invitedByUid", strVal(session.user.uid))
      put("memberUids", strArrayVal(updatedMemberUids))
    }

    val writes = mutableListOf(
      buildWrite(
        docName = memberDocName,
        fields = memberFields,
        exists = null,
        serverTimestampFields = listOf("createdAt", "updatedAt"),
      ),
      buildWrite(
        docName = auditDocName,
        fields = buildJsonObject {
          put("storeId", strVal(store.id))
          put("storeOwnerUid", strVal(store.ownerUid))
          put("actorUid", strVal(session.user.uid))
          put("actorEmail", strVal(session.user.email))
          put("action", strVal("MEMBER_ADDED"))
          put("details", strVal("Added $cleanEmail as ${role.name} (${status.name})"))
        },
        exists = false,
        serverTimestampFields = listOf("createdAt"),
      ),
    )

    if (cleanUid.isNotBlank() && cleanUid !in store.memberUids) {
      writes.add(
        buildWrite(
          docName = storeDocName,
          fields = buildJsonObject { put("memberUids", strArrayVal(updatedMemberUids)) },
          exists = true,
          updateMaskPaths = listOf("memberUids"),
          serverTimestampFields = listOf("updatedAt"),
        )
      )
    } else if (cleanUid.isBlank()) {
      val inviteId = "${store.id}_${cleanEmail.toFirestoreSafeId()}".take(120)
      val inviteDocName = "$prefix/invites/$inviteId"
      writes.add(
        buildWrite(
          docName = inviteDocName,
          fields = buildJsonObject {
            put("storeId", strVal(store.id))
            put("storeName", strVal(store.name))
            put("storeCode", strVal(store.code))
            put("memberDocId", strVal(memberDocId))
            put("email", strVal(cleanEmail))
            put("role", strVal(role.name))
            put("status", strVal(InviteStatus.PENDING.name))
            put("invitedByUid", strVal(session.user.uid))
          },
          exists = null,
          serverTimestampFields = listOf("createdAt", "updatedAt"),
        )
      )
    }

    commitWrites(cfg, session.idToken, writes)
    val now = currentEpochMillis()
    EmployeeMembership(
      id = memberDocId,
      storeId = store.id,
      userId = cleanUid,
      email = cleanEmail,
      displayName = displayName.trim().ifBlank { cleanEmail.substringBefore('@') },
      role = role,
      status = status,
      invitedByUid = session.user.uid,
      memberUids = updatedMemberUids,
      createdAtEpochMs = now,
      updatedAtEpochMs = now,
    )
  }

  override suspend fun updateMemberRoleAndStatus(
    session: AuthSession,
    store: Store,
    member: EmployeeMembership,
    newRole: EmployeeRole,
    newStatus: MembershipStatus,
  ): AppResult<EmployeeMembership> = safeFirestoreCall("updateMemberRoleAndStatus") {
    val cfg = configProvider()
    val prefix = documentPrefix(cfg)
    val memberDocName = "$prefix/stores/${store.id}/members/${member.id}"
    val auditDocName = "$prefix/stores/${store.id}/audit_logs/${generateUuid("log")}"

    val memberFields = buildJsonObject {
      put("role", strVal(newRole.name))
      put("status", strVal(newStatus.name))
    }
    val auditFields = buildJsonObject {
      put("storeId", strVal(store.id))
      put("storeOwnerUid", strVal(store.ownerUid))
      put("actorUid", strVal(session.user.uid))
      put("actorEmail", strVal(session.user.email))
      put("action", strVal("MEMBER_UPDATED"))
      put("details", strVal("Updated ${member.email} -> role=${newRole.name}, status=${newStatus.name}"))
    }
    commitWrites(
      cfg = cfg,
      idToken = session.idToken,
      writes = listOf(
        buildWrite(
          docName = memberDocName,
          fields = memberFields,
          exists = true,
          updateMaskPaths = listOf("role", "status"),
          serverTimestampFields = listOf("updatedAt"),
        ),
        buildWrite(
          docName = auditDocName,
          fields = auditFields,
          exists = false,
          serverTimestampFields = listOf("createdAt"),
        ),
      ),
    )
    member.copy(role = newRole, status = newStatus, updatedAtEpochMs = currentEpochMillis())
  }

  override suspend fun fetchPendingInvites(session: AuthSession): AppResult<List<StoreInvite>> =
    safeFirestoreCall("fetchPendingInvites") {
      val cfg = configProvider()
      val queryBody = buildJsonObject {
        put(
          "structuredQuery",
          buildJsonObject {
            put("from", buildJsonArray { add(buildJsonObject { put("collectionId", "invites") }) })
            put(
              "where",
              buildJsonObject {
                put(
                  "fieldFilter",
                  buildJsonObject {
                    put("field", buildJsonObject { put("fieldPath", "email") })
                    put("op", "EQUAL")
                    put("value", strVal(session.user.email.lowercase()))
                  }
                )
              }
            )
          }
        )
      }
      runStructuredQuery(cfg, session.idToken, parentDocPath = null, queryBody = queryBody)
        .map { it.toInvite() }
        .filter { it.status == InviteStatus.PENDING }
    }

  override suspend fun acceptInvite(
    session: AuthSession,
    invite: StoreInvite,
  ): AppResult<Unit> = safeFirestoreCall("acceptInvite") {
    val cfg = configProvider()
    val prefix = documentPrefix(cfg)
    val inviteDocName = "$prefix/invites/${invite.id}"
    val memberDocName = "$prefix/stores/${invite.storeId}/members/${invite.memberDocId}"

    val existingMemberResp = httpClient.get("${cfg.firestoreDocumentsRootUrl}/stores/${invite.storeId}/members/${invite.memberDocId}") {
      header(HttpHeaders.Authorization, "Bearer ${session.idToken}")
    }
    val existingMemberUids = if (existingMemberResp.status.isSuccess()) {
      ThsmsJson.parseToJsonElement(existingMemberResp.bodyAsText()).jsonObject.toMembership(invite.storeId).memberUids
    } else {
      emptyList()
    }
    val nextUids = (existingMemberUids + session.user.uid).distinct()

    commitWrites(
      cfg = cfg,
      idToken = session.idToken,
      writes = listOf(
        buildWrite(
          docName = inviteDocName,
          fields = buildJsonObject {
            put("status", strVal(InviteStatus.ACCEPTED.name))
            put("acceptedByUid", strVal(session.user.uid))
          },
          exists = true,
          updateMaskPaths = listOf("status", "acceptedByUid"),
          serverTimestampFields = listOf("updatedAt"),
        ),
        buildWrite(
          docName = memberDocName,
          fields = buildJsonObject {
            put("userId", strVal(session.user.uid))
            put("displayName", strVal(session.user.displayName.ifBlank { session.user.email.substringBefore('@') }))
            put("status", strVal(MembershipStatus.ACTIVE.name))
            put("memberUids", strArrayVal(nextUids))
          },
          exists = true,
          updateMaskPaths = listOf("userId", "displayName", "status", "memberUids"),
          serverTimestampFields = listOf("updatedAt"),
        ),
      ),
    )
  }

  override suspend fun fetchAuditLogs(
    session: AuthSession,
    store: Store,
  ): AppResult<List<AuditLogEntry>> = safeFirestoreCall("fetchAuditLogs") {
    val cfg = configProvider()
    val filterField = if (store.ownerUid == session.user.uid) "storeOwnerUid" else "actorUid"
    val queryBody = buildJsonObject {
      put(
        "structuredQuery",
        buildJsonObject {
          put("from", buildJsonArray { add(buildJsonObject { put("collectionId", "audit_logs") }) })
          put(
            "where",
            buildJsonObject {
              put(
                "fieldFilter",
                buildJsonObject {
                  put("field", buildJsonObject { put("fieldPath", filterField) })
                  put("op", "EQUAL")
                  put("value", strVal(session.user.uid))
                }
              )
            }
          )
        }
      )
    }
    runStructuredQuery(cfg, session.idToken, parentDocPath = "stores/${store.id}", queryBody = queryBody)
      .map { it.toAuditLog(store.id) }
      .sortedByDescending { it.createdAtEpochMs }
  }

  private suspend fun runStructuredQuery(
    cfg: FirebaseEnvironmentConfig,
    idToken: String,
    parentDocPath: String?,
    queryBody: JsonObject,
  ): List<JsonObject> {
    val base = cfg.firestoreDocumentsRootUrl
    val url = if (parentDocPath.isNullOrBlank()) {
      "$base:runQuery"
    } else {
      "$base/$parentDocPath:runQuery"
    }
    val response = httpClient.post(url) {
      header(HttpHeaders.Authorization, "Bearer $idToken")
      contentType(ContentType.Application.Json)
      setBody(queryBody)
    }
    val raw = response.bodyAsText()
    if (!response.status.isSuccess()) {
      throw IllegalStateException("Firestore REST query failed (${response.status.value}): $raw")
    }
    val arr = ThsmsJson.parseToJsonElement(raw).jsonArray
    return arr.mapNotNull { el ->
      el.jsonObject["document"]?.jsonObject
    }
  }

  private suspend fun commitWrites(
    cfg: FirebaseEnvironmentConfig,
    idToken: String,
    writes: List<JsonObject>,
  ) {
    val url = "${cfg.firestoreDocumentsRootUrl}:commit"
    val body = buildJsonObject {
      put("writes", JsonArray(writes))
    }
    val response = httpClient.post(url) {
      header(HttpHeaders.Authorization, "Bearer $idToken")
      contentType(ContentType.Application.Json)
      setBody(body)
    }
    if (!response.status.isSuccess()) {
      throw IllegalStateException("Firestore REST commit failed (${response.status.value}): ${response.bodyAsText()}")
    }
  }

  private fun documentPrefix(cfg: FirebaseEnvironmentConfig): String =
    "projects/${cfg.projectId}/databases/${cfg.firestoreDatabaseId}/documents"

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

  private suspend inline fun <T> safeFirestoreCall(
    opName: String,
    crossinline block: suspend () -> T,
  ): AppResult<T> = safeSuspendCall(
    mapError = { err ->
      val msg = err.message ?: "Firestore REST error during $opName"
      if (msg.contains("403") || msg.contains("PERMISSION_DENIED", ignoreCase = true)) {
        AppError.Authorization(msg, err)
      } else if (msg.contains("401") || msg.contains("UNAUTHENTICATED", ignoreCase = true)) {
        AppError.Authentication(msg, err)
      } else {
        AppError.Network(msg, err)
      }
    },
    block = block,
  )

  private fun strVal(value: String): JsonObject = buildJsonObject { put("stringValue", value) }
  private fun boolVal(value: Boolean): JsonObject = buildJsonObject { put("booleanValue", value) }
  private fun strArrayVal(values: List<String>): JsonObject = buildJsonObject {
    put(
      "arrayValue",
      buildJsonObject {
        put("values", JsonArray(values.map { strVal(it) }))
      }
    )
  }

  private fun JsonObject.docId(): String =
    this["name"]?.jsonPrimitive?.content?.substringAfterLast('/') ?: ""

  private fun JsonObject.fieldString(key: String): String =
    this["fields"]?.jsonObject?.get(key)?.jsonObject?.get("stringValue")?.jsonPrimitive?.content ?: ""

  private fun JsonObject.fieldBool(key: String, default: Boolean = false): Boolean =
    this["fields"]?.jsonObject?.get(key)?.jsonObject?.get("booleanValue")?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: default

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

  private fun JsonObject.toUserProfile(uid: String): UserProfile = UserProfile(
    userId = fieldString("userId").ifBlank { uid },
    email = fieldString("email"),
    displayName = fieldString("displayName"),
    environment = EnvironmentMode.fromTag(fieldString("environment")),
    activeStoreId = fieldString("activeStoreId").takeIf { it.isNotBlank() },
    createdAtEpochMs = fieldTimestampMs("createdAt"),
    updatedAtEpochMs = fieldTimestampMs("updatedAt"),
  )

  private fun JsonObject.toStore(): Store = Store(
    id = docId(),
    name = fieldString("name"),
    code = fieldString("code"),
    currencyCode = fieldString("currencyCode"),
    timezone = fieldString("timezone"),
    ownerUid = fieldString("ownerUid"),
    environment = EnvironmentMode.fromTag(fieldString("environment")),
    initialized = fieldBool("initialized", true),
    memberUids = fieldStringList("memberUids"),
    createdAtEpochMs = fieldTimestampMs("createdAt"),
    updatedAtEpochMs = fieldTimestampMs("updatedAt"),
  )

  private fun JsonObject.toMembership(storeId: String): EmployeeMembership = EmployeeMembership(
    id = docId(),
    storeId = fieldString("storeId").ifBlank { storeId },
    userId = fieldString("userId"),
    email = fieldString("email"),
    displayName = fieldString("displayName"),
    role = EmployeeRole.fromWire(fieldString("role")),
    status = MembershipStatus.fromWire(fieldString("status")),
    invitedByUid = fieldString("invitedByUid"),
    memberUids = fieldStringList("memberUids"),
    createdAtEpochMs = fieldTimestampMs("createdAt"),
    updatedAtEpochMs = fieldTimestampMs("updatedAt"),
  )

  private fun JsonObject.toInvite(): StoreInvite = StoreInvite(
    id = docId(),
    storeId = fieldString("storeId"),
    storeName = fieldString("storeName"),
    storeCode = fieldString("storeCode"),
    memberDocId = fieldString("memberDocId"),
    email = fieldString("email"),
    role = EmployeeRole.fromWire(fieldString("role")),
    status = InviteStatus.fromWire(fieldString("status")),
    invitedByUid = fieldString("invitedByUid"),
    acceptedByUid = fieldString("acceptedByUid").takeIf { it.isNotBlank() },
    createdAtEpochMs = fieldTimestampMs("createdAt"),
    updatedAtEpochMs = fieldTimestampMs("updatedAt"),
  )

  private fun JsonObject.toAuditLog(storeId: String): AuditLogEntry = AuditLogEntry(
    id = docId(),
    storeId = fieldString("storeId").ifBlank { storeId },
    storeOwnerUid = fieldString("storeOwnerUid"),
    actorUid = fieldString("actorUid"),
    actorEmail = fieldString("actorEmail"),
    action = fieldString("action"),
    details = fieldString("details"),
    createdAtEpochMs = fieldTimestampMs("createdAt"),
  )
}
