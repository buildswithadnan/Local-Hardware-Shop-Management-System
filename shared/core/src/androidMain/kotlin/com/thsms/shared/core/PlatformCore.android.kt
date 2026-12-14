package com.thsms.shared.core

import android.util.Log
import kotlinx.coroutines.Dispatchers
import java.util.UUID

actual fun provideAppDispatchers(): AppDispatchers = AppDispatchers(
  main = Dispatchers.Main,
  io = Dispatchers.IO,
  default = Dispatchers.Default,
)

actual fun currentEpochMillis(): Long = System.currentTimeMillis()

actual fun generateUuid(prefix: String): String {
  val cleanPrefix = prefix.replace(Regex("[^a-zA-Z0-9_\\-]"), "").ifBlank { "id" }
  return "${cleanPrefix}_${UUID.randomUUID().toString().replace("-", "").take(16)}"
}

actual object AppLogger {
  actual fun info(tag: String, message: String) {
    runCatching { Log.i(tag, message) }.onFailure { println("INFO [$tag] $message") }
  }

  actual fun warn(tag: String, message: String, throwable: Throwable?) {
    runCatching { Log.w(tag, message, throwable) }.onFailure { println("WARN [$tag] $message") }
  }

  actual fun error(tag: String, message: String, throwable: Throwable?) {
    runCatching { Log.e(tag, message, throwable) }.onFailure { println("ERROR [$tag] $message") }
  }
}
