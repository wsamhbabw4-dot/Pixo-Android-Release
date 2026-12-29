import test from "node:test";
import assert from "node:assert/strict";
import {
  enforceUserRateLimit,
  enforceDiagnosticRateLimit,
  operationDocumentId,
  readBearerToken,
  requireOperationOwner,
  saveOperationOwner,
  verifyFirebaseUser,
  verifyAppCheckToken,
} from "./identity.js";

test("Firebase bearer token is required and parsed strictly", () => {
  assert.throws(() => readBearerToken({ headers: {} }), { status: 401 });
  assert.throws(
    () => readBearerToken({ headers: { authorization: "Basic abc" } }),
    { status: 401 },
  );
  assert.equal(
    readBearerToken({ headers: { authorization: "Bearer header.payload.signature" } }),
    "header.payload.signature",
  );
});

test("Firebase ID token verification returns only a verified UID", async () => {
  const request = { headers: { authorization: "Bearer valid.token.value" } };
  const auth = {
    async verifyIdToken(token, checkRevoked) {
      assert.equal(token, "valid.token.value");
      assert.equal(checkRevoked, true);
      return { uid: "user-123" };
    },
  };
  assert.equal(await verifyFirebaseUser(auth, request), "user-123");
  await assert.rejects(
    verifyFirebaseUser({ verifyIdToken: async () => { throw new Error("expired"); } }, request),
    { status: 401 },
  );
});

test("Veo operation records are bound to one owner and do not reveal other users' operations", async () => {
  const documents = new Map();
  const collection = {
    doc(id) {
      return {
        async create(data) {
          if (documents.has(id)) throw new Error("already exists");
          documents.set(id, data);
        },
        async get() {
          const data = documents.get(id);
          return { exists: Boolean(data), data: () => data };
        },
      };
    },
  };
  const name = "operations/opaque-operation-id";
  assert.match(operationDocumentId(name), /^[a-f0-9]{64}$/);
  await saveOperationOwner(collection, name, "owner-a");
  assert.equal((await requireOperationOwner(collection, name, "owner-a")).ownerUid, "owner-a");
  await assert.rejects(
    requireOperationOwner(collection, name, "owner-b"),
    { status: 404 },
  );
  await assert.rejects(
    requireOperationOwner(collection, "operations/unknown", "owner-a"),
    { status: 404 },
  );
});

test("distributed per-user rate limit counts generations atomically per minute", async () => {
  const records = new Map();
  const firestore = {
    collection(name) {
      assert.equal(name, "veo_rate_limits");
      return {
        doc(id) {
          return {
            id,
          };
        },
      };
    },
    async runTransaction(callback) {
      const pending = [];
      const transaction = {
        async get(reference) {
          const data = records.get(reference.id);
          return { exists: Boolean(data), data: () => data };
        },
        set(reference, data) {
          pending.push([reference.id, data]);
        },
      };
      await callback(transaction);
      for (const [id, data] of pending) records.set(id, data);
    },
  };
  const generation = { method: "POST" };
  for (let i = 0; i < 4; i += 1) {
    await enforceUserRateLimit(firestore, "uid-1", generation, "/v1/videos", 120_000);
  }
  await assert.rejects(
    enforceUserRateLimit(firestore, "uid-1", generation, "/v1/videos", 120_000),
    { status: 429 },
  );
  await enforceUserRateLimit(firestore, "uid-2", generation, "/v1/videos", 120_000);
  const statusRequest = { method: "GET" };
  await enforceUserRateLimit(firestore, "uid-1", statusRequest, "/v1/videos/status", 120_000);
});

test("distributed per-user request quota rejects request 91 and resets in the next minute bucket", async () => {
  const records = new Map();
  const firestore = {
    collection(name) {
      assert.equal(name, "veo_rate_limits");
      return {
        doc(id) { return { id }; },
      };
    },
    async runTransaction(callback) {
      const pending = [];
      const transaction = {
        async get(reference) {
          const data = records.get(reference.id);
          return { exists: Boolean(data), data: () => data };
        },
        set(reference, data) { pending.push([reference.id, data]); },
      };
      await callback(transaction);
      for (const [id, data] of pending) records.set(id, data);
    },
  };
  const statusRequest = { method: "GET" };
  for (let i = 0; i < 90; i += 1) {
    await enforceUserRateLimit(firestore, "uid-request-cap", statusRequest, "/v1/videos/status", 180_000);
  }
  await assert.rejects(
    enforceUserRateLimit(firestore, "uid-request-cap", statusRequest, "/v1/videos/status", 180_000),
    { status: 429 },
  );
  await enforceUserRateLimit(firestore, "uid-request-cap", statusRequest, "/v1/videos/status", 240_000);
});


test("App Check verification consumes one-time tokens on sensitive operations", async () => {
  const calls = [];
  const appCheck = {
    async verifyToken(token, options) {
      calls.push({ token, options });
      if (token === "replayed" && options?.consume) return { appId: "pixo-app", alreadyConsumed: true };
      return { appId: token === "wrong-app" ? "other-app" : "pixo-app" };
    },
  };
  assert.equal((await verifyAppCheckToken(appCheck, "standard", "pixo-app")).appId, "pixo-app");
  assert.deepEqual(calls[0], { token: "standard", options: undefined });
  assert.equal((await verifyAppCheckToken(appCheck, "one-time", "pixo-app", true)).appId, "pixo-app");
  assert.deepEqual(calls[1], { token: "one-time", options: { consume: true } });
  await assert.rejects(verifyAppCheckToken(appCheck, "replayed", "pixo-app", true), { status: 401 });
  await assert.rejects(verifyAppCheckToken(appCheck, "", "pixo-app", false), { status: 401 });
  await assert.rejects(verifyAppCheckToken(appCheck, "wrong-app", "pixo-app"), { status: 401 });
});


test("diagnostic speed tests are capped at four authenticated requests per user per minute", async () => {
  const records = new Map();
  const firestore = {
    collection(name) {
      assert.equal(name, "veo_rate_limits");
      return { doc(id) { return { id }; } };
    },
    async runTransaction(callback) {
      const pending = [];
      const transaction = {
        async get(reference) {
          const data = records.get(reference.id);
          return { exists: Boolean(data), data: () => data };
        },
        set(reference, data, options) {
          const prior = records.get(reference.id) || {};
          pending.push([reference.id, options?.merge ? { ...prior, ...data } : data]);
        },
      };
      await callback(transaction);
      for (const [id, data] of pending) records.set(id, data);
    },
  };
  for (let i = 0; i < 4; i += 1) {
    await enforceDiagnosticRateLimit(firestore, "diagnostic-user", 300_000);
  }
  await assert.rejects(
    enforceDiagnosticRateLimit(firestore, "diagnostic-user", 300_000),
    { status: 429 },
  );
  await enforceDiagnosticRateLimit(firestore, "another-user", 300_000);
});


test("Veo and diagnostic quotas coexist in the same Firestore rate-limit bucket", async () => {
  const records = new Map();
  const firestore = {
    collection() {
      return { doc(id) { return { id }; } };
    },
    async runTransaction(callback) {
      const pending = [];
      const transaction = {
        async get(reference) {
          const data = records.get(reference.id);
          return { exists: Boolean(data), data: () => data };
        },
        set(reference, data, options) {
          const prior = records.get(reference.id) || {};
          pending.push([reference.id, options?.merge ? { ...prior, ...data } : data]);
        },
      };
      await callback(transaction);
      for (const [id, data] of pending) records.set(id, data);
    },
  };
  const now = 360_000;
  await enforceDiagnosticRateLimit(firestore, "shared-user", now);
  await enforceUserRateLimit(firestore, "shared-user", { method: "GET" }, "/v1/videos/status", now);
  await enforceDiagnosticRateLimit(firestore, "shared-user", now);
  await enforceDiagnosticRateLimit(firestore, "shared-user", now);
  await enforceDiagnosticRateLimit(firestore, "shared-user", now);
  await assert.rejects(
    enforceDiagnosticRateLimit(firestore, "shared-user", now),
    { status: 429 },
  );
});
