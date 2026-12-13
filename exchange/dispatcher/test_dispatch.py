import unittest
from dispatch import window, CHANNEL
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
    def test_limit(self):
        p={"format":"BOOM_TEST_PLAN_V1","channel":CHANNEL,"deadline_epoch_ms":1000,
           "tasks":[{"id":"x","action":"volume_battery","target31":10}]}
        with self.assertRaises(AssertionError):
            window(p,set(),100)
if __name__=="__main__":
    unittest.main()
