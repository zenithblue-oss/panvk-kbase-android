/* Self-check of the comparisons for BC6H and BC7 in scene.h, without a GPU (PanVK project code, MIT). Exit code 0: right.
 * <llvm-mingw>/bin/x86_64-w64-mingw32-clang -std=gnu11 -D_WIN32_WINNT=0x0A00 bc6h_selftest.c -static -o t.exe && wine t.exe */
#define API "selftest"
#define main scene_main
#include "scene.h"
#undef main
static void api_init(HWND w) { (void)w; }
static void api_before_check(void) {}
static void api_scene(float t) { (void)t; }
static void api_hud(const UINT *pixels) { (void)pixels; }
static HRESULT api_present(void) { return S_OK; }
static void api_idle(void) {}
static const UINT *api_grab(void) { return NULL; }
static HRESULT api_removed(void) { return S_OK; }

static int wrong;
/* Texel 1 of 3 has the error; the others are right. */
static void expect(int line, const char *gpu, float got, float want, int is_signed, int result)
{
    const float g[3] = { 1, got, 0 }, w[3] = { 1, want, 0 };
    int r;
    strcpy(gpu_name, gpu);
    bc_start();
    bc6h_values(is_signed ? "BC6H signed" : "BC6H", g, w, 3, is_signed);
    r = bc_result();
    printf("%s line %d: %d, want %d: %s\n", r == result ? "ok" : "WRONG", line, r, result, why);
    wrong += r != result;
}
#define EXPECT(...) expect(__LINE__, __VA_ARGS__)
/* The 2 blocks of BC7 as d3d11scene reads them, 11 times; the 6th time swapped or made from s. */
static void bc7(const char *what, int soft, int swap, const bc7_source *s, int result)
{
    float want[2][16][4], got[2][16][4], g[2][4 * 8 * 4];
    BYTE b[2][32] = { { 0 } };
    int r;
    for (UINT k = 0; k < 2; k++) { bc7_make(k, &bc7_blocks[soft][k], b[0] + 16 * k, want[k]); bc7_make(k, s ? s + k : &bc7_blocks[soft][k], b[1] + 16 * k, got[k]); }
    for (int i = 0; i < 128; i++) {
        g[0][i] = want[i % 32 / 16][i / 32 * 4 + i / 4 % 4][i % 4];
        g[1][i] = got[(i % 32 / 16) ^ swap][i / 32 * 4 + i / 4 % 4][i % 4];
    }
    bc_start();
    for (int n = 0; n < 11; n++) {
        const float *p = g[n == 5];
        for (int i = 0; i < 128; i++) bc_value("BC7", 0, -1, p[i], g[0][i], 0.1 / 255);
        for (UINT k = 0; k < 2; k++) bc7_block(p + 16 * k, 8, want[k]);
    }
    bc7_end(soft ? "BC7 soft" : "BC7 hard", soft ? BC_7_SOFT : BC_7_HARD);
    r = bc_result();
    printf("%s %s: %d, want %d: %s\n", r == result ? "ok" : "WRONG", what, r, result, bc.list);
    wrong += r != result;
}
int main(void)
{
    const float g[4] = { 1.005f, 2, 1.015f, 1 }, w[4] = { 1, 2, 1, 1 }, sg[4] = { -1.005f, 2, 1, 1 }, sw[4] = { -1, 2, 1, 1 };
    EXPECT("Mali", 2, 2, 0, PASS);
    EXPECT("Mali", 1.0009f, 1, 0, PASS);
    EXPECT("Mali", 0.000255585f, 0.000254393f, 0, DEVIATION); /* 0.47 %, seen on Mali */
    EXPECT("Mali", 1.0157f, 1, 0, DEVIATION);
    EXPECT("Mali", 1.017f, 1, 0, FAIL);
    EXPECT("Mali", NAN, 1, 0, FAIL);
    EXPECT("other", 1.0047f, 1, 0, FAIL); /* only a Mali GPU may deviate */
    EXPECT("Mali", 0, 0, 0, PASS);
    EXPECT("Mali", 0x1p-20f, 0, 0, FAIL); /* 0 is exact in every format */
    EXPECT("Mali", 18 * 0x1p-19f, 18.5f * 0x1p-19f, 0, DEVIATION); /* half a step of blue below 2^-14: 2.7 % of the value */
    EXPECT("Mali", 17 * 0x1p-19f, 18.5f * 0x1p-19f, 0, FAIL);
    EXPECT("Mali", -1, -1, 1, PASS);
    EXPECT("Mali", -1.0009f, -1, 1, PASS);
    EXPECT("Mali", -1.0047f, -1, 1, FAIL);
    EXPECT("Mali", 1, -1, 1, FAIL);
    EXPECT("Mali", 1.14441e-05f, 0, 0, FAIL);
    if (!strstr(why, "0 off by 1.14e-05") || strstr(why, "inf")) wrong++;
    /* The worst value of each format is in the text, and the format that fails comes first. */
    bc_start();
    bc6h_values("BC6H", g, w, 4, 0);
    bc6h_values("BC6H signed", sg, sw, 4, 1);
    strcpy(gpu_name, "Mali");
    if (bc_result() != FAIL || strncmp(why, "BC6H signed: got -1.005", 23) || !strstr(why, "BC6H 2/4 mean 0.5 % max 1.5 % (got 1.015, want 1)") || !strstr(why, "BC6H signed 1/4 mean 0.125 % max 0.5 %")) wrong++;
    puts(why);
    for (int soft = 0; soft < 2; soft++) {
        bc7("right", soft, 0, NULL, PASS);
        bc7("blocks swapped", soft, 1, NULL, FAIL);
        for (UINT k = 0; k < 2; k++) {
            bc7_source s[2];
            char what[64];
#define PLANT(result, change, ...) do { memcpy(s, bc7_blocks[soft], sizeof(s)); change; snprintf(what, sizeof(what), __VA_ARGS__); bc7(what, soft, 0, s, result); } while (0)
            for (UINT i = 0; i < 2; i++) {
                PLANT(FAIL, memcpy(s[k].e[i], bc7_blocks[soft][!k].e[!i], 16), "block %u end point %u of the other block", k, i);
                PLANT(FAIL, memset(s[k].e[i], 0, 16), "block %u end point %u is 0", k, i);
                for (UINT c = 0; c < 4; c++) PLANT(soft ? FAIL : DEVIATION, s[k].e[i][c] ^= 64, "block %u end point %u channel %u top bit", k, i, c);
                for (UINT c = 0; c < 4; c++) PLANT(DEVIATION, s[k].e[i][c] ^= 8, "block %u end point %u channel %u middle bit", k, i, c);
            }
            PLANT(FAIL, for (int i = 0; i < 16; i++) s[k].ix[i] = (BYTE)(15 - s[k].ix[i]), "block %u indices reversed", k);
            PLANT(FAIL, for (int i = 0; i < 16; i++) s[k].ix[i] &= 7, "block %u indices without the top bit", k);
            PLANT(soft && k ? FAIL : DEVIATION, for (int i = 0; i < 16; i++) s[k].ix[i] = bc7_blocks[soft][k].ix[i / 4 + i % 4 * 4], "block %u indices in columns", k);
            PLANT(FAIL, for (int i = 0; i < 16; i++) s[k].ix[i] = bc7_blocks[soft][k].ix[i < 15 ? i + 1 : 0], "block %u indices one texel off", k);
        }
    }
    printf("%s\n%s\n", why, wrong ? "SELFTEST FAIL" : "SELFTEST PASS");
    return wrong != 0;
}
