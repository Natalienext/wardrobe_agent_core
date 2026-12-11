"""Probe wardrobe-memory on localhost:8091: turn open/close codes and recall latency."""
import json, time, urllib.request, urllib.error, statistics

BASE = "http://127.0.0.1:8091"

def post(path, body):
    req = urllib.request.Request(BASE + path, data=json.dumps(body).encode(), method="POST",
                                 headers={"Content-Type": "application/json"})
    t = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=5) as r:
            code, text = r.status, r.read().decode()
    except urllib.error.HTTPError as e:
        code, text = e.code, e.read().decode()
    return code, text, (time.perf_counter() - t) * 1000

def show(label, res):
    print(f"{label}: HTTP {res[0]} {res[1]}")

show("open task-1", post("/turns", {"user_id": "me", "session_id": "s1", "external_id": "task-1", "user_text": "я не ношу юбки"}))
show("open task-1 again", post("/turns", {"user_id": "me", "session_id": "s1", "external_id": "task-1", "user_text": "я не ношу юбки"}))
show("open task-2 (task-1 still open)", post("/turns", {"user_id": "me", "session_id": "s1", "external_id": "task-2", "user_text": "собери образ"}))
show("close task-1 (abandoned)", post("/turns/close", {"user_id": "me", "external_id": "task-1", "assistant_text": "x"}))
show("close task-2", post("/turns/close", {"user_id": "me", "external_id": "task-2", "assistant_text": "образ готов"}))
show("close task-2 again", post("/turns/close", {"user_id": "me", "external_id": "task-2", "assistant_text": "образ готов"}))
show("close unknown", post("/turns/close", {"user_id": "me", "external_id": "nope", "assistant_text": "x"}))
show("open task-3", post("/turns", {"user_id": "me", "session_id": "s1", "external_id": "task-3", "user_text": "я не ношу юбки и люблю синий цвет"}))
show("seed fact", post("/facts", {"user_id": "me", "kind": "constraint", "scope": "global", "fact": "не носит юбки", "quote": "я не ношу юбки"}))
show("seed fact 2", post("/facts", {"user_id": "me", "kind": "preference", "scope": "global", "fact": "любит синий цвет", "quote": "люблю синий цвет"}))
show("recall", post("/recall", {"user_id": "me", "q": "юбки синий"}))
lat = [post("/recall", {"user_id": "me", "q": "собери образ без юбки, синий"})[2] for _ in range(50)]
print(f"recall x50 ms: min={min(lat):.1f} median={statistics.median(lat):.1f} p95={sorted(lat)[47]:.1f} max={max(lat):.1f}")
