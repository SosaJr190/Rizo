package app.rizo.player;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Al poner un widget de Rizo: elegir si va claro, oscuro o transparente (se puede cambiar después). */
public class WidgetSetupActivity extends Activity {

    private int id = AppWidgetManager.INVALID_APPWIDGET_ID;

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setResult(RESULT_CANCELED);
        Bundle ex = getIntent().getExtras();
        if (ex != null) id = ex.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish();
            return;
        }
        int current = RizoWidget.themeOf(this, id);

        FrameLayout shade = new FrameLayout(this);
        shade.setBackgroundColor(0x99000000);
        shade.setOnClickListener(v -> finish());

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(22), dp(22), dp(22), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF171614);
        bg.setCornerRadius(dp(24));
        bg.setStroke(dp(1), 0xFF302D29);
        card.setBackground(bg);
        card.setClickable(true);

        TextView h = new TextView(this);
        h.setText("Estilo del widget");
        h.setTextColor(0xFFF2EDE4);
        h.setTextSize(22);
        h.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        card.addView(h);
        TextView sub = new TextView(this);
        sub.setText("Puedes cambiarlo después manteniendo presionado el widget.");
        sub.setTextColor(0xFFA59E92);
        sub.setTextSize(14);
        sub.setPadding(0, dp(4), 0, dp(14));
        card.addView(sub);

        String[] names = { "Claro", "Oscuro", "Transparente" };
        String[] notes = { "Fondo blanco", "Fondo negro", "Sin fondo, sobre tu fondo de pantalla" };
        for (int t = 0; t < 3; t++) {
            final int theme = t;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(12), dp(12), dp(12));
            GradientDrawable rb = new GradientDrawable();
            rb.setCornerRadius(dp(14));
            rb.setStroke(dp(t == current ? 2 : 1), t == current ? 0xFF3D5AFE : 0xFF302D29);
            row.setBackground(rb);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(10);

            // muestra: el fondo del estilo con las ondas encima
            FrameLayout sw = new FrameLayout(this);
            GradientDrawable sb = new GradientDrawable();
            sb.setCornerRadius(dp(12));
            if (t == 0) sb.setColor(0xFFF6F3EE);
            else if (t == 1) {
                sb.setColor(0xFF151413);
                sb.setStroke(dp(1), 0xFF3A3632);
            } else {
                sb.setOrientation(GradientDrawable.Orientation.TL_BR);
                sb.setColors(new int[] { 0xFF5B6CFF, 0xFF22D3EE });
            }
            sw.setBackground(sb);
            ImageView wv = new ImageView(this);
            wv.setImageResource(t == 0 ? R.drawable.widget_waves_anim_dark : R.drawable.widget_waves_anim);
            wv.setScaleType(ImageView.ScaleType.FIT_XY);
            sw.addView(wv, new FrameLayout.LayoutParams(dp(64), dp(22), Gravity.CENTER));
            if (wv.getDrawable() instanceof android.graphics.drawable.Animatable) ((android.graphics.drawable.Animatable) wv.getDrawable()).start();
            row.addView(sw, new LinearLayout.LayoutParams(dp(84), dp(56)));

            LinearLayout tx = new LinearLayout(this);
            tx.setOrientation(LinearLayout.VERTICAL);
            tx.setPadding(dp(14), 0, 0, 0);
            TextView n = new TextView(this);
            n.setText(names[t]);
            n.setTextColor(0xFFF2EDE4);
            n.setTextSize(16);
            n.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            TextView d = new TextView(this);
            d.setText(notes[t]);
            d.setTextColor(0xFFA59E92);
            d.setTextSize(13);
            tx.addView(n);
            tx.addView(d);
            row.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

            row.setOnClickListener(v -> choose(theme));
            card.addView(row, rlp);
        }

        TextView cancel = new TextView(this);
        cancel.setText("Cancelar");
        cancel.setTextColor(0xFFA59E92);
        cancel.setTextSize(15);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, dp(10), 0, dp(10));
        cancel.setOnClickListener(v -> finish());
        card.addView(cancel);

        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(Math.min(dp(380), getResources().getDisplayMetrics().widthPixels - dp(32)), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        shade.addView(card, clp);
        setContentView(shade);
    }

    private void choose(int theme) {
        RizoWidget.setTheme(this, id, theme);
        RizoWidget.update(this, AppWidgetManager.getInstance(this), id);
        setResult(RESULT_OK, new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id));
        finish();
    }
}
