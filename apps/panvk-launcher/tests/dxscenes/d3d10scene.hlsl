// Shaders of d3d10scene.c, shader model 4.0; those with _41 in the name are compiled for 4.1. PanVK project code, MIT.
// Names that share a register are never used by the same entry.
cbuffer P : register(b0)
{
    float4 f[4];
    uint4 u[4];
    row_major float4x4 vp, light, world;
};
SamplerState s0 : register(s0);
SamplerComparisonState sc : register(s1);

// ================================================================ checks: general vertex and pixel shaders
struct VO { float4 pos : SV_Position; float2 uv : TEXCOORD0; };
VO vs_full(uint id : SV_VertexID) // one triangle over the whole target, at depth f[3].w
{
    VO o;
    o.uv = float2(id == 1 ? 2.0 : 0.0, id == 2 ? 2.0 : 0.0);
    o.pos = float4(o.uv.x * 2 - 1, 1 - o.uv.y * 2, f[3].w, 1);
    return o;
}
float4 ps_const() : SV_Target { return f[0]; }
uint4 ps_uint() : SV_Target { return u[0]; }
int4 ps_int() : SV_Target { return int4(u[0]); }

// ================================================================ shader model 4
Texture2D<uint2> pairs : register(t0);
uint4 ps_int4(VO i) : SV_Target // column: a pair of numbers, row: four operations
{
    uint2 v = pairs.Load(int3(i.pos.x, 0, 0));
    uint x = v.x, y = v.y, d = max(y, 1u);
    int a = int(x), b = int(y);
    switch (uint(i.pos.y)) {
    case 0: return uint4(x * y, x / d, x % d, x << (y & 31));
    case 1: return uint4(x >> (y & 31), uint(a >> int(y & 31)), x & y, x | y);
    case 2: return uint4(x ^ y, ~x, min(x, y), max(x, y));
    case 3: return uint4(uint(min(a, b)), uint(max(a, b)), uint(-a), asuint(float(x & 0xffffff)));
    default: return uint4(x == y ? 1 : 0, a < b ? 1 : 0, x < y ? 1 : 0, a >= b ? 1 : 0);
    }
}
uint4 ps_flow(VO i, bool face : SV_IsFrontFace, uint pr : SV_PrimitiveID) : SV_Target
{
    uint x = uint(i.pos.x), a[8], sum = 0, k;
    for (k = 0; k < 8; k++) a[k] = k * k + x;
    for (k = 0; k < 32; k++) {
        if (k == x + 3) continue;
        if (k > 12) break;
        sum += a[(k + x) & 7];
    }
    if (x == 5) discard;
    return uint4(sum, face ? 1 : 2, pr + 7, uint(round(ddx(i.uv.x) * 160)));
}
float4 ps_math(VO i) : SV_Target
{
    float x = i.pos.x;
    if (i.pos.y < 1) return float4(sin(x), cos(x), exp2(x * 0.5), log2(x + 1));
    if (i.pos.y < 2) return float4(rsqrt(x), 1 / x, sqrt(x), frac(x * 1.25));
    return float4(floor(-x), ceil(x * 1.5), round(x * 0.7), trunc(-x * 1.3));
}
cbuffer B1 : register(b1) { uint4 b1; };
cbuffer B2 : register(b2) { uint4 b2; };
cbuffer B3 : register(b3) { uint4 b3; };
cbuffer B4 : register(b4) { uint4 b4; };
cbuffer B5 : register(b5) { uint4 b5; };
cbuffer B6 : register(b6) { uint4 b6; };
cbuffer B7 : register(b7) { uint4 b7; };
cbuffer B8 : register(b8) { uint4 b8; };
cbuffer B9 : register(b9) { uint4 b9; };
cbuffer B10 : register(b10) { uint4 b10; };
cbuffer B11 : register(b11) { uint4 b11; };
cbuffer B12 : register(b12) { uint4 b12; };
cbuffer B13 : register(b13) { uint4 b13; };
uint4 ps_cb14() : SV_Target
{
    return u[0] + b1 * 2 + b2 * 3 + b3 * 4 + b4 * 5 + b5 * 6 + b6 * 7 + b7 * 8 + b8 * 9 + b9 * 10 + b10 * 11 + b11 * 12 + b12 * 13 + b13 * 14;
}
cbuffer Big : register(b1) { uint4 big[4096]; };
uint4 ps_big(VO i) : SV_Target { return big[u[0].x + uint(i.pos.x) * u[0].y]; }
Buffer<float4> buf : register(t0);
float4 ps_buffer(VO i) : SV_Target { return buf.Load(int(u[0].x + uint(i.pos.x))); }
Texture2D<float4> tex : register(t0);
Texture2D<float4> tex127 : register(t127);
SamplerState s15 : register(s15);
float4 ps_slots(VO i) : SV_Target { return i.pos.x < 1 ? tex127.SampleLevel(s15, float2(3, 0.5), 0) : tex.SampleLevel(s0, float2(3, 0.5), 0); }

// ================================================================ vertex input
struct In16
{
    uint a0 : A0; uint a1 : A1; uint a2 : A2; uint a3 : A3; uint a4 : A4; uint a5 : A5; uint a6 : A6; uint a7 : A7;
    uint a8 : A8; uint a9 : A9; uint a10 : A10; uint a11 : A11; uint a12 : A12; uint a13 : A13; uint a14 : A14; uint2 a15 : A15;
};
struct In32
{
    uint a0 : A0; uint a1 : A1; uint a2 : A2; uint a3 : A3; uint a4 : A4; uint a5 : A5; uint a6 : A6; uint a7 : A7;
    uint a8 : A8; uint a9 : A9; uint a10 : A10; uint a11 : A11; uint a12 : A12; uint a13 : A13; uint a14 : A14; uint a15 : A15;
    uint a16 : A16; uint a17 : A17; uint a18 : A18; uint a19 : A19; uint a20 : A20; uint a21 : A21; uint a22 : A22; uint a23 : A23;
    uint a24 : A24; uint a25 : A25; uint a26 : A26; uint a27 : A27; uint a28 : A28; uint a29 : A29; uint a30 : A30; uint2 a31 : A31;
};
struct U4 { float4 pos : SV_Position; nointerpolation uint4 v : V; };
U4 vs_in16(In16 i) // a15.y is the number of the vertex, because the system value would need a 17th input
{
    U4 o;
    uint id = i.a15.y;
    o.pos = float4(id == 1 ? 3.0 : -1.0, id == 2 ? -3.0 : 1.0, 0, 1);
    o.v.x = i.a0 + i.a1 * 2 + i.a2 * 3 + i.a3 * 4;
    o.v.y = i.a4 + i.a5 * 2 + i.a6 * 3 + i.a7 * 4;
    o.v.z = i.a8 + i.a9 * 2 + i.a10 * 3 + i.a11 * 4;
    o.v.w = i.a12 + i.a13 * 2 + i.a14 * 3 + i.a15.x * 4;
    return o;
}
U4 vs_in32_41(In32 i) // a31.y is the number of the vertex, because the system value would need a 33rd input
{
    U4 o;
    uint id = i.a31.y;
    o.pos = float4(id == 1 ? 3.0 : -1.0, id == 2 ? -3.0 : 1.0, 0, 1);
    o.v.x = i.a0 + i.a1 * 2 + i.a2 * 3 + i.a3 * 4 + i.a4 * 5 + i.a5 * 6 + i.a6 * 7 + i.a7 * 8;
    o.v.y = i.a8 + i.a9 * 2 + i.a10 * 3 + i.a11 * 4 + i.a12 * 5 + i.a13 * 6 + i.a14 * 7 + i.a15 * 8;
    o.v.z = i.a16 + i.a17 * 2 + i.a18 * 3 + i.a19 * 4 + i.a20 * 5 + i.a21 * 6 + i.a22 * 7 + i.a23 * 8;
    o.v.w = i.a24 + i.a25 * 2 + i.a26 * 3 + i.a27 * 4 + i.a28 * 5 + i.a29 * 6 + i.a30 * 7 + i.a31.x * 8;
    return o;
}
uint4 ps_v(U4 i) : SV_Target { return i.v; }
struct InInst { float2 p : POS; uint x : X; float4 c : C; uint4 same : SAME; };
struct ColorV { float4 pos : SV_Position; float4 c : COLOR; };
ColorV vs_inst(InInst i) // instance x covers pixel x of a target that is 8 wide; blue tells whether both views of the data agree
{
    ColorV o;
    o.pos = float4((i.p.x + i.x) / 4.0 - 1, i.p.y * 2 - 1, 0, 1);
    o.c = float4(i.c.xy, all(abs(i.c * 255 - float4(i.same)) < 0.01) ? 1.0 : 0.0, 1);
    return o;
}
float4 ps_color(ColorV i) : SV_Target { return i.c; }
ColorV vs_pos(float2 p : POS)
{
    ColorV o;
    o.pos = float4(p, 0, 1);
    o.c = f[0];
    return o;
}

// ================================================================ geometry shader, stream output
struct Id { uint id : ID; };
Id vs_id(uint id : SV_VertexID) { Id o; o.id = id; return o; }
struct GO { float4 pos : SV_Position; nointerpolation uint4 v : V; uint layer : SV_RenderTargetArrayIndex; uint view : SV_ViewportArrayIndex; };
[maxvertexcount(4)] void gs_layer(point Id i[1], uint pr : SV_PrimitiveID, inout TriangleStream<GO> s) // primitive p: layer p / 2, viewport p % 2
{
    for (uint k = 0; k < 4; k++) {
        GO o;
        o.pos = float4(float(k & 1) * 2 - 1, 1 - float(k >> 1) * 2, 0, 1);
        o.v = uint4(i[0].id + 1, pr, 0, 255);
        o.layer = pr >> 1;
        o.view = pr & 1;
        s.Append(o);
    }
}
[maxvertexcount(4)] void gs_adj(lineadj Id i[4], inout TriangleStream<U4> s)
{
    for (uint k = 0; k < 4; k++) {
        U4 o;
        o.pos = float4(float(k & 1) * 2 - 1, 1 - float(k >> 1) * 2, 0, 1);
        o.v = uint4(i[0].id, i[1].id, i[2].id, i[3].id);
        s.Append(o);
    }
}
struct So { float4 a : STREAMA; float2 b : STREAMB; float c : STREAMC; uint d : STREAMD; };
So captured(uint n)
{
    So o;
    o.a = float4(n, n * n, -float(n), 0.5);
    o.b = float2(n * 3, 7);
    o.c = float(n) * 0.25;
    o.d = n * 0x01010101u;
    return o;
}
[maxvertexcount(1)] void gs_so4(point Id i[1], inout PointStream<So> s) { s.Append(captured(i[0].id)); }
// the same again, but with another bytecode: DXVK 3.2.1 keeps one layout for each bytecode
[maxvertexcount(2)] void gs_so_many(point Id i[1], inout PointStream<So> s) { s.Append(captured(i[0].id)); }
[maxvertexcount(3)] void gs_so_zero(point Id i[1], inout PointStream<So> s) { s.Append(captured(i[0].id)); }
So vs_so4(uint id : SV_VertexID) { return captured(id); }
U4 vs_so(float4 a : STREAMA) // draws the captured points, one pixel each, into a target that is 16 wide
{
    U4 o;
    o.pos = float4((a.x + 0.5) / 8 - 1, 0, 0, 1);
    o.v = uint4(a.y, -a.z, 0, 255);
    return o;
}

// ================================================================ textures
Texture2DArray<float4> tex_array : register(t0);
TextureCube<float4> cube : register(t0);
TextureCubeArray<float4> cubes : register(t0);
Texture1D<float4> tex_1d : register(t0);
Texture3D<float4> tex_3d : register(t1);
Texture2D<uint4> tex_uint : register(t0);
Texture2D<float> tex_depth : register(t0);
Texture2D<uint2> tex_stencil : register(t1);
Texture2DMS<float4, 4> tex_ms4 : register(t0);
Texture2DMS<float4> tex_ms : register(t0);
Texture2DMS<float> tex_ms_depth : register(t0);
float3 face_dir(uint k)
{
    float3 v = float3(k < 2 ? 1 : 0, k >> 1 == 1 ? 1 : 0, k >> 1 == 2 ? 1 : 0);
    return (k & 1 ? -v : v) + float3(0.01, 0.02, 0.03);
}
float4 ps_array(VO i) : SV_Target { return tex_array.Sample(s0, float3(0.5, 0.5, i.pos.x - 0.5 + 0.3)); } // the layer is rounded to the nearest one
float4 ps_last_layer(VO i) : SV_Target { return tex_array.Load(int4(0, 0, u[0].x, 0)); }
float4 ps_cube(VO i) : SV_Target { return cube.Sample(s0, face_dir(uint(i.pos.x))); }
float4 ps_cubes_41(VO i) : SV_Target { uint x = uint(i.pos.x); return cubes.Sample(s0, float4(face_dir(x % 6), x / 6)); }
float4 ps_1d3d(VO i) : SV_Target // left half: 1D, right half: 3D, linear
{
    float x = (i.pos.x < 4 ? i.uv.x * 2 : i.uv.x * 2 - 1) + 0.125; // half way between two texels
    return i.pos.x < 4 ? tex_1d.SampleLevel(s0, x, 0) : tex_3d.SampleLevel(s0, float3(x, 0.5, x), 0);
}
float4 ps_load(VO i) : SV_Target { return tex.Load(int3(i.pos.xy, 0)); }
uint4 ps_load_uint(VO i) : SV_Target { return tex_uint.Load(int3(i.pos.xy, 0)); }
float4 ps_depth(VO i) : SV_Target { return float4(tex_depth.Load(int3(i.pos.xy, 0)), tex_stencil.Load(int3(i.pos.xy, 0)).y, 0, 1); }
float4 ps_shadow(VO i) : SV_Target { return tex_depth.SampleCmpLevelZero(sc, i.uv, f[0].x); }
float4 ps_at(VO i) : SV_Target // pixel n samples at f[n] with an explicit level
{
    float4 p = f[uint(i.pos.x)];
    return tex.SampleLevel(s0, p.xy, p.z);
}
float4 ps_grad(VO i) : SV_Target { return tex.SampleGrad(s0, i.uv, f[0].xy, f[0].zw); }
float4 ps_bias(VO i) : SV_Target { return tex.SampleBias(s0, i.uv, f[0].x); }
float4 ps_offset(VO i) : SV_Target // the same texel in four ways, and the sizes
{
    uint w, h, n;
    float2 c = float2(2.5, 1.5) / 8;
    tex.GetDimensions(1, w, h, n);
    switch (uint(i.pos.x)) {
    case 0: return tex.SampleLevel(s0, c, 0, int2(-2, 3));
    case 1: return tex.Load(int3(2, 1, 0), int2(-2, 3));
    case 2: return tex.SampleLevel(s0, c + float2(-2, 3) / 8, 0);
    default: return float4(w, h, n, 255) / 255;
    }
}
float4 ps_lod_41(VO i) : SV_Target { return tex.Sample(s0, i.uv * f[0].x); } // dxpatch.py makes it the instruction lod: clamped level, level
float4 ps_gather_41(VO i) : SV_Target { return i.pos.x < 1 ? tex.Gather(s0, float2(0.5, 0.5)) : tex.Gather(s0, float2(0.5, 0.5), int2(-1, 1)); }
float4 ps_last(VO i) : SV_Target { return tex.Load(int3(u[0].xy, 0)); }
float4 ps_last_3d(VO i) : SV_Target { return tex_3d.Load(int4(u[0].xyz, 0)); }
float4 ps_last_1d(VO i) : SV_Target { return tex_1d.Load(int2(u[0].x, 0)); }

// ================================================================ multisampling and coverage
float4 ps_read_sample(VO i) : SV_Target // the number of the sample has to be a constant in 4.0
{
    int2 p = int2(i.pos.xy);
    switch (u[0].x) {
    case 0: return tex_ms4.Load(p, 0);
    case 1: return tex_ms4.Load(p, 1);
    case 2: return tex_ms4.Load(p, 2);
    default: return tex_ms4.Load(p, 3);
    }
}
float4 ps_read_sample_41(VO i) : SV_Target { return tex_ms.Load(int2(i.pos.xy), u[0].x); }
float4 ps_read_depth_41(VO i) : SV_Target { return tex_ms_depth.Load(int2(i.pos.xy), u[0].x); }
float4 ps_sample_41(VO i, uint s : SV_SampleIndex) : SV_Target { return float4(s, i.uv, 1); } // dxpatch.py gives uv the modifier sample
struct Masked { float4 c : SV_Target; uint mask : SV_Coverage; };
Masked ps_mask_41() { Masked o; o.c = f[0]; o.mask = u[0].x; return o; }

float4 ps_load_slice(VO i) : SV_Target { return tex_array.Load(int4(i.pos.xy, 0, 0)); }

// ================================================================ first draw with a new pixel shader: used only by c_new_shader
struct Pass { float4 pos : SV_Position; float4 a : AA; nointerpolation uint4 b : BB; float4 c : CC; };
Pass vs_new(uint id : SV_VertexID) { Pass o; o.pos = float4(id == 1 ? 3 : -1, id == 2 ? -3 : 1, 0, 1); o.a = f[0]; o.b = u[0]; o.c = f[1]; return o; }
float4 ps_new_linear(Pass i) : SV_Target { return i.a.wzyx; }
float4 ps_new_flat(Pass i) : SV_Target { return float4(i.b) * 0.5; }
float4 ps_new_last(Pass i) : SV_Target { return i.c.yxwz; }
float4 ps_new_load(Pass i) : SV_Target { return tex.Load(int3(i.pos.xy, 0)).wzyx; }
float4 ps_new_ms(Pass i) : SV_Target { return tex_ms4.Load(int2(i.pos.xy), 3).wzyx; }
float4 ps_new_typed(Pass i) : SV_Target { return buf.Load(int(i.pos.x) + 4 * int(i.pos.y)).wzyx; }

// ================================================================ output merger
struct Dual { float4 a : SV_Target0; float4 b : SV_Target1; };
Dual ps_dual() { Dual o; o.a = f[0]; o.b = f[1]; return o; }
struct Eight { float4 c[8] : SV_Target; };
Eight ps_eight()
{
    Eight o;
    for (uint k = 0; k < 8; k++) o.c[k] = float4(k + 1, k * 2 + 1, 200 - k, 128) / 255.0;
    return o;
}
struct ClipO { float4 pos : SV_Position; float clip : CLIPDIST; float cull : CULLDIST; };
ClipO vs_clip(uint id : SV_VertexID) // dxpatch.py makes them SV_ClipDistance and SV_CullDistance.
// two triangles over the target: the first is clipped at half width, the second culled
{
    ClipO o;
    uint k = id % 3;
    float2 t = float2(k == 1 ? 2.0 : 0.0, k == 2 ? 2.0 : 0.0);
    o.pos = float4(t.x * 2 - 1, 1 - t.y * 2, 0, 1);
    o.clip = id < 3 ? 0.5 - t.x : 1;
    o.cull = id < 3 ? 1 : -1;
    return o;
}
struct DepthO { float4 c : SV_Target; float d : SV_Depth; };
DepthO ps_depth_out(VO i) { DepthO o; o.c = f[0]; o.d = i.pos.x < 4 ? 0.25 : 0.75; return o; }

// ================================================================ scene
// f[0]: camera position, w = time; f[1]: direction to the light, w = time of a frame; f[2]: colour
struct SceneV { float4 pos : SV_Position; float3 w : WORLD; float3 n : NORMAL; float3 uv : TEXCOORD0; float4 c : COLOR; };
struct MeshIn { float3 p : POSITION; float3 n : NORMAL; float2 uv : TEXCOORD0; };
SceneV scene_v(float3 p, float3 n, float3 uv, float4 c)
{
    SceneV o;
    o.pos = mul(vp, float4(p, 1));
    o.w = p;
    o.n = n;
    o.uv = uv;
    o.c = c;
    return o;
}
SceneV vs_mesh(MeshIn i) { return scene_v(mul(world, float4(i.p, 1)).xyz, mul((float3x3)world, i.n), float3(i.uv, 0), f[2]); }
float4 vs_mesh_shadow(MeshIn i) : SV_Position { return mul(light, mul(world, float4(i.p, 1))); }
float3 turn(float3 p, float a)
{
    float s = sin(a), c = cos(a);
    p = float3(p.x * c + p.z * s, p.y, p.z * c - p.x * s);
    return float3(p.x, p.y * c - p.z * s, p.y * s + p.z * c);
}
float3 box_at(float3 p, uint n) // 24 instances in a ring
{
    float a = 6.2831853 * n / 24, b = a + f[0].w * 0.25, t = f[0].w * (n & 1 ? 1.3 : -0.9);
    return turn(p, t) * 0.24 + float3(3.6 * cos(b), 0.9 + 0.25 * sin(f[0].w + n), 3.6 * sin(b));
}
SceneV vs_box(MeshIn i, uint n : SV_InstanceID)
{
    float a = 6.2831853 * n / 24;
    float3 c = 0.7 + 0.5 * cos(a + float3(0, 2.1, 4.2));
    return scene_v(box_at(i.p, n), turn(i.n, f[0].w * (n & 1 ? 1.3 : -0.9)), float3(i.uv, 1 + n % 3), float4(c, 1));
}
float4 vs_box_shadow(MeshIn i, uint n : SV_InstanceID) : SV_Position { return mul(light, float4(box_at(i.p, n), 1)); }
SceneV vs_floor(uint id : SV_VertexID)
{
    float2 p = float2(id & 1, id >> 1) * 24 - 12;
    return scene_v(float3(p.x, 0, p.y), float3(0, 1, 0), float3(p * 0.5, 0), 1);
}
SceneV vs_ball(uint id : SV_VertexID) // 32 x 16 fields with 6 vertices
{
    uint c = id % 6, q = id / 6;
    float x = float(q % 32) + (c == 1 || c == 2 || c == 4 ? 1 : 0), y = float(q / 32) + (c == 2 || c == 4 || c == 5 ? 1 : 0);
    float a = x * 6.2831853 / 32, b = y * 3.1415927 / 16;
    float3 n = float3(sin(b) * cos(a), cos(b), sin(b) * sin(a));
    return scene_v(mul(world, float4(n, 1)).xyz, n, 0, 1);
}
cbuffer Faces : register(b1) { row_major float4x4 face_vp[6]; };
struct CubeV { float4 pos : SV_Position; float3 w : WORLD; float3 n : NORMAL; float3 uv : TEXCOORD0; float4 c : COLOR; uint layer : SV_RenderTargetArrayIndex; };
[maxvertexcount(18)] void gs_six(triangle SceneV i[3], inout TriangleStream<CubeV> s) // one pass draws the six faces of the cube map
{
    for (uint k = 0; k < 6; k++) {
        for (uint j = 0; j < 3; j++) {
            CubeV o;
            o.pos = mul(face_vp[k], float4(i[j].w, 1));
            o.w = i[j].w;
            o.n = i[j].n;
            o.uv = i[j].uv;
            o.c = i[j].c;
            o.layer = k;
            s.Append(o);
        }
        s.RestartStrip();
    }
}
Texture2DArray<float4> tiles : register(t0);
Texture2D<float> shadow_map : register(t1);
TextureCube<float4> around : register(t2);
float3 foggy(float3 c, float3 w)
{
    float fog = saturate(length(f[0].xyz - w) / 22 - 0.25);
    return lerp(c, float3(0.05, 0.08, 0.14), fog * fog);
}
float4 ps_scene(SceneV i) : SV_Target
{
    float3 n = normalize(i.n), v = normalize(f[0].xyz - i.w), l = f[1].xyz;
    float4 s = mul(light, float4(i.w, 1));
    float lit = shadow_map.SampleCmpLevelZero(sc, float2(s.x * 0.5 + 0.5, 0.5 - s.y * 0.5), s.z - 0.004);
    float3 c = tiles.Sample(s0, i.uv).rgb * i.c.rgb;
    float d = saturate(dot(n, l)) * lit, sp = pow(saturate(dot(n, normalize(l + v))), 48) * lit;
    return float4(foggy(c * (0.22 + 0.85 * d) + sp * 0.6, i.w), 1);
}
float4 ps_ball(SceneV i) : SV_Target // reflects the cube map of this frame
{
    float3 n = normalize(i.n), v = normalize(i.w - f[0].xyz), l = f[1].xyz;
    float edge = pow(1 - saturate(-dot(n, v)), 3);
    float3 c = around.Sample(s0, reflect(v, n)).rgb * (0.75 + 0.5 * edge) + pow(saturate(dot(n, normalize(l - v))), 90);
    return float4(foggy(c, i.w), 1);
}
// sparks: a geometry shader moves them and writes them back through stream output, a second one makes a quad of each
struct Spark { float3 p : POSITION; float age : AGE; float3 v : VELOCITY; uint seed : SEED; };
uint next(uint x) { return x * 1664525u + 1013904223u; }
Spark vs_spark(Spark i) { return i; }
[maxvertexcount(1)] void gs_move(point Spark i[1], uint id : SV_PrimitiveID, inout PointStream<Spark> o)
{
    Spark p = i[0];
    float dt = f[1].w;
    p.age -= dt;
    p.v.y -= 2.5 * dt;
    p.p += p.v * dt;
    if (p.p.y < 0.03) { p.p.y = 0.03; p.v *= float3(0.7, -0.55, 0.7); }
    if (p.age <= 0) {
        uint s = next(p.seed ^ id * 747796405u);
        float a = float(s >> 16) / 65536 * 6.2831853;
        s = next(s);
        float r = float(s >> 16) / 65536;
        s = next(s);
        p.p = float3(0, 0.2, 0);
        p.v = float3(cos(a) * (0.6 + r), 3.2 + r, sin(a) * (0.6 + r));
        p.age = 1 + 3 * float(s >> 16) / 65536;
        p.seed = s;
    }
    o.Append(p);
}
[maxvertexcount(4)] void gs_spark(point Spark i[1], inout TriangleStream<ColorV> s)
{
    float4 q = mul(vp, float4(i[0].p, 1));
    for (uint k = 0; k < 4; k++) {
        ColorV o;
        o.pos = q;
        o.pos.xy += (float2(k & 1, k >> 1) - 0.5) * float2(0.045, 0.08);
        o.c = float4(1.0, 0.35 + 0.4 * saturate(i[0].v.y * 0.3), 0.12, 1) * saturate(i[0].age);
        s.Append(o);
    }
}
VO vs_hud(uint id : SV_VertexID) // the two panels: a left and a right strip of the picture
{
    VO o;
    uint k = id % 6;
    k = k < 3 ? k : 6 - k;
    float x0 = id < 6 ? 0 : f[0].y, x1 = id < 6 ? f[0].x : 1;
    o.uv = float2((k & 1) ? x1 : x0, k >> 1);
    o.pos = float4(o.uv.x * 2 - 1, 1 - o.uv.y * 2, 0, 1);
    return o;
}
