// Shaders of d3d9scene.c. PanVK project code, MIT. Names with _3 are shader model 3, all others shader model 2.
row_major float4x4 vp : register(c0);
row_major float4x4 world : register(c4);
row_major float4x4 light : register(c8);
float4 f[4] : register(c12);
float4 table[200] : register(c50);
sampler2D s0 : register(s0);
sampler2D s1 : register(s1);
samplerCUBE cube0 : register(s0);
sampler3D vol0 : register(s0);

// ================================================================ checks
struct V2P { float4 pos : POSITION; float4 c : COLOR0; float4 t : TEXCOORD0; };
V2P vs_pass(float4 p : POSITION, float4 c : COLOR0, float4 t : TEXCOORD0) { V2P o; o.pos = p; o.c = c; o.t = t; return o; }
V2P vs_table(float4 p : POSITION, float4 c : COLOR0, float4 t : TEXCOORD0) { V2P o; o.pos = p; o.c = c; o.t = table[int(t.z)]; return o; }
float4 ps_color(float4 c : COLOR0) : COLOR { return c; }
float4 ps_const(float4 t : TEXCOORD0) : COLOR { return f[0]; }
float4 ps_uv(float4 t : TEXCOORD0) : COLOR { return t; }
float4 ps_math(float4 t : TEXCOORD0) : COLOR
{
    return float4(frac(t.x * 3), pow(abs(t.y + 0.5), 2.5), dot(normalize(float3(t.xy, 0.5)), f[0].xyz), lerp(exp2(t.x), log2(t.y + 1), 0.25));
}
float4 ps_clip(float4 t : TEXCOORD0) : COLOR { clip(t.x - 0.5); return f[0]; }
float4 ps_tex(float4 t : TEXCOORD0) : COLOR { return tex2D(s0, t.xy); }
float4 ps_cube(float4 t : TEXCOORD0) : COLOR { return texCUBE(cube0, t.xyz); }
float4 ps_vol(float4 t : TEXCOORD0) : COLOR { return tex3D(vol0, t.xyz); }
float4 ps_proj(float4 t : TEXCOORD0) : COLOR { return tex2Dproj(s0, float4(t.xy * 2, f[0].x * 2, 2)); }
struct Four { float4 a : COLOR0; float4 b : COLOR1; float4 c : COLOR2; float4 d : COLOR3; };
Four ps_four(float4 t : TEXCOORD0) { Four o; o.a = f[0]; o.b = f[1]; o.c = f[2]; o.d = f[3]; return o; }
struct DepthO { float4 c : COLOR0; float d : DEPTH; };
DepthO ps_depth(float4 t : TEXCOORD0) { DepthO o; o.c = f[0]; o.d = t.x; return o; }

struct V3P { float4 pos : POSITION; float4 t : TEXCOORD0; };
V3P vs_3pass(float4 p : POSITION, float4 t : TEXCOORD0) { V3P o; o.pos = p; o.t = t; return o; }
float4 ps_3uv(float4 t : TEXCOORD0) : COLOR { return t; }
float4 ps_3branch(float4 t : TEXCOORD0) : COLOR
{
    float4 r = f[0];
    if (t.x > 0.5) {
        if (t.y > 0.5) r = tex2Dlod(s0, float4(0.5, 0.5, 0, 0));
        else r = f[1];
    }
    return r;
}
float4 ps_3vpos(float2 p : VPOS, float face : VFACE, float4 t : TEXCOORD0) : COLOR { return float4(p, face > 0 ? 1.0 : -1.0, ddx(t.x) * 16 + ddy(t.y) * 100); }
float4 ps_3grad(float4 t : TEXCOORD0) : COLOR { return tex2Dgrad(s0, t.xy, f[0].xy, f[0].zw); }
float4 ps_3lod(float4 t : TEXCOORD0) : COLOR { return tex2Dlod(s0, float4(t.xy, 0, f[0].x)); }
struct Ten
{
    float4 pos : POSITION; float4 a : TEXCOORD0; float4 b : TEXCOORD1; float4 c : TEXCOORD2; float4 d : TEXCOORD3; float4 e : TEXCOORD4;
    float4 g : TEXCOORD5; float4 h : TEXCOORD6; float4 i : TEXCOORD7; float4 j : COLOR0; float4 k : COLOR1;
};
Ten vs_3ten(float4 p : POSITION, float4 t : TEXCOORD0)
{
    Ten o;
    o.pos = p;
    o.a = t; o.b = t * 2; o.c = t * 4; o.d = t * 8; o.e = t * 16; o.g = t * 32; o.h = t * 64; o.i = t * 128; o.j = t * 256; o.k = t * 512;
    return o;
}
float4 ps_3ten(Ten v) : COLOR { return v.a + v.b + v.c + v.d + v.e + v.g + v.h + v.i + v.j + v.k; }
V3P vs_3fetch(float4 p : POSITION, float4 t : TEXCOORD0) // the texture says how far the quad moves up
{
    V3P o;
    float4 v = tex2Dlod(s0, float4(t.z, 0.5, 0, t.w));
    o.pos = p + float4(0, v.x, 0, 0);
    o.t = v;
    return o;
}
V2P vs_3inst(float4 p : POSITION, float4 x : TEXCOORD1, float4 c : COLOR0) // instance x covers pixel x of a target that is 8 wide and 1 high
{
    V2P o;
    o.pos = float4((p.x + x.x - 0.5) / 4 - 1, 1.5 - p.y * 2, 0, 1);
    o.c = c;
    o.t = x;
    return o;
}
float4 ps_3color(float4 c : COLOR0) : COLOR { return c; }

// the first draw with a new pixel shader: used only by c_new_shader
struct New { float4 pos : POSITION; float4 c : COLOR0; float4 a : TEXCOORD0; float4 b : TEXCOORD1; float4 d : TEXCOORD2; };
New vs_3new(float4 p : POSITION, float4 c : COLOR0, float4 t : TEXCOORD0) { New o; o.pos = p; o.c = c; o.a = t; o.b = t * 2; o.d = t * 3; return o; }
float4 ps_3new_color(float4 c : COLOR0) : COLOR { return c.wzyx; }
float4 ps_3new_first(float4 a : TEXCOORD0) : COLOR { return a.wzyx; }
float4 ps_3new_last(float4 d : TEXCOORD2) : COLOR { return d.yxwz; }
float4 ps_3new_two(float4 a : TEXCOORD0, float4 d : TEXCOORD2) : COLOR { return a + d; }
float4 ps_3new_tex(float4 a : TEXCOORD0) : COLOR { return tex2D(s0, a.xy).wzyx; }
float4 ps_new_color(float4 c : COLOR0) : COLOR { return c.wxyz; }
float4 ps_new_uv(float4 t : TEXCOORD0) : COLOR { return t.zwxy; }

// ================================================================ scene; f[0]: camera, time; f[1]: direction to the light; f[2]: colour
struct Lit { float4 pos : POSITION; float4 uv : TEXCOORD0; float3 w : TEXCOORD1; float3 n : TEXCOORD2; float4 c : TEXCOORD3; float4 s : TEXCOORD4; };
Lit lit_v(float3 p, float3 n, float2 uv, float4 c)
{
    Lit o;
    o.pos = mul(vp, float4(p, 1));
    o.uv = uv.xyxy;
    o.w = p;
    o.n = n;
    o.c = c;
    o.s = mul(light, float4(p, 1));
    return o;
}
Lit vs_3mesh(float4 p : POSITION, float3 n : NORMAL, float2 uv : TEXCOORD0) { return lit_v(mul(world, p).xyz, mul(world, float4(n, 0)).xyz, uv, f[2]); }
Lit vs_3box(float4 p : POSITION, float3 n : NORMAL, float2 uv : TEXCOORD0, float4 i : TEXCOORD1, float4 c : COLOR0) // instances on a ring, turning
{
    float a = i.x + f[0].w * 0.4, b = f[0].w * i.z, sa = sin(b), ca = cos(b);
    float3 q = p.xyz * i.w;
    q = float3(q.x * ca + q.z * sa, q.y, q.z * ca - q.x * sa);
    float3 m = float3(n.x * ca + n.z * sa, n.y, n.z * ca - n.x * sa);
    return lit_v(q + float3(cos(a) * i.y, 0.75 + 0.3 * sin(a * 3 + f[0].w), sin(a) * i.y), m, uv, c);
}
Lit vs_3pool(float4 p : POSITION) // a grid whose height comes from a texture
{
    float2 uv = p.xz * 0.25 + 0.5;
    float4 q = float4(uv * 0.5 + float2(f[0].w * 0.05, f[0].w * 0.03), 0, 0), e = float4(1.0 / 32, 0, 0, 0);
    float h = tex2Dlod(s0, q).x, x = tex2Dlod(s0, q + e).x, z = tex2Dlod(s0, q + e.yxzw).x;
    return lit_v(float3(p.x, h * 0.4 - 0.2, p.z), normalize(float3(h - x, 0.35, h - z)), uv, f[2]);
}
float4 vs_shadow(float4 p : POSITION) : POSITION { return mul(light, mul(world, p)); }
float4 ps_3lit(Lit i) : COLOR // linear light; s0 is read as sRGB, s1 is the shadow map with hardware comparison
{
    float3 n = normalize(i.n), v = normalize(f[0].xyz - i.w), l = f[1].xyz;
    float shadow = tex2Dproj(s1, float4(i.s.x * 0.5 + 0.5, 0.5 - i.s.y * 0.5, i.s.z - 0.004, 1)).x;
    float3 c = tex2D(s0, i.uv.xy).rgb * i.c.rgb;
    float d = saturate(dot(n, l)) * shadow, sp = pow(saturate(dot(n, normalize(l + v))), 60) * shadow;
    return float4(c * (0.12 + 1.6 * d) + sp * 2, 1);
}
float4 ps_3post(float4 t : TEXCOORD0) : COLOR // s0: scene in 16 bit float, s1: INTZ depth
{
    float z = tex2D(s1, t.xy).x, dist = 6.0 / (60 - z * 59.9);
    float2 q = t.xy - 0.5;
    float3 c = tex2D(s0, t.xy).rgb;
    c += (max(tex2D(s0, t.xy + float2(0.004, 0)).rgb - 1, 0) + max(tex2D(s0, t.xy - float2(0.004, 0)).rgb - 1, 0)) * 0.3;
    c = lerp(c, float3(0.01, 0.02, 0.05), saturate(dist / 26 - 0.25));
    return float4(c / (1 + c * 0.35) * (1.1 - dot(q, q)), 1);
}
float4 ps_3glow(float4 t : TEXCOORD0) : COLOR { float2 q = t.xy * 2 - 1; return float4(3.0, 1.2, 0.3, 1) * saturate(1 - dot(q, q)); }
struct Sprite { float4 pos : POSITION; float size : PSIZE; };
Sprite vs_3sprite(float4 p : POSITION) // p: angle, speed, phase, radius
{
    Sprite o;
    float t = frac(p.z + f[0].w * p.y);
    o.pos = mul(vp, float4(cos(p.x) * p.w * t * 2, 0.2 + 5 * t * (1 - t) * (0.5 + p.y), sin(p.x) * p.w * t * 2, 1));
    o.size = 60 / o.pos.w;
    return o;
}
