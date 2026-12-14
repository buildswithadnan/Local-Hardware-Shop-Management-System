package com.thsms.shared.business

import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.core.FirebaseEnvironmentConfig
import com.thsms.shared.data.repository.MembershipRepositoryImpl
import com.thsms.shared.data.repository.SessionRepositoryImpl
import com.thsms.shared.data.repository.StoreRepositoryImpl
import com.thsms.shared.database.SqlDriverFactory
import com.thsms.shared.database.ThsmsLocalDataSource
import com.thsms.shared.domain.gateway.AuthCredentialInput
import com.thsms.shared.domain.gateway.AuthGateway
import com.thsms.shared.domain.gateway.StoreGateway
import com.thsms.shared.domain.model.AppDestination
import com.thsms.shared.domain.model.AuditLogEntry
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.AuthUser
import com.thsms.shared.domain.model.EmployeeMembership
import com.thsms.shared.domain.model.EmployeeRole
import com.thsms.shared.domain.model.MembershipStatus
import com.thsms.shared.domain.model.PosModuleStatus
import com.thsms.shared.domain.model.SessionState
import com.thsms.shared.domain.model.Store
import com.thsms.shared.domain.model.StoreInvite
import com.thsms.shared.domain.model.UserProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ThsmsBusinessTests {
  private val testDispatcher = StandardTestDispatcher()

  @BeforeTest
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
  }

  @AfterTest
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun `role navigation enforces capabilities and activates POS for cashiers, managers, and owners`() {
    val ownerCaps = RoleNavigationResolver.resolve(EmployeeRole.OWNER)
    assertTrue(ownerCaps.canEditStoreSettings)
    assertTrue(ownerCaps.canManageEmployees)
    assertTrue(ownerCaps.canUsePos)
    assertTrue(ownerCaps.canManageCustomers)
    assertEquals(PosModuleStatus.ACTIVE, ownerCaps.posStatus)
    assertTrue(AppDestination.POS in ownerCaps.allowedDestinations)
    assertTrue(AppDestination.EMPLOYEES in ownerCaps.allowedDestinations)

    val cashierCaps = RoleNavigationResolver.resolve(EmployeeRole.CASHIER)
    assertFalse(cashierCaps.canEditStoreSettings)
    assertFalse(cashierCaps.canManageEmployees)
    assertTrue(cashierCaps.canUsePos)
    assertTrue(AppDestination.POS in cashierCaps.allowedDestinations)
    assertFalse(AppDestination.EMPLOYEES in cashierCaps.allowedDestinations)
    assertEquals(
      AppDestination.POS,
      RoleNavigationResolver.coerceDestination(AppDestination.EMPLOYEES, cashierCaps),
    )

    val clerkCaps = RoleNavigationResolver.resolve(EmployeeRole.INVENTORY_CLERK)
    assertFalse(clerkCaps.canUsePos)
    assertFalse(AppDestination.POS in clerkCaps.allowedDestinations)
  }

  @Test
  fun `validators enforce email password sign-in, sign-up, store and member bounds`() {
    assertNotNull(ThsmsValidators.validateEmailPasswordSignIn("bad-email", "pass"))
    assertNotNull(ThsmsValidators.validateEmailPasswordSignIn("owner@thsms.dev", ""))
    assertEquals(null, ThsmsValidators.validateEmailPasswordSignIn("owner@thsms.dev", "secret"))

    assertNotNull(ThsmsValidators.validateEmailPasswordSignUp("owner@thsms.dev", "123", "123", "Alex"))
    assertNotNull(ThsmsValidators.validateEmailPasswordSignUp("owner@thsms.dev", "123456", "654321", "Alex"))
    assertEquals(null, ThsmsValidators.validateEmailPasswordSignUp("owner@thsms.dev", "123456", "123456", "Alex Morgan"))

    assertNotNull(ThsmsValidators.validateStoreInput("A", "BAD CODE!", "US", ""))
    assertEquals(null, ThsmsValidators.validateStoreInput("Downtown", "DT_01", "USD", "UTC"))
    assertNotNull(ThsmsValidators.validateMemberInvite("invalid", "Bob", EmployeeRole.OWNER, null))
    assertEquals(null, ThsmsValidators.validateMemberInvite("bob@thsms.dev", "Bob", EmployeeRole.MANAGER, null))
  }

  @Test
  fun `session coordinator handles login, store init, employee addition, and logout`() = runTest(testDispatcher) {
    val holder = FirebaseConfigHolder(FirebaseEnvironmentConfig())
    val dispatchers = AppDispatchers(testDispatcher, testDispatcher, testDispatcher)
    val localDataSource = ThsmsLocalDataSource(SqlDriverFactory.inMemory(), dispatchers)
    val fakeAuth = FakeAuthGateway()
    val fakeStore = FakeStoreGateway()

    val coordinator = ThsmsSessionCoordinator(
      authGateway = fakeAuth,
      storeGateway = fakeStore,
      sessionRepository = SessionRepositoryImpl(localDataSource) { holder.current },
      storeRepository = StoreRepositoryImpl(fakeStore, localDataSource),
      membershipRepository = MembershipRepositoryImpl(fakeStore, localDataSource),
      configProvider = { holder.current },
      onEnvironmentChanged = { holder.updateEnvironment(it) },
      dispatchers = dispatchers,
    )

    coordinator.bootstrap()
    advanceUntilIdle()
    assertIs<SessionState.Unauthenticated>(coordinator.state.value.sessionState)

    coordinator.signInWithEmailPassword("owner@thsms.dev", "Password123!")
    advanceUntilIdle()
    assertIs<SessionState.StoreSetupRequired>(coordinator.state.value.sessionState)

    coordinator.initializeStore("Alpha Store", "ALPHA_1", "USD", "UTC")
    advanceUntilIdle()
    val authed = assertIs<SessionState.Authenticated>(coordinator.state.value.sessionState)
    assertEquals(EmployeeRole.OWNER, authed.activeMembership.role)
    assertEquals("ALPHA_1", authed.activeStore.code)

    coordinator.addOrInviteEmployee("staff@thsms.dev", "Staff Member", EmployeeRole.CASHIER, "uid_staff_1")
    advanceUntilIdle()
    assertEquals(2, coordinator.state.value.members.size)

    coordinator.sendPasswordResetEmail("owner@thsms.dev")
    advanceUntilIdle()
    assertTrue(coordinator.state.value.bannerInfo?.contains("Password reset instructions") == true)

    coordinator.logout()
    advanceUntilIdle()
    assertIs<SessionState.Unauthenticated>(coordinator.state.value.sessionState)
  }

  private class FakeAuthGateway : AuthGateway {
    override val platformName: String = "Test Platform"
    override val supportsInteractiveBrowserOAuth: Boolean = false
    private var current: AuthSession? = null

    override suspend fun signIn(input: AuthCredentialInput, environment: EnvironmentMode): AppResult<AuthSession> {
      return if (input is AuthCredentialInput.PlatformSilentAutoSignIn) {
        AppResult.Failure(AppError.Authentication("None"))
      } else {
        val session = AuthSession(
          user = AuthUser(uid = "owner_1", email = "owner@thsms.dev", displayName = "Owner"),
          idToken = "tok_1",
          refreshToken = "ref_1",
          expiresAtEpochMs = 9_999_999_999_999L,
          environment = environment,
          platformLabel = platformName,
        )
        current = session
        AppResult.Success(session)
      }
    }

    override suspend fun refreshSession(session: AuthSession): AppResult<AuthSession> = AppResult.Success(session)
    override suspend fun sendPasswordResetEmail(email: String): AppResult<Unit> = AppResult.Success(Unit)
    override suspend fun sendEmailVerification(session: AuthSession): AppResult<Unit> = AppResult.Success(Unit)
    override suspend fun getCurrentSession(): AuthSession? = current
    override suspend fun signOut(): AppResult<Unit> {
      current = null
      return AppResult.Success(Unit)
    }
  }

  private class FakeStoreGateway : StoreGateway {
    private val stores = mutableListOf<Store>()
    private val members = mutableListOf<EmployeeMembership>()

    override suspend fun ensureUserProfile(session: AuthSession): AppResult<UserProfile> =
      AppResult.Success(UserProfile(session.user.uid, session.user.email, session.user.displayName, session.environment))

    override suspend fun updateUserEnvironment(session: AuthSession, environment: EnvironmentMode, activeStoreId: String?): AppResult<UserProfile> =
      AppResult.Success(UserProfile(session.user.uid, session.user.email, session.user.displayName, environment, activeStoreId))

    override suspend fun fetchAccessibleStores(session: AuthSession): AppResult<List<Store>> =
      AppResult.Success(stores.filter { session.user.uid in it.memberUids })

    override suspend fun initializeStore(session: AuthSession, name: String, code: String, currencyCode: String, timezone: String): AppResult<Pair<Store, EmployeeMembership>> {
      val store = Store("store_1", name, code, currencyCode, timezone, session.user.uid, session.environment, true, listOf(session.user.uid))
      val owner = EmployeeMembership(session.user.uid, store.id, session.user.uid, session.user.email, session.user.displayName, EmployeeRole.OWNER, MembershipStatus.ACTIVE, session.user.uid, listOf(session.user.uid))
      stores.add(store)
      members.add(owner)
      return AppResult.Success(store to owner)
    }

    override suspend fun updateStore(session: AuthSession, store: Store, name: String, code: String, currencyCode: String, timezone: String): AppResult<Store> =
      AppResult.Success(store.copy(name = name, code = code, currencyCode = currencyCode, timezone = timezone))

    override suspend fun fetchStoreMembers(session: AuthSession, store: Store): AppResult<List<EmployeeMembership>> =
      AppResult.Success(members.filter { it.storeId == store.id })

    override suspend fun addOrInviteMember(session: AuthSession, store: Store, email: String, displayName: String, role: EmployeeRole, employeeUid: String?): AppResult<EmployeeMembership> {
      val m = EmployeeMembership(employeeUid ?: email, store.id, employeeUid ?: "", email, displayName, role, MembershipStatus.ACTIVE, session.user.uid, store.memberUids)
      members.add(m)
      return AppResult.Success(m)
    }

    override suspend fun updateMemberRoleAndStatus(session: AuthSession, store: Store, member: EmployeeMembership, newRole: EmployeeRole, newStatus: MembershipStatus): AppResult<EmployeeMembership> =
      AppResult.Success(member.copy(role = newRole, status = newStatus))

    override suspend fun fetchPendingInvites(session: AuthSession): AppResult<List<StoreInvite>> = AppResult.Success(emptyList())
    override suspend fun acceptInvite(session: AuthSession, invite: StoreInvite): AppResult<Unit> = AppResult.Success(Unit)
    override suspend fun fetchAuditLogs(session: AuthSession, store: Store): AppResult<List<AuditLogEntry>> = AppResult.Success(emptyList())
  }
}
