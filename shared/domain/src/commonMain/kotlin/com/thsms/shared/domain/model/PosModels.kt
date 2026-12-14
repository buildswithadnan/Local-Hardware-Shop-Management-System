package com.thsms.shared.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class PricingTier(val label: String) {
  RETAIL("Retail"),
  WHOLESALE("Wholesale");

  companion object {
    fun fromWire(raw: String?): PricingTier = when (raw?.trim()?.uppercase()) {
      "WHOLESALE" -> WHOLESALE
      else -> RETAIL
    }
  }
}

@Serializable
enum class PaymentMethod(val label: String) {
  CASH("Cash"),
  DIGITAL("Digital");

  companion object {
    fun fromWire(raw: String?): PaymentMethod = when (raw?.trim()?.uppercase()) {
      "DIGITAL", "CARD", "QR", "BANK_TRANSFER", "MOBILE" -> DIGITAL
      else -> CASH
    }
  }
}

@Serializable
enum class PaymentStatus(val label: String) {
  PAID("Paid"),
  PARTIAL("Partial"),
  CREDIT("Credit");

  companion object {
    fun fromWire(raw: String?): PaymentStatus = when (raw?.trim()?.uppercase()) {
      "PARTIAL" -> PARTIAL
      "CREDIT", "UNPAID" -> CREDIT
      else -> PAID
    }
  }
}

@Serializable
data class Customer(
  val id: String,
  val storeId: String,
  val name: String,
  val phone: String = "",
  val email: String = "",
  val address: String = "",
  val defaultPricingTier: PricingTier = PricingTier.RETAIL,
  val creditLimitCents: Long = 0L,
  val outstandingBalanceCents: Long = 0L,
  val totalSpentCents: Long = 0L,
  val notes: String = "",
  val isActive: Boolean = true,
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
  val updatedAtEpochMs: Long = 0L,
)

@Serializable
data class CustomerLedgerEntry(
  val id: String,
  val storeId: String,
  val customerId: String,
  val customerName: String,
  val invoiceId: String = "",
  val invoiceNumber: String = "",
  val entryType: String,
  val deltaCents: Long,
  val balanceAfterCents: Long,
  val paymentMethod: String = "",
  val reference: String = "",
  val note: String = "",
  val actorUid: String,
  val actorEmail: String,
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
)

@Serializable
data class SaleLineItem(
  val productId: String,
  val sku: String,
  val productName: String,
  val unitOfMeasure: UnitOfMeasure = UnitOfMeasure.UNIT,
  val pricingTier: PricingTier = PricingTier.RETAIL,
  val qtyScaled: Long,
  val unitPriceCents: Long,
  val lineDiscountCents: Long = 0L,
  val lineSubtotalCents: Long,
  val lineTotalCents: Long,
  val unitCostCents: Long = 0L,
)

@Serializable
data class SalePaymentRecord(
  val id: String,
  val storeId: String,
  val invoiceId: String,
  val invoiceNumber: String,
  val customerId: String? = null,
  val customerName: String = "Walk-in Customer",
  val method: PaymentMethod = PaymentMethod.CASH,
  val amountCents: Long,
  val reference: String = "",
  val note: String = "",
  val actorUid: String,
  val actorEmail: String,
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
)

@Serializable
data class SaleInvoice(
  val id: String,
  val storeId: String,
  val branchId: String,
  val branchName: String,
  val branchCode: String,
  val invoiceNumber: String,
  val sequenceNumber: Long,
  val customerId: String? = null,
  val customerName: String = "Walk-in Customer",
  val customerPhone: String = "",
  val pricingTier: PricingTier = PricingTier.RETAIL,
  val lineItems: List<SaleLineItem> = emptyList(),
  val subtotalCents: Long = 0L,
  val discountCents: Long = 0L,
  val taxCents: Long = 0L,
  val totalCents: Long = 0L,
  val paidCents: Long = 0L,
  val dueCents: Long = 0L,
  val changeCents: Long = 0L,
  val currencyCode: String = "USD",
  val paymentStatus: PaymentStatus = PaymentStatus.PAID,
  val payments: List<SalePaymentInput> = emptyList(),
  val note: String = "",
  val cashierUid: String,
  val cashierEmail: String,
  val idempotencyKey: String,
  val returnedQtyByProduct: Map<String, Long> = emptyMap(),
  val returnedTotalCents: Long = 0L,
  val memberUids: List<String> = emptyList(),
  val createdAtEpochMs: Long = 0L,
  val updatedAtEpochMs: Long = 0L,
)

@Serializable
data class SaleLineInput(
  val productId: String,
  val pricingTier: PricingTier = PricingTier.RETAIL,
  val qtyScaled: Long,
  val unitPriceCents: Long,
  val lineDiscountCents: Long = 0L,
)

@Serializable
data class SalePaymentInput(
  val method: PaymentMethod,
  val amountCents: Long,
  val reference: String = "",
)

@Serializable
data class CreateSaleRequest(
  val branchId: String,
  val customerId: String? = null,
  val pricingTier: PricingTier = PricingTier.RETAIL,
  val lines: List<SaleLineInput>,
  val orderDiscountCents: Long = 0L,
  val taxCents: Long = 0L,
  val payments: List<SalePaymentInput> = emptyList(),
  val allowCredit: Boolean = false,
  val note: String = "",
  val idempotencyKey: String,
)

@Serializable
data class PosSyncSnapshot(
  val customers: List<Customer> = emptyList(),
  val invoices: List<SaleInvoice> = emptyList(),
  val payments: List<SalePaymentRecord> = emptyList(),
  val ledgerEntries: List<CustomerLedgerEntry> = emptyList(),
)

data class CartLineItem(
  val product: Product,
  val unitOfMeasure: UnitOfMeasure,
  val availableOnHandScaled: Long,
  val qtyScaled: Long,
  val pricingTier: PricingTier,
  val unitPriceCents: Long,
  val lineDiscountCents: Long = 0L,
)
