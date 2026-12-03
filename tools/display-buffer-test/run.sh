#!/usr/bin/env bash
# Run the released and candidate buffer paths against the same real ARM64 Android kernel.
set -euo pipefail
src="$PWD/app/src/main/java/com/winlator/xserver"
tests="$PWD/tools/display-buffer-test"
work=$(mktemp -d)
cd "$work"
fetch() { curl -fsSL --retry 2 "$1" -o "$2"; }
fetch https://github.com/bdredenbach/Nth-Game-Desk/releases/download/v0.1.45/Nth-Game-Desk-0.1.45.apk GameDesk.apk
echo '3c187adfb3bea4c356ed010572d64865e9c805241fedca682192307cfc4bea94  GameDesk.apk' | sha256sum -c -
fetch https://github.com/pxb1988/dex2jar/releases/download/v2.4/dex-tools-v2.4.zip d2j.zip
echo 'ee7c45eb3c1d2474a6145d8d447e651a736a22d9664b6d3d3be5a5a817dda23a  d2j.zip' | sha256sum -c -
fetch https://dl.google.com/android/repository/platform-35_r02.zip platform.zip
fetch https://dl.google.com/android/repository/build-tools_r35_linux.zip build.zip
unzip -q platform.zip android-35/android.jar
unzip -q build.zip android-15/lib/d8.jar
unzip -q d2j.zip
unzip -q GameDesk.apk 'classes*.dex' 'lib/arm64-v8a/*'
zip -0q dexes.zip classes*.dex
java -Xmx1g -cp 'dex-tools-v2.4/lib/*' com.googlecode.dex2jar.tools.Dex2jarCmd -nc -o api.jar dexes.zip
mkdir compat loader probe patch
classpath=android-35/android.jar:compat:api.jar
compile() { javac --release 8 -cp "$classpath" -d "$@"; }
compile compat "$src/XResourceManager.java"
compile loader "$tests/ProbeLoader.java"
compile probe "$tests/BufferProbe.java"
compile patch "$src/Drawable.java" "$src/DrawableManager.java" "$src/extensions/DRI3Extension.java"
for part in loader probe patch; do
    jar cf "$part.jar" -C "$part" .
    java -cp android-15/lib/d8.jar com.android.tools.r8.D8 --min-api 28 --lib android-35/android.jar --output "$part-dex.jar" "$part.jar"
done
remote=/data/local/tmp/game-desk-check
adb shell mkdir -p "$remote/lib"
adb push loader-dex.jar probe-dex.jar patch-dex.jar GameDesk.apk "$remote/"
adb push lib/arm64-v8a/. "$remote/lib/"
adb shell "chmod 444 $remote/*.jar"
adb shell chmod 444 "$remote/GameDesk.apk"
for variant in released patched; do
    path="$remote/probe-dex.jar:$remote/GameDesk.apk"
    if [ "$variant" = patched ]; then path="$remote/patch-dex.jar:$path"; fi
    adb shell "CLASSPATH=$remote/loader-dex.jar LD_LIBRARY_PATH=$remote/lib app_process /system/bin ProbeLoader $path $remote/lib $variant"
done
