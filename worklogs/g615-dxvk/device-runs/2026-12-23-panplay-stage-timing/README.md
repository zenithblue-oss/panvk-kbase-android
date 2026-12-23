# PanPlay stage timing (2026-12-23): X6 Pro v11 and TB336FU v9

Where a PanPlay frame spends its time, with the installed APKs (on the X6 Pro a repacked A/B test build of 1.3.1; its built-in env block was not used) and only timing knobs added. Series 1 ran on both
devices with default driver behaviour. Series 2 ran on the X6 Pro only, with the swapchain readback mode forced.
Nothing was installed or changed on the devices, apart from three small files the scripts push and the run results.

## Builds

| | X6 Pro (`2311DRK48I`, v11) | TB336FU (v9) |
|---|---|---|
| driver id | `mesa-panvk-sp21-b5401628` | `mesa-panvk-26.3.0-devel-git-3d8cf514ed` (the id is old, the driver is Mesa 27) |
| driverInfo | `Mesa 27.0.0-devel (git-3d8cf514ed)` | `Mesa 27.0.0-devel (git-3d8cf514ed, 2026-12-21)` |
| .so sha256 | `b5401628b5e8697263941daab7f9ce47addb934fb9659fb2ec377e2691d4338b` | `22d72d8fa8f7d1958e5ee04a44b13c4e268d75acee0f7035c1c8c244de01dabf` |
| screen | 120 Hz | 90 Hz |

PanPlay on the X6 Pro: versionCode 45, versionName 1.3.1. Swapchain 1280x705 on both.

## Method

- Each pass: 15 s warm-up, 40 s measured. Between passes 90 s, then until thermal status 0 and battery at most 3 °C above
  the start. Thermal status was 0 before and after every pass, and no other test ran on the device.
- `default` = compositor uploads with GL, `egl` = compositor imports AHardwareBuffers (`PANPLAY_PRESENT`).
- Knobs: `PANPLAY_XTIMING=1`, `MESA_VK_X11_SW_TIMING=1`, `PANVK_KBASE_WAIT_STATS=1`; series 2 adds `PANVK_WSI_SW_CACHED`.
- `fence`, `copy`: mean ms per frame on Mesa's present thread. `drawn`: new frames the compositor drew per second.
  `1% low` comes from the DXVK HUD statistics, so D3D12 has none.
- `max gap`: the longest time between two drawn frames in each second, median over 40 s.
- `20 ms waits/s`: driver waits that slept a whole 20 ms slice without a kernel notification.

## Series 2: forced readback, X6 Pro, in run order

C = `PANVK_WSI_SW_CACHED=1`, U = `PANVK_WSI_SW_CACHED=0`. Every session records the forced value and no log has a probe line.

| scene | present | mode | fps | 1% low | drawn | fence | copy | max gap ms | seconds with gap > 25 ms | 20 ms waits/s |
|---|---|---|---|---|---|---|---|---|---|---|
| D3D11 | egl | C | 244 | 82 | 120.5 | 3.08 | 0.67 | 14.9 | 1 | 0.42 |
| D3D11 | egl | U | 240 | 119 | 120.4 | 0.35 | 3.35 | 11.6 | 0 | 0 |
| D3D11 | egl | U | 234 | 127 | 120.5 | 0.21 | 3.53 | 11.9 | 0 | 0 |
| D3D11 | egl | C | 244 | 75 | 120.5 | 3.06 | 0.67 | 15.4 | 1 | 0.56 |
| D3D11 | default | C | 386 | 55 | 111.0 | 1.76 | 0.53 | 25.3 | 21 | 2.40 |
| D3D11 | default | U | 233 | 126 | 115.1 | 0.11 | 3.62 | 18.0 | 0 | 0 |
| D3D11 | default | U | 232 | 123 | 115.9 | 0.10 | 3.64 | 17.5 | 0 | 0 |
| D3D11 | default | C | 372 | 65 | 111.8 | 1.87 | 0.55 | 25.3 | 22 | 1.87 |
| D3D12 | egl | C | 111 | - | 109.6 | 7.50 | 1.08 | 13.9 | 0 | 0 |
| D3D12 | egl | U | 114 | - | 111.4 | 3.33 | 4.81 | 13.2 | 0 | 0 |
| D3D12 | egl | U | 114 | - | 111.4 | 3.35 | 4.79 | 13.0 | 0 | 0 |
| D3D12 | egl | C | 111 | - | 109.6 | 7.56 | 1.05 | 14.2 | 0 | 0 |

- `default` D3D11: cached renders about 60 % more frames, but puts 4 fewer per second on the screen, less evenly.
- `egl` D3D11: cached is 3 % faster, about the spread of the uncached repeats. The drawn rate is equal, the pacing worse.
- D3D12: uncached is 3 % faster, and the repeats agree.

### Slow frames with cached readback

Measured: in cached D3D11 runs, frames of 18-30 ms (mostly 20-24 ms) come 1.9-2.7 times per second on `default` and 0.4-0.6
on `egl`. They match the driver's 20 ms waits second by second (correlation 0.96-1.00, best time offset chosen). Uncached
runs have practically none of either. The present thread's own stages never reach 15 ms in the cached runs, so another
thread of the game process waits.

Code (`work/mesa-27/src/panfrost`): `vulkan/csf/panvk_vX_gpu_queue.c:1159-1170` caps a wait at 20 ms, and
`lib/kmod/kbase_kmod.c:1376-1402` polls and then reads one notification from the device fd that all threads share.

Inferred, not proven: two threads wait at once, one reads the notification the other needs, and the other sleeps the full
20 ms. Next check: log the waiting thread and its target for each full slice, or let one thread read and wake the others.

## How the driver picks the mode

`work/mesa-27/src/vulkan/wsi/wsi_common_x11.c`, unless `PANVK_WSI_SW_CACHED` is set (`panvk_wsi.c:781-785`):

1. Start in A: uncached on v11, cached elsewhere (`panvk_wsi.c:781-783`).
2. From 1 s after the first present, measure the mean frame interval in A, B, A. Each window is at least 60 frames and
   400 ms, after settling for 15 frames and 100 ms (`:2110-2114`, `:2137-2158`, `:2211-2224`).
3. Take B if its interval is over 10 % shorter than the faster A window. Keep A if B is not over 10 % shorter than the slower
   one. Otherwise retry once after 3 s, then keep A (`:2228-2247`).
4. Early stop: from the 8th measured frame interval of B, if B's rate so far is below 70 % of A's, keep A for good (`:2191-2205`).

The rule only sees the mean frame rate, not drawn frames or pacing.

In series 1 the same `default` D3D11 scene got cached once (375 fps) and uncached once (233 fps, "cached 177.1 fps after
8 frames"). By its own measure the second choice is wrong: forced cached gives 372-386 fps. Eight frames at 177.1 fps are
45 ms and the limit was 40 ms, so one 20 ms wait is enough to trip the stop. The wait statistics show two such waits in
that second and none in the measured part of that run. That they fell inside the eight frames is inferred.
For the screen, uncached was the better result. The `egl` and D3D12 choices (uncached) agree with series 2.

## Series 1: default behaviour

Mode is what the probe chose. D3D9 is vsync-limited and D3D12 has no 1% low.

| device | present | D3D11 fps / 1% low / drawn / fence / copy | mode | D3D9 fps / 1% low | D3D12 fps / drawn / fence / copy | mode |
|---|---|---|---|---|---|---|
| X6 Pro | default | 375 / 55 / 111 / 1.78 / 0.53 | cached | 120 / 61 | 110 / 109 / 3.43 / 4.89 | uncached |
| X6 Pro | egl | 242 / 125 / 120 / 0.50 / 3.19 | uncached | 120 / 60 | 116 / 112 / 3.35 / 4.75 | uncached |
| X6 Pro | egl | 243 / 120 / 120 / 0.64 / 3.06 | uncached | 120 / 59 | 115 / 112 / 3.28 / 4.80 | uncached |
| X6 Pro | default | 233 / 123 / 115 / 0.09 / 3.62 | uncached (early) | 120 / 62 | 110 / 109 / 3.42 / 4.94 | uncached |
| TB336FU | default | 154 / 84 / 90 / 2.23 / 0.94 | cached | 90 / 52 | 33 / 33 / 28 / 1.92 | cached |
| TB336FU | egl | 165 / 86 / 90 / 1.57 / 3.68 | uncached | 90 / 48 | 33 / 33 / 27 / 1.78 | cached |
| TB336FU | egl | 166 / 92 / 90 / 1.55 / 3.66 | uncached | 90 / 50 | 32 / 32 / 28 / 1.91 | cached |
| TB336FU | default | 163 / 86 / 90 / 1.41 / 3.81 | uncached | 90 / 49 | 33 / 33 / 28 / 1.76 | cached |

ARM64EC against x64 under FEX (D3D12 cube, `egl`, one session per device): 115-116 fps for both on the X6 Pro, 33-34 on the
TB336FU. CPU time per frame rises by about 1 % on the X6 Pro and 4 % on the TB336FU.

## Caveats

- The test scenes are cubes, not games. Two repeats per setting in series 2.
- The timing knobs were on in every run. Their own cost was not measured.
- Neither mode was tested with the 20 ms waits fixed, so "uncached looks better" holds only for this driver build.
- `drawn` counts what PanPlay's compositor drew. What SurfaceFlinger showed was not captured per frame.
- DXVK's GPU load reads 87-98 % in every X6 Pro D3D11 run, from 232 to 386 fps, so it does not prove a GPU limit.
- The wait statistics exist only on CSF GPUs (X6 Pro), not on the TB336FU.
- The host SSD was at 64-81 °C during series 2 because of other work. The device runs do not depend on it.

## Files

- `x6pro/`, `tb336fu/`: one directory per run, `<date>-<time>-<present>[-c|-u]-s<scenario>`. Scenarios: 1 FEX pair, 3 D3D11 then
  D3D9, 4 D3D11, 5 D3D12. `-proof` is the first trial run.
- `x6pro/series1.log`, `x6pro/series2-readback.log`, `tb336fu/series1.log`: runner output.
- `scripts/`: `run.sh` (one pass set, with the safety checks), `run-all.sh` (series 1), `run-ab.sh` (series 2), `timing-*.json`
  (test configurations), `parse.py` (stage table), `threads.py` (CPU per thread), `pacing.py` (slow frames, gaps, probe lines).
  Example from this directory: `python3 scripts/pacing.py x6pro/2026*`.
- Left out for size: screenshots, the device logcat copies, the duplicate Mesa log, and the launcher and Wine logs.
