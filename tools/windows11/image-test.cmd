@echo off
setlocal EnableExtensions EnableDelayedExpansion
set "logs=%~dp0"
cd /d "%logs%"
echo START >status.txt
(echo Active and configured computer names & reg query HKLM\SYSTEM\CurrentControlSet\Control\ComputerName /s & reg query HKLM\SYSTEM\CurrentControlSet\Control\MiniNT & echo COMPUTERNAME=%COMPUTERNAME% & ipconfig /all) >names.txt 2>&1
if exist X:\Windows\System32\wpeinit.log copy /y X:\Windows\System32\wpeinit.log wpeinit.txt
if exist X:\Windows\Debug\NetSetup.log copy /y X:\Windows\Debug\NetSetup.log netsetup.txt
if exist X:\Windows\inf\setupapi.dev.log copy /y X:\Windows\inf\setupapi.dev.log devices-setup.txt
if exist X:\$WINDOWS.~BT\Sources\Panther\setupact.log copy /y X:\$WINDOWS.~BT\Sources\Panther\setupact.log setup-activity.txt
set "source="
for %%d in (C D E F G H I J) do if exist %%d:\sources\install.wim set "source=%%d:\sources\install.wim"
if not defined source goto :fail
dism /English /Get-ImageInfo /ImageFile:%source% /Index:1 >image-info.txt 2>&1
if errorlevel 1 goto :fail
echo IMAGE_READ >>status.txt
(echo select disk 0& echo detail disk& echo list partition& echo exit)>X:\inspect-disk.txt
diskpart /s X:\inspect-disk.txt >disk-info.txt
call :contains disk-info.txt "QEMU NVMe"
if errorlevel 1 goto :fail
call :contains disk-info.txt "There are no partitions"
if errorlevel 1 goto :fail
if exist S:\nul goto :fail
if exist W:\nul goto :fail
(echo select disk 0& echo convert gpt& echo create partition efi size=260& echo format quick fs=fat32 label=NTH_EFI& echo assign letter=S& echo create partition msr size=16& echo create partition primary& echo format quick fs=ntfs label=NTH_WIN& echo assign letter=W& echo exit)>X:\new-disk.txt
diskpart /s X:\new-disk.txt >disk-create.txt
if errorlevel 1 goto :fail
if not exist S:\ goto :fail
if not exist W:\ goto :fail
echo PARTITIONS_READY >>status.txt
mkdir W:\Scratch
dism /English /Apply-Image /ImageFile:%source% /Index:1 /ApplyDir:W:\ /ScratchDir:W:\Scratch /LogPath:X:\nth-dism.log >apply.txt 2>&1
if errorlevel 1 goto :fail
echo IMAGE_APPLIED >>status.txt
bcdboot W:\Windows /s S: /f UEFI /v >boot-files.txt 2>&1
if errorlevel 1 goto :fail
if not exist W:\Windows\System32\winload.efi goto :fail
if not exist S:\EFI\Microsoft\Boot\BCD goto :fail
if not exist S:\EFI\Boot\bootaa64.efi goto :fail
echo BOOT_FILES_READY >>status.txt
echo OK>done.txt
goto :eof
:fail
echo FAILED >>status.txt
echo FAILED>done.txt

exit /b 1

:contains
for /f "usebackq delims=" %%L in ("%~1") do (
  set "line=%%L"
  if not "!line:%~2=!"=="!line!" exit /b 0
)
exit /b 1
