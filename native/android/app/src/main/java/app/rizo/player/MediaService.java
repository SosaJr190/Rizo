package app.rizo.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.os.Build;
import android.os.IBinder;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

/**
 * Servicio de reproducción. Mientras suena música mantiene vivo el reproductor nativo
 * (RizoPlayer) aunque se cierre la app, publica la canción en la notificación y en la
 * pantalla de bloqueo y muestra la isla sobre la cámara cuando la app está en segundo plano.
 *
 * Si la canción actual no es del teléfono (un archivo elegido a mano), el audio lo
 * reproduce la app web y aquí solo se reflejan su estado y sus controles (modo "web").
 */
public class MediaService extends Service implements RizoPlayer.Listener {

    static final String ACTION_UPDATE = "app.rizo.player.UPDATE";
    static final String ACTION_SYNC = "app.rizo.player.SYNC";
    static final String ACTION_STOP = "app.rizo.player.STOP";
    static final String ACTION_VISIBILITY = "app.rizo.player.VISIBILITY";
    private static final String ACTION_PREV = "app.rizo.player.PREV";
    private static final String ACTION_TOGGLE = "app.rizo.player.TOGGLE";
    private static final String ACTION_NEXT = "app.rizo.player.NEXT";
    private static final String ACTION_CLOSE = "app.rizo.player.CLOSE";
    private static final String CHANNEL = "rizo_playback";
    private static final int NOTIFICATION_ID = 7;

    static volatile boolean running = false;

    private RizoPlayer player;
    private IslandOverlay island;
    private MediaSessionCompat session;
    private boolean foreground = false;
    private boolean everForeground = false;
    private boolean noisyRegistered = false;

    // estado del modo web
    private String webTitle = "Rizo";
    private String webArtist = "";
    private Bitmap webArt;
    private String webLastArt;
    private boolean webPlaying;
    private long webPosition;
    private long webDuration;

    private boolean nativeMode() {
        return player != null && player.active();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        player = RizoPlayer.get(this);
        player.addListener(this);
        island = new IslandOverlay(this, player);
        session = new MediaSessionCompat(this, "Rizo");
        session.setCallback(
            new MediaSessionCompat.Callback() {
                @Override
                public void onPlay() {
                    if (nativeMode()) player.play();
                    else RizoPlugin.emit("play", webPosition);
                }

                @Override
                public void onPause() {
                    if (nativeMode()) player.pause();
                    else RizoPlugin.emit("pause", webPosition);
                }

                @Override
                public void onSkipToNext() {
                    if (nativeMode()) player.next(false);
                    else RizoPlugin.emit("next", 0);
                }

                @Override
                public void onSkipToPrevious() {
                    if (nativeMode()) player.prev();
                    else RizoPlugin.emit("prev", 0);
                }

                @Override
                public void onSeekTo(long pos) {
                    if (nativeMode()) player.seek(pos / 1000.0);
                    else RizoPlugin.emit("seek", pos);
                }

                @Override
                public void onStop() {
                    if (nativeMode()) player.pause();
                    else RizoPlugin.emit("pause", webPosition);
                }
            }
        );
        session.setActive(true);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Reproducción", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Controles de la canción que está sonando");
            ch.setShowBadge(false);
            getSystemService(NotificationManager.class).createNotificationChannel(ch);
        }
    }

    /** Quitar los audífonos pausa la música, como en cualquier reproductor. */
    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (nativeMode()) player.pause();
            else if (webPlaying) RizoPlugin.emit("pause", webPosition);
        }
    };

    private void setNoisy(boolean on) {
        if (on == noisyRegistered) return;
        noisyRegistered = on;
        if (on) {
            ContextCompat.registerReceiver(this, noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED);
        } else {
            try {
                unregisterReceiver(noisy);
            } catch (Exception ignored) {}
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP.equals(action) || ACTION_CLOSE.equals(action)) {
            if (ACTION_CLOSE.equals(action) && nativeMode()) player.stop();
            stopAll();
            return START_NOT_STICKY;
        }
        if (ACTION_PREV.equals(action)) {
            if (nativeMode()) player.prev();
            else RizoPlugin.emit("prev", 0);
        } else if (ACTION_NEXT.equals(action)) {
            if (nativeMode()) player.next(false);
            else RizoPlugin.emit("next", 0);
        } else if (ACTION_TOGGLE.equals(action)) {
            if (nativeMode()) player.toggle();
            else RizoPlugin.emit(webPlaying ? "pause" : "play", webPosition);
        } else if (ACTION_UPDATE.equals(action) && intent != null) {
            webTitle = intent.getStringExtra("title");
            if (webTitle == null) webTitle = "Rizo";
            webArtist = intent.getStringExtra("artist");
            if (webArtist == null) webArtist = "";
            String artData = intent.getStringExtra("art");
            if (artData != null && !artData.equals(webLastArt)) {
                webLastArt = artData;
                webArt = RizoPlayer.decode(artData);
            }
            webPlaying = intent.getBooleanExtra("playing", false);
            webPosition = intent.getLongExtra("position", 0);
            webDuration = intent.getLongExtra("duration", 0);
        }
        if (ACTION_VISIBILITY.equals(action)) island.update();
        publish();
        return START_NOT_STICKY;
    }

    @Override
    public void onPlayerChanged(String type) {
        if ("stop".equals(type)) {
            if (!webPlaying) stopAll();
            return;
        }
        publish();
    }

    private PendingIntent action(String a, int code) {
        Intent i = new Intent(this, MediaService.class).setAction(a);
        return PendingIntent.getService(this, code, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void publish() {
        String title, artist;
        Bitmap art;
        boolean playing;
        long position, duration;
        if (nativeMode()) {
            RizoPlayer.Item it = player.current();
            title = it.title.isEmpty() ? "Rizo" : it.title;
            artist = it.artist;
            art = player.art;
            playing = player.isPlaying();
            position = player.positionMs();
            duration = player.durationMs();
        } else {
            title = webTitle;
            artist = webArtist;
            art = webArt;
            playing = webPlaying;
            position = webPosition;
            duration = webDuration;
        }

        MediaMetadataCompat.Builder meta = new MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artist)
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, duration);
        if (art != null) meta.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, art);
        session.setMetadata(meta.build());
        session.setPlaybackState(
            new PlaybackStateCompat.Builder()
                .setActions(
                    PlaybackStateCompat.ACTION_PLAY |
                    PlaybackStateCompat.ACTION_PAUSE |
                    PlaybackStateCompat.ACTION_PLAY_PAUSE |
                    PlaybackStateCompat.ACTION_SKIP_TO_NEXT |
                    PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS |
                    PlaybackStateCompat.ACTION_SEEK_TO |
                    PlaybackStateCompat.ACTION_STOP
                )
                .setState(playing ? PlaybackStateCompat.STATE_PLAYING : PlaybackStateCompat.STATE_PAUSED, position, playing ? 1f : 0f)
                .build()
        );

        Intent open = new Intent(this, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        PendingIntent content = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_rizo)
            .setContentTitle(title)
            .setContentText(artist)
            .setLargeIcon(art)
            .setContentIntent(content)
            .setDeleteIntent(action(ACTION_CLOSE, 4))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setOngoing(playing)
            .setColor(0xFF3D5AFE)
            .addAction(R.drawable.ic_rz_prev, "Anterior", action(ACTION_PREV, 1))
            .addAction(playing ? R.drawable.ic_rz_pause : R.drawable.ic_rz_play, playing ? "Pausa" : "Reproducir", action(ACTION_TOGGLE, 2))
            .addAction(R.drawable.ic_rz_next, "Siguiente", action(ACTION_NEXT, 3))
            .setStyle(
                new androidx.media.app.NotificationCompat.MediaStyle()
                    .setMediaSession(session.getSessionToken())
                    .setShowActionsInCompactView(0, 1, 2)
                    .setShowCancelButton(true)
                    .setCancelButtonIntent(action(ACTION_CLOSE, 5))
            )
            .build();

        if (playing || !everForeground) {
            // Al arrancar, Android exige pasar a primer plano aunque la canción aún esté cargando.
            int type = Build.VERSION.SDK_INT >= 29 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK : 0;
            try {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, n, type);
                foreground = true;
                everForeground = true;
            } catch (Exception e) {
                try {
                    NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, n);
                } catch (SecurityException ignored) {}
            }
        }
        if (!playing) {
            // En pausa la notificación se queda (se puede descartar) y Android puede cerrar el servicio si lo necesita.
            if (foreground) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH);
                foreground = false;
            }
            try {
                NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, n);
            } catch (SecurityException ignored) {}
        }
        setNoisy(playing);
        island.update();
    }

    private void stopAll() {
        island.release();
        setNoisy(false);
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        try {
            NotificationManagerCompat.from(this).cancel(NOTIFICATION_ID);
        } catch (Exception ignored) {}
        foreground = false;
        stopSelf();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // Al cerrar la app desde recientes la música SIGUE sonando (el reproductor es nativo).
        // Solo se cierra todo si no había nada sonando.
        if (!(nativeMode() && player.isPlaying())) {
            if (nativeMode()) player.stop();
            stopAll();
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        running = false;
        if (player != null) player.removeListener(this);
        if (island != null) island.release();
        setNoisy(false);
        if (session != null) {
            session.setActive(false);
            session.release();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
