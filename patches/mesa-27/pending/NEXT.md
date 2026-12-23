# Open work of 2026-12-23: 0014, 0015, vkd3d-proton readback

0014 and 0015 are in the driver tree `work/mesa-27`, but not in the series: the apply command in `../README.md` takes every
`00[01][0-9]-*.patch` one level up. Move them there after the G615 has passed, and add them to that README and
`PANVK_CSF_DRAW_AREA` to `docs/ENVIRONMENT-VARIABLES.md`. The other files in this folder (`02` to `05`) are older and not
part of this.

| File | Fixes | State |
|---|---|---|
| `0014-*.patch` | v10 and later: the same as 0012, a pass without attachments covers only the scissor boxes of its draws. On the G615 (v11) such a pass takes 2.7 s. Off with `PANVK_CSF_DRAW_AREA=0`. | Built into `drv-all-0014.so`, not run on v10 or later. Needs 0012. Unproven: the hardware accepts a RUN_FRAGMENT box that is smaller than the one in the framebuffer descriptor. |
| `0015-*.patch` | v6 to v14: a draw with an empty scissor, or with a scissor beside the viewport, draws nothing instead of one pixel, row or column. | Not compiled, not in `drv-all-0014.so`. One build after the G615 result of 0014. |
| `vkd3d-proton/vkd3d-coherent-readback.patch` | Stale CPU cache in readback buffers that stay mapped. Shown on the G57 in one `12_0 stale` run. Likely, not proven, also why `typed_uav_load` (fl12-3d 12_0) and now and then the first `voxels` check (12_1) fail on the G615. | Not compiled. Applies to vkd3d-proton `22307558`. Not checked with 3.2, there was no source. Not built into PanPlay. |

The vkd3d-proton patch is not for Mesa. PanPlay builds vkd3d-proton with `apps/panvk-launcher/scripts/build-dxvk.sh`,
which applies no vkd3d-proton patches yet: it needs a `checkout -- .` and an `apply` line and a new `VKD3D_VERSION` in
`components.env`. The driver stays as it is: a coherent cached memory type would also move DXVK staging memory, and
`PANVK_KBASE_COHERENT_POOLS=1` was 12 % slower in D3D11 on the X6 Pro.

Done on 2026-12-23: 0011 and 0012 passed on the G57 and are in the series. The draft 0013 (reload depth and stencil with
`EARLY_ZS_ALWAYS` after a barrier, v9) is deleted: with 0011 all three `depth.input_attachment*` cases pass without
`PANVK_ZS_PRELOAD_ALWAYS`, also the reads after a barrier that 0013 was for. Before 0011 that variable did not help.

Size of a pass without attachments, from the code. vkd3d-proton and DXVK 3.2.1 take the maximum framebuffer and layers:

| GPU | Area | Tile | Tiles in 256 layers | Measured before |
|---|---|---|---|---|
| G57 (v9) | 16384x16384 | 16x16 | 268 million | 490 ms, 1.8 ns per tile |
| G615 (v11) | 65536x65536 | 32x32 | 1074 million | 2686 ms, 2.5 ns per tile |

The time does not depend on what is drawn. The G57 confirms the cause: 7.8 ms with 0012, 491.2 ms without. 0012 and 0014 leave
256 small jobs.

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
no cut, so D3D11 and D3D12 passes that only write UAVs are slow there too. 0012, 0014 and
0015 are not ported to it. The code there has the same functions, but the patches do not apply.

## Build

Ask before the start. Other sessions build with the same lock, and the SSD must stay cool.

    setsid -f bash /home/abhaybyte/repos/panvk/work/fl12/driver/build-0014.sh

`work/` is not in git. The script regenerates `tests/vkd3d/fl12/fl12_spv.h`, builds Mesa, strips the driver, builds the
tests for Android, checks that 0001 to 0012, 0014 and 0015 give exactly the tree and runs the new cases (`depth`,
`host.persistent_readback`, `no_attachments`) on lavapipe and RADV. The log is `build-0014.log` beside it. `gate-0012.py` waits for 2 minutes below 62 C, stops the job at 70 C and ends it above 75 C.
Only the series check: `bash build-0014.sh series`.

Results of the PC tests on 2026-12-23, all cases of both tests: RADV 59 pass, 1 skip and 46 pass. lavapipe 26.3.2: `fl12_1_exec`
21 pass, 19 skip; `fl12_0_exec` 47 pass, 6 skip, 7 fail (`part.res_plain_fetch` crashes, 2 `rebind.render_target_*`, 4
`bc.BC4_*` and `bc.BC5_*`). These 7 are known lavapipe results: the test source from before 0011 to 0015 gives the same ones.
The `no_attachments` cases that were added for 0015 pass on both.

Results: `work/fl12/driver/drv-all-0014.so`, `work/fl12/tests/fl12_0_exec-0014` and `fl12_1_exec-0014`. The next build, with 0015, needs new names.

## Device plan and how to read the results

Driver `drv-all-0014.so`, tests `fl12_0_exec-0014` and `fl12_1_exec-0014`.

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
   Expected and no reason to stop: `no_attachments.empty_scissor` fails with 1 run instead of 0. That is 0015, not 0014.
   For any other failure stop, no fl12-3d. Run the failed case again with `PANVK_CSF_DRAW_AREA=0`. Passes = 0014 is the cause. Fails too =
   something else, compare with the 0010 driver.
2. `fl12_0_exec no_attachments` with `PANVK_CSF_DRAW_AREA=0`: the same result. It checks the old path.
3. fl12-3d 12_1, no variable, then `PANVK_CSF_DRAW_AREA=0`. Voxelize and the ROV check: some milliseconds, then near
   2.7 s = 0014 works. 2.7 s both times = 0014 has no effect. `voxels` can also fail from the stale readback, so a failure
   counts against 0014 only if it goes away with the variable in several runs.
4. `host.persistent_readback`, no variable. Expected: PASS, and one INFO line for the cached type without HOST_COHERENT.
   "stale data seen" there is allowed by Vulkan. "not seen" does not prove that the type is safe. FAIL = driver bug: a
   HOST_COHERENT type is stale, or data is wrong after vkInvalidate.
5. `fl12-3d 12_0 stale`, then `remap`, see below. Needs no new driver.
6. After the vkd3d-proton fix, no variable: fl12-3d 12_0 and 12_1 pass. That, not 4, checks the fix.
7. With the 0015 build, here and on the G57: `no_attachments.empty_scissor` passes, and nothing else changes.

### G57 (v9), done on 2026-12-23 with `drv-all-0014.so`

- `fl12_0_exec` 59 of 60: only `no_attachments.empty_scissor` fails, with and without `PANVK_JM_DRAW_AREA=0`. `fl12_1_exec`
  46 of 46, vkd3drov 1599 and vkd3dtiled 19049 checks pass.
- fl12-3d 12_1 passes: voxelize 7.8 ms, 17.5 fps; with `PANVK_JM_DRAW_AREA=0` 491.2 ms and 2.3 fps.
- fl12-3d 12_0 fails: `typed_uav_load` has 16 and 32 wrong texels in 2 of 6 checks. It also failed with the 0010 driver
  (96 in 1 check), so it is not from 0011 to 0014.
- `host.persistent_readback`: PASS. The cached type without HOST_COHERENT showed stale data in 63 of 64 rounds, and the data
  was right after vkInvalidate. So v9 has these stale reads too.

### Stale readback in fl12-3d (G615 and G57)

`PANVK_DEBUG=no_wb_mmap` (0010 driver): both scenes stop at start with `E_OUTOFMEMORY`, so it says nothing about the cause.
vkd3d-proton's suballocation (heaps below 2 MiB) has no fallback if no memory type is `HOST_CACHED`. The patch fixes that
too. With an unpatched vkd3d-proton, `no_wb_mmap` cannot be used. `PANVK_KBASE_COHERENT_POOLS=1` has not run. In the same run without a variable
12_0 failed again and 12_1 passed.

G57 with the 0014 driver, in turn: `typed_uav_load` failed in 2 of 3 plain runs (2 of 15 checks) and in none of 3 `remap`
runs (15 checks). That can still be luck, about 1 in 9. The first `stale` could not decide it either: most old words were
right 20 ms later without a Map(), which fits a late GPU write and also a cache line that the CPU dropped. In one run 16 of
144 words, one cache line, only became right after the Map(), which points to the cache.

The new `stale` decides it: `work/dx12-official/out-stale/fl12-3d-stale2-{arm64ec,x86_64}.exe`, run `12_0 stale` on the
G615, where it fails in every run. Per wrong word it prints `cache` (still old in a second read, right in the Map() straight
after it), `late` (changed in the 100 ms after the Map()) or `undecided`:

- `cache` above 0 and `late` 0: the stale CPU cache is the cause, so the vkd3d-proton patch is the fix.
- `late` above 0: a GPU write lands after the fence, a driver bug.
- `typed_uav_load` fails without `stale` lines: neither.

G57, one run with the 0014 driver: `words=80 cache=64 undecided=16 late=0 map_us=86`. The 64 words are four whole 64-byte
cache lines. They were still 0 in the second read, right after a Map() of 86 us, and did not change in the 100 ms after it.
So on v9 the stale CPU cache is the cause in that run. The failed check was the first `tiles`; it reads the same buffer as
`typed_uav_load`, which passed. The G615 has not run it yet.
