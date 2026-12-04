# Battle.net runtime on Android

The optional runtime uses [Kron4ek’s Wine-Proton 10.0-4 WoW64 build](https://github.com/Kron4ek/Wine-Builds/releases/tag/proton-10.0-4). The app checks the SHA-256 digest before unpacking the download.

The two replacement Wine files come from [Valve’s Wine source at b8fdff8e1f8](https://github.com/ValveSoftware/wine/tree/b8fdff8e1f855b5276ec4ddca0f31b2792554322). The build selects Wine’s existing Android socket path in the server and client and configures Wine with `--without-unwind` for the libraries available on Android. The [build workflow](https://github.com/bdredenbach/Nth-Game-Desk/blob/4a38afde6884e337a3cb8b7f029fd955ce2ee24f/.github/workflows/battle-engine-trial.yml) contains the source changes and build commands.

The [packaging workflow](https://github.com/bdredenbach/Nth-Game-Desk/blob/51dd23c576224ed624e81847a5d504929138e802/.github/workflows/battle-runtime-overlay.yml) adds Ubuntu’s ARM64 libgmp10 package, version 2:6.3.0+dfsg-2ubuntu6.1. The [Ubuntu source and packaging](https://launchpad.net/ubuntu/+source/gmp/2:6.3.0+dfsg-2ubuntu6.1) and the included notices identify the corresponding sources and licensing.


## Android emulator results

On an ARM64 Android 15 device with 4096-byte pages, Blizzard’s account field and Continue button were visible 60 seconds after the form first appeared. The same browser arguments with Game Desk’s bundled Wine did not show a sign-in form. Ubisoft Connect started on a separate test drive with the private Wine runtime and software-rendering arguments. It showed its desktop shortcut and never displayed account fields during the observation period. The app selects this runtime only for Battle.net. [Three-way comparison](https://github.com/bdredenbach/Nth-Game-Desk/actions/runs/47352358012).

The [source-built APK shelf test](https://github.com/bdredenbach/Nth-Game-Desk/actions/runs/47355354543) opened Blizzard’s account form, force-closed the session, reopened the shared drive, and checked all four existing storefront entry points. Steam, Epic, and EA started their Windows installers using VirGL and WineD3D. GOG opened its Android file picker. Account authentication and game launches were outside this test.
