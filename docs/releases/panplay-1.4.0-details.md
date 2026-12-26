# PanPlay 1.4.0: details

More about the [release notes](panplay-1.4.0.md): the new things in detail, the tests and the known issues. Every change is in the [changelog](../../CHANGELOG.md).

## What is new in detail

- **Steam, Epic and GOG:** each store has its own page. Sign in, see the Windows games that you own, download them and start them from the Games page.
  - **Downloads** run in a queue that you can pause and continue. A download that was interrupted goes on where it stopped.
  - **Sign-in:** for Steam with a QR code in the Steam app, or with name and password; for Epic and GOG on the store's own page. PanPlay does not keep your password.
  - **Steam client:** Valve's own Windows program can be installed too. Games that need Steam's functions or protection start through it.
- **Frame generation (experimental):** PanPlay can show extra frames between the real ones, 2x, 3x or 4x, so that motion looks smoother. Switch it in the in-game menu while you play. It is off by default and saved for each game.
  - Choose Fast, Balanced or High quality, also while you play.
  - The overlay shows both numbers: the real FPS and the shown FPS.
  - It uses ZeroFG 1.3.0 (Apache-2.0) on the phone's own Vulkan driver, which must support Vulkan 1.3. It does not depend on PanVK.
  - What it was tried on is under [Tested](#tested), its limits are under [Known issues](#known-issues).
- **In-game menu:** a new, compact panel beside the game for FPS limit, display, controls, performance and session, with one row for each setting. The FPS limit is one slider up to 120, with marks at 30 and 60.
- **Performance overlay:** FPS with a graph, CPU, RAM, GPU load and battery temperature in one row at the bottom, with every graphics API.
- **Game requirements:** a new page installs .NET (Wine Mono), OpenAL, PhysX, Visual C++ 2005 to 2022 and the DirectX files of June 2010 into the container that you choose. They come from the makers' own servers, and you see the licence first. Not tested with many games yet.
- **Missing DLL:** when a program ends because of a missing DLL, PanPlay now names it.
- **Up to four players:** each controller is an Xbox controller of its own, with its own vibration.
- **Touch controls:** edit, import and export layouts, for all games or per game.
- **New look:** search and list view for the games, a page for each game with its play time, and settings with tabs and a search.
- **Component versions:** choose DXVK, vkd3d-proton, FEX, Box64 and Proton for all games or per game, and download other versions. FEX 2611.1 and Box64 0.4.5-2 are built in.
- **Damaged Windows files** can be repaired in place. PanPlay no longer deletes a used container.
- **Loading and exit pages** show what a start or a stop is doing, with the art of the game for store games. A notification leads back to the game, and each run has a log summary in plain words.
- **GPU shown to games:** Direct3D and OpenGL games see an NVIDIA GeForce GT 1030 with 2 GB, so that they do not choose settings that are too high. You can change it.
- **DirectX tests:** 3D scenes for Direct3D 8 to 12_2, in folders by DirectX version. The Direct3D 11 scene now judges compressed BC6H and BC7 textures by limits. The DXVK HUD and MangoHud are off by default.
- **Fixed:** Ren'Py and other OpenGL games that did not start, hangs at the start with the Xbox pad layout, lost clicks and keys, and a black picture after Android recreated the game screen. The log no longer records the keys pressed in games.
- **Also fixed:** the controller settings hung with an Xbox controller, a store download gave up after five drops although it moved on, a request of a game's launcher could end the app, and "Keyboard" in the in-game menu did not open it.

## Tested

PanPlay's built-in tests ran with test builds of 1.4.0 on Mali v7 (G52), v12 (G720), v13 (G925) and v14 (G1-Ultra) with driver `git-34a57998b5`, and on v9 (G57) and v11 (G615) with earlier builds. They show only known failures. On v7 a few tests did not run. This release has `git-521d5e60aa`, the same code apart from the default settings for each GPU generation. A short check with it on v9 (G57) showed no new failure.

Frame generation was tried on Mali-G57 with the built-in 3D scenes, and in games on a POCO X6 Pro (Mali-G615). One of them was Fallout 4, from about 15 to 30 FPS: with High there was less ghosting than with Fast.

## Known issues

- **Frame generation:** moving objects can show ghosting and blurred edges. It is stronger at a low real frame rate, so frame generation looks best from about 30 real FPS on. A better quality lowers the ghosting, but does not remove it. When the game gets too slow, PanPlay goes to a lower quality by itself, and then turns frame generation off. It also adds a little delay to the controls. Weak GPUs such as Mali-G57 are too slow for it in games that already fill the GPU.
- **Stores:** PanPlay is not made or approved by Valve, Epic or GOG. Their terms do not allow every program to do this, and they could block the sign-in or limit your account. You use it at your own risk, and PanPlay cannot help you with that.
- Some Epic games need your approval on a page of Epic. PanPlay asks in a small panel before it opens that page in your browser.
- GOG games in an older format cannot be installed yet. Games with anti-cheat may not start, and online play could get you banned.
- The check `SECOND_SO_STREAM` of the Direct3D 11 test scene fails. The cause is not proven.
- Feature level 12_2 is not supported by Mali GPUs, so its test ends as failed.

## Coming next

Planned, without a date:

- Upscaling with FSR in games on Mali GPUs, and use of the NPU in phones with Mali. We are still researching both, and nobody knows yet what works.
- GOG games in the older format.
- A texture size setting for each game. It needs support in the driver.
- Wine's own DirectX tests.
