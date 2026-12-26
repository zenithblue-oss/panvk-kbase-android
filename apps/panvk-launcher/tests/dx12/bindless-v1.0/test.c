/* SPDX-License-Identifier: MIT
 * test.exe KNOWN.cso CACHE...: the checksum code must agree with a DXBC file made by another compiler, and
 * every shader cache file must unpack to a DXBC whose size and checksum fit. Damaged input must not crash, and the
 * calls that go to Wine's DLL must arrive there (D3DCreateBlob; run with the DLL next to test.exe). */
#include "d3dcompiler_47.c"
#include <stdio.h>

static uint8_t *load(const char *name, DWORD *size)
{
    FILE *f = fopen(name, "rb");
    if (!f) { printf("FAIL: cannot open %s\n", name); exit(1); }
    fseek(f, 0, SEEK_END); *size = ftell(f); rewind(f);
    uint8_t *d = malloc(*size);
    *size = fread(d, 1, *size, f); fclose(f);
    return d;
}

static int good(const uint8_t *d, DWORD n)
{
    uint32_t s[4];
    dxbc_checksum(d + 20, n - 20, s);
    return !memcmp(d, "DXBC", 4) && !memcmp(d + 4, s, 16) && *(uint32_t *)(d + 24) == n;
}

int main(int argc, char **argv)
{
    int bad = 0;
    DWORD n;
    uint8_t *d = load(argv[1], &n);
    if (!good(d, n)) { printf("FAIL: checksum of %s\n", argv[1]); bad++; }
    for (int i = 2; i < argc; i++)
    {
        ID3D10Blob *b = NULL;
        UINT idx = 0;
        d = load(argv[i], &n);
        HRESULT hr = D3DDecompressShaders(d, n, 1, 0, &idx, 0, &b, NULL);
        if (hr || !good(ID3D10Blob_GetBufferPointer(b), ID3D10Blob_GetBufferSize(b))) { printf("FAIL: %s %lx\n", argv[i], hr); bad++; }
        if (b) ID3D10Blob_Release(b);
        for (int k = 0; k < 300; k++) /* one damaged byte anywhere: an error or some DXBC, never a crash */
        {
            DWORD at = rand() % n;
            uint8_t old = d[at];
            d[at] ^= 1 + rand() % 255;
            if (!D3DDecompressShaders(d, n, 1, 0, &idx, 0, &b, NULL)) ID3D10Blob_Release(b);
            d[at] = old;
        }
        if (!D3DDecompressShaders(d, n / 2, 1, 0, &idx, 0, &b, NULL)) { printf("FAIL: half of %s accepted\n", argv[i]); bad++; }
    }
    HRESULT (WINAPI *create)(SIZE_T, ID3D10Blob **) = (void *)GetProcAddress(LoadLibraryA("d3dcompiler_47.dll"), "D3DCreateBlob");
    ID3D10Blob *b = NULL;
    if (!create || create(123, &b) || ID3D10Blob_GetBufferSize(b) != 123) { printf("FAIL: D3DCreateBlob not forwarded\n"); bad++; }
    printf("%s: %d cache files, %d errors\n", bad ? "FAIL" : "PASS", argc - 2, bad);
    return !!bad;
}
