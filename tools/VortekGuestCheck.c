/* Run inside the ARM64 Linux guest against the installed Vortek driver and renderer. */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <vulkan/vulkan.h>

/* Wine combines both tiling feature masks before asking about an optimal 2D attachment. */
static int checkAttachmentFormats(VkPhysicalDevice device) {
    VkFormat formats[] = { VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_D24_UNORM_S8_UINT,
            VK_FORMAT_BC1_RGBA_UNORM_BLOCK, VK_FORMAT_BC3_UNORM_BLOCK,
            VK_FORMAT_BC6H_UFLOAT_BLOCK, VK_FORMAT_BC7_UNORM_BLOCK };
    int failures = 0;
    VkPhysicalDeviceFeatures deviceFeatures;
    vkGetPhysicalDeviceFeatures(device, &deviceFeatures);
    for (unsigned i = 0; i < sizeof(formats) / sizeof(formats[0]); ++i) {
        VkFormatProperties properties = {0};
        vkGetPhysicalDeviceFormatProperties(device, formats[i], &properties);
        VkFormatFeatureFlags features = properties.linearTilingFeatures | properties.optimalTilingFeatures;
        VkFormatProperties2 modern = { .sType = VK_STRUCTURE_TYPE_FORMAT_PROPERTIES_2 };
        vkGetPhysicalDeviceFormatProperties2(device, formats[i], &modern);
        if (memcmp(&properties, &modern.formatProperties, sizeof(properties))) failures++;
        VkPhysicalDeviceImageFormatInfo2 sampled = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_IMAGE_FORMAT_INFO_2,
                .format = formats[i], .type = VK_IMAGE_TYPE_2D, .tiling = VK_IMAGE_TILING_OPTIMAL,
                .usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT };
        VkImageFormatProperties2 image2 = { .sType = VK_STRUCTURE_TYPE_IMAGE_FORMAT_PROPERTIES_2 };
        VkImageFormatProperties upload = {0};
        VkResult rc1 = vkGetPhysicalDeviceImageFormatProperties(device, formats[i], sampled.type,
                sampled.tiling, sampled.usage, 0, &upload);
        VkResult rc2 = vkGetPhysicalDeviceImageFormatProperties2(device, &sampled, &image2);
        if (rc1 != rc2 || (rc1 == VK_SUCCESS && (upload.sampleCounts != image2.imageFormatProperties.sampleCounts
                || upload.maxExtent.width != image2.imageFormatProperties.maxExtent.width || !upload.maxExtent.width))) failures++;
        if (formats[i] >= VK_FORMAT_BC1_RGB_UNORM_BLOCK && formats[i] <= VK_FORMAT_BC7_SRGB_BLOCK
                && deviceFeatures.textureCompressionBC && rc1 != VK_SUCCESS) failures++;
        printf("Sampled upload format %u, VkResult %d/%d, max width %u\n", formats[i], rc1, rc2, upload.maxExtent.width);
        VkImageUsageFlags usage = features & VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT
                ? VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT : VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT;
        if (!(features & (VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT | VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT))) continue;
        VkImageFormatProperties image = {0};
        VkResult rc = vkGetPhysicalDeviceImageFormatProperties(device, formats[i], VK_IMAGE_TYPE_2D,
                VK_IMAGE_TILING_OPTIMAL, usage, 0, &image);
        printf("Attachment format %u, usage %#x, VkResult %d, sample mask %#x\n", formats[i], usage, rc, image.sampleCounts);
        if (rc != VK_SUCCESS || !(image.sampleCounts & VK_SAMPLE_COUNT_1_BIT)) failures++;
    }
    return failures;
}

int main(void) {
    uint32_t extensionCount = 0;
    VkResult result = vkEnumerateInstanceExtensionProperties(NULL, &extensionCount, NULL);
    if (result != VK_SUCCESS || !extensionCount) {
        fprintf(stderr, "Vulkan instance extension query returned %d (%u extensions)\n", result, extensionCount);
        return 1;
    }

    VkApplicationInfo app = { .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO,
            .pApplicationName = "Game Desk Vortek check", .apiVersion = VK_API_VERSION_1_1 };
    VkInstanceCreateInfo create = { .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, .pApplicationInfo = &app };
    VkInstance instance;
    result = vkCreateInstance(&create, NULL, &instance);
    if (result != VK_SUCCESS) {
        fprintf(stderr, "Vulkan instance creation returned %d\n", result);
        return 1;
    }

    uint32_t count = 1;
    VkPhysicalDevice device;
    result = vkEnumeratePhysicalDevices(instance, &count, &device);
    if ((result != VK_SUCCESS && result != VK_INCOMPLETE) || !count) {
        fprintf(stderr, "Vulkan adapter query returned %d (%u adapters)\n", result, count);
        vkDestroyInstance(instance, NULL);
        return 1;
    }

    VkPhysicalDeviceProperties properties;
    vkGetPhysicalDeviceProperties(device, &properties);
    uint32_t queues = 0;
    vkGetPhysicalDeviceQueueFamilyProperties(device, &queues, NULL);
    VkQueueFamilyProperties *families = calloc(queues, sizeof(*families));
    int hasGraphicsQueue = 0;
    if (families && queues) {
        vkGetPhysicalDeviceQueueFamilyProperties(device, &queues, families);
        for (uint32_t i = 0; i < queues; ++i)
            if (families[i].queueCount && (families[i].queueFlags & VK_QUEUE_GRAPHICS_BIT)) hasGraphicsQueue = 1;
    }
    free(families);
    printf("Vortek guest saw %u instance extensions, adapter %s, Vulkan %u.%u, %u queue families\n",
            extensionCount, properties.deviceName, VK_VERSION_MAJOR(properties.apiVersion),
            VK_VERSION_MINOR(properties.apiVersion), queues);
    int inconsistent = checkAttachmentFormats(device);
    vkDestroyInstance(instance, NULL);
    return inconsistent || !(strncmp(properties.deviceName, "Vortek (", 8) == 0 && hasGraphicsQueue && properties.apiVersion >= VK_API_VERSION_1_1);
}
