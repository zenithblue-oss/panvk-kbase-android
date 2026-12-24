/* PanPlay 3D test of Direct3D 10, feature levels 10_0 and 10_1. No asset files. PanVK project code, MIT.
 * The scene: a knot, 24 instanced boxes and a ball that reflects all of them. A geometry shader draws the cube map for the
 * ball in one pass; another one moves 4096 sparks through stream output. The panel lists the checks below; each one reads
 * its result back. README.md has the command line, the log lines and the list of what the feature levels require. */
#define COBJMACROS
#define WIDL_C_INLINE_WRAPPERS
#include <initguid.h>
#include <d3d10_1.h>
#include <dxgi1_2.h>
#define API "d3d10"
#include "scene.h"
#include "d3d10scene_shaders.h"

#define RGBA8 DXGI_FORMAT_R8G8B8A8_UNORM
#define RGBA8UI DXGI_FORMAT_R8G8B8A8_UINT
#define RGBA16F DXGI_FORMAT_R16G16B16A16_FLOAT
#define RGBA32F DXGI_FORMAT_R32G32B32A32_FLOAT
#define RGBA32UI DXGI_FORMAT_R32G32B32A32_UINT
#define R32UI DXGI_FORMAT_R32_UINT
#define RT D3D10_BIND_RENDER_TARGET
#define SR D3D10_BIND_SHADER_RESOURCE
#define DS D3D10_BIND_DEPTH_STENCIL
#define D(f, ...) ID3D10Device1_##f(dev, ##__VA_ARGS__)
#define GO(f, ...) do { if (!no_draw) D(f, ##__VA_ARGS__); } while (0) /* draws */
#define SH(n) n##_dxbc, sizeof(n##_dxbc)
#define Begin(q) ID3D10Asynchronous_Begin((ID3D10Asynchronous *)(q))
#define End(q) ID3D10Asynchronous_End((ID3D10Asynchronous *)(q))
#define GetData(q, data, size, flags) ID3D10Asynchronous_GetData((ID3D10Asynchronous *)(q), data, size, flags)
#define NEEDS_10_1 do { if (fl < D3D10_FEATURE_LEVEL_10_1) return missing("needs level 10_1"); } while (0)

static ID3D10Device1 *dev;
static IDXGISwapChain1 *chain;
static D3D10_FEATURE_LEVEL1 fl;
static struct { float f[4][4]; UINT u[4][4]; mat vp, light, world; } p; /* cbuffer P */
static ID3D10Buffer *p_buf;

/* Objects of a check live until the next check. */
static IUnknown *pool[1024];
static int pooled, keep;
static void *own(void *o)
{
    if (keep) return o;
    if (pooled == N(pool)) die("object pool", E_OUTOFMEMORY);
    return pool[pooled++] = o;
}
static HRESULT api_removed(void) { return dev ? D(GetDeviceRemovedReason) : S_OK; }

/* ---- objects ---- */
static ID3D10Buffer *buffer(UINT size, UINT bind, const void *data)
{
    D3D10_BUFFER_DESC d = { size, D3D10_USAGE_DEFAULT, bind, 0, 0 };
    D3D10_SUBRESOURCE_DATA s = { data, 0, 0 };
    ID3D10Buffer *b;
    static const BYTE zero[1 << 16];
    if (!data) s.pSysMem = zero;
    if (!data && size > sizeof(zero)) die("buffer without data", E_INVALIDARG);
    OK(D(CreateBuffer, &d, &s, &b));
    return own(b);
}
typedef struct { UINT layers, mips, samples, misc; const D3D10_SUBRESOURCE_DATA *data; } texopt;
static ID3D10Texture2D *texture_(DXGI_FORMAT f, UINT w, UINT h, UINT bind, texopt o)
{
    D3D10_TEXTURE2D_DESC d = { w, h, o.mips ? o.mips : 1, o.layers ? o.layers : 1, f, { o.samples ? o.samples : 1, 0 }, D3D10_USAGE_DEFAULT,
                               bind, 0, o.misc };
    ID3D10Texture2D *t;
    OK(D(CreateTexture2D, &d, o.data, &t));
    return own(t);
}
#define texture(f, w, h, bind, ...) texture_(f, w, h, bind, (texopt){ __VA_ARGS__ })
static ID3D10Texture2D *texture_with(DXGI_FORMAT f, UINT w, UINT h, UINT bind, const void *px, UINT pitch)
{
    D3D10_SUBRESOURCE_DATA s = { px, pitch, 0 };
    return texture(f, w, h, bind, .data = &s);
}
#define VIEW(fn, type, desc) static type *fn(void *r, const desc *d) \
    { type *v; OK(D(Create##type##_, (ID3D10Resource *)r, d, &v)); return own(v); }
#define ID3D10Device1_CreateID3D10RenderTargetView_ ID3D10Device1_CreateRenderTargetView
#define ID3D10Device1_CreateID3D10ShaderResourceView_ ID3D10Device1_CreateShaderResourceView
#define ID3D10Device1_CreateID3D10DepthStencilView_ ID3D10Device1_CreateDepthStencilView
VIEW(rtv, ID3D10RenderTargetView, D3D10_RENDER_TARGET_VIEW_DESC)
VIEW(srv, ID3D10ShaderResourceView, D3D10_SHADER_RESOURCE_VIEW_DESC)
VIEW(dsv, ID3D10DepthStencilView, D3D10_DEPTH_STENCIL_VIEW_DESC)
static ID3D10ShaderResourceView *srv_as(void *t, DXGI_FORMAT f)
{
    D3D10_SHADER_RESOURCE_VIEW_DESC d = { .Format = f, .ViewDimension = D3D10_SRV_DIMENSION_TEXTURE2D, .Texture2D = { 0, (UINT)-1 } };
    return srv(t, &d);
}
static ID3D10VertexShader *mk_vs(const void *b, SIZE_T n) { ID3D10VertexShader *s; OK(D(CreateVertexShader, b, n, &s)); return own(s); }
static ID3D10PixelShader *mk_ps(const void *b, SIZE_T n) { ID3D10PixelShader *s; OK(D(CreatePixelShader, b, n, &s)); return own(s); }
static ID3D10GeometryShader *mk_gs(const void *b, SIZE_T n) { ID3D10GeometryShader *s; OK(D(CreateGeometryShader, b, n, &s)); return own(s); }
#define USE_VS(n) D(VSSetShader, mk_vs(SH(n)))
#define USE_PS(n) D(PSSetShader, mk_ps(SH(n)))
#define USE_GS(n) D(GSSetShader, mk_gs(SH(n)))
static ID3D10InputLayout *mk_layout(const D3D10_INPUT_ELEMENT_DESC *e, UINT n, const void *b, SIZE_T size)
{
    ID3D10InputLayout *l;
    OK(D(CreateInputLayout, e, n, b, size, &l));
    return own(l);
}
static ID3D10SamplerState *mk_sampler(D3D10_FILTER f, D3D10_TEXTURE_ADDRESS_MODE a, D3D10_COMPARISON_FUNC c, const float *border)
{
    D3D10_SAMPLER_DESC d = { f, a, a, a, 0, 16, c, { 0 }, 0, D3D10_FLOAT32_MAX };
    ID3D10SamplerState *s;
    if (border) memcpy(d.BorderColor, border, 16);
    OK(D(CreateSamplerState, &d, &s));
    return own(s);
}
#define POINT_ D3D10_FILTER_MIN_MAG_MIP_POINT
#define LINEAR D3D10_FILTER_MIN_MAG_MIP_LINEAR
#define CLAMP D3D10_TEXTURE_ADDRESS_CLAMP
static void use_sampler(UINT slot, D3D10_FILTER f, D3D10_TEXTURE_ADDRESS_MODE a, D3D10_COMPARISON_FUNC c)
{
    ID3D10SamplerState *s = mk_sampler(f, a, c, NULL);
    D(PSSetSamplers, slot, 1, &s);
}
typedef struct { D3D10_FILL_MODE fill; D3D10_CULL_MODE cull; int ccw, bias, no_clip, scissor; } rasteropt;
static void raster_(rasteropt o)
{
    D3D10_RASTERIZER_DESC d = { o.fill ? o.fill : D3D10_FILL_SOLID, o.cull ? o.cull : D3D10_CULL_NONE, o.ccw, o.bias, 0, 0, !o.no_clip, o.scissor, FALSE, FALSE };
    ID3D10RasterizerState *s;
    OK(D(CreateRasterizerState, &d, &s));
    D(RSSetState, own(s));
}
#define raster(...) raster_((rasteropt){ __VA_ARGS__ })
#define ONE_ZERO D3D10_BLEND_ONE, D3D10_BLEND_ZERO, D3D10_BLEND_OP_ADD, D3D10_BLEND_ONE, D3D10_BLEND_ZERO, D3D10_BLEND_OP_ADD
static void blend_state(const D3D10_BLEND_DESC *d, UINT mask, const float *factor)
{
    ID3D10BlendState *b;
    OK(D(CreateBlendState, d, &b));
    D(OMSetBlendState, own(b), factor, mask);
}
static void depth_state(D3D10_COMPARISON_FUNC f, int write)
{
    D3D10_DEPTH_STENCIL_DESC d = { TRUE, write ? D3D10_DEPTH_WRITE_MASK_ALL : D3D10_DEPTH_WRITE_MASK_ZERO, f, FALSE, 0, 0, { 0 }, { 0 } };
    ID3D10DepthStencilState *s;
    OK(D(CreateDepthStencilState, &d, &s));
    D(OMSetDepthStencilState, own(s), 0);
}

/* ---- commands ---- */
static void send_p(void)
{
    D(UpdateSubresource, (ID3D10Resource *)p_buf, 0, NULL, &p, 0, 0);
    D(VSSetConstantBuffers, 0, 1, &p_buf);
    D(GSSetConstantBuffers, 0, 1, &p_buf);
    D(PSSetConstantBuffers, 0, 1, &p_buf);
}
static void f4(int i, float a, float b, float c, float d) { const float v[4] = { a, b, c, d }; memcpy(p.f[i], v, sizeof(v)); }
static void u4(int i, UINT a, UINT b, UINT c, UINT d) { const UINT v[4] = { a, b, c, d }; memcpy(p.u[i], v, sizeof(v)); }
static void viewport(int x, int y, UINT w, UINT h)
{
    D3D10_VIEWPORT v = { x, y, w, h, 0, 1 };
    D(RSSetViewports, 1, &v);
}
static void scissor(int x0, int y0, int x1, int y1) { D3D10_RECT r = { x0, y0, x1, y1 }; D(RSSetScissorRects, 1, &r); }
static const float BLACK[4];
static ID3D10RenderTargetView *target(ID3D10Texture2D *t, ID3D10DepthStencilView *z) /* clears t and draws into all of it */
{
    D3D10_TEXTURE2D_DESC d;
    ID3D10RenderTargetView *v = rtv(t, NULL);
    ID3D10Texture2D_GetDesc(t, &d);
    D(ClearRenderTargetView, v, BLACK);
    D(OMSetRenderTargets, 1, &v, z);
    viewport(0, 0, d.Width, d.Height);
    return v;
}
static void full(void) { send_p(); USE_VS(vs_full); GO(Draw, 3, 0); }
static void ps_srv(UINT slot, ID3D10ShaderResourceView *v) { D(PSSetShaderResources, slot, 1, &v); }
static void unbind_targets(void) { D(OMSetRenderTargets, 0, NULL, NULL); }

/* ---- reading back: rows without padding; valid until the next call ---- */
static UINT64 rb[1 << 20];
static void *pull(void *t, UINT sub, UINT row, UINT rows)
{
    D3D10_TEXTURE2D_DESC d;
    D3D10_MAPPED_TEXTURE2D m;
    ID3D10Texture2D *s;
    UINT mip;
    ID3D10Texture2D_GetDesc((ID3D10Texture2D *)t, &d);
    mip = sub % d.MipLevels;
    d.Width = d.Width >> mip ? d.Width >> mip : 1;
    d.Height = d.Height >> mip ? d.Height >> mip : 1;
    d.MipLevels = d.ArraySize = 1;
    d.Usage = D3D10_USAGE_STAGING;
    d.BindFlags = d.MiscFlags = 0;
    d.CPUAccessFlags = D3D10_CPU_ACCESS_READ;
    OK(D(CreateTexture2D, &d, NULL, &s));
    own(s);
    D(CopySubresourceRegion, (ID3D10Resource *)s, 0, 0, 0, 0, (ID3D10Resource *)t, sub, NULL);
    OK(ID3D10Texture2D_Map(s, 0, D3D10_MAP_READ, 0, &m));
    if (row * rows > sizeof(rb)) die("readback size", E_FAIL);
    for (UINT y = 0; y < rows; y++) memcpy((BYTE *)rb + y * row, (BYTE *)m.pData + y * m.RowPitch, row);
    ID3D10Texture2D_Unmap(s, 0);
    return rb;
}
static void *pull_buf(ID3D10Buffer *b, UINT size)
{
    D3D10_BUFFER_DESC d;
    ID3D10Buffer *s;
    void *m;
    ID3D10Buffer_GetDesc(b, &d);
    d = (D3D10_BUFFER_DESC){ d.ByteWidth, D3D10_USAGE_STAGING, 0, D3D10_CPU_ACCESS_READ, 0 };
    OK(D(CreateBuffer, &d, NULL, &s));
    own(s);
    D(CopyResource, (ID3D10Resource *)s, (ID3D10Resource *)b);
    OK(ID3D10Buffer_Map(s, D3D10_MAP_READ, 0, &m));
    memcpy(rb, m, size);
    ID3D10Buffer_Unmap(s);
    return rb;
}
static void *pull_3d(ID3D10Texture3D *t, UINT texel)
{
    D3D10_TEXTURE3D_DESC d;
    D3D10_MAPPED_TEXTURE3D m;
    ID3D10Texture3D *s;
    ID3D10Texture3D_GetDesc(t, &d);
    d.Usage = D3D10_USAGE_STAGING;
    d.BindFlags = d.MiscFlags = 0;
    d.CPUAccessFlags = D3D10_CPU_ACCESS_READ;
    OK(D(CreateTexture3D, &d, NULL, &s));
    own(s);
    D(CopyResource, (ID3D10Resource *)s, (ID3D10Resource *)t);
    OK(ID3D10Texture3D_Map(s, 0, D3D10_MAP_READ, 0, &m));
    for (UINT z = 0; z < d.Depth; z++) for (UINT y = 0; y < d.Height; y++)
        memcpy((BYTE *)rb + (z * d.Height + y) * d.Width * texel, (BYTE *)m.pData + z * m.DepthPitch + y * m.RowPitch, d.Width * texel);
    ID3D10Texture3D_Unmap(s, 0);
    return rb;
}
static UINT rgba(UINT r, UINT g, UINT b, UINT a) { return r | g << 8 | b << 16 | a << 24; }
static ID3D10Texture3D *texture3(DXGI_FORMAT f, UINT w, UINT h, UINT d, UINT bind, const void *px, UINT row)
{
    D3D10_TEXTURE3D_DESC t = { w, h, d, 1, f, D3D10_USAGE_DEFAULT, bind, 0, 0 };
    D3D10_SUBRESOURCE_DATA s = { px, row, row * h };
    ID3D10Texture3D *r;
    OK(D(CreateTexture3D, &t, px ? &s : NULL, &r));
    return own(r);
}
static ID3D10Texture1D *texture1(DXGI_FORMAT f, UINT w, const void *px)
{
    D3D10_TEXTURE1D_DESC t = { w, 1, 1, f, D3D10_USAGE_DEFAULT, SR, 0, 0 };
    D3D10_SUBRESOURCE_DATA s = { px, 0, 0 };
    ID3D10Texture1D *r;
    OK(D(CreateTexture1D, &t, &s, &r));
    return own(r);
}

/* ================================================================ checks: shader model 4 */
static int c_integer(void)
{
    static const UINT in[16][2] = { { 0, 5 }, { 1, 0x4000 }, { 0xffffffff, 7 }, { 0x80000000, 31 }, { 0x12345678, 0x3555 }, { 0x00f0f000, 0x0400 }, { 1023, 1023 },
        { 512, 0xffffff00 }, { 0xdeadbeef, 0x1234 }, { 77777, 0x6abc }, { 3, 0x80000005 }, { 0x7fffffff, 0x2e66 }, { 0x00010000, 0x7800 }, { 0xaaaaaaaa, 0x0801 },
        { 0x55555555, 0xaaaaaaaa }, { 1000000007, 0x1000 } };
    ID3D10Texture2D *t = texture(RGBA32UI, 16, 5, RT);
    const UINT *g;
    target(t, NULL);
    ps_srv(0, srv(texture_with(DXGI_FORMAT_R32G32_UINT, 16, 1, SR, in, sizeof(in)), NULL));
    USE_PS(ps_int4);
    full();
    g = pull(t, 0, 256, 5);
    for (int i = 0; i < 16; i++) {
        UINT x = in[i][0], y = in[i][1], d = y ? y : 1, s = y & 31, bits;
        int a = (int)x, b = (int)y;
        float f = (float)(x & 0xffffff);
        memcpy(&bits, &f, 4);
        const struct { const char *name; UINT v; } w[20] = { { "imul", x * y }, { "udiv", x / d }, { "umod", x % d }, { "ishl", x << s }, { "ushr", x >> s },
            { "ishr", (UINT)(a >> s) }, { "and", x & y }, { "or", x | y }, { "xor", x ^ y }, { "not", ~x }, { "umin", x < y ? x : y }, { "umax", x > y ? x : y },
            { "imin", (UINT)(a < b ? a : b) }, { "imax", (UINT)(a > b ? a : b) }, { "ineg", 0 - x }, { "utof", bits }, { "ieq", x == y }, { "ilt", a < b },
            { "ult", x < y }, { "ige", a >= b } };
        for (int k = 0; k < 20; k++) WANT(w[k].name, g[k / 4 * 64 + i * 4 + k % 4], w[k].v);
    }
    return good("16 inputs, 20 operations");
}
static int c_flow(void)
{
    ID3D10Texture2D *t = texture(RGBA32UI, 16, 1, RT), *m = texture(RGBA32F, 16, 3, RT);
    const UINT *g;
    const float *l;
    target(t, NULL);
    raster(.ccw = 1); /* the triangle is clockwise: a back face */
    USE_PS(ps_flow);
    full();
    raster(0);
    g = pull(t, 0, 256, 1);
    for (UINT x = 0; x < 16; x++) {
        UINT sum = 0;
        for (UINT k = 0; k < 13; k++) if (k != x + 3) sum += ((k + x) & 7) * ((k + x) & 7) + x;
        const UINT w[4] = { sum, 2, 7, 10 };
        for (int k = 0; k < 4; k++) WANT(k == 0 ? "loop and array" : k == 1 ? "SV_IsFrontFace" : k == 2 ? "SV_PrimitiveID" : "ddx", g[x * 4 + k], x == 5 ? 0 : w[k]);
    }
    target(m, NULL);
    USE_PS(ps_math);
    full();
    l = pull(m, 0, 256, 3);
    for (int i = 0; i < 16; i++) {
        double x = i + 0.5;
        const struct { const char *name; double v, tol; } w[12] = { { "sin", sin(x), 0.0008 }, { "cos", cos(x), 0.0008 }, { "exp", exp2(x / 2), 0.0008 * exp2(x / 2) },
            { "log", log2(x + 1), 0.001 }, { "rsq", 1 / sqrt(x), 0.0001 }, { "div", 1 / x, 0.00001 }, { "sqrt", sqrt(x), 0.0001 }, { "frc", x * 1.25 - floor(x * 1.25), 0.00001 },
            { "round_ni", floor(-x), 0 }, { "round_pi", ceil(x * 1.5), 0 }, { "round_ne", nearbyint(x * 0.7), 0 }, { "round_z", trunc(-x * 1.3), 0 } };
        if (fabs(x * 0.7 - floor(x * 0.7) - 0.5) < 0.001) continue; /* 0.7 is not exact: the half could go either way */
        for (int k = 0; k < 12; k++) ABOUT(w[k].name, l[k / 4 * 64 + i * 4 + k % 4], w[k].v, w[k].tol);
    }
    return good("loop, break, array, discard, system values, 12 functions");
}
static int c_cbuffers(void)
{
    static UINT big[4096][4];
    ID3D10Buffer *b[13], *dyn;
    D3D10_BUFFER_DESC d = { sizeof(big), D3D10_USAGE_DYNAMIC, D3D10_BIND_CONSTANT_BUFFER, D3D10_CPU_ACCESS_WRITE, 0 };
    ID3D10Texture2D *t = texture(RGBA32UI, 4, 1, RT);
    UINT v[13][4], sum[4] = { 0 };
    const UINT *g;
    void *m;
    for (UINT i = 0; i < 13; i++) {
        for (UINT k = 0; k < 4; k++) { v[i][k] = i * 1000 + k * 17 + 3; sum[k] += v[i][k] * (i + 2); }
        b[i] = buffer(16, D3D10_BIND_CONSTANT_BUFFER, v[i]);
    }
    u4(0, 5, 6, 7, 8);
    for (UINT k = 0; k < 4; k++) sum[k] += 5 + k;
    target(t, NULL);
    USE_PS(ps_cb14);
    send_p();
    D(PSSetConstantBuffers, 1, 13, b);
    USE_VS(vs_full);
    GO(Draw, 3, 0);
    g = pull(t, 0, 64, 1);
    for (int i = 0; i < 16; i++) WANT("14 buffers", g[i], sum[i % 4]);
    /* 4096 vectors with a computed index; the content is replaced between two draws */
    OK(D(CreateBuffer, &d, NULL, &dyn));
    own(dyn);
    u4(0, 1, 1364, 0, 0);
    USE_PS(ps_big);
    raster(.scissor = 1);
    for (UINT r = 0; r < 2; r++) {
        for (UINT i = 0; i < 16384; i++) big[i / 4][i % 4] = i * 7 + r * 100000;
        OK(ID3D10Buffer_Map(dyn, D3D10_MAP_WRITE_DISCARD, 0, &m));
        memcpy(m, big, sizeof(big));
        ID3D10Buffer_Unmap(dyn);
        D(PSSetConstantBuffers, 1, 1, &dyn);
        scissor((int)r * 2, 0, (int)r * 2 + 2, 1);
        full();
    }
    g = pull(t, 0, 64, 1);
    for (UINT i = 0; i < 16; i++) WANT("4096 vectors", g[i], ((1 + i / 4 * 1364) * 4 + i % 4) * 7 + i / 8 * 100000);
    return good("14 buffers, 4096 vectors, replaced between draws");
}
static int c_slots(void)
{
    enum { MANY = 1 << 20 };
    static UINT px[MANY];
    static const UINT one[2] = { 0xff102030, 0xff405060 };
    static const float c0[4] = { 0.2f, 0.4f, 0.6f, 1 };
    ID3D10ShaderResourceView *none[2] = { NULL, NULL }, *v;
    ID3D10SamplerState *s = mk_sampler(POINT_, D3D10_TEXTURE_ADDRESS_BORDER, D3D10_COMPARISON_NEVER, c0);
    D3D10_SHADER_RESOURCE_VIEW_DESC d = { .Format = RGBA8, .ViewDimension = D3D10_SRV_DIMENSION_BUFFER, .Buffer = { { .ElementOffset = 0 }, { .ElementWidth = MANY } } };
    ID3D10Texture2D *t = texture(RGBA8, 4, 1, RT);
    ID3D10Buffer *b;
    const UINT *g;
    target(t, NULL);
    ps_srv(0, srv(texture_with(RGBA8, 1, 1, SR, &one[0], 4), NULL));
    ps_srv(127, srv(texture_with(RGBA8, 1, 1, SR, &one[1], 4), NULL));
    use_sampler(0, POINT_, CLAMP, D3D10_COMPARISON_NEVER);
    D(PSSetSamplers, 15, 1, &s);
    USE_PS(ps_slots);
    full();
    g = pull(t, 0, 16, 1);
    COLOR("texture 127, sampler 15", g[0], rgba(51, 102, 153, 255), 0);
    COLOR("texture 0, sampler 0", g[1], one[0], 0);
    use_sampler(15, POINT_, CLAMP, D3D10_COMPARISON_NEVER);
    full();
    g = pull(t, 0, 16, 1);
    COLOR("texture 127", g[0], one[1], 0);
    D(PSSetShaderResources, 127, 1, none);
    for (UINT i = 0; i < MANY; i++) px[i] = i * 2654435761u;
    b = buffer(sizeof(px), SR, px);
    for (UINT k = 0; k < 2; k++) { /* the last texels, then the same place in a view that starts at texel 1000 */
        d.Buffer.ElementOffset = k * 1000;
        d.Buffer.ElementWidth = MANY - k * 1000;
        v = srv(b, &d);
        target(t, NULL);
        ps_srv(0, v);
        u4(0, MANY - 4 - k * 1000, 0, 0, 0);
        USE_PS(ps_buffer);
        full();
        g = pull(t, 0, 16, 1);
        for (UINT i = 0; i < 4; i++) COLOR(k ? "buffer from texel 1000" : "buffer with 1048576 texels", g[i], px[MANY - 4 + i], 0);
    }
    return good("texture 127, sampler 15, buffer with 1048576 texels");
}

/* ================================================================ checks: vertices, geometry shader, stream output */
static void set_vb(UINT slot, ID3D10Buffer *b, UINT stride, UINT offset) { D(IASetVertexBuffers, slot, 1, &b, &stride, &offset); }
/* 16 or 32 input elements, each one from a buffer slot of its own or all from slot 0. */
static int input(UINT n, int one_buffer)
{
    D3D10_INPUT_ELEMENT_DESC e[32];
    UINT v[32][3][2], one[3][33] = { { 0 } }, sum[4] = { 0 };
    ID3D10Buffer *b;
    ID3D10Texture2D *t = texture(RGBA32UI, 4, 4, RT);
    const UINT *g;
    for (UINT i = 0; i < n; i++) { /* the last element has a second value, the number of the vertex */
        e[i] = (D3D10_INPUT_ELEMENT_DESC){ "A", i, i == n - 1 ? DXGI_FORMAT_R32G32_UINT : R32UI, one_buffer ? 0 : i, one_buffer ? i * 4 : 0, D3D10_INPUT_PER_VERTEX_DATA, 0 };
        for (UINT k = 0; k < 3; k++) { v[i][k][0] = one[k][i] = i * 37 + 5; v[i][k][1] = k; if (i == n - 1) one[k][n] = k; }
        sum[i / (n / 4)] += v[i][0][0] * (i % (n / 4) + 1);
    }
    b = one_buffer ? buffer(sizeof(one), D3D10_BIND_VERTEX_BUFFER, one) : buffer(sizeof(v), D3D10_BIND_VERTEX_BUFFER, v);
    for (UINT i = 0; i < (one_buffer ? 1 : n); i++) set_vb(i, b, one_buffer ? sizeof(one[0]) : 8, i * 24);
    target(t, NULL);
    D(IASetInputLayout, n == 16 ? mk_layout(e, 16, SH(vs_in16)) : mk_layout(e, 32, SH(vs_in32_41)));
    if (n == 16) USE_VS(vs_in16); else USE_VS(vs_in32_41);
    USE_PS(ps_v);
    GO(Draw, 3, 0);
    g = pull(t, 0, 64, 4);
    for (int i = 0; i < 64; i++) if (g[i] != sum[i % 4])
        return bad("%u elements from %u buffers: the sum of elements %d to %d is %u, want %u", n, one_buffer ? 1 : n, i % 4 * (int)n / 4, (i % 4 + 1) * (int)n / 4 - 1, g[i], sum[i % 4]);
    return good("%u elements from %u buffers", n, one_buffer ? 1 : n);
}
static int c_32_attributes(void) { NEEDS_10_1; return input(32, 1); }
static int c_32_buffers(void) { NEEDS_10_1; return input(32, 0); }
static int c_vertex_input(void)
{
    ID3D10Texture2D *t;
    const UINT *g;
    int r = input(16, 0);
    if (r != PASS) return r;

    /* two strips with a gap, 16 and 32 bit indices, base vertex 2 */
    static const float q[10][2] = { { 9, 9 }, { 9, 9 }, { -1, 1 }, { -0.25f, 1 }, { -1, -1 }, { -0.25f, -1 }, { 0.25f, 1 }, { 1, 1 }, { 0.25f, -1 }, { 1, -1 } };
    static const WORD i16[9] = { 0, 1, 2, 3, 0xffff, 4, 5, 6, 7 };
    static const UINT i32[9] = { 0, 1, 2, 3, 0xffffffff, 4, 5, 6, 7 };
    static const D3D10_INPUT_ELEMENT_DESC pos = { "POS", 0, DXGI_FORMAT_R32G32_FLOAT, 0, 0, D3D10_INPUT_PER_VERTEX_DATA, 0 };
    f4(0, 1, 1, 1, 1);
    send_p();
    set_vb(0, buffer(sizeof(q), D3D10_BIND_VERTEX_BUFFER, q), 8, 0);
    D(IASetInputLayout, mk_layout(&pos, 1, SH(vs_pos)));
    D(IASetPrimitiveTopology, D3D10_PRIMITIVE_TOPOLOGY_TRIANGLESTRIP);
    raster(0);
    for (int k = 0; k < 2; k++) {
        t = texture(RGBA8, 8, 8, RT);
        target(t, NULL);
        USE_VS(vs_pos);
        USE_PS(ps_color);
        if (k) D(IASetIndexBuffer, buffer(sizeof(i32), D3D10_BIND_INDEX_BUFFER, i32), R32UI, 0);
        else D(IASetIndexBuffer, buffer(sizeof(i16) + 2, D3D10_BIND_INDEX_BUFFER, NULL), DXGI_FORMAT_R16_UINT, 0);
        if (!k) {
            ID3D10Buffer *ib;
            D3D10_BOX box = { 0, 0, 0, sizeof(i16), 1, 1 };
            D(IAGetIndexBuffer, &ib, NULL, NULL);
            D(UpdateSubresource, (ID3D10Resource *)ib, 0, &box, i16, 0, 0);
            ID3D10Buffer_Release(ib);
        }
        GO(DrawIndexed, 9, 0, 2);
        g = pull(t, 0, 32, 8);
        for (int i = 0; i < 64; i++) WANT(k ? "strip restart, 32 bit" : "strip restart, 16 bit", g[i], i % 8 < 3 || i % 8 > 4 ? ~0u : 0);
    }
    return good("16 buffers, strip restart");
}
static int c_instancing(void)
{
    static const float q[4][2] = { { 0, 0 }, { 1, 0 }, { 0, 1 }, { 1, 1 } };
    static const D3D10_INPUT_ELEMENT_DESC e[4] = {
        { "POS", 0, DXGI_FORMAT_R32G32_FLOAT, 0, 0, D3D10_INPUT_PER_VERTEX_DATA, 0 }, { "X", 0, R32UI, 1, 0, D3D10_INPUT_PER_INSTANCE_DATA, 1 },
        { "C", 0, RGBA8, 2, 0, D3D10_INPUT_PER_INSTANCE_DATA, 2 }, { "SAME", 0, RGBA8UI, 2, 0, D3D10_INPUT_PER_INSTANCE_DATA, 2 } };
    UINT x[8], c[8], want[8] = { 0 };
    ID3D10Texture2D *t = texture(RGBA8, 8, 1, RT);
    const UINT *g;
    for (UINT i = 0; i < 8; i++) { x[i] = i * 3 % 8; c[i] = rgba(20 + i * 10, 200 - i * 9, i, 255 - i); }
    for (UINT n = 0; n < 7; n++) want[x[1 + n]] = (c[1 + n / 2] & 0xffff) | 0xffff0000u;
    target(t, NULL);
    raster(0);
    set_vb(0, buffer(sizeof(q), D3D10_BIND_VERTEX_BUFFER, q), 8, 0);
    set_vb(1, buffer(sizeof(x), D3D10_BIND_VERTEX_BUFFER, x), 4, 0);
    set_vb(2, buffer(sizeof(c), D3D10_BIND_VERTEX_BUFFER, c), 4, 0);
    D(IASetInputLayout, mk_layout(e, 4, SH(vs_inst)));
    D(IASetPrimitiveTopology, D3D10_PRIMITIVE_TOPOLOGY_TRIANGLESTRIP);
    USE_VS(vs_inst);
    USE_PS(ps_color);
    GO(DrawInstanced, 4, 7, 0, 1);
    g = pull(t, 0, 32, 1);
    for (int i = 0; i < 8; i++) COLOR("instance", g[i], want[i], 0);
    return good("step rates 1 and 2, start instance 1, overlapping elements");
}
static int c_geometry(void)
{
    ID3D10Texture2D *t = texture(RGBA8UI, 8, 4, RT, .layers = 4), *a = texture(RGBA8UI, 4, 4, RT);
    D3D10_VIEWPORT v[2] = { { 0, 0, 4, 4, 0, 1 }, { 4, 0, 4, 4, 0, 1 } };
    const UINT *g;
    target(t, NULL);
    raster(0);
    D(RSSetViewports, 2, v);
    D(IASetPrimitiveTopology, D3D10_PRIMITIVE_TOPOLOGY_POINTLIST);
    USE_VS(vs_id);
    USE_GS(gs_layer);
    USE_PS(ps_v);
    GO(Draw, 8, 3); /* SV_VertexID starts at 0, not at 3 */
    for (UINT l = 0; l < 4; l++) {
        g = pull(t, l, 32, 4);
        for (UINT i = 0; i < 32; i++) { UINT n = l * 2 + i % 8 / 4; WANT("layer and viewport", g[i], rgba(n + 1, n, 0, 255)); }
    }
    target(a, NULL);
    D(IASetPrimitiveTopology, D3D10_PRIMITIVE_TOPOLOGY_LINELIST_ADJ);
    USE_GS(gs_adj);
    GO(Draw, 4, 0);
    g = pull(a, 0, 16, 4);
    for (int i = 0; i < 16; i++) WANT("adjacency", g[i], 0x03020100);
    return good("4 layers, 2 viewports, lines with adjacency");
}
static ID3D10Query *query(D3D10_QUERY q)
{
    D3D10_QUERY_DESC d = { q, 0 };
    ID3D10Query *r;
    OK(D(CreateQuery, &d, &r));
    return own(r);
}
static void answer(void *q, void *data, UINT size)
{
    HRESULT hr;
    for (double t = now(); (hr = GetData(q, data, size, 0)) == S_FALSE;) {
        if (now() - t > 20) die("query without an answer for 20 s", E_FAIL);
        Sleep(0);
    }
    if (FAILED(hr)) die("GetData", hr);
}
/* 16 points: a = (n, n * n, -n, 0.5), b = (3 * n, 7), c = n / 4, d = n * 0x01010101 */
static ID3D10GeometryShader *so_shader(const void *b, SIZE_T n, const D3D10_SO_DECLARATION_ENTRY *e, UINT count, UINT stride)
{
    ID3D10GeometryShader *s;
    OK(D(CreateGeometryShaderWithStreamOutput, b, n, e, count, stride, &s));
    return own(s);
}
static UINT64 capture(ID3D10GeometryShader *gs, UINT n, ID3D10Buffer **b, UINT64 *needed, BOOL *overflow)
{
    static const UINT zero[4];
    ID3D10Buffer *none[4] = { NULL };
    D3D10_QUERY_DATA_SO_STATISTICS s;
    ID3D10Query *q = query(D3D10_QUERY_SO_STATISTICS), *pr = query(D3D10_QUERY_SO_OVERFLOW_PREDICATE); /* DXVK refuses it in CreatePredicate */
    D(SOSetTargets, n, b, zero);
    D(IASetPrimitiveTopology, D3D10_PRIMITIVE_TOPOLOGY_POINTLIST);
    D(GSSetShader, gs);
    Begin(q);
    Begin(pr);
    GO(Draw, 16, 0);
    End(pr);
    End(q);
    D(SOSetTargets, n, none, zero);
    D(GSSetShader, NULL);
    answer(q, &s, sizeof(s));
    answer(pr, overflow, sizeof(*overflow));
    *needed = s.PrimitivesStorageNeeded;
    return s.NumPrimitivesWritten;
}
#define SO_BIND (D3D10_BIND_STREAM_OUTPUT | D3D10_BIND_VERTEX_BUFFER)
static int c_stream_output(void)
{
    static const D3D10_INPUT_ELEMENT_DESC in = { "STREAMA", 0, RGBA32F, 0, 0, D3D10_INPUT_PER_VERTEX_DATA, 0 };
    static const D3D10_SO_DECLARATION_ENTRY e[2] = { { "STREAMA", 0, 0, 4, 0 }, { "STREAMB", 0, 0, 2, 0 } };
    for (int k = 0; k < 2; k++) { /* from a geometry shader, then straight from the vertex shader */
        ID3D10Buffer *b = buffer(512, SO_BIND, NULL);
        ID3D10Texture2D *t = texture(RGBA8UI, 16, 1, RT);
        const float *g;
        const UINT *u;
        UINT64 needed;
        BOOL over;
        if (k) USE_VS(vs_so4);
        else USE_VS(vs_id);
        WANT("points written", capture(k ? so_shader(SH(vs_so4), e, 2, 24) : so_shader(SH(gs_so4), e, 2, 24), 1, &b, &needed, &over), 16);
        WANT("points needed", needed, 16);
        WANT("overflow predicate", over, FALSE);
        g = pull_buf(b, 512);
        for (int i = 0; i < 16; i++) {
            const float want[6] = { (float)i, (float)(i * i), (float)-i, 0.5f, (float)(i * 3), 7 };
            for (int c = 0; c < 6; c++) ABOUT(k ? "from the vertex shader" : "from the geometry shader", g[i * 6 + c], want[c], 0);
        }
        target(t, NULL);
        set_vb(0, b, 24, 0);
        D(IASetInputLayout, mk_layout(&in, 1, SH(vs_so)));
        USE_VS(vs_so);
        USE_PS(ps_v);
        GO(DrawAuto);
        D(IASetInputLayout, NULL);
        u = pull(t, 0, 64, 1);
        for (UINT i = 0; i < 16; i++) WANT("DrawAuto", u[i], rgba(i * i, i, 0, 255));
    }
    return good("from both shaders, statistics, DrawAuto");
}
static int c_so_buffers(void) /* four buffers; the last one has room for 10 points only, then nothing more is written to any */
{
    static const D3D10_SO_DECLARATION_ENTRY e[4] = { { "STREAMA", 0, 0, 4, 0 }, { "STREAMB", 0, 0, 2, 1 }, { "STREAMC", 0, 0, 1, 2 }, { "STREAMD", 0, 0, 1, 3 } };
    for (int k = 0; k < 2; k++) {
        ID3D10Buffer *b[4] = { buffer(256, SO_BIND, NULL), buffer(256, SO_BIND, NULL), buffer(256, SO_BIND, NULL), buffer(k ? 40 : 64, SO_BIND, NULL) };
        UINT n = k ? 10 : 16;
        UINT64 needed;
        BOOL over;
        const float *f;
        const UINT *u;
        USE_VS(vs_id);
        WANT(k ? "points written before the overflow" : "points written", capture(so_shader(SH(gs_so_many), e, 4, 16), 4, b, &needed, &over), n);
        WANT("points needed", needed, 16);
        WANT("overflow predicate", over, k);
        f = pull_buf(b[0], 256);
        for (UINT i = 0; i < n; i++) ABOUT("buffer 0", f[i * 4 + 1], i * i, 0);
        f = pull_buf(b[1], 256);
        for (UINT i = 0; i < n; i++) ABOUT("buffer 1", f[i * 2], i * 3, 0);
        f = pull_buf(b[2], 256);
        for (UINT i = 0; i < n; i++) ABOUT("buffer 2", f[i], i * 0.25, 0);
        u = pull_buf(b[3], n * 4);
        for (UINT i = 0; i < n; i++) WANT("buffer 3", u[i], i * 0x01010101u);
    }
    return good("4 buffers, overflow after 10 of 16 points");
}
static int c_so_stride(void) /* the stride counts only when all entries use buffer 0; with two buffers it may be 0 */
{
    static const D3D10_SO_DECLARATION_ENTRY e[2] = { { "STREAMA", 0, 0, 4, 0 }, { "STREAMB", 0, 0, 2, 1 } };
    ID3D10Buffer *b[2] = { buffer(256, SO_BIND, NULL), buffer(256, SO_BIND, NULL) };
    UINT64 needed;
    BOOL over;
    const float *f;
    USE_VS(vs_id);
    capture(so_shader(SH(gs_so_zero), e, 2, 0), 2, b, &needed, &over);
    f = pull_buf(b[1], 256);
    for (int i = 0; i < 16; i++) ABOUT("buffer 1", f[i * 2], i * 3, 0);
    f = pull_buf(b[0], 256);
    /* CreateGeometryShaderWithStreamOutput() in d3d10_device.cpp hands the 0 on as the stride of buffer 0 */
    if (f[7] == 0) return bad("the points do not go one behind the other into buffer 0: known fault in DXVK 3.2.1");
    for (int i = 0; i < 16; i++) ABOUT("buffer 0", f[i * 4 + 1], i * i, 0);
    return good("2 buffers, stride 0");
}
static int c_so_layouts(void) /* one bytecode with two layouts */
{
    static const D3D10_SO_DECLARATION_ENTRY e[2][2] = { { { "STREAMA", 0, 0, 4, 0 }, { "STREAMB", 0, 0, 2, 0 } }, { { "STREAMB", 0, 0, 2, 0 }, { "STREAMC", 0, 0, 1, 0 } } };
    ID3D10GeometryShader *s[2] = { so_shader(SH(gs_so4), e[0], 2, 24), so_shader(SH(gs_so4), e[1], 2, 12) };
    ID3D10Buffer *b = buffer(512, SO_BIND, NULL);
    UINT64 needed;
    BOOL over;
    const float *f;
    USE_VS(vs_id);
    capture(s[1], 1, &b, &needed, &over);
    f = pull_buf(b, 512);
    /* ComputeShaderKey() in d3d11_device.cpp calls getDigest() after finalize(), which has already reset the hash */
    if (f[3] == 0.5f && f[6] == 1) return bad("the second layout is taken for the first: known fault in DXVK 3.2.1");
    for (int i = 0; i < 16; i++) { ABOUT("b", f[i * 3], i * 3, 0); ABOUT("b", f[i * 3 + 1], 7, 0); ABOUT("c", f[i * 3 + 2], i * 0.25, 0); }
    return good("two layouts of one shader");
}

/* ================================================================ checks: textures and formats */
static int c_texture_array(void)
{
    UINT px[5][16];
    D3D10_SUBRESOURCE_DATA s[5];
    D3D10_RENDER_TARGET_VIEW_DESC d = { .Format = RGBA8, .ViewDimension = D3D10_RTV_DIMENSION_TEXTURE2DARRAY, .Texture2DArray = { 0, 3, 1 } };
    ID3D10Texture2D *a, *t = texture(RGBA8, 5, 1, RT);
    ID3D10RenderTargetView *v;
    const UINT *g;
    for (UINT l = 0; l < 5; l++) {
        for (int i = 0; i < 16; i++) px[l][i] = rgba(l * 40, 255 - l * 10, 7, 255);
        s[l] = (D3D10_SUBRESOURCE_DATA){ px[l], 16, 0 };
    }
    a = texture(RGBA8, 4, 4, RT | SR, .layers = 5, .data = s);
    v = rtv(a, &d);
    D(OMSetRenderTargets, 1, &v, NULL);
    viewport(0, 0, 4, 4);
    f4(0, 0.2f, 0.4f, 0.6f, 0.8f);
    USE_PS(ps_const);
    full(); /* only layer 3 */
    target(t, NULL);
    use_sampler(0, POINT_, CLAMP, D3D10_COMPARISON_NEVER);
    ps_srv(0, srv(a, NULL));
    USE_PS(ps_array);
    full();
    g = pull(t, 0, 20, 1);
    for (int l = 0; l < 5; l++) COLOR("layer", g[l], l == 3 ? rgba(51, 102, 153, 204) : px[l][0], 0);
    return good("5 layers, one drawn into");
}
static int cubes(int count) /* 1: TextureCube, 2: TextureCubeArray */
{
    UINT px[12][16], n = (UINT)count * 6;
    D3D10_SUBRESOURCE_DATA s[12];
    D3D10_SHADER_RESOURCE_VIEW_DESC d = { .Format = RGBA8, .ViewDimension = D3D10_SRV_DIMENSION_TEXTURECUBE, .TextureCube = { 0, 1 } };
    D3D10_SHADER_RESOURCE_VIEW_DESC1 d1 = { .Format = RGBA8, .ViewDimension = D3D10_1_SRV_DIMENSION_TEXTURECUBEARRAY, .TextureCubeArray = { 0, 1, 0, 2 } };
    ID3D10ShaderResourceView1 *v;
    ID3D10Texture2D *a, *t = texture(RGBA8, n, 1, RT);
    const UINT *g;
    for (UINT l = 0; l < n; l++) {
        for (int i = 0; i < 16; i++) px[l][i] = rgba(l * 20, 255 - l * 20, l, 255);
        s[l] = (D3D10_SUBRESOURCE_DATA){ px[l], 16, 0 };
    }
    a = texture(RGBA8, 4, 4, SR, .layers = n, .misc = D3D10_RESOURCE_MISC_TEXTURECUBE, .data = s);
    target(t, NULL);
    use_sampler(0, POINT_, CLAMP, D3D10_COMPARISON_NEVER);
    if (count == 1) { ps_srv(0, srv(a, &d)); USE_PS(ps_cube); }
    else {
        OK(D(CreateShaderResourceView1, (ID3D10Resource *)a, &d1, &v));
        ps_srv(0, (ID3D10ShaderResourceView *)own(v));
        USE_PS(ps_cubes_41);
    }
    full();
    g = pull(t, 0, n * 4, 1);
    for (UINT l = 0; l < n; l++) COLOR("face", g[l], px[l][0], 0);
    return good("%d faces", (int)n);
}
static int c_cube(void) { return cubes(1); }
static int c_cube_array(void) { NEEDS_10_1; return cubes(2); }
static int c_1d_3d(void)
{
    static const UINT line[4] = { 0xff000000, 0xff000050, 0xff0000a0, 0xff0000f0 };
    UINT px[64];
    D3D10_RENDER_TARGET_VIEW_DESC d = { .Format = RGBA8, .ViewDimension = D3D10_RTV_DIMENSION_TEXTURE3D, .Texture3D = { 0, 1, 1 } };
    ID3D10Texture2D *t = texture(RGBA8, 8, 1, RT);
    ID3D10Texture3D *c;
    ID3D10RenderTargetView *v;
    const UINT *g;
    for (UINT i = 0; i < 64; i++) px[i] = rgba(i % 4 * 80, i / 16 * 60, 0, 255);
    c = texture3(RGBA8, 4, 4, 4, RT | SR, px, 16);
    target(t, NULL);
    use_sampler(0, LINEAR, CLAMP, D3D10_COMPARISON_NEVER);
    ps_srv(0, srv(texture1(RGBA8, 4, line), NULL));
    ps_srv(1, srv(c, NULL));
    USE_PS(ps_1d3d);
    full();
    g = pull(t, 0, 32, 1);
    for (UINT i = 0; i < 4; i++) {
        UINT m = i < 3 ? i * 2 + 1 : 6; /* half way between texel i and the next one */
        COLOR("1D", g[i], rgba(m * 40, 0, 0, 255), 1);
        COLOR("3D", g[4 + i], rgba(m * 40, m * 30, 0, 255), 1);
    }
    ps_srv(1, NULL);
    v = rtv(c, &d);
    D(OMSetRenderTargets, 1, &v, NULL);
    viewport(0, 0, 4, 4);
    f4(0, 1, 1, 1, 1);
    USE_PS(ps_const);
    full();
    g = pull_3d(c, 4);
    for (int i = 0; i < 64; i++) WANT("slice", g[i], i / 16 == 1 ? ~0u : px[i]);
    return good("linear filter, drawing into a slice");
}
/* Shows the texel (x, y) of a texture at pixel (x, y) of a float target and reads that. */
static const float *load_with(ID3D10PixelShader *s, ID3D10ShaderResourceView *v, UINT w, UINT h)
{
    ID3D10Texture2D *t = texture(RGBA32F, w, h, RT);
    target(t, NULL);
    ps_srv(0, v);
    D(PSSetShader, s);
    full();
    ps_srv(0, NULL);
    return pull(t, 0, w * 16, h);
}
static const float *load_all(ID3D10ShaderResourceView *v, UINT w, UINT h) { return load_with(mk_ps(SH(ps_load)), v, w, h); }
/* 2 different blocks b, in a texture of its own and in a texture with 2 layers and 2 mip levels, where each layer and level starts
 * with the other block. D3D11 functional specification 19.5.2: the error is below a constant of the format + 3% of the
 * distance between the two end points of the block, and 0, 1 and -1 are exact. */
static void block_check(const char *name, DXGI_FORMAT f, const BYTE *b, UINT size, float want[2][16][4], float tol, float span[2][4])
{
    BYTE px[2][8 * 16];
    D3D10_SUBRESOURCE_DATA s[4];
    void *t;
    for (UINT k = 0; k < 2; k++) for (UINT i = 0; i < 8; i++) memcpy(px[k] + i * size, b + ((i + i / 4 + k) & 1) * size, size); /* 4 x 2 blocks */
    for (UINT i = 0; i < 4; i++) s[i] = (D3D10_SUBRESOURCE_DATA){ px[(i / 2 + i % 2) & 1], size * 4, 0 };
    t = texture(f, 16, 8, SR, .layers = 2, .mips = 2, .data = s);
    for (int i = 0; i < 5; i++) { /* 0: the texture of its own */
        UINT layer = i ? (UINT)(i - 1) / 2 : 0, mip = i ? (UINT)(i - 1) % 2 : 0, w = i && !mip ? 16 : 8, h = i && !mip ? 8 : 4;
        D3D10_SHADER_RESOURCE_VIEW_DESC d = { .Format = f, .ViewDimension = D3D10_SRV_DIMENSION_TEXTURE2DARRAY, .Texture2DArray = { mip, 1, layer, 1 } };
        const float *g = i ? load_with(mk_ps(SH(ps_load_slice)), srv(t, &d), w, h) : load_all(srv(texture_with(f, 8, 4, SR, b, size * 2), NULL), 8, 4);
        for (UINT y = 0; y < h; y++) for (UINT x = 0; x < w; x++) for (int k = 0; k < 4; k++) {
            UINT which = (x / 4 + y / 4 + layer + mip) & 1;
            float v = want[which][y % 4 * 4 + x % 4][k];
            bc_value(name, (int)mip, i ? (int)layer : -1, g[(y * w + x) * 4 + (UINT)k], v, v == 0 || fabsf(v) == 1 ? 0 : tol + (span ? 0.03f * span[which][k] : 0));
        }
    }
    bc_end(name, f <= DXGI_FORMAT_BC3_UNORM_SRGB ? BC_COLOR : BC_ALPHA);
}
static void span_color(const BYTE *c, float s[4])
{
    int a = c[0] | c[1] << 8, b = c[2] | c[3] << 8;
    s[0] = (float)abs((a >> 11) - (b >> 11)) / 31;
    s[1] = (float)abs((a >> 5 & 63) - (b >> 5 & 63)) / 63;
    s[2] = (float)abs((a & 31) - (b & 31)) / 31;
}
static float span_alpha(const BYTE *a, int s) { return s ? (float)abs((signed char)a[0] - (signed char)a[1]) / 127 : (float)abs(a[0] - a[1]) / 255; }
static int c_bc1_5(void)
{
    static const BYTE c[2][8] = { { 0x1f, 0xf8, 0xe0, 0x07, 0x1b, 0xe4, 0x72, 0x8d }, { 0x34, 0x12, 0x78, 0x96, 0xe4, 0x1b, 0xff, 0x55 } }; /* 4 and 3 colours */
    static const BYTE a[2][8] = { { 250, 10, 0x88, 0xc6, 0xfa, 0x05, 0x39, 0x77 }, { 30, 200, 0x88, 0xc6, 0xfa, 0x77, 0x39, 0x05 } }; /* 8 and 6 values */
    static const BYTE a2[2][8] = { { 100, 190, 0x12, 0x34, 0x56, 0x78, 0x9a, 0xbc }, { 0x81, 0x7f, 0xfa, 0xc6, 0x88, 0x01, 0x23, 0x45 } };
    float w[2][16][4], sp[2][4] = { { 0 } };
    BYTE b[2][16];
    bc_start();
    for (int k = 0; k < 2; k++) { bc_color(c[k], 0, w[k]); span_color(c[k], sp[k]); }
    block_check("BC1", DXGI_FORMAT_BC1_UNORM, c[0], 8, w, 1.0f / 255, sp);
    for (int k = 0; k < 2; k++) {
        memcpy(b[k], a2[k], 8);
        memcpy(b[k] + 8, c[k], 8);
        bc_color(c[k], 1, w[k]);
        for (int i = 0; i < 16; i++) w[k][i][3] = (float)(a2[k][i / 2] >> i % 2 * 4 & 15) / 15;
    }
    block_check("BC2", DXGI_FORMAT_BC2_UNORM, b[0], 16, w, 1.0f / 255, sp);
    for (int k = 0; k < 2; k++) { memcpy(b[k], a[k], 8); bc_alpha(a[k], 0, 3, w[k]); sp[k][3] = span_alpha(a[k], 0); }
    block_check("BC3", DXGI_FORMAT_BC3_UNORM, b[0], 16, w, 1.0f / 255, sp);
    for (int s = 0; s < 2; s++) {
        float tol = s ? 1.0f / 32767 : 1.0f / 65535;
        for (int k = 0; k < 2; k++) {
            for (int i = 0; i < 16; i++) { w[k][i][1] = w[k][i][2] = 0; w[k][i][3] = 1; }
            bc_alpha(a[k], s, 0, w[k]);
            sp[k][0] = span_alpha(a[k], s);
            sp[k][1] = span_alpha(a2[k], s);
        }
        block_check(s ? "BC4 signed" : "BC4", s ? DXGI_FORMAT_BC4_SNORM : DXGI_FORMAT_BC4_UNORM, a[0], 8, w, tol, sp);
        for (int k = 0; k < 2; k++) {
            memcpy(b[k], a[k], 8);
            memcpy(b[k] + 8, a2[k], 8);
            bc_alpha(a2[k], s, 1, w[k]);
        }
        block_check(s ? "BC5 signed" : "BC5", s ? DXGI_FORMAT_BC5_SNORM : DXGI_FORMAT_BC5_UNORM, b[0], 16, w, tol, sp);
    }
    return bc_result();
}
/* Draws f[0] into a target of format f, compares the bytes, and reads the texel back in a shader. */
static int format_check(const char *name, DXGI_FORMAT f, UINT size, const float *in, const void *want, int tol, const float *back, float btol)
{
    ID3D10Texture2D *t = texture(f, 4, 4, RT | SR);
    const BYTE *g;
    const float *l;
    target(t, NULL);
    f4(0, in[0], in[1], in[2], in[3]);
    USE_PS(ps_const);
    full();
    unbind_targets();
    g = pull(t, 0, 4 * size, 4);
    for (UINT i = 0; i < 16 * size; i++) if (abs(g[i] - ((const BYTE *)want)[i % size]) > tol)
        return bad("%s: byte %u is %02x, want %02x", name, i % size, g[i], ((const BYTE *)want)[i % size]);
    l = load_all(srv(t, NULL), 4, 4);
    for (int i = 0; i < 64; i++) ABOUT(name, l[i], back[i % 4], btol);
    return PASS;
}
static int c_color_formats(void)
{
    static const float a[4] = { 0.2f, 0.4f, 0.6f, 0.8f }, b[4] = { 2, 0.25f, 0.5f, 1 }, s[4] = { 1, -1, 0, 1 };
    static const WORD w16[4] = { 13107, 26214, 39321, 52428 }, h16[4] = { 0x4000, 0x3800, 0x3400, 0x3c00 };
    static const float fb[4] = { 2, 0.5f, 0.25f, 1 };
    UINT srgb8 = 0;
    const UINT p10 = 205 | 409 << 10 | 614 << 20 | 2u << 30, p8 = rgba(51, 102, 153, 204);
    const UINT p11 = 0x400 | 0x380 << 11 | (UINT)0x1a0 << 22; /* 2, 0.5, 0.25: exponents 16, 14, 13 */
    const struct { const char *name; DXGI_FORMAT f; UINT size; const float *in; const void *want; int tol; float back[4], btol; } T[] = {
        { "RGBA8", RGBA8, 4, a, &p8, 0, { 0.2f, 0.4f, 0.6f, 0.8f }, 0.001f },
        { "RGBA8 sRGB", DXGI_FORMAT_R8G8B8A8_UNORM_SRGB, 4, a, &srgb8, 1, { 0.2f, 0.4f, 0.6f, 0.8f }, 0.006f },
        { "RGB10A2", DXGI_FORMAT_R10G10B10A2_UNORM, 4, a, &p10, 0, { 0.2004f, 0.3998f, 0.6002f, 0.6667f }, 0.001f },
        { "RGBA16", DXGI_FORMAT_R16G16B16A16_UNORM, 8, a, w16, 1, { 0.2f, 0.4f, 0.6f, 0.8f }, 0.0001f },
        { "RGBA16F", RGBA16F, 8, fb, h16, 0, { 2, 0.5f, 0.25f, 1 }, 0 },
        { "RG11B10F", DXGI_FORMAT_R11G11B10_FLOAT, 4, fb, &p11, 0, { 2, 0.5f, 0.25f, 1 }, 0 },
        { "RGBA32F", RGBA32F, 16, b, b, 0, { 2, 0.25f, 0.5f, 1 }, 0 },
        { "R32F", DXGI_FORMAT_R32_FLOAT, 4, b, b, 0, { 2, 0, 0, 1 }, 0 },
        { "RG8 signed", DXGI_FORMAT_R8G8_SNORM, 2, s, "\x7f\x81", 0, { 1, -1, 0, 1 }, 0 },
    };
    const UINT e9 = 0x100 | 0x80 << 9 | 0x40 << 18 | 17u << 27; /* shared exponent: 2, 1, 0.5 */
    const float *l;
    int r;
    for (int i = 0; i < 4; i++) srgb8 |= (UINT)lrintf(255 * (i < 3 ? srgb(a[i]) : a[i])) << 8 * i;
    for (UINT i = 0; i < N(T); i++) if ((r = format_check(T[i].name, T[i].f, T[i].size, T[i].in, T[i].want, T[i].tol, T[i].back, T[i].btol)) != PASS) return r;
    l = load_all(srv(texture_with(DXGI_FORMAT_R9G9B9E5_SHAREDEXP, 1, 1, SR, &e9, 4), NULL), 1, 1);
    ABOUT("RGB9E5", l[0], 2, 0);
    ABOUT("RGB9E5", l[1], 1, 0);
    ABOUT("RGB9E5", l[2], 0.5, 0);
    return good("%d formats", (int)(N(T)) + 1);
}
static int c_integer_formats(void)
{
    static const UINT ui[4] = { 7, 200, 100, 3 };
    static const int si[4] = { -5, 100, -128, 127 };
    const UINT pi10 = 7 | 200 << 10 | 100 << 20 | 3u << 30;
    const struct { const char *name; DXGI_FORMAT f; UINT size; const UINT *in; int sign; const void *want; } I[] = {
        { "RGBA32 uint", RGBA32UI, 16, ui, 0, ui }, { "RGBA8 uint", RGBA8UI, 4, ui, 0, "\x07\xc8\x64\x03" },
        { "RGBA8 sint", DXGI_FORMAT_R8G8B8A8_SINT, 4, (const UINT *)si, 1, "\xfb\x64\x80\x7f" }, { "R16 uint", DXGI_FORMAT_R16_UINT, 2, ui, 0, "\x07\0" },
        { "RGB10A2 uint", DXGI_FORMAT_R10G10B10A2_UINT, 4, ui, 0, &pi10 },
    };
    for (UINT i = 0; i < N(I); i++) {
        ID3D10Texture2D *t = texture(I[i].f, 4, 4, RT | SR), *o = texture(RGBA32UI, 4, 4, RT);
        UINT chan = I[i].size == 2 ? 1 : 4;
        const BYTE *g;
        const UINT *u;
        target(t, NULL);
        memcpy(p.u[0], I[i].in, 16);
        if (I[i].sign) USE_PS(ps_int);
        else USE_PS(ps_uint);
        full();
        unbind_targets();
        g = pull(t, 0, 4 * I[i].size, 4);
        for (UINT k = 0; k < 16 * I[i].size; k++) WANT(I[i].name, g[k], ((const BYTE *)I[i].want)[k % I[i].size]);
        if (I[i].sign) continue; /* a signed result does not fit into the unsigned target below */
        target(o, NULL);
        ps_srv(0, srv(t, NULL));
        USE_PS(ps_load_uint);
        full();
        ps_srv(0, NULL);
        u = pull(o, 0, 64, 4);
        for (UINT k = 0; k < 64; k++) WANT(I[i].name, u[k], k % 4 < chan ? I[i].in[k % 4] : k % 4 == 3);
    }
    return good("%d formats", (int)N(I));
}
static ID3D10DepthStencilView *depth(DXGI_FORMAT f, UINT w, UINT h, float clear)
{
    ID3D10DepthStencilView *v = dsv(texture(f, w, h, DS), NULL);
    D(ClearDepthStencilView, v, D3D10_CLEAR_DEPTH | D3D10_CLEAR_STENCIL, clear, 0);
    return v;
}
static int c_depth_stencil(void)
{
    static const struct { const char *name; DXGI_FORMAT res, view, d, s; int stencil; } T[4] = {
        { "D16", DXGI_FORMAT_R16_TYPELESS, DXGI_FORMAT_D16_UNORM, DXGI_FORMAT_R16_UNORM, 0, 0 },
        { "D32F", DXGI_FORMAT_R32_TYPELESS, DXGI_FORMAT_D32_FLOAT, DXGI_FORMAT_R32_FLOAT, 0, 0 },
        { "D24S8", DXGI_FORMAT_R24G8_TYPELESS, DXGI_FORMAT_D24_UNORM_S8_UINT, DXGI_FORMAT_R24_UNORM_X8_TYPELESS, DXGI_FORMAT_X24_TYPELESS_G8_UINT, 1 },
        { "D32FS8", DXGI_FORMAT_R32G8X24_TYPELESS, DXGI_FORMAT_D32_FLOAT_S8X24_UINT, DXGI_FORMAT_R32_FLOAT_X8X24_TYPELESS, DXGI_FORMAT_X32_TYPELESS_G8X24_UINT, 1 } };
    for (int i = 0; i < 4; i++) {
        ID3D10Texture2D *z = texture(T[i].res, 8, 8, DS | SR), *t = texture(RGBA32F, 8, 8, RT);
        D3D10_DEPTH_STENCIL_VIEW_DESC vd = { .Format = T[i].view, .ViewDimension = D3D10_DSV_DIMENSION_TEXTURE2D };
        ID3D10DepthStencilView *v = dsv(z, &vd);
        D3D10_DEPTH_STENCIL_DESC d = { TRUE, D3D10_DEPTH_WRITE_MASK_ALL, D3D10_COMPARISON_LESS, T[i].stencil, 0xff, 0xff,
            { D3D10_STENCIL_OP_KEEP, D3D10_STENCIL_OP_KEEP, D3D10_STENCIL_OP_INCR_SAT, D3D10_COMPARISON_ALWAYS },
            { D3D10_STENCIL_OP_KEEP, D3D10_STENCIL_OP_KEEP, D3D10_STENCIL_OP_DECR, D3D10_COMPARISON_ALWAYS } };
        ID3D10DepthStencilState *s;
        const float *g;
        D(ClearDepthStencilView, v, D3D10_CLEAR_DEPTH | (T[i].stencil ? D3D10_CLEAR_STENCIL : 0), 1, 5);
        OK(D(CreateDepthStencilState, &d, &s));
        D(OMSetDepthStencilState, own(s), 0);
        D(OMSetRenderTargets, 0, NULL, v);
        viewport(0, 0, 8, 8);
        D(PSSetShader, NULL);
        for (int k = 0; k < 3; k++) { /* left: front faces, stencil + 1; right: back faces, stencil - 1; then one that is behind both */
            raster(.ccw = k == 1, .scissor = 1);
            scissor(k == 1 ? 4 : 0, 0, k ? 8 : 4, 8);
            f4(3, 0, 0, 0, k == 0 ? 0.25f : k == 1 ? 0.5f : 0.75f);
            full();
        }
        /* read depth and stencil in a shader */
        target(t, NULL);
        D(OMSetDepthStencilState, NULL, 0);
        ps_srv(0, srv_as(z, T[i].d));
        if (T[i].stencil) ps_srv(1, srv_as(z, T[i].s));
        USE_PS(ps_depth);
        raster(0);
        full();
        ps_srv(0, NULL);
        ps_srv(1, NULL);
        g = pull(t, 0, 128, 8);
        for (int k = 0; k < 64; k++, g += 4) {
            ABOUT(T[i].name, g[0], k % 8 < 4 ? 0.25 : 0.5, 0.0001);
            WANT("stencil", g[1], !T[i].stencil ? 0 : k % 8 < 4 ? 6 : 4);
        }
        /* a test against both */
        d = (D3D10_DEPTH_STENCIL_DESC){ TRUE, D3D10_DEPTH_WRITE_MASK_ZERO, D3D10_COMPARISON_GREATER, T[i].stencil, 0xff, 0,
            { D3D10_STENCIL_OP_KEEP, D3D10_STENCIL_OP_KEEP, D3D10_STENCIL_OP_KEEP, D3D10_COMPARISON_EQUAL },
            { D3D10_STENCIL_OP_KEEP, D3D10_STENCIL_OP_KEEP, D3D10_STENCIL_OP_KEEP, D3D10_COMPARISON_EQUAL } };
        OK(D(CreateDepthStencilState, &d, &s));
        D(OMSetDepthStencilState, own(s), 4);
        for (int k = 0; k < 2; k++) { /* 0.6 lies behind both halves, 0.4 only behind the left one, which has the stencil 6 */
            target(t, v);
            f4(0, 1, 1, 1, 1);
            f4(3, 0, 0, 0, k ? 0.4f : 0.6f);
            USE_PS(ps_const);
            full();
            g = pull(t, 0, 128, 8);
            for (int m = 0; m < 64; m++) WANT("depth and stencil test", g[m * 4], T[i].stencil ? !k && m % 8 > 3 : !k || m % 8 < 4);
        }
        unbind_targets();
    }
    return good("4 formats, two-sided stencil");
}
static ID3D10ShaderResourceView *two_depths(void) /* 2 x 1 texels: 0.2 and 0.8 */
{
    ID3D10Texture2D *z = texture(DXGI_FORMAT_R32_TYPELESS, 2, 1, DS | SR);
    D3D10_DEPTH_STENCIL_VIEW_DESC d = { .Format = DXGI_FORMAT_D32_FLOAT, .ViewDimension = D3D10_DSV_DIMENSION_TEXTURE2D };
    D(OMSetRenderTargets, 0, NULL, dsv(z, &d));
    depth_state(D3D10_COMPARISON_ALWAYS, 1);
    raster(.scissor = 1);
    viewport(0, 0, 2, 1);
    D(PSSetShader, NULL);
    for (int i = 0; i < 2; i++) {
        scissor(i, 0, i + 1, 1);
        f4(3, 0, 0, 0, i ? 0.8f : 0.2f);
        full();
    }
    raster(0);
    D(OMSetDepthStencilState, NULL, 0);
    unbind_targets();
    return srv_as(z, DXGI_FORMAT_R32_FLOAT);
}
static int c_shadow_compare(void)
{
    ID3D10ShaderResourceView *z = two_depths();
    ID3D10Texture2D *t = texture(RGBA32F, 8, 1, RT);
    const float *g;
    target(t, NULL);
    ps_srv(0, z);
    use_sampler(1, D3D10_FILTER_COMPARISON_MIN_MAG_MIP_LINEAR, CLAMP, D3D10_COMPARISON_LESS_EQUAL);
    f4(0, 0.5f, 0, 0, 0);
    USE_PS(ps_shadow);
    full();
    g = pull(t, 0, 128, 1);
    for (int i = 0; i < 8; i++) {
        float x = (((float)i + 0.5f) / 8 - 0.25f) * 2;
        ABOUT("filtered comparison", g[i * 4], x < 0 ? 0 : x > 1 ? 1 : x, 0.01);
    }
    return good("linear filter of the comparison");
}
/* Reads the samples of a 4x target: got[sample][pixel][channel]. */
static float got[4][64][4];
static void read_samples(ID3D10Texture2D *m)
{
    for (UINT s = 0; s < 4; s++) {
        ID3D10Texture2D *o = texture(RGBA32F, 8, 8, RT);
        D(OMSetBlendState, NULL, NULL, ~0u);
        target(o, NULL);
        ps_srv(0, srv(m, NULL));
        u4(0, s, 0, 0, 0);
        USE_PS(ps_read_sample);
        full();
        ps_srv(0, NULL);
        memcpy(got[s], pull(o, 0, 128, 8), sizeof(got[s]));
    }
}
static int c_multisample(void) /* one sample at a time with the mask of the blend state, read one by one, then resolved */
{
    ID3D10Texture2D *m, *t = texture(RGBA16F, 8, 8, RT);
    const WORD *h;
    UINT q = 0;
    D(CheckMultisampleQualityLevels, RGBA16F, 4, &q);
    if (!q) return fl < D3D10_FEATURE_LEVEL_10_1 ? missing("4 samples") : bad("4 samples are required, but not offered");
    m = texture(RGBA16F, 8, 8, RT | SR, .samples = 4);
    target(m, NULL);
    USE_PS(ps_const);
    for (int s = 0; s < 4; s++) {
        D(OMSetBlendState, NULL, NULL, 1u << s);
        f4(0, (float)(1 << s), 0, 0, 1);
        full();
    }
    read_samples(m);
    for (int s = 0; s < 4; s++) for (int i = 0; i < 64; i++) ABOUT("sample", got[s][i][0], 1 << s, 0);
    GO(ResolveSubresource, (ID3D10Resource *)t, 0, (ID3D10Resource *)m, 0, RGBA16F);
    h = pull(t, 0, 64, 8);
    for (int i = 0; i < 64; i++) ABOUT("resolved", half_float(h[i * 4]), 3.75, 0.01);
    return good("sample mask, reading each sample, resolve");
}
static int c_alpha_coverage(void)
{
    static const D3D10_BLEND_DESC a2c = { TRUE, { FALSE }, ONE_ZERO, { 15 } };
    ID3D10Texture2D *m = texture(RGBA16F, 8, 8, RT | SR, .samples = 4);
    for (int k = 0; k < 3; k++) { /* alpha to coverage: 0 no sample, 1 all, 0.5 some */
        f4(0, 1, 1, 1, (float)k / 2);
        target(m, NULL);
        blend_state(&a2c, ~0u, NULL);
        USE_PS(ps_const);
        full();
        read_samples(m);
        for (int i = 0; i < 64; i += 4) {
            int n = 0;
            for (int j = 0; j < 16; j++) n += got[j % 4][i / 16 * 16 + i % 16 / 4 * 2 + j / 4 % 2 + j / 8 * 8][0] == 1; /* 2 x 2 pixels, for dithering */
            if (k == 0 ? n != 0 : k == 2 ? n != 16 : n < 5 || n > 11) return bad("alpha to coverage: alpha %g gave %d of 16 samples", k / 2.0, n);
        }
    }
    return good("alpha 0, 0.5 and 1");
}
static int c_sample_shading(void)
{
    static const float x[4] = { -2 / 128.0f, 6 / 128.0f, -6 / 128.0f, 2 / 128.0f }; /* the standard pattern, in widths of the target */
    static const UINT n[3] = { 2, 4, 8 };
    ID3D10Texture2D *m, *o;
    NEEDS_10_1;
    for (int i = 0; i < 3; i++) {
        UINT q = 0;
        D(CheckMultisampleQualityLevels, RGBA16F, n[i], &q);
        if (!q) {
            if (i == 1) return bad("4 samples are required, but not offered");
            continue;
        }
        m = texture(RGBA16F, 8, 8, RT | SR, .samples = n[i]);
        target(m, NULL);
        USE_PS(ps_sample_41);
        full();
        for (UINT s = 0; s < n[i]; s++) {
            const float *g;
            o = texture(RGBA32F, 8, 8, RT);
            target(o, NULL);
            ps_srv(0, srv(m, NULL));
            u4(0, s, 0, 0, 0);
            USE_PS(ps_read_sample_41);
            full();
            ps_srv(0, NULL);
            g = pull(o, 0, 128, 8);
            for (int k = 0; k < 64; k++) {
                ABOUT("SV_SampleIndex", g[k * 4], s, 0);
                if (n[i] == 4) ABOUT("interpolation at the sample", g[k * 4 + 1], ((float)(k % 8) + 0.5f) / 8 + x[s], 0.001);
            }
        }
    }
    return good("a shader run and an interpolated value for each sample");
}
static int c_coverage_output(void)
{
    ID3D10Texture2D *m;
    NEEDS_10_1;
    m = texture(RGBA16F, 8, 8, RT | SR, .samples = 4);
    f4(0, 1, 1, 1, 1);
    target(m, NULL);
    USE_PS(ps_mask_41);
    u4(0, 10, 0, 0, 0);
    full();
    read_samples(m);
    for (int s = 0; s < 4; s++) for (int i = 0; i < 64; i++) ABOUT("mask 10", got[s][i][0], s % 2, 0);
    return good("SV_Coverage");
}
static int c_depth_samples(void) /* a multisampled depth buffer as a texture */
{
    D3D10_DEPTH_STENCIL_VIEW_DESC vd = { .Format = DXGI_FORMAT_D32_FLOAT, .ViewDimension = D3D10_DSV_DIMENSION_TEXTURE2DMS };
    D3D10_SHADER_RESOURCE_VIEW_DESC sd = { .Format = DXGI_FORMAT_R32_FLOAT, .ViewDimension = D3D10_SRV_DIMENSION_TEXTURE2DMS };
    ID3D10Texture2D *z, *o;
    NEEDS_10_1;
    z = texture(DXGI_FORMAT_R32_TYPELESS, 8, 8, DS | SR, .samples = 4);
    D(OMSetRenderTargets, 0, NULL, dsv(z, &vd));
    depth_state(D3D10_COMPARISON_ALWAYS, 1);
    viewport(0, 0, 8, 8);
    for (int s = 0; s < 4; s++) {
        D(OMSetBlendState, NULL, NULL, 1u << s);
        f4(3, 0, 0, 0, 0.125f * (float)(s + 1));
        full();
    }
    D(OMSetBlendState, NULL, NULL, ~0u);
    D(OMSetDepthStencilState, NULL, 0);
    for (UINT s = 0; s < 4; s++) {
        const float *g;
        o = texture(RGBA32F, 8, 8, RT);
        target(o, NULL);
        ps_srv(0, srv(z, &sd));
        u4(0, s, 0, 0, 0);
        USE_PS(ps_read_depth_41);
        full();
        ps_srv(0, NULL);
        g = pull(o, 0, 128, 8);
        for (int i = 0; i < 64; i++) ABOUT("depth of a sample", g[i * 4], 0.125 * (s + 1), 0);
    }
    return good("4 depths in each pixel");
}

/* ================================================================ checks: output merger, rasterizer, sampling */
static int c_blending(void)
{
    static const float dst[4] = { 0.2f, 0.4f, 0.6f, 0.8f }, src[4] = { 0.6f, 0.2f, 0.8f, 0.4f }, s1[4] = { 0.5f, 0.25f, 1, 0 };
    static const float factor[4] = { 0.1f, 0.2f, 0.3f, 0.5f };
    D3D10_BLEND_DESC d = { FALSE, { TRUE }, D3D10_BLEND_SRC_ALPHA, D3D10_BLEND_INV_SRC_ALPHA, D3D10_BLEND_OP_ADD, D3D10_BLEND_ONE, D3D10_BLEND_ONE, D3D10_BLEND_OP_MAX, { 15 } };
    for (int k = 0; k < 4; k++) {
        ID3D10Texture2D *t = texture(RGBA8, 4, 4, RT);
        ID3D10RenderTargetView *v = target(t, NULL);
        UINT want = 0;
        const UINT *g;
        D(ClearRenderTargetView, v, dst);
        if (k == 1) { d.SrcBlend = D3D10_BLEND_BLEND_FACTOR; d.DestBlend = D3D10_BLEND_ONE; d.BlendOp = D3D10_BLEND_OP_REV_SUBTRACT; }
        if (k == 2) { d.SrcBlend = D3D10_BLEND_ZERO; d.DestBlend = D3D10_BLEND_SRC_COLOR; d.BlendOp = D3D10_BLEND_OP_ADD; }
        if (k == 3) { d.SrcBlend = D3D10_BLEND_SRC1_COLOR; d.DestBlend = D3D10_BLEND_INV_SRC1_COLOR; }
        blend_state(&d, ~0u, factor);
        f4(0, src[0], src[1], src[2], src[3]);
        f4(1, s1[0], s1[1], s1[2], s1[3]);
        if (k == 3) USE_PS(ps_dual);
        else USE_PS(ps_const);
        full();
        for (int c = 0; c < 4; c++) {
            float x = c == 3 ? fmaxf(src[3], dst[3]) : k == 0 ? src[c] * src[3] + dst[c] * (1 - src[3]) : k == 1 ? dst[c] - src[c] * factor[c]
                    : k == 2 ? dst[c] * src[c] : src[c] * s1[c] + dst[c] * (1 - s1[c]);
            want |= (UINT)lrintf(x * 255) << 8 * c;
        }
        g = pull(t, 0, 16, 4);
        for (int i = 0; i < 16; i++) COLOR(k == 3 ? "dual source" : k == 2 ? "source color" : k ? "blend factor" : "source alpha", g[i], want, 1);
    }
    return good("separate alpha, constant factor, dual source");
}
static int targets(int each) /* each: an own blend function for every target */
{
    ID3D10Texture2D *t[8];
    ID3D10RenderTargetView *v[8];
    D3D10_BLEND_DESC d = { FALSE, { FALSE }, D3D10_BLEND_ONE, D3D10_BLEND_ONE, D3D10_BLEND_OP_ADD, D3D10_BLEND_ONE, D3D10_BLEND_ONE, D3D10_BLEND_OP_ADD, { 0 } };
    D3D10_BLEND_DESC1 d1 = { FALSE, TRUE, { { FALSE } } };
    ID3D10BlendState1 *b;
    static const float half[4] = { 0.2f, 0.2f, 0.2f, 0.2f };
    for (int i = 0; i < 8; i++) {
        t[i] = texture(RGBA8, 4, 4, RT);
        v[i] = target(t[i], NULL);
        D(ClearRenderTargetView, v[i], half);
        d.BlendEnable[i] = i == 3 || i == 6;
        d.RenderTargetWriteMask[i] = (UINT8)(i == 3 ? 15 : (i * 3 + 1) & 15);
        d1.RenderTarget[i] = (D3D10_RENDER_TARGET_BLEND_DESC1){ i != 0, D3D10_BLEND_ONE, i & 1 ? D3D10_BLEND_ONE : D3D10_BLEND_ZERO, i == 5 ? D3D10_BLEND_OP_MAX : D3D10_BLEND_OP_ADD,
            D3D10_BLEND_ONE, D3D10_BLEND_ZERO, i == 7 ? D3D10_BLEND_OP_MIN : D3D10_BLEND_OP_ADD, 15 };
    }
    D(OMSetRenderTargets, 8, v, NULL);
    if (each) {
        OK(D(CreateBlendState1, &d1, &b));
        D(OMSetBlendState, (ID3D10BlendState *)own(b), NULL, ~0u);
    } else blend_state(&d, ~0u, NULL);
    USE_PS(ps_eight);
    full();
    for (UINT i = 0; i < 8; i++) {
        const UINT *g = pull(t[i], 0, 16, 4), c[4] = { i + 1, i * 2 + 1, 200 - i, 128 };
        UINT want = 0;
        for (int k = 0; k < 4; k++)
            want |= (each ? k == 3 ? i == 7 ? 51 : c[k] : i == 5 ? c[k] > 51 ? c[k] : 51 : i & 1 ? c[k] + 51 > 255 ? 255 : c[k] + 51 : c[k]
                          : !(d.RenderTargetWriteMask[i] >> k & 1) ? 51 : d.BlendEnable[i] ? c[k] + 51 : c[k]) << 8 * k;
        for (int k = 0; k < 16; k++) COLOR("target", g[k], want, 0);
    }
    return each ? good("8 blend functions") : good("8 targets, own write mask, blending on or off");
}
static int c_eight_targets(void) { return targets(0); }
static int c_blend_each(void) { NEEDS_10_1; return targets(1); }
static int c_rasterizer(void)
{
    ID3D10Texture2D *t = texture(RGBA8, 8, 8, RT), *z = texture(DXGI_FORMAT_R16_TYPELESS, 8, 8, DS);
    D3D10_DEPTH_STENCIL_VIEW_DESC vd = { .Format = DXGI_FORMAT_D16_UNORM, .ViewDimension = D3D10_DSV_DIMENSION_TEXTURE2D };
    ID3D10DepthStencilView *v = dsv(z, &vd);
    static const float tri[3][2] = { { -0.625f, 0.625f }, { 0.625f, 0.625f }, { -0.625f, -0.625f } }; /* corners on the pixels 1 and 6 */
    static const D3D10_INPUT_ELEMENT_DESC pos = { "POS", 0, DXGI_FORMAT_R32G32_FLOAT, 0, 0, D3D10_INPUT_PER_VERTEX_DATA, 0 };
    const UINT *g;
    const WORD *h;
    int n = 0;
    f4(0, 1, 1, 1, 1);
    USE_PS(ps_const);
    target(t, NULL);
    raster(.scissor = 1);
    scissor(2, 1, 5, 7);
    full();
    g = pull(t, 0, 32, 8);
    for (int i = 0; i < 64; i++) WANT("scissor", g[i], i % 8 >= 2 && i % 8 < 5 && i / 8 >= 1 && i / 8 < 7 ? ~0u : 0);
    target(t, NULL);
    raster(.cull = D3D10_CULL_FRONT);
    full();
    raster(.cull = D3D10_CULL_BACK, .ccw = 1);
    full();
    g = pull(t, 0, 32, 8);
    for (int i = 0; i < 64; i++) WANT("culling", g[i], 0);
    raster(.fill = D3D10_FILL_WIREFRAME);
    D(IASetInputLayout, mk_layout(&pos, 1, SH(vs_pos)));
    set_vb(0, buffer(sizeof(tri), D3D10_BIND_VERTEX_BUFFER, tri), 8, 0);
    USE_VS(vs_pos);
    GO(Draw, 3, 0);
    D(IASetInputLayout, NULL);
    g = pull(t, 0, 32, 8);
    for (int i = 0; i < 64; i++) n += g[i] != 0;
    if (n < 12 || n > 18 || g[2 * 8 + 2]) return bad("wireframe: %d of 64 pixels, inside %08x", n, g[2 * 8 + 2]);
    /* depth bias in units of the 16 bit format, depth clip */
    target(t, v);
    D(ClearDepthStencilView, v, D3D10_CLEAR_DEPTH, 1, 0);
    depth_state(D3D10_COMPARISON_LESS, 1);
    raster(.bias = 6554);
    f4(3, 0, 0, 0, 0.5f);
    full();
    unbind_targets();
    h = pull(z, 0, 16, 8);
    for (int i = 0; i < 64; i++) ABOUT("depth bias", h[i] / 65535.0, 0.6, 0.0002);
    D(OMSetDepthStencilState, NULL, 0);
    f4(3, 0, 0, 0, 1.5f);
    target(t, NULL);
    raster(0);
    full();
    g = pull(t, 0, 32, 8);
    WANT("depth clip on", g[0], 0);
    raster(.no_clip = 1);
    full();
    g = pull(t, 0, 32, 8);
    WANT("depth clip off", g[0], ~0u);
    target(t, NULL);
    raster(0);
    USE_VS(vs_clip);
    USE_PS(ps_const);
    GO(Draw, 6, 0);
    g = pull(t, 0, 32, 8);
    for (int i = 0; i < 64; i++) WANT("clip and cull distance", g[i], i % 8 < 4 ? ~0u : 0);
    target(t, depth(DXGI_FORMAT_D32_FLOAT, 8, 8, 0.6f));
    depth_state(D3D10_COMPARISON_GREATER, 1);
    f4(0, 1, 1, 1, 1);
    f4(3, 0, 0, 0, 0.5f);
    USE_PS(ps_depth_out);
    full();
    g = pull(t, 0, 32, 8);
    for (int i = 0; i < 64; i++) WANT("SV_Depth", g[i], i % 8 < 4 ? 0 : ~0u);
    return good("scissor, culling, wireframe, bias, clip and cull distances, SV_Depth");
}
static int c_samplers(void)
{
    static const UINT px[4] = { 0xff000010, 0xff000020, 0xff000030, 0xff000040 };
    static const float border[4] = { 0.4f, 0.2f, 0, 1 };
    static const struct { D3D10_TEXTURE_ADDRESS_MODE m; const char *name; float u[4]; int want[4]; } T[5] = { /* 0 to 3: texel, 4: border */
        { D3D10_TEXTURE_ADDRESS_WRAP, "wrap", { 1.125f, -0.125f, 2.4f, -1.9f }, { 0, 3, 1, 0 } },
        { D3D10_TEXTURE_ADDRESS_MIRROR, "mirror", { 1.125f, -0.125f, 1.9f, -1.125f }, { 3, 0, 0, 3 } },
        { D3D10_TEXTURE_ADDRESS_CLAMP, "clamp", { 1.125f, -0.125f, 9, 0.4f }, { 3, 0, 3, 1 } },
        { D3D10_TEXTURE_ADDRESS_BORDER, "border", { 1.125f, -0.125f, 0.6f, 9 }, { 4, 4, 2, 4 } },
        { D3D10_TEXTURE_ADDRESS_MIRROR_ONCE, "mirror once", { 1.125f, -0.4f, -3, -0.9f }, { 3, 1, 3, 3 } } };
    ID3D10Texture2D *t = texture(RGBA8, 4, 1, RT), *m;
    ID3D10ShaderResourceView *v = srv(texture_with(RGBA8, 4, 1, SR, px, 16), NULL);
    D3D10_SUBRESOURCE_DATA s[7];
    static UINT level_px[7][4096];
    const UINT *g;
    for (UINT k = 0; k < 5; k++) {
        ID3D10SamplerState *a = mk_sampler(POINT_, T[k].m, D3D10_COMPARISON_NEVER, border);
        target(t, NULL);
        ps_srv(0, v);
        D(PSSetSamplers, 0, 1, &a);
        for (int i = 0; i < 4; i++) f4(i, T[k].u[i], 0.5f, 0, 0);
        USE_PS(ps_at);
        full();
        g = pull(t, 0, 16, 1);
        for (int i = 0; i < 4; i++) COLOR(T[k].name, g[i], T[k].want[i] == 4 ? rgba(102, 51, 0, 255) : px[T[k].want[i]], 0);
    }
    /* 16 texels along x, 1 along y: a trilinear filter takes level 4, an anisotropic one a finer level */
    for (UINT l = 0; l < 7; l++) {
        for (int i = 0; i < 4096; i++) level_px[l][i] = rgba(l * 40, 0, 0, 255);
        s[l] = (D3D10_SUBRESOURCE_DATA){ level_px[l], 4 * (64u >> l), 0 };
    }
    m = texture(RGBA8, 64, 64, SR, .mips = 7, .data = s);
    for (int k = 0; k < 2; k++) {
        target(t, NULL);
        ps_srv(0, srv(m, NULL));
        use_sampler(0, k ? D3D10_FILTER_ANISOTROPIC : LINEAR, D3D10_TEXTURE_ADDRESS_WRAP, D3D10_COMPARISON_NEVER);
        memset(p.f, 0, sizeof(p.f));
        f4(0, 16 / 64.0f, 0, 0, 1 / 64.0f);
        USE_PS(ps_grad);
        full();
        g = pull(t, 0, 16, 1);
        if (!k) ABOUT("trilinear level", (g[0] & 255) / 40.0, 4, 0.1);
        else if ((g[0] & 255) > 40 || g[0] >> 24 != 255) return bad("anisotropic 16: level %g", (g[0] & 255) / 40.0);
    }
    return good("5 address modes, border color, anisotropy 16");
}
static int c_gather(void)
{
    static const float want[2][4] = { { 21, 22, 12, 11 }, { 30, 31, 21, 20 } };
    float px[16];
    ID3D10Texture2D *t = texture(RGBA32F, 2, 1, RT);
    const float *g;
    NEEDS_10_1;
    for (int i = 0; i < 16; i++) px[i] = (float)(i % 4 + i / 4 * 10);
    target(t, NULL);
    ps_srv(0, srv(texture_with(DXGI_FORMAT_R32_FLOAT, 4, 4, SR, px, 16), NULL));
    use_sampler(0, POINT_, CLAMP, D3D10_COMPARISON_NEVER);
    USE_PS(ps_gather_41);
    full();
    g = pull(t, 0, 32, 1);
    for (int i = 0; i < 8; i++) ABOUT(i < 4 ? "red" : "offset", g[i], want[i / 4][i % 4], 0);
    return good("Gather, with an offset");
}
static int c_lod(void) /* 64 texels over 8 pixels times f[0].x */
{
    static const struct { float scale; double clamped, level; } T[4] = { { 1, 3, 3 }, { 0.0625f, 0, -1 }, { 2, 4, 4 }, { 64, 6, 9 } };
    ID3D10Texture2D *m = texture(RGBA8, 64, 64, RT | SR, .mips = 7), *t = texture(RGBA32F, 8, 8, RT);
    const float *g;
    NEEDS_10_1;
    use_sampler(0, LINEAR, D3D10_TEXTURE_ADDRESS_WRAP, D3D10_COMPARISON_NEVER);
    for (int i = 0; i < 4; i++) {
        target(t, NULL);
        ps_srv(0, srv(m, NULL));
        f4(0, T[i].scale, 0, 0, 0);
        USE_PS(ps_lod_41);
        full();
        g = pull(t, 0, 128, 8);
        for (int k = 0; k < 64; k++) { ABOUT("clamped level", g[k * 4], T[i].clamped, 0.05); ABOUT("level", g[k * 4 + 1], T[i].level, 0.05); }
    }
    return good("4 levels, clamped and not");
}
static int c_mipmaps(void)
{
    static const UINT q[4] = { 0xff000000, 0xff0000ff, 0xff00ff00, 0xffff8040 };
    const UINT avg = rgba((255 + 64 + 2) / 4, (255 + 128 + 2) / 4, 64, 255);
    UINT px[64];
    ID3D10Texture2D *m = texture(RGBA8, 8, 8, RT | SR, .mips = 4, .misc = D3D10_RESOURCE_MISC_GENERATE_MIPS);
    ID3D10Texture2D *t = texture(RGBA8, 8, 8, RT);
    D3D10_SHADER_RESOURCE_VIEW_DESC d = { .Format = RGBA8, .ViewDimension = D3D10_SRV_DIMENSION_TEXTURE2D, .Texture2D = { 2, 2 } };
    ID3D10ShaderResourceView *v = srv(m, NULL);
    const UINT *g;
    for (int i = 0; i < 64; i++) px[i] = q[i / 32 * 2 + i % 8 / 4];
    D(UpdateSubresource, (ID3D10Resource *)m, 0, NULL, px, 32, 0);
    GO(GenerateMips, v);
    g = pull(m, 2, 8, 2);
    for (int i = 0; i < 4; i++) COLOR("level 2", g[i], q[i], 1);
    g = pull(m, 3, 4, 1);
    COLOR("level 3", g[0], avg, 2);
    use_sampler(0, POINT_, CLAMP, D3D10_COMPARISON_NEVER);
    for (int k = 0; k < 3; k++) { /* explicit level, bias, view of the small levels */
        target(t, NULL);
        ps_srv(0, k == 2 ? srv(m, &d) : v);
        for (int i = 0; i < 4; i++) f4(i, 0.9f, 0.1f, k == 0 ? 3 : 1, 0);
        if (k == 1) { f4(0, 3, 0, 0, 0); USE_PS(ps_bias); }
        else { viewport(0, 0, 4, 1); USE_PS(ps_at); }
        full();
        g = pull(t, 0, 32, 8);
        COLOR(k == 0 ? "SampleLevel" : k == 1 ? "SampleBias" : "view of levels 2 and 3", g[0], avg, 2);
    }
    return good("GenerateMips, level, bias, view of two levels");
}
static int c_offsets(void)
{
    UINT px[64];
    D3D10_SUBRESOURCE_DATA s[2] = { { px, 32, 0 }, { px, 16, 0 } };
    ID3D10Texture2D *t = texture(RGBA8, 4, 1, RT);
    const UINT *g;
    for (UINT i = 0; i < 64; i++) px[i] = i * 0x01030507u;
    target(t, NULL);
    ps_srv(0, srv(texture(RGBA8, 8, 8, SR, .mips = 2, .data = s), NULL));
    use_sampler(0, POINT_, CLAMP, D3D10_COMPARISON_NEVER);
    USE_PS(ps_offset);
    full();
    g = pull(t, 0, 16, 1);
    for (int i = 0; i < 3; i++) COLOR(i == 1 ? "Load with an offset" : i ? "sample" : "sample with an offset", g[i], px[4 * 8], 0);
    COLOR("GetDimensions", g[3], rgba(4, 4, 2, 255), 0);
    return good("offsets, sizes and levels");
}
static int c_max_sizes(void)
{
    static BYTE px[8192];
    static const float one[4] = { 1, 1, 1, 1 };
    ID3D10Texture2D *o = texture(RGBA8, 1, 1, RT), *t;
    const BYTE *b;
    px[8191] = 200;
    for (int k = 0; k < 6; k++) { /* wide, high, 1D, 3D wide, 3D deep, 2048 layers */
        const char *const name[6] = { "8192 wide", "8192 high", "8192 1D", "2048 wide 3D", "2048 deep 3D", "512 layers" };
        target(o, NULL);
        u4(0, 0, 0, 0, 0);
        switch (k) {
        case 0: ps_srv(0, srv(texture_with(DXGI_FORMAT_R8_UNORM, 8192, 1, SR, px, 8192), NULL)); p.u[0][0] = 8191; USE_PS(ps_last); break;
        case 1: ps_srv(0, srv(texture_with(DXGI_FORMAT_R8_UNORM, 1, 8192, SR, px, 1), NULL)); p.u[0][1] = 8191; USE_PS(ps_last); break;
        case 2: ps_srv(0, srv(texture1(DXGI_FORMAT_R8_UNORM, 8192, px), NULL)); p.u[0][0] = 8191; USE_PS(ps_last_1d); break;
        case 3: ps_srv(1, srv(texture3(DXGI_FORMAT_R8_UNORM, 2048, 1, 1, SR, px + 6144, 2048), NULL)); p.u[0][0] = 2047; USE_PS(ps_last_3d); break;
        case 4: ps_srv(1, srv(texture3(DXGI_FORMAT_R8_UNORM, 1, 1, 2048, SR, px + 6144, 1), NULL)); p.u[0][2] = 2047; USE_PS(ps_last_3d); break;
        default: {
            D3D10_RENDER_TARGET_VIEW_DESC rd = { .Format = DXGI_FORMAT_R8_UNORM, .ViewDimension = D3D10_RTV_DIMENSION_TEXTURE2DARRAY, .Texture2DArray = { 0, 511, 1 } };
            D3D10_SHADER_RESOURCE_VIEW_DESC sd = { .Format = DXGI_FORMAT_R8_UNORM, .ViewDimension = D3D10_SRV_DIMENSION_TEXTURE2DARRAY, .Texture2DArray = { 0, 1, 0, 512 } };
            const float c[4] = { 200 / 255.0f, 0, 0, 0 };
            t = texture(DXGI_FORMAT_R8_UNORM, 1, 1, RT | SR, .layers = 512);
            D(ClearRenderTargetView, rtv(t, &rd), c);
            ps_srv(0, srv(t, &sd));
            p.u[0][0] = 511;
            USE_PS(ps_last_layer);
        } }
        full();
        COLOR(name[k], *(UINT *)pull(o, 0, 4, 1), rgba(200, 0, 0, k == 6 ? 0 : 255), 0);
        ps_srv(0, NULL);
        ps_srv(1, NULL);
    }
    t = texture(DXGI_FORMAT_R8_UNORM, 8192, 1, RT);
    target(t, NULL);
    viewport(8188, 0, 4, 1);
    memcpy(p.f[0], one, 16);
    USE_PS(ps_const);
    full();
    b = pull(t, 0, 8192, 1);
    WANT("target 8192 wide, pixel 8187", b[8187], 0);
    WANT("target 8192 wide, pixel 8191", b[8191], 255);
    return good("8192 2D and 1D, 2048 3D, 512 layers");
}
static int c_queries(void)
{
    ID3D10Texture2D *t = texture(RGBA8, 32, 32, RT);
    ID3D10Query *occ = query(D3D10_QUERY_OCCLUSION), *ev = query(D3D10_QUERY_EVENT);
    ID3D10Query *dj = query(D3D10_QUERY_TIMESTAMP_DISJOINT), *t0 = query(D3D10_QUERY_TIMESTAMP), *t1 = query(D3D10_QUERY_TIMESTAMP);
    D3D10_QUERY_DATA_TIMESTAMP_DISJOINT j;
    UINT64 n = 0, a = 0, b = 0;
    BOOL done = FALSE;
    f4(0, 1, 1, 1, 1);
    USE_PS(ps_const);
    target(t, NULL);
    raster(.scissor = 1);
    scissor(3, 4, 13, 14);
    Begin(dj);
    End(t0);
    Begin(occ);
    full();
    End(occ);
    End(t1);
    End(dj);
    End(ev);
    answer(ev, &done, sizeof(done));
    WANT("event", done, TRUE);
    answer(occ, &n, sizeof(n));
    WANT("occlusion", n, 100);
    answer(dj, &j, sizeof(j));
    answer(t0, &a, sizeof(a));
    answer(t1, &b, sizeof(b));
    if (!j.Frequency || (!j.Disjoint && b < a)) return bad("timestamps %llu to %llu at %llu Hz", a, b, j.Frequency);
    return good("occlusion, timestamps, event");
}
static int c_statistics(void)
{
    ID3D10Texture2D *t = texture(RGBA8, 32, 32, RT);
    ID3D10Query *q = query(D3D10_QUERY_PIPELINE_STATISTICS);
    D3D10_QUERY_DATA_PIPELINE_STATISTICS s; /* 8 numbers; Direct3D 11 has 11 */
    USE_PS(ps_const);
    target(t, NULL);
    Begin(q);
    full();
    End(q);
    api_idle();
    /* D3D10Query::GetData() hands the size on to Direct3D 11, which wants its own */
    if (GetData(q, &s, sizeof(s), 0) == E_INVALIDARG && ID3D10Asynchronous_GetDataSize((ID3D10Asynchronous *)q) == 11 * 8)
        return bad("GetData wants the 88 bytes of Direct3D 11, not 64: known fault in DXVK 3.2.1");
    answer(q, &s, sizeof(s));
    WANT("IAVertices", s.IAVertices, 3);
    WANT("IAPrimitives", s.IAPrimitives, 1);
    if (s.VSInvocations < 1 || s.PSInvocations < 1024) return bad("%u vertex and %u pixel shader runs", (UINT)s.VSInvocations, (UINT)s.PSInvocations);
    return good("vertices, primitives, shader runs");
}
static int c_predication(void) /* a predicate that is false: the draw is left out for the value FALSE and made for TRUE */
{
    D3D10_QUERY_DESC pd = { D3D10_QUERY_OCCLUSION_PREDICATE, 0 }; /* without the flag for a hint: guaranteed */
    ID3D10Texture2D *t = texture(RGBA8, 32, 32, RT);
    ID3D10Predicate *pr;
    BOOL any = TRUE;
    const UINT *g;
    int n = 0;
    OK(D(CreatePredicate, &pd, &pr));
    own(pr);
    f4(0, 1, 1, 1, 1);
    USE_PS(ps_const);
    target(t, NULL);
    raster(.scissor = 1);
    scissor(0, 0, 0, 0);
    Begin(pr);
    full();
    End(pr);
    answer(pr, &any, sizeof(any));
    WANT("occlusion predicate", any, FALSE);
    scissor(0, 0, 32, 16);
    D(SetPredication, pr, TRUE);
    full();
    scissor(0, 16, 32, 32);
    D(SetPredication, pr, FALSE);
    full();
    D(SetPredication, NULL, FALSE);
    g = pull(t, 0, 128, 32);
    for (int i = 0; i < 1024; i++) n += g[i] == ~0u;
    if (n == 1024) return missing("SetPredication is ignored: a stub in DXVK, not the driver");
    for (int i = 0; i < 1024; i++) WANT("predicated draw", g[i], i < 512 ? ~0u : 0);
    return good("draw made and draw left out");
}
static int c_copies(void)
{
    static const BYTE block[2][8] = { { 0x1f, 0xf8, 0xe0, 0x07, 0x1b, 0xe4, 0x72, 0x8d }, { 0x34, 0x12, 0x78, 0x96, 0xe4, 0x1b, 0xff, 0x55 } };
    UINT px[64], sub[4] = { 1, 2, 3, 4 };
    ID3D10Texture2D *a, *b, *bc;
    D3D10_BOX part = { 1, 2, 0, 5, 6, 1 }, two = { 6, 6, 0, 8, 8, 1 }, right = { 4, 0, 0, 8, 4, 1 };
    D3D10_TEXTURE2D_DESC d = { 8, 8, 1, 1, RGBA8, { 1, 0 }, D3D10_USAGE_DYNAMIC, SR, D3D10_CPU_ACCESS_WRITE, 0 };
    D3D10_MAPPED_TEXTURE2D m;
    const UINT *g;
    const BYTE *h;
    for (UINT i = 0; i < 64; i++) px[i] = i * 0x01010101u;
    OK(D(CreateTexture2D, &d, NULL, &a)); /* written by the processor */
    own(a);
    OK(ID3D10Texture2D_Map(a, 0, D3D10_MAP_WRITE_DISCARD, 0, &m));
    for (int y = 0; y < 8; y++) memcpy((BYTE *)m.pData + y * (int)m.RowPitch, px + y * 8, 32);
    ID3D10Texture2D_Unmap(a, 0);
    b = texture(RGBA8, 8, 8, SR | RT, .layers = 2);
    D(ClearRenderTargetView, rtv(b, NULL), BLACK);
    GO(CopySubresourceRegion, (ID3D10Resource *)b, 1, 3, 1, 0, (ID3D10Resource *)a, 0, &part); /* 4 x 4 texels from (1, 2) to (3, 1) */
    D(UpdateSubresource, (ID3D10Resource *)b, 1, &two, sub, 8, 0);
    g = pull(b, 1, 32, 8);
    for (int i = 0; i < 64; i++) {
        int x = i % 8, y = i / 8;
        WANT("copied part", g[i], x >= 3 && x < 7 && y >= 1 && y < 5 ? px[(y + 1) * 8 + x - 2] : x > 5 && y > 5 ? sub[(y - 6) * 2 + x - 6] : 0);
    }
    bc = texture(DXGI_FORMAT_BC1_UNORM, 8, 4, SR); /* one block of a compressed texture */
    D(UpdateSubresource, (ID3D10Resource *)bc, 0, NULL, block, 16, 0);
    GO(CopySubresourceRegion, (ID3D10Resource *)bc, 0, 0, 0, 0, (ID3D10Resource *)texture_with(DXGI_FORMAT_BC1_UNORM, 8, 4, SR, block, 16), 0, &right);
    h = pull(bc, 0, 16, 1);
    for (int i = 0; i < 16; i++) WANT("compressed block", h[i], block[1][i % 8]);
    return good("map, copy of a part, update of a part, compressed block");
}
static int c_format_copy(void) /* 10_1: a texel of 128 bits becomes a compressed block and the other way round */
{
    UINT px[4][4];
    ID3D10Texture2D *a, *b, *c;
    const UINT *g;
    NEEDS_10_1;
    for (UINT i = 0; i < 16; i++) px[i / 4][i % 4] = (i + 1) * 2654435761u;
    a = texture_with(RGBA32UI, 2, 2, SR, px, 32);
    b = texture(DXGI_FORMAT_BC3_UNORM, 8, 8, SR);
    c = texture(RGBA32UI, 2, 2, SR);
    GO(CopySubresourceRegion, (ID3D10Resource *)b, 0, 0, 0, 0, (ID3D10Resource *)a, 0, NULL);
    g = pull(b, 0, 32, 2);
    for (int i = 0; i < 16; i++) WANT("texel to block", g[i], px[i / 4][i % 4]);
    GO(CopySubresourceRegion, (ID3D10Resource *)c, 0, 0, 0, 0, (ID3D10Resource *)b, 0, NULL);
    g = pull(c, 0, 32, 2);
    for (int i = 0; i < 16; i++) WANT("block to texel", g[i], px[i / 4][i % 4]);
    return good("RGBA32 uint to BC3 and back");
}
static int c_views(void) /* one typeless texture as three formats */
{
    static const float in[4] = { 0.2f, 0.4f, 0.6f, 0.8f };
    ID3D10Texture2D *a = texture(DXGI_FORMAT_R8G8B8A8_TYPELESS, 4, 4, RT | SR), *o = texture(RGBA32UI, 4, 4, RT);
    D3D10_RENDER_TARGET_VIEW_DESC d = { .Format = DXGI_FORMAT_R8G8B8A8_UNORM_SRGB, .ViewDimension = D3D10_RTV_DIMENSION_TEXTURE2D };
    ID3D10RenderTargetView *v = rtv(a, &d);
    const UINT *g;
    const float *l;
    D(ClearRenderTargetView, v, BLACK);
    D(OMSetRenderTargets, 1, &v, NULL);
    viewport(0, 0, 4, 4);
    f4(0, in[0], in[1], in[2], in[3]);
    USE_PS(ps_const);
    full();
    target(o, NULL);
    ps_srv(0, srv_as(a, RGBA8UI));
    USE_PS(ps_load_uint);
    full();
    ps_srv(0, NULL);
    g = pull(o, 0, 64, 4);
    for (int i = 0; i < 64; i++) ABOUT("as uint", g[i], 255 * (i % 4 < 3 ? srgb(in[i % 4]) : in[3]), 1.1);
    l = load_all(srv_as(a, DXGI_FORMAT_R8G8B8A8_UNORM_SRGB), 4, 4);
    for (int i = 0; i < 64; i++) ABOUT("as sRGB", l[i], in[i % 4], 0.006);
    l = load_all(srv_as(a, RGBA8), 4, 4);
    for (int i = 0; i < 64; i++) ABOUT("as unorm", l[i], i % 4 < 3 ? srgb(in[i % 4]) : in[3], 0.005);
    return good("sRGB, uint and unorm views");
}
static int c_level_10_0(void) /* the other way in: d3d10.dll, whose devices have level 10_0 */
{
    ID3D10Device *d;
    ID3D10Device1 *one, *mine = dev;
    ID3D10Buffer *old = p_buf;
    D3D10_BUFFER_DESC pd = { sizeof(p), D3D10_USAGE_DEFAULT, D3D10_BIND_CONSTANT_BUFFER, 0, 0 };
    D3D10_FEATURE_LEVEL1 l;
    HRESULT (WINAPI *create)(IDXGIAdapter *, D3D10_DRIVER_TYPE, HMODULE, UINT, UINT, ID3D10Device **) = NULL;
    HMODULE dll = LoadLibraryA("d3d10.dll");
    ID3D10Texture2D *t;
    UINT g[16];
    HRESULT hr;
    int first = pooled;
    if (!dll || !(create = (void *)GetProcAddress(dll, "D3D10CreateDevice"))) return bad("no d3d10.dll");
    if (FAILED(hr = create(NULL, D3D10_DRIVER_TYPE_HARDWARE, NULL, 0, D3D10_SDK_VERSION, &d))) return bad("D3D10CreateDevice: 0x%08lx", (unsigned long)hr);
    if (FAILED(ID3D10Device_QueryInterface(d, &IID_ID3D10Device1, (void **)&one))) { ID3D10Device_Release(d); return missing("no ID3D10Device1"); }
    dev = one;
    l = D(GetFeatureLevel);
    OK(D(CreateBuffer, &pd, NULL, &p_buf));
    D(IASetPrimitiveTopology, D3D10_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
    t = texture(RGBA8, 4, 4, RT);
    target(t, NULL);
    f4(0, 0.2f, 0.4f, 0.6f, 0.8f);
    USE_PS(ps_const);
    full();
    memcpy(g, pull(t, 0, 16, 4), sizeof(g));
    D(ClearState);
    ID3D10Buffer_Release(p_buf);
    while (pooled > first) IUnknown_Release(pool[--pooled]);
    p_buf = old;
    dev = mine;
    ID3D10Device1_Release(one);
    ID3D10Device_Release(d);
    WANT("level", l, D3D10_FEATURE_LEVEL_10_0);
    for (int i = 0; i < 16; i++) COLOR("color", g[i], rgba(51, 102, 153, 204), 0);
    return good("second device, draw and read back");
}

/* The first draw with a pixel shader that no pipeline had before: a driver may link such a pipeline from parts first. In later rounds
 * the pipeline is there already. All cases run, so the text names every wrong one. */
static int c_new_shader(void)
{
    static const float v[4] = { 0.25f, 0.5f, 0.75f, 0.125f };
    static const char *const name[6] = { "linear value", "flat value", "last of 3 values", "Load texture", "Load 4 samples", "Load buffer" };
    static const float want[6][4] = { { 4, 3, 2, 1 }, { 0.5f, 1, 1.5f, 2 }, { 6, 5, 8, 7 }, { 0.125f, 0.75f, 0.5f, 0.25f }, { 0.125f, 0.75f, 0.5f, 0.25f }, { 0.125f, 0.75f, 0.5f, 0.25f } };
    const D3D10_SHADER_RESOURCE_VIEW_DESC typed = { .Format = RGBA32F, .ViewDimension = D3D10_SRV_DIMENSION_BUFFER, .Buffer = { { 0 }, { 16 } } };
    float data[16][4];
    char list[200] = "";
    for (int i = 0; i < 16; i++) memcpy(data[i], v, sizeof(v));
    for (int i = 0; i < 6; i++) {
        ID3D10Texture2D *t = texture(RGBA32F, 4, 4, RT);
        ID3D10ShaderResourceView *in = NULL;
        const float *g;
        if (i == 3) in = srv(texture_with(RGBA32F, 4, 4, SR, data, 64), NULL);
        if (i == 4) { ID3D10Texture2D *m = texture(DXGI_FORMAT_R16G16B16A16_FLOAT, 4, 4, RT | SR, .samples = 4); D(ClearRenderTargetView, rtv(m, NULL), v); in = srv(m, NULL); }
        if (i == 5) in = srv(buffer(sizeof(data), SR, data), &typed);
        target(t, NULL);
        f4(0, 1, 2, 3, 4);
        f4(1, 5, 6, 7, 8);
        u4(0, 1, 2, 3, 4);
        send_p();
        ps_srv(0, in);
        USE_VS(vs_new);
        switch (i) {
        case 0: USE_PS(ps_new_linear); break;
        case 1: USE_PS(ps_new_flat); break;
        case 2: USE_PS(ps_new_last); break;
        case 3: USE_PS(ps_new_load); break;
        case 4: USE_PS(ps_new_ms); break;
        default: USE_PS(ps_new_typed);
        }
        GO(Draw, 3, 0);
        ps_srv(0, NULL);
        g = pull(t, 0, 64, 4);
        for (int k = 0; k < 64; k++) if (!(fabsf(g[k] - want[i][k % 4]) < 1e-3f)) {
            size_t at = strlen(list);
            snprintf(list + at, sizeof(list) - at, "%s%s (got %g, want %g)", at ? ", " : "", name[i], g[k], want[i][k % 4]);
            break;
        }
    }
    return *list ? bad("wrong: %s", list) : good("6 shaders: values from the vertex shader, Load from textures and buffers");
}
/* Write mask 0 beside a target that is written: the draw must not be left out. */
static int c_write_mask_0(void)
{
    static const float grey[4] = { 0.2f, 0.2f, 0.2f, 0.2f };
    const UINT *g;
    ID3D10Texture2D *t[2];
    ID3D10RenderTargetView *v[2];
    D3D10_BLEND_DESC d = { .RenderTargetWriteMask = { 0, 15 } };
    for (int i = 0; i < 2; i++) { t[i] = texture(RGBA8, 4, 4, RT); v[i] = target(t[i], NULL); D(ClearRenderTargetView, v[i], grey); }
    D(OMSetRenderTargets, 2, v, NULL);
    blend_state(&d, ~0u, NULL);
    USE_PS(ps_eight);
    full();
    unbind_targets();
    g = pull(t[0], 0, 16, 4);
    for (int i = 0; i < 16; i++) COLOR("target with mask 0", g[i], 0x33333333u, 0);
    g = pull(t[1], 0, 16, 4);
    for (int i = 0; i < 16; i++) COLOR("target beside it", g[i], rgba(2, 3, 199, 128), 0);
    return good("beside a written target");
}
static const feature FEATURES[] = { /* names: at most 20 characters */
    { "INTEGER OPERATIONS", c_integer }, { "FLOW AND MATH", c_flow }, { "CONSTANT BUFFERS", c_cbuffers }, { "SHADER SLOTS", c_slots },
    { "VERTEX INPUT", c_vertex_input }, { "INSTANCING", c_instancing }, { "GEOMETRY SHADER", c_geometry }, { "STREAM OUTPUT", c_stream_output },
    { "STREAM OUT BUFFERS", c_so_buffers }, { "STREAM OUT STRIDE 0", c_so_stride }, { "STREAM OUT LAYOUTS", c_so_layouts }, { "TEXTURE ARRAYS", c_texture_array }, { "CUBE TEXTURES", c_cube }, { "1D AND 3D TEXTURES", c_1d_3d },
    { "BC1 TO BC5", c_bc1_5 }, { "COLOR FORMATS", c_color_formats }, { "INTEGER FORMATS", c_integer_formats }, { "TYPELESS VIEWS", c_views },
    { "DEPTH STENCIL", c_depth_stencil }, { "SHADOW COMPARE", c_shadow_compare }, { "MULTISAMPLE", c_multisample }, { "ALPHA TO COVERAGE", c_alpha_coverage },
    { "BLENDING", c_blending }, { "8 TARGETS", c_eight_targets }, { "RASTERIZER", c_rasterizer }, { "SAMPLERS", c_samplers }, { "MIPMAPS", c_mipmaps },
    { "OFFSETS AND SIZES", c_offsets }, { "MAXIMUM SIZES", c_max_sizes }, { "QUERIES", c_queries }, { "PIPELINE STATISTICS", c_statistics }, { "PREDICATION", c_predication }, { "COPIES", c_copies },
    { "DEVICE LEVEL 10_0", c_level_10_0 }, { "CUBE ARRAYS 10_1", c_cube_array }, { "GATHER 10_1", c_gather }, { "SHADER LOD 10_1", c_lod },
    { "SAMPLE SHADING 10_1", c_sample_shading }, { "COVERAGE OUT 10_1", c_coverage_output }, { "DEPTH SAMPLES 10_1", c_depth_samples },
    { "BLEND PER RT 10_1", c_blend_each }, { "FORMAT COPY 10_1", c_format_copy },
    { "NEW PIXEL SHADER", c_new_shader }, { "WRITE MASK 0", c_write_mask_0 }, { "32 ATTRIBUTES 10_1", c_32_attributes },
    { "32 BUFFERS 10_1", c_32_buffers }, /* last: a driver that cannot do this may lose the device */
};

/* ================================================================ scene */
#define SPARKS 4096
#define SHADOW 1024
#define AROUND 256
#define BALL_VERTS (32 * 16 * 6)
static ID3D10RenderTargetView *back_rtv, *ms_rtv, *around_rtv;
static ID3D10DepthStencilView *ms_dsv, *shadow_dsv, *around_dsv;
static ID3D10Texture2D *back, *ms_tex, *hud_tex;
static ID3D10ShaderResourceView *tiles_srv, *shadow_srv, *around_srv, *hud_srv;
static ID3D10Buffer *knot_vb, *knot_ib, *box_vb, *box_ib, *sparks[2], *faces;
static ID3D10InputLayout *mesh_layout, *spark_layout;
static ID3D10VertexShader *s_mesh, *s_mesh_shadow, *s_box, *s_box_shadow, *s_floor, *s_ball, *s_spark, *s_hud;
static ID3D10GeometryShader *s_six, *s_move, *s_quad;
static ID3D10PixelShader *s_scene, *s_ballp, *s_color, *s_hudp;
static ID3D10SamplerState *smp[2];
static ID3D10DepthStencilState *depth_ro;
static ID3D10BlendState *additive, *over;
static ID3D10RasterizerState *two_sided;
static struct { ID3D10Query *dj, *t0, *t1; int used; } timer[4];
static unsigned moved; /* how often the sparks were moved */

static void scene_init(void)
{
    static vertex v[KNOT_VERTS];
    static WORD ix[KNOT_INDICES];
    static UINT px[256 * 256];
    static struct { float p[3], age, v[3]; UINT seed; } spark[SPARKS];
    static const D3D10_INPUT_ELEMENT_DESC e[3] = { { "POSITION", 0, DXGI_FORMAT_R32G32B32_FLOAT, 0, 0, D3D10_INPUT_PER_VERTEX_DATA, 0 },
        { "NORMAL", 0, DXGI_FORMAT_R32G32B32_FLOAT, 0, 12, D3D10_INPUT_PER_VERTEX_DATA, 0 }, { "TEXCOORD", 0, DXGI_FORMAT_R32G32_FLOAT, 0, 24, D3D10_INPUT_PER_VERTEX_DATA, 0 } };
    static const D3D10_INPUT_ELEMENT_DESC se[4] = { { "POSITION", 0, DXGI_FORMAT_R32G32B32_FLOAT, 0, 0, D3D10_INPUT_PER_VERTEX_DATA, 0 },
        { "AGE", 0, DXGI_FORMAT_R32_FLOAT, 0, 12, D3D10_INPUT_PER_VERTEX_DATA, 0 }, { "VELOCITY", 0, DXGI_FORMAT_R32G32B32_FLOAT, 0, 16, D3D10_INPUT_PER_VERTEX_DATA, 0 },
        { "SEED", 0, R32UI, 0, 28, D3D10_INPUT_PER_VERTEX_DATA, 0 } };
    static const D3D10_SO_DECLARATION_ENTRY so[4] = { { "POSITION", 0, 0, 3, 0 }, { "AGE", 0, 0, 1, 0 }, { "VELOCITY", 0, 0, 3, 0 }, { "SEED", 0, 0, 1, 0 } };
    D3D10_BLEND_DESC b = { FALSE, { TRUE }, D3D10_BLEND_ONE, D3D10_BLEND_ONE, D3D10_BLEND_OP_ADD, D3D10_BLEND_ONE, D3D10_BLEND_ONE, D3D10_BLEND_OP_ADD, { 15 } };
    D3D10_DEPTH_STENCIL_DESC ds = { TRUE, D3D10_DEPTH_WRITE_MASK_ZERO, D3D10_COMPARISON_LESS, FALSE, 0, 0, { 0 }, { 0 } };
    D3D10_DEPTH_STENCIL_VIEW_DESC zd = { .Format = DXGI_FORMAT_D32_FLOAT, .ViewDimension = D3D10_DSV_DIMENSION_TEXTURE2D };
    D3D10_RENDER_TARGET_VIEW_DESC six = { .Format = RGBA8, .ViewDimension = D3D10_RTV_DIMENSION_TEXTURE2DARRAY, .Texture2DArray = { 0, 0, 6 } };
    D3D10_DEPTH_STENCIL_VIEW_DESC six_z = { .Format = DXGI_FORMAT_D32_FLOAT, .ViewDimension = D3D10_DSV_DIMENSION_TEXTURE2DARRAY, .Texture2DArray = { 0, 0, 6 } };
    D3D10_SHADER_RESOURCE_VIEW_DESC cd = { .Format = RGBA8, .ViewDimension = D3D10_SRV_DIMENSION_TEXTURECUBE, .TextureCube = { 0, (UINT)-1 } };
    D3D10_RASTERIZER_DESC rd = { D3D10_FILL_SOLID, D3D10_CULL_NONE, .DepthClipEnable = TRUE, .MultisampleEnable = TRUE };
    vertex bv[24];
    WORD bx[36];
    ID3D10Texture2D *t;
    knot(v, ix);
    knot_vb = buffer(sizeof(v), D3D10_BIND_VERTEX_BUFFER, v);
    knot_ib = buffer(sizeof(ix), D3D10_BIND_INDEX_BUFFER, ix);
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
    box_vb = buffer(sizeof(bv), D3D10_BIND_VERTEX_BUFFER, bv);
    box_ib = buffer(sizeof(bx), D3D10_BIND_INDEX_BUFFER, bx);
    mesh_layout = mk_layout(e, 3, SH(vs_mesh));
    spark_layout = mk_layout(se, 4, SH(vs_spark));
    t = texture(RGBA8, 256, 256, SR | RT, .layers = 4, .mips = 9, .misc = D3D10_RESOURCE_MISC_GENERATE_MIPS);
    for (UINT l = 0; l < 4; l++) { /* layer 0: tiles; 1 to 3: a frame around rings, squares or stripes */
        for (int i = 0; i < 65536; i++) {
            int x = i % 256, y = i / 256, a = abs(x - 128), c = abs(y - 128), k = l == 1 ? (int)sqrtf((float)(a * a + c * c)) : l == 2 ? (a > c ? a : c) : x + y;
            UINT w = a > 116 || c > 116 ? 60 : k / 20 & 1 ? 215 : 130;
            px[i] = l ? w * 0x010101u | 0xff000000 : tile_texel(x, y, 256);
            if (!l) px[i] = (px[i] & 0xff00ff00) | (px[i] >> 16 & 255) | (px[i] & 255) << 16;
        }
        D(UpdateSubresource, (ID3D10Resource *)t, l * 9, NULL, px, 1024, 0);
    }
    tiles_srv = srv(t, NULL);
    D(GenerateMips, tiles_srv);
    t = texture(DXGI_FORMAT_R32_TYPELESS, SHADOW, SHADOW, DS | SR);
    shadow_dsv = dsv(t, &zd);
    shadow_srv = srv_as(t, DXGI_FORMAT_R32_FLOAT);
    t = texture(RGBA8, AROUND, AROUND, RT | SR, .layers = 6, .mips = 9, .misc = D3D10_RESOURCE_MISC_TEXTURECUBE | D3D10_RESOURCE_MISC_GENERATE_MIPS);
    around_rtv = rtv(t, &six);
    around_srv = srv(t, &cd);
    around_dsv = dsv(texture(DXGI_FORMAT_D32_FLOAT, AROUND, AROUND, DS, .layers = 6), &six_z);
    faces = buffer(6 * sizeof(mat), D3D10_BIND_CONSTANT_BUFFER, NULL);
    for (UINT i = 0; i < SPARKS; i++) { spark[i].age = 4.0f * (float)i / SPARKS; spark[i].seed = i * 2654435761u; spark[i].p[1] = -5; }
    for (int i = 0; i < 2; i++) sparks[i] = buffer(sizeof(spark), SO_BIND, spark);
    ms_tex = texture(RGBA8, W, H, RT, .samples = 4);
    ms_rtv = rtv(ms_tex, NULL);
    ms_dsv = dsv(texture(DXGI_FORMAT_D32_FLOAT, W, H, DS, .samples = 4), NULL);
    hud_tex = texture(DXGI_FORMAT_B8G8R8A8_UNORM, W, H, SR);
    hud_srv = srv(hud_tex, NULL);
    s_mesh = mk_vs(SH(vs_mesh)); s_mesh_shadow = mk_vs(SH(vs_mesh_shadow)); s_box = mk_vs(SH(vs_box)); s_box_shadow = mk_vs(SH(vs_box_shadow));
    s_floor = mk_vs(SH(vs_floor)); s_ball = mk_vs(SH(vs_ball)); s_spark = mk_vs(SH(vs_spark)); s_hud = mk_vs(SH(vs_hud));
    s_scene = mk_ps(SH(ps_scene)); s_ballp = mk_ps(SH(ps_ball)); s_color = mk_ps(SH(ps_color)); s_hudp = mk_ps(SH(ps_load));
    s_six = mk_gs(SH(gs_six)); s_quad = mk_gs(SH(gs_spark)); s_move = so_shader(SH(gs_move), so, 4, 32);
    smp[0] = mk_sampler(D3D10_FILTER_ANISOTROPIC, D3D10_TEXTURE_ADDRESS_WRAP, D3D10_COMPARISON_NEVER, NULL);
    smp[1] = mk_sampler(D3D10_FILTER_COMPARISON_MIN_MAG_LINEAR_MIP_POINT, CLAMP, D3D10_COMPARISON_LESS_EQUAL, NULL);
    OK(D(CreateBlendState, &b, &additive));
    b.SrcBlend = D3D10_BLEND_SRC_ALPHA;
    b.DestBlend = D3D10_BLEND_INV_SRC_ALPHA;
    OK(D(CreateBlendState, &b, &over));
    OK(D(CreateDepthStencilState, &ds, &depth_ro));
    OK(D(CreateRasterizerState, &rd, &two_sided));
    for (int i = 0; i < 4; i++) { timer[i].dj = query(D3D10_QUERY_TIMESTAMP_DISJOINT); timer[i].t0 = query(D3D10_QUERY_TIMESTAMP); timer[i].t1 = query(D3D10_QUERY_TIMESTAMP); }
}
static void draw_things(ID3D10VertexShader *mesh, ID3D10VertexShader *box_) /* the knot and the boxes */
{
    D(IASetInputLayout, mesh_layout);
    set_vb(0, knot_vb, sizeof(vertex), 0);
    D(IASetIndexBuffer, knot_ib, DXGI_FORMAT_R16_UINT, 0);
    D(VSSetShader, mesh);
    D(DrawIndexed, KNOT_INDICES, 0, 0);
    set_vb(0, box_vb, sizeof(vertex), 0);
    D(IASetIndexBuffer, box_ib, DXGI_FORMAT_R16_UINT, 0);
    D(VSSetShader, box_);
    D(DrawIndexedInstanced, 36, 24, 0, 0, 0);
}
static void draw_floor(void)
{
    D(IASetInputLayout, NULL);
    D(IASetPrimitiveTopology, D3D10_PRIMITIVE_TOPOLOGY_TRIANGLESTRIP);
    D(VSSetShader, s_floor);
    D(Draw, 4, 0);
    D(IASetPrimitiveTopology, D3D10_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
}
static void read_timer(int i) /* the frame that used this slot 4 frames ago; without waiting */
{
    D3D10_QUERY_DATA_TIMESTAMP_DISJOINT j;
    UINT64 a, b;
    if (!timer[i].used || GetData(timer[i].dj, &j, sizeof(j), 0) != S_OK || j.Disjoint || !j.Frequency) return;
    if (GetData(timer[i].t0, &a, 8, 0) != S_OK || GetData(timer[i].t1, &b, 8, 0) != S_OK || b < a) return;
    gpu_ms = (double)(b - a) * 1000 / (double)j.Frequency;
    gpu_sum += gpu_ms;
    gpu_n++;
}
static void send_faces(v3 at) /* the six views of a cube map in the order of its layers */
{
    static const v3 to[6] = { { 1, 0, 0 }, { -1, 0, 0 }, { 0, 1, 0 }, { 0, -1, 0 }, { 0, 0, 1 }, { 0, 0, -1 } };
    static const v3 up[6] = { { 0, 1, 0 }, { 0, 1, 0 }, { 0, 0, -1 }, { 0, 0, 1 }, { 0, 1, 0 }, { 0, 1, 0 } };
    mat m[6];
    for (int i = 0; i < 6; i++) {
        v3 f = to[i], u = up[i], r = cross(u, f);
        m[i] = mmul(perspective(1.5707963f, 1, 0.1f, 60), (mat){ { { r.x, r.y, r.z, -dot(r, at) }, { u.x, u.y, u.z, -dot(u, at) }, { f.x, f.y, f.z, -dot(f, at) }, { 0, 0, 0, 1 } } });
    }
    D(UpdateSubresource, (ID3D10Resource *)faces, 0, NULL, m, 0, 0);
    D(GSSetConstantBuffers, 1, 1, &faces);
}
static void api_scene(float t)
{
    static const float sky[4] = { 0.05f, 0.08f, 0.14f, 1 };
    static const UINT zero;
    static float last;
    v3 cam = V(6.6f * sinf(t * 0.2f), 3.1f + 0.7f * sinf(t * 0.31f), -6.6f * cosf(t * 0.2f)), sun = norm(V(0.5f, 0.9f, -0.35f));
    v3 at = V(2.1f * cosf(t * 0.5f), 1.0f + 0.15f * sinf(t), 2.1f * sinf(t * 0.5f));
    mat k = place(V(0, 2.3f, 0), t * 0.6f, t * 0.37f, 0.8f);
    ID3D10ShaderResourceView *none[3] = { NULL, NULL, NULL }, *sr[3] = { tiles_srv, shadow_srv, NULL };
    ID3D10Buffer *no_buffer = NULL;
    int i = (int)(frames & 3);

    read_timer(i);
    timer[i].used = 1;
    Begin(timer[i].dj);
    End(timer[i].t0);
    p.vp = mmul(perspective(0.95f, (float)W / H, 0.1f, 60), look_at(cam, V(0, 1.2f, 0)));
    p.light = mmul(ortho(10, 0.5f, 20), look_at(V(sun.x * 10, sun.y * 10, sun.z * 10), V(0, 0, 0)));
    p.world = k;
    f4(0, at.x, at.y, at.z, t); /* first the view of the ball */
    f4(1, sun.x, sun.y, sun.z, t > last && t - last < 0.05f ? t - last : 0.016f);
    f4(2, 1.25f, 0.8f, 0.45f, 1);
    last = t;
    send_p();
    D(RSSetState, two_sided);

    /* sparks: the buffer of the last frame goes in, the other one comes out */
    D(IASetInputLayout, spark_layout);
    D(IASetPrimitiveTopology, D3D10_PRIMITIVE_TOPOLOGY_POINTLIST);
    set_vb(0, sparks[moved & 1], 32, 0);
    D(SOSetTargets, 1, &sparks[~moved & 1], &zero);
    D(VSSetShader, s_spark);
    D(GSSetShader, s_move);
    if (moved++) D(DrawAuto);
    else D(Draw, SPARKS, 0);
    D(SOSetTargets, 1, &no_buffer, &zero);
    D(GSSetShader, NULL);
    D(IASetPrimitiveTopology, D3D10_PRIMITIVE_TOPOLOGY_TRIANGLELIST);

    D(ClearDepthStencilView, shadow_dsv, D3D10_CLEAR_DEPTH, 1, 0);
    D(OMSetRenderTargets, 0, NULL, shadow_dsv);
    viewport(0, 0, SHADOW, SHADOW);
    draw_things(s_mesh_shadow, s_box_shadow);

    D(ClearRenderTargetView, around_rtv, sky);
    D(ClearDepthStencilView, around_dsv, D3D10_CLEAR_DEPTH, 1, 0);
    D(OMSetRenderTargets, 1, &around_rtv, around_dsv);
    viewport(0, 0, AROUND, AROUND);
    send_faces(at);
    D(PSSetShaderResources, 0, 3, sr);
    D(PSSetSamplers, 0, 2, smp);
    D(PSSetShader, s_scene);
    D(GSSetShader, s_six);
    draw_things(s_mesh, s_box);
    draw_floor();
    D(GSSetShader, NULL);

    D(ClearRenderTargetView, ms_rtv, sky);
    D(ClearDepthStencilView, ms_dsv, D3D10_CLEAR_DEPTH, 1, 0);
    D(OMSetRenderTargets, 1, &ms_rtv, ms_dsv);
    D(GenerateMips, around_srv);
    viewport(0, 0, W, H);
    f4(0, cam.x, cam.y, cam.z, t);
    send_p();
    draw_things(s_mesh, s_box);
    draw_floor();
    p.world = place(at, 0, 0, 0.75f);
    send_p();
    ps_srv(2, around_srv);
    D(VSSetShader, s_ball);
    D(PSSetShader, s_ballp);
    D(Draw, BALL_VERTS, 0);

    D(OMSetBlendState, additive, NULL, ~0u);
    D(OMSetDepthStencilState, depth_ro, 0);
    D(IASetInputLayout, spark_layout);
    D(IASetPrimitiveTopology, D3D10_PRIMITIVE_TOPOLOGY_POINTLIST);
    set_vb(0, sparks[moved & 1], 32, 0);
    D(VSSetShader, s_spark);
    D(GSSetShader, s_quad);
    D(PSSetShader, s_color);
    D(DrawAuto);
    D(GSSetShader, NULL);
    D(IASetInputLayout, NULL);
    set_vb(0, NULL, 0, 0);
    D(IASetPrimitiveTopology, D3D10_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
    D(PSSetShaderResources, 0, 3, none);
    D(OMSetDepthStencilState, NULL, 0);
    D(OMSetRenderTargets, 0, NULL, NULL);
    D(ResolveSubresource, (ID3D10Resource *)back, 0, (ID3D10Resource *)ms_tex, 0, RGBA8);
    End(timer[i].t1);
    End(timer[i].dj);
}
static void api_hud(const UINT *px)
{
    if (px) D(UpdateSubresource, (ID3D10Resource *)hud_tex, 0, NULL, px, W * 4, 0);
    f4(0, (float)HUD_LEFT / W, (float)HUD_RIGHT / W, 0, 0);
    send_p();
    D(OMSetRenderTargets, 1, &back_rtv, NULL);
    D(OMSetBlendState, over, NULL, ~0u);
    viewport(0, 0, W, H);
    D(VSSetShader, s_hud);
    D(PSSetShader, s_hudp);
    ps_srv(0, hud_srv);
    D(Draw, 12, 0);
}
static HRESULT api_present(void) { return IDXGISwapChain1_Present(chain, 0, 0); }
static const UINT *api_grab(void)
{
    UINT *g = pull(back, 0, W * 4, H);
    for (int i = 0; i < W * H; i++) g[i] = (g[i] & 0xff00ff00) | (g[i] >> 16 & 255) | (g[i] & 255) << 16;
    return g;
}
static void api_before_check(void)
{
    D(ClearState);
    D(IASetPrimitiveTopology, D3D10_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
    while (pooled) IUnknown_Release(pool[--pooled]);
    memset(&p, 0, sizeof(p));
}
static void api_idle(void)
{
    BOOL done;
    ID3D10Query *q = query(D3D10_QUERY_EVENT);
    End(q);
    answer(q, &done, sizeof(done));
}
static void api_init(HWND w)
{
    DXGI_SWAP_CHAIN_DESC1 sd = { .Width = W, .Height = H, .Format = RGBA8, .SampleDesc = { 1, 0 }, .BufferCount = 2,
                                 .BufferUsage = DXGI_USAGE_RENDER_TARGET_OUTPUT, .SwapEffect = DXGI_SWAP_EFFECT_DISCARD };
    D3D10_BUFFER_DESC pd = { sizeof(p), D3D10_USAGE_DEFAULT, D3D10_BIND_CONSTANT_BUFFER, 0, 0 };
    HRESULT (WINAPI *create)(IDXGIAdapter *, D3D10_DRIVER_TYPE, HMODULE, UINT, D3D10_FEATURE_LEVEL1, UINT, ID3D10Device1 **) = NULL;
    HMODULE dll = LoadLibraryA("d3d10_1.dll"); /* llvm-mingw has no library for it */
    HRESULT hr;
    IDXGIDevice *xd;
    IDXGIAdapter *ad;
    IDXGIFactory2 *fac;
    DXGI_ADAPTER_DESC desc;
    LARGE_INTEGER ver;
    api_features = FEATURES;
    api_count = N(FEATURES);
    keep = 1;
    if (!dll || !(create = (void *)GetProcAddress(dll, "D3D10CreateDevice1"))) die("D3D10CreateDevice1 in d3d10_1.dll", HRESULT_FROM_WIN32(GetLastError()));
    hr = create(NULL, D3D10_DRIVER_TYPE_HARDWARE, NULL, 0, D3D10_FEATURE_LEVEL_10_1, D3D10_1_SDK_VERSION, &dev);
    if (FAILED(hr)) OK(create(NULL, D3D10_DRIVER_TYPE_HARDWARE, NULL, 0, D3D10_FEATURE_LEVEL_10_0, D3D10_1_SDK_VERSION, &dev));
    fl = D(GetFeatureLevel);
    snprintf(level, sizeof(level), "%s", fl == D3D10_FEATURE_LEVEL_10_1 ? "10_1" : "10_0");
    OK(D(QueryInterface, &IID_IDXGIDevice, (void **)&xd));
    OK(IDXGIDevice_GetAdapter(xd, &ad));
    OK(IDXGIAdapter_GetDesc(ad, &desc));
    WideCharToMultiByte(CP_UTF8, 0, desc.Description, -1, gpu_name, sizeof(gpu_name), NULL, NULL);
    if (SUCCEEDED(IDXGIAdapter_CheckInterfaceSupport(ad, &IID_IDXGIDevice, &ver)))
        snprintf(gpu_driver, sizeof(gpu_driver), "%u.%u.%u.%u", HIWORD(ver.HighPart), LOWORD(ver.HighPart), HIWORD(ver.LowPart), LOWORD(ver.LowPart));
    OK(IDXGIAdapter_GetParent(ad, &IID_IDXGIFactory2, (void **)&fac));
    OK(IDXGIFactory2_CreateSwapChainForHwnd(fac, (IUnknown *)dev, w, &sd, NULL, NULL, &chain));
    OK(IDXGISwapChain1_GetBuffer(chain, 0, &IID_ID3D10Texture2D, (void **)&back));
    back_rtv = rtv(back, NULL);
    OK(D(CreateBuffer, &pd, NULL, &p_buf));
    step("scene objects");
    scene_init();
    keep = 0;
}
