@echo off
setlocal
set "NTH_EOS_SETUP_DIR=%~dp0"
powershell.exe -NoLogo -NoProfile -Command "$ErrorActionPreference='Stop'; try { $dir=$env:NTH_EOS_SETUP_DIR; $setup=[scriptblock]::Create([IO.File]::ReadAllText((Join-Path $dir 'Start-EpicOnlineServicesSetup.ps1'))); $watch=[scriptblock]::Create([IO.File]::ReadAllText((Join-Path $dir 'Get-EpicExitReport.ps1'))); $report=Join-Path $dir ('Epic-EOS-setup-report-'+(Get-Date -Format 'yyyyMMdd-HHmmss-fff')+'.txt'); & $setup -Capture $watch | Tee-Object -FilePath $report; Write-Host ''; Write-Host ('Saved report: '+$report) } catch { $msg='Setup check stopped: '+$_.Exception.Message; Write-Host $msg; if ($report) { Add-Content -LiteralPath $report -Value $msg; Write-Host ('Report: '+$report) }; exit 1 }"
set "NTH_EOS_STATUS=%ERRORLEVEL%"
pause
exit /b %NTH_EOS_STATUS%
