package com.thsms.shared.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.thsms.shared.business.BarcodeEngine
import com.thsms.shared.domain.model.BarcodeFormat
import com.thsms.shared.domain.model.BarcodeLabelSpec

@Composable
fun BarcodeCanvasPreview(
  value: String,
  format: BarcodeFormat,
  modifier: Modifier = Modifier,
) {
  val encoded = remember(value, format) { BarcodeEngine.encodeModules(value, format) }

  Surface(
    color = Color.White,
    contentColor = Color.Black,
    shape = MaterialTheme.shapes.small,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    modifier = modifier.testTag("barcode_canvas_preview"),
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
      if (encoded == null) {
        Text(
          text = if (format == BarcodeFormat.EAN_13) {
            "Enter a valid 13-digit GS1 EAN-13 barcode."
          } else {
            "Enter 1–48 ASCII characters for Code 128."
          },
          color = MaterialTheme.colorScheme.error,
          style = MaterialTheme.typography.bodySmall,
        )
      } else {
        Canvas(
          modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .background(Color.White),
        ) {
          val quietModules = 10
          val totalModules = encoded.modules.size + quietModules * 2
          val moduleWidth = size.width / totalModules.toFloat()
          encoded.modules.forEachIndexed { idx, isBar ->
            if (isBar) {
              val x = (idx + quietModules) * moduleWidth
              drawRect(
                color = Color.Black,
                topLeft = Offset(x, 0f),
                size = Size(width = moduleWidth + 0.35f, height = size.height),
              )
            }
          }
        }
        Spacer(Modifier.height(6.dp))
        Text(
          text = encoded.value,
          color = Color.Black,
          style = MaterialTheme.typography.labelLarge.copy(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
          ),
        )
      }
    }
  }
}

@Composable
fun RetailBarcodeLabelCard(
  label: BarcodeLabelSpec,
  modifier: Modifier = Modifier,
) {
  Surface(
    color = Color.White,
    contentColor = Color.Black,
    shape = MaterialTheme.shapes.medium,
    border = BorderStroke(1.5.dp, Color(0xFF1E293B)),
    modifier = modifier.fillMaxWidth().testTag("retail_barcode_label_card"),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = label.storeName.uppercase(),
          color = Color(0xFF475569),
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = label.barcodeFormat.displayName,
          color = Color(0xFF475569),
          style = MaterialTheme.typography.labelSmall,
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = label.productName,
            color = Color.Black,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "SKU: ${label.sku}",
            color = Color(0xFF334155),
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
          )
        }
        Spacer(Modifier.width(12.dp))
        Text(
          text = label.priceFormatted,
          color = Color.Black,
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.ExtraBold,
        )
      }

      HorizontalDivider(color = Color(0xFFCBD5E1))
      BarcodeCanvasPreview(
        value = label.barcode,
        format = label.barcodeFormat,
      )
    }
  }
}
