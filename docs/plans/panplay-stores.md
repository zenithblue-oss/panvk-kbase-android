# PanPlay: Steam, Epic and GOG games, and the Steam client on our display server

Status: the user decided the open points on 24 December 2026 (section 10). GOG (sign-in, list, install), Steam (installs Valve's own Windows client) and Epic (sign-in, list, install) are written; Epic games that need a one-time code at the start are not supported. The GOG sign-in has worked on one device, everything else is untried. The page is off in normal builds; `-Pstores=true` shows it.

**Start condition:** the base is the state of `main` after the PanPlay 1.4.0 commits. Nobody starts coding before those commits are in.

Work orders: phase 0 is in section 13, phase 1 (GOG and log redaction) is in section 14.

Marks used in this document:

- **[V]** verified: read in source code, a licence file, official documentation or our own repository.
- **[A]** assumption: reasonable, but nobody has tested it for PanPlay.

## 1. Summary

1. PanPlay gets a "Stores" page, opened from the Games tab. The user signs in, sees owned games, installs one, and it becomes a normal PanPlay game.
2. GOG comes first. Its games have no copy protection, so they need no store client to start.
3. Steam is the second store. Epic is the third, with the same screens and the same download code.
4. For Steam downloads we use the library JavaSteam (MIT licence). It is Java/Kotlin and works on Android without Python.
5. Many Steam games start only when the real Steam client runs. We do not remove that protection and we do not emulate Steam.
6. So we need the real client. "Native Steam launch in display server" means DroidDeck's way: Valve's own Linux client for ARM64, running on the phone and shown by PanPlay.
7. That is the largest part of the work. First we try the Windows client in our existing Wine container, because that needs almost no code.
8. GameNative, DroidDeck, Legendary and gogdl are GPL-3.0. Our own code is MIT. We learn from them but copy no code.
9. None of the three stores offers an official interface for apps like this. There is a risk for the user's account, and the app must say so before sign-in.
10. Phase 0 is a test without app changes. Phase 1 is "install and play one GOG game".

## 2. What the user asked for, and how I understand it

| Request | My reading |
|---|---|
| Download Steam, Epic and GOG games | Sign in, list owned games, download, install, play. GameNative and DroidDeck both do this. |
| Native Steam launch in the display server | The real Steam client runs on the device, and its window appears in PanPlay. It is not streaming from a PC and not a fake Steam. |

The second row is an interpretation. The user linked DroidDeck, and running the native ARM64 Linux client is DroidDeck's main feature. The user confirmed the order: first the Windows client, then Valve's Linux client as an experiment (section 10).

## 3. The two named projects

Both are active: GameNative released v1.4.2 on 7 December 2026, and DroidDeck released 0.8.0085 on 11 December 2026 and had commits on 24 December 2026. [V]

| | GameNative (utkarshdalal) | DroidDeck |
|---|---|---|
| Base | Winlator, Wine/Proton on Android, like PanPlay | Linux root file system with proot, gamescope, own Wayland compositor |
| Licence | GPL-3.0 | GPL-3.0 |
| Stores | Steam, Epic, GOG, Amazon | Steam, Epic, GOG, Amazon and more |
| Steam sign-in | QR code or user name with Steam Guard, through a fork of JavaSteam | In the Steam client, and in the app's store page |
| Epic and GOG sign-in | Store's web page in a WebView | Store's web page in a WebView |
| Download | JavaSteam depot code, plus an own Rust engine | Own Rust engine |
| Updates, verify, DLC, cloud saves | Yes | Yes |
| Token storage | Encrypted, key in the Android Keystore | AES-256-GCM, key in the Android Keystore |
| How Steam itself runs | Several modes, see below | Valve's ARM64 Linux client. An x86-64 client under FEX is optional |
| Mali GPUs | Supported | Experimental, through the Venus or MaliBridge drivers |

### 3.1 How GameNative starts Steam games

From `XServerScreen.kt`, `SteamUtils.kt` and `PluviaMain.kt`: [V]

- **Emulation (we leave this out).** It replaces `steam_api.dll` with its own file, uses a "ColdClient" loader based on a Goldberg fork, and runs the tool Steamless, which removes Valve's SteamStub protection from the game's exe.
- **Real Windows client.** It starts `steam.exe` in the Wine prefix with `-silent -vgui -tcp -nobigpicture -nofriendsui -nochatui -nointro -applaunch <app id>`. This shows that option (a) in section 5 is a real path on Android.
- **Headless client.** Valve's client files with a replacement `steam.exe` host. The helper is downloaded and its source is not in the repository.
- **"Bionic" mode.** It loads Valve's Android `libsteamclient.so` through a closed-source helper. It depends on undocumented internals. We leave it out.

### 3.2 How DroidDeck runs Steam

From its `docs/development` folder: [V]

- It downloads the ARM64 client (`steamrtarm64`) from Valve's own servers. Valve publishes this build but does not support this use.
- proot provides the Linux root file system. gamescope draws into a Wayland compositor inside the app.
- The Linux runtime is about 3 GB, and at least 10 GB of free space is needed.
- Android blocks user namespaces and System V IPC, so DroidDeck replaces both with small helper programs.
- Android 12 and later kill apps with many child processes. On Android 14 and later the user turns this off in the developer options.
- Memory is tight. A 7.5 GB device had the session killed by Android.
- The ARM64 client never runs VAC, so VAC-protected servers refuse it.
- With proot every file path operation goes through one helper thread. This slows Steam's start and game loading.

DroidDeck's store design is good and we can follow the ideas: a small state file beside each game, files checked by hash and then renamed, "resume" as a second run that skips finished files, and a foreground notification while downloading.

## 4. Building blocks

| Project | Licence | Language | On Android without Python? | Use |
|---|---|---|---|---|
| JavaSteam | MIT | Java/Kotlin | Yes, GameNative ships a fork of it | **Use as a library** for Steam sign-in, library and downloads |
| SteamKit2 | not checked | C# | No | Not used |
| DepotDownloader | GPL-2.0 | C# (.NET) | No | Not used |
| Legendary (Epic) | GPL-3.0 | Python | No | Protocol reference only |
| heroic-gogdl (GOG) | GPL-3.0 | Python and C | No | Protocol reference only |
| lgogdownloader (GOG) | WTFPL | C++ with many libraries | Not without a large port | Not used |
| GOG API documentation (Yepoleb) | unofficial documentation | – | – | Protocol reference |

**Open licence point.** JavaSteam declares MIT for the whole project. Its download module says that it mostly follows DepotDownloader, which is GPL-2.0. This check is still open. It must be closed before phase 2 ships: ask the JavaSteam author, or get advice. The sign-in and library parts do not have this question.

**PanPlay's own licence.** Our app code is MIT. The Winlator part is LGPL-2.1. Mesa is MIT. [V] If we copied GPL-3.0 code into the app, we would have to offer the whole app under GPL-3.0. The user decided against that: our code stays MIT, and we write the store code ourselves. This is my reading, not legal advice.

## 5. Steam in the display server: the three ways

| | (a) Windows client in our Wine container | (b) Linux client on our display | (c) Start the game without a client |
|---|---|---|---|
| Works on Android today? | Yes in GameNative's code [V]. Winlator users report it too, but that is only forum evidence | Yes in DroidDeck [V]. Mali is experimental there | Yes, for games that do not need Steam |
| What we need | The official installer, a shortcut, probably fixes for the web-based window | Linux root file system, proot, helper programs, a better display server, our driver for Linux, ARM64 Proton | Only the downloader |
| Games that use Steam protection | Should work, the real client is running [A] | Should work, the real client is running [A] | Do not start |
| Memory | High. One report says about 2 GB for the client's web processes | High. 8 GB devices are at the limit | Lowest |
| Main risk | The client's Chromium window under Wine and FEX | Size of the work, Android limits, no support from Valve | Users see "does not start" for many games |
| Effort | Small to try, medium to finish | Large | None after the downloader |

**Notes for (a).**

- The Windows client has been fully 64-bit since December 2025. It would therefore run through FEX and not through the 32-bit path. [A]
- PanPlay runs one program at a time. After the started exe ends, it waits until every Wine process of the container has ended. [V] So a client that restarts itself after an update, and a game that the client starts, should both keep the session open. [A]
- PanPlay switches off Wine's network driver `nsiproxy.sys`, because Android denies a call that it needs, and games then waited forever. [V] Steam asks for the network adapters too, so this is a likely problem. Phase 0 tests it.
- The Proton that PanPlay ships is GameNative's build. [V] GameNative's real Steam mode runs on builds of the same project. That is a good sign, not a proof.
- The client then does downloads, updates and cloud saves itself.

**Notes for (b).**

- Our built-in X server has only the extensions BigReq, Sync, Present, XInput2 and MIT-SHM. It has no RANDR, DRI3, RENDER or GLX, and there is no Wayland. [V] DroidDeck saw the Steam desktop window fail when a RANDR function was missing. [V]
- For a first test we can use PanPlay's existing Termux:X11 mode, which is a much more complete X server. [A] Only if the test works do we build a small Wayland compositor for gamescope.
- We have one real advantage. DroidDeck needs a bridge driver on Mali. We already have a Linux (glibc) build of our own PanVK driver, tested with DXVK Native on a Mali-G615. [V] It has not been tested with proot, Steam or gamescope.

**Decided.** First (a), because the test costs almost nothing. Then (b) as a separate experiment with a clear stop point. (c) stays for games that work without the client. We do not promise (b) before the experiment has passed.

## 6. Recommended approach for each store

### GOG: own Kotlin code, first

- Sign-in: GOG's own web page in a WebView. The app receives a code and exchanges it for tokens.
- Install: read the build manifest, download the parts, check the hashes, write the files.
- Launch: read the main program from `goggame-<id>.info`, then create a normal PanPlay shortcut.
- Reason: no copy protection, no client, and the smallest protocol.
- Weak point: GameNative and DroidDeck both sign in with the client ID of GOG Galaxy. [V] We found no public way to register our own. See section 8.

### Epic: own Kotlin code, third

- Sign-in: Epic's web page, which returns a one-time code.
- Install: Epic's manifest format with hash-checked parts.
- Launch: some games need a one-time code on the command line at each start.
- Reason for the later place: a more complex format, and the one-time code must stay out of our logs.

### Steam: JavaSteam for the library and downloads, the real client for protected games

- Sign-in: QR code, scanned with the official Steam app. This way PanPlay never sees a password. We leave out password sign-in.
- Install: JavaSteam's download module, after the licence point in section 4 is clear.
- Launch: directly if the game starts without Steam, otherwise through the client from section 5.
- If the Windows client works well in phase 0, it can download games itself. Then phase 2 becomes a comfort feature and can be postponed.

## 7. What we reuse and what is new

**Reuse from PanPlay:**

| Part | File | Use |
|---|---|---|
| Game entry and per-game settings | `Shortcuts.kt`, `LaunchSheet.kt` | An installed store game is a shortcut with two more fields: `store` and `storeId` |
| Starting a game | `Containers.kt` (`runExe`), `XServerActivity.kt` | No change for GOG |
| Background job with progress, error and cancel | `Downloads.kt` (`DownloadTask`) | Runs the store download, unchanged. `HttpLoad` is not used: it is made for one large file from GitHub, and stores send many small parts |
| Page with download, progress and versions | `ComponentsScreen.kt`, `ComponentInstall.kt` | Model for the store page, and for a downloadable Linux runtime |
| Display choice | `DisplayServer.kt` | Termux:X11 for the Linux client test |
| Linux driver build | `scripts/build-glibc.sh`, `scripts/package-glibc.sh` | Driver for the Linux client |

**From outside:** JavaSteam. Its download part also needs xz and zstd, which PanPlay already includes. It also needs protobuf and probably a crypto provider.

**New files for phase 1** (in the same package as the rest of the app, details in section 14): `Redact.kt`, `StoreTokens.kt`, `GogApi.kt`, `GogSignInActivity.kt`, `StoreInstall.kt`, `StoreDownloadService.kt`, `StoresScreen.kt`. Later `SteamStore.kt` and `EpicApi.kt`.

A shared interface for the stores should be written when the second store arrives, not before.

## 8. Rules that apply to every phase

### Sign-in and tokens

- Only the official sign-in: Steam's QR code, and the web pages of GOG and Epic. PanPlay never asks for or stores a password.
- Tokens are encrypted with an AES key from the Android Keystore. If the Keystore fails, the user signs in again. There is no unencrypted fallback.
- The file lies in `noBackupFilesDir/stores/`. Two reasons: the manifest has `allowBackup="true"`, and `ContainerDocumentsProvider` shows the `container` folder to other apps. [V]
- The WebView cookies are deleted directly after the sign-in, because the tokens are enough. "Sign out" deletes the token file.

### Nothing secret in logs

This needs a change in PanPlay. `SessionLogs.kt` writes the shortcut, the full Wine command line and all environment variables into `config.txt`, and the cloud upload sends that folder. There is no redaction today. [V]

- One class `Redact` cleans all text files of a session folder, when the session is collected and again before a zip is made. It removes the stored tokens by their exact value, and also everything that looks like a token, a code or a signed address.
- Epic's one-time code is passed through a file that is deleted at launch, so it is not in our command line.
- JavaSteam's log output stays off. There is no "release build" to rely on: PanPlay ships the debug build. [V]
- A unit test puts known fake secrets through `Redact` and fails if one survives.

### Ownership and copy protection

- The library shows only games that the account owns. There is no way to enter a foreign app ID.
- We do not remove or bypass protection. That excludes Goldberg/gbe_fork, ColdClient, Steamless and replaced `steam_api` files.
- These games need the real Steam client: games with Valve's DRM wrapper, games that restart themselves through Steam, and games that need Steam's online functions. Valve's documentation says that the wrapper starts Steam before the game.
- Some Steam games have no protection and start directly. We cannot know this before a test, so the app must show a clear message: "This game needs the Steam client."

### Store terms and account risk (my reading, not legal advice)

- **Steam:** the Subscriber Agreement restricts unauthorised third-party software that controls Steam's processes, and restricts automation. Valve may close an account after a breach. JavaSteam is such third-party software. Running Valve's unmodified client is the safer way.
- **GOG:** the agreement forbids programs that imitate or redirect the communication with GOG's services. The Galaxy client is optional, and offline installers from the website are clearly allowed.
- **Epic:** the licence forbids reverse engineering and bypassing security, and ends automatically after a breach.
- I found no official interface for third-party launchers at any of the three.
- Similar programs have existed for years. I did not find or search for proof about account bans, so I cannot give a probability.
- **Decided:** the app shows a warning before every sign-in at every store. Without a tap on "I accept" there is no sign-in page. The text is in section 14.
- **Anti-cheat:** online games with EAC, BattlEye or VAC may refuse to run, and could lead to a game ban. We do nothing to get around this and advise against trying.

### Downloads

| Topic | First version |
|---|---|
| Resume | A second run skips finished files and continues half files at the last good part |
| Check | Every part against the hash in the store's manifest |
| Pause and delete | Pause keeps the files. "Delete" removes them after a question |
| Wi-Fi only | On by default, checked before every part |
| Free space | Checked before the start, with a reserve |
| Number of downloads | One game at a time, with a few parts in parallel |
| Android background rules | Foreground service with a notification |

PanPlay has no service today and does not have the permissions `FOREGROUND_SERVICE`, `WAKE_LOCK` and `ACCESS_NETWORK_STATE`. [V] The Android 15 limit of 6 hours for data services applies only to apps that target API 35 or later. PanPlay targets 28. [V] Some phone makers stop background apps anyway, so resume must always work.

### Where games are installed

- **Internal app storage:** `filesDir/games/<store>/<product id>`. Wine sees it through drive Z:. The ID avoids problems with special characters in titles.
- **Not on `/sdcard`.** Starting Windows programs from there made Android's storage service abort on a Poco X6 Pro.
- Removing PanPlay also removes these games. The install dialog must say so.
- "Delete" in the Games tab removes only the shortcut today. Store games need an "Uninstall" action that also removes the files.
- SD card support comes later, after a test on a real card.

## 9. Phases

Sizes are relative: small, medium, large. File paths are relative to `apps/panvk-launcher/app/src/main/java/dev/zenithblue/panvklauncher/`.

### Phase 0: Try the Windows Steam client (small, no app change)

- **User can try:** Steam's official Windows installer in PanPlay 1.4.0, then sign in and start one small game.
- **Files:** none in the app. One work log in `worklogs/`.
- **Risks:** black or empty windows, no network, too little memory. A failure does not stop phase 1.
- **Work order: section 13.**

### Phase 1: GOG, install and play one game, with log redaction (medium)

- **User can try:** sign in to GOG, see the owned Windows games, install one, pause and continue, play, uninstall.
- **Risks:** GOG changes its interface, older games use an older format, some games need extra runtime files.
- **Work order: section 14.** It does not depend on the result of phase 0.

### Phase 2: Steam library and downloads (medium to large)

- **User can try:** sign in with the QR code, see owned games, install one, start a game that does not need the client.
- **Files:** `SteamStore.kt`, `StoresScreen.kt`, `app/build.gradle.kts` (JavaSteam), third-party notices.
- **Tests:** unit tests for choosing the right depots (Windows, language). On the device: sign-in, expired token, one game without protection, one game that needs the client and shows the right message.
- **Risks:** the licence point of the download module, larger APK, changes by Valve, account terms.
- **Before the start:** look at the result of phase 0.
- **Before it ships:** the licence check of JavaSteam's download module (section 4) must be closed. If the answer is bad, we use only JavaSteam's sign-in and library, and the real client downloads the games.

### Phase 3: Steam client as a normal feature (medium)

- **Only if phase 0 passed.** It can then be done before phase 2.
- **User can try:** "Install Steam client" on the Components page, and "Start with Steam" for a game.
- **Files:** `ComponentsScreen.kt`, `Containers.kt`, `Shortcuts.kt`, `XServerActivity.kt`.
- **Work:** download the client only from Valve, install it into the container, start a game through it, and close it cleanly. If possible, let the client find games from phase 2, so that nothing is downloaded twice. [A]
- **Tests:** start, stop, client update, low memory, a game with Steam protection.
- **Risks:** a client update can break it at any time.

### Phase 4: Epic (medium)

- **User can try:** the same as phase 1, with Epic games.
- **Files:** `EpicApi.kt`, the shared parts from phase 1. The Wine command line is also written to `files/logs/run-*.log` and shown on the screen, so the Epic code must not be on it at all.
- **Tests:** unit tests for the binary manifest, and proof that the one-time code is not in `config.txt` or in the upload file. On the device: one game with Epic sign-in and one without.
- **Risks:** changes by Epic, games that need the Epic overlay.

### Phase 5: Experiment with the native Linux Steam client (large)

- **User can try:** a test build in which Steam's window opens on Termux:X11 or a test display. It is not a finished feature.
- **Step 1:** Linux root file system with proot and our glibc driver, and `vulkaninfo` as a normal app. Stop if the driver does not work there.
- **Step 2:** Valve's ARM64 client shows its sign-in window.
- **Step 3:** one game runs with ARM64 Proton.
- **Only then** plan the real feature: a Wayland compositor for gamescope in `XServerActivity.kt` and `DisplayServer.kt`, input, sound, and the runtime as a component.
- **Tests:** memory, number of processes, 30 minutes of play, on a device with at least 12 GB.
- **Risks:** Android kills the processes, proot is slow, Valve changes or withdraws the build, large downloads, and a lot of long-term maintenance.

### Later, only if wanted

Updates with one button, choice of DLC and language, cloud saves, automatic installation of runtime files, SD card. Cloud saves need care: a wrong decision in a conflict destroys saved games. The Steam client already does most of this for Steam games.

### Left out

Amazon, EA, Ubisoft and other stores, buying games in the app, friends, achievements, workshop, Steam emulation, a Linux desktop, and anti-cheat work.

## 10. Decisions

All four were made by the user on 24 December 2026.

| # | Question | Decided | Dropped |
|---|---|---|---|
| 1 | Way for the Steam client | First the Windows client in our container, then Valve's Linux client as an experiment | Linux client directly; Windows client only; no client at all |
| 2 | Order of the stores | GOG, Steam, Epic | Steam first; Epic first |
| 3 | Licence | PanPlay's own code stays MIT, and we write the store code. GameNative and DroidDeck are only examples | Change to GPL-3.0 and reuse their code |
| 4 | Account risk | Sign-in inside PanPlay for all three stores, with a warning that everyone must accept before signing in | Only official clients and installers; Steam only through Valve's client |

**What decision 3 means in practice:** a developer may read GameNative, DroidDeck, gogdl and Legendary to understand a protocol. Nobody copies code, comments, tables or test data from them, also not translated from Python to Kotlin. Section 14 describes the GOG protocol in our own words, so that the developer can work from this document.

**Still open:** the licence check of JavaSteam's download module, before phase 2 ships.

## 11. Not verified

- The Windows Steam client in PanPlay. Phase 0 tests it.
- Our glibc driver with proot, gamescope, Proton ARM64 or the Steam client.
- The Linux client on Termux:X11.
- The current GOG and Epic interfaces. We read code and unofficial documentation, but signed in nowhere. The first step of phase 1 with a real account checks GOG.
- How many GOG games have only the older format, which phase 1 does not support.
- Whether a download continues for hours with the screen off on phones with strict battery rules.
- Which client ID Epic sign-in uses in the other projects.
- Whether JavaSteam's download module is free of GPL obligations.
- How often stores act against accounts that use third-party launchers.
- How Android 13 and later show the notification question for an app with target 28.
- JavaSteam's effect on the APK size.

## 12. Sources

**GameNative**

- https://github.com/utkarshdalal/GameNative and https://github.com/utkarshdalal/GameNative/releases
- https://github.com/utkarshdalal/GameNative/blob/master/app/src/main/java/app/gamenative/service/SteamService.kt
- https://github.com/utkarshdalal/GameNative/blob/master/app/src/main/java/app/gamenative/utils/SteamUtils.kt
- https://github.com/utkarshdalal/GameNative/blob/master/app/src/main/java/app/gamenative/ui/screen/xserver/XServerScreen.kt
- https://github.com/utkarshdalal/GameNative/blob/master/app/src/main/java/app/gamenative/ui/PluviaMain.kt
- https://github.com/utkarshdalal/GameNative/blob/master/app/src/main/java/app/gamenative/service/epic/EpicDownloadManager.kt
- https://github.com/utkarshdalal/GameNative/blob/master/app/src/main/java/app/gamenative/service/gog/GOGConstants.kt

**DroidDeck**

- https://github.com/Droid-Deck/DroidDeck and https://github.com/Droid-Deck/DroidDeck/releases
- https://github.com/Droid-Deck/DroidDeck/blob/main/docs/development/arm64-steam-client.md
- https://github.com/Droid-Deck/DroidDeck/blob/main/docs/development/x86-64-steam-client.md
- https://github.com/Droid-Deck/DroidDeck/blob/main/docs/development/stores.md
- https://github.com/Droid-Deck/DroidDeck/blob/main/docs/development/mali-venus.md
- https://github.com/Droid-Deck/DroidDeck/blob/main/docs/development/low-memory.md
- https://github.com/Droid-Deck/DroidDeck/blob/main/docs/development/proot-performance.md
- https://github.com/Droid-Deck/DroidDeck/blob/main/docs/phantom-processes.md
- https://github.com/Droid-Deck/DroidDeck/blob/main/app/src/main/java/com/droiddeck/launcher/stores/StoreAccounts.kt
- https://github.com/Droid-Deck/DroidDeck/blob/main/app/src/main/java/com/droiddeck/launcher/stores/epic/EpicLogin.kt

**Building blocks**

- https://github.com/Longi94/JavaSteam
- https://github.com/SteamRE/DepotDownloader
- https://github.com/derrod/legendary
- https://github.com/Heroic-Games-Launcher/heroic-gogdl
- https://github.com/Sude-/lgogdownloader
- https://gogapidocs.readthedocs.io/en/latest/ (pages auth, listing, galaxy)
- https://github.com/Lariaa/GameLauncherResearch/wiki/GoG-:-Installing-games
- https://github.com/Heroic-Games-Launcher/heroic-gogdl/blob/main/gogdl/dl/objects/v2.py and `gogdl/dl/workers/task_executor.py`, `gogdl/launch.py`

**Terms and platform documentation**

- https://store.steampowered.com/subscriber_agreement/
- https://partner.steamgames.com/doc/features/drm
- https://store.steampowered.com/about/ (official installer)
- https://support.gog.com/hc/en-us/articles/212632089-GOG-User-Agreement
- https://legal.epicgames.com/store/eula
- https://developer.android.com/develop/background-work/services/fgs/timeout

**Reports and news (weaker evidence)**

- Windows client in Winlator, forum report: https://steamcommunity.com/discussions/forum/0/601910081412563110
- 64-bit Windows client: https://www.techpowerup.com/344312/steam-client-officially-moves-to-64-bit-on-windows-11-and-windows-10
- Steam on ARM64 Linux: https://discourse.ubuntu.com/t/canonical-s-steam-snap-is-now-stable-on-arm64/83664

**Our repository**

- `docs/RUN-PC-GAMES-ON-MALI.md` for the glibc driver test
- `NOTICE.md` and `LICENSES/` for the licences
- `apps/panvk-launcher/` for the app

## 13. Work order: phase 0, the Windows Steam client

**Goal:** know whether Valve's Windows client works in PanPlay 1.4.0 without changes, and if not, what exactly stops it.

**Limit:** two devices and the five attempts below. This is a test, not a repair. Do not change the app.

### 13.1 What you need

- PanPlay built from `main` after the 1.4.0 commits, with a finished container.
- One device with 8 GB of memory and one with 12 GB or more. At least 10 GB of free internal storage on each.
- Only devices that belong to the user. **Never sign in on a rented or remote test device.**
- The user, for about 15 minutes per device, for the sign-in.

### 13.2 What only the user does

1. Decide on the account. A second Steam account for tests is better than the main account.
2. Have the official Steam app on a phone, signed in to that account.
3. Read and accept Steam's terms in the installer and in the client.
4. Scan the QR code in the Steam window with the Steam app. This way no password is typed on the test device. If there is no QR code, the user types the password personally. Nobody else asks for it, types it or writes it down.
5. Choose a small game that the account owns: single player, no anti-cheat, below 2 GB.
6. After the test: sign out in the Steam client, and remove the device in the account settings on Steam's website.

### 13.3 Steps

1. On the device, open https://store.steampowered.com/about/ in the browser and download `SteamSetup.exe`. The link must lead to a `steamstatic.com` address. Note the date and the SHA-256 of the file.
2. In PanPlay: Games, "Add game", "Browse for .exe", choose `SteamSetup.exe` in Download. Name: "Steam setup". Start it and install to the suggested folder.
3. Leave "Run Steam" ticked at the end. The client now updates itself and restarts, probably more than once. PanPlay waits for all Wine processes, so do not press Stop. Give it 20 minutes. When the sign-in window appears, do not sign in yet: close it.
4. When the session has ended, add a second game: name "Steam", executable `C:\Program Files (x86)\Steam\steam.exe` typed into the field. The field accepts paths on C:. [V]
5. Start "Steam" with attempt A of the table. Go on to the next attempt only if the sign-in window is not usable. Change one thing at a time.
6. **Before the sign-in:** Settings, turn on "Gaming mode". PanPlay then makes no session report. [V] The reports have no redaction yet.
7. The user signs in (13.2).
8. Install the small game in Steam and start it. Play for 15 minutes.
9. Close the game, then Steam, with their own menus. Start "Steam" again: the user should still be signed in.
10. Repeat on the second device, with the attempt that worked.

| Attempt | Setting in "Edit game" | Why |
|---|---|---|
| A | Nothing | The base |
| B | Arguments: `-nofriendsui -nochatui -nointro -nobigpicture -tcp` | A part of what GameNative uses. `-silent` is left out, because it hides the window |
| C | As B, and in Environment one line with `WINEDLLOVERRIDES=` and PanPlay's default value without `;nsiproxy.sys=d` | Tests the network driver. Copy the default from the environment part of a session report of attempt A. A value here replaces the whole default [V] |
| D | As the best of A to C, and the argument `-cef-disable-gpu` | For a black window. The effect of this argument is not confirmed [A] |
| E | As the best of A to D, resolution 1280x720 and Box64 instead of FEX | Last try. Box64 concerns only 32-bit programs, such as the installer |

Not allowed: replacing or patching Steam's own files, or using a "webhelper wrapper" from the internet. Several macOS projects do that. If only that would help, write it down and stop.

### 13.4 What to measure

Use one simple adb command at a time. Measure at the sign-in window, in the library, and 10 minutes into the game.

| What | How |
|---|---|
| Free memory | `adb shell cat /proc/meminfo`, the lines `MemAvailable` and `SwapFree` |
| Number of processes and their memory | `adb shell ps -A -o PID,PPID,RSS,NAME`, only the lines of PanPlay's user |
| Kills by Android | `adb logcat -d`, search for `lmkd` and `PhantomProcess` |
| Time | From start to a usable sign-in window, and to the running game |

### 13.5 Privacy of the test data

- Do not upload or share a session report of a run with a signed-in Steam.
- Do not copy these files off the device: Steam's folders `config`, `userdata` and `logs`, and `local.vdf`. They can contain sign-in data.
- No screenshot of the QR code, the account name or the friends list.
- `files/logs/run-*.log` may be read for errors. Quote single lines in the work log, after a look for names and tokens.

### 13.6 Passed or not

**Passed** means all of these, on at least one device:

1. The sign-in window is readable and usable, and the QR code can be scanned.
2. The library opens, and one game installs completely.
3. The game starts from Steam, shows a picture and reacts to input.
4. The session lives for 15 minutes in the game without a kill by Android.
5. After a restart of Steam the user is still signed in.

**Partly passed:** points 1 and 2 work, but the game or the memory fails. **Failed:** point 1 or 2 fails after attempt E.

| Result | What happens next |
|---|---|
| Passed | Phase 3 can start after phase 1. The 8 GB result decides what we tell users about memory |
| Partly passed | The coordinator decides, with the size of the needed fix. Phase 1 goes on |
| Failed | Phase 3 waits. Phase 1 goes on, and the Linux experiment (phase 5) becomes more important |

**A known risk:** Proton has special code that connects Windows games to a Steam client outside Wine. With a Windows client inside Wine this code can get in the way. If the client works but a game says "Steam is not running", note exactly that. [A]

**Deliverable:** one file `worklogs/panplay-steam-windows-client.md` with the devices, versions, a table of the attempts, the measurements, the error lines, the result, and the smallest fix that seems necessary. No account data.

## 14. Work order: phase 1, GOG and log redaction

**Goal:** a user signs in to GOG, installs one owned Windows game, and plays it. No secret reaches a log or an upload.

All Kotlin files are in `apps/panvk-launcher/app/src/main/java/dev/zenithblue/panvklauncher/`, tests in `apps/panvk-launcher/app/src/test/java/dev/zenithblue/panvklauncher/`. New files begin with `// SPDX-License-Identifier: MIT`. No new library is needed.

### 14.1 Order

Each step is one commit that builds and passes its tests.

| Step | Content | Size | Depends on |
|---|---|---|---|
| 1 | Log redaction | small | – |
| 2 | Token storage | small | 1 |
| 3 | GOG protocol: parsing and requests | medium | 2 |
| 4 | Sign-in page and warning. **First check with a real account** | small | 3 |
| 5 | Installer: download, check, continue, uninstall | medium | 3 |
| 6 | Foreground service and Wi-Fi rule | small | 5 |
| 7 | Stores page, Games tab, shortcut fields | medium | 4, 5, 6 |
| 8 | Device tests, changelog, documentation | small | 7 |

If the check in step 4 fails, stop and report before step 5.

### 14.2 Step 1: log redaction

New file `Redact.kt`:

```kotlin
object Redact {
    const val GONE = "[removed]"
    /** [secrets]: exact values to remove, besides everything that looks like a secret. */
    fun text(s: String, secrets: Collection<String> = emptyList()): String
    /** Cleans every .log, .txt and .json file below [dir], in place. */
    fun folder(dir: File, secrets: Collection<String> = emptyList())
}
```

Rules of `text`, in this order:

1. Every value in `secrets` with 8 or more characters becomes `[removed]`.
2. `Bearer` or `Basic` followed by a value: the value goes.
3. The query of every http and https address goes: `https://host/path?[removed]`. This covers sign-in codes and signed download links.
4. The value after these names goes, ignoring case: `access_token`, `refresh_token`, `id_token`, `session_id`, `client_secret`, `token`, `hmac`, `AUTH_PASSWORD`, `epicovt`. Allow an optional quote, also an escaped one (`\"`), then `=` or `:`, then an optional quote. The value ends at a quote, backslash, space, `&`, `,`, `/` or `}`.

`folder` reads a file, cleans it, and writes it only if something changed. If a file cannot be cleaned, it is deleted. A lost log is better than a leaked token.

Changes in `SessionLogs.kt`, two calls:

- in `collect()`, directly before `prune(ctx)`: `Redact.folder(dir, …)`. At this place all files of the session exist, also `logcat.txt`, `config.txt` and `session.json`.
- in `buildCloudZip()`, directly before `manifest.json` is written and hashed files are listed ("3. Staged files array"): `Redact.folder(stageDir, …)`. This also covers old sessions, and sessions where the app died in `collect()`. It must be before the list, because the list contains facts about the files.

In step 1 the second argument is empty. Step 2 passes `StoreTokens.secrets(ctx)`.

Test `RedactTest.kt`:

- each rule with a made-up secret: header, JSON, JSON inside a JSON string, command line, address with query, address with `token=` in the path;
- a `session.json` with secrets is still valid JSON afterwards;
- normal lines stay the same: `exit=0`, `code 5`, a DXVK line, a Wine path, an address without a query;
- `folder` cleans files in subfolders and leaves a `.png` alone;
- a text of 4 MiB is cleaned in less than 2 seconds, so that no rule is slow.

### 14.3 Step 2: token storage

New file `StoreTokens.kt`:

```kotlin
class Tokens(val access: String, val refresh: String, val expiresAt: Long, val userId: String)

object StoreTokens {
    fun load(ctx: Context, store: String): Tokens?      // null: signed out, or the file cannot be opened
    fun save(ctx: Context, store: String, t: Tokens)
    fun delete(ctx: Context, store: String)
    fun secrets(ctx: Context): List<String>             // access and refresh tokens of all stores, for Redact
    internal fun seal(key: SecretKey, plain: ByteArray): ByteArray   // 12 bytes IV, then AES/GCM text
    internal fun open(key: SecretKey, sealed: ByteArray): ByteArray
}
```

- File: `noBackupFilesDir/stores/<store>.bin`, written to a temporary file and renamed.
- Key: Android Keystore, alias `panplay-stores`, AES-256, GCM, no padding, no user authentication (a download may need a new token while the screen is off).
- If the key is gone or the file is damaged, delete the file and return `null`. The user signs in again. Never store a token without encryption.
- `secrets` must never throw. An error there must not stop the session report.

Test `StoreTokensTest.kt` with a normal AES key, because the Keystore does not exist in JVM tests: `open(seal(x)) == x`, two calls of `seal` give different bytes, one changed byte makes `open` fail.

### 14.4 Step 3: GOG protocol

New file `GogApi.kt`. Everything here comes from the unofficial documentation in section 12 and from reading how other programs behave. [V] for the documentation, [A] for "it still works today".

| Purpose | Request | Sign-in token |
|---|---|---|
| Sign-in page | `https://auth.gog.com/auth` with `client_id`, `redirect_uri=https://embed.gog.com/on_login_success?origin=client`, `response_type=code`, `layout=client2`, `state=<random>` | no |
| Code to tokens | `GET https://auth.gog.com/token` with `client_id`, `client_secret`, `grant_type=authorization_code`, `code`, `redirect_uri` | no |
| New tokens | the same address with `grant_type=refresh_token` and `refresh_token` | no |
| Owned games | `https://embed.gog.com/account/getFilteredProducts?mediaType=1&page=<n>`, until `totalPages` | yes |
| Builds | `https://content-system.gog.com/products/<id>/os/windows/builds?generation=2` | yes |
| Build description | the `link` of the build, zlib-compressed JSON | no |
| File list | `https://gog-cdn-fastly.gog.com/content-system/v2/meta/<aa>/<bb>/<manifest>`, zlib-compressed JSON | no |
| Signed addresses for parts | `https://content-system.gog.com/products/<id>/secure_link?generation=2&_version=2&path=/` | yes |
| One part | the signed address with `/<aa>/<bb>/<compressedMd5>` added to its `path` parameter | no |

`<aa>` and `<bb>` are the first two and the next two characters of the name that follows.

**Client ID and secret:** take both values from the page "Authentication" of the GOG API documentation. They belong to GOG Galaxy and are public there. This is part of the account risk that the user accepted.

```kotlin
class GogGame(val id: String, val title: String)
class GogBuild(val id: String, val version: String, val link: String)
class GogRepo(val baseId: String, val depots: List<GogDepot>, val dependencies: List<String>)
class PlayTask(val path: String, val arguments: String, val workingDir: String)
class GogDepot(val productId: String, val manifest: String, val languages: List<String>, val bits: List<String>)

object GogApi {
    const val STORE = "gog"
    suspend fun signIn(ctx: Context, code: String)                 // code to tokens, then StoreTokens.save
    suspend fun games(ctx: Context): List<GogGame>
    suspend fun build(ctx: Context, id: String): GogBuild
    suspend fun files(link: String, language: String): Pair<GogRepo, StoreFiles>
    fun parts(ctx: Context, id: String): suspend (StoreChunk) -> ByteArray   // the "fetch" of StoreInstall

    // pure functions, tested without a network:
    internal fun parseGames(json: String): Pair<List<GogGame>, Int>          // the games and totalPages
    internal fun pickBuild(json: String): GogBuild?
    internal fun parseRepo(json: String): GogRepo
    internal fun pickDepots(r: GogRepo, language: String): List<GogDepot>
    internal fun parseFiles(json: String): StoreFiles
    internal fun partUrl(endpoint: JSONObject, compressedMd5: String): String
    internal fun unzlib(data: ByteArray, max: Int): ByteArray                // plain JSON is returned as it is
    internal fun playTask(infoJson: String): PlayTask?
}
```

Rules:

- **Requests:** `HttpURLConnection` with `https` only, 15 s to connect, 30 s to read, user agent `PanPlay`. Do not follow redirects when a token is sent. Limit every answer: 64 MiB for JSON.
- **Errors:** look at the response code before opening the stream. The message of Java's own exception contains the whole address, and for `auth.gog.com/token` the address contains the secrets. Our exception says only "HTTP 403" and the purpose.
- **Token:** get a new one when less than 60 seconds are left, or once after an answer 401. One `Mutex`, so that two parts do not renew at the same time. Save the new pair before using it. If GOG refuses the refresh token, delete the tokens and say "Sign in to GOG again."
- **Games:** keep entries with `isGame` and `worksOn.Windows`.
- **Build:** the first entry with `generation` 2, no `branch` and `public` true. If there is none: "This game uses an older GOG format that PanPlay does not support yet. You can download the offline installer from gog.com and start it with Add game."
- **Depots:** only those with `productId` equal to `baseProductId` (no DLC). `osBitness` is empty or contains `64`. `languages` contains `*` or the chosen language.
- **Language:** the language of the device. Compare the first part, so that `en` and `en-US` match. If the game does not have it, use English. If there is no English, use the first language in the list.
- **Files:** entries of type `DepotFile`. Skip files with the flag `support`; they belong to GOG's own installer. `DepotDirectory` becomes an empty folder. An entry `DepotLink` stops the installation with "not supported yet".
- **Part address:** replace each `{name}` in `url_format` with the value from `parameters`. Use the endpoints that list generation 2, best `priority` first. After two failures of one endpoint take the next one. After 401 or 403 ask for new signed addresses.
- **Priority:** the documentation does not say whether a high or a low number is better. Start with the first entry of the list, as the other programs do.
- **Start entry:** read `goggame-<id>.info`. In `playTasks` take the entry with `isPrimary` and type `FileTask`, otherwise the first `FileTask`. It gives `path`, `arguments` and `workingDir`.

Test `GogApiTest.kt` with short, hand-written JSON (invented names and IDs, nothing copied from an account): several pages of games, a game without Windows, a build list with old, private and good entries, the language rules, 32-bit depots, `support` files, all kinds of `url_format`, zlib and plain JSON, an answer that is too long, `playTasks` without a primary entry, and an info file with a byte order mark.

### 14.5 Step 4: sign-in page and warning

New file `GogSignInActivity.kt`, a normal activity with one `WebView`, in the manifest with `exported="false"` and the same `configChanges` as `SessionLogsActivity`.

- `javaScriptEnabled` and `domStorageEnabled` on. `allowFileAccess` and `allowContentAccess` off. No JavaScript interface. Only `https` pages.
- Call `WebView.setWebContentsDebuggingEnabled(false)`. PanPlay ships a debuggable app, and the WebView may otherwise be open for inspection over USB. [A]
- `state` is 16 random bytes from `SecureRandom` as hex text.
- In `shouldOverrideUrlLoading`: when the address starts with `https://embed.gog.com/on_login_success`, stop loading, compare `state`, read `code`, and call `GogApi.signIn`. Never log the address.
- Then remove all cookies and the web storage, set `RESULT_OK` and finish. Do the same cleaning when the user leaves the page.
- The host of the page is shown at the top, so that the user sees where the password goes.
- A CAPTCHA on GOG's page is solved by the user. Sign-in through Google may be refused inside a WebView. Then the user needs a GOG password. [A]
- No WebView on the device: show "Android System WebView is missing."

**The warning** is a dialog before every sign-in. "Cancel" is the default. Text:

> **Before you sign in to GOG**
>
> PanPlay is not made or approved by GOG. GOG offers no official way for other apps to download your games. PanPlay uses the same connection as GOG's own program.
>
> GOG's terms do not allow every program to do this. GOG could block the sign-in or limit your account. PanPlay cannot help you with that.
>
> You sign in on GOG's own page. PanPlay never sees or stores your password. It stores a sign-in key, encrypted, on this device only.
>
> [Cancel] [I accept, continue]

**Check with a real account.** The user signs in personally on the test device. Then a debug run lists the games and reads the file list of one small game. Write down only the numbers of games, files and bytes. Pass: all three are plausible. Fail: note the step and the HTTP code, and stop.

### 14.6 Step 5: installer

New file `StoreInstall.kt`. Only `start` and `check` call `GogApi`. The internal functions know nothing about GOG, so that Steam and Epic can use them later. The three small classes `StoreChunk`, `StoreFile` and `StoreFiles` are already written in step 3, because the parser returns them.

```kotlin
class StoreChunk(val id: String, val packedSize: Long, val md5: String, val size: Long)   // id = MD5 of the packed bytes
class StoreFile(val path: String, val chunks: List<StoreChunk>)
class StoreFiles(val files: List<StoreFile>, val folders: List<String>)

class StoreGame(                        // = .panplay-store.json in the game folder
    val store: String, val id: String, val title: String, val buildId: String, val version: String, val link: String,
    val language: String, val installed: Boolean, val dependencies: List<String>)

object StoreInstall {
    val task = DownloadTask()           // one game at a time
    fun root(ctx: Context, store: String, id: String): File          // filesDir/games/<store>/<id>
    fun list(ctx: Context, store: String): List<StoreGame>
    fun start(ctx: Context, game: GogGame)                            // new, or continue
    fun check(ctx: Context, game: StoreGame)                          // verify, then load what is bad
    fun uninstall(ctx: Context, game: StoreGame): String?             // null, or the reason why not

    internal fun clean(files: StoreFiles): StoreFiles                 // safe paths, one spelling per folder
    internal fun missing(root: File, files: StoreFiles): Long         // bytes that are still to write
    internal suspend fun write(root: File, files: StoreFiles, fetch: suspend (StoreChunk) -> ByteArray, onBytes: (Long) -> Unit)
    internal suspend fun verify(root: File, files: StoreFiles): List<StoreFile>
}
```

**Paths (`clean`).** The file list comes from the internet, so it is not trusted.

- Replace `\` with `/`, remove one leading `/` (GOG's own lists have it). Do not refuse it.
- Refuse the whole installation for an empty part, `.`, `..`, `:`, a control character, or the name `.panplay-store.json`.
- Check the canonical path against the root as `SafeZip` does.
- Android's file system knows upper and lower case, Windows does not. If two entries write `Data` and `data`, use the first spelling for both.
- The product ID must consist of digits, because it becomes a folder name.

**Install.**

1. Read the build, or the saved `link` if the folder already has a state file. A continued download must not mix two versions.
2. Need = `missing()` + 500 MiB. Compare with `filesDir.usableSpace`, as `ComponentInstall` does.
3. Write the state file with `installed: false`. It comes after the space check, so that a refused installation leaves no folder.
4. Write the files with `write()`.
5. Write the state file with `installed: true`. Step 7 adds the shortcut at this place.

**`write()`.**

- A file with the right name and size counts as finished. "Check files" finds a finished file with wrong content.
- A file in progress has the ending `.panplay-part`. To continue, add up the sizes of its parts as long as they fit into the length, cut the file there, and go on with the next part.
- Load up to four parts at the same time, across file borders, and write them in order with one writer. Keep them in packed form, so that at most about four packed parts are in memory. Refuse a part of more than 64 MiB.
- For each part: length and MD5 of the packed bytes, unpack with `Inflater`, then size and MD5 of the unpacked bytes. MD5 only finds transfer errors. The protection against a foreign file is `https`.
- After the last part rename the file. A file without parts is created empty.
- A part gets five tries with a growing pause, after every kind of failure, because after two failures another server of GOG gets its turn. Only errors that another try cannot change stop at once: signed out, no Wi-Fi, an unknown answer.
- Check for cancel at least every 64 KiB. Cancel means pause: everything stays.

**Errors** must be `UserMessage`, because `downloadError()` otherwise names GitHub:

| Cause | Text |
|---|---|
| Network | "The connection to GOG failed. The loaded files are kept. Tap Continue to try again." |
| Storage full | "The device ran out of free space. The loaded files are kept. Free some space, then tap Continue." |
| Wrong part after all tries | "GOG sent a damaged file. Try again later." |
| Signed out | "Sign in to GOG again. The loaded files are kept." |
| No Wi-Fi | "Paused: no Wi-Fi. Tap Continue when you are connected, or allow other networks." |

**Uninstall.** Only through `ContainerManager.whenIdle`, so not while a game runs, and not while this game downloads. Check that the folder is directly below `filesDir/games/<store>`. First rename the folder into `ContentManager.staging`, so that the game is there or gone, also if the app dies. Then delete the shortcut that PanPlay made: same `store` and `storeId`, and a program inside the game's folder (from step 7 on). A copy of a shortcut has no `store`; it belongs to the user and stays, like every shortcut that the user made. Last, delete the renamed folder with `ContentManager.deleteTree`, which does not follow links.

Test `StoreInstallTest.kt` with a `fetch` function that reads from a map, no network:

- files of several parts, an empty file, an empty folder;
- cancel in the middle, then continue: the result is right, and finished parts are not loaded again;
- a `.panplay-part` file that ends inside a part;
- wrong packed MD5, wrong size, a part that unpacks to more than its size;
- `fetch` fails twice and then works; `fetch` always fails;
- bad paths: `../x`, `//x`, `C:\x`, `a//b`, `.panplay-store.json`; `/x` becomes `x`;
- `Data/a` and `data/b` end in one folder;
- `verify` finds a changed byte and a missing file;
- `missing` before, during and after.

### 14.7 Step 6: background and Wi-Fi

New file `StoreDownloadService.kt`, a started service with `exported="false"`.

- `StoreInstall.start` first starts the task and then the service with `startForegroundService`.
- The service calls `startForeground` at once, then follows `StoreInstall.task.progress`, updates the notification at most once per second, and stops itself when the progress is `null`.
- It holds a partial wake lock while it runs. `START_NOT_STICKY`: after a kill the user taps Continue.
- A tap on the notification opens `MainActivity`. The channel is "Game downloads" with low importance.
- New permissions in the manifest: `FOREGROUND_SERVICE`, `WAKE_LOCK`, `ACCESS_NETWORK_STATE`. The service type `dataSync` is not needed for target 28. Add a comment that it is needed when the target rises.
- If the user refuses notifications, the download goes on.

**Wi-Fi rule:** a switch "Only on Wi-Fi" on the Stores page, on by default, stored in the preferences "launcher" as `stores_wifi_only`. Before each part ask `ConnectivityManager.isActiveNetworkMetered`. If it is true and the switch is on, stop with the message above.

### 14.8 Step 7: Stores page, Games tab, shortcut

**`Shortcuts.kt`:** two new fields at the end of `Shortcut`: `store: String = ""` and `storeId: String = ""`. Read them in `fromJson`. In `toJson` write them only if they are not empty, as `components` does.

**Making the shortcut:**

- name = title, `exe` = full Android path of the start entry, `args` = its arguments, `store = "gog"`, `storeId` = ID.
- Find the file without regard to upper and lower case, and only inside the game folder.
- If there is no usable start entry, use `ShortcutStore.findExeIn(folder)`. If that finds nothing: "Installed, but PanPlay did not find the program to start. Use Add game."
- If a shortcut with this `store` and `storeId` exists, change nothing.
- PanPlay always starts a program in its own folder. Some GOG games want another folder (`workingDir`). In phase 1 we only write a line to the log. This limit gets a `shortcut:` comment in the code.

**Hidden for now:** only a build with `-Pstores=true` shows the page, until a real sign-in and a real download have worked.

**New file `StoresScreen.kt`:** `StoresPage(onDismiss)`, a full-screen `Dialog` built like `ComponentVersionsPage`.

- Signed out: a short text and "Sign in to GOG".
- Signed in: a search field, "Only on Wi-Fi", the list of games as text, "Sign out" and "Load again" in the top bar.
- A game that is not installed: "Install". A tap first loads the file list, then asks: size, free space, "Removing PanPlay also removes this game".
- Downloading: `BusyCard` with progress and "Pause". Paused: "Continue" and "Delete".
- Installed: "Play from the Games tab", "Check files", "Uninstall". If its shortcut was deleted: "Add to Games".
- If `dependencies` is not empty: "This game may need: …". PanPlay does not install them in phase 1.
- Installed and paused games are shown without a network and without a sign-in.

**`GamesScreen.kt`:**

- A button "Stores" as the first item of the grid. It opens `StoresPage`. No sixth tab.
- `refresh()` also after a change of `StoreInstall.task.revision`.
- The delete dialog for a game with `store`: "Remove from Games only" and "Uninstall, frees <size>". For the second one add: "Saved games inside the game folder are deleted too."

Test `ShortcutStoreFieldsTest.kt`: the two fields survive write and read, a game without them has no such keys in its file, an old file still loads.

### 14.9 Step 8: tests on a device, and documents

Run the unit tests with `./gradlew --no-daemon testDebugUnitTest` in `apps/panvk-launcher`, with the same `-P` options as the build in `docs/DEVELOPMENT.md`. Follow the project's rule for the SSD temperature before and during builds.

The user signs in personally. Needed: a GOG account with one small game and one game of more than 10 GB.

| # | Test | Passed when |
|---|---|---|
| 1 | Install a small game, play, exit | The game runs. The session report opens |
| 2 | Look for secrets in the zip of test 1 and in the files of `files/sessions` | A search for the first 12 characters of both tokens finds nothing. The developer does this on the device and writes down only "found" or "not found" |
| 3 | Pause and continue | Finished files are not loaded again |
| 4 | Force stop the app in the middle, then continue | As 3 |
| 5 | Turn off Wi-Fi in the middle | A clear message, no loading over mobile data |
| 6 | Game of more than 10 GB, 30 minutes with the screen off, on battery | The download goes on, or it can be continued without loss |
| 7 | Too little free space | A message before the start |
| 8 | "Check files" after changing one byte in a file | Only this file is loaded again |
| 9 | Uninstall | Folder and shortcut are gone. Other games are untouched |
| 10 | Sign out | The token file is gone. Installed games still start |
| 11 | Start a game while another one downloads | Both work, or the limit is documented |
| 12 | Cancel the warning | No sign-in page opens |

Documents in the same commit: `CHANGELOG.md`, the lists in `WhatsNew.kt`, `apps/panvk-launcher/docs/GAME-SHORTCUTS.md` (the two fields). The version number is set at the release, not here.

**Phase 1 is finished** when tests 1 to 5, 7 to 10 and 12 pass on two devices, and the results of 6 and 11 are written down.

### 14.10 Not in phase 1

DLC, choice of language, updates, cloud saves, runtime files (`dependencies`), GOG's registry script, the older GOG format, cover pictures, SD card, and more than one download at a time. Each one can be added later without changing the parts above.
