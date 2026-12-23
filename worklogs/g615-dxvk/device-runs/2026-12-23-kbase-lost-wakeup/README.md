# kbase lost wakeups: trace, two fixes, tests (X6 Pro, 2026-12-23)

Device: X6 Pro, Mali-G615 MC6 (v11), Android 16, 120 Hz screen. PanPlay 1.3.1 (versionCode 45), a repacked A/B test build; its built-in env block was not used.
Drivers: Mesa 3d8cf514 plus the project's series. `base` has no change to the wait code. `fix` is
`0007-v1-single-reader.patch`. `fix2` is `0007-panvk-kbase-do-not-lose-CSF-wakeups-between-threads.patch`, the current one.
Checksums of the last builds: `drivers.sha256`. The 12:26 and 12:32 runs used builds on the older series (0001-0006); the
later ones also have 0008 and 0009, which do not change the wait code.

## The bug

All threads of a VkDevice wait on one kbase file descriptor with one notification counter. An event wakes every waiter, the
first `read()` clears the counter, and the others find nothing and sleep until their 20 ms limit. The trace build (11:34) logged
225 full 20 ms waits: in 224 the present thread had taken the notification the other thread needed, 1 was late, 0 had another cause.

## Results

Each pass is a 40 s window after 12 s of warm-up. "Drawn" is frames per second drawn by PanPlay's compositor. "Gap" is the
number of seconds, of 40, with more than 25 ms between two drawn frames. No pass had a driver error.

### D3D11 cube, default path, cached readback

| Run | Driver | fps | 1 % low | Median / p99 frame ms | Drawn | 20 ms waits/s | Waits/s | Fence ms | Gap |
|---|---|---|---|---|---|---|---|---|---|
| 12:26 | base | 385 | 60 | 2.09 / 8.07 | 110.3 | 2.30 | 7376 | 1.79 | 24 |
| 12:26 | fix | 362 | 124 | 2.59 / 6.77 | 113.2 | 0 | 8279 | 2.05 | 8 |
| 12:26 | fix | 346 | 124 | 2.71 / 6.89 | 113.4 | 0 | 8036 | 2.17 | 5 |
| 12:26 | base | 400 | 62 | 2.00 / 8.01 | 110.5 | 2.27 | 7589 | 1.67 | 27 |
| 13:41 | base | 379 | 62 | 2.16 / 8.03 | 110.7 | 2.05 | 7333 | 1.85 | 22 |
| 13:41 | fix | 345 | 123 | 2.76 / 7.01 | 113.6 | 0 | 8055 | 2.20 | 8 |
| 13:41 | fix2 | 368 | 124 | 2.65 / 6.96 | 112.0 | 0 | 9516 | 2.06 | 10 |
| 13:41 | fix2 | 354 | 122 | 2.67 / 7.01 | 113.1 | 0 | 9392 | 2.11 | 7 |
| 13:41 | fix | 357 | 125 | 2.62 / 6.83 | 113.1 | 0 | 8201 | 2.11 | 8 |
| 13:41 | base | 371 | 64 | 2.17 / 8.10 | 111.3 | 1.82 | 7106 | 1.91 | 19 |

Three passes of the bundled driver from the same morning (`../2026-12-23-panplay-stage-timing`, same scene, forced or chosen
cached readback) gave 383, 389 and 368 fps. They have no fix either and count as base below, but sparse resources were off in that driver and on in the kw builds. Without them, fix2 is -6.0 % (-10.9 to -0.1 %) against the 4 other base passes.

### D3D11 cube, egl path, cached readback (12:32, first fix only)

| Driver | fps | 1 % low | Drawn | 20 ms waits/s | Fence ms | Gap |
|---|---|---|---|---|---|---|
| base | 244 | 92 | 120.4 | 0.20 | 3.10 | 1 |
| fix | 243 | 108 | 120.5 | 0 | 3.19 | 0 |
| fix | 243 | 105 | 120.5 | 0 | 3.17 | 0 |
| base | 243 | 80 | 120.5 | 0.45 | 3.09 | 2 |

### D3D12 multithreading sample, egl path, cached readback (13:50)

| Driver | fps | Drawn | 20 ms waits/s | Waits/s | Fence ms | Gap |
|---|---|---|---|---|---|---|
| base | 111.3 | 109.8 | 0 | 5035 | 7.55 | 0 |
| fix2 | 111.0 | 109.5 | 0 | 7953 | 7.64 | 0 |
| fix2 | 111.4 | 109.9 | 0 | 7998 | 7.63 | 0 |
| base | 110.9 | 109.5 | 0 | 5031 | 7.57 | 0 |

1 % low is not recorded for D3D12.

### wait_latency from the shell (13:04), 5 s per phase

| Pass | Driver | Threads | Waits | 18 to 25 ms | Over 25 ms | Median ms | p99 ms | Max ms | Rounds/s |
|---|---|---|---|---|---|---|---|---|---|
| 1 | base | 1 | 4967 | 0 | 0 | 0.898 | 1.801 | 3.684 | 992 |
| 1 | base | 2 | 588 | 229 | 0 | 4.655 | 20.611 | 23.514 | 59 |
| 1 | base | 4 | 984 | 471 | 0 | 4.880 | 21.389 | 23.873 | 49 |
| 2 | fix2 | 1 | 4786 | 0 | 0 | 0.987 | 1.746 | 5.464 | 956 |
| 2 | fix2 | 2 | 6640 | 0 | 0 | 1.156 | 1.916 | 5.215 | 663 |
| 2 | fix2 | 4 | 9788 | 0 | 0 | 1.394 | 1.946 | 4.955 | 489 |
| 3 | fix2 | 1 | 4791 | 0 | 0 | 0.992 | 1.812 | 3.189 | 957 |
| 3 | fix2 | 2 | 6728 | 0 | 0 | 1.145 | 1.891 | 4.114 | 672 |
| 3 | fix2 | 4 | 9660 | 0 | 0 | 1.418 | 1.994 | 4.634 | 482 |
| 4 | base | 1 | 4933 | 0 | 0 | 0.939 | 1.807 | 3.942 | 986 |
| 4 | base | 2 | 590 | 228 | 0 | 4.606 | 20.727 | 21.151 | 59 |
| 4 | base | 4 | 988 | 469 | 0 | 4.751 | 22.132 | 24.530 | 49 |

## Is the fps loss real?

fps varies a lot from second to second (standard deviation 42 to 72 fps), which alone gives a pass average an error of about
10 fps. The intervals are 95 %, from resampling the per-second values and the passes.

| Comparison | Difference | Interval |
|---|---|---|
| fix2 against base, 13:41 run | -3.8 % | -9.1 to +2.2 % |
| fix2 against all 7 base passes of the day | -5.6 % | -10.0 to -0.6 % |
| fix against all 7 base passes of the day | -7.8 % | -11.5 to -4.1 % |
| fix2 against fix, 13:41 run | +2.8 % | -2.8 to +9.7 % |

A small loss is likely, but two passes of fix2 cannot give its size. Within one run the difference is inside the spread. The
all-day comparison mixes builds and temperatures. That fix2 is faster than the first fix is not shown.

## Where the time goes

Measured in the 13:41 run, fix2 against base:
- The present thread waits longer for its fence: 2.09 against 1.88 ms.
- Threads wait more often: 26 against 19 waits per frame. The `dxvk-queue` thread uses 0.20 instead of 0.16 cores.
- Frames outside the stalls take 2.83 instead of about 2.53 ms on average. Base loses 4 to 5 % of its time in frames of 18 ms
  or more; fix2 has none, so the averages end up closer.
- GPU load is 96 to 98 % in every pass. The GPU clock was not recorded.

Inferred: the extra wakeups delay the threads that feed the GPU. This is not proven. The 1.5 extra drawn frames per second are too few
to explain the loss: each would have to cost about 25 ms of GPU time.

## On the screen

With fix2 the 20 ms stalls are gone and the 1 % low goes from 63 to 123 fps. Drawn frames go from 111.0 to 112.6 per second. Seconds
with a gap over 25 ms go from 22 and 19 to 10 and 7 of 40. Single gaps of 44 and 53 ms still occur with fix2 (44 and 51 ms with base), so they
have another cause. The lost fps are above the 120 Hz of the screen and cannot be seen in this scene.

## Not tested

- v10 and v12 to v14, and any device other than this X6 Pro.
- Real games; only the cube and the D3D12 multithreading sample ran.
- fix2 with D3D11 on the egl path, and fix2 with uncached readback.
- A GPU-limited game below 120 fps with stalls on base, where a loss of a few percent would be visible.
- Long runs, suspend and resume during a wait, and a killed waiter on the device (host test only, `wake_test.py`).

## Files

`run/runs/` has the raw data, `run/table.py` prints the tables, `run/seq.sh` is one phone slot (`run.sh`, `idle-stop.sh` and `cleanup.py`
are its parts). The driver files are not here.
