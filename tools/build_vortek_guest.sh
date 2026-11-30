#!/usr/bin/env bash
# Rebuild the ARM64 Linux library used by Wine. The Android renderer is built by Gradle.
# Usage: build_vortek_guest.sh /path/to/brunodev85/vortek [extra cross-compiler flags]
set -euo pipefail
upstream=${1:?Pass a local checkout of https://github.com/brunodev85/vortek}
shift
project=$(cd "$(dirname "$0")/.." && pwd)
renderer="$project/app/src/main/cpp/vortekrenderer/include"
revision=a7746fbd72882aaf1d1d87d96a36fa6650e454b9
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/source" "$work/package/usr/lib" "$work/package/usr/share/vulkan/icd.d"
git -C "$upstream" archive "$revision" | tar -xf - -C "$work/source"
guest="$work/source"
for header in vortek_serializer.h request_codes.h ring_buffer_pool.h; do
    diff -q --strip-trailing-cr "$guest/include/$header" "$renderer/$header"
done
sed -i 's@/data/data/com\.winlator/@/data/data/com.nthwinpc/@g' "$guest/include/"{vortek,winlator}.h
output="$work/package/usr/lib/libvulkan_vortek.so"
"${CC:-aarch64-linux-gnu-gcc}" "$@" -std=gnu17 -O2 -fPIC -shared -pthread \
    -Wno-discarded-qualifiers -Wl,-Bsymbolic,-soname,libvulkan_vortek.so -DVK_USE_PLATFORM_XLIB_KHR \
    -I"$guest/include" -I"$renderer" -I"${VULKAN_HEADERS:-/usr/include/vulkan}" "$guest"/src/*.c -o "$output"
"${STRIP:-aarch64-linux-gnu-strip}" --strip-unneeded "$output"
sed 's@/data/data/com\.winlator/@/data/data/com.nthwinpc/@g' "$guest/vortek_icd.aarch64.json" \
    > "$work/package/usr/share/vulkan/icd.d/vortek_icd.aarch64.json"
asset="$project/app/src/main/assets/graphics_driver/vortek-2.1-nth1.tzst"
tar --sort=name --mtime=@0 --owner=0 --group=0 --numeric-owner -cf - -C "$work/package" . \
    | zstd -q -19 -T1 -o "$work/driver.tzst"
install -m 644 "$work/driver.tzst" "$asset"
