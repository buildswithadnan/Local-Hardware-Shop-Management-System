package com.thsms.desktop

import com.thsms.shared.core.FirebaseEnvironmentConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopConfigAndDiTest {
  @Test
  fun `desktop loader resolves shared Firebase project and Firestore database ID`() {
    val config = DesktopFirebaseConfigLoader.load()
    assertEquals(FirebaseEnvironmentConfig.DEFAULT_PROJECT_ID, config.projectId)
    assertEquals(FirebaseEnvironmentConfig.DEFAULT_FIRESTORE_DATABASE_ID, config.firestoreDatabaseId)
    assertTrue(config.webClientId.isNotBlank())
    assertTrue(config.webApiKey.isNotBlank())
  }
}
