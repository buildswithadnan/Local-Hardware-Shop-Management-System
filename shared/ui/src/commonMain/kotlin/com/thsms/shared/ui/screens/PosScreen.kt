package com.thsms.shared.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Percent
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.thsms.shared.business.KeyboardWedgeScannerDetector
import com.thsms.shared.business.PosPricingCalculator
import com.thsms.shared.business.PriceFormatter
import com.thsms.shared.business.QuantityFixedPoint
import com.thsms.shared.business.ThsmsCatalogCoordinator
import com.thsms.shared.business.ThsmsFinanceCoordinator
import com.thsms.shared.business.ThsmsInventoryCoordinator
import com.thsms.shared.business.ThsmsPosCoordinator
import com.thsms.shared.business.ThsmsPosState
import com.thsms.shared.core.AppResult
import com.thsms.shared.core.currentEpochMillis
import com.thsms.shared.domain.model.Branch
import com.thsms.shared.domain.model.CartLineItem
import com.thsms.shared.domain.model.Customer
import com.thsms.shared.domain.model.InventoryBalance
import com.thsms.shared.domain.model.PricingTier
import com.thsms.shared.domain.model.Product
import com.thsms.shared.domain.model.SaleInvoice
import com.thsms.shared.domain.model.SessionState
import com.thsms.shared.ui.components.StatusBanner
import com.thsms.shared.ui.platform.CatalogPlatformActions
import com.thsms.shared.ui.platform.ProductImageThumbnail
import kotlinx.coroutines.launch

@Composable
fun PosScreen(
  authState: SessionState.Authenticated,
  posCoordinator: ThsmsPosCoordinator,
  catalogCoordinator: ThsmsCatalogCoordinator,
  inventoryCoordinator: ThsmsInventoryCoordinator,
  platformActions: CatalogPlatformActions,
  onSaleCompleted: () -> Unit,
  modifier: Modifier = Modifier,
  financeCoordinator: ThsmsFinanceCoordinator? = null,
) {
  val posState by posCoordinator.state.collectAsState()
  val catalogState by catalogCoordinator.state.collectAsState()
  val inventoryState by inventoryCoordinator.state.collectAsState()

  val session = authState.session
  val store = authState.activeStore
  val canManageCustomers = authState.capabilities.canManageCustomers
  val scope = rememberCoroutineScope()
  val wedgeDetector = remember { KeyboardWedgeScannerDetector() }

  LaunchedEffect(inventoryState.branches) {
    posCoordinator.ensureBranchSelected(inventoryState.branches)
  }

  var activeTab by remember { mutableIntStateOf(0) }
  var showCheckoutDialog by remember { mutableStateOf(false) }
  var editingCartLine by remember { mutableStateOf<CartLineItem?>(null) }
  var showDiscountTaxDialog by remember { mutableStateOf(false) }
  var customerEditorTarget by remember { mutableStateOf<Pair<Boolean, Customer?>>(false to null) }
  var paymentDialogTarget by remember { mutableStateOf<Pair<Customer, SaleInvoice?>?>(null) }
  var salesReturnTargetInvoice by remember { mutableStateOf<SaleInvoice?>(null) }

  val activeBranch: Branch? = inventoryState.branches.firstOrNull { it.id == posState.selectedBranchId }
    ?: inventoryState.branches.firstOrNull { it.isDefault }
    ?: inventoryState.branches.firstOrNull()

  val branchBalances = remember(inventoryState.allBalances, activeBranch?.id) {
    val branchId = activeBranch?.id
    if (branchId != null) {
      inventoryState.allBalances.filter { it.branchId == branchId }.associateBy { it.productId }
    } else {
      emptyMap()
    }
  }

  val filteredProducts = remember(catalogState.products, posState.searchQuery) {
    val q = posState.searchQuery.trim().lowercase()
    catalogState.products.filter { p ->
      p.isActive && (
        q.isEmpty() ||
          p.name.lowercase().contains(q) ||
          p.sku.lowercase().contains(q) ||
          p.barcode.lowercase().contains(q)
        )
    }
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .onPreviewKeyEvent { keyEvent ->
        if (keyEvent.type == KeyEventType.KeyDown) {
          val now = currentEpochMillis()
          when {
            keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter || keyEvent.key == Key.Tab -> {
              val scanned = wedgeDetector.onTerminator(now)
              if (scanned != null) {
                posCoordinator.addProductByBarcode(scanned, catalogState.products, branchBalances.values.toList())
                true
              } else {
                false
              }
            }
            keyEvent.utf16CodePoint in 32..126 -> {
              wedgeDetector.onCharacter(keyEvent.utf16CodePoint.toChar(), now)
              false
            }
            else -> false
          }
        } else {
          false
        }
      },
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    StatusBanner(
      error = posState.bannerError,
      info = posState.bannerInfo,
      onDismiss = posCoordinator::clearBanners,
    )

    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      inventoryState.branches.forEach { branch ->
        FilterChip(
          selected = activeBranch?.id == branch.id,
          onClick = { posCoordinator.selectBranch(branch) },
          label = { Text("${branch.code} • ${branch.name}") },
          modifier = Modifier.testTag("pos_branch_${branch.code}"),
        )
      }
      Spacer(Modifier.weight(1f, fill = false))
      IconButton(
        onClick = {
          posCoordinator.syncPos(session, store)
          inventoryCoordinator.syncInventory(session, store)
        },
        enabled = !posState.isBusy,
        modifier = Modifier.size(48.dp).testTag("pos_refresh_button"),
      ) {
        Icon(Icons.Filled.Refresh, contentDescription = "Refresh POS")
      }
    }

    PrimaryTabRow(selectedTabIndex = activeTab) {
      Tab(
        selected = activeTab == 0,
        onClick = { activeTab = 0 },
        text = { Text("Register (${posState.cartLines.size})") },
        modifier = Modifier.testTag("pos_tab_register"),
      )
      Tab(
        selected = activeTab == 1,
        onClick = { activeTab = 1 },
        text = { Text("Invoices (${posState.invoices.size})") },
        modifier = Modifier.testTag("pos_tab_invoices"),
      )
      Tab(
        selected = activeTab == 2,
        onClick = { activeTab = 2 },
        text = { Text("Customers (${posState.customers.size})") },
        modifier = Modifier.testTag("pos_tab_customers"),
      )
    }

    when (activeTab) {
      0 -> RegisterTabContent(
        posState = posState,
        products = filteredProducts,
        allProducts = catalogState.products,
        branchBalances = branchBalances,
        activeBranch = activeBranch,
        supportsCameraScanner = platformActions.supportsCameraScanner,
        onSearchChanged = posCoordinator::updateSearchQuery,
        onCameraScan = {
          platformActions.openCameraBarcodeScanner { scanned ->
            posCoordinator.addProductByBarcode(scanned, catalogState.products, branchBalances.values.toList())
          }
        },
        onSubmitBarcode = { code ->
          posCoordinator.addProductByBarcode(code, catalogState.products, branchBalances.values.toList())
        },
        onSelectProduct = { product, bal -> posCoordinator.addProductToCart(product, bal) },
        onSelectTier = posCoordinator::setPricingTier,
        onSelectCustomer = posCoordinator::selectCustomer,
        onAddCustomer = { customerEditorTarget = true to null },
        onEditLine = { editingCartLine = it },
        onRemoveLine = posCoordinator::removeCartLine,
        onIncrementLine = { line ->
          posCoordinator.addProductToCart(line.product, branchBalances[line.product.id], QuantityFixedPoint.SCALE)
        },
        onDecrementLine = { line ->
          val nextScaled = line.qtyScaled - QuantityFixedPoint.SCALE
          if (nextScaled <= 0L) {
            posCoordinator.removeCartLine(line.product.id)
          } else {
            val formatted = QuantityFixedPoint.formatScaled(nextScaled, line.unitOfMeasure, includeUom = false)
            posCoordinator.updateCartLine(line.product.id, formatted, line.lineDiscountCents)
          }
        },
        onOpenDiscountTax = { showDiscountTaxDialog = true },
        onClearCart = posCoordinator::clearCart,
        onOpenCheckout = { showCheckoutDialog = true },
      )

      1 -> PosInvoicesTab(
        posState = posState,
        canProcessReturns = authState.capabilities.canProcessReturns && financeCoordinator != null,
        onSearchOrFilter = posCoordinator::updateInvoiceFilter,
        onOpenReceipt = posCoordinator::selectInvoiceForPreview,
        onExportPdf = { inv ->
          scope.launch {
            when (val res = platformActions.exportInvoicePdf(inv, store)) {
              is AppResult.Success -> posCoordinator.setInfoBanner("Exported ${inv.invoiceNumber}.pdf")
              is AppResult.Failure -> posCoordinator.setErrorBanner(res.error.message)
            }
          }
        },
        onPrintReceipt = { inv ->
          scope.launch {
            when (val res = platformActions.printSaleReceipt(inv, store)) {
              is AppResult.Success -> Unit
              is AppResult.Failure -> posCoordinator.setErrorBanner(res.error.message)
            }
          }
        },
        onShareWhatsApp = { inv ->
          scope.launch {
            when (val res = platformActions.shareInvoiceOnWhatsApp(inv, store)) {
              is AppResult.Success -> Unit
              is AppResult.Failure -> posCoordinator.setErrorBanner(res.error.message)
            }
          }
        },
        onCollectDue = { inv ->
          val cust = posState.customers.firstOrNull { it.id == inv.customerId }
          if (cust != null) {
            paymentDialogTarget = cust to inv
          } else {
            posCoordinator.setErrorBanner("Customer record for invoice ${inv.invoiceNumber} is unavailable.")
          }
        },
        onReturnInvoice = { inv ->
          salesReturnTargetInvoice = inv
        },
      )

      else -> PosCustomersTab(
        posState = posState,
        canManageCustomers = canManageCustomers,
        currencyCode = store.currencyCode,
        onSelectCustomerForRegister = { cust ->
          posCoordinator.selectCustomer(cust)
          activeTab = 0
        },
        onNewCustomer = { customerEditorTarget = true to null },
        onEditCustomer = { cust -> customerEditorTarget = true to cust },
        onRecordPayment = { cust -> paymentDialogTarget = cust to null },
      )
    }
  }

  if (showCheckoutDialog && activeBranch != null) {
    PosCheckoutDialog(
      currencyCode = store.currencyCode,
      branchName = activeBranch.name,
      cartLines = posState.cartLines,
      orderDiscountCents = posState.orderDiscountCents,
      taxCents = posState.taxCents,
      baseTotals = posState.cartTotals,
      selectedCustomer = posState.selectedCustomer,
      isBusy = posState.isBusy,
      onDismiss = { showCheckoutDialog = false },
      onConfirmSale = { payments, allowCredit, note ->
        posCoordinator.completeSale(
          session = session,
          store = store,
          payments = payments,
          allowCredit = allowCredit,
          note = note,
          onCompleted = {
            showCheckoutDialog = false
            onSaleCompleted()
          },
        )
      },
    )
  }

  editingCartLine?.let { line ->
    CartLineEditDialog(
      line = line,
      currencyCode = store.currencyCode,
      onDismiss = { editingCartLine = null },
      onSave = { qtyInput, discountCents ->
        posCoordinator.updateCartLine(line.product.id, qtyInput, discountCents)
        editingCartLine = null
      },
      onRemove = {
        posCoordinator.removeCartLine(line.product.id)
        editingCartLine = null
      },
    )
  }

  if (showDiscountTaxDialog) {
    OrderDiscountTaxDialog(
      currencyCode = store.currencyCode,
      currentOrderDiscountCents = posState.orderDiscountCents,
      currentTaxCents = posState.taxCents,
      onDismiss = { showDiscountTaxDialog = false },
      onSave = { orderDisc, tax ->
        posCoordinator.setOrderDiscountAndTax(orderDisc, tax)
        showDiscountTaxDialog = false
      },
    )
  }

  posState.lastCompletedInvoice?.let { inv ->
    val targetCust = inv.customerId?.let { cid -> posState.customers.firstOrNull { it.id == cid } }
    SaleInvoiceReceiptDialog(
      invoice = inv,
      store = store,
      onExportPdf = {
        scope.launch {
          when (val res = platformActions.exportInvoicePdf(inv, store)) {
            is AppResult.Success -> posCoordinator.setInfoBanner("Exported ${inv.invoiceNumber}.pdf")
            is AppResult.Failure -> posCoordinator.setErrorBanner(res.error.message)
          }
        }
      },
      onPrintReceipt = {
        scope.launch {
          when (val res = platformActions.printSaleReceipt(inv, store)) {
            is AppResult.Success -> Unit
            is AppResult.Failure -> posCoordinator.setErrorBanner(res.error.message)
          }
        }
      },
      onShareWhatsApp = {
        scope.launch {
          when (val res = platformActions.shareInvoiceOnWhatsApp(inv, store)) {
            is AppResult.Success -> Unit
            is AppResult.Failure -> posCoordinator.setErrorBanner(res.error.message)
          }
        }
      },
      onRecordDuePayment = if (inv.dueCents > 0L && targetCust != null) {
        {
          posCoordinator.dismissCompletedInvoice()
          paymentDialogTarget = targetCust to inv
        }
      } else {
        null
      },
      onDismiss = posCoordinator::dismissCompletedInvoice,
    )
  }

  if (customerEditorTarget.first) {
    val existing = customerEditorTarget.second
    CustomerEditorDialog(
      existing = existing,
      currencyCode = store.currencyCode,
      isBusy = posState.isBusy,
      onDismiss = { customerEditorTarget = false to null },
      onSave = { name, phone, email, address, tier, creditLimitCents, notes ->
        posCoordinator.saveCustomer(
          session = session,
          store = store,
          customerId = existing?.id,
          name = name,
          phone = phone,
          email = email,
          address = address,
          defaultPricingTier = tier,
          creditLimitCents = creditLimitCents,
          notes = notes,
        )
        customerEditorTarget = false to null
      },
    )
  }

  paymentDialogTarget?.let { (cust, targetInv) ->
    val custInvoices = posState.invoices.filter { it.customerId == cust.id && it.dueCents > 0L }
    RecordCustomerPaymentDialog(
      customer = cust,
      targetInvoice = targetInv,
      openInvoices = custInvoices,
      currencyCode = store.currencyCode,
      isBusy = posState.isBusy,
      onDismiss = { paymentDialogTarget = null },
      onSubmit = { amountCents, method, reference, note, allocations ->
        posCoordinator.recordCustomerPayment(
          session = session,
          store = store,
          customerId = cust.id,
          invoiceId = targetInv?.id ?: allocations.firstOrNull()?.invoiceId,
          amountCents = amountCents,
          method = method,
          reference = reference,
          note = note,
          allocations = allocations,
        )
        financeCoordinator?.syncFinance(session, store)
        paymentDialogTarget = null
      },
    )
  }

  salesReturnTargetInvoice?.let { inv ->
    val fc = financeCoordinator
    if (fc != null) {
      val financeState by fc.state.collectAsState()
      CreateSalesReturnDialog(
        availableInvoices = listOf(inv),
        initialInvoice = inv,
        currencyCode = store.currencyCode,
        isBusy = financeState.isBusy,
        onDismiss = { salesReturnTargetInvoice = null },
        onSubmit = { invoiceId, lines, refundMethod, reference, reason, note ->
          fc.createSalesReturn(
            session = session,
            store = store,
            invoiceId = invoiceId,
            lines = lines,
            refundMethod = refundMethod,
            reference = reference,
            reason = reason,
            note = note,
            onCompleted = {
              posCoordinator.syncPos(session, store)
              inventoryCoordinator.syncInventory(session, store)
              posCoordinator.setInfoBanner("Processed return for ${inv.invoiceNumber}.")
            },
          )
          salesReturnTargetInvoice = null
        },
      )
    }
  }
}

@Composable
private fun RegisterTabContent(
  posState: ThsmsPosState,
  products: List<Product>,
  allProducts: List<Product>,
  branchBalances: Map<String, InventoryBalance>,
  activeBranch: Branch?,
  supportsCameraScanner: Boolean,
  onSearchChanged: (String) -> Unit,
  onCameraScan: () -> Unit,
  onSubmitBarcode: (String) -> Boolean,
  onSelectProduct: (Product, InventoryBalance?) -> Unit,
  onSelectTier: (PricingTier) -> Unit,
  onSelectCustomer: (Customer?) -> Unit,
  onAddCustomer: () -> Unit,
  onEditLine: (CartLineItem) -> Unit,
  onRemoveLine: (String) -> Unit,
  onIncrementLine: (CartLineItem) -> Unit,
  onDecrementLine: (CartLineItem) -> Unit,
  onOpenDiscountTax: () -> Unit,
  onClearCart: () -> Unit,
  onOpenCheckout: () -> Unit,
) {
  var mobileSubView by remember { mutableIntStateOf(0) } // 0 = Products, 1 = Cart

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val isWide = maxWidth >= 820.dp

    if (isWide) {
      Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(modifier = Modifier.weight(1.3f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          RegisterSearchAndScanBar(
            searchQuery = posState.searchQuery,
            supportsCameraScanner = supportsCameraScanner,
            onSearchChanged = onSearchChanged,
            onCameraScan = onCameraScan,
            onSubmitBarcode = onSubmitBarcode,
          )
          RegisterProductGrid(
            products = products,
            allProductsEmpty = allProducts.isEmpty(),
            branchBalances = branchBalances,
            pricingTier = posState.pricingTier,
            onSelectProduct = onSelectProduct,
            modifier = Modifier.weight(1f),
          )
        }

        RegisterCartPanel(
          posState = posState,
          activeBranch = activeBranch,
          onSelectTier = onSelectTier,
          onSelectCustomer = onSelectCustomer,
          onAddCustomer = onAddCustomer,
          onEditLine = onEditLine,
          onRemoveLine = onRemoveLine,
          onIncrementLine = onIncrementLine,
          onDecrementLine = onDecrementLine,
          onOpenDiscountTax = onOpenDiscountTax,
          onClearCart = onClearCart,
          onOpenCheckout = onOpenCheckout,
          modifier = Modifier.weight(1f).fillMaxHeight(),
        )
      }
    } else {
      Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          FilterChip(
            selected = mobileSubView == 0,
            onClick = { mobileSubView = 0 },
            label = { Text("Items (${products.size})") },
            modifier = Modifier.weight(1f),
          )
          FilterChip(
            selected = mobileSubView == 1,
            onClick = { mobileSubView = 1 },
            label = {
              Text(
                "Cart (${posState.cartLines.size}) • ${
                  PriceFormatter.formatMinorUnits(posState.cartTotals.totalCents, posState.currencyCode)
                }",
              )
            },
            modifier = Modifier.weight(1f).testTag("pos_mobile_cart_chip"),
          )
        }

        if (mobileSubView == 0) {
          RegisterSearchAndScanBar(
            searchQuery = posState.searchQuery,
            supportsCameraScanner = supportsCameraScanner,
            onSearchChanged = onSearchChanged,
            onCameraScan = onCameraScan,
            onSubmitBarcode = onSubmitBarcode,
          )
          RegisterProductGrid(
            products = products,
            allProductsEmpty = allProducts.isEmpty(),
            branchBalances = branchBalances,
            pricingTier = posState.pricingTier,
            onSelectProduct = onSelectProduct,
            modifier = Modifier.weight(1f),
          )
          if (posState.cartLines.isNotEmpty()) {
            Button(
              onClick = { mobileSubView = 1 },
              modifier = Modifier.fillMaxWidth().height(48.dp).testTag("pos_review_cart_button"),
            ) {
              Text(
                "Review Cart (${posState.cartLines.size}) — ${
                  PriceFormatter.formatMinorUnits(posState.cartTotals.totalCents, posState.currencyCode)
                }",
              )
            }
          }
        } else {
          RegisterCartPanel(
            posState = posState,
            activeBranch = activeBranch,
            onSelectTier = onSelectTier,
            onSelectCustomer = onSelectCustomer,
            onAddCustomer = onAddCustomer,
            onEditLine = onEditLine,
            onRemoveLine = onRemoveLine,
            onIncrementLine = onIncrementLine,
            onDecrementLine = onDecrementLine,
            onOpenDiscountTax = onOpenDiscountTax,
            onClearCart = onClearCart,
            onOpenCheckout = onOpenCheckout,
            modifier = Modifier.weight(1f).fillMaxWidth(),
          )
        }
      }
    }
  }
}

@Composable
private fun RegisterSearchAndScanBar(
  searchQuery: String,
  supportsCameraScanner: Boolean,
  onSearchChanged: (String) -> Unit,
  onCameraScan: () -> Unit,
  onSubmitBarcode: (String) -> Boolean,
) {
  OutlinedTextField(
    value = searchQuery,
    onValueChange = onSearchChanged,
    label = { Text("Scan barcode or search product / SKU") },
    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "Search POS items") },
    trailingIcon = {
      if (supportsCameraScanner) {
        IconButton(
          onClick = onCameraScan,
          modifier = Modifier.size(48.dp).testTag("pos_camera_scan_button"),
        ) {
          Icon(Icons.Filled.QrCodeScanner, contentDescription = "Scan barcode with camera")
        }
      }
    },
    singleLine = true,
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    keyboardActions = KeyboardActions(
      onSearch = {
        if (searchQuery.isNotBlank() && onSubmitBarcode(searchQuery)) {
          onSearchChanged("")
        }
      },
    ),
    modifier = Modifier.fillMaxWidth().testTag("pos_search_input"),
  )
}

@Composable
private fun RegisterProductGrid(
  products: List<Product>,
  allProductsEmpty: Boolean,
  branchBalances: Map<String, InventoryBalance>,
  pricingTier: PricingTier,
  onSelectProduct: (Product, InventoryBalance?) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (products.isEmpty()) {
    Card(modifier = modifier.fillMaxWidth()) {
      Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
          text = if (allProductsEmpty) "No Products in Catalog" else "No Matching Products",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
        )
        Text(
          text = if (allProductsEmpty) {
            "Add products in Catalog and receive stock in Inventory before ringing up sales."
          } else {
            "Try clearing your search filter or scanning another barcode."
          },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  } else {
    LazyVerticalGrid(
      columns = GridCells.Adaptive(minSize = 165.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
      modifier = modifier.fillMaxWidth(),
    ) {
      items(products, key = { it.id }) { product ->
        val bal = branchBalances[product.id]
        val onHandScaled = bal?.onHandScaled ?: (product.currentStockQty.toLong() * QuantityFixedPoint.SCALE)
        val inStock = onHandScaled > 0L
        val tierPrice = PosPricingCalculator.resolveTierUnitPriceCents(product, pricingTier)

        Card(
          onClick = { onSelectProduct(product, bal) },
          enabled = inStock,
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          border = if (!inStock) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
          modifier = Modifier.fillMaxWidth().testTag("pos_item_${product.sku}"),
        ) {
          Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              ProductImageThumbnail(
                imageUrl = product.imageUrl,
                contentDescription = product.name,
                modifier = Modifier.size(40.dp),
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = product.name,
                  style = MaterialTheme.typography.labelLarge,
                  fontWeight = FontWeight.Bold,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = product.sku,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = PriceFormatter.formatMinorUnits(tierPrice, product.currencyCode),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
              )
              Surface(
                color = if (inStock) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer,
                shape = MaterialTheme.shapes.extraSmall,
              ) {
                Text(
                  text = if (inStock) {
                    QuantityFixedPoint.formatScaled(onHandScaled, bal?.unitOfMeasure ?: com.thsms.shared.domain.model.UnitOfMeasure.UNIT, false)
                  } else {
                    "OUT"
                  },
                  style = MaterialTheme.typography.labelSmall,
                  modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun RegisterCartPanel(
  posState: ThsmsPosState,
  activeBranch: Branch?,
  onSelectTier: (PricingTier) -> Unit,
  onSelectCustomer: (Customer?) -> Unit,
  onAddCustomer: () -> Unit,
  onEditLine: (CartLineItem) -> Unit,
  onRemoveLine: (String) -> Unit,
  onIncrementLine: (CartLineItem) -> Unit,
  onDecrementLine: (CartLineItem) -> Unit,
  onOpenDiscountTax: () -> Unit,
  onClearCart: () -> Unit,
  onOpenCheckout: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var customerMenuExpanded by remember { mutableStateOf(false) }

  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    modifier = modifier,
  ) {
    Column(modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box {
          OutlinedButton(
            onClick = { customerMenuExpanded = true },
            modifier = Modifier.height(48.dp).testTag("pos_customer_picker_button"),
          ) {
            Icon(Icons.Filled.Person, contentDescription = "Select customer", modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(posState.selectedCustomer?.name ?: "Walk-in Customer", maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          DropdownMenu(
            expanded = customerMenuExpanded,
            onDismissRequest = { customerMenuExpanded = false },
          ) {
            DropdownMenuItem(
              text = { Text("Walk-in Customer (Retail)") },
              onClick = {
                customerMenuExpanded = false
                onSelectCustomer(null)
              },
            )
            posState.customers.forEach { cust ->
              DropdownMenuItem(
                text = { Text("${cust.name} (${cust.defaultPricingTier.label})") },
                onClick = {
                  customerMenuExpanded = false
                  onSelectCustomer(cust)
                },
              )
            }
            HorizontalDivider()
            DropdownMenuItem(
              text = { Text("+ New Customer") },
              onClick = {
                customerMenuExpanded = false
                onAddCustomer()
              },
            )
          }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          PricingTier.entries.forEach { tier ->
            FilterChip(
              selected = posState.pricingTier == tier,
              onClick = { onSelectTier(tier) },
              label = { Text(tier.label) },
              modifier = Modifier.testTag("pos_tier_${tier.name.lowercase()}"),
            )
          }
        }
      }

      HorizontalDivider()

      if (posState.cartLines.isEmpty()) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
          Text(
            text = "Scan a barcode or tap an item to start a sale.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else {
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          items(posState.cartLines, key = { it.product.id }) { line ->
            val lineTotal = PosPricingCalculator.computeLineTotalCents(line.qtyScaled, line.unitPriceCents, line.lineDiscountCents)
            Surface(
              onClick = { onEditLine(line) },
              color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
              shape = MaterialTheme.shapes.small,
              modifier = Modifier.fillMaxWidth().testTag("cart_line_${line.product.sku}"),
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(line.product.name, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                  Text(
                    text = "${QuantityFixedPoint.formatScaled(line.qtyScaled, line.unitOfMeasure, true)} x ${
                      PriceFormatter.formatMinorUnits(line.unitPriceCents, posState.currencyCode)
                    }" + if (line.lineDiscountCents > 0L) " (-${PriceFormatter.formatMinorUnits(line.lineDiscountCents, posState.currencyCode)})" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                IconButton(onClick = { onDecrementLine(line) }, modifier = Modifier.size(48.dp)) {
                  Icon(Icons.Filled.Remove, contentDescription = "Decrease quantity")
                }
                IconButton(onClick = { onIncrementLine(line) }, modifier = Modifier.size(48.dp)) {
                  Icon(Icons.Filled.Add, contentDescription = "Increase quantity")
                }
                Text(
                  text = PriceFormatter.formatMinorUnits(lineTotal, posState.currencyCode),
                  style = MaterialTheme.typography.labelLarge,
                  fontWeight = FontWeight.Bold,
                )
                IconButton(onClick = { onRemoveLine(line.product.id) }, modifier = Modifier.size(48.dp)) {
                  Icon(Icons.Filled.DeleteOutline, contentDescription = "Remove ${line.product.name}")
                }
              }
            }
          }
        }
      }

      HorizontalDivider()

      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("Subtotal", style = MaterialTheme.typography.bodySmall)
        Text(PriceFormatter.formatMinorUnits(posState.cartTotals.subtotalCents, posState.currencyCode), style = MaterialTheme.typography.bodySmall)
      }
      if (posState.cartTotals.totalDiscountCents > 0L) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
          Text("Discounts", style = MaterialTheme.typography.bodySmall)
          Text("-${PriceFormatter.formatMinorUnits(posState.cartTotals.totalDiscountCents, posState.currencyCode)}", style = MaterialTheme.typography.bodySmall)
        }
      }
      if (posState.cartTotals.taxCents > 0L) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
          Text("Tax", style = MaterialTheme.typography.bodySmall)
          Text(PriceFormatter.formatMinorUnits(posState.cartTotals.taxCents, posState.currencyCode), style = MaterialTheme.typography.bodySmall)
        }
      }
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("Total", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
          text = PriceFormatter.formatMinorUnits(posState.cartTotals.totalCents, posState.currencyCode),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          modifier = Modifier.testTag("pos_cart_total"),
        )
      }

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = onOpenDiscountTax, modifier = Modifier.height(48.dp)) {
          Icon(Icons.Filled.Percent, contentDescription = "Discount and Tax", modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Disc/Tax")
        }
        TextButton(onClick = onClearCart, enabled = posState.cartLines.isNotEmpty(), modifier = Modifier.height(48.dp)) {
          Text("Clear")
        }
        Button(
          onClick = onOpenCheckout,
          enabled = !posState.isBusy && posState.cartLines.isNotEmpty() && activeBranch != null,
          modifier = Modifier.weight(1f).height(48.dp).testTag("pos_checkout_button"),
        ) {
          Icon(Icons.Filled.PointOfSale, contentDescription = "Checkout", modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Checkout")
        }
      }
    }
  }
}
