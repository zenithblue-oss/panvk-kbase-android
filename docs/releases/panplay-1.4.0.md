# PanPlay 1.4.0

Windows games on Android through Wine, DXVK and vkd3d-proton, on the Mesa PanVK driver for Mali GPUs.

Bundled driver: [Mesa PanVK 27.0.0](https://github.com/zenithblue-oss/panvk-kbase-android/releases/tag/panvk-kbase-v27.0.0), `git-fd636af89c`. Its changes, tested GPUs and known issues are in the driver release.

<table>
<tr>
<td align="center" width="33%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-stores.png"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-stores.png" width="260" alt="Stores: Steam, GOG, Epic *"></a><br><sub>Stores: Steam, GOG, Epic *</sub></td>
<td align="center" width="33%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-download.png"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-download.png" width="260" alt="Download in the notification *"></a><br><sub>Download in the notification *</sub></td>
<td align="center" width="33%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-test-page.png"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-test-page.png" width="260" alt="Page of a game or test"></a><br><sub>Page of a game or test</sub></td>
</tr>
<tr>
<td align="center" width="33%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-in-game-menu.jpg"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-in-game-menu.jpg" width="260" alt="In-game menu: touch controls"></a><br><sub>In-game menu: touch controls</sub></td>
<td align="center" width="33%"><a href="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-fps-limit.jpg"><img src="https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/panplay-fps-limit.jpg" width="260" alt="In-game menu: FPS limit"></a><br><sub>In-game menu: FPS limit</sub></td>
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

- **GOG, Steam and Epic:** each store has its own page. Sign in, see the Windows games that you own, download them and start them from the Games page.
  - **Downloads** run in a queue that you can pause and continue. A download that was interrupted goes on where it stopped.
  - **Sign-in:** for GOG and Epic on the store's own page; for Steam with a QR code in the Steam app, or with name and password. PanPlay does not keep your password.
  - **Steam client:** Valve's own Windows program can be installed too. Games that need Steam's functions or protection start through it.
- **In-game menu:** a new panel beside the game for FPS limit, display, controls, performance and session. The new performance overlay shows FPS with a graph, CPU, RAM, GPU load and battery temperature in one row, with every graphics API.
- **Up to four players:** each controller is an Xbox controller of its own, with its own vibration.
- **Touch controls:** edit, import and export layouts, for all games or per game.
- **New look:** search and list view for the games, a page for each game with its play time, and settings with tabs and a search.
- **Component versions:** choose DXVK, vkd3d-proton, FEX, Box64 and Proton for all games or per game, and download other versions. FEX 2611.1 and Box64 0.4.5-2 are built in.
- **Damaged Windows files** can be repaired in place. PanPlay no longer deletes a used container.
- **Loading and exit pages** show what a start or a stop is doing, with the art of the game for store games. A notification leads back to the game, and each run has a log summary in plain words.
- **GPU shown to games:** Direct3D and OpenGL games see an NVIDIA GeForce GT 1030 with 2 GB, so that they do not choose settings that are too high. You can change it.
- **DirectX tests:** 3D scenes for Direct3D 8 to 12_2, in folders by DirectX version. The DXVK HUD and MangoHud are now off by default.
- **Fixed:** Ren'Py and other OpenGL games that did not start, hangs at the start with the Xbox pad layout, lost clicks and keys, and a black picture after Android recreated the game screen. The log no longer records the keys pressed in games.

[Complete changelog](https://github.com/zenithblue-oss/panvk-kbase-android/blob/main/CHANGELOG.md)

## Tested

PanPlay's built-in tests ran with test builds of 1.4.0 on Mali v7 (G52), v9 (G57), v11 (G615), v12 (G720), v13 (G925) and v14 (G1-Ultra), with only known failures.

## Known issues

- **Stores:** PanPlay is not made or approved by GOG, Valve or Epic. Their terms do not allow every program to do this, and they could block the sign-in or limit your account. You use it at your own risk, and PanPlay cannot help you with that.
- Some Epic games need your approval on a page of Epic. PanPlay asks before it opens that page in your browser.
- GOG games in an older format cannot be installed yet. Games with anti-cheat may not start, and online play could get you banned.
- The check `SECOND_SO_STREAM` of the Direct3D 11 test scene fails. The cause is not proven.
- Feature level 12_2 is not supported by Mali GPUs, so its test ends as failed.

## Install

Install `PanPlay-v1.4.0.apk` over 1.3.1 (Android 10 or newer, arm64). Games and containers stay.

| file | sha256 |
|---|---|
| `PanPlay-v1.4.0.apk` | to be added with the final build |

---

Merry Christmas, and have fun with your games!

![Merry Christmas from PanVK](https://raw.githubusercontent.com/zenithblue-oss/panvk-kbase-android/main/docs/releases/1.4.0/merry-christmas.gif)
