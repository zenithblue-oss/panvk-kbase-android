# PanProbe 1.4.0

Vulkan test app for the Mesa PanVK driver on Mali GPUs. It loads the bundled driver, the system driver or an imported `.so`, shows what the driver reports, and runs **49** tests on the device.

Bundled driver: [Mesa PanVK 27.0.0](https://github.com/zenithblue-oss/panvk-kbase-android/releases/tag/panvk-kbase-v27.0.0), `git-521d5e60aa`. Its changes, tested GPUs and known issues are in the driver release.

<table>
<tr>
<td align="center" width="25%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panprobe-results.png"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panprobe-results.png" width="195" alt="Results: 49 of 49 pass"></a><br><sub>Results: 49 of 49 pass</sub></td>
<td align="center" width="25%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panprobe-running-wide.png"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panprobe-running-wide.png" width="195" alt="Tests are running"></a><br><sub>Tests are running</sub></td>
<td align="center" width="25%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panprobe-list.png"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panprobe-list.png" width="195" alt="Test list"></a><br><sub>Test list</sub></td>
<td align="center" width="25%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panprobe-driver.png"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panprobe-driver.png" width="195" alt="Driver tab"></a><br><sub>Driver tab</sub></td>
</tr>
</table>

Lenovo TB336FU, Mali-G57 (v9), test builds of 1.4.0 with earlier driver builds.

## What is new since 1.3.2

- **49 tests** (1.3.2 had 41). New are tests for Direct3D 12 feature levels 12_0 and 12_1, sparse memory and wait times: `upstream_port`, `dx12_fl12_phase0`, `s0_gpu_sparse_gate`, `dx12_fl12_sparse_shadow`, `fl12_0_exec`, `fl12_1_exec`, `sparse_alias` and `wait_latency`.
- **Quick run:** all tests in a short time. The results are marked as quick.
- **Performance tests** also report CPU and GPU time per frame, the present thread, temperature and clocks.
- **Driver version:** the app shows the version that the driver reports itself, and says when it is not the pinned release. The update check uses that version.
- **Fixed:** `swapchain_lifecycle` kept the first driver when another one was chosen.
- **Fixed:** the logs of finished tests were lost when a game loop run hung.

[Complete changelog](https://github.com/zenithblue-oss/panvk-kbase-android/blob/main/CHANGELOG.md)

## Tested

- With driver `git-34a57998b5`, 49 of 49 tests pass on Mali v7 (G52), v12 (G720), v13 (G925) and v14 (G1-Ultra).
- This release has `git-521d5e60aa`, the same code apart from the default settings for each GPU generation. PanProbe itself has not run with it yet.
- With earlier 27.0.0 builds, 49 of 49 pass on v9 (G57), v10 (G710) and v11 (G615).
- Mali v6 and v10 are not tested with this version.

## Coming next

Planned, without a date: Khronos' own Vulkan tests in PanProbe.

## Install

Install `PanProbe-v1.4.0.apk` over 1.3.2 (Android 10 or newer, arm64). Run "Run all" and send the result when you test a GPU that is not in the list.

| file | sha256 |
|---|---|
| `PanProbe-v1.4.0.apk` | to be added with the final build |

---

Merry Christmas and a Happy New Year, and thank you to everyone who tests on their own devices!

![Merry Christmas and Happy New Year from PanVK](https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/merry-christmas.gif)
