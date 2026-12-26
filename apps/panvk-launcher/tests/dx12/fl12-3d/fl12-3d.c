/* PanPlay built-in 3D test of Direct3D feature levels 12_0, 12_1 and 12_2. Raw D3D12, no asset files. PanVK project code, MIT.
 *   12_0: an island whose ground is one 8192x8192 reserved texture (341 MB) on a 16 MB heap; tiles are mapped, unmapped
 *         and filled as the camera moves. The pixel shader uses residency feedback. Post-processing uses typed UAV loads.
 *   12_1: a mesh voxelized with conservative rasterization, shown beside it, and glass blended through ordered views.
 *   12_2: objects made of mesh shader meshlets, inline ray traced shadows and reflections, a shading rate image from the
 *         last frame, and a sampler feedback map of the floor. Without a 12_2 device it runs the parts that exist, prints
 *         what is missing, and fails.
 * Usage: fl12-3d.exe 12_0|12_1|12_2 [control] [nohud] [-secs N] [-sync N]   (env FL12_SECS, FL12_SYNC)
 * Controls: 12_0 nomap, nounmap; 12_1 norov, nocons; 12_2 nomesh, noaccel, novrs, nofeedback. Each leaves out one
 * feature; the self-check must then fail.
 * stdout: "FL12: ..." lines, "FL12: Present frame=<n>", last line "FL12: PASS|FAIL level=...". Exit code 0 or 1. */
#define COBJMACROS
#define WIDL_C_INLINE_WRAPPERS
#include <initguid.h>
#include <d3d12.h>
#include <dxgi1_4.h>
#include <math.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "fl12-3d_shaders.h"
#include "fl12-3d-122_shaders.h"

#define W 1280
#define H 720
#define RGBA8 DXGI_FORMAT_R8G8B8A8_UNORM
#define ST(n) D3D12_RESOURCE_STATE_##n
#define SRVS (ST(PIXEL_SHADER_RESOURCE) | ST(NON_PIXEL_SHADER_RESOURCE))
#define UAS ST(UNORDERED_ACCESS)
#define SH(n) ((D3D12_SHADER_BYTECODE){ n##_dxbc, sizeof(n##_dxbc) })
#define CL(f, ...) ID3D12GraphicsCommandList_##f(cl, ##__VA_ARGS__)
#define Q(f, ...) ID3D12CommandQueue_##f(queue, ##__VA_ARGS__)
#define OK(x) do { HRESULT hr_ = (x); if (FAILED(hr_)) die(#x, hr_); } while (0)
#define UPLOAD (4u << 20)
#define RB_SIZE (4u << 20)
#define FRAME_RB 65536u     /* per-frame readback: 16 timestamps, 1 occlusion count, scene data at 256 */
#define U(k) (8 + (k))      /* heap slot of UAV u<k>; SRV t<k> is slot k */
#define U8 16               /* first slot for u8 */

typedef struct { float x, y, z; } v3;
static v3 V(float x, float y, float z) { return (v3){ x, y, z }; }
static v3 add(v3 a, v3 b) { return V(a.x + b.x, a.y + b.y, a.z + b.z); }
static v3 sub(v3 a, v3 b) { return V(a.x - b.x, a.y - b.y, a.z - b.z); }
static v3 mul(v3 a, float s) { return V(a.x * s, a.y * s, a.z * s); }
static float dot(v3 a, v3 b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
static v3 cross(v3 a, v3 b) { return V(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x); }
static v3 norm(v3 a) { return mul(a, 1 / sqrtf(dot(a, a))); }
static float clampf(float x, float a, float b) { return x < a ? a : x > b ? b : x; }
static float smooth(float a, float b, float x) { x = clampf((x - a) / (b - a), 0, 1); return x * x * (3 - 2 * x); }

static struct { float vp[4][4], cam[4], rx[4], ry[4], rz[4], sun[4], res[4]; } fc; /* cbuffer Frame */
static const char *level = "", *created = "", *control = "", *fail_reason;
static int secs = 25, sync_iv, hud_on = 1;
static ID3D12Device *dev;
static ID3D12CommandQueue *queue;
static ID3D12GraphicsCommandList *cl;
static ID3D12Fence *fence;
static HANDLE fence_ev;
static UINT64 fence_val, ts_freq;
static ID3D12RootSignature *rs;
static ID3D12DescriptorHeap *heap, *cpu_heap, *rtvs, *dsvs;
static ID3D12QueryHeap *ts_heap, *occ_heap;
static ID3D12Resource *check_rb;
static unsigned char *check_map;
static int remap;                             /* 1 "remap": Map() before every CPU read; 2 "stale": print what that Map() changes */
static UINT *check_live;                      /* with remap: the mapping, and check_map is a copy of it */
#define CHECKED (512u << 10)                  /* the checks read no more of check_rb */
static UINT inc, rtv_inc, cur;                /* cur: frame in flight, 0 or 1 */
static struct { ID3D12CommandAllocator *alloc; ID3D12Resource *up, *rb; unsigned char *map, *rbmap; UINT used; UINT64 fence; int marks; } fr[2];
static D3D12_GPU_VIRTUAL_ADDRESS frame_cb;
static D3D12_CPU_DESCRIPTOR_HANDLE rt_color, rt_back, dsv;
static ID3D12Resource *back;
static D3D12_FEATURE_DATA_D3D12_OPTIONS opt;
static LARGE_INTEGER qpf;
static double now(void) { LARGE_INTEGER t; QueryPerformanceCounter(&t); return (double)t.QuadPart / (double)qpf.QuadPart; }

/* statistics */
static const char *pass_name[8];
static double pass_ms[8], gpu_total;          /* sums over all frames */
static double pass_win[8];                    /* sums since the last overlay update */
static unsigned gpu_frames, win_frames, frames, checks, value[2]; /* value: scene numbers read back per frame */

static int finish(int ok, const char *detail)
{
    printf("FL12: %s level=%s %s\n", ok ? "PASS" : "FAIL", level, detail);
    fflush(stdout);
    return !ok;
}
static void die(const char *what, HRESULT hr)
{
    char d[400];
    HRESULT rr = dev ? ID3D12Device_GetDeviceRemovedReason(dev) : S_OK;
    snprintf(d, sizeof(d), "reason=api hr=0x%08lx removed=0x%08lx call=%.200s", (unsigned long)hr, (unsigned long)rr, what);
    ExitProcess(finish(0, d));
}

/* ---- resources and commands ---- */
static ID3D12Resource *mkres(D3D12_HEAP_TYPE type, const D3D12_RESOURCE_DESC *rd, D3D12_RESOURCE_STATES st)
{
    D3D12_HEAP_PROPERTIES hp = { .Type = type };
    ID3D12Resource *r;
    OK(ID3D12Device_CreateCommittedResource(dev, &hp, D3D12_HEAP_FLAG_NONE, rd, st, NULL, &IID_ID3D12Resource, (void **)&r));
    return r;
}
static ID3D12Resource *mkbuf(UINT64 size, D3D12_HEAP_TYPE type)
{
    D3D12_RESOURCE_DESC rd = { .Dimension = D3D12_RESOURCE_DIMENSION_BUFFER, .Width = size, .Height = 1, .DepthOrArraySize = 1,
                               .MipLevels = 1, .SampleDesc = { 1, 0 }, .Layout = D3D12_TEXTURE_LAYOUT_ROW_MAJOR,
                               .Flags = type == D3D12_HEAP_TYPE_DEFAULT ? D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS : 0 };
    return mkres(type, &rd, type == D3D12_HEAP_TYPE_UPLOAD ? ST(GENERIC_READ) : type == D3D12_HEAP_TYPE_READBACK ? ST(COPY_DEST) : ST(COMMON));
}
static D3D12_RESOURCE_DESC texdesc(DXGI_FORMAT f, UINT w, UINT h, D3D12_RESOURCE_FLAGS fl)
{
    return (D3D12_RESOURCE_DESC){ .Dimension = D3D12_RESOURCE_DIMENSION_TEXTURE2D, .Width = w, .Height = h, .DepthOrArraySize = 1,
                                  .MipLevels = 1, .Format = f, .SampleDesc = { 1, 0 }, .Flags = fl };
}
static ID3D12Resource *mktex(DXGI_FORMAT f, UINT w, UINT h, D3D12_RESOURCE_FLAGS fl, D3D12_RESOURCE_STATES st)
{
    D3D12_RESOURCE_DESC rd = texdesc(f, w, h, fl);
    return mkres(D3D12_HEAP_TYPE_DEFAULT, &rd, st);
}
static void barrier(ID3D12Resource *r, D3D12_RESOURCE_STATES a, D3D12_RESOURCE_STATES b)
{
    D3D12_RESOURCE_BARRIER br = { .Type = D3D12_RESOURCE_BARRIER_TYPE_TRANSITION };
    br.Transition.pResource = r;
    br.Transition.Subresource = D3D12_RESOURCE_BARRIER_ALL_SUBRESOURCES;
    br.Transition.StateBefore = a;
    br.Transition.StateAfter = b;
    CL(ResourceBarrier, 1, &br);
}
static void uav_barrier(ID3D12Resource *r)
{
    D3D12_RESOURCE_BARRIER br = { .Type = D3D12_RESOURCE_BARRIER_TYPE_UAV };
    br.UAV.pResource = r;
    CL(ResourceBarrier, 1, &br);
}
static D3D12_CPU_DESCRIPTOR_HANDLE cpuh(ID3D12DescriptorHeap *h, UINT i, UINT step)
{
    D3D12_CPU_DESCRIPTOR_HANDLE c = ID3D12DescriptorHeap_GetCPUDescriptorHandleForHeapStart(h);
    c.ptr += (SIZE_T)i * step;
    return c;
}
static D3D12_GPU_DESCRIPTOR_HANDLE gpuh(UINT i)
{
    D3D12_GPU_DESCRIPTOR_HANDLE g = ID3D12DescriptorHeap_GetGPUDescriptorHandleForHeapStart(heap);
    g.ptr += (UINT64)i * inc;
    return g;
}
static void srv_tex(UINT slot, ID3D12Resource *r, DXGI_FORMAT f, UINT mips)
{
    D3D12_SHADER_RESOURCE_VIEW_DESC s = { .Format = f, .ViewDimension = D3D12_SRV_DIMENSION_TEXTURE2D,
                                          .Shader4ComponentMapping = D3D12_DEFAULT_SHADER_4_COMPONENT_MAPPING };
    s.Texture2D.MipLevels = mips;
    ID3D12Device_CreateShaderResourceView(dev, r, &s, cpuh(heap, slot, inc));
}
static void srv_buf(UINT slot, ID3D12Resource *r, UINT n, UINT stride)
{
    D3D12_SHADER_RESOURCE_VIEW_DESC s = { .ViewDimension = D3D12_SRV_DIMENSION_BUFFER,
                                          .Shader4ComponentMapping = D3D12_DEFAULT_SHADER_4_COMPONENT_MAPPING };
    s.Buffer.NumElements = n;
    s.Buffer.StructureByteStride = stride;
    ID3D12Device_CreateShaderResourceView(dev, r, &s, cpuh(heap, slot, inc));
}
static void uav_tex(UINT slot, ID3D12Resource *r, DXGI_FORMAT f, UINT mip)
{
    D3D12_UNORDERED_ACCESS_VIEW_DESC u = { .Format = f, .ViewDimension = D3D12_UAV_DIMENSION_TEXTURE2D };
    u.Texture2D.MipSlice = mip;
    ID3D12Device_CreateUnorderedAccessView(dev, r, NULL, &u, cpuh(heap, slot, inc));
    ID3D12Device_CreateUnorderedAccessView(dev, r, NULL, &u, cpuh(cpu_heap, slot, inc));
}
static void uav_buf(UINT slot, ID3D12Resource *r, UINT n, UINT stride) /* stride 0: typed R32_UINT */
{
    D3D12_UNORDERED_ACCESS_VIEW_DESC u = { .Format = stride ? DXGI_FORMAT_UNKNOWN : DXGI_FORMAT_R32_UINT, .ViewDimension = D3D12_UAV_DIMENSION_BUFFER };
    u.Buffer.NumElements = n;
    u.Buffer.StructureByteStride = stride;
    ID3D12Device_CreateUnorderedAccessView(dev, r, NULL, &u, cpuh(heap, slot, inc));
}
static void clear_uint(UINT slot, ID3D12Resource *r)
{
    static const UINT zero[4];
    CL(ClearUnorderedAccessViewUint, gpuh(slot), cpuh(cpu_heap, slot, inc), r, zero, 0, NULL);
}
/* Space in this frame's upload buffer. */
static void *upload(UINT size, D3D12_GPU_VIRTUAL_ADDRESS *va, UINT64 *offset)
{
    UINT o = (fr[cur].used + 255) & ~255u;
    if (o + size > UPLOAD) die("upload buffer full", E_OUTOFMEMORY);
    fr[cur].used = o + size;
    if (va) *va = ID3D12Resource_GetGPUVirtualAddress(fr[cur].up) + o;
    if (offset) *offset = o;
    return fr[cur].map + o;
}
static ID3D12Resource *static_buf(const void *data, UINT size)
{
    ID3D12Resource *b = mkbuf(size, D3D12_HEAP_TYPE_DEFAULT);
    UINT64 o;
    memcpy(upload(size, NULL, &o), data, size);
    barrier(b, ST(COMMON), ST(COPY_DEST));
    CL(CopyBufferRegion, b, 0, fr[cur].up, o, size);
    barrier(b, ST(COPY_DEST), SRVS);
    return b;
}
static void wait_for(UINT64 v)
{
    if (ID3D12Fence_GetCompletedValue(fence) < v) {
        OK(ID3D12Fence_SetEventOnCompletion(fence, v, fence_ev));
        /* short waits: the time in which the whole process is suspended must not count */
        for (int i = 0; WaitForSingleObject(fence_ev, 1000) != WAIT_OBJECT_0 && ID3D12Fence_GetCompletedValue(fence) < v;)
            if (++i == 30) die("GPU did not finish in 30 s", E_FAIL);
    }
    OK(ID3D12Device_GetDeviceRemovedReason(dev));
}
static void set_common(void)
{
    ID3D12DescriptorHeap *h = heap;
    CL(SetDescriptorHeaps, 1, &h);
    CL(SetGraphicsRootSignature, rs);
    CL(SetComputeRootSignature, rs);
    CL(SetGraphicsRootDescriptorTable, 2, gpuh(0));
    CL(SetComputeRootDescriptorTable, 2, gpuh(0));
    CL(SetGraphicsRootDescriptorTable, 3, gpuh(U8));
    CL(SetComputeRootDescriptorTable, 3, gpuh(U8));
    CL(IASetPrimitiveTopology, D3D_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
}
static void begin(void)
{
    wait_for(fr[cur].fence);
    OK(ID3D12CommandAllocator_Reset(fr[cur].alloc));
    OK(CL(Reset, fr[cur].alloc, NULL));
    fr[cur].used = fr[cur].marks = 0;
    set_common();
}
static void submit(void)
{
    ID3D12CommandList *l = (ID3D12CommandList *)cl;
    OK(CL(Close));
    Q(ExecuteCommandLists, 1, &l);
    OK(Q(Signal, fence, ++fence_val));
    fr[cur].fence = fence_val;
}
static void *map_again(ID3D12Resource *b, SIZE_T size)
{
    const D3D12_RANGE none = { 0, 0 }, all = { 0, size };
    void *p;
    ID3D12Resource_Unmap(b, 0, &none);
    OK(ID3D12Resource_Map(b, 0, &all, &p));
    return p;
}
/* The GPU is idle here. "stale" gives the checks what the CPU read first, and tells an old CPU cache line from a GPU write
 * that lands after the fence. It reads, waits 100 ms, reads through the same pointer, calls Map() at once and reads, waits
 * 100 ms, calls Map() and reads again. Both waits are without any access to the buffer.
 *   cache      still old after the first wait, correct after the Map(): the Map() helped, not the time
 *   late       still changed in the 100 ms after the Map()
 *   undecided  correct after the first wait without a Map(): a late write, or the CPU dropped the line
 * The last loop also puts the buffer back into the CPU caches, as the check before it does in a normal run. */
static void read_again(void)
{
    static UINT mapped[CHECKED / 4];
    static unsigned char moved[CHECKED / 4];
    UINT *r = (UINT *)check_map, n[3] = { 0 };
    volatile const UINT *v = check_live;
    double t;
    if (remap == 1) {
        check_live = map_again(check_rb, CHECKED);
        t = now();
        memcpy(r, check_live, CHECKED);
        printf("FL12: readback copy_us=%.0f bytes=%u\n", (now() - t) * 1e6, CHECKED);
        return;
    }
    for (UINT i = 0; i < CHECKED / 4; i++) r[i] = v[i];
    for (t = now(); now() - t < 0.1;) {} /* busy: a sleeping core can drop its caches */
    for (UINT i = 0; i < CHECKED / 4; i++) moved[i] = v[i] != r[i];
    t = now();
    v = check_live = map_again(check_rb, CHECKED);
    t = now() - t;
    for (UINT i = 0; i < CHECKED / 4; i++) mapped[i] = v[i];
    Sleep(100);
    v = check_live = map_again(check_rb, CHECKED);
    for (UINT i = 0; i < CHECKED / 4; i++) {
        static const char *const kind[3] = { "cache", "undecided", "late" };
        UINT c = v[i], k = mapped[i] != c ? 2 : moved[i];
        if (r[i] == c && k != 2) continue;
        if (n[0] + n[1] + n[2] < 64)
            printf("FL12: stale byte=%u %s read=%08x after_remap=%08x after_wait=%08x\n", i * 4, kind[k], r[i], mapped[i], c);
        n[k]++;
    }
    if (n[0] + n[1] + n[2])
        printf("FL12: stale words=%u cache=%u undecided=%u late=%u map_us=%.0f\n", n[0] + n[1] + n[2], n[0], n[1], n[2], t * 1e6);
}
static void submit_wait(void)
{
    submit();
    wait_for(fence_val);
    if (remap) read_again();
}

static void consts(int compute, UINT a, UINT b, UINT c, UINT d)
{
    UINT v[4] = { a, b, c, d };
    if (compute) CL(SetComputeRoot32BitConstants, 0, 4, v, 0);
    else CL(SetGraphicsRoot32BitConstants, 0, 4, v, 0);
}
static void send_frame_cb(void)
{
    memcpy(upload(sizeof(fc), &frame_cb, NULL), &fc, sizeof(fc));
    CL(SetGraphicsRootConstantBufferView, 1, frame_cb);
    CL(SetComputeRootConstantBufferView, 1, frame_cb);
}
static void viewport(UINT w, UINT h)
{
    D3D12_VIEWPORT v = { 0, 0, (float)w, (float)h, 0, 1 };
    D3D12_RECT r = { 0, 0, (LONG)w, (LONG)h };
    CL(RSSetViewports, 1, &v);
    CL(RSSetScissorRects, 1, &r);
}
static void targets(const D3D12_CPU_DESCRIPTOR_HANDLE *rt, int depth)
{
    CL(OMSetRenderTargets, rt ? 1 : 0, rt, FALSE, depth ? &dsv : NULL);
}
static void draw(ID3D12PipelineState *p, UINT n, UINT inst)
{
    CL(SetPipelineState, p);
    CL(DrawInstanced, n, inst, 0, 0);
}
/* Ends the GPU time of a pass; mark(NULL) starts the frame. */
static void mark(const char *name)
{
    int n = fr[cur].marks++;
    if (name) pass_name[n - 1] = name;
    CL(EndQuery, ts_heap, D3D12_QUERY_TYPE_TIMESTAMP, cur * 16 + n);
}
static void camera(v3 pos, v3 at, float fov, float t)
{
    v3 f = norm(sub(at, pos)), r = norm(cross(V(0, 1, 0), f)), u = cross(f, r);
    float ty = tanf(fov * 0.5f), tx = ty * W / H;
    const float vp[4][4] = { { r.x / tx, r.y / tx, r.z / tx, -dot(r, pos) / tx }, { u.x / ty, u.y / ty, u.z / ty, -dot(u, pos) / ty },
                             { 0, 0, 0, 0.2f }, { f.x, f.y, f.z, -dot(f, pos) } }; /* reversed z, near 0.2, no far plane */
    memcpy(fc.vp, vp, sizeof(vp));
    fc.cam[0] = pos.x; fc.cam[1] = pos.y; fc.cam[2] = pos.z; fc.cam[3] = t;
    fc.rx[0] = r.x * tx; fc.rx[1] = r.y * tx; fc.rx[2] = r.z * tx; fc.rx[3] = tx;
    fc.ry[0] = u.x * ty; fc.ry[1] = u.y * ty; fc.ry[2] = u.z * ty; fc.ry[3] = ty;
    fc.rz[0] = f.x; fc.rz[1] = f.y; fc.rz[2] = f.z;
}
/* Sphere against the view frustum. */
static int visible(v3 p, float r)
{
    v3 d = sub(p, V(fc.cam[0], fc.cam[1], fc.cam[2]));
    float tx = fc.rx[3], ty = fc.ry[3], z = d.x * fc.rz[0] + d.y * fc.rz[1] + d.z * fc.rz[2];
    float x = (d.x * fc.rx[0] + d.y * fc.rx[1] + d.z * fc.rx[2]) / tx, y = (d.x * fc.ry[0] + d.y * fc.ry[1] + d.z * fc.ry[2]) / ty;
    return z > -r && fabsf(x) <= z * tx + r * sqrtf(1 + tx * tx) && fabsf(y) <= z * ty + r * sqrtf(1 + ty * ty);
}

/* ---- pipelines ---- */
enum { DEPTH = 1, DEPTH_RO = 2, BLEND = 4, PREMUL = 8, CONS = 16, CULL = 32 };
static ID3D12PipelineState *gpso(D3D12_SHADER_BYTECODE vs, D3D12_SHADER_BYTECODE ps, DXGI_FORMAT rt, int fl)
{
    D3D12_GRAPHICS_PIPELINE_STATE_DESC g;
    ID3D12PipelineState *p;
    memset(&g, 0, sizeof(g));
    g.pRootSignature = rs;
    g.VS = vs;
    g.PS = ps;
    D3D12_RENDER_TARGET_BLEND_DESC *b = &g.BlendState.RenderTarget[0];
    b->BlendEnable = !!(fl & BLEND);
    b->SrcBlend = D3D12_BLEND_SRC_ALPHA;
    b->DestBlend = D3D12_BLEND_INV_SRC_ALPHA;
    b->SrcBlendAlpha = D3D12_BLEND_ONE;
    b->DestBlendAlpha = D3D12_BLEND_ZERO;
    b->BlendOp = b->BlendOpAlpha = D3D12_BLEND_OP_ADD;
    b->LogicOp = D3D12_LOGIC_OP_NOOP;
    b->RenderTargetWriteMask = D3D12_COLOR_WRITE_ENABLE_ALL;
    g.SampleMask = ~0u;
    g.RasterizerState.FillMode = D3D12_FILL_MODE_SOLID;
    g.RasterizerState.CullMode = fl & CULL ? D3D12_CULL_MODE_BACK : D3D12_CULL_MODE_NONE;
    g.RasterizerState.DepthClipEnable = TRUE;
    g.RasterizerState.ConservativeRaster = fl & CONS ? D3D12_CONSERVATIVE_RASTERIZATION_MODE_ON : D3D12_CONSERVATIVE_RASTERIZATION_MODE_OFF;
    if (fl & (DEPTH | DEPTH_RO)) {
        g.DepthStencilState.DepthEnable = TRUE;
        g.DepthStencilState.DepthWriteMask = fl & DEPTH ? D3D12_DEPTH_WRITE_MASK_ALL : D3D12_DEPTH_WRITE_MASK_ZERO;
        g.DepthStencilState.DepthFunc = D3D12_COMPARISON_FUNC_GREATER_EQUAL;
        g.DSVFormat = DXGI_FORMAT_D32_FLOAT;
    }
    g.PrimitiveTopologyType = D3D12_PRIMITIVE_TOPOLOGY_TYPE_TRIANGLE;
    g.NumRenderTargets = rt != DXGI_FORMAT_UNKNOWN;
    g.RTVFormats[0] = rt;
    g.SampleDesc.Count = 1;
    OK(ID3D12Device_CreateGraphicsPipelineState(dev, &g, &IID_ID3D12PipelineState, (void **)&p));
    return p;
}
static ID3D12PipelineState *cpso(D3D12_SHADER_BYTECODE cs)
{
    D3D12_COMPUTE_PIPELINE_STATE_DESC c = { .pRootSignature = rs, .CS = cs };
    ID3D12PipelineState *p;
    OK(ID3D12Device_CreateComputePipelineState(dev, &c, &IID_ID3D12PipelineState, (void **)&p));
    return p;
}
/* Records a self-check result. The first failure is the reason in the last line. */
static void result(const char *name, int ok, const char *fmt, ...)
{
    char d[300];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(d, sizeof(d), fmt, ap);
    va_end(ap);
    printf("FL12: check %s %s %s\n", name, ok ? "PASS" : "FAIL", d);
    if (!ok && !fail_reason) fail_reason = name;
}
static void color_target(DXGI_FORMAT f, D3D12_RESOURCE_FLAGS fl, ID3D12Resource **color)
{
    ID3D12Resource *d = mktex(DXGI_FORMAT_D32_FLOAT, W, H, D3D12_RESOURCE_FLAG_ALLOW_DEPTH_STENCIL, ST(DEPTH_WRITE));
    *color = mktex(f, W, H, D3D12_RESOURCE_FLAG_ALLOW_RENDER_TARGET | fl, ST(RENDER_TARGET));
    rt_color = cpuh(rtvs, 2, rtv_inc);
    ID3D12Device_CreateRenderTargetView(dev, *color, NULL, rt_color);
    dsv = cpuh(dsvs, 0, 0);
    ID3D12Device_CreateDepthStencilView(dev, d, NULL, dsv);
}

/* ================================================================ scene 12_0 */
#define GRID 257
#define CHUNK 16
#define VT 8192
#define TILES 256           /* heap size in 64 KB tiles */
#define ALL_TILES 5461      /* tiles of mips 0-6 */
#define STREAMED 5440       /* tiles of mips 0-3 */
#define SAMPLES 8           /* checked texels per tile */
static ID3D12Resource *s0_color, *s0_post, *s0_vt, *s0_chk, *s0_typed;
static ID3D12Heap *tile_heap;
static ID3D12PipelineState *p_tile, *p_post, *p_tilecheck, *p_typed, *p_terrain, *p_tree, *p_water, *p_sky;
static D3D12_INDEX_BUFFER_VIEW ibv;
static float hgt[GRID * GRID];
static UINT ntrees;
static int fixed_tiles;     /* always mapped: mips 4 and up */
static short slot_of[STREAMED]; /* heap tile, or -1 */
static int tile_at[TILES];  /* streamed tile in each heap tile, or -1 */
static unsigned wanted[STREAMED], want_id;
static unsigned total_updates, resident;
static const int mip_base[5] = { 0, 4096, 5120, 5376, 5440 };

static UINT hash1(UINT x) { x = (x ^ (x >> 16)) * 0x45d9f3b; x = (x ^ (x >> 16)) * 0x45d9f3b; return x ^ (x >> 16); }
static float rnd(UINT x) { return (float)(hash1(x) & 0xffff) / 65535.0f; }
static float cell(int x, int y) { return rnd((UINT)x * 73856093u ^ (UINT)y * 19349663u); }
static float noise(float x, float y)
{
    int i = (int)floorf(x), j = (int)floorf(y);
    float u = x - i, v = y - j, a, b;
    u = u * u * (3 - 2 * u);
    v = v * v * (3 - 2 * v);
    a = cell(i, j) + (cell(i + 1, j) - cell(i, j)) * u;
    b = cell(i, j + 1) + (cell(i + 1, j + 1) - cell(i, j + 1)) * u;
    return a + (b - a) * v;
}
static float height(float x, float z) /* metres; the sea is at 0 */
{
    float d = sqrtf((x - 256) * (x - 256) + (z - 256) * (z - 256)) / 256, hills = 0, ridge = 0, a = 0.5f, f = 0.0085f, w = 1;
    for (int i = 0; i < 6; i++) {
        float n = noise(x * f + 31.7f * i, z * f + 11.3f * i), r = 1 - fabsf(2 * n - 1);
        hills += a * n;
        ridge += a * r * r * w;
        w = clampf(r * r * 1.6f, 0, 1);
        a *= 0.42f;
        f *= 2.05f;
    }
    d += (noise(x * 0.013f + 5, z * 0.013f) - 0.5f) * 0.45f;
    return smooth(0.98f, 0.62f, d) * (9 + hills * 16 + ridge * 92 * smooth(0.72f, 0.2f, d)) - 9;
}
static float hat(float x, float z)
{
    int i = (int)clampf(x / 2, 0, GRID - 1), j = (int)clampf(z / 2, 0, GRID - 1);
    return hgt[j * GRID + i];
}
static UINT tile_hash(UINT x, UINT y, UINT mip) /* alpha of every texel, as in the shader */
{
    return ((x * 73856093u ^ y * 19349663u ^ mip * 83492791u) * 0x9E3779B1u >> 24) | 1;
}

typedef struct { int mip, x, y; } tile;
static void map_tiles(const tile *t, const UINT *slot, UINT n) /* slot NULL: unmap */
{
    D3D12_TILED_RESOURCE_COORDINATE c[TILES];
    D3D12_TILE_REGION_SIZE sz[TILES];
    D3D12_TILE_RANGE_FLAGS fl[TILES];
    UINT cnt[TILES], zero[TILES] = { 0 };
    if (!n || !strcmp(control, "nomap") || (!slot && !strcmp(control, "nounmap"))) return;
    for (UINT i = 0; i < n; i++) {
        c[i] = (D3D12_TILED_RESOURCE_COORDINATE){ t[i].x, t[i].y, 0, t[i].mip };
        sz[i] = (D3D12_TILE_REGION_SIZE){ .NumTiles = 1 };
        fl[i] = slot ? D3D12_TILE_RANGE_FLAG_NONE : D3D12_TILE_RANGE_FLAG_NULL;
        cnt[i] = 1;
    }
    Q(UpdateTileMappings, s0_vt, n, c, sz, slot ? tile_heap : NULL, n, fl, slot ? slot : zero, cnt, D3D12_TILE_MAPPING_FLAG_NONE);
}
static void fill_begin(void)
{
    D3D12_RESOURCE_BARRIER br = { .Type = D3D12_RESOURCE_BARRIER_TYPE_ALIASING };
    br.Aliasing.pResourceAfter = s0_vt; /* new tiles reuse memory of old ones */
    CL(ResourceBarrier, 1, &br);
    barrier(s0_vt, SRVS, UAS);
    CL(SetPipelineState, p_tile);
}
static void fill_tile(int mip, int x, int y)
{
    UINT size = VT >> mip, g = (size < 128 ? size + 7 : 128) / 8;
    CL(SetComputeRootDescriptorTable, 3, gpuh(U8 + mip));
    consts(1, x * 128, y * 128, mip, size);
    CL(Dispatch, g, g, 1);
}
/* Maps and fills up to `budget` tiles that the camera needs; tiles it no longer needs give up their memory. */
static UINT stream(UINT budget)
{
    static int need[STREAMED];
    tile in[TILES], out[TILES];
    UINT slot[TILES], n = 0, nout = 0, pending = 0, s = 0;
    v3 c = V(fc.cam[0], fc.cam[1], fc.cam[2]);
    want_id++;
    for (int m = 3; m >= 0; m--) { /* coarse first: it is the fallback of the finer ones */
        int size = 64 >> m;
        float ts = (float)(8 << m), rad = 44.0f * (1 << m);
        int x0 = (int)clampf((c.x - rad) / ts, 0, size - 1), x1 = (int)clampf((c.x + rad) / ts, 0, size - 1);
        int y0 = (int)clampf((c.z - rad) / ts, 0, size - 1), y1 = (int)clampf((c.z + rad) / ts, 0, size - 1);
        for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) {
            int id = mip_base[m] + y * size + x;
            v3 p = V((x + 0.5f) * ts, 0, (y + 0.5f) * ts), d;
            p.y = hat(p.x, p.z);
            d = sub(p, c);
            if (dot(d, d) > (rad + ts * 0.7f) * (rad + ts * 0.7f) || !visible(p, ts * 1.1f)) continue;
            wanted[id] = want_id;
            if (slot_of[id] < 0) need[pending++] = id;
        }
    }
    for (UINT i = 0; i < pending && n < budget; i++) {
        int id = need[i], m = 0, k;
        while (s < TILES && (s < (UINT)fixed_tiles || (tile_at[s] >= 0 && wanted[tile_at[s]] == want_id))) s++;
        if (s == TILES) break;
        if (tile_at[s] >= 0) {
            int o = tile_at[s], om = 0;
            while (o >= mip_base[om + 1]) om++;
            slot_of[o] = -1;
            o -= mip_base[om];
            out[nout++] = (tile){ om, o % (64 >> om), o / (64 >> om) };
            resident--;
        }
        while (id >= mip_base[m + 1]) m++;
        k = id - mip_base[m];
        in[n] = (tile){ m, k % (64 >> m), k / (64 >> m) };
        slot[n++] = s;
        slot_of[id] = (short)s;
        tile_at[s++] = id;
        resident++;
    }
    map_tiles(out, NULL, nout);
    map_tiles(in, slot, n);
    if (n) {
        fill_begin();
        for (UINT i = 0; i < n; i++) fill_tile(in[i].mip, in[i].x, in[i].y);
        barrier(s0_vt, UAS, SRVS);
    }
    total_updates += n + nout;
    return pending - n;
}
#define CAM_R 206
static void camera0(float t)
{
    float a = 2.8f + t * 0.06f, y = 0;
    v3 p = V(256 + cosf(a) * CAM_R, 0, 256 + sinf(a) * CAM_R);
    for (int i = -12; i <= 12; i++) { /* smooth height above the path */
        float b = a + i * 0.02f;
        y += clampf(hat(256 + cosf(b) * CAM_R, 256 + sinf(b) * CAM_R), 0, 99) / 25;
    }
    p.y = y + 19;
    camera(p, V(256 + cosf(a + 0.9f) * 95, 12, 256 + sinf(a + 0.9f) * 95), 1.05f, t);
}

static int init0(void)
{
    static D3D12_SUBRESOURCE_TILING st[14];
    static USHORT idx[CHUNK * CHUNK * 6];
    static float tree[3000][4];
    D3D12_RESOURCE_DESC rd = texdesc(RGBA8, VT, VT, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS);
    D3D12_HEAP_DESC hd = { .SizeInBytes = TILES * 65536, .Properties = { .Type = D3D12_HEAP_TYPE_DEFAULT },
                           .Flags = D3D12_HEAP_FLAG_ALLOW_ONLY_NON_RT_DS_TEXTURES };
    D3D12_PACKED_MIP_INFO pk;
    D3D12_TILE_SHAPE shape;
    UINT total, nst = 14, n = 0, k = 0;
    tile t[32];
    UINT slot[32];

    for (int j = 0; j < GRID; j++) for (int i = 0; i < GRID; i++) hgt[j * GRID + i] = height(i * 2.0f, j * 2.0f);
    for (UINT i = 0; i < 40000 && ntrees < 3000; i++) {
        float x = rnd(i * 3) * 512, z = rnd(i * 3 + 1) * 512, h = hat(x, z);
        float slope = fabsf(hat(x + 2, z) - hat(x - 2, z)) + fabsf(hat(x, z + 2) - hat(x, z - 2));
        if (h < 4 || h > 34 || slope > 2.6f || noise(x * 0.035f, z * 0.035f) < 0.48f) continue;
        tree[ntrees][0] = x;
        tree[ntrees][1] = h - 0.7f;
        tree[ntrees][2] = z;
        tree[ntrees++][3] = 0.9f + 0.9f * rnd(i * 3 + 2);
    }
    for (int j = 0; j < CHUNK; j++) for (int i = 0; i < CHUNK; i++) {
        USHORT v = (USHORT)(j * GRID + i), q[6] = { v, v + GRID, v + 1, v + 1, v + GRID, v + GRID + 1 };
        memcpy(idx + 6 * n++, q, sizeof(q));
    }

    rd.MipLevels = 14;
    rd.Layout = D3D12_TEXTURE_LAYOUT_64KB_UNDEFINED_SWIZZLE;
    OK(ID3D12Device_CreateReservedResource(dev, &rd, SRVS, NULL, &IID_ID3D12Resource, (void **)&s0_vt));
    OK(ID3D12Device_CreateHeap(dev, &hd, &IID_ID3D12Heap, (void **)&tile_heap));
    ID3D12Device_GetResourceTiling(dev, s0_vt, &total, &pk, &shape, &nst, 0, st);
    printf("FL12: tiled texture=%dx%d tiles=%u (%u MB) heap_tiles=%d (%d MB) shape=%ux%u standard_mips=%u packed_mips=%u "
           "packed_tiles=%u\n", VT, VT, total, total / 16, TILES, TILES / 16, shape.WidthInTexels, shape.HeightInTexels,
           pk.NumStandardMips, pk.NumPackedMips, pk.NumTilesForPackedMips);
    if (shape.WidthInTexels != 128 || shape.HeightInTexels != 128 || pk.NumStandardMips < 4 || pk.NumTilesForPackedMips > 128) {
        fail_reason = "tile_layout";
        return 0;
    }
    for (int m = 4; m < pk.NumStandardMips; m++) {
        int s = VT >> m >> 7 ? VT >> m >> 7 : 1;
        for (int y = 0; y < s; y++) for (int x = 0; x < s; x++) { t[k] = (tile){ m, x, y }; slot[k] = k; k++; }
    }
    map_tiles(t, slot, k);
    if (pk.NumTilesForPackedMips && strcmp(control, "nomap")) {
        D3D12_TILED_RESOURCE_COORDINATE c = { 0, 0, 0, pk.NumStandardMips };
        D3D12_TILE_REGION_SIZE sz = { .NumTiles = pk.NumTilesForPackedMips };
        D3D12_TILE_RANGE_FLAGS fl = D3D12_TILE_RANGE_FLAG_NONE;
        UINT cnt = pk.NumTilesForPackedMips;
        Q(UpdateTileMappings, s0_vt, 1, &c, &sz, tile_heap, 1, &fl, &k, &cnt, D3D12_TILE_MAPPING_FLAG_NONE);
    }
    fixed_tiles = k + pk.NumTilesForPackedMips;
    memset(slot_of, -1, sizeof(slot_of));
    memset(tile_at, -1, sizeof(tile_at));

    color_target(RGBA8, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS, &s0_color);
    s0_post = mktex(RGBA8, W, H, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS, UAS);
    s0_typed = mktex(RGBA8, 64, 64, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS, UAS);
    s0_chk = mkbuf(ALL_TILES * SAMPLES * 8, D3D12_HEAP_TYPE_DEFAULT);
    srv_tex(0, s0_vt, RGBA8, 14);
    srv_tex(1, s0_vt, RGBA8, 14);
    srv_buf(2, static_buf(hgt, sizeof(hgt)), GRID * GRID, 4);
    srv_buf(3, static_buf(tree, sizeof(tree)), 3000, 16);
    ID3D12Resource *ib = mkbuf(sizeof(idx), D3D12_HEAP_TYPE_DEFAULT);
    UINT64 o;
    memcpy(upload(sizeof(idx), NULL, &o), idx, sizeof(idx));
    barrier(ib, ST(COMMON), ST(COPY_DEST));
    CL(CopyBufferRegion, ib, 0, fr[cur].up, o, sizeof(idx));
    barrier(ib, ST(COPY_DEST), ST(INDEX_BUFFER));
    ibv = (D3D12_INDEX_BUFFER_VIEW){ ID3D12Resource_GetGPUVirtualAddress(ib), sizeof(idx), DXGI_FORMAT_R16_UINT };
    uav_tex(U(0), s0_color, RGBA8, 0);
    uav_tex(U(1), s0_post, RGBA8, 0);
    uav_buf(U(2), s0_chk, ALL_TILES * SAMPLES * 2, 4);
    uav_tex(U(3), s0_typed, RGBA8, 0);
    for (int m = 0; m < 14; m++) uav_tex(U8 + m, s0_vt, RGBA8, m);

    p_tile = cpso(SH(cs_tile));
    p_post = cpso(SH(cs_post));
    p_tilecheck = cpso(SH(cs_tilecheck));
    p_typed = cpso(SH(cs_typed));
    p_terrain = gpso(SH(vs_terrain), SH(ps_terrain), RGBA8, DEPTH | CULL);
    p_tree = gpso(SH(vs_tree), SH(ps_tree), RGBA8, DEPTH);
    p_water = gpso(SH(vs_water), SH(ps_water), RGBA8, DEPTH | BLEND);
    p_sky = gpso(SH(vs_full), SH(ps_sky), RGBA8, DEPTH_RO);

    v3 sun = norm(V(-0.55f, 0.42f, 0.50f));
    fc.sun[0] = sun.x; fc.sun[1] = sun.y; fc.sun[2] = sun.z;
    camera0(0);
    send_frame_cb();
    fill_begin();
    for (int m = 4; m < 14; m++) for (int y = 0; y < (VT >> m) || !y; y += 128) for (int x = 0; x < (VT >> m) || !x; x += 128)
        fill_tile(m, x / 128, y / 128);
    barrier(s0_vt, UAS, SRVS);
    while (stream(32)) { submit_wait(); begin(); send_frame_cb(); }
    total_updates = 0;
    return 1;
}
static void frame0(float t)
{
    static const float zero[4];
    camera0(t);
    send_frame_cb();
    stream(6);
    mark("tiles");
    value[0] = resident + fixed_tiles;
    CL(ClearDepthStencilView, dsv, D3D12_CLEAR_FLAG_DEPTH, 0, 0, 0, NULL);
    CL(ClearRenderTargetView, rt_color, zero, 0, NULL);
    targets(&rt_color, 1);
    viewport(W, H);
    CL(SetPipelineState, p_terrain);
    CL(IASetIndexBuffer, &ibv);
    for (int j = 0; j < GRID - 1; j += CHUNK) for (int i = 0; i < GRID - 1; i += CHUNK) {
        if (!visible(V((i + 8) * 2, hat((i + 8) * 2, (j + 8) * 2), (j + 8) * 2), 34)) continue;
        consts(0, j * GRID + i, 0, 0, 0);
        CL(DrawIndexedInstanced, CHUNK * CHUNK * 6, 1, 0, 0, 0);
    }
    draw(p_tree, 54, ntrees);
    draw(p_sky, 3, 1);
    draw(p_water, 6, 1);
    mark("scene");
    barrier(s0_color, ST(RENDER_TARGET), UAS);
    CL(SetPipelineState, p_post);
    CL(Dispatch, W / 8, H / 8, 1);
    barrier(s0_color, UAS, ST(RENDER_TARGET));
    barrier(s0_post, UAS, ST(COPY_SOURCE));
    barrier(back, ST(PRESENT), ST(COPY_DEST));
    CL(CopyResource, back, s0_post);
    barrier(back, ST(COPY_DEST), ST(RENDER_TARGET));
    barrier(s0_post, ST(COPY_SOURCE), UAS);
    mark("post");
}
static void read_check(ID3D12Resource *b, D3D12_RESOURCE_STATES st, UINT size)
{
    barrier(b, st, ST(COPY_SOURCE));
    CL(CopyBufferRegion, check_rb, 0, b, 0, size);
    barrier(b, ST(COPY_SOURCE), st);
}
/* Reads SAMPLES texels of every tile of mips 0-6 through the current mappings and compares status and contents. */
static void check0(void)
{
    static unsigned seed = 1;
    const UINT n = ALL_TILES * SAMPLES, *r = (const UINT *)check_map;
    UINT bad_status = 0, bad_data = 0, bad_zero = 0, mapped = 0, id = 0, bad = 0;
    begin();
    send_frame_cb();
    seed = hash1(seed + 77);
    consts(1, n, 0, seed, SAMPLES);
    barrier(s0_chk, ST(COMMON), UAS);
    CL(SetPipelineState, p_tilecheck);
    CL(Dispatch, (n + 63) / 64, 1, 1);
    read_check(s0_chk, UAS, n * 8);
    submit_wait();
    for (int m = 0; m < 7; m++) for (int y = 0; y < 64 >> m; y++) for (int x = 0; x < 64 >> m; x++, id++) {
        int in = id >= STREAMED || slot_of[id] >= 0;
        mapped += in;
        for (UINT s = 0; s < SAMPLES; s++) {
            UINT i = id * SAMPLES + s, h = hash1(i * 2654435761u ^ seed), c = r[i * 2 + 1];
            bad_status += r[i * 2] != (UINT)in;
            if (in) bad_data += c >> 24 != tile_hash(x * 128 + (h & 127), y * 128 + (h >> 7 & 127), m);
            else bad_zero += c != 0;
        }
    }
    result("tiles", !bad_status && !bad_data && !bad_zero,
           "mapped=%u unmapped=%u samples=%u wrong_residency=%u wrong_contents=%u nonzero_unmapped=%u updates=%u", mapped,
           ALL_TILES - mapped, n, bad_status, bad_data, bad_zero, total_updates);

    begin();
    CL(SetPipelineState, p_typed);
    for (UINT i = 0; i < 3; i++) {
        consts(1, i, 0, 0, 0);
        if (i == 2) barrier(s0_chk, ST(COMMON), UAS);
        CL(Dispatch, 8, 8, 1);
        uav_barrier(s0_typed);
    }
    read_check(s0_chk, UAS, 64 * 64 * 4);
    submit_wait();
    for (UINT y = 0; y < 64; y++) for (UINT x = 0; x < 64; x++) {
        UINT v[4] = { x * 4 + 3, y * 4, x + y * 3, 255 - x }, w = 0;
        for (int k = 0; k < 4; k++) w |= ((v[(k + 1) & 3] * 5 + 17) & 255) << (8 * k);
        bad += w != r[y * 64 + x];
    }
    result("typed_uav_load", !bad, "R8G8B8A8_UNORM texels=4096 wrong=%u", bad);
}

/* ================================================================ scene 12_1 */
#define VN 48
#define SEG 128
#define SIDES 12
#define GRID_WORDS (VN * VN * VN / 32)
#define BOX 1.6f
#define SPHERES 44
#define PANELS 12
#define ROV_N 256
#define ROV_TRIS 96
typedef struct { v3 p; UINT q; v3 n; UINT pad; } vert;
static vert knot[2][SEG * SIDES]; /* per frame in flight, kept as the CPU reference */
static ID3D12Resource *s1_color, *s1_layers, *s1_kbuf, *s1_grid, *s1_chain, *s1_blend;
static ID3D12PipelineState *p_vox, *p_knot, *p_floor, *p_voxbox, *p_back, *p_sphere, *p_panel, *p_resolve, *p_rov[2];
static const char *rov_control = "not_run";

static void make_knot(vert *v, float t)
{
    float ca = cosf(t * 0.7f), sa = sinf(t * 0.7f), cb = cosf(t * 0.43f), sb = sinf(t * 0.43f);
    for (int s = 0; s < SEG; s++) {
        v3 p[2], T, N, B;
        for (int k = 0; k < 2; k++) {
            float a = (s + k * 0.5f) * 6.2831853f / SEG, r = cosf(3 * a) + 2;
            p[k] = V(r * cosf(2 * a) * 0.41f, r * sinf(2 * a) * 0.41f, -sinf(3 * a) * 0.41f);
        }
        T = norm(sub(p[1], p[0]));
        B = norm(cross(T, add(p[1], p[0])));
        N = cross(B, T);
        for (int k = 0; k < SIDES; k++) {
            float a = k * 6.2831853f / SIDES, r = 0.2f + 0.035f * sinf(t * 2 + s * 6.2831853f * 4 / SEG);
            v3 n = add(mul(N, cosf(a)), mul(B, sinf(a))), q = add(p[0], mul(n, r));
            vert *o = &v[s * SIDES + k];
            UINT c[3];
            n = V(n.x * ca + n.z * sa, n.y, n.z * ca - n.x * sa);
            q = V(q.x * ca + q.z * sa, q.y, q.z * ca - q.x * sa);
            o->n = V(n.x, n.y * cb - n.z * sb, n.y * sb + n.z * cb);
            o->p = V(q.x, q.y * cb - q.z * sb, q.y * sb + q.z * cb);
            for (int i = 0; i < 3; i++) c[i] = (UINT)clampf(((&o->p.x)[i] + BOX) * (VN * 8 / (2 * BOX)) + 0.5f, 1, VN * 8 - 1);
            o->q = c[0] | c[1] << 9 | c[2] << 18;
        }
    }
}
/* Same integer test as tri_voxel() in the shader. Units: 1/16 voxel, voxel centre at 0. */
static int sep(int a, int b, int c, int r)
{
    int lo = a < b ? a : b, hi = a > b ? a : b;
    return (lo < c ? lo : c) >= r || (hi > c ? hi : c) <= -r;
}
static int tri_voxel(const int v[3][3], const int n[3])
{
    int s = 8 * (abs(n[0]) + abs(n[1]) + abs(n[2]));
    for (int k = 0; k < 3; k++) if (sep(v[0][k], v[1][k], v[2][k], 8)) return 0;
    if (abs(n[0] * v[0][0] + n[1] * v[0][1] + n[2] * v[0][2]) >= s) return 0;
    for (int i = 0; i < 3; i++) for (int k = 0; k < 3; k++) {
        int a = (k + 1) % 3, b = (k + 2) % 3, ea = v[(i + 1) % 3][a] - v[i][a], eb = v[(i + 1) % 3][b] - v[i][b];
        if (sep(ea * v[0][b] - eb * v[0][a], ea * v[1][b] - eb * v[1][a], ea * v[2][b] - eb * v[2][a], 8 * (abs(ea) + abs(eb)))) return 0;
    }
    return 1;
}
static void voxel_reference(const vert *k, UINT *grid)
{
    static const int cs[6] = { 0, 1, 0, 0, 1, 1 }, ca[6] = { 0, 0, 1, 1, 0, 1 };
    memset(grid, 0, GRID_WORDS * 4);
    for (int t = 0; t < SEG * SIDES * 2; t++) {
        int c[3][3], lo[3], hi[3], v[3][3], n[3], q = t / 2;
        for (int i = 0; i < 3; i++) {
            int j = t % 2 * 3 + i;
            UINT p = k[(q / SIDES + cs[j]) % SEG * SIDES + (q % SIDES + ca[j]) % SIDES].q;
            for (int a = 0; a < 3; a++) c[i][a] = p >> (9 * a) & 511;
        }
        for (int a = 0; a < 3; a++) {
            int b = (a + 1) % 3, d = (a + 2) % 3;
            lo[a] = hi[a] = c[0][a];
            for (int i = 1; i < 3; i++) { if (c[i][a] < lo[a]) lo[a] = c[i][a]; if (c[i][a] > hi[a]) hi[a] = c[i][a]; }
            n[a] = 4 * ((c[1][b] - c[0][b]) * (c[2][d] - c[1][d]) - (c[1][d] - c[0][d]) * (c[2][b] - c[1][b]));
        }
        if (!n[0] && !n[1] && !n[2]) continue;
        for (int z = lo[2] / 8; z <= hi[2] / 8 && z < VN; z++) for (int y = lo[1] / 8; y <= hi[1] / 8 && y < VN; y++)
            for (int x = lo[0] / 8; x <= hi[0] / 8 && x < VN; x++) {
                const int m[3] = { x, y, z };
                int w = x + VN * (y + VN * z);
                for (int i = 0; i < 3; i++) for (int a = 0; a < 3; a++) v[i][a] = 2 * c[i][a] - 16 * m[a] - 8;
                if (tri_voxel(v, n)) grid[w >> 5] |= 1u << (w & 31);
            }
    }
}
static void camera1(float t)
{
    float a = -1.5708f + 0.55f * sinf(t * 0.21f);
    camera(V(cosf(a) * 8.2f, 3.3f + 0.5f * sinf(t * 0.17f), sinf(a) * 8.2f), V(0, 1.35f, 0), 0.82f, t);
}
static void voxelize(const vert *v)
{
    D3D12_GPU_VIRTUAL_ADDRESS va;
    UINT64 zero;
    memcpy(upload(sizeof(knot[0]), &va, NULL), v, sizeof(knot[0]));
    memset(upload(GRID_WORDS * 4, NULL, &zero), 0, GRID_WORDS * 4);
    barrier(s1_grid, SRVS, ST(COPY_DEST));
    CL(CopyBufferRegion, s1_grid, 0, fr[cur].up, zero, GRID_WORDS * 4);
    barrier(s1_grid, ST(COPY_DEST), UAS);
    CL(SetGraphicsRootShaderResourceView, 4, va);
    targets(NULL, 0);
    viewport(VN, VN);
    draw(p_vox, SEG * SIDES * 6, 1);
    barrier(s1_grid, UAS, SRVS);
}
static int init1(void)
{
    const int norov = !strcmp(control, "norov"), cons = strcmp(control, "nocons") ? CONS : 0;
    const DXGI_FORMAT hdr = DXGI_FORMAT_R11G11B10_FLOAT;
    color_target(hdr, 0, &s1_color);
    s1_layers = mktex(DXGI_FORMAT_R32_UINT, W, H, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS, UAS);
    s1_chain = mktex(DXGI_FORMAT_R32_UINT, ROV_N, ROV_N, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS, UAS);
    s1_blend = mktex(DXGI_FORMAT_R32_UINT, ROV_N, ROV_N, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS, UAS);
    s1_kbuf = mkbuf(W * H * 32, D3D12_HEAP_TYPE_DEFAULT);
    s1_grid = mkbuf(GRID_WORDS * 4, D3D12_HEAP_TYPE_DEFAULT);
    barrier(s1_grid, ST(COMMON), SRVS);
    uav_tex(U(1), s1_layers, DXGI_FORMAT_R32_UINT, 0);
    uav_buf(U(2), s1_kbuf, W * H, 32);
    uav_tex(U(3), s1_chain, DXGI_FORMAT_R32_UINT, 0);
    uav_tex(U(4), s1_blend, DXGI_FORMAT_R32_UINT, 0);
    uav_buf(U(5), s1_grid, GRID_WORDS, 0);
    srv_buf(4, s1_grid, GRID_WORDS, 4);
    srv_tex(5, s1_color, hdr, 1);
    srv_tex(6, s1_layers, DXGI_FORMAT_R32_UINT, 1);
    srv_buf(7, s1_kbuf, W * H, 32);
    p_vox = gpso(SH(vs_vox), SH(ps_vox), DXGI_FORMAT_UNKNOWN, cons);
    p_knot = gpso(SH(vs_knot), SH(ps_knot), hdr, DEPTH);
    p_floor = gpso(SH(vs_floor), SH(ps_floor), hdr, DEPTH);
    p_voxbox = gpso(SH(vs_voxbox), SH(ps_voxbox), hdr, DEPTH | CULL);
    p_back = gpso(SH(vs_full), SH(ps_back), hdr, DEPTH_RO);
    p_sphere = gpso(SH(vs_sphere), norov ? SH(ps_glass_norov) : SH(ps_glass), DXGI_FORMAT_UNKNOWN, DEPTH_RO);
    p_panel = gpso(SH(vs_panel), norov ? SH(ps_glass_norov) : SH(ps_glass), DXGI_FORMAT_UNKNOWN, DEPTH_RO);
    p_resolve = gpso(SH(vs_full), SH(ps_resolve), RGBA8, 0);
    p_rov[0] = gpso(SH(vs_rovchk), SH(ps_rovchk), DXGI_FORMAT_UNKNOWN, 0);
    p_rov[1] = gpso(SH(vs_rovchk), SH(ps_rovchk_norov), DXGI_FORMAT_UNKNOWN, 0);
    v3 sun = norm(V(-0.35f, 0.9f, -0.30f));
    fc.sun[0] = sun.x; fc.sun[1] = sun.y; fc.sun[2] = sun.z;
    camera1(0);
    make_knot(knot[cur], 0);
    voxelize(knot[cur]);
    return 1;
}
static void frame1(float t)
{
    static const float zero[4];
    camera1(t);
    send_frame_cb();
    make_knot(knot[cur], t);
    voxelize(knot[cur]);
    barrier(s1_grid, SRVS, ST(COPY_SOURCE));
    CL(CopyBufferRegion, fr[cur].rb, 256, s1_grid, 0, GRID_WORDS * 4);
    barrier(s1_grid, ST(COPY_SOURCE), SRVS);
    mark("voxelize");
    CL(ClearDepthStencilView, dsv, D3D12_CLEAR_FLAG_DEPTH, 0, 0, 0, NULL);
    CL(ClearRenderTargetView, rt_color, zero, 0, NULL);
    targets(&rt_color, 1);
    viewport(W, H);
    draw(p_knot, SEG * SIDES * 6, 1);
    draw(p_voxbox, 36, 1);
    draw(p_floor, 6, 1);
    draw(p_back, 3, 1);
    mark("opaque");
    clear_uint(U(1), s1_layers);
    uav_barrier(s1_layers);
    barrier(s1_kbuf, ST(COMMON), UAS);
    targets(NULL, 1);
    CL(BeginQuery, occ_heap, D3D12_QUERY_TYPE_OCCLUSION, cur);
    draw(p_sphere, 20 * 12 * 6, SPHERES);
    draw(p_panel, 6, PANELS);
    CL(EndQuery, occ_heap, D3D12_QUERY_TYPE_OCCLUSION, cur);
    mark("glass");
    barrier(s1_layers, UAS, SRVS);
    barrier(s1_kbuf, UAS, SRVS);
    barrier(s1_color, ST(RENDER_TARGET), SRVS);
    barrier(back, ST(PRESENT), ST(RENDER_TARGET));
    targets(&rt_back, 0);
    draw(p_resolve, 3, 1);
    barrier(s1_layers, SRVS, UAS);
    barrier(s1_kbuf, SRVS, ST(COMMON));
    barrier(s1_color, SRVS, ST(RENDER_TARGET));
    mark("resolve");
}

/* Twice the signed area of (a, b, p) with p at a pixel centre; everything in half pixels. */
static int covers(const int *t, int x, int y)
{
    int a[2] = { t[0] * 2, t[1] * 2 }, b[2] = { t[2] * 2, t[3] * 2 }, c[2] = { t[4] * 2, t[5] * 2 }, *v[4] = { a, b, c, a };
    if ((b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]) < 0) { v[1] = c; v[2] = b; }
    for (int i = 0; i < 3; i++) {
        int dx = v[i + 1][0] - v[i][0], dy = v[i + 1][1] - v[i][1], e = dx * (2 * y + 1 - v[i][1]) - dy * (2 * x + 1 - v[i][0]);
        if (e < 0 || (!e && !(dy < 0 || (!dy && dx > 0)))) return 0; /* top-left rule */
    }
    return 1;
}
/* Draws ROV_TRIS overlapping triangles in one call; returns the number of pixels that differ from the CPU result. */
static UINT rov_round(int norov, UINT loops, double *ms)
{
    static int tri[ROV_TRIS][6];
    D3D12_GPU_VIRTUAL_ADDRESS va;
    UINT A = 1, C = 0, bad = 0;
    for (int i = 0; i < ROV_TRIS; i++) {
        static const int full[6] = { 0, 0, 2 * ROV_N, 0, 0, 2 * ROV_N };
        for (int k = 0; k < 6; k++) tri[i][k] = i % 3 ? (int)(hash1(i * 6 + k + 1000) % 384) - 64 : full[k];
    }
    for (UINT i = 0; i < loops; i++) { C = C * 1664525u + 1013904223u; A *= 1664525u; } /* the shader's loop in one step */
    begin();
    memcpy(upload(sizeof(tri), &va, NULL), tri, sizeof(tri));
    clear_uint(U(3), s1_chain);
    clear_uint(U(4), s1_blend);
    uav_barrier(NULL);
    CL(SetGraphicsRootShaderResourceView, 5, va);
    consts(0, loops, 0, 0, 0);
    targets(NULL, 0);
    viewport(ROV_N, ROV_N);
    draw(p_rov[norov], 3, ROV_TRIS);
    ID3D12Resource *t[2] = { s1_chain, s1_blend };
    for (int i = 0; i < 2; i++) {
        D3D12_TEXTURE_COPY_LOCATION s = { .pResource = t[i], .Type = D3D12_TEXTURE_COPY_TYPE_SUBRESOURCE_INDEX };
        D3D12_TEXTURE_COPY_LOCATION d = { .pResource = check_rb, .Type = D3D12_TEXTURE_COPY_TYPE_PLACED_FOOTPRINT };
        d.PlacedFootprint.Offset = i * ROV_N * ROV_N * 4;
        d.PlacedFootprint.Footprint = (D3D12_SUBRESOURCE_FOOTPRINT){ DXGI_FORMAT_R32_UINT, ROV_N, ROV_N, 1, ROV_N * 4 };
        barrier(t[i], UAS, ST(COPY_SOURCE));
        CL(CopyTextureRegion, &d, 0, 0, 0, &s, NULL);
        barrier(t[i], ST(COPY_SOURCE), UAS);
    }
    *ms = now();
    submit_wait();
    *ms = (now() - *ms) * 1000;
    const UINT *r = (const UINT *)check_map;
    for (int y = 0; y < ROV_N; y++) for (int x = 0; x < ROV_N; x++) {
        UINT v = 0, b = 0;
        for (UINT i = 0; i < ROV_TRIS; i++) {
            UINT k = (i + 1) * 0x9E3779B1u, a = 32 + (k >> 25), o = 0;
            if (!covers(tri[i], x, y)) continue;
            v = (v * A + C) ^ k;
            for (int s = 0; s < 24; s += 8) o |= ((k >> s & 255) * a + (b >> s & 255) * (255 - a) + 127) / 255 << s;
            b = o;
        }
        bad += r[y * ROV_N + x] != v || r[ROV_N * ROV_N + y * ROV_N + x] != b;
    }
    return bad;
}
/* Makes the shader slower, 4 times per round, until a pixel is wrong or the next draw would take more than ROV_MS. */
#define ROV_MS 200
static UINT rov_search(int norov, UINT *loops, double *ms)
{
    for (*loops = 8;; *loops *= 4) {
        UINT bad = rov_round(norov, *loops, ms);
        if (bad || *ms * 4 > ROV_MS || *loops >= 2048) return bad;
    }
}
static void check1(void)
{
    static UINT ref[GRID_WORDS];
    static int done;
    const int norov = !strcmp(control, "norov"), last = frames ? cur ^ 1 : 0;
    const UINT *g = (const UINT *)check_map;
    UINT bad, race, loops, set = 0, miss = 0, extra = 0;
    double ms;
    if (!done++) {
        race = rov_search(1, &loops, &ms);
        rov_control = race ? "race" : "no_race";
        printf("FL12: rov_control=%s unordered_wrong=%u of %u loops=%u ms=%.1f\n", rov_control, race, ROV_N * ROV_N, loops, ms);
        bad = rov_search(norov, &loops, &ms);
        result("rov", !bad, "triangles=%d pixels=%d wrong=%u loops=%u ms=%.1f%s", ROV_TRIS, ROV_N * ROV_N, bad, loops, ms,
               norov ? " (ordering is off)" : "");
    }
    begin();
    read_check(s1_grid, SRVS, GRID_WORDS * 4);
    submit_wait();
    voxel_reference(knot[last], ref);
    for (int i = 0; i < GRID_WORDS; i++) {
        set += __builtin_popcount(ref[i]);
        miss += __builtin_popcount(ref[i] & ~g[i]);
        extra += __builtin_popcount(g[i] & ~ref[i]);
    }
    result("voxels", set && !miss && !extra, "triangles=%d touched=%u missing=%u extra=%u", SEG * SIDES * 2, set, miss, extra);
}

/* ================================================================ scene 12_2 */
#define US 64
#define VS 24
#define VERTS ((US + 1) * (VS + 1))
#define MESHLETS (US / 8 * VS / 8)
#define SHAPES 3
#define NOBJ 20
#define FTEX 2048           /* floor texture; one feedback region is 64x64 texels */
#define CHK 256             /* size of the check target */
#define FMT_MIN_MIP ((DXGI_FORMAT)189) /* DXGI_FORMAT_SAMPLER_FEEDBACK_MIN_MIP_OPAQUE */
#define SH2(n) ((D3D12_SHADER_BYTECODE){ n##_dxil, sizeof(n##_dxil) })
#define CL6(f, ...) ID3D12GraphicsCommandList6_##f(cl6, ##__VA_ARGS__)
#define DEV8(f, ...) ID3D12Device8_##f(dev8, ##__VA_ARGS__)
#define AS_STATE ST(RAYTRACING_ACCELERATION_STRUCTURE)
typedef struct { v3 p, n; } vert2;
typedef struct { float m[3][4], col[4]; UINT shape, pad[3]; } obj2;
static ID3D12Device8 *dev8;
static ID3D12GraphicsCommandList6 *cl6;
static int has_mesh, has_rt, has_vrs, has_fb, no_sm6;
#define CAPS 17
static char cap_line[CAPS][48];
static int cap_ok[CAPS], caps_missing;
static UINT rate_tile, rate_w, rate_h, fb_regions;
static float rate_share[3];
static char missing[400];
static ID3D12Resource *s2_color, *s2_verts, *s2_floor, *s2_rate, *s2_fb[2], *s2_minmip, *s2_stats, *s2_chk, *s2_ratechk;
static ID3D12Resource *s2_blas[SHAPES + 1], *s2_tlas[2], *s2_scratch;
static ID3D12PipelineState *p_obj, *p_floor2, *p_sky2, *p_mips, *p_rate, *p_resolve2, *p_chk[4];
static D3D12_CPU_DESCRIPTOR_HANDLE rt_chk;
static struct { UINT inst, prim; float t; } ray_ref[64][128];

/* Prints every capability that feature level 12_2 needs (the list that vkd3d-proton checks). */
static void caps2(void)
{
    D3D12_FEATURE_DATA_D3D12_OPTIONS1 o1 = { 0 };
    D3D12_FEATURE_DATA_D3D12_OPTIONS2 o2 = { 0 };
    D3D12_FEATURE_DATA_D3D12_OPTIONS3 o3 = { 0 };
    D3D12_FEATURE_DATA_D3D12_OPTIONS5 o5 = { 0 };
    D3D12_FEATURE_DATA_D3D12_OPTIONS6 o6 = { 0 };
    D3D12_FEATURE_DATA_D3D12_OPTIONS7 o7 = { 0 };
    D3D12_FEATURE_DATA_SHADER_MODEL sm = { 0 };
    for (int m = 0x68; m >= 0x60; m--) { /* a runtime rejects models that it does not know */
        sm.HighestShaderModel = (D3D_SHADER_MODEL)m;
        if (SUCCEEDED(ID3D12Device_CheckFeatureSupport(dev, D3D12_FEATURE_SHADER_MODEL, &sm, sizeof(sm)))) break;
        sm.HighestShaderModel = (D3D_SHADER_MODEL)0;
    }
    ID3D12Device_CheckFeatureSupport(dev, D3D12_FEATURE_D3D12_OPTIONS1, &o1, sizeof(o1));
    ID3D12Device_CheckFeatureSupport(dev, D3D12_FEATURE_D3D12_OPTIONS2, &o2, sizeof(o2));
    ID3D12Device_CheckFeatureSupport(dev, D3D12_FEATURE_D3D12_OPTIONS3, &o3, sizeof(o3));
    ID3D12Device_CheckFeatureSupport(dev, D3D12_FEATURE_D3D12_OPTIONS5, &o5, sizeof(o5));
    ID3D12Device_CheckFeatureSupport(dev, D3D12_FEATURE_D3D12_OPTIONS6, &o6, sizeof(o6));
    ID3D12Device_CheckFeatureSupport(dev, D3D12_FEATURE_D3D12_OPTIONS7, &o7, sizeof(o7));
    const struct { const char *name; int have, need; } c[CAPS] = { /* tiers with a minor part are in tenths, the shader model in hex */
        { "raytracing_tier", o5.RaytracingTier, 11 }, { "mesh_shader_tier", o7.MeshShaderTier, 10 },
        { "variable_shading_rate_tier", o6.VariableShadingRateTier, 2 }, { "sampler_feedback_tier", o7.SamplerFeedbackTier, 90 },
        { "shader_model", sm.HighestShaderModel, 0x65 }, { "conservative_rasterization_tier", opt.ConservativeRasterizationTier, 3 },
        { "rasterizer_ordered_views", opt.ROVsSupported, 1 }, { "resource_binding_tier", opt.ResourceBindingTier, 3 },
        { "tiled_resources_tier", opt.TiledResourcesTier, 3 }, { "typed_uav_load", opt.TypedUAVLoadAdditionalFormats, 1 },
        { "logic_op", opt.OutputMergerLogicOp, 1 }, { "wave_ops", o1.WaveOps, 1 }, { "int64_shader_ops", o1.Int64ShaderOps, 1 },
        { "viewport_index_without_gs", opt.VPAndRTArrayIndexFromAnyShaderFeedingRasterizerSupportedWithoutGSEmulation, 1 },
        { "depth_bounds_test", o2.DepthBoundsTestSupported, 1 }, { "copy_queue_timestamps", o3.CopyQueueTimestampQueriesSupported, 1 },
        { "casting_fully_typed_format", o3.CastingFullyTypedFormatSupported, 1 },
    };
    for (int i = 0; i < CAPS; i++) {
        int ok = c[i].have >= c[i].need, hex = c[i].need == 0x65;
        size_t l = strlen(missing);
        printf(hex ? "FL12: cap %s reported=0x%x needed=0x%x %s\n" : "FL12: cap %s reported=%d needed=%d %s\n", c[i].name, c[i].have,
               c[i].need, ok ? "yes" : "no");
        if (!ok) snprintf(missing + l, sizeof(missing) - l, "%s%s", l ? "," : "", c[i].name);
        { /* the same line for the screen, with tiers and the shader model as people write them */
            char v[2][16], name[32];
            int k = 0;
            for (; c[i].name[k] && strcmp(c[i].name + k, "_tier"); k++) name[k] = c[i].name[k] == '_' ? ' ' : c[i].name[k];
            name[k] = 0;
            for (int j = 0; j < 2; j++) {
                int x = j ? c[i].need : c[i].have;
                if (hex) snprintf(v[j], sizeof(v[j]), "%d.%d", x >> 4, x & 15);
                else if (c[i].need >= 10) snprintf(v[j], sizeof(v[j]), "%.1f", x / (c[i].need == 90 ? 100.0 : 10.0));
                else snprintf(v[j], sizeof(v[j]), "%d", x);
            }
            snprintf(cap_line[i], sizeof(cap_line[i]), "%-26s %4s %4s %s", name, v[0], v[1], ok ? "YES" : "NO");
            cap_ok[i] = ok;
            caps_missing += !ok;
        }
    }
    if (!*missing && strcmp(created, "12_2")) strcpy(missing, "feature_level_12_2");
    has_vrs = o6.VariableShadingRateTier >= 2 && o6.ShadingRateImageTileSize >= 8;
    rate_tile = o6.ShadingRateImageTileSize;
    if (sm.HighestShaderModel >= 0x65 && SUCCEEDED(ID3D12Device_QueryInterface(dev, &IID_ID3D12Device8, (void **)&dev8))) {
        has_rt = o5.RaytracingTier >= 11;
        has_mesh = o7.MeshShaderTier >= 10;
        has_fb = o7.SamplerFeedbackTier >= 90;
    }
    if (!*missing && !(has_mesh && has_rt && has_vrs && has_fb)) strcpy(missing, "id3d12device8"); /* a skipped part must never pass */
    no_sm6 = sm.HighestShaderModel < 0x60; /* not even the plain shaders of this scene run: the list only */
    if (no_sm6) has_vrs = 0;
}
static const char *missing_reason(void)
{
    static char d[440];
    snprintf(d, sizeof(d), "reason=missing:%s", missing);
    return d;
}

static float spow(float x, float e) { return x < 0 ? -powf(-x, e) : powf(x, e); }
static void make_shapes(vert2 *o)
{
    for (int s = 0; s < SHAPES; s++) for (int v = 0; v <= VS; v++) for (int u = 0; u <= US; u++, o++) {
        float a = u % US * 6.2831853f / US, b = v * 3.14159265f / VS, ca = cosf(a), sa = sinf(a), cb = cosf(b), sb = sinf(b);
        if (s == 0) { /* torus */
            float c = cosf(v % VS * 6.2831853f / VS), d = sinf(v % VS * 6.2831853f / VS);
            o->n = V(ca * c, d, sa * c);
            o->p = V(ca * (0.74f + 0.27f * c), 0.27f * d, sa * (0.74f + 0.27f * c));
        } else if (s == 1) o->n = o->p = V(ca * sb, cb, sa * sb);
        else { /* rounded cube */
            o->p = mul(V(spow(sb, 0.3f) * spow(ca, 0.3f), spow(cb, 0.3f), spow(sb, 0.3f) * spow(sa, 0.3f)), 0.72f);
            o->n = norm(V(spow(sb, 1.7f) * spow(ca, 1.7f), spow(cb, 1.7f), spow(sb, 1.7f) * spow(sa, 1.7f)));
        }
    }
}
static void make_objects(obj2 *o, float t)
{
    static const float pal[7][4] = { { 0.95f, 0.64f, 0.30f, 0.60f }, { 0.80f, 0.12f, 0.10f, 0.05f }, { 0.90f, 0.90f, 0.93f, 0.70f },
                                     { 0.08f, 0.35f, 0.62f, 0.06f }, { 0.12f, 0.50f, 0.28f, 0.05f }, { 0.85f, 0.45f, 0.35f, 0.55f },
                                     { 0.75f, 0.70f, 0.62f, 0.04f } };
    for (int i = 0; i < NOBJ; i++, o++) {
        int ring = i == 0 ? 0 : i < 8 ? 1 : 2;
        float a = ring == 1 ? (i - 1) * 6.2831853f / 7 + t * 0.10f : (i - 8) * 6.2831853f / 12 - t * 0.06f;
        float d = ring == 0 ? 0 : ring == 1 ? 3.4f : 6.6f, k = ring == 0 ? 1.7f : 0.72f + 0.25f * sinf(i * 2.4f);
        v3 c = V(cosf(a) * d, ring == 0 ? 2.5f : k + 0.35f + 0.3f * sinf(t * 0.9f + i), sinf(a) * d);
        float x = t * (0.3f + 0.07f * (i % 5)) + i, y = 0.5f * sinf(t * 0.5f + i) + (i % 3 ? 0.4f : 1.2f);
        float cx = cosf(x), sx = sinf(x), cy = cosf(y), sy = sinf(y); /* turn about y, then tilt about x */
        const float m[3][4] = { { cx * k, 0, sx * k, c.x }, { sy * sx * k, cy * k, -sy * cx * k, c.y }, { -cy * sx * k, sy * k, cy * cx * k, c.z } };
        memset(o, 0, sizeof(*o));
        memcpy(o->m, m, sizeof(m));
        memcpy(o->col, pal[i % 7], sizeof(o->col));
        o->shape = i % SHAPES;
    }
}
static void camera2(float t)
{
    float a = 0.9f + t * 0.07f;
    camera(V(cosf(a) * 9.6f, 3.4f + 0.7f * sinf(t * 0.19f), sinf(a) * 9.6f), V(0, 1.35f, 0), 0.95f, t);
}

/* ---- acceleration structures */
static ID3D12Resource *mkas(UINT64 size, D3D12_RESOURCE_STATES st)
{
    D3D12_RESOURCE_DESC rd = { .Dimension = D3D12_RESOURCE_DIMENSION_BUFFER, .Width = size, .Height = 1, .DepthOrArraySize = 1,
                               .MipLevels = 1, .SampleDesc = { 1, 0 }, .Layout = D3D12_TEXTURE_LAYOUT_ROW_MAJOR,
                               .Flags = D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS };
    return mkres(D3D12_HEAP_TYPE_DEFAULT, &rd, st);
}
#define SCRATCH (8u << 20)
static void build_as(ID3D12Resource **as, const D3D12_BUILD_RAYTRACING_ACCELERATION_STRUCTURE_INPUTS *in)
{
    D3D12_BUILD_RAYTRACING_ACCELERATION_STRUCTURE_DESC d = { .Inputs = *in };
    if (!*as) {
        D3D12_RAYTRACING_ACCELERATION_STRUCTURE_PREBUILD_INFO pi;
        DEV8(GetRaytracingAccelerationStructurePrebuildInfo, in, &pi);
        if (pi.ScratchDataSizeInBytes > SCRATCH) die("scratch size", E_FAIL);
        *as = mkas((pi.ResultDataMaxSizeInBytes + 255) & ~255ull, AS_STATE);
    }
    if (!s2_scratch) s2_scratch = mkas(SCRATCH, ST(COMMON));
    d.DestAccelerationStructureData = ID3D12Resource_GetGPUVirtualAddress(*as);
    d.ScratchAccelerationStructureData = ID3D12Resource_GetGPUVirtualAddress(s2_scratch);
    CL6(BuildRaytracingAccelerationStructure, &d, 0, NULL);
    uav_barrier(NULL);
}
static void build_blas(ID3D12Resource **as, D3D12_GPU_VIRTUAL_ADDRESS v, UINT nv, UINT stride, D3D12_GPU_VIRTUAL_ADDRESS i, UINT ni)
{
    D3D12_RAYTRACING_GEOMETRY_DESC g = { .Type = D3D12_RAYTRACING_GEOMETRY_TYPE_TRIANGLES, .Flags = D3D12_RAYTRACING_GEOMETRY_FLAG_OPAQUE };
    D3D12_BUILD_RAYTRACING_ACCELERATION_STRUCTURE_INPUTS in = { .Type = D3D12_RAYTRACING_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL,
        .Flags = D3D12_RAYTRACING_ACCELERATION_STRUCTURE_BUILD_FLAG_PREFER_FAST_TRACE, .NumDescs = 1, .DescsLayout = D3D12_ELEMENTS_LAYOUT_ARRAY };
    g.Triangles.IndexFormat = DXGI_FORMAT_R16_UINT;
    g.Triangles.VertexFormat = DXGI_FORMAT_R32G32B32_FLOAT;
    g.Triangles.IndexCount = ni;
    g.Triangles.VertexCount = nv;
    g.Triangles.IndexBuffer = i;
    g.Triangles.VertexBuffer.StartAddress = v;
    g.Triangles.VertexBuffer.StrideInBytes = stride;
    in.pGeometryDescs = &g;
    build_as(as, &in);
}
static void build_tlas(ID3D12Resource **as, const D3D12_RAYTRACING_INSTANCE_DESC *inst, UINT n)
{
    D3D12_BUILD_RAYTRACING_ACCELERATION_STRUCTURE_INPUTS in = { .Type = D3D12_RAYTRACING_ACCELERATION_STRUCTURE_TYPE_TOP_LEVEL,
        .Flags = D3D12_RAYTRACING_ACCELERATION_STRUCTURE_BUILD_FLAG_PREFER_FAST_TRACE, .NumDescs = n, .DescsLayout = D3D12_ELEMENTS_LAYOUT_ARRAY };
    memcpy(upload(n * sizeof(*inst), &in.InstanceDescs, NULL), inst, n * sizeof(*inst));
    if (!strcmp(control, "noaccel")) in.NumDescs = 0;
    build_as(as, &in);
}
static void instance(D3D12_RAYTRACING_INSTANCE_DESC *d, const float m[3][4], UINT id, ID3D12Resource *blas)
{
    memset(d, 0, sizeof(*d));
    memcpy(d->Transform, m, sizeof(d->Transform));
    d->InstanceID = id;
    d->InstanceMask = 0xff;
    d->AccelerationStructure = ID3D12Resource_GetGPUVirtualAddress(blas);
}
/* Two instances of a field of squares at known depths, and the expected hit of each of the 128x64 rays. */
static void build_ray_check(void)
{
    static const float m[2][3][4] = { { { 1, 0, 0, 0 }, { 0, 1, 0, 0 }, { 0, 0, 1, 0 } }, { { 1, 0, 0, 8 }, { 0, 1, 0, 0 }, { 0, 0, 1, 2 } } };
    static const UINT ids[2] = { 5, 9 };
    D3D12_RAYTRACING_INSTANCE_DESC in[2];
    D3D12_GPU_VIRTUAL_ADDRESS va, ia;
    v3 *v = upload(64 * 4 * sizeof(v3), &va, NULL);
    USHORT *ix = upload(64 * 6 * 2, &ia, NULL);
    UINT n = 0;
    for (UINT c = 0; c < 64; c++) {
        UINT h = hash1(c + 5);
        float z = 1 + (h & 15) * 0.25f;
        if (h & 256) continue; /* a hole */
        for (UINT k = 0; k < 4; k++) v[n * 4 + k] = V(c % 8 + (k & 1 ? 0.875f : 0.125f), c / 8 + (k & 2 ? 0.875f : 0.125f), z);
        const USHORT q[6] = { 0, 1, 2, 2, 1, 3 };
        for (int k = 0; k < 6; k++) ix[n * 6 + k] = (USHORT)(n * 4 + q[k]);
        for (UINT k = 0; k < 2; k++) for (UINT y = 1; y < 7; y++) for (UINT x = 1; x < 7; x++) {
            ray_ref[c / 8 * 8 + y][k * 64 + c % 8 * 8 + x].inst = ids[k];
            ray_ref[c / 8 * 8 + y][k * 64 + c % 8 * 8 + x].prim = n;
            ray_ref[c / 8 * 8 + y][k * 64 + c % 8 * 8 + x].t = 1 + z + k * 2;
        }
        n++;
    }
    build_blas(&s2_blas[SHAPES], va, n * 4, sizeof(v3), ia, n * 6);
    for (int k = 0; k < 2; k++) instance(&in[k], m[k], ids[k], s2_blas[SHAPES]);
    build_tlas(&s2_tlas[1], in, 2);
}

/* ---- pipelines and resources */
#define SUB(T) struct { D3D12_PIPELINE_STATE_SUBOBJECT_TYPE t; T v; } __attribute__((aligned(8)))
static ID3D12PipelineState *mesh_pso(D3D12_SHADER_BYTECODE as, D3D12_SHADER_BYTECODE ms, D3D12_SHADER_BYTECODE ps, DXGI_FORMAT rt, int depth)
{
    struct {
        SUB(ID3D12RootSignature *) rs;
        SUB(D3D12_SHADER_BYTECODE) as, ms, ps;
        SUB(D3D12_RASTERIZER_DESC) ra;
        SUB(D3D12_DEPTH_STENCIL_DESC) ds;
        SUB(DXGI_FORMAT) dsv;
        SUB(struct D3D12_RT_FORMAT_ARRAY) rt;
    } p;
    ID3D12PipelineState *o;
    memset(&p, 0, sizeof(p));
    p.rs.t = D3D12_PIPELINE_STATE_SUBOBJECT_TYPE_ROOT_SIGNATURE; p.rs.v = rs;
    p.as.t = D3D12_PIPELINE_STATE_SUBOBJECT_TYPE_AS; p.as.v = as;
    p.ms.t = D3D12_PIPELINE_STATE_SUBOBJECT_TYPE_MS; p.ms.v = ms;
    p.ps.t = D3D12_PIPELINE_STATE_SUBOBJECT_TYPE_PS; p.ps.v = ps;
    p.ra.t = D3D12_PIPELINE_STATE_SUBOBJECT_TYPE_RASTERIZER;
    p.ra.v.FillMode = D3D12_FILL_MODE_SOLID;
    p.ra.v.CullMode = D3D12_CULL_MODE_NONE;
    p.ra.v.DepthClipEnable = TRUE;
    p.ds.t = D3D12_PIPELINE_STATE_SUBOBJECT_TYPE_DEPTH_STENCIL;
    p.ds.v.DepthEnable = depth;
    p.ds.v.DepthWriteMask = D3D12_DEPTH_WRITE_MASK_ALL;
    p.ds.v.DepthFunc = D3D12_COMPARISON_FUNC_GREATER_EQUAL;
    p.dsv.t = D3D12_PIPELINE_STATE_SUBOBJECT_TYPE_DEPTH_STENCIL_FORMAT;
    p.dsv.v = depth ? DXGI_FORMAT_D32_FLOAT : DXGI_FORMAT_UNKNOWN;
    p.rt.t = D3D12_PIPELINE_STATE_SUBOBJECT_TYPE_RENDER_TARGET_FORMATS;
    p.rt.v.NumRenderTargets = 1;
    p.rt.v.RTFormats[0] = rt;
    D3D12_PIPELINE_STATE_STREAM_DESC d = { sizeof(p), &p };
    OK(DEV8(CreatePipelineState, &d, &IID_ID3D12PipelineState, (void **)&o));
    return o;
}
static ID3D12Resource *mkfeedback(UINT slot)
{
    D3D12_HEAP_PROPERTIES hp = { .Type = D3D12_HEAP_TYPE_DEFAULT };
    D3D12_RESOURCE_DESC1 d = { .Dimension = D3D12_RESOURCE_DIMENSION_TEXTURE2D, .Width = FTEX, .Height = FTEX, .DepthOrArraySize = 1,
                               .MipLevels = 12, .Format = FMT_MIN_MIP, .SampleDesc = { 1, 0 },
                               .Flags = D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS, .SamplerFeedbackMipRegion = { 64, 64, 1 } };
    ID3D12Resource *r;
    OK(DEV8(CreateCommittedResource2, &hp, D3D12_HEAP_FLAG_NONE, &d, UAS, NULL, NULL, &IID_ID3D12Resource, (void **)&r));
    DEV8(CreateSamplerFeedbackUnorderedAccessView, s2_floor, r, cpuh(heap, slot, inc));
    DEV8(CreateSamplerFeedbackUnorderedAccessView, s2_floor, r, cpuh(cpu_heap, slot, inc));
    return r;
}
/* Decodes a feedback map into s2_minmip and copies that to buffer b. */
static void decode_feedback(ID3D12Resource *fb, ID3D12Resource *b, UINT64 offset)
{
    D3D12_TEXTURE_COPY_LOCATION s = { .pResource = s2_minmip, .Type = D3D12_TEXTURE_COPY_TYPE_SUBRESOURCE_INDEX };
    D3D12_TEXTURE_COPY_LOCATION d = { .pResource = b, .Type = D3D12_TEXTURE_COPY_TYPE_PLACED_FOOTPRINT };
    d.PlacedFootprint.Offset = offset;
    d.PlacedFootprint.Footprint = (D3D12_SUBRESOURCE_FOOTPRINT){ DXGI_FORMAT_R8_UINT, 32, 32, 1, 256 };
    barrier(fb, UAS, ST(RESOLVE_SOURCE));
    barrier(s2_minmip, SRVS, ST(RESOLVE_DEST));
    CL6(ResolveSubresourceRegion, s2_minmip, ~0u, 0, 0, fb, ~0u, NULL, DXGI_FORMAT_R8_UINT, D3D12_RESOLVE_MODE_DECODE_SAMPLER_FEEDBACK);
    barrier(s2_minmip, ST(RESOLVE_DEST), ST(COPY_SOURCE));
    CL(CopyTextureRegion, &d, 0, 0, 0, &s, NULL);
    barrier(s2_minmip, ST(COPY_SOURCE), SRVS);
    barrier(fb, ST(RESOLVE_SOURCE), UAS);
}
static UINT check_rate(UINT x, UINT y) { static const UINT r[4] = { 0, 1, 4, 5 }; return r[(x + y * 3 + y / 2) & 3]; }
static int init2(void)
{
    static vert2 v[SHAPES * VERTS];
    static USHORT ix[US * VS * 6];
    const DXGI_FORMAT hdr = DXGI_FORMAT_R11G11B10_FLOAT;
    D3D12_RESOURCE_DESC rd = texdesc(RGBA8, FTEX, FTEX, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS);
    UINT n = 0;
    if (dev8) OK(CL(QueryInterface, &IID_ID3D12GraphicsCommandList6, (void **)&cl6));
    else if (has_vrs && FAILED(CL(QueryInterface, &IID_ID3D12GraphicsCommandList6, (void **)&cl6))) has_vrs = 0;
    make_shapes(v);
    for (UINT y = 0; y < VS; y++) for (UINT x = 0; x < US; x++) {
        USHORT a = (USHORT)(y * (US + 1) + x), q[6] = { a, a + 1, a + US + 1, a + US + 1, a + 1, a + US + 2 };
        memcpy(ix + 6 * n++, q, sizeof(q));
    }
    s2_verts = static_buf(v, sizeof(v));
    color_target(hdr, 0, &s2_color);
    if (no_sm6) return 1;
    rd.MipLevels = 12;
    s2_floor = mkres(D3D12_HEAP_TYPE_DEFAULT, &rd, UAS);
    s2_stats = mkbuf(65536, D3D12_HEAP_TYPE_DEFAULT);
    s2_chk = mktex(DXGI_FORMAT_R32_UINT, CHK, CHK, D3D12_RESOURCE_FLAG_ALLOW_RENDER_TARGET, ST(RENDER_TARGET));
    rt_chk = cpuh(rtvs, 3, rtv_inc);
    ID3D12Device_CreateRenderTargetView(dev, s2_chk, NULL, rt_chk);
    srv_tex(0, s2_floor, RGBA8, 12);
    srv_tex(5, s2_color, hdr, 1);
    uav_buf(U(5), s2_stats, 16384, 4);
    for (int m = 0; m < 12; m++) uav_tex(U8 + m, s2_floor, RGBA8, m);

    p_mips = cpso(SH2(cs_floor));
    p_sky2 = gpso(SH2(vs_full), SH2(ps_sky), hdr, DEPTH_RO);
    p_floor2 = gpso(SH2(vs_floor), has_rt ? has_fb ? SH2(ps_floor_rt_fb) : SH2(ps_floor_rt) : has_fb ? SH2(ps_floor_fb) : SH2(ps_floor), hdr, DEPTH);
    p_resolve2 = gpso(SH2(vs_full), SH2(ps_resolve), RGBA8, 0);
    if (has_mesh) {
        p_obj = mesh_pso(SH2(as_obj), SH2(ms_obj), has_rt ? SH2(ps_obj_rt) : SH2(ps_obj), hdr, 1);
        p_chk[0] = mesh_pso(SH2(as_chk), SH2(ms_chk), SH2(ps_chk), DXGI_FORMAT_R32_UINT, 0);
    } else p_obj = gpso(SH2(vs_obj), has_rt ? SH2(ps_obj_rt) : SH2(ps_obj), hdr, DEPTH);
    if (has_rt) {
        D3D12_GPU_VIRTUAL_ADDRESS va = ID3D12Resource_GetGPUVirtualAddress(s2_verts), ia;
        memcpy(upload(sizeof(ix), &ia, NULL), ix, sizeof(ix));
        for (int s = 0; s < SHAPES; s++) build_blas(&s2_blas[s], va + s * VERTS * sizeof(vert2), VERTS, sizeof(vert2), ia, US * VS * 6);
        build_ray_check();
        p_chk[1] = cpso(SH2(cs_rays));
    }
    if (has_vrs) {
        UINT64 o;
        UINT k = CHK / rate_tile;
        unsigned char *m = upload(256 * k, NULL, &o);
        D3D12_TEXTURE_COPY_LOCATION s = { .pResource = fr[cur].up, .Type = D3D12_TEXTURE_COPY_TYPE_PLACED_FOOTPRINT }, d;
        for (UINT y = 0; y < k; y++) for (UINT x = 0; x < k; x++) m[y * 256 + x] = (unsigned char)check_rate(x, y);
        s2_ratechk = mktex(DXGI_FORMAT_R8_UINT, k, k, 0, ST(COPY_DEST));
        s.PlacedFootprint.Offset = o;
        s.PlacedFootprint.Footprint = (D3D12_SUBRESOURCE_FOOTPRINT){ DXGI_FORMAT_R8_UINT, k, k, 1, 256 };
        d = (D3D12_TEXTURE_COPY_LOCATION){ .pResource = s2_ratechk, .Type = D3D12_TEXTURE_COPY_TYPE_SUBRESOURCE_INDEX };
        CL(CopyTextureRegion, &d, 0, 0, 0, &s, NULL);
        barrier(s2_ratechk, ST(COPY_DEST), ST(SHADING_RATE_SOURCE));
        rate_w = (W + rate_tile - 1) / rate_tile;
        rate_h = (H + rate_tile - 1) / rate_tile;
        s2_rate = mktex(DXGI_FORMAT_R8_UINT, rate_w, rate_h, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS, UAS);
        uav_tex(U(0), s2_rate, DXGI_FORMAT_R8_UINT, 0);
        srv_tex(3, s2_rate, DXGI_FORMAT_R8_UINT, 1);
        p_rate = cpso(SH2(cs_rate));
        p_chk[2] = gpso(SH2(vs_full), SH2(ps_ratechk), DXGI_FORMAT_R32_UINT, 0);
    }
    if (has_fb) {
        for (int i = 0; i < 2; i++) s2_fb[i] = mkfeedback(30 + i);
        s2_minmip = mktex(DXGI_FORMAT_R8_UINT, 32, 32, 0, SRVS);
        srv_tex(4, s2_minmip, DXGI_FORMAT_R8_UINT, 1);
        p_chk[3] = cpso(SH2(cs_fbchk));
    }
    CL(SetPipelineState, p_mips);
    for (int m = 0; m < 12; m++) {
        UINT size = FTEX >> m;
        CL(SetComputeRootDescriptorTable, 3, gpuh(U8 + m));
        consts(1, size, 0, 0, 0);
        CL(Dispatch, (size + 7) / 8, (size + 7) / 8, 1);
    }
    barrier(s2_floor, UAS, SRVS);
    v3 sun = norm(V(0.62f, 0.42f, -0.35f));
    fc.sun[0] = sun.x; fc.sun[1] = sun.y; fc.sun[2] = sun.z;
    camera2(0);
    return 1;
}
static void zero_stats(void) /* leaves the buffer in the UAV state */
{
    UINT64 o;
    memset(upload(16, NULL, &o), 0, 16);
    barrier(s2_stats, ST(COMMON), ST(COPY_DEST));
    CL(CopyBufferRegion, s2_stats, 0, fr[cur].up, o, 16);
    barrier(s2_stats, ST(COPY_DEST), UAS);
}
static void shading_rate(ID3D12Resource *image)
{
    const D3D12_SHADING_RATE_COMBINER c[2] = { D3D12_SHADING_RATE_COMBINER_PASSTHROUGH,
                                               image ? D3D12_SHADING_RATE_COMBINER_OVERRIDE : D3D12_SHADING_RATE_COMBINER_PASSTHROUGH };
    CL6(RSSetShadingRate, D3D12_SHADING_RATE_1X1, c);
    CL6(RSSetShadingRateImage, image);
}
static void frame2(float t)
{
    D3D12_GPU_VIRTUAL_ADDRESS va;
    obj2 o[NOBJ];
    if (no_sm6) {
        const float c[4] = { 0.10f, 0.12f, 0.16f, 1 };
        send_frame_cb(); /* the overlay needs it */
        barrier(back, ST(PRESENT), ST(RENDER_TARGET));
        CL(ClearRenderTargetView, rt_back, c, 0, NULL);
        return mark("clear");
    }
    camera2(t);
    send_frame_cb();
    make_objects(o, t);
    memcpy(upload(sizeof(o), &va, NULL), o, sizeof(o));
    CL(SetGraphicsRootShaderResourceView, 4, ID3D12Resource_GetGPUVirtualAddress(s2_verts));
    CL(SetGraphicsRootShaderResourceView, 5, va);
    zero_stats();
    if (has_rt) {
        D3D12_RAYTRACING_INSTANCE_DESC in[NOBJ];
        for (UINT i = 0; i < NOBJ; i++) instance(&in[i], o[i].m, i, s2_blas[o[i].shape]);
        build_tlas(&s2_tlas[0], in, NOBJ);
        CL(SetGraphicsRootShaderResourceView, 6, ID3D12Resource_GetGPUVirtualAddress(s2_tlas[0]));
    }
    mark("accel");
    if (has_vrs) {
        if (frames) {
            barrier(s2_color, ST(RENDER_TARGET), SRVS);
            CL(SetPipelineState, p_rate);
            consts(1, rate_tile, 0, 0, 0);
            CL(Dispatch, (rate_w + 7) / 8, (rate_h + 7) / 8, 1);
            barrier(s2_color, SRVS, ST(RENDER_TARGET));
        } else clear_uint(U(0), s2_rate);
        barrier(s2_rate, UAS, ST(SHADING_RATE_SOURCE));
    }
    mark("rate");
    if (has_fb) {
        clear_uint(30, s2_fb[0]);
        uav_barrier(s2_fb[0]);
        CL(SetGraphicsRootDescriptorTable, 3, gpuh(30));
    }
    CL(ClearDepthStencilView, dsv, D3D12_CLEAR_FLAG_DEPTH, 0, 0, 0, NULL);
    targets(&rt_color, 1);
    viewport(W, H);
    if (has_vrs && strcmp(control, "novrs")) shading_rate(s2_rate);
    if (has_mesh) {
        CL(SetPipelineState, p_obj);
        CL6(DispatchMesh, NOBJ, 1, 1);
    } else draw(p_obj, US * VS * 6, NOBJ);
    draw(p_floor2, 6, 1);
    draw(p_sky2, 3, 1);
    if (has_vrs) shading_rate(NULL);
    mark("scene");
    if (has_fb) decode_feedback(s2_fb[0], fr[cur].rb, 32768);
    barrier(s2_stats, UAS, ST(COPY_SOURCE));
    CL(CopyBufferRegion, fr[cur].rb, 256, s2_stats, 0, 8);
    barrier(s2_stats, ST(COPY_SOURCE), ST(COMMON));
    if (has_vrs) {
        D3D12_TEXTURE_COPY_LOCATION s = { .pResource = s2_rate, .Type = D3D12_TEXTURE_COPY_TYPE_SUBRESOURCE_INDEX };
        D3D12_TEXTURE_COPY_LOCATION d = { .pResource = fr[cur].rb, .Type = D3D12_TEXTURE_COPY_TYPE_PLACED_FOOTPRINT };
        d.PlacedFootprint.Offset = 4096;
        d.PlacedFootprint.Footprint = (D3D12_SUBRESOURCE_FOOTPRINT){ DXGI_FORMAT_R8_UINT, rate_w, rate_h, 1, 256 };
        barrier(s2_rate, ST(SHADING_RATE_SOURCE), ST(COPY_SOURCE));
        CL(CopyTextureRegion, &d, 0, 0, 0, &s, NULL);
        barrier(s2_rate, ST(COPY_SOURCE), SRVS);
    }
    mark("feedback");
    barrier(s2_color, ST(RENDER_TARGET), SRVS);
    barrier(back, ST(PRESENT), ST(RENDER_TARGET));
    targets(&rt_back, 0);
    consts(0, rate_tile, has_vrs, has_fb, 0);
    draw(p_resolve2, 3, 1);
    barrier(s2_color, SRVS, ST(RENDER_TARGET));
    if (has_vrs) barrier(s2_rate, SRVS, UAS);
    mark("resolve");
}
static void collect2(const unsigned char *m)
{
    UINT n[3] = { 0 };
    if (no_sm6) return;
    value[0] = ((const UINT *)(m + 256))[0];
    value[1] = ((const UINT *)(m + 256))[1];
    if (has_vrs) for (UINT y = 0; y < rate_h; y++) for (UINT x = 0; x < rate_w; x++) {
        UINT r = m[4096 + y * 256 + x];
        n[!r ? 0 : r == 5 ? 2 : 1]++;
    }
    for (int i = 0; i < 3 && has_vrs; i++) rate_share[i] = n[i] * 100.0f / (rate_w * rate_h);
    fb_regions = 0;
    for (UINT i = 0; i < 1024 && has_fb; i++) fb_regions += m[32768 + i / 32 * 256 + i % 32] != 255;
}
static void read_chk_target(void)
{
    D3D12_TEXTURE_COPY_LOCATION s = { .pResource = s2_chk, .Type = D3D12_TEXTURE_COPY_TYPE_SUBRESOURCE_INDEX };
    D3D12_TEXTURE_COPY_LOCATION d = { .pResource = check_rb, .Type = D3D12_TEXTURE_COPY_TYPE_PLACED_FOOTPRINT };
    d.PlacedFootprint.Footprint = (D3D12_SUBRESOURCE_FOOTPRINT){ DXGI_FORMAT_R32_UINT, CHK, CHK, 1, CHK * 4 };
    barrier(s2_chk, ST(RENDER_TARGET), ST(COPY_SOURCE));
    CL(CopyTextureRegion, &d, 0, 0, 0, &s, NULL);
    barrier(s2_chk, ST(COPY_SOURCE), ST(RENDER_TARGET));
}
static void check2(void)
{
    static const float zero[4];
    static unsigned char seen[CHK * CHK + 1];
    const UINT *r = (const UINT *)check_map;
    const D3D12_RESOURCE_STATES common = ST(COMMON);
    UINT bad = 0, n = 0;
    if (!has_mesh) printf("FL12: check mesh_shader MISSING\n");
    else {
        begin();
        send_frame_cb();
        CL(ClearRenderTargetView, rt_chk, zero, 0, NULL);
        targets(&rt_chk, 0);
        viewport(CHK, CHK);
        consts(0, !strcmp(control, "nomesh"), 0, 0, 0);
        CL(SetPipelineState, p_chk[0]);
        CL6(DispatchMesh, 16, 1, 1);
        read_chk_target();
        submit_wait();
        for (UINT y = 0; y < CHK; y++) for (UINT x = 0; x < CHK; x++) {
            UINT i = x / 16, g = y / 64, q = y % 64 / 8, fx = x % 16, fy = y % 8;
            UINT want = g <= i % 4 && fx >= 1 && fx < 15 && fy >= 1 && fy < 7 ? 1 + i * 32 + g * 8 + q : 0;
            n += want != 0;
            bad += r[y * CHK + x] != want;
        }
        result("mesh_shader", !bad, "mesh_groups=40 rectangles=320 covered=%u wrong_pixels=%u", n, bad);
    }
    if (!has_rt) printf("FL12: check raytracing MISSING\n");
    else {
        begin();
        send_frame_cb();
        barrier(s2_stats, common, UAS);
        CL(SetComputeRootShaderResourceView, 6, ID3D12Resource_GetGPUVirtualAddress(s2_tlas[1]));
        CL(SetPipelineState, p_chk[1]);
        CL(Dispatch, 16, 8, 1);
        read_check(s2_stats, UAS, 65536);
        submit_wait();
        bad = n = 0;
        for (UINT i = 0; i < 128 * 64; i++) {
            UINT inst = ray_ref[i / 128][i % 128].inst;
            float t;
            memcpy(&t, &r[i * 2 + 1], 4);
            n += inst != 0;
            bad += inst ? r[i * 2] != (inst << 16 | ray_ref[i / 128][i % 128].prim | 0x80000000u) || fabsf(t - ray_ref[i / 128][i % 128].t) > 1e-4f
                        : r[i * 2] != 0;
        }
        result("raytracing", !bad, "rays=8192 expected_hits=%u wrong=%u", n, bad);
    }
    if (!has_vrs) printf("FL12: check variable_shading_rate MISSING\n");
    else {
        UINT want = 0, got;
        begin();
        send_frame_cb();
        zero_stats();
        targets(&rt_chk, 0);
        viewport(CHK, CHK);
        shading_rate(strcmp(control, "novrs") ? s2_ratechk : NULL);
        draw(p_chk[2], 3, 1);
        shading_rate(NULL);
        read_chk_target();
        barrier(s2_stats, UAS, ST(COPY_SOURCE));
        CL(CopyBufferRegion, check_rb, CHK * CHK * 4, s2_stats, 0, 4);
        barrier(s2_stats, ST(COPY_SOURCE), common);
        submit_wait();
        bad = 0;
        got = r[CHK * CHK];
        memset(seen, 0, sizeof(seen));
        for (UINT y = 0; y < CHK; y++) for (UINT x = 0; x < CHK; x++) {
            UINT rate = check_rate(x / rate_tile, y / rate_tile), bx = rate & 4 ? x & ~1u : x, by = rate & 1 ? y & ~1u : y, v = r[y * CHK + x];
            if (bx != x || by != y) bad += v != r[by * CHK + bx];
            else {
                want++;
                bad += v < 1 || v > CHK * CHK || seen[v];
                if (v <= CHK * CHK) seen[v] = 1;
            }
        }
        result("variable_shading_rate", !bad && got == want, "tile=%u invocations=%u expected=%u of %u pixels wrong_pixels=%u", rate_tile, got,
               want, CHK * CHK, bad);
    }
    if (!has_fb) printf("FL12: check sampler_feedback MISSING\n");
    else {
        begin();
        send_frame_cb();
        clear_uint(31, s2_fb[1]);
        uav_barrier(s2_fb[1]);
        CL(SetComputeRootDescriptorTable, 3, gpuh(31));
        consts(1, !strcmp(control, "nofeedback"), 0, 0, 0);
        CL(SetPipelineState, p_chk[3]);
        CL(Dispatch, 4, 4, 1);
        decode_feedback(s2_fb[1], check_rb, 0);
        submit_wait();
        /* The specification allows two styles: a write at level l marks its region only, or the whole block of 2^l x 2^l
         * regions. The map must equal one of the two everywhere. */
        unsigned char want[2][32][32];
        UINT wrong[2] = { 0 };
        memset(want, 255, sizeof(want));
        n = 0;
        for (UINT y = 0; y < 32; y++) for (UINT x = 0; x < 32; x++) {
            UINT h = x * 7 + y * 13 + x * y, l = h / 5 % 4, b = 1u << l;
            if (h % 5) continue;
            n++;
            want[0][y][x] = (unsigned char)l;
            for (UINT v = y & ~(b - 1), i = 0; i < b * b; i++) {
                unsigned char *w = &want[1][v + i / b][(x & ~(b - 1)) + i % b];
                if (l < *w) *w = (unsigned char)l;
            }
        }
        for (UINT k = 0; k < 2; k++) for (UINT i = 0; i < 1024; i++) wrong[k] += check_map[i / 32 * 256 + i % 32] != want[k][i / 32][i % 32];
        result("sampler_feedback", !wrong[0] || !wrong[1], "regions=1024 writes=%u wrong=%u style=%s", n,
               wrong[0] < wrong[1] ? wrong[0] : wrong[1], wrong[0] < wrong[1] ? "region" : "block");
    }
}

/* ================================================================ stats overlay */
static const struct { char c; unsigned char r[7]; } FONT[] = { /* 5x7, bit 4 = left */
    { 'A', { 14, 17, 17, 31, 17, 17, 17 } }, { 'B', { 30, 17, 17, 30, 17, 17, 30 } }, { 'C', { 14, 17, 16, 16, 16, 17, 14 } },
    { 'D', { 30, 17, 17, 17, 17, 17, 30 } }, { 'E', { 31, 16, 16, 30, 16, 16, 31 } }, { 'F', { 31, 16, 16, 30, 16, 16, 16 } },
    { 'G', { 14, 17, 16, 23, 17, 17, 15 } }, { 'H', { 17, 17, 17, 31, 17, 17, 17 } }, { 'I', { 14, 4, 4, 4, 4, 4, 14 } },
    { 'J', { 7, 2, 2, 2, 2, 18, 12 } }, { 'K', { 17, 18, 20, 24, 20, 18, 17 } }, { 'L', { 16, 16, 16, 16, 16, 16, 31 } },
    { 'M', { 17, 27, 21, 21, 17, 17, 17 } }, { 'N', { 17, 25, 25, 21, 19, 19, 17 } }, { 'O', { 14, 17, 17, 17, 17, 17, 14 } },
    { 'P', { 30, 17, 17, 30, 16, 16, 16 } }, { 'Q', { 14, 17, 17, 17, 21, 18, 13 } }, { 'R', { 30, 17, 17, 30, 20, 18, 17 } },
    { 'S', { 15, 16, 16, 14, 1, 1, 30 } }, { 'T', { 31, 4, 4, 4, 4, 4, 4 } }, { 'U', { 17, 17, 17, 17, 17, 17, 14 } },
    { 'V', { 17, 17, 17, 17, 17, 10, 4 } }, { 'W', { 17, 17, 17, 21, 21, 27, 17 } }, { 'X', { 17, 17, 10, 4, 10, 17, 17 } },
    { 'Y', { 17, 17, 10, 4, 4, 4, 4 } }, { 'Z', { 31, 1, 2, 4, 8, 16, 31 } }, { '0', { 14, 17, 19, 21, 25, 17, 14 } },
    { '1', { 4, 12, 4, 4, 4, 4, 14 } }, { '2', { 14, 17, 1, 6, 8, 16, 31 } }, { '3', { 30, 1, 1, 14, 1, 1, 30 } },
    { '4', { 2, 6, 10, 18, 31, 2, 2 } }, { '5', { 31, 16, 30, 1, 1, 17, 14 } }, { '6', { 6, 8, 16, 30, 17, 17, 14 } },
    { '7', { 31, 1, 2, 4, 8, 8, 8 } }, { '8', { 14, 17, 17, 14, 17, 17, 14 } }, { '9', { 14, 17, 17, 15, 1, 2, 12 } },
    { '.', { 0, 0, 0, 0, 0, 12, 12 } }, { ':', { 0, 12, 12, 0, 12, 12, 0 } }, { '%', { 24, 25, 2, 4, 8, 19, 3 } },
    { '/', { 1, 1, 2, 4, 8, 16, 16 } }, { '-', { 0, 0, 0, 14, 0, 0, 0 } }, { '_', { 0, 0, 0, 0, 0, 0, 31 } },
    { '(', { 2, 4, 8, 8, 8, 4, 2 } }, { ')', { 8, 4, 2, 2, 2, 4, 8 } }, { ',', { 0, 0, 0, 0, 12, 4, 8 } },
};
#define WHITE 0xffffffffu
#define GREY 0xffc8c0b8u
#define CYAN 0xfffff0a0u
#define RED 0xff5050ffu
#define FT 1024
#define BARS 110
static float ft[FT];         /* frame times in ms, without the time of self-checks */
static double ft_sum;
#define HUD_QUADS 1700
static char hud_line[24][48];
static UINT hud_color[24];
static int hud_lines;
static ID3D12PipelineState *p_hud;
static UINT *hud_buf, hud_n;
static char gpu_name[128];
static IDXGIAdapter3 *adapter;

static int cmpf(const void *a, const void *b) { float x = *(const float *)a, y = *(const float *)b; return (x < y) - (x > y); }
static double low1(void) /* fps of the slowest 1 % of the last FT frames */
{
    static float s[FT];
    UINT n = frames - 1 < FT ? frames - 1 : FT, k = n / 100 ? n / 100 : 1;
    double sum = 0;
    if (frames < 2) return 0;
    memcpy(s, ft, sizeof(s[0]) * n);
    qsort(s, n, sizeof(s[0]), cmpf);
    for (UINT i = 0; i < k; i++) sum += s[i];
    return 1000.0 * k / sum;
}
static void line(UINT color, const char *fmt, ...)
{
    va_list ap;
    if (hud_lines == 24) return;
    va_start(ap, fmt);
    vsnprintf(hud_line[hud_lines], sizeof(hud_line[0]), fmt, ap);
    va_end(ap);
    hud_color[hud_lines++] = color;
}
static void hud2(void)
{
    if (has_mesh) line(CYAN, "MESHLETS %u/%u", value[0], NOBJ * MESHLETS);
    if (has_rt) line(CYAN, "RAYS %.2f M/FRAME", value[1] / 1e6);
    if (has_vrs) line(CYAN, "RATE 1X1 %.0f%% HALF %.0f%% 2X2 %.0f%%", rate_share[0], rate_share[1], rate_share[2]);
    if (has_fb) line(CYAN, "FEEDBACK %u/1024 REGIONS", fb_regions);
    if (*missing) line(RED, "MISSING %d OF %d", caps_missing, CAPS);
}
static void box(int x, int y, int w, int h, UINT b0, UINT b1, UINT color)
{
    if (hud_n == HUD_QUADS) return;
    UINT v[5] = { x | y << 16, w | h << 16, b0, b1, color };
    memcpy(hud_buf + 5 * hud_n++, v, sizeof(v));
}
static void text(int x, int y, const char *s, UINT color)
{
    for (; *s; s++, x += 12) {
        char c = *s >= 'a' && *s <= 'z' ? *s - 32 : *s;
        for (UINT i = 0; i < sizeof(FONT) / sizeof(FONT[0]); i++) if (FONT[i].c == c) {
            UINT64 b = 0;
            for (int k = 0; k < 35; k++) if (FONT[i].r[k / 5] >> (4 - k % 5) & 1) b |= 1ull << k;
            box(x, y, 10, 14, (UINT)b, (UINT)(b >> 32), color);
        }
    }
}
#define GREEN 0xff70f080u
static void hud(void)
{
    static double next;
    D3D12_GPU_VIRTUAL_ADDRESS va;
    double t = now();
    int y = 42;
    if (t >= next) { /* numbers: 4 times a second */
        DXGI_QUERY_VIDEO_MEMORY_INFO vm = { 0 };
        double ms = 0, all = 0;
        UINT n = frames < 2 ? 1 : frames - 1 < 30 ? frames - 1 : 30;
        next = t + 0.25;
        hud_lines = 0;
        for (UINT i = 0; i < n; i++) ms += ft[(frames - 2 - i) % FT] / n;
        if (ms <= 0) ms = 1;
        line(WHITE, "FPS %.1f  %.2f MS", 1000 / ms, ms);
        line(GREY, "AVG %.1f  1%% LOW %.1f", ft_sum > 0 ? (frames - 1) * 1000 / ft_sum : 0, low1());
        for (int i = 0; i < 8; i++) all += pass_win[i];
        if (win_frames) {
            line(CYAN, "GPU %.2f MS", all / win_frames);
            for (int i = 0; i < 8 && pass_name[i]; i++) line(GREY, "  %-9s%.2f", pass_name[i], pass_win[i] / win_frames);
        }
        memset(pass_win, 0, sizeof(pass_win));
        win_frames = 0;
        line(WHITE, "%.27s", gpu_name);
        if (strlen(gpu_name) > 27) line(WHITE, "  %.25s", gpu_name + 27);
        line(GREY, "LEVEL %s  %dX%d", created, W, H);
        if (adapter && SUCCEEDED(IDXGIAdapter3_QueryVideoMemoryInfo(adapter, 0, DXGI_MEMORY_SEGMENT_GROUP_LOCAL, &vm)) && vm.CurrentUsage)
            line(GREY, "VRAM %u MB", (UINT)(vm.CurrentUsage >> 20));
        if (s0_vt) {
            line(CYAN, "TILES %u/%d  %d MB HEAP", value[0], TILES, TILES / 16);
            line(CYAN, "UPDATES %.2f/FRAME", frames ? (double)total_updates / frames : 0);
        } else if (s2_color) hud2();
        else {
            line(CYAN, "GLASS %.2f M FRAGMENTS", value[0] / 1e6);
            line(CYAN, "VOXELS %u TOUCHED", value[1]);
        }
        if (fail_reason) line(RED, "CHECK FAIL %s", fail_reason);
        else if (s2_color && *missing) line(CYAN, "CHECK %d OF 4 PARTS PASS", has_mesh + has_rt + has_vrs + has_fb);
        else line(GREEN, "CHECK %s (%u)", checks ? "PASS" : "RUNNING", checks);
    }
    hud_buf = upload(HUD_QUADS * 20, &va, NULL);
    hud_n = 0;
    box(12, 12, 348, 74 + 18 * hud_lines, ~0u, ~0u, 0xa8140c08);
    text(22, 20, "FL12-3D", WHITE);
    text(118, 20, level, CYAN);
    if (*control) text(178, 20, control, RED);
    for (UINT i = 0; i < BARS && i + 1 < frames; i++) { /* newest at the right; full height = 50 ms */
        float ms = ft[(frames - 2 - i) % FT];
        int h = (int)clampf(ms * 0.72f, 1, 36);
        box(22 + 3 * (BARS - 1 - i), y + 36 - h, 2, h, ~0u, ~0u, ms > 33.4f ? RED : ms > 16.7f ? 0xff40c8ffu : GREEN);
    }
    y += 42;
    for (int i = 0; i < hud_lines; i++, y += 18) text(22, y, hud_line[i], hud_color[i]);
    if (s2_color) { /* what feature level 12_2 needs, for the whole run */
        char h[64];
        box(772, 12, 496, 24 + 18 * (CAPS + 2), ~0u, ~0u, 0xa8140c08);
        text(782, 20, "FEATURE LEVEL 12_2 NEEDS    HAS NEED", WHITE);
        snprintf(h, sizeof(h), "%-26s %4s 12_2 %s", "CREATED DEVICE LEVEL", created, strcmp(created, "12_2") ? "NO" : "YES");
        text(782, 38, h, strcmp(created, "12_2") ? RED : GREEN);
        for (int i = 0; i < CAPS; i++) text(782, 56 + 18 * i, cap_line[i], cap_ok[i] ? GREY : RED);
    }
    CL(SetGraphicsRootShaderResourceView, 5, va);
    CL(SetPipelineState, p_hud);
    targets(&rt_back, 0);
    viewport(W, H);
    CL(DrawInstanced, 6, hud_n, 0, 0);
    mark("overlay");
}

/* ================================================================ program */
static LRESULT CALLBACK wndproc(HWND h, UINT m, WPARAM w, LPARAM l)
{
    return m == WM_CLOSE || m == WM_DESTROY ? 0 : DefWindowProcA(h, m, w, l);
}
static HWND window(void)
{
    WNDCLASSA wc = { .lpfnWndProc = wndproc, .hInstance = GetModuleHandleA(NULL), .lpszClassName = "fl12" };
    RECT r = { 0, 0, W, H };
    RegisterClassA(&wc);
    AdjustWindowRect(&r, WS_OVERLAPPEDWINDOW, FALSE);
    HWND h = CreateWindowA("fl12", "FL12 3D test", WS_OVERLAPPEDWINDOW | WS_VISIBLE, CW_USEDEFAULT, CW_USEDEFAULT, r.right - r.left,
                           r.bottom - r.top, NULL, NULL, wc.hInstance, NULL);
    ShowWindow(h, SW_SHOW);
    return h;
}
static void init_device(void)
{
    D3D12_COMMAND_QUEUE_DESC qd = { .Type = D3D12_COMMAND_LIST_TYPE_DIRECT };
    D3D12_DESCRIPTOR_HEAP_DESC hd = { D3D12_DESCRIPTOR_HEAP_TYPE_CBV_SRV_UAV, 32, D3D12_DESCRIPTOR_HEAP_FLAG_SHADER_VISIBLE, 0 };
    D3D12_DESCRIPTOR_RANGE rg[3] = { { D3D12_DESCRIPTOR_RANGE_TYPE_SRV, 8, 0, 0, 0 }, { D3D12_DESCRIPTOR_RANGE_TYPE_UAV, 8, 0, 0, 8 },
                                     { D3D12_DESCRIPTOR_RANGE_TYPE_UAV, 1, 8, 0, 0 } };
    D3D12_STATIC_SAMPLER_DESC ss[2];
    D3D12_ROOT_PARAMETER rp[7];
    D3D12_ROOT_SIGNATURE_DESC rd = { 7, rp, 2, ss, 0 };
    D3D12_QUERY_HEAP_DESC th = { D3D12_QUERY_HEAP_TYPE_TIMESTAMP, 32, 0 }, oh = { D3D12_QUERY_HEAP_TYPE_OCCLUSION, 2, 0 };
    ID3DBlob *b, *e;
    memset(ss, 0, sizeof(ss));
    memset(rp, 0, sizeof(rp));
    for (int i = 0; i < 2; i++) {
        ss[i].Filter = i ? D3D12_FILTER_MIN_MAG_MIP_POINT : D3D12_FILTER_MIN_MAG_MIP_LINEAR;
        ss[i].AddressU = ss[i].AddressV = ss[i].AddressW = D3D12_TEXTURE_ADDRESS_MODE_CLAMP;
        ss[i].MaxLOD = D3D12_FLOAT32_MAX;
        ss[i].ComparisonFunc = D3D12_COMPARISON_FUNC_NEVER;
        ss[i].ShaderRegister = i;
    }
    rp[0].ParameterType = D3D12_ROOT_PARAMETER_TYPE_32BIT_CONSTANTS;
    rp[0].Constants.Num32BitValues = 16;
    rp[1].ParameterType = D3D12_ROOT_PARAMETER_TYPE_CBV;
    rp[1].Descriptor.ShaderRegister = 1;
    rp[2].ParameterType = rp[3].ParameterType = D3D12_ROOT_PARAMETER_TYPE_DESCRIPTOR_TABLE;
    rp[2].DescriptorTable = (D3D12_ROOT_DESCRIPTOR_TABLE){ 2, rg };
    rp[3].DescriptorTable = (D3D12_ROOT_DESCRIPTOR_TABLE){ 1, rg + 2 };
    rp[4].ParameterType = rp[5].ParameterType = rp[6].ParameterType = D3D12_ROOT_PARAMETER_TYPE_SRV;
    rp[4].Descriptor.ShaderRegister = 8;
    rp[5].Descriptor.ShaderRegister = 9;
    rp[6].Descriptor.ShaderRegister = 10;
    OK(ID3D12Device_CreateCommandQueue(dev, &qd, &IID_ID3D12CommandQueue, (void **)&queue));
    OK(Q(GetTimestampFrequency, &ts_freq));
    OK(ID3D12Device_CreateFence(dev, 0, D3D12_FENCE_FLAG_NONE, &IID_ID3D12Fence, (void **)&fence));
    fence_ev = CreateEventA(NULL, FALSE, FALSE, NULL);
    for (int i = 0; i < 2; i++) {
        OK(ID3D12Device_CreateCommandAllocator(dev, qd.Type, &IID_ID3D12CommandAllocator, (void **)&fr[i].alloc));
        fr[i].up = mkbuf(UPLOAD, D3D12_HEAP_TYPE_UPLOAD);
        fr[i].rb = mkbuf(FRAME_RB, D3D12_HEAP_TYPE_READBACK);
        OK(ID3D12Resource_Map(fr[i].up, 0, NULL, (void **)&fr[i].map));
        OK(ID3D12Resource_Map(fr[i].rb, 0, NULL, (void **)&fr[i].rbmap));
    }
    check_rb = mkbuf(RB_SIZE, D3D12_HEAP_TYPE_READBACK);
    OK(ID3D12Resource_Map(check_rb, 0, NULL, (void **)&check_map));
    if (remap) {
        check_live = (UINT *)check_map;
        if (!(check_map = calloc(1, RB_SIZE))) die("calloc", E_OUTOFMEMORY);
    }
    OK(ID3D12Device_CreateCommandList(dev, 0, qd.Type, fr[0].alloc, NULL, &IID_ID3D12GraphicsCommandList, (void **)&cl));
    OK(CL(Close));
    OK(ID3D12Device_CreateDescriptorHeap(dev, &hd, &IID_ID3D12DescriptorHeap, (void **)&heap));
    hd.Flags = 0;
    OK(ID3D12Device_CreateDescriptorHeap(dev, &hd, &IID_ID3D12DescriptorHeap, (void **)&cpu_heap));
    hd = (D3D12_DESCRIPTOR_HEAP_DESC){ D3D12_DESCRIPTOR_HEAP_TYPE_RTV, 4, 0, 0 };
    OK(ID3D12Device_CreateDescriptorHeap(dev, &hd, &IID_ID3D12DescriptorHeap, (void **)&rtvs));
    hd = (D3D12_DESCRIPTOR_HEAP_DESC){ D3D12_DESCRIPTOR_HEAP_TYPE_DSV, 1, 0, 0 };
    OK(ID3D12Device_CreateDescriptorHeap(dev, &hd, &IID_ID3D12DescriptorHeap, (void **)&dsvs));
    OK(ID3D12Device_CreateQueryHeap(dev, &th, &IID_ID3D12QueryHeap, (void **)&ts_heap));
    OK(ID3D12Device_CreateQueryHeap(dev, &oh, &IID_ID3D12QueryHeap, (void **)&occ_heap));
    inc = ID3D12Device_GetDescriptorHandleIncrementSize(dev, D3D12_DESCRIPTOR_HEAP_TYPE_CBV_SRV_UAV);
    rtv_inc = ID3D12Device_GetDescriptorHandleIncrementSize(dev, D3D12_DESCRIPTOR_HEAP_TYPE_RTV);
    OK(D3D12SerializeRootSignature(&rd, D3D_ROOT_SIGNATURE_VERSION_1, &b, &e));
    OK(ID3D12Device_CreateRootSignature(dev, 0, ID3D10Blob_GetBufferPointer(b), ID3D10Blob_GetBufferSize(b), &IID_ID3D12RootSignature,
                                        (void **)&rs));
    for (int i = 0; i < 8; i++) { /* null descriptors, so that the whole table is valid */
        srv_tex(i, NULL, RGBA8, 1);
        uav_tex(U(i), NULL, RGBA8, 0);
    }
    uav_tex(U8, NULL, RGBA8, 0);
    fc.res[0] = W;
    fc.res[1] = H;
}
/* Reads the numbers of the frame that last used this slot; its fence has passed. */
static void collect(void)
{
    if (remap) fr[cur].rbmap = map_again(fr[cur].rb, FRAME_RB);
    const UINT64 *ts = (const UINT64 *)fr[cur].rbmap;
    const UINT *g = (const UINT *)(fr[cur].rbmap + 256);
    int n = fr[cur].marks;
    if (n < 2) return;
    for (int i = 1; i < n; i++) {
        double ms = ts[i] > ts[i - 1] ? (double)(ts[i] - ts[i - 1]) * 1000 / (double)ts_freq : 0;
        pass_ms[i - 1] += ms;
        pass_win[i - 1] += ms;
        gpu_total += ms;
    }
    gpu_frames++;
    win_frames++;
    if (s1_grid) {
        value[0] = (UINT)ts[16];
        value[1] = 0;
        for (int i = 0; i < GRID_WORDS; i++) value[1] += __builtin_popcount(g[i]);
    }
    if (s2_color) collect2(fr[cur].rbmap);
}

int main(int argc, char **argv)
{
    static const struct { const char *name; int scene; } known[] = { { "nomap", 0 }, { "nounmap", 0 }, { "norov", 1 }, { "nocons", 1 },
        { "nomesh", 2 }, { "noaccel", 2 }, { "novrs", 2 }, { "nofeedback", 2 } };
    static const char *const levels[] = { "12_0", "12_1", "12_2", "11_1", "11_0" };
    static const D3D_FEATURE_LEVEL fl[] = { D3D_FEATURE_LEVEL_12_0, D3D_FEATURE_LEVEL_12_1, D3D_FEATURE_LEVEL_12_2, D3D_FEATURE_LEVEL_11_1,
                                            D3D_FEATURE_LEVEL_11_0 };
    static const int fallback[] = { 2, 1, 0, 3, 4 };
    static int (*const init[])(void) = { init0, init1, init2 };
    static void (*const frame[])(float) = { frame0, frame1, frame2 };
    static void (*const check[])(void) = { check0, check1, check2 };
    D3D12_FEATURE_DATA_FEATURE_LEVELS fls;
    D3D_FEATURE_LEVEL all[] = { D3D_FEATURE_LEVEL_11_0, D3D_FEATURE_LEVEL_11_1, D3D_FEATURE_LEVEL_12_0, D3D_FEATURE_LEVEL_12_1, D3D_FEATURE_LEVEL_12_2 };
    DXGI_SWAP_CHAIN_DESC1 sd = { .Width = W, .Height = H, .Format = RGBA8, .SampleDesc = { 1, 0 }, .BufferCount = 2,
                                 .BufferUsage = DXGI_USAGE_RENDER_TARGET_OUTPUT, .SwapEffect = DXGI_SWAP_EFFECT_FLIP_DISCARD };
    DXGI_ADAPTER_DESC ad = { 0 };
    IDXGIFactory4 *fac;
    IDXGISwapChain1 *sc1;
    IDXGISwapChain3 *sc;
    ID3D12Resource *bb[2];
    LUID luid;
    HRESULT hr;
    HWND hw;
    int scene = -1, control_scene = -1, one, bad = 0;
    char d[500];
    const char *e;
    double t_init, t0 = 0, last = 0, next_check = 0, next_line = 0, startup = 0;
    unsigned line_frames = 0;

    setvbuf(stdout, NULL, _IONBF, 0);
    QueryPerformanceFrequency(&qpf);
    t_init = now();
    if ((e = getenv("FL12_SECS")) && *e) secs = atoi(e);
    if ((e = getenv("FL12_SYNC")) && *e) sync_iv = atoi(e);
    for (int i = 1; i < argc; i++) {
        int k = 0;
        if (!strcmp(argv[i], "-secs") && i + 1 < argc) { secs = atoi(argv[++i]); continue; }
        if (!strcmp(argv[i], "-sync") && i + 1 < argc) { sync_iv = atoi(argv[++i]); continue; }
        if (!strcmp(argv[i], "nohud")) { hud_on = 0; continue; }
        if (!strcmp(argv[i], "remap")) { remap = 1; continue; }
        if (!strcmp(argv[i], "stale")) { remap = 2; continue; }
        for (; k < 8 && strcmp(argv[i], known[k].name); k++) ;
        if (k < 8) { control = known[k].name; control_scene = known[k].scene; continue; }
        for (k = 0; k < 3 && strcmp(argv[i], levels[k]); k++) ;
        if (k < 3) level = levels[scene = k];
        else bad = 1;
    }
    one = scene == 1;
    if (sync_iv < 0 || sync_iv > 4) sync_iv = 0;
    printf("FL12: start level=%s control=%s secs=%d sync=%d %dx%d\n", level, *control ? control : "none", secs, sync_iv, W, H);
    if (remap) printf("FL12: readback=%s\n", remap == 1 ? "remap" : "stale");
    if (bad || scene < 0 || (*control && control_scene != scene))
        return finish(0, "reason=usage: fl12-3d.exe 12_0 [nomap|nounmap] | 12_1 [norov|nocons] | 12_2 [nomesh|noaccel|novrs|nofeedback]"
                         "  [nohud] [remap|stale] [-secs N] [-sync N]");

    hw = window();
    OK(CreateDXGIFactory1(&IID_IDXGIFactory4, (void **)&fac));
    for (int i = 0; i < (scene == 2 ? 5 : 1); i++) { /* 12_2: take the highest level that works */
        int k = scene == 2 ? fallback[i] : scene;
        hr = D3D12CreateDevice(NULL, fl[k], &IID_ID3D12Device, (void **)&dev);
        created = levels[k];
        if (SUCCEEDED(hr)) break;
        printf("FL12: D3D12CreateDevice(%s) hr=0x%08lx\n", created, (unsigned long)hr);
    }
    if (FAILED(hr)) {
        dev = NULL;
        snprintf(d, sizeof(d), "reason=missing_level D3D12CreateDevice hr=0x%08lx", (unsigned long)hr);
        return finish(0, d);
    }
    luid = ID3D12Device_GetAdapterLuid(dev);
    if (SUCCEEDED(IDXGIFactory4_EnumAdapterByLuid(fac, luid, &IID_IDXGIAdapter3, (void **)&adapter))) IDXGIAdapter3_GetDesc(adapter, &ad);
    WideCharToMultiByte(CP_UTF8, 0, ad.Description, -1, gpu_name, sizeof(gpu_name), NULL, NULL);
    fls = (D3D12_FEATURE_DATA_FEATURE_LEVELS){ 5, all, D3D_FEATURE_LEVEL_11_0 };
    ID3D12Device_CheckFeatureSupport(dev, D3D12_FEATURE_FEATURE_LEVELS, &fls, sizeof(fls));
    ID3D12Device_CheckFeatureSupport(dev, D3D12_FEATURE_D3D12_OPTIONS, &opt, sizeof(opt));
    printf("FL12: adapter=\"%s\" created=%s max_level=0x%x tiled_tier=%d typed_uav_load=%d conservative_tier=%d rov=%d binding_tier=%d\n",
           gpu_name, created, fls.MaxSupportedFeatureLevel, opt.TiledResourcesTier, opt.TypedUAVLoadAdditionalFormats,
           opt.ConservativeRasterizationTier, opt.ROVsSupported, opt.ResourceBindingTier);
    if (!scene && opt.TiledResourcesTier < D3D12_TILED_RESOURCES_TIER_2) return finish(0, "reason=missing:tiled_resources_tier_2");
    if (!scene && !opt.TypedUAVLoadAdditionalFormats) return finish(0, "reason=missing:typed_uav_load");
    if (one && !opt.ROVsSupported) return finish(0, "reason=missing:rov");
    if (one && opt.ConservativeRasterizationTier < D3D12_CONSERVATIVE_RASTERIZATION_TIER_1)
        return finish(0, "reason=missing:conservative_rasterization");
    if (scene == 2) caps2();

    init_device();
    OK(IDXGIFactory4_CreateSwapChainForHwnd(fac, (IUnknown *)queue, hw, &sd, NULL, NULL, &sc1));
    OK(IDXGISwapChain1_QueryInterface(sc1, &IID_IDXGISwapChain3, (void **)&sc));
    for (UINT i = 0; i < 2; i++) {
        OK(IDXGISwapChain3_GetBuffer(sc, i, &IID_ID3D12Resource, (void **)&bb[i]));
        ID3D12Device_CreateRenderTargetView(dev, bb[i], NULL, cpuh(rtvs, i, rtv_inc));
    }
    p_hud = gpso(SH(vs_hud), SH(ps_hud), RGBA8, BLEND);
    begin();
    if (!init[scene]()) return finish(0, "reason=tile_layout");
    submit_wait();
    check[scene]();
    checks++;

    for (;;) {
        MSG m;
        double t;
        UINT i = IDXGISwapChain3_GetCurrentBackBufferIndex(sc);
        while (PeekMessageA(&m, NULL, 0, 0, PM_REMOVE)) { TranslateMessage(&m); DispatchMessageA(&m); }
        wait_for(fr[cur].fence);
        collect();
        begin();
        back = bb[i];
        rt_back = cpuh(rtvs, i, rtv_inc);
        mark(NULL);
        frame[scene](frames ? (float)(now() - t0) : 0);
        if (hud_on) hud();
        barrier(back, ST(RENDER_TARGET), ST(PRESENT));
        CL(ResolveQueryData, ts_heap, D3D12_QUERY_TYPE_TIMESTAMP, cur * 16, fr[cur].marks, fr[cur].rb, 0);
        if (one) CL(ResolveQueryData, occ_heap, D3D12_QUERY_TYPE_OCCLUSION, cur, 1, fr[cur].rb, 128);
        submit();
        hr = IDXGISwapChain3_Present(sc, sync_iv, 0);
        if (FAILED(hr)) die("Present", hr);
        cur ^= 1;
        t = now();
        if (!frames++) {
            t0 = last = next_line = t;
            next_check = t + 5;
            startup = t - t_init;
            printf("FL12: first frame startup=%.1f\n", startup);
        } else {
            ft[(frames - 2) % FT] = (float)((t - last) * 1000);
            ft_sum += (t - last) * 1000;
        }
        last = t;
        if (frames <= 10 || frames % 60 == 0) printf("FL12: Present frame=%u hr=0x%08lx\n", frames, (unsigned long)hr);
        if (t - next_line >= 1) {
            printf("FL12: fps=%.1f frames=%u t=%.1f\n", (frames - line_frames) / (t - next_line), frames, t - t0);
            line_frames = frames;
            next_line = t;
        }
        if (t - t0 >= secs) break;
        if (t >= next_check) {
            wait_for(fence_val);
            check[scene]();
            checks++;
            next_check = t + 5;
            last = now(); /* the check is not part of a frame time */
        }
    }
    wait_for(fence_val);
    check[scene]();
    checks++;
    printf("FL12: gpu_ms total=%.2f", gpu_frames ? gpu_total / gpu_frames : 0);
    for (int i = 0; i < 8 && pass_name[i]; i++) printf(" %s=%.3f", pass_name[i], gpu_frames ? pass_ms[i] / gpu_frames : 0);
    printf("\n");
    if (scene == 2 && *missing) { /* comes first; a failed check is named behind it */
        static char both[500];
        snprintf(both, sizeof(both), "%s%s%s", missing_reason() + 7, fail_reason ? " failed=" : "", fail_reason ? fail_reason : "");
        fail_reason = both;
    }
    snprintf(d, sizeof(d), "%s%s%schecks=%u frames=%u secs=%.1f fps=%.1f low1=%.1f gpu_ms=%.2f startup=%.1f%s%s adapter=\"%s\"",
             fail_reason ? "reason=" : "", fail_reason ? fail_reason : "", fail_reason ? " " : "", checks, frames, now() - t0,
             ft_sum > 0 ? (frames - 1) * 1000 / ft_sum : 0, low1(), gpu_frames ? gpu_total / gpu_frames : 0, startup,
             one ? " rov_control=" : "", one ? rov_control : "", gpu_name);
    return finish(!fail_reason, d);
}
