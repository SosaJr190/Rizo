package app.rizo.player;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.app.RecoverableSecurityException;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.database.ContentObserver;
import android.database.Cursor;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.DisplayCutout;
import android.view.View;
import android.view.WindowInsets;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.content.ContextCompat;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;
import java.util.Collections;
import android.os.Environment;
import android.util.Base64;
import android.webkit.URLUtil;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Puente entre la app web de Rizo y Android:
 * permiso de música, biblioteca del teléfono (MediaStore), aviso de audios nuevos,
 * eliminar archivos, posición exacta de la cámara y controles de reproducción del sistema.
 */
@CapacitorPlugin(
    name = "Rizo",
    permissions = {
        @Permission(alias = "audio", strings = { Manifest.permission.READ_MEDIA_AUDIO }),
        @Permission(alias = "storage", strings = { Manifest.permission.READ_EXTERNAL_STORAGE }),
        @Permission(alias = "notifications", strings = { Manifest.permission.POST_NOTIFICATIONS }),
        @Permission(alias = "mic", strings = { Manifest.permission.RECORD_AUDIO })
    }
)
public class RizoPlugin extends Plugin {

    static RizoPlugin instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private ContentObserver observer;
    private Runnable pendingChange;
    private ActivityResultLauncher<IntentSenderRequest> deleteLauncher;
    private PluginCall deleteCall;
    private Uri deleteUri;

    private final RizoPlayer.Listener playerListener = type -> {
        RizoPlayer p = RizoPlayer.peek();
        if (p == null) return;
        notifyListeners("player", playerState(p, type), true);
    };

    private static JSObject playerState(RizoPlayer p, String type) {
        JSObject o = new JSObject();
        RizoPlayer.Item it = p.current();
        o.put("type", type);
        o.put("k", it != null ? it.k : null);
        o.put("index", p.index);
        o.put("playing", p.isPlaying());
        o.put("position", p.positionMs() / 1000.0);
        o.put("duration", p.durationMs() / 1000.0);
        o.put("repeat", p.repeat);
        o.put("shuffle", p.shuffle);
        o.put("sleepLeft", p.sleepLeft());
        if ("extqueue".equals(type) || "state".equals(type)) {
            JSArray ks = new JSArray();
            for (RizoPlayer.Item x : p.queue) ks.put(x.k);
            o.put("keys", ks);
        }
        o.put("sleepEnd", p.sleepEnd);
        return o;
    }

    @Override
    public void load() {
        instance = this;
        RizoPlayer.get(getContext()).addListener(playerListener);
        deleteLauncher = getActivity().registerForActivityResult(
            new ActivityResultContracts.StartIntentSenderForResult(),
            result -> {
                if (deleteCall == null) return;
                boolean ok = result.getResultCode() == Activity.RESULT_OK;
                // En Android 10 el sistema solo concede el permiso: hay que volver a borrar.
                if (ok && Build.VERSION.SDK_INT == 29 && deleteUri != null) {
                    try {
                        ok = getContext().getContentResolver().delete(deleteUri, null, null) > 0;
                    } catch (Exception e) {
                        ok = false;
                    }
                }
                JSObject r = new JSObject();
                r.put("deleted", ok);
                deleteCall.resolve(r);
                deleteCall = null;
                deleteUri = null;
            }
        );
    }

    @Override
    protected void handleOnDestroy() {
        if (observer != null) {
            getContext().getContentResolver().unregisterContentObserver(observer);
            observer = null;
        }
        if (instance == this) instance = null;
        RizoPlayer p = RizoPlayer.peek();
        if (p != null) p.removeListener(playerListener);
    }

    private String audioAlias() {
        return Build.VERSION.SDK_INT >= 33 ? "audio" : "storage";
    }

    // ---------- permisos ----------

    @PluginMethod
    public void requestAudio(PluginCall call) {
        if (getPermissionState(audioAlias()) == PermissionState.GRANTED) {
            JSObject r = new JSObject();
            r.put("granted", true);
            call.resolve(r);
            return;
        }
        requestPermissionForAlias(audioAlias(), call, "audioPermissionResult");
    }

    @PermissionCallback
    private void audioPermissionResult(PluginCall call) {
        JSObject r = new JSObject();
        r.put("granted", getPermissionState(audioAlias()) == PermissionState.GRANTED);
        call.resolve(r);
    }

    @PluginMethod
    public void requestNotifications(PluginCall call) {
        if (Build.VERSION.SDK_INT < 33 || getPermissionState("notifications") == PermissionState.GRANTED) {
            JSObject r = new JSObject();
            r.put("granted", true);
            call.resolve(r);
            return;
        }
        requestPermissionForAlias("notifications", call, "notificationsPermissionResult");
    }

    @PermissionCallback
    private void notificationsPermissionResult(PluginCall call) {
        JSObject r = new JSObject();
        r.put("granted", getPermissionState("notifications") == PermissionState.GRANTED);
        call.resolve(r);
    }

    @PluginMethod
    public void requestMic(PluginCall call) {
        if (getPermissionState("mic") == PermissionState.GRANTED) {
            JSObject r = new JSObject();
            r.put("granted", true);
            call.resolve(r);
            return;
        }
        requestPermissionForAlias("mic", call, "micPermissionResult");
    }

    @PermissionCallback
    private void micPermissionResult(PluginCall call) {
        JSObject r = new JSObject();
        r.put("granted", getPermissionState("mic") == PermissionState.GRANTED);
        call.resolve(r);
    }

    // ---------- reproductor nativo (sigue sonando con la app cerrada) ----------

    private RizoPlayer player() {
        return RizoPlayer.get(getContext());
    }

    private void onMain(Runnable r) {
        handler.post(r);
    }

    @PluginMethod
    public void playerSet(PluginCall call) {
        JSArray arr = call.getArray("items");
        final java.util.List<RizoPlayer.Item> items = new java.util.ArrayList<>();
        try {
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.getJSONObject(i);
                RizoPlayer.Item it = new RizoPlayer.Item();
                it.k = o.getString("k");
                it.id = o.optLong("id", -1);
                String path = o.optString("path", "");
                it.path = path.isEmpty() ? null : path;
                it.title = o.optString("title", "");
                it.artist = o.optString("artist", "");
                it.s = o.optDouble("s", 0);
                it.e = o.optDouble("e", 0);
                items.add(it);
            }
        } catch (Exception e) {
            call.reject("Cola no válida");
            return;
        }
        final int index = call.getInt("index", 0);
        final double pos = call.getDouble("position", 0.0);
        final Boolean play = call.getBoolean("play", null);
        final Integer repeat = call.getInt("repeat");
        final Boolean shuffle = call.getBoolean("shuffle");
        final Boolean silence = call.getBoolean("silence");
        onMain(() -> {
            RizoPlayer p = player();
            if (repeat != null) p.repeat = repeat;
            if (shuffle != null) p.shuffle = shuffle;
            if (silence != null) p.silence = silence;
            p.setQueue(items, index, pos, play);
            call.resolve();
        });
    }

    @PluginMethod
    public void playerCmd(PluginCall call) {
        final String cmd = call.getString("cmd", "");
        final double value = call.getDouble("value", 0.0);
        final Boolean play = call.getBoolean("play", false);
        final double pos = call.getDouble("pos", 0.0);
        onMain(() -> {
            RizoPlayer p = player();
            switch (cmd) {
                case "play": p.play(); break;
                case "pause": p.pause(); break;
                case "toggle": p.toggle(); break;
                case "seek": p.seek(value); break;
                case "next": p.next(false); break;
                case "prev": p.prev(); break;
                case "jump": p.jump((int) value, pos, play != null && play); break;
                case "volume": p.setVolume((float) value); break;
                case "stop": if (p.active()) p.stop(); break;
            }
            call.resolve();
        });
    }

    /** Guarda un archivo (el respaldo) en Descargas/Rizo; en Android 9 o anterior abre "Compartir". */
    @PluginMethod
    public void saveFile(PluginCall call) {
        String data = call.getString("data", "");
        String name = call.getString("name", "rizo.json");
        String mime = call.getString("mime", "application/octet-stream");
        try {
            byte[] bytes = Base64.decode(data, Base64.DEFAULT);
            if (Build.VERSION.SDK_INT >= 29) {
                android.content.ContentValues v = new android.content.ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Rizo");
                Uri uri = getContext().getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (uri == null) throw new Exception("sin uri");
                try (OutputStream o = getContext().getContentResolver().openOutputStream(uri)) {
                    o.write(bytes);
                }
                JSObject r = new JSObject();
                r.put("where", "Descargas/Rizo");
                call.resolve(r);
                return;
            }
            java.io.File dir = new java.io.File(getContext().getCacheDir(), "compartir");
            if (!dir.exists()) dir.mkdirs();
            java.io.File f = new java.io.File(dir, name);
            try (java.io.FileOutputStream o = new java.io.FileOutputStream(f)) {
                o.write(bytes);
            }
            Uri uri = androidx.core.content.FileProvider.getUriForFile(getContext(), getContext().getPackageName() + ".fileprovider", f);
            Intent send = new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent ch = Intent.createChooser(send, "Guardar respaldo");
            ch.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            getActivity().startActivity(ch);
            call.resolve(new JSObject());
        } catch (Exception e) {
            call.reject("No se pudo guardar");
        }
    }

    /** Copia de la biblioteca para Android Auto (Favoritas, Recientes, Artistas, listas). */
    @PluginMethod
    public void autoLibrary(PluginCall call) {
        final String json = call.getString("json", "{}");
        new Thread(() -> {
            RizoLibrary.save(getContext(), json);
            call.resolve();
        }).start();
    }

    /** Opciones del reproductor nativo que viven fuera de la app (reanudar al conectar). */
    @PluginMethod
    public void playerOpts(PluginCall call) {
        android.content.SharedPreferences.Editor ed = getContext().getSharedPreferences("rizo_opts", Context.MODE_PRIVATE).edit();
        Boolean resume = call.getBoolean("resume");
        if (resume != null) ed.putBoolean("resume", resume);
        ed.apply();
        call.resolve();
    }

    /** Datos del teléfono para elegir la calidad de animaciones (gama baja / media / alta). */
    @PluginMethod
    public void deviceInfo(PluginCall call) {
        JSObject r = new JSObject();
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) getContext().getSystemService(Context.ACTIVITY_SERVICE);
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            r.put("ramMb", mi.totalMem / (1024 * 1024));
            r.put("lowRam", am.isLowRamDevice());
            r.put("memClass", am.getMemoryClass());
        } catch (Exception ignored) {}
        int cores = Runtime.getRuntime().availableProcessors();
        long maxKhz = 0;
        for (int i = 0; i < Math.max(cores, 8); i++) {
            try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq"))) {
                String l = br.readLine();
                if (l != null) maxKhz = Math.max(maxKhz, Long.parseLong(l.trim()));
            } catch (Exception ignored) {}
        }
        r.put("cores", cores);
        r.put("maxMhz", maxKhz / 1000);
        r.put("sdk", Build.VERSION.SDK_INT);
        r.put("model", Build.MANUFACTURER + " " + Build.MODEL);
        r.put("hardware", Build.HARDWARE);
        if (Build.VERSION.SDK_INT >= 31) {
            r.put("soc", Build.SOC_MODEL);
            r.put("perfClass", Build.VERSION.MEDIA_PERFORMANCE_CLASS);
        }
        try {
            android.view.Display d = getActivity().getWindowManager().getDefaultDisplay();
            r.put("hz", Math.round(d.getRefreshRate()));
        } catch (Exception ignored) {}
        call.resolve(r);
    }

    /** Temporizador para dormir. */
    @PluginMethod
    public void playerSleep(PluginCall call) {
        final long min = call.getInt("minutes", 0);
        final boolean end = Boolean.TRUE.equals(call.getBoolean("end", false));
        onMain(() -> {
            RizoPlayer p = player();
            p.sleep(min, end);
            JSObject r = new JSObject();
            r.put("left", p.sleepLeft());
            r.put("end", p.sleepEnd);
            call.resolve(r);
        });
    }

    @PluginMethod
    public void playerSleepState(PluginCall call) {
        onMain(() -> {
            RizoPlayer p = RizoPlayer.peek();
            JSObject r = new JSObject();
            r.put("left", p == null ? 0 : p.sleepLeft());
            r.put("end", p != null && p.sleepEnd);
            call.resolve(r);
        });
    }

    /** Lo escuchado desde la última vez (lo guarda el reproductor nativo, también con la app cerrada). */
    @PluginMethod
    public void statsPending(PluginCall call) {
        onMain(() -> {
            RizoPlayer p = RizoPlayer.peek();
            if (p != null) p.flushStats();
            android.content.SharedPreferences sp = getContext().getSharedPreferences("rizo_stats", Context.MODE_PRIVATE);
            JSObject r = new JSObject();
            try {
                r.put("items", new JSArray(sp.getString("q", "[]")));
            } catch (Exception e) {
                r.put("items", new JSArray());
            }
            sp.edit().remove("q").apply();
            call.resolve(r);
        });
    }

    /** Comparte una imagen (tarjeta de la canción o del resumen del año) con cualquier app. */
    @PluginMethod
    public void shareImage(PluginCall call) {
        String data = call.getString("data", "");
        String text = call.getString("text", "");
        try {
            int comma = data.indexOf(',');
            byte[] png = Base64.decode(comma >= 0 ? data.substring(comma + 1) : data, Base64.DEFAULT);
            java.io.File dir = new java.io.File(getContext().getCacheDir(), "compartir");
            if (!dir.exists()) dir.mkdirs();
            java.io.File[] old = dir.listFiles();
            if (old != null) for (java.io.File x : old) if (x.lastModified() < System.currentTimeMillis() - 3600000) x.delete();
            java.io.File f = new java.io.File(dir, "rizo-" + System.currentTimeMillis() + ".png");
            try (java.io.FileOutputStream o = new java.io.FileOutputStream(f)) {
                o.write(png);
            }
            Uri uri = androidx.core.content.FileProvider.getUriForFile(getContext(), getContext().getPackageName() + ".fileprovider", f);
            Intent send = new Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (text != null && !text.isEmpty()) send.putExtra(Intent.EXTRA_TEXT, text);
            send.setClipData(android.content.ClipData.newRawUri("", uri));
            Intent ch = Intent.createChooser(send, "Compartir");
            ch.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            getActivity().startActivity(ch);
            call.resolve();
        } catch (Exception e) {
            call.reject("No se pudo compartir");
        }
    }

    @PluginMethod
    public void playerMode(PluginCall call) {
        final Integer repeat = call.getInt("repeat");
        final Boolean shuffle = call.getBoolean("shuffle");
        final Boolean silence = call.getBoolean("silence");
        final Boolean fades = call.getBoolean("fades");
        onMain(() -> {
            RizoPlayer p = player();
            if (repeat != null) p.repeat = repeat;
            if (shuffle != null) p.shuffle = shuffle;
            if (silence != null) p.silence = silence;
            if (fades != null) p.fades = fades;
            call.resolve();
        });
    }

    @PluginMethod
    public void playerMeta(PluginCall call) {
        final String k = call.getString("k", "");
        final String title = call.getString("title");
        final String artist = call.getString("artist");
        final String art = call.getString("art");
        final String a = call.getString("a");
        final String b = call.getString("b");
        onMain(() -> {
            player().setMeta(k, title, artist, art, a, b);
            call.resolve();
        });
    }

    @PluginMethod
    public void playerTrim(PluginCall call) {
        final String k = call.getString("k", "");
        final double s = call.getDouble("s", 0.0), e = call.getDouble("e", 0.0);
        onMain(() -> {
            player().setTrim(k, s, e);
            call.resolve();
        });
    }

    @PluginMethod
    public void playerEq(PluginCall call) {
        final boolean on = call.getBoolean("on", false);
        double[] g = null;
        try {
            JSArray arr = call.getArray("gains");
            if (arr != null && arr.length() == 10) {
                g = new double[10];
                for (int i = 0; i < 10; i++) g[i] = arr.getDouble(i);
            }
        } catch (Exception ignored) {}
        final double[] gains = g;
        onMain(() -> {
            player().setEq(on, gains);
            call.resolve();
        });
    }

    @PluginMethod
    public void playerState(PluginCall call) {
        final boolean restore = Boolean.TRUE.equals(call.getBoolean("restore", false));
        onMain(() -> {
            RizoPlayer p = player();
            // si Android cerró la app y el reproductor quedó vacío, recupera la última cola (en pausa, donde se quedó)
            if (restore && p.current() == null) p.restore(false);
            call.resolve(playerState(p, "state"));
        });
    }

    // ---------- canciones agregadas a mano: copia propia de Rizo para el reproductor nativo ----------

    private java.io.File songFile(String name) {
        java.io.File dir = new java.io.File(getContext().getFilesDir(), "songs");
        if (!dir.exists()) dir.mkdirs();
        String safe = name.replaceAll("[^A-Za-z0-9._-]", "_");
        if (safe.length() > 120) safe = safe.substring(safe.length() - 120);
        return new java.io.File(dir, safe);
    }

    @PluginMethod
    public void fileInfo(PluginCall call) {
        java.io.File f = songFile(call.getString("name", "x"));
        JSObject r = new JSObject();
        r.put("path", f.getAbsolutePath());
        r.put("exists", f.exists());
        r.put("size", f.exists() ? f.length() : 0);
        call.resolve(r);
    }

    /** Escribe un trozo (base64) del archivo; el primero con append=false lo crea de nuevo. */
    @PluginMethod
    public void fileWrite(PluginCall call) {
        java.io.File f = songFile(call.getString("name", "x"));
        boolean append = call.getBoolean("append", false);
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(f, append)) {
            o.write(Base64.decode(call.getString("data", ""), Base64.DEFAULT));
            JSObject r = new JSObject();
            r.put("path", f.getAbsolutePath());
            r.put("size", f.length());
            call.resolve(r);
        } catch (Exception e) {
            call.reject("No se pudo guardar la canción: " + e.getMessage());
        }
    }

    @PluginMethod
    public void fileDelete(PluginCall call) {
        java.io.File f = songFile(call.getString("name", "x"));
        JSObject r = new JSObject();
        r.put("deleted", f.exists() && f.delete());
        call.resolve(r);
    }

    // ---------- reconocer canción (AudD) ----------

    /** Envía unos segundos grabados al servicio de reconocimiento y devuelve su respuesta tal cual. */
    @PluginMethod
    public void recognize(PluginCall call) {
        final String audio = call.getString("audio", "");
        final String mime = call.getString("mime", "audio/webm");
        final String token = call.getString("token", "");
        new Thread(() -> {
            HttpURLConnection c = null;
            try {
                byte[] data = Base64.decode(audio, Base64.DEFAULT);
                String b = "----rizo" + System.currentTimeMillis();
                c = (HttpURLConnection) new URL("https://api.audd.io/").openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                c.setDoOutput(true);
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + b);
                try (OutputStream o = c.getOutputStream()) {
                    if (!token.isEmpty()) field(o, b, "api_token", token);
                    field(o, b, "return", "apple_music,spotify");
                    String ext = mime.contains("mp4") ? "m4a" : mime.contains("ogg") ? "ogg" : "webm";
                    o.write(("--" + b + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"muestra." + ext + "\"\r\nContent-Type: " + mime + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                    o.write(data);
                    o.write(("\r\n--" + b + "--\r\n").getBytes(StandardCharsets.UTF_8));
                }
                InputStream in = c.getResponseCode() < 400 ? c.getInputStream() : c.getErrorStream();
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while (in != null && (n = in.read(buf)) > 0) bo.write(buf, 0, n);
                JSObject r = new JSObject();
                r.put("body", bo.toString("UTF-8"));
                call.resolve(r);
            } catch (Exception e) {
                call.reject("Sin conexión con el servicio de reconocimiento");
            } finally {
                if (c != null) c.disconnect();
            }
        }).start();
    }

    /** Reconocimiento sin clave: envía la huella del audio (no el audio) al servicio de Shazam. */
    /** Canciones reconocidas desde el panel rápido mientras Rizo estaba cerrada. */
    @PluginMethod
    public void heardPending(PluginCall call) {
        android.content.SharedPreferences sp = getContext().getSharedPreferences(RecognizeService.PREFS, Context.MODE_PRIVATE);
        JSObject r = new JSObject();
        try {
            r.put("items", new JSArray(sp.getString("pending", "[]")));
        } catch (Exception e) {
            r.put("items", new JSArray());
        }
        r.put("show", sp.getBoolean("show", false));
        sp.edit().remove("pending").remove("show").apply();
        call.resolve(r);
    }

    /** Ofrece poner el botón "Reconocer" en el panel rápido (Android 13 o más nuevo). */
    @PluginMethod
    public void addTile(PluginCall call) {
        JSObject r = new JSObject();
        if (Build.VERSION.SDK_INT < 33) {
            r.put("ok", false);
            r.put("manual", true);
            call.resolve(r);
            return;
        }
        try {
            android.app.StatusBarManager sb = getContext().getSystemService(android.app.StatusBarManager.class);
            sb.requestAddTileService(
                new android.content.ComponentName(getContext(), ListenTile.class),
                "Reconocer",
                android.graphics.drawable.Icon.createWithResource(getContext(), R.drawable.ic_rz_listen),
                getContext().getMainExecutor(),
                res -> {
                    JSObject o = new JSObject();
                    o.put("ok", res == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED || res == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED);
                    o.put("result", res);
                    call.resolve(o);
                });
        } catch (Exception e) {
            r.put("ok", false);
            r.put("manual", true);
            call.resolve(r);
        }
    }

    // ---------- reconocimiento propio (sin internet, sin límite) ----------

    /** Cuántas canciones ya están listas para reconocerse sin internet. */
    @PluginMethod
    public void localIdStatus(PluginCall call) {
        try {
            call.resolve(JSObject.fromJSONObject(app.rizo.player.fp.LocalId.get(getContext()).status()));
        } catch (Exception e) {
            call.reject("estado");
        }
    }

    /** Busca en las huellas de la biblioteca. pcm = audio de 16 bits mono en base64 (little endian), rate = frecuencia. */
    @PluginMethod
    public void localIdMatch(PluginCall call) {
        final String b64 = call.getString("pcm", "");
        final int rate = call.getInt("rate", 16000);
        new Thread(() -> {
            try {
                byte[] raw = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
                short[] pcm = new short[raw.length / 2];
                java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm);
                org.json.JSONObject m = app.rizo.player.fp.LocalId.get(getContext()).match(pcm, pcm.length, rate);
                JSObject r = m != null ? JSObject.fromJSONObject(m) : new JSObject();
                r.put("found", m != null);
                call.resolve(r);
            } catch (Exception e) {
                call.reject("No se pudo buscar en tu biblioteca");
            }
        }).start();
    }

    @PluginMethod
    public void shazam(PluginCall call) {
        final String uri = call.getString("uri", "");
        final int samplems = call.getInt("samplems", 0);
        final String tz = call.getString("timezone", java.util.TimeZone.getDefault().getID());
        new Thread(() -> {
            try {
                Shazam.Result res = Shazam.query(uri, samplems, tz);
                JSObject r = new JSObject();
                r.put("status", res.status);
                r.put("body", res.body);
                call.resolve(r);
            } catch (Exception e) {
                call.reject("Sin conexión con el servicio de reconocimiento");
            }
        }).start();
    }

    private static void field(OutputStream o, String b, String name, String value) throws java.io.IOException {
        o.write(("--" + b + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    // ---------- música gratis y legal: sólo se abren páginas web en el navegador ----------

    /** Abre una página (Bandcamp, Internet Archive, Jamendo, Free Music Archive…) en el navegador del teléfono. Rizo no descarga nada. */
    @PluginMethod
    public void openWeb(PluginCall call) {
        String url = call.getString("url", "");
        if (!url.startsWith("https://")) { call.reject("URL no válida"); return; }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
            call.resolve();
        } catch (Exception e) {
            call.reject("No hay navegador: " + e.getMessage());
        }
    }

    // ---------- biblioteca del teléfono ----------

    private Uri audioCollection() {
        return Build.VERSION.SDK_INT >= 29
            ? MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            : MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
    }

    @PluginMethod
    public void listAudio(PluginCall call) {
        if (getPermissionState(audioAlias()) != PermissionState.GRANTED) {
            call.reject("Sin permiso para leer la música", "NO_PERMISSION");
            return;
        }
        getBridge().execute(() -> {
            JSArray items = new JSArray();
            Uri collection = audioCollection();
            String[] projection = {
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.DATA,
                MediaStore.Audio.Media.DATE_ADDED,
                MediaStore.Audio.Media.MIME_TYPE
            };
            // Música (no tonos ni notificaciones) de al menos 15 segundos.
            String selection = MediaStore.Audio.Media.IS_MUSIC + " != 0 AND " + MediaStore.Audio.Media.DURATION + " >= 15000";
            ContentResolver resolver = getContext().getContentResolver();
            try (Cursor c = resolver.query(collection, projection, selection, null, MediaStore.Audio.Media.DATE_ADDED + " ASC")) {
                if (c != null) {
                    while (c.moveToNext()) {
                        long id = c.getLong(0);
                        String path = c.getString(7);
                        if (path == null) continue;
                        JSObject o = new JSObject();
                        o.put("id", id);
                        o.put("name", c.getString(1));
                        o.put("title", clean(c.getString(2)));
                        o.put("artist", clean(c.getString(3)));
                        o.put("album", clean(c.getString(4)));
                        o.put("duration", c.getLong(5));
                        o.put("size", c.getLong(6));
                        o.put("path", path);
                        o.put("added", c.getLong(8));
                        o.put("mime", c.getString(9));
                        items.put(o);
                    }
                }
                JSObject r = new JSObject();
                r.put("items", items);
                call.resolve(r);
                // prepara (en segundo plano) las huellas para reconocer sin internet
                app.rizo.player.fp.LocalId.get(getContext()).kick();
            } catch (Exception e) {
                call.reject("No se pudo leer la música: " + e.getMessage());
            }
        });
    }

    private static String clean(String s) {
        if (s == null) return "";
        return "<unknown>".equals(s) ? "" : s;
    }

    /** Avisa a la app cuando cambia la música del teléfono (por ejemplo, un audio nuevo descargado). */
    @PluginMethod
    public void watchAudio(PluginCall call) {
        if (observer == null) {
            observer = new ContentObserver(handler) {
                @Override
                public void onChange(boolean selfChange) {
                    if (pendingChange != null) handler.removeCallbacks(pendingChange);
                    pendingChange = () -> notifyListeners("audioChanged", new JSObject());
                    handler.postDelayed(pendingChange, 2000);
                }
            };
            getContext().getContentResolver().registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer);
        }
        call.resolve();
    }

    /** Elimina un audio del teléfono; Android muestra su propia confirmación. */
    @PluginMethod
    public void deleteAudio(PluginCall call) {
        Long id = call.getLong("id");
        if (id == null) {
            call.reject("Falta el id");
            return;
        }
        Uri uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
        ContentResolver resolver = getContext().getContentResolver();
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                PendingIntent pi = MediaStore.createDeleteRequest(resolver, Collections.singletonList(uri));
                deleteCall = call;
                deleteUri = null;
                deleteLauncher.launch(new IntentSenderRequest.Builder(pi.getIntentSender()).build());
                return;
            }
            JSObject r = new JSObject();
            r.put("deleted", resolver.delete(uri, null, null) > 0);
            call.resolve(r);
        } catch (SecurityException e) {
            if (Build.VERSION.SDK_INT == 29 && e instanceof RecoverableSecurityException) {
                deleteCall = call;
                deleteUri = uri;
                deleteLauncher.launch(
                    new IntentSenderRequest.Builder(((RecoverableSecurityException) e).getUserAction().getActionIntent().getIntentSender()).build()
                );
            } else {
                call.reject("Android no permitió eliminar el archivo");
            }
        } catch (Exception e) {
            call.reject("No se pudo eliminar: " + e.getMessage());
        }
    }

    // ---------- cámara frontal (notch) ----------

    /** Devuelve los rectángulos exactos de la cámara/notch en píxeles CSS, relativos al WebView. */
    @PluginMethod
    public void getCutout(PluginCall call) {
        getActivity().runOnUiThread(() -> {
            float d = getContext().getResources().getDisplayMetrics().density;
            View web = getBridge().getWebView();
            int[] loc = new int[2];
            web.getLocationOnScreen(loc);
            JSObject r = new JSObject();
            JSArray rects = new JSArray();
            float safeTop = 0;
            if (Build.VERSION.SDK_INT >= 28) {
                WindowInsets wi = getActivity().getWindow().getDecorView().getRootWindowInsets();
                DisplayCutout dc = wi == null ? null : wi.getDisplayCutout();
                if (dc != null) {
                    safeTop = dc.getSafeInsetTop() / d;
                    for (Rect rc : dc.getBoundingRects()) {
                        JSObject o = new JSObject();
                        o.put("left", (rc.left - loc[0]) / d);
                        o.put("top", (rc.top - loc[1]) / d);
                        o.put("right", (rc.right - loc[0]) / d);
                        o.put("bottom", (rc.bottom - loc[1]) / d);
                        rects.put(o);
                    }
                }
            }
            r.put("rects", rects);
            r.put("safeTop", safeTop);
            r.put("webTop", loc[1] / d);
            r.put("density", d);
            call.resolve(r);
        });
    }

    // ---------- reproducción: notificación, pantalla de bloqueo y segundo plano ----------

    @PluginMethod
    public void updateMedia(PluginCall call) {
        Context ctx = getContext();
        Intent i = new Intent(ctx, MediaService.class);
        i.setAction(MediaService.ACTION_UPDATE);
        i.putExtra("title", call.getString("title", "Rizo"));
        i.putExtra("artist", call.getString("artist", ""));
        i.putExtra("art", call.getString("art", null));
        i.putExtra("playing", Boolean.TRUE.equals(call.getBoolean("playing", false)));
        i.putExtra("position", (long) (call.getDouble("position", 0.0) * 1000));
        i.putExtra("duration", (long) (call.getDouble("duration", 0.0) * 1000));
        try {
            if (MediaService.running) ctx.startService(i);
            else if (i.getBooleanExtra("playing", false)) ContextCompat.startForegroundService(ctx, i);
            call.resolve();
        } catch (Exception e) {
            call.reject("No se pudo actualizar la notificación: " + e.getMessage());
        }
    }

    @PluginMethod
    public void stopMedia(PluginCall call) {
        if (MediaService.running) {
            Intent i = new Intent(getContext(), MediaService.class);
            i.setAction(MediaService.ACTION_STOP);
            try {
                getContext().startService(i);
            } catch (Exception ignored) {}
        }
        call.resolve();
    }

    /** Lo llama el servicio cuando el usuario pulsa un control en la notificación o la pantalla de bloqueo. */
    static void emit(String action, long positionMs) {
        RizoPlugin p = instance;
        if (p == null) return;
        JSObject o = new JSObject();
        o.put("action", action);
        o.put("position", positionMs / 1000.0);
        p.notifyListeners("mediaAction", o, true);
    }
}
