package app.rizo.player;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;

/**
 * Widgets de Rizo para la pantalla de inicio: claro, oscuro y transparente.
 * El transparente lleva las ondas de la antigua isla: es una animación vectorial que dibuja
 * el propio lanzador, así que se mueve fluida sin que Rizo tenga que mandar cuadro por cuadro.
 */
public abstract class RizoWidget extends AppWidgetProvider {

    static final String ACT_PREV = "app.rizo.player.W_PREV";
    static final String ACT_TOGGLE = "app.rizo.player.W_TOGGLE";
    static final String ACT_NEXT = "app.rizo.player.W_NEXT";

    static final int CLARO = 0, OSCURO = 1, TRANSPARENTE = 2;

    public static class Claro extends RizoWidget {
        @Override
        int theme() {
            return CLARO;
        }
    }

    public static class Oscuro extends RizoWidget {
        @Override
        int theme() {
            return OSCURO;
        }
    }

    public static class Transparente extends RizoWidget {
        @Override
        int theme() {
            return TRANSPARENTE;
        }
    }

    abstract int theme();

    private static final Class<?>[] KINDS = { Claro.class, Oscuro.class, Transparente.class };
    private static final int[] LAYOUTS = { R.layout.widget_claro, R.layout.widget_oscuro, R.layout.widget_transparente };

    // ---------- lo que está sonando (lo pone MediaService) ----------

    private static boolean active = false;
    private static String title = "Rizo";
    private static String artist = "Toca para empezar";
    private static Bitmap art;
    private static Bitmap artSrc;
    private static boolean playing = false;
    private static long position = 0, duration = 0, stamp = 0;
    private static int colA = 0xFF3D5AFE, colB = 0xFF22D3EE;

    private static final Handler h = new Handler(Looper.getMainLooper());
    private static Context appCtx;

    static void push(Context c, String t, String a, Bitmap bm, boolean isPlaying, long pos, long dur) {
        RizoPlayer p = RizoPlayer.peek();
        int ca = p != null ? p.colA : 0xFF3D5AFE, cb = p != null ? p.colB : 0xFF22D3EE;
        boolean changed = !active || isPlaying != playing || !eq(t, title) || !eq(a, artist) || bm != artSrc || ca != colA || cb != colB;
        active = true;
        title = t == null || t.isEmpty() ? "Rizo" : t;
        artist = a == null ? "" : a;
        playing = isPlaying;
        position = pos;
        duration = dur;
        stamp = SystemClock.elapsedRealtime();
        colA = ca;
        colB = cb;
        if (bm != artSrc) {
            artSrc = bm;
            art = null;
        }
        if (changed) updateAll(c);
        else updateProgress(c);
        tick(c);
    }

    static void idle(Context c) {
        active = false;
        playing = false;
        title = "Rizo";
        artist = "Toca para empezar";
        artSrc = null;
        art = null;
        position = duration = 0;
        h.removeCallbacks(ticker);
        updateAll(c);
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    // ---------- dibujar ----------

    private static int[] ids(Context c, AppWidgetManager m, Class<?> k) {
        try {
            return m.getAppWidgetIds(new ComponentName(c, k));
        } catch (Exception e) {
            return new int[0];
        }
    }

    static void updateAll(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        for (int t = 0; t < KINDS.length; t++) {
            int[] ids = ids(c, m, KINDS[t]);
            if (ids.length == 0) continue;
            try {
                m.updateAppWidget(ids, build(c, t));
            } catch (Exception ignored) {}
        }
    }

    private static long posNow() {
        RizoPlayer p = RizoPlayer.peek();
        if (p != null && p.active()) return p.positionMs();
        return position + (playing ? SystemClock.elapsedRealtime() - stamp : 0);
    }

    private static long durNow() {
        RizoPlayer p = RizoPlayer.peek();
        if (p != null && p.active() && p.durationMs() > 0) return p.durationMs();
        return duration;
    }

    private static int prog() {
        long d = durNow();
        return d > 0 ? (int) Math.max(0, Math.min(1000, posNow() * 1000 / d)) : 0;
    }

    /** Solo la barra de progreso: sin portada, para que sea ligerito. */
    private static void updateProgress(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int pr = prog();
        for (int t = 0; t < KINDS.length; t++) {
            int[] ids = ids(c, m, KINDS[t]);
            if (ids.length == 0) continue;
            RemoteViews v = new RemoteViews(c.getPackageName(), LAYOUTS[t]);
            v.setProgressBar(R.id.w_prog, 1000, pr, false);
            try {
                m.partiallyUpdateAppWidget(ids, v);
            } catch (Exception ignored) {}
        }
    }

    private static final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (appCtx == null || !playing) return;
            updateProgress(appCtx);
            h.postDelayed(this, 2000);
        }
    };

    private static void tick(Context c) {
        appCtx = c.getApplicationContext();
        h.removeCallbacks(ticker);
        if (playing) h.postDelayed(ticker, 2000);
    }

    private static RemoteViews build(Context c, int theme) {
        RemoteViews v = new RemoteViews(c.getPackageName(), LAYOUTS[theme]);
        v.setTextViewText(R.id.w_title, title);
        v.setTextViewText(R.id.w_artist, artist.isEmpty() ? " " : artist);
        v.setImageViewBitmap(R.id.w_cover, cover(c));
        v.setImageViewResource(R.id.w_pp, playing ? R.drawable.ic_rz_pause : R.drawable.ic_rz_play);
        v.setProgressBar(R.id.w_prog, 1000, prog(), false);

        int accent = theme == CLARO ? deepen(colA) : colA;
        v.setInt(R.id.w_dot, "setColorFilter", accent);
        if (Build.VERSION.SDK_INT >= 31) {
            v.setColorStateList(R.id.w_prog, "setProgressTintList", ColorStateList.valueOf(theme == TRANSPARENTE ? Color.WHITE : accent));
        }

        if (theme == TRANSPARENTE) {
            // sonando: ondas en movimiento; en pausa: ondas quietas y bajitas
            v.setViewVisibility(R.id.w_waves, playing ? View.VISIBLE : View.GONE);
            v.setViewVisibility(R.id.w_still, playing ? View.GONE : View.VISIBLE);
            int wc = light(colA);
            if (Build.VERSION.SDK_INT >= 31) v.setColorStateList(R.id.w_waves, "setIndeterminateTintList", ColorStateList.valueOf(wc));
            v.setInt(R.id.w_still, "setColorFilter", wc);
        }

        PendingIntent open = PendingIntent.getActivity(c, 40,
            new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        v.setOnClickPendingIntent(R.id.w_open, open);
        if (active) {
            v.setOnClickPendingIntent(R.id.w_prev, act(c, theme, ACT_PREV, 41));
            v.setOnClickPendingIntent(R.id.w_play, act(c, theme, ACT_TOGGLE, 42));
            v.setOnClickPendingIntent(R.id.w_next, act(c, theme, ACT_NEXT, 43));
        } else {
            // sin nada cargado, cualquier botón abre Rizo
            v.setOnClickPendingIntent(R.id.w_prev, open);
            v.setOnClickPendingIntent(R.id.w_play, open);
            v.setOnClickPendingIntent(R.id.w_next, open);
        }
        return v;
    }

    private static PendingIntent act(Context c, int theme, String a, int code) {
        Intent i = new Intent(c, KINDS[theme]).setAction(a);
        return PendingIntent.getBroadcast(c, code + theme * 10, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Portada cuadrada con esquinas redondeadas; sin portada, el degradado de la canción. */
    private static Bitmap cover(Context c) {
        if (art != null) return art;
        int s = 168;
        float r = 26f;
        Bitmap out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        RectF rf = new RectF(0, 0, s, s);
        if (artSrc != null && !artSrc.isRecycled()) {
            BitmapShader sh = new BitmapShader(artSrc, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            float k = (float) s / Math.min(artSrc.getWidth(), artSrc.getHeight());
            Matrix mx = new Matrix();
            mx.setScale(k, k);
            mx.postTranslate((s - artSrc.getWidth() * k) / 2f, (s - artSrc.getHeight() * k) / 2f);
            sh.setLocalMatrix(mx);
            p.setShader(sh);
            cv.drawRoundRect(rf, r, r, p);
        } else {
            p.setShader(new LinearGradient(0, 0, s, s, colA, colB, Shader.TileMode.CLAMP));
            cv.drawRoundRect(rf, r, r, p);
            // la onda de Rizo
            Paint w = new Paint(Paint.ANTI_ALIAS_FLAG);
            w.setStyle(Paint.Style.STROKE);
            w.setStrokeWidth(9f);
            w.setStrokeCap(Paint.Cap.ROUND);
            w.setColor(Color.WHITE);
            android.graphics.Path path = new android.graphics.Path();
            for (int i = 0; i <= 40; i++) {
                float u = i / 40f, x = s * (0.2f + 0.6f * u);
                float y = s / 2f + (float) Math.sin(u * Math.PI * 2) * s * 0.11f;
                if (i == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
            cv.drawPath(path, w);
        }
        art = out;
        return out;
    }

    /** Un tono más profundo para que el botón se lea sobre el fondo blanco. */
    private static int deepen(int col) {
        float[] hsv = new float[3];
        Color.colorToHSV(col, hsv);
        hsv[2] = Math.min(hsv[2], 0.72f);
        hsv[1] = Math.max(hsv[1], 0.45f);
        return Color.HSVToColor(hsv);
    }

    /** Un tono claro de la portada para las ondas sobre el fondo de pantalla. */
    private static int light(int col) {
        float[] hsv = new float[3];
        Color.colorToHSV(col, hsv);
        hsv[1] = Math.min(hsv[1], 0.45f);
        hsv[2] = 1f;
        return Color.HSVToColor(hsv);
    }

    // ---------- sistema ----------

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        RizoPlayer p = RizoPlayer.peek();
        if (active && (p == null || (!p.active() && !MediaService.running))) active = false;
        try {
            m.updateAppWidget(ids, build(c, theme()));
        } catch (Exception ignored) {}
    }

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (ACT_PREV.equals(a) || ACT_TOGGLE.equals(a) || ACT_NEXT.equals(a)) {
            RizoPlayer p = RizoPlayer.peek();
            if (p != null && p.active()) {
                if (ACT_PREV.equals(a)) p.prev();
                else if (ACT_NEXT.equals(a)) p.next(false);
                else p.toggle();
            } else if (MediaService.running) {
                String sa = ACT_PREV.equals(a) ? MediaService.ACTION_PREV : ACT_NEXT.equals(a) ? MediaService.ACTION_NEXT : MediaService.ACTION_TOGGLE;
                try {
                    c.startService(new Intent(c, MediaService.class).setAction(sa));
                } catch (Exception e) {
                    idle(c);
                }
            } else {
                // Android cerró Rizo: el widget vuelve a "Toca para empezar" y el siguiente toque abre la app
                idle(c);
            }
            return;
        }
        super.onReceive(c, i);
    }
}
