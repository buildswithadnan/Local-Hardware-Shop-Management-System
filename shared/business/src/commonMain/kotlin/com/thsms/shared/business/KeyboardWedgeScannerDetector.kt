package com.thsms.shared.business

/**
 * Pure-Kotlin keyboard-wedge barcode scanner state machine.
 * Distinguishes rapid HID scanner keystroke bursts (typically 2–40ms/char)
 * terminated by Enter/Tab from normal human typing, while also supporting
 * dedicated scanner-focused input commits.
 */
class KeyboardWedgeScannerDetector(
  private val maxInterKeyDelayMs: Long = 90L,
  private val minBarcodeLength: Int = 4,
) {
  private val buffer = StringBuilder()
  private var lastKeyTimeMs: Long = 0L

  fun onCharacter(char: Char, timestampMs: Long): String? {
    if (char == '\n' || char == '\r' || char == '\t') {
      return flushIfValid(timestampMs)
    }
    if (char.code < 32 || char.code > 126) {
      return null
    }
    if (lastKeyTimeMs != 0L && (timestampMs - lastKeyTimeMs) > maxInterKeyDelayMs) {
      buffer.clear()
    }
    buffer.append(char)
    lastKeyTimeMs = timestampMs
    return null
  }

  fun onTerminator(timestampMs: Long): String? = flushIfValid(timestampMs)

  fun reset() {
    buffer.clear()
    lastKeyTimeMs = 0L
  }

  private fun flushIfValid(timestampMs: Long): String? {
    val withinBurst = lastKeyTimeMs != 0L && (timestampMs - lastKeyTimeMs) <= (maxInterKeyDelayMs * 2)
    val scanned = buffer.toString().trim()
    buffer.clear()
    lastKeyTimeMs = 0L
    return if (withinBurst && scanned.length >= minBarcodeLength) scanned else null
  }
}
