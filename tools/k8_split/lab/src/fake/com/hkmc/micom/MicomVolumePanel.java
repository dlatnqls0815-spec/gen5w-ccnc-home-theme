package com.hkmc.micom;

import android.view.View;

/** Emulator lab stand-in for the K8 stock volume toast (system_server). Draws a plain "stock" box. */
public class MicomVolumePanel {
    public View mView;
    public String lastShown = "";
    public final k8lab.StockBox box;
    public MicomVolumePanel(android.content.Context c) { box = new k8lab.StockBox(c, "순정 음량", 560, 120, 680, 520); mView = box.view; }
    public void onShowVolumeChangedNew(int value, int icon, int unused, int label, int min, int max, int mute) {
        String name;
        try { name = mView.getResources().getString(label); } catch (RuntimeException e) { name = "?"; }
        lastShown = "순정 음량 " + name + " " + (mute == 2 ? "음소거" : String.valueOf(value));
        box.show(lastShown);
    }
    public void onShowVolumeChanged(int stream, int flags) {
        lastShown = "순정 음량(예전) " + ((flags & 2) != 0 ? "음소거" : "stream " + stream);
        box.show(lastShown);
    }
}
