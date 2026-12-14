package com.thsms.shared.core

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
    println("INFO [$tag] $message")
  }

  actual fun warn(tag: String, message: String, throwable: Throwable?) {
    println("WARN [$tag] $message${throwable?.let { " (${it.message})" } ?: ""}")
  }

  actual fun error(tag: String, message: String, throwable: Throwable?) {
    System.err.println("ERROR [$tag] $message${throwable?.let { " (${it.message})" } ?: ""}")
  }
}
