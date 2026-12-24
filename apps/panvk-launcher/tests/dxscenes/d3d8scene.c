/* PanPlay 3D test of Direct3D 8: the fixed function, vertex shader 1.1 and pixel shaders 1.1 to 1.4. No asset files.
 * PanVK project code, MIT. The scene: a knot that reflects a cube map, a ring of lit boxes, and water whose reflection is
 * rendered to a texture and moved by bump maps in a pixel shader 1.4; a stencil shadow, fog, point sprites as sparks.
 * The panel lists the checks below; each one reads its result back. README.md has the command line and the log lines.
 * The shaders are written as tokens: Direct3D 8 knows no "dcl" in a vertex shader, and vkd3d-compiler no ps_1_x with textures. */
#define COBJMACROS
#include <d3d8.h>
#define API "d3d8"
#include "scene.h"

#define D(f, ...) IDirect3DDevice8_##f(dev, ##__VA_ARGS__)
#define GO(f, ...) do { if (!no_draw) D(f, ##__VA_ARGS__); } while (0)
#define RS(s, v) D(SetRenderState, D3DRS_##s, v)
#define TS(n, s, v) D(SetTextureStageState, n, D3DTSS_##s, v)
#define TEX(n, t) D(SetTexture, n, (IDirect3DBaseTexture8 *)(t))
#define A8 D3DFMT_A8R8G8B8
#define ARGB(a, r, g, b) ((DWORD)(a) << 24 | (DWORD)(r) << 16 | (DWORD)(g) << 8 | (DWORD)(b))
#define F(x) ((union { float f; DWORD d; }){ x }).d
#define UNIT { { { 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1 } } }

/* ---- shader tokens ---- */
enum { MOV = 1, ADD = 2, SUB = 3, MAD = 4, MUL = 5, RCP = 6, RSQ = 7, DP3 = 8, DP4 = 9, MIN = 10, MAX = 11, SLT = 12, SGE = 13, EXP = 14, LOG_ = 15, LIT = 16,
       DST_ = 17, LRP = 18, FRC = 19, M4X4 = 20, M4X3 = 21, M3X4 = 22, M3X3 = 23, M3X2 = 24, TEXCOORD = 64, TEXKILL = 65, TEXLD = 66, TEXBEM = 67, TEXBEML = 68,
       TEXREG2AR = 69, TEXREG2GB = 70, TEXM3X2PAD = 71, TEXM3X2TEX = 72, TEXM3X3PAD = 73, TEXM3X3TEX = 74, TEXM3X3SPEC = 76, TEXM3X3VSPEC = 77, EXPP = 78, LOGP = 79,
       CND = 80, TEXREG2RGB = 82, TEXDP3TEX = 83, TEXM3X2DEPTH = 84, TEXDP3 = 85, TEXM3X3 = 86, TEXDEPTH = 87, CMP = 88, BEM = 89, PHASE = 0xfffd, END = 0xffff };
enum { R_ = 0, V_ = 1, C_ = 2, T_ = 3 /* pixel */, A_ = 3 /* vertex */, RAST = 4, ATTR = 5, TEXO = 6 };
#define VS11 0xfffe0101u
#define PS(minor) (0xffff0100u | (minor))
#define REG(t, n) (1u << 31 | (DWORD)(t) << 28 | (DWORD)(n))
#define DST(t, n, mask) (REG(t, n) | (DWORD)(mask) << 16)
#define SRC(t, n) (REG(t, n) | 0xe40000u)
#define ONE(t, n, c) (REG(t, n) | (c) * 0x550000u) /* one component for all */
#define XYZ(t, n) (REG(t, n) | 0xa40000u)
#define XYW(t, n) (REG(t, n) | 0xf40000u)
#define COISSUE (1u << 30)
#define SAT (1u << 20)
#define SHIFT(n) (((n) & 15u) << 24)
#define NEG (1u << 24)
#define BIAS (2u << 24)
#define BX2 (4u << 24)
#define INV (6u << 24)
#define DZ (9u << 24)
#define DW_ (10u << 24)
#define BY_A0 (1u << 13)

static IDirect3D8 *d3d;
static IDirect3DDevice8 *dev;
static D3DCAPS8 caps;
static D3DPRESENT_PARAMETERS pp;
static IDirect3DSurface8 *back;
static DWORD defaults; /* state block */

/* Objects of a check live until the next check, those of the scene (keep) until the device is reset. Shaders are handles. */
static IUnknown *pool[512], *held[64];
static struct { DWORD h; int pixel; } shader[2][64]; /* [0]: of the check, [1]: of the scene */
static int pooled, holding, shaders[2], keep;
static void *own(void *o)
{
    if (keep ? holding == N(held) : pooled == N(pool)) die("object pool", E_OUTOFMEMORY);
    return keep ? (held[holding++] = o) : (pool[pooled++] = o);
}
static DWORD own_shader(DWORD h, int pixel)
{
    if (shaders[keep] == N(shader[0])) die("shader pool", E_OUTOFMEMORY);
    shader[keep][shaders[keep]].pixel = pixel;
    return shader[keep][shaders[keep]++].h = h;
}
static void drop_shaders(int k)
{
    D(SetVertexShader, D3DFVF_XYZ);
    D(SetPixelShader, 0);
    while (shaders[k]) {
        shaders[k]--;
        if (shader[k][shaders[k]].pixel) D(DeletePixelShader, shader[k][shaders[k]].h);
        else D(DeleteVertexShader, shader[k][shaders[k]].h);
    }
}
static HRESULT api_removed(void) { HRESULT hr = dev ? D(TestCooperativeLevel) : S_OK; return hr == D3DERR_DEVICENOTRESET ? S_OK : hr; }

/* ---- objects ---- */
static DWORD mk_vs(const DWORD *decl, const DWORD *code) { DWORD h; OK(D(CreateVertexShader, decl, code, &h, 0)); return own_shader(h, 0); }
static DWORD mk_ps(const DWORD *code) { DWORD h; OK(D(CreatePixelShader, code, &h)); return own_shader(h, 1); }
static int offered(D3DFORMAT f, DWORD usage, D3DRESOURCETYPE t) { return SUCCEEDED(IDirect3D8_CheckDeviceFormat(d3d, 0, D3DDEVTYPE_HAL, D3DFMT_X8R8G8B8, usage, t, f)); }
static IDirect3DTexture8 *texture(D3DFORMAT f, UINT w, UINT h, UINT levels, DWORD usage, D3DPOOL where)
{
    IDirect3DTexture8 *t;
    OK(D(CreateTexture, w, h, levels, usage, f, where, &t));
    return own(t);
}
static IDirect3DSurface8 *level_of(IDirect3DTexture8 *t, UINT l) { IDirect3DSurface8 *s; OK(IDirect3DTexture8_GetSurfaceLevel(t, l, &s)); return own(s); }
static void upload(IDirect3DTexture8 *t, UINT level, const void *px, UINT row, UINT rows)
{
    D3DLOCKED_RECT r;
    OK(IDirect3DTexture8_LockRect(t, level, &r, NULL, 0));
    for (UINT y = 0; y < rows; y++) memcpy((BYTE *)r.pBits + y * (UINT)r.Pitch, (const BYTE *)px + y * row, row);
    OK(IDirect3DTexture8_UnlockRect(t, level));
}
static IDirect3DTexture8 *texture_with(D3DFORMAT f, UINT w, UINT h, const void *px, UINT row, UINT rows)
{
    IDirect3DTexture8 *t = texture(f, w, h, 1, 0, D3DPOOL_MANAGED);
    upload(t, 0, px, row, rows);
    return t;
}
static IDirect3DTexture8 *texel(DWORD c) { return texture_with(A8, 1, 1, &c, 4, 1); }
static IDirect3DVertexBuffer8 *vertices(const void *v, UINT size)
{
    IDirect3DVertexBuffer8 *b;
    BYTE *m;
    OK(D(CreateVertexBuffer, size, 0, 0, D3DPOOL_MANAGED, &b));
    OK(IDirect3DVertexBuffer8_Lock(b, 0, 0, &m, 0));
    memcpy(m, v, size);
    OK(IDirect3DVertexBuffer8_Unlock(b));
    return own(b);
}
static IDirect3DIndexBuffer8 *indices(const void *v, UINT size, D3DFORMAT f)
{
    IDirect3DIndexBuffer8 *b;
    BYTE *m;
    OK(D(CreateIndexBuffer, size, 0, f, D3DPOOL_MANAGED, &b));
    OK(IDirect3DIndexBuffer8_Lock(b, 0, 0, &m, 0));
    memcpy(m, v, size);
    OK(IDirect3DIndexBuffer8_Unlock(b));
    return own(b);
}
static IDirect3DSurface8 *bound; /* the target of the last target() */
static IDirect3DTexture8 *target(D3DFORMAT f, UINT w, UINT h) /* a new black target, viewport on all of it */
{
    IDirect3DTexture8 *t = texture(f, w, h, 1, D3DUSAGE_RENDERTARGET, D3DPOOL_DEFAULT);
    bound = level_of(t, 0);
    OK(D(SetRenderTarget, bound, NULL));
    D(Clear, 0, NULL, D3DCLEAR_TARGET, 0, 1, 0);
    return t;
}
static void depth(D3DFORMAT f, UINT w, UINT h, float z, DWORD stencil) /* for the target of the last target() */
{
    IDirect3DSurface8 *s;
    OK(D(CreateDepthStencilSurface, w, h, f, D3DMULTISAMPLE_NONE, &s));
    own(s);
    OK(D(SetRenderTarget, bound, s));
    OK(D(Clear, 0, NULL, D3DCLEAR_ZBUFFER | D3DCLEAR_STENCIL, 0, z, stencil));
}

/* ---- reading back: rows without padding; valid until the next call ---- */
static UINT64 rb[1 << 20];
static void *pull(IDirect3DSurface8 *s, UINT texel_size)
{
    D3DSURFACE_DESC d;
    D3DLOCKED_RECT r;
    IDirect3DSurface8 *m;
    IDirect3DSurface8_GetDesc(s, &d);
    if (d.Width * d.Height * texel_size > sizeof(rb)) die("readback size", E_FAIL);
    OK(D(CreateImageSurface, d.Width, d.Height, d.Format, &m));
    OK(D(CopyRects, s, NULL, 0, m, NULL));
    OK(IDirect3DSurface8_LockRect(m, &r, NULL, D3DLOCK_READONLY));
    for (UINT y = 0; y < d.Height; y++) memcpy((BYTE *)rb + y * d.Width * texel_size, (BYTE *)r.pBits + y * (UINT)r.Pitch, d.Width * texel_size);
    IDirect3DSurface8_UnlockRect(m);
    IDirect3DSurface8_Release(m);
    return rb;
}
static const DWORD *pull_tex(IDirect3DTexture8 *t) { return pull(level_of(t, 0), 4); }

/* ---- drawing; positions are pixels, pixel centres are at whole numbers ---- */
typedef struct { float x, y, z, w; DWORD c, s; float u, v, u2, v2; } ffv;
#define FF_FVF (D3DFVF_XYZRHW | D3DFVF_DIFFUSE | D3DFVF_SPECULAR | D3DFVF_TEX2)
static void rect(float x0, float y0, float x1, float y1, float z, DWORD c)
{
    ffv v[4];
    for (int i = 0; i < 4; i++) {
        float u = (float)(i & 1), w = (float)(i >> 1);
        v[i] = (ffv){ x0 + u * (x1 - x0) - 0.5f, y0 + w * (y1 - y0) - 0.5f, z, 1, c, 0, u, w, u, w };
    }
    D(SetVertexShader, FF_FVF);
    GO(DrawPrimitiveUP, D3DPT_TRIANGLESTRIP, 2, v, sizeof(*v));
}
/* A quad over the target of w x h pixels with 4 sets of texture coordinates: t, the same for every vertex, or NULL: 0 to su and 0 to sv. */
static void wide(UINT w, UINT h, const float (*t)[4], float su, float sv, DWORD c, DWORD s)
{
    struct { float p[4]; DWORD c, s; float t[4][4]; } v[4];
    for (int i = 0; i < 4; i++) {
        float x = (float)(i & 1), y = (float)(i >> 1);
        v[i].p[0] = x * (float)w - 0.5f; v[i].p[1] = y * (float)h - 0.5f; v[i].p[2] = 0; v[i].p[3] = 1;
        v[i].c = c;
        v[i].s = s;
        for (int k = 0; k < 4; k++) {
            if (t) memcpy(v[i].t[k], t[k], 16);
            else { v[i].t[k][0] = x * su; v[i].t[k][1] = y * sv; v[i].t[k][2] = 0; v[i].t[k][3] = 1; }
        }
    }
    D(SetVertexShader, D3DFVF_XYZRHW | D3DFVF_DIFFUSE | D3DFVF_SPECULAR | D3DFVF_TEX4 | D3DFVF_TEXCOORDSIZE4(0) | D3DFVF_TEXCOORDSIZE4(1) | D3DFVF_TEXCOORDSIZE4(2) | D3DFVF_TEXCOORDSIZE4(3));
    GO(DrawPrimitiveUP, D3DPT_TRIANGLESTRIP, 2, v, sizeof(*v));
}
static void only_arg(DWORD n, DWORD arg) { TS(n, COLOROP, D3DTOP_SELECTARG1); TS(n, COLORARG1, arg); TS(n, ALPHAOP, D3DTOP_SELECTARG1); TS(n, ALPHAARG1, arg); }
static void diffuse_only(void) { only_arg(0, D3DTA_DIFFUSE); }
static void point_filter(DWORD s) { TS(s, MINFILTER, D3DTEXF_POINT); TS(s, MAGFILTER, D3DTEXF_POINT); TS(s, MIPFILTER, D3DTEXF_NONE); TS(s, ADDRESSU, D3DTADDRESS_CLAMP); TS(s, ADDRESSV, D3DTADDRESS_CLAMP); TS(s, ADDRESSW, D3DTADDRESS_CLAMP); }
static const DWORD *show(void *tex, UINT w, UINT h, float su, float sv) /* the texture in a new target, with the filters that are set */
{
    IDirect3DTexture8 *t = target(A8, w, h);
    TEX(0, tex);
    only_arg(0, D3DTA_TEXTURE);
    wide(w, h, NULL, su, sv, ~0u, 0);
    TEX(0, NULL);
    return pull_tex(t);
}
static DWORD pack(const float c[4]) /* r, g, b, a in 0..1 to the memory of A8R8G8B8 */
{
    DWORD v = 0;
    static const int at[4] = { 16, 8, 0, 24 };
    for (int i = 0; i < 4; i++) v |= (DWORD)lrintf((c[i] < 0 ? 0 : c[i] > 1 ? 1 : c[i]) * 255) << at[i];
    return v;
}

#define CH(v, i) ((float)((v) >> (i == 0 ? 16 : i == 1 ? 8 : i == 2 ? 0 : 24) & 255) / 255)
#define ALL(name, px, n, want, tol) for (int i_ = 0; i_ < (n); i_++) COLOR(name, (px)[i_], want, tol)
/* A texture whose 4 x 4 texels tell their place, and a cube whose faces do. */
#define MAP(x, y) ARGB(255, 20 + 60 * (x), 20 + 60 * (y), 100)
#define FACE(f) ARGB(255, (f) * 40, 250 - (f) * 40, 7)
static IDirect3DTexture8 *map(void)
{
    DWORD px[16];
    for (int i = 0; i < 16; i++) px[i] = MAP(i % 4, i / 4);
    return texture_with(A8, 4, 4, px, 16, 4);
}
static IDirect3DCubeTexture8 *cube(void)
{
    IDirect3DCubeTexture8 *c;
    OK(D(CreateCubeTexture, 2, 1, 0, A8, D3DPOOL_MANAGED, &c));
    own(c);
    for (DWORD i = 0; i < 6; i++) {
        D3DLOCKED_RECT r;
        OK(IDirect3DCubeTexture8_LockRect(c, (D3DCUBEMAP_FACES)i, 0, &r, NULL, 0));
        for (UINT k = 0; k < 4; k++) ((DWORD *)((BYTE *)r.pBits + k / 2 * (UINT)r.Pitch))[k % 2] = FACE(i);
        IDirect3DCubeTexture8_UnlockRect(c, (D3DCUBEMAP_FACES)i, 0);
    }
    return c;
}
/* du = 1 and dv = -1 move the texel (0, 0) of map() to (1, 3) with m10 = 0.25, to (2, 3) with 0; (1, 2) if M01 and M10 change places. */
static void bump_matrix(DWORD s, float m10) { TS(s, BUMPENVMAT00, F(0.5f)); TS(s, BUMPENVMAT01, F(0.25f)); TS(s, BUMPENVMAT10, F(m10)); TS(s, BUMPENVMAT11, F(-0.5f)); }

/* ================================================================ checks: vertex input and shaders */
/* One triangle over a new target of 4 x 4 pixels; the first 16 bytes of each vertex become its position. */
static const DWORD *big_triangle(DWORD vs, const void *data, UINT size)
{
    static const float pos[3][4] = { { -2, 2, 0, 1 }, { 6, 2, 0, 1 }, { -2, -6, 0, 1 } };
    BYTE v[3][32] = { { 0 } };
    IDirect3DTexture8 *t = target(A8, 4, 4);
    for (int k = 0; k < 3; k++) { memcpy(v[k], pos[k], 16); memcpy(v[k] + 16, data, size); }
    diffuse_only();
    D(SetVertexShader, vs);
    GO(DrawPrimitiveUP, D3DPT_TRIANGLELIST, 1, v, 32);
    return pull_tex(t);
}
static int c_vertex_formats(void)
{
    /* an instruction of vs_1_1 can read only one constant register */
    static const DWORD code[] = { VS11, MOV, DST(RAST, 0, 15), SRC(V_, 0), MUL, DST(R_, 0, 15), SRC(V_, 7), SRC(C_, 0), ADD, DST(ATTR, 0, 15), SRC(R_, 0), SRC(C_, 1), END };
    static const float fl[4] = { 0.25f, 0.5f, 0.75f, 0.125f };
    static const DWORD col = 0x40ff8000;
    static const BYTE ub[4] = { 1, 2, 250, 4 };
    static const short s4[4] = { -50, 300, -32, 800 };
    static const struct { const char *name; DWORD type; const void *data; UINT size; float scale, add, want[4]; } T[8] = {
        { "FLOAT1", D3DVSDT_FLOAT1, fl, 4, 0.5f, 0.1f, { 0.25f, 0, 0, 1 } }, { "FLOAT2", D3DVSDT_FLOAT2, fl, 8, 0.5f, 0.1f, { 0.25f, 0.5f, 0, 1 } },
        { "FLOAT3", D3DVSDT_FLOAT3, fl, 12, 0.5f, 0.1f, { 0.25f, 0.5f, 0.75f, 1 } }, { "FLOAT4", D3DVSDT_FLOAT4, fl, 16, 0.5f, 0.1f, { 0.25f, 0.5f, 0.75f, 0.125f } },
        { "D3DCOLOR", D3DVSDT_D3DCOLOR, &col, 4, 1, 0, { 1, 128 / 255.0f, 0, 64 / 255.0f } }, { "UBYTE4", D3DVSDT_UBYTE4, ub, 4, 1 / 255.0f, 0, { 1, 2, 250, 4 } },
        { "SHORT2", D3DVSDT_SHORT2, s4, 4, 0.001f, 0.1f, { -50, 300, 0, 1 } }, { "SHORT4", D3DVSDT_SHORT4, s4, 8, 0.001f, 0.1f, { -50, 300, -32, 800 } } };
    int n = 0;
    for (UINT i = 0; i < N(T); i++) {
        const DWORD decl[] = { D3DVSD_STREAM(0), D3DVSD_REG(0, D3DVSDT_FLOAT4), D3DVSD_REG(7, T[i].type), D3DVSD_END() };
        const DWORD *g, vs = mk_vs(decl, code);
        float c[2][4], w[4];
        if (T[i].type == D3DVSDT_UBYTE4 && caps.VertexProcessingCaps & D3DVTXPCAPS_NO_VSDT_UBYTE4) continue;
        for (int k = 0; k < 4; k++) { c[0][k] = T[i].scale; c[1][k] = T[i].add; w[k] = T[i].want[k] * T[i].scale + T[i].add; }
        D(SetVertexShaderConstant, 0, c, 2);
        g = big_triangle(vs, T[i].data, T[i].size);
        ALL(T[i].name, g, 16, pack(w), 1);
        n++;
    }
    return good("%d of 8 types offered", n);
}
static int c_vertex_streams(void) /* position, color and a float pair from 3 streams, a gap, a constant in the declaration */
{
    static const float k[4] = { 0.5f, 0.25f, 1, 0.75f };
    const DWORD decl[] = { D3DVSD_STREAM(0), D3DVSD_REG(0, D3DVSDT_FLOAT4), D3DVSD_STREAM(1), D3DVSD_SKIP(1), D3DVSD_REG(5, D3DVSDT_D3DCOLOR),
                           D3DVSD_STREAM(2), D3DVSD_REG(7, D3DVSDT_FLOAT2), D3DVSD_CONST(95, 1), F(k[0]), F(k[1]), F(k[2]), F(k[3]), D3DVSD_END() };
    static const DWORD code[] = { VS11, MOV, DST(RAST, 0, 15), SRC(V_, 0), MUL, DST(R_, 0, 15), SRC(V_, 5), SRC(C_, 95), MOV, DST(ATTR, 0, 8), SRC(R_, 0),
                                  ADD, DST(ATTR, 0, 7), SRC(R_, 0), SRC(V_, 7), END };
    static const float pos[4][4] = { { -2, 2, 0, 1 }, { -2, 2, 0, 1 }, { 6, 2, 0, 1 }, { -2, -6, 0, 1 } }, uv[4][2] = { { 9, 9 }, { 0.1f, 0.2f }, { 0.1f, 0.2f }, { 0.1f, 0.2f } };
    static const DWORD col[4][3] = { { 0 }, { 7, 0xff8040c0, 9 }, { 7, 0xff8040c0, 9 }, { 7, 0xff8040c0, 9 } };
    const float w[4] = { 128 / 255.0f * 0.5f + 0.1f, 64 / 255.0f * 0.25f + 0.2f, 192 / 255.0f, 0.75f };
    IDirect3DTexture8 *t = target(A8, 4, 4);
    const DWORD *g;
    diffuse_only();
    D(SetVertexShader, mk_vs(decl, code));
    D(SetStreamSource, 0, vertices(pos, sizeof(pos)), 16);
    D(SetStreamSource, 1, vertices(col, sizeof(col)), 12);
    D(SetStreamSource, 2, vertices(uv, sizeof(uv)), 8);
    GO(DrawPrimitive, D3DPT_TRIANGLELIST, 1, 1);
    g = pull_tex(t);
    ALL("3 streams", g, 16, pack(w), 1);
    return good("3 streams, a gap, a constant in the declaration");
}
static int c_draw_calls(void)
{
    static const WORD ix[6] = { 0, 1, 2, 2, 1, 3 };
    static const DWORD ix32[6] = { 0, 1, 2, 2, 1, 3 };
    static const char *const name[7] = { "list", "strip", "fan", "indexed, base vertex", "32 bit indices", "DrawIndexedPrimitiveUP", "lines and points" };
    static const int order[3][6] = { { 0, 1, 2, 2, 1, 3 }, { 0, 1, 2, 3, 0, 0 }, { 0, 1, 3, 2, 0, 0 } };
    ffv q[4], v[8] = { { 0 } };
    for (int i = 0; i < 4; i++) q[i] = (ffv){ (i & 1 ? 5 : 2) - 0.5f, (i >> 1 ? 7 : 1) - 0.5f, 0, 1, 0xff20c040, 0, 0, 0, 0, 0 };
    diffuse_only();
    for (int k = 0; k < 7; k++) {
        IDirect3DTexture8 *t = target(A8, 8, 8);
        const DWORD *g;
        D(SetVertexShader, FF_FVF);
        if (k < 3) {
            for (int i = 0; i < 6; i++) v[i] = q[order[k][i]];
            D(SetStreamSource, 0, vertices(v, sizeof(v)), sizeof(*v));
            GO(DrawPrimitive, k == 0 ? D3DPT_TRIANGLELIST : k == 1 ? D3DPT_TRIANGLESTRIP : D3DPT_TRIANGLEFAN, 0, 2);
        } else if (k < 5) {
            if (k == 4 && caps.MaxVertexIndex <= 0xffff) continue;
            memset(v, 0, sizeof(v));
            memcpy(v + 3, q, sizeof(q)); /* the base vertex 3 belongs to SetIndices here */
            D(SetStreamSource, 0, vertices(v, sizeof(v)), sizeof(*v));
            D(SetIndices, k == 3 ? indices(ix, sizeof(ix), D3DFMT_INDEX16) : indices(ix32, sizeof(ix32), D3DFMT_INDEX32), 3);
            GO(DrawIndexedPrimitive, D3DPT_TRIANGLELIST, 0, 4, 0, 2);
        } else if (k == 5) GO(DrawIndexedPrimitiveUP, D3DPT_TRIANGLELIST, 0, 4, 2, ix, D3DFMT_INDEX16, q, sizeof(*q));
        else { /* one line along row 3 and one point */
            v[0] = q[0]; v[1] = q[0]; v[2] = q[0];
            v[0].x = 1; v[1].x = 6; v[0].y = v[1].y = 3; v[2].x = 6; v[2].y = 6;
            GO(DrawPrimitiveUP, D3DPT_LINELIST, 1, v, sizeof(*v));
            GO(DrawPrimitiveUP, D3DPT_POINTLIST, 1, v + 2, sizeof(*v));
        }
        g = pull_tex(t);
        for (int i = 0; i < 64; i++) {
            int x = i % 8, y = i / 8, in = k < 6 ? x >= 2 && x < 5 && y >= 1 && y < 7 : (y == 3 && x >= 1 && x < 6) || (x == 6 && y == 6);
            COLOR(name[k], g[i], in ? 0xff20c040 : 0, 0);
        }
    }
    return good("lists, strips, fans, lines, points, indices");
}
/* Every instruction of vs_1_1 on fixed numbers: r1 = (2, -0.5, 0.25, 4), r2 = (0.5, 3, -1, 0.25), r3 = (1, 0.5, -2, 0.125).
 * The result r0 is shown as r0 * 0.08 + 0.4. */
static int c_vs_instructions(void)
{
#define A1 SRC(R_, 1)
#define A2 SRC(R_, 2)
#define A3 SRC(R_, 3)
#define R0 DST(R_, 0, 15)
    static const DWORD decl[] = { D3DVSD_STREAM(0), D3DVSD_REG(0, D3DVSDT_FLOAT4), D3DVSD_END() };
    static const float c[14][4] = { { 2, -0.5f, 0.25f, 4 }, { 0.5f, 3, -1, 0.25f }, { 1, 0.5f, -2, 0.125f }, { 0.08f, 0.08f, 0.08f, 0.08f }, { 0.4f, 0.4f, 0.4f, 0.4f }, { 0 }, { 0 }, { 0 },
                                    { 1, 2, 0, 0 }, { 0, 1, 4, -0.5f }, { 0.5f, 0, 0, 1 }, { 1, 1, 1, 0.25f } };
    static const struct { const char *name; DWORD code[10]; float want[4]; } T[26] = {
        { "add", { ADD, R0, A1, A2, END }, { 2.5f, 2.5f, -0.75f, 4.25f } }, { "sub", { SUB, R0, A1, A2, END }, { 1.5f, -3.5f, 1.25f, 3.75f } },
        { "mul", { MUL, R0, A1, A2, END }, { 1, -1.5f, -0.25f, 1 } }, { "mad", { MAD, R0, A1, A2, A3, END }, { 2, -1, -2.25f, 1.125f } },
        { "dp3", { DP3, R0, A1, A2, END }, { -0.75f, -0.75f, -0.75f, -0.75f } }, { "dp4", { DP4, R0, A1, A2, END }, { 0.25f, 0.25f, 0.25f, 0.25f } },
        { "min", { MIN, R0, A1, A2, END }, { 0.5f, -0.5f, -1, 0.25f } }, { "max", { MAX, R0, A1, A2, END }, { 2, 3, 0.25f, 4 } },
        { "slt", { SLT, R0, A1, A2, END }, { 0, 1, 0, 0 } }, { "sge", { SGE, R0, A1, A2, END }, { 1, 0, 1, 1 } },
        { "rcp", { RCP, R0, ONE(R_, 1, 3), END }, { 0.25f, 0.25f, 0.25f, 0.25f } }, { "rsq", { RSQ, R0, ONE(R_, 1, 2), END }, { 2, 2, 2, 2 } },
        { "exp", { EXP, R0, ONE(R_, 1, 1), END }, { 0.70711f, 0.70711f, 0.70711f, 0.70711f } }, { "expp", { EXPP, R0, ONE(R_, 1, 1), END }, { 0.5f, 0.5f, 0.70711f, 1 } },
        { "log", { LOG_, R0, ONE(R_, 1, 3), END }, { 2, 2, 2, 2 } }, { "logp", { LOGP, R0, ONE(R_, 1, 2), END }, { -2, -2, -2, -2 } },
        { "lit", { LIT, R0, REG(R_, 1) | 0x080000u, END }, { 1, 2, 0.0625f, 1 } }, /* .xzxx: 2, 0.25, power 2 */
        { "lit, dark", { LIT, R0, NEG | A1, END }, { 1, 0, 0, 1 } },
        { "dst", { DST_, R0, A1, A2, END }, { 1, -1.5f, 0.25f, 0.25f } }, { "frc", { MOV, R0, A3, FRC, DST(R_, 0, 3), A1, END }, { 0, 0.5f, -2, 0.125f } },
        { "m4x4", { M4X4, R0, A1, SRC(C_, 8), END }, { 1, -1.5f, 5, 2.75f } }, { "m4x3", { MOV, R0, A3, M4X3, DST(R_, 0, 7), A1, SRC(C_, 8), END }, { 1, -1.5f, 5, 0.125f } },
        { "m3x4", { M3X4, R0, A1, SRC(C_, 8), END }, { 1, 0.5f, 1, 1.75f } }, { "m3x3", { MOV, R0, A3, M3X3, DST(R_, 0, 7), A1, SRC(C_, 8), END }, { 1, 0.5f, 1, 0.125f } },
        { "m3x2", { MOV, R0, A3, M3X2, DST(R_, 0, 3), A1, SRC(C_, 8), END }, { 1, 0.5f, -2, 0.125f } },
        { "swizzle, negate, mask", { MOV, R0, A3, MOV, DST(R_, 0, 10), NEG | REG(R_, 1) | 0x1b0000u, END }, { 1, -0.25f, -2, -2 } } };
    D(SetVertexShaderConstant, 0, c, 14);
    for (UINT i = 0; i < N(T); i++) {
        DWORD code[40] = { VS11, MOV, DST(RAST, 0, 15), SRC(V_, 0), MOV, DST(R_, 1, 15), SRC(C_, 0), MOV, DST(R_, 2, 15), SRC(C_, 1), MOV, DST(R_, 3, 15), SRC(C_, 2) };
        static const DWORD tail[] = { MUL, DST(R_, 0, 15), SRC(R_, 0), SRC(C_, 3), ADD, DST(ATTR, 0, 15), SRC(R_, 0), SRC(C_, 4), END };
        float w[4];
        const DWORD *g;
        int n = 13;
        for (int k = 0; T[i].code[k] != END; k++) code[n++] = T[i].code[k];
        memcpy(code + n, tail, sizeof(tail));
        for (int k = 0; k < 4; k++) w[k] = T[i].want[k] * 0.08f + 0.4f;
        g = big_triangle(mk_vs(decl, code), w, 4);
        ALL(T[i].name, g, 16, pack(w), 1);
    }
    return good("25 instructions and macros");
}
static int c_vs_constants(void) /* 96 pixels, each shows the constant that its vertices name in the address register */
{
    static const DWORD decl[] = { D3DVSD_STREAM(0), D3DVSD_REG(0, D3DVSDT_FLOAT4), D3DVSD_REG(7, D3DVSDT_FLOAT1), D3DVSD_END() };
    static const DWORD code[] = { VS11, MOV, DST(RAST, 0, 15), SRC(V_, 0), MOV, DST(A_, 0, 1), ONE(V_, 7, 0), MOV, DST(ATTR, 0, 15), SRC(C_, 5) | BY_A0, END };
    static struct { float p[4], ix; } v[96 * 6];
    float c[96][4], r[96][4];
    IDirect3DTexture8 *t;
    const DWORD *g;
    if (caps.MaxVertexShaderConst < 96) return bad("%lu constants", caps.MaxVertexShaderConst);
    for (int i = 0; i < 96; i++) for (int k = 0; k < 4; k++) c[i][k] = (float)((i * 37 + k * 91) % 256) / 255;
    D(SetVertexShaderConstant, 0, c, 96);
    OK(D(GetVertexShaderConstant, 0, r, 96));
    if (memcmp(c, r, sizeof(c))) return bad("GetVertexShaderConstant");
    for (int i = 0; i < 96 * 6; i++) {
        static const int q[6] = { 0, 1, 2, 2, 1, 3 };
        int x = i / 6 % 12 + (q[i % 6] & 1), y = i / 72 + (q[i % 6] >> 1);
        v[i].p[0] = ((float)x - 0.5f) / 6 - 1; v[i].p[1] = 1 - ((float)y - 0.5f) / 4; v[i].p[2] = 0; v[i].p[3] = 1;
        v[i].ix = (float)(i / 6 - 5) + 0.75f; /* mov to a0 rounds down */
    }
    t = target(A8, 12, 8);
    diffuse_only();
    D(SetVertexShader, mk_vs(decl, code));
    GO(DrawPrimitiveUP, D3DPT_TRIANGLELIST, 192, v, sizeof(*v));
    g = pull_tex(t);
    for (int i = 0; i < 96; i++) COLOR("c[a0.x + 5]", g[i], pack(c[i]), 1);
    return good("96 registers, a0.x also negative");
}

/* ---- pixel shaders: a target of 4 x 4 pixels, all with the same texture coordinates t ---- */
static const DWORD *ps_run(const DWORD *code, const float (*t)[4], DWORD c, DWORD s)
{
    IDirect3DTexture8 *r = target(A8, 4, 4);
    D(SetPixelShader, mk_ps(code));
    wide(4, 4, t, 0, 0, c, s);
    return pull_tex(r);
}
static const float ZERO[4][4] = { { 0 } };
#define T0 SRC(T_, 0)
#define T1 SRC(T_, 1)
#define C0 SRC(C_, 0)
static int c_ps_11(void)
{
    static const DWORD ca = 0xb4c86428, cb = 0x5a3c78dc, cv = 0xff8040c0, cs = 0x00201810;
    static const float k0[4] = { 0.5f, 0.25f, 0.75f, 0.5f };
    static const struct { const char *name; DWORD code[14]; } T[20] = {
        { "mov", { MOV, R0, T0, END } }, { "add", { ADD, R0, T0, T1, END } }, { "sub", { SUB, R0, T0, T1, END } }, { "mul", { MUL, R0, T0, SRC(V_, 0), END } },
        { "mad", { MAD, R0, T0, T1, C0, END } }, { "lrp", { LRP, R0, C0, T0, T1, END } }, { "dp3", { DP3, R0, T0, T1, END } },
        { "add_x2", { ADD, R0 | SHIFT(1), T0, T1, END } }, { "mul_x4", { MUL, R0 | SHIFT(2), T0, T1, END } }, { "add_d2", { ADD, R0 | SHIFT(15), T0, T1, END } },
        { "sub_sat", { SUB, R0 | SAT, T0, T1, ADD, R0, SRC(R_, 0), C0, END } }, { "1 - t0", { MOV, R0, T0 | INV, END } },
        { "-t0", { MAD, R0, T0 | NEG, T1, C0, END } }, { "t0_bias", { ADD, R0, T0 | BIAS, T1, END } }, { "t0_bx2", { MOV, R0, T0 | BX2, END } },
        { "cnd, more than half", { MOV, R0, T0, CND, R0, ONE(R_, 0, 3), T0, T1, END } }, { "cnd, less than half", { MOV, R0, T1, CND, R0, ONE(R_, 0, 3), T0, T1, END } },
        { "color and alpha together", { MUL, DST(R_, 0, 7), T0, T1, ADD | COISSUE, DST(R_, 0, 8), T0, T1, END } }, { "t1.a", { MUL, R0, T0, ONE(T_, 1, 3), END } },
        { "specular color", { ADD, R0, T0, SRC(V_, 1), END } } };
    TEX(0, texel(ca));
    TEX(1, texel(cb));
    D(SetPixelShaderConstant, 0, k0, 1);
    for (int k = 0; k < (int)N(T); k++) {
        DWORD code[24] = { PS(1), TEXLD, DST(T_, 0, 15), TEXLD, DST(T_, 1, 15) };
        float w[4], dot3 = 0;
        const DWORD *g;
        memcpy(code + 5, T[k].code, sizeof(T[k].code));
        for (int i = 0; i < 3; i++) dot3 += CH(ca, i) * CH(cb, i);
        for (int i = 0; i < 4; i++) {
            float a = CH(ca, i), b = CH(cb, i), c = k0[i];
            const float r[20] = { a, a + b, a - b, a * CH(cv, i), a * b + c, c * a + (1 - c) * b, dot3, (a + b) * 2, a * b * 4, (a + b) / 2, fmaxf(a - b, 0) + c, 1 - a, c - a * b,
                                  a - 0.5f + b, 2 * a - 1, a, b, i < 3 ? a * b : a + b, a * CH(cb, 3), a + CH(cs, i) };
            w[i] = r[k];
        }
        g = ps_run(code, ZERO, cv, cs);
        ALL(T[k].name, g, 16, pack(w), 1);
    }
    { /* 8 constants, one by one */
        float c[8][4];
        for (int i = 0; i < 8; i++) for (int k = 0; k < 4; k++) c[i][k] = (float)((i * 53 + k * 29) % 256) / 255;
        D(SetPixelShaderConstant, 0, c, 8);
        for (DWORD i = 0; i < 8; i++) {
            const DWORD code[] = { PS(1), MOV, R0, SRC(C_, i), END }, *g = ps_run(code, ZERO, 0, 0);
            ALL("constant", g, 16, pack(c[i]), 1);
        }
    }
    return good("instructions, modifiers, co-issue, 8 constants");
}
/* Texture address instructions. Stage 0 holds one texel, stages 1 and 2 a map of 4 x 4 texels, stage 3 a cube (or stage 1 with cube1). */
typedef struct { const char *name; DWORD version, code[18]; float t[4][4]; DWORD want; int bump, cube1, tol; } address;
static int run_address(const address *T, int n)
{
    /* a, r, g, b = 0.627, 0.376, 0.878, 0.125 */
    static const DWORD texel0 = 0xa060e020, bump = 0x00a0817f; /* du = 1, dv = -1, luminance 160 */
    static const WORD bump16 = 0x817f;
    static const float c0[4] = { 0, 0, -1, 1 };
    IDirect3DTexture8 *m = map(), *one = texel(texel0), *b;
    IDirect3DCubeTexture8 *cu = cube();
    for (int k = 0; k < n; k++) {
        DWORD code[20] = { T[k].version };
        const DWORD *g;
        if (T[k].bump == 2 && !offered(D3DFMT_X8L8V8U8, 0, D3DRTYPE_TEXTURE)) continue;
        b = !T[k].bump ? one : T[k].bump == 1 ? texture_with(D3DFMT_V8U8, 1, 1, &bump16, 2, 1) : texture_with(D3DFMT_X8L8V8U8, 1, 1, &bump, 4, 1);
        TEX(0, b);
        TEX(1, T[k].cube1 ? (void *)cu : (void *)m);
        TEX(2, m);
        TEX(3, cu);
        for (DWORD i = 0; i < 4; i++) point_filter(i);
        bump_matrix(1, 0.25f);
        TS(1, BUMPENVLSCALE, F(0.5f));
        TS(1, BUMPENVLOFFSET, F(0.25f));
        D(SetPixelShaderConstant, 0, c0, 1);
        memcpy(code + 1, T[k].code, sizeof(T[k].code));
        g = ps_run(code, T[k].t, 0, 0);
        ALL(T[k].name, g, 16, T[k].want, T[k].tol);
    }
    return 1;
}
#define LD(n) TEXLD, DST(T_, n, 15)
#define TO(op, n) op, DST(T_, n, 15), T0
#define SHOW(n) MOV, R0, SRC(T_, n), END
static int c_ps_11_textures(void)
{
    static const address T[12] = {
        { "texcoord", PS(1), { TEXCOORD, DST(T_, 0, 15), SHOW(0) }, { { 0.2f, 1.7f, -0.5f, 0.3f } }, 0xff33ff00, 0, 0, 1 },
        { "texreg2ar", PS(1), { LD(0), TO(TEXREG2AR, 1), SHOW(1) }, { { 0 } }, MAP(2, 1), 0, 0, 0 },
        { "texreg2gb", PS(1), { LD(0), TO(TEXREG2GB, 1), SHOW(1) }, { { 0 } }, MAP(3, 0), 0, 0, 0 },
        { "texm3x2tex", PS(1), { LD(0), TO(TEXM3X2PAD, 1), TO(TEXM3X2TEX, 2), SHOW(2) }, { { 0 }, { 1, 0, 0 }, { 0, 0, 5 } }, MAP(1, 2), 0, 0, 0 },
        { "texm3x3tex", PS(1), { LD(0), TO(TEXM3X3PAD, 1), TO(TEXM3X3PAD, 2), TO(TEXM3X3TEX, 3), SHOW(3) }, { { 0 }, { 0, 0, 1 }, { 0, -1, 0 }, { 1, 0, 0 } }, FACE(3), 0, 0, 0 },
        { "texm3x3spec", PS(1), { LD(0), TO(TEXM3X3PAD, 1), TO(TEXM3X3PAD, 2), TO(TEXM3X3SPEC, 3), C0, SHOW(3) }, { { 0 }, { 1, 0, 0 }, { 0, 0, 0 }, { -1, 0, 0 } }, FACE(0), 0, 0, 0 },
        { "texm3x3vspec", PS(1), { LD(0), TO(TEXM3X3PAD, 1), TO(TEXM3X3PAD, 2), TO(TEXM3X3VSPEC, 3), SHOW(3) }, { { 0 }, { 1, 0, 0, 1 }, { 0, 0, 0, 0 }, { -1, 0, 0, 0 } }, FACE(5), 0, 0, 0 },
        { "texbem", PS(1), { LD(0), TO(TEXBEM, 1), SHOW(1) }, { { 0 }, { 0.125f, 0.125f } }, MAP(1, 3), 1, 0, 0 },
        /* MAP(1, 3) * (160 / 255 * 0.5 + 0.25) */
        { "texbeml", PS(1), { LD(0), TO(TEXBEML, 1), SHOW(1) }, { { 0 }, { 0.125f, 0.125f } }, 0x902d7138, 2, 0, 1 },
        { "texkill, not killed", PS(1), { LD(0), TEXKILL, DST(T_, 1, 15), SHOW(0) }, { { 0 }, { 0.1f, 0, 0.1f } }, 0xa060e020, 0, 0, 0 },
        { "texkill x", PS(1), { LD(0), TEXKILL, DST(T_, 1, 15), SHOW(0) }, { { 0 }, { -0.1f, 0.1f, 0.1f } }, 0, 0, 0, 0 },
        { "texkill z", PS(1), { LD(0), TEXKILL, DST(T_, 1, 15), SHOW(0) }, { { 0 }, { 0.1f, 0.1f, -0.1f } }, 0, 0, 0, 0 } };
    if (!offered(D3DFMT_V8U8, 0, D3DRTYPE_TEXTURE)) return bad("V8U8 is not offered");
    if (!run_address(T, N(T))) return FAIL;
    return good("coordinates, kill, bump, matrices, reflection");
}
/* A quad at depth 0.9 with a shader that writes the depth 0.5: seen in front of 0.6, not seen in front of 0.4. */
static int depth_shader(const DWORD *code, const float (*t)[4])
{
    static const DWORD one = 0xa060e020;
    DWORD ps = mk_ps(code);
    for (int k = 0; k < 2; k++) {
        IDirect3DTexture8 *r = target(A8, 4, 4);
        const DWORD *g;
        depth(D3DFMT_D24S8, 4, 4, k ? 0.4f : 0.6f, 0);
        RS(ZENABLE, TRUE);
        RS(ZFUNC, D3DCMP_LESS);
        TEX(0, texture_with(A8, 1, 1, &one, 4, 1));
        D(SetPixelShader, ps);
        wide(4, 4, t, 0, 0, 0, 0);
        g = pull_tex(r);
        ALL(k ? "depth 0.5 behind 0.4" : "depth 0.5 before 0.6", g, 16, k ? 0 : one, 0);
    }
    return 1;
}
static int c_ps_13(void)
{
    static const float dot[4] = { 0.5f * 96 / 255 + 0.25f * 224 / 255 + 32 / 255.0f, 0, 0, 0 };
    static const DWORD m3x2depth[] = { PS(3), LD(0), TO(TEXM3X2PAD, 1), TO(TEXM3X2DEPTH, 2), MOV, R0, T0, END };
    static const float td[4][4] = { { 0 }, { 0.5f, 0, 0 }, { 1, 0, 0 } };
    static const float k0[4] = { 0.5f, 0.25f, 0.75f, 0.5f };
    const float all[4] = { dot[0], dot[0], dot[0], dot[0] }, m3[4] = { 96 / 255.0f, 224 / 255.0f, 128 / 255.0f, 1 };
    const float four = CH(0xb4c86428, 0) * 0.5f + CH(0xb4c86428, 1) * 0.25f + CH(0xb4c86428, 2) * 0.75f + CH(0xb4c86428, 3) * 0.5f, d4[4] = { four, four, four, four };
    const address T[4] = {
        { "texreg2rgb", PS(2), { LD(0), TO(TEXREG2RGB, 1), SHOW(1) }, { { 0 } }, FACE(2), 0, 1, 0 },
        { "texdp3", PS(2), { LD(0), TO(TEXDP3, 1), SHOW(1) }, { { 0 }, { 0.5f, 0.25f, 1 } }, pack(all), 0, 0, 1 },
        { "texdp3tex", PS(2), { LD(0), TO(TEXDP3TEX, 1), SHOW(1) }, { { 0 }, { 0.5f, 0.25f, 1 } }, MAP(2, 0), 0, 0, 0 },
        { "texm3x3", PS(2), { LD(0), TO(TEXM3X3PAD, 1), TO(TEXM3X3PAD, 2), TO(TEXM3X3, 3), SHOW(3) }, { { 0 }, { 1, 0, 0 }, { 0, 1, 0 }, { 1, 0, 1 } }, pack(m3), 0, 0, 1 } };
    static const DWORD cmp[] = { PS(2), LD(0), LD(1), MOV, R0, T0 | BIAS, CMP, R0, SRC(R_, 0), T0, T1, END };
    static const DWORD dp4[] = { PS(2), LD(0), DP4, R0, T0, C0, END };
    const DWORD *g;
    if ((caps.PixelShaderVersion & 0xffff) < 0x103) return missing("pixel shader 1.3");
    if (!run_address(T, N(T))) return FAIL;
    TEX(0, texel(0xb4c86428));
    TEX(1, texel(0x5a3c78dc));
    D(SetPixelShaderConstant, 0, k0, 1);
    g = ps_run(cmp, ZERO, 0, 0);
    ALL("cmp", g, 16, 0xb4c878dc, 0);
    g = ps_run(dp4, ZERO, 0, 0);
    ALL("dp4", g, 16, pack(d4), 1);
    if (!depth_shader(m3x2depth, td)) return FAIL;
    return good("cmp, dp4, texdp3, texm3x3, texreg2rgb, depth");
}
static int c_ps_14(void)
{
#define L4(r, t) TEXLD, DST(R_, r, 15), XYZ(T_, t)
#define SHOW4(n) MOV, R0, SRC(R_, n), END
    static const address T[9] = {
        { "dependent read", PS(4), { L4(0, 0), PHASE, TEXLD, DST(R_, 1, 15), XYZ(R_, 0), SHOW4(1) }, { { 0 } }, MAP(1, 3), 0, 0, 0 },
        { "texcrd", PS(4), { TEXCOORD, DST(R_, 0, 7), XYZ(T_, 0), MOV, DST(R_, 0, 8), SRC(C_, 0), END }, { { 0.2f, 0.9f, 0.4f, 0 } }, 0xff33e666, 0, 0, 1 },
        { "divide by z", PS(4), { TEXLD, DST(R_, 1, 15), XYZ(T_, 1) | DZ, SHOW4(1) }, { { 0 }, { 1.25f, 0.75f, 2, 1 } }, MAP(2, 1), 0, 0, 0 },
        { "divide by w", PS(4), { TEXLD, DST(R_, 1, 15), XYW(T_, 1) | DW_, SHOW4(1) }, { { 0 }, { 0.75f, 1.25f, 0, 2 } }, MAP(1, 2), 0, 0, 0 },
        { "bem", PS(4), { L4(0, 0), TEXCOORD, DST(R_, 1, 7), XYZ(T_, 1), BEM, DST(R_, 1, 3), SRC(R_, 1), SRC(R_, 0), PHASE, TEXLD, DST(R_, 1, 15), XYZ(R_, 1), SHOW4(1) },
          { { 0 }, { 0.125f, 0.125f } }, MAP(1, 3), 1, 0, 0 },
        { "cnd per channel", PS(4), { L4(0, 0), CND, R0, SRC(R_, 0), SRC(R_, 0) | INV, SRC(R_, 0), END }, { { 0 } }, 0x5f601f20, 0, 0, 1 },
        { "one channel", PS(4), { L4(0, 0), MUL, R0, ONE(R_, 0, 0), ONE(R_, 0, 1), END }, { { 0 } }, 0x54545454, 0, 0, 1 },
        { "x8", PS(4), { L4(0, 0), MUL, R0 | SHIFT(3), ONE(R_, 0, 2), ONE(R_, 0, 2), END }, { { 0 } }, 0x20202020, 0, 0, 1 },
        { "texkill of r", PS(4), { L4(0, 0), TEXCOORD, DST(R_, 1, 7), XYZ(T_, 1), PHASE, TEXKILL, DST(R_, 1, 15), L4(2, 0), SHOW4(2) }, { { 0 }, { 0.1f, -0.1f, 0.1f } }, 0, 0, 0, 0 } };
    static const DWORD deep[] = { PS(4), TEXCOORD, DST(R_, 5, 7), XYZ(T_, 1), PHASE, TEXDEPTH, DST(R_, 5, 15), L4(0, 0), MOV, R0, SRC(R_, 0), END };
    static const float td[4][4] = { { 0 }, { 0.375f, 0.75f, 0 } };
    if ((caps.PixelShaderVersion & 0xffff) < 0x104) return missing("pixel shader 1.4");
    if (!run_address(T, N(T))) return FAIL;
    if (!depth_shader(deep, td)) return FAIL;
    return good("two phases, dependent read, bem, projection, depth");
}

static int c_transform_light(void)
{
    struct { float p[3], n[3]; } v[4];
    D3DMATRIX m = { { { 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1 } } }, w = m;
    D3DMATERIAL8 mt = { .Diffuse = { 0.5f, 1, 0.25f, 1 }, .Ambient = { 1, 0.5f, 0, 1 }, .Emissive = { 0, 0, 0.1f, 0 } };
    D3DLIGHT8 a = { .Type = D3DLIGHT_DIRECTIONAL, .Diffuse = { 1, 0.8f, 0.6f, 1 }, .Direction = { 0, 0, 1 } };
    D3DLIGHT8 b = { .Type = D3DLIGHT_POINT, .Diffuse = { 0.5f, 0, 1, 1 }, .Position = { 0, 0, -2 }, .Range = 100, .Attenuation0 = 2 };
    IDirect3DTexture8 *t = target(A8, 8, 8);
    const DWORD *g;
    const float n[3] = { 0.6f, 0, -0.8f };
    for (int i = 0; i < 4; i++) { /* a unit square, moved and scaled over the left half */
        v[i].p[0] = (float)(i & 1); v[i].p[1] = (float)(i >> 1); v[i].p[2] = 0;
        memcpy(v[i].n, n, 12);
    }
    w._11 = 1; w._22 = -2; w._41 = -1.125f; w._42 = 1.125f; w._43 = 0;
    D(SetTransform, D3DTS_WORLD, &w);
    D(SetTransform, D3DTS_VIEW, &m);
    D(SetTransform, D3DTS_PROJECTION, &m);
    D(SetMaterial, &mt);
    RS(COLORVERTEX, FALSE);
    D(SetLight, 0, &a);
    D(LightEnable, 0, TRUE);
    RS(LIGHTING, TRUE);
    RS(AMBIENT, 0xff336699);
    RS(NORMALIZENORMALS, TRUE);
    RS(CULLMODE, D3DCULL_NONE);
    w = m;
    diffuse_only();
    D(SetVertexShader, D3DFVF_XYZ | D3DFVF_NORMAL);
    GO(DrawPrimitiveUP, D3DPT_TRIANGLESTRIP, 2, v, sizeof(*v));
    g = pull_tex(t);
    {
        const float c[4] = { 0.5f * 0.8f + 0.2f, 0.8f * 0.8f + 0.4f * 0.5f, 0.25f * 0.6f * 0.8f + 0.1f, 1 };
        for (int i = 0; i < 64; i++) COLOR("directional light", g[i], i % 8 < 4 ? pack(c) : 0, 1);
    }
    /* a point light on the axis above a small square, normal to the light, attenuation 1 / 2 */
    for (int i = 0; i < 4; i++) { v[i].p[0] = (float)(i & 1) * 0.002f - 0.001f; v[i].p[1] = (float)(i >> 1) * 0.002f - 0.001f; v[i].n[0] = 0; v[i].n[2] = -1; }
    m._11 = m._22 = 1200;
    D(SetTransform, D3DTS_WORLD, &w);
    D(SetTransform, D3DTS_PROJECTION, &m);
    D(SetLight, 0, &b);
    t = target(A8, 8, 8);
    GO(DrawPrimitiveUP, D3DPT_TRIANGLESTRIP, 2, v, sizeof(*v));
    g = pull_tex(t);
    {
        const float c[4] = { 0.5f * 0.25f + 0.2f, 0.2f, 0.25f * 0.5f + 0.1f, 1 };
        for (int i = 0; i < 64; i++) COLOR("point light", g[i], pack(c), 1);
    }
    /* a spot light 30 degrees beside the axis, cones of 40 and 80 degrees; then the highlight of a directional light */
    t = target(A8, 8, 8);
    {
        const D3DLIGHT8 s = { .Type = D3DLIGHT_SPOT, .Diffuse = { 1, 1, 1, 1 }, .Position = { 0.57735f, 0, -1 }, .Direction = { 0, 0, 1 }, .Range = 100, .Falloff = 1,
                              .Attenuation0 = 1, .Theta = 0.698132f, .Phi = 1.396263f };
        const float f = (0.866025f - 0.766044f) / (0.939693f - 0.766044f) * 0.866025f, c[4] = { 0.5f * f + 0.2f, f + 0.2f, 0.25f * f + 0.1f, 1 };
        D(SetLight, 0, &s);
        GO(DrawPrimitiveUP, D3DPT_TRIANGLESTRIP, 2, v, sizeof(*v));
        g = pull_tex(t);
        ALL("spot light", g, 64, pack(c), 1);
    }
    t = target(A8, 8, 8);
    {
        const float c[4] = { 0.5f * 0.8f + 0.2f + 0.64f * 0.25f, 0.8f * 0.8f + 0.2f + 0.64f * 0.1f, 0.25f * 0.6f * 0.8f + 0.1f + 0.64f * 0.8f, 1 };
        a.Specular = (D3DCOLORVALUE){ 1, 1, 1, 1 };
        mt.Specular = (D3DCOLORVALUE){ 0.25f, 0.1f, 0.8f, 0 };
        mt.Power = 2;
        for (int i = 0; i < 4; i++) memcpy(v[i].n, n, 12);
        D(SetMaterial, &mt);
        D(SetLight, 0, &a);
        RS(SPECULARENABLE, TRUE);
        RS(LOCALVIEWER, FALSE);
        GO(DrawPrimitiveUP, D3DPT_TRIANGLESTRIP, 2, v, sizeof(*v));
        g = pull_tex(t);
        ALL("highlight", g, 64, pack(c), 1);
    }
    D(LightEnable, 0, FALSE);
    return good("matrices, directional, point and spot light, highlight");
}
static int c_vertex_blending(void) /* a square whose vertices follow two matrices; moved by the weights */
{
    static const BYTE bone[4] = { 1, 2, 0, 0 };
    struct { float p[3], w; BYTE i[4]; } v[4];
    D3DMATRIX m = UNIT;
    if (caps.MaxVertexBlendMatrices < 2) return missing("%lu matrices", caps.MaxVertexBlendMatrices);
    m._22 = -2; m._41 = -1.125f; m._42 = 1.125f; /* the left half of the target */
    only_arg(0, D3DTA_TFACTOR);
    RS(TEXTUREFACTOR, 0xff40c020);
    RS(LIGHTING, FALSE);
    RS(CULLMODE, D3DCULL_NONE);
    RS(VERTEXBLEND, D3DVBF_1WEIGHTS);
    for (int k = 0; k < 2; k++) { /* half of a move by 4 pixels; three quarters of it with matrix numbers in the vertex */
        IDirect3DTexture8 *t = target(A8, 8, 8);
        const DWORD *g;
        D3DMATRIX moved = m;
        if (k && caps.MaxVertexBlendMatrixIndex < 2) return good("2 matrices, no matrix numbers");
        moved._41 += 1;
        for (int i = 0; i < 4; i++) {
            v[i].p[0] = (float)(i & 1); v[i].p[1] = (float)(i >> 1); v[i].p[2] = 0;
            v[i].w = k ? 0.25f : 0.5f;
            memcpy(v[i].i, bone, 4);
        }
        D(SetTransform, D3DTS_WORLDMATRIX(k), &m);
        D(SetTransform, D3DTS_WORLDMATRIX(k + 1), &moved);
        RS(INDEXEDVERTEXBLENDENABLE, (DWORD)k);
        if (k) {
            D(SetVertexShader, D3DFVF_XYZB2 | D3DFVF_LASTBETA_UBYTE4);
            GO(DrawPrimitiveUP, D3DPT_TRIANGLESTRIP, 2, v, sizeof(*v));
        } else {
            float q[4][4];
            for (int i = 0; i < 4; i++) memcpy(q[i], &v[i], 16);
            D(SetVertexShader, D3DFVF_XYZB1);
            GO(DrawPrimitiveUP, D3DPT_TRIANGLESTRIP, 2, q, 16);
        }
        g = pull_tex(t);
        for (int i = 0; i < 64; i++) COLOR(k ? "matrix numbers" : "weights", g[i], i % 8 >= 2 + k && i % 8 < 6 + k ? 0xff40c020 : 0, 0);
    }
    return good("weights, matrix numbers in the vertex");
}
static int c_texture_stages(void)
{
    static const DWORD ta = 0x80c04020, tb = 0x4020a0f0, df = 0xc0804060, tf = 0x60305070;
    static const struct { const char *name; D3DTEXTUREOP op; } T[20] = { { "MODULATE", D3DTOP_MODULATE }, { "MODULATE2X", D3DTOP_MODULATE2X },
        { "MODULATE4X", D3DTOP_MODULATE4X }, { "ADD", D3DTOP_ADD }, { "ADDSIGNED", D3DTOP_ADDSIGNED }, { "ADDSIGNED2X", D3DTOP_ADDSIGNED2X },
        { "SUBTRACT", D3DTOP_SUBTRACT }, { "ADDSMOOTH", D3DTOP_ADDSMOOTH }, { "BLENDDIFFUSEALPHA", D3DTOP_BLENDDIFFUSEALPHA },
        { "BLENDFACTORALPHA", D3DTOP_BLENDFACTORALPHA }, { "BLENDCURRENTALPHA", D3DTOP_BLENDCURRENTALPHA }, { "DOTPRODUCT3", D3DTOP_DOTPRODUCT3 },
        { "MULTIPLYADD", D3DTOP_MULTIPLYADD }, { "LERP", D3DTOP_LERP }, { "BLENDTEXTUREALPHA", D3DTOP_BLENDTEXTUREALPHA },
        { "BLENDTEXTUREALPHAPM", D3DTOP_BLENDTEXTUREALPHAPM }, { "MODULATEALPHA_ADDCOLOR", D3DTOP_MODULATEALPHA_ADDCOLOR },
        { "MODULATECOLOR_ADDALPHA", D3DTOP_MODULATECOLOR_ADDALPHA }, { "MODULATEINVALPHA_ADDCOLOR", D3DTOP_MODULATEINVALPHA_ADDCOLOR },
        { "MODULATEINVCOLOR_ADDALPHA", D3DTOP_MODULATEINVCOLOR_ADDALPHA } };
    if (caps.MaxTextureBlendStages < 8 || caps.MaxSimultaneousTextures < 8) return bad("%lu stages, %lu textures", caps.MaxTextureBlendStages, caps.MaxSimultaneousTextures);
    TEX(0, texel(ta));
    TEX(1, texel(tb));
    point_filter(0);
    point_filter(1);
    RS(TEXTUREFACTOR, tf);
    TS(0, COLOROP, D3DTOP_SELECTARG1); TS(0, COLORARG1, D3DTA_TEXTURE); TS(0, ALPHAOP, D3DTOP_SELECTARG1); TS(0, ALPHAARG1, D3DTA_TEXTURE);
    TS(1, COLORARG1, D3DTA_TEXTURE); TS(1, COLORARG2, D3DTA_CURRENT); TS(1, COLORARG0, D3DTA_TFACTOR);
    TS(1, ALPHAOP, D3DTOP_MODULATE); TS(1, ALPHAARG1, D3DTA_TEXTURE); TS(1, ALPHAARG2, D3DTA_DIFFUSE);
    for (UINT k = 0; k < N(T); k++) {
        IDirect3DTexture8 *t = target(A8, 4, 4);
        float c[4];
        const DWORD *g;
        float dot = 0;
        for (int i = 0; i < 3; i++) dot += 4 * (CH(tb, i) - 0.5f) * (CH(ta, i) - 0.5f);
        for (int i = 0; i < 3; i++) {
            float a = CH(tb, i), b = CH(ta, i), z = CH(tf, i), aa = CH(tb, 3), s;
            switch (T[k].op) {
            case D3DTOP_MODULATE: c[i] = a * b; break;
            case D3DTOP_MODULATE2X: c[i] = a * b * 2; break;
            case D3DTOP_MODULATE4X: c[i] = a * b * 4; break;
            case D3DTOP_ADD: c[i] = a + b; break;
            case D3DTOP_ADDSIGNED: c[i] = a + b - 0.5f; break;
            case D3DTOP_ADDSIGNED2X: c[i] = (a + b - 0.5f) * 2; break;
            case D3DTOP_SUBTRACT: c[i] = a - b; break;
            case D3DTOP_ADDSMOOTH: c[i] = a + b - a * b; break;
            case D3DTOP_BLENDDIFFUSEALPHA: s = CH(df, 3); c[i] = a * s + b * (1 - s); break;
            case D3DTOP_BLENDFACTORALPHA: s = CH(tf, 3); c[i] = a * s + b * (1 - s); break;
            case D3DTOP_BLENDCURRENTALPHA: s = CH(ta, 3); c[i] = a * s + b * (1 - s); break;
            case D3DTOP_DOTPRODUCT3: c[i] = dot; break;
            case D3DTOP_BLENDTEXTUREALPHA: c[i] = a * aa + b * (1 - aa); break;
            case D3DTOP_BLENDTEXTUREALPHAPM: c[i] = a + b * (1 - aa); break;
            case D3DTOP_MODULATEALPHA_ADDCOLOR: c[i] = a + aa * b; break;
            case D3DTOP_MODULATECOLOR_ADDALPHA: c[i] = a * b + aa; break;
            case D3DTOP_MODULATEINVALPHA_ADDCOLOR: c[i] = (1 - aa) * b + a; break;
            case D3DTOP_MODULATEINVCOLOR_ADDALPHA: c[i] = (1 - a) * b + aa; break;
            case D3DTOP_MULTIPLYADD: c[i] = z + a * b; break;
            default: c[i] = z * a + (1 - z) * b; break;
            }
        }
        c[3] = T[k].op == D3DTOP_DOTPRODUCT3 ? dot : CH(tb, 3) * CH(df, 3);
        TS(1, COLOROP, T[k].op);
        rect(0, 0, 4, 4, 0, df);
        g = pull_tex(t);
        for (int i = 0; i < 16; i++) COLOR(T[k].name, g[i], pack(c), 1);
    }
    { /* 1 - texture 0 into the second register, the alpha of texture 1 as a color, then their sum */
        IDirect3DTexture8 *t = target(A8, 4, 4);
        float c[4];
        const DWORD *g;
        for (int i = 0; i < 3; i++) c[i] = 1 - CH(ta, i) + CH(tb, 3);
        c[3] = CH(tb, 3);
        TS(0, COLORARG1, D3DTA_TEXTURE | D3DTA_COMPLEMENT); TS(0, RESULTARG, D3DTA_TEMP);
        TS(1, COLOROP, D3DTOP_SELECTARG1); TS(1, COLORARG1, D3DTA_TEXTURE | D3DTA_ALPHAREPLICATE); TS(1, ALPHAOP, D3DTOP_SELECTARG1);
        TS(2, COLOROP, D3DTOP_ADD); TS(2, COLORARG1, D3DTA_TEMP); TS(2, COLORARG2, D3DTA_CURRENT); TS(2, ALPHAOP, D3DTOP_SELECTARG1); TS(2, ALPHAARG1, D3DTA_CURRENT);
        rect(0, 0, 4, 4, 0, df);
        g = pull_tex(t);
        ALL("complement, alpha, TEMP", g, 16, pack(c), 1);
        TS(0, RESULTARG, D3DTA_CURRENT);
    }
    { /* the sum of 8 textures, each with its own coordinates 0 to 1 */
        IDirect3DTexture8 *t = target(A8, 4, 4);
        const DWORD *g;
        for (DWORD i = 0; i < 8; i++) {
            TEX(i, texel(ARGB(255, 10 + i, 20, 5 * i)));
            TS(i, COLOROP, i ? D3DTOP_ADD : D3DTOP_SELECTARG1); TS(i, COLORARG1, D3DTA_TEXTURE); TS(i, COLORARG2, D3DTA_CURRENT);
            TS(i, ALPHAOP, D3DTOP_SELECTARG1); TS(i, ALPHAARG1, D3DTA_TEXTURE);
            TS(i, TEXCOORDINDEX, i & 1);
        }
        rect(0, 0, 4, 4, 0, df);
        g = pull_tex(t);
        ALL("8 textures", g, 16, ARGB(255, 108, 160, 140), 1);
    }
    return good("20 operations, argument modifiers, 8 textures");
}
/* The fixed function: stage 0 moves the coordinates of stage 1 and, with X8L8V8U8, changes its brightness. */
static const DWORD *bump_stages(int luminance)
{
    static const WORD b16 = 0x817f;
    static const DWORD b32 = 0x00a0817f;
    static const float t[4][4] = { { 0 }, { 0.125f, 0.125f } };
    IDirect3DTexture8 *r = target(A8, 4, 4);
    TEX(0, luminance ? texture_with(D3DFMT_X8L8V8U8, 1, 1, &b32, 4, 1) : texture_with(D3DFMT_V8U8, 1, 1, &b16, 2, 1));
    TEX(1, map());
    point_filter(0);
    point_filter(1);
    bump_matrix(0, 0);
    TS(0, BUMPENVLSCALE, F(0.5f));
    TS(0, BUMPENVLOFFSET, F(0.25f));
    TS(0, COLOROP, luminance ? D3DTOP_BUMPENVMAPLUMINANCE : D3DTOP_BUMPENVMAP); TS(0, COLORARG1, D3DTA_TEXTURE); TS(0, COLORARG2, D3DTA_CURRENT);
    TS(0, ALPHAOP, D3DTOP_SELECTARG1); TS(0, ALPHAARG1, D3DTA_CURRENT);
    only_arg(1, D3DTA_TEXTURE);
    TS(1, ALPHAARG1, D3DTA_DIFFUSE);
    wide(4, 4, t, 0, 0, ~0u, 0);
    return pull_tex(r);
}
static int c_bump_stages(void)
{
    const DWORD *g;
    if (!offered(D3DFMT_V8U8, 0, D3DRTYPE_TEXTURE) || !(caps.TextureOpCaps & D3DTEXOPCAPS_BUMPENVMAP)) return missing("BUMPENVMAP with V8U8");
    g = bump_stages(0);
    ALL("moved", g, 16, MAP(2, 3), 0);
    return good("V8U8 moves the next texture");
}
static int c_bump_luminance(void)
{
    const DWORD *g;
    if (!offered(D3DFMT_X8L8V8U8, 0, D3DRTYPE_TEXTURE) || !(caps.TextureOpCaps & D3DTEXOPCAPS_BUMPENVMAPLUMINANCE)) return missing("BUMPENVMAPLUMINANCE with X8L8V8U8");
    g = bump_stages(1);
    /* sampleTexture() in d3d9_fixed_function_frag.glsl hides previousStageColorOp with a second variable of this name */
    if (g[0] == MAP(2, 3)) return bad("moved, but not darker: known fault in DXVK 3.2.1");
    ALL("darker", g, 16, 0xff4f7138, 1); /* MAP(2, 3) * (160 / 255 * 0.5 + 0.25) */
    return good("X8L8V8U8 changes the brightness of the next texture");
}
static int c_bump_matrix(void) /* texbem and bem with a matrix that is not symmetric */
{
    static const DWORD bem[2][19] = { { PS(1), LD(0), TO(TEXBEM, 1), SHOW(1) },
        { PS(4), L4(0, 0), TEXCOORD, DST(R_, 1, 7), XYZ(T_, 1), BEM, DST(R_, 1, 3), SRC(R_, 1), SRC(R_, 0), PHASE, TEXLD, DST(R_, 1, 15), XYZ(R_, 1), SHOW4(1) } };
    static const float t[4][4] = { { 0 }, { 0.125f, 0.125f } };
    static const WORD b16 = 0x817f;
    TEX(0, texture_with(D3DFMT_V8U8, 1, 1, &b16, 2, 1));
    TEX(1, map());
    point_filter(0);
    point_filter(1);
    bump_matrix(1, 0);
    for (int k = 0; k < 2; k++) {
        const DWORD *g = ps_run(bem[k], t, 0, 0);
        /* applyBumpMapping() in sm3_converter.cpp takes the rows that DXVK stores (M00, M10) for columns */
        if (g[0] == MAP(1, 2)) return bad("%s: M01 and M10 change places: known fault in DXVK 3.2.1", k ? "bem" : "texbem");
        ALL(k ? "bem" : "texbem", g, 16, MAP(2, 3), 0);
    }
    return good("texbem and bem");
}
static int c_texture_coordinates(void) /* made by the fixed function and changed by a texture matrix */
{
    static const char *const name[6] = { "camera position", "projected", "texture matrix", "camera normal", "reflection", "second set" };
    struct { float p[3], n[3], t[3], t2[2]; } v[4];
    RS(LIGHTING, FALSE);
    RS(CULLMODE, D3DCULL_NONE);
    for (int k = 0; k < 6; k++) {
        IDirect3DTexture8 *t = target(A8, 4, 4);
        D3DMATRIX m = UNIT, p = UNIT;
        const DWORD *g;
        for (int i = 0; i < 4; i++) {
            float x = (float)(i & 1), y = (float)(i >> 1), q = k == 1 ? 2 : 1;
            v[i].p[0] = x * 2 - 1.25f; v[i].p[1] = 1.25f - y * 2; v[i].p[2] = k == 4 ? 10 : 0;
            v[i].n[0] = k == 4 ? 0.70711f : 0; v[i].n[1] = 0; v[i].n[2] = k == 4 ? -0.70711f : -1;
            v[i].t[0] = k == 5 ? 9 : x * q; v[i].t[1] = y * q; v[i].t[2] = q;
            v[i].t2[0] = x; v[i].t2[1] = y;
        }
        if (k == 0) { m._11 = 0.5f; m._22 = -0.5f; m._41 = m._42 = 0.625f; }
        if (k == 2) m._31 = 0.25f; /* two coordinates come in, so the third row moves them */
        p._33 = 0.05f;
        D(SetTransform, D3DTS_PROJECTION, &p);
        D(SetTransform, D3DTS_TEXTURE0, &m);
        TEX(0, k == 3 || k == 4 ? (void *)cube() : (void *)map());
        point_filter(0);
        TS(0, ADDRESSU, D3DTADDRESS_WRAP);
        only_arg(0, D3DTA_TEXTURE);
        TS(0, TEXCOORDINDEX, k == 0 ? D3DTSS_TCI_CAMERASPACEPOSITION : k == 3 ? D3DTSS_TCI_CAMERASPACENORMAL : k == 4 ? D3DTSS_TCI_CAMERASPACEREFLECTIONVECTOR : k == 5);
        TS(0, TEXTURETRANSFORMFLAGS, k == 1 ? D3DTTFF_COUNT3 | D3DTTFF_PROJECTED : k == 3 || k == 4 ? D3DTTFF_COUNT3 : k == 5 ? D3DTTFF_DISABLE : D3DTTFF_COUNT2);
        if (k == 2) { /* with a set of two numbers */
            float w[4][5];
            for (int i = 0; i < 4; i++) { memcpy(w[i], v[i].p, 12); memcpy(w[i] + 3, v[i].t, 8); }
            D(SetVertexShader, D3DFVF_XYZ | D3DFVF_TEX1);
            GO(DrawPrimitiveUP, D3DPT_TRIANGLESTRIP, 2, w, 20);
        } else {
            D(SetVertexShader, D3DFVF_XYZ | D3DFVF_NORMAL | D3DFVF_TEX2 | D3DFVF_TEXCOORDSIZE3(0));
            GO(DrawPrimitiveUP, D3DPT_TRIANGLESTRIP, 2, v, sizeof(*v));
        }
        g = pull_tex(t);
        for (int i = 0; i < 16; i++) COLOR(name[k], g[i], k == 3 ? FACE(5) : k == 4 ? FACE(0) : MAP((i + (k == 2)) % 4, i / 4), 0);
    }
    return good("camera position, normal, reflection, matrix, projection");
}
/* A quad over a target of 4 x 4 pixels for the fixed function, at (cx, 0, z) and as large as the projection p shows. */
static void fog_quad(const D3DMATRIX *p, float cx, float z, float size)
{
    struct { float x, y, z; DWORD c; } v[4];
    for (int i = 0; i < 4; i++) {
        v[i].x = cx + ((float)(i & 1) * 2 - 1.25f) * size;
        v[i].y = (1.25f - (float)(i >> 1) * 2) * size;
        v[i].z = z;
        v[i].c = 0xffff0000;
    }
    D(SetTransform, D3DTS_PROJECTION, p);
    D(SetVertexShader, D3DFVF_XYZ | D3DFVF_DIFFUSE);
    GO(DrawPrimitiveUP, D3DPT_TRIANGLESTRIP, 2, v, sizeof(*v));
}
/* Pixel fog uses z with an affine projection and w (the distance along the view) with a perspective one; vertex fog uses
 * the distance along the view, or the real distance with RANGEFOGENABLE. */
static int c_fog(void)
{
    static const char *const name[5] = { "linear, z", "exp, z", "exp2, z", "linear, w", "exp, w" };
    static const DWORD mode[5] = { D3DFOG_LINEAR, D3DFOG_EXP, D3DFOG_EXP2, D3DFOG_LINEAR, D3DFOG_EXP };
    const float z = 0.4f;
    const D3DMATRIX flat = { { { 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1 } } };
    const D3DMATRIX persp = { { { 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1 / 0.9f, 1, 0, 0, -0.1f / 0.9f, 0 } } }; /* near 0.1, far 1 */
    const D3DMATRIX tiny = { { { 1000, 0, 0, 0, 0, 1000, 0, 0, 0, 0, 0.1f, 0, -3000, 0, 0, 1 } } };
    diffuse_only();
    RS(LIGHTING, FALSE);
    RS(CULLMODE, D3DCULL_NONE);
    RS(FOGENABLE, TRUE);
    RS(FOGCOLOR, 0xff0000ff);
    RS(FOGSTART, F(0.2f));
    RS(FOGEND, F(0.8f));
    RS(FOGDENSITY, F(1.5f));
    for (int k = 0; k < 5; k++) {
        IDirect3DTexture8 *t = target(A8, 4, 4);
        const float f = mode[k] == D3DFOG_LINEAR ? (0.8f - z) / 0.6f : expf(k == 2 ? -z * z * 2.25f : -z * 1.5f), c[4] = { f, 0, 1 - f, 1 };
        const DWORD *g;
        if (k >= 3 && !(caps.RasterCaps & D3DPRASTERCAPS_WFOG)) break;
        RS(FOGTABLEMODE, mode[k]);
        fog_quad(k < 3 ? &flat : &persp, 0, z, k < 3 ? 1 : z);
        g = pull_tex(t);
        for (int i = 0; i < 16; i++) COLOR(name[k], g[i], pack(c), 2);
    }
    RS(FOGTABLEMODE, D3DFOG_NONE);
    RS(FOGVERTEXMODE, D3DFOG_LINEAR);
    RS(FOGSTART, F(2));
    RS(FOGEND, F(8));
    for (int k = 0; k < 2; k++) { /* at (3, 0, 4): 4 along the view, 5 away */
        IDirect3DTexture8 *t = target(A8, 4, 4);
        const float f = k ? 0.5f : 4 / 6.0f, c[4] = { f, 0, 1 - f, 1 };
        const DWORD *g;
        if (k && !(caps.RasterCaps & D3DPRASTERCAPS_FOGRANGE)) break;
        RS(RANGEFOGENABLE, (DWORD)k);
        fog_quad(&tiny, 3, 4, 0.001f);
        g = pull_tex(t);
        for (int i = 0; i < 16; i++) COLOR(k ? "vertex fog, range" : "vertex fog", g[i], pack(c), 2);
    }
    return good("pixel fog: linear, exp, exp2, z and w; vertex fog, range");
}
static int c_alpha_test(void)
{
    static const char *const name[8] = { "never", "less", "equal", "less or equal", "greater", "not equal", "greater or equal", "always" };
    diffuse_only();
    RS(ALPHATESTENABLE, TRUE);
    RS(ALPHAREF, 128);
    for (DWORD k = 0; k < 8; k++) {
        IDirect3DTexture8 *t = target(A8, 3, 1);
        const DWORD *g;
        RS(ALPHAFUNC, D3DCMP_NEVER + k);
        for (int i = 0; i < 3; i++) rect((float)i, 0, (float)i + 1, 1, 0, ARGB(127 + i, 255, 255, 255));
        g = pull_tex(t);
        for (int i = 0; i < 3; i++) COLOR(name[k], g[i], k >> i & 1 ? ARGB(127 + i, 255, 255, 255) : k == 7 ? ~0u : 0, 0);
    }
    return good("8 comparisons");
}
/* A point that covers the pixels 6 to 9 of 16 x 16; its own coordinate is 0.7, a sprite gets 0 to 1. The shader shows it. */
static const DWORD *point(const DWORD *code)
{
    static const struct { float p[4]; DWORD c; float t[2]; } v = { { 7.5f, 7.5f, 0, 1 }, ~0u, { 0.7f, 0.7f } };
    IDirect3DTexture8 *t = target(A8, 16, 16);
    RS(POINTSPRITEENABLE, TRUE);
    RS(POINTSIZE, F(4));
    D(SetPixelShader, mk_ps(code));
    D(SetVertexShader, D3DFVF_XYZRHW | D3DFVF_DIFFUSE | D3DFVF_TEX1);
    GO(DrawPrimitiveUP, D3DPT_POINTLIST, 1, &v, sizeof(v));
    return pull_tex(t);
}
static int point_right(const DWORD *g)
{
    for (int i = 0; i < 256; i++) {
        int x = i % 16 - 6, y = i / 16 - 6, in = x >= 0 && x < 4 && y >= 0 && y < 4;
        COLOR("sprite", g[i] & 0xffff00, in ? ARGB(0, 32 + 64 * x, 32 + 64 * y, 0) : 0, 2);
    }
    return 1;
}
static int c_point_sprites(void)
{
    static const DWORD px[4] = { 0xffff0000, 0xff00ff00, 0xff0000ff, 0xffffffff }, code[] = { PS(1), TEXCOORD, DST(T_, 0, 15), SHOW(0) };
    static const float eye[3] = { 0, 0, 2 };
    const D3DMATRIX p = { { { 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0.1f, 0, -0.0625f, 0.0625f, 0, 1 } } };
    IDirect3DTexture8 *t;
    const DWORD *u;
    if (caps.MaxPointSize < 64) return missing("MaxPointSize %g", caps.MaxPointSize);
    if (!point_right(point(code))) return FAIL;
    /* fixed function, size from the distance 2: 16 pixels * 0.25 * sqrt(1 / (0.25 * 2 * 2)) = 4 */
    t = target(A8, 16, 16);
    D(SetPixelShader, 0);
    TEX(0, texture_with(A8, 2, 2, px, 8, 2));
    point_filter(0);
    only_arg(0, D3DTA_TEXTURE);
    RS(LIGHTING, FALSE);
    RS(POINTSIZE, F(0.25f));
    RS(POINTSCALEENABLE, TRUE);
    RS(POINTSCALE_A, F(0));
    RS(POINTSCALE_B, F(0));
    RS(POINTSCALE_C, F(0.25f));
    D(SetTransform, D3DTS_PROJECTION, &p);
    D(SetVertexShader, D3DFVF_XYZ);
    GO(DrawPrimitiveUP, D3DPT_POINTLIST, 1, eye, 12);
    u = pull_tex(t);
    for (int i = 0; i < 256; i++) {
        int x = i % 16 - 6, y = i / 16 - 6, in = x >= 0 && x < 4 && y >= 0 && y < 4;
        WANT("size from the distance", u[i], in ? px[y / 2 * 2 + x / 2] : 0);
    }
    return good("pixel shader 1.1 and fixed function, size from the distance");
}
static int c_point_sprites_14(void)
{
    static const DWORD code[] = { PS(4), TEXCOORD, DST(R_, 0, 7), XYZ(T_, 0), MOV, DST(R_, 0, 8), SRC(C_, 0), END };
    const DWORD *g = point(code);
    /* emitTexCoordPointSpriteAdjustment() in sm3_io_map.cpp leaves out the t registers of the models 1.4 and 2 */
    if (close8(g[7 * 16 + 7] & 0xffff00, 0xb3b300, 1)) return bad("ps_1_4 gets the coordinate of the vertex: known fault in DXVK 3.2.1");
    if (!point_right(g)) return FAIL;
    return good("4 pixels wide, coordinates");
}

/* ================================================================ checks: output */
static int c_blending(void)
{
    static const float d[4] = { 0.2f, 0.4f, 0.6f, 0.8f }, s[4] = { 0.6f, 0.2f, 0.8f, 0.4f };
    static const char *const name[6] = { "source alpha", "reverse subtract", "min", "destination color", "max", "alpha saturated" };
    static const DWORD st[6][3] = { { D3DBLEND_SRCALPHA, D3DBLEND_INVSRCALPHA, D3DBLENDOP_ADD }, { D3DBLEND_ONE, D3DBLEND_ONE, D3DBLENDOP_REVSUBTRACT },
        { D3DBLEND_ONE, D3DBLEND_ONE, D3DBLENDOP_MIN }, { D3DBLEND_DESTCOLOR, D3DBLEND_ZERO, D3DBLENDOP_ADD }, { D3DBLEND_ONE, D3DBLEND_ONE, D3DBLENDOP_MAX },
        { D3DBLEND_SRCALPHASAT, D3DBLEND_ZERO, D3DBLENDOP_ADD } };
    diffuse_only();
    RS(ALPHABLENDENABLE, TRUE);
    for (int k = 0; k < 6; k++) {
        IDirect3DTexture8 *t = target(A8, 4, 4);
        float w[4];
        const DWORD *g;
        D(Clear, 0, NULL, D3DCLEAR_TARGET, pack(d), 1, 0);
        RS(SRCBLEND, st[k][0]);
        RS(DESTBLEND, st[k][1]);
        RS(BLENDOP, st[k][2]);
        for (int i = 0; i < 4; i++)
            w[i] = k == 0 ? s[i] * s[3] + d[i] * (1 - s[3]) : k == 1 ? d[i] - s[i] : k == 2 ? fminf(s[i], d[i]) : k == 3 ? s[i] * d[i] : k == 4 ? fmaxf(s[i], d[i]) : i == 3 ? s[3] : s[i] * fminf(s[3], 1 - d[3]);
        rect(0, 0, 4, 4, 0, pack(s));
        g = pull_tex(t);
        ALL(name[k], g, 16, pack(w), 1);
    }
    return good("6 pairs of factors, 4 operations");
}
static int c_depth_stencil(void)
{
    IDirect3DTexture8 *t = target(A8, 8, 8);
    const DWORD *g;
    depth(D3DFMT_D24S8, 8, 8, 1, 5);
    diffuse_only();
    RS(ZENABLE, TRUE);
    RS(STENCILENABLE, TRUE);
    RS(COLORWRITEENABLE, 0);
    RS(STENCILPASS, D3DSTENCILOP_INCRSAT);
    rect(0, 0, 4, 8, 0.25f, 0); /* 6 on the left */
    RS(STENCILPASS, D3DSTENCILOP_DECR);
    rect(4, 0, 8, 8, 0.5f, 0); /* 4 on the right */
    RS(STENCILZFAIL, D3DSTENCILOP_REPLACE);
    RS(STENCILPASS, D3DSTENCILOP_KEEP);
    RS(STENCILREF, 0xf9);
    RS(STENCILWRITEMASK, 0x0f);
    RS(ZWRITEENABLE, FALSE);
    rect(0, 0, 8, 8, 0.4f, 0); /* behind the left half: 9 there */
    RS(STENCILZFAIL, D3DSTENCILOP_KEEP);
    RS(COLORWRITEENABLE, 15);
    RS(ZENABLE, FALSE);
    RS(STENCILFUNC, D3DCMP_EQUAL);
    RS(STENCILREF, 9);
    rect(0, 0, 8, 8, 0, 0xffff0000);
    RS(STENCILREF, 0xf4);
    RS(STENCILMASK, 0x0f);
    rect(0, 0, 8, 8, 0, 0xff00ff00);
    g = pull_tex(t);
    for (int i = 0; i < 64; i++) WANT("stencil", g[i], i % 8 < 4 ? 0xffff0000 : 0xff00ff00);
    return good("depth test, stencil operations, masks");
}
static int c_rasterizer(void)
{
    static const float plane[4] = { 1, 0, 0, 0.125f }; /* x >= -0.125: pixel 4 and to the right */
    static const float xyz[4][3] = { { -2, 2, 0 }, { 2, 2, 0 }, { -2, -2, 0 }, { 2, -2, 0 } };
    static const D3DVIEWPORT8 view = { 2, 1, 3, 6, 0.5f, 1 };
    IDirect3DTexture8 *t = target(A8, 8, 8);
    ffv v[3] = { { -0.5f, -0.5f, 0, 1, 0xff102030, 0, 0, 0, 0, 0 }, { 15.5f, -0.5f, 0, 1, 0xffffffff, 0, 0, 0, 0, 0 }, { -0.5f, 15.5f, 0, 1, 0xff000000, 0, 0, 0, 0, 0 } };
    const DWORD *g;
    int n = 0;
    only_arg(0, D3DTA_TFACTOR);
    RS(TEXTUREFACTOR, ~0u);
    RS(LIGHTING, FALSE);
    RS(CULLMODE, D3DCULL_NONE);
    D(SetVertexShader, D3DFVF_XYZ);
    D(SetViewport, &view);
    GO(DrawPrimitiveUP, D3DPT_TRIANGLESTRIP, 2, xyz, 12);
    g = pull_tex(t);
    for (int i = 0; i < 64; i++) WANT("viewport", g[i], i % 8 >= 2 && i % 8 < 5 && i / 8 >= 1 && i / 8 < 7 ? ~0u : 0);
    t = target(A8, 8, 8);
    D(SetClipPlane, 0, plane);
    RS(CLIPPLANEENABLE, 1);
    GO(DrawPrimitiveUP, D3DPT_TRIANGLESTRIP, 2, xyz, 12);
    RS(CLIPPLANEENABLE, 0);
    g = pull_tex(t);
    for (int i = 0; i < 64; i++) WANT("clip plane", g[i], i % 8 >= 4 ? ~0u : 0);
    t = target(A8, 8, 8);
    RS(CULLMODE, D3DCULL_CW); /* the strip is clockwise */
    GO(DrawPrimitiveUP, D3DPT_TRIANGLESTRIP, 2, xyz, 12);
    g = pull_tex(t);
    for (int i = 0; i < 64; i++) WANT("culling", g[i], 0);
    RS(CULLMODE, D3DCULL_CCW);
    diffuse_only();
    RS(SHADEMODE, D3DSHADE_FLAT);
    RS(COLORWRITEENABLE, 5);
    D(SetVertexShader, FF_FVF);
    GO(DrawPrimitiveUP, D3DPT_TRIANGLELIST, 1, v, sizeof(*v));
    g = pull_tex(t);
    ALL("color of the first vertex, write mask", g, 64, 0x00100030, 0);
    RS(COLORWRITEENABLE, 15);
    depth(D3DFMT_D24S8, 8, 8, 0.5f, 0);
    RS(ZENABLE, TRUE);
    RS(ZFUNC, D3DCMP_LESS);
    rect(0, 0, 8, 8, 0.5f, 0xff808080); /* at the same depth */
    g = pull_tex(t);
    ALL("depth test", g, 64, 0x00100030, 0);
    RS(ZBIAS, 16);
    rect(0, 0, 8, 8, 0.5f, 0xff808080); /* in front with the bias */
    g = pull_tex(t);
    ALL("ZBIAS", g, 64, 0xff808080, 0);
    RS(ZENABLE, FALSE);
    t = target(A8, 16, 16);
    RS(FILLMODE, D3DFILL_WIREFRAME);
    rect(1, 1, 15, 15, 0, ~0u);
    g = pull_tex(t);
    WANT("wire frame, inside", g[4 * 16 + 5], 0);
    for (int i = 0; i < 256; i++) n += g[i] != 0;
    if (n < 40 || n > 90) return bad("wire frame of %d pixels", n);
    return good("viewport, clip plane, culling, flat, ZBIAS, wire frame");
}
/* CopyRects from 4 samples to a target with one gives the mean of the samples; Direct3D 8 has no other way but Present. */
static int c_multisample(void)
{
    IDirect3DSurface8 *m;
    ffv tri[3] = { { -0.8f, -0.8f, 0, 1, ~0u, 0, 0, 0, 0, 0 }, { 15.1f, 2.3f, 0, 1, ~0u, 0, 0, 0, 0, 0 }, { 1.7f, 15.4f, 0, 1, ~0u, 0, 0, 0, 0, 0 } };
    if (FAILED(IDirect3D8_CheckDeviceMultiSampleType(d3d, 0, D3DDEVTYPE_HAL, A8, TRUE, D3DMULTISAMPLE_4_SAMPLES))) return missing("no 4 samples");
    OK(D(CreateRenderTarget, 16, 16, A8, D3DMULTISAMPLE_4_SAMPLES, FALSE, &m));
    own(m);
    diffuse_only();
    for (int k = 0; k < 2; k++) {
        IDirect3DTexture8 *t = target(A8, 16, 16);
        const DWORD *g;
        int partial = 0;
        OK(D(SetRenderTarget, m, NULL));
        D(Clear, 0, NULL, D3DCLEAR_TARGET, 0, 1, 0);
        RS(MULTISAMPLEMASK, k ? 5 : ~0u);
        if (k) rect(0, 0, 16, 16, 0, ~0u);
        else { D(SetVertexShader, FF_FVF); GO(DrawPrimitiveUP, D3DPT_TRIANGLELIST, 1, tri, sizeof(*tri)); }
        OK(D(CopyRects, m, NULL, 0, level_of(t, 0), NULL));
        g = pull_tex(t);
        for (int i = 0; i < 256; i++) {
            int v = (int)(g[i] & 255), quarter = (v + 32) / 64;
            if (k) { ABOUT("sample mask", v, 128, 1); continue; }
            ABOUT("resolved coverage", v, quarter * 63.75, 1.5);
            partial += quarter > 0 && quarter < 4;
        }
        if (!k && partial < 8) return bad("%d partly covered pixels", partial);
    }
    return good("4 samples, resolve, sample mask");
}
static int c_clear(void)
{
    static const D3DRECT r[2] = { { 0, 0, 2, 2 }, { 5, 4, 8, 8 } };
    IDirect3DTexture8 *t = target(A8, 8, 8);
    const DWORD *g;
    depth(D3DFMT_D24S8, 8, 8, 1, 0);
    D(Clear, 0, NULL, D3DCLEAR_TARGET, 0xff102030, 1, 0);
    if (!no_draw) D(Clear, 2, r, D3DCLEAR_TARGET | D3DCLEAR_ZBUFFER, 0xff405060, 0.25f, 0);
    RS(ZENABLE, TRUE);
    diffuse_only();
    RS(COLORWRITEENABLE, 1); /* red to 255 where the depth is still 1 */
    rect(0, 0, 8, 8, 0.5f, ~0u);
    g = pull_tex(t);
    for (int i = 0; i < 64; i++) {
        int x = i % 8, y = i / 8, in = (x < 2 && y < 2) || (x >= 5 && y >= 4);
        WANT("rectangle", g[i], in ? 0xff405060 : 0xffff2030);
    }
    return good("rectangles of color and depth");
}

/* ================================================================ checks: textures and copies */
/* A direction to the face i of a cube, beside its middle. */
#define TO_FACE(i) { { i == 0 ? 1 : i == 1 ? -1 : 0.1f, i == 2 ? 1 : i == 3 ? -1 : 0.1f, i == 4 ? 1 : i == 5 ? -1 : 0.1f, 0 } }
static int cube_faces(IDirect3DCubeTexture8 *c)
{
    point_filter(0);
    for (DWORD i = 0; i < 6; i++) {
        const float at[4][4] = TO_FACE(i);
        IDirect3DTexture8 *t = target(A8, 2, 2);
        const DWORD *g;
        TEX(0, c);
        only_arg(0, D3DTA_TEXTURE);
        wide(2, 2, at, 0, 0, 0, 0);
        g = pull_tex(t);
        ALL("cube face", g, 4, FACE(i), 0);
    }
    return 1;
}
static int c_render_to_texture(void)
{
    static const float s[4] = { 0.2f, 0.4f, 0.6f, 0.8f };
    static const struct { const char *name; D3DFORMAT f; int bits[4], must; } T[6] = { { "A8R8G8B8", A8, { 8, 8, 8, 8 }, 1 }, { "X8R8G8B8", D3DFMT_X8R8G8B8, { 8, 8, 8, 0 }, 1 },
        { "R5G6B5", D3DFMT_R5G6B5, { 5, 6, 5, 0 }, 1 }, { "X1R5G5B5", D3DFMT_X1R5G5B5, { 5, 5, 5, 0 }, 0 }, { "A1R5G5B5", D3DFMT_A1R5G5B5, { 5, 5, 5, 1 }, 0 },
        { "A4R4G4B4", D3DFMT_A4R4G4B4, { 4, 4, 4, 4 }, 0 } };
    IDirect3DTexture8 *t;
    IDirect3DCubeTexture8 *c;
    const DWORD *g;
    int n = 0;
    for (int k = 0; k < 6; k++) {
        float w[4];
        if (!offered(T[k].f, D3DUSAGE_RENDERTARGET, D3DRTYPE_TEXTURE)) { if (T[k].must) return bad("%s is no target", T[k].name); continue; }
        for (int i = 0; i < 4; i++) { float m = (float)((1 << T[k].bits[i]) - 1); w[i] = T[k].bits[i] ? rintf(s[i] * m) / m : 1; }
        t = target(T[k].f, 4, 4);
        diffuse_only();
        rect(0, 0, 4, 4, 0, pack(s));
        point_filter(0);
        g = show(t, 4, 4, 1, 1);
        ALL(T[k].name, g, 16, pack(w), 1);
        n++;
    }
    /* the second level of a texture, then the faces of a cube */
    t = texture(A8, 8, 8, 2, D3DUSAGE_RENDERTARGET, D3DPOOL_DEFAULT);
    for (UINT i = 0; i < 2; i++) { OK(D(SetRenderTarget, level_of(t, i), NULL)); D(Clear, 0, NULL, D3DCLEAR_TARGET, 0, 1, 0); }
    diffuse_only();
    rect(0, 0, 4, 4, 0, 0xff2040ff);
    point_filter(0);
    TS(0, MIPFILTER, D3DTEXF_POINT);
    g = show(t, 4, 4, 1, 1);
    ALL("level 1", g, 16, 0xff2040ff, 0);
    OK(D(CreateCubeTexture, 4, 1, D3DUSAGE_RENDERTARGET, A8, D3DPOOL_DEFAULT, &c));
    own(c);
    for (DWORD i = 0; i < 6; i++) {
        IDirect3DSurface8 *f;
        OK(IDirect3DCubeTexture8_GetCubeMapSurface(c, (D3DCUBEMAP_FACES)i, 0, &f));
        own(f);
        OK(D(SetRenderTarget, f, NULL));
        diffuse_only();
        rect(0, 0, 4, 4, 0, FACE(i));
    }
    if (!cube_faces(c)) return FAIL;
    return good("%d of 6 formats offered, a level, cube faces", n);
}
static int c_texture_formats(void)
{
    static const DWORD p8 = 0x40a06020;
    static const WORD a4l4 = 0xc6, p565 = 6 << 11 | 25 << 5 | 19, a1555 = 0xfc1f, x1555 = 0x7c1f, a4444 = 0xf08c, x4444 = 0x008c, a8l8 = 0x40c0, a8332 = 0x80e2;
    static const BYTE l8 = 200;
    static const struct { const char *name; D3DFORMAT f; UINT size; const void *px; DWORD want; int must; } T[12] = {
        { "A8R8G8B8", A8, 4, &p8, 0x40a06020, 1 }, { "X8R8G8B8", D3DFMT_X8R8G8B8, 4, &p8, 0xffa06020, 1 }, { "R5G6B5", D3DFMT_R5G6B5, 2, &p565, 0xff31659c, 1 },
        { "A1R5G5B5", D3DFMT_A1R5G5B5, 2, &a1555, 0xffff00ff, 1 }, { "X1R5G5B5", D3DFMT_X1R5G5B5, 2, &x1555, 0xffff00ff, 0 }, { "A4R4G4B4", D3DFMT_A4R4G4B4, 2, &a4444, 0xff0088cc, 1 },
        { "X4R4G4B4", D3DFMT_X4R4G4B4, 2, &x4444, 0xff0088cc, 0 }, { "L8", D3DFMT_L8, 1, &l8, 0xffc8c8c8, 0 }, { "A8", D3DFMT_A8, 1, &l8, 0xc8000000, 0 },
        { "A8L8", D3DFMT_A8L8, 2, &a8l8, 0x40c0c0c0, 0 }, { "A4L4", D3DFMT_A4L4, 1, &a4l4, 0xcc666666, 0 }, { "A8R3G3B2", D3DFMT_A8R3G3B2, 2, &a8332, 0x80ff00aa, 0 } };
    int n = 0, no_alpha = 0;
    point_filter(0);
    for (UINT i = 0; i < N(T); i++) {
        const DWORD *g;
        if (!offered(T[i].f, 0, D3DRTYPE_TEXTURE)) { if (T[i].must) return bad("%s is not offered", T[i].name); continue; }
        g = show(texture_with(T[i].f, 1, 1, T[i].px, T[i].size, 1), 2, 2, 1, 1);
        if (T[i].f == D3DFMT_X4R4G4B4 && g[0] == 0x0088cc) { no_alpha = 1; continue; }
        ALL(T[i].name, g, 4, T[i].want, 1);
        n++;
    }
    if (offered(D3DFMT_P8, 0, D3DRTYPE_TEXTURE)) {
        static const BYTE ix = 77;
        PALETTEENTRY pal[256] = { { 0 } };
        const DWORD *g;
        pal[77] = (PALETTEENTRY){ 10, 90, 170, 255 };
        D(SetPaletteEntries, 0, pal);
        D(SetCurrentTexturePalette, 0);
        g = show(texture_with(D3DFMT_P8, 1, 1, &ix, 1, 1), 2, 2, 1, 1);
        ALL("P8", g, 4, 0xff0a5aaa, 0);
        n++;
    }
    /* the entry for this format in d3d9_format.cpp has no VK_COMPONENT_SWIZZLE_ONE, unlike X1R5G5B5 */
    if (no_alpha) return bad("X4R4G4B4: alpha is read from the X bits and is not 1: known fault in DXVK 3.2.1");
    return good("%d of 13 formats offered", n);
}
static int c_dxt(void)
{
    static const BYTE c[2][8] = { { 0x1f, 0xf8, 0xe0, 0x07, 0x1b, 0xe4, 0x72, 0x8d }, { 0x34, 0x12, 0x78, 0x96, 0xe4, 0x1b, 0xff, 0x55 } };
    static const BYTE a[2][8] = { { 250, 10, 0x88, 0xc6, 0xfa, 0x05, 0x39, 0x77 }, { 30, 200, 0x88, 0xc6, 0xfa, 0x77, 0x39, 0x05 } };
    static const struct { const char *name; D3DFORMAT f; } T[5] = { { "DXT1", D3DFMT_DXT1 }, { "DXT2", D3DFMT_DXT2 }, { "DXT3", D3DFMT_DXT3 },
                                                                    { "DXT4", D3DFMT_DXT4 }, { "DXT5", D3DFMT_DXT5 } };
    bc_start();
    for (int f = 0; f < 5; f++) {
        float w[2][16][4];
        BYTE b[2][16];
        UINT size = f ? 16 : 8;
        const DWORD *g;
        if (!offered(T[f].f, 0, D3DRTYPE_TEXTURE)) return bad("%s is not offered", T[f].name);
        for (int k = 0; k < 2; k++) {
            memcpy(b[k], a[k], 8);
            memcpy(b[k] + 8, c[k], 8);
            bc_color(c[k], f > 0, w[k]);
            if (f == 1 || f == 2) for (int i = 0; i < 16; i++) w[k][i][3] = (float)(a[k][i / 2] >> i % 2 * 4 & 15) / 15;
            if (f > 2) bc_alpha(a[k], 0, 3, w[k]);
        }
        point_filter(0);
        g = show(f ? texture_with(T[f].f, 8, 4, b, size * 2, 1) : texture_with(T[f].f, 8, 4, c, size * 2, 1), 8, 4, 1, 1);
        /* 1 / 255 + 3% of the distance of the end points, which is at most 1: the tolerance of the D3D10 and D3D11 rules */
        for (int i = 0; i < 128; i++) bc_value(T[f].name, 0, -1, CH(g[i / 4], i % 4), CH(pack(w[i % 32 / 16][i / 32 * 4 + i / 4 % 4]), i % 4), 9.5 / 255);
        bc_end(T[f].name, BC_COLOR);
    }
    return bc_result();
}
static int c_cube_textures(void)
{
    if (!(caps.TextureCaps & D3DPTEXTURECAPS_CUBEMAP)) return missing("cube textures");
    if (!cube_faces(cube())) return FAIL;
    return good("6 faces");
}
static int c_volume_textures(void)
{
    static const float at[2][4][4] = { { { 0.375f, 0.625f, 0.5f, 0 } }, { { 0.375f, 0.625f, 1.375f, 0 } } };
    IDirect3DVolumeTexture8 *v;
    D3DLOCKED_BOX b;
    if (!(caps.TextureCaps & D3DPTEXTURECAPS_VOLUMEMAP)) return missing("volume textures");
    OK(D(CreateVolumeTexture, 4, 4, 4, 1, 0, A8, D3DPOOL_MANAGED, &v));
    own(v);
    OK(IDirect3DVolumeTexture8_LockBox(v, 0, &b, NULL, 0));
    for (UINT i = 0; i < 64; i++) ((DWORD *)((BYTE *)b.pBits + i / 16 * (UINT)b.SlicePitch + i / 4 % 4 * (UINT)b.RowPitch))[i % 4] = ARGB(255, i / 16 * 60, i / 4 % 4 * 60, i % 4 * 60);
    IDirect3DVolumeTexture8_UnlockBox(v, 0);
    for (int k = 0; k < 2; k++) { /* half way between the slices 1 and 2; slice 1 again because of the wrap */
        IDirect3DTexture8 *t = target(A8, 4, 4);
        const DWORD *g;
        TEX(0, v);
        only_arg(0, D3DTA_TEXTURE);
        point_filter(0);
        if (!k) { TS(0, MINFILTER, D3DTEXF_LINEAR); TS(0, MAGFILTER, D3DTEXF_LINEAR); }
        TS(0, ADDRESSW, D3DTADDRESS_WRAP);
        wide(4, 4, at[k], 0, 0, 0, 0);
        g = pull_tex(t);
        ALL(k ? "wrap of the third coordinate" : "between two slices", g, 16, ARGB(255, k ? 60 : 90, 120, 60), 1);
    }
    return good("linear filter between slices, wrap");
}
static int c_samplers(void)
{
    static const DWORD px[4] = { 0xff000010, 0xff000020, 0xff000030, 0xff000040 }, border = 0xff336600;
    static const struct { D3DTEXTUREADDRESS m; const char *name; float u[4]; int want[4]; } T[5] = {
        { D3DTADDRESS_WRAP, "wrap", { 1.125f, -0.125f, 2.4f, -1.9f }, { 0, 3, 1, 0 } }, { D3DTADDRESS_MIRROR, "mirror", { 1.125f, -0.125f, 1.9f, -1.125f }, { 3, 0, 0, 3 } },
        { D3DTADDRESS_CLAMP, "clamp", { 1.125f, -0.125f, 9, 0.4f }, { 3, 0, 3, 1 } }, { D3DTADDRESS_BORDER, "border", { 1.125f, -0.125f, 0.6f, 9 }, { 4, 4, 2, 4 } },
        { D3DTADDRESS_MIRRORONCE, "mirror once", { 1.125f, -0.4f, -3, -0.9f }, { 3, 1, 3, 3 } } };
    static const DWORD cap[5] = { D3DPTADDRESSCAPS_WRAP, D3DPTADDRESSCAPS_MIRROR, D3DPTADDRESSCAPS_CLAMP, D3DPTADDRESSCAPS_BORDER, D3DPTADDRESSCAPS_MIRRORONCE };
    static const struct { const char *name; float su, sv, bias, want; DWORD max, min, mip; } L[6] = {
        { "level from the size", 1, 1, 0, 2, 0, D3DTEXF_POINT, D3DTEXF_POINT }, { "bias", 0.25f, 0.25f, 3, 3, 0, D3DTEXF_POINT, D3DTEXF_POINT },
        { "MAXMIPLEVEL", 0.25f, 0.25f, 0, 5, 5, D3DTEXF_POINT, D3DTEXF_POINT }, { "between two levels", 1.41421f, 1.41421f, 0, 2.5f, 0, D3DTEXF_LINEAR, D3DTEXF_LINEAR },
        { "no levels", 1, 1, 0, 0, 0, D3DTEXF_LINEAR, D3DTEXF_NONE }, { "anisotropy 16", 4, 0.25f, 0, 0, 0, D3DTEXF_ANISOTROPIC, D3DTEXF_LINEAR } };
    static DWORD level_px[4096];
    IDirect3DTexture8 *v = texture_with(A8, 4, 1, px, 16, 1);
    int n = 0;
    point_filter(0);
    TS(0, BORDERCOLOR, border);
    for (int k = 0; k < 5; k++) {
        if (!(caps.TextureAddressCaps & cap[k])) continue;
        TS(0, ADDRESSU, T[k].m);
        for (int i = 0; i < 4; i++) {
            const float c[4][4] = { { T[k].u[i], 0.5f, 0, 0 } };
            IDirect3DTexture8 *t = target(A8, 1, 1);
            TEX(0, v);
            only_arg(0, D3DTA_TEXTURE);
            wide(1, 1, c, 0, 0, 0, 0);
            COLOR(T[k].name, *pull_tex(t), T[k].want[i] == 4 ? border : px[T[k].want[i]], 0);
        }
        n++;
    }
    v = texture(A8, 64, 64, 7, 0, D3DPOOL_MANAGED);
    for (UINT l = 0; l < 7; l++) {
        for (int i = 0; i < 4096; i++) level_px[i] = ARGB(255, l * 40, 0, 0);
        upload(v, l, level_px, 4 * (64u >> l), 64u >> l);
    }
    for (UINT k = 0; k < N(L); k++) { /* 16 pixels: coordinates 0 to 1 are 4 texels for a pixel */
        DWORD got;
        if (L[k].min == D3DTEXF_ANISOTROPIC && caps.MaxAnisotropy < 16) continue;
        TS(0, ADDRESSU, D3DTADDRESS_WRAP); TS(0, ADDRESSV, D3DTADDRESS_WRAP);
        TS(0, MINFILTER, L[k].min); TS(0, MIPFILTER, L[k].mip);
        TS(0, MAXANISOTROPY, 16);
        TS(0, MIPMAPLODBIAS, F(L[k].bias));
        TS(0, MAXMIPLEVEL, L[k].max);
        got = show(v, 16, 16, L[k].su, L[k].sv)[8 * 16 + 8];
        if (got >> 24 != 255) return bad("nothing drawn");
        ABOUT(L[k].name, (got >> 16 & 255) / 40.0, L[k].want, k == 5 ? 1 : 0.1);
    }
    return good("%d of 5 address modes offered, levels, anisotropy", n);
}
static int c_copies(void)
{
    static const RECT r[2] = { { 2, 3, 6, 7 }, { 0, 0, 2, 1 } };
    static const POINT at[2] = { { 1, 1 }, { 6, 7 } };
    const RECT part = { 4, 0, 8, 2 };
    DWORD px[64];
    IDirect3DTexture8 *a = target(A8, 8, 8), *s = texture(A8, 8, 8, 1, 0, D3DPOOL_SYSTEMMEM), *d;
    D3DLOCKED_RECT l;
    const DWORD *g;
    for (DWORD i = 0; i < 64; i++) px[i] = ARGB(255, i * 3, 255 - i, i);
    upload(s, 0, px, 32, 8);
    D(Clear, 0, NULL, D3DCLEAR_TARGET, 0xff112233, 1, 0);
    if (!no_draw) OK(D(CopyRects, level_of(s, 0), r, 2, level_of(a, 0), at));
    g = pull_tex(a);
    for (int i = 0; i < 64; i++) {
        int x = i % 8, y = i / 8;
        WANT("CopyRects from memory", g[i], x >= 1 && x < 5 && y >= 1 && y < 5 ? px[(y + 2) * 8 + x + 1] : x >= 6 && y == 7 ? px[x - 6] : 0xff112233);
    }
    d = target(A8, 8, 8);
    if (!no_draw) OK(D(CopyRects, level_of(a, 0), r, 1, level_of(d, 0), at)); /* on the GPU */
    g = pull_tex(d);
    for (int i = 0; i < 64; i++) {
        int x = i % 8, y = i / 8, sx = x + 1, sy = y + 2;
        WANT("CopyRects of a target", g[i], x >= 1 && x < 5 && y >= 1 && y < 5 ? (sx < 5 && sy < 5 ? px[(sy + 2) * 8 + sx + 1] : 0xff112233) : 0);
    }
    point_filter(0);
    d = texture(A8, 8, 8, 1, 0, D3DPOOL_DEFAULT);
    OK(D(UpdateTexture, (IDirect3DBaseTexture8 *)s, (IDirect3DBaseTexture8 *)d));
    g = show(d, 8, 8, 1, 1);
    for (int i = 0; i < 64; i++) WANT("UpdateTexture", g[i], px[i]);
    d = texture_with(A8, 8, 8, px, 32, 8);
    show(d, 8, 8, 1, 1); /* used, then changed in one place */
    OK(IDirect3DTexture8_LockRect(d, 0, &l, &part, 0));
    for (int i = 0; i < 8; i++) ((DWORD *)((BYTE *)l.pBits + i / 4 * l.Pitch))[i % 4] = 0xff00aa00 + (DWORD)i;
    OK(IDirect3DTexture8_UnlockRect(d, 0));
    g = show(d, 8, 8, 1, 1);
    for (int i = 0; i < 64; i++) WANT("part of a managed texture", g[i], i % 8 >= 4 && i < 16 ? 0xff00aa00 + (DWORD)(i / 8 * 4 + i % 4) : px[i]);
    return good("CopyRects, UpdateTexture, lock of a part");
}
static int c_state_blocks(void)
{
    DWORD b, v = 0;
    IDirect3DTexture8 *t = target(A8, 4, 4);
    const DWORD *g;
    only_arg(0, D3DTA_TFACTOR);
    OK(D(BeginStateBlock));
    RS(COLORWRITEENABLE, 5);
    RS(TEXTUREFACTOR, ~0u);
    OK(D(EndStateBlock, &b));
    RS(TEXTUREFACTOR, 0);
    RS(COLORWRITEENABLE, 15);
    OK(D(ApplyStateBlock, b));
    D(GetRenderState, D3DRS_COLORWRITEENABLE, &v);
    if (v != 5) D(DeleteStateBlock, b);
    WANT("state after ApplyStateBlock", v, 5);
    rect(0, 0, 4, 4, 0, 0);
    RS(TEXTUREFACTOR, 0x12345678);
    OK(D(CaptureStateBlock, b));
    RS(TEXTUREFACTOR, 0);
    OK(D(ApplyStateBlock, b));
    D(GetRenderState, D3DRS_TEXTUREFACTOR, &v);
    OK(D(DeleteStateBlock, b));
    WANT("state after CaptureStateBlock", v, 0x12345678);
    g = pull_tex(t);
    ALL("drawn with the block", g, 16, 0x00ff00ff, 0);
    return good("recorded, applied, captured");
}
static int c_dynamic_buffers(void)
{
    IDirect3DVertexBuffer8 *b;
    IDirect3DTexture8 *t = target(A8, 8, 1);
    const DWORD *g;
    OK(D(CreateVertexBuffer, 8 * sizeof(ffv), D3DUSAGE_DYNAMIC | D3DUSAGE_WRITEONLY, FF_FVF, D3DPOOL_DEFAULT, &b));
    own(b);
    diffuse_only();
    D(SetVertexShader, FF_FVF);
    D(SetStreamSource, 0, b, sizeof(ffv));
    for (DWORD k = 0; k < 8; k++) { /* even: new memory, odd: the second half of it; earlier draws keep their data */
        ffv *v;
        UINT first = k & 1 ? 4 : 0;
        OK(IDirect3DVertexBuffer8_Lock(b, first * sizeof(ffv), 4 * sizeof(ffv), (BYTE **)&v, k & 1 ? D3DLOCK_NOOVERWRITE : D3DLOCK_DISCARD));
        for (int i = 0; i < 4; i++) v[i] = (ffv){ (float)k + (float)(i & 1) - 0.5f, (float)(i >> 1) - 0.5f, 0, 1, ARGB(255, k * 30, 255 - k * 30, 9), 0, 0, 0, 0, 0 };
        OK(IDirect3DVertexBuffer8_Unlock(b));
        GO(DrawPrimitive, D3DPT_TRIANGLESTRIP, first, 2);
    }
    g = pull_tex(t);
    for (DWORD k = 0; k < 8; k++) COLOR("draw", g[k], ARGB(255, k * 30, 255 - k * 30, 9), 0);
    return good("discard and no overwrite");
}
static void scene_init(void);
static int c_reset(void);

/* The first draw with a pixel shader that no pipeline had before: a driver may link such a pipeline from parts first. In later rounds
 * the pipeline is there already. No other check squares 1 - x. All cases run, so the text names every wrong one. */
static int c_new_shader(void)
{
#define SQUARE(t, n) MUL, R0, SRC(t, n) | INV, SRC(t, n) | INV, END
    static const DWORD first[] = { PS(1), SQUARE(V_, 0) }, second[] = { PS(1), SQUARE(V_, 1) };
    static const DWORD coord[] = { PS(1), TEXCOORD, DST(T_, 0, 15), SQUARE(T_, 0) }, tex[] = { PS(1), LD(0), SQUARE(T_, 0) };
    static const DWORD cv = 0x40a06020, cs = 0x8050c0f0, one = 0x7030d010;
    static const float t[4][4] = { { 0.2f, 0.6f, 0.4f, 1 } };
    const struct { const char *name; const DWORD *code; DWORD in; } T[5] = {
        { "color", first, cv }, { "flat color", first, cv }, { "second color", second, cs }, { "texture coordinate", coord, pack(t[0]) }, { "texture", tex, one } };
    char list[200] = "";
    for (int i = 0; i < 5; i++) {
        const DWORD *g;
        float w[4];
        for (int k = 0; k < 4; k++) w[k] = (1 - CH(T[i].in, k)) * (1 - CH(T[i].in, k));
        RS(SHADEMODE, i == 1 ? D3DSHADE_FLAT : D3DSHADE_GOURAUD); /* a state of the pipeline, so "flat color" is a new one too */
        TEX(0, texel(one));
        point_filter(0);
        g = ps_run(T[i].code, i == 4 ? ZERO : t, cv, cs);
        for (int k = 0; k < 16; k++) if (!close8(g[k], pack(w), 2)) {
            size_t at = strlen(list);
            snprintf(list + at, sizeof(list) - at, "%s%s (got 0x%08x, want 0x%08x)", at ? ", " : "", T[i].name, (UINT)g[k], (UINT)pack(w));
            break;
        }
    }
    return *list ? bad("wrong: %s", list) : good("5 pipelines: colors, a texture coordinate, a texture");
}
static const feature FEATURES[] = { /* names: at most 20 characters */
    { "VERTEX FORMATS", c_vertex_formats }, { "VERTEX STREAMS", c_vertex_streams }, { "DRAW CALLS", c_draw_calls }, { "VS INSTRUCTIONS", c_vs_instructions },
    { "VS CONSTANTS", c_vs_constants }, { "PIXEL SHADER 1.1", c_ps_11 }, { "PS 1.1 TEXTURE OPS", c_ps_11_textures }, { "PIXEL SHADER 1.3", c_ps_13 },
    { "PIXEL SHADER 1.4", c_ps_14 }, { "TRANSFORM AND LIGHT", c_transform_light }, { "VERTEX BLENDING", c_vertex_blending }, { "TEXTURE STAGES", c_texture_stages },
    { "BUMP MAP STAGES", c_bump_stages }, { "BUMP MAP LUMINANCE", c_bump_luminance }, { "BUMP MAP MATRIX", c_bump_matrix }, { "TEXTURE COORDINATES", c_texture_coordinates }, { "FOG", c_fog }, { "ALPHA TEST", c_alpha_test },
    { "POINT SPRITES", c_point_sprites }, { "POINT SPRITES PS 1.4", c_point_sprites_14 }, { "BLENDING", c_blending }, { "DEPTH AND STENCIL", c_depth_stencil },
    { "RASTERIZER", c_rasterizer }, { "MULTISAMPLE", c_multisample }, { "CLEAR", c_clear }, { "RENDER TO TEXTURE", c_render_to_texture },
    { "TEXTURE FORMATS", c_texture_formats }, { "DXT TEXTURES", c_dxt }, { "CUBE TEXTURES", c_cube_textures }, { "VOLUME TEXTURES", c_volume_textures },
    { "SAMPLERS", c_samplers }, { "COPIES", c_copies }, { "STATE BLOCKS", c_state_blocks }, { "DYNAMIC BUFFERS", c_dynamic_buffers },
    { "NEW PIXEL SHADER", c_new_shader },
    { "DEVICE RESET", c_reset },
};

/* ================================================================ scene */
#define BOXES 24
#define SPARKS 96
#define MIRROR 512
#define SKY 0xff24405eu
static IDirect3DTexture8 *tiles, *ripples, *glow, *mirror, *hud_tex;
static IDirect3DCubeTexture8 *env;
static IDirect3DSurface8 *mirror_rt, *mirror_ds, *main_ds;
static IDirect3DVertexBuffer8 *knot_vb, *box_vb;
static IDirect3DIndexBuffer8 *knot_ib, *box_ib;
static DWORD s_mesh, s_pool, s_shine, s_water;

/* What the knot reflects: a sky with a bright spot, a floor of tiles. */
static DWORD surroundings(v3 a)
{
    float s = powf(fmaxf(dot(a, norm(V(0.5f, 0.9f, -0.35f))), 0), 40), h = a.y;
    const float up[4] = { 0.10f + 0.35f * h + s, 0.2f + 0.45f * h + s, 0.4f + 0.5f * h + s * 0.9f, 1 };
    if (h < -0.05f) {
        int odd = ((int)floorf(a.x / h * 2) + (int)floorf(a.z / h * 2)) & 1;
        const float down[4] = { odd ? 0.05f : 0.12f, odd ? 0.25f : 0.38f, odd ? 0.32f : 0.45f, 1 };
        return pack(down);
    }
    return pack(up);
}
static void scene_init(void)
{
    static const DWORD mesh_decl[] = { D3DVSD_STREAM(0), D3DVSD_REG(0, D3DVSDT_FLOAT3), D3DVSD_REG(3, D3DVSDT_FLOAT3), D3DVSD_REG(7, D3DVSDT_FLOAT2), D3DVSD_END() };
    static const DWORD pool_decl[] = { D3DVSD_STREAM(0), D3DVSD_REG(0, D3DVSDT_FLOAT4), D3DVSD_END() };
    /* c0: view and projection, c4: world, c7: to the sun, c8: camera, c9: (0, 0.5, 1, 2), c10: ambient, c11: color.
     * oD0: light, oT0: tiles, oT1: the reflected view */
    static const DWORD mesh[] = { VS11, MOV, DST(R_, 1, 15), SRC(V_, 0), M4X3, DST(R_, 1, 7), SRC(V_, 0), SRC(C_, 4), M4X4, DST(RAST, 0, 15), SRC(R_, 1), SRC(C_, 0), M3X3, DST(R_, 0, 7), SRC(V_, 3), SRC(C_, 4),
        DP3, DST(R_, 2, 1), SRC(R_, 0), SRC(C_, 7), MAX, DST(R_, 2, 1), ONE(R_, 2, 0), ONE(C_, 9, 0), MUL, DST(R_, 3, 15), ONE(R_, 2, 0), SRC(C_, 11),
        ADD, DST(ATTR, 0, 15), SRC(R_, 3), SRC(C_, 10), ADD, DST(R_, 4, 7), SRC(R_, 1), SRC(C_, 8) | NEG, DP3, DST(R_, 5, 1), SRC(R_, 4), SRC(R_, 0),
        ADD, DST(R_, 5, 1), ONE(R_, 5, 0), ONE(R_, 5, 0), MAD, DST(TEXO, 1, 7), SRC(R_, 0), ONE(R_, 5, 0) | NEG, SRC(R_, 4), MOV, DST(TEXO, 0, 3), SRC(V_, 7), END };
    static const DWORD shine[] = { PS(1), TEXLD, DST(T_, 0, 15), TEXLD, DST(T_, 1, 15), MUL, DST(R_, 0, 15), SRC(T_, 0), SRC(V_, 0), MAD, DST(R_, 0, 7), SRC(T_, 1), SRC(C_, 0), SRC(R_, 0), END };
    /* oT0, oT2: two layers of ripples, oT1: the place in the mirror picture times w. c12: (0.5, -0.5, 0, 1), c13: (0.5, 0.5, 0, 0) */
    static const DWORD pool[] = { VS11, M4X4, DST(R_, 0, 15), SRC(V_, 0), SRC(C_, 0), MOV, DST(RAST, 0, 15), SRC(R_, 0), MUL, DST(R_, 1, 15), SRC(R_, 0), SRC(C_, 12),
        MAD, DST(TEXO, 1, 15), ONE(R_, 0, 3), SRC(C_, 13), SRC(R_, 1), MUL, DST(R_, 2, 15), REG(V_, 0) | 0x080000u, ONE(C_, 14, 3), ADD, DST(TEXO, 0, 7), SRC(R_, 2), SRC(C_, 14),
        ADD, DST(TEXO, 2, 7), SRC(R_, 2), SRC(C_, 15), END };
    /* the sum of the ripples moves the place, the mirror picture is read there */
    static const DWORD water[] = { PS(4), TEXLD, DST(R_, 0, 15), XYZ(T_, 0), TEXLD, DST(R_, 2, 15), XYZ(T_, 2), TEXCOORD, DST(R_, 1, 3), XYW(T_, 1) | DW_, TEXCOORD, DST(R_, 3, 7), XYZ(T_, 0),
        ADD, DST(R_, 0, 7) | SHIFT(15), SRC(R_, 0), SRC(R_, 2), BEM, DST(R_, 3, 3), SRC(R_, 1), SRC(R_, 0), PHASE, TEXLD, DST(R_, 1, 15), XYZ(R_, 3),
        LRP, DST(R_, 0, 7), SRC(C_, 0), SRC(R_, 1), SRC(C_, 1), MOV, DST(R_, 0, 8), SRC(C_, 1), END };
    static vertex v[KNOT_VERTS];
    static WORD ix[KNOT_INDICES];
    static DWORD px[256 * 256];
    static BYTE du[128 * 128][2];
    vertex bv[24];
    WORD bx[36];
    keep = 1;
    OK(D(CreateStateBlock, D3DSBT_ALL, &defaults));
    OK(D(GetBackBuffer, 0, D3DBACKBUFFER_TYPE_MONO, &back));
    own(back);
    knot(v, ix);
    knot_vb = vertices(v, sizeof(v));
    knot_ib = indices(ix, sizeof(ix), D3DFMT_INDEX16);
    for (int i = 0; i < 24; i++) { /* 6 faces with 4 corners */
        int f = i / 4, ax = f / 2;
        float s = f & 1 ? 1 : -1, a = i & 1 ? 1 : -1, b = i & 2 ? 1 : -1, p[3], n[3] = { 0, 0, 0 };
        p[ax] = s; p[(ax + 1) % 3] = a; p[(ax + 2) % 3] = b;
        n[ax] = s;
        memset(&bv[i], 0, sizeof(bv[i]));
        memcpy((float *)&bv[i], p, 12);
        memcpy((float *)&bv[i] + 3, n, 12);
        ((float *)&bv[i])[6] = (a + 1) / 2;
        ((float *)&bv[i])[7] = (b + 1) / 2;
    }
    for (int i = 0; i < 36; i++) { static const int q[6] = { 0, 1, 2, 2, 1, 3 }; bx[i] = (WORD)(i / 6 * 4 + q[i % 6]); }
    box_vb = vertices(bv, sizeof(bv));
    box_ib = indices(bx, sizeof(bx), D3DFMT_INDEX16);
    for (int i = 0; i < 65536; i++) px[i] = tile_texel(i % 256, i / 256, 256) | 0xff000000;
    tiles = texture(A8, 256, 256, 0, 0, D3DPOOL_MANAGED);
    for (UINT l = 0, s = 256; s; l++, s /= 2) { /* Direct3D 8 makes no levels: the mean of 2 x 2 texels */
        upload(tiles, l, px, 4 * s, s);
        for (UINT y = 0; y < s / 2; y++) for (UINT x = 0; x < s / 2; x++) {
            DWORD sum[4] = { 0 }, *q = px + 2 * y * s + 2 * x;
            for (int k = 0; k < 4; k++) sum[k] = (q[0] >> 8 * k & 255) + (q[1] >> 8 * k & 255) + (q[s] >> 8 * k & 255) + (q[s + 1] >> 8 * k & 255);
            px[y * (s / 2) + x] = ARGB(sum[3] / 4, sum[2] / 4, sum[1] / 4, sum[0] / 4);
        }
    }
    for (int i = 0; i < 128 * 128; i++) { /* the slope of a few waves */
        float x = (float)(i % 128) * 6.2831853f / 128, y = (float)(i / 128) * 6.2831853f / 128;
        float a = cosf(x * 3 + y * 2), b = cosf(y * 5 - x), c = cosf(x * 7 + y * 6);
        du[i][0] = (BYTE)(char)(int)(127 * (0.45f * a - 0.15f * b + 0.3f * c));
        du[i][1] = (BYTE)(char)(int)(127 * (0.3f * a + 0.4f * b + 0.25f * c));
    }
    ripples = texture_with(D3DFMT_V8U8, 128, 128, du, 256, 128);
    for (int i = 0; i < 1024; i++) {
        float x = ((float)(i % 32) - 15.5f) / 16, y = ((float)(i / 32) - 15.5f) / 16, a = fmaxf(1 - sqrtf(x * x + y * y), 0);
        px[i] = ARGB(255, 255 * a * a, 255 * a * a, 255 * a * a);
    }
    glow = texture_with(A8, 32, 32, px, 128, 32);
    OK(D(CreateCubeTexture, 64, 1, 0, A8, D3DPOOL_MANAGED, &env));
    own(env);
    for (int f = 0; f < 6; f++) {
        D3DLOCKED_RECT r;
        OK(IDirect3DCubeTexture8_LockRect(env, (D3DCUBEMAP_FACES)f, 0, &r, NULL, 0));
        for (int i = 0; i < 4096; i++) {
            float a = ((float)(i % 64) + 0.5f) / 32 - 1, b = 1 - ((float)(i / 64) + 0.5f) / 32;
            const v3 to[6] = { { 1, b, -a }, { -1, b, a }, { a, 1, -b }, { a, -1, b }, { a, b, 1 }, { -a, b, -1 } };
            ((DWORD *)((BYTE *)r.pBits + i / 64 * r.Pitch))[i % 64] = surroundings(norm(to[f]));
        }
        IDirect3DCubeTexture8_UnlockRect(env, (D3DCUBEMAP_FACES)f, 0);
    }
    mirror = texture(A8, MIRROR, MIRROR, 1, D3DUSAGE_RENDERTARGET, D3DPOOL_DEFAULT);
    mirror_rt = level_of(mirror, 0);
    OK(D(CreateDepthStencilSurface, MIRROR, MIRROR, D3DFMT_D24S8, D3DMULTISAMPLE_NONE, &mirror_ds));
    own(mirror_ds);
    OK(D(CreateDepthStencilSurface, W, H, D3DFMT_D24S8, D3DMULTISAMPLE_NONE, &main_ds));
    own(main_ds);
    hud_tex = texture(A8, W, H, 1, D3DUSAGE_DYNAMIC, D3DPOOL_DEFAULT);
    s_mesh = mk_vs(mesh_decl, mesh);
    s_pool = mk_vs(pool_decl, pool);
    s_shine = mk_ps(shine);
    s_water = mk_ps(water);
    keep = 0;
}
static void set_mat(DWORD reg, mat m) { D(SetVertexShaderConstant, reg, &m, 4); }
static void transform(D3DTRANSFORMSTATETYPE s, mat m) { m = transpose(m); D(SetTransform, s, (const D3DMATRIX *)&m); }
static void linear(DWORD s) { TS(s, MINFILTER, D3DTEXF_LINEAR); TS(s, MAGFILTER, D3DTEXF_LINEAR); TS(s, MIPFILTER, D3DTEXF_LINEAR); TS(s, ADDRESSU, D3DTADDRESS_WRAP); TS(s, ADDRESSV, D3DTADDRESS_WRAP); }
static void draw_knot(mat world)
{
    D(SetVertexShaderConstant, 4, &world, 3);
    D(SetVertexShader, s_mesh);
    D(SetStreamSource, 0, knot_vb, sizeof(vertex));
    D(SetIndices, knot_ib, 0);
    D(DrawIndexedPrimitive, D3DPT_TRIANGLELIST, 0, KNOT_VERTS, 0, KNOT_INDICES / 3);
}
/* The knot with a vertex shader and a cube map, the boxes with the lights of the fixed function; view: as seen, or mirrored. */
static void draw_things(mat view, mat proj, mat k, float t)
{
    static const float shine[4] = { 0.3f, 0.3f, 0.3f, 0 };
    set_mat(0, mmul(proj, view));
    transform(D3DTS_VIEW, view);
    transform(D3DTS_PROJECTION, proj);
    D(SetPixelShader, s_shine);
    D(SetPixelShaderConstant, 0, shine, 1);
    TEX(0, tiles);
    TEX(1, env);
    linear(0);
    linear(1);
    draw_knot(k);
    D(SetPixelShader, 0);
    TEX(1, NULL);
    TS(0, COLOROP, D3DTOP_MODULATE); TS(0, COLORARG1, D3DTA_TEXTURE); TS(0, COLORARG2, D3DTA_DIFFUSE);
    RS(LIGHTING, TRUE);
    RS(NORMALIZENORMALS, TRUE);
    RS(SPECULARENABLE, TRUE);
    D(SetVertexShader, D3DFVF_XYZ | D3DFVF_NORMAL | D3DFVF_TEX1);
    D(SetStreamSource, 0, box_vb, sizeof(vertex));
    D(SetIndices, box_ib, 0);
    for (int i = 0; i < BOXES; i++) {
        float a = 6.2831853f * (float)i / BOXES, b = a + t * 0.25f, turn = t * (i & 1 ? 1.3f : -0.9f);
        D3DMATERIAL8 m = { .Diffuse = { 0.6f + 0.45f * cosf(a), 0.6f + 0.45f * cosf(a + 2.1f), 0.6f + 0.45f * cosf(a + 4.2f), 1 }, .Specular = { 0.5f, 0.5f, 0.5f, 0 }, .Power = 20 };
        m.Ambient = m.Diffuse;
        D(SetMaterial, &m);
        transform(D3DTS_WORLD, place(V(3.4f * cosf(b), 0.9f + 0.25f * sinf(t + (float)i), 3.4f * sinf(b)), turn, turn * 0.7f, 0.24f));
        D(DrawIndexedPrimitive, D3DPT_TRIANGLELIST, 0, 24, 0, 12);
    }
    RS(LIGHTING, FALSE);
    RS(SPECULARENABLE, FALSE);
    transform(D3DTS_WORLD, identity());
}
static void api_scene(float t)
{
    static const float half[4] = { 0, 0.5f, 1, 2 }, ambient[4] = { 0.22f, 0.24f, 0.3f, 1 }, copper[4] = { 1.0f, 0.62f, 0.34f, 0 }, c12[2][4] = { { 0.5f, -0.5f, 0, 1 }, { 0.5f, 0.5f, 0, 0 } };
    static const float water[2][4] = { { 0.62f, 0.62f, 0.62f, 0 }, { 0.02f, 0.2f, 0.28f, 1 } }, floor_[4][4] = { { -9, 0, -9, 1 }, { 9, 0, -9, 1 }, { -9, 0, 9, 1 }, { 9, 0, 9, 1 } };
    v3 cam = V(7.2f * sinf(t * 0.2f), 3.2f + 0.7f * sinf(t * 0.31f), -7.2f * cosf(t * 0.2f)), sun = norm(V(0.5f, 0.9f, -0.35f));
    mat k = place(V(0, 2.2f, 0), t * 0.6f, t * 0.37f, 0.95f), view = look_at(cam, V(0, 1.2f, 0)), proj = perspective(0.95f, (float)W / H, 0.1f, 60), flip = identity(), flat = identity();
    const float to_sun[4] = { sun.x, sun.y, sun.z, 0 }, eye[4] = { cam.x, cam.y, cam.z, 0 }, move[2][4] = { { t * 0.05f, t * 0.03f, 0, 0.3f }, { t * -0.04f, t * 0.045f, 0, 0.3f } };
    const D3DLIGHT8 light = { .Type = D3DLIGHT_DIRECTIONAL, .Diffuse = { 1, 0.97f, 0.9f, 1 }, .Specular = { 1, 1, 1, 1 }, .Direction = { -sun.x, -sun.y, -sun.z } };
    struct { float p[3]; DWORD c; } s[SPARKS];
    flip.m[1][1] = -1;
    D(SetVertexShaderConstant, 7, to_sun, 1);
    D(SetVertexShaderConstant, 8, eye, 1);
    D(SetVertexShaderConstant, 9, half, 1);
    D(SetVertexShaderConstant, 10, ambient, 1);
    D(SetVertexShaderConstant, 11, copper, 1);
    D(SetVertexShaderConstant, 12, c12, 2);
    D(SetVertexShaderConstant, 14, move, 2);
    D(SetLight, 0, &light);
    D(LightEnable, 0, TRUE);
    RS(AMBIENT, 0xff38404c);
    RS(CULLMODE, D3DCULL_NONE);
    RS(ZENABLE, TRUE);
    RS(FOGCOLOR, SKY);
    RS(FOGTABLEMODE, D3DFOG_LINEAR);
    RS(FOGSTART, F(9));
    RS(FOGEND, F(17));

    OK(D(SetRenderTarget, mirror_rt, mirror_ds));
    D(Clear, 0, NULL, D3DCLEAR_TARGET | D3DCLEAR_ZBUFFER | D3DCLEAR_STENCIL, SKY, 1, 0);
    draw_things(mmul(view, flip), proj, k, t);

    OK(D(SetRenderTarget, back, main_ds));
    D(Clear, 0, NULL, D3DCLEAR_TARGET | D3DCLEAR_ZBUFFER | D3DCLEAR_STENCIL, SKY, 1, 0);
    RS(FOGENABLE, TRUE);
    draw_things(view, proj, k, t);

    /* the water: marks the stencil, then the shadow of the knot falls once on each marked pixel */
    D(SetVertexShader, s_pool);
    D(SetPixelShader, s_water);
    D(SetPixelShaderConstant, 0, water, 2);
    TEX(0, ripples);
    TEX(1, mirror);
    TEX(2, ripples);
    linear(0);
    linear(2);
    point_filter(1);
    TS(1, MINFILTER, D3DTEXF_LINEAR);
    TS(1, MAGFILTER, D3DTEXF_LINEAR);
    TS(3, BUMPENVMAT00, F(0.018f)); TS(3, BUMPENVMAT01, F(0)); TS(3, BUMPENVMAT10, F(0)); TS(3, BUMPENVMAT11, F(0.018f));
    RS(STENCILENABLE, TRUE);
    RS(STENCILREF, 1);
    RS(STENCILPASS, D3DSTENCILOP_REPLACE);
    D(DrawPrimitiveUP, D3DPT_TRIANGLESTRIP, 2, floor_, 16);
    TEX(1, NULL);
    TEX(2, NULL);
    D(SetPixelShader, 0);
    only_arg(0, D3DTA_TFACTOR);
    RS(TEXTUREFACTOR, 0x70000810);
    RS(STENCILFUNC, D3DCMP_EQUAL);
    RS(STENCILPASS, D3DSTENCILOP_INCR);
    RS(ZWRITEENABLE, FALSE);
    RS(ZBIAS, 8);
    RS(ALPHABLENDENABLE, TRUE);
    RS(SRCBLEND, D3DBLEND_SRCALPHA);
    RS(DESTBLEND, D3DBLEND_INVSRCALPHA);
    flat.m[0][1] = -sun.x / sun.y; flat.m[1][1] = 0; flat.m[2][1] = -sun.z / sun.y;
    flat.m[1][3] = 0.01f;
    set_mat(0, mmul(mmul(proj, view), flat));
    draw_knot(k);
    RS(ZBIAS, 0);
    RS(STENCILENABLE, FALSE);
    RS(FOGENABLE, FALSE);

    for (int i = 0; i < SPARKS; i++) {
        float a = (float)i * 2.4f, speed = 0.25f + 0.2f * (float)(i % 7) / 7, r = 0.6f + (float)(i % 5) * 0.2f, u = (float)(i * 37 % SPARKS) / SPARKS + t * speed, hot;
        u -= floorf(u);
        hot = 1 - u;
        s[i].p[0] = cosf(a) * r * u * 2; s[i].p[1] = 0.2f + 5 * u * (1 - u) * (0.5f + speed); s[i].p[2] = sinf(a) * r * u * 2;
        s[i].c = ARGB(255, 255, 90 + 150 * hot, 30 + 120 * hot);
    }
    TEX(0, glow);
    linear(0);
    TS(0, COLOROP, D3DTOP_MODULATE); TS(0, COLORARG1, D3DTA_TEXTURE); TS(0, COLORARG2, D3DTA_DIFFUSE);
    RS(SRCBLEND, D3DBLEND_ONE);
    RS(DESTBLEND, D3DBLEND_ONE);
    RS(POINTSPRITEENABLE, TRUE);
    RS(POINTSCALEENABLE, TRUE);
    RS(POINTSIZE, F(0.16f));
    RS(POINTSCALE_A, F(0));
    RS(POINTSCALE_B, F(0));
    RS(POINTSCALE_C, F(1));
    D(SetVertexShader, D3DFVF_XYZ | D3DFVF_DIFFUSE);
    D(DrawPrimitiveUP, D3DPT_POINTLIST, SPARKS, s, sizeof(*s));
    RS(POINTSPRITEENABLE, FALSE);
    RS(POINTSCALEENABLE, FALSE);
    RS(ZWRITEENABLE, TRUE);
    RS(ZENABLE, FALSE);
    TEX(0, NULL);
}
static void api_hud(const UINT *px)
{
    if (px) {
        D3DLOCKED_RECT r;
        OK(IDirect3DTexture8_LockRect(hud_tex, 0, &r, NULL, D3DLOCK_DISCARD));
        for (UINT y = 0; y < H; y++) memcpy((BYTE *)r.pBits + y * (UINT)r.Pitch, px + y * W, W * 4);
        IDirect3DTexture8_UnlockRect(hud_tex, 0);
    }
    TEX(0, hud_tex);
    point_filter(0);
    only_arg(0, D3DTA_TEXTURE);
    RS(ALPHABLENDENABLE, TRUE);
    RS(SRCBLEND, D3DBLEND_SRCALPHA);
    RS(DESTBLEND, D3DBLEND_INVSRCALPHA);
    D(SetVertexShader, FF_FVF);
    for (int i = 0; i < 2; i++) { /* only the two columns with panels */
        float x0 = i ? HUD_RIGHT : 0, x1 = i ? W : HUD_LEFT;
        ffv v[4];
        for (int k = 0; k < 4; k++) {
            float x = k & 1 ? x1 : x0, y = k >> 1 ? H : 0;
            v[k] = (ffv){ x - 0.5f, y - 0.5f, 0, 1, ~0u, 0, x / W, y / H, 0, 0 };
        }
        D(DrawPrimitiveUP, D3DPT_TRIANGLESTRIP, 2, v, sizeof(*v));
    }
}
static HRESULT api_present(void) { D(EndScene); return D(Present, NULL, NULL, NULL, NULL); }
static const UINT *api_grab(void) { return pull(back, 4); }
static void api_before_check(void)
{
    if (defaults) {
        D(EndScene);
        D(ApplyStateBlock, defaults);
        for (DWORD i = 0; i < 8; i++) TEX(i, NULL);
        OK(D(SetRenderTarget, back, NULL));
        D(BeginScene);
    }
    drop_shaders(0);
    while (pooled) { pooled--; IUnknown_Release(pool[pooled]); }
}
static void api_idle(void) { pull(mirror_rt, 4); } /* Direct3D 8 has no event query; the picture of this frame is behind it in the queue */
static void new_mode(UINT w, UINT h) /* every object of the default pool has to go before a reset */
{
    HRESULT hr;
    api_before_check();
    D(EndScene);
    D(DeleteStateBlock, defaults);
    defaults = 0;
    D(SetStreamSource, 0, NULL, 0);
    D(SetIndices, NULL, 0);
    drop_shaders(1);
    while (holding) { holding--; IUnknown_Release(held[holding]); }
    pp.BackBufferWidth = w;
    pp.BackBufferHeight = h;
    if (FAILED(hr = D(Reset, &pp))) die("Reset", hr);
    scene_init();
    D(BeginScene);
}
static int c_reset(void)
{
    static int runs;
    static const DWORD c = 0xff204060;
    IDirect3DTexture8 *kept;
    D3DSURFACE_DESC d;
    DWORD v = 0;
    const DWORD *g;
    /* a managed texture has to survive the reset with its content */
    OK(D(CreateTexture, 1, 1, 1, 0, A8, D3DPOOL_MANAGED, &kept));
    upload(kept, 0, &c, 4, 1);
    if (!runs++) { /* another size, only once: people see it */
        new_mode(640, 360);
        IDirect3DSurface8_GetDesc(back, &d);
        if (d.Width != 640 || d.Height != 360) { IDirect3DTexture8_Release(kept); return bad("back buffer %u x %u after the reset", d.Width, d.Height); }
    }
    RS(FOGENABLE, TRUE);
    new_mode(W, H);
    own(kept);
    D(GetRenderState, D3DRS_FOGENABLE, &v);
    WANT("state after the reset", v, FALSE);
    IDirect3DSurface8_GetDesc(back, &d);
    WANT("width", d.Width, W);
    OK(D(SetRenderTarget, back, NULL));
    TEX(0, kept);
    point_filter(0);
    only_arg(0, D3DTA_TEXTURE);
    D(Clear, 0, NULL, D3DCLEAR_TARGET, 0, 1, 0);
    rect(0, 0, W, H, 0, ~0u);
    g = pull(back, 4);
    for (int i = 0; i < W * H; i += 997) COLOR("managed texture after the reset", g[i] | 0xff000000, c, 0);
    return good("new size, new objects, managed texture kept");
}
static void api_init(HWND w)
{
    D3DADAPTER_IDENTIFIER8 id;
    HMODULE dll;
    IDirect3D8 *(WINAPI *create)(UINT);
    api_features = FEATURES;
    api_count = N(FEATURES);
    if (!(dll = LoadLibraryA("d3d8.dll"))) die("LoadLibrary(d3d8.dll)", HRESULT_FROM_WIN32(GetLastError()));
    create = (IDirect3D8 *(WINAPI *)(UINT))(void *)GetProcAddress(dll, "Direct3DCreate8"); /* llvm-mingw has a d3d8 library only for i686 */
    if (!create || !(d3d = create(D3D_SDK_VERSION))) die("Direct3DCreate8", E_FAIL);
    OK(IDirect3D8_GetAdapterIdentifier(d3d, 0, D3DENUM_NO_WHQL_LEVEL, &id));
    snprintf(gpu_name, sizeof(gpu_name), "%s", id.Description);
    snprintf(gpu_driver, sizeof(gpu_driver), "%u.%u.%u.%u", HIWORD(id.DriverVersion.HighPart), LOWORD(id.DriverVersion.HighPart), HIWORD(id.DriverVersion.LowPart), LOWORD(id.DriverVersion.LowPart));
    OK(IDirect3D8_GetDeviceCaps(d3d, 0, D3DDEVTYPE_HAL, &caps));
    snprintf(level, sizeof(level), "ps%lu.%lu", caps.PixelShaderVersion >> 8 & 255, caps.PixelShaderVersion & 255);
    if ((caps.VertexShaderVersion & 0xffff) < 0x101 || (caps.PixelShaderVersion & 0xffff) < 0x104) die("vertex shader 1.1 and pixel shader 1.4", E_NOTIMPL); /* the water needs them */
    pp = (D3DPRESENT_PARAMETERS){ .BackBufferWidth = W, .BackBufferHeight = H, .BackBufferFormat = D3DFMT_X8R8G8B8, .BackBufferCount = 1,
                                  .SwapEffect = D3DSWAPEFFECT_DISCARD, .hDeviceWindow = w, .Windowed = TRUE };
    /* FPU_PRESERVE: see d3d9scene.c */
    OK(IDirect3D8_CreateDevice(d3d, 0, D3DDEVTYPE_HAL, w, D3DCREATE_HARDWARE_VERTEXPROCESSING | D3DCREATE_FPU_PRESERVE, &pp, &dev));
    step("scene objects");
    scene_init();
    D(BeginScene);
}
