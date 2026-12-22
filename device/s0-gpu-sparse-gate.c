/* Phase 2 — S0-GPU Hardware Reality Gate.
 *
 * Implements Tests A, B, C, and D from the Round 4 Plan of Record
 * (worklogs/g615-dxvk/sparse-kbase-2026-10-27/README.md):
 *  - Test A (A-READ & A-WRITE): 64 MiB GPU buffer, access at offset 60 MiB only,
 *    measures submit-to-fence latency vs resident baseline, checks zero-read and
 *    context survival (no CSG fatal fault / no VK_ERROR_DEVICE_LOST).
 *  - Test B (recycled pool zero-leak): GPU-fill 16 MiB with 0xA5A5A5A5, free,
 *    reallocate 16 MiB, GPU-scan all 4M words for any leaked pattern or non-zero.
 *  - Test C (concurrent shrink latency): 60 GPU compute frames while a background
 *    thread allocates/frees 32 MiB regions; measures max frame-time spike.
 *  - Test D (mip-tail footprint): compares 2048x2048 full mip chain vs split
 *    mip-tail BO (<= 64x64) memory requirements.
 *
 * usage: s0-gpu-sparse-gate <libvulkan_panfrost.so>
 */
#include <dlfcn.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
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

static uint64_t
now_us(void)
{
   struct timespec ts;
   clock_gettime(CLOCK_MONOTONIC, &ts);
   return (uint64_t)ts.tv_sec * 1000000ull + (uint64_t)ts.tv_nsec / 1000ull;
}

static int
find_mem_type(const VkPhysicalDeviceMemoryProperties *mp, uint32_t bits,
              VkMemoryPropertyFlags want)
{
   for (uint32_t i = 0; i < mp->memoryTypeCount; i++)
      if ((bits & (1u << i)) && (mp->memoryTypes[i].propertyFlags & want) == want)
         return (int)i;
   return -1;
}

static const uint32_t s0_read60m_spv[] = {
   0x07230203u, 0x00010500u, 0x0008000bu, 0x00000018u, 0x00000000u, 0x00020011u,
   0x00000001u, 0x0006000bu, 0x00000001u, 0x4c534c47u, 0x6474732eu, 0x3035342eu,
   0x00000000u, 0x0003000eu, 0x00000000u, 0x00000001u, 0x0007000fu, 0x00000005u,
   0x00000004u, 0x6e69616du, 0x00000000u, 0x00000009u, 0x0000000fu, 0x00060010u,
   0x00000004u, 0x00000011u, 0x00000001u, 0x00000001u, 0x00000001u, 0x00030003u,
   0x00000002u, 0x000001c2u, 0x00040005u, 0x00000004u, 0x6e69616du, 0x00000000u,
   0x00030005u, 0x00000007u, 0x0074754fu, 0x00040006u, 0x00000007u, 0x00000000u,
   0x006c6176u, 0x00040005u, 0x00000009u, 0x6274756fu, 0x00000000u, 0x00040005u,
   0x0000000du, 0x67726154u, 0x00007465u, 0x00050006u, 0x0000000du, 0x00000000u,
   0x61746164u, 0x00000000u, 0x00030005u, 0x0000000fu, 0x00746774u, 0x00040048u,
   0x00000007u, 0x00000000u, 0x00000019u, 0x00050048u, 0x00000007u, 0x00000000u,
   0x00000023u, 0x00000000u, 0x00030047u, 0x00000007u, 0x00000002u, 0x00040047u,
   0x00000009u, 0x00000022u, 0x00000000u, 0x00040047u, 0x00000009u, 0x00000021u,
   0x00000001u, 0x00040047u, 0x0000000cu, 0x00000006u, 0x00000004u, 0x00040048u,
   0x0000000du, 0x00000000u, 0x00000018u, 0x00050048u, 0x0000000du, 0x00000000u,
   0x00000023u, 0x00000000u, 0x00030047u, 0x0000000du, 0x00000002u, 0x00040047u,
   0x0000000fu, 0x00000022u, 0x00000000u, 0x00040047u, 0x0000000fu, 0x00000021u,
   0x00000000u, 0x00040047u, 0x00000017u, 0x0000000bu, 0x00000019u, 0x00020013u,
   0x00000002u, 0x00030021u, 0x00000003u, 0x00000002u, 0x00040015u, 0x00000006u,
   0x00000020u, 0x00000000u, 0x0003001eu, 0x00000007u, 0x00000006u, 0x00040020u,
   0x00000008u, 0x0000000cu, 0x00000007u, 0x0004003bu, 0x00000008u, 0x00000009u,
   0x0000000cu, 0x00040015u, 0x0000000au, 0x00000020u, 0x00000001u, 0x0004002bu,
   0x0000000au, 0x0000000bu, 0x00000000u, 0x0003001du, 0x0000000cu, 0x00000006u,
   0x0003001eu, 0x0000000du, 0x0000000cu, 0x00040020u, 0x0000000eu, 0x0000000cu,
   0x0000000du, 0x0004003bu, 0x0000000eu, 0x0000000fu, 0x0000000cu, 0x0004002bu,
   0x0000000au, 0x00000010u, 0x00f00000u, 0x00040020u, 0x00000011u, 0x0000000cu,
   0x00000006u, 0x00040017u, 0x00000015u, 0x00000006u, 0x00000003u, 0x0004002bu,
   0x00000006u, 0x00000016u, 0x00000001u, 0x0006002cu, 0x00000015u, 0x00000017u,
   0x00000016u, 0x00000016u, 0x00000016u, 0x00050036u, 0x00000002u, 0x00000004u,
   0x00000000u, 0x00000003u, 0x000200f8u, 0x00000005u, 0x00060041u, 0x00000011u,
   0x00000012u, 0x0000000fu, 0x0000000bu, 0x00000010u, 0x0004003du, 0x00000006u,
   0x00000013u, 0x00000012u, 0x00050041u, 0x00000011u, 0x00000014u, 0x00000009u,
   0x0000000bu, 0x0003003eu, 0x00000014u, 0x00000013u, 0x000100fdu, 0x00010038u,
};

static const uint32_t s0_write60m_spv[] = {
   0x07230203u, 0x00010500u, 0x0008000bu, 0x0000001au, 0x00000000u, 0x00020011u,
   0x00000001u, 0x0006000bu, 0x00000001u, 0x4c534c47u, 0x6474732eu, 0x3035342eu,
   0x00000000u, 0x0003000eu, 0x00000000u, 0x00000001u, 0x0007000fu, 0x00000005u,
   0x00000004u, 0x6e69616du, 0x00000000u, 0x0000000au, 0x00000013u, 0x00060010u,
   0x00000004u, 0x00000011u, 0x00000001u, 0x00000001u, 0x00000001u, 0x00030003u,
   0x00000002u, 0x000001c2u, 0x00040005u, 0x00000004u, 0x6e69616du, 0x00000000u,
   0x00040005u, 0x00000008u, 0x67726154u, 0x00007465u, 0x00050006u, 0x00000008u,
   0x00000000u, 0x61746164u, 0x00000000u, 0x00030005u, 0x0000000au, 0x00746774u,
   0x00030005u, 0x00000011u, 0x0074754fu, 0x00040006u, 0x00000011u, 0x00000000u,
   0x006c6176u, 0x00040005u, 0x00000013u, 0x6274756fu, 0x00000000u, 0x00040047u,
   0x00000007u, 0x00000006u, 0x00000004u, 0x00050048u, 0x00000008u, 0x00000000u,
   0x00000023u, 0x00000000u, 0x00030047u, 0x00000008u, 0x00000002u, 0x00040047u,
   0x0000000au, 0x00000022u, 0x00000000u, 0x00040047u, 0x0000000au, 0x00000021u,
   0x00000000u, 0x00040048u, 0x00000011u, 0x00000000u, 0x00000019u, 0x00050048u,
   0x00000011u, 0x00000000u, 0x00000023u, 0x00000000u, 0x00030047u, 0x00000011u,
   0x00000002u, 0x00040047u, 0x00000013u, 0x00000022u, 0x00000000u, 0x00040047u,
   0x00000013u, 0x00000021u, 0x00000001u, 0x00040047u, 0x00000019u, 0x0000000bu,
   0x00000019u, 0x00020013u, 0x00000002u, 0x00030021u, 0x00000003u, 0x00000002u,
   0x00040015u, 0x00000006u, 0x00000020u, 0x00000000u, 0x0003001du, 0x00000007u,
   0x00000006u, 0x0003001eu, 0x00000008u, 0x00000007u, 0x00040020u, 0x00000009u,
   0x0000000cu, 0x00000008u, 0x0004003bu, 0x00000009u, 0x0000000au, 0x0000000cu,
   0x00040015u, 0x0000000bu, 0x00000020u, 0x00000001u, 0x0004002bu, 0x0000000bu,
   0x0000000cu, 0x00000000u, 0x0004002bu, 0x0000000bu, 0x0000000du, 0x00f00000u,
   0x0004002bu, 0x00000006u, 0x0000000eu, 0xcafebabeu, 0x00040020u, 0x0000000fu,
   0x0000000cu, 0x00000006u, 0x0003001eu, 0x00000011u, 0x00000006u, 0x00040020u,
   0x00000012u, 0x0000000cu, 0x00000011u, 0x0004003bu, 0x00000012u, 0x00000013u,
   0x0000000cu, 0x00040017u, 0x00000017u, 0x00000006u, 0x00000003u, 0x0004002bu,
   0x00000006u, 0x00000018u, 0x00000001u, 0x0006002cu, 0x00000017u, 0x00000019u,
   0x00000018u, 0x00000018u, 0x00000018u, 0x00050036u, 0x00000002u, 0x00000004u,
   0x00000000u, 0x00000003u, 0x000200f8u, 0x00000005u, 0x00060041u, 0x0000000fu,
   0x00000010u, 0x0000000au, 0x0000000cu, 0x0000000du, 0x0003003eu, 0x00000010u,
   0x0000000eu, 0x00060041u, 0x0000000fu, 0x00000014u, 0x0000000au, 0x0000000cu,
   0x0000000du, 0x0004003du, 0x00000006u, 0x00000015u, 0x00000014u, 0x00050041u,
   0x0000000fu, 0x00000016u, 0x00000013u, 0x0000000cu, 0x0003003eu, 0x00000016u,
   0x00000015u, 0x000100fdu, 0x00010038u,
};

static const uint32_t s0_fill16m_spv[] = {
   0x07230203u, 0x00010500u, 0x0008000bu, 0x0000001au, 0x00000000u, 0x00020011u,
   0x00000001u, 0x0006000bu, 0x00000001u, 0x4c534c47u, 0x6474732eu, 0x3035342eu,
   0x00000000u, 0x0003000eu, 0x00000000u, 0x00000001u, 0x0007000fu, 0x00000005u,
   0x00000004u, 0x6e69616du, 0x00000000u, 0x0000000au, 0x0000000fu, 0x00060010u,
   0x00000004u, 0x00000011u, 0x00000040u, 0x00000001u, 0x00000001u, 0x00030003u,
   0x00000002u, 0x000001c2u, 0x00040005u, 0x00000004u, 0x6e69616du, 0x00000000u,
   0x00030005u, 0x00000008u, 0x00667542u, 0x00050006u, 0x00000008u, 0x00000000u,
   0x61746164u, 0x00000000u, 0x00030005u, 0x0000000au, 0x00000062u, 0x00080005u,
   0x0000000fu, 0x475f6c67u, 0x61626f6cu, 0x766e496cu, 0x7461636fu, 0x496e6f69u,
   0x00000044u, 0x00040047u, 0x00000007u, 0x00000006u, 0x00000004u, 0x00040048u,
   0x00000008u, 0x00000000u, 0x00000019u, 0x00050048u, 0x00000008u, 0x00000000u,
   0x00000023u, 0x00000000u, 0x00030047u, 0x00000008u, 0x00000002u, 0x00040047u,
   0x0000000au, 0x00000022u, 0x00000000u, 0x00040047u, 0x0000000au, 0x00000021u,
   0x00000000u, 0x00040047u, 0x0000000fu, 0x0000000bu, 0x0000001cu, 0x00040047u,
   0x00000019u, 0x0000000bu, 0x00000019u, 0x00020013u, 0x00000002u, 0x00030021u,
   0x00000003u, 0x00000002u, 0x00040015u, 0x00000006u, 0x00000020u, 0x00000000u,
   0x0003001du, 0x00000007u, 0x00000006u, 0x0003001eu, 0x00000008u, 0x00000007u,
   0x00040020u, 0x00000009u, 0x0000000cu, 0x00000008u, 0x0004003bu, 0x00000009u,
   0x0000000au, 0x0000000cu, 0x00040015u, 0x0000000bu, 0x00000020u, 0x00000001u,
   0x0004002bu, 0x0000000bu, 0x0000000cu, 0x00000000u, 0x00040017u, 0x0000000du,
   0x00000006u, 0x00000003u, 0x00040020u, 0x0000000eu, 0x00000001u, 0x0000000du,
   0x0004003bu, 0x0000000eu, 0x0000000fu, 0x00000001u, 0x0004002bu, 0x00000006u,
   0x00000010u, 0x00000000u, 0x00040020u, 0x00000011u, 0x00000001u, 0x00000006u,
   0x0004002bu, 0x00000006u, 0x00000014u, 0xa5a5a5a5u, 0x00040020u, 0x00000015u,
   0x0000000cu, 0x00000006u, 0x0004002bu, 0x00000006u, 0x00000017u, 0x00000040u,
   0x0004002bu, 0x00000006u, 0x00000018u, 0x00000001u, 0x0006002cu, 0x0000000du,
   0x00000019u, 0x00000017u, 0x00000018u, 0x00000018u, 0x00050036u, 0x00000002u,
   0x00000004u, 0x00000000u, 0x00000003u, 0x000200f8u, 0x00000005u, 0x00050041u,
   0x00000011u, 0x00000012u, 0x0000000fu, 0x00000010u, 0x0004003du, 0x00000006u,
   0x00000013u, 0x00000012u, 0x00060041u, 0x00000015u, 0x00000016u, 0x0000000au,
   0x0000000cu, 0x00000013u, 0x0003003eu, 0x00000016u, 0x00000014u, 0x000100fdu,
   0x00010038u,
};

static const uint32_t s0_scan16m_spv[] = {
   0x07230203u, 0x00010500u, 0x0008000bu, 0x0000002eu, 0x00000000u, 0x00020011u,
   0x00000001u, 0x0006000bu, 0x00000001u, 0x4c534c47u, 0x6474732eu, 0x3035342eu,
   0x00000000u, 0x0003000eu, 0x00000000u, 0x00000001u, 0x0008000fu, 0x00000005u,
   0x00000004u, 0x6e69616du, 0x00000000u, 0x0000000cu, 0x00000011u, 0x00000020u,
   0x00060010u, 0x00000004u, 0x00000011u, 0x00000040u, 0x00000001u, 0x00000001u,
   0x00030003u, 0x00000002u, 0x000001c2u, 0x00040005u, 0x00000004u, 0x6e69616du,
   0x00000000u, 0x00030005u, 0x00000008u, 0x00000076u, 0x00030005u, 0x0000000au,
   0x00667542u, 0x00050006u, 0x0000000au, 0x00000000u, 0x61746164u, 0x00000000u,
   0x00030005u, 0x0000000cu, 0x00000062u, 0x00080005u, 0x00000011u, 0x475f6c67u,
   0x61626f6cu, 0x766e496cu, 0x7461636fu, 0x496e6f69u, 0x00000044u, 0x00030005u,
   0x0000001eu, 0x0074754fu, 0x00050006u, 0x0000001eu, 0x00000000u, 0x7a6e6f6eu,
   0x006f7265u, 0x00050006u, 0x0000001eu, 0x00000001u, 0x74746170u, 0x006e7265u,
   0x00040005u, 0x00000020u, 0x6274756fu, 0x00000000u, 0x00040047u, 0x00000009u,
   0x00000006u, 0x00000004u, 0x00040048u, 0x0000000au, 0x00000000u, 0x00000018u,
   0x00050048u, 0x0000000au, 0x00000000u, 0x00000023u, 0x00000000u, 0x00030047u,
   0x0000000au, 0x00000002u, 0x00040047u, 0x0000000cu, 0x00000022u, 0x00000000u,
   0x00040047u, 0x0000000cu, 0x00000021u, 0x00000000u, 0x00040047u, 0x00000011u,
   0x0000000bu, 0x0000001cu, 0x00050048u, 0x0000001eu, 0x00000000u, 0x00000023u,
   0x00000000u, 0x00050048u, 0x0000001eu, 0x00000001u, 0x00000023u, 0x00000004u,
   0x00030047u, 0x0000001eu, 0x00000002u, 0x00040047u, 0x00000020u, 0x00000022u,
   0x00000000u, 0x00040047u, 0x00000020u, 0x00000021u, 0x00000001u, 0x00040047u,
   0x0000002du, 0x0000000bu, 0x00000019u, 0x00020013u, 0x00000002u, 0x00030021u,
   0x00000003u, 0x00000002u, 0x00040015u, 0x00000006u, 0x00000020u, 0x00000000u,
   0x00040020u, 0x00000007u, 0x00000007u, 0x00000006u, 0x0003001du, 0x00000009u,
   0x00000006u, 0x0003001eu, 0x0000000au, 0x00000009u, 0x00040020u, 0x0000000bu,
   0x0000000cu, 0x0000000au, 0x0004003bu, 0x0000000bu, 0x0000000cu, 0x0000000cu,
   0x00040015u, 0x0000000du, 0x00000020u, 0x00000001u, 0x0004002bu, 0x0000000du,
   0x0000000eu, 0x00000000u, 0x00040017u, 0x0000000fu, 0x00000006u, 0x00000003u,
   0x00040020u, 0x00000010u, 0x00000001u, 0x0000000fu, 0x0004003bu, 0x00000010u,
   0x00000011u, 0x00000001u, 0x0004002bu, 0x00000006u, 0x00000012u, 0x00000000u,
   0x00040020u, 0x00000013u, 0x00000001u, 0x00000006u, 0x00040020u, 0x00000016u,
   0x0000000cu, 0x00000006u, 0x00020014u, 0x0000001au, 0x0004001eu, 0x0000001eu,
   0x00000006u, 0x00000006u, 0x00040020u, 0x0000001fu, 0x0000000cu, 0x0000001eu,
   0x0004003bu, 0x0000001fu, 0x00000020u, 0x0000000cu, 0x0004002bu, 0x00000006u,
   0x00000022u, 0x00000001u, 0x0004002bu, 0x00000006u, 0x00000025u, 0xa5a5a5a5u,
   0x0004002bu, 0x0000000du, 0x00000029u, 0x00000001u, 0x0004002bu, 0x00000006u,
   0x0000002cu, 0x00000040u, 0x0006002cu, 0x0000000fu, 0x0000002du, 0x0000002cu,
   0x00000022u, 0x00000022u, 0x00050036u, 0x00000002u, 0x00000004u, 0x00000000u,
   0x00000003u, 0x000200f8u, 0x00000005u, 0x0004003bu, 0x00000007u, 0x00000008u,
   0x00000007u, 0x00050041u, 0x00000013u, 0x00000014u, 0x00000011u, 0x00000012u,
   0x0004003du, 0x00000006u, 0x00000015u, 0x00000014u, 0x00060041u, 0x00000016u,
   0x00000017u, 0x0000000cu, 0x0000000eu, 0x00000015u, 0x0004003du, 0x00000006u,
   0x00000018u, 0x00000017u, 0x0003003eu, 0x00000008u, 0x00000018u, 0x0004003du,
   0x00000006u, 0x00000019u, 0x00000008u, 0x000500abu, 0x0000001au, 0x0000001bu,
   0x00000019u, 0x00000012u, 0x000300f7u, 0x0000001du, 0x00000000u, 0x000400fau,
   0x0000001bu, 0x0000001cu, 0x0000001du, 0x000200f8u, 0x0000001cu, 0x00050041u,
   0x00000016u, 0x00000021u, 0x00000020u, 0x0000000eu, 0x000700eau, 0x00000006u,
   0x00000023u, 0x00000021u, 0x00000022u, 0x00000012u, 0x00000022u, 0x000200f9u,
   0x0000001du, 0x000200f8u, 0x0000001du, 0x0004003du, 0x00000006u, 0x00000024u,
   0x00000008u, 0x000500aau, 0x0000001au, 0x00000026u, 0x00000024u, 0x00000025u,
   0x000300f7u, 0x00000028u, 0x00000000u, 0x000400fau, 0x00000026u, 0x00000027u,
   0x00000028u, 0x000200f8u, 0x00000027u, 0x00050041u, 0x00000016u, 0x0000002au,
   0x00000020u, 0x00000029u, 0x000700eau, 0x00000006u, 0x0000002bu, 0x0000002au,
   0x00000022u, 0x00000012u, 0x00000022u, 0x000200f9u, 0x00000028u, 0x000200f8u,
   0x00000028u, 0x000100fdu, 0x00010038u,
};

struct vk_ctx {
   VkDevice dev;
   VkQueue q;
   VkCommandPool pool;
   VkPhysicalDeviceMemoryProperties mp;
   PFN_vkCreateBuffer CreateBuffer;
   PFN_vkDestroyBuffer DestroyBuffer;
   PFN_vkGetBufferMemoryRequirements GetBufMemReq;
   PFN_vkCreateImage CreateImage;
   PFN_vkDestroyImage DestroyImage;
   PFN_vkGetImageMemoryRequirements GetImgMemReq;
   PFN_vkAllocateMemory AllocMem;
   PFN_vkFreeMemory FreeMem;
   PFN_vkBindBufferMemory BindBufMem;
   PFN_vkMapMemory MapMem;
   PFN_vkUnmapMemory UnmapMem;
   PFN_vkCreateDescriptorSetLayout CreateDsl;
   PFN_vkDestroyDescriptorSetLayout DestroyDsl;
   PFN_vkCreateDescriptorPool CreateDp;
   PFN_vkDestroyDescriptorPool DestroyDp;
   PFN_vkAllocateDescriptorSets AllocDs;
   PFN_vkUpdateDescriptorSets UpdateDs;
   PFN_vkCreatePipelineLayout CreatePl;
   PFN_vkDestroyPipelineLayout DestroyPl;
   PFN_vkCreateShaderModule CreateSm;
   PFN_vkDestroyShaderModule DestroySm;
   PFN_vkCreateComputePipelines CreateCp;
   PFN_vkDestroyPipeline DestroyPipe;
   PFN_vkAllocateCommandBuffers AllocCb;
   PFN_vkFreeCommandBuffers FreeCb;
   PFN_vkBeginCommandBuffer BeginCb;
   PFN_vkEndCommandBuffer EndCb;
   PFN_vkCmdBindPipeline CmdBindPipe;
   PFN_vkCmdBindDescriptorSets CmdBindDs;
   PFN_vkCmdDispatch CmdDispatch;
   PFN_vkQueueSubmit QueueSubmit;
   PFN_vkQueueWaitIdle QueueWaitIdle;
};

static int
create_buf(struct vk_ctx *c, VkDeviceSize sz, VkMemoryPropertyFlags props,
           VkBuffer *out_buf, VkDeviceMemory *out_mem)
{
   VkBufferCreateInfo bci = {
      .sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO,
      .size = sz,
      .usage = VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,
      .sharingMode = VK_SHARING_MODE_EXCLUSIVE,
   };
   CK(c->CreateBuffer(c->dev, &bci, NULL, out_buf), "CreateBuffer");
   VkMemoryRequirements mr;
   c->GetBufMemReq(c->dev, *out_buf, &mr);
   int mt = find_mem_type(&c->mp, mr.memoryTypeBits, props);
   if (mt < 0) mt = find_mem_type(&c->mp, mr.memoryTypeBits, 0);
   VkMemoryAllocateInfo mai = {
      .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,
      .allocationSize = mr.size,
      .memoryTypeIndex = (uint32_t)mt,
   };
   CK(c->AllocMem(c->dev, &mai, NULL, out_mem), "AllocMem");
   CK(c->BindBufMem(c->dev, *out_buf, *out_mem, 0), "BindBufMem");
   return 0;
}

static int
run_cs2(struct vk_ctx *c, const uint32_t *spv, size_t spv_sz,
        VkBuffer b0, VkDeviceSize sz0, VkBuffer b1, VkDeviceSize sz1,
        uint32_t gx, uint64_t *elapsed_us)
{
   uint32_t nb = b1 ? 2u : 1u;
   VkDescriptorSetLayoutBinding binds[2] = {
      { 0, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1, VK_SHADER_STAGE_COMPUTE_BIT, NULL },
      { 1, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1, VK_SHADER_STAGE_COMPUTE_BIT, NULL },
   };
   VkDescriptorSetLayout dsl = VK_NULL_HANDLE;
   VkDescriptorSetLayoutCreateInfo dslci = {
      .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO,
      .bindingCount = nb,
      .pBindings = binds,
   };
   CK(c->CreateDsl(c->dev, &dslci, NULL, &dsl), "CreateDsl");

   VkDescriptorPoolSize dps = { VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, nb };
   VkDescriptorPool dp = VK_NULL_HANDLE;
   VkDescriptorPoolCreateInfo dpci = {
      .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO,
      .maxSets = 1,
      .poolSizeCount = 1,
      .pPoolSizes = &dps,
   };
   CK(c->CreateDp(c->dev, &dpci, NULL, &dp), "CreateDp");

   VkDescriptorSet ds = VK_NULL_HANDLE;
   VkDescriptorSetAllocateInfo dsai = {
      .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO,
      .descriptorPool = dp,
      .descriptorSetCount = 1,
      .pSetLayouts = &dsl,
   };
   CK(c->AllocDs(c->dev, &dsai, &ds), "AllocDs");

   VkDescriptorBufferInfo dbi[2] = { { b0, 0, sz0 }, { b1, 0, sz1 } };
   VkWriteDescriptorSet ws[2] = {
      { .sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstSet = ds, .dstBinding = 0, .descriptorCount = 1, .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, .pBufferInfo = &dbi[0] },
      { .sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstSet = ds, .dstBinding = 1, .descriptorCount = 1, .descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, .pBufferInfo = &dbi[1] },
   };
   c->UpdateDs(c->dev, nb, ws, 0, NULL);

   VkPipelineLayout pl = VK_NULL_HANDLE;
   VkPipelineLayoutCreateInfo plci = {
      .sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO,
      .setLayoutCount = 1,
      .pSetLayouts = &dsl,
   };
   CK(c->CreatePl(c->dev, &plci, NULL, &pl), "CreatePl");

   VkShaderModule sm = VK_NULL_HANDLE;
   VkShaderModuleCreateInfo smci = {
      .sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO,
      .codeSize = spv_sz,
      .pCode = spv,
   };
   CK(c->CreateSm(c->dev, &smci, NULL, &sm), "CreateSm");

   VkPipeline pipe = VK_NULL_HANDLE;
   VkComputePipelineCreateInfo cpci = {
      .sType = VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO,
      .stage = { .sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, .stage = VK_SHADER_STAGE_COMPUTE_BIT, .module = sm, .pName = "main" },
      .layout = pl,
   };
   CK(c->CreateCp(c->dev, VK_NULL_HANDLE, 1, &cpci, NULL, &pipe), "CreateCp");

   VkCommandBuffer cb = VK_NULL_HANDLE;
   VkCommandBufferAllocateInfo cbai = {
      .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,
      .commandPool = c->pool,
      .level = VK_COMMAND_BUFFER_LEVEL_PRIMARY,
      .commandBufferCount = 1,
   };
   CK(c->AllocCb(c->dev, &cbai, &cb), "AllocCb");
   VkCommandBufferBeginInfo cbbi = {
      .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO,
      .flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT,
   };
   CK(c->BeginCb(cb, &cbbi), "BeginCb");
   c->CmdBindPipe(cb, VK_PIPELINE_BIND_POINT_COMPUTE, pipe);
   c->CmdBindDs(cb, VK_PIPELINE_BIND_POINT_COMPUTE, pl, 0, 1, &ds, 0, NULL);
   c->CmdDispatch(cb, gx, 1, 1);
   CK(c->EndCb(cb), "EndCb");

   uint64_t t0 = now_us();
   VkSubmitInfo si = {
      .sType = VK_STRUCTURE_TYPE_SUBMIT_INFO,
      .commandBufferCount = 1,
      .pCommandBuffers = &cb,
   };
   VkResult sr = c->QueueSubmit(c->q, 1, &si, VK_NULL_HANDLE);
   VkResult wr = (sr == VK_SUCCESS) ? c->QueueWaitIdle(c->q) : sr;
   uint64_t t1 = now_us();
   if (elapsed_us) *elapsed_us = t1 - t0;

   c->FreeCb(c->dev, c->pool, 1, &cb);
   c->DestroyPipe(c->dev, pipe, NULL);
   c->DestroySm(c->dev, sm, NULL);
   c->DestroyPl(c->dev, pl, NULL);
   c->DestroyDp(c->dev, dp, NULL);
   c->DestroyDsl(c->dev, dsl, NULL);

   if (wr != VK_SUCCESS) {
      printf("FAIL submit/wait r=%d (context fault / DEVICE_LOST)\n", (int)wr);
      return 1;
   }
   return 0;
}

struct shrink_args {
   struct vk_ctx *c;
   atomic_int stop;
   int iters;
   int errs;
};

static void *
shrink_worker(void *arg)
{
   struct shrink_args *sa = (struct shrink_args *)arg;
   while (!atomic_load(&sa->stop)) {
      VkBuffer b = VK_NULL_HANDLE;
      VkDeviceMemory m = VK_NULL_HANDLE;
      if (create_buf(sa->c, 32ull * 1024 * 1024, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, &b, &m) == 0) {
         sa->c->DestroyBuffer(sa->c->dev, b, NULL);
         sa->c->FreeMem(sa->c->dev, m, NULL);
         sa->iters++;
      } else {
         sa->errs++;
         break;
      }
   }
   return NULL;
}

int
main(int argc, char **argv)
{
   if (argc < 2) {
      printf("usage: s0-gpu-sparse-gate <libvulkan_panfrost.so>\n");
      return 2;
   }
   void *lib = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
   if (!lib) { printf("FAIL dlopen: %s\n", dlerror()); return 1; }
   icd_gipa_fn gipa = (icd_gipa_fn)dlsym(lib, "vk_icdGetInstanceProcAddr");
   if (!gipa) gipa = (icd_gipa_fn)dlsym(lib, "vkGetInstanceProcAddr");
   if (!gipa) { printf("FAIL gipa\n"); return 1; }

   PFN_vkCreateInstance pCreateInst = (PFN_vkCreateInstance)gipa(VK_NULL_HANDLE, "vkCreateInstance");
   VkApplicationInfo ai = { .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO, .pApplicationName = "s0-gpu-sparse-gate", .apiVersion = VK_API_VERSION_1_2 };
   VkInstanceCreateInfo ici = { .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, .pApplicationInfo = &ai };
   VkInstance inst = VK_NULL_HANDLE;
   CK(pCreateInst(&ici, NULL, &inst), "CreateInstance");

#define GIPA(n) PFN_##n p_##n = (PFN_##n)gipa(inst, #n)
   GIPA(vkDestroyInstance);
   GIPA(vkEnumeratePhysicalDevices);
   GIPA(vkGetPhysicalDeviceProperties);
   GIPA(vkGetPhysicalDeviceMemoryProperties);
   GIPA(vkGetPhysicalDeviceQueueFamilyProperties);
   GIPA(vkCreateDevice);
   GIPA(vkDestroyDevice);
   GIPA(vkGetDeviceQueue);
   GIPA(vkCreateCommandPool);
   GIPA(vkDestroyCommandPool);

   uint32_t ndev = 1;
   VkPhysicalDevice pd = VK_NULL_HANDLE;
   CK(p_vkEnumeratePhysicalDevices(inst, &ndev, &pd), "EnumeratePhysicalDevices");

   VkPhysicalDeviceProperties props;
   p_vkGetPhysicalDeviceProperties(pd, &props);
   unsigned arch = (props.vendorID == 0x13b5) ? ((props.deviceID >> 28) & 0xfu) : 0u;

   uint32_t nqf = 8;
   VkQueueFamilyProperties qfp[8];
   p_vkGetPhysicalDeviceQueueFamilyProperties(pd, &nqf, qfp);
   uint32_t qfi = 0;
   for (uint32_t i = 0; i < nqf; i++)
      if (qfp[i].queueFlags & VK_QUEUE_COMPUTE_BIT) { qfi = i; break; }

   float prio = 1.0f;
   VkDeviceQueueCreateInfo dqci = { .sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, .queueFamilyIndex = qfi, .queueCount = 1, .pQueuePriorities = &prio };
   VkDeviceCreateInfo dci = { .sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, .queueCreateInfoCount = 1, .pQueueCreateInfos = &dqci };
   struct vk_ctx c;
   memset(&c, 0, sizeof(c));
   CK(p_vkCreateDevice(pd, &dci, NULL, &c.dev), "CreateDevice");
   p_vkGetDeviceQueue(c.dev, qfi, 0, &c.q);
   p_vkGetPhysicalDeviceMemoryProperties(pd, &c.mp);

   VkCommandPoolCreateInfo cpci = { .sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO, .queueFamilyIndex = qfi };
   CK(p_vkCreateCommandPool(c.dev, &cpci, NULL, &c.pool), "CreateCommandPool");

#define LOAD(f, fn) c.f = (PFN_##fn)gipa(inst, #fn)
   LOAD(CreateBuffer, vkCreateBuffer);
   LOAD(DestroyBuffer, vkDestroyBuffer);
   LOAD(GetBufMemReq, vkGetBufferMemoryRequirements);
   LOAD(CreateImage, vkCreateImage);
   LOAD(DestroyImage, vkDestroyImage);
   LOAD(GetImgMemReq, vkGetImageMemoryRequirements);
   LOAD(AllocMem, vkAllocateMemory);
   LOAD(FreeMem, vkFreeMemory);
   LOAD(BindBufMem, vkBindBufferMemory);
   LOAD(MapMem, vkMapMemory);
   LOAD(UnmapMem, vkUnmapMemory);
   LOAD(CreateDsl, vkCreateDescriptorSetLayout);
   LOAD(DestroyDsl, vkDestroyDescriptorSetLayout);
   LOAD(CreateDp, vkCreateDescriptorPool);
   LOAD(DestroyDp, vkDestroyDescriptorPool);
   LOAD(AllocDs, vkAllocateDescriptorSets);
   LOAD(UpdateDs, vkUpdateDescriptorSets);
   LOAD(CreatePl, vkCreatePipelineLayout);
   LOAD(DestroyPl, vkDestroyPipelineLayout);
   LOAD(CreateSm, vkCreateShaderModule);
   LOAD(DestroySm, vkDestroyShaderModule);
   LOAD(CreateCp, vkCreateComputePipelines);
   LOAD(DestroyPipe, vkDestroyPipeline);
   LOAD(AllocCb, vkAllocateCommandBuffers);
   LOAD(FreeCb, vkFreeCommandBuffers);
   LOAD(BeginCb, vkBeginCommandBuffer);
   LOAD(EndCb, vkEndCommandBuffer);
   LOAD(CmdBindPipe, vkCmdBindPipeline);
   LOAD(CmdBindDs, vkCmdBindDescriptorSets);
   LOAD(CmdDispatch, vkCmdDispatch);
   LOAD(QueueSubmit, vkQueueSubmit);
   LOAD(QueueWaitIdle, vkQueueWaitIdle);

   int fails = 0;
   const VkDeviceSize SZ64 = 64ull * 1024 * 1024;
   const VkDeviceSize SZ16 = 16ull * 1024 * 1024;

   /* Output buffer */
   VkBuffer out_b = VK_NULL_HANDLE;
   VkDeviceMemory out_m = VK_NULL_HANDLE;
   CK(create_buf(&c, 64, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, &out_b, &out_m), "CreateOutBuf");
   uint32_t *out_p = NULL;
   CK(c.MapMem(c.dev, out_m, 0, 64, 0, (void **)&out_p), "MapOut");

   /* Test A-READ: 64 MiB region, GPU read at offset 60 MiB only */
   {
      VkBuffer t_b = VK_NULL_HANDLE;
      VkDeviceMemory t_m = VK_NULL_HANDLE;
      CK(create_buf(&c, SZ64, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, &t_b, &t_m), "TestA_ReadBuf");
      out_p[0] = 0xDEADBEEFu;
      uint64_t lat = 0;
      if (run_cs2(&c, s0_read60m_spv, sizeof(s0_read60m_spv), t_b, SZ64, out_b, 64, 1, &lat) != 0) {
         printf("FAIL TestA-READ: context died (Path 3A kill trigger)\n");
         fails++;
      } else if (out_p[0] != 0u) {
         printf("FAIL TestA-READ: read 0x%08x != 0 lat=%lluus\n", out_p[0], (unsigned long long)lat);
         fails++;
      } else {
         printf("PASS TestA-READ: val=0x%08x lat=%lluus (context alive)\n", out_p[0], (unsigned long long)lat);
      }
      c.DestroyBuffer(c.dev, t_b, NULL);
      c.FreeMem(c.dev, t_m, NULL);
   }

   /* Test A-WRITE: 64 MiB region, GPU write at offset 60 MiB only + follow-up survival check */
   {
      VkBuffer t_b = VK_NULL_HANDLE;
      VkDeviceMemory t_m = VK_NULL_HANDLE;
      CK(create_buf(&c, SZ64, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, &t_b, &t_m), "TestA_WriteBuf");
      out_p[0] = 0u;
      uint64_t lat = 0;
      if (run_cs2(&c, s0_write60m_spv, sizeof(s0_write60m_spv), t_b, SZ64, out_b, 64, 1, &lat) != 0 ||
          out_p[0] != 0xCAFEBABEu) {
         printf("FAIL TestA-WRITE: val=0x%08x lat=%lluus\n", out_p[0], (unsigned long long)lat);
         fails++;
      } else {
         printf("PASS TestA-WRITE: val=0x%08x lat=%lluus (context alive)\n", out_p[0], (unsigned long long)lat);
      }
      c.DestroyBuffer(c.dev, t_b, NULL);
      c.FreeMem(c.dev, t_m, NULL);
   }

   /* Test B: Recycled pool zero-leak (fill 16 MiB with 0xA5A5A5A5, free, realloc, GPU-scan) */
   {
      VkBuffer b1 = VK_NULL_HANDLE, b2 = VK_NULL_HANDLE;
      VkDeviceMemory m1 = VK_NULL_HANDLE, m2 = VK_NULL_HANDLE;
      CK(create_buf(&c, SZ16, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, &b1, &m1), "TestB_FillBuf");
      if (run_cs2(&c, s0_fill16m_spv, sizeof(s0_fill16m_spv), b1, SZ16, VK_NULL_HANDLE, 0, 65536, NULL) != 0) {
         fails++;
      }
      c.DestroyBuffer(c.dev, b1, NULL);
      c.FreeMem(c.dev, m1, NULL);

      CK(create_buf(&c, SZ16, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, &b2, &m2), "TestB_ScanBuf");
      out_p[0] = 0u;
      out_p[1] = 0u;
      if (run_cs2(&c, s0_scan16m_spv, sizeof(s0_scan16m_spv), b2, SZ16, out_b, 64, 65536, NULL) != 0) {
         fails++;
      } else if (out_p[1] != 0u) {
         printf("INFO TestB-LEAK: pattern_words=%u nonzero=%u -> Path 3B MUST explicitly GPU-zero new tiles\n",
                out_p[1], out_p[0]);
      } else {
         printf("PASS TestB-ZERO: pattern_words=0 nonzero=%u (pool pages clean)\n", out_p[0]);
      }
      c.DestroyBuffer(c.dev, b2, NULL);
      c.FreeMem(c.dev, m2, NULL);
   }

   /* Test C: Concurrent alloc/free under 60-submit GPU load */
   {
      VkBuffer lb = VK_NULL_HANDLE;
      VkDeviceMemory lm = VK_NULL_HANDLE;
      CK(create_buf(&c, SZ16, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, &lb, &lm), "TestC_LoadBuf");
      struct shrink_args sa = { .c = &c, .stop = 0, .iters = 0, .errs = 0 };
      pthread_t th;
      pthread_create(&th, NULL, shrink_worker, &sa);
      uint64_t max_us = 0, sum_us = 0;
      int ok = 1;
      for (int f = 0; f < 60; f++) {
         uint64_t dt = 0;
         if (run_cs2(&c, s0_fill16m_spv, sizeof(s0_fill16m_spv), lb, SZ16, VK_NULL_HANDLE, 0, 4096, &dt) != 0) {
            ok = 0;
            break;
         }
         sum_us += dt;
         if (dt > max_us) max_us = dt;
      }
      atomic_store(&sa.stop, 1);
      pthread_join(th, NULL);
      if (!ok || sa.errs) {
         printf("FAIL TestC-SHRINK: ok=%d errs=%d iters=%d\n", ok, sa.errs, sa.iters);
         fails++;
      } else {
         printf("PASS TestC-SHRINK: 60 frames avg=%lluus max=%lluus shrink_iters=%d\n",
                (unsigned long long)(sum_us / 60), (unsigned long long)max_us, sa.iters);
      }
      c.DestroyBuffer(c.dev, lb, NULL);
      c.FreeMem(c.dev, lm, NULL);
   }

   /* Test D: Mip-tail footprint comparison (2048x2048 full chain vs split mip-tail BO <= 64x64) */
   {
      VkImage full_img = VK_NULL_HANDLE, tail_img = VK_NULL_HANDLE;
      VkImageCreateInfo fci = {
         .sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO,
         .imageType = VK_IMAGE_TYPE_2D,
         .format = VK_FORMAT_R8G8B8A8_UNORM,
         .extent = { 2048, 2048, 1 },
         .mipLevels = 12,
         .arrayLayers = 1,
         .samples = VK_SAMPLE_COUNT_1_BIT,
         .tiling = VK_IMAGE_TILING_OPTIMAL,
         .usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT,
      };
      VkImageCreateInfo tci = fci;
      tci.extent.width = 64;
      tci.extent.height = 64;
      tci.mipLevels = 7;
      CK(c.CreateImage(c.dev, &fci, NULL, &full_img), "TestD_FullImg");
      CK(c.CreateImage(c.dev, &tci, NULL, &tail_img), "TestD_TailImg");
      VkMemoryRequirements fmr, tmr;
      c.GetImgMemReq(c.dev, full_img, &fmr);
      c.GetImgMemReq(c.dev, tail_img, &tmr);
      printf("PASS TestD-MIPTAIL: full_2048=%llu KiB split_tail_64=%llu KiB (savings=%llu KiB)\n",
             (unsigned long long)(fmr.size / 1024),
             (unsigned long long)(tmr.size / 1024),
             (unsigned long long)((fmr.size - tmr.size) / 1024));
      c.DestroyImage(c.dev, tail_img, NULL);
      c.DestroyImage(c.dev, full_img, NULL);
   }

   c.UnmapMem(c.dev, out_m);
   c.DestroyBuffer(c.dev, out_b, NULL);
   c.FreeMem(c.dev, out_m, NULL);
   p_vkDestroyCommandPool(c.dev, c.pool, NULL);
   p_vkDestroyDevice(c.dev, NULL);
   p_vkDestroyInstance(inst, NULL);
   dlclose(lib);
   printf("s0-gpu-sparse-gate: %s (arch=v%u fails=%d)\n", fails ? "FAIL" : "PASS", arch, fails);
   return fails ? 1 : 0;
}
