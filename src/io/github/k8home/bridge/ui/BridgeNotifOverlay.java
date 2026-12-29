package io.github.k8home.bridge.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.k8home.OverlayCoordinator;
import io.github.k8home.bridge.core.BridgeModels;

/**
 * Kia K8 ccNC-styled top overlay phone notification banner embedded inside k8home (API 19).
 * Uses a crisp 2-tone day/night palette aligned with TrackBannerView (no 6-season branching),
 * renders at TYPE_SYSTEM_ERROR above stock Navi/split, and yields immediately to OverlayCoordinator
 * P1 safety events (rearview camera, AVM, screen off) and P2 active calls.
 */
public final class BridgeNotifOverlay {
    public interface Callback {
        void onTogglePrivacyRequested();
    }

    // Night palette (matches standalone ccNC dark banner & TrackBannerView night)
    private static final int NIGHT_CARD_BG = 0xFC17181A;
    private static final int NIGHT_BORDER = 0x44FFFFFF;
    private static final int NIGHT_TITLE = 0xFFF6F7F9;
    private static final int NIGHT_BODY = 0xFFB5BDC8;
    private static final int NIGHT_BTN_FILL = 0xFF232529;
    private static final int NIGHT_BTN_RING = 0x48FFFFFF;
    private static final int NIGHT_BTN_ICON = 0xFFB5BDC8;
    private static final int NIGHT_ACCENT = 0xFF2BB79B;
    private static final int NIGHT_COPPER = 0xFFC77B48;
    private static final int NIGHT_COPPER_FILL = 0x33C77B48;

    // Day palette (matches TrackBannerView day)
    private static final int DAY_CARD_BG = 0xFCF3F4F6;
    private static final int DAY_BORDER = 0x331B2430;
    private static final int DAY_TITLE = 0xFF14181F;
    private static final int DAY_BODY = 0xFF4F5A68;
    private static final int DAY_BTN_FILL = 0xFFE4E7EC;
    private static final int DAY_BTN_RING = 0x381B2430;
    private static final int DAY_BTN_ICON = 0xFF4F5A68;
    private static final int DAY_ACCENT = 0xFF128576;
    private static final int DAY_COPPER = 0xFFB8652E;
    private static final int DAY_COPPER_FILL = 0x26B8652E;

    private final Context ctx;
    private final WindowManager wm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Callback callback;

    private FrameLayout host;
    private LinearLayout card;
    private GradientDrawable cardBg;
    private SlashView slash;
    private TextView headerView;
    private TextView bodyView;
    private LockIconView privacyBtn;
    private CloseIconView closeBtn;
    private View bottomAccent;

    private String currentKey = "";
    private BridgeModels.PhoneNotification currentNotif;
    private BridgeModels.NotifConfig currentCfg;
    private boolean attached;
    private boolean privacyActive;
    private boolean dayTone;

    private final Runnable autoHide = new Runnable() {
        @Override public void run() { hide(); }
    };

    public BridgeNotifOverlay(Context context, Callback callback) {
        this.ctx = context.getApplicationContext();
        this.wm = (WindowManager) this.ctx.getSystemService(Context.WINDOW_SERVICE);
        this.callback = callback;
    }

    public void show(final BridgeModels.PhoneNotification notif,
            final BridgeModels.NotifConfig cfg, final boolean isDayTone) {
        if (notif == null) return;
        main.post(new Runnable() {
            @Override public void run() {
                showOnMain(notif, cfg, isDayTone);
            }
        });
    }

    public void dismissIfKey(final String key) {
        if (key == null || key.isEmpty()) return;
        main.post(new Runnable() {
            @Override public void run() {
                if (attached && key.equals(currentKey)) hide();
            }
        });
    }

    public void updatePrivacyVisual(final boolean privacy) {
        main.post(new Runnable() {
            @Override public void run() {
                privacyActive = privacy;
                if (privacyBtn != null) privacyBtn.setState(privacy, dayTone);
                if (attached && currentNotif != null) {
                    applyContent(currentNotif, currentCfg, privacy, dayTone);
                }
            }
        });
    }

    public void setDayTone(final boolean isDayTone) {
        main.post(new Runnable() {
            @Override public void run() {
                if (dayTone == isDayTone) return;
                dayTone = isDayTone;
                if (host != null) {
                    applyToneStyles(dayTone);
                    if (attached && currentNotif != null) {
                        applyContent(currentNotif, currentCfg, privacyActive, dayTone);
                    }
                }
            }
        });
    }

    /** Called by OverlayCoordinator on P1 safety cutoff (rearview/AVM/screen-off) or P2 active call. */
    public void dismissImmediate() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            main.removeCallbacks(autoHide);
            detachNow();
        } else {
            main.post(new Runnable() {
                @Override public void run() {
                    main.removeCallbacks(autoHide);
                    detachNow();
                }
            });
        }
    }

    /** Called by OverlayCoordinator when another TYPE_SYSTEM_ERROR window attaches below banner layer. */
    public void bringToFront() {
        if (!attached || wm == null || host == null) return;
        if (OverlayCoordinator.isSafetyBlocked() || OverlayCoordinator.isCallActive()) {
            main.removeCallbacks(autoHide);
            detachNow();
            return;
        }
        ViewGroup.LayoutParams lp = host.getLayoutParams();
        if (!(lp instanceof WindowManager.LayoutParams)) return;
        try {
            wm.removeViewImmediate(host);
            wm.addView(host, lp);
        } catch (RuntimeException ignored) { }
    }

    public void destroy() {
        main.post(new Runnable() {
            @Override public void run() {
                main.removeCallbacks(autoHide);
                detachNow();
            }
        });
    }

    private void showOnMain(BridgeModels.PhoneNotification notif, BridgeModels.NotifConfig cfg, boolean isDayTone) {
        if (wm == null) return;
        if (OverlayCoordinator.isSafetyBlocked() || OverlayCoordinator.isCallActive()) {
            main.removeCallbacks(autoHide);
            detachNow();
            return;
        }
        ensureViews();

        boolean privacy = notif.privateMode || (cfg != null && cfg.privacyMode);
        int durationSec = cfg == null ? 5 : cfg.durationSec;

        currentKey = notif.key;
        currentNotif = notif;
        currentCfg = cfg;
        privacyActive = privacy;
        dayTone = isDayTone;

        applyToneStyles(dayTone);
        applyContent(notif, cfg, privacy, dayTone);

        boolean wasAttached = attached;
        if (!attached) {
            if (!attachNow()) return;
        }

        main.removeCallbacks(autoHide);
        main.postDelayed(autoHide, durationSec * 1000L);

        if (!wasAttached) {
            card.setTranslationY(-96f);
            card.setAlpha(0f);
            card.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(220L)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        } else {
            card.animate().cancel();
            card.setTranslationY(0f);
            card.setAlpha(1f);
        }
    }

    private void applyToneStyles(boolean day) {
        if (cardBg != null) {
            cardBg.setColor(day ? DAY_CARD_BG : NIGHT_CARD_BG);
            cardBg.setStroke(1, day ? DAY_BORDER : NIGHT_BORDER);
        }
        if (headerView != null) headerView.setTextColor(day ? DAY_TITLE : NIGHT_TITLE);
        if (bodyView != null) bodyView.setTextColor(day ? DAY_BODY : NIGHT_BODY);
        if (privacyBtn != null) privacyBtn.setState(privacyActive, day);
        if (closeBtn != null) closeBtn.setDayTone(day);
    }

    private void applyContent(BridgeModels.PhoneNotification notif, BridgeModels.NotifConfig cfg,
            boolean privacy, boolean day) {
        boolean hideApp = privacy && cfg != null && cfg.hideAppName;

        int accent;
        if (privacy) {
            accent = day ? DAY_COPPER : NIGHT_COPPER;
        } else if (notif.accentColor != 0) {
            accent = adjustAccentForTone(notif.accentColor, day);
        } else {
            accent = day ? DAY_ACCENT : NIGHT_ACCENT;
        }
        slash.setColor(accent);
        bottomAccent.setBackgroundColor(accent);
        privacyBtn.setState(privacy, day);

        String app = hideApp ? "" : notif.appLabel;
        if (privacy) {
            headerView.setText(app.isEmpty() ? "비공개 알림" : app);
            bodyView.setText("새 알림이 도착했습니다");
            bodyView.setMaxLines(1);
        } else {
            String header;
            if (!app.isEmpty() && !notif.title.isEmpty() && !app.equals(notif.title)) {
                header = app + "  ·  " + notif.title;
            } else if (!notif.title.isEmpty()) {
                header = notif.title;
            } else if (!app.isEmpty()) {
                header = app;
            } else {
                header = "알림";
            }
            headerView.setText(header);
            String body = notif.text.isEmpty() ? "새 알림이 도착했습니다" : notif.text;
            bodyView.setText(body);
            bodyView.setMaxLines(2);
        }
    }

    /** Darkens ultra-bright app accents (e.g. Kakao yellow #FEE500) slightly on light day cards. */
    private static int adjustAccentForTone(int color, boolean day) {
        if (!day) return color;
        int r = Color.red(color), g = Color.green(color), b = Color.blue(color);
        int lum = (r * 299 + g * 587 + b * 114) / 1000;
        if (lum <= 185) return color;
        return Color.argb(0xFF, (r * 78) / 100, (g * 74) / 100, (b * 68) / 100);
    }

    private boolean attachNow() {
        WindowManager.LayoutParams lp = buildParams(WindowManager.LayoutParams.TYPE_SYSTEM_ERROR);
        try {
            wm.addView(host, lp);
            attached = true;
            return true;
        } catch (RuntimeException primaryFailed) {
            try {
                wm.addView(host, buildParams(WindowManager.LayoutParams.TYPE_PHONE));
                attached = true;
                return true;
            } catch (RuntimeException fallbackFailed) {
                return false;
            }
        }
    }

    private void hide() {
        main.removeCallbacks(autoHide);
        if (!attached || card == null) return;
        card.animate()
                .translationY(-84f)
                .alpha(0f)
                .setDuration(180L)
                .withEndAction(new Runnable() {
                    @Override public void run() { detachNow(); }
                })
                .start();
    }

    private void detachNow() {
        if (!attached || wm == null || host == null) return;
        try {
            if (card != null) card.animate().cancel();
            wm.removeViewImmediate(host);
        } catch (RuntimeException ignored) { }
        attached = false;
        currentKey = "";
        currentNotif = null;
    }

    private WindowManager.LayoutParams buildParams(int windowType) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int screenW = dm != null ? dm.widthPixels : 1920;
        int bannerW = screenW >= 1600 ? 700 : Math.min(580, Math.max(420, screenW - 80));

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                bannerW,
                WindowManager.LayoutParams.WRAP_CONTENT,
                windowType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.x = 0;
        lp.y = 18;
        lp.setTitle("K8HomePhoneNotif");
        return lp;
    }

    private void ensureViews() {
        if (host != null) return;

        host = new FrameLayout(ctx);

        card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        cardBg = BridgeThemePalette.roundRect(NIGHT_CARD_BG, NIGHT_BORDER, 1, 10f);
        card.setBackground(cardBg);
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { hide(); }
        });

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(22, 16, 18, 16);

        // Kia K8 signature diagonal slash
        slash = new SlashView(ctx);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(16, 46);
        slp.rightMargin = 16;
        row.addView(slash, slp);

        // Text column
        LinearLayout textCol = new LinearLayout(ctx);
        textCol.setOrientation(LinearLayout.VERTICAL);

        headerView = new TextView(ctx);
        headerView.setTypeface(BridgeThemePalette.font(ctx, true));
        headerView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 21f);
        headerView.setSingleLine(true);
        headerView.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(headerView);

        bodyView = new TextView(ctx);
        bodyView.setTypeface(BridgeThemePalette.font(ctx, false));
        bodyView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 18f);
        bodyView.setEllipsize(TextUtils.TruncateAt.END);
        bodyView.setMaxLines(2);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = 4;
        textCol.addView(bodyView, blp);

        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.rightMargin = 14;
        row.addView(textCol, tlp);

        // Right controls: privacy toggle ring + close ring
        privacyBtn = new LockIconView(ctx);
        privacyBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (callback != null) callback.onTogglePrivacyRequested();
            }
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(48, 48);
        plp.rightMargin = 10;
        row.addView(privacyBtn, plp);

        closeBtn = new CloseIconView(ctx);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { hide(); }
        });
        row.addView(closeBtn, new LinearLayout.LayoutParams(48, 48));

        card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Slim 2px bottom accent hairline inset cleanly inside the rounded corners
        bottomAccent = new View(ctx);
        bottomAccent.setBackgroundColor(NIGHT_ACCENT);
        LinearLayout.LayoutParams balp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 2);
        balp.leftMargin = 10;
        balp.rightMargin = 10;
        card.addView(bottomAccent, balp);

        host.addView(card, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** Diagonal ccNC slash bar. */
    private static final class SlashView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        SlashView(Context c) {
            super(c);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(NIGHT_ACCENT);
        }

        void setColor(int color) {
            paint.setColor(color);
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float thick = 4.5f;
            path.reset();
            path.moveTo(w - thick, 2f);
            path.lineTo(w, 2f);
            path.lineTo(thick, h - 2f);
            path.lineTo(0f, h - 2f);
            path.close();
            canvas.drawPath(path, paint);
        }
    }

    /** Circular thin-ring privacy lock icon button. */
    private static final class LockIconView extends View {
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint icon = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private final RectF arc = new RectF();
        private boolean active;

        LockIconView(Context c) {
            super(c);
            setClickable(true);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(1.8f);
            fill.setStyle(Paint.Style.FILL);
            icon.setStyle(Paint.Style.STROKE);
            icon.setStrokeWidth(2.2f);
            icon.setStrokeCap(Paint.Cap.ROUND);
            icon.setStrokeJoin(Paint.Join.ROUND);
            setState(false, false);
        }

        void setState(boolean on, boolean day) {
            active = on;
            if (on) {
                int copper = day ? DAY_COPPER : NIGHT_COPPER;
                ring.setColor(copper);
                fill.setColor(day ? DAY_COPPER_FILL : NIGHT_COPPER_FILL);
                icon.setColor(copper);
            } else {
                ring.setColor(day ? DAY_BTN_RING : NIGHT_BTN_RING);
                fill.setColor(day ? DAY_BTN_FILL : NIGHT_BTN_FILL);
                icon.setColor(day ? DAY_BTN_ICON : NIGHT_BTN_ICON);
            }
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float cx = getWidth() * 0.5f, cy = getHeight() * 0.5f;
            float r = Math.min(cx, cy) - 2f;
            canvas.drawCircle(cx, cy, r, fill);
            canvas.drawCircle(cx, cy, r, ring);

            // Padlock body
            box.set(cx - 7.5f, cy - 1f, cx + 7.5f, cy + 9.5f);
            canvas.drawRoundRect(box, 2f, 2f, icon);
            // Shackle (closed when active, lifted when open)
            arc.set(cx - 4.5f, cy - 9.5f, cx + 4.5f, cy + 0.5f);
            canvas.drawArc(arc, 180f, active ? 180f : 145f, false, icon);
        }
    }

    /** Circular thin-ring close (X) button. */
    private static final class CloseIconView extends View {
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cross = new Paint(Paint.ANTI_ALIAS_FLAG);

        CloseIconView(Context c) {
            super(c);
            setClickable(true);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(1.8f);
            fill.setStyle(Paint.Style.FILL);
            cross.setStyle(Paint.Style.STROKE);
            cross.setStrokeWidth(2.2f);
            cross.setStrokeCap(Paint.Cap.ROUND);
            setDayTone(false);
        }

        void setDayTone(boolean day) {
            ring.setColor(day ? DAY_BTN_RING : NIGHT_BTN_RING);
            fill.setColor(day ? DAY_BTN_FILL : NIGHT_BTN_FILL);
            cross.setColor(day ? DAY_BTN_ICON : NIGHT_BTN_ICON);
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float cx = getWidth() * 0.5f, cy = getHeight() * 0.5f;
            float r = Math.min(cx, cy) - 2f;
            canvas.drawCircle(cx, cy, r, fill);
            canvas.drawCircle(cx, cy, r, ring);
            float d = 6.5f;
            canvas.drawLine(cx - d, cy - d, cx + d, cy + d, cross);
            canvas.drawLine(cx + d, cy - d, cx - d, cy + d, cross);
        }
    }
}
