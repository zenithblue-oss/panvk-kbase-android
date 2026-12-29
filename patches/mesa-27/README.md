# Mesa 27 port

The whole driver on Mesa 27, with feature level 12_0 (sparse residency), speed
and memory work. Not used by `scripts/apply-patches.sh`, CI or the patch series
ID; `sources.lock` still pins the 26.3 series.

- Mesa base: `3d8cf514edb55209111fbda3dbc6d6cb48717af0` (27.0.0-devel)
- `0001-mesa-27-port.patch`: 134 modified and 69 new files
- `0002-…`, `0003-…`: feature level 12_1 on v6/v7 (fragment shader interlock,
  conservative rasterization). See `docs/d3d12/fl12-bifrost-v6-v7.md`.
- `0004-…`: 12_0 and 12_1 on by default on v6/v7. `PANVK_SPARSE_SHADOW=0` turns 12_0 off, `PANVK_BIFROST_FL12_1=0`
  turns 12_1 off.
- `0005-…`: 12_1 on v9 and v10: interlock on v9, conservative rasterization on
  both (known limits in the patch header). `PANVK_FL12_1=0` turns 12_1 off on
  v6 to v10 (the old name `PANVK_BIFROST_FL12_1` still works).
- `0006-…`: 12_0 on by default on v13/v14. Passes on v13 and v14 hardware.
  `PANVK_SPARSE_SHADOW=0` turns it off.
- `0007-…`: no lost CSF wakeups when several threads wait on one device (v10
  and later). Before, a thread could sleep 20 ms after its work was done.
  Compared on v11 only; v10 and v12 to v14 have run with it. Average fps in
  the D3D11 cube went from 375 to 361, the 1 % low from 63 to 123. See
  `worklogs/g615-dxvk/device-runs/2026-12-23-kbase-lost-wakeup/`.
- `0008-…`: stores to sparse BC images on v6/v7.
- `0009-…`: conservative rasterization fixes: the first vertex of the grown
  triangle (v6 to v10) and `gl_PrimitiveID` on v6/v7.
- `0010-…`: on v9, a fragment shader that writes memory also runs for pixels
  that fail the depth or stencil test, unless it has `early_fragment_tests`.
  Fixes 4 failures of vkd3d-tests `tiled`. Tested on a Mali-G57:
  `depth.side_effects` in `fl12_0_exec` fails without it and passes with it,
  and `tiled` has 0 failures in 19049 checks. See
  `worklogs/g615-dxvk/device-runs/2026-12-23-panplay-fl12-3d/`.
- `0011-…`: on v9, a fragment shader that reads the depth or stencil
  attachment gets the value from before its own write. Fixes the three
  `depth.input_attachment` cases of `fl12_0_exec` on a Mali-G57.
- `0012-…`: v6 to v9: a pass without attachments only covers the scissor boxes
  of its draws, not the maximum framebuffer that vkd3d-proton and DXVK set. On
  a Mali-G57 voxelizing in our 12_1 scene takes 7.8 ms instead of 491.2 ms, and
  the scene runs at 17.5 instead of 2.3 fps. v6 and v7 have run with it,
  without a comparison.
  `PANVK_JM_DRAW_AREA=0` turns it off.
- `0014-…`: the same as `0012` for v10 and later. On a Mali-G615 (v11)
  voxelizing in our 12_1 scene takes 2.1 to 2.3 ms instead of 2621 ms. Compared
  on v11 only; v10 and v12 to v14 have run with it. Needs `0012`.
  `PANVK_CSF_DRAW_AREA=0` turns it off.
- `0015-…`: a draw with an empty scissor, or with a scissor beside the
  viewport, draws nothing instead of one pixel, row or column. Compared on v9
  and v11 only; the other archs have run with it. Needs `0014`.
- `0016-…`: `VK_KHR_maintenance10` is not offered on v6, v7 and v9, as in
  26.3.1. With it, DXVK copies the render target inside the render pass, and
  Need for Speed (D3D9) had small black 2x2 blocks on a Mali-G57 in 27 of 28
  pictures, without it in 0 of 64. Only v9 was measured; v6 and v7 are a
  precaution. `0017` repairs the cause. The extension stays hidden because
  the game had about 5 % less fps with it, also when repaired (two passes
  against four).
- `0017-…`: on v9, a fragment shader that reads a color attachment and does not
  write it waits for older fragments of the same pixel. Before, it used a wait
  that only exists since v10. Confirmed on a Mali-G57 with the extension on:
  blocks in 0 of 16 pictures, with the old wait in 16 of 16. v6 and v7 already
  wait, by the source; they have not run this path.
- `0018-…`: from kbase uAPI 1.34 on, v11 to v13 use one queue group per
  subqueue, as v10 and v14 always do. With one group for all, `vkCreateDevice`
  fails on Mali-G715 (Pixel) with uAPI 1.38. This is a stopgap that we have
  not tested on a Pixel. It costs incremental rendering, so a full tiler heap
  means device lost, and one reporter measured 19.0 instead of 22.4 fps. The
  better repair, to use the input fields of each queue 16 bytes further in the
  shared page, comes later and needs tests on devices. Below 1.34 nothing
  changes. `PANVK_KBASE_TILER_IR=1` brings the one group back, `=0` turns it
  off on every version.

- `0019-…`: v9: clears, blits and resolves of layered targets reach all layers
  again, not only layer 0. All four `layered.clear` cases pass on a Mali-G57;
  they failed with `0001` to `0018`. v9 does not offer `shaderOutputLayer`, so
  applications cannot write `gl_Layer` in a vertex shader there.
- `0020-…`, `0021-…`: v6/v7, two causes of wrong rasterizer ordered views. The
  start of an interlock could move behind the first load (`0020`), and a draw
  that does not write `gl_Layer` ran once per layer (`0021`). On a Mali-G52 (v7)
  `0020` repairs the `rov.straight` cases and `0021` the `layered.none` cases.
  In D3D12 these two alone did not change the result.
- `0022-…`: v6/v7: a geometry shader that writes `gl_Layer` draws into that
  layer only, not into all layers. The 8 cases for it pass on a Mali-G52 (v7).
  Not run on v6 yet.
- `0023-…`: v6/v7: a fragment shader that only writes bindless storage images
  also runs without a color target. vkd3d-proton uses such images for rasterizer
  ordered textures. The `store_only.bindless` cases pass with it on a Mali-G52.
- `0024-…`: v9: fragment shaders from pipeline libraries, and shaders with more
  than 256 bytes of varyings, get their varying descriptors. The four `library`
  cases pass on a Mali-G57.
- `0025-…`: the same descriptors no longer overlap the dummy sampler and the
  dynamic buffers on v10 and later. Needs `0024`.
- `0026-…`: 32 vertex buffers and 32 vertex attributes instead of 16. DXVK binds
  that many, and with 16 it wrote over other state and lost the device on v9.
  On v6/v7 `maxPerStageDescriptorSampledImages` goes from 176 to 160. The
  `vertex_input` cases pass on v7, v9 and v11.
- `0027-…`: `textureGrad()` uses the LOD bias of the sampler on v9 to v11.
  `sampler.grad_bias` passes on v9 and v11. For v12 and later see `0032`.
- `0028-…`: a draw with logic op NOOP or write mask 0 no longer removes older
  fragments of a target that it leaves alone. The `keep` cases pass on v9 and
  v11.
- `0029-…`: v9: the same for a target that the fragment shader has no output
  for. `keep.no_output` passes on v9.
- `0030-…`: a render pass that loads and resolves a target loads every tile,
  also without a draw. Works on v7, v9 and v11. On v9 the case without a draw
  (`resolve.no_draw`) also needs `0036` when it is the first work of a process.
- `0031-…`: v9 and later keep 3 x 16 GiB of addresses for sparse resources
  instead of 3 x 32 GiB, so `sparseAddressSpaceSize` is 16 GiB. A test with 28
  D3D11 devices in one process had run out of addresses on a Mali-G615. That it
  now works with 30 devices is **not proven**.
- `0032-…`: `textureGrad()` uses the LOD bias of the sampler on v12 and later
  too. `sampler.grad_bias` passes on v12, v13 and v14. Without the patch it
  failed on v14.
- `0033-…`: v9 and later: `textureGrad()` keeps to `minLod` and `maxLod` of the
  sampler, in Direct3D 9 `MAXMIPLEVEL`. The `SAMPLERS` check of our D3D9 test
  scene passes on v9 and v11 to v14, where it failed before. Not run on v10.
- `0034-…`: v9: points have the size that the vertex shader writes, not one
  pixel. `POINT_SPRITES` of our D3D8 and D3D9 test scenes passes on a Mali-G57,
  where it failed before.
- `0035-…`: v9: a geometry shader that draws into several layers runs once, not
  once per layer. Our D3D10 test scene runs at 27.8 instead of 14.1 fps on a
  Mali-G57, GPU time 32.6 instead of 77.6 ms, with the same picture. Draws with
  tessellation or several viewports still run it once per layer.
- `0036-…`: v6, v7 and v9: the first job chain of a queue waits for earlier work
  of that queue. Before, a copy could read a resolve target too early.
  `resolve.no_draw` alone in its process passes 5 of 5 times on a Mali-G57 and
  failed 5 of 5 times before. On a Mali-G52 (v7) it passes 3 of 3 times with the
  patch. Not run on v6.
- `0037-…`: v6/v7: a geometry shader draw whose count only the GPU knows
  (Direct3D 10 `DrawAuto`) runs for the real count, not for up to a million
  primitives. Our D3D10 test scene runs at 6.1 instead of 2.7 fps on a Mali-G52
  (v7), GPU time 168 instead of 681 ms, measured together with `0038`. Not run
  on v6.
- `0038-…`: v6/v7: a LOD query (`CalculateLevelOfDetail`) keeps to the levels of
  the view. `SHADER_LOD_10_1` of that scene passes on a Mali-G52, where it got
  level 9 instead of 6 before. Not run on v6.
- `0039-…`: memory comes from gralloc when the kernel lists an ION heap but
  cannot allocate from it, as the 4.19 kernel of a Galaxy A05 (v7). 32-bit D3D8
  and D3D9 programs ended there before their first frame, now the two cubes run
  at 51.3 and 54.4 fps. With `/dev/dma_heap` nothing changes. Not run on a phone
  where ION works.
- `0040-…`: v11 to v13 with a kbase uAPI below 1.34: a queue renews its tiler heap
  every 2048 render passes. Fallout 4 hung the GPU firmware of a Mali-G615 (v11)
  in 2 of 2 runs before; with the patch it ran 30 minutes without a hang. The
  cause is not known, so a hang is much less likely, not ruled out. Not run on v12
  and v13. `PANVK_KBASE_HEAP_RENEW_PASSES=0` turns it off.
- `0041-…`: the log shows the interval of that renewal, the first and then every
  64th renewal, and the state of the tiler heap when a queue times out.
- `0042-…`: the memory log (`PANVK_MEM_LOG`) shows the original blocks that BC
  images keep beside their copy, the images from 2048 texels, and why an image
  misses the small storage path (`panvk-mem-bc-refused`). Nothing else changes.
- `0043-…`: a copy between BC images with the same storage format also writes the
  original blocks of the destination. Before, a readback could give older blocks
  when command buffers were submitted in another order than recorded; sampled pictures
  were right. `bcn-order-test` fails with `git-0fd4d9ddda` on a Mali-G615 (v11), 48 / 6 /
  8 / 0 by default and 22 in the store pass. A test driver with `0043`, `0044` and `0052`
  has 0 failures in 12 runs, with the same result on v9. `PANVK_BC_RAW_STALE` is gone.
- `0044-…`: v6, v7 and v9 keep no original blocks beside the ETC2/EAC copy of a BC1
  to BC5 image from 64 KiB on, half the memory (calculated). Only for formats the GPU
  cannot sample, and not for vkd3d-proton, whose placed textures would get fitted
  blocks. A readback is no longer bit exact there. `PANVK_BC_RAW=plane` brings the
  old behaviour back. In the test of `0043` too.
- `0046-…`: new option `PANVK_BC_ALIAS=small`, off by default: BC1 to BC5 images with
  `VK_IMAGE_CREATE_ALIAS_BIT` (placed Direct3D 12 textures) may take the small
  storage path. With `0059` it also covers BC6H.
  Not run on a device yet.
- `0052-…`: the original blocks of BC6H and BC7 images that lie in the raw store
  survive an upload that is recorded, but submitted later or never. Before, a readback
  could return random blocks then. In the test of `0043` too.
- `0053-…`: v6: a draw with write mask 0 keeps the memory writes of a fragment
  shader with forced early tests. Early kill and no enabled blend descriptor lose
  them together, so the unused descriptor is now enabled, in mode OFF. The check
  `WRITE_MASK_0` of our D3D11 test scene passes in 2 of 2 rounds on a Mali-G72 and
  failed in 2 of 2 before, measured with a test driver. Not tested with a depth or
  stencil target.
- `0054-…`: v10 and later: a command buffer reuses the workgroup memory of
  dispatches that have ended, after a barrier that waits for them or, above
  `PANVK_WLS_BUDGET_MB` (default 16, 0 never), after a wait of the driver. Before,
  every dispatch had its own block, 884 MiB in Ghostwire: Tokyo on a Mali-G615.
  `PANVK_WLS_REUSE=0` turns it off. Not run on a GPU yet.
- `0055-…`: a request for workgroup or stack memory above 64 KiB takes the smallest
  free block of its command pool that is large enough, not the first one. Smaller
  requests no longer take a large block. All archs, no option. Not run on a GPU yet.
- `0056-…`: v6, v7 and v9 store BC6H like v10 and later: 32 bits per texel for
  unsigned (no longer exact there), 64 for signed, in place of 72, with the original
  blocks in a file from 64 KiB on. `PANVK_BC_BC6H_DECODE=fragment` brings the old path
  back, and `0069` makes that the default on v6. On all architectures such blocks stay in memory when less than 512 MiB of
  storage is free (`PANVK_BC_RAW_RESERVE`). Not run on a device yet.
- `0057-…`: a new encoder for `PANVK_BC_BC6H=astc`, which stores unsigned BC6H with 8
  bits per texel. It can use two partitions: 46.57 dB on average over ten HDR pictures
  in place of 43.95 (higher is better). The block with the largest error has 22.1 levels
  of 255 RMS in place of 36.5 (lower is better; 21.3 in place of 16.9 dB). It is in the
  picture "night" at texel 92, 244, where the old encoder had 22.0; the 36.5 were at
  140, 248, now 19.7. Not every block is better: 785 of 311296 (0.25 %) lose more than
  3 dB, 4 of these end below 30 dB, and the lowest block of the picture "sunset" went
  from 27.8 to 27.6 dB. 9.8 % of the blocks gain more than 3 dB.
  `PANVK_BC_BC6H_2P=0` allows one partition only. The default does not change. Measured
  on a PC with Arm's decoder, not run on a device yet.
- `0058-…`: a table with one line per architecture says where unsigned BC6H is stored
  as ASTC HDR by default, 8 in place of 32 bits per texel, lossy. Every line is off
  there; `0069` switches v11 to v14 on. `PANVK_BC_BC6H=astc` switches it on for a test, `exact` keeps it
  off for one game. Placed images can use it with `PANVK_BC_ALIAS=keep`, 16 in place of
  40 bits per texel. Signed data in a typeless BC6H texture is decoded as unsigned,
  before and after. Not run on a device yet.
- `0059-…`: new option `PANVK_BC_ALIAS=keep`, off by default here, `0069` switches it on
  for v7, v9 and v11 to v14: BC images with
  `VK_IMAGE_CREATE_ALIAS_BIT` (placed Direct3D 12 textures) keep their original blocks
  and get the ETC2/EAC/ASTC copy in place of the larger decoded picture. BC7 is not
  changed on v6 to v10. A copy of an image whose blocks were written through another
  image on its memory shows the old picture. In D3D12 games vkd3d-proton creates every BC
  texture as MUTABLE without a format list, so BC4 and BC5 need `0068` too. Measured on
  v11 with `git-006626ac4a`: 8.2 bits per texel for BC1 and BC4, 16.4 or 16.5 for BC2, BC3,
  BC5 and BC7, 40.9 for unsigned BC6H; the picture has 36.2 dB or better. Not run on
  another arch.
- `0062-…`: v6, v7 and v9: the jobs of a batch keep the largest number of instances of
  workgroup memory. Before, a small dispatch or the driver's kernel for an indirect
  dispatch set it back, so an indirect dispatch ran one group per core at once. No
  option. Not run on a GPU yet.
- `0063-…`: v6, v7 and v9: a barrier or a semaphore wait from fragment work to vertex work
  is honoured when a shader in front of the rasterizer uses images or writes memory, or an
  earlier fragment job can have written memory that is not read as an image. Before, the
  vertex work of a pass could run beside the fragment job of the pass before and read old
  data. The fault is shown on a Mali-G57 (v9) with `git-0fd4d9ddda`: 21 of 30 cases of
  `jmsync_exec` are wrong, none with `PANVK_OVERLAP=0`. By the code v6 and v7 have it too.
  26.3.1 has the same fault on v9. `PANVK_OVERLAP_WAIT=0` brings the old behaviour back, for
  comparison only. Tested with `git-34a57998b5` on v7 (Mali-G52) and v9 (Mali-G57): 33 of 33
  cases pass. Not run on v6.
- `0064-…`: v10 and later: one cache of the device holds idle blocks of workgroup
  memory above 64 KiB, at most `PANVK_WLS_CACHE_MB` (default 32, 0 keeps nothing).
  Before, every command pool kept its own, 792 MiB in the menu of Ghostwire: Tokyo
  on a Mali-G615. `PANVK_WLS_CACHE=0` turns it off. Not run on a GPU yet.
- `0066-…`: new option `PANVK_BC_SIGN_VIEWS=1`, off by default: an emulated BC4 or BC5
  image that may get views of both signs holds a decoded texture for each, so a SNORM view
  of a UNORM image shows right texels. Such images take 67 % more memory on v10 and later,
  80 to 89 % more on v6 to v9 (calculated), and each upload decodes twice. Without the
  option one log line names the first image that would need it. The fault is shown on a
  Mali-G615 (v11) with `git-0fd4d9ddda`: 24 of 72 cases fail, exactly the views of the other
  sign. The repair has not run on a device yet.
- `0067-…`: v6, v7 and v9: the blocks of the device for thread and workgroup memory do
  not cross a 4 GiB boundary, where the GPU would compute a wrong address. Found by
  reading, not seen on these GPUs. No option. Not run on a GPU yet.
- `0068-…`: `PANVK_BC_ALIAS=keep` also covers BC4 and BC5 images that may get a view of the
  other sign, as vkd3d-proton creates all of them. Calculated: BC4 8 bits per texel in place
  of 12 (v10 and later) or 36 (v6 to v9), BC5 16 in place of 24 or 40. A view of the other
  sign stays wrong as before. No change by default here, but `0069` switches `keep` on for
  v7, v9 and v11 to v14. No change with `small`, for images without the
  alias flag and with `PANVK_BC_SIGN_VIEWS=1`. Tested with `git-34a57998b5` on v7 and v11 to v14.
- `0069-…`: the defaults per arch in one table, the final values of 27.0.0:

  | arch | `PANVK_BC_ALIAS` | `PANVK_BC_BC6H` | `PANVK_BC_BC6H_DECODE` |
  |---|---|---|---|
  | v6 | `exact` | `exact` | `fragment` |
  | v7, v9 | `keep` | `exact` | `block` |
  | v10 | `exact` | `exact` | `block` |
  | v11 to v14 | `keep` | `astc` | `block` |

  v6 and v10 have not run the smaller forms, so they stay off there. With `astc`, unsigned BC6H
  from 64 KiB on is ASTC HDR: 8 in place of 32 bits per texel, 46.07 dB, and on v11 an upload of
  2048x2048 with 12 levels takes 14.43 ms of GPU time in place of 2.63. The first upload can wait up
  to about 0.6 s once, while the encoder compiles. With `keep` the first upload of each kind can
  wait once in the same way. The ASTC default is for unsigned BC6H only, and not with
  `PANVK_BC_RAW=plane`. A value that the user sets always wins, `exact` too, see "Ways back" in
  `docs/ENVIRONMENT-VARIABLES.md`. On v6 `PANVK_BC_BC6H=astc` also needs
  `PANVK_BC_BC6H_DECODE=block`. Tested on v7, v9 and v11 to v14 with `git-34a57998b5` and these
  values set through the variables.
- `0070-…`: BC6H unsigned with `exact` on v10 to v14 could show infinite texels in the
  fragment decode; the brightest values are now limited to the largest finite ones. Found
  on v11 (G615, `bc_alias`). Tested with `git-34a57998b5` on v11 to v14, not on v10.
- `0071-…`: `PANVK_BC_ALIAS=keep` and `small` leave BC7 exact on every arch. Before, a placed
  BC7 texture became ASTC on v11 and later without AFRC (or with `PANVK_BC_AFRC=0`), where
  the upload through the ASTC encoder is not measured. It takes about 40 bits per texel
  there in place of 16 (calculated). No change with AFRC and on v6 to v10. Not run on a
  device yet.
- `0086-…`: optimizes the `BC7 -> ASTC 4x4 LDR` compute transcoder (`PANVK_BC_ASTC`,
  strictly in `src/panfrost/vulkan/bc/`; non-ASTC BC7 variants remain byte-identical;
  numbered after `#92` `0077`–`0079`, `#93` `0080`–`0081`, `#94` `0082`–`0083`, `#95`
  `0084`, and `#96` `0085`). Adds direct transcode paths for BC7 modes `6` (SWAR
  constant-index / `has0`+`has15` checks, endpoint tightening, algebraic 3-scalar
  2-pass 1D LSQ refit, `pass == 0` full-span `QUANT_12` LUT, FMA `QUANT_12` weights,
  void-extent constants), `4`/`5` (unified `bc7_mode45_astc()` with void-extent
  constants, generalized mode 4 constant-2b-plane -> layout `0`/`2` preserving 3-bit
  weights across `rot != 0` and `isb == 0`, SWAR opaque layout `0`, and dual-plane
  layout `3` with native channel selector `ccs`), `3`/`7` on the `30/64` exact
  2-partition ASTC shapes (100% loop-free `bc7_mode37_astc()`, emitting layout `1`
  or layout `4`), and reserved blocks (transparent black void-extent). Replaces
  `LDR_NEAR40`/`48`/`192` and `ldr_unquant()` with fused continuous-float FMA
  quantization/unquantization (avoiding integer double-rounding), byte-packs
  `LDR_TRITS_P[61]`/`LDR_QUINTS_P[32]` and `LDR_PART2_V4[16]` (`3,840 -> 1,972 B`
  constant pool, `-48.6%`), adds layout `4` (2-partition RGBA, `CEM=12`, `QUANT_16`,
  `QUANT_4`, 0 ISE) while retaining layout `3` as fallback for non-exact mode 7 RGBA,
  moves `ldr_tx` to `uvec4 ldr_tx[9]` (`> max_lower_array_len = 8`, placing it in
  `144 B` TLS scratch with `LOAD.i128.tl`), hoists per-block decode for fallback
  modes (`0/1/2` and non-exact `3/7`) with FMA interpolation, returns `uvec4` from
  `ldr_emit()`/`ldr_emit_const()` with separate `ldr_best_err` and explicit
  initialization in `ldr_encode()`, dispatches via a flat `switch (mode)` in `main()`
  (cutting `block0` entry spills `21 -> 5` and eliminating cascaded PHI copies), and
  runs `spirv-opt -O --strip-debug` + `spirv-val` in `gen_spv.sh` (`128,132 B` /
  `32,033` words, `0` `OpFunctionCall`, `0` debug ops, `SpecId 0/1` and
  `OpTypeArray %v4uint %uint_9` preserved). Host verification against Mesa reference
  BPTC and ASTC 4x4 LDR decoders (30 suites): **`+2.624 dB`** mean PSNR delta (`mode 5`
  `+18.64/+16.05 dB`, `mode 4` `+5.20/+5.23/+4.80 dB`, `mode 7 RGBA ex 30` `+8.12 dB`,
  `mode 7 random` `+4.32 dB`, `mode 7 oth 34` `+0.43 dB` with `max=81` vs `66` where
  layout `4` cut worst-block SSE `19,543 -> 14,519`, `mode 6 RGBA` `45.41 dB`,
  `mode 6 random` `37.74 dB`, `mode 6 opaque` `50.42 dB`, constant & reserved blocks
  `inf dB / max 0`, `0` ASTC decode errors). Tested on Mali-G610 MC4 (`v10`, CSF uAPI
  `1.18`, base `3d8cf514ed`, `.so` sha256 `c5eb10d4…` vs official `27.0.0` `96529f74…`):
  Valhall `shaderdb` `1,972 B` const (`-48.6%`), `28` loops (`-33.3%` vs initial
  optimization pass `42`), `372` LS cycles (`-13.7%` vs `tx9` pre-cleanup `431`),
  `136:213` spills:fills (down from `166:245` pre-cleanup; static count rises vs
  `81:103` base due to the added direct/hoisted paths while actual throughput improves
  sharply across every workload); `bc-perf` A-B-B-A `BC7_UNORM`
  `24.346/25.325 -> 7.932/7.474 ms` (**`3.23x`**), `BC7_SRGB`
  `24.514/25.089 -> 7.533/7.764 ms` (**`3.24x`**); `bc7_multimode_bench`
  (`2048x2048` 12 mips, A-B-B-A vs official and vs earlier `90229922…`, UNORM/SRGB
  medians): `mode6_opaque` `15.9/16.1 -> 9.2–9.4/9.2–9.4 ms` (`1.72x`), `mode6_rgba`
  `24.9/24.6 -> 7.4–7.5/7.4 ms` (`3.35x`), `mode5_rot0_3` `31.1/30.5 -> 6.7–6.8/6.7–6.9 ms`
  (`4.6x`, up to `800 MB/s`), `mode4_rot0_3` `31.0/31.4 -> 7.4–7.5/7.4–7.6 ms` (`4.2x`),
  `multisubset_01237` `82.3–89.9/84.7–85.5 -> 51.1–53.6/50.9–52.7 ms` (**`1.61x`** vs
  official, `-38%` vs `90229922…`), `mixed_realistic_0_7`
  `94.4–97.4/91.7–95.5 -> 71.2–73.4/72.5–74.5 ms` (**`1.34x`**); `bc_decode`
  `0/0/0/0` fails, `bc_verify.py` exact match (`BC7_UNORM 22.8 dB / 151`,
  `BC7_SRGB 23.7 dB / 122`), VVL `1.4.370.0` `0` errors/`0` warnings; PanPlay
  `1.4.1-test` `d3d11scene` `pass=42` (`BC7 soft` `0.766/max 2/block 0.875`,
  `BC7 hard` `4.72/max 9/block 5.28`, `111.0 fps`), `d3d12` `70.6 -> 71.2 fps`
  (`+0.9%`, PASS), `fl12_0` `82.9 -> 83.2 fps` (`+0.3%`, PASS, `0` faults); PanProbe
  `1.4.0` (`imported`, `c5eb10d4…`, `verify_zip.py: OK`) **49/49 PASS** (`fail=0`,
  `skip=0`, `0` faults; `bc_perf BC7_UNORM` `8.264 ms`, `BC7_SRGB` `8.525 ms`,
  `SPLIT gpu_ms 5177.821`, `workload_perf bc_level 498.9 ms`, `record_ms 472.3 ms`,
  `gpu_wait_ms 24.2 ms`, `wait_latency 0/1147` and `0/4908`). Applies cleanly with
  zero fuzz and zero conflicts against `3d8cf514ed`, `#94`, `#77`–`#79` + `#92`–`#96`,
  and the full combined stack including `#76` + `#95`.

`0019` to `0031` were tested together, see the state below. The headers of these
patches still say "Tested GPU: none yet", because a change there would change the
name of the driver.

There is no `0013`: it was a draft that `0011` made unnecessary. `0045` is a
memory log on the branch `driver-memory` and not reviewed yet. `0047` to `0051`, `0060`
and `0061` are not used here. `0065` was taken out: it cleared the stored BC blocks
of a new image, but `kbase_kmod.c` clears every buffer without
`PAN_KMOD_BO_FLAG_NO_ZERO` already. It is needed only if that store ever gets this flag.

## Apply

```sh
git checkout 3d8cf514edb55209111fbda3dbc6d6cb48717af0
git apply /path/to/patches/mesa-27/00[0-9][0-9]-*.patch
```

The driver reports `Mesa 27.0.0-devel (git-<commit>)`, without a date. `<commit>` is
the last commit of this repository that changed the patches above, not a
Mesa commit. It has 10 characters, the limit of `bin/git_sha1_gen.py`; with 8 it can look
like a date. Set it for the build, or Mesa puts its own commit there:

```sh
export MESA_GIT_SHA1_OVERRIDE=$(git -C /path/to/this/repository log -1 --format=%H -- 'patches/mesa-27/00[0-9][0-9]-*.patch' | cut -c1-10)
```

## State per arch

The driver for 27.0.0 is `Mesa 27.0.0-devel (git-521d5e60aa)`, sha256 `96529f74`, with all patches listed above. It has not run
on a device yet. Against the second candidate, `git-34a57998b5` (sha256 `8288e2e8`), only the default table of `0069` and the name
differ in the machine code. That candidate ran on v7, v9 and v11 to v14, not on v6 and v10; the results are in
`worklogs/g615-dxvk/baseline-27.0.0.md`.

The first candidate was `Mesa 27.0.0-devel (git-006626ac4a)`, sha256 `605891db`, without `0063`, `0066` and `0068` to `0071`. The
values in the entries of `0059` and `0069` were measured with it on v11. Everything below is about older drivers.

The driver before it was `Mesa 27.0.0-devel (git-c2bb995fb9)`, sha256 `301e88f9`, with `0001` to `0041` and `0053`. It has not run on a
device under this name. Against `git-0fd4d9ddda` (sha256 `5c9f2a5d`, `0001` to `0041`) only the code for v6 changes; on v7 and v9
only line numbers for the log differ, on v10 to v14 only the name.

Before `0040` came `Mesa 27.0.0-devel (git-fd636af89c)`, sha256 `2ffa893c`, with `0001` to `0039`. On a Mali-G52 (v7) it passes 84 of
89 direct Vulkan cases on 2026-12-24, 5 are skipped (no `shaderOutputLayer`), none fails. PanPlay and PanProbe ran there with a
test driver with the same code and data and another name (`TESTV7X002`, sha256 `861f0396`).

The driver before it was `Mesa 27.0.0-devel (git-7ed9327b9b)`, sha256 `fc25e68d`, with `0001` to `0036`. For v9 to v14 the code is
the same, apart from the trial allocation of `0039`, which only runs where no dma-heap can be opened. So its runs on v9, v11, v12
and v14 count for the new one too. No direct case fails on v9, v12, v13 and v14, and PanPlay shows no new failure on v9 and v11 to
v14. v13 ran with an earlier test driver (`TEST150A01`), which has the same code for v13. All results per arch:
`worklogs/g615-dxvk/device-runs/2026-12-24-driver-27-repairs/results.md`.
**Open:** v10 has not run with `0019` to `0039`. v6 has run our D3D11 test scene
with `0019` to `0041` in a test driver; results of the direct cases are not recorded here. v11 has not run the direct cases with `0032` to `0039`.

The one before that was `Mesa 27.0.0-devel (git-b3879d113f)`, sha256 `5b43af64`, with `0001` to `0031`.
A test driver with the same code and data and another name (`TESTCAND02`, sha256 `af0f612e`) ran the direct Vulkan cases of
the extended `fl12_1_exec` on 2026-12-24, see `worklogs/g615-dxvk/device-runs/2026-12-24-driver-27-repairs/results.md`:

- Mali-G615 (v11): 87 of 87 pass.
- Mali-G57 (v9): 83 of 89 pass, 5 are skipped (no `shaderOutputLayer`), 1 fails: `resolve.no_draw`, repaired by `0036`.
- Mali-G52 (v7): 84 of 89 pass, 5 are skipped (no `shaderOutputLayer`). In PanPlay with vkd3d-proton 22307558, one run each:
  vkd3d-tests `rov` passes (1599 checks, 844 failures before), our 12_1 scene passes with 7.3 fps, and `d3d12fl_all` passes 11_0 to 12_1
  with 202.5 fps. The driver before had 245.2 fps there, with wrong ordered views.
- v9 and v7 have two cases more than v11.

Before that came `Mesa 27.0.0-devel (git-f8db14390b)`, sha256 `8a4511b6`, with `0001` to `0018`. The results from here on are
older than `0019`. It ran on 2026-12-24 in the final 1.4.0 test apps:

- Mali-G57 (v9): PanProbe 49 of 49. Need for Speed, main menu, one pass: blocks in 0 of 16 pictures, 30.3 fps. Our 12_1 scene passed.
- Mali-G615 (v11), one pass each: our 12_1 scene 101.5 fps, 12_0 118.6 fps, D3D9 cube 119.8 fps. The queue layout is unchanged
  (112 bytes, 3 CS). PanProbe has not run there with this file; it passed 49 of 49 with `2b8c3e54`.
- Mali-G615 with `PANVK_KBASE_TILER_IR=0`, the layout that `0018` uses from uAPI 1.34 on, one pass each: 12_1 scene 48.8 instead of
  98.3 fps, 12_0 107.0 instead of 119.3 fps, D3D11 cube 230.8 instead of 252.6 fps. No device lost. Not run on a Pixel.

On v6, v7 and v9 only its name differs from the one before it, `2b8c3e54` with `0001` to `0017`. That one passed Need for Speed
twice on a Mali-G57, with blocks in 0 of 32 pictures, 30.4 and 30.0 fps. On v10 to v14 only the name of `2b8c3e54` differs
from the driver with `0001` to `0015` (`85a9d4f4`, or `606a8c03` with another name).

The `fl12_*` results on v9 and v11 and our 3D scenes on v11 are from the driver
with `0001` to `0015`, the other v9 results from the one without `0015`,
except where noted. The other v11 results are from the driver with
`0001` to `0009`, the other archs from the driver without `0007` and `0010`.
`fl12_0_exec` now has 60 checks instead of 50. v9 has run all of them, v11 has
run them too.

| Arch | State |
|------|-------|
| v6, v7 | `fl12_0_exec` 50/50 and `fl12_1_exec` 46/46 on a Mali-G72 (v6) and a Mali-G52 (v7). See `worklogs/g615-dxvk/device-runs/2026-12-23-ftl-fl12-run3/`. Through vkd3d-proton, rasterizer ordered views gave wrong results on both with `0001` to `0018`; they pass on the Mali-G52 since `0020` to `0031`, also with `0001` to `0039`. **Open:** v6 has not run with the repairs. |
| v9 | `fl12_0_exec` 60/60 and `fl12_1_exec` 46/46 on a Mali-G57. Without `0015`, `no_attachments.empty_scissor` fails, because a scissor of size 0 draws one pixel. No waits near 20 ms in `wait_latency` (without `0010`). In PanPlay with vkd3d-proton 22307558: 12_0 and 12_1 devices are created, and vkd3d-tests `tiled` (19049 checks), `rov` (1599) and our 3D scene for 12_1 pass, the scene with 17.5 fps. The 12_0 scene failed at times (`typed_uav_load`), also with `0010` alone. In PanPlay 1.4.0, which has the vkd3d-proton readback patch, it passed in our one run and in 5 of 5 finished runs reported by another session. Cause probably old CPU cache lines in the readback, not proven, see `pending/NEXT.md`. Without `0010`, Microsoft's reserved resources sample and `conservative` (53 checks) pass too, and `tiled` has 4 failures. See `worklogs/g615-dxvk/device-runs/2026-12-23-panplay-fl12-3d/results.md` and `worklogs/g615-dxvk/device-runs/2026-12-23-panplay-dx12-official/results.md`. |
| v10 | `fl12_0_exec` 50/50 and `fl12_1_exec` 46/46 on a Mali-G710. |
| v12 | `fl12_0_exec` 50/50 and `fl12_1_exec` 44/44 on a Mali-G720. |
| v11 | `fl12_0_exec` 60/60 and `fl12_1_exec` 46/46 on a Mali-G615. With `0014` voxelizing in our 12_1 scene takes 2.25 ms instead of 2621 ms, and the scene runs at 97.5 instead of 1.0 fps (one run each). D3D11 cube in PanPlay 1.4.0 on 2026-12-24, default switches, EGL display path: 257.8 fps against 207.9 with v26.3.1 (one scene, two reference passes). An older note from 2026-12-22 says about 0.78x of v26.3.1; its app version and switches are not recorded, so why the two differ is unknown. Waits near 20 ms in `wait_latency` with 1, 2 and 4 threads: 0, 0, 0 with `0007` and 0, 230, 451 without it. In PanPlay with vkd3d-proton 22307558: 12_0 and 12_1 devices are created, the reserved resources sample and vkd3d-tests `tiled` (19049 checks), `rov` (1599) and `conservative` (53) pass. Our 3D scenes pass in PanPlay 1.4.0, which has the vkd3d-proton readback patch: 12_1 in 5 of 5 runs (101.7 to 103.8 fps), 12_0 in 3 of 3 (115.4 to 117.3 fps). Before, 12_0 failed in every run (`typed_uav_load`) and 12_1 in most (`voxels`, `rov` once). This fits old CPU cache lines in the readback, but is not proven, see `pending/NEXT.md`. See `worklogs/g615-dxvk/device-runs/2026-12-23-panplay-fl12-3d/results.md` and `worklogs/g615-dxvk/device-runs/2026-12-23-panplay-dx12-official/results.md`. |
| v13 | `fl12_0_exec` 50/50 and `fl12_1_exec` 46/46 on a Mali-G925-Immortalis. See `worklogs/g615-dxvk/device-runs/2026-12-23-rtl-v13-sm-x930-fl12/`. |
| v14 | `fl12_0_exec` 50/50 and `fl12_1_exec` 46/46 on a Mali-G1-Ultra. See `worklogs/g615-dxvk/device-runs/2026-12-23-rtl-v14-sm-x940-fl12/`. |

## Known problems

- v6, v7 and v9: a command buffer with `SIMULTANEOUS_USE` that has jobs and is submitted
  again while it still runs loses the device; shown on v9, v6 and v7 have the same code. The
  same test passes on v11. DXVK and vkd3d-proton never do that.
- A copy between a BC4 or BC5 texture and one of the opposite sign (UNORM and SNORM), both
  typed, can give wrong texels. `PANVK_BC_RAW=plane` or `store` avoids it, both bit exact
  on v11.
- BC6H data with a sign (`BC6H_SF16`) in a texture that Direct3D created as
  `BC6H_TYPELESS` is decoded as unsigned.
- A view of the opposite sign on an emulated BC4 or BC5 image reads the texels with the
  sign of the image. DXVK creates typeless textures so that this can happen; no game is
  known to do it. `PANVK_BC_SIGN_VIEWS=1` (`0066`) is meant to repair it, except for
  sparse and 3D images; it has not run on a device yet.
- With `PANVK_BC_ALIAS=keep`, the default of v7, v9 and v11 to v14 (`0069`): after a write
  through a UINT image on the same memory, a copy of a placed BC1 to BC5 texture shows the old
  picture, with the new blocks. Seen on v11 with `git-006626ac4a`. `PANVK_BC_ALIAS=exact`
  avoids it.
- With `PANVK_BC_ALIAS=keep`, vkd3d-proton refuses a BC texture that is placed in a heap with
  `D3D12_HEAP_FLAG_SHARED` ("Heap too small for the texture"). Found by reading, no known
  game does it. `PANVK_BC_ALIAS=exact` avoids it.

## Other directories

`pending/`: memory patches, **never compiled**, not part of `0001`. 02, 03a, 03b
and 04 apply on top of `0001`; 05 does not
(`src/panfrost/vulkan/jm/panvk_vX_gpu_queue.c`).

`port-series/`: the earlier split of the port (2026-12-21), kept for reference.
`0001` supersedes it; do not apply both. Order: common, android, kbase-common,
wsi, csf, jm-v7, csf-v11. Hunks on `kbase_kmod.*` and `mali_kbase_ioctl.h` need
the overlay files first: `port-series/kbase-common/files/`, the rest from
`patches/kbase-common/files/` and `patches/app-loader/files/`. The other hunks
apply on the base commit.
