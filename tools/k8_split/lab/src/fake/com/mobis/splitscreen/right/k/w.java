package com.mobis.splitscreen.right.k;

/** Emulator lab stand-in for the K8 split service (com.mobis.splitscreen.right.k.w). */
public class w extends com.hkmc.splitaidl.ISplitServiceManager.Stub {
    public final k8lab.StockBox box;
    public w(android.content.Context c) { box = new k8lab.StockBox(c, "순정 연결 카드", 1280, 200, 640, 300); }
    public void showConnectedOSDType(int type, String name) { box.show("순정 " + (type == 2 ? "Android Auto" : "CarPlay") + " 연결 카드\n" + name); }
    public void cancelConnectedOSDType(int type) { box.hide(); }
}
