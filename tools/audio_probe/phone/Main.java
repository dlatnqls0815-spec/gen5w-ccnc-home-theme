package io.github.k8probe.phone;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.media.projection.MediaProjectionManager;
import android.os.*;
import android.view.View;
import android.widget.*;

public final class Main extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Button[] buttons = new Button[3];
    private Button stop;
    private TextView status, history;
    private View graph;
    private LinearLayout page;
    private int selected;
    private String message = "시험할 앱을 선택하세요";
    private static final int MINT = 0xff6fe5d2;

    private TextView label(String text, int size, int color) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(size);
        v.setTextColor(color);
        v.setPadding(0, 16, 0, 12);
        page.addView(v);
        return v;
    }

    public void onCreate(Bundle old) {
        super.onCreate(old);
        if (old != null) selected = old.getInt("selected");
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xff101926);
        scroll.setFitsSystemWindows(true);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int p = (int)(20 * getResources().getDisplayMetrics().density);
        page.setPadding(p,p,p,p);
        scroll.addView(page);
        setContentView(scroll);
        label("K8   /   AUDIO LAB", 13, MINT);
        label("재생 신호 진단", 26, Color.WHITE);
        label("음악을 재생한 뒤 앱을 선택하세요. 녹음과 화면 공유 권한이 필요합니다. 음원과 화면은 저장하지 않습니다.", 15, 0xffbecbdd);
        for (int i = 0; i < buttons.length; i++) {
            final int k = i;
            Button b = buttons[i] = new Button(this);
            b.setAllCaps(false);
            b.setText(i == 2 ? "자체 시험음  ·  5초" : Probe.names[i]);
            b.setOnClickListener(v -> start(k));
            page.addView(b);
        }
        status = label(message, 16, MINT);
        graph = new View(this) {
            final Paint pen = new Paint();
            protected void onDraw(Canvas canvas) {
                Probe probe = Probe.current;
                canvas.drawColor(0xff182739);
                float mid = getHeight()/2f;
                pen.setColor(MINT);
                if (probe == null) {
                    canvas.drawLine(0, mid, getWidth(), mid, pen);
                    return;
                }
                float[] a = probe.peaks;
                float width = getWidth() / (float)a.length;
                for (int i=0; i<a.length; i++) {
                    float h = Math.max(1, mid * (float)Math.sqrt(a[i]));
                    canvas.drawRect(i*width, mid-h, (i+0.72f)*width, mid+h, pen);
                }
            }
        };
        page.addView(graph, -1, 4*p);
        stop = new Button(this);
        stop.setText("측정 종료");
        stop.setOnClickListener(v -> {
            Probe probe = Probe.current;
            if (probe != null) probe.finish("직접 종료");
        });
        page.addView(stop);
        label("최근 측정", 19, Color.WHITE);
        history = label("", 14, 0xffbecbdd);
        label("PCM은 캡처 형식입니다. 신호 감지만으로 무손실 여부를 판단할 수 없습니다.", 14, 0xffbecbdd);
    }

    private void start(int k) {
        selected = k;
        try {
            getPackageManager().getApplicationInfo(Probe.packages[k], 0);
        } catch (PackageManager.NameNotFoundException e) {
            message = Probe.names[k] + " 앱을 찾을 수 없습니다";
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
        else consent();
    }

    private void consent() {
        startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(), 2);
    }

    public void onSaveInstanceState(Bundle state) {
        state.putInt("selected", selected);
        super.onSaveInstanceState(state);
    }

    public void onRequestPermissionsResult(int code, String[] keys, int[] grants) {
        if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) consent();
        else message = "녹음 권한이 필요합니다";
    }

    protected void onActivityResult(int code, int result, Intent data) {
        if (code != 2) return;
        if (result != RESULT_OK || data == null) { message = "공유 취소됨"; return; }
        message = "측정 종료 후 아래 결과를 확인하세요";
        startForegroundService(new Intent(this, Probe.class).putExtra("index", selected).putExtra("grant", data));
    }

    private final Runnable tick = new Runnable() {
        public void run() {
            Probe probe = Probe.current;
            for (Button b : buttons) b.setEnabled(probe == null);
            stop.setEnabled(probe != null);
            status.setText(probe == null ? message : probe.live);
            graph.invalidate();
            if (probe == null) {
                StringBuilder text = new StringBuilder();
                for (int i=0; i<buttons.length; i++)
                    text.append(Probe.names[i]).append("\n").append(getSharedPreferences("measure",0)
                            .getString(Probe.packages[i], "시험 전")).append("\n\n");
                history.setText(text.toString().trim());
            }
            ui.postDelayed(this, probe == null ? 400 : 100);
        }
    };
    protected void onStart() { super.onStart(); Probe.visible = true; tick.run(); }
    protected void onStop() { Probe.visible = false; ui.removeCallbacks(tick); super.onStop(); }
}
