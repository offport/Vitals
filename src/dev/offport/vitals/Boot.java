package dev.offport.vitals;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class Boot extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        try { c.startForegroundService(new Intent(c, Sampler.class)); } catch (Exception ignored) { }
    }
}
