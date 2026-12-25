package io.github.k8home;

import android.widget.RemoteViews;
import org.json.JSONObject;

public final class HybridWidget extends SplitWidget {
    // Stock RightScreenHome z/a UD table (cols 0..3: engine-wheel, motor-wheel, engine-motor, motor-battery).
    private static final int[][] FLOW = {
        {1, 1, 1, 1}, {0, 0, 0, 0}, {0, 3, 0, 3}, {2, 3, 0, 3},
        {2, 0, 0, 0}, {0, 0, 2, 2}, {0, 2, 0, 2}, {3, 0, 0, 0},
        {2, 0, 2, 2}, {0, 3, 2, 2}, {0, 2, 2, 2}, {3, 2, 0, 2}
    };

    private static volatile int lastKnownMode = -1;
    private StockHybrid hybrid;
    private int currentMode = -1;
    private String sentAnimSig;
    private String lastSnapJson;
    private int qEw, qWm, qMb, qEb;
    private int lEwFwd, lEwRev, lWmFwd, lWmRev, lMbFwd, lMbRev, lEbRev;

    @Override String page() { return "hybrid"; }
    @Override boolean useJpeg() { return true; }
    @Override boolean drawOnlyWhenChanged() { return true; }
    @Override boolean allowInstantCache() { return true; }
    @Override String layoutName() { return "k8_split_hybrid"; }
    @Override String hmgLayoutName() { return "k8_split_hybrid_540"; }
    @Override String narrowLayoutName() { return "k8_split_hybrid_narrow"; }
    // Background is static between data updates; native ViewFlipper drives 20fps energy flow dots.
    @Override long pollIntervalMs() { return 1500; }

    @Override void onOpen() {
        String pkg = getPackageName();
        qEw = getResources().getIdentifier("hy_q_ew", "id", pkg);
        qWm = getResources().getIdentifier("hy_q_wm", "id", pkg);
        qMb = getResources().getIdentifier("hy_q_mb", "id", pkg);
        qEb = getResources().getIdentifier("hy_q_eb", "id", pkg);
        lEwFwd = getResources().getIdentifier("hy_anim_ew_fwd", "layout", pkg);
        lEwRev = getResources().getIdentifier("hy_anim_ew_rev", "layout", pkg);
        lWmFwd = getResources().getIdentifier("hy_anim_wm_fwd", "layout", pkg);
        lWmRev = getResources().getIdentifier("hy_anim_wm_rev", "layout", pkg);
        lMbFwd = getResources().getIdentifier("hy_anim_mb_fwd", "layout", pkg);
        lMbRev = getResources().getIdentifier("hy_anim_mb_rev", "layout", pkg);
        lEbRev = getResources().getIdentifier("hy_anim_eb_rev", "layout", pkg);
        currentMode = isDemo() ? 3 : lastKnownMode;
        sentAnimSig = null;
        lastSnapJson = null;
    }

    @Override void onClose() {
        currentMode = -1;
        sentAnimSig = null;
        lastSnapJson = null;
    }

    @Override void startData() {
        hybrid = new StockHybrid(this, new Runnable() {
            @Override public void run() {
                ui.post(new Runnable() {
                    @Override public void run() { update(); }
                });
            }
        });
        hybrid.start();
        update();
    }

    private void update() {
        if (hybrid == null) return;
        JSONObject snap = hybrid.snapshot();
        currentMode = snap.has("failure") ? -1 : snap.optInt("mode", -1);
        if (currentMode >= 0) lastKnownMode = currentMode;
        String json = snap.toString();
        if (json.equals(lastSnapJson)) return;
        lastSnapJson = json;
        js("hybrid(" + quote(json) + ")");
        requestDraw(35);
    }

    @Override void stopData() {
        if (hybrid != null) hybrid.stop();
        hybrid = null;
    }

    private int[] activeDirs() {
        int[] row = (currentMode >= 0 && currentMode < FLOW.length) ? FLOW[currentMode] : FLOW[1];
        int ew = row[0] == 2 ? 1 : row[0] == 3 ? -1 : 0;
        int wm = row[1] == 2 ? 1 : row[1] == 3 ? -1 : 0;
        int mb = row[3] == 2 ? 1 : row[3] == 3 ? -1 : 0;
        int eb = row[2] == 2 ? -1 : 0;
        return new int[]{ew, wm, mb, eb};
    }

    private String animSig(int[] d) {
        return d[0] + "," + d[1] + "," + d[2] + "," + d[3];
    }

    @Override boolean forceSend() {
        return !animSig(activeDirs()).equals(sentAnimSig);
    }

    @Override void configure(RemoteViews views, int imageId) {
        int[] d = activeDirs();
        String sig = animSig(d);
        if (sig.equals(sentAnimSig)) return;
        sentAnimSig = sig;
        String pkg = getPackageName();
        views.removeAllViews(qEw);
        views.removeAllViews(qWm);
        views.removeAllViews(qMb);
        views.removeAllViews(qEb);
        if (d[0] == 1 && lEwFwd != 0) views.addView(qEw, new RemoteViews(pkg, lEwFwd));
        else if (d[0] == -1 && lEwRev != 0) views.addView(qEw, new RemoteViews(pkg, lEwRev));
        if (d[1] == 1 && lWmFwd != 0) views.addView(qWm, new RemoteViews(pkg, lWmFwd));
        else if (d[1] == -1 && lWmRev != 0) views.addView(qWm, new RemoteViews(pkg, lWmRev));
        if (d[2] == 1 && lMbFwd != 0) views.addView(qMb, new RemoteViews(pkg, lMbFwd));
        else if (d[2] == -1 && lMbRev != 0) views.addView(qMb, new RemoteViews(pkg, lMbRev));
        if (d[3] == -1 && lEbRev != 0) views.addView(qEb, new RemoteViews(pkg, lEbRev));
    }
}
