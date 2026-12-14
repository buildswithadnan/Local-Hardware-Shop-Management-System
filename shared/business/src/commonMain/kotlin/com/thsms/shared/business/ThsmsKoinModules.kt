package com.thsms.shared.business

import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.core.FirebaseEnvironmentConfig
import com.thsms.shared.core.provideAppDispatchers
import com.thsms.shared.data.remote.FirebaseAuthRestClient
import com.thsms.shared.data.remote.FirebaseFunctionsRestClient
import com.thsms.shared.data.remote.FirestoreCatalogRestClient
import com.thsms.shared.data.remote.FirestoreFinanceReadRestClient
import com.thsms.shared.data.remote.FirestoreInventoryReadRestClient
import com.thsms.shared.data.remote.FirestorePosReadRestClient
import com.thsms.shared.data.remote.FirestoreRestClient
import com.thsms.shared.data.remote.createThsmsHttpClient
import com.thsms.shared.data.repository.CatalogRepositoryImpl
import com.thsms.shared.data.repository.FinanceRepositoryImpl
import com.thsms.shared.data.repository.InventoryRepositoryImpl
import com.thsms.shared.data.repository.MembershipRepositoryImpl
import com.thsms.shared.data.repository.PosRepositoryImpl
import com.thsms.shared.data.repository.SessionRepositoryImpl
import com.thsms.shared.data.repository.StoreRepositoryImpl
import com.thsms.shared.data.repository.SyncRepositoryImpl
import com.thsms.shared.database.ThsmsFinanceLocalDataSource
import com.thsms.shared.database.ThsmsInventoryLocalDataSource
import com.thsms.shared.database.ThsmsLocalDataSource
import com.thsms.shared.database.ThsmsPosLocalDataSource
import com.thsms.shared.database.ThsmsSyncLocalDataSource
import com.thsms.shared.domain.gateway.CatalogRepository
import com.thsms.shared.domain.gateway.CloudFunctionsGateway
import com.thsms.shared.domain.gateway.FinanceRepository
import com.thsms.shared.domain.gateway.InventoryRepository
import com.thsms.shared.domain.gateway.MembershipRepository
import com.thsms.shared.domain.gateway.PosRepository
import com.thsms.shared.domain.gateway.SessionRepository
import com.thsms.shared.domain.gateway.StoreRepository
import com.thsms.shared.domain.gateway.SyncRepository
import io.ktor.client.HttpClient
import org.koin.core.module.Module
import org.koin.dsl.module

class FirebaseConfigHolder(initialConfig: FirebaseEnvironmentConfig) {
  var current: FirebaseEnvironmentConfig = initialConfig
    private set

  fun updateEnvironment(mode: EnvironmentMode) {
    current = current.copy(environment = mode)
  }
}

fun thsmsSharedModule(initialConfig: FirebaseEnvironmentConfig): Module = module {
  single { FirebaseConfigHolder(initialConfig) }
  single<() -> FirebaseEnvironmentConfig> { { get<FirebaseConfigHolder>().current } }
  single<AppDispatchers> { provideAppDispatchers() }
  single<HttpClient> { createThsmsHttpClient() }

  single { ThsmsLocalDataSource(driverFactory = get(), dispatchers = get()) }
  single { ThsmsInventoryLocalDataSource(localDataSource = get(), dispatchers = get()) }
  single { ThsmsPosLocalDataSource(localDataSource = get(), dispatchers = get()) }
  single { ThsmsFinanceLocalDataSource(localDataSource = get(), dispatchers = get()) }
  single { ThsmsSyncLocalDataSource(localDataSource = get(), dispatchers = get()) }
  single { FirebaseAuthRestClient(httpClient = get(), configProvider = get()) }
  single { FirestoreRestClient(httpClient = get(), configProvider = get()) }
  single { FirestoreCatalogRestClient(httpClient = get(), configProvider = get()) }
  single { FirestoreInventoryReadRestClient(httpClient = get(), configProvider = get()) }
  single { FirestorePosReadRestClient(httpClient = get(), configProvider = get()) }
  single { FirestoreFinanceReadRestClient(httpClient = get(), configProvider = get()) }
  single<CloudFunctionsGateway> { FirebaseFunctionsRestClient(httpClient = get(), configProvider = get()) }

  single<SessionRepository> { SessionRepositoryImpl(localDataSource = get(), configProvider = get()) }
  single<StoreRepository> { StoreRepositoryImpl(storeGateway = get(), localDataSource = get()) }
  single<MembershipRepository> { MembershipRepositoryImpl(storeGateway = get(), localDataSource = get()) }
  single<CatalogRepository> {
    CatalogRepositoryImpl(
      catalogGateway = get(),
      cloudFunctionsGateway = get(),
      localDataSource = get(),
    )
  }
  single<InventoryRepository> {
    InventoryRepositoryImpl(
      inventoryReadGateway = get(),
      cloudFunctionsGateway = get(),
      localDataSource = get(),
    )
  }
  single<PosRepository> {
    PosRepositoryImpl(
      posReadGateway = get(),
      cloudFunctionsGateway = get(),
      localDataSource = get(),
    )
  }
  single<FinanceRepository> {
    FinanceRepositoryImpl(
      financeReadGateway = get(),
      cloudFunctionsGateway = get(),
      localDataSource = get(),
    )
  }

  single<SyncRepository> { SyncRepositoryImpl(localDataSource = get()) }

  single {
    ThsmsSyncCoordinator(
      syncRepository = get(),
      catalogRepository = get(),
      inventoryRepository = get(),
      posRepository = get(),
      financeRepository = get(),
      networkMonitor = get(),
      syncScheduler = get(),
      dispatchers = get(),
    )
  }

  single {
    ThsmsReportsCoordinator(
      catalogRepository = get(),
      inventoryRepository = get(),
      posRepository = get(),
      financeRepository = get(),
      dispatchers = get(),
    )
  }

  single {
    ThsmsSessionCoordinator(
      authGateway = get(),
      storeGateway = get(),
      sessionRepository = get(),
      storeRepository = get(),
      membershipRepository = get(),
      configProvider = get(),
      onEnvironmentChanged = { env -> get<FirebaseConfigHolder>().updateEnvironment(env) },
      dispatchers = get(),
    )
  }

  single {
    ThsmsCatalogCoordinator(
      catalogRepository = get(),
      dispatchers = get(),
    )
  }

  single {
    ThsmsInventoryCoordinator(
      inventoryRepository = get(),
      dispatchers = get(),
      syncCoordinator = get(),
    )
  }

  single {
    ThsmsPosCoordinator(
      posRepository = get(),
      dispatchers = get(),
      syncCoordinator = get(),
    )
  }

  single {
    ThsmsFinanceCoordinator(
      financeRepository = get(),
      dispatchers = get(),
      syncCoordinator = get(),
    )
  }
}
