import test from "node:test";
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { createServer } from "node:net";

async function reservePort() {
  const server = createServer();
  await new Promise((resolve, reject) => {
    server.once("error", reject);
    server.listen(0, "127.0.0.1", resolve);
  });
  const { port } = server.address();
  await new Promise((resolve, reject) => server.close((error) => error ? reject(error) : resolve()));
  return port;
}

test("Veo backend health and App Check request gate", async (t) => {
  const port = await reservePort();
  const child = spawn(process.execPath, ["server.js"], {
    cwd: new URL(".", import.meta.url),
    env: {
      ...process.env,
      PORT: String(port),
      GEMINI_API_KEY: "test-only-placeholder",
      FIREBASE_PROJECT_NUMBER: "123456789",
      FIREBASE_APP_ID: "1:123456789:android:test-app",
    },
    stdio: ["ignore", "pipe", "pipe"],
  });
  let childOutput = "";
  child.stdout.on("data", (chunk) => { childOutput += chunk.toString(); });
  child.stderr.on("data", (chunk) => { childOutput += chunk.toString(); });
  t.after(() => child.kill("SIGTERM"));

  const baseUrl = `http://127.0.0.1:${port}`;
  let health;
  for (let attempt = 0; attempt < 50; attempt += 1) {
    if (child.exitCode !== null) throw new Error(`Veo backend exited: ${childOutput}`);
    try {
      health = await fetch(`${baseUrl}/healthz`);
      break;
    } catch {
      await new Promise((resolve) => setTimeout(resolve, 100));
    }
  }
  assert.ok(health, `Veo backend did not start: ${childOutput}`);
  assert.equal(health.status, 200);
  assert.deepEqual(await health.json(), { status: "ok" });

  const protectedRequests = [
    ["POST", "/v1/videos", { prompt: "test", aspectRatio: "16:9", resolution: "720p" }],
    ["GET", "/v1/videos/status?name=operations/test-operation"],
    ["GET", "/v1/videos/download?name=operations/test-operation"],
    ["GET", "/v1/diagnostics/download"],
    ["POST", "/v1/diagnostics/upload", Buffer.from("test")],
  ];
  for (const [method, path, body] of protectedRequests) {
    const response = await fetch(`${baseUrl}${path}`, {
      method,
      headers: { ...(body ? { "content-type": Buffer.isBuffer(body) ? "application/octet-stream" : "application/json" } : {}) },
      body: body ? (Buffer.isBuffer(body) ? body : JSON.stringify(body)) : undefined,
    });
    assert.equal(response.status, 401, `${method} ${path} must require App Check`);
    assert.match((await response.json()).error, /verification|required|token/i);
  }

  const malformedToken = await fetch(`${baseUrl}/v1/videos/status?name=operations/test-operation`, {
    headers: { "x-firebase-appcheck": "not.a.valid.token" },
  });
  assert.equal(malformedToken.status, 401);
});
