// Shaders of fl12-3d.c, scene 12_2. Shader model 6.0 and 6.5, compiled with dxc. PanVK project code, MIT.
// Pixel shaders are built per feature set: RT = inline ray tracing, FB = sampler feedback.
cbuffer Root : register(b0) { uint4 rc[4]; };
cbuffer Frame : register(b1)
{
    row_major float4x4 vp;
    float4 cam;        // xyz, w = time in seconds
    float4 rx, ry, rz; // camera axes; rx.w, ry.w = tangent of the half angle
    float4 sun;
    float4 res;        // width, height
};
SamplerState linear_clamp : register(s0);

#define US 64          // surface grid: quads around, quads across; the meshlets are 8x8 quads
#define VS 24
#define VERTS ((US + 1) * (VS + 1))
#define MESHLETS (US / 8 * VS / 8)
#define FLOOR 14.0     // half size of the floor in metres
struct Vert { float3 p, n; };
struct Obj { float4 m[3]; float4 col; uint shape, pad0, pad1, pad2; };
StructuredBuffer<Vert> verts : register(t8);
StructuredBuffer<Obj> objs : register(t9);
Texture2D<float4> floor_tex : register(t0);
Texture2D<uint> rate_tex : register(t3);
Texture2D<uint> minmip_tex : register(t4);
Texture2D<float4> color_tex : register(t5);
RWTexture2D<uint> rate_out : register(u0);
RWStructuredBuffer<uint> stats : register(u5); // meshlets drawn, rays; self-checks
RWTexture2D<float4> mip_out : register(u8);

float3 xf(Obj o, float3 p) { return float3(dot(o.m[0], float4(p, 1)), dot(o.m[1], float4(p, 1)), dot(o.m[2], float4(p, 1))); }
float3 xn(Obj o, float3 n) { return normalize(float3(dot(o.m[0].xyz, n), dot(o.m[1].xyz, n), dot(o.m[2].xyz, n))); }
uint grid_vertex(uint shape, uint u, uint v) { return shape * VERTS + v * (US + 1) + u; }

struct ObjOut { float4 pos : SV_Position; float3 w : W; float3 n : N; nointerpolation uint id : ID; }; // id: object | meshlet << 8
ObjOut vertex_out(uint obj, uint u, uint v, uint meshlet)
{
    Obj o = objs[obj];
    Vert a = verts[grid_vertex(o.shape, u, v)];
    ObjOut r;
    r.w = xf(o, a.p);
    r.n = xn(o, a.n);
    r.pos = mul(vp, float4(r.w, 1));
    r.id = obj | meshlet << 8;
    return r;
}

// ---- objects without mesh shaders
ObjOut vs_obj(uint id : SV_VertexID, uint inst : SV_InstanceID)
{
    uint q = id / 6, k = id % 6, u = q % US, v = q / US;
    return vertex_out(inst, u + (k == 1 || k == 4 || k == 5), v + (k == 2 || k == 3 || k == 5), u / 8 + v / 8 * (US / 8));
}

// ---- objects as meshlets: the amplification shader drops the meshlets outside the view
struct Payload { uint obj; uint ids[MESHLETS]; };
groupshared Payload pl;
[numthreads(1, 1, 1)]
void as_obj(uint g : SV_GroupID)
{
    uint n = 0, old;
    Obj o = objs[g];
    pl.obj = g;
    for (uint m = 0; m < MESHLETS; m++) {
        uint u = m % (US / 8) * 8, v = m / (US / 8) * 8;
        float3 c = xf(o, verts[grid_vertex(o.shape, u + 4, v + 4)].p);
        float r = 0;
        for (uint k = 0; k < 9; k++) r = max(r, distance(c, xf(o, verts[grid_vertex(o.shape, u + k % 3 * 4, v + k / 3 * 4)].p)));
        float3 d = c - cam.xyz;
        r *= 1.2;
        float z = dot(d, rz.xyz), x = abs(dot(d, rx.xyz)) / rx.w, y = abs(dot(d, ry.xyz)) / ry.w;
        if (z > -r && x <= z * rx.w + r * sqrt(1 + rx.w * rx.w) && y <= z * ry.w + r * sqrt(1 + ry.w * ry.w)) pl.ids[n++] = m;
    }
    InterlockedAdd(stats[0], n, old);
    DispatchMesh(n, 1, 1, pl);
}
[outputtopology("triangle")]
[numthreads(81, 1, 1)]
void ms_obj(uint i : SV_GroupIndex, uint g : SV_GroupID, in payload Payload p, out vertices ObjOut v[81], out indices uint3 t[128])
{
    uint m = p.ids[g], u = m % (US / 8) * 8, w = m / (US / 8) * 8;
    SetMeshOutputCounts(81, 128);
    v[i] = vertex_out(p.obj, u + i % 9, w + i / 9, m);
    if (i < 64) {
        uint a = i / 8 * 9 + i % 8;
        t[i * 2] = uint3(a, a + 1, a + 9);
        t[i * 2 + 1] = uint3(a + 9, a + 1, a + 10);
    }
}

// ---- lighting
float3 sky(float3 d)
{
    float s = saturate(dot(d, sun.xyz)), h = saturate(d.y);
    float3 c = lerp(float3(0.95, 0.55, 0.34), float3(0.10, 0.22, 0.42), pow(h, 0.45));
    c = lerp(c, float3(0.30, 0.20, 0.22), saturate(-d.y * 3));
    return c + float3(1.0, 0.7, 0.4) * (pow(s, 8) * 0.35 + pow(s, 700) * 8);
}
#if RT
RaytracingAccelerationStructure tlas : register(t10);
bool shadowed(float3 p)
{
    RayDesc r = { p, 0.01, sun.xyz, 60.0 };
    RayQuery<RAY_FLAG_ACCEPT_FIRST_HIT_AND_END_SEARCH | RAY_FLAG_FORCE_OPAQUE> q;
    q.TraceRayInline(tlas, RAY_FLAG_NONE, 0xff, r);
    q.Proceed();
    return q.CommittedStatus() == COMMITTED_TRIANGLE_HIT;
}
#else
bool shadowed(float3 p) { return false; }
#endif
float3 lit(float3 albedo, float3 n, float3 v, float sh, float3 refl, float spec)
{
    float f = spec + (1 - spec) * pow(1 - saturate(dot(-v, n)), 5);
    float3 c = albedo * (float3(2.0, 1.55, 1.1) * saturate(dot(n, sun.xyz)) * sh + float3(0.28, 0.30, 0.38) * (0.6 + 0.4 * n.y));
    return lerp(c, refl, f);
}
float3 floor_color(float2 w) { return floor_tex.SampleLevel(linear_clamp, w / (2 * FLOOR) + 0.5, 2).rgb; }
// What a ray sees: an object, the floor or the sky. Second-hit lighting has no further rays.
float3 seen(float3 p, float3 d)
{
#if RT
    RayDesc r = { p, 0.01, d, 60.0 };
    RayQuery<RAY_FLAG_FORCE_OPAQUE> q;
    q.TraceRayInline(tlas, RAY_FLAG_NONE, 0xff, r);
    q.Proceed();
    if (q.CommittedStatus() == COMMITTED_TRIANGLE_HIT) {
        Obj o = objs[q.CommittedInstanceID()];
        uint t = q.CommittedPrimitiveIndex(), u = t / 2 % US, v = t / 2 / US;
        float2 b = q.CommittedTriangleBarycentrics();
        uint a0 = grid_vertex(o.shape, u + (t & 1), v), a1 = grid_vertex(o.shape, u + 1, v + (t & 1)), a2 = grid_vertex(o.shape, u, v + 1);
        if (t & 1) { a0 = grid_vertex(o.shape, u, v + 1); a1 = grid_vertex(o.shape, u + 1, v); a2 = grid_vertex(o.shape, u + 1, v + 1); }
        float3 n = xn(o, verts[a0].n * (1 - b.x - b.y) + verts[a1].n * b.x + verts[a2].n * b.y);
        return lit(o.col.rgb, n, d, 1, sky(reflect(d, n)), o.col.a);
    }
#endif
    if (d.y < -0.001) {
        float3 w = p - d * (p.y / d.y);
        float e = length(w.xz);
        if (e < FLOOR) return lerp(floor_color(w.xz) * 1.1, sky(d), smoothstep(FLOOR * 0.75, FLOOR, e));
    }
    return sky(d);
}
void count_rays(uint n)
{
#if RT
    uint old;
    InterlockedAdd(stats[1], n, old);
#endif
}

[earlydepthstencil]
float4 ps_obj(ObjOut i) : SV_Target
{
    Obj o = objs[i.id & 255];
    float3 v = normalize(i.w - cam.xyz), n = normalize(i.n);
    if (dot(n, v) > 0) n = -n;
    float3 p = i.w + n * 0.02;
    bool face = dot(n, sun.xyz) > 0;
    count_rays(face ? 2 : 1);
    float sh = face && !shadowed(p) ? 1 : 0;
    float tint = 0.86 + 0.14 * (((i.id >> 8) * 7) % 5) / 4.0; // meshlets differ a little
    return float4(lit(o.col.rgb * tint, n, v, sh, seen(p, reflect(v, n)), o.col.a), 1);
}

#if FB
FeedbackTexture2D<SAMPLER_FEEDBACK_MIN_MIP> feedback : register(u8);
#endif
struct FloorOut { float4 pos : SV_Position; float3 w : W; };
FloorOut vs_floor(uint id : SV_VertexID)
{
    FloorOut o;
    o.w = float3(id == 1 || id == 4 || id == 5 ? FLOOR : -FLOOR, 0, id == 2 || id == 3 || id == 5 ? FLOOR : -FLOOR);
    o.pos = mul(vp, float4(o.w, 1));
    return o;
}
[earlydepthstencil]
float4 ps_floor(FloorOut i) : SV_Target
{
    float3 v = normalize(i.w - cam.xyz), n = float3(0, 1, 0);
    float2 uv = i.w.xz / (2 * FLOOR) + 0.5;
    float3 c = floor_tex.Sample(linear_clamp, uv).rgb;
#if FB
    feedback.WriteSamplerFeedback(floor_tex, linear_clamp, uv);
#endif
    float3 p = i.w + n * 0.002;
    count_rays(2);
    c = lit(c, n, v, shadowed(p) ? 0 : 1, seen(p, reflect(v, n)), 0.14);
    return float4(lerp(c, sky(v * float3(1, 0, 1) + float3(0, 0.01, 0)), smoothstep(FLOOR * 0.6, FLOOR, length(i.w.xz))), 1);
}

struct FsOut { float4 pos : SV_Position; float2 ndc : NDC; };
FsOut vs_full(uint id : SV_VertexID)
{
    FsOut o;
    o.ndc = float2(id == 1 ? 3.0 : -1.0, id == 2 ? 3.0 : -1.0);
    o.pos = float4(o.ndc, 0, 1);
    return o;
}
float4 ps_sky(FsOut i) : SV_Target
{
    float3 d = normalize(rz.xyz + i.ndc.x * rx.xyz + i.ndc.y * ry.xyz);
    return float4(sky(float3(d.x, max(d.y, 0.01), d.z)), 1);
}

// ---- floor texture, one mip per dispatch: rc[0].x = mip size
float rnd(int2 p)
{
    uint x = uint(p.x) * 73856093u ^ uint(p.y) * 19349663u;
    x = (x ^ (x >> 16)) * 0x45d9f3b;
    x = (x ^ (x >> 16)) * 0x45d9f3b;
    return float((x ^ (x >> 16)) & 0xffff) / 65535.0;
}
float3 mosaic(float2 uv)
{
    float2 w = (uv - 0.5) * 2 * FLOOR;
    float r = length(w), a = atan2(w.y, w.x), ring = floor(r / 0.7), n = max(floor(ring * 6.2831853), 1);
    float s = (a / 6.2831853 + 0.5) * n + ring * 0.37, e = min(abs(frac(s) - 0.5) * 2 * 0.7, 0.7) ;
    float line_ = max(smoothstep(0.62, 0.68, e), smoothstep(0.90, 0.96, abs(frac(r / 0.7) - 0.5) * 2));
    float k = rnd(int2(int(floor(s)), int(ring)));
    float3 c = fmod(ring, 4) == 3 ? lerp(float3(0.10, 0.22, 0.30), float3(0.16, 0.36, 0.42), k) : lerp(float3(0.52, 0.42, 0.32), float3(0.74, 0.64, 0.50), k);
    c *= 0.9 + 0.2 * rnd(int2(floor(w * 40)));
    return lerp(c, float3(0.09, 0.08, 0.08), line_);
}
[numthreads(8, 8, 1)]
void cs_floor(uint3 id : SV_DispatchThreadID)
{
    float3 c = 0;
    if (any(id.xy >= rc[0].x)) return;
    for (uint k = 0; k < 16; k++) c += mosaic((float2(id.xy) + (float2(k % 4, k / 4) + 0.5) / 4) / float(rc[0].x));
    mip_out[id.xy] = float4(c / 16, 1);
}

// ---- shading rate image from the last frame: coarse along the axes with little contrast. rc[0].x = tile size
[numthreads(8, 8, 1)]
void cs_rate(uint3 id : SV_DispatchThreadID)
{
    uint ts = rc[0].x;
    int2 m = int2(res.xy) - 1;
    float2 g = 0;
    for (uint k = 0; k < 16; k++) {
        int2 p = int2(id.xy * ts + (uint2(k % 4, k / 4) * 2 + 1) * ts / 8);
        float3 a = sqrt(color_tex[min(p, m)].rgb);
        g = max(g, float2(dot(abs(a - sqrt(color_tex[min(p + int2(2, 0), m)].rgb)), 0.33), dot(abs(a - sqrt(color_tex[min(p + int2(0, 2), m)].rgb)), 0.33)));
    }
    rate_out[id.xy] = (g.x < 0.025 ? 4 : 0) | (g.y < 0.025 ? 1 : 0); // D3D12_SHADING_RATE: 2X1 = 4, 1X2 = 1, 2X2 = 5
}

// ---- tone mapping; bottom right: the shading rate image and the min-mip map. rc[0] = tile size, rate map on, min-mip map on
float4 ps_resolve(FsOut i) : SV_Target
{
    int2 p = int2(i.pos.xy);
    float2 q = i.ndc * 0.5;
    float3 c = color_tex[p].rgb;
    c = sqrt(saturate(1.1 * c / (1 + 0.3 * c))) * (1 - dot(q, q) * 0.4);
    int2 a = p - int2(res.xy) + int2(560, 200), b = p - int2(res.xy) + int2(200, 200);
    if (rc[0].y && all(a >= 0) && a.x < 336 && a.y < 189) {
        uint r = rate_tex[min(uint2(a * float2(res.xy) / float2(336, 189)), uint2(res.xy) - 1) / rc[0].x];
        c = r == 0 ? float3(0.85, 0.25, 0.2) : r == 5 ? float3(0.15, 0.55, 0.3) : float3(0.9, 0.75, 0.25);
    }
    if (rc[0].z && all(b >= 0) && b.x < 189 && b.y < 189) {
        uint r = minmip_tex[uint2(b.x * 32 / 189, 31 - b.y * 32 / 189)];
        c = r == 255 ? float3(0.05, 0.05, 0.08) : lerp(float3(1.0, 0.9, 0.5), float3(0.25, 0.1, 0.5), saturate(float(r) / 5));
    }
    return float4(c, 1);
}

// ================================================================ self-checks, one per feature
// Mesh: 16 amplification groups start i % 4 + 1 mesh groups of 8 rectangles each; every rectangle has its own number.
struct ChkPl { uint i; };
groupshared ChkPl cpl;
[numthreads(1, 1, 1)]
void as_chk(uint g : SV_GroupID)
{
    cpl.i = g;
    DispatchMesh(rc[0].x ? 0 : g % 4 + 1, 1, 1, cpl); // rc[0].x: control, no mesh groups
}
struct ChkV { float4 pos : SV_Position; };
struct ChkP { nointerpolation uint id : ID; };
[outputtopology("triangle")]
[numthreads(32, 1, 1)]
void ms_chk(uint i : SV_GroupIndex, uint g : SV_GroupID, in payload ChkPl p, out vertices ChkV v[32], out indices uint3 t[16], out primitives ChkP id[16])
{
    SetMeshOutputCounts(32, 16);
    float2 px = float2(p.i * 16 + 1 + (i & 1) * 14, g * 64 + i / 4 * 8 + 1 + (i >> 1 & 1) * 6); // cell 16x64, rectangle 14x6
    v[i].pos = float4(px / 128 * float2(1, -1) + float2(-1, 1), 0.5, 1);
    if (i < 16) {
        uint b = i / 2 * 4;
        t[i] = i & 1 ? uint3(b + 2, b + 1, b + 3) : uint3(b, b + 1, b + 2);
        id[i].id = 1 + p.i * 32 + g * 8 + i / 2;
    }
}
uint ps_chk(ChkP i) : SV_Target { return i.id; }

#if RT
// Rays: 128x64 parallel rays against two instances of an 8x8 field of squares at known depths.
[numthreads(8, 8, 1)]
void cs_rays(uint3 id : SV_DispatchThreadID)
{
    RayDesc r = { float3((float2(id.xy) + 0.5) / 8, -1), 0, float3(0, 0, 1), 100 };
    RayQuery<RAY_FLAG_FORCE_OPAQUE> q;
    q.TraceRayInline(tlas, RAY_FLAG_NONE, 0xff, r);
    q.Proceed();
    uint n = id.y * 128 + id.x;
    bool hit = q.CommittedStatus() == COMMITTED_TRIANGLE_HIT;
    stats[n * 2] = hit ? q.CommittedInstanceID() << 16 | q.CommittedPrimitiveIndex() / 2 | 0x80000000u : 0;
    stats[n * 2 + 1] = hit ? asuint(q.CommittedRayT()) : 0;
}
#endif

// Shading rate: every invocation writes its own number, so that a coarse pixel shows as a block of equal numbers.
[earlydepthstencil]
uint ps_ratechk(FsOut i) : SV_Target
{
    uint n;
    InterlockedAdd(stats[0], 1, n);
    return n + 1;
}

#if FB
// Feedback: writes a level from 0 to 3 for about a fifth of the 32x32 regions of 64x64 texels. rc[0].x: control, no writes.
[numthreads(8, 8, 1)]
void cs_fbchk(uint3 id : SV_DispatchThreadID)
{
    uint h = id.x * 7 + id.y * 13 + id.x * id.y;
    if (h % 5 == 0 && !rc[0].x) feedback.WriteSamplerFeedbackLevel(floor_tex, linear_clamp, (float2(id.xy) + 0.5) / 32, float(h / 5 % 4));
}
#endif
