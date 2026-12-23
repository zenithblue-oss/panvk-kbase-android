/* tess_perf: DXVK-like tessellation benchmark (tess perf review 2026-10-22).
 *
 * One command buffer = one frame of DRAWS small tessellated draws (16 quad
 * patches each, 4 control points, VS+TCS+TES(+GS)+FS), each with its own
 * push constant (tess factor + offset), as DXVK records a D3D11 frame of
 * terrain/character patches. The frame is resubmitted for PT_TESS_MS ms
 * (default 700) per config and timed with the fence.
 *
 * Configs: L=ref (same draws, no tessellation: per-draw baseline), L=1, 4,
 * 16 (every patch at that factor) and L=mix (per-patch factors 1..16), each
 * with the GS off and on (pass-through GS, when geometryShader is exposed).
 *
 * A/B inside one run: PT_TESS_AB lists ';'-separated variants, each a
 * ','-separated list of NAME=VALUE env assignments ("default" = none); a
 * new VkDevice is created per variant (the driver reads PANVK_TESS_* at
 * device creation). Default: "default;PANVK_TESS_FUSE=0,
 * PANVK_TESS_SETUP_STEP=0,PANVK_TESS_ARENAS=1,PANVK_TESS_WINDING_INLINE=0"
 * (the second variant is the pre-tess-perf behaviour). The readback of
 * every config must be identical across variants, or the test FAILs.
 * The TES colour is not affine in (u, v) and carries the level, so within
 * a variant L=1, 4 and 16 must also differ (LEVEL_IGNORED otherwise).
 *
 * Output: one BENCH line per (variant, config), e.g.
 *   BENCH tess_perf opt=default gs=0 L=16 draws=256 patches=4096 ms=12.34 us_draw=48.2 frames=57
 * then "FPS <fps>" for the first variant's gs=0 L=mix frame. A SPLIT line
 * after each BENCH line has the CPU time of the process per frame (the frame
 * is recorded once, so recording is not in it), the GPU time of the frame
 * from timestamps in extra frames, and the 1 % low of the timed frames.
 *
 * usage: tess-perf <libvulkan_panfrost.so>
 */
#include "../tests/dxvk/vulkan/dx7_harness.h"
#include "tess-perf-spv.h"
#include "perf-stats.h"
#ifdef __ANDROID__
#include <android/log.h>
#endif

/* Memory trace (FTL G72 OOM, 2026-10-22): MemAvailable and this process's
 * RSS, to stdout and logcat (tag PanProbeTess), since the per-test log is
 * lost when the low-memory killer takes the app. */
static long
meminfo_kb(const char *path, const char *key)
{
   FILE *f = fopen(path, "r");
   if (!f)
      return -1;
   char line[256];
   long v = -1;
   const size_t kl = strlen(key);
   while (fgets(line, sizeof(line), f)) {
      if (!strncmp(line, key, kl)) {
         v = atol(line + kl);
         break;
      }
   }
   fclose(f);
   return v;
}

static void
memlog(const char *what)
{
   const long avail = meminfo_kb("/proc/meminfo", "MemAvailable:");
   const long rss = meminfo_kb("/proc/self/status", "VmRSS:");
   printf("MEM %s avail_kb=%ld rss_kb=%ld\n", what, avail, rss);
#ifdef __ANDROID__
   __android_log_print(ANDROID_LOG_INFO, "PanProbeTess",
                       "MEM %s avail_kb=%ld rss_kb=%ld", what, avail, rss);
#endif
}

/* Low-memory guard: below PT_TESS_MIN_AVAIL_KB (default 300000) of
 * MemAvailable the test stops and FAILs with LOWMEM, instead of being
 * killed by the low-memory killer together with the test harness. Checked
 * every 32 recorded draws and after every frame. */
static int lowmem;

static long
min_avail_kb(void)
{
   const char *e = getenv("PT_TESS_MIN_AVAIL_KB");
   return e ? atol(e) : 300000;
}

static int
check_lowmem(const char *where)
{
   if (lowmem)
      return 1;
   const long avail = meminfo_kb("/proc/meminfo", "MemAvailable:");
   if (avail >= 0 && avail < min_avail_kb()) {
      lowmem = 1;
      char what[128];
      snprintf(what, sizeof(what), "LOWMEM at %s", where);
      memlog(what);
      printf("LOWMEM %s avail_kb=%ld below %ld: stopping\n", where, avail,
             min_avail_kb());
   }
   return lowmem;
}

/* The harness has no teardown: destroy the device and instance of a
 * variant before the next one is created, so two devices' tessellation
 * memory is never resident at once. */
static void
teardown(struct dx7 *t, const char *icd)
{
   void *h = dlopen(icd, RTLD_NOW | RTLD_LOCAL);
   if (!h)
      return;
   PFN_vkGetInstanceProcAddr gipa =
      (PFN_vkGetInstanceProcAddr)dlsym(h, "vk_icdGetInstanceProcAddr");
   if (!gipa)
      return;
   PFN_vkDeviceWaitIdle wait_idle =
      (PFN_vkDeviceWaitIdle)gipa(t->inst, "vkDeviceWaitIdle");
   PFN_vkDestroyDevice destroy_dev =
      (PFN_vkDestroyDevice)gipa(t->inst, "vkDestroyDevice");
   PFN_vkDestroyInstance destroy_inst =
      (PFN_vkDestroyInstance)gipa(t->inst, "vkDestroyInstance");
   if (wait_idle)
      wait_idle(t->dev);
   if (destroy_dev)
      destroy_dev(t->dev, NULL);
   if (destroy_inst)
      destroy_inst(t->inst, NULL);
}

#define DRAWS 256
#define PATCHES 16
#define VERTS (PATCHES * 4)

static VkPhysicalDeviceFeatures want;

static void
device_hook(struct dx7 *t, VkDeviceCreateInfo *dci)
{
   memset(&want, 0, sizeof(want));
   want.tessellationShader = t->feats.tessellationShader;
   want.geometryShader = t->feats.geometryShader;
   dci->pEnabledFeatures = &want;
}

static VkPipeline
make_pipe(struct dx7 *t, VkPipelineLayout layout, int ref, int gs)
{
   struct dx7_pipe_desc d = {
      .vs = ref ? tp_vs_ref : tp_vs,
      .vs_size = ref ? sizeof(tp_vs_ref) : sizeof(tp_vs),
      .fs = tp_fs,
      .fs_size = sizeof(tp_fs),
      .gs = gs ? tp_gs : NULL,
      .gs_size = gs ? sizeof(tp_gs) : 0,
      .tcs = ref ? NULL : tp_tcs,
      .tcs_size = ref ? 0 : sizeof(tp_tcs),
      .tes = ref ? NULL : tp_tes,
      .tes_size = ref ? 0 : sizeof(tp_tes),
      .patch_control_points = 4,
      .topology = ref ? VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST
                      : VK_PRIMITIVE_TOPOLOGY_PATCH_LIST,
      .polygon_mode = VK_POLYGON_MODE_FILL,
      .cull_mode = VK_CULL_MODE_NONE,
   };
   VkPipelineLayout saved = t->layout;
   t->layout = layout;
   VkPipeline p = dx7_pipeline(t, &d);
   t->layout = saved;
   return p;
}

struct cfg {
   const char *name;
   int ref;
   float level;
   int mix;
};

static const struct cfg cfgs[] = {
   {"ref", 1, 0, 0},
   {"1", 0, 1, 0},
   {"4", 0, 4, 0},
   {"16", 0, 16, 0},
   {"mix", 0, 8, 1},
};
#define NCFG (sizeof(cfgs) / sizeof(cfgs[0]))

static void
record(struct dx7 *t, VkCommandBuffer cmd, VkPipeline pipe,
       VkPipelineLayout layout, VkBuffer vb, const struct cfg *c)
{
   VkCommandBufferBeginInfo bbi = {
      .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
   CK(vkResetCommandBuffer(cmd, 0), "ResetCmd");
   CK(vkBeginCommandBuffer(cmd, &bbi), "Begin");
   VkClearValue clear = {.color = {{0.0f, 0.0f, 1.0f, 1.0f}}};
   VkRenderPassBeginInfo rpbi = {.sType = VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO,
                                 .renderPass = t->rp,
                                 .framebuffer = t->fb,
                                 .renderArea = {{0, 0}, {RT_W, RT_H}},
                                 .clearValueCount = 1,
                                 .pClearValues = &clear};
   vkCmdBeginRenderPass(cmd, &rpbi, VK_SUBPASS_CONTENTS_INLINE);
   vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipe);
   VkDeviceSize off = 0;
   vkCmdBindVertexBuffers(cmd, 0, 1, &vb, &off);
   for (uint32_t i = 0; i < DRAWS; i++) {
      float pc[4] = {c->level, c->mix ? 1.0f : 0.0f,
                     0.01f * (float)((int)(i % 8) - 4),
                     0.01f * (float)((int)((i / 8) % 8) - 4)};
      vkCmdPushConstants(cmd, layout, VK_SHADER_STAGE_ALL_GRAPHICS, 0,
                         sizeof(pc), pc);
      /* ref: the 64 control points as 21 triangles. */
      vkCmdDraw(cmd, c->ref ? 63 : VERTS, 1, 0, 0);
      if ((i & 31) == 31 && check_lowmem("record"))
         break;
   }
   vkCmdEndRenderPass(cmd);
   VkImageMemoryBarrier bar = {.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,
                               .srcAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT,
                               .dstAccessMask = VK_ACCESS_TRANSFER_READ_BIT,
                               .oldLayout = VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                               .newLayout = VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                               .srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
                               .dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
                               .image = t->img,
                               .subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT,
                                                    0, 1, 0, 1}};
   vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,
                        VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0, NULL, 0, NULL, 1,
                        &bar);
   VkBufferImageCopy region = {.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT,
                                                    0, 0, 1},
                               .imageExtent = {RT_W, RT_H, 1}};
   vkCmdCopyImageToBuffer(cmd, t->img, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                          t->rbuf, 1, &region);
   CK(vkEndCommandBuffer(cmd), "End");
}

static double
now_ms(void)
{
   struct timespec ts;
   clock_gettime(CLOCK_MONOTONIC, &ts);
   return ts.tv_sec * 1e3 + ts.tv_nsec / 1e6;
}

static void
submit_wait(struct dx7 *t, VkCommandBuffer cmd)
{
   VkSubmitInfo si = {.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO,
                      .commandBufferCount = 1,
                      .pCommandBuffers = &cmd};
   CK(vkResetFences(t->dev, 1, &t->fence), "ResetFence");
   CK(vkQueueSubmit(t->queue, 1, &si, t->fence), "Submit");
   CK(vkWaitForFences(t->dev, 1, &t->fence, VK_TRUE, 30ull * 1000000000ull),
      "Wait");
}

static uint32_t
hash_px(const uint8_t *px)
{
   uint32_t h = 2166136261u;
   for (int i = 0; i < RT_W * RT_H * 4; i++)
      h = (h ^ px[i]) * 16777619u;
   return h;
}

/* Applies one variant's env list ("default" or "A=1,B=2"); undoes the
 * previous variant's names first. */
static char applied[512];

static void
apply_env(const char *variant)
{
   char buf[512];
   snprintf(buf, sizeof(buf), "%s", applied);
   for (char *s = strtok(buf, ","); s; s = strtok(NULL, ",")) {
      char *eq = strchr(s, '=');
      if (eq)
         *eq = 0;
      unsetenv(s);
   }
   applied[0] = 0;
   if (!strcmp(variant, "default"))
      return;
   snprintf(applied, sizeof(applied), "%s", variant);
   snprintf(buf, sizeof(buf), "%s", variant);
   for (char *s = strtok(buf, ","); s; s = strtok(NULL, ",")) {
      char *eq = strchr(s, '=');
      if (!eq)
         continue;
      *eq = 0;
      setenv(s, eq + 1, 1);
   }
}

#define MAX_VARIANTS 4

int
main(int argc, char **argv)
{
   if (argc < 2) {
      printf("usage: %s <icd>\n", argv[0]);
      return 2;
   }
   const char *ab = getenv("PT_TESS_AB");
   if (!ab)
      ab = "default;PANVK_TESS_FUSE=0,PANVK_TESS_SETUP_STEP=0,"
           "PANVK_TESS_ARENAS=1,PANVK_TESS_WINDING_INLINE=0";
   const char *ms_env = getenv("PT_TESS_MS");
   const double budget_ms = ms_env ? atof(ms_env) : 700.0;

   char abbuf[1024];
   snprintf(abbuf, sizeof(abbuf), "%s", ab);
   char *variants[MAX_VARIANTS];
   int nvar = 0;
   for (char *s = abbuf; s && nvar < MAX_VARIANTS;) {
      char *semi = strchr(s, ';');
      if (semi)
         *semi = 0;
      variants[nvar++] = s;
      s = semi ? semi + 1 : NULL;
   }

   const int quick = getenv("PT_QUICK") != NULL;
   if (quick) {
      nvar = 1;
      printf("QUICK tess_perf skipped: all variants but opt=%s, and gs=1 with "
             "L=16 and L=mix\n", variants[0]);
   }

   uint32_t hashes[MAX_VARIANTS][2][NCFG] = {{{0}}};
   int ran[2][NCFG] = {{0}};
   double headline = 0;
   int fails = 0;
   dx7_device_hook = device_hook;
   static struct ps_samples wall;
   void *icd = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
   PFN_vkGetInstanceProcAddr gipa =
      icd ? (PFN_vkGetInstanceProcAddr)dlsym(icd, "vk_icdGetInstanceProcAddr")
          : NULL;
   if (!gipa) {
      printf("FAIL dlopen %s\n", argv[1]);
      return 1;
   }

   for (int v = 0; v < nvar; v++) {
      apply_env(variants[v]);
      struct dx7 t;
      dx7_init(&t, argv[1], NULL);
      if (!t.feats.tessellationShader) {
         printf("SKIP tessellationShader not exposed\n");
         return 0;
      }
      printf("variant %d opt=%s device=%s gs=%d\n", v, variants[v],
             t.props.deviceName, t.feats.geometryShader);
      memlog("device");
      struct ps_gpu gpu;
      ps_gpu_init(&gpu, gipa, t.inst, t.phys, t.dev, t.queue);

      VkPushConstantRange pcr = {VK_SHADER_STAGE_ALL_GRAPHICS, 0, 16};
      VkPipelineLayoutCreateInfo plci = {
         .sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO,
         .pushConstantRangeCount = 1,
         .pPushConstantRanges = &pcr};
      VkPipelineLayout layout;
      CK(vkCreatePipelineLayout(t.dev, &plci, NULL, &layout), "Layout");

      /* 4x4 quad patches over [-0.9, 0.9]^2, corners TL TR BR BL. */
      float verts[VERTS][4];
      for (int p = 0; p < PATCHES; p++) {
         float x0 = -0.9f + 0.45f * (p % 4), y0 = -0.9f + 0.45f * (p / 4);
         float x1 = x0 + 0.45f, y1 = y0 + 0.45f;
         float c[4][2] = {{x0, y0}, {x1, y0}, {x1, y1}, {x0, y1}};
         for (int k = 0; k < 4; k++) {
            verts[p * 4 + k][0] = c[k][0];
            verts[p * 4 + k][1] = c[k][1];
            verts[p * 4 + k][2] = 0;
            verts[p * 4 + k][3] = 1;
         }
      }
      VkBuffer vb;
      VkDeviceMemory vbm;
      dx7_buffer(&t, sizeof(verts), VK_BUFFER_USAGE_VERTEX_BUFFER_BIT, verts,
                 &vb, &vbm);

      for (int gs = 0; gs < 2; gs++) {
         if (gs && !t.feats.geometryShader)
            continue;
         for (unsigned ci = 0; ci < NCFG; ci++) {
            const struct cfg *c = &cfgs[ci];
            if (gs && (c->ref || (quick && ci >= 3)))
               continue;
            VkPipeline pipe = make_pipe(&t, layout, c->ref, gs);
            record(&t, t.cmd, pipe, layout, vb, c);
            char tag[96];
            snprintf(tag, sizeof(tag), "recorded opt=%s gs=%d L=%s",
                     variants[v], gs, c->name);
            memlog(tag);

            submit_wait(&t, t.cmd); /* warm-up, and the checked image */
            memlog("first frame");
            if (check_lowmem("first frame")) {
               vkDestroyPipeline(t.dev, pipe, NULL);
               break;
            }
            hashes[v][gs][ci] = hash_px(t.px);
            submit_wait(&t, t.cmd);

            long frames = 0;
            wall.n = 0;
            const double cpu0 = ps_clock_ms(CLOCK_PROCESS_CPUTIME_ID);
            double start = now_ms(), el = 0;
            do {
               const double before = el;
               submit_wait(&t, t.cmd);
               frames++;
               el = now_ms() - start;
               ps_add(&wall, el - before);
            } while ((el < budget_ms || frames < (quick ? 1 : 3)) && !check_lowmem("frame"));

            const double cpu_ms =
               (ps_clock_ms(CLOCK_PROCESS_CPUTIME_ID) - cpu0) / frames;
            const double ms = el / frames;
            printf("BENCH tess_perf opt=%s gs=%d L=%s draws=%d patches=%d "
                   "ms=%.2f us_draw=%.1f frames=%ld hash=%08x\n",
                   variants[v], gs, c->name, DRAWS, DRAWS * PATCHES, ms,
                   ms * 1000.0 / DRAWS, frames, hashes[v][gs][ci]);
            const double gpu_ms = lowmem ? -1 : ps_gpu_ms(&gpu, t.cmd, 100);
            printf("SPLIT tess_perf opt=%s gs=%d L=%s", variants[v], gs, c->name);
            ps_print_split(&wall, cpu_ms, gpu_ms, lowmem ? "low_memory" : gpu.why);
            {
               char what[96];
               snprintf(what, sizeof(what), "opt=%s gs=%d L=%s", variants[v],
                        gs, c->name);
               memlog(what);
            }
            if (v == 0 && !gs && c->mix)
               headline = 1000.0 / ms;
            if (v == 0)
               ran[gs][ci] = 1;
            else if (ran[gs][ci] && hashes[v][gs][ci] != hashes[0][gs][ci]) {
               printf("MISMATCH opt=%s gs=%d L=%s hash=%08x vs %08x\n",
                      variants[v], gs, c->name, hashes[v][gs][ci],
                      hashes[0][gs][ci]);
               fails++;
            }
            vkDestroyPipeline(t.dev, pipe, NULL);
         }
         if (lowmem)
            break;
         /* The TES colour depends on the level and the domain points, so
          * L=1, 4 and 16 must give three different images. Equal hashes
          * mean the level was not applied (cfgs[1..3]). */
         for (unsigned ci = 2; ci <= (quick && gs ? 2 : 3); ci++) {
            if (hashes[v][gs][ci] == hashes[v][gs][ci - 1]) {
               printf("LEVEL_IGNORED opt=%s gs=%d L=%s hash=%08x equals "
                      "L=%s\n",
                      variants[v], gs, cfgs[ci].name, hashes[v][gs][ci],
                      cfgs[ci - 1].name);
               fails++;
            }
         }
      }
      teardown(&t, argv[1]);
      memlog("teardown");
      if (lowmem)
         break;
   }

   if (lowmem) {
      printf("FAIL LOWMEM: MemAvailable fell below %ld kB, tess_perf "
             "stopped before the low-memory killer\n", min_avail_kb());
      fails++;
   }

   if (headline > 0)
      printf("FPS %.1f (opt=%s gs=0 L=mix frame)\n", headline, variants[0]);
   printf("TESS_PERF_FAILS=%d\n", fails);
   printf("%s tess_perf\n", fails ? "FAIL" : "PASS");
   return fails ? 1 : 0;
}
