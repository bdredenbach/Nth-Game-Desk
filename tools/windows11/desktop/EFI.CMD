@echo off
setlocal EnableExtensions EnableDelayedExpansion
set "log=%~dp0EFILOG.TXT"
>"!log!" echo Started
set "os="
for %%D in (C D E F G H I J K L M N O P Q R T U V W Y Z) do if exist %%D:\GameDeskLab\TEST-ONLY if exist %%D:\Windows\System32\winload.efi set "os=%%D:"
if not defined os goto failed
(echo select disk 0&echo select partition 1&echo assign letter=S&echo exit)>X:\nth-efi.txt
diskpart /s X:\nth-efi.txt >>"!log!" 2>&1
vol S: >X:\nth-vol.txt
set "verified="
for /f "usebackq delims=" %%L in ("X:\nth-vol.txt") do (
  set "line=%%L"
  if not "!line:NTH_EFI=!"=="!line!" set "verified=yes"
)
if not defined verified goto failed
bcdboot !os!\Windows /s S: /f UEFI >>"!log!" 2>&1
if errorlevel 1 goto failed
if not exist S:\EFI\Microsoft\Boot\BCD goto failed
if not exist S:\EFI\Boot\ md S:\EFI\Boot
copy /y S:\EFI\Microsoft\Boot\bootmgfw.efi S:\EFI\Boot\bootaa64.efi >>"!log!"
if errorlevel 1 goto failed
>>"!log!" echo READY
wpeutil shutdown
exit /b 0
:failed
>>"!log!" echo FAILED
type "!log!"
exit /b 1
