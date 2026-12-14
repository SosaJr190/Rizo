package app.rizo.player;

import android.os.Build;
import android.os.Bundle;
import android.view.WindowManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {

    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(RizoPlugin.class);
        super.onCreate(savedInstanceState);
        fixedLayout();
        immersive();
        heard(getIntent());
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        heard(intent);
    }

    /** Se abrió desde la notificación de una canción reconocida: Rizo la muestra al entrar. */
    private void heard(android.content.Intent i) {
        if (i != null && i.getBooleanExtra("rizo_heard", false)) {
            getSharedPreferences(RecognizeService.PREFS, MODE_PRIVATE).edit().putBoolean("show", true).apply();
            i.removeExtra("rizo_heard");
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) immersive();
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

    /**
     * El diseño no cambia con el tamaño de letra ni el zoom del teléfono. Sin esto, si el
     * teléfono tiene la letra del sistema grande, Android agranda todo el texto de la app y
     * se desborda como un sitio web que hay que deslizar hacia los lados.
     */
    private void fixedLayout() {
        try {
            WebView wv = getBridge().getWebView();
            WebSettings ws = wv.getSettings();
            ws.setTextZoom(100);
            ws.setSupportZoom(false);
            ws.setBuiltInZoomControls(false);
            ws.setDisplayZoomControls(false);
            ws.setUseWideViewPort(true);
            ws.setLoadWithOverviewMode(false);
            wv.setInitialScale(0);
            wv.setHorizontalScrollBarEnabled(false);
        } catch (Exception ignored) {}
    }

    /**
     * La app usa toda la pantalla: la barra de estado se oculta y reaparece deslizando desde
     * arriba. El contenido respeta la zona de la cámara con los márgenes seguros de la página.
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
