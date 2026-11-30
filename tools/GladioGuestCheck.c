/* Link this ARM64 Linux client to the libGL from the bundled Gladio archive.
 * An optional argument supplies an already connected GLX test socket.
 */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>

extern int serverFd;
extern void* glXCreateContext(void* display, void* visual, void* share, int direct);
extern int glXMakeCurrent(void* display, unsigned long window, void* context);
extern void glXDestroyContext(void* display, void* context);
extern void glGetIntegerv(unsigned int name, int* value);
extern void glClearColor(float red, float green, float blue, float alpha);
extern void glClear(unsigned int mask);
extern void glReadPixels(int x, int y, int width, int height, unsigned int format, unsigned int type, void* pixels);

extern void glGenTextures(int count, unsigned int* ids);
extern void glBindTexture(unsigned int target, unsigned int id);
extern void glTexParameteri(unsigned int target, unsigned int pname, int value);
extern void glCompressedTexImage2D(unsigned int target, int level, unsigned int format,
                                   int width, int height, int border, int bytes, const void* data);
extern void glGetTexLevelParameteriv(unsigned int target, int level, unsigned int name, int* value);
extern void glGetCompressedTexImage(unsigned int target, int level, void* data);
extern void glDeleteTextures(int count, const unsigned int* ids);

static int checkTextureLevels(void) {
    const unsigned int target = 0x0de1;  // GL_TEXTURE_2D
    const unsigned int dxt1 = 0x83f0;    // GL_COMPRESSED_RGB_S3TC_DXT1_EXT
    const unsigned int imageSize = 0x86a0;  // GL_TEXTURE_COMPRESSED_IMAGE_SIZE
    const uint64_t red[] = {0xf800, 0xf800, 0xf800, 0xf800};
    const uint64_t green = 0x07e0;
    unsigned int id;
    glGenTextures(1, &id);
    glBindTexture(target, id);
    glTexParameteri(target, 0x813d /* GL_TEXTURE_MAX_LEVEL */, 1);
    glCompressedTexImage2D(target, 0, dxt1, 7, 7, 0, sizeof(red), red);
    glCompressedTexImage2D(target, 1, dxt1, 3, 3, 0, sizeof(green), &green);
    int base = 0, mip = 0;
    glGetTexLevelParameteriv(target, 0, imageSize, &base);
    glGetTexLevelParameteriv(target, 1, imageSize, &mip);
    if (base != sizeof(red) || mip != sizeof(green)) {
        printf("Unexpected compressed texture sizes %d, %d\n", base, mip);
        return 0;
    }
    uint16_t blocks[4] = {0};
    glGetCompressedTexImage(target, 1, blocks);
    glDeleteTextures(1, &id);
    // DXT1 stores its two RGB565 endpoints first. This mip contains green only.
    return (blocks[0] & 0x07e0) > 0x0600 || (blocks[1] & 0x07e0) > 0x0600;
}

int main(int argc, char** argv) {
    if (argc == 2) serverFd = atoi(argv[1]);
    void* context = glXCreateContext(NULL, NULL, NULL, 1);
    if (!context || !glXMakeCurrent(NULL, 0x10203, context)) return 1;
    int maxTexture = 0;
    glGetIntegerv(0x0d33 /* GL_MAX_TEXTURE_SIZE */, &maxTexture);
    if (maxTexture <= 0) return 2;
    glClearColor(0.25f, 0.5f, 0.75f, 1.0f);
    glClear(0x4000 /* GL_COLOR_BUFFER_BIT */);
    unsigned char pixel[4] = {0};
    glReadPixels(0, 0, 1, 1, 0x1908 /* GL_RGBA */, 0x1401 /* GL_UNSIGNED_BYTE */, pixel);
    printf("Gladio texture limit %d, RGBA %u %u %u %u\n", maxTexture, pixel[0], pixel[1], pixel[2], pixel[3]);
    if (!checkTextureLevels()) return 5;
    puts("Gladio returned the expected 7x7 and 3x3 DXT1 sizes and green mip data.");
    if (!glXMakeCurrent(NULL, 0, NULL)) return 3;
    glXDestroyContext(NULL, context);
    return abs(pixel[0] - 64) <= 1 && abs(pixel[1] - 128) <= 1 &&
           abs(pixel[2] - 191) <= 1 && pixel[3] == 255 ? 0 : 4;
}
