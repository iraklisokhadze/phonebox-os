package os.phonebox.home;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.AsyncTask;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.GridView;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * The PhoneBox OS home screen: a large PhoneBox tile, "Install APK", Settings, Files and a plain grid of apps.
 * Deliberately simple: no wallpaper, widgets, animations or background work beyond loading the app list.
 */
public class HomeActivity extends Activity {
    static final String PHONEBOX_PACKAGE = "net.oxog.phonebox.deskpanel";
    private static final String PREFS = "home";
    private static final String PREF_AUTO_OPEN = "auto_open";
    private static final String PREF_LAST_BOOT = "last_boot";
    private static final int REQ_PICK_APK = 1;
    private static final int REQ_INSTALL = 2;
    private static final int ICON_DP = 48;

    private final List<App> apps = new ArrayList<>();
    private AppAdapter adapter;
    private SharedPreferences prefs;
    private TextView phoneboxTile;
    private int iconPx;

    private final BroadcastReceiver packagesChanged = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            loadApps();
        }
    };

    static final class App {
        final String label;
        final ComponentName component;
        final Drawable icon;
        final boolean system;

        App(String label, ComponentName component, Drawable icon, boolean system) {
            this.label = label;
            this.component = component;
            this.icon = icon;
            this.system = system;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_home);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        Slimmer.runOnce(getApplicationContext(), prefs);
        iconPx = Math.round(ICON_DP * getResources().getDisplayMetrics().density);

        phoneboxTile = (TextView) findViewById(R.id.phonebox);
        phoneboxTile.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openPhoneBox(true);
            }
        });
        findViewById(R.id.install_apk).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickApk();
            }
        });
        findViewById(R.id.settings).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                start(new Intent(Settings.ACTION_SETTINGS));
            }
        });
        findViewById(R.id.files).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openFiles();
            }
        });

        CheckBox autoOpen = (CheckBox) findViewById(R.id.auto_open);
        autoOpen.setChecked(prefs.getBoolean(PREF_AUTO_OPEN, true));
        autoOpen.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton button, boolean checked) {
                prefs.edit().putBoolean(PREF_AUTO_OPEN, checked).apply();
            }
        });

        GridView grid = (GridView) findViewById(R.id.apps);
        adapter = new AppAdapter();
        grid.setAdapter(adapter);
        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                launch(apps.get(position).component);
            }
        });
        grid.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                showAppMenu(view, apps.get(position));
                return true;
            }
        });

        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addAction(Intent.ACTION_PACKAGE_CHANGED);
        filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
        filter.addDataScheme("package");
        registerReceiver(packagesChanged, filter);

        loadApps();
        openPhoneBoxOnceAfterBoot();
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(packagesChanged);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        // The home screen has nothing to go back to.
    }

    // --- PhoneBox ---------------------------------------------------------------------------------------------

    private Intent phoneBoxIntent() {
        return getPackageManager().getLaunchIntentForPackage(PHONEBOX_PACKAGE);
    }

    private void openPhoneBox(boolean userAsked) {
        Intent i = phoneBoxIntent();
        if (i == null) {
            if (userAsked) toast(getString(R.string.phonebox_missing));
            return;
        }
        start(i);
    }

    /** Opens PhoneBox the first time the home screen appears after each boot, if the box is ticked. */
    private void openPhoneBoxOnceAfterBoot() {
        long bootTime = System.currentTimeMillis() - SystemClock.elapsedRealtime();
        long last = prefs.getLong(PREF_LAST_BOOT, 0);
        // The clock can move a little between calls; anything within a minute is the same boot.
        if (Math.abs(bootTime - last) < 60_000) return;
        prefs.edit().putLong(PREF_LAST_BOOT, bootTime).apply();
        if (prefs.getBoolean(PREF_AUTO_OPEN, true)) openPhoneBox(false);
    }

    // --- Install APK ------------------------------------------------------------------------------------------

    private void pickApk() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        // Some storage providers label APKs as generic binaries, so accept those as well and check the file after.
        pick.setType("*/*");
        pick.putExtra(Intent.EXTRA_MIME_TYPES,
                new String[] {ApkProvider.MIME, "application/octet-stream", "application/zip"});
        try {
            startActivityForResult(pick, REQ_PICK_APK);
        } catch (ActivityNotFoundException e) {
            toast(getString(R.string.no_picker));
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_PICK_APK) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                new CopyApkTask().execute(data.getData());
            }
        } else if (requestCode == REQ_INSTALL) {
            File pending = new File(ApkProvider.apkDir(getCacheDir()), ApkProvider.FILE_NAME);
            //noinspection ResultOfMethodCallIgnored
            pending.delete();
            if (resultCode == RESULT_OK) toast(getString(R.string.installed));
            else if (resultCode != RESULT_CANCELED) toast(getString(R.string.install_failed));
            loadApps();
        }
    }

    /** Copies the picked document into our cache (so the grant cannot expire mid-install) and starts the installer. */
    private final class CopyApkTask extends AsyncTask<Uri, Void, String> {
        @Override
        protected void onPreExecute() {
            toast(getString(R.string.reading_apk));
        }

        @Override
        protected String doInBackground(Uri... uris) {
            File dir = ApkProvider.apkDir(getCacheDir());
            if (!dir.isDirectory() && !dir.mkdirs()) return "cannot create " + dir;
            File out = new File(dir, ApkProvider.FILE_NAME);
            byte[] head = new byte[4];
            int headLen = 0;
            try (InputStream in = getContentResolver().openInputStream(uris[0]);
                 OutputStream os = new FileOutputStream(out)) {
                if (in == null) return "no data";
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    while (headLen < head.length && headLen < n) {
                        head[headLen] = buf[headLen];
                        headLen++;
                    }
                    os.write(buf, 0, n);
                }
            } catch (IOException | SecurityException e) {
                //noinspection ResultOfMethodCallIgnored
                out.delete();
                return e.getMessage() != null ? e.getMessage() : e.toString();
            }
            // An APK is a zip file: it starts with "PK\3\4".
            if (headLen < 4 || head[0] != 'P' || head[1] != 'K' || head[2] != 3 || head[3] != 4) {
                //noinspection ResultOfMethodCallIgnored
                out.delete();
                return "";
            }
            return null;
        }

        @Override
        protected void onPostExecute(String error) {
            if (error == null) {
                startInstaller();
            } else if (error.isEmpty()) {
                toast(getString(R.string.not_apk));
            } else {
                toast(getString(R.string.apk_failed, error));
            }
        }
    }

    private void startInstaller() {
        Intent install = new Intent(Intent.ACTION_INSTALL_PACKAGE);
        install.setDataAndType(ApkProvider.uri(), ApkProvider.MIME);
        install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        // BoxHome is a privileged system app, so the installer accepts this even while "Unknown sources" is off.
        install.putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true);
        install.putExtra(Intent.EXTRA_RETURN_RESULT, true);
        install.putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, getPackageName());
        try {
            startActivityForResult(install, REQ_INSTALL);
        } catch (ActivityNotFoundException e) {
            toast(getString(R.string.install_failed));
        }
    }

    // --- Files, apps ------------------------------------------------------------------------------------------

    private void openFiles() {
        // DocumentsUI on Android 7 has no launcher icon; this opens its browsing view.
        Intent browse = new Intent(Intent.ACTION_VIEW);
        browse.setDataAndType(Uri.parse("content://com.android.externalstorage.documents/root/primary"),
                "vnd.android.document/root");
        try {
            startActivity(browse);
        } catch (ActivityNotFoundException e) {
            start(new Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS));
        }
    }

    private void launch(ComponentName component) {
        Intent i = new Intent(Intent.ACTION_MAIN);
        i.addCategory(Intent.CATEGORY_LAUNCHER);
        i.setComponent(component);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        start(i);
    }

    private void showAppMenu(View anchor, final App app) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 1, 0, R.string.app_info);
        if (!app.system) menu.getMenu().add(0, 2, 1, R.string.uninstall);
        menu.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override
            public boolean onMenuItemClick(MenuItem item) {
                Uri pkg = Uri.fromParts("package", app.component.getPackageName(), null);
                if (item.getItemId() == 1) {
                    start(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg));
                } else {
                    start(new Intent(Intent.ACTION_DELETE, pkg));
                }
                return true;
            }
        });
        menu.show();
    }

    private void loadApps() {
        new AsyncTask<Void, Void, List<App>>() {
            @Override
            protected List<App> doInBackground(Void... v) {
                PackageManager pm = getPackageManager();
                Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
                List<App> list = new ArrayList<>();
                for (ResolveInfo ri : pm.queryIntentActivities(main, 0)) {
                    String pkg = ri.activityInfo.packageName;
                    if (pkg.equals(getPackageName())) continue;
                    ApplicationInfo ai = ri.activityInfo.applicationInfo;
                    boolean system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                            && (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
                    Drawable icon = ri.loadIcon(pm);
                    icon.setBounds(0, 0, iconPx, iconPx);
                    list.add(new App(String.valueOf(ri.loadLabel(pm)),
                            new ComponentName(pkg, ri.activityInfo.name), icon, system));
                }
                final Collator collator = Collator.getInstance();
                Collections.sort(list, new Comparator<App>() {
                    @Override
                    public int compare(App a, App b) {
                        return collator.compare(a.label, b.label);
                    }
                });
                return list;
            }

            @Override
            protected void onPostExecute(List<App> list) {
                if (isDestroyed()) return;
                apps.clear();
                apps.addAll(list);
                adapter.notifyDataSetChanged();
                updatePhoneBoxTile();
            }
        }.execute();
    }

    private void updatePhoneBoxTile() {
        boolean installed = phoneBoxIntent() != null;
        phoneboxTile.setAlpha(installed ? 1f : 0.5f);
        Drawable icon = null;
        if (installed) {
            try {
                icon = getPackageManager().getApplicationIcon(PHONEBOX_PACKAGE);
                icon.setBounds(0, 0, iconPx, iconPx);
            } catch (PackageManager.NameNotFoundException ignored) {
                // Removed between the two calls; show the tile without an icon.
            }
        }
        phoneboxTile.setCompoundDrawablesRelative(null, icon, null, null);
    }

    private final class AppAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return apps.size();
        }

        @Override
        public Object getItem(int position) {
            return apps.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            TextView v = (TextView) (convertView != null ? convertView
                    : getLayoutInflater().inflate(R.layout.item_app, parent, false));
            App app = apps.get(position);
            v.setText(app.label);
            v.setCompoundDrawablesRelative(null, app.icon, null, null);
            return v;
        }
    }

    // --- Helpers ----------------------------------------------------------------------------------------------

    private void start(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            toast(e.getMessage() != null ? e.getMessage() : e.toString());
        }
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
