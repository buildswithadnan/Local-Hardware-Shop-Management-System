package com.thsms.shared.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thsms.shared.business.ThsmsCatalogCoordinator
import com.thsms.shared.business.ThsmsFinanceCoordinator
import com.thsms.shared.business.ThsmsInventoryCoordinator
import com.thsms.shared.business.ThsmsPosCoordinator
import com.thsms.shared.business.ThsmsReportsCoordinator
import com.thsms.shared.business.ThsmsSessionCoordinator
import com.thsms.shared.business.ThsmsSyncCoordinator
import com.thsms.shared.domain.model.SessionState
import com.thsms.shared.ui.platform.CatalogPlatformActions
import com.thsms.shared.ui.platform.NoOpCatalogPlatformActions
import com.thsms.shared.ui.screens.LoginScreen
import com.thsms.shared.ui.screens.RoleBasedShellScreen
import com.thsms.shared.ui.screens.StoreInitializationScreen
import com.thsms.shared.ui.theme.ThsmsTheme

@Composable
fun ThsmsRootApp(
  coordinator: ThsmsSessionCoordinator,
  posCoordinator: ThsmsPosCoordinator,
  catalogCoordinator: ThsmsCatalogCoordinator,
  inventoryCoordinator: ThsmsInventoryCoordinator,
  financeCoordinator: ThsmsFinanceCoordinator,
  reportsCoordinator: ThsmsReportsCoordinator,
  syncCoordinator: ThsmsSyncCoordinator,
  platformActions: CatalogPlatformActions = NoOpCatalogPlatformActions,
  typography: Typography = Typography(),
) {
  val state by coordinator.state.collectAsState()

  LaunchedEffect(coordinator) {
    coordinator.bootstrap()
  }

  val sessionKey = when (val s = state.sessionState) {
    is SessionState.Authenticated -> "${s.session.user.uid}:${s.activeStore.id}:${s.session.environment}"
    is SessionState.Unauthenticated -> "unauthenticated"
    else -> "pending"
  }

  LaunchedEffect(sessionKey) {
    when (val s = state.sessionState) {
      is SessionState.Authenticated -> {
        catalogCoordinator.bindStore(s.session, s.activeStore)
        inventoryCoordinator.bindStore(s.session, s.activeStore)
        posCoordinator.bindStore(s.session, s.activeStore)
        financeCoordinator.bindStore(s.session, s.activeStore)
        reportsCoordinator.bindStore(s.activeStore)
        syncCoordinator.bindStore(s.session, s.activeStore)
      }
      is SessionState.Unauthenticated -> {
        catalogCoordinator.clearSessionData()
        inventoryCoordinator.clearSessionData()
        posCoordinator.clearSessionData()
        financeCoordinator.clearSessionData()
        reportsCoordinator.clearSessionData()
        syncCoordinator.clearSessionData()
      }
      else -> Unit
    }
  }

  ThsmsTheme(typography = typography) {
    Surface(
      color = MaterialTheme.colorScheme.background,
      modifier = Modifier.fillMaxSize(),
    ) {
      when (val sessionState = state.sessionState) {
        is SessionState.Initializing -> {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.Center,
            ) {
              CircularProgressIndicator()
              Spacer(Modifier.height(12.dp))
              Text(
                text = "Loading workspace...",
                style = MaterialTheme.typography.bodyMedium,
              )
            }
          }
        }

        is SessionState.Unauthenticated -> {
          LoginScreen(
            state = state,
            onSelectEnvironment = coordinator::switchEnvironment,
            onSignIn = coordinator::signIn,
            onEmailPasswordSignIn = coordinator::signInWithEmailPassword,
            onEmailPasswordSignUp = coordinator::signUpWithEmailPassword,
            onSendPasswordReset = coordinator::sendPasswordResetEmail,
            onDismissBanner = coordinator::clearBanners,
          )
        }

        is SessionState.StoreSetupRequired -> {
          StoreInitializationScreen(
            state = state,
            setupState = sessionState,
            onInitializeStore = coordinator::initializeStore,
            onAcceptInvite = coordinator::acceptInvite,
            onSendEmailVerification = coordinator::sendEmailVerification,
            onRefreshStatus = coordinator::refreshToken,
            onLogout = {
              catalogCoordinator.clearSessionData()
              inventoryCoordinator.clearSessionData()
              posCoordinator.clearSessionData()
              financeCoordinator.clearSessionData()
              reportsCoordinator.clearSessionData()
              syncCoordinator.clearSessionData()
              coordinator.logout()
            },
            onDismissBanner = coordinator::clearBanners,
          )
        }

        is SessionState.Authenticated -> {
          RoleBasedShellScreen(
            state = state,
            authState = sessionState,
            posCoordinator = posCoordinator,
            catalogCoordinator = catalogCoordinator,
            inventoryCoordinator = inventoryCoordinator,
            financeCoordinator = financeCoordinator,
            reportsCoordinator = reportsCoordinator,
            syncCoordinator = syncCoordinator,
            platformActions = platformActions,
            onNavigate = coordinator::navigateTo,
            onSelectEnvironment = coordinator::switchEnvironment,
            onRefreshToken = coordinator::refreshToken,
            onSendEmailVerification = coordinator::sendEmailVerification,
            onUpdateStore = coordinator::updateStoreSettings,
            onSelectStore = coordinator::selectStore,
            onAddEmployee = coordinator::addOrInviteEmployee,
            onUpdateEmployee = coordinator::updateEmployeeRoleOrStatus,
            onLogout = {
              catalogCoordinator.clearSessionData()
              inventoryCoordinator.clearSessionData()
              posCoordinator.clearSessionData()
              financeCoordinator.clearSessionData()
              reportsCoordinator.clearSessionData()
              syncCoordinator.clearSessionData()
              coordinator.logout()
            },
            onDismissBanner = coordinator::clearBanners,
          )
        }
      }
    }
  }
}
