// Security tests for the running gateway (the nginx reverse proxy in front of the app).
//
// Checks: security headers, hidden server version, upload size limit, request
//         rate limit and the gateway health address.
// How:    send real HTTP requests to the running Docker stack and compare the
//         answers with what the gateway must do. Any failed check sets a
//         non-zero exit code, so the CI/CD pipeline stops and nothing is deployed.
import net from "node:net";
import { mkdir, writeFile } from "node:fs/promises";

const baseURL = process.env.GATEWAY_BASE_URL || "http://localhost:5173";
const MAX_BODY_BYTES = 26 * 1024 * 1024;

const report = [];

async function check(name, run) {
  try {
    await run();
    report.push({ name, passed: true });
    console.log(`PASS ${name}`);
  } catch (error) {
    report.push({ name, passed: false, error: error.message });
    console.log(`FAIL ${name}: ${error.message}`);
  }
}

function assert(condition, message) {
  if (!condition) throw new Error(message);
}

// Sends only the request headers, with a body size that we claim, and reads
// the status line. nginx answers 413 straight away when the size is too big.
function postWithDeclaredSize(pathname, size) {
  return new Promise((resolve, reject) => {
    const { hostname, port } = new URL(baseURL);
    const socket = net.connect(Number(port || 80), hostname);
    let received = "";

    socket.setTimeout(10000, () => {
      socket.destroy();
      reject(new Error("No answer from the gateway within 10 seconds."));
    });
    socket.on("error", reject);
    socket.on("data", (chunk) => {
      received += chunk.toString("latin1");
      const match = received.match(/^HTTP\/1\.[01] (\d{3})/);
      if (match) {
        socket.destroy();
        resolve(Number(match[1]));
      }
    });
    socket.write(
      `POST ${pathname} HTTP/1.1\r\nHost: ${hostname}\r\n` +
        `Content-Type: application/octet-stream\r\nContent-Length: ${size}\r\n` +
        `Connection: close\r\n\r\n`
    );
  });
}

// The backend and the gateway can both send the same header, and fetch joins
// the two copies like "nosniff, nosniff". That is safe as long as every copy
// has the same correct value, so we check each copy.
function expectEveryCopy(response, name, expected) {
  const copies = (response.headers.get(name) || "").split(",").map((value) => value.trim());
  assert(
    copies[0] !== "" && copies.every((value) => value === expected),
    `${name} is not ${expected} (got: ${copies.join(" | ") || "missing"})`
  );
}

function expectSecurityHeaders(response) {
  const header = (name) => response.headers.get(name) || "";
  expectEveryCopy(response, "x-content-type-options", "nosniff");
  expectEveryCopy(response, "x-frame-options", "DENY");
  assert(
    header("referrer-policy") === "strict-origin-when-cross-origin",
    "Referrer-Policy is missing or different"
  );
  assert(header("permissions-policy").includes("camera=()"), "Permissions-Policy does not turn the camera off");
  const csp = header("content-security-policy");
  assert(csp.includes("default-src 'self'"), "Content-Security-Policy has no default-src 'self'");
  assert(csp.includes("frame-ancestors 'none'"), "Content-Security-Policy does not block framing");
  assert(csp.includes("object-src 'none'"), "Content-Security-Policy does not block plugins");
}

await check("the home page has the security headers", async () => {
  expectSecurityHeaders(await fetch(new URL("/", baseURL)));
});

await check("an API answer has the security headers", async () => {
  expectSecurityHeaders(await fetch(new URL("/api/memory-wall", baseURL)));
});

await check("an error page has the security headers", async () => {
  const response = await fetch(new URL("/api/this-address-does-not-exist", baseURL));
  assert(response.status >= 400, `Expected an error status, got ${response.status}`);
  expectSecurityHeaders(response);
});

await check("the nginx version number is hidden", async () => {
  const server = (await fetch(new URL("/", baseURL))).headers.get("server") || "";
  assert(!/\d/.test(server), `The Server header shows a version: ${server}`);
});

await check("the gateway health address answers 200", async () => {
  const response = await fetch(new URL("/gateway-health", baseURL));
  assert(response.status === 200, `Expected 200, got ${response.status}`);
  assert((await response.text()).includes("gateway healthy"), "Unexpected health text");
});

await check("an upload bigger than 26 MB is refused with 413", async () => {
  const status = await postWithDeclaredSize("/api/contact", MAX_BODY_BYTES + 1024 * 1024);
  assert(status === 413, `Expected 413, got ${status}`);
});

await check("a small request is not refused for its size", async () => {
  const response = await fetch(new URL("/api/contact", baseURL), {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({}),
  });
  assert(response.status !== 413, "A small request was refused as too big");
  assert(response.status < 500, `The gateway or backend failed with ${response.status}`);
});

await check("too many requests at once are slowed down (503 or 429)", async () => {
  const answers = await Promise.all(
    Array.from({ length: 150 }, () =>
      fetch(new URL("/api/memory-wall", baseURL)).then((response) => response.status)
    )
  );
  const refused = answers.filter((status) => status === 503 || status === 429).length;
  const allowed = answers.filter((status) => status !== 503 && status !== 429).length;
  assert(refused > 0, "No request was slowed down, so the rate limit is not working");
  assert(allowed > 0, "Every request was refused, so normal visitors would be blocked");
  console.log(`     (${allowed} allowed, ${refused} refused out of ${answers.length})`);
});

// Let the limit settle so later steps in the pipeline are not refused.
await new Promise((resolve) => setTimeout(resolve, 4000));

await mkdir("test-results", { recursive: true });
await writeFile("test-results/gateway-security.json", JSON.stringify(report, null, 2));

const failed = report.filter((item) => !item.passed).length;
console.log(`\n${report.length - failed} of ${report.length} checks passed.`);
if (failed > 0) process.exitCode = 1;
