package com.thsms.desktop

import com.thsms.shared.business.ThsmsSessionCoordinator
import com.thsms.shared.business.ThsmsSyncCoordinator
import com.thsms.shared.domain.gateway.SyncScheduler
import com.thsms.shared.domain.model.SessionState
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent

class WindowsBackgroundSyncScheduler : SyncScheduler, KoinComponent {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val periodicJobs = ConcurrentHashMap<String, Job>()

  override fun enqueueImmediateSync(storeId: String) {
    if (storeId.isBlank()) return
    scope.launch {
      runSyncPassForStore(storeId, ignoreBackoff = false)
    }
  }

  override fun schedulePeriodicSync(storeId: String) {
    if (storeId.isBlank()) return
    if (periodicJobs[storeId]?.isActive == true) return
    val job = scope.launch {
      while (isActive) {
        delay(60_000L)
        runSyncPassForStore(storeId, ignoreBackoff = false)
      }
    }
    periodicJobs[storeId] = job
  }

  override fun cancelSync(storeId: String) {
    periodicJobs.remove(storeId)?.cancel()
  }

  private suspend fun runSyncPassForStore(storeId: String, ignoreBackoff: Boolean) {
    val sessionCoordinator = runCatching { getKoin().get<ThsmsSessionCoordinator>() }.getOrNull() ?: return
    val syncCoordinator = runCatching { getKoin().get<ThsmsSyncCoordinator>() }.getOrNull() ?: return
    val authState = sessionCoordinator.state.value.sessionState as? SessionState.Authenticated ?: return
    if (authState.activeStore.id != storeId) return
    syncCoordinator.syncStoreNow(authState.session, authState.activeStore, ignoreBackoff = ignoreBackoff)
  }
}
