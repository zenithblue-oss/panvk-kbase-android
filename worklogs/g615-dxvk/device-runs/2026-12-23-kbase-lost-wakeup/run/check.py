#!/usr/bin/env python3
"""check.py <run dir> <out dir>: every pass used the .so its env set names (PanPlay falls back to the bundled driver silently)."""
import glob, hashlib, json, sys
bad = 0
for f in glob.glob(sys.argv[1] + "/*/results.json"):
    j = json.load(open(f)); top = j["driver"].get("sha256")
    for p in j["passes"]:
        name = p["envSet"].split("-")[0]
        want = hashlib.sha256(open(f"{sys.argv[2]}/{name}.so", "rb").read()).hexdigest()
        got = p.get("driver", {}).get("sha256", top)
        bad |= got != want
        print("driver", p["dir"], p.get("status"), "ok" if got == want else f"WRONG DRIVER {got}")
sys.exit(bad or 0)
