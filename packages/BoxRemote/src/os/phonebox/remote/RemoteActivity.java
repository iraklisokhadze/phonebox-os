package os.phonebox.remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.util.Log;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.SSLException;

/**
 * Remote control for a Google TV / Android TV. Finds the TV on the Wi-Fi (mDNS), pairs once with the code the TV
 * shows, then sends key presses. The tablet's own volume buttons control the TV while this screen is open.
 */
public class RemoteActivity extends Activity {
    private static final String TAG = "BoxRemote";
    private static final String SERVICE_TYPE = "_androidtvremote2._tcp.";
    private static final String PREFS = "remote";

    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private TextView status;
    private ClientCert cert;
    private volatile AtvProtocol.Remote remote;
    private Thread remoteThread;
    private boolean visible;

    // --- Lifecycle -----------------------------------------------------------------------------------------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_remote);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        status = (TextView) findViewById(R.id.status);

        findViewById(R.id.choose).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                chooseTv();
            }
        });
        status.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (remote == null && host() != null) connect();
            }
        });

        bindKey(R.id.k_power, KeyEvent.KEYCODE_POWER);
        bindKey(R.id.k_input, KeyEvent.KEYCODE_TV_INPUT);
        bindKey(R.id.k_settings, KeyEvent.KEYCODE_SETTINGS);
        bindKey(R.id.k_up, KeyEvent.KEYCODE_DPAD_UP);
        bindKey(R.id.k_down, KeyEvent.KEYCODE_DPAD_DOWN);
        bindKey(R.id.k_left, KeyEvent.KEYCODE_DPAD_LEFT);
        bindKey(R.id.k_right, KeyEvent.KEYCODE_DPAD_RIGHT);
        bindKey(R.id.k_ok, KeyEvent.KEYCODE_DPAD_CENTER);
        bindKey(R.id.k_back, KeyEvent.KEYCODE_BACK);
        bindKey(R.id.k_home, KeyEvent.KEYCODE_HOME);
        bindKey(R.id.k_vol_down, KeyEvent.KEYCODE_VOLUME_DOWN);
        bindKey(R.id.k_vol_up, KeyEvent.KEYCODE_VOLUME_UP);
        bindKey(R.id.k_mute, KeyEvent.KEYCODE_VOLUME_MUTE);
        bindKey(R.id.k_rewind, KeyEvent.KEYCODE_MEDIA_REWIND);
        bindKey(R.id.k_play, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
        bindKey(R.id.k_ff, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD);
    }

    @Override
    protected void onStart() {
        super.onStart();
        visible = true;
        if (host() == null) {
            chooseTv();
        } else {
            connect();
        }
    }

    @Override
    protected void onStop() {
        visible = false;
        disconnect(); // reconnects in a second when the screen comes back; saves battery meanwhile
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        network.shutdownNow();
        super.onDestroy();
    }

    /** The tablet's volume buttons change the TV's volume while the remote is open. */
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (remote != null && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            send(keyCode);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    // --- Keys ----------------------------------------------------------------------------------------------

    private void bindKey(int viewId, final int keyCode) {
        findViewById(viewId).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                send(keyCode);
            }
        });
    }

    private void send(final int keyCode) {
        final AtvProtocol.Remote r = remote;
        if (r == null) {
            if (host() != null) connect();
            return;
        }
        network.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    r.key(keyCode);
                } catch (IOException e) {
                    Log.w(TAG, "key failed", e);
                    r.close(); // the read loop notices and the status shows "not connected"
                }
            }
        });
    }

    // --- Connection ----------------------------------------------------------------------------------------

    private String host() {
        return prefs.getString("host", null);
    }

    private String tvName() {
        return prefs.getString("name", host());
    }

    private ClientCert cert() throws Exception {
        if (cert == null) cert = ClientCert.loadOrCreate(getFilesDir(), "PhoneBox OS " + Build.MODEL);
        return cert;
    }

    private void setStatus(final String text) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                status.setText(text);
            }
        });
    }

    private void connect() {
        final String host = host();
        if (host == null || remote != null) return;
        setStatus(getString(R.string.connecting, tvName()));
        network.execute(new Runnable() {
            @Override
            public void run() {
                if (remote != null || !visible) return;
                try {
                    final AtvProtocol.Remote r = new AtvProtocol.Remote(cert(), host, Build.MODEL, Build.MANUFACTURER,
                            new AtvProtocol.RemoteListener() {
                                @Override
                                public void onReady() {
                                    setStatus(getString(R.string.connected, tvName()));
                                }

                                @Override
                                public void onPowerState(boolean on) {
                                    setStatus(getString(on ? R.string.connected : R.string.tv_off, tvName()));
                                }
                            });
                    remote = r;
                    remoteThread = new Thread(new Runnable() {
                        @Override
                        public void run() {
                            r.run();
                            if (remote == r) remote = null;
                            if (visible) setStatus(getString(R.string.disconnected, tvName()));
                        }
                    }, "remote");
                    remoteThread.start();
                } catch (SSLException e) {
                    // An unpaired client certificate is refused during the TLS handshake.
                    Log.i(TAG, "remote refused, pairing needed", e);
                    askToPair(host);
                } catch (Exception e) {
                    Log.w(TAG, "connect failed", e);
                    setStatus(getString(R.string.disconnected, tvName()));
                }
            }
        });
    }

    private void disconnect() {
        final AtvProtocol.Remote r = remote;
        remote = null;
        if (r != null) {
            // Closing a TLS socket sends a close message to the TV: network I/O, which Android forbids on the
            // main thread (NetworkOnMainThreadException crashed the app when leaving it).
            new Thread(new Runnable() {
                @Override
                public void run() {
                    r.close();
                }
            }, "remote-close").start();
        }
    }

    // --- Pairing -------------------------------------------------------------------------------------------

    private void askToPair(final String host) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (!visible) return;
                new AlertDialog.Builder(RemoteActivity.this)
                        .setMessage(getString(R.string.need_pairing, tvName()))
                        .setPositiveButton(R.string.pair, new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                pair(host);
                            }
                        })
                        .setNegativeButton(R.string.cancel, null)
                        .show();
            }
        });
    }

    private void pair(final String host) {
        setStatus(getString(R.string.pairing));
        network.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final AtvProtocol.Pairing p = new AtvProtocol.Pairing(cert(), host);
                    p.start("PhoneBox OS " + Build.MODEL);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            askForCode(p);
                        }
                    });
                } catch (Exception e) {
                    Log.w(TAG, "pairing start failed", e);
                    pairingFailed(e);
                }
            }
        });
    }

    private void askForCode(final AtvProtocol.Pairing p) {
        final EditText code = new EditText(this);
        code.setHint(R.string.pair_hint);
        code.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        code.setFilters(new InputFilter[] {new InputFilter.LengthFilter(6), new InputFilter.AllCaps()});
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.pair_title, tvName()))
                .setMessage(R.string.pair_message)
                .setView(code)
                .setCancelable(false)
                .setPositiveButton(R.string.ok, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        final String entered = code.getText().toString();
                        network.execute(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    p.finish(entered);
                                    p.close();
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            Toast.makeText(RemoteActivity.this, R.string.paired, Toast.LENGTH_SHORT).show();
                                            connect();
                                        }
                                    });
                                } catch (final IllegalArgumentException e) {
                                    // Typo: the TV still shows the same code, so ask again on the same connection.
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            Toast.makeText(RemoteActivity.this, e.getMessage(), Toast.LENGTH_LONG).show();
                                            askForCode(p);
                                        }
                                    });
                                } catch (Exception e) {
                                    p.close();
                                    pairingFailed(e);
                                }
                            }
                        });
                    }
                })
                .setNegativeButton(R.string.cancel, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        network.execute(new Runnable() {
                            @Override
                            public void run() {
                                p.close();
                            }
                        });
                        setStatus(getString(R.string.disconnected, tvName()));
                    }
                })
                .show();
    }

    private void pairingFailed(final Exception e) {
        final String why = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        setStatus(getString(R.string.pair_failed, why));
    }

    // --- Finding the TV ------------------------------------------------------------------------------------

    /** Lists TVs found on the network (updated live) plus "Enter IP address…". */
    private void chooseTv() {
        final NsdManager nsd = (NsdManager) getSystemService(Context.NSD_SERVICE);
        final List<String[]> found = new ArrayList<>(); // {name, host}
        final ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1);
        adapter.add(getString(R.string.enter_ip));
        final ArrayDeque<NsdServiceInfo> toResolve = new ArrayDeque<>();
        final boolean[] resolving = {false};

        final NsdManager.ResolveListener[] resolver = new NsdManager.ResolveListener[1];
        final Runnable resolveNext = new Runnable() {
            @Override
            public void run() {
                // NsdManager on Android 7 resolves one service at a time.
                if (resolving[0] || toResolve.isEmpty()) return;
                resolving[0] = true;
                nsd.resolveService(toResolve.poll(), resolver[0]);
            }
        };
        resolver[0] = new NsdManager.ResolveListener() {
            @Override
            public void onResolveFailed(NsdServiceInfo info, int errorCode) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        resolving[0] = false;
                        resolveNext.run();
                    }
                });
            }

            @Override
            public void onServiceResolved(final NsdServiceInfo info) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        resolving[0] = false;
                        String host = info.getHost().getHostAddress();
                        boolean known = false;
                        for (String[] f : found) known |= f[1].equals(host);
                        if (!known) {
                            found.add(new String[] {info.getServiceName(), host});
                            adapter.insert(info.getServiceName() + "\n" + host, found.size() - 1);
                        }
                        resolveNext.run();
                    }
                });
            }
        };
        final NsdManager.DiscoveryListener discovery = new NsdManager.DiscoveryListener() {
            @Override
            public void onServiceFound(final NsdServiceInfo info) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        toResolve.add(info);
                        resolveNext.run();
                    }
                });
            }

            @Override
            public void onServiceLost(NsdServiceInfo info) {
            }

            @Override
            public void onDiscoveryStarted(String serviceType) {
            }

            @Override
            public void onDiscoveryStopped(String serviceType) {
            }

            @Override
            public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                Log.w(TAG, "discovery failed " + errorCode);
            }

            @Override
            public void onStopDiscoveryFailed(String serviceType, int errorCode) {
            }
        };
        nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery);

        new AlertDialog.Builder(this)
                .setTitle(R.string.searching)
                .setAdapter(adapter, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which < found.size()) {
                            useTv(found.get(which)[0], found.get(which)[1]);
                        } else {
                            enterIp();
                        }
                    }
                })
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(DialogInterface d) {
                        try {
                            nsd.stopServiceDiscovery(discovery);
                        } catch (IllegalArgumentException ignored) {
                            // Discovery never started.
                        }
                    }
                })
                .show();
    }

    private void enterIp() {
        final EditText ip = new EditText(this);
        ip.setHint(R.string.ip_hint);
        ip.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        if (host() != null) ip.setText(host());
        new AlertDialog.Builder(this)
                .setTitle(R.string.enter_ip)
                .setView(ip)
                .setPositiveButton(R.string.ok, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        String h = ip.getText().toString().trim();
                        if (!h.isEmpty()) useTv(h, h);
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void useTv(String name, String host) {
        disconnect();
        prefs.edit().putString("host", host).putString("name", name).apply();
        connect();
    }
}
