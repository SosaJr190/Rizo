package app.rizo.player;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;
import androidx.core.content.ContextCompat;

/**
 * Ventana invisible que abre el botón del panel rápido: pide el micrófono si hace falta,
 * arranca la escucha y se cierra al instante, así la app de abajo (TikTok, Instagram…) sigue ahí.
 */
public class ListenActivity extends Activity {

    static Intent intent(Context c) {
        return new Intent(c, ListenActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        boolean mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        boolean notif = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        if (mic && notif) {
            go();
            return;
        }
        if (Build.VERSION.SDK_INT >= 23) {
            String[] perms = Build.VERSION.SDK_INT >= 33
                ? new String[] { Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS }
                : new String[] { Manifest.permission.RECORD_AUDIO };
            requestPermissions(perms, 7);
        } else go();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) go();
        else {
            Toast.makeText(this, "Rizo necesita el micrófono para reconocer canciones", Toast.LENGTH_LONG).show();
            close();
        }
    }

    private void go() {
        try {
            if (RecognizeService.listening) startService(new Intent(this, RecognizeService.class).setAction(RecognizeService.ACTION_CANCEL));
            else ContextCompat.startForegroundService(this, new Intent(this, RecognizeService.class).setAction(RecognizeService.ACTION_START));
        } catch (Exception e) {
            Toast.makeText(this, "No pude empezar a escuchar", Toast.LENGTH_SHORT).show();
        }
        close();
    }

    private void close() {
        finish();
        overridePendingTransition(0, 0);
    }
}
