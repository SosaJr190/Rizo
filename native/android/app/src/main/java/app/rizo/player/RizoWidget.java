package app.rizo.player;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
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
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.SizeF;
import android.view.View;
import android.widget.RemoteViews;
import java.util.HashMap;
import java.util.Map;

/**
 * Widgets de Rizo para la pantalla de inicio, en los tamaños clásicos (1×1, 2×1, 2×2, 4×1, 4×2 y 4×4).
 * Al ponerlo se elige el estilo: claro, oscuro o transparente. Los tres llevan las ondas de Rizo:
 * una animación vectorial que dibuja el propio lanzador, así que se mueve fluida sin gastar batería.
 * Si el widget se agranda o se achica, el diseño cambia solo al que mejor quepa.
 */
public abstract class RizoWidget extends AppWidgetProvider {

    static final String ACT_PREV = "app.rizo.player.W_PREV";
    static final String ACT_TOGGLE = "app.rizo.player.W_TOGGLE";
    static final String ACT_NEXT = "app.rizo.player.W_NEXT";

    static final int CLARO = 0, OSCURO = 1, TRANSPARENTE = 2;
    static final String[] THEME_NAMES = { "claro", "oscuro", "transparente" };

    // un proveedor por tamaño: así cada tamaño aparece por separado en la lista de widgets
    public static class S11 extends RizoWidget {}
    public static class S21 extends RizoWidget {}
    public static class S22 extends RizoWidget {}
    public static class S41 extends RizoWidget {}
    public static class S42 extends RizoWidget {}
    public static class S44 extends RizoWidget {}

    private static final Class<?>[] KINDS = { S11.class, S21.class, S22.class, S41.class, S42.class, S44.class };

    // diseños por tamaño, del más chico al más grande: ancho y alto mínimos en dp
    private static final String[] SIZES = { "s11", "s21", "s41", "s22", "s42", "s44" };
    private static final float[][] MIN = { { 0, 0 }, { 105, 0 }, { 210, 0 }, { 105, 108 }, { 210, 108 }, { 210, 245 } };

    private static int layout(Context c, int theme, String size) {
        return c.getResources().getIdentifier("w_" + THEME_NAMES[theme] + "_" + size, "layout", c.getPackageName());
    }

    // ---------- estilo de cada widget ----------

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("rizo_widgets", Context.MODE_PRIVATE);
    }

    static int themeOf(Context c, int id) {
        return prefs(c).getInt("t" + id, OSCURO);
    }

    static void setTheme(Context c, int id, int theme) {
        prefs(c).edit().putInt("t" + id, theme).apply();
    }

    // ---------- lo que está sonando (lo pone MediaService) ----------

    private static boolean active = false;
    private static String title = "Rizo";
    private static String artist = "Toca para empezar";
    private static Bitmap art;
    private static Bitmap artSrc;
    private static boolean playing = false;
    private static long position = 0, duration = 0, stamp = 0;
    static final int BRAND_A = 0xFF3D5AFE, BRAND_B = 0xFF22D3EE;
    private static int colA = BRAND_A, colB = BRAND_B;

    private static final Handler h = new Handler(Looper.getMainLooper());
    private static Context appCtx;

    static void push(Context c, String t, String a, Bitmap bm, boolean isPlaying, long pos, long dur) {
        RizoPlayer p = RizoPlayer.peek();
        int ca = p != null && p.active() ? p.colA : BRAND_A, cb = p != null && p.active() ? p.colB : BRAND_B;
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
        // sin música, el widget vuelve al azul eléctrico de Rizo
        colA = BRAND_A;
        colB = BRAND_B;
        h.removeCallbacks(ticker);
        updateAll(c);
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    // ---------- dibujar ----------

    private static int[] allIds(Context c, AppWidgetManager m) {
        java.util.ArrayList<Integer> out = new java.util.ArrayList<>();
        for (Class<?> k : KINDS) {
            try {
                for (int id : m.getAppWidgetIds(new ComponentName(c, k))) out.add(id);
            } catch (Exception ignored) {}
        }
        int[] r = new int[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i);
        return r;
    }

    static void updateAll(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        for (int id : allIds(c, m)) update(c, m, id);
    }

    static void update(Context c, AppWidgetManager m, int id) {
        try {
            m.updateAppWidget(id, views(c, m, id, false));
        } catch (Exception ignored) {}
    }

    /** Android 12+: un diseño por tamaño y el sistema usa el que quepa. Antes: se elige aquí. */
    private static RemoteViews views(Context c, AppWidgetManager m, int id, boolean progressOnly) {
        int theme = themeOf(c, id);
        if (Build.VERSION.SDK_INT >= 31) {
            Map<SizeF, RemoteViews> map = new HashMap<>();
            for (int i = 0; i < SIZES.length; i++) map.put(new SizeF(Math.max(1, MIN[i][0]), Math.max(1, MIN[i][1])), build(c, theme, SIZES[i], progressOnly));
            return new RemoteViews(map);
        }
        Bundle o = m.getAppWidgetOptions(id);
        float wdp = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250), hdp = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 110);
        String size = SIZES[0];
        for (int i = 0; i < SIZES.length; i++) if (wdp >= MIN[i][0] && hdp >= MIN[i][1]) size = SIZES[i];
        return build(c, theme, size, progressOnly);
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
        for (int id : allIds(c, m)) {
            try {
                m.partiallyUpdateAppWidget(id, views(c, m, id, true));
            } catch (Exception e) {
                update(c, m, id);
            }
        }
    }

    private static final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (appCtx == null || !playing) return;
            updateProgress(appCtx);
            h.postDelayed(this, 3000);
        }
    };

    private static void tick(Context c) {
        appCtx = c.getApplicationContext();
        h.removeCallbacks(ticker);
        if (playing) h.postDelayed(ticker, 3000);
    }

    static RemoteViews build(Context c, int theme, String size, boolean progressOnly) {
        RemoteViews v = new RemoteViews(c.getPackageName(), layout(c, theme, size));
        v.setProgressBar(R.id.w_prog, 1000, prog(), false);
        if (progressOnly) return v;
        v.setTextViewText(R.id.w_title, title);
        v.setTextViewText(R.id.w_artist, artist.isEmpty() ? " " : artist);
        v.setImageViewBitmap(R.id.w_cover, cover());
        v.setImageViewResource(R.id.w_pp, playing ? R.drawable.ic_rz_pause : R.drawable.ic_rz_play);

        int accent = theme == CLARO ? deepen(colA) : colA;
        v.setInt(R.id.w_dot, "setColorFilter", accent);
        int wc = theme == CLARO ? deepen(colA) : light(colA);
        if (Build.VERSION.SDK_INT >= 31) {
            v.setColorStateList(R.id.w_prog, "setProgressTintList", ColorStateList.valueOf(theme == TRANSPARENTE ? Color.WHITE : wc));
            v.setColorStateList(R.id.w_waves, "setIndeterminateTintList", ColorStateList.valueOf(wc));
        }
        // sonando: ondas en movimiento; en pausa: ondas quietas y bajitas
        v.setViewVisibility(R.id.w_waves, playing ? View.VISIBLE : View.GONE);
        v.setViewVisibility(R.id.w_still, playing ? View.GONE : View.VISIBLE);
        v.setInt(R.id.w_still, "setColorFilter", wc);

        PendingIntent open = PendingIntent.getActivity(c, 40,
            new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        v.setOnClickPendingIntent(R.id.w_open, open);
        v.setOnClickPendingIntent(R.id.w_cover, open);
        if (active) {
            v.setOnClickPendingIntent(R.id.w_prev, act(c, ACT_PREV, 41));
            v.setOnClickPendingIntent(R.id.w_play, act(c, ACT_TOGGLE, 42));
            v.setOnClickPendingIntent(R.id.w_next, act(c, ACT_NEXT, 43));
        } else {
            // sin nada cargado, cualquier botón abre Rizo
            v.setOnClickPendingIntent(R.id.w_prev, open);
            v.setOnClickPendingIntent(R.id.w_play, open);
            v.setOnClickPendingIntent(R.id.w_next, open);
        }
        return v;
    }

    private static PendingIntent act(Context c, String a, int code) {
        Intent i = new Intent(c, S42.class).setAction(a);
        return PendingIntent.getBroadcast(c, code, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Portada cuadrada con esquinas redondeadas; sin portada, el degradado de la canción. */
    private static Bitmap cover() {
        if (art != null) return art;
        int s = 300;
        float r = 40f;
        Bitmap out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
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
            w.setStrokeWidth(16f);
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

    /** Un tono más profundo para que se lea sobre el fondo blanco. */
    static int deepen(int col) {
        float[] hsv = new float[3];
        Color.colorToHSV(col, hsv);
        hsv[2] = Math.min(hsv[2], 0.68f);
        hsv[1] = Math.max(hsv[1], 0.45f);
        return Color.HSVToColor(hsv);
    }

    /** Un tono claro de la portada para las ondas sobre fondo oscuro o el fondo de pantalla. */
    static int light(int col) {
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
        for (int id : ids) update(c, m, id);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle o) {
        update(c, m, id); // se agrandó o se achicó
    }

    @Override
    public void onDeleted(Context c, int[] ids) {
        SharedPreferences.Editor e = prefs(c).edit();
        for (int id : ids) e.remove("t" + id);
        e.apply();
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
