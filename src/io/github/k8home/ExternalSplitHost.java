package io.github.k8home;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.RemoteViews;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Non-HMG split-panel host for external WidgetProtocol v1 providers (specifically ccNC Media Bridge:
 * io.github.k8mediabridge/.split.MediaSplitWidgetService).
 *
 * Uses in-place RemoteViews.reapply() + local 60ms (16fps) pixel-accurate karaoke Canvas overlay so
 * split-screen lyrics flow smoothly with zero Binder IPC stutter and zero swallowed control taps.
 */
final class ExternalSplitHost {
    interface Callbacks {
        void onStepPage(int delta);
        void onCloseSplit();
    }

    private static final String TAG = "K8ExternalSplit";
    private static final String PKG = "io.github.k8mediabridge";
    private static final String CLS = "io.github.k8mediabridge.split.MediaSplitWidgetService";
    private static final String INSTANCE_ID = "k8home-split-1";
    private static final int MSG_SUBSCRIBE = 1;
    private static final int MSG_UNSUBSCRIBE = 2;
    private static final int MSG_FRAME = 3;

    private final Context ctx;
    private final WindowManager windows;
    private final Callbacks callbacks;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private SwipeHostFrame root;
    private View currentView;
    private int currentLayoutId;
    private WindowManager.LayoutParams params;
    private boolean attached;
    private boolean hidden;
    private boolean darkTheme = true;

    private Messenger service;
    private boolean bound;

    // Local 60ms (16fps) native pixel karaoke overlay state
    private KaraokeCanvas nativeMiniKaraoke;
    private KaraokeCanvas nativeMainKaraoke;
    private TextView rawMiniLyric;
    private TextView rawMainLyric;
    private ProgressBar rawProgress;
    private TextView rawPos;
    private final TextView[] rawLyricLines = new TextView[5];
    private List<LrcLine> localLines = Collections.emptyList();
    private String localLyricsKey = "";
    private int localLyricsRev = -1;
    private long localBasePos;
    private long localDurMs;
    private long localAnchor;
    private boolean localPlaying;
    private int localOffsetMs;
    private int localMode;
    private boolean localDark = true;
    private int localActiveIdx = -2;
    private long localDrawnSec = -1L;

    private final Runnable karaokeTick = new Runnable() {
        @Override public void run() {
            noteLateness(SystemClock.elapsedRealtime() - tickDue);
            updateLocalKaraoke(false);
            if (attached && !hidden && localPlaying && localMode != 0) scheduleKaraoke();
        }
    };
    private long tickDue;
    /** 밀린 때 다섯 번의 시각(돌려 씀). */
    private final long[] lateAt = new long[5];
    private int lateTicks;
    /** 1.0.219: 차가 바빠 글자 흐름이 자꾸 밀리면 이 곡은 한 문장씩 통째로 보인다. */
    private boolean wholeLines;

    private void scheduleKaraoke() {
        long wait = nextKaraokeDelay();
        tickDue = SystemClock.elapsedRealtime() + wait;
        ui.removeCallbacks(karaokeTick);
        ui.postDelayed(karaokeTick, wait);
    }

    private void noteLateness(long late) {
        if (wholeLines || localLines.isEmpty() || late <= 150L) return;
        long now = SystemClock.elapsedRealtime();
        lateAt[lateTicks++ % lateAt.length] = now;
        // 10초 안에 다섯 번 밀렸을 때만. 가끔 한 번은 괜찮다.
        if (lateTicks < lateAt.length || now - lateAt[lateTicks % lateAt.length] > 10000L) return;
        Log.i(TAG, "lyrics: car is busy, whole lines for this song");
        wholeLines = true;
        localActiveIdx = -2;
    }

    /** 1.0.219: 글자가 흐르는 동안만 33ms, 쉬는 동안은 다음 낱말·줄·초까지 잔다(전에는 쉬는 동안에도 초당 30번 깨어났다). */
    private long nextKaraokeDelay() {
        long pos = localBasePos + Math.max(0L, SystemClock.elapsedRealtime() - localAnchor);
        long wait = 1000L - pos % 1000L;
        if (localLines.isEmpty()) return wait;
        pos += localOffsetMs;
        int idx = activeIndex(localLines, pos);
        if (idx + 1 < localLines.size()) wait = Math.min(wait, localLines.get(idx + 1).timeMs - pos);
        if (idx >= 0 && !wholeLines) {
            for (LrcWord w : localLines.get(idx).words) {
                if (pos >= w.startMs && pos <= w.endMs + KaraokeCanvas.SETTLE_MS) return 33L;
                if (w.startMs > pos) { wait = Math.min(wait, w.startMs - pos); break; }
            }
        }
        return Math.max(16L, wait);
    }

    private final Messenger replyMessenger = new Messenger(new Handler(Looper.getMainLooper()) {
        @Override public void handleMessage(Message msg) {
            if (msg.what != MSG_FRAME || !attached || root == null) return;
            Bundle b = msg.getData();
            if (b == null || !INSTANCE_ID.equals(b.getString("instance"))) return;
            RemoteViews rv = b.getParcelable("remote_views");
            if (rv == null) return;
            boolean isDelta = b.getBoolean("delta", false);
            int layoutId = rv.getLayoutId();
            if (isDelta) {
                if (currentView == null || currentLayoutId != layoutId) {
                    sendSubscribe();
                    return;
                }
                // Delta frames are applied locally in-place via applyKaraokeBundle() so cross-package KitKat reapply never blanks the card.
            } else {
                try {
                    if (currentView != null && currentLayoutId == layoutId) {
                        rv.reapply(ctx, currentView);
                    } else {
                        inflateHostView(rv, layoutId);
                    }
                } catch (RuntimeException e) {
                    Log.w(TAG, "reapply failed on full frame; inflating fresh view", e);
                    try {
                        inflateHostView(rv, layoutId);
                    } catch (RuntimeException e2) {
                        Log.w(TAG, "RemoteViews apply failed", e2);
                    }
                }
            }
            applyKaraokeBundle(b, !isDelta);
        }
    });

    private final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            service = new Messenger(binder);
            sendSubscribe();
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            service = null;
            localPlaying = false;
            ui.removeCallbacks(karaokeTick);
        }
    };

    ExternalSplitHost(Context ctx, WindowManager windows, Callbacks callbacks) {
        this.ctx = ctx.getApplicationContext();
        this.windows = windows;
        this.callbacks = callbacks;
    }

    static boolean isInstalled(Context ctx) {
        if (ctx == null) return false;
        try {
            Intent i = new Intent();
            i.setComponent(new ComponentName(PKG, CLS));
            ResolveInfo ri = ctx.getPackageManager().resolveService(i, 0);
            return ri != null && ri.serviceInfo != null && ri.serviceInfo.exported && ri.serviceInfo.enabled;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    boolean isShowing() {
        return attached;
    }

    void show(int x, int y, int width, int height, boolean dark, boolean startHidden) {
        if (windows == null || !isInstalled(ctx)) {
            hide();
            return;
        }
        boolean themeChanged = (darkTheme != dark);
        darkTheme = dark;
        hidden = startHidden;

        if (!attached) {
            root = new SwipeHostFrame(ctx);
            root.setBackgroundColor(dark ? 0xff2f2e2d : 0xff525150);
            params = buildParams(x, y, width, height, startHidden);
            try {
                windows.addView(root, params);
                attached = true;
            } catch (RuntimeException e) {
                Log.w(TAG, "addView failed", e);
                root = null;
                params = null;
                return;
            }
            bindExternal();
        } else {
            if (root != null) root.setBackgroundColor(dark ? 0xff2f2e2d : 0xff525150);
            updateGeometry(x, y, width, height, startHidden);
            if (themeChanged) {
                currentLayoutId = 0;
                if (service != null) sendSubscribe();
            }
        }
    }

    void setHidden(boolean hide) {
        if (!attached || root == null || params == null || windows == null) return;
        if (hidden == hide) return;
        hidden = hide;
        params.alpha = hide ? 0f : 1f;
        if (hide) {
            params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            ui.removeCallbacks(karaokeTick);
        } else {
            params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            if (localPlaying && localMode != 0) {
                ui.removeCallbacks(karaokeTick);
                scheduleKaraoke();
            }
        }
        try {
            windows.updateViewLayout(root, params);
        } catch (RuntimeException ignored) { }
    }

    void hide() {
        ui.removeCallbacks(karaokeTick);
        if (!attached && !bound) return;
        sendUnsubscribe();
        unbindExternal();
        if (attached && root != null && windows != null) {
            try { windows.removeViewImmediate(root); } catch (RuntimeException ignored) { }
        }
        attached = false;
        hidden = false;
        root = null;
        currentView = null;
        currentLayoutId = 0;
        nativeMiniKaraoke = null;
        nativeMainKaraoke = null;
        rawMiniLyric = null;
        rawMainLyric = null;
        rawProgress = null;
        rawPos = null;
        for (int i = 0; i < rawLyricLines.length; i++) rawLyricLines[i] = null;
        localLyricsKey = "";
        localLyricsRev = -1;
        localActiveIdx = -2;
        localDrawnSec = -1L;
        params = null;
    }

    private void inflateHostView(RemoteViews rv, int layoutId) {
        View inflated = rv.apply(ctx, root);
        root.removeAllViews();
        root.addView(inflated, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        currentView = inflated;
        currentLayoutId = layoutId;
        nativeMiniKaraoke = null;
        nativeMainKaraoke = null;
        rawMiniLyric = null;
        rawMainLyric = null;
        rawProgress = null;
        rawPos = null;
        for (int i = 0; i < rawLyricLines.length; i++) rawLyricLines[i] = null;
        localActiveIdx = -2;
        localDrawnSec = -1L;
        try {
            Resources extRes = ctx.getPackageManager().getResourcesForApplication(PKG);
            int progId = extRes.getIdentifier("sw_p_progress", "id", PKG);
            if (progId != 0) {
                View v = inflated.findViewById(progId);
                if (v instanceof ProgressBar) rawProgress = (ProgressBar) v;
            }
            int posId = extRes.getIdentifier("sw_p_pos", "id", PKG);
            if (posId != 0) {
                View v = inflated.findViewById(posId);
                if (v instanceof TextView) rawPos = (TextView) v;
            }
            for (int i = 0; i < rawLyricLines.length; i++) {
                int lid = extRes.getIdentifier("sw_p_lyr_" + i, "id", PKG);
                if (lid != 0) {
                    View v = inflated.findViewById(lid);
                    if (v instanceof TextView) rawLyricLines[i] = (TextView) v;
                }
            }
            int miniId = extRes.getIdentifier("sw_p_mini_lyric", "id", PKG);
            if (miniId != 0) {
                View v = inflated.findViewById(miniId);
                if (v instanceof TextView) {
                    rawMiniLyric = (TextView) v;
                    nativeMiniKaraoke = wrapWithKaraoke(rawMiniLyric);
                }
            }
            if (rawLyricLines[1] != null) {
                rawMainLyric = rawLyricLines[1];
                nativeMainKaraoke = wrapWithKaraoke(rawMainLyric);
            }
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) { }
    }

    private KaraokeCanvas wrapWithKaraoke(final TextView orig) {
        ViewGroup parent = (ViewGroup) orig.getParent();
        if (parent == null) return null;
        int idx = parent.indexOfChild(orig);
        ViewGroup.LayoutParams lp = orig.getLayoutParams();
        FrameLayout box = new FrameLayout(ctx);
        parent.removeViewAt(idx);
        parent.addView(box, idx, lp);
        box.addView(orig, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        KaraokeCanvas kv = new KaraokeCanvas(ctx);
        kv.setVisibility(View.GONE);
        kv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                View cur = orig;
                while (cur != null) {
                    if (cur.isClickable()) { cur.performClick(); return; }
                    if (!(cur.getParent() instanceof View)) break;
                    cur = (View) cur.getParent();
                }
                orig.performClick();
            }
        });
        box.addView(kv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return kv;
    }

    private void applyKaraokeBundle(Bundle b, boolean fullFrame) {
        int oldMode = localMode, oldOffset = localOffsetMs;
        boolean oldDark = localDark, oldPlaying = localPlaying;
        List<LrcLine> oldLines = localLines;
        long now = SystemClock.elapsedRealtime();
        long shown = localBasePos + (localPlaying ? Math.max(0L, now - localAnchor) : 0L);
        localMode = b.getInt("karaoke_mode", 0);
        localDark = b.getBoolean("karaoke_dark", darkTheme);
        if (localMode == 0) {
            ui.removeCallbacks(karaokeTick);
            return;
        }
        String key = b.getString("karaoke_key", "");
        if (key == null) key = "";
        int rev = b.getInt("karaoke_rev", -1);
        if ((!key.equals(localLyricsKey) || rev != localLyricsRev) && b.containsKey("karaoke_lrc")) {
            if (!key.equals(localLyricsKey)) { wholeLines = false; lateTicks = 0; }
            localLyricsKey = key;
            localLyricsRev = rev;
            localLines = parseLrc(b.getString("karaoke_lrc", ""));
            localActiveIdx = -2;
        } else if (key.isEmpty() && !localLyricsKey.isEmpty()) {
            localLyricsKey = "";
            localLyricsRev = rev;
            localLines = Collections.emptyList();
            localActiveIdx = -2;
        }
        long basePos = b.getLong("karaoke_pos", 0L);
        long anchor = b.getLong("karaoke_anchor", now);
        localDurMs = b.getLong("karaoke_dur", 0L);
        localPlaying = b.getBoolean("karaoke_playing", false);
        localOffsetMs = b.getInt("karaoke_offset", 0);
        // 1.0.219: 초마다 오는 위치 소식에 다섯 줄을 모두 다시 붙이느라 1초에 한 번씩 멈칫했다. 달라진 게 없으면 흐르던 대로 둔다.
        boolean same = !fullFrame && localMode == oldMode && localDark == oldDark && localPlaying == oldPlaying
            && localOffsetMs == oldOffset && localLines == oldLines;
        if (same && Math.abs(basePos + (localPlaying ? Math.max(0L, now - anchor) : 0L) - shown) <= 80L) return;
        localBasePos = basePos;
        localAnchor = anchor;
        updateLocalKaraoke(!same);
        ui.removeCallbacks(karaokeTick);
        if (attached && !hidden && localPlaying) scheduleKaraoke();
    }

    private void updateLocalKaraoke(boolean forceBind) {
        if (localMode == 0) return;
        long rawPosMs = localBasePos + (localPlaying ? Math.max(0L, SystemClock.elapsedRealtime() - localAnchor) : 0L);
        if (localDurMs > 0L && rawPosMs > localDurMs) rawPosMs = localDurMs;
        long posSec = rawPosMs / 1000L;
        if (forceBind || posSec != localDrawnSec) {
            localDrawnSec = posSec;
            if (rawProgress != null) {
                rawProgress.setMax(1000);
                rawProgress.setProgress(localDurMs > 0L ? (int) (rawPosMs * 1000.0 / localDurMs) : 0);
            }
            if (rawPos != null) {
                rawPos.setText(rawPosMs > 0L ? formatMs(rawPosMs) : "0:00");
            }
        }
        boolean hasLyrics = !localLines.isEmpty();
        if (nativeMiniKaraoke != null && rawMiniLyric != null) {
            if (hasLyrics && localMode == 1) {
                rawMiniLyric.setVisibility(View.INVISIBLE);
                nativeMiniKaraoke.setVisibility(View.VISIBLE);
            } else {
                rawMiniLyric.setVisibility(View.VISIBLE);
                nativeMiniKaraoke.setVisibility(View.GONE);
            }
        }
        if (nativeMainKaraoke != null && rawMainLyric != null) {
            if (hasLyrics && localMode == 2) {
                rawMainLyric.setVisibility(View.INVISIBLE);
                nativeMainKaraoke.setVisibility(View.VISIBLE);
            } else {
                rawMainLyric.setVisibility(View.VISIBLE);
                nativeMainKaraoke.setVisibility(View.GONE);
            }
        }
        if (!hasLyrics) return;
        long pos = rawPosMs + localOffsetMs;
        int idx = Math.max(0, activeIndex(localLines, pos));
        int sungColor = 0xFFFFFFFF;
        int unsungColor = localDark ? 0x66FFFFFF : 0x78F4F2EF;
        KaraokeCanvas target = localMode == 1 ? nativeMiniKaraoke : nativeMainKaraoke;
        if (target == null) return;
        if (forceBind || idx != localActiveIdx) {
            localActiveIdx = idx;
            LrcLine line = localLines.get(idx);
            if (wholeLines && !line.words.isEmpty()) line = new LrcLine(line.timeMs, line.text, Collections.<LrcWord>emptyList());
            target.bindLine(line, localMode == 1 ? 26f : 32f, unsungColor, sungColor, pos);
            if (localMode == 2) {
                int[] lineColors = localDark
                    ? new int[] { 0x45FFFFFF, 0xFFFFFFFF, 0x88FFFFFF, 0x58FFFFFF, 0x38FFFFFF }
                    : new int[] { 0x58F4F2EF, 0xFFFFFFFF, 0xA8F4F2EF, 0x74F4F2EF, 0x50F4F2EF };
                for (int i = 0; i < rawLyricLines.length; i++) {
                    if (i == 1 || rawLyricLines[i] == null) continue;
                    int lineIdx = idx + i - 1;
                    rawLyricLines[i].setText(lineIdx >= 0 && lineIdx < localLines.size() ? localLines.get(lineIdx).text : "");
                    rawLyricLines[i].setTextColor(lineColors[i]);
                }
            }
        } else {
            target.updateTime(pos);
        }
    }

    private static String formatMs(long ms) {
        long sec = Math.max(0L, ms / 1000L);
        return (sec / 60L) + ":" + ((sec % 60L) < 10L ? "0" : "") + (sec % 60L);
    }

    private void updateGeometry(int x, int y, int width, int height, boolean startHidden) {
        if (!attached || root == null || params == null || windows == null) return;
        boolean changed = params.x != x || params.y != y || params.width != width || params.height != height
            || hidden != startHidden;
        if (!changed) return;
        params.x = x;
        params.y = y;
        params.width = width;
        params.height = height;
        hidden = startHidden;
        params.alpha = startHidden ? 0f : 1f;
        if (startHidden) params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try {
            windows.updateViewLayout(root, params);
        } catch (RuntimeException ignored) { }
    }

    private static WindowManager.LayoutParams buildParams(int x, int y, int w, int h, boolean hidden) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
            Math.max(1, w), Math.max(1, h),
            WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
                | (hidden ? WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : 0),
            PixelFormat.OPAQUE);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        p.x = x;
        p.y = y;
        p.alpha = hidden ? 0f : 1f;
        p.setTitle("K8HomeExternalSplit");
        return p;
    }

    private void bindExternal() {
        if (bound) return;
        Intent svc = new Intent();
        svc.setComponent(new ComponentName(PKG, CLS));
        try {
            bound = ctx.bindService(svc, conn, Context.BIND_AUTO_CREATE);
        } catch (RuntimeException e) {
            Log.w(TAG, "bindService failed", e);
            bound = false;
        }
    }

    private void unbindExternal() {
        if (!bound) return;
        try { ctx.unbindService(conn); } catch (RuntimeException ignored) { }
        bound = false;
        service = null;
    }

    private void sendSubscribe() {
        if (service == null) return;
        Message msg = Message.obtain(null, MSG_SUBSCRIBE);
        msg.replyTo = replyMessenger;
        Bundle b = new Bundle();
        b.putString("instance", INSTANCE_ID);
        b.putInt("version", 1);
        b.putString("theme", darkTheme ? "dark" : "light");
        b.putBoolean("supports_reapply", true);
        b.putBoolean("supports_native_karaoke", true);
        msg.setData(b);
        try { service.send(msg); } catch (RemoteException ignored) { }
    }

    private void sendUnsubscribe() {
        if (service == null) return;
        Message msg = Message.obtain(null, MSG_UNSUBSCRIBE);
        Bundle b = new Bundle();
        b.putString("instance", INSTANCE_ID);
        msg.setData(b);
        try { service.send(msg); } catch (RemoteException ignored) { }
    }

    // ── Lightweight local Enhanced-LRC parser + 16fps pixel karaoke Canvas ─────

    private static final Pattern LINE_TAG = Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?\\]");
    private static final Pattern WORD_TAG = Pattern.compile("<(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?>");

    private static final class LrcWord {
        final long startMs, endMs;
        final int charStart, charEnd;
        LrcWord(long s, long e, int cs, int ce) { startMs = s; endMs = e; charStart = cs; charEnd = ce; }
    }

    private static final class LrcLine {
        final long timeMs;
        final String text;
        final List<LrcWord> words;
        LrcLine(long t, String txt, List<LrcWord> w) { timeMs = t; text = txt; words = w; }
    }

    private static List<LrcLine> parseLrc(String lrc) {
        if (lrc == null || lrc.trim().isEmpty()) return Collections.emptyList();
        List<LrcLine> out = new ArrayList<LrcLine>();
        for (String raw : lrc.split("\\r?\\n")) {
            if (raw == null || raw.isEmpty()) continue;
            Matcher m = LINE_TAG.matcher(raw);
            List<Long> times = new ArrayList<Long>(2);
            int lastEnd = 0;
            while (m.find()) { times.add(parseStamp(m.group(1), m.group(2), m.group(3))); lastEnd = m.end(); }
            if (times.isEmpty()) continue;
            String body = raw.substring(lastEnd).trim();
            if (body.isEmpty()) continue;
            for (Long t : times) {
                long ls = t.longValue();
                if (body.indexOf('<') >= 0 && WORD_TAG.matcher(body).find()) {
                    LrcLine ln = parseEnhanced(ls, body);
                    if (ln != null) out.add(ln);
                } else {
                    out.add(new LrcLine(ls, body, Collections.<LrcWord>emptyList()));
                }
            }
        }
        Collections.sort(out, new Comparator<LrcLine>() {
            @Override public int compare(LrcLine a, LrcLine b) {
                return a.timeMs < b.timeMs ? -1 : (a.timeMs > b.timeMs ? 1 : 0);
            }
        });
        return out;
    }

    private static LrcLine parseEnhanced(long lineStart, String body) {
        Matcher wm = WORD_TAG.matcher(body);
        StringBuilder clean = new StringBuilder(body.length());
        List<Long> starts = new ArrayList<Long>(), ends = new ArrayList<Long>();
        List<Integer> cStarts = new ArrayList<Integer>(), cEnds = new ArrayList<Integer>();
        int cursor = 0;
        long cur = lineStart;
        while (wm.find()) {
            String chunk = body.substring(cursor, wm.start());
            long st = parseStamp(wm.group(1), wm.group(2), wm.group(3));
            if (!chunk.isEmpty()) {
                int cs = clean.length();
                clean.append(chunk);
                int ce = clean.length();
                if (!chunk.trim().isEmpty()) {
                    starts.add(cur); ends.add(st > cur ? st : 0L); cStarts.add(cs); cEnds.add(ce);
                }
            }
            cur = st; cursor = wm.end();
        }
        if (cursor < body.length()) {
            String tail = body.substring(cursor);
            if (!tail.isEmpty()) {
                int cs = clean.length(); clean.append(tail); int ce = clean.length();
                if (!tail.trim().isEmpty()) { starts.add(cur); ends.add(0L); cStarts.add(cs); cEnds.add(ce); }
            }
        }
        String text = clean.toString().trim();
        if (text.isEmpty()) return null;
        int lead = 0;
        while (lead < clean.length() && clean.charAt(lead) <= ' ') lead++;
        int maxLen = text.length();
        List<LrcWord> words = new ArrayList<LrcWord>(starts.size());
        for (int i = 0; i < starts.size(); i++) {
            long ws = starts.get(i).longValue(), ex = ends.get(i).longValue();
            long we = ex > ws ? ex : (i + 1 < starts.size() && starts.get(i + 1).longValue() > ws
                ? starts.get(i + 1).longValue() : ws + 360L);
            int cs = Math.max(0, Math.min(maxLen, cStarts.get(i).intValue() - lead));
            int ce = Math.max(cs, Math.min(maxLen, cEnds.get(i).intValue() - lead));
            if (ce > cs) words.add(new LrcWord(ws, we, cs, ce));
        }
        return new LrcLine(lineStart, text, words);
    }

    private static int activeIndex(List<LrcLine> lines, long posMs) {
        int lo = 0, hi = lines.size() - 1, ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (lines.get(mid).timeMs <= posMs) { ans = mid; lo = mid + 1; } else hi = mid - 1;
        }
        return ans;
    }

    private static long parseStamp(String minS, String secS, String fracS) {
        try {
            long min = Long.parseLong(minS), sec = Long.parseLong(secS), ms = 0L;
            if (fracS != null && !fracS.isEmpty()) {
                if (fracS.length() == 1) ms = Long.parseLong(fracS) * 100L;
                else if (fracS.length() == 2) ms = Long.parseLong(fracS) * 10L;
                else ms = Long.parseLong(fracS.substring(0, 3));
            }
            return min * 60000L + sec * 1000L + ms;
        } catch (NumberFormatException e) { return 0L; }
    }

    private static final class KaraokeCanvas extends View {
        private static final float MAX_LIFT_PX = 2.4f;
        private static final long RISE_MS = 140L;
        private static final long SETTLE_MS = 260L;

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix waveMatrix = new Matrix();
        private LinearGradient waveShader;
        private float cachedFeather = -1f;
        private int cachedSung, cachedUnsung;

        private final List<String> rows = new ArrayList<String>(2);
        private final List<Float> rowWidths = new ArrayList<Float>(2);
        private final List<Integer> rowStarts = new ArrayList<Integer>(2);
        private final List<Integer> rowEnds = new ArrayList<Integer>(2);
        private final List<float[]> rowCharX = new ArrayList<float[]>(2);
        private LrcLine line;
        private long posMs;
        private float lastCharProg = -1f;
        private int unsungColor = 0x66FFFFFF, sungColor = 0xFFFFFFFF;
        private int lastW = -1;

        KaraokeCanvas(Context c) {
            super(c);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextAlign(Paint.Align.LEFT);
        }

        void bindLine(LrcLine ln, float textSizePx, int unsung, int sung, long nowMs) {
            boolean changed = (this.line != ln) || Math.abs(paint.getTextSize() - textSizePx) > 0.5f;
            this.line = ln;
            this.unsungColor = unsung;
            this.sungColor = sung;
            this.posMs = nowMs;
            if (changed) {
                paint.setTextSize(textSizePx);
                lastW = -1;
            }
            compute(nowMs);
            invalidate();
        }

        void updateTime(long nowMs) {
            if (line == null || line.words.isEmpty()) return;
            float prevChar = lastCharProg;
            boolean anim = hasAnimatingWord(line, nowMs) || hasAnimatingWord(line, this.posMs);
            compute(nowMs);
            if (!anim && Math.abs(lastCharProg - prevChar) < 0.005f) return;
            this.posMs = nowMs;
            invalidate();
        }

        private static boolean hasAnimatingWord(LrcLine ln, long nowMs) {
            for (int i = 0; i < ln.words.size(); i++) {
                LrcWord w = ln.words.get(i);
                if (nowMs >= w.startMs && nowMs <= w.endMs + SETTLE_MS) return true;
            }
            return false;
        }

        private static float wordLiftPx(LrcWord w, long nowMs) {
            if (nowMs <= w.startMs) return 0f;
            if (nowMs < w.endMs) {
                float p = Math.min(1f, (float) (nowMs - w.startMs) / (float) RISE_MS);
                float inv = 1f - p;
                return MAX_LIFT_PX * (1f - inv * inv * inv);
            }
            long after = nowMs - w.endMs;
            if (after >= SETTLE_MS) return 0f;
            float q = (float) after / (float) SETTLE_MS;
            return MAX_LIFT_PX * (1f - q * q * (3f - 2f * q));
        }

        private static int blendArgb(int c0, int c1, float t) {
            int a0 = (c0 >>> 24) & 0xFF, r0 = (c0 >>> 16) & 0xFF, g0 = (c0 >>> 8) & 0xFF, b0 = c0 & 0xFF;
            int a1 = (c1 >>> 24) & 0xFF, r1 = (c1 >>> 16) & 0xFF, g1 = (c1 >>> 8) & 0xFF, b1 = c1 & 0xFF;
            return (Math.round(a0 + (a1 - a0) * t) << 24)
                | (Math.round(r0 + (r1 - r0) * t) << 16)
                | (Math.round(g0 + (g1 - g0) * t) << 8)
                | Math.round(b0 + (b1 - b0) * t);
        }

        private void ensureWaveShader(float feather) {
            if (waveShader != null && Math.abs(cachedFeather - feather) < 0.5f
                    && cachedSung == sungColor && cachedUnsung == unsungColor) return;
            cachedFeather = feather;
            cachedSung = sungColor;
            cachedUnsung = unsungColor;
            int mid = blendArgb(sungColor, unsungColor, 0.50f);
            waveShader = new LinearGradient(0f, 0f, feather, 0f,
                new int[] { sungColor, mid, unsungColor },
                new float[] { 0f, 0.48f, 1f },
                Shader.TileMode.CLAMP);
        }

        private void compute(long nowMs) {
            if (line == null || line.words.isEmpty()) { lastCharProg = 0f; return; }
            float cp = 0f;
            for (int i = 0; i < line.words.size(); i++) {
                LrcWord w = line.words.get(i);
                if (nowMs >= w.endMs) { cp = w.charEnd; }
                else if (nowMs >= w.startMs) {
                    float f = (float) (nowMs - w.startMs) / (float) Math.max(1L, w.endMs - w.startMs);
                    cp = w.charStart + (w.charEnd - w.charStart) * Math.max(0f, Math.min(1f, f));
                    break;
                } else break;
            }
            lastCharProg = cp;
        }

        private void wrap(int availW) {
            if (availW <= 0) availW = 480;
            if (availW == lastW) return;
            lastW = availW;
            rows.clear(); rowWidths.clear(); rowStarts.clear(); rowEnds.clear(); rowCharX.clear();
            if (line == null || line.text.isEmpty()) return;
            String text = line.text;
            int start = 0, len = text.length();
            while (start < len) {
                int count = paint.breakText(text, start, len, true, availW, null);
                if (count <= 0) count = 1;
                int end = start + count;
                if (end < len) { int sp = text.lastIndexOf(' ', end); if (sp > start) end = sp + 1; }
                int ts = start, te = end;
                while (ts < te && text.charAt(ts) == ' ') ts++;
                while (te > ts && text.charAt(te - 1) == ' ') te--;
                if (te > ts) {
                    if (rows.size() == 1 && end < len) {
                        String rest = text.substring(ts).trim();
                        int fit = paint.breakText(rest, true, Math.max(40, availW - paint.measureText("…")), null);
                        String ell = (fit > 0 ? rest.substring(0, fit).trim() : "") + "…";
                        float[] cx = buildCharX(ell);
                        rows.add(ell); rowWidths.add(cx[ell.length()]); rowStarts.add(ts); rowEnds.add(Math.min(len, ts + ell.length())); rowCharX.add(cx);
                        break;
                    }
                    String seg = text.substring(ts, te);
                    float[] cx = buildCharX(seg);
                    rows.add(seg); rowWidths.add(cx[seg.length()]); rowStarts.add(ts); rowEnds.add(te); rowCharX.add(cx);
                }
                start = end;
                while (start < len && text.charAt(start) == ' ') start++;
            }
        }

        private float[] buildCharX(String seg) {
            int n = seg.length();
            float[] widths = new float[n];
            paint.getTextWidths(seg, widths);
            float[] cum = new float[n + 1];
            float acc = 0f;
            for (int i = 0; i < n; i++) { acc += widths[i]; cum[i + 1] = acc; }
            return cum;
        }

        private static float charXAt(float[] cum, float lc) {
            int len = cum.length - 1;
            if (lc <= 0f || len <= 0) return 0f;
            if (lc >= len) return cum[len];
            int whole = (int) lc;
            float frac = lc - whole;
            return (frac <= 0.001f || whole >= len) ? cum[whole] : cum[whole] + (cum[whole + 1] - cum[whole]) * frac;
        }

        private void drawRowWithWordFloat(Canvas c, String r, float[] cum, int rS, int rE, float x, float base) {
            int rLen = r.length(), cursor = 0;
            for (int wi = 0; wi < line.words.size(); wi++) {
                LrcWord w = line.words.get(wi);
                if (w.charEnd <= rS) continue;
                if (w.charStart >= rE) break;
                float lift = wordLiftPx(w, posMs);
                if (lift < 0.08f) continue;
                int ws = Math.max(cursor, w.charStart - rS), we = Math.min(rLen, w.charEnd - rS);
                if (we <= ws) continue;
                if (ws > cursor) c.drawText(r, cursor, ws, x + cum[cursor], base, paint);
                c.drawText(r, ws, we, x + cum[ws], base - lift, paint);
                cursor = we;
            }
            if (cursor == 0) c.drawText(r, x, base, paint);
            else if (cursor < rLen) c.drawText(r, cursor, rLen, x + cum[cursor], base, paint);
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth();
            if (w <= 0 || line == null || line.text.isEmpty()) return;
            wrap(w - 12);
            if (rows.isEmpty()) return;
            Paint.FontMetrics fm = paint.getFontMetrics();
            float lineH = (fm.descent - fm.ascent) * 1.24f;
            float totalH = rows.size() * lineH;
            float yTop = Math.max(2f, (getHeight() - totalH) * 0.5f);
            float feather = Math.max(18f, paint.getTextSize() * 1.15f);

            for (int i = 0; i < rows.size(); i++) {
                String r = rows.get(i);
                float rw = rowWidths.get(i).floatValue();
                int rS = rowStarts.get(i).intValue(), rE = rowEnds.get(i).intValue();
                float[] cum = rowCharX.get(i);
                float x = (w - rw) * 0.5f, base = yTop - fm.ascent;
                if (line.words.isEmpty()) {
                    paint.setShader(null);
                    paint.setColor(sungColor);
                    c.drawText(r, x, base, paint);
                } else {
                    float localProg = lastCharProg - rS;
                    int rLen = r.length();
                    if (localProg <= 0.001f) {
                        paint.setShader(null);
                        paint.setColor(unsungColor);
                        drawRowWithWordFloat(c, r, cum, rS, rE, x, base);
                    } else if (localProg >= rLen - 0.001f) {
                        paint.setShader(null);
                        paint.setColor(sungColor);
                        drawRowWithWordFloat(c, r, cum, rS, rE, x, base);
                    } else {
                        float fillPx = charXAt(cum, localProg);
                        float ratio = rw > 0.5f ? Math.max(0f, Math.min(1f, fillPx / rw)) : 1f;
                        float gradStart = x + fillPx - feather * (1f - ratio);
                        ensureWaveShader(feather);
                        waveMatrix.setTranslate(gradStart, 0f);
                        waveShader.setLocalMatrix(waveMatrix);
                        paint.setColor(0xFFFFFFFF);
                        paint.setShader(waveShader);
                        drawRowWithWordFloat(c, r, cum, rS, rE, x, base);
                        paint.setShader(null);
                    }
                }
                yTop += lineH;
            }
        }
    }

    /**
     * Passes normal taps through to RemoteViews buttons, while capturing clear vertical swipes
     * (page flip) and left-edge right swipes (close split panel).
     */
    private final class SwipeHostFrame extends FrameLayout {
        private float downX, downY;
        private boolean consumed;

        SwipeHostFrame(Context c) {
            super(c);
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = ev.getX();
                downY = ev.getY();
                consumed = false;
                return false;
            }
            if (action == MotionEvent.ACTION_MOVE && !consumed) {
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                if (Math.abs(dy) > 54f && Math.abs(dy) > Math.abs(dx) * 1.4f) {
                    consumed = true;
                    final int delta = dy < 0f ? 1 : -1;
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (callbacks != null) callbacks.onStepPage(delta);
                        }
                    });
                    return true;
                }
                if (downX < 40f && dx > 48f && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                    consumed = true;
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (callbacks != null) callbacks.onCloseSplit();
                        }
                    });
                    return true;
                }
            }
            return consumed;
        }
    }
}
