package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.example.firebase.AndroidFirebaseAuthGateway
import com.example.hardware.AndroidBarcodeScannerSheet
import com.example.hardware.AndroidCatalogPlatformActions
import com.example.ui.theme.AppTypography
import com.thsms.shared.business.ThsmsCatalogCoordinator
import com.thsms.shared.business.ThsmsFinanceCoordinator
import com.thsms.shared.business.ThsmsInventoryCoordinator
import com.thsms.shared.business.ThsmsPosCoordinator
import com.thsms.shared.business.ThsmsReportsCoordinator
import com.thsms.shared.business.ThsmsSessionCoordinator
import com.thsms.shared.business.ThsmsSyncCoordinator
import com.thsms.shared.ui.ThsmsRootApp
import org.koin.android.ext.android.inject

class MainActivity : ComponentActivity() {
  private val authGateway: AndroidFirebaseAuthGateway by inject()
  private val coordinator: ThsmsSessionCoordinator by inject()
  private val posCoordinator: ThsmsPosCoordinator by inject()
  private val catalogCoordinator: ThsmsCatalogCoordinator by inject()
  private val inventoryCoordinator: ThsmsInventoryCoordinator by inject()
  private val financeCoordinator: ThsmsFinanceCoordinator by inject()
  private val reportsCoordinator: ThsmsReportsCoordinator by inject()
  private val syncCoordinator: ThsmsSyncCoordinator by inject()

  private var activeScanCallback by mutableStateOf<((String) -> Unit)?>(null)
  private lateinit var platformActions: AndroidCatalogPlatformActions

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    authGateway.attachActivity(this)

    platformActions = AndroidCatalogPlatformActions(
      activity = this,
      onRequestCameraScan = { callback ->
        activeScanCallback = callback
      },
    )

    setContent {
      Box(modifier = Modifier.fillMaxSize()) {
        ThsmsRootApp(
          coordinator = coordinator,
          posCoordinator = posCoordinator,
          catalogCoordinator = catalogCoordinator,
          inventoryCoordinator = inventoryCoordinator,
          financeCoordinator = financeCoordinator,
          reportsCoordinator = reportsCoordinator,
          syncCoordinator = syncCoordinator,
          platformActions = platformActions,
          typography = AppTypography,
        )

        activeScanCallback?.let { callback ->
          AndroidBarcodeScannerSheet(
            onBarcodeDetected = { code ->
              activeScanCallback = null
              callback(code)
            },
            onDismiss = { activeScanCallback = null },
          )
        }
      }
    }
  }

  override fun onDestroy() {
    authGateway.detachActivity(this)
    super.onDestroy()
  }
}
