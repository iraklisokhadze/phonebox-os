# Apps

## Built in

| App | What it does |
|---|---|
| **PhoneBox** | The desk panel. Pair it with the PhoneBox desktop agent on your computer. |
| **BoxMix** | Two-deck music player for music stored on the tablet (see below). |
| **TV Remote** | Remote control for Google TV / Android TV (for example TCL Google TV) over Wi-Fi. |
| **claude.ai** | claude.ai full-screen. The official Claude app needs Android 8.0 or newer, so it cannot run here. |
| **Jelly** | LineageOS's lightweight browser, built on the system WebView (Chromium 119). |

### BoxMix

- Each deck has two sources:
  - **SoundCloud** (orange): opens SoundCloud's mobile site. Log in once (email and password; Google sign-in does
    not work inside apps), then use **Likes** or the search box. On a track's page a bar offers **Deck A** /
    **Deck B**. The deck then shows SoundCloud's own player with the **waveform timeline**; tap the waveform to
    jump. Play, ±10 s, Loop, Volume and the crossfader work as for files. BPM, Tempo and Sync are not available
    for SoundCloud tracks (the player gives no access to the audio). SoundCloud tracks play while BoxMix is open.
  - **Files**: a track on the tablet (Music, Downloads, a USB stick…), with **BPM** detection, a **Tempo** slider
    (±16 %, pitch kept; tap the percentage to reset) and **Sync** to match the other deck's tempo.
- **Play/Pause**, the position bar and **−10 s / +10 s** move within the track, **Loop** repeats it, **Volume**
  sets that deck's level.
- The **crossfader** sets how much of each deck you hear: fully left plays only deck A, fully right only deck B,
  the middle both. **Center** jumps to the middle.
- Music keeps playing when you switch apps or the screen turns off (a notification shows while it plays), and
  pauses when headphones are unplugged.

### TV Remote

1. The TV and the tablet must be on the same Wi-Fi.
2. Open **TV Remote**, tap **Choose TV** and pick the TV (or **Enter IP address…**, found on the TV under
   Settings › Network & Internet).
3. The first time, tap **Pair**: the TV shows a 6-character code; type it in. After that it connects by itself.
4. The tablet's own volume buttons change the TV's volume while the remote is open.

## Spotify and other apps (app pack)

Apps from other companies cannot be included in the public PhoneBox OS build. You download the APK yourself and
turn it into a small zip that TWRP installs into the system, the same as the built-in apps. It stays after
factory resets and when PhoneBox OS is updated.

**1. Download the APK** on your PC, for example Spotify from APKMirror:

- choose a version whose **Min. Android** is **7.0 or lower** (Android 7.1 runs here),
- architecture **armeabi-v7a** (or "universal"/"noarch"),
- type **APK**, not BUNDLE (.apkm / .xapk / .apks files do not work here).

Rename it to the app's name, e.g. `Spotify.apk`.

**2. Make the app pack.** Download
[`scripts/make-app-pack.ps1`](../scripts/make-app-pack.ps1) (Raw › Save as) into `C:\platform-tools`, then in
PowerShell:

```
cd C:\platform-tools
powershell -ExecutionPolicy Bypass -File .\make-app-pack.ps1 -Apk C:\Users\pc\Downloads\Spotify.apk
```

Several apps at once: `-Apk C:\path\Spotify.apk, C:\path\Other.apk`. The result is `phonebox-apps.zip`.

**3. Install it** after PhoneBox OS:

```
.\adb reboot recovery
```

In TWRP: **Advanced › ADB Sideload**, swipe, then:

```
.\adb sideload phonebox-apps.zip
```

**Reboot System**. The app appears on the home screen.

**Updating an app:** install a newer APK with **Install APK** as usual, or make a new app pack and sideload it.

**Removing an app pack app:** in TWRP, **Advanced › File Manager**, delete `/system/app/<Name>` and
`/system/addon.d/60-phonebox-apps.sh`, or flash PhoneBox OS after a full system wipe.

## Trying a new app before the OS build

The **Checks** run of every change builds the apps as `phonebox-apps-debug`. To try one on the tablet:

```
.\adb install -r BoxMix-debug.apk
```

The next PhoneBox OS build replaces it with the built-in version.
