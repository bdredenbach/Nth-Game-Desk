#!/usr/bin/env bash
# Run from a full Git clone. All writes go to a new directory or normal tool caches.
set -euo pipefail
cd "$(dirname "$0")"
base=79b2a72721400cdd0e57fffcd64787686b7b3272
expected_tree=62d6303440e30e804cfa57c675e2b68d101025f2
case "${1:-check}" in
  check) [[ $# -le 1 ]] || exit 2 ;;
  build) [[ $# -eq 2 && -n "$2" ]] || { echo "Pass a new output directory" >&2; exit 2; } ;;
  *) echo "Usage: bash rebuild.sh [check | build NEW_DIRECTORY]" >&2; exit 2 ;;
esac
actual=$(git rev-parse --verify "$base^{tree}")
[[ "$actual" == "$expected_tree" ]] || { echo "Source tree mismatch" >&2; exit 1; }
git fsck --full --no-dangling "$base"
for file in 'gradlew' \
            'gradle/wrapper/gradle-wrapper.jar' \
            'gradle/wrapper/gradle-wrapper.properties' \
            'app/build.gradle' \
            'app/src/main/AndroidManifest.xml' \
            'tools/windows11/prepare.py' \
            '.github/workflows/windows11.yml'
do
  [[ "$(git cat-file -t "$base:$file")" == blob && "$(git cat-file -s "$base:$file")" -gt 0 ]] || {
    echo "Required file missing or empty: $file" >&2
    exit 1
  }
done
echo "Verified pinned Git source for Nth-Game-Desk at $base"
[[ "${1:-check}" == build ]] || exit 0
out=$2
[[ "$out" == /* ]] || out="$PWD/$out"
mkdir -- "$out"
git archive --format=tar "$base" | tar -xf - -C "$out"
cd "$out"
bash gradlew --no-daemon :app:assembleDebug
test -s 'app/build/outputs/apk/debug/app-debug.apk'
echo "Debug APK: $PWD/app/build/outputs/apk/debug/app-debug.apk"
if command -v apksigner >/dev/null; then
  apksigner verify --print-certs 'app/build/outputs/apk/debug/app-debug.apk'
else
  echo 'Use the Android SDK apksigner to verify the debug certificate before testing.'
fi
