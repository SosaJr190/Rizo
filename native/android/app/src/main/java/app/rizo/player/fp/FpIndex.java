package app.rizo.player.fp;

import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.LongBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Índice de huellas guardado en el teléfono: varios "tramos" ordenados (un archivo por cada tanda de canciones).
 * Cada entrada es un long:  hash (32 bits) | canción (16 bits) | tiempo (16 bits).
 * Buscar es una búsqueda binaria por hash en cada tramo; los archivos se leen mapeados en memoria, sin cargarlos.
 */
public final class FpIndex {
    public static final class Match {
        public int song;          // número de canción en el índice
        public int score;         // parejas que coinciden en el mismo punto de la canción
        public int second;        // puntaje de la segunda mejor canción
        public double atSec;      // en qué segundo de la canción empieza lo que se escuchó
        public boolean confident;
        @Override public String toString() { return "song=" + song + " score=" + score + " second=" + second + " at=" + Math.round(atSec) + "s" + (confident ? " OK" : ""); }
    }

    /** Mínimo de coincidencias y ventaja sobre la segunda canción para darla por buena. */
    public static int MIN_SCORE = 15;
    public static double MIN_RATIO = 2.0;

    private final List<LongBuffer> segs = new ArrayList<>();
    private final List<RandomAccessFile> files = new ArrayList<>();
    private final ArrayList<long[]> mem = new ArrayList<>();

    /** Entrada del índice para una canción. */
    public static long[] entries(long[] prints, int song) {
        long[] e = new long[prints.length];
        for (int i = 0; i < prints.length; i++) {
            long hash = prints[i] >>> 32, t = prints[i] & 0xFFFF;
            e[i] = (hash << 32) | ((long) (song & 0xFFFF) << 16) | t;
        }
        return e;
    }

    /** Escribe un tramo ordenado. */
    public static void writeSegment(File f, long[] entries, int n) throws IOException {
        long[] a = Arrays.copyOf(entries, n);
        Arrays.sort(a);
        File tmp = new File(f.getPath() + ".tmp");
        try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tmp), 1 << 16))) {
            for (long v : a) o.writeLong(v);
        }
        if (!tmp.renameTo(f)) throw new IOException("no se pudo guardar " + f);
    }

    public void openSegment(File f) throws IOException {
        RandomAccessFile r = new RandomAccessFile(f, "r");
        MappedByteBuffer m = r.getChannel().map(FileChannel.MapMode.READ_ONLY, 0, r.length());
        files.add(r);
        segs.add(m.asLongBuffer());
    }

    /** Para pruebas: un tramo en memoria. */
    public void addMemory(long[] entries) { long[] a = entries.clone(); Arrays.sort(a); mem.add(a); }

    public void close() { for (RandomAccessFile r : files) try { r.close(); } catch (IOException ignored) {} files.clear(); segs.clear(); mem.clear(); }

    public long size() { long n = 0; for (LongBuffer b : segs) n += b.limit(); for (long[] a : mem) n += a.length; return n; }

    private static int lower(LongBuffer b, long key) { int lo = 0, hi = b.limit(); while (lo < hi) { int m = (lo + hi) >>> 1; if (b.get(m) < key) lo = m + 1; else hi = m; } return lo; }
    private static int lower(long[] b, long key) { int lo = 0, hi = b.length; while (lo < hi) { int m = (lo + hi) >>> 1; if (b[m] < key) lo = m + 1; else hi = m; } return lo; }

    /**
     * Busca lo que se escuchó. prints = huella de la grabación (densidad QUERY). skip = canciones borradas.
     */
    public Match match(long[] prints, boolean[] skip) {
        HashMap<Long, int[]> votes = new HashMap<>();
        for (long q : prints) {
            long hash = q >>> 32; int tq = (int) (q & 0xFFFFFFFFL);
            long from = hash << 32, to = (hash + 1) << 32;
            for (LongBuffer b : segs) {
                for (int i = lower(b, from); i < b.limit(); i++) { long v = b.get(i); if (v >= to) break; vote(votes, v, tq, skip); }
            }
            for (long[] b : mem) {
                for (int i = lower(b, from); i < b.length; i++) { long v = b[i]; if (v >= to) break; vote(votes, v, tq, skip); }
            }
        }
        // mejor punto de cada canción (sumando ±1 unidad de tiempo, por si el pico cayó en la ventana de al lado)
        HashMap<Integer, int[]> best = new HashMap<>(); // canción → {puntaje, desfase}
        for (Map.Entry<Long, int[]> e : votes.entrySet()) {
            long k = e.getKey(); int song = (int) (k >>> 20), off = (int) (k & 0xFFFFF) - (1 << 19);
            int c = e.getValue()[0];
            int[] l = votes.get(key(song, off - 1)), r = votes.get(key(song, off + 1));
            int s = c + (l != null ? l[0] : 0) + (r != null ? r[0] : 0);
            int[] cur = best.get(song);
            if (cur == null || s > cur[0]) best.put(song, new int[] { s, off });
        }
        Match m = new Match(); m.song = -1;
        for (Map.Entry<Integer, int[]> e : best.entrySet()) {
            int s = e.getValue()[0];
            if (s > m.score) { m.second = m.score; m.score = s; m.song = e.getKey(); m.atSec = Math.max(0, e.getValue()[1]) * RizoPrint.frameSec(); }
            else if (s > m.second) m.second = s;
        }
        m.confident = m.song >= 0 && m.score >= MIN_SCORE && m.score >= MIN_RATIO * Math.max(1, m.second);
        return m;
    }

    private static long key(int song, int off) { return ((long) song << 20) | ((off + (1 << 19)) & 0xFFFFF); }

    private static void vote(HashMap<Long, int[]> votes, long v, int tq, boolean[] skip) {
        int song = (int) ((v >>> 16) & 0xFFFF), tdb = (int) (v & 0xFFFF);
        if (skip != null && song < skip.length && skip[song]) return;
        long k = key(song, tdb - tq);
        int[] c = votes.get(k);
        if (c == null) votes.put(k, new int[] { 1 }); else c[0]++;
    }
}
