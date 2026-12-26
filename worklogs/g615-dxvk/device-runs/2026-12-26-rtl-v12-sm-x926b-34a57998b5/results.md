# Driver git-34a57998b5 on v12, SM-X926B, Samsung Remote Test Lab, 2026-12-26

Device: Galaxy Tab SM-X926B, Android 15, Mali-G720-Immortalis MC12, v12, id 0xc8700000.
Driver: drv-27-34a57998b5.so, sha256 8288e2e85a54bbf097bc543fbb79078924c466160cc58abe2ffd2839d236d9ee.
PanPlay 1.4.0 510127e5, sha256 afb92a831f0ee315...; PanProbe 1.4.0 49bbe675, sha256 45e20b50cc129124....
PanPlay components as on v13 (same APK): Proton 11.0-2, DXVK 3.1.1-5, vkd3d-proton 3.0.1-452-2-g22307558, FEX 2611.1.
Window 1280x720. No shader cache, MangoHud off.
State of the device: not cleaned: rental ended. Left on it:
- PanPlay 1.4.0 (dev.zenithblue.panvklauncher) with the two test programs, two shortcuts, both drivers and its run folders,
- PanProbe 1.4.0 (dev.zenithblue.panvktest) with the driver as imported file and one result zip,
- /data/local/tmp/v12t: drv.so, old.so (26.3.1), the test programs, mix.bc6, settings files, text logs, dump and shader cache.
Not ours, there before: /data/local/tmp/app.apk and sep.apk. No sign-in, no personal data, nothing uploaded.

## Direct tests

| Test | Result |
|---|---|
| E10, K10, K10V, K1, K9, E1, E2, K1 without variables | 0 fails each |
| C1, BC6H as ASTC | PASS, 46.07 dB, lowest block 21.2 dB, 0.128 % of the blocks below 30 dB |
| C2, one partition | PASS, 43.85 dB, lowest block 15.8 dB, 0.562 % below 30 dB |
| C3, exact | PASS, 63.87 dB, lowest block 55.7 dB |
| C4, built-in fault | 2 fails, as it must |
| T1, BC6H upload, 2048x2048 | exact 2.81 and 3.32 ms, ASTC 11.36 ms (slowest 13.04), one partition 5.18 ms |
| bcsign, PANVK_BC_MODE=exact | 24 of 72 fail, 0 with PANVK_BC_SIGN_VIEWS=1, as expected |
| bcsign, no variable | 48 of 72 fail, as on v13 |
| wls_exec, default and PANVK_WLS_BUDGET_MB=64 | 30 of 30 |
| fl12_0_exec, fl12_1_exec | 50 of 50, 46 of 46 |
| PanProbe, driver as imported file, uploadDryRun | 49 of 49, per test equal to v13 |

ASTC HDR is there: BC6H as ASTC takes 8 bits per texel and the pictures are right. T1 stays below the limit of 15 ms, so BC6H as ASTC passes on v12.

## Placed BC textures in D3D12 (KB / lowest PSNR of level 0 in dB)

PASS with failed_checks=0 in all four runs. The table is equal to the one of v13. The BMPs of exact and keep are bit for bit those of v13; no variable gives the same pictures as keep.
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

ARM64EC variant if nothing else is written. One picture per test was looked at in reduced size, no fault seen; the ROV and conservative tests have none, the tiled test shows an empty picture.

| Test | Result | fps, each run |
|---|---|---|
| Cube D3D8, 32-bit | PASS | 632 |
| D3D8 3D scene | FAIL: 30 pass, 6 fail, 0 known, 0 not offered. Failed: BUMP_MAP_LUMINANCE, BUMP_MAP_MATRIX, POINT_SPRITES_PS_1.4, TEXTURE_FORMATS, DXT_TEXTURES, COPIES | 329 |
| Cube D3D9, 32-bit | PASS | 615, 617, 617 |
| D3D9 3D scene | FAIL: 34 pass, 3 fail, 0 known, 0 not offered. Failed: 10_BIT_VERTICES, POINT_SPRITES_PS_2, DXT_TEXTURES | 599 |
| Cube D3D10 | PASS | 643 |
| D3D10 3D scene | FAIL: 41 pass, 3 fail, 1 known, 1 not offered. Failed: STREAM_OUT_STRIDE_0, STREAM_OUT_LAYOUTS, PIPELINE_STATISTICS | 152 |
| Cube D3D11 | PASS | 624, 627, 644 |
| D3D11 3D scene | FAIL: 42 pass, 2 fail, 2 known, 4 not offered. Failed: SECOND_SO_STREAM, BC6H_AND_BC7 | 415, 402, 406 |
| D3D11 feature levels | PASS, 10_0=PASS 10_1=PASS 11_0=PASS 11_1=PASS | 1043 |
| D3D12 SquidRoom | PASS | 344, 316, 316 |
| D3D12 SquidRoom, x86-64 | PASS | 299 |
| D3D12 Gears | PASS | 341, 357, 345 |
| D3D12 feature levels | PASS, 11_0=PASS 11_1=PASS 12_0=PASS 12_1=PASS 12_2=UNSUPPORTED | 514 |
| D3D12 Reserved resources, 12_0 | PASS | 682 |
| Tiled tests, 12_0 | PASS: 19049 checks, 0 failures, 7 skipped, 260 todo | not measured |
| 3D island, 12_0 | PASS | 191, 185 |
| ROV tests, 12_1 | PASS: 1599 checks, 0 failures, 0 skipped, 0 todo | not measured |
| Conservative raster tests, 12_1 | PASS: 53 checks, 0 failures, 2 skipped, 0 todo | not measured |
| 3D glass and voxels, 12_1 | PASS | 180, 183 |
| 3D Ultimate test, 12_2 | FAIL, expected: missing:raytracing_tier, mesh_shader_tier, variable_shading_rate_tier, conservative_rasterization_tier, tiled_resources_tier | 542 |
| Bindless Sponza, 12_0 | not run, needs a download | - |

The failing and known checks of the runs are the same lines with the same numbers as on v13, compared by script.
Other processor variants of the same tests were not run.

## BC7 in the D3D11 scene 8e81abaa, difference in steps of 255

| Setting | BC7 soft | BC7 hard |
|---|---|---|
| no variable | 1243/1408 mean 1.54 max 3 block 1.58 | 1353/1408 mean 11 max 55 block 13 |
| PANVK_BC_AFRC=0 | 869/1408 mean 0.734 max 2 block 0.812 | 1408/1408 mean 4.72 max 10 block 5.28 |

Equal to v13. BC6H in both: unsigned 84/128 mean 0.269 % max 1.14 %, signed 0/128. Both runs end with FAIL for SECOND_SO_STREAM only.

## Speed against 26.3.1 (git-795ca7ff3e), fps in the 10 s window, order old, new, new, old

The first number of 27.0.0 is from the round of all tests before.

| Test | 27.0.0 | 26.3.1 |
|---|---|---|
| SquidRoom | 344, 316, 316 | 187, 189 |
| D3D11 scene, own count | 406, 398, 399 | 373, 374 |
| D3D11 cube | 624, 627, 644 | 533, 522 |
| D3D9 cube | 615, 617, 617 | 492, 492 |
| Gears | 341, 357, 345 | 242, 228 |

With 26.3.1 the D3D11 scene fails 12 checks in both runs: SECOND_SO_STREAM, BC1_TO_BC5, BC6H_AND_BC7, COLOR_FORMATS, DEPTH_STENCIL, MULTISAMPLE, COVERAGE, PREDICATION, LOGIC_OPS_11_1, NEW_PIXEL_SHADER, 32_ATTRIBUTES, 32_VERTEX_BUFFERS. In the second run the process had not ended 177 s after the first frame, although the result line was there.
Battery 21 to 22 C, thermal status 0 after the last run.

## Upload times, 2048x2048 with 12 levels, median GPU ms / bits per texel

| Format | exact, one run | keep |
|---|---|---|
| BC1 | 3.12 / 16.01 | 2.52 / 8.00 |
| BC3 | 3.64 / 24.02 | 2.91 / 16.01 |
| BC5 | 3.83 / 24.86 | 1.09 / 16.01 |
| BC6H | 5.12 / 41.17 | 2.47 / 40.01 |
| BC7 | 3.23 / 16.01 | 3.47 / 16.01 |

0 fails in both runs. Gap: no variable, keep with BC6H=astc and the second exact run were not run, the device dropped out of adb before them. T1 has already settled BC6H as ASTC.

## Log of the runs

- 09:03:55 all files pushed, sums right; then device gone from adb. Last command: one of eight single calls `adb -s localhost:31994 shell chmod 755 /data/local/tmp/v12t/<program>`, the first is wls_exec; the script did not print which one got `error: closed`. No test had run. A chmod came right before the drop on v13. No chmod on this device any more.
- 09:10:43 device back in the adb list, user connected it again
- 09:10:45 00-start: exit 0, 2 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t` RESULT PASS
- 09:11:11 E10: exit 0, 3 s, driver ok, `PANVK_BC_ALIAS=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v12t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v12t` BC_alias-mutable_FAILS=0
- 09:11:14 K10: exit 0, 3 s, driver ok, `PANVK_BC_ALIAS=keep MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v12t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v12t` BC_alias-mutable_FAILS=0
- 09:11:16 K10V: exit 0, 3 s, driver ok, `PANVK_BC_ALIAS=keep PANVK_BC_SIGN_VIEWS=1 MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v12t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v12t` BC_alias-mutable_FAILS=0
- 09:11:25 K1: exit 0, 8 s, driver ok, `PANVK_BC_ALIAS=keep MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v12t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v12t` BC_alias_FAILS=0
- 09:11:33 K9: exit 0, 9 s, driver ok, `PANVK_BC_ALIAS=keep PANVK_BC_BC6H=astc MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v12t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v12t` BC_alias_FAILS=0
- 09:11:41 E1: exit 0, 8 s, driver ok, `PANVK_BC_ALIAS=exact PANVK_BC_BC6H=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v12t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v12t` BC_alias_FAILS=0
- 09:11:45 E2: exit 0, 4 s, driver ok, `PANVK_BC_ALIAS=exact PANVK_BC_BC6H=exact PANVK_BC_MODE=lowmem MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v12t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v12t` BC_stale_FAILS=0
- 09:11:53 K1-novar: exit 0, 8 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v12t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v12t` BC_alias_FAILS=0
- 09:11:57 C1: exit 0, 4 s, driver ok, `PANVK_BC_BC6H=astc MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t PANVK_BC_RAW_DIR=/data/local/tmp/v12t` BC6_split_FAILS=0
- 09:12:01 C2: exit 0, 4 s, driver ok, `PANVK_BC_BC6H=astc PANVK_BC_BC6H_2P=0 MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t PANVK_BC_RAW_DIR=/data/local/tmp/v12t` BC6_split_FAILS=0
- 09:12:05 C3: exit 0, 4 s, driver ok, `PANVK_BC_BC6H=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t PANVK_BC_RAW_DIR=/data/local/tmp/v12t` BC6_split_FAILS=0
- 09:12:10 C4: exit 1, 4 s, driver ok, `PANVK_BC_BC6H=astc FAULT=2 MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t PANVK_BC_RAW_DIR=/data/local/tmp/v12t` BC6_split_FAILS=2
- 09:12:32 T1: exit 0, 22 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t PANVK_BC_RAW_DIR=/data/local/tmp/v12t` RATIO astc, one partition to exact: gpu 1.69, all 1.58
- 09:12:44 bcsign-novar-modeexact: exit 1, 1 s, driver ok, `PANVK_BC_MODE=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t MESA_LOG=file` BCSIGN_CASES=72 BCSIGN_FAILS=24
- 09:12:45 bcsign-views1-modeexact: exit 0, 1 s, driver ok, `PANVK_BC_SIGN_VIEWS=1 PANVK_BC_MODE=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t MESA_LOG=file` BCSIGN_CASES=72 BCSIGN_FAILS=0
- 09:12:46 bcsign-novar: exit 1, 1 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t MESA_LOG=file` BCSIGN_CASES=72 BCSIGN_FAILS=48
- 09:13:17 wls-default: exit 0, 31 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t` RESULT PASS
- 09:13:49 wls-budget64: exit 0, 32 s, driver ok, `PANVK_WLS_BUDGET_MB=64 MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t` RESULT PASS
- 09:13:58 fl12_0_exec: exit 0, 9 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t` RESULT PASS
- 09:14:00 fl12_1_exec: exit 0, 3 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t` RESULT PASS
- 09:36:45 PanPlay 1.4.0 510127e5 installed (sha256 afb92a83...), it was not on the device before
- 09:38:59 PanPlay bcplaced-exact bcp_exact [bcp-exact]: ok  fps 454.7067302361681 1%low None git ['git-34a57998b5'] | BCPLACED: PASS placed failed_checks=0 frames=10008 adapter="Mali-G720-Immortalis MC12"
- 09:39:50 PanPlay bcplaced-keep bcp_keep [bcp-keep]: ok  fps 371.97692478366986 1%low None git ['git-34a57998b5'] | BCPLACED: PASS placed failed_checks=0 frames=8533 adapter="Mali-G720-Immortalis MC12"
- 09:40:37 PanPlay bcplaced-default bcp_default [bcp-default]: ok  fps 345.1297980918571 1%low None git ['git-34a57998b5'] | BCPLACED: PASS placed failed_checks=0 frames=7908 adapter="Mali-G720-Immortalis MC12"
- 09:41:24 PanPlay bcplaced-keep-astc bcp_keep_astc [bcp-keep-astc]: ok  fps 363.16256376136613 1%low None git ['git-34a57998b5'] | BCPLACED: PASS placed failed_checks=0 frames=8269 adapter="Mali-G720-Immortalis MC12"
- 09:42:36 bcplaced: table equal to v13: True; BMPs of exact and keep bit for bit equal to v13, no variable equal to keep
- 09:43:15 PanPlay scenebc7v2-novar scenebc7v2 [v2def]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM features=50 pass=42 fail=1 known=3 not_offered=4 checks=113 frames=5509 secs=15.4 fps=397.2 low1=134.6 gpu_ms=1.45 startup=3.7 driver="35.0.65535.65535" adapter="Mali-G720-Immortalis MC12" fps 405.6750166260253 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM features=50 pass=42 fail=1 known=3 not_offered=4 checks=113 frames=5509 secs=15.4 fps=397.2 low1=134.6 gpu_ms=1.45 startup=3.7 driver="35.0.65535.65535" adapter=
- 09:43:53 PanPlay scenebc7v2-afrc0 scenebc7v2 [v2noafrc]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM features=50 pass=42 fail=1 known=3 not_offered=4 checks=113 frames=5577 secs=15.4 fps=402.4 low1=133.6 gpu_ms=1.43 startup=4.0 driver="35.0.65535.65535" adapter="Mali-G720-Immortalis MC12" fps 412.80548490545175 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM features=50 pass=42 fail=1 known=3 not_offered=4 checks=113 frames=5577 secs=15.4 fps=402.4 low1=133.6 gpu_ms=1.43 startup=4.0 driver="35.0.65535.65535" adapter=
- 09:44:45 PanPlay fl12_1 fl12_1 [final]: ok  fps 179.65200044331155 1%low None git ['git-34a57998b5'] | FL12: PASS level=12_1 checks=4 frames=2519 secs=14.0 fps=180.2 low1=75.1 gpu_ms=5.01 startup=2.8 rov_control=race adapter="Mali-G720-Immortalis MC12"
- 09:45:17 PanPlay fl12_0 fl12_0 [final]: ok  fps 190.6498673740053 1%low None git ['git-34a57998b5'] | FL12: PASS level=12_0 checks=4 frames=2581 secs=14.0 fps=184.9 low1=24.9 gpu_ms=3.30 startup=1.1 adapter="Mali-G720-Immortalis MC12"
- 09:45:51 PanPlay d3d12 d3d12 [final]: ok  fps 344.31868619618285 1%low None git ['git-34a57998b5'] | DX12: PASS test=d3d12-multithreading frames=4729 secs=14.0 fps=337.7 startup=1.2
- 09:46:29 PanPlay d3d11scene d3d11scene [final]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5631 secs=15.3 fps=405.9 low1=148.7 gpu_ms=1.42 startup=2.8 driver="35.0.65535.65535" adapter="Mali-G720-Immortalis MC12" fps 414.74756421612045 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5631 secs=15.3 fps=405.9 low1=148.7 gpu_ms=1.42 startup=2.8 driver="35.0.65535.65
- 09:47:02 PanPlay d3d11 d3d11 [final]: ok  fps 623.6260686133007 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d11 frames=8589 (check pixels)
- 09:47:34 PanPlay d3d9_uncapped d3d9_uncapped [final]: ok  fps 614.6076146076147 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d9 frames=8318 (check pixels)
- 09:48:10 PanPlay d3d12gears d3d12gears [final]: ok  fps 340.72759538598046 1%low None git ['git-34a57998b5'] | DX12: PASS test=vkd3d-gears frames=4653 secs=14.0 fps=332.3 startup=2.5
- 09:48:30 PanPlay vkd3drov vkd3drov [final]: ok  fps None 1%low None git [] | DX12: PASS test=vkd3d-rov tests=2 checks=1599 failures=0 skipped=0 todo=0 bugs=0
- 09:49:06 PanPlay vkd3dtiled vkd3dtiled [final]: ok  fps None 1%low None git [] | DX12: PASS test=vkd3d-tiled tests=14 checks=19049 failures=0 skipped=7 todo=260 bugs=0
- 09:49:26 PanPlay vkd3dcons vkd3dcons [final]: ok  fps None 1%low None git [] | DX12: PASS test=vkd3d-conservative tests=2 checks=53 failures=0 skipped=2 todo=0 bugs=0
- 09:50:11 PanPlay d3d12tiled d3d12tiled [final]: ok  fps 681.7980022197559 1%low None git ['git-34a57998b5'] | DX12: PASS test=d3d12-reserved-resources frames=9145 secs=14.0 fps=652.7 startup=2.3
- 09:50:42 PanPlay d3d12fl_all d3d12fl_all [final]: ok  fps 513.7752546334948 1%low None git ['git-34a57998b5'] | -
- 09:51:13 PanPlay d3d11fl_all d3d11fl_all [final]: ok  fps 1042.8119273696484 1%low None git ['git-34a57998b5'] | -
- 09:51:50 PanPlay d3d10 d3d10 [final]: ok  fps 643.2138497392076 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d10 frames=9147 (check pixels)
- 09:52:28 PanPlay d3d9scene d3d9scene [final]: fail test failed: DXSCENE: FAIL api=d3d9 level=sm3 reason=10_BIT_VERTICES,POINT_SPRITES_PS_2,DXT_TEXTURES features=37 pass=34 fail=3 known=0 not_offered=0 checks=87 frames=8118 secs=15.0 fps=585.8 low1=147.6 gpu_ms=0.86 startup=2.3 driver="32767.65535.65535.65535" adapter="AMD Radeon RX 6700 XT" fps 599.490643339608 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d9 level=sm3 reason=10_BIT_VERTICES,POINT_SPRITES_PS_2,DXT_TEXTURES features=37 pass=34 fail=3 known=0 not_offered=0 checks=87 frames=8118 secs=15.0 fps=585.8 low1=147.6 gpu_ms=0.86 startup=2.3 driver
- 09:53:06 PanPlay d3d10scene d3d10scene [final]: fail test failed: DXSCENE: FAIL api=d3d10 level=10_1 reason=STREAM_OUT_STRIDE_0,STREAM_OUT_LAYOUTS,PIPELINE_STATISTICS features=46 pass=41 fail=3 known=1 not_offered=1 checks=105 frames=2090 secs=15.2 fps=151.9 low1=86.0 gpu_ms=5.62 startup=2.3 driver="35.0.65535.65535" adapter="Mali-G720-Immortalis MC12" fps 151.93798449612405 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d10 level=10_1 reason=STREAM_OUT_STRIDE_0,STREAM_OUT_LAYOUTS,PIPELINE_STATISTICS features=46 pass=41 fail=3 known=1 not_offered=1 checks=105 frames=2090 secs=15.2 fps=151.9 low1=86.0 gpu_ms=5.62 start
- 09:53:44 PanPlay d3d8scene d3d8scene [final]: fail test failed: DXSCENE: FAIL api=d3d8 level=ps1.4 reason=BUMP_MAP_LUMINANCE,BUMP_MAP_MATRIX,POINT_SPRITES_PS_1.4,TEXTURE_FORMATS,DXT_TEXTURES,COPIES features=36 pass=30 fail=6 known=0 not_offered=0 checks=85 frames=4921 secs=15.3 fps=361.0 low1=176.1 gpu_ms=0.00 startup=4.9 driver="32767.65535.65535.65535" adapter="AMD Radeon RX 6700 XT" fps 329.2898103220115 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d8 level=ps1.4 reason=BUMP_MAP_LUMINANCE,BUMP_MAP_MATRIX,POINT_SPRITES_PS_1.4,TEXTURE_FORMATS,DXT_TEXTURES,COPIES features=36 pass=30 fail=6 known=0 not_offered=0 checks=85 frames=4921 secs=15.3 fps=3
- 09:54:20 PanPlay d3d8_uncapped d3d8_uncapped [final]: ok  fps 631.7541329191168 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d8 frames=8391 (check pixels)
- 09:54:53 PanPlay fl12_2 fl12_2 [final]: fail test failed: FL12: FAIL level=12_2 reason=missing:raytracing_tier,mesh_shader_tier,variable_shading_rate_tier,conservative_rasterization_tier,tiled_resources_tier checks=4 frames=7311 secs=14.0 fps=522.9 low1=120.6 gpu_ms=1.23 startup=1.5 adapter="Mali-G720-Immortalis MC12" fps 541.6250969958985 1%low None git ['git-34a57998b5'] | FL12: FAIL level=12_2 reason=missing:raytracing_tier,mesh_shader_tier,variable_shading_rate_tier,conservative_rasterization_tier,tiled_resources_tier checks=4 frames=7311 secs=14.0 fps=522.9 low1=120.6 gpu_ms=1.23 startu
- 09:55:31 PanPlay d3d12x64 d3d12x64 [final]: ok  fps 299.47887792438183 1%low None git ['git-34a57998b5'] | DX12: PASS test=d3d12-multithreading frames=4107 secs=14.0 fps=293.2 startup=2.8
- 09:56:04 PanPlay fl12_1-run2 fl12_1 [final]: ok  fps 182.7838017260456 1%low None git ['git-34a57998b5'] | FL12: PASS level=12_1 checks=4 frames=2583 secs=14.0 fps=184.9 low1=76.3 gpu_ms=4.88 startup=1.2 rov_control=race adapter="Mali-G720-Immortalis MC12"
- 09:56:37 PanPlay fl12_0-run2 fl12_0 [final]: ok  fps 185.45093277403686 1%low None git ['git-34a57998b5'] | FL12: PASS level=12_0 checks=4 frames=2460 secs=14.1 fps=176.7 low1=25.1 gpu_ms=3.39 startup=1.3 adapter="Mali-G720-Immortalis MC12"
- 09:58:52 PanPlay ab1-d3d12-old d3d12 [m2631]: ok  fps 186.8083222664896 1%low None git ['git-795ca7ff3e'] | DX12: PASS test=d3d12-multithreading frames=2567 secs=14.0 fps=183.2 startup=2.6
- 09:59:31 PanPlay ab1-d3d12-new d3d12 [new]: ok  fps 316.02884082085416 1%low None git ['git-34a57998b5'] | DX12: PASS test=d3d12-multithreading frames=4373 secs=14.0 fps=312.3 startup=3.1
- 10:00:07 PanPlay ab1-d3d11scene-old d3d11scene [m2631]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC1_TO_BC5,BC6H_AND_BC7,COLOR_FORMATS,DEPTH_STENCIL,MULTISAMPLE,COVERAGE,PREDICATION,LOGIC_OPS_11_1,NEW_PIXEL_SHADER,32_ATTRIBUTES,32_VERTEX_BUFFERS features=50 pass=34 fail=12 known=1 not_offered=3 checks=113 frames=4573 secs=17.0 fps=373.1 low1=141.7 gpu_ms=1.63 startup=4.3 driver="35.0.65535.65535" adapter="Mali-G720-Immortalis MC12" fps 309.96948118006105 1%low None git ['git-795ca7ff3e'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC1_TO_BC5,BC6H_AND_BC7,COLOR_FORMATS,DEPTH_STENCIL,MULTISAMPLE,COVERAGE,PREDICATION,LOGIC_OPS_11_1,NEW_PIXEL_SHADER,32_ATTRIBUTES,32_VERTEX_BUFFERS features=50 
- 10:00:45 PanPlay ab1-d3d11scene-new d3d11scene [new]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5514 secs=15.3 fps=397.7 low1=134.8 gpu_ms=1.45 startup=4.2 driver="35.0.65535.65535" adapter="Mali-G720-Immortalis MC12" fps 401.9716437749225 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5514 secs=15.3 fps=397.7 low1=134.8 gpu_ms=1.45 startup=4.2 driver="35.0.65535.65
- 10:01:23 PanPlay ab1-d3d11-old d3d11 [m2631]: ok  fps 532.6026790656482 1%low None git ['git-795ca7ff3e'] | CUBE: PASS api=d3d11 frames=7512 (check pixels)
- 10:01:54 PanPlay ab1-d3d11-new d3d11 [new]: ok  fps 626.8590455049945 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d11 frames=8610 (check pixels)
- 10:02:31 PanPlay ab1-d3d9_uncapped-old d3d9_uncapped [m2631]: ok  fps 491.5160252855717 1%low None git ['git-795ca7ff3e'] | CUBE: PASS api=d3d9 frames=6569 (check pixels)
- 10:03:08 PanPlay ab1-d3d9_uncapped-new d3d9_uncapped [new]: ok  fps 617.1866326190741 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d9 frames=8318 (check pixels)
- 10:03:40 PanPlay ab1-d3d12gears-old d3d12gears [m2631]: ok  fps 241.5207271115052 1%low None git ['git-795ca7ff3e'] | DX12: PASS test=vkd3d-gears frames=3421 secs=14.0 fps=244.3 startup=1.3
- 10:04:17 PanPlay ab1-d3d12gears-new d3d12gears [new]: ok  fps 357.38068812430635 1%low None git ['git-34a57998b5'] | DX12: PASS test=vkd3d-gears frames=4805 secs=14.0 fps=343.1 startup=2.1
- 10:05:07 PanPlay ab2-d3d12-new d3d12 [new]: ok  fps 315.92949783837713 1%low None git ['git-34a57998b5'] | DX12: PASS test=d3d12-multithreading frames=4260 secs=14.0 fps=304.2 startup=1.1
- 10:05:46 PanPlay ab2-d3d12-old d3d12 [m2631]: ok  fps 189.12634259771897 1%low None git ['git-795ca7ff3e'] | DX12: PASS test=d3d12-multithreading frames=2629 secs=14.0 fps=187.6 startup=1.8
- 10:06:24 PanPlay ab2-d3d11scene-new d3d11scene [new]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5531 secs=15.3 fps=399.0 low1=138.7 gpu_ms=1.45 startup=3.7 driver="35.0.65535.65535" adapter="Mali-G720-Immortalis MC12" fps 405.920833795321 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=5531 secs=15.3 fps=399.0 low1=138.7 gpu_ms=1.45 startup=3.7 driver="35.0.65535.65
- 10:09:45 PanPlay ab2-d3d11scene-old d3d11scene [m2631]: fail still running 177 s after the first frame fps 313.3204436755877 1%low None git ['git-795ca7ff3e'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC1_TO_BC5,BC6H_AND_BC7,COLOR_FORMATS,DEPTH_STENCIL,MULTISAMPLE,COVERAGE,PREDICATION,LOGIC_OPS_11_1,NEW_PIXEL_SHADER,32_ATTRIBUTES,32_VERTEX_BUFFERS features=50 
- 10:10:17 PanPlay ab2-d3d11-new d3d11 [new]: ok  fps 644.3630714602751 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d11 frames=9225 (check pixels)
- 10:10:54 PanPlay ab2-d3d11-old d3d11 [m2631]: ok  fps 522.28875582169 1%low None git ['git-795ca7ff3e'] | CUBE: PASS api=d3d11 frames=7246 (check pixels)
- 10:11:26 PanPlay ab2-d3d9_uncapped-new d3d9_uncapped [new]: ok  fps 617.1770972037284 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d9 frames=8453 (check pixels)
- 10:11:57 PanPlay ab2-d3d9_uncapped-old d3d9_uncapped [m2631]: ok  fps 492.2854922854923 1%low None git ['git-795ca7ff3e'] | CUBE: PASS api=d3d9 frames=6622 (check pixels)
- 10:12:29 PanPlay ab2-d3d12gears-new d3d12gears [new]: ok  fps 345.0719822812846 1%low None git ['git-34a57998b5'] | DX12: PASS test=vkd3d-gears frames=4693 secs=14.0 fps=335.1 startup=1.9
- 10:13:00 PanPlay ab2-d3d12gears-old d3d12gears [m2631]: ok  fps 227.90131651731386 1%low None git ['git-795ca7ff3e'] | DX12: PASS test=vkd3d-gears frames=3270 secs=14.0 fps=233.5 startup=1.2
- 10:13:00 after speed round 2: Thermal Status: 0
- 10:15:40 PanProbe 1.4.0 49bbe675 installed (sha256 45e20b50...), it was not there before
- 10:18:09 PanProbe 1.4.0 with drv.so as imported driver: 49 PASS of 49, uploadDryRun, per test equal to v13
- 10:19:05 U1: exit 0, 56 s, driver ok, `PANVK_BC_ALIAS=exact PANVK_BC_BC6H=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t PANVK_BC_RAW_DIR=/data/local/tmp/v12t` UPTIME_FAILS=0
- 10:20:00 U2k-keep: exit 0, 56 s, driver ok, `PANVK_BC_ALIAS=keep MESA_SHADER_CACHE_DIR=/data/local/tmp/v12t PANVK_BC_RAW_DIR=/data/local/tmp/v12t` UPTIME_FAILS=0
- 10:20:23 U4-novar: LOST error: device 'localhost:31994' not found

- 10:20:23 U2-keep-astc: LOST adb: device 'localhost:31994' not found

- 10:20:23 U3: LOST adb: device 'localhost:31994' not found

- 10:21:27 U4-novar: device gone from adb (device not found) when the command was sent; U1 and U2k-keep were complete. The three open upload runs are left out
- 10:31:58 not cleaned: rental ended (the user reports the session timeout). 20 minutes of waiting stopped after about 10
