package com.thsms.shared.data.repository

import com.thsms.shared.core.AppResult
import com.thsms.shared.core.onSuccess
import com.thsms.shared.database.ThsmsPosLocalDataSource
import com.thsms.shared.domain.gateway.CloudFunctionsGateway
import com.thsms.shared.domain.gateway.PosReadGateway
import com.thsms.shared.domain.gateway.PosRepository
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.CreateSaleRequest
import com.thsms.shared.domain.model.Customer
import com.thsms.shared.domain.model.CustomerLedgerEntry
import com.thsms.shared.domain.model.PaymentAllocationInput
import com.thsms.shared.domain.model.PaymentMethod
import com.thsms.shared.domain.model.PosSyncSnapshot
import com.thsms.shared.domain.model.PricingTier
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.SalePaymentRecord
import com.thsms.shared.domain.model.Store
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Coordinates server-authoritative Cloud Functions for all POS sales, customer updates,
 * and credit repayments with strictly read-only Firestore sync and SQLDelight local cache.
 */
class PosRepositoryImpl(
  private val posReadGateway: PosReadGateway,
  private val cloudFunctionsGateway: CloudFunctionsGateway,
  private val localDataSource: ThsmsPosLocalDataSource,
) : PosRepository {

  override fun observeCustomers(storeId: String): Flow<List<Customer>> =
    localDataSource.observeCustomers(storeId)

  override fun observeInvoices(storeId: String): Flow<List<SaleInvoice>> =
    localDataSource.observeInvoices(storeId)

  override fun observePayments(storeId: String): Flow<List<SalePaymentRecord>> =
    localDataSource.observePayments(storeId)

  override fun observeCustomerLedger(storeId: String, customerId: String?): Flow<List<CustomerLedgerEntry>> =
    localDataSource.observeLedgerEntries(storeId).map { entries ->
      if (customerId.isNullOrBlank()) entries else entries.filter { it.customerId == customerId }
    }

  override suspend fun syncPos(session: AuthSession, store: Store): AppResult<PosSyncSnapshot> =
    posReadGateway.fetchPosSnapshot(session, store).onSuccess { snapshot ->
      localDataSource.replacePosSnapshot(store.id, snapshot)
    }

  override suspend fun upsertCustomer(
    session: AuthSession,
    store: Store,
    customerId: String?,
    name: String,
    phone: String,
    email: String,
    address: String,
    defaultPricingTier: PricingTier,
    creditLimitCents: Long,
    notes: String,
    isActive: Boolean,
  ): AppResult<Customer> =
    cloudFunctionsGateway.upsertCustomer(
      session = session,
      store = store,
      customerId = customerId,
      name = name,
      phone = phone,
      email = email,
      address = address,
      defaultPricingTier = defaultPricingTier,
      creditLimitCents = creditLimitCents,
      notes = notes,
      isActive = isActive,
    ).onSuccess { customer ->
      localDataSource.upsertCustomer(customer)
    }

  override suspend fun createSale(
    session: AuthSession,
    store: Store,
    request: CreateSaleRequest,
  ): AppResult<SaleInvoice> =
    cloudFunctionsGateway.createSale(
      session = session,
      store = store,
      request = request,
    ).onSuccess { invoice ->
      localDataSource.recordSaleLocally(
        invoice = invoice,
        payments = emptyList(),
        updatedCustomer = null,
        ledgerEntries = emptyList(),
      )
    }

  override suspend fun recordCustomerPayment(
    session: AuthSession,
    store: Store,
    customerId: String,
    invoiceId: String?,
    amountCents: Long,
    method: PaymentMethod,
    reference: String,
    note: String,
    idempotencyKey: String,
    allocations: List<PaymentAllocationInput>,
  ): AppResult<Triple<Customer, CustomerLedgerEntry, SaleInvoice?>> =
    cloudFunctionsGateway.recordCustomerPayment(
      session = session,
      store = store,
      customerId = customerId,
      invoiceId = invoiceId,
      amountCents = amountCents,
      method = method,
      reference = reference,
      note = note,
      idempotencyKey = idempotencyKey,
      allocations = allocations,
    ).onSuccess { (customer, ledgerEntry, updatedInvoice) ->
      val paymentRecord = SalePaymentRecord(
        id = "pay_${ledgerEntry.id}",
        storeId = store.id,
        invoiceId = updatedInvoice?.id ?: invoiceId.orEmpty(),
        invoiceNumber = updatedInvoice?.invoiceNumber ?: ledgerEntry.invoiceNumber,
        customerId = customer.id,
        customerName = customer.name,
        method = method,
        amountCents = amountCents,
        reference = reference,
        note = note,
        actorUid = ledgerEntry.actorUid,
        actorEmail = ledgerEntry.actorEmail,
        memberUids = ledgerEntry.memberUids,
        createdAtEpochMs = ledgerEntry.createdAtEpochMs,
      )
      localDataSource.recordCustomerPaymentLocally(
        customer = customer,
        payment = paymentRecord,
        ledgerEntry = ledgerEntry,
        updatedInvoice = updatedInvoice,
      )
    }

  override suspend fun clearCache() {
    localDataSource.clearPosCache()
  }
}
