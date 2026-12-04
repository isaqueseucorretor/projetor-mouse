package com.isaque.projetormouse;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Tela do ícone do app: mostra o QR grande e ajuda a ativar o serviço. */
public class MainActivity extends Activity {

    private final Handler ui = new Handler(Looper.getMainLooper());
    private ImageView qr;
    private TextView status, url, err;
    private Button activate;
    private String lastUrl = "";

    private final Runnable tick = new Runnable() {
        @Override public void run() { refresh(); ui.postDelayed(this, 2000); }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        int h = getResources().getDisplayMetrics().heightPixels;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(0xFF0B1220);
        root.setPadding(h / 20, h / 20, h / 20, h / 20);

        TextView title = text("Projetor Mouse", h / 16f, Color.WHITE);
        root.addView(title);

        qr = new ImageView(this);
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(h / 2, h / 2);
        qlp.topMargin = h / 40;
        qlp.bottomMargin = h / 40;
        root.addView(qr, qlp);

        url = text("", h / 26f, 0xFFD1D5DB);
        root.addView(url);

        status = text("", h / 30f, 0xFFFBBF24);
        status.setPadding(0, h / 40, 0, h / 40);
        root.addView(status);

        activate = new Button(this);
        activate.setText("Ativar o controle (uma vez só)");
        activate.setTextSize(TypedValue.COMPLEX_UNIT_PX, h / 30f);
        activate.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                } catch (Exception e) {
                    startActivity(new Intent(Settings.ACTION_SETTINGS));
                }
            }
        });
        root.addView(activate);

        err = text("", h / 50f, 0xFFF87171);
        err.setGravity(Gravity.LEFT);
        err.setPadding(0, h / 40, 0, 0);
        err.setMaxLines(8);
        root.addView(err);

        setContentView(root);
    }

    private TextView text(String s, float px, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    @Override protected void onResume() { super.onResume(); ui.post(tick); }
    @Override protected void onPause() { super.onPause(); ui.removeCallbacks(tick); }

    private void refresh() {
        if (MouseService.instance == null) BootReceiver.ensureEnabled(this);
        boolean on = MouseService.instance != null;
        String u = MouseService.getUrl();
        if (u == null) {
            lastUrl = "";
            qr.setImageBitmap(null);
            url.setText("Conecte o projetor ao Wi-Fi");
        } else if (!u.equals(lastUrl)) {
            lastUrl = u;
            qr.setImageBitmap(MouseService.qrBitmap(u, getResources().getDisplayMetrics().heightPixels / 2));
            url.setText("Leia com a câmera do celular  •  " + u.replace("http://", ""));
        }
        if (on) {
            status.setText("✅ Controle ativo. Ele liga sozinho sempre que o projetor ligar.");
            status.setTextColor(0xFF34D399);
            activate.setVisibility(View.GONE);
        } else {
            status.setText(BootReceiver.canSelfEnable(this)
                    ? "Ativando sozinho… aguarde alguns segundos."
                    : "Falta 1 passo: ative \"Projetor Mouse\" em Acessibilidade.\n"
                    + "Se ele desligar sozinho, libere uma vez pelo ADB (veja no celular).");
            status.setTextColor(0xFFFBBF24);
            activate.setVisibility(View.VISIBLE);
            activate.requestFocus();
        }
        String e = App.lastError(this);
        err.setText(e == null ? "" : "Último erro (mande uma foto disto):\n" + e);
    }
}
