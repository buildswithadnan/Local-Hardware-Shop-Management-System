package com.thsms.shared.ui.platform

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

@Composable
actual fun PlatformBackHandler(
  enabled: Boolean,
  onBack: () -> Unit,
) {
  BackHandler(enabled = enabled, onBack = onBack)
}

@Composable
actual fun ProductImageThumbnail(
  imageUrl: String?,
  contentDescription: String?,
  modifier: Modifier,
) {
  val clean = imageUrl?.trim().orEmpty()
  val shape = MaterialTheme.shapes.small

  if (clean.startsWith("data:image", ignoreCase = true) && clean.contains("base64,")) {
    val bitmap = remember(clean) {
      runCatching {
        val base64Part = clean.substringAfter("base64,")
        val bytes = Base64.decode(base64Part, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
      }.getOrNull()
    }
    if (bitmap != null) {
      Image(
        bitmap = bitmap,
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = modifier.clip(shape),
      )
      return
    }
  } else if (clean.startsWith("http://", ignoreCase = true) ||
    clean.startsWith("https://", ignoreCase = true) ||
    clean.startsWith("content://", ignoreCase = true) ||
    clean.startsWith("file://", ignoreCase = true)
  ) {
    AsyncImage(
      model = clean,
      contentDescription = contentDescription,
      contentScale = ContentScale.Crop,
      modifier = modifier
        .clip(shape)
        .background(MaterialTheme.colorScheme.surfaceVariant),
    )
    return
  }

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
