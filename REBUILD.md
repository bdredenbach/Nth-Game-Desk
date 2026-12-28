# Rebuild Nth-Game-Desk

This Android debug build procedure uses the [December 28, 2026 snapshot](https://github.com/bdredenbach/Nth-Game-Desk/tree/79b2a72721400cdd0e57fffcd64787686b7b3272) of `test/windows11-desktop`. The original source commit is `79b2a72721400cdd0e57fffcd64787686b7b3272`. The recovery branch keeps that commit as its parent. The script checks the committed tree and required files, then exports that exact revision when requested. It ignores local source edits.

## Recover on a new machine

Use a full Git clone, Bash and tar on Linux or WSL. Use a new path for each build. Install the matching tools in the same environment as the shell.

Linux with JDK 17, Python 3, Android platform 35, Build Tools 34.0.0, NDK 24.0.8215888, CMake 3.22.1 and the included Gradle wrapper. A 64-bit Android development machine with network access and ample disk space is recommended. Set ANDROID_HOME and put the SDK command-line tools and Build Tools on PATH. Install the matching platform packages and accept their licenses. Gradle needs access to the configured repositories or a complete dependency cache.

```bash
git clone --branch recovery/rebuild-20261228 https://github.com/bdredenbach/Nth-Game-Desk.git
cd Nth-Game-Desk
bash rebuild.sh check
bash rebuild.sh build ../Nth-Game-Desk-restored
```

The check is read-only. The build creates a new source export and leaves it for inspection, including after a failure. It never replaces an existing directory. A passing source check only establishes Git object integrity and required file presence. Check the actual result of a new build before treating the snapshot as tested.

## Verify the result

Find the test package at `app/build/outputs/apk/debug/app-debug.apk` inside the export. A debug key may differ between machines. Preserve the original signing or upload key and its unlock information in separate protected backups. Compare certificates before installing over an existing app. Never commit credentials or user data.

This pins 0.1.77 (78) on the Windows 11 desktop test line. The build prepares Mesa and Windows VM runtime components from external downloads. Preserve authorized copies of the pinned dependencies and Gradle caches, including caches/nth-windows11. Inspect tools/windows11/prepare.py and .github/workflows/windows11.yml. A working launcher is separate from a provisioned guest. Retain legitimate installation media, entitlements and private disk backups apart from the source. Test only against a copy of a guest disk. Do not publish user drives or account state.

## Keep an independent copy

From the full clone, create a new bundle outside the repository and verify it. Store it on an independent protected drive. Git bundles omit untracked files, service data, LFS object content and release attachments. Keep those separately if needed.

```bash
git bundle create ../Nth-Game-Desk-20261228.bundle --branches --tags --remotes
git bundle verify ../Nth-Game-Desk-20261228.bundle
```

The recovery revision is fixed. After new work, back up the updated branches and repeat the clean build against a newly reviewed revision.
