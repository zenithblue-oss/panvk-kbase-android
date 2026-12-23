# D3D12 12_0 and 12_1 on v13, Samsung Remote Test Lab, 2026-12-23

Driver sha256 d1f02b70..., the same build as in
`../2026-12-23-ftl-fl12-run3/`. One run, command line only
(`fl12_0_exec drv-all.so`, then `fl12_1_exec drv-all.so`).

| Device | GPU | fl12_0_exec | fl12_1_exec |
|---|---|---|---|
| Galaxy Tab S11 Ultra (SM-X930, Android 17) | Mali-G925-Immortalis MC12, v13, id 0xd8300015 | 50/50 | 46/46 |

No failures and no skips. `fl12_1_exec` reports that the control without
interlock showed no race on this GPU, so the rov passes are weak evidence.

The Remote Debug Bridge link did not drop. The driver was pushed in 4 MB parts
and joined on the device, with one simple adb command at a time and no `chmod`
or `nohup`.
