package com.bgg.haber;

import android.app.*;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.*;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

// Süper Lig skorlarını izler: maç sırasında 30 saniyede, maç yokken 10 dakikada bir
public class GoalService extends Service {
    private static final Pattern MINE = Pattern.compile("(?iu)galatasaray|fenerbah|be[sş]ikta[sş]|trabzon|[cç]orum");
    private final Handler timer = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock lock;
    private volatile boolean busy, stopped;
    private final Runnable check = this::check;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("takip", "Maç takibi", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel("gol", "Gol bildirimleri", NotificationManager.IMPORTANCE_HIGH));
        startForeground(1000, note("takip", "Gol bildirimi açık", "Maçlar izleniyor"));
        lock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bgg:gol");
        lock.setReferenceCounted(false);
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        timer.removeCallbacks(check);
        timer.post(check);
        return START_STICKY;
    }

    @Override public void onDestroy() {
        stopped = true;
        timer.removeCallbacks(check);
        getSystemService(AlarmManager.class).cancel(wake());
        if (lock.isHeld()) lock.release();
        super.onDestroy();
    }

    private PendingIntent wake() {
        return PendingIntent.getForegroundService(this, 1, new Intent(this, GoalService.class), PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification note(String channel, String title, String body) {
        PendingIntent tap = PendingIntent.getActivity(this, 2, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, channel).setSmallIcon(android.R.drawable.star_on)
            .setContentTitle(title).setContentText(body).setContentIntent(tap).setAutoCancel(true).build();
    }

    private void check() {
        if (busy) return;
        busy = true;
        lock.acquire(60000);
        new Thread(() -> {
            boolean live = false;
            try { live = scan(); } catch (Exception ignored) { }
            final boolean now = live;
            timer.post(() -> {
                busy = false;
                if (stopped) return;
                timer.removeCallbacks(check);
                if (now) {
                    lock.acquire(120000);
                    timer.postDelayed(check, 30000);
                } else {
                    getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        SystemClock.elapsedRealtime() + 600000, wake());
                    if (lock.isHeld()) lock.release();
                }
            });
        }).start();
    }

    // Maç sürüyorsa veya 15 dakika içinde başlayacaksa true
    private boolean scan() throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("https://site.api.espn.com/apis/site/v2/sports/soccer/tur.1/scoreboard").openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        String json;
        try (InputStream in = c.getInputStream(); Scanner s = new Scanner(in, "UTF-8")) {
            json = s.useDelimiter("\\A").next();
        } finally { c.disconnect(); }
        SharedPreferences scores = getSharedPreferences("skor", MODE_PRIVATE);
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm'Z'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        JSONArray events = new JSONObject(json).getJSONArray("events");
        boolean live = false;
        for (int k = 0; k < events.length(); k++) {
            JSONObject event = events.getJSONObject(k);
            JSONObject status = event.getJSONObject("status");
            String state = status.getJSONObject("type").getString("state");
            JSONArray sides = event.getJSONArray("competitions").getJSONObject(0).getJSONArray("competitors");
            JSONObject home = sides.getJSONObject(0), away = sides.getJSONObject(1);
            if ("away".equals(home.optString("homeAway"))) { JSONObject t = home; home = away; away = t; }
            String a = home.getJSONObject("team").getString("displayName"), b = away.getJSONObject("team").getString("displayName");
            if (!MINE.matcher(a + " " + b).find()) continue;
            if (state.equals("in")) live = true;
            if (state.equals("pre")) {
                try { if (format.parse(event.getString("date")).getTime() - System.currentTimeMillis() < 900000) live = true; }
                catch (java.text.ParseException ignored) { }
            }
            int x = home.optInt("score"), y = away.optInt("score");
            String key = event.getString("id"), old = scores.getString(key, null);
            scores.edit().putString(key, x + "-" + y).apply();
            if (old == null || old.equals(x + "-" + y) || state.equals("pre")) continue;
            String[] before = old.split("-");
            int ox = Integer.parseInt(before[0]), oy = Integer.parseInt(before[1]);
            String title = x > ox ? "⚽ GOL! " + a : y > oy ? "⚽ GOL! " + b : "Gol iptal / skor düzeltildi";
            String body = a + " " + x + " - " + y + " " + b + "  " + status.optString("displayClock");
            getSystemService(NotificationManager.class).notify(key.hashCode(), note("gol", title, body));
        }
        return live;
    }
}
