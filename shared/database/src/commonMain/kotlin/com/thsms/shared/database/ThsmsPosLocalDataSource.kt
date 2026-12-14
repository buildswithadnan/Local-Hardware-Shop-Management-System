package com.thsms.shared.database

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.thsms.shared.core.AppDispatchers
import com.thsms.shared.core.ThsmsJson
import com.thsms.shared.database.sqldelight.CustomerLedgerRecord
import com.thsms.shared.database.sqldelight.CustomerRecord
import com.thsms.shared.database.sqldelight.SaleInvoiceRecord
import com.thsms.shared.database.sqldelight.SalePaymentRecordTable
import com.thsms.shared.domain.model.Customer
import com.thsms.shared.domain.model.CustomerLedgerEntry
import com.thsms.shared.domain.model.PaymentMethod
import com.thsms.shared.domain.model.PaymentStatus
import com.thsms.shared.domain.model.PosSyncSnapshot
import com.thsms.shared.domain.model.PricingTier
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.SaleLineItem
import com.thsms.shared.domain.model.SalePaymentInput
import com.thsms.shared.domain.model.SalePaymentRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

class ThsmsPosLocalDataSource(
  localDataSource: ThsmsLocalDataSource,
  private val dispatchers: AppDispatchers,
) {
  private val database = localDataSource.database
  private val queries = database.thsmsQueries

  fun observeCustomers(storeId: String): Flow<List<Customer>> =
    queries.selectCustomersByStore(storeId)
      .asFlow()
      .mapToList(dispatchers.io)
      .map { rows -> rows.map { it.toDomain() } }

  fun observeInvoices(storeId: String): Flow<List<SaleInvoice>> =
    queries.selectInvoicesByStore(storeId)
      .asFlow()
      .mapToList(dispatchers.io)
      .map { rows -> rows.map { it.toDomain() } }

  fun observePayments(storeId: String): Flow<List<SalePaymentRecord>> =
    queries.selectPaymentsByStore(storeId)
      .asFlow()
      .mapToList(dispatchers.io)
      .map { rows -> rows.map { it.toDomain() } }

  fun observeLedgerEntries(storeId: String): Flow<List<CustomerLedgerEntry>> =
    queries.selectLedgerEntriesByStore(storeId)
      .asFlow()
      .mapToList(dispatchers.io)
      .map { rows -> rows.map { it.toDomain() } }

  suspend fun replacePosSnapshot(storeId: String, snapshot: PosSyncSnapshot) =
    withContext(dispatchers.io) {
      database.transaction {
        queries.deleteCustomersByStore(storeId)
        snapshot.customers.forEach { insertCustomerRow(it) }

        queries.deleteInvoicesByStore(storeId)
        snapshot.invoices.forEach { insertInvoiceRow(it) }

        queries.deletePaymentsByStore(storeId)
        snapshot.payments.forEach { insertPaymentRow(it) }

        queries.deleteLedgerEntriesByStore(storeId)
        snapshot.ledgerEntries.forEach { insertLedgerRow(it) }
      }
    }

  suspend fun upsertCustomer(customer: Customer) = withContext(dispatchers.io) {
    insertCustomerRow(customer)
  }

  suspend fun recordSaleLocally(
    invoice: SaleInvoice,
    payments: List<SalePaymentRecord>,
    updatedCustomer: Customer?,
    ledgerEntries: List<CustomerLedgerEntry>,
  ) = withContext(dispatchers.io) {
    database.transaction {
      insertInvoiceRow(invoice)
      payments.forEach { insertPaymentRow(it) }
      if (updatedCustomer != null) insertCustomerRow(updatedCustomer)
      ledgerEntries.forEach { insertLedgerRow(it) }
    }
  }

  suspend fun recordCustomerPaymentLocally(
    customer: Customer,
    payment: SalePaymentRecord,
    ledgerEntry: CustomerLedgerEntry,
    updatedInvoice: SaleInvoice?,
  ) = withContext(dispatchers.io) {
    database.transaction {
      insertCustomerRow(customer)
      insertPaymentRow(payment)
      insertLedgerRow(ledgerEntry)
      if (updatedInvoice != null) insertInvoiceRow(updatedInvoice)
    }
  }

  suspend fun clearPosCache() = withContext(dispatchers.io) {
    database.transaction {
      queries.deleteAllCustomers()
      queries.deleteAllInvoices()
      queries.deleteAllPayments()
      queries.deleteAllLedgerEntries()
    }
  }

  private fun insertCustomerRow(c: Customer) {
    queries.upsertCustomer(
      id = c.id,
      store_id = c.storeId,
      name = c.name,
      phone = c.phone,
      email = c.email,
      address = c.address,
      default_pricing_tier = c.defaultPricingTier.name,
      credit_limit_cents = c.creditLimitCents,
      outstanding_balance_cents = c.outstandingBalanceCents,
      total_spent_cents = c.totalSpentCents,
      notes = c.notes,
      is_active = if (c.isActive) 1L else 0L,
      member_uids_csv = c.memberUids.joinToString(","),
      created_at_ms = c.createdAtEpochMs,
      updated_at_ms = c.updatedAtEpochMs,
    )
  }

  private fun insertInvoiceRow(inv: SaleInvoice) {
    val lineItemsJson = ThsmsJson.encodeToString(inv.lineItems)
    val paymentsJson = ThsmsJson.encodeToString(inv.payments)
    val returnedQtyJson = ThsmsJson.encodeToString(inv.returnedQtyByProduct)
    queries.upsertSaleInvoice(
      id = inv.id,
      store_id = inv.storeId,
      branch_id = inv.branchId,
      branch_name = inv.branchName,
      branch_code = inv.branchCode,
      invoice_number = inv.invoiceNumber,
      sequence_number = inv.sequenceNumber,
      customer_id = inv.customerId,
      customer_name = inv.customerName,
      customer_phone = inv.customerPhone,
      pricing_tier = inv.pricingTier.name,
      line_items_json = lineItemsJson,
      subtotal_cents = inv.subtotalCents,
      discount_cents = inv.discountCents,
      tax_cents = inv.taxCents,
      total_cents = inv.totalCents,
      paid_cents = inv.paidCents,
      due_cents = inv.dueCents,
      change_cents = inv.changeCents,
      currency_code = inv.currencyCode,
      payment_status = inv.paymentStatus.name,
      payments_json = paymentsJson,
      note = inv.note,
      cashier_uid = inv.cashierUid,
      cashier_email = inv.cashierEmail,
      idempotency_key = inv.idempotencyKey,
      returned_qty_json = returnedQtyJson,
      returned_total_cents = inv.returnedTotalCents,
      member_uids_csv = inv.memberUids.joinToString(","),
      created_at_ms = inv.createdAtEpochMs,
      updated_at_ms = inv.updatedAtEpochMs,
    )
  }

  private fun insertPaymentRow(p: SalePaymentRecord) {
    queries.upsertSalePayment(
      id = p.id,
      store_id = p.storeId,
      invoice_id = p.invoiceId,
      invoice_number = p.invoiceNumber,
      customer_id = p.customerId,
      customer_name = p.customerName,
      method = p.method.name,
      amount_cents = p.amountCents,
      reference = p.reference,
      note = p.note,
      actor_uid = p.actorUid,
      actor_email = p.actorEmail,
      member_uids_csv = p.memberUids.joinToString(","),
      created_at_ms = p.createdAtEpochMs,
    )
  }

  private fun insertLedgerRow(e: CustomerLedgerEntry) {
    queries.upsertCustomerLedgerEntry(
      id = e.id,
      store_id = e.storeId,
      customer_id = e.customerId,
      customer_name = e.customerName,
      invoice_id = e.invoiceId,
      invoice_number = e.invoiceNumber,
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

  private fun CustomerRecord.toDomain() = Customer(
    id = id,
    storeId = store_id,
    name = name,
    phone = phone,
    email = email,
    address = address,
    defaultPricingTier = PricingTier.fromWire(default_pricing_tier),
    creditLimitCents = credit_limit_cents,
    outstandingBalanceCents = outstanding_balance_cents,
    totalSpentCents = total_spent_cents,
    notes = notes,
    isActive = is_active == 1L,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
    updatedAtEpochMs = updated_at_ms,
  )

  private fun SaleInvoiceRecord.toDomain(): SaleInvoice {
    val lines = runCatching {
      ThsmsJson.decodeFromString<List<SaleLineItem>>(line_items_json)
    }.getOrDefault(emptyList())
    val payInputs = runCatching {
      ThsmsJson.decodeFromString<List<SalePaymentInput>>(payments_json)
    }.getOrDefault(emptyList())
    val returnedQtyMap = runCatching {
      ThsmsJson.decodeFromString<Map<String, Long>>(returned_qty_json)
    }.getOrDefault(emptyMap())
    return SaleInvoice(
      id = id,
      storeId = store_id,
      branchId = branch_id,
      branchName = branch_name,
      branchCode = branch_code,
      invoiceNumber = invoice_number,
      sequenceNumber = sequence_number,
      customerId = customer_id,
      customerName = customer_name,
      customerPhone = customer_phone,
      pricingTier = PricingTier.fromWire(pricing_tier),
      lineItems = lines,
      subtotalCents = subtotal_cents,
      discountCents = discount_cents,
      taxCents = tax_cents,
      totalCents = total_cents,
      paidCents = paid_cents,
      dueCents = due_cents,
      changeCents = change_cents,
      currencyCode = currency_code,
      paymentStatus = PaymentStatus.fromWire(payment_status),
      payments = payInputs,
      note = note,
      cashierUid = cashier_uid,
      cashierEmail = cashier_email,
      idempotencyKey = idempotency_key,
      returnedQtyByProduct = returnedQtyMap,
      returnedTotalCents = returned_total_cents,
      memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
      createdAtEpochMs = created_at_ms,
      updatedAtEpochMs = updated_at_ms,
    )
  }

  private fun SalePaymentRecordTable.toDomain() = SalePaymentRecord(
    id = id,
    storeId = store_id,
    invoiceId = invoice_id,
    invoiceNumber = invoice_number,
    customerId = customer_id,
    customerName = customer_name,
    method = PaymentMethod.fromWire(method),
    amountCents = amount_cents,
    reference = reference,
    note = note,
    actorUid = actor_uid,
    actorEmail = actor_email,
    memberUids = member_uids_csv.split(",").filter { it.isNotBlank() },
    createdAtEpochMs = created_at_ms,
  )

  private fun CustomerLedgerRecord.toDomain() = CustomerLedgerEntry(
    id = id,
    storeId = store_id,
    customerId = customer_id,
    customerName = customer_name,
    invoiceId = invoice_id,
    invoiceNumber = invoice_number,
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
}
