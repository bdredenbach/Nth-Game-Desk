@echo off
setlocal EnableExtensions EnableDelayedExpansion
set "guide="
set "report=%~dp0NTHLOG.TXT"
set "dismLog=/LogPath:%~dp0NTHDISM.LOG /LogLevel:2"
if /i "%~1"=="/guided" (
  if exist X:\nth-guide-active goto :eof
  set "guide=%~dp0NTHLOG.TXT"
  >X:\nth-guide-active echo active
)
>"!report!" echo @START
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
  >>"!report!" echo @ERROR The ISO has no Windows installation image. Choose a Windows 11 ARM64 ISO.
  echo Could not find a Windows installation image on the attached ISO.
  exit /b 1
)
set "work=X:\nth-image"
if not exist "%work%\" md "%work%"
set "index="
if defined guide (
  for %%D in (C D E F G H I J K L M N O P Q R S T U V W Y Z) do (
    if exist %%D:\NTH-DONE.TXT if exist %%D:\Windows\System32\winload.efi (
      call :label %%D: NTH_WIN
      if not errorlevel 1 goto ready
    )
  )
  set "action=List Windows editions"
  dism /English !dismLog! /Get-ImageInfo /ImageFile:!source! >X:\nth-editions.txt 2>&1
  set "code=!errorlevel!"
  if not "!code!"=="0" goto toolfailed
  type X:\nth-editions.txt >>"!guide!"
  >>"!guide!" echo @PICK
  set /p "index=Choose your edition in Game Desk: "
  if /i not "!index:~0,10!"=="nthinstall" goto invalid
  set "index=!index:~10!"
  if not defined index goto invalid
  >>"!guide!" echo @CHECK
) else (
  set "action=List Windows editions"
  dism /English !dismLog! /Get-ImageInfo /ImageFile:!source!
  set "code=!errorlevel!"
  if not "!code!"=="0" goto toolfailed
  set /p "index=Image index [1]: "
  if not defined index set "index=1"
)
for /f "delims=0123456789" %%I in ("!index!") do goto invalid
if not "!index:~3!"=="" goto invalid
set "action=Read selected edition !index!"
dism /English !dismLog! /Get-ImageInfo /ImageFile:!source! /Index:!index!
set "code=!errorlevel!"
if not "!code!"=="0" goto toolfailed
for %%F in (!source!) do set "identity=!index! %%~zF %%~nxF"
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
set "code=!errorlevel!"
if not "!code!"=="0" (
  set "action=Prepare Windows partitions"
  goto toolfailed
)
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
    if defined guide goto unknown
    echo The image is already installed. Close this VM and choose Boot image-installed Windows.
    exit /b 0
  )
  if exist %%D:\NTH-PENDING.TXT set "os=%%D:"
)
if not defined os goto unknown
set "pending="
set /p pending=<"!os!\NTH-PENDING.TXT"
if not "!pending!"=="!identity!" (
  >>"!report!" echo @ERROR To resume, choose the same ISO and edition used for the interrupted installation.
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
>>"!report!" echo @APPLY
echo Applying Windows. Keep this VM open until the completion message.
set "action=Apply Windows image"
dism /English !dismLog! /Apply-Image /ImageFile:!source! !split! /Index:!index! /ApplyDir:!os!\ /ScratchDir:!os!\NthScratch
set "code=!errorlevel!"
if not "!code!"=="0" goto toolfailed
if not exist "!os!\Windows\System32\winload.efi" goto failed
>>"!report!" echo @BOOTFILES
set "action=Create Windows boot files"
bcdboot !os!\Windows /s !efi! /f UEFI
set "code=!errorlevel!"
if not "!code!"=="0" goto toolfailed
if not exist "!efi!\EFI\Microsoft\Boot\BCD" goto failed
if not exist "!efi!\EFI\Boot\bootaa64.efi" (
  if not exist "!efi!\EFI\Boot\" md "!efi!\EFI\Boot"
  copy /y "!efi!\EFI\Microsoft\Boot\bootmgfw.efi" "!efi!\EFI\Boot\bootaa64.efi"
  if errorlevel 1 goto failed
)
move /y "!os!\NTH-PENDING.TXT" "!os!\NTH-DONE.TXT" >nul
if errorlevel 1 goto failed
echo.
:ready
>>"!report!" echo @READY
if defined guide (
  wpeutil shutdown
  if errorlevel 1 goto failed
  exit /b 0
)
echo Windows image ready. Close this VM and choose Boot image-installed Windows.
exit /b 0

:confirm
if defined guide exit /b 0
set "answer="
set /p "answer=Type INSTALL and press Enter to continue: "
if /i "!answer!"=="INSTALL" exit /b 0
echo Installation canceled.
exit /b 1
:invalid
>>"!report!" echo @ERROR Choose a listed Windows edition and try again.
echo The selected image index is unavailable.
exit /b 1
:letters
>>"!report!" echo @ERROR Windows could not assign the setup drive letters.
echo The required temporary drive letters S and W are already in use.
exit /b 1
:unknown
>>"!report!" echo @ERROR The virtual drive contains an unrecognized installation. Open the Windows drive or use the manual installer.
echo The guest could not verify a blank target or an interrupted Game Desk image installation.
echo No drive was reformatted. See the disk details below.
type "%work%\disk.txt"
exit /b 1
:toolfailed
>>"!report!" echo @ERROR !action! returned !code!. Open Windows diagnostics for the log.
echo !action! returned !code!.
exit /b 1
:failed
>>"!report!" echo @ERROR Windows could not complete this step. The guest window shows the error.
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
