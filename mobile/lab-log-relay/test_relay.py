import hashlib
import tempfile
import unittest
from pathlib import Path
from relay import store
import sqlite3

class RelayTest(unittest.TestCase):
    def test_durable_and_idempotent(self):
        with tempfile.TemporaryDirectory() as tmp:
            db = Path(tmp)/"inbox.sqlite3"
            payload = b"BOOM_BATTERY_LOG_V1\nrows=10/10\n"
            digest = hashlib.sha256(payload).hexdigest()
            self.assertEqual(store(db,digest,payload), ("BOOM_STORED_V1 "+digest+"\n").encode())
            self.assertEqual(store(db,digest,payload), ("BOOM_STORED_V1 "+digest+"\n").encode())
            with sqlite3.connect(db) as c:
                self.assertEqual(c.execute("SELECT count(*) FROM batches").fetchone()[0],1)
                self.assertEqual(c.execute("SELECT payload FROM batches").fetchone()[0],payload)
            with self.assertRaises(ValueError):
                store(db,digest,b"conflicting")
if __name__ == "__main__":
    unittest.main()
