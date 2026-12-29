import test from "node:test";
import assert from "node:assert/strict";
import {
  operationDocumentId,
  readBearerToken,
  requireOperationOwner,
  saveOperationOwner,
  verifyFirebaseUser,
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
