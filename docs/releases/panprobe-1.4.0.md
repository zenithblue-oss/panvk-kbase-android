# PanProbe 1.4.0

Vulkan test app for the Mesa PanVK driver on Mali GPUs. It loads the bundled driver, the system driver or an imported `.so`, shows what the driver reports, and runs **49** tests on the device.

Bundled driver: [Mesa PanVK 27.0.0](https://github.com/zenithblue-oss/panvk-kbase-android/releases/tag/panvk-kbase-v27.0.0), `git-521d5e60aa`. Its changes, tested GPUs and known issues are in the driver release.

<table>
<tr>
<td align="center" colspan="4"><a href="https://ko-fi.com/zenithblue"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/kofi-logo-512.png" width="72" alt="Ko-fi icon"></a><br><a href="https://ko-fi.com/zenithblue"><img src="https://img.shields.io/badge/Ko--fi-Support-FF5E5B?style=for-the-badge&logo=kofi&logoColor=white" alt="Support this project on Ko-fi"></a><br><sub>Support this project</sub></td>
</tr>
<tr>
<td align="center" width="25%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panprobe-results.png"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panprobe-results.png" width="195" alt="Results: 49 of 49 pass"></a><br><sub>Results: 49 of 49 pass</sub></td>
<td align="center" width="25%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panprobe-running-wide.png"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panprobe-running-wide.png" width="195" alt="Tests are running"></a><br><sub>Tests are running</sub></td>
<td align="center" width="25%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panprobe-list.png"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panprobe-list.png" width="195" alt="Test list"></a><br><sub>Test list</sub></td>
<td align="center" width="25%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panprobe-driver.png"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panprobe-driver.png" width="195" alt="Driver tab"></a><br><sub>Driver tab</sub></td>
</tr>
</table>

Lenovo TB336FU, Mali-G57 (v9), test builds of 1.4.0 with earlier driver builds.

## What is new since 1.3.2

- **49 tests** (1.3.2 had 41), new ones for Direct3D 12 feature levels 12_0 and 12_1, sparse memory and wait times.
- **Quick run:** all tests in a short time.
- **Performance tests** also report CPU and GPU time, temperature and clocks.
- **Driver version** as the driver reports it, with a note when it is not the pinned release.
- **Fixed:** a test that kept the first driver, and lost logs when a game loop run hung.

**[All new things in detail](https://github.com/zenithblue-oss/panvk-kbase-android/blob/main/docs/releases/panprobe-1.4.0-details.md#what-is-new-in-detail)** · **[Complete changelog](https://github.com/zenithblue-oss/panvk-kbase-android/blob/main/CHANGELOG.md)**

## Good to know

- **[Tested](https://github.com/zenithblue-oss/panvk-kbase-android/blob/main/docs/releases/panprobe-1.4.0-details.md#tested)** on Mali v7 and v9 to v14, partly with earlier 27.0.0 builds. **[Known issues](https://github.com/zenithblue-oss/panvk-kbase-android/blob/main/docs/releases/panprobe-1.4.0-details.md#known-issues)**

## Coming next

Planned, without a date: Khronos' own Vulkan tests in PanProbe.

## Install

Install `PanProbe-v1.4.0.apk` over 1.3.2 (Android 10 or newer, arm64). Run "Run all" and send the result when you test a GPU that is not in the list.

| file | sha256 |
|---|---|
| `PanProbe-v1.4.0.apk` | `5b9b00c2abcb77d5245a286431100cec227b81a8c0296deb931fd62cddfd24b6` |

---

Merry Christmas and a Happy New Year, and thank you to everyone who tests on their own devices!

![Merry Christmas and Happy New Year from PanVK](https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/merry-christmas.gif)
