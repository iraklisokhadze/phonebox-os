package os.phonebox.mix;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Binder;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import java.io.IOException;

/**
 * Plays the two decks. Runs in the foreground while either deck plays, so music keeps going when the screen is
 * off or another app is open. The activity binds to it and polls positions for its seek bars.
 */
public class MixService extends Service {
    private static final String TAG = "BoxMix";
    private static final int NOTIFICATION_ID = 1;

    /** One deck: a player, its track and its own volume. */
    public final class Deck {
        MediaPlayer player;
        Uri uri;
        String title;
        boolean prepared;
        boolean loop;
        float volume = 1f;
        /** Playback speed; 1 = original tempo. The pitch stays the same. */
        float speed = 1f;
        /** Detected tempo of the track: 0 while analysing, -1 if unknown. */
        volatile float bpm;
        /** Counts loads, so a slow tempo analysis does not label a newer track. */
        volatile int generation;

        public String title() {
            return title;
        }

        public boolean isLoaded() {
            return uri != null;
        }

        /** Loaded and decoded far enough to play. */
        public boolean isReady() {
            return prepared;
        }

        public boolean isPlaying() {
            return prepared && player.isPlaying();
        }

        public int position() {
            return prepared ? player.getCurrentPosition() : 0;
        }

        public int duration() {
            return prepared ? player.getDuration() : 0;
        }

        public boolean loop() {
            return loop;
        }

        public float volume() {
            return volume;
        }

        public float speed() {
            return speed;
        }

        /** The track's own tempo: 0 while analysing, -1 if unknown. */
        public float bpm() {
            return bpm;
        }

        /** The tempo as it plays now (with the speed applied), or 0 if unknown. */
        public float currentBpm() {
            return bpm > 0 ? bpm * speed : 0;
        }
    }

    /** Speed range of the tempo slider and of Sync: +/-16 %, like a DJ turntable's wide setting. */
    public static final float MAX_SPEED_CHANGE = 0.16f;

    public interface Listener {
        void onDeckError(int deck);
    }

    public final class LocalBinder extends Binder {
        MixService service() {
            return MixService.this;
        }
    }

    private final Deck[] decks = {new Deck(), new Deck()};
    private final IBinder binder = new LocalBinder();
    /** 0 = only deck A, 1 = only deck B. */
    private float crossfade = 0.5f;
    private boolean foreground;
    private Listener listener;

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            // Headphones unplugged: pause instead of suddenly playing out loud.
            pauseAll();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_NOT_STICKY; // after being killed there is nothing to resume
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        // Keep loaded (even paused) decks while the user is in another app; quit only when nothing is loaded.
        if (!decks[0].isLoaded() && !decks[1].isLoaded()) stopSelf();
        return false;
    }

    @Override
    public void onDestroy() {
        unregisterReceiver(noisy);
        for (Deck d : decks) release(d);
        super.onDestroy();
    }

    public Deck deck(int i) {
        return decks[i];
    }

    public float crossfade() {
        return crossfade;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    /** Loads a track into a deck (stopping what it played) and prepares it in the background. */
    public void load(final int i, Uri uri, String title) {
        final Deck d = decks[i];
        release(d);
        startService(new Intent(this, MixService.class)); // outlive the activity while a track is loaded
        d.uri = uri;
        d.title = title;
        d.bpm = 0;
        final int generation = ++d.generation;
        final Uri analysed = uri;
        new Thread(new Runnable() {
            @Override
            public void run() {
                float bpm = BpmDetector.detect(MixService.this, analysed);
                if (d.generation == generation) d.bpm = bpm > 0 ? bpm : -1;
            }
        }, "bpm-" + i).start();
        d.player = new MediaPlayer();
        d.player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build());
        d.player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
        d.player.setLooping(d.loop);
        d.player.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            @Override
            public void onPrepared(MediaPlayer mp) {
                d.prepared = true;
                applyVolumes();
            }
        });
        d.player.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            @Override
            public void onCompletion(MediaPlayer mp) {
                updateForeground();
            }
        });
        d.player.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override
            public boolean onError(MediaPlayer mp, int what, int extra) {
                Log.w(TAG, "deck " + i + " error " + what + "/" + extra);
                release(d);
                d.uri = null;
                if (listener != null) listener.onDeckError(i);
                updateForeground();
                return true;
            }
        });
        try {
            d.player.setDataSource(this, uri);
            d.player.prepareAsync();
        } catch (IOException | IllegalArgumentException | SecurityException | IllegalStateException e) {
            Log.w(TAG, "cannot open " + uri, e);
            release(d);
            d.uri = null;
            if (listener != null) listener.onDeckError(i);
        }
    }

    public void toggle(int i) {
        Deck d = decks[i];
        if (!d.prepared) return;
        if (d.player.isPlaying()) {
            d.player.pause();
        } else {
            d.player.start();
            applySpeed(d);
        }
        updateForeground();
    }

    public void seekTo(int i, int ms) {
        Deck d = decks[i];
        if (!d.prepared) return;
        d.player.seekTo(Math.max(0, Math.min(ms, d.player.getDuration())));
    }

    public void skip(int i, int deltaMs) {
        Deck d = decks[i];
        if (d.prepared) seekTo(i, d.player.getCurrentPosition() + deltaMs);
    }

    public void setLoop(int i, boolean loop) {
        Deck d = decks[i];
        d.loop = loop;
        if (d.player != null) d.player.setLooping(loop);
    }

    /** Sets a deck's playback speed (clamped to the tempo range). */
    public void setSpeed(int i, float speed) {
        Deck d = decks[i];
        d.speed = Math.max(1 - MAX_SPEED_CHANGE, Math.min(1 + MAX_SPEED_CHANGE, speed));
        applySpeed(d);
    }

    /**
     * Matches deck i's tempo to the other deck's current tempo (also across half/double time, e.g. 85 to 170 BPM).
     * Returns false if either tempo is unknown or the change would be larger than the tempo range.
     */
    public boolean sync(int i) {
        Deck d = decks[i];
        Deck other = decks[1 - i];
        if (d.bpm <= 0 || other.currentBpm() <= 0) return false;
        float ratio = other.currentBpm() / d.bpm;
        while (ratio > 1.5f) ratio /= 2;
        while (ratio < 0.75f) ratio *= 2;
        if (Math.abs(ratio - 1) > MAX_SPEED_CHANGE + 0.0005f) return false;
        setSpeed(i, ratio);
        return true;
    }

    /**
     * Changing the speed of a paused MediaPlayer would start it, so the speed is stored and applied when the deck
     * plays.
     */
    private void applySpeed(Deck d) {
        if (!d.prepared || !d.player.isPlaying()) return;
        try {
            d.player.setPlaybackParams(d.player.getPlaybackParams().setSpeed(d.speed).setPitch(1f));
        } catch (IllegalStateException | IllegalArgumentException e) {
            Log.w(TAG, "cannot change speed", e);
        }
    }

    public void setDeckVolume(int i, float volume) {
        decks[i].volume = volume;
        applyVolumes();
    }

    public void setCrossfade(float x) {
        crossfade = Math.max(0f, Math.min(1f, x));
        applyVolumes();
    }

    /** A deck's effective volume for a crossfader position (0 = only A, 1 = only B) and its own volume. */
    public static float gain(int deck, float crossfade, float deckVolume) {
        double x = crossfade * Math.PI / 2;
        return (float) (deck == 0 ? Math.cos(x) : Math.sin(x)) * deckVolume;
    }

    /** Stops and empties a deck, e.g. when it switches to a SoundCloud track. */
    public void unload(int i) {
        Deck d = decks[i];
        release(d);
        d.uri = null;
        d.title = null;
        d.bpm = 0;
        d.generation++;
        updateForeground();
    }

    /** Equal-power crossfade: the middle position plays both decks at about 71 %, so loudness stays even. */
    private void applyVolumes() {
        float a = gain(0, crossfade, decks[0].volume);
        float b = gain(1, crossfade, decks[1].volume);
        if (decks[0].prepared) decks[0].player.setVolume(a, a);
        if (decks[1].prepared) decks[1].player.setVolume(b, b);
    }

    private void pauseAll() {
        for (Deck d : decks) {
            if (d.isPlaying()) d.player.pause();
        }
        updateForeground();
    }

    private boolean anyPlaying() {
        return decks[0].isPlaying() || decks[1].isPlaying();
    }

    private void release(Deck d) {
        if (d.player != null) {
            d.player.release();
            d.player = null;
        }
        d.prepared = false;
    }

    private void updateForeground() {
        boolean playing = anyPlaying();
        if (playing && !foreground) {
            PendingIntent open = PendingIntent.getActivity(this, 0,
                    new Intent(this, MixActivity.class), PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n = new Notification.Builder(this)
                    .setSmallIcon(android.R.drawable.ic_media_play)
                    .setContentTitle(getString(R.string.app_name))
                    .setContentText(getString(R.string.playing))
                    .setContentIntent(open)
                    .setOngoing(true)
                    .build();
            startForeground(NOTIFICATION_ID, n);
            foreground = true;
        } else if (!playing && foreground) {
            stopForeground(true);
            foreground = false;
        }
    }
}
