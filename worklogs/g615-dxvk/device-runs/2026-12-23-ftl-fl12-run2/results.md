# D3D12 12_0 and 12_1, second Firebase Test Lab run, 2026-12-23

Driver sha256 9b23ae91...: patches/mesa-27 0001 to 0006 and 0008, plus an
uncommitted change that passes gl_PrimitiveID as a varying on v6/v7. One run
per device. fl12_1_exec has 46 cases now.

| Device | GPU | fl12_0_exec | fl12_1_exec |
|---|---|---|---|
| Galaxy S9 (starlte, API 29) | Mali-G72, v6 | 50/50 | 33/46 |
| Moto G20 (java, API 30) | Mali-G52 r1, v7 | 50/50 | 33/46 |
| Pixel 7 (panther, API 33) | Mali-G710, v10 | 50/50 | 46/46 |

- 0008 fixes the 10 BC format cases on v6 and v7.
- The gl_PrimitiveID change is wrong as it stands: without an application
  geometry shader the value is always 0. 10 of the 13 failures are that. It is
  not in the patches.
- The other 3 (attributes.gs, attributes.restart.gs, attributes.gs.prim_id)
  are the known fault in the first hull vertex, 3 pixels each.
- d3d_fl, sparse_alias, dx12_fl12_phase0 and dx12_fl12_sparse_shadow pass on
  all three. No GPU faults.
