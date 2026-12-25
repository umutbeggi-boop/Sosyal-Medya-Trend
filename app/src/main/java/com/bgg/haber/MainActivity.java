package com.bgg.haber;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.work.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final String[] TABS = {"Tümü", "Meta", "Instagram", "TikTok", "YouTube", "X", "LinkedIn", "Facebook"};
    private static final String[] NEWS = {"Son Dakika", "Gündem"};
    private static final String FAV = "Favoriler", TABLE = "Puan Durumu";
    private static final String[] SPORT = {"Spor", TABLE, "Galatasaray", "Fenerbahçe", "Beşiktaş", "Trabzonspor", "Çorumspor"};
    private boolean sport;
    private String table = "";
    private WebView web;
    private boolean news, night, brick, byTopic = true;
    private String tab = "Tümü", message = "";
    private List<Feed.Item> items = new ArrayList<>();
    private final List<Feed.Item> favs = new ArrayList<>();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        night = prefs().getBoolean("karbon", false);
        brick = prefs().getBoolean("tugla", true);
        loadFavs();
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (!"tab.local".equals(u.getHost())) { startActivity(new Intent(Intent.ACTION_VIEW, u)); return true; }
                String s = u.getLastPathSegment();
                if ("_gece".equals(s)) { night = !night; save(); show(); }
                else if ("_duzen".equals(s)) { brick = !brick; save(); show(); }
                else if ("_sira".equals(s)) { byTopic = !byTopic; show(); }
                else if ("_gol".equals(s)) {
                    boolean on = !prefs().getBoolean("gol", false);
                    prefs().edit().putBoolean("gol", on).apply();
                    if (!on) { stopService(new Intent(MainActivity.this, GoalService.class)); getSharedPreferences("skor", MODE_PRIVATE).edit().clear().apply(); }
                    else goals();
                    show();
                }
                else if ("_spor".equals(s)) { sport = true; news = false; tab = SPORT[0]; refresh(); }
                else if ("_sosyal".equals(s)) { sport = false; news = false; tab = TABS[0]; refresh(); }
                else if ("_sayfa".equals(s)) { sport = false; news = !news; tab = news ? NEWS[0] : TABS[0]; refresh(); }
                else if ("_oku".equals(s)) prompter(Integer.parseInt(u.getQueryParameter("k")));
                else if ("_fav".equals(s)) toggle(Integer.parseInt(u.getQueryParameter("k")));
                else { tab = s; refresh(); }
                return true;
            }
        });
        setContentView(web);
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        PeriodicWorkRequest job = new PeriodicWorkRequest.Builder(NewsWorker.class, 15, TimeUnit.MINUTES)
            .setConstraints(new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build();
        WorkManager.getInstance(this).enqueueUniquePeriodicWork("haber", ExistingPeriodicWorkPolicy.KEEP, job);
        if (prefs().getBoolean("gol", false)) goals();
        refresh();
    }

    private void goals() { startForegroundService(new Intent(this, GoalService.class)); }

    private final android.os.Handler timer = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            final String wanted = tab;
            if (!wanted.equals(FAV) && !wanted.equals(TABLE) && !wanted.startsWith("?")) new Thread(() -> {
                try {
                    List<Feed.Item> list = Feed.load(wanted);
                    runOnUiThread(() -> {
                        if (wanted.equals(tab) && web.getScrollY() == 0 && !list.isEmpty()
                            && (items.isEmpty() || !list.get(0).link.equals(items.get(0).link))) { items = list; show(); }
                    });
                } catch (Exception ignored) { }
            }).start();
            timer.postDelayed(this, 60000);
        }
    };

    @Override protected void onResume() { super.onResume(); timer.postDelayed(tick, 60000); }

    @Override protected void onPause() { super.onPause(); timer.removeCallbacks(tick); if (open != null) open.close(); }

    private android.content.SharedPreferences prefs() { return getSharedPreferences("tema", MODE_PRIVATE); }

    private void save() { prefs().edit().putBoolean("karbon", night).putBoolean("tugla", brick).apply(); }

    private int favIndex(String link) {
        for (int k = 0; k < favs.size(); k++) if (favs.get(k).link.equals(link)) return k;
        return -1;
    }

    private void toggle(int k) {
        if (k >= items.size()) return;
        Feed.Item i = items.get(k);
        int f = favIndex(i.link);
        if (f >= 0) favs.remove(f); else favs.add(0, i);
        JSONArray a = new JSONArray();
        try {
            for (Feed.Item x : favs) a.put(new JSONObject().put("title", x.title).put("link", x.link)
                .put("source", x.source).put("image", x.image).put("time", x.time));
        } catch (Exception ignored) { }
        prefs().edit().putString("fav", a.toString()).apply();
        if (tab.equals(FAV)) refresh();
    }

    private Prompter open;
    private Feed.Item waiting;
    private static final String[] CAMERA = {"android.permission.CAMERA", "android.permission.RECORD_AUDIO"};

    private void prompter(int k) {
        if (k >= items.size()) return;
        waiting = items.get(k);
        for (String p : CAMERA)
            if (checkSelfPermission(p) != android.content.pm.PackageManager.PERMISSION_GRANTED) { requestPermissions(CAMERA, 2); return; }
        open = new Prompter(this, waiting);
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        if (code != 2 || waiting == null) return;
        boolean ok = results.length > 0;
        for (int r : results) ok &= r == android.content.pm.PackageManager.PERMISSION_GRANTED;
        if (ok) open = new Prompter(this, waiting);
        else android.widget.Toast.makeText(this, "Kamera ve mikrofon izni gerekli (Ayarlar > Uygulamalar > BGG NEWS)", android.widget.Toast.LENGTH_LONG).show();
    }

    private void loadFavs() {
        try {
            JSONArray a = new JSONArray(prefs().getString("fav", "[]"));
            for (int k = 0; k < a.length(); k++) {
                JSONObject o = a.getJSONObject(k);
                Feed.Item i = new Feed.Item();
                i.title = o.getString("title"); i.link = o.getString("link"); i.source = o.getString("source");
                i.image = o.getString("image"); i.time = o.getLong("time");
                favs.add(i);
            }
        } catch (Exception ignored) { }
    }

    private void refresh() {
        final String wanted = tab;
        final List<Feed.Item> shown = new ArrayList<>(items);
        shown.addAll(favs);
        items = new ArrayList<>();
        if (wanted.equals(FAV)) {
            items.addAll(favs);
            message = "Henüz favori haber yok.";
            show();
            return;
        }
        message = "Haberler yükleniyor…";
        table = "";
        show();
        if (wanted.equals(TABLE)) {
            new Thread(() -> {
                String html = "";
                try { html = Feed.standings(); } catch (Exception e) { }
                final String done = html;
                runOnUiThread(() -> {
                    if (!wanted.equals(tab)) return;
                    table = done;
                    message = "Puan durumu alınamadı. Tekrar deneyin.";
                    show();
                });
            }).start();
            return;
        }
        new Thread(() -> {
            List<Feed.Item> found = new ArrayList<>();
            String result = "Haber bulunamadı.";
            try { found = wanted.startsWith("?") ? Feed.search(wanted.substring(1), shown) : Feed.load(wanted); }
            catch (Exception e) { result = "Haberler alınamadı. İnternet bağlantısını kontrol edip tekrar deneyin."; }
            final List<Feed.Item> list = found;
            final String text = result;
            runOnUiThread(() -> { if (wanted.equals(tab)) { items = list; message = text; show(); } });
        }).start();
    }

    private static String link(String path, String label) {
        return "<a href='https://tab.local/" + path + "'>" + label + "</a>";
    }

    private String card(int k) {
        Feed.Item i = items.get(k);
        String pic = i.image.isEmpty() ? "" : "<img referrerpolicy='no-referrer' onerror='this.remove()' src='" + TextUtils.htmlEncode(i.image) + "'>";
        return "<div class='k'><a href='" + TextUtils.htmlEncode(i.link) + "'>" + pic + "<b>" + TextUtils.htmlEncode(i.title)
            + "</b></a><div class='m'><small><em>" + TextUtils.htmlEncode(i.source) + "</em> · " + DateUtils.getRelativeTimeSpanString(i.time)
            + "</small><a href='https://tab.local/_oku?k=" + k + "'>▶ Prompter</a><a href='https://tab.local/_fav?k=" + k + "' onclick=\"this.textContent=this.textContent=='Kaydet'?'Kaydedildi':'Kaydet'\">"
            + (favIndex(i.link) >= 0 ? "Kaydedildi" : "Kaydet") + "</a></div></div>";
    }

    // Sıra eşleştirme önceliğidir: "Meta, Instagram'a ..." haberi Instagram'a girer
    private static final String[][] TOPICS = {
        {"Instagram", "instagram"}, {"Facebook", "facebook"}, {"TikTok", "tiktok"}, {"YouTube", "youtube"},
        {"LinkedIn", "linkedin"}, {"X", "twitter|x['’]|x platform"}, {"Meta", "meta|whatsapp|threads"}, {"Diğer", ""}};

    private static int topic(String title) {
        String t = title.toLowerCase(new java.util.Locale("tr"));
        for (int n = 0; n < TOPICS.length - 1; n++)
            if (java.util.regex.Pattern.compile("(?<!\\p{L})(" + TOPICS[n][1] + ")").matcher(t).find()) return n;
        return TOPICS.length - 1;
    }

    private String grid(List<Integer> list) {
        StringBuilder left = new StringBuilder(), right = new StringBuilder();
        for (int n = 0; n < list.size(); n++) (brick && n % 2 == 1 ? right : left).append(card(list.get(n)));
        return "<div class='g'><div class='c'>" + left + "</div>" + (brick ? "<div class='c'>" + right + "</div>" : "") + "</div>";
    }

    private String cards() {
        if (tab.equals(TABLE) && !table.isEmpty()) return table;
        if (items.isEmpty()) return "<p>" + message + "</p>";
        boolean grouped = byTopic && !news && !sport && !tab.equals(FAV) && !tab.startsWith("?");
        StringBuilder out = new StringBuilder("<main>");
        if (grouped) {
            for (int g : new int[]{6, 0, 1, 2, 3, 5, 4, 7}) {
                List<Integer> list = new ArrayList<>();
                for (int k = 0; k < items.size(); k++) if (topic(items.get(k).title) == g) list.add(k);
                if (!list.isEmpty()) out.append("<details open><summary>").append(TOPICS[g][0]).append("<span>").append(list.size()).append("</span></summary>").append(grid(list)).append("</details>");
            }
        } else {
            List<Integer> rest = new ArrayList<>();
            for (int k = 1; k < items.size(); k++) rest.add(k);
            out.append("<div class='h'>").append(card(0)).append("</div>").append(grid(rest));
        }
        return out.append("</main>").toString();
    }

    private void show() {
        String page = night
            ? "background-color:#111;background-image:linear-gradient(27deg,#050505 5px,transparent 5px),linear-gradient(207deg,#050505 5px,transparent 5px),linear-gradient(27deg,#222 5px,transparent 5px),linear-gradient(207deg,#222 5px,transparent 5px),linear-gradient(90deg,#1b1b1b 10px,transparent 10px),linear-gradient(#1d1d1d 25%,#1a1a1a 25%,#1a1a1a 50%,transparent 50%,transparent 75%,#242424 75%,#242424);background-position:0 5px,10px 0,0 10px,10px 5px,0 0,0 0;background-size:20px 20px"
            : "background:#0b0f17";
        web.setBackgroundColor(night ? 0xFF111111 : 0xFF0B0F17);
        StringBuilder h = new StringBuilder("<meta name='viewport' content='width=device-width,initial-scale=1'><style>")
            .append("body{margin:0;font-family:sans-serif;color:#eef1f6;").append(page).append("}a{color:inherit;text-decoration:none}")
            .append("header{position:sticky;top:0;background:#0b0f17f2;padding:14px 12px 0;box-shadow:0 4px 16px #0008}h1{font:800 21px sans-serif;letter-spacing:1px;margin:0}.top{display:flex;justify-content:space-between;align-items:center;gap:8px;margin-bottom:10px}.r{display:flex;gap:6px}.r a{background:#1b2230;border:1px solid #ff7a00;border-radius:20px;padding:6px 11px;font-size:13px}")
            .append(".t{display:flex;gap:6px;flex-wrap:wrap}.t a{background:#1b2230;border-radius:20px;padding:6px 12px;font-size:13px}")
            .append("form{display:flex;gap:6px;margin:10px 0 4px}input{flex:1;min-width:0;background:#1b2230;color:#fff;border:0;border-radius:20px;padding:9px 14px;font-size:15px}")
            .append("button{background:#ff7a00;border:0;border-radius:20px;padding:0 16px;font-weight:700}")
            .append("nav{display:flex;overflow-x:auto}nav a{padding:10px 12px;color:#8c97aa;white-space:nowrap}table{width:calc(100% - 16px);margin:10px 8px;border-collapse:collapse;font-size:13px}td,th{padding:8px 3px;text-align:center;border-bottom:1px solid #2a3344}td:nth-child(2){text-align:left}tr.b{background:#ff7a0033;font-weight:700}nav a.on{color:#fff;border-bottom:3px solid #ff7a00}")
            .append("summary{list-style:none;display:flex;justify-content:space-between;align-items:center;background:#1b2230;border-left:4px solid #ff7a00;border-radius:8px;padding:10px 12px;margin:4px 0 10px;font-weight:700;font-size:14px;letter-spacing:.5px}summary::-webkit-details-marker{display:none}summary span{background:#ff7a00;color:#111;border-radius:12px;padding:2px 9px;font-size:12px}main{padding:10px}.g{display:flex;gap:10px;align-items:flex-start}.c{flex:1;min-width:0}")
            .append(".k{background:").append(night ? "#101010e6;border:1px solid #333" : "#141a26;border:1px solid #222b3b")
            .append(";border-radius:14px;overflow:hidden;margin-bottom:10px}.k img{display:block;width:100%;aspect-ratio:16/9;object-fit:cover}")
            .append(".k b{display:block;font-size:14px;line-height:1.35;padding:10px 10px 6px}.h b{font-size:19px}")
            .append(".m{display:flex;flex-wrap:wrap;justify-content:space-between;gap:6px;padding:0 10px 10px;font-size:12px;color:#ff9a3d}small{color:#8c97aa}em{color:#ff9a3d;font-style:normal}p{padding:16px}</style>")
            .append("<header><div class='top'><h1>").append("<svg width='34' height='24' viewBox='0 0 34 24' fill='none' stroke='#ff7a00' stroke-width='2.5' style='vertical-align:-3px;margin-right:8px'><circle cx='17' cy='12' r='2.5' fill='#ff7a00'/><path d='M11 7q-4 5 0 10M23 7q4 5 0 10M6 3q-7 9 0 18M28 3q7 9 0 18'/></svg>BGG NEWS").append("</h1><div class='r'>")
            .append(link("_duzen", brick ? "Liste" : "Tuğla")).append(link("_gece", night ? "Koyu" : "Karbon"))
            .append("</div></div><div class='t'>")
            .append(sport ? link("_sosyal", "Sosyal Medya") : "").append(link("_sayfa", news ? "Sosyal Medya" : "Son Dakika"))
            .append(sport ? link("_gol", prefs().getBoolean("gol", false) ? "⚽ Gol: Açık" : "⚽ Gol: Kapalı") : link("_spor", "Spor")).append(link(FAV, FAV)).append(news || sport ? "" : link("_sira", byTopic ? "Zamana göre" : "Platforma göre"))
            .append("</div><form onsubmit=\"var v=q.value.trim();if(v)location.href='https://tab.local/'+encodeURIComponent('?'+v);return false\">")
            .append("<input name='q' type='search' placeholder='Haber ara' value='")
            .append(tab.startsWith("?") ? TextUtils.htmlEncode(tab.substring(1)) : "").append("'><button>Ara</button></form><nav>");
        for (String t : sport ? SPORT : news ? NEWS : TABS)
            h.append("<a class='").append(t.equals(tab) ? "on" : "").append("' href='https://tab.local/")
             .append(Uri.encode(t)).append("'>").append(t).append("</a>");
        web.loadDataWithBaseURL(null, h + "</nav></header>" + cards(), "text/html", "utf-8", null);
    }
}
