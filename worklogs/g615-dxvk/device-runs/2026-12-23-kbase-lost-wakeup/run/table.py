#!/usr/bin/env python3
"""table.py <run dir>...: one line per pass, 40 s window: fps, 1% low (from perf.csv, DXVK only), p50/p99/max frame ms, drawn/s, full 20 ms slices/s,
CSF waits/s and their mean ms, median of the per-second max gap between drawn frames, seconds with a gap > 25 ms, fence, copy, new errors."""
import glob, re, statistics as S, sys
print("pass | fps 1%low | p50 p99 max ms | drawn | slices/s waits/s wait_ms | gap ms, s>25 | fence copy | errors")
for d in sys.argv[1:]:
    raw = [l for l in open(d + "/logcat-host.txt", errors="replace")]
    pids = list(dict.fromkeys(l.split()[2] for l in raw if "sw timing" in l))
    for p, pid in zip(sorted(glob.glob(d + "/*/[0-9][0-9]-*")), pids):
        m = [l for l in raw if l.split()[2:3] == [pid]]
        t = [l for l in m if "sw timing" in l][12:52]
        w = [tuple(map(float, re.search(r"waits=(\d+) full_20ms_slices=(\d+) avg_ms=([\d.]+)", l).groups())) for l in m if "wait-stats" in l][12:52]
        x = [l for l in open(p + "/session/xserver.log", errors="replace") if " XT " in l and "gl n=" in l][12:52]
        gap = [float(re.search(r"gap=[\d.]+/([\d.]+)", l)[1]) for l in x]
        drawn = S.mean(int(re.search(r"gl n=(\d+)", l)[1]) * 1000 / int(re.search(r"XT (\d+)ms", l)[1]) for l in x)
        fps = S.mean(float(re.search(r"([\d.]+) fps", l)[1]) for l in t)
        st = lambda k: S.mean(float(re.search(k + r"=([\d.]+)/", l)[1]) for l in t)
        low = fr = "-"
        try:
            f = [tuple(map(int, l.split(",")[1:3])) for l in open(p + "/perf.csv") if l.startswith("F,")]
            ms = sorted(v / 1000 for a, v in f if 15e6 <= a - f[0][0] < 55e6)
            n = max(1, len(ms) // 100); low = f"{1000 / S.mean(ms[-n:]):.0f}"
            fr = f"{ms[len(ms) // 2]:.2f} {ms[int(len(ms) * .99)]:.2f} {ms[-1]:.1f}"
        except FileNotFoundError: pass
        err = [l for l in m if re.search(r"kbase: .*(error|timeout|fault|OOM|lost)|DEVICE_LOST", l, re.I)]
        print(p.split("/")[-1], f"{fps:.0f} {low}", fr, f"{drawn:.1f}", f"{S.mean(a[1] for a in w):.2f} {S.mean(a[0] for a in w):.0f} {S.mean(a[2] for a in w):.2f}",
              f"{S.median(gap):.1f} {sum(g > 25 for g in gap)}", f"{st('fence'):.2f} {st('copy'):.2f}", len(err), sep=" | ")
