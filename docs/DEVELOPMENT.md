# Development: build, test, debug

Run every command from the repository root. PanProbe scenarios 1 to 3 and PanPlay scenarios 1 to 11 are listed below.

## Layout

```text
sources.lock          exact Mesa commit + reference repos (no moving branches)
profiles/             per-GPU Kbase profiles (arch/gpu-id/frontend/uapi)
patches/              qualified patch families
meson/                cross files (android-aarch64, linux-aarch64-native)
scripts/              fetch / patch / build / package / validate / release
tests/                kbase-probe, vulkan-smoke, compute, offscreen, ahb, ...
apps/                 PanPlay (panvk-launcher) and PanProbe (panvk-test)
docs/                 architecture, build, matrix, perf, runtime features, ...
worklogs/             device run logs and results
```

## Commands

### 1. Prepare the tree and build the universal driver

The release driver needs every patch family, including `jm-v7-wip`. `scripts/prepare-rc5-tree.sh` applies them in strict mode to a clean checkout of the pinned Mesa commit.

```sh
./scripts/fetch-mesa.sh
git -C work/mesa worktree add --detach "$PWD/work/mesa-universal" 5a07217f
./scripts/prepare-rc5-tree.sh --mesa "$PWD/work/mesa-universal"

# Optional: build target NDK deps (build-android.sh also calls this automatically)
./scripts/build-android-deps.sh --api 29 --ndk /opt/android-sdk/ndk/29.0.14206865

# Build stripped arm64-v8a libvulkan_panfrost.so
# (set PKG_CONFIG_PATH if LLVMSPIRVLib is installed in a custom prefix)
PKG_CONFIG_PATH=/var/tmp/panvk/spirv23-install/lib/pkgconfig \
MESA="$PWD/work/mesa-universal" PANVK_JOBS=2 \
  ./scripts/build-android.sh --profile g615-v11-csf --ndk /opt/android-sdk/ndk/29.0.14206865

# Package standalone launcher driver zips
# (adrenotools, winlator, bannerlator, cmod, ludashi, gamehub)
./scripts/package-launcher-zips.sh \
  --so dist/android-g615-v11-csf/libvulkan_panfrost.so \
  --version v0.0.0-dev \
  --outdir dist
```

`/opt/android-sdk` and `/var/tmp/panvk` in this file are example host paths; use your own.

Single-arch development builds use `scripts/apply-patches.sh --profile <profile>` on `work/mesa` instead. It does not apply `jm-v7-wip`. The profiles in `profiles/` are `g52-v7-jm`, `g57-v9-jm`, `g610-v10-csf`, `g615-v11-csf` and `g720-v12-csf`. Then:

```sh
./scripts/validate-binary.sh --abi android dist/android-<profile>/libvulkan_panfrost.so
./scripts/package-android-adpkg.sh --profile <profile>
```

See [RELEASE.md](RELEASE.md) for the release process and tags (`panvk-kbase-v<version>` for the driver, `panplay-v<version>` and `panprobe-v<version>` for the apps), and [RUN-PC-GAMES-ON-MALI.md](RUN-PC-GAMES-ON-MALI.md) for packaging prerequisites. The exact Mesa commit is pinned in `sources.lock`.

### 2. Build PanProbe & PanPlay APKs

```sh
ROOT="$PWD"
SO="$ROOT/dist/android-g615-v11-csf/libvulkan_panfrost.so"

# PanProbe (bundles the rc4 comparison slot and the newly built driver in the rc5 slot)
cd "$ROOT/apps/panvk-test"
./gradlew --no-daemon assembleDebug \
  -PpanvkSoRc4=/path/to/libvulkan_panfrost_rc4.so \
  -PpanvkSoRc5="$SO" \
  -PpanvkVulkanInclude="$ROOT/work/mesa/include"

# PanPlay (add -PpanvkSoAb=<id>=<path> to pack an extra A/B driver inside the APK)
cd "$ROOT/apps/panvk-launcher"
./gradlew --no-daemon assembleDebug \
  -PpanvkSo="$SO" \
  -PcomponentsDir=/var/tmp/panvk/components \
  -Pdx12AssetsDir=/var/tmp/panvk/dl-squidroom
```

### 3. Run PanProbe (Local ADB & Firebase Test Lab)

```sh
# Local ADB device (full autorun on bundled rc5 slot)
adb -s <SERIAL> shell rm -f /sdcard/Android/data/dev.zenithblue.panvktest/files/autorun.txt
./scripts/rtl-panprobe-apk.sh -d rc5 -t 600 -o test-results/<label> <SERIAL> \
  apps/panvk-test/app/build/outputs/apk/debug/app-debug.apk

# Unrooted local ADB with a custom .so (debug builds only; file must be inside app external files dir)
adb -s <SERIAL> shell am force-stop dev.zenithblue.panvktest
adb -s <SERIAL> shell mkdir -p /sdcard/Android/data/dev.zenithblue.panvktest/files
adb -s <SERIAL> push libvulkan_panfrost.so /sdcard/Android/data/dev.zenithblue.panvktest/files/test.so
adb -s <SERIAL> shell am start -W -n dev.zenithblue.panvktest/.MainActivity \
  --es import_so test.so --es autorun all --ez zip true --ez uploadDryRun true

# Local ADB with env-ab passes (scenario 3: one run per env pass; debug builds)
adb -s <SERIAL> push panprobe-env-ab.json /data/local/tmp/panprobe-env-ab.json
adb -s <SERIAL> shell am start -a com.google.intent.action.TEST_LOOP \
  -n dev.zenithblue.panvktest/.MainActivity --ei scenario 3 --ez uploadDryRun true

# Quick run (same tests, short time budgets, fewer cases in the slow ones, results marked "quick"); also the "Quick run" button in the app
adb -s <SERIAL> shell am start -n dev.zenithblue.panvktest/.MainActivity \
  --es autorun all --ez quick true --ez uploadDryRun true

# Multi-variant driver sweep (directory list holding libvulkan_panfrost.so)
./scripts/rtl-v7-panprobe.sh -o test-results/<label> <SERIAL> <dir1> <dir2>

# Firebase Test Lab (scenario 1, the script default = rc5 then rc4;
# 2 = rc5 only; 3 = env-ab.json passes)
./scripts/firebase-panprobe.sh <model> <api> apps/panvk-test/app/build/outputs/apk/debug/app-debug.apk
gcloud firebase test android run --project panvk-device-test --type game-loop \
  --app apps/panvk-test/app/build/outputs/apk/debug/app-debug.apk \
  --device "model=panther,version=33" --scenario-numbers 3 \
  --other-files "/data/local/tmp/panprobe-env-ab.json=panprobe-env-ab.json" \
  --timeout 15m --results-dir "panprobe/panther-33-$(date +%Y%m%d-%H%M%S)"
```

`--es import_so <path>` is accepted only on debuggable builds (`FLAG_DEBUGGABLE`); non-debuggable
(release) builds log `PANPROBE_IMPORT_SO status=IGNORED reason=not_debuggable` and leave the driver
slot unchanged. `<path>` must resolve to a regular, non-symlink file inside the app's external
files directory (relative path or canonical absolute path under `/sdcard/Android/data/<pkg>/files/`).
It validates ELF64 LE `ET_DYN` `EM_AARCH64` (non-glibc) on a private copy, atomically replaces
`files/imported/libimported.so`, selects `Imported .so`, and clears cached `vkinfo.json`. Missing or
invalid targets fail loudly without falling back to the bundled or previously imported `.so`. Always
run `am force-stop` before swapping drivers so in-process `swapchain_lifecycle` does not keep the
previous `dlopen` handle.

**Quick mode** runs every test, but gives the tests with a fixed run time less of it
(`PerfRules.kt`), and the slow tests run fewer cases (`PT_QUICK=1`). A Firebase run cannot pass extras, so there use scenario 3 with
`"quick": true` in a pass of `env-ab.json`.

| Budget | Full | Quick |
|---|---|---|
| `submit_stress` | 30 s | 2 s |
| `tess_perf` per config (`PT_TESS_MS`) | 700 ms | 150 ms |
| `workload_perf` per case (`PT_WP_MS`) | 400 ms | 50 ms |
| `wait_latency` per phase (`PT_WL_MS`) | 2000 ms | 500 ms |
| FPS loop of the draw tests (`PT_FPS_MS`) | 1000 ms | 200 ms |

These tests run fewer cases in quick mode: `bc_perf` (3 formats), `tess_perf` (one variant),
`large_draw`, `robust_image_access2` (no benchmark), `fl12_0_exec` (only `residency.*`),
`sparse_alias` and `swapchain_lifecycle` (fewer rounds and frames). Each writes a
`QUICK <test> skipped: ...` line that names what it left out. Use a full run before a release.

Quick results are marked everywhere: the run folder and zip name end in `-quick`,
`"mode": "quick"` is in the JSON files and in the upload record, and ` mode=quick` is at the
end of the `RESULT`, `AUTORUN DONE` and `PANPROBE_RESULT` lines. Do not compare quick numbers
with full ones.

**Perf output.** `BENCH` and `PERF` lines keep their old fields. New lines next to them:

- `SPLIT <test> ...`: `cpu_ms` (CPU time of the test process per frame), `gpu_ms` (timestamps,
  from extra frames after the timed loop), `low1_ms` and `fps_1low` (mean of the slowest 1 % of
  frames, needs 100 frames). `swapchain_lifecycle` has `post_lock_ms`, `post_copy_ms` and
  `post_queue_ms`: the present thread's wait for a window buffer, copy and hand-over, as logged
  by Mesa PanVK. `bc_perf` has one line for the whole run (`encode_ms` is its own CPU work).
- `DEVICE <test> before|after ...`: thermal status, battery temperature, CPU and GPU clocks.
- ` unreliable=<reason>` at the end of a `RESULT` line: the thermal status rose above 0 or a
  clock limit dropped while the test ran. The test's PASS or FAIL does not change. A phone
  without a thermal HAL always reports status 0.

A value that could not be measured is `unavailable:<reason>`, never 0.

`wait_latency` measures `vkWaitForFences` with 1, 2 and 4 threads that each wait on their own
fence, in rounds like frames, and counts waits near 20 ms (threads that take each other's kbase
notification). Slow waits are reported, not failed: Vulkan promises no wake-up latency.
A full run from the app ("Run all") or with `--es autorun all` includes it, as the last test,
about 7 s. "All tests" in game-loop scenarios 1 to 3 leaves it out unless the run is quick; name
it to run it there.

Host checks: `tests/panprobe/perf_stats_test.c`, `tests/panprobe/PerfRulesTest.kt` (the build
lines are in the files).
Check of the result-zip checker `verify_zip.py`: `python3 tests/panprobe/test_verify_zip.py`.

### 4. Run PanPlay Benchmarks, Feature Levels & Driver A/B (vs `v26.3.1`)

Built-in scenarios in `apps/panvk-launcher/app/src/main/assets/gameloop.json`:
`1` `d3d11`, `2` `d3d9`, `3` `both`, `4` `ab` (`old` vs `default`), `5` `d3d12`, `6` `d3d12gears`, `7` `d3d12fl` (`11_0`–`12_2`), `8` `d3d11fl`, `9` `fl-quick`, `10` `wsi-ab`, `11` `driver-ab`.

```sh
# Install PanPlay and run any scenario locally
adb -s <SERIAL> install -r -t apps/panvk-launcher/app/build/outputs/apk/debug/app-debug.apk
adb -s <SERIAL> shell am start -a com.google.intent.action.TEST_LOOP \
  -n dev.zenithblue.panvklauncher/.MainActivity --ei scenario 7

# Run with a custom override JSON (for example a knob A/B, or PANPLAY_XTIMING=1)
adb -s <SERIAL> push override.json /data/local/tmp/override.json
adb -s <SERIAL> shell am start -a com.google.intent.action.TEST_LOOP \
  -n dev.zenithblue.panvklauncher/.MainActivity --ei scenario 1 \
  --es gameloop_config /data/local/tmp/override.json

# Pull results & logcat
adb -s <SERIAL> pull /sdcard/Android/data/dev.zenithblue.panvklauncher/files/gameloop/. test-results/gameloop/
adb -s <SERIAL> logcat -d -s PanPlayGameLoop:I XTiming:I MESA:I

# Firebase Test Lab PanPlay run (auto-loads /data/local/tmp/panplay-gameloop.json)
gcloud firebase test android run --project panvk-device-test --type game-loop \
  --app apps/panvk-launcher/app/build/outputs/apk/debug/app-debug.apk \
  --device "model=panther,version=33" --scenario-numbers 1 \
  --other-files "/data/local/tmp/panplay-gameloop.json=override.json" \
  --timeout 30m --results-dir "panplay/panther-33-$(date +%Y%m%d-%H%M%S)"
```

Example `override.json` comparing the public `v26.3.1` release `.so` against a newer bundled build (without rebuilding the APK):

```json
{
  "warmupSec": 10,
  "measureSec": 30,
  "env": { "PANPLAY_XTIMING": "1" },
  "installDrivers": {
    "v2631": "/data/local/tmp/libvulkan_panfrost_26.3.1.so"
  },
  "envSets": {
    "v2631": { "note": "release v26.3.1", "driver": "v2631", "env": {} },
    "new-default": { "note": "new build defaults", "env": {} },
    "new-knob-off": { "note": "one knob off", "env": { "PANVK_CSF_DESC_DIRTY": "0" } }
  },
  "scenarios": {
    "1": {
      "name": "vs-2631",
      "tasks": ["d3d11", "d3d9", "d3d12", "d3d12gears"],
      "envSets": ["v2631", "new-default", "new-knob-off"]
    }
  }
}
```

Download the `v26.3.1` reference `.so` and push it to the device:

```sh
curl -fsSL -o SHA256SUMS https://github.com/zenithblue-oss/panvk-kbase-android/releases/download/panvk-kbase-v26.3.1/SHA256SUMS
curl -fsSL -o libvulkan_panfrost-android-aarch64.so \
  https://github.com/zenithblue-oss/panvk-kbase-android/releases/download/panvk-kbase-v26.3.1/libvulkan_panfrost-android-aarch64.so
grep 'libvulkan_panfrost-android-aarch64.so' SHA256SUMS | sha256sum -c -
adb -s <SERIAL> push libvulkan_panfrost-android-aarch64.so /data/local/tmp/libvulkan_panfrost_26.3.1.so
```

### 5. Debugging & Bisecting Regressions

```sh
# Pull GCS artifacts after a Firebase Test Lab run
gcloud storage cp -r "gs://<bucket>/<results-dir>/*" test-results/<dir>/

# Symbolize a tombstone offset against the unstripped build .so
/opt/android-sdk/ndk/29.0.14206865/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-symbolizer \
  -e build/android-bionic/src/panfrost/vulkan/libvulkan_panfrost.so -f -i 0x<offset>
```
