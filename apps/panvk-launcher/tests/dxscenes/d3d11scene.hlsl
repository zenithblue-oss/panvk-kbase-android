// Shaders of d3d11scene.c, shader model 5.0. PanVK project code, MIT.
// Names that share a register are never used by the same entry. dxpatch.py explains mark and mark2.
cbuffer P : register(b0)
{
    float4 f[4];
    uint4 u[4];
    row_major float4x4 vp, light, world;
};
SamplerState s0 : register(s0);
SamplerComparisonState sc : register(s1);
RWBuffer<uint> mark : register(u7);
RWBuffer<uint> mark2 : register(u6);
// the kind of a mark has to be a constant in the bytecode, so it is written out at each use
#define MARK(r, x, k, n) InterlockedCompareExchange(mark[x], k, n, r)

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

// ================================================================ integer operations
StructuredBuffer<uint2> int_in : register(t0);
RWStructuredBuffer<uint> int_out : register(u0);
[numthreads(16, 1, 1)] void cs_int(uint3 d : SV_DispatchThreadID)
{
    uint x = int_in[d.x].x, y = int_in[d.x].y, r;
    int_out[d.x * 8 + 0] = countbits(x);
    int_out[d.x * 8 + 1] = firstbithigh(x);
    int_out[d.x * 8 + 2] = firstbitlow(x);
    int_out[d.x * 8 + 3] = f32tof16(float(x & 1023));
    int_out[d.x * 8 + 4] = asuint(f16tof32(y & 0x7bff));
    int_out[d.x * 8 + 5] = x / max(y, 1u);
    int_out[d.x * 8 + 6] = x % max(y, 1u);
    MARK(r, x, 1, 0);
    int_out[d.x * 8 + 7] = r;
}

// ================================================================ vertex input
struct In32
{
    uint a0 : A0; uint a1 : A1; uint a2 : A2; uint a3 : A3; uint a4 : A4; uint a5 : A5; uint a6 : A6; uint a7 : A7;
    uint a8 : A8; uint a9 : A9; uint a10 : A10; uint a11 : A11; uint a12 : A12; uint a13 : A13; uint a14 : A14; uint a15 : A15;
    uint a16 : A16; uint a17 : A17; uint a18 : A18; uint a19 : A19; uint a20 : A20; uint a21 : A21; uint a22 : A22; uint a23 : A23;
    uint a24 : A24; uint a25 : A25; uint a26 : A26; uint a27 : A27; uint a28 : A28; uint a29 : A29; uint a30 : A30; uint2 a31 : A31;
};
struct U4 { float4 pos : SV_Position; nointerpolation uint4 v : V; };
U4 vs_in32(In32 i) // a31.y is the number of the vertex, because the system value would need a 33rd input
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
struct In16
{
    uint a0 : A0; uint a1 : A1; uint a2 : A2; uint a3 : A3; uint a4 : A4; uint a5 : A5; uint a6 : A6; uint a7 : A7;
    uint a8 : A8; uint a9 : A9; uint a10 : A10; uint a11 : A11; uint a12 : A12; uint a13 : A13; uint a14 : A14; uint2 a15 : A15;
};
U4 vs_in16(In16 i)
{
    U4 o;
    uint id = i.a15.y;
    o.pos = float4(id == 1 ? 3.0 : -1.0, id == 2 ? -3.0 : 1.0, 0, 1);
    o.v.x = i.a0 + i.a1 * 2 + i.a2 * 3 + i.a3 * 4 + i.a4 * 5 + i.a5 * 6 + i.a6 * 7 + i.a7 * 8;
    o.v.y = i.a8 + i.a9 * 2 + i.a10 * 3 + i.a11 * 4 + i.a12 * 5 + i.a13 * 6 + i.a14 * 7 + i.a15.x * 8;
    o.v.zw = 0;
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
[maxvertexcount(4)] void gs_inst(point Id i[1], inout TriangleStream<U4> s) // 4 instances, each covers one column
{
    uint n;
    MARK(n, 0, 6, 0);
    for (uint k = 0; k < 4; k++) {
        U4 o;
        o.pos = float4(float(n + (k & 1)) * 0.5 - 1, 1 - float(k >> 1) * 2, 0, 1);
        o.v = uint4(n + 10, i[0].id, 0, 255);
        s.Append(o);
    }
}
struct S0 { float4 a : STREAMA; };
struct S1 { float2 b : STREAMB; };
[maxvertexcount(2)] void gs_so(point Id i[1], inout PointStream<S0> s, inout PointStream<S1> t)
{
    uint n = i[0].id;
    S0 a;
    a.a = float4(n, n * n, -float(n), 0.5);
    s.Append(a);
    if (n & 1) {
        S1 b;
        b.b = float2(n * 3, 7);
        t.Append(b);
    }
}
U4 vs_so(float4 a : STREAMA) // draws the captured points, one pixel each, into a target that is 16 wide
{
    U4 o;
    o.pos = float4((a.x + 0.5) / 8 - 1, 0, 0, 1);
    o.v = uint4(a.y, -a.z, 0, 255);
    return o;
}

// ================================================================ tessellation
struct CP { float2 p : POS; };
struct TO { float4 pos : SV_Position; float4 c : COLOR; };
CP vs_cp(uint id : SV_VertexID) // quad patch: 4 corners; triangle patches: the same square as two patches
{
    static const float2 q[10] = { float2(0, 0), float2(1, 0), float2(0, 1), float2(1, 1),
                                  float2(0, 0), float2(1, 0), float2(0, 1), float2(0, 1), float2(1, 0), float2(1, 1) };
    CP o;
    o.p = q[id + u[0].x];
    return o;
}
struct QF { float e[4] : SV_TessFactor; float i[2] : SV_InsideTessFactor; float3 extra : EXTRA; };
struct TF { float e[3] : SV_TessFactor; float i : SV_InsideTessFactor; float3 extra : EXTRA; };
QF hc_quad(InputPatch<CP, 4> p, uint id : SV_PrimitiveID)
{
    QF o;
    o.e[0] = o.e[1] = o.e[2] = o.e[3] = f[1].x;
    o.i[0] = o.i[1] = f[1].x;
    o.extra = float3(p[3].p, id + 5);
    return o;
}
TF hc_tri(InputPatch<CP, 3> p, uint id : SV_PrimitiveID)
{
    TF o;
    o.e[0] = o.e[1] = o.e[2] = f[1].x;
    o.i = f[1].x;
    o.extra = float3(p[0].p, id + 5);
    return o;
}
[domain("quad")][partitioning("integer")][outputtopology("triangle_cw")][outputcontrolpoints(4)][patchconstantfunc("hc_quad")]
CP hs_quad(InputPatch<CP, 4> p, uint i : SV_OutputControlPointID) { return p[i]; }
[domain("tri")][partitioning("fractional_odd")][outputtopology("triangle_cw")][outputcontrolpoints(3)][patchconstantfunc("hc_tri")]
CP hs_tri(InputPatch<CP, 3> p, uint i : SV_OutputControlPointID) { return p[i]; }
[domain("tri")][partitioning("fractional_even")][outputtopology("triangle_cw")][outputcontrolpoints(3)][patchconstantfunc("hc_tri")]
CP hs_even(InputPatch<CP, 3> p, uint i : SV_OutputControlPointID) { return p[i]; }
TO square(float2 p, float3 extra)
{
    TO o;
    o.pos = float4(p.x * 2 - 1, 1 - p.y * 2, 0, 1);
    o.c = float4(1.0 / 255, p.x * p.x, p.y, extra.z); // x * x is linear only between two generated vertices
    return o;
}
[domain("quad")] TO ds_quad(QF c, float2 l : SV_DomainLocation, const OutputPatch<CP, 4> p)
{
    return square(lerp(lerp(p[0].p, p[1].p, l.x), lerp(p[2].p, p[3].p, l.x), l.y), c.extra);
}
[domain("tri")] TO ds_tri(TF c, float3 l : SV_DomainLocation, const OutputPatch<CP, 3> p)
{
    return square(p[0].p * l.x + p[1].p * l.y + p[2].p * l.z, c.extra);
}
float4 ps_tess(TO i) : SV_Target { return i.c; }
float4 ps_count(TO i) : SV_Target { return 1.0 / 255; }

// ================================================================ compute shaders and buffers
RWStructuredBuffer<uint> cs_out : register(u0);
#ifdef STAGE_cs // the build script defines the stage; the compiler checks every function of the file
RWStructuredBuffer<uint> shared_a : register(u5); // dxpatch.py makes it groupshared uint shared_a[64]
groupshared uint shared_sum;
[numthreads(8, 4, 2)] void cs_shared(uint3 g : SV_GroupID, uint3 l : SV_GroupThreadID, uint i : SV_GroupIndex, uint3 d : SV_DispatchThreadID)
{
    shared_a[i] = g.x * 1000 + l.x + l.y * 8 + l.z * 32;
    if (i == 0) shared_sum = 0;
    GroupMemoryBarrierWithGroupSync();
    InterlockedAdd(shared_sum, i);
    GroupMemoryBarrierWithGroupSync();
    cs_out[g.x * 65 + i] = shared_a[63 - i] + d.y * 100000;
    if (i == 0) cs_out[g.x * 65 + 64] = shared_sum;
}
#endif
struct Item { uint a; float b; uint2 c; };
StructuredBuffer<Item> items : register(t0);
RWStructuredBuffer<Item> items_out : register(u0);
[numthreads(16, 1, 1)] void cs_struct(uint3 d : SV_DispatchThreadID)
{
    items_out[d.x].a = items[15 - d.x].a + 1;
    items_out[d.x].b = items[15 - d.x].b * 2;
    items_out[d.x].c = items[15 - d.x].c.yx;
}
ByteAddressBuffer raw_in : register(t0);
RWByteAddressBuffer raw_out : register(u0);
RWBuffer<uint> raw5 : register(u5); // dxpatch.py makes it a raw buffer; the index is then a byte address
[numthreads(16, 1, 1)] void cs_raw(uint3 d : SV_DispatchThreadID)
{
    uint4 a = raw_in.Load4(d.x * 16);
    raw_out.Store4(d.x * 16, a.wzyx);
    raw_out.Store(256 + d.x * 4, raw_in.Load(d.x * 16 + 4) + raw_in.Load2(8).y);
    InterlockedAdd(raw5[0], d.x);
    InterlockedMax(raw5[4], d.x * 7);
    InterlockedOr(raw5[8], 1u << d.x);
}
RWBuffer<uint> typed : register(u0);
RWTexture2D<float4> typed_tex : register(u1);
RWTexture2D<uint> typed_uint : register(u2);
RWTexture3D<float> typed_3d : register(u3);
RWTexture2DArray<float4> typed_array : register(u4);
RWBuffer<int> typed_int : register(u5);
[numthreads(8, 8, 1)] void cs_typed(uint3 d : SV_DispatchThreadID, uint i : SV_GroupIndex)
{
    uint o;
    InterlockedAdd(typed[0], i);
    InterlockedAnd(typed[1], ~(1u << (i & 15)));
    InterlockedOr(typed[2], 1u << (i & 15));
    InterlockedXor(typed[3], i * i);
    InterlockedMin(typed[4], i + 9);
    InterlockedMax(typed[5], i + 9);
    InterlockedCompareExchange(typed[6 + i], i, 1000 + i, o);
    InterlockedExchange(typed[70 + i], o * 2, o);
    InterlockedMin(typed_int[0], int(i) - 60);
    InterlockedMax(typed_int[1], int(i) - 100);
    typed_tex[d.xy] = float4(d.x * 17, d.y * 17, 51, 255) / 255.0;
    typed_uint[d.xy] = typed_uint[d.xy] * 3 + 1;
    typed_3d[uint3(d.xy, i & 3)] = float(d.y * 8 + d.x); // not float(i): vkd3d-compiler would store the bits of the integer
    typed_array[uint3(d.xy, 1)] = float4(d.y * 17, 0, d.x * 17, 255) / 255.0;
}
RWStructuredBuffer<uint2> list : register(u0);
RWStructuredBuffer<uint> list_out : register(u1);
[numthreads(64, 1, 1)] void cs_append(uint3 d : SV_DispatchThreadID)
{
    uint n;
    if (d.x % 3 == 0) {
        MARK(n, 0, 3, 0);
        list[n] = uint2(d.x, d.x * d.x);
    }
}
[numthreads(1, 1, 1)] void cs_consume(uint3 d : SV_DispatchThreadID)
{
    uint n;
    MARK(n, 0, 4, 0);
    list_out[d.x * 2] = list[n].x;
    list_out[d.x * 2 + 1] = list[n].y;
}
RWTexture2D<uint> hits : register(u1);
[earlydepthstencil] float4 ps_hits(VO i) : SV_Target
{
    InterlockedAdd(hits[uint2(i.pos.xy)], u[0].x);
    return f[0];
}
RWBuffer<uint> args : register(u0);
[numthreads(1, 1, 1)] void cs_args(uint3 d : SV_DispatchThreadID)
{
    for (uint k = 0; k < 4; k++) {
        args[k] = u[0][k];
        args[4 + k] = u[1][k];
        args[8 + k] = u[2][k];
        args[12 + k] = u[3][k];
    }
}
float4 vs_column(uint id : SV_VertexID, uint n : SV_InstanceID, uint col : COL) : SV_Position // a quad over pixel column col of 8
{
    uint k = id < 3 ? id : 6 - id; // 0 1 2 3 2 1
    return float4(float(col + (k & 1)) / 4 - 1, 1 - float(k >> 1) * 2, 0, 1);
}
RWStructuredBuffer<uint> group_count : register(u0);
[numthreads(2, 1, 1)] void cs_count(uint3 d : SV_DispatchThreadID) { group_count[d.x + d.y * 6] = d.x + 100 * d.y + 1; }

// ================================================================ textures
Texture2DArray<float4> tex_array : register(t0);
TextureCubeArray<float4> cubes : register(t0);
Texture1D<float4> tex_1d : register(t0);
Texture3D<float4> tex_3d : register(t1);
Texture2D<float4> tex : register(t0);
Texture2D<uint4> tex_uint : register(t0);
Texture2D<int4> tex_int : register(t0);
Texture2D<float> tex_depth : register(t0);
Texture2D<float> tex_cmp : register(t1);
Texture2D<uint2> tex_stencil : register(t1);
Texture2DMS<float4> tex_ms : register(t0);
float4 ps_array(VO i) : SV_Target { return tex_array.Sample(s0, float3(0.5, 0.5, i.pos.x - 0.5 + 0.3)); } // the layer is rounded to the nearest one
float4 ps_cubes(VO i) : SV_Target
{
    static const float3 dir[6] = { float3(1, 0, 0), float3(-1, 0, 0), float3(0, 1, 0), float3(0, -1, 0), float3(0, 0, 1), float3(0, 0, -1) };
    uint x = uint(i.pos.x);
    return cubes.Sample(s0, float4(dir[x % 6] + float3(0.01, 0.02, 0.03), x / 6));
}
float4 ps_1d3d(VO i) : SV_Target // left half: 1D, right half: 3D, linear
{
    float x = (i.pos.x < 4 ? i.uv.x * 2 : i.uv.x * 2 - 1) + 0.125; // half way between two texels
    return i.pos.x < 4 ? tex_1d.SampleLevel(s0, x, 0) : tex_3d.SampleLevel(s0, float3(x, 0.5, x), 0);
}
float4 ps_load(VO i) : SV_Target { return tex.Load(int3(i.pos.xy, 0)); }
uint4 ps_load_uint(VO i) : SV_Target { return tex_uint.Load(int3(i.pos.xy, 0)); }
int4 ps_load_int(VO i) : SV_Target { return tex_int.Load(int3(i.pos.xy, 0)); }
float4 ps_depth(VO i) : SV_Target { return float4(tex_depth.Load(int3(i.pos.xy, 0)), tex_stencil.Load(int3(i.pos.xy, 0)).y, 0, 1); }
float4 ps_shadow(VO i) : SV_Target { return tex_depth.SampleCmpLevelZero(sc, i.uv, f[0].x); }
float4 ps_at(VO i) : SV_Target // pixel n samples at f[n] with an explicit level
{
    float4 p = f[uint(i.pos.x)];
    return tex.SampleLevel(s0, p.xy, p.z);
}
float4 ps_grad(VO i) : SV_Target { return tex.SampleGrad(s0, i.uv, f[0].xy, f[0].zw); }
float4 ps_bias(VO i) : SV_Target { return tex.SampleBias(s0, i.uv, f[0].x); }
float4 ps_gather(VO i) : SV_Target
{
    uint x = uint(i.pos.x);
    if (x == 0) return tex.Gather(s0, float2(0.5, 0.5));
    if (x == 1) return tex.GatherGreen(s0, float2(0.5, 0.5));
    if (x == 2) return tex.Gather(s0, float2(0.5, 0.5), int2(-1, 1));
    return tex_cmp.GatherCmp(sc, float2(0.5, 0.5), f[0].x);
}
float4 ps_last(VO i) : SV_Target { return tex.Load(int3(u[0].xy, 0)); }
float4 ps_last_3d(VO i) : SV_Target { return tex_3d.Load(int4(u[0].xyz, 0)); }
float4 ps_last_1d(VO i) : SV_Target { return tex_1d.Load(int2(u[0].x, 0)); }

// ================================================================ multisampling and coverage
float4 ps_sample(VO i, uint s : SV_SampleIndex) : SV_Target { return float4(s, i.pos.xy, 1); }
float4 ps_read_sample(VO i) : SV_Target { return tex_ms.Load(int2(i.pos.xy), u[0].x); }
float4 ps_coverage() : SV_Target { uint c; MARK(c, 0, 5, 0); return float4(c, 0, 0, 1); }
RWTexture2D<uint> coverage_bits : register(u1);
void ps_coverage_uav(VO i) { uint c; MARK(c, 0, 5, 0); InterlockedAdd(coverage_bits[uint2(i.pos.xy)], countbits(c)); }
struct Masked { float4 c : SV_Target; uint mask : SV_Coverage; };
Masked ps_mask() { Masked o; o.c = f[0]; o.mask = u[0].x; return o; }
struct EvalIn { float4 pos : SV_Position; float4 uv : TEXCOORD0; };
EvalIn vs_eval(uint id : SV_VertexID)
{
    EvalIn o;
    float2 t = float2(id == 1 ? 2.0 : 0.0, id == 2 ? 2.0 : 0.0);
    o.pos = float4(t.x * 2 - 1, 1 - t.y * 2, 0, 1);
    o.uv = t.xyxy;
    return o;
}
float4 ps_eval(EvalIn i) : SV_Target // the x coordinate at the centre and at two samples
{
    uint a, b;
    MARK(a, asuint(i.uv.x), 2, 0);
    MARK(b, asuint(i.uv.x), 2, 3);
    return float4(i.uv.x, asfloat(a), asfloat(b), 1);
}

float4 ps_load_slice(VO i) : SV_Target { return tex_array.Load(int4(i.pos.xy, 0, 0)); }

// ================================================================ first draw with a new pixel shader: used only by c_new_shader
struct Pass { float4 pos : SV_Position; float4 a : AA; nointerpolation uint4 b : BB; float4 c : CC; };
Pass vs_new(uint id : SV_VertexID) { Pass o; o.pos = float4(id == 1 ? 3 : -1, id == 2 ? -3 : 1, 0, 1); o.a = f[0]; o.b = u[0]; o.c = f[1]; return o; }
float4 ps_new_linear(Pass i) : SV_Target { return i.a.wzyx; }
float4 ps_new_flat(Pass i) : SV_Target { return float4(i.b) * 0.5; }
float4 ps_new_last(Pass i) : SV_Target { return i.c.yxwz; }
Buffer<float4> new_buf : register(t0);
struct Four4 { float4 v; };
StructuredBuffer<Four4> new_items : register(t0);
float4 ps_new_load(Pass i) : SV_Target { return tex.Load(int3(i.pos.xy, 0)).wzyx; }
float4 ps_new_ms(Pass i) : SV_Target { return tex_ms.Load(int2(i.pos.xy), 3).wzyx; }
float4 ps_new_typed(Pass i) : SV_Target { return new_buf.Load(int(i.pos.x) + 4 * int(i.pos.y)).wzyx; }
float4 ps_new_struct(Pass i) : SV_Target { return new_items[int(i.pos.x) + 4 * int(i.pos.y)].v.wzyx; }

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
DepthO ps_dge(VO i) { DepthO o; o.c = f[0]; o.d = i.pos.z + (i.pos.x < 4 ? 0.0 : 0.5); return o; }

// ================================================================ dynamic linking: dxpatch.py writes the code
float4 ps_iface() : SV_Target { return 1; }

// ================================================================ feature level 11_1
cbuffer Q : register(b1) { uint4 q[4]; };
uint4 ps_cb() : SV_Target { return uint4(q[0].x, q[1].x, q[2].x, q[3].x); }
RWBuffer<uint> stage_uav : register(u1);
float4 vs_stage(uint id : SV_VertexID) : SV_Position
{
    InterlockedAdd(stage_uav[0], 1);
    stage_uav[8 + id] = id + 50;
    return float4(id == 1 ? 3.0 : -1.0, id == 2 ? -3.0 : 1.0, 0, 1);
}
struct Pos { float4 pos : SV_Position; };
struct Tess3 { float e[3] : SV_TessFactor; float i : SV_InsideTessFactor; };
Tess3 hc_stage(InputPatch<Pos, 3> p) { Tess3 o; o.e[0] = o.e[1] = o.e[2] = o.i = 1; return o; }
[domain("tri")][partitioning("integer")][outputtopology("triangle_cw")][outputcontrolpoints(3)][patchconstantfunc("hc_stage")]
Pos hs_stage(InputPatch<Pos, 3> p, uint i : SV_OutputControlPointID) { InterlockedOr(stage_uav[1], 1u << i); return p[i]; }
[domain("tri")] Pos ds_stage(Tess3 c, float3 l : SV_DomainLocation, const OutputPatch<Pos, 3> p)
{
    Pos o;
    InterlockedAdd(stage_uav[2], 1);
    o.pos = p[0].pos * l.x + p[1].pos * l.y + p[2].pos * l.z;
    return o;
}
[maxvertexcount(3)] void gs_stage(triangle Pos p[3], inout TriangleStream<Pos> s)
{
    InterlockedAdd(stage_uav[3], 1);
    for (uint k = 0; k < 3; k++) s.Append(p[k]);
}
float4 ps_stage(Pos i) : SV_Target { InterlockedAdd(stage_uav[4], 1); return 1; }
RWBuffer<uint> slot63 : register(u63);
[numthreads(1, 1, 1)] void cs_slot63() { slot63[0] = 6300; }
StructuredBuffer<uint> sad_in : register(t0); // 7 words per case: reference, source (2), accumulator (4)
[numthreads(8, 1, 1)] void cs_sad(uint3 d : SV_DispatchThreadID)
{
    uint b = d.x * 7, ref = sad_in[b], lo = sad_in[b + 1], hi = sad_in[b + 2];
    for (uint k = 0; k < 4; k++) {
        uint r, src = k ? lo >> 8 * k | hi << 32 - 8 * k : lo;
        InterlockedCompareExchange(mark2[ref], src, sad_in[b + 3 + k], r);
        cs_out[d.x * 4 + k] = r;
    }
}

// ================================================================ scene
struct SceneV { float4 pos : SV_Position; float3 w : WORLD; float3 n : NORMAL; float2 uv : TEXCOORD0; float4 c : COLOR; };
// f[0]: camera position, w = time; f[1]: direction to the light; f[2]: colour
SceneV scene_v(float3 p, float3 n, float2 uv, float4 c)
{
    SceneV o;
    o.pos = mul(vp, float4(p, 1));
    o.w = p;
    o.n = n;
    o.uv = uv;
    o.c = c;
    return o;
}
SceneV vs_mesh(float3 p : POSITION, float3 n : NORMAL, float2 uv : TEXCOORD0)
{
    return scene_v(mul(world, float4(p, 1)).xyz, mul((float3x3)world, n), uv, f[2]);
}
float4 vs_mesh_shadow(float3 p : POSITION) : SV_Position { return mul(light, mul(world, float4(p, 1))); }
SceneV vs_floor(uint id : SV_VertexID)
{
    float2 p = float2(id & 1, id >> 1) * 24 - 12;
    return scene_v(float3(p.x, 0, p.y), float3(0, 1, 0), p * 0.5, 1);
}
Texture2D<float4> tiles : register(t0);
Texture2D<float> shadow_map : register(t1);
float4 ps_scene(SceneV i) : SV_Target
{
    float3 n = normalize(i.n), v = normalize(f[0].xyz - i.w), l = f[1].xyz;
    float4 s = mul(light, float4(i.w, 1));
    float lit = shadow_map.SampleCmpLevelZero(sc, float2(s.x * 0.5 + 0.5, 0.5 - s.y * 0.5), s.z - 0.004);
    float3 c = tiles.Sample(s0, i.uv).rgb * i.c.rgb;
    float d = saturate(dot(n, l)) * lit, sp = pow(saturate(dot(n, normalize(l + v))), 48) * lit;
    float fog = saturate(length(f[0].xyz - i.w) / 22 - 0.25);
    return float4(lerp(c * (0.22 + 0.85 * d) + sp * 0.6, float3(0.05, 0.08, 0.14), fog * fog), 1);
}
// a cube of 6 patches, tessellated into a sphere with waves
struct Face { float3 p : POS; };
Face vs_face(uint id : SV_VertexID)
{
    uint q = id >> 2;
    float2 c = float2(id & 1, (id >> 1) & 1) * 2 - 1;
    Face o;
    float s = (q & 1) ? -1.0 : 1.0;
    c.x *= s;
    o.p = q < 2 ? float3(s, c.y, -c.x) : q < 4 ? float3(c.x, s, -c.y) : float3(c.x, c.y, s);
    return o;
}
QF hc_face(InputPatch<Face, 4> p)
{
    QF o;
    o.e[0] = o.e[1] = o.e[2] = o.e[3] = o.i[0] = o.i[1] = 9 + 7 * sin(f[0].w * 0.7);
    o.extra = 0;
    return o;
}
[domain("quad")][partitioning("fractional_odd")][outputtopology("triangle_cw")][outputcontrolpoints(4)][patchconstantfunc("hc_face")]
Face hs_face(InputPatch<Face, 4> p, uint i : SV_OutputControlPointID) { return p[i]; }
[domain("quad")] SceneV ds_face(QF c, float2 l : SV_DomainLocation, const OutputPatch<Face, 4> p)
{
    float3 n = normalize(lerp(lerp(p[0].p, p[1].p, l.x), lerp(p[2].p, p[3].p, l.x), l.y));
    float h = 1 + 0.06 * sin(n.x * 9 + f[0].w * 2) * sin(n.y * 9) * sin(n.z * 9);
    return scene_v(mul(world, float4(n * h, 1)).xyz, mul((float3x3)world, n), l * 2, float4(0.6, 0.9, 1.2, 1));
}
// particles: moved by a compute shader, drawn with an indirect draw
struct Particle { float3 p; float age; float3 v; uint seed; };
RWStructuredBuffer<Particle> particles : register(u0);
StructuredBuffer<Particle> particles_in : register(t2);
uint next(uint x) { return x * 1664525u + 1013904223u; }
[numthreads(64, 1, 1)] void cs_particles(uint3 d : SV_DispatchThreadID)
{
    Particle p = particles[d.x];
    float dt = f[3].x;
    p.age -= dt;
    p.v.y -= 2.5 * dt;
    p.p += p.v * dt;
    if (p.p.y < 0.03) { p.p.y = 0.03; p.v *= float3(0.7, -0.55, 0.7); }
    if (p.age <= 0) {
        uint s = next(p.seed ^ d.x * 747796405u);
        float a = float(s >> 16) / 65536 * 6.2831853;
        s = next(s);
        float r = float(s >> 16) / 65536;
        s = next(s);
        p.p = float3(0, 0.2, 0);
        p.v = float3(cos(a) * (0.6 + r), 3.2 + r, sin(a) * (0.6 + r));
        p.age = 1 + 3 * float(s >> 16) / 65536;
        p.seed = s;
    }
    particles[d.x].p = p.p;
    particles[d.x].age = p.age;
    particles[d.x].v = p.v;
    particles[d.x].seed = p.seed;
}
ColorV vs_particle(uint id : SV_VertexID, uint n : SV_InstanceID)
{
    Particle p = particles_in[n];
    ColorV o;
    uint k = id < 3 ? id : 6 - id;
    o.pos = mul(vp, float4(p.p, 1));
    o.pos.xy += (float2(k & 1, k >> 1) - 0.5) * float2(0.045, 0.08);
    o.c = float4(1.0, 0.35 + 0.4 * saturate(p.v.y * 0.3), 0.12, 1) * saturate(p.age);
    return o;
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
