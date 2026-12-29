import { applicationDefault, getApps, initializeApp } from "firebase-admin/app";
import { getAppCheck } from "firebase-admin/app-check";
import { getAuth } from "firebase-admin/auth";
import { getFirestore } from "firebase-admin/firestore";
import { enforceDiagnosticRateLimit, enforceUserRateLimit, requireOperationOwner, saveOperationOwner, verifyAppCheckToken, verifyFirebaseUser } from "./identity.js";
import { createServer } from "node:http";
import { Readable, Transform } from "node:stream";
import { pipeline } from "node:stream/promises";

const port = Number(process.env.PORT || 8080);
const apiKey = process.env.GEMINI_API_KEY;
const appId = process.env.FIREBASE_APP_ID;
const firebaseProjectId = process.env.FIREBASE_PROJECT_ID;
let firebaseServices;
const apiBase = "https://generativelanguage.googleapis.com/v1beta";
const maxRequestBytes = 16 * 1024;
const maxProviderJsonBytes = 1024 * 1024;
const maxVideoBytes = 200 * 1024 * 1024;
const maxDiagnosticBytes = 256 * 1024;
const rateLimitWindowMs = 60_000;
const rateLimitMaxRequests = 90;
const generationLimitMaxRequests = 4;
const clientRequests = new Map();

function getFirebaseServices() {
  if (!firebaseProjectId) {
    throw new Error("FIREBASE_PROJECT_ID must be configured for Veo user authentication.");
  }
  if (!firebaseServices) {
    const app = getApps().find((candidate) => candidate.name === "pixo-veo-backend")
      || initializeApp({
        credential: applicationDefault(),
        projectId: firebaseProjectId,
      }, "pixo-veo-backend");
    const firestore = getFirestore(app);
    firebaseServices = {
      app,
      appCheck: getAppCheck(app),
      auth: getAuth(app),
      firestore,
      operations: firestore.collection("veo_operations"),
    };
  }
  return firebaseServices;
}

function enforceRateLimit(request, response, pathname) {
  const address = request.socket.remoteAddress || "unknown";
  const now = Date.now();
  const current = clientRequests.get(address) || { startedAt: now, count: 0, generations: 0 };
  if (!clientRequests.has(address) && clientRequests.size >= 10_000) {
    for (const [key, value] of clientRequests) {
      if (now - value.startedAt >= rateLimitWindowMs) clientRequests.delete(key);
    }
    if (clientRequests.size >= 10_000) {
      const oldestAddress = clientRequests.keys().next().value;
      if (oldestAddress !== undefined) clientRequests.delete(oldestAddress);
    }
  }
  if (now - current.startedAt >= rateLimitWindowMs) {
    current.startedAt = now;
    current.count = 0;
    current.generations = 0;
  }
  current.count += 1;
  if (pathname === "/v1/videos" && request.method === "POST") current.generations += 1;
  clientRequests.set(address, current);
  if (current.count > rateLimitMaxRequests || current.generations > generationLimitMaxRequests) {
    response.setHeader("retry-after", "60");
    sendJson(response, 429, { error: "Rate limit exceeded. Try again later." });
    return false;
  }
  return true;
}

function sendJson(response, status, body) {
  response.writeHead(status, {
    "content-type": "application/json; charset=utf-8",
    "cache-control": "no-store",
    "x-content-type-options": "nosniff",
  });
  response.end(JSON.stringify(body));
}

async function readRawBody(request, limit) {
  const chunks = [];
  let size = 0;
  for await (const chunk of request) {
    size += chunk.length;
    if (size > limit) throw Object.assign(new Error("Diagnostic payload is too large."), { status: 413 });
    chunks.push(chunk);
  }
  return Buffer.concat(chunks, size);
}

async function readJson(request) {
  let size = 0;
  const chunks = [];
  for await (const chunk of request) {
    size += chunk.length;
    if (size > maxRequestBytes) throw Object.assign(new Error("Request is too large."), { status: 413 });
    chunks.push(chunk);
  }
  try {
    return JSON.parse(Buffer.concat(chunks).toString("utf8"));
  } catch {
    throw Object.assign(new Error("Request body must be valid JSON."), { status: 400 });
  }
}

async function verifyAppCheck(firebase, request, consume = false) {
  await verifyAppCheckToken(
    firebase.appCheck,
    request.headers["x-firebase-appcheck"],
    appId,
    consume,
  );
}

function validateOperationName(name) {
  if (
    typeof name !== "string" ||
    !/^(?:models\/veo-3\.1-generate-preview\/)?operations\/[A-Za-z0-9_-]+$/.test(name)
  ) {
    throw Object.assign(new Error("Invalid generation operation."), { status: 400 });
  }
  return name;
}

async function readLimitedText(response, limit) {
  if (!response.body) return "";
  const reader = response.body.getReader();
  const chunks = [];
  let size = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      size += value.byteLength;
      if (size > limit) {
        await reader.cancel();
        throw Object.assign(new Error("The provider response is too large."), { status: 502 });
      }
      chunks.push(Buffer.from(value));
    }
  } finally {
    reader.releaseLock();
  }
  return Buffer.concat(chunks, size).toString("utf8");
}

async function geminiJson(url, body) {
  const response = await fetch(url, {
    method: body ? "POST" : "GET",
    headers: {
      "x-goog-api-key": apiKey,
      ...(body ? { "content-type": "application/json" } : {}),
    },
    body: body ? JSON.stringify(body) : undefined,
    redirect: "error",
    signal: AbortSignal.timeout(60_000),
  });
  const contentType = response.headers.get("content-type") || "";
  if (!contentType.toLowerCase().includes("application/json")) {
    throw Object.assign(new Error("The video provider returned an unexpected response type."), { status: 502 });
  }
  const declaredLength = Number(response.headers.get("content-length"));
  if (Number.isFinite(declaredLength) && declaredLength > maxProviderJsonBytes) {
    throw Object.assign(new Error("The provider response is too large."), { status: 502 });
  }
  const text = await readLimitedText(response, maxProviderJsonBytes);
  let data;
  try {
    data = JSON.parse(text);
  } catch {
    data = {};
  }
  if (!response.ok) {
    const message = data.error?.message || "The video provider rejected the request.";
    throw Object.assign(new Error(message), { status: response.status >= 500 ? 502 : response.status });
  }
  return data;
}

async function route(request, response) {
  const url = new URL(request.url, "http://localhost");
  if (request.method === "GET" && url.pathname === "/healthz") {
    return sendJson(response, 200, { status: "ok" });
  }
  if (!enforceRateLimit(request, response, url.pathname)) return;
  const appCheckToken = request.headers["x-firebase-appcheck"];
  if (
    typeof appCheckToken !== "string" ||
    appCheckToken.split(".").length !== 3 ||
    appCheckToken.split(".").some((part) => part.length === 0)
  ) {
    throw Object.assign(new Error("App verification required."), { status: 401 });
  }
  const firebase = getFirebaseServices();
  const isDiagnosticRequest =
    (request.method === "GET" && url.pathname === "/v1/diagnostics/download") ||
    (request.method === "POST" && url.pathname === "/v1/diagnostics/upload");
  const consumeAppCheckToken = isDiagnosticRequest ||
    (request.method === "POST" && url.pathname === "/v1/videos") ||
    (request.method === "GET" && url.pathname === "/v1/videos/download");
  await verifyAppCheck(firebase, request, consumeAppCheckToken);
  const ownerUid = await verifyFirebaseUser(firebase.auth, request);
  await enforceUserRateLimit(firebase.firestore, ownerUid, request, url.pathname);
  if (isDiagnosticRequest) await enforceDiagnosticRateLimit(firebase.firestore, ownerUid);

  if (request.method === "GET" && url.pathname === "/v1/diagnostics/download") {
    const payload = Buffer.alloc(maxDiagnosticBytes, 0x50);
    response.writeHead(200, {
      "content-type": "application/octet-stream",
      "content-length": String(payload.length),
      "cache-control": "no-store",
      "x-content-type-options": "nosniff",
    });
    response.end(payload);
    return;
  }

  if (request.method === "POST" && url.pathname === "/v1/diagnostics/upload") {
    const contentType = (request.headers["content-type"] || "").split(";")[0].trim().toLowerCase();
    if (contentType !== "application/octet-stream") {
      throw Object.assign(new Error("Unsupported diagnostic payload type."), { status: 415 });
    }
    const payload = await readRawBody(request, maxDiagnosticBytes);
    if (payload.length === 0) {
      throw Object.assign(new Error("Diagnostic payload must not be empty."), { status: 400 });
    }
    return sendJson(response, 200, { receivedBytes: payload.length });
  }

  if (request.method === "POST" && url.pathname === "/v1/videos") {
    const body = await readJson(request);
    const prompt = typeof body.prompt === "string" ? body.prompt.trim() : "";
    const aspectRatio = body.aspectRatio;
    const resolution = body.resolution;
    if (!prompt || prompt.length > 2_000) {
      throw Object.assign(new Error("Prompt must contain between 1 and 2000 characters."), { status: 400 });
    }
    if (!["16:9", "9:16"].includes(aspectRatio) || !["720p", "1080p"].includes(resolution)) {
      throw Object.assign(new Error("Unsupported aspect ratio or resolution."), { status: 400 });
    }
    const operation = await geminiJson(
      `${apiBase}/models/veo-3.1-generate-preview:predictLongRunning`,
      {
        instances: [{ prompt }],
        parameters: { aspectRatio, resolution },
      },
    );
    if (typeof operation.name !== "string") {
      throw Object.assign(new Error("The provider did not return an operation name."), { status: 502 });
    }
    const name = validateOperationName(operation.name);
    await saveOperationOwner(firebase.operations, name, ownerUid);
    return sendJson(response, 202, { name });
  }

  if (request.method === "GET" && url.pathname === "/v1/videos/status") {
    const name = validateOperationName(url.searchParams.get("name"));
    await requireOperationOwner(firebase.operations, name, ownerUid);
    const operation = await geminiJson(`${apiBase}/${name}`);
    if (operation.error) {
      return sendJson(response, 200, {
        done: true,
        error: operation.error.message || "Video generation failed.",
      });
    }
    return sendJson(response, 200, { done: Boolean(operation.done) });
  }

  if (request.method === "GET" && url.pathname === "/v1/videos/download") {
    const name = validateOperationName(url.searchParams.get("name"));
    await requireOperationOwner(firebase.operations, name, ownerUid);
    const operation = await geminiJson(`${apiBase}/${name}`);
    const videoUri = operation.response?.generateVideoResponse?.generatedSamples?.[0]?.video?.uri;
    if (!operation.done || typeof videoUri !== "string") {
      throw Object.assign(new Error("Generated video is not ready."), { status: 409 });
    }
    let parsedVideoUri;
    try {
      parsedVideoUri = new URL(videoUri);
    } catch {
      throw Object.assign(new Error("The video provider returned an invalid download URL."), { status: 502 });
    }
    if (parsedVideoUri.protocol !== "https:" ||
        parsedVideoUri.hostname !== "generativelanguage.googleapis.com" ||
        parsedVideoUri.port) {
      throw Object.assign(new Error("The video provider returned an untrusted download host."), { status: 502 });
    }
    const videoResponse = await fetch(parsedVideoUri, {
      headers: { "x-goog-api-key": apiKey },
      redirect: "error",
      signal: AbortSignal.timeout(10 * 60 * 1000),
    });
    if (!videoResponse.ok || !videoResponse.body) {
      throw Object.assign(new Error("Unable to download the generated video."), { status: 502 });
    }
    const videoType = (videoResponse.headers.get("content-type") || "").split(";")[0].trim().toLowerCase();
    const declaredVideoLength = Number(videoResponse.headers.get("content-length"));
    if (
      videoType !== "video/mp4" ||
      (Number.isFinite(declaredVideoLength) && declaredVideoLength > maxVideoBytes)
    ) {
      await videoResponse.body.cancel();
      throw Object.assign(new Error("The video provider returned an unsupported or oversized file."), { status: 502 });
    }
    let downloadedBytes = 0;
    const sizeGuard = new Transform({
      transform(chunk, encoding, callback) {
        downloadedBytes += chunk.length;
        if (downloadedBytes > maxVideoBytes) {
          callback(Object.assign(new Error("The generated video exceeds the download limit."), { status: 502 }));
          return;
        }
        callback(null, chunk);
      },
    });
    response.writeHead(200, {
      "content-type": "video/mp4",
      "content-disposition": 'attachment; filename="pixo-veo.mp4"',
      "cache-control": "no-store",
      "x-content-type-options": "nosniff",
    });
    await pipeline(Readable.fromWeb(videoResponse.body), sizeGuard, response);
    return;
  }

  return sendJson(response, 404, { error: "Not found." });
}

if (!apiKey) throw new Error("GEMINI_API_KEY must be provided by Secret Manager.");

const server = createServer((request, response) => {
  route(request, response).catch((error) => {
    if (response.headersSent) {
      response.destroy(error);
      return;
    }
    const status = Number.isInteger(error.status) ? error.status : 500;
    if (status >= 500) {
      console.error("Pixo Veo request failed:", error.name || "Error", status);
    }
    if (status === 429) response.setHeader("retry-after", "60");
    const message = status >= 500
      ? "The service could not complete the request. Try again later."
      : error.message || "The request could not be completed.";
    sendJson(response, status, { error: message });
  });
});
server.headersTimeout = 15_000;
server.requestTimeout = 30_000;
server.keepAliveTimeout = 5_000;
server.listen(port, "0.0.0.0", () => {
  console.log(`Pixo Veo backend listening on ${port}`);
});
