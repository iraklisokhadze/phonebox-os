package os.phonebox.mix;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * SoundCloud's mobile website: log in, browse Likes, search. While a track page is open, a bar offers to load it on
 * Deck A or Deck B; the choice goes back to {@link MixActivity}. The login is kept in the app's cookies.
 */
public class SoundCloudActivity extends Activity {
    static final String EXTRA_DECK = "deck";
    static final String EXTRA_URL = "url";

    private static final String HOME = "https://m.soundcloud.com/";
    private static final String LIKES = "https://m.soundcloud.com/you/likes";
    private static final String SEARCH = "https://m.soundcloud.com/search?q=";

    /** First path parts that are SoundCloud pages, not artists. */
    private static final Set<String> NOT_ARTISTS = new HashSet<>(Arrays.asList(
            "you", "discover", "search", "stream", "upload", "settings", "charts", "messages", "notifications",
            "pages", "terms-of-use", "people", "tags", "popular", "signin", "login", "logout", "jobs", "imprint",
            "mobile", "feed", "home", "library", "connect", "for-artists", "creators", "go", "pro", "help"));
    /** Second path parts that are artist pages, not tracks. */
    private static final Set<String> NOT_TRACKS = new HashSet<>(Arrays.asList(
            "sets", "likes", "tracks", "albums", "reposts", "followers", "following", "popular-tracks", "comments",
            "spotlight", "playlists", "toptracks", "info"));

    private WebView web;
    private View loadBar;
    private TextView loadLabel;
    private String trackUrl;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_soundcloud);
        web = (WebView) findViewById(R.id.web);
        loadBar = findViewById(R.id.load_bar);
        loadLabel = (TextView) findViewById(R.id.load_label);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String scheme = request.getUrl().getScheme();
                // Keep web pages (including the login) in here; ignore "open in the SoundCloud app" links.
                return !"https".equals(scheme) && !"http".equals(scheme);
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                showLoadBar(trackUrlOf(url));
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                showLoadBar(trackUrlOf(url));
                CookieManager.getInstance().flush(); // keep the login
            }
        });

        bind(R.id.sc_home, HOME);
        bind(R.id.sc_likes, LIKES);
        final EditText search = (EditText) findViewById(R.id.sc_search);
        search.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                    String q = search.getText().toString().trim();
                    if (!q.isEmpty()) {
                        web.loadUrl(SEARCH + encode(q));
                        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                        imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
                    }
                    return true;
                }
                return false;
            }
        });
        final int preferred = getIntent().getIntExtra(EXTRA_DECK, 0);
        Button deckA = (Button) findViewById(R.id.load_a);
        Button deckB = (Button) findViewById(R.id.load_b);
        deckA.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finishWith(0);
            }
        });
        deckB.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finishWith(1);
            }
        });
        (preferred == 1 ? deckB : deckA).requestFocus();

        if (savedInstanceState != null) {
            web.restoreState(savedInstanceState);
        } else {
            web.loadUrl(LIKES); // asks to log in first if needed, then shows the likes
        }
    }

    private void bind(int id, final String url) {
        findViewById(id).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                web.loadUrl(url);
            }
        });
    }

    private void showLoadBar(String url) {
        trackUrl = url;
        loadBar.setVisibility(url == null ? View.GONE : View.VISIBLE);
        if (url != null) loadLabel.setText(getString(R.string.sc_load, Uri.parse(url).getLastPathSegment()));
    }

    private void finishWith(int deck) {
        if (trackUrl == null) return;
        setResult(RESULT_OK, new Intent().putExtra(EXTRA_URL, trackUrl).putExtra(EXTRA_DECK, deck));
        finish();
    }

    /** The canonical https://soundcloud.com/artist/track URL if the page is a track, else null. */
    static String trackUrlOf(String url) {
        if (url == null) return null;
        Uri u = Uri.parse(url);
        String host = u.getHost();
        if (host == null || !(host.equals("soundcloud.com") || host.equals("m.soundcloud.com")
                || host.equals("www.soundcloud.com"))) {
            return null;
        }
        List<String> parts = u.getPathSegments();
        if (parts.size() != 2) return null;
        if (NOT_ARTISTS.contains(parts.get(0)) || NOT_TRACKS.contains(parts.get(1))) return null;
        return "https://soundcloud.com/" + parts.get(0) + "/" + parts.get(1);
    }

    private static String encode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) {
            web.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }
}
