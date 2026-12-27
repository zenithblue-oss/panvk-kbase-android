# To do

## Next driver

- [ ] **A glibc build in every driver release,** for Linux programs in Termux, proot and chroots.
- [ ] **Less memory in big games,** Direct3D 12 on Mali v11 first, and textures as small as on a PC in Direct3D 9 to 12.
- [ ] **Up to twice the speed** in heavy scenes and compute work.
- [ ] **Patches for Mali v10:** one queue group (#79) and native BC1 to BC3 (#77) first, then f16 colour outputs (#78) and shared semaphores (#76).
- [ ] **Window buffers in other launchers:** no swapchain, or a black screen after the first frame (#43, #51, #52, #69, #87, #68).
- [ ] **Full tiler heap** loses the GPU on v10, v14 and newer Pixels (#46).
- [ ] **GPU use that falls in long sessions:** close imported sync files (#66).
- [ ] **Resident Evil 2 and Resident Evil Village** in Direct3D 12: objects vanish for single frames, and the GPU is lost.
- [ ] **Faults in single programs:** shadPS4 (#19, #20, #59), Zink on Mali-G57 (#32, #71), The Witcher 3 and Horizon on Mali-G1-Ultra (#27), Firefox on Mali-G720 (#73), Factorio (#29).
- [ ] **A program that waits for ever** after a GPU fault (#72).
- [ ] **Wayland without a DRM node** (#64, #89) and flicker in X11 (#48).

These are goals, not promises. The numbers are issues and pull requests of this repository.

## PanPlay 1.5.0

- [ ] **Wine's DirectX tests as built-in tests.** Wine's own tests for Direct3D 8, 9, 10 and 11, in the matching test folders.
  The runner and the build script are on the local branch `panplay-winetests`. Still missing:
  - compile the tests for ARM64EC;
  - a list of expected failures for each module, from a run with the bundled DXVK;
  - the entries in the app.
- [ ] **A short list of the Khronos Vulkan tests as a built-in test.** 2,540 cases from VK-GL-CTS, in a new test folder "Vulkan".
  The runner and the case list are on the local branch `panvk-cts`. Still missing:
  - build `deqp-vk` for Android arm64;
  - the entry in the app.

  This is not an official conformance result.
