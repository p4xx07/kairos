#!/bin/sh
# Run with locally built kairos-api:test-13 and kairos-web:test-13 images.
set -eu
net=kairos13-check-$$
docker network create "$net"
trap 'docker rm -f "$net-web" "$net-old" "$net-new" >/dev/null 2>&1 || true; docker network rm "$net" >/dev/null' EXIT
backend() {
 docker run -d --platform linux/amd64 --network "$net" --network-alias api --network-alias mcp --name "$net-$1" kairos-api:test-13 .venv/bin/python -u -c '
import sys,threading,http.server as h
class Echo(h.BaseHTTPRequestHandler):
 def do_GET(self):
  self.send_response(200)
  self.end_headers()
  self.wfile.write((sys.argv[1]+self.path).encode())
threading.Thread(target=h.HTTPServer(("",8001), Echo).serve_forever,daemon=True).start()
h.HTTPServer(("",8000), Echo).serve_forever()' "$1"
}
backend old
docker run -d --platform linux/amd64 --network "$net" --name "$net-web" kairos-web:test-13
check_routes() {
 for path in '/api/documents?q=test%20file' '/mcp?test=1' /healthz /livez; do
 result=$(docker exec "$net-web" wget -qO- "http://127.0.0.1:8080$path")
 echo "$result"
 test "$result" = "$1$path"
 done
}
sleep 3
check_routes old
backend new
docker stop -t 1 "$net-old"
sleep 6
check_routes new
