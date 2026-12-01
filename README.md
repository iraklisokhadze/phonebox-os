# PhoneBox OS

A small, fast Android system for the **Asus Nexus 7 (2012)** that turns the tablet into a
[PhoneBox](https://github.com/ersinkoc/phonebox) desk panel, and can still install any app from an APK file.

It is LineageOS 14.1 (Android 7.1.2, the newest Android this tablet's drivers support) with most of the apps removed,
low-memory tuning for the tablet's 1 GB of RAM, and a minimal home screen.

| | |
|---|---|
| **Devices** | Nexus 7 2012 Wi-Fi (`grouper`) and 3G (`tilapia`) |
| **Base** | LineageOS 14.1, Android 7.1.2 |
| **Preinstalled** | PhoneBox 0.10.2, **BoxMix** (two-deck music mixer), **TV Remote** (Google TV), **claude.ai**, Jelly browser, WebView 119 (the panel needs 105 or newer), keyboard, Settings, Files, Downloads |
| **Your own apps** | Spotify and other APKs as an app pack you make on your PC ([docs/APPS.md](docs/APPS.md)) |
| **Removed** | Launcher, AOSP browser, gallery, camera, music, calendar, contacts, email, clock, calculator, wallpapers, updater and more ([full list](docs/DESIGN.md#what-is-removed)) |
| **Installing apps** | **Install APK** on the home screen: pick an `.apk` from storage, a USB stick or Downloads |
| **No** | Google apps, account or cloud service |

## Home screen

Two large tiles, **PhoneBox** and **Install APK**, then **Settings** and **Files**, a switch for *Open PhoneBox when
the tablet starts*, and a plain grid of the installed apps. Tap an app to open it; long-press it for **App info** or
**Uninstall**. No wallpaper, widgets or animations.

## Getting started

1. **Build** the system on a Linux PC: [docs/BUILD.md](docs/BUILD.md). In short:
   ```sh
   docker build -t phonebox-os-builder scripts
   docker run --rm -it -v "$PWD":/phonebox-os -v ~/phonebox-os-src:/src -e SRC_DIR=/src \
       phonebox-os-builder /phonebox-os/scripts/build.sh grouper
   ```
   The output is `out/lineage-14.1-<date>-UNOFFICIAL-phonebox_grouper.zip`.
   Or let GitHub build it: **Actions › Build OS › Run workflow** ([details](docs/BUILD.md#building-on-github-actions)).
2. **Install** it on the tablet with TWRP: [docs/INSTALL.md](docs/INSTALL.md).
3. **Connect PhoneBox**: install the PhoneBox desktop agent on your computer
   ([PhoneBox quick start](https://github.com/ersinkoc/phonebox#quick-start)) and pair the tablet over USB or Wi-Fi.

## Repository layout

| Path | What it is |
|---|---|
| `device/` | Build targets `lineage_phonebox_grouper` and `lineage_phonebox_tilapia` (copied to `device/phonebox/` in the source tree) |
| `products/` | `phonebox_common.mk`: everything PhoneBox OS adds and changes, shared by both targets |
| `packages/BoxHome/` | The home screen app (Java, no libraries). Its `Android.mk` also lists the apps that are left out |
| `packages/BoxMix/`, `BoxRemote/`, `ClaudeWeb/` | The mixer, the Google TV remote and the claude.ai app |
| `prebuilt/PhoneBox/` | PhoneBox as a system app; `scripts/fetch-phonebox.sh` downloads and verifies the APK |
| `overlay/` | Changed system defaults (unknown sources, animation speed, screen timeout) |
| `patches/` | Fixes for the upstream Nexus 7 sources, applied by `build.sh` after each sync |
| `manifests/` | The Nexus 7 device, kernel and driver sources added to the LineageOS manifest |
| `scripts/` | `build.sh`, `fetch-phonebox.sh`, `build-app-apks.sh`, `make-app-pack.ps1` (Spotify etc.) and the `Dockerfile` of the build environment |
| `.github/workflows/` | **Checks** on every push, **Build OS** on demand or for a `v*` tag |
| `docs/` | Build, install and design notes |

## Status

This is the first version of the build configuration. It has not yet been built or booted on a tablet: expect to fix
small build issues the first time. See [docs/DESIGN.md](docs/DESIGN.md#next-steps) for what comes next.

PhoneBox is a separate project by its own author (MIT licence); PhoneBox OS only includes its official release APK.
