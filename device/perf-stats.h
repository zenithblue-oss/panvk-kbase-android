/* Shared by the perf tests (tess-perf.c, workload-perf.c, wait-latency.c):
 * sample statistics, and GPU time of a recorded command buffer.
 *
 * A number that could not be measured is negative here and is printed as
 * "unavailable:<reason>", never as 0 (ps_fmt()).
 */
#ifndef PERF_STATS_H
#define PERF_STATS_H

#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

/* shortcut: samples past PS_MAX are dropped, raise it when a test takes more
 * than 65536 frames in one budget. */
#define PS_MAX 65536

struct ps_samples {
   uint32_t n;
   double v[PS_MAX];
};

static inline void
ps_add(struct ps_samples *s, double v)
{
   if (s->n < PS_MAX)
      s->v[s->n++] = v;
}

static inline int
ps_cmp(const void *a, const void *b)
{
   const double x = *(const double *)a, y = *(const double *)b;
   return (x > y) - (x < y);
}

static inline void
ps_sort(struct ps_samples *s)
{
   qsort(s->v, s->n, sizeof(s->v[0]), ps_cmp);
}

/* Nearest-rank percentile, p in 0..100. Needs ps_sort(). */
static inline double
ps_pct(const struct ps_samples *s, double p)
{
   if (!s->n)
      return -1;
   uint32_t i = (uint32_t)(p / 100.0 * s->n);
   return s->v[i < s->n ? i : s->n - 1];
}

/* Mean of the slowest 1 % of frames, in ms (1 % low fps = 1000 / this).
 * Below 100 frames that is only the one slowest frame: not available.
 * Needs ps_sort(). */
static inline double
ps_low1_ms(const struct ps_samples *s)
{
   const uint32_t k = s->n / 100;
   if (!k)
      return -1;
   double sum = 0;
   for (uint32_t i = s->n - k; i < s->n; i++)
      sum += s->v[i];
   return sum / k;
}

static inline const char *
ps_fmt(char buf[64], double v, const char *why)
{
   if (v < 0)
      snprintf(buf, 64, "unavailable:%s", why);
   else
      snprintf(buf, 64, "%.3f", v);
   return buf;
}

static inline double
ps_clock_ms(clockid_t c)
{
   struct timespec ts;
   clock_gettime(c, &ts);
   return ts.tv_sec * 1e3 + ts.tv_nsec / 1e6;
}

/* Rest of a SPLIT line, after its test and case names. Sorts s. */
static inline void
ps_print_split(struct ps_samples *s, double cpu_ms, double gpu_ms,
               const char *gpu_why)
{
   char b[64], c[64], d[64];
   ps_sort(s);
   const double low = ps_low1_ms(s);
   printf(" cpu_ms=%.3f gpu_ms=%s low1_ms=%s fps_1low=%s\n", cpu_ms,
          ps_fmt(b, gpu_ms, gpu_why),
          ps_fmt(c, low, "under_100_frames"),
          ps_fmt(d, low > 0 ? 1000.0 / low : -1, "under_100_frames"));
}

/* Milliseconds between two timestamps of a queue with this many valid bits, or
 * -1 when they give no time. Older PanVK builds have valid bits and a
 * timestampPeriod of 0 on some phones. */
static inline double
ps_ts_ms(uint64_t t0, uint64_t t1, uint32_t bits, double period_ns)
{
   if (!bits || !(period_ns > 0))
      return -1;
   const uint64_t mask = bits >= 64 ? ~0ull : (1ull << bits) - 1;
   const uint64_t d = (t1 - t0) & mask; /* also right when the counter wrapped */
   /* No difference, or t1 before t0 (over half the range). */
   return d && d <= mask / 2 ? d * period_ns / 1e6 : -1;
}

static inline const char *
ps_ts_why(uint32_t bits, double period_ns)
{
   return !bits              ? "no_timestamp_queue"
          : !(period_ns > 0) ? "timestamp_period_0"
                             : "bad_timestamps";
}

/* Whether slow waits are clearly more frequent, per wait, with several threads
 * than with one. A few are needed, and twice the one-thread rate (counted as
 * if it had one more), so that a constant rate does not pass by chance. */
static inline int
ps_more_slow(uint32_t slow1, uint32_t waits1, uint32_t slow, uint32_t waits)
{
   return waits1 && waits && slow >= 3 &&
          (double)slow / waits > 2.0 * (slow1 + 1) / waits1;
}

/* ---- GPU time, only after vulkan.h ------------------------------------- */
#ifdef VK_VERSION_1_0

/* Timestamps go into two command buffers of their own, submitted around the
 * measured one in separate frames after the timed loop. So the measured
 * command buffer and the wall times stay the same as before this existed. */
struct ps_gpu {
   VkDevice dev;
   VkQueue queue;
   VkQueryPool pool;
   VkCommandBuffer cb[2];
   VkFence fence;
   double period_ns;
   uint32_t bits;
   const char *off; /* set = this device gives no GPU times */
   const char *why; /* why the last ps_gpu_ms() was negative */
   PFN_vkQueueSubmit submit;
   PFN_vkWaitForFences wait;
   PFN_vkResetFences reset;
   PFN_vkGetQueryPoolResults results;
};

static inline void
ps_gpu_init(struct ps_gpu *g, PFN_vkGetInstanceProcAddr gipa, VkInstance inst,
            VkPhysicalDevice phys, VkDevice dev, VkQueue queue)
{
#define PS_FN(n) PFN_vk##n n = (PFN_vk##n)gipa(inst, "vk" #n)
   PS_FN(GetPhysicalDeviceProperties);
   PS_FN(GetPhysicalDeviceQueueFamilyProperties);
   PS_FN(CreateQueryPool);
   PS_FN(CreateCommandPool);
   PS_FN(AllocateCommandBuffers);
   PS_FN(CreateFence);
   PS_FN(BeginCommandBuffer);
   PS_FN(EndCommandBuffer);
   PS_FN(CmdResetQueryPool);
   PS_FN(CmdWriteTimestamp);
#undef PS_FN
   memset(g, 0, sizeof(*g));
   g->dev = dev;
   g->queue = queue;
   g->submit = (PFN_vkQueueSubmit)gipa(inst, "vkQueueSubmit");
   g->wait = (PFN_vkWaitForFences)gipa(inst, "vkWaitForFences");
   g->reset = (PFN_vkResetFences)gipa(inst, "vkResetFences");
   g->results = (PFN_vkGetQueryPoolResults)gipa(inst, "vkGetQueryPoolResults");

   /* The tests use the first graphics family. */
   VkQueueFamilyProperties qf[8];
   uint32_t n = 8, qi = 0;
   GetPhysicalDeviceQueueFamilyProperties(phys, &n, qf);
   while (qi < n && !(qf[qi].queueFlags & VK_QUEUE_GRAPHICS_BIT))
      qi++;
   VkPhysicalDeviceProperties props;
   GetPhysicalDeviceProperties(phys, &props);
   g->bits = qi < n ? qf[qi].timestampValidBits : 0;
   g->period_ns = props.limits.timestampPeriod;
   if (!g->bits || !(g->period_ns > 0)) {
      g->off = ps_ts_why(g->bits, g->period_ns);
      return;
   }

   VkQueryPoolCreateInfo qci = {.sType = VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO,
                                .queryType = VK_QUERY_TYPE_TIMESTAMP,
                                .queryCount = 2};
   VkCommandPoolCreateInfo pci = {.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,
                                  .queueFamilyIndex = qi};
   VkFenceCreateInfo fci = {.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
   VkCommandPool cp;
   if (CreateQueryPool(dev, &qci, NULL, &g->pool) ||
       CreateCommandPool(dev, &pci, NULL, &cp) ||
       CreateFence(dev, &fci, NULL, &g->fence)) {
      g->off = "query_setup_failed";
      return;
   }
   VkCommandBufferAllocateInfo ai = {.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,
                                     .commandPool = cp,
                                     .level = VK_COMMAND_BUFFER_LEVEL_PRIMARY,
                                     .commandBufferCount = 2};
   if (AllocateCommandBuffers(dev, &ai, g->cb)) {
      g->off = "query_setup_failed";
      return;
   }
   VkCommandBufferBeginInfo bi = {.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
   for (uint32_t i = 0; i < 2; i++) {
      BeginCommandBuffer(g->cb[i], &bi);
      if (!i)
         CmdResetQueryPool(g->cb[i], g->pool, 0, 2);
      CmdWriteTimestamp(g->cb[i], i ? VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT
                                    : VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
                        g->pool, i);
      if (EndCommandBuffer(g->cb[i]))
         g->off = "query_setup_failed";
   }
}

/* Median GPU ms of cmd over at least one frame and until max_ms have passed.
 * A frame with bad timestamps is left out; negative (and g->why set) when no
 * frame has good ones. */
static inline double
ps_gpu_ms(struct ps_gpu *g, VkCommandBuffer cmd, double max_ms)
{
   double t[64];
   uint32_t n = 0;
   const double t0 = ps_clock_ms(CLOCK_MONOTONIC);
   g->why = g->off;
   for (uint32_t i = 0; !g->off && i < 64 &&
                        (!i || ps_clock_ms(CLOCK_MONOTONIC) - t0 < max_ms); i++) {
      VkCommandBuffer cbs[3] = {g->cb[0], cmd, g->cb[1]};
      VkSubmitInfo si = {.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO,
                         .commandBufferCount = 3,
                         .pCommandBuffers = cbs};
      uint64_t r[2] = {0, 0};
      if (g->reset(g->dev, 1, &g->fence) ||
          g->submit(g->queue, 1, &si, g->fence) ||
          g->wait(g->dev, 1, &g->fence, VK_TRUE, 30ull * 1000000000ull)) {
         printf("FAIL timestamp frame\n");
         exit(1);
      }
      if (g->results(g->dev, g->pool, 0, 2, sizeof(r), r, 8,
                     VK_QUERY_RESULT_64_BIT))
         g->why = "timestamps_not_ready";
      else if ((t[n] = ps_ts_ms(r[0], r[1], g->bits, g->period_ns)) < 0)
         g->why = ps_ts_why(g->bits, g->period_ns);
      else
         n++;
   }
   if (!n)
      return -1;
   qsort(t, n, sizeof(t[0]), ps_cmp);
   return t[n / 2];
}
#endif

#endif
