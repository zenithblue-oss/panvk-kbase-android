/* PanPlay 3D test of Direct3D 9: shader models 2 and 3 and the fixed function. No asset files. PanVK project code, MIT.
 * The scene: a knot, a ring of instanced boxes and a pool whose waves come from a vertex texture, drawn with a hardware
 * shadow map into a 16 bit float target with an INTZ depth texture, then shown with sRGB write. Point sprites as sparks.
 * The panel lists the checks below; each one reads its result back. README.md has the command line and the log lines. */
#define COBJMACROS
#include <d3d9.h>
#define API "d3d9"
#include "scene.h"
#include "d3d9scene_shaders.h"

#define D(f, ...) IDirect3DDevice9_##f(dev, ##__VA_ARGS__)
#define GO(f, ...) do { if (!no_draw) D(f, ##__VA_ARGS__); } while (0)
#define RS(s, v) D(SetRenderState, D3DRS_##s, v)
#define TS(n, s, v) D(SetTextureStageState, n, D3DTSS_##s, v)
#define SS(n, s, v) D(SetSamplerState, n, D3DSAMP_##s, v)
#define USE_VS(n) D(SetVertexShader, mk_vs(n##_dxbc))
#define USE_PS(n) D(SetPixelShader, mk_ps(n##_dxbc))
#define A8 D3DFMT_A8R8G8B8
#define F16 D3DFMT_A16B16G16R16F
#define F32 D3DFMT_A32B32G32R32F
#define INTZ ((D3DFORMAT)MAKEFOURCC('I', 'N', 'T', 'Z'))
#define ARGB(a, r, g, b) ((DWORD)(a) << 24 | (DWORD)(r) << 16 | (DWORD)(g) << 8 | (DWORD)(b))

static IDirect3D9 *d3d;
static IDirect3DDevice9 *dev;
static D3DCAPS9 caps;
static D3DPRESENT_PARAMETERS pp;
static IDirect3DSurface9 *back;
static IDirect3DStateBlock9 *defaults;
static IDirect3DVertexDeclaration9 *quad_decl;

/* Objects of a check live until the next check, those of the scene (keep) until the device is reset. */
static IUnknown *pool[512], *held[128];
static int pooled, holding, keep;
static void *own(void *o)
{
    if (keep ? holding == N(held) : pooled == N(pool)) die("object pool", E_OUTOFMEMORY);
    return keep ? (held[holding++] = o) : (pool[pooled++] = o);
}
static HRESULT api_removed(void) { HRESULT hr = dev ? D(TestCooperativeLevel) : S_OK; return hr == D3DERR_DEVICENOTRESET ? S_OK : hr; }

/* ---- objects ---- */
static IDirect3DVertexShader9 *mk_vs(const void *b) { IDirect3DVertexShader9 *s; OK(D(CreateVertexShader, b, &s)); return own(s); }
static IDirect3DPixelShader9 *mk_ps(const void *b) { IDirect3DPixelShader9 *s; OK(D(CreatePixelShader, b, &s)); return own(s); }
static IDirect3DVertexDeclaration9 *mk_decl(const D3DVERTEXELEMENT9 *e) { IDirect3DVertexDeclaration9 *v; OK(D(CreateVertexDeclaration, e, &v)); return own(v); }
static int offered(D3DFORMAT f, DWORD usage, D3DRESOURCETYPE t) { return SUCCEEDED(IDirect3D9_CheckDeviceFormat(d3d, 0, D3DDEVTYPE_HAL, D3DFMT_X8R8G8B8, usage, t, f)); }
static IDirect3DTexture9 *texture(D3DFORMAT f, UINT w, UINT h, UINT levels, DWORD usage, D3DPOOL where)
{
    IDirect3DTexture9 *t;
    OK(D(CreateTexture, w, h, levels, usage, f, where, &t, NULL));
    return own(t);
}
static IDirect3DSurface9 *level_of(IDirect3DTexture9 *t, UINT l) { IDirect3DSurface9 *s; OK(IDirect3DTexture9_GetSurfaceLevel(t, l, &s)); return own(s); }
static void upload(IDirect3DTexture9 *t, UINT level, const void *px, UINT row, UINT rows)
{
    D3DLOCKED_RECT r;
    OK(IDirect3DTexture9_LockRect(t, level, &r, NULL, 0));
    for (UINT y = 0; y < rows; y++) memcpy((BYTE *)r.pBits + y * (UINT)r.Pitch, (const BYTE *)px + y * row, row);
    OK(IDirect3DTexture9_UnlockRect(t, level));
}
static IDirect3DTexture9 *texture_with(D3DFORMAT f, UINT w, UINT h, const void *px, UINT row, UINT rows)
{
    IDirect3DTexture9 *t = texture(f, w, h, 1, 0, D3DPOOL_MANAGED);
    upload(t, 0, px, row, rows);
    return t;
}
static IDirect3DVertexBuffer9 *vertices(const void *v, UINT size)
{
    IDirect3DVertexBuffer9 *b;
    void *m;
    OK(D(CreateVertexBuffer, size, 0, 0, D3DPOOL_MANAGED, &b, NULL));
    OK(IDirect3DVertexBuffer9_Lock(b, 0, 0, &m, 0));
    memcpy(m, v, size);
    OK(IDirect3DVertexBuffer9_Unlock(b));
    return own(b);
}
static IDirect3DIndexBuffer9 *indices(const void *v, UINT size, D3DFORMAT f)
{
    IDirect3DIndexBuffer9 *b;
    void *m;
    OK(D(CreateIndexBuffer, size, 0, f, D3DPOOL_MANAGED, &b, NULL));
    OK(IDirect3DIndexBuffer9_Lock(b, 0, 0, &m, 0));
    memcpy(m, v, size);
    OK(IDirect3DIndexBuffer9_Unlock(b));
    return own(b);
}
static IDirect3DTexture9 *target(D3DFORMAT f, UINT w, UINT h) /* a new black target, viewport on all of it */
{
    IDirect3DTexture9 *t = texture(f, w, h, 1, D3DUSAGE_RENDERTARGET, D3DPOOL_DEFAULT);
    D(SetDepthStencilSurface, NULL);
    OK(D(SetRenderTarget, 0, level_of(t, 0)));
    D(Clear, 0, NULL, D3DCLEAR_TARGET, 0, 1, 0);
    return t;
}
static IDirect3DSurface9 *depth(D3DFORMAT f, UINT w, UINT h, float z, DWORD stencil, int has_stencil)
{
    IDirect3DSurface9 *s;
    OK(D(CreateDepthStencilSurface, w, h, f, D3DMULTISAMPLE_NONE, 0, FALSE, &s, NULL));
    own(s);
    OK(D(SetDepthStencilSurface, s));
    OK(D(Clear, 0, NULL, D3DCLEAR_ZBUFFER | (has_stencil ? D3DCLEAR_STENCIL : 0), 0, z, stencil));
    return s;
}

/* ---- reading back: rows without padding; valid until the next call ---- */
static UINT64 rb[1 << 20];
static void *pull(IDirect3DSurface9 *s, UINT texel)
{
    D3DSURFACE_DESC d;
    D3DLOCKED_RECT r;
    IDirect3DSurface9 *m;
    IDirect3DSurface9_GetDesc(s, &d);
    if (d.Width * d.Height * texel > sizeof(rb)) die("readback size", E_FAIL);
    OK(D(CreateOffscreenPlainSurface, d.Width, d.Height, d.Format, D3DPOOL_SYSTEMMEM, &m, NULL));
    OK(D(GetRenderTargetData, s, m));
    OK(IDirect3DSurface9_LockRect(m, &r, NULL, D3DLOCK_READONLY));
    for (UINT y = 0; y < d.Height; y++) memcpy((BYTE *)rb + y * d.Width * texel, (BYTE *)r.pBits + y * (UINT)r.Pitch, d.Width * texel);
    IDirect3DSurface9_UnlockRect(m);
    IDirect3DSurface9_Release(m);
    return rb;
}
static void *pull_tex(IDirect3DTexture9 *t, UINT texel) { return pull(level_of(t, 0), texel); }

/* ---- drawing ---- */
static void f4(int i, float a, float b, float c, float d)
{
    const float v[4] = { a, b, c, d };
    D(SetVertexShaderConstantF, 12 + (UINT)i, v, 1);
    D(SetPixelShaderConstantF, 12 + (UINT)i, v, 1);
}
static void area(LONG x0, LONG y0, LONG x1, LONG y1)
{
    RECT r = { x0, y0, x1, y1 };
    RS(SCISSORTESTENABLE, TRUE);
    D(SetScissorRect, &r);
}
/* A quad over the viewport for the shaders; pixel centres are at whole numbers. t: the same coordinate for every vertex,
 * or NULL for 0 to 1 in x and y. flip: a back face. */
static void quad_t(float z, DWORD color, const float *t, float tz, float tw, int flip)
{
    struct { float p[4]; DWORD c; float t[4]; } v[4];
    D3DVIEWPORT9 vp;
    D(GetViewport, &vp);
    for (int i = 0; i < 4; i++) {
        int k = flip ? i ^ 1 : i;
        float u = (float)(k & 1), w = (float)(k >> 1);
        v[i].p[0] = u * 2 - 1 - 1.0f / (float)vp.Width;
        v[i].p[1] = 1 - w * 2 + 1.0f / (float)vp.Height;
        v[i].p[2] = z;
        v[i].p[3] = 1;
        v[i].c = color;
        v[i].t[0] = u; v[i].t[1] = w; v[i].t[2] = tz; v[i].t[3] = tw;
        if (t) memcpy(v[i].t, t, 16);
    }
    D(SetVertexDeclaration, quad_decl);
    GO(DrawPrimitiveUP, D3DPT_TRIANGLESTRIP, 2, v, sizeof(*v));
}
static void quad(float z) { quad_t(z, ~0u, NULL, 0, 0, 0); }
/* A rectangle for the fixed function in pixels. */
typedef struct { float x, y, z, w; DWORD c, s; float u, v, u2, v2; } ffv;
#define FF_FVF (D3DFVF_XYZRHW | D3DFVF_DIFFUSE | D3DFVF_SPECULAR | D3DFVF_TEX2)
static void rect(float x0, float y0, float x1, float y1, float z, DWORD c)
{
    ffv v[4];
    for (int i = 0; i < 4; i++) {
        float u = (float)(i & 1), w = (float)(i >> 1);
        v[i] = (ffv){ x0 + u * (x1 - x0) - 0.5f, y0 + w * (y1 - y0) - 0.5f, z, 1, c, 0, u, w, u, w };
    }
    D(SetFVF, FF_FVF);
    GO(DrawPrimitiveUP, D3DPT_TRIANGLESTRIP, 2, v, sizeof(*v));
}
static void diffuse_only(void) { TS(0, COLOROP, D3DTOP_SELECTARG1); TS(0, COLORARG1, D3DTA_DIFFUSE); TS(0, ALPHAOP, D3DTOP_SELECTARG1); TS(0, ALPHAARG1, D3DTA_DIFFUSE); }
static void point_filter(DWORD s) { SS(s, MINFILTER, D3DTEXF_POINT); SS(s, MAGFILTER, D3DTEXF_POINT); SS(s, MIPFILTER, D3DTEXF_NONE); SS(s, ADDRESSU, D3DTADDRESS_CLAMP); SS(s, ADDRESSV, D3DTADDRESS_CLAMP); }
static DWORD pack(const float c[4]) /* r, g, b, a in 0..1 to the memory of A8R8G8B8 */
{
    DWORD v = 0;
    static const int at[4] = { 16, 8, 0, 24 };
    for (int i = 0; i < 4; i++) v |= (DWORD)lrintf((c[i] < 0 ? 0 : c[i] > 1 ? 1 : c[i]) * 255) << at[i];
    return v;
}

/* ================================================================ checks: vertex input and shaders */
/* One triangle over 4 x 4 pixels whose texture coordinate has this type; returns what the pixel shader sees. */
static const float *vertex_type(BYTE type, const void *data, UINT size)
{
    static const float pos[3][4] = { { -2, 2, 0, 1 }, { 6, 2, 0, 1 }, { -2, -6, 0, 1 } };
    const D3DVERTEXELEMENT9 e[3] = { { 0, 0, D3DDECLTYPE_FLOAT4, 0, D3DDECLUSAGE_POSITION, 0 }, { 0, 16, type, 0, D3DDECLUSAGE_TEXCOORD, 0 }, D3DDECL_END() };
    BYTE v[3][32] = { { 0 } };
    IDirect3DTexture9 *t = target(F32, 4, 4);
    for (int k = 0; k < 3; k++) { memcpy(v[k], pos[k], 16); memcpy(v[k] + 16, data, size); }
    USE_VS(vs_3pass);
    USE_PS(ps_3uv);
    D(SetVertexDeclaration, mk_decl(e));
    GO(DrawPrimitiveUP, D3DPT_TRIANGLELIST, 1, v, 32);
    return pull_tex(t, 16);
}
static int c_vertex_formats(void)
{
    static const short s4[4] = { -5, 300, 32767, -32768 }, sn[4] = { -32767, 16384, 0, 32767 };
    static const WORD un[4] = { 65535, 0, 32768, 13107 }, h[4] = { 0x3c00, 0xc000, 0x3800, 0x4248 };
    static const float fl[4] = { 0.25f, -3, 1000, 7 };
    static const BYTE ub[4] = { 1, 2, 250, 4 };
    static const DWORD col = 0x40ff8000;
    static const struct { const char *name; BYTE type; DWORD cap; const void *data; UINT size; float want[4]; } T[15] = {
        { "FLOAT1", D3DDECLTYPE_FLOAT1, 0, fl, 4, { 0.25f, 0, 0, 1 } }, { "FLOAT2", D3DDECLTYPE_FLOAT2, 0, fl, 8, { 0.25f, -3, 0, 1 } },
        { "FLOAT3", D3DDECLTYPE_FLOAT3, 0, fl, 12, { 0.25f, -3, 1000, 1 } }, { "FLOAT4", D3DDECLTYPE_FLOAT4, 0, fl, 16, { 0.25f, -3, 1000, 7 } },
        { "D3DCOLOR", D3DDECLTYPE_D3DCOLOR, 0, &col, 4, { 1, 128 / 255.0f, 0, 64 / 255.0f } }, { "UBYTE4", D3DDECLTYPE_UBYTE4, D3DDTCAPS_UBYTE4, ub, 4, { 1, 2, 250, 4 } },
        { "SHORT2", D3DDECLTYPE_SHORT2, 0, s4, 4, { -5, 300, 0, 1 } }, { "SHORT4", D3DDECLTYPE_SHORT4, 0, s4, 8, { -5, 300, 32767, -32768 } },
        { "UBYTE4N", D3DDECLTYPE_UBYTE4N, D3DDTCAPS_UBYTE4N, ub, 4, { 1 / 255.0f, 2 / 255.0f, 250 / 255.0f, 4 / 255.0f } },
        { "SHORT2N", D3DDECLTYPE_SHORT2N, D3DDTCAPS_SHORT2N, sn, 4, { -1, 16384 / 32767.0f, 0, 1 } },
        { "SHORT4N", D3DDECLTYPE_SHORT4N, D3DDTCAPS_SHORT4N, sn, 8, { -1, 16384 / 32767.0f, 0, 1 } },
        { "USHORT2N", D3DDECLTYPE_USHORT2N, D3DDTCAPS_USHORT2N, un, 4, { 1, 0, 0, 1 } },
        { "USHORT4N", D3DDECLTYPE_USHORT4N, D3DDTCAPS_USHORT4N, un, 8, { 1, 0, 32768 / 65535.0f, 0.2f } },
        { "FLOAT16_2", D3DDECLTYPE_FLOAT16_2, D3DDTCAPS_FLOAT16_2, h, 4, { 1, -2, 0, 1 } },
        { "FLOAT16_4", D3DDECLTYPE_FLOAT16_4, D3DDTCAPS_FLOAT16_4, h, 8, { 1, -2, 0.5f, 3.140625f } } };
    int n = 0;
    for (UINT i = 0; i < N(T); i++) {
        const float *g;
        if (T[i].cap && !(caps.DeclTypes & T[i].cap)) continue;
        g = vertex_type(T[i].type, T[i].data, T[i].size);
        for (int k = 0; k < 64; k++) ABOUT(T[i].name, g[k], T[i].want[k % 4], fabsf(T[i].want[k % 4]) * 1e-5f);
        n++;
    }
    return good("%d of 15 types offered", n);
}
static int c_10_bit_vertices(void) /* UDEC3 and DEC3N: three numbers with 10 bits, w is 1 and the top 2 bits mean nothing */
{
    static const DWORD ud = 1 | 2 << 10 | 1023 << 20, dn = 511 | 0x201 << 10;
    static const struct { const char *name; BYTE type; DWORD cap; const DWORD *data; float want[3]; } T[2] = {
        { "UDEC3", D3DDECLTYPE_UDEC3, D3DDTCAPS_UDEC3, &ud, { 1, 2, 1023 } }, { "DEC3N", D3DDECLTYPE_DEC3N, D3DDTCAPS_DEC3N, &dn, { 1, -1, 0 } } };
    int n = 0, zero_w = 0;
    for (int i = 0; i < 2; i++) {
        const float *g;
        if (!(caps.DeclTypes & T[i].cap)) continue;
        g = vertex_type(T[i].type, T[i].data, 4);
        for (int k = 0; k < 64; k++) if (k % 4 < 3) ABOUT(T[i].name, g[k], T[i].want[k % 4], 0.0001);
        for (int k = 3; k < 64; k += 4) if (g[k] == 0) zero_w++; else ABOUT("w", g[k], 1, 0);
        n++;
    }
    if (!n) return missing("UDEC3 and DEC3N");
    /* DXVK 3.2.1 reads them as A2B10G10R10 (DecodeDecltype in d3d9_util.cpp), so w comes from the top 2 bits */
    if (zero_w) return bad("x, y, z are right, w is the top 2 bits and not 1: known fault in DXVK 3.2.1");
    return good("%d types, w is 1", n);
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
        IDirect3DTexture9 *t = target(A8, 8, 8);
        const DWORD *g;
        D(SetFVF, FF_FVF);
        if (k < 3) {
            for (int i = 0; i < 6; i++) v[i] = q[order[k][i]];
            D(SetStreamSource, 0, vertices(v, sizeof(v)), 0, sizeof(*v));
            GO(DrawPrimitive, k == 0 ? D3DPT_TRIANGLELIST : k == 1 ? D3DPT_TRIANGLESTRIP : D3DPT_TRIANGLEFAN, 0, 2);
        } else if (k < 5) {
            memset(v, 0, sizeof(v));
            memcpy(v + 3, q, sizeof(q));
            D(SetStreamSource, 0, vertices(v, sizeof(v)), sizeof(*v), sizeof(*v));
            D(SetIndices, k == 3 ? indices(ix, sizeof(ix), D3DFMT_INDEX16) : indices(ix32, sizeof(ix32), D3DFMT_INDEX32));
            GO(DrawIndexedPrimitive, D3DPT_TRIANGLELIST, 2, 0, 4, 0, 2);
        } else if (k == 5) GO(DrawIndexedPrimitiveUP, D3DPT_TRIANGLELIST, 0, 4, 2, ix, D3DFMT_INDEX16, q, sizeof(*q));
        else { /* one line along row 3 and one point */
            v[0] = q[0]; v[1] = q[0]; v[2] = q[0];
            v[0].x = 1; v[1].x = 6; v[0].y = v[1].y = 3; v[2].x = 6; v[2].y = 6;
            GO(DrawPrimitiveUP, D3DPT_LINELIST, 1, v, sizeof(*v));
            GO(DrawPrimitiveUP, D3DPT_POINTLIST, 1, v + 2, sizeof(*v));
        }
        g = pull_tex(t, 4);
        for (int i = 0; i < 64; i++) {
            int x = i % 8, y = i / 8, in = k < 6 ? x >= 2 && x < 5 && y >= 1 && y < 7 : (y == 3 && x >= 1 && x < 6) || (x == 6 && y == 6);
            COLOR(name[k], g[i], in ? 0xff20c040 : 0, 0);
        }
    }
    return good("lists, strips, fans, lines, points, indices");
}
static int c_instancing(void)
{
    static const float q[4][4] = { { 0, 0, 0, 1 }, { 1, 0, 0, 1 }, { 0, 1, 0, 1 }, { 1, 1, 0, 1 } };
    static const WORD ix[6] = { 0, 1, 2, 2, 1, 3 };
    static const D3DVERTEXELEMENT9 e[4] = { { 0, 0, D3DDECLTYPE_FLOAT4, 0, D3DDECLUSAGE_POSITION, 0 }, { 1, 0, D3DDECLTYPE_FLOAT1, 0, D3DDECLUSAGE_TEXCOORD, 1 },
                                            { 2, 0, D3DDECLTYPE_D3DCOLOR, 0, D3DDECLUSAGE_COLOR, 0 }, D3DDECL_END() };
    float x[7];
    DWORD c[4], want[8] = { 0 };
    IDirect3DTexture9 *t = target(A8, 8, 1);
    const DWORD *g;
    for (int i = 0; i < 4; i++) c[i] = ARGB(255 - i, i * 60, 200 - i * 9, i);
    for (int i = 0; i < 7; i++) { x[i] = (float)(i * 3 % 8); want[i * 3 % 8] = c[i / 2]; }
    D(SetVertexDeclaration, mk_decl(e));
    D(SetStreamSource, 0, vertices(q, sizeof(q)), 0, 16);
    D(SetStreamSource, 1, vertices(x, sizeof(x)), 0, 4);
    D(SetStreamSource, 2, vertices(c, sizeof(c)), 0, 4);
    D(SetStreamSourceFreq, 0, D3DSTREAMSOURCE_INDEXEDDATA | 7);
    D(SetStreamSourceFreq, 1, D3DSTREAMSOURCE_INSTANCEDATA | 1);
    D(SetStreamSourceFreq, 2, D3DSTREAMSOURCE_INSTANCEDATA | 2);
    D(SetIndices, indices(ix, sizeof(ix), D3DFMT_INDEX16));
    USE_VS(vs_3inst);
    USE_PS(ps_3color);
    GO(DrawIndexedPrimitive, D3DPT_TRIANGLELIST, 0, 0, 4, 0, 2);
    for (UINT i = 0; i < 3; i++) D(SetStreamSourceFreq, i, 1);
    g = pull_tex(t, 4);
    for (int i = 0; i < 8; i++) COLOR("instance", g[i], want[i], 0);
    return good("7 instances, step rates 1 and 2");
}
static int c_vs_constants(void)
{
    float c[200][4];
    static const int at[4] = { 0, 1, 77, 199 };
    for (int i = 0; i < 200; i++) for (int k = 0; k < 4; k++) c[i][k] = (float)(i * 4 + k);
    D(SetVertexShaderConstantF, 50, c[0], 200);
    USE_VS(vs_table);
    USE_PS(ps_uv);
    for (int i = 0; i < 4; i++) {
        IDirect3DTexture9 *t = target(F32, 4, 4);
        const float *g;
        quad_t(0, 0, NULL, (float)at[i], 0, 0);
        g = pull_tex(t, 16);
        for (int k = 0; k < 64; k++) ABOUT("constant", g[k], at[i] * 4 + k % 4, 0.001);
    }
    return good("relative addressing up to c249");
}
/* Loops and calls are written as tokens: vkd3d-compiler does not make them. */
#define REG(t, n) (0x80000000u | ((t) & 7u) << 28 | ((t) & 24u) << 8 | (n))
#define DST(t, n, mask) (REG(t, n) | (mask) << 16)
#define SRC(t, n) (REG(t, n) | 0xe40000u)
#define SCALAR(t, n, c) (REG(t, n) | (c) * 0x550000u)
#define INS(op, len) ((op) | (len) << 24)
enum { R_ = 0, V_ = 1, C_ = 2, RAST = 4, ATTR = 5, TEXO = 6, INT_ = 7, OC = 8, BOOL_ = 14, AL = 15, LABEL_ = 18 };
#define F(x) ((union { float f; DWORD d; }){ x }).d
static int c_flow_control(void)
{
    const DWORD vs[] = { 0xfffe0200,
        INS(31u, 2u), 0x80000000, DST(V_, 0u, 15u),                             /* dcl_position v0 */
        INS(81u, 5u), DST(C_, 0u, 15u), 0, F(1), F(0.0625f), F(0.5f),           /* def c0, 0, 1, 1/16, 0.5 */
        INS(1u, 2u), DST(RAST, 0u, 15u), SRC(V_, 0u),                           /* mov oPos, v0 */
        INS(1u, 2u), DST(R_, 0u, 15u), SCALAR(C_, 0u, 0u),                      /* mov r0, c0.x */
        INS(27u, 2u), SRC(AL, 0u), SRC(INT_, 0u),                               /* loop aL, i0 */
        INS(2u, 4u), DST(R_, 0u, 1u), SCALAR(R_, 0u, 0u), SCALAR(C_, 20u, 0u) | 1u << 13, SCALAR(AL, 0u, 0u), /* add r0.x, r0.x, c20[aL].x */
        INS(29u, 0u),                                                           /* endloop */
        INS(38u, 1u), SRC(INT_, 1u),                                            /* rep i1 */
        INS(2u, 3u), DST(R_, 0u, 2u), SCALAR(R_, 0u, 1u), SCALAR(C_, 0u, 2u),   /* add r0.y, r0.y, c0.z */
        INS(39u, 0u),                                                           /* endrep */
        INS(40u, 1u), SRC(BOOL_, 0u),                                           /* if b0 */
        INS(1u, 2u), DST(R_, 0u, 4u), SCALAR(C_, 0u, 1u),                       /* mov r0.z, c0.y */
        INS(42u, 0u),                                                           /* else */
        INS(1u, 2u), DST(R_, 0u, 4u), SCALAR(C_, 0u, 3u),                       /* mov r0.z, c0.w */
        INS(43u, 0u),                                                           /* endif */
        INS(25u, 1u), SRC(LABEL_, 0u),                                          /* call l0 */
        INS(25u, 1u), SRC(LABEL_, 0u),
        INS(1u, 2u), DST(TEXO, 0u, 15u), SRC(R_, 0u),                           /* mov oT0, r0 */
        INS(28u, 0u),                                                           /* ret */
        INS(30u, 1u), SRC(LABEL_, 0u),                                          /* label l0 */
        INS(2u, 3u), DST(R_, 0u, 8u), SCALAR(R_, 0u, 3u), SCALAR(C_, 0u, 3u),   /* add r0.w, r0.w, c0.w */
        INS(28u, 0u), 0x0000ffff };
    const DWORD ps[] = { 0xffff0300,
        INS(31u, 2u), 0x80000005, DST(V_, 0u, 15u),                             /* dcl_texcoord0 v0 */
        INS(81u, 5u), DST(C_, 0u, 15u), 0, F(1), F(0.0625f), 0,
        INS(1u, 2u), DST(R_, 0u, 15u), SCALAR(C_, 0u, 0u),                      /* mov r0, c0.x */
        INS(38u, 1u), SRC(INT_, 0u),                                            /* rep i0 */
        INS(2u, 3u), DST(R_, 0u, 1u), SCALAR(R_, 0u, 0u), SCALAR(C_, 0u, 2u),   /* add r0.x, r0.x, c0.z */
        INS(45u, 2u) | 1u << 16, SCALAR(R_, 0u, 0u), SCALAR(V_, 0u, 0u),        /* break_gt r0.x, v0.x */
        INS(39u, 0u),                                                           /* endrep */
        INS(1u, 2u), DST(OC, 0u, 15u), SRC(R_, 0u),                             /* mov oC0, r0 */
        0x0000ffff };
    const int loop[2][4] = { { 5, 3, 2, 0 }, { 7, 0, 0, 0 } }, many[4] = { 40, 0, 0, 0 };
    float c[32][4] = { { 0 } }, sum = 0;
    for (int i = 0; i < 32; i++) c[i][0] = (float)(i * i);
    for (int i = 3; i <= 11; i += 2) sum += (float)(i * i);
    D(SetVertexShaderConstantF, 20, c[0], 32);
    D(SetVertexShaderConstantI, 0, loop[0], 2);
    D(SetVertexShader, mk_vs(vs));
    USE_PS(ps_uv);
    for (BOOL b = 0; b < 2; b++) {
        const float want[4] = { sum, 7 / 16.0f, b ? 1 : 0.5f, 1 };
        IDirect3DTexture9 *t = target(F32, 4, 4);
        const float *g;
        D(SetVertexShaderConstantB, 0, &b, 1);
        quad(0);
        g = pull_tex(t, 16);
        for (int i = 0; i < 64; i++) ABOUT("loop, rep, if, call", g[i], want[i % 4], 0.0001);
    }
    {
        IDirect3DTexture9 *t = target(F32, 8, 1);
        const float *g;
        D(SetPixelShaderConstantI, 0, many, 1);
        USE_VS(vs_3pass);
        D(SetPixelShader, mk_ps(ps));
        quad(0);
        g = pull_tex(t, 16);
        for (int i = 0; i < 8; i++) ABOUT("break in a pixel shader", g[i * 4], (i + 1) / 8.0, 0.0001);
    }
    return good("loop, rep, if, call, break");
}
static int c_ps_2(void)
{
    static const float n[3] = { 0.2f, 0.5f, 0.8f };
    IDirect3DTexture9 *t = target(F32, 8, 8);
    const float *g;
    const DWORD *u;
    USE_VS(vs_pass);
    USE_PS(ps_math);
    f4(0, n[0], n[1], n[2], 0);
    quad(0);
    g = pull_tex(t, 16);
    for (int i = 0; i < 64; i++, g += 4) {
        float x = ((float)(i % 8) + 0.5f) / 8, y = ((float)(i / 8) + 0.5f) / 8, l = sqrtf(x * x + y * y + 0.25f);
        ABOUT("frc", g[0], x * 3 - floorf(x * 3), 0.001);
        ABOUT("pow", g[1], powf(y + 0.5f, 2.5f), 0.002);
        ABOUT("nrm, dp3", g[2], (x * n[0] + y * n[1] + 0.5f * n[2]) / l, 0.001);
        ABOUT("exp, log, lrp", g[3], exp2f(x) * 0.75f + log2f(y + 1) * 0.25f, 0.002);
    }
    t = target(A8, 8, 8);
    USE_PS(ps_clip);
    f4(0, 1, 1, 1, 1);
    quad(0);
    u = pull_tex(t, 4);
    for (int i = 0; i < 64; i++) WANT("texkill", u[i], i % 8 < 4 ? 0 : ~0u);
    t = target(A8, 8, 8);
    depth(D3DFMT_D24S8, 8, 8, 0.5f, 0, 1);
    RS(ZENABLE, TRUE);
    RS(ZFUNC, D3DCMP_LESS);
    USE_PS(ps_depth);
    quad(0);
    u = pull_tex(t, 4);
    for (int i = 0; i < 64; i++) WANT("depth output", u[i], i % 8 < 4 ? ~0u : 0);
    return good("arithmetic, texkill, depth output");
}
static int c_ps_3(void)
{
    static const DWORD blue = 0xff0000ff;
    IDirect3DTexture9 *t = target(A8, 8, 8);
    const DWORD *u;
    const float *g;
    USE_VS(vs_3pass);
    USE_PS(ps_3branch);
    f4(0, 1, 0, 0, 1);
    f4(1, 0, 1, 0, 1);
    D(SetTexture, 0, (IDirect3DBaseTexture9 *)texture_with(A8, 1, 1, &blue, 4, 1));
    point_filter(0);
    quad(0);
    u = pull_tex(t, 4);
    for (int i = 0; i < 64; i++) WANT("dynamic branch", u[i], i % 8 < 4 ? 0xffff0000 : i / 8 < 4 ? 0xff00ff00 : blue);
    RS(CULLMODE, D3DCULL_NONE);
    USE_PS(ps_3vpos);
    for (int k = 0; k < 2; k++) {
        t = target(F32, 8, 8);
        quad_t(0, 0, NULL, 0, 0, k);
        g = pull_tex(t, 16);
        for (int i = 0; i < 64; i++, g += 4) {
            ABOUT("vPos.x", g[0], i % 8, 0.001);
            ABOUT("vPos.y", g[1], i / 8, 0.001);
            ABOUT("vFace", g[2], k ? -1 : 1, 0);
            ABOUT("dsx, dsy", g[3], 16 / 8.0 + 100 / 8.0, 0.01);
        }
    }
    t = target(F32, 4, 4);
    USE_VS(vs_3ten);
    USE_PS(ps_3ten);
    quad_t(0, 0, NULL, 2, 0.5f, 0);
    g = pull_tex(t, 16);
    for (int i = 0; i < 16; i++, g += 4) {
        ABOUT("10 interpolators", g[0], 1023 * ((i % 4) + 0.5) / 4, 0.01);
        ABOUT("10 interpolators", g[2], 2046, 0.01);
    }
    return good("branch, vPos, vFace, derivatives, 10 interpolators");
}
static int c_vertex_texture(void)
{
    static const float h[4][4] = { { 0, 0, 0, 1 }, { 1, 2, 3, 4 }, { 0.5f, 5, 6, 7 }, { 0, 8, 9, 10 } };
    IDirect3DTexture9 *v, *t = target(F32, 8, 8);
    const float *g;
    if (!offered(F32, D3DUSAGE_QUERY_VERTEXTEXTURE, D3DRTYPE_TEXTURE)) return missing("no vertex texture in A32B32G32R32F");
    v = texture_with(F32, 4, 1, h, 64, 1);
    D(SetTexture, D3DVERTEXTEXTURESAMPLER0, (IDirect3DBaseTexture9 *)v);
    D(SetSamplerState, D3DVERTEXTEXTURESAMPLER0, D3DSAMP_MINFILTER, D3DTEXF_POINT);
    D(SetSamplerState, D3DVERTEXTEXTURESAMPLER0, D3DSAMP_MAGFILTER, D3DTEXF_POINT);
    USE_VS(vs_3fetch);
    USE_PS(ps_3uv);
    quad_t(0, 0, NULL, 0.375f, 0, 0); /* texel 1: one unit up, the lower half stays empty */
    g = pull_tex(t, 16);
    D(SetTexture, D3DVERTEXTEXTURESAMPLER0, NULL);
    for (int i = 0; i < 256; i++) ABOUT("vertex texture", g[i], i / 32 < 4 ? h[1][i % 4] : 0, 0);
    return good("the texture moves the quad");
}

/* ================================================================ checks: fixed function */
static int c_transform_light(void)
{
    struct { float p[3], n[3]; } v[4];
    D3DMATRIX m = { { { 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1 } } }, w = m;
    D3DMATERIAL9 mt = { .Diffuse = { 0.5f, 1, 0.25f, 1 }, .Ambient = { 1, 0.5f, 0, 1 }, .Emissive = { 0, 0, 0.1f, 0 } };
    D3DLIGHT9 a = { .Type = D3DLIGHT_DIRECTIONAL, .Diffuse = { 1, 0.8f, 0.6f, 1 }, .Direction = { 0, 0, 1 } };
    D3DLIGHT9 b = { .Type = D3DLIGHT_POINT, .Diffuse = { 0.5f, 0, 1, 1 }, .Position = { 0, 0, -2 }, .Range = 100, .Attenuation0 = 2 };
    IDirect3DTexture9 *t = target(A8, 8, 8);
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
    D(SetFVF, D3DFVF_XYZ | D3DFVF_NORMAL);
    GO(DrawPrimitiveUP, D3DPT_TRIANGLESTRIP, 2, v, sizeof(*v));
    g = pull_tex(t, 4);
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
    g = pull_tex(t, 4);
    {
        const float c[4] = { 0.5f * 0.25f + 0.2f, 0.2f, 0.25f * 0.5f + 0.1f, 1 };
        for (int i = 0; i < 64; i++) COLOR("point light", g[i], pack(c), 1);
    }
    return good("matrices, directional and point light, material");
}
static int c_texture_stages(void)
{
    static const DWORD ta = 0x80c04020, tb = 0x4020a0f0, df = 0xc0804060, tf = 0x60305070;
    static const struct { const char *name; D3DTEXTUREOP op; } T[14] = { { "MODULATE", D3DTOP_MODULATE }, { "MODULATE2X", D3DTOP_MODULATE2X },
        { "MODULATE4X", D3DTOP_MODULATE4X }, { "ADD", D3DTOP_ADD }, { "ADDSIGNED", D3DTOP_ADDSIGNED }, { "ADDSIGNED2X", D3DTOP_ADDSIGNED2X },
        { "SUBTRACT", D3DTOP_SUBTRACT }, { "ADDSMOOTH", D3DTOP_ADDSMOOTH }, { "BLENDDIFFUSEALPHA", D3DTOP_BLENDDIFFUSEALPHA },
        { "BLENDFACTORALPHA", D3DTOP_BLENDFACTORALPHA }, { "BLENDCURRENTALPHA", D3DTOP_BLENDCURRENTALPHA }, { "DOTPRODUCT3", D3DTOP_DOTPRODUCT3 },
        { "MULTIPLYADD", D3DTOP_MULTIPLYADD }, { "LERP", D3DTOP_LERP } };
    D(SetTexture, 0, (IDirect3DBaseTexture9 *)texture_with(A8, 1, 1, &ta, 4, 1));
    D(SetTexture, 1, (IDirect3DBaseTexture9 *)texture_with(A8, 1, 1, &tb, 4, 1));
    point_filter(0);
    point_filter(1);
    RS(TEXTUREFACTOR, tf);
    TS(0, COLOROP, D3DTOP_SELECTARG1); TS(0, COLORARG1, D3DTA_TEXTURE); TS(0, ALPHAOP, D3DTOP_SELECTARG1); TS(0, ALPHAARG1, D3DTA_TEXTURE);
    TS(1, COLORARG1, D3DTA_TEXTURE); TS(1, COLORARG2, D3DTA_CURRENT); TS(1, COLORARG0, D3DTA_TFACTOR);
    TS(1, ALPHAOP, D3DTOP_MODULATE); TS(1, ALPHAARG1, D3DTA_TEXTURE); TS(1, ALPHAARG2, D3DTA_DIFFUSE);
    for (int k = 0; k < 14; k++) {
        IDirect3DTexture9 *t = target(A8, 4, 4);
        float c[4];
        const DWORD *g;
#define CH(v, i) ((float)((v) >> (i == 0 ? 16 : i == 1 ? 8 : i == 2 ? 0 : 24) & 255) / 255)
        float dot = 0;
        for (int i = 0; i < 3; i++) dot += 4 * (CH(tb, i) - 0.5f) * (CH(ta, i) - 0.5f);
        for (int i = 0; i < 3; i++) {
            float a = CH(tb, i), b = CH(ta, i), z = CH(tf, i), s;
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
            case D3DTOP_MULTIPLYADD: c[i] = z + a * b; break;
            default: c[i] = z * a + (1 - z) * b; break;
            }
        }
        c[3] = T[k].op == D3DTOP_DOTPRODUCT3 ? dot : CH(tb, 3) * CH(df, 3);
        TS(1, COLOROP, T[k].op);
        rect(0, 0, 4, 4, 0, df);
        g = pull_tex(t, 4);
        for (int i = 0; i < 16; i++) COLOR(T[k].name, g[i], pack(c), 1);
    }
    return good("14 operations on two textures");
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
    D(SetFVF, D3DFVF_XYZ | D3DFVF_DIFFUSE);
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
        IDirect3DTexture9 *t = target(A8, 4, 4);
        const float f = mode[k] == D3DFOG_LINEAR ? (0.8f - z) / 0.6f : expf(k == 2 ? -z * z * 2.25f : -z * 1.5f), c[4] = { f, 0, 1 - f, 1 };
        const DWORD *g;
        if (k >= 3 && !(caps.RasterCaps & D3DPRASTERCAPS_WFOG)) break;
        RS(FOGTABLEMODE, mode[k]);
        fog_quad(k < 3 ? &flat : &persp, 0, z, k < 3 ? 1 : z);
        g = pull_tex(t, 4);
        for (int i = 0; i < 16; i++) COLOR(name[k], g[i], pack(c), 2);
    }
    RS(FOGTABLEMODE, D3DFOG_NONE);
    RS(FOGVERTEXMODE, D3DFOG_LINEAR);
    RS(FOGSTART, F(2));
    RS(FOGEND, F(8));
    for (int k = 0; k < 2; k++) { /* at (3, 0, 4): 4 along the view, 5 away */
        IDirect3DTexture9 *t = target(A8, 4, 4);
        const float f = k ? 0.5f : 4 / 6.0f, c[4] = { f, 0, 1 - f, 1 };
        const DWORD *g;
        if (k && !(caps.RasterCaps & D3DPRASTERCAPS_FOGRANGE)) break;
        RS(RANGEFOGENABLE, (DWORD)k);
        fog_quad(&tiny, 3, 4, 0.001f);
        g = pull_tex(t, 4);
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
        IDirect3DTexture9 *t = target(A8, 3, 1);
        const DWORD *g;
        RS(ALPHAFUNC, D3DCMP_NEVER + k);
        for (int i = 0; i < 3; i++) rect((float)i, 0, (float)i + 1, 1, 0, ARGB(127 + i, 255, 255, 255));
        g = pull_tex(t, 4);
        for (int i = 0; i < 3; i++) COLOR(name[k], g[i], k >> i & 1 ? ARGB(127 + i, 255, 255, 255) : k == 7 ? ~0u : 0, 0);
    }
    return good("8 comparisons");
}
/* One point that covers the pixels 6 to 9 of a target of 16 x 16; its own coordinate is 0.7, a sprite gets 0 to 1. */
static const float *point(void)
{
    static const struct { float p[4]; DWORD c; float t[4]; } v = { { -0.0625f, 0.0625f, 0, 1 }, ~0u, { 0.7f, 0.7f, 0, 0 } };
    IDirect3DTexture9 *t = target(F32, 16, 16);
    RS(POINTSPRITEENABLE, TRUE);
    RS(POINTSIZE, F(4));
    D(SetVertexDeclaration, quad_decl);
    GO(DrawPrimitiveUP, D3DPT_POINTLIST, 1, &v, sizeof(v));
    return pull_tex(t, 16);
}
static int c_point_sprites(void)
{
    static const DWORD px[4] = { 0xffff0000, 0xff00ff00, 0xff0000ff, 0xffffffff };
    static const float eye[3] = { 0, 0, 2 };
    const D3DMATRIX p = { { { 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0.1f, 0, -0.0625f, 0.0625f, 0, 1 } } };
    IDirect3DTexture9 *t;
    const float *g;
    const DWORD *u;
    if (caps.MaxPointSize < 64) return missing("MaxPointSize %g", caps.MaxPointSize);
    USE_VS(vs_3pass);
    USE_PS(ps_3uv);
    g = point();
    for (int i = 0; i < 256; i++) {
        int x = i % 16 - 6, y = i / 16 - 6, in = x >= 0 && x < 4 && y >= 0 && y < 4;
        ABOUT("sprite u", g[i * 4], in ? (x + 0.5) / 4 : 0, 0.01);
        ABOUT("sprite v", g[i * 4 + 1], in ? (y + 0.5) / 4 : 0, 0.01);
    }
    /* fixed function, size from the distance 2: 16 pixels * 0.25 * sqrt(1 / (0.25 * 2 * 2)) = 4 */
    t = target(A8, 16, 16);
    D(SetVertexShader, NULL);
    D(SetPixelShader, NULL);
    D(SetTexture, 0, (IDirect3DBaseTexture9 *)texture_with(A8, 2, 2, px, 8, 2));
    point_filter(0);
    TS(0, COLOROP, D3DTOP_SELECTARG1); TS(0, COLORARG1, D3DTA_TEXTURE); TS(0, ALPHAOP, D3DTOP_SELECTARG1); TS(0, ALPHAARG1, D3DTA_TEXTURE);
    RS(LIGHTING, FALSE);
    RS(POINTSIZE, F(0.25f));
    RS(POINTSCALEENABLE, TRUE);
    RS(POINTSCALE_A, F(0));
    RS(POINTSCALE_B, F(0));
    RS(POINTSCALE_C, F(0.25f));
    D(SetTransform, D3DTS_PROJECTION, &p);
    D(SetFVF, D3DFVF_XYZ);
    GO(DrawPrimitiveUP, D3DPT_POINTLIST, 1, eye, 12);
    u = pull_tex(t, 4);
    for (int i = 0; i < 256; i++) {
        int x = i % 16 - 6, y = i / 16 - 6, in = x >= 0 && x < 4 && y >= 0 && y < 4;
        WANT("size from the distance", u[i], in ? px[y / 2 * 2 + x / 2] : 0);
    }
    return good("shader model 3 and fixed function, size from the distance");
}
static int c_point_sprites_2(void)
{
    const float *g;
    USE_VS(vs_pass);
    USE_PS(ps_uv);
    g = point();
    /* DXVK 3.2.1 looks only for the register types of shader models 1 and 3 (emitTexCoordPointSpriteAdjustment in dxbc-spirv) */
    if (g[(7 * 16 + 7) * 4] == 0.7f) return bad("ps_2_0 gets the coordinate of the vertex: known fault in DXVK 3.2.1");
    for (int i = 0; i < 256; i++) {
        int x = i % 16 - 6, y = i / 16 - 6, in = x >= 0 && x < 4 && y >= 0 && y < 4;
        ABOUT("sprite u", g[i * 4], in ? (x + 0.5) / 4 : 0, 0.01);
        ABOUT("sprite v", g[i * 4 + 1], in ? (y + 0.5) / 4 : 0, 0.01);
    }
    return good("4 pixels wide, coordinates");
}

/* ================================================================ checks: output */
static int c_four_targets(void)
{
    static const float c[4][4] = { { 1, 0.2f, 0.4f, 0.6f }, { 0.8f, 1, 0.2f, 0.4f }, { 0.2f, 0.6f, 1, 0.8f }, { 0, 0.4f, 0.8f, 1 } };
    static const DWORD mask[4] = { 15, 1, 6, 12 };
    IDirect3DTexture9 *t[4];
    if (caps.NumSimultaneousRTs < 4) return missing("%lu targets", caps.NumSimultaneousRTs);
    for (int i = 0; i < 4; i++) t[i] = target(A8, 4, 4);
    for (int i = 0; i < 4; i++) { OK(D(SetRenderTarget, (DWORD)i, level_of(t[i], 0))); f4(i, c[i][0], c[i][1], c[i][2], c[i][3]); }
    RS(COLORWRITEENABLE, mask[0]);
    RS(COLORWRITEENABLE1, mask[1]);
    RS(COLORWRITEENABLE2, mask[2]);
    RS(COLORWRITEENABLE3, mask[3]);
    USE_VS(vs_pass);
    USE_PS(ps_four);
    quad(0);
    for (DWORD i = 1; i < 4; i++) D(SetRenderTarget, i, NULL);
    for (int i = 0; i < 4; i++) {
        float w[4];
        const DWORD *g = pull_tex(t[i], 4);
        for (int k = 0; k < 4; k++) w[k] = mask[i] >> k & 1 ? c[i][k] : 0;
        for (int k = 0; k < 16; k++) COLOR("target", g[k], pack(w), 0);
    }
    return good("4 targets with a write mask each");
}
static int c_blending(void)
{
    static const float d[4] = { 0.2f, 0.4f, 0.6f, 0.8f }, s[4] = { 0.6f, 0.2f, 0.8f, 0.4f };
    static const float k_[4] = { 51 / 255.0f, 102 / 255.0f, 204 / 255.0f, 1 };
    USE_VS(vs_pass);
    USE_PS(ps_const);
    f4(0, s[0], s[1], s[2], s[3]);
    RS(ALPHABLENDENABLE, TRUE);
    RS(BLENDFACTOR, pack(k_));
    for (int k = 0; k < 5; k++) {
        static const char *const name[5] = { "source alpha", "factor, reverse subtract", "min", "destination color", "separate alpha" };
        static const DWORD st[5][3] = { { D3DBLEND_SRCALPHA, D3DBLEND_INVSRCALPHA, D3DBLENDOP_ADD }, { D3DBLEND_BLENDFACTOR, D3DBLEND_ONE, D3DBLENDOP_REVSUBTRACT },
            { D3DBLEND_ONE, D3DBLEND_ONE, D3DBLENDOP_MIN }, { D3DBLEND_DESTCOLOR, D3DBLEND_ZERO, D3DBLENDOP_ADD }, { D3DBLEND_ONE, D3DBLEND_ZERO, D3DBLENDOP_ADD } };
        IDirect3DTexture9 *t = target(A8, 4, 4);
        float w[4];
        const DWORD *g;
        D(Clear, 0, NULL, D3DCLEAR_TARGET, pack(d), 1, 0);
        RS(SRCBLEND, st[k][0]);
        RS(DESTBLEND, st[k][1]);
        RS(BLENDOP, st[k][2]);
        RS(SEPARATEALPHABLENDENABLE, k == 4);
        RS(SRCBLENDALPHA, D3DBLEND_ONE);
        RS(DESTBLENDALPHA, D3DBLEND_ONE);
        RS(BLENDOPALPHA, D3DBLENDOP_MAX);
        for (int i = 0; i < 4; i++)
            w[i] = k == 0 ? s[i] * s[3] + d[i] * (1 - s[3]) : k == 1 ? d[i] - s[i] * k_[i] : k == 2 ? fminf(s[i], d[i]) : k == 3 ? s[i] * d[i] : i == 3 ? fmaxf(s[3], d[3]) : s[i];
        quad(0);
        g = pull_tex(t, 4);
        for (int i = 0; i < 16; i++) COLOR(name[k], g[i], pack(w), 1);
    }
    return good("factors, operations, separate alpha");
}
static int c_depth_stencil(void)
{
    IDirect3DTexture9 *t = target(A8, 8, 8);
    const DWORD *g;
    depth(D3DFMT_D24S8, 8, 8, 1, 5, 1);
    USE_VS(vs_pass);
    USE_PS(ps_const);
    f4(0, 1, 1, 1, 1);
    RS(ZENABLE, TRUE);
    RS(CULLMODE, D3DCULL_NONE);
    RS(STENCILENABLE, TRUE);
    RS(TWOSIDEDSTENCILMODE, TRUE);
    RS(STENCILPASS, D3DSTENCILOP_INCRSAT);
    RS(CCW_STENCILPASS, D3DSTENCILOP_DECR);
    RS(COLORWRITEENABLE, 0);
    area(0, 0, 4, 8);
    quad(0.25f); /* front face: 6 on the left */
    area(4, 0, 8, 8);
    quad_t(0.5f, 0, NULL, 0, 0, 1); /* back face: 4 on the right */
    RS(SCISSORTESTENABLE, FALSE);
    RS(TWOSIDEDSTENCILMODE, FALSE);
    RS(STENCILZFAIL, D3DSTENCILOP_REPLACE);
    RS(STENCILPASS, D3DSTENCILOP_KEEP);
    RS(STENCILREF, 9);
    RS(ZWRITEENABLE, FALSE);
    quad(0.4f); /* behind the left half: 9 there */
    RS(STENCILZFAIL, D3DSTENCILOP_KEEP);
    RS(COLORWRITEENABLE, 15);
    RS(ZENABLE, FALSE);
    RS(STENCILFUNC, D3DCMP_EQUAL);
    f4(0, 1, 0, 0, 1);
    quad(0);
    RS(STENCILREF, 4);
    f4(0, 0, 1, 0, 1);
    quad(0);
    g = pull_tex(t, 4);
    for (int i = 0; i < 64; i++) WANT("stencil", g[i], i % 8 < 4 ? 0xffff0000 : 0xff00ff00);
    return good("depth test, two-sided stencil, replace on depth fail");
}
static int c_rasterizer(void)
{
    static const float plane[4] = { 1, 0, 0, 0.125f }; /* x >= -0.125: pixel 4 and to the right */
    IDirect3DTexture9 *t = target(A8, 8, 8);
    const DWORD *g;
    USE_VS(vs_pass);
    USE_PS(ps_const);
    f4(0, 1, 1, 1, 1);
    area(2, 1, 5, 7);
    quad(0);
    g = pull_tex(t, 4);
    for (int i = 0; i < 64; i++) WANT("scissor", g[i], i % 8 >= 2 && i % 8 < 5 && i / 8 >= 1 && i / 8 < 7 ? ~0u : 0);
    RS(SCISSORTESTENABLE, FALSE);
    t = target(A8, 8, 8);
    D(SetClipPlane, 0, plane);
    RS(CLIPPLANEENABLE, 1);
    quad(0);
    RS(CLIPPLANEENABLE, 0);
    g = pull_tex(t, 4);
    for (int i = 0; i < 64; i++) WANT("clip plane", g[i], i % 8 >= 4 ? ~0u : 0);
    t = target(A8, 8, 8);
    RS(CULLMODE, D3DCULL_CW);
    quad(0);
    RS(CULLMODE, D3DCULL_CCW);
    quad_t(0, 0, NULL, 0, 0, 1);
    g = pull_tex(t, 4);
    for (int i = 0; i < 64; i++) WANT("culling", g[i], 0);
    depth(D3DFMT_D24S8, 8, 8, 0.5f, 0, 1);
    RS(ZENABLE, TRUE);
    RS(ZFUNC, D3DCMP_LESS);
    quad(0.6f); /* behind */
    g = pull_tex(t, 4);
    for (int i = 0; i < 64; i++) WANT("depth test", g[i], 0);
    RS(DEPTHBIAS, F(-0.2f));
    quad(0.6f); /* in front with the bias */
    g = pull_tex(t, 4);
    for (int i = 0; i < 64; i++) WANT("depth bias", g[i], ~0u);
    return good("scissor, clip plane, culling, depth bias");
}
static int c_multisample(void)
{
    static const float tri[3][9] = { { -1.1f, 1.1f, 0, 1, 0, 0, 0, 0, 0 }, { 0.93f, 0.71f, 0, 1, 0, 0, 0, 0, 0 }, { -0.77f, -1, 0, 1, 0, 0, 0, 0, 0 } };
    IDirect3DSurface9 *m;
    DWORD q = 0;
    if (FAILED(IDirect3D9_CheckDeviceMultiSampleType(d3d, 0, D3DDEVTYPE_HAL, A8, TRUE, D3DMULTISAMPLE_4_SAMPLES, &q))) return missing("no 4 samples");
    OK(D(CreateRenderTarget, 16, 16, A8, D3DMULTISAMPLE_4_SAMPLES, 0, FALSE, &m, NULL));
    own(m);
    USE_VS(vs_pass);
    USE_PS(ps_const);
    f4(0, 1, 1, 1, 1);
    for (int k = 0; k < 2; k++) {
        IDirect3DTexture9 *t = target(A8, 16, 16);
        const DWORD *g;
        int partial = 0;
        OK(D(SetRenderTarget, 0, m));
        D(Clear, 0, NULL, D3DCLEAR_TARGET, 0, 1, 0);
        if (k) { RS(MULTISAMPLEMASK, 5); quad(0); }
        else { D(SetVertexDeclaration, quad_decl); GO(DrawPrimitiveUP, D3DPT_TRIANGLELIST, 1, tri, 36); }
        OK(D(StretchRect, m, NULL, level_of(t, 0), NULL, D3DTEXF_NONE));
        g = pull_tex(t, 4);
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
static void answer(IDirect3DQuery9 *q, void *data, DWORD size)
{
    HRESULT hr;
    for (double t = now(); (hr = IDirect3DQuery9_GetData(q, data, size, D3DGETDATA_FLUSH)) == S_FALSE;) {
        if (now() - t > 20) die("query without an answer for 20 s", E_FAIL);
        Sleep(0);
    }
    if (FAILED(hr)) die("GetData", hr);
}
static IDirect3DQuery9 *query(D3DQUERYTYPE t) { IDirect3DQuery9 *q; OK(D(CreateQuery, t, &q)); return own(q); }
static int c_queries(void)
{
    IDirect3DQuery9 *occ, *ev = query(D3DQUERYTYPE_EVENT), *t0, *t1, *fr, *dj;
    DWORD n = 0;
    BOOL done = FALSE, disjoint = FALSE;
    UINT64 a = 0, b = 0, hz = 0;
    target(A8, 32, 32);
    occ = query(D3DQUERYTYPE_OCCLUSION);
    t0 = query(D3DQUERYTYPE_TIMESTAMP);
    t1 = query(D3DQUERYTYPE_TIMESTAMP);
    fr = query(D3DQUERYTYPE_TIMESTAMPFREQ);
    dj = query(D3DQUERYTYPE_TIMESTAMPDISJOINT);
    USE_VS(vs_pass);
    USE_PS(ps_const);
    IDirect3DQuery9_Issue(dj, D3DISSUE_BEGIN);
    IDirect3DQuery9_Issue(fr, D3DISSUE_END);
    IDirect3DQuery9_Issue(t0, D3DISSUE_END);
    IDirect3DQuery9_Issue(occ, D3DISSUE_BEGIN);
    area(3, 4, 13, 14);
    quad(0);
    IDirect3DQuery9_Issue(occ, D3DISSUE_END);
    IDirect3DQuery9_Issue(t1, D3DISSUE_END);
    IDirect3DQuery9_Issue(dj, D3DISSUE_END);
    IDirect3DQuery9_Issue(ev, D3DISSUE_END);
    answer(ev, &done, sizeof(done));
    WANT("event", done, TRUE);
    answer(occ, &n, sizeof(n));
    WANT("occlusion", n, 100);
    answer(dj, &disjoint, sizeof(disjoint));
    answer(fr, &hz, 8);
    answer(t0, &a, 8);
    answer(t1, &b, 8);
    if (!hz || (!disjoint && b < a)) return bad("timestamps %llu to %llu at %llu Hz", a, b, hz);
    return good("occlusion, event, timestamps");
}

/* ================================================================ checks: textures and formats */
/* Shows a texture in a target of the same size and reads it as floats. */
static const float *show(IDirect3DBaseTexture9 *v, UINT w, UINT h)
{
    IDirect3DTexture9 *t = target(F32, w, h);
    D(SetTexture, 0, v);
    point_filter(0);
    USE_VS(vs_pass);
    USE_PS(ps_tex);
    quad(0);
    D(SetTexture, 0, NULL);
    return pull_tex(t, 16);
}
static int c_float_targets(void)
{
    static const float a[4] = { 1.5f, -2, 100, 0.25f };
    static const struct { const char *name; D3DFORMAT f; UINT size, chan; } T[6] = { { "R16F", D3DFMT_R16F, 2, 1 }, { "G16R16F", D3DFMT_G16R16F, 4, 2 },
        { "A16B16G16R16F", F16, 8, 4 }, { "R32F", D3DFMT_R32F, 4, 1 }, { "G32R32F", D3DFMT_G32R32F, 8, 2 }, { "A32B32G32R32F", F32, 16, 4 } };
    IDirect3DTexture9 *t;
    const WORD *h;
    for (int i = 0; i < 6; i++) {
        const void *g;
        const float *l;
        if (!offered(T[i].f, D3DUSAGE_RENDERTARGET, D3DRTYPE_TEXTURE)) return bad("%s is no target", T[i].name);
        t = target(T[i].f, 4, 4);
        USE_VS(vs_pass);
        USE_PS(ps_const);
        f4(0, a[0], a[1], a[2], a[3]);
        quad(0);
        g = pull_tex(t, T[i].size);
        for (UINT k = 0; k < 16 * T[i].chan; k++) ABOUT(T[i].name, i < 3 ? half_float(((const WORD *)g)[k]) : ((const float *)g)[k], a[k % T[i].chan], 0);
        l = show((IDirect3DBaseTexture9 *)t, 4, 4);
        for (int k = 0; k < 64; k++) ABOUT("sampled", l[k], k % 4 < (int)T[i].chan ? a[k % 4] : 1, 0);
    }
    if (!offered(F16, D3DUSAGE_RENDERTARGET | D3DUSAGE_QUERY_POSTPIXELSHADER_BLENDING, D3DRTYPE_TEXTURE)) return bad("no blending in A16B16G16R16F");
    t = target(F16, 4, 4);
    USE_PS(ps_const);
    RS(ALPHABLENDENABLE, TRUE);
    RS(SRCBLEND, D3DBLEND_ONE);
    RS(DESTBLEND, D3DBLEND_ONE);
    for (int i = 0; i < 3; i++) quad(0);
    h = pull_tex(t, 8);
    for (int k = 0; k < 64; k++) ABOUT("blending above 1", half_float(h[k]), a[k % 4] * 3, 0);
    return good("6 formats, blending above 1");
}
static int c_color_formats(void)
{
    static const float a[4] = { 0.2f, 0.4f, 0.6f, 0.8f };
    static const WORD w16[4] = { 13107, 26214, 39321, 52428 };
    static const DWORD p8 = 0xcc336699, px8 = 0xff336699, p10 = 205 | 409 << 10 | 614 << 20 | 2u << 30;
    static const WORD p565 = 6 << 11 | 25 << 5 | 19, a1555 = 0xfc1f, a4444 = 0xf08c, v8u8 = 0x817f, a8l8 = 0x40c0, l16 = 0x8000;
    static const BYTE l8 = 200;
    static const DWORD q8 = 0x7f00817f, g16r16 = 0x8000ffff;
    static const struct { const char *name; D3DFORMAT f; UINT size; const void *want; } R[6] = { { "A8R8G8B8", A8, 4, &p8 }, { "X8R8G8B8", D3DFMT_X8R8G8B8, 4, &px8 },
        { "R5G6B5", D3DFMT_R5G6B5, 2, &p565 }, { "A2B10G10R10", D3DFMT_A2B10G10R10, 4, &p10 }, { "A16B16G16R16", D3DFMT_A16B16G16R16, 8, w16 }, { "G16R16", D3DFMT_G16R16, 4, w16 } };
    static const struct { const char *name; D3DFORMAT f; UINT size; const void *px; float want[4]; } T[9] = {
        { "L8", D3DFMT_L8, 1, &l8, { 200 / 255.0f, 200 / 255.0f, 200 / 255.0f, 1 } }, { "A8", D3DFMT_A8, 1, &l8, { 0, 0, 0, 200 / 255.0f } },
        { "A8L8", D3DFMT_A8L8, 2, &a8l8, { 192 / 255.0f, 192 / 255.0f, 192 / 255.0f, 64 / 255.0f } }, { "L16", D3DFMT_L16, 2, &l16, { 32768 / 65535.0f, 32768 / 65535.0f, 32768 / 65535.0f, 1 } },
        { "A1R5G5B5", D3DFMT_A1R5G5B5, 2, &a1555, { 1, 0, 1, 1 } }, { "A4R4G4B4", D3DFMT_A4R4G4B4, 2, &a4444, { 0, 8 / 15.0f, 12 / 15.0f, 1 } },
        { "V8U8", D3DFMT_V8U8, 2, &v8u8, { 1, -1, 1, 1 } }, { "Q8W8V8U8", D3DFMT_Q8W8V8U8, 4, &q8, { 1, -1, 0, 1 } }, { "G16R16", D3DFMT_G16R16, 4, &g16r16, { 1, 32768 / 65535.0f, 1, 1 } } };
    int n = 0;
    USE_VS(vs_pass);
    for (int i = 0; i < 6; i++) {
        IDirect3DTexture9 *t;
        const BYTE *g;
        if (!offered(R[i].f, D3DUSAGE_RENDERTARGET, D3DRTYPE_TEXTURE)) { if (i < 2) return bad("%s is no target", R[i].name); continue; }
        t = target(R[i].f, 4, 4);
        USE_PS(ps_const);
        f4(0, a[0], a[1], a[2], a[3]);
        quad(0);
        g = pull_tex(t, R[i].size);
        for (UINT k = 0; k < 16 * R[i].size; k++) if (!(i == 1 && k % 4 == 3) && abs(g[k] - ((const BYTE *)R[i].want)[k % R[i].size]) > (i >= 4)) /* X8 is undefined */
            return bad("%s: byte %u is %02x, want %02x", R[i].name, k % R[i].size, g[k], ((const BYTE *)R[i].want)[k % R[i].size]);
        n++;
    }
    for (int i = 0; i < 9; i++) {
        const float *g;
        if (!offered(T[i].f, 0, D3DRTYPE_TEXTURE)) continue;
        g = show((IDirect3DBaseTexture9 *)texture_with(T[i].f, 1, 1, T[i].px, T[i].size, 1), 1, 1);
        for (int k = 0; k < 4; k++) ABOUT(T[i].name, g[k], T[i].want[k], 0.0005);
        n++;
    }
    return good("%d of 15 formats offered", n);
}
static int c_srgb(void)
{
    DWORD px[8];
    IDirect3DTexture9 *t = target(F32, 8, 1), *v;
    const float *g;
    const DWORD *u;
    for (DWORD i = 0; i < 8; i++) px[i] = ARGB(128, i * 36, 255 - i * 36, 128);
    v = texture_with(A8, 8, 1, px, 32, 1);
    if (!offered(A8, D3DUSAGE_QUERY_SRGBREAD, D3DRTYPE_TEXTURE) || !offered(A8, D3DUSAGE_RENDERTARGET | D3DUSAGE_QUERY_SRGBWRITE, D3DRTYPE_TEXTURE)) return missing("no sRGB");
    D(SetTexture, 0, (IDirect3DBaseTexture9 *)v);
    point_filter(0);
    SS(0, SRGBTEXTURE, TRUE);
    USE_VS(vs_pass);
    USE_PS(ps_tex);
    quad(0);
    g = pull_tex(t, 16);
    for (int i = 0; i < 8; i++) {
        ABOUT("sRGB read", srgb(g[i * 4]) * 255, i * 36, 0.5); /* half a step of the stored value is allowed */
        ABOUT("alpha stays linear", g[i * 4 + 3], 128 / 255.0, 0.0001);
    }
    t = target(A8, 8, 1);
    RS(SRGBWRITEENABLE, TRUE);
    quad(0); /* and back: the same bytes */
    u = pull_tex(t, 4);
    for (int i = 0; i < 8; i++) COLOR("sRGB read and write", u[i], px[i], 1);
    t = target(A8, 8, 1);
    SS(0, SRGBTEXTURE, FALSE);
    quad(0);
    u = pull_tex(t, 4);
    for (int i = 0; i < 8; i++) {
        float c = (float)(i * 36) / 255;
        ABOUT("sRGB write", u[i] >> 16 & 255, srgb(c) * 255, 1.01);
    }
    return good("read, write and both");
}
static int c_dxt(void)
{
    static const BYTE c[2][8] = { { 0x1f, 0xf8, 0xe0, 0x07, 0x1b, 0xe4, 0x72, 0x8d }, { 0x34, 0x12, 0x78, 0x96, 0xe4, 0x1b, 0xff, 0x55 } };
    static const BYTE a[2][8] = { { 250, 10, 0x88, 0xc6, 0xfa, 0x05, 0x39, 0x77 }, { 30, 200, 0x88, 0xc6, 0xfa, 0x77, 0x39, 0x05 } };
    static const struct { const char *name; D3DFORMAT f; } T[4] = { { "DXT1", D3DFMT_DXT1 }, { "DXT3", D3DFMT_DXT3 }, { "DXT5", D3DFMT_DXT5 },
                                                                    { "ATI2", (D3DFORMAT)MAKEFOURCC('A', 'T', 'I', '2') } };
    bc_start();
    for (int f = 0; f < 4; f++) {
        float w[2][16][4];
        BYTE b[2][16];
        UINT size = f ? 16 : 8;
        const float *g;
        if (!offered(T[f].f, 0, D3DRTYPE_TEXTURE)) { if (f < 3) return bad("%s is not offered", T[f].name); continue; }
        for (int k = 0; k < 2; k++) {
            memcpy(b[k], a[k], 8);
            memcpy(b[k] + 8, c[k], 8);
            if (f == 3) { /* the first block is green, the second red */
                memcpy(b[k] + 8, a[1 - k], 8);
                for (int i = 0; i < 16; i++) { w[k][i][2] = 1; w[k][i][3] = 1; }
                bc_alpha(a[k], 0, 1, w[k]);
                bc_alpha(a[1 - k], 0, 0, w[k]);
                continue;
            }
            bc_color(c[k], f > 0, w[k]);
            if (f == 1) for (int i = 0; i < 16; i++) w[k][i][3] = (float)(a[k][i / 2] >> i % 2 * 4 & 15) / 15;
            if (f == 2) bc_alpha(a[k], 0, 3, w[k]);
        }
        g = show((IDirect3DBaseTexture9 *)(f ? texture_with(T[f].f, 8, 4, b, size * 2, 1) : texture_with(T[f].f, 8, 4, c, size * 2, 1)), 8, 4);
        /* 1 / 255 + 3% of the distance of the end points, which is at most 1: the tolerance of the D3D10 and D3D11 rules */
        for (int i = 0; i < 128; i++) bc_value(T[f].name, 0, -1, g[i], w[i % 32 / 16][i / 32 * 4 + i / 4 % 4][i % 4], 1.0f / 255 + 0.03f);
        bc_end(T[f].name, f < 3 ? BC_COLOR : BC_ALPHA);
    }
    return bc_result();
}
static int c_cube_volume(void)
{
    static const float dir[6][4] = { { 1, 0.1f, 0.1f }, { -1, 0.1f, 0.1f }, { 0.1f, 1, 0.1f }, { 0.1f, -1, 0.1f }, { 0.1f, 0.1f, 1 }, { 0.1f, 0.1f, -1 } };
    IDirect3DCubeTexture9 *c;
    IDirect3DVolumeTexture9 *v;
    D3DLOCKED_BOX b;
    IDirect3DTexture9 *t;
    const DWORD *g;
    OK(D(CreateCubeTexture, 2, 1, 0, A8, D3DPOOL_MANAGED, &c, NULL));
    own(c);
    for (DWORD i = 0; i < 6; i++) {
        D3DLOCKED_RECT r;
        OK(IDirect3DCubeTexture9_LockRect(c, (D3DCUBEMAP_FACES)i, 0, &r, NULL, 0));
        for (UINT k = 0; k < 4; k++) ((DWORD *)((BYTE *)r.pBits + k / 2 * (UINT)r.Pitch))[k % 2] = ARGB(255, i * 40, 250 - i * 40, 7);
        IDirect3DCubeTexture9_UnlockRect(c, (D3DCUBEMAP_FACES)i, 0);
    }
    USE_VS(vs_pass);
    USE_PS(ps_cube);
    D(SetTexture, 0, (IDirect3DBaseTexture9 *)c);
    point_filter(0);
    for (DWORD i = 0; i < 6; i++) {
        t = target(A8, 1, 1);
        quad_t(0, 0, dir[i], 0, 0, 0);
        COLOR("cube face", *(DWORD *)pull_tex(t, 4), ARGB(255, i * 40, 250 - i * 40, 7), 0);
    }
    OK(D(CreateVolumeTexture, 4, 4, 4, 1, 0, A8, D3DPOOL_MANAGED, &v, NULL));
    own(v);
    OK(IDirect3DVolumeTexture9_LockBox(v, 0, &b, NULL, 0));
    for (UINT i = 0; i < 64; i++) ((DWORD *)((BYTE *)b.pBits + i / 16 * (UINT)b.SlicePitch + i / 4 % 4 * (UINT)b.RowPitch))[i % 4] = ARGB(255, i / 16 * 60, i / 4 % 4 * 60, i % 4 * 60);
    IDirect3DVolumeTexture9_UnlockBox(v, 0);
    D(SetTexture, 0, (IDirect3DBaseTexture9 *)v);
    SS(0, MINFILTER, D3DTEXF_LINEAR);
    SS(0, MAGFILTER, D3DTEXF_LINEAR);
    SS(0, ADDRESSW, D3DTADDRESS_CLAMP);
    USE_PS(ps_vol);
    t = target(A8, 4, 4);
    quad_t(0, 0, NULL, 0.5f, 0, 0); /* half way between the slices 1 and 2 */
    g = pull_tex(t, 4);
    for (DWORD i = 0; i < 16; i++) COLOR("volume", g[i], ARGB(255, 90, i / 4 * 60, i % 4 * 60), 1);
    return good("6 faces, linear filter between slices");
}
static int c_depth_textures(void)
{
    IDirect3DTexture9 *z, *t;
    const float *g;
    if (!offered(INTZ, D3DUSAGE_DEPTHSTENCIL, D3DRTYPE_TEXTURE)) return missing("INTZ");
    z = texture(INTZ, 8, 8, 1, D3DUSAGE_DEPTHSTENCIL, D3DPOOL_DEFAULT);
    t = target(A8, 8, 8);
    (void)t;
    OK(D(SetDepthStencilSurface, level_of(z, 0)));
    D(Clear, 0, NULL, D3DCLEAR_ZBUFFER | D3DCLEAR_STENCIL, 0, 1, 0);
    RS(ZENABLE, TRUE);
    USE_VS(vs_pass);
    USE_PS(ps_const);
    area(0, 0, 4, 8);
    quad(0.25f);
    area(4, 0, 8, 6);
    quad(0.75f);
    RS(SCISSORTESTENABLE, FALSE);
    RS(ZENABLE, FALSE);
    g = show((IDirect3DBaseTexture9 *)z, 8, 8);
    for (int i = 0; i < 64; i++) ABOUT("INTZ", g[i * 4], i % 8 < 4 ? 0.25 : i / 8 < 6 ? 0.75 : 1, 0.0001);
    return good("INTZ: drawn into and read");
}
static int c_shadow_maps(void)
{
    static const struct { const char *name; D3DFORMAT f; } T[3] = { { "D16", D3DFMT_D16 }, { "D24X8", D3DFMT_D24X8 }, { "D24S8", D3DFMT_D24S8 } };
    int n = 0;
    for (int k = 0; k < 3; k++) {
        IDirect3DTexture9 *z, *t;
        const float *g;
        if (!offered(T[k].f, D3DUSAGE_DEPTHSTENCIL, D3DRTYPE_TEXTURE)) continue;
        z = texture(T[k].f, 2, 1, 1, D3DUSAGE_DEPTHSTENCIL, D3DPOOL_DEFAULT);
        target(A8, 2, 1);
        OK(D(SetDepthStencilSurface, level_of(z, 0)));
        D(Clear, 0, NULL, D3DCLEAR_ZBUFFER, 0, 1, 0);
        RS(ZENABLE, TRUE);
        USE_VS(vs_pass);
        USE_PS(ps_const);
        area(0, 0, 1, 1);
        quad(0.2f);
        area(1, 0, 2, 1);
        quad(0.8f);
        RS(SCISSORTESTENABLE, FALSE);
        RS(ZENABLE, FALSE);
        t = target(F32, 8, 1);
        D(SetTexture, 0, (IDirect3DBaseTexture9 *)z);
        point_filter(0);
        SS(0, MINFILTER, D3DTEXF_LINEAR);
        SS(0, MAGFILTER, D3DTEXF_LINEAR);
        f4(0, 0.5f, 0, 0, 0);
        USE_PS(ps_proj);
        quad(0);
        D(SetTexture, 0, NULL);
        g = pull_tex(t, 16);
        for (int i = 0; i < 8; i++) {
            float x = (((float)i + 0.5f) / 8 - 0.25f) * 2;
            ABOUT(T[k].name, g[i * 4], x < 0 ? 0 : x > 1 ? 1 : x, 0.01);
        }
        n++;
    }
    return n ? good("%d of 3 formats offered, filtered comparison", n) : missing("no depth format as a texture");
}
static int c_samplers(void)
{
    static const DWORD px[4] = { 0xff000010, 0xff000020, 0xff000030, 0xff000040 }, border = 0xff336600;
    static const struct { D3DTEXTUREADDRESS m; const char *name; float u[4]; int want[4]; } T[5] = {
        { D3DTADDRESS_WRAP, "wrap", { 1.125f, -0.125f, 2.4f, -1.9f }, { 0, 3, 1, 0 } }, { D3DTADDRESS_MIRROR, "mirror", { 1.125f, -0.125f, 1.9f, -1.125f }, { 3, 0, 0, 3 } },
        { D3DTADDRESS_CLAMP, "clamp", { 1.125f, -0.125f, 9, 0.4f }, { 3, 0, 3, 1 } }, { D3DTADDRESS_BORDER, "border", { 1.125f, -0.125f, 0.6f, 9 }, { 4, 4, 2, 4 } },
        { D3DTADDRESS_MIRRORONCE, "mirror once", { 1.125f, -0.4f, -3, -0.9f }, { 3, 1, 3, 3 } } };
    static DWORD level[7][4096];
    IDirect3DTexture9 *v = texture_with(A8, 4, 1, px, 16, 1), *t;
    int n = 0;
    USE_VS(vs_pass);
    USE_PS(ps_tex);
    D(SetTexture, 0, (IDirect3DBaseTexture9 *)v);
    point_filter(0);
    SS(0, BORDERCOLOR, border);
    for (int k = 0; k < 5; k++) {
        static const DWORD cap[5] = { D3DPTADDRESSCAPS_WRAP, D3DPTADDRESSCAPS_MIRROR, D3DPTADDRESSCAPS_CLAMP, D3DPTADDRESSCAPS_BORDER, D3DPTADDRESSCAPS_MIRRORONCE };
        if (!(caps.TextureAddressCaps & cap[k])) continue;
        SS(0, ADDRESSU, T[k].m);
        for (int i = 0; i < 4; i++) {
            const float c[4] = { T[k].u[i], 0.5f, 0, 0 };
            t = target(A8, 1, 1);
            quad_t(0, 0, c, 0, 0, 0);
            COLOR(T[k].name, *(DWORD *)pull_tex(t, 4), T[k].want[i] == 4 ? border : px[T[k].want[i]], 0);
        }
        n++;
    }
    /* mipmaps: explicit level, bias, largest level; anisotropy with 16 texels along x and 1 along y */
    v = texture(A8, 64, 64, 7, 0, D3DPOOL_MANAGED);
    for (UINT l = 0; l < 7; l++) {
        for (int i = 0; i < 4096; i++) level[l][i] = ARGB(255, l * 40, 0, 0);
        upload(v, l, level[l], 4 * (64u >> l), 64u >> l);
    }
    D(SetTexture, 0, (IDirect3DBaseTexture9 *)v);
    USE_VS(vs_3pass);
    for (int k = 0; k < 5; k++) {
        static const char *const name[5] = { "explicit level", "bias", "MAXMIPLEVEL", "trilinear", "anisotropy" };
        float bias = k == 1 ? 3 : 0, got, want = k == 0 ? 2 : k == 1 ? 3 : k == 2 ? 5 : 4;
        point_filter(0);
        SS(0, MIPFILTER, k > 2 ? D3DTEXF_LINEAR : D3DTEXF_POINT);
        if (k > 2) { SS(0, MINFILTER, k == 4 ? D3DTEXF_ANISOTROPIC : D3DTEXF_LINEAR); SS(0, MAGFILTER, D3DTEXF_LINEAR); SS(0, MAXANISOTROPY, 16); }
        D(SetSamplerState, 0, D3DSAMP_MIPMAPLODBIAS, F(bias));
        SS(0, MAXMIPLEVEL, k == 2 ? 5 : 0);
        t = target(A8, 64, 64);
        if (k == 0) { f4(0, 2, 0, 0, 0); USE_PS(ps_3lod); }
        else if (k < 3) { f4(0, 1 / 64.0f, 0, 0, 1 / 64.0f); USE_PS(ps_3grad); }
        else { f4(0, 16 / 64.0f, 0, 0, 1 / 64.0f); USE_PS(ps_3grad); }
        quad(0);
        got = (float)(((DWORD *)pull_tex(t, 4))[2080] >> 16 & 255) / 40;
        if (k < 4) ABOUT(name[k], got, want, 0.1);
        else if (got > 1) return bad("anisotropy 16: level %g", got);
    }
    return good("%d of 5 address modes offered, levels, bias, anisotropy", n);
}
static int c_mipmaps(void)
{
    static const DWORD q[4] = { 0xff000000, 0xffff0000, 0xff00ff00, 0xff4080ff };
    DWORD px[64];
    IDirect3DTexture9 *m, *t;
    const DWORD *g;
    if (!(caps.Caps2 & D3DCAPS2_CANAUTOGENMIPMAP)) return missing("D3DCAPS2_CANAUTOGENMIPMAP");
    for (int i = 0; i < 64; i++) px[i] = q[i / 32 * 2 + i % 8 / 4];
    m = texture(A8, 8, 8, 0, D3DUSAGE_AUTOGENMIPMAP, D3DPOOL_MANAGED);
    upload(m, 0, px, 32, 8);
    IDirect3DTexture9_GenerateMipSubLevels(m);
    D(SetTexture, 0, (IDirect3DBaseTexture9 *)m);
    point_filter(0);
    SS(0, MIPFILTER, D3DTEXF_POINT);
    USE_VS(vs_3pass);
    USE_PS(ps_3lod);
    for (int k = 2; k < 4; k++) {
        t = target(A8, 2, 2);
        f4(0, (float)k, 0, 0, 0);
        quad(0);
        g = pull_tex(t, 4);
        for (int i = 0; i < 4; i++) COLOR(k == 2 ? "level 2" : "level 3", g[i], k == 2 ? q[i] : ARGB(255, (255 + 64 + 2) / 4, (255 + 128 + 2) / 4, 64), 2);
    }
    return good("levels made by the driver");
}
static int c_copies(void)
{
    DWORD px[64];
    IDirect3DTexture9 *a = target(A8, 8, 8), *b = target(A8, 16, 16), *s = texture(A8, 8, 8, 1, 0, D3DPOOL_SYSTEMMEM), *d;
    const RECT r = { 2, 3, 6, 7 };
    const POINT at = { 1, 1 };
    const DWORD *g;
    const float *f;
    for (DWORD i = 0; i < 64; i++) px[i] = ARGB(255, i * 3, 255 - i, i);
    upload(s, 0, px, 32, 8);
    OK(D(ColorFill, level_of(a, 0), NULL, 0xff112233));
    OK(D(ColorFill, level_of(a, 0), &r, 0xff445566));
    g = pull_tex(a, 4);
    for (int i = 0; i < 64; i++) WANT("ColorFill", g[i], no_draw || !(i % 8 >= 2 && i % 8 < 6 && i / 8 >= 3 && i / 8 < 7) ? 0xff112233 : 0xff445566);
    OK(D(UpdateSurface, level_of(s, 0), &r, level_of(a, 0), &at));
    g = pull_tex(a, 4);
    for (int i = 0; i < 64; i++) {
        int x = i % 8, y = i / 8, in = x >= 1 && x < 5 && y >= 1 && y < 5;
        WANT("UpdateSurface", g[i], in ? px[(y + 2) * 8 + x + 1] : x >= 2 && x < 6 && y >= 3 && y < 7 ? 0xff445566 : 0xff112233);
    }
    d = texture(A8, 8, 8, 1, 0, D3DPOOL_DEFAULT);
    OK(D(UpdateTexture, (IDirect3DBaseTexture9 *)s, (IDirect3DBaseTexture9 *)d));
    f = show((IDirect3DBaseTexture9 *)d, 8, 8);
    for (int i = 0; i < 64; i++) ABOUT("UpdateTexture", f[i * 4], (float)(px[i] >> 16 & 255) / 255, 0.0001);
    if (!no_draw) OK(D(StretchRect, level_of(a, 0), &r, level_of(b, 0), NULL, D3DTEXF_POINT)); /* 4 x 4 to 16 x 16 */
    memcpy(px, pull_tex(a, 4), sizeof(px));
    g = pull_tex(b, 4);
    for (int i = 0; i < 256; i++) WANT("StretchRect", g[i], px[(3 + i / 64) * 8 + 2 + i % 16 / 4]);
    return good("ColorFill, UpdateSurface, UpdateTexture, StretchRect");
}
static int c_state_blocks(void)
{
    IDirect3DStateBlock9 *b;
    IDirect3DTexture9 *t = target(A8, 4, 4);
    const DWORD *g;
    DWORD v = 0;
    OK(D(BeginStateBlock));
    RS(COLORWRITEENABLE, 5);
    f4(0, 1, 1, 1, 1);
    OK(D(EndStateBlock, &b));
    own(b);
    f4(0, 0, 0, 0, 0);
    RS(COLORWRITEENABLE, 15);
    OK(IDirect3DStateBlock9_Apply(b));
    D(GetRenderState, D3DRS_COLORWRITEENABLE, &v);
    WANT("state after Apply", v, 5);
    USE_VS(vs_pass);
    USE_PS(ps_const);
    quad(0);
    g = pull_tex(t, 4);
    for (int i = 0; i < 16; i++) WANT("drawn with the block", g[i], 0x00ff00ff);
    return good("recorded and applied");
}
static int c_dynamic_buffers(void)
{
    IDirect3DVertexBuffer9 *b;
    IDirect3DTexture9 *t = target(A8, 8, 1);
    const DWORD *g;
    OK(D(CreateVertexBuffer, 8 * sizeof(ffv), D3DUSAGE_DYNAMIC | D3DUSAGE_WRITEONLY, FF_FVF, D3DPOOL_DEFAULT, &b, NULL));
    own(b);
    diffuse_only();
    D(SetFVF, FF_FVF);
    D(SetStreamSource, 0, b, 0, sizeof(ffv));
    for (DWORD k = 0; k < 8; k++) { /* even: new memory, odd: the second half of it; earlier draws keep their data */
        ffv *v;
        UINT first = k & 1 ? 4 : 0;
        OK(IDirect3DVertexBuffer9_Lock(b, first * sizeof(ffv), 4 * sizeof(ffv), (void **)&v, k & 1 ? D3DLOCK_NOOVERWRITE : D3DLOCK_DISCARD));
        for (int i = 0; i < 4; i++) v[i] = (ffv){ (float)k + (float)(i & 1) - 0.5f, (float)(i >> 1) - 0.5f, 0, 1, ARGB(255, k * 30, 255 - k * 30, 9), 0, 0, 0, 0, 0 };
        OK(IDirect3DVertexBuffer9_Unlock(b));
        GO(DrawPrimitive, D3DPT_TRIANGLESTRIP, first, 2);
    }
    g = pull_tex(t, 4);
    for (DWORD k = 0; k < 8; k++) COLOR("draw", g[k], ARGB(255, k * 30, 255 - k * 30, 9), 0);
    return good("discard and no overwrite");
}
static int c_clear(void)
{
    static const D3DRECT r[2] = { { 0, 0, 2, 2 }, { 5, 4, 8, 8 } };
    IDirect3DTexture9 *t = target(A8, 8, 8);
    const DWORD *g;
    depth(D3DFMT_D24S8, 8, 8, 1, 0, 1);
    D(Clear, 0, NULL, D3DCLEAR_TARGET, 0xff102030, 1, 0);
    if (!no_draw) D(Clear, 2, r, D3DCLEAR_TARGET | D3DCLEAR_ZBUFFER, 0xff405060, 0.25f, 0);
    RS(ZENABLE, TRUE);
    USE_VS(vs_pass);
    USE_PS(ps_const);
    f4(0, 1, 1, 1, 1);
    RS(COLORWRITEENABLE, 1); /* red to 255 where the depth is still 1 */
    quad(0.5f);
    g = pull_tex(t, 4);
    for (int i = 0; i < 64; i++) {
        int x = i % 8, y = i / 8, in = (x < 2 && y < 2) || (x >= 5 && y >= 4);
        WANT("rectangle", g[i], in ? 0xff405060 : 0xffff2030);
    }
    return good("rectangles of color and depth");
}
static void scene_init(void);
static int c_reset(void);

/* The first draw with a pixel shader that no pipeline had before: a driver may link such a pipeline from parts first. In later rounds
 * the pipeline is there already. All cases run, so the text names every wrong one. */
static int c_new_shader(void)
{
    static const float v[4] = { 0.25f, 0.5f, 0.75f, 0.125f }, texel[4] = { 0.5f, 0.25f, 1, 0.75f };
    static const char *const name[8] = { "color", "flat color", "first of 4 values", "last of 4 values", "2 of 4 values", "texture", "color to PS 2", "texcoord to PS 2" };
    static const float want[8][4] = { { 1, 0.6f, 0.4f, 0.2f }, { 1, 0.6f, 0.4f, 0.2f }, { 0.125f, 0.75f, 0.5f, 0.25f }, { 1.5f, 0.75f, 0.375f, 2.25f },
                                      { 1, 2, 3, 0.5f }, { 0.75f, 1, 0.25f, 0.5f }, { 1, 0.2f, 0.4f, 0.6f }, { 0.75f, 0.125f, 0.25f, 0.5f } };
    char list[200] = "";
    for (int i = 0; i < 8; i++) {
        IDirect3DTexture9 *t = target(F32, 4, 4);
        const float *g;
        if (i > 5) USE_VS(vs_pass); else USE_VS(vs_3new);
        switch (i) {
        case 0: case 1: USE_PS(ps_3new_color); break; /* flat is a state of the pipeline, so this is a new one too */
        case 2: USE_PS(ps_3new_first); break;
        case 3: USE_PS(ps_3new_last); break;
        case 4: USE_PS(ps_3new_two); break;
        case 5: USE_PS(ps_3new_tex); D(SetTexture, 0, (IDirect3DBaseTexture9 *)texture_with(F32, 1, 1, texel, 16, 1)); point_filter(0); break;
        case 6: USE_PS(ps_new_color); break;
        default: USE_PS(ps_new_uv);
        }
        RS(SHADEMODE, i == 1 ? D3DSHADE_FLAT : D3DSHADE_GOURAUD);
        quad_t(0, 0xff336699u, v, 0, 0, 0);
        D(SetTexture, 0, NULL);
        g = pull_tex(t, 16);
        for (int k = 0; k < 64; k++) if (!(fabsf(g[k] - want[i][k % 4]) < 2e-3f)) {
            size_t at = strlen(list);
            snprintf(list + at, sizeof(list) - at, "%s%s (got %g, want %g)", at ? ", " : "", name[i], g[k], want[i][k % 4]);
            break;
        }
    }
    return *list ? bad("wrong: %s", list) : good("8 pipelines: values from the vertex shader and a texture");
}
/* Write mask 0 beside a target that is written: the draw must not be left out. */
static int c_write_mask_0(void)
{
    IDirect3DTexture9 *t[2];
    const DWORD *g;
    if (caps.NumSimultaneousRTs < 2 || !(caps.PrimitiveMiscCaps & D3DPMISCCAPS_INDEPENDENTWRITEMASKS)) return missing("write masks per target");
    for (int i = 0; i < 2; i++) { t[i] = target(A8, 4, 4); D(Clear, 0, NULL, D3DCLEAR_TARGET, 0x33333333u, 1, 0); }
    for (int i = 0; i < 2; i++) { OK(D(SetRenderTarget, (DWORD)i, level_of(t[i], 0))); f4(i, 1, 0.2f, 0.4f, 0.6f); }
    RS(COLORWRITEENABLE, 0);
    RS(COLORWRITEENABLE1, 15);
    USE_VS(vs_pass);
    USE_PS(ps_four);
    quad(0);
    D(SetRenderTarget, 1, NULL);
    g = pull_tex(t[0], 4);
    for (int i = 0; i < 16; i++) COLOR("target with mask 0", g[i], 0x33333333u, 0);
    g = pull_tex(t[1], 4);
    for (int i = 0; i < 16; i++) COLOR("target beside it", g[i], 0x99ff3366u, 0);
    return good("beside a written target");
}
static const feature FEATURES[] = { /* names: at most 20 characters */
    { "VERTEX FORMATS", c_vertex_formats }, { "10 BIT VERTICES", c_10_bit_vertices }, { "DRAW CALLS", c_draw_calls }, { "INSTANCING", c_instancing }, { "VS CONSTANTS", c_vs_constants },
    { "FLOW CONTROL", c_flow_control }, { "PIXEL SHADER 2", c_ps_2 }, { "PIXEL SHADER 3", c_ps_3 }, { "VERTEX TEXTURE", c_vertex_texture },
    { "TRANSFORM AND LIGHT", c_transform_light }, { "TEXTURE STAGES", c_texture_stages }, { "FOG", c_fog }, { "ALPHA TEST", c_alpha_test },
    { "POINT SPRITES", c_point_sprites }, { "POINT SPRITES PS 2", c_point_sprites_2 }, { "4 TARGETS", c_four_targets }, { "BLENDING", c_blending }, { "DEPTH AND STENCIL", c_depth_stencil },
    { "RASTERIZER", c_rasterizer }, { "MULTISAMPLE", c_multisample }, { "QUERIES", c_queries }, { "FLOAT TARGETS", c_float_targets },
    { "COLOR FORMATS", c_color_formats }, { "SRGB", c_srgb }, { "DXT TEXTURES", c_dxt }, { "CUBE AND VOLUME", c_cube_volume },
    { "INTZ DEPTH TEXTURE", c_depth_textures }, { "SHADOW MAPS", c_shadow_maps }, { "SAMPLERS", c_samplers }, { "MIPMAPS", c_mipmaps },
    { "COPIES", c_copies }, { "STATE BLOCKS", c_state_blocks }, { "DYNAMIC BUFFERS", c_dynamic_buffers }, { "CLEAR", c_clear },
    { "NEW PIXEL SHADER", c_new_shader }, { "WRITE MASK 0", c_write_mask_0 }, { "DEVICE RESET", c_reset },
};

/* ================================================================ scene */
#define SHADOW 1024
#define BOXES 24
#define GRID 48
#define SPARKS 96
static IDirect3DTexture9 *tiles, *waves, *shadow, *hdr, *depth_tex, *hud_tex, *white;
static IDirect3DSurface9 *shadow_rt, *shadow_ds, *hdr_rt, *hdr_ds;
static IDirect3DVertexBuffer9 *knot_vb, *box_vb, *ring_vb, *grid_vb, *spark_vb;
static IDirect3DIndexBuffer9 *knot_ib, *box_ib, *grid_ib;
static IDirect3DVertexDeclaration9 *mesh_decl, *box_decl, *pos_decl;
static IDirect3DVertexShader9 *s_mesh, *s_box, *s_pool, *s_shadow, *s_sprite, *s_pass, *s_3pass;
static IDirect3DPixelShader9 *s_lit, *s_post, *s_glow, *s_tex, *s_black;
static struct { IDirect3DQuery9 *t0, *t1, *fr, *dj; int used; } timer[4];

static void scene_init(void)
{
    static const D3DVERTEXELEMENT9 qe[4] = { { 0, 0, D3DDECLTYPE_FLOAT4, 0, D3DDECLUSAGE_POSITION, 0 }, { 0, 16, D3DDECLTYPE_D3DCOLOR, 0, D3DDECLUSAGE_COLOR, 0 },
                                             { 0, 20, D3DDECLTYPE_FLOAT4, 0, D3DDECLUSAGE_TEXCOORD, 0 }, D3DDECL_END() };
    static const D3DVERTEXELEMENT9 be[6] = { { 0, 0, D3DDECLTYPE_FLOAT3, 0, D3DDECLUSAGE_POSITION, 0 }, { 0, 12, D3DDECLTYPE_FLOAT3, 0, D3DDECLUSAGE_NORMAL, 0 },
        { 0, 24, D3DDECLTYPE_FLOAT2, 0, D3DDECLUSAGE_TEXCOORD, 0 }, { 1, 0, D3DDECLTYPE_FLOAT4, 0, D3DDECLUSAGE_TEXCOORD, 1 }, { 1, 16, D3DDECLTYPE_D3DCOLOR, 0, D3DDECLUSAGE_COLOR, 0 }, D3DDECL_END() };
    static const D3DVERTEXELEMENT9 pe[2] = { { 0, 0, D3DDECLTYPE_FLOAT4, 0, D3DDECLUSAGE_POSITION, 0 }, D3DDECL_END() };
    D3DVERTEXELEMENT9 me[4];
    static vertex v[KNOT_VERTS];
    static WORD ix[KNOT_INDICES], gx[GRID * GRID * 6];
    static DWORD px[256 * 256];
    static float g[(GRID + 1) * (GRID + 1)][4], h[64 * 64], sp[SPARKS][4];
    static const DWORD one = ~0u;
    vertex bv[24];
    WORD bx[36];
    struct { float i[4]; DWORD c; } ring[BOXES];
    keep = 1;
    memcpy(me, be, 3 * sizeof(*be));
    me[3] = be[5];
    OK(D(CreateStateBlock, D3DSBT_ALL, &defaults));
    own(defaults);
    OK(D(GetBackBuffer, 0, 0, D3DBACKBUFFER_TYPE_MONO, &back));
    own(back);
    quad_decl = mk_decl(qe);
    mesh_decl = mk_decl(me);
    box_decl = mk_decl(be);
    pos_decl = mk_decl(pe);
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
    for (int i = 0; i < BOXES; i++) {
        float a = 6.2831853f * (float)i / BOXES;
        ring[i].i[0] = a; ring[i].i[1] = 3.1f; ring[i].i[2] = i & 1 ? 1.3f : -0.9f; ring[i].i[3] = 0.17f;
        ring[i].c = ARGB(255, 128 + 120 * cosf(a), 128 + 120 * cosf(a + 2.1f), 128 + 120 * cosf(a + 4.2f));
    }
    ring_vb = vertices(ring, sizeof(ring));
    for (int i = 0; i < (GRID + 1) * (GRID + 1); i++) {
        g[i][0] = (float)(i % (GRID + 1)) / GRID * 10 - 5; g[i][1] = 0; g[i][2] = (float)(i / (GRID + 1)) / GRID * 10 - 5; g[i][3] = 1;
    }
    for (int i = 0; i < GRID * GRID; i++) {
        int a = i / GRID * (GRID + 1) + i % GRID;
        const int c[6] = { a, a + 1, a + GRID + 1, a + GRID + 1, a + 1, a + GRID + 2 };
        for (int k = 0; k < 6; k++) gx[i * 6 + k] = (WORD)c[k];
    }
    grid_vb = vertices(g, sizeof(g));
    grid_ib = indices(gx, sizeof(gx), D3DFMT_INDEX16);
    for (int i = 0; i < SPARKS; i++) { sp[i][0] = (float)i * 2.4f; sp[i][1] = 0.25f + 0.2f * (float)(i % 7) / 7; sp[i][2] = (float)(i * 37 % SPARKS) / SPARKS; sp[i][3] = 0.6f + (float)(i % 5) * 0.2f; }
    spark_vb = vertices(sp, sizeof(sp));
    for (int i = 0; i < 65536; i++) px[i] = tile_texel(i % 256, i / 256, 256) | 0xff000000;
    tiles = texture(A8, 256, 256, 0, D3DUSAGE_AUTOGENMIPMAP, D3DPOOL_MANAGED);
    upload(tiles, 0, px, 1024, 256);
    white = texture_with(A8, 1, 1, &one, 4, 1);
    for (int i = 0; i < 4096; i++) {
        float x = (float)(i % 64) * 6.2831853f / 64, y = (float)(i / 64) * 6.2831853f / 64;
        h[i] = 0.5f + 0.2f * sinf(x * 2 + y) + 0.17f * sinf(y * 3 - x) + 0.1f * sinf(x * 5 + y * 4);
    }
    waves = texture_with(D3DFMT_R32F, 64, 64, h, 256, 64);
    shadow = texture(D3DFMT_D24S8, SHADOW, SHADOW, 1, D3DUSAGE_DEPTHSTENCIL, D3DPOOL_DEFAULT);
    shadow_ds = level_of(shadow, 0);
    shadow_rt = level_of(texture(D3DFMT_R5G6B5, SHADOW, SHADOW, 1, D3DUSAGE_RENDERTARGET, D3DPOOL_DEFAULT), 0);
    hdr = texture(F16, W, H, 1, D3DUSAGE_RENDERTARGET, D3DPOOL_DEFAULT);
    hdr_rt = level_of(hdr, 0);
    depth_tex = texture(offered(INTZ, D3DUSAGE_DEPTHSTENCIL, D3DRTYPE_TEXTURE) ? INTZ : D3DFMT_D24S8, W, H, 1, D3DUSAGE_DEPTHSTENCIL, D3DPOOL_DEFAULT);
    hdr_ds = level_of(depth_tex, 0);
    hud_tex = texture(A8, W, H, 1, D3DUSAGE_DYNAMIC, D3DPOOL_DEFAULT);
    s_mesh = mk_vs(vs_3mesh_dxbc); s_box = mk_vs(vs_3box_dxbc); s_pool = mk_vs(vs_3pool_dxbc); s_shadow = mk_vs(vs_shadow_dxbc);
    s_sprite = mk_vs(vs_3sprite_dxbc); s_pass = mk_vs(vs_pass_dxbc); s_3pass = mk_vs(vs_3pass_dxbc);
    s_lit = mk_ps(ps_3lit_dxbc); s_post = mk_ps(ps_3post_dxbc); s_glow = mk_ps(ps_3glow_dxbc); s_tex = mk_ps(ps_tex_dxbc); s_black = mk_ps(ps_const_dxbc);
    for (int i = 0; i < 4; i++) {
        timer[i].t0 = query(D3DQUERYTYPE_TIMESTAMP); timer[i].t1 = query(D3DQUERYTYPE_TIMESTAMP);
        timer[i].fr = query(D3DQUERYTYPE_TIMESTAMPFREQ); timer[i].dj = query(D3DQUERYTYPE_TIMESTAMPDISJOINT);
        timer[i].used = 0;
    }
    keep = 0;
}
static void set_mat(UINT reg, mat m) { D(SetVertexShaderConstantF, reg, (const float *)&m, 4); }
static void draw_knot(mat world, const float *c)
{
    set_mat(4, world);
    if (c) f4(2, c[0], c[1], c[2], 1);
    D(SetVertexDeclaration, mesh_decl);
    D(SetStreamSource, 0, knot_vb, 0, sizeof(vertex));
    D(SetIndices, knot_ib);
    D(DrawIndexedPrimitive, D3DPT_TRIANGLELIST, 0, 0, KNOT_VERTS, 0, KNOT_INDICES / 3);
}
static void read_timer(int i) /* the frame that used this slot 4 frames ago; without waiting */
{
    UINT64 a, b, hz;
    BOOL dj;
    if (!timer[i].used || IDirect3DQuery9_GetData(timer[i].dj, &dj, sizeof(dj), 0) != S_OK || dj || IDirect3DQuery9_GetData(timer[i].fr, &hz, 8, 0) != S_OK || !hz) return;
    if (IDirect3DQuery9_GetData(timer[i].t0, &a, 8, 0) != S_OK || IDirect3DQuery9_GetData(timer[i].t1, &b, 8, 0) != S_OK || b < a) return;
    gpu_ms = (double)(b - a) * 1000 / (double)hz;
    gpu_sum += gpu_ms;
    gpu_n++;
}
static void api_scene(float t)
{
    static const float copper[4] = { 1.2f, 0.7f, 0.35f, 1 };
    v3 cam = V(6.4f * sinf(t * 0.2f), 3.2f + 0.7f * sinf(t * 0.31f), -6.4f * cosf(t * 0.2f)), sun = norm(V(0.5f, 0.9f, -0.35f));
    mat k = place(V(0, 2.0f, 0), t * 0.6f, t * 0.37f, 0.95f);
    int i = (int)(frames & 3);
    read_timer(i);
    timer[i].used = 1;
    IDirect3DQuery9_Issue(timer[i].dj, D3DISSUE_BEGIN);
    IDirect3DQuery9_Issue(timer[i].fr, D3DISSUE_END);
    IDirect3DQuery9_Issue(timer[i].t0, D3DISSUE_END);
    set_mat(0, mmul(perspective(0.95f, (float)W / H, 0.1f, 60), look_at(cam, V(0, 1.2f, 0))));
    set_mat(8, mmul(ortho(10, 0.5f, 20), look_at(V(sun.x * 10, sun.y * 10, sun.z * 10), V(0, 0, 0))));
    f4(0, cam.x, cam.y, cam.z, t);
    f4(1, sun.x, sun.y, sun.z, 0);
    RS(CULLMODE, D3DCULL_NONE);
    RS(ZENABLE, TRUE);
    RS(ZFUNC, D3DCMP_LESSEQUAL);

    D(SetDepthStencilSurface, NULL);
    D(SetRenderTarget, 0, shadow_rt);
    D(SetDepthStencilSurface, shadow_ds);
    D(Clear, 0, NULL, D3DCLEAR_ZBUFFER, 0, 1, 0);
    RS(COLORWRITEENABLE, 0);
    D(SetVertexShader, s_shadow);
    D(SetPixelShader, s_black);
    draw_knot(k, NULL);
    RS(COLORWRITEENABLE, 15);

    D(SetDepthStencilSurface, NULL);
    D(SetRenderTarget, 0, hdr_rt);
    D(SetDepthStencilSurface, hdr_ds);
    D(Clear, 0, NULL, D3DCLEAR_TARGET | D3DCLEAR_ZBUFFER, 0xff03060c, 1, 0);
    D(SetPixelShader, s_lit);
    D(SetTexture, 0, (IDirect3DBaseTexture9 *)tiles);
    SS(0, MINFILTER, D3DTEXF_ANISOTROPIC);
    SS(0, MAGFILTER, D3DTEXF_LINEAR);
    SS(0, MIPFILTER, D3DTEXF_LINEAR);
    SS(0, MAXANISOTROPY, 8);
    SS(0, SRGBTEXTURE, TRUE);
    D(SetTexture, 1, (IDirect3DBaseTexture9 *)shadow);
    point_filter(1);
    SS(1, MINFILTER, D3DTEXF_LINEAR);
    SS(1, MAGFILTER, D3DTEXF_LINEAR);
    D(SetVertexShader, s_mesh);
    draw_knot(k, copper);
    D(SetVertexShader, s_box);
    D(SetVertexDeclaration, box_decl);
    D(SetStreamSource, 0, box_vb, 0, sizeof(vertex));
    D(SetStreamSource, 1, ring_vb, 0, 20);
    D(SetStreamSourceFreq, 0, D3DSTREAMSOURCE_INDEXEDDATA | BOXES);
    D(SetStreamSourceFreq, 1, D3DSTREAMSOURCE_INSTANCEDATA | 1);
    D(SetIndices, box_ib);
    D(DrawIndexedPrimitive, D3DPT_TRIANGLELIST, 0, 0, 24, 0, 12);
    D(SetStreamSourceFreq, 0, 1);
    D(SetStreamSourceFreq, 1, 1);
    D(SetVertexShader, s_pool);
    D(SetVertexDeclaration, pos_decl);
    D(SetStreamSource, 0, grid_vb, 0, 16);
    D(SetIndices, grid_ib);
    D(SetTexture, 0, (IDirect3DBaseTexture9 *)white);
    D(SetTexture, D3DVERTEXTEXTURESAMPLER0, (IDirect3DBaseTexture9 *)waves);
    f4(2, 0.05f, 0.3f, 0.45f, 1);
    D(DrawIndexedPrimitive, D3DPT_TRIANGLELIST, 0, 0, (GRID + 1) * (GRID + 1), 0, GRID * GRID * 2);
    D(SetTexture, D3DVERTEXTEXTURESAMPLER0, NULL);
    RS(ALPHABLENDENABLE, TRUE);
    RS(SRCBLEND, D3DBLEND_ONE);
    RS(DESTBLEND, D3DBLEND_ONE);
    RS(ZWRITEENABLE, FALSE);
    RS(POINTSPRITEENABLE, TRUE);
    D(SetVertexShader, s_sprite);
    D(SetPixelShader, s_glow);
    D(SetStreamSource, 0, spark_vb, 0, 16);
    D(DrawPrimitive, D3DPT_POINTLIST, 0, SPARKS);
    RS(POINTSPRITEENABLE, FALSE);
    RS(ALPHABLENDENABLE, FALSE);
    RS(ZENABLE, FALSE);
    D(SetTexture, 1, NULL);
    D(SetDepthStencilSurface, NULL);
    D(SetRenderTarget, 0, back);
    D(SetTexture, 0, (IDirect3DBaseTexture9 *)hdr);
    D(SetTexture, 1, (IDirect3DBaseTexture9 *)depth_tex);
    SS(0, SRGBTEXTURE, FALSE);
    point_filter(0);
    point_filter(1);
    RS(SRGBWRITEENABLE, TRUE);
    D(SetVertexShader, s_3pass);
    D(SetPixelShader, s_post);
    quad(0);
    RS(SRGBWRITEENABLE, FALSE);
    D(SetTexture, 0, NULL);
    D(SetTexture, 1, NULL);
    IDirect3DQuery9_Issue(timer[i].t1, D3DISSUE_END);
    IDirect3DQuery9_Issue(timer[i].dj, D3DISSUE_END);
}
static void api_hud(const UINT *px)
{
    if (px) {
        D3DLOCKED_RECT r;
        OK(IDirect3DTexture9_LockRect(hud_tex, 0, &r, NULL, D3DLOCK_DISCARD));
        for (UINT y = 0; y < H; y++) memcpy((BYTE *)r.pBits + y * (UINT)r.Pitch, px + y * W, W * 4);
        IDirect3DTexture9_UnlockRect(hud_tex, 0);
    }
    D(SetTexture, 0, (IDirect3DBaseTexture9 *)hud_tex);
    point_filter(0);
    RS(ALPHABLENDENABLE, TRUE);
    RS(SRCBLEND, D3DBLEND_SRCALPHA);
    RS(DESTBLEND, D3DBLEND_INVSRCALPHA);
    D(SetVertexShader, s_pass);
    D(SetPixelShader, s_tex);
    area(0, 0, HUD_LEFT, H);
    quad(0);
    area(HUD_RIGHT, 0, W, H);
    quad(0);
    D(EndScene);
}
static HRESULT api_present(void) { D(EndScene); return D(Present, NULL, NULL, NULL, NULL); }
static const UINT *api_grab(void) { return pull(back, 4); }
static void api_before_check(void)
{
    if (defaults) {
        D(EndScene);
        IDirect3DStateBlock9_Apply(defaults);
        for (DWORD i = 1; i < 4 && i < caps.NumSimultaneousRTs; i++) D(SetRenderTarget, i, NULL);
        D(SetDepthStencilSurface, NULL);
        D(SetRenderTarget, 0, back);
        D(BeginScene);
    }
    while (pooled) { pooled--; IUnknown_Release(pool[pooled]); }
}
static void api_idle(void)
{
    BOOL done;
    IDirect3DQuery9 *q = query(D3DQUERYTYPE_EVENT);
    IDirect3DQuery9_Issue(q, D3DISSUE_END);
    answer(q, &done, sizeof(done));
}
static void new_mode(UINT w, UINT h) /* every object of the default pool has to go before a reset */
{
    HRESULT hr;
    api_before_check();
    D(EndScene);
    D(SetRenderTarget, 0, back);
    while (holding) { holding--; IUnknown_Release(held[holding]); }
    defaults = NULL;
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
    IDirect3DTexture9 *kept;
    D3DSURFACE_DESC d;
    DWORD v = 0;
    const DWORD *g;
    /* a managed texture has to survive the reset with its content */
    OK(D(CreateTexture, 1, 1, 1, 0, A8, D3DPOOL_MANAGED, &kept, NULL));
    upload(kept, 0, &c, 4, 1);
    if (!runs++) { /* another size, only once: people see it */
        new_mode(640, 360);
        IDirect3DSurface9_GetDesc(back, &d);
        if (d.Width != 640 || d.Height != 360) { IDirect3DTexture9_Release(kept); return bad("back buffer %u x %u after the reset", d.Width, d.Height); }
    }
    RS(FOGENABLE, TRUE);
    new_mode(W, H);
    pool[pooled++] = (IUnknown *)kept;
    D(GetRenderState, D3DRS_FOGENABLE, &v);
    WANT("state after the reset", v, FALSE);
    IDirect3DSurface9_GetDesc(back, &d);
    WANT("width", d.Width, W);
    OK(D(SetRenderTarget, 0, back));
    D(SetTexture, 0, (IDirect3DBaseTexture9 *)kept);
    point_filter(0);
    USE_VS(vs_pass);
    USE_PS(ps_tex);
    D(Clear, 0, NULL, D3DCLEAR_TARGET, 0, 1, 0);
    quad(0);
    g = pull(back, 4);
    for (int i = 0; i < W * H; i += 997) COLOR("managed texture after the reset", g[i] | 0xff000000, c, 0);
    return good("new size, new objects, managed texture kept");
}
static void api_init(HWND w)
{
    D3DADAPTER_IDENTIFIER9 id;
    api_features = FEATURES;
    api_count = N(FEATURES);
    if (!(d3d = Direct3DCreate9(D3D_SDK_VERSION))) die("Direct3DCreate9", E_FAIL);
    OK(IDirect3D9_GetAdapterIdentifier(d3d, 0, 0, &id));
    snprintf(gpu_name, sizeof(gpu_name), "%s", id.Description);
    snprintf(gpu_driver, sizeof(gpu_driver), "%u.%u.%u.%u", HIWORD(id.DriverVersion.HighPart), LOWORD(id.DriverVersion.HighPart), HIWORD(id.DriverVersion.LowPart), LOWORD(id.DriverVersion.LowPart));
    OK(IDirect3D9_GetDeviceCaps(d3d, 0, D3DDEVTYPE_HAL, &caps));
    snprintf(level, sizeof(level), "sm%u", (UINT)(caps.PixelShaderVersion >> 8 & 255));
    if ((caps.VertexShaderVersion & 0xffff) < 0x300 || (caps.PixelShaderVersion & 0xffff) < 0x300) die("shader model 3", E_NOTIMPL);
    pp = (D3DPRESENT_PARAMETERS){ .BackBufferWidth = W, .BackBufferHeight = H, .BackBufferFormat = D3DFMT_X8R8G8B8, .BackBufferCount = 1,
                                  .SwapEffect = D3DSWAPEFFECT_DISCARD, .hDeviceWindow = w, .Windowed = TRUE, .PresentationInterval = D3DPRESENT_INTERVAL_IMMEDIATE };
    /* FPU_PRESERVE: without it D3D9 sets the x87 unit of a 32-bit program to single precision, and exp2f() of Wine is wrong then */
    OK(IDirect3D9_CreateDevice(d3d, 0, D3DDEVTYPE_HAL, w, D3DCREATE_HARDWARE_VERTEXPROCESSING | D3DCREATE_FPU_PRESERVE, &pp, &dev));
    step("scene objects");
    scene_init();
}
