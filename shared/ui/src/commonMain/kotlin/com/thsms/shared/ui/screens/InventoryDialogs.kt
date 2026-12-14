package com.thsms.shared.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.thsms.shared.business.PriceFormatter
import com.thsms.shared.business.QuantityFixedPoint
import com.thsms.shared.domain.model.Branch
import com.thsms.shared.domain.model.InventoryBalance
import com.thsms.shared.domain.model.Product
import com.thsms.shared.domain.model.UnitOfMeasure

@Composable
fun BranchFormDialog(
  existing: Branch?,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onSubmit: (code: String, name: String, address: String, isDefault: Boolean, isActive: Boolean) -> Unit,
) {
  var code by remember(existing) { mutableStateOf(existing?.code ?: "") }
  var name by remember(existing) { mutableStateOf(existing?.name ?: "") }
  var address by remember(existing) { mutableStateOf(existing?.address ?: "") }
  var isDefault by remember(existing) { mutableStateOf(existing?.isDefault ?: false) }
  var isActive by remember(existing) { mutableStateOf(existing?.isActive ?: true) }
  var localError by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(if (existing == null) "New Branch" else "Edit Branch") },
    text = {
      Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        if (localError != null) {
          Text(localError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(
          value = code,
          onValueChange = { code = it.uppercase().take(16) },
          label = { Text("Branch Code (e.g. MAIN, WH-01)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("branch_code_input"),
        )
        OutlinedTextField(
          value = name,
          onValueChange = { name = it },
          label = { Text("Branch Name") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("branch_name_input"),
        )
        OutlinedTextField(
          value = address,
          onValueChange = { address = it },
          label = { Text("Address / Location Notes") },
          maxLines = 3,
          modifier = Modifier.fillMaxWidth().testTag("branch_address_input"),
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Default Store Branch", style = MaterialTheme.typography.bodyMedium)
          Switch(checked = isDefault, onCheckedChange = { isDefault = it })
        }
        if (existing != null) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text("Branch Active", style = MaterialTheme.typography.bodyMedium)
            Switch(checked = isActive, onCheckedChange = { isActive = it })
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          if (code.trim().length < 2 || name.trim().length < 2) {
            localError = "Enter a branch code and name (at least 2 characters)."
          } else {
            onSubmit(code.trim().uppercase(), name.trim(), address.trim(), isDefault, isActive)
          }
        },
        enabled = !isBusy,
        modifier = Modifier.height(48.dp).testTag("branch_save_button"),
      ) {
        Text(if (existing == null) "Create Branch" else "Save Branch")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel") }
    },
  )
}

@Composable
fun ReceiveStockDialog(
  branches: List<Branch>,
  products: List<Product>,
  initialBranchId: String,
  initialProductId: String?,
  currencyCode: String,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onSubmit: (
    branchId: String,
    productId: String,
    qtyInput: String,
    unitCostCents: Long,
    reorderPointInput: String?,
    uom: UnitOfMeasure,
    note: String,
  ) -> Unit,
) {
  var selectedBranchId by remember { mutableStateOf(initialBranchId) }
  var selectedProductId by remember { mutableStateOf(initialProductId ?: products.firstOrNull()?.id.orEmpty()) }
  val initialProduct = products.firstOrNull { it.id == selectedProductId }
  var selectedUom by remember(selectedProductId) { mutableStateOf(UnitOfMeasure.UNIT) }
  var qtyText by remember { mutableStateOf("") }
  var unitCostText by remember(selectedProductId) {
    mutableStateOf(
      initialProduct?.costPriceCents?.takeIf { it > 0 }?.let { PriceFormatter.formatDecimalOnly(it) } ?: "",
    )
  }
  var reorderText by remember(selectedProductId) {
    mutableStateOf(initialProduct?.reorderPoint?.takeIf { it > 0 }?.toString() ?: "")
  }
  var note by remember { mutableStateOf("") }
  var localError by remember { mutableStateOf<String?>(null) }

  val previewScaled = QuantityFixedPoint.parsePositiveToScaled(qtyText, selectedUom.allowDecimal)
  val previewCostCents = PriceFormatter.parseToMinorUnits(unitCostText)
  val previewTotalCents = if (previewScaled != null && previewCostCents != null) {
    QuantityFixedPoint.computeValuationCents(previewScaled, previewCostCents)
  } else {
    null
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Receive Stock") },
    text = {
      Column(
        modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        if (localError != null) {
          Text(localError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Text("Branch", style = MaterialTheme.typography.labelLarge)
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          branches.forEach { branch ->
            FilterChip(
              selected = branch.id == selectedBranchId,
              onClick = { selectedBranchId = branch.id },
              label = { Text("${branch.code} (${branch.name})") },
            )
          }
        }

        Text("Product", style = MaterialTheme.typography.labelLarge)
        if (products.isEmpty()) {
          Text("Add products to the catalog before receiving stock.", style = MaterialTheme.typography.bodySmall)
        } else {
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            products.take(30).forEach { prod ->
              FilterChip(
                selected = prod.id == selectedProductId,
                onClick = {
                  selectedProductId = prod.id
                  unitCostText = prod.costPriceCents.takeIf { it > 0 }?.let { PriceFormatter.formatDecimalOnly(it) } ?: ""
                },
                label = { Text("${prod.sku} • ${prod.name}") },
              )
            }
          }
        }

        Text("Unit of Measure", style = MaterialTheme.typography.labelLarge)
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          UnitOfMeasure.entries.forEach { uom ->
            FilterChip(
              selected = selectedUom == uom,
              onClick = { selectedUom = uom },
              label = { Text(uom.code) },
            )
          }
        }

        OutlinedTextField(
          value = qtyText,
          onValueChange = { qtyText = it },
          label = {
            Text(
              if (selectedUom.allowDecimal) {
                "Quantity Received (${selectedUom.code}, up to 4 decimals)"
              } else {
                "Quantity Received (whole ${selectedUom.code})"
              },
            )
          },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("receive_qty_input"),
        )
        OutlinedTextField(
          value = unitCostText,
          onValueChange = { unitCostText = it },
          label = { Text("Unit Cost ($currencyCode)") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("receive_unit_cost_input"),
        )
        OutlinedTextField(
          value = reorderText,
          onValueChange = { reorderText = it },
          label = { Text("Reorder Point (optional, ${selectedUom.code})") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("receive_reorder_input"),
        )
        OutlinedTextField(
          value = note,
          onValueChange = { note = it },
          label = { Text("Supplier / PO Reference (optional)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("receive_note_input"),
        )

        if (previewTotalCents != null) {
          Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
            Text(
              text = "Receipt Cost Impact: ${PriceFormatter.formatMinorUnits(previewTotalCents, currencyCode)}",
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.SemiBold,
              modifier = Modifier.padding(10.dp),
            )
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val qty = QuantityFixedPoint.parsePositiveToScaled(qtyText, selectedUom.allowDecimal)
          val cost = PriceFormatter.parseToMinorUnits(unitCostText)
          when {
            selectedBranchId.isBlank() || selectedProductId.isBlank() -> localError = "Select branch and product."
            qty == null -> localError = if (selectedUom.allowDecimal) {
              "Enter a positive quantity (up to 4 decimal places)."
            } else {
              "Selected unit ${selectedUom.code} requires a positive whole number."
            }
            cost == null -> localError = "Enter a valid non-negative unit cost."
            else -> onSubmit(
              selectedBranchId,
              selectedProductId,
              qtyText,
              cost,
              reorderText.ifBlank { null },
              selectedUom,
              note,
            )
          }
        },
        enabled = !isBusy && selectedProductId.isNotBlank(),
        modifier = Modifier.height(48.dp).testTag("receive_submit_button"),
      ) {
        Text("Receive Stock")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel") }
    },
  )
}

@Composable
fun AdjustStockDialog(
  balance: InventoryBalance,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onSubmit: (deltaInput: String, reason: String, note: String) -> Unit,
) {
  var deltaText by remember { mutableStateOf("") }
  var reason by remember { mutableStateOf("Inventory correction") }
  var note by remember { mutableStateOf("") }
  var localError by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Adjust Stock • ${balance.sku}") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          text = "${balance.productName} (${balance.branchName}) • On-hand: ${
            QuantityFixedPoint.formatScaled(balance.onHandScaled, balance.unitOfMeasure, true)
          }",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (localError != null) {
          Text(localError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(
          value = deltaText,
          onValueChange = { deltaText = it },
          label = { Text("Delta Quantity (e.g. +5 or -2.5 ${balance.unitOfMeasure.code})") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("adjust_delta_input"),
        )
        OutlinedTextField(
          value = reason,
          onValueChange = { reason = it },
          label = { Text("Reason") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("adjust_reason_input"),
        )
        OutlinedTextField(
          value = note,
          onValueChange = { note = it },
          label = { Text("Audit Note (optional)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val parsed = QuantityFixedPoint.parseSignedToScaled(deltaText, balance.unitOfMeasure.allowDecimal)
          when {
            parsed == null || parsed == 0L -> localError = "Enter a non-zero +/- quantity."
            reason.isBlank() -> localError = "Provide an adjustment reason."
            else -> onSubmit(deltaText, reason, note)
          }
        },
        enabled = !isBusy,
        modifier = Modifier.height(48.dp).testTag("adjust_submit_button"),
      ) {
        Text("Post Adjustment")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel") }
    },
  )
}

@Composable
fun DamagedStockDialog(
  balance: InventoryBalance,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onSubmit: (qtyInput: String, deductFromOnHand: Boolean, reason: String, note: String) -> Unit,
) {
  var qtyText by remember { mutableStateOf("") }
  var deductFromOnHand by remember { mutableStateOf(true) }
  var reason by remember { mutableStateOf("Damaged in storage") }
  var note by remember { mutableStateOf("") }
  var localError by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Record Damaged Stock • ${balance.sku}") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          text = "Sellable on-hand: ${
            QuantityFixedPoint.formatScaled(balance.onHandScaled, balance.unitOfMeasure, true)
          } • Already damaged: ${
            QuantityFixedPoint.formatScaled(balance.damagedScaled, balance.unitOfMeasure, true)
          }",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (localError != null) {
          Text(localError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(
          value = qtyText,
          onValueChange = { qtyText = it },
          label = { Text("Damaged Quantity (${balance.unitOfMeasure.code})") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("damaged_qty_input"),
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Deduct from sellable on-hand", style = MaterialTheme.typography.bodyMedium)
          Switch(checked = deductFromOnHand, onCheckedChange = { deductFromOnHand = it })
        }
        OutlinedTextField(
          value = reason,
          onValueChange = { reason = it },
          label = { Text("Damage Reason") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = note,
          onValueChange = { note = it },
          label = { Text("Inspection Note (optional)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val parsed = QuantityFixedPoint.parsePositiveToScaled(qtyText, balance.unitOfMeasure.allowDecimal)
          if (parsed == null) {
            localError = "Enter a valid positive damaged quantity."
          } else {
            onSubmit(qtyText, deductFromOnHand, reason, note)
          }
        },
        enabled = !isBusy,
        modifier = Modifier.height(48.dp).testTag("damaged_submit_button"),
      ) {
        Text("Record Damaged")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel") }
    },
  )
}

@Composable
fun StockCountDialog(
  balances: List<InventoryBalance>,
  initialBalance: InventoryBalance?,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onSubmit: (balance: InventoryBalance, countedInput: String, note: String) -> Unit,
) {
  var selectedId by remember { mutableStateOf(initialBalance?.id ?: balances.firstOrNull()?.id.orEmpty()) }
  val selectedBalance = balances.firstOrNull { it.id == selectedId }
  var countedText by remember(selectedId) {
    mutableStateOf(
      selectedBalance?.let { QuantityFixedPoint.formatScaled(it.onHandScaled, null, false) } ?: "",
    )
  }
  var note by remember { mutableStateOf("") }
  var localError by remember { mutableStateOf<String?>(null) }

  val countedScaled = selectedBalance?.let { QuantityFixedPoint.parseToScaled(countedText, it.unitOfMeasure.allowDecimal) }
  val varianceScaled = if (selectedBalance != null && countedScaled != null) {
    countedScaled - selectedBalance.onHandScaled
  } else {
    null
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Post Physical Stock Count") },
    text = {
      Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        if (localError != null) {
          Text(localError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (balances.isEmpty()) {
          Text("Receive stock into this branch before running physical counts.", style = MaterialTheme.typography.bodySmall)
        } else {
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            balances.forEach { bal ->
              FilterChip(
                selected = bal.id == selectedId,
                onClick = { selectedId = bal.id },
                label = { Text("${bal.sku} • ${bal.productName}") },
              )
            }
          }
        }
        if (selectedBalance != null) {
          Text(
            text = "Expected system balance: ${
              QuantityFixedPoint.formatScaled(selectedBalance.onHandScaled, selectedBalance.unitOfMeasure, true)
            }",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          OutlinedTextField(
            value = countedText,
            onValueChange = { countedText = it },
            label = { Text("Physical Counted Quantity (${selectedBalance.unitOfMeasure.code})") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("count_qty_input"),
          )
          if (varianceScaled != null) {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
              Text(
                text = "Variance: ${
                  QuantityFixedPoint.formatScaled(varianceScaled, selectedBalance.unitOfMeasure, true)
                }",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(10.dp),
              )
            }
          }
          OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            label = { Text("Count Sheet Note (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val bal = selectedBalance
          val parsed = bal?.let { QuantityFixedPoint.parseToScaled(countedText, it.unitOfMeasure.allowDecimal) }
          when {
            bal == null -> localError = "Select an inventory item."
            parsed == null -> localError = "Enter a valid non-negative counted quantity."
            else -> onSubmit(bal, countedText, note)
          }
        },
        enabled = !isBusy && selectedBalance != null,
        modifier = Modifier.height(48.dp).testTag("count_submit_button"),
      ) {
        Text("Submit Count")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel") }
    },
  )
}

@Composable
fun TransferStockDialog(
  branches: List<Branch>,
  balances: List<InventoryBalance>,
  initialFromBranchId: String,
  initialProductId: String?,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onSubmit: (
    fromBranchId: String,
    toBranchId: String,
    productId: String,
    qtyInput: String,
    allowDecimal: Boolean,
    note: String,
  ) -> Unit,
) {
  var fromBranchId by remember { mutableStateOf(initialFromBranchId) }
  var toBranchId by remember {
    mutableStateOf(branches.firstOrNull { it.id != initialFromBranchId }?.id.orEmpty())
  }
  val sourceBalances = balances.filter { it.branchId == fromBranchId && it.onHandScaled > 0L }
  var productId by remember(fromBranchId) {
    mutableStateOf(
      initialProductId?.takeIf { id -> sourceBalances.any { it.productId == id } }
        ?: sourceBalances.firstOrNull()?.productId.orEmpty(),
    )
  }
  val selectedSource = sourceBalances.firstOrNull { it.productId == productId }
  var qtyText by remember { mutableStateOf("") }
  var note by remember { mutableStateOf("") }
  var localError by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Transfer Stock Between Branches") },
    text = {
      Column(
        modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        if (localError != null) {
          Text(localError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Text("Source Branch", style = MaterialTheme.typography.labelLarge)
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          branches.forEach { branch ->
            FilterChip(
              selected = branch.id == fromBranchId,
              onClick = {
                fromBranchId = branch.id
                if (toBranchId == branch.id) {
                  toBranchId = branches.firstOrNull { it.id != branch.id }?.id.orEmpty()
                }
              },
              label = { Text(branch.name) },
            )
          }
        }

        Text("Destination Branch", style = MaterialTheme.typography.labelLarge)
        val destinationOptions = branches.filter { it.id != fromBranchId }
        if (destinationOptions.isEmpty()) {
          Text("Create a second branch before transferring stock.", style = MaterialTheme.typography.bodySmall)
        } else {
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            destinationOptions.forEach { branch ->
              FilterChip(
                selected = branch.id == toBranchId,
                onClick = { toBranchId = branch.id },
                label = { Text(branch.name) },
              )
            }
          }
        }

        HorizontalDivider()
        Text("Product in Source Branch", style = MaterialTheme.typography.labelLarge)
        if (sourceBalances.isEmpty()) {
          Text("No positive stock balances available in the source branch.", style = MaterialTheme.typography.bodySmall)
        } else {
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            sourceBalances.forEach { bal ->
              FilterChip(
                selected = bal.productId == productId,
                onClick = { productId = bal.productId },
                label = {
                  Text("${bal.sku} (${QuantityFixedPoint.formatScaled(bal.onHandScaled, bal.unitOfMeasure, true)})")
                },
              )
            }
          }
        }

        if (selectedSource != null) {
          OutlinedTextField(
            value = qtyText,
            onValueChange = { qtyText = it },
            label = { Text("Transfer Quantity (${selectedSource.unitOfMeasure.code})") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("transfer_qty_input"),
          )
          OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            label = { Text("Transfer Manifest / Note (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val src = selectedSource
          val qty = src?.let { QuantityFixedPoint.parsePositiveToScaled(qtyText, it.unitOfMeasure.allowDecimal) }
          when {
            fromBranchId.isBlank() || toBranchId.isBlank() || fromBranchId == toBranchId -> {
              localError = "Select distinct source and destination branches."
            }
            src == null -> localError = "Select a stocked product from the source branch."
            qty == null -> localError = "Enter a valid positive transfer quantity."
            qty > src.onHandScaled -> localError = "Transfer quantity exceeds available on-hand balance."
            else -> onSubmit(
              fromBranchId,
              toBranchId,
              src.productId,
              qtyText,
              src.unitOfMeasure.allowDecimal,
              note,
            )
          }
        },
        enabled = !isBusy && selectedSource != null && toBranchId.isNotBlank() && toBranchId != fromBranchId,
        modifier = Modifier.height(48.dp).testTag("transfer_submit_button"),
      ) {
        Text("Execute Transfer")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) { Text("Cancel") }
    },
  )
}
