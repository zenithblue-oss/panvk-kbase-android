# D3D12 12_0 and 12_1, third Firebase Test Lab run, 2026-12-23

Driver sha256 d1f02b70...: patches/mesa-27 0001 to 0006 and 0008, plus the
fixes for the first hull vertex and for gl_PrimitiveID on v6/v7. One run per
device.

| Device | GPU | fl12_0_exec | fl12_1_exec |
|---|---|---|---|
| Galaxy S9 (starlte, API 29) | Mali-G72, v6 | 50/50 | 46/46 |
| Moto G20 (java, API 30) | Mali-G52 r1, v7 | 50/50 | 46/46 |
| Pixel 7 (panther, API 33) | Mali-G710, v10 | 50/50 | 46/46 |

The same driver on a local Mali-G57 (v9) and Mali-G615 (v11), command line
only: 50/50 and 46/46 on each.

On the Test Lab devices, d3d_fl, sparse_alias, dx12_fl12_phase0 and dx12_fl12_sparse_shadow pass
too. No GPU faults.
