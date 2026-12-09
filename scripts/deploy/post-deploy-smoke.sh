#!/usr/bin/env bash
#
# Post-deployment smoke test.
#
# Runs against the PUBLIC address of the site after a deploy and fails (exit 1)
# if anything is wrong. The deploy workflow runs it, and you can run it by hand:
#
#     scripts/deploy/post-deploy-smoke.sh https://your-site.example.org
#
# It only sends read requests, so it never changes any data. The checks:
#   1. The website's home page loads and is the React app.
#   2. The API answers through the gateway and returns the feature list.
#   3. A protected administrator route refuses a visitor (401). This proves the
#      backend and its security are really running, not just the web page.
#   4. The gateway security headers are present on the live site.
#   5. The gateway does not reveal its version.
#
# The first request is retried for up to about a minute, because the
# containers need a moment to start after a deploy.

set -u

SITE_URL="${1:-${SITE_URL:-}}"
SITE_URL="${SITE_URL%/}"

if [ -z "$SITE_URL" ]; then
  echo "Usage: $0 <site-url>   (for example https://example.org)"
  exit 2
fi

failures=0
summary="${GITHUB_STEP_SUMMARY:-/dev/null}"

{
  echo "### Post-deployment smoke test"
  echo ""
  echo "Site: \`$SITE_URL\`"
  echo ""
  echo "| Check | Result |"
  echo "|---|---|"
} >> "$summary"

report() {
  # report <PASS|FAIL> <name> <detail>
  local result="$1" name="$2" detail="$3"
  echo "$result  $name  ($detail)"
  echo "| $name | $result - $detail |" >> "$summary"
  if [ "$result" = "FAIL" ]; then
    failures=$((failures + 1))
    echo "::error::Smoke test failed: $name ($detail)"
  fi
}

# Fetch a URL; sets $code, $headers and $body.
fetch() {
  local url="$1"
  headers="$(mktemp)"
  body="$(mktemp)"
  code="$(curl -sS -L --max-time 15 -o "$body" -D "$headers" -w '%{http_code}' "$url" 2>/dev/null || echo 000)"
}

# 1. Home page, with retries while the containers start.
ok=0
for attempt in 1 2 3 4 5 6 7 8 9 10 11 12; do
  fetch "$SITE_URL/"
  if [ "$code" = "200" ]; then ok=1; break; fi
  echo "Attempt $attempt: home page answered $code, waiting 5 seconds..."
  sleep 5
done

if [ "$ok" != "1" ]; then
  report FAIL "Home page loads" "HTTP $code after 12 tries"
elif grep -q 'id="root"' "$body"; then
  report PASS "Home page loads and is the React app" "HTTP 200"
else
  report FAIL "Home page is the React app" "HTTP 200 but no root element in the page"
fi
home_headers="$headers"

# 2. API through the gateway.
fetch "$SITE_URL/api/features"
if [ "$code" = "200" ] && grep -q 'featureKey' "$body"; then
  report PASS "API returns the feature list" "HTTP 200"
else
  report FAIL "API returns the feature list" "HTTP $code"
fi

# 3. A protected route must refuse a visitor.
fetch "$SITE_URL/api/admin/customers"
if [ "$code" = "401" ]; then
  report PASS "Admin route refuses a visitor" "HTTP 401"
else
  report FAIL "Admin route refuses a visitor" "expected 401, got HTTP $code"
fi

# 4. Security headers on the live site.
missing=""
for header in x-frame-options x-content-type-options content-security-policy; do
  if ! grep -qi "^$header:" "$home_headers"; then
    missing="$missing $header"
  fi
done
if [ -z "$missing" ]; then
  report PASS "Security headers are present" "X-Frame-Options, X-Content-Type-Options, CSP"
else
  report FAIL "Security headers are present" "missing:$missing"
fi

# 5. No server version in the headers (for example "nginx/1.27").
if grep -qiE '^server:.*[0-9]+\.[0-9]+' "$home_headers"; then
  report FAIL "Server version is hidden" "$(grep -i '^server:' "$home_headers" | head -1 | tr -d '\r')"
else
  report PASS "Server version is hidden" "no version in the Server header"
fi

echo ""
if [ "$failures" -gt 0 ]; then
  echo "SMOKE TEST FAILED: $failures check(s) failed."
  echo "" >> "$summary"
  echo "**Result: FAILED ($failures)**" >> "$summary"
  exit 1
fi

echo "SMOKE TEST PASSED: all checks passed."
echo "" >> "$summary"
echo "**Result: all checks passed**" >> "$summary"
