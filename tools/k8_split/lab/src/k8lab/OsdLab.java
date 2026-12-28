package k8lab;

import android.os.Handler;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.mobis.splitscreen.right.r.i;
import java.util.ArrayList;
import java.util.List;

/** Runs stock popups through the RightSideOsd stand-in and prints one line per popup (tag K8LAB, "OSD …"). */
final class OsdLab {
    private static final String P = "com.mobis.splitscreen.right";
    private final LabContext c;
    private final Handler ui;
    private final com.mobis.splitscreen.right.a.d ergo = new com.mobis.splitscreen.right.a.d();
    private final i air = new i(), seat = new i(), other = new i(), shared = new i();
    private final TextView airText;
    private final TextView[] ergoItems = new TextView[4];   // 골반, 허리, 전신, 꺼짐
    static volatile int attached;

    OsdLab(LabContext c, Handler ui) {
        this.c = c; this.ui = ui;
        i.setOsd(c, ui);
        FrameLayout av = new FrameLayout(c); av.setId(id("ui_climate_aircleaning_osd_system_ly")); av.setTag("managed");
        airText = text("공기청정 모드를 켰습니다."); av.addView(airText);
        air.setView(av);
        LinearLayout ev = new LinearLayout(c); ev.setOrientation(LinearLayout.VERTICAL); ev.setId(id("ergoseat_osd")); ev.setTag("managed");
        String[] ids = {"ergo_title", "tv_pelvic", "tv_lumbar", "tv_whole_body", "tv_ergo_off"}, ts = {"에르고 모션 시트", "골반", "허리", "전신", "꺼짐"};
        for (int k = 0; k < ids.length; k++) { TextView t = text(ts[k]); t.setId(id(ids[k])); if (k > 0) ergoItems[k - 1] = t; ev.addView(t, new LinearLayout.LayoutParams(-1, 90)); }
        ergo.osd.setView(ev);
        LinearLayout sv = new LinearLayout(c); sv.setId(id("seatposition_osd")); sv.setTag("managed");
        TextView st = text("운전자"); st.setId(id("sp_title")); sv.addView(st);
        View arrow = new View(c); arrow.setId(id("relaxation_tilt_up_arrow")); sv.addView(arrow, new LinearLayout.LayoutParams(20, 20));
        seat.setView(sv);
        TextView ot = text("다른 순정 안내"); ot.setBackgroundColor(0xff20a040); // PeekCam: red = one of ours leaked, green = another stock popup
        other.setView(ot);
        // Another climate notice that carries the hidden air-cleaning part in the same view: must stay visible.
        FrameLayout sh = new FrameLayout(c); sh.setBackgroundColor(0xff20a040); sh.addView(text("다른 공조 안내"));
        FrameLayout part = new FrameLayout(c); part.setId(id("ui_climate_aircleaning_osd_system_ly")); part.setVisibility(View.GONE); sh.addView(part);
        shared.setView(sh);
    }
    private static int id(String n) { return LabRes.id(P, "id", n); }
    private TextView text(String s) {
        TextView t = new TextView(c); t.setText(s); t.setTextColor(0xffffffff); t.setGravity(Gravity.CENTER);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, 36); return t;
    }
    private void open(String kind, int n) {
        if ("ergo".equals(kind)) { 
            // 순정 gc(): 1 꺼짐, 2 골반, 3 허리, 4 전신
            ergo.mSeatPosition = 1 + n % 4;
            int on = new int[] { 3, 0, 1, 2 }[n % 4];
            for (int k = 0; k < 4; k++) ergoItems[k].setSelected(k == on);
            Log.i(Cmd.T, "ergo stock=" + on + " pos=" + ergo.mSeatPosition);
            ergo.aa();
        }
        else if ("air".equals(kind)) { airText.setText(n % 2 == 0 ? "공기청정 모드를 켰습니다." : "공기청정 모드를 껐습니다."); air.show(0, 5000); }
        else if ("seat".equals(kind)) seat.show(0, 5000);
        else if ("other".equals(kind)) other.show(0, 5000);
        else if ("shared".equals(kind)) shared.show(0, 5000);
        else if ("swap".equals(kind)) ergo.osd.W(other.getView());
        else if ("again".equals(kind)) { ergo.osd.hide(1); ergo.aa(); } // gone at once and back before our 0.25s check
        else if ("skip".equals(kind)) air.skipped();
        else if ("prio".equals(kind)) { try { Cmd.run(c, "prio", "on"); } catch (Exception e) { Log.w(Cmd.T, "FAIL", e); } }
        else if ("raw".equals(kind)) air.d(0, 5000, false);
    }
    private i of(String kind) { return "ergo".equals(kind) || "swap".equals(kind) || "again".equals(kind) || "prio".equals(kind) ? ergo.osd : "seat".equals(kind) ? seat : "other".equals(kind) ? other : "shared".equals(kind) ? shared : air; }

    /**
     * osd <kinds, "+" = follow-up without waiting for the first to leave> <repeat> <hold ms> <gap ms>
     * One popup = open every kind of the group in turn (hold ms apart), hide the last, wait gap ms, report.
     */
    void run(final String group, final int repeat, final int hold, final int gap) {
        final String[] kinds = group.split("\\+");
        ui.post(new Runnable() {
            int n;
            @Override public void run() {
                if (n >= repeat) { Log.i(Cmd.T, "OSD done " + group); return; }
                i.reset(); attached = 0;
                final int turn = n++;
                final Runnable self = this;
                for (int k = 0; k < kinds.length; k++) {
                    final int at = k;
                    ui.postDelayed(new Runnable() { @Override public void run() { open(kinds[at], turn + at); } }, (long) k * hold);
                }
                ui.postDelayed(new Runnable() { @Override public void run() { Log.i(Cmd.T, "OSDTOP card=" + Cmd.windowShown("CustomSplitAirNotice") + " alpha=" + i.VM.getAlpha()); of(kinds[kinds.length - 1]).hide(3); } }, (long) kinds.length * hold);
                ui.postDelayed(new Runnable() { @Override public void run() {
                    Log.i(Cmd.T, "OSD " + group + " n=" + turn + " popups=" + kinds.length + " exposed=" + i.exposed + " frames=" + i.frames
                        + " slide=" + i.slideFrames + " on=" + i.stateOn + " off=" + i.stateOff + " hiddenOther=" + i.hiddenOther
                        + " otherMs=" + (i.firstOtherAt == 0 ? -1 : i.firstOtherAt - i.otherShownAt)
                        + " exposedMs=" + (i.firstExposedAt == 0 ? -1 : i.firstExposedAt - i.managedShownAt)
                        + " endAlpha=" + i.VM.getAlpha() + " card=" + Cmd.windowShown("CustomSplitAirNotice"));
                    self.run();
                } }, (long) kinds.length * hold + gap);
            }
        });
    }
}
