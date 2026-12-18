package com.mobis.voicehandler;

import android.app.Activity;
import android.app.Fragment;
import android.content.res.Resources;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import hmgapi.hook.Bridge;
import k8lab.LabRes;

/**
 * Emulator lab stand-in for the K8 stock voice screen (same class name and view ids as the car).
 * The real HMG hooks fire on Activity.onResume/onPause/onStop and Fragment.onStart; here they are called explicitly.
 */
public class VoiceHandlerActivity extends Activity {
    private static final String P = "com.mobis.voicehandler";
    public static volatile VoiceHandlerActivity current;
    private LabRes res;
    private LinearLayout area;

    @Override public Resources getResources() {
        if (res == null) res = new LabRes(super.getResources());
        return res;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        FrameLayout root = new FrameLayout(this);
        root.setId(LabRes.id(P, "id", "amoeba_full_frame_layout"));
        root.setBackgroundColor(0x99000000);
        LinearLayout panel = new LinearLayout(this);
        panel.setId(LabRes.id(P, "id", "vr_root_layout"));
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(0xff2b3138);
        panel.setGravity(Gravity.CENTER);
        area = new LinearLayout(this);
        area.setId(LabRes.id(P, "id", "amoeba_ptt_area"));
        area.setOrientation(LinearLayout.VERTICAL);
        area.setGravity(Gravity.CENTER);
        panel.addView(area, new LinearLayout.LayoutParams(-1, -2));
        root.addView(panel, new FrameLayout.LayoutParams(640, -1, Gravity.RIGHT));
        setContentView(root);
        current = this;
        scene("main");
    }

    private TextView text(String s, String idName) {
        TextView t = new TextView(this);
        if (idName != null) t.setId(LabRes.id(P, "id", idName));
        t.setTextColor(0xffffffff);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 32);
        t.setGravity(Gravity.CENTER);
        t.setText(s);
        return t;
    }

    /** main = example phrase, dictate = words heard, list = stock result list, guide = "이 장소로 안내할까요?". */
    public void scene(String which) {
        area.removeAllViews();
        String tag;
        if ("dictate".equals(which)) {
            area.addView(text("강남역 근처 주차장 찾아줘", null));
            tag = "Scene_PARTIAL_RESULT";
        } else if ("list".equals(which)) {
            area.addView(text("몇 번째 장소로 안내할까요?", null));
            ListView list = new ListView(this);
            list.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1,
                new String[]{"1. 강남역 공영주차장  1.2km", "2. 강남 파이낸스센터 주차장  1.5km", "3. 역삼역 주차장  2.0km"}));
            area.addView(list, new LinearLayout.LayoutParams(-1, 300));
            tag = "Scene_NAVI_WAY_SELECT";
        } else {
            area.addView(text("\"근처 주유소 찾아줘\"라고 말해 보세요", "menu_button_main0"));
            tag = "Scene_MAINMENU";
        }
        SceneFragment f = new SceneFragment();
        getFragmentManager().beginTransaction().add(f, tag).commitAllowingStateLoss();
    }

    @Override protected void onResume() { super.onResume(); Bridge.after(null, Activity.class, "onResume", this, null); }
    @Override protected void onPause() { Bridge.before(null, Activity.class, "onPause", this); super.onPause(); }
    @Override protected void onStop() { super.onStop(); Bridge.after(null, Activity.class, "onStop", this, null); }
    @Override protected void onDestroy() { if (current == this) current = null; super.onDestroy(); }

    public static class SceneFragment extends Fragment {
        @Override public void onStart() { super.onStart(); Bridge.after(null, Fragment.class, "onStart", this, null); }
    }
}
