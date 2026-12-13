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
VALID_ACTIONS = {"battery_pair", "read_volume", "volume_battery", "volume_step", "probe_suite"}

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
        assert t.get("gap_ms", 500) in {0, 200, 500, 1000}
        assert type(t.get("reverse", False)) is bool
    deadline = plan["deadline_epoch_ms"]
    if deadline <= now:
        return []
    lease = min(deadline, now + LEASE_MS)
    return [dict(t, expires_epoch_ms=lease) for t in tasks if t["id"] not in completed][:MAX_WINDOW]

def main():
    plan = json.loads(PLAN.read_text(encoding="utf-8"))
    completed = {p.stem for p in RESULTS.glob("*.txt") if p.is_file()}
    now = int(time.time() * 1000)
    pending = window(plan, completed, now)
    if not pending:
        # Expired harmless legacy task; no runnable task remains.
        data = {"id":"plan-finished-or-expired","action":"read_volume","expires_epoch_ms":0,"tasks":[]}
    else:
        # Older LAB.28 reads the top-level task; LAB.29 reads the array.
        data = dict(pending[0], tasks=pending)
    previous = json.loads(ACTIVE.read_text(encoding="utf-8")) if ACTIVE.exists() else {}
    if previous.get("id") == data["id"] and [x.get("id") for x in previous.get("tasks", [])] == [x["id"] for x in pending] and previous.get("expires_epoch_ms",0) > now+60000:
        print("Window unchanged.")
        return
    ACTIVE.write_text(json.dumps(data, ensure_ascii=False, indent=2)+"\n", encoding="utf-8")
    print("Completed:", len(set(t["id"] for t in plan["tasks"]) & completed), "Published:", len(pending))

if __name__ == "__main__":
    main()
