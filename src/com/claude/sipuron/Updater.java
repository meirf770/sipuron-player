package com.claude.sipuron;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Looks for a newer version among the public releases of the app's GitHub repository,
 * downloads it and opens Android's installer. A release's tag is "v" + versionCode
 * and its file is sipuron.apk.
 */
public class Updater {
    static final String LATEST = "https://api.github.com/repos/meirf770/sipuron-player/releases/latest";
    static final String MIME = "application/vnd.android.package-archive";
    private static boolean busy;

    static int myCode(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode; }
        catch (Throwable t) { return 0; }
    }

    static File apk(Context c) { return new File(c.getFilesDir(), "update.apk"); }

    /** manual: the user pressed the link, so say something even when there is nothing new. */
    static void check(final Activity a, final boolean manual) {
        final SharedPreferences sp = PlayerService.prefs(a);
        if (!manual && System.currentTimeMillis() - sp.getLong("updAt", 0) < 6 * 3600 * 1000L) return;
        if (busy) return;
        busy = true;
        final Handler h = new Handler(Looper.getMainLooper());
        if (manual) Toast.makeText(a, "בודק אם יש גרסה חדשה...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            public void run() {
                String err = null; int code = 0; String name = "", url = null, notes = "";
                try {
                    JSONObject o = new JSONObject(get(LATEST));
                    String tag = o.optString("tag_name", "");
                    code = Integer.parseInt(tag.replaceAll("[^0-9]", ""));
                    name = o.optString("name", tag);
                    notes = o.optString("body", "");
                    JSONArray as = o.optJSONArray("assets");
                    for (int i = 0; as != null && i < as.length(); i++) {
                        JSONObject x = as.getJSONObject(i);
                        if (x.optString("name").endsWith(".apk")) url = x.optString("browser_download_url");
                    }
                    sp.edit().putLong("updAt", System.currentTimeMillis()).apply();
                } catch (Throwable t) { err = t.getMessage(); }
                final int fc = code; final String fn = name, fu = url, fnotes = notes, fe = err;
                h.post(new Runnable() {
                    public void run() {
                        busy = false;
                        if (a.isFinishing()) return;
                        if (fe != null || fu == null) { if (manual) Toast.makeText(a, "לא הצלחתי לבדוק עדכונים כרגע", Toast.LENGTH_LONG).show(); return; }
                        if (fc <= myCode(a)) { if (manual) Toast.makeText(a, "יש לך את הגרסה האחרונה", Toast.LENGTH_SHORT).show(); return; }
                        offer(a, fc, fn, fu, fnotes);
                    }
                });
            }
        }).start();
    }

    private static void offer(final Activity a, final int code, String name, final String url, String notes) {
        String msg = notes == null ? "" : notes.trim();
        if (msg.length() > 600) msg = msg.substring(0, 600) + "...";
        new AlertDialog.Builder(a)
                .setTitle("יש גרסה חדשה" + (name.length() > 0 ? ": " + name : ""))
                .setMessage(msg)
                .setPositiveButton("עדכן", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { download(a, code, url); }
                })
                .setNegativeButton("אחר כך", null)
                .show();
    }

    private static void download(final Activity a, final int code, final String url) {
        if (!canInstall(a)) return;
        Toast.makeText(a, "מוריד את הגרסה החדשה...", Toast.LENGTH_SHORT).show();
        final Handler h = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() {
            public void run() {
                String err = null;
                try {
                    File f = apk(a);
                    File tmp = new File(a.getFilesDir(), "update.part");
                    HttpURLConnection c = open(url);
                    InputStream in = c.getInputStream();
                    FileOutputStream out = new FileOutputStream(tmp);
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    out.close(); in.close();
                    PackageInfo pi = a.getPackageManager().getPackageArchiveInfo(tmp.getPath(), 0);
                    if (pi == null || !a.getPackageName().equals(pi.packageName) || pi.versionCode != code) {
                        tmp.delete();
                        err = "הקובץ שהורד אינו גרסה של האפליקציה הזאת";
                    } else {
                        f.delete();
                        if (!tmp.renameTo(f)) err = "שמירת הקובץ נכשלה";
                    }
                } catch (Throwable t) { err = "ההורדה נכשלה"; }
                final String fe = err;
                h.post(new Runnable() {
                    public void run() {
                        if (fe != null) { Toast.makeText(a, fe, Toast.LENGTH_LONG).show(); return; }
                        install(a);
                    }
                });
            }
        }).start();
    }

    private static boolean canInstall(Activity a) {
        if (Build.VERSION.SDK_INT < 26) return true;
        boolean can = true;
        try {
            can = Boolean.TRUE.equals(a.getPackageManager().getClass()
                    .getMethod("canRequestPackageInstalls").invoke(a.getPackageManager()));
        } catch (Throwable t) { }
        if (!can) {
            Toast.makeText(a, "מאשרים לסיפורון \"התקנת אפליקציות לא מוכרות\", חוזרים, ולוחצים שוב על עדכן", Toast.LENGTH_LONG).show();
            try {
                a.startActivity(new Intent("android.settings.MANAGE_UNKNOWN_APP_SOURCES", Uri.parse("package:" + a.getPackageName())));
            } catch (Throwable t) { }
        }
        return can;
    }

    private static void install(Activity a) {
        try {
            Uri u = Uri.parse("content://" + a.getPackageName() + ".files/update.apk");
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(u, MIME);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(a, "ההתקנה לא נפתחה", Toast.LENGTH_LONG).show();
        }
    }

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestProperty("User-Agent", "sipuron-player");
        c.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream, */*");
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(true);
        return c;
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = open(url);
        if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
        InputStream in = c.getInputStream();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        return b.toString("UTF-8");
    }
}
