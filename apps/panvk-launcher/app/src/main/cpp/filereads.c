// SPDX-License-Identifier: MIT
/*
 * filereads: LD_PRELOAD shim for Wine processes. Fallout 4 fills two blocks of 320 and 512 MB with parts of its data
 * files, in reads of 64 KB. As anonymous memory they fill the swap of a phone, and Android ends the game. After a read into such
 * a block, this shim puts a private mapping of the same part of the file there: same bytes, but the kernel can drop them and
 * read them again.
 *
 * Env: PANPLAY_FILE_READS=1 (else inert).
 */
#define _GNU_SOURCE
#include <android/log.h>
#include <errno.h>
#include <fcntl.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdlib.h>
#include <sys/mman.h>
#include <sys/syscall.h>
#include <unistd.h>

#define EXPORT __attribute__((visibility("default")))
#define BLOCK (256ul << 20) /* only the game's own large blocks, never memory of the graphics driver */
#define BLOCK_MAX (516ul << 20)
#define LOW (64ul << 30)    /* FEX reserves 512 MB for each thread too, but at the top */
#define MIN_READ (64ul << 10)
#define NBLOCKS 8

/* No lock: FEX can call munmap in a signal handler. */
static struct { atomic_uintptr_t start, end; } blocks[NBLOCKS];

/* Not on the first call: libc maps memory before it knows the environment. */
static int on;
__attribute__((constructor)) static void init(void)
{
   const char *e = getenv("PANPLAY_FILE_READS");
   on = e && *e == '1';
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

/* The bytes are already at [buf]. Only whole pages, and only of a file that the game opened to read. */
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
      if ((fcntl(fd, F_GETFL) & O_ACCMODE) == O_RDONLY &&
          (void *)syscall(__NR_mmap, buf, len, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_FIXED, fd, off) != MAP_FAILED &&
          !atomic_flag_test_and_set(&said))
         __android_log_print(ANDROID_LOG_INFO, "PanPlayMem", "data mapped from files, first at %p", buf);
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
