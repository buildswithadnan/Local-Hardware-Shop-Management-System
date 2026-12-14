package com.thsms.shared.business

import com.thsms.shared.core.AppError
import com.thsms.shared.domain.model.EmployeeRole

object ThsmsValidators {
  private val STORE_CODE_REGEX = Regex("^[A-Z0-9_\\-]{3,16}$")
  private val CURRENCY_REGEX = Regex("^[A-Z]{3}$")
  private val EMAIL_REGEX = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

  fun validateEmail(email: String): AppError.Validation? {
    val cleanEmail = email.trim()
    return if (!EMAIL_REGEX.matches(cleanEmail) || cleanEmail.length > 200) {
      AppError.Validation("Enter a valid email address.")
    } else {
      null
    }
  }

  fun validateEmailPasswordSignIn(
    email: String,
    password: String,
  ): AppError.Validation? {
    val emailErr = validateEmail(email)
    if (emailErr != null) return emailErr
    return if (password.isBlank()) {
      AppError.Validation("Enter your password.")
    } else {
      null
    }
  }

  fun validateEmailPasswordSignUp(
    email: String,
    password: String,
    confirmPassword: String,
    displayName: String,
  ): AppError.Validation? {
    val emailErr = validateEmail(email)
    if (emailErr != null) return emailErr
    val cleanName = displayName.trim()
    return when {
      cleanName.length !in 2..100 ->
        AppError.Validation("Full name must be between 2 and 100 characters.")
      password.length < 6 ->
        AppError.Validation("Password must be at least 6 characters.")
      password != confirmPassword ->
        AppError.Validation("Passwords do not match.")
      else -> null
    }
  }

  fun validateStoreInput(
    name: String,
    code: String,
    currencyCode: String,
    timezone: String,
  ): AppError.Validation? {
    val cleanName = name.trim()
    val cleanCode = code.trim().uppercase()
    val cleanCurrency = currencyCode.trim().uppercase()
    val cleanTimezone = timezone.trim()

    return when {
      cleanName.length !in 2..80 ->
        AppError.Validation("Store name must be between 2 and 80 characters.")
      !STORE_CODE_REGEX.matches(cleanCode) ->
        AppError.Validation("Store code must be 3–16 uppercase letters, digits, '_' or '-'.")
      !CURRENCY_REGEX.matches(cleanCurrency) ->
        AppError.Validation("Currency must be a 3-letter ISO code (e.g., USD, EUR).")
      cleanTimezone.length !in 2..64 ->
        AppError.Validation("Timezone must be 2–64 characters (e.g., UTC, America/New_York).")
      else -> null
    }
  }

  fun validateMemberInvite(
    email: String,
    displayName: String,
    role: EmployeeRole,
    employeeUid: String?,
  ): AppError.Validation? {
    val cleanEmail = email.trim()
    val cleanName = displayName.trim()
    val cleanUid = employeeUid?.trim().orEmpty()

    return when {
      !EMAIL_REGEX.matches(cleanEmail) || cleanEmail.length > 200 ->
        AppError.Validation("Enter a valid team member email address.")
      cleanName.length > 100 ->
        AppError.Validation("Display name must be 100 characters or fewer.")
      role == EmployeeRole.OWNER ->
        AppError.Validation("Additional team members cannot be assigned the Owner role.")
      cleanUid.length > 128 ->
        AppError.Validation("Team member ID must be 128 characters or fewer.")
      else -> null
    }
  }

  private val TAXONOMY_CODE_REGEX = Regex("^[A-Z0-9_\\-]{2,16}$")
  private val SKU_REGEX = Regex("^[A-Z0-9_\\-]{2,32}$")

  fun validateCategoryInput(
    name: String,
    code: String,
    description: String,
  ): AppError.Validation? {
    val cleanName = name.trim()
    val cleanCode = code.trim().uppercase()
    val cleanDesc = description.trim()
    return when {
      cleanName.length !in 2..60 ->
        AppError.Validation("Category name must be 2–60 characters.")
      !TAXONOMY_CODE_REGEX.matches(cleanCode) ->
        AppError.Validation("Category code must be 2–16 uppercase letters, digits, '_' or '-'.")
      cleanDesc.length > 240 ->
        AppError.Validation("Category description must be 240 characters or fewer.")
      else -> null
    }
  }

  fun validateBrandInput(
    name: String,
    code: String,
  ): AppError.Validation? {
    val cleanName = name.trim()
    val cleanCode = code.trim().uppercase()
    return when {
      cleanName.length !in 2..60 ->
        AppError.Validation("Brand name must be 2–60 characters.")
      !TAXONOMY_CODE_REGEX.matches(cleanCode) ->
        AppError.Validation("Brand code must be 2–16 uppercase letters, digits, '_' or '-'.")
      else -> null
    }
  }

  fun validateProductInput(
    input: com.thsms.shared.domain.model.ProductUpsertInput,
  ): AppError.Validation? {
    val cleanSku = input.sku.trim().uppercase()
    val cleanName = input.name.trim()
    val cleanBarcode = BarcodeEngine.normalizeBarcode(input.barcode, input.barcodeFormat)
    val cleanCurrency = input.currencyCode.trim().uppercase()
    return when {
      cleanName.length !in 2..120 ->
        AppError.Validation("Product name must be 2–120 characters.")
      !SKU_REGEX.matches(cleanSku) ->
        AppError.Validation("SKU must be 2–32 uppercase letters, digits, '_' or '-'.")
      input.barcodeFormat == com.thsms.shared.domain.model.BarcodeFormat.EAN_13 &&
        !BarcodeEngine.isValidEan13(cleanBarcode) ->
        AppError.Validation("EAN-13 barcode must be 13 digits with a valid GS1 check digit.")
      input.barcodeFormat == com.thsms.shared.domain.model.BarcodeFormat.CODE_128 &&
        !BarcodeEngine.isValidCode128(cleanBarcode) ->
        AppError.Validation("Code 128 barcode must be 1–48 printable ASCII characters.")
      input.unitPriceCents < 0L ->
        AppError.Validation("Unit price cannot be negative.")
      input.wholesalePriceCents < 0L ->
        AppError.Validation("Wholesale price cannot be negative.")
      input.costPriceCents < 0L ->
        AppError.Validation("Cost price cannot be negative.")
      !CURRENCY_REGEX.matches(cleanCurrency) ->
        AppError.Validation("Currency must be a 3-letter ISO code.")
      input.initialStockQty < 0 ->
        AppError.Validation("Initial stock quantity cannot be negative.")
      input.reorderPoint < 0 ->
        AppError.Validation("Reorder point cannot be negative.")
      input.description.trim().length > 500 ->
        AppError.Validation("Description must be 500 characters or fewer.")
      (input.imageUrl?.length ?: 0) > 300_000 ->
        AppError.Validation("Product image payload is too large. Choose a smaller photo.")
      else -> null
    }
  }

  fun validateStockInit(
    quantity: Int,
    reorderPoint: Int,
    location: String,
  ): AppError.Validation? = when {
    quantity < 0 -> AppError.Validation("Stock quantity cannot be negative.")
    reorderPoint < 0 -> AppError.Validation("Reorder point cannot be negative.")
    location.trim().length > 80 -> AppError.Validation("Stock location must be 80 characters or fewer.")
    else -> null
  }

  private val BRANCH_CODE_REGEX = Regex("^[A-Z0-9_\\-]{2,16}$")

  fun validateBranchInput(
    code: String,
    name: String,
    address: String,
  ): AppError.Validation? {
    val cleanCode = code.trim().uppercase()
    val cleanName = name.trim()
    val cleanAddress = address.trim()
    return when {
      cleanName.length !in 2..80 ->
        AppError.Validation("Branch name must be 2–80 characters.")
      !BRANCH_CODE_REGEX.matches(cleanCode) ->
        AppError.Validation("Branch code must be 2–16 uppercase letters, digits, '_' or '-'.")
      cleanAddress.length > 200 ->
        AppError.Validation("Branch address must be 200 characters or fewer.")
      else -> null
    }
  }

  fun validatePositiveQtyScaled(
    qtyScaled: Long?,
    label: String = "Quantity",
  ): AppError.Validation? = when {
    qtyScaled == null -> AppError.Validation("$label must be a valid decimal (up to 4 decimal places).")
    qtyScaled <= 0L -> AppError.Validation("$label must be greater than zero.")
    else -> null
  }

  fun validateNonZeroDeltaScaled(deltaScaled: Long?): AppError.Validation? = when {
    deltaScaled == null -> AppError.Validation("Adjustment quantity must be a valid decimal (up to 4 decimal places).")
    deltaScaled == 0L -> AppError.Validation("Adjustment quantity cannot be zero.")
    else -> null
  }

  fun validateTransferInput(
    fromBranchId: String,
    toBranchId: String,
    qtyScaled: Long?,
  ): AppError.Validation? = when {
    fromBranchId.isBlank() || toBranchId.isBlank() ->
      AppError.Validation("Select both source and destination branches.")
    fromBranchId == toBranchId ->
      AppError.Validation("Source and destination branches must be different.")
    qtyScaled == null || qtyScaled <= 0L ->
      AppError.Validation("Transfer quantity must be greater than zero (up to 4 decimal places).")
    else -> null
  }

  fun validateCustomerInput(
    name: String,
    phone: String,
    email: String,
    creditLimitCents: Long,
  ): AppError.Validation? {
    val cleanName = name.trim()
    val cleanEmail = email.trim()
    return when {
      cleanName.length !in 2..100 ->
        AppError.Validation("Customer name must be 2–100 characters.")
      phone.trim().length > 32 ->
        AppError.Validation("Phone number must be 32 characters or fewer.")
      cleanEmail.isNotEmpty() && (!EMAIL_REGEX.matches(cleanEmail) || cleanEmail.length > 200) ->
        AppError.Validation("Enter a valid customer email address or leave blank.")
      creditLimitCents < 0L ->
        AppError.Validation("Credit limit cannot be negative.")
      else -> null
    }
  }
}
