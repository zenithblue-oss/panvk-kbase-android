/* Self-check of the BC6H comparison in scene.h, without a GPU (PanVK project code, MIT). Exit code 0: right.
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
    /* The worst value of each format is in the text, and the format that fails comes first. */
    bc_start();
    bc6h_values("BC6H", g, w, 4, 0);
    bc6h_values("BC6H signed", sg, sw, 4, 1);
    strcpy(gpu_name, "Mali");
    if (bc_result() != FAIL || strncmp(why, "BC6H signed: got -1.005", 23) || !strstr(why, "BC6H 1.5 % (got 1.015, want 1)") || !strstr(why, "BC6H signed 0.5 %")) wrong++;
    printf("%s\n%s\n", why, wrong ? "SELFTEST FAIL" : "SELFTEST PASS");
    return wrong != 0;
}
