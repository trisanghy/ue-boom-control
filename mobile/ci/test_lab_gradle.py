import unittest
from lab_gradle import run, resolution_failure


class RetryPolicyTest(unittest.TestCase):
    def scenario(self, results):
        calls = []
        def fake(offline, route, force=False):
            calls.append((offline, route, force))
            return results.pop(0)
        return calls, lambda: run(fake, lambda _: None)

    def test_cached_build_never_calls_network(self):
        calls, go = self.scenario([(0, "")])
        self.assertFalse(go())
        self.assertEqual(calls, [(True, 0, False)])

    def test_repair_alternate_then_verify_offline(self):
        fail = (1, "Could not find org.jetbrains:annotations:13.0")
        calls, go = self.scenario([fail, fail, fail, (0, ""), (0, "")])
        self.assertTrue(go())
        self.assertEqual(calls, [(True, 0, False), (False, 0, False),
            (False, 1, False), (False, 2, False), (True, 0, True)])

    def test_compiler_failure_not_retried(self):
        calls, go = self.scenario([(1, "e: MainActivity.kt Unresolved reference")])
        with self.assertRaises(RuntimeError):
            go()
        self.assertEqual(len(calls), 1)

    def test_failed_offline_verification_cannot_publish(self):
        fail = (1, "Could not resolve classpath")
        calls, go = self.scenario([fail, (0, ""), fail])
        with self.assertRaises(RuntimeError):
            go()
        self.assertEqual(len(calls), 3)

    def test_test_failure_not_retried(self):
        self.assertFalse(resolution_failure("Could not find resource\nThere were failing tests"))

    def test_all_routes_fail(self):
        fail = (1, "Could not resolve classpath")
        calls, go = self.scenario([fail] * 4)
        with self.assertRaises(RuntimeError):
            go()
        self.assertEqual(len(calls), 4)


if __name__ == "__main__":
    unittest.main()
