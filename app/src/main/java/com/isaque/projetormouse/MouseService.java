package com.isaque.projetormouse;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Coração do app: liga junto com o projetor (o Android reinicia serviços de
 * acessibilidade no boot), sobe o servidor web, mostra o QR e move o cursor.
 */
public class MouseService extends AccessibilityService implements WebServer.Handler {

    public static final int PORT = 8080;
    static volatile MouseService instance;

    private static final String[] MIRROR_WORDS = {
            "mirror", "espelh", "miracast", "airplay", "airscreen", "eshare", "cast",
            "screen share", "projeção", "projecao", "tela", "screen", "wifi display", "display"
    };

    private final Handler ui = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private WebServer server;
    private int screenW, screenH;
    private float cx, cy;

    private View cursor;
    private WindowManager.LayoutParams cursorLp;
    private LinearLayout qrBox;
    private ImageView qrImage;
    private TextView qrText;
    private String shownUrl = "";

    private final Runnable hideCursor = new Runnable() {
        @Override public void run() { if (cursor != null) cursor.setVisibility(View.GONE); }
    };
    private final Runnable refreshQr = new Runnable() {
        @Override public void run() {
            try {
                if (qrBox != null && qrBox.getVisibility() == View.VISIBLE) {
                    updateQr();
                    ui.postDelayed(this, 4000);
                }
            } catch (Throwable e) { App.saveError(MouseService.this, e); }
        }
    };

    // ---------------- ciclo de vida ----------------
    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        try {
            start();
        } catch (Throwable e) {
            App.saveError(this, e);
        }
    }

    private void start() {
        instance = this;
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        screenW = dm.widthPixels;
        screenH = dm.heightPixels;
        cx = screenW / 2f;
        cy = screenH / 2f;
        server = new WebServer(PORT, this);
        server.start();
        try { createCursor(); } catch (Throwable e) { App.saveError(this, e); }
        try { createQrBox(); } catch (Throwable e) { App.saveError(this, e); }
        showQr(true);
    }

    @Override
    public void onDestroy() {
        instance = null;
        if (server != null) server.stop();
        try { if (cursor != null) wm.removeView(cursor); } catch (Exception ignored) { }
        try { if (qrBox != null) wm.removeView(qrBox); } catch (Exception ignored) { }
        super.onDestroy();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { }

    // ---------------- endereço ----------------
    public static String getUrl() {
        String ip = getIp();
        return ip == null ? null : "http://" + ip + ":" + PORT;
    }

    static String getIp() {
        try {
            String fallback = null;
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            if (ifs == null) return null;
            for (NetworkInterface ni : Collections.list(ifs)) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress()) continue;
                    String name = ni.getName().toLowerCase(Locale.US);
                    if (name.startsWith("wlan") || name.startsWith("eth")) return a.getHostAddress();
                    if (fallback == null) fallback = a.getHostAddress();
                }
            }
            return fallback;
        } catch (Exception e) {
            return null;
        }
    }

    static Bitmap qrBitmap(String text, int px) {
        boolean[][] m = QrCode.encode(text);
        int n = m.length, quiet = 3, total = n + quiet * 2;
        int scale = Math.max(1, px / total);
        Bitmap bmp = Bitmap.createBitmap(total * scale, total * scale, Bitmap.Config.ARGB_8888);
        bmp.eraseColor(Color.WHITE);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint();
        p.setColor(Color.BLACK);
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++)
                if (m[y][x]) c.drawRect((x + quiet) * scale, (y + quiet) * scale,
                        (x + quiet + 1) * scale, (y + quiet + 1) * scale, p);
        return bmp;
    }

    // ---------------- sobreposições na tela ----------------
    private WindowManager.LayoutParams overlayParams() {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        return lp;
    }

    private void createCursor() {
        final int size = Math.max(36, screenH / 22);
        cursor = new View(this) {
            final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
            final Path path = new Path();
            {
                fill.setColor(Color.WHITE);
                stroke.setColor(Color.BLACK);
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeWidth(size / 14f);
                stroke.setStrokeJoin(Paint.Join.ROUND);
                float s = size;
                float o = size / 14f;
                path.moveTo(o, o);
                path.lineTo(o, s * 0.85f);
                path.lineTo(s * 0.27f, s * 0.64f);
                path.lineTo(s * 0.44f, s * 0.97f);
                path.lineTo(s * 0.58f, s * 0.90f);
                path.lineTo(s * 0.42f, s * 0.58f);
                path.lineTo(s * 0.72f, s * 0.58f);
                path.close();
            }
            @Override protected void onDraw(Canvas c) {
                c.drawPath(path, fill);
                c.drawPath(path, stroke);
            }
        };
        cursorLp = overlayParams();
        cursorLp.width = size;
        cursorLp.height = size;
        cursorLp.x = (int) cx;
        cursorLp.y = (int) cy;
        cursor.setVisibility(View.GONE);
        wm.addView(cursor, cursorLp);
    }

    private void createQrBox() {
        qrBox = new LinearLayout(this);
        qrBox.setOrientation(LinearLayout.VERTICAL);
        qrBox.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = screenH / 40;
        qrBox.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xEE111827);
        bg.setCornerRadius(pad);
        qrBox.setBackground(bg);

        TextView title = new TextView(this);
        title.setText("📱 Controle pelo celular");
        title.setTextColor(Color.WHITE);
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, screenH / 32f);
        title.setGravity(Gravity.CENTER);
        qrBox.addView(title);

        qrImage = new ImageView(this);
        int qrPx = screenH / 3;
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(qrPx, qrPx);
        ilp.topMargin = pad / 2;
        ilp.bottomMargin = pad / 2;
        qrBox.addView(qrImage, ilp);

        qrText = new TextView(this);
        qrText.setTextColor(0xFFD1D5DB);
        qrText.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, screenH / 45f);
        qrText.setGravity(Gravity.CENTER);
        qrBox.addView(qrText);

        WindowManager.LayoutParams lp = overlayParams();
        lp.gravity = Gravity.BOTTOM | Gravity.RIGHT;
        lp.x = pad;
        lp.y = pad;
        qrBox.setVisibility(View.GONE);
        wm.addView(qrBox, lp);
    }

    private void updateQr() {
        String url = getUrl();
        if (url == null) {
            shownUrl = "";
            qrImage.setImageBitmap(null);
            qrText.setText("Conectando ao Wi-Fi…");
            return;
        }
        if (!url.equals(shownUrl)) {
            shownUrl = url;
            qrImage.setImageBitmap(qrBitmap(url, screenH / 3));
            qrText.setText("Aponte a câmera do celular\n" + url.replace("http://", ""));
        }
    }

    void showQr(final boolean show) {
        ui.post(new Runnable() {
            @Override public void run() {
                try {
                    if (qrBox == null) return;
                    if (show) {
                        shownUrl = "";
                        updateQr();
                        qrBox.setVisibility(View.VISIBLE);
                        ui.removeCallbacks(refreshQr);
                        ui.postDelayed(refreshQr, 4000);
                    } else {
                        qrBox.setVisibility(View.GONE);
                    }
                } catch (Throwable e) { App.saveError(MouseService.this, e); }
            }
        });
    }

    // ---------------- servidor ----------------
    @Override
    public WebServer.Response onHttp(String path) {
        if (path.startsWith("/apps")) {
            return new WebServer.Response("application/json; charset=utf-8",
                    appsJson().getBytes(Charset.forName("UTF-8")));
        }
        if (path.equals("/") || path.startsWith("/?") || path.startsWith("/index")) {
            try {
                InputStream in = getAssets().open("remote.html");
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
                in.close();
                return new WebServer.Response("text/html; charset=utf-8", b.toByteArray());
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    @Override
    public void onClientsChanged(int count) {
        if (count > 0) showQr(false);
    }

    @Override
    public void onMessage(final String msg) {
        ui.post(new Runnable() {
            @Override public void run() {
                try { command(msg); } catch (Throwable e) { App.saveError(MouseService.this, e); }
            }
        });
    }

    private void command(String msg) {
        String[] p = msg.split(" ", 2);
        String cmd = p[0];
        String arg = p.length > 1 ? p[1] : "";
        switch (cmd) {
            case "m": {
                String[] d = arg.split(" ");
                move(Float.parseFloat(d[0]), Float.parseFloat(d[1]));
                break;
            }
            case "c": tap(60); break;
            case "l": tap(800); break;
            case "s": scroll(Float.parseFloat(arg)); break;
            case "b": performGlobalAction(GLOBAL_ACTION_BACK); break;
            case "h": performGlobalAction(GLOBAL_ACTION_HOME); break;
            case "r": performGlobalAction(GLOBAL_ACTION_RECENTS); break;
            case "v+": volume(AudioManager.ADJUST_RAISE); break;
            case "v-": volume(AudioManager.ADJUST_LOWER); break;
            case "t": typeText(arg); break;
            case "enter": pressEnter(); break;
            case "qr": showQr(qrBox == null || qrBox.getVisibility() != View.VISIBLE); break;
            case "open": openApp(arg); break;
            case "mirror": mirror(); break;
        }
    }

    // ---------------- ações ----------------
    private void showCursor() {
        if (cursor == null) return;
        cursor.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideCursor);
        ui.postDelayed(hideCursor, 15000);
    }

    private void move(float dx, float dy) {
        float k = screenW / 1280f; // mesma sensação em qualquer resolução
        cx = Math.max(0, Math.min(screenW - 1, cx + dx * k));
        cy = Math.max(0, Math.min(screenH - 1, cy + dy * k));
        if (cursorLp != null) {
            cursorLp.x = (int) cx;
            cursorLp.y = (int) cy;
            try { wm.updateViewLayout(cursor, cursorLp); } catch (Exception ignored) { }
        }
        showCursor();
    }

    private void tap(long duration) {
        showCursor();
        Path path = new Path();
        path.moveTo(cx, cy);
        dispatch(path, duration);
    }

    private void scroll(float dy) {
        showCursor();
        float dist = Math.max(-screenH * 0.4f, Math.min(screenH * 0.4f, dy * 3));
        float startY = Math.max(10, Math.min(screenH - 10, cy));
        float endY = Math.max(1, Math.min(screenH - 1, startY + dist));
        Path path = new Path();
        path.moveTo(cx, startY);
        path.lineTo(cx, endY);
        dispatch(path, 250);
    }

    private void dispatch(Path path, long duration) {
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, duration))
                .build();
        dispatchGesture(g, null, null);
    }

    private void volume(int dir) {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI);
    }

    private AccessibilityNodeInfo focusedInput() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        return root == null ? null : root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
    }

    private void typeText(String text) {
        AccessibilityNodeInfo node = focusedInput();
        if (node == null) {
            server.broadcast("toast Toque primeiro no campo de texto do projetor");
            return;
        }
        CharSequence current = node.getText();
        boolean hint = Build.VERSION.SDK_INT >= 26 && node.isShowingHintText();
        String base = (current == null || hint) ? "" : current.toString();
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, base + text);
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
    }

    private void pressEnter() {
        AccessibilityNodeInfo node = focusedInput();
        if (node != null && Build.VERSION.SDK_INT >= 30) {
            node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
        }
    }

    private List<ResolveInfo> launchables() {
        PackageManager pm = getPackageManager();
        List<ResolveInfo> all = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String cat : new String[]{Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER}) {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(cat);
            for (ResolveInfo r : pm.queryIntentActivities(i, 0)) {
                String pkg = r.activityInfo.packageName;
                if (pkg.equals(getPackageName()) || !seen.add(pkg)) continue;
                all.add(r);
            }
        }
        return all;
    }

    private String appsJson() {
        PackageManager pm = getPackageManager();
        List<String[]> list = new ArrayList<>();
        for (ResolveInfo r : launchables()) {
            list.add(new String[]{r.loadLabel(pm).toString(), r.activityInfo.packageName});
        }
        Collections.sort(list, (a, b) -> a[0].compareToIgnoreCase(b[0]));
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"n\":\"").append(esc(list.get(i)[0])).append("\",\"p\":\"")
              .append(esc(list.get(i)[1])).append("\"}");
        }
        return sb.append(']').toString();
    }

    private static String esc(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private boolean openApp(String pkg) {
        PackageManager pm = getPackageManager();
        Intent i = pm.getLaunchIntentForPackage(pkg);
        if (i == null) i = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) return false;
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        startActivity(i);
        return true;
    }

    /** Procura o app de espelhamento que vem no projetor e abre ele. */
    private void mirror() {
        PackageManager pm = getPackageManager();
        ResolveInfo best = null;
        int bestScore = Integer.MAX_VALUE;
        for (ResolveInfo r : launchables()) {
            String hay = (r.loadLabel(pm) + " " + r.activityInfo.packageName).toLowerCase(Locale.ROOT);
            for (int w = 0; w < MIRROR_WORDS.length; w++) {
                if (hay.contains(MIRROR_WORDS[w])) {
                    boolean system = (r.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                    int score = w * 2 + (system ? 0 : 1);
                    if (score < bestScore) { bestScore = score; best = r; }
                    break;
                }
            }
        }
        if (best != null && openApp(best.activityInfo.packageName)) {
            server.broadcast("mirror ok " + best.loadLabel(pm));
        } else {
            server.broadcast("mirror none");
        }
    }
}
