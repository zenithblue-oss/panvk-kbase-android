#!/usr/bin/env python3
"""Check a PanProbe share/upload zip (stdlib only). Exit 1 on any failure.

usage: verify_zip.py <panprobe-*.zip> [--expect N] [--driver ID]
  Default: the results must be exactly the tests in the app's testCases list (MainActivity.kt).
  --expect N   check only the number of results: older zips, single tests, or a full game loop
               (it leaves out wait_latency)
  --driver ID  the driver must match: start of its .so SHA-256 or build ID, or text in driverInfo
"""
import hashlib
import json
import re
import sys
import zipfile
import zlib
from pathlib import Path

APP = Path(__file__).resolve().parents[2] / "apps/panvk-test/app/src/main/java/dev/zenithblue/panvktest/MainActivity.kt"
CHECKERS = {"dxvk": "dxvk_reqs", "bachata_s4": "bachata_reqs", "vkd3d": "vkd3d_reqs"}
OK_STATUSES = {"PASS", "SKIP"}  # SKIP: the driver does not advertise what the test needs


def suite_tests():
    """Test names from the app source, in run order."""
    src = APP.read_text()
    consts = dict(re.findall(r'const val (\w+) = "(\w+)"', src))
    block = re.search(r"val testCases = listOf\(\n(.*?)\n    \)\n", src, re.S).group(1)
    return [lit or consts[const] for lit, const in re.findall(r'^\s*TestCase\((?:"(\w+)"|(\w+))', block, re.M)]


def main(argv):
    if len(argv) < 2:
        sys.exit(__doc__)
    try:
        return verify(argv)
    except (zipfile.BadZipFile, zlib.error, EOFError, NotImplementedError, json.JSONDecodeError, UnicodeDecodeError) as e:
        return report([f"broken zip: {e}"])


def verify(argv):
    expect = int(argv[argv.index("--expect") + 1]) if "--expect" in argv else None
    driver = argv[argv.index("--driver") + 1] if "--driver" in argv else None
    if driver == "":
        sys.exit("--driver is empty")
    zf = zipfile.ZipFile(argv[1])
    names = set(zf.namelist())
    errs = []

    def check(cond, msg):
        if not cond:
            errs.append(msg)
        return cond

    def size(path):
        return zf.getinfo(path).file_size if path in names else 0

    def load(path):
        return json.loads(zf.read(path)) if check(path in names, f"missing {path}") else {}

    # 1. vulkan-info.json compliance: pass + items + tested_by per item.
    comp = load("vulkan-info.json").get("compliance", {})
    for key in CHECKERS:
        rep = comp.get(key)
        if not check(isinstance(rep, dict), f"vulkan-info.json: compliance.{key} missing"):
            continue
        check(isinstance(rep.get("pass"), bool), f"compliance.{key}.pass not bool")
        items = rep.get("items") or []
        check(len(items) > 0, f"compliance.{key}: no items")
        bad = [i.get("name") for i in items if not isinstance(i.get("tested_by"), list)]
        check(not bad, f"compliance.{key}: {len(bad)} items without tested_by (first {bad[:3]})")
        print(f"compliance.{key}: pass={rep.get('pass')} items={len(items)} "
              f"gpu_tested={sum(1 for i in items if i.get('tested_by'))}")

    # 2. Run folder: compliance.json + one checker log each.
    runs = sorted({n.split("/")[0] for n in names if n.count("/") == 1 and n.endswith("/summary.json")})
    if not check(len(runs) == 1, f"expected one run folder, got {runs}"):
        return report(errs)
    run = runs[0]
    check(size(f"{run}/compliance.json") > 0, f"{run}/compliance.json missing/empty")
    for test in CHECKERS.values():
        check(size(f"{run}/compliance-{test}.log") > 0, f"{run}/compliance-{test}.log missing/empty")

    # 3. summary.json and manifest.json results: one entry per suite test, status, existing non-empty log.
    summary = load(f"{run}/summary.json")
    manifest = load("manifest.json")
    for label, doc in (("summary.json", summary), ("manifest.json", manifest)):
        res = doc.get("results") or []
        seen = [r.get("name") for r in res]
        if expect is not None:
            check(len(res) == expect, f"{label}: {len(res)} results, expected {expect}")
        else:
            suite = suite_tests()
            missing, unknown = [t for t in suite if t not in seen], [t for t in seen if t not in suite]
            check(not missing, f"{label}: missing tests {missing}")
            check(not unknown, f"{label}: tests not in the app's list {unknown}")
        check(len(set(seen)) == len(seen), f"{label}: duplicate test names")
        for r in res:
            n, st, log = r.get("name"), r.get("status"), r.get("log")
            check(bool(n), f"{label}: result without name")
            check(st in OK_STATUSES, f"{label}: {n} status {st!r}")
            if check(bool(log), f"{label}: {n} has no log"):
                check(size(f"{run}/{log}") > 0, f"{label}: {n} log {run}/{log} missing/empty")
    check([r.get("name") for r in summary.get("results", [])] == [r.get("name") for r in manifest.get("results", [])],
          "summary.json and manifest.json result lists differ")

    # 4. driver-load.json: driver identity + load result, listed in the manifest.
    dl = load("driver-load.json")
    check(dl.get("source") in {"bundled", "bundled-rc4", "bundled-rc5", "imported", "downloaded", "system"}, f"driver-load.json: source {dl.get('source')!r}")
    sha = dl.get("soSha256")
    check(isinstance(sha, str) and len(sha) == 64, "driver-load.json: soSha256 missing/not 64 hex")
    check(isinstance(dl.get("loadSuccess"), bool), "driver-load.json: loadSuccess not bool")
    check("loadError" in dl and "driverInfo" in dl and "buildId" in dl and "kbaseUapi" in dl,
          "driver-load.json: missing loadError/driverInfo/buildId/kbaseUapi")
    if dl.get("loadSuccess") is False:
        check(bool(dl.get("loadError")), "driver-load.json: load failed but no loadError")
    check("driver-load.json" in {f.get("path") for f in manifest.get("files", [])}, "manifest.json: driver-load.json not listed")
    for f in manifest.get("files", []):
        path = f.get("path")
        if check(path in names, f"manifest.json: {path} not in the zip") and "sha256" in f:
            check(hashlib.sha256(zf.read(path)).hexdigest() == f["sha256"], f"{path}: SHA-256 differs from manifest.json")
    # Zips of older app versions have no matchesPin and can name the pinned release here instead of the real driver.
    if (dl.get("bundledRelease") or {}).get("matchesPin") is False:
        named = manifest.get("driver", {}).get("driverVersion")
        check(named == str(dl.get("driverInfo")).removeprefix("Mesa "), f"manifest.json: driverVersion {named!r} is not driverInfo {dl.get('driverInfo')!r}")
    if driver:
        check(any(str(dl.get(k)).startswith(driver.lower()) for k in ("soSha256", "buildId")) or driver in str(dl.get("driverInfo")),
              f"driver-load.json: driver is not {driver}")
    print(f"driver-load: {dl.get('driverInfo')} source={dl.get('source')} loaded={dl.get('loadSuccess')} sha={str(sha)[:12]} "
          f"buildId={str(dl.get('buildId'))[:12]} kbase={dl.get('kbaseUapi')}")

    counts = {}
    for r in summary.get("results", []):
        counts[r.get("status")] = counts.get(r.get("status"), 0) + 1
    # Added later: zips of older app versions have no mode, and those were all full runs.
    mode = summary.get("mode", "full")
    check(mode in {"quick", "full"}, f"summary.json: mode {mode!r}")
    check(manifest.get("mode", "full") == mode, "summary.json and manifest.json mode differ")
    unreliable = {r["name"]: r["unreliable"] for r in summary.get("results", []) if r.get("unreliable")}
    print(f"run {run}: mode={mode} {len(summary.get('results', []))} tests {counts} unreliable={unreliable}")
    return report(errs)


def report(errs):
    for e in errs:
        print("FAIL", e)
    print("verify_zip:", "FAIL" if errs else "OK")
    return 1 if errs else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
