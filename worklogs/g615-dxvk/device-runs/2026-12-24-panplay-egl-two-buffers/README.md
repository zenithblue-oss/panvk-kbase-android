# PanPlay EGL present path: one, two and three buffers (2026-12-24)

## One buffer against two

Device: X6 Pro, Mali-G615 MC6 (v11), Android 16. PanPlay 1.4.0 test build, bundled driver Mesa 27.0.0-devel, sha256 `85a9d4f4`.
Scene: D3D11 cube, 5 s warm-up, 15 s measured, two series at 08:29 and 08:33. A picture is broken when `brokenruns.py` counts more than 20
broken runs of pixels in it; every pass has 6 pictures.

| Mode | Passes | Broken runs per picture | Clean pictures | Game fps | 1 % low | p95 ms | p99 ms | Shown fps |
|---|---|---|---|---|---|---|---|---|
| one buffer (`old`) | 4 | 19 to 276 | 1 of 24 | 247.4 | 120.4 | 5.6 | 7.2 | 120.5 |
| two buffers and fence (`two`, the default of this build) | 4 | 1 to 15 | 24 of 24 | 253.8 | 91.2 | 6.8 | 9.7 | 119.5 |
| `two_rebind` | 2 | 1 to 11 | 12 of 12 | 254.2 | 84.1 | 6.9 | 10.4 | 119.5 |
| `two`, activity recreated during the run | 1 | 2 to 7 | 6 of 6 | 252.5 | 91.2 | 6.4 | 9.4 | 119.6 |
| GL upload, not the EGL path | 1 | 1 to 20 | 6 of 6 | 267.0 | 131.0 | 5.6 | 6.8 | 114.8 |

- The shifted lines are there with one buffer and gone with two buffers and the fence, also after a recreation of the activity.
- The average fps is not lower with two buffers, but the frame times are less even: the 1 % low is lower, and p95 and p99 are longer. The
  next section names the likely cause.
- The fps of the pass with the recreation do not count, because the recreation is inside the measured time.
- Not tested in this run: partial updates, window changes, a heavy game.

## Two buffers against three

Same phone, cooling fans on, 09:19 to 09:24. PanPlay 1.4.0 final test build, sha256 `cd51800b31622bff07a5c0a83d93e764ea43a8cc95909a0d7c6224b1203b34ac`,
driver sha256 `606a8c03` (git-200662244a). D3D11 cube, 32 s per pass. The average is measured for about 15 s after 5 s of warm-up, the 1 % low, p95
and p99 over the whole pass. The criteria were written before the run. Order of the passes: two, three, three, two, two, three.

| Pair | Mode | Broken runs per picture | Clean pictures | Game fps | 1 % low | p95 ms | p99 ms | Shown fps |
|---|---|---|---|---|---|---|---|---|
| 1 | two | 3 to 9 | 6 of 6 | 256.7 | 91.0 | 6.27 | 9.18 | 119.5 |
| 1 | three | 4 to 19 | 6 of 6 | 248.9 | 114.2 | 5.58 | 7.33 | 120.5 |
| 2 | two | 3 to 6 | 6 of 6 | 254.5 | 87.5 | 6.58 | 9.92 | 119.6 |
| 2 | three | 2 to 14 | 6 of 6 | 250.2 | 109.1 | 5.64 | 7.45 | 120.4 |
| 3 | two | 0 to 12 | 6 of 6 | 257.4 | 92.5 | 6.42 | 9.53 | 119.7 |
| 3 | three | 3 to 15 | 6 of 6 | 249.2 | 120.0 | 5.63 | 7.32 | 120.5 |

- Three buffers are the default from now on: the 1 % low is 25 to 30 % higher in all three pairs, p95 and p99 are shorter, and the display
  gets 120.5 instead of 119.6 pictures per second.
- The price: the average is 2.6 % lower (249.5 against 256.2 fps), and a 1920x1080 window needs about 25 MB instead of 17 MB (calculated, not
  measured).
- The likely cause of the uneven frame times with two buffers: the X server waits 5.0 ms for a buffer on average, with three 0.5 ms.
- One picture with three buffers had 19 broken runs, just under the limit of 20.
- A seventh pass recreated the activity with three buffers: the picture still moves, and 6 of 6 pictures are clean (2 to 11). Its fps do not count.
- Not tested: a real game.

### 12_1 scene, two against three

Same phone, APK and driver, fans on, 09:41 to 09:43, 12 s per pass. Order: two, three, three, two, two, three. Only `PANPLAY_EGL_SYNC` differs.

| Pair | Average fps, two / three | 1 % low, two / three |
|---|---|---|
| 1 | 99.1 / 97.9 | 44.5 / 42.8 |
| 2 | 98.4 / 96.5 | 42.9 / 43.0 |
| 3 | 96.4 / 99.2 | 43.4 / 44.5 |
| Mean | 98.0 / 97.9 | 43.6 / 43.4 |

No difference beyond the spread of the passes. In a separate run of three rounds in turns, the drivers `606a8c03` and `85a9d4f4` are equal too
(99.9 and 98.4 fps, all passes correct). All six pass with 4 checks and no wrong pixel in the ordered views.

### Partial updates and window changes

Mali-G57 tablet (v9), same APK and driver, 09:43 to 09:45. `partcheck.exe` (ARM64EC, GDI) changes the size of its window three times, has another
window on top four times, and then fills 160 coloured cells one by one. A lost partial update leaves a wrong cell in the last picture.

| Mode | Wrong cells of 160 |
|---|---|
| default present path, without these buffers | 0 |
| two buffers | 0 |
| three buffers | 0 |
| three buffers, activity recreated | 0 |

One pass and one picture per mode. The activity was recreated 2 s after the last update, so updates during a recreation are not tested. Not run on
the Mali-G615 phone.
- Do not compare these fps with the table above: other driver, and no fans then.

## Short checks of the builds with the first driver

The first driver of 1.4.0 (`git-200662244a`, sha256 `606a8c03`) drew small black blocks in a D3D9 game on a Mali-G57. This was found before any release. Measured on that GPU: with `VK_KHR_maintenance10` the blocks were in 27 of 28 pictures, without it in 0 of 32; in a setting that makes more of them, in 16 of 16 and in 0 of 32. The corrected driver offers the extension only on v10 and later. 1.4.0 has the driver `git-f8db14390b`, sha256 `8a4511b6`, instead. The results here are not from that driver.

PanPlay on the same phone, 09:27 to 09:28, with the same APK and driver as in the last table, three buffers, one run per scene:

| Scene | Feature level | Result | Checks |
|---|---|---|---|
| `fl12_1`, ARM64EC | 12_1 | pass | ordered views: 65536 pixels, 0 wrong; voxels: 4 of 4, 0 missing, 0 extra |
| `fl12_0`, ARM64EC | 12_0 | pass | tiles: 4 of 4; typed UAV load: 4 of 4, 0 wrong |

- One screenshot of each scene was looked at; both pictures are right. The speed of the scenes is not judged here.
- `driverInfo` is `Mesa 27.0.0-devel (git-200662244a)`. The driver page and the launch sheet show the name without a date.
- Not tested in this check: the vkd3d-proton tests, bindless scenes, D3D9, x86 and x86_64 programs, a real game.

The same APK and driver on a Mali-G57 tablet (v9), three buffers, one run each:

| Scene | Result | Checks | Fps |
|---|---|---|---|
| `fl12_1` | pass | ordered views: 65536 pixels, 0 wrong | 17.1 |
| `fl12_0` | pass | 0 wrong contents | 21.6 |
| D3D11 cube | pass | | 152.5 (1 % low 92.9, p99 9.7 ms) |

- There is no pass with two buffers on the tablet to compare the cube with.
- An update over an older 1.4.0 test build kept the files.
- `driverInfo` is the same, and the driver page, its details and the launch sheet show no date.
- Not tested on the tablet: portrait, a large font, a real game.

PanProbe 1.4.0, test APK sha256 `666462d63711154794bad2952d531aa52780dbb1617b67f9626a02d692194c16`, same driver, on a Mali-G615 (v11): `fl12_0_exec` 60 of 60 and `fl12_1_exec` 46 of 46, nothing
skipped. `verify_zip.py` accepts the result zip, and the name has no date.

On the Mali-G57 tablet with the same APK and driver, 09:51 to 09:54: `fl12_0_exec` 60 of 60 and `fl12_1_exec` 46 of 46, then all 49 tests by name in
166 s: 49 pass, none fails, none is skipped. `verify_zip.py` accepts both zips. On the Mali-G615 the other 47 tests were not run.

## Correction for commit 6645cbcd

Its message compares the new mode with the old one on a Mali-G57 tablet (HNY07QHT). That comparison is not valid: PanPlay had merged its
built-in set `old` (21 driver switches) into the passes of the old mode. So the fps of the old mode there, and "the old mode is clean there
too", do not count. Still valid: two buffers were clean in 12 of 12 pictures, with 148.9 and 153.9 fps.
