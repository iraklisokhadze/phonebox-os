# Installing PhoneBox OS on the Nexus 7 (2012)

> **This erases everything on the tablet.** Copy off anything you want to keep first.

You need a computer with `adb` and `fastboot` ([Android platform tools](https://developer.android.com/tools/releases/platform-tools)),
a micro-USB data cable, and a charged tablet (above 50%).

## 1. Check the model

**Settings › About tablet › Model number** (or the label on the back):

- Wi-Fi only: **grouper** → use `phonebox_grouper.zip`
- With a SIM slot: **tilapia** → use `phonebox_tilapia.zip`

The 2013 Nexus 7 (`flo`/`deb`) is a different device and is not supported by this build.

## 2. Update to the last stock firmware (bootloader 4.23)

LineageOS 14.1 needs bootloader **4.23**, which comes with the last official Android 5.1.1 update. Check it in the
bootloader screen (step 3: `BOOTLOADER VERSION`). If it shows an older version, flash Google's factory image
first: [Nexus factory images](https://developers.google.com/android/images) › *nakasi* (grouper) or *nakasig*
(tilapia), 5.1.1 (LMY47V), and run its `flash-all` script.

## 3. Unlock the bootloader

1. On the tablet: **Settings › About tablet**, tap **Build number** seven times. Then
   **Settings › Developer options › USB debugging** on.
2. Connect it to the computer and accept the authorisation prompt on the tablet.
3. On the computer:
   ```sh
   adb reboot bootloader
   fastboot devices          # the tablet should be listed
   fastboot oem unlock       # confirm on the tablet with the volume keys and power; this wipes it
   ```

## 4. Install TWRP recovery

Download TWRP for your model from [twrp.me](https://twrp.me/Devices/Asus/) (*Nexus 7 2012 Wi-Fi* for grouper,
*Nexus 7 2012 3G* for tilapia), then:

```sh
fastboot flash recovery twrp-<version>-grouper.img
```

Using the volume keys, choose **Recovery Mode** and press power. TWRP starts.

## 5. Install PhoneBox OS

1. In TWRP: **Wipe › Advanced Wipe**, tick **Dalvik/ART Cache, System, Data, Cache**, swipe to wipe.
2. Optional, faster storage: **Wipe › Advanced Wipe › Data › Repair or Change File System › Change File System › F2FS**
   (and the same for **Cache**).
3. Copy the zip to the tablet and install it. Either:
   - **Advanced › ADB Sideload**, swipe, then on the computer:
     ```sh
     adb sideload lineage-14.1-<date>-UNOFFICIAL-phonebox_grouper.zip
     ```
   - or `adb push <zip> /sdcard/` and **Install** it from TWRP.
4. **Reboot › System**. The first start takes 5–10 minutes while apps are prepared; later starts take under a minute.

Do not install Google apps (GApps): they are what makes Android slow on this tablet.

## 6. First start

1. The LineageOS setup asks for language and Wi-Fi.
2. The PhoneBox OS home screen appears and opens PhoneBox.
3. On your computer, install the PhoneBox desktop agent and pair the tablet:
   [PhoneBox quick start](https://github.com/ersinkoc/phonebox#quick-start).
   - **USB**: enable **Developer options › USB debugging** on the tablet and connect it.
   - **Wi-Fi**: turn on Wi-Fi pairing in the agent's settings and scan the QR code from the PhoneBox app.

## Installing other apps

Press Home to return to the home screen and tap **Install APK**. Pick an `.apk` file from the tablet's storage,
Downloads or a USB stick (with a USB-OTG adapter) and confirm in the installer. Apps that need Android 8 or newer, or
Google Play Services, will not run.

From a computer you can also use `adb install app.apk`.

Long-press an app on the home screen to uninstall it.

## Updating PhoneBox

- With the desktop agent over USB, PhoneBox updates itself as usual.
- Or install the new `PhoneBox-<version>.apk` with **Install APK**. It replaces the built-in version.

## Going back to stock

Flash the Google factory image from step 2 with `flash-all`, then optionally `fastboot oem lock`.
