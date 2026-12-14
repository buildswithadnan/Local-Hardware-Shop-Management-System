package com.thsms.desktop

import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.core.FirebaseEnvironmentConfig
import com.thsms.shared.core.ThsmsJson
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

object DesktopFirebaseConfigLoader {
  fun load(environment: EnvironmentMode = EnvironmentMode.DEV): FirebaseEnvironmentConfig {
    val googleServices = locateFile("app/google-services.json")
    val appletXml = locateFile("app/src/main/res/values/firebase_applet_config.xml")

    var projectId = FirebaseEnvironmentConfig.DEFAULT_PROJECT_ID
    var webClientId = FirebaseEnvironmentConfig.DEFAULT_WEB_CLIENT_ID
    var webApiKey = ""

    if (googleServices != null) {
      runCatching {
        val root = ThsmsJson.parseToJsonElement(googleServices.readText()).jsonObject
        root["project_info"]?.jsonObject?.get("project_id")?.jsonPrimitive?.content
          ?.takeIf { it.isNotBlank() }?.let { projectId = it }

        val firstClient = root["client"]?.jsonArray?.firstOrNull()?.jsonObject
        firstClient?.get("api_key")?.jsonArray?.firstOrNull()?.jsonObject
          ?.get("current_key")?.jsonPrimitive?.content
          ?.takeIf { it.isNotBlank() }?.let { webApiKey = it }

        val oauthClients = firstClient?.get("oauth_client")?.jsonArray
        oauthClients?.firstOrNull {
          it.jsonObject["client_type"]?.jsonPrimitive?.content == "3"
        }?.jsonObject?.get("client_id")?.jsonPrimitive?.content
          ?.takeIf { it.isNotBlank() }?.let { webClientId = it }
      }
    }

    var databaseId = FirebaseEnvironmentConfig.DEFAULT_FIRESTORE_DATABASE_ID
    if (appletXml != null) {
      runCatching {
        val match = Regex("name=\"firestore_database_id\"[^>]*>([^<]+)<").find(appletXml.readText())
        match?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }?.let {
          databaseId = it
        }
      }
    }

    val envProjectId = envOrProp("THSMS_FIREBASE_PROJECT_ID")?.ifBlank { null } ?: projectId
    val envDbId = envOrProp("THSMS_FIRESTORE_DATABASE_ID")?.ifBlank { null } ?: databaseId
    val envWebClientId = envOrProp("THSMS_GOOGLE_WEB_CLIENT_ID")?.ifBlank { null } ?: webClientId
    val envApiKey = envOrProp("THSMS_FIREBASE_API_KEY")?.ifBlank { null } ?: webApiKey
    val useEmulator = envOrProp("THSMS_USE_FIRESTORE_EMULATOR")?.equals("true", ignoreCase = true) == true
    val emulatorHost = envOrProp("THSMS_FIRESTORE_EMULATOR_HOST")?.ifBlank { null } ?: "127.0.0.1"
    val emulatorPort = envOrProp("THSMS_FIRESTORE_EMULATOR_PORT")?.toIntOrNull() ?: 8085

    return FirebaseEnvironmentConfig(
      environment = environment,
      projectId = envProjectId,
      firestoreDatabaseId = envDbId,
      webClientId = envWebClientId,
      webApiKey = envApiKey,
      useFirestoreEmulator = useEmulator,
      emulatorHost = emulatorHost,
      emulatorPort = emulatorPort,
    )
  }

  private fun envOrProp(key: String): String? =
    System.getProperty(key) ?: System.getenv(key)

  private fun locateFile(relativePath: String): File? {
    val candidates = listOf(
      File(relativePath),
      File("..", relativePath),
    )
    return candidates.firstOrNull { it.exists() && it.isFile }
  }
}
