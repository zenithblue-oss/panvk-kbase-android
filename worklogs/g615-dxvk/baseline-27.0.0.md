# Baseline: driver 27.0.0 candidate, git-34a57998b5

Candidate for 27.0.0; the last build, git-521d5e60aa, is the driver of the release and changes only default settings.
Driver: Mesa 27.0.0-devel (git-34a57998b5), sha256 `8288e2e85a54bbf097bc543fbb79078924c466160cc58abe2ffd2839d236d9ee`.

## Rules

- Compare a new driver with this file. Run git-34a57998b5 again only if PanPlay, DXVK, vkd3d-proton or the test itself changed, or for a direct comparison in turns where a small difference matters.
- There is one round per device so far. Trust no speed difference below 15 % against this table. Where the spread of the runs is larger than 15 %, trust none below that spread.
- Each later round gets lines of its own. Do not average over rounds.
- In the test results, look only for failing checks that are not listed here, and for listed ones with other numbers.

## What the last build moves

| Device | Default here | Default in the last build |
|---|---|---|
| v9 | PANVK_BC_ALIAS=exact behaviour (no variable equals exact) | PANVK_BC_ALIAS=keep |
| v7 | PANVK_BC_ALIAS=exact behaviour (no variable equals exact) | PANVK_BC_ALIAS=keep |
| v13, v14 | PANVK_BC_BC6H=exact | PANVK_BC_BC6H=astc |
| v12 | PANVK_BC_BC6H=exact | PANVK_BC_BC6H=astc: C1 to C3 and T1 pass with it, see section 3 |

Lines and columns marked **(*)** were measured with the old default and will move. The column with the new setting beside them shows the expected value.
Speed lines were not measured with the new defaults. A test with BC6H textures (D3D11 scene) or placed BC textures may move a little.

## 1. Speed

### v13, Galaxy Tab SM-X930, Mali-G925-Immortalis MC12, and v14, Galaxy Tab SM-X940, Mali-G1-Ultra MC12

2026-12-26, Samsung Remote Test Lab, Android 17. PanPlay 1.4.0 510127e5, APK sha256 afb92a83....
Proton 11.0-2, DXVK 3.1.1-5, vkd3d-proton 3.0.1-452-2-g22307558, FEX 2611.1. 1280x720.
Average fps over 10 s after 2 s of warm-up, no shader cache, MangoHud off, no PANVK_BC variable. Spread is largest against smallest run.

| Test | v13, fps of each run | Spread | v14, fps of each run | Spread |
|---|---|---|---|---|
| D3D8 cube, 32-bit | 730 | one run | 1241 | one run |
| D3D9 cube, 32-bit | 686, 794, 648 | 22 % | 1122, 1245, 1272 | 13 % |
| D3D10 cube | 1198 | one run | 1220 | one run |
| D3D11 cube | 992, 1079, 1119 | 13 % | 1009, 1166, 1142 | 16 % |
| D3D8 scene | 253 | one run | 254 | one run |
| D3D9 scene | 597 | one run | 746 | one run |
| D3D10 scene | 154 | one run | 163 | one run |
| D3D11 scene, own count | 400, 401, 402 | 1 % | 434, 534, 534 | 23 % |
| SquidRoom, ARM64EC | 390, 414, 400 | 6 % | 323, 381, 379 | 18 % |
| SquidRoom, x64 | 390 | one run | 377 | one run |
| Gears | 652, 680, 679 | 4 % | 809, 838 | 4 % |
| Reserved resources | 1273 | one run | 1336 | one run |
| D3D11 feature levels | 1650 | one run | 2151 | one run |
| D3D12 feature levels | 677 | one run | 783 | one run |
| 12_0 scene | 191 | one run | 336, 342, 339 | 2 % |
| 12_1 scene | 212, 215, 214, 212, 214 | 1 % | 197, 197, 181 | 9 % |
| 12_2 scene | 589 | one run | 495 | one run |

- Thermal status 0 on v13 before and after every counted run of the 12_1 scene. Not recorded on v14. The GPU clock cannot be read on v13.
- 12_1 on v14 varies more than on v13. An earlier driver (git-b3879d113f) had 201 there on 2026-12-24 with the same component versions.
- The 12_0 scene on v13 has a 1 % low of 26 fps; the same stutter was seen on 2026-12-24.

### v12, Galaxy Tab SM-X926B, Mali-G720-Immortalis MC12

2026-12-26, Samsung Remote Test Lab, Android 15. PanPlay, components and settings as for v13 and v14 above.

| Test | fps of each run | Spread |
|---|---|---|
| D3D8 cube, 32-bit | 632 | one run |
| D3D9 cube, 32-bit | 615, 617, 617 | 0 % |
| D3D10 cube | 643 | one run |
| D3D11 cube | 624, 627, 644 | 3 % |
| D3D8 scene | 329 | one run |
| D3D9 scene | 599 | one run |
| D3D10 scene | 152 | one run |
| D3D11 scene, own count | 406, 398, 399 | 2 % |
| SquidRoom, ARM64EC | 344, 316, 316 | 9 % |
| SquidRoom, x64 | 299 | one run |
| Gears | 341, 357, 345 | 5 % |
| Reserved resources | 682 | one run |
| D3D11 feature levels | 1043 | one run |
| D3D12 feature levels | 514 | one run |
| 12_0 scene | 191, 185 | 3 % |
| 12_1 scene | 180, 183 | 2 % |
| 12_2 scene | 542 | one run |

- Battery 21 to 22 C, thermal status 0 after the last run.
- The 12_0 scene has a 1 % low of 25 fps in both runs, like v13.

### v9, Lenovo TB336FU, Mali-G57 MC2

2026-12-26, 07:11 to 07:19, battery 28 C, thermal status 0. The source does not name the APK, the component versions, or the window size.

| Test | Setting | fps of each run |
|---|---|---|
| 12_0 scene | no variable (*) | 22.7 (warm-up run), 22.7 |
| 12_0 scene | PANVK_OVERLAP_WAIT=0 | 22.4 |
| 12_0 scene | PANVK_OVERLAP=0 | 22.8, 22.9 |
| SquidRoom | no variable (*) | 35.2 (warm-up run), 35.2 |
| SquidRoom | PANVK_OVERLAP_WAIT=0 | 34.6 |
| SquidRoom | PANVK_OVERLAP=0 | 29.2 |

Source: `/var/tmp/panvk/rc-build/tablet-rc27/speed.jsonl`, `speed-table-final.txt`.

### v7, Galaxy A05 SM-A055F, Mali-G52 r1 MC2

2026-12-26, Samsung Remote Test Lab, Android 14. PanPlay, components and settings as for v13 and v14 above.

| Test | fps of each run | Spread |
|---|---|---|
| D3D9 cube, 32-bit | 55 | one run |
| D3D11 cube | 157 | one run |
| D3D9 scene | 38 | one run |
| D3D10 scene | 8.5 | one run |
| D3D11 scene, own count | 52 | one run |
| SquidRoom, ARM64EC | 3.3 | one run |
| Gears | 141 | one run |
| Reserved resources | 200 | one run |
| D3D11 feature levels | 371 | one run |
| D3D12 feature levels | 199 | one run |
| 12_0 scene | 1.85, 1.97 | 6 % |
| 12_1 scene | 7.27, 7.29 | 0 % |
| Placed BC program, exact / keep | 110 / 120 | one run each |

- git-0fd4d9ddda in the same session: 12_0 scene 1.87, 12_1 scene 7.32. No loss.
- Battery 23 to 26 C, thermal status 0 at every reading.

## 2. Test results

### Overview

The number behind a test is the start of its sha256.

| Test | v7 | v9 | v11 | v12 | v13 | v14 |
|---|---|---|---|---|---|---|
| wls_exec 36f25818, default | 29 of 30, see below | 29 of 30, see below | not run with this build | 30 of 30 | 30 of 30 | 30 of 30 |
| wls_exec, PANVK_WLS_BUDGET_MB=64 | 29 of 30, the same case | - | - | 30 of 30 | 30 of 30 | 30 of 30 |
| jmsync_exec, default | 33 of 33, twice | 33 of 33, twice | - | - | - | - |
| jmsync_exec, PANVK_OVERLAP=0 | 33 of 33 | 33 of 33 | - | - | - | - |
| fl12_0_exec a23cd45b | 50 of 50 | - | - | 50 of 50 | 50 of 50 | 50 of 50 |
| fl12_1_exec 9dbf80d5 | 46 of 46 | - | - | 46 of 46 | 46 of 46 | 46 of 46 |
| bc_alias 6a67c61f: E1, E2, K1, K9 | 0 fails | - | 0 fails | 0 fails | 0 fails | 0 fails |
| bc_alias, no variable (*) | 0 fails | - | 5 fails, see below | 0 fails | 0 fails | 0 fails |
| bc_alias10 095ddf14: E10, K10, K10V | 0 fails | - | 0 fails | 0 fails | 0 fails | 0 fails |
| bc6_split 0d5a714a: C1, C2, C3 | 0 fails | - | not run with this build | 0 fails | 0 fails | 0 fails |
| bcsign 7631e192, MODE=exact | 24 of 72 fail | - | 24 of 72 fail | 24 of 72 fail | 24 of 72 fail | 24 of 72 fail |
| bcsign, MODE=exact, SIGN_VIEWS=1 | 0 fails | - | 0 fails | 0 fails | 0 fails | 0 fails |
| bcsign, no variable | 24 of 72 fail | - | - | 48 of 72 fail | 48 of 72 fail | 48 of 72 fail |
| D3D12 placed BC textures 16f271af | PASS | PASS | - | PASS | PASS | PASS |
| PanProbe 1.4.0 49bbe675, driver imported | 49 of 49 | - | - | 49 of 49 | 49 of 49 | 49 of 49 |
| PanPlay cubes, SquidRoom, Gears, Reserved resources | PASS, without D3D8 and D3D10 cube | - (SquidRoom PASS) | - | PASS | PASS | PASS |
| D3D11 levels 10_0 to 11_1, D3D12 levels 11_0 to 12_1 | PASS | - | - | PASS | PASS | PASS |
| vkd3d tiled | PASS, 19049 checks, 7 skipped, 260 todo | - | - | PASS, 19049 checks, 7 skipped, 260 todo | PASS, 19049 checks, 7 skipped, 260 todo | the same |
| vkd3d ROV | PASS, 1599 checks | - | - | PASS, 1599 checks | PASS, 1599 checks | the same |
| vkd3d conservative | PASS, 53 checks, 2 skipped | - | - | PASS, 53 checks, 2 skipped | PASS, 53 checks, 2 skipped | the same |
| 12_0 scene | PASS | PASS | - | PASS | PASS | PASS |
| 12_1 scene | PASS | - | - | PASS | PASS | PASS |

- v9, wls_exec: `FAIL twice.simultaneous: p_WaitForFences(dev, 1, &fence, VK_TRUE, 20000000000ull) returned -4`. -4 is a lost device. The cause is not in the source.
- v7, wls_exec: the same fail in twice.simultaneous as on v9, with and without the budget, and with git-0fd4d9ddda too. Old.
- v7, jmsync_exec: with PANVK_OVERLAP_WAIT=0 24 of 33 fail.
- v7, bc_alias, mode spill (F1 to F6): F2 to F6 0 fails. F1, no variable: 3 fails, BC7 upload, part and copy, the same with git-0fd4d9ddda. Copies back to a buffer are approximate there, the sampled picture is right.
- v9, jmsync_exec: with PANVK_OVERLAP_WAIT=0 24 of 33 fail, with JMSYNC_NOBARRIER=1 26 of 33. Both switch off what the test checks.
- v11, bc_alias without a variable: all 5 fails are in the BC6H lines. The program chooses its picture and limits by PANVK_BC_BC6H, and without the variable it judges the ASTC form with the limit for exact. This will happen on v13 and v14 too with the new default.
- v11, bcsign with PANVK_BC_ALIAS=keep and without MODE=exact: 48 of 72 fail.
- bcsign without a variable on v12, v13 and v14: the lowmem mode is the default there, and the comparison images are lossy.

### Known failing checks in PanPlay, the same lines on v12, v13 and v14

12_2 scene: `FAIL level=12_2 reason=missing:raytracing_tier,mesh_shader_tier,variable_shading_rate_tier,conservative_rasterization_tier,tiled_resources_tier`. Mali does not offer these.
D3D12 feature level 12_2: UNSUPPORTED.

D3D8 scene, 5b8c7151, 36 features, 85 checks: 30 pass, 6 fail

```
BUMP_MAP_LUMINANCE FAIL moved, but not darker: known fault in DXVK 3.2.1
BUMP_MAP_MATRIX FAIL texbem: M01 and M10 change places: known fault in DXVK 3.2.1
COPIES FAIL CopyRects from memory: got 0xff112233, want 0xff00ff00
DXT_TEXTURES FAIL DXT1: got 0.262745, want 0.333333. Difference of 255: DXT1 67, DXT2 67, DXT3 67, DXT4 67, DXT5 67
POINT_SPRITES_PS_1.4 FAIL ps_1_4 gets the coordinate of the vertex: known fault in DXVK 3.2.1
TEXTURE_FORMATS FAIL X4R4G4B4: alpha is read from the X bits and is not 1: known fault in DXVK 3.2.1
```

D3D9 scene, 38d2073d, 37 features, 87 checks: 34 pass, 3 fail

```
10_BIT_VERTICES FAIL x, y, z are right, w is the top 2 bits and not 1: known fault in DXVK 3.2.1
DXT_TEXTURES FAIL DXT1: got 0.262745, want 0.333333. Difference of 255: DXT1 67, DXT3 67, DXT5 67, ATI2 12.8
POINT_SPRITES_PS_2 FAIL ps_2_0 gets the coordinate of the vertex: known fault in DXVK 3.2.1
```

D3D10 scene, 7707a974, 46 features, 105 checks: 41 pass, 3 fail, 1 known, 1 not offered

```
BC1_TO_BC5 DEVIATION textures compressed to save memory. Difference of 255: BC1 67, BC2 67, BC3 67, BC4 12.8, BC5 12.8, BC4 signed 10.8, BC5 signed 10.8
PIPELINE_STATISTICS FAIL GetData wants the 88 bytes of Direct3D 11, not 64: known fault in DXVK 3.2.1
PREDICATION NOT_OFFERED SetPredication is ignored: a stub in DXVK, not the driver
STREAM_OUT_LAYOUTS FAIL the second layout is taken for the first: known fault in DXVK 3.2.1
STREAM_OUT_STRIDE_0 FAIL the points do not go one behind the other into buffer 0: known fault in DXVK 3.2.1
```

D3D11 scene, bfb6124d, 50 features, 113 checks: 42 pass, 2 fail, 2 known, 4 not offered

```
10_BIT_XR_FORMAT NOT_OFFERED support 0x0, hr 0x80004005
BC1_TO_BC5 DEVIATION textures compressed to save memory. Difference of 255: BC1 67, BC2 67, BC3 67, BC4 12.8, BC5 12.8, BC4 signed 10.8, BC5 signed 10.8
BC6H_AND_BC7 FAIL BC6H: got 0.000255585, want 0.000254393
FORCED_SAMPLES_11_1 NOT_OFFERED ForcedSampleCount is accepted, but ignored with a target: coverage 1 of 4 samples
NESTED_QUERIES KNOWN_LIMIT statistics inside an occlusion query count wrong: 1024 samples for 1024, 3 vertices for 3, 0 pixel shader runs for 1024
PREDICATION NOT_OFFERED SetPredication is ignored: a stub in DXVK, not the driver
RESOURCE_MIN_LOD NOT_OFFERED SetResourceMinLOD is accepted, but ignored (a stub in DXVK)
SECOND_SO_STREAM FAIL stream 1: got 0, want 3
```

Moves with the last build (*): BC6H_AND_BC7. On v13 with PANVK_BC_BC6H=astc a newer scene (c91ae1ba) prints `BC6H inf % (got 1.14441e-05, want 0), BC6H signed 0 %`; what the built-in scene prints with astc is not measured.

BC7 was not visible in the built-in scene, because it stops at BC6H. Newer scene 8e81abaa on v12 and v13 (same numbers), no variable, which judges it as DEVIATION:

```
BC7 soft 1243/1408 mean 1.54 max 3 block 1.58, BC7 hard 1353/1408 mean 11 max 55 block 13, BC6H 84/128 mean 0.269 % max 1.14 % (got 0.00219727, want 0.00217247), BC6H signed 0/128 mean 0 % max 0 %
```

With PANVK_BC_AFRC=0: `BC7 soft 869/1408 mean 0.734 max 2 block 0.812, BC7 hard 1408/1408 mean 4.72 max 10 block 5.28`.

v7, 2026-12-26: the same failing checks in the D3D9, D3D10 and D3D11 scene; the D3D8 and 12_2 scene did not run. BC1 to BC3 are better there, because the GPU samples them itself:

```
D3D9  DXT_TEXTURES FAIL ATI2: got 0.834394, want 0.784314. Difference of 255: DXT1 1.03, DXT3 0.581, DXT5 0.581, ATI2 12.8
D3D10 and D3D11  BC1_TO_BC5 DEVIATION textures compressed to save memory. Difference of 255: BC1 1.03, BC2 0.581, BC3 0.581, BC4 12.8, BC5 12.8, BC4 signed 10.8, BC5 signed 10.8
```

v7, BC6H_AND_BC7 with PANVK_BC_BC6H_DECODE=fragment: no failure, `DEVIATION textures compressed to save memory. Difference of 255: BC7 10`. Newer scene 8e81abaa on v7, no variable: the BC6H and BC7 numbers of the line with PANVK_BC_AFRC=0 above.

## 3. Textures

### D3D12 program with placed BC textures, KB / lowest PSNR of level 0 in dB

v12, v13 and v14, equal on all three. "default" is without a variable (*); with the last build it becomes the column keep-astc.

| texture | exact KB / dB | keep KB / dB | default KB / dB | keep-astc KB / dB |
|---|---|---|---|---|
| 0 BC1          1024 | 2752 / 54.95 | 1408 / 39.99 | 1408 / 39.99 | 1408 / 39.99 |
| 1 BC3          1024 | 4160 / 57.05 | 2752 / 41.27 | 2752 / 41.27 | 2752 / 41.27 |
| 2 BC5          1024 | 4480 / 99.0 | 2752 / 46.59 | 2752 / 46.59 | 2752 / 46.59 |
| 3 BC4          1024 | 2304 / 99.0 | 1408 / 51.27 | 1408 / 51.27 | 1408 / 51.27 |
| 4 BC7          1024 | 2752 / 47.1 | 2752 / 47.1 | 2752 / 47.1 | 2752 / 47.1 |
| 5 BC6H         1024 | 7424 / 55.75 | 6848 / 55.75 | 6848 / 55.75 | 2752 / 48.98 |
| 6 BC5_TYPELESS  256 | 512 / 99.0 | 192 / 56.8 | 192 / 56.8 | 192 / 56.8 |
| 7 BC4_TYPELESS  256 | 320 / 99.0 | 128 / 43.54 | 128 / 43.54 | 128 / 43.54 |
| 8 BC1           256 | 192 / 51.32 | 128 / 37.29 | 128 / 37.29 | 128 / 37.29 |
| 9 BC3           256 | 320 / 52.45 | 192 / 38.52 | 192 / 38.52 | 192 / 38.52 |
| 10 BC7           256 | 192 / 40.47 | 192 / 40.47 | 192 / 40.47 | 192 / 40.47 |
| 11 BC6H          256 | 896 / 55.79 | 448 / 55.79 | 448 / 55.79 | 192 / 45.21 |
| 12 BC7_new      1024 | 2752 / 47.27 | 2752 / 47.27 | 2752 / 47.27 | 2752 / 47.27 |
| 13 BC1_copy     1024 | 2752 / 54.95 | 1408 / 39.99 | 1408 / 39.99 | 1408 / 39.99 |
| 14 BC5_copy     1024 | 4480 / 99.0 | 2752 / 46.59 | 2752 / 46.59 | 2752 / 46.59 |
| heap | 33536 / - | 23360 / - | 23360 / - | 19008 / - |

v9. "default" is without a variable (*); with the last build it becomes the column keep. That run also had PANVK_BC_BC6H=astc, so its two BC6H rows and the heap total apply only if astc is the BC6H default on v9 too; the source does not say so.

```
PSNR dB / size KB                   exact               keep            default
0 BC1          1024         99.0      704      99.0      704      99.0      704
1 BC3          1024         61.8     1408      61.8     1408      61.8     1408
2 BC5          1024         99.0     6848     46.59     2752      99.0     6848
3 BC4          1024         99.0     6208     51.27     1408      99.0     6208
4 BC7          1024         99.0     6848      99.0     6848      99.0     6848
5 BC6H         1024         99.0    12352     48.98     2752      99.0    12352
6 BC5_TYPELESS  256         99.0      448      56.8      192      99.0      448
7 BC4_TYPELESS  256         99.0      448     43.54      128      99.0      448
8 BC1           256         99.0       64      99.0       64      99.0       64
9 BC3           256        62.56      128     62.56      128     62.56      128
10 BC7           256        99.0      448      99.0      448      99.0      448
11 BC6H          256        99.0      832     45.21      192      99.0      832
12 BC7_new      1024        99.0     6848      99.0     6848      99.0     6848
13 BC1_copy     1024        99.0      704      99.0      704      99.0      704
14 BC5_copy     1024        99.0     6848     46.59     2752      99.0     6848
heap                                49728              25920              49728
== exact against keep
scene-030.bmp: psnr=54.98 dB largest_difference=10 of 255
scene-090.bmp: psnr=54.59 dB largest_difference=12 of 255
== exact against default
scene-030.bmp: psnr=inf dB largest_difference=0 of 255
scene-090.bmp: psnr=inf dB largest_difference=0 of 255
```

v7. "default" is without a variable (*); with the last build it becomes the column keep. Exact against keep: 55.4 and 55.2 dB for the whole picture, largest difference 7 and 8 of 255.

| texture | exact KB / dB | keep KB / dB | default KB / dB |
|---|---|---|---|
| 0 BC1          1024 | 704 / 99.0 | 704 / 99.0 | 704 / 99.0 |
| 1 BC3          1024 | 1408 / 61.8 | 1408 / 61.8 | 1408 / 61.8 |
| 2 BC5          1024 | 6848 / 99.0 | 2752 / 46.59 | 6848 / 99.0 |
| 3 BC4          1024 | 6208 / 99.0 | 1408 / 51.27 | 6208 / 99.0 |
| 4 BC7          1024 | 6848 / 99.0 | 6848 / 99.0 | 6848 / 99.0 |
| 5 BC6H         1024 | 12352 / 99.0 | 6848 / 55.75 | 12352 / 99.0 |
| 6 BC5_TYPELESS  256 | 448 / 99.0 | 192 / 56.8 | 448 / 99.0 |
| 7 BC4_TYPELESS  256 | 448 / 99.0 | 128 / 43.54 | 448 / 99.0 |
| 8 BC1           256 | 64 / 99.0 | 64 / 99.0 | 64 / 99.0 |
| 9 BC3           256 | 128 / 62.56 | 128 / 62.56 | 128 / 62.56 |
| 10 BC7           256 | 448 / 99.0 | 448 / 99.0 | 448 / 99.0 |
| 11 BC6H          256 | 832 / 99.0 | 448 / 55.79 | 832 / 99.0 |
| 12 BC7_new      1024 | 6848 / 99.0 | 6848 / 99.0 | 6848 / 99.0 |
| 13 BC1_copy     1024 | 704 / 99.0 | 704 / 99.0 | 704 / 99.0 |
| 14 BC5_copy     1024 | 6848 / 99.0 | 2752 / 46.59 | 6848 / 99.0 |
| heap | 49728 / - | 30272 / - | 49728 / - |

### bc_alias on v11, X6 Pro, Mali-G615 MC6, bits per texel / dB (the BC6H value is the error measure of the exact form where it is below 2)

| Format | exact | keep, BC6H=exact | keep, BC6H=astc (default on v11) |
|---|---|---|---|
| BC1_RGB_UNORM | 12.4 / 43.5 | 8.2 / 36.3 | 8.2 / 36.3 |
| BC1_RGBA_UNORM | 16.6 / 52.0 | 8.2 / 37.3 | 8.2 / 37.3 |
| BC2_UNORM | 20.6 / 45.1 | 16.4 / 37.1 | 16.4 / 37.1 |
| BC3_UNORM | 24.8 / 50.3 | 16.4 / 37.4 | 16.4 / 37.4 |
| BC4_UNORM | 17.2 / 60.1 | 8.2 / 46.9 | 8.2 / 46.9 |
| BC4_SNORM | 17.2 / 60.0 | 8.2 / 46.8 | 8.2 / 46.8 |
| BC5_UNORM | 33.0 / 60.0 | 16.4 / 46.9 | 16.4 / 46.9 |
| BC5_SNORM | 33.0 / 60.0 | 16.4 / 46.9 | 16.4 / 46.9 |
| BC6H_UFLOAT | 56.4 / 1.5 | 40.9 / 1.5 | 16.4 / 48.6 |
| BC6H_SFLOAT | 80.9 / 0.0 | 73.6 / 0.0 | 73.6 / 0.0 |
| BC7_UNORM | 16.5 / 41.1 | 16.5 / 41.1 | 16.5 / 41.1 |

### Upload times, bc_uptime c16b7a75, 2048x2048 with 12 levels, median GPU ms / bits per texel

v13:

| Format | exact, run 1 | exact, run 2 | keep | no variable (*) | keep, BC6H=astc |
|---|---|---|---|---|---|
| BC1 | 2.03 / 16.01 | 2.16 / 16.01 | 1.37 / 8.00 | 1.34 / 8.00 | 1.48 / 8.00 |
| BC3 | 3.37 / 24.02 | 3.38 / 24.02 | 1.55 / 16.01 | 1.49 / 16.01 | 1.55 / 16.01 |
| BC5 | 2.40 / 24.86 | 2.80 / 24.86 | 0.78 / 16.01 | 0.89 / 16.01 | 0.71 / 16.01 |
| BC6H | 5.73 / 41.17 | 5.61 / 41.17 | 1.69 / 40.01 | 1.73 / 40.01 | 10.20 / 16.01 |
| BC7 | 2.51 / 16.01 | 2.53 / 16.01 | 2.54 / 16.01 | 2.56 / 16.01 | 2.58 / 16.01 |

v14. The two exact runs differ by up to a factor of 2, so use the sizes and not small time differences:

| Format | exact, run 1 | exact, run 2 | keep | no variable (*) | keep, BC6H=astc |
|---|---|---|---|---|---|
| BC1 | 3.24 / 16.01 | 1.64 / 16.01 | 1.03 / 8.00 | 1.80 / 8.00 | 0.97 / 8.00 |
| BC3 | 4.38 / 24.02 | 4.31 / 24.02 | 1.64 / 16.01 | 1.95 / 16.01 | 1.42 / 16.01 |
| BC5 | 1.92 / 24.86 | 3.40 / 24.86 | 1.06 / 16.01 | 1.06 / 16.01 | 1.91 / 16.01 |
| BC6H | 5.33 / 41.17 | 4.60 / 41.17 | 1.46 / 40.01 | 1.60 / 40.01 | 8.25 / 16.01 |
| BC7 | 3.11 / 16.01 | 3.02 / 16.01 | 1.98 / 16.01 | 3.92 / 16.01 | 3.10 / 16.01 |

v11, 2026-12-25 to 26. No variable already means keep and BC6H=astc there, so the last build does not move it:

| Format | exact, run 1 | exact, run 2 | no variable | keep, BC6H=astc |
|---|---|---|---|---|
| BC1 | 3.86 / 16.01 | 3.46 / 16.01 | 2.15 / 8.00 | 2.46 / 8.00 |
| BC3 | 3.90 / 24.02 | 4.33 / 24.02 | 2.23 / 16.01 | 2.60 / 16.01 |
| BC5 | 4.53 / 24.86 | 3.99 / 24.86 | 1.91 / 16.01 | 2.11 / 16.01 |
| BC6H | 5.54 / 41.17 | 5.70 / 41.17 | 12.86 / 16.01 | 12.82 / 16.01 |
| BC7 | 4.23 / 16.01 | 4.49 / 16.01 | 3.94 / 16.01 | 4.58 / 16.01 |

v12. Only two of the five runs, the device dropped out of adb before the others:

| Format | exact, one run | keep |
|---|---|---|
| BC1 | 3.12 / 16.01 | 2.52 / 8.00 |
| BC3 | 3.64 / 24.02 | 2.91 / 16.01 |
| BC5 | 3.83 / 24.86 | 1.09 / 16.01 |
| BC6H | 5.12 / 41.17 | 2.47 / 40.01 |
| BC7 | 3.23 / 16.01 | 3.47 / 16.01 |

v7:

| Format | exact, run 1 | exact, run 2 | keep | keep / mean of exact |
|---|---|---|---|---|
| BC1 | 1.57 / 4.00 | 1.62 / 4.00 | 1.62 / 4.00 | 1.02 |
| BC3 | 2.98 / 8.00 | 2.88 / 8.00 | 3.00 / 8.00 | 1.02 |
| BC5 | 16.37 / 40.01 | 16.50 / 40.01 | 6.59 / 16.01 | 0.40 |
| BC6H | 25.10 / 72.01 | 24.99 / 72.01 | 17.90 / 40.01 | 0.71 |
| BC7 | 13.28 / 40.01 | 13.25 / 40.01 | 13.33 / 40.01 | 1.00 |

### T1, BC6H upload, 2048x2048, median GPU ms

| Device | exact, before and after | ASTC | ASTC, one partition | Test |
|---|---|---|---|---|
| v11 | 3.53, 3.63 | 14.43 | 10.12 | bc6_split2 c61676ce, 3 runs, empty shader cache |
| v11 | 4.15, 3.37 | 14.46 | 9.01 | the same command again, filled shader cache |
| v12 | 2.81, 3.32 | 11.36, slowest 13.04 | 5.18 | bc6_split 0d5a714a, 10 runs |
| v13 | 2.08, 2.00 | 11.64, slowest 12.29 | 7.34 | bc6_split 0d5a714a, 10 runs |
| v14 | 2.59, 2.14 | 8.87, slowest 11.20 | 4.93 | bc6_split 0d5a714a, 10 runs |
| v7 | 61.19, 59.26 | 335.94, slowest 337.57 | 143.82 | bc6_split 0d5a714a, 10 runs |
| v7, BC6H_DECODE=fragment | 58.76, 58.39 | - | - | bc6_split 0d5a714a, 10 runs, 72 in place of 32 bits per texel |

BC6H as ASTC against the exact decode on v12 and v13: 46.07 dB, lowest block 21.2 dB, 0.128 % of the blocks below 30 dB.

## 4. Settings

Each table names its settings. "No variable" means no PANVK_BC variable at all.
Direct tests set MESA_SHADER_CACHE_DIR to their own folder. PanPlay runs have MESA_SHADER_CACHE_DISABLE=true, VKD3D_SHADER_CACHE_PATH=0 and DISABLE_MANGOHUD=1.

## 5. Gaps

- v6, v10: nothing measured with git-34a57998b5.
- v7: D3D8 cube and scene, D3D10 cube, SquidRoom x64, 12_2 scene, upload times without a variable and with keep and BC6H=astc, a second run of all tests except the 12_0 and 12_1 scene.
- v9: PanProbe, bcsign, bc_alias10 E10 and K10V, bc6_split C1 to C3, upload times, T1, and all PanPlay tests except the 12_0, 12_1 and D3D11 scenes, SquidRoom and the placed BC program. K1, K9, K10, E1, E2, fl12_0_exec, fl12_1_exec, the 12_1 scene and the D3D11 scene ran only with the final driver git-521d5e60aa, see the section below.
- v11: all PanPlay tests and all speed, PanProbe, the placed BC program, wls_exec, fl12_0_exec, fl12_1_exec.
- v12: upload times without a variable, with keep and BC6H=astc, and a second exact run.
- v12, v13 and v14: Bindless Sponza (a download of 123,877,444 bytes), the other processor variants of the built-in tests, speed with PANVK_BC_BC6H=astc, games. v14 also: the newer D3D11 scenes.
- Memory use, power and long runs on every device.

## v9 with the final driver git-521d5e60aa

2026-12-26, Lenovo TB336FU, Mali-G57 MC2, PanPlay 1.4.0 dcf22c8b. On v9 PANVK_BC_ALIAS=keep is the default of this build. One run each.

- Direct, no variable: jmsync_exec 33 of 33, fl12_0_exec 50 of 50, fl12_1_exec 46 of 46, wls_exec 29 of 29 without twice.simultaneous.
- bc_alias K1, K9, E1, E2 and bc_alias10 K10: 0 fails. K1, K9 and K10 also without PANVK_BC_ALIAS: 0 fails.
- Placed BC program, heap: no variable 30272 KB, keep 30272 KB, keep with BC6H=astc 25920 KB, exact 49728 KB. All PASS. BC6H stays exact on v9 without a variable.
- 12_0 scene PASS 22.6 fps, 12_1 scene PASS 17.6 fps, SquidRoom PASS 34.9 fps.
- D3D11 scene: 42 pass, 1 fail (SECOND_SO_STREAM), 3 known, 4 not offered, 77.1 fps. BC6H_AND_BC7 is a DEVIATION, not a failure.
- Not run: PanProbe.

## Sources

- v12: `device-runs/2026-12-26-rtl-v12-sm-x926b-34a57998b5/`
- v13: `device-runs/2026-12-26-rtl-v13-sm-x930-34a57998b5/`
- v14: `device-runs/2026-12-26-rtl-v14-sm-x940-34a57998b5/`
- v9: `/var/tmp/panvk/rc-build/tablet-rc27/`
- v7: `device-runs/2026-12-26-rtl-v7-sm-a055f-34a57998b5/`
- v11: `/var/tmp/panvk/x6pro-logs/2026-12-25-night/`, files f-*.txt, c-T3.txt and c-T4.txt
- v9, final driver: `device-runs/2026-12-26-usb-v9-tb336fu-521d5e60aa/`
