import test from "node:test";
import assert from "node:assert/strict";
import { createHash, randomUUID } from "node:crypto";
import { deleteApp, initializeApp } from "firebase-admin/app";
import { getFirestore } from "firebase-admin/firestore";
import {
  enforceUserRateLimit,
  enforceDiagnosticRateLimit,
  requireOperationOwner,
  saveOperationOwner,
} from "./identity.js";

const emulatorEnabled = Boolean(process.env.FIRESTORE_EMULATOR_HOST);

test("Firestore emulator enforces concurrent quotas and operation ownership", {
  skip: !emulatorEnabled,
  timeout: 120_000,
}, async (t) => {
  const projectId = process.env.GCLOUD_PROJECT || "demo-pixo-security";
  const app = initializeApp({ projectId }, `pixo-security-test-${randomUUID()}`);
  const firestore = getFirestore(app);
  const ownerUid = `test-user-${randomUUID()}`;
  const operationName = `operations/test-${randomUUID()}`;
  const now = 600_000;
  const bucket = Math.floor(now / 60_000);
  const rateLimitId = `${createHash("sha256").update(ownerUid, "utf8").digest("hex")}_${bucket}`;
  const operationId = createHash("sha256").update(operationName, "utf8").digest("hex");

  t.after(async () => {
    await Promise.all([
      firestore.collection("veo_rate_limits").doc(rateLimitId).delete(),
      firestore.collection("veo_operations").doc(operationId).delete(),
    ]);
    await deleteApp(app);
  });

  // Interleave both quotas in one minute bucket: one quota update must not
  // overwrite the other quota's Firestore fields.
  await enforceDiagnosticRateLimit(firestore, ownerUid, now);

  const generationRequest = { method: "POST" };
  const attempts = await Promise.allSettled(
    Array.from({ length: 8 }, () =>
      enforceUserRateLimit(firestore, ownerUid, generationRequest, "/v1/videos", now),
    ),
  );
  assert.equal(attempts.filter((result) => result.status === "fulfilled").length, 4);
  assert.equal(
    attempts.filter((result) => result.status === "rejected" && result.reason?.status === 429).length,
    4,
  );

  for (let index = 0; index < 3; index += 1) {
    await enforceDiagnosticRateLimit(firestore, ownerUid, now);
  }
  await assert.rejects(
    enforceDiagnosticRateLimit(firestore, ownerUid, now),
    { status: 429 },
  );

  await saveOperationOwner(firestore.collection("veo_operations"), operationName, ownerUid);
  const record = await requireOperationOwner(
    firestore.collection("veo_operations"),
    operationName,
    ownerUid,
  );
  assert.equal(record.ownerUid, ownerUid);
  await assert.rejects(
    requireOperationOwner(firestore.collection("veo_operations"), operationName, "another-user"),
    { status: 404 },
  );

  const emulatorHost = process.env.FIRESTORE_EMULATOR_HOST;
  const unauthenticatedWrite = await fetch(
    `http://${emulatorHost}/v1/projects/${projectId}/databases/(default)/documents/veo_operations?documentId=client-write-${randomUUID()}`,
    {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ fields: { ownerUid: { stringValue: "attacker" } } }),
    },
  );
  assert.equal(unauthenticatedWrite.status, 403);
});
