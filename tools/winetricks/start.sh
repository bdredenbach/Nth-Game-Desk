#!/system/bin/sh
# Run upstream Winetricks in the selected Game Desk Wine environment.
set -eu
set -o pipefail
# Keep stage updates separate from the installer transcript. A first Wine process
# can lose its pipe while the prefix starts. Retry that exit once on the same drive.
if [ "${7:-}" != attempt ]; then
    : > "$6"
    status=0
    /system/bin/sh "$0" "$@" attempt || status=$?
    if [ "$status" -ne 141 ]; then exit "$status"; fi
    message="Winetricks exited with status 141. Retrying once on the same Windows drive…"
    printf '%s\n' "$message" >> "$6"
    printf '%s\n' "$message"
    sleep 2
    exec /system/bin/sh "$0" "$@" attempt
fi
# Android mksh closes extra descriptors when it starts another shell.
exec 3>&1
exec >> "$6" 2>&1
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
# Android has already downloaded and verified both packages. Set the upstream
# downloader preference so its cache lookup does not require probing for wget.
export WINETRICKS_DOWNLOADER=curl WINETRICKS_STATS_REPORT=0
export BOX64_NOBANNER=1 BOX64_LOG=0 WINEDEBUG=-all
test -d "$WINEPREFIX/drive_c" && test -f "$WINEPREFIX/system.reg" || exit 2
stage() {
    printf '%s\n' "$1" >&3
    printf '%s\n' "$1"
}
# Winetricks replaces two DLLs before calling the installers. Preserve any newer
# registered Microsoft runtime by checking both Windows registry views first.
for arch in x86 x64; do
    if [ "$arch" = x86 ]; then view=32; else view=64; fi
    key="HKLM\\Software\\Microsoft\\VisualStudio\\14.0\\VC\\Runtimes\\$arch"
    stage "Checking the registered Microsoft $arch runtime…"
    query_status=0
    info=$("$WINE" reg query "$key" /v Version "/reg:$view") || query_status=$?
    if [ "$query_status" -eq 1 ]; then continue; fi
    if [ "$query_status" -ne 0 ]; then
        printf 'Wine registry query for %s returned %s.\n' "$arch" "$query_status"
        exit "$query_status"
    fi
    version=$(printf '%s\n' "$info" | awk '/REG_SZ/{gsub(/[^0-9.]/,"",$NF);if (!seen++) print $NF}')
    if awk -v v="$version" 'BEGIN{split(v,a,".");exit !(a[1]+0>14 || (a[1]+0==14 && (a[2]+0>44 || (a[2]+0==44 && a[3]+0>35211))))}'; then
        printf 'Keeping the existing Microsoft %s runtime %s; the bundled recipe supplies 14.44.35211.\n' "$arch" "$version"
        exit 20
    fi
done
# --force lets Repair revisit a prefix with a previously registered runtime.
stage "Winetricks is checking the Windows drive…"
marker="$TMPDIR/winetricks-started"
touch "$marker"
status=0
"$bin/busybox" ash "$bin/winetricks" --unattended --force vcrun2022 2>&1 | while IFS= read -r line; do
    printf '%s\n' "$line"
    case "$line" in "NTH_STAGE "*) printf '%s\n' "${line#NTH_STAGE }" >&3 ;; esac
done || status=$?
# The Microsoft bootstrapper logs the full Windows result even when Wine returns a Unix exit status.
find "$WINEPREFIX/drive_c/users" -type f -iname 'dd_vcredist*.log' -newer "$marker" ! -name '*_vcRuntime*' | while IFS= read -r file; do
    grep -iaE 'Exit code:|Apply complete, result:' "$file" | tail -2 || true
done
[ "$status" -eq 0 ] || exit "$status"
printf '%s\n' "Checking the installed Microsoft DLLs…" >&3
cd "$WINEPREFIX/drive_c/windows"
sha256sum -c <<'HASHES'
97e71a3c697fb1ab3af777db39009e4602525e8c3aff0837ecc7031cba188165  syswow64/msvcp140.dll
2a5365e03cc6e78b408dfca81537f3734bf3d7cf9cc13ae33204dfbc641dbe43  syswow64/msvcp140_2.dll
a9d7732a3c3de09f0601a7fa2555093dcb49f08e2fc62a86091461f0f38393ed  syswow64/vcruntime140.dll
0f885b509a685d2bbfa652fed26b5fb31d88fbdab0a978c641d1c7b8aa460aa9  system32/msvcp140.dll
3ea06f0ee098b4823cb79599df3780e7f23cce52c19aac31d2a0d47efe33a5e9  system32/msvcp140_2.dll
d5e4d9a3e835fa679450145d6a7d94e36573a509317111904d9b3712c30d9066  system32/vcruntime140.dll
HASHES
stage "Visual C++ files verified. Closing the setup session…"
"$WINE" wineboot --end-session --shutdown
if [ "${NTH_FIRST_SETUP:-0}" = 1 ]; then
    stage "Saving installed programs to the Windows registry…"
    # wineboot can return while Wine's services still own the registry. This is
    # a dedicated setup session. Request server shutdown on this prefix and wait
    # for Wine to finish writing its hives before Android tears down the display.
    "$WINESERVER" -k || true
    /system/bin/timeout 45 "$WINESERVER" -w
    for product in 'Wine Gecko (32-bit)' 'Wine Gecko (64-bit)' 'Wine Mono Runtime' 'Wine Mono Windows Support' 'Microsoft Visual C++ 2010  x86 Redistributable'; do
        if ! grep -Fiq "$product" "$WINEPREFIX/system.reg" "$WINEPREFIX/user.reg"; then
            stage "Windows could not verify the saved registration for $product."
            exit 1
        fi
    done
    stage "Installed programs verified on the Windows drive."
fi
