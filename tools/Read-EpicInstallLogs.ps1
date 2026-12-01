# Read existing logs from a single Wine drive and return a shareable summary.
param([scriptblock]$ReadDrive, [string]$Wine, [long]$From, [long]$Until, [string]$CopyDirectory)
$ErrorActionPreference = 'Stop'
$query = @'
cd WINE_PREFIX/drive_c || exit 1
scan() {
  group=$1
  dir=$2
  [ -d "$dir" ] || return 0
  for f in "$dir"/*; do
    [ -f "$f" ] && [ -r "$f" ] || continue
    name=$(basename "$f" | tr '[:upper:]' '[:lower:]')
    case "$group:$name" in
      *Temp:msi*.log|*Temp:*eos*.log|*Temp:*epic*online*.log) ;;
      *Temp:*) continue ;;
      *:*.log|*:*.txt) ;;
      *) continue ;;
    esac
    stamp=$(stat -c %Y "$f") || continue
    [ "$stamp" -ge FROM_EPOCH ] && [ "$stamp" -le UNTIL_EPOCH ] || continue
    size=$(stat -c %s "$f") || continue
    printf 'FILE %s %s %s\n' "$group" "$stamp" "$size"
    head -c 8192 "$f" | base64 | tr -d '\n'; echo
    tail -c 524288 "$f" | base64 | tr -d '\n'; echo
  done
}
for scope in Machine User; do
  if [ "$scope" = Machine ]; then base='ProgramData/Epic/EpicOnlineServices'
  else base='users/xuser/AppData/Local/Epic Games/Epic Online Services'; fi
  for part in EOSInstaller InstallHelper MainService EpicOnlineServicesHost Bootstrapper; do
    scan "$scope/$part" "$base/$part/Logs"
  done
done
scan UserTemp 'users/xuser/Temp'
scan LocalTemp 'users/xuser/AppData/Local/Temp'
scan WindowsTemp 'windows/temp'
scan SystemTemp 'windows/system32/config/systemprofile/AppData/Local/Temp'
'@
$query = $query.Replace('WINE_PREFIX',$Wine).Replace('FROM_EPOCH',"$From").Replace('UNTIL_EPOCH',"$Until")
$rows = @(& $ReadDrive $query)
$count = 0
for ($i = 0; $i -lt $rows.Count; $i++) {
    if ($rows[$i] -notmatch '^FILE ([A-Za-z/]+) (\d+) (\d+)$') { continue }
    $group = $Matches[1]
    $modified = [DateTimeOffset]::FromUnixTimeSeconds([long]$Matches[2]).ToLocalTime()
    $size = [long]$Matches[3]
    if ($i + 2 -ge $rows.Count) { throw 'One log record was cut short in transit. Reconnect the Pixel and read the saved logs again.' }
    $head = [Convert]::FromBase64String([string]$rows[$i+1])
    $tail = [Convert]::FromBase64String([string]$rows[$i+2])
    $i += 2
    $encoding = [Text.Encoding]::UTF8
    if ($head.Length -ge 2) {
        if (($head[0] -eq 255 -and $head[1] -eq 254) -or ($head[0] -ne 0 -and $head[1] -eq 0)) { $encoding = [Text.Encoding]::Unicode }
        elseif (($head[0] -eq 254 -and $head[1] -eq 255) -or ($head[0] -eq 0 -and $head[1] -ne 0)) { $encoding = [Text.Encoding]::BigEndianUnicode }
    }
    $contents = $encoding.GetString($tail)
    $header = $encoding.GetString($head)
    if ($group -like '*Temp' -and "$header`n$contents" -notmatch 'Epic\s*Online\s*Services|EOSInstaller|EOSInstallHelper') { continue }
    $count++
    "Log $count | $group | modified $($modified.ToString('yyyy-MM-dd HH:mm:ss zzz')) | $size bytes"
    if ($size -gt $tail.Length) {
        'Examined the first 8 KiB and the final 512 KiB of this log.'
        $contents = "$header`r`n[... middle of log omitted ...]`r`n" + ($contents -replace '^[^\n]*\n','')
    }
    if ($CopyDirectory) {
        [void][IO.Directory]::CreateDirectory($CopyDirectory)
        $name = '{0:D2}-{1}.txt' -f $count,($group.Replace('/','-'))
        [IO.File]::WriteAllText((Join-Path $CopyDirectory $name),$contents)
    }
    # Emit bounded, recognized diagnostics. Paths, command lines, and arbitrary log text stay private.
    $seen = [Collections.Generic.HashSet[string]]::new()
    foreach ($line in ($contents -split '\r?\n')) {
        $signals = @()
        if ($line -match '\bAction ended\s+[\d:.]+:\s*([\w.-]{1,80})\.\s*Return value 3\b') {
            $signals += "MSI action $($Matches[1]) returned 3"
        }
        if ($line -match '\bCustomAction\s+([\w.-]{1,80})\s+returned actual error code\s+(-?\d{1,10})') {
            $signals += "custom action $($Matches[1]) returned $($Matches[2])"
        }
        if ($line -match '\bApplication finished with code\s+(-?\d{1,10})(?:\s+\(([A-Za-z][A-Za-z0-9_]{1,60})\))?') {
            $signals += ("recorded process result {0} {1}" -f $Matches[1],$Matches[2]).Trim()
        }
        if ($line -match '\b(CreateService|StartService|SetEntriesInAcl|OpenSCManager|OpenService)\w*\s+failed(?: with)?(?: error| code)?\s*[:=]?\s*(0x[0-9a-f]{1,8}|\d{1,10})\b') {
            $signals += "$($Matches[1]) failed, code $($Matches[2])"
        }
        if ($line -match '(?i)error|fail|fatal|exit|return|timed?\s*out|timeout|denied|unavailable|not found|could not|cannot|unable|rollback') {
            $terms = [regex]::Matches($line,'(?i)\b(?:EOSInstaller|InstallHelper|InitializeComponents|StartServices|InstallServices|LaunchConditions|InstallFinalize|InstallFiles|EpicOnlineServices(?:Installer|InstallHelper|UserHelper|Host)?(?:\.exe|\.msi)?|msiexec(?:\.exe)?|CreateService\w*|StartService\w*|SetEntriesInAcl\w*|OpenSCManager\w*|OpenService\w*|CopyFile\w*|Download|TLS|certificate|WinHttp\w*|access denied|permission denied|file not found|timed? out|timeout|service|disk full|out of space|unable to connect|failed to start|not found|rollback|prerequisite|framework|MSI)\b') | ForEach-Object Value | Select-Object -Unique
            $codes = @([regex]::Matches($line,'(?i)\b0x[0-9a-f]{4,8}\b|\b(?:error|code|HRESULT|returning|returned|exit(?:ed)?(?: with)?(?: code)?)\s*[:=( ]{0,5}(-?\d{1,10})\b') | ForEach-Object { if ($_.Groups[1].Success) { $_.Groups[1].Value } else { $_.Value } } | Select-Object -Unique)
            if ($terms -or $codes.Count) {
                $detail = (@($terms) + @($codes) | Where-Object { $_ }) -join ', '
                $signals += "diagnostic terms: $detail"
            }
        }
        foreach ($signal in $signals) { if ($seen.Add($signal)) { "  $signal" } }
    }
    if (!$seen.Count) { '  No recognized failure details in the examined text.' }
}
if ($count -and $CopyDirectory) { 'Copies of the examined text are in the adjacent local-logs folder. Share the filtered details report first.' }
if (!$count) { 'No matching saved EOS or EOS-related MSI log was found in the selected time window.' }
