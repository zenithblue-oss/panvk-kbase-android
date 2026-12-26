/* Shared by the app (presenter) and the child process (Vulkan producer): messages, fd passing, test pattern. */
#pragma once
#include <stdbool.h>
#include <stdint.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/uio.h>
#include <time.h>
#include <unistd.h>

#define NBUF 4

enum { MODE_CPUWAIT, MODE_FENCE, MODE_COPY, MODE_COPYU /* uncached readback */ };
enum { TARGET_AUTO, TARGET_IMAGE, TARGET_BUFFER };
enum { EXIT_SETUP = 2, EXIT_UNSUPPORTED = 3, EXIT_RUNTIME = 4 };

/* App to child, once, with NBUF dma-buf fds (AHB modes) or one shared-memory fd (copy mode). stride is in pixels. */
struct hello { uint32_t w, h, stride, mode, target, fps, frames, load; };
/* Child to app, one per frame, with a sync_file fd in fence mode (none = already signalled). */
struct frame_msg { uint32_t seq, slot; int64_t start, sent, cpu, gpu_wait, copy; };
/* App to child: the slot is off the screen once the optional fence has signalled. */
struct release_msg { uint32_t slot; };

static inline int64_t clock_ns(clockid_t c)
{
   struct timespec t;
   clock_gettime(c, &t);
   return t.tv_sec * 1000000000ll + t.tv_nsec;
}
static inline int64_t now_ns(void) { return clock_ns(CLOCK_MONOTONIC); }
static inline int64_t cpu_ns(void) { return clock_ns(CLOCK_PROCESS_CPUTIME_ID); }

static inline int send_fds(int sock, const void *msg, size_t len, const int *fds, int n)
{
   union { struct cmsghdr h; char b[CMSG_SPACE(sizeof(int) * NBUF)]; } c = {0};
   struct iovec io = { (void *)msg, len };
   struct msghdr m = { .msg_iov = &io, .msg_iovlen = 1 };
   if (n > 0) {
      m.msg_control = c.b;
      m.msg_controllen = CMSG_SPACE(sizeof(int) * n);
      c.h.cmsg_level = SOL_SOCKET;
      c.h.cmsg_type = SCM_RIGHTS;
      c.h.cmsg_len = CMSG_LEN(sizeof(int) * n);
      memcpy(CMSG_DATA(&c.h), fds, sizeof(int) * n);
   }
   return sendmsg(sock, &m, MSG_NOSIGNAL) == (ssize_t)len ? 0 : -1;
}

/* Returns the byte count (0 = peer closed, -1 = error); *n is the number of fds stored in fds[NBUF]. */
static inline ssize_t recv_fds(int sock, void *msg, size_t len, int *fds, int *n, int flags)
{
   union { struct cmsghdr h; char b[CMSG_SPACE(sizeof(int) * NBUF)]; } c;
   struct iovec io = { msg, len };
   struct msghdr m = { .msg_iov = &io, .msg_iovlen = 1, .msg_control = c.b, .msg_controllen = sizeof(c.b) };
   *n = 0;
   ssize_t r = recvmsg(sock, &m, flags | MSG_CMSG_CLOEXEC);
   if (r <= 0) return r;
   for (struct cmsghdr *h = CMSG_FIRSTHDR(&m); h; h = CMSG_NXTHDR(&m, h))
      if (h->cmsg_level == SOL_SOCKET && h->cmsg_type == SCM_RIGHTS) {
         *n = (int)((h->cmsg_len - CMSG_LEN(0)) / sizeof(int));
         memcpy(fds, CMSG_DATA(h), sizeof(int) * *n);
      }
   return r;
}

/* ---- Test pattern: solid background, 20 blocks with the frame number (white = 1, lowest bit left), four colour
 * patches (red, green, blue, mixed) and a moving bar. Later rectangles cover earlier ones. ---- */
struct rect { uint32_t x, y, w, h; uint8_t c[4]; };
#define SEQ_BITS 20
#define MAX_RECTS (1 + SEQ_BITS + 4 + 1)

static inline int pattern(uint32_t seq, uint32_t w, uint32_t h, struct rect *r)
{
   static const uint8_t patch[4][4] = { {255, 0, 0, 255}, {0, 255, 0, 255}, {0, 0, 255, 255}, {200, 90, 10, 255} };
   const uint32_t b = w / SEQ_BITS;
   int n = 0;
   r[n++] = (struct rect){ 0, 0, w, h, {32, 64, 128, 255} };
   for (uint32_t i = 0; i < SEQ_BITS; i++) {
      const uint8_t v = (seq >> i & 1) ? 255 : 0;
      r[n++] = (struct rect){ i * b, 0, b, b, {v, v, v, 255} };
   }
   for (uint32_t i = 0; i < 4; i++) {
      r[n] = (struct rect){ w / 8 + i * w / 4 - w / 16, h * 3 / 4, w / 8, h / 8, {0} };
      memcpy(r[n++].c, patch[i], 4);
   }
   r[n++] = (struct rect){ seq * 8 % (w - 32), h / 4, 32, h / 3, {250, 220, 30, 255} };
   return n;
}
