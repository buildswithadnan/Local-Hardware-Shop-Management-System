package com.example.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.thsms.shared.business.ThsmsSessionCoordinator
import com.thsms.shared.business.ThsmsSyncCoordinator
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.currentEpochMillis
import com.thsms.shared.domain.gateway.AuthGateway
import com.thsms.shared.domain.gateway.SessionRepository
import com.thsms.shared.domain.gateway.StoreRepository
import com.thsms.shared.domain.model.SessionState
import kotlinx.coroutines.flow.first
import org.koin.core.component.KoinComponent

class ThsmsSyncWorker(
  appContext: Context,
  params: WorkerParameters,
) : CoroutineWorker(appContext, params), KoinComponent {

  override suspend fun doWork(): Result {
    val storeId = inputData.getString(KEY_STORE_ID).orEmpty()
    val syncCoordinator = runCatching { getKoin().get<ThsmsSyncCoordinator>() }.getOrNull()
      ?: return Result.success()
    val sessionCoordinator = runCatching { getKoin().get<ThsmsSessionCoordinator>() }.getOrNull()
    val authGateway = runCatching { getKoin().get<AuthGateway>() }.getOrNull()
    val sessionRepository = runCatching { getKoin().get<SessionRepository>() }.getOrNull()
    val storeRepository = runCatching { getKoin().get<StoreRepository>() }.getOrNull()

    val authenticated = sessionCoordinator?.state?.value?.sessionState as? SessionState.Authenticated
    var activeSession = authenticated?.session
    var activeStore = authenticated?.activeStore?.takeIf { storeId.isBlank() || it.id == storeId }

    if (activeSession == null && sessionRepository != null) {
      val env = sessionRepository.getSelectedEnvironment()
      val cached = authGateway?.getCurrentSession() ?: sessionRepository.loadCachedSession(env)
      activeSession = if (cached != null && authGateway != null && cached.isTokenExpiringSoon(currentEpochMillis())) {
        when (val refreshed = authGateway.refreshSession(cached)) {
          is AppResult.Success -> {
            sessionRepository.saveSession(refreshed.value)
            refreshed.value
          }
          is AppResult.Failure -> cached
        }
      } else {
        cached
      }
    }

    if (activeStore == null && storeRepository != null && storeId.isNotBlank()) {
      activeStore = storeRepository.observeCachedStores().first().firstOrNull { it.id == storeId }
    }

    if (activeSession == null || activeStore == null) {
      return Result.success()
    }

    val report = syncCoordinator.syncStoreNow(
      session = activeSession,
      store = activeStore,
      ignoreBackoff = false,
    )

    return if (report.deferredNetworkCount > 0) Result.retry() else Result.success()
  }

  companion object {
    const val KEY_STORE_ID = "store_id"
  }
}
