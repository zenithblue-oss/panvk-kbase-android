/* Upstream Mesa 3d8cf514e port regression test for PanProbe.
 *
 * Exercises the four core PanVK / kbase subsystems adapted during the
 * upstream Mesa rebase (5a07217f -> 3d8cf514e):
 *  1. push_desc_reset: VK_KHR_push_descriptor across back-to-back dispatches
 *     (push_set.consumed) plus vkResetCommandPool(0 and RELEASE_RESOURCES_BIT)
 *     after removal of pool->push_sets.
 *  2. sync_lifecycle: binary semaphore producer->consumer submit chaining
 *     and repeated fence wait/reset/destroy (pan_kmod_sync_*).
 *  3. priv_bo_and_va: repeated VkEvent, VkQueryPool, and VkBuffer create/
 *     destroy cycles (labeled panvk_priv_bo_create + panvk_as_alloc/free).
 *  4. robust_ssbo_store: compute SSBO copy with robustBufferAccess enabled
 *     (valhall_lower_robust_store_ssbo + panvk_lower_non_uniform).
 *
 * usage: upstream-port-regression <libvulkan_panfrost.so>
 */
#include <dlfcn.h>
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

/* Compute shader: layout(local_size_x=1) in;
 * layout(set=0, binding=0) readonly buffer In  { uint v; } inb;
 * layout(set=0, binding=1) writeonly buffer Out { uint v; } outb;
 * void main() { outb.v = inb.v; }
 */
static const uint32_t copy_spv[] = {
   0x07230203u, 0x00010000u, 0x0008000bu, 0x00000016u, 0x00000000u, 0x00020011u,
   0x00000001u, 0x0006000bu, 0x00000001u, 0x4c534c47u, 0x6474732eu, 0x3035342eu,
   0x00000000u, 0x0003000eu, 0x00000000u, 0x00000001u, 0x0005000fu, 0x00000005u,
   0x00000004u, 0x6e69616du, 0x00000000u, 0x00060010u, 0x00000004u, 0x00000011u,
   0x00000001u, 0x00000001u, 0x00000001u, 0x00030003u, 0x00000002u, 0x000001c2u,
   0x00040005u, 0x00000004u, 0x6e69616du, 0x00000000u, 0x00030005u, 0x00000007u,
   0x0074754fu, 0x00040006u, 0x00000007u, 0x00000000u, 0x00000076u, 0x00040005u,
   0x00000009u, 0x7074756fu, 0x00000000u, 0x00030005u, 0x0000000cu, 0x00706e49u,
   0x00040006u, 0x0000000cu, 0x00000000u, 0x00000076u, 0x00030005u, 0x0000000eu,
   0x00706e69u, 0x00030047u, 0x00000007u, 0x00000002u, 0x00050048u, 0x00000007u,
   0x00000000u, 0x00000023u, 0x00000000u, 0x00040047u, 0x00000009u, 0x00000022u,
   0x00000000u, 0x00040047u, 0x00000009u, 0x00000021u, 0x00000001u, 0x00030047u,
   0x0000000cu, 0x00000002u, 0x00050048u, 0x0000000cu, 0x00000000u, 0x00000023u,
   0x00000000u, 0x00040047u, 0x0000000eu, 0x00000022u, 0x00000000u, 0x00040047u,
   0x0000000eu, 0x00000021u, 0x00000000u, 0x00020013u, 0x00000002u, 0x00030021u,
   0x00000003u, 0x00000002u, 0x00040015u, 0x00000006u, 0x00000020u, 0x00000000u,
   0x0003001eu, 0x00000007u, 0x00000006u, 0x00040020u, 0x00000008u, 0x0000000cu,
   0x00000007u, 0x0004003bu, 0x00000008u, 0x00000009u, 0x0000000cu, 0x00040015u,
   0x0000000au, 0x00000020u, 0x00000001u, 0x0004002bu, 0x0000000au, 0x0000000bu,
   0x00000000u, 0x0003001eu, 0x0000000cu, 0x00000006u, 0x00040020u, 0x0000000du,
   0x0000000cu, 0x0000000cu, 0x0004003bu, 0x0000000du, 0x0000000eu, 0x0000000cu,
   0x00040020u, 0x0000000fu, 0x0000000cu, 0x00000006u, 0x00050036u, 0x00000002u,
   0x00000004u, 0x00000000u, 0x00000003u, 0x000200f8u, 0x00000005u, 0x00050041u,
   0x0000000fu, 0x00000010u, 0x0000000eu, 0x0000000bu, 0x0004003du, 0x00000006u,
   0x00000011u, 0x00000010u, 0x00050041u, 0x0000000fu, 0x00000012u, 0x00000009u,
   0x0000000bu, 0x0003003eu, 0x00000012u, 0x00000011u, 0x000100fdu, 0x00010038u,
};

struct ctx {
   VkInstance inst;
   VkPhysicalDevice pdev;
   VkDevice dev;
   VkQueue q;
   uint32_t qfam;
   VkPhysicalDeviceMemoryProperties mprops;
   int has_push_desc;

   PFN_vkGetInstanceProcAddr gipa;
   PFN_vkGetDeviceProcAddr gdpa;
   PFN_vkCreateInstance CreateInstance;
   PFN_vkDestroyInstance DestroyInstance;
   PFN_vkEnumeratePhysicalDevices EnumeratePhysicalDevices;
   PFN_vkEnumerateDeviceExtensionProperties EnumerateDeviceExtensionProperties;
   PFN_vkGetPhysicalDeviceQueueFamilyProperties GetPhysicalDeviceQueueFamilyProperties;
   PFN_vkGetPhysicalDeviceMemoryProperties GetPhysicalDeviceMemoryProperties;
   PFN_vkCreateDevice CreateDevice;
   PFN_vkDestroyDevice DestroyDevice;
   PFN_vkGetDeviceQueue GetDeviceQueue;
   PFN_vkCreateCommandPool CreateCommandPool;
   PFN_vkResetCommandPool ResetCommandPool;
   PFN_vkDestroyCommandPool DestroyCommandPool;
   PFN_vkAllocateCommandBuffers AllocateCommandBuffers;
   PFN_vkBeginCommandBuffer BeginCommandBuffer;
   PFN_vkEndCommandBuffer EndCommandBuffer;
   PFN_vkCreateBuffer CreateBuffer;
   PFN_vkDestroyBuffer DestroyBuffer;
   PFN_vkGetBufferMemoryRequirements GetBufferMemoryRequirements;
   PFN_vkAllocateMemory AllocateMemory;
   PFN_vkFreeMemory FreeMemory;
   PFN_vkBindBufferMemory BindBufferMemory;
   PFN_vkMapMemory MapMemory;
   PFN_vkUnmapMemory UnmapMemory;
   PFN_vkCreateShaderModule CreateShaderModule;
   PFN_vkDestroyShaderModule DestroyShaderModule;
   PFN_vkCreateDescriptorSetLayout CreateDescriptorSetLayout;
   PFN_vkDestroyDescriptorSetLayout DestroyDescriptorSetLayout;
   PFN_vkCreateDescriptorPool CreateDescriptorPool;
   PFN_vkDestroyDescriptorPool DestroyDescriptorPool;
   PFN_vkAllocateDescriptorSets AllocateDescriptorSets;
   PFN_vkUpdateDescriptorSets UpdateDescriptorSets;
   PFN_vkCreatePipelineLayout CreatePipelineLayout;
   PFN_vkDestroyPipelineLayout DestroyPipelineLayout;
   PFN_vkCreateComputePipelines CreateComputePipelines;
   PFN_vkDestroyPipeline DestroyPipeline;
   PFN_vkCreateFence CreateFence;
   PFN_vkDestroyFence DestroyFence;
   PFN_vkWaitForFences WaitForFences;
   PFN_vkResetFences ResetFences;
   PFN_vkCreateSemaphore CreateSemaphore;
   PFN_vkDestroySemaphore DestroySemaphore;
   PFN_vkCreateEvent CreateEvent;
   PFN_vkDestroyEvent DestroyEvent;
   PFN_vkCreateQueryPool CreateQueryPool;
   PFN_vkDestroyQueryPool DestroyQueryPool;
   PFN_vkQueueSubmit QueueSubmit;
   PFN_vkQueueWaitIdle QueueWaitIdle;
   PFN_vkCmdBindPipeline CmdBindPipeline;
   PFN_vkCmdBindDescriptorSets CmdBindDescriptorSets;
   PFN_vkCmdPipelineBarrier CmdPipelineBarrier;
   PFN_vkCmdDispatch CmdDispatch;
   PFN_vkCmdPushDescriptorSetKHR CmdPushDescriptorSetKHR;
};

struct buf {
   VkBuffer b;
   VkDeviceMemory m;
   uint32_t *map;
};

static uint32_t
find_mem(struct ctx *c, uint32_t bits, VkMemoryPropertyFlags req)
{
   for (uint32_t i = 0; i < c->mprops.memoryTypeCount; i++) {
      if ((bits & (1u << i)) &&
          (c->mprops.memoryTypes[i].propertyFlags & req) == req)
         return i;
   }
   return UINT32_MAX;
}

static int
make_buf(struct ctx *c, VkDeviceSize sz, struct buf *out)
{
   VkBufferCreateInfo bci = {
      .sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO,
      .size = sz,
      .usage = VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,
      .sharingMode = VK_SHARING_MODE_EXCLUSIVE,
   };
   CK(c->CreateBuffer(c->dev, &bci, NULL, &out->b), "CreateBuffer");
   VkMemoryRequirements mr;
   c->GetBufferMemoryRequirements(c->dev, out->b, &mr);
   uint32_t mt = find_mem(c, mr.memoryTypeBits,
                          VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT |
                             VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
   if (mt == UINT32_MAX) {
      printf("FAIL no host-coherent memory\n");
      return 1;
   }
   VkMemoryAllocateInfo mai = {
      .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,
      .allocationSize = mr.size,
      .memoryTypeIndex = mt,
   };
   CK(c->AllocateMemory(c->dev, &mai, NULL, &out->m), "AllocateMemory");
   CK(c->BindBufferMemory(c->dev, out->b, out->m, 0), "BindBufferMemory");
   CK(c->MapMemory(c->dev, out->m, 0, sz, 0, (void **)&out->map), "MapMemory");
   return 0;
}

static void
free_buf(struct ctx *c, struct buf *b)
{
   if (b->map)
      c->UnmapMemory(c->dev, b->m);
   if (b->b)
      c->DestroyBuffer(c->dev, b->b, NULL);
   if (b->m)
      c->FreeMemory(c->dev, b->m, NULL);
}

static int
case_push_desc_and_reset(struct ctx *c, VkShaderModule sm)
{
   if (!c->has_push_desc || !c->CmdPushDescriptorSetKHR) {
      printf("SKIP push_desc_reset (VK_KHR_push_descriptor absent)\n");
      return 0;
   }

   VkDescriptorSetLayoutBinding bindings[2] = {
      {.binding = 0, .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
       .descriptorCount = 1, .stageFlags = VK_SHADER_STAGE_COMPUTE_BIT},
      {.binding = 1, .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
       .descriptorCount = 1, .stageFlags = VK_SHADER_STAGE_COMPUTE_BIT},
   };
   VkDescriptorSetLayoutCreateInfo dslci = {
      .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO,
      .flags = VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR,
      .bindingCount = 2,
      .pBindings = bindings,
   };
   VkDescriptorSetLayout dsl;
   CK(c->CreateDescriptorSetLayout(c->dev, &dslci, NULL, &dsl), "push dsl");

   VkPipelineLayoutCreateInfo plci = {
      .sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO,
      .setLayoutCount = 1,
      .pSetLayouts = &dsl,
   };
   VkPipelineLayout pl;
   CK(c->CreatePipelineLayout(c->dev, &plci, NULL, &pl), "push pl");

   VkComputePipelineCreateInfo cpci = {
      .sType = VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO,
      .stage = {.sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,
                .stage = VK_SHADER_STAGE_COMPUTE_BIT,
                .module = sm,
                .pName = "main"},
      .layout = pl,
   };
   VkPipeline pipe;
   CK(c->CreateComputePipelines(c->dev, VK_NULL_HANDLE, 1, &cpci, NULL, &pipe),
      "push pipe");

   VkCommandPoolCreateInfo poolci = {
      .sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,
      .queueFamilyIndex = c->qfam,
   };
   VkCommandPool pool;
   CK(c->CreateCommandPool(c->dev, &poolci, NULL, &pool), "push pool");

   VkCommandBufferAllocateInfo cbai = {
      .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,
      .commandPool = pool,
      .level = VK_COMMAND_BUFFER_LEVEL_PRIMARY,
      .commandBufferCount = 1,
   };
   VkCommandBuffer cb;
   CK(c->AllocateCommandBuffers(c->dev, &cbai, &cb), "push cb");

   struct buf a = {0}, b = {0}, d = {0};
   if (make_buf(c, 4, &a) || make_buf(c, 4, &b) || make_buf(c, 4, &d))
      return 1;

   VkFenceCreateInfo fci = {.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
   VkFence fence;
   CK(c->CreateFence(c->dev, &fci, NULL, &fence), "push fence");

   const uint32_t seeds[3] = {0x3d8c0001u, 0x3d8c0002u, 0x3d8c0003u};
   const VkCommandPoolResetFlags rflags[3] = {
      0, VK_COMMAND_POOL_RESET_RELEASE_RESOURCES_BIT, 0,
   };

   for (int iter = 0; iter < 3; iter++) {
      *a.map = seeds[iter];
      *b.map = 0;
      *d.map = 0;

      VkCommandBufferBeginInfo bi = {
         .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO,
         .flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT,
      };
      CK(c->BeginCommandBuffer(cb, &bi), "push begin");
      c->CmdBindPipeline(cb, VK_PIPELINE_BIND_POINT_COMPUTE, pipe);

      VkDescriptorBufferInfo ba = {a.b, 0, 4}, bb = {b.b, 0, 4}, bd = {d.b, 0, 4};
      VkWriteDescriptorSet w1[2] = {
         {.sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstBinding = 0,
          .descriptorCount = 1, .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
          .pBufferInfo = &ba},
         {.sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstBinding = 1,
          .descriptorCount = 1, .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
          .pBufferInfo = &bb},
      };
      c->CmdPushDescriptorSetKHR(cb, VK_PIPELINE_BIND_POINT_COMPUTE, pl, 0, 2, w1);
      c->CmdDispatch(cb, 1, 1, 1);

      VkMemoryBarrier mb = {
         .sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER,
         .srcAccessMask = VK_ACCESS_SHADER_WRITE_BIT,
         .dstAccessMask = VK_ACCESS_SHADER_READ_BIT,
      };
      c->CmdPipelineBarrier(cb, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                            VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, 1, &mb, 0,
                            NULL, 0, NULL);

      VkWriteDescriptorSet w2[2] = {
         {.sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstBinding = 0,
          .descriptorCount = 1, .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
          .pBufferInfo = &bb},
         {.sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstBinding = 1,
          .descriptorCount = 1, .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
          .pBufferInfo = &bd},
      };
      c->CmdPushDescriptorSetKHR(cb, VK_PIPELINE_BIND_POINT_COMPUTE, pl, 0, 2, w2);
      c->CmdDispatch(cb, 1, 1, 1);
      CK(c->EndCommandBuffer(cb), "push end");

      VkSubmitInfo si = {
         .sType = VK_STRUCTURE_TYPE_SUBMIT_INFO,
         .commandBufferCount = 1,
         .pCommandBuffers = &cb,
      };
      CK(c->QueueSubmit(c->q, 1, &si, fence), "push submit");
      CK(c->WaitForFences(c->dev, 1, &fence, VK_TRUE, 5000000000ULL), "push wait");
      CK(c->ResetFences(c->dev, 1, &fence), "push reset fence");

      if (*d.map != seeds[iter]) {
         printf("FAIL push_desc_reset iter=%d got=0x%x want=0x%x\n", iter,
                *d.map, seeds[iter]);
         return 1;
      }
      CK(c->ResetCommandPool(c->dev, pool, rflags[iter]), "push reset pool");
   }

   c->DestroyFence(c->dev, fence, NULL);
   free_buf(c, &a);
   free_buf(c, &b);
   free_buf(c, &d);
   c->DestroyCommandPool(c->dev, pool, NULL);
   c->DestroyPipeline(c->dev, pipe, NULL);
   c->DestroyPipelineLayout(c->dev, pl, NULL);
   c->DestroyDescriptorSetLayout(c->dev, dsl, NULL);
   printf("PASS push_desc_reset\n");
   return 0;
}

static int
case_sync_and_robust_ssbo(struct ctx *c, VkShaderModule sm)
{
   VkDescriptorSetLayoutBinding bindings[2] = {
      {.binding = 0, .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
       .descriptorCount = 1, .stageFlags = VK_SHADER_STAGE_COMPUTE_BIT},
      {.binding = 1, .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
       .descriptorCount = 1, .stageFlags = VK_SHADER_STAGE_COMPUTE_BIT},
   };
   VkDescriptorSetLayoutCreateInfo dslci = {
      .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO,
      .bindingCount = 2,
      .pBindings = bindings,
   };
   VkDescriptorSetLayout dsl;
   CK(c->CreateDescriptorSetLayout(c->dev, &dslci, NULL, &dsl), "sync dsl");

   VkPipelineLayoutCreateInfo plci = {
      .sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO,
      .setLayoutCount = 1,
      .pSetLayouts = &dsl,
   };
   VkPipelineLayout pl;
   CK(c->CreatePipelineLayout(c->dev, &plci, NULL, &pl), "sync pl");

   VkComputePipelineCreateInfo cpci = {
      .sType = VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO,
      .stage = {.sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,
                .stage = VK_SHADER_STAGE_COMPUTE_BIT,
                .module = sm,
                .pName = "main"},
      .layout = pl,
   };
   VkPipeline pipe;
   CK(c->CreateComputePipelines(c->dev, VK_NULL_HANDLE, 1, &cpci, NULL, &pipe),
      "sync pipe");

   VkDescriptorPoolSize ps = {VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 4};
   VkDescriptorPoolCreateInfo dpci = {
      .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO,
      .maxSets = 2,
      .poolSizeCount = 1,
      .pPoolSizes = &ps,
   };
   VkDescriptorPool dp;
   CK(c->CreateDescriptorPool(c->dev, &dpci, NULL, &dp), "sync dp");

   VkDescriptorSetLayout dsls[2] = {dsl, dsl};
   VkDescriptorSetAllocateInfo dsai = {
      .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO,
      .descriptorPool = dp,
      .descriptorSetCount = 2,
      .pSetLayouts = dsls,
   };
   VkDescriptorSet sets[2];
   CK(c->AllocateDescriptorSets(c->dev, &dsai, sets), "sync ds");

   struct buf a = {0}, b = {0}, d = {0};
   if (make_buf(c, 4, &a) || make_buf(c, 4, &b) || make_buf(c, 4, &d))
      return 1;

   VkDescriptorBufferInfo ba = {a.b, 0, 4}, bb = {b.b, 0, 4}, bd = {d.b, 0, 4};
   VkWriteDescriptorSet ws[4] = {
      {.sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstSet = sets[0],
       .dstBinding = 0, .descriptorCount = 1,
       .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, .pBufferInfo = &ba},
      {.sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstSet = sets[0],
       .dstBinding = 1, .descriptorCount = 1,
       .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, .pBufferInfo = &bb},
      {.sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstSet = sets[1],
       .dstBinding = 0, .descriptorCount = 1,
       .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, .pBufferInfo = &bb},
      {.sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstSet = sets[1],
       .dstBinding = 1, .descriptorCount = 1,
       .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, .pBufferInfo = &bd},
   };
   c->UpdateDescriptorSets(c->dev, 4, ws, 0, NULL);

   VkCommandPoolCreateInfo poolci = {
      .sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,
      .queueFamilyIndex = c->qfam,
   };
   VkCommandPool pool;
   CK(c->CreateCommandPool(c->dev, &poolci, NULL, &pool), "sync pool");

   VkCommandBufferAllocateInfo cbai = {
      .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,
      .commandPool = pool,
      .level = VK_COMMAND_BUFFER_LEVEL_PRIMARY,
      .commandBufferCount = 2,
   };
   VkCommandBuffer cbs[2];
   CK(c->AllocateCommandBuffers(c->dev, &cbai, cbs), "sync cbs");

   for (int i = 0; i < 2; i++) {
      VkCommandBufferBeginInfo bi = {
         .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO,
      };
      CK(c->BeginCommandBuffer(cbs[i], &bi), "sync begin");
      c->CmdBindPipeline(cbs[i], VK_PIPELINE_BIND_POINT_COMPUTE, pipe);
      c->CmdBindDescriptorSets(cbs[i], VK_PIPELINE_BIND_POINT_COMPUTE, pl, 0, 1,
                               &sets[i], 0, NULL);
      c->CmdDispatch(cbs[i], 1, 1, 1);
      CK(c->EndCommandBuffer(cbs[i]), "sync end");
   }

   VkSemaphoreCreateInfo sci = {.sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
   VkFenceCreateInfo fci = {.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
   VkSemaphore sem;
   VkFence fence;
   CK(c->CreateSemaphore(c->dev, &sci, NULL, &sem), "sync sem");
   CK(c->CreateFence(c->dev, &fci, NULL, &fence), "sync fence");

   for (uint32_t iter = 0; iter < 8; iter++) {
      uint32_t val = 0x51ac0000u | iter;
      *a.map = val;
      *b.map = 0;
      *d.map = 0;

      VkSubmitInfo s0 = {
         .sType = VK_STRUCTURE_TYPE_SUBMIT_INFO,
         .commandBufferCount = 1,
         .pCommandBuffers = &cbs[0],
         .signalSemaphoreCount = 1,
         .pSignalSemaphores = &sem,
      };
      VkPipelineStageFlags wait_stage = VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT;
      VkSubmitInfo s1 = {
         .sType = VK_STRUCTURE_TYPE_SUBMIT_INFO,
         .waitSemaphoreCount = 1,
         .pWaitSemaphores = &sem,
         .pWaitDstStageMask = &wait_stage,
         .commandBufferCount = 1,
         .pCommandBuffers = &cbs[1],
      };
      CK(c->QueueSubmit(c->q, 1, &s0, VK_NULL_HANDLE), "sync s0");
      CK(c->QueueSubmit(c->q, 1, &s1, fence), "sync s1");
      CK(c->WaitForFences(c->dev, 1, &fence, VK_TRUE, 5000000000ULL), "sync wait");
      CK(c->ResetFences(c->dev, 1, &fence), "sync reset");

      if (*d.map != val) {
         printf("FAIL sync_lifecycle iter=%u got=0x%x want=0x%x\n", iter,
                *d.map, val);
         return 1;
      }
   }

   c->DestroyFence(c->dev, fence, NULL);
   c->DestroySemaphore(c->dev, sem, NULL);
   free_buf(c, &a);
   free_buf(c, &b);
   free_buf(c, &d);
   c->DestroyCommandPool(c->dev, pool, NULL);
   c->DestroyDescriptorPool(c->dev, dp, NULL);
   c->DestroyPipeline(c->dev, pipe, NULL);
   c->DestroyPipelineLayout(c->dev, pl, NULL);
   c->DestroyDescriptorSetLayout(c->dev, dsl, NULL);
   printf("PASS sync_lifecycle\n");
   printf("PASS robust_ssbo_store\n");
   return 0;
}

static int
case_priv_bo_and_va(struct ctx *c)
{
   for (int i = 0; i < 16; i++) {
      VkEvent ev;
      VkEventCreateInfo eci = {.sType = VK_STRUCTURE_TYPE_EVENT_CREATE_INFO};
      CK(c->CreateEvent(c->dev, &eci, NULL, &ev), "priv_bo event");

      VkQueryPool qp;
      VkQueryPoolCreateInfo qpci = {
         .sType = VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO,
         .queryType = VK_QUERY_TYPE_OCCLUSION,
         .queryCount = 4,
      };
      CK(c->CreateQueryPool(c->dev, &qpci, NULL, &qp), "priv_bo qpool");

      struct buf b = {0};
      if (make_buf(c, 4096, &b))
         return 1;
      *b.map = (uint32_t)i;

      free_buf(c, &b);
      c->DestroyQueryPool(c->dev, qp, NULL);
      c->DestroyEvent(c->dev, ev, NULL);
   }
   printf("PASS priv_bo_and_va\n");
   return 0;
}

int
main(int argc, char **argv)
{
   if (argc < 2) {
      printf("FAIL usage: %s <libvulkan_panfrost.so>\n", argv[0]);
      return 1;
   }

   void *lib = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
   if (!lib) {
      printf("FAIL dlopen: %s\n", dlerror());
      return 1;
   }

   struct ctx c = {0};
   c.gipa = (icd_gipa_fn)dlsym(lib, "vk_icdGetInstanceProcAddr");
   if (!c.gipa)
      c.gipa = (icd_gipa_fn)dlsym(lib, "vkGetInstanceProcAddr");
   if (!c.gipa) {
      printf("FAIL no vkGetInstanceProcAddr\n");
      return 1;
   }

#define LI(n) c.n = (PFN_vk##n)c.gipa(c.inst, "vk" #n)
   LI(CreateInstance);
   VkApplicationInfo ai = {
      .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO,
      .pApplicationName = "upstream_port",
      .apiVersion = VK_API_VERSION_1_1,
   };
   VkInstanceCreateInfo ici = {
      .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO,
      .pApplicationInfo = &ai,
   };
   CK(c.CreateInstance(&ici, NULL, &c.inst), "CreateInstance");

   LI(DestroyInstance);
   LI(EnumeratePhysicalDevices);
   LI(EnumerateDeviceExtensionProperties);
   LI(GetPhysicalDeviceQueueFamilyProperties);
   LI(GetPhysicalDeviceMemoryProperties);
   LI(CreateDevice);
   c.gdpa = (PFN_vkGetDeviceProcAddr)c.gipa(c.inst, "vkGetDeviceProcAddr");
#undef LI

   uint32_t pcnt = 1;
   VkResult er = c.EnumeratePhysicalDevices(c.inst, &pcnt, &c.pdev);
   if ((er != VK_SUCCESS && er != VK_INCOMPLETE) || pcnt == 0) {
      printf("FAIL no physical device r=%d\n", (int)er);
      return 1;
   }
   c.GetPhysicalDeviceMemoryProperties(c.pdev, &c.mprops);

   uint32_t qcnt = 0;
   c.GetPhysicalDeviceQueueFamilyProperties(c.pdev, &qcnt, NULL);
   VkQueueFamilyProperties *qprops = calloc(qcnt, sizeof(*qprops));
   c.GetPhysicalDeviceQueueFamilyProperties(c.pdev, &qcnt, qprops);
   c.qfam = UINT32_MAX;
   for (uint32_t i = 0; i < qcnt; i++) {
      if (qprops[i].queueFlags & VK_QUEUE_COMPUTE_BIT) {
         c.qfam = i;
         break;
      }
   }
   free(qprops);
   if (c.qfam == UINT32_MAX) {
      printf("FAIL no compute queue\n");
      return 1;
   }

   uint32_t ext_cnt = 0;
   c.EnumerateDeviceExtensionProperties(c.pdev, NULL, &ext_cnt, NULL);
   VkExtensionProperties *exts = calloc(ext_cnt, sizeof(*exts));
   c.EnumerateDeviceExtensionProperties(c.pdev, NULL, &ext_cnt, exts);
   for (uint32_t i = 0; i < ext_cnt; i++) {
      if (strcmp(exts[i].extensionName, VK_KHR_PUSH_DESCRIPTOR_EXTENSION_NAME) == 0)
         c.has_push_desc = 1;
   }
   free(exts);

   const char *dev_exts[1] = {VK_KHR_PUSH_DESCRIPTOR_EXTENSION_NAME};
   float prio = 1.0f;
   VkDeviceQueueCreateInfo dqci = {
      .sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO,
      .queueFamilyIndex = c.qfam,
      .queueCount = 1,
      .pQueuePriorities = &prio,
   };
   VkPhysicalDeviceFeatures feats = {.robustBufferAccess = VK_TRUE};
   VkDeviceCreateInfo dci = {
      .sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO,
      .queueCreateInfoCount = 1,
      .pQueueCreateInfos = &dqci,
      .enabledExtensionCount = c.has_push_desc ? 1u : 0u,
      .ppEnabledExtensionNames = c.has_push_desc ? dev_exts : NULL,
      .pEnabledFeatures = &feats,
   };
   CK(c.CreateDevice(c.pdev, &dci, NULL, &c.dev), "CreateDevice");

#define LD(n) c.n = (PFN_vk##n)c.gdpa(c.dev, "vk" #n)
   LD(DestroyDevice);
   LD(GetDeviceQueue);
   LD(CreateCommandPool);
   LD(ResetCommandPool);
   LD(DestroyCommandPool);
   LD(AllocateCommandBuffers);
   LD(BeginCommandBuffer);
   LD(EndCommandBuffer);
   LD(CreateBuffer);
   LD(DestroyBuffer);
   LD(GetBufferMemoryRequirements);
   LD(AllocateMemory);
   LD(FreeMemory);
   LD(BindBufferMemory);
   LD(MapMemory);
   LD(UnmapMemory);
   LD(CreateShaderModule);
   LD(DestroyShaderModule);
   LD(CreateDescriptorSetLayout);
   LD(DestroyDescriptorSetLayout);
   LD(CreateDescriptorPool);
   LD(DestroyDescriptorPool);
   LD(AllocateDescriptorSets);
   LD(UpdateDescriptorSets);
   LD(CreatePipelineLayout);
   LD(DestroyPipelineLayout);
   LD(CreateComputePipelines);
   LD(DestroyPipeline);
   LD(CreateFence);
   LD(DestroyFence);
   LD(WaitForFences);
   LD(ResetFences);
   LD(CreateSemaphore);
   LD(DestroySemaphore);
   LD(CreateEvent);
   LD(DestroyEvent);
   LD(CreateQueryPool);
   LD(DestroyQueryPool);
   LD(QueueSubmit);
   LD(QueueWaitIdle);
   LD(CmdBindPipeline);
   LD(CmdBindDescriptorSets);
   LD(CmdPipelineBarrier);
   LD(CmdDispatch);
   LD(CmdPushDescriptorSetKHR);
#undef LD

   c.GetDeviceQueue(c.dev, c.qfam, 0, &c.q);

   VkShaderModuleCreateInfo smci = {
      .sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO,
      .codeSize = sizeof(copy_spv),
      .pCode = copy_spv,
   };
   VkShaderModule sm;
   CK(c.CreateShaderModule(c.dev, &smci, NULL, &sm), "CreateShaderModule");

   int r = 0;
   if (!r) r = case_push_desc_and_reset(&c, sm);
   if (!r) r = case_sync_and_robust_ssbo(&c, sm);
   if (!r) r = case_priv_bo_and_va(&c);

   c.QueueWaitIdle(c.q);
   c.DestroyShaderModule(c.dev, sm, NULL);
   c.DestroyDevice(c.dev, NULL);
   c.DestroyInstance(c.inst, NULL);

   if (r) {
      printf("RESULT FAIL %d\n", r);
      return r;
   }
   printf("RESULT PASS\n");
   return 0;
}
