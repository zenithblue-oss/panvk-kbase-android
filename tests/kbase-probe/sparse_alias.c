/* sparse_alias - PanProbe test: can stock kbase rebind 64 KiB tiles at a stable GPU VA, with real page aliasing,
 * while other threads of the process mmap at the same time?
 *
 * Mechanism: tiles are MEM_ALIAS regions. kbase refuses MAP_FIXED, but its own search takes the highest free gap below
 * the end of the SAME_VA zone. MEM_JIT_INIT(va_pages) moves that end down, below where an ordinary mmap(NULL) goes, so a
 * hole opened in our arena is the first gap kbase finds and is never the first gap of another thread.
 *
 *  - own /dev/mali0 context, valid ioctl arguments, no Vulkan driver loaded, no deliberate GPU fault;
 *  - arch from gpuprops: v9 and CSF v10-v14 use GPU loads and stores, v6/v7 GPU stores only (no Bifrost shader here);
 *  - a lost GPU context turns later GPU checks into SKIP plus one FAIL, waits are bounded, a watchdog ends the process.
 * Output: PASS|FAIL|SKIP|INFO lines, SUMMARY, then RESULT PASS|FAIL|SKIP. Exit 1 on FAIL.
 * Usage: sparse_alias [driver.so, ignored] | sparse_alias control (no zone separation: shows the theft) | sparse_alias full
 *        (region count up to the kernel limit; standalone only, it starves the process of mappings) */
#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <pthread.h>
#include <signal.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <time.h>
#include <unistd.h>

typedef unsigned long long ull;
#define PG 4096ull
#define TILE 65536ull
#define MIB (1ull << 20)
#define GIB (1ull << 30)
#define LIMIT_S 55
#ifndef MAP_FIXED_NOREPLACE
#define MAP_FIXED_NOREPLACE 0x100000
#endif

/* ---- kbase UAPI subset ---- */
#define KB(nr, t) _IOWR(0x80, nr, t)
#define KBW(nr, t) _IOW(0x80, nr, t)
struct kb_ver { uint16_t major, minor; };
struct kb_props { uint64_t buffer; uint32_t size, flags; };
union kb_alloc { struct { uint64_t va_pages, commit_pages, extension, flags; } in; struct { uint64_t flags, gpu_va; } out; };
struct kb_ai { uint64_t handle, offset, length; };
union kb_alias { struct { uint64_t flags, stride, nents, info; } in; struct { uint64_t flags, gpu_va, va_pages; } out; };
struct kb_jit { uint64_t va_pages; uint8_t max_allocations, trim_level, group_id, pad[5]; uint64_t phys_pages; };
struct kb_jit_11_5 { uint64_t va_pages; uint8_t max_allocations, trim_level, group_id, pad[5]; };
struct kb_jit_10_2 { uint64_t va_pages; };
struct kb_u64 { uint64_t v; };
struct kb_submit { uint64_t addr; uint32_t nr_atoms, stride; };
struct kb_qreg { uint64_t va; uint32_t size; uint8_t prio, pad[3]; };
union kb_bind { struct { uint64_t va; uint8_t group, csi, pad[6]; } in; struct { uint64_t handle; } out; };
union kb_group { /* full layout; the older ioctls take its first 32 / 40 bytes */
   struct { uint64_t tiler, frag, comp; uint8_t cs_min, prio, tiler_max, frag_max, comp_max, pad[3 + 72]; } in;
   struct { uint8_t handle, pad[3]; uint32_t uid; } out;
   uint8_t raw[112];
};
struct kb_g32 { uint8_t b[32]; };
struct kb_g40 { uint8_t b[40]; };
struct kb_g112 { uint8_t b[112]; };
struct kb_note { uint8_t type, pad[7], body[56]; };
struct kb_atom { /* base_jd_atom_v2 (56 bytes), MediaTek frame_nr and padding after it */
   uint64_t jc, udata[2], extres; uint16_t nr_extres; uint8_t jit[2], dep[4], nr, prio, dev, slot; uint32_t req;
   uint8_t pad[8]; uint32_t frame_nr, tail;
};
struct kb_event { uint32_t code; uint8_t nr, pad[3]; uint64_t udata[2]; };
_Static_assert(sizeof(union kb_group) == 112 && sizeof(struct kb_atom) == 64 && sizeof(struct kb_event) == 24, "uapi layout");

#define F_CPU_RD 1ull
#define F_CPU_WR 2ull
#define F_GPU_RD 4ull
#define F_GPU_WR 8ull
#define F_GPU_EX 16ull
#define F_COH_LOCAL (1ull << 11)
#define F_SAME_VA (1ull << 13)

/* ---- reporting ---- */
static int g_pass, g_fail, g_skip;
#define P(...) (g_pass++, line("PASS ", __VA_ARGS__))
#define F(...) (g_fail++, line("FAIL ", __VA_ARGS__))
#define S(...) (g_skip++, line("SKIP ", __VA_ARGS__))
#define I(...) line("INFO ", __VA_ARGS__)
#define line(tag, ...) (printf(tag __VA_ARGS__), printf("\n"), fflush(stdout))

static int
finish(void)
{
   printf("SUMMARY pass=%d fail=%d skip=%d\n", g_pass, g_fail, g_skip);
   printf("RESULT %s\n", g_fail ? "FAIL" : g_pass ? "PASS" : "SKIP");
   fflush(stdout);
   return g_fail ? 1 : 0;
}

static void
on_signal(int sig)
{
   const char *m = sig == SIGALRM ? "FAIL watchdog: over the time limit\nRESULT FAIL\n" : "FAIL crash: SIGSEGV or SIGBUS\nRESULT FAIL\n";
   ssize_t r = write(STDOUT_FILENO, m, strlen(m));
   (void)r;
   _exit(1);
}

static uint64_t
now(void)
{
   struct timespec t;
   clock_gettime(CLOCK_MONOTONIC, &t);
   return t.tv_sec * 1000000000ull + t.tv_nsec;
}

/* ---- context ---- */
static int fd = -1;
static bool csf, control, full, gpu_dead, can_load;
static unsigned arch, va_bits, atom_stride;
static bool atom_seq;
static uint64_t *ring, ins;
static uint8_t *uio, *jm;
static uint32_t *res;
static uint64_t shader_va;
#define RING (64 * 1024ull)

static void *
bo(uint64_t size)
{
   union kb_alloc a = {.in = {size / PG, size / PG, 0, F_CPU_RD | F_CPU_WR | F_GPU_RD | F_GPU_WR | F_COH_LOCAL | F_SAME_VA}};
   if (ioctl(fd, KB(5, union kb_alloc), &a))
      return NULL;
   void *p = mmap(NULL, size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, a.out.gpu_va);
   return p == MAP_FAILED ? NULL : p;
}

static uint64_t
prop(const uint8_t *b, size_t len, uint32_t key)
{
   for (size_t o = 0; o + 4 <= len;) {
      uint32_t h;
      memcpy(&h, b + o, 4);
      unsigned n = 1u << (h & 3);
      if (o + 4 + n > len)
         break;
      if (h >> 2 == key) {
         uint64_t v = 0;
         memcpy(&v, b + o + 4, n);
         return v;
      }
      o += 4 + n;
   }
   return 0;
}

static uint32_t
event(int ms)
{
   struct pollfd p = {fd, POLLIN, 0};
   struct kb_event e = {0};
   if (poll(&p, 1, ms) <= 0 || read(fd, &e, sizeof(e)) != sizeof(e))
      return 0;
   return e.code;
}

static int
submit(uint64_t jc, uint32_t req, unsigned stride, bool seq)
{
   static uint8_t nr;
   if (++nr == 0)
      nr = 1;
   struct { uint64_t seq_nr; struct kb_atom a; } w = {.a = {.jc = jc, .nr = nr, .req = req}};
   struct kb_submit s = {seq ? (uintptr_t)&w : (uintptr_t)&w.a, 1, stride};
   __asm__ volatile("dsb sy");
   return ioctl(fd, KBW(2, struct kb_submit), &s);
}

/* As the driver: stride 72 is accepted by MediaTek kbase only (which then takes 64); then 56, 64 with seq_nr, 48. */
static bool
probe_stride(void)
{
   static const struct { unsigned stride; bool seq; unsigned use; } t[] = {{72, true, 64}, {56, false, 56}, {64, true, 64}, {48, false, 48}};
   for (unsigned i = 0; i < 4; i++) {
      if (submit(0, 0, t[i].stride, t[i].seq) == 0) {
         event(1000);
         atom_stride = t[i].use;
         atom_seq = i == 2;
         return true;
      }
   }
   return false;
}

static uint64_t zone_jit; /* what our context reserved */
static int
jit_init(int f, uint64_t bytes)
{
   struct kb_jit j = {bytes / PG, 255, 0, 0, {0}, bytes / PG};
   struct kb_jit_11_5 j5 = {bytes / PG, 255, 0, 0, {0}};
   struct kb_jit_10_2 j2 = {bytes / PG};
   if (!ioctl(f, KBW(14, struct kb_jit), &j))
      return 0;
   const int e = errno;
   return !ioctl(f, KBW(14, struct kb_jit_11_5), &j5) || !ioctl(f, KBW(14, struct kb_jit_10_2), &j2) ? 0 : e;
}

/* Lower the end of the SAME_VA zone so that kbase never searches where mmap(NULL) goes. Must precede any allocation. */
static void
zone_init(void)
{
   void *p = mmap(NULL, TILE, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
   uint64_t gen = (uintptr_t)p;
   munmap(p, TILE);
   if (!csf && arch >= 9) {
      struct kb_u64 x = {0x100000}; /* EXEC_VA, as the driver; must precede JIT_INIT */
      if (ioctl(fd, KBW(38, struct kb_u64), &x))
         I("MEM_EXEC_INIT: %s", strerror(errno));
   }
   if (control) {
      I("zone: control run, no MEM_JIT_INIT");
      return;
   }
   uint64_t end = 1ull << (64 - __builtin_clzll(gen)), want = 160 * GIB;
   if (csf && end > 1ull << 47)
      end = 1ull << 47;
   if (va_bits && (1ull << va_bits) <= gen) /* v7: 35 bits, already below mmap(NULL); step below a vendor context only */
      want = (1ull << va_bits) / 8;
   else if (end > gen - 64 * GIB && end - (gen - 64 * GIB) > want)
      want = end - (gen - 64 * GIB);
   const int e = jit_init(fd, want);
   if (!e)
      zone_jit = want;
   I("zone: mmap(NULL) at 0x%llx, MEM_JIT_INIT %llu GiB: %s", (ull)gen, (ull)(want / GIB), e ? strerror(e) : "ok");
}

static const char *
setup(void)
{
   static char why[128];
#define NO(...) return snprintf(why, sizeof(why), __VA_ARGS__), why
   fd = open("/dev/mali0", O_RDWR | O_CLOEXEC);
   if (fd < 0)
      NO("open /dev/mali0: %s", strerror(errno));
   struct kb_ver v = {0};
   if (!ioctl(fd, KB(52, struct kb_ver), &v))
      csf = true;
   else if (v = (struct kb_ver){0}, ioctl(fd, KB(0, struct kb_ver), &v))
      NO("VERSION_CHECK: %s", strerror(errno));
   uint32_t flags = 0;
   if (ioctl(fd, KBW(1, uint32_t), &flags))
      NO("SET_FLAGS: %s", strerror(errno));
   if (mmap(NULL, PG, PROT_NONE, MAP_SHARED, fd, 3ull << 12) == MAP_FAILED)
      NO("tracking page: %s", strerror(errno));
   struct kb_props gp = {0};
   int n = ioctl(fd, KBW(3, struct kb_props), &gp);
   uint8_t *b = n > 0 ? calloc(1, n) : NULL;
   uint32_t id = 0;
   if (b) {
      gp.buffer = (uintptr_t)b;
      gp.size = n;
      if (ioctl(fd, KBW(3, struct kb_props), &gp) > 0) {
         id = prop(b, n, 55);
         if (!id)
            id = (uint32_t)prop(b, n, 1) << 16;
         va_bits = prop(b, n, 32) & 0xff;
      }
      free(b);
   }
   if (!id)
      NO("no GPU id from gpuprops");
   arch = id >> 28;
   can_load = csf || arch == 9;
   I("setup %s uAPI %u.%u gpu_id=0x%08x arch=v%u va_bits=%u page=%ld", csf ? "CSF" : "JM", v.major, v.minor, id, arch, va_bits, sysconf(_SC_PAGESIZE));
   if (sysconf(_SC_PAGESIZE) != (long)PG)
      NO("only 4 KiB pages are handled");
   if (!csf && !probe_stride())
      NO("JM atom layout not recognised");
   zone_init();
   if (!(res = bo(PG)))
      NO("MEM_ALLOC: %s", strerror(errno));
   if (csf) {
      if (!(ring = bo(RING)))
         NO("ring: %s", strerror(errno));
      union kb_group g, in = {.in = {~0ull, ~0ull, ~0ull, 1, 1, 1, 64, 64}};
      int r = -1;
      if (g = in, (r = ioctl(fd, KB(58, struct kb_g112), &g)) && (g = in, r = ioctl(fd, KB(58, struct kb_g40), &g)))
         g = in, r = ioctl(fd, KB(42, struct kb_g32), &g);
      if (r)
         NO("CS_QUEUE_GROUP_CREATE: %s", strerror(errno));
      struct kb_qreg q = {(uintptr_t)ring, RING, 0};
      union kb_bind bd = {.in = {(uintptr_t)ring, g.out.handle, 0}};
      if (ioctl(fd, KBW(36, struct kb_qreg), &q) || ioctl(fd, KB(39, union kb_bind), &bd))
         NO("CS queue: %s", strerror(errno));
      uio = mmap(NULL, 3 * PG, PROT_READ | PROT_WRITE, MAP_SHARED, fd, bd.out.handle);
      if (uio == MAP_FAILED)
         NO("CS user io: %s", strerror(errno));
   } else {
      if (!(jm = bo(64 * 1024)))
         NO("job BO: %s", strerror(errno));
      if (arch == 9) {
         union kb_alloc a = {.in = {1, 1, 0, F_CPU_RD | F_CPU_WR | F_GPU_RD | F_GPU_EX | F_COH_LOCAL}};
         uint8_t *c = ioctl(fd, KB(5, union kb_alloc), &a) ? MAP_FAILED : mmap(NULL, PG, PROT_READ | PROT_WRITE, MAP_SHARED, fd, a.out.gpu_va);
         if (c == MAP_FAILED)
            NO("shader BO: %s", strerror(errno));
         /* Valhall v9: LOAD.i32.unsigned.slot0.wait0 @r2, u0 ; STORE.i32.slot0.wait0 @r2, u1 ; NOP.end */
         static const uint8_t bin[24] = {0x80, 0, 0, 0x18, 0x82, 0x82, 0x60, 0x08, 0x82, 0, 0, 0x18, 0x02, 0x42, 0x61, 0x08, 0, 0, 0, 0, 0, 0xc0, 0, 0x78};
         memcpy(c, bin, sizeof(bin));
         shader_va = a.out.gpu_va;
      }
   }
   return NULL;
#undef NO
}

/* ---- GPU work ---- */
#define OP(o, d, rest) (((uint64_t)(o) << 56) | ((uint64_t)(d) << 48) | (rest))
static void emit(uint64_t v) { ring[(ins % RING) / 8] = v; ins += 8; }
static void cs_load(uint64_t va) { emit(OP(1, 0, va)); emit(OP(20, 4, 1 << 16)); emit(OP(3, 0, 1 << 16)); }  /* r4 = [va] */
static void cs_store(uint64_t va) { emit(OP(1, 0, va)); emit(OP(21, 4, 1 << 16)); emit(OP(3, 0, 1 << 16)); } /* [va] = r4 */

static void
cs_kick(void)
{
   emit(OP(2, 8, 0));                                    /* MOVE32 r8 = flush id 0 */
   emit(OP(36, 1, (8ull << 40) | (1 << 16) | 0x233));    /* FLUSH_CACHE2 clean+invalidate, signal slot 1 */
   emit(OP(3, 0, 2 << 16));                              /* WAIT slot 1 */
   while (ins & 63)
      emit(0);
   __asm__ volatile("dsb sy");
   *(volatile uint64_t *)(uio + PG) = ins;
   __asm__ volatile("dsb sy");
   struct kb_u64 k = {(uintptr_t)ring};
   if (ioctl(fd, KBW(37, struct kb_u64), &k))
      gpu_dead = true;
}

static bool cs_idle(void) { return *(volatile uint64_t *)(uio + 2 * PG) == ins; }

static bool
cs_wait(void)
{
   const uint64_t t0 = now();
   while (!gpu_dead && !cs_idle()) {
      struct pollfd p = {fd, POLLIN, 0};
      struct kb_note n;
      if (now() - t0 > 2000000 && poll(&p, 1, 1) > 0 && read(fd, &n, sizeof(n)) > 0 && n.type == 1)
         gpu_dead = true; /* queue group error */
      if (now() - t0 > 2000000000ull)
         gpu_dead = true;
   }
   return !gpu_dead;
}

static uint32_t *
jm_job(unsigned i, unsigned type, bool last)
{
   uint32_t *j = (uint32_t *)(jm + 1024 + i * 128);
   memset(j, 0, 128);
   j[4] = (arch < 9 ? 1 : 0) | (type << 1) | ((i + 1) << 16);
   *(uint64_t *)&j[6] = last ? 0 : (uintptr_t)(j + 32);
   return j;
}

static void
jm_store(unsigned i, bool last, uint64_t va, uint32_t v)
{
   uint32_t *j = jm_job(i, 2, last); /* write value, immediate 32 */
   *(uint64_t *)&j[8] = va;
   j[10] = 6;
   j[12] = v;
}

static void
jm_copy(unsigned i, bool last, uint64_t from, uint64_t to) /* v9: one thread loads a word and stores it */
{
   uint32_t *spd = (uint32_t *)jm, *tls = (uint32_t *)(jm + 64);
   uint64_t *fau = (uint64_t *)(jm + 128);
   memset(jm, 0, 256);
   spd[0] = 8 | 1 << 4;
   *(uint64_t *)&spd[2] = shader_va;
   tls[1] = 0x1f; /* no workgroup memory */
   fau[0] = from;
   fau[1] = to;
   uint32_t *j = jm_job(i, 4, last);
   j[9] = j[10] = j[11] = j[12] = 1;
   j[17] = 2;
   *(uint64_t *)&j[26] = (uintptr_t)spd;
   *(uint64_t *)&j[28] = (uintptr_t)tls;
   *(uint64_t *)&j[30] = (uintptr_t)fau;
}

static bool
jm_submit(bool compute)
{
   if (!gpu_dead && submit((uintptr_t)jm + 1024, compute ? 1u << 1 : 1u << 4, atom_stride, atom_seq))
      gpu_dead = true;
   return !gpu_dead;
}
static bool
jm_wait(void)
{
   if (!gpu_dead && event(3000) != 1)
      gpu_dead = true;
   return !gpu_dead;
}

static bool
gpu_store(uint64_t va, uint32_t v)
{
   if (gpu_dead)
      return false;
   if (csf) {
      emit(OP(2, 4, v));
      cs_store(va);
      cs_kick();
      return cs_wait();
   }
   jm_store(0, true, va, v);
   return jm_submit(false) && jm_wait();
}

static bool
gpu_load(uint64_t va, uint32_t *v)
{
   if (gpu_dead)
      return false;
   res[0] = 0xdeadbeef;
   bool ok;
   if (csf) {
      cs_load(va);
      cs_store((uintptr_t)res);
      cs_kick();
      ok = cs_wait();
   } else {
      jm_copy(0, true, va, (uintptr_t)res);
      ok = jm_submit(true) && jm_wait();
   }
   *v = *(volatile uint32_t *)res;
   return ok;
}

/* ---- tiles ---- */
#define SRC_TILES 32
static uint32_t *src[2];   /* two 2 MiB "heaps" */
static uint8_t *arena;
#define ARENA (64 * MIB)
static uint32_t tag(unsigned s, unsigned t) { return 0x1000000u * (s + 1) + t; }

static uint64_t
cookie(unsigned s, unsigned t, unsigned ntiles, uint64_t stride) /* ntiles consecutive (wrapping) tiles of heap s */
{
   struct kb_ai ai[16];
   for (unsigned i = 0; i < ntiles; i++)
      ai[i] = (struct kb_ai){(uintptr_t)src[s], ((t + i) % SRC_TILES) * 16, 16};
   union kb_alias a = {.in = {F_GPU_RD | F_GPU_WR | F_CPU_RD | F_COH_LOCAL, stride / PG, ntiles, (uintptr_t)ai}};
   return ioctl(fd, KB(21, union kb_alias), &a) ? 0 : a.out.gpu_va;
}

static void *map(uint64_t ck, uint64_t len) { return mmap(NULL, len, PROT_READ, MAP_SHARED, fd, ck); }
static bool
reserve(uint64_t va, uint64_t len)
{
   void *p = mmap((void *)va, len, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_NORESERVE | MAP_FIXED_NOREPLACE, -1, 0);
   if (p != MAP_FAILED && p != (void *)va)
      munmap(p, len); /* kernels before 4.17 treat the flag as a hint */
   return p == (void *)va;
}

static unsigned blockers;
static const char *
arena_init(void)
{
   uint64_t ck = cookie(0, 0, 1, ARENA); /* kbase itself says where its search starts */
   void *p = ck ? map(ck, ARENA) : MAP_FAILED;
   if (p == MAP_FAILED)
      return "no space for the arena";
   munmap(p, ARENA);
   if (!reserve((uintptr_t)p, ARENA))
      return "arena range taken";
   arena = p;
   /* close every gap above the arena that kbase would prefer */
   for (blockers = 0; blockers < 20000; blockers++) {
      ck = cookie(0, 0, 1, TILE);
      p = ck ? map(ck, TILE) : MAP_FAILED;
      if (p == MAP_FAILED)
         return "MEM_ALIAS failed";
      munmap(p, TILE);
      if ((uint8_t *)p < arena)
         return NULL;
      reserve((uintptr_t)p, TILE);
   }
   return "too many gaps above the arena";
}

static unsigned lost, unrecovered;
static uint64_t swap_ns, swap_max;
/* The swap. Returns false when the tile could not be put back at va. */
static bool
swap(uint64_t ck, uint64_t va, uint64_t len)
{
   if (!ck)
      return false;
   uint64_t t0 = now();
   munmap((void *)va, len);
   void *p = map(ck, len);
   t0 = now() - t0;
   swap_ns += t0;
   if (t0 > swap_max)
      swap_max = t0;
   return p == (void *)va || (p != MAP_FAILED && (munmap(p, len), false));
}

static bool
rebind(unsigned s, unsigned t, uint64_t va, uint64_t len) /* swap; on theft, wait for the thief to go and retry */
{
   const unsigned nt = len / TILE;
   if (swap(cookie(s, t, nt, TILE), va, len))
      return true;
   lost++;
   for (const uint64_t t0 = now(); now() - t0 < 200000000ull;)
      if (reserve(va, len) && swap(cookie(s, t, nt, TILE), va, len))
         return true;
   unrecovered++;
   return false;
}

/* ---- other threads ---- */
enum { EXACT, NEAR, MIX, KBASE_OTHER, KBASE_SAME };
static const char *const kind_name[] = {"exact size", "size -4K/+4K", "mix", "second kbase context with the vendor driver's zone",
                                        "second kbase context with our zone"};
struct churn { pthread_t th; int kind; uint64_t size; unsigned seed, ops; };
static volatile bool stop;
static uint8_t *volatile churn_low; /* lowest address any churn mmap got */

/* Another kbase user in this process, as the vendor GLES driver (HWUI) is: its zone ends 128 GiB below the top. */
static int
second_context(uint64_t jit)
{
   int f = open("/dev/mali0", O_RDWR | O_CLOEXEC);
   struct kb_ver v = {0};
   uint32_t flags = 0;
   if (f < 0 || ioctl(f, csf ? KB(52, struct kb_ver) : KB(0, struct kb_ver), &v) || ioctl(f, KBW(1, uint32_t), &flags) ||
       mmap(NULL, PG, PROT_NONE, MAP_SHARED, f, 3ull << 12) == MAP_FAILED)
      return -1;
   struct kb_u64 x = {0x100000};
   if (!csf && arch >= 9)
      ioctl(f, KBW(38, struct kb_u64), &x);
   if (jit)
      jit_init(f, jit);
   return f;
}

static void *
churn_kbase(void *a)
{
   struct churn *c = a;
   int f = second_context(c->kind == KBASE_SAME ? zone_jit : va_bits > 39 ? 128 * GIB : 0);
   void *l[4] = {0};
   while (f >= 0 && !stop) {
      union kb_alloc m = {.in = {c->size / PG, 1, 0, F_CPU_RD | F_CPU_WR | F_GPU_RD | F_GPU_WR | F_COH_LOCAL | F_SAME_VA}};
      const unsigned i = c->ops & 3;
      if (l[i])
         munmap(l[i], c->size);
      l[i] = NULL;
      if (ioctl(f, KB(5, union kb_alloc), &m))
         break;
      l[i] = mmap(NULL, c->size, PROT_READ | PROT_WRITE, MAP_SHARED, f, m.out.gpu_va);
      if (l[i] == MAP_FAILED)
         l[i] = NULL;
      else if (!churn_low || (uint8_t *)l[i] < churn_low)
         churn_low = l[i];
      c->ops++;
   }
   for (unsigned i = 0; i < 4; i++)
      if (l[i])
         munmap(l[i], c->size);
   if (f >= 0)
      close(f);
   return NULL;
}

static void *nothing(void *x) { return x; }
static void *
churn_main(void *x)
{
   struct churn *c = x;
   enum { LIVE = 48 };
   struct { void *p; uint64_t n; } l[LIVE] = {{0}};
   unsigned s = c->seed;
   while (!stop) {
      s = s * 1103515245 + 12345;
      const unsigned r = s >> 8, i = r % (c->kind == MIX ? LIVE : 4);
      uint64_t n = c->size;
      if (c->kind == NEAR)
         n += r & 64 ? PG : -PG;
      else if (c->kind == MIX) /* 4 KiB to 4 MiB; a quarter are the tile size, as allocators and Wine do */
         n = r & 0x300 ? (PG << ((r >> 12) % 11)) : c->size;
      if (l[i].p)
         munmap(l[i].p, l[i].n);
      l[i].p = mmap(NULL, n, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
      l[i].n = n;
      if (l[i].p == MAP_FAILED) {
         l[i].p = NULL;
      } else {
         *(volatile char *)l[i].p = 1;
         uint8_t *low = churn_low;
         if (!low || (uint8_t *)l[i].p < low)
            churn_low = l[i].p; /* racy between threads: informational */
      }
      if (c->kind == MIX && c->ops % 128 == 0) {
         pthread_t t;
         if (!pthread_create(&t, NULL, nothing, NULL))
            pthread_join(t, NULL);
      }
      c->ops++;
   }
   for (unsigned i = 0; i < LIVE; i++)
      if (l[i].p)
         munmap(l[i].p, l[i].n);
   return NULL;
}

static void
churn_test(int kind, uint64_t len, unsigned n)
{
   struct churn c[3];
   stop = false;
   churn_low = NULL;
   for (unsigned i = 0; i < 3; i++) {
      c[i] = (struct churn){.kind = kind, .size = len, .seed = 77 * (i + 1)};
      pthread_create(&c[i].th, NULL, kind >= KBASE_OTHER ? churn_kbase : churn_main, &c[i]);
   }
   usleep(20000);
   const uint64_t va = (uintptr_t)arena + 8 * MIB, t0 = now();
   unsigned k, checks = 0, bad = 0;
   lost = unrecovered = 0;
   swap_ns = swap_max = 0;
   for (k = 0; k < n && !unrecovered; k++) {
      const unsigned s = k & 1, t = k % SRC_TILES;
      if (!rebind(s, t, va, len))
         break;
      if (k % 50 == 49 && !gpu_dead) { /* the GPU sees the tile just bound */
         const uint32_t want = 0xc0000000u + k;
         uint32_t v;
         checks++;
         bool ok = gpu_store(va + 256, want) && *(volatile uint32_t *)((char *)src[s] + t * TILE + 256) == want;
         if (ok && can_load)
            ok = gpu_load(va, &v) && v == tag(s, t);
         bad += !ok;
      }
   }
   stop = true;
   unsigned ops = 0;
   for (unsigned i = 0; i < 3; i++) {
      pthread_join(c[i].th, NULL);
      ops += c[i].ops;
   }
   char m[320];
   snprintf(m, sizeof(m), "rebind %llu KiB under 3 threads, %s: %u lost of %u (%u not recovered), GPU checks %u/%u ok, swap %.1f us avg %.0f max, %u churn mmaps, lowest 0x%llx, %.1f s",
            (ull)(len / 1024), kind_name[kind], lost, k, unrecovered, checks - bad, checks, swap_ns / 1e3 / (k ? k : 1), swap_max / 1e3, ops,
            (ull)(uintptr_t)churn_low, (now() - t0) / 1e9);
   if (lost || bad || k < n)
      F("%s", m);
   else
      P("%s", m);
   reserve(va, len);
   munmap((void *)va, len); /* whatever is there; then close the hole again */
   reserve(va, len);
}

/* ---- checks ---- */
static void
check_alias(void)
{
   const uint64_t a = (uintptr_t)arena + MIB, b = a + MIB;
   uint32_t v = 0;
   bool ok = swap(cookie(0, 3, 1, TILE), a, TILE) && swap(cookie(0, 3, 1, TILE), b, TILE);
   if (!ok) {
      F("two regions over one physical tile: placement failed");
      return;
   }
   ok = gpu_store(a + 64, 0xa11a5) && *(volatile uint32_t *)((char *)src[0] + 3 * TILE + 64) == 0xa11a5;
   if (ok && can_load)
      ok = gpu_load(b + 64, &v) && v == 0xa11a5;
   if (ok) /* and back through the other address */
      ok = gpu_store(b + 68, 0x5a5a) && *(volatile uint32_t *)((char *)src[0] + 3 * TILE + 68) == 0x5a5a;
   if (ok)
      P("aliasing: stores through two GPU addresses reach one physical tile%s", can_load ? ", GPU load through the other address matches" : " (GPU loads not tested on this arch)");
   else
      F("aliasing: GPU store/load mismatch (loaded 0x%x, context %s)", v, gpu_dead ? "lost" : "alive");
}

static void
check_neighbours(unsigned n)
{
   const uint64_t m = (uintptr_t)arena + 4 * MIB, l = m - TILE, r = m + TILE;
   if (gpu_dead) {
      S("neighbour test: GPU context lost earlier");
      return;
   }
   if (!swap(cookie(0, 1, 1, TILE), l, TILE) || !swap(cookie(0, 2, 1, TILE), m, TILE) || !swap(cookie(0, 5, 1, TILE), r, TILE)) {
      F("neighbour test: placement failed");
      return;
   }
   volatile uint32_t *left = (uint32_t *)((char *)src[0] + 1 * TILE + 512), *right = (uint32_t *)((char *)src[0] + 5 * TILE + 512);
   unsigned done = 0, inflight = 0, bad = 0, batches = 0;
   lost = unrecovered = 0;
   swap_ns = swap_max = 0;
   while (done < n && !bad && !gpu_dead && !unrecovered) {
      const uint32_t want = 0xe0000000u + batches++;
      *left = want;
      *right = 0;
      if (csf) { /* load left, store right, load right, store left; all adjacent to the tile being swapped */
         for (unsigned i = 0; i < 600; i++) {
            const uint64_t o = 512;
            cs_load(l + o); cs_store(r + o); cs_load(r + o); cs_store(l + o);
         }
         cs_kick();
      } else {
         for (unsigned i = 0; i < 400; i++) {
            if (arch == 9)
               jm_copy(i, i == 399, l + 512, r + 512);
            else
               jm_store(i, i == 399, (i & 1 ? l : r) + 512, want);
         }
         jm_submit(arch == 9);
      }
      for (unsigned g = 0; g < 200 && done < n; g++) {
         struct pollfd p = {fd, POLLIN, 0};
         const bool busy = csf ? !cs_idle() : poll(&p, 1, 0) == 0;
         if (!busy)
            break;
         if (!rebind(done & 1, done % SRC_TILES, m, TILE))
            break;
         done++;
         inflight += csf ? !cs_idle() : poll(&p, 1, 0) == 0; /* still busy after the swap: it ran throughout */
      }
      if (!(csf ? cs_wait() : jm_wait()) || *left != want || *right != want)
         bad++;
      if (batches > 20000)
         break;
   }
   if (!bad && !gpu_dead && done >= n && !lost)
      P("neighbours: %u rebinds between two tiles the GPU was %s, %u fully inside a batch, %u batches, 0 errors, swap %.1f us avg %.0f max", done,
        can_load ? "loading and storing" : "storing to", inflight, batches, swap_ns / 1e3 / done, swap_max / 1e3);
   else
      F("neighbours: %u/%u rebinds, %u lost, %u bad batches, context %s", done, n, lost, bad, gpu_dead ? "lost" : "alive");
}

static unsigned long
mem_available(void)
{
   unsigned long kb = 0;
   char b[128];
   FILE *f = fopen("/proc/meminfo", "r");
   while (f && fgets(b, sizeof(b), f))
      if (sscanf(b, "MemAvailable: %lu", &kb) == 1)
         break;
   if (f)
      fclose(f);
   return kb;
}

static void
check_count(unsigned cap)
{
   void **v = malloc(cap * sizeof(*v));
   const uint64_t m = (uintptr_t)arena + 4 * MIB;
   if (!v || !swap(cookie(0, 2, 1, TILE), m, TILE)) {
      F("region count: setup failed");
      free(v);
      return;
   }
   const unsigned long mem0 = mem_available();
   unsigned n = 0;
   int e = 0;
   uint64_t t0 = now();
   while (n < cap) {
      uint64_t ck = cookie(0, n % SRC_TILES, 1, TILE);
      if (!ck) {
         e = errno;
         break;
      }
      void *p = map(ck, TILE);
      if (p == MAP_FAILED) {
         e = errno;
         struct kb_u64 fr = {ck};
         ioctl(fd, KBW(7, struct kb_u64), &fr);
         break;
      }
      v[n++] = p;
   }
   const double make = (now() - t0) / 1e3 / (n ? n : 1);
   const unsigned long mem1 = mem_available();
   swap_ns = swap_max = 0;
   unsigned ok = 0;
   for (unsigned k = 0; k < 500; k++)
      ok += swap(cookie(k & 1, k % SRC_TILES, 1, TILE), m, TILE);
   uint32_t x = 0;
   bool seen = gpu_store(m + 128, 0x7777) && ((volatile uint32_t *)((char *)src[1] + (499 % SRC_TILES) * TILE + 128))[0] == 0x7777;
   (void)x;
   const double sw = swap_ns / 1e3 / 500, mx = swap_max / 1e3;
   t0 = now();
   for (unsigned i = 0; i < n; i++)
      munmap(v[i], TILE);
   const double drop = (now() - t0) / 1e3 / (n ? n : 1);
   free(v);
   if (ok == 500 && (seen || gpu_dead) && n)
      P("region count: %u live 64 KiB alias regions (%s), create %.1f us each, free %.1f us each, MemAvailable -%ld MiB; swap at that count %.1f us avg %.0f max, 500/500 in place", n,
        e ? strerror(e) : "stopped at the test's cap", make, drop, ((long)mem0 - (long)mem1) / 1024, sw, mx);
   else
      F("region count: %u regions, then %u/500 swaps in place, GPU check %s", n, ok, seen ? "ok" : "failed");
}

int
main(int argc, char **argv)
{
   control = argc > 1 && !strcmp(argv[1], "control");
   full = argc > 1 && !strcmp(argv[1], "full");
   setvbuf(stdout, NULL, _IOLBF, 0);
   struct sigaction sa;
   memset(&sa, 0, sizeof(sa));
   sa.sa_handler = on_signal;
   sa.sa_flags = SA_ONSTACK;
   sigaction(SIGALRM, &sa, NULL);
   sigaction(SIGSEGV, &sa, NULL);
   sigaction(SIGBUS, &sa, NULL);
   alarm(LIMIT_S);

   { /* kbase regions the process already has (vendor GLES through HWUI) */
      char b[512];
      ull lo, hi, first = 0, last = 0;
      unsigned n = 0;
      FILE *f = fopen("/proc/self/maps", "r");
      while (f && fgets(b, sizeof(b), f))
         if (strstr(b, "/dev/mali0") && sscanf(b, "%llx-%llx", &lo, &hi) == 2) {
            first = n++ ? first : lo;
            last = hi;
         }
      if (f)
         fclose(f);
      I("kbase mappings already in this process: %u, 0x%llx-0x%llx", n, first, last);
   }
   const char *why = setup();
   if (why) {
      S("setup: %s", why);
      return finish();
   }
   src[0] = bo(2 * MIB);
   src[1] = bo(2 * MIB);
   if (!src[0] || !src[1]) {
      F("setup: heap BOs: %s", strerror(errno));
      return finish();
   }
   for (unsigned s = 0; s < 2; s++)
      for (unsigned t = 0; t < SRC_TILES; t++)
         src[s][t * TILE / 4] = tag(s, t);

   uint32_t v = 0;
   bool ok = gpu_store((uintptr_t)src[0] + 1024, 0x600d) && *(volatile uint32_t *)((char *)src[0] + 1024) == 0x600d;
   if (ok && can_load)
      ok = gpu_load((uintptr_t)src[0], &v) && v == tag(0, 0);
   if (ok)
      P("GPU access to a plain BO works (%s)", can_load ? "load and store" : "store only on this arch");
   else
      F("GPU access to a plain BO (loaded 0x%x, context %s): GPU checks below cannot be trusted", v, gpu_dead ? "lost" : "alive");

   if ((why = arena_init())) {
      F("arena: %s", why);
      return finish();
   }
   void *g = mmap(NULL, TILE, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
   munmap(g, TILE);
   if ((uint8_t *)g > arena + ARENA && (uint64_t)((uint8_t *)g - arena) > 16 * GIB)
      P("zones: arena at %p, mmap(NULL) at %p, %llu GiB above it; %u gaps closed", (void *)arena, g, (ull)(((uint8_t *)g - arena) / GIB), blockers);
   else if (control)
      I("zones: control, arena at %p, mmap(NULL) at %p", (void *)arena, g);
   else
      F("zones: arena at %p is not well below mmap(NULL) at %p", (void *)arena, g);

   const unsigned n = getenv("PT_QUICK") ? 2000 : 10000;
   if (n != 10000)
      printf("QUICK sparse_alias skipped: 4 of 5 rebinds\n");
   check_alias();
   churn_test(EXACT, TILE, n);
   churn_test(NEAR, TILE, n);
   churn_test(MIX, TILE, n);
   churn_test(KBASE_OTHER, TILE, n);
   if (control)
      churn_test(KBASE_SAME, TILE, n);
   churn_test(EXACT, MIB, full ? 10000 : n / 5);
   churn_test(MIX, MIB, full ? 10000 : n / 5);
   if (!control) {
      check_neighbours(n);
      check_count(full ? 200000 : 8192);
   }
   if (gpu_dead)
      F("GPU context was lost during the test");
   return finish(); /* process exit frees the context */
}
