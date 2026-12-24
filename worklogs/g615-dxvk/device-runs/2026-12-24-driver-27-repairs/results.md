# Repairs for driver 27.0.0 (0019 to 0031), 2026-12-24

The 1.4.0 driver `git-f8db14390b` had several faults on all archs. `0019` to `0031` in `patches/mesa-27` repair them.
With all repairs a Mali-G615 (v11) passes 87 of 87 direct tests. A Mali-G57 (v9) passes 83 of 89, skips 5 and fails one, a resolve without a draw.
A Mali-G52 (v7) passes 84 of 89 and skips 5. Its D3D12 tests of rasterizer ordered views pass too; they failed with `git-f8db14390b`. v6, v10 and v12 to v14 have not run with this driver.

## Drivers

| Name here | Driver | Size | sha256 |
|---|---|---|---|
| Test driver | Mesa 27.0.0-devel (git-TESTCAND02) | 31004456 | `af0f612e70f8a361e9b1cecf6bfe31db0c9d042893e72428416ed94922fd2a3c` |
| Final | Mesa 27.0.0-devel (git-b3879d113f) | 31004456 | `5b43af6420ebcf69474d12aa4ec501aaf1fabfa59eb1c64208d41cff4ad1b234` |
| rov1 | Mesa 27.0.0-devel (git-TESTROV001): `0001` to `0018`, `0020`, `0021`, with a switch for each of the two | 31005048 | `5ccd378c8b6d5578713e181231e7fcce237d09d40510b623cc3a9b32ce7c01be` |
| rov2 | Mesa 27.0.0-devel (git-TESTROVZ02): rov1 and `0023` | 31005208 | `cefa18d7cfe04189465770c41437129be33e63b3f6f81876da3398fd98da1193` |
| Before | Mesa 27.0.0-devel (git-f8db14390b) | 31004776 | `8a4511b6fba3fc7288a2d74192de6880a67a7f716bce6c377345c5c3e162ec79` |

The results with all repairs are from the test driver, the older ones on v7 from rov1 and rov2. The final driver has the same code and data; only its name and build id differ.
This was checked by comparing the two files: every changed reference in code and data leads to the same string.

## Devices

| Device | GPU | Where |
|---|---|---|
| X6 Pro | Mali-G615 MC6, v11 | local |
| Lenovo TB336FU | Mali-G57 MC2, v9 | local |
| Galaxy A05 (SM-A055F) | Mali-G52 r1 MC2, v7 | rented |

## Faults and repairs

| Patch | Fault | Archs |
|---|---|---|
| 0019 | Clears, blits and resolves of layered targets reached layer 0 only | v9 |
| 0020 | The first load of a critical section could run before the wait for older fragments | v6, v7 |
| 0021 | A draw without `gl_Layer` ran once per layer | v6, v7 |
| 0022 | A geometry shader that writes `gl_Layer` drew into every layer | v6, v7 |
| 0023 | A fragment shader that only writes bindless images did not run without a color target | v6, v7 |
| 0024 | Fragment shaders from pipeline libraries read varyings that were never set up | v9 |
| 0025 | The dummy sampler and dynamic buffers were looked up in the wrong place in such shaders | v10 and later |
| 0026 | More than 16 vertex buffers wrote over other state, up to device lost | all |
| 0027 | `textureGrad()` ignored the LOD bias of the sampler | v9 to v11 |
| 0028 | Logic op NOOP or write mask 0 removed older fragments | all |
| 0029 | The same for a target without a shader output | v9 |
| 0030 | A pass that loads and resolves without a draw did nothing | all |
| 0031 | Too much address space kept for sparse resources: a test with 28 D3D11 devices ran out | v9 and later |

`0020` to `0023` come from the wrong rasterizer ordered views in D3D12 on v6 and v7, see
[the comparison of 26.3.1 and 27.0.0](../2026-12-24-26.3.1-vs-27.0.0/results.md). What `0020` and `0021` each repair in the direct tests is measured below. In D3D12 the two alone were not enough, see the results on v7.

## Direct tests with all repairs

Cases of the extended `fl12_1_exec`, direct Vulkan, one run each.

| Device | Pass | Skip | Fail |
|---|---|---|---|
| Mali-G615, v11 | 87 | 0 | 0 |
| Mali-G57, v9 | 83 | 5 | 1 |
| Mali-G52, v7 | 84 | 5 | 0 |

v9 and v7 have two cases more, `rov.straight.vkd3d_pass` and `rov.pixel.1x.vkd3d_pass`. They ran alone and pass. They did not run on v11.

| Cases | v11 | v9 | v7 | Patch |
|---|---|---|---|---|
| `rov` (22, on v9 and v7 24) | pass | pass | pass | 0020 on v6/v7 |
| `conservative` and `attributes` (26) | pass | pass | pass | - |
| `layered.clear` (4) | pass | pass | pass | 0019 on v9 |
| `layered.none`, `layered.gs`, `layered.store` (11) | pass | pass | pass | 0021 and 0022 on v6/v7 |
| `layered.vs`, `layered.tes` (5) | pass | skipped | skipped | - |
| `store_only` (3) | pass | pass | pass | 0023 on v6/v7 |
| `library` (4) | pass | pass | pass | 0024 |
| `vertex_input` (3) | pass | pass | pass | 0026 |
| `sampler.grad_bias` (1) | pass | pass | pass | 0027 |
| `keep` (6) | pass | pass | pass | 0028, 0029 |
| `resolve.one_tile` (1) | pass | pass | pass | 0030 |
| `resolve.no_draw` (1) | pass | **fail** | pass | 0030 |

- The skipped cases need `shaderOutputLayer`, which the driver does not offer on v9 and v7.
- `resolve.no_draw` on v9: `pixel 0 0: got 00000000, want 44332211`. It fails in the same way with `git-f8db14390b`, so it is not a new fault, but `0030` does not repair it on v9. There is a suspect, but no proven cause. A test patch for it has not run on a device; it is meant for a later version.
- `rov.control` runs without an interlock and is meant to give wrong results. It did on all three devices, so the `rov` cases can detect a missing interlock there.

## D3D12 on v7

Galaxy A05, PanPlay 1.4.0 with vkd3d-proton 22307558, one run each, caches off.

| Test | Before | rov1 | rov1 without `0020` | All repairs (test driver) |
|---|---|---|---|---|
| vkd3d-proton `rov`, 1599 checks | 844 failures | 844 failures | 844 failures | **pass, 0 failures** |
| Our 12_1 scene | fail (`rov`), 0.6 fps | fail (`rov`), 7.4 fps | fail (`rov`), 7.6 fps | **pass, 7.3 fps** |
| `d3d12fl_all` | 12_1 fails, 245.2 fps | 12_1 fails, 196.5 fps | 12_1 fails, 249.1 fps | **11_0 to 12_1 pass**, 12_2 unsupported, 202.5 fps |

- `0020` and `0021` alone did not change the 844 failures. The repair that was still missing is in `0022` to `0031`, most likely `0023`, because vkd3d-proton writes such textures through bindless images. No D3D12 run shows this patch by patch.
- The wait for older fragments (`0020`) costs speed in `d3d12fl_all`: 196.5 instead of 249.1 fps, 21 % less, with rov1 and its switch in one phone session. All repairs against "Before" are 17 % less (202.5 and 245.2 fps), from two phone sessions. The faster runs gave wrong results.
- The frame rates are those of the test harness. The test programs print slightly different ones, for example 7.9 fps for the last 12_1 scene.

## Direct tests on v7 with the first repairs only

Galaxy A05, the same direct tests. None of these runs has all repairs.

| Driver | `rov`, `conservative`, `attributes`, `layered` | Failed cases |
|---|---|---|
| 26.3.1 (git-795ca7ff3e) | 3 pass, 46 skip, 13 fail | 12 `layered` cases, `attributes.gs.prim_id`. No interlock and no conservative rasterization, so those cases are skipped |
| Before | 49 pass, 5 skip, 14 fail | `rov.straight.color`, `rov.straight.nocolor`, 12 `layered` cases |
| rov1 | 57 pass, 5 skip, 8 fail | the 6 `layered.gs` and the 2 `layered.store.gs` cases |
| rov1 without `0020` | 54 pass, 5 skip, 11 fail | the same 8, and the 3 `rov.straight` cases |
| rov1 without `0021` | 51 pass, 5 skip, 12 fail | the same 8, and `layered.none` (2), `layered.clear.then_draw`, `layered.store.none.direct` |

- The two runs with rov1 and with rov1 without `0020` have 70 cases, with the two `vkd3d_pass` cases. "Before" and rov1 without `0021` have 68, without them.
- So `0020` repairs the three `rov.straight` cases, and `0021` the four layered cases without a geometry shader. 26.3.1 already had the layered faults.
- The 8 cases with a geometry shader are what `0022` is for. rov1 and rov2 do not have it.
- `store_only.bindless` and `store_only.bindless_rov` fail with "Before" and with rov1 (`16384 never written`) and pass with rov2, so `0023` repairs them. `store_only.bound` passes with all three.
- `resolve.no_draw` fails with "Before" and with rov1. Neither has `0030`.
- `keep` (6), `library` (4), `sampler.grad_bias` and `resolve.one_tile` pass already with "Before".
- `vertex_input.32_ids` is skipped, because these drivers offer only 16 vertex buffers.

## Open

- **OPEN, v6:** no run with the repairs.
- **OPEN, v9:** `resolve.no_draw`, no proven cause.

## Not tested

- v10 and v12 to v14 with this driver.
- `0031`: 30 D3D11 devices in one process are not proven.
- `0025` has no result of its own.
- Games, memory use and long runs with this driver, and speed except for the single runs on v7 above. `0028` and `0029` can cost speed, because fewer hidden fragments are skipped.
