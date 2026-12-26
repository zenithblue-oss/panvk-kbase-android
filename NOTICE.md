# NOTICE

This repository mixes several license regimes. Do not treat the tree as
single-license MIT. Do not relicense upstream code.

## 1. MIT repository scaffolding

Build/patch/test/packaging authored for `panvk-kbase-android` is MIT-licensed
unless a file header states otherwise. See `LICENSES/MIT.txt`.

This covers scripts, profiles, compatibility data, CI workflows, tests, and
docs written in this repository.

## 2. Mesa upstream (not vendored as a git subtree)

All Mesa source fetched by `scripts/fetch-mesa.sh` remains under Mesa's
upstream licenses (predominantly MIT/X11 with Khronos SGI/X11 portions — see
the Mesa checkout's `LICENSES/` after fetch).

This repository does not vendor the Mesa tree. `sources.lock` pins the exact
upstream commit; release manifests (`SOURCE.json`) record the Mesa SHA, patch
series hash, compiler, NDK, and build host for every binary.

Patches under `patches/**/*.patch` are derived modifications of Mesa and keep
Mesa's upstream license. They are not a grant of a new license.

## 3. Linux / Arm kbase UAPI headers — VENDORED

The following committed files are Arm Mali kbase kernel UAPI / register
headers, SPDX `GPL-2.0 WITH Linux-syscall-note`:

- `patches/kbase-common/files/include/drm-uapi/mali_kbase_ioctl.h`
- `patches/kbase-common/files/src/panfrost/lib/kmod/kbase_uapi.h`
- `patches/kbase-common/files/src/panfrost/lib/kmod/kbase_csf_uapi.h`
- `patches/kbase-common/files/src/panfrost/lib/kmod/mali_kbase_csf_registers.h`
- `patches/kbase-common/files/src/panfrost/lib/kmod/mali_base_kernel.h`

These **are vendored** into this tree (copied into the Mesa build via
`patches/*/files/`). They are **not** "studied, not vendored".

License texts:

- `LICENSES/GPL-2.0.txt`
- `LICENSES/Linux-syscall-note.txt`

The Linux-syscall-note exception is the kernel UAPI exception: including these
headers from userspace via normal ioctl/syscall use does not make the
userspace program a derived work of the kernel. The headers themselves remain
GPL-2.0 WITH Linux-syscall-note. This project does not relicense them.

Copyright on those headers remains with ARM Limited (and other upstream
authors named in the file headers).

## 4. Userspace kmod backend (this project's / Mesa-style MIT)

- `patches/kbase-common/files/src/panfrost/lib/kmod/kbase_kmod.c`
- `patches/kbase-common/files/src/panfrost/lib/kmod/kbase_kmod.h`

File SPDX is MIT. These implement a pan_kmod backend against the UAPI above.
They are not kernel code and are not the UAPI headers.

## 5. Reference Kbase work studied (not copied as a project)

The following repositories were studied as implementation references. Their
trees are **not** vendored here. Individual patches that learned from them
must still carry provenance in the patch header.

- https://github.com/wonderkast02/panvk-g720-kbase-csf (CSF primary)
- https://github.com/nangitagamer777-art/PanVK-kbase (history)
- https://github.com/nangitagamer777-art/Panvk_Kmod (secondary)
- https://github.com/leegao/mesa-funnymdzz (secondary)
- https://github.com/LukeValen/panvk-mali-g52 (JM/Bifrost primary)
- https://github.com/Noysz/panvk-g99-jm (JM/v9 primary)
- https://github.com/FristOneRR-Admin/FristOneRR-Panvk-Source (FristOneRR-Panvk-Source, commit efd07ba; Mesa-derived, MIT per-file headers kept; used for the JM kbase submission and v9 JM backend in patches/jm-v9)
- https://github.com/bmdhacks/malisx2 (MIT; v9 id table and kbase JM logic
  re-implemented in patches/jm-v9 021-023, no files copied)
- https://github.com/JimVulkan/mali-panvk (MIT; fill mode reference for
  patches/jm-v9 019, no code copied)
- https://github.com/m8l8th814n-eng/mesa-gs101 (no licence stated; facts only,
  no code copied; patches/jm-v9 021)

Each patch under `patches/` must carry `purpose / source-reference /
tested-GPU / tested-Kbase-UAPI / Mesa-base-range / dependencies /
validation-test` in its header. Never ship a binary without exact source
provenance (`SOURCE.json` + `VALIDATION.json` + `SHA256SUMS.txt`).

## 6. BCn compatibility reference (not vendored)

`https://github.com/leegao/bcn_layer` at commit
`50993a2d51772567de9c36de4d523652773f0899` was inspected and built as the
optional BC1-BC7 Vulkan-layer reference. It is MIT-licensed, copyright (c)
2025 Pipetto-crypto. The exact notice is preserved in
`LICENSES/bcn_layer-MIT.txt`.

No `bcn_layer` source or binary is vendored or packaged by this repository.
If a later change copies or derives source, that file must retain this notice
and identify the pinned commit.

## 7. Winlator X server — VENDORED (LGPL-2.1)

The launcher's built-in X server is copied and modified from
`https://github.com/brunodev85/winlator` at commit
`db6d7aa446b5607b48ac2ee36dc4333799ff3dc7` (brunodev85 and Winlator
contributors). It is licensed **LGPL-2.1**; the license text is
`apps/panvk-launcher/third_party/winlator/LICENSE`.

Vendored locations:

- `apps/panvk-launcher/app/src/main/java/com/winlator/`
- `apps/panvk-launcher/app/src/main/cpp/winlator/`
- `apps/panvk-launcher/third_party/winlator/` (license and README with the file
  list and modifications; changes are marked `panvk-launcher` in the sources)

These files stay LGPL-2.1 and are not relicensed. Full source is in this
repository so recipients can modify the code and rebuild the launcher APK.

## 7a. ZeroFG — VENDORED (Apache-2.0)

Frame generation in PanPlay. `apps/panvk-launcher/third_party/zerofg/`: a part of version 1.3.0, commit
`1e4b887c535d68d94051a9603026d04f60994e0b`, of https://github.com/ZeroFGLabs/ZeroFG, unmodified.
Copyright 2026 hy300leosquizz and the ZeroFG contributors. Upstream offers `Apache-2.0 OR GPL-2.0-or-later`; this repository
uses it under Apache-2.0. The license text is in that directory, which also lists the copied files.

## 8. FristOneRR-Panvk-Source (Mesa-derived, MIT)

`https://github.com/FristOneRR-Admin/FristOneRR-Panvk-Source` at commit `efd07ba`:
Mesa-derived, MIT per-file headers kept. Used for the JM kbase submission and
v9 JM backend in `patches/jm-v9`.

## 9. Libraries in the PanPlay APK (not vendored)

Gradle downloads these libraries, and they are part of the APK. Copyright notices and conditions are in
`apps/panvk-launcher/app/src/main/assets/components-NOTICE.txt`, which the app shows in Settings > License
together with `LICENSES/Apache-2.0.txt`.

- For the stores: JavaSteam 1.8.0 (MIT), Protocol Buffers for Java 4.31.1 (BSD-3-Clause), OkHttp 5.3.2,
  Okio 3.16.4 and Apache Commons Lang 3.20.0 (Apache-2.0)
- For packed files: XZ for Java 1.10 (0BSD), zstd-jni 1.5.7-4 (BSD-2-Clause) with Zstandard (BSD-3-Clause),
  Apache Commons Compress 1.28.0, Codec 1.19.0 and IO 2.20.0 (Apache-2.0)
- For the user interface and the language: AndroidX, Jetpack Compose, Kotlin, kotlinx.coroutines and
  kotlinx.serialization (Apache-2.0)

The facts on the stores' interfaces come from the unofficial GOG API documentation
(https://gogapidocs.readthedocs.io), egs-api (MIT, https://docs.rs/egs-api) and node-steam-user (MIT).
The store icons are from Simple Icons (CC0-1.0).

## 10. Windows files in the PanPlay APK — VENDORED

They are in `apps/panvk-launcher/app/src/main/assets/deps/`. PanPlay copies them into the Wine container.

- `x64/` and `x86/`: `mfc140.dll`, `mfc140u.dll` and `mfc140enu.dll`, version 14.44.35211.0, copyright (c) Microsoft
  Corporation. They are unmodified files from the Microsoft Visual C++ Redistributable, under Microsoft's own terms.
  The MIT license of this repository does not cover them.
- `ddraw/ddraw.dll`: cnc-ddraw 7.1.0.0 (MIT, copyright (c) 2022 github.com/FunkyFr3sh),
  https://github.com/FunkyFr3sh/cnc-ddraw commit `541b5de`. The license text is in `components-NOTICE.txt`.
- `x86/d3dcompiler_43.dll` and `x86/wined3d.dll`: Wine 11.19 (LGPL-2.1-or-later); source and the one change are in
  `components-NOTICE.txt`.
