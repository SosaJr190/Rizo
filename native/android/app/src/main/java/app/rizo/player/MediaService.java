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
import android.os.Bundle;
import android.support.v4.media.MediaBrowserCompat;
import android.support.v4.media.MediaDescriptionCompat;
import androidx.media.MediaBrowserServiceCompat;
import androidx.media.session.MediaButtonReceiver;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.text.Normalizer;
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
 * pantalla de bloqueo (el propio sistema del teléfono muestra ahí lo que suena).
 *
 * Si la canción actual no es del teléfono (un archivo elegido a mano), el audio lo
 * reproduce la app web y aquí solo se reflejan su estado y sus controles (modo "web").
 */
public class MediaService extends MediaBrowserServiceCompat implements RizoPlayer.Listener {

    static final String ACTION_UPDATE = "app.rizo.player.UPDATE";
    static final String ACTION_SYNC = "app.rizo.player.SYNC";
    static final String ACTION_STOP = "app.rizo.player.STOP";
    static final String ACTION_VISIBILITY = "app.rizo.player.VISIBILITY";
    static final String ACTION_PREV = "app.rizo.player.PREV";
    static final String ACTION_TOGGLE = "app.rizo.player.TOGGLE";
    static final String ACTION_NEXT = "app.rizo.player.NEXT";
    private static final String ACTION_CLOSE = "app.rizo.player.CLOSE";
    private static final String CHANNEL = "rizo_playback";
    private static final int NOTIFICATION_ID = 7;

    static volatile boolean running = false;

    private RizoPlayer player;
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
        session = new MediaSessionCompat(this, "Rizo");
        session.setCallback(
            new MediaSessionCompat.Callback() {
                @Override
                public void onPlay() {
                    if (nativeMode()) player.play();
                    else if (webMode()) RizoPlugin.emit("play", webPosition);
                    else if (!player.restore(true)) publish();
                }

                @Override
                public void onPlayFromMediaId(String mediaId, Bundle extras) {
                    playId(mediaId);
                }

                @Override
                public void onPlayFromSearch(String query, Bundle extras) {
                    playSearch(query);
                }

                @Override
                public void onPrepare() {
                    if (!nativeMode() && !webMode()) player.restore(false);
                }

                @Override
                public void onPause() {
                    if (nativeMode()) player.pause();
                    else RizoPlugin.emit("pause", webPosition);
                }

                @Override
                public void onSkipToNext() {
                    if (!nativeMode() && !webMode()) player.restore(false);
                    if (nativeMode()) player.next(false);
                    else RizoPlugin.emit("next", 0);
                }

                @Override
                public void onSkipToPrevious() {
                    if (!nativeMode() && !webMode()) player.restore(false);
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
        setSessionToken(session.getSessionToken());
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
            if (nativeMode()) {
                boolean was = player.isPlaying();
                player.pause();
                if (was) player.setUnplugPaused(true);
            }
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
        if (Intent.ACTION_MEDIA_BUTTON.equals(action)) {
            // botones del auto o de los audífonos aunque la app estuviera cerrada
            MediaButtonReceiver.handleIntent(session, intent);
            publish();
            if (!nativeMode() && !webMode()) stopAll();
            return START_NOT_STICKY;
        }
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
                    PlaybackStateCompat.ACTION_STOP |
                    PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID |
                    PlaybackStateCompat.ACTION_PLAY_FROM_SEARCH |
                    PlaybackStateCompat.ACTION_PREPARE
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
        RizoWidget.push(this, title, artist, art, playing, position, duration);
    }

    private void stopAll() {
        setNoisy(false);
        RizoWidget.idle(this);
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
        setNoisy(false);
        if (session != null) {
            session.setActive(false);
            session.release();
        }
        super.onDestroy();
    }

    private boolean webMode() {
        return RizoPlugin.instance != null && webDuration > 0;
    }

    // ---------- Android Auto: explorar la biblioteca ----------

    private static final String ROOT = "root", RECENT_ROOT = "resume", SEP = "::";

    @Override
    public BrowserRoot onGetRoot(String clientPackageName, int clientUid, Bundle rootHints) {
        Bundle extras = new Bundle();
        // listas en renglones, categorías en cuadrícula
        extras.putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 2);
        extras.putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1);
        extras.putBoolean("android.media.browse.SEARCH_SUPPORTED", true);
        if (rootHints != null && rootHints.getBoolean(BrowserRoot.EXTRA_RECENT)) {
            // tarjeta "seguir escuchando" del sistema (tras reiniciar el teléfono, etc.)
            Bundle r = new Bundle();
            r.putBoolean(BrowserRoot.EXTRA_RECENT, true);
            return player.lastItem() == null ? null : new BrowserRoot(RECENT_ROOT, r);
        }
        return new BrowserRoot(ROOT, extras);
    }

    private MediaBrowserCompat.MediaItem folder(String id, String title, String sub, int icon) {
        MediaDescriptionCompat.Builder d = new MediaDescriptionCompat.Builder().setMediaId(id).setTitle(title);
        if (sub != null) d.setSubtitle(sub);
        if (icon != 0) d.setIconUri(android.net.Uri.parse("android.resource://" + getPackageName() + "/" + icon));
        return new MediaBrowserCompat.MediaItem(d.build(), MediaBrowserCompat.MediaItem.FLAG_BROWSABLE);
    }

    private MediaBrowserCompat.MediaItem song(String cat, RizoPlayer.Item it, RizoLibrary.Lib L) {
        String alb = L == null ? "" : L.album.get(it.k);
        MediaDescriptionCompat d = new MediaDescriptionCompat.Builder()
            .setMediaId(cat + SEP + it.k)
            .setTitle(it.title.isEmpty() ? "Sin título" : it.title)
            .setSubtitle(it.artist + (alb != null && !alb.isEmpty() ? " · " + alb : ""))
            .build();
        return new MediaBrowserCompat.MediaItem(d, MediaBrowserCompat.MediaItem.FLAG_PLAYABLE);
    }

    /** Canciones de una categoría: "fav", "rec", "all", "art:<artista>", "list:<n>". */
    private List<RizoPlayer.Item> catItems(String cat) {
        RizoLibrary.Lib L = RizoLibrary.get(this);
        if ("fav".equals(cat)) return RizoLibrary.items(L, L.favs);
        if ("rec".equals(cat)) return RizoLibrary.items(L, L.recent);
        if ("all".equals(cat)) return new ArrayList<>(L.songs.values());
        if ("last".equals(cat)) {
            List<RizoPlayer.Item> o = new ArrayList<>();
            RizoPlayer.Item it = player.lastItem();
            if (it != null) o.add(it);
            return o;
        }
        if (cat.startsWith("art:")) {
            String a = cat.substring(4);
            List<RizoPlayer.Item> o = new ArrayList<>();
            for (RizoPlayer.Item it : L.songs.values()) if (RizoLibrary.artistOf(it).equals(a)) o.add(it);
            return o;
        }
        if (cat.startsWith("list:")) {
            try {
                int n = Integer.parseInt(cat.substring(5));
                if (n >= 0 && n < L.lists.size()) return RizoLibrary.items(L, L.lists.get(n));
            } catch (Exception ignored) {}
        }
        return new ArrayList<>();
    }

    @Override
    public void onLoadChildren(String parentId, Result<List<MediaBrowserCompat.MediaItem>> result) {
        List<MediaBrowserCompat.MediaItem> out = new ArrayList<>();
        RizoLibrary.Lib L = RizoLibrary.get(this);
        if (RECENT_ROOT.equals(parentId)) {
            RizoPlayer.Item it = player.lastItem();
            if (it != null) out.add(song("last", it, L));
        } else if (ROOT.equals(parentId)) {
            if (!L.favs.isEmpty()) out.add(folder("fav", "Favoritas", L.favs.size() + " canciones", R.drawable.ic_auto_fav));
            if (!L.recent.isEmpty()) out.add(folder("rec", "Recientes", null, R.drawable.ic_auto_recent));
            if (!L.lists.isEmpty()) out.add(folder("lists", "Listas", null, R.drawable.ic_auto_lists));
            if (!L.songs.isEmpty()) {
                out.add(folder("arts", "Artistas", null, R.drawable.ic_auto_artist));
                out.add(folder("all", "Todas las canciones", L.songs.size() + " canciones", R.drawable.ic_auto_all));
            }
        } else if ("lists".equals(parentId)) {
            for (int i = 0; i < L.listNames.size(); i++) out.add(folder("list:" + i, L.listNames.get(i), L.lists.get(i).size() + " canciones", 0));
        } else if ("arts".equals(parentId)) {
            java.util.TreeMap<String, Integer> arts = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (RizoPlayer.Item it : L.songs.values()) {
                String a = RizoLibrary.artistOf(it);
                Integer n = arts.get(a);
                arts.put(a, n == null ? 1 : n + 1);
            }
            for (java.util.Map.Entry<String, Integer> e : arts.entrySet())
                out.add(folder("art:" + e.getKey(), e.getKey(), e.getValue() + (e.getValue() == 1 ? " canción" : " canciones"), 0));
        } else {
            for (RizoPlayer.Item it : catItems(parentId)) out.add(song(parentId, it, L));
        }
        result.sendResult(out);
    }

    private void playId(String mediaId) {
        if (mediaId == null) return;
        int sep = mediaId.indexOf(SEP);
        if (sep < 0) return;
        String cat = mediaId.substring(0, sep), k = mediaId.substring(sep + SEP.length());
        if ("last".equals(cat)) {
            player.restore(true);
            return;
        }
        List<RizoPlayer.Item> items = catItems(cat);
        int idx = -1;
        for (int i = 0; i < items.size(); i++) if (items.get(i).k.equals(k)) idx = i;
        if (idx < 0) return;
        player.setExternalQueue(items, idx);
    }

    private static String norm(String s) {
        String n = Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return n.toLowerCase(Locale.ROOT).trim();
    }

    /** "Ok Google, pon <canción / artista> en Rizo". */
    private void playSearch(String query) {
        RizoLibrary.Lib L = RizoLibrary.get(this);
        String q = norm(query);
        if (q.isEmpty()) {
            if (!player.restore(true) && !L.favs.isEmpty()) playId("fav" + SEP + L.favs.get(0));
            return;
        }
        List<RizoPlayer.Item> all = new ArrayList<>(L.songs.values());
        for (int i = 0; i < all.size(); i++) {
            String t = norm(all.get(i).title);
            if (!t.isEmpty() && (t.equals(q) || q.contains(t) || t.contains(q))) {
                player.setExternalQueue(all, i);
                return;
            }
        }
        List<RizoPlayer.Item> byArt = new ArrayList<>();
        for (RizoPlayer.Item it : all) if (norm(it.artist).contains(q) || q.contains(norm(RizoLibrary.artistOf(it)))) byArt.add(it);
        if (!byArt.isEmpty()) player.setExternalQueue(byArt, 0);
    }

    @Override
    public void onSearch(String query, Bundle extras, Result<List<MediaBrowserCompat.MediaItem>> result) {
        RizoLibrary.Lib L = RizoLibrary.get(this);
        String q = norm(query);
        List<MediaBrowserCompat.MediaItem> out = new ArrayList<>();
        for (RizoPlayer.Item it : L.songs.values()) {
            if (out.size() >= 50) break;
            if (norm(it.title).contains(q) || norm(it.artist).contains(q)) out.add(song("all", it, L));
        }
        result.sendResult(out);
    }
}
