// SPDX-License-Identifier: MIT
// Frame generation: records ZeroFG (third_party/zerofg) on the phone's own Vulkan driver. The real frames are the
// AHardwareBuffers of an X window, the generated ones are AHardwareBuffers that GLRenderer samples. All calls come from one
// thread (FrameGen.java), and none waits for the GPU except destroy.
#define VK_USE_PLATFORM_ANDROID_KHR
#include <android/hardware_buffer.h>
#include <android/log.h>
#include <jni.h>
#include <vulkan/vulkan.h>

#include <algorithm>
#include <cstdio>
#include <cstring>
#include <memory>
#include <vector>

#include "algorithm.h"
#include "hud/hud_layer.h"
#include "zerofg/zerofg.h"

// The last message also goes to PanPlay's session log. Only the thread of frame generation writes and reads it.
static char note[512];
#define LOG(...) do { snprintf(note, sizeof(note), __VA_ARGS__); __android_log_write(ANDROID_LOG_INFO, "PanPlayFG", note); } while (0)
#define VK(call) do { const VkResult r_ = (call); if (r_ != VK_SUCCESS) { LOG("%s: %d", #call, int(r_)); return false; } } while (0)

// Left out of the copy of ZeroFG: its HUD layer, which its zerofg.cc names.
namespace zerofg {
class HudLayer::Impl {};
std::unique_ptr<HudLayer> HudLayer::Create(const CreateInfo&) { return nullptr; }
HudLayer::~HudLayer() = default;
Status HudLayer::Resize(uint32_t, uint32_t, VkFormat, VkFormat) { return Status::kUnsupported; }
Status HudLayer::Record(VkCommandBuffer, const Image&, const Image&, const Interpolator::HudPlanes&, const Interpolator::HudPlanes&, const Image&, bool, const Generate&) { return Status::kUnsupported; }
}  // namespace zerofg

namespace {

constexpr VkFormat kIn = VK_FORMAT_R8G8B8A8_UNORM, kOut = VK_FORMAT_A2B10G10R10_UNORM_PACK32;

struct Picture {
  AHardwareBuffer* buffer = nullptr;  // only of a generated frame, which this side allocates
  VkImage image = VK_NULL_HANDLE;
  VkDeviceMemory memory = VK_NULL_HANDLE;
  VkImageView view = VK_NULL_HANDLE;
};

struct Slot : Picture {
  VkCommandBuffer cmd = VK_NULL_HANDLE;
  VkFence fence = VK_NULL_HANDLE;
};

struct Gen {
  uint32_t w = 0, h = 0, family = 0;
  VkInstance instance = VK_NULL_HANDLE;
  VkPhysicalDevice physical = VK_NULL_HANDLE;
  VkDevice device = VK_NULL_HANDLE;
  VkQueue queue = VK_NULL_HANDLE;
  VkCommandPool pool = VK_NULL_HANDLE;
  VkQueryPool times = VK_NULL_HANDLE;
  double tick = 0;  // nanoseconds
  uint64_t tick_mask = 0;
  const char* priority_ext = nullptr;
  VkPhysicalDeviceVulkan13Features f13{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES};
  VkPhysicalDeviceVulkan12Features f12{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES, &f13};
  VkPhysicalDeviceSubgroupSizeControlProperties sizes{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SUBGROUP_SIZE_CONTROL_PROPERTIES};
  VkPhysicalDeviceSubgroupProperties subgroup{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SUBGROUP_PROPERTIES, &sizes};
  VkPhysicalDeviceDriverProperties driver{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES, &subgroup};
  VkPhysicalDeviceProperties2 props{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2, &driver};
  uint64_t output_usage = 0;
  std::vector<Picture> window;
  std::vector<Slot> slots;
  std::unique_ptr<zerofg::Interpolator> zerofg;

  // Null: this phone can generate frames.
  const char* Open() {
    VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};
    app.apiVersion = VK_API_VERSION_1_3;
    VkInstanceCreateInfo ici{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
    ici.pApplicationInfo = &app;
    if (vkCreateInstance(&ici, nullptr, &instance) != VK_SUCCESS) return "Needs Vulkan 1.3";
    uint32_t n = 1;
    if (vkEnumeratePhysicalDevices(instance, &n, &physical) < 0 || n == 0) return "Needs Vulkan 1.3";
    vkGetPhysicalDeviceProperties(physical, &props.properties);
    if (props.properties.apiVersion < VK_API_VERSION_1_3) return "Needs Vulkan 1.3";
    vkGetPhysicalDeviceProperties2(physical, &props);
    VkPhysicalDeviceFeatures2 f{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2, &f12};
    vkGetPhysicalDeviceFeatures2(physical, &f);
    vkEnumerateDeviceExtensionProperties(physical, nullptr, &n, nullptr);
    std::vector<VkExtensionProperties> ext(n);
    vkEnumerateDeviceExtensionProperties(physical, nullptr, &n, ext.data());
    const auto has = [&](const char* name) { return std::any_of(ext.begin(), ext.end(), [&](auto& e) { return !strcmp(e.extensionName, name); }); };
    for (const char* name : {VK_EXT_GLOBAL_PRIORITY_EXTENSION_NAME, VK_KHR_GLOBAL_PRIORITY_EXTENSION_NAME}) if (has(name)) priority_ext = name;
    vkGetPhysicalDeviceQueueFamilyProperties(physical, &n, nullptr);
    std::vector<VkQueueFamilyProperties> families(n);
    vkGetPhysicalDeviceQueueFamilyProperties(physical, &n, families.data());
    constexpr VkQueueFlags kWork = VK_QUEUE_GRAPHICS_BIT | VK_QUEUE_COMPUTE_BIT;
    while (family < n && (families[family].queueFlags & kWork) != kWork) ++family;
    if (!f13.synchronization2 || !f.features.shaderStorageImageExtendedFormats || family == n ||
        !has(VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME) || !has(VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME)) return "Not supported by this GPU driver";
    const uint32_t bits = families[family].timestampValidBits;
    tick = props.properties.limits.timestampPeriod;
    tick_mask = bits >= 64 ? ~0ull : (1ull << bits) - 1;

    // Whether GL can sample what ZeroFG writes, and how such a buffer has to be allocated.
    VkPhysicalDeviceExternalImageFormatInfo external{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_EXTERNAL_IMAGE_FORMAT_INFO, nullptr, VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID};
    VkPhysicalDeviceImageFormatInfo2 info{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_IMAGE_FORMAT_INFO_2, &external, kOut, VK_IMAGE_TYPE_2D, VK_IMAGE_TILING_OPTIMAL, VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT};
    VkAndroidHardwareBufferUsageANDROID usage{VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_USAGE_ANDROID};
    VkImageFormatProperties2 found{VK_STRUCTURE_TYPE_IMAGE_FORMAT_PROPERTIES_2, &usage};
    if (vkGetPhysicalDeviceImageFormatProperties2(physical, &info, &found) != VK_SUCCESS) return "Not supported by this GPU driver";
    output_usage = usage.androidHardwareBufferUsage | AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE;
    return nullptr;
  }

  bool CreateDevice() {
    const float one = 1;
    VkDeviceQueueGlobalPriorityCreateInfoKHR high{VK_STRUCTURE_TYPE_DEVICE_QUEUE_GLOBAL_PRIORITY_CREATE_INFO_KHR, nullptr, VK_QUEUE_GLOBAL_PRIORITY_HIGH_KHR};
    VkDeviceQueueCreateInfo qi{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, priority_ext ? &high : nullptr, 0, family, 1, &one};
    VkPhysicalDeviceVulkan13Features e13{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES};
    e13.synchronization2 = VK_TRUE; e13.subgroupSizeControl = f13.subgroupSizeControl; e13.computeFullSubgroups = f13.computeFullSubgroups; e13.maintenance4 = f13.maintenance4;
    VkPhysicalDeviceVulkan12Features e12{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES, &e13};
    e12.shaderFloat16 = f12.shaderFloat16;
    VkPhysicalDeviceFeatures2 e{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2, &e12};
    e.features.shaderStorageImageExtendedFormats = VK_TRUE;
    const char* ext[] = {VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME, VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME, priority_ext};
    VkDeviceCreateInfo dci{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, &e};
    dci.queueCreateInfoCount = 1; dci.pQueueCreateInfos = &qi;
    dci.enabledExtensionCount = priority_ext ? 3 : 2; dci.ppEnabledExtensionNames = ext;
    VkResult r = vkCreateDevice(physical, &dci, nullptr, &device);
    LOG("%s, driver %s %s, Vulkan %u.%u.%u, GPU priority HIGH: %s", props.properties.deviceName, driver.driverName, driver.driverInfo, VK_API_VERSION_MAJOR(props.properties.apiVersion), VK_API_VERSION_MINOR(props.properties.apiVersion),
        VK_API_VERSION_PATCH(props.properties.apiVersion), !priority_ext ? "no extension" : r == VK_SUCCESS ? "granted" : r == VK_ERROR_NOT_PERMITTED_KHR ? "refused" : "failed");
    if (r != VK_SUCCESS && priority_ext) {
      qi.pNext = nullptr; dci.enabledExtensionCount = 2;
      r = vkCreateDevice(physical, &dci, nullptr, &device);
    }
    VK(r);
    vkGetDeviceQueue(device, family, 0, &queue);
    return true;
  }

  // quality 1: ReallyZero, 2: Zero light, 3: Zero.
  bool Create(uint32_t width, uint32_t height, uint32_t factor, int quality) {
    w = width; h = height;
    if (const char* why = Open()) { LOG("%s", why); return false; }
    if (!CreateDevice()) return false;
    VkCommandPoolCreateInfo pi{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO, nullptr, VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT, family};
    VK(vkCreateCommandPool(device, &pi, nullptr, &pool));
    slots.resize(factor + 1);
    VkQueryPoolCreateInfo qi{VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO};
    qi.queryType = VK_QUERY_TYPE_TIMESTAMP; qi.queryCount = uint32_t(slots.size()) * 2;
    VK(vkCreateQueryPool(device, &qi, nullptr, &times));
    for (Slot& s : slots) {
      AHardwareBuffer_Desc d{};
      d.width = w; d.height = h; d.layers = 1; d.format = AHARDWAREBUFFER_FORMAT_R10G10B10A2_UNORM; d.usage = output_usage;
      if (AHardwareBuffer_allocate(&d, &s.buffer) != 0) { LOG("no buffer for a generated frame"); return false; }
      if (!Import(s.buffer, kOut, VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT, &s)) return false;
      VkCommandBufferAllocateInfo ci{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, nullptr, pool, VK_COMMAND_BUFFER_LEVEL_PRIMARY, 1};
      VK(vkAllocateCommandBuffers(device, &ci, &s.cmd));
      VkFenceCreateInfo fi{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO, nullptr, VK_FENCE_CREATE_SIGNALED_BIT};
      VK(vkCreateFence(device, &fi, nullptr, &s.fence));
    }
    zerofg::CreateInfo ci;
    ci.vulkan.instance = instance; ci.vulkan.physical_device = physical; ci.vulkan.device = device; ci.vulkan.get_instance_proc_addr = vkGetInstanceProcAddr;
    ci.mode = quality > 1 ? zerofg::Mode::kZero : zerofg::Mode::kReallyZero;
    if (quality == 2) ci.zero_options = zerofg::kZeroLight | zerofg::kZeroQuarterBase;
    ci.frame_context_count = uint32_t(slots.size());
    auto& c = ci.capabilities;
    c.effective_api_version = VK_API_VERSION_1_3;
    c.synchronization2_enabled = c.shader_storage_image_extended_formats_enabled = true;
    c.shader_float16_supported = c.shader_float16_enabled = f12.shaderFloat16;
    c.subgroup_size = subgroup.subgroupSize; c.subgroup_min_size = sizes.minSubgroupSize; c.subgroup_max_size = sizes.maxSubgroupSize;
    c.subgroup_supported_operations = subgroup.supportedOperations; c.subgroup_supported_stages = subgroup.supportedStages;
    zerofg::Status st = zerofg::Status::kSuccess;
    for (auto backend : {zerofg::Backend::kAuto, zerofg::Backend::kCompat}) {
      ci.backend = backend;
      zerofg = zerofg::Interpolator::Create(ci, &st);
      if (zerofg && (st = zerofg->Resize(w, h, kIn, kOut)) == zerofg::Status::kSuccess) return true;
      zerofg.reset();
    }
    LOG("ZeroFG: status %d", int(st));
    return false;
  }

  bool Import(AHardwareBuffer* buffer, VkFormat format, VkImageUsageFlags usage, Picture* p) {
    VkAndroidHardwareBufferFormatPropertiesANDROID fp{VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_FORMAT_PROPERTIES_ANDROID};
    VkAndroidHardwareBufferPropertiesANDROID bp{VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_PROPERTIES_ANDROID, &fp};
    VK(vkGetAndroidHardwareBufferPropertiesANDROID(device, buffer, &bp));
    if (fp.format != format || !bp.memoryTypeBits) { LOG("buffer has format %d, not %d", int(fp.format), int(format)); return false; }
    VkExternalMemoryImageCreateInfo ei{VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO, nullptr, VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID};
    VkImageCreateInfo ii{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, &ei};
    ii.imageType = VK_IMAGE_TYPE_2D; ii.format = format; ii.extent = {w, h, 1}; ii.mipLevels = ii.arrayLayers = 1;
    ii.samples = VK_SAMPLE_COUNT_1_BIT; ii.tiling = VK_IMAGE_TILING_OPTIMAL; ii.usage = usage;
    VK(vkCreateImage(device, &ii, nullptr, &p->image));
    VkImportAndroidHardwareBufferInfoANDROID im{VK_STRUCTURE_TYPE_IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID, nullptr, buffer};
    VkMemoryDedicatedAllocateInfo di{VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO, &im, p->image};
    VkMemoryAllocateInfo ai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, &di, bp.allocationSize, uint32_t(__builtin_ctz(bp.memoryTypeBits))};
    VK(vkAllocateMemory(device, &ai, nullptr, &p->memory));
    VK(vkBindImageMemory(device, p->image, p->memory, 0));
    VkImageViewCreateInfo vi{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO, nullptr, 0, p->image, VK_IMAGE_VIEW_TYPE_2D, format};
    if (format == kIn) vi.components = {VK_COMPONENT_SWIZZLE_B, VK_COMPONENT_SWIZZLE_G, VK_COMPONENT_SWIZZLE_R, VK_COMPONENT_SWIZZLE_A};  // X11 BGRA bytes in an RGBA8 buffer
    vi.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    VK(vkCreateImageView(device, &vi, nullptr, &p->view));
    return true;
  }

  static zerofg::Image Wrap(const Picture& p, uint32_t w, uint32_t h, VkFormat format, VkImageUsageFlags usage, uint64_t sequence) {
    zerofg::Image i;
    i.image = p.image; i.view = p.view; i.layout = VK_IMAGE_LAYOUT_GENERAL; i.format = format; i.width = w; i.height = h; i.usage = usage; i.sequence = sequence;
    return i;
  }

  // Between the CPU or GL, which own the buffers, and this device.
  void Hand(VkCommandBuffer cmd, const Picture& a, const Picture& b, const Picture& out, bool take) {
    VkImageMemoryBarrier m[3];
    const Picture* const p[] = {&a, &b, &out};
    for (int i = 0; i < 3; ++i) {
      const VkAccessFlags use = i < 2 ? VK_ACCESS_SHADER_READ_BIT : VK_ACCESS_SHADER_WRITE_BIT;
      const bool fresh = take && i == 2;  // its old content does not count
      m[i] = {VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER, nullptr, take ? VkAccessFlags(0) : use, take ? use : VkAccessFlags(0),
              fresh ? VK_IMAGE_LAYOUT_UNDEFINED : VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_GENERAL,
              fresh ? VK_QUEUE_FAMILY_IGNORED : take ? VK_QUEUE_FAMILY_FOREIGN_EXT : family, fresh ? VK_QUEUE_FAMILY_IGNORED : take ? family : VK_QUEUE_FAMILY_FOREIGN_EXT,
              p[i]->image, {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1}};
    }
    vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, 0, nullptr, 0, nullptr, 3, m);
  }

  bool Generate(uint32_t a, uint32_t b, uint64_t sequence_a, uint64_t sequence_b, float phase, uint32_t slot) {
    if (a >= window.size() || b >= window.size() || slot >= slots.size()) return false;
    Slot& s = slots[slot];
    VkCommandBufferBeginInfo bi{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO, nullptr, VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT};
    VK(vkBeginCommandBuffer(s.cmd, &bi));
    vkCmdResetQueryPool(s.cmd, times, slot * 2, 2);
    vkCmdWriteTimestamp(s.cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, times, slot * 2);
    Hand(s.cmd, window[a], window[b], s, true);
    const zerofg::Status st = zerofg->Interpolate(s.cmd, slot, Wrap(window[a], w, h, kIn, VK_IMAGE_USAGE_SAMPLED_BIT, sequence_a), Wrap(window[b], w, h, kIn, VK_IMAGE_USAGE_SAMPLED_BIT, sequence_b),
                                                  phase, Wrap(s, w, h, kOut, VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT, 0));
    if (st != zerofg::Status::kSuccess) { LOG("ZeroFG: status %d", int(st)); return false; }
    Hand(s.cmd, window[a], window[b], s, false);
    vkCmdWriteTimestamp(s.cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, times, slot * 2 + 1);
    VK(vkEndCommandBuffer(s.cmd));
    VK(vkResetFences(device, 1, &s.fence));
    VkSubmitInfo si{VK_STRUCTURE_TYPE_SUBMIT_INFO};
    si.commandBufferCount = 1; si.pCommandBuffers = &s.cmd;
    VK(vkQueueSubmit(queue, 1, &si, s.fence));
    return true;
  }

  // GPU time in ns, -1: still running, -2: the driver failed.
  int64_t Done(uint32_t slot) {
    const VkResult r = vkGetFenceStatus(device, slots[slot].fence);
    if (r == VK_NOT_READY) return -1;
    uint64_t t[2] = {};
    if (r != VK_SUCCESS || vkGetQueryPoolResults(device, times, slot * 2, 2, sizeof t, t, sizeof t[0], VK_QUERY_RESULT_64_BIT) < 0) { LOG("fence: %d", int(r)); return -2; }
    return int64_t(double((t[1] - t[0]) & tick_mask) * tick);
  }

  void Drop(Picture& p) {
    vkDestroyImageView(device, p.view, nullptr);
    vkDestroyImage(device, p.image, nullptr);
    vkFreeMemory(device, p.memory, nullptr);
    if (p.buffer) AHardwareBuffer_release(p.buffer);
  }

  ~Gen() {
    if (device) {
      vkDeviceWaitIdle(device);
      zerofg.reset();
      for (Picture& p : window) Drop(p);
      for (Slot& s : slots) { vkDestroyFence(device, s.fence, nullptr); Drop(s); }
      vkDestroyQueryPool(device, times, nullptr);
      vkDestroyCommandPool(device, pool, nullptr);
      vkDestroyDevice(device, nullptr);
    }
    if (instance) vkDestroyInstance(instance, nullptr);
  }
};

}  // namespace

#define JNI(type, name) extern "C" JNIEXPORT type JNICALL Java_com_winlator_renderer_FrameGen_##name

// Null: this phone can generate frames, and note() is its GPU. Else why not.
JNI(jstring, check)(JNIEnv* env, jclass) {
  auto g = std::make_unique<Gen>();
  const char* why = g->Open();
  if (!why) LOG("%s", g->props.properties.deviceName);
  return why ? env->NewStringUTF(why) : nullptr;
}

JNI(jstring, note)(JNIEnv* env, jclass) { return env->NewStringUTF(note); }

// Takes up to a second, for the shaders. 0: failed.
JNI(jlong, create)(JNIEnv*, jclass, jint w, jint h, jint factor, jint quality) {
  auto g = std::make_unique<Gen>();
  return g->Create(uint32_t(w), uint32_t(h), uint32_t(factor), quality) ? jlong(g.release()) : 0;
}

JNI(jboolean, importWindow)(JNIEnv* env, jclass, jlong gen, jlongArray buffers) {
  Gen* const g = reinterpret_cast<Gen*>(gen);
  std::vector<jlong> b(size_t(env->GetArrayLength(buffers)));
  env->GetLongArrayRegion(buffers, 0, jsize(b.size()), b.data());
  for (jlong p : b) if (!g->Import(reinterpret_cast<AHardwareBuffer*>(p), kIn, VK_IMAGE_USAGE_SAMPLED_BIT, &g->window.emplace_back())) return false;
  return true;
}

JNI(jlong, output)(JNIEnv*, jclass, jlong gen, jint slot) { return jlong(reinterpret_cast<Gen*>(gen)->slots[size_t(slot)].buffer); }

JNI(jboolean, generate)(JNIEnv*, jclass, jlong gen, jint a, jint b, jlong sequenceA, jlong sequenceB, jfloat phase, jint slot) {
  return reinterpret_cast<Gen*>(gen)->Generate(uint32_t(a), uint32_t(b), uint64_t(sequenceA), uint64_t(sequenceB), phase, uint32_t(slot));
}

JNI(jlong, done)(JNIEnv*, jclass, jlong gen, jint slot) { return reinterpret_cast<Gen*>(gen)->Done(uint32_t(slot)); }

JNI(void, destroy)(JNIEnv*, jclass, jlong gen) { delete reinterpret_cast<Gen*>(gen); }
