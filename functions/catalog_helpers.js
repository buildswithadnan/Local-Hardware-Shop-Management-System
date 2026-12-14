const CATALOG_MANAGER_ROLES = new Set(["OWNER", "MANAGER", "INVENTORY_CLERK"]);

function toFirestoreSafeId(raw) {
  const cleaned = String(raw || "")
    .toLowerCase()
    .replace(/[^a-z0-9_\-]/g, "_")
    .slice(0, 120);
  return cleaned.length > 0 ? cleaned : "doc";
}

function barcodeIndexKey(barcode) {
  return ("bc_" + toFirestoreSafeId(String(barcode || "").trim())).slice(0, 120);
}

function skuIndexKey(sku) {
  return ("sku_" + toFirestoreSafeId(String(sku || "").trim().toUpperCase())).slice(0, 120);
}

function computeEan13CheckDigit(first12Digits) {
  if (!/^\d{12}$/.test(first12Digits)) {
    throw new Error("EAN-13 payload must be exactly 12 digits.");
  }
  let sum = 0;
  for (let i = 0; i < 12; i++) {
    const d = Number(first12Digits[i]);
    sum += i % 2 === 0 ? d : d * 3;
  }
  return (10 - (sum % 10)) % 10;
}

function isValidEan13(code) {
  const clean = String(code || "").trim();
  if (!/^\d{13}$/.test(clean)) return false;
  return Number(clean[12]) === computeEan13CheckDigit(clean.slice(0, 12));
}

function isValidCode128(value) {
  const clean = String(value || "").trim();
  if (clean.length < 1 || clean.length > 48) return false;
  for (let i = 0; i < clean.length; i++) {
    const code = clean.charCodeAt(i);
    if (code < 32 || code > 126) return false;
  }
  return true;
}

function buildSkuPrefix(storeCode, categoryCode, brandCode, productName) {
  const tok = (val, max) =>
    String(val || "")
      .toUpperCase()
      .replace(/[^A-Z0-9]/g, "")
      .slice(0, max);

  const storeTok = tok(storeCode, 4) || "STR";
  const catTok = tok(categoryCode, 4);
  const brandTok = tok(brandCode, 4);
  const words = String(productName || "")
    .toUpperCase()
    .split(/[^A-Z0-9]+/)
    .filter(Boolean);
  const nameTok =
    words.length === 0
      ? "ITEM"
      : words.length === 1
      ? words[0].slice(0, 6)
      : words
          .slice(0, 2)
          .map((w) => w.slice(0, 3))
          .join("")
          .slice(0, 6);

  return [storeTok, catTok, brandTok, nameTok].filter(Boolean).join("-").slice(0, 24);
}

module.exports = {
  CATALOG_MANAGER_ROLES,
  toFirestoreSafeId,
  barcodeIndexKey,
  skuIndexKey,
  computeEan13CheckDigit,
  isValidEan13,
  isValidCode128,
  buildSkuPrefix,
};
