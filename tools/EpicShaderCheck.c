/* Pass the OpenGL shader directory extracted from Epic's official Windows installer.
 * Link with the app's Gladio shader converter, arrays.c, EGL and GLES.
 * On a Mesa host, set EGL_PLATFORM=surfaceless for a headless pbuffer.
 */
#include "gl_context.h"
#include <assert.h>

#ifndef __ANDROID__
thread_local GLRenderer* currentRenderer;
pthread_mutex_t glx_context_mutex = PTHREAD_MUTEX_INITIALIZER;
#endif

static GLuint loadShader(const char* directory, const char* name, GLenum kind) {
    char* path = strjoin(0, 3, (char*)directory, "/", (char*)name);
    FILE* file = fopen(path, "rb");
    assert(file);
    free(path);
    fseek(file, 0, SEEK_END);
    long size = ftell(file);
    assert(size > 0);
    rewind(file);
    char* source = malloc(size + 1);
    assert(fread(source, 1, size, file) == (size_t)size);
    fclose(file);
    source[size] = '\0';

    // Epic's Windows standalone renderer sends these defines before the shader.
    const char* prefix = "#version 120\n#define PLATFORM_USES_GLES 0\n#define PLATFORM_LINUX 0\n"
                         "#define PLATFORM_MAC 0\n#define USE_709 0\n";
    ArrayBuffer input = {0};
    ArrayBuffer_putInt(&input, strlen(prefix) + size + 1);
    ArrayBuffer_putBytes(&input, prefix, strlen(prefix));
    ArrayBuffer_putBytes(&input, source, size + 1);
    input.position = 0;
    GLuint id = ShaderConverter_createShader(kind);
    ShaderConverter_setShaderSource(id, 1, &input);
    ShaderConverter_getShader(id)->compileStatus = COMPILE_STATUS_PENDING;
    ArrayBuffer_free(&input);
    free(source);
    return id;
}

static void checkPair(const char* directory, const char* vertex, const char* fragment) {
    GLuint program = ShaderConverter_createProgram();
    GLuint shaders[] = {loadShader(directory, vertex, GL_VERTEX_SHADER),
                        loadShader(directory, fragment, GL_FRAGMENT_SHADER)};
    for (int i = 0; i < 2; i++) ShaderConverter_attachShader(program, shaders[i]);
    ShaderConverter_linkProgram(program);
    for (int i = 0; i < 2; i++) {
        GLint compiled;
        glGetShaderiv(shaders[i], GL_COMPILE_STATUS, &compiled);
        if (!compiled) {
            char log[4096];
            glGetShaderInfoLog(shaders[i], sizeof(log), NULL, log);
            fprintf(stderr, "%s: %s\n", i == 0 ? vertex : fragment, log);
            exit(1);
        }
    }
    GLint linked;
    glGetProgramiv(program, GL_LINK_STATUS, &linked);
    assert(linked);
    glUseProgram(program);
    glUniform2f(glGetUniformLocation(program, "gd_AlphaTest"), GL_ALWAYS, 0);
    GLfloat identity[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    glUniformMatrix4fv(glGetUniformLocation(program, "ViewProjectionMatrix"), 1, GL_FALSE, identity);
    GLint color = glGetAttribLocation(program, "InColor");
    if (color >= 0) glVertexAttrib4f(color, 1, 1, 1, 1);

    // Sample a green texel over a red clear color with both storefront programs.
    GLuint texture, buffer;
    const unsigned char green[] = {0, 255, 0, 255};
    glGenTextures(1, &texture);
    glBindTexture(GL_TEXTURE_2D, texture);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 1, 1, 0, GL_RGBA, GL_UNSIGNED_BYTE, green);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    const GLfloat vertices[] = {-1,-1, 3,-1, -1,3};
    glGenBuffers(1, &buffer);
    glBindBuffer(GL_ARRAY_BUFFER, buffer);
    glBufferData(GL_ARRAY_BUFFER, sizeof(vertices), vertices, GL_STATIC_DRAW);
    GLint position = glGetAttribLocation(program, "InPosition");
    assert(position >= 0);
    glVertexAttribPointer(position, 2, GL_FLOAT, GL_FALSE, 0, NULL);
    glEnableVertexAttribArray(position);
    glViewport(0, 0, 1, 1);
    glClearColor(1, 0, 0, 1);
    glClear(GL_COLOR_BUFFER_BIT);
    glDrawArrays(GL_TRIANGLES, 0, 3);
    unsigned char pixel[4];
    glReadPixels(0, 0, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel);
    assert(glGetError() == GL_NO_ERROR && memcmp(pixel, green, sizeof(pixel)) == 0);
    printf("%s and %s rendered the expected green pixel.\n", vertex, fragment);
    glDisableVertexAttribArray(position);
    glDeleteBuffers(1, &buffer);
    glDeleteTextures(1, &texture);
}

int main(int argc, char** argv) {
    if (argc != 2) {
        fprintf(stderr, "Usage: %s <Epic StandaloneRenderer/OpenGL directory>\n", argv[0]);
        return 2;
    }
    EGLDisplay display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    assert(eglInitialize(display, NULL, NULL) && eglBindAPI(EGL_OPENGL_ES_API));
    EGLint configAttrs[] = {EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
                            EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
    EGLConfig config;
    EGLint count;
    assert(eglChooseConfig(display, configAttrs, &config, 1, &count) && count == 1);
    EGLint size[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
    EGLSurface surface = eglCreatePbufferSurface(display, config, size);
    EGLint version[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    EGLContext context = eglCreateContext(display, config, EGL_NO_CONTEXT, version);
    assert(eglMakeCurrent(display, surface, surface, context));
    GLRenderer renderer = {0};
    currentRenderer = &renderer;
    GLClientState_init(&renderer.clientState, NULL);
    checkPair(argv[1], "SplashVertexShader.glsl", "SplashFragmentShader.glsl");
    checkPair(argv[1], "SlateVertexShader.glsl", "SlateElementPixelShader.glsl");
    eglTerminate(display);
    return 0;
}
