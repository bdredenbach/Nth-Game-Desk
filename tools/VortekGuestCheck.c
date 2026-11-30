/* Run inside the ARM64 Linux guest against the installed Vortek driver and renderer. */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <vulkan/vulkan.h>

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
    vkDestroyInstance(instance, NULL);
    return !(strncmp(properties.deviceName, "Vortek (", 8) == 0 && hasGraphicsQueue && properties.apiVersion >= VK_API_VERSION_1_1);
}
