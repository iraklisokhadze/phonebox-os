package os.phonebox.mix;

import android.annotation.SuppressLint;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;

/**
 * A deck playing a SoundCloud track through SoundCloud's embedded player (the Widget API), which also draws the
 * track's waveform timeline. The activity drives it like a local deck: play, seek, volume, loop.
 *
 * <p>The widget decides what it may play: public tracks, and whatever the SoundCloud login in this app allows.
 * Tempo and BPM are not available, as the widget gives no access to the audio.
 */
final class ScPlayer {
    /** Origin of the page that hosts the widget; any https origin works for the Widget API. */
    private static final String BASE_URL = "https://boxmix.phonebox.invalid/";

    private final WebView web;
    private final Handler main = new Handler(Looper.getMainLooper());

    private String url;
    private boolean ready;
    private boolean playing;
    private int position;
    private int duration;
    private String title;
    private boolean loop;
    private float volume = 1f;
    private int resumeAt;
    private boolean resumePlaying;
    private boolean failed;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    ScPlayer(WebView web) {
        this.web = web;
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setBackgroundColor(0);
        web.addJavascriptInterface(new Bridge(), "Box");
    }

    boolean isLoaded() {
        return url != null;
    }

    boolean isReady() {
        return ready;
    }

    boolean isPlaying() {
        return playing;
    }

    boolean hasFailed() {
        return failed;
    }

    int position() {
        return position;
    }

    int duration() {
        return duration;
    }

    String url() {
        return url;
    }

    String title() {
        return title != null ? title : url;
    }

    boolean loop() {
        return loop;
    }

    void setLoop(boolean loop) {
        this.loop = loop;
    }

    /** Loads a track (https://soundcloud.com/artist/track), optionally from a position and playing. */
    void load(String trackUrl, int startMs, boolean play) {
        url = trackUrl;
        ready = false;
        playing = false;
        failed = false;
        position = Math.max(0, startMs);
        duration = 0;
        title = null;
        resumeAt = position;
        resumePlaying = play;
        web.setVisibility(View.VISIBLE);
        web.loadDataWithBaseURL(BASE_URL, page(trackUrl), "text/html", "utf-8", null);
    }

    /** Stops and hides the player. */
    void unload() {
        url = null;
        ready = false;
        playing = false;
        failed = false;
        web.loadUrl("about:blank");
        web.setVisibility(View.GONE);
    }

    void toggle() {
        js(playing ? "w.pause()" : "w.play()");
    }

    void seekTo(int ms) {
        position = Math.max(0, duration > 0 ? Math.min(ms, duration) : ms);
        js("w.seekTo(" + position + ")");
    }

    void skip(int deltaMs) {
        seekTo(position + deltaMs);
    }

    /** Effective volume 0..1, crossfader and deck volume already applied. */
    void setVolume(float v) {
        volume = Math.max(0f, Math.min(1f, v));
        js("w.setVolume(" + Math.round(volume * 100) + ")");
    }

    void destroy() {
        web.destroy();
    }

    private void js(String script) {
        if (ready) web.evaluateJavascript(script, null);
    }

    /** The page with the widget iframe and the Widget API, reporting its state to {@link Bridge}. */
    private static String page(String trackUrl) {
        String encoded;
        try {
            encoded = URLEncoder.encode(trackUrl, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
        String src = "https://w.soundcloud.com/player/?url=" + encoded
                + "&visual=false&auto_play=false&hide_related=true&show_comments=false&show_user=true"
                + "&show_reposts=false&show_teaser=false&buying=false&sharing=false&download=false&color=%23ff5500";
        return "<!doctype html><html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<style>html,body{margin:0;padding:0;background:transparent;overflow:hidden}"
                + "iframe{border:0;width:100%;height:166px;display:block}</style>"
                + "<script src='https://w.soundcloud.com/player/api.js'></script></head><body>"
                + "<iframe id='w' allow='autoplay' scrolling='no' src='" + src + "'></iframe>"
                + "<script>"
                + "var E=SC.Widget.Events,w=SC.Widget('w');"
                + "w.bind(E.READY,function(){w.getDuration(function(d){"
                + "w.getCurrentSound(function(s){var t=s?((s.user&&s.user.username?s.user.username+' \\u2013 ':'')"
                + "+s.title):'';Box.onReady(d||0,t);});});});"
                + "w.bind(E.PLAY,function(){Box.onPlaying(true);});"
                + "w.bind(E.PAUSE,function(){Box.onPlaying(false);});"
                + "w.bind(E.FINISH,function(){Box.onFinish();});"
                + "w.bind(E.PLAY_PROGRESS,function(e){Box.onProgress(Math.round(e.currentPosition||0));});"
                + "w.bind(E.SEEK,function(e){Box.onProgress(Math.round(e.currentPosition||0));});"
                + "w.bind(E.ERROR,function(){Box.onError();});"
                + "</script></body></html>";
    }

    /** Called by the page's script on a WebView thread; everything is handed to the main thread. */
    private final class Bridge {
        @JavascriptInterface
        public void onReady(final int durationMs, final String trackTitle) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    ready = true;
                    duration = durationMs;
                    if (trackTitle != null && !trackTitle.isEmpty()) title = trackTitle;
                    setVolume(volume);
                    if (resumeAt > 0) seekTo(resumeAt);
                    if (resumePlaying) js("w.play()");
                    resumeAt = 0;
                    resumePlaying = false;
                }
            });
        }

        @JavascriptInterface
        public void onPlaying(final boolean isPlaying) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    playing = isPlaying;
                }
            });
        }

        @JavascriptInterface
        public void onProgress(final int ms) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    position = ms;
                }
            });
        }

        @JavascriptInterface
        public void onFinish() {
            main.post(new Runnable() {
                @Override
                public void run() {
                    playing = false;
                    if (loop) {
                        seekTo(0);
                        js("w.play()");
                    }
                }
            });
        }

        @JavascriptInterface
        public void onError() {
            main.post(new Runnable() {
                @Override
                public void run() {
                    failed = true;
                    playing = false;
                }
            });
        }
    }
}
