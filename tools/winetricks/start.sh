#!/system/bin/sh
# Run upstream Winetricks in the selected Game Desk Wine environment.
set -eu
exec > "$6" 2>&1
bin=$1
export WT_TOOLS="$bin"
export WT_WINE_DIR="$2"
export WT_BOX64="$3"
export WINEPREFIX="$4" W_CACHE="$5"
export WINE="$bin/wine" WINE64="$bin/wine" WINESERVER="$bin/wineserver"
export WINE_BINDIR="$WT_WINE_DIR" WINETRICKS_LATEST_VERSION_CHECK=disabled
export WINE_BIN="$WT_WINE_DIR/wine" WINESERVER_BIN="$WT_WINE_DIR/wineserver"
export LOGNAME=xuser USERNAME=xuser LANG=C LC_ALL=C
export PATH="$bin/applets:$bin:$PATH:/system/bin"
export BOX64_NOBANNER=1 BOX64_LOG=0 WINEDEBUG=-all
test -d "$WINEPREFIX/drive_c" && test -f "$WINEPREFIX/system.reg" || exit 2
# --force lets Repair revisit a prefix with a previously registered runtime.
exec "$bin/busybox" ash "$bin/winetricks" --unattended --force vcrun2022
