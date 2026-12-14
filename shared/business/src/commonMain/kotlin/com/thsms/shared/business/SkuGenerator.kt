package com.thsms.shared.business

object SkuGenerator {
  fun generate(
    storeCode: String,
    categoryCode: String?,
    brandCode: String?,
    productName: String,
    existingSkus: Set<String> = emptySet(),
  ): String {
    val storeToken = tokenize(storeCode, maxLen = 4).ifBlank { "STR" }
    val catToken = tokenize(categoryCode.orEmpty(), maxLen = 4)
    val brandToken = tokenize(brandCode.orEmpty(), maxLen = 4)
    val nameToken = tokenizeName(productName).ifBlank { "ITEM" }

    val prefixParts = buildList {
      add(storeToken)
      if (catToken.isNotBlank()) add(catToken)
      if (brandToken.isNotBlank()) add(brandToken)
      add(nameToken)
    }
    val prefix = prefixParts.joinToString("-").take(24)

    val normalizedExisting = existingSkus.map { it.trim().uppercase() }.toSet()
    for (seq in 1..9999) {
      val candidate = "$prefix-${seq.toString().padStart(3, '0')}".take(32)
      if (candidate !in normalizedExisting) {
        return candidate
      }
    }
    return "$prefix-${(productName.hashCode().toUInt() % 100_000u)}".take(32)
  }

  private fun tokenize(raw: String, maxLen: Int): String =
    raw.uppercase()
      .filter { it in 'A'..'Z' || it in '0'..'9' }
      .take(maxLen)

  private fun tokenizeName(productName: String): String {
    val words = productName.uppercase()
      .split(Regex("[^A-Z0-9]+"))
      .filter { it.isNotBlank() }
    return when {
      words.isEmpty() -> "ITEM"
      words.size == 1 -> words[0].take(6)
      else -> words.take(2).joinToString("") { it.take(3) }.take(6)
    }
  }
}
