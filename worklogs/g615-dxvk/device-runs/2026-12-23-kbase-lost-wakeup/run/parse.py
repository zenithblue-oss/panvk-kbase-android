#!/usr/bin/env -S python3 -I
"""parse.py <dir>... : one row per pass of every results.json below each dir. Times in ms, mean over the measured window."""
import csv, glob, json, os, re, sys

def mean(v):
    v = [x for x in v if x is not None]
    return sum(v) / len(v) if v else None

def lines(path, pat):
    try:
        with open(path, errors="replace") as f: return [l for l in f if pat in l]
    except OSError: return []

def col(ls, pat):
    m = [re.search(pat, l) for l in ls]
    return mean([float(x.group(1)) for x in m if x])

def row(run, p, win):
    d = os.path.join(run, p["dir"]); w, n = win["warmupSec"], win["measureSec"]
    # The logs have one line per second from the first present: skip the warm-up, keep the window.
    cut = lambda ls: ls[w:w + n]
    pid = (re.search(r"fps-(\d+)", p.get("fpsLog", "")) or [None, None])[1]
    host = os.path.join(os.path.dirname(run.rstrip("/")), "logcat-host.txt")
    sw = []
    for f in (host, d + "/session/logcat.txt", d + "/session/mesa-panvk.txt"):
        sw = [l for l in lines(f, "sw timing") if pid is None or re.search(r"\s%s\s" % pid, l)]
        if sw: break
    sw = cut(sw)
    xt = cut([l for l in lines(d + "/session/xserver.log", "XT ") if not re.search(r"shm n=0 ", l)])
    busy = [100 * float(m.group(2)) / float(m.group(1)) for m in (re.search(r"XT (\d+)ms.*?busy_ms=([\d.]+)", l) for l in xt) if m]
    r = {"scene": p["dir"], "ok": p.get("status"), "fps": p.get("fps"), "low1": (p.get("dxvkFps") or {}).get("low1Fps")}
    r["gpu%"] = (p.get("dxvkFps") or {}).get("gpuLoadAvg")
    if r["gpu%"] is None: r["gpu%"] = gpu_samples(run, d, w, n)
    for k in ("queue", "fence", "pace", "slot", "copy", "put", "reply", "acquire"): r[k] = col(sw, k + r"=([\d.]+)")
    r["x_busy%"] = mean(busy)
    r["x_copy"] = col(xt, r"shm n=\d+ .*?copy=([\d.]+)")
    r["upload"] = col(xt, r"upload\(\d+\)=([\d.]+)")
    r["drawn"] = (p.get("compositor") or {}).get("drawnFps")
    r["cores"] = cores(d, w, n)
    r["cpu_ms/f"] = 1000 * r["cores"] / r["fps"] if r["cores"] and r["fps"] else None
    r["n"] = "%d/%d" % (len(sw), len(xt))
    return r

def window(d, w, n):
    """Wall-clock window (s) from the driver fps log header."""
    for f in glob.glob(d + "/panvk-fps-*.log"):
        m = re.search(r"first_present_unix_ms=(\d+)", open(f, errors="replace").readline())
        if m: t = int(m.group(1)) / 1000; return t + w, t + w + n
    return None

def gpu_samples(run, d, w, n):
    """D3D12 has no DXVK stats: PANVK_GPU_STATS polled by run.sh, only samples written inside the window."""
    win = window(d, w, n)
    f = os.path.join(os.path.dirname(run.rstrip("/")), "samples.txt")
    ms = [re.search(r"gpu=(\d+) load=(\d+)", l) for l in lines(f, "load=")]
    return mean([float(m.group(2)) for m in ms if m and win and win[0] <= int(m.group(1)) <= win[1]])

def cores(d, w, n):
    win = window(d, w, n)
    try: rows = list(csv.DictReader(open(d + "/perf-sys.csv")))
    except OSError: return None
    return mean([float(r["game_cpu_cores"]) for r in rows if win and r["game_cpu_cores"] and win[0] <= int(r["epoch_ms"]) / 1000 <= win[1]])

def fmt(v): return "-" if v is None else v if isinstance(v, str) else "%.2f" % v if abs(v) < 20 else "%.0f" % v

for a in sys.argv[1:]:
    for res in sorted(glob.glob(a + "/results.json") + glob.glob(a + "/*/results.json")):
        j = json.load(open(res)); run = os.path.dirname(os.path.abspath(res))
        print("\n%s  %s  %s" % (os.path.basename(os.path.dirname(run)) + "/" + os.path.basename(run), j["device"].get("model", ""), j.get("driverInfo")))
        rs = [row(run, p, j["window"]) for p in j["passes"]]
        if not rs: print("no passes"); continue
        t = [list(rs[0])] + [[fmt(v) for v in r.values()] for r in rs]
        ws = [max(len(x[i]) for x in t) for i in range(len(t[0]))]
        for x in t: print("  ".join(c.ljust(k) if i == 0 else c.rjust(k) for i, (c, k) in enumerate(zip(x, ws))))
