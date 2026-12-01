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
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

/** The two decks and the crossfader. All playback happens in {@link MixService}. */
public class MixActivity extends Activity implements MixService.Listener {
    private static final int REQ_PICK = 10; // + deck number
    private static final int SKIP_MS = 10_000;
    private static final int TICK_MS = 250;

    private final DeckViews[] views = new DeckViews[2];
    private final Handler handler = new Handler();
    private MixService service;
    private SeekBar crossfader;

    /** The widgets of one deck. */
    private final class DeckViews {
        final int index;
        final TextView title;
        final TextView time;
        final SeekBar position;
        final Button play;
        final CheckBox loop;
        final SeekBar volume;
        boolean dragging;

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

            root.findViewById(R.id.open).setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    pick(index);
                }
            });
            root.findViewById(R.id.back10).setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (service != null) service.skip(index, -SKIP_MS);
                }
            });
            root.findViewById(R.id.fwd10).setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (service != null) service.skip(index, SKIP_MS);
                }
            });
            play.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (service != null) service.toggle(index);
                    refresh();
                }
            });
            loop.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton button, boolean checked) {
                    if (service != null) service.setLoop(index, checked);
                }
            });
            volume.setOnSeekBarChangeListener(new SimpleSeek() {
                @Override
                public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                    if (fromUser && service != null) service.setDeckVolume(index, value / 100f);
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
                    if (service != null) service.seekTo(index, bar.getProgress());
                }

                @Override
                public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                    if (fromUser) time.setText(format(value) + " / " + format(bar.getMax()));
                }
            });
        }

        void refresh() {
            MixService.Deck d = service.deck(index);
            title.setText(d.isLoaded() ? d.title() : getString(R.string.no_track));
            play.setText(d.isPlaying() ? R.string.pause : R.string.play);
            loop.setChecked(d.loop());
            volume.setProgress(Math.round(d.volume() * 100));
            if (!dragging) {
                position.setMax(d.duration());
                position.setProgress(d.position());
                time.setText(format(d.position()) + " / " + format(d.duration()));
            }
        }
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
            crossfader.setProgress(Math.round(service.crossfade() * 100));
            handler.post(tick);
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
        }
    };

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (service == null) return;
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
                if (fromUser && service != null) service.setCrossfade(value / 100f);
            }
        });
        findViewById(R.id.center).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                crossfader.setProgress(50);
                if (service != null) service.setCrossfade(0.5f);
            }
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        bindService(new Intent(this, MixService.class), connection, Context.BIND_AUTO_CREATE);
    }

    @Override
    protected void onStop() {
        handler.removeCallbacks(tick);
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
        int deck = requestCode - REQ_PICK;
        if ((deck != 0 && deck != 1) || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            // Keep access if the service outlives this activity.
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // Not every provider offers persistable access; the transient grant is enough for now.
        }
        if (service != null) service.load(deck, uri, displayName(uri));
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
