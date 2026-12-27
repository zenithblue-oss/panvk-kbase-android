# PanPlay 1.4.0

Windows games on Android through Wine, DXVK and vkd3d-proton, on the Mesa PanVK driver for Mali GPUs.

Bundled driver: [Mesa PanVK 27.0.0](https://github.com/zenithblue-oss/panvk-kbase-android/releases/tag/panvk-kbase-v27.0.0), `git-521d5e60aa`. Its changes, tested GPUs and known issues are in the driver release.

<table>
<tr>
<td align="center" colspan="3"><a href="https://ko-fi.com/zenithblue"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/kofi-logo-512.png" width="72" alt="Ko-fi icon"></a><br><a href="https://ko-fi.com/zenithblue"><img src="https://img.shields.io/badge/Ko--fi-Support-FF5E5B?style=for-the-badge&logo=kofi&logoColor=white" alt="Support this project on Ko-fi"></a><br><sub>Support this project</sub></td>
</tr>
<tr>
<td align="center" width="33%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-stores.png"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-stores.png" width="260" alt="Stores: Steam, GOG, Epic *"></a><br><sub>Stores: Steam, GOG, Epic *</sub></td>
<td align="center" width="33%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-download.png"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-download.png" width="260" alt="Download in the notification *"></a><br><sub>Download in the notification *</sub></td>
<td align="center" width="33%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-test-page.png"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-test-page.png" width="260" alt="Page of a game or test"></a><br><sub>Page of a game or test</sub></td>
</tr>
<tr>
<td align="center" width="33%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-in-game-menu.jpg"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-in-game-menu.jpg" width="260" alt="In-game menu: touch controls"></a><br><sub>In-game menu: touch controls</sub></td>
<td align="center" width="33%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-frame-generation.jpg"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-frame-generation.jpg" width="260" alt="In-game menu: FPS limit and frame generation"></a><br><sub>In-game menu: FPS limit and frame generation</sub></td>
<td align="center" width="33%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-fps-counter.jpg"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-fps-counter.jpg" width="260" alt="Touch layout and MangoHud FPS"></a><br><sub>Touch layout and MangoHud FPS</sub></td>
</tr>
<tr>
<td align="center" width="33%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-players.png"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-players.png" width="260" alt="Settings: up to four players"></a><br><sub>Settings: up to four players</sub></td>
<td align="center" width="33%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-performance.png"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-performance.png" width="260" alt="Performance of the last session"></a><br><sub>Performance of the last session</sub></td>
<td align="center" width="33%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-test-folder.png"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-test-folder.png" width="260" alt="Built-in DirectX tests"></a><br><sub>Built-in DirectX tests</sub></td>
</tr>
</table>

\* Demo data: the games and numbers are made up. All pictures are from test builds of 1.4.0.

## What is new since 1.3.1

- **Steam, Epic and GOG:** sign in, download your Windows games and start them from the Games page.
- **Frame generation (experimental):** 2x to 4x as many pictures, in Fast, Balanced or High quality, off by default.
- **In-game menu:** a compact panel with an FPS slider, display, controls and performance.
- **Performance overlay:** FPS with a graph, CPU, RAM, GPU load and battery temperature with every graphics API.
- **Game requirements:** installs .NET (Wine Mono), OpenAL, PhysX, Visual C++ and DirectX files from their makers.
- **Up to four players,** and touch layouts that you can edit, import and export.
- **New look:** search and list view, a page for each game, settings with tabs, and pages for the start and the end of a game.
- **Component versions:** choose DXVK, vkd3d-proton, FEX, Box64 and Proton for all games or for one.
- **DirectX tests:** 3D scenes for Direct3D 8 to 12_2.
- **Fixed:** Ren'Py and OpenGL games that did not start, lost clicks and keys, a black picture, damaged Windows files, and more.

**[All new things in detail](https://github.com/zenithblue-oss/panvk-kbase-android/blob/main/docs/releases/panplay-1.4.0-details.md#what-is-new-in-detail)** · **[Complete changelog](https://github.com/zenithblue-oss/panvk-kbase-android/blob/main/CHANGELOG.md)**

## Good to know

- **Stores:** PanPlay is not made or approved by Valve, Epic or GOG. They could limit your account, so you use the stores at your own risk.
- **Frame generation** is experimental and can show ghosting, most of all at a low frame rate.
- **[Tested](https://github.com/zenithblue-oss/panvk-kbase-android/blob/main/docs/releases/panplay-1.4.0-details.md#tested)** on Mali v7, v9 and v11 to v14, most of it with test builds. **[Known issues](https://github.com/zenithblue-oss/panvk-kbase-android/blob/main/docs/releases/panplay-1.4.0-details.md#known-issues)**

## Coming next

Planned, without a date: FSR upscaling and use of the NPU (both still in research), older GOG games, and a texture size setting for each game.

## Install

Install `PanPlay-v1.4.0.apk` over 1.3.1 (Android 10 or newer, arm64). Games and containers stay.

| file | sha256 |
|---|---|
| `PanPlay-v1.4.0.apk` | `0e0dbcea6401eae30eef34e5e7b4b78dd1aa3b20a8b6144b95cc841f9c640435` |

---

Merry Christmas and a Happy New Year, and thank you to everyone who tests on their own devices!

![Merry Christmas and Happy New Year from PanVK](https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/merry-christmas.gif)
