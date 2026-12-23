# D3D12 12_0 and 12_1 on v12, Firebase Test Lab, 2026-12-23

Galaxy Tab S10+ (gts10pwifi, API 36), Mali-G720. Driver: Mesa 27 port with
patches/mesa-27 0001 to 0006 (sha256 e696d7fe...). One run.

- `fl12_0_exec` 50/50, `fl12_1_exec` 44/44.
- d3d_fl, sparse_alias, dx12_fl12_phase0 and dx12_fl12_sparse_shadow pass.
- The driver reports D3D12 feature level 12_1.
