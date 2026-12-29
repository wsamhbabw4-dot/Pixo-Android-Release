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
