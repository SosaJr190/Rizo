package app.rizo.player.fp;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.os.Process;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;

/**
 * Reconocimiento propio de Rizo: guarda la huella de cada canción del teléfono y busca ahí lo que escucha el micrófono.
 * Todo pasa dentro del teléfono: sin internet, sin cuentas y sin límite de búsquedas.
 *
 * Archivos (en la memoria privada de la app, carpeta "huellas"):
 *   canciones.json  → lista de canciones (el número de cada una es su posición)
 *   tramo-N.bin     → huellas ordenadas de una tanda de canciones
 */
public final class LocalId {
    private static LocalId inst;

    public static synchronized LocalId get(Context c) {
        if (inst == null) inst = new LocalId(c.getApplicationContext());
        return inst;
    }

    private final Context ctx;
    private final File dir;
    private final JSONArray songs;             // {id, size, title, artist, album, done|fail|gone}
    private final HashMap<Long, Integer> byMs = new HashMap<>();
    private int segCount;
    private FpIndex index;                      // se abre al buscar y se vuelve a abrir cuando hay tramos nuevos
    private int indexSegs = -1;
    private Thread worker;
    private volatile boolean hold;              // pausa mientras se escucha por el micrófono
    private volatile int total, pending;
    private volatile String now = "";

    // tanda en memoria (se guarda como un tramo al llenarse o al terminar)
    private static final int BATCH = 1 << 19;  // 512 mil huellas = 4 MB
    private long[] batch = new long[BATCH];
    private int batchN;
    private final HashSet<Integer> batchSongs = new HashSet<>();
    private long lastFlush = System.currentTimeMillis();

    private LocalId(Context c) {
        ctx = c;
        dir = new File(c.getFilesDir(), "huellas");
        dir.mkdirs();
        JSONArray s;
        try {
            s = new JSONArray(read(new File(dir, "canciones.json")));
        } catch (Exception e) {
            s = new JSONArray();
        }
        songs = s;
        for (int i = 0; i < songs.length(); i++) {
            JSONObject o = songs.optJSONObject(i);
            if (o != null) byMs.put(o.optLong("id"), i);
        }
        while (new File(dir, "tramo-" + segCount + ".bin").exists()) segCount++;
        // canciones a medias de una sesión anterior (la app se cerró antes de guardar su tramo)
        for (int i = 0; i < songs.length(); i++) {
            JSONObject o = songs.optJSONObject(i);
            if (o != null && o.optInt("seg", -1) >= segCount) { o.remove("done"); o.remove("seg"); }
        }
    }

    // ---------- estado ----------

    public synchronized JSONObject status() {
        JSONObject r = new JSONObject();
        int done = 0, fail = 0;
        for (int i = 0; i < songs.length(); i++) {
            JSONObject o = songs.optJSONObject(i);
            if (o == null || o.optBoolean("gone")) continue;
            if (o.optBoolean("done")) done++;
            else if (o.optBoolean("fail")) fail++;
        }
        long bytes = 0;
        for (int i = 0; i < segCount; i++) bytes += new File(dir, "tramo-" + i + ".bin").length();
        try {
            r.put("done", done);
            r.put("failed", fail);
            r.put("total", Math.max(total, done + fail));
            r.put("pending", pending);
            r.put("running", worker != null);
            r.put("bytes", bytes);
            r.put("now", now);
        } catch (Exception ignored) {}
        return r;
    }

    public void hold(boolean on) { hold = on; }

    // ---------- preparar las huellas (en segundo plano) ----------

    /** Empieza (o sigue) a preparar las huellas de las canciones nuevas. Se puede llamar las veces que sea. */
    public synchronized void kick() {
        if (worker != null) return;
        worker = new Thread(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            try {
                build();
            } catch (Throwable ignored) {
            } finally {
                synchronized (LocalId.this) { worker = null; now = ""; }
            }
        }, "rizo-huellas");
        worker.start();
    }

    private Uri collection() {
        return Build.VERSION.SDK_INT >= 29 ? MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) : MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
    }

    private void build() throws Exception {
        String[] proj = { MediaStore.Audio.Media._ID, MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM };
        String sel = MediaStore.Audio.Media.IS_MUSIC + " != 0 AND " + MediaStore.Audio.Media.DURATION + " >= 15000";
        ContentResolver cr = ctx.getContentResolver();
        java.util.ArrayList<long[]> todo = new java.util.ArrayList<>();
        HashSet<Long> present = new HashSet<>();
        try (Cursor c = cr.query(collection(), proj, sel, null, MediaStore.Audio.Media.DATE_ADDED + " DESC")) {
            if (c == null) return;
            synchronized (this) {
                while (c.moveToNext()) {
                    long id = c.getLong(0), size = c.getLong(1);
                    present.add(id);
                    Integer at = byMs.get(id);
                    JSONObject o = at != null ? songs.optJSONObject(at) : null;
                    if (o != null && o.optLong("size") == size && (o.optBoolean("done") || o.optBoolean("fail"))) {
                        if (o.optBoolean("gone")) o.remove("gone");
                        continue;
                    }
                    if (o == null) {
                        if (songs.length() >= 65000) continue; // límite del formato
                        o = new JSONObject();
                        byMs.put(id, songs.length());
                        songs.put(o);
                    } else if (o.optBoolean("done")) {
                        // el archivo cambió: la huella vieja ya no sirve, se le da un número nuevo
                        o.put("gone", true);
                        o = new JSONObject();
                        byMs.put(id, songs.length());
                        songs.put(o);
                    }
                    o.put("id", id).put("size", size).put("title", nz(c.getString(2))).put("artist", nz(c.getString(3))).put("album", nz(c.getString(4)));
                    o.remove("fail");
                    o.remove("gone");
                    todo.add(new long[] { id, byMs.get(id) });
                }
                // canciones borradas del teléfono: se dejan de lado al buscar
                for (int i = 0; i < songs.length(); i++) {
                    JSONObject o = songs.optJSONObject(i);
                    if (o != null && !present.contains(o.optLong("id")) && !o.optBoolean("gone")) o.put("gone", true);
                }
                total = present.size();
                pending = todo.size();
                saveCatalog();
            }
        }
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        for (long[] t : todo) {
            while (hold || (pm != null && pm.isPowerSaveMode())) Thread.sleep(1500); // con ahorro de batería espera
            JSONObject o;
            synchronized (this) { o = songs.optJSONObject((int) t[1]); now = o != null ? o.optString("title") : ""; }
            long[] pr = null;
            try {
                float[] x = decode(ContentUris.withAppendedId(collection(), t[0]));
                if (x != null && x.length > RizoPrint.RATE * 10) pr = RizoPrint.prints(x, RizoPrint.LIBRARY);
            } catch (Throwable e) {
                pr = null;
            }
            synchronized (this) {
                if (o == null) continue;
                if (pr == null || pr.length == 0) {
                    o.put("fail", true);
                } else {
                    long[] e = FpIndex.entries(pr, (int) t[1]);
                    // se guarda al llenarse la tanda, o cada 3 minutos para poder reconocer pronto lo ya preparado
                    if (batchN + e.length > BATCH || (batchN > 0 && System.currentTimeMillis() - lastFlush > 180_000)) flush();
                    int n = Math.min(e.length, BATCH);
                    System.arraycopy(e, 0, batch, batchN, n);
                    batchN += n;
                    batchSongs.add((int) t[1]);
                    o.put("done", true).put("seg", segCount);
                }
                pending--;
            }
        }
        synchronized (this) {
            flush();
            saveCatalog();
        }
    }

    /** Guarda la tanda como un tramo nuevo. */
    private void flush() throws Exception {
        if (batchN > 0) {
            FpIndex.writeSegment(new File(dir, "tramo-" + segCount + ".bin"), batch, batchN);
            segCount++;
        }
        batchN = 0;
        batchSongs.clear();
        lastFlush = System.currentTimeMillis();
        saveCatalog();
    }

    private void saveCatalog() throws Exception {
        File f = new File(dir, "canciones.json"), tmp = new File(dir, "canciones.json.tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(songs.toString().getBytes(StandardCharsets.UTF_8)); }
        if (!tmp.renameTo(f)) throw new java.io.IOException("canciones.json");
    }

    /** Decodifica la canción a 8 kHz mono, por partes (máximo 30 minutos). */
    private float[] decode(Uri uri) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec dec = null;
        try {
            ex.setDataSource(ctx, uri, null);
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) { track = i; fmt = f; break; }
            }
            if (track < 0) return null;
            ex.selectTrack(track);
            dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            dec.configure(fmt, null, null, 0);
            dec.start();
            int rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE), ch = Math.max(1, fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
            boolean flt = false;
            RizoPrint.Down8k d = new RizoPrint.Down8k(rate, 30 * 60);
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            boolean inDone = false;
            long started = System.currentTimeMillis();
            while (!d.full()) {
                if (System.currentTimeMillis() - started > 120_000) break; // un archivo raro no detiene todo
                if (!inDone) {
                    int ii = dec.dequeueInputBuffer(10_000);
                    if (ii >= 0) {
                        ByteBuffer b = dec.getInputBuffer(ii);
                        int n = b != null ? ex.readSampleData(b, 0) : -1;
                        if (n < 0) { dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true; }
                        else { dec.queueInputBuffer(ii, 0, n, ex.getSampleTime(), 0); ex.advance(); }
                    }
                }
                int oi = dec.dequeueOutputBuffer(bi, 10_000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = dec.getOutputFormat();
                    int nr = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    ch = Math.max(1, of.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
                    flt = Build.VERSION.SDK_INT >= 24 && of.containsKey(MediaFormat.KEY_PCM_ENCODING) && of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT;
                    if (nr != rate && d.length() == 0) { rate = nr; d = new RizoPrint.Down8k(rate, 30 * 60); }
                } else if (oi >= 0) {
                    ByteBuffer b = dec.getOutputBuffer(oi);
                    if (b != null && bi.size > 0) {
                        b.position(bi.offset).limit(bi.offset + bi.size);
                        b.order(ByteOrder.nativeOrder());
                        if (flt) {
                            java.nio.FloatBuffer fb = b.asFloatBuffer();
                            int frames = fb.remaining() / ch;
                            for (int i = 0; i < frames; i++) { float s = 0; for (int k = 0; k < ch; k++) s += fb.get(); d.feed(s / ch); }
                        } else {
                            java.nio.ShortBuffer sb = b.asShortBuffer();
                            int frames = sb.remaining() / ch;
                            for (int i = 0; i < frames; i++) { int s = 0; for (int k = 0; k < ch; k++) s += sb.get(); d.feed(s / (32768f * ch)); }
                        }
                    }
                    dec.releaseOutputBuffer(oi, false);
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
            }
            return d.result();
        } finally {
            if (dec != null) try { dec.stop(); dec.release(); } catch (Exception ignored) {}
            ex.release();
        }
    }

    // ---------- buscar ----------

    /**
     * Busca lo que se escuchó (16 bits, mono, a la frecuencia rate). Devuelve la canción o null.
     * Tarda unas décimas de segundo; llamar fuera del hilo principal.
     */
    public synchronized JSONObject match(short[] pcm, int len, int rate) {
        if (len < rate * 3) return null;
        try {
            if (index == null || indexSegs != segCount) {
                if (index != null) index.close();
                index = new FpIndex();
                for (int i = 0; i < segCount; i++) index.openSegment(new File(dir, "tramo-" + i + ".bin"));
                indexSegs = segCount;
            }
            if (index.size() == 0) return null;
            boolean[] skip = new boolean[songs.length()];
            for (int i = 0; i < skip.length; i++) { JSONObject o = songs.optJSONObject(i); skip[i] = o == null || o.optBoolean("gone"); }
            float[] x = RizoPrint.resample(RizoPrint.fromPcm16(pcm, len), len, rate);
            FpIndex.Match m = index.match(RizoPrint.prints(x, RizoPrint.QUERY), skip);
            if (!m.confident) return null;
            JSONObject o = songs.optJSONObject(m.song);
            if (o == null) return null;
            return new JSONObject().put("msid", o.optLong("id")).put("title", o.optString("title")).put("artist", o.optString("artist"))
                .put("album", o.optString("album")).put("score", m.score).put("second", m.second).put("at", Math.round(m.atSec));
        } catch (Exception e) {
            return null;
        }
    }

    /** Lo que encontró, con la forma de una respuesta de Shazam (así lo muestran igual la notificación y la app). */
    public static JSONObject asShazam(JSONObject r) {
        try {
            JSONObject t = new JSONObject().put("title", r.optString("title")).put("subtitle", r.optString("artist"));
            return new JSONObject().put("track", t).put("matches", new JSONArray().put(new JSONObject())).put("rizo", r);
        } catch (Exception e) {
            return null;
        }
    }

    private static String nz(String s) { return s == null || "<unknown>".equals(s) ? "" : s; }

    private static String read(File f) throws Exception {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return new String(o.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
