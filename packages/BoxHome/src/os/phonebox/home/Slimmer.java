package os.phonebox.home;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.util.Log;

/**
 * Turns off system apps PhoneBox OS does not need, so they never start and use none of the tablet's 1 GB of RAM.
 * Runs once per list version. An app is only turned off while it is in its default state, so one re-enabled by hand
 * ({@code adb shell pm enable <package>}) stays on.
 */
final class Slimmer {
    private static final String TAG = "BoxHome";
    private static final String PREF_DONE = "slimmed_version";
    /** Raise when the list changes, so the new entries are applied once. */
    private static final int VERSION = 1;

    private static final String[] UNUSED = {
        "com.android.nfc",                      // NFC tap features
        "com.android.smspush",                  // WAP push for SMS: Wi-Fi tablet
        "com.android.cellbroadcastreceiver",    // emergency broadcasts over the mobile network
        "com.android.calllogbackup",            // backs up phone call logs
        "com.android.emergency",                // emergency info for the phone dialer
        "com.android.printspooler",             // printing
        "com.android.providers.calendar",       // calendar storage; no calendar app
        "com.android.bookmarkprovider",         // bookmarks of the removed AOSP browser
        "com.android.wallpaperbackup",          // wallpaper backup
        "com.android.sharedstoragebackup",      // adb backup of shared storage
        "com.android.managedprovisioning",      // work profiles / company device setup
        "com.android.development",              // Dev Tools app
        "com.svox.pico",                        // text-to-speech voice
        "org.cyanogenmod.audiofx",              // equalizer
        "org.cyanogenmod.weatherservice",       // weather for LineageOS widgets
    };

    // Never add com.android.statementservice: Android 7's package manager requires an intent filter verifier and
    // system_server crashes at every boot without it ("There must be at least one intent filter verifier").

    private Slimmer() {
    }

    /** Applies the list in the background if this version has not run yet. */
    static void runOnce(final Context context, final SharedPreferences prefs) {
        if (prefs.getInt(PREF_DONE, 0) >= VERSION) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                PackageManager pm = context.getPackageManager();
                for (String pkg : UNUSED) {
                    try {
                        if (pm.getApplicationEnabledSetting(pkg) == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) {
                            pm.setApplicationEnabledSetting(pkg, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, 0);
                            Log.i(TAG, "turned off " + pkg);
                        }
                    } catch (IllegalArgumentException e) {
                        // Not installed on this build.
                    } catch (SecurityException e) {
                        Log.w(TAG, "cannot turn off " + pkg, e);
                    }
                }
                prefs.edit().putInt(PREF_DONE, VERSION).apply();
            }
        }, "slimmer").start();
    }
}
