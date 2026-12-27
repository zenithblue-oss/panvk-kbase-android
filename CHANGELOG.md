# Changelog

## PanPlay 1.4.1

- **Security:** three ways for another app on the phone to use PanPlay are closed: starting a Windows program in it, changing where logs are
  uploaded (only to an address on the phone itself), and starting its test mode with a foreign driver file. Everybody with 1.4.0 should update.
- **Steam games without Steam's window:** a game that needs Steam now starts with Valve's own files and no window, which is faster and uses
  less memory. Valve does not support this way, and cloud saves are missing: they need Steam's normal window. PanPlay asks once, directly
  after the sign-in, before it gives your sign-in to Valve's files on the device. The page of the game has a choice for the normal window.
- **Steam page:** sign in, install, play. "Install" also loads Valve's own Steam files when a game needs them. The start modes and Steam's
  normal window are in the menu of the page, under "Advanced".
- **Valve's Steam program:** Proton no longer looks for a Steam outside the Windows files, which could end Steam soon after its start. When Steam closes by itself, PanPlay says so.
- **Settings of a game that starts through Steam:** those that PanPlay knows for a game, such as Fallout 4, now also apply then.
- **Sign out of Steam:** also deletes the sign-ins that Steam itself has kept in the Windows files. They are no longer in Android's backup.
- **14 more languages:** Arabic, Chinese (simplified and traditional), French, German, Hindi, Indonesian, Japanese, Korean, Portuguese (Brazil),
  Russian, Spanish, Turkish and Vietnamese, in Settings, General. They are made by a machine, and no native speaker has read them.
- **First start:** a new installation begins with pages for the language, the set-up, and the access to files and notifications. The set-up checks the free
  space first and says what it is doing. Settings, General shows the pages again.
- **Data files outside the swap:** a switch on the page Graphics of every game, on by default for Fallout 4 and for games above 10 GB. Your own
  choice wins. It helps only games that read their data in large pieces and keep it in memory. The performance report shows how much it was.
- **Use less memory:** a switch in Settings, General, off by default. The menu over a game gets a plain background without blur, and
  Android enlarges the picture of the game instead of PanPlay, so it can look a little softer or sharper and cost some FPS.
- **Message about new versions:** PanPlay asks GitHub at most once a day for a newer version of itself and shows its changelog, with a button to the
  download page. A switch in Settings, General turns it off, and "Check for updates" on the About page asks at once.
- **Memory:** the cover pictures of store games leave the memory when a game starts, and Windows that are drawn once have one buffer in place of three.
- **Fallout 4 on Mali-G615 and G715:** small compressed textures take as much memory as on a PC. The page of the game has a choice for it.
- **Performance overlay:** shows how much swap the phone uses, beside the RAM of the game. The row stays at its chosen place, under the touch controls. The performance report shows the highest value.
- **"Epic needs your approval":** the question waits until the in-game menu and the question about stopping the game are closed.
- **Uninstalling a store game:** the three buttons of the question are one below the other, so their texts no longer run out of the window.

## PanPlay 1.4.0 and PanProbe 1.4.0

### PanPlay 1.4.0 (versionCode 46)

- **Stores:** GOG, Steam and Epic each have a page of their own, behind the card "Stores" on the Games page. After the sign-in, the page lists
  the Windows games of your account, with a search and a filter. You can install a game there, check its files and uninstall it.
  An installed game is also on the Games page and starts from there, or from the page of its store.
- **Sign-in to a store:** for GOG and Epic on the store's own page in the app. For Steam with a QR code in the Steam app, or with name and
  password, which goes only to Steam. PanPlay does not keep a password. It keeps a sign-in key, encrypted, on the device.
- **Store downloads:** the games load one after another in a queue, on a page and with a notification of their own. You can pause and continue
  each download, and one that was interrupted goes on where it stopped. PanPlay loads games only over Wi-Fi, unless you change that.
- **Valve's own Steam program:** it can be installed from the Steam page. Steam games that need Steam's functions or its protection start
  through it, after you have signed in there too.
- **Component versions:** DXVK, vkd3d-proton, FEX, Box64 and Proton can be chosen for all games and per game. A page in Components
  downloads other versions from their GitHub releases. PanPlay's own builds stay the default. Each chosen Proton version has its
  own Windows files and shares the saves in the user folders.
- **Damaged Windows files:** PanPlay offers to repair the Wine container in place, or to make new Windows files. Saves and settings
  in Documents and AppData come along; the rest stays in a folder `old-N` of the container. PanPlay no longer deletes a used container.
- **Game requirements:** a page in Settings > Wine, also on the page of a game under Compatibility. It loads .NET (Wine Mono), OpenAL, PhysX,
  Visual C++ 2005 to 2022 and the DirectX files of June 2010 from the makers' own servers, checks them, and installs them into the Windows files
  that you choose. You see the maker's license first. Nothing changes for containers without them, and each one that replaces a file of Proton
  has a switch to turn it off again. They have not been tested with many games yet.
- **Missing Windows files:** when a game ends with exit code 53 and the log names a missing DLL, PanPlay says which one, with a button to that page.
- **Bundled components:** FEX 2611.1 (was 2609.1), Box64 0.4.5-2 (was 0.4.5). DXVK stays at 3.1.1-5.
- **Touch controls:** layouts can be edited, imported and exported, for all games and per game. Keyboard and mouse is the default.
  Game rumble can vibrate the phone.
- **In-game menu:** a new panel beside the game with the pages Quick, Display, Controls, Performance and Session. It shows the live FPS,
  can show and hide MangoHud, and can fill the screen. Each setting is one short row with a switch, a choice or a button. It is frosted glass over the game.
  Its switch "Performance overlay" shows one low row, at the bottom center or at five other places, for every game and graphics API: the FPS, the CPU and RAM that the game and
  Wine use, the GPU load, the battery temperature, and a graph of the FPS of the last minute. Without a GPU load from the driver, that value
  is left out. At the top of the menu is the cover of a store game.
- **Frame generation (experimental):** the in-game menu can show 2x, 3x or 4x as many pictures with ZeroFG, in the quality Fast, Balanced or High.
  It is off by default and saved for each game. It needs a phone with Vulkan 1.3 and adds some delay to the controls; when it is too slow for the game, PanPlay lowers the quality, then turns it off.
- **Up to four players:** each controller is an Xbox controller of its own in the game, with its own vibration. Settings > Controller shows
  the four players, and there you can assign, swap and remove controllers and the touch controls. The in-game menu shows the players too.
  Before, all controllers were player 1.
- **Games page:** a search field, and a switch between grid and list. The app remembers the choice.
- **Game page:** a tap on a game opens a page with Play and its statistics, such as the play time (counted from this version on). The
  settings of the game are on pages of their own and are saved at once.
- **Settings:** the bar at the bottom is gone. The app opens with the games, and its top bar has buttons for downloads and settings.
  The top bar is frosted glass: the page scrolls below it.
  The settings have tabs for drivers, components, controller, graphics, Wine, logs and general, a search over all of them, and new tabs
  About and License.
- **FPS limit:** it can be changed while the game runs, and it also works for OpenGL games. It is one slider up to 120 FPS,
  with marks at 30 and 60, in the menu and on the page of the game.
- **Overlays:** the DXVK HUD and MangoHud are off by default, for games and built-in tests. If you changed one of their settings before,
  your setting stays. Switch them on in Settings > Graphics, or for one game on its page under Graphics. Performance reports work without them.
- **GPU shown to games:** Direct3D and OpenGL games are now told that the graphics card is an NVIDIA GeForce GT 1030 with 2 GB, so that they
  do not choose settings that are too high. Settings > Graphics and the page of a game offer other cards, the memory, and the device's own GPU.
  It does not change the speed, and a game that has already saved its settings keeps them. Vulkan games still see the device's own GPU.
- **Bundled driver:** Mesa PanVK 27.0.0-devel (git-521d5e60aa), was 26.3.0-devel. Its changes are in the part "Driver" below.
- **Tests:** a 3D scene each for Direct3D 8, 9, 10 and 11 that checks 36 to 50 features (ARM64EC only), more D3D12 tests for 12_0, 12_1 and 12_2, and the Bindless Sponza test as a download.
- **Test folders:** the built-in tests are grouped by DirectX version, with one folder per test. A folder shows all variants of the test
  (x86, x64, ARM64EC) and the last result of each.
- **vkd3d-proton 3.0.1-452-2:** the same commit as before (22307558). The ARM64EC build uses coherent memory for readback heaps, so
  that a program does not read old data from the CPU cache.
- **Running game:** a notification shows the game, its running time, the container, the graphics driver and the DirectX or OpenGL versions, with
  "Return to game" and "Stop game". It also keeps the game alive in the background. Swiping PanPlay away stops the game.
- **Start and end of a game:** a page shows what the start is doing until the game has its first picture, and one shows how it ends. The session
  logs follow without the Games page in between. For store games the art of the game fills the background of both pages. With Gaming mode
  on, a crash is explained there, with a button for the logs.
- **Session logs:** a list of the runs per game. Each run has a summary in plain words, its errors and warnings (repeated ones once), its files
  and its settings. The log viewer has a search, filters and line numbers, and reads large files in parts. A run can be deleted.
- **Backup:** logs and session reports are no longer part of Android's backup.
- Fixed: with Render API "Auto", Ren'Py games and games that use OpenGL through their own DLLs did not start. They now get OpenGL.
- Fixed: games with the Xbox pad layout sometimes hung at the start and never appeared.
- Fixed: clicks and keys that did not reach games with raw input or a clipped cursor.
- Fixed: a game that opens a web page at its start got an empty browser window over it. Web pages that games open are now only noted in the
  log, apart from the approval page of a store (see the known issues).
- Fixed: the session log of a game with a small starter, as many Epic games have, ended with the starter. It now goes on until the game ends.
- Fixed: the CPU and RAM in performance reports left out a game that was started by another program.
- Fixed: a black picture after Android recreated the game screen.
- Fixed: PanPlay crashed when a game was started within about a second after "Stop game".
- Fixed: deleting in Android's Files app followed links into Download and the shared storage.
- Fixed: PanPlay's log recorded the keys pressed in games, and session reports included it. Keys are no longer recorded, and the old logs are deleted at the first start.
- Fixed: a game that crashed or lost the GPU was shown as ended normally when a launcher had started it. The page now says that it ended unexpectedly.
- Fixed: the session logs page could cover the next game, cut its buttons on narrow screens, and counted only the launcher of some games as the duration.
- Fixed: PanPlay crashed when the options of Fallout 4's launcher were opened. A faulty request of a Windows program no longer ends the app.
- Fixed: "Keyboard" (Show keyboard) in the in-game menu opened the keyboard, but it closed again at once.
- Fixed: "Explorer" in the Wine tools closed by itself after a few seconds. It now opens a window with the files of drive C and stays open.
- Fixed: the Direct3D 11 test scene showed `BC6H_AND_BC7` as failed on Mali GPUs, where the driver stores these textures smaller on purpose. It now judges them by limits.
- Fixed: a large download on weak Wi-Fi gave up after five interruptions, although it moved on between them.
- **Support:** Settings > About has a link to ko-fi.com/zenithblue.
- **Picture:** the EGL present path uses three buffers per window and a GPU fence, to prevent shifted lines on some phones.

### PanProbe 1.4.0 (versionCode 22)

- **Bundled driver:** Mesa PanVK 27.0.0-devel (git-521d5e60aa), was 26.3.0-devel. Its changes are in the part "Driver" below.
- 49 tests (1.3.2 had 41): new are `upstream_port`, `dx12_fl12_phase0`, `s0_gpu_sparse_gate`, `dx12_fl12_sparse_shadow`,
  `fl12_0_exec`, `fl12_1_exec`, `sparse_alias` and `wait_latency`. A full game loop leaves out `wait_latency`.
- **Quick run:** all tests with short budgets. The results are marked as quick.
- Performance tests also report CPU and GPU time per frame, the present thread, temperature and clocks.
- A bundled driver that is not the pinned release is shown with the version it reports itself, and as "not the pinned release". The
  update check compares with that version, and the shared results say whether the driver matches the pin.
- Fixed: `swapchain_lifecycle` kept the first driver when another one was chosen; logs of finished tests were lost when a game loop
  run hung.
- `tests/panprobe/verify_zip.py` checks a result zip against the app's own test list and the SHA-256 values in its manifest, and
  can check for one driver (`--driver`).
- **Support:** the Driver page has a link to ko-fi.com/zenithblue at its end.

### Known issues of PanPlay 1.4.0

- **Stores, your account:** PanPlay is not made or approved by GOG, Valve or Epic. Their terms do not allow every program to do this, and
  they could block the sign-in or limit your account. You use the stores at your own risk, and PanPlay cannot help you with that.
- **GOG:** games in an older GOG format cannot be installed yet. You can download the offline installer from gog.com and start it with "Add game".
- **Epic:** some games need your approval on a page of Epic. PanPlay asks before it opens that page in your browser.
- **Anti-cheat:** games with an anti-cheat program may not start, and online play could get you banned.
- **Frame generation:** moving objects can show ghosting and blurred edges. A better quality lowers this, but does not remove it.
- **DLC:** PanPlay downloads only the game itself, without its DLC.
- **Second stream output stream:** the check `SECOND_SO_STREAM` of the Direct3D 11 test scene fails. The cause is not proven.
- **Feature level 12_2:** Mali GPUs do not support it, so its test ends as failed.

### Driver: Mesa PanVK 27.0.0-devel (git-521d5e60aa)

The [complete changelog of the driver](https://github.com/zenithblue-oss/panvk-kbase-android/blob/main/docs/releases/v27.0.0-driver-changelog.md) lists every patch.

Changed since git-c2bb995fb9:

- **Less memory for Direct3D 12 textures:** on Mali v7, v9 and v11 to v14, compressed (BC) textures that a game places in memory itself
  now take a smaller, slightly lossy form too. On a Mali-G615, a BC1 texture of 2048x2048 with mips takes 5.3 instead of 10.7 MB, and BC5
  10.7 instead of 16.6 MB. Mali v6 and v10 keep the larger, more exact form, because the smaller one has not run there.
- **Less memory for BC6H (HDR) textures** without a sign: a quarter on Mali v11 to v14, for textures from 64 KiB on, and less than half on v7
  and v9. Both forms are slightly lossy.
- **Mali v7 and v9:** a draw that reads what the draw before has written now waits for it. Without this, 24 of 33 test cases gave wrong
  pictures. v6 has the change too, but it has not run there.
- **Compute on Mali v6, v7 and v9:** indirect dispatches with shared memory run as many groups at once as direct ones. On a Mali-G57 our
  test is 4.6 times as fast. Not run on v6, and not compared on v7.
- **Compute on Mali v10 and later:** the shared memory of finished dispatches is used again. The saving is not measured.

Fixed since git-0fd4d9ddda:

- **Mali v6 (Mali-G71 and Mali-G72):** a draw that writes no color but writes memory with early depth tests no longer loses these writes.
  Seen in a Direct3D 11 test on a Mali-G72. Games that use this for hair, transparency or lighting could miss these effects.

Changed in git-0fd4d9ddda, since git-fd636af89c:

- **Mali v11, v12 and v13 with a kernel interface (kbase uAPI) below 1.34:** the driver renews its tiler heap every 2048 render passes.
  This makes a GPU hang in games with nearly full memory much less likely. The hang was seen in Fallout 4 on a Mali-G615. Its cause is
  not known. `PANVK_KBASE_HEAP_RENEW_PASSES=0` turns the renewal off.
- The driver's log shows the renewals, and the state of the tiler heap when the GPU hangs.

Fixed in git-fd636af89c, since git-7ed9327b9b:

- **Old memory interface of the kernel (ION):** 32-bit Direct3D 8 and 9 programs no longer crash at the start on phones where the
  kernel lists this interface but gives no memory through it. Seen on the Galaxy A05 (Mali-G52). Older drivers had this fault too; for
  Direct3D 9 it is confirmed with 26.3.1.
- **Mali v6 and v7:** draws whose size only the GPU knows are much cheaper with a geometry shader. The Direct3D 10 test scene runs at
  about 6 instead of 2.7 fps on the Galaxy A05. Not run on v6.
- **Mali v6 and v7:** a query for the texture detail level respects the levels of the view. Not run on v6.

Fixed in git-7ed9327b9b, since git-b3879d113f:

- **Mali v9:** a Direct3D 10 test scene with layered geometry shaders runs at about twice the speed (27.8 instead of 14.1 fps on a
  Mali-G57).
- **Mali v9:** point sprites have the right size.
- **Mali v9:** a multisampled image that is resolved in a pass without a draw is no longer empty.
- **Mali v9 and later:** a sampler's lowest and highest mip level count with explicit gradients (Direct3D 9: `MAXMIPLEVEL`).
- **Mali v12 and later:** the LOD bias of a sampler counts with explicit gradients. Seen on v13.
- **Mali v6, v7 and v9:** the first compute job of a queue waits for earlier drawing. Not run on v6.

Fixed in git-b3879d113f:

- **Mali v9:** the same Direct3D 10 test scene lost the device with the driver before.
- **Mali v7:** Direct3D 12 feature level 12_1 now draws correctly on Mali v7 (tested on a G52): programs that use rasterizer ordered
  views gave wrong pictures with the earlier 27.0.0 test driver.

Tests of git-521d5e60aa: it has the same code as git-34a57998b5, apart from the default settings for each GPU generation and the version. The
wide tests ran with git-34a57998b5, and the new defaults were tested there through their variables, on Mali v7, v9 and v11 to v14.

- **Mali v7 (Mali-G52), v12 (Mali-G720), v13 (Mali-G925) and v14 (Mali-G1-Ultra):** with git-34a57998b5, PanProbe passes 49 of 49, the direct
  12_0 tests 50 of 50 and the direct 12_1 tests 46 of 46. PanPlay's tests show only known failures; on v7 a few of them did not run.
- **Mali v9 (Mali-G57 MC2, Lenovo TB336FU):** a short check with git-521d5e60aa itself. The draw order tests pass 33 of 33, the direct 12_0
  tests 50 of 50 and the direct 12_1 tests 46 of 46. The tests of placed BC textures, the 12_0 and 12_1 scenes and SquidRoom pass. The
  Direct3D 11 scene fails only `SECOND_SO_STREAM`, as before. PanProbe passes 49 of 49.
- **Mali v11 (Mali-G615 MC6, Poco X6 Pro):** only the BC texture tests ran with git-34a57998b5. PanProbe and PanPlay's tests ran with
  earlier builds.
- **Mali v6 and v10:** neither of the two builds has run there.

Tests of git-c2bb995fb9:

- **Mali v6 (Mali-G72, Galaxy S9):** a test driver with the same repair passed the Direct3D 11 check for these writes in 2 of 2 rounds. It
  was not tested with a depth buffer. git-c2bb995fb9 itself has not run on v6 yet.
- For all other Mali GPUs the code is the same as in git-0fd4d9ddda, apart from the name of the driver and line numbers for the log.

Tests of git-0fd4d9ddda:

- **Mali v9 (Mali-G57 MC2, Lenovo TB336FU):** PanProbe passes 49 of 49, and the 12_0 and 12_1 test scenes pass. The uncapped Direct3D 8 cube
  passes in 12 of 12 runs. The Direct3D 9 and 11 test scenes fail only in checks that failed before as well.
- **Mali v10 (Pixel 7):** PanProbe passes 49 of 49. Of the direct 12_1 tests, 87 pass and none fails.
- **Mali v11 (Mali-G615 MC6, Poco X6 Pro):** a test build of the same code ran Fallout 4 for 30 minutes without a hang, with nearly full
  memory. Before, the game hung in 2 of 2 runs. git-0fd4d9ddda itself had only short runs there: Control reached its title
  screen, the launcher options of Fallout 4 opened five times without a crash, and Ghostwire: Tokyo reached its Direct3D 11 menu (about
  3 fps, as with 26.3.1). There was no long play session.
- **Mali v12 and v13:** the renewal has not run there yet.

Tests of git-fd636af89c:

- **Mali v9 (Mali-G57 MC2, Lenovo TB336FU):** git-fd636af89c itself ran 12 tests of Direct3D 8 to 12, 32-bit and 64-bit, with the same
  results as git-7ed9327b9b.
- **Mali v11 (Mali-G615 MC6, Poco X6 Pro):** git-fd636af89c itself ran 4 tests of Direct3D 9, 11 and 12, three 64-bit and one 32-bit,
  without a crash or a new failure. The three 64-bit tests gave the same pass and fail results as git-7ed9327b9b.
- **Mali v7 (Mali-G52, Galaxy A05):** it ran the direct tests: 82 passed, 5 were skipped and none failed. The two `vkd3d_pass` cases pass
  too. PanProbe (49 of 49) and PanPlay's tests ran there with a test build that has the same code: the 32-bit Direct3D 9 and 8 cubes
  pass (54.4 and 51.3 fps), and the Direct3D 8 to 11 scenes, 12_0, 12_1 and the vkd3d tests show only known failures.

In git-fd636af89c, the code for Mali v9 to v14 is the same as in git-7ed9327b9b, apart from the check of the old memory interface.
Tests of git-7ed9327b9b:

- **Mali v9 (Mali-G57):** it ran PanPlay's tests and all 49 PanProbe tests; only known failures.
- **Mali v11 (Mali-G615, Poco X6 Pro):** it ran PanPlay's tests and all 49 PanProbe tests; only known failures.
- **Mali v12 (Mali-G720, Galaxy Tab S10 Ultra):** it ran all direct tests, all PanPlay tests and all 49 PanProbe tests; only known
  failures.
- **Mali v13:** all direct tests and all PanPlay tests are clean with a test build that has the same code for v13. PanProbe ran there
  with git-b3879d113f.
- **Mali v14 (Mali-G1-Ultra, Galaxy Tab SM-X946B):** it ran all direct tests, all PanPlay tests and all 49 PanProbe tests; only known
  failures.

Other changes since driver 26.3.1:

- **Mali-G715:** games should now start on Pixel phones with this GPU and kernel interface (kbase uAPI) 1.38, where driver 26.3.1
  could not create a Vulkan device. Tested on one Pixel 9 with Android 16, in PanProbe only: 27.0.0 passes all 49 tests there, and
  26.3.1 cannot create the device. PanPlay and games have not run on a Pixel with this driver. Heavy scenes can be much slower there,
  or fail when the GPU runs out of tiler memory. A better repair is planned for a later driver.
- `VK_KHR_maintenance10` is offered only on Mali v10 and later: with it, DXVK 3.2.1 drew small black blocks in a D3D9 game on a
  Mali-G57 (v9).

### Known issues of driver git-521d5e60aa

- **GPU hang without free memory:** on Mali v11 to v13 with a kbase uAPI below 1.34, a game can still hang the GPU when the phone has no
  memory left at all. `PANVK_KBASE_TILER_IR=0` in the environment of the game avoids it, but heavy geometry gets slower.
- **BC7 textures load slower:** on Mali v6, v7 and v9 GPUs, and on newer ones without AFRC, driver 27.0.0 stores them in a smaller
  format (ASTC 4x4). They need only about a quarter of the memory (calculated), but the upload takes longer: on a Mali-G57 about 134 ms
  of GPU time for a 2048x2048 texture with mips, instead of 13 ms with 26.3.1. D3D11 and D3D12 games may therefore load longer or stutter
  when new textures appear; we have not measured this in a game. A faster encoder is planned for a later driver.
  BC6H textures load slower too on v11 to v14.
- **Compressed textures are not as exact as on a PC:** BC6H without a sign is up to 1.57 % off, except on v6, and more in single small blocks on
  v11 to v14. Direct3D 12 textures that a game places in memory itself are slightly lossy on v7, v9 and v11 to v14. If textures look wrong,
  try `PANVK_BC_ALIAS=exact`, and on v11 to v14 also `PANVK_BC_BC6H=exact`, in the environment of the game. Both need more memory.
- **Mali v7 and v9:** a program that submits one compute command buffer twice at the same time loses the device. DXVK and vkd3d-proton
  never do that.
- **Feature level 12_1 on Mali v6 (G71, G72):** The same repair is in the driver, but it is not yet tested on a v6 device.
- **Mali v6 and v7:** Programs that use rasterizer ordered views run somewhat slower with the repair.
- **Stutter on Mali v12 and v13:** the 12_0 test scene stutters: the slowest frames fall to about 25 fps at an average of 185 to 191. This is
  not new in this driver.
- **Mali v7 (Mali-G52):** heavy tests are still slow: SquidRoom (Direct3D 12) runs at 3.3 fps, the 12_0 scene at 1.9, the 12_1 scene at 7.3 and
  the Direct3D 10 scene at 8.5 fps.
- **Mali v6 and v10:** this driver has not run on a device yet.

## Unreleased (115)

### Changed

- **Upstream-style driver identity** (`patches/jm-v7-wip` 0120): `driverInfo` is now
  `Mesa 26.3.0-devel (git-<sha>)`, as an upstream Mesa PanVK development build reports it (`driverName`
  `panvk`; `deviceName` unchanged, it already matches upstream). The `PANVK_FPS_LOG` header reads
  `# panvk-fps Mesa 26.3.0-devel (git-<sha>) pid=...`. Earlier builds reported
  `PanVK-kbase <release> (Mesa 26.3.0-devel (git-<sha>))`; the `PANVK_KBASE_RELEASE` build define no longer has
  an effect.
- PanPlay and PanProbe show the bundled driver as **Mesa PanVK 26.3.0-devel** (git sha in the details).
- Packages are named after the driver identity (`scripts/driver_identity.py`): meta name
  `Mesa-PanVK-26.3.0-devel-<sha8>`, `driverVersion` = the exact `driverInfo`, zips
  `Mesa-PanVK-Android-<version>-<sha8>-<launcher>.zip`, `Mesa-PanVK-Android-<version>-<sha8>.adpkg.zip` and
  `Mesa-PanVK-<version>-<sha8>-EMULATOR.zip`. Release title `Mesa PanVK <tag>`. Tags keep the
  `panvk-kbase-v` prefix. Builds that still report the old string keep the old package names.
- `validate-package.sh` no longer reads `-devel` as the `dev` tier.
- PanPlay **1.3.0** (versionCode 41; 1.2.7 was 33, the 1.2.9-rc5 test builds 35-40) and PanProbe **1.3.0**
  (versionCode 16; 1.2.7 was 15). PanPlay's What's New lists the changes since 1.2.7. The bundled driver's `packageVersion` is the
  Mesa version, `26.3.0-devel` (was `0.1.0-rc5`), in PanPlay and PanProbe, so the update card shows
  `26.3.0-devel` instead of `rc5`. The update check offers only releases tagged above 26.3.0 to these builds
  (`docs/RELEASE.md`). Package ids and the PanProbe `rc4`/`rc5` driver slots are unchanged.
- Source: the series plus `patches/jm-v7-wip` 0006-0131 (`scripts/prepare-rc5-tree.sh`, whose defaults are now this
  tree). The 115 work is jm-v7-wip 0093-0131: the staging-115 packages P-A (CSF CPU record/submit, 0093-0102),
  P-B (memory, 0103-0112), P-C (present paths, 0113-0119), the driver identity (0120), P-D (JM v6/v7/v9,
  0121-0127) and the PanPlay fixes (0128-0131: HOST_COHERENT dma-heap memory from `system-uncached` on GPUs without
  IO coherency, no RandR on an X server without RANDR). Each default-on change has a knob that restores 114
  (`patches/staging-115/*/NOTES.md`).

### Validation (Firebase Test Lab, 2026-10-27)

Galaxy S9 (Mali-G72 MC18, v6), Galaxy A31 (Mali-G52 MC2, v7), Pixel 6 (Mali-G78 MC20, v9), Pixel 7 (Mali-G710 MC7,
v10) and Pixel 8 (Mali-G715 MC7, v11), one run each. Results and screenshots are in
`worklogs/g615-dxvk/device-runs/2026-10-26-ftl-<arch>-<model>-115[-panplay]/`.

- PanProbe 1.3.0: 39/39 on all five phones, in both `defaults` and `114-knobs`. The test times show no regression
  against 114/115pre: the A31's +12.6 % is the FTL phone (see its run). `tess_perf` images match 114.
- PanPlay 1.3.0, D3D11 cube / D3D9 cube / SquidRoom / gears:
  - Pixel 8: 395 / 118 (vsync) / 74.3 / 166 fps. The D3D9 HUD is clean.
  - Pixel 6: 168 / 90 (vsync) / 27.0 / 233 fps. The D3D9 HUD is clean.
  - Pixel 7: only SquidRoom passes (85.8 fps); see Known issues.
  - Galaxy A31: first DXVK and vkd3d-proton run on v7; see Known issues.
  - Galaxy S9: no D3D test ran (Wine setup on Android 10); see Known issues.
- D3D12 (vkd3d-proton 2230755) creates its device at the requested FL 11_0 on every arch.
  - Max feature level: 11_1 on v9-v11, 11_0 on v6/v7 (`maxPerStageDescriptorStorageImages` is 32, 11_1 needs 64).
  - Shader model: 6.8 on v9-v11, 6.5 on v6/v7 (SM 6.6 needs `VK_KHR_compute_shader_derivatives`).
  - 12_0 is blocked everywhere by tiled resources tier 2 (sparse binding and residency).
  - 12_1 is blocked by ROVs (`VK_EXT_fragment_shader_interlock`) and, except on v11, by conservative rasterization.

### Known issues (115)

- **Pixel 7 (G710, v10):** PanPlay's D3D11 cube, D3D9 cube and vkd3d-proton gears hang the GPU queue 1.5-18 s after their
  first present: `kbase: timeout on subqueue 0`, all three subqueues stopped at one seqno, no fault. DEVICE_LOST follows.
  PanProbe passes on the same phone and the Pixel 8 does not hang, but there is no PanPlay knob A/B yet.
- **Galaxy A31 (G52, v7):**
  - D3D11 cube: the first frame's JM atoms are terminated (`event=0x4`), then DEVICE_LOST.
  - D3D9 cube (32-bit): the WoW64 placed map (`vkMapMemory2EXT`) of a 4 MiB buffer fails with
    VK_ERROR_MEMORY_MAP_FAILED.
  - D3D12 SquidRoom: correct picture but 0.9 fps (1.1 s per frame, GPU side).
  - D3D12 gears: 102 fps, but only the red gear is drawn.
  - No vkd3d-proton error is logged for either D3D12 problem.
- **Galaxy S9 (G72, v6, Android 10):** PanPlay's Wine prefix setup fails before any Direct3D call. `wineboot -u`
  times out and Wine reports `could not load kernel32.dll, status c0000135`. Before that, SELinux denies
  `ioctl` 0x7201 (VFAT_IOCTL_READDIR_BOTH) on the prefix directories for `untrusted_app_27`. D3D on v6 is
  still untested.

## panvk-kbase-v0.1.0-rc3-lowmem (release candidate)

RC3 plus one patch (csf-v11/185), 173 patches on Mesa `5a07217f034b`. Not faster; it trades some BCn
quality for less memory. PanProbe 1.2.7 bundles this driver; PanPlay 1.2.7 still bundles RC3.

### Changed

- **BC1 RGB and BC7 shadows at 8 bpp (csf-v11/185):** these formats are now stored as AFRC with
  16-byte coding units (8 bpp) instead of RC3's 12 bpp (BC1 RGB) and 16 bpp (BC7). BC1 RGBA, BC2 and
  BC3 keep the RC3 rates (24, 24, 32 byte units). Measured on a Poco X6 Pro (Mali-G615 MC6), 2048x2048
  with a full mip chain: BC1 RGB memory 10.7 to 8.0 MiB (-25%), BC7 16.0 to 10.7 MiB (-33%); upload and
  sampling time unchanged. Quality on a 1024x1024 game frame: BC1 RGB 56.9 to 48.3 dB against the exact
  decode, BC7 63.9 to 48.1 dB (0.1-0.5 dB lower against the source image). Worst-case error on random
  blocks is larger (BC7 max 13 to 61 LSB). BC7 with real alpha content at 8 bpp has not been measured.
- `PANVK_BC_AFRC` still overrides every format: `0` is exact decode, `16`, `24` or `32` force that
  coding unit size for all BC formats (`24` is the RC3 rate for BC1 and BC2, `32` the RC3 rate for BC3 and BC7; the override cannot pick a rate per format).
- `driverInfo` reads `PanVK-kbase RC3-lowmem`.

### Validation

Only the Poco X6 Pro (Mali-G615 MC6, v11) was retested, with Android `.so` BuildID `9d975491`:
PanProbe 1.2.7 38/38, the `bc_decode` device checks (same result as RC3: only the known `BC6H_UFLOAT`
mismatch, which is pre-existing) and NFS: Most Wanted (D3D9) at the 45 FPS limit with the DXVK HUD,
no artifacts or faults. Other GPUs were not rerun; the change is in shared code for all arches.

## panvk-kbase-v0.1.0-rc3 (release candidate)

Mesa `5a07217f034b` + the series up to csf-v11/184 and jm-v9/030 (172 patches). **v9 to v13 are
supported.** Apps: PanProbe and PanPlay 1.2.6 bundle this driver.

### Added and fixed

- **Mali v9 (Valhall JM) supported** (jm-v9 003-030): Vulkan 1.3, multi-draw indirect and indirect
  count, transform feedback, geometry shaders and streams, tessellation, clip/cull distances and
  vertex stores, multiViewport and viewport index, pipeline statistics and XFB queries, depth bounds,
  per-sample shading and VMR, non-solid fill modes, conditional rendering, robustImageAccess2,
  robustBufferAccess2 and null descriptors, GPU timestamps. kbase JM fixes: atom layout, fault
  propagation and teardown, incremental tiler heap commit, non-coherent dma-buf imports, malloc
  vertex array reset on resubmit, CmdSetEvent on GPU completion. Mali-G78 and G78AE model rows (021).
- v9 limits: gpu_prerast and tessellated draws are unrolled in a fixed number of chunks (logcat warns
  once when a draw is cut short); with per-viewport depth ranges v9 draws once per viewport.
- **v10 robustImageAccess2 alpha fix (csf-v11/184):** v10 returned the wrong alpha for
  out-of-bounds storage image loads; the shader now fixes it up on the GPU (v10 only). G610 and G710
  38/38.
- `driverInfo` reads `PanVK-kbase RC3`.

### Validation

PanProbe 38/38 with the RC3 binary (Android `.so` BuildID `4ec75e25`): Mali-G57 MC2 (v9, Lenovo Tab
TB336FU; D3D8-D3D11 cubes ~70-76 FPS, NFS: Most Wanted ~18 FPS), Mali-G615 MC6 (v11, Poco X6 Pro),
Immortalis-G720 MC12 (v12, Galaxy Tab S10 Ultra; `gs_viewport_depth` 20/20, D3D11 cube ~47 FPS
FL11_0), and on Firebase Test Lab G610 MC3 (motorola edge 40 neo), G710 MC7 (Pixel 7, Pixel 7a) and
G715 MC7 (Pixel 8, Pixel 9). Immortalis-G925 (v13) was not rerun on RC3 (37/37 on beta.18 RC1).

## panvk-kbase-v0.1.0-rc2 (release candidate)

Mesa `5a07217f034b` + the series up to csf-v11/181 and jm-v9/006. Tags drop the `g615` prefix from
now on (the driver supports Mali v10-v13); versions continue as `0.1.0-rcN`, then `0.1.0`. Apps 1.2.5
and later see both tag prefixes; 1.2.4 only sees the old one.

### Fixed and added

- `robustImageAccess2` on v10 and later (181). Poco X6 Pro (G615): PanProbe 38/38, CTS robustness2
  image 4332 passed / 0 failed, `D3D12CreateDevice` OK.
- Mali-G77 model row (jm-v9/006): gpu_id `0x90800011`, variant 0 from a tester log. Unproven on a
  G77; v9 stays experimental.
- `driverInfo` reads `PanVK-kbase beta.18-rc2`.

### Validation

- Built and checked with `validate-package.sh` / `validate-binary` only. The RC2 binary has not been
  run on a device yet. Android `.so` sha256 `725b13c7...`, BuildID `2c4da3d9...`.

## g615-v11-csf-v0.1.0-beta.18-rc1 (release candidate)

Mesa `5a07217f034b` + the series up to 180. Reference device: Poco X6 Pro, Mali-G615 MC6 (v11),
mali_kbase CSF UAPI 1.21. First release tested on v10, v11, v12 and v13 hardware. The code is the
same as the `beta.18-dev+combined` test build (BuildID `4eab4565`); only the `driverInfo` label
differs.

### Performance

- BCn rework (150, 151, 180): BC textures are decoded by a fragment pass into a compact tiled
  AFBC/AFRC shadow. Bandwidth-bound sampling is about 2x faster and the shadows use 38-65% less
  memory. RGBA8 shadows are AFRC (lossy) by default; `PANVK_BC_AFRC=0` keeps them exact.
- Shader compile stalls (152-154, 160-164): faster Bifrost register allocation (LCRA
  constraints built once and updated after spilling, sparse rows, spill for every failing node),
  a flat SSA-repair map, and a NIR opt loop that skips passes that cannot progress. Output is
  identical on 67539 corpus shaders. The slow Need for Speed: Most Wanted pipelines went from
  3.6 s to about 0.3 s each.
- The Mesa disk shader cache is on by default on Android (170). With a warm cache, NFS: Most
  Wanted has no driver compile stalls (worst freeze 0.99 s, at loading).
- Each Android property option is looked up once (171): `os_get_option` 335 ms -> 3 ms per
  NFS session.

### Fixed and added

- `robustBufferAccess2` on v10, with v9/v10 texel buffer bounds checks (122).
- v13: vertex stores run through gpu_prerast (130); the compute producer is waited on before
  viewport runs (132). Immortalis-G925 goes from 34/36 to 37/37 in PanProbe.
- GPUs are named by core count, for example `Mali-G720-Immortalis MC12` (131).
- Mali-G710 model row (140). beta.17 did not recognise the G710.
- `driverInfo` reads `PanVK-kbase beta.18-rc1`.

### Validation

- Poco X6 Pro (G615 MC6, v11): PanProbe 1.2.4 37/37, D3D11 cube, NFS: Most Wanted (cold and
  warm shader cache). The 160-164 dev build had 0 regressions on a CTS subset.
- PanProbe 37/37 and the PanPlay D3D11 cube on the `beta.18-dev+combined` build: Pixel 7
  (G710 MC7, v10), motorola edge 40 neo (G610 MC3, v10), Pixel 8 (G715 MC7, v11), Galaxy Tab
  S10 Ultra (Immortalis-G720 MC12, v12, also NFS: Most Wanted), Galaxy Tab S11 Ultra
  (Immortalis-G925 MC12, v13).

### Known issues

- Mali-G720 MC8 (user report on beta.17): `gs_viewport_depth` fails intermittently. Not
  tested on beta.18.
- The first time a game reaches a new shader, compiling it still takes about 0.3 s. Later
  sessions read it from the disk cache.
- BCn shadows for RGBA8 are AFRC (lossy) by default. Set `PANVK_BC_AFRC=0` for exact output.
- v14 (G1 series) is built but untested.
- Galaxy Tab S10 Ultra: a second NFS: Most Wanted session in a row stuttered. The cause is not
  known yet.
- 4 dEQP `inverted_depth_ranges.nodepthclamp_deltazero` cases failed on beta.17 (121); not
  rechecked on beta.18.
- Mali v9 (JM) stays experimental and partly broken.

## g615-v11-csf-v0.1.0-beta.17 (prerelease)

Mesa `5a07217f034b` + the series up to 121. Tested on Poco X6 Pro, Mali-G615 MC6 (v11),
mali_kbase CSF UAPI 1.21. The universal fixes for v10, v12-v14 and stock ROMs are built but
not tested on that hardware. Mali v9 stays experimental.

### Fixed (v11, tested on G615)

- GS draws with primitive restart build a strip table instead of walking back per primitive
  (120). Before, the GS kernel was quadratic and kbase killed the queue group (CSG fault
  0x41/0x72, then DEVICE_LOST).
- Viewports with minDepth == maxDepth keep exact depth (121).
- Depth bounds: a pipeline with the dynamic test off no longer loses its early-ZS path; with
  EarlyFragmentTests and the test on, the test reads the stored depth (116).
- FS `gl_PrimitiveID` is kept across viewport runs (115).
- Attachment-less secondaries split their command streams per sample count (114,
  `variableMultisampleRate`).
- Large fans are split, fan/tess instance grids are capped, and chunks skipped by conditional
  rendering no longer count primitives (112).
- `vkSetEvent`/`vkResetEvent` never return `VK_ERROR_DEVICE_LOST` (111).
- X11 software present uses MIT-SHM 1.2 `AttachFd` with sealed memfd segments, with FIFO pacing
  (117). Falls back to `PutImage`.
- More kbase and device decisions are logged for tester uploads (118).
- `driverInfo` reads `PanVK-kbase beta.17`.

### Universal (built, untested on hardware)

- BC is emulated unless all ten BC formats are native (108; G610 and similar).
- v12+ viewport depth runs; `depthBounds` and `shaderOutputViewportIndex` on v10+ (109).
- kbase CSF uAPI layouts tried in version order, 16K page support (110); EXEC_INIT before JIT
  and zones sized in kernel pages on JM (jm-v9/004, 005).
- `vertexPipelineStoresAndAtomics` on v10-v14 by default (119; FL11_1 for DXVK on v13/v14).
- Vendor-neutral gralloc mapper discovery, HIDL mapper4 backend and a CPU linear probe for
  driver-owned swapchain AHBs (android/014, wsi/017), for stock ROMs.

### Validation

- PanProbe 1.2.3 (36 tests) on the Poco: 36/36, three runs; DXVK, Bachata S4 and vkd3d
  compliance pass.
- CTS (52725 cases): 32339 pass / 115 fail. Sync + memory gate unchanged vs beta.16.

### Known issues

- 4 dEQP `inverted_depth_ranges.nodepthclamp_deltazero` cases fail since 121.
- One `VK_ERROR_DEVICE_LOST` in an NFS: Most Wanted attempt (attempt 1), not reproduced in the
  next run; under investigation.

## g615-v11-csf-v0.1.0-beta.16 (prerelease)

Mesa `5a07217f034b` + the series up to 107. Tested on Poco X6 Pro, Mali-G615 MC6 (v11),
mali_kbase CSF UAPI 1.21. Mali v9 stays experimental (unchanged).

### Performance (Need for Speed: Most Wanted in PanPlay, race window, DXVK HUD full)

The beta.15 save now finishes the prologue race, so the beta.15 numbers below were re-measured on
the same race window with the released beta.15 `.so`. Builds were run interleaved, 2 runs each.

| Build | DXVK HUD fps (4 samples x 2 runs) | mean | p99 frame time | peak GPU memory |
|---|---|---|---|---|
| beta.15 | 81.7 91.9 82.7 91.4 / 81.5 78.7 85.6 90.4 | 85.5 | 22 / 22 ms | 640 / 643 MB |
| beta.16 | 85.3 95.8 91.7 93.4 / 88.4 93.1 81.5 95.2 | 90.6 | 16 / 22 ms | 652 / 666 MB |

Driver-counted presents (instrumented builds): 88.7 -> ~92 fps. The submit thread was blocked
47% of the time on beta.15 and is now blocked 0.2%.

### Fixed

- Software WSI present (no dma-buf/DRI3, the launcher's X server) no longer blocks
  `vkQueuePresentKHR` until the frame's GPU work finishes (106). The X11 present thread
  waits for the image fence instead. Before, DXVK's submit thread could not queue the next
  frame, so CPU and GPU never overlapped.
- Up to three retired tiler heaps can be in flight (107). With only one, heap renewal
  often fell back to a full graphics drain inside `vkQueueSubmit` (35-55 ms stalls). If
  backpressure is still reached, the wait is only for the oldest retired heap.
- `driverInfo` reads `PanVK-kbase beta.16`.

### Notes

- GPU busy: the MediaTek GED node (`/sys/kernel/ged/hal/gpu_utilization`, ~96%) counts the
  time a CSG is resident, including waits. The engine split in `/proc/mtk_mali/gpu_utilization`
  and the DXVK HUD (`GPU: 57-66%`) show the real load. GPU timestamps per ring entry show the
  GPU idle ~32% of the frame, almost all with no work submitted.
- NFS is now limited by the game's main thread and wineserver round trips (~48% of its time in
  `pipe_read`). More fps here needs work on the Wine side, not on the GPU.

### Validation

- CTS (glibc build, same series): the 11331-case sync + memory gate set has the same 56 failures
  as beta.15. The wider 66,796-case sync/memory/query run has 52 new and 26 fixed failures vs beta.15,
  all `write_*_geometry_*` op tests. A rerun of those 78 cases fails 36 on beta.16 and 50 on beta.15, so
  they are flaky on both builds, not a regression.
- PanProbe on the Poco: 17/17 (Mesa debug env off).
- v9 tablet (Mali-G57 MC2): PanProbe 1/17, unchanged.

## g615-v11-csf-v0.1.0-beta.15 (prerelease)

Mesa `5a07217f034b` + the series up to 105. Tested on Poco X6 Pro, Mali-G615 MC6 (v11),
mali_kbase CSF UAPI 1.21. Mali v9 stays experimental (unchanged from beta.14).

### Performance (Need for Speed: Most Wanted in PanPlay, gameplay window, HUD shows `PanVK-kbase beta.15`)

| Build (2 runs each) | fps | p50 / p99 frame time | frames > 50 ms | frames > 100 ms | GPU busy / clock |
|---|---|---|---|---|---|
| beta.14 | 24.3 / 23.6 | 33 / 102 ms | 634 / 663 | 34 / 44 | 94% / ~840 MHz |
| beta.15 | 38.3 / 37.0 (40.1 on the final .so) | 22-24 / 58 ms | 77 / 83 (84) | 1 / 1 (1) | ~96% / ~1310 MHz |

### Fixed

- Tiler heap renewal no longer drains the graphics subqueues on the CPU (102).
  It ran on almost every submit (~5700 renewals in 140 s, 15 ms each). Two
  TILER_HEAP descriptor slots let in-flight work keep the retired heap; a
  bounded drain happens only if the retired heap stays busy for 4x the budget.
- Same-queue binary semaphores are waited for on the GPU by default (103).
  The CPU wait cost ~21 ms about once per frame. `PANVK_KBASE_GPU_SEMAPHORE_WAITS=0`
  restores CPU waits.
- The next tiler heap context is created on a worker thread (104), taking
  ~7 ms of `KBASE_IOCTL_CS_TILER_HEAP_INIT` off `vkQueueSubmit` ~12 times a second.
- `PANVK_DEBUG=trace` on kbase: the CS trace buffers are now reset before each
  submit (105). Before, every submit re-decoded all earlier traces (a 700 MB
  log for one PanProbe test).
- The CSF tracebuf is mapped at a kbase-assigned VA (101), fixing PanProbe with
  the Mesa debug env.
- `driverInfo` reads `PanVK-kbase beta.15`.

### Notes

- kbase submission already returned right after the ring kick; the remaining
  NFS limit is GPU time (~96% busy at ~1310 MHz). More fps needs GPU-side work (beta.16).
- Dropped: allocating the 160 MiB prerast arenas lazily. It saved ~480 MiB of GPU
  memory in NFS (3 VkDevices) but cost ~3 fps in interleaved runs.

### Validation

- CTS (glibc build of the same series): synchronization basic/smoke/timeline/implicit
  + memory, 11331 cases: 11257 pass / 56 fail / 18 not supported; the 56 fail on beta.14 too.
  The wider 66,796-case sync/memory/query run on 102+103: 0 new failures vs beta.14.
- PanProbe 17/17 on the Poco with the Mesa debug env off; with it on, all tests pass
  (the PanProbe app itself can run out of memory reading very large trace logs).
- v9 tablet (Mali-G57 MC2): PanProbe 1/17, unchanged.

### Known issues

- Fallout 4 (GOG GOTY, x86_64) hangs before it loads any graphics driver: black
  screen, no DXVK log. Same on beta.14. Outside the driver; see
  `worklogs/driver-remaining/fo4-hang-before-driver.md`.
- Mali v9 is experimental and partly broken. v10/v12/v13/v14 are untested.

## g615-v11-csf-v0.1.0-beta.13 (prerelease)

Mesa `5a07217f034b` + the series up to 100
(`patchSeriesId sha256:b85576a0bebec3b56c9de083a6afd2ff8c26feafece2a844079b7bca254e3d9c`).
Tested only on Poco X6 Pro, Mali-G615 MC6 (v11), mali_kbase CSF UAPI 1.21. Android minApi 35.

### Added

- Universal ICD for v10-v14. Both Android and glibc `.so` files contain
  `libpanvk_v10` through `libpanvk_v14`. The kbase device path now admits v14
  without `PAN_I_WANT_A_BROKEN_VULKAN_DRIVER` (004). v13 was already admitted.
  **v10/v12/v13/v14 are built but untested** (no hardware).
- Mesa recognises G610, G310 (v10), G615 (tested), G715 (v11), G720 variant 4
  (v12), G725 variant 4 (v13), G1-Ultra (14.8.0 v4), G1-Premium (14.8.1 v4)
  and G1-Pro (14.8.3 v1/v4) (v14). G710, G510 (v10), G620, Immortalis-G720
  (v12), G625 and Immortalis-G925 (v13) still need a tester's gpu_id.
- `driverInfo` is now `PanVK-kbase beta.13 (Mesa 26.3.0-devel (git-5a07217f03))`
  (new 099). It is visible in the DXVK HUD Version line and PanProbe.

### Fixed

- PanProbe `gs_viewport_depth` case A failed since beta.11. All three cases
  passed on beta.9/beta.10. On-device bisect: reverting 098 did not help;
  reverting 097 fixed it. Dropping only `PAN_KMOD_BO_FLAG_ALLOC_ON_FAULT` from
  the `gpu_prerast` arenas fixed it in 6/6 runs. GPU-fault growth on MediaTek
  kbase lost the first `gpu_prerast` (GS) draw's output; nothing was drawn.
  New 100 commits the arenas up front on kbase. The shared-TLS fix from 097
  stays. Arenas cost 160 MiB per VkDevice again. Upgrade path:
  `KBASE_IOCTL_MEM_COMMIT` on first use.
- Implausible kbase CS work-register counts now fall back to 128 on v12+,
  or 96 on v10/v11. 96 was too small for v12+ streams, which use registers
  up to 123. G615 reports a plausible value and logs no warning.

### Known issues

- v10/v12/v13/v14 are untested. Firmware interface differences are not
  validated per arch.
- Old kbase may lack `GET_CPU_GPU_TIMEINFO`: timestamp queries read 0.
- 4 KiB pages assumed. Queue-group create tries the 112-byte layout on
  uAPI >= 1.25, then the 1.6 32-byte layout. The 40-byte 1.18 layout is not
  tried. Tiler heap init uses the legacy 16-byte layout.
- Queue submission on kbase is synchronous.

### Validation (G615)

- PanProbe: 17/17 pass, three runs in a row. `gs_viewport_depth` A/B/C,
  `vs_viewport_index` and `depth_bounds` pass. Info: Mali-G615 MC6, Vulkan
  1.4.363, driver `PanVK-kbase beta.13`, 188 extensions, GPU id `0xB8A31030` (v11).
- CTS `memory.mapping.*`, `memory.map_placed.*`, `synchronization{,2}.basic.*`:
  4520 pass / 0 fail / 13 NotSupported, same as beta.12.
- CTS geometry + clipping + viewport subsets: geometry 195 pass / 0 fail / 4 NotSupported; pipeline and dynamic-state viewport cases 177 pass / 0 fail; clipping 180 pass / 128 fail; draw `shader_viewport_index` 328 pass / 60 fail / 6 NotSupported. All 188 failures (user clip/cull distances through GS or tessellation, and `shader_viewport_index.fragment_shader_2..16`) fail the same way on the beta.10 and beta.12 binaries, so they are old bugs, not regressions.
- PanPlay game tests skipped this time. The user tests PanPlay.

## g615-v11-csf-v0.1.0-beta.12 (prerelease)

Mesa `5a07217f034b` + the series up to 098
(`patchSeriesId sha256:0dda167ab137168856d453724821eebc044213b57832c4cbc393cb9f2bf4e868`).
Tested only on Poco X6 Pro, Mali-G615 MC6 (v11), mali_kbase CSF UAPI 1.21. Android minApi 35.

### Added
- One universal Android ICD for v10, v11 and v12. The per-arch backends
  (`libpanvk_v10`, `v11`, `v12`) were already linked into the `.so`, and the kbase
  device path already admitted v10-v13. **v10 and v12 are built but untested**
  (no hardware). GPUs recognised by the Mesa model table: G610, G310 (v10), G615,
  G715 (v11), G720 variant 4 (v12). G710, G510, G620 and Immortalis-G720 fail with
  `Unknown gpu_id` until a tester reports their gpu_id and variant.

### Fixed
- kbase: the CS work-register count reported by the firmware is used only when it
  is 96 or 128; anything else falls back to 96 with a warning. A Pixel 7 (G710)
  reports a bad value, and 256 wrapped to 0 in a `uint8_t`. No change on G615
  (no warning logged).

### Known issues
- panvk-test `gs_viewport_depth` case A fails (same on the beta.11 binary).
- Old kbase (CSF uAPI < ~1.13) may lack `GET_CPU_GPU_TIMEINFO`: timestamp queries read 0.
- 4 KiB pages assumed; synchronous queue submission (low GPU clocks in NFS:MW).

### Validation (G615)
- CTS `memory.mapping.*`, `memory.map_placed.*`, `synchronization{,2}.basic.*`:
  4520 pass / 0 fail / 13 NotSupported, same as beta.11.
- PanPlay i686 D3D9 cube renders; MiSide reaches the main menu (~55-60 fps).

## g615-v11-csf-v0.1.0-beta.11 (prerelease)

Mesa `5a07217f034b` + csf-v11 patches up to 098
(`patchSeriesId sha256:da34f4ae23daf7b7285c395dd2f3eabb156c04d5ffb9bdc5240189e3037b9c29`).
Poco X6 Pro, Mali-G615 MC6, mali_kbase CSF UAPI 1.21. Android minApi 35.

### Fixed
- `VK_ERROR_DEVICE_LOST` on tiler heap out-of-memory (new 098). The
  VERTEX_TILER_COMPLETED and FRAGMENT_COMPLETED heap operations left the
  kbase heap counters at `vt_start 1, vt_end 0, frag_end 16`. kbase rejects
  that with EINVAL on tiler OOM and terminates the group. On kbase, panvk now
  emits only VERTEX_TILER_STARTED; the queue's heap renewal (043) reclaims the
  chunks. Need for Speed Most Wanted hit this on every launch.
- Memory blow-up in long sessions (new 097). Each command pool allocated its
  own TLS BO (84 MiB in NFS:MW, about 20 of them), and the GPU prerast arenas
  committed 480 MB up front. TLS is now one device-wide BO that grows, and the
  arenas are grow-on-fault kbase regions. NFS:MW RSS: idle 1.2 GB -> 0.75 GB;
  gameplay 2.0 -> 4.1 GB+ (MemAvailable 0) -> flat 2.0-2.1 GB over 10 minutes.

### Results
- NFS:MW (i686 D3D9, PanPlay, FEX Extreme): intro 86 fps, race 40-44 fps,
  results 55 fps. No DEVICE_LOST and no app kills in 10 minutes.
- Regression: i686 D3D9 cube 46.7 fps, MiSide (x86_64 D3D11) 58 fps.
- Details: `worklogs/driver-remaining/097-098-nfs-memory-and-heap-ops.md`.

### Known issues
- GPU load is low (GED reports 0-11% busy at 265 MHz). Submission on kbase is
  synchronous, so the CPU and GPU do not overlap and DVFS stays at the lowest
  clock. This is the next bottleneck after FEX.

## g615-v11-csf-v0.1.0-beta.10 (prerelease)

Mesa `5a07217f034b` + csf-v11 patches up to 096
(`patchSeriesId sha256:4a6969c20c8152d751fb955fea54104ef4acacf4a56e546d32bbe94cbdd966a8`).
Poco X6 Pro, Mali-G615 MC6, mali_kbase CSF UAPI 1.21. Android minApi 35.

### Fixed
- 32-bit (i686 WoW64) games are fast and draw correctly. Placed maps
  (`VK_EXT_map_memory_placed`) now map the BO's dma-buf a second time at
  the requested address (new 091). This replaces the beta.9 shadow copy,
  which was merged word by word on every kick and wait. Need for Speed Most
  Wanted (DXVK D3D9) went from 0.5 fps to 39-66 fps, with clean DXVK HUD and
  game text. The i686 D3D10/D3D11 cubes now draw geometry instead of a grey
  frame.
- Tessellation state emission is no longer predicated on conditional
  rendering (093).
- Restart-strip chunk planning uses the whole workgroup, which fixes the
  094 device-lost flake (096).

### Added
- Large and indirect `gpu_prerast` draws (XFB, GS, tessellation) are
  chunked on the GPU, with no 65536-invocation cap (094).
- Attachment-less secondaries get the sample count of their context (095).

### Results
- NFS Most Wanted: 39-46 fps in gameplay and 66 fps in the main menu.
  i686 cubes D3D8/9/10/11 at 46-47 fps. x86_64 and ARM64EC cubes and
  MiSide are unchanged.
- CTS: `memory.mapping`, `memory.map_placed` and `synchronization{,2}.basic`
  give 4520 pass / 0 fail / 13 NotSupported. `map_placed` passes 13/13.
  For 093-096, the 36144-case list gives 17067 pass / 0 fail.
- Details: `worklogs/driver-remaining/091-placed-dma-heap.md`.

### Known issues
- Placed maps need `/dev/dma_heap/system`. Without it they fail with
  `VK_ERROR_MEMORY_MAP_FAILED`.
- With `memoryMapPlaced` enabled, every host-visible allocation comes from
  the dma-heap.

## g615-v11-csf-v0.1.0-beta.9 (prerelease)

Release notes are on the release page (patches up to 092: depthBounds,
VS/TES viewport index, per-viewport depth clamp, CSF event memory, and
placed maps through a shadow copy).

## g615-v11-csf-v0.1.0-beta.8 (prerelease)

Mesa `5a07217f034b` + csf-v11 patches up to 084
(`patchSeriesId sha256:374b7b830111a848515d3e0ec41a60b902bc57938deb420ecea7de8a03f58ecd`).
Poco X6 Pro, Mali-G615 MC6, mali_kbase CSF UAPI 1.21. Android minApi 35.

### Added
- X11 WSI in the Android ICD: `VK_KHR_xlib_surface` and `VK_KHR_xcb_surface`
  (083). The Android build now uses `-Dplatforms=android,x11` with
  `-Dxlib-lease=disabled`. The X11/XCB libraries are not linked or bundled.
  The driver dlopens them on the first X11 surface or presentation-support
  query, from the caller's library path (for example the launcher imagefs):
  `libxcb.so.1`, `libX11-xcb.so.1`, `libxcb-dri3.so.0`, `libxcb-present.so.0`,
  `libxcb-shm.so.0`, `libxcb-sync.so.1`, `libxcb-xfixes.so.0`,
  `libxcb-randr.so.0`, `libxshmfence.so.1`. The ICD `DT_NEEDED` list is
  unchanged. Presentation is software: the GPU renders and the CPU sends the
  image with X11 `PutImage` (no DRI3, no MIT-SHM). FIFO is not vsync-paced
  on this path.
- `scripts/prepare-x11-headers.sh`: header-only X11/XCB pkg-config prefix for
  the Android build.

### Fixed
- X11 software present path: the swapchain present id now advances, and
  `vkWaitForPresentKHR` timeouts return `VK_TIMEOUT` instead of
  `VK_ERROR_DEVICE_LOST` (084).

### Results (basic testing only)
With the release Android driver, under the launcher UID, the imagefs Vulkan
loader 1.4.315 and Termux:X11 (`DISPLAY=:0`): `vkCreateInstance` with
`VK_KHR_surface` + `VK_KHR_xlib_surface` and with `VK_KHR_xcb_surface`
returns `VK_SUCCESS`; an Xlib surface + swapchain presented 1500 frames
(about 343 fps, correct pixel readback and screenshot); Xlib and XCB resize
runs pass; `vkWaitForPresentKHR` returns `VK_SUCCESS`. The Android surface
path still works: the test APK autorun passes 11/11, including
`swapchain_lifecycle`.

### Known issues
The full extension audit, end-to-end presentation suite, repeated
launch/relaunch runs and the D3D8/9/10/11 matrix are still pending. Under
Proton 11 (i686 through wow64), Wine's winex11 fails to create the Vulkan
surface before the driver is called (it receives HWND `0xc0000005`; DXVK logs
"Presenter: Failed to create Vulkan surface"), so D3D presentation through
DXVK does not yet work in that setup. DXVK does create the instance and the
Mali-G615 device. All beta.7 known issues except the X11 entry still apply.

## g615-v11-csf-v0.1.0-beta.7 (prerelease)

Mesa `5a07217f034b` + csf-v11 patches up to 082
(`patchSeriesId sha256:0c47124314f24c46233d4135ff8f20dbde9b6571b60b0f5cdf6f3f8f4da8d0ce`).
Poco X6 Pro, Mali-G615 MC6, mali_kbase CSF UAPI 1.21. Android minApi 35.

### Added
- `vertexPipelineStoresAndAtomics` on v10-v12 (078). Vertex shaders that
  write storage buffers or use atomics run on the compute pre-raster path
  (`gpu_prerast`). This is a prerequisite for D3D11 feature level 11_1.
- The pre-raster arena is allocated when the feature is enabled (080).
- Test APK: `vertex_stores` test.

### Fixed
- Point-mode tessellation writes `gl_PointSize` (079).
- IDVS flags now come from the vertex shader variant that is actually bound
  (081).
- Intermittent `DeviceLost` in tessellation draws (082). On kbase each
  subqueue is its own command stream group. When a waiting group is evicted,
  kbase can only re-check its wait on the CPU if the sync word is in CSF event
  memory. The pre-raster arena and tessellation sync words were in ordinary
  memory, so an evicted group never resumed. They now live in CSF event memory.

### Results
CTS `atomic_operations` `*_vertex*`: 66 pass / 0 fail (38 NotSupported; the
first work-in-progress build was 1 pass / 65 fail, beta.6 reported the feature
as unsupported). Regression list of 12,132 cases (tessellation, geometry,
`transform_feedback.simple`, draw subset): 7940 pass / 0 fail / 0 DeviceLost,
against 7619 pass / 5 fail / 1 DeviceLost on the beta.6 baseline; 315
tessellation cases moved from NotSupported to Pass. A 5,613-case list
(atomics, memory model, shader access, `signal_order`): 3775 pass / 0 fail.
On-device run of the release APK: 11/11 in-app tests pass, including
`vertex_stores` and `swapchain_lifecycle`; the driver reports Mali-G615 MC6,
Mesa 26.3.0-devel (git-5a07217f03) and `vertexPipelineStoresAndAtomics = true`;
no DeviceLost or kbase faults.

### Known issues
The render descriptor ring buffer sync object and `VkEvent` sync objects are
still outside CSF event memory on kbase, so the same kind of hang is possible
there (pre-existing, not seen in these runs). Tessellation follow-ups are open:
per-instance geometry shader `PrimitiveIdIn` after tessellation, conditional
rendering on the compute loop, and an exact primitives-generated count. DXVK
feature level 11_1 has not yet been re-checked on this build. X11 surfaces
(`VK_KHR_xlib_surface`, `VK_KHR_xcb_surface`) are not in the Android package
yet. Carried over from beta.6: sync_file export (075) uses one device-wide KCPU
queue, so a pending export can delay later ones and could in theory deadlock
with wait-before-signal timelines; with a geometry-shader-selected viewport
(076), depth clip/clamp uses the union of all viewports' depth ranges;
system-scope signals (077) have an unmeasured game perf cost; dEQP draw
`depth_bias_patch_list_tri_line` fails (pre-existing); `depthBounds` is not
implemented; 2 intermittent `DeviceLost` in `transform_feedback` `query_copy`;
transform feedback is capped at 65,536 records per draw; the X11 present
teardown hang was seen once under Xvfb only; JICA98-derived patch 0005 is not
fully validated; `robustImageAccess2` is missing (no vkd3d-proton device;
deferred); sparse resources and FL 12_0 are impossible on Kbase.

## g615-v11-csf-v0.1.0-beta.6 (prerelease)

Mesa `5a07217f034b` + csf-v11 patches up to 077
(`patchSeriesId sha256:a20c23f542ac54f50614f71093cba26fcfbe1b04d93652340d1fa44b26ea0a29`).
Poco X6 Pro, Mali-G615 MC6, mali_kbase CSF UAPI 1.21. Android minApi 35.

### Added
- `variableMultisampleRate` on v10+ (074).
- `sync_file` fence export through a kbase KCPU queue (075), eliminating
  reliance on `/dev/sw_sync` which is absent on this kernel and previously
  caused exports to misreport as out of memory (CTS `sync_fd`: 1996 pass / 60644 NotSupported / 0 fail,
  was 113 ResourceError).
- Test APK: swapchain lifecycle test and Vulkan 1.3 and 1.4 core requirement
  gap checks.

### Fixed
- Geometry-shader-written viewport index is now honoured for scissors and
  viewports (076), fixing draw scissor tests (18 fail -> 88/88 pass).
- System-scope subqueue sync signals on kbase (077), preventing missed signal
  wakeups across subqueues and eliminating timeouts in `signal_order` (11–16
  timeouts per run -> 1316 pass, 0 timeouts).

### Results
CTS: sync_fd and cross_instance 1996 pass / 60644 NotSupported / 0 fail (113 ResourceError resolved), draw
scissor 88/88 pass (18 failures resolved), signal_order 1316/0 (0 timeouts),
signal_order+basic 1357/0. Regression run: 0 failures across 15,955 cases in
geometry, tessellation, transform_feedback.simple, and variable_rate (6210
pass). On-device validation of the release APK on Mali-G615 MC6 (Poco X6 Pro):
10/10 in-app tests pass (gpu_prerast_slice, clip_cull, multi_viewport,
fill_mode, bc_decode, geometry, tessellation, xfb, pipeline_stats,
swapchain_lifecycle); Vulkan 1.3 and 1.4 core requirements are met, with no
DeviceLost or kbase faults.

### Known issues
Random `DeviceLost` (subqueue timeout) has not been observed in 4 runs since the
patch 077 fix, but is not yet proven completely fixed; system-scope signals
raise an interrupt per cross-subqueue signal, and the performance impact on
games remains unmeasured; sync_file export (075) uses one device-wide KCPU
queue, so a pending export can delay later exports (head-of-line blocking);
with wait-before-signal timeline usage this can in theory deadlock (not seen in
CTS); with a geometry-shader-selected viewport (076), depth clipping/clamping
uses the union of all viewports' depth ranges, not the selected viewport's
range (wrong only when viewports have different depth ranges); dEQP draw
`depth_bias_patch_list_tri_line` still fails (pre-existing); `depthBounds` is
not implemented; 2 intermittent `DeviceLost` occurrences remain in dEQP
`transform_feedback` `query_copy`; transform feedback is capped at 65,536
records per draw; the X11 present teardown hang was seen once under Xvfb only
and remains unverified on Android; JICA98-derived patch 0005 is not fully
validated; `robustImageAccess2` is missing (blocking vkd3d-proton device
creation; deferred); and sparse resources or FL 12_0 are impossible on Kbase.

## g615-v11-csf-v0.1.0-beta.5 (prerelease)

Mesa `5a07217f034b` + csf-v11 patches up to 073
(`patchSeriesId sha256:c6d62dc2a6085b581ca20e68b54d9bbe2846f30e9df8dc54b1b1ef1d3492956a`).
Poco X6 Pro, Mali-G615 MC6, mali_kbase CSF UAPI 1.21. Android minApi 35.

### Added
- `VK_EXT_memory_priority` and `VK_EXT_pageable_device_local_memory` (069).
- `alphaToOne` (070).
- `maxGeometryShaderInvocations` raised to 64 (071).
- `VK_EXT_multi_draw` (072).
- `VK_EXT_primitives_generated_query` (073).
- Test APK: native Info tab (device header card; collapsible instance/device
  extensions with filter, features by struct with "show only supported",
  limits table, texture-format flag chips). Raw JSON only via Copy/Share.

### Results
CTS: memory_priority 224/0, pageable 202/0, api.info 7799/0, alphaToOne 123/0,
geometry 193/0 (GS invocations 64), instanced 20/0, multi_draw 12704/0,
primitives_generated_query 75206/0. Regression geometry + tessellation +
transform_feedback.simple 5706/0. Test APK: 9/9 tests passed.

### Known issues
`depthBounds` and `shaderOutputViewportIndex` not implemented (GS-written
viewport index dropped; viewport 0 used); 2 intermittent DeviceLost in
transform_feedback query_copy; XFB 65536-record cap; X11 present hang seen
once under Xvfb only, unverified on Android; JICA98 0005 not fully validated;
no `robustImageAccess2` (vkd3d deferred); sparse/FL12 impossible on Kbase.

## g615-v11-csf-v0.1.0-beta.4 (prerelease)

Mesa `5a07217f034b` + csf-v11 patches up to 068
(`patchSeriesId sha256:e5faa5ee87fbba401cad6ead5dc49a346325defa368692fd296f441618d14e17`).
Poco X6 Pro, Mali-G615 MC6, mali_kbase CSF UAPI 1.21. Android minApi 35.

### Added
- GPU pre-raster path: VS foundation (018, 020, 021), geometry shaders (042, 048),
  follow-up fixes (044-047), tessellation (065), transform feedback (066, 068).
- BC1-7 GPU compute decode, `textureCompressionBC` (022, 039, 040).
- `shaderClipDistance`/`shaderCullDistance` (023), `multiViewport` (024),
  `fillModeNonSolid` (025, 047), `pipelineStatisticsQuery` (049-054).
- Upstream backports: `VK_KHR_incremental_present` (028),
  `VK_EXT_swapchain_colorspace` (029), `VK_EXT_image_compression_control`
  (035-037), AFBC/modifier caps (030-033), common 019.
- jica98-derived performance changes (056-063): cached memory budget,
  `cntfrq` timestamp frequency, skipped non-texel texture-cache invalidation,
  opt-in same-queue GPU semaphore waits, SSBO offset alignment 4, v11
  INTERSECT ZS preload, robust SSBO vectorizer (`PANVK_DEBUG=robust_ssbo_vec`).
- PanVK test APK (`apps/panvk-test`).
- Docs: `docs/RUN-PC-GAMES-ON-MALI.md`, `docs/plans/PANVK_GAME_LAUNCHER.md`.

### Fixed
- Zero-initialized query images, BC decode, and kbase BO pages (034, 040, 041).
- kbase tiler heap renewal (043).
- CRC init BO unmapped via `pan_kmod_bo_munmap` (CSF fault 0xc3) (038).
- Tiler geometry buffer padded by one page (067).
- CRC invalidated on CLEAR/DONT_CARE (019); FAU flush before indirect draw (026).
- Release packaging takes `mesaCommit` from `sources.lock`, not `work/mesa` HEAD.

### Results
DXVK Native v3.1.1 creates a D3D11 device at FL 11_0; D3D11 and D3D9 draw
workloads pass. CTS: geometry 189/0, tessellation 526/0, transform_feedback
15793/0 (2 intermittent DeviceLost), BC subset 1863/0, copy_and_blit 9620/0,
statistics_query 15374/0, fillModeNonSolid 17/17. Test APK: 9/9 tests passed
in 3 of 4 runs.

### Known issues
Intermittent DeviceLost in transform_feedback query_copy; X11 present
teardown hang; `sync_fd` emulated via `/dev/sw_sync`; no `robustImageAccess2`
(vkd3d-proton device create fails); no `vertexPipelineStoresAndAtomics`;
Wine path untested; test APK system-driver option broken.
