package com.thsms.shared.business

import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppLogger
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.core.FirebaseEnvironmentConfig
import com.thsms.shared.core.currentEpochMillis
import com.thsms.shared.domain.gateway.AuthCredentialInput
import com.thsms.shared.domain.gateway.AuthGateway
import com.thsms.shared.domain.gateway.MembershipRepository
import com.thsms.shared.domain.gateway.SessionRepository
import com.thsms.shared.domain.gateway.StoreGateway
import com.thsms.shared.domain.gateway.StoreRepository
import com.thsms.shared.domain.model.AppDestination
import com.thsms.shared.domain.model.AuditLogEntry
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.EmployeeMembership
import com.thsms.shared.domain.model.EmployeeRole
import com.thsms.shared.domain.model.MembershipStatus
import com.thsms.shared.domain.model.SessionState
import com.thsms.shared.domain.model.Store
import com.thsms.shared.domain.model.StoreInvite
import com.thsms.shared.domain.model.UserProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ThsmsAppState(
  val sessionState: SessionState = SessionState.Initializing,
  val environment: EnvironmentMode = EnvironmentMode.DEV,
  val firebaseConfig: FirebaseEnvironmentConfig = FirebaseEnvironmentConfig(),
  val selectedDestination: AppDestination = AppDestination.DASHBOARD,
  val members: List<EmployeeMembership> = emptyList(),
  val auditLogs: List<AuditLogEntry> = emptyList(),
  val isBusy: Boolean = false,
  val bannerError: String? = null,
  val bannerInfo: String? = null,
  val platformName: String = "",
  val supportsBrowserOAuth: Boolean = false,
)

class ThsmsSessionCoordinator(
  private val authGateway: AuthGateway,
  private val storeGateway: StoreGateway,
  private val sessionRepository: SessionRepository,
  private val storeRepository: StoreRepository,
  private val membershipRepository: MembershipRepository,
  private val configProvider: () -> FirebaseEnvironmentConfig,
  private val onEnvironmentChanged: (EnvironmentMode) -> Unit,
  dispatchers: AppDispatchers,
) {
  private val scope = CoroutineScope(SupervisorJob() + dispatchers.main)
  private var membersObserverJob: Job? = null

  private val _state = MutableStateFlow(
    ThsmsAppState(
      firebaseConfig = configProvider(),
      platformName = authGateway.platformName,
      supportsBrowserOAuth = authGateway.supportsInteractiveBrowserOAuth,
    )
  )
  val state: StateFlow<ThsmsAppState> = _state.asStateFlow()

  fun bootstrap() {
    scope.launch {
      val savedEnv = sessionRepository.getSelectedEnvironment()
      onEnvironmentChanged(savedEnv)
      _state.update {
        it.copy(
          environment = savedEnv,
          firebaseConfig = configProvider(),
          sessionState = SessionState.Initializing,
          bannerError = null,
        )
      }

      // 1. Check live platform session first (e.g., Firebase.auth.currentUser on Android)
      val liveSession = authGateway.getCurrentSession()
      if (liveSession != null) {
        val normalized = liveSession.copy(environment = savedEnv)
        sessionRepository.saveSession(normalized)
        hydrateAuthenticatedWorkspace(normalized)
        return@launch
      }

      // 2. Check SQLDelight cached session (Windows Desktop REST token or Android silent sign-in)
      val cached = sessionRepository.loadCachedSession(savedEnv)
      if (cached != null) {
        val activeSession = if (cached.isTokenExpiringSoon(currentEpochMillis())) {
          when (val refreshed = authGateway.refreshSession(cached)) {
            is AppResult.Success -> {
              sessionRepository.saveSession(refreshed.value)
              refreshed.value
            }
            is AppResult.Failure -> null
          }
        } else {
          cached
        }
        if (activeSession != null) {
          hydrateAuthenticatedWorkspace(activeSession)
          return@launch
        }
      }

      // 3. Try silent platform auto sign-in (e.g., Credential Manager GetGoogleIdOption on Android)
      when (val silent = authGateway.signIn(AuthCredentialInput.PlatformSilentAutoSignIn, savedEnv)) {
        is AppResult.Success -> {
          sessionRepository.saveSession(silent.value)
          hydrateAuthenticatedWorkspace(silent.value)
        }
        is AppResult.Failure -> {
          _state.update {
            it.copy(
              sessionState = SessionState.Unauthenticated(),
              isBusy = false,
            )
          }
        }
      }
    }
  }

  fun signIn(input: AuthCredentialInput) {
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      val env = _state.value.environment
      when (val result = authGateway.signIn(input, env)) {
        is AppResult.Success -> {
          sessionRepository.saveSession(result.value)
          hydrateAuthenticatedWorkspace(result.value)
        }
        is AppResult.Failure -> {
          val msg = result.error.message
          val isCancel = msg.contains("cancelled", ignoreCase = true)
          _state.update {
            it.copy(
              isBusy = false,
              sessionState = SessionState.Unauthenticated(lastError = if (isCancel) null else msg),
              bannerError = if (isCancel) null else msg,
            )
          }
        }
      }
    }
  }

  fun signInWithEmailPassword(email: String, password: String) {
    val validation = ThsmsValidators.validateEmailPasswordSignIn(email, password)
    if (validation != null) {
      _state.update { it.copy(bannerError = validation.message, bannerInfo = null) }
      return
    }
    signIn(AuthCredentialInput.EmailPasswordSignIn(email = email.trim(), password = password))
  }

  fun signUpWithEmailPassword(
    email: String,
    password: String,
    confirmPassword: String,
    displayName: String,
  ) {
    val validation = ThsmsValidators.validateEmailPasswordSignUp(
      email = email,
      password = password,
      confirmPassword = confirmPassword,
      displayName = displayName,
    )
    if (validation != null) {
      _state.update { it.copy(bannerError = validation.message, bannerInfo = null) }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      val env = _state.value.environment
      when (
        val result = authGateway.signIn(
          AuthCredentialInput.EmailPasswordSignUp(
            email = email.trim(),
            password = password,
            displayName = displayName.trim(),
          ),
          env,
        )
      ) {
        is AppResult.Success -> {
          sessionRepository.saveSession(result.value)
          _state.update {
            it.copy(
              bannerInfo = "Account created. A verification link has been sent to ${result.value.user.email}.",
            )
          }
          hydrateAuthenticatedWorkspace(result.value)
        }
        is AppResult.Failure -> {
          val msg = result.error.message
          _state.update {
            it.copy(
              isBusy = false,
              sessionState = SessionState.Unauthenticated(lastError = msg),
              bannerError = msg,
            )
          }
        }
      }
    }
  }

  fun sendPasswordResetEmail(email: String) {
    val validation = ThsmsValidators.validateEmail(email)
    if (validation != null) {
      _state.update { it.copy(bannerError = validation.message, bannerInfo = null) }
      return
    }
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      val cleanEmail = email.trim()
      when (val res = authGateway.sendPasswordResetEmail(cleanEmail)) {
        is AppResult.Success -> {
          _state.update {
            it.copy(
              isBusy = false,
              bannerInfo = "Password reset instructions sent to $cleanEmail.",
            )
          }
        }
        is AppResult.Failure -> {
          _state.update {
            it.copy(
              isBusy = false,
              bannerError = res.error.message,
            )
          }
        }
      }
    }
  }

  fun sendEmailVerification() {
    val session = currentAuthSession() ?: return
    scope.launch {
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      when (val res = authGateway.sendEmailVerification(session)) {
        is AppResult.Success -> {
          _state.update {
            it.copy(
              isBusy = false,
              bannerInfo = "Verification email sent to ${session.user.email}. Check your inbox and tap Refresh Status.",
            )
          }
        }
        is AppResult.Failure -> {
          _state.update {
            it.copy(
              isBusy = false,
              bannerError = res.error.message,
            )
          }
        }
      }
    }
  }

  fun switchEnvironment(environment: EnvironmentMode) {
    scope.launch {
      sessionRepository.setSelectedEnvironment(environment)
      onEnvironmentChanged(environment)
      _state.update {
        it.copy(
          environment = environment,
          firebaseConfig = configProvider(),
          bannerInfo = "Switched to ${environment.label} environment.",
          bannerError = null,
        )
      }
      val currentSession = currentAuthSession() ?: return@launch
      val updatedSession = currentSession.copy(environment = environment)
      sessionRepository.saveSession(updatedSession)
      val activeStoreId = (state.value.sessionState as? SessionState.Authenticated)?.activeStore?.id
      storeGateway.updateUserEnvironment(updatedSession, environment, activeStoreId)
      hydrateAuthenticatedWorkspace(updatedSession)
    }
  }

  fun refreshToken() {
    scope.launch {
      val session = currentAuthSession() ?: return@launch
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      when (val refreshed = authGateway.refreshSession(session)) {
        is AppResult.Success -> {
          sessionRepository.saveSession(refreshed.value)
          hydrateAuthenticatedWorkspace(refreshed.value)
          _state.update { it.copy(bannerInfo = "Account status refreshed.") }
        }
        is AppResult.Failure -> {
          _state.update { it.copy(isBusy = false, bannerError = refreshed.error.message) }
        }
      }
    }
  }

  fun initializeStore(
    name: String,
    code: String,
    currencyCode: String,
    timezone: String,
  ) {
    scope.launch {
      val validation = ThsmsValidators.validateStoreInput(name, code, currencyCode, timezone)
      if (validation != null) {
        _state.update { it.copy(bannerError = validation.message) }
        return@launch
      }
      val session = currentAuthSession() ?: return@launch
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      when (val result = storeRepository.initializeStore(session, name, code, currencyCode, timezone)) {
        is AppResult.Success -> {
          _state.update { it.copy(bannerInfo = "${result.value.first.name} is ready.") }
          hydrateAuthenticatedWorkspace(session, preferredStoreId = result.value.first.id)
        }
        is AppResult.Failure -> {
          _state.update { it.copy(isBusy = false, bannerError = result.error.message) }
        }
      }
    }
  }

  fun updateStoreSettings(
    name: String,
    code: String,
    currencyCode: String,
    timezone: String,
  ) {
    scope.launch {
      val authState = _state.value.sessionState as? SessionState.Authenticated ?: return@launch
      if (!authState.capabilities.canEditStoreSettings) {
        _state.update { it.copy(bannerError = "Your role cannot modify store settings.") }
        return@launch
      }
      val validation = ThsmsValidators.validateStoreInput(name, code, currencyCode, timezone)
      if (validation != null) {
        _state.update { it.copy(bannerError = validation.message) }
        return@launch
      }
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      when (val result = storeRepository.updateStore(authState.session, authState.activeStore, name, code, currencyCode, timezone)) {
        is AppResult.Success -> {
          _state.update {
            it.copy(
              isBusy = false,
              sessionState = authState.copy(activeStore = result.value),
              bannerInfo = "Store settings updated.",
            )
          }
        }
        is AppResult.Failure -> {
          _state.update { it.copy(isBusy = false, bannerError = result.error.message) }
        }
      }
    }
  }

  fun selectStore(storeId: String) {
    scope.launch {
      val session = currentAuthSession() ?: return@launch
      storeGateway.updateUserEnvironment(session, _state.value.environment, storeId)
      hydrateAuthenticatedWorkspace(session, preferredStoreId = storeId)
    }
  }

  fun acceptInvite(invite: StoreInvite) {
    scope.launch {
      val session = currentAuthSession() ?: return@launch
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      when (val res = membershipRepository.acceptInvite(session, invite)) {
        is AppResult.Success -> {
          storeGateway.updateUserEnvironment(session, _state.value.environment, invite.storeId)
          _state.update { it.copy(bannerInfo = "Accepted invite for ${invite.storeName}.") }
          hydrateAuthenticatedWorkspace(session, preferredStoreId = invite.storeId)
        }
        is AppResult.Failure -> {
          _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
        }
      }
    }
  }

  fun addOrInviteEmployee(
    email: String,
    displayName: String,
    role: EmployeeRole,
    employeeUid: String?,
  ) {
    scope.launch {
      val authState = _state.value.sessionState as? SessionState.Authenticated ?: return@launch
      if (!authState.capabilities.canManageEmployees) {
        _state.update { it.copy(bannerError = "Only Store Owners and Managers can manage team members.") }
        return@launch
      }
      val validation = ThsmsValidators.validateMemberInvite(email, displayName, role, employeeUid)
      if (validation != null) {
        _state.update { it.copy(bannerError = validation.message) }
        return@launch
      }
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      when (
        val res = membershipRepository.addOrInviteMember(
          session = authState.session,
          store = authState.activeStore,
          email = email,
          displayName = displayName,
          role = role,
          employeeUid = employeeUid,
        )
      ) {
        is AppResult.Success -> {
          _state.update { it.copy(bannerInfo = "${res.value.email} added as ${res.value.role.title}.") }
          syncStoreDetails(authState.session, authState.activeStore, authState.capabilities.canViewAuditLogs)
        }
        is AppResult.Failure -> {
          _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
        }
      }
    }
  }

  fun updateEmployeeRoleOrStatus(
    member: EmployeeMembership,
    newRole: EmployeeRole,
    newStatus: MembershipStatus,
  ) {
    scope.launch {
      val authState = _state.value.sessionState as? SessionState.Authenticated ?: return@launch
      if (!authState.capabilities.canManageEmployees) {
        _state.update { it.copy(bannerError = "Only Store Owners and Managers can update employee roles.") }
        return@launch
      }
      if (member.role == EmployeeRole.OWNER || newRole == EmployeeRole.OWNER) {
        _state.update { it.copy(bannerError = "Owner role cannot be reassigned or duplicated.") }
        return@launch
      }
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      when (
        val res = membershipRepository.updateMember(
          session = authState.session,
          store = authState.activeStore,
          member = member,
          newRole = newRole,
          newStatus = newStatus,
        )
      ) {
        is AppResult.Success -> {
          _state.update { it.copy(bannerInfo = "Updated ${res.value.email} (${res.value.role.title}, ${res.value.status.label}).") }
          syncStoreDetails(authState.session, authState.activeStore, authState.capabilities.canViewAuditLogs)
        }
        is AppResult.Failure -> {
          _state.update { it.copy(isBusy = false, bannerError = res.error.message) }
        }
      }
    }
  }

  fun navigateTo(destination: AppDestination) {
    val authState = _state.value.sessionState as? SessionState.Authenticated ?: return
    val resolved = RoleNavigationResolver.coerceDestination(destination, authState.capabilities)
    if (resolved != destination) {
      _state.update { it.copy(bannerError = "Role ${authState.activeMembership.role.title} cannot access ${destination.label}.") }
    }
    _state.update { it.copy(selectedDestination = resolved) }
  }

  fun clearBanners() {
    _state.update { it.copy(bannerError = null, bannerInfo = null) }
  }

  fun logout() {
    scope.launch {
      membersObserverJob?.cancel()
      membersObserverJob = null
      _state.update { it.copy(isBusy = true, bannerError = null, bannerInfo = null) }
      authGateway.signOut()
      sessionRepository.clearSession()
      storeRepository.clearCache()
      membershipRepository.clearCache()
      _state.update {
        it.copy(
          sessionState = SessionState.Unauthenticated(),
          selectedDestination = AppDestination.DASHBOARD,
          members = emptyList(),
          auditLogs = emptyList(),
          isBusy = false,
          bannerInfo = "You have been signed out.",
        )
      }
    }
  }

  private suspend fun hydrateAuthenticatedWorkspace(
    session: AuthSession,
    preferredStoreId: String? = null,
  ) {
    try {
      val profile = when (val p = storeGateway.ensureUserProfile(session)) {
        is AppResult.Success -> p.value
        is AppResult.Failure -> {
          AppLogger.warn("ThsmsCoordinator", "Profile sync failed: ${p.error.message}")
          UserProfile(
            userId = session.user.uid,
            email = session.user.email,
            displayName = session.user.displayName,
            environment = session.environment,
          )
        }
      }

      val storesResult = storeRepository.syncStores(session)
      val stores = when (storesResult) {
        is AppResult.Success -> storesResult.value
        is AppResult.Failure -> {
          _state.update {
            it.copy(
              isBusy = false,
              sessionState = SessionState.StoreSetupRequired(session = session, profile = profile),
              bannerError = storesResult.error.message,
            )
          }
          return
        }
      }

      if (stores.isEmpty()) {
        val invites = when (val inv = membershipRepository.fetchPendingInvites(session)) {
          is AppResult.Success -> inv.value
          is AppResult.Failure -> emptyList()
        }
        _state.update {
          it.copy(
            isBusy = false,
            sessionState = SessionState.StoreSetupRequired(
              session = session,
              profile = profile,
              pendingInvites = invites,
            ),
          )
        }
        return
      }

      val targetId = preferredStoreId ?: profile.activeStoreId
      val activeStore = stores.firstOrNull { it.id == targetId } ?: stores.first()

      val members = when (val m = membershipRepository.syncMembers(session, activeStore)) {
        is AppResult.Success -> m.value
        is AppResult.Failure -> emptyList()
      }

      val activeMembership = members.firstOrNull { it.userId == session.user.uid }
        ?: if (activeStore.ownerUid == session.user.uid) {
          EmployeeMembership(
            id = session.user.uid,
            storeId = activeStore.id,
            userId = session.user.uid,
            email = session.user.email,
            displayName = session.user.displayName,
            role = EmployeeRole.OWNER,
            status = MembershipStatus.ACTIVE,
            invitedByUid = session.user.uid,
            memberUids = activeStore.memberUids,
          )
        } else {
          EmployeeMembership(
            id = session.user.uid,
            storeId = activeStore.id,
            userId = session.user.uid,
            email = session.user.email,
            displayName = session.user.displayName,
            role = EmployeeRole.VIEWER,
            status = MembershipStatus.ACTIVE,
            invitedByUid = activeStore.ownerUid,
            memberUids = activeStore.memberUids,
          )
        }

      if (activeMembership.status == MembershipStatus.SUSPENDED) {
        _state.update {
          it.copy(
            isBusy = false,
            sessionState = SessionState.StoreSetupRequired(session = session, profile = profile),
            bannerError = "Your membership in ${activeStore.name} is suspended. Contact the Store Owner.",
          )
        }
        return
      }

      val capabilities = RoleNavigationResolver.resolve(activeMembership.role)
      val coercedDest = RoleNavigationResolver.coerceDestination(_state.value.selectedDestination, capabilities)
      val auditLogs = if (capabilities.canViewAuditLogs) {
        when (val logs = membershipRepository.fetchAuditLogs(session, activeStore)) {
          is AppResult.Success -> logs.value
          is AppResult.Failure -> emptyList()
        }
      } else {
        emptyList()
      }

      observeLocalMembers(activeStore.id)

      _state.update {
        it.copy(
          isBusy = false,
          selectedDestination = coercedDest,
          members = members,
          auditLogs = auditLogs,
          sessionState = SessionState.Authenticated(
            session = session,
            profile = profile,
            activeStore = activeStore,
            availableStores = stores,
            activeMembership = activeMembership,
            capabilities = capabilities,
          ),
        )
      }
    } catch (e: CancellationException) {
      throw e
    } catch (t: Throwable) {
      AppLogger.error("ThsmsCoordinator", "Failed to hydrate workspace", t)
      _state.update {
        it.copy(
          isBusy = false,
          bannerError = t.message ?: "Unable to load your store workspace.",
        )
      }
    }
  }

  private fun observeLocalMembers(storeId: String) {
    membersObserverJob?.cancel()
    membersObserverJob = scope.launch {
      membershipRepository.observeCachedMembers(storeId).collect { cachedMembers ->
        if (cachedMembers.isNotEmpty()) {
          _state.update { it.copy(members = cachedMembers) }
        }
      }
    }
  }

  private suspend fun syncStoreDetails(
    session: AuthSession,
    store: Store,
    includeAuditLogs: Boolean,
  ) {
    val members = when (val res = membershipRepository.syncMembers(session, store)) {
      is AppResult.Success -> res.value
      is AppResult.Failure -> _state.value.members
    }
    val logs = if (includeAuditLogs) {
      when (val res = membershipRepository.fetchAuditLogs(session, store)) {
        is AppResult.Success -> res.value
        is AppResult.Failure -> _state.value.auditLogs
      }
    } else {
      emptyList()
    }
    _state.update { it.copy(isBusy = false, members = members, auditLogs = logs) }
  }

  private fun currentAuthSession(): AuthSession? = when (val s = _state.value.sessionState) {
    is SessionState.Authenticated -> s.session
    is SessionState.StoreSetupRequired -> s.session
    else -> sessionRepository.currentSession.value
  }
}
