package app.rizo.player;

import android.app.PendingIntent;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** El botón "Reconocer" del panel rápido (junto al Wi-Fi y el Bluetooth). */
public class ListenTile extends TileService {

    @Override
    public void onStartListening() {
        paint();
    }

    @Override
    public void onTileAdded() {
        paint();
    }

    private void paint() {
        Tile t = getQsTile();
        if (t == null) return;
        boolean on = RecognizeService.listening;
        t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setLabel(on ? "Escuchando…" : "Reconocer");
        if (Build.VERSION.SDK_INT >= 29) t.setSubtitle(on ? "Toca para cancelar" : "¿Qué canción suena?");
        t.setIcon(Icon.createWithResource(this, R.drawable.ic_rz_listen));
        if (Build.VERSION.SDK_INT >= 30) t.setStateDescription(on ? "Escuchando" : "");
        t.updateTile();
    }

    @Override
    public void onClick() {
        if (RecognizeService.listening) {
            try {
                startService(new Intent(this, RecognizeService.class).setAction(RecognizeService.ACTION_CANCEL));
            } catch (Exception ignored) {}
            return;
        }
        Runnable start = () -> {
            Intent i = ListenActivity.intent(this);
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 70, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            } else {
                startActivityAndCollapse(i);
            }
        };
        if (isLocked()) unlockAndRun(start);
        else start.run();
    }
}
