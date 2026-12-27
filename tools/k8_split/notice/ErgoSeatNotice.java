package kr.blackr.split.hook;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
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
 * K8 1.0.82: Zero-peek, fail-closed right-top banner restyle for the stock Ergo-Motion Seat OSD
 * (RightScreenHome SS_OSD_Window -> id/ergoseat_osd / id/ergoseat_osd_navi).
 *
 * - Pre-hides SS_OSD_Window synchronously before SplitScreenViewErgoSeat.aa() shows it (0ms peek),
 *   with a fail-closed 750ms deadline that restores stock if our card somehow fails to draw.
 * - Keeps SS_OSD_Window hidden through RightSideOsd's 200ms exit animation so stock never flashes on exit.
 * - Matches BluetoothConnectionNotice (Design C) right-top styling, 52px seat icon, heading, 4 mode pills
 *   (골반 · 허리 · 전신 · 꺼짐), and bottom 5s timer bar. Bottom guide line removed per user request (1.0.188).
 */
final class ErgoSeatNotice {
    private static final String SPLIT_PKG = "com.mobis.splitscreen.right";
    private static final long ERGO_DISPLAY_MS = 5000L;
    private static final long PREHIDE_DEADLINE_MS = 750L;
    private static final long EXIT_RESTORE_DELAY_MS = 320L;
    private static final String[] ITEM_IDS = { "tv_pelvic", "tv_lumbar", "tv_whole_body", "tv_ergo_off" };
    private static final String[] DEFAULT_LABELS = { "골반", "허리", "전신", "꺼짐" };

    private ViewGroup source;
    private ViewGroup host;
    private LinearLayout card;
    private TextView[] pillViews;
    private FrameLayout shell;
    private BluetoothNoticeWindow port;
    private View stockRoot;
    private final java.util.ArrayList<View> hiddenChildren = new java.util.ArrayList<View>();
    private final java.util.ArrayList<Float> childAlphas = new java.util.ArrayList<Float>();
    private ViewGroup blockedSource;
    private Runnable visibilityDeadline;
    private Runnable preHideRestore;
    private Runnable delayedRestore;
    private View preHiddenWindow;
    private boolean stockSuppressed;
    private boolean rendered;
    private long lastDrawAt;
    private volatile long timerStart;
    private int timerColor, timerRadius;
    private boolean exiting;
    private boolean topOwned;
    private int lastDirectSeatPos = -1;
    private long lastDirectSeatAt;
    private String lastSignature = "";
    private int lastInset = -1;
    private boolean lastLight;

    /**
     * K8 1.0.82: Called synchronously from SplitScreenViewErgoSeat.aa() BEFORE RightSideOsd.handleShow()
     * so SS_OSD_Window is already transparent (alpha=0) before the very first frame renders (0ms peek).
     * Fail-closed: if update() does not take ownership within 750ms, restores alpha automatically.
     */
    void preHide(final View window) {
        if (window == null) return;
        try {
            cancelPreHideRestore();
            cancelDelayedRestore();
            hide(window);
            preHiddenWindow = window;
            preHideRestore = () -> {
                preHideRestore = null;
                if (source == null && preHiddenWindow == window) {
                    preHiddenWindow = null;
                    restoreStock();
                }
            };
            window.postDelayed(preHideRestore, PREHIDE_DEADLINE_MS);
        } catch (RuntimeException | LinkageError ignored) { }
    }

    /** K8 1.0.82: Immediately release any pending preHide/delayedRestore when an unrelated stock OSD shows. */
    void restoreStockNow() {
        if (source != null) return;
        cancelPreHideRestore();
        cancelDelayedRestore();
        restoreStock();
    }

    void update(View window, int rightInset) {
        update(window, rightInset, -1);
    }

    void update(View window, int rightInset, int directSeatPos) {
        try {
            if (directSeatPos >= 1 && directSeatPos <= 4) {
                lastDirectSeatPos = directSeatPos;
                lastDirectSeatAt = SystemClock.elapsedRealtime();
            }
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
                // Keep SS_OSD_Window hidden until RightSideOsd's ~200ms exit animation finishes so it never flashes on exit.
                final View restoreTarget = stockRoot;
                source = null;
                lastSignature = "";
                exiting = true;
                final LinearLayout completed = card;
                completed.animate().translationY(-(completed.getBottom() + 24)).setDuration(220)
                    .withEndAction(() -> { if (card == completed && exiting) finishExit(restoreTarget); }).start();
                completed.postDelayed(() -> { if (card == completed && exiting) finishExit(restoreTarget); }, 340);
            } else if (!exiting) {
                // If preHide() was triggered right before RightSideOsd attached the view, keep it briefly until deadline.
                if (preHideRestore == null && delayedRestore == null) clear();
            }
            return;
        }
        if (next == blockedSource) {
            cancelPreHideRestore();
            restoreStock();
            return;
        }
        ViewGroup parent = findOsdHost(window, next);
        if (!expectedHost(window, parent)) { clear(); return; }
        boolean nextLight = resolveLight(next.getContext());
        int[] geometry = BluetoothConnectionNotice.bannerGeometry(
            new BluetoothConnectionNotice.Layout(rightInset, requestedHeight, requestedRounded, nextLight));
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
        int seatIdx = recentDirectSeatIndex(SystemClock.elapsedRealtime());
        int activeIdx = seatIdx >= 0 ? seatIdx : detectSelectedIndex(tvs, guideText);
        String sig = titleText + "|" + activeIdx + "|"
            + labels[0] + "," + labels[1] + "," + labels[2] + "," + labels[3];
        if (source == next && sig.equals(lastSignature) && rightInset == lastInset && nextLight == lastLight) {
            suppressIfDisplayed();
            return;
        }
        // In-place highlight update when user cycles Ergo modes (골반 -> 허리 -> 전신 -> 꺼짐) without window flicker.
        if (source == next && card != null && pillViews != null && rightInset == lastInset && nextLight == lastLight && !exiting) {
            lastSignature = sig;
            timerStart = SystemClock.elapsedRealtime();
            applyPills(pillViews, labels, activeIdx, nextLight);
            card.invalidate();
            suppressIfDisplayed();
            return;
        }
        cancelPreHideRestore();
        cancelDelayedRestore();
        clearWithoutRestore();
        source = next;
        host = parent;
        stockRoot = window;
        lastSignature = sig;
        lastInset = rightInset;
        lastLight = nextLight;
        rendered = false;
        lastDrawAt = 0;
        timerColor = BluetoothConnectionNotice.timerColor(nextLight);
        timerRadius = requestedRounded ? BluetoothConnectionNotice.CORNER : 0;
        timerStart = SystemClock.elapsedRealtime();

        int width = geometry[2] - geometry[0];
        Context c = next.getContext();
        card = buildCard(c, titleText, labels, activeIdx, nextLight, requestedRounded);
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
            android.util.Log.i("CustomSplitNotice", "ergo osd attach failed");
            ViewGroup failed = source;
            clear();
            blockedSource = failed;
            return;
        }
        // Immediately keep stock hidden (0ms peek) once our card window is attached and dedicated;
        // visibilityDeadline (750ms) guarantees fail-closed restoration if our card never draws.
        if (isDedicatedHost(host, source)) {
            hide(window);
            stockSuppressed = true;
        } else {
            restoreStock();
        }
        android.util.Log.i("CustomSplitNotice", "ergo osd attached mode=" + activeIdx + " y=" + attachY + " w=" + width + " h=" + height);
        card.setTranslationY(-height);
        card.animate().translationY(0).setDuration(220).start();
        final ViewGroup candidate = source;
        visibilityDeadline = () -> {
            if (source == candidate && (!rendered || !stockSuppressed)) {
                android.util.Log.i("CustomSplitNotice", "ergo osd visibility deadline expired");
                blockedSource = candidate;
                clear();
            }
        };
        card.postDelayed(visibilityDeadline, PREHIDE_DEADLINE_MS);
    }

    private int recentDirectSeatIndex(long now) {
        if (lastDirectSeatPos < 1 || lastDirectSeatPos > 4) return -1;
        if (now < lastDirectSeatAt || now - lastDirectSeatAt > 6000L) return -1;
        return seatPositionToIndex(lastDirectSeatPos);
    }

    /** Maps stock SplitScreenViewErgoSeat.mSeatPosition (1..4) -> pill index (0..3). */
    static int seatPositionToIndex(int mSeatPosition) {
        switch (mSeatPosition) {
            case 1: return 0; // 골반
            case 2: return 1; // 허리
            case 3: return 2; // 전신
            case 4: return 3; // 꺼짐
            default: return -1;
        }
    }

    static int detectSelectedIndex(TextView[] items, String guide) {
        if (items != null) {
            for (int i = 0; i < items.length; i++) {
                if (items[i] != null && items[i].isSelected()) return i;
            }
        }
        if (guide != null && !guide.isEmpty()) {
            String g = guide.toLowerCase(java.util.Locale.ROOT);
            // Ignore generic bottom button guide ("버튼을 눌러 원하는 모드를 선택할 수 있으며 기능을 끌 수 있습니다.")
            if (!g.contains("원하는 모드를 선택")) {
                if (g.contains("골반") || g.contains("pelvic") || g.contains("pélv")) return 0;
                if (g.contains("허리") || g.contains("lumbar") || g.contains("lombar")) return 1;
                if (g.contains("전신") || g.contains("whole") || g.contains("cuerpo") || g.contains("corpo")) return 2;
                if (g.contains("종료") || g.contains("꺼짐") || g.contains("stop") || g.contains("off") || g.contains("deten")) return 3;
            }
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
            boolean light, boolean rounded) {
        LinearLayout box = new LinearLayout(c) {
            final Paint timerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void dispatchDraw(Canvas canvas) {
                super.dispatchDraw(canvas);
                BluetoothConnectionNotice.drawTimer(this, canvas, timerPaint, timerStart, ERGO_DISPLAY_MS, timerColor, timerRadius);
                rendered = true;
                lastDrawAt = SystemClock.elapsedRealtime();
                if (timerStart > 0 && lastDrawAt - timerStart < ERGO_DISPLAY_MS + 120L) {
                    postInvalidateDelayed(60L);
                }
            }
        };
        // Same Design C horizontal banner shell as BluetoothConnectionNotice (52px accent icon + right column).
        // Bottom padding 26px clears the 6px shrinking timer bar cleanly. Bottom guide text removed (1.0.188).
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(26, 20, 26, 26);
        GradientDrawable bg = new GradientDrawable();
        UiColors.card(bg, light);
        bg.setCornerRadius(rounded ? BluetoothConnectionNotice.CORNER : 0);
        box.setBackground(bg);

        Typeface tf;
        try { tf = Typeface.createFromFile("/system/fonts/Mobis-Regular.ttf"); }
        catch (RuntimeException e) { tf = Typeface.create("devicedefault", Typeface.NORMAL); }

        final int accent = UiColors.accent(light);
        View seatIcon = new View(c) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            final Path path = new Path();
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                float w = getWidth(), h = getHeight();
                p.setColor(accent);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(2.5f, w * 0.08f));
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeJoin(Paint.Join.ROUND);
                path.reset();
                // Clean seat backrest + cushion silhouette
                path.moveTo(w * 0.28f, h * 0.22f);
                path.lineTo(w * 0.36f, h * 0.64f);
                path.lineTo(w * 0.78f, h * 0.64f);
                path.lineTo(w * 0.84f, h * 0.82f);
                canvas.drawPath(path, p);
                canvas.drawCircle(w * 0.26f, h * 0.14f, w * 0.065f, p);
            }
        };
        box.addView(seatIcon, new LinearLayout.LayoutParams(52, 52));

        LinearLayout column = new LinearLayout(c);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        colLp.leftMargin = 22;
        box.addView(column, colLp);

        // Row 1: Small heading matching BluetoothConnectionNotice (23px UiColors.sub)
        TextView title = new TextView(c);
        title.setText(titleText);
        title.setTextColor(UiColors.sub(light));
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, 23f);
        title.setSingleLine(true);
        column.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Row 2: All 4 modes visible simultaneously; selected mode vividly highlighted in accent color
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = 10;
        TextView[] pills = new TextView[4];
        for (int i = 0; i < 4; i++) {
            TextView pill = new TextView(c);
            pill.setGravity(Gravity.CENTER);
            pill.setSingleLine(true);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_PX, 24f);
            pill.setTag(tf);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, 52, 1f);
            if (i > 0) plp.leftMargin = 8;
            row.addView(pill, plp);
            pills[i] = pill;
        }
        pillViews = pills;
        applyPills(pills, labels, activeIdx, light);
        column.addView(row, rlp);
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
            return h <= 0 ? 136 : Math.max(118, Math.min(180, h));
        } catch (RuntimeException | LinkageError e) {
            return 136;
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

    private static boolean resolveLight(Context c) {
        return BluetoothConnectionNotice.isLightTheme(c);
    }

    static ViewGroup findOsdHost(View window, ViewGroup ergoRoot) {
        int osdId = window.getResources().getIdentifier("osd_view", "id", SPLIT_PKG);
        android.view.ViewParent cur = ergoRoot.getParent();
        while (cur instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) cur;
            if (osdId != 0 && vg.getId() == osdId) return vg;
            if (vg == window) break;
            cur = vg.getParent();
        }
        return ergoRoot.getParent() instanceof ViewGroup ? (ViewGroup) ergoRoot.getParent() : ergoRoot;
    }

    /**
     * K8 1.0.81: Stock SplitScreenBase.ik() sets SS_OSD_Window width=640, x=1280 on non-ECOUI vehicles (K8 GL3HEV)
     * and width=644, x=1276 on ECOUI vehicles (EV6/IONIQ). Accept both exact geometries and reject anything else.
     */
    static boolean isExpectedOsdHost(int winW, int winH, int lpType, int lpX, int lpY, int lpW, int lpH,
            int rLeft, int rTop, int rRight, int rBottom) {
        if (winH != 720 || lpType != 2046 || lpY != 0) return false;
        if (lpH != 720 && lpH != ViewGroup.LayoutParams.MATCH_PARENT) return false;
        boolean k8 = (winW == 640 && lpX == 1280 && (lpW == 640 || lpW == ViewGroup.LayoutParams.MATCH_PARENT));
        boolean ecoui = (winW == 644 && lpX == 1276 && (lpW == 644 || lpW == ViewGroup.LayoutParams.MATCH_PARENT));
        if (!k8 && !ecoui) return false;
        if (rTop != 0 || rBottom != 720) return false;
        if (rLeft == 1280 && rRight == 1920) return true;
        return k8 ? (rLeft == 0 && rRight == 640) : (rLeft == 4 && rRight == 644);
    }

    static boolean expectedHost(View window, ViewGroup host) {
        if (window == null || host == null || !(window.getLayoutParams() instanceof WindowManager.LayoutParams)) return false;
        WindowManager.LayoutParams p = (WindowManager.LayoutParams) window.getLayoutParams();
        Rect r = new Rect();
        if (!host.getGlobalVisibleRect(r)) return false;
        return isExpectedOsdHost(window.getWidth(), window.getHeight(), p.type, p.x, p.y, p.width, p.height,
            r.left, r.top, r.right, r.bottom);
    }

    /** K8 1.0.83: Checks whether a sibling child in osd_view is one of our managed OSDs (ergo/air/seatpos). */
    static boolean isManagedOsdChild(View ch) {
        if (ch == null || ch.getResources() == null) return false;
        String[] ids = {
            "ergoseat_osd", "ergoseat_osd_navi",
            "ui_climate_aircleaning_osd_system_ly",
            "seatposition_osd", "seatpositionosd_navi"
        };
        for (String name : ids) {
            int id = ch.getResources().getIdentifier(name, "id", SPLIT_PKG);
            if (id != 0 && (ch.getId() == id || ch.findViewById(id) != null)) return true;
        }
        return false;
    }

    static boolean isDedicatedHost(ViewGroup host, View source) {
        if (host == null || source == null) return false;
        if (host == source) return true;
        int osdId = host.getResources().getIdentifier("osd_view", "id", SPLIT_PKG);
        if (osdId == 0 || host.getId() != osdId) return false;
        boolean foundSource = false;
        for (int i = 0; i < host.getChildCount(); i++) {
            View ch = host.getChildAt(i);
            if (ch == source || (ch instanceof ViewGroup && isDescendant((ViewGroup) ch, source))) {
                foundSource = true;
            } else if (ch.getVisibility() == View.VISIBLE && !isManagedOsdChild(ch)) {
                return false;
            }
        }
        return foundSource;
    }

    private static boolean isDescendant(ViewGroup parent, View target) {
        android.view.ViewParent p = target.getParent();
        while (p instanceof ViewGroup) {
            if (p == parent) return true;
            p = p.getParent();
        }
        return false;
    }

    /**
     * K8 1.0.83: Do NOT self-destruct and permanently blacklist source after 1200ms on static cards.
     * Initial draw is already fail-closed via visibilityDeadline (750ms); afterwards keep suppressing
     * as long as our window stays attached and visible on a dedicated host.
     */
    private void suppressIfDisplayed() {
        if (card == null || host == null || source == null || !host.isShown()
                || !card.isAttachedToWindow() || card.getVisibility() != View.VISIBLE || card.getAlpha() <= 0f) {
            if (stockSuppressed) clear();
            else restoreStock();
            return;
        }
        if (stockRoot == null || !isDedicatedHost(host, source)) {
            clear();
            return;
        }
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

    private void cancelPreHideRestore() {
        if (preHideRestore != null && preHiddenWindow != null) {
            try { preHiddenWindow.removeCallbacks(preHideRestore); } catch (RuntimeException | LinkageError ignored) { }
        }
        preHideRestore = null;
        preHiddenWindow = null;
    }

    private void cancelDelayedRestore() {
        if (delayedRestore != null && stockRoot != null) {
            try { stockRoot.removeCallbacks(delayedRestore); } catch (RuntimeException | LinkageError ignored) { }
        }
        delayedRestore = null;
    }

    private void finishExit(final View restoreTarget) {
        clearWithoutRestore();
        if (restoreTarget != null) {
            delayedRestore = () -> {
                delayedRestore = null;
                if (source == null) restoreStock();
            };
            try { restoreTarget.postDelayed(delayedRestore, EXIT_RESTORE_DELAY_MS); }
            catch (RuntimeException | LinkageError ignored) { restoreStock(); }
        } else {
            restoreStock();
        }
    }

    private void clearWithoutRestore() {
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
        host = null;
        source = null;
        card = null;
        pillViews = null;
        lastSignature = "";
        rendered = false;
        lastDrawAt = 0;
        timerStart = 0;
        exiting = false;
        visibilityDeadline = null;
    }

    void clear() {
        cancelPreHideRestore();
        cancelDelayedRestore();
        clearWithoutRestore();
        restoreStock();
        stockRoot = null;
    }
}
