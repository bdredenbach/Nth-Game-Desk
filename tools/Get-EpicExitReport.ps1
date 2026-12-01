# Read a single Epic startup interval from a USB- or wireless-debugging device.
[CmdletBinding()]
param(
    [Parameter(Mandatory, ParameterSetName='Saved')] [DateTimeOffset] $StartedAt,
    [Parameter(Mandatory, ParameterSetName='Watch')] [switch] $Watch,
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
$pkg = 'com.nthwinpc'

# Check ownership independently of the debug build's ability to open its Windows drive.
$uidRow = & $adb -s $Serial shell cmd package list packages -U $pkg
if ($LASTEXITCODE -ne 0 -or "$uidRow" -notmatch 'package:com\.nthwinpc\s+uid:(\d+)\b') {
    throw 'Could not identify the Game Desk installation on this device.'
}
$appUid = [int]$Matches[1]
$shortUid = 'u{0}a{1}' -f [math]::Floor($appUid / 100000), (($appUid % 100000) - 10000)
$uidPattern = "(?i)\buid[\s=:]+$appUid\b|\b$shortUid\b"
$packagePattern = '(?<![\w.])com\.nthwinpc(?![\w.])'
$coverage = @{ First = [long]::MaxValue; Last = 0L }
$events = [Collections.Generic.HashSet[string]]::new()

$liveRecords = [Collections.Generic.List[string]]::new()
$ownedSamples = @{}
function Read-AndroidEvent([string]$line) {
    if ($line -match '^\s*(\d{9,})\.(\d+)\s+\d+\s+\d+\s+[VDIWEFA]\s+(\S+?)\s*:\s*(.*)$') {
        $stamp = [long]$Matches[1]; $fraction = $Matches[2]; $tag = $Matches[3]; $msg = $Matches[4]
        if ($stamp -lt $coverage.First) { $coverage.First = $stamp }
        if ($stamp -gt $coverage.Last) { $coverage.Last = $stamp }
        $eventMs = $stamp * 1000 + [int](($fraction + '000').Substring(0,3))
        if ($eventMs -lt $StartedAt.ToUnixTimeMilliseconds() -or $stamp -ge $until) { return }
        $owned = $msg -match $uidPattern -or $msg -match $packagePattern
        $ownerByPid = ''
        # Some Android events name only a PID. Only use a sample taken within two seconds.
        $eventPid = $null
        if ($tag -match '^(?:ActivityManager|PhantomProcessRecord|PhantomProcessList)$' -and $msg -match 'Killing PhantomProcessRecord\{[0-9a-f]+\s+(\d+):') { $eventPid = $Matches[1] }
        elseif ($tag -match '^(?:am_kill|am_proc_died|am_crash)$' -and $msg -match '^\[\d+,(\d+),') { $eventPid = $Matches[1] }
        elseif ($tag -match '^(?:DEBUG|libc)$' -and $msg -match '\bpid\s*[: ]\s*(\d+)\b') { $eventPid = $Matches[1] }
        if (!$owned -and $eventPid -and $msg -notmatch '\buid[\s=:]+\d+\b|\bu\d+a\d+\b|\bcom\.[A-Za-z]') {
            foreach ($t in ($stamp-2)..$stamp) {
                $ownerByPid = $ownedSamples["$eventPid/$t"]
                if ($ownerByPid) { $owned = $true; break }
            }
        }
        if ($owned) {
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
                $process = if ($ownerByPid) { $ownerByPid } else { 'Game Desk UID or package' }
                if ($msg -match '(?i)\b(EpicGamesLauncher(?:\.exe)?|EpicWebHelper(?:\.exe)?|EpicOnlineServicesHost(?:\.exe)?|CrashReportClient(?:\.exe)?|wineserver(?:64)?|box64|wine64(?:-preloader)?)\b') { $process = $Matches[1] }
                $row = '+{0:F3} s | {1} | {2} | {3}' -f (($eventMs-$StartedAt.ToUnixTimeMilliseconds())/1000),$tag,$reason,$process
                if ($events.Add($row)) { Write-Output $row }
            }
        }
    }
}
function Read-PrivateShell([string]$command) {
    $command | & $adb -s $Serial shell "tr -d '\r' | run-as $pkg sh"
}

if ($Watch) {
    $clock = & $adb -s $Serial shell date +%s
    if ($LASTEXITCODE -ne 0 -or "$clock" -notmatch '^\d{10}$') { throw 'Could not read the Pixel clock.' }
    $watchStart = [long]$clock
    $previousStart = Read-PrivateShell "if test -r shared_prefs/last-runs.xml; then grep 'name=`"epic-started`"' shared_prefs/last-runs.xml; fi"
    $samples = [Collections.Generic.List[object]]::new()
    $capture = @'
logcat -b main -b system -b events -b crash -T 1 -v threadtime -v epoch ActivityManager:I PhantomProcessList:I PhantomProcessRecord:I lmkd:I lowmemorykiller:I am_kill:I am_proc_died:I am_crash:I libc:F DEBUG:F kernel:I '*:S' </dev/null &
observer=$!
trap 'kill "$observer" 2>/dev/null; wait "$observer" 2>/dev/null; :' EXIT
echo READY
i=0
while [ "$i" -lt 75 ]; do
  t=$(date +%s)
  ps -A -o UID,PID,RSS,NAME | awk -v u=APP_UID -v a=APP_SHORT -v t="$t" '($1==u || $1==a) && $2~/^[0-9]+$/ {print "SAMPLE",t,$2,$3,$4}'
  i=$((i+1))
  sleep 1
done
kill -0 "$observer" 2>/dev/null && echo OBSERVER_OK
'@
    $capture = $capture.Replace('APP_UID', [string]$appUid).Replace('APP_SHORT', $shortUid)
    $ready = $false
    $logRunning = $false
    $capture | & $adb -s $Serial shell "tr -d '\r' | sh" | ForEach-Object {
        if ($_ -eq 'READY') {
            $ready = $true
            Write-Host 'READY - On the Pixel, open Game Desk > Epic > Open Epic with software rendering (skip update once).'
            Write-Host 'Try it once. Leave this window open until the report is saved (about 80 seconds).'
        } elseif ($_ -eq 'OBSERVER_OK') { $logRunning = $true }
        elseif ($_ -match '^SAMPLE (\d+) (\d+) (\d+) (\S+)') {
            $t = [long]$Matches[1]; $procId = $Matches[2]; $rss = [long]$Matches[3]; $name = ($Matches[4] -split '[/\\]')[-1]
            if ($name -notmatch '^(?:com\.nthwinpc(?::[a-z]+)?|box64|wine(?:server|64)?(?:-preloader)?|EpicGamesLaunch(?:er?)?(?:\.exe)?|EpicWebHelper(?:\.exe)?|EpicOnlineServi(?:cesHost(?:\.exe)?)?|CrashReportClie(?:nt(?:\.exe)?)?)$') { $name = 'other Game Desk process' }
            $ownedSamples["$procId/$t"] = $name
            $samples.Add([pscustomobject]@{Time=$t; Name=$name; Id=$procId; Rss=$rss})
        } elseif ($_ -match '\b(?:kill(?:ing|ed)?|am_proc_died|am_crash|fatal signal|signal \d+)\b|am_kill') { $liveRecords.Add($_) }
    }
    if ($LASTEXITCODE -ne 0 -or !$ready) { throw 'The live ADB capture was interrupted.' }
    $savedStart = Read-PrivateShell "grep 'name=`"epic-started`"' shared_prefs/last-runs.xml"
    if (("$savedStart" -eq "$previousStart") -or "$savedStart" -notmatch 'value="(\d{13})"') { throw 'No new Epic start time was readable. Confirm you opened Epic after READY.' }
    $StartedAt = [DateTimeOffset]::FromUnixTimeMilliseconds([long]$Matches[1])
    $endClock = & $adb -s $Serial shell date +%s
    if ($LASTEXITCODE -ne 0 -or "$endClock" -notmatch '^\d{10}$') { throw 'Could not verify the Pixel end time.' }
    $from = $StartedAt.ToUnixTimeSeconds()
    if ($from -lt $watchStart -or $from -gt [long]$endClock) { throw 'No new Epic launch was recorded during this capture.' }
    $until = [math]::Min($from+120, [long]$endClock+1)
    $Seconds = $until-$from
    Write-Output ("Live Epic startup on Pixel, {0}, {1} seconds observed" -f $StartedAt.ToString('u'),$Seconds)
    if (!$logRunning) { Write-Output 'Live Android logging ended early. Coverage may be incomplete.' }
    $selected = @($samples | Where-Object { $_.Time -ge $from -and $_.Time -lt $until })
    if (!$selected.Count) { Write-Output 'No Game Desk UID process samples were readable.' }
    foreach ($group in ($selected | Where-Object Name -ne 'other Game Desk process' | Group-Object Id,Name)) {
        $pts = $group.Group
        Write-Output ('Process {0}, PID {1}, sampled from +{2} to +{3} s, peak RSS {4} MiB' -f $pts[0].Name,$pts[0].Id,($pts[0].Time-$from),($pts[-1].Time-$from),[math]::Ceiling(($pts | Measure-Object Rss -Maximum).Maximum/1024))
    }
    $runMarkers = @'
awk '/<string name="epic-client">/ {on=1; sub(/^.*<string name="epic-client">/, "")} on {p=index($0,"</string>"); print p ? substr($0,1,p-1) : $0; if (p) exit}' shared_prefs/last-runs.xml |
  grep -oE 'first process exited with status [0-9]{1,5}|Epic confirmed it was running without self-update|Epic selected a Direct3D 11 adapter|Wine loaded the Mesa software graphics driver|Android memory samples before process exit: [0-9]+, lowest available [0-9]+ MiB, low-memory flag (observed|clear in these samples)\.'
'@
    $markers = @(Read-PrivateShell $runMarkers)
    foreach ($match in ($markers | Select-Object -Unique)) {
        if ($match -match '^first process exited with status (\d{1,5})$') { "Game Desk recorded first process exit $($Matches[1])." }
        elseif ($match -match '^Android memory samples before process exit: \d+, lowest available \d+ MiB, low-memory flag (observed|clear in these samples)\.$') { $match }
        elseif ($match -in @('Epic confirmed it was running without self-update','Epic selected a Direct3D 11 adapter','Wine loaded the Mesa software graphics driver')) { "$match." }
    }
    foreach ($record in $liveRecords) { Read-AndroidEvent $record }
    if (!$events.Count) { Write-Output 'No attributable Android kill or crash was captured live.' }
} else {
    $from = $StartedAt.ToUnixTimeSeconds()
    $until = $from + $Seconds
    Write-Output ("Epic startup evidence for {0} ({1} seconds)" -f $StartedAt.ToString('yyyy-MM-dd HH:mm:ss zzz'), $Seconds)
    & $adb -s $Serial logcat -b main -b system -b events -b crash -d -v threadtime -v epoch '*:V' | ForEach-Object { Read-AndroidEvent $_ }
    if ($LASTEXITCODE -ne 0) { Write-Output 'Android log buffers could not be read.' }
    elseif ($coverage.First -eq [long]::MaxValue) { Write-Output 'No timestamped Android records were readable.' }
    elseif ($coverage.First -ge $until) { Write-Output 'The earliest retained Android record is after the run. This capture cannot identify the killer.' }
    elseif ($coverage.Last -lt $from) { Write-Output 'The retained Android records end before the selected run.' }
    elseif (!$events.Count) { Write-Output 'No Game Desk kill or crash record matched in the retained Android buffers.' }
}

function Get-EoshFinding([string]$text) {
    if ($text -notmatch '(?i)EOSH|EpicOnlineServicesHost|Epic Online Services Host') { return }
    if ($text -match "\bEoshState\s*(?:=|:)\s*(WaitingForBuildsAndItemFiles|Disabled|ResetSucceededOrAlreadyReset|Resetting|Enabled|ResetFailed)\b") {
        "EOSH state = $($Matches[1])"
    }
    if ($text -match '\b(?:EoshDisabledReason|Reason)\s*[:=]\s*[''"]?(MinimumVersionNotSatisfied|ResetFailed|Unavailable|NotInstalled|UnsupportedPlatform|ServiceUnavailable|DisabledByConfig|NotInitialized|Unknown)\b') {
        "EOSH reason = $($Matches[1])"
    }
    if ($text -match '\bLauncherUsingEOSH\s*=\s*(true|false|0|1)\b') { "LauncherUsingEOSH = $($Matches[1])" }
    if ($text -match 'EOSH is disabled|EOSH disabled completely|EoshState\s*=\s*Disabled') { 'Epic reported EOSH disabled.' }
    if ($text -match 'EOSH (?:is |was )?(?:unavailable|not available|not installed|not running|not initialized)') { 'Epic reported EOSH unavailable or uninitialized.' }
    if ($text -match 'Sending exchange code to EOSH failed') { 'Epic reported that its local EOSH sign-in handoff failed.' }
    if ($text -match '(?:HTTP(?: response)?(?: code)?|HTTP/)\s*[:=]?\s*([45][0-9]{2})\b') { "EOSH HTTP status $($Matches[1])." }
}

# Preserve a readable EOSH explanation using diagnostic words only. Arbitrary names,
# quoted payloads, identifiers, paths and URLs never enter the shared summary.
function Get-EoshWording([string]$message) {
    $rest = ($message -split '(?i)\[Line:\s*\d+\]',2)[-1]
    $rest = [regex]::Replace($rest, '(?i)(?:https?://|[A-Z]:[\\/])\S+|\S+@\S+|\b(?:token|secret|password|authorization)\s*[:=]\s*\S+', ' ... ')
    $words = 'a an the this that is was has have been be by for from with of in to and or as but should must could cannot can not no never are on off true false enabled enable disabled disable completely unavailable available unavailablegraceperiodseconds minimum version met satisfied notinstalled minimumversionnotsatisfied unknown unsupported platform configured initialized initializing initialization init invalid valid unexpectedly unexpected state started starting stopped installed installation failed failure reset resetting resetfailed request requesting response helper host process service missing older newer empty reason client using forced fallback required supported unsupportedplatform unexpectedstate already launcher online services epic eosh eoshstate eoshdisabledreason launcherusingeosh onlineservices waitingforbuildsanditemfiles resetsucceededoralreadyreset task tasks when without attempting attempted attempt access before after found unable get version too old machine setting registry had changed callback called because due returned current disconnected timeout timed out shutting down fully setup correctly launched connection connect null none'.Split(' ')
    foreach ($line in ($rest -split '[\r\n]+')) {
        if ($line -notmatch '\bEOSH\b|EoshState|EoshDisabledReason|EpicOnlineServicesHost') { continue }
        $tokens = [regex]::Matches($line, '[A-Za-z][A-Za-z0-9_]*|\d+(?:\.\d+)*|\.\.\.')
        $safe = foreach ($token in $tokens) {
            if ($token.Value -ne '...' -and $words -contains $token.Value) { $token.Value } else { '...' }
        }
        $safeLine = (($safe -join ' ') -replace '(?:\.\.\. ){2,}', '... ').Trim()
        if ($safeLine.Length -gt 220) { $safeLine = $safeLine.Substring(0,220) }
        if ($safeLine) { "EOSH message (filtered) = $safeLine" }
        break
    }
}

$crashes = 'files/rootfs/home/xuser-[0-9]*/.wine/drive_c/users/xuser/AppData/Local/EpicGamesLauncher/Saved/Crashes'
$scan = 'for d in ' + $crashes + '; do [ -d "$d" ] || continue; find "$d" -maxdepth 2 -name CrashContext.runtime-xml -type f -exec stat -c %Y:%n {} \;; done'
# ASCII shell text over stdin keeps old Windows PowerShell and adb quoting consistent.
$crashRows = @($scan | & $adb -s $Serial shell "tr -d '\r' | run-as $pkg sh")
if ($LASTEXITCODE -ne 0) { Write-Output 'The app-private crash folder could not be read.'; return }
$matched = 0
$matchedDrives = [Collections.Generic.HashSet[string]]::new()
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
    [void]$matchedDrives.Add($path.Substring(0,$path.IndexOf('/users/xuser/AppData/Local/')))
    Write-Output ("+{0} s | saved Unreal report" -f ($time-$from))
    foreach ($field in 'CrashType','ExecutableName','EngineVersion','BuildVersion') {
        if ($xml -match "<$field>([A-Za-z0-9.+_-]{1,96})</$field>") { Write-Output ("{0} = {1}" -f $field,$Matches[1]) }
    }
    if ($xml -notmatch '(?s)<ErrorMessage>(.*?)</ErrorMessage>') { Write-Output 'The report has no readable error message.'; continue }
    $message = [Net.WebUtility]::HtmlDecode($Matches[1])
    Get-EoshFinding $message
    Get-EoshWording $message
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

if (!$matchedDrives.Count) {
    $all = @(Read-PrivateShell 'for d in files/rootfs/home/xuser-[0-9]*/.wine/drive_c; do [ ! -d "$d" ] || echo "$d"; done')
    if ($all.Count -eq 1 -and $all[0] -match '^files/rootfs/home/xuser-\d+/\.wine/drive_c$') { [void]$matchedDrives.Add($all[0]) }
}
foreach ($drive in $matchedDrives) {
    $logDir = "$drive/users/xuser/AppData/Local/EpicGamesLauncher/Saved/Logs"
    # Unreal's log timestamps are UTC. Include rotated logs and the next minute when needed.
    $prefixes = for ($i = 0; $i -le $Seconds + 59; $i += 60) {
        "-e '[" + $StartedAt.UtcDateTime.AddSeconds($i).ToString('yyyy.MM.dd-HH.mm', [Globalization.CultureInfo]::InvariantCulture) + "'"
    }
    $logScan = 'for f in ' + $logDir + '/EpicGamesLauncher*.log; do [ -f "$f" ] || continue; grep -hF ' +
        ($prefixes -join ' ') + ' "$f" | cut -c1-512; done'
    $latest = -1L
    $postCategory = ''
    $facts = @{}
    $logScan | & $adb -s $Serial shell "tr -d '\r' | run-as $pkg sh" | ForEach-Object {
        if ($_ -match '^\[(\d{4}\.\d{2}\.\d{2}-\d{2}\.\d{2}\.\d{2}:\d{3})\]\s*(?:\[\s*\d+\])?([A-Za-z0-9_]+):') {
            $utc = [datetimeoffset]::MinValue
            if ([datetimeoffset]::TryParseExact($Matches[1], 'yyyy.MM.dd-HH.mm.ss:fff', [Globalization.CultureInfo]::InvariantCulture,
                    [Globalization.DateTimeStyles]::AssumeUniversal, [ref]$utc)) {
                $category = $Matches[2]
                $ms = $utc.ToUnixTimeMilliseconds()
                if ($ms -ge $StartedAt.ToUnixTimeMilliseconds() -and $ms -lt $until * 1000) {
                    if ($category -eq 'LogExit' -and $_ -match 'LogExit:\s*(?:Display:\s*)?(Preparing to exit|Exiting abnormally|Exiting)\.?\s*$') {
                        $fact = "Unreal LogExit | $($Matches[1])."
                        if (!$facts.ContainsKey($fact) -or $ms -lt $facts[$fact]) { $facts[$fact] = $ms }
                    }
                    foreach ($fact in (Get-EoshFinding $_)) {
                        if (!$facts.ContainsKey($fact) -or $ms -lt $facts[$fact]) { $facts[$fact] = $ms }
                    }
                }
                if ($ms -ge $StartedAt.ToUnixTimeMilliseconds() -and $ms -lt $until * 1000 -and $ms -gt $latest) {
                    $latest = $ms
                    $postCategory = $category
                }
            }
        }
    }
    foreach ($pair in ($facts.GetEnumerator() | Sort-Object Value)) {
        Write-Output ('+{0:F3} s | {1}' -f (($pair.Value - $StartedAt.ToUnixTimeMilliseconds())/1000),$pair.Key)
    }
    if ($latest -ge 0) {
        $when = ($latest - $StartedAt.ToUnixTimeMilliseconds())/1000
        $suffix = ''
        if ($postCategory -cmatch '^Log(?:Http|Online|Init|Exit|Windows|Core|CEF3Utils|WebBrowser|CommunityPortal[A-Za-z]{0,30}|Portal[A-Za-z]{0,30}|StandaloneRenderer|Slate)$') { $suffix = " ($postCategory)" }
        Write-Output ("+{0:F3} s | last timestamped launcher entry in this window{1}" -f $when,$suffix)
    }
    $prefix = $drive.Substring(0,$drive.LastIndexOf('/'))
    $probe = @'
c="DRIVE_C"
reg="WINE_PREFIX/system.reg"
if [ -r "$reg" ]; then
  if grep -iFq '[System\\CurrentControlSet\\Services\\EpicOnlineServices]' "$reg"; then echo 'EOS service registry entry present'; else echo 'EOS service registry entry not found'; fi
else echo 'Wine system registry unavailable'; fi
for exe in EpicOnlineServicesHost EpicOnlineServicesInstaller; do
  found=no
  for pf in 'Program Files' 'Program Files (x86)'; do
    case "$exe" in
      EpicOnlineServicesHost) f="$c/$pf/Epic Games/Epic Online Services/service/$exe.exe";;
      *) f="$c/$pf/Epic Games/Launcher/Portal/Extras/EOS/$exe.exe";;
    esac
    [ ! -f "$f" ] || found=yes
  done
  echo "$exe at standard location = $found"
done
'@
    # Only validated drive names and fixed output markers from the file checks are used.
    Read-PrivateShell ($probe.Replace('DRIVE_C',$drive).Replace('WINE_PREFIX',$prefix)) | Where-Object {
        $_ -match '^(?:EOS service registry entry (?:present|not found)|Wine system registry unavailable|EpicOnlineServices(?:Installer|Host) at standard location = (?:yes|no))$'
    }
}
