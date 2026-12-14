const { test } = require("node:test");
const assert = require("node:assert/strict");
const {
  barcodeIndexKey,
  skuIndexKey,
  computeEan13CheckDigit,
  isValidEan13,
  isValidCode128,
  buildSkuPrefix,
} = require("./catalog_helpers");

test("EAN-13 check digit and validation match GS1 vectors", () => {
  assert.equal(computeEan13CheckDigit("400638133393"), 1);
  assert.equal(computeEan13CheckDigit("590123412345"), 7);
  assert.equal(isValidEan13("4006381333931"), true);
  assert.equal(isValidEan13("5901234123457"), true);
  assert.equal(isValidEan13("4006381333939"), false);
});

test("Code 128 validation and index keys normalize safely", () => {
  assert.equal(isValidCode128("THS-ESP-001"), true);
  assert.equal(isValidCode128(""), false);
  assert.equal(barcodeIndexKey("4006381333931"), "bc_4006381333931");
  assert.equal(skuIndexKey("ths-sku-01"), "sku_ths-sku-01");
  assert.equal(skuIndexKey("ths/sku 01"), "sku_ths_sku_01");
  assert.equal(buildSkuPrefix("MAIN_01", "BEV", "ACME", "Espresso Beans"), "MAIN-BEV-ACME-ESPBEA");
});
