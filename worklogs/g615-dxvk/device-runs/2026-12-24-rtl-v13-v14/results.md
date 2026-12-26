# PanProbe and PanPlay 1.4.0 on v13 and v14, Samsung Remote Test Lab, 2026-12-24

Both apps work on both GPUs with driver 27.0.0: PanProbe passes 49 of 49 tests, and every PanPlay test passes except the 12_2 scene, which Mali cannot pass.
27.0.0 was faster than 26.3.1 in every test that ran with both drivers.
One problem: the 12_0 scene stutters on v13.

## Devices

| Device | GPU | SoC | Android | gpu_id | kbase uAPI |
|---|---|---|---|---|---|
| Galaxy Tab SM-X930 | Mali-G925-Immortalis MC12, v13 | MT6991 | 17 | 0xd8300015 | 1.30 |
| Galaxy Tab SM-X940 | Mali-G1-Ultra MC12, v14 | MT6993 | 17 | 0xe8800010 | 1.38 |

Queue layout, the same with both drivers:

```
v13  kbase: queue_group_create layout=112 bytes, 3 CS, csi_handlers 0x1
v14  kbase: queue_group_create layout=112 bytes, 1 CS, csi_handlers 0x0
```

Patch 0018 can change something on v13 only from uAPI 1.34 on. The v13 device has 1.30, so this run is no check of the Pixel fix.

## Drivers

| Name here | Driver | sha256 |
|---|---|---|
| 27.0.0 | Mesa 27.0.0-devel (git-f8db14390b), in both apps | `8a4511b6fba3fc7288a2d74192de6880a67a7f716bce6c377345c5c3e162ec79` |
| 26.3.1 | Mesa 26.3.0-devel (git-795ca7ff3e, p0175, 2026-10-31) | `62c2b3f98ca987d5ab50b6f01e2d2c1c5b3ee995fe93666aa5da9415f65c3348` |

PanPlay used Proton 11.0-2, DXVK 3.2.1-1, vkd3d-proton 3.0.1-452-2-g22307558 and FEX 2611.1.

## PanProbe, driver 27.0.0

| | v13 | v14 |
|---|---|---|
| Result | 49 pass, 0 fail, 0 skip | 49 pass, 0 fail, 0 skip |
| `fl12_0_exec` | 60/60, 7.3 s | 60/60, 63 s |
| `fl12_1_exec` | 46/46 | 46/46 |
| `sparse_alias` | 11/11, 23.1 s | 11/11, 5.2 s |
| `tess_perf` | pass, 19.8 s | pass, 21.7 s |
| `large_draw` | pass, 2.6 s | pass, 3.1 s |

- The logs show no "tiler heap out of memory". Another v14 phone had failed `tess_perf` and `large_draw` that way with 26.3.1.
- `fl12_0_exec` on v14 had two gaps without output, 40 s and 18 s. The cause was not looked for.
- v14 also ran four tests with the second driver in PanProbe, 26.3.0-devel (git-5a07217f03). This is not 26.3.1. `tess_perf`, `large_draw` and `sparse_alias` pass, `fl12_1_exec` is skipped. In `tess_perf` with default options 27.0.0 took 1.5 to 4.6 times less time, with the same picture hashes (one run each).

## PanPlay, driver 27.0.0

Average fps at 1280x720. A pass measures 10 s after a warm-up of 2 s. Several values are several passes.

| Test | v13 | v14 |
|---|---|---|
| 12_1 scene | 211, 213, 215 | 216 |
| 12_0 scene | 188, 185, 189 (stutters) | 340 |
| D3D12 tiled | 1338 | 1325 |
| D3D8 cube | 678, and see below | 966 |
| D3D9 cube | see below | 980, and see below |
| D3D10 cube | 1000, and see below | 883 |
| D3D11 cube | see below | 910, and see below |
| SquidRoom, ARM64EC | see below | 335, and see below |
| SquidRoom, x64 | 380 | 343 |
| Gears | see below | 808, and see below |
| D3D11 feature levels 10_0 to 11_1 | PASS | PASS |
| D3D12 feature levels 11_0 to 12_1 | PASS | PASS |
| vkd3d tiled | PASS, 7 skipped, 260 todo | PASS, 7 skipped, 260 todo |
| vkd3d ROV | PASS | PASS |
| vkd3d conservative | PASS, 2 skipped | PASS, 2 skipped |
| 12_2 scene | FAIL, expected (582) | FAIL, expected (423) |

- The 12_2 scene misses the same parts on both: `reason=missing:raytracing_tier,mesh_shader_tier,variable_shading_rate_tier,conservative_rasterization_tier,tiled_resources_tier`.
- Conservative rasterization is tier 1 on v13 and tier 2 on v14.
- One picture per test, about 6 s after the start, was looked at in reduced size. No black blocks or wrong parts were seen. The vkd3d ROV and conservative tests end before a picture is taken, and the vkd3d tiled test shows only black, so they have no picture check.
- In one picture of D3D12 tiled on v14 the bars above and below the image were white instead of black. The cause was not looked for.

## 26.3.1 against 27.0.0

Order of the passes: new, old, old, new. The app wrote the sha256 of the 26.3.1 file to its log at the start of each run.
"Spread" is the larger (max - min) of the two drivers, as a share of its average.

| Device | Test | 27.0.0 | 26.3.1 | Difference | Spread |
|---|---|---|---|---|---|
| v13 | D3D8 cube | 601, 667 | 437, 442 | +44.2 % | 10.5 % |
| v13 | D3D9 cube | 653, 672 | 514, 506 | +30.0 % | 2.9 % |
| v13 | D3D10 cube | 933, 987 | 824, 907 | +10.9 % | 9.5 % |
| v13 | D3D11 cube | 923, 899 | 795, 698 | +22.1 % | 12.9 % |
| v13 | Gears | 769, 799 | 474, 508 | +59.6 % | 6.8 % |
| v13 | SquidRoom, ARM64EC | 376, 396 | 249, 243 | +56.8 % | 5.1 % |
| v14 | D3D9 cube | 872, 1008 | 591, 586 | +59.7 % | 14.5 % |
| v14 | D3D11 cube | 941, 906 | 685, 667 | +36.7 % | 3.8 % |
| v14 | Gears | 927, 838 | 296, 295 | +198.7 % | 10.0 % |
| v14 | SquidRoom, ARM64EC | 339, 338 | 264, 271 | +26.5 % | 2.8 % |

- Only 2 passes per driver. The D3D10 difference on v13 is hardly larger than the spread.
- 26.3.1 does not offer 12_0 and 12_1. On v13 the scenes end with `FL12: FAIL level=12_0 reason=missing_level D3D12CreateDevice hr=0x80070057`, and the same for 12_1.
- Left out: two earlier comparison runs on v14. Their settings for 26.3.1 had the name `old`, which the app already uses for a set of slow driver options, so both sets were merged. The 26.3.1 values were too low. The table comes from a later run with another name.

## 12_0 scene stutters on v13

| Device | Average fps | 1 % low | GPU time per frame |
|---|---|---|---|
| v13, 3 passes | 188, 185, 189 | 23.8, 24.1, 26.2 | 3.1 to 3.2 ms |
| v14, 1 pass | 340 | 63.9 | 1.9 ms |
| Galaxy Tab S10+, v12, see [the other worklog](../2026-12-24-26.3.1-vs-27.0.0/results.md) | 209 | 26 | - |

- In the v13 pass that was looked at, every second had a frame of 30 to 55 ms. The 12_1 scene on v13 is smooth (1 % low 118 to 128).
- All tile checks of the scene pass, and the picture is correct. Only the speed is affected.
- Possible lead, **not proven**: changing sparse mappings is slower on v13. The scene changes about 29 tiles per second; the 12_1 scene has no tiled texture. Average times from `sparse_alias`:

| Swap | v13 | v14 |
|---|---|---|
| 64 KiB, 3 threads | 200 to 249 us | 48 to 77 us |
| 1024 KiB, 3 threads | 2259 to 3165 us | 87 to 93 us |

These times alone do not explain a frame of 30 ms for one tile change. No test without tile changes was made.

## Not tested

- PanProbe with 26.3.1. The app copy does not contain this driver.
- On v14: the 12_0 and 12_1 scenes and the D3D8 and D3D10 cubes with 26.3.1.
- Bindless, which needs a download in the app.
- Games, long runs, memory use and power.
