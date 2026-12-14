package com.example

import android.app.Application
import com.example.di.androidPlatformModule
import com.example.di.buildAndroidFirebaseConfig
import com.thsms.shared.business.thsmsSharedModule
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin

class ThsmsApplication : Application() {
  override fun onCreate() {
    super.onCreate()
    if (GlobalContext.getOrNull() == null) {
      val config = buildAndroidFirebaseConfig(this)
      startKoin {
        androidContext(this@ThsmsApplication)
        modules(
          thsmsSharedModule(config),
          androidPlatformModule,
        )
      }
    }
  }
}
