# Baseline: driver 26.3.1, frame rates per device

Driver: Mesa 26.3.0-devel (git-795ca7ff3e, p0175, 2026-10-31), sha256 `62c2b3f98ca987d5ab50b6f01e2d2c1c5b3ee995fe93666aa5da9415f65c3348`. We call it 26.3.1.

## Rules

- Compare a new driver with this table. Do not measure 26.3.1 again in every round.
- Measure 26.3.1 again only if PanPlay, DXVK, vkd3d-proton or the test itself changed, or if the device model is not in the table.
- A new driver counts as faster or slower against the table only if the difference is larger than the "Difference of the rounds" of that test.
- If the runs of one round differ more than the rounds do, use that larger spread.
- Where only one round exists, trust no difference below 15 %.
- Where a smaller difference matters, run the two drivers in question in turns on the same device and day. That needs no 26.3.1.
- Each round is a line of its own. Do not average over rounds.

"Difference of the rounds" compares the averages of the two rounds, larger against smaller. The rounds differ in the DXVK version, so it is not only noise.

## Settings, the same for all PanPlay lines unless a note says otherwise

1280x720, average fps over 10 s after 2 s of warm-up. Proton 11.0-2, vkd3d-proton 3.0.1-452-2-g22307558, FEX 2611.1.
Lines of 2026-12-26 on v12, v13 and v14: no shader cache, MangoHud off, cubes D3D8 and D3D9 without a frame limit.
The worklogs of 2026-12-24 do not name the APK, the shader cache or the MangoHud setting.

## v14, Galaxy Tab SM-X940, Mali-G1-Ultra MC12 (Samsung Remote Test Lab)

| Test | Date | fps of each run | Difference of the rounds | DXVK | PanPlay |
|---|---|---|---|---|---|
| D3D9 cube | 2026-12-24 | 591, 586 | 45 % | 3.2.1-1 | version not in the file |
| D3D9 cube | 2026-12-26 | 836, 866 | 45 % | 3.1.1-5 | 1.4.0 510127e5, afb92a83... |
| D3D11 cube | 2026-12-24 | 685, 667 | 61 % | 3.2.1-1 | version not in the file |
| D3D11 cube | 2026-12-26 | 1081, 1101 | 61 % | 3.1.1-5 | 1.4.0 510127e5, afb92a83... |
| D3D11 scene, own count | 2026-12-26 | 480, 472 | one round | 3.1.1-5 | 1.4.0 510127e5, afb92a83... |
| SquidRoom, ARM64EC | 2026-12-24 | 264, 271 | 14 % | 3.2.1-1 | version not in the file |
| SquidRoom, ARM64EC | 2026-12-26 | 303, 304 | 14 % | 3.1.1-5 | 1.4.0 510127e5, afb92a83... |
| Gears | 2026-12-24 | 296, 295 | 21 % | 3.2.1-1 | version not in the file |
| Gears | 2026-12-26 | 359 | 21 % | 3.1.1-5 | 1.4.0 510127e5, afb92a83... |

- Order of the runs on 2026-12-26: old, new, new, old; Gears has one run. Battery 25 to 25 C. Thermal state not recorded.
- The app's own window for the D3D11 scene gives 258 and 253, because 26.3.1 needs 6.5 s to start there. The table has the scene's own count. 26.3.1 fails many checks of that scene.
- 26.3.1 does not offer 12_0 and 12_1 (`missing_level`, 0x80070057).
- Why the rounds differ so much: cause unknown. What the files show: DXVK 3.2.1-1 on 2026-12-24 against 3.1.1-5 on 2026-12-26. The model, driver file, window size, Proton and vkd3d-proton are the same. SquidRoom and Gears changed too, and they draw through vkd3d-proton, so DXVK alone is no proven reason.

Sources: `device-runs/2026-12-24-rtl-v13-v14/results.md`, `device-runs/2026-12-26-rtl-v14-sm-x940-34a57998b5/`.

## v13, Galaxy Tab SM-X930, Mali-G925-Immortalis MC12 (Samsung Remote Test Lab)

| Test | Date | fps of each run | Difference of the rounds | DXVK | PanPlay |
|---|---|---|---|---|---|
| D3D8 cube | 2026-12-24 | 437, 442 | one round | 3.2.1-1 | version not in the file |
| D3D9 cube | 2026-12-24 | 514, 506 | 2 % | 3.2.1-1 | version not in the file |
| D3D9 cube | 2026-12-26 | 523, 516 | 2 % | 3.1.1-5 | 1.4.0 510127e5, afb92a83... |
| D3D10 cube | 2026-12-24 | 824, 907 | one round | 3.2.1-1 | version not in the file |
| D3D11 cube | 2026-12-24 | 795, 698 | 24 % | 3.2.1-1 | version not in the file |
| D3D11 cube | 2026-12-26 | 860, 991 | 24 % | 3.1.1-5 | 1.4.0 510127e5, afb92a83... |
| SquidRoom, ARM64EC | 2026-12-24 | 249, 243 | 1 % | 3.2.1-1 | version not in the file |
| SquidRoom, ARM64EC | 2026-12-26 | 252, 244 | 1 % | 3.1.1-5 | 1.4.0 510127e5, afb92a83... |
| Gears | 2026-12-24 | 474, 508 | 11 % | 3.2.1-1 | version not in the file |
| Gears | 2026-12-26 | 459, 429 | 11 % | 3.1.1-5 | 1.4.0 510127e5, afb92a83... |

- Order of the runs on 2026-12-26: old, new, new, old. Battery 25 to 25 C. Thermal status 0 after the last run.
- D3D11 scene: no frame rate. 26.3.1 lost the device in both runs (`Present 0x887a0007`, `VK_ERROR_DEVICE_LOST`).
- 26.3.1 does not offer 12_0 and 12_1.

Sources: `device-runs/2026-12-24-rtl-v13-v14/results.md`, `device-runs/2026-12-26-rtl-v13-sm-x930-34a57998b5/`.

## v12, Galaxy Tab SM-X926B, Mali-G720-Immortalis MC12 (Samsung Remote Test Lab)

| Test | Date | fps of each run | Difference of the rounds | DXVK | PanPlay |
|---|---|---|---|---|---|
| D3D9 cube | 2026-12-26 | 492, 492 | one round | 3.1.1-5 | 1.4.0 510127e5, afb92a83... |
| D3D11 cube | 2026-12-26 | 533, 522 | one round | 3.1.1-5 | 1.4.0 510127e5, afb92a83... |
| D3D11 scene, own count | 2026-12-26 | 373, 374 | one round | 3.1.1-5 | 1.4.0 510127e5, afb92a83... |
| SquidRoom, ARM64EC | 2026-12-26 | 187, 189 | one round | 3.1.1-5 | 1.4.0 510127e5, afb92a83... |
| Gears | 2026-12-26 | 242, 228 | one round | 3.1.1-5 | 1.4.0 510127e5, afb92a83... |

- Order of the runs: old, new, new, old. Battery 21 to 22 C. Thermal status 0 after the last run. Android 15.
- The older v12 numbers in the Firebase table below are from another tablet (Galaxy Tab S10+) and used DXVK 3.2.1-1, these here 3.1.1-5. Do not mix the two.
- D3D11 scene: 26.3.1 fails 12 checks in both runs. The app's own window gives 310, 313. In the second run the process had not ended 177 s after the first frame, although the result line was there.

Source: `device-runs/2026-12-26-rtl-v12-sm-x926b-34a57998b5/`.

## v11, X6 Pro, Mali-G615, and v9, Lenovo TB336FU, Mali-G57 (local)

One round, 2026-12-24, DXVK 3.2.1-1. The source has only the average of 3 runs, not the single runs (12_2 on the X6 Pro: number of runs not named). "Spread" is (max - min) of the worse of the two drivers.

| Test | X6 Pro, average | Spread | TB336FU, average | Spread |
|---|---|---|---|---|
| D3D8 cube | 168.4 | 4.0 % | 132.6, repeated 126.5 | 2.5 %, 5.7 % |
| D3D9 cube | 164.4 | 3.2 % | 130.8 | 8.3 % |
| D3D10 cube | 236.1 | 1.7 % | 157.7 | 8.2 % |
| D3D11 cube | 234.6 | 1.4 % | 156.0 | 1.8 % |
| SquidRoom, ARM64EC | 118.2 | 5.3 % | 25.1 | 0.8 % |
| SquidRoom, x64 | 118.7 | 1.2 % | 24.0 | 7.1 % |
| Gears | 256.7 | 16.5 % | 281.3 | 1.4 % |
| 12_2 scene | 115.1 | 11.7 % | 28.2 | 1.1 % |

Heat unknown. SquidRoom comes from a copy of the APK with `SquidRoom.bin` added.
Source for this and the next table: `device-runs/2026-12-24-26.3.1-vs-27.0.0/results.md`.

## v6, v7, v10, v12 (Firebase Test Lab)

One round, 2026-12-24, DXVK 3.2.1-1, 1 or 2 runs. Heat unknown.

| Test | Galaxy S9, Mali-G72 MC18, v6 | Galaxy A31, Mali-G52 r1 MC2, v7 | Pixel 7, Mali-G710, v10 | Galaxy Tab S10+, Mali-G720, v12 |
|---|---|---|---|---|
| D3D8 cube | 47.0 | 28.9 | 574 | 441 |
| D3D9 cube | 46.0, 47.2 | 33.7, 31.9 | 571, 571 | 491, 537 |
| D3D10 cube | 65.8 | 65.0 | 696 | 507 |
| D3D11 cube | 65.8, 66.3 | 85.6, 83.6 | 696, 690 | 549, 620 |
| SquidRoom, ARM64EC | 0.93, 0.93 | 0.91, 0.91 | 98, 98 | 185, 187 |
| SquidRoom, x64 | 0.93 | 0.91 | 98 | 199 |
| Gears | 240 | 152 | 452 | 330 |

## Gaps

- 12_0 scene, 12_1 scene, Reserved resources: 26.3.1 does not offer the feature level, no number is possible.
- D3D8, D3D9 and D3D10 scenes: not measured with 26.3.1 on any device. D3D11 scene: only v12 and v14.
- v14: D3D8 cube, D3D10 cube, SquidRoom x64, second run of Gears on 2026-12-26.
- v13: SquidRoom x64; D3D8 and D3D10 cube with DXVK 3.1.1-5.
- v12: D3D8 cube, D3D10 cube and SquidRoom x64 with DXVK 3.1.1-5.
- v6, v7, v9, v10, v11: no round with DXVK 3.1.1-5, so the DXVK tests there need one new measurement.
- v7: the round of 2026-12-26 on a Galaxy A05 (SM-A055F, Mali-G52 r1 MC2) had no time for 26.3.1. The v7 numbers above are from another phone (Galaxy A31) with DXVK 3.2.1-1: do not compare them with the v7 lines of 27.0.0. Open: SquidRoom, D3D11 scene, D3D11 cube, D3D9 cube, Gears. On 2026-12-24 the D3D9 cube ended before the first frame on this phone model with 26.3.1 (`ION_IOC_ALLOC failed`).
- Mali-G715 (Pixel): 26.3.1 does not start there (`VK_ERROR_INITIALIZATION_FAILED`).
