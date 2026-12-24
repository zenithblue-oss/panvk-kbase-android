# Built-in display server and controller input

Applies to PanPlay (`apps/panvk-launcher`). Status 2026-10-03. Display: implemented, device results in `tests/results/builtin-xserver/`. Controller: implemented, see "Controller status".

## Display: choice

In-process X server taken from Winlator (`com.winlator.xserver`, pure Java, ~8k lines) plus its epoll/ancillary-fd JNI connector, a GLES compositor (`XServerView`/`GLRenderer`) and `TouchpadView`.
Pinned: https://github.com/brunodev85/winlator `db6d7aa446b5607b48ac2ee36dc4333799ff3dc7` (last upstream commit with app source). Details in `third_party/winlator/README.md`.

- Wine (`winex11.drv`, libX11) connects to `<imagefs>/usr/tmp/.X11-unix/X0`, the dir Wine's TMPDIR already points at. `DISPLAY=:0`.
- Present path used by PanVK (Xlib/XCB `PutImage`) hits core X11 `PutImage` in `xserver/requests/DrawRequests`. MIT-SHM is served too (SysV broker socket `ANDROID_SYSVSHM_SERVER`, Winlator's `libandroid-sysvshm.so` already in the imagefs). Settings toggle "MIT-SHM present".
- Window map, keyboard and pointer events, resize of the root, cursor: all in the Java server. Input comes from `XServerActivity` (hardware keyboard, mouse, touchpad-style touch).
- Termux:X11 stays as fallback: Wine tab switch "Built-in X server (off = Termux:X11)". Default is built-in.

### License

| Piece | License | Consequence |
|---|---|---|
| Winlator X server, connector, renderer, TouchpadView (vendored) | LGPL-2.1 | Files keep LGPL-2.1, headers/README mark our edits, source is in this repo, so the APK can be rebuilt with a modified copy. No relicensing. |
| Launcher glue (`BuiltinXServer.kt`, `XServerActivity.kt`, gamepad files) | MIT (repo scaffolding) | Calls the LGPL code as a library. |
| Termux:X11 (rejected) | GPL-3.0 | Embedding makes the whole APK GPL-3.0 and conflicts with the MIT scaffolding policy in `NOTICE.md`. |
| GameNative's copy of the X server (rejected) | GPL-3.0 | Same problem. Upstream Winlator is the cleaner LGPL source. |
| Winlator-Ludashi | GitHub says MIT, but it is a fork of LGPL code | Not trusted to relicense; also carries HWC/DRI3 bypass code we do not need. |

Not legal advice. `NOTICE.md` should get a Winlator LGPL-2.1 entry before a release.

### Alternatives rejected

- Embed Termux:X11 (Lorie): C Xorg fork (`libXlorie`) with its own build chain, plus GPL-3.0. Too heavy and wrong license.
- Write a new X server: weeks of work, Winlator's passes real Wine already.
- Keep Termux:X11 only: separate app, needs a Termux TMPDIR socket, user setup. Kept as fallback.
- `fb.bin` framebuffer viewer (`ScreenActivity`): not an X server, cannot serve DISPLAY.
- Wayland/AHB zero-copy (see launcher plan): out of scope here, the Java server can be swapped later without changing the Wine side.

### Known limits

- No XKB, RANDR, RENDER, XFIXES extensions (Winlator does not ship them); XInput2 only as far as raw mouse motion and buttons need it. Proton feeds DirectInput and raw input from those raw events, not from core pointer events. DRI3 removed (needs AHardwareBuffer import, not available on Mali kbase).
- Graphical runs preload the rootfs's `libXfixes.so.3`. Proton 11.0-3's winex11 unloads the library when the server has no XFIXES, but its `SetCursorPos` still calls it, so a cursor warp would jump into unmapped memory. While the library is loaded, those calls return without sending a request.
- A container on Proton 11.0-2 does not move to 11.0-3 while the user has an own Proton installed that is newer than 11.0-3 or is named `11.0-3-arm64ec`. PanPlay then takes the component as up to date and does not install its own 11.0-3. Games keep running on 11.0-2. To move on, remove the own Proton in Components and install PanPlay's.
- A user's own build named `11.0-3-arm64ec` is stored in `container.json` under that version (`use_Proton`). If the user later installs PanPlay's build of the same name, the container still counts as the user's choice and stays on that version after later updates.
- `WinHandler` is stubbed: no relative-mouse injection into Wine, no bring-to-front. Games that grab the mouse in relative mode need the touchpad cursor instead.
- A graphical launch makes sure `user.reg` holds `GrabPointer=N` and `UseEGL=Y` under `HKCU\Software\Wine\X11 Driver`. It edits the file while no wineserver runs: a `reg add` right before the launch was lost, because the cleanup kills wineserver before it saves the registry.
- A client's own pointer grab gets button presses, motion and releases through the grab. Upstream delivered presses only to listeners on the grab window, so core clicks were lost while Wine clipped the cursor.
- Software present only (CPU copy). Performance claims in the test results are for that path.
- FPS limit (`FramePacer`): the X server leaves the next picture of a game unread until it is due, and a `timerfd` wakes it at that time. Mesa has at most two frames on the way, so the game itself waits, for Vulkan (DXVK, vkd3d-proton) and for OpenGL (Zink). A change counts from the next frame on. DXVK's and vkd3d-proton's own limits are used only with Termux:X11.
- In-game menu (`GameMenu`): the pages Quick, Display, Controls, Performance and Session. What it changes counts at once. The FPS limit, the touch layout and the controller config are stored for the game; the filled screen and MangoHud on or off count for the session. MangoHud reads its config file again when it changes. It can only be loaded at the start, so it is always loaded, and hidden when it is off in the settings; `DISABLE_MANGOHUD=1` in the variables of a game keeps it out.

## Controller

Chosen: SDL virtual joystick via an LD_PRELOAD shim (own code, `app/src/main/cpp/padshim.c`).

- Proton's `winebus.so` has an SDL backend only (no udev, Android apps cannot read `/dev/input`). Imagefs ships SDL 2.32.6 with `SDL_JoystickAttachVirtualEx`.
- `GamepadBridge` maps Android `KeyEvent`/`MotionEvent` (SOURCE_GAMEPAD/JOYSTICK) and the touch overlay to `files/gamepad_shm/gamepad.mem`: four blocks of 64 bytes, one per player.
- `libpadshim.so`, injected via `LD_PRELOAD` into Wine processes, waits for `winebus.so` to load, then attaches one Xbox 360 (045e:028e) virtual joystick per player and polls the file every 4 ms. Wine exposes them as XInput/DInput.
- Players (`ControllerSlots`): slot n is XInput user index n - 1. XInput gives a new pad the first free index, and a program that starts later gets the pads in the order of their device ids. In Proton 11.0-2 and 11.0-3 these contain the number winebus counts up (`version&serial&0&number&1`), so attaching in order is enough. Wine 11.23 hashes the ids: there the order is random for pads that are connected before the program starts. Check this when Proton moves to a newer Wine.
- The virtual pads of a session are only added, never removed: if one went away, the next pad would get its number. An unplugged pad is at rest until it returns to its slot (same `InputDevice` descriptor). A free slot below a used one is a pad at rest too.
- Without a slot of their own the touch controls are player 1, together with its pad. With two or more pads they take the next free slot at the first input for the pad.
- Rumble goes to the pad of the player, or to the phone for the touch controls (`GamepadBridge.pollRumble`).
- Touch overlay (`TouchOverlayView`): draws the game's touch layout, see below. Shown when no hardware pad is connected; a four-finger tap or the in-game menu toggles it. Only the small menu icon stays, and Back opens the menu too. Tablets with their own three-finger gestures (Lenovo ZUI) cancel the four-finger tap, and can also take three fingers that land at the same moment for a screenshot; turn those gestures off in the system settings.

### Touch layouts

A layout is JSON: `{"version":1,"name","scale","opacity","madeW","madeH","controls":[...]}`. Bundled templates are in `app/src/main/assets/touch-layouts/`, user layouts in `files/touch-layouts/<id>.json`. The `touch_layout` preferences hold the choice per game (`game_<shortcutId>`) and for all games (`default`); without either, or if that layout is gone, `keyboard-mouse.json` is used, except for a game the user chose a controller config for (that config maps the pad): its own, a library one, or a template without an `exe` list. Templates with an `exe` list do not count, because matching games get them automatically. Such a game gets `pad.json`, or `pad-wide.json` if that one can be drawn bigger on this screen at the size set in Settings or the in-game menu. The editor is `TouchLayoutActivity`.

- A control has `type`, `bind`, a position and a look: `shape` (round, pill, rect), `color` (`#RRGGBB`), `label`, `icon` (a name in `TouchIcons`), `opacity`, `haptic`, for buttons `mode` (hold, toggle, turbo), for sticks `floating`.
- Position: `ax` / `ay` pick the anchor (0 left / top, 1 centre, 2 right / bottom of the safe area), `x` / `y` are the offset of the control's centre, `w` / `h` the size. One unit is 1 dp on a screen 360 dp high, times the scale; it shrinks in proportion on smaller screens and grows with the square root of the height on bigger ones, so a tablet (800 dp) gets buttons 1.5 times a phone's. If controls would overlap that are apart on the safe area the layout was made on (`madeW` x `madeH` units), the layout shrinks.
- `bind` lists up to four targets pressed together. Sticks and D-pads have one of `in:LS`, `in:RS`, `in:DPAD`, or four targets (up, down, left, right). `in:<id>` is a controller input that the game's controller config maps; `w`, `mouse:left`, `pad:B` and so on are sent directly; `app:menu` opens the in-game menu.
- `TouchEngine` builds one state from all held controls and hands it to `GamepadBridge.setVirtual`, so two controls with the same target do not release each other. A control up to 48 units also takes a finger that missed it by up to 8 units and hit nothing else. Fingers that miss every control are passed to `TouchpadView`.
- New control type: one `ControlType` object in `TouchControls.kt` plus its entry in `ControlTypes.all`. The editor offers it under Add; settings of its own need a row in `ControlPanel`.

Alternatives rejected: Winlator `winhandler.exe` UDP protocol (needs a helper exe and patched Wine, source gone upstream), GameNative `evshim` (GPL-3.0, hard-coded package path in the prebuilt copy in imagefs), evdev/uinput (no access), xinput DLL replacement (per-arch builds, fragile).

## Device results (2026-10-03, Mali-G615, 1280x720 X screen on 1920x1080 surface)

- dxcube arm64ec (D3D11, DXVK 3.1.1, PanVK): renders in the app, 40-51 FPS with the full HUD (software PutImage present). 5+ minute run, launcher stays foreground, no freezer kill.
- dxdraw x64: renders (HUD visible). Screenshots: `tests/results/builtin-xserver/`.
- Black display root cause was a missing core request (GetPointerMapping, opcode 117; Wine's X11 driver aborts window creation) plus a leaked Termux:X11 owning the abstract socket. Both fixed; the built-in server now kills own stale `termux-x11` processes at start.
- Overlay (before touch layouts): size = dp base * scale, minimum 40dp touch targets, safe-area insets and cutout respected, search for the biggest non-overlapping layout, otherwise drops LT/RT, then right stick, then LB/RB. Checked at 320, 480 and 640 dpi, portrait and landscape (`controller-dpi-*.png`). HIDE/SHOW button collapses it.
- XInput: `xinput_probe` sees pad0 through the SDL virtual pad; overlay A gives 0x1000, Y 0x8000, left stick axis values arrive. A physical Android pad uses the same path (not tested, no pad on hand).
- FPS vs Termux:X11: not measured in this session (Termux:X11 path unchanged and kept as fallback).
