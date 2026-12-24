/* PanPlay 3D test of Direct3D 11, feature levels 11_0 and 11_1. No asset files. PanVK project code, MIT.
 * The scene: a knot and a tessellated ball above a floor, with a shadow map, 4x multisampling and 4096 particles that a
 * compute shader moves and an indirect draw shows. The panel lists the checks below; each one reads its result back.
 * README.md has the command line, the log lines and the list of what the feature levels require. */
#define COBJMACROS
#define WIDL_C_INLINE_WRAPPERS
#include <initguid.h>
#include <d3d11_1.h>
#include <dxgi1_2.h>
#define API "d3d11"
#include "scene.h"
#include "d3d11scene_shaders.h"

#define RGBA8 DXGI_FORMAT_R8G8B8A8_UNORM
#define RGBA8UI DXGI_FORMAT_R8G8B8A8_UINT
#define RGBA16F DXGI_FORMAT_R16G16B16A16_FLOAT
#define RGBA32F DXGI_FORMAT_R32G32B32A32_FLOAT
#define RGBA32UI DXGI_FORMAT_R32G32B32A32_UINT
#define R32UI DXGI_FORMAT_R32_UINT
#define RT D3D11_BIND_RENDER_TARGET
#define SR D3D11_BIND_SHADER_RESOURCE
#define UA D3D11_BIND_UNORDERED_ACCESS
#define DS D3D11_BIND_DEPTH_STENCIL
#define D(f, ...) ID3D11Device1_##f(dev, ##__VA_ARGS__)
#define C(f, ...) ID3D11DeviceContext1_##f(ctx, ##__VA_ARGS__)
#define GO(f, ...) do { if (!no_draw) C(f, ##__VA_ARGS__); } while (0) /* draws and dispatches */
#define SH(n) n##_dxbc, sizeof(n##_dxbc)

static ID3D11Device1 *dev;
static ID3D11DeviceContext1 *ctx;
static IDXGISwapChain1 *chain;
static D3D_FEATURE_LEVEL fl;
static D3D11_FEATURE_DATA_D3D11_OPTIONS opt;
static struct { float f[4][4]; UINT u[4][4]; mat vp, light, world; } p; /* cbuffer P */
static ID3D11Buffer *p_buf;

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
static ID3D11Buffer *buffer(UINT size, UINT bind, const void *data, UINT misc, UINT stride)
{
    D3D11_BUFFER_DESC d = { size, D3D11_USAGE_DEFAULT, bind, 0, misc, stride };
    D3D11_SUBRESOURCE_DATA s = { data, 0, 0 };
    ID3D11Buffer *b;
    static const BYTE zero[1 << 18];
    if (!data) s.pSysMem = zero;
    if (!data && size > sizeof(zero)) die("buffer without data", E_INVALIDARG);
    OK(D(CreateBuffer, &d, &s, &b));
    return own(b);
}
typedef struct { UINT layers, mips, samples, misc; const D3D11_SUBRESOURCE_DATA *data; } texopt;
static ID3D11Texture2D *texture_(DXGI_FORMAT f, UINT w, UINT h, UINT bind, texopt o)
{
    D3D11_TEXTURE2D_DESC d = { w, h, o.mips ? o.mips : 1, o.layers ? o.layers : 1, f, { o.samples ? o.samples : 1, 0 }, D3D11_USAGE_DEFAULT,
                               bind, 0, o.misc };
    ID3D11Texture2D *t;
    OK(D(CreateTexture2D, &d, o.data, &t));
    return own(t);
}
#define texture(f, w, h, bind, ...) texture_(f, w, h, bind, (texopt){ __VA_ARGS__ })
static ID3D11Texture2D *texture_with(DXGI_FORMAT f, UINT w, UINT h, UINT bind, const void *px, UINT pitch)
{
    D3D11_SUBRESOURCE_DATA s = { px, pitch, 0 };
    return texture(f, w, h, bind, .data = &s);
}
#define VIEW(fn, type, desc) static type *fn(void *r, const desc *d) \
    { type *v; OK(D(Create##type##_, (ID3D11Resource *)r, d, &v)); return own(v); }
#define ID3D11Device1_CreateID3D11RenderTargetView_ ID3D11Device1_CreateRenderTargetView
#define ID3D11Device1_CreateID3D11ShaderResourceView_ ID3D11Device1_CreateShaderResourceView
#define ID3D11Device1_CreateID3D11DepthStencilView_ ID3D11Device1_CreateDepthStencilView
#define ID3D11Device1_CreateID3D11UnorderedAccessView_ ID3D11Device1_CreateUnorderedAccessView
VIEW(rtv, ID3D11RenderTargetView, D3D11_RENDER_TARGET_VIEW_DESC)
VIEW(srv, ID3D11ShaderResourceView, D3D11_SHADER_RESOURCE_VIEW_DESC)
VIEW(dsv, ID3D11DepthStencilView, D3D11_DEPTH_STENCIL_VIEW_DESC)
VIEW(uav, ID3D11UnorderedAccessView, D3D11_UNORDERED_ACCESS_VIEW_DESC)
static ID3D11UnorderedAccessView *uav_buf(ID3D11Buffer *b, DXGI_FORMAT f, UINT n, UINT flags)
{
    D3D11_UNORDERED_ACCESS_VIEW_DESC d = { .Format = f, .ViewDimension = D3D11_UAV_DIMENSION_BUFFER, .Buffer = { 0, n, flags } };
    return uav(b, &d);
}
static ID3D11ShaderResourceView *srv_as(void *t, DXGI_FORMAT f)
{
    D3D11_SHADER_RESOURCE_VIEW_DESC d = { .Format = f, .ViewDimension = D3D11_SRV_DIMENSION_TEXTURE2D, .Texture2D = { 0, (UINT)-1 } };
    return srv(t, &d);
}
static ID3D11VertexShader *mk_vs(const void *b, SIZE_T n) { ID3D11VertexShader *s; OK(D(CreateVertexShader, b, n, NULL, &s)); return own(s); }
static ID3D11PixelShader *mk_ps(const void *b, SIZE_T n) { ID3D11PixelShader *s; OK(D(CreatePixelShader, b, n, NULL, &s)); return own(s); }
static ID3D11GeometryShader *mk_gs(const void *b, SIZE_T n) { ID3D11GeometryShader *s; OK(D(CreateGeometryShader, b, n, NULL, &s)); return own(s); }
static ID3D11HullShader *mk_hs(const void *b, SIZE_T n) { ID3D11HullShader *s; OK(D(CreateHullShader, b, n, NULL, &s)); return own(s); }
static ID3D11DomainShader *mk_ds(const void *b, SIZE_T n) { ID3D11DomainShader *s; OK(D(CreateDomainShader, b, n, NULL, &s)); return own(s); }
static ID3D11ComputeShader *mk_cs(const void *b, SIZE_T n) { ID3D11ComputeShader *s; OK(D(CreateComputeShader, b, n, NULL, &s)); return own(s); }
#define USE_VS(n) C(VSSetShader, mk_vs(SH(n)), NULL, 0)
#define USE_PS(n) C(PSSetShader, mk_ps(SH(n)), NULL, 0)
#define USE_GS(n) C(GSSetShader, mk_gs(SH(n)), NULL, 0)
#define USE_HS(n) C(HSSetShader, mk_hs(SH(n)), NULL, 0)
#define USE_DS(n) C(DSSetShader, mk_ds(SH(n)), NULL, 0)
#define USE_CS(n) C(CSSetShader, mk_cs(SH(n)), NULL, 0)
static ID3D11InputLayout *mk_layout(const D3D11_INPUT_ELEMENT_DESC *e, UINT n, const void *b, SIZE_T size)
{
    ID3D11InputLayout *l;
    OK(D(CreateInputLayout, e, n, b, size, &l));
    return own(l);
}
static ID3D11SamplerState *mk_sampler(D3D11_FILTER f, D3D11_TEXTURE_ADDRESS_MODE a, D3D11_COMPARISON_FUNC c, const float *border)
{
    D3D11_SAMPLER_DESC d = { f, a, a, a, 0, 16, c, { 0 }, 0, D3D11_FLOAT32_MAX };
    ID3D11SamplerState *s;
    if (border) memcpy(d.BorderColor, border, 16);
    OK(D(CreateSamplerState, &d, &s));
    return own(s);
}
#define POINT_ D3D11_FILTER_MIN_MAG_MIP_POINT
#define LINEAR D3D11_FILTER_MIN_MAG_MIP_LINEAR
#define CLAMP D3D11_TEXTURE_ADDRESS_CLAMP
static void use_sampler(UINT slot, D3D11_FILTER f, D3D11_TEXTURE_ADDRESS_MODE a, D3D11_COMPARISON_FUNC c)
{
    ID3D11SamplerState *s = mk_sampler(f, a, c, NULL);
    C(PSSetSamplers, slot, 1, &s);
}
typedef struct { D3D11_FILL_MODE fill; D3D11_CULL_MODE cull; int ccw, bias, no_clip, scissor, forced; } rasteropt;
static HRESULT raster_(rasteropt o)
{
    D3D11_RASTERIZER_DESC1 d = { o.fill ? o.fill : D3D11_FILL_SOLID, o.cull ? o.cull : D3D11_CULL_NONE, o.ccw, o.bias, 0, 0, !o.no_clip,
                                 o.scissor, FALSE, FALSE, (UINT)o.forced };
    ID3D11RasterizerState1 *s;
    HRESULT hr = D(CreateRasterizerState1, &d, &s);
    if (SUCCEEDED(hr)) C(RSSetState, (ID3D11RasterizerState *)own(s));
    return hr;
}
#define raster(...) raster_((rasteropt){ __VA_ARGS__ })
static void blend_state(const D3D11_BLEND_DESC *d, UINT mask, const float *factor)
{
    ID3D11BlendState *b;
    OK(D(CreateBlendState, d, &b));
    C(OMSetBlendState, own(b), factor, mask);
}
static void blend_add(D3D11_BLEND src, D3D11_BLEND dst)
{
    D3D11_BLEND_DESC d = { .RenderTarget = { { TRUE, src, dst, D3D11_BLEND_OP_ADD, src, dst, D3D11_BLEND_OP_ADD, 15 } } };
    blend_state(&d, ~0u, NULL);
}
static void depth_state(D3D11_COMPARISON_FUNC f, int write)
{
    D3D11_DEPTH_STENCIL_DESC d = { TRUE, write ? D3D11_DEPTH_WRITE_MASK_ALL : D3D11_DEPTH_WRITE_MASK_ZERO, f, FALSE, 0, 0, { 0 }, { 0 } };
    ID3D11DepthStencilState *s;
    OK(D(CreateDepthStencilState, &d, &s));
    C(OMSetDepthStencilState, own(s), 0);
}

/* ---- commands ---- */
static void send_p(void)
{
    C(UpdateSubresource, (ID3D11Resource *)p_buf, 0, NULL, &p, 0, 0);
    C(VSSetConstantBuffers, 0, 1, &p_buf);
    C(HSSetConstantBuffers, 0, 1, &p_buf);
    C(DSSetConstantBuffers, 0, 1, &p_buf);
    C(GSSetConstantBuffers, 0, 1, &p_buf);
    C(PSSetConstantBuffers, 0, 1, &p_buf);
    C(CSSetConstantBuffers, 0, 1, &p_buf);
}
static void f4(int i, float a, float b, float c, float d) { const float v[4] = { a, b, c, d }; memcpy(p.f[i], v, sizeof(v)); }
static void u4(int i, UINT a, UINT b, UINT c, UINT d) { const UINT v[4] = { a, b, c, d }; memcpy(p.u[i], v, sizeof(v)); }
static void viewport(float x, float y, float w, float h)
{
    D3D11_VIEWPORT v = { x, y, w, h, 0, 1 };
    C(RSSetViewports, 1, &v);
}
static void scissor(int x0, int y0, int x1, int y1) { D3D11_RECT r = { x0, y0, x1, y1 }; C(RSSetScissorRects, 1, &r); }
static const float BLACK[4];
static ID3D11RenderTargetView *target(ID3D11Texture2D *t, ID3D11DepthStencilView *z) /* clears t and draws into all of it */
{
    D3D11_TEXTURE2D_DESC d;
    ID3D11RenderTargetView *v = rtv(t, NULL);
    ID3D11Texture2D_GetDesc(t, &d);
    C(ClearRenderTargetView, v, BLACK);
    C(OMSetRenderTargets, 1, &v, z);
    viewport(0, 0, (float)d.Width, (float)d.Height);
    return v;
}
static void full(void) { send_p(); USE_VS(vs_full); GO(Draw, 3, 0); }
static void ps_srv(UINT slot, ID3D11ShaderResourceView *v) { C(PSSetShaderResources, slot, 1, &v); }
static void cs_srv(UINT slot, ID3D11ShaderResourceView *v) { C(CSSetShaderResources, slot, 1, &v); }
static void cs_uav(UINT slot, ID3D11UnorderedAccessView *v) { const UINT n = ~0u; C(CSSetUnorderedAccessViews, slot, 1, &v, &n); }
static void unbind_targets(void) { C(OMSetRenderTargets, 0, NULL, NULL); }

/* ---- reading back: rows without padding; valid until the next call ---- */
static UINT64 rb[1 << 20];
static void *pull(void *t, UINT sub, UINT row, UINT rows)
{
    D3D11_TEXTURE2D_DESC d;
    D3D11_MAPPED_SUBRESOURCE m;
    ID3D11Texture2D *s;
    UINT mip;
    ID3D11Texture2D_GetDesc((ID3D11Texture2D *)t, &d);
    mip = sub % d.MipLevels;
    d.Width = d.Width >> mip ? d.Width >> mip : 1;
    d.Height = d.Height >> mip ? d.Height >> mip : 1;
    d.MipLevels = d.ArraySize = 1;
    d.Usage = D3D11_USAGE_STAGING;
    d.BindFlags = d.MiscFlags = 0;
    d.CPUAccessFlags = D3D11_CPU_ACCESS_READ;
    OK(D(CreateTexture2D, &d, NULL, &s));
    own(s);
    C(CopySubresourceRegion, (ID3D11Resource *)s, 0, 0, 0, 0, (ID3D11Resource *)t, sub, NULL);
    OK(C(Map, (ID3D11Resource *)s, 0, D3D11_MAP_READ, 0, &m));
    if (row * rows > sizeof(rb)) die("readback size", E_FAIL);
    for (UINT y = 0; y < rows; y++) memcpy((BYTE *)rb + y * row, (BYTE *)m.pData + y * m.RowPitch, row);
    C(Unmap, (ID3D11Resource *)s, 0);
    return rb;
}
static void *pull_buf(ID3D11Buffer *b, UINT size)
{
    D3D11_BUFFER_DESC d = { 0 };
    D3D11_MAPPED_SUBRESOURCE m;
    ID3D11Buffer *s;
    ID3D11Buffer_GetDesc(b, &d);
    d = (D3D11_BUFFER_DESC){ d.ByteWidth, D3D11_USAGE_STAGING, 0, D3D11_CPU_ACCESS_READ, 0, 0 };
    OK(D(CreateBuffer, &d, NULL, &s));
    own(s);
    C(CopyResource, (ID3D11Resource *)s, (ID3D11Resource *)b);
    OK(C(Map, (ID3D11Resource *)s, 0, D3D11_MAP_READ, 0, &m));
    memcpy(rb, m.pData, size);
    C(Unmap, (ID3D11Resource *)s, 0);
    return rb;
}
static void *pull_3d(ID3D11Texture3D *t, UINT texel)
{
    D3D11_TEXTURE3D_DESC d;
    D3D11_MAPPED_SUBRESOURCE m;
    ID3D11Texture3D *s;
    ID3D11Texture3D_GetDesc(t, &d);
    d.Usage = D3D11_USAGE_STAGING;
    d.BindFlags = d.MiscFlags = 0;
    d.CPUAccessFlags = D3D11_CPU_ACCESS_READ;
    OK(D(CreateTexture3D, &d, NULL, &s));
    own(s);
    C(CopyResource, (ID3D11Resource *)s, (ID3D11Resource *)t);
    OK(C(Map, (ID3D11Resource *)s, 0, D3D11_MAP_READ, 0, &m));
    for (UINT z = 0; z < d.Depth; z++) for (UINT y = 0; y < d.Height; y++)
        memcpy((BYTE *)rb + (z * d.Height + y) * d.Width * texel, (BYTE *)m.pData + z * m.DepthPitch + y * m.RowPitch, d.Width * texel);
    C(Unmap, (ID3D11Resource *)s, 0);
    return rb;
}
static UINT rgba(UINT r, UINT g, UINT b, UINT a) { return r | g << 8 | b << 16 | a << 24; }
static ID3D11Texture3D *texture3(DXGI_FORMAT f, UINT w, UINT h, UINT d, UINT bind, const void *px, UINT row)
{
    D3D11_TEXTURE3D_DESC t = { w, h, d, 1, f, D3D11_USAGE_DEFAULT, bind, 0, 0 };
    D3D11_SUBRESOURCE_DATA s = { px, row, row * h };
    ID3D11Texture3D *r;
    OK(D(CreateTexture3D, &t, px ? &s : NULL, &r));
    return own(r);
}
static ID3D11Texture1D *texture1(DXGI_FORMAT f, UINT w, const void *px)
{
    D3D11_TEXTURE1D_DESC t = { w, 1, 1, f, D3D11_USAGE_DEFAULT, SR, 0, 0 };
    D3D11_SUBRESOURCE_DATA s = { px, 0, 0 };
    ID3D11Texture1D *r;
    OK(D(CreateTexture1D, &t, &s, &r));
    return own(r);
}

/* ================================================================ checks: shader model 5, geometry */
static int c_integer(void)
{
    static const UINT in[16][2] = { { 0, 0x3c00 }, { 1, 0x4000 }, { 0xffffffff, 7 | 0x400 }, { 0x80000000, 0x7bff }, { 0x12345678, 0x3555 },
        { 0x00f0f000, 0x0400 }, { 1023, 0x5640 }, { 512, 0x3bff }, { 0xdeadbeef, 0x1234 }, { 77777, 0x6abc }, { 3, 0x4248 }, { 0x7fffffff, 0x2e66 },
        { 0x00010000, 0x7800 }, { 0xaaaaaaaa, 0x0801 }, { 0x55555555, 0x3800 }, { 1000000007, 0x1000 } };
    ID3D11Buffer *a = buffer(sizeof(in), SR, in, D3D11_RESOURCE_MISC_BUFFER_STRUCTURED, 8);
    ID3D11Buffer *o = buffer(16 * 32, UA, NULL, D3D11_RESOURCE_MISC_BUFFER_STRUCTURED, 4);
    const UINT *g;
    cs_srv(0, srv(a, NULL));
    cs_uav(0, uav(o, NULL));
    USE_CS(cs_int);
    GO(Dispatch, 1, 1, 1);
    g = pull_buf(o, 16 * 32);
    for (int i = 0; i < 16; i++, g += 8) {
        UINT x = in[i][0], y = in[i][1], rev = 0;
        float h = half_float(y & 0x7bff);
        UINT hb;
        for (int k = 0; k < 32; k++) rev |= (x >> k & 1) << (31 - k);
        memcpy(&hb, &h, 4);
        WANT("countbits", g[0], __builtin_popcount(x));
        WANT("firstbithigh", g[1], x ? 31 - __builtin_clz(x) : ~0u);
        WANT("firstbitlow", g[2], x ? (UINT)__builtin_ctz(x) : ~0u);
        ABOUT("f32tof16", half_float(g[3]), x & 1023, 0);
        WANT("f16tof32", g[4], hb);
        WANT("udiv", g[5], x / (y ? y : 1));
        WANT("umod", g[6], x % (y ? y : 1));
        WANT("reversebits", g[7], rev);
    }
    return good("16 inputs, 8 operations");
}
static void set_vb(UINT slot, ID3D11Buffer *b, UINT stride, UINT offset) { C(IASetVertexBuffers, slot, 1, &b, &stride, &offset); }
/* 16 or 32 input elements, each one from a buffer slot of its own or all from slot 0. */
static int input(UINT n, int one_buffer)
{
    static const char *const name[32] = { "A", "A", "A", "A", "A", "A", "A", "A", "A", "A", "A", "A", "A", "A", "A", "A",
                                          "A", "A", "A", "A", "A", "A", "A", "A", "A", "A", "A", "A", "A", "A", "A", "A" };
    D3D11_INPUT_ELEMENT_DESC e[32];
    UINT v[32][3][2], one[3][33] = { { 0 } }, sum[4] = { 0 };
    ID3D11Buffer *b;
    ID3D11Texture2D *t = texture(RGBA32UI, 4, 4, RT);
    const UINT *g;
    for (UINT i = 0; i < n; i++) { /* the last element has a second value, the number of the vertex */
        e[i] = (D3D11_INPUT_ELEMENT_DESC){ name[i], i, i == n - 1 ? DXGI_FORMAT_R32G32_UINT : R32UI, one_buffer ? 0 : i, one_buffer ? i * 4 : 0, D3D11_INPUT_PER_VERTEX_DATA, 0 };
        for (UINT k = 0; k < 3; k++) { v[i][k][0] = one[k][i] = i * 37 + 5; v[i][k][1] = k; if (i == n - 1) one[k][n] = k; }
        sum[i / 8] += v[i][0][0] * (i % 8 + 1);
    }
    b = one_buffer ? buffer(sizeof(one), D3D11_BIND_VERTEX_BUFFER, one, 0, 0) : buffer(sizeof(v), D3D11_BIND_VERTEX_BUFFER, v, 0, 0);
    for (UINT i = 0; i < (one_buffer ? 1 : n); i++) set_vb(i, b, one_buffer ? sizeof(one[0]) : 8, i * 24);
    target(t, NULL);
    C(IASetInputLayout, n == 16 ? mk_layout(e, 16, SH(vs_in16)) : mk_layout(e, 32, SH(vs_in32)));
    if (n == 16) USE_VS(vs_in16); else USE_VS(vs_in32);
    USE_PS(ps_v);
    GO(Draw, 3, 0);
    g = pull(t, 0, 64, 4);
    for (int i = 0; i < 64; i++) if (g[i] != sum[i % 4])
        return bad("%u elements from %u buffers: the sum of elements %d to %d is %u, want %u", n, one_buffer ? 1 : n, i % 4 * 8, i % 4 * 8 + 7, g[i], sum[i % 4]);
    return good("%u elements from %u buffers", n, one_buffer ? 1 : n);
}
static int c_32_attributes(void) { return input(32, 1); }
static int c_32_buffers(void) { return input(32, 0); }
static int c_vertex_input(void)
{
    ID3D11Texture2D *t;
    const UINT *g;
    int r = input(16, 0);
    if (r != PASS) return r;

    /* two strips with a gap, 16 and 32 bit indices, base vertex 2 */
    static const float q[10][2] = { { 9, 9 }, { 9, 9 }, { -1, 1 }, { -0.25f, 1 }, { -1, -1 }, { -0.25f, -1 }, { 0.25f, 1 }, { 1, 1 }, { 0.25f, -1 }, { 1, -1 } };
    static const WORD i16[9] = { 0, 1, 2, 3, 0xffff, 4, 5, 6, 7 };
    static const UINT i32[9] = { 0, 1, 2, 3, 0xffffffff, 4, 5, 6, 7 };
    static const D3D11_INPUT_ELEMENT_DESC pos = { "POS", 0, DXGI_FORMAT_R32G32_FLOAT, 0, 0, D3D11_INPUT_PER_VERTEX_DATA, 0 };
    f4(0, 1, 1, 1, 1);
    send_p();
    set_vb(0, buffer(sizeof(q), D3D11_BIND_VERTEX_BUFFER, q, 0, 0), 8, 0);
    C(IASetInputLayout, mk_layout(&pos, 1, SH(vs_pos)));
    C(IASetPrimitiveTopology, D3D11_PRIMITIVE_TOPOLOGY_TRIANGLESTRIP);
    raster(0);
    for (int k = 0; k < 2; k++) {
        t = texture(RGBA8, 8, 8, RT);
        target(t, NULL);
        USE_VS(vs_pos);
        USE_PS(ps_color);
        if (k) C(IASetIndexBuffer, buffer(sizeof(i32), D3D11_BIND_INDEX_BUFFER, i32, 0, 0), R32UI, 0);
        else C(IASetIndexBuffer, buffer(sizeof(i16) + 2, D3D11_BIND_INDEX_BUFFER, NULL, 0, 0), DXGI_FORMAT_R16_UINT, 0);
        if (!k) {
            ID3D11Buffer *ib;
            D3D11_BOX box = { 0, 0, 0, sizeof(i16), 1, 1 };
            C(IAGetIndexBuffer, &ib, NULL, NULL);
            C(UpdateSubresource, (ID3D11Resource *)ib, 0, &box, i16, 0, 0);
            ID3D11Buffer_Release(ib);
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
    static const D3D11_INPUT_ELEMENT_DESC e[4] = {
        { "POS", 0, DXGI_FORMAT_R32G32_FLOAT, 0, 0, D3D11_INPUT_PER_VERTEX_DATA, 0 }, { "X", 0, R32UI, 1, 0, D3D11_INPUT_PER_INSTANCE_DATA, 1 },
        { "C", 0, RGBA8, 2, 0, D3D11_INPUT_PER_INSTANCE_DATA, 2 }, { "SAME", 0, RGBA8UI, 2, 0, D3D11_INPUT_PER_INSTANCE_DATA, 2 } };
    UINT x[8], c[8], want[8] = { 0 };
    ID3D11Texture2D *t = texture(RGBA8, 8, 1, RT);
    const UINT *g;
    for (UINT i = 0; i < 8; i++) { x[i] = i * 3 % 8; c[i] = rgba(20 + i * 10, 200 - i * 9, i, 255 - i); }
    for (UINT n = 0; n < 7; n++) want[x[1 + n]] = (c[1 + n / 2] & 0xffff) | 0xffff0000u;
    target(t, NULL);
    raster(0);
    set_vb(0, buffer(sizeof(q), D3D11_BIND_VERTEX_BUFFER, q, 0, 0), 8, 0);
    set_vb(1, buffer(sizeof(x), D3D11_BIND_VERTEX_BUFFER, x, 0, 0), 4, 0);
    set_vb(2, buffer(sizeof(c), D3D11_BIND_VERTEX_BUFFER, c, 0, 0), 4, 0);
    C(IASetInputLayout, mk_layout(e, 4, SH(vs_inst)));
    C(IASetPrimitiveTopology, D3D11_PRIMITIVE_TOPOLOGY_TRIANGLESTRIP);
    USE_VS(vs_inst);
    USE_PS(ps_color);
    GO(DrawInstanced, 4, 7, 0, 1);
    g = pull(t, 0, 32, 1);
    for (int i = 0; i < 8; i++) COLOR("instance", g[i], want[i], 0);
    return good("step rates 1 and 2, start instance 1, overlapping elements");
}
static int c_geometry(void)
{
    ID3D11Texture2D *t = texture(RGBA8UI, 8, 4, RT, .layers = 4), *a = texture(RGBA8UI, 4, 4, RT);
    D3D11_VIEWPORT v[2] = { { 0, 0, 4, 4, 0, 1 }, { 4, 0, 4, 4, 0, 1 } };
    const UINT *g;
    target(t, NULL);
    raster(0);
    C(RSSetViewports, 2, v);
    C(IASetPrimitiveTopology, D3D11_PRIMITIVE_TOPOLOGY_POINTLIST);
    USE_VS(vs_id);
    USE_GS(gs_layer);
    USE_PS(ps_v);
    GO(Draw, 8, 3); /* SV_VertexID starts at 0, not at 3 */
    for (UINT l = 0; l < 4; l++) {
        g = pull(t, l, 32, 4);
        for (UINT i = 0; i < 32; i++) { UINT n = l * 2 + i % 8 / 4; WANT("layer and viewport", g[i], rgba(n + 1, n, 0, 255)); }
    }
    target(a, NULL);
    C(IASetPrimitiveTopology, D3D11_PRIMITIVE_TOPOLOGY_LINELIST_ADJ);
    USE_GS(gs_adj);
    GO(Draw, 4, 0);
    g = pull(a, 0, 16, 4);
    for (int i = 0; i < 16; i++) WANT("adjacency", g[i], 0x03020100);
    t = texture(RGBA8UI, 8, 4, RT);
    target(t, NULL);
    C(IASetPrimitiveTopology, D3D11_PRIMITIVE_TOPOLOGY_POINTLIST);
    USE_VS(vs_id);
    USE_GS(gs_inst);
    USE_PS(ps_v);
    GO(Draw, 1, 0);
    g = pull(t, 0, 32, 4);
    for (UINT i = 0; i < 32; i++) WANT("instance", g[i], rgba(i % 8 / 2 + 10, 0, 0, 255));
    return good("4 layers, 2 viewports, lines with adjacency, 4 instances");
}
static ID3D11Query *query(D3D11_QUERY q)
{
    D3D11_QUERY_DESC d = { q, 0 };
    ID3D11Query *r;
    OK(D(CreateQuery, &d, &r));
    return own(r);
}
static void answer(void *q, void *data, UINT size)
{
    HRESULT hr;
    for (double t = now(); (hr = C(GetData, (ID3D11Asynchronous *)q, data, size, 0)) == S_FALSE;) {
        if (now() - t > 20) die("query without an answer for 20 s", E_FAIL);
        Sleep(0);
    }
    if (FAILED(hr)) die("GetData", hr);
}
/* gs_so writes every point to stream 0 and every second one to stream 1; each stream has its own buffer. */
static void capture(ID3D11Buffer *b[2], D3D11_QUERY_DATA_SO_STATISTICS s[2])
{
    static const D3D11_SO_DECLARATION_ENTRY e[2] = { { 0, "STREAMA", 0, 0, 4, 0 }, { 1, "STREAMB", 0, 0, 2, 1 } };
    static const UINT stride[2] = { 16, 8 }, zero[2];
    ID3D11Buffer *none[2] = { NULL, NULL };
    ID3D11GeometryShader *gs;
    ID3D11Query *q[2] = { query(D3D11_QUERY_SO_STATISTICS_STREAM0), query(D3D11_QUERY_SO_STATISTICS_STREAM1) };
    for (int i = 0; i < 2; i++) b[i] = buffer(512, D3D11_BIND_STREAM_OUTPUT | D3D11_BIND_VERTEX_BUFFER, NULL, 0, 0);
    OK(D(CreateGeometryShaderWithStreamOutput, SH(gs_so), e, 2, stride, 2, D3D11_SO_NO_RASTERIZED_STREAM, NULL, &gs));
    own(gs);
    C(SOSetTargets, 2, b, zero);
    C(IASetPrimitiveTopology, D3D11_PRIMITIVE_TOPOLOGY_POINTLIST);
    USE_VS(vs_id);
    C(GSSetShader, gs, NULL, 0);
    for (int i = 0; i < 2; i++) C(Begin, (ID3D11Asynchronous *)q[i]);
    GO(Draw, 16, 0);
    for (int i = 0; i < 2; i++) C(End, (ID3D11Asynchronous *)q[i]);
    C(SOSetTargets, 2, none, zero);
    C(GSSetShader, NULL, NULL, 0);
    for (int i = 0; i < 2; i++) answer(q[i], &s[i], sizeof(s[i]));
}
static int c_stream_output(void)
{
    static const D3D11_INPUT_ELEMENT_DESC in = { "STREAMA", 0, RGBA32F, 0, 0, D3D11_INPUT_PER_VERTEX_DATA, 0 };
    D3D11_QUERY_DATA_SO_STATISTICS s[2];
    ID3D11Buffer *b[2];
    ID3D11Texture2D *t = texture(RGBA8UI, 16, 1, RT);
    const float *g;
    const UINT *u;
    capture(b, s);
    WANT("points written", s[0].NumPrimitivesWritten, 16);
    WANT("points needed", s[0].PrimitivesStorageNeeded, 16);
    g = pull_buf(b[0], 256);
    for (int i = 0; i < 16; i++) {
        const float want[4] = { (float)i, (float)(i * i), (float)-i, 0.5f };
        for (int k = 0; k < 4; k++) ABOUT("stream 0", g[i * 4 + k], want[k], 0);
    }
    target(t, NULL);
    set_vb(0, b[0], 16, 0);
    C(IASetInputLayout, mk_layout(&in, 1, SH(vs_so)));
    USE_VS(vs_so);
    USE_PS(ps_v);
    GO(DrawAuto);
    u = pull(t, 0, 64, 1);
    for (UINT i = 0; i < 16; i++) WANT("DrawAuto", u[i], rgba(i * i, i, 0, 255));
    return good("16 points, statistics, DrawAuto");
}
static int c_second_stream(void)
{
    D3D11_QUERY_DATA_SO_STATISTICS s[2];
    ID3D11Buffer *b[2];
    const float *g;
    capture(b, s);
    WANT("points needed", s[1].PrimitivesStorageNeeded, 8);
    /* DXVK 3.2.1 gives the outputs of such a shader no stream number (dxbc-spirv, isMultiStreamGs() is asked before streamMask is set) */
    if (!s[1].NumPrimitivesWritten) return bad("nothing recorded for stream 1: known fault in DXVK 3.2.1, a driver fault looks the same");
    WANT("points written to stream 1", s[1].NumPrimitivesWritten, 8);
    g = pull_buf(b[1], 64);
    for (int i = 0; i < 8; i++) { ABOUT("stream 1", g[i * 2], (i * 2 + 1) * 3, 0); ABOUT("stream 1", g[i * 2 + 1], 7, 0); }
    return good("8 points in a second stream");
}
static int c_tessellation(void)
{
    ID3D11Texture2D *t = texture(RGBA16F, 64, 64, RT);
    const WORD *g;
    const UINT *u;
    target(t, NULL);
    raster(0);
    blend_add(D3D11_BLEND_ONE, D3D11_BLEND_ONE);
    f4(1, 8, 0, 0, 0);
    send_p();
    C(IASetPrimitiveTopology, D3D11_PRIMITIVE_TOPOLOGY_4_CONTROL_POINT_PATCHLIST);
    USE_VS(vs_cp);
    USE_HS(hs_quad);
    USE_DS(ds_quad);
    USE_PS(ps_tess);
    GO(Draw, 4, 0);
    g = pull(t, 0, 512, 64);
    for (int i = 0; i < 4096; i++, g += 4) {
        float x = ((float)(i % 64) + 0.5f) / 8, k = floorf(x), y = ((float)(i / 64) + 0.5f) / 64; /* linear between the 9 columns of vertices */
        ABOUT("triangles over a pixel", half_float(g[0]) * 255, 1, 0.02);
        ABOUT("curve", half_float(g[1]), (k * k + (x - k) * (2 * k + 1)) / 64, 0.002);
        ABOUT("domain y", half_float(g[2]), y, 0.002);
        ABOUT("patch constant", half_float(g[3]), 5, 0);
    }
    C(IASetPrimitiveTopology, D3D11_PRIMITIVE_TOPOLOGY_3_CONTROL_POINT_PATCHLIST);
    USE_DS(ds_tri);
    USE_PS(ps_count);
    for (int k = 0; k < 2; k++) { /* two patches that share an edge: no gap and no overlap */
        t = texture(RGBA8, 64, 64, RT);
        target(t, NULL);
        f4(1, k ? 4.6f : 3.7f, 0, 0, 0);
        u4(0, 4, 0, 0, 0);
        send_p();
        if (k) USE_HS(hs_even);
        else USE_HS(hs_tri);
        GO(Draw, 6, 0);
        u = pull(t, 0, 256, 64);
        for (int i = 0; i < 4096; i++) WANT(k ? "fractional_even" : "fractional_odd", u[i], 0x01010101);
    }
    return good("quad and triangle patches, 3 partitionings");
}

/* ================================================================ checks: compute, buffers, unordered access */
#define STRUCTURED D3D11_RESOURCE_MISC_BUFFER_STRUCTURED
#define RAW D3D11_RESOURCE_MISC_BUFFER_ALLOW_RAW_VIEWS
static int c_shared_memory(void)
{
    ID3D11Buffer *o = buffer(3 * 65 * 4, UA, NULL, STRUCTURED, 4);
    const UINT *g;
    cs_uav(0, uav(o, NULL));
    USE_CS(cs_shared);
    GO(Dispatch, 3, 1, 1);
    g = pull_buf(o, 3 * 65 * 4);
    for (UINT n = 0; n < 3; n++) {
        for (UINT i = 0; i < 64; i++) WANT("shared array", g[n * 65 + i], n * 1000 + 63 - i + i / 8 % 4 * 100000);
        WANT("shared sum", g[n * 65 + 64], 2016);
    }
    return good("3 groups of 64 threads, barriers");
}
static int c_structured(void)
{
    struct { UINT a; float b; UINT c[2]; } v[20], *g;
    D3D11_SHADER_RESOURCE_VIEW_DESC d = { .ViewDimension = D3D11_SRV_DIMENSION_BUFFER, .Buffer = { { 4 }, { 16 } } };
    ID3D11Buffer *a, *o = buffer(sizeof(v), UA, NULL, STRUCTURED, 16);
    for (UINT i = 0; i < 20; i++) { v[i].a = i * 11; v[i].b = (float)i + 0.25f; v[i].c[0] = i; v[i].c[1] = 1000 - i; }
    a = buffer(sizeof(v), SR, v, STRUCTURED, 16);
    cs_srv(0, srv(a, &d));
    cs_uav(0, uav(o, NULL));
    USE_CS(cs_struct);
    GO(Dispatch, 1, 1, 1);
    g = pull_buf(o, sizeof(v));
    for (int i = 0; i < 16; i++) {
        WANT("a", g[i].a, v[19 - i].a + 1);
        ABOUT("b", g[i].b, v[19 - i].b * 2, 0);
        WANT("c.x", g[i].c[0], v[19 - i].c[1]);
        WANT("c.y", g[i].c[1], v[19 - i].c[0]);
    }
    return good("view with an offset, 16 elements");
}
static ID3D11UnorderedAccessView *raw_uav(ID3D11Buffer *b, UINT words) { return uav_buf(b, DXGI_FORMAT_R32_TYPELESS, words, D3D11_BUFFER_UAV_FLAG_RAW); }
static int c_raw(void)
{
    UINT v[64];
    D3D11_SHADER_RESOURCE_VIEW_DESC d = { .Format = DXGI_FORMAT_R32_TYPELESS, .ViewDimension = D3D11_SRV_DIMENSION_BUFFEREX,
                                          .BufferEx = { 0, 64, D3D11_BUFFEREX_SRV_FLAG_RAW } };
    ID3D11Buffer *a, *o = buffer(320, UA, NULL, RAW, 0), *s = buffer(16, UA, NULL, RAW, 0);
    const UINT *g;
    for (UINT i = 0; i < 64; i++) v[i] = i * 0x01010101u + 7;
    a = buffer(sizeof(v), SR, v, RAW, 0);
    cs_srv(0, srv(a, &d));
    cs_uav(0, raw_uav(o, 80));
    cs_uav(5, raw_uav(s, 4));
    USE_CS(cs_raw);
    GO(Dispatch, 1, 1, 1);
    g = pull_buf(o, 320);
    for (int i = 0; i < 64; i++) WANT("Store4", g[i], v[i / 4 * 4 + 3 - i % 4]);
    for (int i = 0; i < 16; i++) WANT("Load, Load2", g[64 + i], v[i * 4 + 1] + v[3]);
    g = pull_buf(s, 16);
    WANT("InterlockedAdd", g[0], 120);
    WANT("InterlockedMax", g[1], 105);
    WANT("InterlockedOr", g[2], 0xffff);
    return good("load, store, atomics");
}
static int c_typed(void)
{
    UINT v[134] = { 0 }, img[64], xor = 0;
    int s[2] = { 0, -1000 };
    ID3D11Buffer *b, *i32;
    ID3D11Texture2D *t = texture(RGBA8, 8, 8, UA), *n, *a = texture(RGBA8, 8, 8, UA, .layers = 2);
    ID3D11Texture3D *c = texture3(DXGI_FORMAT_R32_FLOAT, 8, 8, 4, UA | RT, NULL, 0);
    const UINT *g;
    const float *f;
    v[1] = v[4] = ~0u;
    for (UINT i = 0; i < 64; i++) { v[6 + i] = i & 1 ? i : 7777; img[i] = i * 5; xor ^= i * i; }
    b = buffer(sizeof(v), UA, v, 0, 0);
    i32 = buffer(sizeof(s), UA, s, 0, 0);
    n = texture_with(R32UI, 8, 8, UA, img, 32);
    C(ClearRenderTargetView, rtv(c, NULL), BLACK);
    { static const UINT z[4]; C(ClearUnorderedAccessViewUint, uav(a, NULL), z); C(ClearUnorderedAccessViewUint, uav(t, NULL), z); }
    cs_uav(0, uav_buf(b, R32UI, 134, 0));
    cs_uav(1, uav(t, NULL));
    cs_uav(2, uav(n, NULL));
    cs_uav(3, uav(c, NULL));
    cs_uav(4, uav(a, NULL));
    cs_uav(5, uav_buf(i32, DXGI_FORMAT_R32_SINT, 2, 0));
    USE_CS(cs_typed);
    GO(Dispatch, 1, 1, 1);
    g = pull_buf(b, sizeof(v));
    WANT("add", g[0], 2016);
    WANT("and", g[1], 0xffff0000);
    WANT("or", g[2], 0xffff);
    WANT("xor", g[3], xor);
    WANT("min", g[4], 9);
    WANT("max", g[5], 72);
    for (UINT i = 0; i < 64; i++) {
        WANT("compare exchange", g[6 + i], i & 1 ? 1000 + i : 7777);
        WANT("old value", g[70 + i], v[6 + i] * 2);
    }
    g = pull_buf(i32, 8);
    WANT("signed min", (int)g[0], -60);
    WANT("signed max", (int)g[1], -37);
    g = pull(t, 0, 32, 8);
    for (UINT i = 0; i < 64; i++) COLOR("RGBA8 store", g[i], rgba(i % 8 * 17, i / 8 * 17, 51, 255), 0);
    g = pull(n, 0, 32, 8);
    for (UINT i = 0; i < 64; i++) WANT("R32 load and store", g[i], img[i] * 3 + 1);
    f = pull_3d(c, 4);
    for (UINT i = 0; i < 256; i++) ABOUT("3D store", f[i], i / 64 == (i % 64 & 3) ? i % 64 : 0, 0);
    g = pull(a, 0, 32, 8);
    for (UINT i = 0; i < 64; i++) WANT("layer 0", g[i], 0);
    g = pull(a, 1, 32, 8);
    for (UINT i = 0; i < 64; i++) COLOR("layer 1", g[i], rgba(i / 8 * 17, 0, i % 8 * 17, 255), 0);
    return good("atomics, buffer, 2D, array and 3D views");
}
static UINT counter(ID3D11UnorderedAccessView *v)
{
    ID3D11Buffer *b = buffer(16, D3D11_BIND_VERTEX_BUFFER, NULL, 0, 0);
    C(CopyStructureCount, b, 4, v);
    return ((UINT *)pull_buf(b, 16))[1];
}
static int c_append(void)
{
    ID3D11Buffer *b = buffer(64 * 8, UA, NULL, STRUCTURED, 8), *o = buffer(64 * 8, UA, NULL, STRUCTURED, 4);
    ID3D11UnorderedAccessView *v = uav_buf(b, DXGI_FORMAT_UNKNOWN, 64, D3D11_BUFFER_UAV_FLAG_APPEND);
    const UINT zero = 0, *g;
    UINT seen = 0;
    C(CSSetUnorderedAccessViews, 0, 1, &v, &zero);
    USE_CS(cs_append);
    GO(Dispatch, 1, 1, 1);
    WANT("count after append", counter(v), 22);
    cs_uav(1, uav(o, NULL));
    USE_CS(cs_consume);
    GO(Dispatch, 22, 1, 1);
    WANT("count after consume", counter(v), 0);
    g = pull_buf(o, 22 * 8);
    for (int i = 0; i < 22; i++) {
        WANT("pair", g[i * 2 + 1], g[i * 2] * g[i * 2]);
        WANT("multiple of 3", g[i * 2] % 3, 0);
        seen |= 1u << (g[i * 2] / 3 & 31);
    }
    WANT("items", seen, (1u << 22) - 1);
    return good("22 items");
}
static ID3D11DepthStencilView *depth(DXGI_FORMAT f, UINT w, UINT h, float clear)
{
    ID3D11DepthStencilView *v = dsv(texture(f, w, h, DS), NULL);
    C(ClearDepthStencilView, v, D3D11_CLEAR_DEPTH | D3D11_CLEAR_STENCIL, clear, 0);
    return v;
}
static int c_pixel_uav(void)
{
    static const float z[3] = { 0.5f, 0.7f, 0.3f };
    ID3D11Texture2D *t = texture(RGBA8, 16, 16, RT), *h = texture(R32UI, 16, 16, UA);
    ID3D11UnorderedAccessView *v = uav(h, NULL);
    ID3D11DepthStencilView *d = depth(DXGI_FORMAT_D32_FLOAT, 16, 16, 1);
    ID3D11RenderTargetView *r = target(t, d);
    const UINT keep_count = ~0u, *g;
    { static const UINT n[4]; C(ClearUnorderedAccessViewUint, v, n); }
    C(OMSetRenderTargetsAndUnorderedAccessViews, 1, &r, d, 1, 1, &v, &keep_count);
    depth_state(D3D11_COMPARISON_LESS, 1);
    USE_PS(ps_hits);
    for (UINT i = 0, n = 1; i < 3; i++, n *= 10) { /* the second is behind the first and must not count */
        f4(0, (float)i / 5, 0, 0, 1);
        f4(3, 0, 0, 0, z[i]);
        u4(0, n, 0, 0, 0);
        full();
    }
    unbind_targets();
    g = pull(h, 0, 64, 16);
    for (int i = 0; i < 256; i++) WANT("writes", g[i], 101);
    g = pull(t, 0, 64, 16);
    for (int i = 0; i < 256; i++) COLOR("color", g[i], rgba(102, 0, 0, 255), 0);
    return good("atomics, early depth test");
}
static int c_indirect(void)
{
    static const UINT col[6] = { 0, 1, 2, 3, 5, 6 };
    static const WORD ix[6] = { 0, 1, 2, 3, 4, 5 };
    static const D3D11_INPUT_ELEMENT_DESC e = { "COL", 0, R32UI, 0, 0, D3D11_INPUT_PER_INSTANCE_DATA, 1 };
    ID3D11Buffer *a = buffer(64, UA, NULL, D3D11_RESOURCE_MISC_DRAWINDIRECT_ARGS, 0), *o;
    ID3D11Texture2D *t = texture(RGBA8, 8, 1, RT);
    const UINT *g;
    u4(0, 6, 2, 0, 1);  /* 6 vertices, 2 instances, first instance 1 */
    u4(1, 6, 2, 0, 0);  /* 6 indices, 2 instances, first instance 4 */
    u4(2, 4, 0, 0, 0);
    f4(0, 1, 1, 1, 1);
    send_p();
    cs_uav(0, uav_buf(a, R32UI, 16, 0));
    USE_CS(cs_args);
    C(Dispatch, 1, 1, 1);
    cs_uav(0, NULL);
    target(t, NULL);
    raster(0);
    set_vb(0, buffer(sizeof(col), D3D11_BIND_VERTEX_BUFFER, col, 0, 0), 4, 0);
    C(IASetIndexBuffer, buffer(sizeof(ix), D3D11_BIND_INDEX_BUFFER, ix, 0, 0), DXGI_FORMAT_R16_UINT, 0);
    C(IASetInputLayout, mk_layout(&e, 1, SH(vs_column)));
    USE_VS(vs_column);
    USE_PS(ps_const);
    GO(DrawInstancedIndirect, a, 0);
    GO(DrawIndexedInstancedIndirect, a, 16);
    g = pull(t, 0, 32, 1);
    for (int i = 0; i < 8; i++) WANT("column", g[i], i == 1 || i == 2 || i == 5 || i == 6 ? ~0u : 0);
    unbind_targets();
    a = buffer(64, UA, NULL, D3D11_RESOURCE_MISC_DRAWINDIRECT_ARGS, 0);
    o = buffer(64, UA, NULL, STRUCTURED, 4);
    u4(0, 9, 9, 9, 9);
    u4(1, 3, 2, 1, 0);
    send_p();
    cs_uav(0, uav_buf(a, R32UI, 16, 0));
    USE_CS(cs_args);
    C(Dispatch, 1, 1, 1);
    cs_uav(0, uav(o, NULL));
    USE_CS(cs_count);
    GO(DispatchIndirect, a, 16);
    g = pull_buf(o, 64);
    for (UINT i = 0; i < 16; i++) WANT("thread", g[i], i < 12 ? i % 6 + i / 6 * 100 + 1 : 0);
    return good("draws and a dispatch, arguments from a compute shader");
}

/* ================================================================ checks: textures and formats */
static int c_texture_array(void)
{
    UINT px[5][16];
    D3D11_SUBRESOURCE_DATA s[5];
    D3D11_RENDER_TARGET_VIEW_DESC d = { .Format = RGBA8, .ViewDimension = D3D11_RTV_DIMENSION_TEXTURE2DARRAY, .Texture2DArray = { 0, 3, 1 } };
    ID3D11Texture2D *a, *t = texture(RGBA8, 5, 1, RT);
    ID3D11RenderTargetView *v;
    const UINT *g;
    for (UINT l = 0; l < 5; l++) {
        for (int i = 0; i < 16; i++) px[l][i] = rgba(l * 40, 255 - l * 10, 7, 255);
        s[l] = (D3D11_SUBRESOURCE_DATA){ px[l], 16, 0 };
    }
    a = texture(RGBA8, 4, 4, RT | SR, .layers = 5, .data = s);
    v = rtv(a, &d);
    C(OMSetRenderTargets, 1, &v, NULL);
    viewport(0, 0, 4, 4);
    f4(0, 0.2f, 0.4f, 0.6f, 0.8f);
    USE_PS(ps_const);
    full(); /* only layer 3 */
    target(t, NULL);
    use_sampler(0, POINT_, CLAMP, D3D11_COMPARISON_NEVER);
    ps_srv(0, srv(a, NULL));
    USE_PS(ps_array);
    full();
    g = pull(t, 0, 20, 1);
    for (int l = 0; l < 5; l++) COLOR("layer", g[l], l == 3 ? rgba(51, 102, 153, 204) : px[l][0], 0);
    return good("5 layers, one drawn into");
}
static int c_cube_array(void)
{
    UINT px[12][16];
    D3D11_SUBRESOURCE_DATA s[12];
    D3D11_SHADER_RESOURCE_VIEW_DESC d = { .Format = RGBA8, .ViewDimension = D3D11_SRV_DIMENSION_TEXTURECUBEARRAY, .TextureCubeArray = { 0, 1, 0, 2 } };
    ID3D11Texture2D *a, *t = texture(RGBA8, 12, 1, RT);
    const UINT *g;
    for (UINT l = 0; l < 12; l++) {
        for (int i = 0; i < 16; i++) px[l][i] = rgba(l * 20, 255 - l * 20, l, 255);
        s[l] = (D3D11_SUBRESOURCE_DATA){ px[l], 16, 0 };
    }
    a = texture(RGBA8, 4, 4, SR, .layers = 12, .misc = D3D11_RESOURCE_MISC_TEXTURECUBE, .data = s);
    target(t, NULL);
    use_sampler(0, POINT_, CLAMP, D3D11_COMPARISON_NEVER);
    ps_srv(0, srv(a, &d));
    USE_PS(ps_cubes);
    full();
    g = pull(t, 0, 48, 1);
    for (int l = 0; l < 12; l++) COLOR("face", g[l], px[l][0], 0);
    return good("2 cubes, 12 faces");
}
static int c_1d_3d(void)
{
    static const UINT line[4] = { 0xff000000, 0xff000050, 0xff0000a0, 0xff0000f0 };
    UINT px[64];
    D3D11_RENDER_TARGET_VIEW_DESC d = { .Format = RGBA8, .ViewDimension = D3D11_RTV_DIMENSION_TEXTURE3D, .Texture3D = { 0, 1, 1 } };
    ID3D11Texture2D *t = texture(RGBA8, 8, 1, RT);
    ID3D11Texture3D *c;
    ID3D11RenderTargetView *v;
    const UINT *g;
    for (UINT i = 0; i < 64; i++) px[i] = rgba(i % 4 * 80, i / 16 * 60, 0, 255);
    c = texture3(RGBA8, 4, 4, 4, RT | SR, px, 16);
    target(t, NULL);
    use_sampler(0, LINEAR, CLAMP, D3D11_COMPARISON_NEVER);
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
    C(OMSetRenderTargets, 1, &v, NULL);
    viewport(0, 0, 4, 4);
    f4(0, 1, 1, 1, 1);
    USE_PS(ps_const);
    full();
    g = pull_3d(c, 4);
    for (int i = 0; i < 64; i++) WANT("slice", g[i], i / 16 == 1 ? ~0u : px[i]);
    return good("linear filter, drawing into a slice");
}
/* Shows the texel (x, y) of a texture at pixel (x, y) of a float target and reads that. */
static const float *load_with(ID3D11PixelShader *s, ID3D11ShaderResourceView *v, UINT w, UINT h)
{
    ID3D11Texture2D *t = texture(RGBA32F, w, h, RT);
    target(t, NULL);
    ps_srv(0, v);
    C(PSSetShader, s, NULL, 0);
    full();
    ps_srv(0, NULL);
    return pull(t, 0, w * 16, h);
}
static const float *load_all(ID3D11ShaderResourceView *v, UINT w, UINT h) { return load_with(mk_ps(SH(ps_load)), v, w, h); }
/* 2 different blocks b, in a texture of its own and in a texture with 2 layers and 2 mip levels, where each layer and level starts
 * with the other block. D3D11 functional specification 19.5.2: the error is below a constant of the format + 3% of the
 * distance between the two end points of the block, and 0, 1 and -1 are exact; BC6H and BC7 are bit exact. */
static void block_check(const char *name, DXGI_FORMAT f, const BYTE *b, UINT size, float want[2][16][4], float tol, float span[2][4])
{
    BYTE px[2][8 * 16];
    D3D11_SUBRESOURCE_DATA s[4];
    void *t;
    for (UINT k = 0; k < 2; k++) for (UINT i = 0; i < 8; i++) memcpy(px[k] + i * size, b + ((i + i / 4 + k) & 1) * size, size); /* 4 x 2 blocks */
    for (UINT i = 0; i < 4; i++) s[i] = (D3D11_SUBRESOURCE_DATA){ px[(i / 2 + i % 2) & 1], size * 4, 0 };
    t = texture(f, 16, 8, SR, .layers = 2, .mips = 2, .data = s);
    for (int i = 0; i < 5; i++) { /* 0: the texture of its own */
        UINT layer = i ? (UINT)(i - 1) / 2 : 0, mip = i ? (UINT)(i - 1) % 2 : 0, w = i && !mip ? 16 : 8, h = i && !mip ? 8 : 4;
        D3D11_SHADER_RESOURCE_VIEW_DESC d = { .Format = f, .ViewDimension = D3D11_SRV_DIMENSION_TEXTURE2DARRAY, .Texture2DArray = { mip, 1, layer, 1 } };
        const float *g = i ? load_with(mk_ps(SH(ps_load_slice)), srv(t, &d), w, h) : load_all(srv(texture_with(f, 8, 4, SR, b, size * 2), NULL), 8, 4);
        for (UINT y = 0; y < h; y++) for (UINT x = 0; x < w; x++) for (int k = 0; k < 4; k++) {
            UINT which = (x / 4 + y / 4 + layer + mip) & 1;
            float v = want[which][y % 4 * 4 + x % 4][k];
            bc_value(name, (int)mip, i ? (int)layer : -1, g[(y * w + x) * 4 + (UINT)k], v, v == 0 || fabsf(v) == 1 ? 0 : tol + (span ? 0.03f * span[which][k] : 0));
        }
    }
    bc_end(name, f == DXGI_FORMAT_BC7_UNORM ? BC_7 : f <= DXGI_FORMAT_BC3_UNORM_SRGB ? BC_COLOR : BC_ALPHA);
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
static void put(BYTE *b, int *at, UINT v, int bits) { for (int i = 0; i < bits; i++, ++*at) if (v >> i & 1) b[*at / 8] |= (BYTE)(1 << *at % 8); }
static int c_bc6h_bc7(void)
{
    static const int wt[16] = { 0, 4, 9, 13, 17, 21, 26, 30, 34, 38, 43, 47, 51, 55, 60, 64 };
    float w[2][16][4];
    BYTE b[2][16];
    bc_start();
    memset(b, 0, sizeof(b));
    for (int k = 0; k < 2; k++) { /* BC7 mode 6: RGBA with 7 bits and a common lowest bit per end point, 16 steps */
        const UINT e[2][4] = { { 5 + 40 * (UINT)k, 100, 127, 64 }, { 120, 3, 60, 127 - 30 * (UINT)k } };
        const UINT low[2] = { 1, (UINT)k };
        int at = 0;
        put(b[k], &at, 1 << 6, 7);
        for (int c = 0; c < 4; c++) for (int i = 0; i < 2; i++) put(b[k], &at, e[i][c], 7);
        for (int i = 0; i < 2; i++) put(b[k], &at, low[i], 1);
        for (int i = 0; i < 16; i++) {
            UINT ix = (UINT)(i * 5 + k) & (i ? 15 : 7);
            put(b[k], &at, ix, i ? 4 : 3); /* the top bit of the first index is not stored */
            for (int c = 0; c < 4; c++)
                w[k][i][c] = (float)(((UINT)(64 - wt[ix]) * (e[0][c] << 1 | low[0]) + (UINT)wt[ix] * (e[1][c] << 1 | low[1]) + 32) >> 6) / 255;
        }
    }
    block_check("BC7", DXGI_FORMAT_BC7_UNORM, b[0], 16, w, 0.1f / 255, NULL);
    for (int s = 0; s < 2; s++) { /* BC6H mode 11: one region, two end points with 10 bits, 16 steps */
        memset(b, 0, sizeof(b));
        for (int k = 0; k < 2; k++) {
            const int e[2][3] = { { 100, 1023 >> s, 300 }, { 480 - 200 * k, 200, s ? -400 : 0 } };
            int at = 0, q[2][3];
            put(b[k], &at, 3, 5);
            for (int i = 0; i < 2; i++) for (int c = 0; c < 3; c++) {
                int v = e[i][c], m = abs(v);
                put(b[k], &at, (UINT)v & 1023, 10);
                if (s) { m = !m ? 0 : m >= 511 ? 0x7fff : ((m << 15) + 0x4000) >> 9; q[i][c] = v < 0 ? -m : m; }
                else q[i][c] = !v ? 0 : v == 1023 ? 0xffff : ((v << 16) + 0x8000) >> 10;
            }
            for (int i = 0; i < 16; i++) {
                UINT ix = (UINT)(i * 7 + k) & (i ? 15 : 7);
                put(b[k], &at, ix, i ? 4 : 3);
                for (int c = 0; c < 3; c++) {
                    int v = ((64 - wt[ix]) * q[0][c] + wt[ix] * q[1][c] + 32) >> 6;
                    w[k][i][c] = half_float((UINT)(s ? (v < 0 ? (-v * 31 >> 5) | 0x8000 : v * 31 >> 5) : v * 31 >> 6));
                }
                w[k][i][3] = 1;
            }
        }
        const float *g = load_all(srv(texture_with(s ? DXGI_FORMAT_BC6H_SF16 : DXGI_FORMAT_BC6H_UF16, 8, 4, SR, b[0], 32), NULL), 8, 4);
        for (int i = 0; i < 128; i++) {
            float x = w[i % 32 / 16][i / 32 * 4 + i / 4 % 4][i % 4];
            ABOUT(s ? "BC6H signed" : "BC6H", g[i], x, fabsf(x) * 0.001f);
        }
    }
    return bc_result(); /* BC7 mode 6 */
}
/* Draws f[0] into a target of format f, compares the bytes, and reads the texel back in a shader. */
static int format_check(const char *name, DXGI_FORMAT f, UINT size, const float *in, const void *want, int tol, const float *back, float btol)
{
    ID3D11Texture2D *t = texture(f, 4, 4, RT | SR);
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
    const UINT p10 = 205 | 409 << 10 | 614 << 20 | 2u << 30, p8 = rgba(51, 102, 153, 204), p8b = rgba(153, 102, 51, 204);
    const UINT p11 = 0x400 | 0x380 << 11 | (UINT)0x1a0 << 22; /* 2, 0.5, 0.25: exponents 16, 14, 13 */
    const struct { const char *name; DXGI_FORMAT f; UINT size; const float *in; const void *want; int tol; float back[4], btol; } T[] = {
        { "RGBA8", RGBA8, 4, a, &p8, 0, { 0.2f, 0.4f, 0.6f, 0.8f }, 0.001f },
        { "RGBA8 sRGB", DXGI_FORMAT_R8G8B8A8_UNORM_SRGB, 4, a, &srgb8, 1, { 0.2f, 0.4f, 0.6f, 0.8f }, 0.006f },
        { "BGRA8", DXGI_FORMAT_B8G8R8A8_UNORM, 4, a, &p8b, 0, { 0.2f, 0.4f, 0.6f, 0.8f }, 0.001f },
        { "RGB10A2", DXGI_FORMAT_R10G10B10A2_UNORM, 4, a, &p10, 0, { 0.2004f, 0.3998f, 0.6002f, 0.6667f }, 0.001f },
        { "RGBA16", DXGI_FORMAT_R16G16B16A16_UNORM, 8, a, w16, 1, { 0.2f, 0.4f, 0.6f, 0.8f }, 0.0001f },
        { "RGBA16F", RGBA16F, 8, fb, h16, 0, { 2, 0.5f, 0.25f, 1 }, 0 },
        { "RG11B10F", DXGI_FORMAT_R11G11B10_FLOAT, 4, fb, &p11, 0, { 2, 0.5f, 0.25f, 1 }, 0 },
        { "RGBA32F", RGBA32F, 16, b, b, 0, { 2, 0.25f, 0.5f, 1 }, 0 },
        { "R32F", DXGI_FORMAT_R32_FLOAT, 4, b, b, 0, { 2, 0, 0, 1 }, 0 },
        { "RG8 signed", DXGI_FORMAT_R8G8_SNORM, 2, s, "\x7f\x81", 0, { 1, -1, 0, 1 }, 0 },
    };
    static const UINT ui[4] = { 7, 200, 100, 3 };
    static const int si[4] = { -5, 100, -128, 127 };
    const UINT pi10 = 7 | 200 << 10 | 100 << 20 | 3u << 30;
    const struct { const char *name; DXGI_FORMAT f; UINT size; const UINT *in; int sign; const void *want; } I[] = {
        { "RGBA32 uint", RGBA32UI, 16, ui, 0, ui }, { "RGBA8 uint", RGBA8UI, 4, ui, 0, "\x07\xc8\x64\x03" },
        { "RGBA8 sint", DXGI_FORMAT_R8G8B8A8_SINT, 4, (const UINT *)si, 1, "\xfb\x64\x80\x7f" }, { "R16 uint", DXGI_FORMAT_R16_UINT, 2, ui, 0, "\x07\0" },
        { "RGB10A2 uint", DXGI_FORMAT_R10G10B10A2_UINT, 4, ui, 0, &pi10 },
    };
    const UINT e9 = 0x100 | 0x80 << 9 | 0x40 << 18 | 17u << 27; /* shared exponent: 2, 1, 0.5 */
    const float *l;
    int r;
    for (int i = 0; i < 4; i++) srgb8 |= (UINT)lrintf(255 * (i < 3 ? srgb(a[i]) : a[i])) << 8 * i;
    for (UINT i = 0; i < N(T); i++) if ((r = format_check(T[i].name, T[i].f, T[i].size, T[i].in, T[i].want, T[i].tol, T[i].back, T[i].btol)) != PASS) return r;
    for (UINT i = 0; i < N(I); i++) {
        ID3D11Texture2D *t = texture(I[i].f, 4, 4, RT | SR), *o = texture(RGBA32UI, 4, 4, RT);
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
    l = load_all(srv(texture_with(DXGI_FORMAT_R9G9B9E5_SHAREDEXP, 1, 1, SR, &e9, 4), NULL), 1, 1);
    ABOUT("RGB9E5", l[0], 2, 0);
    ABOUT("RGB9E5", l[1], 1, 0);
    ABOUT("RGB9E5", l[2], 0.5, 0);
    return good("%d formats", (int)(N(T) + N(I)) + 1);
}
static int c_16bit_formats(void)
{
    static const float a[4] = { 1, 0, 1, 1 }, b[4] = { 0, 1, 0, 1 };
    static const struct { const char *name; DXGI_FORMAT f; WORD a, b; } T[3] = { { "B5G6R5", DXGI_FORMAT_B5G6R5_UNORM, 0xf81f, 0x07e0 },
        { "B5G5R5A1", DXGI_FORMAT_B5G5R5A1_UNORM, 0xfc1f, 0x83e0 }, { "B4G4R4A4", DXGI_FORMAT_B4G4R4A4_UNORM, 0xff0f, 0xf0f0 } };
    int r;
    for (int i = 0; i < 3; i++) {
        UINT s = 0;
        const UINT need = D3D11_FORMAT_SUPPORT_TEXTURE2D | D3D11_FORMAT_SUPPORT_SHADER_SAMPLE;
        if (FAILED(D(CheckFormatSupport, T[i].f, &s)) || (s & need) != need) return missing("%s: support 0x%x", T[i].name, s);
        if (!(s & D3D11_FORMAT_SUPPORT_RENDER_TARGET)) { /* 4444 need not be a target: sample only */
            const float *l = load_all(srv(texture_with(T[i].f, 1, 1, SR, &T[i].a, 2), NULL), 1, 1);
            for (int k = 0; k < 4; k++) ABOUT(T[i].name, l[k], a[k], 0);
            continue;
        }
        if ((r = format_check(T[i].name, T[i].f, 2, a, &T[i].a, 0, a, 0)) != PASS) return r;
        if ((r = format_check(T[i].name, T[i].f, 2, b, &T[i].b, 0, b, 0)) != PASS) return r;
    }
    return good("565, 5551, 4444");
}
static int c_xr_format(void) /* a format for display and copies only: it cannot be sampled */
{
    UINT px[16], s = 0;
    D3D11_TEXTURE2D_DESC d = { 4, 4, 1, 1, DXGI_FORMAT_R10G10B10_XR_BIAS_A2_UNORM, { 1, 0 }, D3D11_USAGE_DEFAULT, RT, 0, 0 };
    D3D11_SUBRESOURCE_DATA init = { px, 16, 0 };
    D3D11_BOX b = { 0, 0, 0, 2, 4, 1 };
    ID3D11Texture2D *t, *u;
    const UINT *g;
    HRESULT hr = D(CheckFormatSupport, d.Format, &s);
    for (UINT i = 0; i < 16; i++) px[i] = i * 0x01234567u;
    if (FAILED(hr) || !(s & D3D11_FORMAT_SUPPORT_TEXTURE2D)) return missing("support 0x%x, hr 0x%08lx", s, (unsigned long)hr);
    if (FAILED(hr = D(CreateTexture2D, &d, &init, &t))) return missing("CreateTexture2D 0x%08lx", (unsigned long)hr);
    own(t);
    OK(D(CreateTexture2D, &d, NULL, &u));
    own(u);
    GO(CopyResource, (ID3D11Resource *)u, (ID3D11Resource *)t);
    GO(CopySubresourceRegion, (ID3D11Resource *)u, 0, 2, 0, 0, (ID3D11Resource *)t, 0, &b);
    g = pull(u, 0, 16, 4);
    for (int i = 0; i < 16; i++) WANT("copied texel", g[i], px[i % 4 < 2 ? i : i - 2]);
    return good("created and copied");
}
static int c_depth_stencil(void)
{
    static const struct { const char *name; DXGI_FORMAT res, view, d, s; int stencil; } T[4] = {
        { "D16", DXGI_FORMAT_R16_TYPELESS, DXGI_FORMAT_D16_UNORM, DXGI_FORMAT_R16_UNORM, 0, 0 },
        { "D32F", DXGI_FORMAT_R32_TYPELESS, DXGI_FORMAT_D32_FLOAT, DXGI_FORMAT_R32_FLOAT, 0, 0 },
        { "D24S8", DXGI_FORMAT_R24G8_TYPELESS, DXGI_FORMAT_D24_UNORM_S8_UINT, DXGI_FORMAT_R24_UNORM_X8_TYPELESS, DXGI_FORMAT_X24_TYPELESS_G8_UINT, 1 },
        { "D32FS8", DXGI_FORMAT_R32G8X24_TYPELESS, DXGI_FORMAT_D32_FLOAT_S8X24_UINT, DXGI_FORMAT_R32_FLOAT_X8X24_TYPELESS, DXGI_FORMAT_X32_TYPELESS_G8X24_UINT, 1 } };
    for (int i = 0; i < 4; i++) {
        ID3D11Texture2D *z = texture(T[i].res, 8, 8, DS | SR), *t = texture(RGBA32F, 8, 8, RT);
        D3D11_DEPTH_STENCIL_VIEW_DESC vd = { .Format = T[i].view, .ViewDimension = D3D11_DSV_DIMENSION_TEXTURE2D };
        ID3D11DepthStencilView *v = dsv(z, &vd), *ro;
        D3D11_DEPTH_STENCIL_DESC d = { TRUE, D3D11_DEPTH_WRITE_MASK_ALL, D3D11_COMPARISON_LESS, T[i].stencil, 0xff, 0xff,
            { D3D11_STENCIL_OP_KEEP, D3D11_STENCIL_OP_KEEP, D3D11_STENCIL_OP_INCR_SAT, D3D11_COMPARISON_ALWAYS },
            { D3D11_STENCIL_OP_KEEP, D3D11_STENCIL_OP_KEEP, D3D11_STENCIL_OP_DECR, D3D11_COMPARISON_ALWAYS } };
        ID3D11DepthStencilState *s;
        const float *g;
        vd.Flags = D3D11_DSV_READ_ONLY_DEPTH | (T[i].stencil ? D3D11_DSV_READ_ONLY_STENCIL : 0);
        ro = dsv(z, &vd);
        C(ClearDepthStencilView, v, D3D11_CLEAR_DEPTH | (T[i].stencil ? D3D11_CLEAR_STENCIL : 0), 1, 5);
        OK(D(CreateDepthStencilState, &d, &s));
        C(OMSetDepthStencilState, own(s), 0);
        C(OMSetRenderTargets, 0, NULL, v);
        viewport(0, 0, 8, 8);
        C(PSSetShader, NULL, NULL, 0);
        for (int k = 0; k < 3; k++) { /* left: front faces, stencil + 1; right: back faces, stencil - 1; then one that is behind both */
            raster(.ccw = k == 1, .scissor = 1);
            scissor(k == 1 ? 4 : 0, 0, k ? 8 : 4, 8);
            f4(3, 0, 0, 0, k == 0 ? 0.25f : k == 1 ? 0.5f : 0.75f);
            full();
        }
        /* read depth and stencil in a shader while both are bound for a test */
        target(t, ro);
        ps_srv(0, srv_as(z, T[i].d));
        if (T[i].stencil) ps_srv(1, srv_as(z, T[i].s));
        USE_PS(ps_depth);
        raster(0);
        f4(3, 0, 0, 0, 0);
        d = (D3D11_DEPTH_STENCIL_DESC){ TRUE, D3D11_DEPTH_WRITE_MASK_ZERO, D3D11_COMPARISON_LESS, T[i].stencil, 0xff, 0,
            { D3D11_STENCIL_OP_KEEP, D3D11_STENCIL_OP_KEEP, D3D11_STENCIL_OP_KEEP, D3D11_COMPARISON_EQUAL },
            { D3D11_STENCIL_OP_KEEP, D3D11_STENCIL_OP_KEEP, D3D11_STENCIL_OP_KEEP, D3D11_COMPARISON_EQUAL } };
        OK(D(CreateDepthStencilState, &d, &s));
        C(OMSetDepthStencilState, own(s), 6);
        full();
        ps_srv(0, NULL);
        ps_srv(1, NULL);
        g = pull(t, 0, 128, 8);
        for (int k = 0; k < 64; k++, g += 4) {
            int left = k % 8 < 4;
            ABOUT(T[i].name, g[0], left ? 0.25 : T[i].stencil ? 0 : 0.5, 0.0001);
            WANT("stencil", g[1], left && T[i].stencil ? 6 : 0);
        }
        if (!T[i].stencil) continue;
        target(t, ro);
        ps_srv(0, srv_as(z, T[i].d));
        ps_srv(1, srv_as(z, T[i].s));
        C(OMSetDepthStencilState, s, 4);
        full();
        ps_srv(0, NULL);
        ps_srv(1, NULL);
        g = pull(t, 0, 128, 8);
        for (int k = 0; k < 64; k++, g += 4) {
            ABOUT(T[i].name, g[0], k % 8 < 4 ? 0 : 0.5, 0.0001);
            WANT("stencil of back faces", g[1], k % 8 < 4 ? 0 : 4);
        }
    }
    return good("4 formats, two-sided stencil, read-only views");
}
static ID3D11ShaderResourceView *two_depths(void) /* 2 x 1 texels: 0.2 and 0.8 */
{
    ID3D11Texture2D *z = texture(DXGI_FORMAT_R32_TYPELESS, 2, 1, DS | SR);
    D3D11_DEPTH_STENCIL_VIEW_DESC d = { .Format = DXGI_FORMAT_D32_FLOAT, .ViewDimension = D3D11_DSV_DIMENSION_TEXTURE2D };
    C(OMSetRenderTargets, 0, NULL, dsv(z, &d));
    depth_state(D3D11_COMPARISON_ALWAYS, 1);
    raster(.scissor = 1);
    viewport(0, 0, 2, 1);
    C(PSSetShader, NULL, NULL, 0);
    for (int i = 0; i < 2; i++) {
        scissor(i, 0, i + 1, 1);
        f4(3, 0, 0, 0, i ? 0.8f : 0.2f);
        full();
    }
    raster(0);
    C(OMSetDepthStencilState, NULL, 0);
    unbind_targets();
    return srv_as(z, DXGI_FORMAT_R32_FLOAT);
}
static int c_shadow_compare(void)
{
    ID3D11ShaderResourceView *z = two_depths();
    ID3D11Texture2D *t = texture(RGBA32F, 8, 1, RT);
    const float *g;
    target(t, NULL);
    ps_srv(0, z);
    use_sampler(1, D3D11_FILTER_COMPARISON_MIN_MAG_MIP_LINEAR, CLAMP, D3D11_COMPARISON_LESS_EQUAL);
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
static int c_multisample(void)
{
    static const UINT n[3] = { 2, 4, 8 };
    for (int i = 0; i < 3; i++) {
        UINT q = 0;
        ID3D11Texture2D *m, *t = texture(RGBA16F, 8, 8, RT), *o = texture(RGBA32F, 8, 8, RT);
        const float *g;
        const WORD *h;
        if (FAILED(D(CheckMultisampleQualityLevels, RGBA16F, n[i], &q)) || !q) {
            if (i) return bad("%u samples are required, but not offered", n[i]);
            continue;
        }
        m = texture(RGBA16F, 8, 8, RT | SR, .samples = n[i]);
        target(m, NULL);
        USE_PS(ps_sample);
        full();
        for (UINT s = 0; s < n[i]; s++) {
            target(o, NULL);
            ps_srv(0, srv(m, NULL));
            u4(0, s, 0, 0, 0);
            USE_PS(ps_read_sample);
            full();
            ps_srv(0, NULL);
            g = pull(o, 0, 128, 8);
            for (int k = 0; k < 64; k++) if (g[k * 4] != (float)s) return bad("%u samples: sample %u of pixel %d has %g", n[i], s, k, g[k * 4]);
        }
        GO(ResolveSubresource, (ID3D11Resource *)t, 0, (ID3D11Resource *)m, 0, RGBA16F);
        h = pull(t, 0, 64, 8);
        for (int k = 0; k < 64; k++) ABOUT("resolved", half_float(h[k * 4]), (n[i] - 1) / 2.0, 0.01);
    }
    return good("4 and 8 samples, a shader run per sample, resolve");
}
/* Reads the samples of a 4x target: got[sample][pixel][channel]. */
static float got[4][64][4];
static void read_samples(ID3D11Texture2D *m)
{
    for (UINT s = 0; s < 4; s++) {
        ID3D11Texture2D *o = texture(RGBA32F, 8, 8, RT);
        C(OMSetBlendState, NULL, NULL, ~0u);
        target(o, NULL);
        ps_srv(0, srv(m, NULL));
        u4(0, s, 0, 0, 0);
        USE_PS(ps_read_sample);
        full();
        ps_srv(0, NULL);
        memcpy(got[s], pull(o, 0, 128, 8), sizeof(got[s]));
    }
}
static int c_coverage(void)
{
    static const float tri[3][2] = { { -1, 1 }, { 0.93f, 0.71f }, { -0.77f, -1 } };
    static const D3D11_INPUT_ELEMENT_DESC pos = { "POS", 0, DXGI_FORMAT_R32G32_FLOAT, 0, 0, D3D11_INPUT_PER_VERTEX_DATA, 0 };
    static const float x[4] = { -2 / 128.0f, 6 / 128.0f, -6 / 128.0f, 2 / 128.0f }; /* the standard pattern, in widths of the target */
    ID3D11Texture2D *m = texture(RGBA16F, 8, 8, RT | SR, .samples = 4);
    D3D11_BLEND_DESC a2c = { TRUE, FALSE, { { FALSE, D3D11_BLEND_ONE, D3D11_BLEND_ZERO, D3D11_BLEND_OP_ADD, D3D11_BLEND_ONE, D3D11_BLEND_ZERO, D3D11_BLEND_OP_ADD, 15 } } };
    int partial = 0;
    f4(0, 1, 1, 1, 1);
    USE_PS(ps_const);
    target(m, NULL);
    C(OMSetBlendState, NULL, NULL, 5);
    full();
    read_samples(m);
    for (int s = 0; s < 4; s++) for (int i = 0; i < 64; i++) ABOUT("sample mask 5", got[s][i][0], s % 2 == 0, 0);
    target(m, NULL);
    USE_PS(ps_mask);
    u4(0, 10, 0, 0, 0);
    full();
    read_samples(m);
    for (int s = 0; s < 4; s++) for (int i = 0; i < 64; i++) ABOUT("SV_Coverage output 10", got[s][i][0], s % 2, 0);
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
    C(OMSetBlendState, NULL, NULL, ~0u);
    target(m, NULL);
    raster(0);
    set_vb(0, buffer(sizeof(tri), D3D11_BIND_VERTEX_BUFFER, tri, 0, 0), 8, 0);
    C(IASetInputLayout, mk_layout(&pos, 1, SH(vs_pos)));
    USE_VS(vs_pos);
    USE_PS(ps_coverage);
    GO(Draw, 3, 0);
    read_samples(m);
    for (int i = 0; i < 64; i++) {
        UINT mask = 0;
        for (int s = 0; s < 4; s++) if (got[s][i][0] != 0) mask |= 1u << s;
        for (int s = 0; s < 4; s++) if (mask >> s & 1) WANT("SV_Coverage input", got[s][i][0], mask);
        partial += mask && mask != 15;
    }
    if (!partial) return bad("no partly covered pixel");
    target(m, NULL);
    USE_VS(vs_eval);
    USE_PS(ps_eval);
    GO(Draw, 3, 0);
    read_samples(m);
    for (int i = 0; i < 64; i++) {
        float c = ((float)(i % 8) + 0.5f) / 8;
        ABOUT("interpolation at the centre", got[0][i][0], c, 0.001);
        ABOUT("EvaluateAttributeAtSample(0)", got[0][i][1], c + x[0], 0.001);
        ABOUT("EvaluateAttributeAtSample(3)", got[0][i][2], c + x[3], 0.001);
    }
    return good("masks, alpha to coverage, SV_Coverage, evaluation at samples");
}

/* ================================================================ checks: rasterizer, output merger, sampling */
static int c_blending(void)
{
    static const float dst[4] = { 0.2f, 0.4f, 0.6f, 0.8f }, src[4] = { 0.6f, 0.2f, 0.8f, 0.4f }, s1[4] = { 0.5f, 0.25f, 1, 0 };
    static const float factor[4] = { 0.1f, 0.2f, 0.3f, 0.5f };
    D3D11_BLEND_DESC d = { .RenderTarget = { { TRUE, D3D11_BLEND_SRC_ALPHA, D3D11_BLEND_INV_SRC_ALPHA, D3D11_BLEND_OP_ADD,
                                               D3D11_BLEND_ONE, D3D11_BLEND_ONE, D3D11_BLEND_OP_MAX, 15 } } };
    for (int k = 0; k < 4; k++) {
        ID3D11Texture2D *t = texture(RGBA8, 4, 4, RT);
        ID3D11RenderTargetView *v = target(t, NULL);
        UINT want = 0;
        const UINT *g;
        C(ClearRenderTargetView, v, dst);
        if (k == 1) { d.RenderTarget[0].SrcBlend = D3D11_BLEND_BLEND_FACTOR; d.RenderTarget[0].DestBlend = D3D11_BLEND_ONE; d.RenderTarget[0].BlendOp = D3D11_BLEND_OP_REV_SUBTRACT; }
        if (k == 2) { d.RenderTarget[0].SrcBlend = D3D11_BLEND_ZERO; d.RenderTarget[0].DestBlend = D3D11_BLEND_SRC_COLOR; d.RenderTarget[0].BlendOp = D3D11_BLEND_OP_ADD; }
        if (k == 3) { d.RenderTarget[0].SrcBlend = D3D11_BLEND_SRC1_COLOR; d.RenderTarget[0].DestBlend = D3D11_BLEND_INV_SRC1_COLOR; }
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
static int c_eight_targets(void)
{
    ID3D11Texture2D *t[8];
    ID3D11RenderTargetView *v[8];
    D3D11_BLEND_DESC d = { .IndependentBlendEnable = TRUE };
    static const float half[4] = { 0.2f, 0.2f, 0.2f, 0.2f };
    for (int i = 0; i < 8; i++) {
        t[i] = texture(RGBA8, 4, 4, RT);
        v[i] = target(t[i], NULL);
        C(ClearRenderTargetView, v[i], half);
        d.RenderTarget[i] = (D3D11_RENDER_TARGET_BLEND_DESC){ i == 3 || i == 6, D3D11_BLEND_ONE, D3D11_BLEND_ONE, D3D11_BLEND_OP_ADD,
            D3D11_BLEND_ONE, D3D11_BLEND_ONE, D3D11_BLEND_OP_ADD, (UINT8)(i == 3 ? 15 : (i * 3 + 1) & 15) };
    }
    C(OMSetRenderTargets, 8, v, NULL);
    blend_state(&d, ~0u, NULL);
    USE_PS(ps_eight);
    full();
    for (UINT i = 0; i < 8; i++) {
        const UINT *g = pull(t[i], 0, 16, 4), c[4] = { i + 1, i * 2 + 1, 200 - i, 128 };
        UINT want = 0;
        for (int k = 0; k < 4; k++)
            want |= (!(d.RenderTarget[i].RenderTargetWriteMask >> k & 1) ? 51 : d.RenderTarget[i].BlendEnable ? c[k] + 51 : c[k]) << 8 * k;
        for (int k = 0; k < 16; k++) COLOR("target", g[k], want, 0);
    }
    return good("8 targets, write masks and blending per target");
}
static int c_rasterizer(void)
{
    ID3D11Texture2D *t = texture(RGBA8, 8, 8, RT), *z = texture(DXGI_FORMAT_R16_TYPELESS, 8, 8, DS);
    D3D11_DEPTH_STENCIL_VIEW_DESC vd = { .Format = DXGI_FORMAT_D16_UNORM, .ViewDimension = D3D11_DSV_DIMENSION_TEXTURE2D };
    ID3D11DepthStencilView *v = dsv(z, &vd);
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
    raster(.cull = D3D11_CULL_FRONT);
    full();
    raster(.cull = D3D11_CULL_BACK, .ccw = 1);
    full();
    g = pull(t, 0, 32, 8);
    for (int i = 0; i < 64; i++) WANT("culling", g[i], 0);
    raster(.fill = D3D11_FILL_WIREFRAME);
    viewport(1.5f, 1.5f, 4, 4); /* two edges on pixel centres, the third one outside */
    full();
    g = pull(t, 0, 32, 8);
    for (int i = 0; i < 64; i++) n += g[i] != 0;
    if (n < 7 || n > 10 || g[3 * 8 + 3]) return bad("wireframe: %d of 64 pixels, inside %08x", n, g[3 * 8 + 3]);
    /* depth bias in units of the 16 bit format, depth clip */
    target(t, v);
    C(ClearDepthStencilView, v, D3D11_CLEAR_DEPTH, 1, 0);
    depth_state(D3D11_COMPARISON_LESS, 1);
    raster(.bias = 6554);
    f4(3, 0, 0, 0, 0.5f);
    full();
    unbind_targets();
    h = pull(z, 0, 16, 8);
    for (int i = 0; i < 64; i++) ABOUT("depth bias", h[i] / 65535.0, 0.6, 0.0002);
    C(OMSetDepthStencilState, NULL, 0);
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
    depth_state(D3D11_COMPARISON_GREATER, 1);
    f4(0, 1, 1, 1, 1);
    f4(3, 0, 0, 0, 0.5f); /* the shader raises it to 1 on the right */
    USE_PS(ps_dge);
    full();
    g = pull(t, 0, 32, 8);
    for (int i = 0; i < 64; i++) WANT("SV_DepthGreaterEqual", g[i], i % 8 < 4 ? 0 : ~0u);
    return good("scissor, culling, wireframe, bias, clip and cull distances, SV_DepthGreaterEqual");
}
static int c_samplers(void)
{
    static const UINT px[4] = { 0xff000010, 0xff000020, 0xff000030, 0xff000040 };
    static const float border[4] = { 0.4f, 0.2f, 0, 1 };
    static const struct { D3D11_TEXTURE_ADDRESS_MODE m; const char *name; float u[4]; int want[4]; } T[5] = { /* 0 to 3: texel, 4: border */
        { D3D11_TEXTURE_ADDRESS_WRAP, "wrap", { 1.125f, -0.125f, 2.4f, -1.9f }, { 0, 3, 1, 0 } },
        { D3D11_TEXTURE_ADDRESS_MIRROR, "mirror", { 1.125f, -0.125f, 1.9f, -1.125f }, { 3, 0, 0, 3 } },
        { D3D11_TEXTURE_ADDRESS_CLAMP, "clamp", { 1.125f, -0.125f, 9, 0.4f }, { 3, 0, 3, 1 } },
        { D3D11_TEXTURE_ADDRESS_BORDER, "border", { 1.125f, -0.125f, 0.6f, 9 }, { 4, 4, 2, 4 } },
        { D3D11_TEXTURE_ADDRESS_MIRROR_ONCE, "mirror once", { 1.125f, -0.4f, -3, -0.9f }, { 3, 1, 3, 3 } } };
    ID3D11Texture2D *t = texture(RGBA8, 4, 1, RT), *m;
    ID3D11ShaderResourceView *v = srv(texture_with(RGBA8, 4, 1, SR, px, 16), NULL);
    D3D11_SUBRESOURCE_DATA s[7];
    static UINT level_px[7][4096];
    const UINT *g;
    for (UINT k = 0; k < 5; k++) {
        ID3D11SamplerState *a = mk_sampler(POINT_, T[k].m, D3D11_COMPARISON_NEVER, border);
        target(t, NULL);
        ps_srv(0, v);
        C(PSSetSamplers, 0, 1, &a);
        for (int i = 0; i < 4; i++) f4(i, T[k].u[i], 0.5f, 0, 0);
        USE_PS(ps_at);
        full();
        g = pull(t, 0, 16, 1);
        for (int i = 0; i < 4; i++) COLOR(T[k].name, g[i], T[k].want[i] == 4 ? rgba(102, 51, 0, 255) : px[T[k].want[i]], 0);
    }
    /* 16 texels along x, 1 along y: a trilinear filter takes level 4, an anisotropic one a finer level */
    for (UINT l = 0; l < 7; l++) {
        for (int i = 0; i < 4096; i++) level_px[l][i] = rgba(l * 40, 0, 0, 255);
        s[l] = (D3D11_SUBRESOURCE_DATA){ level_px[l], 4 * (64u >> l), 0 };
    }
    m = texture(RGBA8, 64, 64, SR, .mips = 7, .data = s);
    for (int k = 0; k < 2; k++) {
        target(t, NULL);
        ps_srv(0, srv(m, NULL));
        use_sampler(0, k ? D3D11_FILTER_ANISOTROPIC : LINEAR, D3D11_TEXTURE_ADDRESS_WRAP, D3D11_COMPARISON_NEVER);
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
    static const float want[4][4] = { { 21, 22, 12, 11 }, { 121, 122, 112, 111 }, { 30, 31, 21, 20 }, { 0, 1, 1, 0 } };
    float px[16][2];
    ID3D11ShaderResourceView *z = two_depths();
    ID3D11Texture2D *t = texture(RGBA32F, 4, 1, RT);
    const float *g;
    for (int i = 0; i < 16; i++) { px[i][0] = (float)(i % 4 + i / 4 * 10); px[i][1] = px[i][0] + 100; }
    target(t, NULL);
    ps_srv(0, srv(texture_with(DXGI_FORMAT_R32G32_FLOAT, 4, 4, SR, px, 32), NULL));
    ps_srv(1, z);
    use_sampler(0, POINT_, CLAMP, D3D11_COMPARISON_NEVER);
    use_sampler(1, D3D11_FILTER_COMPARISON_MIN_MAG_MIP_POINT, CLAMP, D3D11_COMPARISON_LESS_EQUAL);
    f4(0, 0.5f, 0, 0, 0);
    USE_PS(ps_gather);
    full();
    g = pull(t, 0, 64, 1);
    for (int i = 0; i < 16; i++) ABOUT(i < 4 ? "red" : i < 8 ? "green" : i < 12 ? "offset" : "comparison", g[i], want[i / 4][i % 4], 0);
    return good("red, green, offset, comparison");
}
static int c_mipmaps(void)
{
    static const UINT q[4] = { 0xff000000, 0xff0000ff, 0xff00ff00, 0xffff8040 };
    const UINT avg = rgba((255 + 64 + 2) / 4, (255 + 128 + 2) / 4, 64, 255);
    UINT px[64];
    ID3D11Texture2D *m = texture(RGBA8, 8, 8, RT | SR, .mips = 4, .misc = D3D11_RESOURCE_MISC_GENERATE_MIPS);
    ID3D11Texture2D *t = texture(RGBA8, 8, 8, RT);
    D3D11_SHADER_RESOURCE_VIEW_DESC d = { .Format = RGBA8, .ViewDimension = D3D11_SRV_DIMENSION_TEXTURE2D, .Texture2D = { 2, 2 } };
    ID3D11ShaderResourceView *v = srv(m, NULL);
    const UINT *g;
    for (int i = 0; i < 64; i++) px[i] = q[i / 32 * 2 + i % 8 / 4];
    C(UpdateSubresource, (ID3D11Resource *)m, 0, NULL, px, 32, 0);
    GO(GenerateMips, v);
    g = pull(m, 2, 8, 2);
    for (int i = 0; i < 4; i++) COLOR("level 2", g[i], q[i], 1);
    g = pull(m, 3, 4, 1);
    COLOR("level 3", g[0], avg, 2);
    use_sampler(0, POINT_, CLAMP, D3D11_COMPARISON_NEVER);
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
/* The next check, PREDICATION, UAV ONLY DRAW and FORCED SAMPLES know one wrong result that is not a fault of the driver:
 * DXVK takes the call and leaves it out. Exactly that result is shown as not offered; every other wrong result fails. */
static int c_min_lod(void)
{
    static const UINT level[3] = { 0xff0000ff, 0xff00ff00, 0xffff0000 };
    UINT px[16];
    ID3D11Texture2D *m = texture(RGBA8, 4, 4, RT | SR, .mips = 3, .misc = D3D11_RESOURCE_MISC_RESOURCE_CLAMP | D3D11_RESOURCE_MISC_GENERATE_MIPS);
    ID3D11Texture2D *t = texture(RGBA8, 4, 1, RT);
    const UINT *g;
    for (UINT l = 0; l < 3; l++) {
        for (int i = 0; i < 16; i++) px[i] = level[l];
        C(UpdateSubresource, (ID3D11Resource *)m, l, NULL, px, 16, 0);
    }
    C(SetResourceMinLOD, (ID3D11Resource *)m, 1);
    target(t, NULL);
    use_sampler(0, POINT_, CLAMP, D3D11_COMPARISON_NEVER);
    ps_srv(0, srv(m, NULL));
    for (int i = 0; i < 4; i++) f4(i, 0.5f, 0.5f, (float)(i < 2 ? 0 : i - 1), 0); /* levels 0, 0, 1 and 2 */
    USE_PS(ps_at);
    full();
    g = pull(t, 0, 16, 1);
    WANT("level 2", g[3], level[2]);
    WANT("level 1", g[2], level[1]);
    if (g[0] == level[0]) return missing("SetResourceMinLOD is accepted, but ignored (a stub in DXVK)");
    WANT("level 0 with the smallest level 1", g[0], level[1]);
    return good("SetResourceMinLOD");
}
static int c_max_sizes(void)
{
    static BYTE px[16384];
    static const float one[4] = { 1, 1, 1, 1 };
    ID3D11Texture2D *o = texture(RGBA8, 1, 1, RT), *t;
    const BYTE *b;
    px[16383] = 200;
    for (int k = 0; k < 6; k++) { /* wide, high, 1D, 3D wide, 3D deep, 2048 layers */
        const char *const name[6] = { "16384 wide", "16384 high", "16384 1D", "2048 wide 3D", "2048 deep 3D", "2048 layers" };
        target(o, NULL);
        u4(0, 0, 0, 0, 0);
        switch (k) {
        case 0: ps_srv(0, srv(texture_with(DXGI_FORMAT_R8_UNORM, 16384, 1, SR, px, 16384), NULL)); p.u[0][0] = 16383; USE_PS(ps_last); break;
        case 1: ps_srv(0, srv(texture_with(DXGI_FORMAT_R8_UNORM, 1, 16384, SR, px, 1), NULL)); p.u[0][1] = 16383; USE_PS(ps_last); break;
        case 2: ps_srv(0, srv(texture1(DXGI_FORMAT_R8_UNORM, 16384, px), NULL)); p.u[0][0] = 16383; USE_PS(ps_last_1d); break;
        case 3: ps_srv(1, srv(texture3(DXGI_FORMAT_R8_UNORM, 2048, 1, 1, SR, px + 14336, 2048), NULL)); p.u[0][0] = 2047; USE_PS(ps_last_3d); break;
        case 4: ps_srv(1, srv(texture3(DXGI_FORMAT_R8_UNORM, 1, 1, 2048, SR, px + 14336, 1), NULL)); p.u[0][2] = 2047; USE_PS(ps_last_3d); break;
        default: {
            D3D11_RENDER_TARGET_VIEW_DESC rd = { .Format = DXGI_FORMAT_R8_UNORM, .ViewDimension = D3D11_RTV_DIMENSION_TEXTURE2DARRAY, .Texture2DArray = { 0, 2047, 1 } };
            D3D11_SHADER_RESOURCE_VIEW_DESC sd = { .Format = DXGI_FORMAT_R8_UNORM, .ViewDimension = D3D11_SRV_DIMENSION_TEXTURE2DARRAY, .Texture2DArray = { 0, 1, 2047, 1 } };
            const float c[4] = { 200 / 255.0f, 0, 0, 0 };
            t = texture(DXGI_FORMAT_R8_UNORM, 1, 1, RT | SR, .layers = 2048);
            C(ClearRenderTargetView, rtv(t, &rd), c);
            ps_srv(0, srv(t, &sd));
            use_sampler(0, POINT_, CLAMP, D3D11_COMPARISON_NEVER);
            USE_PS(ps_array);
        } }
        full();
        COLOR(name[k], *(UINT *)pull(o, 0, 4, 1), rgba(200, 0, 0, k == 6 ? 0 : 255), 0);
        ps_srv(0, NULL);
        ps_srv(1, NULL);
    }
    t = texture(DXGI_FORMAT_R8_UNORM, 16384, 1, RT);
    target(t, NULL);
    viewport(16380, 0, 4, 1);
    memcpy(p.f[0], one, 16);
    USE_PS(ps_const);
    full();
    b = pull(t, 0, 16384, 1);
    WANT("target 16384 wide, pixel 16379", b[16379], 0);
    WANT("target 16384 wide, pixel 16383", b[16383], 255);
    return good("16384 2D and 1D, 2048 3D and layers");
}
static int c_queries(void)
{
    ID3D11Texture2D *t = texture(RGBA8, 32, 32, RT);
    ID3D11Query *occ = query(D3D11_QUERY_OCCLUSION), *stat = query(D3D11_QUERY_PIPELINE_STATISTICS), *ev = query(D3D11_QUERY_EVENT);
    ID3D11Query *dj = query(D3D11_QUERY_TIMESTAMP_DISJOINT), *t0 = query(D3D11_QUERY_TIMESTAMP), *t1 = query(D3D11_QUERY_TIMESTAMP);
    D3D11_QUERY_DATA_PIPELINE_STATISTICS s;
    D3D11_QUERY_DATA_TIMESTAMP_DISJOINT j;
    UINT64 n = 0, a = 0, b = 0;
    BOOL done = FALSE;
    f4(0, 1, 1, 1, 1);
    USE_PS(ps_const);
    target(t, NULL);
    raster(.scissor = 1);
    scissor(3, 4, 13, 14);
    C(Begin, (ID3D11Asynchronous *)dj);
    C(End, (ID3D11Asynchronous *)t0);
    C(Begin, (ID3D11Asynchronous *)occ);
    full();
    C(End, (ID3D11Asynchronous *)occ);
    C(Begin, (ID3D11Asynchronous *)stat); /* one after the other; c_nested_queries has both at once */
    full();
    C(End, (ID3D11Asynchronous *)stat);
    C(End, (ID3D11Asynchronous *)t1);
    C(End, (ID3D11Asynchronous *)dj);
    C(End, (ID3D11Asynchronous *)ev);
    answer(ev, &done, sizeof(done));
    WANT("event", done, TRUE);
    answer(occ, &n, sizeof(n));
    WANT("occlusion", n, 100);
    answer(stat, &s, sizeof(s));
    WANT("IAVertices", s.IAVertices, 3);
    WANT("IAPrimitives", s.IAPrimitives, 1);
    if (s.VSInvocations < 1 || s.PSInvocations < 100) return bad("%u vertex and %u pixel shader runs", (UINT)s.VSInvocations, (UINT)s.PSInvocations);
    answer(dj, &j, sizeof(j));
    answer(t0, &a, sizeof(a));
    answer(t1, &b, sizeof(b));
    if (!j.Frequency || (!j.Disjoint && b < a)) return bad("timestamps %llu to %llu at %llu Hz", a, b, j.Frequency);
    return good("occlusion, statistics, timestamps, event");
}
/* PanVK does not count both at once: KNOWN_LIMIT on a Mali GPU, a FAIL everywhere else. */
static int c_nested_queries(void)
{
    ID3D11Query *occ = query(D3D11_QUERY_OCCLUSION), *stat = query(D3D11_QUERY_PIPELINE_STATISTICS);
    D3D11_QUERY_DATA_PIPELINE_STATISTICS s;
    UINT64 n = 0;
    f4(0, 1, 1, 1, 1);
    USE_PS(ps_const);
    target(texture(RGBA8, 32, 32, RT), NULL);
    C(Begin, (ID3D11Asynchronous *)occ);
    C(Begin, (ID3D11Asynchronous *)stat);
    full();
    C(End, (ID3D11Asynchronous *)stat);
    C(End, (ID3D11Asynchronous *)occ);
    answer(occ, &n, sizeof(n));
    answer(stat, &s, sizeof(s));
    if (n == 1024 && s.IAVertices == 3 && s.IAPrimitives == 1 && s.PSInvocations >= 1024) return good("statistics inside an occlusion query");
    return say(strstr(gpu_name, "Mali") ? KNOWN_LIMIT : FAIL, "statistics inside an occlusion query count wrong: %u samples for 1024, %u vertices for 3, %u pixel shader runs for 1024",
               (UINT)n, (UINT)s.IAVertices, (UINT)s.PSInvocations);
}
static int c_predication(void) /* a predicate that is false: the draw is left out for the value FALSE and made for TRUE */
{
    D3D11_QUERY_DESC pd = { D3D11_QUERY_OCCLUSION_PREDICATE, 0 }; /* without the flag for a hint: guaranteed */
    ID3D11Texture2D *t = texture(RGBA8, 32, 32, RT);
    ID3D11Predicate *pr;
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
    C(Begin, (ID3D11Asynchronous *)pr);
    full();
    C(End, (ID3D11Asynchronous *)pr);
    answer(pr, &any, sizeof(any));
    WANT("occlusion predicate", any, FALSE);
    scissor(0, 0, 32, 16);
    C(SetPredication, pr, TRUE);
    full();
    scissor(0, 16, 32, 32);
    C(SetPredication, pr, FALSE);
    full();
    C(SetPredication, NULL, FALSE);
    g = pull(t, 0, 128, 32);
    for (int i = 0; i < 1024; i++) n += g[i] == ~0u;
    if (n == 1024) return missing("SetPredication is ignored: a stub in DXVK, not the driver");
    for (int i = 0; i < 1024; i++) WANT("predicated draw", g[i], i < 512 ? ~0u : 0);
    return good("draw made and draw left out");
}

/* ================================================================ checks: runtime features and 11_1 */
static struct { ID3D11DeviceContext *c; ID3D11CommandList *l; ID3D11RenderTargetView *v; ID3D11VertexShader *vs; ID3D11PixelShader *ps;
                ID3D11RasterizerState *r; ID3D11Buffer *b; HRESULT hr; } job[2];
static DWORD WINAPI record(void *arg) /* on its own thread: one half of the target in its own colour */
{
    int k = (int)(INT_PTR)arg;
    ID3D11DeviceContext *c = job[k].c;
    D3D11_MAPPED_SUBRESOURCE m;
    D3D11_VIEWPORT v = { 0, 0, 8, 8, 0, 1 };
    D3D11_RECT r = { k * 4, 0, k * 4 + 4, 8 };
    ID3D11DeviceContext_OMSetRenderTargets(c, 1, &job[k].v, NULL);
    ID3D11DeviceContext_RSSetViewports(c, 1, &v);
    ID3D11DeviceContext_RSSetScissorRects(c, 1, &r);
    ID3D11DeviceContext_RSSetState(c, job[k].r);
    ID3D11DeviceContext_IASetPrimitiveTopology(c, D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
    ID3D11DeviceContext_VSSetShader(c, job[k].vs, NULL, 0);
    ID3D11DeviceContext_PSSetShader(c, job[k].ps, NULL, 0);
    for (int i = 0; i < 2; i++) { /* the second Map of a dynamic buffer gets new memory: the first draw keeps its value */
        float *f;
        job[k].hr = ID3D11DeviceContext_Map(c, (ID3D11Resource *)job[k].b, 0, D3D11_MAP_WRITE_DISCARD, 0, &m);
        if (FAILED(job[k].hr)) return 0;
        memset(m.pData, 0, sizeof(p));
        f = m.pData;
        f[0] = k ? 0.2f : 0.4f;
        f[1] = i ? 0 : 1;
        f[3] = 1;
        ID3D11DeviceContext_Unmap(c, (ID3D11Resource *)job[k].b, 0);
        ID3D11DeviceContext_VSSetConstantBuffers(c, 0, 1, &job[k].b);
        ID3D11DeviceContext_PSSetConstantBuffers(c, 0, 1, &job[k].b);
        if (i) { r.top = 4; ID3D11DeviceContext_RSSetScissorRects(c, 1, &r); }
        if (!no_draw) ID3D11DeviceContext_Draw(c, 3, 0);
    }
    job[k].hr = ID3D11DeviceContext_FinishCommandList(c, FALSE, &job[k].l);
    return 0;
}
static int c_deferred(void)
{
    ID3D11Texture2D *t = texture(RGBA8, 8, 8, RT);
    ID3D11RenderTargetView *v = target(t, NULL), *now_bound = NULL;
    D3D11_RASTERIZER_DESC rd = { D3D11_FILL_SOLID, D3D11_CULL_NONE, .DepthClipEnable = TRUE, .ScissorEnable = TRUE };
    HANDLE h[2];
    const UINT *g;
    for (int k = 0; k < 2; k++) {
        D3D11_BUFFER_DESC bd = { sizeof(p), D3D11_USAGE_DYNAMIC, D3D11_BIND_CONSTANT_BUFFER, D3D11_CPU_ACCESS_WRITE, 0, 0 };
        OK(D(CreateDeferredContext, 0, &job[k].c));
        own(job[k].c);
        OK(D(CreateBuffer, &bd, NULL, &job[k].b));
        own(job[k].b);
        OK(D(CreateRasterizerState, &rd, &job[k].r));
        own(job[k].r);
        job[k].v = v;
        job[k].vs = mk_vs(SH(vs_full));
        job[k].ps = mk_ps(SH(ps_const));
        job[k].l = NULL;
        h[k] = CreateThread(NULL, 0, record, (void *)(INT_PTR)k, 0, NULL);
        if (!h[k]) die("CreateThread", HRESULT_FROM_WIN32(GetLastError()));
    }
    WaitForMultipleObjects(2, h, TRUE, INFINITE);
    for (int k = 0; k < 2; k++) {
        CloseHandle(h[k]);
        if (FAILED(job[k].hr)) return bad("recording failed: 0x%08lx", (unsigned long)job[k].hr);
        C(ExecuteCommandList, own(job[k].l), TRUE);
    }
    C(OMGetRenderTargets, 1, &now_bound, NULL); /* TRUE: the state of the immediate context comes back */
    if (now_bound) ID3D11RenderTargetView_Release(now_bound);
    if (now_bound != v) return bad("state not restored after ExecuteCommandList");
    g = pull(t, 0, 32, 8);
    for (int i = 0; i < 64; i++) COLOR("command list", g[i], rgba(i % 8 < 4 ? 102 : 51, i < 32 ? 255 : 0, 0, 255), 0);
    return good("2 lists, recorded on 2 threads");
}
static int c_dynamic_linking(void)
{
    static const char *const name[2] = { "ColorA", "ColorB" };
    static const UINT want[2] = { 0xff0033ff, 0xffff9900 };
    ID3D11ClassLinkage *l;
    ID3D11PixelShader *s;
    HRESULT hr;
    if (FAILED(hr = D(CreateClassLinkage, &l))) return missing("CreateClassLinkage 0x%08lx", (unsigned long)hr);
    own(l);
    if (FAILED(hr = D(CreatePixelShader, SH(ps_iface), l, &s))) return missing("shader with an interface 0x%08lx", (unsigned long)hr);
    own(s);
    for (int k = 0; k < 2; k++) {
        ID3D11Texture2D *t = texture(RGBA8, 4, 4, RT);
        ID3D11ClassInstance *i;
        const UINT *g;
        if (FAILED(hr = ID3D11ClassLinkage_CreateClassInstance(l, name[k], 0, 0, 0, 0, &i))) return missing("CreateClassInstance 0x%08lx", (unsigned long)hr);
        own(i);
        target(t, NULL);
        send_p();
        USE_VS(vs_full);
        C(PSSetShader, s, &i, 1);
        GO(Draw, 3, 0);
        g = pull(t, 0, 16, 4);
        for (int n = 0; n < 16; n++) COLOR(name[k], g[n], want[k], 0);
    }
    return good("2 classes in one interface slot");
}
static UINT logic(int op, UINT s, UINT d)
{
    switch (op) {
    case D3D11_LOGIC_OP_CLEAR: return 0;
    case D3D11_LOGIC_OP_SET: return ~0u;
    case D3D11_LOGIC_OP_COPY: return s;
    case D3D11_LOGIC_OP_COPY_INVERTED: return ~s;
    case D3D11_LOGIC_OP_NOOP: return d;
    case D3D11_LOGIC_OP_INVERT: return ~d;
    case D3D11_LOGIC_OP_AND: return s & d;
    case D3D11_LOGIC_OP_NAND: return ~(s & d);
    case D3D11_LOGIC_OP_OR: return s | d;
    case D3D11_LOGIC_OP_NOR: return ~(s | d);
    case D3D11_LOGIC_OP_XOR: return s ^ d;
    case D3D11_LOGIC_OP_EQUIV: return ~(s ^ d);
    case D3D11_LOGIC_OP_AND_REVERSE: return s & ~d;
    case D3D11_LOGIC_OP_AND_INVERTED: return ~s & d;
    case D3D11_LOGIC_OP_OR_REVERSE: return s | ~d;
    default: return ~s | d;
    }
}
static int c_logic_ops(void)
{
    if (!opt.OutputMergerLogicOp) return missing("OutputMergerLogicOp is 0");
    for (int op = 0; op < 16; op++) {
        ID3D11Texture2D *t = texture(RGBA8UI, 4, 4, RT);
        D3D11_BLEND_DESC1 d = { .RenderTarget = { { .LogicOpEnable = TRUE, .LogicOp = (D3D11_LOGIC_OP)op, .RenderTargetWriteMask = 15,
            .SrcBlend = D3D11_BLEND_ONE, .DestBlend = D3D11_BLEND_ZERO, .BlendOp = D3D11_BLEND_OP_ADD,
            .SrcBlendAlpha = D3D11_BLEND_ONE, .DestBlendAlpha = D3D11_BLEND_ZERO, .BlendOpAlpha = D3D11_BLEND_OP_ADD } } };
        ID3D11BlendState1 *b;
        const UINT *g;
        target(t, NULL);
        USE_PS(ps_uint);
        u4(0, 0x0f, 0x33, 0x55, 0xc3);
        full();
        OK(D(CreateBlendState1, &d, &b));
        C(OMSetBlendState, (ID3D11BlendState *)own(b), NULL, ~0u);
        u4(0, 0x35, 0x5a, 0x0f, 0x81);
        full();
        C(OMSetBlendState, NULL, NULL, ~0u);
        g = pull(t, 0, 16, 4);
        for (int i = 0; i < 16; i++) if (g[i] != logic(op, 0x810f5a35, 0xc355330f)) return bad("operation %d: got %08x, want %08x", op, g[i], logic(op, 0x810f5a35, 0xc355330f));
    }
    return good("16 operations");
}
static int cb_read(ID3D11Buffer *b, UINT first, const char *what, UINT v0) /* expects v0 .. v0 + 3 in 4 vectors from vector first */
{
    ID3D11Texture2D *t = texture(RGBA32UI, 4, 4, RT);
    const UINT num = 16, *g;
    target(t, NULL);
    C(PSSetConstantBuffers1, 1, 1, &b, &first, &num);
    USE_PS(ps_cb);
    full();
    g = pull(t, 0, 64, 4);
    for (UINT i = 0; i < 64; i++) WANT(what, g[i], v0 + i % 4);
    return PASS;
}
static int c_cbuffer_offsets(void)
{
    static UINT v[8192][4];
    D3D11_BUFFER_DESC d = { 4096, D3D11_USAGE_DYNAMIC, D3D11_BIND_CONSTANT_BUFFER, D3D11_CPU_ACCESS_WRITE, 0, 0 };
    D3D11_BOX box = { 48 * 16, 0, 0, 52 * 16, 1, 1 };
    D3D11_MAPPED_SUBRESOURCE m;
    ID3D11Buffer *b;
    int r;
    if (!opt.ConstantBufferOffsetting || !opt.ConstantBufferPartialUpdate || !opt.MapNoOverwriteOnDynamicConstantBuffer)
        return missing("options %d %d %d", opt.ConstantBufferOffsetting, opt.ConstantBufferPartialUpdate, opt.MapNoOverwriteOnDynamicConstantBuffer);
    for (UINT i = 0; i < 8192; i++) v[i][0] = i;
    b = buffer(sizeof(v), D3D11_BIND_CONSTANT_BUFFER, v, 0, 0); /* 128 KB: larger than one binding can show */
    if ((r = cb_read(b, 32, "offset 32", 32)) != PASS || (r = cb_read(b, 8176, "offset 8176", 8176)) != PASS) return r;
    C(UpdateSubresource1, (ID3D11Resource *)b, 0, &box, v[500], 0, 0, D3D11_COPY_NO_OVERWRITE);
    if ((r = cb_read(b, 48, "partial update", 500)) != PASS || (r = cb_read(b, 32, "beside the update", 32)) != PASS) return r;
    OK(D(CreateBuffer, &d, NULL, &b));
    own(b);
    for (UINT k = 0; k < 2; k++) {
        OK(C(Map, (ID3D11Resource *)b, 0, k ? D3D11_MAP_WRITE_NO_OVERWRITE : D3D11_MAP_WRITE_DISCARD, 0, &m));
        memcpy((BYTE *)m.pData + k * 256, v[700 + k * 100], 256);
        C(Unmap, (ID3D11Resource *)b, 0);
    }
    if ((r = cb_read(b, 0, "Map, first part", 700)) != PASS || (r = cb_read(b, 16, "Map without overwrite", 800)) != PASS) return r;
    return good("offsets in 128 KB, partial update, no overwrite");
}
static int c_uav_stages(void)
{
    ID3D11Buffer *b, *s;
    ID3D11UnorderedAccessView *v;
    ID3D11RenderTargetView *r;
    const UINT n = ~0u, *g;
    if (fl < D3D_FEATURE_LEVEL_11_1) return missing("needs level 11_1");
    b = buffer(64, UA, NULL, 0, 0);
    s = buffer(16, UA, NULL, 0, 0);
    v = uav_buf(b, R32UI, 16, 0);
    r = target(texture(RGBA8, 8, 8, RT), NULL);
    C(OMSetRenderTargetsAndUnorderedAccessViews, 1, &r, NULL, 1, 1, &v, &n);
    C(IASetPrimitiveTopology, D3D11_PRIMITIVE_TOPOLOGY_3_CONTROL_POINT_PATCHLIST);
    raster(0);
    USE_VS(vs_stage);
    USE_HS(hs_stage);
    USE_DS(ds_stage);
    USE_GS(gs_stage);
    USE_PS(ps_stage);
    GO(Draw, 3, 0);
    unbind_targets();
    g = pull_buf(b, 64);
    if (g[0] < 3 || g[2] < 3) return bad("%u vertex and %u domain shader runs", g[0], g[2]);
    for (UINT i = 0; i < 3; i++) WANT("vertex shader", g[8 + i], 50 + i);
    WANT("hull shader", g[1], 7);
    WANT("geometry shader", g[3], 1);
    WANT("pixel shader", g[4], 64);
    cs_uav(63, uav_buf(s, R32UI, 4, 0));
    USE_CS(cs_slot63);
    GO(Dispatch, 1, 1, 1);
    WANT("slot 63", *(UINT *)pull_buf(s, 16), 6300);
    return good("vertex to pixel shader, slot 63");
}
static int c_uav_only(void)
{
    static const int n[3] = { 4, 8, 16 };
    int most = fl >= D3D_FEATURE_LEVEL_11_1 ? 3 : 2;
    if (!opt.UAVOnlyRenderingForcedSampleCount) return missing("UAVOnlyRenderingForcedSampleCount is 0");
    for (int k = 0; k < most; k++) {
        ID3D11Texture2D *t = texture(R32UI, 8, 8, UA);
        ID3D11UnorderedAccessView *v = uav(t, NULL);
        static const UINT zero[4];
        const UINT init = ~0u, *g;
        HRESULT hr;
        C(ClearUnorderedAccessViewUint, v, zero);
        C(OMSetRenderTargetsAndUnorderedAccessViews, 0, NULL, NULL, 1, 1, &v, &init);
        viewport(0, 0, 8, 8);
        if (FAILED(hr = raster(.forced = n[k]))) return bad("rasterizer state for %d samples: 0x%08lx", n[k], (unsigned long)hr);
        USE_PS(ps_coverage_uav);
        full();
        unbind_targets();
        g = pull(t, 0, 32, 8);
        /* DXVK takes the next lower count that the device has */
        if (n[k] == 16 && g[0] == 8 && g[63] == 8) return missing("4 and 8 samples are right, 16 are drawn with 8 (the device has no more)");
        for (int i = 0; i < 64; i++) if (g[i] != (UINT)n[k]) return bad("%d samples: a covered pixel has %u", n[k], g[i]);
    }
    return good("up to %d samples without a target", n[most - 1]);
}
static int c_target_independent(void)
{
    ID3D11Texture2D *f = texture(RGBA16F, 8, 8, RT);
    const WORD *g;
    HRESULT hr;
    if (fl < D3D_FEATURE_LEVEL_11_1) return missing("needs level 11_1");
    target(f, NULL);
    if (FAILED(hr = raster(.forced = 4))) return bad("rasterizer state: 0x%08lx", (unsigned long)hr);
    USE_PS(ps_coverage);
    full();
    g = pull(f, 0, 64, 8);
    for (int i = 0; i < 64; i++) {
        float c = half_float(g[i * 4]);
        /* DXVK before 3.2 takes the state and ignores it when a target is bound */
        if (c == 1) return missing("ForcedSampleCount is accepted, but ignored with a target: coverage 1 of 4 samples");
        ABOUT("coverage of 4 forced samples", c, 15, 0);
    }
    return good("4 forced samples on a target with 1");
}
static int c_copies(void)
{
    UINT px[64];
    ID3D11Texture2D *t;
    ID3D11RenderTargetView *v;
    D3D11_RECT r[2] = { { 0, 0, 2, 2 }, { 6, 6, 8, 8 } };
    static const float c[4] = { 0.2f, 0.4f, 0.6f, 0.8f };
    D3D11_BOX b = { 1, 1, 0, 6, 6, 1 };
    const UINT *g;
    if (!opt.ClearView || !opt.CopyWithOverlap) return missing("options %d %d", opt.ClearView, opt.CopyWithOverlap);
    for (UINT i = 0; i < 64; i++) px[i] = i * 0x01010101u;
    t = texture_with(RGBA8, 8, 8, RT, px, 32);
    v = rtv(t, NULL);
    GO(ClearView, (ID3D11View *)v, c, r, 2);
    g = pull(t, 0, 32, 8);
    for (int i = 0; i < 64; i++) {
        int x = i % 8, y = i / 8, in = (x < 2 && y < 2) || (x > 5 && y > 5);
        COLOR("ClearView", g[i], in ? rgba(51, 102, 153, 204) : px[i], 0);
        if (in) px[i] = g[i];
    }
    GO(CopySubresourceRegion1, (ID3D11Resource *)t, 0, 2, 2, 0, (ID3D11Resource *)t, 0, &b, 0); /* 5 x 5 texels from (1, 1) to (2, 2) */
    g = pull(t, 0, 32, 8);
    for (int i = 0; i < 64; i++) {
        int x = i % 8, y = i / 8, in = x >= 2 && x < 7 && y >= 2 && y < 7;
        WANT("overlapping copy", g[i], px[in ? i - 9 : i]);
    }
    return good("ClearView with 2 rectangles, overlapping copy");
}
static int c_sad4(void)
{
    UINT in[8][7];
    ID3D11Buffer *a, *o = buffer(128, UA, NULL, STRUCTURED, 4);
    const UINT *g;
    if (!opt.SAD4ShaderInstructions) return missing("SAD4ShaderInstructions is 0");
    for (UINT i = 0; i < 56; i++) in[i / 7][i % 7] = (i + 1) * 2654435761u;
    in[2][0] &= 0xff00ffff; /* a zero byte of the reference is left out */
    for (UINT i = 0; i < 32; i++) in[i / 4][3 + i % 4] &= 0xffff;
    a = buffer(sizeof(in), SR, in, STRUCTURED, 4);
    cs_srv(0, srv(a, NULL));
    cs_uav(0, uav(o, NULL));
    USE_CS(cs_sad);
    GO(Dispatch, 1, 1, 1);
    g = pull_buf(o, 128);
    for (UINT i = 0; i < 32; i++) {
        const BYTE *r = (const BYTE *)&in[i / 4][0], *s = (const BYTE *)&in[i / 4][1] + i % 4;
        UINT sum = in[i / 4][3 + i % 4];
        for (int k = 0; k < 4; k++) if (r[k]) sum += (UINT)abs(r[k] - s[k]);
        WANT("msad4", g[i], sum);
    }
    return good("8 inputs");
}

/* The first draw with a pixel shader that no pipeline had before: a driver may link such a pipeline from parts first. In later rounds
 * the pipeline is there already. All cases run, so the text names every wrong one. */
static int c_new_shader(void)
{
    static const float v[4] = { 0.25f, 0.5f, 0.75f, 0.125f };
    static const char *const name[7] = { "linear value", "flat value", "last of 3 values", "Load texture", "Load 4 samples", "Load buffer", "Load structured" };
    static const float want[7][4] = { { 4, 3, 2, 1 }, { 0.5f, 1, 1.5f, 2 }, { 6, 5, 8, 7 }, { 0.125f, 0.75f, 0.5f, 0.25f }, { 0.125f, 0.75f, 0.5f, 0.25f }, { 0.125f, 0.75f, 0.5f, 0.25f }, { 0.125f, 0.75f, 0.5f, 0.25f } };
    const D3D11_SHADER_RESOURCE_VIEW_DESC typed = { .Format = RGBA32F, .ViewDimension = D3D11_SRV_DIMENSION_BUFFER, .Buffer = { { 0 }, { 16 } } };
    float data[16][4];
    char list[200] = "";
    for (int i = 0; i < 16; i++) memcpy(data[i], v, sizeof(v));
    for (int i = 0; i < 7; i++) {
        ID3D11Texture2D *t = texture(RGBA32F, 4, 4, RT);
        ID3D11ShaderResourceView *in = NULL;
        const float *g;
        if (i == 3) in = srv(texture_with(RGBA32F, 4, 4, SR, data, 64), NULL);
        if (i == 4) { ID3D11Texture2D *m = texture(DXGI_FORMAT_R16G16B16A16_FLOAT, 4, 4, RT | SR, .samples = 4); C(ClearRenderTargetView, rtv(m, NULL), v); in = srv(m, NULL); }
        if (i == 5) in = srv(buffer(sizeof(data), SR, data, 0, 0), &typed);
        if (i == 6) in = srv(buffer(sizeof(data), SR, data, D3D11_RESOURCE_MISC_BUFFER_STRUCTURED, 16), NULL);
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
        case 5: USE_PS(ps_new_typed); break;
        default: USE_PS(ps_new_struct);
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
    return *list ? bad("wrong: %s", list) : good("7 shaders: values from the vertex shader, Load from textures and buffers");
}
/* Write mask 0 beside a target that is written, and with a pixel shader that writes a texture: neither draw may be left out. */
static int c_write_mask_0(void)
{
    static const float grey[4] = { 0.2f, 0.2f, 0.2f, 0.2f };
    static const UINT zero[4];
    const UINT keep = ~0u, *g;
    ID3D11Texture2D *t[2], *h = texture(R32UI, 4, 4, UA);
    ID3D11RenderTargetView *v[2];
    ID3D11UnorderedAccessView *a = uav(h, NULL);
    D3D11_BLEND_DESC d = { .IndependentBlendEnable = TRUE };
    for (int i = 0; i < 2; i++) { t[i] = texture(RGBA8, 4, 4, RT); v[i] = target(t[i], NULL); C(ClearRenderTargetView, v[i], grey); d.RenderTarget[i].RenderTargetWriteMask = i ? 15 : 0; }
    C(OMSetRenderTargets, 2, v, NULL);
    blend_state(&d, ~0u, NULL);
    USE_PS(ps_eight);
    full();
    unbind_targets();
    g = pull(t[0], 0, 16, 4);
    for (int i = 0; i < 16; i++) COLOR("target with mask 0", g[i], 0x33333333u, 0);
    g = pull(t[1], 0, 16, 4);
    for (int i = 0; i < 16; i++) COLOR("target beside it", g[i], rgba(2, 3, 199, 128), 0);

    C(ClearUnorderedAccessViewUint, a, zero);
    C(OMSetRenderTargetsAndUnorderedAccessViews, 1, v, NULL, 1, 1, &a, &keep);
    d.IndependentBlendEnable = FALSE;
    blend_state(&d, ~0u, NULL);
    f4(0, 1, 1, 1, 1);
    u4(0, 7, 0, 0, 0);
    USE_PS(ps_hits);
    full();
    unbind_targets();
    g = pull(t[0], 0, 16, 4);
    for (int i = 0; i < 16; i++) COLOR("target with mask 0 and UAV", g[i], 0x33333333u, 0);
    g = pull(h, 0, 16, 4);
    for (int i = 0; i < 16; i++) WANT("UAV of a draw with mask 0", g[i], 7);
    return good("beside a written target, with a UAV");
}
static const feature FEATURES[] = { /* names: at most 20 characters */
    { "INTEGER OPERATIONS", c_integer }, { "VERTEX INPUT", c_vertex_input }, { "INSTANCING", c_instancing }, { "GEOMETRY SHADER", c_geometry },
    { "STREAM OUTPUT", c_stream_output }, { "SECOND SO STREAM", c_second_stream }, { "TESSELLATION", c_tessellation }, { "SHARED MEMORY", c_shared_memory },
    { "STRUCTURED BUFFERS", c_structured }, { "RAW BUFFERS", c_raw }, { "TYPED UAV", c_typed }, { "APPEND CONSUME", c_append },
    { "PIXEL SHADER UAV", c_pixel_uav }, { "INDIRECT", c_indirect },
    { "TEXTURE ARRAYS", c_texture_array }, { "CUBE ARRAYS", c_cube_array }, { "1D AND 3D TEXTURES", c_1d_3d }, { "BC1 TO BC5", c_bc1_5 },
    { "BC6H AND BC7", c_bc6h_bc7 }, { "COLOR FORMATS", c_color_formats }, { "16 BIT FORMATS", c_16bit_formats }, { "10 BIT XR FORMAT", c_xr_format },
    { "DEPTH STENCIL", c_depth_stencil }, { "SHADOW COMPARE", c_shadow_compare }, { "MULTISAMPLE", c_multisample }, { "COVERAGE", c_coverage },
    { "BLENDING", c_blending }, { "8 TARGETS", c_eight_targets }, { "RASTERIZER", c_rasterizer },
    { "SAMPLERS", c_samplers }, { "GATHER", c_gather }, { "MIPMAPS", c_mipmaps }, { "RESOURCE MIN LOD", c_min_lod }, { "MAXIMUM SIZES", c_max_sizes }, { "QUERIES", c_queries }, { "PREDICATION", c_predication },
    { "DEFERRED CONTEXTS", c_deferred }, { "DYNAMIC LINKING", c_dynamic_linking }, { "LOGIC OPS 11_1", c_logic_ops },
    { "CBUFFER OFFSETS 11_1", c_cbuffer_offsets }, { "UAV ALL STAGES 11_1", c_uav_stages }, { "UAV ONLY DRAW 11_1", c_uav_only },
    { "FORCED SAMPLES 11_1", c_target_independent }, { "COPY AND CLEAR 11_1", c_copies }, { "SAD4 11_1", c_sad4 },
    { "NEW PIXEL SHADER", c_new_shader }, { "WRITE MASK 0", c_write_mask_0 }, { "NESTED QUERIES", c_nested_queries }, { "32 ATTRIBUTES", c_32_attributes },
    { "32 VERTEX BUFFERS", c_32_buffers }, /* last: a driver that cannot do this may lose the device */
};

/* ================================================================ scene */
#define PARTICLES 4096
#define SHADOW 1024
static ID3D11RenderTargetView *back_rtv, *ms_rtv;
static ID3D11DepthStencilView *ms_dsv, *shadow_dsv;
static ID3D11Texture2D *back, *ms_tex, *hud_tex;
static ID3D11ShaderResourceView *tiles_srv, *shadow_srv, *part_srv, *hud_srv;
static ID3D11UnorderedAccessView *part_uav;
static ID3D11Buffer *mesh_vb, *mesh_ib, *part_args;
static ID3D11InputLayout *mesh_layout;
static ID3D11VertexShader *s_mesh, *s_mesh_shadow, *s_floor, *s_face, *s_particle, *s_hud;
static ID3D11PixelShader *s_scene, *s_color, *s_hudp;
static ID3D11HullShader *s_hface;
static ID3D11DomainShader *s_dface;
static ID3D11ComputeShader *s_particles;
static ID3D11SamplerState *smp[2];
static ID3D11DepthStencilState *depth_ro;
static ID3D11BlendState *additive, *over;
static ID3D11RasterizerState *two_sided;
static struct { ID3D11Query *dj, *t0, *t1; int used; } timer[4];

static void scene_init(void)
{
    static vertex v[KNOT_VERTS];
    static WORD ix[KNOT_INDICES];
    static UINT px[256 * 256];
    static struct { float p[3], age, v[3]; UINT seed; } part[PARTICLES];
    static const UINT args[4] = { 6, PARTICLES, 0, 0 };
    static const D3D11_INPUT_ELEMENT_DESC e[3] = { { "POSITION", 0, DXGI_FORMAT_R32G32B32_FLOAT, 0, 0, D3D11_INPUT_PER_VERTEX_DATA, 0 },
        { "NORMAL", 0, DXGI_FORMAT_R32G32B32_FLOAT, 0, 12, D3D11_INPUT_PER_VERTEX_DATA, 0 }, { "TEXCOORD", 0, DXGI_FORMAT_R32G32_FLOAT, 0, 24, D3D11_INPUT_PER_VERTEX_DATA, 0 } };
    D3D11_BLEND_DESC b = { .RenderTarget = { { TRUE, D3D11_BLEND_ONE, D3D11_BLEND_ONE, D3D11_BLEND_OP_ADD, D3D11_BLEND_ONE, D3D11_BLEND_ONE, D3D11_BLEND_OP_ADD, 15 } } };
    D3D11_DEPTH_STENCIL_DESC ds = { TRUE, D3D11_DEPTH_WRITE_MASK_ZERO, D3D11_COMPARISON_LESS, FALSE, 0, 0, { 0 }, { 0 } };
    D3D11_DEPTH_STENCIL_VIEW_DESC zd = { .Format = DXGI_FORMAT_D32_FLOAT, .ViewDimension = D3D11_DSV_DIMENSION_TEXTURE2D };
    D3D11_RASTERIZER_DESC rd = { D3D11_FILL_SOLID, D3D11_CULL_NONE, .DepthClipEnable = TRUE, .MultisampleEnable = TRUE };
    ID3D11Texture2D *t;
    ID3D11Buffer *pb;
    step("device");
    knot(v, ix);
    mesh_vb = buffer(sizeof(v), D3D11_BIND_VERTEX_BUFFER, v, 0, 0);
    mesh_ib = buffer(sizeof(ix), D3D11_BIND_INDEX_BUFFER, ix, 0, 0);
    step("vertex and index buffers");
    mesh_layout = mk_layout(e, 3, SH(vs_mesh));
    for (int i = 0; i < 65536; i++) { UINT c = tile_texel(i % 256, i / 256, 256); px[i] = (c & 0xff00ff00) | (c >> 16 & 255) | (c & 255) << 16; }
    t = texture(RGBA8, 256, 256, SR | RT, .mips = 9, .misc = D3D11_RESOURCE_MISC_GENERATE_MIPS);
    C(UpdateSubresource, (ID3D11Resource *)t, 0, NULL, px, 1024, 0);
    step("texture upload");
    tiles_srv = srv(t, NULL);
    C(GenerateMips, tiles_srv);
    step("GenerateMips");
    t = texture(DXGI_FORMAT_R32_TYPELESS, SHADOW, SHADOW, DS | SR);
    shadow_dsv = dsv(t, &zd);
    shadow_srv = srv_as(t, DXGI_FORMAT_R32_FLOAT);
    step("shadow map");
    for (UINT i = 0; i < PARTICLES; i++) { part[i].age = 4.0f * (float)i / PARTICLES; part[i].seed = i * 2654435761u; part[i].p[1] = -5; }
    pb = buffer(sizeof(part), SR | UA, part, STRUCTURED, 32);
    part_srv = srv(pb, NULL);
    part_uav = uav(pb, NULL);
    part_args = buffer(16, 0, args, D3D11_RESOURCE_MISC_DRAWINDIRECT_ARGS, 0);
    step("particle buffers");
    ms_tex = texture(RGBA8, W, H, RT, .samples = 4);
    ms_rtv = rtv(ms_tex, NULL);
    step("multisampled color");
    ms_dsv = dsv(texture(DXGI_FORMAT_D32_FLOAT, W, H, DS, .samples = 4), NULL);
    step("multisampled depth");
    hud_tex = texture(DXGI_FORMAT_B8G8R8A8_UNORM, W, H, SR);
    step("panel texture");
    hud_srv = srv(hud_tex, NULL);
    s_mesh = mk_vs(SH(vs_mesh)); s_mesh_shadow = mk_vs(SH(vs_mesh_shadow)); s_floor = mk_vs(SH(vs_floor)); s_face = mk_vs(SH(vs_face));
    s_particle = mk_vs(SH(vs_particle)); s_hud = mk_vs(SH(vs_hud));
    s_scene = mk_ps(SH(ps_scene)); s_color = mk_ps(SH(ps_color)); s_hudp = mk_ps(SH(ps_load));
    s_hface = mk_hs(SH(hs_face)); s_dface = mk_ds(SH(ds_face)); s_particles = mk_cs(SH(cs_particles));
    step("shaders");
    smp[0] = mk_sampler(D3D11_FILTER_ANISOTROPIC, D3D11_TEXTURE_ADDRESS_WRAP, D3D11_COMPARISON_NEVER, NULL);
    smp[1] = mk_sampler(D3D11_FILTER_COMPARISON_MIN_MAG_LINEAR_MIP_POINT, CLAMP, D3D11_COMPARISON_LESS_EQUAL, NULL);
    OK(D(CreateBlendState, &b, &additive));
    b.RenderTarget[0].SrcBlend = D3D11_BLEND_SRC_ALPHA;
    b.RenderTarget[0].DestBlend = D3D11_BLEND_INV_SRC_ALPHA;
    OK(D(CreateBlendState, &b, &over));
    OK(D(CreateDepthStencilState, &ds, &depth_ro));
    OK(D(CreateRasterizerState, &rd, &two_sided));
    for (int i = 0; i < 4; i++) { timer[i].dj = query(D3D11_QUERY_TIMESTAMP_DISJOINT); timer[i].t0 = query(D3D11_QUERY_TIMESTAMP); timer[i].t1 = query(D3D11_QUERY_TIMESTAMP); }
    step("samplers, states and queries");
}
static void draw_mesh(ID3D11VertexShader *vs, mat world, float r, float g, float b)
{
    p.world = world;
    f4(2, r, g, b, 1);
    send_p();
    C(VSSetShader, vs, NULL, 0);
    C(DrawIndexed, KNOT_INDICES, 0, 0);
}
static void read_timer(int i) /* the frame that used this slot 4 frames ago; without waiting */
{
    D3D11_QUERY_DATA_TIMESTAMP_DISJOINT j;
    UINT64 a, b;
    if (!timer[i].used || C(GetData, (ID3D11Asynchronous *)timer[i].dj, &j, sizeof(j), 0) != S_OK || j.Disjoint || !j.Frequency) return;
    if (C(GetData, (ID3D11Asynchronous *)timer[i].t0, &a, 8, 0) != S_OK || C(GetData, (ID3D11Asynchronous *)timer[i].t1, &b, 8, 0) != S_OK || b < a) return;
    gpu_ms = (double)(b - a) * 1000 / (double)j.Frequency;
    gpu_sum += gpu_ms;
    gpu_n++;
}
static void api_scene(float t)
{
    static const float sky[4] = { 0.05f, 0.08f, 0.14f, 1 };
    static float last;
    v3 cam = V(6.2f * sinf(t * 0.2f), 3.1f + 0.7f * sinf(t * 0.31f), -6.2f * cosf(t * 0.2f)), sun = norm(V(0.5f, 0.9f, -0.35f));
    mat k1 = place(V(0, 1.9f, 0), t * 0.6f, t * 0.37f, 0.95f), ball = place(V(2.9f * cosf(t * 0.5f), 1.1f, 2.9f * sinf(t * 0.5f)), t, 0, 0.75f);
    ID3D11ShaderResourceView *none[3] = { NULL, NULL, NULL }, *sr[2] = { tiles_srv, shadow_srv };
    UINT stride = sizeof(vertex), offset = 0;
    int i = (int)(frames & 3);

    read_timer(i);
    timer[i].used = 1;
    C(Begin, (ID3D11Asynchronous *)timer[i].dj);
    C(End, (ID3D11Asynchronous *)timer[i].t0);
    p.vp = mmul(perspective(0.95f, (float)W / H, 0.1f, 60), look_at(cam, V(0, 1.2f, 0)));
    p.light = mmul(ortho(10, 0.5f, 20), look_at(V(sun.x * 10, sun.y * 10, sun.z * 10), V(0, 0, 0)));
    f4(0, cam.x, cam.y, cam.z, t);
    f4(1, sun.x, sun.y, sun.z, 0);
    f4(3, t > last && t - last < 0.05f ? t - last : 0.016f, 0, 0, 0);
    last = t;
    send_p();
    cs_uav(0, part_uav);
    C(CSSetShader, s_particles, NULL, 0);
    C(Dispatch, PARTICLES / 64, 1, 1);
    cs_uav(0, NULL);

    C(RSSetState, two_sided);
    C(IASetInputLayout, mesh_layout);
    C(IASetVertexBuffers, 0, 1, &mesh_vb, &stride, &offset);
    C(IASetIndexBuffer, mesh_ib, DXGI_FORMAT_R16_UINT, 0);
    C(ClearDepthStencilView, shadow_dsv, D3D11_CLEAR_DEPTH, 1, 0);
    C(OMSetRenderTargets, 0, NULL, shadow_dsv);
    viewport(0, 0, SHADOW, SHADOW);
    draw_mesh(s_mesh_shadow, k1, 0, 0, 0);

    C(ClearRenderTargetView, ms_rtv, sky);
    C(ClearDepthStencilView, ms_dsv, D3D11_CLEAR_DEPTH, 1, 0);
    C(OMSetRenderTargets, 1, &ms_rtv, ms_dsv);
    viewport(0, 0, W, H);
    C(PSSetShaderResources, 0, 2, sr);
    C(PSSetSamplers, 0, 2, smp);
    C(PSSetShader, s_scene, NULL, 0);
    draw_mesh(s_mesh, k1, 1.25f, 0.8f, 0.45f);
    p.world = ball;
    send_p();
    C(IASetInputLayout, NULL);
    C(VSSetShader, s_face, NULL, 0);
    C(HSSetShader, s_hface, NULL, 0);
    C(DSSetShader, s_dface, NULL, 0);
    C(IASetPrimitiveTopology, D3D11_PRIMITIVE_TOPOLOGY_4_CONTROL_POINT_PATCHLIST);
    C(Draw, 24, 0);
    C(HSSetShader, NULL, NULL, 0);
    C(DSSetShader, NULL, NULL, 0);
    C(IASetPrimitiveTopology, D3D11_PRIMITIVE_TOPOLOGY_TRIANGLESTRIP);
    C(VSSetShader, s_floor, NULL, 0);
    C(Draw, 4, 0);
    C(IASetPrimitiveTopology, D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
    C(OMSetBlendState, additive, NULL, ~0u);
    C(OMSetDepthStencilState, depth_ro, 0);
    C(VSSetShaderResources, 2, 1, &part_srv);
    C(VSSetShader, s_particle, NULL, 0);
    C(PSSetShader, s_color, NULL, 0);
    C(DrawInstancedIndirect, part_args, 0);
    C(VSSetShaderResources, 2, 1, none);
    C(PSSetShaderResources, 0, 3, none);
    C(OMSetDepthStencilState, NULL, 0);
    C(OMSetRenderTargets, 0, NULL, NULL);
    C(ResolveSubresource, (ID3D11Resource *)back, 0, (ID3D11Resource *)ms_tex, 0, RGBA8);
    C(End, (ID3D11Asynchronous *)timer[i].t1);
    C(End, (ID3D11Asynchronous *)timer[i].dj);
}
static void api_hud(const UINT *px)
{
    if (px) C(UpdateSubresource, (ID3D11Resource *)hud_tex, 0, NULL, px, W * 4, 0);
    f4(0, (float)HUD_LEFT / W, (float)HUD_RIGHT / W, 0, 0);
    send_p();
    C(OMSetRenderTargets, 1, &back_rtv, NULL);
    C(OMSetBlendState, over, NULL, ~0u);
    viewport(0, 0, W, H);
    C(VSSetShader, s_hud, NULL, 0);
    C(PSSetShader, s_hudp, NULL, 0);
    ps_srv(0, hud_srv);
    C(Draw, 12, 0);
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
    if (ctx) {
        C(ClearState);
        C(IASetPrimitiveTopology, D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
    }
    while (pooled) IUnknown_Release(pool[--pooled]);
    memset(&p, 0, sizeof(p));
}
static void api_idle(void)
{
    BOOL done;
    ID3D11Query *q = query(D3D11_QUERY_EVENT);
    C(End, (ID3D11Asynchronous *)q);
    answer(q, &done, sizeof(done));
}
static void api_init(HWND w)
{
    static const D3D_FEATURE_LEVEL want[2] = { D3D_FEATURE_LEVEL_11_1, D3D_FEATURE_LEVEL_11_0 };
    DXGI_SWAP_CHAIN_DESC1 sd = { .Width = W, .Height = H, .Format = RGBA8, .SampleDesc = { 1, 0 }, .BufferCount = 2,
                                 .BufferUsage = DXGI_USAGE_RENDER_TARGET_OUTPUT, .SwapEffect = DXGI_SWAP_EFFECT_DISCARD };
    D3D11_BUFFER_DESC pd = { sizeof(p), D3D11_USAGE_DEFAULT, D3D11_BIND_CONSTANT_BUFFER, 0, 0, 0 };
    ID3D11Device *d;
    ID3D11DeviceContext *c;
    IDXGIDevice *xd;
    IDXGIAdapter *ad;
    IDXGIFactory2 *fac;
    DXGI_ADAPTER_DESC desc;
    LARGE_INTEGER ver;
    api_features = FEATURES;
    api_count = N(FEATURES);
    keep = 1;
    OK(D3D11CreateDevice(NULL, D3D_DRIVER_TYPE_HARDWARE, NULL, 0, want, 2, D3D11_SDK_VERSION, &d, &fl, &c));
    OK(ID3D11Device_QueryInterface(d, &IID_ID3D11Device1, (void **)&dev));
    OK(ID3D11DeviceContext_QueryInterface(c, &IID_ID3D11DeviceContext1, (void **)&ctx));
    snprintf(level, sizeof(level), "%s", fl == D3D_FEATURE_LEVEL_11_1 ? "11_1" : "11_0");
    D(CheckFeatureSupport, D3D11_FEATURE_D3D11_OPTIONS, &opt, sizeof(opt));
    OK(D(QueryInterface, &IID_IDXGIDevice, (void **)&xd));
    OK(IDXGIDevice_GetAdapter(xd, &ad));
    OK(IDXGIAdapter_GetDesc(ad, &desc));
    WideCharToMultiByte(CP_UTF8, 0, desc.Description, -1, gpu_name, sizeof(gpu_name), NULL, NULL);
    if (SUCCEEDED(IDXGIAdapter_CheckInterfaceSupport(ad, &IID_IDXGIDevice, &ver)))
        snprintf(gpu_driver, sizeof(gpu_driver), "%u.%u.%u.%u", HIWORD(ver.HighPart), LOWORD(ver.HighPart), HIWORD(ver.LowPart), LOWORD(ver.LowPart));
    OK(IDXGIAdapter_GetParent(ad, &IID_IDXGIFactory2, (void **)&fac));
    OK(IDXGIFactory2_CreateSwapChainForHwnd(fac, (IUnknown *)dev, w, &sd, NULL, NULL, &chain));
    OK(IDXGISwapChain1_GetBuffer(chain, 0, &IID_ID3D11Texture2D, (void **)&back));
    back_rtv = rtv(back, NULL);
    OK(D(CreateBuffer, &pd, NULL, &p_buf));
    scene_init();
    keep = 0;
}
