# BoxHome: the PhoneBox OS home screen.
LOCAL_PATH := $(call my-dir)
include $(CLEAR_VARS)

LOCAL_PACKAGE_NAME := BoxHome
LOCAL_MODULE_TAGS := optional
LOCAL_SRC_FILES := $(call all-java-files-under, src)
LOCAL_RESOURCE_DIR := $(LOCAL_PATH)/res
LOCAL_SDK_VERSION := current
LOCAL_CERTIFICATE := platform
# Privileged so the system installer accepts APKs opened from here even while "Unknown sources" is off.
LOCAL_PRIVILEGED_MODULE := true
LOCAL_PROGUARD_ENABLED := disabled
# Java 8 rules (effectively-final captures), matching the standalone build in Checks.
LOCAL_JAVA_LANGUAGE_VERSION := 1.8

# Apps PhoneBox OS does not ship. LOCAL_OVERRIDES_PACKAGES keeps them out of the image: launchers (BoxHome replaces
# them) and apps that only use storage and memory on a desk panel. Kept on purpose: Settings, SystemUI, Keyboard
# (LatinIME), PackageInstaller and DocumentsUI (used by "Install APK"), Downloads, Bluetooth, LineageSetupWizard (it
# marks the device as set up; without it the Home button and notifications stay disabled).
LOCAL_OVERRIDES_PACKAGES := \
    Home Launcher2 Launcher3 Trebuchet \
    Browser2 \
    Calendar Contacts DeskClock Email Exchange2 ExactCalculator QuickSearchBox \
    Camera2 Gallery2 Music MusicFX Eleven \
    BasicDreams PhotoTable LiveWallpapersPicker WallpaperPicker EasterEgg \
    LockClock WeatherProvider Terminal Updater \
    PrintRecommendationService \
    MtpDocumentsProvider
# MtpDocumentsProvider ("MTP Host") shows cameras plugged into the tablet in the file picker; it crashed every time
# the picker opened. Copying files from a PC over USB does not use it.

include $(BUILD_PACKAGE)
