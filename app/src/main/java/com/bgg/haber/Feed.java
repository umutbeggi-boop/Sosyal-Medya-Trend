package com.bgg.haber;

import android.net.Uri;
import android.util.Xml;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;
import org.xmlpull.v1.XmlPullParser;

class Feed {
    static class Item { String title = "", link = "", source = "", image = "", text = ""; long time; }

    private static final String[][] TECH = {{"Webtekno", "https://www.webtekno.com/rss.xml"}, {"ShiftDelete", "https://shiftdelete.net/feed"},
        {"Webrazzi", "https://webrazzi.com/feed/"}, {"Log", "https://www.log.com.tr/feed/"}, {"DonanımHaber", "https://www.donanimhaber.com/rss/tum/"}};
    private static final String[][] LAST = {{"NTV", "https://www.ntv.com.tr/son-dakika.rss"}, {"TRT Haber", "https://www.trthaber.com/sondakika.rss"}};
    private static final String[][] AGENDA = {{"NTV", "https://www.ntv.com.tr/turkiye.rss"}, {"TRT Haber", "https://www.trthaber.com/gundem_articles.rss"}};
    private static final Locale TR = new Locale("tr");

    private static String words(String tab) {
        switch (tab) {
            case "Meta": return "meta|whatsapp|threads";
            case "Instagram": return "instagram";
            case "TikTok": return "tiktok";
            case "YouTube": return "youtube";
            case "X": return "twitter|x['’]|x platform";
            case "LinkedIn": return "linkedin";
            case "Facebook": return "facebook";
            default: return "sosyal medya (platform|uygulama)|meta|whatsapp|threads|instagram|tiktok|youtube|twitter|x['’]|linkedin|facebook|snapchat";
        }
    }

    static List<Item> load(String tab) throws Exception {
        boolean search = tab.startsWith("?"), last = tab.equals("Son Dakika"), agenda = tab.equals("Gündem");
        if (search) return search(tab.substring(1), new ArrayList<>());
        List<Item> all = fetch(last ? LAST : agenda ? AGENDA : TECH);
        if (!last && !agenda) {
            // Yalnızca platformların gelişimi: "sosyal medyada ..." türü haberler elenir
            Pattern p = Pattern.compile("(?<!\\p{L})(" + words(tab) + ")");
            all.removeIf(i -> { String t = i.title.toLowerCase(TR); return t.contains("sosyal medyada") || t.contains("viral") || !p.matcher(t).find(); });
        }
        Collections.sort(all, (a, b) -> Long.compare(b.time, a.time));
        if (all.size() > 40) all = new ArrayList<>(all.subList(0, 40));
        return all;
    }

    // Ekranda listelenmiş haberler + tüm kaynaklar + web araması; biri çökse de diğerleri gösterilir
    static List<Item> search(String query, List<Item> shown) throws Exception {
        String q = query.toLowerCase(TR).trim();
        List<Item> pool = new ArrayList<>(shown);
        boolean online = false;
        for (String[][] group : new String[][][]{TECH, LAST, AGENDA})
            try { pool.addAll(fetch(group)); online = true; } catch (Exception ignored) { }
        pool.removeIf(i -> {
            String t = (i.title + " " + i.text).toLowerCase(TR);
            for (String w : q.split("\\s+")) if (!t.contains(w)) return true;
            return false;
        });
        int before = pool.size();
        for (String base : new String[]{"https://www.bing.com/news/search?format=rss&setlang=tr&cc=TR&q=",
                "https://news.google.com/rss/search?hl=tr&gl=TR&ceid=TR:tr&q="}) {
            try { pool.addAll(fetch(new String[][]{{"", base + Uri.encode(q)}})); online = true; }
            catch (Exception ignored) { }
            if (pool.size() > before) break;
        }
        if (!online && pool.isEmpty()) throw new Exception("Bağlantı yok");
        Map<String, Item> unique = new LinkedHashMap<>();
        for (Item i : pool) unique.putIfAbsent(i.link, i);
        List<Item> all = new ArrayList<>(unique.values());
        Collections.sort(all, (a, b) -> Long.compare(b.time, a.time));
        return all.size() > 40 ? new ArrayList<>(all.subList(0, 40)) : all;
    }

    private static List<Item> fetch(String[][] feeds) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(feeds.length);
        List<Callable<List<Item>>> jobs = new ArrayList<>();
        for (String[] f : feeds) jobs.add(() -> read(f[0], f[1]));
        List<Item> all = new ArrayList<>();
        int ok = 0;
        for (Future<List<Item>> r : pool.invokeAll(jobs, 15, TimeUnit.SECONDS))
            try { all.addAll(r.get()); ok++; } catch (Exception ignored) { }
        pool.shutdownNow();
        if (ok == 0) throw new Exception("Kaynaklara ulaşılamadı");
        return all;
    }

    private static final Pattern IMG = Pattern.compile("<img[^>]+src=[\"']([^\"']+)", Pattern.CASE_INSENSITIVE);

    private static List<Item> read(String source, String address) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) Chrome/120 Mobile");
        List<Item> list = new ArrayList<>();
        try (InputStream in = c.getInputStream()) {
            XmlPullParser p = Xml.newPullParser();
            p.setInput(in, null);
            Item item = null;
            for (int e = p.next(); e != XmlPullParser.END_DOCUMENT; e = p.next()) {
                if (e == XmlPullParser.END_TAG && item != null && (p.getName().equals("item") || p.getName().equals("entry"))) {
                    if (!item.title.isEmpty() && item.link.startsWith("http")) list.add(item);
                    item = null;
                }
                if (e != XmlPullParser.START_TAG) continue;
                String n = p.getName().toLowerCase(Locale.ROOT);
                if (n.equals("item") || n.equals("entry")) { item = new Item(); item.source = source; }
                else if (item != null) {
                    String url = p.getAttributeValue(null, "url"), href = p.getAttributeValue(null, "href");
                    if (url != null && (n.equals("enclosure") || n.equals("content") || n.equals("thumbnail"))) item.image = url;
                    else if (n.equals("link") && href != null) item.link = href;
                    else if (n.matches("title|link|pubdate|published|updated|description|encoded|content|summary|image|imageurl|source")) {
                        String v;
                        try { v = p.nextText().trim(); } catch (Exception skip) { continue; }
                        if (n.equals("title")) item.title = v;
                        else if (n.equals("link")) item.link = v;
                        else if (n.equals("source")) { if (source.isEmpty()) item.source = v; }
                        else if (n.equals("pubdate") || n.equals("published") || n.equals("updated")) item.time = date(v);
                        else if (n.startsWith("image") && v.startsWith("http")) item.image = v;
                        else {
                            if (item.image.isEmpty()) { Matcher m = IMG.matcher(v); if (m.find()) item.image = m.group(1); }
                            if (n.matches("description|encoded|content|summary") && v.length() > item.text.length()) item.text = v;
                        }
                    }
                }
            }
        } catch (Exception e) { if (list.isEmpty()) throw e; }
        finally { c.disconnect(); }
        for (Item i : list) {
            if (i.image.isEmpty()) continue;
            i.image = i.image.replace("http://", "https://");
            if (i.image.contains("bing.com/th")) i.image += "&w=600&h=340&c=14";
        }
        return list;
    }

    // Haberin sayfasındaki ilk paragraflar; alınamazsa RSS açıklaması
    static String summary(Item item) {
        String out = "";
        try {
            String address = item.link, real = Uri.parse(address).getQueryParameter("url");
            if (address.contains("bing.com") && real != null) address = real;
            HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) Chrome/120 Mobile");
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0 && bytes.size() < 2000000; ) bytes.write(buf, 0, n);
            } finally { c.disconnect(); }
            String type = String.valueOf(c.getContentType()).toLowerCase(Locale.ROOT);
            String html = bytes.toString(type.contains("1254") ? "windows-1254" : "UTF-8")
                .replaceAll("(?is)<(script|style|nav|footer|aside)\\b.*?</\\1>", "");
            Matcher m = Pattern.compile("(?is)<p\\b[^>]*>(.*?)</p>").matcher(html);
            StringBuilder text = new StringBuilder();
            while (text.length() < 900 && m.find()) {
                String p = plain(m.group(1));
                if (p.length() > 60 && !p.toLowerCase(TR).contains("çerez")) text.append(p).append("\n\n");
            }
            out = text.toString().trim();
        } catch (Exception ignored) { }
        if (out.length() < 150) {
            String rss = plain(item.text);
            if (rss.length() > out.length()) out = rss.length() > 1200 ? rss.substring(0, 1200) + "…" : rss;
        }
        return out.isEmpty() ? "Bu haberin özeti alınamadı." : out;
    }

    private static String plain(String html) {
        return android.text.Html.fromHtml(html, 0).toString().replace("\uFFFC", "").trim();
    }

    private static long date(String v) {
        for (String f : new String[]{"EEE, dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm:ss zzz", "yyyy-MM-dd'T'HH:mm:ssXXX"})
            try { return new SimpleDateFormat(f, Locale.US).parse(v).getTime(); } catch (Exception ignored) { }
        return 0;
    }
}
