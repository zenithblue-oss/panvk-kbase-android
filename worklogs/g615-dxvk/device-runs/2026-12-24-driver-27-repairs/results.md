# Repairs for driver 27.0.0 (0019 to 0039), 2026-12-24

The 1.4.0 driver `git-f8db14390b` had several faults on all archs. `0019` to `0031` in `patches/mesa-27` repair them.
With all repairs a Mali-G615 (v11) passes 87 of 87 direct tests. A Mali-G57 (v9) passes 83 of 89, skips 5 and fails one, a resolve without a draw.
A Mali-G52 (v7) passes 84 of 89 and skips 5. Its D3D12 tests of rasterizer ordered views pass too; they failed with `git-f8db14390b`.

`0032` to `0039` came later on the same day. The final driver is `git-fd636af89c`. With it, or with a driver that has the same code for that GPU, no direct test fails on v7, v9 and v12 to v14, see [Final driver](#final-driver-0032-to-0039). v6 and v10 have not run with any of the repairs. The sections before it are about `0019` to `0031`.

## Drivers

| Name here | Driver | Size | sha256 |
|---|---|---|---|
| Test driver | Mesa 27.0.0-devel (git-TESTCAND02) | 31004456 | `af0f612e70f8a361e9b1cecf6bfe31db0c9d042893e72428416ed94922fd2a3c` |
| With `0031` | Mesa 27.0.0-devel (git-b3879d113f) | 31004456 | `5b43af6420ebcf69474d12aa4ec501aaf1fabfa59eb1c64208d41cff4ad1b234` |
| rov1 | Mesa 27.0.0-devel (git-TESTROV001): `0001` to `0018`, `0020`, `0021`, with a switch for each of the two | 31005048 | `5ccd378c8b6d5578713e181231e7fcce237d09d40510b623cc3a9b32ce7c01be` |
| rov2 | Mesa 27.0.0-devel (git-TESTROVZ02): rov1 and `0023` | 31005208 | `cefa18d7cfe04189465770c41437129be33e63b3f6f81876da3398fd98da1193` |
| Before | Mesa 27.0.0-devel (git-f8db14390b) | 31004776 | `8a4511b6fba3fc7288a2d74192de6880a67a7f716bce6c377345c5c3e162ec79` |

The results with all repairs are from the test driver, the older ones on v7 from rov1 and rov2. `git-b3879d113f` has the same code and data; only its name and build id differ.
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
- `resolve.no_draw` on v9: `pixel 0 0: got 00000000, want 44332211`. It fails in the same way with `git-f8db14390b`, so it is not a new fault, but `0030` does not repair it on v9. `0036` does, see below.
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

## Final driver (0032 to 0039)

What each patch repairs is in `patches/mesa-27/README.md`.

| Name here | Driver | Patches | Size | sha256 |
|---|---|---|---|---|
| Final | Mesa 27.0.0-devel (git-fd636af89c) | `0001` to `0039` | 31012536 | `2ffa893cdd30447b4abf8eae88ae1a55eba009ff543fbd4b86ce316e09301596` |
| v7b | git-TESTV7X002, same code and data as Final | `0001` to `0039` | 31012536 | `861f0396c5e45fc0c15d82180baee15744351a44347f290c17f54744c1c304e3` |
| v7a | git-TESTV7X001 | `0001` to `0038` | 31012296 | `770e22089176a8682b303e43a5894294ef98ff962fcc3654544cf4e978f2d2dd` |
| 7ed9 | Mesa 27.0.0-devel (git-7ed9327b9b) | `0001` to `0036` | 31005064 | `fc25e68d96e870a612a51a25d9675acd5a0fbb8dfc7aa5ef494ad8655f3a5641` |
| 150c | git-TEST150C01, same code and data as 7ed9 | `0001` to `0036` | 31005064 | `96d09101e5ff83013bb8f2b1436c208f07148e3112e7a4101bee8272900659bd` |
| 150a | git-TEST150A01, same code as 7ed9 for v13 | `0001` to `0035`, a test patch for v9 | 31004920 | `5ed935602d4f5430b4806ec10ee785010a9527afc3029777620bb069ae2ee17f` |

For v9 to v14 the code of Final and 7ed9 is the same, apart from the trial allocation of `0039`, which only runs where no dma-heap can be opened. This was compared in the source.

### Results per arch

| Arch | Device | Direct tests | PanProbe | PanPlay | 12_0 and 12_1 scene, fps |
|---|---|---|---|---|---|
| v7 | Galaxy A05, Mali-G52 | 84 pass, 5 skip (Final) | 49 of 49 (v7b) | no new failure (v7b, not all tests) | 2.3 and 7.9 |
| v9 | Lenovo TB336FU, Mali-G57 | 82 pass, 5 skip (150c) | 49 of 49 (7ed9) | no new failure (7ed9) | 22.5 and 17.4 |
| v11 | X6 Pro, Mali-G615 | not run | 49 of 49 (7ed9) | no new failure (7ed9, without vkd3d-proton `rov`) | 120.2 and 94.8 |
| v12 | SM-X926B, Mali-G720 | 89 pass (7ed9) | 49 of 49 (7ed9) | no new failure (7ed9) | 168.3 and 184.6 |
| v13 | SM-X930, Mali-G925 | 89 pass (150a) | 49 of 49 (`git-b3879d113f`) | no new failure (150a) | 185.7 and 212.0 |
| v14 | SM-X946B, Mali-G1-Ultra | 89 pass (7ed9) | 49 of 49 (7ed9) | no new failure (7ed9) | 341.3 and 205.6 |

- No direct test fails. The skipped cases need `shaderOutputLayer`. On v9 the two `vkd3d_pass` cases are not in the count; they pass with 150a.
- "No new failure" means that only checks fail that also failed before. Most of them are known faults in DXVK. The frame rates are the ones that the scenes print.
- v9: the D3D10 scene runs at 27.6 and 27.8 fps, before at 14.1. vkd3d-proton `tiled` (19049 checks) and `rov` (1599 checks) have 0 failures. Some runs of the `d3d12` sample are about 5 % slower, with 7ed9 (4 of 17) and with `git-b3879d113f` (2 of 17).
- v11: the `d3d12` sample runs at 121.8 fps.
- v12: in turns with `git-b3879d113f`, two runs each, the D3D9 scene was about 5 % slower with 7ed9. That is not proven. The 12_0 scene stutters with both drivers, 1 % low 23 to 27 fps.

### v7

Galaxy A05, Android 14, kernel 4.19.191, one run each. The phone has `/dev/ion` and no `/dev/dma_heap`.

| Test | 7ed9 | v7b |
|---|---|---|
| D3D9 cube, 32-bit | ends before the first frame | 54.4 fps |
| D3D8 cube, 32-bit | ends before the first frame | 51.3 fps |
| D3D10 scene | 2.7 fps, GPU time 681 ms | 5.8 fps, GPU time 171 ms |
| `SHADER_LOD_10_1` in it | fails: got 9, want 6 | pass |
| D3D11 scene | 37.8 fps | 37.6 fps |
| D3D9 scene | 39.2 fps | 39.5 fps |
| D3D8 scene | 12.2 fps | 12.2 fps |
| `d3d12fl_all` | 192.9 fps | 194.9 fps |
| D3D11 cube | 156.9 fps | 156.9 fps |
| vkd3d-proton `rov` and `tiled` | pass | pass |

- The faults are older than 7ed9. The D3D10 scene has the same with `git-b3879d113f` (2.7 fps, 677 ms, got 9). The D3D9 cube also ends with `git-b3879d113f`, `git-f8db14390b` and 26.3.1, each time with `ION_IOC_ALLOC failed: Inappropriate ioctl for device`.
- v7a, without `0039`, runs the D3D10 scene at 6.1 fps with 168 ms.
- `resolve.no_draw` alone in its process passes 3 of 3 times with Final.
- PanPlay and PanProbe have not run with the file of Final itself, only with v7b.
- The scenes still fail 12 checks with v7b. The same checks fail on v9.

The logs are in `work/fl12/tests/cloud/all-arch/results/`, for v7 in `rtl/v7-fd636`, `rtl/v7-testv7b` and `rtl/v7-final`. They are not in git.

## Open

- **OPEN, v6 and v10:** no run with the repairs. `0037` and `0038` also change v6.
- **OPEN, v7:** still slow, and the cause was not looked for: the `d3d12` sample (1.7 fps with 7ed9), the 12_0 scene (2.3 fps) and the D3D10 scene (about 6 fps, 0.7 fps in the first second).

## Not tested

- `0039` on a phone where ION works.
- The direct tests on v11 with `0032` to `0039`.
- `0031`: 30 D3D11 devices in one process are not proven.
- `0025` has no result of its own.
- Games, memory use and long runs with this driver, and speed except for the single runs on v7 above. `0028` and `0029` can cost speed, because fewer hidden fragments are skipped.
