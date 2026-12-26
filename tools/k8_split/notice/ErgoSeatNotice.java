package kr.blackr.split.hook;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * K8 1.0.80: Read-only, fail-closed right-hand popup restyle for the stock Ergo-Motion Seat OSD
 * (RightScreenHome SS_OSD_Window -> id/ergoseat_osd / id/ergoseat_osd_navi).
 *
 * Shows all 4 functions simultaneously (골반 · 허리 · 전신 · 꺼짐) and highlights the currently
 * selected function in vivid accent color while keeping the stock owner's timing & dismissal.
 */
final class ErgoSeatNotice {
    private static final String SPLIT_PKG = "com.mobis.splitscreen.right";
    private static final String[] ITEM_IDS = { "tv_pelvic", "tv_lumbar", "tv_whole_body", "tv_ergo_off" };
    private static final String[] DEFAULT_LABELS = { "골반", "허리", "전신", "꺼짐" };

    private ViewGroup source;
    private ViewGroup host;
    private LinearLayout card;
    private TextView[] pillViews;
    private TextView guideView;
    private FrameLayout shell;
    private BluetoothNoticeWindow port;
    private View stockRoot;
    private final java.util.ArrayList<View> hiddenChildren = new java.util.ArrayList<View>();
    private final java.util.ArrayList<Float> childAlphas = new java.util.ArrayList<Float>();
    private ViewGroup blockedSource;
    private Runnable visibilityDeadline;
    private boolean stockSuppressed;
    private boolean rendered;
    private long lastDrawAt;
    private boolean exiting;
    private boolean topOwned;
    private String lastSignature = "";
    private int lastInset = -1;
    private boolean lastLight;

    void update(View window, int rightInset) {
        try {
            updateChecked(window, rightInset, 635, true);
        } catch (RuntimeException | LinkageError failure) {
            failClosed();
        }
    }

    private void failClosed() {
        ViewGroup failed = source;
        clear();
        blockedSource = failed;
    }

    private void updateChecked(View window, int rightInset, int requestedHeight, boolean requestedRounded) {
        if (window == null) {
            clear();
            blockedSource = null;
            return;
        }
        ViewGroup next = findErgoRoot(window);
        if (next == null || !next.isShown()) {
            blockedSource = null;
            if (source != null && card != null) {
                restoreStock();
                source = null;
                lastSignature = "";
                exiting = true;
                final LinearLayout completed = card;
                completed.animate().translationY(-(completed.getBottom() + 24)).setDuration(220)
                    .withEndAction(() -> { if (card == completed && exiting) clear(); }).start();
                completed.postDelayed(() -> { if (card == completed && exiting) clear(); }, 350);
            } else if (!exiting) {
                clear();
            }
            return;
        }
        if (next == blockedSource) return;
        ViewGroup parent = next.getParent() instanceof ViewGroup ? (ViewGroup) next.getParent() : next;
        if (!expectedHost(window, parent)) { clear(); return; }
        int[] geometry = BluetoothConnectionNotice.bannerGeometry(
            new BluetoothConnectionNotice.Layout(rightInset, requestedHeight, requestedRounded, false));
        if (geometry == null) { clear(); return; }

        String titleText = readText(next, "ergo_title");
        if (titleText.isEmpty()) titleText = "에르고 모션 시트";
        String guideText = readText(next, "ergo_guide_tv");
        String[] labels = new String[4];
        TextView[] tvs = new TextView[4];
        for (int i = 0; i < 4; i++) {
            tvs[i] = findTextView(next, ITEM_IDS[i]);
            String txt = tvs[i] == null || tvs[i].getText() == null ? "" : tvs[i].getText().toString().trim();
            labels[i] = txt.isEmpty() ? DEFAULT_LABELS[i] : txt;
        }
        int activeIdx = detectSelectedIndex(tvs, guideText);
        boolean nextLight = (next.getResources().getConfiguration().uiMode
            & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_NO;
        String sig = titleText + "|" + activeIdx + "|" + guideText + "|"
            + labels[0] + "," + labels[1] + "," + labels[2] + "," + labels[3];
        if (source == next && sig.equals(lastSignature) && rightInset == lastInset && nextLight == lastLight) {
            suppressIfDisplayed();
            return;
        }
        // In-place highlight update when user cycles Ergo modes (골반 -> 허리 -> 전신 -> 꺼짐) without window flicker.
        if (source == next && card != null && pillViews != null && rightInset == lastInset && nextLight == lastLight && !exiting) {
            lastSignature = sig;
            applyPills(pillViews, labels, activeIdx, nextLight);
            if (guideView != null) {
                guideView.setText(guideText);
                guideView.setVisibility(guideText.isEmpty() ? View.GONE : View.VISIBLE);
            }
            suppressIfDisplayed();
            return;
        }
        clear();
        source = next;
        host = parent;
        stockRoot = window;
        lastSignature = sig;
        lastInset = rightInset;
        lastLight = nextLight;
        rendered = false;
        lastDrawAt = 0;

        int width = geometry[2] - geometry[0];
        Context c = next.getContext();
        card = buildCard(c, titleText, labels, activeIdx, guideText, nextLight, requestedRounded);
        int height = measureHeight(card, width);
        shell = new FrameLayout(c);
        shell.addView(card, new FrameLayout.LayoutParams(width, height));
        card.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        card.layout(0, 0, width, height);

        int maxBottom = requestedHeight <= 635 ? 622 : 710;
        int attachY;
        if (BluetoothConnectionNotice.stacked() == 0) {
            attachY = geometry[1];
            topOwned = true;
            BluetoothConnectionNotice.setAirReserve(height + BluetoothConnectionNotice.STACK_GAP);
        } else {
            while (BluetoothConnectionNotice.stacked() > 0
                    && BluetoothConnectionNotice.nextStackY(geometry[1]) + height > maxBottom) {
                if (!BluetoothConnectionNotice.evictOldest()) break;
            }
            attachY = BluetoothConnectionNotice.nextStackY(geometry[1]);
            topOwned = (BluetoothConnectionNotice.stacked() == 0);
            if (topOwned) BluetoothConnectionNotice.setAirReserve(height + BluetoothConnectionNotice.STACK_GAP);
        }
        port = new BluetoothNoticeWindow(c);
        if (!port.attachPassive(shell, 1280 + geometry[0], attachY, width, height)) {
            ViewGroup failed = source;
            clear();
            blockedSource = failed;
            return;
        }
        card.setTranslationY(-height);
        card.animate().translationY(0).setDuration(220).start();
        final ViewGroup candidate = source;
        visibilityDeadline = () -> {
            if (source == candidate && !stockSuppressed) {
                blockedSource = candidate;
                clear();
            }
        };
        card.postDelayed(visibilityDeadline, 750);
        suppressIfDisplayed();
    }

    static int detectSelectedIndex(TextView[] items, String guide) {
        if (items != null) {
            for (int i = 0; i < items.length; i++) {
                if (items[i] != null && items[i].isSelected()) return i;
            }
        }
        if (guide != null && !guide.isEmpty()) {
            String g = guide.toLowerCase(java.util.Locale.ROOT);
            if (g.contains("골반") || g.contains("pelvic") || g.contains("pélv")) return 0;
            if (g.contains("허리") || g.contains("lumbar") || g.contains("lombar")) return 1;
            if (g.contains("전신") || g.contains("whole") || g.contains("cuerpo") || g.contains("corpo")) return 2;
            if (g.contains("종료") || g.contains("꺼") || g.contains("stop") || g.contains("off") || g.contains("deten")) return 3;
        }
        if (items != null) {
            int bestIdx = -1;
            int bestLum = -1;
            int minLum = Integer.MAX_VALUE;
            for (int i = 0; i < items.length; i++) {
                if (items[i] == null) continue;
                int col = items[i].getCurrentTextColor();
                int r = Color.red(col), g = Color.green(col), b = Color.blue(col);
                int lum = r * 299 + g * 587 + b * 114;
                if (lum > bestLum) { bestLum = lum; bestIdx = i; }
                if (lum < minLum) minLum = lum;
            }
            if (bestIdx >= 0 && bestLum - minLum > 25000) return bestIdx;
        }
        return -1;
    }

    private LinearLayout buildCard(Context c, String titleText, String[] labels, int activeIdx,
            String guideText, boolean light, boolean rounded) {
        LinearLayout box = new LinearLayout(c) {
            @Override protected void dispatchDraw(Canvas canvas) {
                super.dispatchDraw(canvas);
                rendered = true;
                lastDrawAt = SystemClock.elapsedRealtime();
            }
        };
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(24, 18, 24, 18);
        GradientDrawable bg = new GradientDrawable();
        UiColors.card(bg, light);
        bg.setCornerRadius(rounded ? BluetoothConnectionNotice.CORNER : 0);
        box.setBackground(bg);

        Typeface tf;
        try { tf = Typeface.createFromFile("/system/fonts/Mobis-Regular.ttf"); }
        catch (RuntimeException e) { tf = Typeface.create("devicedefault", Typeface.NORMAL); }

        // Row 1: Seat icon + Title
        LinearLayout head = new LinearLayout(c);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        final int accent = UiColors.accent(light);
        View seatIcon = new View(c) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            final Path path = new Path();
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                float w = getWidth(), h = getHeight();
                p.setColor(accent);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(2.5f, w * 0.085f));
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeJoin(Paint.Join.ROUND);
                path.reset();
                // Simple seat backrest + cushion silhouette
                path.moveTo(w * 0.30f, h * 0.20f);
                path.lineTo(w * 0.38f, h * 0.64f);
                path.lineTo(w * 0.78f, h * 0.64f);
                path.lineTo(w * 0.84f, h * 0.82f);
                canvas.drawPath(path, p);
                canvas.drawCircle(w * 0.28f, h * 0.14f, w * 0.07f, p);
            }
        };
        head.addView(seatIcon, new LinearLayout.LayoutParams(38, 38));
        TextView title = new TextView(c);
        title.setText(titleText);
        title.setTextColor(UiColors.text(light));
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, 26f);
        title.setTypeface(tf, Typeface.BOLD);
        title.setSingleLine(true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = 14;
        head.addView(title, tlp);
        box.addView(head, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Row 2: All 4 modes visible simultaneously; selected mode vividly highlighted in color
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = 14;
        TextView[] pills = new TextView[4];
        for (int i = 0; i < 4; i++) {
            TextView pill = new TextView(c);
            pill.setGravity(Gravity.CENTER);
            pill.setSingleLine(true);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_PX, 24f);
            pill.setTag(tf);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, 56, 1f);
            if (i > 0) plp.leftMargin = 8;
            row.addView(pill, plp);
            pills[i] = pill;
        }
        pillViews = pills;
        applyPills(pills, labels, activeIdx, light);
        box.addView(row, rlp);

        // Row 3: Guide text
        TextView guide = new TextView(c);
        guide.setText(guideText == null ? "" : guideText);
        guide.setTextColor(UiColors.sub(light));
        guide.setTextSize(TypedValue.COMPLEX_UNIT_PX, 21f);
        guide.setTypeface(tf);
        guide.setSingleLine(true);
        guide.setEllipsize(android.text.TextUtils.TruncateAt.END);
        guide.setVisibility(guideText == null || guideText.isEmpty() ? View.GONE : View.VISIBLE);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.topMargin = 12;
        box.addView(guide, glp);
        guideView = guide;
        return box;
    }

    private static void applyPills(TextView[] pills, String[] labels, int activeIdx, boolean light) {
        int inactiveBg = light ? 0x26000000 : 0x22ffffff;
        int inactiveText = UiColors.sub(light);
        int activeStretchBg = UiColors.accent(light);
        int activeStretchText = UiColors.onAccent(light);
        int activeOffBg = 0xffe05a65;
        int activeOffText = 0xffffffff;
        for (int i = 0; i < 4 && i < pills.length; i++) {
            TextView pill = pills[i];
            if (pill == null) continue;
            boolean sel = (i == activeIdx);
            pill.setText(labels[i]);
            Typeface tf = pill.getTag() instanceof Typeface ? (Typeface) pill.getTag() : Typeface.DEFAULT;
            pill.setTypeface(tf, sel ? Typeface.BOLD : Typeface.NORMAL);
            pill.setTextColor(sel ? (i == 3 ? activeOffText : activeStretchText) : inactiveText);
            GradientDrawable pbg = new GradientDrawable();
            pbg.setCornerRadius(12f);
            pbg.setColor(sel ? (i == 3 ? activeOffBg : activeStretchBg) : inactiveBg);
            if (!sel) pbg.setStroke(1, light ? 0x33000000 : 0x33ffffff);
            pill.setBackground(pbg);
        }
    }

    private static int measureHeight(View card, int width) {
        try {
            card.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int h = card.getMeasuredHeight();
            return h <= 0 ? 186 : Math.max(140, Math.min(240, h));
        } catch (RuntimeException | LinkageError e) {
            return 186;
        }
    }

    private static ViewGroup findErgoRoot(View window) {
        int id1 = window.getResources().getIdentifier("ergoseat_osd", "id", SPLIT_PKG);
        View v = id1 == 0 ? null : window.findViewById(id1);
        if (v instanceof ViewGroup && v.isShown()) return (ViewGroup) v;
        int id2 = window.getResources().getIdentifier("ergoseat_osd_navi", "id", SPLIT_PKG);
        v = id2 == 0 ? null : window.findViewById(id2);
        if (v instanceof ViewGroup && v.isShown()) return (ViewGroup) v;
        return null;
    }

    private static TextView findTextView(View root, String name) {
        int id = root.getResources().getIdentifier(name, "id", SPLIT_PKG);
        View v = id == 0 ? null : root.findViewById(id);
        return v instanceof TextView ? (TextView) v : null;
    }

    private static String readText(View root, String name) {
        TextView tv = findTextView(root, name);
        if (tv == null || tv.getText() == null) return "";
        return tv.getText().toString().trim();
    }

    private static boolean expectedHost(View window, ViewGroup host) {
        if (window == null || host == null || window.getWidth() != 644 || window.getHeight() != 720
                || !(window.getLayoutParams() instanceof WindowManager.LayoutParams)) return false;
        WindowManager.LayoutParams p = (WindowManager.LayoutParams) window.getLayoutParams();
        if (p.type != 2046 || p.x != 1276 || p.y != 0 || p.width != 644
                || (p.height != 720 && p.height != ViewGroup.LayoutParams.MATCH_PARENT)) return false;
        Rect r = new Rect();
        if (!host.getGlobalVisibleRect(r)) return false;
        return r.top == 0 && r.bottom == 720 && ((r.left == 4 && r.right == 644)
            || (r.left == 1280 && r.right == 1920));
    }

    private void suppressIfDisplayed() {
        Rect bounds = new Rect();
        long now = SystemClock.elapsedRealtime();
        if (card != null && rendered) card.invalidate();
        if (card == null || host == null || source == null || !rendered || !host.isShown()
                || now < lastDrawAt || now - lastDrawAt > 1200
                || !card.isAttachedToWindow() || card.getVisibility() != View.VISIBLE || card.getAlpha() <= 0f
                || !card.getGlobalVisibleRect(bounds) || bounds.isEmpty()
                || bounds.right - bounds.left < Math.min(card.getWidth(), 120)
                || Math.abs(card.getTranslationY()) > card.getHeight() - 60) {
            if (stockSuppressed) { ViewGroup failed = source; clear(); blockedSource = failed; }
            else restoreStock();
            return;
        }
        int osdId = host.getResources().getIdentifier("osd_view", "id", SPLIT_PKG);
        boolean dedicated = host == source || (osdId != 0 && host.getId() == osdId && host.getChildCount() == 1 && host.getChildAt(0) == source);
        if (stockRoot == null || !dedicated) { ViewGroup unsupported = source; clear(); blockedSource = unsupported; return; }
        hide(stockRoot);
        stockSuppressed = true;
    }

    private void hide(View view) {
        float alpha = view.getAlpha();
        int index = hiddenChildren.indexOf(view);
        if (index < 0) {
            if (alpha == 0f) return;
            hiddenChildren.add(view);
            childAlphas.add(alpha);
        } else if (alpha != 0f) {
            childAlphas.set(index, alpha);
        }
        if (alpha != 0f) view.setAlpha(0f);
    }

    private void restoreStock() {
        stockSuppressed = false;
        for (int i = 0; i < hiddenChildren.size(); i++) {
            View child = hiddenChildren.get(i);
            try { if (child.getAlpha() == 0f) child.setAlpha(childAlphas.get(i)); }
            catch (RuntimeException | LinkageError ignored) { }
        }
        hiddenChildren.clear();
        childAlphas.clear();
    }

    void clear() {
        if (card != null) {
            try { if (visibilityDeadline != null) card.removeCallbacks(visibilityDeadline); } catch (RuntimeException | LinkageError ignored) { }
            try { card.animate().cancel(); } catch (RuntimeException | LinkageError ignored) { }
        }
        if (topOwned) {
            topOwned = false;
            BluetoothConnectionNotice.setAirReserve(0);
        }
        if (port != null && shell != null) {
            try { port.remove(shell); } catch (RuntimeException | LinkageError ignored) { }
        }
        shell = null;
        port = null;
        restoreStock();
        stockRoot = null;
        host = null;
        source = null;
        card = null;
        pillViews = null;
        guideView = null;
        lastSignature = "";
        rendered = false;
        lastDrawAt = 0;
        exiting = false;
        visibilityDeadline = null;
    }
}
