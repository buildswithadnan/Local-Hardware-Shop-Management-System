package com.thsms.shared.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val SlateNavy = Color(0xFF0F172A)
private val SlateInk = Color(0xFF1E293B)
private val AmberOps = Color(0xFFD97706)
private val AmberBright = Color(0xFFF59E0B)
private val AmberSoft = Color(0xFFFEF3C7)
private val EmeraldOk = Color(0xFF059669)
private val EmeraldSoft = Color(0xFFD1FAE5)
private val PorcelainBg = Color(0xFFF8FAFC)
private val SurfaceCardLight = Color(0xFFFFFFFF)
private val SurfaceVariantLight = Color(0xFFE2E8F0)
private val OutlineLight = Color(0xFFCBD5E1)
private val CrimsonErr = Color(0xFFDC2626)
private val CrimsonSoft = Color(0xFFFEE2E2)

private val DarkBg = Color(0xFF0B1120)
private val DarkSurface = Color(0xFF111827)
private val DarkSurfaceVariant = Color(0xFF1E293B)
private val DarkOutline = Color(0xFF334155)
private val LightText = Color(0xFFF8FAFC)
private val MutedDarkText = Color(0xFF94A3B8)

val ThsmsLightColorScheme = lightColorScheme(
  primary = SlateNavy,
  onPrimary = Color.White,
  primaryContainer = AmberSoft,
  onPrimaryContainer = SlateNavy,
  secondary = AmberOps,
  onSecondary = Color.White,
  secondaryContainer = SurfaceVariantLight,
  onSecondaryContainer = SlateInk,
  tertiary = EmeraldOk,
  onTertiary = Color.White,
  tertiaryContainer = EmeraldSoft,
  onTertiaryContainer = SlateNavy,
  background = PorcelainBg,
  onBackground = SlateNavy,
  surface = SurfaceCardLight,
  onSurface = SlateNavy,
  surfaceVariant = SurfaceVariantLight,
  onSurfaceVariant = SlateInk,
  outline = OutlineLight,
  error = CrimsonErr,
  onError = Color.White,
  errorContainer = CrimsonSoft,
  onErrorContainer = CrimsonErr,
)

val ThsmsDarkColorScheme = darkColorScheme(
  primary = AmberBright,
  onPrimary = SlateNavy,
  primaryContainer = SlateInk,
  onPrimaryContainer = AmberSoft,
  secondary = EmeraldOk,
  onSecondary = Color.White,
  secondaryContainer = DarkSurfaceVariant,
  onSecondaryContainer = LightText,
  tertiary = AmberOps,
  onTertiary = Color.White,
  background = DarkBg,
  onBackground = LightText,
  surface = DarkSurface,
  onSurface = LightText,
  surfaceVariant = DarkSurfaceVariant,
  onSurfaceVariant = MutedDarkText,
  outline = DarkOutline,
  error = Color(0xFFF87171),
  onError = SlateNavy,
  errorContainer = Color(0xFF450A0A),
  onErrorContainer = CrimsonSoft,
)

val ThsmsShapes = Shapes(
  extraSmall = RoundedCornerShape(6.dp),
  small = RoundedCornerShape(10.dp),
  medium = RoundedCornerShape(14.dp),
  large = RoundedCornerShape(18.dp),
  extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun ThsmsTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  typography: Typography = Typography(),
  content: @Composable () -> Unit,
) {
  MaterialTheme(
    colorScheme = if (darkTheme) ThsmsDarkColorScheme else ThsmsLightColorScheme,
    typography = typography,
    shapes = ThsmsShapes,
    content = content,
  )
}
