package com.thsms.shared.business

import kotlin.math.roundToLong

object PriceFormatter {
  fun formatMinorUnits(cents: Long, currencyCode: String): String {
    val abs = kotlin.math.abs(cents)
    val whole = abs / 100
    val frac = (abs % 100).toString().padStart(2, '0')
    val sign = if (cents < 0) "-" else ""
    return "${currencyCode.uppercase()} $sign$whole.$frac"
  }

  fun formatDecimalOnly(cents: Long): String {
    val abs = kotlin.math.abs(cents)
    val whole = abs / 100
    val frac = (abs % 100).toString().padStart(2, '0')
    val sign = if (cents < 0) "-" else ""
    return "$sign$whole.$frac"
  }

  fun parseToMinorUnits(raw: String): Long? {
    val cleaned = raw.trim().replace(",", "")
    if (cleaned.isEmpty()) return null
    val parsed = cleaned.toDoubleOrNull() ?: return null
    if (parsed < 0.0 || parsed.isNaN() || parsed.isInfinite()) return null
    return (parsed * 100.0).roundToLong()
  }
}
