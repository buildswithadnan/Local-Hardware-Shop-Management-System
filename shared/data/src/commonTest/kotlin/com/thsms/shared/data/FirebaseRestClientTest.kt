package com.thsms.shared.data

import com.thsms.shared.core.AppResult
import com.thsms.shared.core.EnvironmentMode
import com.thsms.shared.core.FirebaseEnvironmentConfig
import com.thsms.shared.data.remote.FirebaseAuthRestClient
import com.thsms.shared.data.remote.FirestoreRestClient
import com.thsms.shared.data.remote.createThsmsHttpClient
import com.thsms.shared.domain.model.AuthSession
import com.thsms.shared.domain.model.AuthUser
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class FirebaseRestClientTest {
  private val testConfig = FirebaseEnvironmentConfig(
    environment = EnvironmentMode.DEV,
    projectId = "gen-lang-client-0976156949",
    firestoreDatabaseId = "ai-studio-android-thsms-afeafc6a-68b1-488b-9485-a2b80f1ab4cd",
    webClientId = "357992075619-test.apps.googleusercontent.com",
    webApiKey = "test-web-api-key",
  )

  @Test
  fun `signInWithGoogleIdToken exchanges token via Identity Toolkit REST`() = runTest {
    val engine = MockEngine { request ->
      assertTrue(request.url.toString().contains("accounts:signInWithIdp?key=test-web-api-key"))
      respond(
        content = """
          {
            "localId": "uid_win_1",
            "email": "owner@thsms.dev",
            "displayName": "Windows Owner",
            "idToken": "firebase_jwt_1",
            "refreshToken": "refresh_tok_1",
            "expiresIn": "3600",
            "emailVerified": true,
            "providerId": "google.com"
          }
        """.trimIndent(),
        status = HttpStatusCode.OK,
        headers = headersOf(HttpHeaders.ContentType, "application/json"),
      )
    }

    val client = FirebaseAuthRestClient(createThsmsHttpClient(engine)) { testConfig }
    val result = client.signInWithGoogleIdToken("google_id_tok", EnvironmentMode.DEV)

    val success = assertIs<AppResult.Success<AuthSession>>(result)
    assertEquals("uid_win_1", success.value.user.uid)
    assertEquals("owner@thsms.dev", success.value.user.email)
    assertEquals("firebase_jwt_1", success.value.idToken)
    assertEquals("refresh_tok_1", success.value.refreshToken)
  }

  @Test
  fun `signInWithEmailPassword authenticates and looks up account profile`() = runTest {
    val engine = MockEngine { request ->
      val url = request.url.toString()
      when {
        url.contains("accounts:signInWithPassword?key=test-web-api-key") -> respond(
          content = """
            {
              "localId": "uid_email_1",
              "email": "manager@thsms.dev",
              "displayName": "Store Manager",
              "idToken": "jwt_email_1",
              "refreshToken": "ref_email_1",
              "expiresIn": "3600",
              "registered": true
            }
          """.trimIndent(),
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.contains("accounts:lookup?key=test-web-api-key") -> respond(
          content = """
            {
              "users": [
                {
                  "localId": "uid_email_1",
                  "email": "manager@thsms.dev",
                  "displayName": "Store Manager",
                  "emailVerified": true
                }
              ]
            }
          """.trimIndent(),
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        else -> error("Unexpected URL: $url")
      }
    }

    val client = FirebaseAuthRestClient(createThsmsHttpClient(engine)) { testConfig }
    val result = client.signInWithEmailPassword("manager@thsms.dev", "Secret123!", EnvironmentMode.PROD)

    val success = assertIs<AppResult.Success<AuthSession>>(result)
    assertEquals("uid_email_1", success.value.user.uid)
    assertEquals("password", success.value.user.providerId)
    assertTrue(success.value.user.emailVerified)
    assertEquals("jwt_email_1", success.value.idToken)
  }

  @Test
  fun `signUpWithEmailPassword registers account, updates display name, and triggers verification`() = runTest {
    val calledEndpoints = mutableListOf<String>()
    val engine = MockEngine { request ->
      val url = request.url.toString()
      calledEndpoints.add(url)
      when {
        url.contains("accounts:signUp?key=test-web-api-key") -> respond(
          content = """
            {
              "localId": "uid_new_1",
              "email": "cashier@thsms.dev",
              "idToken": "jwt_new_1",
              "refreshToken": "ref_new_1",
              "expiresIn": "3600"
            }
          """.trimIndent(),
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.contains("accounts:update?key=test-web-api-key") -> respond(
          content = """{"localId":"uid_new_1"}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.contains("accounts:sendOobCode?key=test-web-api-key") -> respond(
          content = """{"email":"cashier@thsms.dev"}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        else -> error("Unexpected URL: $url")
      }
    }

    val client = FirebaseAuthRestClient(createThsmsHttpClient(engine)) { testConfig }
    val result = client.signUpWithEmailPassword(
      email = "cashier@thsms.dev",
      password = "Password123!",
      displayName = "Alex Morgan",
      environment = EnvironmentMode.DEV,
    )

    val success = assertIs<AppResult.Success<AuthSession>>(result)
    assertEquals("Alex Morgan", success.value.user.displayName)
    assertTrue(calledEndpoints.any { it.contains("accounts:update") })
    assertTrue(calledEndpoints.any { it.contains("accounts:sendOobCode") })
  }

  @Test
  fun `sendPasswordResetEmail invokes Firebase OOB code endpoint`() = runTest {
    val engine = MockEngine { request ->
      assertTrue(request.url.toString().contains("accounts:sendOobCode?key=test-web-api-key"))
      respond(
        content = """{"email":"owner@thsms.dev"}""",
        status = HttpStatusCode.OK,
        headers = headersOf(HttpHeaders.ContentType, "application/json"),
      )
    }

    val client = FirebaseAuthRestClient(createThsmsHttpClient(engine)) { testConfig }
    val result = client.sendPasswordResetEmail("owner@thsms.dev")
    assertIs<AppResult.Success<Unit>>(result)
  }

  @Test
  fun `refreshSession updates idToken and account profile`() = runTest {
    val engine = MockEngine { request ->
      val url = request.url.toString()
      when {
        url.contains("/token?key=test-web-api-key") -> respond(
          content = """
            {
              "id_token": "firebase_jwt_2",
              "refresh_token": "refresh_tok_2",
              "expires_in": "3600",
              "user_id": "uid_win_1"
            }
          """.trimIndent(),
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.contains("accounts:lookup") -> respond(
          content = """
            {
              "users": [
                {
                  "localId": "uid_win_1",
                  "email": "owner@thsms.dev",
                  "displayName": "Windows Owner",
                  "emailVerified": true
                }
              ]
            }
          """.trimIndent(),
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        else -> error("Unexpected URL: $url")
      }
    }

    val client = FirebaseAuthRestClient(createThsmsHttpClient(engine)) { testConfig }
    val initial = AuthSession(
      user = AuthUser(uid = "uid_win_1", email = "owner@thsms.dev", displayName = "Owner"),
      idToken = "old_jwt",
      refreshToken = "refresh_tok_1",
      expiresAtEpochMs = 0L,
      environment = EnvironmentMode.DEV,
      platformLabel = "Windows",
    )

    val result = client.refreshSession(initial)
    val success = assertIs<AppResult.Success<AuthSession>>(result)
    assertEquals("firebase_jwt_2", success.value.idToken)
    assertEquals("refresh_tok_2", success.value.refreshToken)
  }

  @Test
  fun `firestoreRestClient sends Bearer token on initializeStore and fetchAccessibleStores`() = runTest {
    val seenAuthHeaders = mutableListOf<String?>()
    val engine = MockEngine { request ->
      seenAuthHeaders.add(request.headers[HttpHeaders.Authorization])
      val url = request.url.toString()
      when {
        url.endsWith(":commit") -> respond(
          content = """{"writeResults":[]}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.endsWith(":runQuery") -> respond(
          content = """
            [
              {
                "document": {
                  "name": "projects/gen-lang-client-0976156949/databases/ai-studio-android-thsms-afeafc6a-68b1-488b-9485-a2b80f1ab4cd/documents/stores/store_1",
                  "fields": {
                    "name": {"stringValue": "Main Store"},
                    "code": {"stringValue": "MAIN_01"},
                    "currencyCode": {"stringValue": "USD"},
                    "timezone": {"stringValue": "UTC"},
                    "ownerUid": {"stringValue": "uid_win_1"},
                    "environment": {"stringValue": "DEV"},
                    "initialized": {"booleanValue": true},
                    "memberUids": {"arrayValue": {"values": [{"stringValue": "uid_win_1"}]}}
                  }
                }
              }
            ]
          """.trimIndent(),
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        else -> error("Unexpected URL: $url")
      }
    }

    val firestoreClient = FirestoreRestClient(createThsmsHttpClient(engine)) { testConfig }
    val session = AuthSession(
      user = AuthUser(uid = "uid_win_1", email = "owner@thsms.dev", displayName = "Owner"),
      idToken = "firebase_jwt_1",
      refreshToken = "refresh_tok_1",
      expiresAtEpochMs = Long.MAX_VALUE,
      environment = EnvironmentMode.DEV,
      platformLabel = "Windows",
    )

    val initResult = firestoreClient.initializeStore(session, "Main Store", "MAIN_01", "USD", "UTC")
    assertIs<AppResult.Success<*>>(initResult)

    val storesResult = firestoreClient.fetchAccessibleStores(session)
    val storesSuccess = assertIs<AppResult.Success<*>>(storesResult)
    assertTrue(seenAuthHeaders.all { it == "Bearer firebase_jwt_1" })
    assertEquals(1, (storesSuccess.value as List<*>).size)
  }

  @Test
  fun `firebaseFunctionsRestClient sends Bearer token and maps ALREADY_EXISTS cleanly`() = runTest {
    val authHeaders = mutableListOf<String?>()
    val engine = MockEngine { request ->
      authHeaders.add(request.headers[HttpHeaders.Authorization])
      val url = request.url.toString()
      when {
        url.endsWith("/allocateSku") -> respond(
          content = """{"result":{"sku":"MAIN-BEV-001"}}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.endsWith("/upsertProductWithBarcodeCheck") -> respond(
          content = """{"error":{"status":"ALREADY_EXISTS","message":"Duplicate barcode exists"}}""",
          status = HttpStatusCode.Conflict,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        else -> error("Unexpected URL: $url")
      }
    }

    val functionsClient = com.thsms.shared.data.remote.FirebaseFunctionsRestClient(
      createThsmsHttpClient(engine)
    ) { testConfig }
    val session = AuthSession(
      user = AuthUser(uid = "uid_win_1", email = "owner@thsms.dev", displayName = "Owner"),
      idToken = "firebase_jwt_1",
      refreshToken = "refresh_tok_1",
      expiresAtEpochMs = Long.MAX_VALUE,
      environment = EnvironmentMode.DEV,
      platformLabel = "Windows",
    )
    val store = com.thsms.shared.domain.model.Store(
      id = "store_1",
      name = "Main Store",
      code = "MAIN",
      currencyCode = "USD",
      timezone = "UTC",
      ownerUid = "uid_win_1",
      environment = EnvironmentMode.DEV,
      memberUids = listOf("uid_win_1"),
    )

    val skuRes = functionsClient.allocateSku(session, store.id, store.code, "BEV", null, "Coffee")
    val skuSuccess = assertIs<AppResult.Success<String>>(skuRes)
    assertEquals("MAIN-BEV-001", skuSuccess.value)

    val dupRes = functionsClient.upsertProductWithBarcodeCheck(
      session = session,
      store = store,
      input = com.thsms.shared.domain.model.ProductUpsertInput(
        sku = "MAIN-BEV-001",
        name = "Coffee",
        barcode = "4006381333931",
        barcodeFormat = com.thsms.shared.domain.model.BarcodeFormat.EAN_13,
        unitPriceCents = 1200L,
        costPriceCents = 500L,
        currencyCode = "USD",
      ),
    )
    val failure = assertIs<AppResult.Failure>(dupRes)
    assertIs<com.thsms.shared.core.AppError.Validation>(failure.error)
    assertTrue(authHeaders.all { it == "Bearer firebase_jwt_1" })
  }

  @Test
  fun `phase 3 inventory functions client and read-only firestore gateway send Bearer token and decode decimal math`() = runTest {
    val calledPaths = mutableListOf<String>()
    val authHeaders = mutableListOf<String?>()
    val engine = MockEngine { request ->
      val url = request.url.toString()
      calledPaths.add(url)
      authHeaders.add(request.headers[HttpHeaders.Authorization])
      when {
        url.endsWith("/upsertBranch") -> respond(
          content = """{"result":{"branch":{"id":"br_1","storeId":"store_1","code":"MAIN","name":"Main Warehouse","address":"Dock 1","isDefault":true,"isActive":true,"memberUids":["uid_win_1"]}}}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.endsWith("/receiveInventoryStock") -> respond(
          content = """
            {
              "result": {
                "balance": {
                  "id": "br_1__prod_1",
                  "storeId": "store_1",
                  "branchId": "br_1",
                  "branchName": "Main Warehouse",
                  "productId": "prod_1",
                  "sku": "MAIN-BEV-001",
                  "productName": "Espresso Beans",
                  "unitOfMeasure": "KG",
                  "onHandScaled": 25000,
                  "reservedScaled": 0,
                  "damagedScaled": 0,
                  "reorderPointScaled": 5000,
                  "weightedAvgCostCents": 1200,
                  "valuationCents": 3000,
                  "currencyCode": "USD",
                  "isLowStock": false,
                  "version": 1,
                  "lastMovementId": "mov_1",
                  "memberUids": ["uid_win_1"]
                },
                "movement": {
                  "id": "mov_1",
                  "storeId": "store_1",
                  "branchId": "br_1",
                  "branchName": "Main Warehouse",
                  "productId": "prod_1",
                  "sku": "MAIN-BEV-001",
                  "productName": "Espresso Beans",
                  "unitOfMeasure": "KG",
                  "type": "OPENING",
                  "deltaScaled": 25000,
                  "balanceBeforeScaled": 0,
                  "balanceAfterScaled": 25000,
                  "unitCostCents": 1200,
                  "wacBeforeCents": 0,
                  "wacAfterCents": 1200,
                  "totalValueDeltaCents": 3000,
                  "currencyCode": "USD",
                  "actorUid": "uid_win_1",
                  "actorEmail": "owner@thsms.dev",
                  "idempotencyKey": "idem_1",
                  "memberUids": ["uid_win_1"]
                }
              }
            }
          """.trimIndent(),
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.endsWith("/reconcileBranchInventory") -> respond(
          content = """{"result":{"report":{"id":"rec_1","storeId":"store_1","branchId":"br_1","branchName":"Main Warehouse","checkedBalanceCount":1,"checkedMovementCount":1,"isClean":true,"discrepancies":[],"actorUid":"uid_win_1","actorEmail":"owner@thsms.dev","memberUids":["uid_win_1"]}}}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.endsWith(":runQuery") -> respond(
          content = "[]",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        else -> error("Unexpected URL: $url")
      }
    }

    val httpClient = createThsmsHttpClient(engine)
    val functionsClient = com.thsms.shared.data.remote.FirebaseFunctionsRestClient(httpClient) { testConfig }
    val readClient = com.thsms.shared.data.remote.FirestoreInventoryReadRestClient(httpClient) { testConfig }

    val session = AuthSession(
      user = AuthUser(uid = "uid_win_1", email = "owner@thsms.dev", displayName = "Owner"),
      idToken = "firebase_jwt_1",
      refreshToken = "refresh_tok_1",
      expiresAtEpochMs = Long.MAX_VALUE,
      environment = EnvironmentMode.DEV,
      platformLabel = "Windows",
    )
    val store = com.thsms.shared.domain.model.Store(
      id = "store_1",
      name = "Main Store",
      code = "MAIN",
      currencyCode = "USD",
      timezone = "UTC",
      ownerUid = "uid_win_1",
      environment = EnvironmentMode.DEV,
      memberUids = listOf("uid_win_1"),
    )

    val branchRes = assertIs<AppResult.Success<com.thsms.shared.domain.model.Branch>>(
      functionsClient.upsertBranch(session, store, null, "MAIN", "Main Warehouse", "Dock 1", isDefault = true, isActive = true),
    )
    assertEquals("MAIN", branchRes.value.code)

    val rcvRes = assertIs<AppResult.Success<Pair<com.thsms.shared.domain.model.InventoryBalance, com.thsms.shared.domain.model.InventoryMovement>>>(
      functionsClient.receiveInventoryStock(
        session = session,
        store = store,
        branchId = "br_1",
        productId = "prod_1",
        qtyScaled = 25_000L,
        unitCostCents = 1200L,
        reorderPointScaled = 5_000L,
        unitOfMeasure = com.thsms.shared.domain.model.UnitOfMeasure.KG,
        note = "Initial KG",
        idempotencyKey = "idem_1",
      ),
    )
    assertEquals(25_000L, rcvRes.value.first.onHandScaled)
    assertEquals(3000L, rcvRes.value.first.valuationCents)

    val recRes = assertIs<AppResult.Success<com.thsms.shared.domain.model.ReconciliationReport>>(
      functionsClient.reconcileBranchInventory(session, store, "br_1"),
    )
    assertTrue(recRes.value.isClean)

    val snapRes = assertIs<AppResult.Success<com.thsms.shared.domain.model.InventorySyncSnapshot>>(
      readClient.fetchInventorySnapshot(session, store),
    )
    assertEquals(0, snapRes.value.branches.size)
    assertTrue(calledPaths.none { it.endsWith(":commit") })
    assertTrue(authHeaders.all { it == "Bearer firebase_jwt_1" })
  }

  @Test
  fun `phase 4 POS functions client and read-only firestore gateway send Bearer token and decode invoice snapshot`() = runTest {
    val calledPaths = mutableListOf<String>()
    val authHeaders = mutableListOf<String?>()
    val engine = MockEngine { request ->
      val url = request.url.toString()
      calledPaths.add(url)
      authHeaders.add(request.headers[HttpHeaders.Authorization])
      when {
        url.endsWith("/upsertCustomer") -> respond(
          content = """{"result":{"customer":{"id":"cust_1","storeId":"store_1","name":"Bistro LLC","phone":"555-1212","email":"ap@bistro.test","address":"Main","defaultPricingTier":"WHOLESALE","creditLimitCents":50000,"outstandingBalanceCents":0,"totalSpentCents":0,"notes":"","isActive":true,"memberUids":["uid_win_1"]}}}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.endsWith("/createSale") -> respond(
          content = """{"result":{"invoice":{"id":"inv_1","storeId":"store_1","branchId":"br_1","branchName":"Main","branchCode":"MAIN","invoiceNumber":"INV-MAIN-000001","sequenceNumber":1,"customerId":"cust_1","customerName":"Bistro LLC","customerPhone":"555-1212","pricingTier":"WHOLESALE","lineItems":[{"productId":"prod_1","sku":"COF-1","productName":"Beans","unitOfMeasure":"UNIT","pricingTier":"WHOLESALE","qtyScaled":20000,"unitPriceCents":1500,"lineDiscountCents":0,"lineSubtotalCents":3000,"lineTotalCents":3000,"unitCostCents":900}],"subtotalCents":3000,"discountCents":0,"taxCents":0,"totalCents":3000,"paidCents":1000,"dueCents":2000,"changeCents":0,"currencyCode":"USD","paymentStatus":"PARTIAL","payments":[{"method":"DIGITAL","amountCents":1000,"reference":"QR-1"}],"note":"Partial","cashierUid":"uid_win_1","cashierEmail":"owner@thsms.dev","idempotencyKey":"sale_1","memberUids":["uid_win_1"]}}}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.endsWith("/recordCustomerPayment") -> respond(
          content = """{"result":{"customer":{"id":"cust_1","storeId":"store_1","name":"Bistro LLC","phone":"555-1212","email":"ap@bistro.test","address":"Main","defaultPricingTier":"WHOLESALE","creditLimitCents":50000,"outstandingBalanceCents":0,"totalSpentCents":3000,"notes":"","isActive":true,"memberUids":["uid_win_1"]},"ledgerEntry":{"id":"led_1","storeId":"store_1","customerId":"cust_1","customerName":"Bistro LLC","invoiceId":"inv_1","invoiceNumber":"INV-MAIN-000001","entryType":"PAYMENT","deltaCents":-2000,"balanceAfterCents":0,"paymentMethod":"CASH","reference":"CASH-1","note":"Settled","actorUid":"uid_win_1","actorEmail":"owner@thsms.dev","memberUids":["uid_win_1"]},"invoice":{"id":"inv_1","storeId":"store_1","branchId":"br_1","branchName":"Main","branchCode":"MAIN","invoiceNumber":"INV-MAIN-000001","sequenceNumber":1,"customerId":"cust_1","customerName":"Bistro LLC","customerPhone":"555-1212","pricingTier":"WHOLESALE","lineItems":[],"subtotalCents":3000,"discountCents":0,"taxCents":0,"totalCents":3000,"paidCents":3000,"dueCents":0,"changeCents":0,"currencyCode":"USD","paymentStatus":"PAID","payments":[],"note":"","cashierUid":"uid_win_1","cashierEmail":"owner@thsms.dev","idempotencyKey":"sale_1","memberUids":["uid_win_1"]}}}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.endsWith(":runQuery") -> respond(
          content = "[]",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        else -> error("Unexpected URL: $url")
      }
    }

    val httpClient = createThsmsHttpClient(engine)
    val functionsClient = com.thsms.shared.data.remote.FirebaseFunctionsRestClient(httpClient) { testConfig }
    val posReadClient = com.thsms.shared.data.remote.FirestorePosReadRestClient(httpClient) { testConfig }
    val session = AuthSession(
      user = AuthUser(uid = "uid_win_1", email = "owner@thsms.dev", displayName = "Owner"),
      idToken = "firebase_jwt_1",
      refreshToken = "refresh_tok_1",
      expiresAtEpochMs = Long.MAX_VALUE,
      environment = EnvironmentMode.DEV,
      platformLabel = "Windows",
    )
    val store = com.thsms.shared.domain.model.Store(
      id = "store_1",
      name = "Main Store",
      code = "MAIN",
      currencyCode = "USD",
      timezone = "UTC",
      ownerUid = "uid_win_1",
      environment = EnvironmentMode.DEV,
      memberUids = listOf("uid_win_1"),
    )

    val custRes = assertIs<AppResult.Success<com.thsms.shared.domain.model.Customer>>(
      functionsClient.upsertCustomer(
        session = session,
        store = store,
        customerId = null,
        name = "Bistro LLC",
        phone = "555-1212",
        email = "ap@bistro.test",
        address = "Main",
        defaultPricingTier = com.thsms.shared.domain.model.PricingTier.WHOLESALE,
        creditLimitCents = 50_000L,
        notes = "",
        isActive = true,
      ),
    )
    assertEquals("Bistro LLC", custRes.value.name)

    val saleRes = assertIs<AppResult.Success<com.thsms.shared.domain.model.SaleInvoice>>(
      functionsClient.createSale(
        session = session,
        store = store,
        request = com.thsms.shared.domain.model.CreateSaleRequest(
          branchId = "br_1",
          customerId = "cust_1",
          pricingTier = com.thsms.shared.domain.model.PricingTier.WHOLESALE,
          lines = listOf(com.thsms.shared.domain.model.SaleLineInput("prod_1", com.thsms.shared.domain.model.PricingTier.WHOLESALE, 20_000L, 1500L)),
          payments = listOf(com.thsms.shared.domain.model.SalePaymentInput(com.thsms.shared.domain.model.PaymentMethod.DIGITAL, 1000L, "QR-1")),
          allowCredit = true,
          note = "Partial",
          idempotencyKey = "sale_1",
        ),
      ),
    )
    assertEquals("INV-MAIN-000001", saleRes.value.invoiceNumber)
    assertEquals(com.thsms.shared.domain.model.PaymentStatus.PARTIAL, saleRes.value.paymentStatus)

    val repayRes = assertIs<AppResult.Success<Triple<com.thsms.shared.domain.model.Customer, com.thsms.shared.domain.model.CustomerLedgerEntry, com.thsms.shared.domain.model.SaleInvoice?>>>(
      functionsClient.recordCustomerPayment(
        session = session,
        store = store,
        customerId = "cust_1",
        invoiceId = "inv_1",
        amountCents = 2000L,
        method = com.thsms.shared.domain.model.PaymentMethod.CASH,
        reference = "CASH-1",
        note = "Settled",
        idempotencyKey = "cpay_1",
      ),
    )
    assertEquals(0L, repayRes.value.first.outstandingBalanceCents)
    assertEquals(com.thsms.shared.domain.model.PaymentStatus.PAID, repayRes.value.third?.paymentStatus)

    val snapRes = assertIs<AppResult.Success<com.thsms.shared.domain.model.PosSyncSnapshot>>(
      posReadClient.fetchPosSnapshot(session, store),
    )
    assertEquals(0, snapRes.value.invoices.size)
    assertTrue(calledPaths.none { it.endsWith(":commit") })
    assertTrue(authHeaders.all { it == "Bearer firebase_jwt_1" })
  }

  @Test
  fun `phase 5 finance functions client and read-only firestore gateway send Bearer token and decode full lifecycle`() = runTest {
    val calledPaths = mutableListOf<String>()
    val authHeaders = mutableListOf<String?>()
    val engine = MockEngine { request ->
      val url = request.url.toString()
      calledPaths.add(url)
      authHeaders.add(request.headers[HttpHeaders.Authorization])
      when {
        url.endsWith("/upsertSupplier") -> respond(
          content = """{"result":{"supplier":{"id":"sup_1","storeId":"store_1","name":"Roastery Supply","contactName":"Sam","phone":"555-0100","email":"ap@roastery.test","address":"Dock 9","taxId":"TAX-99","paymentTermsDays":30,"payableBalanceCents":0,"totalPurchasedCents":0,"notes":"","isActive":true,"memberUids":["uid_win_1"]}}}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.endsWith("/createPurchaseOrder") -> respond(
          content = """{"result":{"purchaseOrder":{"id":"po_1","storeId":"store_1","branchId":"br_1","branchName":"Main","branchCode":"MAIN","poNumber":"PO-MAIN-000001","sequenceNumber":1,"supplierId":"sup_1","supplierName":"Roastery Supply","status":"ORDERED","lines":[{"productId":"prod_1","sku":"COF-1","productName":"Beans","unitOfMeasure":"UNIT","orderedScaled":40000,"receivedScaled":0,"returnedScaled":0,"unitCostCents":1000,"lineTotalCents":4000}],"subtotalCents":4000,"taxCents":0,"totalCents":4000,"receivedTotalCents":0,"note":"Initial PO","actorUid":"uid_win_1","actorEmail":"owner@thsms.dev","idempotencyKey":"po_1","memberUids":["uid_win_1"]}}}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.endsWith("/receivePurchaseOrder") -> respond(
          content = """{"result":{"purchaseOrder":{"id":"po_1","storeId":"store_1","branchId":"br_1","branchName":"Main","branchCode":"MAIN","poNumber":"PO-MAIN-000001","sequenceNumber":1,"supplierId":"sup_1","supplierName":"Roastery Supply","status":"PARTIALLY_RECEIVED","lines":[{"productId":"prod_1","sku":"COF-1","productName":"Beans","unitOfMeasure":"UNIT","orderedScaled":40000,"receivedScaled":20000,"returnedScaled":0,"unitCostCents":1000,"lineTotalCents":4000}],"subtotalCents":4000,"taxCents":0,"totalCents":4000,"receivedTotalCents":2000,"note":"","actorUid":"uid_win_1","actorEmail":"owner@thsms.dev","idempotencyKey":"po_1","memberUids":["uid_win_1"]},"supplierInvoice":{"id":"sinv_1","storeId":"store_1","branchId":"br_1","branchName":"Main","supplierId":"sup_1","supplierName":"Roastery Supply","purchaseOrderId":"po_1","poNumber":"PO-MAIN-000001","invoiceNumber":"BILL-MAIN-000001","vendorInvoiceNumber":"V-101","subtotalCents":2000,"taxCents":0,"totalCents":2000,"paidCents":0,"dueCents":2000,"currencyCode":"USD","status":"OPEN","note":"","actorUid":"uid_win_1","actorEmail":"owner@thsms.dev","idempotencyKey":"sinv_1","memberUids":["uid_win_1"]}}}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.endsWith("/recordSupplierPayment") -> respond(
          content = """{"result":{"supplierPayment":{"id":"spay_1","storeId":"store_1","branchId":"br_1","supplierId":"sup_1","supplierName":"Roastery Supply","method":"DIGITAL","amountCents":2000,"allocatedCents":2000,"reference":"ACH-77","allocations":[{"targetId":"sinv_1","targetNumber":"BILL-MAIN-000001","amountCents":2000}],"note":"Paid","actorUid":"uid_win_1","actorEmail":"owner@thsms.dev","idempotencyKey":"spay_1","memberUids":["uid_win_1"]},"supplier":{"id":"sup_1","storeId":"store_1","name":"Roastery Supply","payableBalanceCents":0,"totalPurchasedCents":2000,"isActive":true,"memberUids":["uid_win_1"]},"ledgerEntry":{"id":"sled_1","storeId":"store_1","supplierId":"sup_1","supplierName":"Roastery Supply","referenceId":"spay_1","referenceNumber":"ACH-77","entryType":"PAYMENT","deltaCents":-2000,"balanceAfterCents":0,"paymentMethod":"DIGITAL","reference":"ACH-77","note":"Paid","actorUid":"uid_win_1","actorEmail":"owner@thsms.dev","memberUids":["uid_win_1"]}}}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.endsWith("/createSalesReturn") -> respond(
          content = """{"result":{"salesReturn":{"id":"sret_1","storeId":"store_1","branchId":"br_1","branchName":"Main","returnNumber":"SRET-MAIN-000001","invoiceId":"inv_1","invoiceNumber":"INV-MAIN-000001","customerId":"cust_1","customerName":"Bistro LLC","refundMethod":"CASH","reference":"CASH-RET-1","lines":[{"productId":"prod_1","sku":"COF-1","productName":"Beans","unitOfMeasure":"UNIT","qtyScaled":10000,"unitPriceCents":1500,"lineRefundCents":1500,"condition":"DAMAGED"}],"totalRefundCents":1500,"currencyCode":"USD","reason":"Torn bag","note":"","actorUid":"uid_win_1","actorEmail":"owner@thsms.dev","idempotencyKey":"sret_1","memberUids":["uid_win_1"]}}}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.endsWith("/createPurchaseReturn") -> respond(
          content = """{"result":{"purchaseReturn":{"id":"pret_1","storeId":"store_1","branchId":"br_1","branchName":"Main","returnNumber":"PRET-MAIN-000001","supplierId":"sup_1","supplierName":"Roastery Supply","purchaseOrderId":"po_1","poNumber":"PO-MAIN-000001","supplierInvoiceId":"sinv_1","refundMethod":"SUPPLIER_CREDIT","reference":"RMA-1","lines":[{"productId":"prod_1","sku":"COF-1","productName":"Beans","unitOfMeasure":"UNIT","qtyScaled":10000,"unitCostCents":1000,"lineTotalCents":1000}],"totalCreditCents":1000,"currencyCode":"USD","reason":"Wrong roast","note":"","actorUid":"uid_win_1","actorEmail":"owner@thsms.dev","idempotencyKey":"pret_1","memberUids":["uid_win_1"]}}}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.endsWith("/recordExpense") -> respond(
          content = """{"result":{"expense":{"id":"exp_1","storeId":"store_1","branchId":"br_1","branchName":"Main","expenseNumber":"EXP-MAIN-000001","category":"UTILITIES","vendorName":"City Power","description":"Electric bill","amountCents":4500,"paymentMethod":"DIGITAL","reference":"ACH-PWR-1","currencyCode":"USD","actorUid":"uid_win_1","actorEmail":"owner@thsms.dev","idempotencyKey":"exp_1","memberUids":["uid_win_1"]},"cashbookEntry":{"id":"cb_1","storeId":"store_1","branchId":"br_1","branchName":"Main","businessDate":"2026-12-10","entryType":"EXPENSE_OUT","direction":"OUT","method":"DIGITAL","amountCents":4500,"referenceId":"exp_1","referenceNumber":"EXP-MAIN-000001","transactionReference":"ACH-PWR-1","counterpartyName":"City Power","note":"Electric bill","actorUid":"uid_win_1","actorEmail":"owner@thsms.dev","idempotencyKey":"exp_1","memberUids":["uid_win_1"]}}}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.endsWith("/recordCashbookAdjustment") -> respond(
          content = """{"result":{"cashbookEntry":{"id":"cb_open_1","storeId":"store_1","branchId":"br_1","branchName":"Main","businessDate":"2026-12-10","entryType":"OPENING_FLOAT","direction":"IN","method":"CASH","amountCents":10000,"referenceId":"cb_open_1","referenceNumber":"FLOAT-1","transactionReference":"FLOAT-AM","counterpartyName":"Safe","note":"Morning drawer","actorUid":"uid_win_1","actorEmail":"owner@thsms.dev","idempotencyKey":"cb_open_1","memberUids":["uid_win_1"]}}}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.endsWith("/closeDailyRegister") -> respond(
          content = """{"result":{"dailyClosing":{"id":"close_1","storeId":"store_1","branchId":"br_1","branchName":"Main","branchCode":"MAIN","closingNumber":"CLOSE-MAIN-20261210","businessDate":"2026-12-10","openingCashCents":10000,"cashInCents":0,"cashOutCents":1500,"expectedCashCents":8500,"countedCashCents":8500,"varianceCents":0,"digitalInCents":0,"digitalOutCents":6500,"grossSalesCents":0,"salesReturnsCents":1500,"expensesCents":4500,"supplierPaymentsCents":2000,"customerCollectionsCents":0,"entryCount":3,"currencyCode":"USD","note":"Balanced","closedByUid":"uid_win_1","closedByEmail":"owner@thsms.dev","idempotencyKey":"close_1","memberUids":["uid_win_1"]}}}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.endsWith("/recordCustomerPayment") -> respond(
          content = """{"result":{"customer":{"id":"cust_1","storeId":"store_1","name":"Bistro LLC","outstandingBalanceCents":0,"totalSpentCents":3000,"isActive":true,"memberUids":["uid_win_1"]},"ledgerEntry":{"id":"led_alloc","storeId":"store_1","customerId":"cust_1","customerName":"Bistro LLC","invoiceId":"inv_1","invoiceNumber":"INV-MAIN-000001","entryType":"PAYMENT","deltaCents":-2000,"balanceAfterCents":0,"paymentMethod":"DIGITAL","reference":"ACH-CUST","note":"","actorUid":"uid_win_1","actorEmail":"owner@thsms.dev","memberUids":["uid_win_1"]}}}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        url.endsWith(":runQuery") -> respond(
          content = "[]",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
        else -> error("Unexpected URL: $url")
      }
    }

    val httpClient = createThsmsHttpClient(engine)
    val functionsClient = com.thsms.shared.data.remote.FirebaseFunctionsRestClient(httpClient) { testConfig }
    val financeReadClient = com.thsms.shared.data.remote.FirestoreFinanceReadRestClient(httpClient) { testConfig }
    val session = AuthSession(
      user = AuthUser(uid = "uid_win_1", email = "owner@thsms.dev", displayName = "Owner"),
      idToken = "firebase_jwt_1",
      refreshToken = "refresh_tok_1",
      expiresAtEpochMs = Long.MAX_VALUE,
      environment = EnvironmentMode.DEV,
      platformLabel = "Windows",
    )
    val store = com.thsms.shared.domain.model.Store(
      id = "store_1",
      name = "Main Store",
      code = "MAIN",
      currencyCode = "USD",
      timezone = "UTC",
      ownerUid = "uid_win_1",
      environment = EnvironmentMode.DEV,
      memberUids = listOf("uid_win_1"),
    )

    val supRes = assertIs<AppResult.Success<com.thsms.shared.domain.model.Supplier>>(
      functionsClient.upsertSupplier(session, store, null, "Roastery Supply", "Sam", "555-0100", "ap@roastery.test", "Dock 9", "TAX-99", 30, "", true),
    )
    assertEquals("Roastery Supply", supRes.value.name)

    val poRes = assertIs<AppResult.Success<com.thsms.shared.domain.model.PurchaseOrder>>(
      functionsClient.createPurchaseOrder(
        session,
        store,
        com.thsms.shared.domain.model.CreatePurchaseOrderRequest(
          branchId = "br_1",
          supplierId = "sup_1",
          lines = listOf(com.thsms.shared.domain.model.CreatePurchaseOrderLineInput("prod_1", 40_000L, 1000L)),
          idempotencyKey = "po_1",
        ),
      ),
    )
    assertEquals("PO-MAIN-000001", poRes.value.poNumber)

    val rcvRes = assertIs<AppResult.Success<Pair<com.thsms.shared.domain.model.PurchaseOrder, com.thsms.shared.domain.model.SupplierInvoice?>>>(
      functionsClient.receivePurchaseOrder(
        session,
        store,
        com.thsms.shared.domain.model.ReceivePurchaseOrderRequest(
          purchaseOrderId = "po_1",
          lines = listOf(com.thsms.shared.domain.model.ReceivePurchaseOrderLineInput("prod_1", 20_000L, 1000L)),
          autoCreateInvoice = true,
          vendorInvoiceNumber = "V-101",
          idempotencyKey = "porcv_1",
        ),
      ),
    )
    assertEquals(com.thsms.shared.domain.model.PurchaseOrderStatus.PARTIALLY_RECEIVED, rcvRes.value.first.status)
    assertEquals("BILL-MAIN-000001", rcvRes.value.second?.invoiceNumber)

    val spayRes = assertIs<AppResult.Success<Triple<com.thsms.shared.domain.model.SupplierPaymentRecord, com.thsms.shared.domain.model.Supplier, com.thsms.shared.domain.model.SupplierLedgerEntry>>>(
      functionsClient.recordSupplierPayment(
        session,
        store,
        com.thsms.shared.domain.model.RecordSupplierPaymentRequest(
          branchId = "br_1",
          supplierId = "sup_1",
          amountCents = 2000L,
          method = com.thsms.shared.domain.model.PaymentMethod.DIGITAL,
          reference = "ACH-77",
          allocations = listOf(com.thsms.shared.domain.model.PaymentAllocationInput("sinv_1", 2000L)),
          autoAllocateFifo = false,
          idempotencyKey = "spay_1",
        ),
      ),
    )
    assertEquals("sinv_1", spayRes.value.first.allocations.single().targetInvoiceId)
    assertEquals("BILL-MAIN-000001", spayRes.value.first.allocations.single().invoiceNumber)

    val sretRes = assertIs<AppResult.Success<com.thsms.shared.domain.model.SalesReturnRecord>>(
      functionsClient.createSalesReturn(
        session,
        store,
        com.thsms.shared.domain.model.CreateSalesReturnRequest(
          invoiceId = "inv_1",
          lines = listOf(com.thsms.shared.domain.model.SalesReturnLineInput("prod_1", 10_000L, com.thsms.shared.domain.model.ReturnItemCondition.DAMAGED)),
          refundMethod = com.thsms.shared.domain.model.ReturnRefundMethod.CASH,
          reference = "CASH-RET-1",
          reason = "Torn bag",
          idempotencyKey = "sret_1",
        ),
      ),
    )
    assertEquals(com.thsms.shared.domain.model.ReturnItemCondition.DAMAGED, sretRes.value.lines.single().condition)

    val pretRes = assertIs<AppResult.Success<com.thsms.shared.domain.model.PurchaseReturnRecord>>(
      functionsClient.createPurchaseReturn(
        session,
        store,
        com.thsms.shared.domain.model.CreatePurchaseReturnRequest(
          purchaseOrderId = "po_1",
          supplierInvoiceId = "sinv_1",
          lines = listOf(com.thsms.shared.domain.model.PurchaseReturnLineInput("prod_1", 10_000L)),
          refundMethod = com.thsms.shared.domain.model.ReturnRefundMethod.SUPPLIER_CREDIT,
          reference = "RMA-1",
          reason = "Wrong roast",
          idempotencyKey = "pret_1",
        ),
      ),
    )
    assertEquals("PRET-MAIN-000001", pretRes.value.returnNumber)

    val expRes = assertIs<AppResult.Success<Pair<com.thsms.shared.domain.model.ExpenseRecord, com.thsms.shared.domain.model.CashbookEntry>>>(
      functionsClient.recordExpense(
        session,
        store,
        com.thsms.shared.domain.model.RecordExpenseRequest(
          branchId = "br_1",
          category = com.thsms.shared.domain.model.ExpenseCategory.UTILITIES,
          vendorName = "City Power",
          description = "Electric bill",
          amountCents = 4500L,
          paymentMethod = com.thsms.shared.domain.model.PaymentMethod.DIGITAL,
          reference = "ACH-PWR-1",
          idempotencyKey = "exp_1",
        ),
      ),
    )
    assertEquals("EXP-MAIN-000001", expRes.value.first.expenseNumber)

    val cbRes = assertIs<AppResult.Success<com.thsms.shared.domain.model.CashbookEntry>>(
      functionsClient.recordCashbookAdjustment(
        session,
        store,
        com.thsms.shared.domain.model.RecordCashbookAdjustmentRequest(
          branchId = "br_1",
          entryType = com.thsms.shared.domain.model.CashbookEntryType.OPENING_FLOAT,
          method = com.thsms.shared.domain.model.PaymentMethod.CASH,
          amountCents = 10_000L,
          transactionReference = "FLOAT-AM",
          businessDate = "2026-12-10",
          idempotencyKey = "cb_open_1",
        ),
      ),
    )
    assertEquals(com.thsms.shared.domain.model.CashbookEntryType.OPENING_FLOAT, cbRes.value.entryType)

    val closeRes = assertIs<AppResult.Success<com.thsms.shared.domain.model.DailyClosingRecord>>(
      functionsClient.closeDailyRegister(
        session,
        store,
        com.thsms.shared.domain.model.CloseDailyRegisterRequest(
          branchId = "br_1",
          businessDate = "2026-12-10",
          openingCashCents = 10_000L,
          countedCashCents = 8_500L,
          note = "Balanced",
          idempotencyKey = "close_1",
        ),
      ),
    )
    assertEquals(8500L, closeRes.value.expectedCashCents)
    assertEquals(0L, closeRes.value.varianceCents)

    val allocPayRes = assertIs<AppResult.Success<Triple<com.thsms.shared.domain.model.Customer, com.thsms.shared.domain.model.CustomerLedgerEntry, com.thsms.shared.domain.model.SaleInvoice?>>>(
      functionsClient.recordCustomerPayment(
        session = session,
        store = store,
        customerId = "cust_1",
        invoiceId = "inv_1",
        amountCents = 2000L,
        method = com.thsms.shared.domain.model.PaymentMethod.DIGITAL,
        reference = "ACH-CUST",
        note = "",
        idempotencyKey = "cpay_alloc_1",
        allocations = listOf(com.thsms.shared.domain.model.PaymentAllocationInput("inv_1", 2000L)),
      ),
    )
    assertEquals(0L, allocPayRes.value.first.outstandingBalanceCents)

    val snapRes = assertIs<AppResult.Success<com.thsms.shared.domain.model.FinanceSyncSnapshot>>(
      financeReadClient.fetchFinanceSnapshot(session, store),
    )
    assertEquals(0, snapRes.value.suppliers.size)
    assertTrue(calledPaths.none { it.endsWith(":commit") })
    assertTrue(authHeaders.all { it == "Bearer firebase_jwt_1" })
  }
}
