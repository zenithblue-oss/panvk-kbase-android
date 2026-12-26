// SPDX-License-Identifier: MIT
/*
 * filereads: LD_PRELOAD shim for Wine processes. Fallout 4 keeps a cache of its archives, 512 MB in slots of 128 KB. As
 * anonymous memory it fills the swap of a phone, and Android ends the app. After a read into such a block, this shim puts a
 * private mapping of the same part of the file there: same bytes, but the kernel can drop them and read them again.
 *
 * Env: PANPLAY_FILE_READS=1 (else inert).
 */
#define _GNU_SOURCE
#include <android/log.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdlib.h>
#include <sys/mman.h>
#include <sys/syscall.h>
#include <unistd.h>

#define EXPORT __attribute__((visibility("default")))
#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "PanPlayMem", __VA_ARGS__)
#define BLOCK (512ul << 20) /* only the game's own large blocks, never memory of the graphics driver */
#define MIN_READ (64ul << 10)
#define NBLOCKS 8

static struct { uintptr_t start, end; } blocks[NBLOCKS];
static pthread_rwlock_t lock = PTHREAD_RWLOCK_INITIALIZER;
static atomic_int nblocks;
static atomic_ulong mapped, copied;

static int enabled(void)
{
   static atomic_int state; /* 0: not known, 1: off, 2: on */
   int s = atomic_load(&state);
   if (!s) {
      const char *e = getenv("PANPLAY_FILE_READS");
      atomic_store(&state, s = e && *e == '1' ? 2 : 1);
   }
   return s == 2;
}

/* Memory that is given back or replaced is no longer a block: something else can come to its address. */
static void forget(uintptr_t a, uintptr_t b)
{
   if (!atomic_load(&nblocks))
      return;
   pthread_rwlock_wrlock(&lock);
   for (int i = 0; i < NBLOCKS; i++)
      if (blocks[i].end && a < blocks[i].end && b > blocks[i].start) {
         blocks[i].start = blocks[i].end = 0;
         atomic_fetch_sub(&nblocks, 1);
      }
   pthread_rwlock_unlock(&lock);
}

static void remember(uintptr_t a, uintptr_t b)
{
   pthread_rwlock_wrlock(&lock);
   for (int i = 0; i < NBLOCKS; i++)
      if (!blocks[i].end) {
         blocks[i].start = a, blocks[i].end = b;
         atomic_fetch_add(&nblocks, 1);
         break;
      }
   pthread_rwlock_unlock(&lock);
}

EXPORT void *mmap(void *addr, size_t len, int prot, int flags, int fd, off_t off)
{
   const int anon = MAP_PRIVATE | MAP_ANONYMOUS, on = enabled();
   /* Wine commits parts of a block with fixed anonymous mappings: it stays a block then. */
   if (on && (flags & MAP_FIXED) && ((flags & anon) != anon || len >= BLOCK))
      forget((uintptr_t)addr, (uintptr_t)addr + len);
   void *p = (void *)syscall(__NR_mmap, addr, len, prot, flags, fd, off);
   if (on && p != MAP_FAILED && len >= BLOCK && len <= BLOCK + (4ul << 20) && (flags & anon) == anon) {
      const int saved = errno;
      remember((uintptr_t)p, (uintptr_t)p + len);
      LOG("block of %zu KB at %p", len >> 10, p);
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
   if (enabled())
      forget((uintptr_t)addr, (uintptr_t)addr + len);
   return (int)syscall(__NR_munmap, addr, len);
}

/* The bytes are already at [buf]; only whole pages of the file that the game cannot write to. */
static void map_read(int fd, void *buf, ssize_t n, off64_t off)
{
   if (n < (ssize_t)MIN_READ || !atomic_load(&nblocks))
      return;
   const int saved = errno;
   const uintptr_t page = (uintptr_t)getpagesize(), a = (uintptr_t)buf;
   const size_t len = (size_t)n & ~(page - 1);
   pthread_rwlock_rdlock(&lock);
   for (int i = 0; i < NBLOCKS; i++) {
      if (!blocks[i].end || a < blocks[i].start || a + len > blocks[i].end)
         continue;
      const int fits = !(a & (page - 1)) && off >= 0 && !((uintptr_t)off & (page - 1)) && (fcntl(fd, F_GETFL) & O_ACCMODE) == O_RDONLY;
      const int ok = fits && (void *)syscall(__NR_mmap, buf, len, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_FIXED, fd, off) != MAP_FAILED;
      const unsigned long m = atomic_fetch_add(ok ? &mapped : &copied, 1) + 1;
      if (m == 1 || m % 1024 == 0)
         LOG("%s %lu: %zd bytes at %p from %lld", ok ? "mapped" : "copied", m, n, buf, (long long)off);
      break;
   }
   pthread_rwlock_unlock(&lock);
   errno = saved;
}

EXPORT ssize_t pread64(int fd, void *buf, size_t count, off64_t off)
{
   const ssize_t n = syscall(__NR_pread64, fd, buf, count, off);
   map_read(fd, buf, n, off);
   return n;
}

EXPORT ssize_t pread(int fd, void *buf, size_t count, off_t off)
{
   return pread64(fd, buf, count, off);
}

EXPORT ssize_t read(int fd, void *buf, size_t count)
{
   const ssize_t n = syscall(__NR_read, fd, buf, count);
   if (n >= (ssize_t)MIN_READ && atomic_load(&nblocks)) {
      const int saved = errno;
      const off64_t end = lseek64(fd, 0, SEEK_CUR); /* -1 for a pipe or socket */
      errno = saved;
      if (end >= n)
         map_read(fd, buf, n, end - n);
   }
   return n;
}
