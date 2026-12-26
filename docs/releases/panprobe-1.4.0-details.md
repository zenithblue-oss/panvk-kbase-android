# PanProbe 1.4.0: details

More about the [release notes](panprobe-1.4.0.md): the new things in detail, the tests and the known issues. Every change is in the [changelog](../../CHANGELOG.md).

## What is new in detail

- **49 tests** (1.3.2 had 41). New are tests for Direct3D 12 feature levels 12_0 and 12_1, sparse memory and wait times: `upstream_port`, `dx12_fl12_phase0`, `s0_gpu_sparse_gate`, `dx12_fl12_sparse_shadow`, `fl12_0_exec`, `fl12_1_exec`, `sparse_alias` and `wait_latency`.
- **Quick run:** all tests in a short time. The results are marked as quick.
- **Performance tests** also report CPU and GPU time per frame, the present thread, temperature and clocks.
- **Driver version:** the app shows the version that the driver reports itself, and says when it is not the pinned release. The update check uses that version.
- **Fixed:** `swapchain_lifecycle` kept the first driver when another one was chosen.
- **Fixed:** the logs of finished tests were lost when a game loop run hung.

## Tested

- With driver `git-34a57998b5`, 49 of 49 tests pass on Mali v7 (G52), v12 (G720), v13 (G925) and v14 (G1-Ultra).
- This release has `git-521d5e60aa`, the same code apart from the default settings for each GPU generation. PanProbe itself has not run with it yet.
- With earlier 27.0.0 builds, 49 of 49 pass on v9 (G57), v10 (G710) and v11 (G615).
- Mali v6 and v10 are not tested with this version.

## Known issues

- The driver's own known issues are in [its details](v27.0.0-driver-details.md#known-issues).
- Mali v6 and v10 are not tested with this version.
