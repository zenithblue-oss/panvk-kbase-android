/* SPDX-License-Identifier: MIT
 *
 * Helper d3dcompiler_47.dll for Matt Pettineo's BindlessDeferred v1.0 (own code, no Microsoft or Wine code).
 *
 * BindlessDeferred ships its 58 shaders precompiled in ShaderCache\Release and reads them with D3DDecompressShaders.
 * Wine's d3dcompiler_47 only has stubs for D3DCompressShaders and D3DDecompressShaders, so the program aborts.
 * This DLL sits next to the exe, does D3DDecompressShaders itself and passes every other call on to Wine's own DLL.
 *
 * Cache file: 32-byte header "BSCD", then a cabinet (LZX) with one file per DXBC chunk, named "S<fourcc>!".
 */
#define COBJMACROS
#include <windows.h>
#include <d3dcommon.h>
#include <fdi.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

/* The DXBC checksum: MD5 with its own padding of the last block, over everything after the checksum field. */
static void md5_block(uint32_t s[4], const uint8_t *p)
{
    static const uint8_t R[4][4] = { {7, 12, 17, 22}, {5, 9, 14, 20}, {4, 11, 16, 23}, {6, 10, 15, 21} };
    static const uint32_t K[64] = {
        0xd76aa478, 0xe8c7b756, 0x242070db, 0xc1bdceee, 0xf57c0faf, 0x4787c62a, 0xa8304613, 0xfd469501,
        0x698098d8, 0x8b44f7af, 0xffff5bb1, 0x895cd7be, 0x6b901122, 0xfd987193, 0xa679438e, 0x49b40821,
        0xf61e2562, 0xc040b340, 0x265e5a51, 0xe9b6c7aa, 0xd62f105d, 0x02441453, 0xd8a1e681, 0xe7d3fbc8,
        0x21e1cde6, 0xc33707d6, 0xf4d50d87, 0x455a14ed, 0xa9e3e905, 0xfcefa3f8, 0x676f02d9, 0x8d2a4c8a,
        0xfffa3942, 0x8771f681, 0x6d9d6122, 0xfde5380c, 0xa4beea44, 0x4bdecfa9, 0xf6bb4b60, 0xbebfbc70,
        0x289b7ec6, 0xeaa127fa, 0xd4ef3085, 0x04881d05, 0xd9d4d039, 0xe6db99e5, 0x1fa27cf8, 0xc4ac5665,
        0xf4292244, 0x432aff97, 0xab9423a7, 0xfc93a039, 0x655b59c3, 0x8f0ccc92, 0xffeff47d, 0x85845dd1,
        0x6fa87e4f, 0xfe2ce6e0, 0xa3014314, 0x4e0811a1, 0xf7537e82, 0xbd3af235, 0x2ad7d2bb, 0xeb86d391 };
    uint32_t a = s[0], b = s[1], c = s[2], d = s[3], w[16];
    memcpy(w, p, 64);
    for (int i = 0; i < 64; i++)
    {
        uint32_t f, g, r = R[i / 16][i % 4];
        if (i < 16)      { f = (b & c) | (~b & d); g = i; }
        else if (i < 32) { f = (d & b) | (~d & c); g = (5 * i + 1) % 16; }
        else if (i < 48) { f = b ^ c ^ d;          g = (3 * i + 5) % 16; }
        else             { f = c ^ (b | ~d);       g = (7 * i) % 16; }
        f += a + K[i] + w[g];
        a = d; d = c; c = b; b += (f << r) | (f >> (32 - r));
    }
    s[0] += a; s[1] += b; s[2] += c; s[3] += d;
}

void dxbc_checksum(const uint8_t *data, uint32_t size, uint32_t s[4])
{
    static const uint32_t init[4] = { 0x67452301, 0xefcdab89, 0x98badcfe, 0x10325476 };
    uint32_t left = size % 64, bits = size * 8, end = (bits >> 2) | 1;
    uint8_t b[64] = { 0 };
    memcpy(s, init, 16);
    for (uint32_t i = 0; i + 64 <= size; i += 64) md5_block(s, data + i);
    data += size - left;
    if (left >= 56)
    {
        memcpy(b, data, left); b[left] = 0x80;
        md5_block(s, b);
        memset(b, 0, sizeof(b));
    }
    else
    {
        memcpy(b + 4, data, left); b[4 + left] = 0x80;
    }
    memcpy(b, &bits, 4); memcpy(b + 60, &end, 4);
    md5_block(s, b);
}

struct blob { ID3D10Blob iface; LONG ref; SIZE_T size; uint8_t data[]; };

static HRESULT STDMETHODCALLTYPE blob_QueryInterface(ID3D10Blob *b, REFIID iid, void **out)
{
    static const GUID unk = { 0, 0, 0, { 0xc0, 0, 0, 0, 0, 0, 0, 0x46 } };
    static const GUID me = { 0x8ba5fb08, 0x5195, 0x40e2, { 0xac, 0x58, 0x0d, 0x98, 0x9c, 0x3a, 0x01, 0x02 } };
    *out = NULL;
    if (memcmp(iid, &unk, 16) && memcmp(iid, &me, 16)) return E_NOINTERFACE;
    ID3D10Blob_AddRef(b); *out = b;
    return S_OK;
}
static ULONG STDMETHODCALLTYPE blob_AddRef(ID3D10Blob *b) { return InterlockedIncrement(&((struct blob *)b)->ref); }
static ULONG STDMETHODCALLTYPE blob_Release(ID3D10Blob *b)
{
    ULONG r = InterlockedDecrement(&((struct blob *)b)->ref);
    if (!r) free(b);
    return r;
}
static void *STDMETHODCALLTYPE blob_GetBufferPointer(ID3D10Blob *b) { return ((struct blob *)b)->data; }
static SIZE_T STDMETHODCALLTYPE blob_GetBufferSize(ID3D10Blob *b) { return ((struct blob *)b)->size; }
static ID3D10BlobVtbl blob_vtbl = { blob_QueryInterface, blob_AddRef, blob_Release, blob_GetBufferPointer, blob_GetBufferSize };

/* FDI file functions over memory: stream 1 reads the cabinet, stream 2 appends to the DXBC being built. */
struct stream { const uint8_t *src; uint32_t size, pos; };
static __thread struct { const uint8_t *cab; uint32_t cab_size; struct blob *out; uint32_t cap, chunk, chunks; } job;

static void *DIAMONDAPI mem_alloc(ULONG n) { return malloc(n); }
static void DIAMONDAPI mem_free(void *p) { free(p); }
static INT_PTR DIAMONDAPI f_open(char *name, int oflag, int pmode)
{
    struct stream *s = calloc(1, sizeof(*s));
    if (!s) return -1;
    s->src = job.cab; s->size = job.cab_size;
    return (INT_PTR)s;
}
static UINT DIAMONDAPI f_read(INT_PTR h, void *buf, UINT n)
{
    struct stream *s = (struct stream *)h;
    if (n > s->size - s->pos) n = s->size - s->pos;
    memcpy(buf, s->src + s->pos, n); s->pos += n;
    return n;
}
static UINT DIAMONDAPI f_write(INT_PTR h, void *buf, UINT n)
{
    if (!job.out || n > job.cap - job.out->size) return (UINT)-1;
    memcpy(job.out->data + job.out->size, buf, n); job.out->size += n;
    return n;
}
static int DIAMONDAPI f_close(INT_PTR h) { free((void *)h); return 0; }
static LONG DIAMONDAPI f_seek(INT_PTR h, LONG off, int from)
{
    struct stream *s = (struct stream *)h;
    int64_t p = (from == SEEK_SET ? 0 : from == SEEK_CUR ? (int64_t)s->pos : (int64_t)s->size) + off;
    if (p < 0 || p > s->size) return -1;
    return s->pos = (uint32_t)p;
}

static INT_PTR DIAMONDAPI notify(FDINOTIFICATIONTYPE type, PFDINOTIFICATION n)
{
    if (type == fdintCOPY_FILE)
    {
        uint32_t size = n->cb, at = (uint32_t)job.out->size;
        if (strlen(n->psz1) != 6 || job.chunk >= job.chunks || size > 16u << 20 || at != job.cap) return -1;
        struct blob *b = realloc(job.out, sizeof(*b) + at + 8 + size);
        if (!b) return -1;
        job.out = b; job.cap = at + 8 + size;
        memcpy(b->data + 32 + 4 * job.chunk++, &at, 4);
        memcpy(b->data + at, n->psz1 + 1, 4); memcpy(b->data + at + 4, &size, 4);
        b->size = at + 8;
        return (INT_PTR)calloc(1, sizeof(struct stream));
    }
    if (type == fdintCLOSE_FILE_INFO) { free((void *)n->hf); return TRUE; }
    return 0;
}

HRESULT WINAPI D3DDecompressShaders(const void *src, SIZE_T src_size, UINT count, UINT start, UINT *indices,
        UINT flags, ID3D10Blob **shaders, UINT *total)
{
    const uint8_t *p = src;
    char empty[] = "";
    uint16_t files;
    uint32_t size, cab_size, first;
    ERF erf;
    BOOL ok;
    HFDI fdi;

    /* shortcut: one shader per container, which is all BindlessDeferred writes; extend for real shader sets. */
    if (count != 1 || start || (indices && indices[0])) return E_NOTIMPL;
    shaders[0] = NULL;
    if (src_size < 32 + 36 || src_size > 16 << 20 || memcmp(p, "BSCD", 4) || memcmp(p + 32, "MSCF", 4)) return E_INVALIDARG;
    memcpy(&cab_size, p + 32 + 8, 4); memcpy(&first, p + 32 + 16, 4); memcpy(&files, p + 32 + 28, 2);
    if (cab_size != src_size - 32 || first >= cab_size || !files || files > 32) return E_INVALIDARG;

    job.cab = p + 32; job.cab_size = (uint32_t)src_size - 32; job.chunk = 0; job.chunks = files;
    size = 32 + 4 * files;
    if (!(job.out = calloc(1, sizeof(*job.out) + size))) return E_OUTOFMEMORY;
    job.out->size = job.cap = size;
    fdi = FDICreate(mem_alloc, mem_free, f_open, f_read, f_write, f_close, f_seek, cpuUNKNOWN, &erf);
    ok = fdi && FDICopy(fdi, empty, empty, 0, notify, NULL, NULL);
    if (fdi) FDIDestroy(fdi);
    if (!ok || job.chunk != files || job.out->size != job.cap) { free(job.out); job.out = NULL; return E_FAIL; }

    struct blob *b = job.out;
    uint32_t head[3] = { 1, (uint32_t)b->size, files }, sum[4];
    job.out = NULL;
    memcpy(b->data, "DXBC", 4); memcpy(b->data + 20, head, 12);
    dxbc_checksum(b->data + 20, (uint32_t)b->size - 20, sum);
    memcpy(b->data + 4, sum, 16);
    b->iface.lpVtbl = &blob_vtbl; b->ref = 1;
    shaders[0] = &b->iface;
    if (total) *total = 1;
    return S_OK;
}

/* All other exports of Wine's DLL: look the function up in system32 and jump to it with the caller's arguments.
 * None of them takes floating point arguments, so the four integer registers are all there is to keep. */
static const char *const names[] = {
    "D3DAssemble",
    "D3DCompile",
    "D3DCompile2",
    "D3DCompileFromFile",
    "D3DCompressShaders",
    "D3DCreateBlob",
    "D3DCreateFunctionLinkingGraph",
    "D3DCreateLinker",
    "D3DDisassemble",
    "D3DDisassemble10Effect",
    "D3DDisassemble11Trace",
    "D3DDisassembleRegion",
    "D3DGetBlobPart",
    "D3DGetDebugInfo",
    "D3DGetInputAndOutputSignatureBlob",
    "D3DGetInputSignatureBlob",
    "D3DGetOutputSignatureBlob",
    "D3DGetTraceInstructionOffsets",
    "D3DLoadModule",
    "D3DPreprocess",
    "D3DReadFileToBlob",
    "D3DReflect",
    "D3DReflectLibrary",
    "D3DReturnFailure1",
    "D3DSetBlobPart",
    "D3DStripShader",
    "D3DWriteBlobToFile",
    "DebugSetMute",
};

static HRESULT WINAPI missing(void) { return E_NOTIMPL; }

__attribute__((used)) static void *resolve(uint32_t i)
{
    static const WCHAR dll[] = L"\\d3dcompiler_47.dll";
    static HMODULE wine;
    WCHAR path[MAX_PATH + ARRAYSIZE(dll)];
    void *f = NULL;
    if (!wine)
    {
        UINT n = GetSystemDirectoryW(path, MAX_PATH);
        if (n && n < MAX_PATH) { memcpy(path + n, dll, sizeof(dll)); wine = LoadLibraryW(path); }
    }
    if (wine) f = (void *)GetProcAddress(wine, names[i]);
    return f ? f : (void *)missing;
}

__asm__(".text\nforward:\n"
    "push %rcx\npush %rdx\npush %r8\npush %r9\nsub $40, %rsp\n"
    "mov %eax, %ecx\ncall resolve\n"
    "add $40, %rsp\npop %r9\npop %r8\npop %rdx\npop %rcx\njmp *%rax\n");
#define FORWARD(i, name) __asm__(".globl " #name "\n" #name ":\nmov $" #i ", %eax\njmp forward\n");
FORWARD(0, D3DAssemble)
FORWARD(1, D3DCompile)
FORWARD(2, D3DCompile2)
FORWARD(3, D3DCompileFromFile)
FORWARD(4, D3DCompressShaders)
FORWARD(5, D3DCreateBlob)
FORWARD(6, D3DCreateFunctionLinkingGraph)
FORWARD(7, D3DCreateLinker)
FORWARD(8, D3DDisassemble)
FORWARD(9, D3DDisassemble10Effect)
FORWARD(10, D3DDisassemble11Trace)
FORWARD(11, D3DDisassembleRegion)
FORWARD(12, D3DGetBlobPart)
FORWARD(13, D3DGetDebugInfo)
FORWARD(14, D3DGetInputAndOutputSignatureBlob)
FORWARD(15, D3DGetInputSignatureBlob)
FORWARD(16, D3DGetOutputSignatureBlob)
FORWARD(17, D3DGetTraceInstructionOffsets)
FORWARD(18, D3DLoadModule)
FORWARD(19, D3DPreprocess)
FORWARD(20, D3DReadFileToBlob)
FORWARD(21, D3DReflect)
FORWARD(22, D3DReflectLibrary)
FORWARD(23, D3DReturnFailure1)
FORWARD(24, D3DSetBlobPart)
FORWARD(25, D3DStripShader)
FORWARD(26, D3DWriteBlobToFile)
FORWARD(27, DebugSetMute)
