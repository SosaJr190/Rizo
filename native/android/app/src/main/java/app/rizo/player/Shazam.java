package app.rizo.player;

import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Consulta al servicio de Shazam (no oficial) con una huella de audio. */
final class Shazam {
    static final class Result {
        int status;
        String body;
    }

    static Result query(String uri, int samplems, String tz) throws Exception {
        HttpURLConnection c = null;
        try {
            java.util.Locale loc = java.util.Locale.getDefault();
            String lang = loc.getLanguage().isEmpty() ? "es" : loc.getLanguage();
            String country = loc.getCountry().isEmpty() ? "US" : loc.getCountry();
            String u = "https://amp.shazam.com/discovery/v5/" + lang + "/" + country + "/iphone/-/tag/" +
                java.util.UUID.randomUUID().toString().toUpperCase() + "/" + java.util.UUID.randomUUID().toString().toUpperCase() +
                "?sync=true&webv3=true&sampling=true&connected=&shazamapiversion=v3&sharehub=true&hubv5minorversion=v5.1&hidelb=true&video=v3";
            org.json.JSONObject sig = new org.json.JSONObject().put("uri", uri).put("samplems", samplems);
            org.json.JSONObject body = new org.json.JSONObject()
                .put("timezone", tz)
                .put("signature", sig)
                .put("timestamp", System.currentTimeMillis())
                .put("context", new org.json.JSONObject())
                .put("geolocation", new org.json.JSONObject());
            c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setDoOutput(true);
            c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Accept", "*/*");
            c.setRequestProperty("Accept-Language", lang);
            c.setRequestProperty("X-Shazam-Platform", "IPHONE");
            c.setRequestProperty("X-Shazam-AppVersion", "14.1.0");
            c.setRequestProperty("User-Agent", "Dalvik/2.1.0 (Linux; U; Android " + Build.VERSION.RELEASE + "; " + Build.MODEL + ")");
            try (OutputStream o = c.getOutputStream()) {
                o.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while (in != null && (n = in.read(buf)) > 0) bo.write(buf, 0, n);
            Result r = new Result();
            r.status = code;
            r.body = bo.toString("UTF-8");
            return r;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
