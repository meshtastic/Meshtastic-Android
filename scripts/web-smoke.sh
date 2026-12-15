#!/usr/bin/env bash
# Serves a built web distribution and loads it in headless Chrome (scripts/web-smoke.mjs).
#
#   scripts/web-smoke.sh [dist dir]    default: the site ./kotlin build -m webApp leaves under build/tasks (release, else debug)
#
# Needs node/npm and a Chrome (set CHROME_PATH for another binary); playwright-core is installed into a temp dir.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
dist=${1:-}
if [ -z "$dist" ]; then
  for variant in Release Debug; do
    dist=$root/build/tasks/_webApp_buildWasmJsAppWasmJs$variant
    [ -f "$dist/index.html" ] && break
  done
fi
[ -f "$dist/index.html" ] || { echo "no web distribution at $dist: build it first" >&2; exit 1; }

work=$(mktemp -d)
server=
cleanup() { [ -n "$server" ] && kill "$server" 2>/dev/null || true; rm -rf "$work"; }
trap cleanup EXIT

npm install --prefix "$work" --no-audit --no-fund --silent playwright-core@1 >/dev/null
cp "$root/scripts/web-smoke.mjs" "$work/"

port=$(python3 -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])')
# http.server's default listen backlog of 5 resets some of the connections Chrome opens at once.
python3 -c '
import functools, http.server, sys
http.server.ThreadingHTTPServer.request_queue_size = 128
handler = functools.partial(http.server.SimpleHTTPRequestHandler, directory=sys.argv[2])
http.server.ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1])), handler).serve_forever()
' "$port" "$dist" >"$work/server.log" 2>&1 &
server=$!
for _ in $(seq 50); do
  curl -fsS "http://127.0.0.1:$port/" >/dev/null 2>&1 && break
  sleep 0.2
done

( cd "$work" && node web-smoke.mjs "http://127.0.0.1:$port/" )
