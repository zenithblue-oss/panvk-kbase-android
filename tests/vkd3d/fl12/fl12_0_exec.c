/* What D3D12 feature level 12_0 (tiled resources tier 2) needs from a Vulkan driver, executed and checked.
 * d3d_fl.c reads the capability bits; this test checks that the advertised ones work.
 *
 * Expected values: Vulkan spec (sparse resources, residencyNonResidentStrict, sparse memory aliasing, image LOD
 * operation, sampler reduction) and the D3D11.3 functional spec (5.9 tiled resources, 19.5 block compression).
 *
 *   sparse.block_shape      standard 64 KiB block shapes (residencyStandard2DBlockShape)
 *   residency.*             sparse fetch/load/sample feedback: false for unbound tiles, true for bound ones
 *   strict.*                loads from unbound tiles give 0, stores to them are dropped (residencyNonResidentStrict)
 *   rebind.*                data written by a shader or as a render target stays in the memory when the tile is remapped
 *   alias.*                 two ALIASED resources on the same memory see each other's writes after a barrier
 *   bc.*                    partially bound BC1 to BC7 with mips streamed in and out, texels compared with a decoder
 *   sample.grad*, minmax.*  SampleGrad with a min LOD clamp, min/max reduction with implicit LOD
 *   depth.side_effects*     a fragment shader that writes memory also runs behind the depth buffer, unless it has
 *                           early_fragment_tests; colour, depth and occlusion queries do not see those pixels
 *   depth.input_attachment* a fragment shader that reads depth/stencil as an input attachment gets the value from before
 *                           its own fragment's depth/stencil write
 *   no_attachments.*        draws of a pass without attachments run in exactly their scissor, also from a secondary command
 *                           buffer; the render area is the maximum framebuffer, as in vkd3d-proton
 *
 * SKIP = the driver does not advertise the feature. RESULT PASS only when nothing failed and nothing was skipped.
 * usage: fl12_0_exec <vulkan ICD .so> [case name prefix]
 * Shaders: fl12.glsl, regenerate with build_spv.sh. */
#include <sys/syscall.h>
#include <sys/wait.h>
#include "fl12_common.h"
#include <math.h>
#define FL12_0
#include "fl12_spv.h"

#define TX 4u /* tiles per row and column of the uncompressed test images */
#define TY 2u
#define RGBA8 VK_FORMAT_R8G8B8A8_UNORM
#define SPARSE_IMG (VK_IMAGE_CREATE_SPARSE_BINDING_BIT | VK_IMAGE_CREATE_SPARSE_RESIDENCY_BIT)
#define CSET(...) (const struct bnd[]){ __VA_ARGS__ }, sizeof((const struct bnd[]){ __VA_ARGS__ }) / sizeof(struct bnd)

static VkSampler smp_nearest, smp_linear;

#define COMP_PIPE(s) comp_pipe(module(s, sizeof(s)))
static VkPipeline
comp_pipe(VkShaderModule m)
{
   VkComputePipelineCreateInfo ci = { .sType = VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO,
                                      .stage = { .sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,
                                                 .stage = VK_SHADER_STAGE_COMPUTE_BIT, .module = m, .pName = "main" },
                                      .layout = pl };
   VkPipeline p;
   VKC(p_CreateComputePipelines(dev, VK_NULL_HANDLE, 1, &ci, NULL, &p));
   TRACK(O_PIPE, p);
   p_DestroyShaderModule(dev, m, NULL);
   return p;
}

static void
dispatch(VkPipeline p, const struct bnd *b, size_t nb, const void *pc, uint32_t pc_size, uint32_t x, uint32_t y)
{
   bind_set(VK_PIPELINE_BIND_POINT_COMPUTE, b, (uint32_t)nb);
   p_CmdPushConstants(cmd, pl, VK_SHADER_STAGE_ALL, 0, pc_size, pc);
   p_CmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, p);
   p_CmdDispatch(cmd, x, y, 1);
   barrier();
}

static VkSampler
sampler(VkFilter filter_mode, VkSamplerMipmapMode mip, VkSamplerAddressMode addr, const void *next)
{
   VkSamplerCreateInfo ci = { .sType = VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO, .pNext = next, .magFilter = filter_mode,
                              .minFilter = filter_mode, .mipmapMode = mip, .addressModeU = addr, .addressModeV = addr,
                              .addressModeW = addr, .maxLod = VK_LOD_CLAMP_NONE };
   VkSampler s; /* a handful per run, never destroyed */
   VKC(p_CreateSampler(dev, &ci, NULL, &s));
   return s;
}

static void
need_samplers(void)
{
   if (smp_nearest)
      return;
   smp_linear = sampler(VK_FILTER_LINEAR, VK_SAMPLER_MIPMAP_MODE_NEAREST, VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE, NULL);
   smp_nearest = sampler(VK_FILTER_NEAREST, VK_SAMPLER_MIPMAP_MODE_NEAREST, VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE, NULL);
}

/* ---- sparse images ---- */
struct simg {
   struct img im;
   uint32_t w, h, mips, gw, gh; /* size, sparse block (tile) size in texels */
   VkMemoryRequirements mr;     /* alignment = bytes per tile */
   VkSparseImageMemoryRequirements col;
};

static uint32_t mipdim(uint32_t v, uint32_t l) { return v >> l ? v >> l : 1; }

static VkSparseImageMemoryBind tile_binds[64];
static uint32_t n_tile_binds;

static int
missing(int have, const char *name, const char *what)
{
   if (!have)
      report(T_SKIP, name, "%s not advertised", what);
   return !have;
}

static int
no_sparse_image(const char *name)
{
   return missing(feat.sparseBinding && has_sparse_queue, name, "sparseBinding") ||
          missing(feat.sparseResidencyImage2D, name, "sparseResidencyImage2D");
}

static int
sparse_format_ok(VkFormat f, VkImageUsageFlags usage, VkImageCreateFlags flags)
{
   VkPhysicalDeviceImageFormatInfo2 fi = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_IMAGE_FORMAT_INFO_2, .format = f,
                                           .type = VK_IMAGE_TYPE_2D, .tiling = VK_IMAGE_TILING_OPTIMAL, .usage = usage,
                                           .flags = flags };
   VkImageFormatProperties2 fp = { .sType = VK_STRUCTURE_TYPE_IMAGE_FORMAT_PROPERTIES_2 };
   return p_GetPhysicalDeviceImageFormatProperties2(phys, &fi, &fp) == VK_SUCCESS;
}

static int
block_size(VkFormat f, VkImageUsageFlags usage, VkExtent3D *e)
{
   VkSparseImageFormatProperties sp[4];
   uint32_t n = 4;
   p_GetPhysicalDeviceSparseImageFormatProperties(phys, f, VK_IMAGE_TYPE_2D, VK_SAMPLE_COUNT_1_BIT, usage,
                                                  VK_IMAGE_TILING_OPTIMAL, &n, sp);
   for (uint32_t i = 0; i < n; i++)
      if (sp[i].aspectMask & VK_IMAGE_ASPECT_COLOR_BIT) {
         *e = sp[i].imageGranularity;
         return 1;
      }
   return 0;
}

static void
queue_bind(const VkBindSparseInfo *bi)
{
   VKC(p_QueueBindSparse(bind_queue, 1, bi, fence));
   wait_fence();
}

/* tx x ty tiles at mip 0. The mip tail and metadata, if any, are bound here: only whole tiles stay unbound. */
static struct simg
sparse_image(VkFormat f, uint32_t tx, uint32_t ty, int mipmapped, VkImageUsageFlags usage, VkImageCreateFlags flags)
{
   struct simg s = { .mips = 1 };
   VkExtent3D g;
   if (!sparse_format_ok(f, usage, SPARSE_IMG | flags))
      vk_failed("vkGetPhysicalDeviceImageFormatProperties2 (sparse residency for this format and usage)",
                VK_ERROR_FORMAT_NOT_SUPPORTED, __LINE__);
   if (!block_size(f, usage, &g))
      vk_failed("vkGetPhysicalDeviceSparseImageFormatProperties: no colour entry", VK_ERROR_FORMAT_NOT_SUPPORTED, __LINE__);
   s.w = tx * g.width;
   s.h = ty * g.height;
   while (mipmapped && ((s.w | s.h) >> s.mips))
      s.mips++;
   s.im.i = create_image(f, s.w, s.h, s.mips, 1, VK_SAMPLE_COUNT_1_BIT, usage, SPARSE_IMG | flags);
   p_GetImageMemoryRequirements(dev, s.im.i, &s.mr);

   VkSparseImageMemoryRequirements sr[4];
   uint32_t n = 4, nt = 0;
   VkSparseMemoryBind tail[4];
   p_GetImageSparseMemoryRequirements(dev, s.im.i, &n, sr);
   for (uint32_t i = 0; i < n; i++) {
      int meta = sr[i].formatProperties.aspectMask & VK_IMAGE_ASPECT_METADATA_BIT ? 1 : 0;
      if (!meta)
         s.col = sr[i];
      if (sr[i].imageMipTailSize && (meta || sr[i].imageMipTailFirstLod < s.mips))
         tail[nt++] = (VkSparseMemoryBind){
            .resourceOffset = sr[i].imageMipTailOffset, .size = sr[i].imageMipTailSize,
            .memory = alloc_mem(sr[i].imageMipTailSize, s.mr.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT),
            .flags = meta ? VK_SPARSE_MEMORY_BIND_METADATA_BIT : 0 };
   }
   s.gw = s.col.formatProperties.imageGranularity.width;
   s.gh = s.col.formatProperties.imageGranularity.height;
   if (s.gw != g.width || s.gh != g.height)
      vk_failed("image tile size differs from the format query", VK_ERROR_UNKNOWN, __LINE__);
   if (nt) {
      VkSparseImageOpaqueMemoryBindInfo oi = { s.im.i, nt, tail };
      queue_bind(&(VkBindSparseInfo){ .sType = VK_STRUCTURE_TYPE_BIND_SPARSE_INFO, .imageOpaqueBindCount = 1, .pImageOpaqueBinds = &oi });
   }
   s.im.v = create_view(s.im.i, f, s.mips, 1, VK_IMAGE_VIEW_TYPE_2D);
   begin();
   to_general(s.im.i);
   submit();
   return s;
}

static VkDeviceMemory
tile_mem(const VkMemoryRequirements *mr, uint32_t n)
{
   return alloc_mem(mr->alignment * n, mr->memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
}

/* Queues one tile bind; block < 0 unbinds. bind_tiles() submits all of them as one vkQueueBindSparse. */
static void
tile(const struct simg *s, uint32_t lod, uint32_t x, uint32_t y, VkDeviceMemory m, int block)
{
   uint32_t mw = mipdim(s->w, lod), mh = mipdim(s->h, lod), ox = x * s->gw, oy = y * s->gh;
   tile_binds[n_tile_binds++] = (VkSparseImageMemoryBind){
      .subresource = { VK_IMAGE_ASPECT_COLOR_BIT, lod, 0 }, .offset = { (int32_t)ox, (int32_t)oy, 0 },
      .extent = { mw - ox < s->gw ? mw - ox : s->gw, mh - oy < s->gh ? mh - oy : s->gh, 1 },
      .memory = block < 0 ? VK_NULL_HANDLE : m,
      .memoryOffset = block < 0 ? 0 : (VkDeviceSize)block * s->mr.alignment };
}

static void
bind_tiles(const struct simg *s)
{
   VkSparseImageMemoryBindInfo ii = { s->im.i, n_tile_binds, tile_binds };
   n_tile_binds = 0;
   queue_bind(&(VkBindSparseInfo){ .sType = VK_STRUCTURE_TYPE_BIND_SPARSE_INFO, .imageBindCount = 1, .pImageBinds = &ii });
}

/* ---- image access ---- */
enum { RD_FETCH, RD_IMAGE, RD_SAMPLE, RD_LINEAR };

static VkPipeline read_pipe, fill_pipe; /* set by the running case */
static VkImageView dummy_view;          /* for images without storage usage: binding 1 is statically used */

static void
image_pipes(void)
{
   need_samplers();
   read_pipe = feat.shaderResourceResidency ? COMP_PIPE(read_res_spv) : COMP_PIPE(read_spv);
   fill_pipe = COMP_PIPE(fill_spv);
   struct img d = plain_image(RGBA8, 1, 1, 1, 1, VK_SAMPLE_COUNT_1_BIT, VK_IMAGE_USAGE_STORAGE_BIT, VK_IMAGE_VIEW_TYPE_2D);
   dummy_view = d.v;
   begin();
   to_general(d.i);
   submit();
}

/* Records a read of every texel of one mip into out (two words per texel: value, resident). */
static void
cmd_read(const struct simg *s, uint32_t lod, int how, struct buf out)
{
   uint32_t w = mipdim(s->w, lod), h = mipdim(s->h, lod);
   struct { int32_t w, h, lod, mode; float frac; } pc = { (int32_t)w, (int32_t)h, (int32_t)lod,
                                                          how == RD_LINEAR ? RD_SAMPLE : how, how == RD_LINEAR ? 1.0f : 0.5f };
   dispatch(read_pipe,
            CSET({ .slot = 0, .view = s->im.v, .sampler = how == RD_LINEAR ? smp_linear : smp_nearest },
                 { .slot = 1, .view = how == RD_IMAGE ? s->im.v : dummy_view }, { .slot = 2, .buffer = out.b }),
            &pc, sizeof(pc), (w + 7) / 8, (h + 7) / 8);
}

static void
cmd_fill(const struct simg *s, uint32_t tx, uint32_t ty, uint32_t ntx, uint32_t nty, uint32_t seed)
{
   struct { int32_t x, y, w, h; uint32_t seed; } pc = { (int32_t)(tx * s->gw), (int32_t)(ty * s->gh),
                                                        (int32_t)(ntx * s->gw), (int32_t)(nty * s->gh), seed };
   dispatch(fill_pipe, CSET({ .slot = 1, .view = s->im.v }), &pc, sizeof(pc), (ntx * s->gw + 7) / 8, (nty * s->gh + 7) / 8);
}

/* Same data as cmd_fill, written by rendering. */
static void
cmd_draw_fill(const struct simg *s, VkPipeline pipe, uint32_t tx, uint32_t ty, uint32_t ntx, uint32_t nty, uint32_t seed)
{
   struct { int32_t x, y, w, h; uint32_t seed; } pc = { 0, 0, 0, 0, seed };
   VkRect2D r = { { (int32_t)(tx * s->gw), (int32_t)(ty * s->gh) }, { ntx * s->gw, nty * s->gh } };
   begin_draw(pipe, s->im.v, r, s->w, s->h, NULL, 0, &pc, sizeof(pc));
   p_CmdDraw(cmd, 3, 1, 0, 0);
   p_CmdEndRendering(cmd);
   barrier();
}

/* Compares one tile with the data written at tile (sx, sy) with `seed`; seed 0 expects zeros. want_res < 0: feedback not
 * checked. Returns the number of wrong texels and describes the first one. */
static uint32_t
check_tile(const struct simg *s, const uint32_t *o, uint32_t x, uint32_t y, uint32_t sx, uint32_t sy, uint32_t seed,
           int want_res, char *msg, size_t nmsg)
{
   uint32_t bad = 0;
   for (uint32_t j = 0; j < s->gh; j++)
      for (uint32_t i = 0; i < s->gw; i++) {
         const uint32_t *t = o + ((y * s->gh + j) * s->w + x * s->gw + i) * 2;
         uint32_t want = seed ? pat(sx * s->gw + i, sy * s->gh + j, seed) : 0;
         if (t[0] == want && (want_res < 0 || t[1] == (uint32_t)want_res))
            continue;
         if (!bad++ && !msg[0])
            snprintf(msg, nmsg, "tile %u,%u texel %u,%u: got 0x%08x resident %u, want 0x%08x resident %s", x, y, i, j, t[0],
                     t[1], want, want_res < 0 ? "any" : want_res ? "1" : "0");
      }
   return bad;
}

static void
verdict(const char *name, uint32_t bad, const char *msg, const char *ok)
{
   if (bad)
      report(T_FAIL, name, "mismatch=%u, first: %s", bad, msg);
   else
      report(T_PASS, name, "%s", ok);
}

/* Checkerboard: tile (x, y) is bound when x + y is even. */
#define IS_BOUND(x, y) ((((x) + (y)) & 1) == 0)
static struct simg
checker_image(VkImageUsageFlags usage)
{
   struct simg s = sparse_image(RGBA8, TX, TY, 0, usage, 0);
   VkDeviceMemory m = tile_mem(&s.mr, TX * TY / 2);
   int n = 0;
   for (uint32_t y = 0; y < TY; y++)
      for (uint32_t x = 0; x < TX; x++)
         if (IS_BOUND(x, y))
            tile(&s, 0, x, y, m, n++);
   bind_tiles(&s);
   return s;
}

#define IMG_USAGE (VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_STORAGE_BIT)
#define RT_USAGE (VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT)

static void
case_block_shape(void)
{
   static const struct { VkFormat f; const char *n; uint32_t w, h; } t[] = {
      { VK_FORMAT_R8_UNORM, "R8", 256, 256 },           { VK_FORMAT_R8G8_UNORM, "R8G8", 256, 128 },
      { RGBA8, "R8G8B8A8", 128, 128 },                  { VK_FORMAT_R16G16B16A16_SFLOAT, "R16G16B16A16", 128, 64 },
      { VK_FORMAT_R32G32B32A32_SFLOAT, "R32G32B32A32", 64, 64 },
      { VK_FORMAT_BC1_RGBA_UNORM_BLOCK, "BC1", 512, 256 }, { VK_FORMAT_BC3_UNORM_BLOCK, "BC3", 256, 256 },
      { VK_FORMAT_BC7_UNORM_BLOCK, "BC7", 256, 256 },
   };
   if (no_sparse_image(cur_case) ||
       missing(props.sparseProperties.residencyStandard2DBlockShape, cur_case, "residencyStandard2DBlockShape"))
      return;
   uint32_t bad = 0;
   char msg[160] = "", none[160] = "every format has its standard shape; no sparse entry for:";
   size_t base = strlen(none);
   for (size_t i = 0; i < sizeof(t) / sizeof(t[0]); i++) {
      VkExtent3D e;
      if (!block_size(t[i].f, VK_IMAGE_USAGE_SAMPLED_BIT, &e))
         snprintf(none + strlen(none), sizeof(none) - strlen(none), " %s", t[i].n);
      else if ((e.width != t[i].w || e.height != t[i].h || e.depth != 1) && !bad++)
         snprintf(msg, sizeof(msg), "%s is %ux%ux%u, standard %ux%ux1", t[i].n, e.width, e.height, e.depth, t[i].w, t[i].h);
   }
   if (strlen(none) == base)
      snprintf(none, sizeof(none), "8 formats have their standard shape");
   verdict(cur_case, bad, msg, none); /* formats without sparse support are judged by d3d_fl */
}

static void
case_residency_image(void)
{
   static const char *const names[4] = { "residency.image_fetch", "residency.image_load", "residency.image_sample",
                                         "residency.image_sample_linear" };
   if (no_sparse_image(cur_case) || missing(feat.shaderResourceResidency, cur_case, "shaderResourceResidency"))
      return;
   image_pipes();
   struct simg s = checker_image(IMG_USAGE);
   struct buf out = host_buf(s.w * s.h * 8);
   begin();
   for (uint32_t y = 0; y < TY; y++)
      for (uint32_t x = 0; x < TX; x++)
         if (IS_BOUND(x, y))
            cmd_fill(&s, x, y, 1, 1, 1);
   submit();
   for (int how = RD_FETCH; how <= RD_LINEAR; how++) {
      uint32_t bad = 0;
      char msg[200] = "";
      begin();
      cmd_read(&s, 0, how, out);
      submit();
      for (uint32_t y = 0; y < s.h; y++)
         for (uint32_t x = 0; x < s.w; x++) {
            const uint32_t *t = out.map + (y * s.w + x) * 2;
            /* The linear sample sits on the corner shared by four texels: resident only if all four are. */
            uint32_t x1 = how == RD_LINEAR && x + 1 < s.w ? x + 1 : x, y1 = how == RD_LINEAR && y + 1 < s.h ? y + 1 : y;
            uint32_t ax = x / s.gw, bx = x1 / s.gw, ay = y / s.gh, by = y1 / s.gh;
            uint32_t res = IS_BOUND(ax, ay) && IS_BOUND(bx, ay) && IS_BOUND(ax, by) && IS_BOUND(bx, by);
            int data_ok = how == RD_LINEAR || !res || t[0] == pat(x, y, 1);
            if ((t[1] != res || !data_ok) && !bad++)
               snprintf(msg, sizeof(msg), "texel %u,%u (tile %u,%u): resident %u want %u, value 0x%08x%s", x, y, ax, ay, t[1],
                        res, t[0], data_ok ? "" : " wrong");
         }
      verdict(names[how], bad, msg, "unbound tiles non-resident, bound tiles resident with their data");
   }
}

/* ---- sparse buffers: 4 pages of 64 KiB, the D3D12 tile size ---- */
#define PAGE 65536u
#define NPAGE 4u
#define PW (PAGE / 4)
struct sbuf {
   struct buf b;
   VkBufferView v;
};
static VkPipeline buf_pipe;

static int
no_sparse_buffer(const char *name)
{
   return missing(feat.sparseBinding && has_sparse_queue, name, "sparseBinding") ||
          missing(feat.sparseResidencyBuffer, name, "sparseResidencyBuffer");
}

static struct sbuf
sparse_buffer(VkBufferCreateFlags flags)
{
   struct sbuf s = { 0 };
   s.b.b = create_buffer(NPAGE * PAGE, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_UNIFORM_TEXEL_BUFFER_BIT,
                         VK_BUFFER_CREATE_SPARSE_BINDING_BIT | VK_BUFFER_CREATE_SPARSE_RESIDENCY_BIT | flags, &s.b.mr);
   if (PAGE % s.b.mr.alignment)
      vk_failed("sparse buffer alignment is not a divisor of a 64 KiB tile", VK_ERROR_UNKNOWN, __LINE__);
   VkBufferViewCreateInfo ci = { .sType = VK_STRUCTURE_TYPE_BUFFER_VIEW_CREATE_INFO, .buffer = s.b.b,
                                 .format = VK_FORMAT_R32_UINT, .range = NPAGE * PAGE };
   VKC(p_CreateBufferView(dev, &ci, NULL, &s.v));
   TRACK(O_BVIEW, s.v);
   buf_pipe = feat.shaderResourceResidency ? COMP_PIPE(buf_res_spv) : COMP_PIPE(buf_spv);
   return s;
}

/* blocks[p]: 64 KiB block of m for page p, -1 unbinds, -2 leaves the page alone. */
static void
bind_pages(const struct sbuf *s, VkDeviceMemory m, const int blocks[NPAGE])
{
   VkSparseMemoryBind b[NPAGE];
   uint32_t n = 0;
   for (uint32_t p = 0; p < NPAGE; p++)
      if (blocks[p] > -2)
         b[n++] = (VkSparseMemoryBind){ .resourceOffset = p * PAGE, .size = PAGE,
                                        .memory = blocks[p] < 0 ? VK_NULL_HANDLE : m,
                                        .memoryOffset = blocks[p] < 0 ? 0 : (VkDeviceSize)blocks[p] * PAGE };
   VkSparseBufferMemoryBindInfo bi = { s->b.b, n, b };
   queue_bind(&(VkBindSparseInfo){ .sType = VK_STRUCTURE_TYPE_BIND_SPARSE_INFO, .bufferBindCount = 1, .pBufferBinds = &bi });
}

enum { BUF_STORE, BUF_LOAD, BUF_FETCH };
static void
cmd_buf(const struct sbuf *s, uint32_t mode, uint32_t page, uint32_t pages, uint32_t seed, struct buf out)
{
   struct { uint32_t mode, first, count, seed; } pc = { mode, page * PW, pages * PW, seed };
   dispatch(buf_pipe, CSET({ .slot = 2, .buffer = out.b }, { .slot = 3, .buffer = s->b.b }, { .slot = 4, .texel = s->v }), &pc,
            sizeof(pc), pages * PW / 64, 1);
}

/* Page `page` of a whole-buffer read against data stored at page `src` with `seed` (0 = zeros). */
static uint32_t
check_page(const uint32_t *o, uint32_t page, uint32_t src, uint32_t seed, int want_res, char *msg, size_t nmsg)
{
   uint32_t bad = 0;
   for (uint32_t i = 0; i < PW; i++) {
      const uint32_t *t = o + (page * PW + i) * 2;
      uint32_t want = seed ? pat(src * PW + i, 7, seed) : 0;
      if (t[0] == want && (want_res < 0 || t[1] == (uint32_t)want_res))
         continue;
      if (!bad++ && !msg[0])
         snprintf(msg, nmsg, "page %u word %u: got 0x%08x resident %u, want 0x%08x resident %s", page, i, t[0], t[1], want,
                  want_res < 0 ? "any" : want_res ? "1" : "0");
   }
   return bad;
}

static void
case_residency_buffer(void)
{
   if (no_sparse_buffer(cur_case) || missing(feat.shaderResourceResidency, cur_case, "shaderResourceResidency"))
      return;
   struct sbuf s = sparse_buffer(0);
   struct buf out = host_buf(NPAGE * PAGE * 2);
   bind_pages(&s, alloc_mem(2 * PAGE, s.b.mr.memoryTypeBits, 0), (int[]){ 0, -1, 1, -1 });
   begin();
   cmd_buf(&s, BUF_STORE, 0, 1, 1, out);
   cmd_buf(&s, BUF_STORE, 2, 1, 1, out);
   cmd_buf(&s, BUF_FETCH, 0, NPAGE, 0, out);
   submit();
   uint32_t bad = 0;
   char msg[200] = "";
   for (uint32_t p = 0; p < NPAGE; p++) {
      if (!(p & 1)) {
         bad += check_page(out.map, p, p, 1, 1, msg, sizeof(msg));
         continue;
      }
      for (uint32_t i = 0; i < PW; i++) /* the value is only defined with residencyNonResidentStrict */
         if (out.map[(p * PW + i) * 2 + 1] && !bad++ && !msg[0])
            snprintf(msg, sizeof(msg), "page %u word %u is unbound but reported resident", p, i);
   }
   verdict(cur_case, bad, msg, "unbound pages non-resident, bound pages resident with their data");
}

/* ---- non-resident strict ---- */
static int
not_strict(const char *name)
{
   return missing(props.sparseProperties.residencyNonResidentStrict, name, "residencyNonResidentStrict");
}

static uint32_t
check_checker(const struct simg *s, const uint32_t *o, uint32_t bound_seed, char *msg, size_t nmsg)
{
   uint32_t bad = 0;
   for (uint32_t y = 0; y < TY; y++)
      for (uint32_t x = 0; x < TX; x++)
         bad += check_tile(s, o, x, y, x, y, IS_BOUND(x, y) ? bound_seed : 0, -1, msg, nmsg);
   return bad;
}

static void
case_strict_image(void)
{
   if (no_sparse_image(cur_case) || not_strict(cur_case))
      return;
   image_pipes();
   struct simg s = checker_image(IMG_USAGE);
   struct buf out[4];
   for (int i = 0; i < 4; i++)
      out[i] = host_buf(s.w * s.h * 8);
   begin();
   for (uint32_t y = 0; y < TY; y++)
      for (uint32_t x = 0; x < TX; x++)
         if (IS_BOUND(x, y))
            cmd_fill(&s, x, y, 1, 1, 1);
   cmd_read(&s, 0, RD_FETCH, out[0]);
   cmd_read(&s, 0, RD_IMAGE, out[1]);
   cmd_fill(&s, 0, 0, TX, TY, 2); /* also stores to every unbound tile */
   cmd_read(&s, 0, RD_FETCH, out[2]);
   submit();
   begin(); /* a later submission: nothing may surface after caches were written back */
   cmd_read(&s, 0, RD_IMAGE, out[3]);
   submit();
   char m0[200] = "", m1[200] = "";
   uint32_t b0 = check_checker(&s, out[0].map, 1, m0, sizeof(m0)) + check_checker(&s, out[1].map, 1, m0, sizeof(m0));
   uint32_t b1 = check_checker(&s, out[2].map, 2, m1, sizeof(m1)) + check_checker(&s, out[3].map, 2, m1, sizeof(m1));
   verdict("strict.image_load", b0, m0, "fetch and image load give 0 on unbound tiles");
   verdict("strict.image_store", b1, m1, "stores to unbound tiles dropped, bound tiles updated");
}

static void
case_strict_rt(void)
{
   if (no_sparse_image(cur_case) || not_strict(cur_case))
      return;
   image_pipes();
   struct simg s = checker_image(RT_USAGE);
   struct buf out = host_buf(s.w * s.h * 8);
   VkPipeline p = GFX_PIPE(full_vs_spv, pat_fs_spv, ((struct gfx){ RGBA8, VK_SAMPLE_COUNT_1_BIT, 0, 0 }));
   begin();
   cmd_draw_fill(&s, p, 0, 0, TX, TY, 1);
   cmd_read(&s, 0, RD_FETCH, out);
   submit();
   char msg[200] = "";
   verdict(cur_case, check_checker(&s, out.map, 1, msg, sizeof(msg)), msg, "rendering to unbound tiles dropped");
}

static void
case_strict_buffer(void)
{
   if (no_sparse_buffer(cur_case) || not_strict(cur_case))
      return;
   struct sbuf s = sparse_buffer(0);
   struct buf out[3];
   for (int i = 0; i < 3; i++)
      out[i] = host_buf(NPAGE * PAGE * 2);
   VkDeviceMemory m = alloc_mem(3 * PAGE, s.b.mr.memoryTypeBits, 0);
   bind_pages(&s, m, (int[]){ 0, -1, 1, -1 });
   /* Block 2 gets known data through an ordinary buffer; it is bound to page 1 only after the dropped stores. */
   VkMemoryRequirements mr;
   VkBuffer plain = create_buffer(PAGE, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, 0, &mr);
   struct sbuf dst = { .b.b = plain };
   int can_seed = (mr.memoryTypeBits & s.b.mr.memoryTypeBits) == s.b.mr.memoryTypeBits && mr.size <= PAGE;
   if (can_seed) {
      VKC(p_BindBufferMemory(dev, plain, m, 2 * PAGE));
      VkBufferViewCreateInfo ci = { .sType = VK_STRUCTURE_TYPE_BUFFER_VIEW_CREATE_INFO, .buffer = s.b.b,
                                    .format = VK_FORMAT_R32_UINT, .range = PAGE };
      VKC(p_CreateBufferView(dev, &ci, NULL, &dst.v));
      TRACK(O_BVIEW, dst.v);
   }
   begin();
   cmd_buf(&s, BUF_STORE, 0, NPAGE, 1, out[0]); /* pages 1 and 3 are unbound */
   cmd_buf(&s, BUF_LOAD, 0, NPAGE, 0, out[0]);
   cmd_buf(&s, BUF_FETCH, 0, NPAGE, 0, out[1]);
   if (can_seed)
      cmd_buf(&dst, BUF_STORE, 0, 1, 3, out[2]);
   submit();
   uint32_t bad = 0;
   char msg[200] = "";
   for (int i = 0; i < 2; i++)
      for (uint32_t p = 0; p < NPAGE; p++)
         bad += check_page(out[i].map, p, p, p & 1 ? 0 : 1, -1, msg, sizeof(msg));
   verdict("strict.buffer", bad, msg, "SSBO and texel buffer loads give 0 on unbound pages, stores to them dropped");
   if (!can_seed) {
      report(T_SKIP, "strict.buffer_bind_after_store", "plain and sparse buffers share no memory type");
      return;
   }
   bind_pages(&s, m, (int[]){ -2, 2, -2, -2 });
   begin();
   cmd_buf(&s, BUF_LOAD, 0, NPAGE, 0, out[2]);
   submit();
   msg[0] = '\0';
   bad = check_page(out[2].map, 1, 0, 3, -1, msg, sizeof(msg)) + check_page(out[2].map, 0, 0, 1, -1, msg, sizeof(msg)) +
         check_page(out[2].map, 2, 2, 1, -1, msg, sizeof(msg)) + check_page(out[2].map, 3, 3, 0, -1, msg, sizeof(msg));
   verdict("strict.buffer_bind_after_store", bad, msg, "a page bound later shows the memory, not the dropped store");
}

/* ---- rebind ---- */
/* X_same_tile: unbind, use another block in the tile, bind the first block again: same resource, same location, so the
 * bytes must be unchanged with plain sparseResidencyImage2D.
 * X_other_tile: the block moves to another tile of the image. Vulkan promises the texels only for resources created with
 * SPARSE_ALIASED ("data consistent" access from several locations); D3D12 always needs it. Without the feature the case
 * is run for information and reported as SKIP. */
static void
rebind_image(int as_rt)
{
   char same[40], other[40], m0[200] = "", m1[200] = "";
   snprintf(same, sizeof(same), "%s_same_tile", cur_case);
   snprintf(other, sizeof(other), "%s_other_tile", cur_case);
   if (no_sparse_image(cur_case))
      return;
   image_pipes();
   VkPipeline draw = as_rt ? GFX_PIPE(full_vs_spv, pat_fs_spv, ((struct gfx){ RGBA8, VK_SAMPLE_COUNT_1_BIT, 0, 0 }))
                           : VK_NULL_HANDLE;
   struct simg s = sparse_image(RGBA8, TX, TY, 0, as_rt ? RT_USAGE : IMG_USAGE,
                                feat.sparseResidencyAliased ? VK_IMAGE_CREATE_SPARSE_ALIASED_BIT : 0);
   struct buf out[4];
   for (int i = 0; i < 4; i++)
      out[i] = host_buf(s.w * s.h * 8);
   VkDeviceMemory m = tile_mem(&s.mr, 2);
   /* Block 0 = pattern 1, block 1 = pattern 2, both written while bound at tile (0,0). */
   for (int k = 0; k < 2; k++) {
      tile(&s, 0, 0, 0, m, k);
      bind_tiles(&s);
      begin();
      if (as_rt)
         cmd_draw_fill(&s, draw, 0, 0, 1, 1, 1 + (uint32_t)k);
      else
         cmd_fill(&s, 0, 0, 1, 1, 1 + (uint32_t)k);
      submit();
   }
   for (int k = 0; k < 2; k++) {
      tile(&s, 0, 0, 0, m, k);
      bind_tiles(&s);
      begin();
      cmd_read(&s, 0, RD_FETCH, out[k]);
      submit();
   }
   uint32_t b0 = check_tile(&s, out[0].map, 0, 0, 0, 0, 1, -1, m0, sizeof(m0)) +
                 check_tile(&s, out[1].map, 0, 0, 0, 0, 2, -1, m0, sizeof(m0));
   verdict(same, b0, m0, "data intact after unbind and rebind at the same tile");

   /* Block 0 to (2,1), block 1 to (1,0), then both exchanged in one vkQueueBindSparse. */
   tile(&s, 0, 0, 0, m, -1);
   tile(&s, 0, 2, 1, m, 0);
   tile(&s, 0, 1, 0, m, 1);
   bind_tiles(&s);
   begin();
   cmd_read(&s, 0, RD_FETCH, out[2]);
   submit();
   tile(&s, 0, 2, 1, m, 1);
   tile(&s, 0, 1, 0, m, 0);
   bind_tiles(&s);
   begin();
   cmd_read(&s, 0, RD_FETCH, out[3]);
   submit();
   uint32_t b1 = check_tile(&s, out[2].map, 2, 1, 0, 0, 1, -1, m1, sizeof(m1)) +
                 check_tile(&s, out[2].map, 1, 0, 0, 0, 2, -1, m1, sizeof(m1)) +
                 check_tile(&s, out[3].map, 2, 1, 0, 0, 2, -1, m1, sizeof(m1)) +
                 check_tile(&s, out[3].map, 1, 0, 0, 0, 1, -1, m1, sizeof(m1));
   if (feat.sparseResidencyAliased)
      verdict(other, b1, m1, "data follows the memory to other tiles, also when two tiles are exchanged");
   else
      report(T_SKIP, other, "sparseResidencyAliased not advertised, so Vulkan does not promise this; observed: %s",
             b1 ? m1 : "data kept");
}

static void case_rebind_store(void) { rebind_image(0); }
static void case_rebind_rt(void) { rebind_image(1); }

/* Buffers interpret memory the same way everywhere (host-accessible aliases), so no ALIASED flag is needed. */
static void
case_rebind_buffer(void)
{
   if (no_sparse_buffer(cur_case))
      return;
   struct sbuf s = sparse_buffer(0);
   struct buf out[2] = { host_buf(NPAGE * PAGE * 2), host_buf(NPAGE * PAGE * 2) };
   VkDeviceMemory m = alloc_mem(2 * PAGE, s.b.mr.memoryTypeBits, 0);
   bind_pages(&s, m, (int[]){ 0, 1, -1, -1 });
   begin();
   cmd_buf(&s, BUF_STORE, 0, 2, 1, out[0]);
   submit();
   bind_pages(&s, m, (int[]){ 1, 0, -2, -2 });
   begin();
   cmd_buf(&s, BUF_LOAD, 0, 2, 0, out[0]);
   submit();
   bind_pages(&s, m, (int[]){ -1, -1, 1, 0 });
   begin();
   cmd_buf(&s, BUF_LOAD, 2, 2, 0, out[1]); /* pages 2 and 3 land at output pages 0 and 1 */
   submit();
   char msg[200] = "";
   uint32_t bad = 0;
   for (int i = 0; i < 2; i++)
      bad += check_page(out[i].map, 0, 1, 1, -1, msg, sizeof(msg)) + check_page(out[i].map, 1, 0, 1, -1, msg, sizeof(msg));
   verdict(cur_case, bad, msg, "data follows the memory to other pages");
}

/* ---- aliasing ---- */
static void
case_alias_image(void)
{
   if (no_sparse_image(cur_case) || missing(feat.sparseResidencyAliased, cur_case, "sparseResidencyAliased"))
      return;
   image_pipes();
   struct simg a = sparse_image(RGBA8, TX, TY, 0, IMG_USAGE, VK_IMAGE_CREATE_SPARSE_ALIASED_BIT);
   struct simg b = sparse_image(RGBA8, TX, TY, 0, IMG_USAGE, VK_IMAGE_CREATE_SPARSE_ALIASED_BIT);
   struct buf out[2] = { host_buf(a.w * a.h * 8), host_buf(a.w * a.h * 8) };
   VkDeviceMemory m = tile_mem(&a.mr, 1);
   tile(&a, 0, 0, 0, m, 0);
   bind_tiles(&a);
   tile(&b, 0, 2, 1, m, 0); /* a different tile of the second image */
   bind_tiles(&b);
   begin(); /* no bind and no submission boundary between write and read: only the barrier */
   cmd_fill(&a, 0, 0, 1, 1, 1);
   cmd_read(&b, 0, RD_FETCH, out[0]);
   cmd_fill(&b, 2, 1, 1, 1, 2);
   cmd_read(&a, 0, RD_FETCH, out[1]);
   submit();
   char msg[200] = "";
   uint32_t bad = check_tile(&b, out[0].map, 2, 1, 0, 0, 1, -1, msg, sizeof(msg)) +
                  check_tile(&a, out[1].map, 0, 0, 2, 1, 2, -1, msg, sizeof(msg));
   verdict(cur_case, bad, msg, "writes visible through the other image in both directions");
}

static void
case_alias_buffer(void)
{
   if (no_sparse_buffer(cur_case) || missing(feat.sparseResidencyAliased, cur_case, "sparseResidencyAliased"))
      return;
   struct sbuf a = sparse_buffer(VK_BUFFER_CREATE_SPARSE_ALIASED_BIT), b = sparse_buffer(VK_BUFFER_CREATE_SPARSE_ALIASED_BIT);
   struct buf out[2] = { host_buf(NPAGE * PAGE * 2), host_buf(NPAGE * PAGE * 2) };
   VkDeviceMemory m = alloc_mem(PAGE, a.b.mr.memoryTypeBits, 0);
   bind_pages(&a, m, (int[]){ 0, -1, -1, -1 });
   bind_pages(&b, m, (int[]){ -1, -1, 0, -1 });
   begin();
   cmd_buf(&a, BUF_STORE, 0, 1, 1, out[0]);
   cmd_buf(&b, BUF_LOAD, 2, 1, 0, out[0]);
   cmd_buf(&b, BUF_STORE, 2, 1, 2, out[1]);
   cmd_buf(&a, BUF_LOAD, 0, 1, 0, out[1]);
   submit();
   char msg[200] = "";
   uint32_t bad = check_page(out[0].map, 0, 0, 1, -1, msg, sizeof(msg)) + check_page(out[1].map, 0, 2, 2, -1, msg, sizeof(msg));
   verdict(cur_case, bad, msg, "writes visible through the other buffer in both directions");
}

/* ---- BC ---- */
/* Reference decode of one block and the allowed error per channel, both in 0..255 units.
 * D3D11.3 functional spec 19.5.2: BC1/BC3 may differ from the reference by 1/255 + 0.03 * |endpoint_0 - endpoint_1|
 * (this is what allows a transcoding or emulated decoder), values that decode to 0.0 or 1.0 are exact, and BC7 is bit
 * accurate. The shader's rounding to 8 bits adds 0.5 where a tolerance applies. */
struct texel { float c[4], tol[4]; };

static void
decode_bc1(const uint8_t *b, int opaque4, struct texel out[16])
{
   uint32_t c0 = b[0] | b[1] << 8, c1 = b[2] | b[3] << 8;
   float e[2][3] = { { (c0 >> 11) / 31.f, (c0 >> 5 & 63) / 63.f, (c0 & 31) / 31.f },
                     { (c1 >> 11) / 31.f, (c1 >> 5 & 63) / 63.f, (c1 & 31) / 31.f } };
   int four = opaque4 || c0 > c1;
   for (int i = 0; i < 16; i++) {
      int ix = b[4 + i / 4] >> (i % 4 * 2) & 3;
      float w = ix == 0 ? 0 : ix == 1 ? 1 : four ? (float)(ix - 1) / 3 : 0.5f;
      int black = ix == 3 && !four;
      for (int c = 0; c < 3; c++) {
         float v = black ? 0 : e[0][c] * (1 - w) + e[1][c] * w;
         out[i].c[c] = v * 255;
         out[i].tol[c] = v == 0 || v == 1 ? 0 : 1.5f + 0.03f * 255 * fabsf(e[0][c] - e[1][c]);
      }
      out[i].c[3] = black ? 0 : 255;
      out[i].tol[3] = 0;
   }
}

static uint32_t
bits(const uint8_t *b, uint32_t pos, uint32_t n)
{
   uint32_t v = 0;
   for (uint32_t i = 0; i < n; i++)
      v |= (uint32_t)(b[(pos + i) / 8] >> ((pos + i) % 8) & 1) << i;
   return v;
}

static void
decode_block(VkFormat f, const uint8_t *b, struct texel out[16])
{
   if (f == VK_FORMAT_BC1_RGBA_UNORM_BLOCK) {
      decode_bc1(b, 0, out);
   } else if (f == VK_FORMAT_BC2_UNORM_BLOCK) {
      decode_bc1(b + 8, 1, out);
      for (uint32_t i = 0; i < 16; i++) { /* 4-bit alpha, exact at 0 and 1; no endpoints, so only the absolute error */
         uint32_t a = bits(b, i * 4, 4);
         out[i].c[3] = a * 17.f;
         out[i].tol[3] = a == 0 || a == 15 ? 0 : 1.5f;
      }
   } else if (f == VK_FORMAT_BC3_UNORM_BLOCK) {
      decode_bc1(b + 8, 1, out);
      float a0 = b[0], a1 = b[1];
      for (uint32_t i = 0; i < 16; i++) {
         uint32_t ix = bits(b, 16 + i * 3, 3);
         float v = ix == 0 ? a0 : ix == 1 ? a1 : a0 > a1 ? ((8 - ix) * a0 + (ix - 1) * a1) / 7
                   : ix < 6 ? ((6 - ix) * a0 + (ix - 1) * a1) / 5 : ix == 6 ? 0 : 255;
         out[i].c[3] = v;
         out[i].tol[3] = v == 0 || v == 255 ? 0 : 1.5f + 0.03f * fabsf(a0 - a1);
      }
   } else { /* BC7 mode 6: one subset, 7-bit RGBA endpoints + p-bit, 4-bit indices */
      static const uint32_t w4[16] = { 0, 4, 9, 13, 17, 21, 26, 30, 34, 38, 43, 47, 51, 55, 60, 64 };
      for (uint32_t i = 0; i < 16; i++) {
         uint32_t w = w4[i ? bits(b, 64 + i * 4, 4) : bits(b, 65, 3)];
         for (uint32_t c = 0; c < 4; c++) {
            uint32_t e0 = bits(b, 7 + c * 14, 7) << 1 | bits(b, 63, 1), e1 = bits(b, 14 + c * 14, 7) << 1 | bits(b, 64, 1);
            out[i].c[c] = (float)((e0 * (64 - w) + e1 * w + 32) >> 6);
            out[i].tol[c] = 0;
         }
      }
   }
}

/* BC4, BC5 and BC6H: compared as floats, not as 8-bit values. */
static int bc_wide(VkFormat f) { return f >= VK_FORMAT_BC4_UNORM_BLOCK && f <= VK_FORMAT_BC6H_SFLOAT_BLOCK; }
static uint32_t bc_size(VkFormat f)
{
   return f == VK_FORMAT_BC1_RGBA_UNORM_BLOCK || f == VK_FORMAT_BC4_UNORM_BLOCK || f == VK_FORMAT_BC4_SNORM_BLOCK ? 8 : 16;
}

/* One channel of BC4/BC5. Functional spec 19.5.9 and 19.5.10: absolute error 1/65535 (UNORM) or 1/32767 (SNORM), plus
 * 0.03 * |endpoint_0 - endpoint_1|; 0, 1 and -1 are exact. The endpoints are given the absolute error only. */
static void
decode_bc4(const uint8_t *b, int snorm, int c, struct texel out[16])
{
   float a0 = snorm ? fmaxf((int8_t)b[0], -127) / 127 : b[0] / 255.f, a1 = snorm ? fmaxf((int8_t)b[1], -127) / 127 : b[1] / 255.f;
   int more = snorm ? (int8_t)b[0] > (int8_t)b[1] : b[0] > b[1];
   for (uint32_t i = 0; i < 16; i++) {
      uint32_t ix = bits(b, 16 + i * 3, 3);
      float v = ix == 0 ? a0 : ix == 1 ? a1 : more ? ((8 - ix) * a0 + (ix - 1) * a1) / 7
                : ix < 6 ? ((6 - ix) * a0 + (ix - 1) * a1) / 5 : ix == 6 ? (snorm ? -1.f : 0.f) : 1.f;
      out[i].c[c] = v;
      out[i].tol[c] = v == 0 || fabsf(v) == 1 ? 0 : (snorm ? 1 / 32767.f : 1 / 65535.f) + (ix < 2 ? 0 : 0.03f * fabsf(a0 - a1));
   }
}

/* Mode 11 of BC6H: one region, 10-bit endpoints without deltas, 4-bit indices. Bit accurate (19.5.13). */
static void
decode_bc6h(const uint8_t *b, int sf, struct texel out[16])
{
   static const int w4[16] = { 0, 4, 9, 13, 17, 21, 26, 30, 34, 38, 43, 47, 51, 55, 60, 64 };
   for (uint32_t c = 0; c < 3; c++) {
      int e[2];
      for (uint32_t k = 0; k < 2; k++) {
         int v = (int)bits(b, 5 + 30 * k + 10 * c, 10), neg = 0;
         if (sf) {
            v = v & 512 ? v - 1024 : v;
            neg = v < 0;
            v = neg ? -v : v;
            v = v == 0 ? 0 : v >= 511 ? 0x7fff : ((v << 15) + 0x4000) >> 9;
            v = neg ? -v : v;
         } else {
            v = v == 0 ? 0 : v == 1023 ? 0xffff : ((v << 16) + 0x8000) >> 10;
         }
         e[k] = v;
      }
      for (uint32_t i = 0; i < 16; i++) {
         int w = w4[i ? bits(b, 64 + i * 4, 4) : bits(b, 65, 3)];
         int v = (e[0] * (64 - w) + e[1] * w + 32) >> 6;
         int half = sf ? (v < 0 ? -v : v) * 31 >> 5 : v * 31 >> 6;
         float m = half >> 10 ? ldexpf(1024 + (half & 1023), (half >> 10) - 25) : ldexpf(half, -24);
         out[i].c[c] = sf && v < 0 ? -m : m;
         out[i].tol[c] = 0;
      }
   }
}

static void
decode_wide(VkFormat f, const uint8_t *b, struct texel out[16])
{
   memset(out, 0, 16 * sizeof(*out));
   if (f >= VK_FORMAT_BC6H_UFLOAT_BLOCK) {
      decode_bc6h(b, f == VK_FORMAT_BC6H_SFLOAT_BLOCK, out);
      return;
   }
   int snorm = f == VK_FORMAT_BC4_SNORM_BLOCK || f == VK_FORMAT_BC5_SNORM_BLOCK;
   decode_bc4(b, snorm, 0, out);
   if (f >= VK_FORMAT_BC5_UNORM_BLOCK)
      decode_bc4(b + 8, snorm, 1, out);
}

/* A different, valid block for every position and mip. */
static void
encode_block(VkFormat f, uint32_t bx, uint32_t by, uint32_t lod, uint8_t *b)
{
   uint32_t r[4];
   for (uint32_t i = 0; i < 4; i++)
      r[i] = pat(bx, by, 100 + lod * 4 + i);
   memcpy(b, r, bc_size(f)); /* any bits are a valid BC1 to BC5 block */
   if (bc_wide(f) && f < VK_FORMAT_BC6H_UFLOAT_BLOCK && (bx + by) & 1)
      for (uint32_t o = 0; o < bc_size(f); o += 8)
         b[o + 1] = (uint8_t)(b[o] + (by & 2 ? 1 : -1)); /* close endpoints: hardly any error allowed */
   if (f == VK_FORMAT_BC4_SNORM_BLOCK || f == VK_FORMAT_BC5_SNORM_BLOCK)
      for (uint32_t o = 0; o < bc_size(f); o += 8)
         if (b[o] == 0x81 && b[o + 1] == 0x80)
            b[o + 1] = 0x82; /* RGTC leaves the block mode undefined for the endpoints -127, -128 */
   if (f == VK_FORMAT_BC6H_UFLOAT_BLOCK || f == VK_FORMAT_BC6H_SFLOAT_BLOCK)
      b[0] = (uint8_t)((b[0] & 0xe0) | 3); /* mode 11 */
   if (f == VK_FORMAT_BC7_UNORM_BLOCK)
      b[0] = (uint8_t)((b[0] & 0x80) | 0x40); /* mode 6 */
}

struct bc {
   struct simg s;
   VkFormat f;
   struct buf up, out;
   VkDeviceSize off[16]; /* upload offset per mip */
};

/* Uploads one tile of mip 0 or 1, or a whole smaller mip. */
static void
bc_upload(struct bc *t, uint32_t lod, uint32_t tx, uint32_t ty)
{
   uint32_t w = mipdim(t->s.w, lod), h = mipdim(t->s.h, lod), bs = bc_size(t->f);
   int tail = lod >= 2;
   uint32_t x = tail ? 0 : tx * t->s.gw, y = tail ? 0 : ty * t->s.gh;
   VkBufferImageCopy c = { .bufferOffset = t->off[lod] + (VkDeviceSize)(y / 4 * ((w + 3) / 4) + x / 4) * bs,
                           .bufferRowLength = (w + 3) / 4 * 4, .bufferImageHeight = (h + 3) / 4 * 4,
                           .imageSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, lod, 0, 1 },
                           .imageOffset = { (int32_t)x, (int32_t)y, 0 },
                           .imageExtent = { tail ? w : t->s.gw, tail ? h : t->s.gh, 1 } };
   p_CmdCopyBufferToImage(cmd, t->up.b, t->s.im.i, VK_IMAGE_LAYOUT_GENERAL, 1, &c);
   barrier();
}

/* bound: bit per tile of mip 0 (x + 2 * y), bit 4 = mip 1. Mips 2 and up are always bound. */
static int
bc_check(struct bc *t, uint32_t bound, const char *step, char *msg, size_t nmsg)
{
   uint32_t bs = bc_size(t->f), bad = 0;
   const int wide = bc_wide(t->f);
   for (uint32_t lod = 0; lod < t->s.mips; lod++) {
      uint32_t w = mipdim(t->s.w, lod), h = mipdim(t->s.h, lod);
      begin();
      cmd_read(&t->s, lod, RD_FETCH, t->out);
      submit();
      for (uint32_t by = 0; by < (h + 3) / 4; by++)
         for (uint32_t bx = 0; bx < (w + 3) / 4; bx++) {
            struct texel ref[16];
            int is_bound = lod > 1 || (lod == 1 ? bound >> 4 & 1 : bound >> (bx * 4 / t->s.gw + by * 4 / t->s.gh * 2) & 1);
            (wide ? decode_wide : decode_block)(t->f, (const uint8_t *)t->up.map + t->off[lod] + (by * ((w + 3) / 4) + bx) * bs, ref);
            for (uint32_t i = 0; i < 16; i++) {
               uint32_t x = bx * 4 + i % 4, y = by * 4 + i / 4;
               if (x >= w || y >= h)
                  continue;
               if (wide) {
                  const uint32_t *o = t->out.map + (y * w + x) * 4;
                  float g[3];
                  memcpy(g, o, sizeof(g));
                  int ok = !feat.shaderResourceResidency || (o[3] & 1) == (uint32_t)is_bound;
                  if (is_bound) {
                     ok &= o[3] >> 1;
                     for (int c = 0; c < 3; c++)
                        ok &= fabsf(g[c] - ref[i].c[c]) <= ref[i].tol[c] + 1e-6f * (ref[i].tol[c] > 0);
                  } else if (props.sparseProperties.residencyNonResidentStrict) {
                     ok &= !g[0] && !g[1] && !g[2];
                  }
                  if (!ok && !bad++)
                     snprintf(msg, nmsg, "%s: mip %u texel %u,%u (%s): got %.8g,%.8g,%.8g resident %u, want %.8g,%.8g,%.8g",
                              step, lod, x, y, is_bound ? "bound" : "unbound", g[0], g[1], g[2], o[3] & 1,
                              is_bound ? ref[i].c[0] : 0., is_bound ? ref[i].c[1] : 0., is_bound ? ref[i].c[2] : 0.);
                  continue;
               }
               const uint32_t *o = t->out.map + (y * w + x) * 2;
               const uint8_t *g = (const uint8_t *)o;
               int ok = !feat.shaderResourceResidency || o[1] == (uint32_t)is_bound;
               if (is_bound) {
                  for (int c = 0; c < 4; c++)
                     ok &= fabsf(g[c] - ref[i].c[c]) <= ref[i].tol[c];
               } else if (props.sparseProperties.residencyNonResidentStrict) {
                  /* Zero bytes decode to opaque black in BC1; D3D asks for 0 in every channel. Both are accepted. */
                  ok &= !g[0] && !g[1] && !g[2] && (!g[3] || g[3] == 255);
               }
               if (!ok && !bad++)
                  snprintf(msg, nmsg, "%s: mip %u texel %u,%u (%s): got %u,%u,%u,%u resident %u, want %.1f,%.1f,%.1f,%.1f",
                           step, lod, x, y, is_bound ? "bound" : "unbound", g[0], g[1], g[2], g[3], o[1],
                           is_bound ? ref[i].c[0] : 0., is_bound ? ref[i].c[1] : 0., is_bound ? ref[i].c[2] : 0.,
                           is_bound ? ref[i].c[3] : 0.);
            }
         }
   }
   if (bad)
      report(T_FAIL, cur_case, "mismatch=%u, first: %s", bad, msg);
   return (int)bad;
}

/* Mip 1 goes to a buffer and to a plain image with a texel per block, is overwritten, and comes back from the plain image.
 * Returns the number of wrong bytes in the buffers; the caller checks the texels. */
static uint32_t
bc_copies(struct bc *t)
{
   uint32_t bs = bc_size(t->f), w = t->s.gw, h = t->s.gh, bad = 0;
   VkDeviceSize n = (VkDeviceSize)(w / 4) * (h / 4) * bs;
   struct img p = plain_image(bs == 8 ? VK_FORMAT_R32G32_UINT : VK_FORMAT_R32G32B32A32_UINT, w / 4, h / 4, 1, 1,
                              VK_SAMPLE_COUNT_1_BIT,
                              VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT,
                              VK_IMAGE_VIEW_TYPE_2D);
   struct buf out = host_buf(3 * n), junk = host_buf(n);
   const uint8_t *want = (const uint8_t *)t->up.map + t->off[1], *got = (const uint8_t *)out.map;
   VkBufferImageCopy lin[2] = { { .imageSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 1, 0, 1 }, .imageExtent = { w, h, 1 } } };
   VkImageCopy there[2], back[2];
   for (int i = 0; i < 2; i++) { /* the image in two parts, the second does not start at a multiple of 16 texels */
      uint32_t x = i ? 20 : 0, pw = i ? w - 20 : 20;
      there[i] = (VkImageCopy){ .srcSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 1, 0, 1 }, .srcOffset = { (int)x, 0, 0 },
                                .dstSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 }, .dstOffset = { (int)x / 4, 0, 0 },
                                .extent = { pw, h, 1 } };
      back[i] = (VkImageCopy){ .srcSubresource = there[i].dstSubresource, .srcOffset = there[i].dstOffset,
                               .dstSubresource = there[i].srcSubresource, .dstOffset = there[i].srcOffset,
                               .extent = { pw / 4, h / 4, 1 } };
   }
   memset(junk.map, 0x5a, n);
   begin();
   to_general(p.i);
   p_CmdCopyImageToBuffer(cmd, t->s.im.i, VK_IMAGE_LAYOUT_GENERAL, out.b, 1, lin);
   p_CmdCopyImage(cmd, t->s.im.i, VK_IMAGE_LAYOUT_GENERAL, p.i, VK_IMAGE_LAYOUT_GENERAL, 2, there);
   barrier();
   p_CmdCopyBufferToImage(cmd, junk.b, t->s.im.i, VK_IMAGE_LAYOUT_GENERAL, 1, lin);
   lin[1] = lin[0];
   lin[1].bufferOffset = n;
   lin[1].imageSubresource.mipLevel = 0;
   lin[1].imageExtent = (VkExtent3D){ w / 4, h / 4, 1 };
   p_CmdCopyImageToBuffer(cmd, p.i, VK_IMAGE_LAYOUT_GENERAL, out.b, 1, &lin[1]);
   barrier();
   p_CmdCopyImage(cmd, p.i, VK_IMAGE_LAYOUT_GENERAL, t->s.im.i, VK_IMAGE_LAYOUT_GENERAL, 2, back);
   barrier();
   lin[0].bufferOffset = 2 * n;
   p_CmdCopyImageToBuffer(cmd, t->s.im.i, VK_IMAGE_LAYOUT_GENERAL, out.b, 1, lin);
   submit();
   for (uint32_t k = 0; k < 3; k++) {
      uint32_t b = 0, first = 0;
      for (VkDeviceSize i = 0; i < n; i++)
         if (got[k * n + i] != want[i] && !b++)
            first = (uint32_t)i;
      if (b)
         report(T_FAIL, cur_case, "copy %s: %u wrong bytes, first in block %u,%u",
                k == 0 ? "sparse image to buffer" : k == 1 ? "sparse image to plain image" : "plain image to sparse image", b,
                first / bs % (w / 4), first / bs / (w / 4));
      bad += b;
   }
   return bad;
}

static void
bc_case(VkFormat f)
{
   VkImageUsageFlags usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
   if (no_sparse_image(cur_case) || missing(feat.textureCompressionBC, cur_case, "textureCompressionBC") ||
       missing(sparse_format_ok(f, usage, SPARSE_IMG), cur_case, "sparse residency for this format"))
      return;
   image_pipes();
   if (bc_wide(f))
      read_pipe = feat.shaderResourceResidency ? COMP_PIPE(read_wide_res_spv) : COMP_PIPE(read_wide_spv);
   struct bc t = { .f = f, .s = sparse_image(f, 2, 2, 1, usage, 0) }; /* mip 0 = 2x2 tiles, mip 1 = 1 tile, rest = tail */
   if (t.s.col.imageMipTailFirstLod < 2) {
      report(T_FAIL, cur_case, "mip tail starts at mip %u, but mips 0 and 1 are whole tiles", t.s.col.imageMipTailFirstLod);
      return;
   }
   uint32_t bs = bc_size(f);
   VkDeviceSize n = 0;
   for (uint32_t l = 0; l < t.s.mips; l++) {
      t.off[l] = n;
      n += (VkDeviceSize)((mipdim(t.s.w, l) + 3) / 4) * ((mipdim(t.s.h, l) + 3) / 4) * bs;
   }
   t.up = host_buf(n);
   t.out = host_buf((VkDeviceSize)t.s.w * t.s.h * 16);
   for (uint32_t l = 0; l < t.s.mips; l++) {
      uint32_t bw = (mipdim(t.s.w, l) + 3) / 4, bh = (mipdim(t.s.h, l) + 3) / 4;
      for (uint32_t y = 0; y < bh; y++)
         for (uint32_t x = 0; x < bw; x++)
            encode_block(f, x, y, l, (uint8_t *)t.up.map + t.off[l] + (y * bw + x) * bs);
   }
   /* A driver may report no mip tail: the small mips then need tiles of their own. */
   uint32_t first = t.s.col.imageMipTailFirstLod < t.s.mips ? t.s.col.imageMipTailFirstLod : t.s.mips;
   VkDeviceMemory m = tile_mem(&t.s.mr, 3 + first - 2);
   char msg[260] = "";
   for (uint32_t l = 2; l < first; l++)
      tile(&t.s, l, 0, 0, m, (int)(3 + l - 2));
   if (n_tile_binds)
      bind_tiles(&t.s);
   begin();
   for (uint32_t l = 2; l < t.s.mips; l++)
      bc_upload(&t, l, 0, 0);
   submit();
   if (bc_check(&t, 0, "only mips 2 and up bound", msg, sizeof(msg)))
      return;
   tile(&t.s, 1, 0, 0, m, 0);
   bind_tiles(&t.s);
   begin();
   bc_upload(&t, 1, 0, 0);
   submit();
   if (bc_check(&t, 0x10, "mip 1 streamed in", msg, sizeof(msg)))
      return;
   tile(&t.s, 0, 0, 0, m, 1);
   tile(&t.s, 0, 1, 1, m, 2);
   bind_tiles(&t.s);
   begin();
   bc_upload(&t, 0, 0, 0);
   bc_upload(&t, 0, 1, 1);
   submit();
   if (bc_check(&t, 0x19, "half of mip 0 streamed in", msg, sizeof(msg)))
      return;
   tile(&t.s, 1, 0, 0, m, -1);
   tile(&t.s, 0, 1, 1, m, -1);
   bind_tiles(&t.s);
   if (bc_check(&t, 0x01, "mip 1 and one tile evicted", msg, sizeof(msg)))
      return;
   tile(&t.s, 1, 0, 0, m, 0);
   bind_tiles(&t.s);
   if (bc_check(&t, 0x11, "mip 1 bound again without upload", msg, sizeof(msg)))
      return;
   if (bc_copies(&t) || bc_check(&t, 0x11, "mip 1 copied to a plain image and back", msg, sizeof(msg)))
      return;
   report(T_PASS, cur_case, "%u mips, 5 streaming steps, copies, texels within the D3D decode tolerance%s%s", t.s.mips,
          feat.shaderResourceResidency ? ", feedback correct" : " (feedback not advertised)",
          props.sparseProperties.residencyNonResidentStrict ? "" : " (unbound values not checked: not strict)");
}

static void case_bc1(void) { bc_case(VK_FORMAT_BC1_RGBA_UNORM_BLOCK); }
static void case_bc2(void) { bc_case(VK_FORMAT_BC2_UNORM_BLOCK); }
static void case_bc3(void) { bc_case(VK_FORMAT_BC3_UNORM_BLOCK); }
static void case_bc4u(void) { bc_case(VK_FORMAT_BC4_UNORM_BLOCK); }
static void case_bc4s(void) { bc_case(VK_FORMAT_BC4_SNORM_BLOCK); }
static void case_bc5u(void) { bc_case(VK_FORMAT_BC5_UNORM_BLOCK); }
static void case_bc5s(void) { bc_case(VK_FORMAT_BC5_SNORM_BLOCK); }
static void case_bc6u(void) { bc_case(VK_FORMAT_BC6H_UFLOAT_BLOCK); }
static void case_bc6s(void) { bc_case(VK_FORMAT_BC6H_SFLOAT_BLOCK); }
static void case_bc7(void) { bc_case(VK_FORMAT_BC7_UNORM_BLOCK); }

/* ---- sampling ---- */
#define TEX 128u
#define TEX_MIPS 8u

/* TEX x TEX texture; every mip m holds lo(m) and hi(m) = lo(m) + spread in a checkerboard. */
static struct img
mip_texture(VkFormat f, uint32_t spread)
{
   uint32_t texel = f == RGBA8 ? 4 : 1;
   struct img t = plain_image(f, TEX, TEX, TEX_MIPS, 1, VK_SAMPLE_COUNT_1_BIT,
                              VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT, VK_IMAGE_VIEW_TYPE_2D);
   struct buf up = host_buf(TEX * TEX * 2 * texel);
   VkBufferImageCopy c[TEX_MIPS];
   uint32_t off = 0;
   for (uint32_t m = 0; m < TEX_MIPS; m++) {
      uint32_t d = TEX >> m;
      c[m] = (VkBufferImageCopy){ .bufferOffset = off, .imageSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, m, 0, 1 },
                                  .imageExtent = { d, d, 1 } };
      for (uint32_t i = 0; i < d * d; i++)
         memset((uint8_t *)up.map + off + i * texel, (int)(m * 32 + ((i % d + i / d) & 1 ? spread : 0)), texel);
      off += (d * d * texel + 3) & ~3u;
   }
   begin();
   to_general(t.i);
   p_CmdCopyBufferToImage(cmd, up.b, t.i, VK_IMAGE_LAYOUT_GENERAL, TEX_MIPS, c);
   submit();
   return t;
}

static void
case_grad(void)
{
   if (missing(feat.shaderResourceMinLod, cur_case, "shaderResourceMinLod"))
      return;
   need_samplers();
   struct img t = mip_texture(RGBA8, 0);
   static VkSampler tri;
   if (!tri)
      tri = sampler(VK_FILTER_NEAREST, VK_SAMPLER_MIPMAP_MODE_LINEAR, VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE, NULL);
   /* log2 of the gradient length in texels for d/dx and d/dy (-9 = zero gradient), and the LOD clamp. */
   static const float in[][3] = { { 0, 0, 0 }, { 3, 3, 0 }, { 3, 1, 0 }, { 1, 3, 0 }, { 5, -9, 0 }, { -9, 5, 0 }, { 6, 2, 0 },
                                  { 1, 1, 4 }, { 4, 4, 1 }, { 0, 0, 6 }, { 2, 5, 3 }, { 1, 2, 5 }, { 1, 1, 2.5f }, { 0, 0, 4.5f } };
   enum { N = sizeof(in) / sizeof(in[0]) };
   struct buf args = host_buf(N * 20), out = host_buf(N * 12);
   for (int i = 0; i < N; i++) {
      float a[5] = { in[i][0] < 0 ? 0 : exp2f(in[i][0]) / TEX, 0, 0, in[i][1] < 0 ? 0 : exp2f(in[i][1]) / TEX, in[i][2] };
      memcpy(args.map + i * 5, a, sizeof(a));
   }
   begin();
   dispatch(feat.shaderResourceResidency ? COMP_PIPE(grad_res_spv) : COMP_PIPE(grad_spv),
            CSET({ .slot = 0, .view = t.v, .sampler = tri }, { .slot = 2, .buffer = out.b }, { .slot = 3, .buffer = args.b }),
            &(uint32_t){ 0 }, 4, N, 1);
   submit();
   static const char *const names[3] = { "sample.grad", "sample.grad_minlod", "sample.grad_minlod_feedback" };
   for (int k = 0; k < 3; k++) {
      uint32_t bad = 0;
      char msg[200] = "";
      if (k == 2 && missing(feat.shaderResourceResidency, names[k], "shaderResourceResidency"))
         continue;
      for (int i = 0; i < N; i++) {
         float got, base = fmaxf(fmaxf(in[i][0], in[i][1]), 0), want = k ? fmaxf(base, in[i][2]) : base;
         memcpy(&got, out.map + i * 3 + k, 4);
         got = got * 255 / 32; /* back to mips; the least mipmapPrecisionBits Vulkan allows is 4: 1/16, plus rounding */
         if (!(fabsf(got - want) <= 0.1f) && !bad++)
            snprintf(msg, sizeof(msg), "gradients 2^%g, 2^%g texels, clamp %g: sampled LOD %.2f, want %.2f", in[i][0], in[i][1],
                     k ? in[i][2] : 0, got, want);
      }
      verdict(names[k], bad, msg, "LOD = max(log2(longest given gradient), clamp) for 14 inputs");
   }
}

#define LOD_RT 32u
static void
case_minmax(void)
{
   static const struct { const char *n; int mode; } v[3] = { { "implicit", 0 }, { "explicit", 1 }, { "implicit_minlod", 2 } };
   if (missing(feat12.samplerFilterMinmax, cur_case, "samplerFilterMinmax") ||
       missing(props12.filterMinmaxSingleComponentFormats, cur_case, "filterMinmaxSingleComponentFormats"))
      return;
   struct img t = mip_texture(VK_FORMAT_R8_UNORM, 16);
   struct img rt = plain_image(RGBA8, LOD_RT, LOD_RT, 1, 1, VK_SAMPLE_COUNT_1_BIT,
                               VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT, VK_IMAGE_VIEW_TYPE_2D);
   struct gfx g = { RGBA8, VK_SAMPLE_COUNT_1_BIT, 0, 0 };
   VkPipeline p = feat.shaderResourceMinLod ? GFX_PIPE(full_vs_spv, lod_min_fs_spv, g) : GFX_PIPE(full_vs_spv, lod_fs_spv, g);
   struct buf out = host_buf(LOD_RT * LOD_RT * 4);
   begin();
   to_general(rt.i);
   submit();
   for (int mx = 0; mx < 2; mx++) {
      VkSamplerReductionModeCreateInfo rm = { .sType = VK_STRUCTURE_TYPE_SAMPLER_REDUCTION_MODE_CREATE_INFO,
                                              .reductionMode = mx ? VK_SAMPLER_REDUCTION_MODE_MAX : VK_SAMPLER_REDUCTION_MODE_MIN };
      VkSampler smp = sampler(VK_FILTER_LINEAR, VK_SAMPLER_MIPMAP_MODE_NEAREST, VK_SAMPLER_ADDRESS_MODE_REPEAT, &rm);
      for (int k = 0; k < 3; k++) {
         char name[48], msg[200] = "";
         uint32_t bad = 0;
         snprintf(name, sizeof(name), "minmax.%s_%s", mx ? "max" : "min", v[k].n);
         if (v[k].mode == 2 && missing(feat.shaderResourceMinLod, name, "shaderResourceMinLod"))
            continue;
         for (uint32_t lod = 0; lod < 6; lod++) { /* mip 6 and 7 are too small for a 2x2 checkerboard under every pixel */
            /* Implicit: neighbouring pixels are 2^lod texels apart. MinLod: 1 texel apart, clamped to lod. */
            uint32_t step = v[k].mode == 2 ? 0 : lod;
            struct { float scale, lod; int32_t mode; } pc = { exp2f((float)step) / TEX, (float)lod, v[k].mode };
            begin();
            begin_draw(p, rt.v, (VkRect2D){ { 0, 0 }, { LOD_RT, LOD_RT } }, LOD_RT, LOD_RT,
                       CSET({ .slot = 0, .view = t.v, .sampler = smp }), &pc, sizeof(pc));
            p_CmdDraw(cmd, 3, 1, 0, 0);
            p_CmdEndRendering(cmd);
            barrier();
            VkBufferImageCopy c = { .imageSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 }, .imageExtent = { LOD_RT, LOD_RT, 1 } };
            p_CmdCopyImageToBuffer(cmd, rt.i, VK_IMAGE_LAYOUT_GENERAL, out.b, 1, &c);
            submit();
            for (uint32_t i = 0; i < LOD_RT * LOD_RT; i++) {
               uint32_t x = i % LOD_RT, y = i / LOD_RT, got = out.map[i] & 0xff, want = lod * 32 + (mx ? 16 : 0);
               /* MinLod steps are 1/2^lod texel. Within 1/16 texel (the least subTexelPrecisionBits) of a texel centre in
                * both axes the other three texels can have weight 0 and be left out: only the mip is checked there. */
               float n = exp2f((float)lod), fx = fmodf((float)(x + 1) / n, 1), fy = fmodf((float)(y + 1) / n, 1);
               int centre = v[k].mode == 2 && lod && fabsf(fx - 0.5f) <= 0.0625f && fabsf(fy - 0.5f) <= 0.0625f;
               if ((centre ? got / 32 != lod || (got & 31 && (got & 31) != 16) : got != want) && !bad++)
                  snprintf(msg, sizeof(msg), "LOD %u pixel %u,%u: got %u (mip %u), want %u (mip %u)", lod, x, y, got,
                           got / 32, want, lod);
            }
         }
         verdict(name, bad, msg, "mips 0-5 selected, reduction over the 2x2 footprint");
      }
   }
}

/* The first min/max sampler of the device is created after the commands that use it were recorded, and gets into them
 * through an update-after-bind descriptor. Has to run before every other case with a min/max sampler. */
static void
case_minmax_late(void)
{
   if (missing(feat12.samplerFilterMinmax, cur_case, "samplerFilterMinmax") ||
       missing(props12.filterMinmaxSingleComponentFormats, cur_case, "filterMinmaxSingleComponentFormats") ||
       missing(feat12.descriptorBindingSampledImageUpdateAfterBind, cur_case, "descriptorBindingSampledImageUpdateAfterBind"))
      return;
   VkDescriptorSetLayout old_dsl = dsl;
   VkDescriptorPool old_pool = dpool;
   VkPipelineLayout old_pl = pl;
   static const VkDescriptorType types[3] = { VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE,
                                              VK_DESCRIPTOR_TYPE_STORAGE_BUFFER };
   static const VkDescriptorBindingFlags bf[3] = { VK_DESCRIPTOR_BINDING_UPDATE_AFTER_BIND_BIT };
   VkDescriptorSetLayoutBinding lb[3];
   VkDescriptorPoolSize ps[3];
   for (uint32_t i = 0; i < 3; i++) {
      lb[i] = (VkDescriptorSetLayoutBinding){ i, types[i], 1, VK_SHADER_STAGE_COMPUTE_BIT, NULL };
      ps[i] = (VkDescriptorPoolSize){ types[i], 8 };
   }
   VkDescriptorSetLayoutBindingFlagsCreateInfo bfi = { .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_BINDING_FLAGS_CREATE_INFO,
                                                       .bindingCount = 3, .pBindingFlags = bf };
   VkDescriptorSetLayoutCreateInfo li = { .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO, .pNext = &bfi,
                                          .flags = VK_DESCRIPTOR_SET_LAYOUT_CREATE_UPDATE_AFTER_BIND_POOL_BIT,
                                          .bindingCount = 3, .pBindings = lb };
   VKC(p_CreateDescriptorSetLayout(dev, &li, NULL, &dsl));
   VkDescriptorPoolCreateInfo dpi = { .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO,
                                      .flags = VK_DESCRIPTOR_POOL_CREATE_UPDATE_AFTER_BIND_BIT, .maxSets = 8,
                                      .poolSizeCount = 3, .pPoolSizes = ps };
   VKC(p_CreateDescriptorPool(dev, &dpi, NULL, &dpool));
   VkPushConstantRange pcr = { VK_SHADER_STAGE_ALL, 0, 64 };
   VkPipelineLayoutCreateInfo pli = { .sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, .setLayoutCount = 1,
                                      .pSetLayouts = &dsl, .pushConstantRangeCount = 1, .pPushConstantRanges = &pcr };
   VKC(p_CreatePipelineLayout(dev, &pli, NULL, &pl));

   image_pipes();
   struct img t = mip_texture(VK_FORMAT_R8_UNORM, 16);
   struct simg s = { .im = t, .w = TEX, .h = TEX };
   struct buf out = host_buf(TEX * TEX * 8);
   uint32_t bad = 0;
   char msg[200] = "";
   for (uint32_t late = 0; late < 2; late++) { /* without the new sampler: the average, 8 */
      begin();
      cmd_read(&s, 0, RD_LINEAR, out);
      if (late) {
         VkSamplerReductionModeCreateInfo ri = { .sType = VK_STRUCTURE_TYPE_SAMPLER_REDUCTION_MODE_CREATE_INFO,
                                                 .reductionMode = VK_SAMPLER_REDUCTION_MODE_MAX };
         VkDescriptorImageInfo ii = { sampler(VK_FILTER_LINEAR, VK_SAMPLER_MIPMAP_MODE_NEAREST,
                                              VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE, &ri), t.v, VK_IMAGE_LAYOUT_GENERAL };
         p_UpdateDescriptorSets(dev, 1, &(VkWriteDescriptorSet){
            .sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstSet = last_set, .descriptorCount = 1,
            .descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, .pImageInfo = &ii }, 0, NULL);
      }
      submit();
      for (uint32_t i = 0; i < TEX * TEX; i++) {
         uint32_t got = out.map[i * 2] & 0xff, want = late ? 16 : 8;
         if (!out.map[i * 2 + 1] && !bad++)
            snprintf(msg, sizeof(msg), "%s sampler, texel %u,%u: not resident", late ? "late MAX" : "first", i % TEX, i / TEX);
         if (i % TEX == TEX - 1 || i / TEX == TEX - 1) /* the footprint is clamped at the edge */
            continue;
         if ((late ? got != want : got < 7 || got > 9) && !bad++)
            snprintf(msg, sizeof(msg), "%s sampler, texel %u,%u: got %u, want %u", late ? "late MAX" : "first", i % TEX, i / TEX, got, want);
      }
   }
   dsl = old_dsl;
   dpool = old_pool;
   pl = old_pl;
   verdict(cur_case, bad, msg, "a sampler created and bound after recording reduces the 2x2 footprint");
}

/* One step of the image path each, in the order in which they build on each other: the first failure names the cause. */
static struct simg
part_image(int bound, int fill, VkDeviceMemory *mem)
{
   struct simg s = sparse_image(RGBA8, 1, 1, 0, IMG_USAGE, 0);
   if (bound) {
      *mem = tile_mem(&s.mr, 1);
      tile(&s, 0, 0, 0, *mem, 0);
      bind_tiles(&s);
   }
   if (fill) {
      begin();
      cmd_fill(&s, 0, 0, 1, 1, 1);
      submit();
   }
   return s;
}

/* want_res < 0: the shader has no residency code. */
static void
part_read(const struct simg *s, int how, uint32_t seed, int want_res)
{
   char msg[200] = "";
   struct buf out = host_buf(s->w * s->h * 8);
   begin();
   cmd_read(s, 0, how, out);
   submit();
   verdict(cur_case, check_tile(s, out.map, 0, 0, 0, 0, seed, want_res, msg, sizeof(msg)), msg, "every texel is right");
}

static int
part_begin(int res)
{
   if (no_sparse_image(cur_case) || (res && missing(feat.shaderResourceResidency, cur_case, "shaderResourceResidency")))
      return 0;
   image_pipes();
   if (!res)
      read_pipe = COMP_PIPE(read_spv);
   return 1;
}

/* An image that is not sparse. */
static struct simg
part_plain(void)
{
   struct simg s = { .w = 128, .h = 128, .mips = 1, .gw = 128, .gh = 128 };
   s.im = plain_image(RGBA8, s.w, s.h, 1, 1, VK_SAMPLE_COUNT_1_BIT, IMG_USAGE, VK_IMAGE_VIEW_TYPE_2D);
   begin();
   to_general(s.im.i);
   cmd_fill(&s, 0, 0, 1, 1, 1);
   submit();
   return s;
}

static void
case_part_plain(void)
{
   if (!part_begin(0))
      return;
   struct simg s = part_plain();
   part_read(&s, RD_FETCH, 1, -1);
}

/* Stores to a bound tile, checked through a buffer on the same memory: no image read. The texel order is the
 * implementation's, so only the sum of the texels is compared. */
static void
case_part_store(void)
{
   VkDeviceMemory m;
   if (!part_begin(0))
      return;
   struct simg s = part_image(1, 1, &m);
   VkMemoryRequirements mr;
   struct buf out = host_buf(s.mr.alignment);
   VkBuffer b = create_buffer(s.mr.alignment, VK_BUFFER_USAGE_TRANSFER_SRC_BIT, 0, &mr);
   VKC(p_BindBufferMemory(dev, b, m, 0));
   begin();
   p_CmdCopyBuffer(cmd, b, out.b, 1, &(VkBufferCopy){ .size = s.mr.alignment });
   submit();
   uint32_t got = 0, want = 0;
   for (uint32_t y = 0; y < s.gh; y++)
      for (uint32_t x = 0; x < s.gw; x++) {
         want += pat(x, y, 1);
         got += out.map[y * s.gw + x];
      }
   char msg[80];
   snprintf(msg, sizeof(msg), "sum of the texels 0x%08x, want 0x%08x", got, want);
   verdict(cur_case, got != want, msg, "the memory holds every texel");
}

static void
part_fetch(int bound, int how, int res)
{
   VkDeviceMemory m;
   if (!part_begin(res))
      return;
   struct simg s = part_image(bound, bound, &m);
   part_read(&s, how, bound, res ? bound : -1);
}

static void case_part_fetch(void) { part_fetch(1, RD_FETCH, 0); }
static void case_part_fetch_unbound(void) { part_fetch(0, RD_FETCH, 0); }
static void case_part_load(void) { part_fetch(1, RD_IMAGE, 0); }
static void case_part_res_fetch(void) { part_fetch(1, RD_FETCH, 1); }
static void case_part_res_fetch_unbound(void) { part_fetch(0, RD_FETCH, 1); }
static void case_part_res_load(void) { part_fetch(1, RD_IMAGE, 1); }

/* The residency shader on an image that is not sparse. */
static void
case_part_res_plain(void)
{
   if (!part_begin(1))
      return;
   struct simg s = part_plain();
   part_read(&s, RD_FETCH, 1, 1);
}

/* ---- side effects behind the depth buffer ---- */
#define ZDIM 128u
/* Three draws, depth test LESS on a buffer cleared to 0.5: 0.25 on the left half, then 0.375 and 0.3125 everywhere. The
 * last two pass on the right half only; the third would pass on the left if the second had written its depth there. */
static void
depth_side_effects(const char *name, int early)
{
   static const float z[3] = { 0.25f, 0.375f, 0.3125f };
   const uint32_t half = ZDIM * ZDIM / 2;
   const struct gfx g = { .color = RGBA8, .samples = VK_SAMPLE_COUNT_1_BIT, .depth = VK_FORMAT_D16_UNORM };
   VkPipeline p = early ? GFX_PIPE(depth_vs_spv, count_early_fs_spv, g) : GFX_PIPE(depth_vs_spv, count_fs_spv, g);
   struct img col = plain_image(RGBA8, ZDIM, ZDIM, 1, 1, VK_SAMPLE_COUNT_1_BIT,
                                VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT, VK_IMAGE_VIEW_TYPE_2D);
   struct img dep = plain_image(VK_FORMAT_D16_UNORM, ZDIM, ZDIM, 1, 1, VK_SAMPLE_COUNT_1_BIT,
                                VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT, VK_IMAGE_VIEW_TYPE_2D);
   struct buf cnt = host_buf(3 * 4), out = host_buf(ZDIM * ZDIM * 4);
   VkQueryPoolCreateInfo qi = { .sType = VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO, .queryType = VK_QUERY_TYPE_OCCLUSION,
                                .queryCount = 3 };
   VkQueryPool q;
   uint32_t samples[3] = { 0 }, bad = 0;
   char msg[200] = "";

   memset(cnt.map, 0, 3 * 4);
   VKC(p_CreateQueryPool(dev, &qi, NULL, &q));
   begin();
   p_CmdResetQueryPool(cmd, q, 0, 3);
   to_general(col.i);
   VkImageMemoryBarrier zb = { .sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,
                               .dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT,
                               .newLayout = VK_IMAGE_LAYOUT_GENERAL, .srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
                               .dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED, .image = dep.i,
                               .subresourceRange = { VK_IMAGE_ASPECT_DEPTH_BIT, 0, 1, 0, 1 } };
   p_CmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, NULL, 0, NULL,
                        1, &zb);
   bind_set(VK_PIPELINE_BIND_POINT_GRAPHICS, CSET({ .slot = 2, .buffer = cnt.b }));
   VkRenderingAttachmentInfo ca = { .sType = VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO, .imageView = col.v,
                                    .imageLayout = VK_IMAGE_LAYOUT_GENERAL, .loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR,
                                    .storeOp = VK_ATTACHMENT_STORE_OP_STORE };
   VkRenderingAttachmentInfo za = ca;
   za.imageView = dep.v;
   za.clearValue.depthStencil.depth = 0.5f;
   const VkRect2D all = { { 0, 0 }, { ZDIM, ZDIM } }, left = { { 0, 0 }, { ZDIM / 2, ZDIM } };
   VkRenderingInfo ri = { .sType = VK_STRUCTURE_TYPE_RENDERING_INFO, .renderArea = all, .layerCount = 1,
                          .colorAttachmentCount = 1, .pColorAttachments = &ca, .pDepthAttachment = &za };
   VkViewport vp = { 0, 0, ZDIM, ZDIM, 0, 1 };
   p_CmdBeginRendering(cmd, &ri);
   p_CmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, p);
   p_CmdSetViewport(cmd, 0, 1, &vp);
   for (uint32_t i = 0; i < 3; i++) {
      const struct { float z; uint32_t draw; } pc = { z[i], i };
      p_CmdSetScissor(cmd, 0, 1, i ? &all : &left);
      p_CmdPushConstants(cmd, pl, VK_SHADER_STAGE_ALL, 0, sizeof(pc), &pc);
      p_CmdBeginQuery(cmd, q, i, feat.occlusionQueryPrecise ? VK_QUERY_CONTROL_PRECISE_BIT : 0);
      p_CmdDraw(cmd, 3, 1, 0, 0);
      p_CmdEndQuery(cmd, q, i);
   }
   p_CmdEndRendering(cmd);
   barrier();
   p_CmdCopyImageToBuffer(cmd, col.i, VK_IMAGE_LAYOUT_GENERAL, out.b, 1,
                          &(VkBufferImageCopy){ .imageSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 },
                                                .imageExtent = { ZDIM, ZDIM, 1 } });
   submit();
   VKC(p_GetQueryPoolResults(dev, q, 0, 3, sizeof(samples), samples, 4, VK_QUERY_RESULT_WAIT_BIT));
   p_DestroyQueryPool(dev, q, NULL);

   for (uint32_t i = 0; i < 3; i++) {
      const uint32_t want = i && !early ? 2 * half : half;
      if (cnt.map[i] != want && !bad++)
         snprintf(msg, sizeof(msg), "draw %u: the shader ran %u times, want %u", i, cnt.map[i], want);
      if ((feat.occlusionQueryPrecise ? samples[i] != half : !samples[i]) && !bad++)
         snprintf(msg, sizeof(msg), "draw %u: occlusion query %u, want %u", i, samples[i], half);
   }
   for (uint32_t i = 0; i < ZDIM * ZDIM; i++) {
      const uint32_t want = i % ZDIM < ZDIM / 2 ? 1 : 3;
      if (out.map[i] != want && !bad++)
         snprintf(msg, sizeof(msg), "pixel %u,%u: colour of draw %d, want %u", i % ZDIM, i / ZDIM, (int)out.map[i] - 1, want - 1);
   }
   verdict(name, bad, msg, early ? "the shader runs only where the depth test passes"
                                 : "the shader also runs where the depth test fails");
}

/* Draws first to first + n - 1, each with its scissor; draws 2 and 3 in the occlusion queries 0 and 1. Draw 7 has a
 * viewport left of the framebuffer, draw 8 is indirect, draw 9 has a viewport of the maximum size. */
static void
scissor_draws(VkPipeline p, const VkRect2D *sc, uint32_t first, uint32_t n, VkQueryPool q, VkBuffer ind)
{
   const VkViewport vp = { 0, 0, 1024, 1024, 0, 1 }, left = { -100, 0, 50, 1024, 0, 1 },
                    full = { 0, 0, props.limits.maxViewportDimensions[0], props.limits.maxViewportDimensions[1], 0, 1 };
   p_CmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, p);
   p_CmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pl, 0, 1, &last_set, 0, NULL);
   for (uint32_t i = first; i < first + n; i++) {
      const struct { float z; uint32_t draw; } pc = { 0.5f, i };
      p_CmdSetViewport(cmd, 0, 1, i == 7 ? &left : i == 9 ? &full : &vp);
      p_CmdSetScissor(cmd, 0, 1, &sc[i]);
      p_CmdPushConstants(cmd, pl, VK_SHADER_STAGE_ALL, 0, sizeof(pc), &pc);
      if (i == 2 || i == 3)
         p_CmdBeginQuery(cmd, q, i - 2, feat.occlusionQueryPrecise ? VK_QUERY_CONTROL_PRECISE_BIT : 0);
      if (i == 8)
         p_CmdDrawIndirect(cmd, ind, 0, 1, sizeof(VkDrawIndirectCommand));
      else
         p_CmdDraw(cmd, 3, 1, 0, 0);
      if (i == 2 || i == 3)
         p_CmdEndQuery(cmd, q, i - 2);
   }
}

/* A driver may cut the fragment work of such a pass to the scissors. Draws 0, 1 and 3 each reach an edge of the pass that
 * no other draw reaches, so a wrong union loses pixels. Draws 4 and 5 are in a secondary command buffer. Draws 2 and 6 to 9
 * must draw nothing: scissor of size 0, scissor beside the viewport, viewport outside, indirect with a scissor of width 0,
 * and a scissor of size 0 alone in a pass, where no other draw cuts the area. */
static void
case_no_attachments(void)
{
   static const VkRect2D sc[10] = { { { 600, 40 }, { 10, 20 } }, { { 5, 700 }, { 7, 9 } }, { { 300, 300 }, { 0, 0 } },
                                   { { 200, 900 }, { 31, 3 } }, { { 900, 10 }, { 13, 5 } }, { { 33, 1000 }, { 6, 24 } },
                                   { { 1024, 400 }, { 8, 8 } }, { { 0, 400 }, { 8, 8 } }, { { 310, 310 }, { 0, 8 } },
                                    { { 0, 0 }, { 0, 0 } } };
   if (!feat.fragmentStoresAndAtomics) {
      report(T_SKIP, "no_attachments", "no fragmentStoresAndAtomics");
      return;
   }
   const struct gfx g = { .samples = VK_SAMPLE_COUNT_1_BIT };
   VkPipeline p = GFX_PIPE(depth_vs_spv, count_fs_spv, g);
   struct buf cnt = host_buf(10 * 4), ind = host_buf(sizeof(VkDrawIndirectCommand));
   VkQueryPoolCreateInfo qi = { .sType = VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO, .queryType = VK_QUERY_TYPE_OCCLUSION,
                                .queryCount = 2 };
   VkQueryPool q;
   VkCommandBufferAllocateInfo ai = { .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, .commandPool = cpool,
                                      .level = VK_COMMAND_BUFFER_LEVEL_SECONDARY, .commandBufferCount = 1 };
   VkCommandBuffer sec, prim = cmd;
   memset(cnt.map, 0, 10 * 4);
   memcpy(ind.map, &(VkDrawIndirectCommand){ 3, 1, 0, 0 }, sizeof(VkDrawIndirectCommand));
   VKC(p_CreateQueryPool(dev, &qi, NULL, &q));
   VKC(p_AllocateCommandBuffers(dev, &ai, &sec));

   begin();
   p_CmdResetQueryPool(cmd, q, 0, 2);
   bind_set(VK_PIPELINE_BIND_POINT_GRAPHICS, CSET({ .slot = 2, .buffer = cnt.b }));

   VkCommandBufferInheritanceRenderingInfo ir = { .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_INHERITANCE_RENDERING_INFO,
                                                  .rasterizationSamples = VK_SAMPLE_COUNT_1_BIT };
   VkCommandBufferInheritanceInfo ii = { .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_INHERITANCE_INFO, .pNext = &ir };
   VkCommandBufferBeginInfo bi = { .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO,
                                   .flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT |
                                            VK_COMMAND_BUFFER_USAGE_RENDER_PASS_CONTINUE_BIT, .pInheritanceInfo = &ii };
   VKC(p_BeginCommandBuffer(sec, &bi));
   cmd = sec;
   scissor_draws(p, sc, 4, 2, q, ind.b);
   cmd = prim;
   VKC(p_EndCommandBuffer(sec));

   VkRenderingInfo ri = { .sType = VK_STRUCTURE_TYPE_RENDERING_INFO, .layerCount = 1,
                          .renderArea.extent = { props.limits.maxFramebufferWidth, props.limits.maxFramebufferHeight } };
   p_CmdBeginRendering(cmd, &ri);
   scissor_draws(p, sc, 0, 4, q, ind.b);
   scissor_draws(p, sc, 6, 3, q, ind.b);
   p_CmdEndRendering(cmd);
   p_CmdBeginRendering(cmd, &ri);
   scissor_draws(p, sc, 9, 1, q, ind.b);
   p_CmdEndRendering(cmd);
   ri.flags = VK_RENDERING_CONTENTS_SECONDARY_COMMAND_BUFFERS_BIT;
   p_CmdBeginRendering(cmd, &ri);
   p_CmdExecuteCommands(cmd, 1, &sec);
   p_CmdEndRendering(cmd);
   submit();
   uint32_t samples[2] = { 0 };
   VKC(p_GetQueryPoolResults(dev, q, 0, 2, sizeof(samples), samples, 4, VK_QUERY_RESULT_WAIT_BIT));
   p_DestroyQueryPool(dev, q, NULL);

   static const char *const name[3] = { "no_attachments.scissors", "no_attachments.empty_scissor", "no_attachments.secondary" };
   uint32_t bad[3] = { 0 };
   char msg[3][100] = { "" };
   for (uint32_t i = 0; i < 10; i++) {
      const uint32_t k = i == 2 || i > 5 ? 1 : i > 3 ? 2 : 0, want = k == 1 ? 0 : sc[i].extent.width * sc[i].extent.height;
      if (cnt.map[i] != want && !bad[k]++)
         snprintf(msg[k], sizeof(msg[k]), "draw %u: the shader ran %u times, want %u", i, cnt.map[i], want);
   }
   for (uint32_t k = 0; k < 3; k++)
      verdict(name[k], bad[k], msg[k], "the shader ran once per pixel of each scissor");
   const uint32_t want = sc[3].extent.width * sc[3].extent.height;
   snprintf(msg[0], sizeof(msg[0]), "draw 2: %u samples, want 0; draw 3: %u, want %u", samples[0], samples[1], want);
   verdict("no_attachments.occlusion", samples[0] || (feat.occlusionQueryPrecise ? samples[1] != want : !samples[1]), msg[0],
           "the queries count draws 2 and 3");
}

static void
case_depth_side_effects(void)
{
   if (!feat.fragmentStoresAndAtomics) {
      report(T_SKIP, "depth.side_effects", "no fragmentStoresAndAtomics");
      return;
   }
   depth_side_effects("depth.side_effects", 0);
   depth_side_effects("depth.side_effects.early", 1);
}

/* ---- depth/stencil as input attachment ---- */
/* Feedback loop inside a fragment: fragment shading comes before the depth and stencil tests (no EarlyFragmentTests), so
 * the shader must read the old value. VK_KHR_dynamic_rendering_local_read allows it without a barrier for an image with
 * input attachment usage; a by-region barrier comes before each draw. Draw 0 covers everything, draw 1 the right
 * half. Depth starts at 0.5 and the draws write 0.25 and 0.125; stencil starts at 17 and every draw adds 1. */
static void
zs_input(const char *name, int write_z, int write_s, VkFormat f, PFN_vkCmdSetRenderingInputAttachmentIndicesKHR set_indices)
{
   const VkStencilOpState so = { .passOp = write_s ? VK_STENCIL_OP_INCREMENT_AND_WRAP : VK_STENCIL_OP_KEEP,
                                 .compareOp = VK_COMPARE_OP_ALWAYS, .compareMask = 0xff, .writeMask = write_s ? 0xff : 0 };
   const VkPipelineDepthStencilStateCreateInfo zs = {
      .sType = VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO, .depthTestEnable = VK_TRUE,
      .depthWriteEnable = write_z ? VK_TRUE : VK_FALSE, .depthCompareOp = VK_COMPARE_OP_LESS,
      .stencilTestEnable = VK_TRUE, .front = so, .back = so };
   static const uint32_t unused = VK_ATTACHMENT_UNUSED, zero = 0, one = 1;
   const VkRenderingInputAttachmentIndexInfoKHR ia = { .sType = VK_STRUCTURE_TYPE_RENDERING_INPUT_ATTACHMENT_INDEX_INFO_KHR,
                                                       .colorAttachmentCount = 1, .pColorAttachmentInputIndices = &unused,
                                                       .pDepthInputAttachmentIndex = &zero, .pStencilInputAttachmentIndex = &one };
   const struct gfx g = { .color = RGBA8, .samples = VK_SAMPLE_COUNT_1_BIT, .depth = f, .zs = &zs, .ia = &ia };
   VkPipeline p = GFX_PIPE(depth_vs_spv, zs_read_fs_spv, g);
   struct img col = plain_image(RGBA8, ZDIM, ZDIM, 1, 1, VK_SAMPLE_COUNT_1_BIT,
                                VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT, VK_IMAGE_VIEW_TYPE_2D);
   VkImage dep = create_image(f, ZDIM, ZDIM, 1, 1, VK_SAMPLE_COUNT_1_BIT,
                              VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT | VK_IMAGE_USAGE_INPUT_ATTACHMENT_BIT, 0);
   VkMemoryRequirements mr;
   p_GetImageMemoryRequirements(dev, dep, &mr);
   VKC(p_BindImageMemory(dev, dep, alloc_mem(mr.size, mr.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT), 0));
   VkImageView v[3]; /* depth, stencil, both */
   for (uint32_t i = 0; i < 3; i++) {
      VkImageViewCreateInfo ci = { .sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO, .image = dep,
                                   .viewType = VK_IMAGE_VIEW_TYPE_2D, .format = f,
                                   .subresourceRange = { (i != 1 ? VK_IMAGE_ASPECT_DEPTH_BIT : 0) |
                                                            (i != 0 ? VK_IMAGE_ASPECT_STENCIL_BIT : 0), 0, 1, 0, 1 } };
      VKC(p_CreateImageView(dev, &ci, NULL, &v[i]));
      TRACK(O_IVIEW, v[i]);
   }
   VkDescriptorSetAllocateInfo ai = { .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO, .descriptorPool = dpool,
                                      .descriptorSetCount = 1, .pSetLayouts = &dsl };
   VkDescriptorSet set;
   VKC(p_AllocateDescriptorSets(dev, &ai, &set));
   const VkDescriptorImageInfo ii[2] = { { VK_NULL_HANDLE, v[0], VK_IMAGE_LAYOUT_GENERAL },
                                         { VK_NULL_HANDLE, v[1], VK_IMAGE_LAYOUT_GENERAL } };
   for (uint32_t i = 0; i < 2; i++)
      p_UpdateDescriptorSets(dev, 1, &(VkWriteDescriptorSet){
         .sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstSet = set, .dstBinding = i, .descriptorCount = 1,
         .descriptorType = VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT, .pImageInfo = &ii[i] }, 0, NULL);
   struct buf out = host_buf(ZDIM * ZDIM * 4);

   begin();
   to_general(col.i);
   VkImageMemoryBarrier zb = { .sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,
                               .dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT,
                               .newLayout = VK_IMAGE_LAYOUT_GENERAL, .srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
                               .dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED, .image = dep,
                               .subresourceRange = { VK_IMAGE_ASPECT_DEPTH_BIT | VK_IMAGE_ASPECT_STENCIL_BIT, 0, 1, 0, 1 } };
   p_CmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, NULL, 0, NULL,
                        1, &zb);
   p_CmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pl, 0, 1, &set, 0, NULL);
   VkRenderingAttachmentInfo ca = { .sType = VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO, .imageView = col.v,
                                    .imageLayout = VK_IMAGE_LAYOUT_GENERAL, .loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR,
                                    .storeOp = VK_ATTACHMENT_STORE_OP_STORE };
   VkRenderingAttachmentInfo za = ca;
   ca.clearValue.color.float32[2] = 1.0f; /* blue 255: no draw wrote the pixel */
   za.imageView = v[2];
   za.clearValue.depthStencil = (VkClearDepthStencilValue){ 0.5f, 17 };
   const VkRect2D all = { { 0, 0 }, { ZDIM, ZDIM } }, right = { { ZDIM / 2, 0 }, { ZDIM / 2, ZDIM } };
   VkRenderingInfo ri = { .sType = VK_STRUCTURE_TYPE_RENDERING_INFO, .renderArea = all, .layerCount = 1,
                          .colorAttachmentCount = 1, .pColorAttachments = &ca, .pDepthAttachment = &za,
                          .pStencilAttachment = &za };
   VkViewport vp = { 0, 0, ZDIM, ZDIM, 0, 1 };
   p_CmdBeginRendering(cmd, &ri);
   p_CmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, p);
   set_indices(cmd, &ia);
   p_CmdSetViewport(cmd, 0, 1, &vp);
   for (uint32_t i = 0; i < 2; i++) {
      const struct { float z; uint32_t draw; } pc = { i ? 0.125f : 0.25f, i };
      /* After the clear and after the first draw. */
      const VkPipelineStageFlags tests = VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT | VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT;
      VkMemoryBarrier b = { .sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER,
                            .srcAccessMask = VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT,
                            .dstAccessMask = VK_ACCESS_INPUT_ATTACHMENT_READ_BIT };
      p_CmdPipelineBarrier(cmd, tests, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, VK_DEPENDENCY_BY_REGION_BIT, 1, &b, 0, NULL, 0, NULL);
      p_CmdSetScissor(cmd, 0, 1, i ? &right : &all);
      p_CmdPushConstants(cmd, pl, VK_SHADER_STAGE_ALL, 0, sizeof(pc), &pc);
      p_CmdDraw(cmd, 3, 1, 0, 0);
   }
   p_CmdEndRendering(cmd);
   barrier();
   p_CmdCopyImageToBuffer(cmd, col.i, VK_IMAGE_LAYOUT_GENERAL, out.b, 1,
                          &(VkBufferImageCopy){ .imageSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 },
                                                .imageExtent = { ZDIM, ZDIM, 1 } });
   submit();

   uint32_t bad = 0;
   char msg[200] = "";
   for (uint32_t i = 0; i < ZDIM * ZDIM; i++) {
      const uint32_t draw = i % ZDIM >= ZDIM / 2, z = draw && write_z ? 16 : 32, s = draw && write_s ? 18 : 17, got = out.map[i];
      if (got != (z | s << 8 | (draw + 1) << 16) && !bad++)
         snprintf(msg, sizeof(msg), "pixel %u,%u, draw %u: read depth %u/64 stencil %u, want %u/64 and %u%s", i % ZDIM, i / ZDIM,
                  draw, got & 0xff, got >> 8 & 0xff, z, s,
                  (got & 0xffff) == ((write_z ? z / 2 : z) | (write_s ? s + 1 : s) << 8) ? ": what this fragment writes" : "");
   }
   /* Every value of each half, with the 16x16 tiles that hold it: one byte per tile row, bit 0 is the left tile. */
   for (uint32_t half = 0; bad && half < 2; half++) {
      uint32_t seen[16], n = 0;
      for (uint32_t i = 0; i < ZDIM * ZDIM && n < 16; i++) {
         uint32_t k = 0, count = 0;
         uint8_t tiles[ZDIM / 16] = { 0 };
         while (k < n && seen[k] != out.map[i])
            k++;
         if (i % ZDIM / (ZDIM / 2) != half || k < n)
            continue;
         seen[n++] = out.map[i];
         for (uint32_t j = i; j < ZDIM * ZDIM; j++)
            if (j % ZDIM / (ZDIM / 2) == half && out.map[j] == out.map[i]) {
               count++;
               tiles[j / ZDIM / 16] |= 1u << (j % ZDIM / 16);
            }
         printf("INFO %s, %s half: depth %u/64 stencil %u, written by draw %d (-1: none), %u pixels, first %u,%u, tiles", name,
                half ? "right" : "left", out.map[i] & 0xff, out.map[i] >> 8 & 0xff,
                (out.map[i] >> 16 & 0xff) == 255 ? -1 : (int)(out.map[i] >> 16 & 0xff) - 1, count, i % ZDIM, i / ZDIM);
         for (uint32_t t = 0; t < ZDIM / 16; t++)
            printf(" %02x", tiles[t]);
         printf("\n");
      }
   }
   verdict(name, bad, msg, write_z || write_s ? "the shader reads the value from before its own write" : "the shader reads the value");
}

static void
case_zs_input(void)
{
   if (missing(has_local_read, cur_case, "VK_KHR_dynamic_rendering_local_read"))
      return;
   PFN_vkCmdSetRenderingInputAttachmentIndicesKHR set_indices =
      (PFN_vkCmdSetRenderingInputAttachmentIndicesKHR)p_GetDeviceProcAddr(dev, "vkCmdSetRenderingInputAttachmentIndicesKHR");
   VkFormatProperties fp;
   p_GetPhysicalDeviceFormatProperties(phys, VK_FORMAT_D32_SFLOAT_S8_UINT, &fp);
   /* One of the two is mandatory. */
   const VkFormat f = fp.optimalTilingFeatures & VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT ? VK_FORMAT_D32_SFLOAT_S8_UINT
                                                                                                : VK_FORMAT_D24_UNORM_S8_UINT;
   /* This case has its own device: the common layout is not needed again. */
   VkDescriptorSetLayoutBinding lb[2];
   for (uint32_t i = 0; i < 2; i++)
      lb[i] = (VkDescriptorSetLayoutBinding){ i, VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT, 1, VK_SHADER_STAGE_FRAGMENT_BIT, NULL };
   VkDescriptorSetLayoutCreateInfo li = { .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO, .bindingCount = 2, .pBindings = lb };
   VKC(p_CreateDescriptorSetLayout(dev, &li, NULL, &dsl));
   VkDescriptorPoolSize ps = { VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT, 6 };
   VkDescriptorPoolCreateInfo dpi = { .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO, .maxSets = 3, .poolSizeCount = 1, .pPoolSizes = &ps };
   VKC(p_CreateDescriptorPool(dev, &dpi, NULL, &dpool));
   VkPushConstantRange pcr = { VK_SHADER_STAGE_ALL, 0, 64 };
   VkPipelineLayoutCreateInfo pli = { .sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, .setLayoutCount = 1,
                                      .pSetLayouts = &dsl, .pushConstantRangeCount = 1, .pPushConstantRanges = &pcr };
   VKC(p_CreatePipelineLayout(dev, &pli, NULL, &pl));
   zs_input("depth.input_attachment.read_only", 0, 0, f, set_indices);
   zs_input("depth.input_attachment", 1, 0, f, set_indices);
   zs_input("depth.input_attachment.stencil", 0, 1, f, set_indices);
}

/* ---- queues ---- */
/* Host memory with 4 KiB of poison behind every allocation: a driver that takes one kind of queue for another and reads
 * past its end gets a bad pointer every time, not only when the heap happens to hold one. */
#define POISON_B 4096
struct mem_head { void *raw; size_t size; };

static void *VKAPI_PTR
poison_alloc(void *data, size_t size, size_t align, VkSystemAllocationScope scope)
{
   (void)data;
   (void)scope;
   if (align < 16)
      align = 16;
   char *raw = malloc(sizeof(struct mem_head) + align + size + POISON_B);
   if (!raw)
      return NULL;
   char *p = (char *)(((uintptr_t)raw + sizeof(struct mem_head) + align - 1) & ~(uintptr_t)(align - 1));
   ((struct mem_head *)p)[-1] = (struct mem_head){ raw, size };
   memset(p, 0x5a, size + POISON_B);
   return p;
}

static void VKAPI_PTR
poison_free(void *data, void *p)
{
   (void)data;
   if (p)
      free(((struct mem_head *)p)[-1].raw);
}

static void *VKAPI_PTR
poison_realloc(void *data, void *old, size_t size, size_t align, VkSystemAllocationScope scope)
{
   void *p = size ? poison_alloc(data, size, align, scope) : NULL;
   if (old && p) {
      size_t n = ((struct mem_head *)old)[-1].size;
      memcpy(p, old, n < size ? n : size);
   }
   if (p || !size)
      poison_free(data, old);
   return p;
}

/* vkQueueWaitIdle on every queue the device reports, many times, and on the sparse queue right after a bind that nothing
 * else waits for. */
static void
case_queue_wait_idle(void)
{
   static const VkAllocationCallbacks ac = { .pfnAllocation = poison_alloc, .pfnReallocation = poison_realloc,
                                             .pfnFree = poison_free };
   enum { MAX_Q = 16, ROUNDS = 200 };
   VkQueueFamilyProperties qf[MAX_Q];
   VkDeviceQueueCreateInfo qci[MAX_Q];
   float prio[MAX_Q];
   uint32_t nf = MAX_Q, nq = 0, sq = ~0u;
   VkQueue q[MAX_Q], bq = VK_NULL_HANDLE;

   p_GetPhysicalDeviceQueueFamilyProperties(phys, &nf, qf);
   for (uint32_t i = 0; i < MAX_Q; i++)
      prio[i] = 1.0f;
   for (uint32_t i = 0; i < nf; i++) {
      if (qf[i].queueCount > MAX_Q)
         qf[i].queueCount = MAX_Q;
      qci[i] = (VkDeviceQueueCreateInfo){ .sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, .queueFamilyIndex = i,
                                          .queueCount = qf[i].queueCount, .pQueuePriorities = prio };
      /* the family that can do nothing but bind, if there is one */
      if ((qf[i].queueFlags & VK_QUEUE_SPARSE_BINDING_BIT) &&
          (sq == ~0u || !(qf[i].queueFlags & (VK_QUEUE_GRAPHICS_BIT | VK_QUEUE_COMPUTE_BIT))))
         sq = i;
   }
   const int sparse = feat.sparseBinding && feat.sparseResidencyBuffer && sq != ~0u;
   VkPhysicalDeviceFeatures ef = { .sparseBinding = sparse, .sparseResidencyBuffer = sparse };
   VkDeviceCreateInfo dci = { .sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, .queueCreateInfoCount = nf,
                              .pQueueCreateInfos = qci, .pEnabledFeatures = &ef };
   VkDevice d;
   VKC(p_CreateDevice(phys, &dci, &ac, &d));
#define FN(n) PFN_vk##n f_##n = (PFN_vk##n)p_GetDeviceProcAddr(d, "vk" #n)
   FN(DestroyDevice);
   FN(DeviceWaitIdle);
   FN(GetDeviceQueue);
   FN(QueueWaitIdle);
   FN(QueueBindSparse);
   FN(CreateBuffer);
   FN(DestroyBuffer);
   FN(GetBufferMemoryRequirements);
   FN(AllocateMemory);
   FN(FreeMemory);
#undef FN
   for (uint32_t i = 0; i < nf; i++)
      for (uint32_t k = 0; k < qf[i].queueCount && nq < MAX_Q; k++) {
         f_GetDeviceQueue(d, i, k, &q[nq]);
         if (i == sq)
            bq = q[nq];
         nq++;
      }
   for (uint32_t r = 0; r < ROUNDS; r++)
      for (uint32_t i = 0; i < nq; i++)
         VKC(f_QueueWaitIdle(q[i]));

   if (sparse) {
      VkBufferCreateInfo ci = { .sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, .size = 1 << 20,
                                .flags = VK_BUFFER_CREATE_SPARSE_BINDING_BIT | VK_BUFFER_CREATE_SPARSE_RESIDENCY_BIT,
                                .usage = VK_BUFFER_USAGE_STORAGE_BUFFER_BIT };
      VkBuffer b;
      VkMemoryRequirements mr;
      VkDeviceMemory m;
      VKC(f_CreateBuffer(d, &ci, NULL, &b));
      f_GetBufferMemoryRequirements(d, b, &mr);
      VkMemoryAllocateInfo ai = { .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .allocationSize = mr.alignment,
                                  .memoryTypeIndex = (uint32_t)__builtin_ctz(mr.memoryTypeBits) };
      VKC(f_AllocateMemory(d, &ai, NULL, &m));
      for (uint32_t r = 0; r < ROUNDS; r++) {
         VkSparseMemoryBind bind = { .size = mr.alignment, .memory = r & 1 ? VK_NULL_HANDLE : m };
         VkSparseBufferMemoryBindInfo bi = { b, 1, &bind };
         VkBindSparseInfo si = { .sType = VK_STRUCTURE_TYPE_BIND_SPARSE_INFO, .bufferBindCount = 1, .pBufferBinds = &bi };
         VKC(f_QueueBindSparse(bq, 1, &si, VK_NULL_HANDLE));
         VKC(f_QueueWaitIdle(bq));
         if (r % 16 == 0)
            VKC(f_DeviceWaitIdle(d));
      }
      f_DestroyBuffer(d, b, NULL);
      f_FreeMemory(d, m, NULL);
   }
   f_DestroyDevice(d, &ac);
   report(T_PASS, cur_case, "%u queues in %u families, %d rounds each%s", nq, nf, ROUNDS,
          sparse ? ", then after every one of as many binds" : "; no sparse queue to bind on");
}

/* ---- reserved descriptor bits ---- */
/* Bifrost refuses a descriptor with a reserved bit set, and the job with it. With PANVK_DEBUG=kbase_diag the driver
 * compares every texture and sampler descriptor with the description of the hardware and complains on stderr, which
 * run_child() points at a file for this case. */
static void
case_reserved_bits(void)
{
   static const VkFormat formats[] = {
      RGBA8, VK_FORMAT_B8G8R8A8_UNORM, VK_FORMAT_R8G8B8A8_SRGB, VK_FORMAT_R8_UNORM, VK_FORMAT_R16_SFLOAT,
      VK_FORMAT_R32_UINT, VK_FORMAT_B10G11R11_UFLOAT_PACK32, VK_FORMAT_R16G16B16A16_SFLOAT,
      VK_FORMAT_R32G32B32A32_SFLOAT, VK_FORMAT_BC1_RGBA_UNORM_BLOCK, VK_FORMAT_BC3_SRGB_BLOCK,
      VK_FORMAT_BC4_SNORM_BLOCK, VK_FORMAT_BC5_UNORM_BLOCK, VK_FORMAT_BC6H_UFLOAT_BLOCK, VK_FORMAT_BC7_UNORM_BLOCK,
   };
   static const struct { VkImageViewType type; uint32_t layers; } views[] = {
      { VK_IMAGE_VIEW_TYPE_2D, 1 }, { VK_IMAGE_VIEW_TYPE_2D_ARRAY, 12 }, { VK_IMAGE_VIEW_TYPE_CUBE, 6 },
   };
   uint32_t nt = 0, ns = 0;

   for (size_t f = 0; f < sizeof(formats) / sizeof(formats[0]); f++) {
      VkFormatProperties fp;
      p_GetPhysicalDeviceFormatProperties(phys, formats[f], &fp);
      if (!(fp.optimalTilingFeatures & VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT))
         continue;
      for (size_t v = 0; v < sizeof(views) / sizeof(views[0]); v++) {
         VkMemoryRequirements mr;
         VkImage i = create_image(formats[f], 256, 256, 9, views[v].layers, VK_SAMPLE_COUNT_1_BIT,
                                  VK_IMAGE_USAGE_SAMPLED_BIT,
                                  views[v].type == VK_IMAGE_VIEW_TYPE_CUBE ? VK_IMAGE_CREATE_CUBE_COMPATIBLE_BIT : 0);
         p_GetImageMemoryRequirements(dev, i, &mr);
         VKC(p_BindImageMemory(dev, i, alloc_mem(mr.size, mr.memoryTypeBits, 0), 0));
         create_view(i, formats[f], 9, views[v].layers, views[v].type);
         nt++;
      }
      if (feat.sparseBinding && feat.sparseResidencyImage2D && sparse_format_ok(formats[f], VK_IMAGE_USAGE_SAMPLED_BIT,
                                                                             SPARSE_IMG)) {
         struct simg s = sparse_image(formats[f], 2, 2, 1, VK_IMAGE_USAGE_SAMPLED_BIT, 0);
         (void)s;
         nt++;
      }
   }
   for (uint32_t k = 0; k < 2 * 2 * 5 * 3 * 3; k++) {
      const uint32_t mode = k / 20 % 3, extra = k / 60;
      VkSamplerReductionModeCreateInfo red = { .sType = VK_STRUCTURE_TYPE_SAMPLER_REDUCTION_MODE_CREATE_INFO,
                                               .reductionMode = (VkSamplerReductionMode)mode };
      VkSamplerCreateInfo ci = { .sType = VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO, .pNext = mode ? &red : NULL,
                                 .magFilter = (VkFilter)(k & 1), .minFilter = (VkFilter)(k & 1),
                                 .mipmapMode = (VkSamplerMipmapMode)(k >> 1 & 1), .mipLodBias = extra ? -15.9f : 15.9f,
                                 .minLod = extra ? 3.5f : 0, .maxLod = VK_LOD_CLAMP_NONE,
                                 .borderColor = VK_BORDER_COLOR_FLOAT_OPAQUE_WHITE };
      ci.addressModeU = ci.addressModeV = ci.addressModeW = (VkSamplerAddressMode)(k / 4 % 5);
      if (mode && !feat12.samplerFilterMinmax)
         continue;
      if (ci.addressModeU == VK_SAMPLER_ADDRESS_MODE_MIRROR_CLAMP_TO_EDGE && !feat12.samplerMirrorClampToEdge)
         continue;
      if (extra == 1 && !mode) {
         ci.compareEnable = VK_TRUE;
         ci.compareOp = VK_COMPARE_OP_LESS_OR_EQUAL;
      }
      if (extra == 2 && feat.samplerAnisotropy) {
         ci.anisotropyEnable = VK_TRUE;
         ci.maxAnisotropy = 16;
      }
      VkSampler s; /* gone with the process */
      VKC(p_CreateSampler(dev, &ci, NULL, &s));
      ns++;
   }

   static char log[1 << 18];
   char msg[200] = "";
   uint32_t bad = 0;
   fflush(stderr);
   const ssize_t n = pread(STDERR_FILENO, log, sizeof(log) - 1, 0);
   log[n > 0 ? n : 0] = 0;
   if (!strstr(log, "checking reserved descriptor bits")) {
      report(T_SKIP, cur_case, "this driver does not check its descriptors");
      return;
   }
   char *save;
   for (char *l = strtok_r(log, "\n", &save); l; l = strtok_r(NULL, "\n", &save))
      if (strstr(l, "Invalid field of") && !bad++)
         snprintf(msg, sizeof(msg), "%.150s", l);
   if (bad)
      report(T_FAIL, cur_case, "%u complaints, the first: %s", bad, msg);
   else
      report(T_PASS, cur_case, "%u texture and %u sampler descriptors leave the reserved bits alone", nt, ns);
}

/* A readback buffer that stays mapped, as D3D12 programs use it, in every host-visible memory type. The CPU must see each
 * GPU write after the fence if the type is HOST_COHERENT. Without it Vulkan allows stale data until vkInvalidate, so that is
 * only an INFO line: a D3D12 layer must not use such a type for readback heaps. */
static void
case_persistent_readback(void)
{
   enum { WORDS = 4096, ROUNDS = 64 };
   const VkMemoryPropertyFlags skip = VK_MEMORY_PROPERTY_PROTECTED_BIT | VK_MEMORY_PROPERTY_DEVICE_COHERENT_BIT_AMD;
   struct buf src = host_buf(WORDS * 4);
   uint32_t coherent_types = 0, bad_types = 0;
   char msg[160] = "";

   for (uint32_t t = 0; t < mp.memoryTypeCount; t++) {
      const VkMemoryPropertyFlags f = mp.memoryTypes[t].propertyFlags;
      const int coherent = !!(f & VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
      uint32_t stale = 0, rounds = 0, after = 0;
      VkMemoryRequirements mr;
      void *map;
      if (!(f & VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT) || (f & skip))
         continue;
      VkBuffer b = create_buffer(WORDS * 4, VK_BUFFER_USAGE_TRANSFER_DST_BIT, 0, &mr);
      if (!(mr.memoryTypeBits & (1u << t)))
         continue;
      VkDeviceMemory m = alloc_mem(mr.size, 1u << t, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT);
      VKC(p_BindBufferMemory(dev, b, m, 0));
      VKC(p_MapMemory(dev, m, 0, VK_WHOLE_SIZE, 0, &map));
      const volatile uint32_t *r = map;
      for (uint32_t k = 0; k < ROUNDS; k++) {
         uint32_t bad = 0;
         for (uint32_t i = 0; i < WORDS; i++)
            src.map[i] = k << 16 | i;
         begin();
         p_CmdCopyBuffer(cmd, src.b, b, 1, &(VkBufferCopy){ 0, 0, WORDS * 4 });
         submit();
         for (uint32_t i = 0; i < WORDS; i++)
            bad += r[i] != (k << 16 | i);
         stale += bad;
         rounds += bad != 0;
         if (coherent)
            continue;
         VKC(p_InvalidateMappedMemoryRanges(dev, 1, &(VkMappedMemoryRange){ .sType = VK_STRUCTURE_TYPE_MAPPED_MEMORY_RANGE,
                                                                            .memory = m, .size = VK_WHOLE_SIZE }));
         for (uint32_t i = 0; i < WORDS; i++)
            after += r[i] != (k << 16 | i);
      }
      coherent_types += coherent;
      if (!coherent)
         printf("INFO %s: memory type %u (flags 0x%x) is not HOST_COHERENT: stale data %s (%u words in %u of %d rounds)\n",
                cur_case, t, f, stale ? "seen" : "not seen", stale, rounds, ROUNDS);
      if ((coherent ? stale : after) && !bad_types++)
         snprintf(msg, sizeof(msg), "memory type %u (flags 0x%x): %u wrong words %s", t, f, coherent ? stale : after,
                  coherent ? "without vkInvalidate, but it is HOST_COHERENT" : "after vkInvalidate");
   }
   if (bad_types)
      report(T_FAIL, cur_case, "%u memory types, the first: %s", bad_types, msg);
   else
      report(T_PASS, cur_case, "%u HOST_COHERENT memory types show every GPU write", coherent_types);
}

static const struct {
   const char *name;
   void (*fn)(void);
   int no_residency; /* the device is created without shaderResourceResidency */
   int checks;       /* results the case reports, 0 for one */
   int diag;         /* the driver checks its descriptors, stderr is a file */
} cases[] = {
   { "queue.wait_idle", case_queue_wait_idle, 0, 0, 0 },
   { "desc.reserved_bits", case_reserved_bits, 0, 0, 1 },
   { "host.persistent_readback", case_persistent_readback, 0, 0, 0 },
   { "part.plain_fetch", case_part_plain, 0, 0, 0 },
   { "part.store", case_part_store, 0, 0, 0 },
   { "part.fetch_feature_off", case_part_fetch, 1, 0, 0 },
   { "part.fetch", case_part_fetch, 0, 0, 0 },
   { "part.fetch_unbound", case_part_fetch_unbound, 0, 0, 0 },
   { "part.load", case_part_load, 0, 0, 0 },
   { "part.res_plain_fetch", case_part_res_plain, 0, 0, 0 },
   { "part.res_load", case_part_res_load, 0, 0, 0 },
   { "part.res_fetch", case_part_res_fetch, 0, 0, 0 },
   { "part.res_fetch_unbound", case_part_res_fetch_unbound, 0, 0, 0 },
   { "sparse.block_shape", case_block_shape, 0, 0, 0 },
   { "residency.image", case_residency_image, 0, 4, 0 },
   { "residency.buffer", case_residency_buffer, 0, 0, 0 },
   { "strict.image", case_strict_image, 0, 2, 0 },
   { "strict.render_target", case_strict_rt, 0, 0, 0 },
   { "strict.buffer", case_strict_buffer, 0, 2, 0 },
   { "rebind.storage_image", case_rebind_store, 0, 2, 0 },
   { "rebind.render_target", case_rebind_rt, 0, 2, 0 },
   { "rebind.buffer", case_rebind_buffer, 0, 0, 0 },
   { "alias.image", case_alias_image, 0, 0, 0 },
   { "alias.buffer", case_alias_buffer, 0, 0, 0 },
   { "bc.BC1", case_bc1, 0, 0, 0 },
   { "bc.BC2", case_bc2, 0, 0, 0 },
   { "bc.BC3", case_bc3, 0, 0, 0 },
   { "bc.BC4_UNORM", case_bc4u, 0, 0, 0 },
   { "bc.BC4_SNORM", case_bc4s, 0, 0, 0 },
   { "bc.BC5_UNORM", case_bc5u, 0, 0, 0 },
   { "bc.BC5_SNORM", case_bc5s, 0, 0, 0 },
   { "bc.BC6H_UF16", case_bc6u, 0, 0, 0 },
   { "bc.BC6H_SF16", case_bc6s, 0, 0, 0 },
   { "bc.BC7", case_bc7, 0, 0, 0 },
   { "sample.grad", case_grad, 0, 3, 0 },
   { "minmax.late_sampler", case_minmax_late, 0, 0, 0 },
   { "minmax", case_minmax, 0, 6, 0 },
   { "depth.side_effects", case_depth_side_effects, 0, 2, 0 },
   { "depth.input_attachment", case_zs_input, 0, 3, 0 },
   { "no_attachments", case_no_attachments, 0, 4, 0 },
};

static void
print_info(void)
{
   printf("INFO sparse binding %d, residency buffer %d / 2D %d / aliased %d, non-resident strict %d, feedback %d, min LOD %d, "
          "min/max %d, BC %d\n",
          feat.sparseBinding, feat.sparseResidencyBuffer, feat.sparseResidencyImage2D, feat.sparseResidencyAliased,
          props.sparseProperties.residencyNonResidentStrict, feat.shaderResourceResidency, feat.shaderResourceMinLod,
          feat12.samplerFilterMinmax, feat.textureCompressionBC);
}

/* Every case gets its own process and device, so that a lost device or a crash does not hide the other cases. */
static int
run_child(int argc, char **argv, size_t i, int first)
{
   int fd[2], st = 0, n[3];
   if (pipe(fd))
      return report(T_FAIL, cases[i].name, "pipe failed"), 0;
   pid_t pid = fork();
   if (!pid) {
      close(fd[0]);
      memset(counts, 0, sizeof(counts)); /* the parent adds them up */
      quiet = !first;
      no_residency = cases[i].no_residency;
      want_local_read = cases[i].fn == case_zs_input;
      if (cases[i].diag) {
         const int log = (int)syscall(__NR_memfd_create, "stderr", 0);
         if (log >= 0)
            dup2(log, STDERR_FILENO);
         setenv("PANVK_DEBUG", "kbase_diag", 1);
      }
      if (setup(argc, argv))
         _exit(1);
      if (first)
         print_info();
      run_case(cases[i].name, cases[i].fn);
      _exit(write(fd[1], counts, sizeof(counts)) != sizeof(counts));
   }
   close(fd[1]);
   const int ok = pid > 0 && read(fd[0], n, sizeof(n)) == sizeof(n);
   close(fd[0]);
   if (pid > 0)
      waitpid(pid, &st, 0);
   if (ok) {
      for (int k = 0; k < 3; k++)
         counts[k] += n[k];
      /* A case that gave up early must not make the total smaller. */
      const int want = cases[i].checks ? cases[i].checks : 1;
      for (int k = n[T_PASS] + n[T_FAIL] + n[T_SKIP]; k < want; k++)
         report(n[T_SKIP] ? T_SKIP : T_FAIL, cases[i].name, "check %d of %d did not run", k + 1, want);
   } else
      report(T_FAIL, cases[i].name, "the process ended early (%s %d)", WIFSIGNALED(st) ? "signal" : "exit code",
             WIFSIGNALED(st) ? WTERMSIG(st) : WEXITSTATUS(st));
   return 1;
}

int
main(int argc, char **argv)
{
   int n = 0;
   if (argc < 2)
      return setup(argc, argv); /* prints the usage */
   setvbuf(stdout, NULL, _IONBF, 0);
   for (size_t i = 0; i < sizeof(cases) / sizeof(cases[0]); i++)
      if (argc < 3 || !strncmp(cases[i].name, argv[2], strlen(argv[2])))
         run_child(argc, argv, i, !n++);
   return finish();
}
