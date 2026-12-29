#!/usr/bin/env python3
"""Tests for patch_msi.py's version-block text handling. Run: python3 -m unittest tools/winpkg/test_patch_msi.py"""
import os, sys, unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import patch_msi as pm  # noqa: E402


def as_ansi(s):
    """UTF-8 bytes of s read back as Windows-1252, the way jpackage on Windows reads its arg file."""
    return "".join(bytes([b]).decode("cp1252", errors="replace") if b not in (0x81, 0x8D, 0x8F, 0x90, 0x9D)
                   else chr(b) for b in s.encode("utf-8"))


def leaf(key, text, nul=True):
    return {"key": key, "type": 1, "value": (text + ("\0" if nul else "")).encode("utf-16-le"),
            "kids": [], "term": False, "aligned": True}


def node(key, kids, wtype=1):
    return {"key": key, "type": wtype, "value": b"", "kids": kids, "term": False, "aligned": False}


def block(copyright_text, version="0.1.21"):
    table = node("040904B0", [leaf("CompanyName", "Lu Labs"), leaf("FileVersion", version),
                              leaf("LegalCopyright", copyright_text), leaf("ProductVersion", version)])
    return node("VS_VERSION_INFO", [node("StringFileInfo", [table])], wtype=0)


def strings(blob):
    root, _ = pm._ver_parse(blob, 0)
    table = root["kids"][0]["kids"][0]
    return {k["key"]: k["value"].decode("utf-16-le").rstrip("\0") for k in table["kids"]}


class FixMojibake(unittest.TestCase):
    def test_copyright_sign(self):
        self.assertEqual(as_ansi("© 2026 Lu Labs"), "\u00c2\u00a9 2026 Lu Labs")
        self.assertEqual(pm.fix_mojibake("\u00c2\u00a9 2026 Lu Labs"), "\u00a9 2026 Lu Labs")

    def test_cjk_round_trip(self):
        self.assertEqual(pm.fix_mojibake(as_ansi("資料存放位置")), "資料存放位置")

    def test_correct_text_unchanged(self):
        for s in ("© 2026 Lu Labs", "Lu Labs", "0.1.21", "資料", "Café", ""):
            self.assertEqual(pm.fix_mojibake(s), s)

    def test_idempotent(self):
        once = pm.fix_mojibake(as_ansi("© 2026 Lu Labs"))
        self.assertEqual(pm.fix_mojibake(once), once)


class VersionBlock(unittest.TestCase):
    def test_round_trip_unchanged(self):
        blob = pm._ver_build(block("\u00a9 2026 Lu Labs"))
        root, end = pm._ver_parse(blob, 0)
        self.assertEqual(pm._ver_build(root), blob[:end])

    def test_repair_and_version(self):
        blob = pm._ver_build(block("\u00c2\u00a9 2026 Lu Labs"))
        root, _ = pm._ver_parse(blob, 0)
        hits, fixed = [], []
        pm._ver_strings(root, "0.1.21", "1.0.0", hits)
        pm._ver_fix_text(root, fixed)
        self.assertEqual(sorted(hits), ["FileVersion", "ProductVersion"])
        self.assertEqual(fixed, ["LegalCopyright"])
        out = strings(pm._ver_build(root))
        self.assertEqual(out["LegalCopyright"], "\u00a9 2026 Lu Labs")
        self.assertEqual(out["LegalCopyright"].encode("utf-16-le")[:4], b"\xa9\x00 \x00")
        self.assertEqual(out["FileVersion"], "1.0.0")
        self.assertEqual(out["CompanyName"], "Lu Labs")

    def test_clean_block_left_alone(self):
        blob = pm._ver_build(block("\u00a9 2026 Lu Labs"))
        root, _ = pm._ver_parse(blob, 0)
        fixed = []
        pm._ver_fix_text(root, fixed)
        self.assertEqual(fixed, [])
        self.assertEqual(pm._ver_build(root), blob)


if __name__ == "__main__":
    unittest.main()
