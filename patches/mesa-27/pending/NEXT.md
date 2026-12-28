# Open work: vkd3d-proton readback, draw area, empty scissor

0014 and 0015 passed on v11 and are in the series, see `../README.md`. This file keeps the reasons, the tests and what is open.
The other files in this folder (`02` to `05`) are older and not part of this.

| File | Fixes | State |
|---|---|---|
| `vkd3d-proton/vkd3d-coherent-readback.patch` | Stale CPU cache in readback buffers that stay mapped. Likely, not proven, why the checks of fl12-3d 12_0 fail on the G615 and the G57, and now and then the first `voxels` check (12_1) on the G615. | fl12-3d passes with it on the G615 (12_1 5 of 5, 12_0 3 of 3) and the G57, see below. PanPlay 1.4.0 has it: `apps/panvk-launcher/runtimes/vkd3d/coherent-readback.patch` is the copy that `build-dxvk.sh` applies, this one is the original. Arm64ec build: `/var/tmp/panvk/vkd3d-readback/arm64ec/`, `d3d12core.dll` sha256 `146e7655`; `build.sh` beside it. `d3d12.dll` is the same file as in PanPlay (`f608f472`). Applies to vkd3d-proton `22307558`. Not needed for 3.2, see below. |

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

The vkd3d-proton patch is not for Mesa. `apps/panvk-launcher/scripts/build-dxvk.sh` applies it to the ARM64EC build only. With
3.2 it is not needed for this fault.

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

CSF (`v10+`) is implemented in `../0080-panvk-csf-skip-unused-layers-without-attachments.patch` and `../0081-panvk-csf-skip-redundant-idvs-and-ir-frame-shaders.patch`; JM (`v6`/`v7`/`v9`) remains open.
Without multiview, only a shader that writes the
layer (`VARYING_BIT_LAYER` in the outputs of the last vertex stage) or a meta draw reaches a layer above 0. It takes:

- a flag per pass, set in the same places as the draw area and merged from secondary command buffers in the same way;
- if the flag is not set and the view mask is 0, only layer 0 in the loop of `issue_fragment_jobs()` (v10 and later) and
  in the fragment job loop of `jm/panvk_vX_cmd_buffer.c`; on v6 and v7 also in the loop that emits each draw per layer;
- on v10 and later, a check that the tiler heap is still released for all tiler descriptors.

The descriptors for 256 layers are written before the draws are known, so that cost stays. Measured on Mali-G610 MC4
(`v10`, CSF uAPI `1.18`, `PANVK_KBASE_TILER_IR=1`, 100 passes A-B-B-A): skipping the 255 empty `RUN_FRAGMENT` jobs saves
`~0.39 ms/pass` on `32768x32768x256` (`4.463 -> 4.072 ms`, `-8.8%`) and `~0.081 ms/pass` on `256x256x256` (`0.604 -> 0.523 ms`,
`-13.4%`; steady-state min `0.409 -> 0.323 ms`), while `fl12_1` `voxelize` (~30 ms) stays dominated by geometry/UAV work.
With `0081` (`RUN_IDVS` `32x -> 1x` and `td_count` reduced when `!bound_attachments && !view_mask`), `fl12_1` `voxelize` drops
from `32.631 -> 3.756 ms` (`-88.5%`, `8.69x`), lifting `fl12_1` from `19.78 -> 46.18 fps` (`+133.4%`, `gpu_ms` `50.10 -> 20.29 ms`,
peak RSS `664.0 -> 634.3 MiB`); without `TILER_IR`, `32768x32768x256` passes 100 consecutive passes (`1.918 ms/pass`, pass-13
tiler heap OOM eliminated; 10-pass A-B-B-A `42.029 -> 0.819 ms/pass`, `-98.1%`); with `TILER_IR=1`, `32768x32768x256` drops
`4.243 -> 0.324 ms/pass` (`-92.4%`) and `256x256x256` drops `0.512 -> 0.148 ms/pass` (`-71.0%`).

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

### G615 (v11), 2026-12-24 at 00:07 with `drv-all-0015.so`, old vkd3d-proton

One run each, no reset or hang. Log: `worklogs/g615-dxvk/device-runs/2026-12-23-panplay-fl12-3d/results.md`.

| Test | No variable | `PANVK_CSF_DRAW_AREA=0` |
|---|---|---|
| `fl12_0_exec` | 60 of 60 | 59 of 60, only draw 9 of `empty_scissor`, as expected |
| `fl12_1_exec` | 46 of 46 | not run |
| fl12-3d 12_1 | voxelize 2.25 ms, 97.5 fps, `rov` 272 of 65536 pixels wrong, `voxels` passes | voxelize 2621 ms, 1.0 fps, `rov` passes, `voxels` wrong in 1 of 6 |
| fl12-3d 12_0 | `typed_uav_load` wrong in 6 of 6 | not run |

**The `rov` failure.** From the code, 0014 and 0015 do not change the order inside a pass:

- The check has no attachments, so 0014 cuts its box, to 256x256. It is one pass with one draw of 96 instances. The pass is
  only split when the sample count changes, so all triangles are in one fragment job. The other layers have no triangles.
- The box is written once per context, before its jobs. The cut changes only these two registers. The barrier before the
  copy still waits for all fragment jobs, and the copy still waits for that barrier.
- The per-frame passes with rasterizer ordered views have a depth attachment, so 0014 does not touch them.
- `rov.*.nocolor.*` of `fl12_1_exec` checks the order without attachments, and all cases pass. This is weak evidence: the
  render area is as large as the scissor (128x128), so 0014 cuts nothing there.

An old CPU cache line explains the failure better. Just before, the check without ordering fills the same readback buffer, and
the CPU reads all of it. All 65536 pixels are wrong there, so every old line gives 16 wrong pixels: 272 = 17 lines. Without
0014 the next draw takes 2.6 s, in which the CPU drops these lines; with it, 6.4 ms. So `PANVK_CSF_DRAW_AREA=0` cannot
tell the two causes apart. This is not proven. With the patched DLL the check passed in 5 of 5 runs, see below.

To prove it in one run: `fl12-3d-stale3-arm64ec.exe 12_1 stale` (it must be in the APK). Look at the `FL12: stale words=` line
just before `check rov FAIL`:

- `cache` covers the wrong pixels: the readback is the cause.
- No such line: the GPU wrote wrong values, so the order or a barrier is wrong.
- `late`: a GPU write lands after the fence, a driver bug.

Without a new APK: `PANVK_KBASE_COHERENT_POOLS=1`, valid only if the log has "coherent pools on". Then the CPU does not see
old lines in cached memory of the driver, except in memory that is a dma-buf. If 12_0 then passes 6 of 6, old lines are the
cause there. If the checks still fail, that decides nothing, because the log does not say which kind the readback buffer is.

### G615 (v11), 2026-12-24 at 08:11 with PanPlay 1.4.0

Driver `85a9d4f4`, patched `d3d12core.dll`, no reset or hang. fl12-3d 12_1 passed in 5 of 5 runs (`rov` 0 of 65536 wrong each time),
12_0 in 3 of 3 (`typed_uav_load` 0 wrong in 12 checks). Details in the worklog above.

What this says about the cause: the results fit old CPU cache lines in the readback. They do not prove it. PanPlay 1.4.0 differs
from the APK that failed in more than the DLL, `rov` had failed only once, and no run compared the old and the new DLL alone.

### Open

1. Proof of the cause: the same APK with the old and the patched DLL in turn, or `12_1 stale` and `12_0 stale` with `stale3`.
2. The control with `PANVK_CSF_DRAW_AREA=0` and the patched DLL on v11.
3. D3D9 speed of `85a9d4f4` against `b5401628`. D3D11 is measured: no loss, see the worklog.
4. 0014 on v10 and v12 to v14, 0015 on v6, v7, v10 and v12 to v14.
5. D3D11 against v26.3.1 in more than one scene. The cube is faster now (257.8 against 207.9 fps, two reference passes), an older
   note says 0.78x without its conditions.
6. fl12-3d 12_1 on v11 is about 4 % slower than at 08:11 on 2026-12-24, with `85a9d4f4` too: the APK or the state of the phone.
7. The final driver of 1.4.0, `8a4511b6` (`git-f8db14390b`): a short check on v11 below uAPI 1.34, and any run on a Mali-G715 with
   uAPI 1.38, where 0018 must make `vkCreateDevice` work. Then the better repair instead of 0018: from issue 46, the queues of a
   group share their input and output pages there, each with its fields 16 bytes further.
8. A test that reads a color attachment and writes a storage image inside one pass, as DXVK does with `VK_KHR_maintenance10`, for
   v6, v7 and v10 to v14. The fault that 0017 repairs was only seen in a game, on v9.

### G57 (v9), done on 2026-12-24 with `drv-all-0015.so`

`fl12_0_exec` 60 of 60, now with `no_attachments.empty_scissor`, and `fl12_1_exec` 46 of 46. No hang. fl12-3d in the
PanPlay 1.4.0 test APK with this driver and the patched `d3d12core.dll` (`146e7655`), one run each, all checks pass: 12_1 with
`rov` 0 of 65536 wrong, 17.0 fps; 12_0 with `typed_uav_load` 0 wrong, 21.6 fps. This is the first device run of the vkd3d-proton
patch. The old DLL failed 12_0 in 2 of 3 plain runs. Reported by the PanProbe session, same APK, logs not read by us: 12_0 passed
in 5 of 5 finished runs, a sixth was stopped and has no result; 12_1 passed in one run.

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
