package com.thsms.shared.database

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.core.ThsmsJson
import com.thsms.shared.database.sqldelight.CashbookEntryRecord
import com.thsms.shared.database.sqldelight.DailyClosingRecordTable
import com.thsms.shared.database.sqldelight.ExpenseRecordTable
import com.thsms.shared.database.sqldelight.PurchaseOrderRecord
import com.thsms.shared.database.sqldelight.PurchaseReturnRecordTable
import com.thsms.shared.database.sqldelight.SalesReturnRecordTable
import com.thsms.shared.database.sqldelight.SupplierInvoiceRecord
import com.thsms.shared.database.sqldelight.SupplierLedgerRecord
import com.thsms.shared.database.sqldelight.SupplierPaymentRecordTable
import com.thsms.shared.database.sqldelight.SupplierRecord
import com.thsms.shared.domain.model.CashbookDirection
import com.thsms.shared.domain.model.CashbookEntry
import com.thsms.shared.domain.model.CashbookEntryType
import com.thsms.shared.domain.model.DailyClosingRecord
import com.thsms.shared.domain.model.ExpenseCategory
import com.thsms.shared.domain.model.ExpenseRecord
import com.thsms.shared.domain.model.FinanceSyncSnapshot
import com.thsms.shared.domain.model.PaymentAllocation
import com.thsms.shared.domain.model.PaymentMethod
import com.thsms.shared.domain.model.PurchaseOrder
import com.thsms.shared.domain.model.PurchaseOrderLine
import com.thsms.shared.domain.model.PurchaseOrderStatus
import com.thsms.shared.domain.model.PurchaseReturnLine
import com.thsms.shared.domain.model.PurchaseReturnRecord
import com.thsms.shared.domain.model.ReturnRefundMethod
import com.thsms.shared.domain.model.SalesReturnLine
import com.thsms.shared.domain.model.SalesReturnRecord
import com.thsms.shared.domain.model.Supplier
import com.thsms.shared.domain.model.SupplierInvoice
import com.thsms.shared.domain.model.SupplierInvoiceStatus
import com.thsms.shared.domain.model.SupplierLedgerEntry
import com.thsms.shared.domain.model.SupplierPaymentRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

class ThsmsFinanceLocalDataSource(
  localDataSource: ThsmsLocalDataSource,
  private val dispatchers: AppDispatchers,
) {
  private val database = localDataSource.database
  private val queries = database.thsmsQueries

  fun observeSuppliers(storeId: String): Flow<List<Supplier>> =
    queries.selectSuppliersByStore(storeId).asFlow().mapToList(dispatchers.io).map { rows -> rows.map { it.toDomain() } }

  fun observePurchaseOrders(storeId: String): Flow<List<PurchaseOrder>> =
    queries.selectPurchaseOrdersByStore(storeId).asFlow().mapToList(dispatchers.io).map { rows -> rows.map { it.toDomain() } }

  fun observeSupplierInvoices(storeId: String): Flow<List<SupplierInvoice>> =
    queries.selectSupplierInvoicesByStore(storeId).asFlow().mapToList(dispatchers.io).map { rows -> rows.map { it.toDomain() } }

  fun observeSupplierPayments(storeId: String): Flow<List<SupplierPaymentRecord>> =
    queries.selectSupplierPaymentsByStore(storeId).asFlow().mapToList(dispatchers.io).map { rows -> rows.map { it.toDomain() } }

  fun observeSupplierLedger(storeId: String): Flow<List<SupplierLedgerEntry>> =
    queries.selectSupplierLedgerByStore(storeId).asFlow().mapToList(dispatchers.io).map { rows -> rows.map { it.toDomain() } }

  fun observeSalesReturns(storeId: String): Flow<List<SalesReturnRecord>> =
    queries.selectSalesReturnsByStore(storeId).asFlow().mapToList(dispatchers.io).map { rows -> rows.map { it.toDomain() } }

  fun observePurchaseReturns(storeId: String): Flow<List<PurchaseReturnRecord>> =
    queries.selectPurchaseReturnsByStore(storeId).asFlow().mapToList(dispatchers.io).map { rows -> rows.map { it.toDomain() } }

  fun observeExpenses(storeId: String): Flow<List<ExpenseRecord>> =
    queries.selectExpensesByStore(storeId).asFlow().mapToList(dispatchers.io).map { rows -> rows.map { it.toDomain() } }

  fun observeCashbookEntries(storeId: String): Flow<List<CashbookEntry>> =
    queries.selectCashbookByStore(storeId).asFlow().mapToList(dispatchers.io).map { rows -> rows.map { it.toDomain() } }

  fun observeDailyClosings(storeId: String): Flow<List<DailyClosingRecord>> =
    queries.selectDailyClosingsByStore(storeId).asFlow().mapToList(dispatchers.io).map { rows -> rows.map { it.toDomain() } }

  suspend fun replaceFinanceSnapshot(storeId: String, snapshot: FinanceSyncSnapshot) =
    withContext(dispatchers.io) {
      database.transaction {
        queries.deleteSuppliersByStore(storeId)
        snapshot.suppliers.forEach { insertSupplier(it) }

        queries.deletePurchaseOrdersByStore(storeId)
        snapshot.purchaseOrders.forEach { insertPurchaseOrder(it) }

        queries.deleteSupplierInvoicesByStore(storeId)
        snapshot.supplierInvoices.forEach { insertSupplierInvoice(it) }

        queries.deleteSupplierPaymentsByStore(storeId)
        snapshot.supplierPayments.forEach { insertSupplierPayment(it) }

        queries.deleteSupplierLedgerByStore(storeId)
        snapshot.supplierLedger.forEach { insertSupplierLedger(it) }

        queries.deleteSalesReturnsByStore(storeId)
        snapshot.salesReturns.forEach { insertSalesReturn(it) }

        queries.deletePurchaseReturnsByStore(storeId)
        snapshot.purchaseReturns.forEach { insertPurchaseReturn(it) }

        queries.deleteExpensesByStore(storeId)
        snapshot.expenses.forEach { insertExpense(it) }

        queries.deleteCashbookByStore(storeId)
        snapshot.cashbookEntries.forEach { insertCashbookEntry(it) }

        queries.deleteDailyClosingsByStore(storeId)
        snapshot.dailyClosings.forEach { insertDailyClosing(it) }
      }
    }

  suspend fun upsertSupplierLocally(supplier: Supplier) = withContext(dispatchers.io) {
    insertSupplier(supplier)
  }

  suspend fun upsertPurchaseOrderAndInvoice(po: PurchaseOrder, invoice: SupplierInvoice?) =
    withContext(dispatchers.io) {
      database.transaction {
        insertPurchaseOrder(po)
        if (invoice != null) insertSupplierInvoice(invoice)
      }
    }

  suspend fun recordSupplierInvoiceLocally(
    invoice: SupplierInvoice,
    supplier: Supplier,
    ledgerEntry: SupplierLedgerEntry,
  ) = withContext(dispatchers.io) {
    database.transaction {
      insertSupplierInvoice(invoice)
      insertSupplier(supplier)
      insertSupplierLedger(ledgerEntry)
    }
  }

  suspend fun recordSupplierPaymentLocally(
    payment: SupplierPaymentRecord,
    supplier: Supplier,
    ledgerEntry: SupplierLedgerEntry,
  ) = withContext(dispatchers.io) {
    database.transaction {
      insertSupplierPayment(payment)
      insertSupplier(supplier)
      insertSupplierLedger(ledgerEntry)
    }
  }

  suspend fun recordSalesReturnLocally(ret: SalesReturnRecord) = withContext(dispatchers.io) {
    insertSalesReturn(ret)
  }

  suspend fun recordPurchaseReturnLocally(ret: PurchaseReturnRecord) = withContext(dispatchers.io) {
    insertPurchaseReturn(ret)
  }

  suspend fun recordExpenseLocally(expense: ExpenseRecord, cashbookEntry: CashbookEntry) =
    withContext(dispatchers.io) {
      database.transaction {
        insertExpense(expense)
        insertCashbookEntry(cashbookEntry)
      }
    }

  suspend fun recordCashbookEntryLocally(entry: CashbookEntry) = withContext(dispatchers.io) {
    insertCashbookEntry(entry)
  }

  suspend fun recordDailyClosingLocally(closing: DailyClosingRecord) = withContext(dispatchers.io) {
    insertDailyClosing(closing)
  }

  suspend fun clearFinanceCache() = withContext(dispatchers.io) {
    database.transaction {
      queries.deleteAllSuppliers()
      queries.deleteAllPurchaseOrders()
      queries.deleteAllSupplierInvoices()
      queries.deleteAllSupplierPayments()
      queries.deleteAllSupplierLedger()
      queries.deleteAllSalesReturns()
      queries.deleteAllPurchaseReturns()
      queries.deleteAllExpenses()
      queries.deleteAllCashbook()
      queries.deleteAllDailyClosings()
    }
  }

  private fun insertSupplier(s: Supplier) {
    queries.upsertSupplier(
      id = s.id,
      store_id = s.storeId,
      name = s.name,
      contact_name = s.contactName,
      phone = s.phone,
      email = s.email,
      address = s.address,
      tax_id = s.taxId,
      payment_terms_days = s.paymentTermsDays.toLong(),
      payable_balance_cents = s.payableBalanceCents,
      total_purchased_cents = s.totalPurchasedCents,
      notes = s.notes,
      is_active = if (s.isActive) 1L else 0L,
      member_uids_csv = s.memberUids.joinToString(","),
      created_at_ms = s.createdAtEpochMs,
      updated_at_ms = s.updatedAtEpochMs,
    )
  }

  private fun insertPurchaseOrder(po: PurchaseOrder) {
    queries.upsertPurchaseOrder(
      id = po.id,
      store_id = po.storeId,
      branch_id = po.branchId,
      branch_name = po.branchName,
      branch_code = po.branchCode,
      po_number = po.poNumber,
      sequence_number = po.sequenceNumber,
      supplier_id = po.supplierId,
      supplier_name = po.supplierName,
      status = po.status.name,
      lines_json = ThsmsJson.encodeToString(po.lines),
      subtotal_cents = po.subtotalCents,
      tax_cents = po.taxCents,
      total_cents = po.totalCents,
      received_total_cents = po.receivedTotalCents,
      note = po.note,
      actor_uid = po.actorUid,
      actor_email = po.actorEmail,
      idempotency_key = po.idempotencyKey,
      member_uids_csv = po.memberUids.joinToString(","),
      created_at_ms = po.createdAtEpochMs,
      updated_at_ms = po.updatedAtEpochMs,
    )
  }

  private fun insertSupplierInvoice(inv: SupplierInvoice) {
    queries.upsertSupplierInvoice(
      id = inv.id,
      store_id = inv.storeId,
      branch_id = inv.branchId,
      branch_name = inv.branchName,
      supplier_id = inv.supplierId,
      supplier_name = inv.supplierName,
      purchase_order_id = inv.purchaseOrderId,
      po_number = inv.poNumber,
      invoice_number = inv.invoiceNumber,
      vendor_invoice_number = inv.vendorInvoiceNumber,
      subtotal_cents = inv.subtotalCents,
      tax_cents = inv.taxCents,
      total_cents = inv.totalCents,
      paid_cents = inv.paidCents,
      due_cents = inv.dueCents,
      currency_code = inv.currencyCode,
      status = inv.status.name,
      note = inv.note,
      actor_uid = inv.actorUid,
      actor_email = inv.actorEmail,
      idempotency_key = inv.idempotencyKey,
      member_uids_csv = inv.memberUids.joinToString(","),
      created_at_ms = inv.createdAtEpochMs,
      updated_at_ms = inv.updatedAtEpochMs,
    )
  }

  private fun insertSupplierPayment(p: SupplierPaymentRecord) {
    queries.upsertSupplierPayment(
      id = p.id,
      store_id = p.storeId,
      branch_id = p.branchId,
      supplier_id = p.supplierId,
      supplier_name = p.supplierName,
      method = p.method.name,
      amount_cents = p.amountCents,
      allocated_cents = p.allocatedCents,
      reference = p.reference,
      allocations_json = ThsmsJson.encodeToString(p.allocations),
      note = p.note,
      actor_uid = p.actorUid,
      actor_email = p.actorEmail,
      idempotency_key = p.idempotencyKey,
      member_uids_csv = p.memberUids.joinToString(","),
      created_at_ms = p.createdAtEpochMs,
    )
  }

  private fun insertSupplierLedger(e: SupplierLedgerEntry) {
    queries.upsertSupplierLedgerEntry(
      id = e.id,
      store_id = e.storeId,
      supplier_id = e.supplierId,
      supplier_name = e.supplierName,
      reference_id = e.referenceId,
      reference_number = e.referenceNumber,
      entry_type = e.entryType,
      delta_cents = e.deltaCents,
      balance_after_cents = e.balanceAfterCents,
      payment_method = e.paymentMethod,
      reference = e.reference,
      note = e.note,
      actor_uid = e.actorUid,
      actor_email = e.actorEmail,
      member_uids_csv = e.memberUids.joinToString(","),
      created_at_ms = e.createdAtEpochMs,
    )
  }

  private fun insertSalesReturn(r: SalesReturnRecord) {
    queries.upsertSalesReturn(
      id = r.id,
      store_id = r.storeId,
      branch_id = r.branchId,
      branch_name = r.branchName,
      return_number = r.returnNumber,
      invoice_id = r.invoiceId,
      invoice_number = r.invoiceNumber,
      customer_id = r.customerId,
      customer_name = r.customerName,
      refund_method = r.refundMethod.name,
      reference = r.reference,
      lines_json = ThsmsJson.encodeToString(r.lines),
      total_refund_cents = r.totalRefundCents,
      currency_code = r.currencyCode,
      reason = r.reason,
      note = r.note,
      actor_uid = r.actorUid,
      actor_email = r.actorEmail,
      idempotency_key = r.idempotencyKey,
      member_uids_csv = r.memberUids.joinToString(","),
      created_at_ms = r.createdAtEpochMs,
    )
  }

  private fun insertPurchaseReturn(r: PurchaseReturnRecord) {
    queries.upsertPurchaseReturn(
      id = r.id,
      store_id = r.storeId,
      branch_id = r.branchId,
      branch_name = r.branchName,
      return_number = r.returnNumber,
      supplier_id = r.supplierId,
      supplier_name = r.supplierName,
      purchase_order_id = r.purchaseOrderId,
      po_number = r.poNumber,
      supplier_invoice_id = r.supplierInvoiceId,
      refund_method = r.refundMethod.name,
      reference = r.reference,
      lines_json = ThsmsJson.encodeToString(r.lines),
      total_credit_cents = r.totalCreditCents,
      currency_code = r.currencyCode,
      reason = r.reason,
      note = r.note,
      actor_uid = r.actorUid,
      actor_email = r.actorEmail,
      idempotency_key = r.idempotencyKey,
      member_uids_csv = r.memberUids.joinToString(","),
      created_at_ms = r.createdAtEpochMs,
    )
  }

  private fun insertExpense(e: ExpenseRecord) {
    queries.upsertExpense(
      id = e.id,
      store_id = e.storeId,
      branch_id = e.branchId,
      branch_name = e.branchName,
      expense_number = e.expenseNumber,
      category = e.category.name,
      vendor_name = e.vendorName,
      description = e.description,
      amount_cents = e.amountCents,
      payment_method = e.paymentMethod.name,
      reference = e.reference,
      currency_code = e.currencyCode,
      actor_uid = e.actorUid,
      actor_email = e.actorEmail,
      idempotency_key = e.idempotencyKey,
      member_uids_csv = e.memberUids.joinToString(","),
      created_at_ms = e.createdAtEpochMs,
    )
  }

  private fun insertCashbookEntry(c: CashbookEntry) {
    queries.upsertCashbookEntry(
      id = c.id,
      store_id = c.storeId,
      branch_id = c.branchId,
      branch_name = c.branchName,
      business_date = c.businessDate,
      entry_type = c.entryType.name,
      direction = c.direction.name,
      method = c.method.name,
      amount_cents = c.amountCents,
      reference_id = c.referenceId,
      reference_number = c.referenceNumber,
      transaction_reference = c.transactionReference,
      counterparty_name = c.counterpartyName,
      note = c.note,
      actor_uid = c.actorUid,
      actor_email = c.actorEmail,
      idempotency_key = c.idempotencyKey,
      member_uids_csv = c.memberUids.joinToString(","),
      created_at_ms = c.createdAtEpochMs,
    )
  }

  private fun insertDailyClosing(d: DailyClosingRecord) {
    queries.upsertDailyClosing(
      id = d.id,
      store_id = d.storeId,
      branch_id = d.branchId,
      branch_name = d.branchName,
      branch_code = d.branchCode,
      closing_number = d.closingNumber,
      business_date = d.businessDate,
      opening_cash_cents = d.openingCashCents,
      cash_in_cents = d.cashInCents,
      cash_out_cents = d.cashOutCents,
      expected_cash_cents = d.expectedCashCents,
      counted_cash_cents = d.countedCashCents,
      variance_cents = d.varianceCents,
      digital_in_cents = d.digitalInCents,
      digital_out_cents = d.digitalOutCents,
      gross_sales_cents = d.grossSalesCents,
      sales_returns_cents = d.salesReturnsCents,
      expenses_cents = d.expensesCents,
      supplier_payments_cents = d.supplierPaymentsCents,
      customer_collections_cents = d.customerCollectionsCents,
      entry_count = d.entryCount.toLong(),
      currency_code = d.currencyCode,
      note = d.note,
      closed_by_uid = d.closedByUid,
      closed_by_email = d.closedByEmail,
      idempotency_key = d.idempotencyKey,
      member_uids_csv = d.memberUids.joinToString(","),
      created_at_ms = d.createdAtEpochMs,
    )
  }

  private fun SupplierRecord.toDomain() = Supplier(
    id = id,
    storeId = store_id,
    name = name,
    contactName = contact_name,
    phone = phone,
    email = email,
    address = address,
    taxId = tax_id,
    paymentTermsDays = payment_terms_days.toInt(),
    payableBalanceCents = payable_balance_cents,
    totalPurchasedCents = total_purchased_cents,
    notes = notes,
    isActive = is_active == 1L,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
    updatedAtEpochMs = updated_at_ms,
  )

  private fun PurchaseOrderRecord.toDomain() = PurchaseOrder(
    id = id,
    storeId = store_id,
    branchId = branch_id,
    branchName = branch_name,
    branchCode = branch_code,
    poNumber = po_number,
    sequenceNumber = sequence_number,
    supplierId = supplier_id,
    supplierName = supplier_name,
    status = PurchaseOrderStatus.fromWire(status),
    lines = runCatching { ThsmsJson.decodeFromString<List<PurchaseOrderLine>>(lines_json) }.getOrDefault(emptyList()),
    subtotalCents = subtotal_cents,
    taxCents = tax_cents,
    totalCents = total_cents,
    receivedTotalCents = received_total_cents,
    note = note,
    actorUid = actor_uid,
    actorEmail = actor_email,
    idempotencyKey = idempotency_key,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
    updatedAtEpochMs = updated_at_ms,
  )

  private fun SupplierInvoiceRecord.toDomain() = SupplierInvoice(
    id = id,
    storeId = store_id,
    branchId = branch_id,
    branchName = branch_name,
    supplierId = supplier_id,
    supplierName = supplier_name,
    purchaseOrderId = purchase_order_id,
    poNumber = po_number,
    invoiceNumber = invoice_number,
    vendorInvoiceNumber = vendor_invoice_number,
    subtotalCents = subtotal_cents,
    taxCents = tax_cents,
    totalCents = total_cents,
    paidCents = paid_cents,
    dueCents = due_cents,
    currencyCode = currency_code,
    status = SupplierInvoiceStatus.fromWire(status),
    note = note,
    actorUid = actor_uid,
    actorEmail = actor_email,
    idempotencyKey = idempotency_key,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
    updatedAtEpochMs = updated_at_ms,
  )

  private fun SupplierPaymentRecordTable.toDomain() = SupplierPaymentRecord(
    id = id,
    storeId = store_id,
    branchId = branch_id,
    supplierId = supplier_id,
    supplierName = supplier_name,
    method = PaymentMethod.fromWire(method),
    amountCents = amount_cents,
    allocatedCents = allocated_cents,
    reference = reference,
    allocations = runCatching { ThsmsJson.decodeFromString<List<PaymentAllocation>>(allocations_json) }.getOrDefault(emptyList()),
    note = note,
    actorUid = actor_uid,
    actorEmail = actor_email,
    idempotencyKey = idempotency_key,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
  )

  private fun SupplierLedgerRecord.toDomain() = SupplierLedgerEntry(
    id = id,
    storeId = store_id,
    supplierId = supplier_id,
    supplierName = supplier_name,
    referenceId = reference_id,
    referenceNumber = reference_number,
    entryType = entry_type,
    deltaCents = delta_cents,
    balanceAfterCents = balance_after_cents,
    paymentMethod = payment_method,
    reference = reference,
    note = note,
    actorUid = actor_uid,
    actorEmail = actor_email,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
  )

  private fun SalesReturnRecordTable.toDomain() = SalesReturnRecord(
    id = id,
    storeId = store_id,
    branchId = branch_id,
    branchName = branch_name,
    returnNumber = return_number,
    invoiceId = invoice_id,
    invoiceNumber = invoice_number,
    customerId = customer_id,
    customerName = customer_name,
    refundMethod = ReturnRefundMethod.fromWire(refund_method),
    reference = reference,
    lines = runCatching { ThsmsJson.decodeFromString<List<SalesReturnLine>>(lines_json) }.getOrDefault(emptyList()),
    totalRefundCents = total_refund_cents,
    currencyCode = currency_code,
    reason = reason,
    note = note,
    actorUid = actor_uid,
    actorEmail = actor_email,
    idempotencyKey = idempotency_key,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
  )

  private fun PurchaseReturnRecordTable.toDomain() = PurchaseReturnRecord(
    id = id,
    storeId = store_id,
    branchId = branch_id,
    branchName = branch_name,
    returnNumber = return_number,
    supplierId = supplier_id,
    supplierName = supplier_name,
    purchaseOrderId = purchase_order_id,
    poNumber = po_number,
    supplierInvoiceId = supplier_invoice_id,
    refundMethod = ReturnRefundMethod.fromWire(refund_method),
    reference = reference,
    lines = runCatching { ThsmsJson.decodeFromString<List<PurchaseReturnLine>>(lines_json) }.getOrDefault(emptyList()),
    totalCreditCents = total_credit_cents,
    currencyCode = currency_code,
    reason = reason,
    note = note,
    actorUid = actor_uid,
    actorEmail = actor_email,
    idempotencyKey = idempotency_key,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
  )

  private fun ExpenseRecordTable.toDomain() = ExpenseRecord(
    id = id,
    storeId = store_id,
    branchId = branch_id,
    branchName = branch_name,
    expenseNumber = expense_number,
    category = ExpenseCategory.fromWire(category),
    vendorName = vendor_name,
    description = description,
    amountCents = amount_cents,
    paymentMethod = PaymentMethod.fromWire(payment_method),
    reference = reference,
    currencyCode = currency_code,
    actorUid = actor_uid,
    actorEmail = actor_email,
    idempotencyKey = idempotency_key,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
  )

  private fun CashbookEntryRecord.toDomain() = CashbookEntry(
    id = id,
    storeId = store_id,
    branchId = branch_id,
    branchName = branch_name,
    businessDate = business_date,
    entryType = CashbookEntryType.fromWire(entry_type),
    direction = CashbookDirection.fromWire(direction),
    method = PaymentMethod.fromWire(method),
    amountCents = amount_cents,
    referenceId = reference_id,
    referenceNumber = reference_number,
    transactionReference = transaction_reference,
    counterpartyName = counterparty_name,
    note = note,
    actorUid = actor_uid,
    actorEmail = actor_email,
    idempotencyKey = idempotency_key,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
  )

  private fun DailyClosingRecordTable.toDomain() = DailyClosingRecord(
    id = id,
    storeId = store_id,
    branchId = branch_id,
    branchName = branch_name,
    branchCode = branch_code,
    closingNumber = closing_number,
    businessDate = business_date,
    openingCashCents = opening_cash_cents,
    cashInCents = cash_in_cents,
    cashOutCents = cash_out_cents,
    expectedCashCents = expected_cash_cents,
    countedCashCents = counted_cash_cents,
    varianceCents = variance_cents,
    digitalInCents = digital_in_cents,
    digitalOutCents = digital_out_cents,
    grossSalesCents = gross_sales_cents,
    salesReturnsCents = sales_returns_cents,
    expensesCents = expenses_cents,
    supplierPaymentsCents = supplier_payments_cents,
    customerCollectionsCents = customer_collections_cents,
    entryCount = entry_count.toInt(),
    currencyCode = currency_code,
    note = note,
    closedByUid = closed_by_uid,
    closedByEmail = closed_by_email,
    idempotencyKey = idempotency_key,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
  )
}
