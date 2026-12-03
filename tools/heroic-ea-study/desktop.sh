#!/usr/bin/env bash
# Isolated guest, no Epic or EA credentials. Test Heroic's runner and installer arguments.
set -euo pipefail
mkdir -p evidence
dest="$RUNNER_TEMP/heroic-ea"
mkdir -p "$dest"
root="$PWD"
cd "$dest"
sudo dpkg --add-architecture i386
sudo apt-get update -qq
curl -fsSLo umu.deb https://github.com/Open-Wine-Components/umu-launcher/releases/download/1.4.4/python3-umu-launcher_1.4.4-1_amd64_ubuntu-noble.deb
sudo apt-get install -y ./umu.deb xvfb x11-utils imagemagick mesa-vulkan-drivers libgl1-mesa-dri
release=https://github.com/GloriousEggroll/proton-ge-custom/releases/download/GE-Proton11-16
file=GE-Proton11-16-x86_64.tar.gz
curl -fsSLO --retry 2 "$release/$file"
curl -fsSLo runner.sum "$release/GE-Proton11-16-x86_64.sha512sum"
sha512sum -c runner.sum
tar -xzf "$file"
export PROTONPATH="$(dirname "$(find "$dest" -path '*/proton' -type f -print -quit)")"
export WINEPREFIX="$dest/prefix" GAMEID=umu-0 STORE=egs PROTON_VERB=run
export DISPLAY=:51 XDG_RUNTIME_DIR="$dest/xdg"
mkdir -p "$XDG_RUNTIME_DIR"
chmod 700 "$XDG_RUNTIME_DIR"
Xvfb :51 -screen 0 1024x768x24 -nolisten tcp > "$root/evidence/xvfb.log" 2>&1 &
for i in $(seq 1 25); do xdpyinfo >/dev/null 2>&1 && break; sleep 1; done
ea=https://origin-a.akamaihd.net/EA-Desktop-Client-Download/installer-releases
curl -fsSLO --retry 2 "$ea/EAappInstaller.exe"
curl -fsSLO --retry 2 "$ea/EAapp-13.841.0.6354-16945002.msi"
echo '9d3b76e5872ec4e2cb272c98a1f076abda7b2ae24aae4c2c267f5f2f6f7d87b1  EAappInstaller.exe' | sha256sum -c -
echo '700bb884ebc38b5cf5fe921e6bc862a885d5c58c6be12b5d37f25a8808744d91  EAapp-13.841.0.6354-16945002.msi' | sha256sum -c -
set +e
runner=(umu-run)
timeout -k 10 300 "${runner[@]}" reg.exe add 'HKEY_CLASSES_ROOT\com.epicgames.launcher' /f > "$root/evidence/runner-init.log" 2>&1
init=$?
echo "Prefix initialization status $init"
tail -12 "$root/evidence/runner-init.log"
if [ "$init" != 0 ]; then
  echo 'Testing Heroic’s direct Proton fallback in a separate prefix'
  export STEAM_COMPAT_DATA_PATH="$dest/direct" STEAM_COMPAT_CLIENT_INSTALL_PATH="$dest/steam"
  export WINEPREFIX="$STEAM_COMPAT_DATA_PATH/pfx"
  mkdir -p "$STEAM_COMPAT_DATA_PATH" "$STEAM_COMPAT_CLIENT_INSTALL_PATH"
  runner=("$PROTONPATH/proton" run)
  timeout -k 8 120 "${runner[@]}" reg.exe add 'HKCR\com.epicgames.launcher' /f > "$root/evidence/direct-init.log" 2>&1
  init=$?
  echo "Direct GE-Proton prefix status $init"
  tail -12 "$root/evidence/direct-init.log"
fi
if [ "$init" != 0 ]; then
  echo 'Testing Ubuntu Wine on X11 in a separate prefix'
  sudo apt-get install -y wine wine64 wine32:i386 || exit 1
  export WINEPREFIX="$dest/distro-wine"
  runner=(wine)
  timeout -k 8 120 "${runner[@]}" reg.exe add 'HKCR\com.epicgames.launcher' /f > "$root/evidence/distro-init.log" 2>&1
  init=$?
  echo "Ubuntu Wine prefix status $init"
  tail -12 "$root/evidence/distro-init.log"
fi
if [ "$init" != 0 ]; then exit 1; fi
timeout -k 8 185 "${runner[@]}" "$dest/EAappInstaller.exe" EAX_LAUNCH_CLIENT=0 IGNORE_INSTALLED=1 /quiet /norestart /log 'C:\ea-bundle.log' > "$root/evidence/setup-output.log" 2>&1 &
install=$!
sleep 32
import -window root "$root/evidence/setup-32.png"
wait "$install"; res=$?
echo "EA bundle command status $res"
drive=$(find -L "$WINEPREFIX" -maxdepth 2 -type d -name drive_c -print -quit)
[ -n "$drive" ] || exit 1
cp "$drive"/ea-bundle*.log "$root/evidence/" 2>/dev/null
exe=$(find "$drive" -iname EADesktop.exe -type f | head -1)
if [ -z "$exe" ]; then
 echo 'Desktop client absent after bundle'
 tail -18 "$drive/ea-bundle.log"
 exit 0
fi
echo "Installed desktop executable: $exe"
timeout -k 5 115 "${runner[@]}" "$exe" > "$root/evidence/ea-output.log" 2>&1 &
for t in 20 65; do
 sleep "$t"
 xwininfo -root -tree > "$root/evidence/desktop-$t.txt"
 import -window root "$root/evidence/desktop-$t.png"
done
find "$drive" -iname 'cef.log' -o -iname 'EADesktop.log' | while read -r path; do tail -100 "$path" > "$root/evidence/$(basename "$path")"; done
exit 0
