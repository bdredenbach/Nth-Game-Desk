# Open the bundled installer on the Pixel. Verify the Windows drive before an optional live launcher test.
[CmdletBinding()]
param([string]$Serial = $env:ANDROID_SERIAL, [scriptblock]$Capture)

$ErrorActionPreference = 'Stop'
$pkg = 'com.nthwinpc'
$adb = (Get-Command adb -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1).Source
if (!$adb) {
    foreach ($sdk in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA\Android\Sdk")) {
        if ($sdk -and (Test-Path -LiteralPath "$sdk/platform-tools/adb.exe")) { $adb = "$sdk/platform-tools/adb.exe"; break }
    }
}
if (!$adb) { throw 'Install Android SDK Platform-Tools on the laptop first.' }
if (!$Serial) {
    $devices = @(& $adb devices | ForEach-Object { if ($_ -match '^(\S+)\s+device$') { $Matches[1] } })
    if ($devices.Count -ne 1) { throw 'Connect one unlocked Pixel and accept its USB debugging prompt, or pass -Serial.' }
    $Serial = $devices[0]
}
function Read-Drive([string]$command) {
    $rows = @($command | & $adb -s $Serial shell "tr -d '\r' | run-as $pkg sh")
    if ($LASTEXITCODE -ne 0) { throw 'Could not read the Game Desk drive over ADB.' }
    $rows
}

# Use the same preference as the PC games shelf. Other containers can have their own Epic install.
$pref = Read-Drive "grep 'name=`"container`"' shared_prefs/games.xml"
if ("$pref" -notmatch '<int\s+name="container"\s+value="([1-9]\d{0,8})"') { throw 'The existing Nth Games drive could not be identified.' }
$id = $Matches[1]
$base = Read-Drive 'pwd -P'
if ("$base" -notmatch '^/data/(?:user/\d+|data)/com\.nthwinpc$') { throw 'Could not identify the Game Desk data directory.' }
$wine = "files/rootfs/home/xuser-$id/.wine"
$inventory = @'
cd WINE_PREFIX || exit 1
if [ ! -d drive_c ]; then exit 1; fi
if [ -r system.reg ]; then
  if grep -iqF '[System\\CurrentControlSet\\Services\\EpicOnlineServices]' system.reg; then echo REG_PRESENT; else echo REG_ABSENT; fi
else echo REG_UNKNOWN; fi
for pf in 'Program Files (x86)' 'Program Files'; do
  dir="drive_c/$pf/Epic Games/Launcher/Portal/Extras/EOS"
  if [ -f "$dir/EpicOnlineServicesInstaller.exe" ]; then echo "INSTALLER:$pf"; fi
  if [ -s "drive_c/$pf/Epic Games/Epic Online Services/service/EpicOnlineServicesHost.exe" ]; then echo HOST_PRESENT; fi
done
'@
$inventory = $inventory.Replace('WINE_PREFIX',$wine)
function Show-Inventory([string]$label, [string[]]$rows) {
    $hostPresent = $rows -contains 'HOST_PRESENT'
    $registry = if ($rows -contains 'REG_PRESENT') { 'present' } elseif ($rows -contains 'REG_ABSENT') { 'absent' } else { 'unreadable' }
    Write-Output ("{0} | EpicOnlineServices host file present = {1}; Wine service registration = {2}" -f $label,$hostPresent,$registry)
}
function Confirm-Installed([string[]]$rows) {
    return ($rows -contains 'HOST_PRESENT' -and $rows -contains 'REG_PRESENT')
}

$before = @(Read-Drive $inventory)
Show-Inventory 'Before setup' $before
if (!(Confirm-Installed $before)) {
    $location = $before | Where-Object { $_ -in @('INSTALLER:Program Files (x86)','INSTALLER:Program Files') } | Select-Object -First 1
    if (!$location) { throw 'The bundled EOS installer was not found on the active drive. Keep Epic closed.' }
    $pf = $location.Substring(10)
    $dir = "$base/$wine/drive_c/$pf/Epic Games/Launcher/Portal/Extras/EOS"
    $clock = & $adb -s $Serial shell date +%s
    if ($LASTEXITCODE -ne 0 -or "$clock" -notmatch '^\d{10}$') { throw 'Could not read the Pixel clock.' }

    Write-Host 'Opening the EOS folder in Game Desk on your Pixel.'
    $activity = & $adb -s $Serial shell "am start -W -n $pkg/com.winlator.MainActivity --ei container_id $id --es start_path '$dir'"
    if ($LASTEXITCODE -ne 0 -or "$activity" -match 'Error|Exception') {
        Write-Host 'The folder could not be opened automatically.'
    }
    Write-Host "If needed: Game Desk > Containers > Nth Games > three dots > File Manager > C: > $pf > Epic Games > Launcher > Portal > Extras > EOS."
    Write-Host 'On the Pixel, tap the run arrow for EpicOnlineServicesInstaller.exe and finish any Windows setup prompts.'
    Write-Host 'When setup finishes, close the Windows session if it is still open. If setup shows an error, keep its exact wording.'
    $null = Read-Host 'Then press Enter here to check the Windows drive'
    $after = @(Read-Drive $inventory)
    Show-Inventory 'After setup' $after

    # Read only recognized codes from EOS logs modified since this operation began.
    $logs = @'
cd WINE_PREFIX/drive_c || exit 1
for dir in "ProgramData/Epic/EpicOnlineServices/InstallHelper/Logs" \
 "ProgramData/Epic/EpicOnlineServices/EpicOnlineServicesHost/Logs" \
 "users/xuser/AppData/Local/Epic Games/Epic Online Services/InstallHelper/Logs" \
 "users/xuser/AppData/Local/Epic Games/Epic Online Services/EpicOnlineServicesHost/Logs"; do
  for f in "$dir"/*.log; do
    [ -f "$f" ] || continue
    t=$(stat -c %Y "$f") || continue
    [ "$t" -ge START_TIME ] || continue
    tail -c 65536 "$f"
  done
done
'@
    $findings = [Collections.Generic.HashSet[string]]::new()
    Read-Drive ($logs.Replace('WINE_PREFIX',$wine).Replace('START_TIME',"$clock")) | ForEach-Object {
        # These are observations from recently written files. Old lines can remain in an appended log.
        if ($_ -match '\bApplication finished with code\s+(-?\d{1,10})\b') { [void]$findings.Add("EOS log | recorded process result $($Matches[1])") }
        if ($_ -match '\b(CreateService|StartService|SetEntriesInAcl|OpenSCManager|OpenService)\w*\s+failed(?: with)?(?: error| code)?\s*[:=]?\s*(0x[0-9a-f]{1,8}|\d{1,10})\b') {
            [void]$findings.Add("EOS log | $($Matches[1]) failed, code $($Matches[2])")
        }
        if ($_ -match '\b(?:HRESULT|error code|MSI returned)\s*[:=]?\s*(0x[0-9a-f]{8}|1603|1618|3010)\b') { [void]$findings.Add("EOS log | diagnostic code $($Matches[1])") }
    }
    $findings | Sort-Object
    if (!(Confirm-Installed $after)) {
        Write-Output 'Setup unconfirmed. Keep Epic closed and share this report with any message shown by the installer.'
        return
    }
}
Write-Output 'The EOS host file and Wine service registration are present. The launcher will check whether it accepts this version.'
if ($Capture) {
    Write-Host 'Return to PC games on the phone. Leave Epic closed for now.'
    $null = Read-Host 'When the PC games shelf is visible, press Enter here to arm the live capture'
    & $Capture -Serial $Serial -Watch
}
