package com.isaque.projetormouse;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.provider.Settings;

/** Reativa o serviço sozinho (precisa da permissão dada uma vez via ADB). */
public class BootReceiver extends BroadcastReceiver {

    static final String COMPONENT = "com.isaque.projetormouse/com.isaque.projetormouse.MouseService";

    @Override
    public void onReceive(Context c, Intent i) {
        ensureEnabled(c);
    }

    static boolean canSelfEnable(Context c) {
        return c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED;
    }

    /** Liga o serviço direto nas configurações do sistema. */
    static void ensureEnabled(Context c) {
        if (!canSelfEnable(c)) return;
        try {
            String cur = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (cur == null || !cur.contains(COMPONENT)) {
                String val = (cur == null || cur.isEmpty()) ? COMPONENT : cur + ":" + COMPONENT;
                Settings.Secure.putString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, val);
            }
            Settings.Secure.putInt(c.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
        } catch (Throwable e) {
            App.saveError(c, e);
        }
    }
}
