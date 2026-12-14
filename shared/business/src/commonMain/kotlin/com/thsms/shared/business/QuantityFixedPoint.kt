package com.thsms.shared.business

import com.thsms.shared.domain.model.UnitOfMeasure
import kotlin.math.abs

/**
 * Fixed-point arithmetic for product quantities with 4 decimal places (SCALE = 10_000).
 * Uses exact base-10 integer scaling and unsigned 128-bit intermediate multiplication so
 * weighted-average cost (WAC) and valuation math have zero floating-point drift across KMP targets.
 */
object QuantityFixedPoint {
  const val DECIMALS: Int = 4
  const val SCALE: Long = 10_000L
  private const val MAX_WHOLE_UNITS: Long = 900_000_000L

  fun parseToScaled(raw: String, allowDecimal: Boolean = true): Long? {
    val parsed = parseSignedToScaled(raw, allowDecimal) ?: return null
    return if (parsed >= 0L) parsed else null
  }

  fun parsePositiveToScaled(raw: String, allowDecimal: Boolean = true): Long? {
    val parsed = parseToScaled(raw, allowDecimal) ?: return null
    return if (parsed > 0L) parsed else null
  }

  fun parseSignedToScaled(raw: String, allowDecimal: Boolean = true): Long? {
    val cleaned = raw.trim().replace(",", "")
    if (cleaned.isEmpty()) return null

    var negative = false
    var body = cleaned
    if (body.startsWith("-")) {
      negative = true
      body = body.substring(1)
    } else if (body.startsWith("+")) {
      body = body.substring(1)
    }
    if (body.isEmpty()) return null

    val parts = body.split('.')
    if (parts.size > 2) return null

    val wholePartStr = parts[0].ifEmpty { "0" }
    val fracPartStr = if (parts.size == 2) parts[1] else ""
    if (!wholePartStr.all { it.isDigit() } || !fracPartStr.all { it.isDigit() }) return null
    if (!allowDecimal && fracPartStr.any { it != '0' }) return null
    if (fracPartStr.length > DECIMALS) return null

    val whole = wholePartStr.toLongOrNull() ?: return null
    if (whole > MAX_WHOLE_UNITS) return null

    val paddedFrac = fracPartStr.padEnd(DECIMALS, '0')
    val frac = if (paddedFrac.isEmpty()) 0L else paddedFrac.toLongOrNull() ?: return null
    val mag = whole * SCALE + frac
    return if (negative) -mag else mag
  }

  fun formatScaled(
    scaled: Long,
    uom: UnitOfMeasure? = null,
    includeUom: Boolean = false,
  ): String {
    val sign = if (scaled < 0L) "-" else ""
    val mag = abs(scaled)
    val whole = mag / SCALE
    val frac = mag % SCALE
    val base = if (frac == 0L) {
      "$sign$whole"
    } else {
      val fracPadded = frac.toString().padStart(DECIMALS, '0').trimEnd('0')
      "$sign$whole.$fracPadded"
    }
    return if (includeUom && uom != null) "$base ${uom.code}" else base
  }

  fun computeValuationCents(onHandScaled: Long, wacCents: Long): Long {
    if (onHandScaled <= 0L || wacCents <= 0L) return 0L
    return mulDivRoundHalfUp(onHandScaled, wacCents, SCALE)
  }

  /**
   * Weighted-average cost calculation using exact fixed-point units:
   *   newWac = roundHalfUp((oldQty * oldWac + addedQty * addedUnitCost) / (oldQty + addedQty))
   */
  fun computeWeightedAverageCostCents(
    oldQtyScaled: Long,
    oldWacCents: Long,
    addedQtyScaled: Long,
    addedUnitCostCents: Long,
  ): Long {
    if (addedQtyScaled <= 0L) return oldWacCents.coerceAtLeast(0L)
    if (oldQtyScaled <= 0L) return addedUnitCostCents.coerceAtLeast(0L)
    val totalQty = oldQtyScaled + addedQtyScaled
    if (totalQty <= 0L) return 0L

    val safeOldWac = oldWacCents.coerceAtLeast(0L)
    val safeAddedCost = addedUnitCostCents.coerceAtLeast(0L)
    val (hi1, lo1) = mulUnsigned128(oldQtyScaled.toULong(), safeOldWac.toULong())
    val (hi2, lo2) = mulUnsigned128(addedQtyScaled.toULong(), safeAddedCost.toULong())
    val (sumHi, sumLo) = addUnsigned128(hi1, lo1, hi2, lo2)
    val divU = totalQty.toULong()
    val halfDiv = divU / 2uL
    val (roundedHi, roundedLo) = addUnsigned128(sumHi, sumLo, 0uL, halfDiv)
    val quotient = divUnsigned128By64(roundedHi, roundedLo, divU)
    return quotient.toLong()
  }

  fun mulDivRoundHalfUp(a: Long, b: Long, divisor: Long): Long {
    require(divisor > 0L) { "Divisor must be positive" }
    if (a == 0L || b == 0L) return 0L
    val negative = (a < 0L) xor (b < 0L)
    val ua = abs(a).toULong()
    val ub = abs(b).toULong()
    val ud = divisor.toULong()
    val (hi, lo) = mulUnsigned128(ua, ub)
    val (rHi, rLo) = addUnsigned128(hi, lo, 0uL, ud / 2uL)
    val q = divUnsigned128By64(rHi, rLo, ud).toLong()
    return if (negative) -q else q
  }

  private fun mulUnsigned128(a: ULong, b: ULong): Pair<ULong, ULong> {
    val aLo = a and 0xFFFF_FFFFuL
    val aHi = a shr 32
    val bLo = b and 0xFFFF_FFFFuL
    val bHi = b shr 32

    val p00 = aLo * bLo
    val p01 = aLo * bHi
    val p10 = aHi * bLo
    val p11 = aHi * bHi

    val mid = (p00 shr 32) + (p01 and 0xFFFF_FFFFuL) + (p10 and 0xFFFF_FFFFuL)
    val lo = (p00 and 0xFFFF_FFFFuL) or (mid shl 32)
    val hi = p11 + (p01 shr 32) + (p10 shr 32) + (mid shr 32)
    return hi to lo
  }

  private fun addUnsigned128(
    hi1: ULong,
    lo1: ULong,
    hi2: ULong,
    lo2: ULong,
  ): Pair<ULong, ULong> {
    val lo = lo1 + lo2
    val carry = if (lo < lo1) 1uL else 0uL
    val hi = hi1 + hi2 + carry
    return hi to lo
  }

  private fun divUnsigned128By64(hi: ULong, lo: ULong, divisor: ULong): ULong {
    if (hi == 0uL) return lo / divisor
    var rem = 0uL
    var quot = 0uL
    for (bit in 127 downTo 0) {
      val nextBit = if (bit >= 64) {
        (hi shr (bit - 64)) and 1uL
      } else {
        (lo shr bit) and 1uL
      }
      val remOverflow = (rem shr 63) != 0uL
      rem = (rem shl 1) or nextBit
      if (remOverflow || rem >= divisor) {
        rem -= divisor
        if (bit < 64) {
          quot = quot or (1uL shl bit)
        }
      }
    }
    return quot
  }
}
