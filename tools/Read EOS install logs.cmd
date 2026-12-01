@echo off
setlocal
set "NTH_EOS_SETUP_DIR=%~dp0"
set "NTH_EOS_PREVIOUS_REPORT=%~1"
powershell.exe -NoLogo -NoProfile -STA -Command "$ErrorActionPreference='Stop'; try { $dir=$env:NTH_EOS_SETUP_DIR; $source=$env:NTH_EOS_PREVIOUS_REPORT; if (!$source) { Add-Type -AssemblyName System.Windows.Forms; $picker=New-Object System.Windows.Forms.OpenFileDialog; $picker.Title='Choose the Epic EOS setup report from the failed installation'; $picker.Filter='Epic EOS setup reports|Epic-EOS-setup-report-*.txt'; if ($picker.ShowDialog() -ne 'OK') { exit 0 }; $source=$picker.FileName }; $setup=[scriptblock]::Create([IO.File]::ReadAllText((Join-Path $dir 'Start-EpicOnlineServicesSetup.ps1'))); $report=Join-Path $dir ('Epic-EOS-install-details-'+(Get-Date -Format 'yyyyMMdd-HHmmss-fff')+'.txt'); $copies=[IO.Path]::ChangeExtension($report,$null).TrimEnd('.')+'-local-logs'; & $setup -PreviousReport $source -LogCopyDirectory $copies | Tee-Object -FilePath $report; Write-Host ('Saved report: '+$report) } catch { Write-Host ('Log check stopped: '+$_.Exception.Message); exit 1 }"
set "NTH_EOS_STATUS=%ERRORLEVEL%"
pause
exit /b %NTH_EOS_STATUS%
