#!/usr/bin/env bash
set -euo pipefail

PROJECT_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PORT="${JDLOCAL_E2E_PORT:-3139}"
GRADLE_CMD="${JDLOCAL_GRADLE:-$PROJECT_ROOT/gradlew}"
cd "$PROJECT_ROOT"
"$GRADLE_CMD" jar >/dev/null
java --add-modules=jdk.httpserver -jar build/libs/JDLocalWebUI-1.0.0.jar "$PORT" >build/e2e-server.log 2>&1 &
SERVER_PID=$!
trap 'kill "$SERVER_PID" 2>/dev/null || true' EXIT

for _ in {1..40}; do
  if curl --noproxy '*' -fsS "http://127.0.0.1:$PORT/api/v1/health" >/dev/null 2>&1; then break; fi
  sleep .25
done

curl --noproxy '*' -fsS -H 'Content-Type: application/json' -d '{"links":"https://example.test/e2e.zip","packageName":"Browser E2E"}' "http://127.0.0.1:$PORT/api/v1/links" | rg -q '"accepted":true'
curl --noproxy '*' -fsS "http://127.0.0.1:$PORT/api/v1/snapshot?view=linkgrabber" | rg -q 'Browser E2E'
curl --noproxy '*' -fsS -H 'Content-Type: application/json' -d '{"packageIds":[2],"password":"test-password"}' "http://127.0.0.1:$PORT/api/v1/archive" | rg -q '"archives":1'
curl --noproxy '*' -fsS "http://127.0.0.1:$PORT/api/v1/connections" | rg -q '"connections"'
curl --noproxy '*' -fsS "http://127.0.0.1:$PORT/api/v1/settings" | rg -q '"scheduler"'

if command -v chromium >/dev/null; then
  chromium --headless --no-sandbox --disable-gpu --virtual-time-budget=2500 --dump-dom "http://127.0.0.1:$PORT" 2>/dev/null | rg -q 'Ubuntu images'
  echo "Browser + API end-to-end smoke test passed."
else
  echo "API end-to-end smoke test passed (Chromium not installed; browser check skipped)."
fi
