# fl12-3d: 3D scenes for Direct3D feature levels 12_0, 12_1 and 12_2

One raw D3D12 program in C with one scene per level. Each scene uses the features that the level requires, and checks
the results exactly by reading them back. No asset files: geometry, textures and the font are generated or embedded.

    fl12-3d-<arch>.exe 12_0|12_1|12_2 [control] [nohud] [remap|stale] [-secs N] [-sync N]     (also env FL12_SECS, FL12_SYNC)

It runs for 25 s at 1280x720, checks at the start, every 5 s and at the end, and stops. Exit code 0 means PASS, 1 means
FAIL. The last line is `FL12: PASS level=...` or `FL12: FAIL level=... reason=...`. The first frame is announced by
`FL12: Present frame=1`. The time spent in checks is not part of the fps values.

`remap` and `stale` look for old CPU cache lines in the readback buffer, which stays mapped. `remap` calls `Unmap` and `Map`
with a read range before every read. `stale` gives the checks what the CPU read first and prints every word that was wrong
then, while the GPU is idle. It reads, waits 100 ms, reads through the same pointer, calls `Map` at once and reads, and calls
`Map` and reads again after another 100 ms:

- `cache`: still wrong after the first wait, correct after the `Map`. The `Map` helped, not the time: an old cache line.
- `late`: still changed in the 100 ms after the `Map`, so the GPU wrote it after the fence.
- `undecided`: correct after the first wait without a `Map`: a late write, or the CPU dropped the old line in that time.

`remap` also prints how long the CPU needs to copy the 512 KiB (`copy_us`), to compare cached and uncached memory.

## What each scene proves

| Level | Picture | Self-check | Control: must FAIL |
|---|---|---|---|
| 12_0 | An island whose ground is one 8192x8192 reserved texture (341 MB) on a 16 MB heap. Tiles are mapped and unmapped as the camera moves. | `tiles`: contents of mapped tiles, zero from unmapped tiles, and residency feedback for each sample. `typed_uav_load`: typed UAV loads. | `nomap`, `nounmap` |
| 12_1 | Overlapping glass blended through rasterizer ordered views, and a knot voxelized with conservative rasterization. | `rov`: the order of 96 overlapping triangles in 65,536 pixels. `voxels`: no voxel that a triangle touches is missing, by an exact integer test. | `norov`, `nocons` |
| 12_2 | Moving objects made of mesh shader meshlets, ray traced shadows and reflections, a shading rate image from the last frame, and a feedback map of the floor. | One check per feature, see below. | `nomesh`, `noaccel`, `novrs`, `nofeedback` |

The 12_1 run also draws the ROV check without ordering. `rov_control=race` means that this gave wrong pixels, so the check
can see a missing order on this GPU. `no_race` means that it could not, and the ROV result then proves little.

The 12_2 checks:

- `mesh_shader`: 16 amplification groups start 40 mesh groups with 320 numbered rectangles. Every pixel of a 256x256
  target must hold the right number.
- `raytracing`: 8,192 inline rays (`RayQuery`) against two instances. Hit or miss, instance, primitive and distance must match.
- `variable_shading_rate`: a shading rate image with a known pattern. The number of pixel shader invocations must be
  exact, and each coarse pixel must hold one value.
- `sampler_feedback`: 169 writes at known levels into a MIN_MIP map. The decoded map must equal one of the two styles that
  the specification allows (only the region, or its whole block) in all 1,024 regions.

### Without a 12_2 device

The program takes the highest level that works, prints one `FL12: cap <name> reported=<v> needed=<v> yes|no` line for each
capability, and shows the same list on screen for the whole run. In these lines, ray tracing and mesh shader tiers are in
tenths and sampler feedback in hundredths, as in the D3D12 enums. Parts whose feature exists run and are checked; the others
print `MISSING`. Without shader model 6.0 only the list is drawn. The run ends with
`FL12: FAIL level=12_2 reason=missing:<list>`, followed by `failed=<check>` if a part that ran also failed. PASS needs a real
12_2 device and all four parts. The list of requirements is the one that vkd3d-proton 2230755 checks.

In the corner of the picture, the left inset is the shading rate image (red 1x1, yellow 1x2 or 2x1, green 2x2) and the right
inset the feedback map (light = fine mip level).

## Results (2026-12-23, x86_64 exe, Wine, vkd3d-proton 2230755, DXVK 3.1.1 dxgi)

| Scene | GTX 1650 | RADV Renoir | lavapipe (CPU) |
|---|---|---|---|
| 12_0 | PASS, 1589 fps, GPU 0.48 ms | PASS, 542 fps, GPU 1.61 ms | not run |
| 12_1 | PASS, 511 fps, GPU 1.83 ms, race | PASS, 189 fps, GPU 5.07 ms, race | not run |
| 12_2 | FAIL, missing ray tracing | FAIL, missing ray tracing, mesh shaders, VRS | FAIL, missing mesh shaders, VRS and others |
| 12_2 parts that pass | mesh, VRS, feedback | feedback | ray tracing, feedback |

Every control failed with the expected reason on each device where its feature exists; `nofeedback` ran on both GPUs, `nomesh`
and `novrs` on the GTX 1650, `noaccel` on lavapipe. With `VKD3D_FEATURE_LEVEL=11_1`, 12_0 and 12_1 end with
`reason=missing_level`. The overlay costs 0.01 ms (GTX 1650) and 0.02 to 0.03 ms (RADV), with the 12_2 list 0.02 and 0.05 ms.

The lavapipe runs used vkd3d-proton's override `VKD3D_SHADER_MODEL=6_5`, because lavapipe does not report the denormal
control that vkd3d-proton wants for shader models above 6.0. Do not use `VKD3D_FEATURE_LEVEL=12_2` for this test: it makes
vkd3d-proton report features that the driver does not have.

## Results on devices

Driver with Mesa patches 0001 to 0010, arm64ec exe. Details: `worklogs/g615-dxvk/device-runs/2026-12-23-panplay-fl12-3d/results.md`.

| GPU | 12_0 | 12_1 | 12_2 |
|---|---|---|---|
| Mali-G57 (v9) | **fail** at times: `typed_uav_load`, in 2 of 15 checks | pass, about 2 fps; 17.5 fps with driver patch 0012 | 6 features missing, sampler feedback passes |
| Mali-G615 (v11) | **fail**: `typed_uav_load`, in every run | **fail** in 1 of 2 runs: the first `voxels` check; about 1 fps | 5 features missing, sampler feedback passes |

The cause of the `typed_uav_load` and `voxels` failures is not known yet. It can be the way the test reads results back.

## Not proven

- No device here has the full level 12_2, so its PASS path has never run, and the four parts never ran together.
- No Vulkan validation layer was available.
- The voxel check finds missing voxels. Coverage that is too large is filtered out by the shader and still passes.
- The checks use separate small draws. The pictures themselves were looked at, not compared by the program.

## Files and build

    MINGW=<llvm-mingw> VKD3D_COMPILER=<vkd3d-compiler 1.19> DXC=<dxc 1.9.2609> ./build-fl12-3d.sh <out dir> [x86_64|arm64ec]

`FL12_SKIP_SHADERS=1` uses the generated headers that are checked in; then only llvm-mingw is needed.

| File | Contents |
|---|---|
| `fl12-3d.c` | the program |
| `fl12-3d.hlsl`, `fl12-3d_shaders.h` | shader model 5.0 for 12_0, 12_1 and the overlay, compiled with vkd3d-compiler |
| `fl12-3d-122.hlsl`, `fl12-3d-122_shaders.h` | shader model 6.0 and 6.5 for 12_2, compiled with dxc |
| `fbpatch.py` | adds the residency feedback that vkd3d-compiler 1.19 cannot compile |

vkd3d-compiler 1.19 miscompiles atomics on structured buffers with a dynamic index, so the voxel grid is a typed buffer.

| Exe | Bytes | SHA-256 |
|---|---|---|
| `fl12-3d-x86_64.exe` | 400,384 | `b6b4477abecfb13e56bc7192c23c4602b3786f583daa93168d62ebe0829ad0c2` |
| `fl12-3d-arm64ec.exe` | 416,768 | `5426b882815fa689815d88f5d6bbe54611d5e54a4d97e0755f070ad209e580fa` |

Built with llvm-mingw 20260922 (ucrt).

## License

All sources, shaders and generated headers here are PanVK project code, MIT. No third-party code or assets are included.
The exes statically contain the llvm-mingw runtime (mingw-w64 and compiler-rt, under their own permissive licenses). The
compilers are build tools and are not shipped.
