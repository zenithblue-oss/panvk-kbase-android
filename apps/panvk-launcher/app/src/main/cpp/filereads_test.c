// SPDX-License-Identifier: MIT
/*
 * Test of filereads.c on a PC, not part of the app. In a folder on a file system that is mounted noexec, like shared storage:
 *   cc -O2 -shared -fPIC -fvisibility=hidden -o filereads.so filereads.c && cc -O2 -pthread -o filereads_test filereads_test.c
 *   unshare -rm sh -c 'mount -t tmpfs -o noexec none /mnt && ./filereads_test /mnt ./filereads.so'
 * With "time" as third argument it measures what a read costs, also without the shim.
 */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <pthread.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/prctl.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/wait.h>
#include <time.h>
#include <ucontext.h>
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

/* As get(), with read() and [n] bytes. */
static int get_next(const char *name, uint8_t *p, size_t off, size_t n)
{
   const int fd = open(in(name), O_RDONLY);
   const int ok = lseek(fd, (off_t)off, SEEK_SET) == (off_t)off && read(fd, p, n) == (ssize_t)n && lseek(fd, 0, SEEK_CUR) == (off_t)(off + n) && same(p, off, n);
   close(fd);
   return ok ? from_file(p) : -1;
}
static int mappings(void)
{
   FILE *f = fopen("/proc/self/maps", "r");
   int n = 0;
   for (int c; (c = fgetc(f)) != EOF;) n += c == '\n';
   fclose(f);
   return n;
}

/* Threads that take the next 64 KB of one file each time, into one block. */
static int next_fd;
static uint8_t *next_to;
static void *take(void *arg)
{
   for (size_t i = (size_t)arg; i < 256; i += 4)
      if (read(next_fd, next_to + i * 64 * KB, 64 * KB) != 64 * KB) return arg;
   return NULL;
}
/* Threads that read to their own quarter of one block, give parts back and take them again. */
static void *churn(void *arg)
{
   const size_t me = (size_t)arg;
   const int fd = open(in("game/data"), O_RDONLY);
   unsigned r = (unsigned)me + 1;
   long bad = 0;
   for (int i = 0; i < 20000; i++) {
      r = r * 1103515245 + 12345;
      uint8_t *p = next_to + (me * 64 + (r >> 8) % 62) * 64 * KB + (r >> 16) % 8 * 4 * KB;
      const size_t off = (r >> 20) % 256 * 64 * KB;
      if (r >> 28 == 0) {
         bad += mmap(p, 64 * KB, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_FIXED, -1, 0) != p || mprotect(p, 64 * KB, PROT_READ | PROT_WRITE) || p[0] || p[64 * KB - 1];
         continue;
      }
      bad += pread(fd, p, 64 * KB, (off_t)off) != 64 * KB || !same(p, off, 64 * KB);
   }
   close(fd);
   return (void *)bad;
}

#ifdef __x86_64__
/* The kernel takes the old memory away, and then has no memory for the mapping of the file. */
static void no_mapping(int sig, siginfo_t *info, void *c)
{
   greg_t *r = ((ucontext_t *)c)->uc_mcontext.gregs;
   (void)sig; (void)info;
   syscall(SYS_munmap, r[REG_RDI], r[REG_RSI]);
   r[REG_RAX] = -ENOMEM;
}
static int failing(uint8_t *p)
{
   struct sock_filter f[] = {
      BPF_STMT(BPF_LD | BPF_W | BPF_ABS, 0), BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, SYS_mmap, 0, 5),
      BPF_STMT(BPF_LD | BPF_W | BPF_ABS, 16 + 3 * 8), BPF_JUMP(BPF_JMP | BPF_JSET | BPF_K, MAP_FIXED, 0, 3),
      BPF_STMT(BPF_LD | BPF_W | BPF_ABS, 16 + 4 * 8), BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 0xffffffff, 1, 0),
      BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP), BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW)};
   struct sock_fprog prog = {sizeof(f) / sizeof(*f), f};
   struct sigaction sa = {.sa_sigaction = no_mapping, .sa_flags = SA_SIGINFO};
   CHECK(!sigaction(SIGSYS, &sa, NULL) && !prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) && !prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &prog));
   CHECK(get("game/data", O_RDONLY, p, 0) == 0 && get_next("game/data", p, MB, 100 * KB) == 0);
   p[0] = 1;
   return 0;
}
#endif

/* What the versions after the first one take: smaller blocks, read(), parts of reads. */
static int more(void)
{
   uint8_t *s = block(0x180000000, 2 * MB);
   CHECK(get("game/data", O_RDONLY, s, 0) == 1);
   CHECK(!munmap(s, 2 * MB) && block(0x180000000, 512 * KB) == s && get("game/data", O_RDONLY, s, 0) == 0 && !munmap(s, 512 * KB));

   /* read(): also with a position that another thread moves; pipes are left alone. */
   s = block(0x180000000, 32 * MB);
   CHECK(get_next("game/data", s, 128 * KB, 64 * KB) == 1 && get_next("game/data", s + MB, 100, 64 * KB) == 0 && get_next("game/small", s + MB, 0, 64 * KB) == 0);
   CHECK(get_next("other/data", s + MB, 0, 64 * KB) == 0 && get_next("game/end", s + 2 * MB, 16 * MB, 68 * KB + 100) == 1);
   int pipes[2];
   CHECK(!pipe(pipes) && write(pipes[1], s, 64 * KB) == 64 * KB && read(pipes[0], s + MB, 64 * KB) == 64 * KB && same(s + MB, 128 * KB, 64 * KB) && !from_file(s + MB));
   next_to = s + 8 * MB;
   next_fd = open(in("game/data"), O_RDONLY);
   pthread_t t[4];
   void *bad;
   for (size_t i = 0; i < 4; i++) pthread_create(&t[i], NULL, take, (void *)i);
   for (int i = 0; i < 4; i++) CHECK(!pthread_join(t[i], &bad) && !bad);
   char seen[256] = {0};
   int hits = 0;
   for (size_t i = 0; i < 256; i++) {
      size_t k = 0;
      while (k < 256 && (seen[k] || !same(next_to + i * 64 * KB, k * 64 * KB, 64 * KB))) k++;
      CHECK(k < 256);
      seen[k] = 1;
      hits += from_file(next_to + i * 64 * KB);
   }
   printf("four threads with one position: %d of 256 reads mapped, all bytes right\n", hits);

   /* Ends that are no whole pages: only the middle is mapped. */
   int fd = open(in("game/data"), O_RDONLY);
   CHECK(pread(fd, s + 4 * MB + 100, 128 * KB, 8 * KB + 100) == 128 * KB && same(s + 4 * MB + 100, 8 * KB + 100, 128 * KB));
   CHECK(!from_file(s + 4 * MB) && from_file(s + 4 * MB + 4 * KB) && from_file(s + 4 * MB + 124 * KB) && !from_file(s + 4 * MB + 128 * KB) && !s[4 * MB + 99]);

   /* A page that the game cannot write to: the read ends there, as without the shim, and the protection stays. */
   CHECK(!mprotect(s + 5 * MB, 64 * KB, PROT_READ) && pread(fd, s + 5 * MB, 64 * KB, 0) == -1 && errno == EFAULT && !s[5 * MB] && !from_file(s + 5 * MB));
   CHECK(!mprotect(s + 5 * MB + 96 * KB, 4 * KB, PROT_NONE) && pread(fd, s + 5 * MB + 64 * KB, 64 * KB, 0) <= 32 * (ssize_t)KB);
   CHECK(pread(fd, s + 5 * MB + 100 * KB, 4 * KB, 0) == 4 * KB && pread(fd, s + 5 * MB + 96 * KB, 4 * KB, 0) == -1);

   /* Mapped memory that is filled again: old bytes stay where nothing is read, and a protection that came later counts. */
   uint8_t *again = s + 24 * MB;
   int end = open(in("game/end"), O_RDONLY);
   CHECK(pread(fd, again, 128 * KB, 0) == 128 * KB && pread(fd, again, 128 * KB, MB) == 128 * KB && same(again, MB, 128 * KB) && from_file(again));
   CHECK(pread(end, again, 128 * KB, 16 * MB) == 68 * KB + 100 && same(again, 16 * MB, 68 * KB + 100) && same(again + 68 * KB + 100, MB + 68 * KB + 100, 60 * KB - 100));
   again += MB;
   CHECK(pread(fd, again, 128 * KB, 0) == 128 * KB && from_file(again) && !mprotect(again + 64 * KB, 4 * KB, PROT_READ));
   CHECK(pread(fd, again, 128 * KB, MB) == 64 * KB && same(again, MB, 64 * KB) && same(again + 64 * KB, 64 * KB, 64 * KB));
   CHECK(pread(fd, again + 64 * KB, 64 * KB, MB) == -1 && errno == EFAULT);
   close(end);

   /* Shared memory, which is what the driver gives out, inside a block: the read is mapped up to there, and the memory stays shared. */
   uint8_t *gpu = mmap(s + 6 * MB, 64 * KB, PROT_READ | PROT_WRITE, MAP_SHARED | MAP_ANONYMOUS | MAP_FIXED, -1, 0);
   uint8_t *view = mremap(gpu, 0, 64 * KB, MREMAP_MAYMOVE);
   CHECK(gpu == s + 6 * MB && view != MAP_FAILED);
   CHECK(pread(fd, gpu - 64 * KB, 192 * KB, 0) == 192 * KB && same(gpu - 64 * KB, 0, 192 * KB) && from_file(gpu - 64 * KB) && !from_file(gpu + 64 * KB));
   CHECK(same(view, 64 * KB, 64 * KB) && get("game/data", O_RDONLY, gpu, MB) >= 0 && same(view, MB, 64 * KB));
   gpu[0] = 77;
   CHECK(view[0] == 77);
   /* The same at an address that was freed without the shim. */
   CHECK(!syscall(SYS_munmap, s + 7 * MB, 64 * KB));
   gpu = mmap(s + 7 * MB, 64 * KB, PROT_READ | PROT_WRITE, MAP_SHARED | MAP_ANONYMOUS, -1, 0);
   view = mremap(gpu, 0, 64 * KB, MREMAP_MAYMOVE);
   CHECK(gpu == s + 7 * MB && view != MAP_FAILED && pread(fd, gpu, 64 * KB, 0) == 64 * KB && same(view, 0, 64 * KB));
   gpu[0] = 77;
   CHECK(view[0] == 77);

   /* Programs, and what the game wrote in its last run. */
   CHECK(pread(open(in("game/program"), O_RDONLY), s + 30 * MB, 64 * KB, 0) == 64 * KB && !from_file(s + 30 * MB) && s[30 * MB] == 'M');
   CHECK(get("game/cache", O_RDONLY, s + 30 * MB, 0) == 0);

   /* A buffer for passing data is mapped three times, then no longer; a big block always. */
   uint8_t *l = block(0x280000000, 256 * MB);
   for (int i = 0; i < 6; i++) {
      for (uint8_t *p = s + 31 * MB; p; p = p == l ? NULL : l)
         CHECK(mmap(p, 64 * KB, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_FIXED, -1, 0) == p);
      CHECK(get("game/data", O_RDONLY, s + 31 * MB, 0) == (i < 3) && get("game/data", O_RDONLY, l, 0) == 1);
   }

   /* What is given back no longer counts, and is not counted twice. */
   const uint64_t before = count();
   for (int i = 0; i < 3; i++) {
      CHECK(!munmap(l, 256 * MB) && block(0x280000000, 256 * MB) == l);
      CHECK(pread(fd, l, 16 * MB, 0) == 16 * MB && from_file(l));
   }
   CHECK(count() - before < 17 * MB);

   next_to = block(0x380000000, 16 * MB);
   for (size_t i = 0; i < 4; i++) pthread_create(&t[i], NULL, churn, (void *)i);
   for (int i = 0; i < 4; i++) CHECK(!pthread_join(t[i], &bad) && !bad);
#ifdef __x86_64__
   const pid_t child = fork();
   if (!child) _exit(failing(s + 3 * MB));
   int status;
   CHECK(waitpid(child, &status, 0) == child && !status);
#endif
   close(fd);
   CHECK(!munmap(l, 256 * MB) && !munmap(s, 32 * MB) && !munmap(next_to, 16 * MB));
   return 0;
}

/* The process keeps enough mappings, and small blocks leave some for big ones. */
static int limit(void)
{
   const int fd = open(in("game/big"), O_RDONLY), first = mappings();
   uint8_t *few[8], *many[5];
   for (int i = 0; i < 8; i++) {
      few[i] = block(0x400000000 + i * 0x10000000ul, 200 * MB);
      for (size_t o = 0; o < 200 * MB; o += 128 * KB) CHECK(pread(fd, few[i] + o, 64 * KB, 0) == 64 * KB);
   }
   CHECK(from_file(few[0]) && !from_file(few[7]) && mappings() - first <= 12288 + 32);
   for (int i = 0; i < 5; i++) {
      many[i] = block(0x200000000 + i * 0x20000000ul, 512 * MB);
      for (size_t o = 0; o < 512 * MB; o += 128 * KB) CHECK(pread(fd, many[i] + o, 64 * KB, 0) == 64 * KB);
   }
   printf("%d mappings at the limit\n", mappings() - first);
   CHECK(from_file(many[0]) && !from_file(many[4]) && mappings() - first <= 32768 + 32);
   for (int i = 0; i < 5; i++) CHECK(!munmap(many[i], 512 * MB));
   CHECK(block(0x200000000, 512 * MB) == many[0] && pread(fd, many[0], 64 * KB, 0) == 64 * KB && from_file(many[0]));
   close(fd);
   return 0;
}

static double now(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1e6 + t.tv_nsec / 1e3; }
/* Microseconds for each read of a cached file, with one look at each page after it. */
static int times(void)
{
   const int fd = open(in("game/big"), O_RDONLY);
   uint8_t *b = block(0x200000000, 512 * MB);
   volatile uint8_t sink;
   for (int way = 0; way < 6; way++) {
      static const char *const names[] = {"pread, new memory", "read, new memory", "pread, filled before", "small buffer again and again", "not at whole pages", "not the game's memory"};
      const size_t size = way == 3 ? 4 * MB : 512 * MB;
      uint8_t *to = way == 3 ? block(0x300000000, 4 * MB) : way == 5 ? malloc(size + 4096) : b;
      if (way == 1) { munmap(b, size); block(0x200000000, size); }
      for (size_t n = 64 * KB; n <= MB; n *= 16) {
         const double t = now();
         for (size_t o = 0; o < 512 * MB; o += n) {
            uint8_t *p = to + o % size + (way == 4 ? 16 : 0);
            if (way == 1) lseek(fd, (off_t)(o % (32 * MB)), SEEK_SET);
            if (way == 1 ? read(fd, p, n) < 1 : pread(fd, p, way == 4 ? n - 16 : n, (off_t)(o % (32 * MB))) < 1) return 1;
            for (size_t i = 0; i < n; i += 4096) sink = p[i];
         }
         printf("%-30s %5lu KB: %7.1f us\n", names[way], n / KB, (now() - t) / (512 * MB / n));
         if (way < 2) { munmap(b, size); block(0x200000000, size); }
      }
   }
   (void)sink;
   fflush(stdout); /* before execv */
   return 0;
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
   CHECK(!munmap(b, 256 * MB) && block(0x100000000, 512 * KB) == b && get("game/data", O_RDONLY, b, 0) == 0);
   uint8_t *top = block(0x2000000000, 512 * MB);
   CHECK(top == (void *)0x2000000000 && get("game/data", O_RDONLY, top, 0) == 0);
   CHECK(!munmap(b, 512 * KB));

   /* 32 bit: below 4 GB. */
   uint8_t *low = block(0x50000000, 300 * MB);
   CHECK(low == (void *)0x50000000 && get("game/data", O_RDONLY, low, 0) == 1);

   if (more()) return 1;

   /* The known limit: a file that is changed in place later. */
   fd = open(in("game/data"), O_WRONLY);
   const uint8_t x = (uint8_t)~byte(0);
   CHECK(pwrite(fd, &x, 1, 0) == 1);
   printf("changed in place after the read: the game sees %s\n", low[0] == x ? "the new byte (known limit)" : "the old byte");
   CHECK(pread(open(in("game/data"), O_RDONLY), low + MB, 64 * KB, 0) == 64 * KB && !from_file(low + MB)); /* but it is not mapped again */

   if (limit()) return 1;
   printf("OK, counted %lu MB\n", (unsigned long)(count() / MB));
   return 0;
}

int main(int argc, char **argv)
{
   if (argc < 3) return 2;
   snprintf(dir, sizeof(dir), "%s", argv[1]);
   const int timing = argc > 3 && !strcmp(argv[3], "time");
   if (getenv("PANPLAY_FILE_READS")) return timing ? times() : test();
   mkdir(in("game"), 0700); mkdir(in("other"), 0700); mkdir(in("game/drive_c"), 0700); mkdir(in("game/drive_c/users"), 0700);
   if (!make("game/data", 17 * MB) || !make("game/gone", 17 * MB) || !make("game/zero", 16) || !make("game/end", 16 * MB + 68 * KB + 100) || !make("game/small", MB) ||
       !make("other/data", 17 * MB) || !make("game/drive_c/users/data", 17 * MB) || !make("game/big", 32 * MB) || !make("game/program", 17 * MB) || !make("game/cache", 17 * MB) || !make("count", 0)) return 2;
   int fd = open(in("game/program"), O_WRONLY);
   if (write(fd, "MZ", 2) != 2 || close(fd)) return 2;
   /* Written by the game in its last run, the others long before. */
   const time_t t = time(NULL);
   const struct timespec old[2] = {{t - 5000, 0}, {t - 5000, 0}}, run[2] = {{t - 100, 0}, {t - 100, 0}};
   for (const char *const *n = (const char *const[]){"data", "gone", "zero", "end", "big", "program", NULL}; *n; n++) {
      char p[64];
      snprintf(p, sizeof(p), "game/%s", *n);
      if (utimensat(AT_FDCWD, in(p), old, 0)) return 2;
   }
   if (utimensat(AT_FDCWD, in("game/cache"), run, 0)) return 2;
   char last[64];
   snprintf(last, sizeof(last), "%lld %lld", (long long)t - 200, (long long)t - 50);
   if (timing && times()) return 2;
   if (truncate(in("count"), 8)) return 2;
   sleep(2); /* older than the process that reads them */
   setenv("PANPLAY_FILE_READS", "1", 1);
   setenv("PANPLAY_FILE_READS_DIR", in("game"), 1);
   setenv("PANPLAY_FILE_READS_LAST", last, 1);
   setenv("PANPLAY_FILE_READS_COUNT", in("count"), 1);
   setenv("LD_PRELOAD", argv[2], 1);
   execv("/proc/self/exe", argv);
   return 2;
}
