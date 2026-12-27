// SPDX-License-Identifier: MIT
/*
 * filereads: LD_PRELOAD shim for Wine processes. Large games keep parts of their data files in memory: Fallout 4 fills two blocks of
 * 320 and 512 MB, in reads of 64 KB. As anonymous memory they fill the swap of a phone, and Android ends the game. After such a
 * read, this shim puts a private mapping of the same part of the file there: same bytes, but the kernel can drop them and read
 * them again.
 *
 * Only memory that Wine gave to the game, and only where memory and file have the same place in a page: a file that is read to a
 * normal heap address stays a copy. Data that the game unpacks is no copy of a file, so it stays in the swap.
 *
 * A mapping shows later changes of its file, and a page beyond the end of a file that got shorter ends the game. So only
 * files that do not look like something the game or another program writes, see safe_file().
 *
 * Env: PANPLAY_FILE_READS=1 (else inert), PANPLAY_FILE_READS_DIR=folder of the game (without it nothing is mapped),
 * PANPLAY_FILE_READS_LAST="start end" of the game's last run in seconds: what was written then is written by the game,
 * PANPLAY_FILE_READS_COUNT=file of 8 bytes: each process adds there the most bytes that it had mapped at one time.
 * Test on a PC: filereads_test.c.
 */
#define _GNU_SOURCE
#ifdef __ANDROID__
#include <android/log.h>
#define SAY(...) __android_log_print(ANDROID_LOG_INFO, "PanPlayMem", __VA_ARGS__)
#else
#define SAY(...) (fprintf(stderr, __VA_ARGS__), fputc('\n', stderr))
#endif
#include <errno.h>
#include <fcntl.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/uio.h>
#include <time.h>
#include <unistd.h>

#define EXPORT __attribute__((visibility("default")))
#define LOW (64ul << 30)    /* Wine puts the game's memory here; the graphics driver and FEX have theirs at the top */
#define GRAIN (64ul << 10)  /* Windows gives out memory in steps of 64 KB */
#define BLOCK (1ul << 20)   /* smaller ones are not worth a mapping each */
#define BIG (256ul << 20)   /* a cache of the game for sure */
#define BIG_MAX (516ul << 20)
#define MIN_READ (64ul << 10)
#define MIN_FILE (16l << 20)  /* smaller files help little, and saves and settings are among them */
#define MAX_EDGES 32768     /* a process may have 65530 mappings, and Wine and the game need some thousands */
#define MAX_EDGES_SMALL 12288 /* the rest is for big blocks: 832 MB in pieces of 64 KB need 13312 */
#define UNIT 4096ul

/* Bitmaps and no lock: FEX can call munmap in a signal handler. */
static atomic_ulong owned[LOW / GRAIN / 64]; /* private memory without a file, made by Wine for the game */
static atomic_ulong big[LOW / GRAIN / 64];   /* of these: in a big block */
static atomic_ulong mapped[LOW / UNIT / 64]; /* pages mapped here */
static atomic_ulong writable[LOW / UNIT / 64]; /* of these: the game can write to them, their protection was not changed since */
static atomic_ulong edges[LOW / UNIT / 64];  /* where a mapping of ours begins or ends: there are never more mappings than that */
static atomic_long nedges, nmapped, most;

/* Not on the first call: libc maps memory before it knows the environment. */
static int on;
static time_t started;
static struct stat game; /* its folder */
static atomic_ulong own_count, *count = &own_count;
static time_t last_start, last_end; /* of the run before this one */

__attribute__((constructor)) static void init(void)
{
   const char *e = getenv("PANPLAY_FILE_READS"), *dir = getenv("PANPLAY_FILE_READS_DIR"), *c = getenv("PANPLAY_FILE_READS_COUNT");
   if (!e || *e != '1' || !dir || stat(dir, &game))
      return;
   started = time(NULL);
   const char *l = getenv("PANPLAY_FILE_READS_LAST");
   char *end;
   if (l) {
      last_start = strtoll(l, &end, 10);
      last_end = strtoll(end, NULL, 10);
   }
   /* Shared memory: what was counted stays when the game is killed. */
   const int fd = c ? open(c, O_RDWR | O_CLOEXEC) : -1;
   if (fd >= 0) {
      struct stat st;
      void *p = fstat(fd, &st) || st.st_size < 8 ? MAP_FAILED : (void *)syscall(__NR_mmap, NULL, 8, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
      if (p != MAP_FAILED)
         count = p;
      close(fd);
   }
   on = 1;
}

/* Sets or clears the bits from i to before j, and says how many of them changed. */
static long flip(atomic_ulong *map, uintptr_t i, uintptr_t j, int set)
{
   long n = 0;
   for (uintptr_t next; i < j; i = next) {
      next = (i | 63) + 1 < j ? (i | 63) + 1 : j;
      const unsigned long m = ~0ul >> (64 - (next - i)) << (i % 64);
      const unsigned long old = atomic_load(&map[i / 64]);
      if ((set ? ~old : old) & m) /* else not written: most of these bitmaps never needs memory */
         n += __builtin_popcountl((set ? ~atomic_fetch_or(&map[i / 64], m) : atomic_fetch_and(&map[i / 64], ~m)) & m);
   }
   return n;
}

static int bit(atomic_ulong *map, uintptr_t i)
{
   return atomic_load(&map[i / 64]) >> (i % 64) & 1;
}

/* Before a range is given back or replaced: our mappings there end. */
static void unmapped(uintptr_t a, size_t len)
{
   if (a >= LOW || !atomic_load(&nedges))
      return;
   const uintptr_t i = a / UNIT, j = (len < LOW - a ? a + len + UNIT - 1 : LOW) / UNIT;
   const long pages = flip(mapped, i, j, 0);
   flip(writable, i, j, 0);
   long n = -flip(edges, i, j, 0);
   if (pages) { /* what is left of a mapping that was cut */
      n += i && bit(mapped, i - 1) ? flip(edges, i, i + 1, 1) : 0;
      n += j < LOW / UNIT && bit(mapped, j) ? flip(edges, j, j + 1, 1) : 0;
      atomic_fetch_sub(&nmapped, pages);
   }
   atomic_fetch_add(&nedges, n);
}

/* Something else than the game's memory is there now, or nothing. */
static void disown(uintptr_t a, size_t len)
{
   if (a >= LOW || !len)
      return;
   const uintptr_t j = ((len < LOW - a ? a + len : LOW) + GRAIN - 1) / GRAIN;
   flip(owned, a / GRAIN, j, 0);
   flip(big, a / GRAIN, j, 0);
}

static void own(uintptr_t a, size_t len)
{
   const uintptr_t i = (a + GRAIN - 1) / GRAIN, j = (len < LOW - a ? a + len : LOW) / GRAIN;
   flip(big, i, j, len >= BIG && len <= BIG_MAX);
   flip(owned, i, j, 1);
}

EXPORT void *mmap(void *addr, size_t len, int prot, int flags, int fd, off_t off)
{
   const int plain = (flags & MAP_TYPE) == MAP_PRIVATE && (flags & MAP_ANONYMOUS);
   if (on && (flags & MAP_FIXED)) {
      unmapped((uintptr_t)addr, len);
      if (!plain) /* Wine commits and decommits parts of a block with fixed anonymous mappings: it stays the game's then */
         disown((uintptr_t)addr, len);
   }
   void *p = (void *)syscall(__NR_mmap, addr, len, prot, flags, fd, off);
   if (on && p != MAP_FAILED && (uintptr_t)p < LOW) {
      const int saved = errno;
      if (!(flags & MAP_FIXED)) {
         unmapped((uintptr_t)p, len);
         disown((uintptr_t)p, len);
      }
      if (plain && len >= BLOCK)
         own((uintptr_t)p, len);
      errno = saved;
   }
   return p;
}

EXPORT void *mmap64(void *addr, size_t len, int prot, int flags, int fd, off64_t off)
{
   return mmap(addr, len, prot, flags, fd, off);
}

EXPORT int munmap(void *addr, size_t len)
{
   if (on) {
      unmapped((uintptr_t)addr, len);
      disown((uintptr_t)addr, len);
   }
   return (int)syscall(__NR_munmap, addr, len);
}

/* Code in a mapped page is refused if the folder of the file forbids it (shared storage): then the range becomes normal memory again. */
EXPORT int mprotect(void *addr, size_t len, int prot)
{
   const uintptr_t a = (uintptr_t)addr;
   if (on && a < LOW && atomic_load(&nedges))
      flip(writable, a / UNIT, ((len < LOW - a ? a + len : LOW) + UNIT - 1) / UNIT, 0);
   const int r = (int)syscall(__NR_mprotect, addr, len, prot);
   if (!r || !on || !(prot & PROT_EXEC) || errno != EACCES || a >= LOW || len > BIG_MAX)
      return r;
   int ours = 0;
   for (uintptr_t u = a / UNIT; !ours && u < (a + len) / UNIT && u < LOW / UNIT; u++)
      ours = bit(mapped, u);
   void *copy = ours ? (void *)syscall(__NR_mmap, NULL, len, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0) : MAP_FAILED;
   if (copy != MAP_FAILED) {
      struct iovec to = {copy, len}, from = {addr, len};
      if (process_vm_readv(getpid(), &to, 1, &from, 1, 0) == (ssize_t)len && !syscall(__NR_mprotect, copy, len, prot) &&
          mremap(copy, len, len, MREMAP_MAYMOVE | MREMAP_FIXED, addr) != MAP_FAILED) {
         unmapped(a, len);
         return 0;
      }
      syscall(__NR_munmap, copy, len);
   }
   errno = EACCES;
   return r;
}

/* In the folder of the game, and not in the user's folders of the container. By inode: one folder can have several paths. */
static int in_game(int fd)
{
   char link[32], path[4096];
   snprintf(link, sizeof(link), "/proc/self/fd/%d", fd);
   const ssize_t n = readlink(link, path, sizeof(path) - 1);
   if (n <= 0)
      return 0;
   path[n] = 0;
   if (strstr(path, "/drive_c/users/"))
      return 0;
   for (char *slash; (slash = strrchr(path, '/')) && slash != path;) {
      struct stat st;
      *slash = 0;
      if (!stat(path, &st) && st.st_dev == game.st_dev && st.st_ino == game.st_ino)
         return 1;
   }
   return 0;
}

/*
 * Opened only to read, large, below the game's folder, no program, and not changed since this process started or while the game
 * ran the last time.
 * shortcut: a file that is changed or cut later, while the game still uses what it read, is not noticed; copy its pages before
 * the write if a game does that.
 */
static int safe_file(int fd, off64_t end)
{
   static _Atomic uint64_t known[64];
   struct stat st;
   if ((fcntl(fd, F_GETFL) & O_ACCMODE) != O_RDONLY || fstat(fd, &st) || !S_ISREG(st.st_mode) || st.st_size < MIN_FILE ||
       end > st.st_size || st.st_ctime >= started || (last_end && st.st_mtime >= last_start && st.st_mtime <= last_end))
      return 0;
   const uint64_t id = (uint64_t)st.st_ino << 32 | (uint32_t)st.st_dev;
   const int fits = !((uint64_t)st.st_ino >> 32) && !((uint64_t)st.st_dev >> 32);
   if (fits && atomic_load(&known[st.st_ino % 64]) == id)
      return 1;
   char mz[2]; /* Wine reads the parts of a program that it cannot map; it changes and protects them */
   if (!in_game(fd) || syscall(__NR_pread64, fd, mz, 2, 0) != 2 || !memcmp(mz, "MZ", 2))
      return 0;
   /* A mapping that fails over the game's memory can leave a hole there: try it elsewhere first. */
   void *p = (void *)syscall(__NR_mmap, NULL, UNIT, PROT_READ | PROT_WRITE, MAP_PRIVATE, fd, 0);
   if (p == MAP_FAILED)
      return 0;
   syscall(__NR_munmap, p, UNIT);
   if (fits)
      atomic_store(&known[st.st_ino % 64], id);
   return 1;
}

/* A buffer that is filled again and again within seconds is no cache: it never gets to the swap, and each new mapping costs. */
static int passing(uintptr_t a)
{
   static atomic_uint filled[LOW / GRAIN]; /* second of the last read to here, and how many followed one another quickly */
   struct timespec t;
   clock_gettime(CLOCK_MONOTONIC, &t);
   const unsigned now = (unsigned)t.tv_sec + 1, old = atomic_load(&filled[a / GRAIN]);
   const unsigned quick = old && now - (old >> 2) < 10 ? (old & 3) + ((old & 3) < 3) : 0;
   atomic_store(&filled[a / GRAIN], now << 2 | quick);
   return quick == 3;
}

static void add(uintptr_t a, uintptr_t e)
{
   atomic_fetch_add(&nedges, flip(edges, a / UNIT, a / UNIT + 1, 1) + flip(edges, e / UNIT, e / UNIT + 1, 1) - flip(edges, a / UNIT + 1, e / UNIT, 0));
   flip(writable, a / UNIT, e / UNIT, 1);
   const long new = flip(mapped, a / UNIT, e / UNIT, 1), now = atomic_fetch_add(&nmapped, new) + new;
   long old = atomic_load(&most);
   while (now > old && !atomic_compare_exchange_weak(&most, &old, now)) {}
   if (now > old)
      atomic_fetch_add(count, (unsigned long)(now - old) * UNIT);
}

/* Whether the file has at [off] what is in the memory. */
static int same(int fd, uintptr_t a, size_t len, off64_t off)
{
   void *p = (void *)syscall(__NR_mmap, NULL, len, PROT_READ, MAP_PRIVATE | MAP_POPULATE, fd, off);
   if (p == MAP_FAILED)
      return 0;
   const int r = !memcmp(p, (void *)a, len);
   syscall(__NR_munmap, p, len);
   return r;
}

/* The kernel can take the old memory away before a mapping fails. Then the data is read again. */
static void repair(int fd, uintptr_t a, size_t len, off64_t off)
{
   if (!msync((void *)a, len, MS_ASYNC) || errno != ENOMEM ||
       (void *)syscall(__NR_mmap, a, len, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_FIXED, -1, 0) == MAP_FAILED)
      return;
   for (ssize_t n; len && ((n = syscall(__NR_pread64, fd, a, len, off)) > 0 || (n < 0 && errno == EINTR));)
      if (n > 0)
         a += (size_t)n, len -= (size_t)n, off += n;
}

/* The bytes are already at [buf]. Only whole pages. [off] -1: they come from the position of the file, see read(). */
static void map_read(int fd, void *buf, size_t n, off64_t off)
{
   static atomic_flag said = ATOMIC_FLAG_INIT;
   const uintptr_t page = (uintptr_t)getpagesize(), a = ((uintptr_t)buf + page - 1) & ~(page - 1);
   if ((uintptr_t)buf >= LOW || a >= LOW || !bit(owned, a / GRAIN))
      return;
   const int saved = errno, by_position = off < 0;
   if (by_position)
      off = lseek64(fd, 0, SEEK_CUR) - (off64_t)n;
   uintptr_t e = ((uintptr_t)buf + n) & ~(page - 1);
   for (uintptr_t g = a / GRAIN + 1; g * GRAIN < e; g++)
      if (g >= LOW / GRAIN || !bit(owned, g))
         e = g * GRAIN;
   const int in_big = bit(big, a / GRAIN);
   off += (off64_t)(a - (uintptr_t)buf);
   if (off >= 0 && !((uintptr_t)off & (page - 1)) && e < LOW && e >= a + MIN_READ / 2 &&
       atomic_load(&nedges) < (in_big ? MAX_EDGES : MAX_EDGES_SMALL) && (in_big || !passing(a)) &&
       safe_file(fd, off + (off64_t)(e - a)) && (!by_position || same(fd, a, e - a, off))) {
      if ((void *)syscall(__NR_mmap, a, e - a, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_FIXED, fd, off) != MAP_FAILED) {
         add(a, e);
         if (!atomic_flag_test_and_set(&said))
            SAY("data mapped from files, first at %p", (void *)a);
      } else
         repair(fd, a, e - a, off);
   }
   errno = saved;
}

/*
 * A cache is filled again, and its old data is mapped. To write there, the kernel would first load the old data from the
 * file, if it has dropped it, and copy it. Empty memory first avoids both. Only if the read fills all of these pages.
 */
static void refill(int fd, void *buf, size_t n, off64_t off)
{
   const uintptr_t a = (uintptr_t)buf, e = a + n;
   if (a >= LOW || e >= LOW || off < 0 || !bit(writable, a / UNIT) || (a | e) & ((uintptr_t)getpagesize() - 1))
      return;
   for (uintptr_t u = a / UNIT; u < e / UNIT; u++)
      if (!bit(writable, u))
         return;
   const int saved = errno;
   if (safe_file(fd, off + (off64_t)n)) {
      unmapped(a, n);
      syscall(__NR_mmap, buf, n, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_FIXED, -1, 0);
   }
   errno = saved;
}

EXPORT ssize_t pread64(int fd, void *buf, size_t count, off64_t off)
{
   if (on && count >= MIN_READ)
      refill(fd, buf, count, off);
   const ssize_t n = syscall(__NR_pread64, fd, buf, count, off);
   if (on && n >= (ssize_t)MIN_READ)
      map_read(fd, buf, (size_t)n, off);
   return n;
}

EXPORT ssize_t pread(int fd, void *buf, size_t count, off_t off)
{
   return pread64(fd, buf, count, off);
}

/* Another thread or process can move the position of the file before a look at it: so the bytes are compared. */
EXPORT ssize_t read(int fd, void *buf, size_t count)
{
   const ssize_t n = syscall(__NR_read, fd, buf, count);
   if (on && n >= (ssize_t)MIN_READ)
      map_read(fd, buf, (size_t)n, -1);
   return n;
}
