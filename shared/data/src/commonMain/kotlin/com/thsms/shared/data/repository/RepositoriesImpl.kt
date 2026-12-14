package com.thsms.shared.data.repository

import com.thsms.shared.core.AppResult
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.core.FirebaseEnvironmentConfig
import com.thsms.shared.core.onSuccess
import com.thsms.shared.database.ThsmsLocalDataSource
import com.thsms.shared.domain.gateway.MembershipRepository
import com.thsms.shared.domain.gateway.SessionRepository
import com.thsms.shared.domain.gateway.StoreGateway
import com.thsms.shared.domain.gateway.StoreRepository
import com.thsms.shared.domain.model.AuditLogEntry
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.EmployeeMembership
import com.thsms.shared.domain.model.EmployeeRole
import com.thsms.shared.domain.model.MembershipStatus
import com.thsms.shared.domain.model.Store
import com.thsms.shared.domain.model.StoreInvite
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SessionRepositoryImpl(
  private val localDataSource: ThsmsLocalDataSource,
  private val configProvider: () -> FirebaseEnvironmentConfig,
) : SessionRepository {
  private val _currentSession = MutableStateFlow<AuthSession?>(null)
  override val currentSession: StateFlow<AuthSession?> = _currentSession.asStateFlow()

  override suspend fun loadCachedSession(environment: EnvironmentMode): AuthSession? {
    val cached = localDataSource.getSession(environment)
    _currentSession.value = cached
    return cached
  }

  override suspend fun saveSession(session: AuthSession) {
    localDataSource.saveSession(session)
    _currentSession.value = session
  }

  override suspend fun clearSession() {
    localDataSource.clearSessions()
    _currentSession.value = null
  }

  override suspend fun getSelectedEnvironment(): EnvironmentMode =
    localDataSource.getSelectedEnvironment()

  override suspend fun setSelectedEnvironment(environment: EnvironmentMode) {
    val cfg = configProvider()
    localDataSource.saveSelectedEnvironment(
      environment = environment,
      projectId = cfg.projectId,
      databaseId = cfg.firestoreDatabaseId,
    )
  }
}

class StoreRepositoryImpl(
  private val storeGateway: StoreGateway,
  private val localDataSource: ThsmsLocalDataSource,
) : StoreRepository {
  override fun observeCachedStores(): Flow<List<Store>> = localDataSource.observeStores()

  override suspend fun syncStores(session: AuthSession): AppResult<List<Store>> =
    storeGateway.fetchAccessibleStores(session).onSuccess { stores ->
      localDataSource.replaceStores(stores)
    }

  override suspend fun initializeStore(
    session: AuthSession,
    name: String,
    code: String,
    currencyCode: String,
    timezone: String,
  ): AppResult<Pair<Store, EmployeeMembership>> =
    storeGateway.initializeStore(session, name, code, currencyCode, timezone).onSuccess { (store, member) ->
      localDataSource.upsertStore(store)
      localDataSource.upsertMember(member)
    }

  override suspend fun updateStore(
    session: AuthSession,
    store: Store,
    name: String,
    code: String,
    currencyCode: String,
    timezone: String,
  ): AppResult<Store> =
    storeGateway.updateStore(session, store, name, code, currencyCode, timezone).onSuccess { updated ->
      localDataSource.upsertStore(updated)
    }

  override suspend fun clearCache() {
    localDataSource.clearStores()
  }
}

class MembershipRepositoryImpl(
  private val storeGateway: StoreGateway,
  private val localDataSource: ThsmsLocalDataSource,
) : MembershipRepository {
  override fun observeCachedMembers(storeId: String): Flow<List<EmployeeMembership>> =
    localDataSource.observeMembers(storeId)

  override suspend fun syncMembers(
    session: AuthSession,
    store: Store,
  ): AppResult<List<EmployeeMembership>> =
    storeGateway.fetchStoreMembers(session, store).onSuccess { members ->
      localDataSource.replaceMembers(store.id, members)
    }

  override suspend fun addOrInviteMember(
    session: AuthSession,
    store: Store,
    email: String,
    displayName: String,
    role: EmployeeRole,
    employeeUid: String?,
  ): AppResult<EmployeeMembership> =
    storeGateway.addOrInviteMember(session, store, email, displayName, role, employeeUid)
      .onSuccess { member ->
        localDataSource.upsertMember(member)
      }

  override suspend fun updateMember(
    session: AuthSession,
    store: Store,
    member: EmployeeMembership,
    newRole: EmployeeRole,
    newStatus: MembershipStatus,
  ): AppResult<EmployeeMembership> =
    storeGateway.updateMemberRoleAndStatus(session, store, member, newRole, newStatus)
      .onSuccess { updated ->
        localDataSource.upsertMember(updated)
      }

  override suspend fun fetchPendingInvites(session: AuthSession): AppResult<List<StoreInvite>> =
    storeGateway.fetchPendingInvites(session)

  override suspend fun acceptInvite(session: AuthSession, invite: StoreInvite): AppResult<Unit> =
    storeGateway.acceptInvite(session, invite)

  override suspend fun fetchAuditLogs(session: AuthSession, store: Store): AppResult<List<AuditLogEntry>> =
    storeGateway.fetchAuditLogs(session, store)

  override suspend fun clearCache() {
    localDataSource.clearMembers()
  }
}
