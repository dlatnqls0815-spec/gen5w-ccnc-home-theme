package io.github.k8home;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;

/**
 * 1.0.27: 에뮬레이터 전용 가짜 순정 내비 지도 화면. 에뮬레이터엔 순정 내비(com.mnsoft.navi)가 없어 테마에서 지도를 눌러도
 * 하단바·지도 분할 칸을 볼 수 없었다 → 이 화면을 순정 지도(StockNavigation.MAP)로 여겨(StockNavigation.foreground)
 * 실제 NavBarService 하단바·분할 칸이 그 위에 붙는다. 차(에뮬레이터 아님)에서는 바로 닫힌다.
 */
public final class EmuNaviActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!EmuStock.on()) {
            finish();
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        setContentView(new FakeMap(this));
    }

    /** 지도처럼 보이는 그림(도로·경로·내 차 화살표·안내 글자). 실제 내비 그림은 차에서만. */
    private static final class FakeMap extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        FakeMap(Context context) {
            super(context);
        }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            float u = h / 720f;
            canvas.drawColor(Color.rgb(36, 41, 48));
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(44, 58, 50));   // 공원
            canvas.drawRect(w * 0.08f, h * 0.10f, w * 0.30f, h * 0.38f, paint);
            paint.setColor(Color.rgb(32, 52, 74));   // 강
            canvas.drawRect(0, h * 0.62f, w, h * 0.70f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(Color.rgb(70, 78, 88));   // 작은 길
            paint.setStrokeWidth(10 * u);
            for (int i = 1; i < 10; i++) canvas.drawLine(w * i / 10f, 0, w * i / 10f - 120 * u, h, paint);
            for (int i = 1; i < 5; i++) canvas.drawLine(0, h * i / 5f, w, h * i / 5f + 40 * u, paint);
            paint.setColor(Color.rgb(120, 110, 80));   // 큰 길
            paint.setStrokeWidth(22 * u);
            canvas.drawLine(0, h * 0.46f, w, h * 0.40f, paint);
            canvas.drawLine(w * 0.42f, 0, w * 0.36f, h, paint);
            Path route = new Path();   // 경로
            route.moveTo(w * 0.37f, h * 0.88f);
            route.lineTo(w * 0.385f, h * 0.44f);
            route.lineTo(w * 0.62f, h * 0.415f);
            route.lineTo(w * 0.66f, h * 0.12f);
            paint.setColor(Color.rgb(56, 150, 255));
            paint.setStrokeWidth(16 * u);
            paint.setStrokeJoin(Paint.Join.ROUND);
            canvas.drawPath(route, paint);
            Path car = new Path();   // 내 차
            float cx = w * 0.375f, cy = h * 0.70f;
            car.moveTo(cx, cy - 34 * u);
            car.lineTo(cx + 24 * u, cy + 26 * u);
            car.lineTo(cx, cy + 12 * u);
            car.lineTo(cx - 24 * u, cy + 26 * u);
            car.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.WHITE);
            canvas.drawPath(car, paint);
            paint.setColor(Color.argb(200, 20, 24, 28));   // 회전 안내 상자(왼쪽 위)
            canvas.drawRect(24 * u, 24 * u, 380 * u, 150 * u, paint);
            paint.setColor(Color.WHITE);
            paint.setTextSize(44 * u);
            canvas.drawText("↱ 300m", 48 * u, 86 * u, paint);
            paint.setTextSize(28 * u);
            paint.setColor(Color.rgb(190, 196, 204));
            canvas.drawText("테헤란로 방면 우회전", 48 * u, 128 * u, paint);
            paint.setTextSize(24 * u);
            paint.setColor(Color.rgb(240, 163, 94));
            canvas.drawText("에뮬레이터 가짜 내비 (실제 지도는 차에서)", 24 * u, h * 0.60f, paint);
        }
    }
}
