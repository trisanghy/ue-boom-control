import unittest
from dispatch import window, CHANNEL, batch_summary, step_name
class TestWindow(unittest.TestCase):
    def test_roll(self):
        p={"format":"BOOM_TEST_PLAN_V1","channel":CHANNEL,"deadline_epoch_ms":10000000,
           "tasks":[{"id":str(i),"action":"read_volume"} for i in range(100)]}
        a=window(p,set(),100)
        self.assertEqual(len(a),32)
        self.assertEqual(a[0]["id"],"0")
        b=window(p,{str(i) for i in range(31)},200)
        self.assertEqual(len(b),32)
        self.assertEqual(b[0]["id"],"31")
        self.assertEqual(b[-1]["id"],"62")
        self.assertEqual(window(p,{str(i) for i in range(100)},300),[])
        self.assertEqual(window(p,set(),10000000),[])
    def test_batch_summary(self):
        p={"created_epoch_ms":100,"deadline_epoch_ms":200,"tasks":[{"id":"a","action":"read_volume"},{"id":"b","action":"probe_suite"},{"id":"c","action":"battery_pair"}]}
        b=batch_summary(p,{"a":"status=ok\nduration_ms=1234","b":"status=suite_finished\nHoàn tất: 9/10 thành công","other":"status=ok"})
        self.assertEqual((b["total"],b["done"],b["ok"],b["failed"]),(3,2,1,1))
        self.assertEqual([s["status"] for s in b["steps"]],["ok","failed","waiting"])
        self.assertEqual(b["steps"][0]["duration_ms"],1234)
        self.assertIsNone(b["steps"][1]["duration_ms"])
        self.assertIsNone(b["finished_epoch_ms"])
    def test_function_actions(self):
        actions = ["read_identity", "read_firmware", "read_hardware", "sound_test", "announce_battery"]
        tasks = [{"id": str(i), "action": action} for i, action in enumerate(actions)]
        tasks += [{"id": media, "action": "media_test", "media": media} for media in ("play", "pause", "next", "previous")]
        plan = {"format": "BOOM_TEST_PLAN_V1", "channel": CHANNEL, "deadline_epoch_ms": 1000, "tasks": tasks}
        self.assertEqual(len(window(plan, set(), 100)), 9)
        self.assertEqual(step_name(tasks[-1]), "Bài trước")
        tasks[-1]["media"] = "arbitrary"
        with self.assertRaises(AssertionError):
            window(plan, set(), 100)
    def test_limit(self):
        p={"format":"BOOM_TEST_PLAN_V1","channel":CHANNEL,"deadline_epoch_ms":1000,
           "tasks":[{"id":"x","action":"volume_battery","target31":10}]}
        with self.assertRaises(AssertionError):
            window(p,set(),100)
if __name__=="__main__":
    unittest.main()
