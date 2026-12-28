# Driver environment variables

The patched driver reads these (`src/panfrost/**`, `src/vulkan/wsi/**`, `src/vulkan/runtime/**` in the Mesa tree) at process, instance or device init. Names and defaults were checked against the build 122i (v26.3.1) source, that is the pinned Mesa commit plus `patches/`. Set them in a launcher container environment, a PanPlay `gameloop.json` `envSets` entry, `adb`, or a PanProbe `env-ab.json`.

## Core performance knobs

Declared in `panvk_perf_knobs.h`. Each one is on unless set to `0`.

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
| `PANVK_WSI_SW_CACHED` | `1` (`0` on v11) | Cached staging readback for X11 software WSI (`1` / `0`). Unset lets the driver probe per swapchain; setting it forces one mode |
| `PANVK_WSI_SW_DEFER_REPLY` | `1` | Defer X11 SW present reply until next frame |
| `PANVK_ANDROID_PRESENT_FENCE` | `1` | Android present fence handling |
| `PANVK_ANDROID_PRESENT_THREAD` | `1` | Dedicated Android present thread |
| `PANVK_PRELOAD_BARRIER_TRACK` | `1` | Track barriers across renderpass preload |
| `PANVK_LOGICOP_FPK` | `1` | Logic-op forward pixel kill handling |
| `PANVK_V9_JM_MERGE_WG` | `1` | Merge workgroups in v9 JM compute/dispatch jobs |
| `PANVK_PRERAST_MERGE_WG` | `1` | Merge workgroups in `gpu_prerast` kernels |

## Kbase, memory, sync, DVFS and timestamps

| Parameter | Default | Values / Purpose |
|---|---|---|
| `PANVK_KBASE_HEAP_CHUNKS` | `min(dev, 4)` | CSF initial tiler heap chunks, `N[,max]` (`N` 1..1024, `max` 8..4096) |
| `PANVK_KBASE_COHERENT_POOLS` | `0` | Opt-in CSF coherent memory pools (needs ACE-Lite or ACE IO coherency) |
| `PANVK_KBASE_DMA_HEAP` | `/dev/dma_heap/system` | DMA-heap device path |
| `PANVK_KBASE_DVFS` | `none` | `auto`, `default`, `max`, `none`, or frequency in kHz |
| `PANVK_KBASE_EVENT_BATCH` | `1` | Batch kbase event reads (`0` = one at a time) |
| `PANVK_KBASE_EVICTABLE` | `0` | Opt-in evictable slabs (`1..64`) |
| `PANVK_KBASE_IMPORT_CLEAR` | unset | Bit mask of import flags to clear for imported DMA-buf BOs |
| `PANVK_KBASE_IMPORT_SET` | unset | Bit mask of import flags to set for imported DMA-buf BOs |
| `PANVK_KBASE_IMPORT_SYNC` | CSF: auto, JM: `arch == 9` | Cache sync for imported BOs (`0`/`1`) |
| `PANVK_KBASE_JM_WARMUP` | `0` | JM clock warm-up (`1` = 2 s once per process) |
| `PANVK_KBASE_JM_WARMUP_MS` | `2000` | JM warm-up duration in ms |
| `PANVK_KBASE_KCPU_SYNC` | off | `1` enables the kCPU queue sync path (CSF) |
| `PANVK_KBASE_STRICT_DEVICE_CLOCK` | `1` | Strict `shaderDeviceClock` reporting (`0` = 114 behavior) |
| `PANVK_KBASE_TILER_IR` | `1` on v11/v12/v13; Mesa 27: `0` there from kbase uAPI 1.34 on | One queue group for all subqueues, with tiler OOM incremental rendering (`0`/`1`). v26.3.1 has `1` on v11/v12/v13 for every uAPI version; there `0` makes `vkCreateDevice` work on Mali-G715 with uAPI 1.38, on Android 14 and 17. With `0`, a full tiler heap means device lost |
| `PANVK_KBASE_TS_CALIBRATE` | CSF: `0`, JM: auto | Timestamp calibration (`0` = keep `cntfrq`, `1` = measure) |
| `PANVK_KBASE_TS_CAL_MS` | `5` | Timestamp calibration window in ms (`1..1000`) |
| `PANVK_KBASE_UNCACHED_HEAP` | `1` | Use `/dev/dma_heap/system-uncached` for non-coherent `HOST_COHERENT` BOs |
| `PANVK_KBASE_USER_CACHE_SYNC` | `1` | `0` forces cache sync through kernel |
| `PANVK_KBASE_WAIT_STATS` | `0` | Log kbase wait statistics (`1`) |
| `PANVK_KBASE_ZERO_ALL` | `0` | Zero all newly allocated kbase BOs (`1`) |
| `PANVK_MEM_BUDGET` | unset | `honest` reports a budget that includes driver-private memory |
| `PANVK_MEM_BUDGET_HEADROOM_MB` | `0` | Extra memory budget headroom (MiB) |
| `PANVK_MEM_BUDGET_PRESSURE` | `1` | Enable memory pressure adjustment (`0`/`1`) |
| `PANVK_MEM_BUDGET_RESERVE_MB` | `256` up to 8 GiB RAM, else `0` | Reserved system RAM deducted from budget (MiB) |
| `PANVK_POOL_FLUSH_FULL` | `0` | Flush entire mempool instead of dirty range |
| `PANVK_QUERY_UNCACHED` | `0` | `1` puts query pools in uncached memory |
| `PANVK_NULLIMG_INBOUNDS` | `1` | In-bounds null image descriptor handling |
| `PANVK_UTRACE_CLONE_MEM_SIZE` | `0x10000` | utrace clone buffer size in bytes (`0xa00000` when `MESA_GPU_TRACES` is set or off kbase) |

## CSF frontend (v10 to v14)

| Parameter | Default | Values / Purpose |
|---|---|---|
| `PANVK_KBASE_ASYNC_HEAP_TERM` | `1` | Asynchronous CSF tiler heap termination |
| `PANVK_KBASE_GPU_SEMAPHORE_WAITS` | `1` | GPU-side waits for same-queue kbase semaphores |
| `PANVK_KBASE_HEAP_EAGER_TERM` | `1` | Eagerly terminate retired tiler heaps |
| `PANVK_KBASE_HEAP_RENEW_INTERVAL` | `128` | Interval between tiler heap renewals |
| `PANVK_KBASE_HEAP_RENEW_PASSES` | `2048` | Mesa 27, only where `PANVK_KBASE_TILER_IR` is active (default on v11 to v13 below kbase uAPI 1.34): render passes between tiler heap renewals, `0` never renews |
| `PANVK_KBASE_HEAP_RENEW_WORK` | `65536` | Work threshold triggering tiler heap renewal |
| `PANVK_KBASE_HEAP_SLOTS` | `4` | Number of live tiler heap descriptor slots (`2..4`) |
| `PANVK_KBASE_HEAP_TERM_MAX` | `2` | Max retired heaps kept in the termination backlog (`0..16`) |
| `PANVK_CSF_DRAW_AREA` | `1` | Limit the fragment jobs of a pass without attachments to the scissor boxes of its draws (`0` = whole render area) |
| `PANVK_FAN_CHUNKS` | `0` | Chunked indirect/restart triangle fans |
| `PANVK_TILER_LAYER_BUDGET` | `1` | Per-layer tiler descriptor budgeting |
| `PANVK_TLS_FREE_OLD` | `1` | Free superseded CSF TLS buffers |
| `PANVK_TLS_SHRINK_MS` | `10000` | Idle delay before shrinking CSF TLS (ms) |
| `PANVK_TLS_SPARSE` | `PAN_ARCH < 14` | Sparse-backed CSF TLS allocation |
| `PANVK_ZS_PRELOAD_ALWAYS` | `0` | v9 to v11 only: `1` forces always-run ZS preload (`0` = INTERSECT) |
| `PANVK_CS_TRACEBUF_SIZE` | 2 MiB | CSF command stream trace buffer size |
| `PANVK_DESC_TRACEBUF_SIZE` | 2 MiB | CSF descriptor trace buffer size |

## JM frontend (v6, v7 and v9)

| Parameter | Default | Values / Purpose |
|---|---|---|
| `PANVK_OVERLAP` | `1` | Overlap vertex/tiler work across consecutive passes |
| `PANVK_OVERLAP_WAIT` | `1` | Mesa 27: vertex/tiler work waits for earlier fragment work where a barrier or a semaphore wait asks for it. `0`: the old behaviour, which can read old data, for comparison only |
| `PANVK_JM_DRAW_AREA` | `1` | Limit the fragment job of a pass without attachments to the scissor boxes of its draws (`0` = whole render area) |
| `PANVK_NO_SMC` | `0` | Disable `shader_modifies_coverage` (`1`, debug A/B) |
| `PANVK_SKIP_FS` | `0` | Skip fragment shading (debug A/B) |
| `PANVK_FORCE_EARLYZS` | `0` | Force early-Z/S |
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
| `PANVK_V7_ALT_REBIND_DIRTY` | `0` | Alternate dirty-rebind tracking |
| `PANVK_V7_CBC_AFBC` | `1` | Bifrost AFBC control |
| `PANVK_V7_FS_COPY_ONCE` | `1` | Copy v7 fragment shader once |
| `PANVK_V7_GROW_STEP` | `1` | Growable BO commit step (pages) |
| `PANVK_V7_GS_DESC` | `0` | v7 GS descriptor override |
| `PANVK_V7_MINMAX` | fold | v7 index min/max path (`0` = off, `nofold` = separate search) |
| `PANVK_V7_QUERY_BEGIN_SERIAL` | `0` | Serialize JM query begin |
| `PANVK_V7_QUERY_END_DEFER` | `1` | Defer JM query end |
| `PANVK_V7_RAW_CLOCK` | `0` | Use raw GPU clock counter on JM |
| `PANVK_V7_RIA2` | `1` | Advertise `robustImageAccess2` on v7 |
| `PANVK_V7_TESS_BATCH_DRAWS` | `4` | Draws per v7 tessellation batch |
| `PANVK_V7_TESS_BATCH_MB` | `32` | Memory cap per v7 tessellation batch (MiB) |
| `PANVK_V9_FAN_CLAMP` | `1` | Clamp fan vertex counts on v9 |
| `PANVK_V9_PRERAST_ARENA_LAZY` | `1` | Lazily allocate v9 `gpu_prerast` arena |
| `PANVK_V9_RT128` | unset | v9 128-bit render-target bisect knob (`tile` shrinks the tile budget) |
| `PANVK_V9_SPLIT_BASE_INST` | `1` | Split v9 draws on base instance |
| `PANVK_V9_TESS_EXACT` | `1` | Exact v9 tessellation path |
| `PANVK_V9_TILER_HEAP_MB` | `512` (per half) | v9 tiler heap size (MiB) |

## BC emulation, tessellation and geometry

| Parameter | Default | Values / Purpose |
|---|---|---|
| `PANVK_BC_MODE` | `lowmem` | `lowmem` (ETC2/EAC transcode, v10+) or `exact` |
| `PANVK_BC_AFRC` | `16` / `24` / `32` | AFRC bitrate target for BC8 / BC12 / other formats (`0` = no AFRC). Exact BC7 on GPUs with AFRC needs `0` and `PANVK_BC_MODE=exact` (or `PANVK_BC_BC7=exact` for BC7 alone): with `0` alone, BC7 is stored as ASTC, which is lossy too |
| `PANVK_BC_ALIAS` | v7, v9, v10 (`0082`) and v11 to v14: `keep`; v6: `exact` | Mesa 27, default per arch since `0069` (`v10` since `0082`), before it `exact`: BC images with `VK_IMAGE_CREATE_ALIAS_BIT` (placed Direct3D 12 textures). `exact`: original blocks and a decoded picture. `keep`: original blocks and the ETC2/EAC/ASTC copy, also for BC6H; BC7 stays as with `exact` on every arch (`0071`). `small`: BC1 to BC5 from `PANVK_BC_RAW_MIN` on keep only the copy, so a readback is not bit exact; BC6H as with `keep`, BC7 as with `exact`; with `PANVK_BC_RAW=store` or `plane` it means `exact` |
| `PANVK_BC_BC6H` | v11 to v14: `astc` for unsigned images from `PANVK_BC_RAW_MIN` on, not with `PANVK_BC_RAW=plane`; others: `exact` | `astc`: unsigned BC6H as ASTC HDR, 8 bits per texel, lossy. `astc_sf`: signed too, negative values become 0. `exact`: never. Mesa 27: also on v6, v7 and v9, and the default of v11 to v14 since `0069`. On v6 `astc` also needs `PANVK_BC_BC6H_DECODE=block` |
| `PANVK_BC_BC6H_2P` | `1` | Mesa 27: two partitions in the encoder of `PANVK_BC_BC6H=astc`, `0` allows one only |
| `PANVK_BC_BC6H_DECODE` | v6: `fragment`; others: `block` | `block` or `fragment`. Mesa 27, v6, v7 and v9: `block` makes unsigned BC6H up to 1.57 % less exact, `fragment` is the older, exact path with 72 bits per texel, also against `PANVK_BC_BC6H`. v10 and later round unsigned BC6H in the same way with both. `PANVK_DEBUG=bc_wide` implies it |
| `PANVK_BC_BC7` | unset | Mesa 27 (`0083`): override BC7 shadow format without changing BC1 to BC6H. `exact`: lossless `RGBA8` (+AFBC on v10+, skipping AFRC on v11+; linear compute decode on v6 to v9) even under `PANVK_BC_MODE=lowmem`, avoiding slow ASTC 4x4 encoding without raising BC1 to BC6H memory. `astc`: ASTC 4x4 LDR on non-aliased lowmem BC7 even on AFRC GPUs when supported (`0071` keeps `VK_IMAGE_CREATE_ALIAS_BIT` BC7 exact; `PANVK_BC_MODE=exact` still wins). Unknown non-empty values log a warning and use the default |
| `PANVK_BC_BC7_DECODE` | `fast` | `fast` or `granite` |
| `PANVK_BC_DECODE_TEXEL` | `1` | Per-texel BC decode toggle |
| `PANVK_BC_LM_BATCH` | `4096` | Lowmem BC batch size |
| `PANVK_BC_LM_OPTS` | `0x3020000` | Lowmem BC encoder options bitmask |
| `PANVK_BC_LM_WG` | `8x8` | Lowmem BC compute workgroup size (`WxH`) |
| `PANVK_BC_PREWARM` | `1` | Prewarm BC transcoder pipelines |
| `PANVK_BC_RAW` | v10 and later: `lazy`; v6 to v9: see text | Where an emulated BC image keeps its original blocks for copies out of it. `lazy`: BC1 to BC5 images from `PANVK_BC_RAW_MIN` on keep none, so a copy to a buffer or to another format builds new blocks and is not bit exact. `store`: in a spill file, exact. `plane`: in the image memory, exact, about twice the memory for these textures. Unset on v6 to v9: like `lazy` since Mesa 27 `0044`, except for vkd3d-proton, where BC1 to BC5 keep them in the image memory; older drivers keep them for all programs. Unset or `lazy`, all archs: BC7 images stored as ASTC keep none either. An unknown or empty value acts like unset since `0044`, as `store` before |
| `PANVK_BC_RAW_DIR` | unset | Directory of the spill file. If it is unset or not usable: `$TMPDIR`, the app's cache folder, `/data/local/tmp`, `/tmp`. Without any of them the blocks stay in memory |
| `PANVK_BC_RAW_FLIP` | `0` | Raw BC flip debug option |
| `PANVK_BC_RAW_MIN` | `65536` | Size of the original blocks (bytes) from which they leave the image memory, for the spill file or, with `lazy`, for good. Smaller images keep them there. No effect with `plane` |
| `PANVK_BC_RAW_PIN` | `0` | Pin raw BC data after this many reloads (`0` = never) |
| `PANVK_BC_RAW_RESERVE` | `512` | Mesa 27: free storage (MiB) that the spill file leaves. With less, the original blocks stay in memory. `0` for no reserve |
| `PANVK_BC_RAW_STALE` | `1` | Raw BC staleness tracking. Gone since Mesa 27 `0043` |
| `PANVK_BC_SIGN_VIEWS` | `0` | Mesa 27: `1` lets an emulated BC4 or BC5 image show right texels in views of the other sign (SNORM of UNORM and back). Such images take 67 % more memory on v10 and later, 80 to 89 % more on v6 to v9 |
| `PANVK_BC_XC_FIXED` | `1` | Fixed transcoder path |
| `PANVK_GPU_PRERAST_ARENA` | lazy | `eager` commits the `gpu_prerast` arena at device creation |
| `PANVK_GS_PT_SKIP` | `1` | Skip pass-through geometry shaders |
| `PANVK_TESS_ARENAS` | `2` | Alternating tessellation arenas (`1` or `2`) |
| `PANVK_TESS_DRAWBARRIER` | `0` | Insert barrier per tessellation draw |
| `PANVK_TESS_FUSE` | `1` | Fuse tessellation setup kernels |
| `PANVK_TESS_FUSE_GEN_MAX` | `64` | Max gen limit for fused tessellation |
| `PANVK_TESS_NOCULL` | `0` | Disable culling in tessellation |
| `PANVK_TESS_SETUP_STEP` | `1` | Tessellation setup step fusion |
| `PANVK_TESS_VS_REGION_MB` | `8` | Tessellation VS region size (MiB; `32` = old) |
| `PANVK_TESS_WINDING_INLINE` | `1` | Inline tessellation winding calculation |

### Ways back

Mesa 27 has defaults per arch. A value that is set always wins over them, in both directions. Try these when a game shows wrong textures, stalls or uses too much memory:

| Set | Effect |
|---|---|
| `PANVK_BC_ALIAS=exact` | Placed BC textures (Direct3D 12) with the exact picture, more memory. Also when vkd3d-proton reports "Heap too small for the texture". `keep`: the small copy |
| `PANVK_BC_BC6H=exact` | BC6H never as ASTC HDR: unsigned images with 32 in place of 8 bits per texel, better picture and faster uploads. `astc`: unsigned BC6H always as ASTC HDR; on v6 also set `PANVK_BC_BC6H_DECODE=block` |
| `PANVK_BC_BC6H_DECODE=fragment` | The older decode of BC6H, on v6 (the default there), v7 and v9 exact, with 72 bits per texel; `block` is up to 1.57 % off for unsigned BC6H. On v11 to v14 also set `PANVK_BC_BC6H=exact`, or unsigned BC6H from 64 KiB on stays ASTC. `block`: the compute decode |
| `PANVK_BC_AFRC=0` and `PANVK_BC_MODE=exact` | v10 and later with AFRC: exact BC7, more memory for all BC textures |
| `PANVK_BC_BC7=exact` | Exact BC7 (lossless `RGBA8` + AFBC on v10+, skipping AFRC on v11+; linear compute decode on v6 to v9) without increasing BC1 to BC6H memory; also avoids slow ASTC 4x4 BC7 uploads on non-AFRC GPUs such as v10 |
| `PANVK_WLS_BUDGET_MB=0` | v10 and later: no added waits between dispatches, more memory. 1 to 4096: the limit in MiB |
| `PANVK_WLS_CACHE_MB=0` | v10 and later: no idle workgroup memory kept for the device. 1 to 4096: the limit in MiB |

## Command pools, logging, WSI and generic Mesa/Vulkan

| Parameter | Default | Values / Purpose |
|---|---|---|
| `PANVK_CMD_POOL_AUTOTRIM` | `1` | Auto-trim command pools |
| `PANVK_CMD_POOL_AUTOTRIM_WINDOW` | `64` | Auto-trim window (submissions) |
| `PANVK_CMD_POOL_TRIM` | `1` | Command pool trim override |
| `PANVK_CMD_SLAB_CACHE` | `1` | Reuse command stream slabs (v10+) |
| `PANVK_CMD_SLAB_CACHE_MS` | `2000` | Slab cache retention time (ms) |
| `PANVK_CS_CHUNK_KB` | `4` | CS chunk size in KiB (`64` = old) |
| `PANVK_CS_FLUSH_USED` | `1` | Flush only used bytes of CS chunks |
| `PANVK_FPS_LOG` | unset | Path template for driver FPS log (`%p` = PID) |
| `PANVK_FPS_LOG_MS` | `1000` | Driver FPS log interval (ms) |
| `PANVK_GPU_STATS` | unset | Path to dump GPU memory/stat counters |
| `PANVK_MEM_LOG` | unset | Enable periodic memory report logging |
| `PANVK_MEM_LOG_MS` | `10000` | Memory report interval (ms) |
| `PANVK_WLS_REUSE` | `1` | Mesa 27, v10 and later: a command buffer reuses the workgroup memory of finished dispatches. `0`: one block per dispatch |
| `PANVK_WLS_BUDGET_MB` | `16` | Mesa 27, v10 and later: workgroup memory (MiB) of a command buffer above which the driver adds a wait to reuse a block, `0` never waits |
| `PANVK_WLS_CACHE` | `1` | Mesa 27, v10 and later: one cache of idle workgroup memory blocks above 64 KiB for the device. `0`: one per command pool |
| `PANVK_WLS_CACHE_MB` | `32` | Mesa 27, v10 and later: limit of that cache (MiB), `0` keeps nothing |
| `PANVK_TRACE` | `0` | `1` enables `PANVK_TRACE_PRINTF` logs |
| `PANVK_KBASE_DRI3` | unset | DRI3 on kbase (`raw`/`termux`, `0` = off) |
| `WSI_X11_TERMUX` | unset | Termux X11 WSI compatibility flag |
| `PANDECODE_DUMP_FILE` | unset | Dump path for pandecode |
| `PAN_GPU_ID` | unset | GPU ID override for `drm-shim` only |
| `PAN_I_WANT_A_BROKEN_VULKAN_DRIVER` | unset | Bypass the untested-arch guard on the DRM path only; not needed on kbase (Android) |
| `MESA_VK_WSI_CREATE_LOG` | `0` | Log swapchain creation |
| `MESA_VK_WSI_DEBUG` | unset | Comma list: `buffer`, `sw`, `noshm`, `linear`, `dxgi`, `nowlts` |
| `MESA_VK_WSI_HEADLESS_SWAPCHAIN` | `0` | Enable headless swapchain path |
| `MESA_VK_WSI_PRESENT_MODE` | unset | Override present mode (e.g. `fifo`, `mailbox`, `immediate`) |
| `MESA_VK_X11_SW_REFRESH_HZ` | unset | Override X11 SW swapchain refresh rate (Hz) |
| `MESA_VK_X11_SW_TIMING` | `0` | Log X11 SW present timing |
| `MESA_VK_ABORT_ON_DEVICE_LOSS` | `0` | Abort process on `VK_ERROR_DEVICE_LOST` |
| `MESA_VK_ENABLE_SUBMIT_THREAD` | default | Force async Vulkan submit thread (`0`/`1`) |
| `MESA_VK_MAX_TIMEOUT` | default | Cap Vulkan wait timeouts |
| `MESA_VK_TRACE` | unset | Vulkan trace mode (`rmv`) |
| `MESA_VK_TRACE_FRAME` | unset | Trace specific frame number |
| `MESA_VK_TRACE_PER_SUBMIT` | `0` | Flush trace per queue submit |
| `VK_ENABLE_PIPELINE_CACHE` | `1` | Enable/disable Vulkan runtime pipeline cache |
| `MESA_VK_TRACE_TRIGGER` | unset | File whose appearance triggers a trace |
| `MESA_VK_VALIDATE_SHADER_BINARIES` | unset | Validate shader binary round trips |
| `MESA_GPU_TRACES` | unset | Mesa GPU tracing |
| `PAN_CPU_TRACE` | unset | Panfrost CPU trace |

## `PANVK_DEBUG` flags

Comma-separated values accepted by `PANVK_DEBUG`:
`startup`, `nir`, `trace`, `sync`, `noafbc`, `linear`, `dump`, `cs`, `copy_gfx`, `force_simultaneous`, `implicit_others_inv`, `force_blackhole`, `wsi_no_afbc`, `no_wb_mmap`, `no_user_mmap_sync`, `cached_before_coherent`, `no_extended_va_range`, `hsr_prepass`, `no_crc`, `kbase_diag`, `gpu_prerast`, `no_bc_emul`, `no_gs`, `robust_ssbo_vec`, `bc_compute`, `bc_wide`, `bc_timing`, `no_tess`, `ria2`.
