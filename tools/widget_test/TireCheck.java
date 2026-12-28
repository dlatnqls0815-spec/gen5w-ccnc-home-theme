package io.github.k8home;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import org.json.JSONObject;

/**
 * 1.0.167: 공기압 칸이 다른 그림(차체·문·창문·연결선·글자·다이얼)과 겹치는 픽셀과 칸 밖으로 나간 글자를 센다.
 * 같은 장면을 '공기압만'·'공기압 빼고' 두 번 그려 비교한다. 배경 장식(글로·링)은 뺀다. 사용: tire_check.py
 */
public final class TireCheck {
    /** 호출한 렌더러 메서드를 보고 공기압 그림만 남기거나 뺀다. */
    private static final class Split extends Canvas {
        boolean tires;
        int badges, clipped;
        final RectF badge = new RectF();
        Split(Bitmap b) { super(b); }
        private boolean show() {
            boolean mine = false;
            for (StackTraceElement e : new Throwable().getStackTrace()) {
                if ("drawHeroBackdrop".equals(e.getMethodName())) return false;
                if ("drawTires".equals(e.getMethodName())) mine = true;
            }
            return mine == tires;
        }
        @Override public void drawRoundRect(RectF r, float x, float y, Paint p) {
            if (!show()) return;
            if (tires && p.getStyle() == Paint.Style.FILL) { badge.set(r); badges++; }
            super.drawRoundRect(r, x, y, p);
        }
        @Override public void drawText(String s, float x, float y, Paint p) {
            if (!show()) return;
            if (tires) {
                android.graphics.Rect b = new android.graphics.Rect();
                p.getTextBounds(s, 0, s.length(), b);
                float w = p.measureText(s), l = p.getTextAlign() == Paint.Align.CENTER ? x - w / 2 : x;
                if (l < badge.left + 3 || l + w > badge.right - 3 || y + b.top < badge.top + 3 || y + b.bottom > badge.bottom - 2) clipped++;
            }
            super.drawText(s, x, y, p);
        }
        @Override public void drawPath(Path a, Paint p) { if (show()) super.drawPath(a, p); }
        @Override public void drawCircle(float x, float y, float r, Paint p) { if (show()) super.drawCircle(x, y, r, p); }
        @Override public void drawLine(float a, float b, float x, float y, Paint p) { if (show()) super.drawLine(a, b, x, y, p); }
        @Override public void drawArc(RectF r, float a, float b, boolean u, Paint p) { if (show()) super.drawArc(r, a, b, u, p); }
    }

    public static void main(String[] args) throws Exception {
        int width = Integer.parseInt(args[0]);
        String all = "door:[1,1,1,1],win:[1,1,1,1],trunk:1,hood:1,sunroof:1,park:1,lamp:[1,0,2],tail:1,brake:1";
        String shut = "door:[0,0,0,0],win:[0,0,0,0],trunk:0,hood:0,sunroof:0,park:0,lamp:[0,0,0],tail:0,brake:0";
        String[] bodies = {all, shut, "door:[-1,-1,-1,-1],win:[-1,-1,-1,-1],trunk:-1",
                "door:[1,0,0,1],win:[0,1,0,0],trunk:1,lamp:[1,0,1]", "door:[0,1,1,0],win:[1,0,0,1],sunroof:1,brake:1"};
        String[] tires = {"tire:[36,36,35,35],tireUnit:psi,tpmsWarn:[0,0,1,0]", "tire:[240,248,180,246],tireUnit:kPa,tpmsWarn:[0,0,1,0]",
                "tire:[2.4,2.5,1.8,2.4],tireUnit:bar,tpmsWarn:[0,0,1,0]", "tire:[36,888,35,-1],tpmsWarn:[0,1,0,1]",
                "tpmsWarn:[1,1,1,1]", "tireSeen:true,tpmsWarn:[-1,-1,-1,-1]", "tpmsWarn:[-1,-1,-1,-1]", "tpmsWarn:[0,1,0,0]"};
        Bitmap a = Bitmap.createBitmap(width, 602, Bitmap.Config.ARGB_8888), b = a.copy(Bitmap.Config.ARGB_8888, true);
        Split ca = new Split(a), cb = new Split(b);
        ca.tires = true;
        float scale = width / 783f;
        boolean wide = width == 616;
        ca.scale(scale, wide ? 602f / 765f : scale);
        cb.scale(scale, wide ? 602f / 765f : scale);
        int[] pa = new int[width * 602], pb = new int[width * 602];
        VehicleRenderer r = new VehicleRenderer();
        int cases = 0, bad = 0;
        for (String lang : new String[]{"ko", "en", "es"}) for (boolean night : new boolean[]{true, false})
            for (String body : bodies) for (String tire : tires) {
                JSONObject d = new JSONObject("{" + body + "," + tire + ",fuel:100,tmin:599,trip:999.9,odo:198194,econ:16.9,hy:{ready:1,mode:1,totalRange:1188}}");
                a.eraseColor(0); b.eraseColor(0);
                ca.badges = ca.clipped = 0;
                float extra = wide ? 0f : 602f / scale - 765f;
                int sa = ca.save(), sb = cb.save();
                r.draw(ca, d, night, lang, extra);
                r.draw(cb, d, night, lang, extra);
                ca.restoreToCount(sa); cb.restoreToCount(sb);
                a.getPixels(pa, 0, width, 0, 0, width, 602);
                b.getPixels(pb, 0, width, 0, 0, width, 602);
                int hit = 0, first = -1;
                for (int i = 0; i < pa.length; i++) if (pa[i] >>> 24 != 0 && pb[i] >>> 24 != 0) { hit++; if (first < 0) first = i; }
                cases++;
                int want = tire.equals("tpmsWarn:[-1,-1,-1,-1]") ? 0 : tire.equals("tpmsWarn:[0,1,0,0]") ? 1 : 4;   // 1.0.195: 못 받는 차는 칸 없음
                if (ca.badges != want) throw new AssertionError("badges " + ca.badges + " want " + want + " " + tire);
                if (hit > 0 || ca.clipped > 0) {
                    bad++;
                    if (bad <= 8) System.out.println("BAD overlap=" + hit + " at " + (first % width) + "," + (first / width)
                            + " clipped=" + ca.clipped + " " + lang + " " + body + " " + tire);
                }
            }
        System.out.println((bad == 0 ? "PASS " : "FAIL ") + "cases=" + cases + " bad=" + bad + " width=" + width);
    }
}
