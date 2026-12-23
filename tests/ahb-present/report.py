#!/usr/bin/env -S python3 -I
"""report.py <result dir>: one row per mode of a run.sh result. report.py --test: self-check.
Times in ms. The first 120 frames (pixel check) are left out. CPU times depend on the clock speed the phone picks."""
import csv, glob, os, re, sys

SKIP = 120
PATCH = [(255, 0, 0), (0, 255, 0), (0, 0, 255), (200, 90, 10)]

def pct(v, p): return sorted(v)[min(len(v) - 1, int(len(v) * p))] if v else None
def mean(v): return sum(v) / len(v) if v else None

def stats(rows):
    r = [{k: int(v) for k, v in x.items()} for x in rows][SKIP:]
    if len(r) < 100: return None
    n = len(r) - 1
    shown = [x["present"] for x in r if x["present"]]
    src = "present"
    if len(shown) < len(r) * 0.9: shown, src = [x["latch"] for x in r if x["latch"] > 0], "latch"
    gaps = [(b - a) / 1e6 for a, b in zip(shown, shown[1:])]
    mid = pct(gaps, .5)
    lat, disp = ([(x["present"] - x[k]) / 1e6 for x in r if x["present"]] for k in ("start", "applied"))
    return {
        "frames": len(r), "child_cpu": (r[-1]["child_cpu"] - r[0]["child_cpu"]) / n / 1e6,
        "app_cpu": (r[-1]["app_cpu"] - r[0]["app_cpu"]) / n / 1e6,
        "gpu_wait": mean([x["gpu_wait"] / 1e6 for x in r]), "copies": mean([(x["copy_child"] + x["copy_app"]) / 1e6 for x in r]),
        "fps": 1000 / mean(gaps) if gaps else None, "gap50": mid, "gap99": pct(gaps, .99),
        "late%": 100 * sum(g > 1.5 * mid for g in gaps) / len(gaps) if gaps else None,
        "start2disp": pct(lat, .5), "present2disp": pct(disp, .5), "present2disp99": pct(disp, .99), "early%": 100 * mean([x["pending"] for x in r]), "clock": src}

def screen(d, text):
    """Colours of the four patches in the screenshot, only when the window fills the screen."""
    try:
        from PIL import Image
        im = Image.open(d + "/screen.png").convert("RGB")
    except Exception as e: return "no (%s)" % type(e).__name__
    m = re.search(r"window (\d+)x(\d+)", text)
    if not m or im.size != (int(m[1]), int(m[2])): return "look at it"
    w, h = im.size
    got = [im.getpixel((w // 8 + i * w // 4, h * 13 // 16)) for i in range(4)]
    return "ok" if all(abs(a - b) <= 12 for g, p in zip(got, PATCH) for a, b in zip(g, p)) else "WRONG %s" % got

def fmt(v): return "-" if v is None else v if isinstance(v, str) else str(v) if isinstance(v, int) else "%.2f" % v

def main(root):
    table = []
    for f in sorted(glob.glob(root + "/*/*.csv")):
        d = os.path.dirname(f)
        with open(f) as h: s = stats(list(csv.DictReader(h)))
        with open(d + "/results.txt", errors="replace") as h: text = h.read()
        if not s: print(d, "too few frames"); continue
        try:
            with open(d + "/surfaceflinger.txt") as h: a, b, hz, sec = map(int, h.read().split())
            s["sf_cpu"] = (b - a) * 1000 / hz / (sec * s["fps"])
        except (OSError, ValueError, TypeError): s["sf_cpu"] = None
        s["all_cpu"] = s["child_cpu"] + s["app_cpu"] + s["sf_cpu"] if s["sf_cpu"] is not None else None
        s["pixels"] = "ok" if re.search(r"^PASS", text, re.M) else "FAIL"
        s["screen"] = screen(d, text)
        table.append({"run": os.path.basename(d), **s})
    if not table: sys.exit("no results")
    rows = [list(table[0])] + [[fmt(v) for v in t.values()] for t in table]
    ws = [max(len(r[i]) for r in rows) for i in range(len(rows[0]))]
    for r in rows: print("  ".join(c.rjust(w) for c, w in zip(r, ws)))
    print("start2disp: frame start to display. present2disp: ASurfaceTransaction_apply to display; it leaves out the copies and any GPU wait before it.")
    print("early%: frames handed over before the GPU was done (fence mode must be well above 0, else it proves nothing).")

def test():
    keys = "start sent recv applied latch present child_cpu app_cpu gpu_wait copy_child copy_app pending checked".split()
    P = 16_000_000
    rows = [dict.fromkeys(keys, "0") | {"start": str(i * P), "applied": str(i * P + 10_000_000), "present": str(i * P + 30_000_000 + (P if i == 300 else 0)),
            "child_cpu": str(i * 500_000), "app_cpu": str(i * 250_000), "copy_child": "1000000", "copy_app": "500000", "pending": str(i % 2)} for i in range(600)]
    s = stats(rows)
    assert s["frames"] == 480 and abs(s["child_cpu"] - .5) < 1e-9 and abs(s["app_cpu"] - .25) < 1e-9 and s["copies"] == 1.5
    assert abs(s["fps"] - 62.5) < 1e-6 and s["gap50"] == 16 and s["start2disp"] == 30 and s["present2disp"] == 20 and s["early%"] == 50 and s["clock"] == "present"
    assert abs(s["late%"] - 100 / 479) < 1e-9 and stats(rows[:200]) is None
    print("ok")

if len(sys.argv) != 2: sys.exit(__doc__)
test() if sys.argv[1] == "--test" else main(sys.argv[1])
