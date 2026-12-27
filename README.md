<h1 align="center">Mesa PanVK for Android (mali_kbase)</h1>

<p align="center">
  Open Mesa <b>PanVK</b> Vulkan driver for Android Mali GPUs, arch v6 to v14.<br>
  It talks directly to the vendor <code>mali_kbase</code> kernel driver.
</p>

<p align="center">
  <a href="https://ko-fi.com/zenithblue"><img src="https://img.shields.io/badge/Ko--fi-Support%20this%20project-FF5E5B?style=for-the-badge&logo=kofi&logoColor=white" alt="Support this project on Ko-fi"></a>
</p>

<p align="center">
  <a href="https://t.me/+E-NhUATmkqE5ODg1"><img src="https://img.shields.io/badge/Telegram-Join%20testers-26A5E4?style=flat-square&logo=telegram&logoColor=white" alt="Join the Telegram testers group"></a>
  <a href="https://github.com/zenithblue-oss/panvk-kbase-android/releases"><img src="https://img.shields.io/github/v/release/zenithblue-oss/panvk-kbase-android?include_prereleases&sort=date&style=flat-square&label=driver&color=orange" alt="Latest driver release"></a>
  <a href="https://github.com/zenithblue-oss/panplay/releases"><img src="https://img.shields.io/github/v/release/zenithblue-oss/panplay?include_prereleases&sort=date&style=flat-square&label=PanPlay&logo=android&logoColor=white" alt="Latest PanPlay release"></a>
  <a href="https://github.com/zenithblue-oss/panprobe/releases"><img src="https://img.shields.io/github/v/release/zenithblue-oss/panprobe?include_prereleases&sort=date&style=flat-square&label=PanProbe&logo=android&logoColor=white" alt="Latest PanProbe release"></a>
  <br>
  <img src="https://img.shields.io/badge/Vulkan-1.4-AC162C?style=flat-square&logo=vulkan&logoColor=white" alt="Vulkan 1.4">
  <img src="https://img.shields.io/badge/Mali-v6%20to%20v14-0091BD?style=flat-square&logo=arm&logoColor=white" alt="Mali arch v6 to v14">
  <img src="https://img.shields.io/badge/DXVK-D3D9%20%7C%2010%20%7C%2011-555?style=flat-square" alt="DXVK D3D9, D3D10, D3D11">
  <img src="https://img.shields.io/badge/vkd3d--proton-D3D12%20FL%2011__0%20to%2012__1-555?style=flat-square" alt="vkd3d-proton D3D12 FL 11_0 to 12_1">
  <img src="https://img.shields.io/badge/Mesa-27.0--devel-6E4C9A?style=flat-square" alt="Mesa 27.0-devel">
</p>

<!-- Release rule: every release embeds the PanProbe (apps/panvk-test) and PanPlay (apps/panvk-launcher) 3D screenshots here, at the top. Every release also has the Ko-fi button (docs/RELEASE.md). -->

<p align="center">
  <img src="docs/releases/1.4.0/driver-d3d12-12_1.jpg" alt="PanPlay, driver 27.0.0: Direct3D 12 test scene, level 12_1, Mali-G720 (v12)" width="51%">
  <img src="docs/releases/1.4.0/panprobe-results.png" alt="PanProbe 1.4.0: 49 of 49 tests pass" width="46%">
  <br>
  <sub>PanPlay: Direct3D 12 test scene, level 12_1, Mali-G720 (v12)<br>PanProbe: 49/49 pass</sub>
</p>

<p align="center">
  <a href="#install">Install</a> ·
  <a href="#supported-gpus">GPUs</a> ·
  <a href="#apps">Apps</a> ·
  <a href="#known-issues">Known issues</a> ·
  <a href="#building">Building</a> ·
  <a href="#documentation">Docs</a> ·
  <a href="#credits">Credits</a>
</p>

> [!IMPORTANT]
> **Latest release:** [Mesa PanVK 27.0.0](https://github.com/zenithblue-oss/panvk-kbase-android/releases/tag/panvk-kbase-v27.0.0) (`git-521d5e60aa`), universal v6 to v14.
> Apps: [PanPlay 1.4.1](https://github.com/zenithblue-oss/panplay/releases/tag/panplay-v1.4.1) and [PanProbe 1.4.0](https://github.com/zenithblue-oss/panprobe/releases/tag/panprobe-v1.4.0). Checksums are in the release notes. This is the last driver update of the year.

> [!NOTE]
> **Testers wanted.** Play games with [PanPlay](https://github.com/zenithblue-oss/panplay/releases/latest). After every run, crashed or not, tap **Send to cloud** (or **Share as ZIP**) on the session logs screen. Send the link or ZIP to the [Telegram group](https://t.me/+E-NhUATmkqE5ODg1) with the game name, your GPU, the FPS and any glitches.

## About

A patch and build layer around pinned upstream Mesa. It produces one **universal** PanVK driver that is not tied to any device or launcher.

- One patch stack serves every supported GPU. Per-arch profiles select the code paths.
- It uses Android's proprietary `mali_kbase` kernel interface (`/dev/mali0`).
- It replaces the 0.1.0 RC4 driver and the 1.2.7 apps.

| Driver property | Value |
|---|---|
| `driverName` | `panvk` |
| `driverInfo` | `Mesa 27.0.0-devel (git-<commit>)` |
| `driverInfo` of v27.0.0 | `Mesa 27.0.0-devel (git-521d5e60aa)` |
| `deviceName` | Upstream name, for example `Mali-G1-Ultra` or `Mali-G72 MP18` |
| Name shown in the apps | Mesa PanVK 27.0.0-devel |

## Supported GPUs

| Arch | Family | Seen in testing |
|---|---|---|
| v6, v7 | Bifrost | Mali-G72, Mali-G52 |
| v9 | Valhall, 1st gen (JM) | Mali-G57, Mali-G78 |
| v10 | Valhall, 3rd gen (CSF) | Mali-G710 |
| v11 | Valhall, 4th gen | Mali-G715, Mali-G615 |
| v12, v13 | 5th Gen | Immortalis-G720, G925 |
| v14 | 5th Gen | Mali-G1-Ultra |

v15 is not fully supported. Mali-G610, G510, G620, G625 and other models outside the [release runs](docs/universal/DEVICES.md) share an arch with tested GPUs but were not part of those runs.

PanProbe passed 41/41 on the maintainer devices of v6, v7 and v9 to v14 with builds 115 to 122i (some on a 122 build earlier than 122i). See [per-device results](docs/universal/DEVICES.md#maintainer-release-runs-builds-115-to-122i), [Mali architectures](docs/MALI-GPU-ARCHITECTURES.md) and [Kbase profiles](docs/KBASE-PROFILES.md).

## Apps

| | App | What it is |
|:---:|---|---|
| <img src="apps/panvk-launcher/docs/panplay-logo-512.png" width="48" alt="PanPlay logo"> | [**PanPlay**](apps/panvk-launcher) | Windows game launcher: Wine/Proton, FEX-Emu, built-in X server, bundled PanVK. |
| <img src="apps/panvk-test/docs/panprobe-logo-512.png" width="48" alt="PanProbe logo"> | [**PanProbe**](apps/panvk-test) | Vulkan feature, conformance-style and performance tests (49). |

### Direct3D and OpenGL in PanPlay

| API | Path | Support |
|---|---|---|
| D3D8, 9, 10, 11 | DXVK | D3D11 feature levels 10_0 to 11_1 |
| D3D12 | vkd3d-proton | Feature levels 11_0 to 12_1 with driver 27.0.0 ([what is tested](#known-issues)) |
| D3D8 to 11 | WineD3D-Zink | OpenGL, then Zink on PanVK |
| OpenGL | Mesa Zink 26.2.4 | OpenGL games |

D3D12 always stays on vkd3d-proton. PanPlay also has a per-game Render API, feature-level tests and MangoHud; the [full list](apps/panvk-launcher/app/src/main/java/dev/zenithblue/panvklauncher/WhatsNew.kt) is shown in the app after each update.

## Install

1. Download **PanPlay** from its [releases page](https://github.com/zenithblue-oss/panplay/releases/latest). The driver is bundled. The device needs `mali_kbase` (most Android devices with Mali) and Vulkan.
2. Optional: check your device with **PanProbe** from its [releases page](https://github.com/zenithblue-oss/panprobe/releases). A full pass is 49/49 with PanProbe 1.4.0 (reached on Mali-G52, G720, G925 and G1-Ultra with git-34a57998b5, which has the same code apart from default settings, on Mali-G57 with the bundled driver git-521d5e60aa, on G615 with git-7ed9327b9b, and on a Pixel 7 (Mali v10) with git-0fd4d9ddda), and 41/41 with 1.3.2.
3. Other loaders that accept an alternate Vulkan ICD can use the [standalone driver packages](https://github.com/zenithblue-oss/panvk-kbase-android/releases) (Android 10 / API 29 or newer, arm64). Check the checksum in the release notes.

## Usage

- **PanPlay:** add a Windows game or `.exe`, pick a Render API (Auto is fine) and launch.
- **Stores:** PanPlay 1.4.1 can also sign in to GOG, Steam and Epic and download your Windows games. The stores have not approved this, so you use it at your own risk.
- **HUD:** the DXVK HUD and MangoHud are off by default. Switch them on in Settings > Graphics, or for one game on its page under Graphics.
- **Logs:** after a run, share them from the session logs screen.
- **PanProbe:** open it and run all tests. The results show `driverInfo`, so you can confirm which build ran. For automation, see [Development](docs/DEVELOPMENT.md).

## Known issues

- Fallout 4 on the DXVK path shows a black face.
- v11 to v13 with a kbase uAPI below 1.34: a game that nearly fills the memory can hang the GPU (seen in Fallout 4). Driver git-521d5e60aa makes this much less likely, but it can still happen when the phone has no memory left at all. `PANVK_KBASE_TILER_IR=0` in the environment of the game avoids it, but heavy geometry gets slower.
- D3D11 1 % low fps on v11 is below RC4 (an X server stall at high fps).
- Direct3D 12 feature levels 12_0 and 12_1 need driver 27.0.0; 26.3.1 does not offer them. State with git-521d5e60aa:
  - v7, v9 and v11 to v14: our 3D test scenes for 12_0 and 12_1 pass. On v9 they ran with this driver, on v7, v12, v13 and v14 with git-34a57998b5, which has the same code apart from default settings, and on v11 with an earlier build. On v7 (Mali-G52) they are very slow, about 2 and 7 fps.
  - v10: the direct Vulkan tests for 12_1 pass on a Pixel 7 (87 pass, 0 fail) with the earlier build git-0fd4d9ddda. This driver has not run there yet.
  - v6: not run with this driver yet. Earlier 27.0.0 builds passed the direct Vulkan tests there, but rasterizer ordered views (12_1) were wrong through vkd3d-proton. The repair is not tested on v6.
  - 12_2 is not supported by Mali GPUs.
- Small slowdowns in single runs on v6, v7 and v10 PanPlay cubes need an A/B on a second device.
- v15 is not fully supported.

## Building

```sh
./scripts/fetch-mesa.sh
git -C work/mesa worktree add --detach "$PWD/work/mesa-universal" 5a07217f
./scripts/prepare-rc5-tree.sh --mesa "$PWD/work/mesa-universal"
MESA="$PWD/work/mesa-universal" ./scripts/build-android.sh --profile g615-v11-csf
```

The universal v6 to v14 `.so` lands in `dist/android-g615-v11-csf/` (`g615-v11-csf` is only the profile name). For packaging, apps, tests and debugging, see [Development](docs/DEVELOPMENT.md).

## Documentation

| Document | What is in it |
|---|---|
| [Development](docs/DEVELOPMENT.md) | Layout, build, PanProbe, PanPlay, Firebase, debugging |
| [Environment variables](docs/ENVIRONMENT-VARIABLES.md) | Driver knobs and `PANVK_DEBUG` flags |
| [Tested devices](docs/universal/DEVICES.md) | Release runs and tester uploads |
| [Runtime features](docs/RUNTIME-FEATURES.md) | Vulkan features and extensions on Mali-G615 |
| [Mali architectures](docs/MALI-GPU-ARCHITECTURES.md) | GPU generations and support |
| [Kbase profiles](docs/KBASE-PROFILES.md) | Per-GPU build profiles |
| [App compatibility](docs/APP-COMPATIBILITY.md) | Status per application |
| [Architecture](docs/ARCHITECTURE.md) | How the driver stack fits together |
| [Performance progress](docs/PERF-PROGRESS.md) | Benchmark history |
| [Release process](docs/RELEASE.md) | Tags, assets and checklist |
| [Changelog](CHANGELOG.md) | Changes per release |

## License

Mesa code remains under its upstream licenses (see [`LICENSES/`](LICENSES/) and [`NOTICE.md`](NOTICE.md)). Build, patch and test scaffolding in this repository is MIT unless otherwise noted.

## Credits

This project builds on the work of many people. Thank you.

### Driver

- [Mesa](https://gitlab.freedesktop.org/mesa/mesa) / PanVK and Panfrost (MIT): the driver this project patches. Pinned commit in `sources.lock`.
- Arm `mali_kbase` UAPI headers (Linux kernel, GPL-2.0 WITH Linux-syscall-note): vendored, see `NOTICE.md`.
- [wonderkast02/panvk-g720-kbase-csf](https://github.com/wonderkast02/panvk-g720-kbase-csf): CSF / Valhall and 5th Gen reference (kmod backend, CSF lifecycle, AHB, sync, G720 tessellation).
- [LukeValen/panvk-mali-g52](https://github.com/LukeValen/panvk-mali-g52): JM / Bifrost reference.
- [Noysz/panvk-g99-jm](https://github.com/Noysz/panvk-g99-jm) (MIT): JM / Valhall v9 reference. Ported or used as reference in `jm-v9` 003 (multiview/layered, 0042/0048), 007 (resubmit reset, 0072), 008 (async submit events, 0068), 009 (multi-draw indirect, 0044/0039), 010 (robustness2, 0045/0071), 011-013 (XFB, GS and streams, clip/cull, 0060/0063-0066), 014 (tessellation, 0062), 015 (multiViewport, 0066), 016 (queries, 0067) and 018 (per-sample shading and VMR, 0059).
- [FristOneRR-Panvk-Source](https://github.com/FristOneRR-Admin/FristOneRR-Panvk-Source) (Mesa MIT headers): base of the JM kbase submission and v9 JM backend (`jm-v9` 001/002).
- [bmdhacks/malisx2](https://github.com/bmdhacks/malisx2) (MIT): v9 id table (`jm-v9` 021) and kbase JM fixes: atom layout probe, fault propagation, teardown wait (022) and tiler heap commit (023).
- [JimVulkan/mali-panvk](https://github.com/JimVulkan/mali-panvk) (MIT): fill mode reference (`jm-v9` 019).
- Upstream Mesa merge requests [!43414](https://gitlab.freedesktop.org/mesa/mesa/-/merge_requests/43414) (G68 model row), [!37969](https://gitlab.freedesktop.org/mesa/mesa/-/merge_requests/37969) (poly_heap on JM) and [!44535](https://gitlab.freedesktop.org/mesa/mesa/-/merge_requests/44535) (kraid on all Valhall GPUs): v9 references.
- [m8l8th814n-eng/mesa-gs101](https://github.com/m8l8th814n-eng/mesa-gs101): G77/G78 model rows and the G78 transaction elimination finding (facts only, no code; `jm-v9` 021).
- faux123: release notes reporting that cleaning the cache of imported memory before submit fixes black dashes in 32-bit DXVK games (fact only; `jm-v9` 024).
- [nangitagamer777-art/PanVK-kbase](https://github.com/nangitagamer777-art/PanVK-kbase) and [Panvk_Kmod](https://github.com/nangitagamer777-art/Panvk_Kmod): implementation history and secondary reference.
- [GunaCharanTeja/panvk-kbase-android](https://github.com/GunaCharanTeja/panvk-kbase-android) (MIT): the cheap BC3 alpha / BC4 / BC5 endpoint-pair-table encoders and the BC1-to-ETC2 encoder ideas ported (adapted, not copied wholesale) into `csf-v11` 206 for the RC5 bc4 BC mode.
- [leegao/bcn_layer](https://github.com/leegao/bcn_layer) (MIT) with libGPUCounters, and [leegao/mesa-funnymdzz](https://github.com/leegao/mesa-funnymdzz): BCn compatibility and secondary references.
- [Khronos](https://www.khronos.org/) Vulkan headers, registry and [VK-GL-CTS](https://github.com/KhronosGroup/VK-GL-CTS): API definitions and conformance testing.

### PanPlay

- [Winlator](https://github.com/brunodev85/winlator) (LGPL-2.1): built-in X server, renderer and touchpad view (vendored in `apps/panvk-launcher/third_party/winlator`).
- [ZeroFG](https://github.com/ZeroFGLabs/ZeroFG) (Apache-2.0): frame generation in PanPlay (vendored in `apps/panvk-launcher/third_party/zerofg`).
- [Wine](https://gitlab.winehq.org/wine/wine) (LGPL-2.1-or-later) and Valve's [Proton](https://github.com/ValveSoftware/Proton), via the [GameNative proton-wine](https://github.com/GameNative/proton-wine) arm64ec build. Wine 11.19 `d3dcompiler_43` / `wined3d` (with vkd3d-shader) as the HLSL compiler fix.
- [GameNative](https://github.com/GameNative): `imagefs_bionic` Android userland for Wine.
- [FEX-Emu](https://github.com/FEX-Emu/FEX) (MIT): x86 / x86-64 emulation (ARM64EC and WoW64).
- [DXVK](https://github.com/doitsujin/dxvk) (Zlib): Direct3D 8/9/10/11 to Vulkan.
- [vkd3d-proton](https://github.com/HansKristian-Work/vkd3d-proton) (LGPL-2.1): Direct3D 12 to Vulkan.
- [cnc-ddraw](https://github.com/FunkyFr3sh/cnc-ddraw) (MIT): DirectDraw renderer for old games.
- Microsoft Foundation Classes 14.44.35211.0 (`mfc140.dll`, `mfc140u.dll`, `mfc140enu.dll` from the Visual C++ Redistributable): copyright Microsoft, under Microsoft's own terms, not MIT.
- [llvm-mingw](https://github.com/mstorsjo/llvm-mingw): Windows cross toolchain for FEX, DXVK and vkd3d-proton.
- [Apache Commons Compress](https://commons.apache.org/proper/commons-compress/) (Apache-2.0), [XZ for Java](https://tukaani.org/xz/java.html) (0BSD) and [zstd-jni](https://github.com/luben/zstd-jni) (BSD-2-Clause): archive unpacking.

### PanProbe and both apps

- [Android Jetpack / AndroidX and Jetpack Compose](https://developer.android.com/jetpack) (Apache-2.0): app UI.
- Android NDK and the Vulkan loader on Android: native test runner and Vulkan info.

Full license notices: `NOTICE.md`, `LICENSES/` and `apps/panvk-launcher/app/src/main/assets/components-NOTICE.txt`.
