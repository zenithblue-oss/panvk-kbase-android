/* DX6 BC1-BC7 device test. Direct ICD load. GPU upload/copy/blit/sample,
 * host readback only. Dumps inputs and sampled texels to OUTDIR for
 * bc_verify.py (host reference decode). */
#include <dlfcn.h>
#include <execinfo.h>
#include <signal.h>
#include <stdint.h>
#include <unistd.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#define VK_NO_PROTOTYPES
#include <vulkan/vulkan.h>
#include "bc_fetch.comp.spv.h"
#include "../../../bc-host/pics.h"

typedef PFN_vkVoidFunction (*icd_gipa_fn)(VkInstance, const char *);

#define CK(expr, what)                                                         \
   do {                                                                        \
      VkResult _r = (expr);                                                    \
      if (_r != VK_SUCCESS) {                                                  \
         printf("FAIL %s r=%d line=%d\n", what, _r, __LINE__);                 \
         exit(1);                                                              \
      }                                                                        \
   } while (0)

#define IW 20
#define IH 12
#define MIPS 2
#define LAYERS 2
/* texels sampled per image: (20*12 + 10*6) * 2 layers */
#define TEXELS 600

static const struct {
   VkFormat f;
   const char *name;
} fmts[] = {
   {VK_FORMAT_BC1_RGB_UNORM_BLOCK, "BC1_RGB_UNORM"},
   {VK_FORMAT_BC1_RGB_SRGB_BLOCK, "BC1_RGB_SRGB"},
   {VK_FORMAT_BC1_RGBA_UNORM_BLOCK, "BC1_RGBA_UNORM"},
   {VK_FORMAT_BC1_RGBA_SRGB_BLOCK, "BC1_RGBA_SRGB"},
   {VK_FORMAT_BC2_UNORM_BLOCK, "BC2_UNORM"},
   {VK_FORMAT_BC2_SRGB_BLOCK, "BC2_SRGB"},
   {VK_FORMAT_BC3_UNORM_BLOCK, "BC3_UNORM"},
   {VK_FORMAT_BC3_SRGB_BLOCK, "BC3_SRGB"},
   {VK_FORMAT_BC4_UNORM_BLOCK, "BC4_UNORM"},
   {VK_FORMAT_BC4_SNORM_BLOCK, "BC4_SNORM"},
   {VK_FORMAT_BC5_UNORM_BLOCK, "BC5_UNORM"},
   {VK_FORMAT_BC5_SNORM_BLOCK, "BC5_SNORM"},
   {VK_FORMAT_BC6H_UFLOAT_BLOCK, "BC6H_UFLOAT"},
   {VK_FORMAT_BC6H_SFLOAT_BLOCK, "BC6H_SFLOAT"},
   {VK_FORMAT_BC7_UNORM_BLOCK, "BC7_UNORM"},
   {VK_FORMAT_BC7_SRGB_BLOCK, "BC7_SRGB"},
};

static icd_gipa_fn gipa;
static VkInstance inst;
static VkDevice dev;
static uint32_t host_mi, dev_mi;

#define PFN(name) static PFN_vk##name vk##name;
#define DEV_FUNCS(X)                                                           \
   X(CreateBuffer) X(GetBufferMemoryRequirements) X(AllocateMemory)            \
   X(BindBufferMemory) X(MapMemory) X(CreateImage)                             \
   X(GetImageMemoryRequirements) X(BindImageMemory) X(CreateImageView)         \
   X(CreateShaderModule) X(CreatePipelineLayout) X(CreateComputePipelines)     \
   X(CreateDescriptorSetLayout) X(CreateDescriptorPool)                        \
   X(AllocateDescriptorSets) X(UpdateDescriptorSets) X(CreateSampler)          \
   X(CreateCommandPool) X(AllocateCommandBuffers) X(BeginCommandBuffer)        \
   X(EndCommandBuffer) X(CmdBindPipeline) X(CmdBindDescriptorSets)             \
   X(CmdPushConstants) X(CmdDispatch) X(CmdPipelineBarrier)                    \
   X(CmdCopyBufferToImage) X(CmdCopyImageToBuffer) X(CmdCopyImage)             \
   X(CmdBlitImage) X(CreateFence) X(QueueSubmit) X(WaitForFences)              \
   X(ResetFences) X(ResetCommandBuffer) X(GetDeviceQueue)                      \
   X(DestroyImage) X(DestroyImageView) X(FreeMemory) X(DestroyBuffer)          \
   X(ResetDescriptorPool)
DEV_FUNCS(PFN)

static uint32_t rng;
static uint32_t
lcg(void)
{
   rng = rng * 1664525u + 1013904223u;
   return rng >> 8;
}

struct buf {
   VkBuffer b;
   VkDeviceMemory m;
   void *p;
};

static struct buf
mkbuf(VkDeviceSize size, VkBufferUsageFlags usage)
{
   struct buf r;
   VkBufferCreateInfo ci = {.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO,
                            .size = size,
                            .usage = usage};
   CK(vkCreateBuffer(dev, &ci, NULL, &r.b), "CreateBuffer");
   VkMemoryRequirements mr;
   vkGetBufferMemoryRequirements(dev, r.b, &mr);
   VkMemoryAllocateInfo ai = {.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,
                              .allocationSize = mr.size,
                              .memoryTypeIndex = host_mi};
   CK(vkAllocateMemory(dev, &ai, NULL, &r.m), "AllocBuf");
   CK(vkBindBufferMemory(dev, r.b, r.m, 0), "BindBuf");
   CK(vkMapMemory(dev, r.m, 0, VK_WHOLE_SIZE, 0, &r.p), "MapBuf");
   memset(r.p, 0, size);
   return r;
}

struct img {
   VkImage i;
   VkDeviceMemory m;
};

static struct img
mkimg(VkFormat f, uint32_t w, uint32_t h, uint32_t mips, uint32_t layers,
      VkImageUsageFlags usage)
{
   struct img r;
   VkImageCreateInfo ci = {.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO,
                           .imageType = VK_IMAGE_TYPE_2D,
                           .format = f,
                           .extent = {w, h, 1},
                           .mipLevels = mips,
                           .arrayLayers = layers,
                           .samples = VK_SAMPLE_COUNT_1_BIT,
                           .tiling = VK_IMAGE_TILING_OPTIMAL,
                           .usage = usage,
                           .initialLayout = VK_IMAGE_LAYOUT_UNDEFINED};
   CK(vkCreateImage(dev, &ci, NULL, &r.i), "CreateImage");
   VkMemoryRequirements mr;
   vkGetImageMemoryRequirements(dev, r.i, &mr);
   VkMemoryAllocateInfo ai = {.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,
                              .allocationSize = mr.size,
                              .memoryTypeIndex = dev_mi};
   CK(vkAllocateMemory(dev, &ai, NULL, &r.m), "AllocImg");
   CK(vkBindImageMemory(dev, r.i, r.m, 0), "BindImg");
   return r;
}

static void
barrier(VkCommandBuffer cb, VkImage *imgs, uint32_t n, VkImageLayout from)
{
   VkImageMemoryBarrier ib[4];
   for (uint32_t i = 0; i < n; i++) {
      ib[i] = (VkImageMemoryBarrier){
         .sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,
         .srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT,
         .dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT,
         .oldLayout = from,
         .newLayout = VK_IMAGE_LAYOUT_GENERAL,
         .srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
         .dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
         .image = imgs[i],
         .subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0,
                              VK_REMAINING_MIP_LEVELS, 0,
                              VK_REMAINING_ARRAY_LAYERS},
      };
   }
   VkMemoryBarrier mb = {.sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER,
                         .srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT,
                         .dstAccessMask = VK_ACCESS_MEMORY_READ_BIT |
                                          VK_ACCESS_MEMORY_WRITE_BIT};
   vkCmdPipelineBarrier(cb, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                        VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 1, &mb, 0, NULL,
                        n, ib);
}

static int
dump(const char *dir, const char *name, const char *ext, const void *p,
     size_t size)
{
   char path[512];
   snprintf(path, sizeof(path), "%s/%s.%s", dir, name, ext);
   FILE *f = fopen(path, "wb");
   if (!f)
      return 0;
   fwrite(p, 1, size, f);
   fclose(f);
   return 1;
}

static void
on_segv(int sig)
{
   void *bt[32];
   int n = backtrace(bt, 32);
   printf("CRASH signal=%d\n", sig);
   backtrace_symbols_fd(bt, n, 1);
   _exit(139);
}

/* ---- bc_decode <icd> <outdir> paths|order ----
 * paths: copies, readback and aliasing of BC1-BC5 images with a picture in
 * them. Copies between images of one format must keep every sampled bit. A
 * readback may be inexact (PANVK_BC_RAW=lazy), its loss is printed and
 * limited.
 * order: a copy and an upload into one image, submitted in another order than
 * recorded.
 * pairs: copies between images of two BC formats with the same block size.
 * store: a readback while an upload to the same image is recorded, but not
 * submitted. For a driver that moves idle blocks to a file. */
#define PW 508u /* 127x95 blocks: over 64 KiB in every format, odd levels */
#define PH 380u
#define PMIPS 9 /* down to 1x1 */
#define MIN_DB 30.0

struct tex {
   VkImage i;
   VkDeviceMemory m;
   VkFormat f;
   uint32_t w, h, mips, layers;
};

struct ctx {
   VkQueue q;
   VkCommandPool pool;
   VkCommandBuffer cb;
   VkFence fence;
   VkPipeline pipe;
   VkPipelineLayout pl;
   VkDescriptorSetLayout dsl;
   VkDescriptorPool dp;
   VkSampler smp;
   struct buf out;
};

static uint32_t
max1(uint32_t v)
{
   return v ? v : 1;
}

static uint32_t
blk_B(VkFormat f)
{
   return f <= VK_FORMAT_BC1_RGBA_SRGB_BLOCK || f == VK_FORMAT_BC4_UNORM_BLOCK ||
                f == VK_FORMAT_BC4_SNORM_BLOCK ? 8 : 16;
}

static void
rec(struct ctx *c)
{
   VkCommandBufferBeginInfo bi = {
      .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
   CK(vkResetCommandBuffer(c->cb, 0), "ResetCB");
   CK(vkBeginCommandBuffer(c->cb, &bi), "Begin");
   barrier(c->cb, NULL, 0, VK_IMAGE_LAYOUT_GENERAL);
}

static void
end(struct ctx *c)
{
   VkMemoryBarrier hb = {.sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER,
                         .srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT,
                         .dstAccessMask = VK_ACCESS_HOST_READ_BIT};
   vkCmdPipelineBarrier(c->cb, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                        VK_PIPELINE_STAGE_HOST_BIT, 0, 1, &hb, 0, NULL, 0, NULL);
   CK(vkEndCommandBuffer(c->cb), "End");
}

static void
submit(struct ctx *c, VkCommandBuffer cb)
{
   VkSubmitInfo si = {.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO,
                      .commandBufferCount = 1,
                      .pCommandBuffers = &cb};
   CK(vkResetFences(dev, 1, &c->fence), "ResetFence");
   CK(vkQueueSubmit(c->q, 1, &si, c->fence), "Submit");
   CK(vkWaitForFences(dev, 1, &c->fence, VK_TRUE, 10000000000ull), "Wait");
}

static void
run(struct ctx *c)
{
   end(c);
   submit(c, c->cb);
}

/* An image in GENERAL layout, on the memory of 'on' if that is set. */
static struct tex
mktex(struct ctx *c, VkFormat f, uint32_t w, uint32_t h, uint32_t mips,
      uint32_t layers, VkImageCreateFlags flags, VkImageUsageFlags usage,
      const struct tex *on, uint32_t *size)
{
   struct tex t = {.f = f, .w = w, .h = h, .mips = mips, .layers = layers};
   VkImageCreateInfo ci = {.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO,
                           .flags = flags,
                           .imageType = VK_IMAGE_TYPE_2D,
                           .format = f,
                           .extent = {w, h, 1},
                           .mipLevels = mips,
                           .arrayLayers = layers,
                           .samples = VK_SAMPLE_COUNT_1_BIT,
                           .tiling = VK_IMAGE_TILING_OPTIMAL,
                           .usage = usage,
                           .initialLayout = VK_IMAGE_LAYOUT_UNDEFINED};
   CK(vkCreateImage(dev, &ci, NULL, &t.i), "CreateTex");
   VkMemoryRequirements mr;
   vkGetImageMemoryRequirements(dev, t.i, &mr);
   if (size)
      *size = mr.size;
   if (!on) {
      VkMemoryAllocateInfo ai = {
         .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,
         .allocationSize = mr.size,
         .memoryTypeIndex = dev_mi};
      CK(vkAllocateMemory(dev, &ai, NULL, &t.m), "AllocTex");
   }
   CK(vkBindImageMemory(dev, t.i, on ? on->m : t.m, 0), "BindTex");
   rec(c);
   barrier(c->cb, &t.i, 1, VK_IMAGE_LAYOUT_UNDEFINED);
   run(c);
   return t;
}

static void
rmtex(struct tex *t)
{
   vkDestroyImage(dev, t->i, NULL);
   vkFreeMemory(dev, t->m, NULL);
}

static void
rmbuf(struct buf *b)
{
   vkDestroyBuffer(dev, b->b, NULL);
   vkFreeMemory(dev, b->m, NULL);
}

/* Tightly packed regions, one per level with all layers; returns the bytes. */
static uint32_t
regions(const struct tex *t, VkBufferImageCopy *r)
{
   uint32_t off = 0;
   for (uint32_t l = 0; l < t->mips; l++) {
      const uint32_t w = max1(t->w >> l), h = max1(t->h >> l);
      r[l] = (VkBufferImageCopy){
         .bufferOffset = off,
         .imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, l, 0, t->layers},
         .imageExtent = {w, h, 1}};
      off += ((w + 3) / 4) * ((h + 3) / 4) * blk_B(t->f) * t->layers;
   }
   return off;
}

static void
cmd_upload(VkCommandBuffer cb, const struct buf *b, const struct tex *t)
{
   VkBufferImageCopy r[PMIPS];
   regions(t, r);
   vkCmdCopyBufferToImage(cb, b->b, t->i, VK_IMAGE_LAYOUT_GENERAL, t->mips, r);
}

static void
cmd_readback(VkCommandBuffer cb, const struct tex *t, const struct buf *b)
{
   VkBufferImageCopy r[PMIPS];
   regions(t, r);
   vkCmdCopyImageToBuffer(cb, t->i, VK_IMAGE_LAYOUT_GENERAL, b->b, t->mips, r);
}

/* All levels of dst from src, whose level 'first' has the size of dst. */
static void
cmd_copy(VkCommandBuffer cb, const struct tex *src, uint32_t first,
         const struct tex *dst)
{
   VkImageCopy r[PMIPS];
   for (uint32_t l = 0; l < dst->mips; l++)
      r[l] = (VkImageCopy){
         .srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, l + first, 0, dst->layers},
         .dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, l, 0, dst->layers},
         .extent = {max1(dst->w >> l), max1(dst->h >> l), 1}};
   vkCmdCopyImage(cb, src->i, VK_IMAGE_LAYOUT_GENERAL, dst->i,
                  VK_IMAGE_LAYOUT_GENERAL, dst->mips, r);
}

#define DO(c, cmd)                                                             \
   do {                                                                        \
      rec(c);                                                                  \
      cmd;                                                                     \
      run(c);                                                                  \
   } while (0)

/* Texels before a level (and all of them for level t->mips). */
static uint32_t
texel_off(const struct tex *t, uint32_t level)
{
   uint32_t n = 0;
   for (uint32_t l = 0; l < level; l++)
      n += max1(t->w >> l) * max1(t->h >> l) * t->layers;
   return n;
}

/* RGBA float texels of all levels and layers. */
static float *
texels(struct ctx *c, const struct tex *t)
{
   VkImageViewCreateInfo vci = {
      .sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO,
      .image = t->i,
      .viewType = VK_IMAGE_VIEW_TYPE_2D_ARRAY,
      .format = t->f,
      .subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, t->mips, 0, t->layers}};
   VkImageView v;
   CK(vkCreateImageView(dev, &vci, NULL, &v), "View");
   VkDescriptorSetAllocateInfo ai = {
      .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO,
      .descriptorPool = c->dp,
      .descriptorSetCount = 1,
      .pSetLayouts = &c->dsl};
   VkDescriptorSet ds;
   CK(vkResetDescriptorPool(dev, c->dp, 0), "ResetDP");
   CK(vkAllocateDescriptorSets(dev, &ai, &ds), "DS");
   VkDescriptorImageInfo ii = {c->smp, v, VK_IMAGE_LAYOUT_GENERAL};
   VkDescriptorBufferInfo bi = {c->out.b, 0, VK_WHOLE_SIZE};
   VkWriteDescriptorSet wr[2] = {
      {.sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET,
       .dstSet = ds,
       .dstBinding = 0,
       .descriptorCount = 1,
       .descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,
       .pImageInfo = &ii},
      {.sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET,
       .dstSet = ds,
       .dstBinding = 1,
       .descriptorCount = 1,
       .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
       .pBufferInfo = &bi}};
   vkUpdateDescriptorSets(dev, 2, wr, 0, NULL);
   rec(c);
   vkCmdBindPipeline(c->cb, VK_PIPELINE_BIND_POINT_COMPUTE, c->pipe);
   vkCmdBindDescriptorSets(c->cb, VK_PIPELINE_BIND_POINT_COMPUTE, c->pl, 0, 1,
                           &ds, 0, NULL);
   for (uint32_t l = 0; l < t->mips; l++) {
      const uint32_t w = max1(t->w >> l), h = max1(t->h >> l);
      for (uint32_t y = 0; y < t->layers; y++) {
         int32_t pc[5] = {l, y, w, h, texel_off(t, l) + y * w * h};
         vkCmdPushConstants(c->cb, c->pl, VK_SHADER_STAGE_COMPUTE_BIT, 0, 20, pc);
         vkCmdDispatch(c->cb, (w + 7) / 8, (h + 7) / 8, 1);
      }
   }
   run(c);
   vkDestroyImageView(dev, v, NULL);
   const size_t size = texel_off(t, t->mips) * 16;
   float *r = malloc(size);
   memcpy(r, c->out.p, size);
   return r;
}

/* PSNR of n texels over the channels that the format has. */
static double
psnr(const float *a, const float *b, uint32_t n, VkFormat f)
{
   const int nc = f >= VK_FORMAT_BC7_UNORM_BLOCK        ? 4
                  : f >= VK_FORMAT_BC6H_UFLOAT_BLOCK    ? 3
                  : f >= VK_FORMAT_BC5_UNORM_BLOCK      ? 2
                  : f >= VK_FORMAT_BC4_UNORM_BLOCK      ? 1
                  : f >= VK_FORMAT_BC1_RGBA_UNORM_BLOCK ? 4
                                                        : 3;
   const int snorm =
      f == VK_FORMAT_BC4_SNORM_BLOCK || f == VK_FORMAT_BC5_SNORM_BLOCK;
   double sq = 0;
   for (uint32_t i = 0; i < n * 4; i++) {
      if ((int)(i % 4) < nc) {
         const double e = (a[i] - b[i]) / (snorm ? 2 : 1);
         sq += e * e;
      }
   }
   return sq ? 10 * log10((double)n * nc / sq) : INFINITY;
}

/* Largest and mean difference of a channel, in steps of 1/255 (SNORM: 1/127). */
static double
max_diff(const float *a, const float *b, uint32_t n, VkFormat f, double *mean)
{
   const int nc = f == VK_FORMAT_BC4_UNORM_BLOCK || f == VK_FORMAT_BC4_SNORM_BLOCK
                     ? 1
                  : f == VK_FORMAT_BC5_UNORM_BLOCK || f == VK_FORMAT_BC5_SNORM_BLOCK
                     ? 2
                     : 4;
   const int scale =
      f == VK_FORMAT_BC4_SNORM_BLOCK || f == VK_FORMAT_BC5_SNORM_BLOCK ? 127
                                                                       : 255;
   double m = 0, sum = 0;
   for (uint32_t i = 0; i < n * 4; i++)
      if ((int)(i % 4) < nc) {
         m = fmax(m, fabs(a[i] - b[i]));
         sum += fabs(a[i] - b[i]);
      }
   *mean = sum / n / nc * scale;
   return m * scale;
}

/* One BC7 block of mode 6: the corners of the colour box as ends. */
static void
bc7_enc(int ch[4][16], uint32_t *w)
{
   int e[2][4], len = 0, pos = 0;
   uint32_t idx[16];
#define PUT(v, n)                                                              \
   for (int b_ = 0; b_ < (n); b_++, pos++)                                     \
      w[pos / 32] |= (((uint32_t)(v) >> b_) & 1u) << (pos % 32)
   for (int k = 0; k < 4; k++) {
      e[0][k] = 255;
      e[1][k] = 0;
      for (int t = 0; t < 16; t++) {
         e[0][k] = ch[k][t] < e[0][k] ? ch[k][t] : e[0][k];
         e[1][k] = ch[k][t] > e[1][k] ? ch[k][t] : e[1][k];
      }
      len += (e[1][k] - e[0][k]) * (e[1][k] - e[0][k]);
   }
   for (int t = 0; t < 16; t++) {
      int dot = 0;
      for (int k = 0; k < 4; k++)
         dot += (ch[k][t] - e[0][k]) * (e[1][k] - e[0][k]);
      idx[t] = len ? (dot * 15 + len / 2) / len : 0;
   }
   /* The top bit of the first index is not stored. */
   const int swap = idx[0] > 7;
   w[0] = w[1] = w[2] = w[3] = 0;
   PUT(0x40, 7);
   for (int k = 0; k < 4; k++) {
      PUT(e[swap][k] >> 1, 7);
      PUT(e[!swap][k] >> 1, 7);
   }
   PUT(0, 1);
   PUT(0, 1);
   for (int t = 0; t < 16; t++)
      PUT(swap ? 15 - idx[t] : idx[t], t ? 4 : 3);
#undef PUT
}

/* Blocks of a picture in the layout of regions(). BC6H gets those of BC3: any
 * bits will do, its copies must be exact. */
static void
picture(const struct tex *im, int kind, uint32_t *w)
{
   const VkFormat f = im->f;
   const uint32_t flip =
      f == VK_FORMAT_BC4_SNORM_BLOCK || f == VK_FORMAT_BC5_SNORM_BLOCK ? 0x8080
                                                                       : 0;
   for (uint32_t l = 0; l < im->mips; l++) {
      const uint32_t bw = (max1(im->w >> l) + 3) / 4;
      const uint32_t bh = (max1(im->h >> l) + 3) / 4;
      for (uint32_t b = 0; b < bw * bh * im->layers; b++) {
         const uint32_t bx = b % bw, by = b / bw % bh, layer = b / bw / bh;
         int rgb[16][3], ch[4][16];
         for (int t = 0; t < 16; t++)
            for (int k = 0; k < 4; k++) {
               ch[k][t] = pic(kind == 4 ? 3 : kind,
                              ((bx * 4 + t % 4) << l) + layer * 1000,
                              (by * 4 + t / 4) << l, k);
               if (kind == 4) /* within 6 steps of the middle */
                  ch[k][t] = 128 + (ch[k][t] - 128) * 6 / 100;
               if (k < 3)
                  rgb[t][k] = ch[k][t];
            }
         if (f >= VK_FORMAT_BC7_UNORM_BLOCK) {
            bc7_enc(ch, w);
            w += 4;
            continue;
         }
         if (f >= VK_FORMAT_BC4_UNORM_BLOCK && f <= VK_FORMAT_BC5_SNORM_BLOCK) {
            for (int k = 0; k < (f >= VK_FORMAT_BC5_UNORM_BLOCK ? 2 : 1); k++) {
               bc4_enc(ch[k], w, w + 1);
               *w ^= flip;
               w += 2;
            }
            continue;
         }
         if (f >= VK_FORMAT_BC3_UNORM_BLOCK) {
            bc4_enc(ch[3], w, w + 1);
            w += 2;
         } else if (f >= VK_FORMAT_BC2_UNORM_BLOCK) {
            w[0] = w[1] = 0;
            for (int t = 0; t < 16; t++)
               w[t / 8] |= (uint32_t)(ch[3][t] / 17) << (t % 8 * 4);
            w += 2;
         }
         bc1_enc(rgb, w, w + 1);
         w += 2;
      }
   }
}

/* 13x11 blocks of src, level 0, layer 0 at (20, 12), into the last layer of
 * dst at (36, 28); the same with their texels a and b. */
static void
cmd_part(VkCommandBuffer cb, const struct tex *src, const struct tex *dst,
         const float *a, float *b)
{
   const VkImageCopy r = {
      .srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1},
      .srcOffset = {20, 12, 0},
      .dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, dst->layers - 1, 1},
      .dstOffset = {36, 28, 0},
      .extent = {52, 44, 1}};
   vkCmdCopyImage(cb, src->i, VK_IMAGE_LAYOUT_GENERAL, dst->i,
                  VK_IMAGE_LAYOUT_GENERAL, 1, &r);
   for (uint32_t y = 0; y < 44; y++)
      memcpy(b + 4 * ((dst->layers - 1) * dst->w * dst->h +
                      (28 + y) * dst->w + 36),
             a + 4 * ((12 + y) * src->w + 20), 52 * 16);
}

/* Just what an application sets between two copies. */
static void
copy_barrier(VkCommandBuffer cb)
{
   VkMemoryBarrier mb = {.sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER,
                         .srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT,
                         .dstAccessMask = VK_ACCESS_TRANSFER_READ_BIT |
                                          VK_ACCESS_TRANSFER_WRITE_BIT};
   vkCmdPipelineBarrier(cb, VK_PIPELINE_STAGE_TRANSFER_BIT,
                        VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 1, &mb, 0, NULL, 0,
                        NULL);
}

/* The texels of blocks that were read back from an image like t. */
static float *
decoded(struct ctx *c, const struct buf *blocks, const struct tex *t)
{
   struct tex p = mktex(c, t->f, t->w, t->h, t->mips, t->layers, 0,
                        VK_IMAGE_USAGE_SAMPLED_BIT |
                           VK_IMAGE_USAGE_TRANSFER_DST_BIT,
                        NULL, NULL);
   DO(c, cmd_upload(c->cb, blocks, &p));
   float *r = texels(c, &p);
   rmtex(&p);
   return r;
}

#define PASS(x) ((x) ? "PASS" : "FAIL")
#define USAGE                                                                  \
   (VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT |             \
    VK_IMAGE_USAGE_TRANSFER_SRC_BIT)

static int
paths_format(struct ctx *c, VkFormat f, const char *name)
{
   uint32_t size, alias_size;
   /* x: the picture. y, z: copies. n: a copy that cannot be read back. m: its
    * level 0 is level 1 of x. v: a view of its blocks as texels is allowed.
    * t: one 32 bit texel per block. a0, a1: two images on one memory. */
   struct tex x = mktex(c, f, PW, PH, PMIPS, 2, 0, USAGE, NULL, &size);
   struct tex y = mktex(c, f, PW, PH, PMIPS, 2, 0, USAGE, NULL, NULL);
   struct tex z = mktex(c, f, PW, PH, PMIPS, 2, 0, USAGE, NULL, NULL);
   struct tex n = mktex(c, f, PW, PH, PMIPS, 2, 0,
                        USAGE & ~VK_IMAGE_USAGE_TRANSFER_SRC_BIT, NULL, NULL);
   struct tex m = mktex(c, f, PW / 2, PH / 2, PMIPS - 1, 2, 0, USAGE, NULL, NULL);
   struct tex v = mktex(c, f, PW, PH, PMIPS, 2,
                        VK_IMAGE_CREATE_MUTABLE_FORMAT_BIT |
                           VK_IMAGE_CREATE_BLOCK_TEXEL_VIEW_COMPATIBLE_BIT,
                        USAGE, NULL, NULL);
   struct tex t = mktex(c, blk_B(f) == 8 ? VK_FORMAT_R32G32_UINT
                                         : VK_FORMAT_R32G32B32A32_UINT,
                        (PW + 3) / 4, (PH + 3) / 4, 1, 1, 0, USAGE, NULL, NULL);
   struct tex a0 = mktex(c, f, PW, PH, PMIPS, 2, VK_IMAGE_CREATE_ALIAS_BIT,
                         USAGE, NULL, &alias_size);
   struct tex a1 = mktex(c, f, PW, PH, PMIPS, 2, VK_IMAGE_CREATE_ALIAS_BIT,
                         USAGE, &a0, NULL);
   VkBufferImageCopy lv[PMIPS];
   const uint32_t bytes = regions(&x, lv);
   const uint32_t bytes0 = lv[1].bufferOffset / 2; /* level 0, layer 0 */
   const uint32_t all = texel_off(&x, PMIPS);
   const size_t all_B = all * 16, one_B = PW * PH * 16;
   struct buf in = mkbuf(bytes, VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
   struct buf in2 = mkbuf(bytes, VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
   struct buf back = mkbuf(bytes, VK_BUFFER_USAGE_TRANSFER_SRC_BIT |
                                     VK_BUFFER_USAGE_TRANSFER_DST_BIT);
   uint8_t *blocks = malloc(bytes);
   int fails = 0;

   picture(&x, 0, in.p);
   picture(&x, 2, in2.p);
   DO(c, cmd_upload(c->cb, &in, &x));
   float *xt = texels(c, &x);

   /* Whole copies from image to image, three in a row. */
   struct tex *const row[] = {&x, &y, &z, &n};
   int chain = 1;
   for (int k = 1; k < 4; k++) {
      DO(c, cmd_copy(c->cb, row[k - 1], 0, row[k]));
      float *p = texels(c, row[k]);
      chain &= !memcmp(p, xt, all_B);
      free(p);
   }

   /* A streaming system moves the smaller levels into a smaller texture. */
   DO(c, cmd_copy(c->cb, &x, 1, &m));
   float *mt = texels(c, &m);
   const int move = !memcmp(mt, xt + 4 * texel_off(&x, 1),
                            texel_off(&m, m.mips) * 16);

   /* A part of x over another picture. */
   DO(c, cmd_upload(c->cb, &in2, &y));
   float *yt = texels(c, &y);
   DO(c, cmd_part(c->cb, &x, &y, xt, yt));
   float *pt = texels(c, &y);
   const int part = !memcmp(pt, yt, all_B);

   /* Blocks from a 32 bit image into a BC image: must be as uploaded. */
   const VkBufferImageCopy tr = {
      .imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1},
      .imageExtent = {t.w, t.h, 1}};
   VkImageCopy tc = {.srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1},
                     .dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1},
                     .extent = {t.w, t.h, 1}};
   DO(c, vkCmdCopyBufferToImage(c->cb, in.b, t.i, VK_IMAGE_LAYOUT_GENERAL, 1,
                                &tr));
   DO(c, cmd_upload(c->cb, &in2, &z));
   DO(c, vkCmdCopyImage(c->cb, t.i, VK_IMAGE_LAYOUT_GENERAL, z.i,
                        VK_IMAGE_LAYOUT_GENERAL, 1, &tc));
   float *zt = texels(c, &z);
   const int from = !memcmp(zt, xt, one_B);

   /* And back: the same blocks as a copy to a buffer gives. */
   tc.extent = (VkExtent3D){PW, PH, 1};
   DO(c, vkCmdCopyImage(c->cb, x.i, VK_IMAGE_LAYOUT_GENERAL, t.i,
                        VK_IMAGE_LAYOUT_GENERAL, 1, &tc));
   DO(c, vkCmdCopyImageToBuffer(c->cb, t.i, VK_IMAGE_LAYOUT_GENERAL, back.b, 1,
                                &tr));
   memcpy(blocks, back.p, bytes0);
   DO(c, cmd_readback(c->cb, &x, &back));
   const int to = !memcmp(blocks, back.p, bytes0);
   const int exact = !memcmp(in.p, back.p, bytes);

   /* To an image off the small path and back. */
   DO(c, cmd_copy(c->cb, &x, 0, &v));
   float *vt = texels(c, &v);
   const double v_db = psnr(xt, vt, all, f);
   DO(c, cmd_upload(c->cb, &in2, &z));
   DO(c, cmd_copy(c->cb, &v, 0, &z));
   float *wt = texels(c, &z);
   const double w_db = psnr(xt, wt, all, f);
   const int view = v_db >= MIN_DB && w_db >= MIN_DB;

   /* The small levels into q, below 64 KiB, then a part of x at an offset in
    * its last layer. Then x to q to q2 and to a buffer in one command buffer. */
   struct tex q = mktex(c, f, PW / 4, PH / 4, PMIPS - 2, 2, 0, USAGE, NULL, NULL);
   struct tex q2 = mktex(c, f, PW / 4, PH / 4, PMIPS - 2, 2, 0, USAGE, NULL, NULL);
   const uint32_t q_all = texel_off(&q, q.mips);
   float *qw = malloc(q_all * 16);
   double q_db[3];
   int q_ok = 1;
   memcpy(qw, xt + 4 * texel_off(&x, 2), q_all * 16);
   for (int k = 0; k < 3; k++) {
      struct tex *t2 = k == 2 ? &q2 : &q;
      rec(c);
      if (k == 0) {
         cmd_copy(c->cb, &x, 2, &q);
      } else if (k == 1) {
         cmd_part(c->cb, &x, &q, xt, qw);
      } else {
         cmd_copy(c->cb, &x, 2, &q);
         copy_barrier(c->cb);
         cmd_copy(c->cb, &q, 0, &q2);
         memcpy(qw, xt + 4 * texel_off(&x, 2), q_all * 16);
      }
      copy_barrier(c->cb);
      cmd_readback(c->cb, t2, &back);
      run(c);
      float *qb = decoded(c, &back, t2), *qt = texels(c, t2);
      q_db[k] = psnr(qw, qb, q_all, f);
      q_ok &= !memcmp(qw, qt, q_all * 16) && q_db[k] >= MIN_DB;
      free(qb);
      free(qt);
   }
   free(qw);
   rmtex(&q);
   rmtex(&q2);
   DO(c, cmd_readback(c->cb, &x, &back));

   /* Loss after 1 to 4 readbacks, each uploaded again. */
   double g_db[4];
   for (int g = 0; g < 4; g++) {
      DO(c, cmd_upload(c->cb, &back, &z));
      float *p = texels(c, &z);
      g_db[g] = psnr(xt, p, all, f);
      free(p);
      DO(c, cmd_readback(c->cb, &z, &back));
   }
   printf("PATH %s size=%u chain=%s move=%s part=%s from_uint=%s to_uint=%s "
          "texel_view=%s %.1f/%.1fdB small=%s %.1f/%.1f/%.1fdB readback=%s %s "
          "rounds=%.1f/%.1f/%.1f/%.1fdB\n",
          name, size, PASS(chain), PASS(move), PASS(part), PASS(from), PASS(to),
          PASS(view), v_db, w_db, PASS(q_ok), q_db[0], q_db[1], q_db[2],
          exact ? "exact" : "fitted", PASS(g_db[0] >= MIN_DB), g_db[0], g_db[1], g_db[2], g_db[3]);
   fails += !chain + !move + !part + !from + !to + !view + !q_ok +
            !(g_db[0] >= MIN_DB);

   /* What one alias writes, by an upload or a copy, the other samples and
    * reads. */
   DO(c, cmd_upload(c->cb, &in, &a0));
   float *a0t = texels(c, &a0), *a1t = texels(c, &a1);
   const double a_db = psnr(xt, a1t, all, f);
   const int whole = !memcmp(a0t, a1t, all_B) && a_db >= MIN_DB;
   DO(c, cmd_upload(c->cb, &in2, &a1));
   DO(c, cmd_copy(c->cb, &x, 0, &a1));
   float *b0t = texels(c, &a0), *b1t = texels(c, &a1);
   const double b_db = psnr(xt, b0t, all, f);
   const int copied = !memcmp(b0t, b1t, all_B) && b_db >= MIN_DB;
   DO(c, cmd_readback(c->cb, &a0, &back));
   memcpy(blocks, back.p, bytes);
   DO(c, cmd_readback(c->cb, &a1, &back));
   const int rb = !memcmp(blocks, back.p, bytes);
   printf("ALIAS %s size=%u upload=%s copy=%s readback=%s "
          "vs_plain=%.1f/%.1fdB\n", name, alias_size, PASS(whole), PASS(copied),
          PASS(rb), a_db, b_db);
   fails += !whole + !copied + !rb;

   float *fl[] = {xt, mt, yt, pt, zt, vt, wt, a0t, a1t, b0t, b1t};
   for (unsigned k = 0; k < sizeof(fl) / sizeof(fl[0]); k++)
      free(fl[k]);
   free(blocks);
   struct tex *im[] = {&x, &y, &z, &n, &m, &v, &t, &a1, &a0};
   for (unsigned k = 0; k < sizeof(im) / sizeof(im[0]); k++)
      rmtex(im[k]);
   rmbuf(&in);
   rmbuf(&in2);
   rmbuf(&back);
   return fails;
}

/* A copies picture 0 from S into D, B uploads picture 2 into D, R reads D back
 * and copies it to E. D must hold what the last submitted writer wrote, when it
 * is sampled, read back or copied: PASS, or OLD if it is the picture of the
 * other writer. */
static int
order_format(struct ctx *c, VkFormat f, const char *name, int alias)
{
   /* Recorded and submitted in these orders. */
   static const char *const orders[][2] = {
      {"ABR", "BAR"}, {"ABR", "ABR"}, {"ABR", "ABAR"}, {"BAR", "BAR"},
      {"BAR", "ABR"}, {"BRA", "BAR"}, {"ARB", "ABR"},
   };
   /* alias: a control case, D is as large as S and has
    * VK_IMAGE_CREATE_ALIAS_BIT. Otherwise D takes level 1 of S and stays below
    * 64 KiB. */
   const uint32_t lvl = !alias, w = PW >> lvl, h = PH >> lvl, n = w * h;
   const VkImageUsageFlags no_read = USAGE & ~VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
   struct tex src = mktex(c, f, PW, PH, 2, 1, 0, USAGE, NULL, NULL);
   struct tex probe = mktex(c, f, w, h, 1, 1, 0, no_read, NULL, NULL);
   VkBufferImageCopy lv[2];
   struct buf in = mkbuf(regions(&src, lv), VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
   const uint32_t bytes = regions(&probe, lv);
   struct buf up = mkbuf(bytes, VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
   struct buf back = mkbuf(bytes, VK_BUFFER_USAGE_TRANSFER_SRC_BIT |
                                     VK_BUFFER_USAGE_TRANSFER_DST_BIT);
   int fails = 0;

   picture(&src, 0, in.p);
   picture(&probe, 2, up.p);
   DO(c, cmd_upload(c->cb, &in, &src));
   float *st = texels(c, &src), *a = st + 4 * texel_off(&src, lvl);
   DO(c, cmd_upload(c->cb, &up, &probe));
   float *b = texels(c, &probe);
   struct buf sb = mkbuf(regions(&src, lv), VK_BUFFER_USAGE_TRANSFER_DST_BIT);
   DO(c, cmd_readback(c->cb, &src, &sb));
   const char *kept = memcmp(in.p, sb.p, regions(&src, lv)) ? "fitted" : "exact";
   rmbuf(&sb);
   if (psnr(a, b, n, f) > 20) {
      printf("ORDER %s FAIL the two pictures are too similar\n", name);
      fails++;
   }

   VkCommandBuffer cbs[3], keep = c->cb;
   VkCommandBufferAllocateInfo ai = {
      .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,
      .commandPool = c->pool,
      .level = VK_COMMAND_BUFFER_LEVEL_PRIMARY,
      .commandBufferCount = 3};
   CK(vkAllocateCommandBuffers(dev, &ai, cbs), "OrderCBs");

#define CB(p) cbs[*(p) == 'A' ? 0 : *(p) == 'B' ? 1 : 2]
   for (unsigned o = 0; o < sizeof(orders) / sizeof(orders[0]); o++) {
      struct tex d = mktex(c, f, w, h, 1, 1,
                           alias ? VK_IMAGE_CREATE_ALIAS_BIT : 0, USAGE, NULL,
                           NULL);
      struct tex e = mktex(c, f, w, h, 1, 1, 0, no_read, NULL, NULL);
      const float *want = NULL, *other = NULL;

      for (const char *p = orders[o][0]; *p; p++) {
         c->cb = CB(p);
         rec(c);
         if (*p == 'A') {
            cmd_copy(c->cb, &src, lvl, &d);
         } else if (*p == 'B') {
            cmd_upload(c->cb, &up, &d);
         } else {
            cmd_readback(c->cb, &d, &back);
            cmd_copy(c->cb, &d, 0, &e);
         }
         end(c);
      }
      c->cb = keep;
      for (const char *p = orders[o][1]; *p; p++) {
         submit(c, CB(p));
         if (*p != 'R') {
            want = *p == 'A' ? a : b;
            other = *p == 'A' ? b : a;
         }
      }

      static const char *const what[3] = {"D", "readback", "E"};
      float *got[3];
      got[0] = texels(c, &d);
      DO(c, cmd_upload(c->cb, &back, &probe));
      got[1] = texels(c, &probe);
      got[2] = texels(c, &e);
      printf("ORDER %s %s src=%s record=%s submit=%s", name,
             alias ? "alias" : "small", kept, orders[o][0], orders[o][1]);
      for (int k = 0; k < 3; k++) {
         const double db = psnr(want, got[k], n, f);
         const int ok = db >= MIN_DB;
         printf(" %s=%s %.1fdB", what[k],
                ok                                         ? "PASS"
                : psnr(other, got[k], n, f) >= MIN_DB ? "OLD"
                                                           : "FAIL",
                db);
         fails += !ok;
         free(got[k]);
      }
      printf("\n");
      rmtex(&d);
      rmtex(&e);
   }
   free(st);
   free(b);
   rmtex(&src);
   rmtex(&probe);
   rmbuf(&in);
   rmbuf(&up);
   rmbuf(&back);
   return fails;
}

/* From an image with a picture to one of each other format of its block size.
 * small: D takes level 1 and stays below 64 KiB. Expected is what an upload of
 * the same blocks gives.
 * D: the picture sampled from D. blocks: those of D, read as the format of S.
 * A driver may keep no exact blocks of S ("fitted"). Then only the pairs that
 * differ in sRGB must look the same in D. The blocks count only if D keeps the
 * blocks of an upload exactly. "lossy" marks what is only measured, also all of
 * the "flat" pairs.
 * BC4 and BC5 to the other sign: the first blocks are constant, and "const" shows
 * byte:got/expected for them. "flat" pictures have bits that mean values around 0
 * in the format of D, such as a flat SNORM normal map in a UNORM image. */
static int
pairs_format(struct ctx *c, VkFormat f, const char *name, int flat)
{
   static const uint8_t unorm_bytes[] = {252, 253, 254, 255, 127, 128};
   static const uint8_t snorm_bytes[] = {124, 125, 126, 127, 0, 1};
   const int bc45 = f >= VK_FORMAT_BC4_UNORM_BLOCK && f <= VK_FORMAT_BC5_SNORM_BLOCK;
   const int unorm = f == VK_FORMAT_BC4_UNORM_BLOCK || f == VK_FORMAT_BC5_UNORM_BLOCK;
   const uint8_t *bytes_c = unorm ? unorm_bytes : snorm_bytes;
   /* Odd numbers are UNORM: BC4 139, 140, BC5 141, 142. */
   const VkFormat other = unorm ? f + 1 : f - 1;
   struct tex src = mktex(c, f, PW, PH, 2, 1, 0, USAGE, NULL, NULL);
   VkBufferImageCopy lv[2];
   const uint32_t bytes = regions(&src, lv);
   struct buf in = mkbuf(bytes, VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
   struct buf back = mkbuf(bytes, VK_BUFFER_USAGE_TRANSFER_SRC_BIT |
                                     VK_BUFFER_USAGE_TRANSFER_DST_BIT);
   int fails = 0;

   struct tex enc = src;
   if (flat)
      enc.f = other;
   picture(&enc, flat ? 4 : 0, in.p);
   for (int k = 0; bc45 && k < 6; k++)
      for (int l = 0; l < 2; l++)
         for (uint32_t ch = 0; ch < blk_B(f) / 8; ch++) {
            uint8_t *b = (uint8_t *)in.p + lv[l].bufferOffset + k * blk_B(f) + ch * 8;
            memset(b, 0, 8);
            b[0] = b[1] = bytes_c[k];
         }
   DO(c, cmd_upload(c->cb, &in, &src));
   DO(c, cmd_readback(c->cb, &src, &back));
   const int exact = !memcmp(in.p, back.p, bytes);
   float *st = texels(c, &src);

   for (unsigned i = 0; i < sizeof(fmts) / sizeof(fmts[0]); i++) {
      const VkFormat g = fmts[i].f;
      if (g == f || blk_B(g) != blk_B(f) || (flat && g != other))
         continue;
      const int same = (f < VK_FORMAT_BC4_UNORM_BLOCK ||
                        f > VK_FORMAT_BC6H_SFLOAT_BLOCK) &&
                       (f - 1) / 2 == (g - 1) / 2;
      for (int small = 0; small < 2; small++) {
         const uint32_t w = PW >> small, h = PH >> small, n = w * h;
         const VkImageUsageFlags no_read =
            USAGE & ~VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
         struct tex d = mktex(c, g, w, h, 1, 1, 0, USAGE, NULL, NULL);
         struct tex pd = mktex(c, g, w, h, 1, 1, 0, USAGE, NULL, NULL);
         struct tex ps = mktex(c, f, w, h, 1, 1, 0, no_read, NULL, NULL);
         const uint32_t size = (w + 3) / 4 * ((h + 3) / 4) * blk_B(f);
         struct buf one = mkbuf(size, VK_BUFFER_USAGE_TRANSFER_SRC_BIT);

         memcpy(one.p, (char *)in.p + lv[small].bufferOffset, size);
         DO(c, cmd_upload(c->cb, &one, &pd));
         DO(c, cmd_readback(c->cb, &pd, &back));
         const int keeps = !memcmp(one.p, back.p, size);
         DO(c, cmd_copy(c->cb, &src, small, &d));
         DO(c, cmd_readback(c->cb, &d, &back));
         const int same_bits = !memcmp(one.p, back.p, size);
         DO(c, cmd_upload(c->cb, &back, &ps));
         float *want = texels(c, &pd), *got = texels(c, &d);
         float *blocks = texels(c, &ps);
         const float *s0 = small ? st + 4 * texel_off(&src, 1) : st;
         const int same_d = !memcmp(want, got, n * 16);
         const double d_db = same_d ? INFINITY : psnr(want, got, n, g);
         const double b_db = same_bits ? INFINITY : psnr(s0, blocks, n, f);
         const int d_ok =
            same_d || flat || (!exact && (!same || d_db >= MIN_DB));
         const int b_ok =
            same_bits || flat || !keeps || (!exact && b_db >= MIN_DB);
         double mean = 0, max = same_d ? 0 : max_diff(want, got, n, g, &mean);

         printf("PAIR %s to %s %s%s src=%s dst=%s D=%s %.1fdB max=%.1f mean=%.2f "
                "blocks=%s %.1fdB",
                name, fmts[i].name, small ? "small" : "large", flat ? " flat" : "",
                exact ? "exact" : "fitted", keeps ? "exact" : "fitted",
                !d_ok ? "FAIL" : same_d || same ? "PASS" : "lossy", d_db, max,
                mean, !b_ok                               ? "FAIL"
                      : same_bits || (keeps && !flat) ? "PASS"
                                                      : "lossy",
                b_db);
         for (int k = 0; bc45 && g == other && k < 6; k++)
            printf("%s%d:%.2f/%.2f", k ? " " : " const=", bytes_c[k], got[k * 16],
                   want[k * 16]);
         printf("\n");
         fails += !d_ok + !b_ok;
         free(want);
         free(got);
         free(blocks);
         rmtex(&d);
         rmtex(&pd);
         rmtex(&ps);
         rmbuf(&one);
      }
   }
   free(st);
   rmtex(&src);
   rmbuf(&in);
   rmbuf(&back);
   return fails;
}

static int
store_ok(struct ctx *c, const struct buf *back, const struct buf *want,
         const struct tex *t, const float *texels_want)
{
   VkBufferImageCopy lv[1];
   if (!memcmp(back->p, want->p, regions(t, lv)))
      return 1;
   if (t->f == VK_FORMAT_BC6H_UFLOAT_BLOCK || t->f == VK_FORMAT_BC6H_SFLOAT_BLOCK)
      return 0;
   float *got = decoded(c, back, t);
   const double db = psnr(texels_want, got, t->w * t->h, t->f);
   free(got);
   return db >= MIN_DB;
}

/* Give the driver time to move the blocks of idle images to its file. Another
 * image of the same size then takes the memory that became free, so that old
 * contents cannot pass as right ones. */
static void
store_idle(struct ctx *c, const struct buf *blocks, const struct tex *spare)
{
   DO(c, (void)0);
   usleep(300000);
   DO(c, cmd_upload(c->cb, blocks, spare));
   DO(c, (void)0);
   usleep(300000);
}

/* D holds picture 0. An upload of picture 2 is recorded, then a readback.
 * before: the readback submitted first gives picture 0.
 * after: submitted after the upload it gives picture 2.
 * dropped: an upload of picture 0 that is recorded, but never submitted, leaves
 * picture 2 in D. */
static int
store_format(struct ctx *c, VkFormat f, const char *name)
{
   struct tex d = mktex(c, f, PW, PH, 1, 1, 0, USAGE, NULL, NULL);
   struct tex spare = mktex(c, f, PW, PH, 1, 1, 0, USAGE, NULL, NULL);
   VkBufferImageCopy lv[1];
   const uint32_t bytes = regions(&d, lv);
   struct buf a = mkbuf(bytes, VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
   struct buf b = mkbuf(bytes, VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
   struct buf grey = mkbuf(bytes, VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
   struct buf back = mkbuf(bytes, VK_BUFFER_USAGE_TRANSFER_SRC_BIT |
                                     VK_BUFFER_USAGE_TRANSFER_DST_BIT);
   VkCommandBuffer cbs[2], keep = c->cb;
   VkCommandBufferAllocateInfo ai = {
      .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,
      .commandPool = c->pool,
      .level = VK_COMMAND_BUFFER_LEVEL_PRIMARY,
      .commandBufferCount = 2};
   CK(vkAllocateCommandBuffers(dev, &ai, cbs), "StoreCBs");

   picture(&d, 0, a.p);
   picture(&d, 2, b.p);
   memset(grey.p, 0x55, bytes);
   DO(c, cmd_upload(c->cb, &b, &d));
   float *bt = texels(c, &d);
   DO(c, cmd_upload(c->cb, &a, &d));
   float *at = texels(c, &d);
   store_idle(c, &grey, &spare);

   for (int k = 0; k < 2; k++) {
      c->cb = cbs[k];
      rec(c);
      if (k)
         cmd_readback(c->cb, &d, &back);
      else
         cmd_upload(c->cb, &b, &d);
      end(c);
   }
   c->cb = keep;
   submit(c, cbs[1]);
   const int before = store_ok(c, &back, &a, &d, at);
   submit(c, cbs[0]);
   submit(c, cbs[1]);
   const int after = store_ok(c, &back, &b, &d, bt);
   CK(vkResetCommandBuffer(cbs[0], 0), "ResetCB");
   CK(vkResetCommandBuffer(cbs[1], 0), "ResetCB");
   store_idle(c, &grey, &spare);

   c->cb = cbs[0];
   rec(c);
   cmd_upload(c->cb, &a, &d);
   end(c);
   CK(vkResetCommandBuffer(cbs[0], 0), "ResetCB");
   c->cb = keep;
   store_idle(c, &grey, &spare);
   DO(c, cmd_readback(c->cb, &d, &back));
   const int dropped = store_ok(c, &back, &b, &d, bt);
   float *dt = texels(c, &d);
   const int seen = !memcmp(dt, bt, PW * PH * 16);

   printf("STORE %s before=%s after=%s dropped=%s D=%s\n", name, PASS(before),
          PASS(after), PASS(dropped), PASS(seen));
   free(at);
   free(bt);
   free(dt);
   rmtex(&d);
   rmtex(&spare);
   rmbuf(&a);
   rmbuf(&b);
   rmbuf(&grey);
   rmbuf(&back);
   return !before + !after + !dropped + !seen;
}

static int
extra(struct ctx *c, const char *mode)
{
   const int store = !strcmp(mode, "store");
   const int order = !strcmp(mode, "order"), pairs = !strcmp(mode, "pairs");
   int fails = 0;

   c->out = mkbuf(PW * PH * 16 * 3, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
   for (unsigned i = 0; i < sizeof(fmts) / sizeof(fmts[0]); i++) {
      if (pairs) {
         fails += pairs_format(c, fmts[i].f, fmts[i].name, 0);
         if (fmts[i].f >= VK_FORMAT_BC4_UNORM_BLOCK &&
             fmts[i].f <= VK_FORMAT_BC5_SNORM_BLOCK)
            fails += pairs_format(c, fmts[i].f, fmts[i].name, 1);
         continue;
      }
      if (store) {
         if (!strstr(fmts[i].name, "SRGB"))
            fails += store_format(c, fmts[i].f, fmts[i].name);
         continue;
      }
      if ((fmts[i].f > VK_FORMAT_BC5_SNORM_BLOCK &&
           (!order || fmts[i].f != VK_FORMAT_BC7_UNORM_BLOCK)) ||
          strstr(fmts[i].name, "SRGB"))
         continue;
      if (order)
         fails += order_format(c, fmts[i].f, fmts[i].name, 0) +
                  order_format(c, fmts[i].f, fmts[i].name, 1);
      else
         fails += paths_format(c, fmts[i].f, fmts[i].name);
   }
   printf("BC_%s_FAILS=%d\n", order ? "ORDER" : pairs ? "PAIRS" : store ? "STORE" : "PATHS",
          fails);
   return fails ? 1 : 0;
}

int
main(int argc, char **argv)
{
   signal(SIGSEGV, on_segv);
   signal(SIGABRT, on_segv);
   if (argc < 3) {
      printf("usage: %s <icd.so> <outdir> [paths|order|pairs|store]\n", argv[0]);
      return 2;
   }
   const char *outdir = argv[2];
   setvbuf(stdout, NULL, _IONBF, 0);
   /* This test reads the BC blocks back bit-exact (raw and copy checks).
    * Since csf-v11/207 panvk keeps them only on demand (PANVK_BC_RAW=lazy:
    * the first read-back of an image without them is skipped), so ask for
    * them up front like any app that reads BC images back. An explicit
    * PANVK_BC_RAW from the environment wins. */
   if (argc < 4)
      setenv("PANVK_BC_RAW", "store", 0);
   void *h = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
   if (!h) {
      printf("FAIL dlopen %s\n", dlerror());
      return 1;
   }
   gipa = (icd_gipa_fn)dlsym(h, "vk_icdGetInstanceProcAddr");
   if (!gipa) {
      printf("FAIL no vk_icdGetInstanceProcAddr in %s\n", argv[1]);
      return 1;
   }
   PFN_vkCreateInstance vkCreateInstance =
      (PFN_vkCreateInstance)gipa(NULL, "vkCreateInstance");
   VkApplicationInfo app = {.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO,
                            .apiVersion = VK_API_VERSION_1_3};
   VkInstanceCreateInfo ici = {.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO,
                               .pApplicationInfo = &app};
   CK(vkCreateInstance(&ici, NULL, &inst), "CreateInstance");
#define IG(name) PFN_vk##name vk##name = (PFN_vk##name)gipa(inst, "vk" #name);
   IG(EnumeratePhysicalDevices)
   IG(GetPhysicalDeviceProperties)
   IG(GetPhysicalDeviceProperties2)
   IG(GetPhysicalDeviceFeatures)
   IG(GetPhysicalDeviceFormatProperties)
   IG(GetPhysicalDeviceImageFormatProperties)
   IG(GetPhysicalDeviceMemoryProperties)
   IG(CreateDevice)
   IG(GetDeviceProcAddr)

   uint32_t n = 8;
   VkPhysicalDevice devs[8];
   VkResult er = vkEnumeratePhysicalDevices(inst, &n, devs);
   if ((er != VK_SUCCESS && er != VK_INCOMPLETE) || n == 0) {
      /* No Mali/kbase device (or rejected gpu_id): devs[0] is garbage. */
      printf("FAIL no physical device (r=%d n=%u)\n", er, n);
      return 1;
   }
   VkPhysicalDevice phys = devs[0];
   VkPhysicalDeviceProperties props;
   vkGetPhysicalDeviceProperties(phys, &props);
   VkPhysicalDeviceFeatures feats;
   vkGetPhysicalDeviceFeatures(phys, &feats);
   VkPhysicalDeviceDriverProperties drv = {
      .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES};
   VkPhysicalDeviceProperties2 props2 = {
      .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2, .pNext = &drv};
   vkGetPhysicalDeviceProperties2(phys, &props2);
   printf("ICD device=%s textureCompressionBC=%d driver=%s %s\n",
          props.deviceName, feats.textureCompressionBC, drv.driverName,
          drv.driverInfo);

   int fmt_fail = 0;
   for (unsigned i = 0; i < sizeof(fmts) / sizeof(fmts[0]); i++) {
      VkFormatProperties fp;
      vkGetPhysicalDeviceFormatProperties(phys, fmts[i].f, &fp);
      VkImageFormatProperties ifp;
      VkResult r = vkGetPhysicalDeviceImageFormatProperties(
         phys, fmts[i].f, VK_IMAGE_TYPE_2D, VK_IMAGE_TILING_OPTIMAL,
         VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT |
            VK_IMAGE_USAGE_TRANSFER_SRC_BIT,
         0, &ifp);
      const VkFormatFeatureFlags need =
         VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT |
         VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT |
         VK_FORMAT_FEATURE_BLIT_SRC_BIT | VK_FORMAT_FEATURE_TRANSFER_SRC_BIT |
         VK_FORMAT_FEATURE_TRANSFER_DST_BIT;
      int ok = (fp.optimalTilingFeatures & need) == need && r == VK_SUCCESS &&
               fp.linearTilingFeatures == 0;
      printf("FORMAT %s optimal=0x%x linear=0x%x ifp=%d %s\n", fmts[i].name,
             fp.optimalTilingFeatures, fp.linearTilingFeatures, r,
             ok ? "PASS" : "FAIL");
      fmt_fail += !ok;
   }
   if (!feats.textureCompressionBC || fmt_fail) {
      printf("BC_SUMMARY FAIL feature/format (fmt_fail=%d)\n", fmt_fail);
      return 1;
   }

   VkPhysicalDeviceMemoryProperties mp;
   vkGetPhysicalDeviceMemoryProperties(phys, &mp);
   host_mi = dev_mi = ~0u;
   for (uint32_t i = 0; i < mp.memoryTypeCount; i++) {
      VkMemoryPropertyFlags f = mp.memoryTypes[i].propertyFlags;
      if (host_mi == ~0u && (f & VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT) &&
          (f & VK_MEMORY_PROPERTY_HOST_COHERENT_BIT))
         host_mi = i;
      if (dev_mi == ~0u && (f & VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT))
         dev_mi = i;
   }

   float prio = 1.0f;
   VkDeviceQueueCreateInfo qci = {.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO,
                                  .queueFamilyIndex = 0,
                                  .queueCount = 1,
                                  .pQueuePriorities = &prio};
   VkPhysicalDeviceFeatures en = {.textureCompressionBC = VK_TRUE};
   VkDeviceCreateInfo dci = {.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO,
                             .queueCreateInfoCount = 1,
                             .pQueueCreateInfos = &qci,
                             .pEnabledFeatures = &en};
   CK(vkCreateDevice(phys, &dci, NULL, &dev), "CreateDevice");
#define DG(name) vk##name = (PFN_vk##name)vkGetDeviceProcAddr(dev, "vk" #name);
   DEV_FUNCS(DG)
   VkQueue q;
   vkGetDeviceQueue(dev, 0, 0, &q);
   printf("STEP device\n");

   /* compute fetch pipeline */
   VkDescriptorSetLayoutBinding binds[2] = {
      {0, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, NULL},
      {1, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1, VK_SHADER_STAGE_COMPUTE_BIT, NULL},
   };
   VkDescriptorSetLayoutCreateInfo dslci = {
      .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO,
      .bindingCount = 2,
      .pBindings = binds};
   VkDescriptorSetLayout dsl;
   CK(vkCreateDescriptorSetLayout(dev, &dslci, NULL, &dsl), "DSL");
   VkPushConstantRange pcr = {VK_SHADER_STAGE_COMPUTE_BIT, 0, 20};
   VkPipelineLayoutCreateInfo plci = {
      .sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO,
      .setLayoutCount = 1,
      .pSetLayouts = &dsl,
      .pushConstantRangeCount = 1,
      .pPushConstantRanges = &pcr};
   VkPipelineLayout pl;
   CK(vkCreatePipelineLayout(dev, &plci, NULL, &pl), "PL");
   VkShaderModuleCreateInfo smci = {.sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO,
                                    .codeSize = sizeof(bc_fetch_spv),
                                    .pCode = bc_fetch_spv};
   VkShaderModule sm;
   CK(vkCreateShaderModule(dev, &smci, NULL, &sm), "SM");
   VkComputePipelineCreateInfo cpci = {
      .sType = VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO,
      .stage = {.sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,
                .stage = VK_SHADER_STAGE_COMPUTE_BIT,
                .module = sm,
                .pName = "main"},
      .layout = pl};
   VkPipeline pipe;
   CK(vkCreateComputePipelines(dev, VK_NULL_HANDLE, 1, &cpci, NULL, &pipe), "CP");
   VkDescriptorPoolSize ps[2] = {
      {VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 8},
      {VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 8},
   };
   VkDescriptorPoolCreateInfo dpci = {.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO,
                                      .maxSets = 4,
                                      .poolSizeCount = 2,
                                      .pPoolSizes = ps};
   VkDescriptorPool dp;
   CK(vkCreateDescriptorPool(dev, &dpci, NULL, &dp), "DP");
   VkSamplerCreateInfo sci = {.sType = VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO,
                              .magFilter = VK_FILTER_NEAREST,
                              .minFilter = VK_FILTER_NEAREST,
                              .maxLod = 16.0f};
   VkSampler smp;
   CK(vkCreateSampler(dev, &sci, NULL, &smp), "Sampler");

   VkCommandPoolCreateInfo cpi = {.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,
                                  .flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT,
                                  .queueFamilyIndex = 0};
   VkCommandPool pool;
   CK(vkCreateCommandPool(dev, &cpi, NULL, &pool), "Pool");
   VkCommandBufferAllocateInfo cbai = {.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,
                                       .commandPool = pool,
                                       .level = VK_COMMAND_BUFFER_LEVEL_PRIMARY,
                                       .commandBufferCount = 1};
   VkCommandBuffer cb;
   CK(vkAllocateCommandBuffers(dev, &cbai, &cb), "CB");
   VkFenceCreateInfo fci = {.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
   VkFence fence;
   CK(vkCreateFence(dev, &fci, NULL, &fence), "Fence");

   if (getenv("BLIT_PROBE")) {
      struct img s = mkimg(VK_FORMAT_R8G8B8A8_UNORM, IW, IH, 1,
                           atoi(getenv("BLIT_PROBE")),
                           VK_IMAGE_USAGE_TRANSFER_SRC_BIT |
                              VK_IMAGE_USAGE_SAMPLED_BIT);
      struct img d = mkimg(VK_FORMAT_R32G32B32A32_SFLOAT, IW, IH, 1, 1,
                           VK_IMAGE_USAGE_TRANSFER_DST_BIT);
      VkCommandBufferBeginInfo bi = {.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
      CK(vkBeginCommandBuffer(cb, &bi), "Begin");
      VkImage all[2] = {s.i, d.i};
      barrier(cb, all, 2, VK_IMAGE_LAYOUT_UNDEFINED);
      VkImageBlit bl = {
         {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1}, {{0, 0, 0}, {IW, IH, 1}},
         {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1}, {{0, 0, 0}, {IW, IH, 1}}};
      printf("STEP probe blit record\n");
      vkCmdBlitImage(cb, s.i, VK_IMAGE_LAYOUT_GENERAL, d.i,
                     VK_IMAGE_LAYOUT_GENERAL, 1, &bl, VK_FILTER_NEAREST);
      CK(vkEndCommandBuffer(cb), "End");
      printf("BLIT_PROBE layers=%s recorded OK\n", getenv("BLIT_PROBE"));
      return 0;
   }

   if (argc > 3)
      return extra(&(struct ctx){.q = q, .pool = pool, .cb = cb, .fence = fence,
                                 .pipe = pipe, .pl = pl, .dsl = dsl, .dp = dp,
                                 .smp = smp}, argv[3]);

   int fails = 0;
   for (unsigned fi = 0; fi < sizeof(fmts) / sizeof(fmts[0]); fi++) {
      const VkFormat f = fmts[fi].f;
      const char *name = fmts[fi].name;
      const uint32_t bb = (f <= VK_FORMAT_BC1_RGBA_SRGB_BLOCK ||
                           f == VK_FORMAT_BC4_UNORM_BLOCK ||
                           f == VK_FORMAT_BC4_SNORM_BLOCK) ? 8 : 16;
      /* mip0: 5x3 blocks, mip1: 3x2 blocks, 2 layers each */
      const uint32_t mip0_B = 5 * 3 * bb * LAYERS, mip1_B = 3 * 2 * bb * LAYERS;
      const uint32_t in_B = mip0_B + mip1_B;
      const uint32_t sub_B = 2 * 2 * bb; /* 8x8 texel sub update */

      printf("STEP %s begin\n", name);
      struct buf in = mkbuf(in_B, VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
      struct buf sub = mkbuf(sub_B, VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
      struct buf raw = mkbuf(in_B, VK_BUFFER_USAGE_TRANSFER_DST_BIT);
      struct buf out = mkbuf(TEXELS * 16 * 4, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
      struct buf blit = mkbuf(IW * IH * 16, VK_BUFFER_USAGE_TRANSFER_DST_BIT);

      rng = 0x9e3779b9u ^ (f * 2654435761u);
      for (uint32_t k = 0; k < in_B; k++)
         ((uint8_t *)in.p)[k] = lcg() & 0xff;
      for (uint32_t k = 0; k < sub_B; k++)
         ((uint8_t *)sub.p)[k] = lcg() & 0xff;

      const VkImageUsageFlags u = VK_IMAGE_USAGE_SAMPLED_BIT |
                                  VK_IMAGE_USAGE_TRANSFER_DST_BIT |
                                  VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
      struct img a = mkimg(f, IW, IH, MIPS, LAYERS, u);
      struct img b = mkimg(f, IW, IH, MIPS, LAYERS, u);
      struct img dst = mkimg(VK_FORMAT_R32G32B32A32_SFLOAT, IW, IH, 1, 1,
                             VK_IMAGE_USAGE_TRANSFER_DST_BIT |
                                VK_IMAGE_USAGE_TRANSFER_SRC_BIT);

      VkImageView va, vb;
      VkImageViewCreateInfo vci = {
         .sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO,
         .image = a.i,
         .viewType = VK_IMAGE_VIEW_TYPE_2D_ARRAY,
         .format = f,
         .subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, MIPS, 0, LAYERS}};
      CK(vkCreateImageView(dev, &vci, NULL, &va), "ViewA");
      vci.image = b.i;
      CK(vkCreateImageView(dev, &vci, NULL, &vb), "ViewB");

      VkDescriptorSet ds[2];
      VkDescriptorSetLayout dsls[2] = {dsl, dsl};
      VkDescriptorSetAllocateInfo dsai = {.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO,
                                          .descriptorPool = dp,
                                          .descriptorSetCount = 2,
                                          .pSetLayouts = dsls};
      CK(vkResetDescriptorPool(dev, dp, 0), "ResetDP");
      CK(vkAllocateDescriptorSets(dev, &dsai, ds), "DS");
      VkDescriptorImageInfo dii[2] = {{smp, va, VK_IMAGE_LAYOUT_GENERAL},
                                      {smp, vb, VK_IMAGE_LAYOUT_GENERAL}};
      VkDescriptorBufferInfo dbi = {out.b, 0, VK_WHOLE_SIZE};
      VkWriteDescriptorSet wds[4];
      for (int s = 0; s < 2; s++) {
         wds[2 * s] = (VkWriteDescriptorSet){
            .sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET,
            .dstSet = ds[s], .dstBinding = 0, .descriptorCount = 1,
            .descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,
            .pImageInfo = &dii[s]};
         wds[2 * s + 1] = (VkWriteDescriptorSet){
            .sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET,
            .dstSet = ds[s], .dstBinding = 1, .descriptorCount = 1,
            .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
            .pBufferInfo = &dbi};
      }
      vkUpdateDescriptorSets(dev, 4, wds, 0, NULL);

      VkCommandBufferBeginInfo bi = {.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO,
                                     .flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT};
      CK(vkResetCommandBuffer(cb, 0), "ResetCB");
      CK(vkBeginCommandBuffer(cb, &bi), "Begin");
      printf("STEP %s resources\n", name);
      VkImage all[3] = {a.i, b.i, dst.i};
      barrier(cb, all, 3, VK_IMAGE_LAYOUT_UNDEFINED);

      /* 1: full upload, both mips/layers */
      VkBufferImageCopy up[2] = {
         {.bufferOffset = 0,
          .imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, LAYERS},
          .imageExtent = {IW, IH, 1}},
         {.bufferOffset = mip0_B,
          .imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 1, 0, LAYERS},
          .imageExtent = {IW / 2, IH / 2, 1}},
      };
      vkCmdCopyBufferToImage(cb, in.b, a.i, VK_IMAGE_LAYOUT_GENERAL, 2, up);
      barrier(cb, all, 0, VK_IMAGE_LAYOUT_GENERAL);

      /* 2: image->image copy of the full chain */
      VkImageCopy ic[2] = {
         {{VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, LAYERS}, {0, 0, 0},
          {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, LAYERS}, {0, 0, 0}, {IW, IH, 1}},
         {{VK_IMAGE_ASPECT_COLOR_BIT, 1, 0, LAYERS}, {0, 0, 0},
          {VK_IMAGE_ASPECT_COLOR_BIT, 1, 0, LAYERS}, {0, 0, 0},
          {IW / 2, IH / 2, 1}},
      };
      vkCmdCopyImage(cb, a.i, VK_IMAGE_LAYOUT_GENERAL, b.i,
                     VK_IMAGE_LAYOUT_GENERAL, 2, ic);
      /* 3: raw readback of a */
      vkCmdCopyImageToBuffer(cb, a.i, VK_IMAGE_LAYOUT_GENERAL, raw.b, 2, up);
      /* 4: blit a mip0 layer0 -> RGBA32F, nearest */
      VkImageBlit bl = {
         {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1}, {{0, 0, 0}, {IW, IH, 1}},
         {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1}, {{0, 0, 0}, {IW, IH, 1}}};
      vkCmdBlitImage(cb, a.i, VK_IMAGE_LAYOUT_GENERAL, dst.i,
                     VK_IMAGE_LAYOUT_GENERAL, 1, &bl, VK_FILTER_NEAREST);
      barrier(cb, all, 0, VK_IMAGE_LAYOUT_GENERAL);
      VkBufferImageCopy bc = {.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1},
                              .imageExtent = {IW, IH, 1}};
      vkCmdCopyImageToBuffer(cb, dst.i, VK_IMAGE_LAYOUT_GENERAL, blit.b, 1, &bc);

      /* 5: fetch a -> slot 0, b -> slot 1 */
      vkCmdBindPipeline(cb, VK_PIPELINE_BIND_POINT_COMPUTE, pipe);
      printf("STEP %s recorded transfers\n", name);
      int32_t off = 0;
      for (int s = 0; s < 2; s++) {
         vkCmdBindDescriptorSets(cb, VK_PIPELINE_BIND_POINT_COMPUTE, pl, 0, 1,
                                 &ds[s], 0, NULL);
         for (int lvl = 0; lvl < MIPS; lvl++)
            for (int l = 0; l < LAYERS; l++) {
               int32_t pc[5] = {lvl, l, IW >> lvl, IH >> lvl, off};
               vkCmdPushConstants(cb, pl, VK_SHADER_STAGE_COMPUTE_BIT, 0, 20, pc);
               vkCmdDispatch(cb, ((IW >> lvl) + 7) / 8, ((IH >> lvl) + 7) / 8, 1);
               off += (IW >> lvl) * (IH >> lvl);
            }
      }
      barrier(cb, all, 0, VK_IMAGE_LAYOUT_GENERAL);

      /* 6: partial block-aligned update of a (mip0 layer1, 8x8 @ 8,4) */
      VkBufferImageCopy su = {
         .imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 1},
         .imageOffset = {8, 4, 0},
         .imageExtent = {8, 8, 1}};
      vkCmdCopyBufferToImage(cb, sub.b, a.i, VK_IMAGE_LAYOUT_GENERAL, 1, &su);
      barrier(cb, all, 0, VK_IMAGE_LAYOUT_GENERAL);
      vkCmdBindDescriptorSets(cb, VK_PIPELINE_BIND_POINT_COMPUTE, pl, 0, 1,
                              &ds[0], 0, NULL);
      for (int lvl = 0; lvl < MIPS; lvl++)
         for (int l = 0; l < LAYERS; l++) {
            int32_t pc[5] = {lvl, l, IW >> lvl, IH >> lvl, off};
            vkCmdPushConstants(cb, pl, VK_SHADER_STAGE_COMPUTE_BIT, 0, 20, pc);
            vkCmdDispatch(cb, ((IW >> lvl) + 7) / 8, ((IH >> lvl) + 7) / 8, 1);
            off += (IW >> lvl) * (IH >> lvl);
         }
      VkMemoryBarrier hb = {.sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER,
                            .srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT,
                            .dstAccessMask = VK_ACCESS_HOST_READ_BIT};
      vkCmdPipelineBarrier(cb, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                           VK_PIPELINE_STAGE_HOST_BIT, 0, 1, &hb, 0, NULL, 0,
                           NULL);
      CK(vkEndCommandBuffer(cb), "End");
      VkSubmitInfo si = {.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO,
                         .commandBufferCount = 1,
                         .pCommandBuffers = &cb};
      CK(vkResetFences(dev, 1, &fence), "ResetFence");
      CK(vkQueueSubmit(q, 1, &si, fence), "Submit");
      CK(vkWaitForFences(dev, 1, &fence, VK_TRUE, 10000000000ull), "Wait");

      const float *o = out.p;
      int raw_ok = !memcmp(raw.p, in.p, in_B);
      int cp_ok = !memcmp(o, o + TEXELS * 4, TEXELS * 16);
      int blit_ok = !memcmp(blit.p, o, IW * IH * 16);
      int nonzero = 0;
      for (int k = 0; k < TEXELS * 4; k++)
         nonzero += o[k] != 0.0f;
      printf("CASE %s raw=%s copy=%s blit=%s nonzero=%d\n", name,
             raw_ok ? "PASS" : "FAIL", cp_ok ? "PASS" : "FAIL",
             blit_ok ? "PASS" : "FAIL", nonzero);
      fails += !raw_ok + !cp_ok + !blit_ok + (nonzero == 0);
      if (!dump(outdir, name, "in", in.p, in_B) ||
          !dump(outdir, name, "sub", sub.p, sub_B) ||
          !dump(outdir, name, "up", o, TEXELS * 16) ||
          !dump(outdir, name, "up2", o + 2 * TEXELS * 4, TEXELS * 16)) {
         printf("FAIL dump %s\n", name);
         fails++;
      }
      vkDestroyImageView(dev, va, NULL);
      vkDestroyImageView(dev, vb, NULL);
      vkDestroyImage(dev, a.i, NULL);
      vkDestroyImage(dev, b.i, NULL);
      vkDestroyImage(dev, dst.i, NULL);
      vkFreeMemory(dev, a.m, NULL);
      vkFreeMemory(dev, b.m, NULL);
      vkFreeMemory(dev, dst.m, NULL);
      struct buf *bufs[] = {&in, &sub, &raw, &out, &blit};
      for (unsigned k = 0; k < 5; k++) {
         vkDestroyBuffer(dev, bufs[k]->b, NULL);
         vkFreeMemory(dev, bufs[k]->m, NULL);
      }
   }
   printf("BC_DEVICE_FAILS=%d\n", fails);
   return fails ? 1 : 0;
}
