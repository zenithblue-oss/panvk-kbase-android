# Credits

This project builds on the work of many people. Thank you.

## Driver

- [Mesa](https://gitlab.freedesktop.org/mesa/mesa) / PanVK and Panfrost (MIT): the driver this project patches. Pinned commit in [`sources.lock`](../sources.lock).
- Arm `mali_kbase` UAPI headers (Linux kernel, GPL-2.0 WITH Linux-syscall-note): vendored, see [`NOTICE.md`](../NOTICE.md).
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

## PanPlay

- [Winlator](https://github.com/brunodev85/winlator) (LGPL-2.1): built-in X server, renderer and touchpad view (vendored in [`apps/panvk-launcher/third_party/winlator`](../apps/panvk-launcher/third_party/winlator)).
- [Wine](https://gitlab.winehq.org/wine/wine) (LGPL-2.1-or-later) and Valve's [Proton](https://github.com/ValveSoftware/Proton), via the [GameNative proton-wine](https://github.com/GameNative/proton-wine) arm64ec build. Wine 11.19 `d3dcompiler_43` / `wined3d` (with vkd3d-shader) as the HLSL compiler fix.
- [GameNative](https://github.com/GameNative): `imagefs_bionic` Android userland for Wine.
- [FEX-Emu](https://github.com/FEX-Emu/FEX) (MIT): x86 / x86-64 emulation (ARM64EC and WoW64).
- [DXVK](https://github.com/doitsujin/dxvk) (Zlib): Direct3D 8/9/10/11 to Vulkan.
- [vkd3d-proton](https://github.com/HansKristian-Work/vkd3d-proton) (LGPL-2.1): Direct3D 12 to Vulkan.
- [cnc-ddraw](https://github.com/FunkyFr3sh/cnc-ddraw) (MIT): DirectDraw renderer for old games.
- Microsoft Visual C++ Redistributable (MFC140, VCOMP140): redistributed under Microsoft's redistribution terms.
- [llvm-mingw](https://github.com/mstorsjo/llvm-mingw): Windows cross toolchain for FEX, DXVK and vkd3d-proton.
- [Apache Commons Compress](https://commons.apache.org/proper/commons-compress/) (Apache-2.0), [XZ for Java](https://tukaani.org/xz/java.html) (0BSD) and [zstd-jni](https://github.com/luben/zstd-jni) (BSD-2-Clause): archive unpacking.

## PanProbe and both apps

- [Android Jetpack / AndroidX and Jetpack Compose](https://developer.android.com/jetpack) (Apache-2.0): app UI.
- Android NDK and the Vulkan loader on Android: native test runner and Vulkan info.

Full license notices: [`NOTICE.md`](../NOTICE.md), [`LICENSES/`](../LICENSES/) and [`components-NOTICE.txt`](../apps/panvk-launcher/app/src/main/assets/components-NOTICE.txt).
