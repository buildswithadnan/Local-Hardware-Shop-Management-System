package com.thsms.shared.data.remote

import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.core.FirebaseEnvironmentConfig
import com.thsms.shared.core.ThsmsJson
import com.thsms.shared.core.currentEpochMillis
import com.thsms.shared.core.safeSuspendCall
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.AuthUser
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Parameters
import io.ktor.http.contentType
import io.ktor.http.isSuccess

class FirebaseAuthRestClient(
  private val httpClient: HttpClient,
  private val configProvider: () -> FirebaseEnvironmentConfig,
) {
  suspend fun signInWithEmailPassword(
    email: String,
    password: String,
    environment: EnvironmentMode,
    platformLabel: String = "Windows Desktop",
  ): AppResult<AuthSession> {
    val cfg = configProvider()
    val apiKey = cfg.webApiKey.trim()
    if (apiKey.isBlank()) {
      return AppResult.Failure(AppError.Authentication("Authentication service is not configured."))
    }
    val cleanEmail = email.trim()
    if (cleanEmail.isBlank() || password.isBlank()) {
      return AppResult.Failure(AppError.Validation("Enter both email and password."))
    }

    return safeSuspendCall(mapError = { AppError.Network("Unable to reach sign-in service: ${it.message}", it) }) {
      val url = "${cfg.identityToolkitBaseUrl.trimEnd('/')}/accounts:signInWithPassword?key=$apiKey"
      val response = httpClient.post(url) {
        contentType(ContentType.Application.Json)
        setBody(EmailPasswordAuthRequest(email = cleanEmail, password = password))
      }
      val raw = response.bodyAsText()
      if (!response.status.isSuccess()) {
        throw IllegalStateException(parseFirebaseError(raw))
      }
      val dto = ThsmsJson.decodeFromString<FirebaseEmailPasswordAuthResponse>(raw)
      if (dto.localId.isBlank() || dto.idToken.isBlank()) {
        throw IllegalStateException("Sign-in did not return an active session.")
      }
      val lookupUser = lookupAccount(cfg, apiKey, dto.idToken)
      val expiresSec = dto.expiresIn.toLongOrNull() ?: 3600L
      val resolvedEmail = lookupUser?.email?.ifBlank { dto.email } ?: dto.email.ifBlank { cleanEmail }
      val resolvedName = lookupUser?.displayName?.ifBlank { dto.displayName }
        ?: dto.displayName.ifBlank { resolvedEmail.substringBefore('@') }
      AuthSession(
        user = AuthUser(
          uid = dto.localId,
          email = resolvedEmail,
          displayName = resolvedName,
          photoUrl = lookupUser?.photoUrl,
          emailVerified = lookupUser?.emailVerified ?: false,
          providerId = "password",
        ),
        idToken = dto.idToken,
        refreshToken = dto.refreshToken,
        expiresAtEpochMs = currentEpochMillis() + expiresSec * 1000L,
        environment = environment,
        platformLabel = platformLabel,
        isRestored = false,
      )
    }.mapFailureToAuthError()
  }

  suspend fun signUpWithEmailPassword(
    email: String,
    password: String,
    displayName: String,
    environment: EnvironmentMode,
    platformLabel: String = "Windows Desktop",
  ): AppResult<AuthSession> {
    val cfg = configProvider()
    val apiKey = cfg.webApiKey.trim()
    if (apiKey.isBlank()) {
      return AppResult.Failure(AppError.Authentication("Authentication service is not configured."))
    }
    val cleanEmail = email.trim()
    val cleanName = displayName.trim().ifBlank { cleanEmail.substringBefore('@') }
    if (cleanEmail.isBlank() || password.length < 6) {
      return AppResult.Failure(AppError.Validation("Enter a valid email and a password of at least 6 characters."))
    }

    return safeSuspendCall(mapError = { AppError.Network("Unable to create account: ${it.message}", it) }) {
      val signUpUrl = "${cfg.identityToolkitBaseUrl.trimEnd('/')}/accounts:signUp?key=$apiKey"
      val response = httpClient.post(signUpUrl) {
        contentType(ContentType.Application.Json)
        setBody(EmailPasswordAuthRequest(email = cleanEmail, password = password))
      }
      val raw = response.bodyAsText()
      if (!response.status.isSuccess()) {
        throw IllegalStateException(parseFirebaseError(raw))
      }
      val dto = ThsmsJson.decodeFromString<FirebaseEmailPasswordAuthResponse>(raw)
      if (dto.localId.isBlank() || dto.idToken.isBlank()) {
        throw IllegalStateException("Account creation did not return an active session.")
      }

      if (cleanName.isNotBlank()) {
        runCatching {
          val updateUrl = "${cfg.identityToolkitBaseUrl.trimEnd('/')}/accounts:update?key=$apiKey"
          httpClient.post(updateUrl) {
            contentType(ContentType.Application.Json)
            setBody(UpdateProfileRequest(idToken = dto.idToken, displayName = cleanName))
          }
        }
      }

      // Send verification email automatically so invited staff can verify their email address.
      runCatching {
        val verifyUrl = "${cfg.identityToolkitBaseUrl.trimEnd('/')}/accounts:sendOobCode?key=$apiKey"
        httpClient.post(verifyUrl) {
          contentType(ContentType.Application.Json)
          setBody(SendOobCodeRequest(requestType = "VERIFY_EMAIL", idToken = dto.idToken))
        }
      }

      val expiresSec = dto.expiresIn.toLongOrNull() ?: 3600L
      val resolvedEmail = dto.email.ifBlank { cleanEmail }
      AuthSession(
        user = AuthUser(
          uid = dto.localId,
          email = resolvedEmail,
          displayName = cleanName,
          photoUrl = null,
          emailVerified = false,
          providerId = "password",
        ),
        idToken = dto.idToken,
        refreshToken = dto.refreshToken,
        expiresAtEpochMs = currentEpochMillis() + expiresSec * 1000L,
        environment = environment,
        platformLabel = platformLabel,
        isRestored = false,
      )
    }.mapFailureToAuthError()
  }

  suspend fun sendPasswordResetEmail(email: String): AppResult<Unit> {
    val cfg = configProvider()
    val apiKey = cfg.webApiKey.trim()
    if (apiKey.isBlank()) {
      return AppResult.Failure(AppError.Authentication("Authentication service is not configured."))
    }
    val cleanEmail = email.trim()
    if (cleanEmail.isBlank()) {
      return AppResult.Failure(AppError.Validation("Enter your email address first."))
    }

    return safeSuspendCall(mapError = { AppError.Network("Unable to send reset email: ${it.message}", it) }) {
      val url = "${cfg.identityToolkitBaseUrl.trimEnd('/')}/accounts:sendOobCode?key=$apiKey"
      val response = httpClient.post(url) {
        contentType(ContentType.Application.Json)
        setBody(SendOobCodeRequest(requestType = "PASSWORD_RESET", email = cleanEmail))
      }
      if (!response.status.isSuccess()) {
        throw IllegalStateException(parseFirebaseError(response.bodyAsText()))
      }
    }.mapFailureToAuthError()
  }

  suspend fun sendEmailVerification(idToken: String): AppResult<Unit> {
    val cfg = configProvider()
    val apiKey = cfg.webApiKey.trim()
    if (apiKey.isBlank()) {
      return AppResult.Failure(AppError.Authentication("Authentication service is not configured."))
    }
    if (idToken.isBlank()) {
      return AppResult.Failure(AppError.Authentication("Please sign in again before sending verification email."))
    }

    return safeSuspendCall(mapError = { AppError.Network("Unable to send verification email: ${it.message}", it) }) {
      val url = "${cfg.identityToolkitBaseUrl.trimEnd('/')}/accounts:sendOobCode?key=$apiKey"
      val response = httpClient.post(url) {
        contentType(ContentType.Application.Json)
        setBody(SendOobCodeRequest(requestType = "VERIFY_EMAIL", idToken = idToken))
      }
      if (!response.status.isSuccess()) {
        throw IllegalStateException(parseFirebaseError(response.bodyAsText()))
      }
    }.mapFailureToAuthError()
  }

  suspend fun signInWithGoogleIdToken(
    googleIdToken: String,
    environment: EnvironmentMode,
    platformLabel: String = "Windows Desktop",
  ): AppResult<AuthSession> {
    val cfg = configProvider()
    val apiKey = cfg.webApiKey.trim()
    if (apiKey.isBlank()) {
      return AppResult.Failure(AppError.Authentication("Authentication service is not configured."))
    }
    val cleanToken = googleIdToken.trim()
    if (cleanToken.isBlank()) {
      return AppResult.Failure(AppError.Validation("Google credential token cannot be blank."))
    }

    return safeSuspendCall(mapError = { AppError.Network("Sign-in request failed: ${it.message}", it) }) {
      val url = "${cfg.identityToolkitBaseUrl.trimEnd('/')}/accounts:signInWithIdp?key=$apiKey"
      val response = httpClient.post(url) {
        contentType(ContentType.Application.Json)
        setBody(
          SignInWithIdpRequest(
            postBody = "id_token=$cleanToken&providerId=google.com",
            requestUri = "http://localhost",
          )
        )
      }
      val raw = response.bodyAsText()
      if (!response.status.isSuccess()) {
        throw IllegalStateException(parseFirebaseError(raw))
      }
      val dto = ThsmsJson.decodeFromString<FirebaseSignInWithIdpResponse>(raw)
      if (dto.localId.isBlank() || dto.idToken.isBlank()) {
        throw IllegalStateException("Sign-in did not return an active session.")
      }
      val expiresSec = dto.expiresIn.toLongOrNull() ?: 3600L
      AuthSession(
        user = AuthUser(
          uid = dto.localId,
          email = dto.email,
          displayName = dto.displayName.ifBlank { dto.email.substringBefore('@') },
          photoUrl = dto.photoUrl,
          emailVerified = dto.emailVerified,
          providerId = dto.providerId.ifBlank { "google.com" },
        ),
        idToken = dto.idToken,
        refreshToken = dto.refreshToken,
        expiresAtEpochMs = currentEpochMillis() + expiresSec * 1000L,
        environment = environment,
        platformLabel = platformLabel,
        isRestored = false,
      )
    }.mapFailureToAuthError()
  }

  suspend fun refreshSession(session: AuthSession): AppResult<AuthSession> {
    val cfg = configProvider()
    val apiKey = cfg.webApiKey.trim()
    if (apiKey.isBlank()) {
      return AppResult.Failure(AppError.Authentication("Authentication service is not configured."))
    }
    if (session.refreshToken.isBlank()) {
      return AppResult.Failure(AppError.Authentication("Session expired. Please sign in again."))
    }

    return safeSuspendCall(mapError = { AppError.Authentication("Session refresh failed: ${it.message}", it) }) {
      val tokenUrl = "${cfg.secureTokenBaseUrl.trimEnd('/')}/token?key=$apiKey"
      val refreshResp = httpClient.post(tokenUrl) {
        setBody(
          FormDataContent(
            Parameters.build {
              append("grant_type", "refresh_token")
              append("refresh_token", session.refreshToken)
            }
          )
        )
      }
      val refreshRaw = refreshResp.bodyAsText()
      if (!refreshResp.status.isSuccess()) {
        throw IllegalStateException(parseFirebaseError(refreshRaw))
      }
      val refreshed = ThsmsJson.decodeFromString<FirebaseTokenRefreshResponse>(refreshRaw)
      if (refreshed.idToken.isBlank()) {
        throw IllegalStateException("Unable to renew active session.")
      }

      val userFromLookup = lookupAccount(cfg, apiKey, refreshed.idToken)
      val expiresSec = refreshed.expiresIn.toLongOrNull() ?: 3600L
      session.copy(
        user = if (userFromLookup != null) {
          session.user.copy(
            uid = userFromLookup.localId.ifBlank { session.user.uid },
            email = userFromLookup.email.ifBlank { session.user.email },
            displayName = userFromLookup.displayName.ifBlank { session.user.displayName },
            photoUrl = userFromLookup.photoUrl ?: session.user.photoUrl,
            emailVerified = userFromLookup.emailVerified,
          )
        } else {
          session.user
        },
        idToken = refreshed.idToken,
        refreshToken = refreshed.refreshToken.ifBlank { session.refreshToken },
        expiresAtEpochMs = currentEpochMillis() + expiresSec * 1000L,
      )
    }
  }

  private suspend fun lookupAccount(
    cfg: FirebaseEnvironmentConfig,
    apiKey: String,
    idToken: String,
  ): FirebaseLookupUser? {
    val lookupUrl = "${cfg.identityToolkitBaseUrl.trimEnd('/')}/accounts:lookup?key=$apiKey"
    val lookupResp = httpClient.post(lookupUrl) {
      contentType(ContentType.Application.Json)
      setBody(FirebaseAccountLookupRequest(idToken = idToken))
    }
    return if (lookupResp.status.isSuccess()) {
      ThsmsJson.decodeFromString<FirebaseAccountLookupResponse>(lookupResp.bodyAsText())
        .users.firstOrNull()
    } else {
      null
    }
  }

  private fun <T> AppResult<T>.mapFailureToAuthError(): AppResult<T> = when (this) {
    is AppResult.Success -> this
    is AppResult.Failure -> {
      val msg = error.cause?.message ?: error.message
      AppResult.Failure(AppError.Authentication(msg, error.cause))
    }
  }

  private fun parseFirebaseError(raw: String): String {
    val parsed = runCatching { ThsmsJson.decodeFromString<FirebaseRestErrorEnvelope>(raw) }.getOrNull()
    val rawCode = parsed?.error?.message?.trim().orEmpty()
    val key = rawCode.substringBefore(" :").trim()
    return when {
      key == "INVALID_LOGIN_CREDENTIALS" || key == "EMAIL_NOT_FOUND" || key == "INVALID_PASSWORD" ->
        "Incorrect email or password."
      key == "INVALID_EMAIL" ->
        "Please enter a valid email address."
      key == "EMAIL_EXISTS" ->
        "An account with this email already exists."
      key.startsWith("WEAK_PASSWORD") ->
        "Password must be at least 6 characters."
      key == "USER_DISABLED" ->
        "This account has been disabled. Contact your administrator."
      key == "TOO_MANY_ATTEMPTS_TRY_LATER" ->
        "Too many sign-in attempts. Please wait a moment and try again."
      key == "OPERATION_NOT_ALLOWED" ->
        "Email and password sign-in is not enabled for this workspace."
      rawCode.isNotBlank() ->
        rawCode.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
      else ->
        "Authentication request could not be completed."
    }
  }
}
