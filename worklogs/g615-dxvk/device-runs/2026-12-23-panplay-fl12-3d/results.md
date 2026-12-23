# Own 3D tests for 12_0, 12_1 and 12_2 in PanPlay, v9 and v11 (2026-12-23)

**On v11 (Mali-G615) both scenes FAIL**: `fl12_0` in all three runs, `fl12_1` in two of three. The cause is open. On v9 (Mali-G57) both pass.

Arm64ec test programs, 25 s per 3D scene if not noted otherwise, `PANVK_SPARSE_SHADOW=1`.

- Driver: Mesa 27.0.0-devel (3d8cf514ed) with patches 0001 to 0010, sha256 `e272de5b`. Control: without 0010, sha256 `d587f158`.
- PanPlay test build with a separate package id, sha256 `685adbea`. Components: vkd3d-proton 22307558 (3.0.1-452),
  DXVK 3.1.1 (dxgi), Proton 11.0-2 arm64ec, FEX 2609.1.
- 3D tests: `apps/panvk-launcher/tests/dx12/fl12-3d`, arm64ec exe sha256 `5426b882`.
- Direct tests: `tests/vkd3d/fl12`, `fl12_0_exec` sha256 `353c8efd` (55 checks), `fl12_1_exec` sha256 `164d54c2`.

## v9: direct tests

Mali-G57 MC2 (JM), one run without reruns.

| Test | without 0010 | with 0010 |
|---|---|---|
| `depth.side_effects` | FAIL: the shader ran 8192 times, want 16384 | PASS |
| `depth.side_effects.early` | PASS | PASS |
| `depth.input_attachment.read_only` | FAIL, 6024 pixels: 0/64 and stencil 0, want 32/64 and 17 | FAIL, 6076 pixels, same values |
| `depth.input_attachment` | FAIL, 10456 pixels: 16/64 and 17, want 32/64 and 17, "what this fragment writes" | FAIL, 10064 pixels: 8/64 and 0, want 16/64 and 17 |
| `depth.input_attachment.stencil` | FAIL, 10888 pixels: 32/64 and 19, want 32/64 and 18, "what this fragment writes" | FAIL, 10864 pixels: 32/64 and 0, want 32/64 and 18 |
| `fl12_0_exec`, all | 51 pass, 4 fail | 52 pass, 3 fail |
| `fl12_1_exec`, all | not run | 46 pass |

The values are those of the first wrong pixel, the only one that the test prints.

## v9: PanPlay, driver with 0010

| Pass | Result | Average fps | 1 % low | GPU time per frame | VRAM |
|---|---|---|---|---|---|
| `fl12_0` | PASS, 6 checks | 22.7 | 12.6 | 30.47 ms: tiles 1.08, scene 11.98, post 16.78, overlay 0.64 | 115 MB |
| `fl12_1` | PASS, 6 checks | 2.3 | 1.8 | 539.68 ms: voxelize 491.72, opaque 25.24, glass 19.98, resolve 2.27, overlay 0.48 | 129 MB |
| `fl12_2` | FAIL as expected, 6 features missing; its sampler feedback check passes | 70.3 | 43.7 | 11.53 ms: accel 0.03, scene 7.74, feedback 1.06, resolve 1.64, overlay 1.07 | 117 MB |
| `vkd3dtiled` | PASS, 0 of 19049 checks failed, 7 skipped | - | - | - | - |
| `vkd3drov` | PASS, 0 of 1599 checks failed | - | - | - | - |

`vkd3dtiled` had 4 failures without 0010: `../2026-12-23-panplay-dx12-official/results.md`.

`fl12_1` reports `rov_control=race`: without ordering all 65536 pixels were wrong, with rasterizer ordered views none.

Two screenshots per scene, at least 6 s apart (`v9-fl12_0-1.webp` to `v9-fl12_2-2.webp`, scaled down), were compared by
eye with the pictures from RADV on the PC. Content and colours look right, the scenes move, and the overlay is readable.

## v9: diagnosis run

- `PANVK_ZS_PRELOAD_ALWAYS=1`: the same three `depth.input_attachment` cases still fail. `.read_only` has 4096 wrong pixels,
  not 6076, and reads 0/64 and 0 as before.
- `fl12_1` without conservative rasterization (`12_1 nocons`, 15 s; its failed voxel check is expected): voxelize 485.80 ms.
  With it, in the same slot: 491.09 ms. So the emulation of conservative rasterization is not the cause of the slow pass.
- The ROV self-check takes 498 ms in both (8 loops).

## v11: direct tests

Mali-G615 MC6 (CSF), driver with 0010: `fl12_0_exec` 55 of 55 and `fl12_1_exec` 46 of 46 pass, the three
`depth.input_attachment` cases included.

## v11: PanPlay

| Run | `fl12_0` | wrong texels of 4096 in `typed_uav_load`, check by check | `fl12_1` | first `voxels` check |
|---|---|---|---|---|
| 1, with 0010 | **FAIL** | 512, 576, 96, 320, 848, 0 | **FAIL** | 120 missing, 1133 extra of 5441 |
| 2, without 0010 | **FAIL** | 1904, 3136, 176, 1872, 1312, 0 | **FAIL** | 0 missing, 3402 extra of 5441 |
| 3, with 0010, 12 s | **FAIL** | 3328, 3840, 0, 480 | PASS | 0 missing, 0 extra |

- Format of `typed_uav_load`: R8G8B8A8_UNORM. The test prints counts, not values. All counts are multiples of 16 texels
  (64 bytes).
- `voxels` compares the bit grid that the GPU wrote with a reference that the CPU computes. All later `voxels` checks pass in
  every run. The shader filters out coverage that is too large, so the check cannot see that.
- All other self-checks pass in every run: `tiles` in `fl12_0`, `rov` in `fl12_1`, `sampler_feedback` in `fl12_2`.
- vkd3d-tests `tiled` (19049 checks) and `rov` (1599) pass (run 1).

| Pass (run 1) | Average fps | 1 % low | GPU time per frame |
|---|---|---|---|
| `fl12_0` | 116.9 | 46.1 | 6.02 ms: tiles 0.10, scene 2.38, post 3.39, overlay 0.16 |
| `fl12_1` | 1.0 | 0.4 | 2694.97 ms: voxelize 2686.52, opaque 2.45, glass 4.01, resolve 1.87, overlay 0.12 |
| `fl12_2` | 118.2 | 67.3 | 6.13 ms: accel 0.47, rate 0.01, scene 3.75, feedback 0.93, resolve 0.78, overlay 0.19 |

The ROV self-check takes 2686 ms (8 loops). `fl12_2` fails as expected: 5 features are missing, the ones of the v9 list
without "viewport index without geometry shader", which v11 has.

The pictures look like the ones from v9 (`v11-fl12_0-1.webp` to `v11-fl12_2-2.webp`, from run 1). There is only one of `fl12_1`,
because its first picture comes after about 9 s.

## v11: search for the cause

Suspected, not confirmed: a stale CPU cache. vkd3d-proton uses cached memory for readback buffers and invalidates it in `Map()`,
and our test keeps the buffer mapped. The counts in steps of 64 bytes fit, and so does that both failing reads come right after
another read of the same buffer.

- `PANVK_DEBUG=no_wb_mmap` gave no answer: both scenes stop at the start with `E_OUTOFMEMORY` (0x8007000e) in
  `CreateCommittedResource`.
- `PANVK_KBASE_COHERENT_POOLS=1` was not run, for lack of time.
- The Bindless Sponza download was not finished after 196 s, so that test did not run.

## v11: free storage after the test app is removed

Right after each of the two runs, /data had about 360 MB less free space than before the install (15,743,700 to 15,382,124 KB, and
15,383,724 to 15,024,204 KB). The loss of the first run had come back 6 minutes later. Another app of about 400 MB, installed
the same way, showed the same loss. A check without root found nothing of ours left on the phone. A likely cause, not shown:
the system keeps the deleted APK open for a while.

## 12_2 capabilities on v9

The highest created level is 12_1. The same list is on the screen (`v9-fl12_2-1.webp`).

| Capability | Has | Needs | |
|---|---|---|---|
| Ray tracing tier | 0 | 1.1 | **missing** |
| Mesh shader tier | 0 | 1.0 | **missing** |
| Variable shading rate tier | 0 | 2 | **missing** |
| Sampler feedback tier | 0.9 | 0.9 | yes |
| Shader model | 6.8 | 6.5 | yes |
| Conservative rasterization tier | 1 | 3 | **missing** |
| Rasterizer ordered views | 1 | 1 | yes |
| Resource binding tier | 3 | 3 | yes |
| Tiled resources tier | 2 | 3 | **missing** |
| Typed UAV load | 1 | 1 | yes |
| Logic op | 1 | 1 | yes |
| Wave ops | 1 | 1 | yes |
| Int64 shader ops | 1 | 1 | yes |
| Viewport index without geometry shader | 0 | 1 | **missing** |
| Depth bounds test | 1 | 1 | yes |
| Copy queue timestamps | 1 | 1 | yes |
| Casting fully typed formats | 1 | 1 | yes |

## Open points

- The three `depth.input_attachment` cases fail with both drivers. The cause is not known yet. `.read_only` fails too, so a
  fragment that reads its own write cannot be the only cause.
- The voxelize pass draws 3072 triangles and needs 492 ms on v9 and 2.7 s on v11. Suspected, not measured: the pass has no
  render targets, and the driver may run it over an area of 16384x16384.
- `fl12_0` and `fl12_1` on v11, see above.
