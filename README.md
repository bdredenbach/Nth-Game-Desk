# Nth Game Desk 0.1.62

On the private Battle.net drive, Game Desk maps localhost to loopback for Blizzard’s update agent and supplies the account and catalog hostnames from Android’s active network. **Battle → Last run** shows Android’s connection result and the sign-in browser’s loading progress.

An ARM64 Android prototype for importing and starting Windows x86 and x64 programs. The app contains Wine 10.10, Box64 0.4.4, a Windows drive, graphics translation, audio, and editable touchscreen input profiles. It uses the Winlator 11.2 application source at commit f8a211ce7fd776de9a2642b45d166016876eaa86. The original upstream README and credits appear below.

## Play on Android

1. Install the APK. When updating an earlier build, choose **Update** to keep the imported games. On a first installation, let Game Desk prepare the Nth Games Windows drive. It downloads about 232 MiB for Microsoft Visual C++ 2010 SP1 x86, Visual C++ 2015–2022 x86 and x64, Wine Gecko 2.47.4 for both architectures, and Wine Mono 10.1.0. If setup is interrupted, tap **Finish Windows setup** on the shelf. To install EA afterward, choose **EA → Install EA app**.
2. Tap **Import game** and select an EXE, MSI, or ZIP. Use a ZIP when a game needs sibling files. The original game files remain on your device.
3. For **.kkrieger**, select the supplied ZIP and tap **Play**. The left stick moves, the right trackpad aims, **FIRE** shoots, **JUMP** jumps, and **1–5** select weapons.
4. For **The Spirit Engine 2**, import the MSI and tap **Install**. Move the pointer with one finger and tap to click through the wizard. Use its default installation folder for automatic discovery. Return to PC games and tap **Play**. For a custom location, use **Options → Choose installed EXE**. Its adventure layout supports movement, both mouse buttons, and party hotkeys.
5. Use **Options → Edit controller layout** to move, resize, or remap controls. **Choose controller** assigns a different profile. The navigation drawer also provides the Windows container settings and profile import/export.
6. The game’s **Options → Last run** entry shows the last attempted program, device page size, runtime startup, first Windows window class when observed, and runtime exit status when available. **Copy** copies that report.

To launch directly from Android, open **Shortcuts → ⋮ → Add to home screen** on a Windows shortcut, or **PC games → Options → Add to home screen** on an import. Confirm the Android launcher prompt. The icon opens that Windows shortcut or uses the imported game’s current program and controller. Close any other active Windows session before switching games.

Choose **Options → Controller skin** for a game with a controller assigned, or choose a profile in **Input Controls → Controller skin**. Preview Classic, Neon mint, Magenta pulse, Arcade amber, or enter a custom hex color such as `#40E0FF`. Tap **Apply** to use it in the editor and in every game assigned to that profile. Skin settings travel with exported controller profiles.

**Options → Remove game** asks for confirmation before deleting the imported copy and any saves inside its folder. The original picked file, other games, and files installed on the Windows C: drive are kept.

The initial container is 1024 × 768 with WineD3D and VirGL. ZIP imports keep directory structure and companion files and offer a program picker when an archive contains multiple executables. The app retains imports and the Windows drive across launches.

In the in-game drawer, **Close game** opens Android’s picture-in-picture window. Tap the window to see its controls. Expand it to resume, or use the **×** to end the session. If picture-in-picture is unavailable, the app offers to close the game or keep playing.

## Ubisoft Connect

Choose **Ubisoft → Install Ubisoft Connect** on the PC games shelf and follow Ubisoft’s Windows setup wizard. After installation, choose **Ubisoft → Open Ubisoft Connect**. Game Desk downloads the installer on demand and keeps a verified copy for retries.

If Ubisoft Connect is already installed, go straight to **Open Ubisoft Connect**. That action selects Ubisoft-specific Box64 settings for the launcher and its child processes on the existing Nth Games drive. It uses the Wine runtime already on the phone.

Fresh-install and upgrade tests on ARM64 Android 15 opened the Ubisoft sign-in form and kept the email and password fields visible for a full minute. Opening Notepad afterward used the original Box64 settings on the same drive. Account sign-in and gameplay still need a device check. [Sign-in screenshot](docs/ubisoft-android-sign-in.png) · [Emulator test results](https://github.com/bdredenbach/Nth-Game-Desk/actions/runs/47367252113)

## Battle.net

Choose **Battle → Install Battle.net** on the PC games shelf. Game Desk creates Battle’s own Windows drive, installs the Windows prerequisites, and continues into Blizzard’s setup wizard. If Battle is already installed on its private drive, choose **Battle → Open Battle.net**. On the first open after updating, Game Desk adds the prerequisites there and continues into the existing launcher. If an older installation is on the main drive, the Battle button installs a new copy on the private drive. Existing games and files on the main drive stay in place.

The private drive gets Microsoft Visual C++ 2010 SP1 x86, Visual C++ 2015–2022 x86 and x64, Wine Gecko 2.47.4 for both architectures, and Wine Mono 10.1.0. Setup reuses verified installers from the main drive when available. If it stops partway, choose **Battle** again to retry. Version 0.1.58 checks the Windows Installer registrations for both Wine Mono packages on this drive. If a previous setup left the DLLs in place but missed a program registration, the next attempt repairs it using the Mono installer.

After Blizzard finishes installing, Game Desk automatically opens the client on its private sign-in runtime. For an existing installation, choose **Battle → Open Battle.net**. **Battle → Last run** shows the latest available Blizzard setup stage and recognized error code for installer runs. If the Wine desktop opens without a sign-in window, exit the Windows session and choose **Battle → Software sign-in**. This starts the installed client with software drawing requested for Qt and turns off WebGL and the browser’s SwiftShader fallback. Game Desk keeps the private Wine display open if Blizzard’s launch desktop exits while the session is still running. After switching back to the regular launcher, Last run also includes the preceding software sign-in summary. For installed client runs, **Last run** checks the primary Blizzard log for sign-in progress even when later attempts logged that another copy was running. The client’s first open downloads a verified 65 MiB Wine runtime and requires 750 MiB free for extraction. Subsequent opens reuse it. Only the installed Battle client on that drive receives the alternate Wine runtime, Gladio graphics and browser settings. The other storefronts use their configured Windows drives.

The [fresh-install and upgrade tests on ARM64 Android 15](https://github.com/bdredenbach/Nth-Game-Desk/actions/runs/47354093250) reached [Blizzard’s sign-in screen](docs/battle-android-sign-in.png) from the Battle button and verified it stayed visible for a full minute. After Battle closed, the original drive restored its configured graphics driver. Account authentication and gameplay still need a device check. [Runtime sources and build details](docs/battle-runtime.md).

## GOG offline installers

1. Open **PC games → GOG → My GOG library**. In your account, choose a game, expand **Download offline backup game installers**, and download the Windows setup EXE and every matching BIN. Keep their original filenames.
2. Open **GOG → Select files**. In the Android file picker, press and hold a file to select multiple parts. Select the EXE by itself for a single-file installer. The app copies the set to private storage, so allow space for the installer files and the installed game.
3. Tap **Install**, finish the Windows wizard on drive C:, and close the Windows session. Game Desk looks for a matching Windows desktop or Start menu shortcut. One clear match enables **Play**. When several match, choose the one you want. Use **Options → Choose installed EXE** for games without a matching shortcut.
4. Use **Options → Add to home screen** to pin the game. The shelf and pin share the launch target and controller. Use **Options → Free up installer space** after the installed target is available. It shows the space reclaimable from cached installer parts and asks before removing them. Reimport the identical set to run the installer again.

Imports show the current filename, part number, and cumulative bytes copied. Android file providers that report sizes also enable a total and percentage bar. Game Desk checks space for the known input sizes before copying. ZIP extraction and the Windows installation can need additional space.

## Save backups

Close the Windows game session, then select **Options → Back up saves**. Choose the dedicated save folder and a destination for the ZIP. For *Runaway: A Road Adventure*, Game Desk suggests a matching installed `SAVEGAME` directory when it finds one. Portable imports can also use a save subfolder in the imported game folder on G:.

Use **Options → Restore saves** for the same shelf game. Select the save folder and ZIP, then confirm. Game Desk validates the archive before replacing matching files and preserves other slots. On a fresh install, **New save folder…** can create a missing destination. To test on a Pixel, save in a new slot, exit the full Windows session, back it up, relaunch from the pinned icon, and load that slot. To check restore, use a spare test slot and verify the restored in-game location.

## Epic Games Store (experimental)

Open **Epic → Install Epic launcher** to download Epic’s official Windows MSI. Finish setup using the default launcher location and close the session. Under **Epic → Open Epic launcher**, sign in with Epic and install an owned Windows title on C:. Exit the Windows session, then use **Epic → Add installed game to shelf**. **Play** and Android pins reopen the selected title through the Epic launcher. The storefront opens the installed client directly from its Windows installation folder. The first attempt uses Epic’s OpenGL renderer. On a 64-bit Epic install, **Open Epic with software rendering** uses WineD3D and Mesa llvmpipe for the storefront. **Open Epic with software rendering (skip update once)** runs the same client with Epic’s `-noselfupdate` argument for this launch. Use it to test a completed update if the storefront closes after displaying its splash screen. The APK includes the two 64-bit Mesa 26.3.1 driver libraries. Game Desk verifies and installs them on the Windows drive when you choose this option. No driver download is needed on the phone. For a software session, Game Desk also makes the driver available in supported 64-bit Epic helper folders. The next regular session removes Game Desk’s driver links. The Epic menu also offers Direct3D. On the default VirGL drive, **Open Epic with Gladio** runs the storefront through the alternate OpenGL driver for this session. **Open Epic with Gladio + DXVK** also gives the launcher DXVK 1.10.3 for its Direct3D device test. **Open Epic with Direct3D (DXVK)** runs both the adapter test and the launcher window through DXVK. **Open Epic with WineD3D Vulkan** keeps the updater on Gladio and uses the bundled WineD3D Vulkan renderer for Direct3D. **Open Epic with Direct3D over Vulkan** also uses WineD3D Vulkan and lets Epic draw its own window with Direct3D. The next normal launch restores the drive’s configured graphics driver and Direct3D libraries. Once a launcher window appears with the usual OpenGL or Direct3D option, subsequent opens, shelf titles, and home-screen shortcuts reuse that renderer for this Windows drive. Game Desk shows **Connecting to Epic…** for up to ten seconds while starting the storefront. If Epic opens in that interval, the connection message clears immediately. If the window is still pending, Game Desk shows elapsed time, a summary of the current attempt and the display and close controls. Choose **Close and view report** to return to the shelf with diagnostics, or **Show Windows** to inspect the guest display. A slow launch offers **Keep waiting** after 90 seconds. Before opening the storefront, Game Desk uses Epic’s installed updater to check its Windows service and register it if missing. During an Epic update, Game Desk keeps the Windows display open when the launcher requests a restart. **Epic → Last run** records the renderer, whether the replacement window appeared, and the exit status when available. For exit status 137, it reports Android memory before launch and after exit. When samples are available during startup, it also reports the lowest observed value and whether Android set its low-memory flag. The first device check should use one single-player title and verify sign-in, download, gameplay and relaunch.

## Steam

From **PC games**, choose **Steam → Install Steam**. Nth Game Desk downloads Valve’s Windows installer over HTTPS and opens it on the same Nth Games drive as your imports. Finish the Windows setup wizard. On later visits choose **Steam → Open Steam**, sign in with Valve, and use **Library** to install and launch games. The emulator’s side menu has a **Keyboard** option. The Steam dialog also has **Last run** after a launch.

The default Windows drive uses a 64-bit Windows 10 Wine configuration with 32-bit application support. Steam selects the game files using your account and the title’s platform support. Game compatibility varies. Steam setup and client files are downloaded at runtime.

## Build

Open this directory in Android Studio. Use JDK 17, Android SDK Platform 35, Build Tools 34.0.0, NDK 24.0.8215888, and CMake 3.22.1. The Gradle wrapper selects Gradle 8.6. The first build downloads the pinned [Mesa Windows archive](https://github.com/pal1000/mesa-dist-win/releases/tag/26.3.1) and checks its SHA-256 before extracting two DLLs with CMake. For an offline build, pass `-PepicMesaArchive=/path/to/mesa3d-26.3.1-release-msvc.7z` to Gradle. The other runtime archives are in the source tree.

On Windows, run the following from the project directory.

~~~powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
~~~

On Linux or macOS, run the following.

~~~sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
~~~

The build produces app/build/outputs/apk/debug/app-debug.apk. Android Studio signs it with the local development certificate by default. The delivered prototype uses a dedicated Nth Game Desk test key. Use the separately supplied private test-signing backup with Android Build Tools apksigner for compatible sideloaded updates. The application ID is com.nthwinpc. This prototype retains the runtime’s target SDK 28.

The prototype APK signing certificate has SHA-256 fingerprint `10:3A:9E:59:14:AD:A4:23:D5:B6:66:D0:A4:FE:98:48:57:EF:13:BB:C8:A1:AD:DC:88:53:F0:A5:5A:97:35:AD`.

**Epic → Last run** also reads saved Windows diagnostics on the device. It checks timestamped startup entries from the launcher and Chromium browser logs, including rotated logs, and looks for an Unreal crash report written during the interval. Copy includes fixed descriptions and recognized error codes. For a run saved by 0.1.29, it can inspect the first two minutes when the saved start timestamp matches the Epic report. New runs use their recorded timestamps within that limit.

Version 0.1.31 reads the report type, process, exception, assertion source and recognized stack frames from a matching Unreal crash context. When a companion Windows minidump contains an exception, Last run can also show its code and recognized module plus offset. Free-form messages, account IDs, command lines, memory addresses and dump contents stay out of the copied summary.

## Verification

With an authorized Android debugging connection, `tools/Get-EpicExitReport.ps1` reads the retained Android logs and the Windows crash context for one startup. For example, run `.\tools\Get-EpicExitReport.ps1 -StartedAt '2026-12-01T07:34:58-05:00'` in PowerShell. Use the date, time and UTC offset from the device, and supply `-Serial` when several devices are connected. The default interval is 35 seconds. The script can read a saved run while Epic is closed and reports when the system records have expired.

The same collector accepts `-Watch` to observe one new launch. Wait for **READY** on the computer, open Epic once on the Pixel, and keep the terminal open until capture finishes. It uses the phone clock, samples Game Desk's processes, and correlates available Android kill records with the new run. It reports recognized EOSH messages, the saved Wine service registry entry and standard host and installer paths. These file checks describe the drive at inspection time.

On the Pixel's 2:28 PM run, EOSH reported `MinimumVersionNotSatisfied` again. The standard EOS service registration and host file were absent and the bundled installer was present. Game Desk observed the Android low-memory flag at 113 MiB available before status 137. The last launcher log category was LogExit. No Android kill event was attributed to the session.

Extract the Windows EOS setup ZIP and run **Set up Epic Online Services.cmd** with the authorized Pixel connected. The helper adds a uniquely named **Install Epic Online Services** shortcut to the active shelf drive. Open **Game Desk → Shortcuts**, press Enter on the laptop to arm the capture, then tap the shortcut once on the phone. It runs the bundled installer with `/install productId=EpicGamesLauncher` and records how far the Windows command got and any return code. After the session finishes, press Enter to check the standard host file and Wine service registration. The packaged helper offers a software-rendered Epic launch with live capture once both are present.

To investigate a completed installation, keep Epic closed and run **Read EOS install logs.cmd** from the extracted ZIP. Select the original setup report on the same laptop. The reader looks for saved installer, service and EOS-related MSI logs modified around that attempt and writes a filtered summary beside the helper. Matching source text is saved in an adjacent local-logs folder for closer inspection. It reads the existing Wine drive over USB.

The December 1 collector identified Epic 20.3.10-60780811 with Unreal 5.5.4. Its ensure expression was the literal `false` and its message contained EOSH. The saved XML and final timestamped launcher log entry fell in the same one-second bucket. The retained Android logs contained no matched kill or crash record.

The 7:34 AM report identifies an Unreal ensure in the EpicGamesLauncher process at CommunityPortalAppManager.cpp line 4224. An ensure can allow execution to continue. The source of status 137 has not yet been identified.

On December 1 the Pixel’s saved 7:34 AM run recorded a Chromium connection notifier error at +5 seconds, an account token request at +10 seconds, and an Unreal crash report at +11 seconds. The token service response and the reason for the process exit are still unknown.

The 0.1.29 Pixel 10 recording showed the Epic splash and then a black display before Game Desk returned to the shelf. Epic confirmed the self-update skip and loaded its web browser helper. A 1034 × 697 window received content before process exit 137. Four Android samples had a minimum of 1073 MiB available and a clear low-memory flag. An interactive sign-in and the cause of the exit remain unverified.

On the Pixel 10 with 0.1.28, the foreground installer confirmed result 0. A subsequent software-rendered launch recorded installer result 0 again, selected a Direct3D 11 adapter, updated a 1034 × 697 window and exited with status 137. Version 0.1.29 lets the user compare that attempt with a single launch of the installed client that skips self-update. Last run distinguishes requesting that option from Epic confirming it. It also records a Windows exit request when present in a new Epic log. The cause of the Pixel process exit and the sign-in outcome remain open.

In both 0.1.27 runs on the Pixel 10, Epic displayed its logo, updated a 1034 × 697 window and exited with status 137. Its report listed WineD3D adapter and OpenGL context warnings. In an offline Wine comparison with host GLX disabled, a helper started in Epic’s overlay folder produced the same adapter warning. Giving it launcher-local Mesa libraries let it create a Direct3D device, clear a frame and present it. Version 0.1.28 extends software mode to the installed Win64 engine, overlay and CEF helper folders. Mixed-architecture folders and existing third-party driver files are respected. When Wine identifies the process, context errors in Last run include its Epic executable name. Whether the Pixel reaches sign-in still needs a device run.

Both 0.1.26 software-rendered attempts after a Pixel 10 reset selected a Direct3D 11 adapter and mapped a launcher window. The display stayed black, Wine reported a missing d3d9.dll, and the first process exited with status 137. In the offline desktop Wine test, a Win64 helper in another directory could not load WineD3D with native-only OpenGL. Version 0.1.27 lets that helper fall back to Wine’s OpenGL. The test helper created a Direct3D 9 object, while the main Epic process still loaded its local Mesa driver and selected feature level 11.1. The report now distinguishes mapping a window from an X server content update. A Pixel sign-in screen still needs verification.

On the Pixel 10, the 0.1.25 DXVK run created a Vulkan device but failed Epic’s adapter test with `0x80070057`. In an offline x86-64 Wine guest, disabling BC texture compression reproduced that result with Epic 20.3.3 and DXVK 1.10.3. It does not identify which requirements the Pixel missed. In the 0.1.26 software test, Wine loaded both Windows Mesa libraries, Epic selected Direct3D feature level 11.1 and its 614 × 346 window remained open across three checks. Sign-in and Android performance still require device testing.

In the 0.1.24 Pixel 10 recording, **Open Epic with WineD3D Vulkan** reached Epic’s Connection Error screen. Direct3D over WineD3D Vulkan failed its adapter test with 0x80004005. In an offline desktop Wine comparison, the same Epic 20.3.3 client failed its adapter test with WineD3D under a restricted Vulkan profile and opened a 614 × 346 window at feature level 11.0 using DXVK. Version 0.1.25 exposes that Direct3D DXVK option. Android also resolves Epic’s sign-in and storefront hostnames for Wine, and Game Desk saves network errors emitted during startup. After a newer attempt fails before opening a window, **Epic → Last run that opened a window** retrieves the earlier report. Online sign-in and sustained rendering on the Pixel still require a device test.

With 0.1.23, two Pixel 10 Direct3D over Vulkan attempts resolved all four Epic service names and created a Vulkan device. Both exited with status 137 before showing a window. Wine reported a failure in `init_vulkan_format_info`. On an ARM64 Vortek guest with BC support disabled in the test driver, the older renderer advertised BC6H and BC7 color attachments that failed the subsequent image query. Version 0.1.24 limits software texture support to the sampled uploads its decoder implements, uses the backing driver's image limits, and preserves native format support. The session report includes up to four distinct rejected color/depth attachment queries and the first and last Wine graphics failures when available. An offline desktop Wine comparison with Epic 20.3.3 reproduced the format error using the old capability responses. With corrected responses the error disappeared and Epic opened a Direct3D 11.1 window. The original desktop comparison also stayed running, so the Pixel exit and online sign-in still need device verification.

On the Pixel 10 with 0.1.22, two launches opened an Epic window, then exited with status 137 and a graphics-device error (0x80004005). The recording briefly showed Epic’s Connection Error screen. In 0.1.23 the Direct3D over Vulkan option opened a launcher window with Epic 20.3.3 and selected a Direct3D 11.1 adapter in an offline desktop Wine test. During Epic startup, Game Desk asks Android’s active network to resolve the four primary and alternate account and launcher names from Epic’s configuration. Wine receives a temporary hosts file with the results. Game Desk refreshes it on network changes and once a minute while the session is active. In an isolated Wine test, Epic used a supplied account address and attempted port 443. Without the mapping, the same request failed at hostname lookup. The session report records the number of resolved names, Wine graphics functions that reported failure, and Epic’s network errors when available. Online sign-in and sustained rendering on the phone still need a device test.

On the Pixel 10 with 0.1.21, the updater recorded result 0 and Epic briefly displayed its **Connection Error** sign-in screen. The service separately recorded installer exit 777006 and the launcher reported graphics error 0x80004005. In 0.1.22, Game Desk keeps a mapped Epic window open across the original process exit and retains Epic online-service errors and numeric libcurl codes emitted during the run. Successful online sign-in still needs a device test.

On the Pixel 10 with 0.1.20, Epic displayed **Completed update** and started verifying and installing again. The copied Gladio report ended after a replacement window opened. In offline Wine 10.10 tests with Epic 20.3.3, the update service exited successfully while its child installer returned 777006. The service recorded this in ProgramData, separately from the launcher. Running Epic’s official install command in the foreground reached its manifest check and returned 11 on the offline fixture without build metadata. Game Desk 0.1.21 reports both results, including installer logs rotated by cleanup. **Epic → Finish pending Epic update** is available after a finished service invocation reports the tested child error. It runs Epic’s installer once on the visible Windows desktop. A confirmed installation returns to the shelf for a normal launch. The Pixel’s installer exit code, completion and sign-in still require an on-device test.

On the Pixel 10 with 0.1.19, WineD3D Vulkan created both a Vulkan instance and a graphics device. Epic showed **Installing update** and reopened once, then timed out waiting for a second replacement window. With 0.1.20’s service preparation, Epic’s official 20.3.3 updater on an offline Wine drive returned 3 when the service was missing, 0 for installation and 0 on two subsequent checks. The launcher then opened and began checking its update manifest with the original process still running. The restart monitor watches activity in both the launcher log and Epic’s separate updater logs. Update completion and sign-in still need an on-device test.

In 0.1.18 on the Pixel 10, both Vulkan modes exited before Epic wrote new launcher log entries. DXVK wrote a graphics log before exiting. The bundled Vortek 2.1 guest expected two shared buffers, while the renderer sent ten and used a different buffer header. Version 0.1.19 packages a matching ARM64 guest driver and replaces the previous driver on the next Vortek launch. The Epic report records Vulkan instance and device creation results. A guest check through the bundled Vulkan loader and Game Desk’s native request handlers enumerated a Mesa software Vulkan adapter and its graphics queue family. Completing Epic’s update and signing in still need a Pixel test.

The guest driver uses [Vortek revision a7746fb](https://github.com/brunodev85/vortek/tree/a7746fbd72882aaf1d1d87d96a36fa6650e454b9). Rebuild it with `tools/build_vortek_guest.sh /path/to/vortek`, an ARM64 glibc cross-compiler, Vulkan and X11 headers, and zstd. The script checks that the guest protocol headers match the renderer before packaging. `tools/VortekGuestCheck.c` exercises the installed Vulkan driver from a Linux guest.

In 0.1.17 on the Pixel 10, Gladio opened the updater and one replacement window. A later restart timed out with graphics error `0x80004005`. The separate Gladio + DXVK attempt exited before Epic wrote new launcher log entries. With 0.1.18’s WineD3D Vulkan settings, the official Epic 20.3.3 client selected a Direct3D 11.1 adapter using Game Desk’s bundled Windows graphics DLLs in an offline x86-64 Wine guest with Mesa software Vulkan. After selecting **Update**, the replacement process selected the adapter again and opened a new updater window. Update completion and sign-in still require a Pixel test. Game Desk now waits briefly for a replacement even if the first process had no window. Session reports can show an updater error alongside a graphics or connection issue.

On a Pixel 10 with 0.1.16, Epic showed **Verifying Update** and opened a replacement window. The session later reported a graphics-device failure (0x80004005). In 0.1.17 Game Desk counts each launcher process’s restart once, shows a waiting message between windows, and reports the Direct3D feature level observed in the Gladio + DXVK session. In an offline x86-64 Wine test with Mesa’s software Vulkan driver, Epic 20.3.3 created a Direct3D 11.0 device through the bundled DXVK libraries and opened its replacement window after Update. Update completion and sign-in on the Pixel still require a device test.

The Pixel 10 on Android 17 showed Epic’s update prompt with Gladio in 0.1.15, then returned to the shelf after **Update**. Version 0.1.16 keeps the session report active after the first window and watches for Epic’s replacement process even if the original process exits with a nonzero status or rotates its log late. The ARM64 Gladio check read a shared texture after the original graphics context closed. All 88 offline Android checks passed. On-device update completion and sign-in remain unverified.

Version 0.1.15 uses the 16-byte shared-memory header expected by Gladio, reads the selected compressed texture mip, and requests an ES 3 configuration for both Gladio and VirGL. The ARM64 client in `tools/GladioGuestCheck.c` runs against the bundled Gladio library. On a headless Mesa host it bound a window, queried the texture limit, read back an RGBA pixel and checked an odd-sized DXT1 texture and mip. A VirGL check read a shared texture through a client context. Epic sign-in on the Pixel 10 still requires an on-device test.

Version 0.1.14 includes a Gladio shader regression check in `tools/EpicShaderCheck.c`. Using the shader files from the official Epic 20.3.3 Windows installer, the host OpenGL ES 3.2 test compiles and links the splash and Slate UI programs through Gladio, draws a textured triangle with each, and checks the resulting pixel. On-device Epic sign-in remains unverified.

Version 0.1.13 passed all 81 automated checks, including renderer selection, existing home-screen shortcuts, and update window replacement, closure and timeout. Epic’s official 20.3.3 Windows client rendered its update prompt with `-opengl` in an offline x86-64 Wine guest. Clicking **Update** started a second `EpicGamesLauncher.exe` with `-ForcedRestart`. The original process exited with status 0, and the replacement displayed “Please wait while we start your update.” Update completion and sign-in on an Android device remain unverified.

Version 0.1.12 passed 76 automated checks. The Epic regression opens the installed client from the shelf, verifies the Windows path and working directory, and checks early-exit reporting on Android API 28 and 35. A separate offline x86-64 Wine 10.0 guest opened a 614 × 346 window titled “Epic Games Launcher” with the official 20.3.3 executable and attempted to reach Epic’s account service. The Pixel 10 sign-in flow still needs an on-device check.

All 74 automated checks passed for 0.1.11. The regression run used 30 published retail *Runaway* save slots and their index file. All 31 files matched the originals after backup and restore. The Android UI tests exercised folder selection, restore confirmation, single and ambiguous GOG shortcut discovery, installer cleanup, and pinned launches. The live storefront tests retrieved the official Windows installers. Epic's MSI registry entry confirms that the Windows launcher accepts the game protocol URI as its command-line argument. In a separate offline x86-64 desktop Wine 10.0 guest, the Windows command prompt ran and Epic's MSI reached its Windows account identifier lookup (WixQueryOsWellKnownSID). The 150-second installer check timed out there before sign-in. The guest also reported a missing 32-bit rundll32. Pixel installation, sign-in, Epic gameplay, and loading a restored Runaway slot still require an on-device test. [Runaway save set](https://www.pcsavegames.com/en/index.php?id=runawayaroadadventure)

Version 0.1.4 passed 36 app tests, including the real Valve installer download, the Windows launch command, failed-download recovery, and reopening an installed or relocated client. An offline x86-64 virtual machine running desktop Wine 10.10 ran a 32-bit Windows command and completed the official Steam setup with exit code 0. The installer created Program Files (x86)/Steam/Steam.exe. Steam sign-in, self-update and gameplay on the Pixel 10 still require an on-device test.

Version 0.1.3 passed 29 Android app tests, including Wine drive preparation with the supplied .kkrieger archive and The Spirit Engine 2 installer. The signed APK's ARM64 renderer also passed a native startup check under QEMU with Android 8.0 (API 26) and Android 17 (API 37) system libraries. The check in tools/VortekStartupCheck.c loads the renderer, calls its JNI Vulkan initializer twice, and checks count-only, partial and full extension lists through Vortek. End-to-end gameplay and the installer window still need testing on a physical Pixel 10.

The production importer passed 13 host checks, including both supplied game files, standalone EXE import, preservation of the original MSI, multi-program ZIP selection, duplicate import handling, and rollback of incomplete imports. The MSI tables identify The Spirit Engine 2 version 1.06. Extracting its payload confirmed a 32-bit Windows GUI executable named The Spirit Engine 2.exe. The .kkrieger ZIP contains the 97,280-byte 32-bit pno0001.exe.

The Robolectric tests exercise the main screen and Windows launch command on API 28 and API 35. The Android tests cover the picker, FPS launch, both controller definitions, the installer-to-game flow with a simulated installed executable, a reused container ID, and recovery when the native display fails to initialize. A separate ARM user-mode test ran the packaged x86-64 Wine executable through Box64 0.4.4 and the optional 0.4.5. On both versions, Wine reported version 10.10. Actual gameplay, installation under Android Wine, rendering, input responsiveness, audio, and saves still require ARM64 device testing. Some bundled upstream native dependencies retain 4 KiB segment alignment, which warrants testing on devices configured for 16 KiB memory pages.

To rerun the importer checks with the originals, compile app/src/main/java/com/winlator/games/GameImport.java and tools/GameImportCheck.java with JDK 17. Run com.winlator.games.GameImportCheck with an empty temporary shelf path, the .kkrieger ZIP path, and the Spirit Engine 2 MSI path as its three arguments. The tester supplies the game files separately.

## Runtime changes

Version 0.1.3 removes the custom graphics-driver loader that crashed on the Pixel 10 while Android was loading Vortek. Vortek opens the system Vulkan driver on its first client request. Existing game entries and containers work with this setting, including containers that previously selected an imported Vortek driver.

Version 0.1.2 completes Windows drive preparation before creating the Android graphics surface. It edits Wine registry files in memory and commits each changed file with a single rename. The Vulkan bridge opens its driver on the first Vulkan context request. Startup reports distinguish installation of system patches, registry settings, Windows components, graphics files and audio configuration. On a matching native crash, the report can include the signal and frames of the faulting thread when Android retains its trace.

The setup regression tests unpack the bundled Wine filesystem, launch through the game list and verify the drive reaches Android display initialization on simulated API 28 and 35. Set NTH_TEST_GAMES_DIR to the directory containing both original game files to repeat the test with those imports. Physical Pixel 10 rendering and gameplay require an on-device retest.

Version 0.1.1 prepares an optional Box64 binary in a temporary file, updates its embedded loader and library paths, and atomically installs the prepared executable. Game launches use the child process handle. A startup failure opens a copyable report on the game screen or when the app reopens. The report includes the last completed startup stage and the available process error. A replacement container must map the imported games before the app reuses it.

Nth Game Desk adds the game library, private file import, Windows Installer dispatch, per-game controller selection, two game presets, launch reports, and profile export with Android’s document picker. The runtime filesystem, native endpoints, and file-provider authority use Nth’s application ID. The checked-in runtime archives already contain this relocation. After replacing archives with the pinned upstream originals, run tools/relocate_runtime.py with Python 3 and zstd before building.

The Winlator application license is included in LICENSE. Upstream component links and credits follow. The .kkrieger preset follows the controls documented by .theprodukkt. The Spirit Engine 2 preset follows the controls in the supplied game manual.

## Upstream README

<p align="center">
	<img src="logo.png" width="376" height="128" alt="Winlator Logo" />
</p>

# Winlator

Winlator is an Android application that lets you to run Windows (x86_64) applications with Wine and Box86/Box64.<br>
This repository stores the latest updates for the Winlator app source.<br>
For more information and releases, please visit the main repository: https://github.com/brunodev85/winlator

# Credits and Third-party apps

- GLIBC Patches by [Termux Pacman](https://github.com/termux-pacman/glibc-packages)
- Wine ([winehq.org](https://www.winehq.org/))
- Box86/Box64 by [ptitseb](https://github.com/ptitSeb)
- Mesa (Turnip/Zink/VirGL) ([mesa3d.org](https://www.mesa3d.org))
- DXVK ([github.com/doitsujin/dxvk](https://github.com/doitsujin/dxvk))
- VKD3D ([gitlab.winehq.org/wine/vkd3d](https://gitlab.winehq.org/wine/vkd3d))
- CNC DDraw ([github.com/FunkyFr3sh/cnc-ddraw](https://github.com/FunkyFr3sh/cnc-ddraw))

Special thanks to all the developers involved in these projects.<br>
Thank you to all the people who believe in this project.
