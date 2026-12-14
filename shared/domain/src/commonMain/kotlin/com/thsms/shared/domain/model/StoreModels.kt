package com.thsms.shared.domain.model

import com.thsms.shared.core.EnvironmentMode
import kotlinx.serialization.Serializable

@Serializable
enum class EmployeeRole(
  val title: String,
  val summary: String,
  val rank: Int,
) {
  OWNER(
    title = "Store Owner",
    summary = "Full access to store settings, team members, security, and audit activity.",
    rank = 100,
  ),
  MANAGER(
    title = "Store Manager",
    summary = "Manages daily store operations, team invitations, roles, and audit activity.",
    rank = 80,
  ),
  CASHIER(
    title = "Cashier",
    summary = "Operates Point of Sale checkout, barcode scanning, invoices, and customer credit collection.",
    rank = 40,
  ),
  INVENTORY_CLERK(
    title = "Inventory Clerk",
    summary = "Manages products, branches, inventory balances, receiving, stock counts, and transfers.",
    rank = 30,
  ),
  VIEWER(
    title = "Read-Only Viewer",
    summary = "Read-only access to store overview and account details.",
    rank = 10,
  );

  companion object {
    fun fromWire(raw: String?): EmployeeRole =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: VIEWER

    val assignableRoles: List<EmployeeRole> = listOf(MANAGER, CASHIER, INVENTORY_CLERK, VIEWER)
  }
}

@Serializable
enum class MembershipStatus(val label: String) {
  ACTIVE("Active"),
  INVITED("Invited"),
  SUSPENDED("Suspended");

  companion object {
    fun fromWire(raw: String?): MembershipStatus =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: INVITED
  }
}

@Serializable
enum class InviteStatus {
  PENDING,
  ACCEPTED,
  REVOKED;

  companion object {
    fun fromWire(raw: String?): InviteStatus =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: PENDING
  }
}

@Serializable
data class Store(
  val id: String,
  val name: String,
  val code: String,
  val currencyCode: String,
  val timezone: String,
  val ownerUid: String,
  val environment: EnvironmentMode = EnvironmentMode.DEV,
  val initialized: Boolean = true,
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
  val updatedAtEpochMs: Long = 0L,
)

@Serializable
data class EmployeeMembership(
  val id: String,
  val storeId: String,
  val userId: String,
  val email: String,
  val displayName: String,
  val role: EmployeeRole,
  val status: MembershipStatus,
  val invitedByUid: String,
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
  val updatedAtEpochMs: Long = 0L,
)

@Serializable
data class StoreInvite(
  val id: String,
  val storeId: String,
  val storeName: String,
  val storeCode: String,
  val memberDocId: String,
  val email: String,
  val role: EmployeeRole,
  val status: InviteStatus,
  val invitedByUid: String,
  val acceptedByUid: String? = null,
  val createdAtEpochMs: Long = 0L,
  val updatedAtEpochMs: Long = 0L,
)

@Serializable
data class AuditLogEntry(
  val id: String,
  val storeId: String,
  val storeOwnerUid: String,
  val actorUid: String,
  val actorEmail: String,
  val action: String,
  val details: String,
  val createdAtEpochMs: Long = 0L,
)
