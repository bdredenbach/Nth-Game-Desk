/* Android arm64 smoke test. Run with the APK's arm64-v8a directory in LD_LIBRARY_PATH. */
#include <assert.h>
#include <dlfcn.h>
#include <jni.h>
#include <stdio.h>
#include <unistd.h>

#include "vk_context.h"
#include "vortek_serializer.h"

typedef void (*EnumerateExtensions)(VkContext*);

static uint32_t checkQuery(VkContext* context, EnumerateExtensions enumerate, uint32_t capacity,
                           VkResult expected, VkExtensionProperties* properties) {
    char request[32] = {0};
    vt_serialize_vkEnumerateInstanceExtensionProperties(NULL, &capacity, NULL, request);
    context->inputBuffer = request;
    enumerate(context);

    char* reply = NULL;
    int replySize = 0;
    int result = vt_recv(context->clientRing, &reply, &replySize, &context->memoryPool);
    assert(result == expected && replySize >= 16);
    uint32_t count = 0;
    vt_unserialize_vkEnumerateInstanceExtensionProperties(NULL, &count, NULL, reply, &context->memoryPool);
    if (properties) {
        assert(count <= capacity);
        vt_unserialize_vkEnumerateInstanceExtensionProperties(NULL, &count, properties, reply, &context->memoryPool);
    }
    mp_free(&context->memoryPool);
    return count;
}

int main(void) {
    void* renderer = dlopen("libvortekrenderer.so", RTLD_NOW | RTLD_LOCAL);
    if (!renderer) {
        fprintf(stderr, "%s\n", dlerror());
        return 1;
    }
    jboolean (*initialize)(JNIEnv*, jobject) =
        dlsym(renderer, "Java_com_winlator_xenvironment_components_VortekRendererComponent_initVulkanWrapper");
    assert(initialize && initialize(NULL, NULL) && initialize(NULL, NULL));
    printf("Android loaded the renderer and initialized Vulkan twice (%ld-byte pages).\n", sysconf(_SC_PAGESIZE));

    EnumerateExtensions enumerate = dlsym(renderer, "vt_handle_vkEnumerateInstanceExtensionProperties");
    assert(enumerate);
    atomic_uint head = 0, tail = 0, status = RING_STATUS_IDLE;
    atomic_uint readSemaphore = 0, writeSemaphore = CLIENT_RING_BUFFER_SIZE;
    RingBuffer ring = {.head = &head, .tail = &tail, .status = &status, .readSemaphore = &readSemaphore,
                       .writeSemaphore = &writeSemaphore, .bufferSize = CLIENT_RING_BUFFER_SIZE};
    ring.buffer = calloc(1, ring.bufferSize);
    assert(ring.buffer);
    VkContext context = {.clientRing = &ring};
    mp_init(&context.memoryPool, MEMORY_POOL_MAX_SIZE);

    uint32_t count = checkQuery(&context, enumerate, 0, VK_SUCCESS, NULL);
    assert(count >= 2);
    VkExtensionProperties* extensions = calloc(count + 1, sizeof(*extensions));
    assert(extensions);
    assert(checkQuery(&context, enumerate, 1, VK_INCOMPLETE, extensions) == 1);
    assert(checkQuery(&context, enumerate, count, VK_SUCCESS, extensions) == count);
    assert(checkQuery(&context, enumerate, count + 1, VK_SUCCESS, extensions) == count);
    bool hasSurface = false, hasXlib = false;
    for (uint32_t i = 0; i < count; i++) {
        assert(extensions[i].extensionName[0]);
        assert(strcmp(extensions[i].extensionName, "VK_KHR_android_surface") != 0);
        hasSurface |= strcmp(extensions[i].extensionName, "VK_KHR_surface") == 0;
        hasXlib |= strcmp(extensions[i].extensionName, "VK_KHR_xlib_surface") == 0;
    }
    assert(hasSurface && hasXlib);
    printf("Vortek returned %u instance extensions. Count, partial and full lists passed.\n", count);
    free(extensions);
    free(context.memoryPool.data);
    free(context.memoryPool.allocationList.elements);
    free(ring.buffer);
    dlclose(renderer);
    return 0;
}
