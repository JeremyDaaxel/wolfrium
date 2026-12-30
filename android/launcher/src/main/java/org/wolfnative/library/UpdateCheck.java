package org.wolfnative.library;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The newest Wolfrium, as written by hand at &lt;server&gt;/version.json:
 * {"version":"0.6.2","news":"…","news_es":"…","link":"https://…"}. Asked only when the player taps the button; nothing
 * about the phone or its games is sent. The app downloads nothing itself: the link opens in the browser.
 */
final class UpdateCheck {
    final String version, news, link;
    private UpdateCheck(String version, String news, String link) { this.version = version; this.news = news; this.link = link; }

    /** Not for the main thread. Fails without connection, or when what is there is not a version and an https link. */
    static UpdateCheck read(String server, String language) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(server + "/version.json").openConnection();
        try {
            c.setConnectTimeout(8000); c.setReadTimeout(8000);
            c.setInstanceFollowRedirects(false); c.setUseCaches(false);
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            ByteArrayOutputStream all = new ByteArrayOutputStream(); byte[] part = new byte[4096];
            try (InputStream in = c.getInputStream()) {
                for (int n; (n = in.read(part)) > 0; ) { all.write(part, 0, n); if (all.size() > 65536) throw new IOException("Too long"); }
            }
            return parse(new String(all.toByteArray(), StandardCharsets.UTF_8), language);
        } finally { c.disconnect(); }
    }

    static UpdateCheck parse(String json, String language) throws IOException {
        try {
            JSONObject o = new JSONObject(json);
            String version = o.getString("version").trim(), link = o.getString("link").trim();
            if (!version.matches("\\d{1,6}(\\.\\d{1,6}){0,3}.*") || !link.matches("https://[^\\s/]+\\S*")) throw new IOException("Not a version and a link");
            String news = o.optString("news_" + language);
            // Line breaks are awkward to type in the console: "\n" written as two characters counts too.
            return new UpdateCheck(version, (news.isEmpty() ? o.optString("news") : news).replace("\\n", "\n").trim(), link);
        } catch (JSONException e) { throw new IOException(e); }
    }

    /** Whether `other` is later than `mine`, number by number: 0.6.10 is after 0.6.9, and "0.6.1-beta" is 0.6.1. */
    static boolean later(String other, String mine) {
        int[] a = numbers(other), b = numbers(mine);
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return a[i] > b[i];
        return false;
    }
    private static int[] numbers(String version) {
        int[] n = new int[4];
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d{1,6}(?:\\.\\d{1,6}){0,3}").matcher(version);
        if (m.find()) { String[] p = m.group().split("\\."); for (int i = 0; i < p.length; i++) n[i] = Integer.parseInt(p[i]); }
        return n;
    }
}
