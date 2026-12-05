# What PhoneBox OS adds to, and changes in, LineageOS 14.1 (Android 7.1.2) on the Nexus 7 (2012).
# Shared by every PhoneBox OS product. See docs/DESIGN.md for the reasoning behind each item.

# --- Apps -------------------------------------------------------------------------------------------------------
# PhoneBox      the desk panel app (prebuilt from the PhoneBox release, see prebuilt/PhoneBox)
# BoxHome       the light home screen: PhoneBox, "Install APK", installed apps. Its Android.mk also removes the
#               apps PhoneBox OS does not ship (LOCAL_OVERRIDES_PACKAGES).
# PackageInstaller and DocumentsUI come from AOSP and are what "Install APK" uses; they are kept on purpose.
PRODUCT_PACKAGES += \
    PhoneBox \
    BoxHome

# PhoneBox OS apps (packages/): BoxMix (two-deck music mixer), BoxRemote (Google TV remote) and ClaudeWeb
# (claude.ai full-screen; the official Claude app needs Android 8). LineageOS's Jelly browser is kept as the
# browser. Third-party apps such as Spotify come as a separate app pack (scripts/make-app-pack.ps1).
PRODUCT_PACKAGES += \
    BoxMix \
    BoxRemote \
    ClaudeWeb

# The panel needs WebView 105 or newer. The LineageOS 14.1 manifest pins the arm prebuilt to 119.0.6045.134, the
# last Chromium release for Android 7; scripts/build.sh checks that the real APK (Git LFS) was downloaded.

# --- Default settings -------------------------------------------------------------------------------------------
# Unknown sources on (so APK files install), animations at half length.
PRODUCT_PACKAGE_OVERLAYS += vendor/phonebox/overlay

# --- Wi-Fi -----------------------------------------------------------------------------------------------------
# No Protected Management Frames: the Broadcom driver cannot install IGTK keys (see the file).
PRODUCT_COPY_FILES += \
    vendor/phonebox/config/wifi/wpa_supplicant_overlay.conf:system/etc/wifi/wpa_supplicant_overlay.conf

# --- Memory: the 2012 Nexus 7 has 1 GB of RAM ------------------------------------------------------------------
# Android's low-memory mode: smaller caches, fewer background processes, lighter system UI.
PRODUCT_PROPERTY_OVERRIDES += \
    ro.config.low_ram=true \
    ro.sys.fw.bg_apps_limit=8

# Compile apps ahead of time when idle/charging rather than at install, so installs are quick on the slow eMMC.
PRODUCT_PROPERTY_OVERRIDES += \
    pm.dexopt.install=interpret-only \
    pm.dexopt.bg-dexopt=speed

# Identify the build in Settings > About.
PRODUCT_PROPERTY_OVERRIDES += \
    ro.phonebox.os.version=0.1.0

# --- Graphics: apps that draw web pages in software --------------------------------------------------------------
# Chromium WebView keeps losing its GL context with the Tegra 3 driver (GL_OUT_OF_MEMORY): PhoneBox stayed white and
# pages froze the screen. These apps get no hardware acceleration (patches/frameworks/base). Override on the tablet:
#   adb shell setprop persist.sys.phonebox.swrender none          (all apps on the GPU again)
#   adb shell setprop persist.sys.phonebox.swrender pkg1,pkg2     (another list; at most 91 characters)
PRODUCT_PROPERTY_OVERRIDES += \
    ro.phonebox.swrender=net.oxog.phonebox.deskpanel,org.lineageos.jelly,os.phonebox.claudeweb,os.phonebox.mix
