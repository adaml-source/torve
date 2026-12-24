"""Challenge a real retained receipt. Run with a path to the sanitized JSON as the only argument."""
import copy
import json
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import android_build_receipt as receipt


class ReceiptTests(unittest.TestCase):
    def setUp(self):
        self.actual = json.loads(path.read_text(encoding="utf-8"))
        self.expected = copy.deepcopy(self.actual)

    def test_control(self):
        receipt.verify(self.actual, self.expected)
        self.assertTrue(self.actual["dependencies"]["nodes"])
        self.assertTrue(self.actual["dependencies"]["edges"])
        self.assertTrue(self.actual["native_inputs"])
        self.assertTrue(self.actual["packaged_native"])
        self.assertNotIn("://", json.dumps(self.actual))

    def test_dependency_changed(self):
        self.expected["dependencies"]["nodes"][0]["coordinate"] += "-changed"
        with self.assertRaises(ValueError):
            receipt.verify(self.actual, self.expected)

    def test_graph_missing_from_both(self):
        self.expected.pop("dependencies")
        with self.assertRaises(ValueError):
            receipt.verify(self.expected, self.expected)

    def test_native_changed(self):
        del self.expected["native_inputs"][next(iter(self.expected["native_inputs"]))]
        with self.assertRaises(ValueError):
            receipt.verify(self.actual, self.expected)

    def test_wrong_variant(self):
        self.expected["variant"] = "other"
        with self.assertRaises(ValueError):
            receipt.verify(self.actual, self.expected)

    def test_changed_artifact(self):
        self.expected["artifact"]["sha256"] = "0"*64
        with self.assertRaises(ValueError):
            receipt.verify(self.actual, self.expected)


if __name__ == "__main__":
    path = Path(sys.argv.pop(1))
    unittest.main()
