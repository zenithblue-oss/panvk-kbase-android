#!/usr/bin/env -S python3 -I
"""copyshare.py <game loop run dir>...: CPU copy time per game frame and as a share of the frame time.
Needs PANPLAY_XTIMING=1 and MESA_VK_X11_SW_TIMING=1. mesa = GPU memory to shared memory in the game process, xserver = shared
memory to the window's buffer, upload = window buffer to a GL texture (once per drawn frame, spread over the game's frames).
The three run in different threads: the share is CPU work the zero-copy path removes, not the fps it would win."""
import glob, json, os, re, sys

def lines(path, pat):
    try:
        with open(path, errors="replace") as f: return [l for l in f if pat in l]
    except OSError: return []

def share(sw, xt):
    """Per-frame ms (mesa, xserver, upload) and fps from the one-second log lines; means weighted by the count per line."""
    a = [(float(m[1]), float(m[2])) for m in (re.search(r"timing \S+: ([\d.]+) fps.* copy=([\d.]+)/", l) for l in sw) if m]
    b = [(int(m[1]), int(m[2]), float(m[3])) for m in (re.search(r"XT (\d+)ms.*shm n=(\d+) .*?copy=([\d.]+)/", l) for l in xt) if m]
    u = [(int(m[1]), float(m[2])) for m in (re.search(r"upload\((\d+)\)=([\d.]+)/", l) for l in xt) if m]
    shm = sum(n for _, n, _ in b)
    if not a or not shm: return None
    fps = shm * 1000 / sum(t for t, _, _ in b)
    return fps, sum(f * c for f, c in a) / sum(f for f, _ in a), sum(n * c for _, n, c in b) / shm, sum(n * c for n, c in u) / shm

def main(runs):
    for run in runs:
        with open(run + "/results.json") as f: j = json.load(f)
        w, n = j["window"]["warmupSec"], j["window"]["measureSec"]
        host = os.path.join(os.path.dirname(os.path.abspath(run)), "logcat-host.txt")
        for p in j["passes"]:
            d = os.path.join(run, p["dir"])
            pid = (re.search(r"fps-(\d+)", p.get("fpsLog") or "") or [None, None])[1]
            for f in (host, d + "/session/logcat.txt", d + "/session/mesa-panvk.txt"):
                sw = [l for l in lines(f, "sw timing") if pid is None or re.search(r"\s%s\s" % pid, l)]
                if sw: break
            # One line per second from the first frame. A loading screen that presents nothing shifts this a little.
            xt = [l for l in lines(d + "/session/xserver.log", "XT ") if not re.search(r"shm n=0 ", l)]
            r = share(sw[w:w + n], xt[w:w + n])
            if not r: print("%s: no timing lines in the window (%d Mesa, %d X server in total)" % (p["dir"], len(sw), len(xt))); continue
            fps, m, x, u = r
            print("%s: %.1f fps (PanPlay says %s), frame %.2f ms | copies per frame: mesa %.2f + xserver %.2f + upload %.2f = %.2f ms = %.1f %% of the frame"
                  % (p["dir"], fps, p.get("fps"), 1000 / fps, m, x, u, m + x + u, (m + x + u) * fps / 10))

def test():
    sw = ["I MESA : wsi/x11 sw timing 1280x705: 100.0 fps queue=1.00/2.00 copy=2.00/3.00 put=0.1/0.2"]
    xt = ["1 XT 1000ms req=9 busy_ms=1 top x | shm n=100 lock=0.03/0.85 copy=0.50/0.69 | gl n=50 draw=7.0/9.0 lock=0/0 upload(50)=1.00/2.00 wake=1/2"]
    assert share(sw, xt) == (100.0, 2.0, 0.5, 0.5) and share([], xt) is None
    print("ok")

if len(sys.argv) < 2: sys.exit(__doc__)
test() if sys.argv[1] == "--test" else main(sys.argv[1:])
