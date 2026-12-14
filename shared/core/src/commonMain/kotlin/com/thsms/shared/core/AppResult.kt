package com.thsms.shared.core

import kotlinx.coroutines.CancellationException

sealed interface AppResult<out T> {
  data class Success<T>(val value: T) : AppResult<T>
  data class Failure(val error: AppError) : AppResult<Nothing>
}

sealed class AppError(open val message: String, open val cause: Throwable? = null) {
  data class Authentication(override val message: String, override val cause: Throwable? = null) :
    AppError(message, cause)

  data class Authorization(override val message: String, override val cause: Throwable? = null) :
    AppError(message, cause)

  data class Validation(override val message: String, override val cause: Throwable? = null) :
    AppError(message, cause)

  data class Network(override val message: String, override val cause: Throwable? = null) :
    AppError(message, cause)

  data class NotFound(override val message: String, override val cause: Throwable? = null) :
    AppError(message, cause)

  data class Unknown(override val message: String, override val cause: Throwable? = null) :
    AppError(message, cause)
}

sealed interface UiState<out T> {
  data object Loading : UiState<Nothing>
  data class Success<T>(val data: T) : UiState<T>
  data class Error(val message: String) : UiState<Nothing>
}

inline fun <T> AppResult<T>.onSuccess(block: (T) -> Unit): AppResult<T> {
  if (this is AppResult.Success) block(value)
  return this
}

inline fun <T> AppResult<T>.onFailure(block: (AppError) -> Unit): AppResult<T> {
  if (this is AppResult.Failure) block(error)
  return this
}

inline fun <T, R> AppResult<T>.map(transform: (T) -> R): AppResult<R> = when (this) {
  is AppResult.Success -> AppResult.Success(transform(value))
  is AppResult.Failure -> this
}

suspend inline fun <T> safeSuspendCall(
  crossinline mapError: (Throwable) -> AppError = { AppError.Unknown(it.message ?: "Unexpected error", it) },
  crossinline block: suspend () -> T,
): AppResult<T> = try {
  AppResult.Success(block())
} catch (e: CancellationException) {
  throw e
} catch (t: Throwable) {
  AppResult.Failure(mapError(t))
}
