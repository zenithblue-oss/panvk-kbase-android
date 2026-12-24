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
  Tested on v11 only, not on v10 and v12 to v14. Average fps in the D3D11 cube
  went from 375 to 361, the 1 % low from 63 to 123. See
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
  the scene runs at 17.5 instead of 2.3 fps. Not tested on v6 and v7.
  `PANVK_JM_DRAW_AREA=0` turns it off.
- `0014-…`: the same as `0012` for v10 and later. On a Mali-G615 (v11)
  voxelizing in our 12_1 scene takes 2.1 to 2.3 ms instead of 2621 ms. Tested
  on v11 only, not on v10 and v12 to v14. Needs `0012`.
  `PANVK_CSF_DRAW_AREA=0` turns it off.
- `0015-…`: a draw with an empty scissor, or with a scissor beside the
  viewport, draws nothing instead of one pixel, row or column. Tested on v9
  and v11, not on v6, v7, v10 and v12 to v14. Needs `0014`.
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

There is no `0013`: it was a draft that `0011` made unnecessary.

## Apply

```sh
git checkout 3d8cf514edb55209111fbda3dbc6d6cb48717af0
git apply /path/to/patches/mesa-27/00[01][0-9]-*.patch
```

The driver reports `Mesa 27.0.0-devel (git-<commit>)`, without a date. `<commit>` is
the last commit of this repository that changed the patches above, not a
Mesa commit. It has 10 characters, the limit of `bin/git_sha1_gen.py`; with 8 it can look
like a date. Set it for the build, or Mesa puts its own commit there:

```sh
export MESA_GIT_SHA1_OVERRIDE=$(git -C /path/to/this/repository log -1 --format=%H -- 'patches/mesa-27/00[01][0-9]-*.patch' | cut -c1-10)
```

## State per arch

The driver for PanPlay and PanProbe 1.4.0 is `Mesa 27.0.0-devel (git-f8db14390b)`, sha256 `8a4511b6`, with `0001` to `0018`. It ran on
2026-12-24 in the final 1.4.0 test apps:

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
| v6, v7 | `fl12_0_exec` 50/50 and `fl12_1_exec` 46/46 on a Mali-G72 (v6) and a Mali-G52 (v7). See `worklogs/g615-dxvk/device-runs/2026-12-23-ftl-fl12-run3/`. |
| v9 | `fl12_0_exec` 60/60 and `fl12_1_exec` 46/46 on a Mali-G57. Without `0015`, `no_attachments.empty_scissor` fails, because a scissor of size 0 draws one pixel. No waits near 20 ms in `wait_latency` (without `0010`). In PanPlay with vkd3d-proton 22307558: 12_0 and 12_1 devices are created, and vkd3d-tests `tiled` (19049 checks), `rov` (1599) and our 3D scene for 12_1 pass, the scene with 17.5 fps. The 12_0 scene failed at times (`typed_uav_load`), also with `0010` alone. In PanPlay 1.4.0, which has the vkd3d-proton readback patch, it passed in our one run and in 5 of 5 finished runs reported by another session. Cause probably old CPU cache lines in the readback, not proven, see `pending/NEXT.md`. Without `0010`, Microsoft's reserved resources sample and `conservative` (53 checks) pass too, and `tiled` has 4 failures. See `worklogs/g615-dxvk/device-runs/2026-12-23-panplay-fl12-3d/results.md` and `worklogs/g615-dxvk/device-runs/2026-12-23-panplay-dx12-official/results.md`. |
| v10 | `fl12_0_exec` 50/50 and `fl12_1_exec` 46/46 on a Mali-G710. |
| v12 | `fl12_0_exec` 50/50 and `fl12_1_exec` 44/44 on a Mali-G720. |
| v11 | `fl12_0_exec` 60/60 and `fl12_1_exec` 46/46 on a Mali-G615. With `0014` voxelizing in our 12_1 scene takes 2.25 ms instead of 2621 ms, and the scene runs at 97.5 instead of 1.0 fps (one run each). D3D11 cube in PanPlay 1.4.0 on 2026-12-24, default switches, EGL display path: 257.8 fps against 207.9 with v26.3.1 (one scene, two reference passes). An older note from 2026-12-22 says about 0.78x of v26.3.1; its app version and switches are not recorded, so why the two differ is unknown. Waits near 20 ms in `wait_latency` with 1, 2 and 4 threads: 0, 0, 0 with `0007` and 0, 230, 451 without it. In PanPlay with vkd3d-proton 22307558: 12_0 and 12_1 devices are created, the reserved resources sample and vkd3d-tests `tiled` (19049 checks), `rov` (1599) and `conservative` (53) pass. Our 3D scenes pass in PanPlay 1.4.0, which has the vkd3d-proton readback patch: 12_1 in 5 of 5 runs (101.7 to 103.8 fps), 12_0 in 3 of 3 (115.4 to 117.3 fps). Before, 12_0 failed in every run (`typed_uav_load`) and 12_1 in most (`voxels`, `rov` once). This fits old CPU cache lines in the readback, but is not proven, see `pending/NEXT.md`. See `worklogs/g615-dxvk/device-runs/2026-12-23-panplay-fl12-3d/results.md` and `worklogs/g615-dxvk/device-runs/2026-12-23-panplay-dx12-official/results.md`. |
| v13 | `fl12_0_exec` 50/50 and `fl12_1_exec` 46/46 on a Mali-G925-Immortalis. See `worklogs/g615-dxvk/device-runs/2026-12-23-rtl-v13-sm-x930-fl12/`. |
| v14 | `fl12_0_exec` 50/50 and `fl12_1_exec` 46/46 on a Mali-G1-Ultra. See `worklogs/g615-dxvk/device-runs/2026-12-23-rtl-v14-sm-x940-fl12/`. |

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
