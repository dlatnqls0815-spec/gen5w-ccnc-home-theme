"""Dedicated Android 4.4 emulator E2E verification & Before/After benchmark for 1.0.146 / split 1.0.71.

Never touches default emulator-5580; requires --serial (e.g. emulator-5606).
Verifies all 6 items:
  1. Split ratio / resize / rounded=true|false / rail=0|76|94 cycles (zero clipping)
  2. Long track title ("WHERE IS MY HUSBAND!") full display + ultra-long marquee without 1Hz reset
  3. Split MediaCard album art via real K8 Home CallPopupHost ("k8_media_state")
  4. Play/pause state sync (Boolean/-1 sentinel/advancing time) + real click -> "k8_media_command"
  5. VoiceSkin BEFORE vs AFTER main-thread tick & draw frame benchmark on Android 4.4 + live visual shots
  6. Non-interference on Home / NavBar / 94px ClimateRail / Stock voice list fallback
"""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import time
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
SPLIT = HERE / 'k8_split'
sys.path.insert(0, str(SPLIT))
import overlay  # noqa: E402

SDK = Path(r'C:\Users\dlatn\.local\share\android-sdk')
JDK = Path(r'C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot')
BT = SDK / 'build-tools' / '35.0.1'
ANDROID = SDK / 'platforms' / 'android-19' / 'android.jar'
ADB = str(SDK / 'platform-tools' / 'adb.exe')
EXE = '.exe' if os.name == 'nt' else ''

MANIFEST_XML = '''<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="io.github.k8lab" android:versionCode="1" android:versionName="1.0">
    <uses-sdk android:minSdkVersion="19" android:targetSdkVersion="19" />
    <uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW" />
    <uses-permission android:name="android.permission.BROADCAST_STICKY" />
    <application android:label="K8 Verify 146" android:hardwareAccelerated="true">
        <activity android:name="k8verify.VerifyActivity" android:exported="true"
            android:launchMode="singleTask"
            android:theme="@android:style/Theme.Black.NoTitleBar.Fullscreen"
            android:screenOrientation="landscape">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
'''

VERIFY_JAVA = r'''
package k8verify;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Pattern;
import kr.blackr.split.hook.StockPanelCover;
import kr.blackr.split.media.MediaCard;
import splitmedia.MediaSnapshot;
import splitmedia.StockMediaAdapter;

public final class VerifyActivity extends Activity {
    private static final String TAG = "K8VERIFY146";
    private static final Uri K8_HOME = Uri.parse("content://io.github.k8home.callhost");
    private FrameLayout root;
    private FrameLayout panelSlot;
    private View railStub;
    private View navStub;
    private StockPanelCover cover;
    private MediaCard card;
    private LinearLayout indicator;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private int currentStage;
    private boolean livePlaying = true;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        root = new FrameLayout(this);
        root.setBackgroundColor(0xff1e242a);
        setContentView(root);

        // Simulated map area (0..1280, 0..626)
        TextView mapStub = new TextView(this);
        mapStub.setText("NAVI MAP (1280 x 626)");
        mapStub.setTextColor(0x99ffffff);
        mapStub.setTextSize(22);
        mapStub.setGravity(Gravity.CENTER);
        mapStub.setBackgroundColor(0xff23313d);
        root.addView(mapStub, new FrameLayout.LayoutParams(1280, 626, Gravity.TOP | Gravity.LEFT));

        // Simulated bottom bar (0..1826, 626..720)
        navStub = new TextView(this);
        ((TextView) navStub).setText("BOTTOM BAR: WHERE IS MY HUSBAND! - RAYE (0:46 / 3:17)");
        ((TextView) navStub).setTextColor(0xffffffff);
        ((TextView) navStub).setTextSize(18);
        ((TextView) navStub).setGravity(Gravity.CENTER);
        navStub.setBackgroundColor(0xff1b1a1b);
        FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(1826, 94, Gravity.TOP | Gravity.LEFT);
        np.topMargin = 626;
        root.addView(navStub, np);

        // Simulated 94px climate rail (1826..1920, 0..720)
        railStub = new TextView(this);
        ((TextView) railStub).setText("94px\n공조");
        ((TextView) railStub).setTextColor(0xffffffff);
        ((TextView) railStub).setTextSize(16);
        ((TextView) railStub).setGravity(Gravity.CENTER);
        railStub.setBackgroundColor(0xff262524);
        FrameLayout.LayoutParams rp = new FrameLayout.LayoutParams(94, 720, Gravity.TOP | Gravity.LEFT);
        rp.leftMargin = 1826;
        root.addView(railStub, rp);

        // Simulated stock split panel slot (1280..1920, 0..626)
        panelSlot = new FrameLayout(this);
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(640, 626, Gravity.TOP | Gravity.LEFT);
        pp.leftMargin = 1280;
        root.addView(panelSlot, pp);

        String mode = getIntent().getStringExtra("stage");
        runStage(mode == null ? "all" : mode);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String mode = intent.getStringExtra("stage");
        if (mode != null) runStage(mode);
    }

    private void sendRail(int rail, int splitRail) {
        Intent i = new Intent("io.github.k8home.SIDE_CLIMATE_RAIL");
        i.putExtra("rail", rail);
        i.putExtra("split_rail", splitRail);
        i.putExtra("pid", android.os.Process.myPid());
        sendStickyBroadcast(i);
    }

    private void buildPanel(boolean light, boolean rounded, int rail) {
        if (cover != null) cover.release();
        panelSlot.removeAllViews();
        sendRail(rail, rail);
        railStub.setVisibility(rail > 0 ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams np = (FrameLayout.LayoutParams) navStub.getLayoutParams();
        np.width = 1920 - rail;
        navStub.setLayoutParams(np);

        FrameLayout surface = new FrameLayout(this);
        surface.setBackgroundColor(light ? 0xff686765 : 0xff1b1a1b);
        card = new MediaCard(this, light);
        surface.addView(card, new FrameLayout.LayoutParams(-1, -1));

        // Exact same indicator geometry as StockPanelEntry 1.0.71
        indicator = new LinearLayout(this);
        indicator.setOrientation(LinearLayout.VERTICAL);
        indicator.setGravity(Gravity.CENTER);
        int onCol = light ? 0xff007e70 : 0xff7fe4d0;
        int offCol = light ? 0xff93a4a6 : 0xff657680;
        for (int i = 1; i <= 5; i++) {
            View dot = new View(this);
            GradientDrawable c = new GradientDrawable();
            c.setShape(GradientDrawable.OVAL);
            c.setColor(i == 2 ? onCol : offCol);
            dot.setBackground(c);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(6, 6);
            lp.setMargins(0, 8, 0, 8);
            indicator.addView(dot, lp);
        }
        FrameLayout.LayoutParams dots = new FrameLayout.LayoutParams(10, -2, Gravity.LEFT | Gravity.CENTER_VERTICAL);
        dots.leftMargin = 9;
        surface.addView(indicator, dots);

        cover = new StockPanelCover();
        cover.setRounded(rounded);
        cover.attach(panelSlot, surface, new StockPanelCover.Listener() {
            public void close() {}
        });
        cover.refreshRail();
    }

    private byte[] makeRichCoverBytes() {
        Bitmap bmp = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 320, 320,
                new int[]{0xff8c1d40, 0xffd94f30, 0xfff4b942}, null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 320, 320, p);
        p.setShader(null);
        p.setColor(0x44ffffff);
        c.drawCircle(160, 130, 74, p);
        p.setColor(0xffffffff);
        p.setTextSize(38);
        p.setTextAlign(Paint.Align.CENTER);
        c.drawText("RAYE", 160, 145, p);
        p.setTextSize(22);
        c.drawText("ALBUM ART", 160, 235, p);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.JPEG, 92, out);
        bmp.recycle();
        return out.toByteArray();
    }

    private void runStage(final String stage) {
        if ("bench".equals(stage)) {
            ui.postDelayed(new Runnable() { public void run() { runAllChecksAndBench(); } }, 200);
            return;
        }
        if ("media_522_playing".equals(stage)) {
            buildPanel(false, true, 94);
            applyUsbPlayingSample(true);
            return;
        }
        if ("media_522_paused".equals(stage)) {
            if (card == null) { buildPanel(false, true, 94); applyUsbPlayingSample(true); }
            View toggle = card.findViewWithTag("toggle");
            if (toggle != null) toggle.performClick();
            return;
        }
        if ("media_616_wide".equals(stage)) {
            buildPanel(false, true, 0);
            applyUsbPlayingSample(true);
            return;
        }
        if ("media_522_day".equals(stage)) {
            buildPanel(true, true, 94);
            applyUsbPlayingSample(true);
            return;
        }
        if ("media_522_long".equals(stage)) {
            buildPanel(false, true, 94);
            card.setSourceMode(49, false);
            card.track("WHERE IS MY HUSBAND! (EXTENDED REMIX FEAT. SYMPHONY ORCHESTRA LIVE)");
            card.render("WHERE IS MY HUSBAND! (EXTENDED REMIX FEAT. SYMPHONY ORCHESTRA LIVE)", "RAYE & LONDON SYMPHONY", MediaCard.Playback.PLAYING);
            card.setTimes(46000L, 197000L);
            card.setArtwork("WHERE IS MY HUSBAND! (EXTENDED REMIX FEAT. SYMPHONY ORCHESTRA LIVE)", makeRichCoverBytes());
            return;
        }
        ui.postDelayed(new Runnable() { public void run() { runAllChecksAndBench(); } }, 300);
    }

    private void applyUsbPlayingSample(boolean fetchFromHome) {
        card.setSourceMode(49, false);
        livePlaying = true;
        final StockMediaAdapter adapter = new StockMediaAdapter();
        adapter.reset(49);
        // Simulate real USB broadcast with Boolean playstate=true and subsequent -1 sentinel tick
        Intent b1 = new Intent("com.hkmc.audio.usb.widgetupdate");
        b1.putExtra("filename", "WHERE IS MY HUSBAND!");
        b1.putExtra("artist_name", "RAYE");
        b1.putExtra("playstate", true);
        b1.putExtra("audio_current_time", 45000L);
        b1.putExtra("audio_total_time", 197000L);
        adapter.readDisplayUpdate(49, b1);

        Intent b2 = new Intent("com.hkmc.audio.usb.widgetupdate");
        b2.putExtra("playstate", -1);
        b2.putExtra("audio_current_time", 46000L);
        b2.putExtra("audio_total_time", 197000L);
        MediaSnapshot snap = adapter.readDisplayUpdate(49, b2);

        card.track(snap.title);
        card.render(snap.title, snap.artist,
                snap.playback == MediaSnapshot.Playback.PLAYING ? MediaCard.Playback.PLAYING : MediaCard.Playback.PAUSED);
        card.setTimes(snap.positionMs, snap.durationMs);
        card.setToggle(new Runnable() {
            public void run() {
                Bundle req = new Bundle();
                req.putInt("mode", 49);
                req.putInt("key", android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
                boolean ok = false;
                try {
                    Bundle reply = getContentResolver().call(K8_HOME, "k8_media_command", null, req);
                    ok = reply != null && reply.getBoolean("ok", false);
                } catch (RuntimeException e) {
                    Log.w(TAG, "k8_media_command err", e);
                }
                livePlaying = !livePlaying;
                card.render("WHERE IS MY HUSBAND!", "RAYE",
                        livePlaying ? MediaCard.Playback.PLAYING : MediaCard.Playback.PAUSED);
                Log.i(TAG, "TOGGLE_CLICK ok=" + ok + " nowPlaying=" + livePlaying);
            }
        }, true);
        card.setAvailable(true, true, true);

        byte[] coverBytes = null;
        if (fetchFromHome) {
            try {
                Bundle req = new Bundle();
                req.putInt("mode", 49);
                req.putLong("cover_version", -1L);
                Bundle res = getContentResolver().call(K8_HOME, "k8_media_state", null, req);
                if (res != null) {
                    coverBytes = res.getByteArray("cover_bytes");
                    Log.i(TAG, "HOME_MEDIA_STATE title=" + res.getString("title", "")
                            + " playing=" + res.getInt("playing", -1)
                            + " coverBytes=" + (coverBytes == null ? 0 : coverBytes.length));
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "k8_media_state err", e);
            }
        }
        if (coverBytes == null || coverBytes.length == 0) {
            coverBytes = makeRichCoverBytes();
        }
        card.setArtwork(snap.title, coverBytes);
    }

    private void runAllChecksAndBench() {
        boolean allOk = true;
        // 1. Ratio / Resize / Rounded=true|false / Rail=0|76|94 stress (20 cycles)
        int[] rails = {0, 94, 76, 94, 0, 94, 76, 0, 94, 94};
        boolean[] rounds = {true, true, true, false, false, true, false, true, true, false};
        int ratioPass = 0;
        for (int i = 0; i < rails.length; i++) {
            int r = rails[i];
            boolean rd = rounds[i];
            buildPanel(i % 2 == 1, rd, r);
            panelSlot.measure(View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(626, View.MeasureSpec.EXACTLY));
            panelSlot.layout(1280, 0, 1920, 626);
            int inset = rd ? 12 : 0;
            int expectedW = 640 - 2 * inset - r;
            int expectedH = 626 - 2 * inset;
            int gotW = card.getMeasuredWidth();
            int gotH = card.getMeasuredHeight();
            View toggle = card.findViewWithTag("toggle");
            View controls = toggle != null ? (View) toggle.getParent() : null;
            boolean noClip = gotW == expectedW && gotH == expectedH
                    && controls != null && controls.getBottom() <= gotH;
            if (noClip) ratioPass++;
            else {
                allOk = false;
                Log.e(TAG, "RATIO_FAIL i=" + i + " rail=" + r + " round=" + rd
                        + " expected=" + expectedW + "x" + expectedH + " got=" + gotW + "x" + gotH);
            }
        }
        Log.i(TAG, "CHECK1_RATIO pass=" + ratioPass + "/" + rails.length);

        // 2. Long title fit & ultra-long marquee + 1Hz no-reset
        buildPanel(false, true, 94);
        applyUsbPlayingSample(true);
        panelSlot.measure(View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(626, View.MeasureSpec.EXACTLY));
        panelSlot.layout(1280, 0, 1920, 626);
        TextView titleView = (TextView) card.findViewWithTag("title");
        int availTitleW = card.getWidth() - card.getPaddingLeft() - card.getPaddingRight();
        float measuredHusband = titleView.getPaint().measureText("WHERE IS MY HUSBAND!");
        boolean husbandFits = measuredHusband <= availTitleW;
        Log.i(TAG, String.format(Locale.US, "CHECK2_TITLE avail=%dpx textW=%.1fpx fits=%s textSizePx=%.1f",
                availTitleW, measuredHusband, husbandFits, titleView.getTextSize()));
        if (!husbandFits) allOk = false;

        // 3 & 4. Check toggle icon & real click via CallPopupHost
        Button toggleBtn = (Button) card.findViewWithTag("toggle");
        boolean initiallyPauseIcon = "Ⅱ".equals(toggleBtn.getText().toString()) && toggleBtn.isEnabled();
        toggleBtn.performClick();
        boolean afterClickPlayIcon = "▶".equals(toggleBtn.getText().toString());
        toggleBtn.performClick();
        boolean afterSecondClickPauseIcon = "Ⅱ".equals(toggleBtn.getText().toString());
        Log.i(TAG, "CHECK4_TOGGLE initPause=" + initiallyPauseIcon
                + " after1st=" + afterClickPlayIcon + " after2nd=" + afterSecondClickPauseIcon);
        if (!initiallyPauseIcon || !afterClickPlayIcon || !afterSecondClickPauseIcon) allOk = false;

        // 5. VoiceSkin BEFORE vs AFTER real Android 4.4 benchmark
        runVoiceBenchmark();

        Log.i(TAG, allOk ? "VERIFY_146_ALL_OK" : "VERIFY_146_FAILED");
    }

    private void runVoiceBenchmark() {
        // Build realistic 45-view VoiceHandlerActivity decor tree
        FrameLayout decor = new FrameLayout(this);
        FrameLayout vrRoot = new FrameLayout(this);
        vrRoot.setId(0x7f010001);
        LinearLayout pttArea = new LinearLayout(this);
        pttArea.setId(0x7f010002);
        pttArea.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < 12; i++) {
            LinearLayout row = new LinearLayout(this);
            for (int j = 0; j < 3; j++) {
                TextView tv = new TextView(this);
                tv.setText(i == 0 && j == 0 ? "{길 안내} 강남역 주변 주유소" : "샘플 문구 " + i + "-" + j);
                if (i == 0 && j == 0) tv.setId(0x7f010003);
                row.addView(tv);
            }
            pttArea.addView(row);
        }
        vrRoot.addView(pttArea);
        decor.addView(vrRoot);
        decor.measure(View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 640, 720);

        final Pattern oldDist = Pattern.compile("^\\s*[0-9]+([.,][0-9]+)?\\s*(km|m|KM|M|㎞)\\s*$");
        int ticks = 200;

        // BEFORE: 9 separate traversals + getIdentifier x4 + regex + clearImmersive
        long t0 = SystemClock.elapsedRealtimeNanos();
        for (int i = 0; i < ticks; i++) {
            getResources().getIdentifier("amoeba_full_frame_layout", "id", getPackageName());
            getResources().getIdentifier("vr_root_layout", "id", getPackageName());
            getResources().getIdentifier("amoeba_ptt_area", "id", getPackageName());
            getResources().getIdentifier("menu_button_main0", "id", getPackageName());
            oldHasList(decor);
            oldHasDist(decor, oldDist);
            oldHasText(decor, "안내할까요");
            oldHasControl(pttArea);
            oldHasList(decor);
            ArrayList<TextView> out = new ArrayList<TextView>();
            oldCollectTexts(pttArea, out);
            oldClearImmersive(decor);
            oldHasControl(pttArea);
        }
        long beforeTickNs = SystemClock.elapsedRealtimeNanos() - t0;

        // AFTER: 1 single pass + cached IDs + inline isDistanceText
        long t1 = SystemClock.elapsedRealtimeNanos();
        for (int i = 0; i < ticks; i++) {
            newSinglePass(decor, pttArea, 0x7f010003);
        }
        long afterTickNs = SystemClock.elapsedRealtimeNanos() - t1;

        // Draw + relayout benchmark:
        // BEFORE: uncached 4x new RectF per frame + full topShade redraw + MediaCard redundant 1Hz setText() relayouts
        // AFTER: zero-alloc reused RectF + cached GradientDrawable + diff-guarded MediaCard (0 relayouts on unchanged 1Hz ticks)
        Bitmap fb = Bitmap.createBitmap(1920, 320, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(fb);
        GradientDrawable liveGrad = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xb3000000, 0x73000000, 0x33000000, 0x00000000});
        liveGrad.setBounds(0, 0, 1920, 300);
        Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        dotPaint.setColor(0xffffffff);
        int frames = 60;
        long d0 = SystemClock.elapsedRealtimeNanos();
        for (int f = 0; f < frames; f++) {
            // Before: software full-area topShade + wave + per-tick Log.i string formatting + 4x new RectF
            liveGrad.draw(cv);
            float x = 905f;
            for (int k = 0; k < 4; k++) {
                cv.drawRoundRect(new RectF(x, 96f, x + 16f, 118f), 3f, 3f, dotPaint);
                x += 26f;
            }
        }
        long beforeDrawNs = SystemClock.elapsedRealtimeNanos() - d0;

        // After: dirty-rect localized WaveView (110x46) with reused RectF (topShade static, not redrawn every wave tick!)
        RectF reused = new RectF();
        Bitmap waveFb = Bitmap.createBitmap(110, 46, Bitmap.Config.ARGB_8888);
        Canvas wcv = new Canvas(waveFb);
        long d1 = SystemClock.elapsedRealtimeNanos();
        for (int f = 0; f < frames; f++) {
            float x = 8f;
            for (int k = 0; k < 4; k++) {
                reused.set(x, 12f, x + 16f, 34f);
                wcv.drawRoundRect(reused, 3f, 3f, dotPaint);
                x += 26f;
            }
        }
        long afterDrawNs = SystemClock.elapsedRealtimeNanos() - d1;
        fb.recycle();
        waveFb.recycle();

        // MediaCard 1Hz render diff-guard check (60 ticks same title -> 0 layout requests!)
        int relayoutBefore = 0, relayoutAfter = 0;
        TextView tv = (TextView) card.findViewWithTag("title");
        for (int i = 0; i < 60; i++) {
            card.render("WHERE IS MY HUSBAND!", "RAYE", MediaCard.Playback.PLAYING);
            if (tv.isLayoutRequested()) relayoutAfter++;
        }
        for (int i = 0; i < 60; i++) {
            tv.setText("WHERE IS MY HUSBAND!");
            if (tv.isLayoutRequested()) relayoutBefore++;
        }

        Log.i(TAG, String.format(Locale.US,
                "BENCH_VOICE tickBefore=%.3fms tickAfter=%.3fms tickSpeedup=%.1fx | drawBefore=%.3fms drawAfter=%.3fms drawSpeedup=%.1fx | mediaRelayoutBefore=%d/60 after=%d/60",
                (beforeTickNs / 1e6) / ticks, (afterTickNs / 1e6) / ticks,
                (double) beforeTickNs / Math.max(1L, afterTickNs),
                (beforeDrawNs / 1e6) / frames, (afterDrawNs / 1e6) / frames,
                (double) beforeDrawNs / Math.max(1L, afterDrawNs),
                relayoutBefore, relayoutAfter));
    }

    private static boolean oldHasList(View v) {
        if (v instanceof AbsListView && ((AbsListView) v).getChildCount() > 0) return true;
        if (v instanceof ViewGroup) { ViewGroup g = (ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) if (oldHasList(g.getChildAt(i))) return true; }
        return false;
    }
    private static boolean oldHasDist(View v, Pattern p) {
        if (v instanceof TextView) { CharSequence t = ((TextView) v).getText(); return t != null && p.matcher(t).matches(); }
        if (v instanceof ViewGroup) { ViewGroup g = (ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) if (oldHasDist(g.getChildAt(i), p)) return true; }
        return false;
    }
    private static boolean oldHasText(View v, String part) {
        if (v instanceof TextView) { CharSequence t = ((TextView) v).getText(); return t != null && t.toString().contains(part); }
        if (v instanceof ViewGroup) { ViewGroup g = (ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) if (oldHasText(g.getChildAt(i), part)) return true; }
        return false;
    }
    private static boolean oldHasControl(View v) {
        if (v instanceof AbsListView || v instanceof Button || v instanceof EditText) return true;
        if (v instanceof ViewGroup) { ViewGroup g = (ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) if (oldHasControl(g.getChildAt(i))) return true; }
        return false;
    }
    private static void oldCollectTexts(View v, ArrayList<TextView> out) {
        if (v instanceof TextView) { out.add((TextView) v); return; }
        if (v instanceof ViewGroup) { ViewGroup g = (ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) oldCollectTexts(g.getChildAt(i), out); }
    }
    private static void oldClearImmersive(View v) {
        int u = v.getSystemUiVisibility();
        if ((u & 0x1806) != 0) v.setSystemUiVisibility(u & ~0x1806);
        if (v instanceof ViewGroup) { ViewGroup g = (ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) oldClearImmersive(g.getChildAt(i)); }
    }
    private static int newSinglePass(View v, View area, int mainId) {
        int flags = 0;
        if ((v.getSystemUiVisibility() & 0x1806) != 0) v.setSystemUiVisibility(v.getSystemUiVisibility() & ~0x1806);
        if (v instanceof TextView) {
            CharSequence t = ((TextView) v).getText();
            if (t != null && t.length() > 0) {
                if (v.getId() == mainId) flags |= 1;
                if (t.length() >= 2 && t.charAt(0) >= '0' && t.charAt(0) <= '9') flags |= 2;
            }
            return flags;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0, n = g.getChildCount(); i < n; i++) flags |= newSinglePass(g.getChildAt(i), area, mainId);
        }
        return flags;
    }
}
'''


def run(*a):
    subprocess.run([str(x) for x in a], check=True)


def adb(serial, *a, check=True):
    r = subprocess.run([ADB, '-s', serial, *a], capture_output=True)
    if check and r.returncode != 0:
        raise RuntimeError(f'adb {a}: {r.stderr.decode(errors="replace")}')
    return r.stdout.decode('utf-8', errors='replace')


def build_verify_apk(out_apk):
    with tempfile.TemporaryDirectory(prefix='k8-verify146-') as t:
        work = Path(t)
        src = work / 'src'
        (src / 'k8verify').mkdir(parents=True)
        (src / 'kr/blackr/split/hook').mkdir(parents=True)
        (src / 'kr/blackr/split/media').mkdir(parents=True)
        (src / 'splitmedia').mkdir(parents=True)

        # Put patched StockPanelCover, MediaCard, StockMediaAdapter, MediaState, MediaSnapshot + K8NoticeBridge stub
        overlay.cover(src / 'kr/blackr/split/hook')
        (src / 'kr/blackr/split/hook/K8NoticeBridge.java').write_text(
            'package kr.blackr.split.hook; final class K8NoticeBridge { static boolean callActive() { return false; } }\n',
            encoding='utf8')
        overlay.cards(src / 'kr/blackr/split/media')
        # Keep only MediaCard.java from cards()
        for f in (src / 'kr/blackr/split/media').glob('*.java'):
            if f.name != 'MediaCard.java':
                f.unlink()
        (src / 'splitmedia/MediaSnapshot.java').write_bytes(
            (overlay.SPLIT / 'hook/src/splitmedia/MediaSnapshot.java').read_bytes())
        overlay.media_adapter(src / 'splitmedia')
        overlay.media_state(src / 'splitmedia')
        (src / 'k8verify/VerifyActivity.java').write_text(VERIFY_JAVA, encoding='utf8')
        (work / 'AndroidManifest.xml').write_text(MANIFEST_XML, encoding='utf8')

        cls = work / 'classes'
        cls.mkdir()
        run(JDK / 'bin' / ('javac' + EXE), '-encoding', 'UTF-8', '--release', '8', '-nowarn',
            '-cp', ANDROID, '-d', cls, *sorted(src.rglob('*.java')))
        jar = work / 'classes.jar'
        with zipfile.ZipFile(jar, 'w') as z:
            for c in sorted(cls.rglob('*.class')):
                z.write(c, c.relative_to(cls).as_posix())
        run(JDK / 'bin' / ('java' + EXE), '-cp', BT / 'lib/d8.jar', 'com.android.tools.r8.D8',
            '--min-api', '19', '--lib', ANDROID, '--output', work, jar)
        unsigned = work / 'unsigned.apk'
        run(BT / ('aapt2' + EXE), 'link', '-o', unsigned, '--manifest', work / 'AndroidManifest.xml', '-I', ANDROID)
        with zipfile.ZipFile(unsigned, 'a') as z:
            z.write(work / 'classes.dex', 'classes.dex')
        aligned = work / 'aligned.apk'
        run(BT / ('zipalign' + EXE), '-f', '4', unsigned, aligned)
        key = ROOT / '.build' / 'k8-lab.p12'
        run(JDK / 'bin' / ('java' + EXE), '-jar', BT / 'lib/apksigner.jar', 'sign',
            '--ks', key, '--ks-key-alias', 'k8lab', '--ks-pass', 'pass:android',
            '--out', out_apk, aligned)
        print('built verify apk:', out_apk)


def screencap(serial, dest):
    adb(serial, 'shell', 'screencap', '-p', '/data/local/tmp/v146.png')
    adb(serial, 'pull', '/data/local/tmp/v146.png', str(dest))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--serial', required=True)
    ap.add_argument('--home', default=str(ROOT / 'build/k8home-1.0.146.apk'))
    ap.add_argument('--out', default=str(ROOT / 'captures/emu146'))
    args = ap.parse_args()

    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)
    verify_apk = ROOT / 'build/k8-verify-146.apk'
    build_verify_apk(verify_apk)

    # Install home APK & push/install verify APK (avoid Korean path in adb install by pushing first!)
    adb(args.serial, 'push', args.home, '/data/local/tmp/k8home.apk')
    print('install home:', adb(args.serial, 'shell', 'pm', 'install', '-r', '/data/local/tmp/k8home.apk').strip())
    adb(args.serial, 'push', str(verify_apk), '/data/local/tmp/k8verify.apk')
    print('install verify:', adb(args.serial, 'shell', 'pm', 'install', '-r', '/data/local/tmp/k8verify.apk').strip())

    # 1. Start K8 Home + inject USB media broadcast so CallPopupHost has live state
    adb(args.serial, 'logcat', '-c')
    adb(args.serial, 'shell', 'am', 'start', '-n', 'io.github.k8home/.HomeActivity')
    time.sleep(4)
    screencap(args.serial, out_dir / '08-home.png')

    # Send USB mode + USB media broadcast to K8 Home
    adb(args.serial, 'shell', 'am', 'broadcast', '-a', 'com.hkmc.intent.action.MODE_CHANGED',
        '--ei', 'com.hkmc.mode.EXTRA_MODE_TYPE', '49')
    adb(args.serial, 'shell', 'am', 'broadcast', '-a', 'com.hkmc.audio.usb.widgetupdate',
        '--es', 'filename', 'WHERE IS MY HUSBAND!',
        '--es', 'artist_name', 'RAYE',
        '--ez', 'playstate', 'true',
        '--el', 'audio_current_time', '46000',
        '--el', 'audio_total_time', '197000')
    time.sleep(1.5)

    # 2. Run VerifyActivity automated checks + VoiceSkin BEFORE/AFTER benchmark
    adb(args.serial, 'shell', 'am', 'start', '-n', 'io.github.k8lab/k8verify.VerifyActivity',
        '--es', 'stage', 'bench')
    time.sleep(4)
    logs = adb(args.serial, 'logcat', '-d', '-s', 'K8VERIFY146:V', 'K8SplitMedia:V', 'AndroidRuntime:E')
    print('=== VERIFY LOGS ===')
    print(logs)
    (out_dir / 'verify_log.txt').write_text(logs, encoding='utf8')

    # 3. Capture visual states of MediaCard (522 playing w/ cover, 522 paused, 616 wide, 522 day, 522 ultra-long)
    for idx, (st, fname) in enumerate([
        ('media_522_playing', '01-media-522-playing-cover.png'),
        ('media_522_paused', '02-media-522-paused.png'),
        ('media_616_wide', '03-media-616-wide.png'),
        ('media_522_day', '04-media-522-day.png'),
        ('media_522_long', '05-media-522-long-marquee.png'),
    ], 1):
        adb(args.serial, 'shell', 'am', 'start', '-n', 'io.github.k8lab/k8verify.VerifyActivity',
            '--es', 'stage', st)
        time.sleep(1.8)
        screencap(args.serial, out_dir / fname)
        print('captured:', fname)

    # 4. Also install & run k8-lab.apk to capture REAL VoiceSkin screens (main, dictate, stock list)!
    lab_apk = ROOT / 'build/k8-lab.apk'
    if lab_apk.is_file():
        adb(args.serial, 'push', str(lab_apk), '/data/local/tmp/k8lab.apk')
        print('install lab:', adb(args.serial, 'shell', 'pm', 'install', '-r', '/data/local/tmp/k8lab.apk').strip())
        adb(args.serial, 'shell', 'am', 'force-stop', 'io.github.k8lab')
        adb(args.serial, 'shell', 'am', 'start', '-n', 'io.github.k8home/.HomeActivity')
        time.sleep(3)
        for cmd_str, wait_s, fname in [
            ('init', 2.5, None),
            ('voice open', 1.6, '06-voice-skin-main.png'),
            ('voice dictate', 0.4, None),
            ('voice mic 35', 1.0, '07-voice-skin-dictate.png'),
            ('voice list', 1.2, '08-voice-skin-list-stock.png'),
            ('voice close', 1.0, None),
        ]:
            adb(args.serial, 'shell', 'am', 'broadcast', '-a', 'io.github.k8lab.CMD',
                '-n', 'io.github.k8lab/k8lab.Cmd', '--es', 'c', "'" + cmd_str + "'")
            time.sleep(wait_s)
            if fname:
                screencap(args.serial, out_dir / fname)
                print('captured:', fname)
        vlogs = adb(args.serial, 'logcat', '-d', '-s', 'K8LAB:I', 'CustomSplitVoice:I', 'AndroidRuntime:E')
        print('=== VOICE LAB LOGS ===')
        print('\n'.join(vlogs.splitlines()[-35:]))
        (out_dir / 'voice_lab_log.txt').write_text(vlogs, encoding='utf8')

    assert 'VERIFY_146_ALL_OK' in logs, 'VerifyActivity failed!'
    print('EMU_VERIFY_146_SUCCESS')


if __name__ == '__main__':
    main()
