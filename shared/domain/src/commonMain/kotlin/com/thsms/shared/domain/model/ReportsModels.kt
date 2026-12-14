package com.thsms.shared.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class ReportPeriod(val label: String, val daysBack: Int?) {
  TODAY("Today", 0),
  LAST_7_DAYS("Last 7 Days", 6),
  LAST_30_DAYS("Last 30 Days", 29),
  ALL_TIME("All Time", null);
}

@Serializable
enum class ReportSection(val label: String) {
  OVERVIEW("P&L & Sales"),
  VALUATION("Valuation"),
  LOW_STOCK("Low Stock"),
  AR_AP("AR & AP"),
  PRODUCTS("Products"),
  DAILY_CLOSE("Daily Closing"),
  SYNC_QUEUE("Sync & Offline"),
}

@Serializable
data class DateRangeFilter(
  val period: ReportPeriod = ReportPeriod.LAST_30_DAYS,
  val startDate: String = "",
  val endDate: String = "",
  val branchId: String? = null,
)

@Serializable
data class DailySalesPoint(
  val businessDate: String,
  val invoiceCount: Int,
  val grossSalesCents: Long,
  val returnsCents: Long,
  val netSalesCents: Long,
  val cogsCents: Long,
  val grossProfitCents: Long,
)

@Serializable
data class SalesAnalyticsReport(
  val currencyCode: String = "USD",
  val startDate: String = "",
  val endDate: String = "",
  val invoiceCount: Int = 0,
  val returnCount: Int = 0,
  val grossSalesCents: Long = 0L,
  val discountsGivenCents: Long = 0L,
  val taxCollectedCents: Long = 0L,
  val salesReturnsCents: Long = 0L,
  val netSalesCents: Long = 0L,
  val averageOrderValueCents: Long = 0L,
  val cashCollectedCents: Long = 0L,
  val digitalCollectedCents: Long = 0L,
  val creditOutstandingCents: Long = 0L,
  val retailSalesCents: Long = 0L,
  val wholesaleSalesCents: Long = 0L,
  val dailyTrend: List<DailySalesPoint> = emptyList(),
)

@Serializable
data class ProfitAndLossReport(
  val currencyCode: String = "USD",
  val grossSalesCents: Long = 0L,
  val salesReturnsCents: Long = 0L,
  val netRevenueCents: Long = 0L,
  val grossCogsCents: Long = 0L,
  val returnedCogsCreditCents: Long = 0L,
  val netCogsCents: Long = 0L,
  val grossProfitCents: Long = 0L,
  val grossMarginPercent: Double = 0.0,
  val operatingExpensesCents: Long = 0L,
  val damagedWriteOffLossCents: Long = 0L,
  val netProfitCents: Long = 0L,
  val netMarginPercent: Double = 0.0,
  val expensesByCategory: Map<ExpenseCategory, Long> = emptyMap(),
)

@Serializable
data class BranchValuationBreakdown(
  val branchId: String,
  val branchName: String,
  val skuCount: Int,
  val onHandScaled: Long,
  val damagedScaled: Long,
  val costValuationCents: Long,
  val retailValuationCents: Long,
  val lowStockCount: Int,
)

@Serializable
data class InventoryValuationItemRow(
  val productId: String,
  val sku: String,
  val productName: String,
  val branchId: String,
  val branchName: String,
  val unitOfMeasure: UnitOfMeasure,
  val onHandScaled: Long,
  val damagedScaled: Long,
  val weightedAvgCostCents: Long,
  val costValuationCents: Long,
  val retailUnitPriceCents: Long,
  val retailValuationCents: Long,
  val isLowStock: Boolean,
)

@Serializable
data class InventoryValuationReport(
  val currencyCode: String = "USD",
  val totalSkuPositions: Int = 0,
  val totalOnHandScaled: Long = 0L,
  val totalDamagedScaled: Long = 0L,
  val totalCostValuationCents: Long = 0L,
  val totalPotentialRetailCents: Long = 0L,
  val unrealizedMarginCents: Long = 0L,
  val lowStockCount: Int = 0,
  val byBranch: List<BranchValuationBreakdown> = emptyList(),
  val items: List<InventoryValuationItemRow> = emptyList(),
)

@Serializable
data class LowStockReportRow(
  val productId: String,
  val sku: String,
  val productName: String,
  val branchId: String,
  val branchName: String,
  val unitOfMeasure: UnitOfMeasure,
  val onHandScaled: Long,
  val reorderPointScaled: Long,
  val shortageScaled: Long,
  val weightedAvgCostCents: Long,
  val estimatedRestockCostCents: Long,
)

@Serializable
data class LowStockReport(
  val currencyCode: String = "USD",
  val totalLowStockItems: Int = 0,
  val outOfStockCount: Int = 0,
  val totalEstimatedRestockCostCents: Long = 0L,
  val rows: List<LowStockReportRow> = emptyList(),
)

@Serializable
data class AgingBuckets(
  val current0To30Cents: Long = 0L,
  val days31To60Cents: Long = 0L,
  val days61PlusCents: Long = 0L,
) {
  val totalCents: Long
    get() = current0To30Cents + days31To60Cents + days61PlusCents
}

@Serializable
data class ReceivableAccountRow(
  val customerId: String,
  val customerName: String,
  val phone: String,
  val openInvoiceCount: Int,
  val outstandingCents: Long,
  val creditLimitCents: Long,
  val oldestOpenInvoiceDate: String,
)

@Serializable
data class ReceivablesReport(
  val currencyCode: String = "USD",
  val totalReceivableCents: Long = 0L,
  val openAccountCount: Int = 0,
  val openInvoiceCount: Int = 0,
  val aging: AgingBuckets = AgingBuckets(),
  val accounts: List<ReceivableAccountRow> = emptyList(),
)

@Serializable
data class PayableAccountRow(
  val supplierId: String,
  val supplierName: String,
  val phone: String,
  val openBillCount: Int,
  val payableCents: Long,
  val totalPurchasedCents: Long,
  val oldestOpenBillDate: String,
)

@Serializable
data class PayablesReport(
  val currencyCode: String = "USD",
  val totalPayableCents: Long = 0L,
  val openSupplierCount: Int = 0,
  val openBillCount: Int = 0,
  val aging: AgingBuckets = AgingBuckets(),
  val accounts: List<PayableAccountRow> = emptyList(),
)

@Serializable
data class ProductPerformanceRow(
  val productId: String,
  val sku: String,
  val productName: String,
  val categoryName: String,
  val unitOfMeasure: UnitOfMeasure,
  val grossUnitsSoldScaled: Long,
  val returnedUnitsScaled: Long,
  val netUnitsSoldScaled: Long,
  val grossRevenueCents: Long,
  val netRevenueCents: Long,
  val netCogsCents: Long,
  val grossProfitCents: Long,
  val marginPercent: Double,
  val currentOnHandScaled: Long,
)

@Serializable
data class ProductPerformanceReport(
  val currencyCode: String = "USD",
  val activeProductCount: Int = 0,
  val soldProductCount: Int = 0,
  val topRevenueProduct: String = "",
  val rows: List<ProductPerformanceRow> = emptyList(),
)

@Serializable
data class DailyClosingSummaryReport(
  val currencyCode: String = "USD",
  val closingCount: Int = 0,
  val totalExpectedCashCents: Long = 0L,
  val totalCountedCashCents: Long = 0L,
  val totalVarianceCents: Long = 0L,
  val totalGrossSalesCents: Long = 0L,
  val totalReturnsCents: Long = 0L,
  val totalExpensesCents: Long = 0L,
  val closings: List<DailyClosingRecord> = emptyList(),
)

@Serializable
data class StoreAnalyticsDashboard(
  val storeName: String = "",
  val storeCode: String = "",
  val currencyCode: String = "USD",
  val filter: DateRangeFilter = DateRangeFilter(),
  val generatedAtEpochMs: Long = 0L,
  val sales: SalesAnalyticsReport = SalesAnalyticsReport(),
  val profitAndLoss: ProfitAndLossReport = ProfitAndLossReport(),
  val inventoryValuation: InventoryValuationReport = InventoryValuationReport(),
  val lowStock: LowStockReport = LowStockReport(),
  val receivables: ReceivablesReport = ReceivablesReport(),
  val payables: PayablesReport = PayablesReport(),
  val productPerformance: ProductPerformanceReport = ProductPerformanceReport(),
  val dailyClosingSummary: DailyClosingSummaryReport = DailyClosingSummaryReport(),
)
