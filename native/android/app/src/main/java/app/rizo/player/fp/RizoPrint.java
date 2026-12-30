package app.rizo.player.fp;

/**
 * Huella de audio de Rizo (sin servicios de terceros).
 *
 * Técnica de "constelación": el audio a 8 kHz se pasa a un espectrograma, se buscan los puntos más fuertes
 * (picos) y cada pico se une con algunos picos que vienen justo después. Cada pareja se guarda como un número:
 * frecuencia del primero, distancia en frecuencia y distancia en tiempo. Esos números casi no cambian con ruido,
 * eco o el micrófono del teléfono, así que sirven para encontrar la canción.
 *
 * Java puro (sin Android) para poder probarlo en una computadora.
 */
public final class RizoPrint {
    public static final int RATE = 8000;       // muestras por segundo
    public static final int N = 1024;          // tamaño de la ventana (128 ms)
    public static final int HOP = 256;         // paso entre ventanas (32 ms): una "unidad de tiempo" de la huella
    static final int FMIN = 10, FMAX = 480;    // ~80 Hz … ~3750 Hz
    static final int PT = 6, PF = 10;          // vecindario de un pico: ±6 ventanas (~0.2 s), ±10 bandas (~80 Hz)
    static final int DT_MAX = 63, DF_MAX = 100;// zona de búsqueda de parejas: hasta ~2 s después, ±100 bandas

    /** Cuántos picos por segundo y cuántas parejas por pico: menos para la biblioteca (ocupa poco), más al escuchar. */
    public static final class Density {
        final int peaksPerSec, fanout;
        public Density(int peaksPerSec, int fanout) { this.peaksPerSec = peaksPerSec; this.fanout = fanout; }
    }
    public static final Density LIBRARY = new Density(20, 5);
    public static final Density QUERY = new Density(40, 10);

    private static final float[] WIN = new float[N];
    private static final float[] COS = new float[N / 2], SIN = new float[N / 2];
    private static final int[] REV = new int[N];
    static {
        for (int i = 0; i < N; i++) WIN[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / N));
        for (int i = 0; i < N / 2; i++) { COS[i] = (float) Math.cos(2 * Math.PI * i / N); SIN[i] = (float) -Math.sin(2 * Math.PI * i / N); }
        int bits = Integer.numberOfTrailingZeros(N);
        for (int i = 0; i < N; i++) REV[i] = Integer.reverse(i) >>> (32 - bits);
    }

    /** FFT real in situ (re, im de tamaño N); al terminar re/im tienen el espectro. */
    private static void fft(float[] re, float[] im) {
        for (int i = 0; i < N; i++) { int j = REV[i]; if (j > i) { float t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; } }
        for (int len = 2; len <= N; len <<= 1) {
            int half = len >> 1, step = N / len;
            for (int i = 0; i < N; i += len) {
                for (int k = 0; k < half; k++) {
                    float wr = COS[k * step], wi = SIN[k * step];
                    int a = i + k, b = a + half;
                    float xr = re[b] * wr - im[b] * wi, xi = re[b] * wi + im[b] * wr;
                    re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi;
                }
            }
        }
    }

    /**
     * Pasa audio de cualquier frecuencia de muestreo a 8 kHz poco a poco (sin tener la canción entera en memoria):
     * filtro paso bajo de 4.º orden en ~3.6 kHz y luego interpolación lineal.
     */
    public static final class Down8k {
        private final double ratio;
        private final double[] c1, c2;
        private double s11, s12, s21, s22, pos;
        private float prev;
        private long idx = -1;
        private float[] out;
        private int n;
        private final int max;

        /** maxSec: lo que se guarda como máximo (lo demás se ignora). */
        public Down8k(int inRate, int maxSec) {
            ratio = inRate / (double) RATE;
            double fc = Math.min(3600, inRate * 0.45);
            c1 = biquad(fc, inRate, 0.5412);
            c2 = biquad(fc, inRate, 1.3066);
            max = (int) Math.min(Integer.MAX_VALUE - 8, (long) maxSec * RATE);
            out = new float[Math.min(max, RATE * 30)];
        }

        private static double[] biquad(double fc, double fs, double q) {
            double w = 2 * Math.PI * fc / fs, cw = Math.cos(w), al = Math.sin(w) / (2 * q), a0 = 1 + al;
            return new double[] { (1 - cw) / 2 / a0, (1 - cw) / a0, (1 - cw) / 2 / a0, -2 * cw / a0, (1 - al) / a0 };
        }

        public boolean full() { return n >= max; }

        public void feed(float x) {
            double y = c1[0] * x + s11; s11 = c1[1] * x - c1[3] * y + s12; s12 = c1[2] * x - c1[4] * y;
            double z = c2[0] * y + s21; s21 = c2[1] * y - c2[3] * z + s22; s22 = c2[2] * y - c2[4] * z;
            float cur = (float) z;
            idx++;
            while (pos <= idx && n < max) {
                double f = pos - (idx - 1);
                float v = prev + (cur - prev) * (float) f;
                if (n == out.length) out = java.util.Arrays.copyOf(out, (int) Math.min(max, out.length * 2L));
                out[n++] = v;
                pos += ratio;
            }
            prev = cur;
        }

        public float[] result() { return java.util.Arrays.copyOf(out, n); }
        public int length() { return n; }
    }

    /** Lo mismo de una sola vez, para audio corto (lo que se escuchó por el micrófono). */
    public static float[] resample(float[] in, int len, int inRate) {
        if (len <= 0) return new float[0];
        Down8k d = new Down8k(inRate, len / Math.max(1, inRate) + 2);
        for (int i = 0; i < len; i++) d.feed(in[i]);
        return d.result();
    }

    public static float[] fromPcm16(short[] pcm, int len) {
        float[] f = new float[len];
        for (int i = 0; i < len; i++) f[i] = pcm[i] / 32768f;
        return f;
    }

    /** Espectrograma en decibeles de las bandas FMIN..FMAX, una fila por ventana. */
    static float[][] spectrogram(float[] x) {
        int frames = x.length < N ? 0 : 1 + (x.length - N) / HOP;
        int nb = FMAX - FMIN;
        float[][] S = new float[frames][nb];
        float[] re = new float[N], im = new float[N];
        for (int t = 0; t < frames; t++) {
            int o = t * HOP;
            for (int i = 0; i < N; i++) { re[i] = x[o + i] * WIN[i]; im[i] = 0; }
            fft(re, im);
            float[] row = S[t];
            for (int k = 0; k < nb; k++) { int b = k + FMIN; float p = re[b] * re[b] + im[b] * im[b]; row[k] = (float) (10 * Math.log10(p + 1e-10)); }
        }
        return S;
    }

    /** Picos: el punto más fuerte de su vecindario y bastante por encima del nivel de su ventana. */
    static int[][] peaks(float[][] S, Density d) {
        int T = S.length; if (T == 0) return new int[0][];
        int nb = S[0].length;
        // máximo en frecuencia (ventana ±PF) por fila
        float[][] fm = new float[T][nb];
        float[] mean = new float[T];
        for (int t = 0; t < T; t++) {
            float[] r = S[t], m = fm[t]; double s = 0;
            for (int k = 0; k < nb; k++) s += r[k];
            mean[t] = (float) (s / nb);
            int[] dq = new int[nb]; int h = 0, tl = 0, k2 = 0;
            for (int k = 0; k < nb + PF; k++) {
                if (k < nb) { while (tl > h && r[dq[tl - 1]] <= r[k]) tl--; dq[tl++] = k; }
                int c = k - PF;
                if (c >= 0) { while (dq[h] < c - PF) h++; m[c] = r[dq[h]]; }
            }
        }
        // candidatos: iguales al máximo de su vecindario en tiempo y frecuencia
        java.util.ArrayList<int[]> cand = new java.util.ArrayList<>();
        java.util.ArrayList<Float> score = new java.util.ArrayList<>();
        for (int t = 0; t < T; t++) {
            float[] r = S[t];
            for (int k = 0; k < nb; k++) {
                float v = r[k];
                if (v < fm[t][k] || v < mean[t] + 8f) continue;
                boolean ok = true;
                for (int u = Math.max(0, t - PT); u <= Math.min(T - 1, t + PT) && ok; u++) {
                    if (u == t) continue;
                    if (fm[u][k] > v) ok = false;
                }
                if (ok) { cand.add(new int[] { t, k + FMIN }); score.add(v - mean[t]); }
            }
        }
        // por cada segundo se quedan sólo los más fuertes
        int perBucket = Math.max(1, d.peaksPerSec);
        int framesPerSec = RATE / HOP; // ~31
        int buckets = T / framesPerSec + 1;
        java.util.List<java.util.List<Integer>> byB = new java.util.ArrayList<>();
        for (int b = 0; b < buckets; b++) byB.add(new java.util.ArrayList<>());
        for (int i = 0; i < cand.size(); i++) byB.get(cand.get(i)[0] / framesPerSec).add(i);
        java.util.ArrayList<int[]> out = new java.util.ArrayList<>();
        for (java.util.List<Integer> l : byB) {
            l.sort((a, b) -> Float.compare(score.get(b), score.get(a)));
            for (int i = 0; i < Math.min(perBucket, l.size()); i++) out.add(cand.get(l.get(i)));
        }
        out.sort((a, b) -> a[0] != b[0] ? a[0] - b[0] : a[1] - b[1]);
        return out.toArray(new int[0][]);
    }

    /** Picos de toda la canción, por trozos de ~60 s (así un teléfono sencillo no se queda sin memoria). */
    static int[][] peaksChunked(float[] x, Density d) {
        final int fps = RATE / HOP, chunkF = fps * 60, margin = PT + 1;
        int totalF = x.length < N ? 0 : 1 + (x.length - N) / HOP;
        java.util.ArrayList<int[]> all = new java.util.ArrayList<>();
        for (int f0 = 0; f0 < totalF; f0 += chunkF) {
            int a = Math.max(0, f0 - margin), b = Math.min(totalF, f0 + chunkF + margin);
            int s0 = a * HOP, s1 = Math.min(x.length, (b - 1) * HOP + N);
            float[] part = java.util.Arrays.copyOfRange(x, s0, s1);
            for (int[] p : peaks(spectrogram(part), d)) {
                int t = p[0] + a;
                if (t >= f0 && t < Math.min(totalF, f0 + chunkF)) all.add(new int[] { t, p[1] });
            }
        }
        return all.toArray(new int[0][]);
    }

    /** Huella: lista de (hash << 32 | tiempo) a partir de audio a 8 kHz. */
    public static long[] prints(float[] x8k, Density d) {
        int[][] P = peaksChunked(x8k, d);
        long[] out = new long[P.length * d.fanout];
        int n = 0;
        for (int i = 0; i < P.length; i++) {
            int t1 = P[i][0], f1 = P[i][1], c = 0;
            for (int j = i + 1; j < P.length && c < d.fanout; j++) {
                int dt = P[j][0] - t1;
                if (dt < 1) continue;
                if (dt > DT_MAX) break;
                int df = P[j][1] - f1;
                if (df < -DF_MAX || df > DF_MAX) continue;
                int hash = (f1 << 14) | ((df + 128) << 6) | dt; // 9 + 8 + 6 bits
                out[n++] = ((long) hash << 32) | (t1 & 0xFFFFFFFFL);
                c++;
            }
        }
        return java.util.Arrays.copyOf(out, n);
    }

    /** Segundos que representa una unidad de tiempo de la huella. */
    public static double frameSec() { return HOP / (double) RATE; }
}
