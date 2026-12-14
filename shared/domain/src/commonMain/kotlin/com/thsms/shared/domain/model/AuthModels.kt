package com.thsms.shared.domain.model

import com.thsms.shared.core.EnvironmentMode
import kotlinx.serialization.Serializable

@Serializable
data class AuthUser(
  val uid: String,
  val email: String,
  val displayName: String,
  val photoUrl: String? = null,
  val emailVerified: Boolean = true,
  val providerId: String = "google.com",
)

@Serializable
data class AuthSession(
  val user: AuthUser,
  val idToken: String,
  val refreshToken: String = "",
  val expiresAtEpochMs: Long,
  val environment: EnvironmentMode,
  val platformLabel: String,
  val isRestored: Boolean = false,
) {
  fun isTokenExpiringSoon(nowEpochMs: Long, skewMs: Long = 120_000L): Boolean =
    expiresAtEpochMs <= nowEpochMs + skewMs
}

@Serializable
data class UserProfile(
  val userId: String,
  val email: String,
  val displayName: String,
  val environment: EnvironmentMode = EnvironmentMode.DEV,
  val activeStoreId: String? = null,
  val createdAtEpochMs: Long = 0L,
  val updatedAtEpochMs: Long = 0L,
)
