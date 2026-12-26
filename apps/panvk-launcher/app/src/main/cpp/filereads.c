// SPDX-License-Identifier: MIT
/*
 * filereads: LD_PRELOAD shim for Wine processes. Fallout 4 fills two blocks of 320 and 512 MB with parts of its data
 * files, in reads of 64 KB. As anonymous memory they fill the swap of a phone, and Android ends the game. After a read into such
 * a block, this shim puts a private mapping of the same part of the file there: same bytes, but the kernel can drop them and
 * read them again.
 *
 * A mapping shows later changes of its file, and a page beyond the end of a file that got shorter ends the game. So only
 * files that do not look like something the game or another program writes, see safe_file().
 *
 * Env: PANPLAY_FILE_READS=1 (else inert), PANPLAY_FILE_READS_DIR=folder of the game (without it nothing is mapped),
 * PANPLAY_FILE_READS_COUNT=file of 8 bytes: all processes add there how many bytes of their memory were mapped.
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
#define BLOCK (256ul << 20) /* only the game's own large blocks, never memory of the graphics driver */
#define BLOCK_MAX (516ul << 20)
#define LOW (64ul << 30)    /* FEX reserves 512 MB for each thread too, but at the top */
#define MIN_READ (64ul << 10)
#define NBLOCKS 8
#define MIN_FILE (16l << 20)  /* smaller files help little, and saves and settings are among them */
#define MAX_MAPPED (1ul << 30) /* each read can cost two of the 65530 mappings that a process may have */
#define UNIT 4096ul

/* No lock: FEX can call munmap in a signal handler. */
static struct { atomic_uintptr_t start, end; } blocks[NBLOCKS];

/* Not on the first call: libc maps memory before it knows the environment. */
static int on;
static time_t started;
static struct stat game; /* its folder */
static atomic_ulong own_count, *count = &own_count;
static atomic_ulong mapped_bytes;
static atomic_ulong mapped[LOW / UNIT / 64]; /* a bit for each page that was ever mapped here: a cache is filled again and again */

__attribute__((constructor)) static void init(void)
{
   const char *e = getenv("PANPLAY_FILE_READS"), *dir = getenv("PANPLAY_FILE_READS_DIR"), *c = getenv("PANPLAY_FILE_READS_COUNT");
   if (!e || *e != '1' || !dir || stat(dir, &game))
      return;
   started = time(NULL);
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

/* Memory that is given back or replaced is no longer a block: something else can come to its address. */
static void forget(uintptr_t a, uintptr_t b)
{
   for (int i = 0; i < NBLOCKS; i++) {
      const uintptr_t end = atomic_load(&blocks[i].end);
      if (end && a < end && b > atomic_load(&blocks[i].start)) {
         atomic_store(&blocks[i].end, 0);
         atomic_store(&blocks[i].start, 0);
      }
   }
}

static void remember(uintptr_t a, uintptr_t b)
{
   for (int i = 0; i < NBLOCKS; i++) {
      uintptr_t free = 0;
      if (atomic_compare_exchange_strong(&blocks[i].start, &free, a)) {
         atomic_store(&blocks[i].end, b);
         return;
      }
   }
}

EXPORT void *mmap(void *addr, size_t len, int prot, int flags, int fd, off_t off)
{
   const int anon = MAP_PRIVATE | MAP_ANONYMOUS;
   /* Wine commits and decommits parts of a block with fixed anonymous mappings: it stays a block then. */
   if (on && (flags & MAP_FIXED) && ((flags & anon) != anon || len >= BLOCK))
      forget((uintptr_t)addr, (uintptr_t)addr + len);
   void *p = (void *)syscall(__NR_mmap, addr, len, prot, flags, fd, off);
   if (on && p != MAP_FAILED && (uintptr_t)p < LOW && len >= BLOCK && len <= BLOCK_MAX && (flags & anon) == anon)
      remember((uintptr_t)p, (uintptr_t)p + len);
   return p;
}

EXPORT void *mmap64(void *addr, size_t len, int prot, int flags, int fd, off64_t off)
{
   return mmap(addr, len, prot, flags, fd, off);
}

EXPORT int munmap(void *addr, size_t len)
{
   if (on)
      forget((uintptr_t)addr, (uintptr_t)addr + len);
   return (int)syscall(__NR_munmap, addr, len);
}

/* Code in a mapped page is refused if the folder of the file forbids it (shared storage): then the range becomes normal memory again. */
EXPORT int mprotect(void *addr, size_t len, int prot)
{
   const int r = (int)syscall(__NR_mprotect, addr, len, prot);
   const uintptr_t a = (uintptr_t)addr;
   if (!r || !on || !(prot & PROT_EXEC) || errno != EACCES || a >= LOW || len > BLOCK_MAX)
      return r;
   int ours = 0;
   for (uintptr_t u = a / UNIT; !ours && u < (a + len) / UNIT && u < LOW / UNIT; u++)
      ours = atomic_load(&mapped[u / 64]) >> (u % 64) & 1;
   void *copy = ours ? (void *)syscall(__NR_mmap, NULL, len, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0) : MAP_FAILED;
   if (copy != MAP_FAILED) {
      struct iovec to = {copy, len}, from = {addr, len};
      if (process_vm_readv(getpid(), &to, 1, &from, 1, 0) == (ssize_t)len && !syscall(__NR_mprotect, copy, len, prot) &&
          mremap(copy, len, len, MREMAP_MAYMOVE | MREMAP_FIXED, addr) != MAP_FAILED)
         return 0;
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
 * Opened only to read, large, below the game's folder, and not changed since this process started.
 * shortcut: a file that is changed or cut later, while the game still uses what it read, is not noticed; copy its pages before
 * the write if a game does that.
 */
static int safe_file(int fd, off64_t end)
{
   static _Atomic uint64_t known[64];
   struct stat st;
   if ((fcntl(fd, F_GETFL) & O_ACCMODE) != O_RDONLY || fstat(fd, &st) || !S_ISREG(st.st_mode) || st.st_size < MIN_FILE ||
       end > st.st_size || st.st_ctime >= started)
      return 0;
   const uint64_t id = (uint64_t)st.st_ino << 32 | (uint32_t)st.st_dev;
   const int fits = !((uint64_t)st.st_ino >> 32) && !((uint64_t)st.st_dev >> 32);
   if (fits && atomic_load(&known[st.st_ino % 64]) == id)
      return 1;
   if (!in_game(fd))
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

static void add(uintptr_t a, size_t len)
{
   unsigned long new = 0;
   for (uintptr_t u = a / UNIT; u < (a + len) / UNIT; u++)
      new += !(atomic_fetch_or(&mapped[u / 64], 1ul << (u % 64)) >> (u % 64) & 1);
   if (new) {
      atomic_fetch_add(&mapped_bytes, new * UNIT);
      atomic_fetch_add(count, new * UNIT);
   }
}

/* The bytes are already at [buf]. Only whole pages. */
static void map_read(int fd, void *buf, size_t n, off64_t off)
{
   static atomic_flag said = ATOMIC_FLAG_INIT;
   const uintptr_t page = (uintptr_t)getpagesize(), a = (uintptr_t)buf;
   const size_t len = n & ~(page - 1);
   if ((a | (uintptr_t)off) & (page - 1))
      return;
   for (int i = 0; i < NBLOCKS; i++) {
      const uintptr_t end = atomic_load(&blocks[i].end);
      if (!end || a < atomic_load(&blocks[i].start) || a + len > end)
         continue;
      const int saved = errno;
      if (atomic_load(&mapped_bytes) < MAX_MAPPED && safe_file(fd, off + (off64_t)len) &&
          (void *)syscall(__NR_mmap, buf, len, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_FIXED, fd, off) != MAP_FAILED) {
         add(a, len);
         if (!atomic_flag_test_and_set(&said))
            SAY("data mapped from files, first at %p", buf);
      }
      errno = saved;
      return;
   }
}

/* Not read(): the position of its file can change before a look at it. */
EXPORT ssize_t pread64(int fd, void *buf, size_t count, off64_t off)
{
   const ssize_t n = syscall(__NR_pread64, fd, buf, count, off);
   if (on && n >= (ssize_t)MIN_READ)
      map_read(fd, buf, (size_t)n, off);
   return n;
}

EXPORT ssize_t pread(int fd, void *buf, size_t count, off_t off)
{
   return pread64(fd, buf, count, off);
}
