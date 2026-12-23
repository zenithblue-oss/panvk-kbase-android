# Open work of 2026-12-23: 0011, 0012, 0013 draft, vkd3d-proton readback

Nothing here is compiled or has run on a device. That is why 0011 and 0012 are in `pending/`: the apply command in
`../README.md` takes every `00[01][0-9]-*.patch` one level up. Move them there after the device plan passes, and add
them to that README and `PANVK_JM_DRAW_AREA` to `docs/ENVIRONMENT-VARIABLES.md` (the row is there, not committed).
The other files in this folder (`02` to `05`) are older and not part of this.

| File | Fixes | State |
|---|---|---|
| `0011-*.patch` | v9: a fragment shader that reads the tile depth or stencil gets a late depth update. Without it the reads return wrong values (`depth.input_attachment*` on the G57). | In the tree `work/mesa-27`. The cause is shown in the code only. |
| `0012-*.patch` | v6, v7, v9: a pass without attachments covers only the scissor boxes of its draws, not 16384x16384. The voxelize pass of fl12-3d 12_1 takes 490 ms on the G57. Off with `PANVK_JM_DRAW_AREA=0`. | In the tree. That the pass size is the cause is likely, not proven. |
| `0013-draft-zs-preload-v9.diff` | v9: passes with such reads reload depth and stencil with `EARLY_ZS_ALWAYS` after a barrier. | Draft, not in the tree. Made before 0012, both change the same place in `panvk_cmd_draw.h`. Only needed if step 2 of the plan says so. |
| `vkd3d-proton/vkd3d-coherent-readback.patch` | Stale CPU cache in readback buffers that stay mapped. Likely, not proven, why `typed_uav_load` (fl12-3d 12_0) and now and then the first `voxels` check (12_1) fail on the G615. | Not compiled. Applies to vkd3d-proton `22307558`. Not checked with 3.2, there was no source. Not built into PanPlay. |

The vkd3d-proton patch is not for Mesa. PanPlay builds vkd3d-proton with `apps/panvk-launcher/scripts/build-dxvk.sh`,
which applies no vkd3d-proton patches yet: it needs a `checkout -- .` and an `apply` line and a new `VKD3D_VERSION` in
`components.env`. The driver stays as it is: a coherent cached memory type would also move DXVK staging memory, and
`PANVK_KBASE_COHERENT_POOLS=1` was 12 % slower in D3D11 on the X6 Pro.

## Build

Ask before the start. Other sessions build with the same lock, and the SSD must stay cool.

    setsid -f bash /home/abhaybyte/repos/panvk/work/fl12/driver/build-0012.sh

`work/` is not in git. The script regenerates `tests/vkd3d/fl12/fl12_spv.h`, builds Mesa, strips the driver, builds the
tests for Android, checks that 0001 to 0012 give exactly the tree and runs the new cases on lavapipe and RADV. The log is
`build-0012.log` beside it. `gate-0012.py` waits for 2 minutes below 62 C, stops the job at 70 C and ends it above 75 C.
Only the series check: `bash build-0012.sh series`.

`fl12_spv.h` in git is older than `fl12.glsl`. Without the script, run `sh build_spv.sh` in `tests/vkd3d/fl12` first,
otherwise the three `depth.input_attachment*` checks fail everywhere.

Results: `work/fl12/driver/drv-all-0012.so`, `work/fl12/tests/fl12_0_exec-0012` and `fl12_1_exec-0012`.

## Device plan and how to read the results

Known from the G57 with the 0010 driver and `PANVK_ZS_PRELOAD_ALWAYS=1`: all three `depth.input_attachment*` cases still
fail, so 0013 alone is not enough. `.read_only` reads 0/64 and stencil 0 in 4096 pixels.

### G57 (v9)

1. fl12_0_exec, no variable. depth.input_attachment*: all pass = 0011 is enough, drop 0013. Only read_only passes, or
   values are wrong after the barrier (batch 2) = go on with 2. The INFO lines name the draw that wrote each wrong pixel.
2. The same with PANVK_ZS_PRELOAD_ALWAYS=1. All pass here but not in 1 = 0013 is needed. Fails here too = cause not
   found, 0013 stays a draft.
3. fl12-3d 12_1, no variable, then PANVK_JM_DRAW_AREA=0. Voxelize near 0-10 ms, then near 490 ms, and voxels PASS both
   times = 0012 works and the pass size was the cause. 490 ms both times = 0012 has no effect. voxels FAIL only without
   the variable = 0012 cuts too much.
4. Regressions of 0012 show only in passes without attachments: fl12_1_exec rov.*.nocolor.*, *attributes.* and
   vkd3drov. In the first two the scissor equals the render area, so they only find a wrong union or offset. vkd3drov
   and fl12-3d (rov, voxels) also have the huge render area. A failure that goes away with PANVK_JM_DRAW_AREA=0 is 0012.
   vkd3dtiled always has attachments: it cannot show 0012, but its depth test can show 0011 or 0010.

### G615 (v11)

Steps 5 and 6 need no build, the 0010 driver is enough.

5. fl12-3d 12_0 and 12_1 with PANVK_DEBUG=no_wb_mmap. typed_uav_load and the first voxels check pass = stale CPU cache of
   the readback buffer is the cause.
6. The same with PANVK_KBASE_COHERENT_POOLS=1, log line "coherent pools on". Pass = coherent cached memory is the fix.
7. host.persistent_readback in fl12_0_exec-0012 on the G615 and the G57, no variable. Expected: PASS, and one INFO line for
   the cached type without HOST_COHERENT. "stale data seen" there is allowed by Vulkan and confirms the cause; on the G57
   it means v9 has the same problem and passed fl12-3d by luck. "not seen" does not prove that the type is safe.
   FAIL = driver bug: a HOST_COHERENT type is stale, or data is wrong after vkInvalidate.
8. The same on the G615 with PANVK_KBASE_COHERENT_POOLS=1: "not seen" = the GPU really updates the CPU caches. With
   PANVK_DEBUG=no_wb_mmap on both: no INFO line, because there is no such type.
9. After the vkd3d-proton fix, no variable: fl12-3d 12_0 and 12_1 pass on the G615. That, not 7, checks the fix.

Result of step 5 (G615, 0010 driver): both scenes stop at start with `E_OUTOFMEMORY`, so it says nothing about the cause.
vkd3d-proton's suballocation (heaps below 2 MiB) has no fallback if no memory type is `HOST_CACHED`. The patch fixes that
too. With an unpatched vkd3d-proton, `no_wb_mmap` cannot be used. Step 6 has not run. In the same run without a variable
12_0 failed again and 12_1 passed.

Do this instead of steps 5 and 6. It needs a new `fl12-3d` exe (`FL12_SKIP_SHADERS=1`, a few seconds), not compiled yet:

- `fl12-3d 12_0 stale`: `typed_uav_load` fails, its wrong texels are in the printed `stale byte=` lines (texel = byte / 4) and
  `changed_without_map=0`: the stale CPU cache is proven. It fails without such lines: the cache is not the cause.
  `changed_without_map` near the number of words: more likely a GPU write that lands after the fence, a driver bug.
- `fl12-3d 12_0 remap`: must pass if the cache is the only cause. Then the same for 12_1, several times, because it comes
  and goes there.
