# Mesa 27 port

The whole driver on Mesa 27, with feature level 12_0 (sparse residency), speed
and memory work. Not used by `scripts/apply-patches.sh`, CI or the patch series
ID; `sources.lock` still pins the 26.3 series.

- Mesa base: `3d8cf514edb55209111fbda3dbc6d6cb48717af0` (27.0.0-devel)
- `0001-mesa-27-port.patch`: 135 modified and 69 new files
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
  Fixes 4 failures of vkd3d-tests `tiled`. **Not run on a device yet.** Test:
  `depth.side_effects` in `fl12_0_exec`.

## Apply

```sh
git checkout 3d8cf514edb55209111fbda3dbc6d6cb48717af0
git apply /path/to/patches/mesa-27/00[01][0-9]-*.patch
```

## State per arch

The v9 and v11 results are from the driver with `0001` to `0009`, the others
from the driver without `0007`. None has `0010`; its two new checks make
`fl12_0_exec` 52 checks instead of 50.

| Arch | State |
|------|-------|
| v6, v7 | `fl12_0_exec` 50/50 and `fl12_1_exec` 46/46 on a Mali-G72 (v6) and a Mali-G52 (v7). See `worklogs/g615-dxvk/device-runs/2026-12-23-ftl-fl12-run3/`. |
| v9 | `fl12_0_exec` 50/50 and `fl12_1_exec` 46/46 on a Mali-G57. No waits near 20 ms in `wait_latency`. In PanPlay with vkd3d-proton 22307558: 12_0 and 12_1 devices are created, Microsoft's reserved resources sample and vkd3d-tests `rov` (1599 checks) and `conservative` (53) pass; `tiled` has 4 failures in 19049 checks, the bug that `0010` is for. See `worklogs/g615-dxvk/device-runs/2026-12-23-panplay-dx12-official/results.md`. |
| v10 | `fl12_0_exec` 50/50 and `fl12_1_exec` 46/46 on a Mali-G710. |
| v12 | `fl12_0_exec` 50/50 and `fl12_1_exec` 44/44 on a Mali-G720. |
| v11 | `fl12_0_exec` 50/50 and `fl12_1_exec` 46/46 on a Mali-G615. D3D11 is about 0.78x of v26.3.1; cause known, not fixed. Waits near 20 ms in `wait_latency` with 1, 2 and 4 threads: 0, 0, 0 with `0007` and 0, 230, 451 without it. In PanPlay with vkd3d-proton 22307558: 12_0 and 12_1 devices are created, the reserved resources sample and vkd3d-tests `tiled` (19049 checks), `rov` (1599) and `conservative` (53) pass. See `worklogs/g615-dxvk/device-runs/2026-12-23-panplay-dx12-official/results.md`. |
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
