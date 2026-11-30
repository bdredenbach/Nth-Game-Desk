#include <jni.h>
#include <dlfcn.h>
#include <pthread.h>

#include "vk_context.h"
#include "vortek_serializer.h"
#include "request_handler.h"
#include "vulkan_helper.h"
#include "jni_utils.h"

VulkanWrapper vulkanWrapper = {0};
bool vortekSerializerCastVkObject = true;

static pthread_once_t loaderOnce = PTHREAD_ONCE_INIT;
static jboolean systemVulkanReady = JNI_FALSE;

static void loadSystemVulkan(void) {
    void* library = dlopen(LIBVULKAN_PATH, RTLD_NOW | RTLD_LOCAL);
    if (!library) {
        println("vortek: unable to load system Vulkan: %s", dlerror());
        return;
    }

    initVulkanWrapper(&vulkanWrapper, library);
    if (!vulkanWrapper.vkCreateInstance || !vulkanWrapper.vkGetInstanceProcAddr ||
        !vulkanWrapper.vkGetDeviceProcAddr || !vulkanWrapper.vkEnumerateInstanceExtensionProperties) {
        println("vortek: system Vulkan is missing required entry points");
        memset(&vulkanWrapper, 0, sizeof(vulkanWrapper));
        dlclose(library);
        return;
    }

    // The cached dispatch functions require the loader for the life of the process.
    systemVulkanReady = JNI_TRUE;
}

JNIEXPORT jlong JNICALL
Java_com_winlator_xenvironment_components_VortekRendererComponent_createVkContext(JNIEnv *env,
                                                                                  jobject obj,
                                                                                  jint clientFd,
                                                                                  jobject options) {
    VkContext* context = createVkContext(env, obj, clientFd, options);
    return context ? (jlong)context : 0;
}

JNIEXPORT void JNICALL
Java_com_winlator_xenvironment_components_VortekRendererComponent_destroyVkContext(JNIEnv *env,
                                                                                   jobject obj,
                                                                                   jlong contextPtr) {
    destroyVkContext(env, (VkContext*)contextPtr);
}

JNIEXPORT jboolean JNICALL
Java_com_winlator_xenvironment_components_VortekRendererComponent_initVulkanWrapper(JNIEnv *env,
                                                                                    jobject obj) {
    pthread_once(&loaderOnce, loadSystemVulkan);
    return systemVulkanReady;
}

JNIEXPORT jboolean JNICALL
Java_com_winlator_xenvironment_components_VortekRendererComponent_handleExtraDataRequest(JNIEnv *env,
                                                                                         jobject obj,
                                                                                         jlong contextPtr,
                                                                                         int requestId,
                                                                                         int requestLength) {
    return handleExtraDataRequest((VkContext*)contextPtr, requestId, requestLength);
}