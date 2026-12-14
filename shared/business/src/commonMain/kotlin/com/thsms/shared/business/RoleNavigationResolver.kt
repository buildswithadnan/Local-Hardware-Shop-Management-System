package com.thsms.shared.business

import com.thsms.shared.domain.model.AppDestination
import com.thsms.shared.domain.model.EmployeeRole
import com.thsms.shared.domain.model.PosModuleStatus
import com.thsms.shared.domain.model.RoleCapabilities

object RoleNavigationResolver {
  fun resolve(role: EmployeeRole): RoleCapabilities {
    return when (role) {
      EmployeeRole.OWNER -> RoleCapabilities(
        role = role,
        allowedDestinations = listOf(
          AppDestination.DASHBOARD,
          AppDestination.POS,
          AppDestination.CATALOG,
          AppDestination.INVENTORY,
          AppDestination.FINANCE,
          AppDestination.REPORTS,
          AppDestination.STORE_SETUP,
          AppDestination.EMPLOYEES,
          AppDestination.SESSION_ENV,
        ),
        defaultDestination = AppDestination.DASHBOARD,
        canEditStoreSettings = true,
        canManageEmployees = true,
        canViewAuditLogs = true,
        canManageCatalog = true,
        canManageInventory = true,
        canUsePos = true,
        canManageCustomers = true,
        canManagePurchasing = true,
        canManageFinance = true,
        canProcessReturns = true,
        canCloseRegister = true,
        canViewReports = true,
        canExportReports = true,
        canResolveSyncConflicts = true,
        posStatus = PosModuleStatus.ACTIVE,
      )

      EmployeeRole.MANAGER -> RoleCapabilities(
        role = role,
        allowedDestinations = listOf(
          AppDestination.DASHBOARD,
          AppDestination.POS,
          AppDestination.CATALOG,
          AppDestination.INVENTORY,
          AppDestination.FINANCE,
          AppDestination.REPORTS,
          AppDestination.STORE_SETUP,
          AppDestination.EMPLOYEES,
          AppDestination.SESSION_ENV,
        ),
        defaultDestination = AppDestination.DASHBOARD,
        canEditStoreSettings = true,
        canManageEmployees = true,
        canViewAuditLogs = true,
        canManageCatalog = true,
        canManageInventory = true,
        canUsePos = true,
        canManageCustomers = true,
        canManagePurchasing = true,
        canManageFinance = true,
        canProcessReturns = true,
        canCloseRegister = true,
        canViewReports = true,
        canExportReports = true,
        canResolveSyncConflicts = true,
        posStatus = PosModuleStatus.ACTIVE,
      )

      EmployeeRole.INVENTORY_CLERK -> RoleCapabilities(
        role = role,
        allowedDestinations = listOf(
          AppDestination.DASHBOARD,
          AppDestination.CATALOG,
          AppDestination.INVENTORY,
          AppDestination.FINANCE,
          AppDestination.REPORTS,
          AppDestination.SESSION_ENV,
        ),
        defaultDestination = AppDestination.DASHBOARD,
        canEditStoreSettings = false,
        canManageEmployees = false,
        canViewAuditLogs = false,
        canManageCatalog = true,
        canManageInventory = true,
        canUsePos = false,
        canManageCustomers = false,
        canManagePurchasing = true,
        canManageFinance = false,
        canProcessReturns = false,
        canCloseRegister = false,
        canViewReports = true,
        canExportReports = true,
        canResolveSyncConflicts = true,
        posStatus = PosModuleStatus.ACTIVE,
      )

      EmployeeRole.CASHIER -> RoleCapabilities(
        role = role,
        allowedDestinations = listOf(
          AppDestination.DASHBOARD,
          AppDestination.POS,
          AppDestination.CATALOG,
          AppDestination.INVENTORY,
          AppDestination.FINANCE,
          AppDestination.REPORTS,
          AppDestination.SESSION_ENV,
        ),
        defaultDestination = AppDestination.POS,
        canEditStoreSettings = false,
        canManageEmployees = false,
        canViewAuditLogs = false,
        canManageCatalog = false,
        canManageInventory = false,
        canUsePos = true,
        canManageCustomers = true,
        canManagePurchasing = false,
        canManageFinance = false,
        canProcessReturns = true,
        canCloseRegister = true,
        canViewReports = true,
        canExportReports = true,
        canResolveSyncConflicts = true,
        posStatus = PosModuleStatus.ACTIVE,
      )

      EmployeeRole.VIEWER -> RoleCapabilities(
        role = role,
        allowedDestinations = listOf(
          AppDestination.DASHBOARD,
          AppDestination.CATALOG,
          AppDestination.INVENTORY,
          AppDestination.REPORTS,
          AppDestination.SESSION_ENV,
        ),
        defaultDestination = AppDestination.DASHBOARD,
        canEditStoreSettings = false,
        canManageEmployees = false,
        canViewAuditLogs = false,
        canManageCatalog = false,
        canManageInventory = false,
        canUsePos = false,
        canManageCustomers = false,
        canManagePurchasing = false,
        canManageFinance = false,
        canProcessReturns = false,
        canCloseRegister = false,
        canViewReports = true,
        canExportReports = true,
        canResolveSyncConflicts = false,
        posStatus = PosModuleStatus.ACTIVE,
      )
    }
  }

  fun coerceDestination(
    requested: AppDestination,
    capabilities: RoleCapabilities,
  ): AppDestination =
    if (requested in capabilities.allowedDestinations) requested else capabilities.defaultDestination
}
