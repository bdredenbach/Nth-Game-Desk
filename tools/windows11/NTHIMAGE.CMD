@echo off
setlocal EnableExtensions EnableDelayedExpansion
title Nth Game Desk - Windows image installer
echo Windows image installer
echo This installs Windows from your ISO onto Game Desk's dedicated image-install drive.
echo.
set "source="
set "split="
for %%D in (C D E F G H I J K L M N O P Q R T U V Y Z) do (
  if exist %%D:\sources\boot.wim (
    for %%F in (install.wim install.esd install.swm) do if exist %%D:\sources\%%F (
      set "source=%%D:\sources\%%F"
      if /i "%%F"=="install.swm" set "split=/SWMFile:%%D:\sources\install*.swm"
    )
  )
)
if not defined source (
  echo Could not find a Windows installation image on the attached ISO.
  exit /b 1
)
dism /English /Get-ImageInfo /ImageFile:!source!
if errorlevel 1 goto failed
set "index="
set /p "index=Image index [1]: "
if not defined index set "index=1"
for /f "delims=0123456789" %%I in ("!index!") do goto invalid
if not "!index:~3!"=="" goto invalid
dism /English /Get-ImageInfo /ImageFile:!source! /Index:!index!
if errorlevel 1 goto invalid
for %%F in (!source!) do set "identity=!index! %%~zF %%~nxF"
set "work=X:\nth-image"
if not exist "%work%\" md "%work%"
(echo select disk 0&echo detail disk&echo list partition&echo exit)>"%work%\inspect.txt"
diskpart /s "%work%\inspect.txt" >"%work%\disk.txt"
call :contains "%work%\disk.txt" "QEMU NVMe"
if errorlevel 1 goto unknown
call :contains "%work%\disk.txt" "There are no partitions"
if errorlevel 1 goto existing
if exist S:\ goto letters
if exist W:\ goto letters
echo Target: new 80 GiB Windows image drive, disk 0.
echo Review the selected edition above. The virtual drive grows as Windows files are copied.
call :confirm
if errorlevel 1 exit /b 0
(echo select disk 0&echo convert gpt&echo create partition efi size=260&echo format quick fs=fat32 label=NTH_EFI&echo assign letter=S&echo create partition msr size=16&echo create partition primary&echo format quick fs=ntfs label=NTH_WIN&echo assign letter=W&echo exit)>"%work%\new.txt"
diskpart /s "%work%\new.txt"
if errorlevel 1 goto failed
if not exist S:\ goto failed
if not exist W:\ goto failed
set "os=W:"
set "efi=S:"
>W:\NTH-PENDING.TXT echo !identity!
goto apply

:existing
set "os="
for %%D in (C D E F G H I J K L M N O P Q R S T U V W Y Z) do (
  if exist %%D:\NTH-DONE.TXT (
    echo The image is already installed. Close this VM and choose Boot image-installed Windows.
    exit /b 0
  )
  if exist %%D:\NTH-PENDING.TXT set "os=%%D:"
)
if not defined os goto unknown
set "pending="
set /p pending=<"!os!\NTH-PENDING.TXT"
if not "!pending!"=="!identity!" (
  echo The interrupted installation used a different image. Select the original ISO and edition index.
  exit /b 1
)
if not exist S:\ (
  (echo select disk 0&echo select partition 1&echo assign letter=S&echo exit)>"%work%\efi.txt"
  diskpart /s "%work%\efi.txt"
)
call :label S: NTH_EFI
if errorlevel 1 goto unknown
set "efi=S:"
echo Resuming the interrupted Windows image on !os!.
call :confirm
if errorlevel 1 exit /b 0
:apply
call :label !efi! NTH_EFI
if errorlevel 1 goto unknown
call :label !os! NTH_WIN
if errorlevel 1 goto unknown
if not exist "!os!\NthScratch\" md "!os!\NthScratch"
echo Applying Windows. Keep this VM open until the completion message.
dism /English /Apply-Image /ImageFile:!source! !split! /Index:!index! /ApplyDir:!os!\ /ScratchDir:!os!\NthScratch
if errorlevel 1 goto failed
if not exist "!os!\Windows\System32\winload.efi" goto failed
bcdboot !os!\Windows /s !efi! /f UEFI
if errorlevel 1 goto failed
if not exist "!efi!\EFI\Microsoft\Boot\BCD" goto failed
if not exist "!efi!\EFI\Boot\bootaa64.efi" (
  if not exist "!efi!\EFI\Boot\" md "!efi!\EFI\Boot"
  copy /y "!efi!\EFI\Microsoft\Boot\bootmgfw.efi" "!efi!\EFI\Boot\bootaa64.efi"
  if errorlevel 1 goto failed
)
move /y "!os!\NTH-PENDING.TXT" "!os!\NTH-DONE.TXT" >nul
if errorlevel 1 goto failed
echo.
echo Windows image ready. Close this VM and choose Boot image-installed Windows.
exit /b 0

:confirm
set "answer="
set /p "answer=Type INSTALL and press Enter to continue: "
if /i "!answer!"=="INSTALL" exit /b 0
echo Installation canceled.
exit /b 1
:invalid
echo The selected image index is unavailable.
exit /b 1
:letters
echo The required temporary drive letters S and W are already in use.
exit /b 1
:unknown
echo The guest could not verify a blank target or an interrupted Game Desk image installation.
echo No drive was reformatted. See the disk details below.
type "%work%\disk.txt"
exit /b 1
:failed
echo Image installation stopped. Read the Windows error above.
exit /b 1


:label
vol %~1 >"%work%\volume.txt" 2>&1
if errorlevel 1 exit /b 1
call :contains "%work%\volume.txt" "%~2"
exit /b %errorlevel%

:contains
for /f "usebackq delims=" %%L in ("%~1") do (
  set "line=%%L"
  if not "!line:%~2=!"=="!line!" exit /b 0
)
exit /b 1
