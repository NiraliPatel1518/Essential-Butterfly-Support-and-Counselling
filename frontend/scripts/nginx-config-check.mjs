// Static test for the two nginx configurations (no Docker needed).
//
// Checks: the development gateway (gateway/nginx.conf) and the production web
//         server (deploy/ecs/nginx.conf) both keep the security settings.
// How:    read each file as text and look for every required directive.
//         A missing directive fails the test, so the CI/CD pipeline stops
//         and nothing is deployed.
import { readFile, mkdir, writeFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import path from "node:path";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..", "..");
const files = ["gateway/nginx.conf", "deploy/ecs/nginx.conf"];

const required = [
  ["hides the nginx version", /server_tokens\s+off;/],
  ["limits the upload size to 26 MB", /client_max_body_size\s+26m;/],
  ["limits requests per second", /limit_req_zone\s+\S+\s+zone=api_limit:\w+\s+rate=15r\/s;/],
  ["uses the request limit on the API", /location\s+\/api\/\s*\{[^}]*limit_req\s+zone=api_limit\s+burst=30\s+nodelay;/s],
  ["limits connections per client", /limit_conn\s+client_connections\s+30;/],
  ["sends X-Content-Type-Options: nosniff", /add_header\s+X-Content-Type-Options\s+"nosniff"\s+always;/],
  ["sends X-Frame-Options: DENY", /add_header\s+X-Frame-Options\s+"DENY"\s+always;/],
  ["sends a Referrer-Policy", /add_header\s+Referrer-Policy\s+"strict-origin-when-cross-origin"\s+always;/],
  ["sends a Permissions-Policy", /add_header\s+Permissions-Policy\s+"camera=\(\), microphone=\(\), geolocation=\(\)"\s+always;/],
  ["sends a Content-Security-Policy with default-src 'self'", /add_header\s+Content-Security-Policy\s+"[^"]*default-src 'self'/],
  ["blocks framing in the Content-Security-Policy", /add_header\s+Content-Security-Policy\s+"[^"]*frame-ancestors 'none'/],
  ["blocks plugins in the Content-Security-Policy", /add_header\s+Content-Security-Policy\s+"[^"]*object-src 'none'/],
  ["sends the API to the backend", /location\s+\/api\/\s*\{[^}]*proxy_pass\s+http:\/\/backend_service;/s],
];

const report = [];
let failed = 0;

for (const file of files) {
  const text = await readFile(path.join(root, file), "utf8");
  for (const [name, pattern] of required) {
    const passed = pattern.test(text);
    if (!passed) failed += 1;
    report.push({ file, check: name, passed });
    console.log(`${passed ? "PASS" : "FAIL"} ${file}: ${name}`);
  }
}

await mkdir("test-results", { recursive: true });
await writeFile("test-results/nginx-config.json", JSON.stringify(report, null, 2));
console.log(`\n${report.length - failed} of ${report.length} checks passed.`);
if (failed > 0) process.exitCode = 1;
