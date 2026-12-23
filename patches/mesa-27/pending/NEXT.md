# Open work of 2026-12-23: 0014, 0015, vkd3d-proton readback

0014 and 0015 are in the driver tree `work/mesa-27`, but not in the series: the apply command in `../README.md` takes every
`00[01][0-9]-*.patch` one level up. Move them there after the G615 has passed, and add them to that README and
`PANVK_CSF_DRAW_AREA` to `docs/ENVIRONMENT-VARIABLES.md`. The other files in this folder (`02` to `05`) are older and not
part of this.

| File | Fixes | State |
|---|---|---|
| `0014-*.patch` | v10 and later: the same as 0012, a pass without attachments covers only the scissor boxes of its draws. On the G615 (v11) such a pass takes 2.7 s. Off with `PANVK_CSF_DRAW_AREA=0`. | Built into `drv-all-0014.so` and `drv-all-0015.so`, not run on v10 or later. Needs 0012. Unproven: the hardware accepts a RUN_FRAGMENT box that is smaller than the one in the framebuffer descriptor. |
| `0015-*.patch` | v6 to v14: a draw with an empty scissor, or with a scissor beside the viewport, draws nothing instead of one pixel, row or column. On v10 and later, a pass without attachments in which no scissor reaches the area runs one pixel instead of the whole area. | Built into `drv-all-0015.so`, not run on a phone. |
| `vkd3d-proton/vkd3d-coherent-readback.patch` | Stale CPU cache in readback buffers that stay mapped. Likely, not proven, why the checks of fl12-3d 12_0 fail on the G615 and the G57, and now and then the first `voxels` check (12_1) on the G615. | Compiled for arm64ec, not run: `/var/tmp/panvk/vkd3d-readback/arm64ec/`, `d3d12core.dll` sha256 `146e7655`; `build.sh` beside it. `d3d12.dll` is the same file as in PanPlay (`f608f472`). Applies to vkd3d-proton `22307558`. Not needed for 3.2, see below. Not built into PanPlay. |

D3D12 allows what the scene does: every CPU-accessible heap, READBACK too, may stay mapped without Unmap() (Microsoft's page of
`ID3D12Resource::Map`). The page also says that Map() invalidates the CPU cache when necessary, but it does not ask for a
new Map() after a fence. So a stale line is a fault of vkd3d-proton with a memory type that is not coherent, not of the scene.

vkd3d-proton 3.2 (`16ff748b`, 2026-12-04) does not need the patch. Read in the code, not run on a phone:

- READBACK and custom WRITE_BACK heaps ask for `HOST_VISIBLE | HOST_CACHED | HOST_COHERENT`. Committed buffers, heaps with
  placed buffers and suballocations below 2 MiB all take their flags from there. If no type has all three flags, each of
  them falls back to `HOST_VISIBLE | HOST_COHERENT`, the suballocation too.
- On kbase the driver has the same types on v9 and v11: 0 = device-local only, 1 = coherent and uncached, 2 = cached and not
  coherent. So 3.2 always takes type 1 here, as `22307558` with the patch does, and readbacks cost the same. Type 2 is never
  taken. `E_OUTOFMEMORY` is left only for a real failure of the allocation from type 1, which has no other type to go to.
- 3.2 has no vkInvalidateMappedMemoryRanges or vkFlushMappedMemoryRanges left in Map(), Unmap() and the subresource copies.
  It relies on coherent memory everywhere.
- 3.2 logs an error at start, "Device does not support cached coherent memory types". That is expected on kbase.
- Better than the patch only on other GPUs: if a cached coherent type exists but is full, suballocations go to the uncached one.

The vkd3d-proton patch is not for Mesa. PanPlay builds vkd3d-proton with `apps/panvk-launcher/scripts/build-dxvk.sh`,
which applies no vkd3d-proton patches yet: it needs a `checkout -- .` and an `apply` line and a new `VKD3D_VERSION` in
`components.env`. With 3.2 none of that is needed for this fault.

A cached and coherent memory type in the driver, for fast readbacks, is an estimate only. It looks possible on CSF where
kbase reports ACE-Lite or ACE and keeps `BASE_MEM_COHERENT_SYSTEM`. The driver would have to test that with one allocation
at start, because it cannot take back a memory type later. Placed after type 1, it leaves UPLOAD heaps where they are, but
DXVK memory that asks for `HOST_CACHED` may move to it. `PANVK_KBASE_COHERENT_POOLS=1` was 12 % slower in D3D11 on the
X6 Pro, but it also moves command and descriptor pools, so it does not tell the cost of the type alone. On v9 the switch is
off (CSF only), and whether the G57 kernel can do it is not known. Measure `copy_us` first: if type 1 is fast enough, leave
the driver as it is.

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

    setsid -f bash /home/abhaybyte/repos/panvk/work/fl12/driver/build-0015.sh

`work/` is not in git. The script regenerates `tests/vkd3d/fl12/fl12_spv.h`, builds Mesa, strips the driver, builds the
tests for Android, checks that 0001 to 0012, 0014 and 0015 give exactly the tree and runs the new cases (`depth`,
`host.persistent_readback`, `no_attachments`) on lavapipe and RADV. The log is `build-0015.log` beside it.
`gate-0012.py` waits for 2 minutes below 62 C, pauses the job at 66 C, queues it again after a pause of 5 minutes and ends
it above 75 C. Only the series check: `bash build-0015.sh series`. The script ends with 1 because of the lavapipe failures below.

Results of the PC tests, the same for the 0014 and the 0015 build, all cases of both tests: RADV 59 pass, 1 skip and 46 pass. lavapipe 26.3.2: `fl12_1_exec`
21 pass, 19 skip; `fl12_0_exec` 47 pass, 6 skip, 7 fail (`part.res_plain_fetch` crashes, 2 `rebind.render_target_*`, 4
`bc.BC4_*` and `bc.BC5_*`). These 7 are known lavapipe results: the test source from before 0011 to 0015 gives the same ones.
The `no_attachments` cases that were added for 0015 pass on both.

Results: `work/fl12/driver/drv-all-0015.so` (sha256 `85a9d4f4`), `work/fl12/tests/fl12_0_exec-0015` (`04ec6e75`) and
`fl12_1_exec-0015` (`17b6d3d6`). The 0014 files are beside them. The next build needs new names.

## Device plan and how to read the results

Driver `drv-all-0015.so`, tests `fl12_0_exec-0015` and `fl12_1_exec-0015`.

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
   After any failure stop, no fl12-3d. Run the failed case with `drv-all-0014.so`: passes there = 0015 is the cause (for
   `no_attachments.empty_scissor` 0014 always fails, so that one is 0015). Fails too = run it with `PANVK_CSF_DRAW_AREA=0`.
   Passes = 0014 is the cause. Fails too = something else, compare with the 0010 driver.
2. `fl12_0_exec no_attachments` with `PANVK_CSF_DRAW_AREA=0`: the same result. It checks the old path. Only
   `empty_scissor` may fail, with "draw 9": without the cut, the pixel 65535,65535 is inside of the area.
3. fl12-3d 12_1, no variable, then `PANVK_CSF_DRAW_AREA=0`. Voxelize and the ROV check: some milliseconds, then near
   2.7 s = 0014 works. 2.7 s both times = 0014 has no effect. `voxels` can also fail from the stale readback, so a failure
   counts against 0014 only if it goes away with the variable in several runs.
4. `host.persistent_readback`, no variable. Expected: PASS, and one INFO line for the cached type without HOST_COHERENT.
   "stale data seen" there is allowed by Vulkan. "not seen" does not prove that the type is safe. FAIL = driver bug: a
   HOST_COHERENT type is stale, or data is wrong after vkInvalidate.
5. `fl12-3d 12_0 stale`, then `remap`, see below. Needs no new driver.
6. After the vkd3d-proton fix, no variable: fl12-3d 12_0 and 12_1 pass. That, not 4, checks the fix.
7. On the G57 with the 0015 build: `no_attachments.empty_scissor` passes, and nothing else changes.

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

The second `stale` (`fl12-3d-stale2-*`, sha256 `2fb19140`) did not decide it either. G57, one run with the 0014 driver:
`words=80 cache=64 undecided=16 late=0`. The 64 words, four whole cache lines, were old in two reads and correct after a
Map() straight after them. But a GPU write that lands between the second read and the Map() looks the same. The G57 results
so far exclude neither cause.

The third `stale` closes that gap: `work/dx12-official/out-stale/fl12-3d-stale3-{arm64ec,x86_64}.exe`. It waits 100 ms
without any access between the first two reads. It passes on RADV, which has no wrong words, and has not run on a
phone yet. Per wrong word it prints:

- `cache`: still old after 100 ms through the old pointer, correct right after a new Map(). A stale CPU cache line, so the
  vkd3d-proton patch is the fix.
- `late`: changed in the 100 ms after the Map(). A GPU write lands after the fence, a driver bug.
- `undecided`: correct after the first 100 ms without a Map(): a late write, or the CPU dropped the old line in that time.
- A check fails without `stale` lines: neither.

Cost of the vkd3d-proton patch: `12_0 remap` prints `copy_us`, the time in which the CPU copies the 512 KiB readback buffer
after the Map(). Compare it with the old and the patched DLL. RADV: mostly 24 to 104 us.
