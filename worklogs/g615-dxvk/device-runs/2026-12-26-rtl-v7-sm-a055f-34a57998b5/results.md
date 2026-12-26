# Driver git-34a57998b5 on v7, SM-A055F, Samsung Remote Test Lab, 2026-12-26

Device: Galaxy A05 SM-A055F, Android 14, Mali-G52 r1 MC2, v7, id 0x74021000, 3.8 GB of memory.
Driver: drv-27-34a57998b5.so, sha256 8288e2e85a54bbf097bc543fbb79078924c466160cc58abe2ffd2839d236d9ee.
Reference: drv-27-0fd4d9ddda.so, sha256 5c9f2a5dfb19276e....
PanPlay 1.4.0 510127e5, sha256 afb92a831f0ee315...; PanProbe 1.4.0 49bbe675, sha256 45e20b50cc129124....
PanPlay components as on v13 (same APK): Proton 11.0-2, DXVK 3.1.1-5, vkd3d-proton 3.0.1-452-2-g22307558, FEX 2611.1.
Window 1280x720. No shader cache, MangoHud off.
State of the device: clean since 12:07. PanPlay, PanProbe and /data/local/tmp/v7t are removed. app.apk and sep.apk in /data/local/tmp are not from this round and were left alone.

## The three decisions for v7

| Question | Answer | Why |
|---|---|---|
| 0063, wait for fragment to vertex barriers | yes, on | jmsync_exec: 0 of 33 wrong with defaults, twice. 24 of 33 wrong with PANVK_OVERLAP_WAIT=0 |
| 0056, BC6H block decode | yes, on | F2 to F6: 0 fails, BC6H also passes in F1. 32 in place of 72 bits per texel. The upload takes about 3 % longer |
| PANVK_BC_ALIAS=keep | yes | K1, K9, K10: 0 fails. The slowest upload ratio is 1.02, the limit was 1.25. Placed BC textures in D3D12 pass, no visible fault side by side |
| PANVK_BC_BC6H=astc | no | T1: 335.94 ms, the limit was 15 ms. ASTC HDR is there and the pictures are right |

## Direct tests

| Test | Result |
|---|---|
| jmsync_exec, default, two runs | 33 of 33, twice |
| jmsync_exec, PANVK_OVERLAP_WAIT=0 | 24 of 33 fail, each in 40 of 40 rounds, as it must |
| jmsync_exec, PANVK_OVERLAP=0 | 33 of 33 |
| F2, F3, F4, F5, F6 (bc_alias, spill) | 0 fails each, and each case was reached |
| F1 (bc_alias, spill, no variable) | 3 fails, BC7 upload, part and copy. Old, see below |
| E10, K10, K10V, K1, K9, E1, E2, K1 without variables | 0 fails each |
| C1, BC6H as ASTC | PASS, 46.07 dB, lowest block 21.2 dB, 0.128 % of the blocks below 30 dB |
| C2, one partition | PASS, 43.85 dB, lowest block 15.8 dB, 0.562 % below 30 dB |
| C3, exact | PASS, 63.87 dB, lowest block 55.7 dB |
| C3 with PANVK_BC_BC6H_DECODE=fragment | PASS, 108.13 dB, 72 bits per texel |
| C4, built-in fault | 2 fails, as it must |
| bcsign, PANVK_BC_MODE=exact | 24 of 72 fail, 0 with PANVK_BC_SIGN_VIEWS=1, as expected |
| bcsign, no variable | 24 of 72 fail |
| wls_exec, default and PANVK_WLS_BUDGET_MB=64 | 29 of 30. twice.simultaneous loses the device (-4). Old, see below |
| fl12_0_exec, fl12_1_exec | 50 of 50, 46 of 46 |
| PanProbe, driver as imported file, uploadDryRun | 49 of 49 |

Two faults are old. Both are the same with git-0fd4d9ddda on this phone:

- F1: without raw blocks BC7 is encoded again when it is copied back to a buffer, and three of the four copies are below the limit of 25 dB. The program does not print the dB. The sampled picture is right, 51.96 dB. With PANVK_BC_RAW=store BC7 is exact. The driver says: `MESA: warning: panvk: readback of a BC image without raw blocks is approximate: blocks are re-encoded from its shadow (PANVK_BC_RAW=plane keeps exact blocks)`. PANVK_BC_BC6H_DECODE=fragment gives the same 3 fails, so 0056 is not the cause.
- wls_exec: `FAIL twice.simultaneous: p_WaitForFences(dev, 1, &fence, VK_TRUE, 20000000000ull) returned -4`, as on v9. The cause was not looked for.

### T1, BC6H upload, 2048x2048, median GPU ms

| Decode | exact, before and after | bits per texel | first compile, ms | ASTC | ASTC, one partition |
|---|---|---|---|---|---|
| block, default | 61.19, 59.26 | 32 | 211, 188 | 335.94, slowest 337.57 | 143.82, slowest 207.05 |
| fragment | 58.76, 58.39 | 72 | 647, 645 | not used with this variable | not used with this variable |

### Upload times of placed images, 2048x2048 with 12 levels, median GPU ms / bits per texel

| Format | exact, run 1 | exact, run 2 | keep | keep / mean of exact |
|---|---|---|---|---|
| BC1 | 1.57 / 4.00 | 1.62 / 4.00 | 1.62 / 4.00 | 1.02 |
| BC3 | 2.98 / 8.00 | 2.88 / 8.00 | 3.00 / 8.00 | 1.02 |
| BC5 | 16.37 / 40.01 | 16.50 / 40.01 | 6.59 / 16.01 | 0.40 |
| BC6H | 25.10 / 72.01 | 24.99 / 72.01 | 17.90 / 40.01 | 0.71 |
| BC7 | 13.28 / 40.01 | 13.25 / 40.01 | 13.33 / 40.01 | 1.00 |

0 fails in all runs. The exact form with PANVK_BC_BC6H_DECODE=fragment has the same time for BC6H, 25.03 ms, and the same 72 bits, so the block decode does not act on exact placed images.

## Placed BC textures in D3D12 (KB / lowest PSNR of level 0 in dB)

PASS with failed_checks=0 for exact, keep and no variable. No variable gives the pictures of exact bit for bit.
Exact against keep: 55.43 and 55.24 dB for the whole picture, largest difference 7 and 8 of 255; no visible fault side by side.
Whole program: 109.6 fps with exact, 120.2 with keep, 111.4 without a variable, one run each.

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

## Built-in tests of PanPlay

ARM64EC variant if nothing else is written. One picture per test was looked at in reduced size, no fault seen; the ROV and conservative tests have none, the tiled test shows an empty picture.

| Test | Result | fps, each run |
|---|---|---|
| Cube D3D9, 32-bit | PASS | 55 |
| D3D9 3D scene | FAIL: 34 pass, 3 fail, 0 known, 0 not offered. Failed: 10_BIT_VERTICES, POINT_SPRITES_PS_2, DXT_TEXTURES | 38 |
| D3D10 3D scene | FAIL: 41 pass, 3 fail, 1 known, 1 not offered. Failed: STREAM_OUT_STRIDE_0, STREAM_OUT_LAYOUTS, PIPELINE_STATISTICS | 8.5 |
| Cube D3D11 | PASS | 157 |
| D3D11 3D scene | FAIL: 42 pass, 2 fail, 2 known, 4 not offered. Failed: SECOND_SO_STREAM, BC6H_AND_BC7 | 51 |
| D3D11 3D scene, PANVK_BC_BC6H_DECODE=fragment | FAIL: 42 pass, 1 fail, 3 known, 4 not offered. Failed: SECOND_SO_STREAM | 51 |
| D3D11 feature levels | PASS, 10_0 to 11_1 | 371 |
| D3D12 SquidRoom | PASS | 3.3 |
| D3D12 Gears | PASS | 141 |
| D3D12 feature levels | PASS, 11_0 to 12_1, 12_2=UNSUPPORTED | 199 |
| D3D12 Reserved resources, 12_0 | PASS | 200 |
| Tiled tests, 12_0 | PASS: 19049 checks, 0 failures, 7 skipped, 260 todo | not measured |
| 3D island, 12_0 | PASS | 1.85, 1.97 |
| ROV tests, 12_1 | PASS: 1599 checks, 0 failures, 0 skipped, 0 todo | not measured |
| Conservative raster tests, 12_1 | PASS: 53 checks, 0 failures, 2 skipped, 0 todo | not measured |
| 3D glass and voxels, 12_1 | PASS | 7.27, 7.29 |
| Cube D3D8, D3D8 3D scene, Cube D3D10, SquidRoom x86-64, 3D Ultimate test 12_2 | not run, no time left | - |
| Bindless Sponza, 12_0 | not run, needs a download | - |

The failing checks are the ones of v12, compared by script. Only the numbers of BC1 to BC3 are better, because this GPU samples them itself: DXT1 1.03, DXT3 0.581 and DXT5 0.581 steps of 255 in place of 67. In the D3D9 scene DXT_TEXTURES fails here with `ATI2: got 0.834394, want 0.784314`.

## BC6H and BC7 in the D3D11 scene

- Built-in scene, no variable: `BC6H_AND_BC7 FAIL BC6H: got 0.000255585, want 0.000254393`.
- Built-in scene, PANVK_BC_BC6H_DECODE=fragment: `BC6H_AND_BC7 DEVIATION textures compressed to save memory. Difference of 255: BC7 10`. So the variable removes the failure.
- Scene 8e81abaa, no variable, ends with FAIL for SECOND_SO_STREAM only:

```
DXSCENE: known BC1_TO_BC5 textures compressed to save memory. Steps of 255: BC1 0/1408 mean 0.101 max 1.03, BC2 0/1408 mean 0.148 max 0.581, BC3 0/1408 mean 0.182 max 0.581, BC4 110/1408 mean 1.1 max 12.8, BC5 253/1408 mean 1.54 max 12.8, BC4 signed 187/1408 mean 1.1 max 10.8, BC5 signed 198/1408 mean 1.78 max 10.8
DXSCENE: known BC6H_AND_BC7 textures compressed to save memory. Steps of 255: BC7 soft 869/1408 mean 0.734 max 2 block 0.812, BC7 hard 1408/1408 mean 4.72 max 10 block 5.28, BC6H 84/128 mean 0.269 % max 1.14 % (got 0.00219727, want 0.00217247), BC6H signed 0/128 mean 0 % max 0 %
```

The BC6H and BC7 numbers are those of v12 and v13 with PANVK_BC_AFRC=0.

## 12_0 and 12_1 scene against earlier drivers

| Driver | Date | 12_0, own count | 12_1, own count | 12_0 / 12_1 in the 10 s window | GPU ms, 12_0 / 12_1 |
|---|---|---|---|---|---|
| git-34a57998b5 | 2026-12-26 | 2.2, 2.4 | 7.8, 7.9 | 1.85, 1.97 / 7.27, 7.29 | 186.4, 182.0 / 129.6, 129.7 |
| git-0fd4d9ddda | 2026-12-26, same session | 2.3 | 7.9 | 1.87 / 7.32 | 184.2 / 129.1 |
| git-TESTV7X002, code of git-fd636af89c | 2026-12-24, same phone model | 2.3 | 7.9 | not in the source | not in the source |

No loss. The scenes are slow on this GPU with every driver measured. The round of 2026-12-24 also used PanPlay 1.4.0 and vkd3d-proton 22307558; its APK is not named. Source: `../2026-12-24-driver-27-repairs/results.md`.

## Not run

- Mesa 26.3.1 (part 6): left out by decision, the gap is in the baseline file.
- The upload times with no variable and with keep and BC6H=astc.
- Battery 23 to 26 C, thermal status 0 at every reading.

## Log of the runs

- 10:41:19 00-start: exit 0, 2 s, driver ok, `cd /data/local/tmp/v7t && MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t` RESULT PASS
- 10:41:37 jm1-default: exit 0, 7 s, driver ok, `cd /data/local/tmp/v7t && ` RESULT PASS
- 10:41:45 jm3-wait0: exit 1, 8 s, driver ok, `cd /data/local/tmp/v7t && PANVK_OVERLAP_WAIT=0` RESULT FAIL
- 10:41:53 jm2-default: exit 0, 8 s, driver ok, `cd /data/local/tmp/v7t && ` RESULT PASS
- 10:42:02 jm4-overlap0: exit 0, 9 s, driver ok, `cd /data/local/tmp/v7t && PANVK_OVERLAP=0` RESULT PASS
- 10:43:48 F1: exit 1, 94 s, driver ok, `cd /data/local/tmp/v7t &&  MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v7t/mem.log PANVK_MEM_LOG_MS=1000` BC_spill_FAILS=3
- 10:45:09 F2: exit 0, 81 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_RAW=store PANVK_BC_MODE=lowmem MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v7t/mem.log PANVK_MEM_LOG_MS=1000` BC_spill_FAILS=0
- 10:46:29 F3: exit 0, 80 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_RAW=store PANVK_BC_MODE=lowmem PANVK_BC_RAW_RESERVE=100000000 MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v7t/mem.log PANVK_MEM_LOG_MS=1000` BC_spill_FAILS=0
- 10:47:49 F4: exit 0, 80 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_RAW=store PANVK_BC_MODE=lowmem MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v7t/mem.log PANVK_MEM_LOG_MS=1000` BC_spill-nofolder_FAILS=0
- 10:49:10 F5: exit 0, 81 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_RAW=store PANVK_BC_MODE=lowmem MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v7t/mem.log PANVK_MEM_LOG_MS=1000` BC_spill-full_FAILS=0
- 10:50:31 F6: exit 0, 81 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_RAW=store PANVK_BC_BC6H_DECODE=fragment MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v7t/mem.log PANVK_MEM_LOG_MS=1000` BC_spill_FAILS=0
- 10:51:14 T1-block: exit 0, 34 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_BC6H_DECODE=block MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t` RATIO astc, one partition to exact: gpu 2.39, all 2.35
- 10:51:41 T1-fragment: exit 0, 27 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_BC6H_DECODE=fragment MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t` RATIO astc, one partition to exact: gpu 1.00, all 1.00
- 10:53:22 F1f-fragment: exit 1, 92 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_BC6H_DECODE=fragment MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v7t/mem.log PANVK_MEM_LOG_MS=1000` BC_spill_FAILS=3
- 10:53:34 C3: exit 0, 12 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_BC6H=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t` BC6_split_FAILS=0
- 10:53:45 C3-fragment: exit 0, 12 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_BC6H=exact PANVK_BC_BC6H_DECODE=fragment MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t` BC6_split_FAILS=0
- 10:54:00 C1: exit 0, 15 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_BC6H=astc MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t` BC6_split_FAILS=0
- 10:54:14 C2: exit 0, 14 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_BC6H=astc PANVK_BC_BC6H_2P=0 MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t` BC6_split_FAILS=0
- 10:54:27 C4: exit 1, 13 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_BC6H=astc FAULT=2 MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t` BC6_split_FAILS=2
- 10:54:41 K10: exit 0, 5 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_ALIAS=keep MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v7t/mem.log PANVK_MEM_LOG_MS=1000` BC_alias-mutable_FAILS=0
- 10:55:04 K1: exit 0, 23 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_ALIAS=keep MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v7t/mem.log PANVK_MEM_LOG_MS=1000` BC_alias_FAILS=0
- 10:55:28 K9: exit 0, 24 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_ALIAS=keep PANVK_BC_BC6H=astc MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v7t/mem.log PANVK_MEM_LOG_MS=1000` BC_alias_FAILS=0
- 10:56:36 U1: exit 0, 68 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_ALIAS=exact PANVK_BC_BC6H=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t` UPTIME_FAILS=0
- 10:57:49 U2k-keep: exit 0, 67 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_ALIAS=keep MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t` UPTIME_FAILS=0
- 10:58:57 U3: exit 0, 68 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_ALIAS=exact PANVK_BC_BC6H=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t` UPTIME_FAILS=0
- 11:00:05 U1-fragment: exit 0, 68 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_ALIAS=exact PANVK_BC_BC6H_DECODE=fragment MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t` UPTIME_FAILS=0
- 11:24:53 PanPlay 1.4.0 510127e5 installed (sha256 afb92a83...), it was not on the device before
- 11:30:08 PanPlay fl12_0 fl12_0 [final]: ok  fps 1.854073508561457 1%low None git ['git-34a57998b5'] | FL12: PASS level=12_0 checks=4 frames=30 secs=15.1 fps=2.2 low1=1.5 gpu_ms=186.38 startup=5.8 adapter="Mali-G52 r1 MC2"
- 11:31:03 PanPlay fl12_1 fl12_1 [final]: ok  fps 7.273099774636345 1%low None git ['git-34a57998b5'] | FL12: PASS level=12_1 checks=4 frames=107 secs=14.4 fps=7.8 low1=4.9 gpu_ms=129.63 startup=4.7 rov_control=race adapter="Mali-G52 r1 MC2"
- 11:32:02 PanPlay bcplaced-exact bcp_exact [bcp-exact]: ok  fps 109.62537296938888 1%low None git ['git-34a57998b5'] | BCPLACED: PASS placed failed_checks=0 frames=1734 adapter="Mali-G52 r1 MC2"
- 11:33:07 PanPlay bcplaced-keep bcp_keep [bcp-keep]: ok  fps 120.17262365829369 1%low None git ['git-34a57998b5'] | BCPLACED: PASS placed failed_checks=0 frames=1934 adapter="Mali-G52 r1 MC2"
- 11:34:39 PanPlay bcplaced-default bcp_default [bcp-default]: ok  fps 111.36916611369166 1%low None git ['git-34a57998b5'] | BCPLACED: PASS placed failed_checks=0 frames=1799 adapter="Mali-G52 r1 MC2"
- 11:35:37 PanPlay d3d11scene d3d11scene [final]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=698 secs=15.5 fps=52.1 low1=20.4 gpu_ms=8.44 startup=6.1 driver="35.0.65535.65535" adapter="Mali-G52 r1 MC2" fps 51.346893897746014 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM,BC6H_AND_BC7 features=50 pass=42 fail=2 known=2 not_offered=4 checks=113 frames=698 secs=15.5 fps=52.1 low1=20.4 gpu_ms=8.44 startup=6.1 driver="35.0.65535.65535
- 11:36:26 PanPlay d3d11scene-fragment d3d11scene [frag]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM features=50 pass=42 fail=1 known=3 not_offered=4 checks=113 frames=697 secs=15.5 fps=52.0 low1=21.0 gpu_ms=8.54 startup=6.7 driver="35.0.65535.65535" adapter="Mali-G52 r1 MC2" fps 51.061956641355785 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM features=50 pass=42 fail=1 known=3 not_offered=4 checks=113 frames=697 secs=15.5 fps=52.0 low1=21.0 gpu_ms=8.54 startup=6.7 driver="35.0.65535.65535" adapter="Ma
- 11:37:15 PanPlay scenebc7v2-novar scenebc7v2 [v2def]: fail test failed: DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM features=50 pass=42 fail=1 known=3 not_offered=4 checks=113 frames=706 secs=15.5 fps=52.6 low1=25.9 gpu_ms=8.48 startup=6.4 driver="35.0.65535.65535" adapter="Mali-G52 r1 MC2" fps 51.37775826106049 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d11 level=11_1 reason=SECOND_SO_STREAM features=50 pass=42 fail=1 known=3 not_offered=4 checks=113 frames=706 secs=15.5 fps=52.6 low1=25.9 gpu_ms=8.48 startup=6.4 driver="35.0.65535.65535" adapter="Ma
- 11:38:04 PanPlay d3d12 d3d12 [final]: ok  fps 3.3073722394110745 1%low None git ['git-34a57998b5'] | DX12: PASS test=d3d12-multithreading frames=50 secs=14.2 fps=3.5 startup=5.1
- 11:41:15 F1-ref-0fd4d9ddda: exit 1, 91 s, driver ok, `cd /data/local/tmp/v7t &&  MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v7t/mem.log PANVK_MEM_LOG_MS=1000` BC_spill_FAILS=3
- 11:42:06 PanPlay ref-fl12_0 fl12_0 [final]: ok  fps 1.8693644160985265 1%low None git ['git-0fd4d9ddda'] | FL12: PASS level=12_0 checks=4 frames=30 secs=14.7 fps=2.3 low1=1.3 gpu_ms=184.16 startup=5.4 adapter="Mali-G52 r1 MC2"
- 11:42:49 PanPlay ref-fl12_1 fl12_1 [final]: ok  fps 7.3222821112580085 1%low None git ['git-0fd4d9ddda'] | FL12: PASS level=12_1 checks=4 frames=107 secs=14.3 fps=7.9 low1=6.1 gpu_ms=129.07 startup=4.4 rov_control=race adapter="Mali-G52 r1 MC2"
- 11:43:52 PanPlay fl12_1-run2 fl12_1 [final]: ok  fps 7.293271700051361 1%low None git ['git-34a57998b5'] | FL12: PASS level=12_1 checks=4 frames=107 secs=14.3 fps=7.9 low1=5.7 gpu_ms=129.66 startup=4.5 rov_control=race adapter="Mali-G52 r1 MC2"
- 11:44:23 PanPlay vkd3drov vkd3drov [final]: ok  fps None 1%low None git [] | DX12: PASS test=vkd3d-rov tests=2 checks=1599 failures=0 skipped=0 todo=0 bugs=0
- 11:44:55 PanPlay vkd3dcons vkd3dcons [final]: ok  fps None 1%low None git [] | DX12: PASS test=vkd3d-conservative tests=2 checks=53 failures=0 skipped=2 todo=0 bugs=0
- 11:45:38 PanPlay d3d11 d3d11 [final]: ok  fps 156.57851056766626 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d11 frames=2164 (check pixels)
- 11:46:21 PanPlay d3d9_uncapped d3d9_uncapped [final]: ok  fps 54.87523105360444 1%low None git ['git-34a57998b5'] | CUBE: PASS api=d3d9 frames=573 (check pixels)
- 11:47:04 PanPlay d3d12gears d3d12gears [final]: ok  fps 141.22855561704483 1%low None git ['git-34a57998b5'] | DX12: PASS test=vkd3d-gears frames=1950 secs=14.0 fps=139.1 startup=3.6
- 11:47:54 PanPlay fl12_0-run2 fl12_0 [final]: ok  fps 1.9737605944502497 1%low None git ['git-34a57998b5'] | FL12: PASS level=12_0 checks=4 frames=32 secs=15.2 fps=2.4 low1=1.6 gpu_ms=181.97 startup=5.5 adapter="Mali-G52 r1 MC2"
- 11:48:42 PanPlay d3d12tiled d3d12tiled [final]: ok  fps 200.4654255319149 1%low None git ['git-34a57998b5'] | DX12: PASS test=d3d12-reserved-resources frames=2742 secs=14.0 fps=195.8 startup=4.8
- 11:49:57 PanPlay vkd3dtiled vkd3dtiled [final]: ok  fps None 1%low None git [] | DX12: PASS test=vkd3d-tiled tests=14 checks=19049 failures=0 skipped=7 todo=260 bugs=0
- 11:52:41 PanProbe 1.4.0 49bbe675 installed (sha256 45e20b50...), it was not there before
- 11:58:21 PanProbe 1.4.0 with drv.so as imported driver: not ended, 44 results, uploadDryRun
- 12:00:08 PanProbe 1.4.0 with drv.so as imported driver: AUTORUN DONE pass=49 fail=0 skip=0 total=49 (49 pass / 0 fail / 0 skip), uploadDryRun
- 12:00:56 PanPlay d3d12fl_all d3d12fl_all [final]: ok  fps 198.5992996498249 1%low None git ['git-34a57998b5'] | -
- 12:01:34 PanPlay d3d11fl_all d3d11fl_all [final]: ok  fps 371.0891751714907 1%low None git ['git-34a57998b5'] | -
- 12:02:23 PanPlay d3d9scene d3d9scene [final]: fail test failed: DXSCENE: FAIL api=d3d9 level=sm3 reason=10_BIT_VERTICES,POINT_SPRITES_PS_2,DXT_TEXTURES features=37 pass=34 fail=3 known=0 not_offered=0 checks=87 frames=574 secs=15.1 fps=43.4 low1=16.0 gpu_ms=15.67 startup=7.1 driver="32767.65535.65535.65535" adapter="AMD Radeon RX 6700 XT" fps 38.284335234752085 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d9 level=sm3 reason=10_BIT_VERTICES,POINT_SPRITES_PS_2,DXT_TEXTURES features=37 pass=34 fail=3 known=0 not_offered=0 checks=87 frames=574 secs=15.1 fps=43.4 low1=16.0 gpu_ms=15.67 startup=7.1 driver="
- 12:03:12 PanPlay d3d10scene d3d10scene [final]: fail test failed: DXSCENE: FAIL api=d3d10 level=10_1 reason=STREAM_OUT_STRIDE_0,STREAM_OUT_LAYOUTS,PIPELINE_STATISTICS features=46 pass=41 fail=3 known=1 not_offered=1 checks=103 frames=94 secs=15.5 fps=8.2 low1=0.3 gpu_ms=105.77 startup=4.8 driver="35.0.65535.65535" adapter="Mali-G52 r1 MC2" fps 8.530259365994237 1%low None git ['git-34a57998b5'] | DXSCENE: FAIL api=d3d10 level=10_1 reason=STREAM_OUT_STRIDE_0,STREAM_OUT_LAYOUTS,PIPELINE_STATISTICS features=46 pass=41 fail=3 known=1 not_offered=1 checks=103 frames=94 secs=15.5 fps=8.2 low1=0.3 gpu_ms=105.77 startup=
- 12:03:17 PanPlay and PanProbe uninstalled
- 12:04:37 fl12_0_exec: exit 0, 66 s, driver ok, `cd /data/local/tmp/v7t &&  MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t` RESULT PASS
- 12:04:46 fl12_1_exec: exit 0, 10 s, driver ok, `cd /data/local/tmp/v7t &&  MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t` RESULT PASS
- 12:05:10 E1: exit 0, 23 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_ALIAS=exact PANVK_BC_BC6H=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v7t/mem.log PANVK_MEM_LOG_MS=1000` BC_alias_FAILS=0
- 12:05:20 E2: exit 0, 10 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_ALIAS=exact PANVK_BC_BC6H=exact PANVK_BC_MODE=lowmem MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v7t/mem.log PANVK_MEM_LOG_MS=1000` BC_stale_FAILS=0
- 12:05:43 K1-novar: exit 0, 23 s, driver ok, `cd /data/local/tmp/v7t &&  MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v7t/mem.log PANVK_MEM_LOG_MS=1000` BC_alias_FAILS=0
- 12:05:45 bcsign-novar-modeexact: exit 1, 1 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_MODE=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t MESA_LOG=file` BCSIGN_CASES=72 BCSIGN_FAILS=24
- 12:05:46 bcsign-views1-modeexact: exit 0, 1 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_SIGN_VIEWS=1 PANVK_BC_MODE=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t MESA_LOG=file` BCSIGN_CASES=72 BCSIGN_FAILS=0
- 12:05:47 bcsign-novar: exit 1, 1 s, driver ok, `cd /data/local/tmp/v7t &&  MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t MESA_LOG=file` BCSIGN_CASES=72 BCSIGN_FAILS=24
- 12:06:25 wls-default: exit 1, 32 s, driver ok, `cd /data/local/tmp/v7t &&  MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t` RESULT FAIL
- 12:06:57 wls-budget64: exit 1, 32 s, driver ok, `cd /data/local/tmp/v7t && PANVK_WLS_BUDGET_MB=64 MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t` RESULT FAIL
- 12:07:02 E10: exit 0, 5 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_ALIAS=exact MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v7t/mem.log PANVK_MEM_LOG_MS=1000` BC_alias-mutable_FAILS=0
- 12:07:08 K10V: exit 0, 6 s, driver ok, `cd /data/local/tmp/v7t && PANVK_BC_ALIAS=keep PANVK_BC_SIGN_VIEWS=1 MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t MESA_LOG=file PANVK_MEM_LOG=/data/local/tmp/v7t/mem.log PANVK_MEM_LOG_MS=1000` BC_alias-mutable_FAILS=0
- 12:07:14 wls-twice-simultaneous-again: exit 1, 1 s, driver ok, `cd /data/local/tmp/v7t &&  MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t` RESULT FAIL
- 12:07:15 paths: exit 0, 1 s, driver ok, `cd /data/local/tmp/v7t &&  MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t` BC_DEVICE_FAILS=0
- 12:07:16 wls-twice-simultaneous-ref-0fd4d9ddda: exit 1, 1 s, driver ok, `cd /data/local/tmp/v7t &&  MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t` RESULT FAIL
- 12:07:17 paths-ref-0fd4d9ddda: exit 0, 1 s, driver ok, `cd /data/local/tmp/v7t &&  MESA_SHADER_CACHE_DIR=/data/local/tmp/v7t PANVK_BC_RAW_DIR=/data/local/tmp/v7t` BC_DEVICE_FAILS=0
- 12:07:25 device clean: PanPlay and PanProbe uninstalled, /data/local/tmp/v7t removed
