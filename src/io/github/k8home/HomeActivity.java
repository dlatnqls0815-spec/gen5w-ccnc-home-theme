package io.github.k8home;

import android.animation.ObjectAnimator;
import android.animation.TimeInterpolator;
import android.app.Activity;
import io.github.k8home.bridge.net.CarBridgeService;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Base64;
import android.util.Log;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class HomeActivity extends Activity {
    private static final String PAGE = "file:///android_asset/index.html";
    static final String EXTRA_OPEN_APPS = "io.github.k8home.extra.OPEN_APPS";
    static final String EXTRA_OPEN_MEDIA = "io.github.k8home.extra.OPEN_MEDIA";
    static final String EXTRA_OPEN_MEDIA_HUB = "io.github.k8home.extra.OPEN_MEDIA_HUB";
    static final String EXTRA_OPEN_MEDIA_BRIDGE = "io.github.k8home.extra.OPEN_MEDIA_BRIDGE";
    static final String EXTRA_OPEN_SETTINGS = "io.github.k8home.extra.OPEN_SETTINGS";
    /** 1.0.15: 순정 지도 위 퀵 컨트롤 손잡이(NavBarService). 홈을 퀵 컨트롤이 열린 채 띄우고, 닫으면 지도로 돌아간다. */
    static final String EXTRA_OPEN_QUICK = "io.github.k8home.extra.OPEN_QUICK";
    static final String EXTRA_OPEN_USB_ALBUM_KEY = "io.github.k8home.extra.OPEN_USB_ALBUM_KEY";
    static final String EXTRA_OPEN_USB_ALBUM_NAME = "io.github.k8home.extra.OPEN_USB_ALBUM_NAME";
    /** Saved photos are loaded from this asset-looking address, answered by shouldInterceptRequest. */
    static final String PHOTO_URL = "file:///android_asset/k8photo/";
    /** Which source the media screen should open on ("bt", "usb", "fm", ...). */
    static final String EXTRA_OPEN_MEDIA_SOURCE = "io.github.k8home.extra.OPEN_MEDIA_SOURCE";
    private static final String STOCK_PHONE = "com.hkmc.bluetooth";
    private static final String TAG_SETTINGS = "K8Settings";
    private static final int STANDBY_PHOTO = 21;
    private static final int SPLIT_PHOTO = 22;
    private static final int DRIVER_ONE_PHOTO = 23;
    private static final int DRIVER_TWO_PHOTO = 24;
    private static final String[] SHORTCUTS = {"media", "phone", "radio", "projection", "settings",
        "settings-car", "settings-general", "settings-nav", "settings-sound",
        "settings-devices", "settings-profile", "settings-voice", "settings-display",
        "settings-buttons", "settings-cluster",
        "voicememo", "connect", "alerts", "source-bt", "source-usb", "source-fm", "source-am", "source-nature",
        "source-melon", "source-genie", "nemesis", "nemesis-mydrive", "nemesis-youtube"};
    private static final String[] LABELS = {"미디어", "전화", "라디오", "폰 프로젝션", "순정 설정",
        "차량", "일반", "내비게이션", "사운드", "기기 연결", "사용자 프로필", "음성인식", "디스플레이",
        "버튼", "클러스터",
        "음성 메모", "Kia Connect", "알림", "블루투스 오디오", "USB 오디오", "FM 라디오", "AM 라디오", "자연의 소리",
        "멜론", "지니 뮤직", "네메시스", "K8 마이드라이브", "유튜브"};
    private FrameLayout root;
    private FrameLayout mapClip;
    // 웹 알림 위로 네이티브 지도가 그려지거나 터치를 받지 않도록 한다.
    private final android.graphics.Rect fuelNotice = new android.graphics.Rect();
    private final class MapLayer extends FrameLayout {
        private final android.graphics.Rect cutout = new android.graphics.Rect();
        MapLayer() { super(HomeActivity.this); }

        @Override protected void dispatchDraw(android.graphics.Canvas canvas) {
            if (fuelNotice.isEmpty()) { super.dispatchDraw(canvas); return; }
            cutout.set(fuelNotice);
            cutout.offset(-getLeft(), -getTop());
            int save = canvas.save();
            canvas.clipRect(cutout, android.graphics.Region.Op.DIFFERENCE);
            super.dispatchDraw(canvas);
            canvas.restoreToCount(save);
        }

        @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN
                    && fuelNotice.contains(getLeft() + (int) event.getX(), getTop() + (int) event.getY())) return false;
            return super.dispatchTouchEvent(event);
        }
    }
    private FrameLayout mapSlot;
    /** 1.0.67: 현대 카드 모양일 때 홈 지도 칸 위 두 모서리 반지름(화면 화소). 0 이면 직각. */
    private float mapCornerPx;
    private CallBannerView homeCallBanner;
    private int dismissedHomeCallSeq = -1;
    private boolean homeThemeDay;
    private final Runnable homeCallBannerTick = new Runnable() {
        @Override public void run() {
            if (homeCallBanner == null || homeCallBanner.getVisibility() != View.VISIBLE) return;
            homeCallBanner.updateText();
            if (homeSwipe != null) homeSwipe.onCallBannerChanged();
            if (PopupGuardService.callStartedAt > 0L) {
                uiHandler.postDelayed(this, 1000L);
            }
        }
    };
    private StockMapPreview stockMapPreview;
    /** 1.0.56(시험): 직접 그린 2D 홈 지도. 설정 › 홈 카드에서 켜고 지도 자료(k8map2d.pack)가 있을 때만 mapSlot 에 붙는다. */
    private Map2dView map2dView;
    /** 1.0.57: 마지막 차속(km/h, 2D 지도 경로선의 회전 거리 지연 보정). */
    private int lastKmh;
    /** 1.0.57: 도우미가 준 남은 회전 목록 개수(0 = 목록 없음, 예전 도우미). 로그용. */
    private int listCount;
    private String map2dStatus = "";
    private boolean map2dLoading;
    /** 홈 지도 카드 위 현재 속도(순정 지도 위에 얹는 그림, 터치 안 받음). 값은 차량 차속(VehicleSpeed). */
    private MapMotionView mapMotion;
    /** 1.0.142: 홈 지도 카드 내부 전용 과속 빨간색 깜빡임 오버레이(지도 위·MapMotionView 아래). */
    private MapOverspeedView mapOverspeed;
    private EmuSimOverlay emuSimOverlay;
    private VehicleSpeed vehicleSpeed;
    private boolean speedPending;
    private long lastNonZeroSpeedAt;
    /** 홈이 앞에 있고 지도 카드가 보일 때만 차속을 읽는다. 주행 중엔 0.25초(즉시 반응), 3초 이상 정차(0 km/h) 시 0.75초로 완화. */
    private final Runnable speedTick = new Runnable() {
        @Override public void run() {
            if (!activityResumed || isDestroyed()) return;
            long now = SystemClock.elapsedRealtime();
            boolean stationary = lastKmh == 0 && lastNonZeroSpeedAt != 0 && now - lastNonZeroSpeedAt > 3000L;
            uiHandler.postDelayed(this, stationary ? 750 : 250);
            if (speedPending || mapMotion == null || mapSlot.getVisibility() != View.VISIBLE || mapSlot.getAlpha() <= 0f) return;
            speedPending = true;
            VehicleSpeed.worker().post(new Runnable() {
                @Override public void run() {
                    final int kmh = emuFakeSpeed >= 0 ? emuFakeSpeed : vehicleSpeed.read();
                    uiHandler.post(new Runnable() {
                        @Override public void run() {
                            speedPending = false;
                            if (mapMotion != null && !isDestroyed()) mapMotion.setSpeed(kmh);
                            if (map2dView != null && !isDestroyed()) map2dView.setSpeed(kmh);
                            if (kmh > 0) {
                                lastNonZeroSpeedAt = SystemClock.elapsedRealtime();
                            } else if (kmh == 0 && lastNonZeroSpeedAt == 0) {
                                lastNonZeroSpeedAt = SystemClock.elapsedRealtime();
                            }
                            if (kmh >= 0) lastKmh = kmh;
                        }
                    });
                }
            });
        }
    };
    /*
     * 1.0.43: 홈 지도 카드 오른쪽 위 회전 안내. NEMESIS 도우미 "navtbt"(순정 내비 로그의 다음 회전, 읽기만)를
     * 홈이 앞이고 지도 카드가 보일 때만 1초마다(안내가 없으면 3초). 도우미가 없거나 예전 판이면 30·60초 쉰다.
     */
    private android.os.HandlerThread tbtThread;
    private Handler tbtWorker;
    private boolean tbtPending;
    private long tbtRestUntil;
    private String tbtLogged = "";
    /** 1.0.249/1.0.250: Wi-Fi 오디오 재생 중 홈·하단바 미디어 칸에 현재 곡 정보를 표시하기 위한 읽기 전용 리스너. */
    private boolean showingWifiAudio;
    private final io.github.k8home.bridge.net.CarBridgeService.WifiAudioListener wifiAudioListener =
        new io.github.k8home.bridge.net.CarBridgeService.WifiAudioListener() {
            @Override public void onWifiAudioChanged(io.github.k8home.bridge.net.CarBridgeService.WifiAudioMedia wa) {
                if (isFinishing() || isDestroyed() || !pageReady) return;
                syncMedia();
                syncCover();
            }
        };

    /** 1.0.66: 지금 시즌 테마(홈 2D 지도 색·차 표시). */
    private String homeSeason = "none";
    private String homeBgMode = "dark";
    /** 1.0.220: 내장 미디어 브리지 스테이지 뷰 (top-bar 와 detail-bottom-bar 사이). */
    private io.github.k8home.bridge.ui.BridgeStageView bridgeStage;
    private boolean bridgeStageInPage;
    private boolean bridgeStageVisible;
    private String pendingNotifInboxPkg;
    /** 1.0.223: 스테이지에 마지막으로 전한 표시 상태(-1 = 아직 없음). 같은 값은 다시 보내지 않는다. */
    private int bridgeStageApplied = -1;
    private float bridgeTopFrac = 62f / 720f;
    private float bridgeBottomFrac = 626f / 720f;
    private String alertLogged = "";
    private boolean emuFakeMap;
    private int[] emuTurns;
    /** 1.0.75 에뮬레이터 시험: 순정 길안내 중인 것처럼(emu_guiding). */
    private boolean emuGuiding;
    private int emuFakeSpeed = -1;
    private String emuTheme = "";
    private boolean emuDay;
    private boolean emuThemeSet;
    private final Runnable tbtTick = new Runnable() {
        @Override public void run() {
            if (!activityResumed || isDestroyed()) return;
            boolean showing = mapMotion != null && (mapMotion.hasTurn() || mapMotion.hasAlert());
            uiHandler.postDelayed(this, showing ? 1000 : (lastKmh <= 1 ? 2630 : 1570));
            if (tbtPending || mapMotion == null || SystemClock.elapsedRealtime() < tbtRestUntil) return;
            if (mapSlot.getVisibility() != View.VISIBLE || mapSlot.getAlpha() <= 0f) return;
            if (tbtThread == null) {
                tbtThread = new android.os.HandlerThread("k8-navtbt");
                tbtThread.start();
                tbtWorker = new Handler(tbtThread.getLooper());
            }
            tbtPending = true;
            tbtWorker.post(new Runnable() {
                @Override public void run() {
                    final String reply = MediaKeys.queryNaviTbt();
                    uiHandler.post(new Runnable() {
                        @Override public void run() {
                            tbtPending = false;
                            if (!isDestroyed()) applyNaviTbt(reply);
                        }
                    });
                }
            });
        }
    };

    /**
     * 1.0.57: 도우미 회전 목록 "L <개수>;<ico>,<sd>,<angle>,<dn>;…"(첫 항목 = 지금 회전) → 2D 지도 경로선용.
     * 첫 항목 m 는 지금 남은 m(firstMeters), 나머지는 앞 회전에서의 m(sd). 모양이 다르거나 비었으면 null.
     * 순정 angle(0..359)은 실차 로그 대조 결과 회전 지점 진입 방위의 정반대(+180도)이므로 진입 방위로 돌려 담는다.
     */
    static Map2dRoute.Turn[] parseTurnList(String field, String pn, String dn, int firstMeters) {
        if (field == null || !field.startsWith("L ")) return null;
        String[] items = field.split(";", -1);
        int n = items.length - 1;
        if (n <= 0) return null;
        Map2dRoute.Turn[] out = new Map2dRoute.Turn[n];
        try {
            for (int k = 0; k < n; k++) {
                String[] f = items[k + 1].split(",", 5);
                if (f.length < 4) return null;
                int ic = Integer.parseInt(f[0].trim()), sd = Integer.parseInt(f[1].trim()), rawAn = Integer.parseInt(f[2].trim());
                int inAngle = rawAn >= 0 && rawAn < 360 ? (rawAn + 180) % 360 : -1;
                int outAngle = -1;
                if (f.length >= 5) {
                    int rawOut = Integer.parseInt(f[4].trim());
                    if (rawOut >= 0 && rawOut < 360) outAngle = rawOut;
                }
                int layer = layerHintFor(ic);
                String name = f[3].trim();
                if (k == 0) out[0] = new Map2dRoute.Turn(MapMotionView.turnKindFor(ic, pn), firstMeters, name.isEmpty() ? dn : name, inAngle, layer, outAngle);
                else if (sd < 0) return null;
                else out[k] = new Map2dRoute.Turn(MapMotionView.turnKindFor(ic, ""), sd, name, inAngle, layer, outAngle);
            }
        } catch (NumberFormatException bad) {
            return null;
        }
        return out;
    }

    /** 1.0.57: 순정 아이콘이 고가(35)·지하차도(40) 진입이면 층 힌트를 돌려준다. */
    private static int layerHintFor(int ico) {
        if (ico == 35) return Map2dRoute.LAYER_BRIDGE;
        if (ico == 40) return Map2dRoute.LAYER_TUNNEL;
        return Map2dRoute.LAYER_NONE;
    }

    /**
     * "ok <ico> <m> <지난 ms>\t<pn>\t<dn>\t<tn>[\t<그다음 ico> <그다음 m>][\t<단속종류> <제한속도> <단속거리> <과속>][\t<회전 목록>]"
     * → 지도 위 회전 안내 + 과속단속·안전운행 카드. "none" 숨김, "bad"(예전 도우미)·""(도우미 없음) 쉬기.
     */
    private void applyNaviTbt(String reply) {
        if (reply == null || "timeout".equals(reply)) return;
        StockRoute.Snapshot rs = route == null ? null : route.snapshot();
        boolean routeEnded = rs != null && rs.known && !rs.active;
        // 1.0.75: 길안내 중이면 회전 안내가 아직 없어도(경로 설정 직후·정차) 2D 지도가 지금 길을 따라 경로선을 그린다
        if (map2dView != null) map2dView.setGuiding(emuGuiding || rs != null && rs.active);
        if (reply.startsWith("ok ")) {
            String[] parts = reply.split("\t", -1);
            String[] head = parts[0].trim().split("\\s+");
            try {
                int ico = Integer.parseInt(head[1]), meters = Integer.parseInt(head[2]);
                String pn = parts.length > 1 ? parts[1] : "", dn = parts.length > 2 ? parts[2] : "", tn = parts.length > 3 ? parts[3] : "";
                int ico2 = -1, meters2 = -1;
                if (parts.length > 4) {   // 그다음 회전(순정 ccNC 안내판 위 작은 줄)
                    String[] next = parts[4].trim().split("\\s+");
                    if (next.length >= 2) { ico2 = Integer.parseInt(next[0]); meters2 = Integer.parseInt(next[1]); }
                }
                int alertKind = 0, alertLimit = 0, alertDist = -1, alertOver = 0;
                if (parts.length > 5) {   // 1.0.45: 과속단속·안전운행 경고(자유 주행에서도 유지)
                    String[] al = parts[5].trim().split("\\s+");
                    if (al.length >= 4) {
                        alertKind = Integer.parseInt(al[0]);
                        alertLimit = Integer.parseInt(al[1]);
                        alertDist = Integer.parseInt(al[2]);
                        alertOver = Integer.parseInt(al[3]);
                    }
                }
                if (routeEnded) {   // 순정 길안내 끝: 회전 안내만 바로 숨기고 단속 경고는 유지
                    ico = meters = ico2 = meters2 = -1;
                    pn = dn = tn = "";
                }
                // 1.0.174(#28): 회전 거리 지연(도우미 로그 경과 ms × 현재 차속)을 2D 경로선뿐 아니라 회전 안내 카드(mapMotion.setTurn)에도
                // 동일하게 보정한다. 이전에는 원본 meters 를 그대로 띄워 주행 중 순정 내비·계기판보다 10~20m 더 남아 보였다.
                int adj = meters;
                if (meters >= 0 && head.length > 3 && lastKmh > 0) {
                    long age = 0;
                    try { age = Math.min(3000L, Math.max(0L, Long.parseLong(head[3]))); } catch (NumberFormatException ignored) { }
                    adj = Math.max(0, (int) Math.round(meters - lastKmh / 3.6 * age / 1000.0));
                }
                boolean hadTurn = mapMotion.hasTurn(), hadAlert = mapMotion.hasAlert();
                mapMotion.setTurn(ico, adj, pn, dn, tn);
                mapMotion.setNextTurn(ico2, meters2);
                String lanes = "";
                String destField = "";
                String linkField = "";
                for (int pi = 7; pi < parts.length; pi++) {
                    String pf = parts[pi];
                    if (pf.startsWith("C ")) lanes = routeEnded ? "" : pf.substring(2);
                    else if (pf.startsWith("D ")) destField = routeEnded ? "" : pf.substring(2);
                    else if (pf.startsWith("P ")) linkField = pf.substring(2);
                }
                mapMotion.setLanes(lanes);
                if (map2dView != null) {
                    int lsp0 = lanes.lastIndexOf(' ');
                    int count = 0;
                    if (lsp0 > 0) { count = 1; for (int ci = 0; ci < lsp0; ci++) if (lanes.charAt(ci) == ',') count++; }
                    map2dView.setLaneCount(count);
                }
                mapMotion.setAlert(alertKind, alertLimit, alertDist, alertOver);
                syncMapOverspeed();
                // 1.0.57: 도우미가 남은 회전 목록(최대 5개)을 주면 그것으로, 아니면 첫 회전·그다음 회전만(2D 지도 경로선).
                Map2dRoute.Turn[] list = null;
                {
                    list = routeEnded || ico < 0 || meters < 0 ? null
                        : parseTurnList(parts.length > 6 ? parts[6] : "", pn, dn, adj);
                    listCount = list == null ? 0 : list.length;
                    if (list == null && !routeEnded && ico >= 0 && meters >= 0) {
                        int k1 = MapMotionView.turnKindFor(ico, pn);
                        list = ico2 < 0 || meters2 < 0
                            ? new Map2dRoute.Turn[] {new Map2dRoute.Turn(k1, adj, dn, -1, layerHintFor(ico))}
                            : new Map2dRoute.Turn[] {
                                new Map2dRoute.Turn(k1, adj, dn, -1, layerHintFor(ico)),
                                new Map2dRoute.Turn(MapMotionView.turnKindFor(ico2, ""), meters2, "", -1, layerHintFor(ico2))};
                    }
                }
                // 1.0.139: 회전 목록을 먼저 반영한 뒤 목적지 경로를 설정해 첫 TBT-유도 탐색부터 5개 회전을 모두 사용한다.
                if (map2dView != null) {
                    if (!linkField.isEmpty()) {
                        String[] lp = linkField.trim().split("\\s+");
                        if (lp.length >= 1) {
                            try {
                                int lid = Integer.parseInt(lp[0]);
                                int ldir = lp.length >= 2 ? Integer.parseInt(lp[1]) : -1;
                                if (lid > 0) map2dView.setCurrentStockLink(lid, ldir);
                            } catch (NumberFormatException ignored) {}
                        }
                    }
                    map2dView.setTurnList(list);
                    applyHelperDestRoute(destField, rs, routeEnded, list);
                }
                if (ico >= 0 && meters >= 0) {
                    int lsp = lanes.lastIndexOf(' ');   // 1.0.65: 차선 끝의 남은 m 는 매초 바뀌니 기록 기준에서 뺀다
                    String key = ico + "|" + dn + "|" + pn + "|" + ico2 + "|" + meters2 + "|" + listCount + "|" + (lsp > 0 ? lanes.substring(0, lsp) : lanes);
                    if (!key.equals(tbtLogged)) {
                        tbtLogged = key;
                        Log.i("K8Home", "home map tbt ico=" + ico + " m=" + meters + " pn=" + pn + " dn=" + dn + " tn=" + tn
                            + " next=" + ico2 + "/" + meters2 + " list=" + listCount + " lanes=" + lanes);
                    }
                } else {
                    if (hadTurn) Log.i("K8Home", "home map tbt hidden (" + (routeEnded ? "route ended" : "no turn") + ")");
                    tbtLogged = "";
                }
                if (alertKind > 0) {
                    String aKey = alertKind + "|" + alertLimit + "|" + alertOver;
                    if (!aKey.equals(alertLogged)) {
                        alertLogged = aKey;
                        Log.i("K8Home", "home map alert kind=" + alertKind + " lim=" + alertLimit + " m=" + alertDist + " over=" + alertOver);
                    }
                } else {
                    if (hadAlert) Log.i("K8Home", "home map alert hidden");
                    alertLogged = "";
                }
                return;
            } catch (RuntimeException bad) {
                // 모양이 다르면 숨김
            }
        } else if ("bad".equals(reply)) {
            tbtRestUntil = SystemClock.elapsedRealtime() + 60000;   // 1.0.43 전 도우미: navtbt 를 모름
        } else if (reply.isEmpty()) {
            tbtRestUntil = SystemClock.elapsedRealtime() + 30000;   // 도우미 없음
        }
        if (emuTurns != null || emuDestSet || emuAlertSet) return;   // 에뮬레이터 시험 값 유지(도우미 없음)
        if (mapMotion.hasTurn()) Log.i("K8Home", "home map tbt hidden (" + (reply.isEmpty() ? "no helper" : reply) + ")");
        if (mapMotion.hasAlert()) Log.i("K8Home", "home map alert hidden (" + (reply.isEmpty() ? "no helper" : reply) + ")");
        tbtLogged = "";
        alertLogged = "";
        listCount = 0;
        mapMotion.setTurn(-1, -1, "", "", "");
        mapMotion.setNextTurn(-1, -1);
        mapMotion.setAlert(0, 0, -1, 0);
        syncMapOverspeed();
        if (map2dView != null) {
            map2dView.setTurns(MapMotionView.TURN_NONE, -1, MapMotionView.TURN_NONE, -1);
            map2dView.clearDestRoute();
        }
    }

    private boolean emuDestSet;
    private boolean emuAlertSet;

    private void syncMapOverspeed() {
        if (mapOverspeed != null) {
            mapOverspeed.setOverspeed(mapMotion != null && mapMotion.isOverspeed());
        }
    }

    private static double extraDouble(Intent intent, String key) {
        if (intent == null || intent.getExtras() == null) return Double.NaN;
        Object v = intent.getExtras().get(key);
        if (v instanceof Number) return ((Number) v).doubleValue();
        if (v instanceof String) {
            try { return Double.parseDouble(((String) v).trim()); } catch (NumberFormatException ignored) { }
        }
        return Double.NaN;
    }

    /** 1.0.111/1.0.139: 도우미 "D <lon360k> <lat360k> <waypoints> <totalMeters> <epoch>" → Map2dView 목적지 직접 길찾기. */
    private void applyHelperDestRoute(String destField, StockRoute.Snapshot rs, boolean routeEnded, Map2dRoute.Turn[] list) {
        if (map2dView == null || emuDestSet) return;
        if (routeEnded || destField == null || destField.isEmpty()) {
            map2dView.clearDestRoute();
            return;
        }
        String[] df = destField.trim().split("\\s+");
        if (df.length < 5) return;
        try {
            int lon360k = Integer.parseInt(df[0]);
            int lat360k = Integer.parseInt(df[1]);
            int wp = Integer.parseInt(df[2]);
            int totM = Integer.parseInt(df[3]);
            int ep = Integer.parseInt(df[4]);
            if (lon360k <= 0 || lat360k <= 0) {
                map2dView.clearDestRoute();
                return;
            }
            int turnSum = 0;
            if (list != null) {
                for (int i = 0; i < list.length; i++) if (list[i].meters > 0) turnSum += list[i].meters;
            }
            int stockRem = (rs != null && rs.remainMeters > 0) ? rs.remainMeters : -1;
            // 도우미 캐시 totM 이 낡아 현재 TBT 합계보다 작으면 순정 남은 거리(remainMeters)로 보정한다.
            if (totM <= 0 || (turnSum > 0 && totM < turnSum * 0.85 && stockRem > totM)) {
                if (stockRem > 0) totM = stockRem;
            }
            map2dView.setDestRoute(lat360k / 360000.0, lon360k / 360000.0, wp, totM, ep);
        } catch (NumberFormatException ignored) { }
    }

    /**
     * 1.0.43/1.0.46 에뮬레이터 시험 전용(차에서는 무시): am start … --ez emu_fake_map true 면 순정 지도가 없어도 홈 지도 칸을
     * 보이게 해서 그 위 속도·단속·회전 안내(MapMotionView)와 테마별 색상을 확인한다. tools/emu_tbt.py.
     */
    private void applyEmuFakeMap(Intent intent) {
        if (!EmuStock.on() || intent == null) return;
        // 1.0.56: 2D 지도 경로선 시험(tools/emu_map2d.cjs). 순정 회전 안내(ico·m, 그다음 ico·m)를 흉내. ico -1 이면 끔.
        if (intent.hasExtra("emu_turn_ico")) {
            int ico = intent.getIntExtra("emu_turn_ico", -1), m = intent.getIntExtra("emu_turn_m", -1);
            int ico2 = intent.getIntExtra("emu_turn2_ico", -1), m2 = intent.getIntExtra("emu_turn2_m", -1);
            emuTurns = ico < 0 ? null : new int[] {ico, m, ico2, m2};
            if (mapMotion != null) {
                String emuName = intent.getStringExtra("emu_turn_name");   // 1.0.196: 긴 이름 흐름 시험
                mapMotion.setTurn(ico, m, emuName != null ? emuName : ico == 1 ? "좌회전" : ico == 2 ? "우회전" : "", "", "");
                mapMotion.setNextTurn(ico2, m2);
            }
            if (map2dView != null) {
                // 1.0.57: emu_turn_list "L n;ico,sd,angle,dn;…"(도우미 답과 같은 꼴)이 있으면 회전 목록으로 시험
                Map2dRoute.Turn[] emuList = ico < 0 ? null : parseTurnList(intent.getStringExtra("emu_turn_list"), "", "", m);
                if (emuList != null) map2dView.setTurnList(emuList);
                else map2dView.setTurns(ico < 0 ? MapMotionView.TURN_NONE : MapMotionView.turnKindFor(ico, ""), m,
                    ico2 < 0 ? MapMotionView.TURN_NONE : MapMotionView.turnKindFor(ico2, ""), m2);
            }
        }
        if (intent.hasExtra("emu_fake_speed")) {
            emuFakeSpeed = intent.getIntExtra("emu_fake_speed", -1);
            if (emuFakeSpeed >= 0) {
                lastKmh = emuFakeSpeed;
                if (mapMotion != null) mapMotion.setSpeed(emuFakeSpeed);
                if (map2dView != null) map2dView.setSpeed(emuFakeSpeed);
            }
        }
        // 1.0.75: 길안내 중 흉내(회전 안내 없이 경로선이 나오는지, tools/emu_map2d.cjs --noturn)
        if (intent.hasExtra("emu_guiding")) {
            emuGuiding = intent.getBooleanExtra("emu_guiding", false);
            if (map2dView != null) map2dView.setGuiding(emuGuiding);
        }
        // 1.0.162: 에뮬레이터 전용 기아 커넥트 _res 주입 시험(차에서는 EmuStock.on()==false 로 무시)
        if (intent.hasExtra("emu_center_res_path")) {
            String resPath = intent.getStringExtra("emu_center_res_path");
            if (resPath != null && !resPath.isEmpty()) {
                java.io.File rf = new java.io.File(resPath);
                if (rf.isFile() && rf.canRead() && rf.length() >= 64 && rf.length() <= 1024 * 1024) {
                    java.io.FileInputStream fis = null;
                    try {
                        byte[] raw = new byte[(int) rf.length()];
                        fis = new java.io.FileInputStream(rf);
                        int off = 0;
                        while (off < raw.length) {
                            int r = fis.read(raw, off, raw.length - off);
                            if (r < 0) break;
                            off += r;
                        }
                        StockCenterRoute.ParseResult pr = StockCenterRoute.injectBytesForTest("/firstroute", raw);
                        Log.i("K8CenterProbe", "emu inject " + pr.summary);
                    } catch (Throwable ignored) {
                    } finally {
                        if (fis != null) { try { fis.close(); } catch (java.io.IOException ignored) {} }
                    }
                }
            }
        }
        // 1.0.111: 에뮬레이터 목적지 직접 길찾기 시험(emu_dest_lat/lon — Android 4.4 am 은 --es/--ef 지원)
        if (intent.hasExtra("emu_dest_lat") && intent.hasExtra("emu_dest_lon")) {
            double dlat = extraDouble(intent, "emu_dest_lat");
            double dlon = extraDouble(intent, "emu_dest_lon");
            int dwp = intent.getIntExtra("emu_dest_wp", 0);
            int dtot = intent.getIntExtra("emu_dest_total_m", -1);
            int dep = intent.getIntExtra("emu_dest_epoch", 1);
            emuDestSet = !Double.isNaN(dlat) && !Double.isNaN(dlon) && dlat > 0 && dlon > 0;
            if (map2dView != null) {
                if (emuDestSet) map2dView.setDestRoute(dlat, dlon, dwp, dtot, dep);
                else map2dView.clearDestRoute();
            }
        }
        // 1.0.58: 홈 2D 지도 성능 기록(tools/emu_map2d.cjs --stats). 그리기 시간·UI 스레드 객체 생성 수를 K8Map2d 로그로.
        if (intent.hasExtra("emu_map2d_stats")) Map2dView.setStats(intent.getBooleanExtra("emu_map2d_stats", false));
        // 1.0.197: 이름표가 화면에 남아 있는데 사라지는지 세기(tools/emu_map2d_labels.cjs)
        if (intent.hasExtra("emu_map2d_labels") && EmuStock.on()) Map2dView.setLabelTrace(intent.getBooleanExtra("emu_map2d_labels", false));
        // 1.0.60: 도로 자석 켜고 끄기 비교(tools/emu_map2d.cjs --nosnap). 차에서는 늘 켜짐.
        if (intent.hasExtra("emu_map2d_snap")) Map2dView.setSnap(intent.getBooleanExtra("emu_map2d_snap", true));
        // 1.0.68: 홈 2D 지도 축척 모드 시험(auto / 50 / 100)
        if (intent.hasExtra("emu_map2d_scale")) {
            String sc = intent.getStringExtra("emu_map2d_scale");
            ThemePrefs.setMap2dScale(this, sc);
            if (map2dView != null) map2dView.setScaleMode(Map2dView.scaleModeOf(sc), false);
        }
        // 1.0.70: 차선 막대 화살표·테마 색상 시험(에뮬레이터 전용)
        if (intent.hasExtra("emu_lanes")) {
            String ls = intent.getStringExtra("emu_lanes");
            if (ls == null) ls = "";
            if (mapMotion != null) mapMotion.setLanes(ls);
            if (map2dView != null) {
                int sp = ls.lastIndexOf(' ');
                int cnt = 0;
                if (sp > 0) {
                    cnt = 1;
                    for (int i = 0; i < sp; i++) if (ls.charAt(i) == ',') cnt++;
                }
                map2dView.setLaneCount(cnt);
            }
        }
        // 1.0.142: 에뮬레이터 과속/단속 경고 시험(차에서는 무시)
        if (intent.hasExtra("emu_alert_kind")) {
            int ak = intent.getIntExtra("emu_alert_kind", 0);
            int al = intent.getIntExtra("emu_alert_limit", 0);
            int am = intent.getIntExtra("emu_alert_m", -1);
            int ao = intent.getIntExtra("emu_alert_over", 0);
            emuAlertSet = ak > 0;
            if (mapMotion != null) mapMotion.setAlert(ak, al, am, ao);
            syncMapOverspeed();
        }
        if (intent.hasExtra("emu_theme")) {
            emuTheme = intent.getStringExtra("emu_theme");
            if (emuTheme == null) emuTheme = "none";
            emuDay = intent.getBooleanExtra("emu_day", false);
            emuThemeSet = true;
            homeSeason = emuTheme;
            if (map2dView != null) map2dView.setTheme(emuTheme);
            if (mapMotion != null) {
                mapMotion.setThemeStyle(emuTheme, emuDay);
                mapMotion.setDarkText(emuDay && !"none".equals(emuTheme));
            }
            if (mapOverspeed != null) mapOverspeed.setDayMode(emuDay);
            if (emuFakeMap) {
                mapSlot.setBackgroundColor(emuDay && !"none".equals(emuTheme) ? 0xFFDDE5EE : 0xFF1A222C);
            }
            if (pageReady && web != null) {
                final String mode = emuDay ? "day" : "night";
                web.loadUrl("javascript:try{if(window.K8Home){window.K8Home.setSeasonTheme('" + emuTheme
                    + "');window.K8Home.setThemeLightMode('" + mode + "');}}catch(e){}");
            }
        }
        if (emuFakeMap || !intent.getBooleanExtra("emu_fake_map", false)) return;
        emuFakeMap = true;
        Log.i("K8Home", "emu fake home map on");
        mapSlot.setBackgroundColor(emuDay && !"none".equals(emuTheme) ? 0xFFDDE5EE : 0xFF1A222C);
        mapFrameReady = true;
        syncMapFrame();
    }

    private int mapAbsX = -1, mapAbsY = -1, mapW = -1, mapH = -1;
    /** 마지막으로 홈에 보였던 지도 칸 자리(숨으면 위 값은 -1 이 된다). */
    private int idleMapX = -1, idleMapY = -1;
    private int clipX = 0, clipY = 0, clipW = -1, clipH = -1;
    private int appliedRelX = Integer.MIN_VALUE, appliedRelY = Integer.MIN_VALUE, appliedW = -1, appliedH = -1;
    private float mapTranslationX = 0f;
    private boolean mapLiveVisible = true;
    private volatile boolean capturingMapSnap;
    private long lastMapSnapAt;
    private static final TimeInterpolator MAP_EASE_OUT = new TimeInterpolator() {
        @Override public float getInterpolation(float t) {
            float u = 1f - t;
            return 1f - u * u * u;
        }
    };
    private static final TimeInterpolator RESUME_EASE_OUT = new TimeInterpolator() {
        @Override public float getInterpolation(float t) {
            float u = 1f - t;
            float u2 = u * u;
            return 1f - u2 * u2;
        }
    };
    // 2026-12-02(test102): 외부 앱 복귀 시 WebView JS 선숨김은 백그라운드 Blink 커밋 정지로
    // "이전 밝은 테마 → 검은 화면 → 다시 테마" 이중 깜빡임이 발생한다. 네이티브 web 뷰 속성(alpha/translationY)으로
    // onStop()에서 시작 자세를 고정해 Frame 0부터 완벽히 가린 뒤, 웹 2프레임 준비 완료 신호(resumeReady)에 맞춰
    // 10px 미세 상승(340ms 긴 감속) + 앞 170ms 페이드인을 실행한다.
    private boolean resumeAnimArmed;
    private android.animation.AnimatorSet resumeAnim;
    private static final float RESUME_SLIDE_PX = 10f;
    private static final long RESUME_REVEAL_FALLBACK_MS = 480L;
    private final Runnable resumeRevealFallback = new Runnable() {
        @Override public void run() { playResumeAnim(); }
    };
    private FrameLayout splitSlot;
    private StockMapPreview splitMapPreview;
    private boolean splitFrameReady;
    private volatile boolean activityResumed;   // projection 스레드도 읽음
    private static volatile boolean sHomeResumed;
    static boolean isHomeResumed() { return sHomeResumed; }
    private StockBody homeBody;
    private boolean homeBodyActive;
    private String lastHomeBodyJson = "";
    private boolean mapFrameReady;
    // 테마가 가려졌다 다시 앞에 오면 웹 화면(카드·지도 스냅샷)보다 라이브 지도(TextureView)가 먼저 비쳐
    // 지도만 따로 켜지는 것처럼 보였다(2026-12-01). 웹이 한 번 그려졌다고 알리면(revealMap) 스냅샷 위로 페이드해 붙인다.
    private boolean mapRevealWait = true;
    private ObjectAnimator mapFade;
    private static final long MAP_REVEAL_FALLBACK_MS = 1500;
    private final Runnable mapRevealFallback = new Runnable() {
        @Override public void run() { revealMap(); }
    };
    private WebView web;
    private SharedPreferences shortcuts;
    private boolean pageReady;
    private boolean pushedEarly;   // 이번에 연 페이지에 첫 값을 이미 넣었는지
    private static java.lang.ref.WeakReference<HomeActivity> widgetSource;
    static StockMedia widgetMedia() {
        HomeActivity home = widgetSource == null ? null : widgetSource.get();
        return home == null || home.isDestroyed() ? StockMedia.EMPTY : home.media;
    }

    private volatile StockMedia media = StockMedia.EMPTY;   // volatile: JS 브리지 스레드(usbThumbUp)도 읽는다
    private MediaCoverController coverArt;
    private String coverImage = "";
    private boolean coverSearching;
    private AudioProbe audioProbe;
    private VoiceMemos memos;
    private int unmutedVolume = -1;
    private boolean pendingHome;
    private boolean pendingApps, pendingMedia, pendingMediaHub, pendingMediaBridge, pendingQuick, pendingSettings;
    private String pendingMediaSource = "";
    private String pendingUsbAlbumKey = "", pendingUsbAlbumName = "";
    private final UsbMusicClient.StateListener usbClientListener = new UsbMusicClient.StateListener() {
        @Override public void onUsbTiming(long positionMs, long durationMs) {
            if (isFinishing() || isDestroyed() || !"usb".equals(media.source)) return;
            StockMedia next = media.withUsbTiming(positionMs, durationMs);
            if (next != media) {
                media = next;
                syncMedia();
            }
        }

        @Override public void onUsbTrackOrder(int indexOneBased, int totalCount, String listType, String listKey, String listName) {
            if (!pageReady || isFinishing() || isDestroyed() || !"usb".equals(media.source)) return;
            web.evaluateJavascript("window.K8Home && window.K8Home.usbStateChanged && window.K8Home.usbStateChanged("
                + javascriptString(media.usbAlbum) + "," + media.usbAlbumId + ","
                + media.sheetShuffle() + "," + media.sheetRepeat() + ","
                + indexOneBased + "," + totalCount + ","
                + javascriptString(listType) + "," + javascriptString(listName) + ")", null);
        }
    };
    private String pendingPlaceKey = "";
    private String pendingPlacePrevCoord = "";
    private int pendingNatureIndex = -1;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private android.os.HandlerThread controlsThread;
    private Handler controlsWorker;
    private String lastControlsScript = "", lastPairedScript = "", lastPhoneScript = "";
    private String lastSavedPlacesScript = "", lastSystemSettingsScript = "";
    private final Runnable syncControlsTask = new Runnable() {
        @Override public void run() { runControlsSyncOffUi(); }
    };
    // 첫 홈 화면이 준비된 뒤에만 다음 내비 진입용 WebView를 만든다.
    // 실제 내비 실행은 이 예약과 무관하게 NavBarService에서 바로 처리한다.
    private long barWarmupAfter;
    private volatile boolean touchingHome;
    private final Runnable warmBarWhenIdle = new Runnable() {
        @Override public void run() {
            if (!activityResumed || !pageReady || isDestroyed() || isFinishing()
                    || !hasWindowFocus() || touchingHome || SplitExtension.hasBar()) return;
            NavBarService.prewarm(getApplicationContext());
            barWarmupAfter = 0;
        }
    };

    private final Runnable resumeMapAfterSwipe = new Runnable() {
        @Override public void run() {
            if (isFinishing() || isDestroyed() || touchingHome) return;
            if (map2dView != null && mapLiveVisible && mapSlot != null && mapSlot.getVisibility() == View.VISIBLE) {
                map2dView.setSwipePaused(false);
            }
        }
    };

    // 1.0.237: 상단바 창도 한가할 때 한 번 만들어 둔다(당기면 바로 내려오게).
    private final Runnable warmQuickWhenIdle = new Runnable() {
        @Override public void run() {
            if (!activityResumed || !pageReady || isDestroyed() || isFinishing()) return;
            if (touchingHome || !hasWindowFocus()) { uiHandler.postDelayed(this, 2000L); return; }
            QuickSheetService.warm(getApplicationContext());
        }
    };
    private final QuickSheetService.Home quickHome = new QuickSheetService.Home() {
        private void js(String call) {
            if (pageReady && web != null && !isDestroyed()) web.evaluateJavascript("window.K8Home && K8Home." + call + " && K8Home." + call + "()", null);
        }
        @Override public void quickSheetClosed() { js("quickSheetClosed"); }
        @Override public void quickSheetSplit() { js("quickSheetSplit"); }
        @Override public void quickSheetEdit() { js("quickSheetEdit"); }
    };

    private void scheduleBarWarmup() {
        uiHandler.removeCallbacks(warmBarWhenIdle);
        if (!activityResumed || !pageReady || !hasWindowFocus() || touchingHome || barWarmupAfter == 0) return;
        uiHandler.postDelayed(warmBarWhenIdle, Math.max(850L, barWarmupAfter - SystemClock.uptimeMillis()));
    }

    private float homeTouchDownX, homeTouchDownY;
    private boolean homeTouchOnMap, homeTouchDragged;
    private boolean replayingDeckTap;
    private final int[] mapLocBuf = new int[2];

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        if (detailCover != null && event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
            detailCover.onUserTouch();
        }
        if (!replayingDeckTap && homeSwipe != null) {
            boolean wasActive = homeSwipe.isActive();
            if (homeSwipe.onTouchEvent(event)) {
                if (!wasActive) {
                    touchingHome = false;
                    homeTouchOnMap = false;
                    homeTouchDragged = false;
                    android.view.MotionEvent cancel = android.view.MotionEvent.obtain(event);
                    cancel.setAction(android.view.MotionEvent.ACTION_CANCEL);
                    try { super.dispatchTouchEvent(cancel); } finally { cancel.recycle(); }
                }
                return true;
            }
        }
        int action = event.getActionMasked();
        if (action == android.view.MotionEvent.ACTION_DOWN) {
            touchingHome = true;
            uiHandler.removeCallbacks(resumeMapAfterSwipe);
            homeTouchDownX = event.getRawX();
            homeTouchDownY = event.getRawY();
            homeTouchDragged = false;
            homeTouchOnMap = false;
            if (mapSlot != null && mapSlot.getVisibility() == View.VISIBLE && mapSlot.getAlpha() > 0.5f
                    && mapSlot.getWidth() > 0 && mapSlot.getHeight() > 0) {
                mapSlot.getLocationOnScreen(mapLocBuf);
                float rx = homeTouchDownX - mapLocBuf[0], ry = homeTouchDownY - mapLocBuf[1];
                if (rx >= 0 && rx <= mapSlot.getWidth() && ry >= 0 && ry <= mapSlot.getHeight()) {
                    homeTouchOnMap = true;
                }
            }
            if (barWarmupAfter != 0) uiHandler.removeCallbacks(warmBarWhenIdle);
        } else if (action == android.view.MotionEvent.ACTION_MOVE) {
            float dx = Math.abs(event.getRawX() - homeTouchDownX);
            float dy = Math.abs(event.getRawY() - homeTouchDownY);
            if (!homeTouchDragged && (dx > 8f || dy > 8f)) {
                homeTouchDragged = true;
                // 1.0.188/1.0.190: 홈 어디서든 가로 스와이프 시작 즉시 2D 지도 30fps invalidate를 멈춰 KitKat 전체 창 재그리기 버벅임 차단.
                if (dx >= dy && map2dView != null) {
                    map2dView.setSwipePaused(true);
                }
            }
        } else if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) {
            boolean wasMapTap = action == android.view.MotionEvent.ACTION_UP && homeTouchOnMap && !homeTouchDragged
                && Math.abs(event.getRawX() - homeTouchDownX) < 16f && Math.abs(event.getRawY() - homeTouchDownY) < 16f;
            boolean wasDragged = homeTouchDragged;
            touchingHome = false;
            homeTouchOnMap = false;
            homeTouchDragged = false;
            if (barWarmupAfter != 0) scheduleBarWarmup();
            if (map2dView != null && mapLiveVisible && mapSlot != null && mapSlot.getVisibility() == View.VISIBLE) {
                if (wasDragged) {
                    // 1.0.190: 넘김(0.4초)이 끝날 때까지 2D 지도 재개를 유예해 스와이프 끝 끊김을 막는다.
                    uiHandler.removeCallbacks(resumeMapAfterSwipe);
                    uiHandler.postDelayed(resumeMapAfterSwipe, 440L);
                } else {
                    map2dView.setSwipePaused(false);
                }
            }
            if (wasMapTap && mapMotion != null && mapSlot != null && mapSlot.getVisibility() == View.VISIBLE) {
                mapSlot.getLocationOnScreen(mapLocBuf);
                float mx = event.getRawX() - mapLocBuf[0], my = event.getRawY() - mapLocBuf[1];
                if (mapMotion.handlePassiveTap(mx, my)) {
                    // Cancel WebView tap so tapping scale/(i) does not also open Navi.
                    android.view.MotionEvent cancel = android.view.MotionEvent.obtain(event);
                    cancel.setAction(android.view.MotionEvent.ACTION_CANCEL);
                    try { super.dispatchTouchEvent(cancel); } finally { cancel.recycle(); }
                    return true;
                }
            }
        }
        return super.dispatchTouchEvent(event);
    }

    private final Runnable deferredStockProfilePhotos = new Runnable() {
        @Override public void run() {
            if (isFinishing() || isDestroyed() || !activityResumed || !pageReady) return;
            refreshStockProfilePhotos();
        }
    };
    private boolean syncOnReturn;
    private final Runnable resumeDeferredSync = new Runnable() {
        @Override public void run() {
            if (isFinishing() || isDestroyed() || !activityResumed) return;
            checkPendingSavedPlace();
            // 첫 로딩에서는 onPageFinished의 pushAllToPage가 이 값을 이미 전달한다.
            if (syncOnReturn) {
                if (coverArt != null && coverImage.isEmpty()) coverArt.update(media, 0L);
                if (!coverImage.isEmpty()) {
                    web.evaluateJavascript("window.K8Home && window.K8Home.hasCover && window.K8Home.hasCover()",
                        new android.webkit.ValueCallback<String>() {
                            @Override public void onReceiveValue(String result) {
                                if ("false".equals(result) && activityResumed && pageReady && !isDestroyed()
                                        && !coverImage.isEmpty()) syncCover();
                            }
                        });
                }
                syncSavedPlaces();
                syncFlags();
                syncSystemSettings();
            }
            refreshVehicleSettings();
        }
    };
    private final Runnable applyPendingNature = new Runnable() {
        @Override public void run() {
            if (isDestroyed() || pendingNatureIndex < 0) return;
            int idx = pendingNatureIndex;
            pendingNatureIndex = -1;
            transport.playNature(idx);
        }
    };
    private StockRoute route;
    private StockPhone phone;
    private StockTransport transport;
    private StockRadio radio;
    private StockPhoneBook phoneBook;
    private StockLyrics lyrics;
    private StockPlaylist playlist;
    private final java.util.concurrent.atomic.AtomicInteger streamJumpSeq =
        new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.concurrent.ExecutorService streamJumpExec =
        java.util.concurrent.Executors.newSingleThreadExecutor();
    private volatile boolean streamJumpActive;
    private LyricsPrefetch.Listener lyricsPrefetchListener;
    private final UsbMusicClient.ThumbReadyListener thumbReadyListener = new UsbMusicClient.ThumbReadyListener() {
        @Override public void onThumbsReady() {
            if (!pageReady || !activityResumed || isFinishing() || isDestroyed()) return;
            web.evaluateJavascript("window.K8Home && window.K8Home.thumbsReady && window.K8Home.thumbsReady()", null);
        }
    };
    private volatile String visibleLyricsKey = "";
    private String lastAlbumLookupKey = "";
    private String lastAlbumResultKey = "";
    private String lastAlbumResultValue = "";
    private final MediaWork mediaWork = new MediaWork();
    private ClimateController climate;
    private final ClimateController.Listener climateListener = new ClimateController.Listener() {
        @Override public void onClimateState(ClimateState state) { syncClimate(); }
    };
    private StockHybrid hybrid;
    private StockWeather weather;
    private StockVehicle vehicle;
    private StockQuickControl quickControl;
    private int lastRouteNight = -1;
    private JSONObject vehicleSettings = new JSONObject();
    private boolean readingVehicleSettings;

    private final StockRoute.Listener routeListener = new StockRoute.Listener() {
        @Override public void routeChanged(boolean guidanceStarted) {
            syncRoute();
        }
    };
    /** 1.0.10: 라디오 지금 프로그램(1.0.149: 순정이 받아 둔 것 먼저, 없으면 공개 편성표 — Wi-Fi·차 데이터). 라디오일 때 방송국이 바뀌면 바로, 그 뒤 30초마다. */
    private static boolean isRadioSource(String source) {
        return "fm".equals(source) || "am".equals(source) || "radio".equals(source);
    }

    /** 지금 화면에 프로그램을 보여도 되는 방송국(UI 스레드). 바뀌면 이전 방송 프로그램·그림을 바로 지운다. */
    private String radioProgStation = "";

    private void requestRadioProgram() {
        uiHandler.removeCallbacks(radioProgramTick);
        if (!isRadioSource(media.source)) return;
        final String station = RadioSchedule.stationNameOf(media);
        RadioSchedule schedule = RadioSchedule.get(this);
        if (!station.equals(radioProgStation)) {
            radioProgStation = station;
            schedule.forgetLast();   // 다시 같은 방송으로 와도 결과를 또 보내게
            pushRadioProgram("{}");
        }
        schedule.request(station, RadioSchedule.fmKHz(media), new RadioSchedule.Listener() {
            @Override public void changed(final String json) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (station.equals(radioProgStation)) pushRadioProgram(json);   // 그사이 방송을 바꿨으면 버림
                    }
                });
            }
        });
        uiHandler.postDelayed(radioProgramTick, 30000);
    }

    private final Runnable radioProgramTick = new Runnable() {
        @Override public void run() { if (activityResumed) requestRadioProgram(); }
    };

    private void pushRadioProgram(String json) {
        if (!pageReady || isDestroyed()) return;
        evalJs("window.K8Home && window.K8Home.radioProgram && window.K8Home.radioProgram(" + json + ")");
    }

    /** 1.0.10: 바인더로 "실제 곡 변경"이라고 확인된 USB 방송(다시 받을 때 후보 검사를 건너뛴다). UI 스레드에서만. */
    private Intent usbTuneConfirmed;
    private long usbTuneSeq;

    /**
     * USB 위젯 방송이 시간 흐림 + 다른 곡 이름이면, 순정에 지금 재생 곡을 물어 다이얼 탐색인지 실제 곡 변경인지 정한다.
     * 탐색이면 재생 목록에 "탐색 중" 표시만 하고(지금 곡·EQ 는 그대로), 실제 곡 변경이거나 물어볼 수 없으면 예전처럼 받는다.
     */
    private void checkUsbTuneBrowse(final Context context, final Intent intent, final String name) {
        queryUsbTune(context, intent, name, ++usbTuneSeq, 0);
    }

    /**
     * attempt 0: 바로 묻는다. 1(1.0.12): 탐색으로 본 뒤 1.2초 후 한 번 더 — 그새 그 곡이 실제로 재생 중이면(실제 곡 변경인데
     * 순정 바인더가 늦게 바뀐 것) 곡 변경으로 받는다. 흐림을 따로 온 방송에서도 기억하게 되면서 후보가 늘어 넣은 안전장치.
     */
    private void queryUsbTune(final Context context, final Intent intent, final String name, final long seq, final int attempt) {
        Handler worker = controlsWorker();
        if (worker == null) {
            if (attempt == 0) { usbTuneConfirmed = intent; mediaReceiver.onReceive(context, intent); }
            return;
        }
        worker.postDelayed(new Runnable() {
            @Override public void run() {
                UsbCoverArt.PlayInfo info = UsbCoverArt.queryCurrentPlayInfo(HomeActivity.this);
                final boolean known = info != null && !info.fullPath.isEmpty();
                final boolean same = known && sameUsbName(info.fullPath, info.title, name);
                final String playingTitle = known ? info.title : "";
                if (attempt == 0) StockMedia.noteUsbEvent("home ask: " + (known ? (same ? "same" : "differs") : "no answer"));
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (seq != usbTuneSeq) return;   // 더 새 USB 방송이 이미 들어옴 → 이 결과는 낡음
                        if (!"usb".equals(media.source)) return;   // 확인하는 사이 다른 음원으로 바뀜: 낡은 USB 방송을 다시 넣지 않는다
                        if (attempt > 0) {
                            if (!same) return;   // 아직 탐색 중(또는 못 물음): 그대로
                            Log.i("K8Media", "usb tune was a track change: " + name);
                            StockMedia.noteUsbEvent("home recheck: track change");
                        } else if (known && !same) {
                            Log.i("K8Media", "usb tune browse: " + name);
                            StockMedia.noteUsbEvent("home browse (playing " + playingTitle + ")");
                            if (pageReady) web.evaluateJavascript("window.K8Home && window.K8Home.usbTuneBrowse && window.K8Home.usbTuneBrowse("
                                + javascriptString(name) + ")", null);
                            queryUsbTune(context, intent, name, seq, 1);
                            return;
                        }
                        usbTuneConfirmed = intent;
                        mediaReceiver.onReceive(context, intent);
                    }
                });
            }
        }, attempt == 0 ? 0 : 1200);
    }

    /** 바인더의 지금 재생 곡(경로·제목)이 방송 곡 이름과 같은 곡인지. 확장자·대소문자·공백 차이는 같게 본다. */
    static boolean sameUsbName(String playingPath, String playingTitle, String name) {
        String n = usbNameKey(name);
        if (n.isEmpty()) return true;
        String base = playingPath;
        int slash = base.lastIndexOf('/');
        if (slash >= 0) base = base.substring(slash + 1);
        return n.equals(usbNameKey(base)) || n.equals(usbNameKey(playingTitle));
    }

    private static String usbNameKey(String s) {
        if (s == null) return "";
        String t = s.trim().toLowerCase(java.util.Locale.ROOT);
        int slash = t.lastIndexOf('/');
        if (slash >= 0) t = t.substring(slash + 1);
        t = t.replaceAll("\\.(mp3|flac|wav|m4a|aac|ogg|wma|opus|mp2|aiff?)$", "");
        return t.replaceAll("\\s+", " ");
    }

    private final BroadcastReceiver mediaReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if (Intent.ACTION_DATE_CHANGED.equals(action)
                    || Intent.ACTION_TIME_CHANGED.equals(action)
                    || Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
                if (pageReady && web != null) {
                    web.evaluateJavascript("window.K8Home && window.K8Home.timeChanged && window.K8Home.timeChanged()", null);
                }
                return;
            }
            if (PopupGuardService.BT_POSITION.equals(action)) {
                Object pos = intent.getExtras() == null ? null : intent.getExtras().get("POSITION");
                if (pageReady && activityResumed && pos instanceof Number && ((Number) pos).longValue() >= 0 && "bt".equals(media.source)) {
                    web.evaluateJavascript("window.K8Home.mediaPosition(" + ((Number) pos).longValue() + ")", null);
                }
                return;
            }
            if (StockPhoneBook.ACTION_PRIVACY_CHANGED.equals(action)
                    || StockPhoneBook.ACTION_MAP_CONNECTED.equals(action)
                    || StockPhoneBook.ACTION_MAP_STATUS.equals(action)) {
                if (pageReady) {
                    web.evaluateJavascript("window.K8Home && window.K8Home.phoneBookInvalidated && window.K8Home.phoneBookInvalidated()", null);
                }
                return;
            }
            if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)
                    || BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(action)
                    || StockPhone.isConnectionAction(action)) {
                if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)
                        && intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) == BluetoothAdapter.STATE_OFF) {
                    phone.clearBluetoothCall();
                } else if (StockPhone.isConnectionAction(action)) {
                    // 1.0.176: 부팅 후 블루투스(A2DP/AVRCP/ACL) 연결 직후 곡·표지 방송 및 BIP 폴더 재탐색을 즉시 유도한다.
                    scheduleBtConnectCoverNudge();
                }
                syncControls();
                return;
            }
            if (PopupGuardService.ACTION_CALL_STATE_UPDATED.equals(action)) {
                syncHomeCallBanner();
                syncPhone();
                return;
            }
            if (phone.updateCall(action, intent.getExtras())) {
                syncHomeCallBanner();
                syncPhone();
                return;
            }
            if (intent != usbTuneConfirmed) {
                String tuneName = StockMedia.usbTuneCandidate(action, intent.getExtras(), media);
                if (tuneName != null) { checkUsbTuneBrowse(context, intent, tuneName); return; }
            }
            // 바인더 확인을 기다리는 예전 USB 방송이 이 새 곡 방송 뒤에 덮어쓰지 않게 한다(확인 결과는 버림).
            // 시간만 오는 방송(filename 없음)은 곡을 바꾸지 않으니 탐색 확인을 끊지 않는다.
            if (intent != usbTuneConfirmed && StockMedia.USB.equals(action) && intent.hasExtra("filename")) usbTuneSeq++;
            usbTuneConfirmed = null;
            StockMedia prev = media;
            StockMedia next = media.update(action, intent.getExtras());
            if (next == media) return;
            if (!media.source.equals(next.source)) transport.close();
            // 곡이 바뀔 때 순정 곡 팝업 닫기는 항상 떠 있는 PopupGuardService 가 맡는다.
            media = next;
            if (StockMedia.needsWidgetRefresh(media.source)) {
                boolean metaArrived = !media.title.isEmpty() && !media.placeholderTitle
                    && (!media.title.equals(prev.title)
                        || (!media.artist.isEmpty() && !media.artist.equals(prev.artist)));
                if (metaArrived) {
                    cancelStreamWidgetRefresh();
                } else if (prev.source.equals(media.source) && prev.title.equals(media.title)) {
                    boolean posReset = (prev.position >= 5000L && media.position >= 0L
                        && media.position + 4000L < prev.position)
                        || (prev.position >= 2000L && media.position >= 0L && media.position <= 1500L);
                    boolean durChanged = prev.duration > 0L && media.duration > 0L
                        && Math.abs(media.duration - prev.duration) >= 2000L;
                    long nowMono = SystemClock.elapsedRealtime();
                    if ((posReset || durChanged) && nowMono - lastStreamRolloverReqAt >= 1800L) {
                        lastStreamRolloverReqAt = nowMono;
                        scheduleStreamWidgetRefresh();
                    }
                }
            } else if (!StockMedia.needsWidgetRefresh(StockMedia.modeOwner())) {
                cancelStreamWidgetRefresh();
            }
            // 들은 곡 기록 + Wi-Fi 면 그 곡 가사를 미리 저장(무선 AA 처럼 인터넷이 없을 때도 다시 보이게)
            if (!media.title.isEmpty() && !media.placeholderTitle) {
                LyricsPrefetch.get(HomeActivity.this).notePlayed(media.title, media.artist, media.duration, media.source);
                if ("usb".equals(media.source)) {
                    UsbMusicClient.get(HomeActivity.this).updateCurrentTrack(
                        media.title, media.rawFilename, media.usbAudioId, media.usbFullPath);
                } else {
                    scheduleTrackAlbumLookup(media.source, media.title, media.artist, media.duration);
                }
            }
            UsbMusicClient.get(HomeActivity.this).setClientActive("home", activityResumed, "usb".equals(media.source));
            requestRadioProgram();
            // 돌아온 직후(또는 첫 실행) 첫 실제 곡 동기화 1회만 가려진 시각/10분 전 표지까지 찾는다(BT·스트리밍 독립, 5초 만료 없음).
            long notBefore = 0;
            if (!media.title.isEmpty() && !media.placeholderTitle) {
                if ("bt".equals(media.source) && needWideBtCover) {
                    needWideBtCover = false;
                    notBefore = stoppedAtWall > 0 ? Math.min(stoppedAtWall - 2000, System.currentTimeMillis() - 600000)
                        : System.currentTimeMillis() - 600000;
                } else if (StockMedia.isStreaming(media.source) && needWideStreamCover) {
                    needWideStreamCover = false;
                    notBefore = stoppedAtWall > 0 ? Math.min(stoppedAtWall - 2000, System.currentTimeMillis() - 600000)
                        : System.currentTimeMillis() - 600000;
                }
            }
            coverArt.update(media, notBefore);
            syncProjection();
            if ("nature".equals(media.source) && pendingNatureIndex >= 0) {
                int idx = pendingNatureIndex;
                pendingNatureIndex = -1;
                uiHandler.removeCallbacks(applyPendingNature);
                transport.playNature(idx);
            }
            // 곡이 바뀔 때 제목·가수·재생 상태 방송이 잇따라 온다: 40ms 안의 것은 한 번에 넘긴다(화면 한 번만 그림).
            uiHandler.removeCallbacks(syncMediaSoon);
            uiHandler.postDelayed(syncMediaSoon, 40);
        }
    };
    private final Runnable syncMediaSoon = new Runnable() {
        @Override public void run() { syncMedia(); }
    };

    private boolean relaunching, needWideBtCover, needWideStreamCover;
    private long startedAt, stoppedAtWall;
    private static final long[] BOOT_MEDIA_RETRY_MS = { 1500L, 4000L, 8000L, 15000L, 25000L };
    private final Runnable btConnectCoverNudge = new Runnable() {
        @Override public void run() {
            if (isFinishing() || isDestroyed()) return;
            final Context app = getApplicationContext();
            MediaWork.HANDLER.post(new Runnable() {
                @Override public void run() {
                    try { app.sendBroadcast(new Intent(StockMedia.REQUEST)); } catch (RuntimeException ignored) { }
                }
            });
            if ("bt".equals(media.source) && !media.title.isEmpty() && !media.placeholderTitle
                    && coverImage.isEmpty() && coverArt != null) {
                coverArt.update(media, Math.max(1L, System.currentTimeMillis() - 600_000L));
            }
        }
    };
    private final Runnable btConnectCoverNudgeLate = new Runnable() {
        @Override public void run() {
            if (!isFinishing() && !isDestroyed() && "bt".equals(media.source) && coverImage.isEmpty()) {
                btConnectCoverNudge.run();
            }
        }
    };
    private void scheduleBtConnectCoverNudge() {
        uiHandler.removeCallbacks(btConnectCoverNudge);
        uiHandler.removeCallbacks(btConnectCoverNudgeLate);
        uiHandler.postDelayed(btConnectCoverNudge, 1200L);
        uiHandler.postDelayed(btConnectCoverNudgeLate, 4500L);
    }
    private int bootMediaRetryStep = -1;
    private final Runnable bootMediaRetry = new Runnable() {
        @Override public void run() {
            if (isFinishing() || isDestroyed() || bootMediaRetryStep < 0 || bootMediaRetryStep >= BOOT_MEDIA_RETRY_MS.length) return;
            boolean hasRealTrack = !media.title.isEmpty() && !media.placeholderTitle;
            boolean needsCover = "usb".equals(media.source) || "bt".equals(media.source)
                || StockMedia.isStreaming(media.source) || "carplay".equals(media.source) || "aa".equals(media.source);
            if (hasRealTrack && needsCover && coverImage.isEmpty() && coverArt != null) {
                coverArt.update(media, 0L);
            }
            if (hasRealTrack && (!needsCover || !coverImage.isEmpty())) {
                bootMediaRetryStep = -1;
                return;
            }
            final Context app = getApplicationContext();
            MediaWork.HANDLER.post(new Runnable() {
                @Override public void run() {
                    try { app.sendBroadcast(new Intent(StockMedia.REQUEST)); } catch (RuntimeException ignored) { }
                }
            });
            if (media.source.isEmpty()) syncLiveAudioModeAsync();
            if ("usb".equals(media.source) && coverArt != null) {
                UsbMusicClient.get(HomeActivity.this).setClientActive("home", activityResumed, true);
                coverArt.probeUsbNow();
            }
            bootMediaRetryStep++;
            if (bootMediaRetryStep < BOOT_MEDIA_RETRY_MS.length) {
                uiHandler.postDelayed(this, BOOT_MEDIA_RETRY_MS[bootMediaRetryStep]);
            }
        }
    };

    /**
     * 1.0.157(이슈 #22): 지금 쓰는 홈. 안드로이드 4.4 는 홈 키(CATEGORY_HOME)로 열면 홈 전용 스택에서만 찾으므로, 먼저 다른 길
     * (바로가기·자동 시작)로 떠 있던 홈을 못 보고 하나를 더 만든다. 그 뒤 내비에서 돌아오면 옛 홈이 앞에 오는데, 차 위치는
     * 새 홈으로만 가서 지도가 멈췄고 두 홈이 지도·웹 화면을 두 벌씩 들고 돌았다. 새 홈이 앞에 온 뒤 옛 홈은 닫는다.
     */
    private static java.lang.ref.WeakReference<HomeActivity> liveHome;
    private static final java.util.concurrent.atomic.AtomicBoolean savingLog = new java.util.concurrent.atomic.AtomicBoolean();
    private java.lang.ref.WeakReference<HomeActivity> olderHome;
    private final Runnable closeOlderHome = new Runnable() {
        @Override public void run() {
            HomeActivity old = olderHome == null ? null : olderHome.get();
            olderHome = null;
            if (old == null || old == HomeActivity.this || old.isFinishing() || old.isDestroyed()) return;
            Log.i("K8Home", "second home: closing the older one");
            old.finish();
        }
    };

    private boolean replacedByNewer() {
        HomeActivity now = liveHome == null ? null : liveHome.get();
        return now != null && now != this && !now.isDestroyed();
    }

    /** 앞에 온 홈이 차 위치를 받는다. 다른 홈이 받아 간 동안의 마지막 위치도 바로 맞춘다. */
    private void claimMapFixes() {
        if (map2dView == null || !map2dShown()) return;
        if (StockRoute.gpsListener == map2dGps) return;
        StockRoute.gpsListener = map2dGps;
        double[] fix = route == null ? null : route.lastFix();
        if (fix != null) map2dView.setFix(fix[0], fix[1], (int) fix[2]);
        Log.i("K8Map2d", "home map takes car position back");
    }

    /** 마지막으로 홈 인텐트(홈 키·바로가기)를 받은 때. 뒤로로 앞에 온 것과 구분한다. */
    private static long lastHomeIntentAt;

    @Override public void onCreate(Bundle state) {
        bootCreateAt = SystemClock.elapsedRealtime();
        lastHomeIntentAt = bootCreateAt;
        super.onCreate(state);
        widgetSource = new java.lang.ref.WeakReference<HomeActivity>(this);
        android.content.ComponentName opened = getIntent().getComponent();
        if (opened != null && opened.getClassName().endsWith(".HomeActivity")) {
            // 예전 이름(별칭)으로 처음 열리면 순정 앱이 보는 앞 화면 이름도 별칭이 되어 팝업 막기가 안 된다: 진짜 이름으로 다시 연다.
            startActivity(new Intent(getIntent()).setClass(this, com.android.launcher3.view.Launcher.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));   // 별칭 기록을 지우고 진짜 이름으로 새로
            relaunching = true;
            // finish 없이 돌아가면 안드로이드가 이 창에 onStart 를 불러 준비 안 된 phone 등에서 NPE 로 테마가 죽었다(2026-11-27 차 기록 다수).
            finish();
            return;
        }
        if (StorageGuard.tryRecoverOnce(this)) {
            relaunching = true;
            finish();
            return;
        }
        HomeActivity before = liveHome == null ? null : liveHome.get();
        if (before != null && before != this && !before.isDestroyed()) olderHome = new java.lang.ref.WeakReference<HomeActivity>(before);
        liveHome = new java.lang.ref.WeakReference<HomeActivity>(this);
        transport = new StockTransport(this);
        radio = new StockRadio(this);
        phoneBook = new StockPhoneBook(this);
        lyrics = new StockLyrics(this);
        lyricsPrefetchListener = new LyricsPrefetch.Listener() {
            @Override public void onState(final String json) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isDestroyed() || !pageReady) return;
                        web.evaluateJavascript("window.K8Home.lyricsPrefetchChanged && window.K8Home.lyricsPrefetchChanged("
                            + javascriptString(json) + ")", null);
                    }
                });
            }
        };
        LyricsPrefetch.get(this).setListener(lyricsPrefetchListener);
        playlist = new StockPlaylist(this);
        vehicle = new StockVehicle(this, new Runnable() {
            @Override public void run() { syncVehicle(); }
        });
        weather = new StockWeather(this, new Runnable() {
            @Override public void run() { syncWeather(); }
        });
        hybrid = new StockHybrid(this, new Runnable() {
            @Override public void run() { syncHybrid(); }
        });
        climate = ClimateController.get(this);
        phone = new StockPhone(this, new Runnable() {
            @Override public void run() { syncPhone(); }
        });
        quickControl = new StockQuickControl(this, new StockQuickControl.Listener() {
            @Override public void onStateChanged(JSONObject state) { syncQuickControl(state); }
            @Override public void onFallback(String feature, String reason) { handleQuickControlFallback(feature, reason); }
        });
        // 1.0.252: ModeManager 동기 조회를 onCreate UI 스레드에서 빼고 백그라운드로 실행해 WebView 로드를 앞당긴다.
        final Context modeApp = getApplicationContext();
        MediaWork.HANDLER.post(new Runnable() {
            @Override public void run() { StockMedia.syncModeOwnerFromMode(StockRadio.currentMode(modeApp)); }
        });
        // 1.0.248: CarBridgeService 기동은 onCreate() 동기 실행 대신 첫 웹 프레임 이후(startDeferredHomeServices)로 밀어
        // 부팅 직후 WebView·2D 지도 초기화와 메인 스레드·힙 경합을 피한다.
        pendingApps = getIntent() != null && getIntent().getBooleanExtra(EXTRA_OPEN_APPS, false);
        pendingQuick = getIntent() != null && getIntent().getBooleanExtra(EXTRA_OPEN_QUICK, false);
        pendingMedia = getIntent() != null && getIntent().getBooleanExtra(EXTRA_OPEN_MEDIA, false);
        pendingMediaHub = getIntent() != null && getIntent().getBooleanExtra(EXTRA_OPEN_MEDIA_HUB, false);
        readBridgeTarget(getIntent());
        pendingSettings = getIntent() != null && getIntent().getBooleanExtra(EXTRA_OPEN_SETTINGS, false);
        pendingMediaSource = getIntent() != null ? getIntent().getStringExtra(EXTRA_OPEN_MEDIA_SOURCE) : null;
        if (pendingMediaSource == null) pendingMediaSource = "";
        pendingUsbAlbumKey = getIntent() != null ? getIntent().getStringExtra(EXTRA_OPEN_USB_ALBUM_KEY) : null;
        if (pendingUsbAlbumKey == null) pendingUsbAlbumKey = "";
        pendingUsbAlbumName = getIntent() != null ? getIntent().getStringExtra(EXTRA_OPEN_USB_ALBUM_NAME) : null;
        if (pendingUsbAlbumName == null) pendingUsbAlbumName = "";
        pendingHome = pendingApps || pendingQuick || pendingMedia || pendingMediaHub || pendingMediaBridge || pendingSettings
            || !pendingUsbAlbumKey.isEmpty() || !pendingUsbAlbumName.isEmpty();
        shortcuts = getSharedPreferences("shortcuts", MODE_PRIVATE);
        MediaWork.HANDLER.post(new Runnable() {
            @Override public void run() { HeadUnitInfo.syncK8OnlyComponents(HomeActivity.this); }
        });
        // 1.0.151: 예전 "테마 화면 밝기"는 안드로이드 창 밝기라 차 화면(순정 마이컴이 조절)에는 듣지 않았다. 남은 값은 지운다.
        if (shortcuts.contains("theme-brightness")) shortcuts.edit().remove("theme-brightness").apply();
        memos = new VoiceMemos(this, new VoiceMemos.Listener() {
            @Override public void changed(String mode, String active, JSONArray list, long free) {
                if (pageReady && !isDestroyed()) web.evaluateJavascript("window.K8Home.memosChanged(" + javascriptString(mode)
                    + "," + javascriptString(active) + "," + list + "," + free + ")", null);
            }
        });
        if (state != null) memos.restoreExport(state.getString("memo-export-id"));
        root = new FrameLayout(this);
        coverArt = new MediaCoverController(this, new BluetoothCoverArt.Listener() {
            @Override public void changed(String image) {
                coverImage = image;
                // 재동기화 중 이전 곡이 먼저 올 수 있다. 다음 예약 때 실제 곡의 표지를 확인한다.
                syncCover();
            }
            @Override public void searching(boolean on) {
                coverSearching = on;
                if (pageReady) web.evaluateJavascript("window.K8Home.coverSearching(" + on + ")", null);
            }
        });
        coverArt.setUsbMetaListener(new UsbCoverArt.MetaListener() {
            @Override public void onUsbMeta(UsbCoverArt.PlayInfo info) {
                if (isFinishing() || isDestroyed() || info == null || !"usb".equals(media.source)) return;
                StockMedia enriched = media.withUsbMetadata(info.title, info.artist, info.album,
                    info.position, info.duration, info.audioId, info.albumId, info.fullPath);
                if (enriched != media) {
                    media = enriched;
                    if (!media.title.isEmpty() && !media.placeholderTitle) {
                        LyricsPrefetch.get(HomeActivity.this).notePlayed(
                            media.title, media.artist, media.duration, media.source);
                        UsbMusicClient.get(HomeActivity.this).updateCurrentTrack(
                            media.title, media.rawFilename, media.usbAudioId, media.usbFullPath);
                    }
                    // coverArt.update(media, 0) 를 재호출하면 표지가 지워져 2~3회 깜빡인다: 키·식별자만 갱신한다(버그 3).
                    coverArt.notifyUsbMetaEnriched(media);
                    uiHandler.removeCallbacks(syncMediaSoon);
                    uiHandler.postDelayed(syncMediaSoon, 40);
                }
            }
        });
        UsbMusicClient.get(this).addListener(usbClientListener);
        UsbMusicClient.get(this).addThumbReadyListener(thumbReadyListener);
        web = new WebView(this);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setBlockNetworkLoads(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        // 차 시스템 글꼴 크기가 WebView 글자 배율로 들어가 본체 글자만 작아지고 하단바(배율 100 고정)와 어긋났다.
        // 하단바·모서리 WebView 처럼 100 으로 고정한다(2026-11-22 실차 캡처 비교).
        settings.setTextZoom(100);
        web.setBackgroundColor(0xff0c121b);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        // KitKat WebView: a 1 s press starts the native long-press (selection) and cancels the page's touch,
        // so holding a card to move it never finished. The page handles long presses itself.
        web.setLongClickable(false);
        web.setHapticFeedbackEnabled(false);
        web.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View view) {
                return true;
            }
        });
        web.addJavascriptInterface(new HomeBridge(), "K8Host");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return true;
            }

            /** Saved photos and album cover bytes are served here; runs on a WebView worker thread. */
            @Override public android.webkit.WebResourceResponse shouldInterceptRequest(WebView view, String url) {
                // 1.0.252: 한국어 환경 콜드 부팅에서는 122KB EN/ES 번역 사전(i18n.js) 동기 파싱을 생략하고,
                // 설정에서 영어·스페인어로 바꿀 때만 i18n.js?load=1 로 온디맨드 로드한다.
                if (url != null && url.endsWith("/i18n.js") && "ko".equals(ThemePrefs.language(HomeActivity.this))) {
                    return new android.webkit.WebResourceResponse("application/javascript", "utf-8",
                        new java.io.ByteArrayInputStream(new byte[0]));
                }
                // 1.0.255: 콜드 부팅 중 marquee.js(900ms 뒤 첫 스캔) 동기 로드(~345ms)를 생략하고
                // deckBootReady 직후 marquee.js?load=1 로 온디맨드 로드한다(PC 미리보기·테스트는 원형 유지).
                if (url != null && url.endsWith("/marquee.js") && bootCovering()) {
                    return new android.webkit.WebResourceResponse("application/javascript", "utf-8",
                        new java.io.ByteArrayInputStream(new byte[0]));
                }
                if (url.startsWith(CoverWork.COVER_URL)) {
                    return CoverWork.serveCover(url);
                }
                if (url.startsWith(StockRadio.NATURE_ART_URL)) {
                    byte[] art = radio == null ? null : radio.natureArt(url);
                    return art == null ? null : new android.webkit.WebResourceResponse("image/jpeg", null, new java.io.ByteArrayInputStream(art));
                }
                if (url.startsWith(StockRadio.RADIO_LOGO_URL)) {
                    byte[] logo = radio == null ? null : radio.logoBytes(url);
                    return logo == null ? null : new android.webkit.WebResourceResponse("image/png", null, new java.io.ByteArrayInputStream(logo));
                }
                if (url.startsWith(UsbMusicClient.USB_ART_URL) || url.startsWith(UsbMusicClient.STREAM_ART_URL)) {
                    byte[] thumb = UsbMusicClient.get(HomeActivity.this).serveThumb(url);
                    return thumb == null ? null : new android.webkit.WebResourceResponse("image/jpeg", null, new java.io.ByteArrayInputStream(thumb));
                }
                if (!url.startsWith(PHOTO_URL)) return null;
                String target = url.substring(PHOTO_URL.length()).replaceAll("[-?].*$", "");
                if (STOCK_FRAME.equals(target)) {
                    byte[] frame = stockFrameBytes;
                    return frame == null ? null : new android.webkit.WebResourceResponse("image/jpeg", null, new java.io.ByteArrayInputStream(frame));
                }
                if ("stockprofile0".equals(target) || "stockprofile1".equals(target)) {
                    byte[] prof = stockProfileBytes["stockprofile1".equals(target) ? 1 : 0];
                    if (prof == null || prof.length == 0) return null;
                    String mime = (prof.length > 2 && (prof[0] & 0xff) == 0x89 && prof[1] == 0x50) ? "image/png" : "image/jpeg";
                    return new android.webkit.WebResourceResponse(mime, null, new java.io.ByteArrayInputStream(prof));
                }
                String data = shortcuts.getString("photo-" + target, "");
                int comma = data.indexOf(',');
                if (!data.startsWith("data:image/jpeg;base64,") || comma < 0) return null;
                try {
                    byte[] jpeg = Base64.decode(data.substring(comma + 1), Base64.DEFAULT);
                    return new android.webkit.WebResourceResponse("image/jpeg", null, new java.io.ByteArrayInputStream(jpeg));
                } catch (IllegalArgumentException bad) {
                    return null;
                }
            }

            @Override public void onPageFinished(WebView view, String url) {
                if (PAGE.equals(url)) {
                    barWarmupAfter = SystemClock.uptimeMillis() + 3200L;
                    uiHandler.removeCallbacks(warmQuickWhenIdle);
                    uiHandler.postDelayed(warmQuickWhenIdle, 6000L);
                    scheduleBarWarmup();
                    if (pushedEarly) pushedEarly = false;
                    else pushFirstValues();
                }
            }
        });
        root.setBackgroundColor(0xFF000000);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        mapClip = new MapLayer();
        mapClip.setClipChildren(true);
        mapClip.setClipToPadding(true);
        root.addView(mapClip, new FrameLayout.LayoutParams(-1, -1));
        mapSlot = new FrameLayout(this) {
            private final android.graphics.Path cornerPath = new android.graphics.Path();
            private final android.graphics.RectF cornerRect = new android.graphics.RectF();
            private final float[] radii = new float[8];
            @Override protected void dispatchDraw(android.graphics.Canvas c) {
                float r = mapCornerPx;
                if (r <= 0f) { super.dispatchDraw(c); return; }
                cornerPath.reset();
                cornerRect.set(0f, 0f, getWidth(), getHeight());
                radii[0] = radii[1] = radii[2] = radii[3] = r;
                radii[4] = radii[5] = radii[6] = radii[7] = 0f;
                cornerPath.addRoundRect(cornerRect, radii, android.graphics.Path.Direction.CW);
                int save = c.save();
                c.clipPath(cornerPath);
                super.dispatchDraw(c);
                c.restoreToCount(save);
            }
        };
        mapSlot.setVisibility(View.GONE);
        mapClip.addView(mapSlot, new FrameLayout.LayoutParams(0, 0));
        splitSlot = new MapLayer();
        splitSlot.setAlpha(0f);
        splitSlot.setVisibility(View.GONE);
        root.addView(splitSlot, new FrameLayout.LayoutParams(0, 0));
        emuSimOverlay = EmuSimOverlay.attachIfEmulator(this, root);
        // 1.0.44: 홈 라이브 지도(mapClip)보다 위 레이어에 네이티브 통화 정보 배너를 올려 지도에 가리지 않게 한다.
        android.graphics.Point realSz = new android.graphics.Point();
        getWindowManager().getDefaultDisplay().getRealSize(realSz);
        int dw = realSz.x > 0 ? realSz.x : 1920;
        homeThemeDay = StockRoute.peekNight(this) == 0;
        if (!emuThemeSet) {
            String savedSeason = getSharedPreferences("map2d", MODE_PRIVATE).getString("season", "none");
            if (savedSeason != null && !savedSeason.isEmpty()) homeSeason = savedSeason;
        }
        // 1.0.101: 홈에선 순정 수신 팝업을 숨기므로(CallPopupHost) 배너에 받기·거절·끊기를 둔다.
        homeCallBanner = new CallBannerView(this, dw,
            new View.OnClickListener() {
                @Override public void onClick(View v) { homeCallAction(true); }
            },
            new View.OnClickListener() {
                @Override public void onClick(View v) { homeCallAction(false); }
            },
            new View.OnClickListener() {
                @Override public void onClick(View v) { open(StockApps.PHONE); }
            },
            new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dismissedHomeCallSeq = PopupGuardService.callSessionSeq;
                    syncHomeCallBanner();
                }
            });
        directCover = new View(this);
        directCover.setClickable(true);   // 아직 안 보이는 화면이 눌리지 않게
        directCover.setVisibility(View.GONE);
        root.addView(directCover, new FrameLayout.LayoutParams(-1, -1));   // 지도보다 위, 통화 배너보다 아래
        if (!(pendingApps || pendingQuick || pendingMedia || pendingMediaHub || pendingMediaBridge || pendingSettings
                || !pendingUsbAlbumKey.isEmpty() || !pendingUsbAlbumName.isEmpty())) {
            bootCover = new BootCover(this, homeThemeDay);
            root.addView(bootCover, new FrameLayout.LayoutParams(-1, -1));
            uiHandler.postDelayed(bootGiveUp, BOOT_COVER_MAX_MS);
        }
        homeCallBanner.setNight(!homeThemeDay);
        homeCallBanner.setVisibility(View.GONE);
        FrameLayout.LayoutParams callLp = new FrameLayout.LayoutParams(
            CallBannerView.widthPx(dw), CallBannerView.heightPx(dw),
            android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL);
        callLp.topMargin = Math.round(84f * (dw / 1920f));
        root.addView(homeCallBanner, callLp);
        setContentView(root);
        // 1.0.252: 나머지 오버레이·2D 지도 팩 초기화와 병렬로 WebView 에셋 로드·파싱을 즉시 시작한다.
        bootLoadAt = SystemClock.elapsedRealtime();
        web.loadUrl(PAGE);
        homeSwipe = new HomeSwipeOverlay(this, uiHandler, new HomeSwipeOverlay.Host() {
            @Override public WebView webView() { return web; }
            @Override public FrameLayout mapSlotView() { return mapSlot; }
            @Override public View callBanner() {
                return homeCallBanner != null && homeCallBanner.getVisibility() == View.VISIBLE ? homeCallBanner : null;
            }
            @Override public boolean isMap2dVisible() {
                return map2dShown() && mapSlot != null && mapSlot.getVisibility() == View.VISIBLE && mapLiveVisible;
            }
            @Override public boolean drawIdleMap(android.graphics.Canvas canvas, boolean capture) {
                if (!map2dShown() || mapSlot == null || idleMapX < 0 || mapSlot.getWidth() <= 0 || mapSlot.getHeight() <= 0
                        || !map2dView.idleDrawable(capture)) return false;
                canvas.save();
                canvas.translate(idleMapX, idleMapY);
                canvas.clipRect(0, 0, mapSlot.getWidth(), mapSlot.getHeight());
                mapSlot.draw(canvas);
                canvas.restore();
                return true;
            }
            @Override public int mapAbsX() { return mapAbsX; }
            @Override public int mapAbsY() { return mapAbsY; }
            @Override public boolean isPageReady() { return pageReady; }
            @Override public boolean isActivityActive() {
                return activityResumed && hasWindowFocus() && !isFinishing() && !isDestroyed()
                        && (directCover == null || directCover.getVisibility() != View.VISIBLE);
            }
            @Override public boolean isTouching() { return touchingHome; }
            @Override public void onNativeSwipeStarted() {
                uiHandler.removeCallbacks(resumeMapAfterSwipe);
                if (map2dView != null) map2dView.setSwipePaused(true);
                if (pageReady && web != null && !isDestroyed()) {
                    web.evaluateJavascript("window.K8Home && K8Home.setNativeSwipeActive && K8Home.setNativeSwipeActive(true)", null);
                }
            }
            @Override public void onNativePagerDot(String page) {
                if (pageReady && web != null && !isDestroyed()) {
                    web.evaluateJavascript(
                        "window.K8Home && K8Home.setPagerDot && K8Home.setPagerDot(" + javascriptString(page) + ")", null);
                }
            }
            @Override public void onNativeSwipeSnap(String nextPage, int seq) {
                if (pageReady && web != null && !isDestroyed()) {
                    web.evaluateJavascript(
                        "window.K8Home && K8Home.snapDeckPage && K8Home.snapDeckPage("
                            + javascriptString(nextPage) + "," + seq + ")", null);
                }
            }
            @Override public void onEnsureDeckPage(String from, String to) {
                if (pageReady && web != null && !isDestroyed()) {
                    web.evaluateJavascript("window.K8Home && K8Home.ensureDeckPage && K8Home.ensureDeckPage("
                        + javascriptString(from) + "," + javascriptString(to) + ")", null);
                }
            }
            @Override public void onNativeSwipeFinished(String landedPage, boolean committed) {
                if ("home".equals(landedPage) && mapLiveVisible && mapSlot != null && mapSlot.getChildCount() > 0) {
                    if (mapSlot.getVisibility() != View.VISIBLE) mapSlot.setVisibility(View.VISIBLE);
                    if (map2dView != null) map2dView.setSwipePaused(false);
                }
                if (pageReady && web != null && !isDestroyed()) {
                    web.evaluateJavascript("window.K8Home && K8Home.onNativeIdle && K8Home.onNativeIdle()", null);
                }
            }
            @Override public void onNativePeekRequest(String page, boolean show, int seq) {
                if (pageReady && web != null && !isDestroyed()) {
                    web.evaluateJavascript(
                        "window.K8Home && K8Home.peekDeckPage && K8Home.peekDeckPage("
                            + javascriptString(page) + "," + (show ? "true" : "false") + "," + seq + ")", null);
                }
            }
            @Override public boolean bootCoverBusy(boolean urgent) { return HomeActivity.this.bootCoverBusy(urgent); }
            @Override public boolean bootCovering() { return HomeActivity.this.bootCovering(); }
            @Override public void bootCaptured() { revealBoot("ready"); }
            @Override public void replayDeckTap(final float rawX, final float rawY) {
                if (isFinishing() || isDestroyed() || !activityResumed || !hasWindowFocus()) return;
                uiHandler.post(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed() || !activityResumed || !hasWindowFocus()) return;
                        long now = SystemClock.uptimeMillis();
                        replayingDeckTap = true;
                        android.view.MotionEvent down = android.view.MotionEvent.obtain(now, now,
                            android.view.MotionEvent.ACTION_DOWN, rawX, rawY, 0);
                        android.view.MotionEvent up = android.view.MotionEvent.obtain(now, now + 18L,
                            android.view.MotionEvent.ACTION_UP, rawX, rawY, 0);
                        try {
                            HomeActivity.super.dispatchTouchEvent(down);
                            HomeActivity.super.dispatchTouchEvent(up);
                        } finally {
                            down.recycle();
                            up.recycle();
                            replayingDeckTap = false;
                        }
                    }
                });
            }
        });
        detailCover = new DetailTransitionCover(this, uiHandler, new DetailTransitionCover.Host() {
            @Override public WebView webView() { return web; }
            @Override public FrameLayout mapSlotView() { return mapSlot; }
            @Override public android.graphics.Bitmap scratch(int w, int h) { return homeSwipe.scratch(w, h); }
            @Override public android.graphics.Bitmap cachedDeckBitmap(String fromPage) {
                return homeSwipe == null ? null : homeSwipe.cachedBitmapForDetail(fromPage);
            }
            @Override public View callBanner() {
                return homeCallBanner != null && homeCallBanner.getVisibility() == View.VISIBLE ? homeCallBanner : null;
            }
            @Override public boolean isMap2dVisible() {
                return map2dShown() && mapSlot != null && mapSlot.getVisibility() == View.VISIBLE && mapLiveVisible;
            }
            @Override public int mapAbsX() { return mapAbsX; }
            @Override public int mapAbsY() { return mapAbsY; }
            @Override public boolean isActivityActive() {
                return activityResumed && hasWindowFocus() && !isFinishing() && !isDestroyed() && !directCovering();
            }
            @Override public void onDetailCommitJs(String nextPage, int seq) {
                if (pageReady && web != null && !isDestroyed()) {
                    web.evaluateJavascript(
                        "window.K8Home && K8Home.commitDetailTransition && K8Home.commitDetailTransition("
                            + javascriptString(nextPage) + "," + seq + ")", null);
                }
            }
            @Override public void onDetailFadeFinished() {
                if (map2dView != null && mapLiveVisible && mapSlot != null && mapSlot.getVisibility() == View.VISIBLE) {
                    map2dView.setSwipePaused(false);
                }
                if (pageReady && web != null && !isDestroyed()) {
                    web.evaluateJavascript("window.K8Home && K8Home.onDetailTransitionDone && K8Home.onDetailTransitionDone()", null);
                }
            }
        });
        mapOverspeed = new MapOverspeedView(this);
        mapOverspeed.setDayMode(homeThemeDay);
        mapMotion = new MapMotionView(this);
        mapMotion.setScaleTapListener(new Runnable() {
            @Override public void run() {
                if (!map2dShown() || map2dView == null) return;
                UiBeep.play(HomeActivity.this);
                int mode = map2dView.cycleScaleMode();
                ThemePrefs.setMap2dScale(HomeActivity.this, Map2dView.scaleModePref(mode));
            }
        });
        vehicleSpeed = new VehicleSpeed(this);
        stockMapPreview = createHomeMapPreview();
        setMapContent(stockMapPreview);
        if (!ThemePrefs.map2d(this)) {
            final Context app = getApplicationContext();
            new Thread(new Runnable() {
                @Override public void run() { Map2dStore.migrateLegacy(app); }
            }, "k8-map2d-migrate").start();
        }
        applyMap2dSetting();
        applyEmuFakeMap(getIntent());
        splitSlot.setOnTouchListener(new SplitGestures());
    }

    /**
     * 홈 지도 미리보기(순정 홈 위젯 방식, 내비가 최대 836px 로 그려 늘려 채움).
     * 1.0.24: 분할 칸 지도도 같은 홈 위젯 방식이라(내비 위젯 화면은 하나) 둘이 동시에 붙지 않게 한다.
     * 1.0.23 의 '홈 지도 분할 방식' 시험은 뺐다 — 내비는 순정 분할 화면이 실제로 떠 있을 때만(SplitListener
     * onChangeOnOff=true → b.i.hL) 분할 화면을 만들어 테마 앞에서는 영영 안 그린다(HKMC_Navi_ExSL u.bj()).
     */
    private StockMapPreview createHomeMapPreview() {
        return new StockMapPreview(this, new StockMapPreview.Listener() {
            @Override public void frameChanged(boolean ready) {
                if (map2dShown()) return;
                mapFrameReady = ready || emuFakeMap;
                syncMapFrame();
                if (ready) {
                    web.postDelayed(new Runnable() {
                        @Override public void run() { pushMapSnapshot(); }
                    }, 350);
                }
            }
            @Override public void mapLightChanged(boolean lighten, boolean mapBright) {
                if (!map2dShown()) syncHomeMapLight();
            }
        }, false);
    }

    /** 순정 RightScreenHome 과 동일하게 분할 지도는 보일 때마다 새 TextureView 를 부착하고 숨길 때 완전 해제한다. */
    private void attachFreshSplitMap() {
        detachSplitMap();
        final StockMapPreview[] holder = new StockMapPreview[1];
        StockMapPreview preview = new StockMapPreview(this, new StockMapPreview.Listener() {
            @Override public void frameChanged(boolean ready) {
                if (splitMapPreview != holder[0]) return;
                splitFrameReady = ready;
                if (splitSlot != null) {
                    splitSlot.setAlpha(ready && splitSlot.getVisibility() == View.VISIBLE ? 1f : 0f);
                }
                if (pageReady) web.evaluateJavascript("window.K8Home.splitMapFrameChanged(" + ready + ")", null);
            }
            @Override public void mapLightChanged(boolean lighten, boolean mapBright) { }
        }, false);   // 1.0.24: 분할(22번) 대신 홈 위젯 방식 — 내비가 테마 앞에서도 그려 준다
        holder[0] = preview;
        splitMapPreview = preview;
        splitSlot.addView(preview, new FrameLayout.LayoutParams(-1, -1));
    }

    private void detachSplitMap() {
        boolean wasReady = splitFrameReady;
        splitFrameReady = false;
        if (splitSlot != null) splitSlot.setAlpha(0f);
        if (splitMapPreview != null) {
            StockMapPreview old = splitMapPreview;
            splitMapPreview = null;
            old.setActive(false);
            if (splitSlot != null) splitSlot.removeView(old);
        }
        if (wasReady && pageReady && web != null) {
            web.evaluateJavascript("window.K8Home.splitMapFrameChanged(false)", null);
        }
    }

    private boolean deferredStartRan;
    private boolean deferredResumeRan;
    private boolean pendingBootNonHomePush;

    /** 1.0.251: 콜드 부팅 덮개(BootCover) 중 보류한 비홈 화면 상태(설정·하이브리드·퀵시트·대기/분할 사진·프로필 사진)를 해제 직후 전달. */
    private final Runnable flushDeferredBootPush = new Runnable() {
        @Override public void run() {
            if (!pendingBootNonHomePush || !pageReady || isFinishing() || isDestroyed() || !activityResumed) return;
            pendingBootNonHomePush = false;
            probeStockCarPlayAsync();
            if (radio != null) radio.preloadNatureList();
            syncSystemSettings();
            syncHybrid();
            syncClimate();
            syncWeather();
            if (quickControl != null) quickControl.refresh();
            syncPhoto("standby");
            syncPhoto("split");
            uiHandler.removeCallbacks(deferredStockProfilePhotos);
            uiHandler.postDelayed(deferredStockProfilePhotos, 450L);
        }
    };

    /** 1.0.206: 첫 홈 프레임 출력 뒤 비시각 순정 서비스·바인더를 시작해 홈 복귀 지연을 제거한다. */
    private final Runnable startDeferredHomeServices = new Runnable() {
        @Override public void run() {
            if (deferredStartRan || isFinishing() || isDestroyed() || !activityResumed) return;
            deferredStartRan = true;
            PopupGuardService.start(HomeActivity.this);
            phone.start();
            climate.subscribe(ClimateController.SCOPE_WEATHER, climateListener);
            hybrid.start();
            weather.start();
            vehicle.start();
            if (quickControl != null) {
                quickControl.start();
                if (pageReady) quickControl.refresh();
            }
            CornerService.sync(HomeActivity.this);
            io.github.k8home.bridge.net.CarBridgeService.ensureStarted(HomeActivity.this);
        }
    };

    /** 1.0.206: 첫 홈 프레임 출력 뒤 비필수 상태 동기화를 실행해 onDraw→homeShown 지연을 제거한다. */
    private final Runnable runDeferredResumeSync = new Runnable() {
        @Override public void run() {
            if (deferredResumeRan || isFinishing() || isDestroyed() || !activityResumed) return;
            deferredResumeRan = true;
            if (pendingBootNonHomePush) flushDeferredBootPush.run();
            SplitExtension.refreshAsync(HomeActivity.this);
            syncLiveAudioModeAsync();
            UsbMusicClient.get(HomeActivity.this).setClientActive("home", true, "usb".equals(media.source));
            uiHandler.removeCallbacks(speedTick);
            uiHandler.post(speedTick);
            syncHomeCallBanner();
            syncPhone();
            if (pageReady) refreshStockProfilePhotos();
            sendBroadcast(MediaKeys.homePageZero());
            requestRadioProgram();
            if (pageReady) web.evaluateJavascript("window.K8Home && window.K8Home.resumed && window.K8Home.resumed()", null);
            syncStockSplit();
            syncProjection();
            if (media.source.isEmpty()) syncVehicle();
            if (ThemePrefs.map2d(HomeActivity.this) && !map2dShown()) applyMap2dSetting();
        }
    };

    /** 1.0.206: onPause 직후 비핵심 정리를 뒤로 밀어 순정 내비 Activity 전환 지연을 줄인다. */
    private final Runnable postPauseCleanup = new Runnable() {
        @Override public void run() {
            if (activityResumed || isDestroyed()) return;
            if (pageReady && web != null) web.evaluateJavascript("window.K8Home && window.K8Home.clearQuickFromMap && window.K8Home.clearQuickFromMap()", null);
            CornerService.nudge();
            UsbMusicClient.get(HomeActivity.this).setClientActive("home", false, "usb".equals(media.source));
            memos.stop();
        }
    };

    @Override protected void onStart() {
        super.onStart();
        startedAt = SystemClock.elapsedRealtime();
        deferredStartRan = false;
        needWideBtCover = true;
        needWideStreamCover = true;
        if (playlist != null) playlist.invalidate(null);
        getSharedPreferences("projection", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(projectionListener);
        IntentFilter filter = new IntentFilter();
        StockMedia.addActions(filter);
        StockPhone.addActions(filter);
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        filter.addAction(PopupGuardService.BT_POSITION);   // 1초마다 오는 정확한 재생 위치: 가사 줄 맞추기
        filter.addAction(PopupGuardService.ACTION_CALL_STATE_UPDATED);
        filter.addAction(StockPhoneBook.ACTION_PRIVACY_CHANGED);
        filter.addAction(StockPhoneBook.ACTION_MAP_CONNECTED);
        filter.addAction(StockPhoneBook.ACTION_MAP_STATUS);
        filter.addAction(Intent.ACTION_DATE_CHANGED);
        filter.addAction(Intent.ACTION_TIME_CHANGED);
        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(mediaReceiver, filter);
        io.github.k8home.bridge.net.CarBridgeService.addWifiAudioListener(wifiAudioListener);
        boolean wifiAudioNow = io.github.k8home.bridge.net.CarBridgeService.currentWifiAudio() != null;
        if (pageReady && (wifiAudioNow || showingWifiAudio)) {
            syncMedia();
            syncCover();
        }
        adoptLatestMedia();
        route = StockRoute.of(this);
        route.start(routeListener);
        final Context app = getApplicationContext();
        MediaWork.HANDLER.post(new Runnable() {
            @Override public void run() {
                try { app.sendBroadcast(new Intent(StockMedia.REQUEST)); } catch (RuntimeException ignored) { }
            }
        });
        uiHandler.removeCallbacks(bootMediaRetry);
        bootMediaRetryStep = 0;
        uiHandler.postDelayed(bootMediaRetry, BOOT_MEDIA_RETRY_MS[0]);
        syncControls();
        if (!NavBarService.prepareHomeHandoff() && !NavBarService.isInStandby()) {
            stopService(new Intent(this, NavBarService.class));
        }
    }

    /**
     * 1.0.142: 홈이 가려진 동안(내비·다른 앱) 홈은 곡 방송을 못 받는다. 늘 떠 있는 PopupGuardService 가 받은 곡이 지금 홈 곡과
     * 다르면 바로 그 곡으로 맞추고, 표지는 CoverStore(하단바·분할 칸이 찾은 표지)에서 즉시 가져온다. 순정이 REQUEST 에
     * 답하면 같은 곡이라 다시 그리지 않는다. USB 는 다이얼 탐색 판정이 홈에만 있어 기존대로 REQUEST 답을 기다린다.
     */
    private void adoptLatestMedia() {
        StockMedia live = PopupGuardService.latestMedia();
        if (live == null || live.title.isEmpty() || live.placeholderTitle || "usb".equals(live.source)) return;
        boolean sameTrack = live.source.equals(media.source) && live.title.equals(media.title) && live.artist.equals(media.artist);
        if (sameTrack) {
            // 1.0.178 (Claude-2 지적): 같은 곡이라도 홈 표지가 비어 있고 guard 가 방송 표지를 보관 중이면 즉시 반영한다.
            boolean guardHasArt = live.artworkBytes != null && live.artworkHash != 0 && live.artworkHash != media.artworkHash;
            if (coverImage.isEmpty() && (guardHasArt || "bt".equals(live.source))) {
                if (guardHasArt) media = live;
                long wide = "bt".equals(live.source) ? Math.max(1L, System.currentTimeMillis() - 600_000L) : 0L;
                if (coverArt != null) coverArt.update(media, wide);
            }
            return;
        }
        Log.i("K8Home", "home back: latest track from guard " + live.source + " '" + live.title + "'");
        if (!media.source.equals(live.source)) transport.close();
        media = live;
        long wide = "bt".equals(live.source) ? Math.max(1L, System.currentTimeMillis() - 600_000L) : 0L;
        if (coverArt != null) coverArt.update(media, wide);
        uiHandler.removeCallbacks(syncMediaSoon);
        uiHandler.postDelayed(syncMediaSoon, 40);
    }

    private void openPendingHome() {
        if (!pageReady || !pendingHome) return;
        pendingHome = false;
        String script;
        if (pendingQuick) {
            script = "window.K8Home.openQuickFromMap ? window.K8Home.openQuickFromMap() : window.K8Home.openHome()";
        } else if (pendingApps) {
            script = "window.K8Home.openHome(); window.K8Home.showPage('apps1')";
        } else if (!pendingUsbAlbumKey.isEmpty() || !pendingUsbAlbumName.isEmpty()) {
            script = "window.K8Home.setMediaSource('usb'); window.K8Home.openUsbAlbum && window.K8Home.openUsbAlbum("
                + javascriptString(pendingUsbAlbumKey) + "," + javascriptString(pendingUsbAlbumName) + ")";
        } else if (pendingSettings) {
            script = "window.K8Home.openSettings ? window.K8Home.openSettings() : window.K8Home.showPage('settings')";
        } else if (pendingMediaBridge) {
            script = "window.K8Home.openMediaBridge ? window.K8Home.openMediaBridge() : window.K8Home.openMediaHub()";
        } else if (pendingMediaHub) {
            script = "window.K8Home.openMediaHub ? window.K8Home.openMediaHub() : window.K8Home.openMedia()";
        } else if (pendingMedia) {
            script = "window.K8Home.setMediaSource(" + javascriptString(pendingMediaSource)
                + "); window.K8Home.openMedia()";
        } else {
            script = "window.K8Home.openHome()";
        }
        pendingApps = false;
        pendingQuick = false;
        pendingMedia = false;
        pendingMediaHub = false;
        pendingMediaBridge = false;
        pendingSettings = false;
        pendingMediaSource = "";
        pendingUsbAlbumKey = "";
        pendingUsbAlbumName = "";
        if (directCover != null && directCover.getVisibility() == View.VISIBLE) {
            script += ";window.K8Home.directOpened && window.K8Home.directOpened(" + directSeq + ")";
        }
        web.evaluateJavascript(script, null);
    }

    // 1.0.194: 테마가 가려져 있는 동안 WebView 는 마지막 화면(대개 홈)을 들고 있다가, 앞에 오면 그것부터 보이고 미디어로 바뀌었다
    // (에뮬레이터 1.1초, 실차 사용자 제보 "홈을 한번 거쳐 간다"). 바로가기로 들어올 때만 새 화면이 그려질 때까지 불투명한 막으로 가린다.
    private static final long DIRECT_COVER_MAX_MS = 3000L;
    private View directCover;
    private HomeSwipeOverlay homeSwipe;
    private DetailTransitionCover detailCover;
    private volatile int directSeq;
    private long directAt;
    private static volatile String webPage = "home";
    private final Runnable directFallback = new Runnable() {
        @Override public void run() { hideDirectCover("timeout"); }
    };

    /** 지금 웹 화면이 가려는 곳과 같은 갈래면 막이 필요 없다(미디어 → 미디어). */
    private boolean directTargetShown() {
        if (pendingApps) return webPage.startsWith("apps");
        if (pendingSettings) return "settings".equals(webPage);
        if (pendingMediaBridge) return "mediabridge".equals(webPage);
        return "mediahub".equals(webPage) || (!pendingMediaHub && ("music".equals(webPage) || "radio".equals(webPage) || "nature".equals(webPage)));
    }

    private final Runnable pauseMapSnap = new Runnable() {
        @Override public void run() { if (!activityResumed && map2dShown()) pushMapSnapshot(true); }
    };
    private android.view.ViewTreeObserver.OnDrawListener homeDraw;
    private final Runnable homeDrawn = new Runnable() {
        @Override public void run() {
            stopHomeDrawWatch();
            if (!activityResumed || directCovering()) return;   // 막이 떠 있으면 hideDirectCover 가 끝낸다
            Log.i("K8Perf", "home back: start->resume " + (resumedAt - startedAt) + "ms, ->drawn " + (homeDrawAt - resumedAt)
                + "ms, ->bar off " + (SystemClock.elapsedRealtime() - homeDrawAt) + "ms");
            NavBarService.completeHomeHandoff(0L);
            // 1.0.246: 하단바·공조바 숨김 프레임이 SurfaceFlinger 에 반영된 뒤 비시각 순정 서비스·상태 동기화를 단계적으로 재개한다.
            uiHandler.removeCallbacks(runDeferredResumeSync);
            uiHandler.postDelayed(runDeferredResumeSync, 48L);
            uiHandler.removeCallbacks(startDeferredHomeServices);
            uiHandler.postDelayed(startDeferredHomeServices, 110L);
        }
    };
    private long resumedAt, homeDrawAt;

    // ── 켜질 때 뼈대 한 장 → 완성 화면 한 번(BootCover) ──
    private static final long BOOT_COVER_MAX_MS = 9000L;      // 웹이 끝내 준비되지 않아도 여기서는 걷는다
    private static final long BOOT_READY_MAX_MS = 3500L;      // 웹은 됐는데 지도·포커스가 늦을 때
    private static final long BOOT_MAP_SETTLE_MS = 180L;      // 지도가 붙은 뒤 카드 글자까지 바뀌어 그려지는 시간
    private static final long BOOT_SHOT_IDLE_MS = 6000L;
    private BootCover bootCover;
    private long bootCreateAt, bootLoadAt, bootScriptsAt, bootPushDoneAt, bootWebAt, bootMapAt;
    private String bootWebSub = "";
    private StringBuilder jsBatch;

    private void evalJs(String js) {
        if (js == null || js.isEmpty() || web == null) return;
        if (jsBatch != null) {
            if (jsBatch.length() > 0) jsBatch.append(";\n");
            jsBatch.append(js);
        } else {
            web.evaluateJavascript(js, null);
        }
    }
    private int bootShotTries;
    private boolean bootAwayOnce;                             // 켜지는 중 한 번 가려졌다 돌아왔다
    private static final long BOOT_AWAY_MAX_MS = 20000L;
    private final Runnable bootAway = new Runnable() {
        @Override public void run() { dropBootCover("away"); }
    };
    private final Runnable bootGiveUp = new Runnable() {
        @Override public void run() { revealBoot("late"); }
    };

    private boolean bootCovering() { return bootCover != null && bootCover.covering(); }

    private boolean bootCoverBusy(boolean urgent) {
        if (!bootCovering()) return false;
        if (urgent) { dropBootCover("touch"); return false; }
        // 1.0.250: 2D 지도가 웹보다 먼저 준비되어도 웹 첫 값(deckBootReady) 전에 덮개를 걷거나 중복 캡처하지 않는다.
        return !bootCover.fading() && (bootWebAt == 0 || bootMapAt == 0 || SystemClock.elapsedRealtime() - bootMapAt < BOOT_MAP_SETTLE_MS);
    }

    private void kickDeferredBootServices() {
        if (!activityResumed || isFinishing() || isDestroyed()) return;
        if (pendingBootNonHomePush) {
            uiHandler.removeCallbacks(flushDeferredBootPush);
            uiHandler.postDelayed(flushDeferredBootPush, 100L);
        }
        if (!deferredResumeRan) {
            uiHandler.removeCallbacks(runDeferredResumeSync);
            uiHandler.postDelayed(runDeferredResumeSync, 60L);
        }
        if (!deferredStartRan) {
            uiHandler.removeCallbacks(startDeferredHomeServices);
            uiHandler.postDelayed(startDeferredHomeServices, 180L);
        }
        uiHandler.removeCallbacks(resumeDeferredSync);
        uiHandler.postDelayed(resumeDeferredSync, 420L);
    }

    private void revealBoot(String why) {
        uiHandler.removeCallbacks(bootGiveUp);
        if (!bootCovering()) return;
        long now = SystemClock.elapsedRealtime();
        String phases = bootCreateAt > 0
            ? " load=" + (bootLoadAt > bootCreateAt ? (bootLoadAt - bootCreateAt) + "ms" : "-")
                + " scripts=" + (bootScriptsAt > bootLoadAt ? (bootScriptsAt - bootLoadAt) + "ms" : "-")
                + " push=" + (bootPushDoneAt >= bootScriptsAt && bootScriptsAt > 0 ? (bootPushDoneAt - bootScriptsAt) + "ms" : "-")
                + " font=" + (bootWebAt > bootScriptsAt && bootScriptsAt > 0 ? (bootWebAt - bootScriptsAt) + "ms" : "-")
                + (bootWebSub.isEmpty() ? "" : " [" + bootWebSub + "]")
            : "";
        bootCover.reveal(why + phases + " web=" + (bootWebAt == 0 ? "-" : (now - bootWebAt) + "ms") + " map=" + (bootMapAt == 0 ? "-" : (now - bootMapAt) + "ms"),
            new Runnable() {
                @Override public void run() {
                    bootCover = null;
                    scheduleBootShot();
                }
            });
        kickDeferredBootServices();
    }

    private void dropBootCover(String why) {
        uiHandler.removeCallbacks(bootGiveUp);
        uiHandler.removeCallbacks(bootAway);
        if (bootCover == null) return;
        bootCover.drop(why);
        bootCover = null;
        kickDeferredBootServices();
    }

    /** 배치·테마가 바뀌었으면 홈이 한가할 때 뼈대 사진을 다시 만든다. 같으면 글자 비교 한 번으로 끝난다. */
    private void scheduleBootShot() {
        bootShotTries = 0;
        uiHandler.removeCallbacks(bootShot);
        uiHandler.postDelayed(bootShot, BOOT_SHOT_IDLE_MS);
    }

    private final Runnable bootShot = new Runnable() {
        @Override public void run() {
            if (!activityResumed || !pageReady || web == null || isFinishing() || isDestroyed() || bootCovering()) return;
            if (!hasWindowFocus() || touchingHome) { bootShotAgain(); return; }
            web.evaluateJavascript("window.K8Home && K8Home.bootShot ? K8Home.bootShot() : ''", new android.webkit.ValueCallback<String>() {
                @Override public void onReceiveValue(String value) { takeBootShot(value); }
            });
        }
    };

    private void bootShotAgain() {
        if (++bootShotTries <= 5) uiHandler.postDelayed(bootShot, 3000L);
    }

    private void takeBootShot(String value) {
        if (!activityResumed || web == null || isFinishing() || isDestroyed() || touchingHome) return;
        try {
            Object text = new org.json.JSONTokener(value == null ? "\"\"" : value).nextValue();
            if (!(text instanceof String) || ((String) text).isEmpty()) { bootShotAgain(); return; }   // 다른 쪽·팝업이 떠 있다
            JSONObject shot = new JSONObject((String) text);
            boolean day = StockRoute.peekNight(this) == 0;     // 켤 때 고르는 기준과 같게
            String key = shot.getString("key") + "|" + web.getWidth() + "x" + web.getHeight();
            if (BootCover.fresh(this, day, key)) return;
            long t0 = SystemClock.uptimeMillis();
            Bitmap full = homeSwipe == null ? null : homeSwipe.captureForBoot();
            if (full == null) { bootShotAgain(); return; }
            float scale = web.getWidth() / (float) shot.getInt("vw");
            org.json.JSONArray masks = shot.getJSONArray("masks");
            for (int i = 0; i < masks.length(); i++) {
                JSONObject m = masks.getJSONObject(i);
                boolean box = m.has("color");       // 칸은 안쪽으로, 글자는 넉넉히
                // 1.0.257: 글자 마스크 하단·우측 여유를 +4px 로 넓혀 시계(#clock AM 하단 1px 잔선) 등을 완전히 지운다.
                m.put("l", box ? Math.round(m.getDouble("l") * scale) : (int) Math.floor(m.getDouble("l") * scale) - 3);
                m.put("t", box ? Math.round(m.getDouble("t") * scale) : (int) Math.floor(m.getDouble("t") * scale) - 3);
                m.put("r", box ? Math.round(m.getDouble("r") * scale) : (int) Math.ceil(m.getDouble("r") * scale) + 4);
                m.put("b", box ? Math.round(m.getDouble("b") * scale) : (int) Math.ceil(m.getDouble("b") * scale) + 4);
                if (m.optBoolean("map")) m.put("radius", mapCornerPx);
            }
            Log.i("K8Boot", "skeleton capture " + (SystemClock.uptimeMillis() - t0) + "ms");
            BootCover.save(this, day, key, full, masks);
        } catch (JSONException e) {
            Log.w("K8Boot", "skeleton: " + e);
        }
    }

    /** 1.0.206: homeShown 은 첫 프레임 draw 가 끝나 SurfaceFlinger 에 올라간 다음 VSync 이므로 16ms(1프레임)만 여유를 둔다. */
    private static final long HOME_SHOWN_AFTER_DRAW_MS = 16L;

    /**
     * 1.0.201: 내비 → 홈. 전엔 stopService → onDestroy 를 기다려 하단바·분할이 홈보다 빨리(순정 화면이 비침) 또는 늦게(실차 0.2~1초
     * 홈 위에 남음) 사라졌다. 홈이 실제로 그려지는 때를 기준으로 분할에 먼저 알리고 하단바를 바로 뗀다.
     */
    private void watchHomeDraw() {
        if (homeDraw != null || web == null) return;
        resumedAt = SystemClock.elapsedRealtime();
        homeDrawAt = 0;
        final android.view.View decor = getWindow().getDecorView();
        homeDraw = new android.view.ViewTreeObserver.OnDrawListener() {
            @Override public void onDraw() {
                if (homeDrawAt != 0 || !activityResumed) return;
                // 미디어·앱스로 바로 갈 때: 막이 이미 화면을 덮으니 분할은 지금 보내고, 하단바만 화면이 준비될 때까지 둔다.
                if (directCovering()) { NavBarService.homeDrawing(); return; }
                homeDrawAt = SystemClock.elapsedRealtime();
                NavBarService.homeDrawing();
                android.view.Choreographer.getInstance().postFrameCallback(homeShown);
            }
        };
        decor.getViewTreeObserver().addOnDrawListener(homeDraw);
        decor.invalidate();
    }

    private final android.view.Choreographer.FrameCallback homeShown = new android.view.Choreographer.FrameCallback() {
        @Override public void doFrame(long nanos) { uiHandler.postDelayed(homeDrawn, HOME_SHOWN_AFTER_DRAW_MS); }
    };

    private void stopHomeDrawWatch() {
        uiHandler.removeCallbacks(homeDrawn);
        android.view.Choreographer.getInstance().removeFrameCallback(homeShown);
        if (homeDraw == null) return;
        android.view.ViewTreeObserver o = getWindow().getDecorView().getViewTreeObserver();
        if (o.isAlive()) o.removeOnDrawListener(homeDraw);
        homeDraw = null;
    }

    /** 막이 떠 있는 동안에는 지도 위 하단바도 그대로 둔다(먼저 떼면 순정 하단바가 잠깐 드러난다). */
    private boolean directCovering() { return directCover != null && directCover.getVisibility() == View.VISIBLE; }

    private void showDirectCover() {
        if (homeSwipe != null) homeSwipe.onSafetyCutoff();
        if (detailCover != null) detailCover.onSafetyCutoff();
        if (directCover == null) return;
        directSeq++;
        directAt = SystemClock.elapsedRealtime();
        directCover.setBackgroundColor(ClimateSheetService.themeDay() ? 0xFFE9EEF5 : 0xFF08080F);
        directCover.setVisibility(View.VISIBLE);
        uiHandler.removeCallbacks(directFallback);
        uiHandler.postDelayed(directFallback, DIRECT_COVER_MAX_MS);
    }

    private void hideDirectCover(String why) {
        uiHandler.removeCallbacks(directFallback);
        if (directCover == null || directCover.getVisibility() != View.VISIBLE) return;
        directCover.setVisibility(View.GONE);
        // 1.0.201: 막을 걷은 화면이 실제로 그려진 다음 하단바·분할을 뗀다. 아직 앞에 오기 전이면 onResume 이 이어서 한다.
        if (activityResumed) { watchHomeDraw(); getWindow().getDecorView().invalidate(); }
        Log.i("K8Home", "direct open shown (" + why + ") " + (SystemClock.elapsedRealtime() - directAt) + "ms page=" + webPage);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        lastHomeIntentAt = SystemClock.elapsedRealtime();
        setIntent(intent);
        applyEmuFakeMap(intent);
        pendingHome = true;
        pendingApps = intent != null && intent.getBooleanExtra(EXTRA_OPEN_APPS, false);
        pendingQuick = intent != null && intent.getBooleanExtra(EXTRA_OPEN_QUICK, false);
        pendingMedia = intent != null && intent.getBooleanExtra(EXTRA_OPEN_MEDIA, false);
        pendingMediaHub = intent != null && intent.getBooleanExtra(EXTRA_OPEN_MEDIA_HUB, false);
        readBridgeTarget(intent);
        pendingSettings = intent != null && intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false);
        pendingMediaSource = intent != null ? intent.getStringExtra(EXTRA_OPEN_MEDIA_SOURCE) : null;
        if (pendingMediaSource == null) pendingMediaSource = "";
        pendingUsbAlbumKey = intent != null ? intent.getStringExtra(EXTRA_OPEN_USB_ALBUM_KEY) : null;
        if (pendingUsbAlbumKey == null) pendingUsbAlbumKey = "";
        pendingUsbAlbumName = intent != null ? intent.getStringExtra(EXTRA_OPEN_USB_ALBUM_NAME) : null;
        if (pendingUsbAlbumName == null) pendingUsbAlbumName = "";
        // 미디어·앱스·설정으로 바로 갈 때: 지난번 홈의 지도가 먼저 비쳐 두 번 넘어가 보였다. 웹이 홈으로 돌아오면 다시 켠다(setMapLiveVisible).
        if ((pendingMedia || pendingMediaHub || pendingMediaBridge || pendingSettings || !pendingUsbAlbumKey.isEmpty() || !pendingUsbAlbumName.isEmpty() || pendingApps
                || pendingQuick) && mapSlot.getVisibility() == View.VISIBLE) {
            mapLiveVisible = false;
            cancelMapFade();
            mapSlot.setAlpha(0f);
            if (web != null && web.getWidth() > 0) mapSlot.setTranslationX(-(web.getWidth() + 200f));
        }
        boolean direct = pendingMedia || pendingMediaHub || pendingMediaBridge || pendingSettings || pendingApps
            || !pendingUsbAlbumKey.isEmpty() || !pendingUsbAlbumName.isEmpty();
        if (direct) dropBootCover("direct");
        if (direct && pageReady && !sHomeResumed && wasStopped && !directTargetShown()) showDirectCover();
        else hideDirectCover("not needed");
        openPendingHome();
    }

    @Override protected void onPause() {
        if (audioProbe != null) { audioProbe.dismiss(); audioProbe = null; }
        SplitExtension.forget(extensionChanged);
        activityResumed = false;
        sHomeResumed = false;
        uiHandler.removeCallbacks(startDeferredHomeServices);
        uiHandler.removeCallbacks(runDeferredResumeSync);
        uiHandler.removeCallbacks(flushDeferredBootPush);
        if (homeSwipe != null) homeSwipe.onPause();
        if (detailCover != null) detailCover.onPause();
        if (bridgeStage != null) bridgeStage.onHostPause();
        hideDirectCover("paused");
        if (bootCovering()) {
            // 켜지는 중 다른 화면이 끼어든 것(안내 창·바로가기): 돌아왔을 때 그리다 만 홈이 보이지 않게 뼈대를 잠깐 남겨 둔다.
            uiHandler.removeCallbacks(bootGiveUp);
            if (bootCover.fading()) dropBootCover("paused");
            else { bootAwayOnce = true; uiHandler.postDelayed(bootAway, BOOT_AWAY_MAX_MS); }
        }
        uiHandler.removeCallbacks(bootShot);
        if (homeBody != null) homeBody.stop();
        Trace.put("홈 화면", "가려짐");
        touchingHome = false;
        uiHandler.removeCallbacks(warmBarWhenIdle);
        uiHandler.removeCallbacks(warmQuickWhenIdle);
        QuickSheetService.closeHomeSheet();
        ClimateSheetService.closeIfShown();
        syncHomeCallBanner();
        CallPopupHost.setHomeWants(false);   // 1.0.101: 홈을 떠나면 순정 수신 팝업을 바로 되돌린다
        stopHomeDrawWatch();
        NavBarService.completeHomeHandoff(0L);
        NavBarService.homeSuppressUntil = 0;
        cancelInFlightStreamJump();
        uiHandler.removeCallbacks(speedTick);
        uiHandler.removeCallbacks(tbtTick);
        uiHandler.removeCallbacks(homeCallBannerTick);
        cancelStreamWidgetRefresh();   // 홈이 가려진 뒤 예약한 위젯 재요청은 보내지 않는다(검수 test98)
        visibleLyricsKey = "";
        uiHandler.removeCallbacks(resumeDeferredSync);
        uiHandler.removeCallbacks(deferredStockProfilePhotos);
        uiHandler.removeCallbacks(mapRevealFallback);
        uiHandler.removeCallbacks(resumeRevealFallback);
        // 떠나기 직전 지도를 스냅샷으로 남겨 돌아올 때 웹 화면과 함께 바로 보이게 한다.
        // 1.0.168/1.0.201/1.0.246: 순정 내비는 onPause 가 끝나야 뜨기 시작하며, 직후 NavBarService 복원 프레임과 겹치지 않게 미룬다.
        uiHandler.removeCallbacks(pauseMapSnap);
        if (mapSlot.getVisibility() == View.VISIBLE && mapLiveVisible && mapSlot.getAlpha() > 0f) {
            if (map2dShown()) uiHandler.postDelayed(pauseMapSnap, 180L);
            else pushMapSnapshot(true);
        }
        setHomeMapActive(false);
        splitFrameReady = false;
        if (splitSlot != null) splitSlot.setAlpha(0f);
        if (splitMapPreview != null) splitMapPreview.setActive(false);
        uiHandler.removeCallbacks(postPauseCleanup);
        uiHandler.postDelayed(postPauseCleanup, 220L);
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        uiHandler.removeCallbacks(pauseMapSnap);
        uiHandler.removeCallbacks(postPauseCleanup);
        SplitExtension.listen(extensionChanged);
        activityResumed = true;
        sHomeResumed = true;
        wasStopped = false;
        deferredResumeRan = false;
        io.github.k8home.bridge.net.CarBridgeService.setDayTone(homeThemeDay);
        if (PopupGuardService.callActive) syncHomeCallBanner();
        if (homeSwipe != null) homeSwipe.onResume();
        if (bridgeStage != null) bridgeStage.onHostResume();
        if (homeBodyActive && homeBody != null) homeBody.start();
        if (olderHome != null) {   // 첫 화면이 뜬 뒤 한가할 때 닫는다
            uiHandler.removeCallbacks(closeOlderHome);
            uiHandler.postDelayed(closeOlderHome, 2500);
        }
        claimMapFixes();
        uiHandler.removeCallbacks(bootAway);
        if (!bootCovering()) scheduleBootShot();
        else if (bootAwayOnce) uiHandler.postDelayed(bootGiveUp, BOOT_READY_MAX_MS);
        Trace.put("홈 화면", "보임");
        syncOnReturn = pageReady;
        if (pageReady) {
            if (barWarmupAfter == 0) barWarmupAfter = SystemClock.uptimeMillis();
            scheduleBarWarmup();
            uiHandler.removeCallbacks(warmQuickWhenIdle);
            uiHandler.postDelayed(warmQuickWhenIdle, 4000L);
        }
        uiHandler.removeCallbacks(tbtTick);
        uiHandler.postDelayed(tbtTick, syncOnReturn ? 600 : 1200);
        // 통화 중이면 배너를 첫 프레임에 바로 보이고, 평시엔 첫 프레임 뒤로 미룬다.
        if (PopupGuardService.isCallActiveRecent(this, 2000L)) syncHomeCallBanner();
        // 하단바 "목적지 검색" → 순정 통합 검색에서 순정 "<" 를 누르면 순정은 바로가기를 연 앱(테마 홈)으로 돌아온다.
        // 홈 키(홈 인텐트, onNewIntent)로 온 게 아니면 지도로 되돌린다(사용자 요청 2026-12-01). 순정 ⌂ 는 홈 인텐트라 그대로 홈.
        // onNewIntent 는 onResume 전에 오므로 여기서 본다.
        boolean reopenedMapFromSearch = false;
        long searchAt = NavBarService.searchOpenedAt;
        if (searchAt != 0) {
            NavBarService.searchOpenedAt = 0;
            long nowResume = SystemClock.elapsedRealtime();
            if (nowResume - searchAt < 10 * 60 * 1000L && nowResume - lastHomeIntentAt > 1500) {
                Log.i("K8Home", "back from stock search: reopen map");
                openNavigation(true);
                reopenedMapFromSearch = true;
            }
        }
        // 1.0.10: 하단바 ≡ → 순정 내비 메뉴에서 "<"(뒤로)로 나오면 순정은 테마 홈으로 돌아온다 → 검색과 같이 지도로 되돌린다.
        long menuAt = NavBarService.naviMenuOpenedAt;
        if (menuAt != 0) {
            NavBarService.naviMenuOpenedAt = 0;
            long nowResume = SystemClock.elapsedRealtime();
            if (!reopenedMapFromSearch && nowResume - menuAt < 10 * 60 * 1000L && nowResume - lastHomeIntentAt > 1500) {
                Log.i("K8Home", "back from stock navi menu: reopen map");
                openNavigation(true);
                reopenedMapFromSearch = true;
            }
        }
        boolean waitingHandoffDraw = false;
        if (!reopenedMapFromSearch) {
            NavBarService.homeSuppressUntil = Math.max(NavBarService.homeSuppressUntil, SystemClock.elapsedRealtime() + 1000);
            if (NavBarService.prepareHomeHandoff()) {
                watchHomeDraw();
                waitingHandoffDraw = true;
            } else if (!NavBarService.isInStandby()) {
                stopService(new Intent(this, NavBarService.class));
            }
        }
        // 1.0.206/1.0.246/1.0.248/1.0.250: 비시각 순정 서비스·상태 동기화는 첫 홈 프레임 출력(homeDrawn) 또는
        // 콜드 부팅 덮개 해제(revealBoot) 직후 실행해 부팅 초기 WebView·2D 지도·첫 캡처와의 CPU/GC 경합을 없앤다.
        boolean coldBooting = !waitingHandoffDraw && bootCovering() && !pageReady;
        uiHandler.removeCallbacks(runDeferredResumeSync);
        uiHandler.postDelayed(runDeferredResumeSync, waitingHandoffDraw ? 1250L : coldBooting ? 6500L : 80L);
        uiHandler.removeCallbacks(startDeferredHomeServices);
        uiHandler.postDelayed(startDeferredHomeServices, waitingHandoffDraw ? 1320L : coldBooting ? 7000L : 120L);
        // 홈 복귀 직후 설정·저장장소 동기화를 실행해 전환 프레임 끊김을 막는다.
        uiHandler.removeCallbacks(resumeDeferredSync);
        uiHandler.postDelayed(resumeDeferredSync, coldBooting ? 6800L : syncOnReturn ? 420 : 1400);
        setHomeMapActive(hasWindowFocus() && mapSlot.getVisibility() == View.VISIBLE && splitMapPreview == null);
        if (splitMapPreview != null) {
            splitMapPreview.setActive(hasWindowFocus() && splitSlot.getVisibility() == View.VISIBLE);
        }
        if (resumeAnimArmed) {
            uiHandler.removeCallbacks(resumeRevealFallback);
            uiHandler.postDelayed(resumeRevealFallback, RESUME_REVEAL_FALLBACK_MS);
        }
        if (mapRevealWait) {   // 웹이 그렸다는 알림이 안 와도 지도가 계속 숨지 않게
            uiHandler.removeCallbacks(mapRevealFallback);
            uiHandler.postDelayed(mapRevealFallback, MAP_REVEAL_FALLBACK_MS);
        }
        uiHandler.removeCallbacks(rendererWatch);
        rendererPingAt = 0;   // 가려져 있던 동안 보낸 질문은 세지 않는다
        uiHandler.postDelayed(rendererWatch, 5300L);
    }

    // 차(2026-11-27 21:37): 다른 앱에 갔다 돌아온 뒤 화면(웹뷰 렌더러)이 멈추고 다른 화면을 다녀와도 안 풀려 헤드유닛을 껐다 켜야 했다.
    // 자바 쪽은 살아 있으므로 몇 초마다 페이지에 아주 작은 식을 보내 답이 오는지 보고, 오래 답이 없으면 테마를 다시 띄운다.
    private static final long RENDERER_PING_MS = 6000, RENDERER_STUCK_MS = 12000;
    private long rendererPingAt;   // 0 = 보낸 질문에 답이 왔음
    private final Runnable rendererWatch = new Runnable() {
        @Override public void run() {
            if (!activityResumed || isFinishing() || isDestroyed()) return;
            long now = SystemClock.elapsedRealtime();
            if (pageReady && rendererPingAt > 0 && now - rendererPingAt > RENDERER_STUCK_MS) {
                Log.w("K8Home", "page renderer stuck " + (now - rendererPingAt) + "ms: restarting theme");
                restartTheme();
                return;
            }
            if (pageReady && rendererPingAt == 0) {
                rendererPingAt = now;
                web.evaluateJavascript("1", new android.webkit.ValueCallback<String>() {
                    @Override public void onReceiveValue(String ignored) { rendererPingAt = 0; }
                });
            }
            uiHandler.postDelayed(this, RENDERER_PING_MS);
        }
    };

    /** 같은 프로세스 안의 렌더러는 프로세스를 새로 띄워야만 풀린다: 1초 뒤 테마를 다시 열도록 걸고 프로세스를 끝낸다. */
    private void restartTheme() {
        Intent again = new Intent(this, com.android.launcher3.view.Launcher.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        android.app.PendingIntent pending = android.app.PendingIntent.getActivity(this, 7, again,
            android.app.PendingIntent.FLAG_CANCEL_CURRENT);
        ((android.app.AlarmManager) getSystemService(ALARM_SERVICE))
            .set(android.app.AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + 1000, pending);
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("memo-export-id", memos.exportId());
    }

    private static volatile boolean wasStopped;   // 살아 있는 테마가 다른 앱에 가려져 있음

    @Override protected void onStop() {
        wasStopped = true;
        uiHandler.removeCallbacks(startDeferredHomeServices);
        uiHandler.removeCallbacks(runDeferredResumeSync);
        uiHandler.removeCallbacks(flushDeferredBootPush);
        deferredStartRan = false;
        deferredResumeRan = false;
        getSharedPreferences("projection", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(projectionListener);
        try { unregisterReceiver(mediaReceiver); } catch (IllegalArgumentException ignored) { }
        io.github.k8home.bridge.net.CarBridgeService.removeWifiAudioListener(wifiAudioListener);
        route.stop(routeListener);
        phone.stop();
        climate.unsubscribe(climateListener);
        hybrid.stop();
        weather.stop();
        vehicle.stop();
        if (quickControl != null) quickControl.stop();
        transport.close();
        syncPhone();
        stoppedAtWall = System.currentTimeMillis();
        // 1.0.206: 순수 네이티브 2D 지도는 외부 Surface 재연결이 필요 없으므로 일반 홈 복귀 때 첫 프레임부터 즉시 보인다.
        // (바로가기 진입은 onNewIntent 에서 즉시 숨김, 순정 3D 지도만 기존 mapRevealWait 유지.)
        uiHandler.removeCallbacks(mapRevealFallback);
        uiHandler.removeCallbacks(resumeRevealFallback);
        uiHandler.removeCallbacks(bootMediaRetry);
        bootMediaRetryStep = -1;
        cancelMapFade();
        if (!map2dShown()) {
            mapRevealWait = true;
            mapSlot.setAlpha(0f);
            syncMapFrame();
        } else {
            mapRevealWait = false;
        }
        cancelResumeAnim();
        // 1.0.179 (이슈 #32 홈 복귀 배경 비침·버벅임/딜레이 수정):
        // 기존 web.setAlpha(0.01f) + 10px 슬라이드(340ms+480ms 폴백)는 홈 복귀 중 반투명 WebView 뒤로 배경이 비치고
        // Android 4.4 1920x720 전체 WebView 알파 합성으로 딜레이·버벅임을 유발했다. 불투명(1f)·원위치(0f)를 유지한다.
        resumeAnimArmed = false;
        if (web != null) {
            web.setAlpha(1f);
            web.setTranslationY(0f);
        }
        // 곡 정보·표지는 비우지 않는다: 돌아오면 onStart 의 StockMedia.REQUEST 로 순정이 지금 곡을 다시 보낸다.
        // 전엔 비웠다가 같은 곡을 다시 받아 홈 전체를 다시 그려 내비에서 돌아올 때 멈칫했다(2026-11-27 차 측정).
        super.onStop();
    }

    private static int homeEnterAnimId = -1, homeExitAnimId = -1;

    /** 외부 앱(내비·순정 화면·즐겨찾기)에서 테마 홈으로 돌아올 때의 부드러운 GPU 창 전환 옵션(API 19). */
    static Bundle homeTransitionOptions(Context context) {
        if (context == null) return null;
        try {
            if (homeEnterAnimId < 0) {
                String pkg = context.getPackageName();
                homeEnterAnimId = context.getResources().getIdentifier("k8_home_enter", "anim", pkg);
                homeExitAnimId = context.getResources().getIdentifier("k8_home_exit", "anim", pkg);
            }
            if (homeEnterAnimId != 0 && homeExitAnimId != 0) {
                return android.app.ActivityOptions.makeCustomAnimation(context, homeEnterAnimId, homeExitAnimId).toBundle();
            }
        } catch (RuntimeException ignored) { }
        return null;
    }

    private static int directEnterAnimId = -1, directExitAnimId = -1;

    /** 1.0.194: 미디어·설정으로 바로 들어갈 때의 전환. 테마가 다른 화면을 들고 가려져 있으면 준비되는 동안 이전 앱을 계속 보여 준다. */
    static Bundle directTransitionOptions(Context context, boolean settings) {
        String page = webPage;
        boolean same = settings ? "settings".equals(page)
            : "mediahub".equals(page) || "music".equals(page) || "radio".equals(page) || "nature".equals(page);
        if (context == null || !wasStopped || same) return homeTransitionOptions(context);
        try {
            if (directEnterAnimId < 0) {
                String pkg = context.getPackageName();
                directEnterAnimId = context.getResources().getIdentifier("k8_direct_enter", "anim", pkg);
                directExitAnimId = context.getResources().getIdentifier("k8_direct_exit", "anim", pkg);
            }
            if (directEnterAnimId != 0 && directExitAnimId != 0) {
                return android.app.ActivityOptions.makeCustomAnimation(context, directEnterAnimId, directExitAnimId).toBundle();
            }
        } catch (RuntimeException ignored) { }
        return homeTransitionOptions(context);
    }

    private static String javascriptString(String value) {
        return WebJs.quote(value);
    }

    private void syncMedia() {
        io.github.k8home.bridge.net.CarBridgeService.WifiAudioMedia wa =
            io.github.k8home.bridge.net.CarBridgeService.currentWifiAudio();
        showingWifiAudio = (wa != null);
        if (wa != null) {
            if (!pageReady) return;
            String js = "window.K8Home.mediaChanged(" + javascriptString(wa.title) + ","
                + javascriptString(wa.artist) + "," + wa.playing + ","
                + wa.posMs + "," + wa.durMs + ",'bridge'," + javascriptString(wa.appLabel) + ")";
            evalJs(js);
            return;
        }
        SplitMediaBridge.updateMedia(media);
        if (!pageReady) return;
        Trace.media("홈 곡", media);
        StringBuilder js = new StringBuilder();
        js.append("window.K8Home.mediaChanged(").append(javascriptString(media.title)).append(",")
            .append(javascriptString(media.artist)).append(",").append(media.playing).append(",")
            .append(media.position).append(",").append(media.duration).append(",")
            .append(javascriptString(media.source)).append(",").append(javascriptString(media.settings)).append(")");
        if ("usb".equals(media.source)) {
            UsbMusicClient uc = UsbMusicClient.get(this);
            js.append(";window.K8Home.usbStateChanged && window.K8Home.usbStateChanged(")
                .append(javascriptString(media.usbAlbum)).append(",").append(media.usbAlbumId).append(",")
                .append(media.sheetShuffle()).append(",").append(media.sheetRepeat()).append(",")
                .append(uc.lastTrackIndex()).append(",").append(uc.lastTrackTotal()).append(",")
                .append(javascriptString(uc.lastListType())).append(",").append(javascriptString(uc.lastListName())).append(")");
        } else if (!media.title.isEmpty() && !media.placeholderTitle) {
            String tKey = media.source + "\n" + media.title + "\n" + media.artist;
            if (tKey.equals(lastAlbumResultKey) && !lastAlbumResultValue.isEmpty()) {
                js.append(";window.K8Home.mediaAlbumChanged && window.K8Home.mediaAlbumChanged(")
                    .append(javascriptString(media.source)).append(",")
                    .append(javascriptString(media.title)).append(",")
                    .append(javascriptString(media.artist)).append(",")
                    .append(javascriptString(lastAlbumResultValue)).append(")");
            }
        }
        evalJs(js.toString());
    }

    /** 비-USB 곡의 앨범명을 오프라인 로컬 가사 캐시 및 멜론·지니 순정 DB에서 비동기 조회해 홈·분할창에 전달한다. */
    private void scheduleTrackAlbumLookup(final String src, final String title, final String artist, final long durationMs) {
        if (!"bt".equals(src) && !"melon".equals(src) && !"genie".equals(src)
                && !"aa".equals(src) && !"carplay".equals(src)) return;
        final String trackKey = src + "\n" + title + "\n" + artist;
        if (trackKey.equals(lastAlbumLookupKey)) return;
        lastAlbumLookupKey = trackKey;
        final int userType = vehicle == null ? 0 : vehicle.snapshot().optInt("userType", 0);
        final int seconds = durationMs > 0 ? (int) (durationMs / 1000) : 0;
        mediaWork.submit("album-peek", new Runnable() {
            @Override public void run() {
                String album = "";
                if (StockMedia.isStreaming(src)) {
                    album = StockPlaylist.lookupStreamingAlbumSync(src, userType, title, artist);
                }
                if (album.isEmpty() && lyrics != null) {
                    album = lyrics.peekCachedAlbum(title + "\n" + artist, title, artist, seconds);
                }
                if (album.isEmpty()) return;
                final String found = album;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (!src.equals(media.source) || !title.equals(media.title) || !artist.equals(media.artist)) return;
                        lastAlbumResultKey = trackKey;
                        lastAlbumResultValue = found;
                        if (pageReady && web != null) {
                            web.evaluateJavascript("window.K8Home && window.K8Home.mediaAlbumChanged && window.K8Home.mediaAlbumChanged("
                                + javascriptString(src) + "," + javascriptString(title) + ","
                                + javascriptString(artist) + "," + javascriptString(found) + ")", null);
                        }
                    }
                });
            }
        });
    }

    private void syncRoute() {
        if (!pageReady || route == null) return;
        StockRoute.Snapshot data = route.snapshot();
        if (data.night >= 0 && data.night != lastRouteNight) {
            lastRouteNight = data.night;
            if (stockMapPreview != null) stockMapPreview.scheduleProbe(600L);
        }
        if (data.active && data.remaining.isEmpty() && data.arrival.isEmpty()) route.refresh();   // 남은 시간 다시 묻기
        evalJs("window.K8Home.routeChanged(" + data.known + "," + data.active + ","
            + javascriptString(data.destination) + "," + javascriptString(data.address) + ","
            + javascriptString(data.distance) + "," + javascriptString(data.remaining) + ","
            + javascriptString(data.arrival) + "," + javascriptString(data.road) + ","
            + javascriptString(naviStatus(data)) + ")");
    }

    /**
     * DMB 등으로 나갔다 돌아오면 onStop 동안 MODE_CHANGED 방송을 놓친다.
     * UI 스레드를 막지 않고 워커에서 실시간 ModeManager 모드를 확인해 media.source 불일치를 즉시 맞춘다.
     */
    private void syncLiveAudioModeAsync() {
        final Context app = getApplicationContext();
        MediaWork.HANDLER.post(new Runnable() {
            @Override public void run() {
                final int curMode = StockRadio.currentMode(app);
                if (curMode < 0) return;
                StockMedia.syncModeOwnerFromMode(curMode);
                final String[] mapped = StockMedia.modeSource(curMode);
                if (mapped == null) return;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (!mapped[0].equals(media.source)) {
                            Bundle extras = new Bundle();
                            extras.putInt(StockMedia.MODE_TYPE, curMode);
                            StockMedia next = media.update(StockMedia.MODE_CHANGED, extras);
                            if (next != media) {
                                transport.close();
                                media = next;
                                UsbMusicClient.get(HomeActivity.this).setClientActive("home", activityResumed, "usb".equals(media.source));
                                if (coverArt != null) coverArt.update(media, 0);
                                syncMedia();
                                MediaWork.HANDLER.post(new Runnable() {
                                    @Override public void run() {
                                        try { app.sendBroadcast(new Intent(StockMedia.REQUEST)); } catch (RuntimeException ignored) { }
                                    }
                                });
                            }
                        }
                    }
                });
            }
        });
    }

    private void syncVehicle() {
        if (vehicle == null) return;
        // Before any media widget broadcast arrives, start from the stock current audio mode.
        if (media.source.isEmpty()) {
            int mode = vehicle.snapshot().optInt("audioMode", -1);
            // onResume에서 이미 오디오 작업 스레드가 조회 중이다. 화면에서 재조회하지 않는다.
            if (mode > 0) {
                android.os.Bundle extras = new android.os.Bundle();
                extras.putInt("com.hkmc.mode.EXTRA_MODE_TYPE", mode);
                StockMedia next = media.update("com.hkmc.intent.action.MODE_CHANGED", extras);
                if (next != media) {
                    media = next;
                    UsbMusicClient.get(HomeActivity.this).setClientActive("home", activityResumed, "usb".equals(media.source));
                    if (coverArt != null) {
                        coverArt.update(media, 0);
                    }
                    syncMedia();
                }
            }
        }
        if (!pageReady) return;
        evalJs("window.K8Home.vehicleChanged && window.K8Home.vehicleChanged("
            + javascriptString(vehicle.snapshot().toString()) + ")");
    }

    private void syncWeather() {
        if (!pageReady || weather == null) return;
        web.evaluateJavascript("window.K8Home.weatherChanged && window.K8Home.weatherChanged("
            + javascriptString(weather.snapshot().toString()) + ")", null);
    }

    private void syncHybrid() {
        if (!pageReady || hybrid == null) return;
        web.evaluateJavascript("window.K8Home.hybridChanged && window.K8Home.hybridChanged("
            + javascriptString(hybrid.snapshot().toString()) + ")", null);
        if (homeBodyActive) syncHomeBody();
    }

    /** 1.0.179 (이슈 #29): 8인치·12.3인치 차량 상태 화면용 TPMS 공기압·도어·EV 배터리 스냅샷 전달. */
    private void syncHomeBody() {
        if (!pageReady || !homeBodyActive || homeBody == null) return;
        JSONObject o = homeBody.snapshot();
        try {
            JSONObject copy = new JSONObject(o.toString());
            if (hybrid != null) copy.put("hy", hybrid.snapshot());
            String json = copy.toString();
            if (json.equals(lastHomeBodyJson)) return;
            lastHomeBodyJson = json;
            web.evaluateJavascript("window.K8Home && window.K8Home.bodyChanged && window.K8Home.bodyChanged("
                + javascriptString(json) + ")", null);
        } catch (Exception ignored) { }
    }

    private void syncClimate() {
        if (!pageReady || climate == null) return;
        web.evaluateJavascript("window.K8Home.climateChanged("
            + javascriptString(climate.latest().toClimateJson().toString()) + ")", null);
    }

    private void syncQuickControl(JSONObject state) {
        if (!pageReady || isDestroyed() || state == null) return;
        web.evaluateJavascript("window.K8Home && window.K8Home.quickControlChanged && window.K8Home.quickControlChanged("
            + javascriptString(state.toString()) + ")", null);
    }

    private void handleQuickControlFallback(String feature, String reason) {
        if (isFinishing() || isDestroyed() || feature == null) return;
        if (reason != null && !reason.isEmpty()) toast(reason);
        if ("displayOff".equals(feature)) {
            if (pageReady) web.evaluateJavascript("window.K8Home && window.K8Home.showPage && window.K8Home.showPage('standby')", null);
        } else if ("display".equals(feature) || "brightness".equals(feature)) {
            if (!openActivity(StockApps.DISPLAY)) openSettingsPanel(Settings.ACTION_DISPLAY_SETTINGS, "화면 밝기");
        } else if ("sound".equals(feature)) {
            if (!openActivity(StockApps.SOUND)) openSettingsPanel(Settings.ACTION_SOUND_SETTINGS, "사운드");
        } else if ("naviMute".equals(feature)) {
            if (!open(StockNavigation.MAP) && !openActivity(StockApps.SOUND)) {
                openSettingsPanel(Settings.ACTION_SOUND_SETTINGS, "내비게이션 안내 음성");
            }
        } else if ("voiceMemo".equals(feature)) {
            // 1.0.9: 테마 음성 메모 화면 삭제 → 순정 앱만(못 열면 안내).
            if (!open(StockApps.VOICE_MEMO) && !openActivity(StockApps.VOICE_MEMO) && !openPackage("com.daudio.app.voicememo")) {
                toast("순정 음성 메모를 열 수 없습니다.");
            }
        } else if ("rearSleep".equals(feature)) {
            if (!open(StockApps.REAR_CARE) && !openActivity(StockApps.REAR_CARE)) {
                openActivity(StockApps.SOUND);
            }
        } else if ("wifi".equals(feature)) {
            openWifiSettings();
        }
    }

    private static String naviStatus(StockRoute.Snapshot data) {
        JSONObject status = new JSONObject();
        try {
            if (!data.dayNight.isEmpty()) status.put("dayNight", data.dayNight);
            status.put("night", data.night);   // 1 야간, 0 주간, -1 모름(하단바 색)
            if (!data.mute.isEmpty()) status.put("mute", data.mute);
            if (!data.mapVersion.isEmpty()) status.put("mapVersion", data.mapVersion);
            if (!data.appVersion.isEmpty()) status.put("appVersion", data.appVersion);
        } catch (JSONException ignored) { }
        return status.toString();
    }

    private int coverSyncSeq;
    private final Runnable syncCoverRun = new Runnable() {
        @Override public void run() {
            if (!pageReady || isDestroyed() || web == null) return;
            final int seq = ++coverSyncSeq;
            io.github.k8home.bridge.net.CarBridgeService.WifiAudioMedia wa =
                io.github.k8home.bridge.net.CarBridgeService.currentWifiAudio();
            if (wa != null) {
                String url = (wa.artBytes != null && wa.artBytes.length > 0)
                    ? CoverWork.registerCoverBytes("wifi:" + wa.artHash, wa.artBytes) : "";
                web.evaluateJavascript("window.K8Home.coverArtChanged("
                    + javascriptString(url) + ",false);window.K8Home.coverSearching(false)", null);
                return;
            }
            final String rawImg = coverImage == null ? "" : coverImage;
            final boolean isRadio = StationArt.isRadio(media.source);
            final boolean searching = coverSearching;
            if (rawImg.isEmpty() && "dmb".equals(media.source) && !media.title.isEmpty() && radio != null) {
                final String dmbUrl;
                synchronized (radio) { dmbUrl = radio.dmbLogo(media.title); }
                if (!dmbUrl.isEmpty()) {
                    web.evaluateJavascript("window.K8Home.coverArtChanged("
                        + javascriptString(dmbUrl) + ",false);window.K8Home.coverSearching(false)", null);
                    return;
                }
            }
            CoverWork.resolveCoverUrlAsync(rawImg, new CoverWork.UrlCallback() {
                @Override public void ready(String url) {
                    if (seq != coverSyncSeq || !pageReady || isDestroyed() || web == null) return;
                    web.evaluateJavascript("window.K8Home.coverArtChanged("
                        + javascriptString(url) + "," + isRadio + ");window.K8Home.coverSearching(" + searching + ")", null);
                }
            });
        }
    };

    private void syncCover() {
        SplitMediaBridge.updateCover(media, coverImage);
        Trace.put("홈 표지", coverImage == null || coverImage.isEmpty() ? (coverSearching ? "찾는 중" : "없음") : "있음 " + coverImage.length());
        if (!pageReady) return;
        uiHandler.removeCallbacks(syncCoverRun);
        // 1.0.176: 빈 표지→새 표지가 10~30ms 간격으로 연달아 올 때 중간 지움·재디코딩을 합친다.
        uiHandler.postDelayed(syncCoverRun, (coverImage == null || coverImage.isEmpty()) ? 40L : 24L);
    }

    /**
     * 1.0.22: 테마 분할 칸 켬/끔을 순정 분할의 사용자 상태(isSSUserOn, 내비 분할과 같은 값)와 맞춘다(ccNC 처럼).
     * 실차 로그(12-08): 사용자 분할이 켜져 있어도 테마(Launcher) 위에는 순정 분할 칸을 그리지 않는다(isShowedRightUI=false).
     */
    private void syncStockSplit() {
        Handler worker = controlsWorker();
        if (worker == null) return;
        worker.post(new Runnable() {
            @Override public void run() { pushStockSplit(readStockSplit()); }
        });
    }

    private void setStockSplit(final boolean on) {
        Handler worker = controlsWorker();
        if (worker == null) return;
        worker.post(new Runnable() {
            @Override public void run() {
                Object mgr = MediaKeys.splitScreenManager(HomeActivity.this);
                if (mgr == null) return;
                Boolean before = readStockSplit();
                if (before != null && before == on) return;
                try {
                    Object ok = mgr.getClass().getMethod("requestSplitScreenOn", boolean.class, boolean.class)
                        .invoke(mgr, on, true);
                    Log.i("K8Home", "theme split -> stock " + on + " ok=" + ok);
                } catch (Exception | LinkageError failure) {
                    Log.w("K8Home", "stock split request failed: " + failure);
                }
                pushStockSplit(readStockSplit());
            }
        });
    }

    private Boolean readStockSplit() {
        Object mgr = MediaKeys.splitScreenManager(this);
        if (mgr == null) return null;
        try {
            Object value = mgr.getClass().getMethod("isSSUserOn").invoke(mgr);
            return value instanceof Boolean ? (Boolean) value : null;
        } catch (Exception | LinkageError failure) {
            Log.w("K8Home", "stock split read failed: " + failure);
            return null;
        }
    }

    private void pushStockSplit(final Boolean on) {
        if (on == null) return;
        NavBarService.noteUserSplit(on);
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (!pageReady || isDestroyed() || web == null) return;
                web.evaluateJavascript("window.K8Home && window.K8Home.stockSplitChanged && window.K8Home.stockSplitChanged("
                    + on + ")", null);
            }
        });
    }

    private synchronized Handler controlsWorker() {
        if (controlsWorker == null && !isDestroyed()) {
            controlsThread = new android.os.HandlerThread("k8home-controls");
            controlsThread.start();
            controlsWorker = new Handler(controlsThread.getLooper());
        }
        return controlsWorker;
    }

    private void syncControls() {
        syncControls(120);
    }

    private void syncControlsNow() {
        syncControls(0);
    }

    private void syncControls(long delayMs) {
        if (!pageReady || isDestroyed()) return;
        Handler w = controlsWorker();
        if (w == null) return;
        w.removeCallbacks(syncControlsTask);
        if (delayMs <= 0) w.post(syncControlsTask);
        else w.postDelayed(syncControlsTask, delayMs);
    }

    /** 블루투스 Binder IPC(getBondedDevices/getConnectedDevices)를 UI 스레드 밖에서 읽고 바뀐 값만 WebView에 넘긴다. */
    private void runControlsSyncOffUi() {
        if (!pageReady || isDestroyed()) return;
        AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        BluetoothAdapter bluetooth = BluetoothAdapter.getDefaultAdapter();
        Boolean bluetoothEnabled = null;
        JSONArray names = null;
        try {
            if (bluetooth != null) {
                bluetoothEnabled = bluetooth.isEnabled();
                if (bluetoothEnabled) {
                    List<String> paired = new ArrayList<>();
                    for (BluetoothDevice device : bluetooth.getBondedDevices()) {
                        String name = StockMedia.text(device.getName());
                        paired.add(name.isEmpty() ? "이름 없는 기기" : name);
                    }
                    Collections.sort(paired);
                    names = new JSONArray(paired);
                }
            }
        } catch (SecurityException ignored) { }
        final String controlsScript = "window.K8Home.controlsChanged("
            + (audio == null ? "null" : String.valueOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC)))
            + "," + (audio == null ? 0 : audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
            + "," + bluetoothEnabled + ")";
        String deviceNames = String.valueOf(names).replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
        final String pairedScript = "window.K8Home.pairedDevicesChanged(" + deviceNames + ")";
        final String phoneScript = buildPhoneScript();
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (!pageReady || isDestroyed()) return;
                if (!controlsScript.equals(lastControlsScript)) {
                    lastControlsScript = controlsScript;
                    web.evaluateJavascript(controlsScript, null);
                }
                if (!pairedScript.equals(lastPairedScript)) {
                    lastPairedScript = pairedScript;
                    web.evaluateJavascript(pairedScript, null);
                }
                if (!phoneScript.equals(lastPhoneScript)) {
                    lastPhoneScript = phoneScript;
                    web.evaluateJavascript(phoneScript, null);
                }
            }
        });
    }

    /**
     * 1.0.101: 받기(answer=true)·거절/끊기. 순정 수신 팝업이 숨겨져 있으면 HMG 훅이 그 팝업 단추를 대신 누르고,
     * 아니면(통화 중 끊기·훅 없음) 블루투스 명령, 그것도 안 되면 순정 전화 앱을 연다.
     */
    private void homeCallAction(final boolean answer) {
        if (CallPopupHost.request(answer ? 1 : 2)) return;
        MediaWork.HANDLER.post(new Runnable() {
            @Override public void run() {
                boolean ok = answer ? PopupGuardService.answerCall() : PopupGuardService.rejectOrHangupCall();
                if (!ok) uiHandler.post(new Runnable() {
                    @Override public void run() { open(StockApps.PHONE); }
                });
            }
        });
    }

    /**
     * 1.0.101: 홈이 앞에 있고 홈 배너를 보여 줄 수 있을 때만 순정 수신 팝업을 숨기게 한다.
     * 홈을 떠나거나 배너를 ✕로 닫으면 숨김을 풀어 순정 팝업(또는 내비 분할 칸 전화 카드)이 원래대로 나온다.
     */
    private void syncHomePopupHide() {
        boolean dismissed = PopupGuardService.callActive && PopupGuardService.callSessionSeq == dismissedHomeCallSeq;
        CallPopupHost.setHomeWants(CallBannerView.ENABLED && activityResumed && !isFinishing() && !isDestroyed()
            && !dismissed && !StockRadio.rearViewOn(this));
    }

    private void syncHomeCallBanner() {
        if (homeCallBanner == null) return;
        syncHomePopupHide();
        boolean show = CallBannerView.ENABLED && activityResumed && !isFinishing() && !isDestroyed()
            && CallPopupHost.hookLive()   // 1.0.102: HMG 없으면 순정 팝업이 뜨므로 배너 안 띄움
            && PopupGuardService.callActive
            && PopupGuardService.callSessionSeq != dismissedHomeCallSeq
            && !StockRadio.rearViewOn(this);
        uiHandler.removeCallbacks(homeCallBannerTick);
        if (!show) {
            homeCallBanner.setVisibility(View.GONE);
            if (homeSwipe != null) homeSwipe.onCallBannerChanged();
            return;
        }
        homeCallBanner.setNight(!homeThemeDay);
        homeCallBanner.updateText();
        if (homeCallBanner.getVisibility() != View.VISIBLE) {
            // 1.0.256: 홈에서 퀵시트·공조시트(TYPE_SYSTEM_ERROR)가 열린 채 전화가 오면 받기·거절 배너가 가려지므로 즉시 닫는다.
            QuickSheetService.closeHomeSheet();
            ClimateSheetService.closeIfShown();
        }
        dropBootCover("call");      // 켜지는 중 전화: 뼈대가 통화 배너를 가리지 않게
        homeCallBanner.setVisibility(View.VISIBLE);
        if (homeSwipe != null) homeSwipe.onCallBannerChanged();
        if (PopupGuardService.callStartedAt > 0L) {
            uiHandler.postDelayed(homeCallBannerTick, 1000L);
        }
    }

    private String buildPhoneScript() {
        // 감시 서비스가 켜져 있으면 그 값만 쓴다. 끝난 통화가 StockPhone 의 옛 값으로 되살아나지 않게.
        boolean guardActive = PopupGuardService.isRunning() || PopupGuardService.callActive;
        String callState = guardActive ? PopupGuardService.callStateLabel : phone.callState();
        String caller = guardActive ? PopupGuardService.callCaller : phone.caller();
        String callSource = guardActive ? PopupGuardService.callSource : phone.callSource();
        return "window.K8Home.phoneChanged(" + javascriptString(phone.callDevices().toString())
            + "," + javascriptString(phone.audioDevices().toString()) + "," + javascriptString(callState)
            + "," + javascriptString(caller) + "," + javascriptString(callSource) + ")";
    }

    private void syncPhone() {
        if (!pageReady || isDestroyed()) return;
        Handler w = controlsWorker();
        if (w == null) return;
        w.post(new Runnable() {
            @Override public void run() {
                if (!pageReady || isDestroyed()) return;
                final String phoneScript = buildPhoneScript();
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (!pageReady || isDestroyed()) return;
                        if (!phoneScript.equals(lastPhoneScript)) {
                            lastPhoneScript = phoneScript;
                            web.evaluateJavascript(phoneScript, null);
                        }
                    }
                });
            }
        });
    }

    // 패키지 정보와 키보드 목록 조회는 화면 스레드를 막지 않는다.
    // 차량 설정 조회가 먼저 끝나도 같은 안드로이드 설정을 다시 읽지 않는다.
    private String androidSettingsJson;
    private final Runnable readAndroidSettings = new Runnable() {
        @Override public void run() {
            final String value = HeadUnitInfo.androidSettings(getApplicationContext()).toString();
            uiHandler.post(new Runnable() {
                @Override public void run() {
                    if (isDestroyed() || isFinishing()) return;
                    androidSettingsJson = value;
                    pushSystemSettings();
                }
            });
        }
    };

    private void syncSystemSettings() {
        if (!pageReady) return;
        Handler worker = controlsWorker();
        if (worker == null) return;
        worker.removeCallbacks(readAndroidSettings);
        worker.post(readAndroidSettings);
    }

    private void pushSystemSettings() {
        if (!pageReady || androidSettingsJson == null) return;
        String script = "window.K8Home.systemSettingsChanged("
            + javascriptString(androidSettingsJson) + ","
            + javascriptString(vehicleSettings.toString()) + ")";
        if (script.equals(lastSystemSettingsScript)) return;
        lastSystemSettingsScript = script;
        web.evaluateJavascript(script, null);
    }

    private void refreshVehicleSettings() {
        if (readingVehicleSettings) return;
        readingVehicleSettings = true;
        new Thread(new Runnable() {
            @Override public void run() {
                final JSONObject settings = HeadUnitInfo.savedVehicleSettings(HomeActivity.this);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        readingVehicleSettings = false;
                        if (isDestroyed()) return;
                        vehicleSettings = settings;
                        pushSystemSettings();
                    }
                });
            }
        }, "K8HomeVehicleSettings").start();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (stockMapPreview != null) setHomeMapActive(hasFocus && activityResumed
            && mapSlot.getVisibility() == View.VISIBLE && splitMapPreview == null);
        if (splitMapPreview != null) splitMapPreview.setActive(hasFocus && activityResumed
            && splitSlot.getVisibility() == View.VISIBLE);
        if (!hasFocus) touchingHome = false;
        if (homeSwipe != null) homeSwipe.onWindowFocusChanged(hasFocus);
        if (detailCover != null) detailCover.onWindowFocusChanged(hasFocus);
        scheduleBarWarmup();
        if (hasFocus) syncControls();
    }

    private void adjustVolume(String action) {
        AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (audio == null) { toast("미디어 음량을 사용할 수 없습니다."); return; }
        try {
            if ("volume-mute".equals(action)) {
                int current = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
                if (current > 0) {
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
                    unmutedVolume = current;
                } else {
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.max(1, unmutedVolume), 0);
                    unmutedVolume = -1;
                }
            } else {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    "volume-up".equals(action) ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, 0);
            }
        } catch (SecurityException ignored) {
            toast("이 기기에서 미디어 음량을 변경할 수 없습니다.");
        }
        syncControlsNow();
    }

    /**
     * Sends a short link, not the photo: each saved photo is ~0.7 MB of base64, and pushing four of them through
     * evaluateJavascript at start kept Chrome 30 busy so swipes stalled (car log 2026-11-25). The link changes
     * with the photo so the page reloads it.
     */
    private final byte[][] stockProfileBytes = new byte[2][];
    private final String[] stockProfileLinks = new String[] { "", "" };
    private boolean stockProfilePending;

    private void syncPhoto(String target) {
        if (!pageReady) return;
        String data = shortcuts.getString("photo-" + target, "");
        String link;
        if (!data.isEmpty()) {
            link = PHOTO_URL + target + "-" + Integer.toHexString(data.hashCode()) + ".jpg";
        } else if ("profile0".equals(target)) {
            link = stockProfileLinks[0];
        } else if ("profile1".equals(target)) {
            link = stockProfileLinks[1];
        } else {
            link = "";
        }
        if (jsBatch != null && link.isEmpty()) return;
        evalJs("window.K8Home.photoChanged(" + javascriptString(target) + "," + javascriptString(link) + ")");
    }

    /** 순정 사용자 프로필 사진(TMS 커스텀 또는 기본 아바타 1..11)을 백그라운드에서 읽어 홈·설정 아바타에 연동한다. */
    private long stockProfileAt;

    private void refreshStockProfilePhotos() {
        long now = SystemClock.elapsedRealtime();
        if (stockProfilePending) return;
        if (stockProfileAt != 0 && now - stockProfileAt < 60000L
                && (!stockProfileLinks[0].isEmpty() || !stockProfileLinks[1].isEmpty())) return;
        stockProfilePending = true;
        stockProfileAt = now;
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                final byte[] p0 = HeadUnitInfo.profileImage(app, 1);
                final byte[] p1 = HeadUnitInfo.profileImage(app, 2);
                final String l0 = (p0 == null || p0.length == 0) ? "" : PHOTO_URL + "stockprofile0-" + Integer.toHexString(java.util.Arrays.hashCode(p0)) + ".jpg";
                final String l1 = (p1 == null || p1.length == 0) ? "" : PHOTO_URL + "stockprofile1-" + Integer.toHexString(java.util.Arrays.hashCode(p1)) + ".jpg";
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        stockProfilePending = false;
                        if (isDestroyed()) return;
                        boolean c0 = !l0.equals(stockProfileLinks[0]);
                        boolean c1 = !l1.equals(stockProfileLinks[1]);
                        stockProfileBytes[0] = p0;
                        stockProfileBytes[1] = p1;
                        stockProfileLinks[0] = l0;
                        stockProfileLinks[1] = l1;
                        if (c0) syncPhoto("profile0");
                        if (c1) syncPhoto("profile1");
                    }
                });
            }
        }, "theme-stock-profile").start();
    }

    /**
     * 순정 화면구성 › 디지털 액자 › 대기 화면 이미지(현재 운전자, 게스트는 운전자 1)를 도우미로 읽어
     * k8photo/stockframe-<해시>.jpg 로 페이지에 알린다. 페이지가 홈 배경·대기 화면에 쓸 때만 부르고, 1분에 한 번까지.
     */
    private static final String STOCK_FRAME = "stockframe";
    private volatile byte[] stockFrameBytes;
    private boolean stockFramePending;
    private long stockFrameAt;
    private String stockFrameLink = "";

    private void refreshStockFrame(boolean force) {
        long now = SystemClock.elapsedRealtime();
        if (stockFramePending) return;
        if (!force && stockFrameAt != 0 && now - stockFrameAt < 60000) {
            if (pageReady) web.evaluateJavascript("window.K8Home.photoChanged('stockframe'," + javascriptString(stockFrameLink) + ")", null);
            return;
        }
        stockFramePending = true;
        stockFrameAt = now;
        new Thread(new Runnable() {   // 미디어 명령 줄(mediaWork)을 최대 4초 막지 않게 따로(한 번에 하나만)
            @Override public void run() {
                int user = HeadUnitInfo.profile(HomeActivity.this, new JSONObject());
                byte[] raw = MediaKeys.queryStockFrame(user == 2 ? 2 : 1);
                final byte[] jpeg = raw == null ? null : fitStockFrame(raw);
                Log.i("K8Home", "stock frame user " + user + ": " + (raw == null ? "none" : raw.length + "B -> " + (jpeg == null ? "bad" : jpeg.length + "B")));
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        stockFramePending = false;
                        if (isDestroyed()) return;
                        stockFrameBytes = jpeg;
                        stockFrameLink = jpeg == null ? "" : PHOTO_URL + STOCK_FRAME + "-" + Integer.toHexString(java.util.Arrays.hashCode(jpeg)) + ".jpg";
                        if (pageReady) web.evaluateJavascript("window.K8Home.photoChanged('stockframe'," + javascriptString(stockFrameLink) + ")", null);
                    }
                });
            }
        }, "theme-stock-frame").start();
    }

    /** 화면(1920×720)보다 큰 사진은 줄여 JPEG 로(WebView 디코딩·메모리 절약). PNG 도 JPEG 로 바꾼다. */
    private static byte[] fitStockFrame(byte[] raw) {
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, options);
            if (options.outWidth <= 0 || options.outHeight <= 0) return null;
            boolean jpeg = (raw[0] & 0xff) == 0xff && (raw[1] & 0xff) == 0xd8;
            options.inJustDecodeBounds = false;
            options.inSampleSize = 1;
            while (options.outWidth / (options.inSampleSize * 2) >= 1920 && options.outHeight / (options.inSampleSize * 2) >= 720) {
                options.inSampleSize *= 2;
            }
            if (jpeg && options.inSampleSize == 1 && raw.length <= 1500000) return raw;
            Bitmap image = BitmapFactory.decodeByteArray(raw, 0, raw.length, options);
            if (image == null) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            boolean ok = image.compress(Bitmap.CompressFormat.JPEG, 85, out);
            image.recycle();
            return ok ? out.toByteArray() : null;
        } catch (RuntimeException | OutOfMemoryError bad) {
            return null;
        }
    }

    /**
     * 1.0.8: 진단 로그에 날씨가 거의 안 담기던 문제. 날씨는 20분마다만 묻는데 차 logcat 버퍼는 1~3분 분량이라
     * 저장 순간 버퍼에 날씨 줄이 없었다(도우미는 테마 파일을 못 읽음: theme.xml Permission denied).
     * 저장 직전에 순정에 한 번 더 묻고 최대 2초 기다린 뒤, 마지막 날씨 값(기온·종류·일출·일몰·강수, 위치 없음)을
     * logcat 에 한 줄 남긴다 → 도우미가 바로 뒤에 덤프하는 logcat 에 들어간다. 저장 스레드에서 부른다.
     */
    private void logWeatherForDiagnostics() {
        StockWeather w = weather;
        if (w == null) {
            Log.i("K8Diag", "weather: not started");
            return;
        }
        long asked = System.currentTimeMillis();
        w.requestNow();
        for (int i = 0; i < 20 && w.lastEventAt() < asked; i++) {
            try { Thread.sleep(100); } catch (InterruptedException e) { break; }
        }
        long at = w.lastEventAt();
        String state = at >= asked ? "reply " + w.lastEvent() + " in " + (at - asked) + "ms"
            : "no reply in 2s" + (at > 0 ? ", last " + w.lastEvent() + " " + (asked - at) / 1000 + "s ago" : ", none since start");
        Log.i("K8Diag", "weather " + state + ": " + w.snapshot());
        // 1.0.9: 네트워크 판정(가사 Wi-Fi 조건). IP·MAC 없이 종류·인터페이스 이름만.
        String net = "none";
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            android.net.NetworkInfo ni = cm == null ? null : cm.getActiveNetworkInfo();
            if (ni != null) net = ni.getTypeName() + "/" + ni.getState();
        } catch (RuntimeException ignored) { }
        String ifaces = "";
        try {
            for (java.util.Enumeration<java.net.NetworkInterface> e = java.net.NetworkInterface.getNetworkInterfaces();
                    e != null && e.hasMoreElements(); ) {
                java.net.NetworkInterface ni = e.nextElement();
                if (ni.isUp() && !ni.isLoopback()) ifaces += (ifaces.isEmpty() ? "" : ",") + ni.getName();
            }
        } catch (Exception ignored) { }
        Log.i("K8Diag", "network android=" + net + " up=[" + ifaces + "] wirelessDefaultRoute="
            + StockLyrics.wirelessDefaultRoute() + " lyricsWifi=" + StockLyrics.wifiOn(this));
        if (lyrics != null) {
            Log.i("K8Diag", "lyrics " + lyrics.diagnostics()
                + " history=" + LyricsPrefetch.get(this).historyCount());
        }
    }

    private final Runnable extensionChanged = new Runnable() {
        @Override public void run() { syncFlags(); }
    };

    private void syncFlags() {
        if (!pageReady) return;
        evalJs("window.K8Home.systemFlagsChanged("
            + ThemePrefs.autoStart(this) + "," + ThemePrefs.navBar(this) + "," + ThemePrefs.corners(this) + ","
            + ThemePrefs.naviSkin(this) + ",false," + ThemePrefs.soundWrite(this) + ","
            + ThemePrefs.customKeyHome(this) + "," + ThemePrefs.navBarAlways(this) + "," + ThemePrefs.lyrics(this) + ","
            + ThemePrefs.mediaKeyHub(this) + "," + ThemePrefs.quickWrite(this) + ","
            + SplitExtension.hasBar() + "," + SplitExtension.hasPanel() + ","
            + javascriptString(ThemePrefs.sideClimateMode(this)) + "," + javascriptString(ThemePrefs.callPopupMode(this)) + ","
            + ThemePrefs.voiceOverlay(this) + "," + ThemePrefs.setupKeySettings(this) + "," + ThemePrefs.blackBox(this) + "," + SplitExtension.problem() + ","
            + ThemePrefs.driveLog(this) + ","
            + javascriptString(ThemePrefs.navAaSplitMode(this)) + ","
            + javascriptString(ThemePrefs.trackPopupMode(this)) + ","
            + ThemePrefs.climateSwipe(this) + "," + SplitExtension.embedded() + ");"
            + "window.K8Home && window.K8Home.languageChanged && window.K8Home.languageChanged("
            + javascriptString(ThemePrefs.language(this)) + "," + javascriptString(ThemePrefs.languageSetting(this)) + ");"
            + "window.K8Home && window.K8Home.map2dChanged && window.K8Home.map2dChanged("
            + ThemePrefs.map2d(this) + "," + map2dShown() + "," + javascriptString(map2dStatus) + ")");
        // 1.0.7: "시스템 언어 따르기"에서 순정 언어가 바뀌면 홈은 새로 뜨며 여기로 온다 → 떠 있는 하단바·팝업도 맞춘다
        String lang = ThemePrefs.language(this);
        if (!lang.equals(lastOverlayLanguage)) {
            boolean first = lastOverlayLanguage == null;
            lastOverlayLanguage = lang;
            if (!first) {
                NavBarService.notifyLanguageChanged(this);
                ClimateSheetService.notifyLanguageChanged(this);
                CornerService.notifyLanguageChanged(this);
            }
        }
    }
    private static String lastOverlayLanguage;

    /** 페이지가 뜰 때 보내는 현재 상태 묶음. "k8-resync" 동작(녹화 도구 tools/k8_replay.cjs)도 이것으로 다시 보낸다(읽기만). */
    /**
     * 페이지에 첫 값을 넣는다. '다 읽음'(onPageFinished)은 첫 화면을 다 그린 뒤에야 와서(가상 기기 0.6~0.9초 늦음) 화면을 두 번 통째로 그리고
     * 넘김용 그림도 그만큼 늦었다 → 화면 코드가 준비되면(pageScriptsReady) 바로 넣고, 그 신호가 없을 때만 onPageFinished 에서 넣는다.
     */
    private void pushFirstValues() {
        pageReady = true;
        // 1.0.254: 초기 12~14회 개별 evaluateJavascript IPC 를 단일 배치 호출로 합쳐 Blink 왕복·컴파일 오버헤드를 줄인다.
        jsBatch = new StringBuilder(4096);
        try {
            evalJs("window.__k8BT0=Date.now()");
            pushAllToPage();
            evalJs("window.K8Home && K8Home.deckBoot && K8Home.deckBoot()");
        } finally {
            String batched = jsBatch.toString();
            jsBatch = null;
            if (!batched.isEmpty() && web != null) web.evaluateJavascript(batched, null);
        }
        if (bootPushDoneAt == 0 && bootScriptsAt > 0) bootPushDoneAt = SystemClock.elapsedRealtime();
        syncStockSplit();
        openPendingHome();
        if (activityResumed && !bootCovering()) {
            if (!deferredResumeRan) {
                uiHandler.removeCallbacks(runDeferredResumeSync);
                uiHandler.postDelayed(runDeferredResumeSync, 120L);
            }
            if (!deferredStartRan) {
                uiHandler.removeCallbacks(startDeferredHomeServices);
                uiHandler.postDelayed(startDeferredHomeServices, 260L);
            }
        }
    }

    private void pushAllToPage() {
        if (!pageReady) return;
        rendererPingAt = 0;
        lastControlsScript = lastPairedScript = lastPhoneScript = "";
        lastSavedPlacesScript = lastSystemSettingsScript = lastProjectionScript = "";
        syncProjection();
        syncMapContent();
        syncRoute();
        syncMedia();
        syncCover();
        if (isRadioSource(media.source) || !bootCovering()) {
            pushRadioProgram(isRadioSource(media.source) ? RadioSchedule.get(this).last(radioProgStation) : "{}");
        }
        syncControls();
        if (!bootCovering()) {
            syncClimate();
            syncWeather();
        }
        syncVehicle();
        syncFlags();
        syncSavedPlaces();
        syncPhoto("profile0");
        syncPhoto("profile1");
        if (!stockFrameLink.isEmpty()) evalJs("window.K8Home.photoChanged('stockframe'," + javascriptString(stockFrameLink) + ")");
        if (bootCovering()) {
            // 1.0.251: 콜드 부팅 중 홈에 안 보이는 설정·하이브리드·퀵시트·대기/분할 사진·순정 프로필 사진은
            // BootCover 해제 직후(flushDeferredBootPush)로 유예해 첫 홈 페인트·캡처 경합을 없앤다.
            pendingBootNonHomePush = true;
            uiHandler.removeCallbacks(flushDeferredBootPush);
            uiHandler.postDelayed(flushDeferredBootPush, 6400L);
        } else {
            pendingBootNonHomePush = false;
            probeStockCarPlayAsync();
            if (radio != null) radio.preloadNatureList();
            syncSystemSettings();
            syncHybrid();
            syncClimate();
            syncWeather();
            if (quickControl != null) quickControl.refresh();
            syncPhoto("standby");
            syncPhoto("split");
            uiHandler.removeCallbacks(deferredStockProfilePhotos);
            uiHandler.postDelayed(deferredStockProfilePhotos, 1100);
        }
    }

    private interface SoundWrite { StockSound.Result run(); }

    /** 사운드 쓰기는 한 번에 하나만, UI 스레드 밖에서. 끝나면 결과를 화면에 알리고 값을 다시 읽는다. */
    private volatile boolean writingSound;
    private void writeSound(final SoundWrite write) {
        if (!ThemePrefs.soundWrite(this)) {
            // JavaBridge 스레드에서 불리므로 WebView 는 UI 스레드에서 건드린다(실차 오류 2026-11-23).
            runOnUiThread(new Runnable() {
                @Override public void run() { reportSoundResult(false, "사운드 직접 변경 스위치가 꺼져 있습니다."); }
            });
            return;
        }
        if (writingSound) return;
        writingSound = true;
        new Thread(new Runnable() {
            @Override public void run() {
                final StockSound.Result result = write.run();
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        writingSound = false;
                        if (isDestroyed()) return;
                        reportSoundResult(result.ok, result.message);
                        refreshVehicleSettings();
                    }
                });
            }
        }, "K8HomeSoundWrite").start();
    }

    /**
     * 테마 재생 팝업의 사운드 모드 칸(Meridian 기본·서라운드·커스텀, 내비 위 팝업과 같은 값).
     * write < 0 이면 읽기만, 0~2 면 순정과 같은 setSound(60, 값) + 음원 키 쓰기 뒤 다시 읽는다.
     * 결과는 K8Home.soundEffectChanged(source, index) — 앰프에 Meridian 설정이 없으면 -1(칸 숨김).
     */
    private volatile boolean soundEffectBusy;
    private void soundEffect(final String source, final int write) {
        if (source == null || soundEffectBusy) return;
        soundEffectBusy = true;
        new Thread(new Runnable() {
            @Override public void run() {
                int user = HeadUnitInfo.profile(HomeActivity.this, new org.json.JSONObject());
                boolean ok = true;
                if (write >= 0) ok = StockSound.setEffectIndex(HomeActivity.this, source, user, write);
                final int index = StockSound.effectIndex(HomeActivity.this, source, user);
                final boolean failed = !ok;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        soundEffectBusy = false;
                        if (isDestroyed() || !pageReady) return;
                        web.evaluateJavascript("window.K8Home.soundEffectChanged && window.K8Home.soundEffectChanged("
                            + javascriptString(source) + "," + index + ")", null);
                        if (failed) toast("순정 사운드 모드를 변경할 수 없습니다.");
                    }
                });
            }
        }, "K8HomeSoundEffect").start();
    }

    private void reportSoundResult(boolean ok, String message) {
        if (!pageReady) return;
        web.evaluateJavascript("window.K8Home.soundWriteResult(" + ok + "," + javascriptString(message) + ")", null);
    }

    /** Tells the page whether a stock setting write worked, so it can show the reason. */
    private void reportSettingResult(String key, boolean ok, String message) {
        if (!pageReady) return;
        web.evaluateJavascript("window.K8Home.stockSettingResult(" + javascriptString(key) + ","
            + ok + "," + javascriptString(message) + ")", null);
    }

    /**
     * Stock (5W) setting direct write is disabled; settings are changed via stock 5W settings screens.
     */
    private void writeStockSetting(String key, String value) {
        if (ThemePrefs.stockWrite(this)) ThemePrefs.setStockWrite(this, false);
        reportSettingResult(key, false, "순정 설정은 순정 설정 화면에서 변경할 수 있습니다.");
    }

    private String photoTargetForRequest(int request) {
        switch (request) {
            case STANDBY_PHOTO: return "standby";
            case SPLIT_PHOTO: return "split";
            case DRIVER_ONE_PHOTO: return "profile0";
            case DRIVER_TWO_PHOTO: return "profile1";
            default: return "";
        }
    }

    private void choosePhoto(int request) {
        final String target = photoTargetForRequest(request);
        if (target.isEmpty()) return;
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        boolean hasExternal = false;
        try {
            hasExternal = intent.resolveActivity(getPackageManager()) != null;
        } catch (RuntimeException ignored) { }
        if (hasExternal) {
            try {
                startActivityForResult(intent, request);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) { }
        }
        // 1.0.179 (이슈 #30 버그 2): Gen5W 순정에는 갤러리/문서 선택기 앱이 없는 경우가 많아 내장 이미지 선택기로 대체한다.
        BuiltInPhotoPicker.show(this, target, new BuiltInPhotoPicker.Callback() {
            @Override public void onPicked(String dataUrl) {
                if (dataUrl == null) {
                    toast("사진을 불러올 수 없습니다.");
                    return;
                }
                if (dataUrl.isEmpty()) {
                    shortcuts.edit().remove("photo-" + target).apply();
                    toast("기본 사진으로 되돌렸습니다.");
                } else {
                    shortcuts.edit().putString("photo-" + target, dataUrl).apply();
                    toast("사진을 적용했습니다.");
                }
                syncPhoto(target);
            }
        });
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == VoiceMemos.EXPORT_REQUEST) {
            memos.exportResult(result == RESULT_OK && data != null ? data.getData() : null);
            return;
        }
        final String target;
        switch (request) {
            case STANDBY_PHOTO: target = "standby"; break;
            case SPLIT_PHOTO: target = "split"; break;
            case DRIVER_ONE_PHOTO: target = "profile0"; break;
            case DRIVER_TWO_PHOTO: target = "profile1"; break;
            default: return;
        }
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    options.inJustDecodeBounds = true;
                    try (InputStream stream = getContentResolver().openInputStream(uri)) {
                        BitmapFactory.decodeStream(stream, null, options);
                    }
                    if (options.outWidth <= 0 || options.outHeight <= 0) throw new IOException("Invalid image");
                    options.inJustDecodeBounds = false;
                    options.inSampleSize = 1;
                    while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 1024) {
                        options.inSampleSize *= 2;
                    }
                    Bitmap image;
                    try (InputStream stream = getContentResolver().openInputStream(uri)) {
                        image = BitmapFactory.decodeStream(stream, null, options);
                    }
                    if (image == null) throw new IOException("Invalid image");
                    ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
                    boolean encoded = image.compress(Bitmap.CompressFormat.JPEG, 72, jpeg);
                    image.recycle();
                    if (!encoded || jpeg.size() > 450000) throw new IOException("Image could not be compressed");
                    shortcuts.edit().putString("photo-" + target,
                        "data:image/jpeg;base64," + Base64.encodeToString(jpeg.toByteArray(), Base64.NO_WRAP)).apply();
                    runOnUiThread(new Runnable() {
                        @Override public void run() { if (!isDestroyed()) syncPhoto(target); }
                    });
                } catch (IOException | RuntimeException ignored) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() { if (!isDestroyed()) toast("사진을 불러올 수 없습니다."); }
                    });
                }
            }
        }, "theme-photo").start();
    }

    /** Runs on the UI thread. Pass a detached map view, or null to restore the empty state. */
    void setMapContent(View content) {
        if (content != null && content.getParent() == mapSlot) return;
        lastMapSnapAt = 0;
        if (content != null && content.getParent() != null) {
            throw new IllegalArgumentException("Map view already has a parent");
        }
        mapSlot.removeAllViews();
        mapSlot.setVisibility(View.GONE);
        if (content != null) mapSlot.addView(content, new FrameLayout.LayoutParams(-1, -1));
        if (content != null && mapOverspeed != null) mapSlot.addView(mapOverspeed, new FrameLayout.LayoutParams(-1, -1));
        if (content != null && mapMotion != null) mapSlot.addView(mapMotion, new FrameLayout.LayoutParams(-1, -1));
        syncMapContent();
    }

    private void cancelResumeAnim() {
        uiHandler.removeCallbacks(resumeRevealFallback);
        if (resumeAnim != null) {
            resumeAnim.cancel();
            resumeAnim = null;
        }
    }

    private void playResumeAnim() {
        uiHandler.removeCallbacks(resumeRevealFallback);
        if (!resumeAnimArmed) return;
        resumeAnimArmed = false;
        if (web == null || isFinishing() || isDestroyed()) return;
        cancelResumeAnim();
        ObjectAnimator fade = ObjectAnimator.ofFloat(web, View.ALPHA, web.getAlpha(), 1f);
        fade.setDuration(170);
        fade.setInterpolator(MAP_EASE_OUT);
        ObjectAnimator slide = ObjectAnimator.ofFloat(web, View.TRANSLATION_Y, web.getTranslationY(), 0f);
        slide.setDuration(340);
        slide.setInterpolator(RESUME_EASE_OUT);
        final android.animation.AnimatorSet set = new android.animation.AnimatorSet();
        set.playTogether(fade, slide);
        set.addListener(new android.animation.AnimatorListenerAdapter() {
            private void finishSet() {
                if (resumeAnim == set) resumeAnim = null;
                if (web != null) {
                    web.setAlpha(1f);
                    web.setTranslationY(0f);
                }
                if (mapRevealWait && activityResumed && !isFinishing() && !isDestroyed()) {
                    revealMap();
                }
            }
            @Override public void onAnimationEnd(android.animation.Animator animation) { finishSet(); }
            @Override public void onAnimationCancel(android.animation.Animator animation) { finishSet(); }
        });
        resumeAnim = set;
        NavBarService.completeHomeHandoff(fade.getDuration());
        set.start();
    }

    private void cancelMapFade() {
        if (mapFade != null) {
            mapFade.cancel();
            mapFade = null;
        }
    }

    /** 웹 화면이 그려진 뒤 숨겨 둔 라이브 지도를 같은 자리의 스냅샷 위로 페이드해 보인다. */
    private void revealMap() {
        // 네이티브 복귀 슬라이드가 아직 대기·진행 중이면 끝난 시점(finishSet)에 스냅샷 위로 라이브 지도를 붙인다.
        if (resumeAnimArmed || (resumeAnim != null && resumeAnim.isRunning())) return;
        uiHandler.removeCallbacks(mapRevealFallback);
        if (!mapRevealWait) return;
        mapRevealWait = false;
        // 미디어·앱 목록으로 바로 가는 중이면 페이드는 하지 않는다. 다만 기다림은 풀어야 한다: 남겨 두면 대기 타이머까지 지운 뒤라
        // 꺼져 있던 테마가 미디어 바로가기로 켜진 경우 홈으로 돌아와도 지도가 계속 투명했다(검수 2026-12-01).
        if (pendingMedia || pendingMediaHub || pendingSettings || !pendingUsbAlbumKey.isEmpty() || !pendingUsbAlbumName.isEmpty() || pendingApps
                || pendingQuick || isFinishing() || isDestroyed() || mapSlot.getVisibility() != View.VISIBLE || !mapLiveVisible) {
            syncMapFrame();   // 페이드 없이 풀림: 나중에 보일 때 applyMapLiveVisibility 가 바로 alpha 1
            return;
        }
        cancelMapFade();
        mapSlot.setTranslationX(mapTranslationX);
        if (bootCovering()) {          // 뼈대 뒤에서는 바로 켜 두고, 드러낼 때 카드와 함께 한 번에 나타난다
            mapSlot.setAlpha(1f);
            syncMapFrame();
            return;
        }
        mapFade = ObjectAnimator.ofFloat(mapSlot, View.ALPHA, mapSlot.getAlpha(), 1f);
        mapFade.setDuration(160);
        mapFade.setInterpolator(MAP_EASE_OUT);
        mapFade.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) { syncMapFrame(); }
        });
        mapFade.start();
    }

    private boolean map2dShown() {
        return map2dView != null && map2dView.getParent() == mapSlot;
    }

    /** 홈 지도(순정 또는 2D)를 켜고 끈다. 2D 가 붙어 있으면 순정 위젯 화면은 열지 않는다(내비 부담·분할 칸과 겹침 없음). */
    private void setHomeMapActive(boolean on) {
        if (stockMapPreview != null) stockMapPreview.setActive(on && !map2dShown());
        if (map2dView != null) map2dView.setActive(on);
        if (mapOverspeed != null) mapOverspeed.setHostActive(on && mapLiveVisible);
    }

    private long map2dSavedAt;
    private final StockRoute.GpsListener map2dGps = new StockRoute.GpsListener() {
        @Override public void gps(double lat, double lon, int heading) {
            if (map2dView != null) {
                map2dView.setFix(lat, lon, heading);
                if (homeSwipe != null && homeSwipe.wantsIdleMap()) map2dView.idleDrawable(true);
            }
            long now = SystemClock.elapsedRealtime();
            if (now - map2dSavedAt > 30000) {   // 테마가 다시 켜질 때 첫 GPS(약 1초) 전에도 지도를 바로 보이게
                map2dSavedAt = now;
                getSharedPreferences("map2d", MODE_PRIVATE).edit()
                    .putString("fix", lat + "," + lon + "," + heading).apply();
            }
        }
    };

    /** 설정(ThemePrefs.map2d)에 맞춰 2D 지도/순정 지도를 고른다. 자료 찾기·USB 복사는 작업 스레드에서. */
    private void applyMap2dSetting() {
        if (!ThemePrefs.map2d(this)) {
            map2dStatus = "";
            useStockMap();
            return;
        }
        if (map2dLoading) return;
        map2dLoading = true;
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                final Map2dData d = Map2dStore.open(app);
                // 1.0.144: 주차장 자료(지도와 따로 갱신). 없어도 지도는 그대로 쓴다.
                if (d != null) d.parking = Map2dParking.open(app);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        map2dLoading = false;
                        if (isFinishing() || isDestroyed() || !ThemePrefs.map2d(HomeActivity.this)) {
                            if (d != null) d.close();
                            return;
                        }
                        if (d == null) {
                            map2dStatus = StorageGuard.isStorageBlocked()
                                ? "업데이트 직후 저장소 권한이 아직 반영되지 않았습니다. 시동을 껐다 켜 주세요."
                                : "지도 자료 없음 · USB의 K8Home/map2d/k8map2d.pack";
                            useStockMap();
                        } else {
                            map2dStatus = "지도 자료 " + (d.file.length() >> 20) + "MB · " + d.tileCount() + "칸"
                                + " · " + Map2dStore.location(app, d.file);
                            useMap2d(d);
                        }
                        syncFlags();
                    }
                });
            }
        }, "k8-map2d-open").start();
    }

    private void useMap2d(Map2dData d) {
        if (map2dView == null) {
            DriveLog.init(this);
            map2dView = new Map2dView(this, new Map2dView.Listener() {
                @Override public void idleReady() { if (homeSwipe != null) homeSwipe.refreshIdleMap(); }
                @Override public void readyChanged(boolean ready) {
                    if (!map2dShown()) return;
                    mapFrameReady = ready;
                    syncMapFrame();
                    if (ready) {
                        // 새 주야간 색으로 그린 첫 지도는 주기 갱신을 기다리지 않는다.
                        lastMapSnapAt = 0;
                        web.post(refresh2dSnapshot);
                    }
                }
                @Override public void scaleChanged(int mode, int meters) {
                    if (mapMotion != null && map2dShown()) {
                        mapMotion.setScaleControl(true, mode == Map2dView.SCALE_AUTO, meters);
                    }
                }
            });
        }
        map2dView.setData(d);
        map2dView.setDay(homeThemeDay);
        map2dView.setTheme(homeSeason);
        map2dView.setScaleMode(Map2dView.scaleModeOf(ThemePrefs.map2dScale(this)), false);
        if (lastKmh >= 0) map2dView.setSpeed(lastKmh);
        if (!map2dShown()) {
            if (stockMapPreview != null) stockMapPreview.setActive(false);
            mapFrameReady = false;
            setMapContent(map2dView);
            if (mapMotion != null) mapMotion.setDarkText(homeThemeDay);
            if (mapOverspeed != null) mapOverspeed.setDayMode(homeThemeDay);
        }
        if (mapMotion != null) {
            mapMotion.setScaleControl(true, map2dView.scaleMode() == Map2dView.SCALE_AUTO, map2dView.scaleMeters());
        }
        StockRoute.gpsListener = map2dGps;
        double[] fix = route == null ? null : route.lastFix();
        if (fix == null) {
            String[] saved = getSharedPreferences("map2d", MODE_PRIVATE).getString("fix", "").split(",");
            try {
                if (saved.length == 3) fix = new double[] {Double.parseDouble(saved[0]), Double.parseDouble(saved[1]), Double.parseDouble(saved[2])};
            } catch (NumberFormatException ignored) { }
        }
        if (fix != null) map2dView.setFix(fix[0], fix[1], (int) fix[2]);
        StockRoute.Snapshot rs0 = route == null ? null : route.snapshot();
        map2dView.setGuiding(emuGuiding || rs0 != null && rs0.active);
        Log.i("K8Map2d", "home 2D map on: " + d.file + " tiles=" + d.tileCount() + " " + d.meta);
        if (mapSlot.getWidth() <= 0 && fix != null) {
            String[] slot = getSharedPreferences("map2d", MODE_PRIVATE).getString("slot", "").split(",");
            if (slot.length == 2) {
                try {
                    map2dView.prewarmSize(Integer.parseInt(slot[0]), Integer.parseInt(slot[1]));
                } catch (NumberFormatException ignored) { }
            }
        }
        setHomeMapActive(activityResumed && hasWindowFocus() && mapSlot.getVisibility() == View.VISIBLE);
    }

    private void useStockMap() {
        if (StockRoute.gpsListener == map2dGps) StockRoute.gpsListener = null;
        if (mapMotion != null) mapMotion.setScaleControl(false, true, 50);
        if (map2dView == null) return;
        boolean wasShown = map2dShown();
        map2dView.release();
        Map2dView old = map2dView;
        map2dView = null;
        if (wasShown && stockMapPreview != null) {
            mapFrameReady = false;
            mapSlot.removeView(old);
            setMapContent(stockMapPreview);
            setHomeMapActive(activityResumed && hasWindowFocus() && mapSlot.getVisibility() == View.VISIBLE && splitMapPreview == null);
        }
        Log.i("K8Map2d", "home 2D map off");
    }

    private final Runnable refresh2dSnapshot = new Runnable() {
        @Override public void run() {
            if (!map2dShown() || !pageReady || isFinishing() || isDestroyed()) return;
            if (capturingMapSnap) web.postDelayed(this, 100);
            else pushMapSnapshot();
        }
    };

    private void syncHomeMapLight() {
        boolean twoD = map2dShown();
        boolean lighten = !twoD && stockMapPreview != null && stockMapPreview.isLighten();
        boolean bright = twoD ? homeThemeDay : stockMapPreview != null && stockMapPreview.isMapBright();
        if (mapMotion != null) mapMotion.setDarkText(bright);
        if (mapOverspeed != null) mapOverspeed.setDayMode(bright);
        if (pageReady) evalJs(
            "window.K8Home && window.K8Home.homeMapLightChanged && window.K8Home.homeMapLightChanged("
                + lighten + "," + bright + ")");
    }

    private void syncMapContent() {
        syncHomeMapLight();
        if (pageReady) {
            evalJs("window.K8Home.mapAttached(" + (mapSlot.getChildCount() != 0) + ")");
            syncMapFrame();
        }
    }

    private final java.util.concurrent.ExecutorService mapSnapExecutor =
        java.util.concurrent.Executors.newSingleThreadExecutor(new java.util.concurrent.ThreadFactory() {
            @Override public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "k8home-map-snap");
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            }
        });
    private String lastSnapSource = "";
    private String lastSnapSig = "";

    private void pushMapSnapshot() {
        pushMapSnapshot(false);
    }

    private void pushMapSnapshot(final boolean fromPause) {
        if (isFinishing() || isDestroyed() || !pageReady || capturingMapSnap || stockMapPreview == null) return;
        long now = SystemClock.elapsedRealtime();
        final boolean twoD = map2dShown();
        final String source = twoD ? homeSeason + (homeThemeDay ? ":1" : ":0") : "stock";
        final String sig = twoD ? map2dView.snapshotSignature() : "";
        if (twoD && !sig.isEmpty() && source.equals(lastSnapSource) && sig.equals(lastSnapSig)) {
            Log.i("K8Perf", "mapSnapshot skip unchanged twoD=true fromPause=" + fromPause + " uiMs=0");
            return;
        }
        if (fromPause && !twoD && lastMapSnapAt != 0 && now - lastMapSnapAt < 15000L && source.equals(lastSnapSource)) {
            Log.i("K8Perf", "mapSnapshot skip fresh-3d fromPause=true uiMs=0");
            return;
        }
        if (lastMapSnapAt != 0 && now - lastMapSnapAt < 2000) return;   // 홈 왕복 한 번에 두 번 찍지 않게
        final long t0 = SystemClock.uptimeMillis();
        final Bitmap snap = twoD ? map2dView.captureSnapshot(240) : stockMapPreview.captureSnapshot(240);
        final long uiMs = SystemClock.uptimeMillis() - t0;
        if (snap == null) return;
        lastMapSnapAt = now;
        lastSnapSource = source;
        lastSnapSig = sig;
        capturingMapSnap = true;
        try {
            mapSnapExecutor.execute(new Runnable() {
                @Override public void run() {
                    long e0 = SystemClock.uptimeMillis();
                    try {
                        ByteArrayOutputStream jpeg = new ByteArrayOutputStream(8192);
                        snap.compress(Bitmap.CompressFormat.JPEG, 70, jpeg);
                        snap.recycle();
                        final byte[] raw = jpeg.toByteArray();
                        final long encMs = SystemClock.uptimeMillis() - e0;
                        Log.i("K8Perf", "mapSnapshot twoD=" + twoD + " fromPause=" + fromPause
                            + " uiMs=" + uiMs + " encMs=" + encMs + " bytes=" + raw.length);
                        final String dataUrl = "data:image/jpeg;base64,"
                            + Base64.encodeToString(raw, Base64.NO_WRAP);
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (!isFinishing() && !isDestroyed() && pageReady) {
                                    web.evaluateJavascript(
                                        "window.K8Home.mapSnapshotReady && window.K8Home.mapSnapshotReady("
                                            + javascriptString(dataUrl) + "," + javascriptString(source) + ")", null);
                                }
                            }
                        });
                    } catch (RuntimeException ignored) {
                        if (!snap.isRecycled()) snap.recycle();
                    } finally {
                        capturingMapSnap = false;
                    }
                }
            });
        } catch (RuntimeException rejected) {
            if (!snap.isRecycled()) snap.recycle();
            capturingMapSnap = false;
        }
    }

    private void syncMapFrame() {
        // 지도가 투명(돌아온 직후 숨김·페이드 전)인 동안은 "준비됨"을 알리지 않는다: 전엔 첫 프레임만 오면 로딩 표시를 꺼
        // 빈 칸이 보였다(실차 2026-12-01). 페이드가 끝나면 다시 알린다(revealMap).
        boolean shown = mapFrameReady && !mapRevealWait;
        if (!shown) bootMapAt = 0;
        else if (bootMapAt == 0) bootMapAt = SystemClock.elapsedRealtime();
        if (pageReady) evalJs("window.K8Home.mapFrameChanged(" + shown + ")");
    }

    public final class HomeBridge {
        private final java.util.concurrent.atomic.AtomicInteger tripTicket = new java.util.concurrent.atomic.AtomicInteger();
        private final java.util.concurrent.atomic.AtomicBoolean readingTrip = new java.util.concurrent.atomic.AtomicBoolean();

        @JavascriptInterface public void reloadTheme() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (web != null && !isDestroyed()) web.reload();
                }
            });
        }

        @JavascriptInterface public void requestTrip(int ticket) {
            tripTicket.set(ticket);
            if (!readingTrip.compareAndSet(false, true)) return;
            new Thread(new Runnable() {
                @Override public void run() {
                    JSONObject data;
                    try { data = StockBody.readTrip(HomeActivity.this); }
                    catch (RuntimeException | LinkageError e) { data = new JSONObject(); }
                    final String json = data.toString();
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            readingTrip.set(false);
                            if (pageReady && !isDestroyed() && web != null)
                                web.evaluateJavascript("window.K8Home && K8Home.tripChanged(" + tripTicket.get() + "," + json + ")", null);
                        }
                    });
                }
            }, "K8Trip").start();
        }

        /** Home layout (cards, tile order, hidden tiles…) written at once, so an update right after a change keeps it. */
        /** 홈 위쪽을 내렸을 때: 만들어 둔 상단바 창이 있으면 그것을 내린다. false 면 웹이 예전 서랍을 연다. */
        @JavascriptInterface public boolean openQuickSheet(final String layout, final boolean split) {
            if (!QuickSheetService.readyForHome() || (layout != null && layout.length() > 4000)) return false;
            uiHandler.post(new Runnable() {
                @Override public void run() {
                    if (!activityResumed || isDestroyed()) { quickHome.quickSheetClosed(); return; }
                    if (!QuickSheetService.openFromHome(quickHome, layout, split) && pageReady && web != null)
                        web.evaluateJavascript("window.K8Home && K8Home.quickSheetFailed && K8Home.quickSheetFailed()", null);
                }
            });
            return true;
        }
        @JavascriptInterface public void closeQuickSheet() {
            uiHandler.post(new Runnable() { @Override public void run() { QuickSheetService.closeHomeSheet(); } });
        }

        @JavascriptInterface public boolean saveDisplay(String json) {
            if (json == null || json.length() >= 200000) return false;
            getSharedPreferences("display", MODE_PRIVATE).edit().putString("layout", json).apply();
            return true;
        }

        /** 설정 › 테마 설정 › 터치 효과음: 켜져 있으면 JS 가 시작·켤 때 미리 불러 두고, 단추를 누를 때마다 부른다. */
        @JavascriptInterface public void touchBeepPrepare() { UiBeep.prepare(HomeActivity.this); }
        @JavascriptInterface public void touchBeep() { UiBeep.play(HomeActivity.this); }
        @JavascriptInterface public void setTouchBeep(boolean on) { ThemePrefs.setTouchBeep(HomeActivity.this, on); }

        /**
         * 바로가기 추가 화면용: 설치된 실행 가능 앱 목록 [{c:"패키지/활동", l:"이름"}] (이 앱 제외, 이름순).
         * 1.0.177: 일반 LAUNCHER 외에 Android TV/차량용 LEANBACK_LAUNCHER, 유틸/엔진용 CATEGORY_INFO,
         * 그리고 NEMESIS 등으로 설치된 서드파티 앱(예: eq-engine 등 LAUNCHER 카테고리 없는 앱)의 exported Activity까지 포함한다.
         */
        @JavascriptInterface public String launcherApps() {
            try {
                PackageManager pm = getPackageManager();
                String myPkg = getPackageName();
                final java.util.Map<String, String> byComponent = new java.util.LinkedHashMap<String, String>();
                final java.util.Set<String> seenPackages = new java.util.HashSet<String>();
                String[] categories = {
                    Intent.CATEGORY_LAUNCHER,
                    "android.intent.category.LEANBACK_LAUNCHER",
                    Intent.CATEGORY_INFO
                };
                for (String cat : categories) {
                    List<ResolveInfo> entries = pm.queryIntentActivities(
                        new Intent(Intent.ACTION_MAIN).addCategory(cat), 0);
                    if (entries == null) continue;
                    for (ResolveInfo entry : entries) {
                        if (entry.activityInfo == null || !entry.activityInfo.exported
                            || myPkg.equals(entry.activityInfo.packageName)) continue;
                        String flat = new ComponentName(entry.activityInfo.packageName, entry.activityInfo.name).flattenToString();
                        if (byComponent.containsKey(flat)) continue;
                        CharSequence lbl = entry.loadLabel(pm);
                        String label = lbl == null ? "" : lbl.toString().trim();
                        if (label.isEmpty()) label = entry.activityInfo.packageName;
                        byComponent.put(flat, label);
                        seenPackages.add(entry.activityInfo.packageName);
                    }
                }
                // 서드파티(비시스템) 설치 앱 중 LAUNCHER/LEANBACK/INFO 인텐트가 없는 앱(예: eq-engine 등 NEMESIS 앱) 보강
                List<android.content.pm.PackageInfo> pkgs = pm.getInstalledPackages(PackageManager.GET_ACTIVITIES);
                if (pkgs != null) {
                    for (android.content.pm.PackageInfo pkg : pkgs) {
                        if (pkg == null || pkg.applicationInfo == null) continue;
                        String pkgName = pkg.packageName;
                        if (pkgName == null || myPkg.equals(pkgName) || seenPackages.contains(pkgName)) continue;
                        boolean isSystem = (pkg.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
                            && (pkg.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
                        if (isSystem) continue;
                        ComponentName chosen = null;
                        Intent launch = pm.getLaunchIntentForPackage(pkgName);
                        if (launch != null && launch.getComponent() != null) {
                            chosen = launch.getComponent();
                        } else if (pkg.activities != null) {
                            android.content.pm.ActivityInfo best = null;
                            int bestScore = -1;
                            for (android.content.pm.ActivityInfo ai : pkg.activities) {
                                if (ai == null || !ai.exported || !ai.enabled) continue;
                                String n = ai.name == null ? "" : ai.name.toLowerCase(java.util.Locale.US);
                                int score = n.contains("main") ? 5
                                    : n.contains("splash") || n.contains("launch") || n.contains("home") ? 4
                                    : n.contains("settings") || n.contains("config") ? 3
                                    : n.contains("activity") ? 2 : 1;
                                if (score > bestScore) { bestScore = score; best = ai; }
                            }
                            if (best != null) chosen = new ComponentName(best.packageName, best.name);
                        }
                        if (chosen == null) continue;
                        String flat = chosen.flattenToString();
                        if (byComponent.containsKey(flat)) continue;
                        CharSequence lbl = pkg.applicationInfo.loadLabel(pm);
                        String label = lbl == null ? "" : lbl.toString().trim();
                        if (label.isEmpty()) label = pkgName;
                        byComponent.put(flat, label);
                        seenPackages.add(pkgName);
                    }
                }
                List<java.util.Map.Entry<String, String>> sorted =
                    new ArrayList<java.util.Map.Entry<String, String>>(byComponent.entrySet());
                final java.text.Collator collator = java.text.Collator.getInstance(java.util.Locale.getDefault());
                Collections.sort(sorted, new java.util.Comparator<java.util.Map.Entry<String, String>>() {
                    @Override public int compare(java.util.Map.Entry<String, String> a, java.util.Map.Entry<String, String> b) {
                        int c = collator.compare(a.getValue(), b.getValue());
                        return c != 0 ? c : a.getKey().compareTo(b.getKey());
                    }
                });
                JSONArray out = new JSONArray();
                for (java.util.Map.Entry<String, String> e : sorted) {
                    JSONObject item = new JSONObject();
                    item.put("c", e.getKey());
                    item.put("l", e.getValue());
                    out.put(item);
                }
                return out.toString();
            } catch (Exception e) {
                return "[]";
            }
        }

        @JavascriptInterface public String loadDisplay() {
            return getSharedPreferences("display", MODE_PRIVATE).getString("layout", "");
        }

        @JavascriptInterface public void setMediaVolume(final int level) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
                    if (audio == null) return;
                    int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    try {
                        audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.max(0, Math.min(max, level)), 0);
                    } catch (SecurityException ignored) {
                        toast("이 기기에서 미디어 음량을 변경할 수 없습니다.");
                    }
                    syncControls();
                }
            });
        }

        @JavascriptInterface public void dial(final String number) {
            if (number == null || number.length() > 24 || !number.matches("\\+?[0-9*#]{2,24}") || !number.matches(".*[0-9].*")) return;
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    // 순정 블루투스 전화가 받는 바로 걸기(OutgoingCallBroadcaster, BLUETOOTH 권한). 안 되면 다이얼 화면.
                    Intent call = new Intent("android.bluetooth.intent.action.CALL", Uri.fromParts("tel", number, null))
                        .setClassName(STOCK_PHONE, "com.android.phone.OutgoingCallBroadcaster");
                    Intent dial = new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null));
                    if (!open(call) && !open(new Intent(dial).setPackage(STOCK_PHONE)) && !open(dial) && !open(StockApps.PHONE)) {
                        toast("이 기기에서 전화 걸기 화면을 열 수 없습니다.");
                    }
                }
            });
        }

        /** Lyrics for the playing track (StockLyrics); the answer arrives as K8Home.lyricsChanged(key, json). */
        /** 가사 미리 받기: "start" | "stop" | "status". 상태는 K8Home.lyricsPrefetchChanged(json). */
        @JavascriptInterface public void lyricsPrefetch(final String action) {
            LyricsPrefetch pre = LyricsPrefetch.get(HomeActivity.this);
            if ("start".equals(action)) {
                if (!ThemePrefs.lyrics(HomeActivity.this)) { pre.pushState(); return; }
                pre.start(vehicle == null ? 0 : vehicle.snapshot().optInt("userType", 0));
            } else if ("stop".equals(action)) {
                pre.stop();
            } else {
                pre.pushState();
            }
        }

        @JavascriptInterface public void lyricsHidden() {
            visibleLyricsKey = "";
        }

        /** 1.0.9: 곡별 가사 손 맞춤(ms, ±10초). 재생 시트·분할 칸은 다음에 가사를 보낼 때 이 값을 받는다. */
        @JavascriptInterface public void setLyricsOffset(String key, int ms) {
            StockLyrics.setOffset(HomeActivity.this, key, ms);
        }

        @JavascriptInterface public void lyrics(final String key, String title, String artist, int seconds) {
            if (key == null || title == null || title.trim().isEmpty()
                    || !activityResumed || !ThemePrefs.lyrics(HomeActivity.this)) return;
            visibleLyricsKey = key;
            lyrics.request(key, title.trim(), artist == null ? "" : artist.trim(), seconds, new StockLyrics.Visibility() {
                @Override public boolean active() { return activityResumed && key.equals(visibleLyricsKey); }
            }, new StockLyrics.Callback() {
                @Override public void done(final String doneKey, final String json) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (pageReady && activityResumed && doneKey.equals(visibleLyricsKey) && !isDestroyed()
                                    && ThemePrefs.lyrics(HomeActivity.this)) web.evaluateJavascript("window.K8Home.lyricsChanged("
                                + javascriptString(doneKey) + "," + javascriptString(json) + ")", null);
                        }
                    });
                }
            });
        }

        /** Car phone book of the connected phone: "recent", "favorites", "contacts" or "messages" (StockPhoneBook, JSON). */
        @JavascriptInterface public String phoneBook(String list) {
            return phoneBook.list(String.valueOf(list), phone.callAddress());
        }

        /** 순정 프라이버시 모드 조회·변경(BluetoothContactsProvider profile_privacy_mode). */
        @JavascriptInterface public boolean privacyMode() {
            return phoneBook.privacyMode();
        }

        @JavascriptInterface public boolean setPrivacyMode(boolean on) {
            return phoneBook.setPrivacyMode(on);
        }

        /** 순정 블루투스 문자(MAP) 동기화 요청. */
        @JavascriptInterface public void requestMessagesSync() {
            phoneBook.requestMessagesSync();
        }

        /** Stock radio provider rows: "fm_stations", "am_stations" or "presets" (StockRadio). */
        @JavascriptInterface public String radioList(String path) {
            return radio.list(path);
        }

        /** Stock radio logo (data: URL) for a station name, "" when the radio app has none. */
        @JavascriptInterface public String radioLogo(String station) {
            synchronized (radio) { return radio.logo(station); }
        }

        /** 1.0.179 (이슈 #34): DMB 채널명(KBS/MBC/SBS/YTN/EBS 등)에 대응하는 방송국 로고 URL. */
        @JavascriptInterface public String dmbLogo(String channel) {
            synchronized (radio) { return radio.dmbLogo(channel); }
        }

        /** 1.0.179 (이슈 #29): 8인치·12.3인치 차량 상태(TPMS 공기압·도어·EV 배터리) 화면 진입/이탈 시 StockBody 온디맨드 제어. */
        @JavascriptInterface public void setVehicleBodyActive(final boolean on) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    homeBodyActive = on;
                    if (on) {
                        if (homeBody == null) {
                            homeBody = new StockBody(HomeActivity.this, new Runnable() {
                                @Override public void run() { syncHomeBody(); }
                            });
                        }
                        if (activityResumed) homeBody.start();
                        syncHomeBody();
                    } else if (homeBody != null) {
                        homeBody.stop();
                    }
                }
            });
        }

        /** Stock nature sounds [{name, art}] read from the car's nature sound app. */
        @JavascriptInterface public String natureList() {
            return radio.natureList();
        }

        /** 멜론·지니·USB 재생 목록을 읽기 전용으로 비동기 조회한다. 결과는 K8Home.playlistChanged(source, json). */
        @JavascriptInterface public void requestPlaylist(final String source, final boolean force) {
            if (!"melon".equals(source) && !"genie".equals(source) && !"usb".equals(source)) return;
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed() || playlist == null) return;
                    int userType = vehicle == null ? 0 : vehicle.snapshot().optInt("userType", 0);
                    String curTitle = (source.equals(media.source) && !media.placeholderTitle) ? media.title : "";
                    playlist.request(source, userType, curTitle, force, new StockPlaylist.Callback() {
                        @Override public void onPlaylist(final String src, final String json) {
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    if (!pageReady || isFinishing() || isDestroyed()) return;
                                    if (StockMedia.isStreaming(src) && src.equals(media.source)
                                            && coverArt != null && coverImage.isEmpty()) {
                                        coverArt.retryStreamCoverIfMissing(media);
                                    }
                                    web.evaluateJavascript("window.K8Home && window.K8Home.playlistChanged && window.K8Home.playlistChanged("
                                        + javascriptString(src) + "," + javascriptString(json) + ")", null);
                                }
                            });
                        }
                    });
                }
            });
        }

        /** 자연의 소리 특정 트랙(0~9)을 하나씩 넘기지 않고 바로 재생한다. */
        @JavascriptInterface public void selectNature(final int index) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    if ("nature".equals(media.source)) {
                        pendingNatureIndex = -1;
                        uiHandler.removeCallbacks(applyPendingNature);
                        transport.playNature(index);
                    } else {
                        pendingNatureIndex = index;
                        changeMediaSource("nature", false);
                        uiHandler.removeCallbacks(applyPendingNature);
                        uiHandler.postDelayed(applyPendingNature, 280);
                    }
                }
            });
        }

        /** 첫 화면용 지금 주야간: "night" / "day" / ""(모름). 로딩 중 주간 테마가 잠깐 보이지 않게 동기로 묻는다. */
        @JavascriptInterface public String dayNight() {
            int n = StockRoute.peekNight(HomeActivity.this);
            return n == 1 ? "night" : n == 0 ? "day" : "";
        }

        /** ccNC 미디어 허브(첫 화면)용 실시간 소스 가용 여부·현재 모드 JSON. */
        @JavascriptInterface public String mediaHubStatus() {
            return StockRadio.mediaHubStatusJson(HomeActivity.this);
        }

        /** USB 음악 6개 카테고리(CURRENT/FILE/SONG/ALBUM/ARTIST/FAVORITE_LIST) + 드릴다운 비동기 조회. */
        @JavascriptInterface public void requestUsbCategory(final String category, final String drillKey,
                final boolean force) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed() || playlist == null) return;
                    String curTitle = ("usb".equals(media.source) && !media.placeholderTitle) ? media.title : "";
                    playlist.requestUsbCategory(category, drillKey, curTitle, force, new StockPlaylist.Callback() {
                        @Override public void onPlaylist(final String cacheKey, final String json) {
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    if (!pageReady || isFinishing() || isDestroyed()) return;
                                    web.evaluateJavascript("window.K8Home && window.K8Home.usbCategoryChanged && window.K8Home.usbCategoryChanged("
                                        + javascriptString(category == null ? "CURRENT" : category) + ","
                                        + javascriptString(drillKey == null ? "" : drillKey) + ","
                                        + javascriptString(json) + ")", null);
                                }
                            });
                        }
                    });
                }
            });
        }

        /** 멜론·지니 재생 목록의 특정 곡(0-based)으로 TUNE 키 폐루프 고속 점프(15곡 이상 무제한). */
        @JavascriptInterface public void selectStreamTrack(final String source, final int targetIdx,
                final int curIdx, final int listSize) {
            if ((!"melon".equals(source) && !"genie".equals(source)) || targetIdx < 0) return;
            final int gen = streamJumpSeq.incrementAndGet();
            streamJumpActive = true;
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    final Runnable start = new Runnable() {
                        @Override public void run() {
                            if (gen != streamJumpSeq.get() || isFinishing() || isDestroyed()) return;
                            try {
                                streamJumpExec.execute(new Runnable() {
                                    @Override public void run() {
                                        if (gen != streamJumpSeq.get()) return;
                                        int sw = StockRadio.ensureSourceActiveSync(HomeActivity.this, source);
                                        if (gen != streamJumpSeq.get()) return;
                                        if (sw == StockRadio.MODE_SWITCHED) {
                                            try { Thread.sleep(180); } catch (InterruptedException ignored) { }
                                            if (gen != streamJumpSeq.get()) return;
                                        }
                                        final String status = MediaKeys.jumpStreamingTrack(
                                            HomeActivity.this, source, targetIdx, curIdx, listSize);
                                        if (gen == streamJumpSeq.get()) streamJumpActive = false;
                                        if (gen != streamJumpSeq.get()) return;
                                        runOnUiThread(new Runnable() {
                                            @Override public void run() {
                                                if (gen != streamJumpSeq.get() || !pageReady || isFinishing() || isDestroyed()) return;
                                                if (status != null && (status.startsWith("ok")
                                                        || "stalled".equals(status) || "timeout".equals(status))) {
                                                    scheduleStreamWidgetRefresh();
                                                }
                                                web.evaluateJavascript(
                                                    "window.K8Home && window.K8Home.streamJumpResult && window.K8Home.streamJumpResult("
                                                        + javascriptString(source) + ","
                                                        + javascriptString(status) + "," + targetIdx + ")", null);
                                            }
                                        });
                                    }
                                });
                            } catch (RuntimeException ignored) { }
                        }
                    };
                    if (source.equals(media.source)) {
                        start.run();
                    } else {
                        changeMediaSourceInternal(source, false, false);
                        uiHandler.postDelayed(start, 400);
                    }
                }
            });
        }

        /** 1.0.7: 첫 화면용 "<그릴 언어>,<선택 auto|ko|en|es>"(동기). */
        @JavascriptInterface public String themeLanguage() {
            return ThemePrefs.language(HomeActivity.this) + "," + ThemePrefs.languageSetting(HomeActivity.this);
        }

        /** 테마 표시 언어 변경(ko/en/es). ThemePrefs(+SettingsBackup)에 저장하고 오버레이에도 전파한다. */
        @JavascriptInterface public void setLanguage(final String lang) {
            // 1.0.7: "auto" = 시스템(순정) 언어 따르기
            final String setting = "auto".equalsIgnoreCase(lang) ? "auto" : ThemePrefs.normalizeLanguage(lang);
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    ThemePrefs.setLanguage(HomeActivity.this, setting);
                    String norm = ThemePrefs.language(HomeActivity.this);
                    lastOverlayLanguage = norm;
                    if (pageReady && web != null) {
                        web.evaluateJavascript(
                            "window.K8Home && window.K8Home.languageChanged && window.K8Home.languageChanged("
                                + javascriptString(norm) + "," + javascriptString(setting) + ")", null);
                    }
                    NavBarService.notifyLanguageChanged(HomeActivity.this);
                    ClimateSheetService.notifyLanguageChanged(HomeActivity.this);
                    CornerService.notifyLanguageChanged(HomeActivity.this);
                }
            });
        }

        /** 진행 중인 멜론·지니 TUNE 점프를 취소한다. */
        @JavascriptInterface public void cancelStreamJump() {
            cancelInFlightStreamJump();
        }

        /** USB 음악 재생 목록의 특정 곡을 순정 원격 서비스(USBMUSIC_REMOTE_SERVICE)로 즉시 재생한다. */
        @JavascriptInterface public void selectUsbTrack(final String playListType, final String listKey,
                final String itemKey) {
            selectUsbTrackMode(playListType, listKey, itemKey, false);
        }

        @JavascriptInterface public void selectUsbTrackMode(final String playListType, final String listKey,
                final String itemKey, final boolean updateMain) {
            if (playListType == null || listKey == null || itemKey == null) return;
            final String pt = playListType.trim();
            if (pt.isEmpty() || listKey.isEmpty() || itemKey.isEmpty()
                    || pt.length() > 32 || listKey.length() > 512 || itemKey.length() > 512) return;
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    if ("usb".equals(media.source)) {
                        transport.playUsbTrack(pt, listKey, itemKey, updateMain);
                    } else {
                        changeMediaSource("usb", false);
                        uiHandler.postDelayed(new Runnable() {
                            @Override public void run() {
                                if (!isFinishing() && !isDestroyed()) transport.playUsbTrack(pt, listKey, itemKey, updateMain);
                            }
                        }, 280);
                    }
                }
            });
        }

        @JavascriptInterface public void toggleUsbShuffle() {
            UsbMusicClient.get(HomeActivity.this).toggleShuffle(null);
        }

        @JavascriptInterface public void toggleUsbRepeat() {
            UsbMusicClient.get(HomeActivity.this).toggleRepeat(null);
        }

        @JavascriptInterface public void seekUsb(final int ms) {
            UsbMusicClient.get(HomeActivity.this).seekTo(ms, null);
        }

        /**
         * 지금 USB 곡의 좋아요 상태 "1"/"0", 모르면 "". 곡 정보는 Java 가 가진 순정 방송 값(제목·가수·USB 태그 앨범)을
         * 그대로 써서 내비 재생 시트(NavBarService)와 같은 키로 묻는다. 순정 FavoriteSongManager 바인더(JavaBridge 스레드).
         */
        @JavascriptInterface public String usbThumbUp() {
            StockMedia m = media;
            if (!"usb".equals(m.source)) return "";
            int state = StockFavorite.usbState(HomeActivity.this, m.title, m.artist, m.usbAlbum);
            return state < 0 ? "" : String.valueOf(state);
        }

        /** USB 곡 좋아요 켜기/끄기(순정 USB 음악 '좋아요' 목록과 같은 저장소). 바꾼 뒤 상태를 돌려준다. */
        @JavascriptInterface public String setUsbThumbUp(boolean on) {
            StockMedia m = media;
            if (!"usb".equals(m.source)) return "";
            int state = StockFavorite.setUsb(HomeActivity.this, m.title, m.artist, m.usbAlbum, on);
            return state < 0 ? "" : String.valueOf(state);
        }

        /** 확인 팝업 승인 뒤에만 호출: 현재 USB 곡을 /Hidden_ 폴더로 이동해 숨긴다. */
        @JavascriptInterface public void hideUsbTrack() {
            UsbMusicClient.get(HomeActivity.this).hideCurrentTrack(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    if (playlist != null) playlist.invalidate("");
                    sendBroadcast(new Intent(StockMedia.REQUEST));
                }
            });
        }

        @JavascriptInterface public void radioTune(final boolean fm, final int kHz) {
            if (!radio.tune(fm, kHz)) runOnUiThread(new Runnable() {
                @Override public void run() { toast("이 주파수로 맞출 수 없습니다."); }
            });
        }

        @JavascriptInterface public void performAction(final String action) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    Trace.act("홈", action);
                    handleAction(action);
                }
            });
        }

        /** Writes one stock (5W) setting value. Only used while the theme's test switch is on. */
        @JavascriptInterface public void setStockSetting(final String key, final String value) {
            if (key == null || value == null) return;
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    writeStockSetting(key, value);
                }
            });
        }

        /** 고음/중음/저음(테마 단위 -10~10). "사운드 직접 변경" 스위치가 켜져 있을 때만 쓴다. */
        @JavascriptInterface public void setSoundTone(final int bass, final int middle, final int treble) {
            writeSound(new SoundWrite() {
                @Override public StockSound.Result run() { return StockSound.setTone(HomeActivity.this, bass, middle, treble); }
            });
        }

        /** 재생 팝업 사운드 모드 읽기(bt·usb·melon·genie·carplay·aa). */
        @JavascriptInterface public void requestSoundEffect(final String source) {
            soundEffect(source, -1);
        }

        /** 재생 팝업 사운드 모드 바꾸기(0 기본, 1 서라운드, 2 커스텀). "사운드 직접 변경" 스위치가 켜져 있을 때만. */
        @JavascriptInterface public void setSoundEffect(final String source, final int index) {
            if (index < 0 || index > 2) return;
            if (!ThemePrefs.soundWrite(HomeActivity.this)) {
                runOnUiThread(new Runnable() {
                    @Override public void run() { toast("사운드 직접 변경 스위치가 꺼져 있습니다."); }
                });
                return;
            }
            soundEffect(source, index);
        }

        /** 전후/좌우(테마 단위 -10~10). "사운드 직접 변경" 스위치가 켜져 있을 때만 쓴다. */
        @JavascriptInterface public void setSoundFadeBalance(final int fade, final int balance) {
            writeSound(new SoundWrite() {
                @Override public StockSound.Result run() { return StockSound.setFadeBalance(HomeActivity.this, fade, balance); }
            });
        }

        /** 퀵 컨트롤 상태 새로고침(백그라운드 스레드에서 VideoSetup/MicomAudio/VoiceMemo/Power 상태 조회). */
        @JavascriptInterface public void refreshQuickControl() {
            if (!isFinishing() && !isDestroyed() && quickControl != null) quickControl.refresh();
        }

        /** 퀵 컨트롤 화면 밝기 Auto 토글(5W VideoSetupManager). */
        @JavascriptInterface public void setQcBrightnessAuto(final boolean auto) {
            if (!isFinishing() && !isDestroyed() && quickControl != null) quickControl.setBrightnessAuto(auto);
        }

        /** 퀵 컨트롤 화면 밝기 슬라이더(1..100 -> 5W VideoSetupManager val * 10). commit=true 일 때만 폴백. */
        /** test150 / test154: 테마 주간(자동·항상 주간 모두)일 때 홈 지도 실제 밝기를 감지해 어두우면 밝게 보정한다. */
        @JavascriptInterface public void setHomeMapLight(final boolean on) {
            setHomeMapLightMode(on, on);
        }

        /** 1.0.46: 현재 시즌 테마(none/christmas/capybara/cheesecat/citypop/initiald)와 주간 톤을 홈 지도·미디어 브리지에 연동한다. */
        @JavascriptInterface public void setHomeThemeStyle(final String season, final boolean dayTone) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    if (mapMotion != null) mapMotion.setThemeStyle(season, dayTone);
                    homeSeason = season == null ? "none" : season;
                    homeThemeDay = dayTone;
                    io.github.k8home.bridge.net.CarBridgeService.setDayTone(homeThemeDay);
                    if (!emuThemeSet) {
                        android.content.SharedPreferences mp = getSharedPreferences("map2d", MODE_PRIVATE);
                        if (!homeSeason.equals(mp.getString("season", ""))) mp.edit().putString("season", homeSeason).apply();
                    }
                    if (map2dView != null) map2dView.setTheme(homeSeason);
                    if (bridgeStage != null) bridgeStage.applyTheme(homeSeason, homeThemeDay, homeBgMode);
                }
            });
        }

        /** 1.0.220: 내장 미디어 브리지 스테이지 표시·위치·테마를 동기화한다. */
        @JavascriptInterface public void setBridgeStageState(final boolean inPage, final boolean visible,
                final String season, final boolean dayTone, final String bgMode,
                final float topFrac, final float bottomFrac) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    homeSeason = season == null ? "none" : season;
                    homeThemeDay = dayTone;
                    io.github.k8home.bridge.net.CarBridgeService.setDayTone(homeThemeDay);
                    homeBgMode = bgMode == null ? "dark" : bgMode;
                    if (topFrac > 0.02f && topFrac < 0.30f) bridgeTopFrac = topFrac;
                    if (bottomFrac > 0.65f && bottomFrac <= 1.0f) bridgeBottomFrac = bottomFrac;
                    updateBridgeStage(inPage, visible);
                }
            });
        }

        /** 1.0.231: 홈에서 미디어를 누를 때 휴대폰이 미디어 브리지로 연결돼 있는지. */
        @JavascriptInterface public boolean bridgeConnected() {
            return io.github.k8home.bridge.net.CarBridgeService.isPhoneConnected();
        }

        /** 1.0.220: 미디어 브리지 내부 뒤로가기(폴더·검색)를 우선 처리한다. */
        @JavascriptInterface public boolean bridgeStageBack() {
            if (bridgeStage == null || !bridgeStageVisible) return false;
            final boolean[] handled = { false };
            final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (bridgeStage != null && bridgeStageVisible) handled[0] = bridgeStage.handleBack();
                    latch.countDown();
                }
            });
            try { latch.await(250L, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) { }
            return handled[0];
        }

        /** test154: Chrome 30 WebView 오버로드 충돌을 피하기 위해 2인자 메서드를 분리한다. */
        @JavascriptInterface public void setHomeMapLightMode(final boolean wantLight, final boolean hintNaviNight) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    // 1.0.13: wantLight = 테마 주간 톤(index.html syncHomeMapLight) → 공조 팝업·홈 통화 배너도 같은 톤으로
                    ClimateSheetService.setThemeDay(wantLight);
                    homeThemeDay = wantLight;
                    io.github.k8home.bridge.net.CarBridgeService.setDayTone(homeThemeDay);
                    if (homeCallBanner != null) homeCallBanner.setNight(!wantLight);
                    if (isFinishing() || isDestroyed()) return;
                    if (stockMapPreview != null) {
                        stockMapPreview.setWantLight(wantLight, hintNaviNight);
                    } else if (mapMotion != null) {
                        mapMotion.setDarkText(wantLight && hintNaviNight);
                    }
                    if (map2dView != null) map2dView.setDay(wantLight);
                    if (mapOverspeed != null) mapOverspeed.setDayMode(wantLight);
                    if (bridgeStage != null) bridgeStage.applyTheme(homeSeason, homeThemeDay, homeBgMode);
                    if (map2dShown()) syncHomeMapLight();
                }
            });
        }

        @JavascriptInterface public void setQcBrightness(final int level, final boolean commit) {
            if (!isFinishing() && !isDestroyed() && quickControl != null) quickControl.setBrightnessLevel(level, commit);
        }

        /** 퀵 컨트롤 내비게이션 안내 음성 볼륨(5W MicomAudioManager stream 3). commit=true 일 때만 폴백. */
        @JavascriptInterface public void setQcNaviVoice(final int level, final boolean commit) {
            if (!isFinishing() && !isDestroyed() && quickControl != null) quickControl.setNaviVoiceVolume(level, commit);
        }

        /** 퀵 컨트롤 내비게이션 안내 효과음 볼륨(5W MicomAudioManager stream 69). commit=true 일 때만 폴백. */
        @JavascriptInterface public void setQcNaviEffect(final int level, final boolean commit) {
            if (!isFinishing() && !isDestroyed() && quickControl != null) quickControl.setNaviEffectVolume(level, commit);
        }

        /** Bounds of the split widget's map page, or zeros when it is not on screen. */
        @JavascriptInterface public void updateSplitBounds(final int viewport, final int left, final int top,
                                                            final int width, final int height) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    float scale = viewport > 0 ? web.getWidth() / (float) viewport : 0;
                    int x = Math.round(left * scale), y = Math.round(top * scale);
                    int w = Math.min(Math.round(width * scale), web.getWidth() - x);
                    int h = Math.min(Math.round(height * scale), web.getHeight() - y);
                    if (scale <= 0 || left < 0 || top < 0 || w <= 0 || h <= 0) {
                        detachSplitMap();
                        splitSlot.setVisibility(View.GONE);
                        return;
                    }
                    // 1.0.24: 분할 칸도 내비 홈 위젯 화면을 쓰므로 홈 지도를 먼저 뗀다(떼는 신호가 패키지 단위라
                    // 나중에 떼면 새로 붙은 쪽까지 지워짐).
                    if (stockMapPreview != null) setHomeMapActive(false);
                    if (splitMapPreview == null) attachFreshSplitMap();
                    FrameLayout.LayoutParams bounds = new FrameLayout.LayoutParams(w, h);
                    bounds.leftMargin = x;
                    bounds.topMargin = y;
                    splitSlot.setLayoutParams(bounds);
                    splitSlot.setAlpha(splitFrameReady ? 1f : 0f);
                    splitSlot.setVisibility(View.VISIBLE);
                    splitMapPreview.setActive(activityResumed && hasWindowFocus());
                }
            });
        }

        private void applyMapSlotLayout() {
            if (mapW <= 0 || mapH <= 0) return;
            int relX = mapAbsX - clipX;
            int relY = mapAbsY - clipY;
            if (relX == appliedRelX && relY == appliedRelY && mapW == appliedW && mapH == appliedH) return;
            FrameLayout.LayoutParams bounds = new FrameLayout.LayoutParams(mapW, mapH);
            bounds.leftMargin = relX;
            bounds.topMargin = relY;
            mapSlot.setLayoutParams(bounds);
            appliedRelX = relX; appliedRelY = relY; appliedW = mapW; appliedH = mapH;
            if (mapW > 120 && mapH > 120) {
                String slotSig = mapW + "," + mapH;
                android.content.SharedPreferences mp = getSharedPreferences("map2d", MODE_PRIVATE);
                if (!slotSig.equals(mp.getString("slot", ""))) mp.edit().putString("slot", slotSig).apply();
            }
        }

        private void applyMapLiveVisibility() {
            if (mapSlot.getVisibility() == View.GONE) return;
            if (mapFade != null && mapFade.isRunning() && mapLiveVisible && !mapRevealWait) {
                if (mapSlot.getVisibility() != View.VISIBLE) mapSlot.setVisibility(View.VISIBLE);
                mapSlot.setTranslationX(mapTranslationX);   // 경계만 다시 온 것: 나타나는 페이드를 끊지 않는다
                return;
            }
            cancelMapFade();
            if (mapLiveVisible) {
                uiHandler.removeCallbacks(resumeMapAfterSwipe);
                if (mapSlot.getVisibility() != View.VISIBLE) mapSlot.setVisibility(View.VISIBLE);
                mapSlot.setTranslationX(mapTranslationX);
                mapSlot.setAlpha(mapRevealWait ? 0f : 1f);
                if (map2dView != null) map2dView.setSwipePaused(false);
            } else {
                uiHandler.removeCallbacks(resumeMapAfterSwipe);
                // 1.0.191: 스와이프 숨김 시 INVISIBLE + swipePaused=true 로 Android HWUI 가 투명 mapSlot 을 WebView 위에 알파 합성하지 않게 한다.
                if (map2dView != null) map2dView.setSwipePaused(true);
                mapSlot.setAlpha(0f);
                mapSlot.setTranslationX(-(web.getWidth() + 200f));
                if (mapSlot.getVisibility() != View.INVISIBLE) mapSlot.setVisibility(View.INVISIBLE);
            }
            if (mapOverspeed != null) {
                mapOverspeed.setHostActive(activityResumed && hasWindowFocus()
                    && mapSlot.getVisibility() == View.VISIBLE && mapLiveVisible);
            }
        }

        /** 넘김 중 순정 지도 미리보기(Surface)는 끄지 않고 표시만 숨겨 웹뷰 카드 스냅샷과 100% 칼싱크로 넘긴다. */
        @JavascriptInterface public void setMapLiveVisible(final boolean visible) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed() || mapSlot.getChildCount() == 0) return;
                    mapSlot.animate().cancel();
                    mapLiveVisible = visible;
                    applyMapLiveVisibility();
                }
            });
        }

        /** 1.0.194: 지금 보이는 웹 화면 이름(바로가기 때 막이 필요한지 판단). */
        @JavascriptInterface public void pageShown(String page) {
            webPage = page == null ? "" : page;
            if ("home".equals(webPage)) uiHandler.post(new Runnable() {
                @Override public void run() { if (activityResumed && !bootCovering()) scheduleBootShot(); }
            });
        }

        /** 1.0.204: 네이티브 60fps 덱 스와이프 상태·좌표 동기화. */
        @JavascriptInterface public void setDeckSwipeState(final int viewport, final float left, final float top,
                                                           final float width, final float height, final String page,
                                                           final String pagesCsv, final boolean canSwipe,
                                                           final int bgColor) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed() || homeSwipe == null || web == null || viewport <= 0) return;
                    float scale = web.getWidth() / (float) viewport;
                    int l = Math.max(0, (int) Math.floor(left * scale));
                    int t = Math.max(0, (int) Math.floor(top * scale));
                    int r = Math.min(web.getWidth(), (int) Math.ceil((left + width) * scale));
                    int b = Math.min(web.getHeight(), (int) Math.ceil((top + height) * scale));
                    homeSwipe.updateDeckState(l, t, Math.max(0, r - l), Math.max(0, b - t), page, pagesCsv, canSwipe, bgColor);
                }
            });
        }

        /** 웹 구석 표식의 지금 번호(0 = 없음). 화면 바꿈과 같은 때 부르므로 바로 적어 둔다. */
        @JavascriptInterface public void deckInk(int n) {
            HomeSwipeOverlay h = homeSwipe;
            if (h != null) h.deckInk = n;
        }

        /** 찍을 앱 목록 쪽의 확인 점 "웹 너비;x,y,색;…"(빈 글자 = 확인할 것 없음). deckPeekReady 바로 앞에 온다. */
        @JavascriptInterface public void deckArt(String points) {
            HomeSwipeOverlay h = homeSwipe;
            if (h != null) h.deckArt = points == null ? "" : points;
        }

        /** 길게 누름 타이머가 울릴 때 손가락이 아직 웹에 닿아 있는지(넘김이 가져갔거나 뗐으면 false). */
        @JavascriptInterface public boolean fingerDown() { return touchingHome; }

        @JavascriptInterface public void pageScriptsReady() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed() || web == null) return;
                    if (bootScriptsAt == 0) bootScriptsAt = SystemClock.elapsedRealtime();
                    pushedEarly = true;
                    pushFirstValues();
                }
            });
        }
        @JavascriptInterface public void deckBootReady() {
            deckBootReadyInfo("");
        }
        @JavascriptInterface public void deckBootReadyInfo(final String info) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    if (bootWebAt == 0 && bootCovering()) {
                        bootWebAt = SystemClock.elapsedRealtime();
                        if (info != null && !info.isEmpty()) bootWebSub = info;
                        uiHandler.removeCallbacks(bootGiveUp);
                        uiHandler.postDelayed(bootGiveUp, Math.min(BOOT_READY_MAX_MS, Math.max(0L, BOOT_COVER_MAX_MS - bootCover.ageMs())));
                    }
                    if (homeSwipe != null) homeSwipe.onWebBootReady();
                }
            });
        }
        @JavascriptInterface public void invalidateDeckCache(final String scope) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (!isFinishing() && !isDestroyed() && homeSwipe != null) homeSwipe.invalidateCache(scope);
                }
            });
        }

        @JavascriptInterface public void slideDeckPage(final String page) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed() || web == null) return;
                    if (homeSwipe != null && homeSwipe.slideTo(page)) return;
                    web.evaluateJavascript("window.K8Home && K8Home.slideDeckInWeb && K8Home.slideDeckInWeb("
                        + javascriptString(page) + ")", null);
                }
            });
        }

        @JavascriptInterface public void deckPageSnapped(final int seq) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (!isFinishing() && !isDestroyed() && homeSwipe != null) homeSwipe.onDeckPageSnapped(seq);
                }
            });
        }

        @JavascriptInterface public void deckPeekReady(final String page, final int seq) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (!isFinishing() && !isDestroyed() && homeSwipe != null) homeSwipe.onDeckPeekReady(page, seq);
                }
            });
        }

        @JavascriptInterface public void deckPeekRestored(final int seq) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (!isFinishing() && !isDestroyed() && homeSwipe != null) homeSwipe.onDeckPeekRestored(seq);
                }
            });
        }

        /** 1.0.205: 상세(미디어·설정·전화) ↔ 홈 네이티브 60fps 페이드 전환 준비. */
        @JavascriptInterface public void prepareDetailTransition(final String nextPage, final int seq) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    if (homeSwipe != null && homeSwipe.isActive()) homeSwipe.onSafetyCutoff();
                    if (map2dView != null) map2dView.setSwipePaused(true);
                    if (detailCover != null) {
                        detailCover.prepare(webPage, nextPage, seq);
                    } else if (pageReady && web != null) {
                        web.evaluateJavascript(
                            "window.K8Home && K8Home.commitDetailTransition && K8Home.commitDetailTransition("
                                + javascriptString(nextPage) + "," + seq + ")", null);
                    }
                }
            });
        }

        @JavascriptInterface public void detailTransitionReady(final int seq) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (!isFinishing() && !isDestroyed() && detailCover != null) detailCover.onReady(seq);
                }
            });
        }

        /** 1.0.194: 바로가기로 연 화면이 그려졌다. */
        @JavascriptInterface public void directReady(final int seq) {
            runOnUiThread(new Runnable() {
                @Override public void run() { if (seq == directSeq) hideDirectCover("ready"); }
            });
        }

        /** 테마가 다시 앞에 와 웹 화면이 그려졌다: 숨겨 둔 라이브 지도를 보인다. */
        @JavascriptInterface public void revealMap() {
            runOnUiThread(new Runnable() {
                @Override public void run() { HomeActivity.this.revealMap(); }
            });
        }

        /** 외부 앱 복귀 뒤 WebView가 2프레임 준비를 마쳤다: 네이티브 미세 슬라이드·페이드인을 시작한다. */
        @JavascriptInterface public void resumeReady() {
            runOnUiThread(new Runnable() {
                @Override public void run() { HomeActivity.this.playResumeAnim(); }
            });
        }

        /** 현재 순정 지도 미리보기 프레임을 JPEG 스냅샷으로 웹뷰(#home-map-snap)에 보낸다. */
        @JavascriptInterface public void captureMapSnapshot() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    pushMapSnapshot();
                }
            });
        }

        /** deck 영역에 맞춰 네이티브 지도 클립 경계를 고정한다(넘김 중 카드 테두리와 동일하게 잘림). */
        @JavascriptInterface public void setFuelNoticeBounds(final int viewport, final int left, final int top,
                                                              final int right, final int bottom) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed() || web == null || viewport <= 0) return;
                    float scale = web.getWidth() / (float) viewport;
                    fuelNotice.set((int) (left * scale), (int) (top * scale),
                            (int) Math.ceil(right * scale), (int) Math.ceil(bottom * scale));
                    mapClip.invalidate();
                    splitSlot.invalidate();
                }
            });
        }

        @JavascriptInterface public void setMapClip(final int viewport, final int left, final int top,
                                                    final int width, final int height) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed() || mapClip == null || viewport <= 0 || width <= 0 || height <= 0) return;
                    float scale = web.getWidth() / (float) viewport;
                    int x = Math.max(0, Math.round(left * scale));
                    int y = Math.max(0, Math.round(top * scale));
                    int w = Math.min(Math.round(width * scale), web.getWidth() - x);
                    int h = Math.min(Math.round(height * scale), web.getHeight() - y);
                    if (w <= 0 || h <= 0) return;
                    if (x != clipX || y != clipY || w != clipW || h != clipH) {
                        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
                        lp.leftMargin = x;
                        lp.topMargin = y;
                        mapClip.setLayoutParams(lp);
                        clipX = x; clipY = y; clipW = w; clipH = h;
                        applyMapSlotLayout();
                    }
                }
            });
        }

        /** 1.0.67: 현대 카드 모양 — 홈 지도 칸 위 두 모서리를 CSS 반지름(viewport 기준 px)만큼 둥글게 자른다. 0 이면 직각. */
        @JavascriptInterface public void setMapCorner(final int viewport, final float radius) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    float scale = viewport > 0 && web.getWidth() > 0 ? web.getWidth() / (float) viewport : 1.5f;
                    mapCornerPx = radius > 0f ? radius * scale : 0f;
                    mapSlot.invalidate();
                }
            });
        }

        @JavascriptInterface public void updateBounds(final int viewport, final float left, final float top,
                                                       final float width, final float height) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed() || mapSlot.getChildCount() == 0) return;
                    if (viewport <= 0 || width <= 0f || height <= 0f || left < 0f || top < 0f) {
                        mapSlot.animate().cancel();
                        setHomeMapActive(false);
                        mapTranslationX = 0f;
                        mapSlot.setTranslationX(0f);
                        mapSlot.setVisibility(View.GONE);
                        mapAbsX = mapAbsY = mapW = mapH = -1;
                        appliedRelX = appliedRelY = Integer.MIN_VALUE; appliedW = appliedH = -1;
                        return;
                    }
                    float scale = web.getWidth() / (float) viewport;
                    // 현대 카드에는 선이 없다. 웹뷰처럼 양쪽 끝을 반올림해 1화소 틈을 없앤다.
                    boolean rounded = mapCornerPx > 0f;
                    int x = rounded ? Math.round(left * scale) : (int) Math.ceil(left * scale);
                    int y = rounded ? Math.round(top * scale) : (int) Math.ceil(top * scale);
                    int right = Math.min(rounded ? Math.round((left + width) * scale)
                        : (int) Math.floor((left + width) * scale), web.getWidth());
                    int bottom = Math.min(Math.round((top + height) * scale), web.getHeight());
                    int w = right - x;
                    int h = bottom - y;
                    if (w <= 0 || h <= 0) {
                        mapSlot.animate().cancel();
                        setHomeMapActive(false);
                        mapTranslationX = 0f;
                        mapSlot.setTranslationX(0f);
                        mapSlot.setVisibility(View.GONE);
                        mapAbsX = mapAbsY = mapW = mapH = -1;
                        appliedRelX = appliedRelY = Integer.MIN_VALUE; appliedW = appliedH = -1;
                        return;
                    }
                    mapAbsX = idleMapX = x; mapAbsY = idleMapY = y; mapW = w; mapH = h;
                    applyMapSlotLayout();
                    if (mapSlot.getVisibility() == View.GONE) {
                        mapSlot.setVisibility(View.VISIBLE);
                    }
                    applyMapLiveVisibility();
                    if (splitMapPreview != null) detachSplitMap();   // 1.0.24: 같은 위젯 화면을 쓰는 분할 칸 지도 먼저
                    setHomeMapActive(activityResumed && hasWindowFocus());
                }
            });
        }

        /** 홈 화면 좌우 넘김 중 레이아웃·미리보기 재시작 없이 지도 슬롯 위치만 가로로 옮긴다. */
        @JavascriptInterface public void setMapOffset(final int viewport, final float dx) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed() || mapSlot.getChildCount() == 0) return;
                    mapSlot.animate().cancel();
                    float px = (viewport <= 0 || dx == 0f) ? 0f : dx * (web.getWidth() / (float) viewport);
                    mapTranslationX = px;
                    mapSlot.setTranslationX(px);
                }
            });
        }

        /** 손을 뗀 뒤 웹뷰 CSS 전환과 같은 ease-out 곡선으로 네이티브 지도 슬롯을 한 번에 미끄러뜨린다. */
        @JavascriptInterface public void animateMapOffset(final int viewport, final int fromDx, final int toDx,
                                                          final int durationMs) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (isFinishing() || isDestroyed() || mapSlot.getChildCount() == 0) return;
                    mapSlot.animate().cancel();
                    float scale = viewport > 0 ? web.getWidth() / (float) viewport : 0f;
                    float fromPx = fromDx * scale;
                    float toPx = toDx * scale;
                    mapSlot.setTranslationX(fromPx);
                    mapTranslationX = toPx;
                    if (durationMs <= 0) {
                        mapSlot.setTranslationX(toPx);
                        return;
                    }
                    mapSlot.animate()
                        .translationX(toPx)
                        .setDuration(durationMs)
                        .setInterpolator(MAP_EASE_OUT)
                        .start();
                }
            });
        }
    }

    /**
     * The native split map sits above the page, so it reads the widget gestures itself: a tap opens the
     * stock navigation, a swipe right closes the split screen, a vertical swipe changes the widget.
     */
    private final class SplitGestures implements View.OnTouchListener {
        private float startX, startY;
        private boolean fired;

        @Override public boolean onTouch(View view, android.view.MotionEvent event) {
            int action = event.getActionMasked();
            float density = getResources().getDisplayMetrics().density;
            if (action == android.view.MotionEvent.ACTION_DOWN) {
                startX = event.getRawX();
                startY = event.getRawY();
                fired = false;
            } else if (action == android.view.MotionEvent.ACTION_MOVE && !fired) {
                float dx = event.getRawX() - startX, dy = event.getRawY() - startY;
                float swipeSlop = 32 * density;
                if (Math.abs(dx) >= swipeSlop || Math.abs(dy) >= swipeSlop) {
                    String gesture = Math.abs(dx) > Math.abs(dy)
                        ? (dx > 0 ? "right" : "left") : (dy < 0 ? "up" : "down");
                    fired = true;
                    if (pageReady) web.evaluateJavascript("window.K8Home.splitGesture('" + gesture + "')", null);
                }
            } else if (action == android.view.MotionEvent.ACTION_UP && !fired) {
                float dx = event.getRawX() - startX, dy = event.getRawY() - startY;
                float tapSlop = 32 * density;
                String gesture = Math.abs(dx) < tapSlop && Math.abs(dy) < tapSlop ? "tap"
                    : Math.abs(dx) > Math.abs(dy) ? (dx > 0 ? "right" : "left") : (dy < 0 ? "up" : "down");
                if ("tap".equals(gesture)) handleAction("navi");
                else if (pageReady) web.evaluateJavascript("window.K8Home.splitGesture('" + gesture + "')", null);
            } else if (action == android.view.MotionEvent.ACTION_CANCEL) {
                fired = false;
            }
            return true;
        }
    }

    private void handleAction(String action) {
        if (action == null) return;
        if ("exit".equals(action)) {
            finish();
        } else if ("navi".equals(action)) {
            openNavigation(true);
        } else if ("nav-search".equals(action)) {
            openNavigationCommand(StockNavigation.SEARCH);
        } else if (action.startsWith("cmp:") && action.length() > 4) {
            // 사용자가 만든 바로가기 타일(앱 목록 › 바로가기 추가). 활동 → 같은 패키지 런처 순으로 연다.
            ComponentName target = ComponentName.unflattenFromString(action.substring(4));
            if (target == null || !(open(target) || openActivity(target) || openPackage(target.getPackageName()))) {
                toast("바로가기 앱을 열 수 없습니다. 삭제 후 다시 등록해 주세요.");
            }
        } else if (action.startsWith("pkg:") && action.length() > 4) {
            // Stock app tiles in the all-apps screen; only installed packages with a launcher entry open.
            if (!openPackage(action.substring(4))) toast("이 차에서 해당 순정 앱을 열 수 없습니다.");
        } else if ("nav-petrol".equals(action) || "nav-parking".equals(action)) {
            // Nearby list from the navi; if it does not come up, fall back to the navi search screen.
            final String nearby = "nav-petrol".equals(action) ? StockNavigation.NEARBY_PETROL : StockNavigation.NEARBY_PARKING;
            StockNavigation.request(this, nearby);
            web.postDelayed(new Runnable() {
                @Override public void run() {
                    if (!StockNavigation.MAP.equals(StockNavigation.foreground(HomeActivity.this))) {
                        openNavigationCommand(StockNavigation.SEARCH);
                    }
                }
            }, 1500);
        } else if ("nav-current".equals(action)) {
            if (openNavigation(true)) StockNavigation.requestWhenMapOpens(this, StockNavigation.CURRENT_POSITION);
        } else if ("phone-messages".equals(action)) {
            if (!open(new ComponentName(STOCK_PHONE, "com.android.contacts.MessageListActivity")) && !open(StockApps.PHONE)) {
                toast("이 기기에서 순정 메시지 화면을 열 수 없습니다.");
            }
        } else if ("phone-history".equals(action) || "phone-contacts".equals(action)) {
            String phoneAction = "phone-history".equals(action) ? "android.bluetooth.intent.action.RECENT_CALLS"
                : "com.android.contacts.action.LIST_CONTACTS_WITH_PHONES";
            if (!open(new Intent(phoneAction).setPackage(STOCK_PHONE)) && !open(StockApps.PHONE)) {
                toast("이 기기에서 순정 전화 화면을 열 수 없습니다.");
            }
        } else if ("stock-memos".equals(action)) {
            if (!open(new ComponentName("com.daudio.app.voicememo", "com.daudio.app.voicememo.MainActivity"))) {
                toast("순정 음성 메모를 열 수 없습니다.");
            }
        } else if (action.startsWith("source-direct-")) {
            // ccNC bottom tabs: change the audio source in place; open the stock player only if refused.
            String source = action.substring("source-direct-".length());
            if (!"nature".equals(source)) {
                pendingNatureIndex = -1;
                uiHandler.removeCallbacks(applyPendingNature);
            }
            changeMediaSource(source, true);
        } else if ("k8-resync".equals(action)) {
            pushAllToPage();
            lastMapSnapAt = 0;
            pushMapSnapshot();
        } else if ("media-refresh".equals(action)) {
            sendBroadcast(new Intent(StockMedia.REQUEST));
        } else if ("media-resync".equals(action)) {
            // 1.0.120: 화면에서 바꾼 음원을 순정이 확인해 주지 않음 → 지금 아는 실제 재생 정보를 다시 보내고 순정에도 다시 묻는다.
            syncMedia();
            sendBroadcast(new Intent(StockMedia.REQUEST));
        } else if ("media-player".equals(action)) {
            if ("aa".equals(media.source)) openProjectionScreen("aa");   // AA 음악은 AA 화면에서 연다
            else if ("carplay".equals(media.source)) openProjectionScreen("carplay");   // CarPlay 음악은 CarPlay 화면에서 연다
            else if (!StockApps.openPlayer(this, media.source)) toast("순정 플레이어를 열 수 없습니다.");
        } else if ("nav-home".equals(action) || "nav-work".equals(action)) {
            savedPlace("nav-home".equals(action) ? "home" : "work", false);
        } else if ("nav-home-edit".equals(action) || "nav-work-edit".equals(action)) {
            savedPlace("nav-home-edit".equals(action) ? "home" : "work", true);
        } else if ("media-prev".equals(action)) {
            io.github.k8home.bridge.net.CarBridgeService.WifiAudioMedia wa =
                io.github.k8home.bridge.net.CarBridgeService.currentWifiAudio();
            io.github.k8home.bridge.net.CarBridgeContract.Actions ba =
                wa != null ? io.github.k8home.bridge.net.CarBridgeService.getLocalActions() : null;
            if (ba != null) ba.sendControl("prev", wa.pkg, 0L);
            else sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
        } else if ("media-next".equals(action)) {
            io.github.k8home.bridge.net.CarBridgeService.WifiAudioMedia wa =
                io.github.k8home.bridge.net.CarBridgeService.currentWifiAudio();
            io.github.k8home.bridge.net.CarBridgeContract.Actions ba =
                wa != null ? io.github.k8home.bridge.net.CarBridgeService.getLocalActions() : null;
            if (ba != null) ba.sendControl("next", wa.pkg, 0L);
            else sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT);
        } else if ("media-toggle".equals(action) || "media-play".equals(action) || "media-pause".equals(action)) {
            io.github.k8home.bridge.net.CarBridgeService.WifiAudioMedia wa =
                io.github.k8home.bridge.net.CarBridgeService.currentWifiAudio();
            io.github.k8home.bridge.net.CarBridgeContract.Actions ba =
                wa != null ? io.github.k8home.bridge.net.CarBridgeService.getLocalActions() : null;
            if (ba != null) {
                ba.sendControl("toggle", wa.pkg, 0L);
            } else {
                int key = "media-play".equals(action) ? KeyEvent.KEYCODE_MEDIA_PLAY
                    : "media-pause".equals(action) ? KeyEvent.KEYCODE_MEDIA_PAUSE : KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
                sendMediaKey(key);
            }
        } else if ("volume-up".equals(action) || "volume-down".equals(action) || "volume-mute".equals(action)) {
            adjustVolume(action);
        } else if ("bluetooth-enable".equals(action)) {
            if (!open(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))) {
                openSettingsPanel(Settings.ACTION_BLUETOOTH_SETTINGS, "블루투스");
            }
        } else if ("brightness-up".equals(action) || "brightness-down".equals(action)) {
            if (quickControl != null) quickControl.stepBrightness("brightness-up".equals(action) ? 10 : -10);
        } else if ("brightness-reset".equals(action)) {
            if (quickControl != null) quickControl.setBrightnessAuto(true);
        } else if ("settings-date".equals(action)) {
            openSettingsPanel(Settings.ACTION_DATE_SETTINGS, "날짜/시간");
        } else if ("settings-language".equals(action)) {
            openSettingsPanel(Settings.ACTION_LOCALE_SETTINGS, "언어");
        } else if ("settings-keyboard".equals(action)) {
            openSettingsPanel(Settings.ACTION_INPUT_METHOD_SETTINGS, "키보드");
        } else if (action.startsWith("memo-")) {
            memos.action(action);
        } else if ("photo-standby".equals(action) || "photo-split".equals(action)) {
            choosePhoto("photo-standby".equals(action) ? STANDBY_PHOTO : SPLIT_PHOTO);
        } else if ("stock-frame".equals(action) || "stock-frame-reload".equals(action)) {
            refreshStockFrame("stock-frame-reload".equals(action));
        } else if ("photo-profile0".equals(action) || "photo-profile1".equals(action)) {
            choosePhoto("photo-profile0".equals(action) ? DRIVER_ONE_PHOTO : DRIVER_TWO_PHOTO);
        } else if ("auto-start-toggle".equals(action)) {
            boolean on = !ThemePrefs.autoStart(this);
            ThemePrefs.setAutoStart(this, on);
            syncFlags();
            toast(on ? "시동 후 자동 실행을 켰습니다." : "시동 후 자동 실행을 껐습니다.");
        } else if ("extension-bar".equals(action) || "extension-widgets".equals(action)) {
            Intent settings = SplitExtension.settings(this, "extension-widgets".equals(action));
            if (settings == null || !open(settings)) toast("확장팩 설정을 열 수 없습니다.");
        } else if ("nav-bar-toggle".equals(action)) {
            if (SplitExtension.hasBar()) return;
            boolean on = !ThemePrefs.navBar(this);
            ThemePrefs.setNavBar(this, on);
            if (!on) {
                stopService(new Intent(this, NavBarService.class));
                NavBarService.dropPrewarmed();
            } else {
                NavBarService.prewarm(getApplicationContext());
            }
            NavBarService.notifyOverlayPrefsChanged(this);
            CornerService.sync(this);   // 내비 하단바 자동 켜기 감시도 이 서비스가 한다
            syncFlags();
            toast(on ? "테마에서 지도를 열면 하단바 시험이 시작됩니다." : "순정 하단줄을 사용합니다.");
        } else if ("map2d-toggle".equals(action)) {
            boolean on = !ThemePrefs.map2d(this);
            ThemePrefs.setMap2d(this, on);
            applyMap2dSetting();
            syncFlags();
            toast(on ? "직접 그린 2D 지도를 시험합니다." : "순정 홈 지도를 사용합니다.");
        } else if ("corners-toggle".equals(action)) {
            boolean on = !ThemePrefs.corners(this);
            ThemePrefs.setCorners(this, on);
            CornerService.sync(this);
            syncFlags();
            toast(on ? "순정 화면에도 하단 버튼을 띄웁니다." : "순정 화면의 하단 버튼을 껐습니다.");
        } else if ("stock-settings-write-toggle".equals(action)) {
            ThemePrefs.setStockWrite(this, false);
            syncFlags();
            if (pageReady) {
                web.evaluateJavascript("window.K8Home.stockWriteChanged(false)", null);
            }
            toast("순정 설정은 읽기만 합니다. 바꾸려면 순정 설정 화면을 여세요.");
        } else if ("lyrics-toggle".equals(action)) {
            ThemePrefs.setLyrics(this, !ThemePrefs.lyrics(this));
            if (!ThemePrefs.lyrics(this)) visibleLyricsKey = "";
            syncFlags();
            NavBarService.notifyOverlayPrefsChanged(this);
        } else if ("sound-write-toggle".equals(action)) {
            boolean on = !ThemePrefs.soundWrite(this);
            ThemePrefs.setSoundWrite(this, on);
            syncFlags();
            if (quickControl != null) syncQuickControl(quickControl.snapshot());
            toast(on ? "퀵 컨트롤에서 내비 안내 음량·효과음 음량을 바로 바꿉니다."
                    : "퀵 컨트롤의 안내 음량은 순정 사운드 설정에서 바꿉니다.");
        } else if ("quick-write-toggle".equals(action)) {
            boolean on = !ThemePrefs.quickWrite(this);
            ThemePrefs.setQuickWrite(this, on);
            syncFlags();
            if (quickControl != null) syncQuickControl(quickControl.snapshot());
            toast(on ? "퀵 컨트롤(화면 끄기·밝기·안내 음량·음성 메모·후석 취침)을 5W 순정 기능으로 직접 제어합니다."
                    : "퀵 컨트롤 직접 제어를 껐습니다. 누르면 해당 순정 화면으로 이동합니다.");
        } else if ("nav-bar-always-toggle".equals(action)) {
            if (SplitExtension.hasBar()) return;
            boolean on = !ThemePrefs.navBarAlways(this);
            ThemePrefs.setNavBarAlways(this, on);
            syncFlags();
            toast(on ? "순정 내비에서 하단바를 늘 보입니다. 지도를 누르면 나오는 단추는 하단바에 나옵니다."
                    : "지도를 누르면 하단바를 잠깐 내리고 순정 하단줄을 보입니다.");
        } else if ("side-climate-toggle".equals(action)) {
            if (SplitExtension.hasBar()) return;
            String cur = ThemePrefs.sideClimateMode(this);
            String next = "off".equals(cur) ? "rail" : "rail".equals(cur) ? "align" : "off";
            ThemePrefs.setSideClimateMode(this, next);
            syncFlags();
            NavBarService.notifyOverlayPrefsChanged(this);
            toast("rail".equals(next) ? "분할화면 열림 시 우측 공조바(94px)를 표시하고 하단바 비율을 전환합니다."
                    : "align".equals(next) ? "HMG 공조바 연동: 하단바 나우플레이바와 분할 경계(1280px)만 맞춥니다."
                    : "사이드 공조바를 끄고 기본 전체 하단바(1920px)로 돌아갑니다.");
        } else if ("call-popup-mode-toggle".equals(action)) {
            String cur = ThemePrefs.callPopupMode(this);
            String next = "banner".equals(cur) ? "split" : "split".equals(cur) ? "off" : "banner";
            ThemePrefs.setCallPopupMode(this, next);
            syncFlags();
            NavBarService.notifyOverlayPrefsChanged();
            toast("split".equals(next) ? "전화 수신·발신을 분할 화면 전체 카드로 표시합니다."
                    : "off".equals(next) ? "테마 전화 팝업을 끄고 HMG 분할위젯·순정 화면을 사용합니다."
                    : "전화 수신·발신을 위쪽 배너(받기·끊기)로 표시합니다.");
        } else if ("voice-overlay-toggle".equals(action)) {
            boolean on = !ThemePrefs.voiceOverlay(this);
            ThemePrefs.setVoiceOverlay(this, on);
            syncFlags();
            NavBarService.notifyOverlayPrefsChanged();
            toast(on ? "음성명령 시작·인식 중 상단 가운데 팝업을 표시합니다."
                    : "음성명령 상단 팝업을 껐습니다.");
        } else if ("nav-aa-split-mode-toggle".equals(action)) {
            String cur = ThemePrefs.navAaSplitMode(this);
            String next = "keep".equals(cur) ? "navi-full-aa-split" : "navi-full-aa-split".equals(cur) ? "remember" : "keep";
            ThemePrefs.setNavAaSplitMode(this, next);
            if (!"keep".equals(next)) CornerService.sync(this);
            syncFlags();
            toast("navi-full-aa-split".equals(next) ? "내비는 전체화면, 안드로이드 오토는 분할화면으로 자동 전환합니다."
                    : "remember".equals(next) ? "내비와 안드로이드 오토의 마지막 분할화면 상태를 각각 기억합니다."
                    : "내비·AA 분할화면 자동 전환을 껐습니다(기본 유지).");
        } else if ("track-popup-mode-toggle".equals(action)) {
            String cur = ThemePrefs.trackPopupMode(this);
            String next = "top".equals(cur) ? "off" : "top";
            ThemePrefs.setTrackPopupMode(this, next);
            if ("top".equals(next)) PopupGuardService.start(this);
            syncFlags();
            toast("top".equals(next) ? "순정 우측 팝업을 차단하고 상단 ccNC 곡 알림 배너를 표시합니다."
                    : "상단 곡 알림 배너를 껐습니다(우측 팝업 차단만 유지).");
        } else if ("climate-swipe-toggle".equals(action)) {
            boolean on = !ThemePrefs.climateSwipe(this);
            ThemePrefs.setClimateSwipe(this, on);
            syncFlags();
            NavBarService.notifyClimateSwipeChanged(this);
            toast(on ? "화면 아래에서 위로 스와이프해 공조 팝업을 엽니다."
                    : "하단 위로 스와이프 공조 팝업을 껐습니다.");
        } else if ("custom-key-home-toggle".equals(action)) {
            boolean on = !ThemePrefs.customKeyHome(this);
            ThemePrefs.setCustomKeyHome(this, on);
            if (on) PopupGuardService.start(this);
            syncFlags();
            toast(on ? "즐겨찾기 버튼: 짧게 ccNC 테마 · 길게 순정 5W 홈"
                    : "즐겨찾기 버튼 홈 전환을 껐습니다.");
        } else if ("media-key-hub-toggle".equals(action)) {
            boolean on = !ThemePrefs.mediaKeyHub(this);
            ThemePrefs.setMediaKeyHub(this, on);
            if (on) PopupGuardService.start(this);
            syncFlags();
            toast(on ? "MEDIA 버튼: 짧게 ccNC 미디어 허브 · 길게 순정 5W 미디어"
                    : "MEDIA 버튼 가로채기를 껐습니다.");
        } else if ("setup-key-settings-toggle".equals(action)) {
            boolean on = !ThemePrefs.setupKeySettings(this);
            ThemePrefs.setSetupKeySettings(this, on);
            if (on) PopupGuardService.start(this);
            syncFlags();
            toast(on ? "SETUP 버튼: 짧게 ccNC 설정 · 길게 순정 5W 설정"
                    : "SETUP 버튼 연동을 껐습니다.");
        } else if ("home-settings".equals(action)) {
            if (!open(new Intent("android.settings.HOME_SETTINGS"))) {
                toast("이 기기에서 홈 화면 설정을 열 수 없습니다.");
            }
        } else if ("configure".equals(action)) {
            new AlertDialog.Builder(this).setTitle("바로가기 설정")
                .setItems(LABELS, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int index) {
                        chooseApp(index, false);
                    }
                })
                .setNegativeButton("닫기", null).show();
        } else if ("androidauto".equals(action)) {
            openProjectionScreen(projectionKind());   // 순정 Android Auto / CarPlay 화면 바로(폰 프로젝션 설정 아님)
        } else if ("climate-sheet".equals(action)) {
            ClimateSheetService.open(this);   // test66 시트·공조 팝업(하단 가운데에서 위로 쓸기)
        } else if ("stock-climate".equals(action)) {
            if (!openActivity(StockApps.CLIMATE) && !openPackage("com.hkmc.telematics.service.apps.climate")) {
                toast("순정 공조 화면을 열 수 없습니다.");
            }
        } else if ("stock-weather".equals(action)) {
            // 1.0.9: 순정 날씨(Kia Connect, com.hkmc.telematics.Weather) 화면. 분할 화면 날씨 위젯이 여는 것과 같은 활동.
            StockApps.openWeather(this);   // 1.0.19: 내보내지 않은 활동 → 안 되면 도우미가 연다
        } else if ("stock-hev".equals(action)) {
            if (!open(StockApps.HEV) && !openActivity(StockApps.HEV) && !openPackage("com.hkmc.daudio.app.hev2")
                    && !open(new Intent("com.mobis.intent.action.EV_SHORTCUT"))
                    && !openPackage("com.hkmc.daudio.app.ev")
                    && !openPackage("com.mobis.app.ev")) {
                toast("순정 전기차/하이브리드 앱을 열 수 없습니다.");
            }
        } else if ("settings-bt-messages".equals(action)) {
            if (!openActivity(StockApps.BT_MESSAGE_SETTINGS) && !openActivity(StockApps.BLUETOOTH_SETTINGS)) {
                showSettingsFallback("메시지 수신 필터 설정");
            }
        } else if ("settings-bt-reply".equals(action)) {
            if (!openActivity(StockApps.BT_PREDEFINE_MSG) && !openActivity(StockApps.BLUETOOTH_SETTINGS)) {
                showSettingsFallback("자동 회신 메시지");
            }
        } else if ("settings-bt-switch".equals(action)) {
            if (!openActivity(StockApps.BT_SWITCH_AUDIO) && !openActivity(StockApps.BLUETOOTH_SETTINGS)) {
                showSettingsFallback("블루투스 오디오 전환");
            }
        } else if ("settings-bt-info".equals(action)) {
            if (!openActivity(StockApps.BT_SYSTEM_INFO) && !openActivity(StockApps.BLUETOOTH_SETTINGS)) {
                showSettingsFallback("시스템 블루투스 정보");
            }
        } else if ("settings-storage".equals(action)) {
            if (!open(StockApps.GENERAL_STORAGE) && !openActivity(StockApps.GENERAL_STORAGE) && !openActivity(StockApps.GENERAL)) {
                openSettingsRoot();
            }
        } else if ("settings-manual".equals(action)) {
            if (!openActivity(StockApps.WEB_MANUAL) && !openActivity(StockApps.GENERAL)) {
                openSettingsRoot();
            }
        } else if ("settings-digitalframe".equals(action)) {
            if (!openActivity(StockApps.THEME_DIGITAL_FRAME) && !open(StockApps.THEME) && !openActivity(StockApps.THEME)) {
                openSettingsRoot();
            }
        } else if ("settings-bluelight-time".equals(action)) {
            if (!openActivity(StockApps.DISPLAY_BLUELIGHT_TIME) && !openActivity(StockApps.DISPLAY)) {
                openSettingsPanel(Settings.ACTION_DISPLAY_SETTINGS, "블루라이트");
            }
        } else if ("qc-back-to-map".equals(action)) {
            // 1.0.15: 지도에서 연 퀵 컨트롤을 닫음(위로 밀기·닫기 단추·뒤로) → 순정 지도로 돌아간다.
            Log.i("K8Home", "quick control from map closed: reopen map");
            openNavigation(true);
        } else if (action.startsWith("split-stock:")) {
            setStockSplit("split-stock:1".equals(action));
        } else if ("qc-display-off".equals(action)) {
            if (quickControl != null) quickControl.turnDisplayOff();
        } else if ("qc-navi-voice-mute".equals(action)) {
            if (quickControl != null) quickControl.toggleNaviVoiceMute();
        } else if ("qc-navi-effect-mute".equals(action)) {
            if (quickControl != null) quickControl.toggleNaviEffectMute();
        } else if ("qc-voice-memo".equals(action)) {
            if (quickControl != null) quickControl.toggleVoiceMemo();
        } else if ("qc-rear-sleep".equals(action)) {
            if (quickControl != null) quickControl.toggleRearSleep();
        } else if ("qc-wifi".equals(action)) {
            if (quickControl != null) quickControl.toggleWifi();
        } else if ("qc-wifi-settings".equals(action)) {
            openWifiSettings();
        } else if ("bug-mark".equals(action)) {   // 1.0.151: 상단 "버그 기록"
            BugMark.report(this, "home", new Runnable() {
                @Override public void run() { logThemeStateForDiagnostics(); }
            });
        } else if ("blackbox-toggle".equals(action)) {
            final boolean on = !ThemePrefs.blackBox(this);
            new Thread(new Runnable() {
                @Override public void run() {
                    final boolean done = (on ? "on" : "off").equals(MediaKeys.setBlackBox(on));
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            if (done) ThemePrefs.setBlackBox(HomeActivity.this, on);
                            syncFlags();
                            toast(!done ? "도우미가 응답하지 않아 바꾸지 못했습니다."
                                : on ? "로그 블랙박스를 켰습니다." : "로그 블랙박스를 껐습니다. 버그를 되짚기 어려워집니다.");
                        }
                    });
                }
            }, "k8-blackbox").start();
        } else if ("drivelog-toggle".equals(action)) {
            final boolean on = !ThemePrefs.driveLog(this);
            ThemePrefs.setDriveLog(this, on);
            DriveLog.setOn(on);
            if (!on) new Thread(new Runnable() { @Override public void run() { DriveLog.clear(); } }, "k8-drive-clear").start();
            syncFlags();
            toast(on ? "주행 기록을 켰습니다. 차 안에만 저장됩니다." : "주행 기록을 끄고 지웠습니다.");
        } else if ("save-drive".equals(action)) {
            toast("주행 기록을 USB에 저장하는 중…");
            if (map2dView != null) map2dView.flushDriveLog();
            new Thread(new Runnable() {
                @Override public void run() {
                    SystemClock.sleep(300);   // 방금 넘긴 마지막 줄까지 파일에 쓰이게
                    final String reply = MediaKeys.saveDriveLog(HomeActivity.this);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            toast(reply.startsWith("ok ") ? "주행 기록을 USB에 저장했습니다. 위치가 들어 있으니 공개된 곳에 올리지 마세요."
                                : "none".equals(reply) ? "아직 저장할 주행 기록이 없습니다."
                                : "fail no-usb".equals(reply) ? "USB를 찾지 못했습니다. USB를 꽂고 다시 눌러 주세요."
                                : "주행 기록을 저장하지 못했습니다. USB를 확인하고 다시 눌러 주세요.");
                        }
                    });
                }
            }, "k8-save-drive").start();
        } else if ("audio-probe".equals(action)) {
            if (activityResumed && hasWindowFocus() && !isFinishing()) {
                if (audioProbe == null) audioProbe = new AudioProbe(this);
                audioProbe.show();
            }
        } else if ("save-log".equals(action)) {
            if (!savingLog.compareAndSet(false, true)) {
                toast("아직 저장하고 있습니다. USB를 빼지 말고 기다려 주세요.");
                return;
            }
            toast("진단 로그를 USB에 저장하고 있습니다. 최대 1분쯤 걸리니 USB를 빼지 마세요.");
            new Thread(new Runnable() {
                @Override public void run() {
                    String said = "fail";
                    try {
                        Trace.dump();
                        NavBarService.logBarEventsForDiagnostics();
                        logThemeStateForDiagnostics();
                        try {
                            int ww = web != null ? web.getWidth() : 0;
                            int wh = web != null ? web.getHeight() : 0;
                            String vehReport = VehicleDiagReport.collect(
                                HomeActivity.this, homeBody, hybrid, vehicle, climate, vehicleSpeed, ww, wh);
                            MediaKeys.pushVehicleReport(vehReport);
                        } catch (Throwable t) {
                            Log.w("K8Diag", "vehicle report failed", t);
                        }
                        try { MediaKeys.pushCanDump(CanDump.collect()); }   // 1.0.196: 다른 차와 비교할 CAN 기록(약 6초, 읽기만)
                        catch (Throwable t) { Log.w("K8Diag", "can dump failed", t); }
                        said = MediaKeys.saveDiagnosticLog(HomeActivity.this);
                    } finally { savingLog.set(false); }
                    final String reply = said;
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (reply.startsWith("ok")) {
                                String rest = reply.length() > 2 ? reply.substring(2).trim() : "";
                                int sp = rest.indexOf(' ');
                                String where = sp > 0 ? rest.substring(0, sp).trim() : (rest.isEmpty() ? "USB" : rest);
                                String fname = sp > 0 ? rest.substring(sp + 1).trim() : "K8-ccNC-log";
                                toast("USB(" + where + ") 최상위에 " + fname + " 파일을 저장했습니다.");
                            } else if (reply.startsWith("local ")) {
                                String rest = reply.substring(6).trim();
                                int sp = rest.indexOf(' ');
                                String fname = sp > 0 ? rest.substring(0, sp).trim() : rest;
                                if (rest.endsWith(" no-usb")) {
                                    toast("USB가 없어 기기(/sdcard/K8Home/" + fname + ")에 저장했습니다.");
                                } else {
                                    toast("USB 쓰기에 실패해 기기(/sdcard/K8Home/" + fname + ")에 저장했습니다.");
                                }
                            } else if ("busy".equals(reply)) {
                                toast("아직 저장하고 있습니다. USB를 빼지 말고 기다려 주세요.");
                            } else if ("timeout".equals(reply)) {
                                toast("저장이 오래 걸리고 있습니다. USB를 빼지 말고 1분 뒤에 파일이 생겼는지 확인해 주세요.");
                            } else if (reply.isEmpty()) {
                                toast("도우미가 없어 로그를 저장하지 못했습니다. NEMESIS 묶음으로 설치해 주세요.");
                            } else if ("fail no-usb".equals(reply)) {
                                toast("USB를 찾지 못했습니다. USB를 꽂고 다시 눌러 주세요.");
                            } else {
                                toast("진단 로그 저장에 실패했습니다(" + reply + "). USB를 확인하고 다시 눌러 주세요.");
                            }
                        }
                    });
                }
            }, "save-log").start();
        } else {
            for (int i = 0; i < SHORTCUTS.length; i++) {
                if (!SHORTCUTS[i].equals(action)) continue;
                String lbl = "connect".equals(action) && "hyundai".equals(HeadUnitInfo.vehicleBrand(this))
                    ? "마이현대" : LABELS[i];
                if (!openSaved(action) && !openDefaultShortcut(action, lbl)) toast(lbl + " 화면을 열 수 없습니다.");   // 앱 고르는 창은 차에서 먹통처럼 보여 띄우지 않는다
                return;
            }
        }
    }

    private boolean openSaved(String action) {
        ComponentName saved = ComponentName.unflattenFromString(shortcuts.getString(action, ""));
        return saved != null && open(saved);
    }

    private boolean openDefaultShortcut(String action, String label) {
        switch (action) {
            case "media":
                return open(StockApps.MEDIA);
            case "phone":
                return open(StockApps.PHONE);
            case "radio":
                return open(StockApps.RADIO);
            case "settings":
                return open(StockApps.SETTINGS) || open(new Intent(Settings.ACTION_SETTINGS));
            case "settings-general":
                // 순정 일반 설정 활동(com.android.generalsettings/.GeneralSettings)을 먼저 연다.
                if (openActivity(StockApps.GENERAL)) return true;
                return openSettingsRoot();
            case "settings-car":
                if (open(StockApps.VEHICLE) || openActivity(StockApps.VEHICLE) || openPackage("com.hkmc.software.vehiclesetting")) return true;
                showSettingsFallback(label);
                return true;
            case "settings-nav":
                openNavigationCommand(StockNavigation.SETTINGS);
                return true;
            case "settings-sound":
                if (openActivity(StockApps.SOUND)) return true;
                return openSettingsPanel(Settings.ACTION_SOUND_SETTINGS, label);
            case "settings-devices":
                if (openActivity(StockApps.BLUETOOTH_SETTINGS)) return true;
                return openSettingsPanel(Settings.ACTION_BLUETOOTH_SETTINGS, label);
            case "projection":
                openConnectedProjection();
                return true;
            case "settings-display":
                if (openActivity(StockApps.DISPLAY)) return true;
                return openSettingsPanel(Settings.ACTION_DISPLAY_SETTINGS, label);
            case "settings-profile":
                if (open(StockApps.PROFILE) || openActivity(StockApps.PROFILE)) return true;
                showSettingsFallback(label);
                return true;
            case "settings-voice":
                showSettingsFallback(label);
                return true;
            case "settings-buttons":
                if (openActivity(StockApps.BUTTONS) || openPackage("com.android.buttonsettings")) return true;
                showSettingsFallback(label);
                return true;
            case "settings-cluster":
                if (open(StockApps.VEHICLE) || openActivity(StockApps.VEHICLE)) return true;
                showSettingsFallback(label);
                return true;
            case "voicememo":
                return open(StockApps.VOICE_MEMO) || openActivity(StockApps.VOICE_MEMO) || openPackage("com.daudio.app.voicememo");
            case "connect":
                return openActivity(StockApps.KIA_CONNECT) || openPackage("com.hkmc.telematics.apps.Vrm.main");
            case "alerts":
                return open(new Intent(StockApps.NOTIFICATIONS_ACTION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    || openActivity(StockApps.NOTIFICATIONS);
            case "source-fm":
            case "source-am":
                return openSaved("radio") || StockApps.openRadioBand(this, "source-fm".equals(action));
            case "source-bt":
                return StockApps.openPlayer(this, "bt");
            case "source-usb":
                return StockApps.openPlayer(this, "usb");
            case "source-nature":
                return open(StockApps.NATURE) || open(StockApps.MEDIA);
            case "source-melon":
                return StockApps.openPlayer(this, "melon");
            case "source-genie":
                return StockApps.openPlayer(this, "genie");
            case "nemesis":
                return open(new Intent(Intent.ACTION_MAIN)
                    .setClassName("com.nemesis.manager", "com.nemesis.manager.MainActivity"));
            case "nemesis-mydrive":
                return open(new ComponentName("io.github.k8ecs.hu", "io.github.k8ecs.hu.HuActivity"));
            case "nemesis-youtube":
                return open(new ComponentName("org.smarttube.stable",
                    "com.liskovsoft.smartyoutubetv2.tv.ui.main.SplashActivity"));
            default:
                return false;
        }
    }

    private boolean openSettingsRoot() {
        return openSaved("settings") || open(StockApps.SETTINGS) || open(new Intent(Settings.ACTION_SETTINGS));
    }

    private boolean openPackage(String packageName) {
        Intent launch = getPackageManager().getLaunchIntentForPackage(packageName);
        if (launch != null && open(launch)) return true;
        ComponentName fallback = stockPackageComponent(packageName);
        return fallback != null && (open(fallback) || openActivity(fallback));
    }

    /** 런처 인텐트가 누락되었거나 지연되는 5W 순정 패키지의 확인된 활동 폴백. */
    private static ComponentName stockPackageComponent(String packageName) {
        if ("com.daudio.app.dvrs".equals(packageName)) return StockApps.DVRS;
        if ("com.android.rear_care".equals(packageName)) return StockApps.REAR_CARE;
        if ("com.daudio.av.app.dmb".equals(packageName)) return StockApps.DMB;
        if ("com.daudio.av.app.usbvideo".equals(packageName)) return StockApps.USB_VIDEO;
        if ("com.android.themesettings".equals(packageName)) return StockApps.THEME;
        if ("com.hkmc.daudio.app.hev2".equals(packageName)) return StockApps.HEV;
        if ("com.hkmc.telematics.apps.Vrm.main".equals(packageName)) return StockApps.KIA_CONNECT;
        if ("com.hkmc.telematics.service.apps.climate".equals(packageName)) return StockApps.CLIMATE;
        if ("com.daudio.app.voicememo".equals(packageName)) return StockApps.VOICE_MEMO;
        return null;
    }

    private boolean openSettingsPanel(String action, String label) {
        if (!open(new Intent(action))) showSettingsFallback(label);
        return true;
    }

    /** 순정 5W Wi-Fi 설정(com.hkmc.wifisettings/.WifiClientSettings) 우선 진입, 미존재 시 안드로이드 Wi-Fi 설정 폴백. */
    private void openWifiSettings() {
        if (open(new Intent(StockApps.WIFI_PICK_ACTION).setComponent(StockApps.WIFI_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) return;
        if (openActivity(StockApps.WIFI_SETTINGS)) return;
        if (open(new Intent(StockApps.WIFI_PICK_ACTION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) return;
        openSettingsPanel(Settings.ACTION_WIFI_SETTINGS, "Wi-Fi");
    }

    /** 해당 순정 화면이 없을 때: 묻는 창(차에서 먹통처럼 보임) 없이 순정 설정 첫 화면을 바로 연다. */
    private void showSettingsFallback(String label) {
        if (openSettingsRoot()) toast("순정 설정에서 '" + label + "' 항목을 선택하세요.");
        else toast("순정 설정 앱을 열 수 없습니다.");
    }

    /**
     * Like the stock home: a connected Android Auto / CarPlay opens its screen (through the system-uid helper,
     * the activities are not exported), otherwise the stock phone projection settings.
     */
    private void openConnectedProjection() {
        ProjectionState.Snapshot snap = ProjectionState.read(getSharedPreferences(ProjectionState.PREFS, MODE_PRIVATE));
        String which = "";
        if (snap.isConnectedWithMedia(media.source)) {
            which = snap.displayKind(media.source);
        }
        if (which.isEmpty()) {
            if (!open(StockApps.PROJECTION)) openPackage(ProjectionState.PKG_CARPLAY);
            return;
        }
        openProjectionScreen(which);
    }

    /** 지금 연결된 폰 프로젝션(동시/교차 연결 시 최신 활성 쪽 우선, 모두 해제되면 기본 "aa" 원복). */
    private String projectionKind() {
        ProjectionState.Snapshot snap = ProjectionState.read(getSharedPreferences(ProjectionState.PREFS, MODE_PRIVATE));
        return snap.displayKind(media.source);
    }

    /** 지금 연결된 폰 프로젝션 여부(무선 AA 시각 효과 완화 및 홈/앱스 카드 연결 상태 표시용). */
    private boolean isProjectionConnected() {
        ProjectionState.Snapshot snap = ProjectionState.read(getSharedPreferences(ProjectionState.PREFS, MODE_PRIVATE));
        return snap.isConnectedWithMedia(media.source);
    }

    private String lastProjectionScript = "";
    private void syncProjection() {
        if (!pageReady || isDestroyed() || web == null) return;
        String kind = projectionKind();
        boolean connected = isProjectionConnected();
        String script = "window.K8Home && window.K8Home.projectionChanged && window.K8Home.projectionChanged('"
            + kind + "'," + connected + ")";
        if (script.equals(lastProjectionScript)) return;
        lastProjectionScript = script;
        evalJs(script);
    }

    /** 부팅 전 이미 연결된 CarPlay 를 놓치지 않도록 백그라운드에서 DiPOManager.isDiPOActivated() 를 1회 보조 확인한다. */
    private void probeStockCarPlayAsync() {
        Handler worker = controlsWorker();
        if (worker == null) return;
        worker.post(new Runnable() {
            @Override public void run() {
                Boolean active = ProjectionState.queryStockCarPlayActivated(HomeActivity.this);
                if (Boolean.TRUE.equals(active)) {
                    ProjectionState.Snapshot cur = ProjectionState.read(getSharedPreferences(ProjectionState.PREFS, MODE_PRIVATE));
                    if (!cur.carplayConnected) {
                        ProjectionState.recordConnectionEvent(HomeActivity.this, ProjectionState.KIND_CARPLAY, true);
                    }
                }
            }
        });
    }

    // PopupGuardService(같은 프로세스)가 연결 방송을 받아 저장하면 타일을 바로 바꾼다.
    private final SharedPreferences.OnSharedPreferenceChangeListener projectionListener =
        new SharedPreferences.OnSharedPreferenceChangeListener() {
            @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
                uiHandler.post(new Runnable() {
                    @Override public void run() { syncProjection(); }
                });
            }
        };

    /** "aa" / "carplay" through the system-uid helper; the stock projection settings when the helper is missing. */
    private void openProjectionScreen(final String which) {
        new Thread(new Runnable() {
            @Override public void run() {
                SharedPreferences prefs = getSharedPreferences(ProjectionState.PREFS, MODE_PRIVATE);
                String reply = MediaKeys.openProjection(which);
                // test141: CarPlay 카드 실패 제보 → 어떤 화면을 어떤 근거로 열었는지 남긴다(차 진단 로그에 포함).
                Log.i("K8Home", "projection open " + which + " package=" + prefs.getString("package", "")
                    + " active=" + prefs.getString(ProjectionState.KEY_ACTIVE_KIND, "")
                    + " aa=" + prefs.getBoolean(ProjectionState.KEY_AA_CONNECTED, false)
                    + " cp=" + prefs.getBoolean(ProjectionState.KEY_CARPLAY_CONNECTED, false)
                    + " helper=" + (reply.isEmpty() ? "none" : reply));
                if ("ok".equals(reply)) {
                    // 폰이 연결돼 있지 않으면 AA/CarPlay 화면이 바로 닫혀 테마로 돌아온다(실차): 그땐 순정 연결 설정을 연다.
                    try { Thread.sleep(1500); } catch (InterruptedException ignored) { }
                    if (!activityResumed) {
                        Log.i("K8Home", "projection open " + which + ": screen stayed");
                        return;
                    }
                } else if (ProjectionState.KIND_CARPLAY.equals(which)) {
                    // 도우미 미응답 시 순정 CarPlay 단축 인텐트로 1회 직접 진입 시도
                    final boolean[] directOk = new boolean[1];
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (!activityResumed || isFinishing() || isDestroyed()) return;
                            Intent sc = new Intent("com.hkmc.intent.action.DIPO_CUSTOM_SHORTCUT")
                                .setPackage(ProjectionState.PKG_CARPLAY)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            directOk[0] = open(sc) || openPackage(ProjectionState.PKG_CARPLAY);
                        }
                    });
                    try { Thread.sleep(800); } catch (InterruptedException ignored) { }
                    if (directOk[0] && !activityResumed) {
                        Log.i("K8Home", "projection open carplay: direct shortcut stayed");
                        return;
                    }
                }
                Log.i("K8Home", "projection open " + which + ": back on theme -> stock connection settings");
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        // 1.0.11: 도우미 답을 기다리는 사이 다른 화면(내비 등)으로 갔으면 연결 설정을 덮어 띄우지 않는다
                        if (!activityResumed || isFinishing() || isDestroyed()) return;
                        if (!open(StockApps.PROJECTION)) openPackage(ProjectionState.PKG_CARPLAY);
                    }
                });
            }
        }, "k8-projection").start();
    }

    private boolean openNavigation(final boolean withBar) {
        // 1.0.206: 순정 내비 Activity 를 먼저 시작해 ActivityManager 전환과 onPause 가 NavBarService.onCreate 에 막히지 않게 한다.
        boolean opened = EmuStock.useFakeNavi(this) ? EmuStock.openNavi(this) : open(StockNavigation.MAP);
        if (!opened) {
            toast("이 기기에서 순정 내비게이션을 열 수 없습니다.");
            return false;
        }
        if (withBar && ThemePrefs.navBar(this)) {
            uiHandler.post(new Runnable() {
                @Override public void run() {
                    if (isDestroyed()) return;
                    try {
                        startService(new Intent(HomeActivity.this, NavBarService.class).setAction(NavBarService.OPENED_MAP));
                    } catch (RuntimeException e) {
                        toast("하단바를 시작할 수 없습니다. 순정 하단줄을 사용합니다.");
                    }
                }
            });
        }
        return true;
    }

    /**
     * 홈 화면 '우리 집' / '회사' 원형 버튼 처리.
     * - 이미 등록되어 있고 짧게 누르면(forceEdit=false): 팝업 없이 순정 내비로 즉시 길안내를 시작한다.
     * - 미등록 상태이거나 1초 이상 꾹 눌렀을 때(forceEdit=true): 등록/변경 선택 창을 연다.
     */
    private void savedPlace(final String key, boolean forceEdit) {
        final String label = "home".equals(key) ? "우리 집" : "회사";
        final String latitude = shortcuts.getString("place-" + key + "-lat", "");
        final String longitude = shortcuts.getString("place-" + key + "-lon", "");
        final String name = shortcuts.getString("place-" + key + "-name", label);
        boolean saved = !latitude.isEmpty() && !longitude.isEmpty();
        if (!forceEdit && saved) {
            startSavedPlaceGuidance(label, name, latitude, longitude);
            return;
        }
        editSavedPlace(key, label, saved, name, latitude, longitude);
    }

    private void startSavedPlaceGuidance(String label, String name, String latitude, String longitude) {
        if (!StockNavigation.routeTo(this, name, latitude, longitude)) {
            toast("순정 내비가 경로 요청을 받지 않았습니다.");
            return;
        }
        String shown = name == null || name.isEmpty() || name.equals(label)
            ? label : label + "(" + name + ")";
        toast(shown + " 길안내를 시작합니다.");
        if (ThemePrefs.navBar(this)) {
            try {
                startService(new Intent(this, NavBarService.class).setAction(NavBarService.OPENED_MAP));
            } catch (RuntimeException ignored) {
            }
        }
        // NaviOpenAPIRecevier가 자체적으로 NaviApp을 전면으로 올린다. 600ms 뒤에도 홈에 남아 있으면 직접 연다.
        uiHandler.postDelayed(new Runnable() {
            @Override public void run() {
                if (activityResumed && !isDestroyed()) openNavigation(false);
            }
        }, 600);
    }

    private void editSavedPlace(final String key, final String label, final boolean saved,
            final String savedName, final String savedLat, final String savedLon) {
        final StockNavigation.Place currentDest = readCurrentDestination();
        final StockNavigation.Place stockSpecial = StockNavigation.stockSpecialPlace(this, key);
        StockRoute.Snapshot data = route == null ? null : route.snapshot();
        final String hereLat = data == null ? "" : StockNavigation.degrees(data.curLat);
        final String hereLon = data == null ? "" : StockNavigation.degrees(data.curLon);
        final String hereName = data == null || data.road == null || data.road.isEmpty() ? label : data.road;

        final ArrayList<String> items = new ArrayList<>();
        final ArrayList<Runnable> actions = new ArrayList<>();

        if (currentDest != null && currentDest.hasCoords()) {
            final String destName = currentDest.displayName(label);
            items.add((saved ? "현재 안내 목적지로 변경 (" : "현재 안내 목적지로 등록 (") + destName + ")");
            actions.add(new Runnable() {
                @Override public void run() {
                    savePlace(key, destName, currentDest.latitude, currentDest.longitude);
                    toast(label + "을(를) '" + destName + "'(으)로 저장했습니다.");
                }
            });
        }

        if (stockSpecial != null && stockSpecial.hasCoords()) {
            final String spName = stockSpecial.displayName(label);
            String spInfo = stockSpecial.address.isEmpty() || stockSpecial.address.equals(spName)
                ? spName : spName + " · " + stockSpecial.address;
            items.add("순정 내비 등록 위치 불러오기 (" + spInfo + ")");
            actions.add(new Runnable() {
                @Override public void run() {
                    savePlace(key, spName, stockSpecial.latitude, stockSpecial.longitude);
                    toast(label + "을(를) 순정 내비 등록 위치('" + spName + "')(으)로 저장했습니다.");
                }
            });
        }

        items.add("순정 내비 검색으로 " + (saved ? "변경" : "등록"));
        actions.add(new Runnable() {
            @Override public void run() {
                pendingPlaceKey = key;
                pendingPlaceTries = 0;
                pendingPlacePrevCoord = currentDest != null && currentDest.hasCoords()
                    ? (currentDest.latitude + "," + currentDest.longitude) : "";
                toast("순정 내비에서 길안내를 시작한 뒤 홈으로 돌아오면 " + label + "(으)로 자동 저장됩니다.");
                openNavigationCommand(StockNavigation.SEARCH);
            }
        });

        if (!hereLat.isEmpty() && !hereLon.isEmpty()) {
            items.add("지금 현재 위치로 " + (saved ? "변경" : "등록"));
            actions.add(new Runnable() {
                @Override public void run() {
                    savePlace(key, hereName, hereLat, hereLon);
                    toast(label + "을(를) 지금 위치로 저장했습니다.");
                }
            });
        }

        if (saved) {
            items.add("지금 바로 길안내 시작 (" + savedName + ")");
            actions.add(new Runnable() {
                @Override public void run() {
                    startSavedPlaceGuidance(label, savedName, savedLat, savedLon);
                }
            });
            items.add(label + " 등록 해제");
            actions.add(new Runnable() {
                @Override public void run() {
                    shortcuts.edit()
                        .remove("place-" + key + "-lat")
                        .remove("place-" + key + "-lon")
                        .remove("place-" + key + "-name")
                        .apply();
                    syncSavedPlaces();
                    toast(label + " 등록을 해제했습니다.");
                }
            });
        }

        String title = saved ? (label + " 변경 · " + savedName) : (label + " 목적지 등록");
        new AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(items.toArray(new CharSequence[items.size()]), new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int which) {
                    if (which >= 0 && which < actions.size()) actions.get(which).run();
                }
            })
            .setNegativeButton("닫기", null)
            .show();
    }

    private StockNavigation.Place readCurrentDestination() {
        StockNavigation.Place fromProvider = StockNavigation.currentDestination(this);
        if (fromProvider != null && fromProvider.hasCoords()) return fromProvider;
        StockRoute.Snapshot data = route == null ? null : route.snapshot();
        if (data == null) return null;
        String lat = StockNavigation.degrees(data.destLat);
        String lon = StockNavigation.degrees(data.destLon);
        if (lat.isEmpty() || lon.isEmpty()) return null;
        return new StockNavigation.Place(data.destination, data.address, lat, lon);
    }

    private void savePlace(String key, String name, String latitude, String longitude) {
        String label = "home".equals(key) ? "우리 집" : "회사";
        String cleanName = name == null || name.trim().isEmpty() ? label : name.trim();
        shortcuts.edit()
            .putString("place-" + key + "-lat", latitude)
            .putString("place-" + key + "-lon", longitude)
            .putString("place-" + key + "-name", cleanName)
            .apply();
        syncSavedPlaces();
    }

    private int pendingPlaceTries;
    private final Runnable retryPendingPlace = new Runnable() {
        @Override public void run() { if (!isDestroyed()) checkPendingSavedPlace(); }
    };

    private void checkPendingSavedPlace() {
        if (pendingPlaceKey.isEmpty()) return;
        uiHandler.removeCallbacks(retryPendingPlace);
        // 내비에서 길안내를 시작하지 않고 돌아오면 목적지 표엔 예전 목적지가 남아 있다: 안내 중일 때만 저장한다.
        // 길 정보는 테마가 다시 보일 때 들어오므로 1.5초씩 4번(6초) 기다려 본다.
        StockRoute.Snapshot guide = route == null ? null : route.snapshot();
        if (guide == null || !guide.active) {
            if (++pendingPlaceTries <= 4) uiHandler.postDelayed(retryPendingPlace, 1500);
            else { pendingPlaceKey = ""; pendingPlacePrevCoord = ""; pendingPlaceTries = 0; }
            return;
        }
        pendingPlaceTries = 0;
        String key = pendingPlaceKey;
        String prevCoord = pendingPlacePrevCoord;
        pendingPlaceKey = "";
        pendingPlacePrevCoord = "";
        StockNavigation.Place current = readCurrentDestination();
        if (current == null || !current.hasCoords()) return;
        String nowCoord = current.latitude + "," + current.longitude;
        if (!prevCoord.isEmpty() && prevCoord.equals(nowCoord)) return;
        String label = "home".equals(key) ? "우리 집" : "회사";
        String name = current.displayName(label);
        savePlace(key, name, current.latitude, current.longitude);
        toast(label + "을(를) '" + name + "'(으)로 등록했습니다. 이제 짧게 누르면 바로 길안내를 시작합니다.");
    }

    private void syncSavedPlaces() {
        if (!pageReady) return;
        boolean homeSaved = !shortcuts.getString("place-home-lat", "").isEmpty()
            && !shortcuts.getString("place-home-lon", "").isEmpty();
        boolean workSaved = !shortcuts.getString("place-work-lat", "").isEmpty()
            && !shortcuts.getString("place-work-lon", "").isEmpty();
        String homeName = shortcuts.getString("place-home-name", "");
        String workName = shortcuts.getString("place-work-name", "");
        String script = "window.K8Home.savedPlacesChanged("
            + homeSaved + "," + javascriptString(homeName) + ","
            + workSaved + "," + javascriptString(workName) + ")";
        if (script.equals(lastSavedPlacesScript)) return;
        lastSavedPlacesScript = script;
        evalJs(script);
    }

    private void openNavigationCommand(String action) {
        if (openNavigation(false)) {
            boolean subCmd = StockNavigation.SEARCH.equals(action)
                || StockNavigation.SETTINGS.equals(action)
                || StockNavigation.MENU.equals(action)
                || StockNavigation.NEARBY_PETROL.equals(action)
                || StockNavigation.NEARBY_PARKING.equals(action);
            if (subCmd && ThemePrefs.navBar(this)) {
                try {
                    startService(new Intent(this, NavBarService.class).setAction(NavBarService.SEARCHING_MAP));
                } catch (RuntimeException ignored) {
                    toast("순정 내비 화면을 사용합니다.");
                }
            }
            StockNavigation.requestWhenMapOpens(this, action);
        }
    }

    private void cancelInFlightStreamJump() {
        boolean wasActive = streamJumpActive;
        streamJumpSeq.incrementAndGet();
        streamJumpActive = false;
        if (!wasActive) return;
        try {
            streamJumpExec.execute(new Runnable() {
                @Override public void run() { MediaKeys.cancelStreamingJump(); }
            });
        } catch (RuntimeException ignored) { }
    }

    private void changeMediaSource(final String source, final boolean fallback) {
        changeMediaSourceInternal(source, fallback, true);
    }

    private void changeMediaSourceInternal(final String source, final boolean fallback, boolean cancelJump) {
        if (cancelJump) cancelInFlightStreamJump();
        uiHandler.removeCallbacks(usbProbeTask);
        if ("usb".equals(source)) {
            uiHandler.postDelayed(usbProbeTask, 450);
            uiHandler.postDelayed(usbProbeTask, 1200);
        }
        mediaWork.submit("source", new Runnable() {
            @Override public void run() {
                if ("usb".equals(source) && StockRadio.usbUnavailable(HomeActivity.this)) {
                    uiHandler.post(new Runnable() {
                        @Override public void run() {
                            uiHandler.removeCallbacks(usbProbeTask);
                            if (isFinishing() || isDestroyed()) return;
                            toast("USB 기기가 연결되어 있지 않습니다.");
                            if (pageReady) web.evaluateJavascript("window.K8Home.sourceRefused && window.K8Home.sourceRefused('usb')", null);
                            syncMedia();
                        }
                    });
                    return;
                }
                if (!StockRadio.changeSource(HomeActivity.this, source) && fallback) {
                    uiHandler.post(new Runnable() {
                        @Override public void run() {
                            if (activityResumed && !isFinishing() && !isDestroyed()) handleAction("source-" + source);
                        }
                    });
                }
            }
        });
    }

    private final Runnable usbProbeTask = new Runnable() {
        @Override public void run() {
            if (!isFinishing() && !isDestroyed() && coverArt != null && "usb".equals(media.source)) {
                coverArt.probeUsbNow();
            }
        }
    };

    private void sendMediaKey(int key) {
        cancelInFlightStreamJump();
        transport.play(media.source, key);
        if (StockMedia.isStreaming(media.source)) {
            // 멜론·지니: 누른 상태를 바로 Java 쪽에도 반영(다음 시간 방송이 옛 상태로 되돌리지 않게)하고,
            // 0.7초 뒤 순정에 위젯 전체를 다시 달라고 해 실제 playstate 로 맞춘다(test98).
            StockMedia hinted = media.withPlayHint();
            if (hinted != media) {
                media = hinted;
                uiHandler.removeCallbacks(syncMediaSoon);
                uiHandler.postDelayed(syncMediaSoon, 40);
            }
            scheduleStreamWidgetRefresh();
        } else if (StockMedia.isProjection(media.source) || StockMedia.isProjection(StockMedia.modeOwner())) {
            // 1.0.110(이슈 #11): CarPlay/AA 곡 넘김 직후 순정이 새 메타데이터를 지연·누락할 때 위젯 갱신 재요청.
            scheduleStreamWidgetRefresh();
        }
    }

    // 멜론·지니 LTE 버퍼링(1.5~5초) 뒤에도 새 곡 제목·가수를 놓치지 않게 다단계 재요청(실제 새 제목 수신 시 즉시 취소).
    private static final long[] STREAM_WIDGET_RETRY_MS = { 350L, 1100L, 2300L, 3800L, 5500L };
    private int streamWidgetRetryStep = -1;
    private long lastStreamRolloverReqAt = 0L;

    private void scheduleStreamWidgetRefresh() {
        uiHandler.removeCallbacks(requestStreamWidget);
        streamWidgetRetryStep = 0;
        uiHandler.postDelayed(requestStreamWidget, STREAM_WIDGET_RETRY_MS[0]);
    }

    private void cancelStreamWidgetRefresh() {
        streamWidgetRetryStep = -1;
        uiHandler.removeCallbacks(requestStreamWidget);
    }

    private final Runnable requestStreamWidget = new Runnable() {
        @Override public void run() {
            if (isFinishing() || isDestroyed() || streamWidgetRetryStep < 0
                    || streamWidgetRetryStep >= STREAM_WIDGET_RETRY_MS.length) {
                streamWidgetRetryStep = -1;
                return;
            }
            if (!StockMedia.needsWidgetRefresh(media.source) && !StockMedia.needsWidgetRefresh(StockMedia.modeOwner())) {
                streamWidgetRetryStep = -1;
                return;
            }
            if (streamWidgetRetryStep == 0) {
                Log.i("K8Media", "widget refresh request src=" + media.source + " owner=" + StockMedia.modeOwner());
            }
            // sendBroadcast 는 ActivityManager 바인더 호출: UI 스레드 밖에서(검수 test98)
            final Context app = getApplicationContext();
            MediaWork.HANDLER.post(new Runnable() {
                @Override public void run() {
                    try { app.sendBroadcast(new Intent(StockMedia.REQUEST)); } catch (RuntimeException ignored) { }
                }
            });
            int prevStep = streamWidgetRetryStep;
            streamWidgetRetryStep = prevStep + 1;
            if (streamWidgetRetryStep < STREAM_WIDGET_RETRY_MS.length) {
                long delta = STREAM_WIDGET_RETRY_MS[streamWidgetRetryStep] - STREAM_WIDGET_RETRY_MS[prevStep];
                uiHandler.postDelayed(this, Math.max(200L, delta));
            }
        }
    };

    private boolean open(ComponentName component) {
        return StockApps.open(this, component);
    }

    /** 순정 설정 활동(런처 등록이 없는 것)을 직접 연다. */
    private boolean openActivity(ComponentName component) {
        return StockApps.openActivity(this, component);
    }

    private boolean open(Intent intent) {
        return StockApps.open(this, intent);
    }

    private void chooseApp(final int index, final boolean launch) {
        PackageManager pm = getPackageManager();
        List<ResolveInfo> entries = new ArrayList<>(pm.queryIntentActivities(
            new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0));
        Collections.sort(entries, new ResolveInfo.DisplayNameComparator(pm));
        final List<ComponentName> components = new ArrayList<>();
        List<CharSequence> names = new ArrayList<>();
        int selected = -1;
        String saved = shortcuts.getString(SHORTCUTS[index], "");
        for (ResolveInfo entry : entries) {
            if (entry.activityInfo == null || !entry.activityInfo.exported
                || getPackageName().equals(entry.activityInfo.packageName)) continue;
            ComponentName component = new ComponentName(entry.activityInfo.packageName, entry.activityInfo.name);
            if (components.contains(component)) continue;
            if (saved.equals(component.flattenToString())) selected = components.size();
            components.add(component);
            names.add(entry.loadLabel(pm));
        }
        if (components.isEmpty()) {
            toast("이 기기에 선택할 수 있는 앱이 없습니다.");
            return;
        }
        new AlertDialog.Builder(this).setTitle(LABELS[index] + " 앱 선택")
            .setSingleChoiceItems(names.toArray(new CharSequence[0]), selected, new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int choice) {
                    ComponentName component = components.get(choice);
                    shortcuts.edit().putString(SHORTCUTS[index], component.flattenToString()).apply();
                    dialog.dismiss();
                    if (launch && !open(component)) toast("선택한 앱을 열 수 없습니다.");
                }
            })
            .setNeutralButton("연결 해제", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int choice) {
                    shortcuts.edit().remove(SHORTCUTS[index]).apply();
                }
            })
            .setNegativeButton("취소", null).show();
    }

    /** 잘 안 찍히는 값(날씨·통신·라디오·지도 경로·차속·주행)을 블랙박스에 남긴다. 배경 스레드에서. */
    private void logThemeStateForDiagnostics() {
        logWeatherForDiagnostics();
        StockMedia.logUsbEventsForDiagnostics();
        Log.i("K8Diag", "radio " + RadioSchedule.get(HomeActivity.this).diagnostics());
        // 1.0.143(이슈 #19): 홈 지도 경로 판정 흐름·차속 나눗수·주행 통계 원시값(평균 연비 '–' 판별)
        Map2dView.logRouteEventsForDiagnostics();
        if (vehicleSpeed != null) Log.i("K8Diag", "speed " + vehicleSpeed.diagnostics());
        try { Log.i("K8Diag", "trip " + StockBody.readTrip(HomeActivity.this)); }
        catch (RuntimeException | LinkageError e) { Log.i("K8Diag", "trip failed " + e); }
    }

    private void toast(String message) {
        Toast.makeText(this, UiText.t(this, message), Toast.LENGTH_SHORT).show();
    }

    private static boolean themeUsesKey(KeyEvent event) {
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_DEL: case KeyEvent.KEYCODE_FORWARD_DEL:
            case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER: case KeyEvent.KEYCODE_TAB:
            case KeyEvent.KEYCODE_SPACE: case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN:
                return true;
            default:
                return event.isPrintingKey() || event.getKeyCode() == KeyEvent.KEYCODE_UNKNOWN;   // 글자판이 보내는 문자열 키
        }
    }

    /**
     * 핸들 곡 넘기기·재생 키(166 이전, 167 다음, 91 재생/정지)는 테마가 받지 않는다.
     * 차의 키 분배기는 앞 화면이 키를 "처리했다"고 하면 블루투스 플레이어로 넘기지 않는데, WebView 가 이 키를 처리한 것으로
     * 돌려줘 테마가 앞에 있을 때 핸들·도우미 곡 넘기기가 모두 먹혔다(실차 2026-11-23 logcat: isViewHandled=true).
     */
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if ((code == CustomKeyGuard.KEYCODE_SHORTCUT_CUSTOM
                || code == CustomKeyGuard.KEYCODE_SHORTCUT_MEDIA
                || code == CustomKeyGuard.KEYCODE_SHORTCUT_SETUP)
                && CustomKeyGuard.handleActivityKey(this, event)) {
            return true;
        }
        if (code == MediaKeys.WHEEL_PREVIOUS || code == MediaKeys.WHEEL_NEXT || code == MediaKeys.WHEEL_PLAY_PAUSE) {
            // 곡 넘기기 키면 순정 팝업이 1~1.5초 뒤 뜬다: 지금부터 닫기 창을 연다.
            if (code != MediaKeys.WHEEL_PLAY_PAUSE && event.getAction() == KeyEvent.ACTION_DOWN) {
                MediaKeys.cancelStockPopup(this, media.source);
                // 1.0.110(이슈 #11): CarPlay/AA/스트리밍 재생 중 핸들 키 곡 넘김 시 메타데이터 고정 방지용 다단계 위젯 재요청.
                if (StockMedia.needsWidgetRefresh(media.source) || StockMedia.needsWidgetRefresh(StockMedia.modeOwner())) {
                    scheduleStreamWidgetRefresh();
                }
            }
            return false;
        }
        // test64: 차 물리 버튼(MAP·NAV·SETUP·공조 등)도 같은 이유로 WebView 가 "처리함"을 돌려줘 순정이 무시했다(테스터 제보).
        // 테마가 쓰는 키(뒤로, 글자 입력·편집)만 테마에 주고 나머지는 처리 안 함으로 돌려 순정 키 분배기가 맡게 한다.
        if (!themeUsesKey(event)) return false;
        return super.dispatchKeyEvent(event);
    }

    private void readBridgeTarget(Intent intent) {
        pendingNotifInboxPkg = null;
        pendingMediaBridge = intent != null && intent.getBooleanExtra(EXTRA_OPEN_MEDIA_BRIDGE, false);
        if (intent != null && intent.hasExtra(CarBridgeService.EXTRA_OPEN_NOTIF_PKG)) {
            String pkg = intent.getStringExtra(CarBridgeService.EXTRA_OPEN_NOTIF_PKG);
            pendingNotifInboxPkg = pkg == null ? "" : pkg;
            pendingMediaBridge = true;
            openPendingNotifInbox();
        }
    }

    private void openPendingNotifInbox() {
        if (pendingNotifInboxPkg == null || bridgeStage == null || !bridgeStageVisible) return;
        bridgeStage.openNotificationInbox(pendingNotifInboxPkg);
        pendingNotifInboxPkg = null;
    }

    private void ensureBridgeStage() {
        if (bridgeStage != null || root == null) return;
        bridgeStage = new io.github.k8home.bridge.ui.BridgeStageView(this,
            new io.github.k8home.bridge.ui.BridgeStageView.HostCallbacks() {
                @Override public void onToast(String msg) { toast(msg); }
                @Override public void onOpenSplitSettings() {
                    if (pageReady && web != null) {
                        web.evaluateJavascript("window.K8Home && K8Home.showPage && K8Home.showPage('screenlayout')", null);
                    }
                }
                @Override public void onExitToHub() {
                    if (pageReady && web != null) {
                        web.evaluateJavascript("window.K8Home && K8Home.openMediaHub && K8Home.openMediaHub()", null);
                    }
                }
            });
        bridgeStageApplied = -1;
        bridgeStage.setVisibility(View.GONE);
        int insertIdx = directCover != null ? root.indexOfChild(directCover) : -1;
        FrameLayout.LayoutParams lp = computeBridgeStageParams();
        if (insertIdx >= 0) root.addView(bridgeStage, insertIdx, lp);
        else root.addView(bridgeStage, lp);
        bridgeStage.applyTheme(homeSeason, homeThemeDay, homeBgMode);
        if (activityResumed) bridgeStage.onHostResume();
    }

    private FrameLayout.LayoutParams computeBridgeStageParams() {
        int rw = root != null && root.getWidth() > 0 ? root.getWidth() : 0;
        int rh = root != null && root.getHeight() > 0 ? root.getHeight() : 0;
        if (rw <= 0 || rh <= 0) {
            android.graphics.Point sz = new android.graphics.Point();
            getWindowManager().getDefaultDisplay().getRealSize(sz);
            rw = sz.x > 0 ? sz.x : 1920;
            rh = sz.y > 0 ? sz.y : 720;
        }
        int topPx = Math.round(rh * bridgeTopFrac);
        int bottomPx = Math.round(rh * bridgeBottomFrac);
        int h = Math.max(120, bottomPx - topPx);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(rw, h, android.view.Gravity.TOP | android.view.Gravity.LEFT);
        lp.topMargin = topPx;
        return lp;
    }

    private void updateBridgeStage(boolean inPage, boolean visible) {
        bridgeStageInPage = inPage;
        bridgeStageVisible = inPage && visible;
        if (!inPage && bridgeStage == null) return;
        if (inPage) ensureBridgeStage();
        if (bridgeStage == null) return;
        FrameLayout.LayoutParams target = computeBridgeStageParams();
        android.view.ViewGroup.LayoutParams cur = bridgeStage.getLayoutParams();
        if (!(cur instanceof FrameLayout.LayoutParams)
                || cur.width != target.width || cur.height != target.height
                || ((FrameLayout.LayoutParams) cur).topMargin != target.topMargin) {
            bridgeStage.setLayoutParams(target);
            bridgeStage.onStageResize(target.width, target.height);
        }
        bridgeStage.applyTheme(homeSeason, homeThemeDay, homeBgMode);
        int apply = bridgeStageVisible ? 1 : 0;
        if (bridgeStageApplied == apply) {
            openPendingNotifInbox();
            return;
        }
        bridgeStageApplied = apply;
        bridgeStage.setVisibility(bridgeStageVisible ? View.VISIBLE : View.GONE);
        bridgeStage.setStageActive(bridgeStageVisible);
        openPendingNotifInbox();
    }

    @Override public void onBackPressed() {
        if (bridgeStage != null && bridgeStageVisible && bridgeStage.handleBack()) return;
        if (pageReady) web.evaluateJavascript("window.K8Home.back()", null);
        else finish();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level < TRIM_MEMORY_RUNNING_MODERATE) return;
        Log.i("K8Perf", "home onTrimMemory level=" + level + " resumed=" + activityResumed);
        if (map2dView != null) map2dView.trimMemory(level);
        if (homeSwipe != null) homeSwipe.onTrimMemory(level);
        if (detailCover != null) detailCover.onTrimMemory(level);
        if (radio != null) radio.trimMemory(level);
        CoverWork.trimCoverCache(level, activityResumed);
        if (pageReady && web != null && !isDestroyed()) {
            web.evaluateJavascript("window.K8Home && K8Home.trimMemory && K8Home.trimMemory(" + level + ")", null);
            if (level >= TRIM_MEMORY_RUNNING_LOW || (level >= TRIM_MEMORY_UI_HIDDEN && !activityResumed)) {
                try { web.clearCache(false); } catch (RuntimeException ignored) { }
            }
        }
    }

    @Override public void onLowMemory() {
        super.onLowMemory();
        onTrimMemory(TRIM_MEMORY_COMPLETE);
    }

    @Override protected void onDestroy() {
        if (relaunching) { super.onDestroy(); return; }
        dropBootCover("destroyed");
        pageReady = false;
        if (homeSwipe != null) homeSwipe.release();
        if (detailCover != null) detailCover.release();
        mapSnapExecutor.shutdownNow();
        boolean replaced = replacedByNewer();   // 새 홈이 쓰고 있는 공용 기능은 끄지 않는다
        if (!replaced) UiBeep.release();
        cancelInFlightStreamJump();
        streamJumpExec.shutdown();
        uiHandler.removeCallbacksAndMessages(null);
        LyricsPrefetch.get(this).clearListener(lyricsPrefetchListener);
        UsbMusicClient.get(this).removeListener(usbClientListener);
        UsbMusicClient.get(this).removeThumbReadyListener(thumbReadyListener);
        if (!replaced) UsbMusicClient.get(this).setClientActive("home", false, false);
        synchronized (this) {
            if (controlsWorker != null) controlsWorker.removeCallbacksAndMessages(null);
            controlsWorker = null;
            if (controlsThread != null) { controlsThread.quit(); controlsThread = null; }
        }
        coverArt.close();
        if (quickControl != null) quickControl.shutdown();
        if (playlist != null) playlist.close();
        if (vehicle != null) vehicle.release();
        uiHandler.removeCallbacks(tbtTick);
        if (tbtThread != null) { tbtThread.quit(); tbtThread = null; tbtWorker = null; }
        setHomeMapActive(false);
        if (mapOverspeed != null) mapOverspeed.stopAndRelease();
        if (emuSimOverlay != null) { emuSimOverlay.release(); emuSimOverlay = null; }
        if (StockRoute.gpsListener == map2dGps) StockRoute.gpsListener = null;
        if (map2dView != null) map2dView.release();
        if (bridgeStage != null) {
            bridgeStage.onHostDestroy();
            root.removeView(bridgeStage);
            bridgeStage = null;
            bridgeStageApplied = -1;
        }
        detachSplitMap();
        mapSlot.removeAllViews();
        splitSlot.removeAllViews();
        root.removeView(web);
        QuickSheetService.forgetHome(quickHome);
        web.removeJavascriptInterface("K8Host");
        web.destroy();
        super.onDestroy();
    }
}
