#ifndef GLADIO_COMPRESSED_TEXTURE_H
#define GLADIO_COMPRESSED_TEXTURE_H

#include <limits.h>
#include "gladio.h"
#include "thread_pool.h"

static inline int getCompressedImageSize(uint32_t format, int width, int height) {
    if (width <= 0 || height <= 0) return 0;
    int blockSize;
    switch (format) {
        case GL_COMPRESSED_RGB_S3TC_DXT1_EXT:
        case GL_COMPRESSED_RGBA_S3TC_DXT1_EXT: blockSize = 8; break;
        case GL_COMPRESSED_RGBA_S3TC_DXT3_EXT:
        case GL_COMPRESSED_RGBA_S3TC_DXT5_EXT: blockSize = 16; break;
        default: return 0;
    }
    uint64_t blocksWide = ((uint64_t)width + 3) / 4;
    uint64_t blocksHigh = ((uint64_t)height + 3) / 4;
    uint64_t bytes = blocksWide * blocksHigh * blockSize;
    return bytes <= INT_MAX ? (int)bytes : 0;
}

extern void compressTexImage2D(uint32_t format, int width, int height, void* imageData, void* compressedData);
extern void* decompressTexImage2D(uint32_t format, int width, int height, void* imageData, ThreadPool* threadPool);

#endif
