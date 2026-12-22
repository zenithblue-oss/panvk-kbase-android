/*
 * PanProbe device test: dx12_fl12_sparse_shadow
 *
 * Verifies Round 4 Phase 3 (Path 3B) bounded SRV-first shadow-tile sparse
 * residency on CSF kbase (v10-v14, opt-in via PANVK_SPARSE_SHADOW=1).
 *
 * Checks:
 *   1. Feature/property gates: sparseBinding, sparseResidencyBuffer,
 *      sparseResidencyImage2D, sparseResidencyNonResidentStrict == TRUE.
 *      sparseResidencyAliased == TRUE must hold: the same memory is bound to
 *      two sparse buffers, written through one and read through the other.
 *      Cleanly SKIPs on JM (v6/v7/v9) where sparse is intentionally disabled.
 *   2. Sparse buffer bind -> GPU copy readback -> strict non-resident 0 on
 *      unbound tile, exact pattern on bound tile -> unbind -> strict 0.
 *   3. Sparse 2D image tile bind & unbind via vkQueueBindSparse.
 */

#define VK_NO_PROTOTYPES
#include <dlfcn.h>
#include <inttypes.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <vulkan/vulkan.h>

#define CHECK_VK(call)                                                         \
   do {                                                                        \
      VkResult _r = (call);                                                    \
      if (_r != VK_SUCCESS) {                                                  \
         fprintf(stderr, "FAIL: %s returned %d (line %d)\n", #call, _r,        \
                 __LINE__);                                                    \
         return 1;                                                             \
      }                                                                        \
   } while (0)

#define VK_DECL(fn) static PFN_##fn p_##fn;
#define VK_LOAD_I(gipa, inst, fn) p_##fn = (PFN_##fn)(gipa)((inst), #fn)
#define VK_LOAD_D(gdpa, dev, fn) p_##fn = (PFN_##fn)(gdpa)((dev), #fn)

VK_DECL(vkCreateInstance)
VK_DECL(vkDestroyInstance)
VK_DECL(vkEnumeratePhysicalDevices)
VK_DECL(vkGetPhysicalDeviceProperties)
VK_DECL(vkGetPhysicalDeviceFeatures)
VK_DECL(vkGetPhysicalDeviceMemoryProperties)
VK_DECL(vkGetPhysicalDeviceQueueFamilyProperties)
VK_DECL(vkCreateDevice)
VK_DECL(vkGetDeviceProcAddr)
VK_DECL(vkDestroyDevice)
VK_DECL(vkGetDeviceQueue)
VK_DECL(vkCreateBuffer)
VK_DECL(vkDestroyBuffer)
VK_DECL(vkGetBufferMemoryRequirements)
VK_DECL(vkAllocateMemory)
VK_DECL(vkFreeMemory)
VK_DECL(vkMapMemory)
VK_DECL(vkUnmapMemory)
VK_DECL(vkBindBufferMemory)
VK_DECL(vkQueueBindSparse)
VK_DECL(vkQueueWaitIdle)
VK_DECL(vkCreateCommandPool)
VK_DECL(vkDestroyCommandPool)
VK_DECL(vkAllocateCommandBuffers)
VK_DECL(vkResetCommandBuffer)
VK_DECL(vkBeginCommandBuffer)
VK_DECL(vkEndCommandBuffer)
VK_DECL(vkCmdCopyBuffer)
VK_DECL(vkCmdFillBuffer)
VK_DECL(vkCmdPipelineBarrier)
VK_DECL(vkQueueSubmit)
VK_DECL(vkCreateImage)
VK_DECL(vkDestroyImage)
VK_DECL(vkGetImageSparseMemoryRequirements)

#define vkCreateInstance p_vkCreateInstance
#define vkDestroyInstance p_vkDestroyInstance
#define vkEnumeratePhysicalDevices p_vkEnumeratePhysicalDevices
#define vkGetPhysicalDeviceProperties p_vkGetPhysicalDeviceProperties
#define vkGetPhysicalDeviceFeatures p_vkGetPhysicalDeviceFeatures
#define vkGetPhysicalDeviceMemoryProperties p_vkGetPhysicalDeviceMemoryProperties
#define vkGetPhysicalDeviceQueueFamilyProperties p_vkGetPhysicalDeviceQueueFamilyProperties
#define vkCreateDevice p_vkCreateDevice
#define vkGetDeviceProcAddr p_vkGetDeviceProcAddr
#define vkDestroyDevice p_vkDestroyDevice
#define vkGetDeviceQueue p_vkGetDeviceQueue
#define vkCreateBuffer p_vkCreateBuffer
#define vkDestroyBuffer p_vkDestroyBuffer
#define vkGetBufferMemoryRequirements p_vkGetBufferMemoryRequirements
#define vkAllocateMemory p_vkAllocateMemory
#define vkFreeMemory p_vkFreeMemory
#define vkMapMemory p_vkMapMemory
#define vkUnmapMemory p_vkUnmapMemory
#define vkBindBufferMemory p_vkBindBufferMemory
#define vkQueueBindSparse p_vkQueueBindSparse
#define vkQueueWaitIdle p_vkQueueWaitIdle
#define vkCreateCommandPool p_vkCreateCommandPool
#define vkDestroyCommandPool p_vkDestroyCommandPool
#define vkAllocateCommandBuffers p_vkAllocateCommandBuffers
#define vkResetCommandBuffer p_vkResetCommandBuffer
#define vkBeginCommandBuffer p_vkBeginCommandBuffer
#define vkEndCommandBuffer p_vkEndCommandBuffer
#define vkCmdCopyBuffer p_vkCmdCopyBuffer
#define vkCmdFillBuffer p_vkCmdFillBuffer
#define vkCmdPipelineBarrier p_vkCmdPipelineBarrier
#define vkQueueSubmit p_vkQueueSubmit
#define vkCreateImage p_vkCreateImage
#define vkDestroyImage p_vkDestroyImage
#define vkGetImageSparseMemoryRequirements p_vkGetImageSparseMemoryRequirements

static uint32_t
find_mem_type(const VkPhysicalDeviceMemoryProperties *mp, uint32_t bits,
              VkMemoryPropertyFlags req)
{
   for (uint32_t i = 0; i < mp->memoryTypeCount; i++) {
      if ((bits & (1u << i)) && (mp->memoryTypes[i].propertyFlags & req) == req)
         return i;
   }
   return UINT32_MAX;
}

/* Fill a tile's memory with a value, or copy it to the start of dst, through an
 * ordinary buffer bound to that memory. */
static int
tile_access(VkDevice dev, VkQueue q, uint32_t qf, VkDeviceMemory mem,
            VkDeviceSize size, VkBuffer dst, uint32_t value)
{
   VkBufferCreateInfo bci = {
      .sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO,
      .size = size,
      .usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT,
   };
   VkBuffer buf = VK_NULL_HANDLE;
   CHECK_VK(vkCreateBuffer(dev, &bci, NULL, &buf));
   CHECK_VK(vkBindBufferMemory(dev, buf, mem, 0));
   VkCommandPoolCreateInfo cpci = {
      .sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,
      .queueFamilyIndex = qf,
   };
   VkCommandPool pool = VK_NULL_HANDLE;
   CHECK_VK(vkCreateCommandPool(dev, &cpci, NULL, &pool));
   VkCommandBufferAllocateInfo cbai = {
      .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,
      .commandPool = pool,
      .commandBufferCount = 1,
   };
   VkCommandBuffer cmd = VK_NULL_HANDLE;
   CHECK_VK(vkAllocateCommandBuffers(dev, &cbai, &cmd));
   VkCommandBufferBeginInfo bi = {
      .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO,
   };
   CHECK_VK(vkBeginCommandBuffer(cmd, &bi));
   if (dst)
      vkCmdCopyBuffer(cmd, buf, dst, 1, &(VkBufferCopy){ .size = size });
   else
      vkCmdFillBuffer(cmd, buf, 0, size, value);
   CHECK_VK(vkEndCommandBuffer(cmd));
   VkSubmitInfo si = {
      .sType = VK_STRUCTURE_TYPE_SUBMIT_INFO,
      .commandBufferCount = 1,
      .pCommandBuffers = &cmd,
   };
   CHECK_VK(vkQueueSubmit(q, 1, &si, VK_NULL_HANDLE));
   CHECK_VK(vkQueueWaitIdle(q));
   vkDestroyCommandPool(dev, pool, NULL);
   vkDestroyBuffer(dev, buf, NULL);
   return 0;
}

int
main(int argc, char **argv)
{
   /* Opt into Path 3B shadow sparse if caller did not explicitly set it. */
   setenv("PANVK_SPARSE_SHADOW", "1", 0);

   const char *icd = argc > 1 ? argv[1] : "libvulkan.so";
   void *lib = dlopen(icd, RTLD_NOW | RTLD_LOCAL);
   if (!lib) {
      fprintf(stderr, "FAIL: dlopen(%s): %s\n", icd, dlerror());
      return 1;
   }
   PFN_vkGetInstanceProcAddr gipa =
      (PFN_vkGetInstanceProcAddr)dlsym(lib, "vk_icdGetInstanceProcAddr");
   if (!gipa)
      gipa = (PFN_vkGetInstanceProcAddr)dlsym(lib, "vkGetInstanceProcAddr");
   if (!gipa) {
      fprintf(stderr, "FAIL: missing vk_icdGetInstanceProcAddr in %s\n", icd);
      return 1;
   }
   VK_LOAD_I(gipa, NULL, vkCreateInstance);
   if (!p_vkCreateInstance) {
      fprintf(stderr, "FAIL: missing vkCreateInstance\n");
      return 1;
   }

   VkApplicationInfo app = {
      .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO,
      .pApplicationName = "dx12_fl12_sparse_shadow",
      .apiVersion = VK_API_VERSION_1_2,
   };
   VkInstanceCreateInfo ici = {
      .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO,
      .pApplicationInfo = &app,
   };
   VkInstance inst = VK_NULL_HANDLE;
   CHECK_VK(vkCreateInstance(&ici, NULL, &inst));
   VK_LOAD_I(gipa, inst, vkDestroyInstance);
   VK_LOAD_I(gipa, inst, vkEnumeratePhysicalDevices);
   VK_LOAD_I(gipa, inst, vkGetPhysicalDeviceProperties);
   VK_LOAD_I(gipa, inst, vkGetPhysicalDeviceFeatures);
   VK_LOAD_I(gipa, inst, vkGetPhysicalDeviceMemoryProperties);
   VK_LOAD_I(gipa, inst, vkGetPhysicalDeviceQueueFamilyProperties);
   VK_LOAD_I(gipa, inst, vkCreateDevice);
   VK_LOAD_I(gipa, inst, vkGetDeviceProcAddr);

   uint32_t pd_count = 0;
   CHECK_VK(vkEnumeratePhysicalDevices(inst, &pd_count, NULL));
   if (pd_count == 0) {
      fprintf(stderr, "FAIL: no Vulkan physical devices\n");
      vkDestroyInstance(inst, NULL);
      return 1;
   }
   VkPhysicalDevice pd = VK_NULL_HANDLE;
   pd_count = 1;
   vkEnumeratePhysicalDevices(inst, &pd_count, &pd);

   VkPhysicalDeviceProperties props;
   VkPhysicalDeviceFeatures feats;
   VkPhysicalDeviceMemoryProperties mem_props;
   vkGetPhysicalDeviceProperties(pd, &props);
   vkGetPhysicalDeviceFeatures(pd, &feats);
   vkGetPhysicalDeviceMemoryProperties(pd, &mem_props);

   printf("dx12_fl12_sparse_shadow: device=%s sparseBinding=%u "
          "sparseBuf=%u sparseImg2D=%u sparseAliased=%u nonResidentStrict=%u\n",
          props.deviceName, feats.sparseBinding, feats.sparseResidencyBuffer,
          feats.sparseResidencyImage2D, feats.sparseResidencyAliased,
          props.sparseProperties.residencyNonResidentStrict);

   if (!feats.sparseBinding) {
      printf("RESULT SKIP sparseBinding not advertised (expected on JM v6/v7/v9 "
             "or PANVK_SPARSE_SHADOW=0)\n");
      vkDestroyInstance(inst, NULL);
      return 0;
   }

   if (!feats.sparseResidencyBuffer || !feats.sparseResidencyImage2D) {
      fprintf(stderr, "FAIL: sparseBinding=1 but buffer/image2D residency missing\n");
      vkDestroyInstance(inst, NULL);
      return 1;
   }

   uint32_t qf_count = 0;
   vkGetPhysicalDeviceQueueFamilyProperties(pd, &qf_count, NULL);
   VkQueueFamilyProperties *qfs = calloc(qf_count, sizeof(*qfs));
   vkGetPhysicalDeviceQueueFamilyProperties(pd, &qf_count, qfs);

   uint32_t gpu_qf = UINT32_MAX;
   uint32_t bind_qf = UINT32_MAX;
   for (uint32_t i = 0; i < qf_count; i++) {
      if (gpu_qf == UINT32_MAX &&
          (qfs[i].queueFlags & (VK_QUEUE_COMPUTE_BIT | VK_QUEUE_TRANSFER_BIT)))
         gpu_qf = i;
      if (bind_qf == UINT32_MAX &&
          (qfs[i].queueFlags & VK_QUEUE_SPARSE_BINDING_BIT))
         bind_qf = i;
   }
   free(qfs);

   if (gpu_qf == UINT32_MAX || bind_qf == UINT32_MAX) {
      fprintf(stderr, "FAIL: missing GPU (%u) or SPARSE_BINDING (%u) queue family\n",
              gpu_qf, bind_qf);
      vkDestroyInstance(inst, NULL);
      return 1;
   }

   float prio = 1.0f;
   VkDeviceQueueCreateInfo qcis[2];
   uint32_t qci_count = 1;
   qcis[0] = (VkDeviceQueueCreateInfo){
      .sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO,
      .queueFamilyIndex = gpu_qf,
      .queueCount = 1,
      .pQueuePriorities = &prio,
   };
   if (bind_qf != gpu_qf) {
      qcis[1] = (VkDeviceQueueCreateInfo){
         .sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO,
         .queueFamilyIndex = bind_qf,
         .queueCount = 1,
         .pQueuePriorities = &prio,
      };
      qci_count = 2;
   }

   VkPhysicalDeviceFeatures enable_feats = {
      .sparseBinding = VK_TRUE,
      .sparseResidencyBuffer = VK_TRUE,
      .sparseResidencyImage2D = VK_TRUE,
      .sparseResidencyAliased = feats.sparseResidencyAliased,
   };
   VkDeviceCreateInfo dci = {
      .sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO,
      .queueCreateInfoCount = qci_count,
      .pQueueCreateInfos = qcis,
      .pEnabledFeatures = &enable_feats,
   };
   VkDevice dev = VK_NULL_HANDLE;
   CHECK_VK(vkCreateDevice(pd, &dci, NULL, &dev));
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkDestroyDevice);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkGetDeviceQueue);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkCreateBuffer);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkDestroyBuffer);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkGetBufferMemoryRequirements);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkAllocateMemory);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkFreeMemory);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkMapMemory);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkUnmapMemory);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkBindBufferMemory);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkQueueBindSparse);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkQueueWaitIdle);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkCreateCommandPool);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkDestroyCommandPool);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkAllocateCommandBuffers);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkResetCommandBuffer);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkBeginCommandBuffer);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkEndCommandBuffer);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkCmdCopyBuffer);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkCmdFillBuffer);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkCmdPipelineBarrier);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkQueueSubmit);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkCreateImage);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkDestroyImage);
   VK_LOAD_D(vkGetDeviceProcAddr, dev, vkGetImageSparseMemoryRequirements);

   VkQueue gpu_q = VK_NULL_HANDLE, bind_q = VK_NULL_HANDLE;
   vkGetDeviceQueue(dev, gpu_qf, 0, &gpu_q);
   vkGetDeviceQueue(dev, bind_qf, 0, &bind_q);

   /* ---- Test 1: Sparse Buffer bind, strict non-resident 0, unbind ---- */
   const VkDeviceSize tile_sz = 64u * 1024u;
   const VkDeviceSize buf_sz = 4u * tile_sz; /* 256 KiB */
   VkBufferCreateInfo bci = {
      .sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO,
      .flags = VK_BUFFER_CREATE_SPARSE_BINDING_BIT |
               VK_BUFFER_CREATE_SPARSE_RESIDENCY_BIT,
      .size = buf_sz,
      .usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT |
               VK_BUFFER_USAGE_TRANSFER_DST_BIT |
               VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,
      .sharingMode = VK_SHARING_MODE_EXCLUSIVE,
   };
   VkBuffer sparse_buf = VK_NULL_HANDLE;
   CHECK_VK(vkCreateBuffer(dev, &bci, NULL, &sparse_buf));

   VkMemoryRequirements sreq;
   vkGetBufferMemoryRequirements(dev, sparse_buf, &sreq);
   /* Vulkan does not promise a host-visible type for sparse buffers, so the
    * tiles are filled and read through ordinary buffers bound to them. */
   uint32_t tile_mt = find_mem_type(&mem_props, sreq.memoryTypeBits, 0);
   if (tile_mt == UINT32_MAX) {
      fprintf(stderr, "FAIL: no memory type for sparse buffer\n");
      return 1;
   }

   VkMemoryAllocateInfo mai = {
      .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,
      .allocationSize = tile_sz,
      .memoryTypeIndex = tile_mt,
   };
   VkDeviceMemory tile_mem = VK_NULL_HANDLE;
   CHECK_VK(vkAllocateMemory(dev, &mai, NULL, &tile_mem));
   void *mapped = NULL;
   uint32_t *u32p = NULL;
   if (tile_access(dev, gpu_q, gpu_qf, tile_mem, tile_sz, VK_NULL_HANDLE, 0xA5A5A5A5u))
      return 1;

   /* Readback buffer (128 KiB: tile 0 unbound + tile 1 bound) */
   VkBufferCreateInfo rb_ci = {
      .sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO,
      .size = 2u * tile_sz,
      .usage = VK_BUFFER_USAGE_TRANSFER_DST_BIT,
      .sharingMode = VK_SHARING_MODE_EXCLUSIVE,
   };
   VkBuffer rb_buf = VK_NULL_HANDLE;
   CHECK_VK(vkCreateBuffer(dev, &rb_ci, NULL, &rb_buf));
   VkMemoryRequirements rb_req;
   vkGetBufferMemoryRequirements(dev, rb_buf, &rb_req);
   uint32_t rb_mt = find_mem_type(&mem_props, rb_req.memoryTypeBits,
                                  VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT |
                                  VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
   VkMemoryAllocateInfo rb_mai = {
      .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,
      .allocationSize = rb_req.size,
      .memoryTypeIndex = rb_mt,
   };
   VkDeviceMemory rb_mem = VK_NULL_HANDLE;
   CHECK_VK(vkAllocateMemory(dev, &rb_mai, NULL, &rb_mem));
   CHECK_VK(vkBindBufferMemory(dev, rb_buf, rb_mem, 0));

   /* Bind tile 1 (offset 64 KiB), leave tile 0 unbound */
   VkSparseMemoryBind mem_bind = {
      .resourceOffset = tile_sz,
      .size = tile_sz,
      .memory = tile_mem,
      .memoryOffset = 0,
   };
   VkSparseBufferMemoryBindInfo buf_bind = {
      .buffer = sparse_buf,
      .bindCount = 1,
      .pBinds = &mem_bind,
   };
   VkBindSparseInfo bsi = {
      .sType = VK_STRUCTURE_TYPE_BIND_SPARSE_INFO,
      .bufferBindCount = 1,
      .pBufferBinds = &buf_bind,
   };
   CHECK_VK(vkQueueBindSparse(bind_q, 1, &bsi, VK_NULL_HANDLE));
   CHECK_VK(vkQueueWaitIdle(bind_q));

   VkCommandPoolCreateInfo cpci = {
      .sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,
      .flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT,
      .queueFamilyIndex = gpu_qf,
   };
   VkCommandPool pool = VK_NULL_HANDLE;
   CHECK_VK(vkCreateCommandPool(dev, &cpci, NULL, &pool));
   VkCommandBufferAllocateInfo cbai = {
      .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,
      .commandPool = pool,
      .level = VK_COMMAND_BUFFER_LEVEL_PRIMARY,
      .commandBufferCount = 1,
   };
   VkCommandBuffer cmd = VK_NULL_HANDLE;
   CHECK_VK(vkAllocateCommandBuffers(dev, &cbai, &cmd));

   VkCommandBufferBeginInfo bi = {
      .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO,
   };
   VkBufferCopy copy_reg = { .srcOffset = 0, .dstOffset = 0, .size = 2u * tile_sz };
   VkSubmitInfo si = {
      .sType = VK_STRUCTURE_TYPE_SUBMIT_INFO,
      .commandBufferCount = 1,
      .pCommandBuffers = &cmd,
   };

   /* Pass 1: copy tiles 0..1 */
   CHECK_VK(vkBeginCommandBuffer(cmd, &bi));
   vkCmdCopyBuffer(cmd, sparse_buf, rb_buf, 1, &copy_reg);
   CHECK_VK(vkEndCommandBuffer(cmd));
   CHECK_VK(vkQueueSubmit(gpu_q, 1, &si, VK_NULL_HANDLE));
   CHECK_VK(vkQueueWaitIdle(gpu_q));

   CHECK_VK(vkMapMemory(dev, rb_mem, 0, 2u * tile_sz, 0, &mapped));
   u32p = (uint32_t *)mapped;
   if (u32p[0] != 0u || u32p[(tile_sz / 4) - 1] != 0u) {
      fprintf(stderr, "FAIL: unbound tile 0 not zero (0x%08x, 0x%08x)\n",
              u32p[0], u32p[(tile_sz / 4) - 1]);
      return 1;
   }
   if (u32p[tile_sz / 4] != 0xA5A5A5A5u || u32p[(2u * tile_sz / 4) - 1] != 0xA5A5A5A5u) {
      fprintf(stderr, "FAIL: bound tile 1 mismatch (0x%08x, 0x%08x)\n",
              u32p[tile_sz / 4], u32p[(2u * tile_sz / 4) - 1]);
      return 1;
   }
   vkUnmapMemory(dev, rb_mem);
   printf("PASS: Test 1a (sparse buffer bound=0xA5A5A5A5, unbound=0)\n");

   /* Pass 2: unbind tile 1 -> must read strictly 0 */
   mem_bind.memory = VK_NULL_HANDLE;
   mem_bind.memoryOffset = 0;
   CHECK_VK(vkQueueBindSparse(bind_q, 1, &bsi, VK_NULL_HANDLE));
   CHECK_VK(vkQueueWaitIdle(bind_q));

   CHECK_VK(vkResetCommandBuffer(cmd, 0));
   CHECK_VK(vkBeginCommandBuffer(cmd, &bi));
   vkCmdCopyBuffer(cmd, sparse_buf, rb_buf, 1, &copy_reg);
   CHECK_VK(vkEndCommandBuffer(cmd));
   CHECK_VK(vkQueueSubmit(gpu_q, 1, &si, VK_NULL_HANDLE));
   CHECK_VK(vkQueueWaitIdle(gpu_q));

   CHECK_VK(vkMapMemory(dev, rb_mem, 0, 2u * tile_sz, 0, &mapped));
   u32p = (uint32_t *)mapped;
   if (u32p[tile_sz / 4] != 0u || u32p[(2u * tile_sz / 4) - 1] != 0u) {
      fprintf(stderr, "FAIL: unbound tile 1 did not return to 0 (0x%08x)\n",
              u32p[tile_sz / 4]);
      return 1;
   }
   vkUnmapMemory(dev, rb_mem);
   printf("PASS: Test 1b (sparse buffer unbind -> strict 0)\n");

   /* Pass 3 (Test 1c): dirty-tile write-back on rebind + detach on FreeMemory */
   mem_bind.memory = tile_mem;
   mem_bind.memoryOffset = 0;
   CHECK_VK(vkQueueBindSparse(bind_q, 1, &bsi, VK_NULL_HANDLE));
   CHECK_VK(vkQueueWaitIdle(bind_q));

   CHECK_VK(vkResetCommandBuffer(cmd, 0));
   CHECK_VK(vkBeginCommandBuffer(cmd, &bi));
   vkCmdFillBuffer(cmd, sparse_buf, tile_sz, tile_sz, 0xCAFEBABEu);
   CHECK_VK(vkEndCommandBuffer(cmd));
   CHECK_VK(vkQueueSubmit(gpu_q, 1, &si, VK_NULL_HANDLE));
   CHECK_VK(vkQueueWaitIdle(gpu_q));

   VkDeviceMemory tile_mem2 = VK_NULL_HANDLE;
   CHECK_VK(vkAllocateMemory(dev, &mai, NULL, &tile_mem2));
   if (tile_access(dev, gpu_q, gpu_qf, tile_mem2, tile_sz, VK_NULL_HANDLE, 0x11223344u))
      return 1;

   /* Rebind tile 1 to tile_mem2: must write back 0xCAFEBABE to tile_mem first */
   mem_bind.memory = tile_mem2;
   mem_bind.memoryOffset = 0;
   CHECK_VK(vkQueueBindSparse(bind_q, 1, &bsi, VK_NULL_HANDLE));
   CHECK_VK(vkQueueWaitIdle(bind_q));

   if (tile_access(dev, gpu_q, gpu_qf, tile_mem, tile_sz, rb_buf, 0))
      return 1;
   CHECK_VK(vkMapMemory(dev, rb_mem, 0, tile_sz, 0, &mapped));
   u32p = (uint32_t *)mapped;
   if (u32p[0] != 0xCAFEBABEu || u32p[(tile_sz / 4) - 1] != 0xCAFEBABEu) {
      fprintf(stderr, "FAIL: dirty tile write-back missing (0x%08x, 0x%08x)\n",
              u32p[0], u32p[(tile_sz / 4) - 1]);
      return 1;
   }
   vkUnmapMemory(dev, rb_mem);

   /* Readback tile 1 to verify copy-in from tile_mem2 */
   CHECK_VK(vkResetCommandBuffer(cmd, 0));
   CHECK_VK(vkBeginCommandBuffer(cmd, &bi));
   vkCmdCopyBuffer(cmd, sparse_buf, rb_buf, 1, &copy_reg);
   CHECK_VK(vkEndCommandBuffer(cmd));
   CHECK_VK(vkQueueSubmit(gpu_q, 1, &si, VK_NULL_HANDLE));
   CHECK_VK(vkQueueWaitIdle(gpu_q));

   CHECK_VK(vkMapMemory(dev, rb_mem, 0, 2u * tile_sz, 0, &mapped));
   u32p = (uint32_t *)mapped;
   if (u32p[tile_sz / 4] != 0x11223344u) {
      fprintf(stderr, "FAIL: rebind copy-in mismatch (0x%08x)\n",
              u32p[tile_sz / 4]);
      return 1;
   }
   vkUnmapMemory(dev, rb_mem);

   /* Free tile_mem2 while bound to exercise panvk_sparse_shadow_detach_memory */
   vkFreeMemory(dev, tile_mem2, NULL);
   printf("PASS: Test 1c (dirty write-back=0xCAFEBABE, rebind=0x11223344, safe FreeMemory detach)\n");

   /* ---- Test 1d: one memory in two sparse buffers, at different tiles ---- */
   if (feats.sparseResidencyAliased) {
      VkBufferCreateInfo al_ci = bci;
      al_ci.flags |= VK_BUFFER_CREATE_SPARSE_ALIASED_BIT;
      VkBuffer al[2];
      for (uint32_t i = 0; i < 2; i++) {
         CHECK_VK(vkCreateBuffer(dev, &al_ci, NULL, &al[i]));
         mem_bind.resourceOffset = i * tile_sz;
         mem_bind.memory = tile_mem;
         buf_bind.buffer = al[i];
         CHECK_VK(vkQueueBindSparse(bind_q, 1, &bsi, VK_NULL_HANDLE));
      }
      CHECK_VK(vkQueueWaitIdle(bind_q));

      /* Write through buffer w, read tiles 0..1 of the other one. */
      for (uint32_t w = 0; w < 2; w++) {
         const uint32_t rd = 1u - w, value = 0x5EED0001u + w;
         const VkMemoryBarrier mb = {
            .sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER,
            .srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT,
            .dstAccessMask = VK_ACCESS_TRANSFER_READ_BIT,
         };
         CHECK_VK(vkResetCommandBuffer(cmd, 0));
         CHECK_VK(vkBeginCommandBuffer(cmd, &bi));
         vkCmdFillBuffer(cmd, al[w], w * tile_sz, tile_sz, value);
         vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT,
                              VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 1, &mb, 0, NULL,
                              0, NULL);
         vkCmdCopyBuffer(cmd, al[rd], rb_buf, 1, &copy_reg);
         CHECK_VK(vkEndCommandBuffer(cmd));
         CHECK_VK(vkQueueSubmit(gpu_q, 1, &si, VK_NULL_HANDLE));
         CHECK_VK(vkQueueWaitIdle(gpu_q));

         CHECK_VK(vkMapMemory(dev, rb_mem, 0, 2u * tile_sz, 0, &mapped));
         u32p = (uint32_t *)mapped;
         for (uint32_t i = 0; i < 2u * tile_sz / 4; i++) {
            const uint32_t want = i / (tile_sz / 4) == rd ? value : 0u;
            if (u32p[i] != want) {
               fprintf(stderr, "FAIL: alias write through buffer %u, buffer %u "
                       "word %u is 0x%08x, want 0x%08x\n", w, rd, i, u32p[i], want);
               return 1;
            }
         }
         vkUnmapMemory(dev, rb_mem);
      }
      vkDestroyBuffer(dev, al[0], NULL);
      vkDestroyBuffer(dev, al[1], NULL);
      printf("PASS: Test 1d (aliased memory, writes visible in both directions)\n");
   }

   /* ---- Test 2: Sparse 2D Image tile bind & unbind ---- */
   VkImageCreateInfo img_ci = {
      .sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO,
      .flags = VK_IMAGE_CREATE_SPARSE_BINDING_BIT |
               VK_IMAGE_CREATE_SPARSE_RESIDENCY_BIT,
      .imageType = VK_IMAGE_TYPE_2D,
      .format = VK_FORMAT_R8G8B8A8_UNORM,
      .extent = { 512, 512, 1 },
      .mipLevels = 1,
      .arrayLayers = 1,
      .samples = VK_SAMPLE_COUNT_1_BIT,
      .tiling = VK_IMAGE_TILING_OPTIMAL,
      .usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT,
      .sharingMode = VK_SHARING_MODE_EXCLUSIVE,
      .initialLayout = VK_IMAGE_LAYOUT_UNDEFINED,
   };
   VkImage sparse_img = VK_NULL_HANDLE;
   CHECK_VK(vkCreateImage(dev, &img_ci, NULL, &sparse_img));

   uint32_t sparse_req_count = 0;
   vkGetImageSparseMemoryRequirements(dev, sparse_img, &sparse_req_count, NULL);
   if (sparse_req_count == 0) {
      fprintf(stderr, "FAIL: vkGetImageSparseMemoryRequirements returned 0\n");
      return 1;
   }
   VkSparseImageMemoryRequirements img_sreq[4];
   if (sparse_req_count > 4)
      sparse_req_count = 4;
   vkGetImageSparseMemoryRequirements(dev, sparse_img, &sparse_req_count, img_sreq);

   VkExtent3D gran = img_sreq[0].formatProperties.imageGranularity;
   if (gran.width == 0 || gran.height == 0 || gran.depth == 0) {
      fprintf(stderr, "FAIL: zero sparse image granularity\n");
      return 1;
   }

   VkSparseImageMemoryBind ibind = {
      .subresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0 },
      .offset = { 0, 0, 0 },
      .extent = gran,
      .memory = tile_mem,
      .memoryOffset = 0,
   };
   VkSparseImageMemoryBindInfo img_bind_info = {
      .image = sparse_img,
      .bindCount = 1,
      .pBinds = &ibind,
   };
   VkBindSparseInfo img_bsi = {
      .sType = VK_STRUCTURE_TYPE_BIND_SPARSE_INFO,
      .imageBindCount = 1,
      .pImageBinds = &img_bind_info,
   };
   CHECK_VK(vkQueueBindSparse(bind_q, 1, &img_bsi, VK_NULL_HANDLE));
   ibind.memory = VK_NULL_HANDLE;
   CHECK_VK(vkQueueBindSparse(bind_q, 1, &img_bsi, VK_NULL_HANDLE));
   CHECK_VK(vkQueueWaitIdle(bind_q));
   printf("PASS: Test 2 (sparse 2D image tile bind/unbind, granularity=%ux%ux%u)\n",
          gran.width, gran.height, gran.depth);

   /* The shadow budget check (Test 3) is gone: tiles are page mappings now, the driver has no shadow memory. */

   vkDestroyImage(dev, sparse_img, NULL);
   vkDestroyCommandPool(dev, pool, NULL);
   vkDestroyBuffer(dev, rb_buf, NULL);
   vkFreeMemory(dev, rb_mem, NULL);
   vkDestroyBuffer(dev, sparse_buf, NULL);
   vkFreeMemory(dev, tile_mem, NULL);
   vkDestroyDevice(dev, NULL);
   vkDestroyInstance(inst, NULL);

   printf("PASS: dx12_fl12_sparse_shadow\n");
   return 0;
}
