package com.isaque.projetormouse;

import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.text.Normalizer;

/**
 * Roda fora do app, com permissão de "shell" (iniciado pelo ADB via app_process).
 * Lê comandos linha a linha e injeta toques e teclas de verdade, sem atraso.
 *   t x y            toque
 *   l x y            toque longo
 *   w x1 y1 x2 y2 ms arrastar (rolar)
 *   k código         tecla
 *   x texto          digitar
 */
public class Injector {

    private static Object im;
    private static Method inject;

    public static void main(String[] args) {
        try {
            try {
                im = Class.forName("android.hardware.input.InputManagerGlobal").getMethod("getInstance").invoke(null);
            } catch (Throwable t) {
                im = Class.forName("android.hardware.input.InputManager").getMethod("getInstance").invoke(null);
            }
            inject = im.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
        } catch (Throwable e) {
            System.out.println("FAIL " + e);
            System.out.flush();
            return;
        }
        System.out.println("READY");
        System.out.flush();
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(System.in, "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) {
                try { handle(line.trim()); } catch (Throwable e) { System.out.println("ERR " + e); }
            }
        } catch (Throwable ignored) { }
    }

    private static void handle(String line) throws Exception {
        if (line.isEmpty()) return;
        String[] p = line.split(" ", 2);
        String a = p.length > 1 ? p[1] : "";
        String[] n = a.split(" ");
        switch (p[0]) {
            case "t": swipe(f(n[0]), f(n[1]), f(n[0]), f(n[1]), 40); break;
            case "l": swipe(f(n[0]), f(n[1]), f(n[0]), f(n[1]), 800); break;
            case "w": swipe(f(n[0]), f(n[1]), f(n[2]), f(n[3]), (long) f(n[4])); break;
            case "k": key(Integer.parseInt(n[0])); break;
            case "x": text(a); break;
        }
    }

    private static float f(String s) { return Float.parseFloat(s); }

    private static void send(InputEvent e) throws Exception { inject.invoke(im, e, 0); }

    private static void motion(long down, int action, float x, float y) throws Exception {
        MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        send(e);
        e.recycle();
    }

    private static void swipe(float x1, float y1, float x2, float y2, long ms) throws Exception {
        long down = SystemClock.uptimeMillis();
        motion(down, MotionEvent.ACTION_DOWN, x1, y1);
        int steps = (x1 == x2 && y1 == y2) ? 1 : 12;
        for (int i = 1; i <= steps; i++) {
            Thread.sleep(Math.max(1, ms / steps));
            float k = i / (float) steps;
            motion(down, MotionEvent.ACTION_MOVE, x1 + (x2 - x1) * k, y1 + (y2 - y1) * k);
        }
        motion(down, MotionEvent.ACTION_UP, x2, y2);
    }

    private static void key(int code) throws Exception {
        long now = SystemClock.uptimeMillis();
        send(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD));
        send(new KeyEvent(now, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD));
    }

    private static void text(String s) throws Exception {
        KeyCharacterMap kcm = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD);
        String plain = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        for (char c : plain.toCharArray()) {
            KeyEvent[] evs = kcm.getEvents(new char[]{c});
            if (evs == null) continue;
            for (KeyEvent e : evs) send(e);
        }
    }
}
