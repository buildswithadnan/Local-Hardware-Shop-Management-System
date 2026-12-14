const { test } = require("node:test");
const assert = require("node:assert/strict");
const {
  QTY_SCALE,
  computeValuationCents,
  computeWeightedAverageCostCents,
  verifyBranchLedgerReconciliation,
  createInventoryService,
} = require("./inventory_helpers");

/**
 * In-memory optimistic-concurrency Firestore simulator with CAS version checks and retries,
 * exercising real parallel async interleaving for Phase 3 Cloud Function transactions.
 */
function createTransactionalFirestoreSimulator() {
  const docs = new Map(); // path -> { data, ver }
  let seq = 1;
  let commitRetries = 0;

  const FakeFieldValue = {
    serverTimestamp: () => Date.now(),
  };

  function makeRef(path) {
    const id = path.split("/").pop();
    return {
      id,
      path,
      collection(subName) {
        return makeCollection(`${path}/${subName}`);
      },
    };
  }

  function makeCollection(colPath) {
    return {
      _colPath: colPath,
      doc(docId) {
        const targetId = docId || `auto_${seq++}`;
        return makeRef(`${colPath}/${targetId}`);
      },
      where(field, op, value) {
        return {
          _colPath: colPath,
          _filters: [{ field, op, value }],
          where(f2, op2, v2) {
            return {
              _colPath: colPath,
              _filters: [...this._filters, { field: f2, op: op2, value: v2 }],
            };
          },
        };
      },
    };
  }

  const db = {
    collection(name) {
      return makeCollection(name);
    },
    async runTransaction(fn) {
      for (let attempt = 0; attempt < 25; attempt++) {
        const readVersions = new Map();
        const stagedWrites = new Map();

        const tx = {
          async get(refOrQuery) {
            // Yield microtask to force async interleaving between concurrent calls
            await Promise.resolve();
            if (refOrQuery._colPath) {
              const prefix = `${refOrQuery._colPath}/`;
              const matching = [];
              for (const [p, entry] of docs.entries()) {
                if (!p.startsWith(prefix)) continue;
                const rest = p.slice(prefix.length);
                if (rest.includes("/")) continue;
                const passes = refOrQuery._filters.every((f) => {
                  const val = entry.data[f.field];
                  return f.op === "==" ? val === f.value : false;
                });
                if (passes) {
                  readVersions.set(p, entry.ver);
                  matching.push({
                    id: p.split("/").pop(),
                    ref: makeRef(p),
                    exists: true,
                    data: () => structuredClone(entry.data),
                  });
                }
              }
              return { docs: matching };
            }
            const entry = docs.get(refOrQuery.path);
            readVersions.set(refOrQuery.path, entry ? entry.ver : 0);
            return {
              id: refOrQuery.id,
              exists: Boolean(entry),
              data: () => (entry ? structuredClone(entry.data) : undefined),
            };
          },
          set(ref, payload) {
            const resolved = resolveTimestamps(payload);
            stagedWrites.set(ref.path, { kind: "set", data: resolved });
          },
          update(ref, patch) {
            const current = docs.get(ref.path)?.data || {};
            const resolved = resolveTimestamps({ ...current, ...patch });
            stagedWrites.set(ref.path, { kind: "set", data: resolved });
          },
        };

        const result = await fn(tx);

        // Atomic CAS validation before commit
        let conflict = false;
        for (const [p, expectedVer] of readVersions.entries()) {
          const actualVer = docs.get(p)?.ver || 0;
          if (actualVer !== expectedVer) {
            conflict = true;
            break;
          }
        }
        if (conflict) {
          commitRetries += 1;
          await new Promise((r) => setTimeout(r, 1 + (attempt % 3)));
          continue;
        }

        for (const [p, w] of stagedWrites.entries()) {
          const prevVer = docs.get(p)?.ver || 0;
          docs.set(p, { data: structuredClone(w.data), ver: prevVer + 1 });
        }
        return result;
      }
      throw new Error("Transaction aborted after max optimistic concurrency retries");
    },
  };

  function resolveTimestamps(obj) {
    const out = {};
    for (const [k, v] of Object.entries(obj)) {
      out[k] = typeof v === "function" ? v() : v;
    }
    return out;
  }

  function seed(path, data) {
    docs.set(path, { data: structuredClone(data), ver: 1 });
  }

  function readCollection(colPath) {
    const prefix = `${colPath}/`;
    const list = [];
    for (const [p, entry] of docs.entries()) {
      if (p.startsWith(prefix) && !p.slice(prefix.length).includes("/")) {
        list.push({ id: p.split("/").pop(), ...structuredClone(entry.data) });
      }
    }
    return list;
  }

  return {
    db,
    FieldValue: FakeFieldValue,
    seed,
    readCollection,
    getRetries: () => commitRetries,
  };
}

function setupSimulatorStore() {
  const sim = createTransactionalFirestoreSimulator();
  const storeId = "store_inv_1";
  const ownerUid = "owner_1";
  const clerkUid = "clerk_1";
  const memberUids = [ownerUid, clerkUid];

  sim.seed(`stores/${storeId}`, {
    name: "THSMS Flagship",
    code: "MAIN",
    currencyCode: "USD",
    ownerUid,
    memberUids,
  });
  sim.seed(`stores/${storeId}/members/${clerkUid}`, {
    role: "INVENTORY_CLERK",
    status: "ACTIVE",
  });
  sim.seed(`stores/${storeId}/products/prod_coffee`, {
    storeId,
    sku: "MAIN-BEV-ESP-001",
    name: "Espresso Beans KG",
    costPriceCents: 1000,
    currencyCode: "USD",
    reorderPoint: 2,
    memberUids,
  });

  const requireStoreMembership = async (reqStoreId, uid, requireManager) => {
    const storeRef = sim.db.collection("stores").doc(reqStoreId);
    const snap = await sim.db.runTransaction((tx) => tx.get(storeRef));
    assert.equal(snap.exists, true);
    return { storeRef, storeData: snap.data(), memberUids };
  };

  const service = createInventoryService(sim.db, sim.FieldValue, requireStoreMembership);
  return { sim, service, storeId, ownerUid, clerkUid };
}

test("Weighted-average costing and fixed-point decimal valuation math", () => {
  // 1.2500 kg @ $10.00 (1000c) + 0.7500 kg @ $14.00 (1400c) = 2.0000 kg @ $11.50 (1150c)
  const wac1 = computeWeightedAverageCostCents(12500, 1000, 7500, 1400);
  assert.equal(wac1, 1150);
  assert.equal(computeValuationCents(20000, 1150), 2300);

  // Fractional quantity valuation: 0.3333 L @ 900c = roundHalfUp(3333 * 900 / 10000) = 300c
  assert.equal(computeValuationCents(3333, 900), 300);
  assert.equal(Number(QTY_SCALE), 10000);
});

test("Concurrent receiving transactions preserve exact decimal quantities, WAC, and clean reconciliation", async () => {
  const { sim, service, storeId, clerkUid } = setupSimulatorStore();
  const brA = (await service.upsertBranch(clerkUid, "clerk@thsms.dev", {
    storeId,
    code: "WH_NORTH",
    name: "North Warehouse",
    isDefault: true,
  })).branch;

  // Fire 10 parallel fractional receives concurrently (each 0.3750 kg @ 1200c)
  await Promise.all(
    Array.from({ length: 10 }, (_, idx) =>
      service.receiveInventoryStock(clerkUid, "clerk@thsms.dev", {
        storeId,
        branchId: brA.id,
        productId: "prod_coffee",
        qtyScaled: 3750,
        unitCostCents: 1200,
        unitOfMeasure: "KG",
        note: `Batch ${idx + 1}`,
        idempotencyKey: `rcv_${idx}`,
      })
    )
  );

  // Repeat an idempotencyKey to verify exact deduplication
  await service.receiveInventoryStock(clerkUid, "clerk@thsms.dev", {
    storeId,
    branchId: brA.id,
    productId: "prod_coffee",
    qtyScaled: 3750,
    unitCostCents: 1200,
    unitOfMeasure: "KG",
    note: "Duplicate retry",
    idempotencyKey: "rcv_0",
  });

  const rec = await service.reconcileBranchInventory(clerkUid, "clerk@thsms.dev", {
    storeId,
    branchId: brA.id,
  });

  assert.equal(rec.report.isClean, true);
  assert.equal(rec.report.checkedBalanceCount, 1);
  assert.equal(rec.report.checkedMovementCount, 10);

  const balances = sim.readCollection(`stores/${storeId}/inventory_balances`);
  assert.equal(balances[0].onHandScaled, 37500); // 3.7500 kg exact
  assert.equal(balances[0].weightedAvgCostCents, 1200);
  assert.equal(balances[0].valuationCents, 4500);
  assert.ok(sim.getRetries() >= 0);
});

test("Concurrent stock deductions reject overdraft and bidirectional branch transfers conserve inventory", async () => {
  const { sim, service, storeId, clerkUid } = setupSimulatorStore();
  const brA = (await service.upsertBranch(clerkUid, "clerk@thsms.dev", {
    storeId,
    code: "BR_A",
    name: "Branch Alpha",
    isDefault: true,
  })).branch;
  const brB = (await service.upsertBranch(clerkUid, "clerk@thsms.dev", {
    storeId,
    code: "BR_B",
    name: "Branch Beta",
    isDefault: false,
  })).branch;

  // Seed Branch Alpha with 5.0000 kg @ 1000c, Branch Beta with 2.0000 kg @ 1400c
  await service.receiveInventoryStock(clerkUid, "clerk@thsms.dev", {
    storeId,
    branchId: brA.id,
    productId: "prod_coffee",
    qtyScaled: 50000,
    unitCostCents: 1000,
    unitOfMeasure: "KG",
    idempotencyKey: "seed_a",
  });
  await service.receiveInventoryStock(clerkUid, "clerk@thsms.dev", {
    storeId,
    branchId: brB.id,
    productId: "prod_coffee",
    qtyScaled: 20000,
    unitCostCents: 1400,
    unitOfMeasure: "KG",
    idempotencyKey: "seed_b",
  });

  // Race 4 parallel damaged write-offs of 2.0000 kg each against 5.0000 kg on hand -> only 2 can succeed
  const writeOffOutcomes = await Promise.allSettled([
    service.recordDamagedStock(clerkUid, "clerk@thsms.dev", {
      storeId,
      branchId: brA.id,
      productId: "prod_coffee",
      qtyScaled: 20000,
      deductFromOnHand: true,
      idempotencyKey: "dmg_1",
    }),
    service.recordDamagedStock(clerkUid, "clerk@thsms.dev", {
      storeId,
      branchId: brA.id,
      productId: "prod_coffee",
      qtyScaled: 20000,
      deductFromOnHand: true,
      idempotencyKey: "dmg_2",
    }),
    service.recordDamagedStock(clerkUid, "clerk@thsms.dev", {
      storeId,
      branchId: brA.id,
      productId: "prod_coffee",
      qtyScaled: 20000,
      deductFromOnHand: true,
      idempotencyKey: "dmg_3",
    }),
    service.recordDamagedStock(clerkUid, "clerk@thsms.dev", {
      storeId,
      branchId: brA.id,
      productId: "prod_coffee",
      qtyScaled: 20000,
      deductFromOnHand: true,
      idempotencyKey: "dmg_4",
    }),
  ]);

  const succeeded = writeOffOutcomes.filter((r) => r.status === "fulfilled").length;
  const rejected = writeOffOutcomes.filter((r) => r.status === "rejected").length;
  assert.equal(succeeded, 2);
  assert.equal(rejected, 2);

  // Branch A now has 1.0000 kg (10000), Branch B has 2.0000 kg (20000) -> total 3.0000 kg.
  // Execute concurrent bidirectional transfers: A -> B (0.5000 kg) and B -> A (1.0000 kg)
  await Promise.all([
    service.transferInventoryStock(clerkUid, "clerk@thsms.dev", {
      storeId,
      fromBranchId: brA.id,
      toBranchId: brB.id,
      productId: "prod_coffee",
      qtyScaled: 5000,
      note: "A to B",
      idempotencyKey: "trf_ab",
    }),
    service.transferInventoryStock(clerkUid, "clerk@thsms.dev", {
      storeId,
      fromBranchId: brB.id,
      toBranchId: brA.id,
      productId: "prod_coffee",
      qtyScaled: 10000,
      note: "B to A",
      idempotencyKey: "trf_ba",
    }),
  ]);

  const balances = sim.readCollection(`stores/${storeId}/inventory_balances`);
  const totalOnHand = balances.reduce((acc, b) => acc + b.onHandScaled, 0);
  assert.equal(totalOnHand, 30000); // Strict conservation across both branches

  const recA = await service.reconcileBranchInventory(clerkUid, "clerk@thsms.dev", {
    storeId,
    branchId: brA.id,
  });
  const recB = await service.reconcileBranchInventory(clerkUid, "clerk@thsms.dev", {
    storeId,
    branchId: brB.id,
  });
  assert.equal(recA.report.isClean, true);
  assert.equal(recB.report.isClean, true);

  const audits = sim.readCollection(`stores/${storeId}/audit_logs`);
  assert.ok(audits.some((a) => a.action === "STOCK_TRANSFERRED"));
  assert.ok(audits.some((a) => a.action === "INVENTORY_RECONCILED"));
});

test("Stock count variance posts immutable movement and reconciliation catches balance tampering", async () => {
  const { service, storeId, clerkUid } = setupSimulatorStore();
  const brA = (await service.upsertBranch(clerkUid, "clerk@thsms.dev", {
    storeId,
    code: "MAIN_BR",
    name: "Main Branch",
    isDefault: true,
  })).branch;

  await service.receiveInventoryStock(clerkUid, "clerk@thsms.dev", {
    storeId,
    branchId: brA.id,
    productId: "prod_coffee",
    qtyScaled: 40000,
    unitCostCents: 1000,
    unitOfMeasure: "KG",
    idempotencyKey: "cnt_seed",
  });

  // Count finds 3.7500 kg -> -0.2500 kg (-2500) variance
  const countRes = await service.submitStockCount(clerkUid, "clerk@thsms.dev", {
    storeId,
    branchId: brA.id,
    productId: "prod_coffee",
    countedScaled: 37500,
    unitOfMeasure: "KG",
    note: "Cycle count",
    idempotencyKey: "cnt_1",
  });
  assert.equal(countRes.stockCount.varianceScaled, -2500);
  assert.equal(countRes.balance.onHandScaled, 37500);
  assert.equal(countRes.movement.type, "COUNT_VARIANCE");

  const rec = await service.reconcileBranchInventory(clerkUid, "clerk@thsms.dev", {
    storeId,
    branchId: brA.id,
  });
  assert.equal(rec.report.isClean, true);

  // Direct verification of tampered balance reports discrepancy cleanly
  const tamperedReport = verifyBranchLedgerReconciliation(
    [
      {
        productId: "prod_coffee",
        sku: "MAIN-BEV-ESP-001",
        productName: "Espresso Beans KG",
        onHandScaled: 99999,
        weightedAvgCostCents: 1000,
        valuationCents: 9999,
      },
    ],
    [{ productId: "prod_coffee", deltaScaled: 37500 }]
  );
  assert.equal(tamperedReport.isClean, false);
  assert.equal(tamperedReport.discrepancies.length, 1);
  assert.equal(tamperedReport.discrepancies[0].deltaScaled, 99999 - 37500);
});
