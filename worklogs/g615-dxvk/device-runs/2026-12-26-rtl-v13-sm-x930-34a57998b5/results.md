# Driver git-34a57998b5 on v13, SM-X930, Samsung Remote Test Lab, 2026-12-26

Device: Galaxy Tab SM-X930, MT6991, Android 17, Mali-G925-Immortalis MC12, v13, id 0xd8300015.
Driver: drv-27-34a57998b5.so, sha256 8288e2e85a54bbf097bc543fbb79078924c466160cc58abe2ffd2839d236d9ee.
PanPlay 1.4.0 510127e5, sha256 afb92a831f0ee315...; PanProbe 1.4.0 49bbe675, sha256 45e20b50cc129124....
PanPlay components: Proton 11.0-2, DXVK 3.1.1-5, vkd3d-proton 3.0.1-452-2-g22307558, FEX 2611.1.
Window 1280x720. No shader cache, MangoHud off. The GPU clock cannot be read on this device.

## Direct tests

| Test | Result |
|---|---|
| E10, K10, K10V, K1, K9, E1, E2, K1 without variables | 0 fails each |
| C1, BC6H as ASTC | PASS, 46.07 dB, lowest block 21.2 dB, 0.128 % of the blocks below 30 dB |
| C2, one partition | PASS, 43.85 dB, lowest block 15.8 dB, 0.562 % below 30 dB |
| C3, exact | PASS, 63.87 dB, lowest block 55.7 dB |
| C4, built-in fault | 2 fails, as it must |
| T1, BC6H upload, 2048x2048 | exact 2.08 and 2.00 ms, ASTC 11.64 ms (slowest 12.29), one partition 7.34 ms |
| bcsign, PANVK_BC_MODE=exact | 24 of 72 fail, 0 with PANVK_BC_SIGN_VIEWS=1, as expected |
| bcsign, no variable | 48 of 72 fail; the driver log names lowmem as the default mode |
| wls_exec, default and PANVK_WLS_BUDGET_MB=64 | 30 of 30 |
| fl12_0_exec, fl12_1_exec | 50 of 50, 46 of 46 |
| PanProbe, driver as imported file, uploadDryRun | 49 of 49 |

ASTC HDR is there: BC6H as ASTC takes 8 bits per texel in C1 and the pictures are right. T1 stays below the limit of 15 ms.

## Placed BC textures in D3D12 (KB / lowest PSNR of level 0 in dB)

PASS with failed_checks=0 in all four runs. The table is equal to the one of v14. No variable gives the same pictures as keep.
Exact against keep: 42.4 dB for the whole picture, largest difference 38 of 255; no visible fault side by side.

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

## All built-in tests of PanPlay

ARM64EC variant if nothing else is written. One picture per test was looked at in reduced size, no fault seen; the ROV and conservative tests have none, the tiled test shows black.

| Test | Result | fps, each run |
|---|---|---|
| Cube D3D8, 32-bit | PASS | 730 |
| D3D8 3D scene | FAIL: 30 pass, 6 fail, 0 known, 0 not offered. Failed: BUMP_MAP_LUMINANCE, BUMP_MAP_MATRIX, POINT_SPRITES_PS_1.4, TEXTURE_FORMATS, DXT_TEXTURES, COPIES | 253 |
| Cube D3D9, 32-bit | PASS | 686, 794, 648 |
| D3D9 3D scene | FAIL: 34 pass, 3 fail, 0 known, 0 not offered. Failed: 10_BIT_VERTICES, POINT_SPRITES_PS_2, DXT_TEXTURES | 597 |
| Cube D3D10 | PASS | 1198 |
| D3D10 3D scene | FAIL: 41 pass, 3 fail, 1 known, 1 not offered. Failed: STREAM_OUT_STRIDE_0, STREAM_OUT_LAYOUTS, PIPELINE_STATISTICS | 154 |
| Cube D3D11 | PASS | 992, 1079, 1119 |
| D3D11 3D scene | FAIL: 42 pass, 2 fail, 2 known, 4 not offered. Failed: SECOND_SO_STREAM, BC6H_AND_BC7 | 402, 403, 404 |
| D3D11 feature levels | PASS, 10_0=PASS 10_1=PASS 11_0=PASS 11_1=PASS | 1650 |
| D3D12 SquidRoom | PASS | 390, 414, 400 |
| D3D12 SquidRoom, x86-64 | PASS | 390 |
| D3D12 Gears | PASS | 652, 680, 679 |
| D3D12 feature levels | PASS, 11_0=PASS 11_1=PASS 12_0=PASS 12_1=PASS 12_2=UNSUPPORTED | 677 |
| D3D12 Reserved resources, 12_0 | PASS | 1273 |
| Tiled tests, 12_0 | PASS: 19049 checks, 0 failures, 7 skipped, 260 todo | no picture |
| 3D island, 12_0 | PASS | 191 |
| ROV tests, 12_1 | PASS: 1599 checks, 0 failures, 0 skipped, 0 todo | no picture |
| Conservative raster tests, 12_1 | PASS: 53 checks, 0 failures, 2 skipped, 0 todo | no picture |
| 3D glass and voxels, 12_1 | PASS | 212, 215, 214, 212, 214 |
| 3D Ultimate test, 12_2 | FAIL, expected: missing:raytracing_tier, mesh_shader_tier, variable_shading_rate_tier, conservative_rasterization_tier, tiled_resources_tier | 589 |
| Bindless Sponza, 12_0 | not run, needs a download of 123,877,444 bytes in the app | - |

All failing and known checks of the four scenes are the same lines with the same numbers as on v14.
Not run, other processor variants of the same tests:
- 64-bit (x86-64): the four cubes, D3D11 and D3D12 feature levels, Gears, Reserved resources, the three vkd3d tests, 12_0, 12_1 and 12_2 scenes.
- 32-bit: cubes D3D10 and D3D11. ARM64EC: cubes D3D8 and D3D9.

## BC7 in the D3D11 scene, difference in steps of 255

The built-in scene stops at its first BC6H difference and says nothing about BC7. Newer versions of the scene judge all texels.

| Setting | BC7 |
|---|---|
| no variable | 55 |
| PANVK_BC_ALIAS=exact | 55 |
| PANVK_BC_MODE=exact | 55 |
| PANVK_BC_AFRC=0 | 10 |
| PANVK_BC_AFRC=0 PANVK_BC_MODE=exact | 0 |
| git-0fd4d9ddda, no variable | 55 |

So the difference is not new. It comes with the AFRC form of BC7; the decoding itself is right.
Scene 8e81abaa, no variable: BC7 soft 1243/1408 mean 1.54 max 3 block 1.58, BC7 hard 1353/1408 mean 11 max 55 block 13.
Scene 8e81abaa, PANVK_BC_AFRC=0: BC7 soft 869/1408 mean 0.734 max 2 block 0.812, BC7 hard 1408/1408 mean 4.72 max 10 block 5.28.
BC6H: unsigned 84/128 mean 0.269 % max 1.14 %, signed 0/128. With PANVK_BC_BC6H=astc scene c91ae1ba prints "BC6H inf % (got 1.14441e-05, want 0)", signed 0 %.

## Speed against 26.3.1 (git-795ca7ff3e), fps in the 10 s window, order old, new, new, old

| Test | 27.0.0 | 26.3.1 |
|---|---|---|
| SquidRoom | 414, 400 | 252, 244 |
| D3D11 scene, own count | 401, 402 | device lost in both runs |
| D3D11 cube | 1079, 1119 | 860, 991 |
| D3D9 cube | 794, 648 | 523, 516 |
| Gears | 680, 679 | 459, 429 |

With 26.3.1 the D3D11 scene ends with VK_ERROR_DEVICE_LOST (Present 0x887a0007).

## 12_1 scene against git-0fd4d9ddda, alternating, after one uncounted run each

| Driver | fps |
|---|---|
| git-34a57998b5 | 213.8, 212.2, 214.2 |
| git-0fd4d9ddda | 214.4, 214.0, 215.1 |

No loss: 0.5 % apart, about the size of the spread. Thermal status 0 before and after each run.

## Upload times, 2048x2048 with 12 levels, median GPU ms / bits per texel

| Format | exact, run 1 | exact, run 2 | keep | no variable | keep, BC6H=astc |
|---|---|---|---|---|---|
| BC1 | 2.03 / 16.01 | 2.16 / 16.01 | 1.37 / 8.00 | 1.34 / 8.00 | 1.48 / 8.00 |
| BC3 | 3.37 / 24.02 | 3.38 / 24.02 | 1.55 / 16.01 | 1.49 / 16.01 | 1.55 / 16.01 |
| BC5 | 2.40 / 24.86 | 2.80 / 24.86 | 0.78 / 16.01 | 0.89 / 16.01 | 0.71 / 16.01 |
| BC6H | 5.73 / 41.17 | 5.61 / 41.17 | 1.69 / 40.01 | 1.73 / 40.01 | 10.20 / 16.01 |
| BC7 | 2.51 / 16.01 | 2.53 / 16.01 | 2.54 / 16.01 | 2.56 / 16.01 | 2.58 / 16.01 |

0 fails in all five runs.

## Log of the runs

- 07:33:06 07:24 to about 07:32: device gone from adb during a chmod (error: closed), user connected it again; files still there, sums checked
- 07:33:08 00-start: exit 0, 1 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t` RESULT PASS
- 07:33:22 E10: exit 0, 3 s, driver ok, `PANVK_BC_ALIAS=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v13t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v13t` BC_alias-mutable_FAILS=0
- 07:33:24 K10: exit 0, 3 s, driver ok, `PANVK_BC_ALIAS=keep MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v13t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v13t` BC_alias-mutable_FAILS=0
- 07:33:27 K10V: exit 0, 3 s, driver ok, `PANVK_BC_ALIAS=keep PANVK_BC_SIGN_VIEWS=1 MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v13t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v13t` BC_alias-mutable_FAILS=0
- 07:33:35 K1: exit 0, 8 s, driver ok, `PANVK_BC_ALIAS=keep MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v13t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v13t` BC_alias_FAILS=0
- 07:33:43 K9: exit 0, 8 s, driver ok, `PANVK_BC_ALIAS=keep PANVK_BC_BC6H=astc MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v13t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v13t` BC_alias_FAILS=0
- 07:33:51 E1: exit 0, 7 s, driver ok, `PANVK_BC_ALIAS=exact PANVK_BC_BC6H=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v13t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v13t` BC_alias_FAILS=0
- 07:33:55 E2: exit 0, 4 s, driver ok, `PANVK_BC_ALIAS=exact PANVK_BC_BC6H=exact PANVK_BC_MODE=lowmem MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v13t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v13t` BC_stale_FAILS=0
- 07:34:02 K1-novar: exit 0, 7 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v13t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v13t` BC_alias_FAILS=0
- 07:34:06 C1: exit 0, 4 s, driver ok, `PANVK_BC_BC6H=astc MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t PANVK_BC_RAW_DIR=/data/local/tmp/v13t` BC6_split_FAILS=0
- 07:34:10 C2: exit 0, 4 s, driver ok, `PANVK_BC_BC6H=astc PANVK_BC_BC6H_2P=0 MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t PANVK_BC_RAW_DIR=/data/local/tmp/v13t` BC6_split_FAILS=0
- 07:34:13 C3: exit 0, 4 s, driver ok, `PANVK_BC_BC6H=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t PANVK_BC_RAW_DIR=/data/local/tmp/v13t` BC6_split_FAILS=0
- 07:34:17 C4: exit 1, 4 s, driver ok, `PANVK_BC_BC6H=astc FAULT=2 MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t PANVK_BC_RAW_DIR=/data/local/tmp/v13t` BC6_split_FAILS=2
- 07:34:39 T1: exit 0, 22 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t PANVK_BC_RAW_DIR=/data/local/tmp/v13t` RATIO astc, one partition to exact: gpu 3.60, all 2.66
- 07:34:47 bcsign-novar-modeexact: exit 1, 1 s, driver ok, `PANVK_BC_MODE=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t MESA_LOG=file` BCSIGN_CASES=72 BCSIGN_FAILS=24
- 07:34:48 bcsign-views1-modeexact: exit 0, 1 s, driver ok, `PANVK_BC_SIGN_VIEWS=1 PANVK_BC_MODE=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t MESA_LOG=file` BCSIGN_CASES=72 BCSIGN_FAILS=0
- 07:34:49 bcsign-novar: exit 1, 1 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t MESA_LOG=file` BCSIGN_CASES=72 BCSIGN_FAILS=48
- 07:35:18 wls-default: exit 0, 29 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t` RESULT PASS
- 07:35:48 wls-budget64: exit 0, 30 s, driver ok, `PANVK_WLS_BUDGET_MB=64 MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t` RESULT PASS
- 07:36:05 fl12_0_exec: exit 0, 7 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t` RESULT PASS
- 07:36:07 fl12_1_exec: exit 0, 2 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t` RESULT PASS
- 07:53:01 PanPlay 1.4.0 510127e5 installed (sha256 afb92a83..., debuggable), it was not on the device before
- 07:54:37 PanPlay bcplaced-exact bcp_exact [bcp-exact]: ok  fps 671.2191872085276 1%low None git ['git-34a57998b5'] | BCPLACED: PASS placed failed_checks=0 frames=15919 adapter="Mali-G925-Immortalis MC12"
- 07:55:27 PanPlay bcplaced-keep bcp_keep [bcp-keep]: ok  fps 678.4287616511318 1%low None git ['git-34a57998b5'] | BCPLACED: PASS placed failed_checks=0 frames=15701 adapter="Mali-G925-Immortalis MC12"
- 07:56:37 PanPlay bcplaced-default bcp_default [bcp-default]: ok  fps 697.380106571936 1%low None git ['git-34a57998b5'] | BCPLACED: PASS placed failed_checks=0 frames=16201 adapter="Mali-G925-Immortalis MC12"
- 07:57:30 PanPlay bcplaced-keep-astc bcp_keep_astc [bcp-keep-astc]: ok  fps 717.4419895636727 1%low None git ['git-34a57998b5'] | BCPLACED: PASS placed failed_checks=0 frames=16513 adapter="Mali-G925-Immortalis MC12"
- 07:58:05 bcplaced pictures: exact and keep look right side by side; table equal to v14, no variable equal to keep
- 07:58:38 PanPlay fl12_0 fl12_0 [final]: ok  fps 191.42825582679774 1%low None git ['git-34a57998b5'] | FL12: PASS level=12_0 checks=4 frames=2607 secs=14.0 fps=187.4 low1=25.9 gpu_ms=3.11 startup=0.9 adapter="Mali-G925-Immortalis MC12"
- 07:59:09 PanPlay fl12_1 fl12_1 [final]: ok  fps 212.4972302237979 1%low None git ['git-34a57998b5'] | FL12: PASS level=12_1 checks=4 frames=2996 secs=14.0 fps=214.3 low1=118.5 gpu_ms=4.12 startup=1.1 rov_control=race adapter="Mali-G925-Immortalis MC12"
- 07:59:39 PanPlay d3d12 d3d12 [final]: ok  fps 389.88689288090484 1%low None git ['git-34a57998b5'] | DX12: PASS test=d3d12-multithreading frames=5410 secs=14.0 fps=386.4 startup=1.0
- 08:00:08 PanPlay d3d11scene d3d11scene [final]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5554 secs=14.8 fps=399.9 low1=160.6 gpu_ms=1.53 startup=2.0 driver="35.0.65535.65535" adapter="Mali-G925-Immortalis MC12" fps 402.1257750221435 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5554 secs=14.8 fps=399.9 low1=160.6 gpu_ms=1.53 startup=2.0 driver="35.0.65535.65
- 08:00:37 PanPlay d3d11 d3d11 [final]: ok  fps 992.4486396446418 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d11 frames=13906 (check pixels)
- 08:01:06 PanPlay d3d9_uncapped d3d9_uncapped [final]: ok  fps 685.904550499445 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d9 frames=9439 (check pixels)
- 08:01:34 PanPlay d3d12gears d3d12gears [final]: ok  fps 651.7539964476022 1%low None git ['git-34a57998b5'] | DX12: PASS test=vkd3d-gears frames=9653 secs=14.0 fps=689.4 startup=0.7
- 08:02:03 PanPlay d3d8scene d3d8scene [final]: fail test failed: DXSCENE: FAIL api=d3d8 level=ps1.4 reason=BUMP_MAP_LUMINANCE,BUMP_MAP_MATRIX,POINT_SPRITES_PS_1.4,TEXTURE_FORMATS,DXT_TEXTURES,COPIES features=36 pass=30 fail=6 known=0 not_offered=0 checks=85 frames=4149 secs=14.7 fps=302.6 low1=153.5 gpu_ms=0.00 startup=3.1 driver="32767.65535.65535.65535" adapter="AMD Radeon RX 6700 XT" fps 252.79098043550349 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d8 level=ps1.4 reason=BUMP_MAP_LUMINANCE,BUMP_MAP_MATRIX,POINT_SPRITES_PS_1.4,TEXTURE_FORMATS,DXT_TEXTURES,COPIES features=36 pass=30 fail=6 known=0 not_offered=0 checks=85 frames=4149 secs=14.7 fps=3
- 08:02:32 PanPlay d3d9scene d3d9scene [final]: fail test failed: DXSCENE: FAIL api=d3d9 level=sm3 reason=10_BIT_VERTICES,POINT_SPRITES_PS_2,DXT_TEXTURES features=37 pass=34 fail=3 known=0 not_offered=0 checks=87 frames=8108 secs=14.5 fps=584.2 low1=181.0 gpu_ms=1.02 startup=1.7 driver="32767.65535.65535.65535" adapter="AMD Radeon RX 6700 XT" fps 596.6489125610298 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d9 level=sm3 reason=10_BIT_VERTICES,POINT_SPRITES_PS_2,DXT_TEXTURES features=37 pass=34 fail=3 known=0 not_offered=0 checks=87 frames=8108 secs=14.5 fps=584.2 low1=181.0 gpu_ms=1.02 startup=1.7 driver
- 08:03:02 PanPlay d3d10scene d3d10scene [final]: fail test failed: DXSCENE: FAIL api=d3d10 level=10_1 reason=STREAM_OUT_STRIDE_0,STREAM_OUT_LAYOUTS,PIPELINE_STATISTICS features=46 pass=41 fail=3 known=1 not_offered=1 checks=105 frames=2128 secs=14.6 fps=154.4 low1=106.7 gpu_ms=5.40 startup=1.8 driver="35.0.65535.65535" adapter="Mali-G925-Immortalis MC12" fps 153.5393818544367 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d10 level=10_1 reason=STREAM_OUT_STRIDE_0,STREAM_OUT_LAYOUTS,PIPELINE_STATISTICS features=46 pass=41 fail=3 known=1 not_offered=1 checks=105 frames=2128 secs=14.6 fps=154.4 low1=106.7 gpu_ms=5.40 star
- 08:03:31 PanPlay fl12_2 fl12_2 [final]: fail test failed: FL12: FAIL level=12_2 reason=missing:raytracing_tier,mesh_shader_tier,variable_shading_rate_tier,conservative_rasterization_tier,tiled_resources_tier checks=4 frames=8202 secs=14.0 fps=586.1 low1=193.4 gpu_ms=1.19 startup=0.9 adapter="Mali-G925-Immortalis MC12" fps 589.214380825566 1%low None git ['git-34a57998b5'] | FL12: FAIL level=12_2 reason=missing:raytracing_tier,mesh_shader_tier,variable_shading_rate_tier,conservative_rasterization_tier,tiled_resources_tier checks=4 frames=8202 secs=14.0 fps=586.1 low1=193.4 gpu_ms=1.19 startu
- 08:03:43 PanPlay vkd3drov vkd3drov [final]: ok  fps None 1%low None git [] | DX12: PASS test=vkd3d-rov tests=2 checks=1599 failures=0 skipped=0 todo=0 bugs=0
- 08:04:06 PanPlay vkd3dtiled vkd3dtiled [final]: ok  fps None 1%low None git [] | DX12: PASS test=vkd3d-tiled tests=14 checks=19049 failures=0 skipped=7 todo=260 bugs=0
- 08:04:18 PanPlay vkd3dcons vkd3dcons [final]: ok  fps None 1%low None git [] | DX12: PASS test=vkd3d-conservative tests=2 checks=53 failures=0 skipped=2 todo=0 bugs=0
- 08:04:53 PanPlay d3d12tiled d3d12tiled [final]: ok  fps 1272.6768069279449 1%low None git ['git-34a57998b5'] | DX12: PASS test=d3d12-reserved-resources frames=17929 secs=14.0 fps=1280.5 startup=0.8
- 08:05:16 PanPlay d3d12fl_all d3d12fl_all [final]: ok  fps 677.2151898734177 1%low None git ['git-34a57998b5'] | -
- 08:05:40 PanPlay d3d11fl_all d3d11fl_all [final]: ok  fps 1649.8748957464554 1%low None git ['git-34a57998b5'] | -
- 08:06:08 PanPlay d3d10 d3d10 [final]: ok  fps 1198.00111049417 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d10 frames=16485 (check pixels)
- 08:06:37 PanPlay d3d8_uncapped d3d8_uncapped [final]: ok  fps 730.483064963909 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d8 frames=9893 (check pixels)
- 08:07:07 PanPlay d3d12x64 d3d12x64 [final]: ok  fps 389.88128259181184 1%low None git ['git-34a57998b5'] | DX12: PASS test=d3d12-multithreading frames=5418 secs=14.0 fps=386.8 startup=1.0
- 08:07:55 PanPlay scenebc6h-novar scenebc6h [b6def]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5523 secs=14.8 fps=397.7 low1=186.7 gpu_ms=1.54 startup=2.0 driver="35.0.65535.65535" adapter="Mali-G925-Immortalis MC12" fps 400.88642659279776 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5523 secs=14.8 fps=397.7 low1=186.7 gpu_ms=1.54 startup=2.0 driver="35.0.65535.65
- 08:08:25 PanPlay scenebc6h-astc scenebc6h [b6astc]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5497 secs=14.8 fps=395.8 low1=202.8 gpu_ms=1.55 startup=2.5 driver="35.0.65535.65535" adapter="Mali-G925-Immortalis MC12" fps 401.3084941228654 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5497 secs=14.8 fps=395.8 low1=202.8 gpu_ms=1.55 startup=2.5 driver="35.0.65535.65
- 08:09:17 PanPlay scenebc6h-bcmode-exact scenebc6h [b7exact]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5531 secs=14.8 fps=397.8 low1=190.3 gpu_ms=1.53 startup=2.0 driver="35.0.65535.65535" adapter="Mali-G925-Immortalis MC12" fps 403.85681037348996 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5531 secs=14.8 fps=397.8 low1=190.3 gpu_ms=1.53 startup=2.0 driver="35.0.65535.65
- 08:09:46 PanPlay scenebc6h-afrc0 scenebc6h [b7noafrc]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM features=50 pass=42 fail=1 known=3 not_offered=4 checks=113 frames=5462 secs=14.7 fps=393.4 low1=189.3 gpu_ms=1.56 startup=2.2 driver="35.0.65535.65535" adapter="Mali-G925-Immortalis MC12" fps 399.97782213351076 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM features=50 pass=42 fail=1 known=3 not_offered=4 checks=113 frames=5462 secs=14.7 fps=393.4 low1=189.3 gpu_ms=1.56 startup=2.2 driver="35.0.65535.65535" adapter=
- 08:11:45 PanPlay scenebc6h-alias-exact scenebc6h [b7alias]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5498 secs=14.8 fps=395.8 low1=175.1 gpu_ms=1.55 startup=2.1 driver="35.0.65535.65535" adapter="Mali-G925-Immortalis MC12" fps 402.9255319148936 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5498 secs=14.8 fps=395.8 low1=175.1 gpu_ms=1.55 startup=2.1 driver="35.0.65535.65
- 08:12:15 PanPlay scenebc6h-0fd4d9ddda scenebc6h [b7prev]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5494 secs=14.8 fps=395.5 low1=210.1 gpu_ms=1.55 startup=1.9 driver="35.0.65535.65535" adapter="Mali-G925-Immortalis MC12" fps 398.60372340425533 1%low None git ['git-0fd4d9ddda'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5494 secs=14.8 fps=395.5 low1=210.1 gpu_ms=1.55 startup=1.9 driver="35.0.65535.65
- 08:12:45 PanPlay scenebc6h-afrc0-modeexact scenebc6h [b7both]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM features=50 pass=42 fail=1 known=3 not_offered=4 checks=113 frames=5595 secs=14.5 fps=402.6 low1=198.5 gpu_ms=1.50 startup=1.8 driver="35.0.65535.65535" adapter="Mali-G925-Immortalis MC12" fps 406.25346490741765 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM features=50 pass=42 fail=1 known=3 not_offered=4 checks=113 frames=5595 secs=14.5 fps=402.6 low1=198.5 gpu_ms=1.50 startup=1.8 driver="35.0.65535.65535" adapter=
- 08:13:31 PanPlay ab121-warm-new fl12_1 [new]: ok  fps 214.8402839396628 1%low None git ['git-34a57998b5'] | FL12: PASS level=12_1 checks=4 frames=3041 secs=14.0 fps=217.5 low1=121.4 gpu_ms=4.06 startup=1.0 rov_control=race adapter="Mali-G925-Immortalis MC12"
- 08:13:31 thermal ab121-warm-new: before 0 AP=34.6 BAT=23.2 SKIN=30.3 AP=34.2, after 0 AP=34.6 BAT=23.2 SKIN=30.3 AP=35.9
- 08:14:00 PanPlay ab121-warm-prev fl12_1 [prev]: ok  fps 211.99689544295376 1%low None git ['git-0fd4d9ddda'] | FL12: PASS level=12_1 checks=4 frames=2991 secs=14.0 fps=213.9 low1=119.4 gpu_ms=4.14 startup=1.0 rov_control=race adapter="Mali-G925-Immortalis MC12"
- 08:14:01 thermal ab121-warm-prev: before 0 AP=34.6 BAT=23.2 SKIN=30.3 AP=35.9, after 0 AP=34.6 BAT=23.2 SKIN=30.3 AP=36.4
- 08:14:30 PanPlay ab121-1-prev fl12_1 [prev]: ok  fps 214.43595704638548 1%low None git ['git-0fd4d9ddda'] | FL12: PASS level=12_1 checks=4 frames=3004 secs=14.0 fps=214.8 low1=113.3 gpu_ms=4.12 startup=1.0 rov_control=race adapter="Mali-G925-Immortalis MC12"
- 08:14:30 thermal ab121-1-prev: before 0 AP=34.6 BAT=23.2 SKIN=30.3 AP=36.4, after 0 AP=34.6 BAT=23.2 SKIN=30.3 AP=36.8
- 08:14:59 PanPlay ab121-1-new fl12_1 [new]: ok  fps 213.8106849922412 1%low None git ['git-34a57998b5'] | FL12: PASS level=12_1 checks=4 frames=3005 secs=14.0 fps=214.9 low1=130.7 gpu_ms=4.12 startup=1.0 rov_control=race adapter="Mali-G925-Immortalis MC12"
- 08:15:00 thermal ab121-1-new: before 0 AP=34.6 BAT=23.2 SKIN=30.3 AP=36.8, after 0 AP=34.6 BAT=23.2 SKIN=30.3 AP=37.1
- 08:15:29 PanPlay ab121-2-new fl12_1 [new]: ok  fps 212.1951219512195 1%low None git ['git-34a57998b5'] | FL12: PASS level=12_1 checks=4 frames=2993 secs=14.0 fps=214.0 low1=126.7 gpu_ms=4.13 startup=1.0 rov_control=race adapter="Mali-G925-Immortalis MC12"
- 08:15:29 thermal ab121-2-new: before 0 AP=34.6 BAT=23.2 SKIN=30.3 AP=37.1, after 0 AP=34.6 BAT=23.2 SKIN=30.3 AP=37.0
- 08:15:59 PanPlay ab121-2-prev fl12_1 [prev]: ok  fps 214.0323653291953 1%low None git ['git-0fd4d9ddda'] | FL12: PASS level=12_1 checks=4 frames=3004 secs=14.0 fps=214.8 low1=127.9 gpu_ms=4.12 startup=1.0 rov_control=race adapter="Mali-G925-Immortalis MC12"
- 08:15:59 thermal ab121-2-prev: before 0 AP=34.6 BAT=23.2 SKIN=30.3 AP=37.0, after 0 AP=34.6 BAT=23.2 SKIN=30.3 AP=37.4
- 08:16:29 PanPlay ab121-3-prev fl12_1 [prev]: ok  fps 215.0859678313921 1%low None git ['git-0fd4d9ddda'] | FL12: PASS level=12_1 checks=4 frames=3019 secs=14.0 fps=215.9 low1=124.5 gpu_ms=4.09 startup=0.9 rov_control=race adapter="Mali-G925-Immortalis MC12"
- 08:16:29 thermal ab121-3-prev: before 0 AP=34.6 BAT=23.2 SKIN=30.3 AP=37.4, after 0 AP=34.6 BAT=23.2 SKIN=30.3 AP=37.4
- 08:17:05 PanPlay ab121-3-new fl12_1 [new]: ok  fps 214.1510480204059 1%low None git ['git-34a57998b5'] | FL12: PASS level=12_1 checks=4 frames=3034 secs=14.0 fps=216.9 low1=128.9 gpu_ms=4.07 startup=1.0 rov_control=race adapter="Mali-G925-Immortalis MC12"
- 08:17:05 thermal ab121-3-new: before 0 AP=34.6 BAT=23.2 SKIN=30.3 AP=37.4, after 0 AP=34.6 BAT=23.2 SKIN=30.3 AP=37.5
- 08:17:51 PanPlay scenebc7v1-novar scenebc7v1 [v1def]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5561 secs=14.7 fps=400.3 low1=169.4 gpu_ms=1.52 startup=2.0 driver="35.0.65535.65535" adapter="Mali-G925-Immortalis MC12" fps 405.12081578364 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5561 secs=14.7 fps=400.3 low1=169.4 gpu_ms=1.52 startup=2.0 driver="35.0.65535.65
- 08:18:21 PanPlay scenebc7v1-afrc0 scenebc7v1 [v1noafrc]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM features=50 pass=42 fail=1 known=3 not_offered=4 checks=113 frames=5463 secs=14.6 fps=393.2 low1=192.8 gpu_ms=1.55 startup=2.0 driver="35.0.65535.65535" adapter="Mali-G925-Immortalis MC12" fps 396.2305986696231 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM features=50 pass=42 fail=1 known=3 not_offered=4 checks=113 frames=5463 secs=14.6 fps=393.2 low1=192.8 gpu_ms=1.55 startup=2.0 driver="35.0.65535.65535" adapter=
- 08:20:12 PanPlay ab1-d3d12-old d3d12 [m2631]: ok  fps 251.74592617226472 1%low None git ['git-795ca7ff3e'] | DX12: PASS test=d3d12-multithreading frames=3472 secs=14.0 fps=247.9 startup=1.4
- 08:20:56 PanPlay ab1-d3d12-new d3d12 [new]: ok  fps 414.16047053601153 1%low None git ['git-34a57998b5'] | DX12: PASS test=d3d12-multithreading frames=5744 secs=14.0 fps=410.1 startup=0.9
- 08:21:13 PanPlay ab1-d3d11scene-old d3d11scene [m2631]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=api hr=0x887a0007 removed=0x887a0007 call=Present fps None 1%low None git [] | DXSCENE: FAIL api=d3d11 level=11_1 reason=api hr=0x887a0007 removed=0x887a0007 call=Present
- 08:21:45 PanPlay ab1-d3d11scene-new d3d11scene [new]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5559 secs=14.6 fps=400.7 low1=173.6 gpu_ms=1.53 startup=1.8 driver="35.0.65535.65535" adapter="Mali-G925-Immortalis MC12" fps 402.57291782189196 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5559 secs=14.6 fps=400.7 low1=173.6 gpu_ms=1.53 startup=1.8 driver="35.0.65535.65
- 08:22:14 PanPlay ab1-d3d11-old d3d11 [m2631]: ok  fps 859.6452328159645 1%low None git ['git-795ca7ff3e'] | CUBE: PASS api=d3d11 frames=12366 (check pixels)
- 08:22:43 PanPlay ab1-d3d11-new d3d11 [new]: ok  fps 1079.17823431427 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d11 frames=15301 (check pixels)
- 08:23:12 PanPlay ab1-d3d9_uncapped-old d3d9_uncapped [m2631]: ok  fps 522.7524972253052 1%low None git ['git-795ca7ff3e'] | CUBE: PASS api=d3d9 frames=7002 (check pixels)
- 08:23:40 PanPlay ab1-d3d9_uncapped-new d3d9_uncapped [new]: ok  fps 793.5591338145475 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d9 frames=10723 (check pixels)
- 08:24:11 PanPlay ab1-d3d12gears-old d3d12gears [m2631]: ok  fps 459.1746172620368 1%low None git ['git-795ca7ff3e'] | DX12: PASS test=vkd3d-gears frames=6364 secs=14.0 fps=454.5 startup=0.9
- 08:24:40 PanPlay ab1-d3d12gears-new d3d12gears [new]: ok  fps 680.4707449761297 1%low None git ['git-34a57998b5'] | DX12: PASS test=vkd3d-gears frames=9635 secs=14.0 fps=688.1 startup=0.7
- 08:25:34 PanPlay scenebc7v2-novar scenebc7v2 [v2def]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM features=50 pass=42 fail=1 known=3 not_offered=4 checks=113 frames=5505 secs=14.7 fps=396.4 low1=161.1 gpu_ms=1.55 startup=2.0 driver="35.0.65535.65535" adapter="Mali-G925-Immortalis MC12" fps 399.3132476739034 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM features=50 pass=42 fail=1 known=3 not_offered=4 checks=113 frames=5505 secs=14.7 fps=396.4 low1=161.1 gpu_ms=1.55 startup=2.0 driver="35.0.65535.65535" adapter=
- 08:26:04 PanPlay scenebc7v2-afrc0 scenebc7v2 [v2noafrc]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM features=50 pass=42 fail=1 known=3 not_offered=4 checks=113 frames=5565 secs=14.7 fps=400.8 low1=211.3 gpu_ms=1.53 startup=2.2 driver="35.0.65535.65535" adapter="Mali-G925-Immortalis MC12" fps 402.4579273693534 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM features=50 pass=42 fail=1 known=3 not_offered=4 checks=113 frames=5565 secs=14.7 fps=400.8 low1=211.3 gpu_ms=1.53 startup=2.2 driver="35.0.65535.65535" adapter=
- 08:26:49 PanPlay ab2-d3d12-new d3d12 [new]: ok  fps 400.04437541601953 1%low None git ['git-34a57998b5'] | DX12: PASS test=d3d12-multithreading frames=5562 secs=14.0 fps=397.2 startup=0.9
- 08:27:18 PanPlay ab2-d3d12-old d3d12 [m2631]: ok  fps 243.65088166796053 1%low None git ['git-795ca7ff3e'] | DX12: PASS test=d3d12-multithreading frames=3356 secs=14.0 fps=239.6 startup=1.4
- 08:27:48 PanPlay ab2-d3d11scene-new d3d11scene [new]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5583 secs=14.7 fps=402.3 low1=182.4 gpu_ms=1.52 startup=1.9 driver="35.0.65535.65535" adapter="Mali-G925-Immortalis MC12" fps 404.3613017489484 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5583 secs=14.7 fps=402.3 low1=182.4 gpu_ms=1.52 startup=1.9 driver="35.0.65535.65
- 08:28:06 PanPlay ab2-d3d11scene-old d3d11scene [m2631]: fail test failed: DXSCENE: FAIL api=d3d11err:   DxvkSubmissionQueue: Command submission failed: VK_ERROR_DEVICE_LOST fps None 1%low None git ['git-795ca7ff3e'] | DXSCENE: FAIL api=d3d11err:   DxvkSubmissionQueue: Command submission failed: VK_ERROR_DEVICE_LOST
- 08:28:35 PanPlay ab2-d3d11-new d3d11 [new]: ok  fps 1119.1824947239809 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d11 frames=15620 (check pixels)
- 08:29:04 PanPlay ab2-d3d11-old d3d11 [m2631]: ok  fps 991.2280701754386 1%low None git ['git-795ca7ff3e'] | CUBE: PASS api=d3d11 frames=14157 (check pixels)
- 08:29:32 PanPlay ab2-d3d9_uncapped-new d3d9_uncapped [new]: ok  fps 648.2015985790408 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d9 frames=8831 (check pixels)
- 08:30:01 PanPlay ab2-d3d9_uncapped-old d3d9_uncapped [m2631]: ok  fps 515.7065157065157 1%low None git ['git-795ca7ff3e'] | CUBE: PASS api=d3d9 frames=6946 (check pixels)
- 08:30:30 PanPlay ab2-d3d12gears-new d3d12gears [new]: ok  fps 678.8410301953819 1%low None git ['git-34a57998b5'] | DX12: PASS test=vkd3d-gears frames=9795 secs=14.0 fps=699.6 startup=0.7
- 08:30:58 PanPlay ab2-d3d12gears-old d3d12gears [m2631]: ok  fps 429.28397251163824 1%low None git ['git-795ca7ff3e'] | DX12: PASS test=vkd3d-gears frames=5951 secs=14.0 fps=425.0 startup=0.9
- 08:30:59 after speed round 2: Thermal Status: 0
- 08:32:29 PanProbe 1.4.0 49bbe675 installed (sha256 45e20b50...), it was not there before
- 08:34:51 PanProbe 1.4.0 with drv.so as imported driver: 49 PASS of 49, uploadDryRun
- 08:35:56 U1: exit 0, 55 s, driver ok, `PANVK_BC_ALIAS=exact PANVK_BC_BC6H=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t PANVK_BC_RAW_DIR=/data/local/tmp/v13t` UPTIME_FAILS=0
- 08:36:50 U2k-keep: exit 0, 55 s, driver ok, `PANVK_BC_ALIAS=keep MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t PANVK_BC_RAW_DIR=/data/local/tmp/v13t` UPTIME_FAILS=0
- 08:37:45 U4-novar: exit 0, 55 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t PANVK_BC_RAW_DIR=/data/local/tmp/v13t` UPTIME_FAILS=0
- 08:38:41 U2-keep-astc: exit 0, 56 s, driver ok, `PANVK_BC_ALIAS=keep PANVK_BC_BC6H=astc MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t PANVK_BC_RAW_DIR=/data/local/tmp/v13t` UPTIME_FAILS=0
- 08:39:36 U3: exit 0, 55 s, driver ok, `PANVK_BC_ALIAS=exact PANVK_BC_BC6H=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v13t PANVK_BC_RAW_DIR=/data/local/tmp/v13t` UPTIME_FAILS=0
- 08:39:53 device clean: PanPlay and PanProbe uninstalled, /data/local/tmp/v13t removed
