/* Presenter, in the app process: allocates linear AHardwareBuffers, hands their dma-bufs to the child, and puts each
 * finished frame on the screen with ASurfaceTransaction_setBuffer. Checks pixels and writes one CSV row per frame. */
#include "common.h"
#include <android/hardware_buffer.h>
#include <android/log.h>
#include <android/native_window_jni.h>
#include <android/sharedmem.h>
#include <android/surface_control.h>
#include <android/sync.h>
#include <dlfcn.h>
#include <errno.h>
#include <linux/dma-buf.h>
#include <poll.h>
#include <stdarg.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/un.h>

/* ABI of libcutils' native_handle_t; the getter is exported by libnativewindow but not declared in the NDK. */
struct handle { int version, fds, ints, data[]; };

#define FIRST_CHECKS 120 /* every frame up to here is compared pixel by pixel; report.py leaves them out of the timing */

struct run;
struct record {
   struct run *run;
   struct frame_msg m;
   int64_t recv, applied, latch, present, copy, cpu;
   int prev, present_fd;
   bool pending, checked;
   atomic_bool done;
};
struct run {
   int sock;
   ASurfaceControl *sc;
   atomic_uint done;
   struct record *rec;
};

static char text[2048];
static void say(const char *fmt, ...)
{
   va_list a;
   const size_t n = strlen(text);
   va_start(a, fmt);
   vsnprintf(text + n, sizeof(text) - n, fmt, a);
   va_end(a);
   __android_log_print(ANDROID_LOG_INFO, "ahbpresent", "%s", text + n);
   strncat(text, "\n", sizeof(text) - strlen(text) - 1);
}

JNIEXPORT jint JNICALL
Java_dev_zenithblue_ahbpresent_MainActivity_listen(JNIEnv *env, jclass cls, jstring jpath)
{
   struct sockaddr_un sa = { .sun_family = AF_UNIX };
   const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
   strncpy(sa.sun_path, path, sizeof(sa.sun_path) - 1);
   (*env)->ReleaseStringUTFChars(env, jpath, path);
   unlink(sa.sun_path);
   const int s = socket(AF_UNIX, SOCK_SEQPACKET | SOCK_CLOEXEC, 0);
   if (s >= 0 && !bind(s, (struct sockaddr *)&sa, sizeof(sa)) && !listen(s, 1)) return s;
   if (s >= 0) close(s);
   return -1;
}

/* SurfaceFlinger showed (or dropped) this frame, so the buffer before it is free once its release fence signals. */
static void on_complete(void *ctx, ASurfaceTransactionStats *stats)
{
   struct record *r = ctx;
   struct run *run = r->run;
   r->latch = ASurfaceTransactionStats_getLatchTime(stats);
   r->present_fd = ASurfaceTransactionStats_getPresentFenceFd(stats);
   if (r->prev >= 0) {
      int rel = ASurfaceTransactionStats_getPreviousReleaseFenceFd(stats, run->sc);
      /* No release fence (dropped frame): the old buffer is on the screen until this present happens. */
      if (rel < 0 && r->present_fd >= 0) rel = dup(r->present_fd);
      const struct release_msg m = { (uint32_t)r->prev };
      send_fds(run->sock, &m, sizeof(m), &rel, rel >= 0);
      if (rel >= 0) close(rel);
   }
   atomic_store(&r->done, true);
   atomic_fetch_add(&run->done, 1);
}

/* Reads the time a present fence signalled. False: not yet. */
static bool resolve(struct record *r, bool last)
{
   if (!atomic_load(&r->done)) return false;
   if (r->present_fd < 0) return true;
   struct sync_file_info *i = sync_file_info(r->present_fd);
   const bool ok = i && i->status == 1;
   if (ok && i->num_fences) r->present = (int64_t)sync_get_fence_info(i)->timestamp_ns;
   if (i) sync_file_info_free(i);
   if (!ok && !last) return false;
   close(r->present_fd);
   r->present_fd = -1;
   return true;
}

static int dmabuf_of(AHardwareBuffer *b, size_t need)
{
   const struct handle *(*get)(const AHardwareBuffer *) = dlsym(RTLD_DEFAULT, "AHardwareBuffer_getNativeHandle");
   const struct handle *h = get ? get(b) : NULL;
   for (int i = 0; h && i < h->fds; i++)
      if (lseek(h->data[i], 0, SEEK_END) >= (off_t)need) return h->data[i];
   say("FAIL no dma-buf in the buffer handle (getter %s, %d fds)", get ? "found" : "missing", h ? h->fds : -1);
   return -1;
}

/* The importer assumes offset 0 and stride * 4 bytes per row. Write through the dma-buf, read through gralloc. */
static bool is_linear(AHardwareBuffer *b, int fd, const AHardwareBuffer_Desc *d)
{
   const size_t size = d->stride * 4ull * d->height;
   uint32_t *p = mmap(NULL, size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0), *q = NULL;
   if (p == MAP_FAILED) { say("FAIL mmap of the dma-buf: %s", strerror(errno)); return false; }
   struct dma_buf_sync s = { DMA_BUF_SYNC_START | DMA_BUF_SYNC_WRITE };
   ioctl(fd, DMA_BUF_IOCTL_SYNC, &s);
   for (uint32_t y = 0; y < d->height; y++)
      for (uint32_t x = 0; x < d->width; x++) p[y * d->stride + x] = 0xff000000u | (y << 12 ^ x);
   s.flags = DMA_BUF_SYNC_END | DMA_BUF_SYNC_WRITE;
   ioctl(fd, DMA_BUF_IOCTL_SYNC, &s);
   munmap(p, size);
   uint32_t bad = 0;
   if (AHardwareBuffer_lock(b, AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN, -1, NULL, (void **)&q)) { say("FAIL AHardwareBuffer_lock"); return false; }
   for (uint32_t y = 0; y < d->height; y++)
      for (uint32_t x = 0; x < d->width; x++) bad += q[y * d->stride + x] != (0xff000000u | (y << 12 ^ x));
   AHardwareBuffer_unlock(b, NULL);
   if (bad) say("FAIL the buffer is not linear: %u of %u pixels differ", bad, d->width * d->height);
   return !bad;
}

/* Compares a whole frame with the expected pattern; returns the number of wrong pixels. Takes the fence. */
static uint32_t check(AHardwareBuffer *b, const AHardwareBuffer_Desc *d, uint32_t seq, int fence, uint32_t *want, const char *dump)
{
   struct rect r[MAX_RECTS];
   const int n = pattern(seq, d->width, d->height, r);
   for (int i = 0; i < n; i++) {
      uint32_t c;
      memcpy(&c, r[i].c, 4);
      for (uint32_t y = r[i].y; y < r[i].y + r[i].h; y++)
         for (uint32_t x = r[i].x; x < r[i].x + r[i].w; x++) want[y * d->width + x] = c;
   }
   uint32_t *p = NULL, bad = 0, seen = 0, fx = 0, fy = 0;
   if (AHardwareBuffer_lock(b, AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN, fence, NULL, (void **)&p)) { say("FAIL lock for the check"); return ~0u; }
   for (uint32_t y = 0; y < d->height; y++) {
      if (!memcmp(p + y * d->stride, want + y * d->width, d->width * 4ull)) continue;
      for (uint32_t x = 0; x < d->width; x++)
         if (p[y * d->stride + x] != want[y * d->width + x] && !bad++) { fx = x; fy = y; }
   }
   if (bad) {
      const uint32_t w = d->width / SEQ_BITS;
      for (uint32_t i = 0; i < SEQ_BITS; i++) seen |= (p[(w / 2) * d->stride + i * w + w / 2] & 0xff) > 127 ? 1u << i : 0;
      say("WRONG frame %u: %u pixels, first at %u,%u is %08x, expected %08x (ABGR); the buffer shows frame number %u", seq, bad, fx, fy,
          p[fy * d->stride + fx], want[fy * d->width + fx], seen);
      FILE *f = dump ? fopen(dump, "wb") : NULL;
      if (f) { for (uint32_t y = 0; y < d->height; y++) fwrite(p + y * d->stride, 4, d->width, f); fclose(f); }
   }
   AHardwareBuffer_unlock(b, NULL);
   return bad;
}

static void write_csv(const char *path, struct record *rec, uint32_t n)
{
   FILE *f = fopen(path, "w");
   if (!f) { say("FAIL cannot write %s: %s", path, strerror(errno)); return; }
   fputs("seq,slot,start,sent,recv,applied,latch,present,child_cpu,app_cpu,gpu_wait,copy_child,copy_app,pending,checked\n", f);
   for (uint32_t i = 0; i < n; i++) {
      const struct record *r = &rec[i];
      fprintf(f, "%u,%u,%lld,%lld,%lld,%lld,%lld,%lld,%lld,%lld,%lld,%lld,%lld,%d,%d\n", r->m.seq, r->m.slot, (long long)r->m.start,
              (long long)r->m.sent, (long long)r->recv, (long long)r->applied, (long long)r->latch, (long long)r->present,
              (long long)r->m.cpu, (long long)r->cpu, (long long)r->m.gpu_wait, (long long)r->m.copy, (long long)r->copy, r->pending, r->checked);
   }
   fclose(f);
}

static bool present_all(int lfd, ANativeWindow *win, struct hello *cfg, uint32_t every, const char *csv)
{
   bool ok = false;
   AHardwareBuffer *buf[NBUF] = {0};
   AHardwareBuffer_Desc d = {0};
   int fds[NBUF], shm_fd = -1, sock = -1;
   uint8_t *shm = MAP_FAILED;
   const size_t bytes = cfg->w * 4ull * cfg->h;
   char dump[512];
   snprintf(dump, sizeof(dump), "%s.wrong.rgba", csv);
   uint32_t *want = malloc(bytes);
   struct run *run = calloc(1, sizeof(*run));
   run->rec = calloc(cfg->frames, sizeof(*run->rec));

   for (int i = 0; i < NBUF; i++) {
      /* CPU usage keeps gralloc from choosing a compressed layout. The overlay flag is optional. */
      const uint64_t usage = AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE | AHARDWAREBUFFER_USAGE_GPU_FRAMEBUFFER |
                             AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN | AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN;
      AHardwareBuffer_Desc a = { .width = cfg->w, .height = cfg->h, .layers = 1, .format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM,
                                 .usage = usage | AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY };
      if (AHardwareBuffer_allocate(&a, &buf[i])) {
         a.usage = usage;
         if (AHardwareBuffer_allocate(&a, &buf[i])) { say("FAIL AHardwareBuffer_allocate"); goto out; }
         if (!i) say("no COMPOSER_OVERLAY usage on this device");
      }
      AHardwareBuffer_describe(buf[i], &d);
      if (cfg->stride && cfg->stride != d.stride) { say("FAIL buffers have different strides"); goto out; }
      cfg->stride = d.stride;
      if (cfg->mode < MODE_COPY && ((fds[i] = dmabuf_of(buf[i], d.stride * 4ull * d.height)) < 0 || !is_linear(buf[i], fds[i], &d))) goto out;
   }
   if (cfg->mode >= MODE_COPY) {
      shm_fd = ASharedMemory_create("ahbpresent", bytes * NBUF);
      shm = mmap(NULL, bytes * NBUF, PROT_READ | PROT_WRITE, MAP_SHARED, shm_fd, 0);
      if (shm == MAP_FAILED) { say("FAIL shared memory"); goto out; }
   }
   say("buffers %ux%u stride %u, window %dx%d", d.width, d.height, d.stride, ANativeWindow_getWidth(win), ANativeWindow_getHeight(win));

   struct pollfd p = { .fd = lfd, .events = POLLIN };
   if (poll(&p, 1, 20000) != 1 || (sock = accept4(lfd, NULL, NULL, SOCK_CLOEXEC)) < 0) { say("FAIL the child did not connect"); goto out; }
   run->sock = sock;
   if (send_fds(sock, cfg, sizeof(*cfg), cfg->mode >= MODE_COPY ? &shm_fd : fds, cfg->mode >= MODE_COPY ? 1 : NBUF)) { say("FAIL setup message"); goto out; }
   run->sc = ASurfaceControl_createFromWindow(win, "ahbpresent-game");
   if (!run->sc) { say("FAIL ASurfaceControl_createFromWindow"); goto out; }

   uint32_t n = 0, resolved = 0, wrong = 0, order = 0, checked = 0;
   int prev = -1;
   p.fd = sock;
   while (n < cfg->frames) {
      struct record *r = &run->rec[n];
      int f[NBUF], nf;
      if (poll(&p, 1, n ? 5000 : 30000) != 1) { say("FAIL no frame for too long, after %u frames", n); break; }
      const ssize_t got = recv_fds(sock, &r->m, sizeof(r->m), f, &nf, 0);
      if (got != sizeof(r->m)) { say("FAIL the child stopped after %u frames", n); break; }
      if (r->m.slot >= NBUF) { say("FAIL bad slot"); break; }
      r->recv = now_ns();
      order += r->m.seq != n;
      AHardwareBuffer *b = buf[r->m.slot];
      int fence = nf ? f[0] : -1;
      if (fence >= 0) {
         struct pollfd q = { .fd = fence, .events = POLLIN };
         r->pending = poll(&q, 1, 0) == 0;
      }
      if (cfg->mode >= MODE_COPY) {
         uint8_t *dst = NULL;
         if (AHardwareBuffer_lock(b, AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN, -1, NULL, (void **)&dst)) { say("FAIL lock for the copy"); break; }
         for (uint32_t y = 0; y < d.height; y++) memcpy(dst + y * d.stride * 4ull, shm + r->m.slot * bytes + y * d.width * 4ull, d.width * 4ull);
         AHardwareBuffer_unlock(b, &fence);
         r->copy = now_ns() - r->recv;
      }
      if (n < FIRST_CHECKS || (every && n % every == 0)) {
         r->checked = true;
         checked++;
         if (check(b, &d, n, fence >= 0 ? dup(fence) : -1, want, wrong ? NULL : dump) && ++wrong >= 5) { say("FAIL stopped: 5 wrong frames"); break; }
      }
      r->run = run;
      r->prev = prev;
      prev = (int)r->m.slot;
      r->present_fd = -1;
      ASurfaceTransaction *t = ASurfaceTransaction_create();
      if (!n) {
         const ARect src = { 0, 0, (int32_t)d.width, (int32_t)d.height }, dst = { 0, 0, ANativeWindow_getWidth(win), ANativeWindow_getHeight(win) };
         ASurfaceTransaction_setGeometry(t, run->sc, &src, &dst, 0);
         ASurfaceTransaction_setZOrder(t, run->sc, 1);
         ASurfaceTransaction_setBufferTransparency(t, run->sc, ASURFACE_TRANSACTION_TRANSPARENCY_OPAQUE);
         ASurfaceTransaction_setVisibility(t, run->sc, ASURFACE_TRANSACTION_VISIBILITY_SHOW);
      }
      ASurfaceTransaction_setBuffer(t, run->sc, b, fence); /* takes the fence */
      ASurfaceTransaction_setOnComplete(t, r, on_complete);
      ASurfaceTransaction_apply(t);
      ASurfaceTransaction_delete(t);
      r->applied = now_ns();
      r->cpu = cpu_ns();
      n++;
      while (resolved + 8 < n && resolve(&run->rec[resolved], false)) resolved++;
   }
   for (int i = 0; i < 200 && atomic_load(&run->done) < n; i++) usleep(10000);
   usleep(50000);
   while (resolved < n && resolve(&run->rec[resolved], true)) resolved++;
   const uint32_t done = atomic_load(&run->done);

   ASurfaceTransaction *t = ASurfaceTransaction_create();
   ASurfaceTransaction_setVisibility(t, run->sc, ASURFACE_TRANSACTION_VISIBILITY_HIDE);
   ASurfaceTransaction_reparent(t, run->sc, NULL);
   ASurfaceTransaction_apply(t);
   ASurfaceTransaction_delete(t);
   usleep(100000);

   write_csv(csv, run->rec, n);
   uint32_t pending = 0;
   for (uint32_t i = 0; i < n; i++) pending += run->rec[i].pending;
   ok = n == cfg->frames && done == n && !wrong && !order;
   say("%s frames=%u/%u completed=%u checked=%u wrong=%u out_of_order=%u fence_pending_on_arrival=%u", ok ? "PASS" : "FAIL", n, cfg->frames,
       done, checked, wrong, order, pending);
   if (done == n) { ASurfaceControl_release(run->sc); free(run->rec); free(run); run = NULL; }
   else say("callbacks missing: this run's memory is kept"); /* a late callback may still use it */
out:
   if (sock >= 0) close(sock);
   for (int i = 0; i < NBUF; i++) if (buf[i]) AHardwareBuffer_release(buf[i]);
   if (shm != MAP_FAILED) munmap(shm, bytes * NBUF);
   if (shm_fd >= 0) close(shm_fd);
   free(want);
   return ok;
}

JNIEXPORT jstring JNICALL
Java_dev_zenithblue_ahbpresent_MainActivity_present(JNIEnv *env, jclass cls, jint lfd, jobject surface, jint w, jint h, jint mode,
                                                  jint target, jint fps, jint frames, jint load, jint every, jstring jcsv)
{
   text[0] = 0;
   ANativeWindow *win = ANativeWindow_fromSurface(env, surface);
   const char *csv = (*env)->GetStringUTFChars(env, jcsv, NULL);
   struct hello cfg = { .w = (uint32_t)w, .h = (uint32_t)h, .mode = (uint32_t)mode, .target = (uint32_t)target, .fps = (uint32_t)fps,
                        .frames = (uint32_t)frames, .load = (uint32_t)load };
   if (win) present_all(lfd, win, &cfg, (uint32_t)every, csv);
   else say("FAIL no window");
   (*env)->ReleaseStringUTFChars(env, jcsv, csv);
   if (win) ANativeWindow_release(win);
   close(lfd);
   return (*env)->NewStringUTF(env, text);
}
