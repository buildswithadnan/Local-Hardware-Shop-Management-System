package com.example.di

import android.content.Context
import com.example.R
import com.example.firebase.AndroidCatalogFirestoreGateway
import com.example.firebase.AndroidFinanceFirestoreReadGateway
import com.example.firebase.AndroidFirebaseAuthGateway
import com.example.firebase.AndroidFirestoreStoreGateway
import com.example.firebase.AndroidInventoryFirestoreReadGateway
import com.example.firebase.AndroidPosFirestoreReadGateway
import com.example.sync.AndroidNetworkMonitor
import com.example.sync.AndroidWorkSyncScheduler
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.core.FirebaseEnvironmentConfig
import com.thsms.shared.database.SqlDriverFactory
import com.thsms.shared.domain.gateway.AuthGateway
import com.thsms.shared.domain.gateway.CatalogGateway
import com.thsms.shared.domain.gateway.FinanceReadGateway
import com.thsms.shared.domain.gateway.InventoryReadGateway
import com.thsms.shared.domain.gateway.NetworkMonitor
import com.thsms.shared.domain.gateway.PosReadGateway
import com.thsms.shared.domain.gateway.StoreGateway
import com.thsms.shared.domain.gateway.SyncScheduler
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

fun buildAndroidFirebaseConfig(context: Context): FirebaseEnvironmentConfig {
  val projectId = runCatching { context.getString(R.string.project_id) }
    .getOrDefault(FirebaseEnvironmentConfig.DEFAULT_PROJECT_ID)
  val databaseId = runCatching { context.getString(R.string.firestore_database_id) }
    .getOrDefault(FirebaseEnvironmentConfig.DEFAULT_FIRESTORE_DATABASE_ID)
  val webClientId = runCatching { context.getString(R.string.default_web_client_id) }
    .getOrDefault(FirebaseEnvironmentConfig.DEFAULT_WEB_CLIENT_ID)
  val apiKey = runCatching { context.getString(R.string.google_api_key) }
    .getOrDefault("")

  return FirebaseEnvironmentConfig(
    environment = EnvironmentMode.DEV,
    projectId = projectId,
    firestoreDatabaseId = databaseId,
    webClientId = webClientId,
    webApiKey = apiKey,
  )
}

val androidPlatformModule = module {
  single { SqlDriverFactory(androidContext()) }
  single { AndroidFirebaseAuthGateway(androidContext(), get()) }
  single<AuthGateway> { get<AndroidFirebaseAuthGateway>() }
  single<StoreGateway> { AndroidFirestoreStoreGateway(androidContext()) }
  single<CatalogGateway> { AndroidCatalogFirestoreGateway(androidContext()) }
  single<InventoryReadGateway> { AndroidInventoryFirestoreReadGateway(androidContext()) }
  single<PosReadGateway> { AndroidPosFirestoreReadGateway(androidContext()) }
  single<FinanceReadGateway> { AndroidFinanceFirestoreReadGateway(androidContext()) }
  single<NetworkMonitor> { AndroidNetworkMonitor(androidContext()) }
  single<SyncScheduler> { AndroidWorkSyncScheduler(androidContext()) }
}
