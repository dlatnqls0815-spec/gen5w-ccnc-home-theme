package kr.blackr.split.hook;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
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
 * K8 1.0.83: Zero-peek, fail-closed right-top banner restyle for stock Seat Position /
 * Zero-Gravity (Relaxation Comfort) OSD (RightScreenHome SS_OSD_Window ->
 * id/seatposition_osd / id/seatpositionosd_navi).
 */
final class SeatPositionNotice implements StockOsdVeil.Owner {
    private static final String SPLIT_PKG = "com.mobis.splitscreen.right";
    private static final long DISPLAY_MS = 5000L;

    private ViewGroup source;
    private ViewGroup host;
    private LinearLayout card;
    private TextView titleView;
    private TextView bodyView;
    private FrameLayout shell;
    private BluetoothNoticeWindow port;
    private boolean rendered;
    private volatile long timerStart;
    private int timerColor, timerRadius;
    private boolean exiting;
    private boolean topOwned;
    private String lastSignature = "";
    private int lastInset = -1;
    private boolean lastLight;

    private final StockOsdVeil veil;
    private int veilGen;

    SeatPositionNotice(StockOsdVeil veil) { this.veil = veil; }

    /** Before the stock popup is drawn: cover its window (see StockOsdVeil). */
    void preHide(View window, String from, boolean showing) {
        if (window == null) return;
        int gen = veil.take(this, StockOsdVeil.SEAT, window, from, showing);
        if (gen != 0) veilGen = gen;
        // The stock popup restarts its own 5s only when it is shown again (seat still moving), so the bar does too.
        if (showing && card != null && !exiting && ("handleShow".equals(from) || "W".equals(from))) restartTimer();
    }

    private void restartTimer() {
        timerStart = SystemClock.elapsedRealtime();
        card.invalidate();
    }

    /** Another stock popup, a priority screen or module off: no banner, stock window visible, now. */
    void restoreStockNow(String reason) { clear(reason); }

    @Override public void veilFailed() {
        android.util.Log.i("CustomSplitNotice", "seatpos osd visibility deadline expired");
        dropCard();
    }

    void update(View window, int rightInset) {
        try { updateChecked(window, rightInset, 635, true); }
        catch (RuntimeException | LinkageError failure) { reject(source, "error"); }
    }

    private void updateChecked(View window, int rightInset, int requestedHeight, boolean requestedRounded) {
        if (window == null) { clear("off"); return; }
        ViewGroup next = findSeatPosRoot(window);
        if (next == null || !next.isShown()) {
            if (source != null && card != null) {
                // The cover stays until RightSideOsd's ~200ms exit animation is over, unless a new popup takes it.
                veil.leave(veilGen);
                source = null;
                lastSignature = "";
                exiting = true;
                final LinearLayout completed = card;
                completed.animate().translationY(-(completed.getBottom() + 24)).setDuration(220)
                    .withEndAction(() -> { if (card == completed && exiting) dropCard(); }).start();
                completed.postDelayed(() -> { if (card == completed && exiting) dropCard(); }, 340);
            }
            return;
        }
        if (veil.isFailed(next)) return;
        ViewGroup parent = ErgoSeatNotice.findOsdHost(window, next);
        int ready = ErgoSeatNotice.hostState(window, parent);
        if (ready < 0) { reject(next, "geometry"); return; }
        if (ready == 0) return; // not laid out yet: stay covered, the 750ms deadline still applies
        boolean nextLight = resolveLight(next.getContext());
        int[] geometry = BluetoothConnectionNotice.bannerGeometry(
            new BluetoothConnectionNotice.Layout(rightInset, requestedHeight, requestedRounded, nextLight));
        if (geometry == null) { reject(next, "layout"); return; }

        String rawTitle = readText(next, "sp_title");
        String titleText = normalizeTitle(rawTitle);
        String bodyText = resolveBodyText(next);
        String sig = titleText + "|" + bodyText;

        if (source == next && card != null && !exiting && rightInset == lastInset && nextLight == lastLight) {
            if (!sig.equals(lastSignature)) {
                lastSignature = sig;
                if (titleView != null) titleView.setText(titleText);
                if (bodyView != null) bodyView.setText(bodyText);
                restartTimer(); // only for a new state: the 0.25s checks used to restart it, so the bar never moved
            }
            suppressIfDisplayed();
            return;
        }

        if (!ErgoSeatNotice.isDedicatedHost(parent, next)) { clear("sibling"); return; }
        preHide(window, "attach", true);
        if (!veil.owns(veilGen)) return;
        dropCard();
        source = next;
        host = parent;
        lastSignature = sig;
        lastInset = rightInset;
        lastLight = nextLight;
        rendered = false;
        timerColor = BluetoothConnectionNotice.timerColor(nextLight);
        timerRadius = requestedRounded ? BluetoothConnectionNotice.CORNER : 0;
        timerStart = SystemClock.elapsedRealtime();

        int width = geometry[2] - geometry[0];
        Context c = next.getContext();
        card = buildCard(c, titleText, bodyText, nextLight, requestedRounded);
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
            BluetoothConnectionNotice.setAirReserve(StockOsdVeil.SEAT, height + BluetoothConnectionNotice.STACK_GAP);
        } else {
            while (BluetoothConnectionNotice.stacked() > 0
                    && BluetoothConnectionNotice.nextStackY(geometry[1]) + height > maxBottom) {
                if (!BluetoothConnectionNotice.evictOldest()) break;
            }
            attachY = BluetoothConnectionNotice.nextStackY(geometry[1]);
            topOwned = (BluetoothConnectionNotice.stacked() == 0);
            if (topOwned) BluetoothConnectionNotice.setAirReserve(StockOsdVeil.SEAT, height + BluetoothConnectionNotice.STACK_GAP);
        }
        port = new BluetoothNoticeWindow(c);
        if (!port.attachPassive(shell, 1280 + geometry[0], attachY, width, height)) {
            android.util.Log.i("CustomSplitNotice", "seatpos osd attach failed");
            reject(next, "attach-failed");
            return;
        }
        veil.attached(veilGen);
        android.util.Log.i("CustomSplitNotice", "seatpos osd attached title=" + titleText + " body=" + bodyText + " y=" + attachY + " w=" + width + " h=" + height);
        card.setTranslationY(-height);
        card.animate().translationY(0).setDuration(220).start();
    }

    static String normalizeTitle(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "무중력 · 시트";
        String t = raw.trim();
        if ("운전자".equals(t)) return "운전석";
        if ("동승자".equals(t) || "조수석".equals(t)) return "동승석";
        return t;
    }

    static String resolveBodyText(ViewGroup root) {
        if (root == null) return "무중력 시트 (릴렉션 컴포트) 작동 중";
        if (visibleChild(root, "relaxation_tilt_up_arrow") || visibleChild(root, "driver_seat_leg_up_arrow")) {
            return "무중력 시트 (릴렉션 컴포트) 작동 중";
        }
        if (visibleChild(root, "relaxation_tilt_down_arrow") || visibleChild(root, "driver_seat_leg_down_arrow")) {
            return "무중력 시트 원위치 복귀 중";
        }
        if (visibleChild(root, "recline_fwd_arrow") || visibleChild(root, "recline_bwd_arrow")) {
            return "등받이 각도 조절 중";
        }
        if (visibleChild(root, "slide_fwd_arrow") || visibleChild(root, "slide_bwd_arrow")) {
            return "시트 앞뒤 위치 조절 중";
        }
        if (visibleChild(root, "height_up_arrow") || visibleChild(root, "height_dwn_arrow")
                || visibleChild(root, "tilt_up_arrow") || visibleChild(root, "tilt_down_arrow")) {
            return "시트 높이·각도 조절 중";
        }
        if (visibleChild(root, "lumb_up_arrow") || visibleChild(root, "lumb_dwn_arrow")
                || visibleChild(root, "lumb_fwd_arrow") || visibleChild(root, "lumb_bwd_arrow")) {
            return "허리 지지대 조절 중";
        }
        if (visibleChild(root, "beloster_left_arrow") || visibleChild(root, "beloster_right_arrow")) {
            return "사이드 볼스터 조절 중";
        }
        if (visibleChild(root, "cushion_fwd_arrow") || visibleChild(root, "cushion_bwd_arrow")
                || visibleChild(root, "cushion_inf_arrow") || visibleChild(root, "cushion_def_arrow")) {
            return "시트 쿠션 조절 중";
        }
        if (visibleChild(root, "shoulder_fwd_arrow") || visibleChild(root, "shoulder_bwd_arrow")
                || visibleChild(root, "head_up_arrow") || visibleChild(root, "head_dwn_arrow")
                || visibleChild(root, "head_fwd_arrow") || visibleChild(root, "head_bwd_arrow")) {
            return "어깨·헤드레스트 조절 중";
        }
        return "시트 위치 조절 중";
    }

    private LinearLayout buildCard(Context c, String titleText, String bodyText, boolean light, boolean rounded) {
        LinearLayout box = new LinearLayout(c) {
            final Paint timerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void dispatchDraw(Canvas canvas) {
                super.dispatchDraw(canvas);
                BluetoothConnectionNotice.drawTimer(this, canvas, timerPaint, timerStart, DISPLAY_MS, timerColor, timerRadius);
                if (card == this && !rendered) { rendered = true; veil.drawn(veilGen); }
                if (timerStart > 0 && SystemClock.elapsedRealtime() - timerStart < DISPLAY_MS + 120L) {
                    postInvalidateDelayed(60L);
                }
            }
        };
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
        View icon = new View(c) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            final Path path = new Path();
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                float w = getWidth(), h = getHeight();
                p.setColor(accent);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeJoin(Paint.Join.ROUND);
                p.setStrokeWidth(Math.max(2.6f, w * 0.085f));
                // Reclined relaxation seat silhouette
                canvas.drawCircle(w * 0.28f, h * 0.24f, w * 0.08f, p);
                path.reset();
                path.moveTo(w * 0.22f, h * 0.40f);
                path.lineTo(w * 0.42f, h * 0.66f);
                path.lineTo(w * 0.72f, h * 0.66f);
                path.lineTo(w * 0.84f, h * 0.80f);
                canvas.drawPath(path, p);
                p.setStrokeWidth(Math.max(2.0f, w * 0.06f));
                canvas.drawLine(w * 0.16f, h * 0.78f, w * 0.66f, h * 0.78f, p);
            }
        };
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(52, 52);
        ilp.rightMargin = 20;
        box.addView(icon, ilp);

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);

        titleView = new TextView(c);
        titleView.setTypeface(tf);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20);
        titleView.setTextColor(UiColors.sub(light));
        titleView.setSingleLine(true);
        titleView.setText(titleText);
        col.addView(titleView);

        bodyView = new TextView(c);
        bodyView.setTypeface(tf);
        bodyView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 27);
        bodyView.setTextColor(UiColors.text(light));
        bodyView.setMaxLines(2);
        bodyView.setText(bodyText);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = 5;
        col.addView(bodyView, blp);

        box.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return box;
    }

    private static int measureHeight(LinearLayout card, int width) {
        card.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        return Math.max(124, Math.min(200, card.getMeasuredHeight()));
    }

    private static boolean resolveLight(Context c) {
        int hn = BluetoothConnectionNotice.homeNaviNight;
        if (hn == 0) return true;
        if (hn == 1) return false;
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_NO;
    }

    static ViewGroup findSeatPosRoot(View window) {
        if (window == null || window.getResources() == null) return null;
        int id1 = window.getResources().getIdentifier("seatposition_osd", "id", SPLIT_PKG);
        View v = id1 == 0 ? null : window.findViewById(id1);
        if (v instanceof ViewGroup && v.isShown()) return (ViewGroup) v;
        int id2 = window.getResources().getIdentifier("seatpositionosd_navi", "id", SPLIT_PKG);
        v = id2 == 0 ? null : window.findViewById(id2);
        if (v instanceof ViewGroup && v.isShown()) return (ViewGroup) v;
        return null;
    }

    private static String readText(View root, String idName) {
        int id = root.getResources().getIdentifier(idName, "id", SPLIT_PKG);
        View v = id == 0 ? null : root.findViewById(id);
        if (v instanceof TextView && ((TextView) v).getText() != null) {
            return ((TextView) v).getText().toString().trim();
        }
        return "";
    }

    private static boolean visibleChild(ViewGroup root, String idName) {
        int id = root.getResources().getIdentifier(idName, "id", SPLIT_PKG);
        View child = id == 0 ? null : root.findViewById(id);
        while (child != null && child != root) {
            if (child.getVisibility() != View.VISIBLE) return false;
            android.view.ViewParent p = child.getParent();
            child = p instanceof View ? (View) p : null;
        }
        return child == root;
    }

    /**
     * K8 1.0.86: a card that has not drawn yet is not a failure. Its window attaches only at the next frame, and the checks
     * the hooks queued earlier run before that; treating it as lost uncovered the stock popup again and again.
     */
    private void suppressIfDisplayed() {
        if (card == null || host == null || source == null) return;
        if (!ErgoSeatNotice.isDedicatedHost(host, source)) { clear("sibling"); return; }
        if (!rendered) { veil.keep(veilGen); return; }
        if (!card.isAttachedToWindow() || card.getVisibility() != View.VISIBLE || card.getAlpha() <= 0f) {
            clear("card-lost");
            return;
        }
        veil.keep(veilGen);
        veil.drawn(veilGen);
    }

    private void reject(ViewGroup view, String reason) {
        dropCard();
        veil.fail(this, veilGen, view, reason);
    }

    private void dropCard() {
        if (card != null) {
            try { card.animate().cancel(); } catch (RuntimeException | LinkageError ignored) { }
        }
        if (topOwned) {
            topOwned = false;
            BluetoothConnectionNotice.setAirReserve(StockOsdVeil.SEAT, 0);
        }
        if (port != null && shell != null) {
            try { port.remove(shell); } catch (RuntimeException | LinkageError ignored) { }
        }
        shell = null;
        port = null;
        host = null;
        source = null;
        card = null;
        titleView = null;
        bodyView = null;
        lastSignature = "";
        timerStart = 0;
        rendered = false;
        exiting = false;
    }

    void clear(String reason) {
        dropCard();
        veil.release(veilGen, reason);
    }
}
