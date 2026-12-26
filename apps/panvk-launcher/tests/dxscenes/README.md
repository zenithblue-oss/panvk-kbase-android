# dxscenes: 3D scenes for Direct3D 8, 9, 10 and 11

Four Windows programs in plain C, one for each API. Each draws a small 3D scene with a panel on the screen, and checks the features of
its API by drawing or computing something small, reading it back and comparing it with the value that the rules of the API give. In
PanPlay they test DXVK and the Vulkan driver together. No asset files, no engine, no Microsoft DLL or sample code.

| Program | API | Checks | Picture |
|---|---|---|---|
| `d3d8scene` | Direct3D 8, vertex shader 1.1, pixel shaders 1.1 to 1.4 | 36 | a knot that reflects a cube map, lit boxes, water moved by bump maps |
| `d3d9scene` | Direct3D 9, shader models 2 and 3, fixed function | 37 | a knot, instanced boxes, a pool with waves from a vertex texture, a shadow map |
| `d3d10scene` | Direct3D 10, levels 10_0 and 10_1 | 46 | a ball that reflects 24 boxes and a knot, 4096 sparks through stream output |
| `d3d11scene` | Direct3D 11, levels 11_0 and 11_1 | 50 | a tessellated ball above a floor, a shadow map, 4096 particles of a compute shader |

## Command line

    <name>-<arch>.exe [-secs N] [-frames N] [-only FEATURE] [-skip A,B] [-shot file.bmp] [nohud] [nodraw] [nopresent] [trace]

- No arguments: runs until somebody closes the window. This is the form for people.
- `-secs N` or `-frames N`: ends by itself, for automation. The environment variable `DXSCENE_SECS` does the same as `-secs`.
- `-only VERTEX_INPUT`, `-skip VERTEX_INPUT,QUERIES`: names as in the log, with `_` for a space. Such a run is not the whole test.
- `-shot file.bmp`: saves one picture. `nohud`: no panel. `nopresent`: draws, but shows nothing, for a computer without a screen.
- `nodraw`: the control, see below. `trace`: prints each step and waits for the GPU after it, to find a crash or a hang.

The checks run at the start, one of them each second while the scene is drawn, and all of them again at the end. A check that is right
once and wrong later fails.

## Result

The exit code is 0 only if no check failed. All lines start with `DXSCENE: `:

    DXSCENE: Present frame=1 hr=0x00000000
    DXSCENE: check BLENDING PASS separate alpha, constant factor, dual source (round 1)
    DXSCENE: failed QUERIES times=1 of=3 first: ...
    DXSCENE: known BC1_TO_BC5 ...
    DXSCENE: PASS api=d3d11 level=11_1 features= pass= fail= known= not_offered= checks= frames= secs= fps= low1= gpu_ms= startup= driver="" adapter=""

The last line is `PASS` or `FAIL`. With `FAIL`, `reason=` names the features, or it is `reason=hang during=...` (60 s without a step) or
`reason=api hr=...` (a call failed, for example because the device was lost). The time spent in checks is not part of the fps values.

| Word | Meaning | Test fails |
|---|---|---|
| `PASS` | every value was right | no |
| `FAIL` | at least one value was wrong | yes |
| `NOT_OFFERED` | optional, and the driver does not offer it. Never counted as a pass | no |
| `DEVIATION` | breaks the rules on purpose, only on a Mali GPU: PanVK stores BC textures in another form to save memory. Up to a measured limit for each format; above it `FAIL` | no |
| `KNOWN_LIMIT` | a known limit of the hardware or driver, only on a Mali GPU | no |

The checks of compressed textures print for each format, for example, `BC1 792/1408 mean 18 max 67`: 792 of 1408 values are off by more than
the rules allow, and the mean error of all values and the largest one are 18 and 67 steps of 255 (percent for BC6H). For BC7, `block` is the
mean error of the worst 4 x 4 block, which decides. `BC7 soft` has blocks as in pictures, `BC7 hard` has jumping colors and a wide limit.

A known fault of DXVK stays a `FAIL`. The text of the check then names the cause. A driver fault can look the same.

**Control.** With `nodraw` every draw and dispatch is left out. Then no check may pass; one that does proves nothing and is printed as
`control passes_without_draws NAME`. Run it after each change of a check.

## Direct3D 11: what the feature levels require

From Microsoft's tables "Direct3D feature levels" and "Hardware support for Direct3D 11 formats", and the D3D11 functional specification.

| Feature | 11_0 | 11_1 | Here |
|---|---|---|---|
| Shader model 5, all six stages | yes | yes | tested |
| Hull and domain shaders, tessellation | yes | yes | tested, but not up to the factor 64 |
| Compute shaders, shared memory, barriers | yes | yes | tested with 64 threads in a group, not with 1024 |
| Structured, raw, append and consume buffers, atomics | yes | yes | tested |
| Typed UAVs | yes | yes | tested in R32 and RGBA8 |
| Indirect draw and dispatch | yes | yes | tested |
| Geometry shader with instances, 4 output streams | yes | yes | tested with 2 streams |
| 32 vertex elements, 32 vertex buffers | yes | yes | tested |
| Dynamic shader linking | yes | yes | tested |
| Deferred contexts | yes | yes | tested on 2 threads |
| BC1 to BC5, BC6H, BC7 | yes | yes | tested; of BC6H and BC7 one block mode each |
| Cube arrays, Gather4 with offset and comparison | yes | yes | tested |
| 4 and 8 samples, sample shading, coverage, alpha to coverage | yes | yes | tested |
| 8 render targets with blending and masks of their own | yes | yes | tested |
| Textures up to 16384, volumes up to 2048 | yes | yes | tested |
| Anisotropy 16, border color, mirror once | yes | yes | tested |
| Occlusion, statistics, time stamps, predication | yes | yes | tested; DXVK ignores predication, so it is "not offered" |
| `SetResourceMinLOD` | yes | yes | tested; DXVK ignores it, so it is "not offered" |
| Logic operations | optional | yes | tested |
| Constant buffer offsets, partial updates | optional | yes | tested |
| UAVs in every stage, 64 slots | no | yes | tested, slot 63 |
| Forced sample count, drawing with UAVs only | no | yes | tested |
| 16 bit color formats, `ClearView`, overlapping copies, SAD4 | optional | optional | tested |
| Doubles, minimum precision | optional | optional | left out: few games use them |
| Tiled resources, fences, video, shared resources | optional | optional | left out: not part of 11_0 and 11_1, or another process is needed |

## Direct3D 10: what the feature levels require

| Feature | 10_0 | 10_1 | Here |
|---|---|---|---|
| Shader model 4.0, geometry shader, integers | yes | yes | tested |
| Shader model 4.1 | no | yes | tested |
| Stream output, `DrawAuto`, overflow, 4 buffers | yes | yes | tested |
| 14 constant buffers with 4096 vectors, 128 textures, 16 samplers | yes | yes | tested; not all 128 textures at once |
| 16 vertex elements and buffers | yes | yes | tested |
| 32 vertex elements and buffers | no | yes | tested |
| BC1 to BC5, typeless formats, shared exponent | yes | yes | tested |
| 8 render targets, dual source blending | yes | yes | tested |
| Blend state for each target | no | yes | tested |
| Cube arrays, Gather4, LOD query, sample shading, coverage output, depth samples | no | yes | tested |
| Copies between BC and integer formats | no | yes | tested |
| 4 samples | optional | yes | tested |
| Textures up to 8192, volumes up to 2048, 512 layers | yes | yes | tested |
| Queries, predication | yes | yes | tested; DXVK ignores predication, so it is "not offered" |
| Effects, state blocks | outside the API | outside the API | left out: they need another library |
| Text filter, `CreateCounter`, shared resources | optional | optional | left out: DXVK does not offer them, or another process is needed |

`DEVICE LEVEL 10_0` makes a second device through `D3D10CreateDevice`, the older of the two entry points.

## Direct3D 9

Direct3D 9 has no feature levels, a device lists its abilities. This is what a game of shader model 3 expects.

| Feature | Here |
|---|---|
| Vertex and pixel shaders 2.0 and 3.0, flow control, vertex textures, instancing | tested |
| Shader model 1 | left out here, tested in `d3d8scene` |
| Matrices, lights, texture stages, fog, alpha test, point sprites | tested; spot lights, vertex blending and bump maps in `d3d8scene` |
| 4 render targets, blending, separate alpha, two-sided stencil, scissor, clip planes | tested |
| Several samples, resolve, sample mask | tested |
| Float targets, sRGB read and write, 15 color formats | tested |
| DXT1, DXT3, DXT5, ATI2, cube and volume textures, automatic mip levels | tested |
| INTZ, depth formats as shadow maps | tested |
| NULL target, DF24, RESZ, ATOC | left out: codes of single GPU makers, not part of the API |
| Occlusion, event and time queries, state blocks, dynamic buffers, reset with a managed texture | tested |
| `Direct3DCreate9Ex`, full screen, a second swap chain, software vertex processing | left out |

## Direct3D 8

| Feature | Here |
|---|---|
| Vertex shader 1.1, 96 constants, 3 streams | tested |
| Pixel shaders 1.1 to 1.4 with all texture instructions that DXVK offers | tested |
| Fixed function: lights, vertex blending, 20 texture operations, bump maps, texture coordinates, fog | tested |
| Alpha test, stencil, multisampling, point sprites, clip planes, ZBIAS | tested |
| DXT1 to DXT5, 13 color formats, cube and volume textures | tested |
| `CopyRects`, `UpdateTexture`, state blocks, dynamic buffers, reset | tested |
| Palette textures | left out: DXVK does not support P8 |
| `ProcessVertices`, line patterns, N and RT patches, `GetInfo`, front buffer copies | left out: hardly used, or not offered by DXVK |

The panel of `d3d8scene` shows no GPU time, because Direct3D 8 has no queries.

## Faults of DXVK 3.2.1 that these tests show

| Check | Cause | Repair |
|---|---|---|
| `POINT_SPRITES_PS_2`, `POINT_SPRITES_PS_1.4` | the point coordinate replaces only registers of shader model 3 | `point-sprite-t-registers.patch` |
| `10_BIT_VERTICES` | w is not 1 | `10-bit-vertices-w.patch` |
| `BUMP_MAP_LUMINANCE`, `BUMP_MAP_MATRIX` | the luminance is lost, two matrix values change places | none |
| `COLOR_FORMATS`, `TEXTURE_FORMATS` | X4R4G4B4 does not read alpha as 1 | none |
| `STREAM_OUT_STRIDE_0`, `PIPELINE_STATISTICS` in `d3d10scene` | stride 0 is not handled, `GetData` wants the size of Direct3D 11 | none |
| `PREDICATION`, `RESOURCE_MIN_LOD` | the functions are empty | none, shown as "not offered" |

`SECOND_SO_STREAM` in `d3d11scene` fails too, but its cause is not proven: it can be in DXVK, in the driver or in the test.
`second-stream-decorations.patch` is an attempt, not a proven repair.

PanPlay 1.4.0 bundles DXVK 3.1.1, without these patches. They are for 3.2.1, are on the branch `panplay-dx-scenes`, and have not been built and
tried yet.

## Build

    MINGW=<llvm-mingw> VKD3D_COMPILER=<vkd3d-compiler> build-dxscenes.sh <out dir> [x86_64|arm64ec|i686 ...]

`DXSCENES="d3d11scene"` builds only that program. `DXSCENE_SKIP_SHADERS=1` takes the checked-in `*_shaders.h`; after a change in a `.hlsl`
file build once without it. `dxpatch.py` adds what vkd3d-compiler 1.19 cannot write for shader models 4 and 5. The shaders of `d3d8scene`
are written as tokens in the C file. `bc6h_selftest.c` checks the limits for BC6H and BC7 in `scene.h` without a GPU; its first lines say how.

## What a pass does not prove

Each check is a small case. A pass says nothing about speed, about hours of play, about hundreds of pipelines in one frame, about full
screen or a new size of a Direct3D 10 or 11 window, or about textures that are loaded while they are in use. The first round matters most:
DXVK first links a pipeline from parts and replaces it later, so a fault in the linked one can show in round 1 only.

PanVK project code, MIT.
