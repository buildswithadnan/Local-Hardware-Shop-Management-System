package com.example.hardware

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors

@OptIn(ExperimentalGetImage::class)
@Composable
fun AndroidBarcodeScannerSheet(
  onBarcodeDetected: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  var hasPermission by remember {
    mutableStateOf(
      ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    )
  }
  var detectedOnce by remember { mutableStateOf(false) }

  val permissionLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestPermission()
  ) { granted ->
    hasPermission = granted
  }

  LaunchedEffect(Unit) {
    if (!hasPermission) {
      permissionLauncher.launch(Manifest.permission.CAMERA)
    }
  }

  BackHandler(onBack = onDismiss)

  Surface(
    color = Color.Black,
    modifier = Modifier
      .fillMaxSize()
      .windowInsetsPadding(WindowInsets.safeDrawing)
      .testTag("android_camera_scanner_overlay"),
  ) {
    Box(modifier = Modifier.fillMaxSize()) {
      if (hasPermission) {
        val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
        val scanner = remember {
          val opts = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(
              Barcode.FORMAT_CODE_128,
              Barcode.FORMAT_EAN_13,
              Barcode.FORMAT_EAN_8,
              Barcode.FORMAT_UPC_A,
              Barcode.FORMAT_QR_CODE,
            )
            .build()
          BarcodeScanning.getClient(opts)
        }

        DisposableEffect(Unit) {
          onDispose {
            runCatching { scanner.close() }
            analysisExecutor.shutdown()
          }
        }

        AndroidView(
          modifier = Modifier.fillMaxSize(),
          factory = { ctx ->
            val previewView = PreviewView(ctx)
            val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
            cameraProviderFuture.addListener(
              {
                val cameraProvider = cameraProviderFuture.get()
                val preview = Preview.Builder().build().apply {
                  setSurfaceProvider(previewView.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                  .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                  .build()
                analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                  val mediaImage = imageProxy.image
                  if (mediaImage != null && !detectedOnce) {
                    val inputImage = InputImage.fromMediaImage(
                      mediaImage,
                      imageProxy.imageInfo.rotationDegrees,
                    )
                    scanner.process(inputImage)
                      .addOnSuccessListener { barcodes ->
                        val rawValue = barcodes.firstNotNullOfOrNull { it.rawValue?.trim() }
                        if (!rawValue.isNullOrBlank() && !detectedOnce) {
                          detectedOnce = true
                          ContextCompat.getMainExecutor(ctx).execute {
                            onBarcodeDetected(rawValue)
                          }
                        }
                      }
                      .addOnCompleteListener {
                        imageProxy.close()
                      }
                  } else {
                    imageProxy.close()
                  }
                }
                runCatching {
                  cameraProvider.unbindAll()
                  cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis,
                  )
                }
              },
              ContextCompat.getMainExecutor(ctx),
            )
            previewView
          },
        )
      } else {
        Column(
          modifier = Modifier
            .align(Alignment.Center)
            .padding(24.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Icon(
            imageVector = Icons.Filled.QrCodeScanner,
            contentDescription = "Camera permission needed",
            tint = Color.White,
            modifier = Modifier.size(48.dp),
          )
          Text(
            text = "Camera Permission Required",
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            fontWeight = FontWeight.Bold,
          )
          Text(
            text = "Grant camera access to scan Code 128 and EAN-13 product barcodes.",
            style = MaterialTheme.typography.bodyMedium,
            color = Color.LightGray,
          )
          Button(
            onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
            modifier = Modifier.height(48.dp),
          ) {
            Text("Grant Camera Access")
          }
        }
      }

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(16.dp)
          .align(Alignment.TopCenter),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Surface(
          color = Color.Black.copy(alpha = 0.65f),
          shape = MaterialTheme.shapes.small,
        ) {
          Text(
            text = "Align Code 128 or EAN-13 barcode",
            color = Color.White,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
          )
        }
        IconButton(
          onClick = onDismiss,
          modifier = Modifier.size(48.dp).testTag("close_camera_scanner_button"),
        ) {
          Icon(Icons.Filled.Close, contentDescription = "Close scanner", tint = Color.White)
        }
      }

      Card(
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
        modifier = Modifier
          .align(Alignment.Center)
          .fillMaxWidth(0.78f)
          .height(140.dp),
      ) {
        Spacer(Modifier.fillMaxSize())
      }
    }
  }
}
