package app.rizo.player;

import android.content.Context;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Copia de la biblioteca que la app le pasa al lado nativo, para que Android Auto (y el
 * asistente de voz) puedan explorar Favoritas, Recientes, Artistas, listas y todas las canciones
 * aunque la app esté cerrada. Se guarda en un archivo privado de la app.
 */
final class RizoLibrary {

    static final class Lib {
        final Map<String, RizoPlayer.Item> songs = new LinkedHashMap<>();
        final List<String> favs = new ArrayList<>();
        final List<String> recent = new ArrayList<>();
        final List<String> listNames = new ArrayList<>();
        final List<List<String>> lists = new ArrayList<>();
        final Map<String, String> album = new LinkedHashMap<>();
    }

    private static Lib cache;
    private static long cacheStamp = -1;

    private static File file(Context c) {
        return new File(c.getFilesDir(), "biblioteca_auto.json");
    }

    static void save(Context c, String json) {
        try (FileOutputStream o = new FileOutputStream(file(c))) {
            o.write(json.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
        cache = null;
    }

    static synchronized Lib get(Context c) {
        File f = file(c);
        long st = f.exists() ? f.lastModified() : 0;
        if (cache != null && st == cacheStamp) return cache;
        Lib L = new Lib();
        try {
            byte[] b = new byte[(int) f.length()];
            try (FileInputStream in = new FileInputStream(f)) {
                int n = 0;
                while (n < b.length) {
                    int r = in.read(b, n, b.length - n);
                    if (r < 0) break;
                    n += r;
                }
            }
            JSONObject o = new JSONObject(new String(b, StandardCharsets.UTF_8));
            JSONArray s = o.optJSONArray("songs");
            if (s != null) for (int i = 0; i < s.length(); i++) {
                JSONObject x = s.getJSONObject(i);
                RizoPlayer.Item it = RizoPlayer.itemFrom(x);
                if (it == null) continue;
                L.songs.put(it.k, it);
                L.album.put(it.k, x.optString("album", ""));
            }
            strs(o.optJSONArray("favs"), L.favs);
            strs(o.optJSONArray("recent"), L.recent);
            JSONArray ls = o.optJSONArray("lists");
            if (ls != null) for (int i = 0; i < ls.length(); i++) {
                JSONObject x = ls.getJSONObject(i);
                List<String> ks = new ArrayList<>();
                strs(x.optJSONArray("ks"), ks);
                if (ks.isEmpty()) continue;
                L.listNames.add(x.optString("name", "Lista"));
                L.lists.add(ks);
            }
        } catch (Exception ignored) {}
        cache = L;
        cacheStamp = st;
        return L;
    }

    private static void strs(JSONArray a, List<String> out) {
        if (a == null) return;
        for (int i = 0; i < a.length(); i++) {
            String v = a.optString(i, null);
            if (v != null) out.add(v);
        }
    }

    /** Canciones de una lista de claves (solo las que siguen en la biblioteca). */
    static List<RizoPlayer.Item> items(Lib L, List<String> ks) {
        List<RizoPlayer.Item> out = new ArrayList<>();
        for (String k : ks) {
            RizoPlayer.Item it = L.songs.get(k);
            if (it != null) out.add(it);
        }
        return out;
    }

    static String artistOf(RizoPlayer.Item it) {
        String a = it.artist == null ? "" : it.artist;
        int dot = a.indexOf(" ·");
        if (dot >= 0) a = a.substring(0, dot);
        String[] p = a.split("\\s*(,|&| feat\\.?| ft\\.?)\\s*");
        String r = p.length > 0 ? p[0].trim() : "";
        return r.isEmpty() ? "Desconocido" : r;
    }
}
