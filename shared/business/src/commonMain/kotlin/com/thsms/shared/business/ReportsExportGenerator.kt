package com.thsms.shared.business

import com.thsms.shared.domain.model.ReportSection
import com.thsms.shared.domain.model.StoreAnalyticsDashboard
import kotlin.math.roundToInt

/**
 * Pure-Kotlin CSV & multi-page PDF 1.4 report exporter working across both Android
 * and Windows Compose Desktop without external PDF libraries.
 */
object ReportsExportGenerator {

  fun suggestedCsvFileName(storeCode: String, section: ReportSection): String {
    val code = storeCode.lowercase().ifBlank { "store" }
    val slug = section.name.lowercase()
    return "thsms_${code}_${slug}_report.csv"
  }

  fun suggestedPdfFileName(storeCode: String, section: ReportSection): String {
    val code = storeCode.lowercase().ifBlank { "store" }
    val slug = section.name.lowercase()
    return "thsms_${code}_${slug}_report.pdf"
  }

  fun generateCsv(
    dashboard: StoreAnalyticsDashboard,
    section: ReportSection,
  ): String = buildString {
    val cur = dashboard.currencyCode
    when (section) {
      ReportSection.OVERVIEW, ReportSection.SYNC_QUEUE -> {
        appendLine("Section,Metric,Amount_Minor_Units,Formatted_Value,Period")
        val periodLabel = "${dashboard.filter.period.label} (${dashboard.filter.startDate.ifBlank { "Start" }}..${dashboard.filter.endDate.ifBlank { "Now" }})"
        val pnl = dashboard.profitAndLoss
        val sales = dashboard.sales
        appendCsvRow("P&L", "Gross Sales", pnl.grossSalesCents, PriceFormatter.formatMinorUnits(pnl.grossSalesCents, cur), periodLabel)
        appendCsvRow("P&L", "Sales Returns", -pnl.salesReturnsCents, PriceFormatter.formatMinorUnits(-pnl.salesReturnsCents, cur), periodLabel)
        appendCsvRow("P&L", "Net Revenue", pnl.netRevenueCents, PriceFormatter.formatMinorUnits(pnl.netRevenueCents, cur), periodLabel)
        appendCsvRow("P&L", "Net COGS", pnl.netCogsCents, PriceFormatter.formatMinorUnits(pnl.netCogsCents, cur), periodLabel)
        appendCsvRow("P&L", "Gross Profit", pnl.grossProfitCents, PriceFormatter.formatMinorUnits(pnl.grossProfitCents, cur), periodLabel)
        appendCsvRow("P&L", "Operating Expenses", pnl.operatingExpensesCents, PriceFormatter.formatMinorUnits(pnl.operatingExpensesCents, cur), periodLabel)
        appendCsvRow("P&L", "Damaged Stock Losses", pnl.damagedWriteOffLossCents, PriceFormatter.formatMinorUnits(pnl.damagedWriteOffLossCents, cur), periodLabel)
        appendCsvRow("P&L", "Net Profit", pnl.netProfitCents, PriceFormatter.formatMinorUnits(pnl.netProfitCents, cur), periodLabel)
        appendCsvRow("Sales", "Invoices Count", sales.invoiceCount.toLong(), sales.invoiceCount.toString(), periodLabel)
        appendCsvRow("Sales", "Cash Collected", sales.cashCollectedCents, PriceFormatter.formatMinorUnits(sales.cashCollectedCents, cur), periodLabel)
        appendCsvRow("Sales", "Digital Collected", sales.digitalCollectedCents, PriceFormatter.formatMinorUnits(sales.digitalCollectedCents, cur), periodLabel)
        appendCsvRow("Sales", "Credit Outstanding", sales.creditOutstandingCents, PriceFormatter.formatMinorUnits(sales.creditOutstandingCents, cur), periodLabel)
        appendLine()
        appendLine("Date,Invoices,Gross_Sales,Returns,Net_Sales,COGS,Gross_Profit")
        sales.dailyTrend.forEach { d ->
          appendCsvRow(
            d.businessDate,
            d.invoiceCount.toString(),
            PriceFormatter.formatMinorUnits(d.grossSalesCents, cur),
            PriceFormatter.formatMinorUnits(d.returnsCents, cur),
            PriceFormatter.formatMinorUnits(d.netSalesCents, cur),
            PriceFormatter.formatMinorUnits(d.cogsCents, cur),
            PriceFormatter.formatMinorUnits(d.grossProfitCents, cur),
          )
        }
      }

      ReportSection.VALUATION -> {
        appendLine("SKU,Product,Branch,UOM,On_Hand,Damaged,WAC,Cost_Valuation,Retail_Price,Retail_Valuation,Low_Stock")
        dashboard.inventoryValuation.items.forEach { item ->
          appendCsvRow(
            item.sku,
            item.productName,
            item.branchName,
            item.unitOfMeasure.code,
            QuantityFixedPoint.formatScaled(item.onHandScaled, item.unitOfMeasure, false),
            QuantityFixedPoint.formatScaled(item.damagedScaled, item.unitOfMeasure, false),
            PriceFormatter.formatMinorUnits(item.weightedAvgCostCents, cur),
            PriceFormatter.formatMinorUnits(item.costValuationCents, cur),
            PriceFormatter.formatMinorUnits(item.retailUnitPriceCents, cur),
            PriceFormatter.formatMinorUnits(item.retailValuationCents, cur),
            if (item.isLowStock) "LOW" else "OK",
          )
        }
      }

      ReportSection.LOW_STOCK -> {
        appendLine("SKU,Product,Branch,On_Hand,Reorder_Point,Shortage,WAC,Estimated_Restock_Cost")
        dashboard.lowStock.rows.forEach { row ->
          appendCsvRow(
            row.sku,
            row.productName,
            row.branchName,
            QuantityFixedPoint.formatScaled(row.onHandScaled, row.unitOfMeasure, true),
            QuantityFixedPoint.formatScaled(row.reorderPointScaled, row.unitOfMeasure, true),
            QuantityFixedPoint.formatScaled(row.shortageScaled, row.unitOfMeasure, true),
            PriceFormatter.formatMinorUnits(row.weightedAvgCostCents, cur),
            PriceFormatter.formatMinorUnits(row.estimatedRestockCostCents, cur),
          )
        }
      }

      ReportSection.AR_AP -> {
        appendLine("Type,Account_Name,Phone,Open_Docs,Balance_Due,Oldest_Open_Date")
        dashboard.receivables.accounts.forEach { ar ->
          appendCsvRow(
            "RECEIVABLE",
            ar.customerName,
            ar.phone,
            ar.openInvoiceCount.toString(),
            PriceFormatter.formatMinorUnits(ar.outstandingCents, cur),
            ar.oldestOpenInvoiceDate,
          )
        }
        dashboard.payables.accounts.forEach { ap ->
          appendCsvRow(
            "PAYABLE",
            ap.supplierName,
            ap.phone,
            ap.openBillCount.toString(),
            PriceFormatter.formatMinorUnits(ap.payableCents, cur),
            ap.oldestOpenBillDate,
          )
        }
      }

      ReportSection.PRODUCTS -> {
        appendLine("SKU,Product,Category,Gross_Qty,Returned_Qty,Net_Qty,Net_Revenue,Net_COGS,Gross_Profit,Margin_Pct,On_Hand")
        dashboard.productPerformance.rows.forEach { row ->
          appendCsvRow(
            row.sku,
            row.productName,
            row.categoryName,
            QuantityFixedPoint.formatScaled(row.grossUnitsSoldScaled, row.unitOfMeasure, false),
            QuantityFixedPoint.formatScaled(row.returnedUnitsScaled, row.unitOfMeasure, false),
            QuantityFixedPoint.formatScaled(row.netUnitsSoldScaled, row.unitOfMeasure, false),
            PriceFormatter.formatMinorUnits(row.netRevenueCents, cur),
            PriceFormatter.formatMinorUnits(row.netCogsCents, cur),
            PriceFormatter.formatMinorUnits(row.grossProfitCents, cur),
            formatPct(row.marginPercent),
            QuantityFixedPoint.formatScaled(row.currentOnHandScaled, row.unitOfMeasure, false),
          )
        }
      }

      ReportSection.DAILY_CLOSE -> {
        appendLine("Closing_Number,Business_Date,Branch,Opening_Cash,Cash_In,Cash_Out,Expected_Cash,Counted_Cash,Variance,Gross_Sales,Expenses,Closed_By")
        dashboard.dailyClosingSummary.closings.forEach { c ->
          appendCsvRow(
            c.closingNumber,
            c.businessDate,
            c.branchName,
            PriceFormatter.formatMinorUnits(c.openingCashCents, cur),
            PriceFormatter.formatMinorUnits(c.cashInCents, cur),
            PriceFormatter.formatMinorUnits(c.cashOutCents, cur),
            PriceFormatter.formatMinorUnits(c.expectedCashCents, cur),
            PriceFormatter.formatMinorUnits(c.countedCashCents, cur),
            PriceFormatter.formatMinorUnits(c.varianceCents, cur),
            PriceFormatter.formatMinorUnits(c.grossSalesCents, cur),
            PriceFormatter.formatMinorUnits(c.expensesCents, cur),
            c.closedByEmail,
          )
        }
      }
    }
  }.trimEnd()

  fun generateReportPdfBytes(
    dashboard: StoreAnalyticsDashboard,
    section: ReportSection,
  ): ByteArray {
    val lines = buildPdfLines(dashboard, section)
    return renderMultiPagePdf(
      title = "${dashboard.storeName.uppercase()} — ${section.label.uppercase()} REPORT",
      lines = lines,
    )
  }

  private fun buildPdfLines(
    dashboard: StoreAnalyticsDashboard,
    section: ReportSection,
  ): List<String> {
    val cur = dashboard.currencyCode
    val out = mutableListOf<String>()
    val dateRange = "${dashboard.filter.period.label}: ${dashboard.filter.startDate.ifBlank { "Inception" }} to ${dashboard.filter.endDate.ifBlank { "Present" }}"
    out += "Store: ${dashboard.storeName} (${dashboard.storeCode})   |   $dateRange"
    out += "Generated: ${epochMillisToBusinessDate(dashboard.generatedAtEpochMs)}   |   Currency: $cur"
    out += "============================================================================"

    fun appendPnlAndSales() {
      val pnl = dashboard.profitAndLoss
      val s = dashboard.sales
      out += "PROFIT & LOSS & COGS SUMMARY"
      out += "  Gross Sales Revenue:       ${PriceFormatter.formatMinorUnits(pnl.grossSalesCents, cur)}"
      out += "  Less Sales Returns:       -${PriceFormatter.formatMinorUnits(pnl.salesReturnsCents, cur)}"
      out += "  Net Sales Revenue:         ${PriceFormatter.formatMinorUnits(pnl.netRevenueCents, cur)}"
      out += "  Cost of Goods Sold (Net): -${PriceFormatter.formatMinorUnits(pnl.netCogsCents, cur)}"
      out += "  GROSS PROFIT:              ${PriceFormatter.formatMinorUnits(pnl.grossProfitCents, cur)} (${formatPct(pnl.grossMarginPercent)})"
      out += "  Operating Expenses:       -${PriceFormatter.formatMinorUnits(pnl.operatingExpensesCents, cur)}"
      out += "  Damaged Stock Write-Off:  -${PriceFormatter.formatMinorUnits(pnl.damagedWriteOffLossCents, cur)}"
      out += "  NET OPERATING PROFIT:      ${PriceFormatter.formatMinorUnits(pnl.netProfitCents, cur)} (${formatPct(pnl.netMarginPercent)})"
      out += "----------------------------------------------------------------------------"
      out += "SALES CHANNELS & COLLECTIONS"
      out += "  Invoices: ${s.invoiceCount}  |  Avg Ticket: ${PriceFormatter.formatMinorUnits(s.averageOrderValueCents, cur)}  |  Discounts: ${PriceFormatter.formatMinorUnits(s.discountsGivenCents, cur)}"
      out += "  Cash: ${PriceFormatter.formatMinorUnits(s.cashCollectedCents, cur)}  |  Digital: ${PriceFormatter.formatMinorUnits(s.digitalCollectedCents, cur)}  |  Credit Due: ${PriceFormatter.formatMinorUnits(s.creditOutstandingCents, cur)}"
      if (s.dailyTrend.isNotEmpty()) {
        out += "  Daily Trend:"
        s.dailyTrend.take(20).forEach { pt ->
          out += "    ${pt.businessDate}  Inv:${pt.invoiceCount.toString().padStart(3)}  Net:${PriceFormatter.formatMinorUnits(pt.netSalesCents, cur).padStart(12)}  GP:${PriceFormatter.formatMinorUnits(pt.grossProfitCents, cur).padStart(12)}"
        }
      }
      out += "============================================================================"
    }

    fun appendValuationAndLowStock() {
      val v = dashboard.inventoryValuation
      out += "INVENTORY VALUATION"
      out += "  Positions: ${v.totalSkuPositions}  |  Cost Valuation: ${PriceFormatter.formatMinorUnits(v.totalCostValuationCents, cur)}  |  Retail Potential: ${PriceFormatter.formatMinorUnits(v.totalPotentialRetailCents, cur)}"
      v.byBranch.forEach { b ->
        out += "  Branch ${b.branchName.take(22).padEnd(22)} SKUs:${b.skuCount.toString().padStart(4)}  Cost:${PriceFormatter.formatMinorUnits(b.costValuationCents, cur).padStart(12)}  Low:${b.lowStockCount}"
      }
      val ls = dashboard.lowStock
      out += "LOW-STOCK REPORT (${ls.totalLowStockItems} alerts, ${ls.outOfStockCount} out-of-stock)"
      ls.rows.take(25).forEach { r ->
        val oh = QuantityFixedPoint.formatScaled(r.onHandScaled, r.unitOfMeasure, true)
        val rp = QuantityFixedPoint.formatScaled(r.reorderPointScaled, r.unitOfMeasure, true)
        out += "  ${r.sku.take(14).padEnd(15)} ${r.productName.take(22).padEnd(23)} OH:$oh  Min:$rp  Restock:${PriceFormatter.formatMinorUnits(r.estimatedRestockCostCents, cur)}"
      }
      out += "============================================================================"
    }

    fun appendArAp() {
      val ar = dashboard.receivables
      val ap = dashboard.payables
      out += "ACCOUNTS RECEIVABLE: ${PriceFormatter.formatMinorUnits(ar.totalReceivableCents, cur)} (${ar.openAccountCount} accounts, ${ar.openInvoiceCount} invoices)"
      out += "  Aging 0-30d: ${PriceFormatter.formatMinorUnits(ar.aging.current0To30Cents, cur)}  |  31-60d: ${PriceFormatter.formatMinorUnits(ar.aging.days31To60Cents, cur)}  |  61+d: ${PriceFormatter.formatMinorUnits(ar.aging.days61PlusCents, cur)}"
      ar.accounts.take(20).forEach { row ->
        out += "  * ${row.customerName.take(26).padEnd(27)} Open:${row.openInvoiceCount}  Due:${PriceFormatter.formatMinorUnits(row.outstandingCents, cur)}"
      }
      out += "ACCOUNTS PAYABLE: ${PriceFormatter.formatMinorUnits(ap.totalPayableCents, cur)} (${ap.openSupplierCount} suppliers, ${ap.openBillCount} bills)"
      out += "  Aging 0-30d: ${PriceFormatter.formatMinorUnits(ap.aging.current0To30Cents, cur)}  |  31-60d: ${PriceFormatter.formatMinorUnits(ap.aging.days31To60Cents, cur)}  |  61+d: ${PriceFormatter.formatMinorUnits(ap.aging.days61PlusCents, cur)}"
      ap.accounts.take(20).forEach { row ->
        out += "  * ${row.supplierName.take(26).padEnd(27)} Open:${row.openBillCount}  Payable:${PriceFormatter.formatMinorUnits(row.payableCents, cur)}"
      }
      out += "============================================================================"
    }

    fun appendProducts() {
      val pp = dashboard.productPerformance
      out += "PRODUCT PERFORMANCE (${pp.soldProductCount} sold / ${pp.activeProductCount} active)"
      pp.rows.take(200).forEach { r ->
        val netQty = QuantityFixedPoint.formatScaled(r.netUnitsSoldScaled, r.unitOfMeasure, false)
        out += "  ${r.sku.take(12).padEnd(13)} ${r.productName.take(22).padEnd(23)} Qty:$netQty  Rev:${PriceFormatter.formatMinorUnits(r.netRevenueCents, cur)}  GP:${PriceFormatter.formatMinorUnits(r.grossProfitCents, cur)} (${formatPct(r.marginPercent)})"
      }
      out += "============================================================================"
    }

    fun appendClosings() {
      val dc = dashboard.dailyClosingSummary
      out += "DAILY REGISTER CLOSINGS (${dc.closingCount} finalized)"
      out += "  Expected Cash: ${PriceFormatter.formatMinorUnits(dc.totalExpectedCashCents, cur)}  |  Counted: ${PriceFormatter.formatMinorUnits(dc.totalCountedCashCents, cur)}  |  Variance: ${PriceFormatter.formatMinorUnits(dc.totalVarianceCents, cur)}"
      dc.closings.take(25).forEach { c ->
        out += "  ${c.businessDate}  ${c.closingNumber.padEnd(14)} ${c.branchName.take(14).padEnd(15)} Exp:${PriceFormatter.formatMinorUnits(c.expectedCashCents, cur)}  Var:${PriceFormatter.formatMinorUnits(c.varianceCents, cur)}"
      }
    }

    when (section) {
      ReportSection.OVERVIEW, ReportSection.SYNC_QUEUE -> {
        appendPnlAndSales()
        appendValuationAndLowStock()
        appendArAp()
        appendClosings()
      }
      ReportSection.VALUATION -> appendValuationAndLowStock()
      ReportSection.LOW_STOCK -> appendValuationAndLowStock()
      ReportSection.AR_AP -> appendArAp()
      ReportSection.PRODUCTS -> appendProducts()
      ReportSection.DAILY_CLOSE -> appendClosings()
    }
    return out
  }

  private fun renderMultiPagePdf(title: String, lines: List<String>): ByteArray {
    val linesPerPage = 46
    val chunks = if (lines.isEmpty()) listOf(emptyList()) else lines.chunked(linesPerPage)
    val pageCount = chunks.size

    // PDF object numbering:
    // 1: Catalog
    // 2: Pages
    // 3: Courier Font
    // 4: Helvetica-Bold Font
    // For each page i (0..pageCount-1): pageObj = 5 + i*2, contentObj = 6 + i*2
    val objects = mutableListOf<String>()
    val pageObjNums = (0 until pageCount).map { 5 + it * 2 }

    objects += "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n"
    objects += "2 0 obj\n<< /Type /Pages /Kids [${pageObjNums.joinToString(" ") { "$it 0 R" }}] /Count $pageCount >>\nendobj\n"
    objects += "3 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Courier >>\nendobj\n"
    objects += "4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold >>\nendobj\n"

    chunks.forEachIndexed { pageIdx, pageLines ->
      val pageObj = 5 + pageIdx * 2
      val contentObj = pageObj + 1
      val stream = buildString {
        appendLine("BT")
        appendLine("/F2 12 Tf")
        appendLine("42 754 Td")
        appendLine("(${escapePdf(title)}) Tj")
        appendLine("/F1 8.5 Tf")
        var yStep = -20
        for (line in pageLines) {
          appendLine("0 $yStep Td")
          appendLine("(${escapePdf(line)}) Tj")
          yStep = -14
        }
        appendLine("ET")
        appendLine("BT /F1 8 Tf 500 24 Td (Page ${pageIdx + 1} of $pageCount) Tj ET")
      }
      val streamBytes = stream.encodeToByteArray()
      objects += "$pageObj 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 3 0 R /F2 4 0 R >> >> /Contents $contentObj 0 R >>\nendobj\n"
      objects += "$contentObj 0 obj\n<< /Length ${streamBytes.size} >>\nstream\n$stream\nendstream\nendobj\n"
    }

    val doc = StringBuilder()
    doc.append("%PDF-1.4\n")
    val offsets = mutableListOf<Int>()
    for (obj in objects) {
      offsets += doc.toString().encodeToByteArray().size
      doc.append(obj)
    }
    val xrefStart = doc.toString().encodeToByteArray().size
    doc.append("xref\n")
    doc.append("0 ${objects.size + 1}\n")
    doc.append("0000000000 65535 f \n")
    for (offset in offsets) {
      doc.append(offset.toString().padStart(10, '0')).append(" 00000 n \n")
    }
    doc.append("trailer\n")
    doc.append("<< /Size ${objects.size + 1} /Root 1 0 R >>\n")
    doc.append("startxref\n")
    doc.append("$xrefStart\n")
    doc.append("%%EOF\n")
    return doc.toString().encodeToByteArray()
  }

  private fun StringBuilder.appendCsvRow(vararg cols: Any) {
    appendLine(cols.joinToString(",") { quoteCsv(it.toString()) })
  }

  private fun quoteCsv(raw: String): String {
    val clean = raw.replace("\r", " ").replace("\n", " ")
    return if (clean.contains(',') || clean.contains('"')) {
      "\"${clean.replace("\"", "\"\"")}\""
    } else {
      clean
    }
  }

  private fun escapePdf(raw: String): String = buildString {
    for (ch in raw) {
      when {
        ch == '\\' -> append("\\\\")
        ch == '(' -> append("\\(")
        ch == ')' -> append("\\)")
        ch.code in 32..126 -> append(ch)
        else -> append(' ')
      }
    }
  }

  fun formatPct(pct: Double): String {
    val tenths = (pct * 10.0).roundToInt()
    val sign = if (tenths < 0) "-" else ""
    val absT = kotlin.math.abs(tenths)
    return "$sign${absT / 10}.${absT % 10}%"
  }
}
