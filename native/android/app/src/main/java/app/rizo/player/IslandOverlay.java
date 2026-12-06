package app.rizo.player;

import android.Manifest;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.media.audiofx.Visualizer;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.view.animation.PathInterpolator;
import java.util.List;

/**
 * La isla de Rizo sobre la cámara cuando la app está en segundo plano o cerrada:
 * portada a un lado, ondas al otro y el progreso alrededor de la portada.
 * Al tocarla se agranda con los controles; al tocar la portada o el título se abre Rizo.
 */
final class IslandOverlay implements RizoPlayer.Listener {

    static final String PREFS = "rizo";

    static boolean enabled(Context c) {
        return c.getSharedPreferences(PREFS, 0).getBoolean("island", true);
    }

    static boolean permitted(Context c) {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(c);
    }

    /** MainActivity guarda aquí el rectángulo exacto de la cámara (en píxeles de pantalla). */
    static void saveCutout(Context c, Rect r) {
        SharedPreferences.Editor e = c.getSharedPreferences(PREFS, 0).edit();
        if (r == null) e.remove("cut");
        else e.putString("cut", r.left + "," + r.top + "," + r.right + "," + r.bottom);
        e.apply();
    }

    private final Context ctx;
    private final RizoPlayer player;
    private final WindowManager wm;
    private IslandView view;
    private WindowManager.LayoutParams lp;
    private Visualizer vis;
    private float level = 0f;
    private float density;

    IslandOverlay(Context c, RizoPlayer p) {
        ctx = c;
        player = p;
        wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
        density = c.getResources().getDisplayMetrics().density;
        p.addListener(this);
    }

    void release() {
        player.removeListener(this);
        hide();
    }

    @Override
    public void onPlayerChanged(String type) {
        update();
    }

    /** Se muestra solo con la app fuera de la pantalla y una canción cargada. */
    void update() {
        boolean show = !RizoPlayer.appVisible && player.active() && enabled(ctx) && permitted(ctx);
        if (show) show();
        else hide();
        if (view != null) {
            view.syncVis();
            view.invalidate();
        }
    }

    // ---------- geometría ----------

    private Rect cutout() {
        Rect best = null;
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                WindowMetrics m = wm.getCurrentWindowMetrics();
                DisplayCutout dc = m.getWindowInsets().getDisplayCutout();
                if (dc != null) {
                    List<Rect> rs = dc.getBoundingRects();
                    for (Rect r : rs) if (best == null || r.top < best.top) best = r;
                }
            } catch (Exception ignored) {}
        }
        if (best == null) {
            String s = ctx.getSharedPreferences(PREFS, 0).getString("cut", null);
            if (s != null) {
                try {
                    String[] a = s.split(",");
                    best = new Rect(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]));
                } catch (Exception ignored) {}
            }
        }
        // Solo sirve un recorte arriba (en horizontal o sin cámara visible, la isla va arriba al centro)
        if (best != null && best.top > 80 * density) best = null;
        return best;
    }

    private int screenW() {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        return dm.widthPixels;
    }

    // ---------- ventana ----------

    @SuppressLint("ClickableViewAccessibility")
    private void show() {
        if (view != null) return;
        view = new IslandView(ctx);
        int type = Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE;
        lp = new WindowManager.LayoutParams(
            10,
            10,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE |
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN |
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS |
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH |
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        );
        lp.gravity = Gravity.TOP | Gravity.START;
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        view.layoutCompact();
        try {
            wm.addView(view, lp);
            view.enter();
        } catch (Exception e) {
            view = null;
            return;
        }
        startVisualizer();
    }

    private void hide() {
        stopVisualizer();
        if (view == null) return;
        try {
            wm.removeViewImmediate(view);
        } catch (Exception ignored) {}
        view = null;
    }

    // ---------- nivel del sonido (si hay permiso de micrófono; si no, ondas suaves) ----------

    private void startVisualizer() {
        if (vis != null) return;
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return;
        try {
            vis = new Visualizer(player.sessionId);
            vis.setCaptureSize(Visualizer.getCaptureSizeRange()[0]);
            vis.setDataCaptureListener(
                new Visualizer.OnDataCaptureListener() {
                    @Override
                    public void onWaveFormDataCapture(Visualizer v, byte[] w, int rate) {
                        double s = 0;
                        for (byte b : w) {
                            double x = ((b & 0xFF) - 128) / 128.0;
                            s += x * x;
                        }
                        float rms = (float) Math.sqrt(s / Math.max(1, w.length));
                        level = level * 0.6f + Math.min(1f, rms * 3.2f) * 0.4f;
                    }

                    @Override
                    public void onFftDataCapture(Visualizer v, byte[] f, int rate) {}
                },
                Math.min(Visualizer.getMaxCaptureRate(), 20000),
                true,
                false
            );
            vis.setEnabled(true);
        } catch (Throwable e) {
            vis = null;
        }
    }

    private void stopVisualizer() {
        if (vis == null) return;
        try {
            vis.setEnabled(false);
            vis.release();
        } catch (Throwable ignored) {}
        vis = null;
    }

    // ---------- la isla ----------

    private final class IslandView extends View {

        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint wave = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringBg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint artP = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint title = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sub = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint btn = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rf = new RectF();
        private final Matrix mx = new Matrix();

        // geometría compacta
        private int cx, cy, camW, camH, compactW, compactH, compactX, compactY;
        private boolean circle;
        // geometría grande
        private int bigW, bigH, bigX;
        private float open = 0f; // 0 = compacta, 1 = grande
        private ValueAnimator anim;
        private float t = 0f;
        private long lastFrame = 0;
        private float lv = 0f;
        private final Runnable collapse = () -> setOpen(false);
        private final RectF bPrev = new RectF(), bPlay = new RectF(), bNext = new RectF(), bOpen = new RectF();

        IslandView(Context c) {
            super(c);
            bg.setColor(Color.BLACK);
            wave.setStyle(Paint.Style.STROKE);
            wave.setStrokeCap(Paint.Cap.ROUND);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeCap(Paint.Cap.ROUND);
            ringBg.setStyle(Paint.Style.STROKE);
            ringBg.setColor(0x33FFFFFF);
            title.setColor(Color.WHITE);
            title.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            title.setTextSize(15 * density);
            sub.setColor(0xB3FFFFFF);
            sub.setTextSize(13 * density);
            btn.setColor(Color.WHITE);
            bar.setStrokeCap(Paint.Cap.ROUND);
            bar.setStyle(Paint.Style.STROKE);
            computeGeometry();
        }

        private float dp(float v) {
            return v * density;
        }

        void computeGeometry() {
            Rect r = cutout();
            int sw = screenW();
            if (r != null && r.width() > 0 && r.height() > 0) {
                cx = r.centerX();
                cy = r.centerY();
                camW = r.width();
                camH = r.height();
            } else {
                cx = sw / 2;
                cy = (int) dp(18);
                camW = (int) dp(10);
                camH = (int) dp(10);
            }
            circle = Math.abs(camW - camH) < dp(8);
            compactH = (int) Math.max(camH + dp(10), dp(32));
            int side = (int) (compactH * 1.55f);
            compactW = camW + side * 2;
            compactX = cx - compactW / 2;
            compactY = Math.max(0, cy - compactH / 2);
            bigW = (int) Math.min(sw - dp(20), dp(420));
            bigH = (int) (compactH + dp(138));
            bigX = (sw - bigW) / 2;
        }

        void layoutCompact() {
            lp.x = compactX;
            lp.y = compactY;
            lp.width = compactW;
            lp.height = compactH;
        }

        private void relayout() {
            float e = open;
            lp.x = Math.round(compactX + (bigX - compactX) * e);
            lp.y = compactY;
            lp.width = Math.round(compactW + (bigW - compactW) * e);
            lp.height = Math.round(compactH + (bigH - compactH) * e);
            try {
                wm.updateViewLayout(this, lp);
            } catch (Exception ignored) {}
        }

        void enter() {
            setScaleX(0.6f);
            setAlpha(0f);
            animate().scaleX(1f).alpha(1f).setDuration(420).setInterpolator(new PathInterpolator(0.3f, 1.35f, 0.5f, 1f)).start();
            syncVis();
        }

        void syncVis() {
            postInvalidateOnAnimation();
        }

        void setOpen(boolean o) {
            removeCallbacks(collapse);
            if (o) postDelayed(collapse, 6000);
            float to = o ? 1f : 0f;
            if (anim != null) anim.cancel();
            anim = ValueAnimator.ofFloat(open, to);
            anim.setDuration(o ? 420 : 300);
            anim.setInterpolator(o ? new PathInterpolator(0.3f, 1.25f, 0.5f, 1f) : new PathInterpolator(0.4f, 0f, 0.2f, 1f));
            anim.addUpdateListener(a -> {
                open = (float) a.getAnimatedValue();
                relayout();
                invalidate();
            });
            anim.start();
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (ev.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                if (open > 0.5f) setOpen(false);
                return false;
            }
            if (ev.getActionMasked() != MotionEvent.ACTION_UP) return true;
            float x = ev.getX(), y = ev.getY();
            if (open < 0.5f) {
                setOpen(true);
                return true;
            }
            removeCallbacks(collapse);
            postDelayed(collapse, 6000);
            if (bPlay.contains(x, y)) player.toggle();
            else if (bNext.contains(x, y)) player.next(false);
            else if (bPrev.contains(x, y)) player.prev();
            else if (bOpen.contains(x, y)) openApp();
            else setOpen(false);
            return true;
        }

        private void openApp() {
            Intent i = new Intent(ctx, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            try {
                ctx.startActivity(i);
            } catch (Exception ignored) {}
        }

        @Override
        protected void onDraw(Canvas c) {
            long now = System.nanoTime();
            float dt = lastFrame == 0 ? 0.016f : Math.min(0.05f, (now - lastFrame) / 1e9f);
            lastFrame = now;
            boolean playing = player.isPlaying();
            float target = playing ? (vis != null ? level : 0.45f + 0.25f * (float) Math.sin(t * 1.7f) * (float) Math.sin(t * 0.63f)) : 0f;
            lv += (target - lv) * Math.min(1f, dt * 8f);
            t += dt * (playing ? 2.2f + lv * 2.5f : 0.6f);

            float w = getWidth(), h = getHeight();
            float rad = compactH / 2f + (dp(30) - compactH / 2f) * open;
            rf.set(0, 0, w, h);
            c.drawRoundRect(rf, rad, rad, bg);

            int a = player.colA, b = player.colB;
            RizoPlayer.Item it = player.current();
            long pos = player.positionMs(), dur = player.durationMs();
            float prog = dur > 0 ? Math.min(1f, pos / (float) dur) : 0f;

            float ce = 1f - Math.min(1f, open * 1.8f); // contenido compacto se desvanece al abrir
            if (ce > 0.01f) {
                int alpha = (int) (255 * ce);
                // portada con anillo de progreso
                float ar = compactH / 2f - dp(5);
                float acx = compactH / 2f + dp(2), acy = compactH / 2f;
                drawArt(c, acx, acy, ar - dp(2.5f), alpha, true);
                ringBg.setStrokeWidth(dp(2));
                ringBg.setAlpha((int) (0x33 * ce));
                c.drawCircle(acx, acy, ar, ringBg);
                ring.setStrokeWidth(dp(2));
                ring.setShader(new LinearGradient(acx - ar, acy - ar, acx + ar, acy + ar, a, b, Shader.TileMode.CLAMP));
                ring.setAlpha(alpha);
                rf.set(acx - ar, acy - ar, acx + ar, acy + ar);
                c.drawArc(rf, -90, 360 * prog, false, ring);
                // ondas a la derecha de la cámara
                float wx0 = compactW / 2f + camW / 2f + dp(6), wx1 = compactW - compactH / 2f + dp(4);
                drawWaves(c, wx0, wx1, compactH / 2f, compactH * 0.32f, a, b, alpha, dp(2));
            }

            if (open > 0.02f) {
                int alpha = (int) (255 * Math.max(0f, Math.min(1f, (open - 0.35f) / 0.65f)));
                if (alpha > 0) {
                    float pad = dp(16), top = compactH + dp(2);
                    float as = dp(64);
                    float ax = pad + as / 2f, ay = top + as / 2f;
                    drawArt(c, ax, ay, as / 2f, alpha, false);
                    bOpen.set(pad, top, w - pad, top + as);
                    float tx = pad + as + dp(14), tw = w - tx - pad;
                    title.setAlpha(alpha);
                    sub.setAlpha((int) (alpha * 0.7f));
                    String tt = it != null ? it.title : "Rizo", ar = it != null ? it.artist : "";
                    c.drawText(TextUtils.ellipsize(tt, new android.text.TextPaint(title), tw, TextUtils.TruncateAt.END).toString(), tx, top + dp(24), title);
                    c.drawText(TextUtils.ellipsize(ar, new android.text.TextPaint(sub), tw, TextUtils.TruncateAt.END).toString(), tx, top + dp(44), sub);
                    drawWaves(c, tx, w - pad, top + dp(58), dp(6), a, b, alpha, dp(1.6f));
                    // progreso
                    float py = top + as + dp(16);
                    bar.setStrokeWidth(dp(4));
                    bar.setShader(null);
                    bar.setColor(0x33FFFFFF);
                    bar.setAlpha((int) (0x33 * alpha / 255f));
                    c.drawLine(pad, py, w - pad, py, bar);
                    bar.setShader(new LinearGradient(pad, 0, w - pad, 0, a, b, Shader.TileMode.CLAMP));
                    bar.setAlpha(alpha);
                    if (prog > 0) c.drawLine(pad, py, pad + (w - 2 * pad) * prog, py, bar);
                    // botones
                    float by = py + dp(32), bs = dp(22);
                    btn.setAlpha(alpha);
                    float mid = w / 2f, gap = dp(72);
                    bPrev.set(mid - gap - dp(28), by - dp(28), mid - gap + dp(28), by + dp(28));
                    bPlay.set(mid - dp(30), by - dp(30), mid + dp(30), by + dp(30));
                    bNext.set(mid + gap - dp(28), by - dp(28), mid + gap + dp(28), by + dp(28));
                    drawPrev(c, mid - gap, by, bs * 0.8f);
                    if (player.isPlaying()) drawPause(c, mid, by, bs);
                    else drawPlay(c, mid, by, bs);
                    drawNext(c, mid + gap, by, bs * 0.8f);
                }
            }
            if (getParent() == null) return;
            if (playing || lv > 0.01f || (anim != null && anim.isRunning())) postInvalidateOnAnimation();
            else postInvalidateDelayed(1000);
        }

        private void drawArt(Canvas c, float x, float y, float r, int alpha, boolean round) {
            Bitmap bm = player.art;
            if (bm == null) {
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                p.setShader(new LinearGradient(x - r, y - r, x + r, y + r, player.colA, player.colB, Shader.TileMode.CLAMP));
                p.setAlpha(alpha);
                if (round) c.drawCircle(x, y, r, p);
                else {
                    rf.set(x - r, y - r, x + r, y + r);
                    c.drawRoundRect(rf, dp(12), dp(12), p);
                }
                return;
            }
            BitmapShader sh = new BitmapShader(bm, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            float s = 2 * r / Math.min(bm.getWidth(), bm.getHeight());
            mx.reset();
            mx.setScale(s, s);
            mx.postTranslate(x - bm.getWidth() * s / 2f, y - bm.getHeight() * s / 2f);
            sh.setLocalMatrix(mx);
            artP.setShader(sh);
            artP.setAlpha(alpha);
            if (round) c.drawCircle(x, y, r, artP);
            else {
                rf.set(x - r, y - r, x + r, y + r);
                c.drawRoundRect(rf, dp(12), dp(12), artP);
            }
        }

        private void drawWaves(Canvas c, float x0, float x1, float yc, float amp, int a, int b, int alpha, float sw) {
            if (x1 - x0 < dp(8)) return;
            wave.setStrokeWidth(sw);
            wave.setShader(new LinearGradient(x0, 0, x1, 0, a, b, Shader.TileMode.CLAMP));
            for (int k = 0; k < 3; k++) {
                path.reset();
                float ph = t * (1.6f + k * 0.45f) + k * 1.9f;
                float A = amp * (0.25f + lv * (1.0f - k * 0.22f));
                int n = 28;
                for (int i = 0; i <= n; i++) {
                    float u = i / (float) n;
                    float env = (float) Math.sin(Math.PI * u);
                    float y = yc + (float) Math.sin(u * Math.PI * (2.2f + k * 0.7f) + ph) * A * env;
                    float x = x0 + (x1 - x0) * u;
                    if (i == 0) path.moveTo(x, y);
                    else path.lineTo(x, y);
                }
                wave.setAlpha((int) (alpha * (k == 0 ? 1f : k == 1 ? 0.6f : 0.35f)));
                c.drawPath(path, wave);
            }
        }

        private void drawPlay(Canvas c, float x, float y, float s) {
            path.reset();
            path.moveTo(x - s * 0.4f, y - s * 0.6f);
            path.lineTo(x + s * 0.6f, y);
            path.lineTo(x - s * 0.4f, y + s * 0.6f);
            path.close();
            c.drawPath(path, btn);
        }

        private void drawPause(Canvas c, float x, float y, float s) {
            float bw = s * 0.3f, bh = s * 0.6f;
            rf.set(x - s * 0.45f, y - bh, x - s * 0.45f + bw, y + bh);
            c.drawRoundRect(rf, dp(2), dp(2), btn);
            rf.set(x + s * 0.15f, y - bh, x + s * 0.15f + bw, y + bh);
            c.drawRoundRect(rf, dp(2), dp(2), btn);
        }

        private void drawNext(Canvas c, float x, float y, float s) {
            path.reset();
            path.moveTo(x - s * 0.6f, y - s * 0.6f);
            path.lineTo(x + s * 0.3f, y);
            path.lineTo(x - s * 0.6f, y + s * 0.6f);
            path.close();
            c.drawPath(path, btn);
            rf.set(x + s * 0.35f, y - s * 0.6f, x + s * 0.6f, y + s * 0.6f);
            c.drawRect(rf, btn);
        }

        private void drawPrev(Canvas c, float x, float y, float s) {
            path.reset();
            path.moveTo(x + s * 0.6f, y - s * 0.6f);
            path.lineTo(x - s * 0.3f, y);
            path.lineTo(x + s * 0.6f, y + s * 0.6f);
            path.close();
            c.drawPath(path, btn);
            rf.set(x - s * 0.6f, y - s * 0.6f, x - s * 0.35f, y + s * 0.6f);
            c.drawRect(rf, btn);
        }
    }
}
