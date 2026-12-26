/* Shared part of the PanPlay 3D tests d3d8scene, d3d9scene, d3d10scene and d3d11scene: window, command line, frame loop,
 * statistics, on-screen panels, log and result. PanVK project code, MIT. README.md describes the arguments and the log.
 * A program defines the api_* functions and values below and lists its features; main() is here. */
#include <windows.h>
#include <math.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define W 1280
#define H 720
#define LOG "DXSCENE: "
#define N(a) (sizeof(a) / sizeof((a)[0]))
#define OK(x) do { HRESULT hr_ = (x); if (FAILED(hr_)) die(#x, hr_); } while (0)

/* ---- what each program provides, besides #define API "d3d11" before the include ---- */
/* DEVIATION and KNOWN_LIMIT: wrong by the D3D rules, but a known property of the driver; neither a pass nor a fail (known= in the log). */
enum { NOT_OFFERED = -1, FAIL = 0, PASS = 1, DEVIATION = 2, KNOWN_LIMIT = 3 };
typedef struct { const char *name; int (*check)(void); } feature;
static const feature *api_features;           /* set by api_init */
static int api_count;
static void api_init(HWND w);                 /* device, swap chain, scene */
static void api_before_check(void);           /* back to default state */
static void api_scene(float t);               /* draws the scene into the back buffer */
static void api_hud(const UINT *pixels);      /* W x H, 0xAARRGGBB; NULL: the picture of the last call. Draws the panels */
static HRESULT api_present(void);
static void api_idle(void);                   /* waits for the GPU */
static const UINT *api_grab(void);            /* the back buffer, W x H, 0xXXRRGGBB, before Present */
static HRESULT api_removed(void);             /* state of the device after an error */

static char gpu_name[128] = "?", gpu_driver[48] = "?", level[16] = "?"; /* set by api_init */
static double gpu_ms, gpu_sum;                /* last GPU time of a frame and the sum, 0 when not measured */
static unsigned gpu_n;
static int no_draw;                           /* control run: the programs leave out every draw and dispatch */
static const char *only = "", *skip = ""; /* skip: names with commas between them */

static LARGE_INTEGER qpf;
static double now(void) { LARGE_INTEGER t; QueryPerformanceCounter(&t); return (double)t.QuadPart / (double)qpf.QuadPart; }

static void die(const char *what, HRESULT hr)
{
    static int again;
    HRESULT rr = again++ ? S_OK : api_removed();
    printf(LOG "FAIL api=%s level=%s reason=api hr=0x%08lx removed=0x%08lx call=%.200s\n", API, level, (unsigned long)hr,
           (unsigned long)rr, what);
    TerminateProcess(GetCurrentProcess(), 1); /* a normal exit can wait for ever for a lost device */
}

/* What the program does now, for the watchdog. With the argument trace every step waits for the GPU and is printed. */
static const char *volatile doing = "start";
static volatile LONG beats;
static int trace;
static void step(const char *what)
{
    doing = what;
    InterlockedIncrement(&beats);
    if (!trace) return;
    printf(LOG "step %s\n", what);
    api_idle();
    if (FAILED(api_removed())) die(what, E_FAIL);
}
static DWORD WINAPI watchdog(void *arg) /* 60 s without a step: the device is lost or the driver hangs */
{
    (void)arg;
    for (LONG seen = -1, same = 0;; Sleep(1000)) {
        same = seen == beats ? same + 1 : 0;
        seen = beats;
        if (same < 60) continue;
        printf(LOG "FAIL api=%s level=%s reason=hang during=%.100s\n", API, level, doing);
        TerminateProcess(GetCurrentProcess(), 1);
    }
}

/* ---- check helpers: a check returns the value of one of these ---- */
static char why[560];
static int say(int r, const char *fmt, ...)
{
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(why, sizeof(why), fmt, ap);
    va_end(ap);
    return r;
}
#define bad(...) say(FAIL, __VA_ARGS__)
#define good(...) say(PASS, __VA_ARGS__)
#define missing(...) say(NOT_OFFERED, __VA_ARGS__)
/* Stops the check when a value is not the expected one. */
#define WANT(what, got, want) do { long long g_ = (long long)(got), w_ = (long long)(want); \
    if (g_ != w_) return bad("%s: got 0x%llx, want 0x%llx", what, g_, w_); } while (0)
#define ABOUT(what, got, want, tol) do { double g_ = (got), w_ = (want); \
    if (!(fabs(g_ - w_) <= (tol))) return bad("%s: got %g, want %g", what, g_, w_); } while (0)
/* Two 8-bit RGBA or BGRA colours, each channel within tol. */
static int close8(UINT a, UINT b, int tol)
{
    for (int i = 0; i < 32; i += 8) if (abs((int)(a >> i & 255) - (int)(b >> i & 255)) > tol) return 0;
    return 1;
}
#define COLOR(what, got, want, tol) do { UINT g_ = (got), w_ = (want); \
    if (!close8(g_, w_, tol)) return bad("%s: got %08x, want %08x", what, g_, w_); } while (0)

/* ---- compressed textures: every texel of every format. The result has for each format how many values
 * are off by more than the rules allow, the mean error of all values and the largest one ----
 * PanVK stores them in another compressed form on a Mali GPU to save memory (BC1 as ETC2, BC7 with loss, BC4 and BC5 with 8 bits,
 * unsigned BC6H as B10G11R11).
 * That breaks the D3D11 rules (functional specification 19.5.2), but on purpose: DEVIATION. Each format has a limit for it, and
 * anything above is a FAIL, as every difference is on another GPU. The limits are not derived but measured: the largest difference
 * on a Mali-G57 and a Mali-G615 plus 3 steps of 255 (BC1 to BC3: 67, in a block with four strong colours; BC4 and BC5: 13).
 * Only BC_6H is derived: half a step of the 5 bit mantissa of B10G11R11 is up to 1.57 % of the value. */
#define BC_COLOR 70
#define BC_ALPHA 16
/* BC7 is judged by the mean error of its worst 4 x 4 block, in steps of 255, as AFRC (Mali v10 and later) is far off in single values.
 * Soft: close end points and indices that run smoothly, as in pictures. PROVISIONAL limit. Hard: far end points and jumping indices, which AFRC
 * stores badly (13 on Mali v13), so this limit finds swapped blocks, whole wrong end points and most wrong indices (32 and more). It lets one
 * wrong top bit of an end point through (16), which the soft blocks find. Both let a wrong middle bit through (2). bc6h_selftest.c has the
 * numbers. */
#define BC_7_SOFT 4.0
#define BC_7_HARD 24.0
#define BC_6H 1.6 /* percent */
/* all: the values of a format so far, off: those above the tolerance, block: the largest mean of a block */
static struct { char list[400], first[90]; double now, worst, sum, block; int n, all, off, out, over; } bc;
static void bc_start(void) { memset(&bc, 0, sizeof(bc)); }
/* layer -1: a texture without levels and layers */
static void bc_value(const char *name, int level_, int layer, double got, double want, double tol)
{
    double d = fabs(got - want);
    if (!(d <= tol)) {
        char where[32] = "";
        if (layer >= 0) snprintf(where, sizeof(where), " level %d layer %d", level_, layer);
        if (!bc.out++) snprintf(bc.first, sizeof(bc.first), "%s%s: got %g, want %g", name, where, got, want);
        if (!(d <= bc.worst)) bc.worst = d;
        bc.off++;
    }
    if (!(d <= bc.now)) bc.now = d;
    bc.sum += d;
    bc.all++;
}
static void bc_add(const char *fmt, ...) /* to the list */
{
    size_t at = strlen(bc.list);
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(bc.list + at, sizeof(bc.list) - at, fmt, ap);
    va_end(ap);
}
static void bc_line(const char *name)
{
    bc_add("%s%s %d/%d mean %.3g max %.3g", bc.n++ ? ", " : "", name, bc.off, bc.all, bc.sum / bc.all * 255, bc.now * 255);
    bc.now = bc.worst = bc.sum = bc.block = 0;
    bc.all = bc.off = 0;
}
static void bc_end(const char *name, int limit) /* of one format, by its largest difference */
{
    if (bc.worst * 255 > limit) bc.over = 1;
    bc_line(name);
}
/* A block of BC7 at g in a picture of w texels a line, after its values. By block, as one wrong block among many hardly moves the mean of all. */
static inline void bc7_block(const float *g, UINT w, float want[16][4])
{
    double sum = 0;
    for (UINT i = 0; i < 64; i++) sum += fabs(g[i / 16 * w * 4 + i % 16] - want[i / 4][i % 4]);
    if (!(sum / 64 <= bc.block)) bc.block = sum / 64;
}
static inline void bc7_end(const char *name, double limit)
{
    double block = bc.block * 255;
    int over = bc.worst > 0 && !(block <= limit);
    bc.over |= over;
    bc_line(name);
    bc_add(over ? " block %.3g over %g" : " block %.3g", block, limit);
}
static inline void put(BYTE *b, int *at, UINT v, int bits) { for (int i = 0; i < bits; i++, ++*at) if (v >> i & 1) b[*at / 8] |= (BYTE)(1 << *at % 8); }
static const int bc_weight[16] = { 0, 4, 9, 13, 17, 21, 26, 30, 34, 38, 43, 47, 51, 55, 60, 64 };
typedef struct { UINT e[2][4]; BYTE ix[16]; } bc7_source; /* end points with 7 bits, and the steps from the first to the second */
/* [soft][block]. Soft: in each channel every bit is 0 in one of the 4 end points and 1 in another. The first index is below 8. */
static const bc7_source bc7_blocks[2][2] = {
    { { { { 5, 100, 127, 64 }, { 120, 3, 60, 127 } }, { 0, 5, 10, 15, 4, 9, 14, 3, 8, 13, 2, 7, 12, 1, 6, 11 } },
      { { { 45, 100, 127, 64 }, { 120, 3, 60, 97 } }, { 1, 6, 11, 0, 5, 10, 15, 4, 9, 14, 3, 8, 13, 2, 7, 12 } } },
    { { { { 48, 77, 53, 80 }, { 60, 66, 64, 69 } }, { 0, 3, 6, 9, 2, 5, 8, 11, 4, 7, 10, 13, 6, 9, 12, 15 } },
      { { { 67, 61, 63, 58 }, { 79, 50, 74, 47 } }, { 6, 4, 2, 0, 9, 7, 5, 3, 12, 10, 8, 6, 15, 13, 11, 9 } } },
};
/* Block k in BC7 mode 6: RGBA with 7 bits and a common lowest bit per end point, 16 steps. b: the block, all 0 before; w: its texels */
static inline void bc7_make(UINT k, const bc7_source *s, BYTE *b, float w[16][4])
{
    const UINT low[2] = { 1, k };
    int at = 0;
    put(b, &at, 1 << 6, 7);
    for (int c = 0; c < 4; c++) for (int i = 0; i < 2; i++) put(b, &at, s->e[i][c], 7);
    for (int i = 0; i < 2; i++) put(b, &at, low[i], 1);
    for (int i = 0; i < 16; i++) {
        UINT t = (UINT)bc_weight[s->ix[i]];
        put(b, &at, s->ix[i], i ? 4 : 3); /* the top bit of the first index is not stored */
        for (int c = 0; c < 4; c++) w[i][c] = (float)(((64 - t) * (s->e[0][c] << 1 | low[0]) + t * (s->e[1][c] << 1 | low[1]) + 32) >> 6) / 255;
    }
}

/* The error in percent of the value. Below 2^-14 the steps of B10G11R11 stay the same size, so there it is percent of 2^-14. */
static inline double bc6h_error(double got, double want, int is_signed)
{
    double d = fabs(got - want), of = is_signed ? fabs(want) : fmax(fabs(want), 0x1p-14);
    return d == 0 ? 0 : isnan(d) ? HUGE_VAL : 100 * d / of;
}
/* All n values of BC6H. Signed BC6H has no DEVIATION: PanVK stores it without loss. 0 has to be exact and has no percent: it is reported by itself. */
static inline void bc6h_values(const char *name, const float *got, const float *want, int n, int is_signed)
{
    double worst = 0, sum = 0, zero = 0;
    int k = 0, z = 0, off = 0, over;
    for (int i = 0; i < n; i++) {
        double e = want[i] == 0 ? 0 : bc6h_error(got[i], want[i], is_signed);
        if (want[i] == 0 && got[i] != 0) { off++; if (!(fabs(got[i]) <= zero)) { zero = isnan(got[i]) ? HUGE_VAL : fabs(got[i]); z = i; } }
        if (e > 0.1) off++;
        if (e > worst) { worst = e; k = i; }
        sum += e;
    }
    bc_add("%s%s %d/%d mean %.3g %% max %.3g %%", bc.n++ ? ", " : "", name, off, n, sum / n, worst);
    if (!off) return;
    if (worst > 0.1) bc_add(" (got %g, want %g)", got[k], want[k]);
    if (zero > 0) { bc_add(" 0 off by %.3g", zero); k = z; }
    over = zero > 0 || worst > (is_signed ? 0.1 : BC_6H);
    if (!bc.out++ || (over && !bc.over)) snprintf(bc.first, sizeof(bc.first), "%s: got %g, want %g", name, got[k], want[k]);
    bc.over |= over;
}
static int bc_result(void)
{
    if (!bc.out) return good("steps of 255: %s", bc.list);
    if (strstr(gpu_name, "Mali") && !bc.over) return say(DEVIATION, "textures compressed to save memory. Steps of 255: %s", bc.list);
    return bad("%s. Steps of 255: %s", bc.first, bc.list);
}

static inline float half_float(UINT h) /* no infinity or NaN */
{
    float m = (float)(h & 1023), v = h >> 10 & 31 ? ldexpf(1024 + m, (int)(h >> 10 & 31) - 25) : ldexpf(m, -24);
    return h >> 15 & 1 ? -v : v;
}
static inline float srgb(float x) { return x <= 0.0031308f ? 12.92f * x : 1.055f * powf(x, 1 / 2.4f) - 0.055f; }

/* ---- small vector and matrix library; m[row][column], v' = M v ---- */
typedef struct { float x, y, z; } v3;
typedef struct { float m[4][4]; } mat;
static inline v3 V(float x, float y, float z) { return (v3){ x, y, z }; }
static inline v3 sub(v3 a, v3 b) { return V(a.x - b.x, a.y - b.y, a.z - b.z); }
static inline float dot(v3 a, v3 b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
static inline v3 cross(v3 a, v3 b) { return V(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x); }
static inline v3 norm(v3 a) { float s = 1 / sqrtf(dot(a, a)); return V(a.x * s, a.y * s, a.z * s); }
static inline mat mmul(mat a, mat b)
{
    mat r;
    for (int i = 0; i < 4; i++) for (int j = 0; j < 4; j++) {
        r.m[i][j] = 0;
        for (int k = 0; k < 4; k++) r.m[i][j] += a.m[i][k] * b.m[k][j];
    }
    return r;
}
static inline mat transpose(mat a) { mat r; for (int i = 0; i < 16; i++) r.m[i % 4][i / 4] = a.m[i / 4][i % 4]; return r; }
static inline mat identity(void) { return (mat){ { { 1, 0, 0, 0 }, { 0, 1, 0, 0 }, { 0, 0, 1, 0 }, { 0, 0, 0, 1 } } }; }
static inline mat look_at(v3 pos, v3 at)
{
    v3 f = norm(sub(at, pos)), r = norm(cross(V(0, 1, 0), f)), u = cross(f, r);
    return (mat){ { { r.x, r.y, r.z, -dot(r, pos) }, { u.x, u.y, u.z, -dot(u, pos) }, { f.x, f.y, f.z, -dot(f, pos) }, { 0, 0, 0, 1 } } };
}
static inline mat perspective(float fov, float aspect, float zn, float zf)
{
    float y = 1 / tanf(fov / 2);
    return (mat){ { { y / aspect, 0, 0, 0 }, { 0, y, 0, 0 }, { 0, 0, zf / (zf - zn), -zn * zf / (zf - zn) }, { 0, 0, 1, 0 } } };
}
static inline mat ortho(float size, float zn, float zf)
{
    return (mat){ { { 2 / size, 0, 0, 0 }, { 0, 2 / size, 0, 0 }, { 0, 0, 1 / (zf - zn), -zn / (zf - zn) }, { 0, 0, 0, 1 } } };
}
/* Turned around y by a and around x by b, scaled by s, moved to p. */
static inline mat place(v3 p, float a, float b, float s)
{
    float ca = cosf(a), sa = sinf(a), cb = cosf(b), sb = sinf(b);
    return (mat){ { { s * ca, s * sa * sb, s * sa * cb, p.x }, { 0, s * cb, -s * sb, p.y }, { -s * sa, s * ca * sb, s * ca * cb, p.z }, { 0, 0, 0, 1 } } };
}

/* ---- generated geometry: a torus knot (p, q) as an indexed triangle list ---- */
typedef struct { float p[3], n[3], uv[2]; } vertex;
#define KNOT_U 192
#define KNOT_V 16
#define KNOT_VERTS ((KNOT_U + 1) * (KNOT_V + 1))
#define KNOT_INDICES (KNOT_U * KNOT_V * 6)
static inline v3 knot_line(float t)
{
    float r = 1 + 0.42f * cosf(3 * t);
    return V(r * cosf(2 * t), 0.62f * sinf(3 * t), r * sinf(2 * t));
}
static inline void knot(vertex *v, WORD *ix)
{
    for (int i = 0; i <= KNOT_U; i++) for (int j = 0; j <= KNOT_V; j++) {
        float t = 6.2831853f * (float)i / KNOT_U, a = 6.2831853f * (float)j / KNOT_V;
        v3 c = knot_line(t), f = norm(sub(knot_line(t + 0.01f), c)), s = norm(cross(f, V(0, 1, 0.1f))), u = cross(s, f);
        v3 n = V(s.x * cosf(a) + u.x * sinf(a), s.y * cosf(a) + u.y * sinf(a), s.z * cosf(a) + u.z * sinf(a));
        *v++ = (vertex){ { c.x + 0.2f * n.x, c.y + 0.2f * n.y, c.z + 0.2f * n.z }, { n.x, n.y, n.z }, { 16.0f * (float)i / KNOT_U, 2.0f * (float)j / KNOT_V } };
    }
    for (int i = 0; i < KNOT_U; i++) for (int j = 0; j < KNOT_V; j++) {
        WORD a = (WORD)(i * (KNOT_V + 1) + j), b = (WORD)(a + KNOT_V + 1);
        const WORD q[6] = { a, (WORD)(a + 1), b, b, (WORD)(a + 1), (WORD)(b + 1) };
        memcpy(ix, q, sizeof(q));
        ix += 6;
    }
}
/* Tiles with a darker joint, 0xAARRGGBB. */
static inline UINT tile_texel(int x, int y, int size)
{
    int k = size / 4, edge = x % k < 2 || y % k < 2, odd = (x / k + y / k) & 1;
    UINT h = (UINT)(x / k * 7 + y / k * 13) * 2654435761u >> 28;
    UINT r = edge ? 40 : (odd ? 200 : 90) + h, g = edge ? 44 : (odd ? 190 : 110) + h, b = edge ? 52 : (odd ? 170 : 140) + h;
    return 0xff000000u | r << 16 | g << 8 | b;
}

/* ---- block compression: decoders written from the format description, as the reference ---- */
static inline void bc_color(const unsigned char *b, int four, float out[16][4]) /* BC1, colour of BC2 and BC3 (four = 1) */
{
    UINT c[2] = { (UINT)(b[0] | b[1] << 8), (UINT)(b[2] | b[3] << 8) }, ix = b[4] | b[5] << 8 | b[6] << 16 | (UINT)b[7] << 24;
    float p[4][4];
    for (int i = 0; i < 2; i++) {
        p[i][0] = (float)(c[i] >> 11) / 31;
        p[i][1] = (float)(c[i] >> 5 & 63) / 63;
        p[i][2] = (float)(c[i] & 31) / 31;
        p[i][3] = 1;
    }
    four |= c[0] > c[1];
    for (int k = 0; k < 4; k++) {
        p[2][k] = four ? (2 * p[0][k] + p[1][k]) / 3 : (p[0][k] + p[1][k]) / 2;
        p[3][k] = four ? (p[0][k] + 2 * p[1][k]) / 3 : 0;
    }
    for (int i = 0; i < 16; i++) memcpy(out[i], p[ix >> 2 * i & 3], sizeof(p[0]));
}
static inline void bc_alpha(const unsigned char *b, int is_signed, int ch, float out[16][4]) /* BC4, one channel of BC5, alpha of BC3 */
{
    float p[8], lo = is_signed ? -1 : 0;
    unsigned long long ix = 0;
    int a = is_signed ? (signed char)b[0] : b[0], c = is_signed ? (signed char)b[1] : b[1];
    p[0] = is_signed ? fmaxf(-1, (float)a / 127) : (float)a / 255;
    p[1] = is_signed ? fmaxf(-1, (float)c / 127) : (float)c / 255;
    for (int i = 2; i < 8; i++)
        p[i] = a > c ? ((float)(8 - i) * p[0] + (float)(i - 1) * p[1]) / 7 : i < 6 ? ((float)(6 - i) * p[0] + (float)(i - 1) * p[1]) / 5 : i == 6 ? lo : 1;
    for (int i = 0; i < 6; i++) ix |= (unsigned long long)b[2 + i] << 8 * i;
    for (int i = 0; i < 16; i++) out[i][ch] = p[ix >> 3 * i & 7];
}

/* ---- statistics and panels ---- */
static const struct { char c; unsigned char r[7]; } FONT[] = { /* 5x7, bit 4 = left; the font of dx12/fl12-3d */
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
    { '+', { 0, 4, 4, 31, 4, 4, 0 } },
};
#define WHITE 0xffffffffu
#define GREY 0xffb8c0c8u
#define CYAN 0xffa0f0ffu
#define RED 0xffff5050u
#define GREEN 0xff80f070u
#define AMBER 0xffffc840u
#define PANEL 0xc0080c14u
#define FT 1024
#define BARS 110
#define ROWS 45                 /* as many lines of 15 pixels fit into the picture; the rest is at the lower left */
#define MAX_FEATURES 52
#define HUD_LEFT 372            /* the panels are in x < HUD_LEFT and x >= HUD_RIGHT; the rest of the picture is empty */
#define HUD_RIGHT (W - 420)
static float ft[FT];            /* frame times in ms, without the time of checks */
static double ft_sum;
static unsigned frames, checks;
static int state[MAX_FEATURES], fails[MAX_FEATURES], last[MAX_FEATURES], runs[MAX_FEATURES];
static char state_why[MAX_FEATURES][sizeof(why)];
static UINT hud_px[W * H];

static int cmpf(const void *a, const void *b) { float x = *(const float *)a, y = *(const float *)b; return (x < y) - (x > y); }
static double low1(void) /* fps of the slowest 1 % of the last FT frames */
{
    static float s[FT];
    unsigned n = frames - 1 < FT ? frames - 1 : FT, k = n / 100 ? n / 100 : 1;
    double sum = 0;
    if (frames < 2) return 0;
    memcpy(s, ft, sizeof(s[0]) * n);
    qsort(s, n, sizeof(s[0]), cmpf);
    for (unsigned i = 0; i < k; i++) sum += s[i];
    return sum > 0 ? 1000.0 * k / sum : 0;
}
static double avg_fps(void) { return ft_sum > 0 ? (frames - 1) * 1000 / ft_sum : 0; }
static void box(int x, int y, int w, int h, UINT color)
{
    for (int j = y; j < y + h && j < H; j++) for (int i = x; i < x + w && i < W; i++) hud_px[j * W + i] = color;
}
static void text(int x, int y, UINT color, const char *fmt, ...)
{
    char s[128];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(s, sizeof(s), fmt, ap);
    va_end(ap);
    for (const char *p = s; *p; p++, x += 12) {
        char c = *p >= 'a' && *p <= 'z' ? (char)(*p - 32) : *p;
        for (unsigned i = 0; i < N(FONT); i++) if (FONT[i].c == c)
            for (int k = 0; k < 35; k++) if (FONT[i].r[k / 5] >> (4 - k % 5) & 1) box(x + k % 5 * 2, y + k / 5 * 2, 2, 2, color);
    }
}
static int count(int s) { int n = 0; for (int i = 0; i < api_count; i++) n += state[i] == s; return n; }
static void draw_hud(void)
{
    unsigned n = frames < 2 ? 1 : frames - 1 < 30 ? frames - 1 : 30;
    double ms = 0;
    int y = 20, x = HUD_RIGHT + 8, right = api_count < ROWS ? api_count : ROWS, row = (H - 44) / right > 18 ? 18 : (H - 44) / right;
    int low = H - 12 - row * (api_count - right); /* top of the lines at the lower left */
    for (unsigned i = 0; i < n; i++) ms += ft[(frames - 2 - i) % FT] / n;
    if (frames < 2 || ms <= 0) ms = 1;
    memset(hud_px, 0, sizeof(hud_px));
    box(12, 12, 348, 238, PANEL);
    text(22, y, WHITE, "%s 3D TEST", API);
    for (unsigned i = 0; i < BARS && i + 1 < frames; i++) { /* newest at the right; full height = 50 ms */
        float f = ft[(frames - 2 - i) % FT];
        int h = f * 0.72f < 1 ? 1 : f * 0.72f > 36 ? 36 : (int)(f * 0.72f);
        box(22 + 3 * (int)(BARS - 1 - i), y + 58 - h, 2, h, f > 33.4f ? RED : f > 16.7f ? AMBER : GREEN);
    }
    y += 66;
    text(22, y, WHITE, "FPS %.1f  %.2f MS", 1000 / ms, ms);
    text(22, y += 18, GREY, "AVG %.1f  1%% LOW %.1f", avg_fps(), low1());
    if (gpu_n) text(22, y += 18, CYAN, "GPU %.2f MS", gpu_ms);
    text(22, y += 18, WHITE, "%.27s", gpu_name);
    if (strlen(gpu_name) > 27) text(22, y += 18, WHITE, "  %.25s", gpu_name + 27);
    text(22, y += 18, GREY, "DRIVER %.20s", gpu_driver);
    text(22, y += 18, GREY, "LEVEL %s  %dX%d", level, W, H);
    if (count(FAIL)) text(22, y += 18, RED, "CHECK FAIL %d OF %d", count(FAIL), api_count);
    else text(22, y += 18, GREEN, "CHECK PASS (%u)", checks);

    y = 262;
    for (int k = 0; k < 2 * api_count; k++) if (k < api_count ? state[k] == FAIL : state[k - api_count] > PASS) { /* what was wrong, 28 letters in a line, as long as there is room */
        int i = k % api_count;
        char s[sizeof(why) + 24];
        int n = snprintf(s, sizeof(s), "%.20s: %s", api_features[i].name, state_why[i]), lines = 0;
        for (int from = 0, to; from < n && y + 18 * lines + 26 < low; from = to + (s[to] == ' '), lines++) {
            to = from + 28 < n ? from + 28 : n;
            if (to < n) while (to > from && s[to] != ' ') to--;
            if (to == from) to = from + 28 < n ? from + 28 : n;
            box(12, y + 18 * lines, 348, 18, PANEL);
            text(22, y + 2 + 18 * lines, lines ? GREY : state[i] ? CYAN : RED, "%.*s", to - from, s + from);
        }
        y += 18 * lines + 8;
    }

    box(HUD_RIGHT, 12, 408, 30 + row * right, PANEL);
    if (api_count > right) box(12, low - 2, 348, H - 8 - low, PANEL);
    text(x, 18, WHITE, "%d PASS %d FAIL %d KNOWN %d NOT OFF.", count(PASS), count(FAIL), count(DEVIATION) + count(KNOWN_LIMIT), count(NOT_OFFERED));
    for (int i = 0; i < api_count; i++) {
        static const char *const word[] = { "NOT OFFERED", "FAIL", "PASS", "DEVIATION", "KNOWN LIMIT" };
        static const UINT color[] = { AMBER, RED, GREEN, CYAN, CYAN };
        const char *w = word[state[i] + 1];
        int left = i >= right, x0 = left ? 18 : x, y0 = left ? low + row * (i - right) : 38 + row * i;
        if (i % 2) box(left ? 12 : HUD_RIGHT, y0 - 1, left ? 348 : 408, row, 0xd0243048u); /* stripes: the lines are close together */
        text(x0, y0, state[i] == FAIL ? RED : GREY, "%.20s", api_features[i].name);
        text(x0 + 12 * ((left ? 28 : 33) - (int)strlen(w)), y0, color[state[i] + 1], "%s", w);
    }
}
/* ---- checks ---- */
static const char *log_name(int i) /* the name of a feature without blanks */
{
    static char s[2][64];
    static int k;
    k ^= 1;
    snprintf(s[k], sizeof(s[k]), "%s", api_features[i].name);
    for (char *p = s[k]; *p; p++) if (*p == ' ') *p = '_';
    return s[k];
}
/* A feature that was wrong once stays wrong: it has to be right in every round, before the first frame, during the scene and at the end.
 * Prints the result of a round when it is the first or last one or not the same as before. */
static void run_check(int i, int print)
{
    static const char *const word[] = { "NOT_OFFERED", "FAIL", "PASS", "DEVIATION", "KNOWN_LIMIT" };
    int r;
    const char *s = strstr(skip, log_name(i));
    if (*only && strcmp(only, log_name(i))) return;
    for (size_t n = strlen(log_name(i)); s; s = strstr(s + 1, log_name(i)))
        if ((s == skip || s[-1] == ',') && (!s[n] || s[n] == ',')) return;
    why[0] = 0;
    step(api_features[i].name);
    api_before_check();
    r = api_features[i].check();
    checks++;
    if (r == FAIL) fails[i]++;
    if (print || r != last[i]) printf(LOG "check %s %s %s (round %d)\n", log_name(i), word[r + 1], why, runs[i] + 1);
    last[i] = r;
    if (!runs[i]++ || (r == FAIL ? fails[i] == 1 : !fails[i] && r >= state[i])) {
        state[i] = r;
        snprintf(state_why[i], sizeof(why), "%s", why);
    }
}

/* ---- program ---- */
static int closing;
static LRESULT CALLBACK wndproc(HWND h, UINT m, WPARAM w, LPARAM l)
{
    if (m == WM_CLOSE) { closing = 1; return 0; }
    return DefWindowProcA(h, m, w, l);
}
static HWND window(void)
{
    WNDCLASSA wc = { .lpfnWndProc = wndproc, .hInstance = GetModuleHandleA(NULL), .lpszClassName = "dxscene" };
    RECT r = { 0, 0, W, H };
    char title[64];
    RegisterClassA(&wc);
    AdjustWindowRect(&r, WS_OVERLAPPEDWINDOW, FALSE);
    snprintf(title, sizeof(title), "%s 3D test", API);
    return CreateWindowA("dxscene", title, WS_OVERLAPPEDWINDOW | WS_VISIBLE, CW_USEDEFAULT, CW_USEDEFAULT, r.right - r.left,
                         r.bottom - r.top, NULL, NULL, wc.hInstance, NULL);
}
static void save_bmp(const char *file, const UINT *px)
{
    BITMAPFILEHEADER f = { 0x4d42, sizeof(f) + sizeof(BITMAPINFOHEADER) + W * H * 4, 0, 0, sizeof(f) + sizeof(BITMAPINFOHEADER) };
    BITMAPINFOHEADER b = { sizeof(b), W, -H, 1, 32, 0, 0, 0, 0, 0, 0 };
    static UINT solid[W * H]; /* some viewers take the X byte for alpha */
    FILE *o = fopen(file, "wb");
    int ok;
    for (int i = 0; i < W * H; i++) solid[i] = px[i] | 0xff000000u;
    ok = o && fwrite(&f, sizeof(f), 1, o) && fwrite(&b, sizeof(b), 1, o) && fwrite(solid, sizeof(solid), 1, o);
    if (o && fclose(o)) ok = 0;
    printf(LOG "picture %s %s\n", file, ok ? "written" : "not written");
}
static int finish(double t0, double startup)
{
    int code;
    char list[400] = "";
    for (int i = 0; i < api_count; i++) if (state[i] == FAIL && strlen(list) < 300) {
        if (*list) strcat(list, ",");
        strcat(list, log_name(i));
    }
    for (int i = 0; i < api_count; i++) if (fails[i]) printf(LOG "failed %s times=%d of=%d first: %s\n", log_name(i), fails[i], runs[i], state_why[i]);
    for (int i = 0; i < api_count; i++) if (state[i] > PASS) printf(LOG "known %s %s\n", log_name(i), state_why[i]);
    code = count(FAIL) != 0;
    printf(LOG "%s api=%s level=%s%s%s features=%d pass=%d fail=%d known=%d not_offered=%d checks=%u frames=%u secs=%.1f fps=%.1f low1=%.1f "
           "gpu_ms=%.2f startup=%.1f driver=\"%s\" adapter=\"%s\"\n", code ? "FAIL" : "PASS", API, level, code ? " reason=" : "", list,
           api_count, count(PASS), count(FAIL), count(DEVIATION) + count(KNOWN_LIMIT), count(NOT_OFFERED), checks, frames, frames ? now() - t0 : 0, avg_fps(), low1(),
           gpu_n ? gpu_sum / gpu_n : 0, startup, gpu_driver, gpu_name);
    fflush(stdout);
    return code;
}
int main(int argc, char **argv)
{
    const char *e, *shot = NULL;
    double secs = 0, t_init, t0 = 0, last = 0, next_check = 0, next_line = 0, next_hud = 0, startup = 0;
    unsigned limit = 0, line_frames = 0;
    int hud = 1, bad_arg = 0, turn = 0, present = 1;
    HWND w;

    setvbuf(stdout, NULL, _IONBF, 0);
    QueryPerformanceFrequency(&qpf);
    t_init = now();
    if ((e = getenv("DXSCENE_SECS")) && *e) secs = atof(e);
    for (int i = 1; i < argc; i++) {
        if (!strcmp(argv[i], "-secs") && i + 1 < argc) secs = atof(argv[++i]);
        else if (!strcmp(argv[i], "-frames") && i + 1 < argc) limit = (unsigned)atoi(argv[++i]);
        else if (!strcmp(argv[i], "-only") && i + 1 < argc) only = argv[++i];
        else if (!strcmp(argv[i], "-skip") && i + 1 < argc) skip = argv[++i];
        else if (!strcmp(argv[i], "-shot") && i + 1 < argc) shot = argv[++i];
        else if (!strcmp(argv[i], "nohud")) hud = 0;
        else if (!strcmp(argv[i], "nodraw")) no_draw = 1;
        else if (!strcmp(argv[i], "nopresent")) present = 0;
        else if (!strcmp(argv[i], "trace")) trace = 1;
        else bad_arg = 1;
    }
    printf(LOG "start api=%s secs=%g frames=%u control=%s %dx%d\n", API, secs, limit, no_draw ? "nodraw" : "none", W, H);
    if (bad_arg) {
        printf(LOG "FAIL api=%s level=? reason=usage: %sscene.exe [-secs N] [-frames N] [-only feature] [-skip a,b] [-shot file.bmp] [nohud] [nodraw] [nopresent] [trace]\n",
               API, API);
        return 1;
    }
    if (api_count > MAX_FEATURES) die("MAX_FEATURES", E_FAIL);
    CloseHandle(CreateThread(NULL, 0, watchdog, NULL, 0, NULL));
    w = window();
    api_init(w);
    printf(LOG "adapter=\"%s\" driver=\"%s\" level=%s\n", gpu_name, gpu_driver, level);
    if (*only || *skip) printf(LOG "not the whole test: only=%s skip=%s\n", only, skip);
    if (*only || *skip) for (int i = 0; i < api_count; i++) state[i] = NOT_OFFERED;
    for (int i = 0; i < api_count; i++) run_check(i, 1);
    if (*only && !checks) die("-only: no such feature", E_INVALIDARG);
    if (no_draw) { /* without draws every check that looks at a result has to fail */
        for (int i = 0; i < api_count; i++) if (state[i] == PASS) printf(LOG "control passes_without_draws %s\n", log_name(i));
        return finish(0, 0);
    }

    for (;;) {
        MSG m;
        HRESULT hr;
        double t;
        while (PeekMessageA(&m, NULL, 0, 0, PM_REMOVE)) { TranslateMessage(&m); DispatchMessageA(&m); }
        if (!frames || !trace) step("frame");
        api_before_check();
        api_scene(frames ? (float)(now() - t0) : 0);
        if (hud) {
            int fresh = now() >= next_hud;
            if (fresh) { draw_hud(); next_hud = now() + 0.25; } /* numbers: 4 times a second */
            api_hud(fresh ? hud_px : NULL);
        }
        if (shot && frames == (limit ? limit - 1 : 60)) save_bmp(shot, api_grab());
        if (present) hr = api_present();
        else { api_idle(); hr = api_removed(); } /* a computer without a screen */
        if (FAILED(hr)) die("Present", hr);
        t = now();
        if (!frames++) {
            t0 = last = next_line = t;
            next_check = t + 1;
            startup = t - t_init;
            printf(LOG "first frame startup=%.1f\n", startup);
        } else {
            ft[(frames - 2) % FT] = (float)((t - last) * 1000);
            ft_sum += (t - last) * 1000;
        }
        last = t;
        if (frames <= 10 || frames % 60 == 0) printf(LOG "Present frame=%u hr=0x%08lx\n", frames, (unsigned long)hr);
        if (t - next_line >= 1) {
            printf(LOG "fps=%.1f frames=%u t=%.1f\n", (frames - line_frames) / (t - next_line), frames, t - t0);
            line_frames = frames;
            next_line = t;
        }
        if (closing || (secs > 0 && t - t0 >= secs) || (limit && frames >= limit)) break;
        if (t >= next_check) { /* one feature per second, beside the moving scene */
            run_check(turn++ % api_count, 0);
            api_idle();
            next_check = t + 1;
            last = now(); /* the check is not part of a frame time */
        }
    }
    for (int i = 0; i < api_count; i++) run_check(i, 1);
    return finish(t0, startup);
}
