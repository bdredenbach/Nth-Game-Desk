# Run the bundled installer with its product ID on the Pixel. Verify the Windows drive before an optional live launcher test.
[CmdletBinding()]
param([string]$Serial = $env:ANDROID_SERIAL, [scriptblock]$Capture, [string]$PreviousReport, [string]$LogCopyDirectory)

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
    if ($LASTEXITCODE -ne 0) { throw 'The operation on the Game Desk drive did not complete over ADB.' }
    $rows
}

# Use the same preference as the PC games shelf. Other containers can have their own Epic install.
$pref = Read-Drive "grep 'name=`"container`"' shared_prefs/games.xml"
if ("$pref" -notmatch '<int\s+name="container"\s+value="([1-9]\d{0,8})"') { throw 'The existing Nth Games drive could not be identified.' }
$id = $Matches[1]
$wine = "files/rootfs/home/xuser-$id/.wine"
function Read-InstallLogs([long]$from, [long]$until) {
    $toolDir = if ($PSScriptRoot) { $PSScriptRoot } else { $env:NTH_EOS_SETUP_DIR }
    $reader = [scriptblock]::Create([IO.File]::ReadAllText((Join-Path $toolDir 'Read-EpicInstallLogs.ps1')))
    & $reader -ReadDrive ${function:Read-Drive} -Wine $wine -From $from -Until $until -CopyDirectory $LogCopyDirectory
}
if ($PreviousReport) {
    $file = Get-Item -LiteralPath $PreviousReport
    if ($file.Name -notmatch '^Epic-EOS-setup-report-(\d{8}-\d{6}-\d{3})\.txt$') { throw 'Select the original Epic-EOS-setup-report text file.' }
    $localStart = [DateTime]::ParseExact($Matches[1],'yyyyMMdd-HHmmss-fff',[Globalization.CultureInfo]::InvariantCulture,[Globalization.DateTimeStyles]::AssumeLocal)
    if ([IO.File]::ReadAllText($file.FullName) -notmatch '(?m)^Windows EOS install command returned (-?\d{1,10})\.') { throw 'The selected report has no Windows EOS install return code.' }
    $returnCode = $Matches[1]
    $started = [DateTimeOffset]$localStart
    $end = [DateTimeOffset]$file.LastWriteTime
    # Copied or downloaded reports can acquire a new modification time.
    if ($end -lt $started -or $end -gt $started.AddHours(1)) { $end = $started.AddMinutes(10) }
    $from = $started.AddSeconds(-15)
    $until = $end.AddSeconds(15)
    Write-Output "Saved EOS install result $returnCode. Checking files modified between $($from.ToString('yyyy-MM-dd HH:mm:ss zzz')) and $($until.ToString('HH:mm:ss zzz'))."
    Write-Output 'Times below are file modification times. Appended logs can contain earlier entries.'
    Read-InstallLogs $from.ToUnixTimeSeconds() $until.ToUnixTimeSeconds()
    return
}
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
    $clock = & $adb -s $Serial shell date +%s
    if ($LASTEXITCODE -ne 0 -or "$clock" -notmatch '^\d{10}$') { throw 'Could not read the Pixel clock.' }

    $attempt = [guid]::NewGuid().ToString('N').Substring(0,12)
    $folder = "NthEOS-$attempt"
    $label = "Install Epic Online Services $attempt"
    $dos = "C:\$folder"
    $work = "$wine/drive_c/$folder"
    $link = "$wine/drive_c/users/xuser/Desktop/$label.desktop"

    # Game Desk's Shortcuts screen passes execArgs to cmd.exe in this container.
    # Four backslashes in the desktop entry decode to one DOS path separator.
    $shortcut = @"
[Desktop Entry]
Type=Application
Name=$label
Exec=wine C:\\\\windows\\\\system32\\\\cmd.exe

[Extra Data]
execArgs=/d /c $dos\setup.cmd
"@
    $batch = @"
@echo off
setlocal
if exist $dos\started.txt exit /b 1
>$dos\started.txt echo started
cd /d "C:\$pf\Epic Games\Launcher\Portal\Extras\EOS" || goto missing
if not exist EpicOnlineServicesInstaller.exe goto missing
>$dos\requested.txt echo requested
start "" /wait EpicOnlineServicesInstaller.exe /install productId=EpicGamesLauncher
set "eos_result=%errorlevel%"
>$dos\result.tmp echo %eos_result%
move /y $dos\result.tmp $dos\result.txt >nul
exit /b %eos_result%
:missing
>$dos\missing.txt echo missing
exit /b 1
"@
    $batchBytes = [Text.Encoding]::ASCII.GetBytes(($batch -replace '\r?\n',"`r`n") + "`r`n")
    $linkBytes = [Text.Encoding]::ASCII.GetBytes(($shortcut -replace '\r?\n',"`n") + "`n")
    # The shortcut is only made visible once the complete batch is ready.
    $stage = @"
set -e
umask 077
mkdir '$work'
printf '%s' '$([Convert]::ToBase64String($batchBytes))' | base64 -d > '$work/setup.cmd'
printf '%s' '$([Convert]::ToBase64String($linkBytes))' | base64 -d > '$work/shortcut.tmp'
test ! -e '$link'
mv '$work/shortcut.tmp' '$link'
"@
    Read-Drive $stage
    Write-Output "EOS setup attempt $attempt | /install productId=EpicGamesLauncher"
    Write-Host "On your Pixel, open Game Desk > menu > Shortcuts. Find '$label'."
    $null = Read-Host 'When you can see the shortcut, press Enter on the laptop BEFORE tapping Play'
    Write-Host "READY - Tap Play beside '$label' once. Keep USB connected. The laptop watches for up to one minute."
    $watch = @'
cd 'WORK_DIR' || exit 1
i=0
while [ "$i" -lt 60 ]; do
  [ ! -f result.txt ] && [ ! -f missing.txt ] || break
  ps -A -o UID,NAME 2>/dev/null | awk -v u="$(id -u)" '$1==u {
    n=tolower($2); sub(/^.*[\\\/]/,"",n)
    if (n=="epiconlineservicesinstaller.exe") print "INSTALLER_PROCESS"
  }'
  i=$((i+1))
  sleep 1
done
'@
    $sample = @(Read-Drive ($watch.Replace('WORK_DIR',$work)))
    if ($sample -contains 'INSTALLER_PROCESS') { Write-Output 'Android sampled the EOS installer process during this attempt.' }
    Write-Host 'Once the Windows session closes or the installer finishes, return to the Game Desk menu.'
    $null = Read-Host 'Then press Enter here to save the setup result'
    $readResult = @"
cd '$work' || exit 1
if [ -f started.txt ]; then echo BATCH_STARTED; fi
if [ -f requested.txt ]; then echo INSTALL_REQUESTED; fi
if [ -f missing.txt ]; then echo INSTALLER_MISSING; fi
if [ -f result.txt ]; then head -c 32 result.txt; fi
"@
    $evidence = @(Read-Drive $readResult)
    $result = $null
    if ($evidence -notcontains 'BATCH_STARTED') {
        Write-Output 'Wine did not record the setup command starting.'
    } elseif ($evidence -contains 'INSTALLER_MISSING') {
        Write-Output 'The Windows command started but could not find the bundled installer in its working directory.'
    } elseif ($evidence -contains 'INSTALL_REQUESTED') {
        Write-Output 'Wine reached the EOS installer launch command.'
        $result = $evidence | ForEach-Object { if ($_.Trim() -match '^-?\d{1,10}$') { $_.Trim() } } | Select-Object -First 1
        if ($null -ne $result) { Write-Output "Windows EOS install command returned $result." }
        else { Write-Output 'The Windows EOS install command did not record a return code before the drive check.' }
    } else { Write-Output 'The setup command started but did not record reaching the installer.' }
    $after = @(Read-Drive $inventory)
    Show-Inventory 'After setup' $after

    $finished = & $adb -s $Serial shell date +%s
    if ($LASTEXITCODE -ne 0 -or "$finished" -notmatch '^\d{10}$') { throw 'Could not read the Pixel clock at the end of setup.' }
    Read-InstallLogs ([long]$clock) ([long]$finished)
    # Each file belongs to this attempt. Preserve the batch if its command may still be running.
    Read-Drive "rm -f '$link'"
    if (($null -ne $result) -or ($evidence -contains 'INSTALLER_MISSING') -or ($evidence -notcontains 'BATCH_STARTED')) {
        Read-Drive "cd '$work' && rm -f setup.cmd started.txt requested.txt missing.txt result.tmp result.txt && cd .. && { rmdir '$folder' 2>/dev/null || :; }"
    }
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
