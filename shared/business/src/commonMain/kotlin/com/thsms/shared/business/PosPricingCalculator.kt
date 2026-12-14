package com.thsms.shared.business

import com.thsms.shared.domain.model.CartLineItem
import com.thsms.shared.domain.model.PricingTier
import com.thsms.shared.domain.model.Product
import com.thsms.shared.domain.model.SalePaymentInput

data class CartTotals(
  val subtotalCents: Long = 0L,
  val lineDiscountsCents: Long = 0L,
  val orderDiscountCents: Long = 0L,
  val totalDiscountCents: Long = 0L,
  val taxCents: Long = 0L,
  val totalCents: Long = 0L,
  val tenderedCents: Long = 0L,
  val paidCents: Long = 0L,
  val dueCents: Long = 0L,
  val changeCents: Long = 0L,
)

/**
 * Pure exact-integer POS pricing & tender calculator matching server-side Cloud Functions math.
 */
object PosPricingCalculator {
  fun resolveTierUnitPriceCents(product: Product, tier: PricingTier): Long =
    when (tier) {
      PricingTier.WHOLESALE ->
        if (product.wholesalePriceCents > 0L) product.wholesalePriceCents else product.unitPriceCents
      PricingTier.RETAIL -> product.unitPriceCents
    }

  fun computeLineSubtotalCents(qtyScaled: Long, unitPriceCents: Long): Long =
    QuantityFixedPoint.computeValuationCents(qtyScaled, unitPriceCents)

  fun computeLineTotalCents(
    qtyScaled: Long,
    unitPriceCents: Long,
    lineDiscountCents: Long,
  ): Long {
    val subtotal = computeLineSubtotalCents(qtyScaled, unitPriceCents)
    val safeDiscount = lineDiscountCents.coerceIn(0L, subtotal)
    return subtotal - safeDiscount
  }

  fun computeCartTotals(
    lines: List<CartLineItem>,
    orderDiscountCents: Long,
    taxCents: Long,
    payments: List<SalePaymentInput>,
  ): CartTotals {
    var subtotalSum = 0L
    var lineDiscountSum = 0L
    for (line in lines) {
      val lineSub = computeLineSubtotalCents(line.qtyScaled, line.unitPriceCents)
      val clampedDiscount = line.lineDiscountCents.coerceIn(0L, lineSub)
      subtotalSum += lineSub
      lineDiscountSum += clampedDiscount
    }
    val afterLineDiscounts = (subtotalSum - lineDiscountSum).coerceAtLeast(0L)
    val clampedOrderDiscount = orderDiscountCents.coerceIn(0L, afterLineDiscounts)
    val safeTax = taxCents.coerceAtLeast(0L)
    val totalCents = (afterLineDiscounts - clampedOrderDiscount + safeTax).coerceAtLeast(0L)

    val tenderedCents = payments.sumOf { it.amountCents.coerceAtLeast(0L) }
    val paidCents = minOf(tenderedCents, totalCents)
    val dueCents = (totalCents - paidCents).coerceAtLeast(0L)
    val changeCents = (tenderedCents - totalCents).coerceAtLeast(0L)

    return CartTotals(
      subtotalCents = subtotalSum,
      lineDiscountsCents = lineDiscountSum,
      orderDiscountCents = clampedOrderDiscount,
      totalDiscountCents = lineDiscountSum + clampedOrderDiscount,
      taxCents = safeTax,
      totalCents = totalCents,
      tenderedCents = tenderedCents,
      paidCents = paidCents,
      dueCents = dueCents,
      changeCents = changeCents,
    )
  }
}
