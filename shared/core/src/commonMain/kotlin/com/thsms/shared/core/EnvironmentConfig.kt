package com.thsms.shared.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class EnvironmentMode(val label: String, val firestoreTag: String) {
  DEV("Development", "DEV"),
  STAGING("Staging", "STAGING"),
  PROD("Production", "PROD");

  companion object {
    fun fromTag(raw: String?): EnvironmentMode =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DEV
  }
}

@Serializable
data class FirebaseEnvironmentConfig(
  val environment: EnvironmentMode = EnvironmentMode.DEV,
  val projectId: String = DEFAULT_PROJECT_ID,
  val firestoreDatabaseId: String = DEFAULT_FIRESTORE_DATABASE_ID,
  val webClientId: String = DEFAULT_WEB_CLIENT_ID,
  val webApiKey: String = "",
  val identityToolkitBaseUrl: String = DEFAULT_IDENTITY_TOOLKIT_URL,
  val secureTokenBaseUrl: String = DEFAULT_SECURE_TOKEN_URL,
  val firestoreRestBaseUrl: String = DEFAULT_FIRESTORE_REST_URL,
  val cloudFunctionsRegion: String = DEFAULT_FUNCTIONS_REGION,
  val cloudFunctionsBaseUrl: String = DEFAULT_FUNCTIONS_URL,
  val useFirestoreEmulator: Boolean = false,
  val emulatorHost: String = "127.0.0.1",
  val emulatorPort: Int = 8085,
  val useFunctionsEmulator: Boolean = false,
  val functionsEmulatorPort: Int = 5001,
) {
  val firestoreDocumentsRootUrl: String
    get() {
      val root = if (useFirestoreEmulator) {
        "http://$emulatorHost:$emulatorPort/v1"
      } else {
        firestoreRestBaseUrl.trimEnd('/')
      }
      return "$root/projects/$projectId/databases/$firestoreDatabaseId/documents"
    }

  fun cloudFunctionUrl(functionName: String): String =
    if (useFunctionsEmulator) {
      "http://$emulatorHost:$functionsEmulatorPort/$projectId/$cloudFunctionsRegion/$functionName"
    } else {
      val base = cloudFunctionsBaseUrl.trimEnd('/')
      if (base.isNotBlank()) {
        "$base/$functionName"
      } else {
        "https://$cloudFunctionsRegion-$projectId.cloudfunctions.net/$functionName"
      }
    }

  companion object {
    const val DEFAULT_PROJECT_ID = "gen-lang-client-0976156949"
    const val DEFAULT_FIRESTORE_DATABASE_ID =
      "ai-studio-android-thsms-afeafc6a-68b1-488b-9485-a2b80f1ab4cd"
    const val DEFAULT_WEB_CLIENT_ID =
      "357992075619-lmaiib3j6hagav6dig0c12nbnihtr68u.apps.googleusercontent.com"
    const val DEFAULT_IDENTITY_TOOLKIT_URL = "https://identitytoolkit.googleapis.com/v1"
    const val DEFAULT_SECURE_TOKEN_URL = "https://securetoken.googleapis.com/v1"
    const val DEFAULT_FIRESTORE_REST_URL = "https://firestore.googleapis.com/v1"
    const val DEFAULT_FUNCTIONS_REGION = "us-central1"
    const val DEFAULT_FUNCTIONS_URL =
      "https://$DEFAULT_FUNCTIONS_REGION-$DEFAULT_PROJECT_ID.cloudfunctions.net"
  }
}

val ThsmsJson: Json = Json {
  ignoreUnknownKeys = true
  encodeDefaults = true
  isLenient = true
}

fun String.toFirestoreSafeId(): String =
  lowercase()
    .replace(Regex("[^a-z0-9_\\-]"), "_")
    .take(120)
    .ifBlank { "doc" }
