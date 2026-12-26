# D3D12 12_0 and 12_1 on v14, Samsung Remote Test Lab, 2026-12-23

Driver sha256 d1f02b70..., the same build as in
`../2026-12-23-ftl-fl12-run3/`. One run, command line only
(`./fl12_0_exec ./drv-all.so`, then `./fl12_1_exec ./drv-all.so`).

| Device | GPU | fl12_0_exec | fl12_1_exec |
|---|---|---|---|
| Galaxy Tab S12 (SM-X940, MT6993, Android 17) | Mali-G1-Ultra MC12, v14, id 0xe8800010 | 50/50 | 46/46 |

No failures and no skips. No logcat was kept.

The Remote Debug Bridge link dropped 3 times before the runs, and came back
each time. The likely trigger is `chmod` in `adb shell`: it was in the command
line at two of the drops, and it was the next command after a complete push at
the first one. Two of the three lines also started a detached `nohup` process,
so this is not proven. Without `chmod` and `nohup` the link held. Files pushed
with adb were already mode 777 on this device, so `chmod` is not needed.
