package com.example.firebase

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.example.R
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.core.currentEpochMillis
import com.thsms.shared.data.remote.FirebaseAuthRestClient
import com.thsms.shared.domain.gateway.AuthCredentialInput
import com.thsms.shared.domain.gateway.AuthGateway
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.AuthUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

class AndroidFirebaseAuthGateway(
  private val appContext: Context,
  private val authRestClient: FirebaseAuthRestClient,
) : AuthGateway {
  override val platformName: String = "Android"
  override val supportsInteractiveBrowserOAuth: Boolean = false

  private val credentialManager: CredentialManager = CredentialManager.create(appContext)
  private var activityRef: WeakReference<Activity> = WeakReference(null)
  private var activeEnvironment: EnvironmentMode = EnvironmentMode.DEV

  fun attachActivity(activity: Activity) {
    activityRef = WeakReference(activity)
  }

  fun detachActivity(activity: Activity) {
    if (activityRef.get() === activity) {
      activityRef = WeakReference(null)
    }
  }

  override suspend fun signIn(
    input: AuthCredentialInput,
    environment: EnvironmentMode,
  ): AppResult<AuthSession> {
    activeEnvironment = environment
    return when (input) {
      is AuthCredentialInput.PlatformInteractiveGoogleSignIn -> signInInteractive(environment)
      is AuthCredentialInput.PlatformSilentAutoSignIn -> attemptAutoSignIn(environment)
      is AuthCredentialInput.EmailPasswordSignIn -> signInWithEmailCredential(
        email = input.email,
        password = input.password,
        environment = environment,
      )
      is AuthCredentialInput.EmailPasswordSignUp -> signUpWithEmailCredential(
        email = input.email,
        password = input.password,
        displayName = input.displayName,
        environment = environment,
      )
      is AuthCredentialInput.GoogleIdToken -> signInWithGoogleToken(input.idToken, environment)
      is AuthCredentialInput.RefreshToken -> AppResult.Failure(
        AppError.Authentication("Token sign-in is only supported on desktop clients.")
      )
    }
  }

  private suspend fun signInWithEmailCredential(
    email: String,
    password: String,
    environment: EnvironmentMode,
  ): AppResult<AuthSession> {
    val cleanEmail = email.trim()
    return try {
      val credential = EmailAuthProvider.getCredential(cleanEmail, password)
      val authResult = Firebase.auth.signInWithCredential(credential).await()
      val user = authResult.user
        ?: return AppResult.Failure(AppError.Authentication("Unable to complete sign-in."))
      AppResult.Success(buildSession(user, environment, forceRefresh = false, fallbackProvider = "password"))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w("Auth", "Email sign-in failed", e)
      AppResult.Failure(AppError.Authentication(mapAndroidAuthException(e), e))
    }
  }

  private suspend fun signUpWithEmailCredential(
    email: String,
    password: String,
    displayName: String,
    environment: EnvironmentMode,
  ): AppResult<AuthSession> {
    val cleanEmail = email.trim()
    val restSignUp = authRestClient.signUpWithEmailPassword(
      email = cleanEmail,
      password = password,
      displayName = displayName,
      environment = environment,
      platformLabel = platformName,
    )
    if (restSignUp is AppResult.Failure) {
      return restSignUp
    }
    return try {
      val credential = EmailAuthProvider.getCredential(cleanEmail, password)
      val authResult = Firebase.auth.signInWithCredential(credential).await()
      val user = authResult.user
        ?: return restSignUp
      AppResult.Success(buildSession(user, environment, forceRefresh = false, fallbackProvider = "password"))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w("Auth", "Post-registration Android SDK sign-in failed", e)
      AppResult.Failure(AppError.Authentication(mapAndroidAuthException(e), e))
    }
  }

  override suspend fun sendPasswordResetEmail(email: String): AppResult<Unit> {
    val cleanEmail = email.trim()
    if (cleanEmail.isBlank()) {
      return AppResult.Failure(AppError.Validation("Enter your email address first."))
    }
    return try {
      Firebase.auth.sendPasswordResetEmail(cleanEmail).await()
      AppResult.Success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w("Auth", "Password reset failed", e)
      AppResult.Failure(AppError.Authentication(mapAndroidAuthException(e), e))
    }
  }

  override suspend fun sendEmailVerification(session: AuthSession): AppResult<Unit> {
    val user = Firebase.auth.currentUser
    if (user == null) {
      return authRestClient.sendEmailVerification(session.idToken)
    }
    return try {
      user.sendEmailVerification().await()
      AppResult.Success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w("Auth", "Verification email failed", e)
      AppResult.Failure(AppError.Authentication(mapAndroidAuthException(e), e))
    }
  }

  private suspend fun attemptAutoSignIn(environment: EnvironmentMode): AppResult<AuthSession> {
    val existingUser = Firebase.auth.currentUser
    if (existingUser != null) {
      return AppResult.Success(buildSession(existingUser, environment, forceRefresh = false))
    }
    val clientId = resolveWebClientId()
      ?: return AppResult.Failure(AppError.Authentication("Google Sign-In configuration missing."))
    val googleIdOption = GetGoogleIdOption.Builder()
      .setFilterByAuthorizedAccounts(true)
      .setServerClientId(clientId)
      .setAutoSelectEnabled(true)
      .build()
    val request = GetCredentialRequest.Builder()
      .addCredentialOption(googleIdOption)
      .build()

    return try {
      val host = activityRef.get() ?: appContext
      val cred = credentialManager.getCredential(host, request).credential
      if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
        val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
        signInWithGoogleToken(token, environment)
      } else {
        AppResult.Failure(AppError.Authentication("No authorized Google account available."))
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.i("Auth", "Silent auto sign-in skipped: ${e.message}")
      AppResult.Failure(AppError.Authentication(e.localizedMessage ?: "No saved credential", e))
    }
  }

  private suspend fun signInInteractive(environment: EnvironmentMode): AppResult<AuthSession> {
    val clientId = resolveWebClientId()
      ?: return AppResult.Failure(
        AppError.Authentication("Google Sign-In configuration missing: default_web_client_id not found")
      )
    val activity = activityRef.get()
      ?: return AppResult.Failure(
        AppError.Authentication("Screen is not ready to present Google Sign-In.")
      )

    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
      .addCredentialOption(signInOption)
      .build()

    return try {
      val cred = credentialManager.getCredential(activity, request).credential
      if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
        val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
        signInWithGoogleToken(token, environment)
      } else {
        AppResult.Failure(AppError.Authentication("Unexpected credential returned."))
      }
    } catch (e: GetCredentialCancellationException) {
      Log.w("Auth", "Google Sign-In flow cancelled or dismissed: ${e.message}", e)
      AppResult.Failure(AppError.Authentication("Sign-in cancelled", e))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e("Auth", "Google Sign-In failed", e)
      AppResult.Failure(AppError.Authentication(e.localizedMessage ?: "Sign in failed", e))
    }
  }

  private suspend fun signInWithGoogleToken(
    idToken: String,
    environment: EnvironmentMode,
  ): AppResult<AuthSession> {
    return try {
      val authResult = Firebase.auth
        .signInWithCredential(GoogleAuthProvider.getCredential(idToken, null))
        .await()
      val user = authResult.user
        ?: return AppResult.Failure(AppError.Authentication("Sign-in returned an empty account."))
      AppResult.Success(buildSession(user, environment, forceRefresh = false, fallbackProvider = "google.com"))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e("Auth", "Google credential sign-in failed", e)
      AppResult.Failure(AppError.Authentication(mapAndroidAuthException(e), e))
    }
  }

  override suspend fun refreshSession(session: AuthSession): AppResult<AuthSession> {
    val user = Firebase.auth.currentUser
      ?: return AppResult.Failure(AppError.Authentication("Your session has ended. Please sign in again."))
    return try {
      runCatching { user.reload().await() }
      val refreshedUser = Firebase.auth.currentUser ?: user
      AppResult.Success(buildSession(refreshedUser, session.environment, forceRefresh = true))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      AppResult.Failure(AppError.Authentication(mapAndroidAuthException(e), e))
    }
  }

  override suspend fun getCurrentSession(): AuthSession? {
    val user = Firebase.auth.currentUser ?: return null
    return runCatching { buildSession(user, activeEnvironment, forceRefresh = false) }.getOrNull()
  }

  override suspend fun signOut(): AppResult<Unit> = withContext(NonCancellable) {
    try {
      credentialManager.clearCredentialState(ClearCredentialStateRequest())
    } catch (e: Exception) {
      Log.w("Auth", "Failed to clear credential state: ${e.message}")
    } finally {
      Firebase.auth.signOut()
    }
    AppResult.Success(Unit)
  }

  private suspend fun buildSession(
    user: FirebaseUser,
    environment: EnvironmentMode,
    forceRefresh: Boolean,
    fallbackProvider: String = "google.com",
  ): AuthSession {
    val tokenResult = runCatching { user.getIdToken(forceRefresh).await() }.getOrNull()
    val expiresMs = tokenResult?.expirationTimestamp?.let { it * 1000L }
      ?.takeIf { it > currentEpochMillis() }
      ?: (currentEpochMillis() + 3_600_000L)
    val email = user.email.orEmpty()
    val resolvedProvider = user.providerData
      .firstOrNull { it.providerId != "firebase" && it.providerId.isNotBlank() }
      ?.providerId
      ?: fallbackProvider
    return AuthSession(
      user = AuthUser(
        uid = user.uid,
        email = email,
        displayName = user.displayName?.takeIf { it.isNotBlank() } ?: email.substringBefore('@'),
        photoUrl = user.photoUrl?.toString(),
        emailVerified = user.isEmailVerified,
        providerId = resolvedProvider,
      ),
      idToken = tokenResult?.token.orEmpty(),
      refreshToken = "",
      expiresAtEpochMs = expiresMs,
      environment = environment,
      platformLabel = platformName,
      isRestored = !forceRefresh,
    )
  }

  private fun mapAndroidAuthException(e: Exception): String {
    val code = (e as? FirebaseAuthException)?.errorCode.orEmpty()
    return when (code) {
      "ERROR_INVALID_CREDENTIAL",
      "ERROR_WRONG_PASSWORD",
      "ERROR_USER_NOT_FOUND" -> "Incorrect email or password."
      "ERROR_INVALID_EMAIL" -> "Please enter a valid email address."
      "ERROR_EMAIL_ALREADY_IN_USE" -> "An account with this email already exists."
      "ERROR_WEAK_PASSWORD" -> "Password must be at least 6 characters."
      "ERROR_USER_DISABLED" -> "This account has been disabled."
      "ERROR_TOO_MANY_REQUESTS" -> "Too many attempts. Please wait a moment and try again."
      "ERROR_OPERATION_NOT_ALLOWED" -> "Email and password sign-in is not enabled."
      else -> e.localizedMessage ?: "Authentication could not be completed."
    }
  }

  private fun resolveWebClientId(): String? =
    runCatching { appContext.getString(R.string.default_web_client_id) }
      .getOrNull()
      ?.takeIf { it.isNotBlank() }
}
