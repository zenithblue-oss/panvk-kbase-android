#!/usr/bin/env python3
"""Self-check of verify_zip.py on made-up zips. Run: python3 tests/panprobe/test_verify_zip.py"""
import hashlib
import json
import tempfile
import unittest
import zipfile
from pathlib import Path

import verify_zip

SHA = "ab" * 32


def verify(mode="full", edit=lambda results: results, args=(), empty_log=None, log_sha=hashlib.sha256(b"x").hexdigest(), cut=None,
           matches_pin=True, driver_version="26.3.0-devel (pinned)"):
    results = edit([{"name": t, "status": "PASS", "log": f"{t}.log"} for t in verify_zip.suite_tests()])
    item = {"pass": True, "items": [{"name": "x", "tested_by": []}]}
    doc = {"mode": mode, "results": results}
    files = {
        "vulkan-info.json": {"compliance": {k: item for k in verify_zip.CHECKERS}},
        "run/compliance.json": item,
        "run/summary.json": doc,
        "manifest.json": {**doc, "driver": {"driverVersion": driver_version}, "files": [{"path": "driver-load.json"}, {"path": "run/compliance-dxvk_reqs.log", "sha256": log_sha}]},
        "driver-load.json": {"source": "bundled-rc5", "soSha256": SHA, "buildId": "cd" * 20, "kbaseUapi": "JM 11.38",
                             "driverInfo": "Mesa 27.0.0-devel (git-0123456789)", "loadSuccess": True, "loadError": None, "bundledRelease": {"matchesPin": matches_pin}},
    }
    with tempfile.TemporaryDirectory() as d:
        path = Path(d) / "panprobe-test.zip"
        with zipfile.ZipFile(path, "w") as zf:
            for name, content in files.items():
                zf.writestr(name, json.dumps(content))
            for test in verify_zip.CHECKERS.values():
                zf.writestr(f"run/compliance-{test}.log", "x")
            for log in {r["log"] for r in results}:
                zf.writestr(f"run/{log}", "" if log == empty_log else "x")
        path.write_bytes(path.read_bytes()[:cut])
        return verify_zip.main(["verify_zip.py", str(path), *args])


def with_status(status):
    return lambda results: [{**results[0], "status": status}] + results[1:]


class VerifyZip(unittest.TestCase):
    def test_suite_list_is_read_from_the_app(self):
        suite = verify_zip.suite_tests()
        self.assertEqual((suite[0], suite[-1]), ("gpu_prerast_slice", "wait_latency"))
        self.assertNotIn("sparse_kbase", suite)

    def test_good(self):
        self.assertEqual(verify("full"), 0)
        self.assertEqual(verify("quick"), 0)
        self.assertEqual(verify(edit=with_status("SKIP")), 0)
        self.assertEqual(verify(edit=lambda r: r[:36], args=["--expect", "36"]), 0)

    def test_bad_results(self):
        self.assertEqual(verify(edit=lambda r: r[:-1]), 1)
        self.assertEqual(verify(edit=lambda r: r + r[:1]), 1)
        self.assertEqual(verify(edit=lambda r: r[:-1] + r[:1]), 1)
        self.assertEqual(verify(edit=lambda r: r[:36], args=["--expect", "37"]), 1)
        self.assertEqual(verify(empty_log="wait_latency.log"), 1)
        for status in ("FAIL", "CRASH", "TIMEOUT", "IDLE"):
            self.assertEqual(verify(edit=with_status(status)), 1)

    def test_broken_zip(self):
        self.assertEqual(verify(log_sha="00" * 32), 1)
        self.assertEqual(verify(cut=1000), 1)

    def test_unpinned_driver_is_named_by_its_driver_info(self):
        self.assertEqual(verify(matches_pin=False), 1)
        self.assertEqual(verify(matches_pin=False, driver_version="27.0.0-devel (git-0123456789)"), 0)

    def test_driver_pin(self):
        for good in (SHA, SHA[:12].upper(), "cdcd", "27.0.0-devel", "git-0123456789"):
            self.assertEqual(verify(args=["--driver", good]), 0)
        for bad in ("ff" * 32, "26.3.0"):
            self.assertEqual(verify(args=["--driver", bad]), 1)
        with self.assertRaises(SystemExit):
            verify(args=["--driver", ""])


if __name__ == "__main__":
    unittest.main(buffer=True)
