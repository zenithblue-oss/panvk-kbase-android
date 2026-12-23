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
- `0006-…`: 12_0 on by default on v13/v14. Not run on v13/v14 hardware.
  `PANVK_SPARSE_SHADOW=0` turns it off.
- `0008-…`: stores to sparse BC images on v6/v7.
  `0007` is reserved.

## Apply

```sh
git checkout 3d8cf514edb55209111fbda3dbc6d6cb48717af0
git apply /path/to/patches/mesa-27/000[1-68]-*.patch
```

## State per arch

| Arch | State |
|------|-------|
| v6, v7 | `fl12_0_exec` 50/50 on a Mali-G72 and a Mali-G52. 12_1 is on by default but has known failures: with patches 0001 to 0006, `fl12_1_exec` gave 40 of 44, the failures all in conservative rasterization with a geometry shader, indexed indirect draws and tessellation. See `worklogs/g615-dxvk/device-runs/2026-12-23-ftl-v6-v7-fl12/`. |
| v9 | `fl12_0_exec` 50/50 and `fl12_1_exec` 44/44 on a Mali-G57. |
| v10 | `fl12_0_exec` 50/50 and `fl12_1_exec` 46/46 on a Mali-G710. |
| v12 | `fl12_0_exec` 50/50 and `fl12_1_exec` 44/44 on a Mali-G720. |
| v11 | `fl12_0_exec` 50/50 and `fl12_1_exec` 44/44 on a Mali-G615. D3D11 is about 0.78x of v26.3.1; cause known, not fixed. |
| v13, v14 | 12_0 is on by default. 12_0 and 12_1 have not run on hardware. |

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
