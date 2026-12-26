#!/usr/bin/env python3
"""pacing.py <run dir>...: first pass of each run, 40 s window: slow frames (DXVK perf.csv, D3D11/9 only), missed
driver wakeups (kbase wait-stats, CSF only) and gaps between frames the compositor drew (XTiming)."""
import glob, re, statistics as S, sys

print("run | frames p50 p99 p99.9 max ms | 18-30 ms frames/s | 20 ms waits/s | drawn/s | median of per-second max gap ms | seconds with gap >17.5 / >25 ms | probe")
for d in sys.argv[1:]:
    d = d.rstrip("/")
    p = sorted(glob.glob(d + "/*/01*"))[0]
    raw = list(open(d + "/logcat-host.txt", errors="replace"))
    pid = next(l.split()[2] for l in raw if "sw timing" in l)
    w = [int(re.search(r"slices=(\d+)", l)[1]) for l in raw if "wait-stats" in l and l.split()[2] == pid][5:50]
    x = [l for l in open(p + "/session/xserver.log", errors="replace") if " XT " in l and "gl n=" in l][12:52]
    gap = [float(re.search(r"gap=[\d.]+/([\d.]+)", l)[1]) for l in x]
    drawn = [int(re.search(r"gl n=(\d+)", l)[1]) * 1000 / int(re.search(r"XT (\d+)ms", l)[1]) for l in x]
    probe = [l.split("readback ")[1].strip() for l in raw if "sw readback" in l]
    frames, slow = "-", "-"
    try:
        f = [tuple(map(int, l.split(",")[1:3])) for l in open(p + "/perf.csv") if l.startswith("F,")]
    except FileNotFoundError:
        f = []
    if f:
        ms = sorted(v / 1000 for t, v in f if 15e6 <= t - f[0][0] < 55e6)
        q = lambda k: ms[int(len(ms) * k)]
        frames = f"{q(.5):.2f} {q(.99):.2f} {q(.999):.1f} {ms[-1]:.1f}"
        slow = f"{sum(18 <= v < 30 for v in ms) / 40:.2f}"
    print(d.split("/")[-1], frames, slow, f"{sum(w) / len(w):.2f}" if w else "-", f"{S.mean(drawn):.1f}", f"{S.median(gap):.1f}",
          f"{sum(g > 17.5 for g in gap)} / {sum(g > 25 for g in gap)}", "; ".join(probe) or "none", sep=" | ")
