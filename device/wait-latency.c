/* wait_latency: how long vkWaitForFences takes when several threads wait at
 * the same time, each on its own fence.
 *
 * Why: on kbase CSF all waits of a VkDevice sleep on one file descriptor. A
 * notification wakes every waiter, the first read() takes it, and the others
 * look again, find nothing and sleep until their slice ends (20 ms in PanVK)
 * although their work is done. In games this happens between the thread that
 * waits for the frame and the one in the present path.
 *
 * Phases of 1, 2 and 4 threads, in rounds like frames. Thread 0 submits the
 * frame (a 16 MiB fill, long enough for all to be asleep when it ends), then
 * the others submit a small fill each, like a present, which ends right after
 * it. Every thread waits on its own fence, and the next round starts when all
 * are back. Without that last rule the next submit's notification would wake a
 * robbed thread after a millisecond and hide the loss.
 * The time is that of the vkWaitForFences call. One BENCH line per phase, then a
 * NOTE.
 *
 * A slow wait is reported and is NOT a failure: Vulkan promises no wake-up
 * latency, and a busy scheduler or a throttled GPU can cause one too, so a
 * limit here would fail correct drivers. FAIL is only what the spec rules out:
 * an error, a fence that is not signalled in 5 s, or a wait that has not
 * returned long after its own timeout.
 *
 * Plain Vulkan 1.0, any driver.
 *
 * usage: wait-latency <icd.so>
 * env:   PT_WL_MS ms per phase (default 2000)
 */
#include <dlfcn.h>
#include <pthread.h>
#include <stdatomic.h>
#include <unistd.h>
#define VK_NO_PROTOTYPES
#include <vulkan/vulkan.h>
#include "perf-stats.h"

#define MAX_THREADS 4
#define WAIT_NS 5000000000ull
#define STUCK_MS 10000.0

#define CK(expr, what)                                                         \
   do {                                                                        \
      VkResult _r = (expr);                                                    \
      if (_r != VK_SUCCESS) {                                                  \
         printf("FAIL %s r=%d line=%d\n", what, _r, __LINE__);                 \
         fflush(stdout);                                                       \
         _exit(1);                                                             \
      }                                                                        \
   } while (0)

#define FUNCS(X)                                                               \
   X(EnumeratePhysicalDevices) X(GetPhysicalDeviceProperties)                  \
   X(GetPhysicalDeviceQueueFamilyProperties) X(CreateDevice) X(GetDeviceQueue) \
   X(CreateBuffer) X(GetBufferMemoryRequirements) X(AllocateMemory)            \
   X(BindBufferMemory) X(CreateCommandPool) X(AllocateCommandBuffers)          \
   X(BeginCommandBuffer) X(CmdFillBuffer) X(EndCommandBuffer) X(CreateFence)   \
   X(ResetFences) X(QueueSubmit) X(WaitForFences)
#define DECL(n) static PFN_vk##n vk##n;
FUNCS(DECL)

static VkDevice dev;
static VkQueue queue;
static pthread_mutex_t queue_mu = PTHREAD_MUTEX_INITIALIZER;
static double budget_ms = 2000;
static pthread_barrier_t barrier;
static int go; /* thread 0 writes it before a barrier, all read it after */

struct waiter {
   pthread_t thread;
   VkCommandBuffer cmd;
   VkFence fence;
   _Atomic double wait_start; /* 0 = not in a wait */
   atomic_int done;
   struct ps_samples lat;
};
static struct waiter waiters[MAX_THREADS];

static double
now_ms(void)
{
   return ps_clock_ms(CLOCK_MONOTONIC);
}

static void
submit(struct waiter *w)
{
   const VkSubmitInfo si = {.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO,
                            .commandBufferCount = 1,
                            .pCommandBuffers = &w->cmd};
   CK(vkResetFences(dev, 1, &w->fence), "ResetFences");
   pthread_mutex_lock(&queue_mu);
   const VkResult r = vkQueueSubmit(queue, 1, &si, w->fence);
   pthread_mutex_unlock(&queue_mu);
   CK(r, "QueueSubmit");
}

static void *
run(void *arg)
{
   struct waiter *w = arg;
   const int first = w == &waiters[0];
   const double end = now_ms() + budget_ms;
   while (1) {
      if (first)
         go = now_ms() < end;
      pthread_barrier_wait(&barrier); /* all back from the last round */
      const int stop = !go;
      if (first && !stop)
         submit(w);
      pthread_barrier_wait(&barrier); /* the frame is submitted */
      if (stop)
         break;
      if (!first)
         submit(w);
      const double t0 = now_ms();
      atomic_store(&w->wait_start, t0);
      CK(vkWaitForFences(dev, 1, &w->fence, VK_TRUE, WAIT_NS), "fence wait");
      ps_add(&w->lat, now_ms() - t0);
      atomic_store(&w->wait_start, 0);
   }
   atomic_store(&w->done, 1);
   return NULL;
}

/* Adds the slow waits and all waits of this phase to sum. */
static void
phase(uint32_t threads, uint32_t sum[2])
{
   static struct ps_samples all;
   pthread_barrier_init(&barrier, NULL, threads);
   const double start = now_ms();
   for (uint32_t i = 0; i < threads; i++) {
      waiters[i].lat.n = 0;
      atomic_store(&waiters[i].wait_start, 0);
      atomic_store(&waiters[i].done, 0);
      if (pthread_create(&waiters[i].thread, NULL, run, &waiters[i])) {
         printf("FAIL pthread_create\n");
         exit(1);
      }
   }
   /* A driver that blocks in read() for a notification another thread took
    * ignores the fence timeout, so the wait is watched from outside. */
   for (uint32_t i = 0; i < threads; i++) {
      while (!atomic_load(&waiters[i].done)) {
         for (uint32_t k = 0; k < threads; k++) {
            const double t0 = atomic_load(&waiters[k].wait_start);
            if (t0 > 0 && now_ms() - t0 > STUCK_MS) {
               printf("FAIL threads=%u: vkWaitForFences with a 5 s timeout did "
                      "not return in 10 s\n", threads);
               fflush(stdout);
               _exit(1);
            }
         }
         usleep(5000);
      }
      pthread_join(waiters[i].thread, NULL);
   }

   const double secs = (now_ms() - start) / 1e3;
   pthread_barrier_destroy(&barrier);

   all.n = 0;
   for (uint32_t i = 0; i < threads; i++)
      for (uint32_t k = 0; k < waiters[i].lat.n; k++)
         ps_add(&all, waiters[i].lat.v[k]);
   ps_sort(&all);
   uint32_t near20 = 0, over25 = 0;
   for (uint32_t k = 0; k < all.n; k++) {
      near20 += all.v[k] >= 18.0 && all.v[k] <= 25.0;
      over25 += all.v[k] > 25.0;
   }
   printf("BENCH wait_latency threads=%u waits=%u median_ms=%.3f p95_ms=%.3f "
          "p99_ms=%.3f max_ms=%.3f near_20ms=%u over_25ms=%u "
          "slow_per_s=%.2f rounds_per_s=%.0f\n",
          threads, all.n, ps_pct(&all, 50), ps_pct(&all, 95), ps_pct(&all, 99),
          ps_pct(&all, 100), near20, over25, (near20 + over25) / secs,
          waiters[0].lat.n / secs);
   fflush(stdout);
   sum[0] += near20 + over25;
   sum[1] += all.n;
}

int
main(int argc, char **argv)
{
   if (argc < 2) {
      printf("usage: %s <icd.so>\n", argv[0]);
      return 2;
   }
   if (getenv("PT_WL_MS"))
      budget_ms = atof(getenv("PT_WL_MS"));
   void *h = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
   PFN_vkGetInstanceProcAddr gipa =
      h ? (PFN_vkGetInstanceProcAddr)dlsym(h, "vk_icdGetInstanceProcAddr") : NULL;
   if (!gipa) {
      printf("FAIL dlopen %s\n", argv[1]);
      return 1;
   }
   PFN_vkCreateInstance create_instance =
      (PFN_vkCreateInstance)gipa(NULL, "vkCreateInstance");
   VkInstanceCreateInfo ici = {.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
   VkInstance inst;
   CK(create_instance(&ici, NULL, &inst), "CreateInstance");
#define LOAD(n) vk##n = (PFN_vk##n)gipa(inst, "vk" #n);
   FUNCS(LOAD)

   uint32_t n = 1;
   VkPhysicalDevice phys;
   const VkResult er = vkEnumeratePhysicalDevices(inst, &n, &phys);
   if ((er != VK_SUCCESS && er != VK_INCOMPLETE) || !n) {
      printf("FAIL no device r=%d\n", er);
      return 1;
   }
   VkPhysicalDeviceProperties props;
   vkGetPhysicalDeviceProperties(phys, &props);
   printf("wait_latency device=%s\n", props.deviceName);

   VkQueueFamilyProperties qf[8];
   uint32_t nq = 8, qi = 0;
   vkGetPhysicalDeviceQueueFamilyProperties(phys, &nq, qf);
   while (qi < nq && !(qf[qi].queueFlags & VK_QUEUE_GRAPHICS_BIT))
      qi++;
   if (qi == nq) {
      printf("FAIL no graphics queue\n");
      return 1;
   }
   const float prio = 1.0f;
   VkDeviceQueueCreateInfo qci = {.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO,
                                  .queueFamilyIndex = qi,
                                  .queueCount = 1,
                                  .pQueuePriorities = &prio};
   VkDeviceCreateInfo dci = {.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO,
                             .queueCreateInfoCount = 1,
                             .pQueueCreateInfos = &qci};
   CK(vkCreateDevice(phys, &dci, NULL, &dev), "CreateDevice");
   vkGetDeviceQueue(dev, qi, 0, &queue);

   for (uint32_t i = 0; i < MAX_THREADS; i++) {
      VkBufferCreateInfo bci = {.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO,
                                .size = i ? 64 << 10 : 16 << 20,
                                .usage = VK_BUFFER_USAGE_TRANSFER_DST_BIT};
      VkBuffer buf;
      CK(vkCreateBuffer(dev, &bci, NULL, &buf), "CreateBuffer");
      VkMemoryRequirements mr;
      vkGetBufferMemoryRequirements(dev, buf, &mr);
      VkMemoryAllocateInfo mai = {.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,
                                  .allocationSize = mr.size,
                                  .memoryTypeIndex = __builtin_ctz(mr.memoryTypeBits)};
      VkDeviceMemory mem;
      CK(vkAllocateMemory(dev, &mai, NULL, &mem), "AllocateMemory");
      CK(vkBindBufferMemory(dev, buf, mem, 0), "BindBufferMemory");

      VkCommandPoolCreateInfo pci = {.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,
                                     .queueFamilyIndex = qi};
      VkCommandPool pool;
      CK(vkCreateCommandPool(dev, &pci, NULL, &pool), "CreateCommandPool");
      VkCommandBufferAllocateInfo ai = {.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,
                                        .commandPool = pool,
                                        .level = VK_COMMAND_BUFFER_LEVEL_PRIMARY,
                                        .commandBufferCount = 1};
      CK(vkAllocateCommandBuffers(dev, &ai, &waiters[i].cmd), "AllocateCommandBuffers");
      VkCommandBufferBeginInfo bi = {.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
      CK(vkBeginCommandBuffer(waiters[i].cmd, &bi), "BeginCommandBuffer");
      vkCmdFillBuffer(waiters[i].cmd, buf, 0, VK_WHOLE_SIZE, 0x11111111u * (i + 1));
      CK(vkEndCommandBuffer(waiters[i].cmd), "EndCommandBuffer");
      VkFenceCreateInfo fci = {.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
      CK(vkCreateFence(dev, &fci, NULL, &waiters[i].fence), "CreateFence");
   }

   uint32_t one[2] = {0}, many[2] = {0};
   phase(1, one);
   phase(2, many);
   phase(4, many);
   printf("NOTE waits of 18 ms or more: %u of %u with one thread, %u of %u with "
          "two and four threads%s\n", one[0], one[1], many[0], many[1],
          ps_more_slow(one[0], one[1], many[0], many[1])
             ? " (waiting threads may be taking each other's wake-up)"
             : "");
   printf("PASS wait_latency\n");
   return 0;
}
