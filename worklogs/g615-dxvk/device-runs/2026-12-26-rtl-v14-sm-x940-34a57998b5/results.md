# Driver git-34a57998b5 on v14, SM-X940, Samsung Remote Test Lab, 2026-12-26

Device: Galaxy Tab SM-X940, MT6993, Android 17, Mali-G1-Ultra MC12, v14, id 0xe8800010.
Driver: drv-27-34a57998b5.so, sha256 8288e2e85a54bbf097bc543fbb79078924c466160cc58abe2ffd2839d236d9ee.
PanPlay 1.4.0 510127e5, sha256 afb92a831f0ee315...; PanProbe 1.4.0 49bbe675, sha256 45e20b50cc129124....
PanPlay components: Proton 11.0-2, DXVK 3.1.1-5, vkd3d-proton 3.0.1-452-2-g22307558, FEX 2611.1.

## Placed BC textures in D3D12 (KB / lowest PSNR of level 0 in dB)

PASS with failed_checks=0 in all four runs. keep-astc is an extra run (PANVK_BC_BC6H=astc).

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

## Upload times, 2048x2048 with 12 levels, median GPU ms / bits per texel

| Format | exact, run 1 | exact, run 2 | keep | no variable | keep, BC6H=astc |
|---|---|---|---|---|---|
| BC1 | 3.24 / 16.01 | 1.64 / 16.01 | 1.03 / 8.00 | 1.80 / 8.00 | 0.97 / 8.00 |
| BC3 | 4.38 / 24.02 | 4.31 / 24.02 | 1.64 / 16.01 | 1.95 / 16.01 | 1.42 / 16.01 |
| BC5 | 1.92 / 24.86 | 3.40 / 24.86 | 1.06 / 16.01 | 1.06 / 16.01 | 1.91 / 16.01 |
| BC6H | 5.33 / 41.17 | 4.60 / 41.17 | 1.46 / 40.01 | 1.60 / 40.01 | 8.25 / 16.01 |
| BC7 | 3.11 / 16.01 | 3.02 / 16.01 | 1.98 / 16.01 | 3.92 / 16.01 | 3.10 / 16.01 |

The two exact runs differ by up to a factor of 2, more than the 10 % the test allows, and were not repeated. Use the sizes, not small time differences.
BC7 uses AFRC here: 16.5 bits per texel in E1, 56.4 with PANVK_BC_AFRC=0 (E7).

T1, BC6H upload: exact 2.59 and 2.14 ms, ASTC 8.87 ms (slowest 11.20), ASTC with one partition 4.93 ms.

## Speed against 26.3.1 (git-795ca7ff3e), fps in the 10 s window, order old, new, new, old

| Test | 27.0.0 | 26.3.1 |
|---|---|---|
| SquidRoom | 381, 379 | 303, 304 |
| D3D11 scene, own count | 534, 534 | 480, 472 |
| D3D11 cube | 1166, 1142 | 1081, 1101 |
| D3D9 cube | 1245, 1272 | 836, 866 |
| Gears (one pass) | 838 | 359 |
| 12_0 scene | 342, 339 | level not offered |
| 12_1 scene | 197, 181 | level not offered |

The app's window for the D3D11 scene gives 551, 552 against 258, 253, but 26.3.1 needs 6.5 s to start there, so the scene's own count is the fair one.

## bcsign

48 of 72 fail with and without PANVK_BC_SIGN_VIEWS=1, because this device uses the lowmem mode by default and the comparison images are then lossy.
With PANVK_BC_MODE=exact: 24 fails without the variable, 0 with it, as expected.

## Log of the runs

- 06:31:39 00-start: exit 0, 1 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t` RESULT PASS
- 06:31:51 E10: exit 0, 3 s, driver ok, `PANVK_BC_ALIAS=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v14t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v14t` BC_alias-mutable_FAILS=0
- 06:31:54 K10: exit 0, 3 s, driver ok, `PANVK_BC_ALIAS=keep MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v14t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v14t` BC_alias-mutable_FAILS=0
- 06:31:58 K10V: exit 0, 4 s, driver ok, `PANVK_BC_ALIAS=keep PANVK_BC_SIGN_VIEWS=1 MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v14t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v14t` BC_alias-mutable_FAILS=0
- 06:32:11 K1: exit 0, 13 s, driver ok, `PANVK_BC_ALIAS=keep MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v14t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v14t` BC_alias_FAILS=0
- 06:32:25 K9: exit 0, 14 s, driver ok, `PANVK_BC_ALIAS=keep PANVK_BC_BC6H=astc MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v14t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v14t` BC_alias_FAILS=0
- 06:32:39 E1: exit 0, 13 s, driver ok, `PANVK_BC_ALIAS=exact PANVK_BC_BC6H=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v14t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v14t` BC_alias_FAILS=0
- 06:32:46 E2: exit 0, 7 s, driver ok, `PANVK_BC_ALIAS=exact PANVK_BC_BC6H=exact PANVK_BC_MODE=lowmem MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v14t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v14t` BC_stale_FAILS=0
- 06:32:59 K1-novar: exit 0, 13 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v14t/mem.log PANVK_MEM_LOG_MS=1000 PANVK_BC_RAW_DIR=/data/local/tmp/v14t` BC_alias_FAILS=0
- 06:33:15 C1: exit 0, 4 s, driver ok, `PANVK_BC_BC6H=astc MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t PANVK_BC_RAW_DIR=/data/local/tmp/v14t` BC6_split_FAILS=0
- 06:33:19 C2: exit 0, 5 s, driver ok, `PANVK_BC_BC6H=astc PANVK_BC_BC6H_2P=0 MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t PANVK_BC_RAW_DIR=/data/local/tmp/v14t` BC6_split_FAILS=0
- 06:33:24 C3: exit 0, 4 s, driver ok, `PANVK_BC_BC6H=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t PANVK_BC_RAW_DIR=/data/local/tmp/v14t` BC6_split_FAILS=0
- 06:33:29 C4: exit 1, 5 s, driver ok, `PANVK_BC_BC6H=astc FAULT=2 MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t PANVK_BC_RAW_DIR=/data/local/tmp/v14t` BC6_split_FAILS=2
- 06:33:51 T1: exit 0, 22 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t PANVK_BC_RAW_DIR=/data/local/tmp/v14t` RATIO astc, one partition to exact: gpu 2.08, all 1.71
- 06:33:52 bcsign-novar: exit 1, 1 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t MESA_LOG=file` BCSIGN_CASES=72 BCSIGN_FAILS=48
- 06:33:53 bcsign-views1: exit 1, 1 s, driver ok, `PANVK_BC_SIGN_VIEWS=1 MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t MESA_LOG=file` BCSIGN_CASES=72 BCSIGN_FAILS=48
- 06:34:22 wls-default: exit 0, 29 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t` RESULT PASS
- 06:34:52 wls-budget64: exit 0, 30 s, driver ok, `PANVK_WLS_BUDGET_MB=64 MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t` RESULT PASS
- 06:40:27 bcsign-novar-modeexact: exit 1, 1 s, driver ok, `PANVK_BC_MODE=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t MESA_LOG=file` BCSIGN_CASES=72 BCSIGN_FAILS=24
- 06:40:28 bcsign-views1-modeexact: exit 0, 1 s, driver ok, `PANVK_BC_SIGN_VIEWS=1 PANVK_BC_MODE=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t MESA_LOG=file` BCSIGN_CASES=72 BCSIGN_FAILS=0
- 06:40:29 PanPlay 1.4.0 510127e5 installed (sha256 afb92a83..., debuggable), it was not on the device before
- 06:41:53 PanPlay d3d11scene d3d11scene [final]: fail driver test-5c9f2a5d is not installed fps None 1%low None git [] | -
- 06:42:04 the d3d11scene line above is my config error (env set named another driver), not a result
- 06:42:49 PanPlay bcplaced-exact bcp_exact [bcp-exact]: ok  fps 692.0856920856921 1%low None git ['git-34a57998b5'] | BCPLACED: PASS placed failed_checks=0 frames=14537 adapter="Mali-G1-Ultra MC12"
- 06:43:39 PanPlay bcplaced-keep bcp_keep [bcp-keep]: ok  fps 670.9211986681465 1%low None git ['git-34a57998b5'] | BCPLACED: PASS placed failed_checks=0 frames=14286 adapter="Mali-G1-Ultra MC12"
- 06:44:29 PanPlay bcplaced-default bcp_default [bcp-default]: ok  fps 666.5556295802799 1%low None git ['git-34a57998b5'] | BCPLACED: PASS placed failed_checks=0 frames=14301 adapter="Mali-G1-Ultra MC12"
- 06:45:15 PanPlay bcplaced-keep-astc bcp_keep_astc [bcp-keep-astc]: ok  fps 698.9569462938305 1%low None git ['git-34a57998b5'] | BCPLACED: PASS placed failed_checks=0 frames=14247 adapter="Mali-G1-Ultra MC12"
- 06:46:09 PanPlay d3d11scene d3d11scene [final]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=6026 secs=14.7 fps=433.8 low1=199.5 gpu_ms=1.28 startup=1.8 driver="35.0.65535.65535" adapter="Mali-G1-Ultra MC12" fps 446.7590027700831 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=6026 secs=14.7 fps=433.8 low1=199.5 gpu_ms=1.28 startup=1.8 driver="35.0.65535.65
- 06:46:39 PanPlay fl12_0 fl12_0 [final]: ok  fps 335.54596747427814 1%low None git ['git-34a57998b5'] | FL12: PASS level=12_0 checks=4 frames=4601 secs=14.0 fps=329.8 low1=57.3 gpu_ms=1.83 startup=0.7 adapter="Mali-G1-Ultra MC12"
- 06:47:10 PanPlay fl12_1 fl12_1 [final]: ok  fps 196.96634189548274 1%low None git ['git-34a57998b5'] | FL12: PASS level=12_1 checks=4 frames=2862 secs=14.0 fps=204.8 low1=101.6 gpu_ms=4.22 startup=0.9 rov_control=race adapter="Mali-G1-Ultra MC12"
- 06:47:42 PanPlay d3d12 d3d12 [final]: ok  fps 322.71667961380535 1%low None git ['git-34a57998b5'] | DX12: PASS test=d3d12-multithreading frames=4427 secs=14.0 fps=316.1 startup=0.9
- 06:48:11 PanPlay d3d11 d3d11 [final]: ok  fps 1008.881980681692 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d11 frames=14203 (check pixels)
- 06:48:50 PanPlay d3d9_uncapped d3d9_uncapped [final]: ok  fps 1121.6831353391806 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d9 frames=14923 (check pixels)
- 06:49:19 PanPlay d3d12gears d3d12gears [final]: ok  fps 808.7729039422543 1%low None git ['git-34a57998b5'] | DX12: PASS test=vkd3d-gears frames=11331 secs=14.0 fps=809.0 startup=0.5
- 06:49:33 PanPlay vkd3drov vkd3drov [final]: ok  fps None 1%low None git [] | DX12: PASS test=vkd3d-rov tests=2 checks=1599 failures=0 skipped=0 todo=0 bugs=0
- 06:49:57 PanPlay vkd3dtiled vkd3dtiled [final]: ok  fps None 1%low None git [] | DX12: PASS test=vkd3d-tiled tests=14 checks=19049 failures=0 skipped=7 todo=260 bugs=0
- 06:50:10 PanPlay vkd3dcons vkd3dcons [final]: ok  fps None 1%low None git [] | DX12: PASS test=vkd3d-conservative tests=2 checks=53 failures=0 skipped=2 todo=0 bugs=0
- 06:50:38 PanPlay d3d12tiled d3d12tiled [final]: ok  fps 1335.5913381454748 1%low None git ['git-34a57998b5'] | DX12: PASS test=d3d12-reserved-resources frames=18861 secs=14.0 fps=1347.0 startup=0.8
- 06:51:02 PanPlay d3d12fl_all d3d12fl_all [final]: ok  fps 782.5362439593401 1%low None git ['git-34a57998b5'] | -
- 06:52:18 fl12_0_exec: exit 0, 60 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t` RESULT PASS
- 06:52:21 fl12_1_exec: exit 0, 3 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t` RESULT PASS
- 06:53:17 U1: exit 0, 56 s, driver ok, `PANVK_BC_ALIAS=exact PANVK_BC_BC6H=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t PANVK_BC_RAW_DIR=/data/local/tmp/v14t` UPTIME_FAILS=0
- 06:54:13 U2-keep-astc: exit 0, 57 s, driver ok, `PANVK_BC_ALIAS=keep PANVK_BC_BC6H=astc MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t PANVK_BC_RAW_DIR=/data/local/tmp/v14t` UPTIME_FAILS=0
- 06:55:09 U2k-keep: exit 0, 55 s, driver ok, `PANVK_BC_ALIAS=keep MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t PANVK_BC_RAW_DIR=/data/local/tmp/v14t` UPTIME_FAILS=0
- 06:56:05 U3: exit 0, 56 s, driver ok, `PANVK_BC_ALIAS=exact PANVK_BC_BC6H=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t PANVK_BC_RAW_DIR=/data/local/tmp/v14t` UPTIME_FAILS=0
- 06:57:00 U4-novar: exit 0, 55 s, driver ok, `MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t PANVK_BC_RAW_DIR=/data/local/tmp/v14t` UPTIME_FAILS=0
- 06:57:37 PanPlay d3d11scene-bcmode-exact d3d11scene [bcexact]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=7378 secs=14.6 fps=530.0 low1=265.4 gpu_ms=1.08 startup=2.0 driver="35.0.65535.65535" adapter="Mali-G1-Ultra MC12" fps 550.5268996117582 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=7378 secs=14.6 fps=530.0 low1=265.4 gpu_ms=1.08 startup=2.0 driver="35.0.65535.65
- 06:58:07 PanPlay d3d11scene-afrc0 d3d11scene [noafrc]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=7500 secs=14.5 fps=539.8 low1=238.9 gpu_ms=1.07 startup=2.3 driver="35.0.65535.65535" adapter="Mali-G1-Ultra MC12" fps 557.5024952866808 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=7500 secs=14.5 fps=539.8 low1=238.9 gpu_ms=1.07 startup=2.3 driver="35.0.65535.65
- 06:58:31 PanPlay d3d11fl_all d3d11fl_all [final]: ok  fps 2151.0503501167054 1%low None git ['git-34a57998b5'] | -
- 06:59:01 PanPlay d3d10 d3d10 [final]: ok  fps 1219.9888950583008 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d10 frames=16839 (check pixels)
- 06:59:31 PanPlay d3d9scene d3d9scene [final]: fail test failed: DXSCENE: FAIL api=d3d9 level=sm3 reason=10_BIT_VERTICES,POINT_SPRITES_PS_2,DXT_TEXTURES features=37 pass=34 fail=3 known=0 not_offered=0 checks=87 frames=10184 secs=14.4 fps=732.7 low1=259.4 gpu_ms=0.80 startup=2.1 driver="32767.65535.65535.65535" adapter="AMD Radeon RX 6700 XT" fps 746.3365896980462 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d9 level=sm3 reason=10_BIT_VERTICES,POINT_SPRITES_PS_2,DXT_TEXTURES features=37 pass=34 fail=3 known=0 not_offered=0 checks=87 frames=10184 secs=14.4 fps=732.7 low1=259.4 gpu_ms=0.80 startup=2.1 drive
- 07:00:00 PanPlay d3d10scene d3d10scene [final]: fail test failed: DXSCENE: FAIL api=d3d10 level=10_1 reason=STREAM_OUT_STRIDE_0,STREAM_OUT_LAYOUTS,PIPELINE_STATISTICS features=46 pass=41 fail=3 known=1 not_offered=1 checks=105 frames=2220 secs=14.7 fps=160.9 low1=106.2 gpu_ms=5.09 startup=1.9 driver="35.0.65535.65535" adapter="Mali-G1-Ultra MC12" fps 162.7674908526444 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d10 level=10_1 reason=STREAM_OUT_STRIDE_0,STREAM_OUT_LAYOUTS,PIPELINE_STATISTICS features=46 pass=41 fail=3 known=1 not_offered=1 checks=105 frames=2220 secs=14.7 fps=160.9 low1=106.2 gpu_ms=5.09 star
- 07:00:35 PanPlay d3d8scene d3d8scene [final]: fail test failed: DXSCENE: FAIL api=d3d8 level=ps1.4 reason=BUMP_MAP_LUMINANCE,BUMP_MAP_MATRIX,POINT_SPRITES_PS_1.4,TEXTURE_FORMATS,DXT_TEXTURES,COPIES features=36 pass=30 fail=6 known=0 not_offered=0 checks=85 frames=4513 secs=14.5 fps=327.7 low1=208.2 gpu_ms=0.00 startup=3.7 driver="32767.65535.65535.65535" adapter="AMD Radeon RX 6700 XT" fps 253.81384037143488 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d8 level=ps1.4 reason=BUMP_MAP_LUMINANCE,BUMP_MAP_MATRIX,POINT_SPRITES_PS_1.4,TEXTURE_FORMATS,DXT_TEXTURES,COPIES features=36 pass=30 fail=6 known=0 not_offered=0 checks=85 frames=4513 secs=14.5 fps=3
- 07:01:05 PanPlay d3d8_uncapped d3d8_uncapped [final]: ok  fps 1240.8661854525265 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d8 frames=16496 (check pixels)
- 07:01:34 PanPlay fl12_2 fl12_2 [final]: fail test failed: FL12: FAIL level=12_2 reason=missing:raytracing_tier,mesh_shader_tier,variable_shading_rate_tier,conservative_rasterization_tier,tiled_resources_tier checks=4 frames=6906 secs=14.0 fps=493.5 low1=188.5 gpu_ms=1.56 startup=1.4 adapter="Mali-G1-Ultra MC12" fps 494.89342806394313 1%low None git ['git-34a57998b5'] | FL12: FAIL level=12_2 reason=missing:raytracing_tier,mesh_shader_tier,variable_shading_rate_tier,conservative_rasterization_tier,tiled_resources_tier checks=4 frames=6906 secs=14.0 fps=493.5 low1=188.5 gpu_ms=1.56 startu
- 07:02:03 PanPlay d3d12x64 d3d12x64 [final]: ok  fps 377.4129132460617 1%low None git ['git-34a57998b5'] | DX12: PASS test=d3d12-multithreading frames=5216 secs=14.0 fps=372.5 startup=1.5
- 07:03:41 PanPlay ab1-d3d11scene-old d3d11scene [m2631]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC1_TO_BC5,BC6H_AND_BC7,COLOR_FORMATS,DEPTH_STENCIL,MULTISAMPLE,COVERAGE,MAXIMUM_SIZES,PREDICATION,LOGIC_OPS_11_1,NEW_PIXEL_SHADER,32_ATTRIBUTES,32_VERTEX_BUFFERS features=50 pass=33 fail=13 known=1 not_offered=3 checks=111 frames=4499 secs=19.1 fps=480.3 low1=159.0 gpu_ms=1.28 startup=6.5 driver="35.0.65535.65535" adapter="Mali-G1-Ultra MC12" fps 258.09493869852247 1%low None git ['git-795ca7ff3e'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC1_TO_BC5,BC6H_AND_BC7,COLOR_FORMATS,DEPTH_STENCIL,MULTISAMPLE,COVERAGE,MAXIMUM_SIZES,PREDICATION,LOGIC_OPS_11_1,NEW_PIXEL_SHADER,32_ATTRIBUTES,32_VERTEX_BUFFER
- 07:04:10 PanPlay ab1-d3d11scene-new d3d11scene [new]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=7430 secs=14.6 fps=534.4 low1=252.2 gpu_ms=1.08 startup=2.0 driver="35.0.65535.65535" adapter="Mali-G1-Ultra MC12" fps 550.803324099723 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=7430 secs=14.6 fps=534.4 low1=252.2 gpu_ms=1.08 startup=2.0 driver="35.0.65535.65
- 07:04:39 PanPlay ab1-d3d12-old d3d12 [m2631]: ok  fps 303.10765815760266 1%low None git ['git-795ca7ff3e'] | DX12: PASS test=d3d12-multithreading frames=4233 secs=14.0 fps=302.2 startup=2.2
- 07:05:09 PanPlay ab1-d3d12-new d3d12 [new]: ok  fps 381.1161655386664 1%low None git ['git-34a57998b5'] | DX12: PASS test=d3d12-multithreading frames=5259 secs=14.0 fps=375.5 startup=1.4
- 07:05:39 PanPlay ab1-d3d11-old d3d11 [m2631]: ok  fps 1080.8260242033973 1%low None git ['git-795ca7ff3e'] | CUBE: PASS api=d3d11 frames=15276 (check pixels)
- 07:06:09 PanPlay ab1-d3d11-new d3d11 [new]: ok  fps 1166.3705019991114 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d11 frames=16051 (check pixels)
- 07:06:39 PanPlay ab1-d3d9_uncapped-old d3d9_uncapped [m2631]: ok  fps 836.0164316642612 1%low None git ['git-795ca7ff3e'] | CUBE: PASS api=d3d9 frames=10861 (check pixels)
- 07:07:09 PanPlay ab1-d3d9_uncapped-new d3d9_uncapped [new]: ok  fps 1244.669035984007 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d9 frames=16519 (check pixels)
- 07:07:38 PanPlay ab1-d3d12gears-old d3d12gears [m2631]: ok  fps 358.72453498671393 1%low None git ['git-795ca7ff3e'] | DX12: PASS test=vkd3d-gears frames=4921 secs=14.0 fps=351.3 startup=1.3
- 07:08:06 PanPlay ab1-d3d12gears-new d3d12gears [new]: ok  fps 837.8468368479467 1%low None git ['git-34a57998b5'] | DX12: PASS test=vkd3d-gears frames=11611 secs=14.0 fps=829.2 startup=0.9
- 07:08:36 PanPlay ab2-d3d11scene-new d3d11scene [new]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=7426 secs=14.5 fps=533.9 low1=265.0 gpu_ms=1.08 startup=2.2 driver="35.0.65535.65535" adapter="Mali-G1-Ultra MC12" fps 552.4273996896475 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=7426 secs=14.5 fps=533.9 low1=265.0 gpu_ms=1.08 startup=2.2 driver="35.0.65535.65
- 07:09:15 PanPlay ab2-d3d11scene-old d3d11scene [m2631]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC1_TO_BC5,BC6H_AND_BC7,COLOR_FORMATS,DEPTH_STENCIL,MULTISAMPLE,COVERAGE,MAXIMUM_SIZES,PREDICATION,LOGIC_OPS_11_1,NEW_PIXEL_SHADER,32_ATTRIBUTES,32_VERTEX_BUFFERS features=50 pass=33 fail=13 known=1 not_offered=3 checks=111 frames=4417 secs=19.1 fps=472.0 low1=217.6 gpu_ms=1.30 startup=6.4 driver="35.0.65535.65535" adapter="Mali-G1-Ultra MC12" fps 253.2705389848247 1%low None git ['git-795ca7ff3e'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC1_TO_BC5,BC6H_AND_BC7,COLOR_FORMATS,DEPTH_STENCIL,MULTISAMPLE,COVERAGE,MAXIMUM_SIZES,PREDICATION,LOGIC_OPS_11_1,NEW_PIXEL_SHADER,32_ATTRIBUTES,32_VERTEX_BUFFER
- 07:09:43 PanPlay ab2-d3d12-new d3d12 [new]: ok  fps 379.46725860155385 1%low None git ['git-34a57998b5'] | DX12: PASS test=d3d12-multithreading frames=5244 secs=14.0 fps=374.5 startup=1.4
- 07:10:13 PanPlay ab2-d3d12-old d3d12 [m2631]: ok  fps 304.30441535389394 1%low None git ['git-795ca7ff3e'] | DX12: PASS test=d3d12-multithreading frames=4219 secs=14.0 fps=301.3 startup=2.2
- 07:10:45 PanPlay ab2-d3d11-new d3d11 [new]: ok  fps 1142.143253747918 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d11 frames=15864 (check pixels)
- 07:11:16 PanPlay ab2-d3d11-old d3d11 [m2631]: ok  fps 1101.0437486120363 1%low None git ['git-795ca7ff3e'] | CUBE: PASS api=d3d11 frames=15515 (check pixels)
- 07:11:47 PanPlay ab2-d3d9_uncapped-new d3d9_uncapped [new]: ok  fps 1271.545979564638 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d9 frames=16599 (check pixels)
- 07:12:17 PanPlay ab2-d3d9_uncapped-old d3d9_uncapped [m2631]: ok  fps 866.044651782739 1%low None git ['git-795ca7ff3e'] | CUBE: PASS api=d3d9 frames=11279 (check pixels)
- 07:13:34 PanPlay ab1-fl12_0-new fl12_0 [new]: ok  fps 341.6121521232953 1%low None git ['git-34a57998b5'] | FL12: PASS level=12_0 checks=4 frames=4671 secs=14.0 fps=334.6 low1=63.7 gpu_ms=1.79 startup=0.7 adapter="Mali-G1-Ultra MC12"
- 07:13:47 PanPlay ab1-fl12_0-old fl12_0 [m2631]: fail test failed: FL12: FAIL level=12_0 reason=missing_level D3D12CreateDevice hr=0x80070057 fps None 1%low None git [] | FL12: FAIL level=12_0 reason=missing_level D3D12CreateDevice hr=0x80070057
- 07:14:17 PanPlay ab1-fl12_1-new fl12_1 [new]: ok  fps 196.7194946248476 1%low None git ['git-34a57998b5'] | FL12: PASS level=12_1 checks=4 frames=2858 secs=14.0 fps=204.4 low1=103.9 gpu_ms=4.21 startup=0.9 rov_control=race adapter="Mali-G1-Ultra MC12"
- 07:14:30 PanPlay ab1-fl12_1-old fl12_1 [m2631]: fail test failed: FL12: FAIL level=12_1 reason=missing_level D3D12CreateDevice hr=0x80070057 fps None 1%low None git [] | FL12: FAIL level=12_1 reason=missing_level D3D12CreateDevice hr=0x80070057
- 07:14:43 PanPlay ab2-fl12_0-old fl12_0 [m2631]: fail test failed: FL12: FAIL level=12_0 reason=missing_level D3D12CreateDevice hr=0x80070057 fps None 1%low None git [] | FL12: FAIL level=12_0 reason=missing_level D3D12CreateDevice hr=0x80070057
- 07:15:14 PanPlay ab2-fl12_0-new fl12_0 [new]: ok  fps 339.0581717451524 1%low None git ['git-34a57998b5'] | FL12: PASS level=12_0 checks=4 frames=4710 secs=14.0 fps=337.4 low1=65.4 gpu_ms=1.80 startup=0.7 adapter="Mali-G1-Ultra MC12"
- 07:15:28 PanPlay ab2-fl12_1-old fl12_1 [m2631]: fail test failed: FL12: FAIL level=12_1 reason=missing_level D3D12CreateDevice hr=0x80070057 fps None 1%low None git [] | FL12: FAIL level=12_1 reason=missing_level D3D12CreateDevice hr=0x80070057
- 07:15:58 PanPlay ab2-fl12_1-new fl12_1 [new]: ok  fps 180.86050121978266 1%low None git ['git-34a57998b5'] | FL12: PASS level=12_1 checks=4 frames=2591 secs=14.0 fps=185.4 low1=93.9 gpu_ms=4.67 startup=0.9 rov_control=race adapter="Mali-G1-Ultra MC12"
- 07:16:42 PanProbe 1.4.0 49bbe675 installed (sha256 45e20b50...), it was not there before
- 07:19:55 PanProbe 1.4.0 with drv.so as imported driver: 49 PASS of 49, uploadDryRun
- 07:20:11 E7-afrc0: exit 0, 15 s, driver ok, `PANVK_BC_ALIAS=exact PANVK_BC_AFRC=0 MESA_SHADER_CACHE_DIR=/data/local/tmp/v14t PANVK_BC_RAW_DIR=/data/local/tmp/v14t` BC_alias_FAILS=0
- 07:20:19 device clean: PanPlay and PanProbe uninstalled, /data/local/tmp/v14t removed
