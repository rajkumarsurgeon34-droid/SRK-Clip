# SRK Clip

**SRK Clip** is a screen recorder by **Dr. M. Rajkumar** ([ShazVerse Technologies](https://shazverse.com)), part of the SRK app family.

| Platform | What it does |
|---|---|
| **Windows 10/11** | Record your whole screen, a window or a tab, with camera and voice. Each recording comes with an on-device transcript, key moments and screenshots, saved on your own PC. |
| **Android** | Record your phone screen with microphone sound (480p, 720p or 1080p), with a 3-second countdown, a Quick Settings tile and a notification Stop button. Recordings are saved to *Movies/SRK Clip*, where you can play, share, rename or delete them. |

## Download

Open the **[Releases](../../releases/latest)** page and download:

- `SRK-Clip-Setup-Windows.exe`: run it to install on Windows. If SmartScreen warns you, click **More info → Run anyway**. The app is not code-signed.
- `SRK-Clip.apk`: open it on your phone and allow *Install unknown apps* when asked.

Each push to `main` builds both files automatically with GitHub Actions (**Actions → Build SRK Clip**).

## Build it yourself

- Windows app: see [`desktop/README.md`](desktop/README.md) (`cd desktop && pnpm install && pnpm tauri:build`).
- Android app: `cd android && gradle assembleRelease` (JDK 17 and the Android SDK).

## Credits and licence

The Windows app is a rebranded build of [Clipy](https://github.com/clipy-recorder/clipy) by the Clipy authors, used under the Apache License 2.0 (see `LICENSE` and `NOTICE`). The original README is kept in [`docs/CLIPY-UPSTREAM-README.md`](docs/CLIPY-UPSTREAM-README.md). The Android app in `android/` was written for SRK Clip. SRK Clip is not affiliated with or endorsed by Clipy.
