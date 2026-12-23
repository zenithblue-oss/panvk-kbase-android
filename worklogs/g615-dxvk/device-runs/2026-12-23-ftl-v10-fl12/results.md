# D3D12 12_1 on v10, Firebase Test Lab, 2026-12-23

Pixel 7 (panther, API 33), Mali-G710. Driver: Mesa 27 port with
patches/mesa-27 0001 to 0006, 0005 as of d8c02212 (sha256 b8b56f31...). One run.

- `fl12_1_exec` 44/44.
- d3d_fl, sparse_alias, dx12_fl12_phase0 and dx12_fl12_sparse_shadow pass.
- `fl12_0_exec` did not start: the test was packed as an executable, not as a
  library. No result.
- The driver reports D3D12 feature level 12_1.
