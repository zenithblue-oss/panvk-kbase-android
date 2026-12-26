# Official D3D12 tests for 12_0 and 12_1 in PanPlay, v9 and v11 (2026-12-23)

PanPlay test build (separate package id, apk sha256 b624938f), arm64ec test programs, `PANVK_SPARSE_SHADOW=1`.
Driver: Mesa 27 with patch 0007, sha256 d587f158. Control: the same driver without 0007, sha256 d1f02b70.
Test sources: `apps/panvk-launcher/tests/dx12`, section 11 of `INTEGRATION.md`. All result lines: `v9-mali-g57.txt`,
`v11-mali-g615.txt`.

| Test | v9, Mali-G57 MC2 (JM) | v11, Mali-G615 MC6 (CSF) |
|---|---|---|
| fl12_0_exec, fl12_1_exec (Vulkan) | 50/50, 46/46 | 50/50, 46/46 |
| Reserved Resources sample, 12_0 | PASS, 342 fps | PASS, 465 fps |
| vkd3d-tests tiled, 12_0 | **FAIL**: 4 of 19049 checks | PASS: 19049 checks |
| vkd3d-tests rov, 12_1 | PASS: 1599 checks | PASS: 1599 checks |
| vkd3d-tests conservative, 12_1 | PASS: 53 checks | PASS: 53 checks |
| d3d12fl 12_0 | PASS, 546 fps | PASS, 1004 fps |
| d3d12fl 12_1 | PASS, 537 fps | PASS, 1142 fps |

Both devices: highest created level 12_1, tiled resources tier 2, conservative rasterization tier 1, ROV, binding tier 3.
Skipped checks (tiled 7, conservative 2) need higher tiers. fps is the driver's present counter, not a benchmark.

The Reserved Resources sample does not check its own picture. The screenshots show the correct red and white checkerboard
on blue, and the visible mip level changes: `v9-mali-g57-reserved-resources.png`, `v11-mali-g615-reserved-resources.png`.

## v9 failure

`test_sparse_depth_stencil_rendering:2644`, the same four lines with and without patch 0007:

```
Iter 0: expected 131072, got 49152.
Iter 1: expected 131072, got 32768.
Iter 2: expected 131072, got 16384.
Iter 3: expected 131072, got 0.
```

The check counts pixel shader runs through a UAV. The shader does not ask for early depth tests, so it must also run for
pixels that fail the depth test. The colour and depth checks of the same test pass, so the sparse mapping is not at fault.
Likely cause, from reading the source and not yet proven by a fix: the v9 draw path in
`src/panfrost/vulkan/jm/panvk_vX_cmd_draw.c` does not consider `writes_global` in `late_zs`. The CSF path uses
`pan_earlyzs.c`, which does, and v11 passes.

## Waits (patch 0007)

`wait-latency`, number of waits near 20 ms with 1, 2 and 4 threads:

| Device | with 0007 | without 0007 |
|---|---|---|
| v11 | 0, 0, 0 | 0, 230, 451 |
| v9 | 0, 0, 0 | not run (0007 does not change JM) |
