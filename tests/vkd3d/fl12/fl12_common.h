/* Shared by fl12_0_exec.c and fl12_1_exec.c: device setup, small Vulkan helpers and the PASS/FAIL/SKIP report.
 * A failing Vulkan call inside a case reports FAIL for that case and jumps to the next one (VKC). */
#ifndef FL12_COMMON_H
#define FL12_COMMON_H
#define _POSIX_C_SOURCE 200809L
#include <dlfcn.h>
#include <setjmp.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <vulkan/vulkan.h>

#define INST_FNS(X)                                                                                                   \
   X(EnumeratePhysicalDevices) X(GetPhysicalDeviceProperties2) X(GetPhysicalDeviceFeatures2)                          \
   X(GetPhysicalDeviceQueueFamilyProperties) X(GetPhysicalDeviceFormatProperties) X(GetPhysicalDeviceMemoryProperties)                                     \
   X(GetPhysicalDeviceFormatProperties2) X(GetPhysicalDeviceImageFormatProperties2)                                   \
   X(GetPhysicalDeviceSparseImageFormatProperties) X(EnumerateDeviceExtensionProperties) X(CreateDevice)              \
   X(GetDeviceProcAddr) X(DestroyInstance)
#define DEV_FNS(X)                                                                                                    \
   X(DestroyDevice) X(DeviceWaitIdle) X(GetDeviceQueue) X(QueueSubmit) X(QueueBindSparse) X(CreateFence)              \
   X(WaitForFences) X(ResetFences) X(AllocateMemory) X(FreeMemory) X(MapMemory) X(InvalidateMappedMemoryRanges) X(CreateBuffer) X(DestroyBuffer)      \
   X(GetBufferMemoryRequirements) X(BindBufferMemory) X(CreateBufferView) X(DestroyBufferView) X(CreateImage)         \
   X(DestroyImage) X(GetImageMemoryRequirements) X(GetImageSparseMemoryRequirements) X(BindImageMemory)               \
   X(CreateImageView) X(DestroyImageView) X(CreateSampler) X(CreateShaderModule) X(DestroyShaderModule)               \
   X(CreateDescriptorSetLayout) X(CreateDescriptorPool) X(ResetDescriptorPool) X(AllocateDescriptorSets)              \
   X(UpdateDescriptorSets) X(CreatePipelineLayout) X(CreateComputePipelines) X(CreateGraphicsPipelines)               \
   X(DestroyPipeline) X(CreateCommandPool) X(AllocateCommandBuffers) X(ResetCommandBuffer) X(BeginCommandBuffer)      \
   X(EndCommandBuffer) X(CmdPipelineBarrier) X(CmdBindPipeline) X(CmdBindDescriptorSets) X(CmdPushConstants)          \
   X(CmdDispatch) X(CmdBeginRendering) X(CmdEndRendering) X(CmdDraw) X(CmdDrawIndexed) X(CmdDrawIndirect) X(CmdDrawIndexedIndirect) X(CmdBindIndexBuffer) X(CmdCopyBuffer) X(CmdCopyBufferToImage) X(CmdCopyImageToBuffer) \
   X(CmdCopyImage) X(CmdClearColorImage) X(CmdSetViewport) X(CmdSetScissor) X(CreateQueryPool) X(DestroyQueryPool)     \
   X(CmdResetQueryPool) X(CmdBeginQuery) X(CmdEndQuery) X(GetQueryPoolResults) X(CmdExecuteCommands)
#define DECL(n) static PFN_vk##n p_##n;
INST_FNS(DECL)
DEV_FNS(DECL)
#undef DECL

static VkPhysicalDevice phys;
static VkDevice dev;
static VkQueue queue, bind_queue;
static VkPhysicalDeviceMemoryProperties mp;
static VkPhysicalDeviceProperties props;
static VkPhysicalDeviceFeatures feat;                 /* advertised, not only enabled */
static VkPhysicalDeviceVulkan12Properties props12;
static VkPhysicalDeviceVulkan12Features feat12;
static VkPhysicalDeviceFragmentShaderInterlockFeaturesEXT feat_ilk;
static int has_conservative, has_sparse_queue, has_local_read;
static VkCommandPool cpool;
static VkCommandBuffer cmd;
static VkFence fence;
static VkDescriptorSetLayout dsl;
static VkDescriptorPool dpool;
static VkPipelineLayout pl;

/* ---- report ---- */
enum { T_PASS, T_FAIL, T_SKIP };
static int counts[3], lost;
/* Set before setup(): no INFO lines; leave shaderResourceResidency disabled; enable dynamicRenderingLocalRead. */
static int quiet, no_residency, want_local_read;
static const char *cur_case = "setup", *filter;
static jmp_buf case_jmp;

__attribute__((format(printf, 3, 4))) static void
report(int st, const char *name, const char *fmt, ...)
{
   static const char *const s[3] = { "PASS", "FAIL", "SKIP" };
   va_list ap;
   printf("%s %s: ", s[st], name);
   va_start(ap, fmt);
   vprintf(fmt, ap);
   va_end(ap);
   printf("\n");
   counts[st]++;
}

#define VKC(expr)                                                                                                     \
   do {                                                                                                               \
      VkResult r_ = (expr);                                                                                           \
      if (r_ != VK_SUCCESS)                                                                                           \
         vk_failed(#expr, r_, __LINE__);                                                                              \
   } while (0)

static void
vk_failed(const char *what, VkResult r, int line)
{
   if (r == VK_ERROR_DEVICE_LOST || r == VK_TIMEOUT)
      lost = 1; /* a timed-out job may still run: nothing after it can be trusted */
   report(T_FAIL, cur_case, "%.100s returned %d at line %d", what, (int)r, line);
   longjmp(case_jmp, 1);
}

/* ---- objects of the running case, destroyed when it ends ---- */
enum { O_PIPE, O_IVIEW, O_BVIEW, O_IMAGE, O_BUFFER, O_MEM, O_KINDS };
static struct { int kind; uint64_t h; } objs[1024];
static unsigned nobj;

static void
track(int kind, uint64_t h)
{
   if (nobj < sizeof(objs) / sizeof(objs[0])) {
      objs[nobj].kind = kind;
      objs[nobj++].h = h;
   }
}
#define TRACK(kind, handle) track(kind, (uint64_t)(uintptr_t)(handle))

static void
cleanup(void)
{
   if (!lost) {
      p_DeviceWaitIdle(dev);
      for (int k = 0; k < O_KINDS; k++) {
         for (unsigned i = 0; i < nobj; i++) {
            void *h = (void *)(uintptr_t)objs[i].h;
            if (objs[i].kind != k)
               continue;
            switch (k) {
            case O_PIPE: p_DestroyPipeline(dev, h, NULL); break;
            case O_IVIEW: p_DestroyImageView(dev, h, NULL); break;
            case O_BVIEW: p_DestroyBufferView(dev, h, NULL); break;
            case O_IMAGE: p_DestroyImage(dev, h, NULL); break;
            case O_BUFFER: p_DestroyBuffer(dev, h, NULL); break;
            case O_MEM: p_FreeMemory(dev, h, NULL); break;
            }
         }
      }
      p_ResetDescriptorPool(dev, dpool, 0);
   }
   nobj = 0;
}

static void
run_case(const char *name, void (*fn)(void))
{
   if (filter && strncmp(name, filter, strlen(filter)))
      return;
   cur_case = name;
   printf("RUN %s\n", name); /* on disk before the case starts: names the case that takes the device down */
   fsync(STDOUT_FILENO);
   if (lost) {
      report(T_FAIL, name, "not run, the device was lost or hung in an earlier case");
      return;
   }
   if (!setjmp(case_jmp))
      fn();
   cleanup();
}

/* RESULT PASS needs every case to pass; skipped cases without a failure give RESULT SKIP. */
static int
finish(void)
{
   printf("SUMMARY pass=%d fail=%d skip=%d\n", counts[T_PASS], counts[T_FAIL], counts[T_SKIP]);
   printf("RESULT %s\n", counts[T_FAIL] || !(counts[T_PASS] + counts[T_SKIP]) ? "FAIL" : counts[T_SKIP] ? "SKIP" : "PASS");
   return counts[T_FAIL] || !(counts[T_PASS] + counts[T_SKIP]);
}

/* ---- helpers ---- */
__attribute__((unused)) static uint32_t
pat(uint32_t x, uint32_t y, uint32_t seed)
{
   uint32_t h = (x * 73856093u) ^ (y * 19349663u) ^ (seed * 83492791u);
   h ^= h >> 13;
   h *= 0x5bd1e995u;
   h ^= h >> 15;
   return h | 0x01010101u;
}

static VkDeviceMemory
alloc_mem(VkDeviceSize size, uint32_t bits, VkMemoryPropertyFlags want)
{
   VkMemoryAllocateInfo ai = { .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .allocationSize = size };
   int found = -1;
   for (uint32_t i = 0; i < mp.memoryTypeCount; i++) {
      if (!(bits & (1u << i)))
         continue;
      if ((mp.memoryTypes[i].propertyFlags & want) == want) {
         found = (int)i;
         break;
      }
      if (found < 0 && !(want & VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT))
         found = (int)i;
   }
   if (found < 0)
      vk_failed("memory type lookup", VK_ERROR_FEATURE_NOT_PRESENT, __LINE__);
   ai.memoryTypeIndex = (uint32_t)found;
   VkDeviceMemory m;
   VKC(p_AllocateMemory(dev, &ai, NULL, &m));
   TRACK(O_MEM, m);
   return m;
}

struct buf {
   VkBuffer b;
   VkMemoryRequirements mr;
   uint32_t *map;
};

static VkBuffer
create_buffer(VkDeviceSize size, VkBufferUsageFlags usage, VkBufferCreateFlags flags, VkMemoryRequirements *mr)
{
   VkBufferCreateInfo ci = { .sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, .flags = flags, .size = size, .usage = usage };
   VkBuffer b;
   VKC(p_CreateBuffer(dev, &ci, NULL, &b));
   TRACK(O_BUFFER, b);
   p_GetBufferMemoryRequirements(dev, b, mr);
   return b;
}

/* Host-visible buffer, zero-filled. */
static struct buf
host_buf(VkDeviceSize size)
{
   struct buf r;
   r.b = create_buffer(size, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_TRANSFER_SRC_BIT |
                                VK_BUFFER_USAGE_TRANSFER_DST_BIT | VK_BUFFER_USAGE_INDEX_BUFFER_BIT |
                                VK_BUFFER_USAGE_INDIRECT_BUFFER_BIT, 0, &r.mr);
   VkDeviceMemory m = alloc_mem(r.mr.size, r.mr.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT |
                                                                   VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
   VKC(p_BindBufferMemory(dev, r.b, m, 0));
   void *map;
   VKC(p_MapMemory(dev, m, 0, VK_WHOLE_SIZE, 0, &map));
   memset(map, 0xa5, size); /* so that a job that never ran cannot pass for one that wrote zeros */
   r.map = map;
   return r;
}

static VkImage
create_image(VkFormat f, uint32_t w, uint32_t h, uint32_t mips, uint32_t layers, VkSampleCountFlagBits samples,
             VkImageUsageFlags usage, VkImageCreateFlags flags)
{
   VkImageCreateInfo ci = { .sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, .flags = flags, .imageType = VK_IMAGE_TYPE_2D,
                            .format = f, .extent = { w, h, 1 }, .mipLevels = mips, .arrayLayers = layers,
                            .samples = samples, .tiling = VK_IMAGE_TILING_OPTIMAL, .usage = usage };
   VkImage i;
   VKC(p_CreateImage(dev, &ci, NULL, &i));
   TRACK(O_IMAGE, i);
   return i;
}

static VkImageView
create_view(VkImage i, VkFormat f, uint32_t mips, uint32_t layers, VkImageViewType type)
{
   VkImageViewCreateInfo ci = { .sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO, .image = i, .viewType = type,
                                .format = f, .subresourceRange = { f == VK_FORMAT_D16_UNORM ? VK_IMAGE_ASPECT_DEPTH_BIT : VK_IMAGE_ASPECT_COLOR_BIT,
                                                      0, mips, 0, layers } };
   VkImageView v;
   VKC(p_CreateImageView(dev, &ci, NULL, &v));
   TRACK(O_IVIEW, v);
   return v;
}

struct img {
   VkImage i;
   VkImageView v;
};

/* Ordinary (fully bound) image and a view of all of it. */
static struct img
plain_image(VkFormat f, uint32_t w, uint32_t h, uint32_t mips, uint32_t layers, VkSampleCountFlagBits samples,
            VkImageUsageFlags usage, VkImageViewType type)
{
   struct img r = { .i = create_image(f, w, h, mips, layers, samples, usage, 0) };
   VkMemoryRequirements mr;
   p_GetImageMemoryRequirements(dev, r.i, &mr);
   VKC(p_BindImageMemory(dev, r.i, alloc_mem(mr.size, mr.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT), 0));
   r.v = create_view(r.i, f, mips, layers, type);
   return r;
}

static void
begin(void)
{
   VkCommandBufferBeginInfo bi = { .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO,
                                   .flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT };
   VKC(p_ResetCommandBuffer(cmd, 0));
   VKC(p_BeginCommandBuffer(cmd, &bi));
}

/* Makes every earlier write available and visible to everything later, the host included. */
static void
barrier(void)
{
   VkMemoryBarrier b = { .sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER, .srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT,
                         .dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT };
   p_CmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                        VK_PIPELINE_STAGE_ALL_COMMANDS_BIT | VK_PIPELINE_STAGE_HOST_BIT, 0, 1, &b, 0, NULL, 0, NULL);
}

/* All images stay in GENERAL: no case depends on layout transitions keeping data. */
static void
to_general(VkImage i)
{
   VkImageMemoryBarrier b = { .sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,
                              .dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT,
                              .oldLayout = VK_IMAGE_LAYOUT_UNDEFINED, .newLayout = VK_IMAGE_LAYOUT_GENERAL,
                              .srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED, .dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
                              .image = i,
                              .subresourceRange = { VK_IMAGE_ASPECT_COLOR_BIT, 0, VK_REMAINING_MIP_LEVELS, 0,
                                                    VK_REMAINING_ARRAY_LAYERS } };
   p_CmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, NULL, 0, NULL,
                        1, &b);
}

static void
wait_fence(void)
{
   VKC(p_WaitForFences(dev, 1, &fence, VK_TRUE, 20000000000ull));
   VKC(p_ResetFences(dev, 1, &fence));
}

static void
submit(void)
{
   barrier();
   VKC(p_EndCommandBuffer(cmd));
   VkSubmitInfo si = { .sType = VK_STRUCTURE_TYPE_SUBMIT_INFO, .commandBufferCount = 1, .pCommandBuffers = &cmd };
   VKC(p_QueueSubmit(queue, 1, &si, fence));
   wait_fence();
}

/* One descriptor: set only the member that the slot's type uses. */
struct bnd {
   uint32_t slot;
   VkImageView view;
   VkSampler sampler;
   VkBuffer buffer;
   VkBufferView texel;
};

static VkDescriptorSet last_set; /* of the last bind_set() */
static void
bind_set(VkPipelineBindPoint bp, const struct bnd *b, uint32_t n)
{
   VkDescriptorSetAllocateInfo ai = { .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO, .descriptorPool = dpool,
                                      .descriptorSetCount = 1, .pSetLayouts = &dsl };
   VkDescriptorSet set;
   VKC(p_AllocateDescriptorSets(dev, &ai, &set));
   for (uint32_t i = 0; i < n; i++) {
      VkDescriptorImageInfo ii = { b[i].sampler, b[i].view, VK_IMAGE_LAYOUT_GENERAL };
      VkDescriptorBufferInfo bi = { b[i].buffer, 0, VK_WHOLE_SIZE };
      VkWriteDescriptorSet w = { .sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstSet = set, .dstBinding = b[i].slot,
                                 .descriptorCount = 1,
                                 .descriptorType = b[i].slot == 0 ? VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER
                                                   : b[i].texel   ? VK_DESCRIPTOR_TYPE_UNIFORM_TEXEL_BUFFER
                                                   : b[i].buffer  ? VK_DESCRIPTOR_TYPE_STORAGE_BUFFER
                                                                  : VK_DESCRIPTOR_TYPE_STORAGE_IMAGE,
                                 .pImageInfo = &ii, .pBufferInfo = &bi, .pTexelBufferView = &b[i].texel };
      p_UpdateDescriptorSets(dev, 1, &w, 0, NULL);
   }
   p_CmdBindDescriptorSets(cmd, bp, pl, 0, 1, &set, 0, NULL);
   last_set = set;
}

static VkShaderModule
module(const uint32_t *code, size_t size)
{
   VkShaderModuleCreateInfo ci = { .sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO, .codeSize = size, .pCode = code };
   VkShaderModule m;
   VKC(p_CreateShaderModule(dev, &ci, NULL, &m));
   return m;
}

struct gfx {
   VkFormat color; /* VK_FORMAT_UNDEFINED = no colour attachment */
   VkSampleCountFlagBits samples;
   int sample_rate, conservative;
   const uint32_t *gs; /* optional geometry shader */
   size_t gs_size;
   const uint32_t *tcs, *tes; /* optional tessellation shaders, for patches of 3 vertices */
   size_t tcs_size, tes_size;
   VkPrimitiveTopology topology; /* 0 = triangle list */
   int restart;
   VkCullModeFlags cull;
   VkFormat depth; /* VK_FORMAT_UNDEFINED = no depth attachment; else test LESS, write */
   const VkPipelineDepthStencilStateCreateInfo *zs; /* instead of that state, `depth` then has a stencil aspect */
   const VkRenderingInputAttachmentIndexInfoKHR *ia;
};

#define GFX_PIPE(vs, fs, g) gfx_pipe(module(vs, sizeof(vs)), module(fs, sizeof(fs)), g)
static VkPipeline
gfx_pipe(VkShaderModule vs, VkShaderModule fs, struct gfx g)
{
   VkPipelineShaderStageCreateInfo st[5] = {
      { .sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, .stage = VK_SHADER_STAGE_VERTEX_BIT, .module = vs, .pName = "main" },
      { .sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, .stage = VK_SHADER_STAGE_FRAGMENT_BIT, .module = fs, .pName = "main" },
   };
   uint32_t nst = 2;
#define STAGE(s, bit)                                                                                                 \
   if (g.s) {                                                                                                         \
      st[nst] = st[0];                                                                                                \
      st[nst].stage = bit;                                                                                            \
      st[nst++].module = module(g.s, g.s##_size);                                                                     \
   }
   STAGE(gs, VK_SHADER_STAGE_GEOMETRY_BIT)
   STAGE(tcs, VK_SHADER_STAGE_TESSELLATION_CONTROL_BIT)
   STAGE(tes, VK_SHADER_STAGE_TESSELLATION_EVALUATION_BIT)
#undef STAGE
   VkPipelineTessellationStateCreateInfo ts = { .sType = VK_STRUCTURE_TYPE_PIPELINE_TESSELLATION_STATE_CREATE_INFO,
                                                .patchControlPoints = 3 };
   VkPipelineVertexInputStateCreateInfo vi = { .sType = VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO };
   VkPipelineInputAssemblyStateCreateInfo ia = { .sType = VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO,
                                                 .topology = g.topology ? g.topology : VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST,
                                                 .primitiveRestartEnable = g.restart ? VK_TRUE : VK_FALSE };
   VkPipelineViewportStateCreateInfo vp = { .sType = VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO,
                                            .viewportCount = 1, .scissorCount = 1 };
   VkPipelineRasterizationConservativeStateCreateInfoEXT cr = {
      .sType = VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_CONSERVATIVE_STATE_CREATE_INFO_EXT,
      .conservativeRasterizationMode = VK_CONSERVATIVE_RASTERIZATION_MODE_OVERESTIMATE_EXT };
   VkPipelineRasterizationStateCreateInfo rs = { .sType = VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO,
                                                 .pNext = g.conservative ? &cr : NULL, .cullMode = g.cull,
                                                 .lineWidth = 1.0f };
   VkPipelineMultisampleStateCreateInfo ms = { .sType = VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO,
                                               .rasterizationSamples = g.samples,
                                               .sampleShadingEnable = g.sample_rate ? VK_TRUE : VK_FALSE,
                                               .minSampleShading = 1.0f };
   VkPipelineColorBlendAttachmentState ba = { .colorWriteMask = 0xf };
   VkPipelineColorBlendStateCreateInfo cb = { .sType = VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO,
                                              .attachmentCount = g.color != VK_FORMAT_UNDEFINED, .pAttachments = &ba };
   VkPipelineDepthStencilStateCreateInfo zs = { .sType = VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO,
                                                .depthTestEnable = VK_TRUE, .depthWriteEnable = VK_TRUE,
                                                .depthCompareOp = VK_COMPARE_OP_LESS };
   static const VkDynamicState dyn[2] = { VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR };
   VkPipelineDynamicStateCreateInfo ds = { .sType = VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO,
                                           .dynamicStateCount = 2, .pDynamicStates = dyn };
   VkPipelineRenderingCreateInfo ri = { .sType = VK_STRUCTURE_TYPE_PIPELINE_RENDERING_CREATE_INFO, .pNext = g.ia,
                                        .colorAttachmentCount = g.color != VK_FORMAT_UNDEFINED, .pColorAttachmentFormats = &g.color,
                                        .depthAttachmentFormat = g.depth,
                                        .stencilAttachmentFormat = g.zs ? g.depth : VK_FORMAT_UNDEFINED };
   VkGraphicsPipelineCreateInfo ci = { .sType = VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO, .pNext = &ri,
                                       .stageCount = nst, .pStages = st, .pVertexInputState = &vi, .pInputAssemblyState = &ia,
                                       .pTessellationState = g.tcs ? &ts : NULL, .pDepthStencilState = g.zs ? g.zs : g.depth ? &zs : NULL,
                                       .pViewportState = &vp, .pRasterizationState = &rs, .pMultisampleState = &ms,
                                       .pColorBlendState = &cb, .pDynamicState = &ds, .layout = pl };
   VkPipeline p;
   VKC(p_CreateGraphicsPipelines(dev, VK_NULL_HANDLE, 1, &ci, NULL, &p));
   TRACK(O_PIPE, p);
   for (uint32_t i = 0; i < nst; i++)
      p_DestroyShaderModule(dev, st[i].module, NULL);
   return p;
}

/* Starts rendering to `color` (or to nothing) with the pipeline, viewport, set and push constants bound. */
static void
begin_draw(VkPipeline pipe, VkImageView color, VkRect2D area, uint32_t w, uint32_t h, const struct bnd *b, uint32_t nb,
           const void *pc, uint32_t pc_size)
{
   VkRenderingAttachmentInfo at = { .sType = VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO, .imageView = color,
                                    .imageLayout = VK_IMAGE_LAYOUT_GENERAL, .loadOp = VK_ATTACHMENT_LOAD_OP_LOAD,
                                    .storeOp = VK_ATTACHMENT_STORE_OP_STORE };
   VkRenderingInfo ri = { .sType = VK_STRUCTURE_TYPE_RENDERING_INFO, .renderArea = area, .layerCount = 1,
                          .colorAttachmentCount = color != VK_NULL_HANDLE, .pColorAttachments = &at };
   VkViewport vp = { 0, 0, (float)w, (float)h, 0, 1 };
   bind_set(VK_PIPELINE_BIND_POINT_GRAPHICS, b, nb);
   p_CmdPushConstants(cmd, pl, VK_SHADER_STAGE_ALL, 0, pc_size, pc);
   p_CmdBeginRendering(cmd, &ri);
   p_CmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipe);
   p_CmdSetViewport(cmd, 0, 1, &vp);
   p_CmdSetScissor(cmd, 0, 1, &area);
}

/* ---- setup ---- */
static int
has_ext(const VkExtensionProperties *x, uint32_t n, const char *name)
{
   for (uint32_t i = 0; i < n; i++)
      if (!strcmp(x[i].extensionName, name))
         return 1;
   return 0;
}

static int
setup(int argc, char **argv)
{
   if (argc < 2) {
      printf("usage: %s <vulkan ICD .so> [case name prefix]\n", argv[0]);
      return 2;
   }
   filter = argc > 2 ? argv[2] : NULL;
   setvbuf(stdout, NULL, _IONBF, 0);
   if (setjmp(case_jmp)) {
      printf("RESULT FAIL\n");
      return 1;
   }
   void *lib = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
   if (!lib) {
      printf("FAIL dlopen %s\nRESULT FAIL\n", dlerror());
      return 1;
   }
   PFN_vkGetInstanceProcAddr gipa;
   void *sym = dlsym(lib, "vk_icdGetInstanceProcAddr");
   if (!sym)
      sym = dlsym(lib, "vkGetInstanceProcAddr");
   memcpy(&gipa, &sym, sizeof(gipa));
   PFN_vkCreateInstance CreateInstance = gipa ? (PFN_vkCreateInstance)gipa(NULL, "vkCreateInstance") : NULL;
   if (!CreateInstance) {
      printf("FAIL no vkCreateInstance\nRESULT FAIL\n");
      return 1;
   }
   VkApplicationInfo app = { .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO, .apiVersion = VK_API_VERSION_1_3 };
   VkInstanceCreateInfo ici = { .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, .pApplicationInfo = &app };
   VkInstance inst;
   VKC(CreateInstance(&ici, NULL, &inst));
#define LOAD(n)                                                                                                       \
   p_##n = (PFN_vk##n)gipa(inst, "vk" #n);                                                                            \
   if (!p_##n) {                                                                                                      \
      printf("FAIL missing vk" #n "\nRESULT FAIL\n");                                                                 \
      return 1;                                                                                                       \
   }
   INST_FNS(LOAD)
#undef LOAD

   VkPhysicalDevice pds[8];
   uint32_t nd = 8;
   VkResult er = p_EnumeratePhysicalDevices(inst, &nd, pds);
   if ((er != VK_SUCCESS && er != VK_INCOMPLETE) || !nd) {
      printf("FAIL no physical device (%d)\nRESULT FAIL\n", (int)er);
      return 1;
   }
   phys = pds[0]; /* the ICD is chosen by path; a non-Mali device is a host check of the test itself */
   VkPhysicalDeviceProperties2 p2 = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2, .pNext = &props12 };
   props12.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_PROPERTIES;
   for (uint32_t i = 0; i < nd; i++) {
      p_GetPhysicalDeviceProperties2(pds[i], &p2);
      if (strstr(p2.properties.deviceName, "Mali")) {
         phys = pds[i];
         break;
      }
   }
   p_GetPhysicalDeviceProperties2(phys, &p2);
   props = p2.properties;
   if (!quiet)
      printf("INFO device %s, id 0x%x, driver %s %s, apiVersion %u.%u.%u\n", props.deviceName, props.deviceID,
          props12.driverName, props12.driverInfo, VK_API_VERSION_MAJOR(props.apiVersion),
          VK_API_VERSION_MINOR(props.apiVersion), VK_API_VERSION_PATCH(props.apiVersion));
   if (props.apiVersion < VK_API_VERSION_1_3) {
      printf("FAIL Vulkan 1.3 needed (vkd3d-proton minimum)\nRESULT FAIL\n");
      return 1;
   }
   p_GetPhysicalDeviceMemoryProperties(phys, &mp);

   uint32_t nx = 0;
   p_EnumerateDeviceExtensionProperties(phys, NULL, &nx, NULL);
   VkExtensionProperties *xp = calloc(nx ? nx : 1, sizeof(*xp));
   if (!xp)
      return 1;
   p_EnumerateDeviceExtensionProperties(phys, NULL, &nx, xp);
   int has_ilk = has_ext(xp, nx, VK_EXT_FRAGMENT_SHADER_INTERLOCK_EXTENSION_NAME);
   has_conservative = has_ext(xp, nx, VK_EXT_CONSERVATIVE_RASTERIZATION_EXTENSION_NAME);
   has_local_read = has_ext(xp, nx, VK_KHR_DYNAMIC_RENDERING_LOCAL_READ_EXTENSION_NAME);
   free(xp);

   feat_ilk.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FRAGMENT_SHADER_INTERLOCK_FEATURES_EXT;
   feat12.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES;
   feat12.pNext = has_ilk ? &feat_ilk : NULL;
   VkPhysicalDeviceFeatures2 f2 = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2, .pNext = &feat12 };
   p_GetPhysicalDeviceFeatures2(phys, &f2);
   feat = f2.features;

   VkQueueFamilyProperties qf[16];
   uint32_t nq = 16, gq = ~0u, sq = ~0u;
   p_GetPhysicalDeviceQueueFamilyProperties(phys, &nq, qf);
   for (uint32_t i = 0; i < nq; i++) {
      if (gq == ~0u && (qf[i].queueFlags & VK_QUEUE_GRAPHICS_BIT) && (qf[i].queueFlags & VK_QUEUE_COMPUTE_BIT))
         gq = i;
      if (sq == ~0u && (qf[i].queueFlags & VK_QUEUE_SPARSE_BINDING_BIT))
         sq = i;
   }
   if (gq == ~0u) {
      printf("FAIL no graphics+compute queue\nRESULT FAIL\n");
      return 1;
   }
   if (qf[gq].queueFlags & VK_QUEUE_SPARSE_BINDING_BIT)
      sq = gq;
   has_sparse_queue = sq != ~0u;

   float prio = 1.0f;
   VkDeviceQueueCreateInfo qci[2] = {
      { .sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, .queueFamilyIndex = gq, .queueCount = 1, .pQueuePriorities = &prio },
      { .sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, .queueFamilyIndex = sq, .queueCount = 1, .pQueuePriorities = &prio },
   };
   VkPhysicalDeviceFragmentShaderInterlockFeaturesEXT e_ilk = feat_ilk;
   e_ilk.pNext = NULL;
   e_ilk.fragmentShaderShadingRateInterlock = VK_FALSE;
   VkPhysicalDeviceVulkan13Features e13 = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES,
                                            .pNext = has_ilk ? &e_ilk : NULL, .dynamicRendering = VK_TRUE };
   VkPhysicalDeviceVulkan12Features e12 = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES, .pNext = &e13,
                                            .samplerFilterMinmax = feat12.samplerFilterMinmax,
                                            .descriptorBindingSampledImageUpdateAfterBind =
                                               feat12.descriptorBindingSampledImageUpdateAfterBind };
   VkPhysicalDeviceFeatures ef = { .sparseBinding = feat.sparseBinding, .geometryShader = feat.geometryShader, .tessellationShader = feat.tessellationShader,
                                   .sparseResidencyBuffer = feat.sparseResidencyBuffer,
                                   .sparseResidencyImage2D = feat.sparseResidencyImage2D,
                                   .sparseResidencyAliased = feat.sparseResidencyAliased,
                                   .shaderResourceResidency = feat.shaderResourceResidency && !no_residency,
                                   .shaderResourceMinLod = feat.shaderResourceMinLod,
                                   .fragmentStoresAndAtomics = feat.fragmentStoresAndAtomics,
                                   .sampleRateShading = feat.sampleRateShading,
                                   .occlusionQueryPrecise = feat.occlusionQueryPrecise,
                                   .textureCompressionBC = feat.textureCompressionBC };
   VkPhysicalDeviceDynamicRenderingLocalReadFeaturesKHR e_lr = {
      .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DYNAMIC_RENDERING_LOCAL_READ_FEATURES_KHR, .pNext = e13.pNext,
      .dynamicRenderingLocalRead = VK_TRUE }; /* the extension requires the feature */
   if (want_local_read && has_local_read)
      e13.pNext = &e_lr;
   const char *dx[3];
   uint32_t ndx = 0;
   if (has_ilk)
      dx[ndx++] = VK_EXT_FRAGMENT_SHADER_INTERLOCK_EXTENSION_NAME;
   if (has_conservative)
      dx[ndx++] = VK_EXT_CONSERVATIVE_RASTERIZATION_EXTENSION_NAME;
   if (want_local_read && has_local_read)
      dx[ndx++] = VK_KHR_DYNAMIC_RENDERING_LOCAL_READ_EXTENSION_NAME;
   VkDeviceCreateInfo dci = { .sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, .pNext = &e12,
                              .queueCreateInfoCount = has_sparse_queue && sq != gq ? 2 : 1, .pQueueCreateInfos = qci,
                              .enabledExtensionCount = ndx, .ppEnabledExtensionNames = dx, .pEnabledFeatures = &ef };
   VKC(p_CreateDevice(phys, &dci, NULL, &dev));
#define LOAD(n)                                                                                                       \
   p_##n = (PFN_vk##n)p_GetDeviceProcAddr(dev, "vk" #n);                                                              \
   if (!p_##n) {                                                                                                      \
      printf("FAIL missing vk" #n "\nRESULT FAIL\n");                                                                 \
      return 1;                                                                                                       \
   }
   DEV_FNS(LOAD)
#undef LOAD
   p_GetDeviceQueue(dev, gq, 0, &queue);
   if (has_sparse_queue)
      p_GetDeviceQueue(dev, sq, 0, &bind_queue);

   VkCommandPoolCreateInfo cpi = { .sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,
                                   .flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT, .queueFamilyIndex = gq };
   VKC(p_CreateCommandPool(dev, &cpi, NULL, &cpool));
   VkCommandBufferAllocateInfo cai = { .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, .commandPool = cpool,
                                       .level = VK_COMMAND_BUFFER_LEVEL_PRIMARY, .commandBufferCount = 1 };
   VKC(p_AllocateCommandBuffers(dev, &cai, &cmd));
   VkFenceCreateInfo fci = { .sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO };
   VKC(p_CreateFence(dev, &fci, NULL, &fence));

   static const VkDescriptorType types[7] = {
      VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
      VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, VK_DESCRIPTOR_TYPE_UNIFORM_TEXEL_BUFFER, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE,
      VK_DESCRIPTOR_TYPE_STORAGE_IMAGE };
   VkDescriptorSetLayoutBinding lb[7];
   VkDescriptorPoolSize ps[7];
   for (uint32_t i = 0; i < 7; i++) {
      lb[i] = (VkDescriptorSetLayoutBinding){ i, types[i], 1, VK_SHADER_STAGE_COMPUTE_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, NULL };
      ps[i] = (VkDescriptorPoolSize){ types[i], 256 };
   }
   VkDescriptorSetLayoutCreateInfo li = { .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO, .bindingCount = 7, .pBindings = lb };
   VKC(p_CreateDescriptorSetLayout(dev, &li, NULL, &dsl));
   VkDescriptorPoolCreateInfo dpi = { .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO, .maxSets = 256, .poolSizeCount = 7, .pPoolSizes = ps };
   VKC(p_CreateDescriptorPool(dev, &dpi, NULL, &dpool));
   VkPushConstantRange pcr = { VK_SHADER_STAGE_ALL, 0, 64 };
   VkPipelineLayoutCreateInfo pli = { .sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, .setLayoutCount = 1,
                                      .pSetLayouts = &dsl, .pushConstantRangeCount = 1, .pPushConstantRanges = &pcr };
   VKC(p_CreatePipelineLayout(dev, &pli, NULL, &pl));
   return 0;
}
#endif
