package os.phonebox.mix;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.provider.OpenableColumns;
import android.view.View;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

/** The two decks and the crossfader. All playback happens in {@link MixService}. */
public class MixActivity extends Activity implements MixService.Listener {
    private static final int REQ_PICK = 10; // + deck number
    private static final int REQ_SOUNDCLOUD = 20; // + deck number
    private static final int SKIP_MS = 10_000;
    private static final int TICK_MS = 250;

    private final DeckViews[] views = new DeckViews[2];
    private final Handler handler = new Handler();
    private MixService service;
    private SeekBar crossfader;
    /** Crossfader position, kept here too for the SoundCloud decks (0 = only A, 1 = only B). */
    private float crossfade = 0.5f;
    /** Tracks chosen while the service was not bound yet (it binds asynchronously in onStart). */
    private final Uri[] pending = new Uri[2];

    /** The widgets of one deck. */
    private final class DeckViews {
        final int index;
        final TextView title;
        final TextView time;
        final SeekBar position;
        final Button play;
        final CheckBox loop;
        final SeekBar volume;
        final TextView bpm;
        final SeekBar tempo;
        final Button tempoValue;
        final ScPlayer sc;
        /** Deck volume used while the deck plays SoundCloud (local decks keep theirs in the service). */
        float scVolume = 1f;
        boolean dragging;
        boolean draggingTempo;

        DeckViews(final int index, View root, int labelRes, int colorRes) {
            this.index = index;
            TextView label = (TextView) root.findViewById(R.id.label);
            label.setText(labelRes);
            label.setTextColor(getColor(colorRes));
            title = (TextView) root.findViewById(R.id.title);
            time = (TextView) root.findViewById(R.id.time);
            position = (SeekBar) root.findViewById(R.id.position);
            play = (Button) root.findViewById(R.id.play);
            loop = (CheckBox) root.findViewById(R.id.loop);
            volume = (SeekBar) root.findViewById(R.id.volume);
            volume.setProgress(100);
            bpm = (TextView) root.findViewById(R.id.bpm);
            tempo = (SeekBar) root.findViewById(R.id.tempo);
            tempoValue = (Button) root.findViewById(R.id.tempo_value);
            sc = new ScPlayer((WebView) root.findViewById(R.id.sc_player));
            root.findViewById(R.id.soundcloud).setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openSoundCloud(index);
                }
            });

            tempo.setOnSeekBarChangeListener(new SimpleSeek() {
                @Override
                public void onStartTrackingTouch(SeekBar bar) {
                    draggingTempo = true;
                }

                @Override
                public void onStopTrackingTouch(SeekBar bar) {
                    draggingTempo = false;
                }

                @Override
                public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                    if (fromUser && service != null) service.setSpeed(index, speedOf(value));
                }
            });
            tempoValue.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (service != null) service.setSpeed(index, 1f); // tap the percentage: back to the original tempo
                }
            });
            root.findViewById(R.id.sync).setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (service != null && !service.sync(index)) {
                        Toast.makeText(MixActivity.this, R.string.sync_failed, Toast.LENGTH_SHORT).show();
                    }
                }
            });

            root.findViewById(R.id.open).setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    pick(index);
                }
            });
            root.findViewById(R.id.back10).setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (sc.isLoaded()) {
                        sc.skip(-SKIP_MS);
                    } else if (service != null) {
                        service.skip(index, -SKIP_MS);
                    }
                }
            });
            root.findViewById(R.id.fwd10).setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (sc.isLoaded()) {
                        sc.skip(SKIP_MS);
                    } else if (service != null) {
                        service.skip(index, SKIP_MS);
                    }
                }
            });
            play.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (sc.isLoaded()) {
                        sc.toggle();
                    } else if (service != null) {
                        service.toggle(index);
                    }
                    refresh();
                }
            });
            loop.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton button, boolean checked) {
                    sc.setLoop(checked);
                    if (service != null) service.setLoop(index, checked);
                }
            });
            volume.setOnSeekBarChangeListener(new SimpleSeek() {
                @Override
                public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                    if (!fromUser) return;
                    if (sc.isLoaded()) {
                        scVolume = value / 100f;
                        applyScVolume();
                    } else if (service != null) {
                        service.setDeckVolume(index, value / 100f);
                    }
                }
            });
            position.setOnSeekBarChangeListener(new SimpleSeek() {
                @Override
                public void onStartTrackingTouch(SeekBar bar) {
                    dragging = true;
                }

                @Override
                public void onStopTrackingTouch(SeekBar bar) {
                    dragging = false;
                    if (sc.isLoaded()) {
                        sc.seekTo(bar.getProgress());
                    } else if (service != null) {
                        service.seekTo(index, bar.getProgress());
                    }
                }

                @Override
                public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                    if (fromUser) time.setText(format(value) + " / " + format(bar.getMax()));
                }
            });
        }

        void applyScVolume() {
            sc.setVolume(MixService.gain(index, crossfade, scVolume));
        }

        /** Shows a SoundCloud deck: its own waveform is the timeline, so the position bar is hidden. */
        void refreshSoundCloud() {
            title.setText(sc.title());
            if (sc.hasFailed()) {
                play.setText(R.string.play);
            } else if (!sc.isReady()) {
                play.setText(R.string.loading);
            } else {
                play.setText(sc.isPlaying() ? R.string.pause : R.string.play);
            }
            play.setEnabled(sc.isReady() && !sc.hasFailed());
            loop.setChecked(sc.loop());
            volume.setProgress(Math.round(scVolume * 100));
            bpm.setText(sc.hasFailed() ? R.string.sc_cant_play : R.string.bpm_soundcloud);
            tempo.setEnabled(false);
            tempoValue.setEnabled(false);
            position.setVisibility(View.GONE);
            time.setText(format(sc.position()) + " / " + format(sc.duration()));
        }

        void refresh() {
            if (sc.isLoaded()) {
                refreshSoundCloud();
                return;
            }
            position.setVisibility(View.VISIBLE);
            tempo.setEnabled(true);
            tempoValue.setEnabled(true);
            if (service == null) return;
            MixService.Deck d = service.deck(index);
            title.setText(d.isLoaded() ? d.title() : getString(R.string.no_track));
            if (!d.isLoaded()) {
                play.setText(R.string.play);
            } else if (!d.isReady()) {
                play.setText(R.string.loading);
            } else {
                play.setText(d.isPlaying() ? R.string.pause : R.string.play);
            }
            play.setEnabled(d.isReady());
            loop.setChecked(d.loop());
            volume.setProgress(Math.round(d.volume() * 100));
            if (!d.isLoaded()) {
                bpm.setText(R.string.bpm_none);
            } else if (d.bpm() == 0) {
                bpm.setText(R.string.bpm_analysing);
            } else if (d.bpm() < 0) {
                bpm.setText(R.string.bpm_unknown);
            } else if (Math.abs(d.speed() - 1) < 0.0005f) {
                bpm.setText(getString(R.string.bpm_value, d.bpm()));
            } else {
                bpm.setText(getString(R.string.bpm_value_changed, d.currentBpm(), d.bpm()));
            }
            if (!draggingTempo) tempo.setProgress(progressOf(d.speed()));
            float percent = (d.speed() - 1) * 100;
            tempoValue.setText(String.format(java.util.Locale.US, "%+.1f %%", percent));
            if (!dragging) {
                position.setMax(d.duration());
                position.setProgress(d.position());
                time.setText(format(d.position()) + " / " + format(d.duration()));
            }
        }
    }

    /** Tempo slider: 0..320 in 0.1 % steps around the middle (160 = original speed). */
    static float speedOf(int progress) {
        return 1 + (progress - 160) / 1000f;
    }

    static int progressOf(float speed) {
        return Math.round((speed - 1) * 1000) + 160;
    }

    /** SeekBar listener with empty defaults. */
    private static class SimpleSeek implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
        }

        @Override
        public void onStartTrackingTouch(SeekBar bar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar bar) {
        }
    }

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((MixService.LocalBinder) binder).service();
            service.setListener(MixActivity.this);
            service.setCrossfade(crossfade);
            for (int i = 0; i < pending.length; i++) {
                if (pending[i] != null) {
                    service.load(i, pending[i], displayName(pending[i]));
                    pending[i] = null;
                }
            }
            for (int i = 0; i < views.length; i++) {
                if (views[i].sc.isLoaded()) service.unload(i);
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
        }
    };

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            views[0].refresh();
            views[1].refresh();
            handler.postDelayed(this, TICK_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_mix);
        views[0] = new DeckViews(0, findViewById(R.id.deck_a), R.string.deck_a, R.color.deck_a);
        views[1] = new DeckViews(1, findViewById(R.id.deck_b), R.string.deck_b, R.color.deck_b);

        crossfader = (SeekBar) findViewById(R.id.crossfader);
        crossfader.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (fromUser) setCrossfade(value / 100f);
            }
        });
        findViewById(R.id.center).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                crossfader.setProgress(50);
                setCrossfade(0.5f);
            }
        });
        if (savedInstanceState == null) {
            handleViewIntent(getIntent());
        } else {
            crossfade = savedInstanceState.getFloat("crossfade", 0.5f);
            for (int i = 0; i < views.length; i++) {
                String url = savedInstanceState.getString("sc_url" + i);
                if (url == null) continue;
                views[i].scVolume = savedInstanceState.getFloat("sc_volume" + i, 1f);
                views[i].sc.setLoop(savedInstanceState.getBoolean("sc_loop" + i));
                views[i].sc.load(url, savedInstanceState.getInt("sc_position" + i),
                        savedInstanceState.getBoolean("sc_playing" + i));
                views[i].applyScVolume();
            }
        }
        crossfader.setProgress(Math.round(crossfade * 100));
        handler.post(tick);
    }

    private void setCrossfade(float x) {
        crossfade = x;
        if (service != null) service.setCrossfade(x);
        views[0].applyScVolume();
        views[1].applyScVolume();
    }

    /** Keeps SoundCloud decks across rotation: the page reloads and continues where it was. */
    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putFloat("crossfade", crossfade);
        for (int i = 0; i < views.length; i++) {
            ScPlayer sc = views[i].sc;
            if (!sc.isLoaded()) continue;
            out.putString("sc_url" + i, sc.url());
            out.putInt("sc_position" + i, sc.position());
            out.putBoolean("sc_playing" + i, sc.isPlaying());
            out.putBoolean("sc_loop" + i, sc.loop());
            out.putFloat("sc_volume" + i, views[i].scVolume);
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(tick);
        views[0].sc.destroy();
        views[1].sc.destroy();
        super.onDestroy();
    }

    private void openSoundCloud(int deck) {
        Intent i = new Intent(this, SoundCloudActivity.class).putExtra(SoundCloudActivity.EXTRA_DECK, deck);
        startActivityForResult(i, REQ_SOUNDCLOUD + deck);
    }

    /** Puts a SoundCloud track on a deck, replacing what the deck played. */
    private void loadSoundCloud(int deck, String url) {
        pending[deck] = null;
        if (service != null) service.unload(deck);
        DeckViews v = views[deck];
        v.scVolume = v.volume.getProgress() / 100f;
        v.sc.load(url, 0, false);
        v.applyScVolume();
    }

    @Override
    protected void onStart() {
        super.onStart();
        bindService(new Intent(this, MixService.class), connection, Context.BIND_AUTO_CREATE);
    }

    @Override
    protected void onStop() {
        if (service != null) service.setListener(null);
        unbindService(connection);
        service = null;
        super.onStop();
    }

    private void pick(int deck) {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType("audio/*");
        try {
            startActivityForResult(pick, REQ_PICK + deck);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.no_picker, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_SOUNDCLOUD || requestCode == REQ_SOUNDCLOUD + 1) {
            if (resultCode != RESULT_OK || data == null) return;
            String url = data.getStringExtra(SoundCloudActivity.EXTRA_URL);
            int target = data.getIntExtra(SoundCloudActivity.EXTRA_DECK, requestCode - REQ_SOUNDCLOUD);
            if (url != null && (target == 0 || target == 1)) loadSoundCloud(target, url);
            return;
        }
        int deck = requestCode - REQ_PICK;
        if ((deck != 0 && deck != 1) || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            // Keep access if the service outlives this activity.
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // Not every provider offers persistable access; the transient grant is enough for now.
        }
        load(deck, uri);
    }

    /** Loads now if the service is bound, otherwise as soon as it is. */
    private void load(int deck, Uri uri) {
        views[deck].sc.unload();
        if (service != null) {
            service.load(deck, uri, displayName(uri));
        } else {
            pending[deck] = uri;
        }
    }

    /** "Open with BoxMix" from a file manager: put the track on the first empty deck. */
    private void handleViewIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction()) || intent.getData() == null) return;
        int deck = 0;
        if (service != null && service.deck(0).isLoaded() && !service.deck(1).isLoaded()) deck = 1;
        else if (service == null && pending[0] != null) deck = 1;
        load(deck, intent.getData());
        setIntent(new Intent(this, MixActivity.class)); // do not load it again after rotation
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleViewIntent(intent);
    }

    @Override
    public void onDeckError(final int deck) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(MixActivity.this, R.string.cant_play, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private String displayName(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst() && c.getString(0) != null) {
                String name = c.getString(0);
                int dot = name.lastIndexOf('.');
                return dot > 0 ? name.substring(0, dot) : name;
            }
        } catch (SecurityException | IllegalArgumentException ignored) {
            // Fall back to the URI below.
        } finally {
            if (c != null) c.close();
        }
        return uri.getLastPathSegment();
    }

    static String format(int ms) {
        int s = Math.max(0, ms) / 1000;
        return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
    }
}
