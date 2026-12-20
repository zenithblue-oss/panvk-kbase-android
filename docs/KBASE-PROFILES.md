# Kbase profiles

Selection key (minimum): `pan_arch + gpu_id + frontend + kbase_uapi`.
Preferred: `<arch>-<gpu-id>-<frontend>-<uapi>`. Never select from the Android
marketing GPU string.

Primary: `g615-v11-csf` — Poco X6 Pro, Dimensity 8300-Ultra, G615 MC6
(`Mali-G615 6 cores r1p3 0xB8A3`), CSF, `/dev/mali0` mode `crw-rw-rw-`.

Validated v10: `g610-v10-csf` — Redmi Note 13 Pro+ 5G (`zircon`), Dimensity
7200-Ultra (`MT6886`), Mali-G610 MC4 (`Mali-G610 4 cores r0p0 0xa8670000`,
`coreMask 0x50005`), CSF uAPI `1.18`, `/dev/mali0` mode `crw-rw-rw-`,
`texture_features[0] 0xc1fe039e` (BC1-BC3 native in hardware, BC4-BC7
require emulation), PanProbe 41/41 + `sparse_kbase` 18/18.

Probe (`tests/kbase-probe/`) captures before any Vulkan: SoC/GPU model/ID,
pan arch, `/dev/mali0` existence + O_RDONLY/O_RDWR + errno (ROOT/SHELL and
target-app UID separately), Kbase UAPI, DDK/module version if safely readable,
JM/CSF, shader-core mask, coherency, memory, CSF interface properties.
A driver that only opens `/dev/mali0` as root is not app-loadable.
