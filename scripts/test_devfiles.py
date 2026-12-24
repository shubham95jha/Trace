"""What the phone answered, read right: python -m unittest scripts/test_devfiles.py"""
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import devfiles  # noqa: E402


class Understand(unittest.TestCase):
    def test_a_file_even_an_empty_one(self):
        self.assertEqual("file", devfiles.understand(b"SQLite format 3\0...", b""))
        self.assertEqual("file", devfiles.understand(b"", b""))

    def test_missing_no_door_no_phone(self):
        self.assertEqual("missing", devfiles.understand(b"", b"Error while accessing provider:x\njava.io.FileNotFoundException: Not allowed"))
        self.assertEqual("no door", devfiles.understand(b"", b"[ERROR] Could not find provider: x"))
        self.assertEqual("no phone", devfiles.understand(b"", b"error: no devices/emulators found"))
        self.assertTrue(devfiles.understand(b"", b"java.lang.SecurityException: no").startswith("refused"))

    def test_an_error_printed_where_the_file_should_be_is_not_a_file(self):
        self.assertEqual("missing", devfiles.understand(b"Error while accessing provider:x\njava.io.FileNotFoundException", b""))


if __name__ == "__main__":
    unittest.main()
