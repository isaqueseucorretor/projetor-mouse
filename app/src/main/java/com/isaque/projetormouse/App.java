package com.isaque.projetormouse;

import android.app.Application;
import android.content.Context;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Guarda o último erro para mostrar na tela do app (diagnóstico). */
public class App extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        final Thread.UncaughtExceptionHandler def = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                saveError(App.this, e);
                if (def != null) def.uncaughtException(t, e);
            }
        });
    }

    static void saveError(Context c, Throwable e) {
        try {
            StringWriter sw = new StringWriter();
            e.printStackTrace(new PrintWriter(sw));
            String when = new SimpleDateFormat("dd/MM HH:mm", Locale.US).format(new Date());
            String txt = when + "  " + sw.toString();
            if (txt.length() > 1200) txt = txt.substring(0, 1200);
            c.getSharedPreferences("pm", 0).edit().putString("erro", txt).commit();
        } catch (Throwable ignored) { }
    }

    static String lastError(Context c) {
        return c.getSharedPreferences("pm", 0).getString("erro", null);
    }
}
