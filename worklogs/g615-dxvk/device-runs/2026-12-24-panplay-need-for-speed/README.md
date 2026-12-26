# Need for Speed: Most Wanted in PanPlay 1.4.0, Mali-G57 and Mali-G615, 2026-12-24

A D3D9 game (32-bit), main menu, standing scene, test builds of PanPlay 1.4.0 with the EGL present path. The copy of the game was made for the test.

| Name here | Driver | sha256 |
|---|---|---|
| 27.0.0 first | `Mesa 27.0.0-devel (git-200662244a)`, the first driver of 1.4.0 | `606a8c03` |
| 26.3.1 | `Mesa 26.3.0-devel (git-795ca7ff3e, p0175, 2026-10-31)` | `62c2b3f9` |
| 27.0.0 oldest | our oldest Mesa 27 driver, of 22 December | `b5401628` |
| test 1, test 2 | builds of 27.0.0 only for these passes, with more switches | `f02f683e`, `88a6a149` |
| 27.0.0 second | `Mesa 27.0.0-devel (git-914110e46e)`, the first one with the correction for these blocks, only in test builds | `2b8c3e54` |
| 27.0.0 final | `Mesa 27.0.0-devel (git-f8db14390b)`, the driver of 1.4.0 | `8a4511b6` |

A black block is 2x2 pixels of exactly 0,0,0, counted by a script in 9 to 16 pictures (G57) or 12 pictures (G615) of the standing
menu per pass.

## Mali-G57 tablet (v9)

| Time | Driver | Buffers and switch | Average fps | 1 % low | p99 ms | Pictures with black blocks |
|---|---|---|---|---|---|---|
| 10:49 | 27.0.0 first | three | 28.6 | 24.3 | 39.4 | 9 of 9 |
| 10:57 | 27.0.0 first | three | 29.3 | 24.4 | 37.3 | 9 of 9 |
| 10:59 | 26.3.1 | three | does not count | | | 0 of 10 |
| 11:02 | 26.3.1 | three | 30.2 | 25.3 | 38.5 | 0 of 10 |
| 11:04 | 27.0.0 first | two | 28.5 | 24.9 | 38.9 | 9 of 10 |
| 11:07 | 27.0.0 first | three, `PANVK_KBASE_MULTI_ATOM=0` | 28.3 | 23.4 | 41.1 | 9 of 10 |
| 11:09 | 27.0.0 first | three, `PANVK_JM_DEVICE_TLS=0` | 28.6 | 22.3 | 39.4 | 10 of 10 |
| 12:30 | 26.3.1 | three | 29.9 | 25.7 | 37.2 | 0 of 16 |
| 12:59 | 27.0.0 second | three | 30.4 | 25.6 | 37.6 | 0 of 16 |
| 13:02 | 27.0.0 second | three | 30.0 | 26.0 | 37.2 | 0 of 16 |
| 13:52 | 27.0.0 final | three | 30.3 | 24.8 | 38.4 | 0 of 16 |

- The first driver of 1.4.0 draws small black blocks in the menu: in 27 of 28 pictures without a driver switch (10:49, 10:57 and 11:04), and in 46 of 48
  with the two switches included. 26.3.1 has them in 0 of 36 (10:59, 11:02 and 12:30). Two buffers and the two switches do not help.
- The speed at 10:59 does not count, because somebody swiped over the screen in the measured time. Its pictures stay valid.
- Speed with three buffers, no switch and the shader cache on: 28.6 and 29.3 fps with the first driver of 1.4.0, 30.2 and 29.9 with 26.3.1, 30.4
  and 30.0 with the second driver, 30.3 with the final one. The first driver was about 4 % slower than 26.3.1 in this scene. These are only two passes each, and one
  with the final driver.
- The game's process had 133 open files before and after 45 s with 26.3.1 (12:30), and 134 and 134 with test 1, a build of 27.0.0 (11:37, see below).
  None was named sync_file.
- The passes at 11:07 and 11:09 measured only about 10 s, the others 40 s.
- Two more passes with 26.3.1, between 10:49 and 10:57, do not count: the game stayed in its title loop and never reached the menu.
- The blocks were found before any release of 1.4.0.

### What makes the blocks

Measured on that GPU: with `VK_KHR_maintenance10` the blocks were in 27 of 28 pictures, without it in 0 of 32; in a setting that makes more of them, in 16 of 16 and in 0 of 32. The corrected driver offers the extension only on v10 and later.

All passes use three buffers. S is `PANVK_SPARSE_SHADOW=0`, N is `MESA_SHADER_CACHE_DISABLE=true` (the shader cache is off).
The speed of these passes is left out, because the cache was off in most of them.

| Time | Driver | Switches | Pictures with black blocks | Blocks per picture |
|---|---|---|---|---|
| 11:37 | test 1 | none | 9 of 10 | 0 to 62 |
| 11:39 | test 1 | `PANVK_JM_OFF=manual_discard` | 5 of 10 | 0 to 75 |
| 11:41 | test 1 | `PANVK_JM_OFF=wait_hoist` | 7 of 10 | 0 to 43 |
| 11:46 | test 1 | `PANVK_JM_OFF=manual_discard,wait_hoist,fpk_kill,fpk_killed,early_zs` | 8 of 16 | 0 to 26 |
| 11:51 | test 1 | S, `PANVK_FL12_1=0` | 16 of 16 | 213 to 472 |
| 11:54 | 27.0.0 first | `PANVK_BC_MODE=exact` | 13 of 16 | 0 to 63 |
| 11:56 | test 1 | S | 16 of 16 | 200 to 407 |
| 12:01 | test 1 | S, N, `PANVK_FL12_1=0`, `PANVK_SAMPLER_MINMAX=0` | 16 of 16 | 174 to 414 |
| 12:04 | test 1 | S, N, `PANVK_FL12_1=0`, `PANVK_JM_BARRIER_JOB=0`, `PANVK_JM_DISPATCH_BATCH=0` | 16 of 16 | 286 to 612 |
| 12:06 | 27.0.0 first | S, N, `PANVK_DEBUG=sync` | 16 of 16 | 160 to 776 |
| 12:09 | 27.0.0 first | S, N, `PANVK_DEBUG=noafbc,no_crc` | 16 of 16 | 6 to 93 |
| 12:11 | test 2 | S, N, `PANVK_JM_OFF=float16` | 16 of 16 | 232 to 487 |
| 12:13 | test 2 | S, N, 21 switches together, `maint10` among them | 0 of 16 | 0 |
| 12:16 | 27.0.0 oldest | S, N | 16 of 16 | 178 to 692 |
| 12:18 | test 2 | S, N, the same 21 switches | 0 of 16 | 0 |
| 12:21 | test 2 | S, N, `PANVK_JM_OFF=maint10` | 0 of 16 | 0 |
| 12:23 | test 2 | S, N, `PANVK_JM_OFF=maint10` | 0 of 16 | 0 |
| 12:26 | test 2 | N, `PANVK_JM_OFF=maint10` | 0 of 16 | 0 |
| 12:28 | test 2 | N, `PANVK_JM_OFF=maint10` | 0 of 16 | 0 |

Measured:

- With S, the blocks are in every picture, and there are more of them. This made the search faster.
- With only `maint10` switched off, the driver does not offer `VK_KHR_maintenance10`, and the blocks are gone: 0 of 32 pictures with S and 0 of 32
  without it, in four passes. With the extension it was 16 of 16 with S, and 27 of 28 without a switch (first table).
- In all four passes the driver reported the switch, and DXVK's log says `maintenance10 : 0`. With 27.0.0 it says `maintenance10 : 1`.
- 26.3.1 has no blocks, and it does not offer the extension either (`maintenance10 : 0` in DXVK's log).
- DXVK's HUD shows 16 barriers per frame with the extension and 15 without it, in the one picture of each that we compared.
- Our oldest 27 driver has the blocks too, so none of our later changes brought them.
- Not the cause, because the blocks stayed: float16, sampler min/max, the exact BC mode, a sync after every submit, and the barrier job together with
  the dispatch batch. `manual_discard`, `wait_hoist`, `fpk_kill`, `fpk_killed` and `early_zs` are not the cause alone either: with all five off, the
  blocks were still in 8 of 16 pictures.
- `noafbc,no_crc` lowered the number of blocks per picture, but every picture still had some.
- One pass, with only `PANVK_FL12_1=0`, does not count: the game never reached the menu.

Read in the source:

- With `VK_KHR_maintenance10`, DXVK 3.2.1 may copy the render target inside the render pass (`copyImageInline`). The different number of barriers fits
  that.
- The copy reads a color attachment that its shader does not write. The driver gave this read (`LD_TILE`) the flow `wait_resource`, which exists only
  from v10 on (`va_insert_flow.c`). On v9 the shader could therefore read before earlier fragments of the same pixel were done.
- A program can reach this read on v9 without the extension too, with dynamic rendering local read or a subpass. The repair covers that as well.
- On v6 and v7 the scheduler already waits there.

Confirmed by switching the repair off and on, with a third test build (sha256 `a56e1fc1`) that offers the extension (`maintenance10 : 1` in DXVK's log):

| Time | Repair | Switches | Pictures with black blocks | Blocks per picture |
|---|---|---|---|---|
| 12:33 | on | S, N | 0 of 16 | 0 |
| 12:35 | off | S, N, `PANVK_JM_OFF=tile_wait` | 16 of 16 | 237 to 362 |
| 12:38 | on | N | 0 of 16 | 0 |

The two corrected drivers have the repair: on v9 such a read gets the full wait. They also offer the extension only on v10 and later. With the extension
hidden, the game ran at 29.9 to 30.3 fps in four passes. With the repair and the extension on, it ran at 28.5 and 28.4 fps in two passes. The cache was
off in all six, so this is a hint that hiding it is faster here, not a proof. On v6 and v7, hiding it is only a precaution and not tested.

### With the corrected drivers

The second driver, without a driver switch and with the shader cache on: 0 of 32 pictures have black blocks, in two passes (12:59 and 13:02).
DXVK's HUD shows 15 barriers per frame.

The final driver has one more change, for v11 to v13 with kbase uAPI 1.34 or later. In the PanProbe results of 41 such models from the last 30 days, only
three Pixel models with a Mali-G715 have that, all three 1.38. The others have 1.18 to 1.30. 1.34 to 1.37 were not seen, and the uploads of 45 more
models have expired. On v6, v7 and v9 the compiled objects are equal to those of the second driver apart from the driver name, so the result above
holds for the final one too.
One pass with the final driver, also without a switch and with the shader cache on, confirms it: 0 of 16 pictures have black blocks (13:52), and DXVK's
log says `maintenance10 : 0`.

## Mali-G615 phone (v11)

1280x720, three buffers, FEX preset Extreme, 40 s measured after 90 s.

The two corrected drivers were not run with the game here: starts from the shared storage made Android's storage service abort.
By the comparison of the builds, the second driver differs from the first one on v10 and later only in its name. The final driver has other code on v11.
By the source it behaves the same below kbase uAPI 1.34, and this phone has 1.21.

| Time | Driver | Average fps | 1 % low | p99 ms | Pictures with black blocks |
|---|---|---|---|---|---|
| 10:59 | 27.0.0 first | 92.7 | 36.7 | 24.5 | 0 of 12 |
| 11:01 | 26.3.1 | 90.6 | 36.5 | 25.0 | 0 of 12 |
| 11:06 | 27.0.0 first | 92.6 | 36.3 | 25.4 | 0 of 12 |
| 11:09 | 26.3.1 | 90.9 | 35.0 | 24.6 | 0 of 12 |

- No black blocks with either driver. 27.0.0 is about 2 % faster in this one scene.
- One more start with 26.3.1, at 11:04, hung before the first picture. It looks like the start hang that 1.4.0 fixes, but where its processes waited was
  not recorded, so that is not proven.
- In the passes at 11:01 and 11:06 the check of the loaded driver found the library files of both drivers. The driver name is the right one there,
  and the passes at 10:59 and 11:09 had only one.

## Not tested

Driving in the game, other games, other GPUs, the two corrected drivers with this game on the Mali-G615, and any driver of 1.4.0 on a
Mali-G715 with kbase uAPI 1.38.

Added later: the final driver has now run on one Pixel 9 (Mali-G715, Android 16, kbase uAPI 1.38), in PanProbe only. It creates the Vulkan device
and passes 49 of 49 tests. In the same run, `vkCreateDevice` failed with 26.3.1 (`VK_ERROR_INITIALIZATION_FAILED`). PanPlay and games have not run on
a Pixel with this driver.
