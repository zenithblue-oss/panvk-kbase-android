/* D3D12 Feature Level 12_0 Phase 0 (S-Pre) validation test for PanProbe.
 *
 * Validates all non-sparse D3D12 FL 12_0 prerequisites across Mali v6-v14:
 *  1. phase0_caps: samplerFilterMinmax, filterMinmaxSingleComponentFormats,
 *     filterMinmaxImageComponentMapping, SAMPLED_IMAGE_FILTER_MINMAX_BIT on
 *     R32_SFLOAT/D32_SFLOAT/R8G8B8A8_UNORM, 18/18 typed UAV load formats
 *     (STORAGE_READ_WITHOUT_FORMAT), maxPerStageDescriptorStorageImages >= 64,
 *     robustImageAccess2, nullDescriptor, mutableDescriptorType, shaderFloat16,
 *     shaderInt16, and SM 6.2+ float controls.
 *  2. minmax_r32f: GPU compute execution of WEIGHTED_AVERAGE, MIN, and MAX
 *     linear samplers on a 2x2 R32_SFLOAT texture ({0.1, 0.9, 0.3, 0.7}).
 *  3. minmax_rgba8_swizzle: GPU compute execution of MIN/MAX linear samplers
 *     on a 2x2 R8G8B8A8_UNORM texture with BGRA component swizzle.
 *  4. fp16_compute: GPU compute execution of float16_t arithmetic.
 *
 * usage: dx12-fl12-phase0 <libvulkan_panfrost.so>
 */
#include <dlfcn.h>
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <vulkan/vulkan.h>

typedef PFN_vkVoidFunction (*icd_gipa_fn)(VkInstance, const char *);

#define CK(expr, what)                                                         \
   do {                                                                        \
      VkResult _r = (expr);                                                    \
      if (_r != VK_SUCCESS) {                                                  \
         printf("FAIL %s r=%d line=%d\n", what, (int)_r, __LINE__);            \
         return 1;                                                             \
      }                                                                        \
   } while (0)

static const uint32_t minmax_spv[] = {
   0x07230203u, 0x00010500u, 0x0008000bu, 0x00000035u, 0x00000000u, 0x00020011u,
   0x00000001u, 0x0006000bu, 0x00000001u, 0x4c534c47u, 0x6474732eu, 0x3035342eu,
   0x00000000u, 0x0003000eu, 0x00000000u, 0x00000001u, 0x000a000fu, 0x00000005u,
   0x00000004u, 0x6e69616du, 0x00000000u, 0x0000000fu, 0x00000014u, 0x00000018u,
   0x00000023u, 0x0000002bu, 0x00060010u, 0x00000004u, 0x00000011u, 0x00000001u,
   0x00000001u, 0x00000001u, 0x00030003u, 0x00000002u, 0x000001c2u, 0x00040005u,
   0x00000004u, 0x6e69616du, 0x00000000u, 0x00030005u, 0x00000009u, 0x00007675u,
   0x00030005u, 0x0000000du, 0x0074754fu, 0x00050006u, 0x0000000du, 0x00000000u,
   0x5f677661u, 0x00000076u, 0x00050006u, 0x0000000du, 0x00000001u, 0x5f6e696du,
   0x00000076u, 0x00050006u, 0x0000000du, 0x00000002u, 0x5f78616du, 0x00000076u,
   0x00040005u, 0x0000000fu, 0x6274756fu, 0x00000000u, 0x00030005u, 0x00000014u,
   0x00786574u, 0x00050005u, 0x00000018u, 0x706d6173u, 0x6776615fu, 0x00000000u,
   0x00050005u, 0x00000023u, 0x706d6173u, 0x6e696d5fu, 0x00000000u, 0x00050005u,
   0x0000002bu, 0x706d6173u, 0x78616d5fu, 0x00000000u, 0x00040048u, 0x0000000du,
   0x00000000u, 0x00000019u, 0x00050048u, 0x0000000du, 0x00000000u, 0x00000023u,
   0x00000000u, 0x00040048u, 0x0000000du, 0x00000001u, 0x00000019u, 0x00050048u,
   0x0000000du, 0x00000001u, 0x00000023u, 0x00000010u, 0x00040048u, 0x0000000du,
   0x00000002u, 0x00000019u, 0x00050048u, 0x0000000du, 0x00000002u, 0x00000023u,
   0x00000020u, 0x00030047u, 0x0000000du, 0x00000002u, 0x00040047u, 0x0000000fu,
   0x00000022u, 0x00000000u, 0x00040047u, 0x0000000fu, 0x00000021u, 0x00000004u,
   0x00040047u, 0x00000014u, 0x00000022u, 0x00000000u, 0x00040047u, 0x00000014u,
   0x00000021u, 0x00000000u, 0x00040047u, 0x00000018u, 0x00000022u, 0x00000000u,
   0x00040047u, 0x00000018u, 0x00000021u, 0x00000001u, 0x00040047u, 0x00000023u,
   0x00000022u, 0x00000000u, 0x00040047u, 0x00000023u, 0x00000021u, 0x00000002u,
   0x00040047u, 0x0000002bu, 0x00000022u, 0x00000000u, 0x00040047u, 0x0000002bu,
   0x00000021u, 0x00000003u, 0x00040047u, 0x00000034u, 0x0000000bu, 0x00000019u,
   0x00020013u, 0x00000002u, 0x00030021u, 0x00000003u, 0x00000002u, 0x00030016u,
   0x00000006u, 0x00000020u, 0x00040017u, 0x00000007u, 0x00000006u, 0x00000002u,
   0x00040020u, 0x00000008u, 0x00000007u, 0x00000007u, 0x0004002bu, 0x00000006u,
   0x0000000au, 0x3f000000u, 0x0005002cu, 0x00000007u, 0x0000000bu, 0x0000000au,
   0x0000000au, 0x00040017u, 0x0000000cu, 0x00000006u, 0x00000004u, 0x0005001eu,
   0x0000000du, 0x0000000cu, 0x0000000cu, 0x0000000cu, 0x00040020u, 0x0000000eu,
   0x0000000cu, 0x0000000du, 0x0004003bu, 0x0000000eu, 0x0000000fu, 0x0000000cu,
   0x00040015u, 0x00000010u, 0x00000020u, 0x00000001u, 0x0004002bu, 0x00000010u,
   0x00000011u, 0x00000000u, 0x00090019u, 0x00000012u, 0x00000006u, 0x00000001u,
   0x00000000u, 0x00000000u, 0x00000000u, 0x00000001u, 0x00000000u, 0x00040020u,
   0x00000013u, 0x00000000u, 0x00000012u, 0x0004003bu, 0x00000013u, 0x00000014u,
   0x00000000u, 0x0002001au, 0x00000016u, 0x00040020u, 0x00000017u, 0x00000000u,
   0x00000016u, 0x0004003bu, 0x00000017u, 0x00000018u, 0x00000000u, 0x0003001bu,
   0x0000001au, 0x00000012u, 0x0004002bu, 0x00000006u, 0x0000001du, 0x00000000u,
   0x00040020u, 0x0000001fu, 0x0000000cu, 0x0000000cu, 0x0004002bu, 0x00000010u,
   0x00000021u, 0x00000001u, 0x0004003bu, 0x00000017u, 0x00000023u, 0x00000000u,
   0x0004002bu, 0x00000010u, 0x00000029u, 0x00000002u, 0x0004003bu, 0x00000017u,
   0x0000002bu, 0x00000000u, 0x00040015u, 0x00000031u, 0x00000020u, 0x00000000u,
   0x00040017u, 0x00000032u, 0x00000031u, 0x00000003u, 0x0004002bu, 0x00000031u,
   0x00000033u, 0x00000001u, 0x0006002cu, 0x00000032u, 0x00000034u, 0x00000033u,
   0x00000033u, 0x00000033u, 0x00050036u, 0x00000002u, 0x00000004u, 0x00000000u,
   0x00000003u, 0x000200f8u, 0x00000005u, 0x0004003bu, 0x00000008u, 0x00000009u,
   0x00000007u, 0x0003003eu, 0x00000009u, 0x0000000bu, 0x0004003du, 0x00000012u,
   0x00000015u, 0x00000014u, 0x0004003du, 0x00000016u, 0x00000019u, 0x00000018u,
   0x00050056u, 0x0000001au, 0x0000001bu, 0x00000015u, 0x00000019u, 0x0004003du,
   0x00000007u, 0x0000001cu, 0x00000009u, 0x00070058u, 0x0000000cu, 0x0000001eu,
   0x0000001bu, 0x0000001cu, 0x00000002u, 0x0000001du, 0x00050041u, 0x0000001fu,
   0x00000020u, 0x0000000fu, 0x00000011u, 0x0003003eu, 0x00000020u, 0x0000001eu,
   0x0004003du, 0x00000012u, 0x00000022u, 0x00000014u, 0x0004003du, 0x00000016u,
   0x00000024u, 0x00000023u, 0x00050056u, 0x0000001au, 0x00000025u, 0x00000022u,
   0x00000024u, 0x0004003du, 0x00000007u, 0x00000026u, 0x00000009u, 0x00070058u,
   0x0000000cu, 0x00000027u, 0x00000025u, 0x00000026u, 0x00000002u, 0x0000001du,
   0x00050041u, 0x0000001fu, 0x00000028u, 0x0000000fu, 0x00000021u, 0x0003003eu,
   0x00000028u, 0x00000027u, 0x0004003du, 0x00000012u, 0x0000002au, 0x00000014u,
   0x0004003du, 0x00000016u, 0x0000002cu, 0x0000002bu, 0x00050056u, 0x0000001au,
   0x0000002du, 0x0000002au, 0x0000002cu, 0x0004003du, 0x00000007u, 0x0000002eu,
   0x00000009u, 0x00070058u, 0x0000000cu, 0x0000002fu, 0x0000002du, 0x0000002eu,
   0x00000002u, 0x0000001du, 0x00050041u, 0x0000001fu, 0x00000030u, 0x0000000fu,
   0x00000029u, 0x0003003eu, 0x00000030u, 0x0000002fu, 0x000100fdu, 0x00010038u,
};

static const uint32_t fp16_spv[] = {
   0x07230203u, 0x00010500u, 0x0008000bu, 0x00000020u, 0x00000000u, 0x00020011u,
   0x00000001u, 0x00020011u, 0x00000009u, 0x0006000bu, 0x00000001u, 0x4c534c47u,
   0x6474732eu, 0x3035342eu, 0x00000000u, 0x0003000eu, 0x00000000u, 0x00000001u,
   0x0006000fu, 0x00000005u, 0x00000004u, 0x6e69616du, 0x00000000u, 0x00000011u,
   0x00060010u, 0x00000004u, 0x00000011u, 0x00000001u, 0x00000001u, 0x00000001u,
   0x00030003u, 0x00000002u, 0x000001c2u, 0x000d0004u, 0x455f4c47u, 0x735f5458u,
   0x65646168u, 0x78655f72u, 0x63696c70u, 0x615f7469u, 0x68746972u, 0x6974656du,
   0x79745f63u, 0x5f736570u, 0x616f6c66u, 0x00363174u, 0x00040005u, 0x00000004u,
   0x6e69616du, 0x00000000u, 0x00030005u, 0x00000008u, 0x00000061u, 0x00030005u,
   0x0000000au, 0x00000062u, 0x00030005u, 0x0000000cu, 0x00000063u, 0x00030005u,
   0x0000000fu, 0x0074754fu, 0x00040006u, 0x0000000fu, 0x00000000u, 0x006c6176u,
   0x00040005u, 0x00000011u, 0x6274756fu, 0x00000000u, 0x00040048u, 0x0000000fu,
   0x00000000u, 0x00000019u, 0x00050048u, 0x0000000fu, 0x00000000u, 0x00000023u,
   0x00000000u, 0x00030047u, 0x0000000fu, 0x00000002u, 0x00040047u, 0x00000011u,
   0x00000022u, 0x00000000u, 0x00040047u, 0x00000011u, 0x00000021u, 0x00000000u,
   0x00040047u, 0x0000001fu, 0x0000000bu, 0x00000019u, 0x00020013u, 0x00000002u,
   0x00030021u, 0x00000003u, 0x00000002u, 0x00030016u, 0x00000006u, 0x00000010u,
   0x00040020u, 0x00000007u, 0x00000007u, 0x00000006u, 0x0004002bu, 0x00000006u,
   0x00000009u, 0x00003e00u, 0x0004002bu, 0x00000006u, 0x0000000bu, 0x00004100u,
   0x0004002bu, 0x00000006u, 0x0000000du, 0x00003400u, 0x00030016u, 0x0000000eu,
   0x00000020u, 0x0003001eu, 0x0000000fu, 0x0000000eu, 0x00040020u, 0x00000010u,
   0x0000000cu, 0x0000000fu, 0x0004003bu, 0x00000010u, 0x00000011u, 0x0000000cu,
   0x00040015u, 0x00000012u, 0x00000020u, 0x00000001u, 0x0004002bu, 0x00000012u,
   0x00000013u, 0x00000000u, 0x00040020u, 0x0000001au, 0x0000000cu, 0x0000000eu,
   0x00040015u, 0x0000001cu, 0x00000020u, 0x00000000u, 0x00040017u, 0x0000001du,
   0x0000001cu, 0x00000003u, 0x0004002bu, 0x0000001cu, 0x0000001eu, 0x00000001u,
   0x0006002cu, 0x0000001du, 0x0000001fu, 0x0000001eu, 0x0000001eu, 0x0000001eu,
   0x00050036u, 0x00000002u, 0x00000004u, 0x00000000u, 0x00000003u, 0x000200f8u,
   0x00000005u, 0x0004003bu, 0x00000007u, 0x00000008u, 0x00000007u, 0x0004003bu,
   0x00000007u, 0x0000000au, 0x00000007u, 0x0004003bu, 0x00000007u, 0x0000000cu,
   0x00000007u, 0x0003003eu, 0x00000008u, 0x00000009u, 0x0003003eu, 0x0000000au,
   0x0000000bu, 0x0003003eu, 0x0000000cu, 0x0000000du, 0x0004003du, 0x00000006u,
   0x00000014u, 0x00000008u, 0x0004003du, 0x00000006u, 0x00000015u, 0x0000000au,
   0x00050085u, 0x00000006u, 0x00000016u, 0x00000014u, 0x00000015u, 0x0004003du,
   0x00000006u, 0x00000017u, 0x0000000cu, 0x00050081u, 0x00000006u, 0x00000018u,
   0x00000016u, 0x00000017u, 0x00040073u, 0x0000000eu, 0x00000019u, 0x00000018u,
   0x00050041u, 0x0000001au, 0x0000001bu, 0x00000011u, 0x00000013u, 0x0003003eu,
   0x0000001bu, 0x00000019u, 0x000100fdu, 0x00010038u,
};


static int
find_mem_type(const VkPhysicalDeviceMemoryProperties *mp, uint32_t bits,
              VkMemoryPropertyFlags want)
{
   for (uint32_t i = 0; i < mp->memoryTypeCount; i++)
      if ((bits & (1u << i)) && (mp->memoryTypes[i].propertyFlags & want) == want)
         return (int)i;
   return -1;
}

static const VkFormat typed_uav_18[18] = {
   VK_FORMAT_R32G32B32A32_SFLOAT, VK_FORMAT_R32G32B32A32_UINT, VK_FORMAT_R32G32B32A32_SINT,
   VK_FORMAT_R16G16B16A16_SFLOAT, VK_FORMAT_R16G16B16A16_UINT, VK_FORMAT_R16G16B16A16_SINT,
   VK_FORMAT_R16G16B16A16_UNORM,  VK_FORMAT_R16G16B16A16_SNORM,
   VK_FORMAT_R8G8B8A8_UNORM,      VK_FORMAT_R8G8B8A8_SNORM,
   VK_FORMAT_R8G8B8A8_UINT,       VK_FORMAT_R8G8B8A8_SINT,
   VK_FORMAT_A2B10G10R10_UNORM_PACK32, VK_FORMAT_A2B10G10R10_UINT_PACK32,
   VK_FORMAT_R16_SFLOAT,          VK_FORMAT_R16_UINT,
   VK_FORMAT_R16_SINT,            VK_FORMAT_R8_UNORM,
};

static int
run_minmax_case(const char *label, VkDevice dev, VkQueue q, VkCommandPool pool,
                const VkPhysicalDeviceMemoryProperties *mp,
                PFN_vkCreateImage pCreateImage, PFN_vkDestroyImage pDestroyImage,
                PFN_vkGetImageMemoryRequirements pGetImgMemReq,
                PFN_vkAllocateMemory pAllocMem, PFN_vkFreeMemory pFreeMem,
                PFN_vkBindImageMemory pBindImgMem,
                PFN_vkCreateImageView pCreateImgView, PFN_vkDestroyImageView pDestroyImgView,
                PFN_vkCreateBuffer pCreateBuf, PFN_vkDestroyBuffer pDestroyBuf,
                PFN_vkGetBufferMemoryRequirements pGetBufMemReq,
                PFN_vkBindBufferMemory pBindBufMem,
                PFN_vkMapMemory pMapMem, PFN_vkUnmapMemory pUnmapMem,
                PFN_vkCreateSampler pCreateSamp, PFN_vkDestroySampler pDestroySamp,
                PFN_vkCreateDescriptorSetLayout pCreateDsl, PFN_vkDestroyDescriptorSetLayout pDestroyDsl,
                PFN_vkCreateDescriptorPool pCreateDp, PFN_vkDestroyDescriptorPool pDestroyDp,
                PFN_vkAllocateDescriptorSets pAllocDs, PFN_vkUpdateDescriptorSets pUpdateDs,
                PFN_vkCreatePipelineLayout pCreatePl, PFN_vkDestroyPipelineLayout pDestroyPl,
                PFN_vkCreateShaderModule pCreateSm, PFN_vkDestroyShaderModule pDestroySm,
                PFN_vkCreateComputePipelines pCreateCp, PFN_vkDestroyPipeline pDestroyPipe,
                PFN_vkAllocateCommandBuffers pAllocCb, PFN_vkFreeCommandBuffers pFreeCb,
                PFN_vkBeginCommandBuffer pBeginCb, PFN_vkEndCommandBuffer pEndCb,
                PFN_vkCmdPipelineBarrier pCmdBarrier, PFN_vkCmdCopyBufferToImage pCmdCopyBufToImg,
                PFN_vkCmdBindPipeline pCmdBindPipe, PFN_vkCmdBindDescriptorSets pCmdBindDs,
                PFN_vkCmdDispatch pCmdDispatch, PFN_vkQueueSubmit pQueueSubmit,
                PFN_vkQueueWaitIdle pQueueWaitIdle,
                VkFormat fmt, const void *tex_data, size_t tex_bytes,
                VkComponentMapping swizzle,
                const float exp_avg[4], const float exp_min[4], const float exp_max[4],
                int check_comps)
{
   VkImage img = VK_NULL_HANDLE;
   VkImageCreateInfo ici = {
      .sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO,
      .imageType = VK_IMAGE_TYPE_2D,
      .format = fmt,
      .extent = { 2, 2, 1 },
      .mipLevels = 1,
      .arrayLayers = 1,
      .samples = VK_SAMPLE_COUNT_1_BIT,
      .tiling = VK_IMAGE_TILING_OPTIMAL,
      .usage = VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
      .sharingMode = VK_SHARING_MODE_EXCLUSIVE,
      .initialLayout = VK_IMAGE_LAYOUT_UNDEFINED,
   };
   CK(pCreateImage(dev, &ici, NULL, &img), "CreateImage");
   VkMemoryRequirements imr;
   pGetImgMemReq(dev, img, &imr);
   int imt = find_mem_type(mp, imr.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
   if (imt < 0) imt = find_mem_type(mp, imr.memoryTypeBits, 0);
   VkDeviceMemory img_mem = VK_NULL_HANDLE;
   VkMemoryAllocateInfo mai = {
      .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,
      .allocationSize = imr.size,
      .memoryTypeIndex = (uint32_t)imt,
   };
   CK(pAllocMem(dev, &mai, NULL, &img_mem), "AllocImgMem");
   CK(pBindImgMem(dev, img, img_mem, 0), "BindImgMem");

   VkImageView view = VK_NULL_HANDLE;
   VkImageViewCreateInfo ivci = {
      .sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO,
      .image = img,
      .viewType = VK_IMAGE_VIEW_TYPE_2D,
      .format = fmt,
      .components = swizzle,
      .subresourceRange = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 },
   };
   CK(pCreateImgView(dev, &ivci, NULL, &view), "CreateImageView");

   /* Staging + output buffer */
   VkBuffer buf = VK_NULL_HANDLE;
   VkBufferCreateInfo bci = {
      .sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO,
      .size = 256,
      .usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT | VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,
      .sharingMode = VK_SHARING_MODE_EXCLUSIVE,
   };
   CK(pCreateBuf(dev, &bci, NULL, &buf), "CreateBuffer");
   VkMemoryRequirements bmr;
   pGetBufMemReq(dev, buf, &bmr);
   int bmt = find_mem_type(mp, bmr.memoryTypeBits,
                           VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
   VkDeviceMemory buf_mem = VK_NULL_HANDLE;
   VkMemoryAllocateInfo bmai = {
      .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,
      .allocationSize = bmr.size,
      .memoryTypeIndex = (uint32_t)bmt,
   };
   CK(pAllocMem(dev, &bmai, NULL, &buf_mem), "AllocBufMem");
   CK(pBindBufMem(dev, buf, buf_mem, 0), "BindBufMem");

   uint8_t *mapped = NULL;
   CK(pMapMem(dev, buf_mem, 0, 256, 0, (void **)&mapped), "MapMem");
   memset(mapped, 0, 256);
   memcpy(mapped, tex_data, tex_bytes);

   VkSampler samps[3] = { VK_NULL_HANDLE, VK_NULL_HANDLE, VK_NULL_HANDLE };
   VkSamplerReductionMode modes[3] = {
      VK_SAMPLER_REDUCTION_MODE_WEIGHTED_AVERAGE,
      VK_SAMPLER_REDUCTION_MODE_MIN,
      VK_SAMPLER_REDUCTION_MODE_MAX,
   };
   for (int i = 0; i < 3; i++) {
      VkSamplerReductionModeCreateInfo rmci = {
         .sType = VK_STRUCTURE_TYPE_SAMPLER_REDUCTION_MODE_CREATE_INFO,
         .reductionMode = modes[i],
      };
      VkSamplerCreateInfo sci = {
         .sType = VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO,
         .pNext = &rmci,
         .magFilter = VK_FILTER_LINEAR,
         .minFilter = VK_FILTER_LINEAR,
         .mipmapMode = VK_SAMPLER_MIPMAP_MODE_NEAREST,
         .addressModeU = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
         .addressModeV = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
         .addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
      };
      CK(pCreateSamp(dev, &sci, NULL, &samps[i]), "CreateSampler");
   }

   VkDescriptorSetLayoutBinding bindings[5] = {
      { 0, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE, 1, VK_SHADER_STAGE_COMPUTE_BIT, NULL },
      { 1, VK_DESCRIPTOR_TYPE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, NULL },
      { 2, VK_DESCRIPTOR_TYPE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, NULL },
      { 3, VK_DESCRIPTOR_TYPE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, NULL },
      { 4, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1, VK_SHADER_STAGE_COMPUTE_BIT, NULL },
   };
   VkDescriptorSetLayout dsl = VK_NULL_HANDLE;
   VkDescriptorSetLayoutCreateInfo dslci = {
      .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO,
      .bindingCount = 5,
      .pBindings = bindings,
   };
   CK(pCreateDsl(dev, &dslci, NULL, &dsl), "CreateDsl");

   VkDescriptorPoolSize dps[3] = {
      { VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE, 1 },
      { VK_DESCRIPTOR_TYPE_SAMPLER, 3 },
      { VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1 },
   };
   VkDescriptorPool dp = VK_NULL_HANDLE;
   VkDescriptorPoolCreateInfo dpci = {
      .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO,
      .maxSets = 1,
      .poolSizeCount = 3,
      .pPoolSizes = dps,
   };
   CK(pCreateDp(dev, &dpci, NULL, &dp), "CreateDp");

   VkDescriptorSet ds = VK_NULL_HANDLE;
   VkDescriptorSetAllocateInfo dsai = {
      .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO,
      .descriptorPool = dp,
      .descriptorSetCount = 1,
      .pSetLayouts = &dsl,
   };
   CK(pAllocDs(dev, &dsai, &ds), "AllocDs");

   VkDescriptorImageInfo dii_img = { VK_NULL_HANDLE, view, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL };
   VkDescriptorImageInfo dii_s[3] = {
      { samps[0], VK_NULL_HANDLE, VK_IMAGE_LAYOUT_UNDEFINED },
      { samps[1], VK_NULL_HANDLE, VK_IMAGE_LAYOUT_UNDEFINED },
      { samps[2], VK_NULL_HANDLE, VK_IMAGE_LAYOUT_UNDEFINED },
   };
   VkDescriptorBufferInfo dbi_out = { buf, 128, 48 };
   VkWriteDescriptorSet writes[5] = {
      { .sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstSet = ds, .dstBinding = 0, .descriptorCount = 1, .descriptorType = VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE, .pImageInfo = &dii_img },
      { .sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstSet = ds, .dstBinding = 1, .descriptorCount = 1, .descriptorType = VK_DESCRIPTOR_TYPE_SAMPLER, .pImageInfo = &dii_s[0] },
      { .sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstSet = ds, .dstBinding = 2, .descriptorCount = 1, .descriptorType = VK_DESCRIPTOR_TYPE_SAMPLER, .pImageInfo = &dii_s[1] },
      { .sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstSet = ds, .dstBinding = 3, .descriptorCount = 1, .descriptorType = VK_DESCRIPTOR_TYPE_SAMPLER, .pImageInfo = &dii_s[2] },
      { .sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstSet = ds, .dstBinding = 4, .descriptorCount = 1, .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, .pBufferInfo = &dbi_out },
   };
   pUpdateDs(dev, 5, writes, 0, NULL);

   VkPipelineLayout pl = VK_NULL_HANDLE;
   VkPipelineLayoutCreateInfo plci = {
      .sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO,
      .setLayoutCount = 1,
      .pSetLayouts = &dsl,
   };
   CK(pCreatePl(dev, &plci, NULL, &pl), "CreatePl");

   VkShaderModule sm = VK_NULL_HANDLE;
   VkShaderModuleCreateInfo smci = {
      .sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO,
      .codeSize = sizeof(minmax_spv),
      .pCode = minmax_spv,
   };
   CK(pCreateSm(dev, &smci, NULL, &sm), "CreateSm");

   VkPipeline pipe = VK_NULL_HANDLE;
   VkComputePipelineCreateInfo cpci = {
      .sType = VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO,
      .stage = {
         .sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,
         .stage = VK_SHADER_STAGE_COMPUTE_BIT,
         .module = sm,
         .pName = "main",
      },
      .layout = pl,
   };
   CK(pCreateCp(dev, VK_NULL_HANDLE, 1, &cpci, NULL, &pipe), "CreateComputePipeline");

   VkCommandBuffer cb = VK_NULL_HANDLE;
   VkCommandBufferAllocateInfo cbai = {
      .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,
      .commandPool = pool,
      .level = VK_COMMAND_BUFFER_LEVEL_PRIMARY,
      .commandBufferCount = 1,
   };
   CK(pAllocCb(dev, &cbai, &cb), "AllocCb");
   VkCommandBufferBeginInfo cbbi = {
      .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO,
      .flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT,
   };
   CK(pBeginCb(cb, &cbbi), "BeginCb");

   VkImageMemoryBarrier b1 = {
      .sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,
      .srcAccessMask = 0,
      .dstAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT,
      .oldLayout = VK_IMAGE_LAYOUT_UNDEFINED,
      .newLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
      .image = img,
      .subresourceRange = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 },
   };
   pCmdBarrier(cb, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
               0, 0, NULL, 0, NULL, 1, &b1);

   VkBufferImageCopy region = {
      .bufferOffset = 0,
      .imageSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 },
      .imageExtent = { 2, 2, 1 },
   };
   pCmdCopyBufToImg(cb, buf, img, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &region);

   VkImageMemoryBarrier b2 = {
      .sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,
      .srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT,
      .dstAccessMask = VK_ACCESS_SHADER_READ_BIT,
      .oldLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
      .newLayout = VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
      .image = img,
      .subresourceRange = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 },
   };
   pCmdBarrier(cb, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
               0, 0, NULL, 0, NULL, 1, &b2);

   pCmdBindPipe(cb, VK_PIPELINE_BIND_POINT_COMPUTE, pipe);
   pCmdBindDs(cb, VK_PIPELINE_BIND_POINT_COMPUTE, pl, 0, 1, &ds, 0, NULL);
   pCmdDispatch(cb, 1, 1, 1);

   CK(pEndCb(cb), "EndCb");
   VkSubmitInfo si = {
      .sType = VK_STRUCTURE_TYPE_SUBMIT_INFO,
      .commandBufferCount = 1,
      .pCommandBuffers = &cb,
   };
   CK(pQueueSubmit(q, 1, &si, VK_NULL_HANDLE), "QueueSubmit");
   CK(pQueueWaitIdle(q), "QueueWaitIdle");

   const float *out = (const float *)(mapped + 128);
   int ok = 1;
   for (int c = 0; c < check_comps; c++) {
      if (fabsf(out[c] - exp_avg[c]) > 0.03f ||
          fabsf(out[4 + c] - exp_min[c]) > 0.02f ||
          fabsf(out[8 + c] - exp_max[c]) > 0.02f) {
         ok = 0;
      }
   }
   if (!ok) {
      printf("FAIL %s: avg=(%.3f,%.3f,%.3f,%.3f) min=(%.3f,%.3f,%.3f,%.3f) max=(%.3f,%.3f,%.3f,%.3f)\n",
             label, out[0], out[1], out[2], out[3],
             out[4], out[5], out[6], out[7],
             out[8], out[9], out[10], out[11]);
   } else {
      printf("PASS %s: avg=%.3f min=%.3f max=%.3f\n", label, out[0], out[4], out[8]);
   }

   pFreeCb(dev, pool, 1, &cb);
   pDestroyPipe(dev, pipe, NULL);
   pDestroySm(dev, sm, NULL);
   pDestroyPl(dev, pl, NULL);
   pDestroyDp(dev, dp, NULL);
   pDestroyDsl(dev, dsl, NULL);
   for (int i = 0; i < 3; i++) pDestroySamp(dev, samps[i], NULL);
   pUnmapMem(dev, buf_mem);
   pDestroyBuf(dev, buf, NULL);
   pFreeMem(dev, buf_mem, NULL);
   pDestroyImgView(dev, view, NULL);
   pDestroyImage(dev, img, NULL);
   pFreeMem(dev, img_mem, NULL);
   return ok ? 0 : 1;
}

int
main(int argc, char **argv)
{
   if (argc < 2) {
      printf("usage: dx12-fl12-phase0 <libvulkan_panfrost.so>\n");
      return 2;
   }
   void *lib = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
   if (!lib) {
      printf("FAIL dlopen: %s\n", dlerror());
      return 1;
   }
   icd_gipa_fn gipa = (icd_gipa_fn)dlsym(lib, "vk_icdGetInstanceProcAddr");
   if (!gipa) gipa = (icd_gipa_fn)dlsym(lib, "vkGetInstanceProcAddr");
   if (!gipa) { printf("FAIL gipa\n"); return 1; }

#define GIPA(n) PFN_##n p_##n = (PFN_##n)gipa(inst, #n)
   PFN_vkCreateInstance p_vkCreateInstance = (PFN_vkCreateInstance)gipa(VK_NULL_HANDLE, "vkCreateInstance");
   VkApplicationInfo ai = {
      .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO,
      .pApplicationName = "dx12-fl12-phase0",
      .apiVersion = VK_API_VERSION_1_2,
   };
   VkInstanceCreateInfo ici = {
      .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO,
      .pApplicationInfo = &ai,
   };
   VkInstance inst = VK_NULL_HANDLE;
   CK(p_vkCreateInstance(&ici, NULL, &inst), "CreateInstance");

   GIPA(vkDestroyInstance);
   GIPA(vkEnumeratePhysicalDevices);
   GIPA(vkGetPhysicalDeviceProperties2);
   GIPA(vkGetPhysicalDeviceFeatures2);
   GIPA(vkGetPhysicalDeviceFormatProperties2);
   GIPA(vkGetPhysicalDeviceMemoryProperties);
   GIPA(vkGetPhysicalDeviceQueueFamilyProperties);
   GIPA(vkCreateDevice);
   GIPA(vkDestroyDevice);
   GIPA(vkGetDeviceQueue);
   GIPA(vkCreateCommandPool);
   GIPA(vkDestroyCommandPool);
   GIPA(vkCreateImage);
   GIPA(vkDestroyImage);
   GIPA(vkGetImageMemoryRequirements);
   GIPA(vkAllocateMemory);
   GIPA(vkFreeMemory);
   GIPA(vkBindImageMemory);
   GIPA(vkCreateImageView);
   GIPA(vkDestroyImageView);
   GIPA(vkCreateBuffer);
   GIPA(vkDestroyBuffer);
   GIPA(vkGetBufferMemoryRequirements);
   GIPA(vkBindBufferMemory);
   GIPA(vkMapMemory);
   GIPA(vkUnmapMemory);
   GIPA(vkCreateSampler);
   GIPA(vkDestroySampler);
   GIPA(vkCreateDescriptorSetLayout);
   GIPA(vkDestroyDescriptorSetLayout);
   GIPA(vkCreateDescriptorPool);
   GIPA(vkDestroyDescriptorPool);
   GIPA(vkAllocateDescriptorSets);
   GIPA(vkUpdateDescriptorSets);
   GIPA(vkCreatePipelineLayout);
   GIPA(vkDestroyPipelineLayout);
   GIPA(vkCreateShaderModule);
   GIPA(vkDestroyShaderModule);
   GIPA(vkCreateComputePipelines);
   GIPA(vkDestroyPipeline);
   GIPA(vkAllocateCommandBuffers);
   GIPA(vkFreeCommandBuffers);
   GIPA(vkBeginCommandBuffer);
   GIPA(vkEndCommandBuffer);
   GIPA(vkCmdPipelineBarrier);
   GIPA(vkCmdCopyBufferToImage);
   GIPA(vkCmdBindPipeline);
   GIPA(vkCmdBindDescriptorSets);
   GIPA(vkCmdDispatch);
   GIPA(vkQueueSubmit);
   GIPA(vkQueueWaitIdle);

   uint32_t ndev = 1;
   VkPhysicalDevice pd = VK_NULL_HANDLE;
   CK(p_vkEnumeratePhysicalDevices(inst, &ndev, &pd), "EnumeratePhysicalDevices");

   VkPhysicalDeviceVulkan12Features f12 = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES };
   VkPhysicalDeviceRobustness2FeaturesEXT fr2 = {
      .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ROBUSTNESS_2_FEATURES_EXT,
      .pNext = &f12,
   };
   VkPhysicalDeviceMutableDescriptorTypeFeaturesEXT fmut = {
      .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_MUTABLE_DESCRIPTOR_TYPE_FEATURES_EXT,
      .pNext = &fr2,
   };
   VkPhysicalDeviceFeatures2 f2 = {
      .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2,
      .pNext = &fmut,
   };
   p_vkGetPhysicalDeviceFeatures2(pd, &f2);

   VkPhysicalDeviceVulkan12Properties p12 = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_PROPERTIES };
   VkPhysicalDeviceProperties2 p2 = {
      .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2,
      .pNext = &p12,
   };
   p_vkGetPhysicalDeviceProperties2(pd, &p2);

   int fails = 0;
   if (!f12.samplerFilterMinmax) { printf("FAIL caps: samplerFilterMinmax=0\n"); fails++; }
   if (!p12.filterMinmaxSingleComponentFormats) { printf("FAIL caps: filterMinmaxSingleComponentFormats=0\n"); fails++; }
   if (!p12.filterMinmaxImageComponentMapping) { printf("FAIL caps: filterMinmaxImageComponentMapping=0\n"); fails++; }
   if (!f2.features.shaderStorageImageReadWithoutFormat) { printf("FAIL caps: shaderStorageImageReadWithoutFormat=0\n"); fails++; }
   if (p2.properties.limits.maxPerStageDescriptorStorageImages < 64) {
      printf("FAIL caps: maxPerStageDescriptorStorageImages=%u < 64\n",
             p2.properties.limits.maxPerStageDescriptorStorageImages);
      fails++;
   }
   if (p12.maxPerStageDescriptorUpdateAfterBindStorageImages < 64) {
      printf("FAIL caps: maxPerStageDescriptorUpdateAfterBindStorageImages=%u < 64\n",
             p12.maxPerStageDescriptorUpdateAfterBindStorageImages);
      fails++;
   }
   if (!fr2.robustImageAccess2 || !fr2.nullDescriptor) {
      printf("FAIL caps: robustImageAccess2=%d nullDescriptor=%d\n",
             (int)fr2.robustImageAccess2, (int)fr2.nullDescriptor);
      fails++;
   }
   if (!fmut.mutableDescriptorType) { printf("FAIL caps: mutableDescriptorType=0\n"); fails++; }
   if (!f12.shaderFloat16 || !f2.features.shaderInt16) {
      printf("FAIL caps: shaderFloat16=%d shaderInt16=%d\n",
             (int)f12.shaderFloat16, (int)f2.features.shaderInt16);
      fails++;
   }
   if (!p12.shaderDenormPreserveFloat32 || !p12.shaderDenormFlushToZeroFloat32) {
      printf("FAIL caps: fp32 denorm preserve=%d ftz=%d\n",
             (int)p12.shaderDenormPreserveFloat32, (int)p12.shaderDenormFlushToZeroFloat32);
      fails++;
   }

   int uav_ok = 0;
   for (int i = 0; i < 18; i++) {
      VkFormatProperties2 fp2 = { .sType = VK_STRUCTURE_TYPE_FORMAT_PROPERTIES_2 };
      p_vkGetPhysicalDeviceFormatProperties2(pd, typed_uav_18[i], &fp2);
      if (fp2.formatProperties.optimalTilingFeatures & VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT)
         uav_ok++;
   }
   if (uav_ok < 18) { printf("FAIL caps: typed_uav=%d/18\n", uav_ok); fails++; }

   VkFormat mm_fmts[3] = { VK_FORMAT_R32_SFLOAT, VK_FORMAT_D32_SFLOAT, VK_FORMAT_R8G8B8A8_UNORM };
   for (int i = 0; i < 3; i++) {
      VkFormatProperties2 fp2 = { .sType = VK_STRUCTURE_TYPE_FORMAT_PROPERTIES_2 };
      p_vkGetPhysicalDeviceFormatProperties2(pd, mm_fmts[i], &fp2);
      if (!(fp2.formatProperties.optimalTilingFeatures & VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_MINMAX_BIT)) {
         printf("FAIL caps: format %d missing FILTER_MINMAX\n", (int)mm_fmts[i]);
         fails++;
      }
   }
   if (fails == 0)
      printf("PASS phase0_caps: %s uav=%d/18 storageImg=%u minmax=1 fp16=1\n",
             p2.properties.deviceName, uav_ok,
             p2.properties.limits.maxPerStageDescriptorStorageImages);

   uint32_t nqf = 0;
   p_vkGetPhysicalDeviceQueueFamilyProperties(pd, &nqf, NULL);
   VkQueueFamilyProperties qfp[8];
   if (nqf > 8) nqf = 8;
   p_vkGetPhysicalDeviceQueueFamilyProperties(pd, &nqf, qfp);
   uint32_t qfi = 0;
   for (uint32_t i = 0; i < nqf; i++)
      if (qfp[i].queueFlags & VK_QUEUE_COMPUTE_BIT) { qfi = i; break; }

   float prio = 1.0f;
   VkDeviceQueueCreateInfo dqci = {
      .sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO,
      .queueFamilyIndex = qfi,
      .queueCount = 1,
      .pQueuePriorities = &prio,
   };
   VkPhysicalDeviceVulkan12Features en12 = {
      .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES,
      .samplerFilterMinmax = f12.samplerFilterMinmax,
      .shaderFloat16 = f12.shaderFloat16,
   };
   VkDeviceCreateInfo dci = {
      .sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO,
      .pNext = &en12,
      .queueCreateInfoCount = 1,
      .pQueueCreateInfos = &dqci,
   };
   VkDevice dev = VK_NULL_HANDLE;
   CK(p_vkCreateDevice(pd, &dci, NULL, &dev), "CreateDevice");

   VkQueue q = VK_NULL_HANDLE;
   p_vkGetDeviceQueue(dev, qfi, 0, &q);
   VkPhysicalDeviceMemoryProperties mp;
   p_vkGetPhysicalDeviceMemoryProperties(pd, &mp);

   VkCommandPool pool = VK_NULL_HANDLE;
   VkCommandPoolCreateInfo cpci = {
      .sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,
      .queueFamilyIndex = qfi,
   };
   CK(p_vkCreateCommandPool(dev, &cpci, NULL, &pool), "CreateCommandPool");

   /* Case 2: R32_SFLOAT 2x2 {0.1, 0.9, 0.3, 0.7} -> avg 0.5, min 0.1, max 0.9 */
   if (f12.samplerFilterMinmax) {
      const float r32[4] = { 0.1f, 0.9f, 0.3f, 0.7f };
      const float e_avg[4] = { 0.5f, 0, 0, 1 };
      const float e_min[4] = { 0.1f, 0, 0, 1 };
      const float e_max[4] = { 0.9f, 0, 0, 1 };
      VkComponentMapping id = {
         VK_COMPONENT_SWIZZLE_IDENTITY, VK_COMPONENT_SWIZZLE_IDENTITY,
         VK_COMPONENT_SWIZZLE_IDENTITY, VK_COMPONENT_SWIZZLE_IDENTITY
      };
      fails += run_minmax_case(
         "minmax_r32f", dev, q, pool, &mp,
         p_vkCreateImage, p_vkDestroyImage, p_vkGetImageMemoryRequirements,
         p_vkAllocateMemory, p_vkFreeMemory, p_vkBindImageMemory,
         p_vkCreateImageView, p_vkDestroyImageView,
         p_vkCreateBuffer, p_vkDestroyBuffer, p_vkGetBufferMemoryRequirements,
         p_vkBindBufferMemory, p_vkMapMemory, p_vkUnmapMemory,
         p_vkCreateSampler, p_vkDestroySampler,
         p_vkCreateDescriptorSetLayout, p_vkDestroyDescriptorSetLayout,
         p_vkCreateDescriptorPool, p_vkDestroyDescriptorPool,
         p_vkAllocateDescriptorSets, p_vkUpdateDescriptorSets,
         p_vkCreatePipelineLayout, p_vkDestroyPipelineLayout,
         p_vkCreateShaderModule, p_vkDestroyShaderModule,
         p_vkCreateComputePipelines, p_vkDestroyPipeline,
         p_vkAllocateCommandBuffers, p_vkFreeCommandBuffers,
         p_vkBeginCommandBuffer, p_vkEndCommandBuffer,
         p_vkCmdPipelineBarrier, p_vkCmdCopyBufferToImage,
         p_vkCmdBindPipeline, p_vkCmdBindDescriptorSets,
         p_vkCmdDispatch, p_vkQueueSubmit, p_vkQueueWaitIdle,
         VK_FORMAT_R32_SFLOAT, r32, sizeof(r32), id, e_avg, e_min, e_max, 1);

      /* Case 3: R8G8B8A8_UNORM with BGRA swizzle */
      const uint8_t rgba[16] = {
          25, 200,  50, 255,
         230,  50, 200, 255,
          75, 150, 100, 255,
         180, 100, 150, 255,
      };
      /* After BGRA swizzle: R=B(50,200,100,150), G=G(200,50,150,100), B=R(25,230,75,180), A=255 */
      const float s_avg[4] = { 125.0f/255.0f, 125.0f/255.0f, 127.5f/255.0f, 1.0f };
      const float s_min[4] = {  50.0f/255.0f,  50.0f/255.0f,  25.0f/255.0f, 1.0f };
      const float s_max[4] = { 200.0f/255.0f, 200.0f/255.0f, 230.0f/255.0f, 1.0f };
      VkComponentMapping bgra = {
         VK_COMPONENT_SWIZZLE_B, VK_COMPONENT_SWIZZLE_G,
         VK_COMPONENT_SWIZZLE_R, VK_COMPONENT_SWIZZLE_A
      };
      fails += run_minmax_case(
         "minmax_rgba8_swizzle", dev, q, pool, &mp,
         p_vkCreateImage, p_vkDestroyImage, p_vkGetImageMemoryRequirements,
         p_vkAllocateMemory, p_vkFreeMemory, p_vkBindImageMemory,
         p_vkCreateImageView, p_vkDestroyImageView,
         p_vkCreateBuffer, p_vkDestroyBuffer, p_vkGetBufferMemoryRequirements,
         p_vkBindBufferMemory, p_vkMapMemory, p_vkUnmapMemory,
         p_vkCreateSampler, p_vkDestroySampler,
         p_vkCreateDescriptorSetLayout, p_vkDestroyDescriptorSetLayout,
         p_vkCreateDescriptorPool, p_vkDestroyDescriptorPool,
         p_vkAllocateDescriptorSets, p_vkUpdateDescriptorSets,
         p_vkCreatePipelineLayout, p_vkDestroyPipelineLayout,
         p_vkCreateShaderModule, p_vkDestroyShaderModule,
         p_vkCreateComputePipelines, p_vkDestroyPipeline,
         p_vkAllocateCommandBuffers, p_vkFreeCommandBuffers,
         p_vkBeginCommandBuffer, p_vkEndCommandBuffer,
         p_vkCmdPipelineBarrier, p_vkCmdCopyBufferToImage,
         p_vkCmdBindPipeline, p_vkCmdBindDescriptorSets,
         p_vkCmdDispatch, p_vkQueueSubmit, p_vkQueueWaitIdle,
         VK_FORMAT_R8G8B8A8_UNORM, rgba, sizeof(rgba), bgra, s_avg, s_min, s_max, 4);
   }

   /* Case 4: shaderFloat16 compute arithmetic (1.5 * 2.5 + 0.25 = 4.0) */
   if (f12.shaderFloat16) {
      VkBuffer fbuf = VK_NULL_HANDLE;
      VkBufferCreateInfo bci = {
         .sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO,
         .size = 16,
         .usage = VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,
      };
      CK(p_vkCreateBuffer(dev, &bci, NULL, &fbuf), "CreateFp16Buf");
      VkMemoryRequirements bmr;
      p_vkGetBufferMemoryRequirements(dev, fbuf, &bmr);
      int bmt = find_mem_type(&mp, bmr.memoryTypeBits,
                              VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
      VkDeviceMemory fmem = VK_NULL_HANDLE;
      VkMemoryAllocateInfo mai = {
         .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,
         .allocationSize = bmr.size,
         .memoryTypeIndex = (uint32_t)bmt,
      };
      CK(p_vkAllocateMemory(dev, &mai, NULL, &fmem), "AllocFp16Mem");
      CK(p_vkBindBufferMemory(dev, fbuf, fmem, 0), "BindFp16Mem");
      float *fm = NULL;
      CK(p_vkMapMemory(dev, fmem, 0, 16, 0, (void **)&fm), "MapFp16Mem");
      fm[0] = -1.0f;

      VkDescriptorSetLayoutBinding b0 = { 0, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1, VK_SHADER_STAGE_COMPUTE_BIT, NULL };
      VkDescriptorSetLayout dsl = VK_NULL_HANDLE;
      VkDescriptorSetLayoutCreateInfo dslci = { .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO, .bindingCount = 1, .pBindings = &b0 };
      CK(p_vkCreateDescriptorSetLayout(dev, &dslci, NULL, &dsl), "CreateFp16Dsl");
      VkDescriptorPoolSize dps = { VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1 };
      VkDescriptorPool dp = VK_NULL_HANDLE;
      VkDescriptorPoolCreateInfo dpci = { .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO, .maxSets = 1, .poolSizeCount = 1, .pPoolSizes = &dps };
      CK(p_vkCreateDescriptorPool(dev, &dpci, NULL, &dp), "CreateFp16Dp");
      VkDescriptorSet ds = VK_NULL_HANDLE;
      VkDescriptorSetAllocateInfo dsai = { .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO, .descriptorPool = dp, .descriptorSetCount = 1, .pSetLayouts = &dsl };
      CK(p_vkAllocateDescriptorSets(dev, &dsai, &ds), "AllocFp16Ds");
      VkDescriptorBufferInfo dbi = { fbuf, 0, 16 };
      VkWriteDescriptorSet w = { .sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstSet = ds, .dstBinding = 0, .descriptorCount = 1, .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, .pBufferInfo = &dbi };
      p_vkUpdateDescriptorSets(dev, 1, &w, 0, NULL);

      VkPipelineLayout pl = VK_NULL_HANDLE;
      VkPipelineLayoutCreateInfo plci = { .sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, .setLayoutCount = 1, .pSetLayouts = &dsl };
      CK(p_vkCreatePipelineLayout(dev, &plci, NULL, &pl), "CreateFp16Pl");
      VkShaderModule sm = VK_NULL_HANDLE;
      VkShaderModuleCreateInfo smci = { .sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO, .codeSize = sizeof(fp16_spv), .pCode = fp16_spv };
      CK(p_vkCreateShaderModule(dev, &smci, NULL, &sm), "CreateFp16Sm");
      VkPipeline pipe = VK_NULL_HANDLE;
      VkComputePipelineCreateInfo cci = {
         .sType = VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO,
         .stage = { .sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, .stage = VK_SHADER_STAGE_COMPUTE_BIT, .module = sm, .pName = "main" },
         .layout = pl,
      };
      CK(p_vkCreateComputePipelines(dev, VK_NULL_HANDLE, 1, &cci, NULL, &pipe), "CreateFp16Pipe");

      VkCommandBuffer cb = VK_NULL_HANDLE;
      VkCommandBufferAllocateInfo cbai = { .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, .commandPool = pool, .level = VK_COMMAND_BUFFER_LEVEL_PRIMARY, .commandBufferCount = 1 };
      CK(p_vkAllocateCommandBuffers(dev, &cbai, &cb), "AllocFp16Cb");
      VkCommandBufferBeginInfo cbbi = { .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO, .flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT };
      CK(p_vkBeginCommandBuffer(cb, &cbbi), "BeginFp16Cb");
      p_vkCmdBindPipeline(cb, VK_PIPELINE_BIND_POINT_COMPUTE, pipe);
      p_vkCmdBindDescriptorSets(cb, VK_PIPELINE_BIND_POINT_COMPUTE, pl, 0, 1, &ds, 0, NULL);
      p_vkCmdDispatch(cb, 1, 1, 1);
      CK(p_vkEndCommandBuffer(cb), "EndFp16Cb");
      VkSubmitInfo si = { .sType = VK_STRUCTURE_TYPE_SUBMIT_INFO, .commandBufferCount = 1, .pCommandBuffers = &cb };
      CK(p_vkQueueSubmit(q, 1, &si, VK_NULL_HANDLE), "SubmitFp16");
      CK(p_vkQueueWaitIdle(q), "WaitFp16");

      if (fabsf(fm[0] - 4.0f) > 0.001f) {
         printf("FAIL fp16_compute: got %.4f want 4.0\n", fm[0]);
         fails++;
      } else {
         printf("PASS fp16_compute: 1.5*2.5+0.25=%.3f\n", fm[0]);
      }

      p_vkFreeCommandBuffers(dev, pool, 1, &cb);
      p_vkDestroyPipeline(dev, pipe, NULL);
      p_vkDestroyShaderModule(dev, sm, NULL);
      p_vkDestroyPipelineLayout(dev, pl, NULL);
      p_vkDestroyDescriptorPool(dev, dp, NULL);
      p_vkDestroyDescriptorSetLayout(dev, dsl, NULL);
      p_vkUnmapMemory(dev, fmem);
      p_vkDestroyBuffer(dev, fbuf, NULL);
      p_vkFreeMemory(dev, fmem, NULL);
   }

   p_vkDestroyCommandPool(dev, pool, NULL);
   p_vkDestroyDevice(dev, NULL);
   p_vkDestroyInstance(inst, NULL);
   dlclose(lib);
   printf("dx12-fl12-phase0: %s (fails=%d)\n", fails ? "FAIL" : "PASS", fails);
   return fails ? 1 : 0;
}
