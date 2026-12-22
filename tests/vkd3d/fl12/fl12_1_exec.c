/* What D3D12 feature level 12_1 adds to 12_0, executed and checked: rasterizer ordered views
 * (VK_EXT_fragment_shader_interlock) and conservative rasterization (VK_EXT_conservative_rasterization).
 *
 *   rov.<pixel|sample|sample_rate>.<1x|4x>.<color|nocolor>.<one_draw|draws>
 *      LAYERS full-screen quads do a non-atomic read-modify-write on storage images in the critical section.
 *      Counter: every covered sample must end at exactly LAYERS (mutual exclusion, no lost or killed fragment).
 *      Hash h = h * 3 + layer + 1: has the expected value only when the layers ran in primitive order.
 *      Pixel interlock also counts invocations per pixel: triangles sharing a pixel but no sample must exclude each other.
 *   conservative.<1x|4x>.<shape>
 *      Thin triangles that miss every sample: no pixel without the extension, every touched pixel with OVERESTIMATE
 *      (all samples covered), and nothing further than half a pixel away (D3D12 tier 1 limit).
 *   conservative.attributes.<vs|gs>
 *      Smooth and flat varyings, depth and gl_PrimitiveID are right on every pixel, the added ones included.
 *
 * SKIP = the driver does not advertise the feature. RESULT PASS only when nothing failed and nothing was skipped.
 * usage: fl12_1_exec <vulkan ICD .so> [case name prefix]
 * Shaders: fl12.glsl, regenerate with build_spv.sh. */
#include "fl12_common.h"
#include <math.h>
#include "fl12_spv.h"

#define RGBA8 VK_FORMAT_R8G8B8A8_UNORM
#define U32 VK_FORMAT_R32_UINT
#define SIZE 128u /* several tiles on every tiler */
#define LAYERS 24u
#define ROUNDS 4

static struct img
storage(uint32_t size, uint32_t layers, VkImageViewType type)
{
   return plain_image(U32, size, size, 1, layers, VK_SAMPLE_COUNT_1_BIT,
                      VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT, type);
}

static void
clear(struct img i)
{
   VkClearColorValue zero = { .uint32 = { 0 } };
   VkImageSubresourceRange r = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, VK_REMAINING_ARRAY_LAYERS };
   p_CmdClearColorImage(cmd, i.i, VK_IMAGE_LAYOUT_GENERAL, &zero, 1, &r);
}

static void
copy_out(struct img i, uint32_t size, uint32_t layers, struct buf b)
{
   VkBufferImageCopy c = { .imageSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, layers }, .imageExtent = { size, size, 1 } };
   p_CmdCopyImageToBuffer(cmd, i.i, VK_IMAGE_LAYOUT_GENERAL, b.b, 1, &c);
}

/* ---- interlock ---- */
enum { NONE, PIXEL, SAMPLE, SAMPLE_RATE };
struct rov {
   int mode, color, split; /* split: one draw call per layer */
   uint32_t samples;
};

/* Returns the number of wrong words over ROUNDS repetitions. */
static uint32_t
rov_run(struct rov c, char *msg, size_t nmsg)
{
   struct gfx g = { c.color ? RGBA8 : VK_FORMAT_UNDEFINED, (VkSampleCountFlagBits)c.samples, c.mode == SAMPLE_RATE, 0 };
   VkPipeline p = c.mode == NONE    ? GFX_PIPE(rov_vs_spv, rov_none_spv, g)
                  : c.mode == PIXEL ? c.color ? GFX_PIPE(rov_vs_spv, rov_pixel_color_spv, g) : GFX_PIPE(rov_vs_spv, rov_pixel_spv, g)
                  : c.mode == SAMPLE
                     ? c.color ? GFX_PIPE(rov_vs_spv, rov_sample_color_spv, g) : GFX_PIPE(rov_vs_spv, rov_sample_spv, g)
                     : c.color ? GFX_PIPE(rov_vs_spv, rov_srate_color_spv, g) : GFX_PIPE(rov_vs_spv, rov_srate_spv, g);
   const uint32_t nl = c.samples + 1, px = SIZE * SIZE;
   struct img cnt = storage(SIZE, nl, VK_IMAGE_VIEW_TYPE_2D_ARRAY), hash = storage(SIZE, nl, VK_IMAGE_VIEW_TYPE_2D_ARRAY),
              atom = storage(SIZE, 1, VK_IMAGE_VIEW_TYPE_2D), rt = { 0 };
   if (c.color)
      rt = plain_image(RGBA8, SIZE, SIZE, 1, 1, g.samples, VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT, VK_IMAGE_VIEW_TYPE_2D);
   struct buf bc = host_buf(px * nl * 4), bh = host_buf(px * nl * 4), ba = host_buf(px * 4);
   const struct bnd b[3] = { { .slot = 1, .view = cnt.v }, { .slot = 5, .view = hash.v }, { .slot = 6, .view = atom.v } };
   const uint32_t pc[3] = { LAYERS, c.samples, 0 };
   uint32_t want_hash = 0, bad = 0;
   for (uint32_t l = 0; l < LAYERS; l++)
      want_hash = want_hash * 3 + l + 1;

   for (int round = 0; round < ROUNDS; round++) {
      begin();
      if (!round) {
         to_general(cnt.i);
         to_general(hash.i);
         to_general(atom.i);
         if (c.color)
            to_general(rt.i);
      }
      clear(cnt);
      clear(hash);
      clear(atom);
      barrier();
      begin_draw(p, rt.v, (VkRect2D){ { 0, 0 }, { SIZE, SIZE } }, SIZE, SIZE, b, 3, pc, sizeof(pc));
      if (c.split)
         for (uint32_t l = 0; l < LAYERS; l++)
            p_CmdDraw(cmd, 6, 1, l * 6, 0);
      else
         p_CmdDraw(cmd, 6 * LAYERS, 1, 0, 0);
      p_CmdEndRendering(cmd);
      barrier();
      copy_out(cnt, SIZE, nl, bc);
      copy_out(hash, SIZE, nl, bh);
      copy_out(atom, SIZE, 1, ba);
      submit();
      for (uint32_t i = 0; i < px; i++) {
         for (uint32_t s = 0; s < c.samples; s++) {
            uint32_t n = bc.map[s * px + i], h = bh.map[s * px + i];
            if ((n != LAYERS || h != want_hash) && !bad++)
               snprintf(msg, nmsg, "pixel %u,%u sample %u: count %u want %u, %s", i % SIZE, i / SIZE, s, n, LAYERS,
                        n != LAYERS ? "lost or extra update" : "count right but layers ran out of primitive order");
         }
         if (c.mode <= PIXEL && bc.map[c.samples * px + i] != ba.map[i] && !bad++)
            snprintf(msg, nmsg, "pixel %u,%u: %u invocations but non-atomic count %u (same pixel, different samples)", i % SIZE,
                     i / SIZE, ba.map[i], bc.map[c.samples * px + i]);
      }
   }
   return bad;
}

static struct rov rov_cur;
static void
case_rov(void)
{
   if (!feat.fragmentStoresAndAtomics) {
      report(T_SKIP, cur_case, "fragmentStoresAndAtomics not advertised");
      return;
   }
   if (rov_cur.mode == NONE) {
      char msg[200] = "";
      uint32_t bad = rov_run(rov_cur, msg, sizeof(msg));
      printf("INFO control without interlock: %u wrong words%s\n", bad,
             bad ? ", so this GPU does run the layers concurrently and the rov cases can detect a missing interlock"
                 : ": this GPU showed no race, so a rov PASS is weak evidence here");
      return;
   }
   if (!(rov_cur.mode == PIXEL ? feat_ilk.fragmentShaderPixelInterlock : feat_ilk.fragmentShaderSampleInterlock)) {
      report(T_SKIP, cur_case, "fragmentShader%sInterlock not advertised", rov_cur.mode == PIXEL ? "Pixel" : "Sample");
      return;
   }
   if (rov_cur.mode == SAMPLE_RATE && !feat.sampleRateShading) {
      report(T_SKIP, cur_case, "sampleRateShading not advertised");
      return;
   }
   if (!rov_cur.color && !(props.limits.framebufferNoAttachmentsSampleCounts & rov_cur.samples)) {
      report(T_SKIP, cur_case, "framebufferNoAttachmentsSampleCounts lacks %u", rov_cur.samples);
      return;
   }
   char msg[200] = "";
   uint32_t bad = rov_run(rov_cur, msg, sizeof(msg));
   if (bad)
      report(T_FAIL, cur_case, "mismatch=%u, first: %s", bad, msg);
   else
      report(T_PASS, cur_case, "%u layers, exact count and primitive order on %ux%u, %d rounds", LAYERS, SIZE, SIZE, ROUNDS);
}

/* ---- conservative rasterization ---- */
#define CS 64u
struct tri { const char *n; float v[3][2]; }; /* pixels; multiples of 1/16, exact at the least subPixelPrecisionBits (4) */
static const struct tri tris[] = {
   /* All stay inside the 3/16..5/16 band of a pixel row, column or diagonal: no 1x centre (8/16) and no standard 4x
    * position (2, 6, 10, 14 sixteenths; y - x = 4 or 8 mod 16) is covered. */
   { "tiny", { { 10.1875f, 10.1875f }, { 10.3125f, 10.1875f }, { 10.1875f, 10.3125f } } },
   { "horizontal", { { 2.25f, 20.1875f }, { 61.75f, 20.25f }, { 2.25f, 20.3125f } } },
   { "vertical", { { 30.1875f, 1.25f }, { 30.3125f, 1.25f }, { 30.25f, 62.75f } } },
   { "diagonal", { { 4.f, 4.0625f }, { 60.f, 60.125f }, { 4.f, 4.1875f } } },
};

/* Separating-axis test: does the triangle touch the box? */
static int
touches(const float v[3][2], float x0, float y0, float x1, float y1)
{
   const float lo[2] = { x0, y0 }, hi[2] = { x1, y1 };
   for (int a = 0; a < 2; a++)
      if ((v[0][a] < lo[a] && v[1][a] < lo[a] && v[2][a] < lo[a]) || (v[0][a] > hi[a] && v[1][a] > hi[a] && v[2][a] > hi[a]))
         return 0;
   float area = (v[1][0] - v[0][0]) * (v[2][1] - v[0][1]) - (v[1][1] - v[0][1]) * (v[2][0] - v[0][0]);
   for (int e = 0; e < 3; e++) {
      const float *p = v[e], *q = v[(e + 1) % 3];
      float nx = -(q[1] - p[1]), ny = q[0] - p[0];
      if (area < 0) {
         nx = -nx;
         ny = -ny;
      }
      if (nx * ((nx > 0 ? x1 : x0) - p[0]) + ny * ((ny > 0 ? y1 : y0) - p[1]) < 0)
         return 0;
   }
   return 1;
}

static uint32_t cons_samples;
static void
case_conservative(void)
{
   if (!has_conservative) {
      uint32_t arch = props.deviceID >> 28;
      report(T_SKIP, cur_case, arch && arch < 11 ? "v%u has no conservative rasterization in hardware (Mali has it from v11)"
                                                 : "VK_EXT_conservative_rasterization not advertised", arch);
      return;
   }
   if (!feat.fragmentStoresAndAtomics) {
      report(T_SKIP, cur_case, "fragmentStoresAndAtomics not advertised");
      return;
   }
   const uint32_t ns = cons_samples, px = CS * CS;
   if (ns > 1 && !(props.limits.framebufferNoAttachmentsSampleCounts & ns)) {
      report(T_SKIP, cur_case, "framebufferNoAttachmentsSampleCounts lacks %u", ns);
      return;
   }
   /* 1x also checks the colour attachment; 4x has none and relies on the shader's coverage mask. */
   struct img cnt = storage(CS, 2, VK_IMAGE_VIEW_TYPE_2D_ARRAY), rt = { 0 };
   if (ns == 1)
      rt = plain_image(RGBA8, CS, CS, 1, 1, VK_SAMPLE_COUNT_1_BIT, VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT |
                       VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT, VK_IMAGE_VIEW_TYPE_2D);
   struct buf bc = host_buf(px * 8), br = host_buf(px * 4);
   struct gfx g = { ns == 1 ? RGBA8 : VK_FORMAT_UNDEFINED, (VkSampleCountFlagBits)ns, 0, 0 };
   VkPipeline pipes[2] = { GFX_PIPE(cons_vs_spv, cons_fs_spv, g), VK_NULL_HANDLE };
   g.conservative = 1;
   pipes[1] = GFX_PIPE(cons_vs_spv, cons_fs_spv, g);
   begin();
   to_general(cnt.i);
   if (ns == 1)
      to_general(rt.i);
   submit();
   for (size_t t = 0; t < sizeof(tris) / sizeof(tris[0]); t++) {
      const struct tri *tr = &tris[t];
      char name[64], msg[200] = "";
      uint32_t bad = 0, touched = 0, control = 0;
      float ndc[3][2];
      snprintf(name, sizeof(name), "%s.%s", cur_case, tr->n);
      for (int i = 0; i < 6; i++)
         ndc[i / 2][i % 2] = tr->v[i / 2][i % 2] * 2 / CS - 1;
      for (int cons = 0; cons < 2; cons++) {
         begin();
         clear(cnt);
         if (ns == 1)
            clear(rt);
         barrier();
         begin_draw(pipes[cons], rt.v, (VkRect2D){ { 0, 0 }, { CS, CS } }, CS, CS, &(struct bnd){ .slot = 1, .view = cnt.v }, 1,
                    ndc, sizeof(ndc));
         p_CmdDraw(cmd, 3, 1, 0, 0);
         p_CmdEndRendering(cmd);
         barrier();
         copy_out(cnt, CS, 2, bc);
         if (ns == 1)
            copy_out(rt, CS, 1, br);
         submit();
         for (uint32_t i = 0; i < px; i++) {
            float x = (float)(i % CS), y = (float)(i / CS);
            uint32_t n = bc.map[i], mask = bc.map[px + i];
            if (!cons) {
               control += n != 0;
               continue;
            }
            /* Slightly smaller and larger boxes keep edge cases and 1/256 snapping out of both conditions. */
            const float e = 1.f / 128, far = 0.5f + e;
            int must = touches(tr->v, x + e, y + e, x + 1 - e, y + 1 - e);
            int may = touches(tr->v, x - far, y - far, x + 1 + far, y + 1 + far);
            touched += (uint32_t)must;
            int ok = n ? may && n == 1 && mask == (1u << ns) - 1 : !must;
            if (ns == 1 && (br.map[i] != 0) != (n != 0))
               ok = 0;
            if (!ok && !bad++)
               snprintf(msg, sizeof(msg), "pixel %u,%u: %u invocations, coverage 0x%x, colour %s; the triangle %s", i % CS, i / CS,
                        n, mask, ns > 1 ? "not used" : br.map[i] ? "written" : "not written",
                        must ? "touches it" : may ? "is within half a pixel" : "is further than half a pixel away");
         }
      }
      if (control && (ns == 1 || props.limits.standardSampleLocations))
         report(T_FAIL, name, "%u pixels drawn without conservative rasterization, but the triangle covers no sample", control);
      else if (bad)
         report(T_FAIL, name, "mismatch=%u, first: %s", bad, msg);
      else
         report(T_PASS, name, "all %u touched pixels covered once with every sample, 0 without the extension", touched);
   }
}

/* Varyings, depth and gl_PrimitiveID of the pixels only the overestimation adds, with and without a geometry shader. */
static int attr_gs;
static void
case_attributes(void)
{
   if (!has_conservative) {
      report(T_SKIP, cur_case, "VK_EXT_conservative_rasterization not advertised");
      return;
   }
   if (!feat.fragmentStoresAndAtomics || !feat.geometryShader) {
      report(T_SKIP, cur_case, "fragmentStoresAndAtomics %d, geometryShader %d", feat.fragmentStoresAndAtomics, feat.geometryShader);
      return;
   }
   const uint32_t px = CS * CS;
   const struct { float v[6][2], size; uint32_t split; } pc = {
      { { 4.25f, 5.5f }, { 28.75f, 9.f }, { 9.5f, 50.25f }, { 36.f, 40.5f }, { 58.5f, 6.25f }, { 57.25f, 57.f } }, CS, 32 };
   struct img cnt = storage(CS, 2, VK_IMAGE_VIEW_TYPE_2D_ARRAY);
   struct buf bc = host_buf(px * 8);
   struct gfx g = { .samples = VK_SAMPLE_COUNT_1_BIT, .conservative = 1 };
   if (attr_gs) {
      g.gs = attr_gs_spv;
      g.gs_size = sizeof(attr_gs_spv);
   }
   VkPipeline pipe = GFX_PIPE(attr_vs_spv, attr_fs_spv, g);
   begin();
   to_general(cnt.i);
   clear(cnt);
   barrier();
   begin_draw(pipe, VK_NULL_HANDLE, (VkRect2D){ { 0, 0 }, { CS, CS } }, CS, CS, &(struct bnd){ .slot = 1, .view = cnt.v }, 1,
              &pc, sizeof(pc));
   p_CmdDraw(cmd, 6, 1, 0, 0);
   p_CmdEndRendering(cmd);
   barrier();
   copy_out(cnt, CS, 2, bc);
   submit();
   uint32_t bad = 0, drawn = 0;
   char msg[160] = "";
   for (uint32_t i = 0; i < px; i++) {
      float x = (float)(i % CS), y = (float)(i / CS);
      const float e = 1.f / 128;
      int must = touches(pc.v, x + e, y + e, x + 1 - e, y + 1 - e) || touches(pc.v + 3, x + e, y + e, x + 1 - e, y + 1 - e);
      uint32_t n = bc.map[i], ok = bc.map[px + i];
      drawn += n != 0;
      if ((n ? n != 1 || ok != 15 : must) && !bad++)
         snprintf(msg, sizeof(msg), "pixel %u,%u: %u invocations, right: smooth %u flat %u gl_PrimitiveID %u depth %u", i % CS,
                  i / CS, n, ok & 1, ok >> 1 & 1, ok >> 2 & 1, ok >> 3 & 1);
   }
   if (bad)
      report(T_FAIL, cur_case, "mismatch=%u of %u drawn, first: %s", bad, drawn, msg);
   else
      report(T_PASS, cur_case, "%u pixels, all attributes right", drawn);
}

int
main(int argc, char **argv)
{
   int r = setup(argc, argv);
   if (r)
      return r;
   printf("INFO interlock pixel %d / sample %d, conservative rasterization %d\n", feat_ilk.fragmentShaderPixelInterlock,
          feat_ilk.fragmentShaderSampleInterlock, has_conservative);
   rov_cur = (struct rov){ NONE, 0, 0, 1 };
   run_case("rov.control", case_rov);
   for (int mode = PIXEL; mode <= SAMPLE_RATE; mode++)
      for (uint32_t samples = mode == SAMPLE_RATE ? 4 : 1; samples <= 4; samples += 3)
         for (int color = 1; color >= 0; color--)
            for (int split = 0; split < 2; split++) {
               static const char *const m[4] = { "", "pixel", "sample", "sample_rate" };
               char name[64];
               snprintf(name, sizeof(name), "rov.%s.%ux.%s.%s", m[mode], samples, color ? "color" : "nocolor",
                        split ? "draws" : "one_draw");
               rov_cur = (struct rov){ mode, color, split, samples };
               run_case(name, case_rov);
            }
   for (cons_samples = 1; cons_samples <= 4; cons_samples += 3)
      run_case(cons_samples == 1 ? "conservative.1x" : "conservative.4x", case_conservative);
   for (attr_gs = 0; attr_gs < 2; attr_gs++)
      run_case(attr_gs ? "conservative.attributes.gs" : "conservative.attributes.vs", case_attributes);
   return finish();
}
