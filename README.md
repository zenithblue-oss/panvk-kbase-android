<h1 align="center">Mesa PanVK for Android (mali_kbase)</h1>

<p align="center">
  Open Mesa <b>PanVK</b> Vulkan driver for Android Mali GPUs (Bifrost, Valhall and 5th Gen, arch v6 to v14), talking directly to the vendor <code>mali_kbase</code> kernel driver.
</p>

<p align="center">
  <a href="https://t.me/+E-NhUATmkqE5ODg1"><img src="https://img.shields.io/badge/Telegram-Join%20testers-26A5E4?style=for-the-badge&logo=telegram&logoColor=white" alt="Join the Telegram testers group"></a>
  <a href="https://github.com/zenithblue-oss/panvk-kbase-android/releases"><img src="https://img.shields.io/github/v/release/zenithblue-oss/panvk-kbase-android?include_prereleases&sort=date&style=for-the-badge&label=driver&color=orange" alt="Latest driver release"></a>
  <a href="https://github.com/zenithblue-oss/panplay/releases"><img src="https://img.shields.io/github/v/release/zenithblue-oss/panplay?include_prereleases&sort=date&style=for-the-badge&label=PanPlay&logo=android&logoColor=white" alt="Latest PanPlay release"></a>
  <a href="https://github.com/zenithblue-oss/panprobe/releases"><img src="https://img.shields.io/github/v/release/zenithblue-oss/panprobe?include_prereleases&sort=date&style=for-the-badge&label=PanProbe&logo=android&logoColor=white" alt="Latest PanProbe release"></a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Vulkan-1.4-AC162C?logo=vulkan&logoColor=white" alt="Vulkan 1.4">
  <img src="https://img.shields.io/badge/Mali-v6%20to%20v14-0091BD?logo=arm&logoColor=white" alt="Mali arch v6 to v14">
  <img src="https://img.shields.io/badge/DXVK-D3D9%20%7C%2010%20%7C%2011-555" alt="DXVK D3D9, D3D10, D3D11">
  <img src="https://img.shields.io/badge/vkd3d--proton-D3D12%20FL%2011__x-555" alt="vkd3d-proton D3D12 FL 11_x">
  <img src="https://img.shields.io/badge/Mesa-26.3--devel-6E4C9A" alt="Mesa 26.3-devel">
</p>

<!-- Release rule: every release embeds the PanProbe (apps/panvk-test) and PanPlay (apps/panvk-launcher) 3D screenshots here, at the top. -->

<p align="center">
  <img src="https://github.com/zenithblue-oss/panvk-kbase-android/releases/download/panvk-kbase-v26.3.1/panplay.png" alt="PanPlay 1.3.1 on build 122i: Poco X6 Pro (v11), DXVK D3D11 cube, 763 fps" width="49%">
  <img src="https://github.com/zenithblue-oss/panvk-kbase-android/releases/download/panvk-kbase-v26.3.1/panprobe.png" alt="PanProbe 1.3.2 on build 122i: Lenovo TB336FU (v9), 41/41 pass" width="49%">
</p>

> [!IMPORTANT]
> **Latest release: [Mesa PanVK v26.3.1](https://github.com/zenithblue-oss/panvk-kbase-android/releases/tag/panvk-kbase-v26.3.1), universal v6 to v14** (build 122i), with **[PanPlay 1.3.1](https://github.com/zenithblue-oss/panplay/releases/tag/panplay-v1.3.1)** and **[PanProbe 1.3.2](https://github.com/zenithblue-oss/panprobe/releases/tag/panprobe-v1.3.2)**. It replaces the 0.1.0 RC4 driver and the 1.2.7 apps. `driverInfo` reads `Mesa 26.3.0-devel (git-795ca7ff3e, p0175, 2026-10-31)`. Checksums are in the release notes.

> [!NOTE]
> **Testers wanted.**
> 1. Install [PanPlay](https://github.com/zenithblue-oss/panplay/releases/latest) and play your games.
> 2. After **every** run, crashed or not, open the session logs screen and tap **Send to cloud** (or **Share as ZIP**).
> 3. Send the link or ZIP to the [Telegram testers group](https://t.me/+E-NhUATmkqE5ODg1) with the game name, your GPU, the FPS you saw and any glitches.

## About

A patch and build layer around pinned upstream Mesa. It produces one **universal** Mesa PanVK driver for Android Mali GPUs, which talks to Android's proprietary `mali_kbase` kernel interface (`/dev/mali0`). One patch stack serves every supported GPU; per-arch profiles select the right code paths. It is not tied to any single device or launcher.

**Driver identity.** `driverName` is `panvk`. `driverInfo` is `Mesa 26.3.0-devel (git-<sha>, p<patch>, <date>)`, and `deviceName` is the upstream name (for example `Mali-G1-Ultra` or `Mali-G72 MP18`). The apps show it as **Mesa PanVK 26.3.0-devel**.

## Supported GPUs

| Arch | Family | Examples seen in testing |
|---|---|---|
| v6, v7 | Bifrost | Mali-G72, Mali-G52 |
| v9 | Valhall, 1st gen (JM frontend) | Mali-G57, Mali-G78 |
| v10 | Valhall, 3rd gen (CSF) | Mali-G710 |
| v11 | Valhall, 4th gen | Mali-G715, Mali-G615 |
| v12, v13 | 5th Gen | Immortalis-G720, Immortalis-G925 |
| v14 | 5th Gen | Mali-G1-Ultra |

v15 is not fully supported. Details per GPU: [`docs/MALI-GPU-ARCHITECTURES.md`](docs/MALI-GPU-ARCHITECTURES.md), [`docs/KBASE-PROFILES.md`](docs/KBASE-PROFILES.md). Untested here: Mali-G610, G510, G620, G625 and the other models not in the table below. They share an arch with tested GPUs but have not been run.

## Apps

| | App | What it is |
|---|---|---|
| <img src="apps/panvk-launcher/docs/panplay-logo-512.png" width="48" alt="PanPlay logo"> | **PanPlay** (`apps/panvk-launcher`) | Windows game launcher for Android: Wine/Proton with FEX-Emu, a built-in X server, and the PanVK driver bundled. |
| <img src="apps/panvk-test/docs/panprobe-logo-512.png" width="48" alt="PanProbe logo"> | **PanProbe** (`apps/panvk-test`) | Vulkan feature, conformance-style and performance test app. 41 tests. |

**Direct3D through PanPlay**

| API | Path | Support |
|---|---|---|
| D3D9, D3D10, D3D11 | DXVK | D3D11 feature levels 10_0, 10_1, 11_0, 11_1 |
| D3D12 | vkd3d-proton | Feature level 11_x. FL 12_x is reported unsupported and falls back to 11_1; FL 12 is deferred. |
| D3D9 to D3D11 | WineD3D-Zink | Through OpenGL, Zink and PanVK (D3D12 stays on vkd3d-proton) |
| OpenGL | Mesa Zink 26.2.4 | OpenGL games |

PanPlay also offers: Render API per game (Auto, DXVK, VKD3D, WineD3D, OpenGL (Zink), Vulkan, cnc-ddraw), a launch sheet that shows the detected graphics API, built-in Direct3D feature-level tests (D3D12 11_0 to 12_2, D3D11 10_0 to 11_1), Default or EGL present path, and MangoHud 0.8.4 (install in Components; on with every item, "full", by default; global or per-game options). The full list is in `apps/panvk-launcher/app/src/main/kotlin/dev/zenithblue/panvklauncher/WhatsNew.kt` (shown in the app after each update).

## Install

1. Download **PanPlay** from the [releases page](https://github.com/zenithblue-oss/panplay/releases/latest). The PanVK driver is bundled; the device needs `mali_kbase` (most Android phones and tablets with Mali) and Vulkan.
2. Optional: install **PanProbe** from its [releases](https://github.com/zenithblue-oss/panprobe/releases) to check your device (run all tests; 41/41 is a full pass).
3. Standalone driver packages are on the [driver releases page](https://github.com/zenithblue-oss/panvk-kbase-android/releases), for other loaders that can load an alternate Vulkan ICD. Check the checksum in the release notes.

## Usage

- **PanPlay:** add a Windows game or `.exe`, pick a Render API (Auto is fine), and launch. The Controls page and Settings > Graphics hold the HUD and MangoHud options. After a run, use the session logs screen to share logs.
- **PanProbe:** open it and run all tests. Scenario runs for automation are described in `apps/panvk-test`. Results show the `driverInfo` string so you can confirm which build ran.

## Tested devices

Builds 115 to 122i, 2026-10-29 to 2026-10-31. Raw data: the device-run folders under `worklogs/` (each has a `results.md`) and [`docs/PERF-PROGRESS.md`](docs/PERF-PROGRESS.md). "Baseline" is build 116. Each run was done on the build named in its row; most figures are single runs, so treat small percentages as noise.

| Arch | GPU | Device | How tested | PanProbe | PanPlay | Result vs build 116 |
|---|---|---|---|---|---|---|
| v6 | Mali-G72 MP18 | Galaxy S9 SM-G960F (starlte) | Firebase Test Lab | 41/41 | cube pass (122g) | D3D11 cube 96 vs 100 fps (-4 %), D3D9 equal |
| v7 | Mali-G52 MC2 | Galaxy A31 SM-A315N | Firebase Test Lab | 41/41 | cube pass (122g) | D3D11 cube -20 %, D3D9 -26 % on one run; not confirmed |
| v9 | Mali-G57 MC2 | Lenovo TB336FU | local | 41/41 | 1-9 pass | PanProbe much faster; see `docs/PERF-PROGRESS.md` |
| v9 | Mali-G78 | Pixel 6a (bluejay) | Firebase Test Lab | 41/41, 146.7 s vs 155.9 s | pass (122g/122h) | cube equal; D3D10, FL 10_0 to 11_1, D3D12 pass |
| v10 | Mali-G710 MC7 | Pixel 7 (panther) | Firebase Test Lab | 41/41 (116c, 122e/g) | cube pass (122g) | D3D11 cube -11 % on one run; not confirmed |
| v11 | Mali-G615 MC6 | Poco X6 Pro | local | 41/41 cold and warm | all passes | 122g: D3D11 cube 686 vs 505 fps (+36 %), FL 10_0 to 11_1 +45 to +80 %, D3D10 +58 %, D3D12 +27 to +50 %, cold BC decode 540 vs 5027 ms |
| v12 | Immortalis-G720 MC12 | Galaxy Tab S10 Ultra SM-X926B, SM-X920 | RTL | 41/41 | pass | 122h: D3D12 +7 %, PanProbe 8 % faster, FL fps within noise |
| v13 | Immortalis-G925 MC12 | Galaxy Tab S11 Ultra SM-X930 | RTL | 41/41 | pass | 122h: D3D11 cube +19 %, FL +11 to +17 %, D3D12 +13 %, PanProbe 9 % faster; gears equal on repeat runs |
| v14 | Mali-G1-Ultra | Galaxy Tab S12+ SM-X846B, S12 Ultra SM-X946B, S12 SM-X940 | RTL | 41/41 | scenarios 1-9 pass | 122i: equal to slightly faster, PanProbe 8 % faster (X940) |

Notes:
- "RTL" is Samsung Remote Test Lab. Firebase runs use Firebase Test Lab.
- Not every build ran on every device. Some Firebase matrices came back invalid and were not retried (see `2026-10-31-ftl-122h-vs-116/results.md`).
- On v11 the first BC decode with a cold shader cache took about 5 s on build 116; build 122g brings it down to about 0.5 s.
- No fps comparison against the older RC4 release is claimed here.

## Known issues

- Fallout 4 on the DXVK path shows a black face.
- D3D11 1 % low fps on v11 is below RC4 (an X server stall at high fps).
- Direct3D 12 feature level 12_x is not supported (reported unsupported, runs as 11_1).
- Small slowdowns in single runs on v6, v7 and v10 PanPlay cubes need an A/B on a second device.
- v15 is not fully supported.

## Building

```sh
./scripts/fetch-mesa.sh
./scripts/apply-patches.sh --profile <profile>
./scripts/build-android.sh --profile <profile>
./scripts/validate-binary.sh --abi android dist/android-<profile>/libvulkan_panfrost.so
./scripts/package-android-adpkg.sh --profile <profile>
```

The release driver is one universal `.so` for v6 to v14, built from the tree that `scripts/prepare-rc5-tree.sh` prepares (all patch families applied in strict mode). The per-arch profiles in `profiles/` (`g52-v7-jm`, `g57-v9-jm`, `g610-v10-csf`, `g615-v11-csf`, `g720-v12-csf`) are for single-arch development builds. See [`docs/RELEASE.md`](docs/RELEASE.md) for the release process and tags (`panvk-kbase-v<version>` for the driver, `panplay-v<version>` and `panprobe-v<version>` for the apps). The exact Mesa commit is pinned in `sources.lock`.

## Driver Parameters (Environment Variables)

All parameters below are read directly by the driver (`work/mesa/src/panfrost/**`, `src/vulkan/wsi/**`, `src/vulkan/runtime/**`) and take effect at process/instance/device init. Set them in a launcher container environment, a `gameloop.json` `envSets` entry, or `adb` / PanProbe `env-ab.json`.

### Performance Knobs (Phases 1–10 in `panvk-kbase-android-perf-all-phases`)

| Parameter | Default | Disable / Override | Scope & Purpose |
|---|---|---|---|
| `PANVK_KCPU_LOCKLESS` | `1` | `0` | Lockless kCPU queue wait (kbase) |
| `PANVK_KBASE_HEAP_CHUNKS` | `min(dev, 10)` | `4` (or `1..1024[,max]`) | CSF initial tiler heap chunks (`10,400` = old behavior) |
| `PANVK_JM_DISPATCH_BATCH` | `1` | `0` | JM compute dispatch batching (`v6`–`v9`) |
| `PANVK_V7_SPLIT_JOBS` | `12288` | `5120` (`1024..32768`) | JM draw job split threshold (`v6`–`v9`) |
| `PANVK_PRERAST_LAZY_DEP` | `1` | `0` | CSF lazy pre-rasterization dependency tracking |
| `PANVK_KBASE_MULTI_ATOM` | `1` | `0` | JM multi-atom submit batching |
| `PANVK_CRC_MUTABLE` | `1` | `0` | Keep CRC/TE on compatible mutable images |
| `PANVK_KBASE_COHERENT_POOLS` | `1` (if ACE-Lite/ACE) | `0` | CSF coherent memory pools (requires IO coherency) |
| `PANVK_WSI_SW_MAX_PENDING` | `3` | `1..6` (`2` in `perf-off`) | Max in-flight X11 SW present replies |
| `PANVK_JM_BARRIER_JOB` | `1` | `0` | JM inline compute barrier job |
| `PANVK_JM_DEVICE_TLS` | `1` | `0` | JM device-level per-half shared TLS/WLS |
| `PANVK_KBASE_TS_CACHE` | `1` | `0` | Per-process GPU timestamp calibration cache |
| `PANVK_PUSH_CMP` | `1` | `0` | Compare push constants before re-upload |
| `PANVK_CSF_FLUSH_ID_SELF` | `1` | `0` | CSF self-managed flush ID tracking |
| `PANVK_CSF_BATCH_DSB` | `1` | `0` | CSF batched DSB emission |
| `PANVK_DESC_BIND_CMP` | `1` | `0` | Skip redundant descriptor set binds |
| `PANVK_CSF_SKIP_IDLE_SUBQUEUES` | `1` | `0` | Skip kicking idle CSF subqueues |
| `PANVK_WAIT_ANY_BACKOFF` | `1` | `0` | Backoff polling in multi-sync waits |

### Core Performance Knobs (`panvk_perf_knobs.h`, on unless `0`)

| Parameter | Default | Scope & Purpose |
|---|---|---|
| `PANVK_CSF_FS_IDLE_CLEAN` | `1` | CSF fragment-shader idle clean optimization |
| `PANVK_DB_ALT` | `1` | Alternate depth-bounds path |
| `PANVK_DEPTH_BOUNDS` | `1` | Depth bounds test enable |
| `PANVK_CSF_INDIRECT_REEMIT` | `1` | CSF indirect draw re-emit optimization |
| `PANVK_CSF_DESC_DIRTY` | `1` | CSF descriptor dirty tracking |
| `PANVK_VB_DIRTY_CMP` | `1` | Skip unchanged vertex buffer descriptor writes |
| `PANVK_PRERAST_FAST_SKIP` | `1` | Fast-skip inactive `gpu_prerast` stages |
| `PANVK_DESC_POOL_HINT` | `1` | Descriptor pool sizing hint |
| `PANVK_WSI_SW_CACHED` | arch-dependent | Cached staging readback for X11 SW WSI (`1` / `0`) |
| `PANVK_WSI_SW_DEFER_REPLY` | `1` | Defer X11 SW present reply until next frame |
| `PANVK_ANDROID_PRESENT_FENCE` | `1` | Android present fence handling |
| `PANVK_ANDROID_PRESENT_THREAD` | `1` | Dedicated Android present thread |
| `PANVK_PRELOAD_BARRIER_TRACK` | `1` | Track barriers across renderpass preload |
| `PANVK_LOGICOP_FPK` | `1` | Logic-op forward pixel kill handling |
| `PANVK_V9_JM_MERGE_WG` | `1` | Merge workgroups in v9 JM compute/dispatch jobs |
| `PANVK_PRERAST_MERGE_WG` | `1` | Merge workgroups in `gpu_prerast` kernels |

### Kbase, Memory, Sync, DVFS & Timestamps

| Parameter | Default | Values / Purpose |
|---|---|---|
| `PANVK_KBASE_DMA_HEAP` | auto | Override DMA-heap allocation path |
| `PANVK_KBASE_DVFS` | `none` | `auto`, `default`, `max`, `none`, or frequency in kHz |
| `PANVK_KBASE_EVENT_BATCH` | default | Batch kbase event polling |
| `PANVK_KBASE_EVICTABLE` | `0` | Enable evictable kbase BOs (`0`/`1`) |
| `PANVK_KBASE_IMPORT_CLEAR` | default | Clear behavior for imported DMA-buf BOs |
| `PANVK_KBASE_IMPORT_SET` | default | Set behavior for imported DMA-buf BOs |
| `PANVK_KBASE_IMPORT_SYNC` | CSF: auto, JM: `arch == 9` | Cache sync for imported BOs (`0`/`1`) |
| `PANVK_KBASE_JM_WARMUP` | `0` | JM clock warm-up (`1` = 2 s once per process) |
| `PANVK_KBASE_JM_WARMUP_MS` | `2000` | JM warm-up duration in ms |
| `PANVK_KBASE_KCPU_SYNC` | default | kCPU sync mode override |
| `PANVK_KBASE_STRICT_DEVICE_CLOCK` | `1` | Strict `shaderDeviceClock` reporting (`0` = 114 behavior) |
| `PANVK_KBASE_TILER_IR` | `1` on v11/v12/v13 | Tiler OOM incremental rendering (`0`/`1`) |
| `PANVK_KBASE_TS_CALIBRATE` | CSF: `0`, JM: auto | Timestamp calibration (`0` = keep `cntfrq`, `1` = measure) |
| `PANVK_KBASE_TS_CAL_MS` | default | Timestamp calibration window in ms |
| `PANVK_KBASE_UNCACHED_HEAP` | `1` | Use `/dev/dma_heap/system-uncached` for non-coherent `HOST_COHERENT` BOs |
| `PANVK_KBASE_USER_CACHE_SYNC` | `1` | `0` forces cache sync through kernel |
| `PANVK_KBASE_WAIT_STATS` | `0` | Log kbase wait statistics (`1`) |
| `PANVK_KBASE_ZERO_ALL` | `0` | Zero all newly allocated kbase BOs (`1`) |
| `PANVK_MEM_BUDGET` | auto | Override reported memory budget |
| `PANVK_MEM_BUDGET_HEADROOM_MB` | `0` | Extra memory budget headroom (MiB) |
| `PANVK_MEM_BUDGET_PRESSURE` | `1` | Enable memory pressure adjustment (`0`/`1`) |
| `PANVK_MEM_BUDGET_RESERVE_MB` | auto (RAM-based) | Reserved system RAM deducted from budget (MiB) |
| `PANVK_POOL_FLUSH_FULL` | `0` | Flush entire mempool instead of dirty range |
| `PANVK_QUERY_UNCACHED` | default | Use uncached memory for query pools |
| `PANVK_NULLIMG_INBOUNDS` | `1` | In-bounds null image descriptor handling |
| `PANVK_UTRACE_CLONE_MEM_SIZE` | `0xa00000` | utrace clone buffer size (bytes) |

### CSF Frontend (`v10`–`v14`)

| Parameter | Default | Values / Purpose |
|---|---|---|
| `PANVK_KBASE_ASYNC_HEAP_TERM` | `1` | Asynchronous CSF tiler heap termination |
| `PANVK_KBASE_GPU_SEMAPHORE_WAITS` | `1` | GPU-side waits for same-queue kbase semaphores |
| `PANVK_KBASE_HEAP_EAGER_TERM` | `1` | Eagerly terminate retired tiler heaps |
| `PANVK_KBASE_HEAP_RENEW_INTERVAL` | built-in | Interval between tiler heap renewals |
| `PANVK_KBASE_HEAP_RENEW_WORK` | built-in | Work threshold triggering tiler heap renewal |
| `PANVK_KBASE_HEAP_SLOTS` | built-in | Number of live tiler heap descriptor slots (max `64`) |
| `PANVK_KBASE_HEAP_TERM_MAX` | `2` | Max retired heaps kept in term backlog |
| `PANVK_CRC_KEEP_ON_CLEAR` | `0` | Keep CRC state across clear |
| `PANVK_FAN_CHUNKS` | `0` | Chunked indirect/restart triangle fans |
| `PANVK_TILER_LAYER_BUDGET` | `1` | Per-layer tiler descriptor budgeting |
| `PANVK_TLS_FREE_OLD` | `1` | Free superseded CSF TLS buffers |
| `PANVK_TLS_SHRINK_MS` | `10000` | Idle delay before shrinking CSF TLS (ms) |
| `PANVK_TLS_SPARSE` | `PAN_ARCH < 14` | Sparse-backed CSF TLS allocation |
| `PANVK_ZS_PRELOAD_ALWAYS` | `0` | Force always ZS preload (`0` = INTERSECT on v11+) |
| `PANVK_CS_TRACEBUF_SIZE` | built-in | CSF command stream trace buffer size |
| `PANVK_DESC_TRACEBUF_SIZE` | built-in | CSF descriptor trace buffer size |

### JM Frontend (`v6`–`v9`), Bifrost v7 & Valhall v9

| Parameter | Default | Values / Purpose |
|---|---|---|
| `PANVK_OVERLAP` | `1` | Overlap vertex/tiler work across consecutive passes |
| `PANVK_NO_SMC` | `0` | Disable `shader_modifies_coverage` (`1`, debug A/B) |
| `PANVK_SKIP_FS` | `0` | Skip fragment shading (debug A/B) |
| `PANVK_FORCE_EARLYZS` | default | Force early-Z/S |
| `PANVK_JM_CMD_POOL_AUTOTRIM` | `1` | Auto-trim JM command pools |
| `PANVK_JM_RESET_FLUSH` | `once` | `once` or `batch` reset flush mode |
| `PANVK_TEX_WATERFALL` | `1` | Divergent texture index waterfall: `0` off, `1` NonUniform, `all` all |
| `PANVK_DI_TEX_MAX` | `PANVK_V7_UAB_MAX` | Max dynamic-index textures |
| `PANVK_V7_IDVS` | auto | `-1` default rules, `0` never, `1` force on quirked GPUs |
| `PANVK_V7_DESC_REORDER` | `1` | Reorder v7 descriptors (compile-time hashed) |
| `PANVK_V7_TEXEL_WIDTH` | `1` | Store texel buffer element count in descriptor pad word |
| `PANVK_V7_DESC_DIRTY` | `1` | Per-set descriptor dirty tracking |
| `PANVK_V7_PUSH_CACHE` | `1` | Upload push uniforms only when dirty |
| `PANVK_V7_ATTR_CACHE` | `1` | Reuse unchanged direct-draw attribute tables |
| `PANVK_V7_SPLIT_HEAP` | `1` (needs `PANVK_OVERLAP=1`) | One tiler heap BO per overlap half |
| `PANVK_V7_TESS_GS_TIGHT` | `1` | Tight v7 tessellation/GS sizing |
| `PANVK_V7_TLS_SHARE` | `1` | Share TLS/WLS across batches in a command buffer |
| `PANVK_V7_ALT_REBIND_DIRTY` | default | Alternate dirty-rebind tracking |
| `PANVK_V7_CBC_AFBC` | default | Bifrost AFBC control |
| `PANVK_V7_FS_COPY_ONCE` | `1` | Copy v7 fragment shader once |
| `PANVK_V7_GROW_STEP` | default | Growable BO commit step (pages) |
| `PANVK_V7_GS_DESC` | default | v7 GS descriptor override |
| `PANVK_V7_MINMAX` | default | v7 index min/max override |
| `PANVK_V7_QUERY_BEGIN_SERIAL` | default | Serialize JM query begin |
| `PANVK_V7_QUERY_END_DEFER` | default | Defer JM query end |
| `PANVK_V7_RAW_CLOCK` | default | Use raw GPU clock counter on JM |
| `PANVK_V7_RIA2` | `1` | Advertise `robustImageAccess2` on v7 |
| `PANVK_V7_TESS_BATCH_DRAWS` | `4` | Draws per v7 tessellation batch |
| `PANVK_V7_TESS_BATCH_MB` | default | Memory cap per v7 tessellation batch (MiB) |
| `PANVK_V9_FAN_CLAMP` | default | Clamp fan vertex counts on v9 |
| `PANVK_V9_PRERAST_ARENA_LAZY` | `1` | Lazily allocate v9 `gpu_prerast` arena |
| `PANVK_V9_RT128` | unset | v9 128-bit render-target workaround toggle |
| `PANVK_V9_SPLIT_BASE_INST` | default | Split v9 draws on base instance |
| `PANVK_V9_TESS_EXACT` | default | Exact v9 tessellation path |
| `PANVK_V9_TILER_HEAP_MB` | `512` (per half) | v9 tiler heap size (MiB) |

### BC Emulation, Tessellation, Geometry & Sparse

| Parameter | Default | Values / Purpose |
|---|---|---|
| `PANVK_BC_MODE` | `lowmem` | `lowmem` (ETC2/EAC transcoded) or `exact` |
| `PANVK_BC_AFRC` | `16` / `24` / `32` | AFRC bitrate target for BC8/BC12/other |
| `PANVK_BC_BC6H` | default | `astc`, `astc_sf`, or default decode |
| `PANVK_BC_BC6H_DECODE` | default | `block` or `fragment` |
| `PANVK_BC_BC7_DECODE` | default | `fast` or `granite` |
| `PANVK_BC_DECODE_TEXEL` | `1` | Per-texel BC decode toggle |
| `PANVK_BC_LM_BATCH` | `4096` | Lowmem BC batch size |
| `PANVK_BC_LM_OPTS` | default | Lowmem BC encoder options bitmask |
| `PANVK_BC_LM_WG` | `8x8` | Lowmem BC compute workgroup size (`WxH`) |
| `PANVK_BC_PREWARM` | `1` | Prewarm BC transcoder pipelines |
| `PANVK_BC_RAW` | `lazy` | Raw BC shadow mode (`lazy` or eager) |
| `PANVK_BC_RAW_DIR` | `$TMPDIR`/app cache | Directory for raw BC spill cache |
| `PANVK_BC_RAW_FLIP` | `0` | Raw BC flip debug option |
| `PANVK_BC_RAW_MIN` | `65536` | Minimum size (bytes) for raw BC path |
| `PANVK_BC_RAW_PIN` | `0` | Pin raw BC data in memory |
| `PANVK_BC_RAW_STALE` | `1` | Raw BC staleness tracking |
| `PANVK_BC_XC_FIXED` | `1` | Fixed transcoder path |
| `PANVK_GPU_PRERAST_ARENA` | arch-dependent | `eager` forces eager `gpu_prerast` arena allocation |
| `PANVK_GS_PT_SKIP` | `1` | Skip pass-through geometry shaders |
| `PANVK_TESS_ARENAS` | `2` | Alternating tessellation arenas (`1` or `2`) |
| `PANVK_TESS_DRAWBARRIER` | default | Insert barrier per tessellation draw |
| `PANVK_TESS_FUSE` | `1` | Fuse tessellation setup kernels |
| `PANVK_TESS_FUSE_GEN_MAX` | `64` | Max gen limit for fused tessellation |
| `PANVK_TESS_NOCULL` | default | Disable culling in tessellation |
| `PANVK_TESS_SETUP_STEP` | `1` | Tessellation setup step fusion |
| `PANVK_TESS_VS_REGION_MB` | `8` | Tessellation VS region size (MiB; `32` = old) |
| `PANVK_TESS_WINDING_INLINE` | `1` | Inline tessellation winding calculation |
| `PANVK_TESS_GS_MAX_PRIMS` | built-in | Max primitives for tessellation+GS path |
| `PANVK_SPARSE_SHADOW` | `0` | Enable bounded shadow-tile sparse residency on CSF `v10`–`v14` |
| `PANVK_SPARSE_CAP_MB` | `256` | Context shadow sparse budget cap (MiB) |
| `PANVK_SPARSE_MAX_REGIONS` | `4096` | Max shadow sparse regions per resource/context |

### Command Pools, Logging, WSI & Generic Mesa/Vulkan

| Parameter | Default | Values / Purpose |
|---|---|---|
| `PANVK_CMD_POOL_AUTOTRIM` | `1` | Auto-trim command pools |
| `PANVK_CMD_POOL_AUTOTRIM_WINDOW` | `64` | Auto-trim window (submissions) |
| `PANVK_CMD_POOL_TRIM` | default | Command pool trim override |
| `PANVK_CMD_SLAB_CACHE` | `1` | Reuse command stream slabs |
| `PANVK_CMD_SLAB_CACHE_MS` | `2000` | Slab cache retention time (ms) |
| `PANVK_CS_CHUNK_KB` | `4` | CS chunk size in KiB (`64` = old) |
| `PANVK_CS_FLUSH_USED` | `1` | Flush only used bytes of CS chunks |
| `PANVK_FPS_LOG` | unset | Path template for driver FPS log (`%p` = PID) |
| `PANVK_FPS_LOG_MS` | `1000` | Driver FPS log interval (ms) |
| `PANVK_GPU_STATS` | unset | Path to dump GPU memory/stat counters |
| `PANVK_MEM_LOG` | unset | Enable periodic memory report logging |
| `PANVK_MEM_LOG_MS` | `10000` | Memory report interval (ms) |
| `PANVK_TRACE` | `0` | `1` enables `PANVK_TRACE_PRINTF` logs |
| `PANVK_KBASE_DRI3` | default | Force/override DRI3 on kbase |
| `WSI_X11_TERMUX` | unset | Termux X11 WSI compatibility flag |
| `PANDECODE_DUMP_FILE` | unset | Dump path for pandecode |
| `PAN_GPU_ID` | unset | GPU ID override for `drm-shim` only |
| `PAN_I_WANT_A_BROKEN_VULKAN_DRIVER` | unset | Bypass conformant-driver guard |
| `MESA_VK_WSI_CREATE_LOG` | `0` | Log swapchain creation |
| `MESA_VK_WSI_DEBUG` | unset | Comma list: `buffer`, `sw`, `noshm`, `linear`, `dxgi`, `nowlts` |
| `MESA_VK_WSI_HEADLESS_SWAPCHAIN` | `0` | Enable headless swapchain path |
| `MESA_VK_WSI_PRESENT_MODE` | unset | Override present mode (e.g. `fifo`, `mailbox`, `immediate`) |
| `MESA_VK_X11_SW_REFRESH_HZ` | unset | Override X11 SW swapchain refresh rate (Hz) |
| `MESA_VK_X11_SW_TIMING` | `0` | Log X11 SW present timing |
| `MESA_VK_ABORT_ON_DEVICE_LOSS` | `0` | Abort process on `VK_ERROR_DEVICE_LOST` |
| `MESA_VK_ENABLE_SUBMIT_THREAD` | default | Force async Vulkan submit thread (`0`/`1`) |
| `MESA_VK_MAX_TIMEOUT` | default | Cap Vulkan wait timeouts |
| `MESA_VK_TRACE` | unset | Vulkan trace mode |
| `MESA_VK_TRACE_FRAME` | unset | Trace specific frame number |
| `MESA_VK_TRACE_PER_SUBMIT` | `0` | Flush trace per queue submit |
| `VK_ENABLE_PIPELINE_CACHE` | `1` | Enable/disable Vulkan runtime pipeline cache |

### `PANVK_DEBUG` Flags

Comma-separated values accepted by `PANVK_DEBUG`:
`startup`, `nir`, `trace`, `sync`, `noafbc`, `linear`, `dump`, `cs`, `copy_gfx`, `force_simultaneous`, `implicit_others_inv`, `force_blackhole`, `wsi_no_afbc`, `no_wb_mmap`, `no_user_mmap_sync`, `cached_before_coherent`, `no_extended_va_range`, `hsr_prepass`, `no_crc`, `kbase_diag`, `gpu_prerast`, `no_bc_emul`, `no_gs`, `robust_ssbo_vec`, `bc_compute`, `bc_wide`, `bc_timing`, `no_tess`, `ria2`.

## Commands

### 1. Prepare Tree & Build Universal Driver

```sh
# Check patch-series hash matches sources.lock
python3 scripts/compute-patch-series-id.py --profile g615-v11-csf

# Fetch pinned Mesa commit and apply universal patch series (v6-v14)
./scripts/fetch-mesa.sh
./scripts/apply-patches.sh --profile g615-v11-csf

# Optional: build target NDK deps (build-android.sh also calls this automatically)
./scripts/build-android-deps.sh --api 29 --ndk /opt/android-sdk/ndk/29.0.14206865

# Build stripped arm64-v8a libvulkan_panfrost.so
# (set PKG_CONFIG_PATH if LLVMSPIRVLib is installed in a custom prefix)
PKG_CONFIG_PATH=/var/tmp/panvk/spirv23-install/lib/pkgconfig \
PANVK_JOBS=8 \
  ./scripts/build-android.sh --profile g615-v11-csf --ndk /opt/android-sdk/ndk/29.0.14206865

# Package standalone launcher driver zips (adrenotools, winlator, bannerlator, cmod, ludashi, gamehub)
./scripts/package-launcher-zips.sh \
  --so dist/android-g615-v11-csf/libvulkan_panfrost.so \
  --version v0.1.0-perf-all \
  --outdir dist
```

### 2. Build PanProbe & PanPlay APKs

```sh
ROOT="$PWD"
SO="$ROOT/dist/android-g615-v11-csf/libvulkan_panfrost.so"

# PanProbe (bundles rc4 comparison slot + rc5 newly built driver)
cd "$ROOT/apps/panvk-test"
./gradlew --no-daemon assembleDebug \
  -PpanvkSoRc4=/path/to/libvulkan_panfrost_rc4.so \
  -PpanvkSoRc5="$SO" \
  -PpanvkVulkanInclude="$ROOT/work/mesa/include"

# PanPlay (add -PpanvkSoAb=<id>=<path> to pack an extra A/B driver inside the APK)
cd "$ROOT/apps/panvk-launcher"
./gradlew --no-daemon assembleDebug \
  -PpanvkSo="$SO" \
  -PcomponentsDir=/var/tmp/panvk/components \
  -Pdx12AssetsDir=/var/tmp/panvk/dl-squidroom
```

### 3. Run PanProbe (Local ADB & Firebase Test Lab)

```sh
# Local ADB device (full autorun on bundled rc5 slot)
adb -s <SERIAL> shell rm -f /sdcard/Android/data/dev.zenithblue.panvktest/files/autorun.txt
./scripts/rtl-panprobe-apk.sh -d rc5 -t 600 -o test-results/<label> <SERIAL> \
  apps/panvk-test/app/build/outputs/apk/debug/app-debug.apk

# Local ADB with env-ab passes (scenario 3, e.g. PANVK_SPARSE_SHADOW=1 on CSF)
adb -s <SERIAL> push panprobe-env-ab.json /data/local/tmp/panprobe-env-ab.json
adb -s <SERIAL> shell am start -a com.google.intent.action.TEST_LOOP \
  -n dev.zenithblue.panvktest/.MainActivity --ei scenario 3 --ez uploadDryRun true

# Multi-variant driver sweep (directory list holding libvulkan_panfrost.so)
./scripts/rtl-v7-panprobe.sh -o test-results/<label> <SERIAL> <dir1> <dir2>

# Firebase Test Lab (scenario 2 = rc5 full suite; scenario 3 = env-ab.json)
./scripts/firebase-panprobe.sh <model> <api> apps/panvk-test/app/build/outputs/apk/debug/app-debug.apk
gcloud firebase test android run --project panvk-device-test --type game-loop \
  --app apps/panvk-test/app/build/outputs/apk/debug/app-debug.apk \
  --device "model=panther,version=33" --scenario-numbers 3 \
  --other-files "/data/local/tmp/panprobe-env-ab.json=panprobe-env-ab.json" \
  --timeout 15m --results-dir "panprobe/panther-33-$(date +%Y%m%d-%H%M%S)"
```

### 4. Run PanPlay Benchmarks, Feature Levels & Driver A/B (vs `v26.3.1`)

Built-in scenarios in `apps/panvk-launcher/app/src/main/assets/gameloop.json`:
`1` `d3d11`, `2` `d3d9`, `3` `both`, `4` `ab` (`old` vs `default`), `5` `d3d12`, `6` `d3d12gears`, `7` `d3d12fl` (`11_0`–`12_2`), `8` `d3d11fl`, `9` `fl-quick`, `10` `wsi-ab`, `11` `driver-ab`.

```sh
# Install PanPlay and run any scenario locally
adb -s <SERIAL> install -r -t apps/panvk-launcher/app/build/outputs/apk/debug/app-debug.apk
adb -s <SERIAL> shell am start -a com.google.intent.action.TEST_LOOP \
  -n dev.zenithblue.panvklauncher/.MainActivity --ei scenario 7

# Run with a custom override JSON (e.g. A/B perf-off vs default, PANPLAY_XTIMING=1, or PANVK_SPARSE_SHADOW=1)
adb -s <SERIAL> push override.json /data/local/tmp/override.json
adb -s <SERIAL> shell am start -a com.google.intent.action.TEST_LOOP \
  -n dev.zenithblue.panvklauncher/.MainActivity --ei scenario 1 \
  --es gameloop_config /data/local/tmp/override.json

# Pull results & logcat
adb -s <SERIAL> pull /sdcard/Android/data/dev.zenithblue.panvklauncher/files/gameloop/. test-results/gameloop/
adb -s <SERIAL> logcat -d -s PanPlayGameLoop:I XTiming:I MESA:I

# Firebase Test Lab PanPlay run (auto-loads /data/local/tmp/panplay-gameloop.json)
gcloud firebase test android run --project panvk-device-test --type game-loop \
  --app apps/panvk-launcher/app/build/outputs/apk/debug/app-debug.apk \
  --device "model=panther,version=33" --scenario-numbers 1 \
  --other-files "/data/local/tmp/panplay-gameloop.json=override.json" \
  --timeout 30m --results-dir "panplay/panther-33-$(date +%Y%m%d-%H%M%S)"
```

Example `override.json` comparing the public `v26.3.1` release `.so` against the bundled build (without rebuilding the APK):

```json
{
  "warmupSec": 10,
  "measureSec": 30,
  "env": { "PANPLAY_XTIMING": "1" },
  "installDrivers": {
    "v2631": "/data/local/tmp/libvulkan_panfrost_26.3.1.so"
  },
  "envSets": {
    "v2631": { "note": "release v26.3.1", "driver": "v2631", "env": {} },
    "v27-default": { "note": "new build defaults", "env": {} },
    "v27-perf-off": { "note": "disable Phases 1-10 knobs", "env": { "PANVK_KBASE_COHERENT_POOLS": "0" } }
  },
  "scenarios": {
    "1": {
      "name": "vs-2631",
      "tasks": ["d3d11", "d3d9", "d3d9_uncapped", "d3d12", "d3d12gears"],
      "envSets": ["v2631", "v27-default", "v27-perf-off"]
    }
  }
}
```

Download the `v26.3.1` reference `.so` and push it to the device:

```sh
curl -fsSL -o SHA256SUMS https://github.com/zenithblue-oss/panvk-kbase-android/releases/download/panvk-kbase-v26.3.1/SHA256SUMS
curl -fsSL -o libvulkan_panfrost-android-aarch64.so \
  https://github.com/zenithblue-oss/panvk-kbase-android/releases/download/panvk-kbase-v26.3.1/libvulkan_panfrost-android-aarch64.so
grep 'libvulkan_panfrost-android-aarch64.so' SHA256SUMS | sha256sum -c -
adb -s <SERIAL> push libvulkan_panfrost-android-aarch64.so /data/local/tmp/libvulkan_panfrost_26.3.1.so
```

### 5. Debugging & Bisecting Regressions

```sh
# Pull GCS artifacts after a Firebase Test Lab run
gcloud storage cp -r "gs://<bucket>/<results-dir>/*" test-results/<dir>/

# Symbolize a tombstone offset against the unstripped build .so
/opt/android-sdk/ndk/29.0.14206865/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-symbolizer \
  -e build/android-bionic/src/panfrost/vulkan/libvulkan_panfrost.so -f -i 0x<offset>
```

## Layout

```text
sources.lock          exact Mesa commit + reference repos (no moving branches)
profiles/             per-GPU Kbase profiles (arch/gpu-id/frontend/uapi)
patches/              qualified patch families
meson/                cross files (android-aarch64, linux-aarch64-native)
scripts/              fetch / patch / build / package / validate / release
tests/                kbase-probe, vulkan-smoke, compute, offscreen, ahb, ...
apps/                 PanPlay (panvk-launcher) and PanProbe (panvk-test)
docs/                 architecture, build, matrix, perf, runtime features, ...
worklogs/             device run logs and results
```

More: [`docs/RUNTIME-FEATURES.md`](docs/RUNTIME-FEATURES.md) (Vulkan features and extensions, what is and is not supported), [`docs/APP-COMPATIBILITY.md`](docs/APP-COMPATIBILITY.md), [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md), [`CHANGELOG.md`](CHANGELOG.md).

## License

Mesa code remains under its upstream licenses (see `LICENSES/` and
`NOTICE.md`). Build/patch/test scaffolding in this repository is MIT unless
otherwise noted.

## Credits

This project builds on the work of many people. Thank you.

### Driver

- [Mesa](https://gitlab.freedesktop.org/mesa/mesa) / PanVK and Panfrost (MIT): the driver this project patches. Pinned commit in `sources.lock`.
- Arm `mali_kbase` UAPI headers (Linux kernel, GPL-2.0 WITH Linux-syscall-note): vendored, see `NOTICE.md`.
- [wonderkast02/panvk-g720-kbase-csf](https://github.com/wonderkast02/panvk-g720-kbase-csf): CSF / Valhall and 5th Gen reference (kmod backend, CSF lifecycle, AHB, sync, G720 tessellation).
- [LukeValen/panvk-mali-g52](https://github.com/LukeValen/panvk-mali-g52): JM / Bifrost reference.
- [Noysz/panvk-g99-jm](https://github.com/Noysz/panvk-g99-jm) (MIT): JM / Valhall v9 reference. Ported or used as reference in `jm-v9` 003 (multiview/layered, 0042/0048), 007 (resubmit reset, 0072), 008 (async submit events, 0068), 009 (multi-draw indirect, 0044/0039), 010 (robustness2, 0045/0071), 011-013 (XFB, GS and streams, clip/cull, 0060/0063-0066), 014 (tessellation, 0062), 015 (multiViewport, 0066), 016 (queries, 0067) and 018 (per-sample shading and VMR, 0059).
- [FristOneRR-Panvk-Source](https://github.com/FristOneRR-Admin/FristOneRR-Panvk-Source) (Mesa MIT headers): base of the JM kbase submission and v9 JM backend (`jm-v9` 001/002).
- [bmdhacks/malisx2](https://github.com/bmdhacks/malisx2) (MIT): v9 id table (`jm-v9` 021) and kbase JM fixes: atom layout probe, fault propagation, teardown wait (022) and tiler heap commit (023).
- [JimVulkan/mali-panvk](https://github.com/JimVulkan/mali-panvk) (MIT): fill mode reference (`jm-v9` 019).
- Upstream Mesa merge requests [!43414](https://gitlab.freedesktop.org/mesa/mesa/-/merge_requests/43414) (G68 model row), [!37969](https://gitlab.freedesktop.org/mesa/mesa/-/merge_requests/37969) (poly_heap on JM) and [!44535](https://gitlab.freedesktop.org/mesa/mesa/-/merge_requests/44535) (kraid on all Valhall GPUs): v9 references.
- [m8l8th814n-eng/mesa-gs101](https://github.com/m8l8th814n-eng/mesa-gs101): G77/G78 model rows and the G78 transaction elimination finding (facts only, no code; `jm-v9` 021).
- faux123: release notes reporting that cleaning the cache of imported memory before submit fixes black dashes in 32-bit DXVK games (fact only; `jm-v9` 024).
- [nangitagamer777-art/PanVK-kbase](https://github.com/nangitagamer777-art/PanVK-kbase) and [Panvk_Kmod](https://github.com/nangitagamer777-art/Panvk_Kmod): implementation history and secondary reference.
- [GunaCharanTeja/panvk-kbase-android](https://github.com/GunaCharanTeja/panvk-kbase-android) (MIT): the cheap BC3 alpha / BC4 / BC5 endpoint-pair-table encoders and the BC1-to-ETC2 encoder ideas ported (adapted, not copied wholesale) into `csf-v11` 206 for the RC5 bc4 BC mode.
- [leegao/bcn_layer](https://github.com/leegao/bcn_layer) (MIT) with libGPUCounters, and [leegao/mesa-funnymdzz](https://github.com/leegao/mesa-funnymdzz): BCn compatibility and secondary references.
- [Khronos](https://www.khronos.org/) Vulkan headers, registry and [VK-GL-CTS](https://github.com/KhronosGroup/VK-GL-CTS): API definitions and conformance testing.

### PanPlay

- [Winlator](https://github.com/brunodev85/winlator) (LGPL-2.1): built-in X server, renderer and touchpad view (vendored in `apps/panvk-launcher/third_party/winlator`).
- [Wine](https://gitlab.winehq.org/wine/wine) (LGPL-2.1-or-later) and Valve's [Proton](https://github.com/ValveSoftware/Proton), via the [GameNative proton-wine](https://github.com/GameNative/proton-wine) arm64ec build. Wine 11.19 `d3dcompiler_43` / `wined3d` (with vkd3d-shader) as the HLSL compiler fix.
- [GameNative](https://github.com/GameNative): `imagefs_bionic` Android userland for Wine.
- [FEX-Emu](https://github.com/FEX-Emu/FEX) (MIT): x86 / x86-64 emulation (ARM64EC and WoW64).
- [DXVK](https://github.com/doitsujin/dxvk) (Zlib): Direct3D 8/9/10/11 to Vulkan.
- [vkd3d-proton](https://github.com/HansKristian-Work/vkd3d-proton) (LGPL-2.1): Direct3D 12 to Vulkan.
- [cnc-ddraw](https://github.com/FunkyFr3sh/cnc-ddraw) (MIT): DirectDraw renderer for old games.
- Microsoft Visual C++ Redistributable (MFC140, VCOMP140): redistributed under Microsoft's redistribution terms.
- [llvm-mingw](https://github.com/mstorsjo/llvm-mingw): Windows cross toolchain for FEX, DXVK and vkd3d-proton.
- [Apache Commons Compress](https://commons.apache.org/proper/commons-compress/) (Apache-2.0), [XZ for Java](https://tukaani.org/xz/java.html) (0BSD) and [zstd-jni](https://github.com/luben/zstd-jni) (BSD-2-Clause): archive unpacking.

### PanProbe and both apps

- [Android Jetpack / AndroidX and Jetpack Compose](https://developer.android.com/jetpack) (Apache-2.0): app UI.
- Android NDK and the Vulkan loader on Android: native test runner and Vulkan info.

Full license notices: `NOTICE.md`, `LICENSES/` and `apps/panvk-launcher/app/src/main/assets/components-NOTICE.txt`.
