# PanPlay 1.4.1

Windows games on Android through Wine, DXVK and vkd3d-proton, on the Mesa PanVK driver for Mali GPUs.

**Everybody with 1.4.0 should update:** this version closes three security holes, see below.

Bundled driver: [Mesa PanVK 27.0.0](https://github.com/zenithblue-oss/panvk-kbase-android/releases/tag/panvk-kbase-v27.0.0), `git-521d5e60aa`, the same as in 1.4.0.

<table>
<tr>
<td align="center" colspan="3"><a href="https://ko-fi.com/zenithblue"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/kofi-logo-512.png" width="72" alt="Ko-fi icon"></a><br><a href="https://ko-fi.com/zenithblue"><img src="https://img.shields.io/badge/Ko--fi-Support-FF5E5B?style=for-the-badge&logo=kofi&logoColor=white" alt="Support this project on Ko-fi"></a><br><sub>Support this project</sub></td>
</tr>
<tr>
<td align="center" width="33%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.1/panplay-first-start.png"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.1/panplay-first-start.png" width="260" alt="First-start pages: language"></a><br><sub>First-start pages: language</sub></td>
<td align="center" width="33%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.1/panplay-arabic.jpg"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.1/panplay-arabic.jpg" width="260" alt="Games page in Arabic"></a><br><sub>Games page in Arabic</sub></td>
<td align="center" width="33%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.1/panplay-data-files.png"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.1/panplay-data-files.png" width="260" alt="Data files outside the swap"></a><br><sub>Data files outside the swap</sub></td>
</tr>
<tr>
<td align="center" width="33%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.1/panplay-less-memory.png"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.1/panplay-less-memory.png" width="260" alt="Use less memory"></a><br><sub>Use less memory</sub></td>
<td align="center" width="33%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.1/panplay-overlay.jpg"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.1/panplay-overlay.jpg" width="260" alt="Performance overlay with swap"></a><br><sub>Performance overlay with swap</sub></td>
<td align="center" width="33%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.1/panplay-menu.jpg"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.1/panplay-menu.jpg" width="260" alt="In-game menu"></a><br><sub>In-game menu</sub></td>
</tr>
</table>

## What is new since 1.4.0

- **Steam games without the Steam window:** games that need Steam start with Valve's own files and no window, which is faster and uses less memory. PanPlay asks you once before it gives your Steam sign-in to these files on your device.
- **14 more languages:** Arabic, Chinese (simplified and traditional), French, German, Hindi, Indonesian, Japanese, Korean, Portuguese (Brazil), Russian, Spanish, Turkish and Vietnamese.
- **First-start pages:** a new installation leads you through the language, the set-up and the permissions.
- **Data files outside the swap:** a new switch on the page of each game. It means less swap for games that read their data in large pieces. It is on by default for Fallout 4 and for games above 10 GB, and your own choice wins.
- **Use less memory:** a new switch in Settings, General, off by default. The in-game menu loses its blur, and Android enlarges the picture instead of PanPlay.
- **Performance overlay:** stays in its place under the touch controls, and also shows the swap of the phone.
- **Message about new versions:** PanPlay tells you when a newer version is out, and shows what has changed. For this it asks GitHub at most once a day. You can switch it off in Settings, General.
- **Security:** another app on the phone could start a Windows program in PanPlay, change where logs are uploaded (only to an address on the phone itself), or start the test mode with a foreign driver file. All three are closed.

**[Complete changelog](https://github.com/zenithblue-oss/panvk-kbase-android/blob/main/CHANGELOG.md)**

## Good to know

- **Steam without its window:** Valve does not support this way and could limit your account. Online games with anti-cheat may refuse to run and could ban you. Cloud saves are not synchronized; for them, choose Steam's normal window on the page of the game. Steam keeps its own copy of the sign-in in PanPlay's private storage, only weakly encrypted; signing out of Steam in PanPlay deletes it.
- **Stores:** PanPlay is not made or approved by Valve, Epic or GOG. You use the stores at your own risk.
- **Languages:** the translations are made by a machine, and no native speaker has read them. Some words may be wrong. PanPlay follows the language of the phone; choose another one in Settings, General.
- **Data files outside the swap:** many Unreal games unpack their data and gain nothing.
- **Data files outside the swap, tests:** a 25 GB game (Resident Evil 2, Direct3D 12) ran with it on one phone without a problem, but that game hardly used it. We have not measured a gain with a large game. If a game has problems, turn the switch off.
- **Use less memory:** measured with one game each on one tablet and one phone, PanPlay itself needed about 35 to 50 MB less. In the run on the tablet, the game had about 4 % fewer FPS.
- **Security:** the three fixes are checked in the code, with automatic tests, and by trying them on one tablet.

## Install

Install `PanPlay-v1.4.1.apk` over 1.4.0 (Android 10 or newer, arm64). Games and containers stay.

| file | sha256 |
|---|---|
| `PanPlay-v1.4.1.apk` | `e6e71d2ce03e028b6134878287290a1f37ae98b0858b081535162f2882d69cbb` |
