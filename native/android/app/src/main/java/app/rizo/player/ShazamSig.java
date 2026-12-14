package app.rizo.player;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * Huella de audio compatible con Shazam (el algoritmo abierto de SongRec / ShazamIO).
 * Es la misma que calcula la app en JavaScript, pero aquí sirve para reconocer desde el panel
 * rápido sin abrir Rizo. Entrada: audio mono a 16 kHz en enteros de 16 bits.
 */
final class ShazamSig {
    final String uri;
    final int samplems;

    private ShazamSig(String uri, int samplems) {
        this.uri = uri;
        this.samplems = samplems;
    }

    private static final int N = 2048, BINS = 1025, RB = 256, MAXS = 12 * 16000;
    private static final double[] WIN = new double[N];
    private static final int[] REV = new int[N];
    private static final double[] CS = new double[N / 2], SN = new double[N / 2];

    static {
        for (int n = 0; n < N; n++) WIN[n] = 0.5 - 0.5 * Math.cos(2 * Math.PI * (n + 1) / (N + 1));
        for (int i = 0, j = 0; i < N; i++) {
            REV[i] = j;
            int b = N >> 1;
            while ((j & b) != 0) {
                j ^= b;
                b >>= 1;
            }
            j |= b;
        }
        for (int i = 0; i < N / 2; i++) {
            CS[i] = Math.cos(-2 * Math.PI * i / N);
            SN[i] = Math.sin(-2 * Math.PI * i / N);
        }
    }

    private static int md(int a, int n) {
        return ((a % n) + n) % n;
    }

    private static double lg(double x) {
        return Math.log(Math.max(1.0 / 64, x)) * 1477.3 + 6144;
    }

    static ShazamSig compute(short[] pcm, int len) {
        final double[] re = new double[N], im = new double[N], ring = new double[N], ex = new double[N];
        double[][] ffts = new double[RB][], spread = new double[RB][];
        for (int i = 0; i < RB; i++) {
            ffts[i] = new double[BINS];
            spread[i] = new double[BINS];
        }
        int rpos = 0, fpos = 0, spos = 0, sn = 0, processed = 0;
        final int[] NB1 = { -10, -7, -4, -3, 1, 2, 5, 8 };
        final int[] NB2 = { -53, -45, 165, 172, 179, 186, 193, 200, 214, 221, 228, 235, 242, 249 };
        List<List<int[]>> bands = new ArrayList<>();
        for (int i = 0; i < 4; i++) bands.add(new ArrayList<>());

        for (int p = 0; p + 128 <= len && processed < MAXS; p += 128) {
            for (int i = 0; i < 128; i++) ring[rpos + i] = pcm[p + i];
            rpos = (rpos + 128) % N;
            processed += 128;
            for (int i = 0; i < N; i++) ex[i] = ring[(rpos + i) % N] * WIN[i];
            // FFT de potencia
            for (int i = 0; i < N; i++) {
                re[REV[i]] = ex[i];
                im[REV[i]] = 0;
            }
            for (int size = 2; size <= N; size <<= 1) {
                int h = size >> 1, st = N / size;
                for (int i = 0; i < N; i += size) {
                    for (int j = 0, k = 0; j < h; j++, k += st) {
                        int a = i + j, b = a + h;
                        double tr = re[b] * CS[k] - im[b] * SN[k], ti = re[b] * SN[k] + im[b] * CS[k];
                        re[b] = re[a] - tr;
                        im[b] = im[a] - ti;
                        re[a] += tr;
                        im[a] += ti;
                    }
                }
            }
            double[] pw = new double[BINS];
            for (int i = 0; i < BINS; i++) pw[i] = Math.max((re[i] * re[i] + im[i] * im[i]) / 131072, 1e-10);
            ffts[fpos] = pw;
            fpos = (fpos + 1) % RB;

            // esparcir picos
            double[] f = ffts[md(fpos - 1, RB)], o = new double[BINS];
            for (int i = 0; i < BINS - 3; i++) o[i] = Math.max(f[i], Math.max(f[i + 1], f[i + 2]));
            for (int i = BINS - 3; i < BINS; i++) o[i] = f[i];
            int i1 = md(spos - 1, RB), i2 = md(spos - 3, RB), i3 = md(spos - 6, RB);
            double[] a1 = spread[i1], a2 = spread[i2], a3 = spread[i3];
            double[] r1 = new double[BINS], r2 = new double[BINS], r3 = new double[BINS];
            for (int i = 0; i < BINS; i++) {
                r1[i] = Math.max(o[i], a1[i]);
                r2[i] = Math.max(r1[i], a2[i]);
                r3[i] = Math.max(r2[i], a3[i]);
            }
            spread[i1] = r1;
            spread[i2] = r2;
            spread[i3] = r3;
            spread[spos] = o;
            spos = (spos + 1) % RB;
            sn++;
            if (sn < 46) continue;

            // reconocer picos
            double[] f46 = ffts[md(fpos - 46, RB)], s49 = spread[md(spos - 49, RB)];
            for (int b = 10; b < 1015; b++) {
                double v = f46[b];
                if (!(v >= 1.0 / 64 && v >= s49[b - 1])) continue;
                double mx = 0;
                for (int d : NB1) mx = Math.max(s49[b + d], mx);
                if (!(v > mx)) continue;
                double mx2 = mx;
                for (int d : NB2) mx2 = Math.max(spread[md(spos + d, RB)][b - 1], mx2);
                if (!(v > mx2)) continue;
                int fftNum = sn - 46;
                double m = lg(v), mb = lg(f46[b - 1]), ma = lg(f46[b + 1]), v1 = m * 2 - mb - ma;
                if (!(v1 > 0)) continue;
                double corr = b * 64 + (ma - mb) * 32 / v1, hz = corr * (16000.0 / 2 / 1024 / 64);
                int band;
                if (hz > 250 && hz < 520) band = 0;
                else if (hz > 520 && hz < 1450) band = 1;
                else if (hz > 1450 && hz < 3500) band = 2;
                else continue;
                bands.get(band).add(new int[] { fftNum, (int) m, (int) corr });
            }
        }

        // mensaje binario
        List<byte[]> parts = new ArrayList<>();
        int clen = 0;
        for (int band = 0; band < 4; band++) {
            List<int[]> pk = bands.get(band);
            if (pk.isEmpty()) continue;
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            int prev = 0;
            for (int[] x : pk) {
                if (x[0] - prev >= 255) {
                    bytes.write(255);
                    u32(bytes, x[0]);
                    prev = x[0];
                }
                bytes.write(x[0] - prev);
                u16(bytes, x[1]);
                u16(bytes, x[2]);
                prev = x[0];
            }
            byte[] bb = bytes.toByteArray();
            int pad = (4 - bb.length % 4) % 4;
            ByteBuffer blk = ByteBuffer.allocate(8 + bb.length + pad).order(ByteOrder.LITTLE_ENDIAN);
            blk.putInt(0x60030040 + band).putInt(bb.length).put(bb);
            parts.add(blk.array());
            clen += blk.capacity();
        }
        ByteBuffer out = ByteBuffer.allocate(48 + 8 + clen).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(0, 0xcafe2580);
        out.putInt(8, clen + 8);
        out.putInt(12, 0x94119c00);
        out.putInt(28, 3 << 27);
        out.putInt(40, (int) (processed + 16000 * 0.24));
        out.putInt(44, (15 << 19) + 0x40000);
        out.putInt(48, 0x40000000);
        out.putInt(52, clen + 8);
        int off = 56;
        byte[] arr = out.array();
        for (byte[] b : parts) {
            System.arraycopy(b, 0, arr, off, b.length);
            off += b.length;
        }
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(arr, 8, arr.length - 8);
        out.putInt(4, (int) crc.getValue());
        String b64 = android.util.Base64.encodeToString(arr, android.util.Base64.NO_WRAP);
        return new ShazamSig("data:audio/vnd.shazam.sig;base64," + b64, (int) (processed / 16000.0 * 1000));
    }

    private static void u32(ByteArrayOutputStream b, int x) {
        b.write(x & 255);
        b.write((x >>> 8) & 255);
        b.write((x >>> 16) & 255);
        b.write((x >>> 24) & 255);
    }

    private static void u16(ByteArrayOutputStream b, int x) {
        b.write(x & 255);
        b.write((x >>> 8) & 255);
    }
}
