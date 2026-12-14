package com.thsms.desktop

import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.core.AppError
import com.thsms.shared.core.AppLogger
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.core.FirebaseEnvironmentConfig
import com.thsms.shared.data.remote.FirebaseAuthRestClient
import com.thsms.shared.domain.gateway.AuthCredentialInput
import com.thsms.shared.domain.gateway.AuthGateway
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.AuthUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID

class WindowsFirebaseAuthGateway(
  private val authRestClient: FirebaseAuthRestClient,
  private val configProvider: () -> FirebaseEnvironmentConfig,
  private val dispatchers: AppDispatchers,
) : AuthGateway {
  override val platformName: String = "Windows Desktop"
  override val supportsInteractiveBrowserOAuth: Boolean = true

  private var activeSession: AuthSession? = null

  override suspend fun signIn(
    input: AuthCredentialInput,
    environment: EnvironmentMode,
  ): AppResult<AuthSession> {
    return when (input) {
      is AuthCredentialInput.PlatformSilentAutoSignIn -> {
        AppResult.Failure(AppError.Authentication("No saved desktop session."))
      }

      is AuthCredentialInput.EmailPasswordSignIn -> {
        val result = authRestClient.signInWithEmailPassword(
          email = input.email,
          password = input.password,
          environment = environment,
          platformLabel = platformName,
        )
        if (result is AppResult.Success) {
          activeSession = result.value
        }
        result
      }

      is AuthCredentialInput.EmailPasswordSignUp -> {
        val result = authRestClient.signUpWithEmailPassword(
          email = input.email,
          password = input.password,
          displayName = input.displayName,
          environment = environment,
          platformLabel = platformName,
        )
        if (result is AppResult.Success) {
          activeSession = result.value
        }
        result
      }

      is AuthCredentialInput.GoogleIdToken -> {
        val result = authRestClient.signInWithGoogleIdToken(
          googleIdToken = input.idToken,
          environment = environment,
          platformLabel = platformName,
        )
        if (result is AppResult.Success) {
          activeSession = result.value
        }
        result
      }

      is AuthCredentialInput.RefreshToken -> {
        val seedSession = AuthSession(
          user = AuthUser(uid = "", email = "", displayName = ""),
          idToken = "",
          refreshToken = input.refreshToken.trim(),
          expiresAtEpochMs = 0L,
          environment = environment,
          platformLabel = platformName,
        )
        val result = authRestClient.refreshSession(seedSession)
        if (result is AppResult.Success) {
          activeSession = result.value
        }
        result
      }

      is AuthCredentialInput.PlatformInteractiveGoogleSignIn -> {
        launchBrowserGoogleOAuth(environment)
      }
    }
  }

  override suspend fun refreshSession(session: AuthSession): AppResult<AuthSession> {
    val result = authRestClient.refreshSession(session)
    if (result is AppResult.Success) {
      activeSession = result.value
    }
    return result
  }

  override suspend fun sendPasswordResetEmail(email: String): AppResult<Unit> =
    authRestClient.sendPasswordResetEmail(email)

  override suspend fun sendEmailVerification(session: AuthSession): AppResult<Unit> =
    authRestClient.sendEmailVerification(session.idToken)

  override suspend fun getCurrentSession(): AuthSession? = activeSession

  override suspend fun signOut(): AppResult<Unit> {
    activeSession = null
    return AppResult.Success(Unit)
  }

  private suspend fun launchBrowserGoogleOAuth(environment: EnvironmentMode): AppResult<AuthSession> {
    val cfg = configProvider()
    if (cfg.webClientId.isBlank()) {
      return AppResult.Failure(AppError.Authentication("Google Web Client ID is missing."))
    }
    if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
      return AppResult.Failure(
        AppError.Authentication(
          "Browser sign-in is unavailable here. Use Email & Password or 'Sign in with Credential Token' below."
        )
      )
    }

    val idToken = try {
      withContext(dispatchers.io) {
        captureGoogleIdTokenViaLoopback(cfg.webClientId)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (t: Throwable) {
      AppLogger.warn("WindowsAuth", "Browser OAuth loopback failed", t)
      return AppResult.Failure(
        AppError.Authentication(
          t.message ?: "Browser OAuth timed out. You can also paste a Google ID Token below.",
          t,
        )
      )
    }

    val result = authRestClient.signInWithGoogleIdToken(
      googleIdToken = idToken,
      environment = environment,
      platformLabel = platformName,
    )
    if (result is AppResult.Success) {
      activeSession = result.value
    }
    return result
  }

  private fun captureGoogleIdTokenViaLoopback(clientId: String): String {
    ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { serverSocket ->
      serverSocket.soTimeout = 90_000
      val port = serverSocket.localPort
      val redirectUri = "http://127.0.0.1:$port/callback"
      val nonce = UUID.randomUUID().toString()
      val state = UUID.randomUUID().toString()

      val authUrl = buildString {
        append("https://accounts.google.com/o/oauth2/v2/auth")
        append("?client_id=").append(encode(clientId))
        append("&redirect_uri=").append(encode(redirectUri))
        append("&response_type=id_token")
        append("&scope=").append(encode("openid email profile"))
        append("&nonce=").append(encode(nonce))
        append("&state=").append(encode(state))
        append("&prompt=select_account")
      }

      Desktop.getDesktop().browse(URI(authUrl))

      while (true) {
        serverSocket.accept().use { socket ->
          val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
          val requestLine = reader.readLine() ?: continue
          val path = requestLine.split(" ").getOrNull(1) ?: "/"
          val out = socket.getOutputStream()

          if (path.startsWith("/callback")) {
            val html = """
              <!DOCTYPE html>
              <html><head><title>THSMS Sign-In</title></head>
              <body style="font-family:sans-serif;padding:32px;">
              <h2>Completing THSMS sign-in...</h2>
              <script>
                const hash = window.location.hash.substring(1);
                fetch('/token?' + hash).then(() => {
                  document.body.innerHTML = '<h2>Signed in to THSMS</h2><p>You can close this window and return to THSMS Desktop.</p>';
                });
              </script>
              </body></html>
            """.trimIndent()
            writeHttpResponse(out, html)
          } else if (path.startsWith("/token")) {
            val query = path.substringAfter("?", "")
            val params = parseQuery(query)
            writeHttpResponse(out, "OK")
            val token = params["id_token"]
            if (!token.isNullOrBlank() && params["state"] == state) {
              return token
            }
            val err = params["error"] ?: "Missing id_token in OAuth callback"
            throw IllegalStateException("Google OAuth failed: $err")
          } else {
            writeHttpResponse(out, "THSMS OAuth listener active")
          }
        }
      }
    }
  }

  private fun writeHttpResponse(out: java.io.OutputStream, body: String) {
    val bytes = body.toByteArray(StandardCharsets.UTF_8)
    val headers = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
    out.write(headers.toByteArray(StandardCharsets.UTF_8))
    out.write(bytes)
    out.flush()
  }

  private fun parseQuery(query: String): Map<String, String> =
    query.split("&")
      .mapNotNull { pair ->
        val idx = pair.indexOf('=')
        if (idx <= 0) null
        else {
          val k = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8)
          val v = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8)
          k to v
        }
      }
      .toMap()

  private fun encode(value: String): String =
    URLEncoder.encode(value, StandardCharsets.UTF_8)
}
