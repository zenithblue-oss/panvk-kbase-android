#!/usr/bin/env python3
"""trace.py <run dir>...: verdict over the PANVK_KBASE_WAIT_TRACE lines, warm-up included. Criteria fixed before the first run:
proven  >= 95 % of the full slices with the seqno reached are stolen, or late with a read in the 1 ms before the wait, and
        there are >= 50 of them
refuted >= 50 % are silent or before (no notification left for the waiter, or none came)
else    mixed. "busy" slices are real GPU time and do not count."""
import collections, re, sys
for d in sys.argv[1:]:
    L = [l for l in open(d + "/logcat-host.txt", errors="replace") if "wait-trace" in l]
    c, near, after, sec = collections.Counter(), 0, [], collections.Counter()
    for l in L:
        m = re.search(r"wait-trace (\w+) tid=(\d+) slept=([\d.]+) .*reads=(\d+) last_read=(\S+) hit=(\S+) by=(\d+) prev_read=(\S+)", l)
        if m:
            c[m[1]] += 1
            if m[1] == "stolen": after.append(float(m[3]) - float(m[6]))
            if m[1] == "late" and float(m[8]) >= -1: near += 1
        m = re.search(r"1s (.*)", l)
        if m:
            sec["seconds"] += 1
            for k, v in re.findall(r"(\w+)=(\d+)", m[1]): sec[k] += int(v)
    n = sum(v for k, v in c.items() if k != "busy")
    good, badn = c["stolen"] + near, c["silent"] + c["before"]
    v = "too few slices" if n < 50 else "PROVEN" if good >= .95 * n else "REFUTED" if badn >= .5 * n else "MIXED"
    after.sort()
    print(d.split("/")[-1], dict(c), f"late with a read just before={near}", "per second:", {k: round(x / max(sec["seconds"], 1), 2) for k, x in sec.items()},
          f"median ms slept after the stolen notification={after[len(after) // 2] if after else '-'}", v, sep="\n  ")
