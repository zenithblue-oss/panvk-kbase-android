// Shaders of fl12-3d.c, scenes 12_0 and 12_1 and the stats overlay. Shader model 5.0. PanVK project code, MIT.
// Every shader shares one root signature: b0 root constants, b1 frame constants, a table with t0-t7 and u0-u7,
// a one-entry table with u8, and root SRVs t8 and t9. Names that share a register are never used by the same entry.
cbuffer Root : register(b0) { uint4 rc[4]; };
cbuffer Frame : register(b1)
{
    row_major float4x4 vp;
    float4 cam;        // xyz, w = time in seconds
    float4 rx, ry, rz; // camera axes; rx and ry scaled so that the view ray is rz + ndc.x * rx + ndc.y * ry
    float4 sun;        // direction to the light
    float4 res;        // width, height
};
SamplerState linear_clamp : register(s0);
SamplerState point_clamp : register(s1);

uint hash1(uint x)
{
    x = (x ^ (x >> 16)) * 0x45d9f3b;
    x = (x ^ (x >> 16)) * 0x45d9f3b;
    return x ^ (x >> 16);
}
float rnd(uint x) { return float(hash1(x) & 0xffff) / 65535.0; }
float cell(int2 p) { return rnd(uint(p.x) * 73856093u ^ uint(p.y) * 19349663u); }
float noise(float2 p)
{
    float2 i = floor(p), f = p - i;
    int2 c = int2(i);
    f = f * f * (3 - 2 * f);
    return lerp(lerp(cell(c), cell(c + int2(1, 0)), f.x), lerp(cell(c + int2(0, 1)), cell(c + int2(1, 1)), f.x), f.y);
}

struct FsOut { float4 pos : SV_Position; float2 ndc : NDC; };
// Fullscreen triangle at the far plane (reversed z: 0).
FsOut vs_full(uint id : SV_VertexID)
{
    FsOut o;
    o.ndc = float2(id == 1 ? 3.0 : -1.0, id == 2 ? 3.0 : -1.0);
    o.pos = float4(o.ndc, 0, 1);
    return o;
}

// ---------------------------------------------------------------- stats overlay
StructuredBuffer<uint> hud : register(t9); // 5 words per box: x|y<<16, w|h<<16, 35 glyph bits (2 words), RGBA8
struct HudOut { float4 pos : SV_Position; float2 uv : UV; nointerpolation uint2 bits : BITS; nointerpolation float4 col : COL; };
HudOut vs_hud(uint id : SV_VertexID, uint inst : SV_InstanceID)
{
    HudOut o;
    uint b = inst * 5, p = hud[b], s = hud[b + 1], c = hud[b + 4];
    float2 k = float2(id == 1 || id == 4 || id == 5, id == 2 || id == 3 || id == 5);
    float2 px = float2(p & 0xffff, p >> 16) + k * float2(s & 0xffff, s >> 16);
    o.pos = float4(px / res.xy * float2(2, -2) + float2(-1, 1), 0, 1);
    o.uv = k * float2(5, 7);
    o.bits = uint2(hud[b + 2], hud[b + 3]);
    o.col = float4(c & 255, (c >> 8) & 255, (c >> 16) & 255, c >> 24) / 255.0;
    return o;
}
float4 ps_hud(HudOut i) : SV_Target
{
    uint n = min(uint(i.uv.y), 6) * 5 + min(uint(i.uv.x), 4);
    uint w = n < 32 ? i.bits.x : i.bits.y;
    if (!((w >> (n & 31)) & 1)) discard;
    return i.col;
}

// ================================================================ scene 12_0: island with a tiled ground texture
Texture2D<float4> vt : register(t0);      // the reserved texture
Texture2D<float4> vt_fb : register(t1);   // the same texture; fbpatch.py turns samples of t1 into residency feedback
StructuredBuffer<float> hgt : register(t2);   // GRID x GRID heights, 2 m apart
StructuredBuffer<float4> trees : register(t3); // xyz, scale
RWTexture2D<float4> tile_out : register(u8);  // one mip of the reserved texture
RWTexture2D<float4> scene_uav : register(u0); // R8G8B8A8_UNORM, typed load
RWTexture2D<float4> post_uav : register(u1);
RWStructuredBuffer<uint> chk : register(u2);
RWTexture2D<float4> typed_uav : register(u3); // R8G8B8A8_UNORM, typed load
#define GRID 257
#define VT_SIZE 8192.0
#define VT_WORLD 512.0

// True when every texel of the footprint is in a mapped tile. The compiler here has no tiled resource status argument,
// so this is written as a plain sample of t1; the build turns it into sample_l_s and check_access_fully_mapped.
bool vt_mapped(SamplerState s, float2 uv, float lod) { return asuint(vt_fb.SampleLevel(s, uv, lod).x) != 0; }

float hat(int2 p)
{
    p = clamp(p, 0, GRID - 1);
    return hgt[p.y * GRID + p.x];
}
float hlin(float2 w)
{
    float2 g = w * 0.5, i = floor(g), f = g - i;
    int2 c = int2(i);
    return lerp(lerp(hat(c), hat(c + int2(1, 0)), f.x), lerp(hat(c + int2(0, 1)), hat(c + int2(1, 1)), f.x), f.y);
}
float4 bsp(float f)
{
    float g = 1 - f;
    return float4(g * g * g, 3 * f * f * f - 6 * f * f + 4, -3 * f * f * f + 3 * f * f + 3 * f + 1, f * f * f) / 6;
}
float4 bsd(float f) { return float4(-(1 - f) * (1 - f), 3 * f * f - 4 * f, -3 * f * f + 2 * f + 1, f * f) * 0.5; }
// Smooth height and its slope (B-spline).
float3 hspline(float2 w)
{
    float2 g = w * 0.5, i = floor(g), f = g - i;
    int2 c = int2(i) - 1;
    float4 wx = bsp(f.x), wy = bsp(f.y), dx = bsd(f.x), dy = bsd(f.y);
    float4 r, d;
    float4 h;
    h = float4(hat(c), hat(c + int2(1, 0)), hat(c + int2(2, 0)), hat(c + int2(3, 0)));
    r.x = dot(h, wx); d.x = dot(h, dx);
    h = float4(hat(c + int2(0, 1)), hat(c + int2(1, 1)), hat(c + int2(2, 1)), hat(c + int2(3, 1)));
    r.y = dot(h, wx); d.y = dot(h, dx);
    h = float4(hat(c + int2(0, 2)), hat(c + int2(1, 2)), hat(c + int2(2, 2)), hat(c + int2(3, 2)));
    r.z = dot(h, wx); d.z = dot(h, dx);
    h = float4(hat(c + int2(0, 3)), hat(c + int2(1, 3)), hat(c + int2(2, 3)), hat(c + int2(3, 3)));
    r.w = dot(h, wx); d.w = dot(h, dx);
    return float3(dot(r, wy), dot(d, wy) * 0.5, dot(r, dy) * 0.5);
}
float fbm(float2 p, float texel)
{
    float s = 0, a = 0.5, f = 1;
    [loop] for (int i = 0; i < 6; i++) {
        if (f * texel > 0.7) break; // finer than this mip can hold
        s += a * noise(p * f);
        a *= 0.5;
        f *= 2.03;
    }
    return s;
}

// The exact alpha of every texel: 1-255, so that a mapped tile never reads as zero. Same as tile_hash() in fl12-3d.c.
uint tile_hash(uint2 p, uint mip) { return ((p.x * 73856093u ^ p.y * 19349663u ^ mip * 83492791u) * 0x9E3779B1u >> 24) | 1; }

// Fills one 128x128 tile: rc[0] = first texel x, y, mip, mip size. Sun light and terrain shadows are baked here.
[numthreads(8, 8, 1)]
void cs_tile(uint3 id : SV_DispatchThreadID)
{
    uint2 p = rc[0].xy + id.xy;
    uint mip = rc[0].z;
    if (p.x >= rc[0].w || p.y >= rc[0].w) return;
    float texel = float(1u << mip) * VT_WORLD / VT_SIZE;
    float2 w = (float2(p) + 0.5) * texel;
    float3 h = hspline(w);
    float e = max(texel, 0.12), slope = length(h.yz);
    float rough = lerp(0.35, 2.2, smoothstep(0.35, 0.9, slope));
    float n0 = fbm(w * 0.8, texel * 0.8), nx = fbm((w + float2(e, 0)) * 0.8, texel * 0.8), ny = fbm((w + float2(0, e)) * 0.8, texel * 0.8);
    float3 n = normalize(float3(-h.y - (nx - n0) / e * rough, 1, -h.z - (ny - n0) / e * rough));
    float big = fbm(w * 0.045 + 7, texel * 0.045), fine = noise(w * 5.0);
    float3 grass = lerp(float3(0.10, 0.20, 0.035), float3(0.27, 0.30, 0.07), saturate(big * 1.6 - 0.25)) * (0.75 + 0.5 * fine);
    float3 rock = lerp(float3(0.20, 0.17, 0.15), float3(0.42, 0.38, 0.34), n0) * (0.85 + 0.3 * noise(float2(w.x * 0.3, h.x * 2.0)));
    float3 sand = float3(0.66, 0.55, 0.36) * (0.9 + 0.2 * fine);
    float3 c = lerp(grass, rock, smoothstep(0.55, 0.85, slope + (n0 - 0.5) * 0.4));
    c = lerp(sand, c, smoothstep(1.2, 3.2, h.x + (big - 0.5) * 3));
    c = lerp(c, float3(0.86, 0.90, 0.95), smoothstep(38, 46, h.x + (n0 - 0.5) * 12 - slope * 7));
    c *= lerp(float3(0.35, 0.5, 0.5), float3(1, 1, 1), smoothstep(-2.5, 0.3, h.x)); // wet under water
    float lit = 1, s = 1.5;
    [loop] for (int i = 0; i < 20; i++) {
        lit = min(lit, 0.5 + 6 * (h.x + 0.4 + sun.y * s - hlin(w + sun.xz * s)) / s);
        s *= 1.24;
    }
    float3 light = float3(1.9, 1.65, 1.3) * saturate(dot(n, sun.xyz)) * saturate(lit) + float3(0.30, 0.40, 0.55) * (0.55 + 0.45 * n.y);
    tile_out[p] = float4(sqrt(saturate(c * light)), tile_hash(p, mip) / 255.0);
}

float3 sky(float3 d)
{
    float s = saturate(dot(d, sun.xyz));
    float3 c = lerp(float3(0.72, 0.80, 0.88), float3(0.16, 0.34, 0.68), pow(saturate(d.y), 0.55));
    return c + float3(1.0, 0.75, 0.45) * (pow(s, 6) * 0.22 + pow(s, 900) * 6);
}
float3 fog(float3 c, float3 rel)
{
    float d = length(rel);
    return lerp(sky(rel / d * float3(1, 0, 1) + float3(0, 0.02, 0)), c, exp(-d * 0.0016));
}
float cloud_shadow(float2 w) { return 0.62 + 0.38 * smoothstep(0.35, 0.6, noise(w * 0.012 + cam.w * 0.05)); }

struct TerOut { float4 pos : SV_Position; float3 w : W; };
TerOut vs_terrain(uint id : SV_VertexID) // rc[0].x: first grid point of the chunk
{
    TerOut o;
    uint v = rc[0].x + id;
    o.w = float3(float(v % GRID) * 2, hgt[v], float(v / GRID) * 2);
    o.pos = mul(vp, float4(o.w, 1));
    return o;
}
float4 ps_terrain(TerOut i) : SV_Target
{
    float2 uv = i.w.xz / VT_WORLD, dx = ddx(uv) * VT_SIZE, dy = ddy(uv) * VT_SIZE;
    float a = dot(dx, dx), b = dot(dy, dy);
    float lod = clamp(0.5 * log2(max(min(a, b), max(a, b) * 0.1)), 0, 13);
    [loop] for (int k = 0; k < 8; k++) {
        if (vt_mapped(linear_clamp, uv, lod)) break; // not resident: take the next coarser mip
        lod = floor(lod) + 1;
    }
    float3 c = vt.SampleLevel(linear_clamp, uv, lod).rgb;
    return float4(sqrt(saturate(fog(c * c * cloud_shadow(i.w.xz), i.w - cam.xyz))), 1);
}

struct TreeOut { float4 pos : SV_Position; float3 w : W; float3 n : N; float h : H; };
TreeOut vs_tree(uint id : SV_VertexID, uint inst : SV_InstanceID) // 3 stacked cones of 6 sides, 54 vertices
{
    TreeOut o;
    float4 t = trees[inst];
    uint cone = id / 18, side = id % 18 / 3, k = id % 3;
    float a = (float(side) + (k == 2 ? 1.0 : 0.0) + (k == 0 ? 0.5 : 0.0)) * 1.0471976 + float(inst);
    float r = k == 0 ? 0.0 : 1.0 - float(cone) * 0.26, y = 0.5 + float(cone) * 0.95 + (k == 0 ? 1.7 : 0.0);
    o.n = normalize(float3(cos(a), 0.55, sin(a)));
    o.w = t.xyz + float3(cos(a) * r, y, sin(a) * r) * t.w;
    o.h = y / 4.1;
    o.pos = mul(vp, float4(o.w, 1));
    return o;
}
float4 ps_tree(TreeOut i) : SV_Target
{
    float3 c = lerp(float3(0.025, 0.07, 0.03), float3(0.10, 0.20, 0.06), i.h);
    c *= float3(1.9, 1.65, 1.3) * saturate(dot(normalize(i.n), sun.xyz)) * cloud_shadow(i.w.xz) + float3(0.35, 0.45, 0.55);
    return float4(sqrt(saturate(fog(c, i.w - cam.xyz))), 1);
}

TerOut vs_water(uint id : SV_VertexID)
{
    TerOut o;
    o.w = float3(id == 1 || id == 4 || id == 5 ? 4000.0 : -3500.0, 0, id == 2 || id == 3 || id == 5 ? 4000.0 : -3500.0);
    o.pos = mul(vp, float4(o.w, 1));
    return o;
}
float4 ps_water(TerOut i) : SV_Target
{
    float3 rel = i.w - cam.xyz;
    float dist = length(rel), t = cam.w, flat_ = 0.35 / (1 + dist * 0.02);
    float2 q = i.w.xz;
    float2 g = float2(noise(q * 0.5 + float2(t * 0.6, 0)) - noise(q * 0.5 + float2(t * 0.6 + 0.6, 0)),
                      noise(q * 0.45 + float2(0, t * 0.5)) - noise(q * 0.45 + float2(0, t * 0.5 + 0.6)));
    float3 v = rel / dist, n = normalize(float3(g.x * flat_, 1, g.y * flat_)), r = reflect(v, n);
    r.y = abs(r.y);
    float fr = 0.03 + 0.97 * pow(1 - saturate(dot(-v, n)), 5);
    bool in_map = all(q > 0) && all(q < VT_WORLD);
    float depth = in_map ? max(-hlin(q), 0) : 12;
    float3 body = lerp(float3(0.10, 0.42, 0.42), float3(0.015, 0.10, 0.17), saturate(depth * 0.22));
    float foam = smoothstep(0.55, 0.15, depth + 0.35 * sin(t * 1.3 + noise(q * 0.3) * 6)) * noise(q * 2.5 + t * 0.4);
    float3 c = lerp(body, sky(r), fr) + foam * 0.8;
    return float4(sqrt(saturate(fog(c, rel))), saturate(0.25 + depth * 0.3 + fr + foam));
}

float4 ps_sky(FsOut i) : SV_Target
{
    float3 d = normalize(rz.xyz + i.ndc.x * rx.xyz + i.ndc.y * ry.xyz), c = sky(d);
    if (d.y > 0.01) {
        float2 p = d.xz / (d.y + 0.12) * 1.6 + cam.w * 0.01;
        float n = noise(p) * 0.5 + noise(p * 2.1) * 0.27 + noise(p * 4.3) * 0.15 + noise(p * 9.0) * 0.08;
        c = lerp(c, float3(1.0, 0.97, 0.93) * (1.12 - n * 0.35), smoothstep(0.5, 0.78, n) * smoothstep(0.01, 0.18, d.y) * 0.9);
    }
    return float4(sqrt(saturate(c)), 1);
}

// Typed UAV loads from the R8G8B8A8_UNORM scene: glow, sharpening, contrast, vignette.
[numthreads(8, 8, 1)]
void cs_post(uint3 id : SV_DispatchThreadID)
{
    int2 p = int2(id.xy), m = int2(res.xy) - 1;
    float3 c = scene_uav[p].rgb;
    float3 near4 = scene_uav[clamp(p + int2(1, 0), 0, m)].rgb + scene_uav[clamp(p - int2(1, 0), 0, m)].rgb +
                   scene_uav[clamp(p + int2(0, 1), 0, m)].rgb + scene_uav[clamp(p - int2(0, 1), 0, m)].rgb;
    float3 far4 = max(scene_uav[clamp(p + int2(5, 3), 0, m)].rgb - 0.8, 0) + max(scene_uav[clamp(p + int2(-3, 5), 0, m)].rgb - 0.8, 0) +
                  max(scene_uav[clamp(p + int2(-5, -3), 0, m)].rgb - 0.8, 0) + max(scene_uav[clamp(p + int2(3, -5), 0, m)].rgb - 0.8, 0);
    float2 q = (float2(p) + 0.5) / res.xy - 0.5;
    c = c + (c - near4 * 0.25) * 0.35 + far4 * 0.18;
    c = lerp(c, c * c * (3 - 2 * c), 0.35) * (1 - dot(q, q) * 0.45);
    post_uav[p] = float4(saturate(c), 1);
}

// Self-check of the tiled texture. One group item per tile and sample: status and texel of a point in the tile.
// rc[0].x = items, .z = seed, .w = samples per tile; tiles are counted over mips 0-6.
[numthreads(64, 1, 1)]
void cs_tilecheck(uint3 id : SV_DispatchThreadID)
{
    uint n = id.x + id.y * 65536u, per = rc[0].w, t = n / per, mip = 0, size = 64;
    if (n >= rc[0].x) return;
    [loop] while (mip < 6 && t >= size * size) { t -= size * size; size >>= 1; mip++; }
    uint r = hash1(n * 2654435761u ^ rc[0].z);
    uint2 p = uint2(t % size, t / size) * 128 + uint2(r & 127, (r >> 7) & 127);
    float2 uv = (float2(p) + 0.5) / float(8192u >> mip);
    bool ok = vt_mapped(point_clamp, uv, float(mip));
    uint4 c = uint4(vt.SampleLevel(point_clamp, uv, float(mip)) * 255.0 + 0.5);
    chk[n * 2] = ok ? 1 : 0;
    chk[n * 2 + 1] = c.x | c.y << 8 | c.z << 16 | c.w << 24;
}

// Self-check of typed UAV loads on a 64x64 R8G8B8A8_UNORM texture: rc[0].x = 0 write, 1 load and transform, 2 load to buffer.
[numthreads(8, 8, 1)]
void cs_typed(uint3 id : SV_DispatchThreadID)
{
    uint2 p = id.xy;
    if (rc[0].x == 0) typed_uav[p] = float4(p.x * 4 + 3, p.y * 4, p.x + p.y * 3, 255 - p.x) / 255.0;
    else {
        uint4 v = uint4(typed_uav[p] * 255.0 + 0.5);
        if (rc[0].x == 1) typed_uav[p] = float4((v.yzwx * 5 + 17) & 255) / 255.0;
        else chk[p.y * 64 + p.x] = v.x | v.y << 8 | v.z << 16 | v.w << 24;
    }
}

// ================================================================ scene 12_1: glass (ROV) and voxels (conservative)
#define VN 48           // voxels per side
#define SEG 128         // knot: segments, sides
#define SIDES 12
struct Vert { float3 p; uint q; float3 n; uint pad; }; // q: position in 1/8 voxels, 9 bits per axis
StructuredBuffer<Vert> knot : register(t8);
struct KBuf { uint4 d, c; }; // 4 nearest layers: depth bits (nearest first), premultiplied RGBA8
#ifdef NOROV                 // negative control: the same code without ordering
RWTexture2D<uint> layers : register(u1);
RWStructuredBuffer<KBuf> kbuf : register(u2);
RWTexture2D<uint> chain : register(u3);
RWTexture2D<uint> blend : register(u4);
#else
RasterizerOrderedTexture2D<uint> layers : register(u1);
RasterizerOrderedStructuredBuffer<KBuf> kbuf : register(u2);
RasterizerOrderedTexture2D<uint> chain : register(u3);
RasterizerOrderedTexture2D<uint> blend : register(u4);
#endif
RWBuffer<uint> grid_rw : register(u5); // VN^3 bits; typed, vkd3d-compiler 1.19 gets structured buffer atomics wrong
StructuredBuffer<uint> grid : register(t4);
Texture2D<float4> opaque_tex : register(t5);
Texture2D<uint> layers_tex : register(t6);
StructuredBuffer<KBuf> kbuf_srv : register(t7);

static const float3 KNOT_POS = float3(-2.0, 1.75, 0);
static const float3 VOX_POS = float3(2.0, 1.75, 0);
static const float BOX = 1.6; // half size of the voxel box

uint knot_index(uint id)
{
    uint q = id / 6, k = id % 6, s = q / SIDES, a = q % SIDES;
    if (k == 1 || k == 4 || k == 5) s = (s + 1) % SEG;
    if (k == 2 || k == 3 || k == 5) a = (a + 1) % SIDES;
    return s * SIDES + a;
}
int3 unq(uint q) { return int3(q & 511, (q >> 9) & 511, (q >> 18) & 511); }

// ---- voxelization
struct VoxOut
{
    float4 pos : SV_Position;
    nointerpolation uint4 t : TRI; // three packed corners, axis
};
VoxOut vs_vox(uint id : SV_VertexID)
{
    VoxOut o;
    uint b = id - id % 3;
    o.t.x = knot[knot_index(b)].q;
    o.t.y = knot[knot_index(b + 1)].q;
    o.t.z = knot[knot_index(b + 2)].q;
    int3 a = unq(o.t.x), e = unq(o.t.y) - a, f = unq(o.t.z) - a, v = unq(knot[knot_index(id)].q);
    uint3 n = uint3(abs(e.yzx * f.zxy - e.zxy * f.yzx));
    o.t.w = n.x >= n.y && n.x >= n.z ? 0 : n.y >= n.z ? 1 : 2; // project along the largest normal axis
    float2 p = o.t.w == 0 ? float2(v.yz) : o.t.w == 1 ? float2(v.zx) : float2(v.xy);
    o.pos = float4(p / float(VN * 4) * float2(1, -1) + float2(-1, 1), 0.5, 1);
    return o;
}
bool sep(int3 p, int r) { return min(p.x, min(p.y, p.z)) >= r || max(p.x, max(p.y, p.z)) <= -r; }
// Exact integer separating-axis test, triangle against the open voxel c. Same as tri_voxel() in fl12-3d.c.
bool tri_voxel(int3 a, int3 b, int3 c, int3 vox)
{
    int3 m = vox * 16 + 8;
    a = a * 2 - m; b = b * 2 - m; c = c * 2 - m;
    int3 e[3];
    e[0] = b - a; e[1] = c - b; e[2] = a - c;
    int3 n = e[0].yzx * e[1].zxy - e[0].zxy * e[1].yzx, s = abs(n);
    if (!any(n)) return false;
    if (sep(int3(a.x, b.x, c.x), 8) || sep(int3(a.y, b.y, c.y), 8) || sep(int3(a.z, b.z, c.z), 8)) return false;
    int d = dot(n, a);
    if (abs(d) >= 8 * (s.x + s.y + s.z)) return false;
    [unroll] for (int i = 0; i < 3; i++) {
        int3 g = e[i], h = abs(g);
        if (sep(int3(g.y * a.z - g.z * a.y, g.y * b.z - g.z * b.y, g.y * c.z - g.z * c.y), 8 * (h.y + h.z))) return false;
        if (sep(int3(g.z * a.x - g.x * a.z, g.z * b.x - g.x * b.z, g.z * c.x - g.x * c.z), 8 * (h.x + h.z))) return false;
        if (sep(int3(g.x * a.y - g.y * a.x, g.x * b.y - g.y * b.x, g.x * c.y - g.y * c.x), 8 * (h.x + h.y))) return false;
    }
    return true;
}
void ps_vox(VoxOut i)
{
    int3 a = unq(i.t.x), b = unq(i.t.y), c = unq(i.t.z);
    int2 p = int2(i.pos.xy);
    int3 da = i.t.w == 0 ? int3(a.x, b.x, c.x) : i.t.w == 1 ? int3(a.y, b.y, c.y) : int3(a.z, b.z, c.z);
    int z0 = max(min(da.x, min(da.y, da.z)) / 8 - 1, 0), z1 = min(max(da.x, max(da.y, da.z)) / 8, VN - 1);
    [loop] for (int z = z0; z <= z1; z++) {
        int3 v = i.t.w == 0 ? int3(z, p.x, p.y) : i.t.w == 1 ? int3(p.y, z, p.x) : int3(p.x, p.y, z);
        if (tri_voxel(a, b, c, v)) {
            uint n = uint(v.x + VN * (v.y + VN * v.z)), old;
            InterlockedOr(grid_rw[n >> 5], 1u << (n & 31), old);
        }
    }
}

// ---- lighting
float box2(float2 p, float2 c, float2 h, float s)
{
    float2 d = smoothstep(h + s, h - s, abs(p - c));
    return d.x * d.y;
}
// Studio environment: dark room, soft boxes above, a warm and a cold strip light.
float3 env(float3 d)
{
    float3 c = lerp(float3(0.020, 0.024, 0.04), float3(0.07, 0.08, 0.12), saturate(d.y * 0.5 + 0.5));
    if (d.y > 0.05) {
        float2 p = d.xz / d.y;
        c += float3(1.0, 0.96, 0.9) * 3.2 * (box2(p, float2(-0.9, 0.2), float2(0.5, 0.9), 0.12) + box2(p, float2(0.9, 0.2), float2(0.5, 0.9), 0.12));
    }
    float2 q = float2(d.z, d.y) / max(abs(d.x), 0.05);
    c += (d.x < 0 ? float3(1.5, 0.55, 0.16) : float3(0.18, 0.55, 1.6)) * 1.5 * box2(q, float2(0, 0.35), float2(1.1, 0.12), 0.08);
    return c;
}
bool solid(int3 v)
{
    if (any(v < 0) || any(v >= VN)) return false;
    uint n = uint(v.x + VN * (v.y + VN * v.z));
    return (grid[n >> 5] >> (n & 31)) & 1;
}
// Walks the voxel box around c. Returns the distance, or -1; n is the face normal.
float trace(float3 o, float3 d, float3 c, out float3 n)
{
    float k = float(VN) / (2 * BOX);
    float3 inv = 1 / (abs(d) < 1e-5 ? float3(1e-5, 1e-5, 1e-5) : d), p = o - c;
    float3 t0 = (-BOX - p) * inv, t1 = (BOX - p) * inv, a = min(t0, t1), b = max(t0, t1);
    float tn = max(max(a.x, a.y), max(a.z, 0.0)), tf = min(b.x, min(b.y, b.z));
    n = float3(0, 1, 0);
    if (tn >= tf) return -1;
    n = a.x >= tn ? float3(1, 0, 0) : a.y >= tn ? float3(0, 1, 0) : float3(0, 0, 1);
    float3 g = (p + d * (tn + 1e-4) + BOX) * k;
    int3 v = clamp(int3(floor(g)), 0, VN - 1), st = d < 0 ? int3(-1, -1, -1) : int3(1, 1, 1);
    float3 dt = abs(inv) / k, tm = tn + ((d < 0 ? g - float3(v) : float3(v) + 1 - g)) * dt;
    float t = tn;
    [loop] for (int i = 0; i < 3 * VN; i++) {
        if (solid(v)) { n = d < 0 ? n : -n; return t; }
        t = min(tm.x, min(tm.y, tm.z));
        if (t >= tf) return -1;
        n = tm.x <= t ? float3(1, 0, 0) : tm.y <= t ? float3(0, 1, 0) : float3(0, 0, 1);
        tm += n * dt;
        v += int3(n) * st;
    }
    return -1;
}
float3 gold(float3 n, float3 v)
{
    float3 r = reflect(v, n), a = float3(1.0, 0.68, 0.28);
    float f = pow(1 - saturate(dot(-v, n)), 5);
    return lerp(a, float3(1, 1, 1), f) * env(r) + a * 0.45 * saturate(dot(n, sun.xyz)) + a * 0.05;
}
float3 voxel_color(float3 p, float3 n) // p: relative to the box centre
{
    float h = saturate(p.y / (2 * BOX) + 0.5);
    float3 c = lerp(float3(0.10, 0.45, 0.95), float3(0.95, 0.25, 0.60), h);
    float3 g = abs(frac((p + BOX) * (float(VN) / (2 * BOX))) - 0.5);
    float edge = max(max(g.x * (1 - abs(n.x)), g.y * (1 - abs(n.y))), g.z * (1 - abs(n.z)));
    return c * (0.95 * saturate(dot(n, sun.xyz)) + 0.22 + 0.10 * n.y) * (edge > 0.42 ? 0.55 : 1.0);
}

struct MeshOut { float4 pos : SV_Position; float3 w : W; float3 n : N; };
MeshOut vs_knot(uint id : SV_VertexID)
{
    MeshOut o;
    Vert v = knot[knot_index(id)];
    o.w = v.p + KNOT_POS;
    o.n = v.n;
    o.pos = mul(vp, float4(o.w, 1));
    return o;
}
float4 ps_knot(MeshOut i) : SV_Target { return float4(gold(normalize(i.n), normalize(i.w - cam.xyz)), 1); }

MeshOut vs_floor(uint id : SV_VertexID)
{
    MeshOut o;
    o.w = float3(id == 1 || id == 4 || id == 5 ? 14.0 : -14.0, 0, id == 2 || id == 3 || id == 5 ? 14.0 : -14.0);
    o.n = float3(0, 1, 0);
    o.pos = mul(vp, float4(o.w, 1));
    return o;
}
float4 ps_floor(MeshOut i) : SV_Target
{
    float3 v = normalize(i.w - cam.xyz), r = reflect(v, i.n), n, refl = env(r);
    float2 g = abs(frac(i.w.xz) - 0.5), fw = fwidth(i.w.xz) + 0.004;
    float line_ = max(smoothstep(0.5 - fw.x - 0.012, 0.5, g.x), smoothstep(0.5 - fw.y - 0.012, 0.5, g.y));
    float chk2 = (int(floor(i.w.x)) + int(floor(i.w.z))) & 1 ? 1.0 : 0.72;
    float3 base = lerp(float3(0.16, 0.165, 0.18) * chk2, float3(0.05, 0.05, 0.06), line_);
    // voxel shadows and voxel reflections of the knot and of its voxel copy
    float s = trace(i.w, sun.xyz, KNOT_POS, n) >= 0 || trace(i.w, sun.xyz, VOX_POS, n) >= 0 ? 0.12 : 1.0;
    float t = trace(i.w, r, VOX_POS, n);
    if (t >= 0) refl = voxel_color(i.w + r * t - VOX_POS, n);
    else if ((t = trace(i.w, r, KNOT_POS, n)) >= 0) refl = gold(normalize(n + 0.001), r) * 0.8;
    float spot = exp(-dot(i.w.xz, i.w.xz) * 0.035);
    float fr = 0.12 + 0.6 * pow(1 - saturate(-v.y), 4);
    float3 c = base * (1.5 * spot * s * sun.y + 0.12) + refl * fr * (1 - 0.6 * line_);
    return float4(lerp(env(float3(v.x, 0.02, v.z)), c, exp(-dot(i.w.xz, i.w.xz) * 0.012)), 1);
}

MeshOut vs_voxbox(uint id : SV_VertexID)
{
    MeshOut o;
    uint f = id / 6, k = id % 6;
    float2 q = float2(k == 1 || k == 4 || k == 5 ? 1.0 : -1.0, k == 2 || k == 3 || k == 5 ? 1.0 : -1.0);
    float s = f & 1 ? 1.0 : -1.0;
    o.n = f < 2 ? float3(s, q.x * s, q.y) : f < 4 ? float3(q.y, s, q.x * s) : float3(q.x * s, q.y, s);
    o.w = o.n * BOX + VOX_POS;
    o.pos = mul(vp, float4(o.w, 1));
    return o;
}
float4 ps_voxbox(MeshOut i, out float depth : SV_Depth) : SV_Target
{
    float3 v = normalize(i.w - cam.xyz), n;
    float t = trace(cam.xyz, v, VOX_POS, n);
    if (t < 0) discard;
    float3 w = cam.xyz + v * t;
    float4 c = mul(vp, float4(w, 1));
    depth = c.z / c.w;
    return float4(voxel_color(w - VOX_POS, n) + env(reflect(v, n)) * 0.12, 1);
}
float4 ps_back(FsOut i) : SV_Target
{
    float3 d = normalize(rz.xyz + i.ndc.x * rx.xyz + i.ndc.y * ry.xyz);
    return float4(env(float3(d.x, max(d.y, 0.02), d.z)) * float3(1, 1, 1), 1);
}

// ---- glass
#define SPH_U 20
#define SPH_V 12
struct GlassOut { float4 pos : SV_Position; float3 w : W; float3 n : N; nointerpolation float3 tint : TINT; };
float3 tint_of(uint i) { return 0.55 + 0.45 * cos(6.28318 * (rnd(i * 7 + 3) + float3(0, 0.33, 0.67))); }
GlassOut vs_sphere(uint id : SV_VertexID, uint inst : SV_InstanceID)
{
    GlassOut o;
    uint q = id / 6, k = id % 6, u = q % SPH_U, v = q / SPH_U;
    if (k == 1 || k == 4 || k == 5) u++;
    if (k == 2 || k == 3 || k == 5) v++;
    float a = float(u) * 6.2831853 / SPH_U, b = float(v) * 3.14159265 / SPH_V;
    float side = inst & 1 ? 1.0 : -1.0, t = cam.w * (0.25 + 0.35 * rnd(inst * 5 + 1)) * side + rnd(inst * 5) * 6.2831853;
    float rad = 1.5 + 2.4 * rnd(inst * 5 + 2), size = 0.22 + 0.42 * rnd(inst * 5 + 4);
    float3 c = float3(cos(t) * rad * 1.35, 0.75 + 2.4 * rnd(inst * 5 + 3) + 0.25 * sin(cam.w + float(inst)), sin(t) * rad);
    o.n = float3(sin(b) * cos(a), cos(b), sin(b) * sin(a));
    o.w = c + o.n * size;
    o.tint = tint_of(inst);
    o.pos = mul(vp, float4(o.w, 1));
    return o;
}
GlassOut vs_panel(uint id : SV_VertexID, uint inst : SV_InstanceID)
{
    GlassOut o;
    float a = float(inst) * 0.5235988 + cam.w * 0.12;
    float2 q = float2(id == 1 || id == 4 || id == 5 ? 1.0 : -1.0, id == 2 || id == 3 || id == 5 ? 1.0 : -1.0);
    float3 t = float3(-sin(a + 0.6), 0, cos(a + 0.6));
    o.w = float3(cos(a) * 3.9, 1.5, sin(a) * 3.0) + t * q.x * 0.62 + float3(0, q.y * 1.3, 0);
    o.n = float3(t.z, 0, -t.x);
    o.tint = tint_of(inst + 100);
    o.pos = mul(vp, float4(o.w, 1));
    return o;
}
uint pack4(float4 c)
{
    uint4 v = uint4(saturate(c) * 255 + 0.5);
    return v.x | v.y << 8 | v.z << 16 | v.w << 24;
}
float4 unpack4(uint c) { return float4(c & 255, (c >> 8) & 255, (c >> 16) & 255, c >> 24) / 255.0; }
#define LAYER(k) if (nd > d.k) { uint2 o = uint2(d.k, l.k); d.k = nd; l.k = nc; nd = o.x; nc = o.y; }
// Order-independent glass: keeps the 4 nearest layers sorted, folds farther ones into the last. Ordered per pixel.
[earlydepthstencil]
void ps_glass(GlassOut i)
{
    float3 v = normalize(i.w - cam.xyz), n = normalize(i.n);
    if (dot(n, v) > 0) n = -n;
    float fr = pow(1 - saturate(dot(-v, n)), 3), a = 0.16 + 0.62 * fr;
    float3 c = i.tint * i.tint * (0.10 + 0.5 * fr) + env(reflect(v, n)) * (0.10 + 0.75 * fr);
    uint2 p = uint2(i.pos.xy);
    uint x = p.y * uint(res.x) + p.x, nd = asuint(i.pos.z), nc = pack4(float4(sqrt(saturate(c)) * a, a));
    uint cnt = layers[p];
    uint4 d = 0, l = 0;
    if (cnt) { d = kbuf[x].d; l = kbuf[x].c; }
    LAYER(x) LAYER(y) LAYER(z) LAYER(w)
    if (nd) {
        float4 f = unpack4(l.w);
        l.w = pack4(f + unpack4(nc) * (1 - f.a));
    }
    kbuf[x].d = d;
    kbuf[x].c = l;
    layers[p] = cnt + 1;
}
float4 ps_resolve(FsOut i) : SV_Target
{
    int3 p = int3(i.pos.xy, 0);
    float2 q = i.ndc * 0.5;
    float3 c = opaque_tex.Load(p).rgb;
    c = sqrt(saturate(1.35 * c / (1 + 0.35 * c)));
    if (layers_tex.Load(p)) {
        uint4 l = kbuf_srv[uint(p.y) * uint(res.x) + uint(p.x)].c;
        float4 f;
        f = unpack4(l.w); c = f.rgb + c * (1 - f.a);
        f = unpack4(l.z); c = f.rgb + c * (1 - f.a);
        f = unpack4(l.y); c = f.rgb + c * (1 - f.a);
        f = unpack4(l.x); c = f.rgb + c * (1 - f.a);
    }
    return float4(saturate(c * (1 - dot(q, q) * 0.5)), 1);
}

// ---- self-check of the ordering: overlapping triangles, integer read-modify-write that depends on the order
StructuredBuffer<int> tris : register(t9); // 6 ints per instance: x, y of three corners in pixels
struct RovOut { float4 pos : SV_Position; nointerpolation uint inst : INST; };
RovOut vs_rovchk(uint id : SV_VertexID, uint inst : SV_InstanceID)
{
    RovOut o;
    float2 p = float2(tris[inst * 6 + id * 2], tris[inst * 6 + id * 2 + 1]);
    o.pos = float4(p / 128.0 * float2(1, -1) + float2(-1, 1), 0.5, 1);
    o.inst = inst;
    return o;
}
// rc[0].x: rounds of the slow loop. The same arithmetic is in rov_reference() in fl12-3d.c.
void ps_rovchk(RovOut i)
{
    uint2 p = uint2(i.pos.xy);
    uint v = chain[p], b = blend[p], k = (i.inst + 1) * 0x9E3779B1u, a = 32 + (k >> 25), o = 0;
    [loop] for (uint r = 0; r < rc[0].x; r++) v = v * 1664525u + 1013904223u;
    [unroll] for (uint s = 0; s < 24; s += 8) // exact 8-bit "over"
        o |= (((k >> s) & 255) * a + ((b >> s) & 255) * (255 - a) + 127) / 255 << s;
    chain[p] = v ^ k;
    blend[p] = o;
}
