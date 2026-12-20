package io.github.k8widgettest;

import android.app.Activity;
import android.os.Bundle;
import android.widget.*;
import android.view.*;
import android.graphics.Color;
import kr.blackr.split.addons.AddonDiscovery;
import kr.blackr.split.addons.AddonSession;
import java.util.*;

public class WidgetTest extends Activity {
    final List<AddonSession> active = new ArrayList<>();
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (!android.os.Build.FINGERPRINT.startsWith("generic") &&
                !android.os.Build.HARDWARE.matches("goldfish|ranchu")) { finish(); return; }
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        row.setBackgroundColor(0xff101315);
        setContentView(row);
        String only = getIntent().getStringExtra("only");
        int cardW = getIntent().getBooleanExtra("side_climate", false) ? 540 : 616;
        for (String id : new String[]{"k8.lyrics","k8.hybrid","k8.weather","k8.mydrive","k8.vehicle"}) {
            if (only != null && !only.equals(id)) continue;
            for (AddonDiscovery.Addon addon : AddonDiscovery.find(this)) {
                if (!addon.key().endsWith("#" + id)) continue;
                FrameLayout slot = new FrameLayout(this);
                row.addView(slot, cardW, 602);
                final TextView text = new TextView(this);
                text.setText(id);
                text.setTextColor(Color.WHITE);
                slot.addView(text);
                AddonSession s = new AddonSession(this, addon, slot, new AddonSession.Listener() {
                    public void onStatus(String value) {
                        text.setText(value);
                        android.util.Log.i("K8WidgetTest", "status=" + value);
                    }
                });
                active.add(s);
                s.start();
            }
        }
        android.util.Log.i("K8WidgetTest","widgets=" + active.size());
    }
    @Override public void onDestroy() {
        for (AddonSession s : active) s.close();
        super.onDestroy();
    }
}
