package com.thsms.shared.business

import com.thsms.shared.domain.model.BarcodeFormat

data class EncodedBarcode(
  val value: String,
  val format: BarcodeFormat,
  val modules: List<Boolean>,
)

object BarcodeEngine {
  private val EAN_L = arrayOf(
    "0001101", "0011001", "0010011", "0111101", "0100011",
    "0110001", "0101111", "0111011", "0110111", "0001011",
  )

  private val EAN_G = arrayOf(
    "0100111", "0110011", "0011011", "0100001", "0011101",
    "0111001", "0000101", "0010001", "0001001", "0010111",
  )

  private val EAN_R = arrayOf(
    "1110010", "1100110", "1101100", "1000010", "1011100",
    "1001110", "1010000", "1000100", "1001000", "1110100",
  )

  private val EAN_FIRST_DIGIT_PARITY = arrayOf(
    "LLLLLL", "LLGLGG", "LLGGLG", "LLGGGL", "LGLLGG",
    "LGGLLG", "LGGGLL", "LGLGLG", "LGLGGL", "LGGLGL",
  )

  // Standard ISO/IEC 15417 Code 128 bar/space widths for codes 0..106.
  private val CODE128_PATTERNS = arrayOf(
    "212222", "222122", "222221", "121223", "121322", "131222", "122213", "122312", "132212", "221213",
    "221312", "231212", "112232", "122132", "122231", "113222", "123122", "123221", "223211", "221132",
    "221231", "213212", "223112", "312131", "311222", "321122", "321221", "312212", "322112", "322211",
    "212123", "212321", "232121", "111323", "131123", "131321", "112313", "132113", "132311", "211313",
    "231113", "231311", "112133", "112331", "132131", "113123", "113321", "133121", "313121", "211331",
    "231131", "213113", "213311", "213131", "311123", "311321", "331121", "312113", "312311", "332111",
    "314111", "221411", "431111", "111224", "111422", "121124", "121421", "141122", "141221", "112214",
    "112412", "122114", "122411", "142112", "142211", "241211", "221114", "413111", "241112", "134111",
    "111242", "121142", "121241", "114212", "124112", "124211", "411212", "421112", "421211", "212141",
    "214121", "412121", "111143", "111341", "131141", "114113", "114311", "411113", "411311", "113141",
    "114131", "311141", "411131", "211412", "211214", "211232", "2331112",
  )

  private const val CODE128_START_B = 104
  private const val CODE128_STOP = 106

  fun normalizeBarcode(raw: String, format: BarcodeFormat): String {
    val trimmed = raw.trim()
    return when (format) {
      BarcodeFormat.EAN_13 -> trimmed.filter { it.isDigit() }
      BarcodeFormat.CODE_128 -> trimmed
    }
  }

  fun autoDetectFormat(raw: String): BarcodeFormat {
    val clean = raw.trim()
    return if (clean.length == 13 && clean.all { it.isDigit() } && isValidEan13(clean)) {
      BarcodeFormat.EAN_13
    } else {
      BarcodeFormat.CODE_128
    }
  }

  fun computeEan13CheckDigit(first12Digits: String): Int {
    require(first12Digits.length == 12 && first12Digits.all { it in '0'..'9' }) {
      "EAN-13 payload must be exactly 12 ASCII digits."
    }
    var sum = 0
    for (i in 0 until 12) {
      val d = first12Digits[i] - '0'
      sum += if (i % 2 == 0) d else d * 3
    }
    return (10 - (sum % 10)) % 10
  }

  fun completeEan13(first12Digits: String): String {
    val digits = first12Digits.filter { it in '0'..'9' }
    require(digits.length == 12) { "Expected 12 digits to compute EAN-13 check digit." }
    return digits + computeEan13CheckDigit(digits).toString()
  }

  fun isValidEan13(code: String): Boolean {
    if (code.length != 13 || !code.all { it in '0'..'9' }) return false
    val expected = computeEan13CheckDigit(code.substring(0, 12))
    return (code[12] - '0') == expected
  }

  fun generateValidEan13(
    storeSeed: String,
    sequenceNumber: Int,
    existingBarcodes: Set<String> = emptySet(),
  ): String {
    val storeHashDigits = storeSeed.uppercase().fold(200) { acc, ch ->
      (acc * 31 + ch.code) and 0x7FFF
    }.let { (200 + (it % 99)).toString().padStart(3, '0') }

    var candidateSeq = sequenceNumber.coerceAtLeast(1)
    repeat(1000) {
      val middle = (candidateSeq % 1_000_000_000).toString().padStart(9, '0')
      val payload12 = (storeHashDigits + middle).take(12)
      val ean13 = completeEan13(payload12)
      if (ean13 !in existingBarcodes) {
        return ean13
      }
      candidateSeq++
    }
    error("Unable to allocate unique EAN-13 barcode.")
  }

  fun isValidCode128(value: String): Boolean {
    val trimmed = value.trim()
    if (trimmed.isEmpty() || trimmed.length > 48) return false
    return trimmed.all { ch -> ch.code in 32..126 }
  }

  fun generateCode128Value(
    storeCode: String,
    sku: String,
    existingBarcodes: Set<String> = emptySet(),
  ): String {
    val cleanStore = storeCode.uppercase().filter { it.isLetterOrDigit() }.take(4).ifBlank { "THS" }
    val cleanSku = sku.uppercase().filter { it.isLetterOrDigit() || it == '-' }.take(24).ifBlank { "ITEM" }
    val base = "$cleanStore-$cleanSku".take(40)
    if (base !in existingBarcodes) return base
    for (suffix in 1..999) {
      val candidate = "${base.take(35)}-$suffix"
      if (candidate !in existingBarcodes) return candidate
    }
    return "${base.take(32)}-${sku.hashCode().toUInt()}"
  }

  fun encodeEan13Modules(code: String): List<Boolean> {
    require(isValidEan13(code)) { "Invalid EAN-13 barcode: $code" }
    val bits = ArrayList<Boolean>(95)
    fun appendBits(pattern: String) {
      for (ch in pattern) bits.add(ch == '1')
    }
    appendBits("101")
    val firstDigit = code[0] - '0'
    val parityMask = EAN_FIRST_DIGIT_PARITY[firstDigit]
    for (i in 1..6) {
      val d = code[i] - '0'
      val pattern = if (parityMask[i - 1] == 'L') EAN_L[d] else EAN_G[d]
      appendBits(pattern)
    }
    appendBits("01010")
    for (i in 7..12) {
      val d = code[i] - '0'
      appendBits(EAN_R[d])
    }
    appendBits("101")
    return bits
  }

  fun encodeCode128Modules(value: String): List<Boolean> {
    require(isValidCode128(value)) { "Invalid Code 128 value: $value" }
    val symbols = ArrayList<Int>(value.length + 4)
    symbols.add(CODE128_START_B)
    var checksum = CODE128_START_B
    value.forEachIndexed { index, ch ->
      val codeValue = ch.code - 32
      symbols.add(codeValue)
      checksum += (index + 1) * codeValue
    }
    symbols.add(checksum % 103)
    symbols.add(CODE128_STOP)

    val bits = ArrayList<Boolean>(symbols.size * 11 + 2)
    symbols.forEach { sym ->
      val widths = CODE128_PATTERNS[sym]
      widths.forEachIndexed { idx, widthChar ->
        val isBar = idx % 2 == 0
        val count = widthChar - '0'
        repeat(count) { bits.add(isBar) }
      }
    }
    return bits
  }

  fun encodeModules(value: String, format: BarcodeFormat): EncodedBarcode? = when (format) {
    BarcodeFormat.EAN_13 -> if (isValidEan13(value)) {
      EncodedBarcode(value = value, format = format, modules = encodeEan13Modules(value))
    } else {
      null
    }
    BarcodeFormat.CODE_128 -> if (isValidCode128(value)) {
      EncodedBarcode(value = value, format = format, modules = encodeCode128Modules(value))
    } else {
      null
    }
  }
}
