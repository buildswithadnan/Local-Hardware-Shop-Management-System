package com.thsms.shared.core

import kotlinx.coroutines.CoroutineDispatcher

data class AppDispatchers(
  val main: CoroutineDispatcher,
  val io: CoroutineDispatcher,
  val default: CoroutineDispatcher,
)

expect fun provideAppDispatchers(): AppDispatchers

expect fun currentEpochMillis(): Long

expect fun generateUuid(prefix: String = "id"): String

expect object AppLogger {
  fun info(tag: String, message: String)
  fun warn(tag: String, message: String, throwable: Throwable? = null)
  fun error(tag: String, message: String, throwable: Throwable? = null)
}
