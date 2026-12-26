# Own 3D tests for 12_0, 12_1 and 12_2 in PanPlay, v9 and v11 (2026-12-23)

**With PanPlay 1.4.0 (2026-12-24) both scenes pass** on v11 (Mali-G615), `fl12_1` in 5 of 5 runs and `fl12_0` in 3 of 3, and on v9
(Mali-G57). 1.4.0 has the vkd3d-proton readback patch. The cause of the older failures is probably old CPU cache lines in the
readback, not proven.

Before that, on v11 `fl12_0` failed in every run and `fl12_1` in most. On v9 both passed in the first run, but `fl12_0` failed there
too in some later runs, with the same check.

Arm64ec test programs, 25 s per 3D scene if not noted otherwise, `PANVK_SPARSE_SHADOW=1`.

- Driver: Mesa 27.0.0-devel (3d8cf514ed) with patches 0001 to 0010, sha256 `e272de5b`. Control: without 0010, sha256 `d587f158`.
- PanPlay test build with a separate package id, sha256 `685adbea`. Components: vkd3d-proton 22307558 (3.0.1-452),
  DXVK 3.1.1 (dxgi), Proton 11.0-2 arm64ec, FEX 2609.1.
- 3D tests: `apps/panvk-launcher/tests/dx12/fl12-3d`, arm64ec exe sha256 `5426b882`.
- Direct tests: `tests/vkd3d/fl12`, `fl12_0_exec` sha256 `353c8efd` (55 checks), `fl12_1_exec` sha256 `164d54c2`.

## v9: direct tests

Mali-G57 MC2 (JM), one run without reruns.

| Test | without 0010 | with 0010 |
|---|---|---|
| `depth.side_effects` | FAIL: the shader ran 8192 times, want 16384 | PASS |
| `depth.side_effects.early` | PASS | PASS |
| `depth.input_attachment.read_only` | FAIL, 6024 pixels: 0/64 and stencil 0, want 32/64 and 17 | FAIL, 6076 pixels, same values |
| `depth.input_attachment` | FAIL, 10456 pixels: 16/64 and 17, want 32/64 and 17, "what this fragment writes" | FAIL, 10064 pixels: 8/64 and 0, want 16/64 and 17 |
| `depth.input_attachment.stencil` | FAIL, 10888 pixels: 32/64 and 19, want 32/64 and 18, "what this fragment writes" | FAIL, 10864 pixels: 32/64 and 0, want 32/64 and 18 |
| `fl12_0_exec`, all | 51 pass, 4 fail | 52 pass, 3 fail |
| `fl12_1_exec`, all | not run | 46 pass |

The values are those of the first wrong pixel, the only one that the test prints.

## v9: PanPlay, driver with 0010

| Pass | Result | Average fps | 1 % low | GPU time per frame | VRAM |
|---|---|---|---|---|---|
| `fl12_0` | PASS, 6 checks | 22.7 | 12.6 | 30.47 ms: tiles 1.08, scene 11.98, post 16.78, overlay 0.64 | 115 MB |
| `fl12_1` | PASS, 6 checks | 2.3 | 1.8 | 539.68 ms: voxelize 491.72, opaque 25.24, glass 19.98, resolve 2.27, overlay 0.48 | 129 MB |
| `fl12_2` | FAIL as expected, 6 features missing; its sampler feedback check passes | 70.3 | 43.7 | 11.53 ms: accel 0.03, scene 7.74, feedback 1.06, resolve 1.64, overlay 1.07 | 117 MB |
| `vkd3dtiled` | PASS, 0 of 19049 checks failed, 7 skipped | - | - | - | - |
| `vkd3drov` | PASS, 0 of 1599 checks failed | - | - | - | - |

`vkd3dtiled` had 4 failures without 0010: `../2026-12-23-panplay-dx12-official/results.md`.

`fl12_1` reports `rov_control=race`: without ordering all 65536 pixels were wrong, with rasterizer ordered views none.

Two screenshots per scene, at least 6 s apart (`v9-fl12_0-1.webp` to `v9-fl12_2-2.webp`, scaled down), were compared by
eye with the pictures from RADV on the PC. Content and colours look right, the scenes move, and the overlay is readable.

## v9: diagnosis run

- `PANVK_ZS_PRELOAD_ALWAYS=1`: the same three `depth.input_attachment` cases still fail. `.read_only` has 4096 wrong pixels,
  not 6076, and reads 0/64 and 0 as before.
- `fl12_1` without conservative rasterization (`12_1 nocons`, 15 s; its failed voxel check is expected): voxelize 485.80 ms.
  With it, in the same slot: 491.09 ms. So the emulation of conservative rasterization is not the cause of the slow pass.
- The ROV self-check takes 498 ms in both (8 loops).

## v11: direct tests

Mali-G615 MC6 (CSF), driver with 0010: `fl12_0_exec` 55 of 55 and `fl12_1_exec` 46 of 46 pass, the three
`depth.input_attachment` cases included.

## v11: PanPlay

| Run | `fl12_0` | wrong texels of 4096 in `typed_uav_load`, check by check | `fl12_1` | first `voxels` check |
|---|---|---|---|---|
| 1, with 0010 | **FAIL** | 512, 576, 96, 320, 848, 0 | **FAIL** | 120 missing, 1133 extra of 5441 |
| 2, without 0010 | **FAIL** | 1904, 3136, 176, 1872, 1312, 0 | **FAIL** | 0 missing, 3402 extra of 5441 |
| 3, with 0010, 12 s | **FAIL** | 3328, 3840, 0, 480 | PASS | 0 missing, 0 extra |

- Format of `typed_uav_load`: R8G8B8A8_UNORM. The test prints counts, not values. All counts are multiples of 16 texels
  (64 bytes).
- `voxels` compares the bit grid that the GPU wrote with a reference that the CPU computes. All later `voxels` checks pass in
  every run. The shader filters out coverage that is too large, so the check cannot see that.
- All other self-checks pass in every run: `tiles` in `fl12_0`, `rov` in `fl12_1`, `sampler_feedback` in `fl12_2`.
- vkd3d-tests `tiled` (19049 checks) and `rov` (1599) pass (run 1).

| Pass (run 1) | Average fps | 1 % low | GPU time per frame |
|---|---|---|---|
| `fl12_0` | 116.9 | 46.1 | 6.02 ms: tiles 0.10, scene 2.38, post 3.39, overlay 0.16 |
| `fl12_1` | 1.0 | 0.4 | 2694.97 ms: voxelize 2686.52, opaque 2.45, glass 4.01, resolve 1.87, overlay 0.12 |
| `fl12_2` | 118.2 | 67.3 | 6.13 ms: accel 0.47, rate 0.01, scene 3.75, feedback 0.93, resolve 0.78, overlay 0.19 |

The ROV self-check takes 2686 ms (8 loops). `fl12_2` fails as expected: 5 features are missing, the ones of the v9 list
without "viewport index without geometry shader", which v11 has.

The pictures look like the ones from v9 (`v11-fl12_0-1.webp` to `v11-fl12_2-2.webp`, from run 1). There is only one of `fl12_1`,
because its first picture comes after about 9 s.

## v11: search for the cause

Suspected, not confirmed: a stale CPU cache. vkd3d-proton uses cached memory for readback buffers and invalidates it in `Map()`,
and our test keeps the buffer mapped. The counts in steps of 64 bytes fit, and so does that both failing reads come right after
another read of the same buffer.

- `PANVK_DEBUG=no_wb_mmap` gave no answer: both scenes stop at the start with `E_OUTOFMEMORY` (0x8007000e) in
  `CreateCommittedResource`.
- `PANVK_KBASE_COHERENT_POOLS=1` was not run, for lack of time.
- The Bindless Sponza download was not finished after 196 s, so that test did not run. Likely, not shown: a slow connection.
  On v9 the same download took 103 s, see below.

## v11: free storage after the test app is removed

Right after each of the two runs, /data had about 360 MB less free space than before the install (15,743,700 to 15,382,124 KB, and
15,383,724 to 15,024,204 KB). The loss of the first run had come back 6 minutes later. Another app of about 400 MB, installed
the same way, showed the same loss. A check without root found nothing of ours left on the phone. A likely cause, not shown:
the system keeps the deleted APK open for a while.

## v9: driver with patches 0011, 0012 and 0014

Driver sha256 `7552a352`, `fl12_0_exec` sha256 `6b24e671` (60 checks), `fl12_1_exec` sha256 `17b6d3d6`. Same APK.

| Direct test | Result |
|---|---|
| `depth.input_attachment`, `.read_only`, `.stencil` | PASS, all three |
| `depth.side_effects`, `.early` | PASS |
| `no_attachments.empty_scissor` | **FAIL**: draw 2 ran 1 time, want 0. The same with `PANVK_JM_DRAW_AREA=0`, so patch 0012 is not the cause |
| `no_attachments`, the other three | PASS |
| `host.persistent_readback` | PASS for the coherent memory type. INFO: stale data seen in the cached type (256752 words, 63 of 64 rounds) |
| `fl12_0_exec`, all | 59 pass, 1 fail |
| `fl12_1_exec`, all | 46 pass |

| `fl12_1` | Result | Voxelize | ROV self-check | Average fps |
|---|---|---|---|---|
| no variable | PASS | 7.84 ms | 70.7 ms (128 loops) | 17.5 |
| `PANVK_JM_DRAW_AREA=0` | PASS | 491.22 ms | 497.7 ms (8 loops) | 2.3 |

So the size of the pass was the reason for the 492 ms. vkd3d-tests `tiled` (19049 checks) and `rov` (1599) pass.

`typed_uav_load` in `fl12_0`, one count of wrong texels per check. `remap` calls `Map` before each read, `stale` compares the
data before and after it. Test exe with these arguments: sha256 `3de9bb0c`.

| Run | Driver | Wrong texels of 4096 |
|---|---|---|
| no argument, 25 s | `7552a352` | 0, 16, 0, 0, 32, 0 |
| no argument, 20 s, three runs | `7552a352` | first run 32, third run 64, all other checks 0 |
| `remap`, 20 s, three runs in turn with these | `7552a352` | 0 in all 15 checks |
| `stale`, 12 s | `e272de5b` | 96 in one check; `Map` changed 96 words |
| `stale`, 20 s, two runs | `7552a352` | 0, but the first `tiles` check fails (256 and 72 samples); `Map` changed 512 and 144 words |
| `stale`, 20 s, exe `2fb19140` | `7552a352` | 0, but the first `tiles` check fails (40 samples); 80 words: 64 `cache`, 16 `undecided`, 0 `late` |

All printed old words were 0. This fits a stale CPU cache, but does not prove it: without an argument only 2 of 15 checks failed,
so 15 good checks with `remap` can still be luck (about 1 in 9). A GPU write that comes late is not ruled out.

Exe `2fb19140` reads twice, calls `Map` and reads a third time, waits 100 ms, calls `Map` and reads a fourth time. This run does
not decide the question either: the first two reads come right after each other, so a GPU write that lands between the second and
the third read also counts as `cache`. The 64 printed words fill four whole, aligned 64-byte blocks, all with the old value 0.

## v9: driver with patches up to 0015

2026-12-24, about 01:08, Mali-G57, driver sha256 `85a9d4f4`, direct tests only, one run: `fl12_0_exec` 60 of 60, now with
`no_attachments.empty_scissor`, and `fl12_1_exec` 46 of 46. No hang. Logs, not in git:
`work/fl12/tests/runs/slot-drv-all-0015-HNY07QHT-1224-0107/`.

## v9: patched vkd3d-proton, driver with patches up to 0015

2026-12-24, 01:30, Mali-G57, PanPlay 1.4.0 test copy (sha256 `334d8c59`), driver sha256 `85a9d4f4`. First device run of
`patches/mesa-27/pending/vkd3d-proton/vkd3d-coherent-readback.patch`: `d3d12core.dll` `146e7655`, checked in the container's
`system32`. One run of 25 s each, no variable.

| Scene | Result | Checks | GPU time | fps | 1 % low | Log |
|---|---|---|---|---|---|---|
| `fl12_1` | PASS | `rov` 0 of 65536 pixels wrong (control without ordering: 65536), `voxels` 6 of 6 pass | 56.18 ms, voxelize 8.153 ms | 17.0 | 13.9 | `v9-coherent-fl12_1.log` |
| `fl12_0` | PASS | `tiles` 6 of 6 and `typed_uav_load` 6 of 6 pass, 0 wrong | 30.93 ms | 21.6 | 12.6 | `v9-coherent-fl12_0.log` |

With the old DLL, `fl12_0` failed in 2 of 3 plain runs on this tablet, so one pass does not prove the patch. Do not compare the fps
with the older runs: the display path is new, and readbacks now use uncached memory.

Reported by the PanProbe session, same APK and tablet, logs not read by us: `fl12_0` passed in 5 of 5 finished runs
(`wrong_residency=0`, `wrong_contents=0`). One more run was stopped by its agent and has no result. `fl12_1` passed in one run.

## v11: driver with patches up to 0015

2026-12-24, 00:07 to 00:16, Mali-G615 MC6, driver sha256 `85a9d4f4`, vkd3d-proton 3.0.1-452 from the APK (`d3d12core.dll`
`f797ee7d`). One run of 25 s each. No GPU reset, hang or lost device.

Direct tests: `fl12_0_exec` 60 of 60, now with `no_attachments.empty_scissor`, and `fl12_1_exec` 46 of 46. With
`PANVK_CSF_DRAW_AREA=0`, `fl12_0_exec` has 59 of 60; only `empty_scissor` fails, at draw 9, as expected.

| Scene | Result | Voxelize | GPU time | fps | First frame |
|---|---|---|---|---|---|
| `fl12_1` | **FAIL**, `rov` 272 of 65536 pixels wrong, `voxels` 6 of 6 pass | 2.254 ms | 9.24 ms | 97.5 | 4 s |
| `fl12_1`, `PANVK_CSF_DRAW_AREA=0` | **FAIL**, `voxels` 1 of 6 wrong (538 missing, 12835 extra), `rov` passes | 2620.545 ms | 2628.85 ms | 1.0 | 9 s |
| `fl12_0` | **FAIL**, `typed_uav_load` 6 of 6 wrong (2576, 2448, 656, 1680, 16, 192), `tiles` passes | - | 5.82 ms | 121.2 | 1 s |

- The `rov` check failed for the first time on v11, in the run with the draw area patch on. The count is a multiple of 16, as in the
  other wrong readbacks, so it can be the same open readback problem. An ordering fault from the patch is not ruled out.
- Not run: `12_0 stale`, 12_0 with the patched vkd3d-proton, and vkd3d-proton 3.2. They need files inside the test app, and `run-as`
  does not work on this phone: `couldn't set SELinux security context 'default:targetSdkVersion=28:fromRunAs': Permission denied`.
- A second run with the patched `d3d12core.dll` (`146e7655`) did not start: the phone had 8,304,080 kB free, 76 MB below the limit of
  8,380,000 kB. It ran in the morning, see the next section.

## v11: PanPlay 1.4.0 and PanProbe 1.4.0

2026-12-24, 08:11 to 08:20, Mali-G615 MC6, PanPlay 1.4.0 test APK (sha256 `334d8c59`), driver sha256 `85a9d4f4` in every run. The
patched `d3d12core.dll` (`146e7655`) is confirmed by the hash of the APK and by the package version `3.0.1-452-2-g22307558` in
the session files. The file in `system32` was not hashed. `PANVK_SPARSE_SHADOW=1`, 12 s per scene. No GPU reset, hang or lost device.

| Test | Runs | Result | fps | Voxelize |
|---|---|---|---|---|
| `fl12_1` | 5 | 5 PASS, `rov` 0 of 65536 pixels wrong with 2048 loops each, `voxels` 20 of 20 checks | 101.7 to 103.8 | 2.090 to 2.134 ms |
| `fl12_0` | 3 | 3 PASS, `typed_uav_load` 0 wrong in 12 checks, `tiles` 12 of 12 checks | 115.4 to 117.3 | - |
| vkd3d-tests `tiled` | 1 | PASS, 19049 checks | - | - |
| vkd3d-tests `conservative` | 1 | PASS, 53 checks | - | - |
| vkd3d-tests `rov` | 1 | PASS, 1599 checks | - | - |
| Reserved resources sample | 1 | PASS | 309.3 | - |
| `fl12_2` | 1 | fails as expected, missing features | 116.9 | - |

The control without ordering showed the race in every `fl12_1` run, so `rov` could have failed.

- PanProbe 1.4.0, 08:21, bundled driver built on 2026-12-24: `fl12_0_exec` 60 of 60 and `fl12_1_exec` 46 of 46, one run each. Its
  logs do not have the hash of the driver.
- Not run: D3D9 and the control with `PANVK_CSF_DRAW_AREA=0`.
- The passes fit old CPU cache lines in the readback, but do not prove it: 1.4.0 differs from the APK that failed in more than
  the DLL, and `rov` had failed only once.

Logs: `v11-1.4.0-table.txt` is the table of the test script, `v11-1.4.0-checks.txt` has the result lines of all runs. Ignore the
`d3d11` rows of that table: the old driver also ran with 20 switches at older values, because its environment set was called `old`
and PanPlay merged it with its own set of that name. The next section replaces them.

### D3D11 cube, drivers compared

2026-12-24, 08:49 to 08:56, same phone and APK, default switches for all drivers, 1280x720, EGL display path with sync `two`, 14 s
measured per pass. Five pairs, the order changes from pair to pair. All passes are valid, thermal status 0.

| Driver | Passes | Average fps | 1 % low |
|---|---|---|---|
| `85a9d4f4` | 5 | 257.8 (256.6 to 259.1) | 96.9 (90.5 to 106.0) |
| `b5401628` | 5 | 258.9 (255.1 to 260.5) | 91.3 (86.5 to 94.8) |
| v26.3.1 (`62c2b3f9`) | 2 | 207.9 (206.4, 209.3) | 70.1 (71.4, 68.8) |

- No loss against `b5401628`: -0.4 % on average, and the pairs differ by 2.1 % among themselves. The 1 % low is 6.1 % higher, but
  those pairs differ by 16.1 %, so that is no proven gain.
- About 1.24x of v26.3.1, from one scene and two reference passes. An older note says 0.78x. The repository does not record its
  app version and switches, so the reason for the difference is unknown.

Log: `v11-1.4.0-d3d11.txt`.

## First driver of 1.4.0: `606a8c03`, replaced

The first driver of 1.4.0 (`git-200662244a`, sha256 `606a8c03`) drew small black blocks in a D3D9 game on a Mali-G57. This was found before any release. Measured on that GPU: with `VK_KHR_maintenance10` the blocks were in 27 of 28 pictures, without it in 0 of 32; in a setting that makes more of them, in 16 of 16 and in 0 of 32. The corrected driver offers the extension only on v10 and later. 1.4.0 has the driver `git-f8db14390b`, sha256 `8a4511b6`, instead. The results here are not from that driver.

`Mesa 27.0.0-devel (git-200662244a)`, sha256 `606a8c03`. The source differs from `85a9d4f4` only in the driver name.

Speed of `fl12_1` on the Mali-G615, 2026-12-24, 09:46 to 09:52, one APK, drivers in turn, after one warm-up pass each, 12 s per pass:

| Driver | Passes | fps | 1 % low | GPU time |
|---|---|---|---|---|
| `606a8c03` | 3 | 99.9 (99.5 to 100.6) | 43.5 | 9.03 ms |
| `85a9d4f4` | 3 | 98.4 (97.2 to 99.9) | 41.8 | 9.16 ms |

- The drivers are equal within the spread. `PANVK_SPARSE_SHADOW=1` with an empty `PANVK_DEBUG` changes nothing (99.5 fps), and 25 s
  instead of 12 s changes little (100.2 against 101.4 fps, two passes each).
- All 16 passes of the run pass, each with `rov` 0 of 65536 pixels wrong.
- At 08:11 `85a9d4f4` had 102.8 fps on average, so it is about 4 % slower now too. The cause is open: the APK or the state of the phone.

Log: `v11-606a8c03-speed.txt`.

Reported by the PanProbe session, logs not read by us: test copies of PanPlay and PanProbe 1.4.0 with three display buffers, one run
each. On v11 `fl12_1`, `fl12_0` and the D3D11 cube pass, `fl12_0_exec` 60 of 60, `fl12_1_exec` 46 of 46. On v9 the same tests
pass, `fl12_1` with 17.1 fps and `fl12_0` with 21.6 fps.

Limits: no real game had run with this driver when this was written. The other archs have only run older builds, with direct tests.

## v9: Bindless Sponza

Downloaded, run and deleted with the buttons in PanPlay, with driver `7552a352`. The download took 103 s with unpacking, and the
size on disk was right (365 files, 149171645 B). First frame after 10 s, 5.1 fps. The scene looks right
(`v9-bindless.webp`); both pictures are the same, because the camera stands still. Delete works. A second download, cancelled
at 40 MB, left nothing behind.

The free space on /data was 40,442,224 KB before the install, 40,043,256 KB right after the removal and 40,430,944 KB
5 minutes later.

## 12_2 capabilities on v9

The highest created level is 12_1. The same list is on the screen (`v9-fl12_2-1.webp`).

| Capability | Has | Needs | |
|---|---|---|---|
| Ray tracing tier | 0 | 1.1 | **missing** |
| Mesh shader tier | 0 | 1.0 | **missing** |
| Variable shading rate tier | 0 | 2 | **missing** |
| Sampler feedback tier | 0.9 | 0.9 | yes |
| Shader model | 6.8 | 6.5 | yes |
| Conservative rasterization tier | 1 | 3 | **missing** |
| Rasterizer ordered views | 1 | 1 | yes |
| Resource binding tier | 3 | 3 | yes |
| Tiled resources tier | 2 | 3 | **missing** |
| Typed UAV load | 1 | 1 | yes |
| Logic op | 1 | 1 | yes |
| Wave ops | 1 | 1 | yes |
| Int64 shader ops | 1 | 1 | yes |
| Viewport index without geometry shader | 0 | 1 | **missing** |
| Depth bounds test | 1 | 1 | yes |
| Copy queue timestamps | 1 | 1 | yes |
| Casting fully typed formats | 1 | 1 | yes |

## Open points

- The cause of the old failures of `fl12_0` and `fl12_1`: probably old CPU cache lines, not proven. All runs with 1.4.0 pass.
- D3D9 speed of `85a9d4f4` against `b5401628`.
- `fl12_1` on v11 is about 4 % slower than at 08:11 on 2026-12-24, with both drivers.
- Other games, and Mali v9 GPUs other than the G57, with the corrected driver.
