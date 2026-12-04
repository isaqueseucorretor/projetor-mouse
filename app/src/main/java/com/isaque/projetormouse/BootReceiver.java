package com.isaque.projetormouse;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Liga o controle sozinho quando o projetor liga. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        try { MouseService.startMe(c); } catch (Throwable e) { App.saveError(c, e); }
    }
}
