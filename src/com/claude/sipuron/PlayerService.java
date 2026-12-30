package com.claude.sipuron;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.audiofx.LoudnessEnhancer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/**
 * Plays one story at a time, in the background, with lock-screen and notification controls.
 * Native mode: Android's own MediaPlayer plays the audio address found on the story's page.
 * Web mode (fallback): the site's own player plays inside the app, and this service only
 * keeps the app alive and shows the controls.
 */
public class PlayerService extends Service implements MediaPlayer.OnPreparedListener,
        MediaPlayer.OnCompletionListener, MediaPlayer.OnErrorListener,
        AudioManager.OnAudioFocusChangeListener {

    static final String CHANNEL = "player";
    static final int NOTE_ID = 4401;

    // Shared state, read by the screen.
    static volatile PlayerService inst;
    static volatile String sTitle = "", sLesson = "", sErr = "";
    static volatile boolean sPlaying, sLoading, sWeb;
    static volatile int sPos, sDur;
    static volatile float sSpeed = 1f;
    static volatile int sBoost = 0; // extra loudness in millibels (0, 600, 1200)

    private final Handler h = new Handler(Looper.getMainLooper());
    private MediaPlayer mp;
    private LoudnessEnhancer le;
    private Object focusReq; // AudioFocusRequest on Android 8+
    private MediaSession ms;
    private AudioManager am;
    private WifiManager.WifiLock wifi;
    private boolean prepared, pausedByFocus, noisyOn, fallbackTried;
    private String src, cookie, referer, ua;
    private int startAt;
    private long lastSave;

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) { pause(); }
    };

    private final Runnable tick = new Runnable() {
        public void run() {
            try {
                if (!sWeb && mp != null && prepared) {
                    sPos = mp.getCurrentPosition();
                    sDur = mp.getDuration();
                    sPlaying = mp.isPlaying();
                }
                long now = System.currentTimeMillis();
                if (sPlaying && now - lastSave > 5000) { savePos(); lastSave = now; }
            } catch (Throwable t) { }
            h.postDelayed(this, 1000);
        }
    };

    // ---------- commands from the screen ----------

    static void startNative(Context c, String lesson, String title, String src, String cookie, String referer, String ua) {
        Intent i = new Intent(c, PlayerService.class).setAction("play")
                .putExtra("lesson", lesson).putExtra("title", title).putExtra("src", src)
                .putExtra("cookie", cookie).putExtra("referer", referer).putExtra("ua", ua);
        fg(c, i);
    }

    static void startWeb(Context c, String lesson, String title) {
        fg(c, new Intent(c, PlayerService.class).setAction("web")
                .putExtra("lesson", lesson).putExtra("title", title));
    }

    static void setLoading(String lesson, String title) {
        PlayerService p = inst;
        if (p != null) p.releasePlayer();
        sLesson = lesson; sTitle = title; sLoading = true; sErr = ""; sPlaying = false; sPos = 0; sDur = 0;
    }

    static void setError(String e) { sLoading = false; sErr = e; }

    private static void fg(Context c, Intent i) {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                Method m = Context.class.getMethod("startForegroundService", Intent.class);
                m.invoke(c, i);
            } else c.startService(i);
        } catch (Throwable t) { setError("לא הצלחתי להפעיל את הנגן: " + t.getMessage()); }
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("sipuron", MODE_PRIVATE); }

    // ---------- service ----------

    @Override
    public void onCreate() {
        super.onCreate();
        inst = this;
        sBoost = prefs(this).getInt("boost", 0);
        am = (AudioManager) getSystemService(AUDIO_SERVICE);
        ms = new MediaSession(this, "sipuron");
        ms.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        ms.setCallback(new MediaSession.Callback() {
            public void onPlay() { play(); }
            public void onPause() { pause(); }
            public void onStop() { stopAll(); }
            public void onSeekTo(long pos) { seekTo((int) pos); }
            public void onFastForward() { seekRel(10000); }
            public void onRewind() { seekRel(-10000); }
            public void onSkipToNext() { seekRel(30000); }
            public void onSkipToPrevious() { seekRel(-30000); }
        });
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            wifi = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "sipuron");
            wifi.setReferenceCounted(false);
        } catch (Throwable t) { }
        h.post(tick);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try { goForeground(); } catch (Throwable t) { }
        String a = intent == null ? null : intent.getAction();
        if (a == null) return START_NOT_STICKY;
        switch (a) {
            case "play":
                sWeb = false;
                fallbackTried = false;
                begin(intent.getStringExtra("lesson"), intent.getStringExtra("title"));
                src = intent.getStringExtra("src");
                cookie = intent.getStringExtra("cookie");
                referer = intent.getStringExtra("referer");
                ua = intent.getStringExtra("ua");
                openNative();
                break;
            case "web":
                releasePlayer();
                sWeb = true;
                begin(intent.getStringExtra("lesson"), intent.getStringExtra("title"));
                sLoading = false;
                sPlaying = true;
                requestFocus();
                refresh();
                break;
            case "toggle": toggle(); break;
            case "fwd": seekRel(10000); break;
            case "rew": seekRel(-10000); break;
            case "stop": stopAll(); break;
        }
        return START_NOT_STICKY;
    }

    private void begin(String lesson, String title) {
        sLesson = lesson == null ? "" : lesson;
        sTitle = title == null ? "" : title;
        sErr = "";
        sPos = 0; sDur = 0;
        startAt = savedPos(this, sLesson);
        ms.setActive(true);
    }

    private void openNative() {
        releasePlayer();
        sLoading = true;
        try {
            mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            mp.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
            mp.setOnPreparedListener(this);
            mp.setOnCompletionListener(this);
            mp.setOnErrorListener(this);
            Map<String, String> hd = new HashMap<>();
            if (cookie != null && cookie.length() > 0) hd.put("Cookie", cookie);
            if (referer != null) hd.put("Referer", referer);
            if (ua != null) hd.put("User-Agent", ua);
            mp.setDataSource(this, Uri.parse(src), hd);
            prepared = false;
            mp.prepareAsync();
            if (wifi != null) wifi.acquire();
            refresh();
        } catch (Throwable t) {
            failNative("open: " + t);
        }
    }

    @Override
    public void onPrepared(MediaPlayer p) {
        prepared = true;
        sLoading = false;
        sDur = p.getDuration();
        if (startAt > 3000 && (sDur <= 0 || startAt < sDur - 15000)) p.seekTo(startAt);
        applySpeed();
        applyBoost();
        play();
    }

    @Override
    public void onCompletion(MediaPlayer p) {
        prefs(this).edit().putBoolean("done_" + sLesson, true).putInt("pos_" + sLesson, 0).apply();
        sPlaying = false;
        sPos = sDur;
        refresh();
        abandonFocus();
        MainActivity act = MainActivity.live;
        if (act != null) { String l = sLesson; act.storyEnded(l); act.markOnSite(l); }
    }

    @Override
    public boolean onError(MediaPlayer p, int what, int extra) {
        failNative("error " + what + "/" + extra);
        return true;
    }

    private void failNative(String why) {
        releasePlayer();
        MainActivity a = MainActivity.live;
        if (!fallbackTried && a != null) {
            fallbackTried = true;
            sLoading = true;
            a.playInWeb(sLesson, sTitle);
        } else {
            setError("הסיפור לא נטען (" + why + "). נסה שוב.");
            refresh();
        }
    }

    void play() {
        if (sWeb) { web("play"); sPlaying = true; requestFocus(); refresh(); return; }
        if (mp == null || !prepared) {
            if (mp == null && src != null && !sLesson.isEmpty()) openNative();
            return;
        }
        if (!requestFocus()) return;
        mp.start();
        sPlaying = true;
        applySpeed();
        refresh();
    }

    void pause() {
        if (sWeb) { web("pause"); sPlaying = false; refresh(); savePos(); return; }
        if (mp != null && prepared && mp.isPlaying()) mp.pause();
        sPlaying = false;
        savePos();
        refresh();
    }

    void toggle() {
        boolean on = sWeb ? sPlaying : (mp != null && prepared && mp.isPlaying());
        if (on) pause(); else play();
    }

    void seekRel(int ms_) {
        if (sWeb) { web("seek:" + ms_); return; }
        if (mp == null || !prepared) return;
        int p = mp.getCurrentPosition() + ms_;
        seekTo(Math.max(0, Math.min(p, Math.max(0, mp.getDuration() - 1000))));
    }

    void seekTo(int pos) {
        if (sWeb) { web("to:" + pos); return; }
        if (mp == null || !prepared) return;
        mp.seekTo(pos);
        sPos = pos;
        refresh();
    }

    void setSpeed(float s) {
        sSpeed = s;
        if (sWeb) { web("speed:" + s); return; }
        applySpeed();
    }

    void setBoost(int mb) {
        sBoost = mb;
        prefs(this).edit().putInt("boost", mb).apply();
        applyBoost();
    }

    private void applyBoost() {
        try {
            if (mp == null || !prepared) return;
            if (le == null) le = new LoudnessEnhancer(mp.getAudioSessionId());
            le.setTargetGain(sBoost);
            le.setEnabled(sBoost > 0);
        } catch (Throwable t) { }
    }

    private void applySpeed() {
        try {
            if (mp != null && prepared && mp.isPlaying())
                mp.setPlaybackParams(mp.getPlaybackParams().setSpeed(sSpeed));
        } catch (Throwable t) { }
    }

    void stopAll() {
        savePos();
        if (sWeb) web("stop");
        releasePlayer();
        sWeb = false; sPlaying = false; sLoading = false;
        abandonFocus();
        try { ms.setActive(false); } catch (Throwable t) { }
        try { stopForeground(true); } catch (Throwable t) { }
        stopSelf();
    }

    private void web(String cmd) {
        MainActivity a = MainActivity.live;
        if (a != null) a.webCmd(cmd);
    }

    void releasePlayer() {
        if (le != null) { try { le.release(); } catch (Throwable t) { } le = null; }
        if (mp != null) {
            try { if (prepared) savePos(); } catch (Throwable t) { }
            try { mp.release(); } catch (Throwable t) { }
        }
        mp = null;
        prepared = false;
        sPlaying = false;
        try { if (wifi != null) wifi.release(); } catch (Throwable t) { }
    }

    private void savePos() {
        if (sLesson == null || sLesson.isEmpty()) return;
        int p = sPos;
        if (!sWeb && mp != null && prepared) try { p = mp.getCurrentPosition(); } catch (Throwable t) { }
        if (p > 0) prefs(this).edit().putInt("pos_" + sLesson, p).apply();
    }

    static int savedPos(Context c, String lesson) { return prefs(c).getInt("pos_" + lesson, 0); }

    // ---------- audio focus ----------

    private boolean requestFocus() {
        int r;
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                // Ask Android not to lower our volume for notification sounds: we get told instead, and keep playing.
                if (focusReq == null) {
                    Class<?> bC = Class.forName("android.media.AudioFocusRequest$Builder");
                    Object bld = bC.getConstructor(int.class).newInstance(AudioManager.AUDIOFOCUS_GAIN);
                    bC.getMethod("setAudioAttributes", AudioAttributes.class).invoke(bld, new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
                    bC.getMethod("setWillPauseWhenDucked", boolean.class).invoke(bld, true);
                    bC.getMethod("setOnAudioFocusChangeListener", AudioManager.OnAudioFocusChangeListener.class).invoke(bld, this);
                    focusReq = bC.getMethod("build").invoke(bld);
                }
                r = (Integer) AudioManager.class.getMethod("requestAudioFocus", Class.forName("android.media.AudioFocusRequest")).invoke(am, focusReq);
            } else {
                r = am.requestAudioFocus(this, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
            }
        } catch (Throwable t) {
            r = am.requestAudioFocus(this, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        }
        if (!noisyOn) {
            registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            noisyOn = true;
        }
        return r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private void abandonFocus() {
        try {
            if (focusReq != null) AudioManager.class.getMethod("abandonAudioFocusRequest", Class.forName("android.media.AudioFocusRequest")).invoke(am, focusReq);
            else am.abandonAudioFocus(this);
        } catch (Throwable t) { try { am.abandonAudioFocus(this); } catch (Throwable t2) { } }
        if (noisyOn) { try { unregisterReceiver(noisy); } catch (Throwable t) { } noisyOn = false; }
    }

    @Override
    public void onAudioFocusChange(int f) {
        if (f == AudioManager.AUDIOFOCUS_LOSS) { pausedByFocus = false; pause(); }
        else if (f == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            // A notification sound: keep playing at full volume.
        } else if (f == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            if (sPlaying) { pausedByFocus = true; pause(); }
        } else if (f == AudioManager.AUDIOFOCUS_GAIN) {
            if (pausedByFocus) { pausedByFocus = false; play(); }
        }
    }

    // ---------- notification and lock screen ----------

    void refresh() {
        try {
            ms.setMetadata(new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, sTitle)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, "סיפורון")
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, sDur).build());
            int st = sLoading ? PlaybackState.STATE_BUFFERING : (sPlaying ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED);
            ms.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                            | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_FAST_FORWARD | PlaybackState.ACTION_REWIND
                            | PlaybackState.ACTION_STOP)
                    .setState(st, sPos, sPlaying ? sSpeed : 0f).build());
            goForeground();
        } catch (Throwable t) { }
    }

    private PendingIntent act(String a, int code) {
        return PendingIntent.getService(this, code, new Intent(this, PlayerService.class).setAction(a),
                PendingIntent.FLAG_UPDATE_CURRENT | 0x04000000 /* FLAG_IMMUTABLE */);
    }

    private void goForeground() throws Exception {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            Class<?> chC = Class.forName("android.app.NotificationChannel");
            Constructor<?> cc = chC.getConstructor(String.class, CharSequence.class, int.class);
            Object ch = cc.newInstance(CHANNEL, "נגן סיפורים", 2 /* IMPORTANCE_LOW */);
            NotificationManager.class.getMethod("createNotificationChannel", chC).invoke(nm, ch);
            b = Notification.Builder.class.getConstructor(Context.class, String.class).newInstance(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | 0x04000000);
        b.setContentTitle(sTitle.isEmpty() ? "סיפורון" : sTitle)
                .setContentText(sLoading ? "טוען..." : "סיפורון")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentIntent(pi)
                .setDeleteIntent(act("stop", 4))
                .setOngoing(sPlaying || sLoading)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(android.R.drawable.ic_media_rew, "10 אחורה", act("rew", 1))
                .addAction(sPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        sPlaying ? "השהה" : "נגן", act("toggle", 2))
                .addAction(android.R.drawable.ic_media_ff, "10 קדימה", act("fwd", 3))
                .setStyle(new Notification.MediaStyle().setMediaSession(ms.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));
        Notification n = b.build();
        if (Build.VERSION.SDK_INT >= 29) {
            Method m = Service.class.getMethod("startForeground", int.class, Notification.class, int.class);
            m.invoke(this, NOTE_ID, n, 2 /* FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK */);
        } else {
            startForeground(NOTE_ID, n);
        }
    }

    @Override
    public void onDestroy() {
        h.removeCallbacks(tick);
        releasePlayer();
        abandonFocus();
        try { ms.release(); } catch (Throwable t) { }
        inst = null;
        sPlaying = false;
        super.onDestroy();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // Keep playing if the app is swiped away while a story plays; stop if paused.
        if (!sPlaying) stopAll();
    }

    @Override
    public IBinder onBind(Intent i) { return null; }
}
