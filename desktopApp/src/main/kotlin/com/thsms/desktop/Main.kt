package com.thsms.desktop

import androidx.compose.runtime.remember
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.thsms.shared.business.ThsmsCatalogCoordinator
import com.thsms.shared.business.ThsmsFinanceCoordinator
import com.thsms.shared.business.ThsmsInventoryCoordinator
import com.thsms.shared.business.ThsmsPosCoordinator
import com.thsms.shared.business.ThsmsReportsCoordinator
import com.thsms.shared.business.ThsmsSessionCoordinator
import com.thsms.shared.business.ThsmsSyncCoordinator
import com.thsms.shared.business.thsmsSharedModule
import com.thsms.shared.data.remote.FirestoreCatalogRestClient
import com.thsms.shared.data.remote.FirestoreFinanceReadRestClient
import com.thsms.shared.data.remote.FirestoreInventoryReadRestClient
import com.thsms.shared.data.remote.FirestorePosReadRestClient
import com.thsms.shared.data.remote.FirestoreRestClient
import com.thsms.shared.database.SqlDriverFactory
import com.thsms.shared.domain.gateway.AuthGateway
import com.thsms.shared.domain.gateway.CatalogGateway
import com.thsms.shared.domain.gateway.FinanceReadGateway
import com.thsms.shared.domain.gateway.InventoryReadGateway
import com.thsms.shared.domain.gateway.NetworkMonitor
import com.thsms.shared.domain.gateway.PosReadGateway
import com.thsms.shared.domain.gateway.StoreGateway
import com.thsms.shared.domain.gateway.SyncScheduler
import com.thsms.shared.ui.ThsmsRootApp
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.dsl.module

val desktopPlatformModule = module {
  single { SqlDriverFactory() }
  single<AuthGateway> {
    WindowsFirebaseAuthGateway(
      authRestClient = get(),
      configProvider = get(),
      dispatchers = get(),
    )
  }
  single<StoreGateway> {
    get<FirestoreRestClient>()
  }
  single<CatalogGateway> {
    get<FirestoreCatalogRestClient>()
  }
  single<InventoryReadGateway> {
    get<FirestoreInventoryReadRestClient>()
  }
  single<PosReadGateway> {
    get<FirestorePosReadRestClient>()
  }
  single<FinanceReadGateway> {
    get<FirestoreFinanceReadRestClient>()
  }
  single<NetworkMonitor> {
    WindowsNetworkMonitor()
  }
  single<SyncScheduler> {
    WindowsBackgroundSyncScheduler()
  }
}

data class DesktopCoordinators(
  val sessionCoordinator: ThsmsSessionCoordinator,
  val posCoordinator: ThsmsPosCoordinator,
  val catalogCoordinator: ThsmsCatalogCoordinator,
  val inventoryCoordinator: ThsmsInventoryCoordinator,
  val financeCoordinator: ThsmsFinanceCoordinator,
  val reportsCoordinator: ThsmsReportsCoordinator,
  val syncCoordinator: ThsmsSyncCoordinator,
)

fun initDesktopKoin(): DesktopCoordinators {
  val existing = GlobalContext.getOrNull()
  val koin = if (existing != null) {
    existing
  } else {
    val config = DesktopFirebaseConfigLoader.load()
    startKoin {
      modules(
        thsmsSharedModule(config),
        desktopPlatformModule,
      )
    }.koin
  }
  return DesktopCoordinators(
    sessionCoordinator = koin.get(),
    posCoordinator = koin.get(),
    catalogCoordinator = koin.get(),
    inventoryCoordinator = koin.get(),
    financeCoordinator = koin.get(),
    reportsCoordinator = koin.get(),
    syncCoordinator = koin.get(),
  )
}

fun main() {
  val coordinators = initDesktopKoin()
  application {
    var activeWindow: ComposeWindow? = null
    Window(
      onCloseRequest = ::exitApplication,
      title = "THSMS — Store & Team Management",
      state = rememberWindowState(width = 1120.dp, height = 760.dp),
    ) {
      activeWindow = window
      val platformActions = remember {
        DesktopCatalogPlatformActions(windowProvider = { activeWindow })
      }
      ThsmsRootApp(
        coordinator = coordinators.sessionCoordinator,
        posCoordinator = coordinators.posCoordinator,
        catalogCoordinator = coordinators.catalogCoordinator,
        inventoryCoordinator = coordinators.inventoryCoordinator,
        financeCoordinator = coordinators.financeCoordinator,
        reportsCoordinator = coordinators.reportsCoordinator,
        syncCoordinator = coordinators.syncCoordinator,
        platformActions = platformActions,
      )
    }
  }
}
