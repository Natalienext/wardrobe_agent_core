"""Drive wardrobe-mcp.jar over stdio (raw JSON-RPC) against a fake wardrobe-api.

Fake API modes (by port): 8101 -> 400 with JSON body, 8102 -> 500, 8103 -> sleeps 90 s, 8199 -> nothing listens.
Usage: python3 -I probe_mcp.py <jar> <api_url> [call_timeout_s]
"""
import json, subprocess, sys, threading, time, queue

jar, api_url = sys.argv[1], sys.argv[2]
call_timeout = float(sys.argv[3]) if len(sys.argv) > 3 else 20
p = subprocess.Popen(["java", "-jar", jar], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                     stderr=subprocess.DEVNULL, env={"API_URL": api_url, "PATH": "/usr/bin:/bin"}, text=True)
out = queue.Queue()
threading.Thread(target=lambda: [out.put(l) for l in p.stdout], daemon=True).start()

def send(msg):
    p.stdin.write(json.dumps(msg) + "\n"); p.stdin.flush()

def wait(id_, timeout):
    end = time.time() + timeout
    while time.time() < end:
        try:
            m = json.loads(out.get(timeout=max(0.1, end - time.time())))
        except queue.Empty:
            break
        if m.get("id") == id_:
            return m
    return None

send({"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {"protocolVersion": "2025-06-18", "capabilities": {}, "clientInfo": {"name": "probe", "version": "0"}}})
init = wait(1, 60)
print("initialize.protocolVersion:", init and init["result"].get("protocolVersion"))
send({"jsonrpc": "2.0", "method": "notifications/initialized"})
send({"jsonrpc": "2.0", "id": 2, "method": "tools/list"})
tl = wait(2, 20)
if "--list" in sys.argv:
    print("tools/list:", json.dumps(tl["result"], ensure_ascii=False))
calls = [("valid args", {"excludeType": ["SKIRT"]}), ("bad enum value", {"excludeType": ["FOO"]})]
for i, (label, args) in enumerate(calls, start=3):
    t = time.time()
    send({"jsonrpc": "2.0", "id": i, "method": "tools/call", "params": {"name": "wardrobe_search", "arguments": args}})
    r = wait(i, call_timeout)
    print(f"[{label}] {time.time() - t:.1f}s ->", json.dumps(r, ensure_ascii=False)[:600] if r else f"NO RESPONSE within {call_timeout}s")
send({"jsonrpc": "2.0", "id": 9, "method": "tools/call", "params": {"name": "no_such_tool", "arguments": {}}})
print("[unknown tool] ->", json.dumps(wait(9, 10), ensure_ascii=False)[:400])
p.kill()
