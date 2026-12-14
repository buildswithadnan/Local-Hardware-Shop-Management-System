package com.example.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.thsms.shared.domain.gateway.SyncScheduler
import java.util.concurrent.TimeUnit

class AndroidWorkSyncScheduler(
  context: Context,
) : SyncScheduler {
  private val appContext = context.applicationContext

  override fun enqueueImmediateSync(storeId: String) {
    if (storeId.isBlank()) return
    runCatching {
      val constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()
      val request = OneTimeWorkRequestBuilder<ThsmsSyncWorker>()
        .setConstraints(constraints)
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
        .setInputData(workDataOf(ThsmsSyncWorker.KEY_STORE_ID to storeId))
        .addTag(TAG_PREFIX + storeId)
        .build()

      WorkManager.getInstance(appContext).enqueueUniqueWork(
        uniqueNowName(storeId),
        ExistingWorkPolicy.REPLACE,
        request,
      )
    }
  }

  override fun schedulePeriodicSync(storeId: String) {
    if (storeId.isBlank()) return
    runCatching {
      val constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()
      val request = PeriodicWorkRequestBuilder<ThsmsSyncWorker>(15L, TimeUnit.MINUTES)
        .setConstraints(constraints)
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
        .setInputData(workDataOf(ThsmsSyncWorker.KEY_STORE_ID to storeId))
        .addTag(TAG_PREFIX + storeId)
        .build()

      WorkManager.getInstance(appContext).enqueueUniquePeriodicWork(
        uniquePeriodicName(storeId),
        ExistingPeriodicWorkPolicy.KEEP,
        request,
      )
    }
  }

  override fun cancelSync(storeId: String) {
    if (storeId.isBlank()) return
    runCatching {
      val wm = WorkManager.getInstance(appContext)
      wm.cancelUniqueWork(uniqueNowName(storeId))
      wm.cancelUniqueWork(uniquePeriodicName(storeId))
    }
  }

  companion object {
    private const val TAG_PREFIX = "thsms_sync_"
    fun uniqueNowName(storeId: String) = "thsms_sync_now_$storeId"
    fun uniquePeriodicName(storeId: String) = "thsms_sync_periodic_$storeId"
  }
}
