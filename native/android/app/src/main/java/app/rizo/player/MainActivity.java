package app.rizo.player;

import android.os.Build;
import android.os.Bundle;
import android.view.WindowManager;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {

    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(RizoPlugin.class);
        super.onCreate(savedInstanceState);
        immersive();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            immersive();
            saveCutout();
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        RizoPlayer.setAppVisible(true);
    }

    @Override
    public void onStop() {
        RizoPlayer.setAppVisible(false);
        super.onStop();
    }

    /** Guarda dónde está la cámara para que la isla quede justo encima aun con la app cerrada. */
    private void saveCutout() {
        if (Build.VERSION.SDK_INT < 28) return;
        try {
            android.view.WindowInsets wi = getWindow().getDecorView().getRootWindowInsets();
            android.view.DisplayCutout dc = wi != null ? wi.getDisplayCutout() : null;
            android.graphics.Rect best = null;
            if (dc != null) for (android.graphics.Rect r : dc.getBoundingRects()) if (best == null || r.top < best.top) best = r;
            if (best != null) {
                int[] loc = new int[2];
                getWindow().getDecorView().getLocationOnScreen(loc);
                best = new android.graphics.Rect(best);
                best.offset(loc[0], loc[1]);
            }
            IslandOverlay.saveCutout(this, best);
        } catch (Exception ignored) {}
    }

    /**
     * La app usa toda la pantalla, incluida la zona de la cámara, para que la isla quede
     * justo sobre ella. La barra de estado se oculta y reaparece deslizando desde arriba.
     */
    private void immersive() {
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        WindowInsetsControllerCompat c = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        c.hide(WindowInsetsCompat.Type.statusBars());
        c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }
}
