"""Publish a bounded rolling task window, without changing the Android app."""
import json
import re
import time
from pathlib import Path

CHANNEL = "74ad3861-2e91-47f5-b268-cecf9850d54b"
BASE = Path("exchange")
PLAN = BASE / "plans" / (CHANNEL + ".json")
ACTIVE = BASE / "tasks" / (CHANNEL + ".json")
RESULTS = BASE / "results" / CHANNEL
MAX_WINDOW = 32
LEASE_MS = 55 * 60 * 1000
VALID_ACTIONS = {"battery_pair", "read_volume", "volume_battery", "volume_step", "probe_suite", "media_test", "read_identity", "read_firmware", "read_hardware", "sound_test", "announce_battery"}
MEDIA_ACTIONS = {"play": "Phát nhạc", "pause": "Dừng nhạc", "next": "Bài tiếp", "previous": "Bài trước"}
FUNCTION_NAMES = {"read_identity": "Đọc model và màu", "read_firmware": "Đọc firmware", "read_hardware": "Đọc phần cứng", "sound_test": "Thử âm báo (ACK)", "announce_battery": "Loa đọc pin (ACK)"}

def window(plan, completed, now):
    assert plan["format"] == "BOOM_TEST_PLAN_V1" and plan["channel"] == CHANNEL
    tasks = plan["tasks"]
    assert 1 <= len(tasks) <= 100
    ids = [t["id"] for t in tasks]
    assert len(ids) == len(set(ids))
    for t in tasks:
        assert re.fullmatch(r"[A-Za-z0-9_-]{1,64}", t["id"])
        assert t["action"] in VALID_ACTIONS
        if t["action"] in {"volume_step", "volume_battery"}:
            assert type(t["target31"]) is int and 0 <= t["target31"] <= 9
        if t["action"] == "media_test":
            assert t.get("media") in MEDIA_ACTIONS
        assert t.get("gap_ms", 500) in {0, 200, 500, 1000}
        assert type(t.get("reverse", False)) is bool
    deadline = plan["deadline_epoch_ms"]
    if deadline <= now:
        return []
    lease = min(deadline, now + LEASE_MS)
    return [dict(t, expires_epoch_ms=lease) for t in tasks if t["id"] not in completed][:MAX_WINDOW]

def result_ok(text):
    status = next((line[7:] for line in text.splitlines() if line.startswith("status=")), "")
    return status == "ok" or (status == "suite_finished" and "Hoàn tất: 10/10 thành công" in text)

def step_name(task):
    action = task["action"]
    if action == "media_test":
        return MEDIA_ACTIONS[task["media"]]
    if action in FUNCTION_NAMES:
        return FUNCTION_NAMES[action]
    if action == "read_volume":
        return "Đọc âm lượng"
    if action == "probe_suite":
        return "Kiểm tra giao thức nâng cao (10 phép thử)"
    if action == "volume_step":
        return "Đặt âm lượng " + str(task["target31"]) + "/31"
    order = "SoC → ChargingInfo" if task.get("reverse", False) else "ChargingInfo → SoC"
    gap = str(task.get("gap_ms", 500)) + " ms"
    prefix = "Âm lượng " + str(task["target31"]) + "/31 · " if action == "volume_battery" else ""
    return prefix + order + " · " + gap

def result_field(text, key):
    return next((line[len(key)+1:] for line in text.splitlines() if line.startswith(key+"=")), None)

def positive_number(value):
    return int(value) if value and value.isascii() and value.isdigit() and len(value)<=16 else None

def batch_summary(plan, results):
    tasks = plan["tasks"]
    ids = {t["id"] for t in tasks}
    confirmed = {k: v for k, v in results.items() if k in ids}
    ok = sum(result_ok(v) for v in confirmed.values())
    steps = []
    for task in tasks:
        id = task["id"]
        body = confirmed.get(id)
        status = "waiting" if body is None else "ok" if result_ok(body) else "stopped" if result_field(body,"status") in {"cancelled","suite_stopped","interrupted"} else "failed"
        duration = positive_number(result_field(body,"duration_ms")) if body is not None else None
        steps.append({"id":id,"name":step_name(task),"status":status,"duration_ms":duration})
    stamps = [positive_number(result_field(v,"epoch_ms")) for v in confirmed.values()]
    finished = max((v for v in stamps if v is not None),default=plan["created_epoch_ms"]) if len(confirmed)==len(ids) else None
    return {"id": "batch-" + str(plan["created_epoch_ms"]), "total": len(ids),
            "done": len(confirmed), "ok": ok, "failed": len(confirmed)-ok,
            "started_epoch_ms": plan["created_epoch_ms"], "deadline_epoch_ms": plan["deadline_epoch_ms"],
            "finished_epoch_ms":finished,"steps":steps}

def main():
    plan = json.loads(PLAN.read_text(encoding="utf-8"))
    results = {p.stem: p.read_text(encoding="utf-8") for p in RESULTS.glob("*.txt") if p.is_file()}
    completed = set(results)
    now = int(time.time() * 1000)
    pending = window(plan, completed, now)
    if not pending:
        # Expired harmless legacy task; no runnable task remains.
        data = {"id":"plan-finished-or-expired","action":"read_volume","expires_epoch_ms":0,"tasks":[]}
    else:
        # Older LAB.28 reads the top-level task; LAB.29 reads the array.
        data = dict(pending[0], tasks=pending)
    data["batch"] = batch_summary(plan, results)
    previous = json.loads(ACTIVE.read_text(encoding="utf-8")) if ACTIVE.exists() else {}
    if previous.get("batch") == data["batch"] and previous.get("id") == data["id"] and [x.get("id") for x in previous.get("tasks", [])] == [x["id"] for x in pending] and previous.get("expires_epoch_ms",0) > now+60000:
        print("Window unchanged.")
        return
    ACTIVE.write_text(json.dumps(data, ensure_ascii=False, indent=2)+"\n", encoding="utf-8")
    print("Completed:", len(set(t["id"] for t in plan["tasks"]) & completed), "Published:", len(pending))

if __name__ == "__main__":
    main()
