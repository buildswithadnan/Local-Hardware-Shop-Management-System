package com.thsms.shared.business

import com.thsms.shared.core.currentEpochMillis
import com.thsms.shared.domain.model.AgingBuckets
import com.thsms.shared.domain.model.BranchValuationBreakdown
import com.thsms.shared.domain.model.Customer
import com.thsms.shared.domain.model.DailyClosingRecord
import com.thsms.shared.domain.model.DailyClosingSummaryReport
import com.thsms.shared.domain.model.DailySalesPoint
import com.thsms.shared.domain.model.DateRangeFilter
import com.thsms.shared.domain.model.ExpenseCategory
import com.thsms.shared.domain.model.ExpenseRecord
import com.thsms.shared.domain.model.InventoryBalance
import com.thsms.shared.domain.model.InventoryMovement
import com.thsms.shared.domain.model.InventoryValuationItemRow
import com.thsms.shared.domain.model.InventoryValuationReport
import com.thsms.shared.domain.model.LowStockReport
import com.thsms.shared.domain.model.LowStockReportRow
import com.thsms.shared.domain.model.MovementType
import com.thsms.shared.domain.model.PayableAccountRow
import com.thsms.shared.domain.model.PayablesReport
import com.thsms.shared.domain.model.PaymentMethod
import com.thsms.shared.domain.model.PricingTier
import com.thsms.shared.domain.model.Product
import com.thsms.shared.domain.model.ProductPerformanceReport
import com.thsms.shared.domain.model.ProductPerformanceRow
import com.thsms.shared.domain.model.ProfitAndLossReport
import com.thsms.shared.domain.model.ReceivableAccountRow
import com.thsms.shared.domain.model.ReceivablesReport
import com.thsms.shared.domain.model.ReportPeriod
import com.thsms.shared.domain.model.ReturnItemCondition
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.SalesAnalyticsReport
import com.thsms.shared.domain.model.SalesReturnRecord
import com.thsms.shared.domain.model.Store
import com.thsms.shared.domain.model.StoreAnalyticsDashboard
import com.thsms.shared.domain.model.Supplier
import com.thsms.shared.domain.model.SupplierInvoice
import com.thsms.shared.domain.model.UnitOfMeasure
import kotlin.math.abs
import kotlin.math.roundToLong

object AnalyticsEngine {
  private const val MILLIS_PER_DAY = 86_400_000L

  fun resolveFilterDates(
    period: ReportPeriod,
    nowEpochMs: Long = currentEpochMillis(),
    branchId: String? = null,
  ): DateRangeFilter {
    val endDate = epochMillisToBusinessDate(nowEpochMs)
    val startDate = when (val days = period.daysBack) {
      null -> ""
      else -> epochMillisToBusinessDate((nowEpochMs - days.toLong() * MILLIS_PER_DAY).coerceAtLeast(0L))
    }
    return DateRangeFilter(
      period = period,
      startDate = startDate,
      endDate = if (period == ReportPeriod.ALL_TIME) "" else endDate,
      branchId = branchId,
    )
  }

  fun buildDashboard(
    store: Store,
    filter: DateRangeFilter,
    products: List<Product>,
    balances: List<InventoryBalance>,
    movements: List<InventoryMovement>,
    invoices: List<SaleInvoice>,
    salesReturns: List<SalesReturnRecord>,
    expenses: List<ExpenseRecord>,
    customers: List<Customer>,
    suppliers: List<Supplier>,
    supplierInvoices: List<SupplierInvoice>,
    dailyClosings: List<DailyClosingRecord>,
    nowEpochMs: Long = currentEpochMillis(),
  ): StoreAnalyticsDashboard {
    val productMap = products.associateBy { it.id }
    val invoiceMap = invoices.associateBy { it.id }
    val branchBalancesAll = filter.branchId?.let { bId -> balances.filter { it.branchId == bId } } ?: balances

    val filteredInvoices = invoices.filter { inv ->
      matchesBranch(inv.branchId, filter.branchId) &&
        matchesDate(inv.createdAtEpochMs, null, filter)
    }
    val filteredReturns = salesReturns.filter { ret ->
      matchesBranch(ret.branchId, filter.branchId) &&
        matchesDate(ret.createdAtEpochMs, null, filter)
    }
    val filteredExpenses = expenses.filter { exp ->
      matchesBranch(exp.branchId, filter.branchId) &&
        matchesDate(exp.createdAtEpochMs, null, filter)
    }
    val filteredMovements = movements.filter { mov ->
      matchesBranch(mov.branchId, filter.branchId) &&
        matchesDate(mov.createdAtEpochMs, null, filter)
    }
    val filteredClosings = dailyClosings.filter { cl ->
      matchesBranch(cl.branchId, filter.branchId) &&
        matchesDate(cl.createdAtEpochMs, cl.businessDate, filter)
    }

    val salesReport = computeSalesAnalytics(
      currencyCode = store.currencyCode,
      filter = filter,
      invoices = filteredInvoices,
      returns = filteredReturns,
      productMap = productMap,
      invoiceMap = invoiceMap,
    )

    val pnlReport = computeProfitAndLoss(
      currencyCode = store.currencyCode,
      invoices = filteredInvoices,
      returns = filteredReturns,
      expenses = filteredExpenses,
      movements = filteredMovements,
      productMap = productMap,
      invoiceMap = invoiceMap,
    )

    val valuationReport = computeInventoryValuation(
      currencyCode = store.currencyCode,
      balances = branchBalancesAll,
      productMap = productMap,
    )

    val lowStockReport = computeLowStock(
      currencyCode = store.currencyCode,
      balances = branchBalancesAll,
    )

    val receivablesReport = computeReceivables(
      currencyCode = store.currencyCode,
      customers = customers,
      invoices = if (filter.branchId != null) invoices.filter { it.branchId == filter.branchId } else invoices,
      nowEpochMs = nowEpochMs,
    )

    val payablesReport = computePayables(
      currencyCode = store.currencyCode,
      suppliers = suppliers,
      supplierInvoices = if (filter.branchId != null) supplierInvoices.filter { it.branchId == filter.branchId } else supplierInvoices,
      nowEpochMs = nowEpochMs,
    )

    val performanceReport = computeProductPerformance(
      currencyCode = store.currencyCode,
      products = products,
      balances = branchBalancesAll,
      invoices = filteredInvoices,
      returns = filteredReturns,
      invoiceMap = invoiceMap,
      productMap = productMap,
    )

    val closingSummary = DailyClosingSummaryReport(
      currencyCode = store.currencyCode,
      closingCount = filteredClosings.size,
      totalExpectedCashCents = filteredClosings.sumOf { it.expectedCashCents },
      totalCountedCashCents = filteredClosings.sumOf { it.countedCashCents },
      totalVarianceCents = filteredClosings.sumOf { it.varianceCents },
      totalGrossSalesCents = filteredClosings.sumOf { it.grossSalesCents },
      totalReturnsCents = filteredClosings.sumOf { it.salesReturnsCents },
      totalExpensesCents = filteredClosings.sumOf { it.expensesCents },
      closings = filteredClosings.sortedByDescending { it.createdAtEpochMs },
    )

    return StoreAnalyticsDashboard(
      storeName = store.name,
      storeCode = store.code,
      currencyCode = store.currencyCode,
      filter = filter,
      generatedAtEpochMs = nowEpochMs,
      sales = salesReport,
      profitAndLoss = pnlReport,
      inventoryValuation = valuationReport,
      lowStock = lowStockReport,
      receivables = receivablesReport,
      payables = payablesReport,
      productPerformance = performanceReport,
      dailyClosingSummary = closingSummary,
    )
  }

  private fun computeSalesAnalytics(
    currencyCode: String,
    filter: DateRangeFilter,
    invoices: List<SaleInvoice>,
    returns: List<SalesReturnRecord>,
    productMap: Map<String, Product>,
    invoiceMap: Map<String, SaleInvoice>,
  ): SalesAnalyticsReport {
    val grossSales = invoices.sumOf { it.totalCents }
    val returnsTotal = returns.sumOf { it.totalRefundCents }
    val netSales = grossSales - returnsTotal
    val discounts = invoices.sumOf { inv ->
      inv.discountCents + inv.lineItems.sumOf { it.lineDiscountCents }
    }
    val taxes = invoices.sumOf { it.taxCents }
    val avgTicket = if (invoices.isNotEmpty()) (grossSales.toDouble() / invoices.size).roundToLong() else 0L

    var cashCollected = 0L
    var digitalCollected = 0L
    invoices.forEach { inv ->
      val cashTender = inv.payments.filter { it.method == PaymentMethod.CASH }.sumOf { it.amountCents }
      val digitalTender = inv.payments.filter { it.method == PaymentMethod.DIGITAL }.sumOf { it.amountCents }
      // Deduct change returned from cash collected (net cash kept in register)
      val netCash = (cashTender - inv.changeCents).coerceAtLeast(0L)
      cashCollected += netCash
      digitalCollected += digitalTender
    }
    val creditOutstanding = invoices.sumOf { it.dueCents }
    val retailSales = invoices.filter { it.pricingTier == PricingTier.RETAIL }.sumOf { it.totalCents }
    val wholesaleSales = invoices.filter { it.pricingTier == PricingTier.WHOLESALE }.sumOf { it.totalCents }

    val dates = (invoices.map { epochMillisToBusinessDate(it.createdAtEpochMs) } +
      returns.map { epochMillisToBusinessDate(it.createdAtEpochMs) }).distinct().sortedDescending()

    val trend = dates.map { date ->
      val dayInvoices = invoices.filter { epochMillisToBusinessDate(it.createdAtEpochMs) == date }
      val dayReturns = returns.filter { epochMillisToBusinessDate(it.createdAtEpochMs) == date }
      val dayGross = dayInvoices.sumOf { it.totalCents }
      val dayRet = dayReturns.sumOf { it.totalRefundCents }
      val dayNet = dayGross - dayRet
      val dayGrossCogs = dayInvoices.sumOf { computeInvoiceCogsCents(it, productMap) }
      val dayRetCogs = dayReturns.sumOf { computeReturnedResellableCogsCents(it, invoiceMap, productMap) }
      val dayNetCogs = (dayGrossCogs - dayRetCogs).coerceAtLeast(0L)
      DailySalesPoint(
        businessDate = date,
        invoiceCount = dayInvoices.size,
        grossSalesCents = dayGross,
        returnsCents = dayRet,
        netSalesCents = dayNet,
        cogsCents = dayNetCogs,
        grossProfitCents = dayNet - dayNetCogs,
      )
    }

    return SalesAnalyticsReport(
      currencyCode = currencyCode,
      startDate = filter.startDate,
      endDate = filter.endDate,
      invoiceCount = invoices.size,
      returnCount = returns.size,
      grossSalesCents = grossSales,
      discountsGivenCents = discounts,
      taxCollectedCents = taxes,
      salesReturnsCents = returnsTotal,
      netSalesCents = netSales,
      averageOrderValueCents = avgTicket,
      cashCollectedCents = cashCollected,
      digitalCollectedCents = digitalCollected,
      creditOutstandingCents = creditOutstanding,
      retailSalesCents = retailSales,
      wholesaleSalesCents = wholesaleSales,
      dailyTrend = trend,
    )
  }

  private fun computeProfitAndLoss(
    currencyCode: String,
    invoices: List<SaleInvoice>,
    returns: List<SalesReturnRecord>,
    expenses: List<ExpenseRecord>,
    movements: List<InventoryMovement>,
    productMap: Map<String, Product>,
    invoiceMap: Map<String, SaleInvoice>,
  ): ProfitAndLossReport {
    val grossSales = invoices.sumOf { it.totalCents }
    val returnsTotal = returns.sumOf { it.totalRefundCents }
    val netRevenue = grossSales - returnsTotal

    val grossCogs = invoices.sumOf { computeInvoiceCogsCents(it, productMap) }
    val returnedCogsCredit = returns.sumOf { computeReturnedResellableCogsCents(it, invoiceMap, productMap) }
    val netCogs = (grossCogs - returnedCogsCredit).coerceAtLeast(0L)

    val grossProfit = netRevenue - netCogs
    val grossMarginPct = if (netRevenue > 0L) (grossProfit.toDouble() / netRevenue) * 100.0 else 0.0

    val operatingExpenses = expenses.sumOf { it.amountCents }
    val expensesByCategory = ExpenseCategory.entries
      .associateWith { cat -> expenses.filter { it.category == cat }.sumOf { it.amountCents } }
      .filterValues { it > 0L }

    val damagedLoss = movements
      .filter { it.type == MovementType.DAMAGED || it.type == MovementType.SALES_RETURN_DAMAGED }
      .sumOf { mov ->
        if (mov.totalValueDeltaCents != 0L) abs(mov.totalValueDeltaCents)
        else scaleQtyCost(abs(mov.deltaScaled), mov.unitCostCents)
      }

    val netProfit = grossProfit - operatingExpenses - damagedLoss
    val netMarginPct = if (netRevenue > 0L) (netProfit.toDouble() / netRevenue) * 100.0 else 0.0

    return ProfitAndLossReport(
      currencyCode = currencyCode,
      grossSalesCents = grossSales,
      salesReturnsCents = returnsTotal,
      netRevenueCents = netRevenue,
      grossCogsCents = grossCogs,
      returnedCogsCreditCents = returnedCogsCredit,
      netCogsCents = netCogs,
      grossProfitCents = grossProfit,
      grossMarginPercent = grossMarginPct,
      operatingExpensesCents = operatingExpenses,
      damagedWriteOffLossCents = damagedLoss,
      netProfitCents = netProfit,
      netMarginPercent = netMarginPct,
      expensesByCategory = expensesByCategory,
    )
  }

  private fun computeInventoryValuation(
    currencyCode: String,
    balances: List<InventoryBalance>,
    productMap: Map<String, Product>,
  ): InventoryValuationReport {
    val items = balances.map { bal ->
      val product = productMap[bal.productId]
      val retailPrice = product?.unitPriceCents ?: 0L
      val costVal = if (bal.valuationCents > 0L || bal.onHandScaled == 0L) {
        bal.valuationCents
      } else {
        scaleQtyCost(bal.onHandScaled, bal.weightedAvgCostCents)
      }
      val retailVal = scaleQtyCost(bal.onHandScaled, retailPrice)
      InventoryValuationItemRow(
        productId = bal.productId,
        sku = bal.sku,
        productName = bal.productName,
        branchId = bal.branchId,
        branchName = bal.branchName,
        unitOfMeasure = bal.unitOfMeasure,
        onHandScaled = bal.onHandScaled,
        damagedScaled = bal.damagedScaled,
        weightedAvgCostCents = bal.weightedAvgCostCents,
        costValuationCents = costVal,
        retailUnitPriceCents = retailPrice,
        retailValuationCents = retailVal,
        isLowStock = bal.isLowStock || (bal.reorderPointScaled > 0L && bal.onHandScaled <= bal.reorderPointScaled),
      )
    }.sortedByDescending { it.costValuationCents }

    val byBranch = items.groupBy { it.branchId }.map { (branchId, rows) ->
      BranchValuationBreakdown(
        branchId = branchId,
        branchName = rows.first().branchName,
        skuCount = rows.size,
        onHandScaled = rows.sumOf { it.onHandScaled },
        damagedScaled = rows.sumOf { it.damagedScaled },
        costValuationCents = rows.sumOf { it.costValuationCents },
        retailValuationCents = rows.sumOf { it.retailValuationCents },
        lowStockCount = rows.count { it.isLowStock },
      )
    }.sortedByDescending { it.costValuationCents }

    val totalCost = items.sumOf { it.costValuationCents }
    val totalRetail = items.sumOf { it.retailValuationCents }
    return InventoryValuationReport(
      currencyCode = currencyCode,
      totalSkuPositions = items.size,
      totalOnHandScaled = items.sumOf { it.onHandScaled },
      totalDamagedScaled = items.sumOf { it.damagedScaled },
      totalCostValuationCents = totalCost,
      totalPotentialRetailCents = totalRetail,
      unrealizedMarginCents = totalRetail - totalCost,
      lowStockCount = items.count { it.isLowStock },
      byBranch = byBranch,
      items = items,
    )
  }

  private fun computeLowStock(
    currencyCode: String,
    balances: List<InventoryBalance>,
  ): LowStockReport {
    val rows = balances.filter { bal ->
      bal.isLowStock || (bal.reorderPointScaled > 0L && bal.onHandScaled <= bal.reorderPointScaled) || bal.onHandScaled <= 0L
    }.map { bal ->
      val shortage = (bal.reorderPointScaled - bal.onHandScaled).coerceAtLeast(0L)
      val restockCost = scaleQtyCost(shortage, bal.weightedAvgCostCents)
      LowStockReportRow(
        productId = bal.productId,
        sku = bal.sku,
        productName = bal.productName,
        branchId = bal.branchId,
        branchName = bal.branchName,
        unitOfMeasure = bal.unitOfMeasure,
        onHandScaled = bal.onHandScaled,
        reorderPointScaled = bal.reorderPointScaled,
        shortageScaled = shortage,
        weightedAvgCostCents = bal.weightedAvgCostCents,
        estimatedRestockCostCents = restockCost,
      )
    }.sortedWith(compareByDescending<LowStockReportRow> { it.onHandScaled <= 0L }.thenByDescending { it.shortageScaled })

    return LowStockReport(
      currencyCode = currencyCode,
      totalLowStockItems = rows.size,
      outOfStockCount = rows.count { it.onHandScaled <= 0L },
      totalEstimatedRestockCostCents = rows.sumOf { it.estimatedRestockCostCents },
      rows = rows,
    )
  }

  private fun computeReceivables(
    currencyCode: String,
    customers: List<Customer>,
    invoices: List<SaleInvoice>,
    nowEpochMs: Long,
  ): ReceivablesReport {
    val openInvoices = invoices.filter { it.dueCents > 0L }
    var bucket0To30 = 0L
    var bucket31To60 = 0L
    var bucket61Plus = 0L
    openInvoices.forEach { inv ->
      val ageDays = ((nowEpochMs - inv.createdAtEpochMs).coerceAtLeast(0L)) / MILLIS_PER_DAY
      when {
        ageDays <= 30L -> bucket0To30 += inv.dueCents
        ageDays <= 60L -> bucket31To60 += inv.dueCents
        else -> bucket61Plus += inv.dueCents
      }
    }

    val openInvoicesByCust = openInvoices.groupBy { it.customerId.orEmpty() }
    val customerIds = (customers.filter { it.outstandingBalanceCents > 0L }.map { it.id } +
      openInvoices.mapNotNull { it.customerId }).distinct()

    val accounts = customerIds.mapNotNull { custId ->
      val customer = customers.firstOrNull { it.id == custId }
      val custOpen = openInvoicesByCust[custId].orEmpty()
      val outstanding = customer?.outstandingBalanceCents ?: custOpen.sumOf { it.dueCents }
      if (outstanding <= 0L && custOpen.isEmpty()) return@mapNotNull null
      val oldest = custOpen.minByOrNull { it.createdAtEpochMs }?.createdAtEpochMs?.let(::epochMillisToBusinessDate) ?: ""
      ReceivableAccountRow(
        customerId = custId,
        customerName = customer?.name ?: custOpen.firstOrNull()?.customerName ?: "Customer",
        phone = customer?.phone ?: custOpen.firstOrNull()?.customerPhone ?: "",
        openInvoiceCount = custOpen.size,
        outstandingCents = outstanding.coerceAtLeast(custOpen.sumOf { it.dueCents }),
        creditLimitCents = customer?.creditLimitCents ?: 0L,
        oldestOpenInvoiceDate = oldest,
      )
    }.sortedByDescending { it.outstandingCents }

    val totalAr = maxOf(accounts.sumOf { it.outstandingCents }, bucket0To30 + bucket31To60 + bucket61Plus)
    return ReceivablesReport(
      currencyCode = currencyCode,
      totalReceivableCents = totalAr,
      openAccountCount = accounts.size,
      openInvoiceCount = openInvoices.size,
      aging = AgingBuckets(bucket0To30, bucket31To60, bucket61Plus),
      accounts = accounts,
    )
  }

  private fun computePayables(
    currencyCode: String,
    suppliers: List<Supplier>,
    supplierInvoices: List<SupplierInvoice>,
    nowEpochMs: Long,
  ): PayablesReport {
    val openBills = supplierInvoices.filter { it.dueCents > 0L }
    var bucket0To30 = 0L
    var bucket31To60 = 0L
    var bucket61Plus = 0L
    openBills.forEach { bill ->
      val ageDays = ((nowEpochMs - bill.createdAtEpochMs).coerceAtLeast(0L)) / MILLIS_PER_DAY
      when {
        ageDays <= 30L -> bucket0To30 += bill.dueCents
        ageDays <= 60L -> bucket31To60 += bill.dueCents
        else -> bucket61Plus += bill.dueCents
      }
    }

    val openBySupplier = openBills.groupBy { it.supplierId }
    val supplierIds = (suppliers.filter { it.payableBalanceCents > 0L }.map { it.id } +
      openBills.map { it.supplierId }).distinct()

    val accounts = supplierIds.mapNotNull { supId ->
      val sup = suppliers.firstOrNull { it.id == supId }
      val bills = openBySupplier[supId].orEmpty()
      val payable = sup?.payableBalanceCents ?: bills.sumOf { it.dueCents }
      if (payable <= 0L && bills.isEmpty()) return@mapNotNull null
      val oldest = bills.minByOrNull { it.createdAtEpochMs }?.createdAtEpochMs?.let(::epochMillisToBusinessDate) ?: ""
      PayableAccountRow(
        supplierId = supId,
        supplierName = sup?.name ?: bills.firstOrNull()?.supplierName ?: "Supplier",
        phone = sup?.phone ?: "",
        openBillCount = bills.size,
        payableCents = payable.coerceAtLeast(bills.sumOf { it.dueCents }),
        totalPurchasedCents = sup?.totalPurchasedCents ?: 0L,
        oldestOpenBillDate = oldest,
      )
    }.sortedByDescending { it.payableCents }

    val totalAp = maxOf(accounts.sumOf { it.payableCents }, bucket0To30 + bucket31To60 + bucket61Plus)
    return PayablesReport(
      currencyCode = currencyCode,
      totalPayableCents = totalAp,
      openSupplierCount = accounts.size,
      openBillCount = openBills.size,
      aging = AgingBuckets(bucket0To30, bucket31To60, bucket61Plus),
      accounts = accounts,
    )
  }

  private fun computeProductPerformance(
    currencyCode: String,
    products: List<Product>,
    balances: List<InventoryBalance>,
    invoices: List<SaleInvoice>,
    returns: List<SalesReturnRecord>,
    invoiceMap: Map<String, SaleInvoice>,
    productMap: Map<String, Product>,
  ): ProductPerformanceReport {
    data class Acc(
      val productId: String,
      var sku: String,
      var name: String,
      var categoryName: String,
      var uom: UnitOfMeasure,
      var grossQty: Long = 0L,
      var retQty: Long = 0L,
      var grossRev: Long = 0L,
      var retRev: Long = 0L,
      var grossCogs: Long = 0L,
      var retCogsCredit: Long = 0L,
    )

    val byProduct = mutableMapOf<String, Acc>()
    fun accFor(productId: String, sku: String, name: String, uom: UnitOfMeasure): Acc {
      return byProduct.getOrPut(productId) {
        val p = productMap[productId]
        Acc(
          productId = productId,
          sku = p?.sku ?: sku,
          name = p?.name ?: name,
          categoryName = p?.categoryName ?: "Uncategorized",
          uom = uom,
        )
      }
    }

    invoices.forEach { inv ->
      inv.lineItems.forEach { line ->
        val acc = accFor(line.productId, line.sku, line.productName, line.unitOfMeasure)
        val unitCost = if (line.unitCostCents > 0L) line.unitCostCents else (productMap[line.productId]?.costPriceCents ?: 0L)
        acc.grossQty += line.qtyScaled
        acc.grossRev += line.lineTotalCents
        acc.grossCogs += scaleQtyCost(line.qtyScaled, unitCost)
      }
    }

    returns.forEach { ret ->
      val origInv = invoiceMap[ret.invoiceId]
      ret.lines.forEach { line ->
        val acc = accFor(line.productId, line.sku, line.productName, line.unitOfMeasure)
        acc.retQty += line.qtyScaled
        acc.retRev += line.lineRefundCents
        if (line.condition == ReturnItemCondition.RESELLABLE) {
          val origCost = origInv?.lineItems?.firstOrNull { it.productId == line.productId }?.unitCostCents
            ?.takeIf { it > 0L }
            ?: (productMap[line.productId]?.costPriceCents ?: 0L)
          acc.retCogsCredit += scaleQtyCost(line.qtyScaled, origCost)
        }
      }
    }

    // Also include active catalog products that had 0 sales in period so managers see slow movers
    products.filter { it.isActive }.forEach { prod ->
      accFor(prod.id, prod.sku, prod.name, UnitOfMeasure.UNIT)
    }

    val onHandByProduct = balances.groupBy { it.productId }
      .mapValues { (_, list) -> list.sumOf { it.onHandScaled } }

    val rows = byProduct.values.map { acc ->
      val netQty = (acc.grossQty - acc.retQty).coerceAtLeast(0L)
      val netRev = acc.grossRev - acc.retRev
      val netCogs = (acc.grossCogs - acc.retCogsCredit).coerceAtLeast(0L)
      val grossProfit = netRev - netCogs
      val margin = if (netRev > 0L) (grossProfit.toDouble() / netRev) * 100.0 else 0.0
      ProductPerformanceRow(
        productId = acc.productId,
        sku = acc.sku,
        productName = acc.name,
        categoryName = acc.categoryName,
        unitOfMeasure = acc.uom,
        grossUnitsSoldScaled = acc.grossQty,
        returnedUnitsScaled = acc.retQty,
        netUnitsSoldScaled = netQty,
        grossRevenueCents = acc.grossRev,
        netRevenueCents = netRev,
        netCogsCents = netCogs,
        grossProfitCents = grossProfit,
        marginPercent = margin,
        currentOnHandScaled = onHandByProduct[acc.productId]
          ?: ((productMap[acc.productId]?.currentStockQty?.toLong() ?: 0L) * QuantityFixedPoint.SCALE),
      )
    }.sortedWith(compareByDescending<ProductPerformanceRow> { it.netRevenueCents }.thenBy { it.productName.lowercase() })

    return ProductPerformanceReport(
      currencyCode = currencyCode,
      activeProductCount = products.count { it.isActive },
      soldProductCount = rows.count { it.grossUnitsSoldScaled > 0L },
      topRevenueProduct = rows.firstOrNull { it.netRevenueCents > 0L }?.productName ?: "No sales in period",
      rows = rows,
    )
  }

  private fun computeInvoiceCogsCents(invoice: SaleInvoice, productMap: Map<String, Product>): Long =
    invoice.lineItems.sumOf { line ->
      val unitCost = if (line.unitCostCents > 0L) {
        line.unitCostCents
      } else {
        productMap[line.productId]?.costPriceCents ?: 0L
      }
      scaleQtyCost(line.qtyScaled, unitCost)
    }

  private fun computeReturnedResellableCogsCents(
    ret: SalesReturnRecord,
    invoiceMap: Map<String, SaleInvoice>,
    productMap: Map<String, Product>,
  ): Long {
    val orig = invoiceMap[ret.invoiceId]
    return ret.lines.sumOf { line ->
      if (line.condition != ReturnItemCondition.RESELLABLE) {
        0L
      } else {
        val unitCost = orig?.lineItems?.firstOrNull { it.productId == line.productId }?.unitCostCents
          ?.takeIf { it > 0L }
          ?: (productMap[line.productId]?.costPriceCents ?: 0L)
        scaleQtyCost(line.qtyScaled, unitCost)
      }
    }
  }

  private fun scaleQtyCost(qtyScaled: Long, unitCostCents: Long): Long =
    ((qtyScaled.toDouble() * unitCostCents.toDouble()) / QuantityFixedPoint.SCALE.toDouble()).roundToLong()

  private fun matchesBranch(entityBranchId: String, filterBranchId: String?): Boolean =
    filterBranchId.isNullOrBlank() || entityBranchId == filterBranchId

  private fun matchesDate(
    epochMs: Long,
    explicitBusinessDate: String?,
    filter: DateRangeFilter,
  ): Boolean {
    if (filter.period == ReportPeriod.ALL_TIME && filter.startDate.isBlank() && filter.endDate.isBlank()) {
      return true
    }
    val date = explicitBusinessDate?.takeIf { it.isNotBlank() } ?: epochMillisToBusinessDate(epochMs)
    val startOk = filter.startDate.isBlank() || date >= filter.startDate
    val endOk = filter.endDate.isBlank() || date <= filter.endDate
    return startOk && endOk
  }
}
