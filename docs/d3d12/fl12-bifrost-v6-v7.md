# D3D12 feature levels 12_0 and 12_1 on Bifrost (v6 and v7)

State on 2026-12-24. "Device" below means a real Mali-G72 (v6) or Mali-G52 (v7).

Both feature levels pass our tests on both devices: `fl12_0_exec` 50/50 and `fl12_1_exec` 46/46, with `patches/mesa-27` 0001 to 0006, 0008 and 0009. Both are on by default. These are direct Vulkan tests.

Through vkd3d-proton 12_1 was wrong: with driver 27.0.0 as `git-f8db14390b` (`0001` to `0018`) rasterizer ordered views (ROV) gave wrong results on a Mali-G72 (v6) and a Mali-G52 (v7). The vkd3d-proton ROV test had 844 failures in 1599 checks, see `worklogs/g615-dxvk/device-runs/2026-12-24-26.3.1-vs-27.0.0/results.md`. The causes we found are repaired in `0020` to `0023`, see "ROV through vkd3d-proton" below.

With `0001` to `0031` on a Galaxy A05 (v7), one run each, see `worklogs/g615-dxvk/device-runs/2026-12-24-driver-27-repairs/results.md`:

- The vkd3d-proton ROV test passes: 1599 checks, 0 failures.
- Our 12_1 scene passes with 7.3 fps, and all levels from 11_0 to 12_1 pass in `d3d12fl_all`.
- The extended `fl12_1_exec` has 84 passes in 89 cases, 5 skipped (no `shaderOutputLayer`) and no failure.
- Cost in `d3d12fl_all`: 17 % fewer frames than `git-f8db14390b` with all repairs, and 21 % for the wait of `0020` alone in an earlier test driver. The faster runs gave wrong results.
- **Open:** v6 has not run with the repairs.

With `0001` to `0039` on the same phone, one run each; the numbers are in the same results file:

- The final driver `git-fd636af89c` has the same 84 passes, 5 skipped cases and no failure in `fl12_1_exec`. The D3D12 runs are from a test driver with the same code and data.
- The vkd3d-proton tests `rov` and `tiled` pass, and so do our 12_1 scene (7.9 fps), our 12_0 scene (2.3 fps) and `d3d12fl_all` (194.9 fps).
- `0037` to `0039` do not change the feature levels. They repair Direct3D 10 `DrawAuto` and LOD queries on v6 and v7, and the memory of 32-bit programs on this phone.
- **Open:** the 12_0 scene is slow, and so is Microsoft's `d3d12` multithreading sample (1.7 fps with `git-7ed9327b9b`). The cause was not looked for.

On v9 and v11 one Microsoft sample and three vkd3d-proton test groups have run, see `worklogs/g615-dxvk/device-runs/2026-12-23-panplay-dx12-official/results.md`.

## What vkd3d-proton asks for

This was read from `device.c` of the bundled vkd3d-proton (commit 22307558).

- 12_0 needs feature level 11_1, tiled resources tier 2, resource binding tier 2, and typed UAV loads of the additional formats.
- Tiled resources tier 2 needs sparse binding, aliased and strict residency for buffers and 2D images, the standard 2D block shape, no aligned mip size, a sparse queue, `shaderResourceResidency`, `shaderResourceMinLod` and `filterMinmaxSingleComponentFormats`.
- 11_1 needs `logicOp`, `vertexPipelineStoresAndAtomics` (on through the drirc default) and 64 storage buffers and images per stage.
- 12_1 needs 12_0, pixel and sample fragment shader interlock, and `VK_EXT_conservative_rasterization`. The extension alone gives tier 1. Tier 2 also needs `degenerateTrianglesRasterized`, and tier 3 needs `fullyCoveredFragmentShaderInputVariable`.

The Mesa 27 code for v6 and v7 answers all of these with yes when the kernel gives it the sparse arena. `drawIndirectCount` is not part of the level check, but it is not supported on v6 and v7, so `ExecuteIndirect` with a count buffer has no native path there.

## Gap table

v6 and v7 have the same answer in every row unless it says otherwise.

| Piece | Level | Hardware | How it is done | State |
|---|---|---|---|---|
| Logic op, vertex stage stores, 64 storage buffers and images per stage | 11_1 | yes | Native; image and buffer descriptors through the attribute tables | In the driver |
| Typed UAV loads, 18 formats | 12_0 | yes | Native `LD_ATTR_TEX` with a conversion | In the driver |
| Min/max sampler reduction | 12_0 | no, starts at v10 | Shader emulation on the GPU | In the driver |
| Sparse buffers and images, aliasing | 12_0 | page tables yes, no user interface for binding | Address arena, rebound with `KBASE_IOCTL_MEM_ALIAS` | Passes on both devices |
| Non-resident reads return 0, writes are dropped | 12_0 | no | Separate read, write and resident slices of the arena; shaders send stores to the write slice | Passes on both devices |
| Residency feedback | 12_0 | no | A second texture access to the resident slice | Passes on both devices |
| Fragment shader interlock | 12_1 | the wait exists, used by framebuffer fetch | Clause dependencies on slots 6 and 7 | Direct tests pass on both devices (`0002`). Wrong through vkd3d-proton until `0020` to `0023`; with them it passes on v7, v6 is open |
| Conservative rasterization, tier 1 | 12_1 | no, starts at v11 | Grown triangles from the compute job that emulates geometry shaders | Passes on both devices (`0003`, `0009`) |
| Conservative rasterization, tiers 2 and 3 | not needed | no | Not attempted | Not advertised |

No piece turned out to have no workable route. The older plan in `worklogs/g615-dxvk/sparse-kbase-2026-10-27/README.md` and `docs/KBASE-SPARSE-FEASIBILITY.md` say that real aliasing cannot be done on these GPUs. The device result above shows that it can.

## 12_0

The code is the sparse residency work from the separate tree `panvk-kbase-android`, on by default on v6 to v12. It covers v6 to v14 and sits on a newer Mesa base than the patch stack in this repository. Of its 15 patches, 4 apply to this stack; the others conflict in dozens of places.

The last device run failed at the residency tests: job event 0x4 on v7 and a DATA_INVALID fault (0xc0058) at the texture descriptor on v6. Two causes were found and fixed afterwards. The hardware checks the upper half of the last descriptor word, where the residency index was kept. The compiler also dropped a 32-bit store that was read back through a 64-bit pointer. The fixed code passes `fl12_0_exec` on v9 hardware with 50 of 50 cases. It passes on v6 and v7 too, since `0008`: stores to sparse BC images used to drop 3/4 of the rows, because the storage descriptor kept the extent in blocks.

## 12_1: interlock (patch 0177)

`begin_invocation_interlock` only stopped the compiler from moving instructions across it. Nothing waited at run time.

The clause that starts the critical section now depends on slot 6 (eldest depth) and slot 7 (eldest colour). A thread passes when every older fragment of the same pixel went through ATEST and BLEND. In a shader with an interlock, ATEST and BLEND also wait for slot 0, which all memory accesses use, so the stores land before the next fragment starts.

The wait covers samples that both fragments touch. Pixel interlock must also order two triangles that share a pixel but no sample, so `DRAW.primitive_barrier` is set for those shaders with MSAA. The CSF backend does the same.

### ROV through vkd3d-proton (`0020` to `0023`)

`fl12_1_exec` passed on both devices, but D3D12 applications got wrong ROV results. Its cases did not cover what vkd3d-proton does. There were two groups of causes:

- **Order and layers.** In a short shader the first load of the critical section could move in front of the wait for older fragments (`0020`). vkd3d-proton also opens a pass without render targets with the largest framebuffer and all layers, and a draw that does not write `gl_Layer` ran once per layer, so its stores added up (`0021`). A geometry shader that writes `gl_Layer` drew into every layer (`0022`).
- **Bindless stores.** vkd3d-proton writes ROV textures through bindless storage images. These stores did not count as a side effect, so without a color target the draw ran without its fragment shader and the texture stayed zero (`0023`).

On a Mali-G52 (v7) the short ROV cases (`rov.straight`) fail without `0020`, the layered cases without a geometry shader fail without `0021`, and the bindless stores fail without `0023`. In D3D12 `0020` and `0021` alone left all 844 failures; with `0020` to `0031` there are none. The bindless stores (`0023`) are the most likely rest, but no D3D12 run shows that patch by patch.

## 12_1: conservative rasterization (patch 0178)

Each triangle is replaced by the convex hull of a pixel-sized box centred on each vertex. A pixel centre lies in that hull exactly when the pixel's square touches the triangle. The hull has nine vertices and is drawn as seven triangles.

- Vertices are taken on the 1/256 pixel grid, and the sign of the area comes from an exact 64-bit product.
- The box is 2/256 pixel larger than a pixel on each side. That covers the fill rule and rounding, and it is the advertised `primitiveOverestimationSize`.
- Smooth varyings and depth are extrapolated along the triangle's plane. Flat varyings take the provoking vertex's value.
- The draw is rasterized single-sampled, so a touched pixel is shaded once with full coverage.
- `gl_PrimitiveID` is passed as a flat varying (`0009`). It used to be the hardware count divided by the triangles drawn per input triangle, which was wrong for indexed indirect and tessellated draws.
- An application geometry shader has its output triangles grown at compile time.

Known limits:

- Transform feedback wins: a draw that captures is not rasterized conservatively.
- For a triangle that reaches behind the eye, the grown edges meet at three corners. Pixels more than half a pixel away can be covered beyond acute corners.
- With an application geometry shader, pipeline statistics count the added triangles.
- Each input triangle runs a compute shader of about 1,600 to 2,300 instruction pairs, part of it nine times, with register spilling. It is correct first, not fast.

## Results so far

Firebase Test Lab, 2026-12-23, one run per device. Logs: `worklogs/g615-dxvk/device-runs/2026-12-23-ftl-fl12-run3/`.

| Device | GPU | `fl12_0_exec` | `fl12_1_exec` |
|---|---|---|---|
| Galaxy S9 | Mali-G72, v6 | 50/50 | 46/46 |
| Moto G20 | Mali-G52 r1, v7 | 50/50 | 46/46 |

This run was before `0020` to `0023` and did not see the ROV faults. For the results with the repairs see `worklogs/g615-dxvk/device-runs/2026-12-24-driver-27-repairs/results.md`.

Not covered: a draw without geometry emulation whose fragment shader reads `gl_PrimitiveID`. Tessellated draws without geometry emulation count triangles there, not patches.

A float32 model of the hull was also compared with exact coverage for 5,519 triangles. No pixel was missed, drawn twice, or drawn too far away.

## Tests

`tests/vkd3d/fl12/fl12_1_exec.c` covers both 12_1 pieces. The new `conservative.attributes.vs` and `conservative.attributes.gs` cases check varyings, depth and `gl_PrimitiveID` on the added pixels.

## Turning it off

Both are on by default on v6 and v7 in the Mesa 27 driver. `PANVK_SPARSE_SHADOW=0` turns off 12_0, and with it 12_1. `PANVK_FL12_1=0` turns off only 12_1; the old name `PANVK_BIFROST_FL12_1` still works. With `git-f8db14390b` that is the way to avoid the wrong ROV results; it was not tried on a device. If the kernel refuses the sparse arena, the driver starts without 12_0.

Turning 12_1 on used to grow the triangles of the driver's own passthrough geometry shaders (viewport index from the vertex shader, for example), because they are compiled without pipeline state. `0004` fixes that: only a pipeline that asks for conservative rasterization gets grown triangles.
