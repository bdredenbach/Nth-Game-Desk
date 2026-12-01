# Read a single Epic startup interval from a USB- or wireless-debugging device.
[CmdletBinding()]
param(
    [Parameter(Mandatory)] [DateTimeOffset] $StartedAt,
    [ValidateRange(1,120)] [int] $Seconds = 35,
    [string] $Serial = $env:ANDROID_SERIAL
)
$ErrorActionPreference = 'Stop'
$adb = (Get-Command adb -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1).Source
if (!$adb) {
    foreach ($sdk in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA\Android\Sdk")) {
        if ($sdk -and (Test-Path -LiteralPath "$sdk/platform-tools/adb.exe")) { $adb = "$sdk/platform-tools/adb.exe"; break }
    }
}
if (!$adb) { throw 'Android SDK Platform-Tools (adb) was not found. Use the SDK Manager in Android Studio to install Platform-Tools.' }
if (!$Serial) {
    $devices = @(& $adb devices | ForEach-Object { if ($_ -match '^(\S+)\s+device$') { $Matches[1] } })
    if ($devices.Count -ne 1) { throw 'Connect one device, unlock it, enable USB debugging, and accept the debugging prompt. For multiple devices use -Serial.' }
    $Serial = $devices[0]
}
$from = $StartedAt.ToUnixTimeSeconds()
$until = $from + $Seconds
$pkg = 'com.nthwinpc'
Write-Output ("Epic startup evidence for {0} ({1} seconds)" -f $StartedAt.ToString('yyyy-MM-dd HH:mm:ss zzz'), $Seconds)

# Check ownership independently of the debug build's ability to open its Windows drive.
$uidRow = & $adb -s $Serial shell cmd package list packages -U $pkg
if ($LASTEXITCODE -ne 0 -or "$uidRow" -notmatch 'package:com\.nthwinpc\s+uid:(\d+)\b') {
    throw 'Could not identify the Game Desk installation on this device.'
}
$appUid = [int]$Matches[1]
$shortUid = 'u{0}a{1}' -f [math]::Floor($appUid / 100000), (($appUid % 100000) - 10000)
$uidPattern = "(?i)\buid[\s=:]+$appUid\b|\b$shortUid\b"
$packagePattern = '(?<![\w.])com\.nthwinpc(?![\w.])'
$first = [long]::MaxValue
$last = 0L
$events = [Collections.Generic.HashSet[string]]::new()

# Read the circular buffers before checking files. Only normalized, owned events are printed.
& $adb -s $Serial logcat -b main -b system -b events -b crash -d -v threadtime -v epoch '*:V' | ForEach-Object {
    if ($_ -match '^\s*(\d{9,})\.(\d+)\s+\d+\s+\d+\s+[VDIWEFA]\s+(\S+?)\s*:\s*(.*)$') {
        $stamp = [long]$Matches[1]; $fraction = $Matches[2]; $tag = $Matches[3]; $msg = $Matches[4]
        if ($stamp -lt $first) { $first = $stamp }
        if ($stamp -gt $last) { $last = $stamp }
        if ($stamp -ge $from -and $stamp -lt $until -and ($msg -match $uidPattern -or $msg -match $packagePattern)) {
            $reason = switch -Regex ($tag) {
                '^(?:lmkd|lowmemorykiller)$' { if ($msg -match "\bKill(?:ing|ed)?\s+['\x22]") { 'low-memory killer recorded a kill' }; break }
                '^(?:ActivityManager|am_kill|PhantomProcessList|PhantomProcessRecord)$' {
                    if ($tag -eq 'am_kill' -or $msg -match '\bKill(?:ing|ed)\b') {
                        if ($msg -match 'trimming phantom processes') { 'Android trimmed a phantom child process' }
                        elseif ($msg -match 'excessive\s+cpu') { 'Android killed a process for excessive CPU use' }
                        elseif ($msg -match 'low memory|memory pressure') { 'Android attributed a process kill to memory pressure' }
                        elseif ($msg -match 'PhantomProcessRecord') { 'Android recorded a phantom child-process kill' }
                        else { 'Android recorded a process kill' }
                    }; break
                }
                '^am_proc_died$' { 'Android recorded process death'; break }
                '^am_crash$' { 'Android recorded an app crash'; break }
                '^(?:libc|DEBUG)$' { if ($msg -match '\b(?:Fatal signal|signal)\s+(\d{1,2})\b') { "native crash record with signal $($Matches[1])" }; break }
                '^kernel$' { if ($msg -match 'out of memory.*killed process') { 'kernel recorded an out-of-memory kill' }; break }
            }
            if ($reason) {
                $process = 'Game Desk UID or package'
                if ($msg -match '(?i)\b(EpicGamesLauncher(?:\.exe)?|EpicWebHelper(?:\.exe)?|CrashReportClient(?:\.exe)?|wineserver(?:64)?|box64|wine64(?:-preloader)?)\b') { $process = $Matches[1] }
                $row = "+$($stamp-$from).$fraction s | $tag | $reason | $process"
                if ($events.Add($row)) { Write-Output $row }
            }
        }
    }
}
if ($LASTEXITCODE -ne 0) { Write-Output 'Android log buffers could not be read.' }
elseif ($first -eq [long]::MaxValue) { Write-Output 'No timestamped Android records were readable.' }
elseif ($first -ge $until) { Write-Output 'The earliest retained Android record is after the run. This capture cannot identify the killer.' }
elseif ($last -lt $from) { Write-Output 'The retained Android records end before the selected run.' }
elseif (!$events.Count) { Write-Output 'No Game Desk kill or crash record matched in the retained Android buffers.' }

$crashes = 'files/rootfs/home/xuser-[0-9]*/.wine/drive_c/users/xuser/AppData/Local/EpicGamesLauncher/Saved/Crashes'
$scan = 'for d in ' + $crashes + '; do [ -d "$d" ] || continue; find "$d" -maxdepth 2 -name CrashContext.runtime-xml -type f -exec stat -c %Y:%n {} \;; done'
# ASCII shell text over stdin keeps old Windows PowerShell and adb quoting consistent.
$crashRows = @($scan | & $adb -s $Serial shell "tr -d '\r' | run-as $pkg sh")
if ($LASTEXITCODE -ne 0) { Write-Output 'The app-private crash folder could not be read.'; return }
$matched = 0
$checkedLogs = [Collections.Generic.HashSet[string]]::new()
foreach ($row in $crashRows) {
    if ($row -notmatch '^(\d+):(files/rootfs/home/xuser-\d+/\.wine/drive_c/users/xuser/AppData/Local/EpicGamesLauncher/Saved/Crashes/UE[A-Za-z0-9_-]*/CrashContext\.runtime-xml)$') { continue }
    $time = [long]$Matches[1]; $path = $Matches[2]
    if ($time -lt $from -or $time -ge $until) { continue }
    $body = (& $adb -s $Serial shell "run-as $pkg head -c 524288 $path | base64") -join ''
    if (!$body -or $LASTEXITCODE -ne 0) { continue }
    $bytes = [Convert]::FromBase64String($body)
    if ($bytes.Length -lt 2) { continue }
    $encoding = [Text.Encoding]::UTF8
    if ($bytes[0] -eq 255 -or $bytes[1] -eq 0) { $encoding = [Text.Encoding]::Unicode }
    elseif ($bytes[0] -eq 254 -or $bytes[0] -eq 0) { $encoding = [Text.Encoding]::BigEndianUnicode }
    $xml = $encoding.GetString($bytes)
    if ($xml -notmatch '<FGenericCrashContext>') { continue }
    $matched++
    Write-Output ("+{0} s | saved Unreal report" -f ($time-$from))
    foreach ($field in 'CrashType','ExecutableName','EngineVersion','BuildVersion') {
        if ($xml -match "<$field>([A-Za-z0-9.+_-]{1,96})</$field>") { Write-Output ("{0} = {1}" -f $field,$Matches[1]) }
    }
    $logDir = $path.Substring(0, $path.LastIndexOf('/Crashes/')) + '/Logs'
    if ($checkedLogs.Add($logDir)) {
        # Unreal's log timestamps are UTC. Include rotated logs and the next minute when needed.
        $prefixes = for ($i = 0; $i -le $Seconds + 59; $i += 60) {
            "-e '[" + $StartedAt.UtcDateTime.AddSeconds($i).ToString('yyyy.MM.dd-HH.mm', [Globalization.CultureInfo]::InvariantCulture) + "'"
        }
        $logScan = 'for f in ' + $logDir + '/EpicGamesLauncher*.log; do [ -f "$f" ] || continue; grep -hF ' +
            ($prefixes -join ' ') + ' "$f" | cut -c1-512; done'
        $latest = -1L
        $postCategory = ''
        $logScan | & $adb -s $Serial shell "tr -d '\r' | run-as $pkg sh" | ForEach-Object {
            if ($_ -match '^\[(\d{4}\.\d{2}\.\d{2}-\d{2}\.\d{2}\.\d{2}:\d{3})\]\s*(?:\[\s*\d+\])?([A-Za-z0-9_]+):') {
                $utc = [datetimeoffset]::MinValue
                if ([datetimeoffset]::TryParseExact($Matches[1], 'yyyy.MM.dd-HH.mm.ss:fff', [Globalization.CultureInfo]::InvariantCulture,
                        [Globalization.DateTimeStyles]::AssumeUniversal, [ref]$utc)) {
                    $ms = $utc.ToUnixTimeMilliseconds()
                    if ($ms -ge $from * 1000 -and $ms -lt $until * 1000 -and $ms -gt $latest) {
                        $latest = $ms
                        $postCategory = $Matches[2]
                    }
                }
            }
        }
        if ($latest -ge 0) {
            $when = [math]::Floor(($latest - $from * 1000)/1000)
            $suffix = ''
            if ($postCategory -cmatch '^Log(?:Http|Online|Init|Exit|Windows|Core|CEF3Utils|WebBrowser|CommunityPortal[A-Za-z]{0,30}|Portal[A-Za-z]{0,30}|StandaloneRenderer|Slate)$') { $suffix = " ($postCategory)" }
            Write-Output ("+{0} s | last timestamped launcher entry in this window{1}" -f $when,$suffix)
        }
    }
    if ($xml -notmatch '(?s)<ErrorMessage>(.*?)</ErrorMessage>') { Write-Output 'The report has no readable error message.'; continue }
    $message = [Net.WebUtility]::HtmlDecode($Matches[1])
    if ($message -match '(?i)ensure condition failed:\s*([^\r\n]{1,300}?)\s*\[File:') {
        $condition = $Matches[1].Trim()
        if ($condition -cmatch '^[A-Za-z0-9_().!,<>=:&|*+\[\] \t-]{1,240}$' -and $condition -notmatch '@|https?:|[A-Fa-f0-9]{20,}') {
            Write-Output "Ensure expression = $condition"
        } else { Write-Output 'The ensure expression contained free-form text and was omitted.' }
    }
    if ($message -match '(?i)\[File:[^\]\r\n]*[\\/]([A-Za-z0-9_.-]+\.(?:cpp|h|c|inl))\]\s*\[Line:\s*(\d+)\]') {
        Write-Output ("Source = {0} line {1}" -f $Matches[1],$Matches[2])
    }
    # Dynamic paths, identifiers, URLs, addresses and the raw message stay off the report.
    $terms = [regex]::Matches($message,'(?i)\b(?:EOSH|manifest|item file|missing|directory|installation|artifact|entitlement|catalog|prerequisite|registry|service|timeout|failed to (?:load|read|write|open|create))\b') |
        ForEach-Object { $_.Value.ToLowerInvariant() } | Select-Object -Unique -First 12
    if ($terms) { Write-Output ("Recognized message terms = " + ($terms -join ', ')) }
}
if (!$matched) { Write-Output 'No readable Unreal crash context matched the selected interval.' }
