#ifndef WINLATOR_RENDERER_EGL_H
#define WINLATOR_RENDERER_EGL_H

#include <EGL/egl.h>

// Both renderers run surfaceless and share textures with the Android display.
static inline EGLContext createRendererEGLContext(EGLDisplay display, EGLContext share, EGLConfig* config) {
    if (display == EGL_NO_DISPLAY || !eglInitialize(display, NULL, NULL) || !eglBindAPI(EGL_OPENGL_ES_API))
        return EGL_NO_CONTEXT;

    EGLint configId = EGL_DONT_CARE;
    if (share != EGL_NO_CONTEXT) {
        if (!eglQueryContext(display, share, EGL_CONFIG_ID, &configId)) return EGL_NO_CONTEXT;
        if (configId == 0) configId = EGL_DONT_CARE;
    }

    const EGLint configAttrs[] = {
        EGL_CONFIG_ID, configId,
        EGL_SURFACE_TYPE, 0,
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
        EGL_NONE
    };
    EGLint count;
    if (!eglChooseConfig(display, configAttrs, config, 1, &count) || count != 1) return EGL_NO_CONTEXT;
    const EGLint contextAttrs[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    return eglCreateContext(display, *config, share, contextAttrs);
}

#endif
