package com.thsms.shared.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thsms.shared.business.PriceFormatter
import com.thsms.shared.business.QuantityFixedPoint
import com.thsms.shared.business.ReportsExportGenerator
import com.thsms.shared.domain.model.AgingBuckets
import com.thsms.shared.domain.model.StoreAnalyticsDashboard

@Composable
fun ReportsOverviewSection(
  dashboard: StoreAnalyticsDashboard,
  modifier: Modifier = Modifier,
) {
  val cur = dashboard.currencyCode
  val pnl = dashboard.profitAndLoss
  val sales = dashboard.sales
  val maxDailyNet = (sales.dailyTrend.maxOfOrNull { it.netSalesCents } ?: 0L).coerceAtLeast(1L)

  LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = modifier.fillMaxSize()) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("reports_pnl_card"),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "Profit & Loss Statement",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
          )
          ReportMetricRow("Gross Sales Revenue", PriceFormatter.formatMinorUnits(pnl.grossSalesCents, cur))
          ReportMetricRow("Less Sales Returns", "-${PriceFormatter.formatMinorUnits(pnl.salesReturnsCents, cur)}")
          ReportMetricRow("Net Revenue", PriceFormatter.formatMinorUnits(pnl.netRevenueCents, cur), bold = true)
          ReportMetricRow("Net Cost of Goods Sold (COGS)", "-${PriceFormatter.formatMinorUnits(pnl.netCogsCents, cur)}")
          HorizontalDivider()
          ReportMetricRow(
            label = "Gross Profit (${ReportsExportGenerator.formatPct(pnl.grossMarginPercent)})",
            value = PriceFormatter.formatMinorUnits(pnl.grossProfitCents, cur),
            bold = true,
          )
          ReportMetricRow("Operating Expenses", "-${PriceFormatter.formatMinorUnits(pnl.operatingExpensesCents, cur)}")
          ReportMetricRow("Damaged Stock Write-Off", "-${PriceFormatter.formatMinorUnits(pnl.damagedWriteOffLossCents, cur)}")
          HorizontalDivider()
          ReportMetricRow(
            label = "Net Operating Profit (${ReportsExportGenerator.formatPct(pnl.netMarginPercent)})",
            value = PriceFormatter.formatMinorUnits(pnl.netProfitCents, cur),
            bold = true,
            isNegativeHighlight = pnl.netProfitCents < 0L,
            isPositiveHighlight = pnl.netProfitCents > 0L,
          )
        }
      }
    }

    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("reports_channels_card"),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "Sales Channels & Collections (${sales.invoiceCount} invoices)",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
          )
          ReportMetricRow("Average Order Value", PriceFormatter.formatMinorUnits(sales.averageOrderValueCents, cur))
          ReportMetricRow("Discounts Applied", PriceFormatter.formatMinorUnits(sales.discountsGivenCents, cur))
          ReportMetricRow("Tax Collected", PriceFormatter.formatMinorUnits(sales.taxCollectedCents, cur))
          HorizontalDivider()
          ReportMetricRow("Cash Collected", PriceFormatter.formatMinorUnits(sales.cashCollectedCents, cur))
          ReportMetricRow("Digital Payments", PriceFormatter.formatMinorUnits(sales.digitalCollectedCents, cur))
          ReportMetricRow("Credit Due (Open AR)", PriceFormatter.formatMinorUnits(sales.creditOutstandingCents, cur))
          HorizontalDivider()
          ReportMetricRow("Retail Channel", PriceFormatter.formatMinorUnits(sales.retailSalesCents, cur))
          ReportMetricRow("Wholesale Channel", PriceFormatter.formatMinorUnits(sales.wholesaleSalesCents, cur))
        }
      }
    }

    if (pnl.expensesByCategory.isNotEmpty()) {
      item {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth().testTag("reports_expenses_card"),
        ) {
          Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Expenses by Category", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            pnl.expensesByCategory.entries.sortedByDescending { it.value }.forEach { (cat, amt) ->
              ReportMetricRow(cat.label, PriceFormatter.formatMinorUnits(amt, cur))
            }
          }
        }
      }
    }

    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("reports_daily_trend_card"),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Daily Sales & Margin Trend", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
          if (sales.dailyTrend.isEmpty()) {
            Text(
              text = "No posted invoices in the selected period.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          } else {
            sales.dailyTrend.forEach { day ->
              val ratio = (day.netSalesCents.coerceAtLeast(0L).toFloat() / maxDailyNet.toFloat()).coerceIn(0.04f, 1f)
              Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                  Text("${day.businessDate} (${day.invoiceCount} inv)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                  Text(
                    text = "Net ${PriceFormatter.formatMinorUnits(day.netSalesCents, cur)} • GP ${PriceFormatter.formatMinorUnits(day.grossProfitCents, cur)}",
                    style = MaterialTheme.typography.labelMedium,
                  )
                }
                Box(
                  modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(MaterialTheme.shapes.extraSmall)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                  Box(
                    modifier = Modifier
                      .fillMaxWidth(ratio)
                      .height(8.dp)
                      .clip(MaterialTheme.shapes.extraSmall)
                      .background(MaterialTheme.colorScheme.secondary),
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
fun ReportsValuationSection(
  dashboard: StoreAnalyticsDashboard,
  modifier: Modifier = Modifier,
) {
  val cur = dashboard.currencyCode
  val valReport = dashboard.inventoryValuation
  LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = modifier.fillMaxSize()) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("reports_valuation_summary_card"),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Inventory Valuation (WAC)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          ReportMetricRow("Active Stock Positions", valReport.totalSkuPositions.toString())
          ReportMetricRow("Cost Valuation (On-Hand)", PriceFormatter.formatMinorUnits(valReport.totalCostValuationCents, cur), bold = true)
          ReportMetricRow("Potential Retail Value", PriceFormatter.formatMinorUnits(valReport.totalPotentialRetailCents, cur))
          ReportMetricRow("Unrealized Gross Margin", PriceFormatter.formatMinorUnits(valReport.unrealizedMarginCents, cur), isPositiveHighlight = valReport.unrealizedMarginCents > 0L)
          ReportMetricRow("Low-Stock Alerts", valReport.lowStockCount.toString(), isNegativeHighlight = valReport.lowStockCount > 0)
        }
      }
    }

    if (valReport.byBranch.isNotEmpty()) {
      item {
        Text("Valuation by Branch", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
      }
      items(valReport.byBranch, key = { it.branchId }) { branch ->
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth().testTag("reports_branch_val_${branch.branchId}"),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
              Text(branch.branchName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
              Text(PriceFormatter.formatMinorUnits(branch.costValuationCents, cur), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            Text(
              text = "${branch.skuCount} SKUs • Retail ${PriceFormatter.formatMinorUnits(branch.retailValuationCents, cur)} • Low Stock: ${branch.lowStockCount}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }

    item {
      Text("SKU Cost & Retail Breakdown (${valReport.items.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
    items(valReport.items, key = { "${it.branchId}_${it.productId}" }) { row ->
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("reports_val_item_${row.productId}"),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
              Text(row.productName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
              Text("${row.sku} • ${row.branchName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (row.isLowStock) {
              Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.extraSmall) {
                Text(
                  text = "LOW STOCK",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onErrorContainer,
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
              }
            }
          }
          ReportMetricRow(
            "On-Hand: ${QuantityFixedPoint.formatScaled(row.onHandScaled, row.unitOfMeasure, true)} @ WAC ${PriceFormatter.formatMinorUnits(row.weightedAvgCostCents, cur)}",
            PriceFormatter.formatMinorUnits(row.costValuationCents, cur),
            bold = true,
          )
        }
      }
    }
  }
}

@Composable
fun ReportsLowStockSection(
  dashboard: StoreAnalyticsDashboard,
  modifier: Modifier = Modifier,
) {
  val cur = dashboard.currencyCode
  val low = dashboard.lowStock
  LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = modifier.fillMaxSize()) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("reports_low_stock_summary_card"),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Reorder & Replenishment Report", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          ReportMetricRow("Items At/Below Reorder Point", low.totalLowStockItems.toString(), isNegativeHighlight = low.totalLowStockItems > 0)
          ReportMetricRow("Out of Stock Items", low.outOfStockCount.toString(), isNegativeHighlight = low.outOfStockCount > 0)
          ReportMetricRow("Estimated Restock Cost (at WAC)", PriceFormatter.formatMinorUnits(low.totalEstimatedRestockCostCents, cur), bold = true)
        }
      }
    }
    if (low.rows.isEmpty()) {
      item {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth()) {
          Text(
            text = "All stock positions are above their configured reorder points.",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(16.dp),
          )
        }
      }
    } else {
      items(low.rows, key = { "${it.branchId}_${it.productId}" }) { row ->
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth().testTag("reports_low_row_${row.productId}"),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
              Text("${row.productName} (${row.sku})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
              Text(row.branchName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ReportMetricRow(
              "On-Hand ${QuantityFixedPoint.formatScaled(row.onHandScaled, row.unitOfMeasure, true)} / Min ${QuantityFixedPoint.formatScaled(row.reorderPointScaled, row.unitOfMeasure, true)}",
              "Short ${QuantityFixedPoint.formatScaled(row.shortageScaled, row.unitOfMeasure, true)}",
              isNegativeHighlight = row.onHandScaled <= 0L,
            )
            ReportMetricRow("Est. Restock Spend", PriceFormatter.formatMinorUnits(row.estimatedRestockCostCents, cur), bold = true)
          }
        }
      }
    }
  }
}

@Composable
fun ReportsArApSection(
  dashboard: StoreAnalyticsDashboard,
  modifier: Modifier = Modifier,
) {
  val cur = dashboard.currencyCode
  val ar = dashboard.receivables
  val ap = dashboard.payables
  LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = modifier.fillMaxSize()) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("reports_receivables_card"),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Accounts Receivable (Customer Credit)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          ReportMetricRow("Total Receivable (${ar.openAccountCount} accounts, ${ar.openInvoiceCount} invoices)", PriceFormatter.formatMinorUnits(ar.totalReceivableCents, cur), bold = true)
          AgingBucketsRow(ar.aging, cur)
        }
      }
    }
    items(ar.accounts, key = { "ar_${it.customerId}" }) { row ->
      Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text(row.customerName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
              "${row.openInvoiceCount} open invoice(s) • Oldest ${row.oldestOpenInvoiceDate.ifBlank { "-" }}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Text(PriceFormatter.formatMinorUnits(row.outstandingCents, cur), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
      }
    }

    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("reports_payables_card"),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Accounts Payable (Supplier Balances)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          ReportMetricRow("Total Payable (${ap.openSupplierCount} suppliers, ${ap.openBillCount} bills)", PriceFormatter.formatMinorUnits(ap.totalPayableCents, cur), bold = true)
          AgingBucketsRow(ap.aging, cur)
        }
      }
    }
    items(ap.accounts, key = { "ap_${it.supplierId}" }) { row ->
      Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text(row.supplierName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
              "${row.openBillCount} open bill(s) • Oldest ${row.oldestOpenBillDate.ifBlank { "-" }}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Text(PriceFormatter.formatMinorUnits(row.payableCents, cur), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
      }
    }
  }
}

@Composable
fun ReportsProductsSection(
  dashboard: StoreAnalyticsDashboard,
  modifier: Modifier = Modifier,
) {
  val cur = dashboard.currencyCode
  val pp = dashboard.productPerformance
  LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = modifier.fillMaxSize()) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("reports_products_summary_card"),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Product Performance & Margin", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          ReportMetricRow("Active Catalog Products", pp.activeProductCount.toString())
          ReportMetricRow("Products Sold in Period", pp.soldProductCount.toString())
          if (pp.topRevenueProduct.isNotBlank()) {
            ReportMetricRow("Top Performer", pp.topRevenueProduct, bold = true)
          }
        }
      }
    }
    items(pp.rows, key = { it.productId }) { row ->
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("reports_product_row_${row.productId}"),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(row.productName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(PriceFormatter.formatMinorUnits(row.netRevenueCents, cur), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
          }
          Text(
            text = "${row.sku} • Sold ${QuantityFixedPoint.formatScaled(row.netUnitsSoldScaled, row.unitOfMeasure, true)} • On Hand ${QuantityFixedPoint.formatScaled(row.currentOnHandScaled, row.unitOfMeasure, true)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          ReportMetricRow(
            "COGS ${PriceFormatter.formatMinorUnits(row.netCogsCents, cur)}",
            "GP ${PriceFormatter.formatMinorUnits(row.grossProfitCents, cur)} (${ReportsExportGenerator.formatPct(row.marginPercent)})",
            isPositiveHighlight = row.grossProfitCents > 0L,
            isNegativeHighlight = row.grossProfitCents < 0L,
          )
        }
      }
    }
  }
}

@Composable
fun ReportsDailyClosingSection(
  dashboard: StoreAnalyticsDashboard,
  modifier: Modifier = Modifier,
) {
  val cur = dashboard.currencyCode
  val dc = dashboard.dailyClosingSummary
  LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = modifier.fillMaxSize()) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("reports_daily_closings_summary_card"),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Daily Register Closing Reports (${dc.closingCount})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          ReportMetricRow("Total Expected Cash", PriceFormatter.formatMinorUnits(dc.totalExpectedCashCents, cur))
          ReportMetricRow("Total Counted Cash", PriceFormatter.formatMinorUnits(dc.totalCountedCashCents, cur))
          ReportMetricRow(
            "Net Cash Variance",
            PriceFormatter.formatMinorUnits(dc.totalVarianceCents, cur),
            bold = true,
            isNegativeHighlight = dc.totalVarianceCents < 0L,
            isPositiveHighlight = dc.totalVarianceCents > 0L,
          )
          HorizontalDivider()
          ReportMetricRow("Gross Sales Across Closings", PriceFormatter.formatMinorUnits(dc.totalGrossSalesCents, cur))
          ReportMetricRow("Returns", PriceFormatter.formatMinorUnits(dc.totalReturnsCents, cur))
          ReportMetricRow("Operating Expenses", PriceFormatter.formatMinorUnits(dc.totalExpensesCents, cur))
        }
      }
    }
    items(dc.closings, key = { it.id }) { closing ->
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("reports_closing_row_${closing.closingNumber}"),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${closing.closingNumber} • ${closing.businessDate}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(closing.branchName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          ReportMetricRow("Expected vs Counted", "${PriceFormatter.formatMinorUnits(closing.expectedCashCents, cur)} / ${PriceFormatter.formatMinorUnits(closing.countedCashCents, cur)}")
          ReportMetricRow(
            "Variance",
            PriceFormatter.formatMinorUnits(closing.varianceCents, cur),
            bold = true,
            isNegativeHighlight = closing.varianceCents < 0L,
          )
        }
      }
    }
  }
}

@Composable
private fun AgingBucketsRow(aging: AgingBuckets, currencyCode: String) {
  Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    AgingChip(label = "0-30d", value = PriceFormatter.formatMinorUnits(aging.current0To30Cents, currencyCode), modifier = Modifier.weight(1f))
    AgingChip(label = "31-60d", value = PriceFormatter.formatMinorUnits(aging.days31To60Cents, currencyCode), modifier = Modifier.weight(1f))
    AgingChip(label = "61+d", value = PriceFormatter.formatMinorUnits(aging.days61PlusCents, currencyCode), modifier = Modifier.weight(1f))
  }
}

@Composable
private fun AgingChip(label: String, value: String, modifier: Modifier = Modifier) {
  Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small, modifier = modifier) {
    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(value, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
    }
  }
}

@Composable
private fun ReportMetricRow(
  label: String,
  value: String,
  bold: Boolean = false,
  isPositiveHighlight: Boolean = false,
  isNegativeHighlight: Boolean = false,
) {
  val valueColor = when {
    isNegativeHighlight -> MaterialTheme.colorScheme.error
    isPositiveHighlight -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.onSurface
  }
  Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodyMedium,
      fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
      modifier = Modifier.weight(1f),
    )
    Spacer(Modifier.width(8.dp))
    Text(
      text = value,
      style = MaterialTheme.typography.bodyMedium,
      fontWeight = if (bold) FontWeight.Bold else FontWeight.SemiBold,
      color = valueColor,
    )
  }
}
