package app.rizo.player;

import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.media.audiofx.Equalizer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.util.Base64;
import androidx.core.content.ContextCompat;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Reproductor nativo de Rizo. Vive en el proceso de la app (no en la ventana), así que la música
 * sigue sonando aunque se cierre la app. La interfaz web lo maneja como un control remoto.
 * Hace lo mismo que la app web: cola, repetir, aleatorio, saltar silencios y ecualizador.
 * Todo se ejecuta en el hilo principal.
 */
final class RizoPlayer {

    static final class Item {
        String k;
        long id = -1;
        String path;
        String title = "";
        String artist = "";
        double s;
        double e;
    }

    interface Listener {
        void onPlayerChanged(String type);
    }

    private static RizoPlayer inst;

    static RizoPlayer get(Context c) {
        if (inst == null) inst = new RizoPlayer(c.getApplicationContext());
        return inst;
    }

    static RizoPlayer peek() {
        return inst;
    }

    static volatile boolean appVisible = false;

    /** La app avisa si está en pantalla: la isla del notch solo aparece cuando no lo está. */
    static void setAppVisible(boolean v) {
        appVisible = v;
        if (inst != null) inst.h.post(() -> inst.changed("visibility"));
    }

    final Context ctx;
    final Handler h = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new ArrayList<>();
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Random rnd = new Random();

    final List<Item> queue = new ArrayList<>();
    int index = -1;
    int repeat = 0;
    boolean shuffle = false;
    boolean silence = true;

    private MediaPlayer mp;
    private boolean prepared = false;
    private boolean wantPlay = false;
    private long pendingSeek = -1;
    private int errors = 0;
    private float volume = 1f;
    private float headroom = 1f;
    final int sessionId;
    private Equalizer eqz;
    private boolean eqOn = false;
    private double[] eqGains = new double[10];

    private final AudioManager am;
    private AudioFocusRequest focusReq;
    private boolean hasFocus = false;
    private boolean resumeOnGain = false;

    // ---------- estadísticas ("Tu año en Rizo"), temporizador y transiciones suaves ----------
    private long statMs = 0, statTotal = 0, statLast = 0;
    private boolean statCounted = false, statPlay = false;
    private long sleepAt = 0;
    boolean sleepEnd = false;
    boolean fades = true;
    private float fadeK = 1f;

    Bitmap art;
    private String artFor;
    int colA = 0xFF3D5AFE;
    int colB = 0xFF22D3EE;
    private boolean colorsFromWeb = false;

    private RizoPlayer(Context c) {
        ctx = c;
        am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        sessionId = am.generateAudioSessionId();
        watchDevices();
    }

    // ---------- recordar la última cola (para Android Auto, los botones del auto y reanudar) ----------

    static Item itemFrom(org.json.JSONObject o) {
        try {
            Item it = new Item();
            it.k = o.getString("k");
            it.id = o.optLong("id", -1);
            String path = o.optString("path", "");
            it.path = path.isEmpty() ? null : path;
            it.title = o.optString("title", "");
            it.artist = o.optString("artist", "");
            it.s = o.optDouble("s", 0);
            it.e = o.optDouble("e", 0);
            if (it.id < 0 && it.path == null) return null;
            return it;
        } catch (Exception e) {
            return null;
        }
    }

    private static org.json.JSONObject itemJson(Item it) throws org.json.JSONException {
        return new org.json.JSONObject().put("k", it.k).put("id", it.id).put("path", it.path == null ? "" : it.path)
            .put("title", it.title).put("artist", it.artist).put("s", it.s).put("e", it.e);
    }

    private android.content.SharedPreferences last() {
        return ctx.getSharedPreferences("rizo_last", Context.MODE_PRIVATE);
    }

    private void saveQueue() {
        try {
            org.json.JSONArray a = new org.json.JSONArray();
            for (Item it : queue) a.put(itemJson(it));
            last().edit().putString("q", a.toString()).apply();
        } catch (Exception ignored) {}
        savePos();
    }

    void savePos() {
        if (!active()) return;
        last().edit().putInt("i", index).putLong("pos", positionMs()).putInt("rep", repeat).putBoolean("shuf", shuffle).apply();
    }

    /** La última canción que sonó (para la tarjeta "reanudar" del sistema). */
    Item lastItem() {
        if (active()) return current();
        try {
            org.json.JSONArray a = new org.json.JSONArray(last().getString("q", "[]"));
            int i = last().getInt("i", 0);
            if (i >= 0 && i < a.length()) return itemFrom(a.getJSONObject(i));
        } catch (Exception ignored) {}
        return null;
    }

    /** Vuelve a cargar la última cola si el reproductor está vacío (por ejemplo, tras cerrar la app). */
    boolean restore(boolean play) {
        if (active()) {
            if (play) play();
            return true;
        }
        try {
            android.content.SharedPreferences sp = last();
            org.json.JSONArray a = new org.json.JSONArray(sp.getString("q", "[]"));
            List<Item> items = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) {
                Item it = itemFrom(a.getJSONObject(i));
                if (it != null) items.add(it);
            }
            int i = sp.getInt("i", 0);
            if (items.isEmpty()) return false;
            if (i < 0 || i >= items.size()) i = 0;
            repeat = sp.getInt("rep", repeat);
            shuffle = sp.getBoolean("shuf", shuffle);
            queue.clear();
            queue.addAll(items);
            index = i;
            load(sp.getLong("pos", 0) / 1000.0, play);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Cola elegida desde fuera de la app (Android Auto, asistente): la app la adopta al enterarse. */
    void setExternalQueue(List<Item> items, int idx) {
        setQueue(items, idx, 0, true);
        changed("extqueue");
    }

    // ---------- reanudar al conectar audífonos o el auto ----------

    /** true si la música se pausó porque se desconectaron los audífonos / el auto. */
    void setUnplugPaused(boolean v) {
        last().edit().putBoolean("unplug", v).apply();
    }

    static boolean resumeEnabled(Context c) {
        return c.getSharedPreferences("rizo_opts", Context.MODE_PRIVATE).getBoolean("resume", true);
    }

    private boolean devicesReady = false;

    private void watchDevices() {
        if (Build.VERSION.SDK_INT < 23) return;
        am.registerAudioDeviceCallback(new android.media.AudioDeviceCallback() {
            @Override
            public void onAudioDevicesAdded(android.media.AudioDeviceInfo[] added) {
                // la primera llamada solo enumera lo que ya estaba conectado
                if (!devicesReady) {
                    devicesReady = true;
                    return;
                }
                boolean out = false;
                for (android.media.AudioDeviceInfo d : added) {
                    if (!d.isSink()) continue;
                    int t = d.getType();
                    if (t == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET
                        || t == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES || t == android.media.AudioDeviceInfo.TYPE_USB_HEADSET
                        || t == 26 /* BLE_HEADSET */ || t == 27 /* BLE_SPEAKER */) out = true;
                }
                if (!out || isPlaying() || !resumeEnabled(ctx) || !last().getBoolean("unplug", false)) return;
                // espera a que el audio cambie de salida antes de sonar
                h.postDelayed(() -> {
                    if (isPlaying()) return;
                    setUnplugPaused(false);
                    restore(true);
                    changed("resumed");
                }, 1500);
            }
        }, h);
    }

    void addListener(Listener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    void removeListener(Listener l) {
        listeners.remove(l);
    }

    private void changed(String type) {
        for (Listener l : new ArrayList<>(listeners)) {
            try {
                l.onPlayerChanged(type);
            } catch (Exception ignored) {}
        }
    }

    // ---------- estado ----------

    boolean active() {
        return index >= 0 && index < queue.size();
    }

    Item current() {
        return active() ? queue.get(index) : null;
    }

    /** Lo que el usuario quiere: sonando (aunque aún esté cargando) o en pausa. */
    boolean isPlaying() {
        return active() && wantPlay;
    }

    long positionMs() {
        if (pendingSeek >= 0) return pendingSeek;
        if (prepared) {
            try {
                return mp.getCurrentPosition();
            } catch (Exception e) {
                return 0;
            }
        }
        return 0;
    }

    long durationMs() {
        if (prepared) {
            try {
                return Math.max(0, mp.getDuration());
            } catch (Exception e) {
                return 0;
            }
        }
        return 0;
    }

    // ---------- cola ----------

    /** Recibe la cola de la app. Si la canción actual no cambia, sigue sonando sin cortes. */
    void setQueue(List<Item> items, int idx, double posSec, Boolean play) {
        if (items.isEmpty() || idx < 0 || idx >= items.size()) return;
        Item cur = current();
        String newK = items.get(idx).k;
        queue.clear();
        queue.addAll(items);
        saveQueue();
        if (cur != null && cur.k.equals(newK) && mp != null) {
            index = idx;
            if (play != null) {
                if (play) play();
                else pause();
            }
            changed("queue");
            return;
        }
        index = idx;
        load(posSec, play != null && play);
    }

    void jump(int idx, double posSec, boolean play) {
        if (idx < 0 || idx >= queue.size()) return;
        index = idx;
        load(posSec, play);
    }

    void setTrim(String k, double s, double e) {
        for (Item it : queue) {
            if (it.k.equals(k)) {
                it.s = s;
                it.e = e;
            }
        }
    }

    void setMeta(String k, String title, String artist, String artData, String a, String b) {
        Item it = current();
        if (it == null || !it.k.equals(k)) return;
        if (title != null) it.title = title;
        if (artist != null) it.artist = artist;
        if (artData != null) {
            Bitmap bm = decode(artData);
            if (bm != null) {
                art = bm;
                artFor = k;
            }
        }
        try {
            if (a != null && b != null) {
                colA = Color.parseColor(a);
                colB = Color.parseColor(b);
                colorsFromWeb = true;
            }
        } catch (Exception ignored) {}
        changed("meta");
    }

    // ---------- reproducción ----------

    private void ensurePlayer() {
        if (mp != null) return;
        mp = new MediaPlayer();
        mp.setOnPreparedListener(m -> onPrepared());
        mp.setOnCompletionListener(m -> onTrackEnd());
        mp.setOnSeekCompleteListener(m -> {
            pendingSeek = -1;
            changed("seek");
        });
        mp.setOnErrorListener((m, what, extra) -> {
            prepared = false;
            errors++;
            if (errors < Math.max(2, queue.size()) && queue.size() > 1) h.postDelayed(() -> next(true), 300);
            else {
                wantPlay = false;
                changed("error");
            }
            return true;
        });
    }

    private void load(double posSec, boolean play) {
        Item it = current();
        if (it == null) return;
        ensurePlayer();
        prepared = false;
        wantPlay = play;
        pendingSeek = posSec > 0 ? (long) (posSec * 1000) : -1;
        flushStats();
        statTotal = 0;
        statCounted = false;
        statLast = 0;
        fadeK = fades ? 0.04f : 1f;
        if (!it.k.equals(artFor)) {
            art = null;
            artFor = null;
            colorsFromWeb = false;
            colA = 0xFF3D5AFE;
            colB = 0xFF22D3EE;
            loadEmbeddedArt(it);
        }
        try {
            mp.reset();
            mp.setAudioSessionId(sessionId);
            mp.setAudioAttributes(
                new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            );
            mp.setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK);
            mp.setDataSource(ctx, uriOf(it));
            mp.prepareAsync();
        } catch (Exception e) {
            errors++;
            if (errors < Math.max(2, queue.size()) && queue.size() > 1) h.postDelayed(() -> next(true), 300);
        }
        if (play) startService();
        savePos();
        changed("track");
    }

    private Uri uriOf(Item it) {
        if (it.path != null && !it.path.isEmpty()) return Uri.fromFile(new java.io.File(it.path));
        Uri coll = Build.VERSION.SDK_INT >= 29
            ? MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            : MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        return ContentUris.withAppendedId(coll, it.id);
    }

    private void onPrepared() {
        prepared = true;
        errors = 0;
        Item it = current();
        long target = pendingSeek;
        if (target < 0 && silence && it != null && it.s > 0.2) target = (long) (it.s * 1000);
        if (target > 0) {
            pendingSeek = target;
            mp.seekTo((int) target);
        } else pendingSeek = -1;
        applyEq();
        applyVolume();
        if (wantPlay) startPlayback();
        changed("ready");
    }

    private void startPlayback() {
        if (!requestFocus()) {
            wantPlay = false;
            changed("pause");
            return;
        }
        if (sleepAt > 0 && sleepAt <= android.os.SystemClock.elapsedRealtime()) sleepAt = 0;
        statLast = 0;
        try {
            mp.start();
        } catch (Exception ignored) {}
        startTicker();
    }

    void play() {
        if (!active()) return;
        wantPlay = true;
        setUnplugPaused(false);
        if (mp == null) {
            load(0, true);
            return;
        }
        if (prepared) startPlayback();
        startService();
        changed("play");
    }

    void pause() {
        flushStats();
        savePos();
        statLast = 0;
        wantPlay = false;
        resumeOnGain = false;
        if (prepared) {
            try {
                if (mp.isPlaying()) mp.pause();
            } catch (Exception ignored) {}
        }
        changed("pause");
    }

    void toggle() {
        if (isPlaying()) pause();
        else play();
    }

    void seek(double sec) {
        long ms = Math.max(0, (long) (sec * 1000));
        if (prepared) {
            pendingSeek = ms;
            mp.seekTo((int) ms);
        } else pendingSeek = ms;
        changed("seek");
    }

    void next(boolean auto) {
        int n = queue.size();
        if (n == 0) return;
        if (shuffle && n > 1) {
            int r;
            do r = rnd.nextInt(n); while (r == index);
            index = r;
        } else if (index + 1 >= n) {
            if (auto && repeat == 0) {
                // fin de la lista: se queda al principio de la última canción, en pausa
                wantPlay = false;
                if (prepared) {
                    try {
                        mp.pause();
                    } catch (Exception ignored) {}
                    seek(0);
                }
                changed("end");
                return;
            }
            index = 0;
        } else index++;
        load(0, auto || wantPlay || isPlaying());
    }

    void prev() {
        if (positionMs() > 3000) {
            seek(0);
            return;
        }
        int n = queue.size();
        if (n == 0) return;
        boolean was = isPlaying() || wantPlay;
        index = (index - 1 + n) % n;
        load(0, was);
    }

    private void onTrackEnd() {
        if (!active()) return;
        if (sleepEnd) {
            // temporizador "al terminar esta canción"
            sleepEnd = false;
            fadeK = 1f;
            pause();
            applyVolume();
            changed("sleep");
            return;
        }
        if (repeat == 2) {
            Item it = current();
            seek(silence && it != null ? it.s : 0);
            if (prepared) startPlayback();
            return;
        }
        next(true);
    }

    void stop() {
        wantPlay = false;
        stopTicker();
        if (mp != null) {
            try {
                mp.reset();
            } catch (Exception ignored) {}
        }
        prepared = false;
        queue.clear();
        index = -1;
        abandonFocus();
        changed("stop");
    }

    // ---------- saltar silencios: vigila el final de la canción ----------

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!wantPlay || !prepared) return;
            Item it = current();
            try {
                if (silence && it != null && it.e > 0 && mp.isPlaying() && pendingSeek < 0) {
                    long pos = mp.getCurrentPosition(), dur = mp.getDuration();
                    if (pos >= it.e * 1000 && dur - pos > 300) {
                        onTrackEnd();
                    }
                }
            } catch (Exception ignored) {}
            extras();
            h.postDelayed(this, 100);
        }
    };

    private void startTicker() {
        h.removeCallbacks(ticker);
        h.postDelayed(ticker, 100);
    }

    /** Cuenta lo escuchado, sube y baja el volumen al cambiar de canción y apaga con el temporizador. */
    private void extras() {
        long now = android.os.SystemClock.elapsedRealtime();
        Item it = current();
        boolean pl = false;
        try {
            pl = mp != null && prepared && mp.isPlaying();
        } catch (Exception ignored) {}
        if (pl && it != null) {
            if (statLast > 0) {
                long d = Math.min(1000, now - statLast);
                statMs += d;
                statTotal += d;
                if (!statCounted && statTotal >= 30000) {
                    statCounted = true;
                    statPlay = true;
                }
                if (statMs >= 15000) flushStats();
            }
            statLast = now;
        } else statLast = 0;
        float k = 1f;
        if (fades && pl && it != null) {
            try {
                long pos = mp.getCurrentPosition(), dur = mp.getDuration();
                long st = silence && it.s > 0.2 ? (long) (it.s * 1000) : 0;
                long end = silence && it.e > 0 ? (long) (it.e * 1000) : dur;
                if (pos - st < 1400) k = Math.max(0.04f, (pos - st) / 1400f);
                if (end > 0 && repeat != 2 && end - pos < 2000) k = Math.min(k, Math.max(0f, (end - pos) / 2000f));
            } catch (Exception ignored) {}
        }
        if (sleepAt > 0) {
            long left = sleepAt - now;
            if (left <= 0) {
                sleepAt = 0;
                fadeK = 1f;
                pause();
                applyVolume();
                changed("sleep");
                return;
            }
            if (left < 12000) k = Math.min(k, left / 12000f);
        }
        if (Math.abs(k - fadeK) > 0.005f) {
            fadeK = k;
            applyVolume();
        }
    }

    /** Guarda lo escuchado para que la app lo sume a las estadísticas (también con la app cerrada). */
    void flushStats() {
        Item it = current();
        if (it == null || statMs < 1000) {
            statMs = 0;
            return;
        }
        try {
            android.content.SharedPreferences sp = ctx.getSharedPreferences("rizo_stats", Context.MODE_PRIVATE);
            org.json.JSONArray q = new org.json.JSONArray(sp.getString("q", "[]"));
            q.put(new org.json.JSONObject().put("k", it.k).put("t", it.title).put("a", it.artist)
                .put("ms", statMs).put("at", System.currentTimeMillis()).put("p", statPlay ? 1 : 0));
            while (q.length() > 3000) q.remove(0);
            sp.edit().putString("q", q.toString()).apply();
        } catch (Exception ignored) {}
        statMs = 0;
        statPlay = false;
    }

    /** Temporizador para dormir: en minutos (0 = apagado) o al terminar la canción. */
    void sleep(long minutes, boolean atEnd) {
        sleepAt = minutes > 0 ? android.os.SystemClock.elapsedRealtime() + minutes * 60000 : 0;
        sleepEnd = atEnd;
        if (sleepAt == 0 && fadeK < 1f && !fades) {
            fadeK = 1f;
            applyVolume();
        }
        changed("sleep");
    }

    /** Milisegundos que faltan para apagar (0 si no hay temporizador). */
    long sleepLeft() {
        return sleepAt > 0 ? Math.max(0, sleepAt - android.os.SystemClock.elapsedRealtime()) : 0;
    }

    private void stopTicker() {
        h.removeCallbacks(ticker);
    }

    // ---------- volumen y ecualizador ----------

    void setVolume(float v) {
        volume = Math.max(0f, Math.min(1f, v));
        applyVolume();
    }

    private void applyVolume() {
        if (mp == null) return;
        float v = volume * headroom * fadeK;
        try {
            mp.setVolume(v, v);
        } catch (Exception ignored) {}
    }

    private static final double[] EQF = { 32, 64, 125, 250, 500, 1000, 2000, 4000, 8000, 16000 };

    void setEq(boolean on, double[] gains) {
        eqOn = on;
        if (gains != null && gains.length == 10) eqGains = gains;
        applyEq();
    }

    /** Las 10 bandas de Rizo se reparten entre las bandas que tenga el ecualizador del teléfono. */
    private void applyEq() {
        double mx = 0;
        if (eqOn) for (double g : eqGains) mx = Math.max(mx, g);
        headroom = (float) Math.pow(10, -mx * 0.75 / 20);
        applyVolume();
        try {
            if (eqz == null) {
                if (!eqOn) return;
                eqz = new Equalizer(0, sessionId);
            }
            eqz.setEnabled(eqOn);
            if (!eqOn) return;
            short bands = eqz.getNumberOfBands();
            short[] range = eqz.getBandLevelRange();
            for (short b = 0; b < bands; b++) {
                double fc = eqz.getCenterFreq(b) / 1000.0;
                double g = interp(fc);
                int mb = (int) Math.round(g * 100);
                mb = Math.max(range[0], Math.min(range[1], mb));
                eqz.setBandLevel(b, (short) mb);
            }
        } catch (Exception ignored) {}
    }

    private double interp(double f) {
        if (f <= EQF[0]) return eqGains[0];
        if (f >= EQF[9]) return eqGains[9];
        double lf = Math.log(f);
        for (int i = 0; i < 9; i++) {
            if (f <= EQF[i + 1]) {
                double a = Math.log(EQF[i]), b = Math.log(EQF[i + 1]);
                double t = (lf - a) / (b - a);
                return eqGains[i] + (eqGains[i + 1] - eqGains[i]) * t;
            }
        }
        return 0;
    }

    // ---------- foco de audio: llamadas, otras apps y audífonos ----------

    private final AudioManager.OnAudioFocusChangeListener focusListener = change -> {
        switch (change) {
            case AudioManager.AUDIOFOCUS_LOSS:
                hasFocus = false;
                pause();
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                if (isPlaying()) {
                    pause();
                    resumeOnGain = true;
                }
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                if (mp != null) try {
                    mp.setVolume(volume * headroom * 0.25f, volume * headroom * 0.25f);
                } catch (Exception ignored) {}
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                hasFocus = true;
                applyVolume();
                if (resumeOnGain) {
                    resumeOnGain = false;
                    play();
                }
                break;
        }
    };

    private boolean requestFocus() {
        if (hasFocus) return true;
        int r;
        if (Build.VERSION.SDK_INT >= 26) {
            if (focusReq == null) {
                focusReq = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(
                        new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setOnAudioFocusChangeListener(focusListener, h)
                    .setWillPauseWhenDucked(false)
                    .build();
            }
            r = am.requestAudioFocus(focusReq);
        } else {
            r = am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        }
        hasFocus = r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        return hasFocus;
    }

    private void abandonFocus() {
        if (!hasFocus) return;
        hasFocus = false;
        if (Build.VERSION.SDK_INT >= 26 && focusReq != null) am.abandonAudioFocusRequest(focusReq);
        else am.abandonAudioFocus(focusListener);
    }

    // ---------- servicio (notificación) ----------

    private void startService() {
        Intent i = new Intent(ctx, MediaService.class).setAction(MediaService.ACTION_SYNC);
        try {
            if (MediaService.running) ctx.startService(i);
            else ContextCompat.startForegroundService(ctx, i);
        } catch (Exception ignored) {}
    }

    // ---------- portada ----------

    private void loadEmbeddedArt(Item it) {
        final String k = it.k;
        final Uri uri = uriOf(it);
        bg.execute(() -> {
            Bitmap bm = null;
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            try {
                r.setDataSource(ctx, uri);
                byte[] pic = r.getEmbeddedPicture();
                if (pic != null) {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(pic, 0, pic.length, o);
                    int s = 1;
                    while (o.outWidth / (s * 2) >= 512) s *= 2;
                    o = new BitmapFactory.Options();
                    o.inSampleSize = s;
                    bm = BitmapFactory.decodeByteArray(pic, 0, pic.length, o);
                }
            } catch (Exception ignored) {} finally {
                try {
                    r.release();
                } catch (Exception ignored) {}
            }
            final Bitmap fb = bm;
            if (fb == null) return;
            final int[] cols = vivid(fb);
            h.post(() -> {
                Item c = current();
                if (c == null || !c.k.equals(k) || k.equals(artFor)) return;
                art = fb;
                if (!colorsFromWeb && cols != null) {
                    colA = cols[0];
                    colB = cols[1];
                }
                changed("meta");
            });
        });
    }

    /** Dos colores vivos de la portada, para las ondas de la isla cuando la app está cerrada. */
    private static int[] vivid(Bitmap b) {
        try {
            Bitmap s = Bitmap.createScaledBitmap(b, 24, 24, true);
            float best = -1, second = -1;
            int c1 = 0, c2 = 0;
            float[] hsv = new float[3];
            for (int y = 0; y < 24; y++) for (int x = 0; x < 24; x++) {
                int c = s.getPixel(x, y);
                Color.colorToHSV(c, hsv);
                float score = hsv[1] * hsv[2];
                if (score > best) {
                    second = best;
                    c2 = c1;
                    best = score;
                    c1 = c;
                } else if (score > second) {
                    float[] h1 = new float[3];
                    Color.colorToHSV(c1, h1);
                    if (Math.abs(h1[0] - hsv[0]) > 25) {
                        second = score;
                        c2 = c;
                    }
                }
            }
            if (best < 0.12f) return null;
            if (second < 0.08f) c2 = c1;
            return new int[] { brighten(c1), brighten(c2) };
        } catch (Exception e) {
            return null;
        }
    }

    private static int brighten(int c) {
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        hsv[1] = Math.min(1f, Math.max(0.55f, hsv[1]));
        hsv[2] = Math.max(0.85f, hsv[2]);
        return Color.HSVToColor(hsv);
    }

    static Bitmap decode(String dataUrl) {
        try {
            int comma = dataUrl.indexOf(',');
            byte[] bytes = Base64.decode(comma >= 0 ? dataUrl.substring(comma + 1) : dataUrl, Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (Exception e) {
            return null;
        }
    }
}
