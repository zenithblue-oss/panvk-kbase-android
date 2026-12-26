// SPDX-License-Identifier: MIT
/*
 * Test of filereads.c on a PC, not part of the app. In a folder on a file system that is mounted noexec, like shared storage:
 *   cc -O2 -shared -fPIC -fvisibility=hidden -o filereads.so filereads.c && cc -O2 -o filereads_test filereads_test.c
 *   unshare -rm sh -c 'mount -t tmpfs -o noexec none /mnt && ./filereads_test /mnt ./filereads.so'
 */
#define _GNU_SOURCE
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#define KB 1024ul
#define MB (1024 * KB)
#define CHECK(x) do { if (!(x)) { printf("FAILED line %d: %s\n", __LINE__, #x); return 1; } } while (0)

static char dir[256];
static char *in(const char *name)
{
   static char p[4][512];
   static int i;
   i = (i + 1) % 4;
   snprintf(p[i], sizeof(p[i]), "%s/%s", dir, name);
   return p[i];
}

static uint8_t byte(size_t at) { return (uint8_t)(at * 2654435761u >> 13); }
static int make(const char *name, size_t size)
{
   uint8_t *b = malloc(size);
   for (size_t i = 0; i < size; i++) b[i] = byte(i);
   const int fd = open(in(name), O_CREAT | O_TRUNC | O_WRONLY, 0600);
   const int ok = fd >= 0 && write(fd, b, size) == (ssize_t)size;
   close(fd);
   free(b);
   return ok;
}
static int same(const uint8_t *p, size_t off, size_t n)
{
   for (size_t i = 0; i < n; i++) if (p[i] != byte(off + i)) return 0;
   return 1;
}
/* Whether the page at [p] comes from a file. */
static int from_file(const void *p)
{
   FILE *f = fopen("/proc/self/maps", "r");
   char line[1024];
   unsigned long a, b, ino = 0;
   while (fgets(line, sizeof(line), f))
      if (sscanf(line, "%lx-%lx %*s %*s %*s %lu", &a, &b, &ino) == 3 && a <= (uintptr_t)p && (uintptr_t)p < b) break; else ino = 0;
   fclose(f);
   return ino != 0;
}
static uint64_t count(void)
{
   uint64_t n = 0;
   const int fd = open(in("count"), O_RDONLY);
   if (read(fd, &n, 8) != 8) n = ~0ull;
   close(fd);
   return n;
}
static uint8_t *block(uintptr_t at, size_t len) { return mmap((void *)at, len, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_NORESERVE, -1, 0); }
/* Reads 64 KB of [name] to [p] and says whether they were mapped; -1: wrong bytes. */
static int get(const char *name, int flags, uint8_t *p, size_t off)
{
   const int fd = open(in(name), flags);
   const int ok = pread(fd, p, 64 * KB, (off_t)off) == 64 * KB && same(p, off, 64 * KB);
   close(fd);
   return ok ? from_file(p) : -1;
}

static int test(void)
{
   uint8_t *b = block(0x100000000, 256 * MB);
   CHECK(b == (void *)0x100000000);
   CHECK(get("game/data", O_RDONLY, b, 4 * KB) == 1);
   CHECK(count() == 64 * KB);
   CHECK(get("game/data", O_RDONLY, b, 1 * MB) == 1 && count() == 64 * KB); /* a cache: counted once */
   CHECK(get("game/data", O_RDONLY, b + 64 * KB, 0) == 1 && count() == 128 * KB);

   /* Not: opened to write, outside the game, folders of the user, small, changed since the start, not at whole pages. */
   CHECK(get("game/data", O_RDWR, b + MB, 0) == 0);
   CHECK(get("other/data", O_RDONLY, b + MB, 0) == 0);
   CHECK(get("game/drive_c/users/data", O_RDONLY, b + MB, 0) == 0);
   CHECK(get("game/small", O_RDONLY, b + MB, 0) == 0);
   CHECK(make("game/new", 17 * MB) && get("game/new", O_RDONLY, b + MB, 0) == 0);
   CHECK(get("game/data", O_RDONLY, b + MB, 100) == 0);
   CHECK(get("game/data", O_RDONLY, b + MB + 16, 0) == 0);

   /* End of a file: the last, partial page is copied. */
   int fd = open(in("game/end"), O_RDONLY);
   memset(b + 2 * MB, 7, 128 * KB);
   CHECK(pread(fd, b + 2 * MB, 128 * KB, 16 * MB) == 68 * KB + 100 && same(b + 2 * MB, 16 * MB, 68 * KB + 100));
   CHECK(from_file(b + 2 * MB) && !from_file(b + 2 * MB + 68 * KB) && b[2 * MB + 68 * KB + 100] == 7);
   close(fd);

   /* What the game writes to its memory stays there. */
   memset(b, 1, 64 * KB);
   CHECK(get("game/data", O_RDONLY, b + 3 * MB, 1 * MB) == 1 && b[0] == 1);

   /* The file is replaced or deleted: the bytes stay. */
   CHECK(get("game/gone", O_RDONLY, b + 4 * MB, 0) == 1 && get("game/gone", O_RDONLY, b + 5 * MB, 0) == 1);
   CHECK(!rename(in("game/zero"), in("game/gone")) && same(b + 4 * MB, 0, 64 * KB));
   CHECK(!unlink(in("game/gone")) && same(b + 5 * MB, 0, 64 * KB));

   /* Decommit and commit of a part, as Wine does it: zeros, and still a block. */
   CHECK(mmap(b + 3 * MB, 64 * KB, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_FIXED | MAP_NORESERVE, -1, 0) == b + 3 * MB);
   CHECK(pread(open(in("game/data"), O_RDONLY), b + 3 * MB, 64 * KB, 0) == -1);
   CHECK(!mprotect(b + 3 * MB, 64 * KB, PROT_READ | PROT_WRITE) && b[3 * MB] == 0 && b[3 * MB + 64 * KB - 1] == 0);
   CHECK(get("game/data", O_RDONLY, b + 3 * MB, 0) == 1);

   /* Read-only, and code from a folder that forbids it, together with normal memory after it. */
   CHECK(!mprotect(b + 3 * MB, 64 * KB, PROT_READ) && same(b + 3 * MB, 0, 64 * KB));
   b[3 * MB + 64 * KB] = 9;
   CHECK(!mprotect(b + 3 * MB, 68 * KB, PROT_READ | PROT_EXEC) && same(b + 3 * MB, 0, 64 * KB) && b[3 * MB + 64 * KB] == 9);
   CHECK(!from_file(b + 3 * MB));

   /* Freed, and its addresses used for something else; at the top, where FEX has its memory. */
   CHECK(!munmap(b, 256 * MB) && block(0x100000000, 64 * MB) == b && get("game/data", O_RDONLY, b, 0) == 0);
   uint8_t *top = block(0x2000000000, 512 * MB);
   CHECK(top == (void *)0x2000000000 && get("game/data", O_RDONLY, top, 0) == 0);
   CHECK(!munmap(b, 64 * MB));

   /* 32 bit: below 4 GB. */
   uint8_t *low = block(0x50000000, 300 * MB);
   CHECK(low == (void *)0x50000000 && get("game/data", O_RDONLY, low, 0) == 1);

   /* The known limit: a file that is changed in place later. */
   fd = open(in("game/data"), O_WRONLY);
   const uint8_t x = (uint8_t)~byte(0);
   CHECK(pwrite(fd, &x, 1, 0) == 1);
   printf("changed in place after the read: the game sees %s\n", low[0] == x ? "the new byte (known limit)" : "the old byte");
   CHECK(pread(open(in("game/data"), O_RDONLY), low + MB, 64 * KB, 0) == 64 * KB && !from_file(low + MB)); /* but it is not mapped again */

   /* Not more than 1 GB, so that the process keeps enough mappings. */
   uint8_t *many[3];
   for (int i = 0; i < 3; i++) {
      many[i] = block(0x200000000 + i * 0x40000000ul, 512 * MB);
      fd = open(in("game/big"), O_RDONLY);
      for (size_t o = 0; o < 512 * MB; o += 32 * MB) CHECK(pread(fd, many[i] + o, 32 * MB, 0) == 32 * MB);
      close(fd);
   }
   CHECK(from_file(many[0]) && !from_file(many[2] + 480 * MB) && count() <= 1024 * MB + 32 * MB);
   printf("OK, counted %lu MB\n", (unsigned long)(count() / MB));
   return 0;
}

int main(int argc, char **argv)
{
   if (argc < 3) return 2;
   snprintf(dir, sizeof(dir), "%s", argv[1]);
   if (getenv("PANPLAY_FILE_READS")) return test();
   mkdir(in("game"), 0700); mkdir(in("other"), 0700); mkdir(in("game/drive_c"), 0700); mkdir(in("game/drive_c/users"), 0700);
   if (!make("game/data", 17 * MB) || !make("game/gone", 17 * MB) || !make("game/zero", 16) || !make("game/end", 16 * MB + 68 * KB + 100) || !make("game/small", MB) ||
       !make("other/data", 17 * MB) || !make("game/drive_c/users/data", 17 * MB) || !make("game/big", 32 * MB) || !make("count", 0)) return 2;
   if (truncate(in("count"), 8)) return 2;
   sleep(2); /* older than the process that reads them */
   setenv("PANPLAY_FILE_READS", "1", 1);
   setenv("PANPLAY_FILE_READS_DIR", in("game"), 1);
   setenv("PANPLAY_FILE_READS_COUNT", in("count"), 1);
   setenv("LD_PRELOAD", argv[2], 1);
   execv("/proc/self/exe", argv);
   return 2;
}
