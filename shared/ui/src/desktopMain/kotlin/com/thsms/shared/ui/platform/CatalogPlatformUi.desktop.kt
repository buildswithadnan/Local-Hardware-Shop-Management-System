package com.thsms.shared.ui.platform

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import java.io.File
import java.net.URI
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage

@Composable
actual fun PlatformBackHandler(
  enabled: Boolean,
  onBack: () -> Unit,
) {
  // Desktop navigation does not use Android system back gestures.
}

@Composable
actual fun ProductImageThumbnail(
  imageUrl: String?,
  contentDescription: String?,
  modifier: Modifier,
) {
  val clean = imageUrl?.trim().orEmpty()
  val shape = MaterialTheme.shapes.small

  val decodedBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = clean) {
    value = if (clean.isBlank()) {
      null
    } else {
      withContext(Dispatchers.IO) {
        runCatching {
          val bytes = when {
            clean.startsWith("data:image", ignoreCase = true) && clean.contains("base64,") -> {
              Base64.getDecoder().decode(clean.substringAfter("base64,"))
            }
            clean.startsWith("file://", ignoreCase = true) -> {
              File(URI(clean)).readBytes()
            }
            clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true) -> {
              URI(clean).toURL().openStream().use { it.readBytes() }
            }
            else -> null
          }
          bytes?.let { SkiaImage.makeFromEncoded(it).toComposeImageBitmap() }
        }.getOrNull()
      }
    }
  }

  if (decodedBitmap != null) {
    Image(
      bitmap = decodedBitmap!!,
      contentDescription = contentDescription,
      contentScale = ContentScale.Crop,
      modifier = modifier.clip(shape),
    )
  } else {
    Box(
      modifier = modifier
        .clip(shape)
        .background(MaterialTheme.colorScheme.surfaceVariant),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.Filled.Inventory2,
        contentDescription = contentDescription,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(24.dp),
      )
    }
  }
}
