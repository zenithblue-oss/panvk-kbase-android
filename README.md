<h1 align="center">Mesa PanVK for Android (mali_kbase)</h1>

<p align="center">
  Open Mesa <b>PanVK</b> Vulkan driver for Android Mali GPUs (Bifrost, Valhall and 5th Gen, arch v6 to v14), talking directly to the vendor <code>mali_kbase</code> kernel driver.
</p>

<p align="center">
  <a href="https://t.me/+E-NhUATmkqE5ODg1"><img src="https://img.shields.io/badge/Telegram-Join%20testers-26A5E4?style=for-the-badge&logo=telegram&logoColor=white" alt="Join the Telegram testers group"></a>
  <a href="https://github.com/zenithblue-oss/panvk-kbase-android/releases"><img src="https://img.shields.io/github/v/release/zenithblue-oss/panvk-kbase-android?include_prereleases&sort=date&style=for-the-badge&label=driver&color=orange" alt="Latest driver release"></a>
  <a href="https://github.com/zenithblue-oss/panplay/releases"><img src="https://img.shields.io/github/v/release/zenithblue-oss/panplay?include_prereleases&sort=date&style=for-the-badge&label=PanPlay&logo=android&logoColor=white" alt="Latest PanPlay release"></a>
  <a href="https://github.com/zenithblue-oss/panprobe/releases"><img src="https://img.shields.io/github/v/release/zenithblue-oss/panprobe?include_prereleases&sort=date&style=for-the-badge&label=PanProbe&logo=android&logoColor=white" alt="Latest PanProbe release"></a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Vulkan-1.4-AC162C?logo=vulkan&logoColor=white" alt="Vulkan 1.4">
  <img src="https://img.shields.io/badge/Mali-v6%20to%20v14-0091BD?logo=arm&logoColor=white" alt="Mali arch v6 to v14">
  <img src="https://img.shields.io/badge/DXVK-D3D9%20%7C%2010%20%7C%2011-555" alt="DXVK D3D9, D3D10, D3D11">
  <img src="https://img.shields.io/badge/vkd3d--proton-D3D12%20FL%2011__x-555" alt="vkd3d-proton D3D12 FL 11_x">
  <img src="https://img.shields.io/badge/Mesa-26.3--devel-6E4C9A" alt="Mesa 26.3-devel">
</p>

<!-- Release rule: every release embeds the PanProbe (apps/panvk-test) and PanPlay (apps/panvk-launcher) 3D screenshots here, at the top. -->

<p align="center">
  <img src="https://github.com/zenithblue-oss/panvk-kbase-android/releases/download/panvk-kbase-v26.3.1/panplay.png" alt="PanPlay 1.3.1 on build 122i: Poco X6 Pro (v11), DXVK D3D11 cube, 763 fps" width="49%">
  <img src="https://github.com/zenithblue-oss/panvk-kbase-android/releases/download/panvk-kbase-v26.3.1/panprobe.png" alt="PanProbe 1.3.2 on build 122i: Lenovo TB336FU (v9), 41/41 pass" width="49%">
</p>

> [!IMPORTANT]
> **Latest release: [Mesa PanVK v26.3.1](https://github.com/zenithblue-oss/panvk-kbase-android/releases/tag/panvk-kbase-v26.3.1), universal v6 to v14** (build 122i), with **[PanPlay 1.3.1](https://github.com/zenithblue-oss/panplay/releases/tag/panplay-v1.3.1)** and **[PanProbe 1.3.2](https://github.com/zenithblue-oss/panprobe/releases/tag/panprobe-v1.3.2)**. It replaces the 0.1.0 RC4 driver and the 1.2.7 apps. `driverInfo` reads `Mesa 26.3.0-devel (git-795ca7ff3e, p0175, 2026-10-31)`. Checksums are in the release notes.

> [!NOTE]
> **Testers wanted.**
> 1. Install [PanPlay](https://github.com/zenithblue-oss/panplay/releases/latest) and play your games.
> 2. After **every** run, crashed or not, open the session logs screen and tap **Send to cloud** (or **Share as ZIP**).
> 3. Send the link or ZIP to the [Telegram testers group](https://t.me/+E-NhUATmkqE5ODg1) with the game name, your GPU, the FPS you saw and any glitches.

## About

A patch and build layer around pinned upstream Mesa. It produces one **universal** Mesa PanVK driver for Android Mali GPUs, which talks to Android's proprietary `mali_kbase` kernel interface (`/dev/mali0`). One patch stack serves every supported GPU; per-arch profiles select the right code paths. It is not tied to any single device or launcher.

**Driver identity.** `driverName` is `panvk`. `driverInfo` is `Mesa 26.3.0-devel (git-<sha>, p<patch>, <date>)`, and `deviceName` is the upstream name (for example `Mali-G1-Ultra` or `Mali-G72 MP18`). The apps show it as **Mesa PanVK 26.3.0-devel**.

## Supported GPUs

| Arch | Family | Examples seen in testing |
|---|---|---|
| v6, v7 | Bifrost | Mali-G72, Mali-G52 |
| v9 | Valhall, 1st gen (JM frontend) | Mali-G57, Mali-G78 |
| v10 | Valhall, 3rd gen (CSF) | Mali-G710 |
| v11 | Valhall, 4th gen | Mali-G715, Mali-G615 |
| v12, v13 | 5th Gen | Immortalis-G720, Immortalis-G925 |
| v14 | 5th Gen | Mali-G1-Ultra |

v15 is not fully supported. Details per GPU: [`docs/MALI-GPU-ARCHITECTURES.md`](docs/MALI-GPU-ARCHITECTURES.md), [`docs/KBASE-PROFILES.md`](docs/KBASE-PROFILES.md). Mali-G610, G510, G620, G625 and other models not in the [release runs](docs/universal/DEVICES.md) share an arch with tested GPUs but were not part of those runs.

## Apps

| | App | What it is |
|---|---|---|
| <img src="apps/panvk-launcher/docs/panplay-logo-512.png" width="48" alt="PanPlay logo"> | **PanPlay** (`apps/panvk-launcher`) | Windows game launcher for Android: Wine/Proton with FEX-Emu, a built-in X server, and the PanVK driver bundled. |
| <img src="apps/panvk-test/docs/panprobe-logo-512.png" width="48" alt="PanProbe logo"> | **PanProbe** (`apps/panvk-test`) | Vulkan feature, conformance-style and performance test app. 41 tests. |

**Direct3D through PanPlay**

| API | Path | Support |
|---|---|---|
| D3D9, D3D10, D3D11 | DXVK | D3D11 feature levels 10_0, 10_1, 11_0, 11_1 |
| D3D12 | vkd3d-proton | Feature level 11_x. FL 12_x is not supported in any release; see [Known issues](#known-issues). |
| D3D9 to D3D11 | WineD3D-Zink | Through OpenGL, Zink and PanVK (D3D12 stays on vkd3d-proton) |
| OpenGL | Mesa Zink 26.2.4 | OpenGL games |

PanPlay also has a per-game Render API, feature-level tests and MangoHud. Full list: [`WhatsNew.kt`](apps/panvk-launcher/app/src/main/java/dev/zenithblue/panvklauncher/WhatsNew.kt) (shown in the app after each update).

## Install

1. Download **PanPlay** from the [releases page](https://github.com/zenithblue-oss/panplay/releases/latest). The PanVK driver is bundled; the device needs `mali_kbase` (most Android phones and tablets with Mali) and Vulkan.
2. Optional: install **PanProbe** from its [releases](https://github.com/zenithblue-oss/panprobe/releases) to check your device (run all tests; 41/41 is a full pass).
3. Standalone driver packages are on the [driver releases page](https://github.com/zenithblue-oss/panvk-kbase-android/releases), for other loaders that can load an alternate Vulkan ICD (Android 10 / API 29 or newer, arm64). Check the checksum in the release notes.

## Usage

- **PanPlay:** add a Windows game or `.exe`, pick a Render API (Auto is fine), and launch. The Controls page and Settings > Graphics hold the HUD and MangoHud options. After a run, use the session logs screen to share logs.
- **PanProbe:** open it and run all tests. Scenario runs for automation are described in [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md). Results show the `driverInfo` string so you can confirm which build ran.

## Tested devices

Builds 115 to 122i: PanProbe 41/41 on the maintainer devices of v6, v7, v9, v10, v11, v12, v13 and v14 (some on a 122 build earlier than 122i). Per-device results, speed changes and caveats: [`docs/universal/DEVICES.md`](docs/universal/DEVICES.md#maintainer-release-runs-builds-115-to-122i).

## Known issues

- Fallout 4 on the DXVK path shows a black face.
- D3D11 1 % low fps on v11 is below RC4 (an X server stall at high fps).
- Direct3D 12 feature level 12_x is not supported in any release (reported unsupported, runs as 11_1). FL 12_0 on all archs, then FL 12_1 on v11 and newer, is in active development.
- Small slowdowns in single runs on v6, v7 and v10 PanPlay cubes need an A/B on a second device.
- v15 is not fully supported.

## Building

```sh
./scripts/fetch-mesa.sh
git -C work/mesa worktree add --detach "$PWD/work/mesa-universal" 5a07217f
./scripts/prepare-rc5-tree.sh --mesa "$PWD/work/mesa-universal"
MESA="$PWD/work/mesa-universal" ./scripts/build-android.sh --profile g615-v11-csf
```

This builds the universal v6 to v14 `.so` in `dist/android-g615-v11-csf/` (`g615-v11-csf` is only the profile name). Packaging, apps, tests and debugging: [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md).

## Documentation

- [Development](docs/DEVELOPMENT.md): repository layout, build, PanProbe, PanPlay, Firebase, debugging.
- [Environment variables](docs/ENVIRONMENT-VARIABLES.md): driver knobs and `PANVK_DEBUG` flags.
- [Tested devices](docs/universal/DEVICES.md): release runs and tester uploads.
- [Runtime features](docs/RUNTIME-FEATURES.md): Vulkan features and extensions on Mali-G615.
- [Mali architectures](docs/MALI-GPU-ARCHITECTURES.md) and [Kbase profiles](docs/KBASE-PROFILES.md): per-GPU details.
- [App compatibility](docs/APP-COMPATIBILITY.md): per-application status.
- [Architecture](docs/ARCHITECTURE.md): how the driver stack fits together.
- [Performance progress](docs/PERF-PROGRESS.md): benchmark history.
- [Release process](docs/RELEASE.md): tags, assets and checklist.
- [Changelog](CHANGELOG.md).

## License

Mesa code remains under its upstream licenses (see [`LICENSES/`](LICENSES/) and
[`NOTICE.md`](NOTICE.md)). Build/patch/test scaffolding in this repository is MIT unless
otherwise noted.

## Credits

This project builds on the work of many people. Thank you. The driver is [Mesa](https://gitlab.freedesktop.org/mesa/mesa) PanVK and Panfrost plus Arm's `mali_kbase` UAPI headers, with kbase work and references from the community. PanPlay builds on [Winlator](https://github.com/brunodev85/winlator), [Wine](https://gitlab.winehq.org/wine/wine)/[Proton](https://github.com/ValveSoftware/Proton), [GameNative](https://github.com/GameNative), [FEX-Emu](https://github.com/FEX-Emu/FEX), [DXVK](https://github.com/doitsujin/dxvk) and [vkd3d-proton](https://github.com/HansKristian-Work/vkd3d-proton).

Every project, contributor and license: [`docs/CREDITS.md`](docs/CREDITS.md).
