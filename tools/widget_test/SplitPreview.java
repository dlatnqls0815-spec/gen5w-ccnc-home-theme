package io.github.k8widgettest;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import kr.blackr.split.addons.AddonDiscovery;
import kr.blackr.split.addons.AddonSession;
import kr.blackr.split.hook.StockPanelCover;

/** Visual overlay preview only. It cannot prove how much map a vehicle draws. */
public final class SplitPreview extends Activity {
    private static final int MAP = 1280, PANEL = 640, PANEL_SIDE = 564, TOP = 626;
    private static final String[] IDS = {"k8.hybrid", "k8.weather", "k8.lyrics", "k8.mydrive", "k8.vehicle"};
    private int panelW = PANEL;
    private boolean sideClimate;
    private FakeMap map;
    private FrameLayout slot, panel;
    private final StockPanelCover cover = new StockPanelCover();
    private AddonSession session;
    private Bar bar;
    private boolean expanded = true;
    private int index;
    private float downX, downY;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (!android.os.Build.HARDWARE.matches("goldfish|ranchu")) { finish(); return; }
        LeaseTest.check(this);
        sideClimate = getIntent().getBooleanExtra("side_climate", false);
        panelW = sideClimate ? PANEL_SIDE : PANEL;
        String onlyPage = getIntent().getStringExtra("page");
        if (onlyPage != null) {
            for (int i = 0; i < IDS.length; i++) {
                if (IDS[i].equals(onlyPage) || IDS[i].endsWith("." + onlyPage)) { index = i; break; }
            }
        }
        FrameLayout root = new FrameLayout(this);
        setContentView(root);
        map = new FakeMap(this);
        slot = new FrameLayout(this);
        slot.setBackgroundColor(Color.TRANSPARENT);
        bar = new Bar();
        root.addView(map, MAP + PANEL, 720);
        FrameLayout.LayoutParams side = new FrameLayout.LayoutParams(panelW, TOP);
        side.leftMargin = MAP;
        panel = new FrameLayout(this);
        // Isolate the panel's CLEAR operation just as a separate window does.
        panel.setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        root.addView(panel, side);
        panel.post(new Runnable() {
            public void run() {
                if (!cover.attach(panel, slot, new StockPanelCover.Listener() {
                    public void close() { expanded=false; display(); }
                })) throw new IllegalStateException("panel attach");
            }
        });
        if (!getIntent().getBooleanExtra("hide_bar", false)) {
            FrameLayout.LayoutParams bottom = new FrameLayout.LayoutParams(sideClimate ? (MAP + PANEL_SIDE) : 1920, 720 - TOP);
            bottom.topMargin = TOP;
            root.addView(bar, bottom);
        }
    }

    private void disconnect() {
        if (session != null) session.close();
        session = null;
        slot.removeAllViews();
    }
    @Override protected void onStart() { super.onStart(); if (map != null) display(); }
    @Override protected void onStop() { if (slot != null) disconnect(); super.onStop(); }

    private void display() {
        disconnect();
        panel.setVisibility(expanded ? View.VISIBLE : View.GONE);
        bar.invalidate();
        if (!expanded) return;
        final TextView note = new TextView(this);
        note.setTextColor(Color.WHITE);
        note.setGravity(Gravity.CENTER);
        note.setText("홈 위젯을 찾을 수 없습니다");
        slot.addView(note);
        for (AddonDiscovery.Addon a : AddonDiscovery.find(this)) {
            if (!a.key().startsWith("io.github.k8home/") || !a.key().endsWith("#" + IDS[index])) continue;
            note.setText("불러오는 중");
            session = new AddonSession(this, a, slot, new AddonSession.Listener() {
                @Override public void onStatus(String value) {
                    note.setText(value);
                    slot.post(new Runnable() {
                        @Override public void run() {
                            android.util.Log.i("K8Preview", IDS[index] + " map=" + map.getWidth() +
                                    " panel=" + panel.getLeft() + "," + panel.getWidth() + "x" + panel.getHeight()
                                    + " card=" + slot.getLeft() + "," + slot.getTop() + "," + slot.getWidth() + "x" + slot.getHeight());
                        }
                    });
                }
            });
            session.start();
            break;
        }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { downX=e.getX(); downY=e.getY(); }
        if (e.getActionMasked() != MotionEvent.ACTION_UP) return true;
        float dx=e.getX()-downX, dy=e.getY()-downY;
        if (downY >= TOP) {
            if (downX < 150) { finish(); return true; }
            if (downX < 310) {
                startActivity(new Intent().setClassName("io.github.k8home","io.github.k8home.HomeActivity"));
                finish();
                return true;
            }
            if (downX < 470 || downX >= MAP) { expanded=!expanded; display(); }
        } else if (expanded && downX >= MAP && downY >= 12) {
            if (dx > 65 && dx > Math.abs(dy)) expanded = false;
            else index=(index+(dy > 45 ? IDS.length-1 : 1))%IDS.length;
            display();
        } else if (!expanded && downX >= MAP) {
            expanded=true;
            display();
        }
        return true;
    }

    /** Stand-in bar, using the Blackr 1.0.4 height. No HMG hooks are loaded. */
    private final class Bar extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Bar() { super(SplitPreview.this); }
        private void text(Canvas c,String s,int x,int size,int color) {
            p.setColor(color); p.setTextSize(size); c.drawText(s,x,53,p);
        }
        @Override protected void onDraw(Canvas c) {
            c.drawColor(0xff232d35);
            p.setStrokeWidth(4); p.setColor(Color.WHITE);
            c.drawLine(82,27,66,42,p); c.drawLine(66,42,82,57,p);
            p.setStyle(Paint.Style.STROKE);
            Path home = new Path();
            home.moveTo(210,40); home.lineTo(231,22); home.lineTo(252,40);
            home.lineTo(252,61); home.lineTo(210,61); home.close(); c.drawPath(home,p);
            for (int y=30;y<=54;y+=12) c.drawLine(366,y,402,y,p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xff141e26); c.drawRoundRect(new RectF(510,7,1418,78),36,36,p);
            text(c,"20.0 km",558,31,Color.WHITE);
            text(c,"오전 11:06",730,28,0xffc8d8e2);
            text(c,"│",922,28,0xff71818c);
            text(c,"테헤란로 방면",983,30,Color.WHITE);
            p.setColor(0xff384752); c.drawRect(MAP,0,1920,85,p);
            text(c,expanded ? "분할 닫기" : "분할 열기",1490,28,Color.WHITE);
            if (expanded) for(int i=0;i<IDS.length;i++){
                p.setColor(i==index?0xff74d6ff:0xff83939f);
                c.drawCircle(1770+i*32,43,i==index?8:6,p);
            }
        }
    }
}
