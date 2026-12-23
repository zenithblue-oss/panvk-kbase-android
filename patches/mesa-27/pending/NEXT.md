# Open work of 2026-12-23: 0011, 0012, 0013 draft, 0014, vkd3d-proton readback

None of the patches here is compiled or has run on a device. That is why 0011, 0012 and 0014 are in `pending/`: the
apply command in `../README.md` takes every `00[01][0-9]-*.patch` one level up. Move them there after the device plan passes, and add
them to that README, and `PANVK_JM_DRAW_AREA` (the row is there, not committed) and `PANVK_CSF_DRAW_AREA` to
`docs/ENVIRONMENT-VARIABLES.md`.
The other files in this folder (`02` to `05`) are older and not part of this.

| File | Fixes | State |
|---|---|---|
| `0011-*.patch` | v9: a fragment shader that reads the tile depth or stencil gets a late depth update. Without it the reads return wrong values (`depth.input_attachment*` on the G57). | In the tree `work/mesa-27`. The cause is shown in the code only. |
| `0012-*.patch` | v6, v7, v9: a pass without attachments covers only the scissor boxes of its draws, not 16384x16384. The voxelize pass of fl12-3d 12_1 takes 490 ms on the G57. Off with `PANVK_JM_DRAW_AREA=0`. | In the tree. That the pass size is the cause is likely, not proven. |
| `0013-draft-zs-preload-v9.diff` | v9: passes with such reads reload depth and stencil with `EARLY_ZS_ALWAYS` after a barrier. | Draft, not in the tree. Made before 0012, both change the same place in `panvk_cmd_draw.h`. Only needed if step 8 of the plan says so. |
| `0014-*.patch` | v10 and later: the same as 0012. On the G615 (v11) such a pass takes 2.7 s. Off with `PANVK_CSF_DRAW_AREA=0`. | In the tree. Needs 0012. Unproven: the hardware accepts a RUN_FRAGMENT box that is smaller than the one in the framebuffer descriptor. |
| `vkd3d-proton/vkd3d-coherent-readback.patch` | Stale CPU cache in readback buffers that stay mapped. Likely, not proven, why `typed_uav_load` (fl12-3d 12_0) and now and then the first `voxels` check (12_1) fail on the G615. | Not compiled. Applies to vkd3d-proton `22307558`. Not checked with 3.2, there was no source. Not built into PanPlay. |

The vkd3d-proton patch is not for Mesa. PanPlay builds vkd3d-proton with `apps/panvk-launcher/scripts/build-dxvk.sh`,
which applies no vkd3d-proton patches yet: it needs a `checkout -- .` and an `apply` line and a new `VKD3D_VERSION` in
`components.env`. The driver stays as it is: a coherent cached memory type would also move DXVK staging memory, and
`PANVK_KBASE_COHERENT_POOLS=1` was 12 % slower in D3D11 on the X6 Pro.

Size of a pass without attachments, from the code. vkd3d-proton and DXVK 3.2.1 take the maximum framebuffer and layers:

| GPU | Area | Tile | Tiles in 256 layers | Measured |
|---|---|---|---|---|
| G57 (v9) | 16384x16384 | 16x16 | 268 million | 490 ms, 1.8 ns per tile |
| G615 (v11) | 65536x65536 | 32x32 | 1074 million | 2686 ms, 2.5 ns per tile |

The time does not depend on what is drawn, which fits. 0012 and 0014 leave 256 small jobs.

Possible next step, not written: skip the layers that no draw can reach. Without multiview, only a shader that writes the
layer (`VARYING_BIT_LAYER` in the outputs of the last vertex stage) or a meta draw reaches a layer above 0. It takes:

- a flag per pass, set in the same places as the draw area and merged from secondary command buffers in the same way;
- if the flag is not set and the view mask is 0, only layer 0 in the loop of `issue_fragment_jobs()` (v10 and later) and
  in the fragment job loop of `jm/panvk_vX_cmd_buffer.c`; on v6 and v7 also in the loop that emits each draw per layer;
- on v10 and later, a check that the tiler heap is still released for all tiler descriptors.

The descriptors for 256 layers are written before the draws are known, so that cost stays. Measure first whether the 256
small jobs matter.

A fix in vkd3d-proton instead (area from the scissors) would have to end and begin the pass again when a later draw is
larger, and DXVK would need its own. So the driver is the better place. The 26.3 tree (`work/mesa`) has the same limits and
no cut, so D3D11 and D3D12 passes that only write UAVs are slow there too. 0012 and 0014 are not ported to it.

## Build

Ask before the start. Other sessions build with the same lock, and the SSD must stay cool.

    setsid -f bash /home/abhaybyte/repos/panvk/work/fl12/driver/build-0014.sh

`work/` is not in git. The script regenerates `tests/vkd3d/fl12/fl12_spv.h`, builds Mesa, strips the driver, builds the
tests for Android, checks that 0001 to 0012 and 0014 give exactly the tree and runs the new cases (`depth`,
`host.persistent_readback`, `no_attachments`) on lavapipe and RADV. The log is `build-0014.log` beside it. `gate-0012.py` waits for 2 minutes below 62 C, stops the job at 70 C and ends it above 75 C.
Only the series check: `bash build-0014.sh series`.

`fl12_spv.h` in git is older than `fl12.glsl`. Without the script, run `sh build_spv.sh` in `tests/vkd3d/fl12` first,
otherwise the three `depth.input_attachment*` checks fail everywhere. `no_attachments` needs no new shader.

Results: `work/fl12/driver/drv-all-0014.so`, `work/fl12/tests/fl12_0_exec-0014` and `fl12_1_exec-0014`.

## Device plan and how to read the results

Known from the G57 with the 0010 driver and `PANVK_ZS_PRELOAD_ALWAYS=1`: all three `depth.input_attachment*` cases still
fail, so 0013 alone is not enough. `.read_only` reads 0/64 and stencil 0 in 4096 pixels.

Driver `drv-all-0014.so`, tests `fl12_0_exec-0014` and `fl12_1_exec-0014`. Run the G615 first: 0014 has the larger risk.

### G615 (v11)

1. Direct tests before any D3D12 program, no variable: `fl12_0_exec no_attachments`, then all of fl12_0_exec, then
   fl12_1_exec. The 0010 driver passed 55 of 55 and 46 of 46; fl12_0_exec now has more checks.
   A fault of the smaller box would show in passes without attachments (`no_attachments.*`, `rov.*.nocolor.*`,
   `*attributes.*`) as one of these:
   - a GPU fault: `vkWaitForFences returned -4` (device lost), and a fault line in logcat or the kernel log, for example
     `TILE_RANGE_FAULT` or `DATA_INVALID_FAULT`;
   - a hang: `returned 2` (timeout) after 20 s. After a fault or a hang fl12_1_exec reports the rest as "not run";
   - lost work: "the shader ran N times" with N too small, or a wrong occlusion count. More than wanted would mean that
     tiles ran twice.
   Then stop, no fl12-3d. Run the failed case again with `PANVK_CSF_DRAW_AREA=0`. Passes = 0014 is the cause. Fails too =
   something else, compare with the 0010 driver.
2. `fl12_0_exec no_attachments` with `PANVK_CSF_DRAW_AREA=0`: must pass. It checks the test itself and the old path.
3. fl12-3d 12_1, no variable, then `PANVK_CSF_DRAW_AREA=0`. Voxelize and the ROV check: some milliseconds, then near
   2.7 s = 0014 works. 2.7 s both times = 0014 has no effect. `voxels` can also fail from the stale readback, so a failure
   counts against 0014 only if it goes away with the variable in several runs.
4. `host.persistent_readback`, here and on the G57, no variable. Expected: PASS, and one INFO line for the cached type
   without HOST_COHERENT. "stale data seen" there is allowed by Vulkan and confirms the cause; on the G57 it means v9 has
   the same problem and passed fl12-3d by luck. "not seen" does not prove that the type is safe. FAIL = driver bug: a
   HOST_COHERENT type is stale, or data is wrong after vkInvalidate.
5. `fl12-3d 12_0 stale`, then `remap`, see below. Needs no new driver.
6. After the vkd3d-proton fix, no variable: fl12-3d 12_0 and 12_1 pass. That, not 4, checks the fix.

### G57 (v9)

7. fl12_0_exec, no variable. `no_attachments.*` must pass, and also with `PANVK_JM_DRAW_AREA=0`; a failure only without
   the variable is 0012. `depth.input_attachment*`: all pass = 0011 is enough, drop 0013. Only `.read_only` passes, or
   values are wrong after the barrier (batch 2) = go on with 8. The INFO lines name the draw that wrote each wrong pixel.
8. Only if 7 says so: the same with `PANVK_ZS_PRELOAD_ALWAYS=1` (already in the driver, for all passes). All pass here but
   not in 7 = 0013 is needed. Fails here too = cause not found, 0013 stays a draft.
9. fl12-3d 12_1, no variable, then `PANVK_JM_DRAW_AREA=0`. Voxelize near 0-10 ms, then near 490 ms, and `voxels` PASS both
   times = 0012 works and the pass size was the cause. 490 ms both times = 0012 has no effect. `voxels` FAIL only without
   the variable = 0012 cuts too much.
10. Other regressions of 0012: fl12_1_exec `rov.*.nocolor.*`, `*attributes.*` and vkd3drov. In the first two the scissor
    equals the render area, so they only find a wrong union or offset. A failure that goes away with
    `PANVK_JM_DRAW_AREA=0` is 0012. vkd3dtiled always has attachments: it cannot show 0012, but its depth test can show
    0011 or 0010.

### Stale readback on the G615

`PANVK_DEBUG=no_wb_mmap` (0010 driver): both scenes stop at start with `E_OUTOFMEMORY`, so it says nothing about the cause.
vkd3d-proton's suballocation (heaps below 2 MiB) has no fallback if no memory type is `HOST_CACHED`. The patch fixes that
too. With an unpatched vkd3d-proton, `no_wb_mmap` cannot be used. `PANVK_KBASE_COHERENT_POOLS=1` has not run. In the same run without a variable
12_0 failed again and 12_1 passed.

Do this instead. The exes are `work/dx12-official/out-stale/fl12-3d-stale-{arm64ec,x86_64}.exe` (arm64ec:
sha256 `3de9bb0c`). On RADV 12_0 passes without an argument, with `stale` and with `remap`. The arm64ec one has not run yet:

- `fl12-3d 12_0 stale`: `typed_uav_load` fails, its wrong texels are in the printed `stale byte=` lines (texel = byte / 4) and
  `changed_without_map=0`: the stale CPU cache is proven. It fails without such lines: the cache is not the cause.
  `changed_without_map` near the number of words: more likely a GPU write that lands after the fence, a driver bug.
- `fl12-3d 12_0 remap`: must pass if the cache is the only cause. Then the same for 12_1, several times, because it comes
  and goes there.
