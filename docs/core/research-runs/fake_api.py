"""Fake wardrobe-api: port 8101 -> 400 JSON, 8102 -> 500, 8103 -> sleep 90 s then 200."""
import http.server, json, threading, time

class H(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        port = self.server.server_address[1]
        if port == 8103:
            time.sleep(90)
            code, body = 200, {"items": []}
        elif port == 8101:
            code, body = 400, {"error": "Invalid parameter 'excludeType': Unknown value 'FOO'. Allowed values: T_SHIRT, SKIRT"}
        else:
            code, body = 500, {"error": "boom"}
        data = json.dumps(body).encode()
        self.send_response(code); self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data))); self.end_headers(); self.wfile.write(data)
    def log_message(self, *a):
        pass

for port in (8101, 8102, 8103):
    s = http.server.ThreadingHTTPServer(("127.0.0.1", port), H)
    threading.Thread(target=s.serve_forever, daemon=True).start()
while True:
    time.sleep(3600)
