/* Producer process, started like PanPlay starts Wine: exec from the app's data directory, PanVK loaded by path.
 * Draws the test pattern into a normal image, as DXVK would, and per frame either blits it into a linear AHardwareBuffer
 * of the app, imported as a plain dma-buf (cpuwait, fence), or reads it back and copies it to shared memory (copy, copyu).
 *
 *   ahbchild probe                    report whether gralloc works in this process, then exit
 *   ahbchild <driver.so> <socket>     run one test, set up by the app through the socket
 */
#define VK_NO_PROTOTYPES
#include "common.h"
#include <android/hardware_buffer.h>
#include <dlfcn.h>
#include <errno.h>
#include <poll.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/mman.h>
#include <sys/un.h>
#include <vulkan/vulkan.h>

#define LOG(...) (printf("child: " __VA_ARGS__), printf("\n"), fflush(stdout))
#define DIE(code, ...) do { LOG("FAIL " __VA_ARGS__); exit(code); } while (0)
#define VK(call) do { VkResult r_ = (call); if (r_ != VK_SUCCESS) DIE(EXIT_RUNTIME, "%s = %d", #call, r_); } while (0)

#define INSTANCE_FNS(X) X(EnumeratePhysicalDevices) X(GetPhysicalDeviceProperties2) X(GetPhysicalDeviceMemoryProperties) \
   X(GetPhysicalDeviceFormatProperties2) X(GetPhysicalDeviceQueueFamilyProperties) X(EnumerateDeviceExtensionProperties) \
   X(GetPhysicalDeviceExternalFenceProperties) X(CreateDevice) X(GetDeviceProcAddr)
#define DEVICE_FNS(X) X(GetDeviceQueue) X(CreateImage) X(GetImageMemoryRequirements) X(CreateBuffer) \
   X(GetBufferMemoryRequirements) X(AllocateMemory) X(BindImageMemory) X(BindBufferMemory) X(MapMemory) X(InvalidateMappedMemoryRanges) \
   X(CreateImageView) X(CreateCommandPool) X(AllocateCommandBuffers) X(BeginCommandBuffer) X(EndCommandBuffer) \
   X(CmdPipelineBarrier) X(CmdBeginRendering) X(CmdEndRendering) X(CmdClearAttachments) X(CmdBlitImage) \
   X(CmdCopyImageToBuffer) X(QueueSubmit) X(CreateFence) X(ResetFences) X(WaitForFences) X(GetFenceFdKHR) \
   X(GetMemoryFdPropertiesKHR) X(DeviceWaitIdle)
#define DECL(n) static PFN_vk##n vk##n;
INSTANCE_FNS(DECL) DEVICE_FNS(DECL)

static VkPhysicalDevice phys;
static VkDevice dev;
static VkQueue queue;
static VkPhysicalDeviceMemoryProperties mem;
static struct hello cfg;

static uint32_t memory_type(uint32_t bits, VkMemoryPropertyFlags want)
{
   for (uint32_t i = 0; i < mem.memoryTypeCount; i++)
      if ((bits >> i & 1) && (mem.memoryTypes[i].propertyFlags & want) == want) return i;
   DIE(EXIT_SETUP, "no memory type in 0x%x with flags 0x%x", bits, want);
}

static VkDeviceMemory allocate(VkMemoryRequirements req, VkMemoryPropertyFlags want, uint32_t *type)
{
   VkMemoryAllocateInfo ai = { .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .allocationSize = req.size,
                               .memoryTypeIndex = memory_type(req.memoryTypeBits, want) };
   VkDeviceMemory m;
   VK(vkAllocateMemory(dev, &ai, NULL, &m));
   if (type) *type = ai.memoryTypeIndex;
   return m;
}

static VkImageCreateInfo image_info(VkFormat f, VkImageUsageFlags usage)
{
   return (VkImageCreateInfo){ .sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, .imageType = VK_IMAGE_TYPE_2D, .format = f,
      .extent = { cfg.w, cfg.h, 1 }, .mipLevels = 1, .arrayLayers = 1, .samples = VK_SAMPLE_COUNT_1_BIT,
      .tiling = VK_IMAGE_TILING_OPTIMAL, .usage = usage };
}

static VkImage local_image(VkFormat f, VkImageUsageFlags usage)
{
   VkImageCreateInfo ci = image_info(f, usage);
   VkImage img;
   VkMemoryRequirements req;
   VK(vkCreateImage(dev, &ci, NULL, &img));
   vkGetImageMemoryRequirements(dev, img, &req);
   VK(vkBindImageMemory(dev, img, allocate(req, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, NULL), 0));
   return img;
}

/* Imports a dma-buf for an image or a buffer. The fd stays with the caller. */
static VkResult import(int fd, VkMemoryRequirements req, VkImage img, VkBuffer buf, VkDeviceMemory *out)
{
   VkMemoryFdPropertiesKHR fp = { .sType = VK_STRUCTURE_TYPE_MEMORY_FD_PROPERTIES_KHR };
   VkResult r = vkGetMemoryFdPropertiesKHR(dev, VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT, fd, &fp);
   if (r != VK_SUCCESS) { LOG("vkGetMemoryFdPropertiesKHR = %d", r); return r; }
   const off_t size = lseek(fd, 0, SEEK_END);
   const uint32_t bits = fp.memoryTypeBits & req.memoryTypeBits;
   if (!bits || size < (off_t)req.size) {
      LOG("import refused: memory types fd=0x%x object=0x%x, dma-buf %lld bytes, needed %llu", fp.memoryTypeBits,
          req.memoryTypeBits, (long long)size, (unsigned long long)req.size);
      return VK_ERROR_INVALID_EXTERNAL_HANDLE;
   }
   VkMemoryDedicatedAllocateInfo ded = { .sType = VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO, .image = img, .buffer = buf };
   VkImportMemoryFdInfoKHR imp = { .sType = VK_STRUCTURE_TYPE_IMPORT_MEMORY_FD_INFO_KHR, .pNext = &ded,
      .handleType = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT, .fd = dup(fd) };
   VkMemoryAllocateInfo ai = { .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .pNext = &imp,
      .allocationSize = (VkDeviceSize)size, .memoryTypeIndex = (uint32_t)__builtin_ctz(bits) };
   r = vkAllocateMemory(dev, &ai, NULL, out);
   if (r != VK_SUCCESS) { LOG("vkAllocateMemory(dma-buf import) = %d", r); close(imp.fd); }
   return r;
}

static VkResult import_image(int fd, VkImage *img)
{
   VkSubresourceLayout layout = { .rowPitch = cfg.stride * 4ull };
   VkImageDrmFormatModifierExplicitCreateInfoEXT mod = { .sType = VK_STRUCTURE_TYPE_IMAGE_DRM_FORMAT_MODIFIER_EXPLICIT_CREATE_INFO_EXT,
      .drmFormatModifier = 0 /* DRM_FORMAT_MOD_LINEAR */, .drmFormatModifierPlaneCount = 1, .pPlaneLayouts = &layout };
   VkExternalMemoryImageCreateInfo ext = { .sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO, .pNext = &mod,
      .handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT };
   VkImageCreateInfo ci = image_info(VK_FORMAT_R8G8B8A8_UNORM, VK_IMAGE_USAGE_TRANSFER_DST_BIT);
   ci.pNext = &ext;
   ci.tiling = VK_IMAGE_TILING_DRM_FORMAT_MODIFIER_EXT;
   VkResult r = vkCreateImage(dev, &ci, NULL, img);
   if (r != VK_SUCCESS) { LOG("vkCreateImage(linear modifier, pitch %u) = %d", cfg.stride * 4, r); return r; }
   VkMemoryRequirements req;
   VkDeviceMemory m;
   vkGetImageMemoryRequirements(dev, *img, &req);
   r = import(fd, req, *img, VK_NULL_HANDLE, &m);
   return r == VK_SUCCESS ? vkBindImageMemory(dev, *img, m, 0) : r;
}

static VkBuffer make_buffer(VkDeviceSize size, const void *next, VkMemoryRequirements *req)
{
   VkBufferCreateInfo ci = { .sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, .pNext = next, .size = size,
                             .usage = VK_BUFFER_USAGE_TRANSFER_DST_BIT };
   VkBuffer b;
   VK(vkCreateBuffer(dev, &ci, NULL, &b));
   vkGetBufferMemoryRequirements(dev, b, req);
   return b;
}

static VkResult import_buffer(int fd, VkBuffer *buf)
{
   VkExternalMemoryBufferCreateInfo ext = { .sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_BUFFER_CREATE_INFO,
      .handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT };
   VkMemoryRequirements req;
   VkDeviceMemory m;
   *buf = make_buffer(cfg.stride * 4ull * cfg.h, &ext, &req);
   VkResult r = import(fd, req, VK_NULL_HANDLE, *buf, &m);
   return r == VK_SUCCESS ? vkBindBufferMemory(dev, *buf, m, 0) : r;
}

static bool linear_can_blit(void)
{
   VkDrmFormatModifierPropertiesEXT p[64];
   VkDrmFormatModifierPropertiesListEXT l = { .sType = VK_STRUCTURE_TYPE_DRM_FORMAT_MODIFIER_PROPERTIES_LIST_EXT,
      .drmFormatModifierCount = 64, .pDrmFormatModifierProperties = p };
   VkFormatProperties2 fp = { .sType = VK_STRUCTURE_TYPE_FORMAT_PROPERTIES_2, .pNext = &l };
   vkGetPhysicalDeviceFormatProperties2(phys, VK_FORMAT_R8G8B8A8_UNORM, &fp);
   for (uint32_t i = 0; i < l.drmFormatModifierCount; i++)
      if (p[i].drmFormatModifier == 0) {
         LOG("RGBA8 linear modifier features 0x%x", p[i].drmFormatModifierTilingFeatures);
         return p[i].drmFormatModifierTilingFeatures & VK_FORMAT_FEATURE_BLIT_DST_BIT;
      }
   LOG("RGBA8 has no linear modifier");
   return false;
}

static void open_vulkan(const char *driver)
{
   void *h = dlopen(driver, RTLD_NOW | RTLD_LOCAL);
   if (!h) DIE(EXIT_SETUP, "dlopen: %s", dlerror());
   PFN_vkGetInstanceProcAddr gipa = (PFN_vkGetInstanceProcAddr)dlsym(h, "vk_icdGetInstanceProcAddr");
   VkResult (*negotiate)(uint32_t *) = (VkResult (*)(uint32_t *))dlsym(h, "vk_icdNegotiateLoaderICDInterfaceVersion");
   if (!gipa) DIE(EXIT_SETUP, "%s has no vk_icdGetInstanceProcAddr", driver);
   uint32_t v = 5;
   if (negotiate) VK(negotiate(&v));

   VkApplicationInfo app = { .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO, .pApplicationName = "ahbpresent", .apiVersion = VK_API_VERSION_1_3 };
   VkInstanceCreateInfo ici = { .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, .pApplicationInfo = &app };
   VkInstance inst;
   PFN_vkCreateInstance create = (PFN_vkCreateInstance)gipa(NULL, "vkCreateInstance");
   if (!create) DIE(EXIT_SETUP, "no vkCreateInstance");
   VK(create(&ici, NULL, &inst));
#define LOAD_I(n) if (!(vk##n = (PFN_vk##n)gipa(inst, "vk" #n))) DIE(EXIT_SETUP, "no vk" #n);
   INSTANCE_FNS(LOAD_I)

   uint32_t n = 1;
   VkResult r = vkEnumeratePhysicalDevices(inst, &n, &phys);
   if (n < 1 || (r != VK_SUCCESS && r != VK_INCOMPLETE)) DIE(EXIT_SETUP, "no Vulkan device (%d)", r);
   VkPhysicalDeviceDriverProperties dp = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES };
   VkPhysicalDeviceProperties2 pp = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2, .pNext = &dp };
   vkGetPhysicalDeviceProperties2(phys, &pp);
   LOG("device %s, %s, %s", pp.properties.deviceName, dp.driverName, dp.driverInfo);
   vkGetPhysicalDeviceMemoryProperties(phys, &mem);

   static const char *const ext[] = { VK_KHR_EXTERNAL_MEMORY_FD_EXTENSION_NAME, VK_EXT_EXTERNAL_MEMORY_DMA_BUF_EXTENSION_NAME,
      VK_EXT_IMAGE_DRM_FORMAT_MODIFIER_EXTENSION_NAME, VK_KHR_EXTERNAL_FENCE_FD_EXTENSION_NAME, VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME };
   const uint32_t next = sizeof(ext) / sizeof(ext[0]);
   uint32_t count = 0;
   VK(vkEnumerateDeviceExtensionProperties(phys, NULL, &count, NULL));
   VkExtensionProperties *have = calloc(count, sizeof(*have));
   VK(vkEnumerateDeviceExtensionProperties(phys, NULL, &count, have));
   for (uint32_t i = 0, j; i < next; i++) {
      for (j = 0; j < count && strcmp(have[j].extensionName, ext[i]); j++) {}
      if (j == count) DIE(EXIT_UNSUPPORTED, "driver lacks %s", ext[i]);
   }
   free(have);

   VkQueueFamilyProperties qf;
   n = 1;
   vkGetPhysicalDeviceQueueFamilyProperties(phys, &n, &qf);
   if (n < 1 || !(qf.queueFlags & VK_QUEUE_GRAPHICS_BIT)) DIE(EXIT_SETUP, "queue family 0 has no graphics");
   const float prio = 1;
   VkDeviceQueueCreateInfo qi = { .sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, .queueCount = 1, .pQueuePriorities = &prio };
   VkPhysicalDeviceDynamicRenderingFeatures dyn = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DYNAMIC_RENDERING_FEATURES, .dynamicRendering = VK_TRUE };
   VkDeviceCreateInfo di = { .sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, .pNext = &dyn, .queueCreateInfoCount = 1,
      .pQueueCreateInfos = &qi, .enabledExtensionCount = next, .ppEnabledExtensionNames = ext };
   VK(vkCreateDevice(phys, &di, NULL, &dev));
#define LOAD_D(n) if (!(vk##n = (PFN_vk##n)vkGetDeviceProcAddr(dev, "vk" #n))) DIE(EXIT_SETUP, "no vk" #n);
   DEVICE_FNS(LOAD_D)
   vkGetDeviceQueue(dev, 0, 0, &queue);
}

static void image_barrier(VkCommandBuffer cb, VkImage img, VkImageLayout from, VkImageLayout to, VkAccessFlags src, VkAccessFlags dst, bool release)
{
   VkImageMemoryBarrier b = { .sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER, .srcAccessMask = src, .dstAccessMask = dst,
      .oldLayout = from, .newLayout = to, .srcQueueFamilyIndex = release ? 0 : VK_QUEUE_FAMILY_IGNORED,
      .dstQueueFamilyIndex = release ? VK_QUEUE_FAMILY_FOREIGN_EXT : VK_QUEUE_FAMILY_IGNORED, .image = img,
      .subresourceRange = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 } };
   vkCmdPipelineBarrier(cb, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, NULL, 0, NULL, 1, &b);
}

static void draw_pattern(VkCommandBuffer cb, VkImageView view, uint32_t seq)
{
   struct rect r[MAX_RECTS];
   const int n = pattern(seq, cfg.w, cfg.h, r);
#define COLOR(c) { .float32 = { (c)[0] / 255.f, (c)[1] / 255.f, (c)[2] / 255.f, (c)[3] / 255.f } }
   VkRenderingAttachmentInfo at = { .sType = VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO, .imageView = view,
      .imageLayout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, .loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR,
      .storeOp = VK_ATTACHMENT_STORE_OP_STORE, .clearValue.color = COLOR(r[0].c) };
   VkRenderingInfo ri = { .sType = VK_STRUCTURE_TYPE_RENDERING_INFO, .renderArea.extent = { cfg.w, cfg.h }, .layerCount = 1,
      .colorAttachmentCount = 1, .pColorAttachments = &at };
   vkCmdBeginRendering(cb, &ri);
   for (int i = 1; i < n; i++) {
      VkClearAttachment ca = { .aspectMask = VK_IMAGE_ASPECT_COLOR_BIT, .clearValue.color = COLOR(r[i].c) };
      VkClearRect cr = { .rect = { { (int32_t)r[i].x, (int32_t)r[i].y }, { r[i].w, r[i].h } }, .layerCount = 1 };
      vkCmdClearAttachments(cb, 1, &ca, 1, &cr);
   }
   vkCmdEndRendering(cb);
}

/* Is gralloc usable here at all? The test does not need it (the app allocates), a real port might want to know. */
static int probe(void)
{
   AHardwareBuffer_Desc d = { .width = 256, .height = 64, .layers = 1, .format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM,
      .usage = AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN | AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN | AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE };
   AHardwareBuffer *b = NULL;
   void *p = NULL;
   int r = AHardwareBuffer_allocate(&d, &b);
   LOG("gralloc allocate in this process: %d", r);
   if (r || !b) return 1;
   r = AHardwareBuffer_lock(b, AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN, -1, NULL, &p);
   LOG("gralloc lock in this process: %d", r);
   if (!r) AHardwareBuffer_unlock(b, NULL);
   AHardwareBuffer_release(b);
   return r ? 1 : 0;
}

static int wait_fence(int *fd)
{
   struct pollfd p = { .fd = *fd, .events = POLLIN };
   int r = 1;
   if (*fd >= 0) {
      while ((r = poll(&p, 1, 2000)) < 0 && errno == EINTR) {}
      close(*fd);
      *fd = -1;
   }
   return r == 1 ? 0 : -1;
}

int main(int argc, char **argv)
{
   if (argc == 2 && !strcmp(argv[1], "probe")) return probe();
   if (argc != 3) DIE(EXIT_SETUP, "usage: %s <driver.so> <socket> | probe", argv[0]);

   struct sockaddr_un sa = { .sun_family = AF_UNIX };
   if (strlen(argv[2]) >= sizeof(sa.sun_path)) DIE(EXIT_SETUP, "socket path too long");
   strcpy(sa.sun_path, argv[2]);
   const int sock = socket(AF_UNIX, SOCK_SEQPACKET | SOCK_CLOEXEC, 0);
   if (sock < 0 || connect(sock, (struct sockaddr *)&sa, sizeof(sa))) DIE(EXIT_SETUP, "connect: %s", strerror(errno));
   int fds[NBUF], nfds;
   if (recv_fds(sock, &cfg, sizeof(cfg), fds, &nfds, 0) != sizeof(cfg) || nfds != (cfg.mode >= MODE_COPY ? 1 : NBUF))
      DIE(EXIT_SETUP, "bad setup message (%d fds)", nfds);

   open_vulkan(argv[1]);
   if (cfg.mode == MODE_FENCE) {
      VkPhysicalDeviceExternalFenceInfo fi = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_EXTERNAL_FENCE_INFO,
         .handleType = VK_EXTERNAL_FENCE_HANDLE_TYPE_SYNC_FD_BIT };
      VkExternalFenceProperties fp = { .sType = VK_STRUCTURE_TYPE_EXTERNAL_FENCE_PROPERTIES };
      vkGetPhysicalDeviceExternalFenceProperties(phys, &fi, &fp);
      if (!(fp.externalFenceFeatures & VK_EXTERNAL_FENCE_FEATURE_EXPORTABLE_BIT)) DIE(EXIT_UNSUPPORTED, "the driver cannot export sync_fd fences");
   }

   /* Where a finished frame goes: a linear image, a linear buffer (fallback) or a readback buffer (copy mode). */
   VkImage timg[NBUF] = {0};
   VkBuffer tbuf[NBUF] = {0};
   uint8_t *map[NBUF] = {0}, *shm = NULL;
   VkDeviceMemory readback[NBUF];
   bool coherent = true;
   const size_t frame_bytes = cfg.w * 4ull * cfg.h;
   uint32_t row = cfg.stride;
   bool to_image = false;
   if (cfg.mode >= MODE_COPY) {
      row = cfg.w;
      shm = mmap(NULL, frame_bytes * NBUF, PROT_READ | PROT_WRITE, MAP_SHARED, fds[0], 0);
      if (shm == MAP_FAILED) DIE(EXIT_SETUP, "mmap shared memory: %s", strerror(errno));
      for (int i = 0; i < NBUF; i++) {
         VkMemoryRequirements req;
         uint32_t type;
         tbuf[i] = make_buffer(frame_bytes, NULL, &req);
         /* PanVK measures both kinds at run time and keeps one, so there is a mode for each. */
         readback[i] = allocate(req, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT |
            (cfg.mode == MODE_COPY ? VK_MEMORY_PROPERTY_HOST_CACHED_BIT : VK_MEMORY_PROPERTY_HOST_COHERENT_BIT), &type);
         coherent = mem.memoryTypes[type].propertyFlags & VK_MEMORY_PROPERTY_HOST_COHERENT_BIT;
         VK(vkBindBufferMemory(dev, tbuf[i], readback[i], 0));
         VK(vkMapMemory(dev, readback[i], 0, VK_WHOLE_SIZE, 0, (void **)&map[i]));
         if (!i) LOG("readback memory flags 0x%x (8 = CPU cached)", mem.memoryTypes[type].propertyFlags);
      }
   } else {
      if (cfg.target != TARGET_BUFFER) {
         to_image = linear_can_blit();
         for (int i = 0; to_image && i < NBUF; i++) to_image = import_image(fds[i], &timg[i]) == VK_SUCCESS;
         if (!to_image && cfg.target == TARGET_IMAGE) DIE(EXIT_UNSUPPORTED, "dma-buf import as a linear image");
      }
      for (int i = 0; !to_image && i < NBUF; i++)
         if (import_buffer(fds[i], &tbuf[i]) != VK_SUCCESS) DIE(EXIT_UNSUPPORTED, "dma-buf import as a buffer");
      LOG("target: %s", to_image ? "dma-buf as linear image (blit BGRA to RGBA)" : "dma-buf as buffer (copy, RGBA)");
   }

   /* BGRA like DXVK's back buffer when the last step is a blit; a buffer copy cannot convert, so RGBA there. */
   const VkFormat fmt = to_image ? VK_FORMAT_B8G8R8A8_UNORM : VK_FORMAT_R8G8B8A8_UNORM;
   VkImage src = local_image(fmt, VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT);
   VkImage scratch = local_image(fmt, VK_IMAGE_USAGE_TRANSFER_DST_BIT);
   VkImageViewCreateInfo vi = { .sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO, .image = src, .viewType = VK_IMAGE_VIEW_TYPE_2D,
      .format = fmt, .subresourceRange = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 } };
   VkImageView view;
   VK(vkCreateImageView(dev, &vi, NULL, &view));

   VkCommandPoolCreateInfo pi = { .sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO, .flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT };
   VkCommandPool pool;
   VK(vkCreateCommandPool(dev, &pi, NULL, &pool));
   VkCommandBufferAllocateInfo ca = { .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, .commandPool = pool,
      .level = VK_COMMAND_BUFFER_LEVEL_PRIMARY, .commandBufferCount = NBUF };
   VkCommandBuffer cbs[NBUF];
   VK(vkAllocateCommandBuffers(dev, &ca, cbs));
   VkExportFenceCreateInfo ef = { .sType = VK_STRUCTURE_TYPE_EXPORT_FENCE_CREATE_INFO, .handleTypes = VK_EXTERNAL_FENCE_HANDLE_TYPE_SYNC_FD_BIT };
   VkFenceCreateInfo fci = { .sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO, .pNext = cfg.mode == MODE_FENCE ? &ef : NULL };
   VkFence fence[NBUF];
   for (int i = 0; i < NBUF; i++) VK(vkCreateFence(dev, &fci, NULL, &fence[i]));

   bool busy[NBUF] = {0};
   int release_fd[NBUF], gpu_fd[NBUF];
   for (int i = 0; i < NBUF; i++) release_fd[i] = gpu_fd[i] = -1;
   const VkImageSubresourceLayers layer = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 };
   const VkOffset3D end = { (int32_t)cfg.w, (int32_t)cfg.h, 1 };
   const VkImageBlit blit = { .srcSubresource = layer, .srcOffsets = { {0}, end }, .dstSubresource = layer, .dstOffsets = { {0}, end } };
   const VkBufferImageCopy copy = { .bufferRowLength = row, .imageSubresource = layer, .imageExtent = { cfg.w, cfg.h, 1 } };

   const int64_t period = 1000000000ll / cfg.fps;
   int64_t due = now_ns();
   uint32_t late = 0, slot = 0;
   for (uint32_t seq = 0; seq < cfg.frames; seq++, due += period) {
      const struct timespec ts = { due / 1000000000, due % 1000000000 };
      while (clock_nanosleep(CLOCK_MONOTONIC, TIMER_ABSTIME, &ts, NULL) == EINTR) {}

      /* Take back what the screen has let go; block only while the next slot is still in use. */
      for (;;) {
         struct release_msg rel;
         int f[NBUF], n;
         const ssize_t r = recv_fds(sock, &rel, sizeof(rel), f, &n, busy[slot] ? 0 : MSG_DONTWAIT);
         if (r < 0 && errno == EINTR) continue;
         if (r < 0 && errno == EAGAIN) break;
         if (r != sizeof(rel) || rel.slot >= NBUF) DIE(EXIT_RUNTIME, "the app closed the socket at frame %u", seq);
         busy[rel.slot] = false;
         release_fd[rel.slot] = n ? f[0] : -1;
      }
      if (wait_fence(&release_fd[slot]) || wait_fence(&gpu_fd[slot])) DIE(EXIT_RUNTIME, "slot %u fence did not signal in 2 s", slot);
      struct frame_msg msg = { .seq = seq, .slot = slot, .start = now_ns() };
      if (msg.start - due > period) { late++; due = msg.start; }

      VkCommandBuffer cb = cbs[slot];
      VkCommandBufferBeginInfo bi = { .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO, .flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT };
      VK(vkBeginCommandBuffer(cb, &bi));
      image_barrier(cb, src, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_ACCESS_MEMORY_READ_BIT, VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, false);
      draw_pattern(cb, view, seq);
      image_barrier(cb, src, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT, false);
      for (uint32_t i = 0; i < cfg.load; i++) { /* stands in for the game's GPU work, the same in every mode */
         image_barrier(cb, scratch, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_TRANSFER_WRITE_BIT, false);
         vkCmdBlitImage(cb, src, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, scratch, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &blit, VK_FILTER_NEAREST);
      }
      if (to_image) {
         image_barrier(cb, timg[slot], VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 0, VK_ACCESS_TRANSFER_WRITE_BIT, false);
         vkCmdBlitImage(cb, src, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, timg[slot], VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &blit, VK_FILTER_NEAREST);
         image_barrier(cb, timg[slot], VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_GENERAL, VK_ACCESS_TRANSFER_WRITE_BIT, 0, true);
      } else {
         const bool foreign = cfg.mode < MODE_COPY;
         vkCmdCopyImageToBuffer(cb, src, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, tbuf[slot], 1, &copy);
         VkBufferMemoryBarrier b = { .sType = VK_STRUCTURE_TYPE_BUFFER_MEMORY_BARRIER, .srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT,
            .dstAccessMask = foreign ? 0 : VK_ACCESS_HOST_READ_BIT, .srcQueueFamilyIndex = foreign ? 0 : VK_QUEUE_FAMILY_IGNORED,
            .dstQueueFamilyIndex = foreign ? VK_QUEUE_FAMILY_FOREIGN_EXT : VK_QUEUE_FAMILY_IGNORED, .buffer = tbuf[slot], .size = VK_WHOLE_SIZE };
         vkCmdPipelineBarrier(cb, VK_PIPELINE_STAGE_TRANSFER_BIT, foreign ? VK_PIPELINE_STAGE_ALL_COMMANDS_BIT : VK_PIPELINE_STAGE_HOST_BIT, 0, 0, NULL, 1, &b, 0, NULL);
      }
      VK(vkEndCommandBuffer(cb));
      VkSubmitInfo si = { .sType = VK_STRUCTURE_TYPE_SUBMIT_INFO, .commandBufferCount = 1, .pCommandBuffers = &cb };
      VK(vkResetFences(dev, 1, &fence[slot]));
      VK(vkQueueSubmit(queue, 1, &si, fence[slot]));

      int out = -1;
      const int64_t t0 = now_ns();
      if (cfg.mode == MODE_FENCE) {
         VkFenceGetFdInfoKHR gi = { .sType = VK_STRUCTURE_TYPE_FENCE_GET_FD_INFO_KHR, .fence = fence[slot], .handleType = VK_EXTERNAL_FENCE_HANDLE_TYPE_SYNC_FD_BIT };
         VK(vkGetFenceFdKHR(dev, &gi, &out));
         if (out >= 0) gpu_fd[slot] = dup(out);
      } else VK(vkWaitForFences(dev, 1, &fence[slot], VK_TRUE, 2000000000ull));
      msg.gpu_wait = now_ns() - t0;
      if (cfg.mode >= MODE_COPY) {
         const int64_t t1 = now_ns();
         const VkMappedMemoryRange mr = { .sType = VK_STRUCTURE_TYPE_MAPPED_MEMORY_RANGE, .memory = readback[slot], .size = VK_WHOLE_SIZE };
         if (!coherent) VK(vkInvalidateMappedMemoryRanges(dev, 1, &mr));
         memcpy(shm + slot * frame_bytes, map[slot], frame_bytes);
         msg.copy = now_ns() - t1;
      }
      msg.cpu = cpu_ns();
      msg.sent = now_ns();
      if (send_fds(sock, &msg, sizeof(msg), &out, out >= 0)) DIE(EXIT_RUNTIME, "send frame %u: %s", seq, strerror(errno));
      if (out >= 0) close(out);
      busy[slot] = true;
      slot = (slot + 1) % NBUF;
   }
   VK(vkDeviceWaitIdle(dev));
   LOG("done: %u frames, %u late", cfg.frames, late);
   shutdown(sock, SHUT_WR);
   char c;
   while (recv(sock, &c, 1, 0) > 0) {} /* until the app is done with the last frames */
   return 0;
}
