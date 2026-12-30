package com.claude.sipuron;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * Three WebViews:
 *  ui    - the app's own screen (assets/ui.html)
 *  site  - the Schooler site, shown only to sign in, and used hidden to read the list of stories
 *  probe - hidden; opens one story's page to find its audio address (or, as a fallback, to play it)
 */
public class MainActivity extends Activity {
    static final String HOME = "https://my.schooler.biz/s/98808/SIPURON/Kjb7y40";
    static final String BASE = "https://my.schooler.biz/s/98808/";
    // key -> first page of the course
    static final String[][] COURSES = {
        {"SIPURON", HOME},
        {"1753715354390-2", BASE + "1753715354390-2/ZhqNguc"},
        {"1753715354390-3", BASE + "1753715354390-3/6zI8Z6c"},
    };
    static final String VIDEO = BASE + "1753715354390/bOSBswY";
    boolean videoMode = false;
    TextView loginText;
    static final String LOGIN_TEXT = "התחבר פעם אחת לסיפורון, והנגן ייפתח מעצמו";
    String scrapeCourse = "SIPURON";

    String course() { return sp.getString("course", "SIPURON"); }
    static String courseHome(String c) { for (String[] x : COURSES) if (x[0].equals(c)) return x[1]; return HOME; }
    static String listKey(String c) { return "SIPURON".equals(c) ? "list" : "list_" + c; }
    static String atKey(String c) { return "SIPURON".equals(c) ? "listAt" : "listAt_" + c; }
    /** The course part of a lesson address, or null. */
    static String courseOf(String url) {
        if (url == null) return null;
        int i = url.indexOf("/s/98808/");
        if (i < 0) return null;
        String r = url.substring(i + 9);
        int j = r.indexOf('/');
        if (j <= 0) return null;
        String c = r.substring(0, j);
        for (String[] x : COURSES) if (x[0].equals(c)) return c;
        return null;
    }
    static boolean isLessonUrl(String url) { return courseOf(url) != null; }
    static volatile MainActivity live;

    private final Handler h = new Handler(Looper.getMainLooper());
    private WebView ui, site, probe;
    private LinearLayout loginBox;
    private SharedPreferences sp;
    private String probeLesson, probeTitle;
    private boolean probeWeb, loginMode, scraping, refreshing;
    private long refreshAt;
    private int probeToken;
    private String scrapeJs, probeJs, webJs, markJs, guardJs;
    private boolean probeMark, probePageDone;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        live = this;
        sp = PlayerService.prefs(this);
        scrapeJs = asset("scrape.js");
        probeJs = asset("probe.js");
        webJs = asset("webplay.js");
        markJs = asset("mark.js");
        guardJs = asset("guard.js");
        if (Build.VERSION.SDK_INT >= 33) {
            try { requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1); } catch (Throwable t) { }
        }
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.WHITE);

        probe = mkWeb();
        probe.getSettings().setMediaPlaybackRequiresUserGesture(true); // no autoplay; the app allows sound when needed
        probe.addJavascriptInterface(new ProbeBridge(), "Probe");
        probe.setWebViewClient(new WebViewClient() {
            public boolean shouldOverrideUrlLoading(WebView v, String url) {
                // The site moves on to the next story by itself after the end: don't follow it.
                if (probeLesson != null && url != null && isLessonUrl(url) && !sameLesson(url, probeLesson)) {
                    stopProbe();
                    return true;
                }
                return false;
            }
            public void onPageStarted(WebView v, String url, android.graphics.Bitmap f) {
                // Put the guard in as early as possible, before the site's player can start by itself.
                final int tok = probeToken;
                final long until = System.currentTimeMillis() + 8000;
                h.post(new Runnable() {
                    public void run() {
                        if (tok != probeToken || probeLesson == null || System.currentTimeMillis() > until || probePageDone) return;
                        probe.evaluateJavascript("window.__token=" + tok + ";" + guardJs, null);
                        h.postDelayed(this, 40);
                    }
                });
                probePageDone = false;
            }
            public void onPageFinished(WebView v, String url) {
                probePageDone = true;
                if (isLogin(url)) { needLogin(); PlayerService.setError("צריך להתחבר לסיפורון"); return; }
                if (isLessonUrl(url) && probeLesson != null)
                    v.evaluateJavascript("window.__token=" + probeToken + ";" + guardJs + ";" + (probeMark ? markJs : probeWeb ? webJs : probeJs), null);
            }
        });
        root.addView(probe, new FrameLayout.LayoutParams(2, 2));

        loginBox = new LinearLayout(this);
        loginBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(Color.rgb(98, 46, 180));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView tv = new TextView(this);
        loginText = tv;
        tv.setText(LOGIN_TEXT);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(16);
        tv.setPadding(30, 30, 30, 30);
        bar.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button back = new Button(this);
        back.setText("לנגן");
        back.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { hideLogin(); } });
        bar.addView(back);
        loginBox.addView(bar);
        site = mkWeb();
        site.getSettings().setMediaPlaybackRequiresUserGesture(true); // the stories page must not start playing by itself
        site.addJavascriptInterface(new SiteBridge(), "Site");
        site.setWebViewClient(new WebViewClient() {
            public void onPageFinished(WebView v, String url) {
                if (isLogin(url)) { needLogin(); return; }
                if (videoMode) return;
                if (isLessonUrl(url)) {
                    if (loginMode) hideLogin();
                    if (!scraping) { scraping = true; scrapeCourse = courseOf(url); v.evaluateJavascript("window.__course=" + JSONObject.quote(scrapeCourse) + ";" + scrapeJs, null); }
                } else if (url.startsWith("https://my.schooler.biz/") && loginMode) {
                    // Signed in: the site goes to its home page. Go on to the stories.
                    v.loadUrl(home());
                }
            }
        });
        loginBox.addView(site, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        root.addView(loginBox, new FrameLayout.LayoutParams(-1, -1));

        ui = new WebView(this);
        WebSettings s = ui.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        ui.setWebChromeClient(new WebChromeClient());
        ui.addJavascriptInterface(new UiBridge(), "App");
        ui.loadUrl("file:///android_asset/ui.html");
        root.addView(ui, new FrameLayout.LayoutParams(-1, -1));

        setContentView(root);
        refreshList();
        Updater.check(this, false);
    }

    private WebView mkWeb() {
        WebView w = new WebView(this);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true);
        w.setWebChromeClient(new WebChromeClient());
        return w;
    }

    private String home() { return courseHome(course()); }

    static boolean isLogin(String url) {
        return url != null && (url.contains("/login") || url.contains("/signup") || url.contains("/reset"));
    }

    private void needLogin() {
        if (loginMode) return;
        loginMode = true;
        scraping = false;
        ui.setVisibility(View.GONE);
        if (site.getUrl() == null || !isLogin(site.getUrl())) site.loadUrl("https://my.schooler.biz/s/98808/login?tid=0");
    }

    private void hideLogin() {
        loginMode = false;
        if (videoMode) { videoMode = false; site.loadUrl("about:blank"); if (loginText != null) loginText.setText(LOGIN_TEXT); }
        ui.setVisibility(View.VISIBLE);
        CookieManager.getInstance().flush();
    }

    void refreshList() { refreshList(course(), false); }
    void refreshList(String c) { refreshList(c, false); }

    // One refresh at a time. Two loads in a row (on open, onCreate and onResume both asked) left the
    // second page unread: the first load had already set "scraping", so the list stayed old.
    void refreshList(String c, boolean force) {
        if (videoMode) return;
        long now = System.currentTimeMillis();
        if (refreshing && !force && now - refreshAt < 30000) return;
        refreshing = true;
        refreshAt = now;
        scraping = false;
        site.loadUrl(courseHome(c));
        if (c.equals(course())) uiJs("status('מעדכן את הרשימה...')");
    }

    private void uiJs(final String js) {
        h.post(new Runnable() { public void run() { if (ui != null) ui.evaluateJavascript(js, null); } });
    }

    // ---------- play a story ----------

    void startLesson(String url, String title) {
        endedFired = "";
        if (url.equals(PlayerService.sLesson) && PlayerService.inst != null && !PlayerService.sLoading
                && PlayerService.sErr.isEmpty()) {
            PlayerService.inst.toggle();
            return;
        }
        PlayerService.setLoading(url, title);
        if (PlayerService.sWeb) { probe.loadUrl("about:blank"); PlayerService.sWeb = false; }
        probeLesson = url;
        probeTitle = title;
        probeWeb = false;
        probeMark = false;
        final int tok = ++probeToken;
        loadProbe(url);
        h.postDelayed(new Runnable() {
            public void run() {
                if (tok == probeToken && PlayerService.sLoading && probeLesson != null && !probeWeb) {
                    probeLesson = null;
                    probe.loadUrl("about:blank");
                    PlayerService.setError("הסיפור לא נטען. בדוק את החיבור לאינטרנט ונסה שוב.");
                }
            }
        }, 30000);
    }

    /** Called by the service when Android's player could not play the address: play inside the site page. */
    void playInWeb(final String lesson, final String title) {
        h.post(new Runnable() {
            public void run() {
                probeLesson = lesson;
                probeTitle = title;
                probeWeb = true;
                probeMark = false;
                ++probeToken;
                loadProbe(lesson);
            }
        });
    }

    /** After the app plays a story to the end, have the site mark it as heard too. */
    /**
     * After a story ends in the app, let the site's own player reach its end (muted, hidden),
     * which is when the site marks it as heard. Waiting stories are kept, so a closed app
     * finishes the job the next time it opens. The list read afterwards confirms it.
     */
    /** Called when a story finishes; with "ברצף" on, the next (older) story starts. */
    void storyEnded(final String lesson) {
        h.post(new Runnable() { public void run() {
            if (!sp.getBoolean("auto", false)) return;
            String[] nx = nextAfter(lesson);
            if (nx != null) startLesson(nx[0], nx[1]);
        }});
    }

    String[] nextAfter(String lesson) {
        try {
            String lc = courseOf(lesson); if (lc == null) lc = course();
            org.json.JSONArray a = new org.json.JSONArray(sp.getString(listKey(lc), "[]"));
            int cur = -1;
            for (int i = 0; i < a.length(); i++) { org.json.JSONObject o = a.getJSONObject(i); if (sameLesson(o.optString("u"), lesson) && !o.isNull("n")) cur = o.optInt("n"); }
            if (cur < 0) return null;
            org.json.JSONObject best = null;
            for (int i = 0; i < a.length(); i++) {
                org.json.JSONObject o = a.getJSONObject(i);
                if (o.isNull("n")) continue;
                int n = o.optInt("n");
                if (n < cur && (best == null || n > best.optInt("n"))) best = o;
            }
            return best == null ? null : new String[]{ best.optString("u"), best.optString("t") };
        } catch (Exception e) { return null; }
    }

    String endedFired = "";

    void markOnSite(final String lesson) {
        h.post(new Runnable() {
            public void run() {
                java.util.Set<String> q = new java.util.HashSet<>(sp.getStringSet("markq", new java.util.HashSet<String>()));
                q.add(lesson);
                sp.edit().putStringSet("markq", q).putInt("marktries_" + lesson, 0).apply();
                log("queued " + lessonCode(lesson));
                nextMark();
            }
        });
    }

    private void nextMark() {
        if (probeLesson != null || PlayerService.sWeb || PlayerService.sLoading || loginMode) return;
        java.util.Set<String> q = sp.getStringSet("markq", new java.util.HashSet<String>());
        for (String l : q) {
            int t = sp.getInt("marktries_" + l, 0);
            if (t >= 3) continue;
            sp.edit().putInt("marktries_" + l, t + 1).apply();
            markByPlay(l);
            return;
        }
    }

    /** The list from the site shows which waiting stories are now marked there. */
    private void confirmMarks(String json) {
        try {
            java.util.Set<String> q = new java.util.HashSet<>(sp.getStringSet("markq", new java.util.HashSet<String>()));
            org.json.JSONArray a = new org.json.JSONArray(json);
            if (!sp.getBoolean("migrated22", false)) {
                // Stories heard in the app before marking worked: mark them on the site once.
                for (int i = 0; i < a.length(); i++) {
                    org.json.JSONObject o = a.getJSONObject(i);
                    String u = o.optString("u");
                    if (o.optInt("c") != 1 && sp.getBoolean("done_" + u, false)) { q.add(u); sp.edit().putInt("marktries_" + u, 0).apply(); }
                }
                sp.edit().putBoolean("migrated22", true).apply();
            }
            if (q.isEmpty()) { sp.edit().putStringSet("markq", q).apply(); return; }
            for (int i = 0; i < a.length(); i++) {
                org.json.JSONObject o = a.getJSONObject(i);
                if (o.optInt("c") == 1) q.remove(o.optString("u"));
            }
            java.util.Iterator<String> it = q.iterator();
            while (it.hasNext()) { if (sp.getInt("marktries_" + it.next(), 0) >= 3) it.remove(); }
            sp.edit().putStringSet("markq", q).apply();
        } catch (Exception e) { }
    }

    void markByPlay(final String lesson) {
        h.post(new Runnable() {
            public void run() {
                if (probeLesson != null || PlayerService.sWeb || PlayerService.sLoading) return; // probe is busy
                probeLesson = lesson;
                probeTitle = "";
                probeWeb = false;
                probeMark = true;
                final int tok = ++probeToken;
                log("mark start " + lessonCode(lesson));
                probe.getSettings().setMediaPlaybackRequiresUserGesture(false);
                probe.loadUrl(lesson);
                h.postDelayed(new Runnable() { public void run() { if (tok == probeToken && probeMark) log("mark timeout"); endMark(tok); } }, 90000);
            }
        });
    }

    void log(String m) {
        String l = sp.getString("marklog", "");
        l = new java.text.SimpleDateFormat("dd/MM HH:mm:ss").format(new java.util.Date()) + " " + m + "\n" + l;
        if (l.length() > 3000) l = l.substring(0, 3000);
        sp.edit().putString("marklog", l).apply();
    }

    private void loadProbe(String url) {
        probe.getSettings().setMediaPlaybackRequiresUserGesture(true);
        probe.loadUrl(url);
    }

    /** Quiets and empties the hidden page. */
    private void stopProbe() {
        probe.getSettings().setMediaPlaybackRequiresUserGesture(true);
        probe.evaluateJavascript("window.__stopAll=true;document.querySelectorAll('audio,video').forEach(function(m){try{m.muted=true;m.pause();}catch(e){}});", null);
        if (probeMark) { probeMark = false; probeLesson = null; probe.loadUrl("about:blank"); return; }
        if (probeWeb && PlayerService.sWeb) {
            sp.edit().putBoolean("done_" + PlayerService.sLesson, true).putInt("pos_" + PlayerService.sLesson, 0).apply();
            probeLesson = null;
            probe.loadUrl("about:blank");
            PlayerService p = PlayerService.inst;
            if (p != null) { PlayerService.sPlaying = false; p.refresh(); }
        }
    }

    static String lessonCode(String url) {
        String co = courseOf(url);
        if (co == null) return url;
        int i = url.indexOf("/s/98808/" + co + "/");
        String c = url.substring(i + 10 + co.length());
        int q = c.indexOf('?'); if (q >= 0) c = c.substring(0, q);
        q = c.indexOf('#'); if (q >= 0) c = c.substring(0, q);
        q = c.indexOf('/'); if (q >= 0) c = c.substring(0, q);
        return c;
    }

    static boolean sameLesson(String a, String b) { return lessonCode(a).equals(lessonCode(b)); }

    private void endMark(int tok) {
        if (tok != probeToken || !probeMark) return;
        probeMark = false;
        String lc = courseOf(probeLesson);
        final String mc = lc == null ? course() : lc;
        probeLesson = null;
        probe.getSettings().setMediaPlaybackRequiresUserGesture(true);
        probe.loadUrl("about:blank");
        h.postDelayed(new Runnable() { public void run() { if (!scraping) refreshList(mc); } }, 1500);
    }

    void webCmd(final String cmd) {
        h.post(new Runnable() {
            public void run() {
                if (cmd.equals("stop")) { probeLesson = null; probe.loadUrl("about:blank"); return; }
                probe.evaluateJavascript("window.__cmd&&window.__cmd(" + JSONObject.quote(cmd) + ")", null);
            }
        });
    }

    class ProbeBridge {
        @JavascriptInterface
        public void allowPlay(final int token) {
            h.post(new Runnable() { public void run() {
                if (token == probeToken) probe.getSettings().setMediaPlaybackRequiresUserGesture(false);
            } });
        }

        @JavascriptInterface
        public void onNav(final int token, final String href) {
            h.post(new Runnable() { public void run() {
                if (token != probeToken || probeLesson == null || href == null) return;
                if (isLessonUrl(href) && !sameLesson(href, probeLesson)) stopProbe();
            } });
        }

        @JavascriptInterface
        public void onMarkNote(int token, final String note) {
            h.post(new Runnable() { public void run() { log("mark note " + note); } });
        }

        @JavascriptInterface
        public void onMarked(final int token, final boolean ok) {
            h.post(new Runnable() { public void run() { log("mark end " + (ok ? "ok" : "fail")); endMark(token); } });
        }

        @JavascriptInterface
        public void onSrc(final int token, final String src) {
            h.post(new Runnable() {
                public void run() {
                    if (token != probeToken || probeLesson == null || probeWeb) return;
                    String lesson = probeLesson, title = probeTitle;
                    probeLesson = null;
                    probe.loadUrl("about:blank");
                    sp.edit().putString("src_" + lesson, src).apply();
                    if (src == null || src.isEmpty()) {
                        PlayerService.setError("לא מצאתי את הקלטת בדף הסיפור.");
                        return;
                    }
                    if (src.startsWith("blob:") || src.startsWith("data:")) { playInWeb(lesson, title); return; }
                    h.postDelayed(new Runnable() { public void run() { nextMark(); } }, 5000);
                    String ck = CookieManager.getInstance().getCookie(src);
                    PlayerService.startNative(MainActivity.this, lesson, title, src, ck, lesson,
                            probe.getSettings().getUserAgentString());
                }
            });
        }

        @JavascriptInterface
        public void onWebReady(final int token) {
            h.post(new Runnable() {
                public void run() {
                    if (token != probeToken || !probeWeb) return;
                    PlayerService.startWeb(MainActivity.this, probeLesson, probeTitle);
                    int pos = PlayerService.savedPos(MainActivity.this, probeLesson);
                    probe.evaluateJavascript("window.__cmd&&window.__cmd('start:" + pos + ":" + PlayerService.sSpeed + "')", null);
                }
            });
        }

        @JavascriptInterface
        public void onTick(int token, int pos, int dur, boolean playing, boolean ended) {
            if (token != probeToken || !probeWeb || !PlayerService.sWeb) return;
            PlayerService.sPos = pos;
            PlayerService.sDur = dur;
            PlayerService.sPlaying = playing;
            if (ended) sp.edit().putBoolean("done_" + PlayerService.sLesson, true).putInt("pos_" + PlayerService.sLesson, 0).apply();
            if (ended && !PlayerService.sLesson.equals(endedFired)) { endedFired = PlayerService.sLesson; storyEnded(PlayerService.sLesson); }
            final PlayerService p = PlayerService.inst;
            if (p != null) h.post(new Runnable() { public void run() { p.refresh(); } });
        }
    }

    class SiteBridge {

        @JavascriptInterface
        public void onDebug(String d) { sp.edit().putString("dbg", d == null ? "" : d).apply(); }

        @JavascriptInterface
        public void onList(final String json) {
            h.post(new Runnable() {
                public void run() {
                    scraping = false;
                    refreshing = false;
                    if (json != null && json.length() > 10) {
                        sp.edit().putString(listKey(scrapeCourse), json).putLong(atKey(scrapeCourse), System.currentTimeMillis()).apply();
                        confirmMarks(json);
                        if (scrapeCourse.equals(course())) uiJs("onList()");
                    } else {
                        uiJs("status('לא הצלחתי לקרוא את רשימת הסיפורים')");
                    }
                    site.loadUrl("about:blank");
                    nextMark();
                }
            });
        }
    }

    class UiBridge {
        @JavascriptInterface public String list() { return sp.getString(listKey(course()), "[]"); }
        @JavascriptInterface public String course() { return MainActivity.this.course(); }
        @JavascriptInterface
        public void setCourse(final String c) {
            h.post(new Runnable() { public void run() {
                if (courseOf(courseHome(c) ) == null) return;
                sp.edit().putString("course", c).apply();
                uiJs("onList()");
                if (listStale(10) && !loginMode) refreshList();
            }});
        }
        @JavascriptInterface
        public void openVideo() {
            h.post(new Runnable() { public void run() {
                videoMode = true;
                loginMode = true;
                if (loginText != null) loginText.setText("הצגות לצפייה");
                scraping = false;
                ui.setVisibility(View.GONE);
                site.getSettings().setMediaPlaybackRequiresUserGesture(true);
                site.loadUrl(VIDEO);
            }});
        }
        @JavascriptInterface public void setBoostIdle(int mb) { PlayerService.sBoost = mb; sp.edit().putInt("boost", mb).apply(); }
        @JavascriptInterface public int boost() { return sp.getInt("boost", 0); }
        @JavascriptInterface public boolean auto() { return sp.getBoolean("auto", false); }
        @JavascriptInterface public void setAuto(boolean on) { sp.edit().putBoolean("auto", on).apply(); }
        @JavascriptInterface
        public void copyDebug() {
            final String d = "list items: " + sp.getString("list", "[]").length() + "\nqueue: " + sp.getStringSet("markq", new java.util.HashSet<String>()) + "\n" + sp.getString("marklog", "") + "\n" + sp.getString("dbg", "");
            h.post(new Runnable() {
                public void run() {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("sipuron", d));
                    android.widget.Toast.makeText(MainActivity.this, "הפרטים הועתקו. אפשר להדביק אותם בצ׳אט עם Claude", android.widget.Toast.LENGTH_LONG).show();
                }
            });
        }
        @JavascriptInterface
        public String version() {
            try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { return ""; }
        }

        @JavascriptInterface
        public void checkUpdate() { h.post(new Runnable() { public void run() { Updater.check(MainActivity.this, true); } }); }
        @JavascriptInterface public long listAt() { return sp.getLong(atKey(MainActivity.this.course()), 0); }

        @JavascriptInterface
        public String done() {
            StringBuilder b = new StringBuilder("{");
            // The site decides what is heard. A story finished here shows a ✓ only until the site has it.
            for (String u : sp.getStringSet("markq", new java.util.HashSet<String>())) {
                if (b.length() > 1) b.append(','); b.append(JSONObject.quote(u)).append(":1");
            }
            return b.append('}').toString();
        }

        @JavascriptInterface
        public String state() {
            try {
                JSONObject o = new JSONObject();
                o.put("title", PlayerService.sTitle);
                o.put("lesson", PlayerService.sLesson);
                o.put("playing", PlayerService.sPlaying);
                o.put("loading", PlayerService.sLoading);
                o.put("err", PlayerService.sErr);
                o.put("pos", PlayerService.sPos);
                o.put("dur", PlayerService.sDur);
                o.put("speed", (double) PlayerService.sSpeed);
                o.put("boost", PlayerService.sBoost);
                o.put("on", PlayerService.inst != null || PlayerService.sLoading);
                return o.toString();
            } catch (Exception e) { return "{}"; }
        }

        @JavascriptInterface
        public void play(final String url, final String title) {
            h.post(new Runnable() { public void run() { startLesson(url, title); } });
        }

        @JavascriptInterface
        public void cmd(final String c) {
            h.post(new Runnable() {
                public void run() {
                    PlayerService p = PlayerService.inst;
                    if (p == null) return;
                    if (c.equals("toggle")) p.toggle();
                    else if (c.equals("stop")) p.stopAll();
                    else if (c.startsWith("rel:")) p.seekRel(Integer.parseInt(c.substring(4)));
                    else if (c.startsWith("to:")) p.seekTo(Integer.parseInt(c.substring(3)));
                    else if (c.startsWith("speed:")) p.setSpeed(Float.parseFloat(c.substring(6)));
                    else if (c.startsWith("boost:")) p.setBoost(Integer.parseInt(c.substring(6)));
                }
            });
        }

        @JavascriptInterface
        public void setSpeedIdle(float s) { PlayerService.sSpeed = s; }

        @JavascriptInterface
        public void refresh() { h.post(new Runnable() { public void run() { refreshList(MainActivity.this.course(), true); } }); }

        @JavascriptInterface
        public void openSite() {
            h.post(new Runnable() {
                public void run() {
                    loginMode = true;
                    ui.setVisibility(View.GONE);
                    site.loadUrl(home());
                }
            });
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        live = this;
        if (listStale(10) && !loginMode) refreshList();
    }

    boolean listStale(int minutes) {
        return System.currentTimeMillis() - sp.getLong(atKey(course()), 0) > minutes * 60L * 1000;
    }

    @Override
    protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush();
    }

    @Override
    public void onBackPressed() {
        if (loginMode) {
            if (site.canGoBack()) site.goBack(); else hideLogin();
            return;
        }
        moveTaskToBack(true); // keep the player alive
    }

    @Override
    protected void onDestroy() {
        if (live == this) live = null;
        if (PlayerService.sWeb && PlayerService.inst != null) PlayerService.inst.stopAll();
        super.onDestroy();
    }

    private String asset(String name) {
        try {
            InputStream in = getAssets().open(name);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            return out.toString("UTF-8");
        } catch (Exception e) { return ""; }
    }
}
