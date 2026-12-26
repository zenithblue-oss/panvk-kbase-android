# D3D12 12_0 and 12_1 on v6 and v7, Firebase Test Lab, 2026-12-23

First run of these features on real v6/v7 hardware. Driver: Mesa 27 port with
patches/mesa-27 0001 to 0006 (sha256 e696d7fe...). One run per device.

| Device | GPU | fl12_0_exec | fl12_1_exec | d3d_fl, sparse_alias, phase0, sparse_shadow |
|---|---|---|---|---|
| Galaxy S9 (starlte, API 29) | Mali-G72, v6 | 40 pass, 30 fail | 40 pass, 4 fail | pass |
| Moto G20 (java, API 30) | Mali-G52 r1, v7 | 40 pass, 10 fail | 40 pass, 4 fail | pass |

- 12_0: every failure is in the 10 BC format cases (v6 logs three failures per
  format). All other sparse cases pass, residency feedback included.
- 12_1: all 20 interlock cases pass. Conservative rasterization fails
  attributes.gs, attributes.restart.gs, attributes.indexed_indirect and
  attributes.tess.level3, with the same numbers on both GPUs.
- The driver reports D3D12 feature level 12_1 on both.
