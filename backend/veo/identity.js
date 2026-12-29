import { createHash } from "node:crypto";

export function readBearerToken(request) {
  const header = request.headers.authorization;
  if (typeof header !== "string") {
    throw Object.assign(new Error("User authentication required."), { status: 401 });
  }
  const match = /^Bearer ([A-Za-z0-9._~-]+)$/.exec(header);
  if (!match) {
    throw Object.assign(new Error("Invalid user authentication token."), { status: 401 });
  }
  return match[1];
}

export async function verifyFirebaseUser(auth, request) {
  const token = readBearerToken(request);
  try {
    const decoded = await auth.verifyIdToken(token, true);
    if (typeof decoded.uid !== "string" || decoded.uid.length === 0) {
      throw new Error("Firebase token has no user ID.");
    }
    return decoded.uid;
  } catch {
    throw Object.assign(new Error("User authentication failed."), { status: 401 });
  }
}

export function operationDocumentId(operationName) {
  return createHash("sha256").update(operationName, "utf8").digest("hex");
}

export async function saveOperationOwner(collection, operationName, ownerUid) {
  await collection.doc(operationDocumentId(operationName)).create({
    operationName,
    ownerUid,
    createdAt: new Date(),
  });
}

export async function requireOperationOwner(collection, operationName, ownerUid) {
  const snapshot = await collection.doc(operationDocumentId(operationName)).get();
  const record = snapshot.exists ? snapshot.data() : null;
  if (!record || record.operationName !== operationName || record.ownerUid !== ownerUid) {
    throw Object.assign(new Error("Video operation not found."), { status: 404 });
  }
  return record;
}

export async function enforceUserRateLimit(
  firestore,
  ownerUid,
  request,
  pathname,
  now = Date.now(),
) {
  const windowMs = 60_000;
  const bucket = Math.floor(now / windowMs);
  const ownerKey = createHash("sha256").update(ownerUid, "utf8").digest("hex");
  const reference = firestore.collection("veo_rate_limits").doc(`${ownerKey}_${bucket}`);
  const isGeneration = request.method === "POST" && pathname === "/v1/videos";
  await firestore.runTransaction(async (transaction) => {
    const snapshot = await transaction.get(reference);
    const current = snapshot.exists ? snapshot.data() : {};
    const requests = Number(current.requests || 0);
    const generations = Number(current.generations || 0);
    if (requests >= 90 || (isGeneration && generations >= 4)) {
      throw Object.assign(new Error("Rate limit exceeded. Try again later."), { status: 429 });
    }
    transaction.set(reference, {
      requests: requests + 1,
      generations: generations + (isGeneration ? 1 : 0),
      expiresAt: new Date((bucket + 2) * windowMs),
    }, { merge: true });
  });
}


export async function verifyAppCheckToken(appCheck, token, expectedAppId, consume = false) {
  if (typeof token !== "string" || token.length === 0 ||
      typeof expectedAppId !== "string" || expectedAppId.length === 0) {
    throw Object.assign(new Error("App verification required."), { status: 401 });
  }
  try {
    const claims = await appCheck.verifyToken(
      token,
      consume ? { consume: true } : undefined,
    );
    if (claims.appId !== expectedAppId || (consume && claims.alreadyConsumed)) {
      throw new Error("App Check token has already been used.");
    }
    return claims;
  } catch {
    throw Object.assign(new Error("App verification failed."), { status: 401 });
  }
}


export async function enforceDiagnosticRateLimit(firestore, ownerUid, now = Date.now()) {
  const windowMs = 60_000;
  const bucket = Math.floor(now / windowMs);
  const ownerKey = createHash("sha256").update(ownerUid, "utf8").digest("hex");
  const reference = firestore.collection("veo_rate_limits").doc(`${ownerKey}_${bucket}`);
  await firestore.runTransaction(async (transaction) => {
    const snapshot = await transaction.get(reference);
    const current = snapshot.exists ? snapshot.data() : {};
    const requests = Number(current.diagnosticRequests || 0);
    if (requests >= 4) {
      throw Object.assign(new Error("Diagnostic test limit reached. Try again later."), { status: 429 });
    }
    transaction.set(reference, {
      diagnosticRequests: requests + 1,
      expiresAt: new Date((bucket + 2) * windowMs),
    }, { merge: true });
  });
}
