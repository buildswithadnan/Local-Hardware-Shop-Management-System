package com.thsms.shared.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class AppDestination(
  val route: String,
  val label: String,
  val description: String,
) {
  DASHBOARD(
    route = "dashboard",
    label = "Overview",
    description = "Store overview, role access, and recent activity",
  ),
  POS(
    route = "pos",
    label = "POS",
    description = "Register checkout, retail/wholesale pricing, invoices, and customer credit",
  ),
  CATALOG(
    route = "catalog",
    label = "Catalog",
    description = "Products, categories, brands, barcodes, stock, and labels",
  ),
  INVENTORY(
    route = "inventory",
    label = "Inventory",
    description = "Branch balances, receiving, adjustments, stock counts, valuation, and transfers",
  ),
  FINANCE(
    route = "finance",
    label = "Finance",
    description = "Suppliers, purchase orders, returns, expenses, ledgers, cashbook, and daily closing",
  ),
  REPORTS(
    route = "reports",
    label = "Reports",
    description = "Analytics, P&L, COGS, valuation, AR/AP, CSV/PDF exports, and offline sync queue",
  ),
  STORE_SETUP(
    route = "store_setup",
    label = "Store",
    description = "Store profile, currency, and workspace settings",
  ),
  EMPLOYEES(
    route = "employees",
    label = "Team",
    description = "Team members, invitations, and permissions",
  ),
  SESSION_ENV(
    route = "session_env",
    label = "Account",
    description = "Account security, verification, and environment",
  ),
}

enum class PosModuleStatus {
  ACTIVE,
}

data class RoleCapabilities(
  val role: EmployeeRole,
  val allowedDestinations: List<AppDestination>,
  val defaultDestination: AppDestination,
  val canEditStoreSettings: Boolean,
  val canManageEmployees: Boolean,
  val canViewAuditLogs: Boolean,
  val canManageCatalog: Boolean = false,
  val canManageInventory: Boolean = false,
  val canUsePos: Boolean = false,
  val canManageCustomers: Boolean = false,
  val canManagePurchasing: Boolean = false,
  val canManageFinance: Boolean = false,
  val canProcessReturns: Boolean = false,
  val canCloseRegister: Boolean = false,
  val canViewReports: Boolean = true,
  val canExportReports: Boolean = true,
  val canResolveSyncConflicts: Boolean = false,
  val posStatus: PosModuleStatus = PosModuleStatus.ACTIVE,
)

sealed interface SessionState {
  data object Initializing : SessionState

  data class Unauthenticated(
    val lastError: String? = null,
  ) : SessionState

  data class StoreSetupRequired(
    val session: AuthSession,
    val profile: UserProfile?,
    val pendingInvites: List<StoreInvite> = emptyList(),
  ) : SessionState

  data class Authenticated(
    val session: AuthSession,
    val profile: UserProfile,
    val activeStore: Store,
    val availableStores: List<Store>,
    val activeMembership: EmployeeMembership,
    val capabilities: RoleCapabilities,
  ) : SessionState
}
