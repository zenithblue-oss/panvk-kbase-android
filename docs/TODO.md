# To do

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
