package com.thsms.shared.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SignInWithIdpRequest(
  val postBody: String,
  val requestUri: String = "http://localhost",
  val returnIdpCredential: Boolean = true,
  val returnSecureToken: Boolean = true,
)

@Serializable
data class FirebaseSignInWithIdpResponse(
  val localId: String = "",
  val email: String = "",
  val displayName: String = "",
  val photoUrl: String? = null,
  val idToken: String = "",
  val refreshToken: String = "",
  val expiresIn: String = "3600",
  val emailVerified: Boolean = false,
  val providerId: String = "google.com",
)

@Serializable
data class FirebaseTokenRefreshResponse(
  @SerialName("id_token") val idToken: String = "",
  @SerialName("refresh_token") val refreshToken: String = "",
  @SerialName("expires_in") val expiresIn: String = "3600",
  @SerialName("user_id") val userId: String = "",
)

@Serializable
data class FirebaseAccountLookupRequest(
  val idToken: String,
)

@Serializable
data class FirebaseAccountLookupResponse(
  val users: List<FirebaseLookupUser> = emptyList(),
)

@Serializable
data class FirebaseLookupUser(
  val localId: String = "",
  val email: String = "",
  val displayName: String = "",
  val photoUrl: String? = null,
  val emailVerified: Boolean = false,
)

@Serializable
data class EmailPasswordAuthRequest(
  val email: String,
  val password: String,
  val returnSecureToken: Boolean = true,
)

@Serializable
data class FirebaseEmailPasswordAuthResponse(
  val localId: String = "",
  val email: String = "",
  val displayName: String = "",
  val idToken: String = "",
  val refreshToken: String = "",
  val expiresIn: String = "3600",
  val registered: Boolean = false,
)

@Serializable
data class UpdateProfileRequest(
  val idToken: String,
  val displayName: String,
  val returnSecureToken: Boolean = true,
)

@Serializable
data class SendOobCodeRequest(
  val requestType: String,
  val email: String? = null,
  val idToken: String? = null,
)

@Serializable
data class FirebaseRestErrorEnvelope(
  val error: FirebaseRestErrorBody? = null,
)

@Serializable
data class FirebaseRestErrorBody(
  val code: Int = 0,
  val message: String = "",
  val status: String = "",
)
