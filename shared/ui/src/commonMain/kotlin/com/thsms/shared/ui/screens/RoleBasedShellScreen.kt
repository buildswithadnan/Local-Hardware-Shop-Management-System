package com.thsms.shared.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Store
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material.icons.filled.Warehouse
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.thsms.shared.business.ThsmsAppState
import com.thsms.shared.business.ThsmsCatalogCoordinator
import com.thsms.shared.business.ThsmsFinanceCoordinator
import com.thsms.shared.business.ThsmsInventoryCoordinator
import com.thsms.shared.business.ThsmsPosCoordinator
import com.thsms.shared.business.ThsmsReportsCoordinator
import com.thsms.shared.business.ThsmsSyncCoordinator
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.domain.model.AppDestination
import com.thsms.shared.domain.model.EmployeeMembership
import com.thsms.shared.domain.model.EmployeeRole
import com.thsms.shared.domain.model.MembershipStatus
import com.thsms.shared.domain.model.ReportSection
import com.thsms.shared.domain.model.SessionState
import com.thsms.shared.ui.components.EnvironmentSelectorRow
import com.thsms.shared.ui.components.RoleBadge
import com.thsms.shared.ui.components.StatusBanner
import com.thsms.shared.ui.components.StatusPill
import com.thsms.shared.ui.platform.CatalogPlatformActions
import com.thsms.shared.ui.platform.PlatformBackHandler

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoleBasedShellScreen(
  state: ThsmsAppState,
  authState: SessionState.Authenticated,
  posCoordinator: ThsmsPosCoordinator,
  catalogCoordinator: ThsmsCatalogCoordinator,
  inventoryCoordinator: ThsmsInventoryCoordinator,
  financeCoordinator: ThsmsFinanceCoordinator,
  reportsCoordinator: ThsmsReportsCoordinator,
  syncCoordinator: ThsmsSyncCoordinator,
  platformActions: CatalogPlatformActions,
  onNavigate: (AppDestination) -> Unit,
  onSelectEnvironment: (EnvironmentMode) -> Unit,
  onRefreshToken: () -> Unit,
  onSendEmailVerification: () -> Unit,
  onUpdateStore: (name: String, code: String, currency: String, timezone: String) -> Unit,
  onSelectStore: (String) -> Unit,
  onAddEmployee: (email: String, displayName: String, role: EmployeeRole, uid: String?) -> Unit,
  onUpdateEmployee: (EmployeeMembership, EmployeeRole, MembershipStatus) -> Unit,
  onLogout: () -> Unit,
  onDismissBanner: () -> Unit,
) {
  val destinations = authState.capabilities.allowedDestinations
  val syncState by syncCoordinator.state.collectAsState()

  PlatformBackHandler(enabled = state.selectedDestination != authState.capabilities.defaultDestination) {
    onNavigate(authState.capabilities.defaultDestination)
  }

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val useRail = maxWidth >= 600.dp

    Scaffold(
      contentWindowInsets = WindowInsets.safeDrawing,
      topBar = {
        TopAppBar(
          title = {
            Column {
              Text(
                text = authState.activeStore.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text = "${authState.activeStore.code} • ${authState.activeMembership.role.title}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          },
          actions = {
            val syncLabel = when {
              syncState.conflictCount > 0 -> "Conflict (${syncState.conflictCount})"
              syncState.pendingCount > 0 -> "Queued (${syncState.pendingCount})"
              !syncState.isOnline -> "Offline"
              syncState.isSyncing -> "Syncing"
              else -> "Synced"
            }
            val syncBg = when {
              syncState.conflictCount > 0 || !syncState.isOnline -> MaterialTheme.colorScheme.errorContainer
              syncState.pendingCount > 0 -> MaterialTheme.colorScheme.primaryContainer
              else -> MaterialTheme.colorScheme.tertiaryContainer
            }
            val syncFg = when {
              syncState.conflictCount > 0 || !syncState.isOnline -> MaterialTheme.colorScheme.onErrorContainer
              syncState.pendingCount > 0 -> MaterialTheme.colorScheme.onPrimaryContainer
              else -> MaterialTheme.colorScheme.onTertiaryContainer
            }
            Surface(
              onClick = {
                reportsCoordinator.selectSection(ReportSection.SYNC_QUEUE)
                onNavigate(AppDestination.REPORTS)
              },
              color = syncBg,
              contentColor = syncFg,
              shape = MaterialTheme.shapes.small,
              modifier = Modifier.padding(end = 4.dp).testTag("topbar_sync_pill"),
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Icon(
                  imageVector = when {
                    syncState.conflictCount > 0 -> Icons.Filled.SyncProblem
                    !syncState.isOnline -> Icons.Filled.CloudOff
                    else -> Icons.Filled.CloudDone
                  },
                  contentDescription = syncLabel,
                  modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                  text = syncLabel,
                  style = MaterialTheme.typography.labelSmall,
                  fontWeight = FontWeight.SemiBold,
                )
              }
            }
            IconButton(
              onClick = onLogout,
              modifier = Modifier.size(48.dp).testTag("topbar_logout_button"),
            ) {
              Icon(
                imageVector = Icons.AutoMirrored.Filled.Logout,
                contentDescription = "Sign out",
              )
            }
          },
        )
      },
      bottomBar = {
        if (!useRail) {
          NavigationBar(
            modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars),
          ) {
            destinations.forEach { dest ->
              NavigationBarItem(
                selected = state.selectedDestination == dest,
                onClick = { onNavigate(dest) },
                icon = {
                  Icon(
                    imageVector = dest.icon(),
                    contentDescription = dest.label,
                  )
                },
                label = {
                  Text(
                    text = dest.label,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                  )
                },
                modifier = Modifier.testTag("nav_${dest.route}"),
              )
            }
          }
        }
      },
    ) { innerPadding ->
      Row(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding),
      ) {
        if (useRail) {
          NavigationRail(
            modifier = Modifier.fillMaxHeight(),
          ) {
            Column(
              modifier = Modifier.fillMaxHeight().verticalScroll(rememberScrollState()),
              horizontalAlignment = Alignment.CenterHorizontally,
            ) {
              Spacer(Modifier.height(8.dp))
              destinations.forEach { dest ->
                NavigationRailItem(
                  selected = state.selectedDestination == dest,
                  onClick = { onNavigate(dest) },
                  icon = {
                    Icon(
                      imageVector = dest.icon(),
                      contentDescription = dest.label,
                    )
                  },
                  label = { Text(dest.label) },
                  modifier = Modifier.testTag("rail_${dest.route}"),
                )
              }
            }
          }
        }

        Box(
          modifier = Modifier.weight(1f).fillMaxHeight(),
          contentAlignment = Alignment.TopCenter,
        ) {
          Column(
            modifier = Modifier
              .widthIn(max = 880.dp)
              .fillMaxSize()
              .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            StatusBanner(
              error = state.bannerError,
              info = state.bannerInfo,
              onDismiss = onDismissBanner,
            )

            when (state.selectedDestination) {
              AppDestination.DASHBOARD -> DashboardTab(state, authState, onNavigate)
              AppDestination.POS -> PosScreen(
                authState = authState,
                posCoordinator = posCoordinator,
                catalogCoordinator = catalogCoordinator,
                inventoryCoordinator = inventoryCoordinator,
                platformActions = platformActions,
                onSaleCompleted = {
                  inventoryCoordinator.syncInventory(authState.session, authState.activeStore)
                  financeCoordinator.syncFinance(authState.session, authState.activeStore)
                },
                modifier = Modifier.fillMaxSize(),
                financeCoordinator = financeCoordinator,
              )
              AppDestination.CATALOG -> CatalogScreen(
                authState = authState,
                catalogCoordinator = catalogCoordinator,
                platformActions = platformActions,
                modifier = Modifier.fillMaxSize(),
              )
              AppDestination.INVENTORY -> InventoryScreen(
                authState = authState,
                inventoryCoordinator = inventoryCoordinator,
                catalogCoordinator = catalogCoordinator,
                modifier = Modifier.fillMaxSize(),
              )
              AppDestination.FINANCE -> FinanceScreen(
                authState = authState,
                financeCoordinator = financeCoordinator,
                posCoordinator = posCoordinator,
                catalogCoordinator = catalogCoordinator,
                inventoryCoordinator = inventoryCoordinator,
                modifier = Modifier.fillMaxSize(),
              )
              AppDestination.REPORTS -> ReportsScreen(
                authState = authState,
                reportsCoordinator = reportsCoordinator,
                syncCoordinator = syncCoordinator,
                platformActions = platformActions,
                modifier = Modifier.fillMaxSize(),
              )
              AppDestination.STORE_SETUP -> StoreSetupTab(state, authState, onUpdateStore, onSelectStore)
              AppDestination.EMPLOYEES -> EmployeesTab(state, authState, onAddEmployee, onUpdateEmployee)
              AppDestination.SESSION_ENV -> SessionAndEnvTab(state, authState, onSelectEnvironment, onRefreshToken, onSendEmailVerification, onLogout)
            }
          }
        }
      }
    }
  }
}

@Composable
private fun DashboardTab(
  state: ThsmsAppState,
  authState: SessionState.Authenticated,
  onNavigate: (AppDestination) -> Unit,
) {
  LazyColumn(
    verticalArrangement = Arrangement.spacedBy(14.dp),
    modifier = Modifier.fillMaxSize(),
  ) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("dashboard_role_card"),
      ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column {
              Text(
                text = authState.session.user.displayName,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text = authState.session.user.email,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            RoleBadge(role = authState.activeMembership.role)
          }
          HorizontalDivider()
          Text(
            text = authState.activeMembership.role.summary,
            style = MaterialTheme.typography.bodyMedium,
          )
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
              color = MaterialTheme.colorScheme.surfaceVariant,
              shape = MaterialTheme.shapes.small,
            ) {
              Text(
                text = "Store: ${authState.activeStore.code}",
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
              )
            }
            Surface(
              color = MaterialTheme.colorScheme.surfaceVariant,
              shape = MaterialTheme.shapes.small,
            ) {
              Text(
                text = "Team: ${state.members.size} members",
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
              )
            }
          }
        }
      }
    }

    if (authState.capabilities.canUsePos) {
      item {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)),
          modifier = Modifier.fillMaxWidth().testTag("dashboard_pos_quick_card"),
        ) {
          Row(
            modifier = Modifier.padding(16.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text(
                text = "Point of Sale Register Ready",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text = "Process retail & wholesale sales, split payments, credit invoices, and receipts.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Spacer(Modifier.width(12.dp))
            Button(
              onClick = { onNavigate(AppDestination.POS) },
              modifier = Modifier.height(48.dp).testTag("dashboard_open_pos_button"),
            ) {
              Icon(Icons.Filled.PointOfSale, contentDescription = "Open POS", modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Open POS")
            }
          }
        }
      }
    }

    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "Workspace Sections",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          authState.capabilities.allowedDestinations.forEach { dest ->
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                imageVector = dest.icon(),
                contentDescription = dest.label,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(18.dp),
              )
              Spacer(Modifier.width(10.dp))
              Column {
                Text(dest.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
                Text(dest.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
            }
          }
        }
      }
    }

    if (authState.capabilities.canViewAuditLogs && state.auditLogs.isNotEmpty()) {
      item {
        Text(
          text = "Recent Store Activity",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
      }
      items(state.auditLogs.take(8), key = { it.id }) { log ->
        Surface(
          color = MaterialTheme.colorScheme.surface,
          shape = MaterialTheme.shapes.small,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(12.dp)) {
            Text(
              text = "${log.action} • ${log.actorEmail}",
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = log.details,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun StoreSetupTab(
  state: ThsmsAppState,
  authState: SessionState.Authenticated,
  onUpdateStore: (name: String, code: String, currency: String, timezone: String) -> Unit,
  onSelectStore: (String) -> Unit,
) {
  var name by remember(authState.activeStore.id) { mutableStateOf(authState.activeStore.name) }
  var code by remember(authState.activeStore.id) { mutableStateOf(authState.activeStore.code) }
  var currency by remember(authState.activeStore.id) { mutableStateOf(authState.activeStore.currencyCode) }
  var timezone by remember(authState.activeStore.id) { mutableStateOf(authState.activeStore.timezone) }

  LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxSize()) {
    if (authState.availableStores.size > 1) {
      item {
        Card(modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Switch Active Store", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              authState.availableStores.forEach { store ->
                FilterChip(
                  selected = store.id == authState.activeStore.id,
                  onClick = { onSelectStore(store.id) },
                  label = { Text(store.code) },
                )
              }
            }
          }
        }
      }
    }

    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text("Store Details", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          Text("Reference: ${authState.activeStore.id}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Store Name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("edit_store_name_input"),
          )
          OutlinedTextField(
            value = code,
            onValueChange = { code = it.uppercase() },
            label = { Text("Store Code") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("edit_store_code_input"),
          )
          Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
              value = currency,
              onValueChange = { currency = it.uppercase().take(3) },
              label = { Text("Currency") },
              singleLine = true,
              modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
              value = timezone,
              onValueChange = { timezone = it },
              label = { Text("Timezone") },
              singleLine = true,
              modifier = Modifier.weight(1.5f),
            )
          }
          Button(
            onClick = { onUpdateStore(name, code, currency, timezone) },
            enabled = !state.isBusy,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("save_store_button"),
          ) {
            Text("Save Store Settings")
          }
        }
      }
    }
  }
}

@Composable
private fun EmployeesTab(
  state: ThsmsAppState,
  authState: SessionState.Authenticated,
  onAddEmployee: (email: String, displayName: String, role: EmployeeRole, uid: String?) -> Unit,
  onUpdateEmployee: (EmployeeMembership, EmployeeRole, MembershipStatus) -> Unit,
) {
  var email by remember { mutableStateOf("") }
  var displayName by remember { mutableStateOf("") }
  var staffUid by remember { mutableStateOf("") }
  var selectedRole by remember { mutableStateOf(EmployeeRole.CASHIER) }

  LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxSize()) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.PersonAdd, contentDescription = "Add team member", tint = MaterialTheme.colorScheme.secondary)
            Spacer(Modifier.width(8.dp))
            Text("Add or Invite Team Member", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          }
          OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("Email Address") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("invite_email_input"),
          )
          OutlinedTextField(
            value = displayName,
            onValueChange = { displayName = it },
            label = { Text("Full Name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("invite_name_input"),
          )
          OutlinedTextField(
            value = staffUid,
            onValueChange = { staffUid = it },
            label = { Text("Team Member ID (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("invite_uid_input"),
          )
          Text("Role", style = MaterialTheme.typography.labelLarge)
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            EmployeeRole.assignableRoles.forEach { role ->
              FilterChip(
                selected = selectedRole == role,
                onClick = { selectedRole = role },
                label = { Text(role.title) },
              )
            }
          }
          Button(
            onClick = {
              onAddEmployee(email, displayName, selectedRole, staffUid.ifBlank { null })
              email = ""
              displayName = ""
              staffUid = ""
            },
            enabled = !state.isBusy && email.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("submit_invite_button"),
          ) {
            Text("Add Team Member")
          }
        }
      }
    }

    item {
      Text(
        text = "Team Roster (${state.members.size})",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )
    }

    items(state.members, key = { it.id }) { member ->
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("member_card_${member.id}"),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(member.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
              Text(member.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StatusPill(status = member.status)
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            RoleBadge(role = member.role)
            if (member.role != EmployeeRole.OWNER && member.userId != authState.session.user.uid) {
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val nextRole = if (member.role == EmployeeRole.MANAGER) EmployeeRole.CASHIER else EmployeeRole.MANAGER
                OutlinedButton(
                  onClick = { onUpdateEmployee(member, nextRole, member.status) },
                  enabled = !state.isBusy,
                  modifier = Modifier.height(48.dp),
                ) {
                  Text("Set ${nextRole.name}")
                }
                val nextStatus = if (member.status == MembershipStatus.SUSPENDED) MembershipStatus.ACTIVE else MembershipStatus.SUSPENDED
                OutlinedButton(
                  onClick = { onUpdateEmployee(member, member.role, nextStatus) },
                  enabled = !state.isBusy,
                  modifier = Modifier.height(48.dp),
                ) {
                  Text(if (nextStatus == MembershipStatus.SUSPENDED) "Suspend" else "Activate")
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun SessionAndEnvTab(
  state: ThsmsAppState,
  authState: SessionState.Authenticated,
  onSelectEnvironment: (EnvironmentMode) -> Unit,
  onRefreshToken: () -> Unit,
  onSendEmailVerification: () -> Unit,
  onLogout: () -> Unit,
) {
  val signInMethodLabel = when (authState.session.user.providerId) {
    "google.com" -> "Google Sign-In"
    "password" -> "Email & Password"
    else -> authState.session.user.providerId
  }
  LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxSize()) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Account & Security", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          Text("Name: ${authState.session.user.displayName}", style = MaterialTheme.typography.bodySmall)
          Text(
            text = "Email: ${authState.session.user.email} (${if (authState.session.user.emailVerified) "Verified" else "Verification pending"})",
            style = MaterialTheme.typography.bodySmall,
          )
          Text("Sign-In Method: $signInMethodLabel", style = MaterialTheme.typography.bodySmall)
          Text("Device: ${authState.session.platformLabel}", style = MaterialTheme.typography.bodySmall)
          Text(
            text = "Account ID: ${authState.session.user.uid}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(Modifier.height(6.dp))
          if (!authState.session.user.emailVerified) {
            OutlinedButton(
              onClick = onSendEmailVerification,
              enabled = !state.isBusy,
              modifier = Modifier.fillMaxWidth().height(48.dp).testTag("account_verify_email_button"),
            ) {
              Text("Send Verification Email")
            }
          }
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
              onClick = onRefreshToken,
              enabled = !state.isBusy,
              modifier = Modifier.weight(1f).height(48.dp).testTag("refresh_token_button"),
            ) {
              Icon(Icons.Filled.Refresh, contentDescription = "Refresh status", modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Refresh Status")
            }
            Button(
              onClick = onLogout,
              enabled = !state.isBusy,
              modifier = Modifier.weight(1f).height(48.dp).testTag("session_logout_button"),
            ) {
              Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Sign out", modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Sign Out")
            }
          }
        }
      }
    }

    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Workspace Environment", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          Text(
            text = "Choose which environment this device connects to.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          EnvironmentSelectorRow(
            selected = state.environment,
            onSelect = onSelectEnvironment,
          )
        }
      }
    }
  }
}

private fun AppDestination.icon(): ImageVector = when (this) {
  AppDestination.DASHBOARD -> Icons.Filled.Dashboard
  AppDestination.POS -> Icons.Filled.PointOfSale
  AppDestination.CATALOG -> Icons.Filled.Inventory2
  AppDestination.INVENTORY -> Icons.Filled.Warehouse
  AppDestination.FINANCE -> Icons.Filled.AccountBalanceWallet
  AppDestination.REPORTS -> Icons.Filled.Assessment
  AppDestination.STORE_SETUP -> Icons.Filled.Store
  AppDestination.EMPLOYEES -> Icons.Filled.Groups
  AppDestination.SESSION_ENV -> Icons.Filled.Settings
}
