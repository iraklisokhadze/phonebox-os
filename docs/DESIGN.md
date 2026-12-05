# PhoneBox OS design notes

## Why LineageOS 14.1

The Nexus 7 (2012) has a Tegra 3 CPU, 1 GB of RAM and slow eMMC storage. Its graphics, camera and Wi-Fi drivers are
closed binaries from 2015, and the newest Android they work with reliably is **7.1**. LineageOS 14.1 has
maintained device, kernel and driver repositories for both models (`grouper`, `tilapia`), so it is the base with the
fewest unknowns. A from-scratch Linux system would need new drivers for the GPU and touchscreen and could not run
APKs; a newer Android (9 or 10, unofficial builds exist) is noticeably slower on 1 GB.

## What PhoneBox needs

PhoneBox's panel runs in the system WebView and needs **WebView 105 or newer** to scale widgets. The LineageOS 14.1
manifest pins the ARM WebView to **119.0.6045.134**, the last Chromium release for Android 7, so PhoneBox gets the
newest WebView this Android can run. `scripts/build.sh` checks that the real APK (stored with Git LFS) was downloaded.

PhoneBox goes in as a system app signed with its own release key (`LOCAL_CERTIFICATE := PRESIGNED`), so the
PhoneBox agent can update it over adb, and a newer release APK installs over it.

## What is removed

`LOCAL_OVERRIDES_PACKAGES` in `packages/BoxHome/Android.mk` keeps these out of the image:

| Kind | Apps |
|---|---|
| Launchers | Home, Launcher2, Launcher3, Trebuchet (BoxHome replaces them) |
| Browsers | Browser2 (the old AOSP browser; LineageOS's light Jelly browser is kept) |
| Personal apps | Calendar, Contacts, DeskClock, Email, Exchange2, ExactCalculator, QuickSearchBox |
| Media | Camera2, Gallery2, Music, MusicFX, Eleven |
| Decoration | BasicDreams, PhotoTable, LiveWallpapersPicker, WallpaperPicker, EasterEgg |
| LineageOS extras | LockClock, WeatherProvider, Terminal, Updater (there is no update server for this build) |
| Other | PrintRecommendationService |

On top of that the product inherits LineageOS's **mini** configuration instead of **full**.

Kept on purpose: Settings, SystemUI, the keyboard (LatinIME), **PackageInstaller** and **DocumentsUI** (what
"Install APK" uses), Downloads, Bluetooth, the contacts and media *providers* (PhoneBox can read contacts), and the
LineageOS setup wizard. The setup wizard is what marks the device as set up; without it Android keeps the Home button
and notifications disabled.

Any removed app can still be installed from an APK.

## Memory and speed settings

Set in `products/phonebox_common.mk` and `overlay/`:

| Setting | Why |
|---|---|
| `ro.config.low_ram=true` | Android's low-memory mode: smaller caches, lighter system UI, fewer cached processes |
| `ro.sys.fw.bg_apps_limit=8` | At most 8 background apps (LineageOS setting) |
| `pm.dexopt.install=interpret-only` | Installing an APK does not compile it on the spot, so installs are fast |
| `pm.dexopt.bg-dexopt=speed` | Apps are compiled later, while the tablet is idle and charging |
| Animations at 50% | Shorter transitions feel faster on the Tegra 3 |
| Screen timeout 10 min | A desk panel is usually on a charger; PhoneBox can keep the screen on |
| Unknown sources on | APKs install without a trip to Settings |
| No wallpaper behind the home screen | Less GPU and memory work |

The device tree already uses `MALLOC_SVELTE` (smaller memory allocator) and the ROW I/O scheduler.

## The home screen (BoxHome)

A single activity without libraries (about 500 lines of Java):

- **PhoneBox** tile, and PhoneBox opens by itself on the first home screen after each boot (can be switched off).
- **Install APK** opens the system file picker (DocumentsUI), copies the chosen file to the app's cache, checks that
  it is a zip/APK, and hands it to the system installer through a private, read-only content provider. BoxHome is a
  privileged app, so the installer accepts it even if "Unknown sources" is switched off later; the installer still
  shows its permission screen and asks for confirmation.
- **Settings** and **Files**.
- A grid of all launchable apps; long-press for App info or Uninstall. The list refreshes when apps are installed or
  removed.

PhoneBox can also be the home app itself: in PhoneBox, **Settings › Display › Use as the phone's home screen**.
Android then asks which home to use; pick PhoneBox and *Always* for a kiosk-style panel. **Install APK** stays
available from **Settings › Apps › BoxHome**, or by switching the home app back.

## Kernel size

The Nexus 7 (2012) bootloader loads the ramdisk 16 MiB after the kernel. A zImage unpacks the kernel at its
load address and first moves itself past the end of the unpacked kernel, so the unpacked kernel plus the
zImage must fit in those 16 MiB, or the ramdisk is overwritten and the kernel panics with
"Initramfs unpacking failed: junk in compressed archive". The LineageOS 14.1 kernel is 11.0 MiB unpacked;
gzip-compressed (5.2 MiB) it does not fit, so `patches/kernel/asus/grouper` switches it to LZMA. `build.sh`
runs `scripts/inspect-bootimg.py` on every build and fails if the layout does not fit.

## SELinux policy version

Android 7 builds its SELinux policy as version 30. The grouper 3.1 kernel only loads versions 15-26, so
init stops with "policydb version 30 does not match my version range 15-26" and reboots into recovery.
`patches/device/asus/grouper` sets `POLICYVERS := 26`, and `patches/system/sepolicy` drops the
ioctl extended-permission statements (`allowxperm`, `neverallowxperm`) that version 26 cannot express;
ioctl access then falls back to the plain `ioctl` permission, as before Android 7. `build.sh` checks the
version of every built policy.

## Hardware name

Android 7's init takes the device's hardware name only from the kernel command line
(`androidboot.hardware=`); Android 6 also read `/proc/cpuinfo`. The cm-14.1 grouper tree does not set it,
so init looked for `init.unknown.rc` and `fstab.unknown`, mounted nothing and stayed on the boot logo.
`patches/device/asus/grouper/0003` adds `androidboot.hardware=grouper`; `scripts/inspect-bootimg.py`
fails the build when it is missing.

## NVIDIA graphics driver

The Tegra 3 EGL driver loads its OpenGL ES libraries with `dlopen("egl/libGLESv2_tegra.so")`. Android 6
and earlier searched the library paths for such relative names on 32-bit devices; Android 7 opens them
only relative to the current directory, so SurfaceFlinger failed with "EGLContext creation failed" and
the boot logo never went away. `patches/bionic` restores the old fallback for 32-bit relative paths.

## Precompiled framework

LineageOS 14.1 leaves build-time compilation (dexpreopt) off, so the tablet compiled the framework's boot
image with dex2oat on every start. On 1 GB of RAM that never finished: zygote restarted and the boot
animation ran forever. `patches/device/asus/grouper/0004` precompiles the boot image (position-independent,
used straight from /system); apps are still compiled on the device. `build.sh` checks that it is there.

## Storage

The grouper tree's init script still set up Android 4.4-style emulated storage
(`EMULATED_STORAGE_TARGET=/storage/emulated`, `/storage/emulated/legacy`, FUSE `sdcard` services). On Android 7
vold does this, and ART's zygote tried to mount a tmpfs on the old path and failed, so Android never started.
`patches/device/asus/grouper/0005` removes that block; USB OTG drives still mount through `voldmanaged` in
`fstab.grouper`.

## Wi-Fi

LineageOS's default wpa_supplicant config enables optional Protected Management Frames (`pmf=1`). The
Nexus 7 (2012) Broadcom driver cannot install the IGTK keys that needs, so every connection to a router that
offers PMF ended with "Failed to configure IGTK", a disconnect and the network marked "disabled".
`config/wifi/wpa_supplicant_overlay.conf` (read after the main config) sets `pmf=0`.

## Bluetooth, camera and GPS

- **Bluetooth:** the 3.1 kernel has no `CLOCK_BOOTTIME_ALARM` timers. Android 7's Bluetooth stack aborted on
  every start, and a few seconds after boot the tablet froze and was reset. `patches/device/asus/grouper/0007`
  sets `KERNEL_MISSING_CLOCK_BOOTTIME_ALARM` (supported by LineageOS's system/bt).
- **Camera:** Android 7 moved the camera into `cameraserver`, which the old policy did not let open the Tegra
  GPU devices; it crashed and restarted every few seconds. `0008` gives it the access `mediaserver` had.
- **GPS:** the proprietary `glgps` needs OpenSSL functions Android 7 does not have. `0009` does not start it.

## Crash reports

Android 7's crash handler re-raises the crash signal on the crashing thread with `rt_tgsigqueueinfo()` so
`debuggerd` can catch it and write `/data/tombstones`. Kernel 3.1 refuses that (the "send any siginfo to
yourself" rule arrived in 3.9), so every tombstone was empty and the log only showed "unexpected waitpid
response". `patches/kernel/asus/grouper/0002-crash-reports.patch` backports the rule and turns on
`CONFIG_DEBUG_USER`, so the kernel log (`dmesg`, `/proc/last_kmsg`) also records the process, address and
registers of every user-space SIGSEGV, SIGBUS and SIGILL.

## Reflection crash

With Wi-Fi on, system_server (network checks) and cmparts (statistics upload) crashed in
`art::InvokeMethod`, called from `Constructor.newInstance`: the reflection object's `ArtMethod` had no
declaring class (SIGSEGV at 0x78, the class status field). Each crash restarted Android.
`patches/art/0001-repair-stale-reflection-methods.patch` finds the method again by its dex index, repairs
the object and logs `PhoneBox: repaired reflection object for ...` (`adb logcat -s art`), which names the
method involved.

## Web pages and the GPU

Chromium WebView 119 keeps losing its GL context with the Tegra 3 driver ("SharedContextState lost due to
GL_OUT_OF_MEMORY"): PhoneBox showed a white page and heavy pages froze the screen. PhoneBox, Jelly and claude.ai
run without hardware acceleration, so WebView draws them in software
(`patches/frameworks/base/0001-software-rendering-for-listed-apps.patch`, list in `ro.phonebox.swrender`, override
with `persist.sys.phonebox.swrender`). The kernel also gives every GPU job a 5 s timeout, so a hung 3D unit is reset
instead of freezing SurfaceFlinger, and fails a stuck wait instead of panicking.

## Lighter: zram and unused apps

- **zram:** 256 MB of compressed swap in RAM (`patches/kernel/asus/grouper/0005-zram.patch`,
  `patches/device/asus/grouper/0010-zram-swap.patch`, swappiness 100). Check with `adb shell cat /proc/swaps`.
- **Unused system apps** are turned off once by BoxHome (`Slimmer.java`): NFC, SMS push, cell broadcasts, call log
  backup, emergency info, printing, calendar storage, bookmarks, wallpaper and shared-storage backup,
  work-profile setup, Dev Tools, text-to-speech, AudioFX and the weather service. Each stays off until
  re-enabled with `adb shell pm enable <package>`; an app re-enabled by hand is not turned off again. Never turn
  off `com.android.statementservice`: without an intent filter verifier system_server crashes at boot.

## Security notes

- The build is signed with the AOSP **test keys**, like most unofficial LineageOS builds. That is fine for a
  personal tablet; to publish builds, sign them with your own keys
  ([LineageOS: signing builds](https://wiki.lineageos.org/signing_builds)).
- Android 7.1's last security patch is from 2019 (LineageOS 14.1 backports ended then). Use the tablet as a desk
  panel on your own network, not for banking or email.
- `userdebug` builds allow `adb root`. Build with `BUILD_TYPE=user` to turn that off.

## Next steps

1. First build and boot on a real tablet; fix whatever the first build turns up.
2. Measure free RAM with PhoneBox open (`adb shell dumpsys meminfo`) and tune `bg_apps_limit` and the dalvik heap.
3. Optional zram (compressed swap): the kernel has the driver but `CONFIG_ZRAM` is off in
   `lineageos_grouper_defconfig`. It needs a kernel config fragment (`TARGET_KERNEL_ADDITIONAL_CONFIG`) and a
   `zramsize` entry in the fstab.
4. A boot animation and wallpaper colour for PhoneBox OS.
