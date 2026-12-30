package app.rizo.player;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.service.quicksettings.TileService;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Escucha con el micrófono y reconoce la canción sin abrir Rizo (lo lanza el botón del panel rápido).
 * Sirve encima de cualquier app: TikTok, Instagram, un video... El resultado llega como notificación.
 */
public class RecognizeService extends Service {

    static final String ACTION_START = "app.rizo.player.LISTEN";
    static final String ACTION_CANCEL = "app.rizo.player.LISTEN_CANCEL";
    static final String CHANNEL_LISTEN = "rizo_listen";
    static final String CHANNEL_FOUND = "rizo_found";
    static final int NOTIF_LISTEN = 21, NOTIF_FOUND = 22;
    static final String PREFS = "rizo_heard";

    static volatile boolean listening = false;

    private final Handler h = new Handler(Looper.getMainLooper());
    private volatile boolean cancel = false;
    private Thread worker;
    private boolean pausedRizo = false;

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent != null ? intent.getAction() : null;
        channels(this);
        if (ACTION_CANCEL.equals(a)) {
            cancel = true;
            if (worker == null) finish();
            return START_NOT_STICKY;
        }
        try {
            int type = Build.VERSION.SDK_INT >= 30 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE : 0;
            ServiceCompat.startForeground(this, NOTIF_LISTEN, listeningNotif(), type);
        } catch (Exception e) {
            // Android no dejó usar el micrófono desde aquí: hay que abrir Rizo
            notifyText("Abre Rizo para reconocer", "Android no dejó usar el micrófono en este momento.");
            stopSelf();
            return START_NOT_STICKY;
        }
        if (worker != null) return START_NOT_STICKY;
        listening = true;
        cancel = false;
        refreshTile(this);
        NotificationManagerCompat.from(this).cancel(NOTIF_FOUND);
        // Rizo se calla mientras escucha, para no reconocerse a sí misma
        RizoPlayer p = RizoPlayer.peek();
        if (p != null && p.isPlaying()) {
            p.pause();
            pausedRizo = true;
        }
        worker = new Thread(this::listen, "rizo-listen");
        worker.start();
        return START_NOT_STICKY;
    }

    // ---------- escuchar ----------

    private void listen() {
        String outcome = "error";
        JSONObject found = null;
        AudioRecord rec = null;
        try {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                outcome = "perm";
                return;
            }
            int rate = 16000;
            int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (min <= 0) {
                rate = 48000;
                min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            }
            rec = new AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, rate));
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                outcome = "mic";
                return;
            }
            app.rizo.player.fp.LocalId local = app.rizo.player.fp.LocalId.get(this);
            local.hold(true); // mientras escucha, se pausa la preparación de huellas
            boolean localReady = local.status().optInt("done") > 0;
            rec.startRecording();
            int total = rate * 13;
            short[] raw = new short[total];
            int got = 0;
            // pregunta a los 4, 8 y 12 segundos: casi siempre la encuentra al primer intento
            int[] checks = { rate * 4, rate * 8, rate * 12 };
            int ci = 0;
            boolean anyAnswer = false;
            String tz = java.util.TimeZone.getDefault().getID();
            short[] chunk = new short[2048];
            while (!cancel && got < total && ci < checks.length) {
                int n = rec.read(chunk, 0, Math.min(chunk.length, total - got));
                if (n <= 0) {
                    outcome = "mic";
                    return;
                }
                System.arraycopy(chunk, 0, raw, got, n);
                got += n;
                if (got >= checks[ci]) {
                    ci++;
                    short[] pcm = rate == 16000 ? raw : down3(raw, got);
                    int len = rate == 16000 ? got : got / 3;
                    // primero, el reconocimiento propio de Rizo (sin internet y sin límite) en tu biblioteca
                    JSONObject mine = local.match(pcm, len, 16000);
                    if (mine != null) {
                        found = app.rizo.player.fp.LocalId.asShazam(mine);
                        if (found != null) { anyAnswer = true; break; }
                    }
                    // a los 4 s sólo se busca en la biblioteca; si no está ahí, a los 8 y 12 s pregunta también a Shazam
                    if (ci == 1 && localReady) continue;
                    try {
                        ShazamSig sg = ShazamSig.compute(pcm, len);
                        Shazam.Result r = Shazam.query(sg.uri, sg.samplems, tz);
                        if (r.status < 400) {
                            anyAnswer = true;
                            JSONObject j = new JSONObject(r.body);
                            JSONArray m = j.optJSONArray("matches");
                            if (m != null && m.length() > 0 && j.optJSONObject("track") != null) {
                                found = j;
                                break;
                            }
                        }
                    } catch (Exception e) {
                        // sin red en este intento: se sigue escuchando y se intenta otra vez
                    }
                }
            }
            if (cancel) outcome = "cancel";
            else if (found != null) outcome = "found";
            else outcome = anyAnswer ? "none" : "net";
        } catch (Exception e) {
            outcome = "error";
        } finally {
            app.rizo.player.fp.LocalId.get(this).hold(false);
            if (rec != null) {
                try {
                    rec.stop();
                } catch (Exception ignored) {}
                rec.release();
            }
            final String oc = outcome;
            final JSONObject fj = found;
            if ("found".equals(oc)) showFound(fj);
            h.post(() -> {
                switch (oc) {
                    case "none":
                        notifyText("No la reconocí", "Acerca el teléfono a la música e inténtalo otra vez.");
                        break;
                    case "net":
                        notifyText("No está en tu biblioteca", "Sin internet sólo puedo reconocer tus canciones. Conéctate para buscar en todas.");
                        break;
                    case "perm":
                        notifyText("Rizo necesita el micrófono", "Abre Rizo y dale permiso de micrófono.");
                        break;
                    case "mic":
                    case "error":
                        notifyText("No pude usar el micrófono", "Quizá otra app lo está usando. Inténtalo otra vez.");
                        break;
                    default:
                        break;
                }
                finish();
            });
        }
    }

    /** La portada guardada dentro del archivo de música (para las canciones que Rizo reconoce en tu biblioteca). */
    private Bitmap embeddedArt(long msid) {
        android.media.MediaMetadataRetriever mr = new android.media.MediaMetadataRetriever();
        try {
            Uri u = android.content.ContentUris.withAppendedId(android.os.Build.VERSION.SDK_INT >= 29
                ? android.provider.MediaStore.Audio.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL)
                : android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, msid);
            mr.setDataSource(this, u);
            byte[] b = mr.getEmbeddedPicture();
            if (b == null) return null;
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(b, 0, b.length, o);
            o.inSampleSize = Math.max(1, Math.max(o.outWidth, o.outHeight) / 512);
            o.inJustDecodeBounds = false;
            return android.graphics.BitmapFactory.decodeByteArray(b, 0, b.length, o);
        } catch (Exception e) {
            return null;
        } finally {
            try { mr.release(); } catch (Exception ignored) {}
        }
    }

    /** 48 kHz → 16 kHz: promedio de 3 muestras (filtro sencillo contra el ruido de aliasing). */
    private static short[] down3(short[] in, int len) {
        short[] o = new short[len / 3];
        for (int i = 0; i < o.length; i++) o[i] = (short) ((in[i * 3] + in[i * 3 + 1] + in[i * 3 + 2]) / 3);
        return o;
    }

    private void finish() {
        listening = false;
        worker = null;
        if (pausedRizo) {
            pausedRizo = false;
            RizoPlayer p = RizoPlayer.peek();
            if (p != null && p.active()) p.play();
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        refreshTile(this);
        stopSelf();
    }

    // ---------- resultado ----------

    private void showFound(JSONObject j) {
        JSONObject t = j.optJSONObject("track");
        String title = t.optString("title", "Sin título");
        String artist = t.optString("subtitle", "");
        Bitmap cover = null;
        JSONObject im = t.optJSONObject("images");
        if (im != null) cover = download(im.optString("coverarthq", im.optString("coverart", "")));
        JSONObject mine = j.optJSONObject("rizo");
        if (cover == null && mine != null) cover = embeddedArt(mine.optLong("msid"));
        // se guarda para que aparezca en "Reconocidas antes" al abrir Rizo
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        try {
            JSONArray q = new JSONArray(sp.getString("pending", "[]"));
            q.put(new JSONObject().put("body", j.toString()).put("t", System.currentTimeMillis()));
            while (q.length() > 20) q.remove(0);
            sp.edit().putString("pending", q.toString()).apply();
        } catch (Exception ignored) {}

        String q = Uri.encode(artist + " " + title);
        Intent open = new Intent(this, MainActivity.class)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            .putExtra("rizo_heard", true);
        PendingIntent pOpen = PendingIntent.getActivity(this, 60, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent pYt = web("https://music.youtube.com/search?q=" + q, 61);
        PendingIntent pSp = web("https://open.spotify.com/search/" + q, 62);
        PendingIntent again = PendingIntent.getActivity(this, 63, ListenActivity.intent(this), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_FOUND)
            .setSmallIcon(R.drawable.ic_rz_listen)
            .setContentTitle(title)
            .setContentText(artist)
            .setSubText("Rizo la encontró")
            .setLargeIcon(cover)
            .setColor(0xFF3D5AFE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setAutoCancel(true)
            .setContentIntent(pOpen)
            .addAction(0, "Ver en Rizo", pOpen)
            .addAction(0, "YouTube Music", pYt)
            .addAction(0, "Spotify", pSp);
        if (cover != null) b.setStyle(new NotificationCompat.BigPictureStyle().bigPicture(cover).bigLargeIcon((Bitmap) null).setSummaryText(artist));
        try {
            NotificationManagerCompat.from(this).notify(NOTIF_FOUND, b.build());
        } catch (SecurityException ignored) {}
    }

    private PendingIntent web(String url, int code) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(this, code, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static Bitmap download(String u) {
        if (u == null || u.isEmpty()) return null;
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            try (InputStream in = c.getInputStream()) {
                Bitmap bm = BitmapFactory.decodeStream(in);
                if (bm == null) return null;
                int s = Math.min(600, Math.max(bm.getWidth(), bm.getHeight()));
                return bm.getWidth() > s ? Bitmap.createScaledBitmap(bm, s, s * bm.getHeight() / bm.getWidth(), true) : bm;
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private void notifyText(String title, String text) {
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_FOUND)
            .setSmallIcon(R.drawable.ic_rz_listen)
            .setContentTitle(title)
            .setContentText(text)
            .setColor(0xFF3D5AFE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setTimeoutAfter(10000)
            .addAction(0, "Intentar otra vez", PendingIntent.getActivity(this, 64, ListenActivity.intent(this), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        try {
            NotificationManagerCompat.from(this).notify(NOTIF_FOUND, b.build());
        } catch (SecurityException ignored) {}
    }

    private Notification listeningNotif() {
        PendingIntent stop = PendingIntent.getService(this, 65, new Intent(this, RecognizeService.class).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL_LISTEN)
            .setSmallIcon(R.drawable.ic_rz_listen)
            .setContentTitle("Escuchando…")
            .setContentText("Rizo está buscando qué canción suena")
            .setColor(0xFF3D5AFE)
            .setOngoing(true)
            .setProgress(0, 0, true)
            .setSilent(true)
            .addAction(0, "Cancelar", stop)
            .build();
    }

    static void channels(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CHANNEL_LISTEN) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_LISTEN, "Escuchando", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Mientras Rizo escucha para reconocer una canción");
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        if (nm.getNotificationChannel(CHANNEL_FOUND) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_FOUND, "Canciones reconocidas", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("El nombre de la canción que Rizo reconoció");
            ch.setSound(null, null);
            nm.createNotificationChannel(ch);
        }
    }

    static void refreshTile(Context c) {
        if (Build.VERSION.SDK_INT < 24) return;
        try {
            TileService.requestListeningState(c, new ComponentName(c, ListenTile.class));
        } catch (Exception ignored) {}
    }

    @Override
    public void onDestroy() {
        cancel = true;
        listening = false;
        super.onDestroy();
    }
}
