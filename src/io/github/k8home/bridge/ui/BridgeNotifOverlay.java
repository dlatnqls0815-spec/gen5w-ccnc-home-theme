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
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.k8home.OverlayCoordinator;
import io.github.k8home.bridge.core.BridgeModels;

/**
 * Kia K8 ccNC-styled top overlay phone notification banner embedded inside k8home (API 19).
 * Uses a crisp 2-tone day/night palette aligned with TrackBannerView (ccNC mint normal / copper privacy),
 * large legible typography for 12.3" car screens, a zero-lag GPU scaleX countdown bar,
 * and yields immediately to OverlayCoordinator P1 safety events and P2 active calls.
 */
public final class BridgeNotifOverlay {
    public interface Callback {
        void onTogglePrivacyRequested();
        void onBannerClicked(String pkg);
        void onQuickReplyRequested(String key, String text);
    }

    // Night palette (matches K8 ccNC dark banner & TrackBannerView night)
    private static final int NIGHT_CARD_BG = 0xFC17181A;
    private static final int NIGHT_BORDER = 0x44FFFFFF;
    private static final int NIGHT_TITLE = 0xFFF6F7F9;
    private static final int NIGHT_BODY = 0xFFC5CCD6;
    private static final int NIGHT_BTN_FILL = 0xFF232529;
    private static final int NIGHT_BTN_RING = 0x48FFFFFF;
    private static final int NIGHT_BTN_ICON = 0xFFB5BDC8;
    private static final int NIGHT_TRACK = 0x26FFFFFF;
    private static final int NIGHT_ACCENT = 0xFF2BB79B;
    private static final int NIGHT_COPPER = 0xFFC77B48;
    private static final int NIGHT_COPPER_FILL = 0x33C77B48;

    // Day palette (matches TrackBannerView day)
    private static final int DAY_CARD_BG = 0xFCF3F4F6;
    private static final int DAY_BORDER = 0x331B2430;
    private static final int DAY_TITLE = 0xFF14181F;
    private static final int DAY_BODY = 0xFF3E4856;
    private static final int DAY_BTN_FILL = 0xFFE4E7EC;
    private static final int DAY_BTN_RING = 0x381B2430;
    private static final int DAY_BTN_ICON = 0xFF4F5A68;
    private static final int DAY_TRACK = 0x1F1B2430;
    private static final int DAY_ACCENT = 0xFF128576;
    private static final int DAY_COPPER = 0xFFB8652E;
    private static final int DAY_COPPER_FILL = 0x26B8652E;

    private static final LinearInterpolator LINEAR = new LinearInterpolator();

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
    private FrameLayout bottomTrack;
    private LinearLayout replyRow;
    private boolean dismissing;
    private View bottomAccent;

    private String currentKey = "";
    private BridgeModels.PhoneNotification currentNotif;
    private BridgeModels.NotifConfig currentCfg;
    private boolean attached;
    private boolean privacyActive;
    private boolean dayTone;
    private int currentBannerW = 600;
    private int attachedY = -1;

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
        if (OverlayCoordinator.isSafetyBlocked() || OverlayCoordinator.isCallActive()
                || OverlayCoordinator.isProjectionActive()) {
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
        if (OverlayCoordinator.isSafetyBlocked() || OverlayCoordinator.isCallActive()
                || OverlayCoordinator.isProjectionActive()) {
            main.removeCallbacks(autoHide);
            detachNow();
            return;
        }
        ensureViews();

        boolean privacy = notif.privateMode || (cfg != null && cfg.privacyMode);
        int durationSec = cfg == null ? 5 : Math.max(2, cfg.durationSec);
        long durationMs = durationSec * 1000L;

        dismissing = false;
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
        } else {
            int wantY = computeTargetY();
            if (wantY != attachedY && host.getLayoutParams() instanceof WindowManager.LayoutParams) {
                WindowManager.LayoutParams lp = (WindowManager.LayoutParams) host.getLayoutParams();
                lp.y = wantY;
                attachedY = wantY;
                try { wm.updateViewLayout(host, lp); } catch (RuntimeException ignored) { }
            }
        }

        main.removeCallbacks(autoHide);
        main.postDelayed(autoHide, durationMs);

        // Zero-lag GPU countdown bar: pure matrix scaleX from left edge (0 CPU timers, 0 relayouts).
        bottomAccent.animate().cancel();
        bottomAccent.setPivotX(0f);
        bottomAccent.setScaleX(1f);
        bottomAccent.animate()
                .scaleX(0f)
                .setDuration(durationMs)
                .setInterpolator(LINEAR)
                .start();

        if (!wasAttached) {
            card.setTranslationY(0f);
            card.setTranslationX(currentBannerW + 32f);
            card.setAlpha(0f);
            card.animate()
                    .translationX(0f)
                    .alpha(1f)
                    .setDuration(240L)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        } else {
            card.animate().cancel();
            card.setTranslationX(0f);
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
        if (bottomTrack != null) bottomTrack.setBackgroundColor(day ? DAY_TRACK : NIGHT_TRACK);
        if (privacyBtn != null) privacyBtn.setState(privacyActive, day);
        if (closeBtn != null) closeBtn.setDayTone(day);
        for (int i = 0; i < replyRow.getChildCount(); i++) {
            TextView button = (TextView) replyRow.getChildAt(i);
            button.setTextColor(day ? DAY_TITLE : NIGHT_TITLE);
            button.setBackground(BridgeThemePalette.roundRect(day ? DAY_BTN_FILL : NIGHT_BTN_FILL,
                    day ? DAY_BTN_RING : NIGHT_BTN_RING, 1, 9f));
        }
    }

    /**
     * Returns a dashboard-harmonious (toned-down) app brand accent for the left slash & inbox bar.
     * Neon brand primaries (e.g. Kakao #FEE500) are refined into warm amber gold / soft brand tones
     * tailored for night & day ccNC surfaces.
     */
    public static int tonedAppAccent(int rawColor, String pkg, boolean day) {
        if (pkg != null) {
            if ("com.kakao.talk".equals(pkg)) return day ? 0xFFB5891E : 0xFFD9B24C;
            if ("com.samsung.android.messaging".equals(pkg) || "com.google.android.apps.messaging".equals(pkg))
                return day ? 0xFF2B6CB8 : 0xFF5596E6;
            if ("org.telegram.messenger".equals(pkg) || "org.telegram.messenger.web".equals(pkg))
                return day ? 0xFF237CA8 : 0xFF4DAAD8;
            if ("com.instagram.android".equals(pkg)) return day ? 0xFFB53864 : 0xFFD45B84;
            if ("jp.naver.line.android".equals(pkg)) return day ? 0xFF1D8A50 : 0xFF3AB874;
            if ("com.nhn.android.band".equals(pkg)) return day ? 0xFF258C42 : 0xFF45B863;
            if ("com.towneers.www".equals(pkg)) return day ? 0xFFBE5E22 : 0xFFDE8042;
            if ("com.sampleapp".equals(pkg)) return day ? 0xFF1C8E89 : 0xFF3DBBB6;
            if ("com.coupang.mobile.eats".equals(pkg)) return day ? 0xFF1A7CA8 : 0xFF3DA8D6;
            if ("com.Slack".equals(pkg)) return day ? 0xFF6E3B73 : 0xFF9D66A1;
            if ("com.discord".equals(pkg)) return day ? 0xFF4E59BA : 0xFF7883E0;
            if ("com.google.android.gm".equals(pkg)) return day ? 0xFFB53E34 : 0xFFD66358;
        }
        if (rawColor == 0) return day ? DAY_ACCENT : NIGHT_ACCENT;
        float[] hsv = new float[3];
        Color.colorToHSV(rawColor, hsv);
        if (hsv[1] > 0.62f) hsv[1] = 0.62f;
        if (day) {
            if (hsv[2] > 0.68f) hsv[2] = 0.68f;
            if (hsv[2] < 0.42f) hsv[2] = 0.42f;
        } else {
            if (hsv[2] > 0.85f) hsv[2] = 0.85f;
            if (hsv[2] < 0.55f) hsv[2] = 0.55f;
        }
        return Color.HSVToColor(0xFF, hsv);
    }

    private void applyContent(BridgeModels.PhoneNotification notif, BridgeModels.NotifConfig cfg,
            boolean privacy, boolean day) {
        replyRow.setVisibility(notif.canReply && !privacy ? View.VISIBLE : View.GONE);
        boolean hideApp = privacy && cfg != null && cfg.hideAppName;

        // Left slash: toned-down app brand color (or copper in privacy mode).
        // Bottom countdown bar: unified K8 ccNC mint (or copper in privacy mode).
        int barAccent = privacy
                ? (day ? DAY_COPPER : NIGHT_COPPER)
                : (day ? DAY_ACCENT : NIGHT_ACCENT);
        int slashAccent = privacy
                ? (day ? DAY_COPPER : NIGHT_COPPER)
                : tonedAppAccent(notif.accentColor, notif.pkg, day);
        slash.setColor(slashAccent);
        bottomAccent.setBackgroundColor(barAccent);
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

    private void addReply(String label, final String replyText, boolean compact) {
        TextView button = new TextView(replyRow.getContext());
        button.setText(label);
        button.setGravity(Gravity.CENTER);
        button.setTextSize(TypedValue.COMPLEX_UNIT_PX, compact ? 18f : 20f);
        button.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dismissing || privacyActive || currentNotif == null || !currentNotif.canReply) return;
                if (callback != null) callback.onQuickReplyRequested(currentKey, replyText);
                hide();
            }
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, compact ? 44 : 48, 1f);
        params.leftMargin = params.rightMargin = 4;
        replyRow.addView(button, params);
    }

    private void hide() {
        main.removeCallbacks(autoHide);
        if (bottomAccent != null) bottomAccent.animate().cancel();
        if (!attached || card == null || dismissing) return;
        dismissing = true;
        card.animate()
                .translationX(currentBannerW + 32f)
                .alpha(0f)
                .setDuration(200L)
                .withEndAction(new Runnable() {
                    @Override public void run() { detachNow(); }
                })
                .start();
    }

    private void detachNow() {
        if (!attached || wm == null || host == null) return;
        try {
            if (bottomAccent != null) bottomAccent.animate().cancel();
            if (card != null) card.animate().cancel();
            wm.removeViewImmediate(host);
        } catch (RuntimeException ignored) { }
        attached = false;
        attachedY = -1;
        currentKey = "";
        currentNotif = null;
    }

    private int computeTargetY() {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int screenW = dm != null ? dm.widthPixels : 1920;
        if (OverlayCoordinator.isHomeTop()) {
            return screenW >= 1600 ? 92 : 76;
        }
        return 18;
    }

    private WindowManager.LayoutParams buildParams(int windowType) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int screenW = dm != null ? dm.widthPixels : 1920;
        currentBannerW = screenW >= 1600 ? 600 : Math.min(520, Math.max(400, screenW - 40));
        attachedY = computeTargetY();

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                currentBannerW,
                WindowManager.LayoutParams.WRAP_CONTENT,
                windowType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.RIGHT;
        lp.x = 18;
        lp.y = attachedY;
        lp.setTitle("K8HomePhoneNotif");
        return lp;
    }

    private void ensureViews() {
        if (host != null) return;

        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        boolean compact = dm != null && dm.widthPixels < 1400;

        host = new FrameLayout(ctx);

        card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        cardBg = BridgeThemePalette.roundRect(NIGHT_CARD_BG, NIGHT_BORDER, 1, 12f);
        card.setBackground(cardBg);
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dismissing) return;
                if (callback != null) callback.onBannerClicked(currentNotif != null ? currentNotif.pkg : "");
                hide();
            }
        });
        // Clickable children receive their own gestures before the card.
        card.setOnTouchListener(new View.OnTouchListener() {
            private float startX, startY;
            private boolean moved;
            private BridgeModels.PhoneNotification pressed;

            @Override public boolean onTouch(View v, MotionEvent event) {
                if (dismissing) return true;
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    pressed = currentNotif;
                    startX = event.getRawX();
                    startY = event.getRawY();
                    moved = false;
                    card.animate().cancel();
                    card.setAlpha(1f);
                    card.setTranslationX(0f);
                    return true;
                }
                if (pressed != currentNotif) return true;
                float dx = event.getRawX() - startX;
                float dy = event.getRawY() - startY;
                moved |= Math.abs(dx) >= 18f || Math.abs(dy) >= 18f;
                if (action == MotionEvent.ACTION_MOVE) {
                    card.setTranslationX(Math.max(0f, dx));
                } else if (action == MotionEvent.ACTION_UP && dx >= 80f) {
                    hide();
                } else if (action == MotionEvent.ACTION_UP && !moved) {
                    v.performClick();
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    card.animate().translationX(0f).setDuration(160L).start();
                }
                return true;
            }
        });

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(compact ? 18 : 22, compact ? 15 : 18, compact ? 16 : 20, compact ? 15 : 18);

        // Kia K8 signature diagonal slash
        slash = new SlashView(ctx);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(compact ? 14 : 16, compact ? 46 : 54);
        slp.rightMargin = compact ? 12 : 16;
        row.addView(slash, slp);

        // Text column
        LinearLayout textCol = new LinearLayout(ctx);
        textCol.setOrientation(LinearLayout.VERTICAL);

        headerView = new TextView(ctx);
        headerView.setTypeface(BridgeThemePalette.font(ctx, true));
        headerView.setTextSize(TypedValue.COMPLEX_UNIT_PX, compact ? 22f : 26f);
        headerView.setSingleLine(true);
        headerView.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(headerView);

        bodyView = new TextView(ctx);
        bodyView.setTypeface(BridgeThemePalette.font(ctx, false));
        bodyView.setTextSize(TypedValue.COMPLEX_UNIT_PX, compact ? 19f : 22f);
        bodyView.setEllipsize(TextUtils.TruncateAt.END);
        bodyView.setMaxLines(2);
        bodyView.setLineSpacing(2f, 1.05f);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = compact ? 4 : 5;
        textCol.addView(bodyView, blp);

        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.rightMargin = compact ? 12 : 14;
        row.addView(textCol, tlp);

        // Right controls: privacy toggle ring + close ring
        int btnSize = compact ? 44 : 50;
        privacyBtn = new LockIconView(ctx);
        privacyBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (callback != null) callback.onTogglePrivacyRequested();
            }
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(btnSize, btnSize);
        plp.rightMargin = compact ? 10 : 12;
        row.addView(privacyBtn, plp);

        closeBtn = new CloseIconView(ctx);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { hide(); }
        });
        row.addView(closeBtn, new LinearLayout.LayoutParams(btnSize, btnSize));

        card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        replyRow = new LinearLayout(ctx);
        replyRow.setVisibility(View.GONE);
        replyRow.setPadding(14, 0, 14, 10);
        addReply("운전 중", "운전 중이라 나중에 연락할게요", compact);
        addReply("곧 도착", "곧 도착해요!", compact);
        addReply("확인", "확인했어요!", compact);
        card.addView(replyRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 4px countdown track + GPU-scaled accent bar inset inside the rounded corners
        bottomTrack = new FrameLayout(ctx);
        bottomTrack.setBackgroundColor(NIGHT_TRACK);
        bottomAccent = new View(ctx);
        bottomAccent.setBackgroundColor(NIGHT_ACCENT);
        bottomTrack.addView(bottomAccent, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout.LayoutParams balp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 4);
        balp.leftMargin = 10;
        balp.rightMargin = 10;
        balp.bottomMargin = 2;
        card.addView(bottomTrack, balp);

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
            float thick = Math.max(4.5f, w * 0.30f);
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
            ring.setStrokeWidth(2.0f);
            fill.setStyle(Paint.Style.FILL);
            icon.setStyle(Paint.Style.STROKE);
            icon.setStrokeWidth(2.5f);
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
            float s = r / 22f;
            canvas.drawCircle(cx, cy, r, fill);
            canvas.drawCircle(cx, cy, r, ring);

            // Padlock body
            box.set(cx - 7.5f * s, cy - 1f * s, cx + 7.5f * s, cy + 9.5f * s);
            canvas.drawRoundRect(box, 2.2f * s, 2.2f * s, icon);
            // Shackle (closed when active, lifted when open)
            arc.set(cx - 4.5f * s, cy - 9.5f * s, cx + 4.5f * s, cy + 0.5f * s);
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
            ring.setStrokeWidth(2.0f);
            fill.setStyle(Paint.Style.FILL);
            cross.setStyle(Paint.Style.STROKE);
            cross.setStrokeWidth(2.5f);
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
            float d = 7.5f * (r / 22f);
            canvas.drawCircle(cx, cy, r, fill);
            canvas.drawCircle(cx, cy, r, ring);
            canvas.drawLine(cx - d, cy - d, cx + d, cy + d, cross);
            canvas.drawLine(cx + d, cy - d, cx - d, cy + d, cross);
        }
    }
}
