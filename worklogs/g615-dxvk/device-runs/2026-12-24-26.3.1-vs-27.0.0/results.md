# Driver 26.3.1 against 27.0.0, PanPlay and PanProbe, 2026-12-24

27.0.0 is as fast as 26.3.1 or faster on v10 to v12, and mostly so on v9. It adds D3D12 12_0 and 12_1.
Two problems: on v6 and v7 rasterizer ordered views (ROV) give wrong results, and on v9 BC7 uploads are about 10 times slower.

## Drivers

| Name here | Driver | Size | sha256 |
|---|---|---|---|
| 27.0.0 | Mesa 27.0.0-devel (git-f8db14390b) | 31004776 | `8a4511b6fba3fc7288a2d74192de6880a67a7f716bce6c377345c5c3e162ec79` |
| 26.3.1 | Mesa 26.3.0-devel (git-795ca7ff3e, p0175, 2026-10-31) | 34850936 | `62c2b3f98ca987d5ab50b6f01e2d2c1c5b3ee995fe93666aa5da9415f65c3348` |

Both drivers ran in the same app on the same device. In PanPlay the sha256 of the driver was checked for each pass.
PanPlay used Proton 11.0-2, DXVK 3.2.1-1, vkd3d-proton 3.0.1-452-2-g22307558 and FEX 2611.1.

## Devices and passes

| Device | GPU | Where | PanPlay | PanProbe |
|---|---|---|---|---|
| X6 Pro | Mali-G615, v11 | local | yes | yes |
| Lenovo TB336FU | Mali-G57, v9 | local | yes | yes |
| Pixel 9, Android 16 | Mali-G715 MC7 | Firebase, matrix-3hh6xbxhxntvo | no | yes |
| Galaxy S9, Android 10 | Mali-G72 MC18, v6 | Firebase, matrix-1tv0ymbxv90fa | yes | no |
| Galaxy A31, Android 12 | Mali-G52 r1 MC2, v7 | Firebase, matrix-2u540o67wd3g8 | yes | no |
| Pixel 7, Android 13 | Mali-G710, v10 | Firebase, matrix-2a986b3woc4ka | yes | no |
| Galaxy Tab S10+, Android 16 | Mali-G720, v12 | Firebase, matrix-1x07byodoi75z | yes | no |

- Local devices: 3 measured passes per driver and value in alternating order, after a warm-up pass. Exception: 12_1 on the X6 Pro has 6 passes. Tests with only PASS or FAIL ran once.
- Firebase: 1 or 2 passes per driver, no spread. Small differences there prove nothing.
- "Spread" is the larger (max - min) of the two drivers. A difference inside the spread counts as equal.
- v13 and v14 (Samsung Remote Test Lab): tested separately, see [the worklog](../2026-12-24-rtl-v13-v14/results.md). PanProbe passes 49 of 49 with 27.0.0 on both. 27.0.0 is 11 to 60 % faster than 26.3.1 on v13 and 27 to 199 % on v14, 2 passes per driver.

## PanPlay, local devices

Average fps, 27.0.0 / 26.3.1. "Low" is the 1 % low, or the worst second for SquidRoom, gears and tiled.

| Test | X6 Pro fps | Difference | Spread | Low | TB336FU fps | Difference | Spread | Low |
|---|---|---|---|---|---|---|---|---|
| D3D8 cube | 187.8 / 168.4 | +11.5 % | 4.0 % | 75.4 / 62.5 | 126.2 / 132.6 | -4.8 % | 2.5 % | 60.3 / 62.1 |
| D3D8 cube, repeated | - | | | | 129.7 / 126.5 | +2.5 %, equal | 5.7 % | 64.2 / 58.7 |
| D3D9 cube | 186.5 / 164.4 | +13.4 % | 3.2 % | 77.7 / 66.1 | 126.7 / 130.8 | -3.2 %, equal | 8.3 % | 58.6 / 64.8 |
| D3D10 cube | 250.9 / 236.1 | +6.3 % | 1.7 % | 120 / 103.5 | 162.7 / 157.7 | +3.1 %, equal | 8.2 % | 86.3 / 78.2 |
| D3D11 cube | 251.7 / 234.6 | +7.3 % | 1.4 % | 123.8 / 103.4 | 160.1 / 156.0 | +2.6 % | 1.8 % | 89.1 / 76.1 |
| D3D12 SquidRoom, ARM64EC | 122.1 / 118.2 | +3.3 %, equal | 5.3 % | 112.9 / 115.3 | 34.9 / 25.1 | +39.2 % | 0.8 % | 34.5 / 24.6 |
| D3D12 SquidRoom, x64 | 121.8 / 118.7 | +2.6 % | 1.2 % | 113.1 / 115.7 | 34.8 / 24.0 | +45.3 % | 7.1 % | 34.6 / 23.5 |
| D3D12 gears | 383.6 / 256.7 | +49.5 % | 16.5 % | 362.1 / 182 | 275.2 / 281.3 | -2.2 % | 1.4 % | 265.5 / 273.6 |
| 12_2 scene | 117.0 / 115.1 | +1.7 %, equal | 11.7 % | 66.9 / 40.3 | 68.3 / 28.2 | +141.9 % | 1.1 % | 39.7 / 22.7 |
| 12_1 scene, only 27.0.0 | 97.9 | | | 42.6 | 17.3 | | | 14.9 |
| 12_0 scene, only 27.0.0 | 116.6 | | | 48.8 | 22.8 | | | 12.6 |
| D3D12 tiled, only 27.0.0 | 454.3 | | | 392.5 | 341.6 | | | 338.2 |

- No test failed only with 27.0.0. The D3D9 check and the D3D11 and D3D12 feature level tests pass with both drivers.
- The vkd3d-proton tests for tiled resources, ROV and conservative rasterization pass with 27.0.0. 26.3.1 does not offer the feature levels.
- The 12_2 scene counts as passed when only the 12_2 features are missing.
- The D3D8 loss on the TB336FU did not repeat. Both sets together: 128.0 / 129.6 fps.
- `VK_KHR_maintenance10` in DXVK's log: 1 with 27.0.0 on the X6 Pro, 0 on the TB336FU, 0 with 26.3.1, as intended.
- SquidRoom failed at first with both drivers (`hr=0x80004005`), because the test APK had no `SquidRoom.bin`. The values are from a copy of the APK with this file.

## PanPlay, Firebase

Average fps per pass, 27.0.0 / 26.3.1. Two values with a comma are two passes.

| Test | Galaxy S9, v6 | Galaxy A31, v7 | Pixel 7, v10 | Tab S10+, v12 |
|---|---|---|---|---|
| D3D8 cube | 45.3 / 47.0 | 28.4 / 28.9 | 593 / 574 | 686 / 441 |
| D3D9 cube | 44.9, 44.9 / 46.0, 47.2 | 33.3, 30.2 / 33.7, 31.9 | 577, 581 / 571, 571 | 709, 781 / 491, 537 |
| D3D10 cube | 63.5 / 65.8 | 62.1 / 65.0 | 700 / 696 | 712 / 507 |
| D3D11 cube | 63.3, 61.7 / 65.8, 66.3 | 83.2, 76.9 / 85.6, 83.6 | 697, 695 / 696, 690 | 659, 643 / 549, 620 |
| SquidRoom, ARM64EC | 0.95, 0.96 / 0.93, 0.93 | 1.01, 0.97 / 0.91, 0.91 | 130, 129 / 98, 98 | 342, 360 / 185, 187 |
| SquidRoom, x64 | 0.96 / 0.93 | 0.97 / 0.91 | 130 / 98 | 332 / 199 |
| Gears | 249 / 240 | 149 / 152 | 718 / 452 | 509 / 330 |
| 12_0 scene, only 27.0.0 | 4.4, 3.7 | 1.7, 1.8 | 161, 163 | 217, 202 |
| 12_1 scene, only 27.0.0 | FAIL, FAIL | FAIL, FAIL | 35.6, 35.5 | 186, 184 |
| D3D12 tiled, only 27.0.0 | 330 | 192 | 908 | 878 |
| D3D11 feature levels | PASS / PASS | PASS / PASS | PASS / PASS | PASS / PASS |
| D3D12 feature levels | **FAIL** / PASS | **FAIL** / PASS | PASS / PASS | PASS / PASS |
| vkd3d tiled, only 27.0.0 | PASS | PASS | PASS | PASS |
| vkd3d ROV, only 27.0.0 | **FAIL** | **FAIL** | PASS | PASS |
| vkd3d conservative, only 27.0.0 | PASS | PASS | PASS | PASS |

- The 12_2 scene ends as FAIL with both drivers on all four, because 12_2 is not offered. On the S9 26.3.1 stops earlier, at `GetTimestampFrequency` (`hr=0x80004005`).
- The 12_0 scene on the Tab S10+ has a 1 % low of only 26 fps in both passes.

## ROV fault on v6 and v7

27.0.0 offers 12_1 on the Mali-G72 and the Mali-G52, but ROV gives wrong results there. Both GPUs fail in the same way:

```
FL12: check rov FAIL triangles=96 pixels=65536 wrong=65536 loops=8
test_rasterizer_ordered_views_dxbc:179:Test 0: Test failed: Pixel 0, 0: Got 0.000000, expected -4.000000.
DX12: FAIL test=vkd3d-rov tests=2 checks=1599 failures=844 skipped=0 todo=0 bugs=0
D3DFL: FAIL api=d3d12 level=all 11_0=PASS 11_1=PASS 12_0=PASS 12_1=FAIL 12_2=UNSUPPORTED highest=12_1
```

26.3.1 passes the feature level test, because it offers neither 12_0 nor 12_1 there.
The cause is not known yet. `fl12_1_exec` passed 46/46 on both GPU models on 2026-12-23 with an earlier build (`../2026-12-23-ftl-fl12-run3/`). It did not run in this comparison.
`PANVK_BIFROST_FL12_1=0` turns off only 12_1. It was not tried here.

## PanProbe, 49 tests

| Device | 27.0.0 | 26.3.1 |
|---|---|---|
| X6 Pro | 49 pass | 45 pass, 2 fail, 2 skip |
| X6 Pro, `PANVK_KBASE_TILER_IR=0` | 49 pass | not run |
| TB336FU | 49 pass | 44 pass, 3 fail, 2 skip |
| Pixel 9 | 49 pass | 3 pass, 1 skip, 45 fail |

- 26.3.1 fails `d3d_fl` and `fl12_0_exec` on both local devices, and `dx12_fl12_phase0` on the TB336FU. It skips `dx12_fl12_sparse_shadow` and `fl12_1_exec`.
- Pixel 9: the 45 failures include `fl12_0_exec`, which ended as a timeout. A first count of 44 was wrong.

Pixel 9, the two drivers in one run on the same kernel:

```
both    kbase: CSF driver, uAPI version 1.38, page_size=4096
27.0.0  kbase: queue_group_create layout=112 bytes, 1 CS, csi_handlers 0x0
26.3.1  kbase: queue_group_create layout=112 bytes, 3 CS, csi_handlers 0x1
26.3.1  kbase: timeout on subqueue 1: seqno 0
26.3.1  vkCreateDevice r=-3   (VK_ERROR_INITIALIZATION_FAILED)
```

This compares the whole drivers. Patch 0018 was not tested alone.
With `PANVK_KBASE_TILER_IR=0` the X6 Pro also uses one group per queue (`layout=32 bytes, 1 CS`). In PanPlay this costs speed there: 12_1 48.8 instead of 98.3 fps, 12_0 107.0 instead of 119.3, D3D11 cube 230.8 instead of 252.6 (separate short check, 27.0.0 only).

Speed in PanProbe, 3 passes per driver, change of the time over all cases of a test (less is better):

| Test | X6 Pro | TB336FU |
|---|---|---|
| `tess_perf` | -18.7 % | -8.0 % |
| `workload_perf` | -8.1 % | +1.6 % |
| `bc_perf`, upload on the GPU | -8.2 % | -51.1 % |
| `wait_latency`, median | -55.9 % | -4.2 % |
| `wait_latency`, 95th percentile | -81.4 % | +0.1 % |

## What is worse with 27.0.0

Only differences outside the spread, or the same direction in all tests on Firebase.

| Device | What | 27.0.0 / 26.3.1 | Spread |
|---|---|---|---|
| S9, A31 | 12_1 is offered, ROV is wrong | see above | |
| S9, A31 | D3D8 to D3D11 cubes 2 to 5 % slower, 1 or 2 passes only | see above | not known |
| TB336FU | BC7_SRGB upload, GPU | 134 / 12.6 ms | 27 % |
| TB336FU | BC7_UNORM upload, GPU | 135.4 / 33.8 ms, fastest pass of 26.3.1 12.7 ms | 187 %, from one slow pass of 26.3.1 |
| TB336FU | `workload_perf` bc_level, one cold texture upload | 861 / 625 ms (+37.7 %) | 2.6 % |
| TB336FU | D3D12 gears | 275.2 / 281.3 fps (-2.2 %) | 1.4 % |
| TB336FU | `geometry` | 3747 / 3823 fps (-2.0 %) | 1.8 % |
| TB336FU | `tess_perf`, 1 of 18 cases | 805.6 / 789.1 ms (+2.1 %) | 1.6 % |
| TB336FU | `bc_perf` drawing (values A, D, E), 8 of 100 | +1.6 to +5.4 % | 0.2 to 4.1 % |
| X6 Pro | `bc_perf` BC4_SNORM, value E | 0.160 / 0.138 ms (+15.7 %) | 10.8 % |
| X6 Pro | `bc_perf` REF_RGBA8, value A | 0.276 / 0.262 ms (+5.2 %) | 3.8 % |

The BC7 cost comes with the conversion to ASTC 4x4, which saves memory. The other formats upload faster on the TB336FU, for example BC1 0.55 / 14.4 ms and BC5 11.4 / 15.1 ms. The X6 Pro shows no slower BC7 upload.

## Black blocks

Pictures of our own scenes were searched for small black blocks. No scene that both drivers can run has more of them with 27.0.0.
The D3D8 and D3D9 cubes on Firebase show the same few specks with both drivers. D3D12 gears was not judged, because its thin parts give specks by themselves. For SquidRoom x64 on the TB336FU there were too few pictures of 26.3.1.

## Not tested

- Games. Need for Speed has its own worklog: `../2026-12-24-panplay-need-for-speed/`.
- PanPlay on a Pixel with a Mali-G715, and PanProbe on v6, v7, v10 and v12 with this driver.
- The BC7 upload time in a game.
- Long runs. A measured pass took 8 to 14 seconds.
- Memory use and power.
