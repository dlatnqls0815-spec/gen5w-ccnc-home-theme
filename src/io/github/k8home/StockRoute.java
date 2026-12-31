package io.github.k8home;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashSet;
import java.util.Set;

/** One foreground subscription for the same OEM route on the home screen and map overlay. */
public final class StockRoute {
    private static final String ROUTE_STATUS = "com.mnsoft.navi.action.Route_Guide_Status";
    private static final String DESTINATION_INFO = "com.mnsoft.navi.action.DestinationInfo";
    private static final String DEST = "com.mnsoft.navi.action.extra.";
    private static final String GPS_CHANGED = "com.hkmc.telematics.gis.action.NAVI_GPS_CHANGED";
    // Navi address lookup (NaviETCReceiver / NativeCall): request takes lat/lon/addressdisp doubles,
    // the reply carries address.step1..4 (시·도, 시·군·구, 읍·면·동, 리) like the ccNC "서울시 서초구 부근".
    private static final String ADDRESS_REQUEST = "com.mnsoft.navi.action.Request.NaviAddressInfo";
    private static final String ADDRESS_RESPONSE = "com.mnsoft.navi.action.Response.NaviAddressInfo";
    private static final String ADDRESS = "com.mnsoft.navi.action.extra.";
    private static final long AREA_MS = 60000;
    private static final String GIS = "com.hkmc.telematics.gis.extra.";
    private static final String TAG = "K8StockRoute";
    private static final long REFRESH_MS = 20000;
    private static final long EXPIRE_MS = 45000;
    // 순정 VideoSetupService 의 주야간(sticky 방송, 2026-12-05): 계기 조도(2way DAY_NIGHT_INFO) 를 그대로 옮긴 것.
    // 실차 12-03 로그: 15:15:20 OFF → 내비 야간, 15:15:53 ON → 내비 주간(내비 DAYNIGHT_CHANGED 보다 0.4초 먼저).
    // 11-30 17:59(밤) 덤프: sticky 목록에 OFF 만 남음(반대쪽은 지워짐), Illuminate false. 이름과 달리 ON = 주간, OFF = 야간.
    // 내비 방송은 바뀔 때만 와서 시동을 밤에 켜면 못 받는다 → 등록 순간 sticky 로 지금 값을 읽는다.
    static final String ILLUMINATE_ON = "com.hkmc.intent.action.SYSTEM_STATE_ILLUMINATE_ON";
    static final String ILLUMINATE_OFF = "com.hkmc.intent.action.SYSTEM_STATE_ILLUMINATE_OFF";

    interface Listener {
        void routeChanged(boolean guidanceStarted);
    }

    static final class Snapshot {
        final boolean known, active;
        final String destination, address, distance, remaining, arrival;
        String road = "", dayNight = "", mute = "", appVersion = "", mapVersion = "";
        /** 순정 내비 주야간: 1 야간, 0 주간, -1 모름(하단바는 주간 색). */
        int night = -1;
        /** 1.0.7: 전기차 도착 때 남을 배터리(%, 길안내 중 순정 내비 로그에서, 도우미 navinfo). 모르거나 EV 아니면 -1. */
        int evSoc = -1;
        /** 1.0.111: 순정 남은 전체 거리(m, 모르면 -1). 2D 지도 경로 교차 검증용. */
        int remainMeters = -1;
        /** Destination coordinates from DestinationInfo as sent (navi units), and its registpoint code. */
        String destLat = "", destLon = "", registPoint = "";
        /** Last navi GPS fix in decimal degrees, "" when none. */
        String curLat = "", curLon = "";

        Snapshot(boolean known, boolean active, String destination, String address, String distance,
                String remaining, String arrival) {
            this.known = known;
            this.active = active;
            this.destination = destination;
            this.address = address;
            this.distance = distance;
            this.remaining = remaining;
            this.arrival = arrival;
        }
    }

    private static volatile StockRoute instance;

    static StockRoute of(Context context) {
        if (instance == null) instance = new StockRoute(context.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Set<Listener> listeners = new LinkedHashSet<>();
    private boolean known, active;
    private long validatedAt, detailsAt, lastRequest, endedAt, lastProbeAt, noDestAt;
    private String name = "", address = "", distance = "", duration = "", eta = "";
    private String road = "", dayNight = "", mute = "", appVersion = "", mapVersion = "";
    private String destLat = "", destLon = "", registPoint = "";
    private int evSoc = -1;
    private int remainMeters = -1;
    private double gpsLat = Double.NaN, gpsLon = Double.NaN;
    /** 1.0.56: 순정 GPS 방송의 HEADING(0~359, 북쪽 0 시계방향). 모르면 0. */
    private int gpsHeading;

    /** 1.0.56 홈 2D 지도: 순정 GPS 방송이 올 때마다(메인 스레드). */
    interface GpsListener {
        void gps(double lat, double lon, int heading);
    }

    static volatile GpsListener gpsListener;
    private String area = "";
    private long areaRequest, areaAt;
    private long roadAt, lastLocationRequest;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if (StockCenterRoute.ACTION_RESPONSE.equals(action)) {
                if (!isInitialStickyBroadcast()) StockCenterRoute.onResponse(app, intent);
                return;
            }
            if (ILLUMINATE_ON.equals(action) || ILLUMINATE_OFF.equals(action)) {
                boolean sticky = isInitialStickyBroadcast();
                systemNight(ILLUMINATE_OFF.equals(action) ? 1 : 0, sticky, sticky ? "system (sticky)" : "system");
                return;   // 엑스트라 없는 방송(flg 만 있음)
            }
            Bundle data = intent.getExtras();
            if (data == null) return;
            if (GPS_CHANGED.equals(action)) {
                double lat = koreanDegrees(data.get(GIS + "LAT"), 32, 39.5);
                double lon = koreanDegrees(data.get(GIS + "LON"), 123, 132.5);
                if (!Double.isNaN(lat) && !Double.isNaN(lon)) {
                    gpsLat = lat;
                    gpsLon = lon;
                    Object hd = data.get(GIS + "HEADING");
                    if (hd instanceof Number) gpsHeading = ((((Number) hd).intValue() % 360) + 360) % 360;
                    GpsListener gl = gpsListener;
                    if (gl != null) gl.gps(lat, lon, gpsHeading);   // 1.0.56 홈 2D 지도(읽기만)
                    requestArea();
                }
            } else if (ADDRESS_RESPONSE.equals(action)) {
                String next = joinArea(text(data.get(ADDRESS + "address.step1")), text(data.get(ADDRESS + "address.step2")));
                Log.i(TAG, "area reply " + (next.isEmpty() ? "empty" : "ok") + " keys=" + data.keySet());
                if (!next.isEmpty()) {
                    areaAt = SystemClock.elapsedRealtime();
                    if (!next.equals(area)) {
                        area = next;
                        notifyListeners(false);
                    }
                }
                return;
            }
            if (StockNavigation.CURRENT_LOCATION_RESPONSE.equals(action)) {
                String place = text(data.get("address"));
                Object onRoad = data.get("on_road");
                Log.i(TAG, "current location: on_road=" + onRoad + " (" + (onRoad == null ? "null"
                    : onRoad.getClass().getSimpleName()) + "), address length=" + place.length());
                boolean offRoad = Boolean.FALSE.equals(onRoad) || Integer.valueOf(0).equals(onRoad);
                String next = offRoad ? "" : place;
                roadAt = next.isEmpty() ? 0 : SystemClock.elapsedRealtime();
                if (!next.equals(road)) {
                    road = next;
                    notifyListeners(false);
                }
                return;
            }
            if (StockNavigation.DAY_NIGHT.equals(action) || StockNavigation.MUTE_STATE.equals(action)
                    || StockNavigation.BOOT_END.equals(action)) {
                String before = dayNight + mute + appVersion + mapVersion;
                if (data.containsKey("daynight_status")) {
                    dayNight = text(data.get("daynight_status"));
                    int next = nightFrom(dayNight);
                    if (next >= 0) naviMapNight(next, "navi");
                }
                if (data.containsKey("Value")) mute = text(data.get("Value"));
                if (data.containsKey("appVersion")) appVersion = text(data.get("appVersion"));
                if (data.containsKey("mapVersion")) mapVersion = text(data.get("mapVersion"));
                Log.i(TAG, "navi status " + action + " " + data.keySet());
                if (!before.equals(dayNight + mute + appVersion + mapVersion)) notifyListeners(false);
                return;
            }
            if (ROUTE_STATUS.equals(action)) {
                // 값 형식(Integer·String·Byte)과 상관없이 읽는다(getInt 는 형식이 다르면 -1). 0 없음, 3 경로 선택, 그 밖 양수는 길안내.
                Object rawStatus = data.get("ROUTE_GUIDE_STATE");
                int status = -1;
                try { status = rawStatus == null ? -1 : Integer.parseInt(String.valueOf(rawStatus).trim()); } catch (NumberFormatException ignored) { }
                Log.i(TAG, "route status " + rawStatus + " (" + (rawStatus == null ? "null" : rawStatus.getClass().getSimpleName())
                    + ") active=" + active + " sticky=" + isInitialStickyBroadcast());
                if (status == 0) {
                    markEnded();
                } else if (status == 3) {
                    probe();   // 경로 선택 화면: 길안내 시작 전. 순정에 목적지를 물어 둔다
                } else if (status > 0) {
                    boolean wasActive = active;
                    activate();
                    notifyListeners(!isInitialStickyBroadcast());
                    refresh(true);
                    if (!wasActive) startBurst();   // 막 시작한 길안내는 순정이 목적지·시간을 늦게 채운다: 몇 번 더 묻는다
                }
            } else if (StockNavigation.DESTINATION_RESPONSE.equals(action)) {
                String destination = text(data.get("has_dest"));
                Log.i(TAG, "destination reply has_dest=" + destination + " active=" + active);
                if ("0".equals(destination) || "false".equals(destination)) {
                    noDestAt = SystemClock.elapsedRealtime();   // 끝난 상태에서 다시 물어도 없다고 했다: 한동안 다시 묻지 않는다
                    markEnded();
                } else if ("1".equals(destination) || "true".equals(destination)) {
                    if (SystemClock.elapsedRealtime() - endedAt < 2000 && endedAt != 0) return;
                    boolean started = !active;
                    activate();
                    if (started) startBurst();
                    String arrival = text(data.get("arrival_time"));
                    update(text(data.get("poi")), text(data.get("address")),
                        text(data.get("remain_dist")), arrival, arrival);
                    notifyListeners(started);
                } else if (active) {
                    String arrival = text(data.get("arrival_time"));
                    if (update(text(data.get("poi")), text(data.get("address")),
                            text(data.get("remain_dist")), arrival, arrival)) notifyListeners(false);
                }
            } else if (!active && DESTINATION_INFO.equals(action) && !text(data.get(DEST + "PoiName")).isEmpty()
                    && (endedAt == 0 || SystemClock.elapsedRealtime() - endedAt >= 2000)) {
                // 2026-12-01: 시작 방송보다 목적지 정보가 먼저 오거나 시작 방송을 놓친 경우(음성 명령 등) 전엔 버려 최대 20초 늦었다.
                // 이 방송만으로 길안내라고 정하지 않고(끝난 길안내가 되살아날 수 있음) 순정에 바로 묻는다 → has_dest 응답이 정한다.
                probe();
            } else if (!active && GPS_CHANGED.equals(action) && positive(text(data.get(GIS + "DestRemainTime")))
                    && (endedAt == 0 || SystemClock.elapsedRealtime() - endedAt >= 2000)) {
                probe();   // 남은 시간이 있는데 길안내로 모르는 상태: 순정에 목적지를 묻는다
            } else if (active) {
                if (DESTINATION_INFO.equals(action)) {
                    String lat = text(data.get(DEST + "LAT")), lon = text(data.get(DEST + "LON"));
                    if (!lat.isEmpty() && !lon.isEmpty()) {
                        destLat = lat;
                        destLon = lon;
                    }
                    if (data.containsKey(DEST + "registpoint")) registPoint = text(data.get(DEST + "registpoint"));
                    Log.i(TAG, "destination info lat=" + (lat.isEmpty() ? "-" : "set") + " type="
                        + text(data.get(DEST + "TYPE")) + " registpoint=" + registPoint);
                }
                boolean changed = DESTINATION_INFO.equals(action)
                    ? update(text(data.get(DEST + "PoiName")), text(data.get(DEST + "Address")),
                        text(data.get(DEST + "DestDistance")), text(data.get(DEST + "DestRemainTime")), "")
                    : update("", "", text(data.get(GIS + "DestDistance")), text(data.get(GIS + "DestRemainTime")), "");
                if (changed) notifyListeners(false);
            }
        }
    };

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (listeners.isEmpty()) return;
            if (validatedAt != 0 && SystemClock.elapsedRealtime() - validatedAt >= EXPIRE_MS) {
                known = active = false;
                clearDetails();
                validatedAt = 0;
            }
            if (detailsAt != 0 && SystemClock.elapsedRealtime() - detailsAt >= EXPIRE_MS) clearDetails();
            if (roadAt != 0 && SystemClock.elapsedRealtime() - roadAt >= EXPIRE_MS) {
                road = "";
                roadAt = 0;
                notifyListeners(false);
            }
            if (areaAt != 0 && SystemClock.elapsedRealtime() - areaAt >= 5 * AREA_MS) {
                area = "";
                areaAt = 0;
                notifyListeners(false);
            }
            requestLocation();
            if (active || !known) refresh();
            if (active || !known) notifyListeners(false);
            handler.postDelayed(this, REFRESH_MS);
        }
    };

    private StockRoute(Context app) {
        this.app = app;
        // 순정 sticky(register) 가 없을 때(에뮬레이터 등)를 위한 마지막 값(모르면 주간).
        night = app.getSharedPreferences(NIGHT_PREFS, Context.MODE_PRIVATE).getInt("night", -1);
    }

    private static final String NIGHT_PREFS = "navi_state";
    private volatile int night;
    private volatile boolean nightLive;
    private static final Object VIDEO_LOCK = new Object();
    private static Object cachedVideoMgr;
    private static java.lang.reflect.Method videoNewSensorMethod, videoIllumMethod;
    private static boolean videoInitTried;

    /**
     * 첫 화면을 칠하기 전에 쓰는 지금 주야간(1 야간, 0 주간, -1 모름). 화면 스크립트가 동기로 묻는다(test152:
     * 밤에 켜도 로딩 중 주간 테마가 잠깐 보였다). 실시간 신호를 이미 받았으면 그 값, 아니면 순정 sticky → 조도 센서 → 마지막 값.
     */
    public static int peekNight(Context context) {
        Context app = context.getApplicationContext();
        StockRoute inst = instance;
        if (inst != null && inst.registered && inst.nightLive && inst.night >= 0) return inst.night;
        try {
            Intent off = app.registerReceiver(null, new IntentFilter(ILLUMINATE_OFF));
            Intent on = app.registerReceiver(null, new IntentFilter(ILLUMINATE_ON));
            if (off != null && on == null) return 1;
            if (on != null && off == null) return 0;
        } catch (RuntimeException ignored) { }
        int live = peekVideoIlluminate(app);
        if (live >= 0) return live;
        if (inst != null && inst.night >= 0) return inst.night;
        return app.getSharedPreferences(NIGHT_PREFS, Context.MODE_PRIVATE).getInt("night", -1);
    }

    /** sticky 가 둘 다 남아 있거나 비어 있을 때 VideoSetupManager 신형 조도 센서에서 실시간 주/야간을 읽는다(0 주간, 1 야간). */
    private static int peekVideoIlluminate(Context app) {
        try {
            Object vm;
            java.lang.reflect.Method newSensorM, illumM;
            synchronized (VIDEO_LOCK) {
                if (!videoInitTried) {
                    videoInitTried = true;
                    Class<?> cls = Class.forName("com.hkmc.setup.VideoSetupManager");
                    cachedVideoMgr = cls.getConstructor(Context.class).newInstance(app);
                    videoNewSensorMethod = cls.getMethod("isNewLightSensorOn");
                    videoIllumMethod = cls.getMethod("getIlluminateStatus");
                }
                vm = cachedVideoMgr;
                newSensorM = videoNewSensorMethod;
                illumM = videoIllumMethod;
            }
            if (vm == null || newSensorM == null || illumM == null) return -1;
            Object newSensor = newSensorM.invoke(vm);
            if (Boolean.TRUE.equals(newSensor)) {
                Object day = illumM.invoke(vm);
                if (day instanceof Boolean) return ((Boolean) day) ? 0 : 1;
            }
        } catch (Throwable ignored) { }
        return -1;
    }

    /** 주야간이 바뀌었으면 기억하고 화면에 알린다. 순정 sticky·내비 방송 중 나중에 온 값이 이긴다(둘은 같은 신호에서 나온다). */
    /*
     * 1.0.7 주야간 우선순위(EV6 제보: 07:40 지도는 주간인데 하단바는 야간).
     * 예전엔 계기 조도(ILLUMINATE)와 내비 DAYNIGHT_CHANGED 중 "마지막에 온 값"을 썼고, 하단바가 다시 붙을 때마다(register)
     * 조도 sticky 를 다시 적용해 내비가 주간으로 바꾼 뒤에도 야간으로 덮었다. 해 뜬 직후·흐린 날처럼 조도와 지도가 다르거나,
     * 내비 지도 주야간을 고정한 차에서는 지도와 테마가 어긋난다.
     * 이제: 순정 지도가 실제로 쓰는 값(DAYNIGHT_CHANGED·도우미 navinfo 의 ExFW 로그)을 먼저, 모를 때만 조도.
     * 듣지 않는 동안 조도가 바뀌었으면(sticky 가 지도 값을 받을 때의 조도와 다름) 내비도 그사이 바뀌었을 수 있어 지도 값을 버린다.
     */
    private int sysNight = -1, naviNight = -1, sysAtNavi = -1;

    private void systemNight(int value, boolean sticky, String source) {
        sysNight = value;
        if (naviNight >= 0) {
            if (sticky && value != sysAtNavi) {
                Log.i(TAG, "map day/night " + naviNight + " stale (system changed while not listening)");
                naviNight = -1;
            } else if (!sticky) {
                sysAtNavi = value;   // 들으면서 본 변화: 지도도 바뀌면 DAYNIGHT_CHANGED 가 따로 온다
            }
        }
        applyNight(source);
    }

    private void naviMapNight(int value, String source) {
        naviNight = value;
        sysAtNavi = sysNight;
        applyNight(source);
    }

    private void applyNight(String source) {
        int effective = naviNight >= 0 ? naviNight : sysNight;
        if (effective >= 0) setNight(effective, source + (naviNight >= 0 ? " [map]" : " [system]"));
    }

    private void setNight(int next, String source) {
        nightLive = true;
        if (next == night) return;
        night = next;
        Log.i(TAG, source + " day/night -> " + (next == 1 ? "night" : "day"));
        app.getSharedPreferences(NIGHT_PREFS, Context.MODE_PRIVATE).edit().putInt("night", next).apply();
        notifyListeners(false);
    }

    /** daynight_status: true(또는 내비 uimode 2) = 야간, false(1·0) = 주간, 그 밖은 모름. */
    static int nightFrom(String status) {
        String v = status == null ? "" : status.trim().toLowerCase(java.util.Locale.ROOT);
        if ("true".equals(v) || "2".equals(v)) return 1;
        if ("false".equals(v) || "1".equals(v) || "0".equals(v)) return 0;
        return -1;
    }

    /**
     * 방송만 듣는 구독(감시 서비스용, 2026-12-01): 테마 홈·하단바가 모두 꺼진 틈에도 길안내 시작 방송을 놓치지 않게
     * 수신은 유지하되, 위치·목적지를 20초마다 묻는 일은 화면이 있는 구독자가 있을 때만 한다.
     */
    private final Set<Listener> passive = new LinkedHashSet<>();
    private volatile boolean registered;

    void startPassive(Listener listener) {
        if (!passive.add(listener)) return;
        register();
    }

    void stopPassive(Listener listener) {
        if (!passive.remove(listener)) return;
        unregisterIfIdle();
    }

    private void register() {
        if (registered) return;
        registered = true;
        IntentFilter filter = new IntentFilter(ROUTE_STATUS);
        filter.addAction(DESTINATION_INFO);
        filter.addAction(StockNavigation.DESTINATION_RESPONSE);
        filter.addAction(GPS_CHANGED);
        filter.addAction(StockNavigation.CURRENT_LOCATION_RESPONSE);
        filter.addAction(ADDRESS_RESPONSE);
        filter.addAction(StockNavigation.DAY_NIGHT);
        filter.addAction(StockNavigation.MUTE_STATE);
        filter.addAction(StockNavigation.BOOT_END);
        filter.addAction(ILLUMINATE_ON);
        filter.addAction(ILLUMINATE_OFF);
        filter.addAction(StockCenterRoute.ACTION_RESPONSE);
        Intent sticky = app.registerReceiver(receiver, filter);
        // 지금 주야간을 바로 채운다(같은 sticky 가 onReceive 로도 오지만 그건 다음 루프라 첫 화면이 옛 색으로 한 번 칠해진다).
        String stickyAction = sticky == null ? null : sticky.getAction();
        if (ILLUMINATE_ON.equals(stickyAction) || ILLUMINATE_OFF.equals(stickyAction)) {
            systemNight(ILLUMINATE_OFF.equals(stickyAction) ? 1 : 0, true, "system (register)");
        } else {
            Log.i(TAG, "no system day/night sticky, keep " + night);
        }
    }

    private void unregisterIfIdle() {
        if (!listeners.isEmpty() || !passive.isEmpty() || !registered) return;
        registered = false;
        try { app.unregisterReceiver(receiver); } catch (IllegalArgumentException ignored) { }
        handler.removeCallbacks(poll);
        handler.removeCallbacks(burst);
        burstStep = -1;
        known = active = false;
        endedAt = validatedAt = lastRequest = lastLocationRequest = roadAt = 0;
        road = area = "";
        areaRequest = areaAt = 0;
        clearDetails();
    }

    void start(Listener listener) {
        if (!listeners.add(listener)) return;
        if (listeners.size() == 1) {
            register();
            handler.post(poll);
            startInfoPoll();
        }
        // 음성 명령 등으로 하단바보다 먼저 길안내가 시작돼 목적지·시간이 비어 있으면 바로 다시 묻기 시작(검수 2026-12-01)
        if (active && burstStep < 0 && ((name.isEmpty() && address.isEmpty()) || (duration.isEmpty() && eta.isEmpty()))) startBurst();
        listener.routeChanged(false);
    }

    void stop(Listener listener) {
        if (!listeners.remove(listener)) return;
        if (listeners.isEmpty()) {
            handler.removeCallbacks(poll);
            stopInfoPoll();
        }
        unregisterIfIdle();
    }

    /** GIS coordinates arrive as raw numbers; pick the scale that lands inside Korea. */
    static double koreanDegrees(Object value, double min, double max) {
        if (!(value instanceof Number) && !(value instanceof CharSequence)) return Double.NaN;
        double raw;
        try {
            raw = Double.parseDouble(value.toString().trim());
        } catch (NumberFormatException failure) {
            return Double.NaN;
        }
        for (double scale : new double[] {1, 360000, 1e6, 1e7, 1e5}) {
            double degrees = raw / scale;
            if (degrees >= min && degrees <= max) return degrees;
        }
        return Double.NaN;
    }

    static String joinArea(String first, String second) {
        String text = (first + " " + second).trim();
        return text.isEmpty() ? "" : text + " 부근";
    }

    private void requestArea() {
        long now = SystemClock.elapsedRealtime();
        if (areaRequest != 0 && now - areaRequest < AREA_MS) return;
        areaRequest = now;
        try {
            app.sendBroadcast(new Intent(ADDRESS_REQUEST).setPackage(StockNavigation.PACKAGE)
                .putExtra(ADDRESS + "lat", gpsLat).putExtra(ADDRESS + "lon", gpsLon)
                .putExtra(ADDRESS + "addressdisp", 0d));
        } catch (RuntimeException failure) {
            Log.w(TAG, "area request refused", failure);
        }
    }

    private void requestLocation() {
        long now = SystemClock.elapsedRealtime();
        if (lastLocationRequest != 0 && now - lastLocationRequest < 5000) return;
        lastLocationRequest = now;
        StockNavigation.request(app, StockNavigation.REQUEST_CURRENT_LOCATION);
    }

    void refresh() {
        refresh(false);
    }

    /** 순정에 목적지를 묻는다. 보통은 1.5초에 한 번, 길안내 막 시작(burst)만 0.5초까지(검수 2026-12-01: 시간 없는 응답마다
     *  화면이 다시 물어 초당 2번 주고받던 것 방지). */
    private void refresh(boolean burst) {
        long now = SystemClock.elapsedRealtime();
        if (lastRequest != 0 && now - lastRequest < (burst ? 500 : 1500)) return;
        lastRequest = now;
        StockNavigation.request(app, StockNavigation.REQUEST_DESTINATION);
    }

    /** 길안내로 모르는 상태에서 GPS·목적지 방송이 길안내 같아 보일 때 묻기: 10초에 한 번, "없음" 답 뒤 10초는 쉰다(음성 명령 새 길안내를 너무 늦추지 않게).
     *  (길안내가 끝나도 남은 시간이 양수로 남으면 GPS 방송마다 물어 끝없이 오갔다, 검수 2026-12-01) */
    private void probe() {
        long now = SystemClock.elapsedRealtime();
        if (lastProbeAt != 0 && now - lastProbeAt < 10000) return;
        if (noDestAt != 0 && now - noDestAt < 10000) return;
        lastProbeAt = now;
        refresh(true);
    }

    /** 1.0.56: 마지막 순정 GPS {위도, 경도, 방향}. 아직 없으면 null. */
    double[] lastFix() {
        if (Double.isNaN(gpsLat) || Double.isNaN(gpsLon)) return null;
        return new double[] {gpsLat, gpsLon, gpsHeading};
    }

    Snapshot snapshot() {
        String remaining = duration.isEmpty()
            ? RouteMetrics.remainingFromArrival(eta, Calendar.getInstance()) : duration;
        Snapshot snapshot = new Snapshot(known, active, name.isEmpty() ? address : name, address, distance,
            remaining, RouteMetrics.arrivalLabel(eta));
        // ccNC shows the district ("서울시 서초구 부근"); the road name is the fallback.
        snapshot.road = area.isEmpty() ? road : area;
        snapshot.dayNight = dayNight;
        snapshot.night = night;
        snapshot.evSoc = active ? evSoc : -1;
        snapshot.remainMeters = active ? remainMeters : -1;
        snapshot.mute = mute;
        snapshot.appVersion = appVersion;
        snapshot.mapVersion = mapVersion;
        snapshot.destLat = active ? destLat : "";
        snapshot.destLon = active ? destLon : "";
        snapshot.registPoint = active ? registPoint : "";
        if (!Double.isNaN(gpsLat) && !Double.isNaN(gpsLon)) {
            snapshot.curLat = String.valueOf(gpsLat);
            snapshot.curLon = String.valueOf(gpsLon);
        }
        return snapshot;
    }

    /*
     * 1.0.7: NEMESIS 도우미 "navinfo" — 순정 지도 실제 주야간과 EV 도착 배터리(순정 내비 로그, 읽기만).
     * 화면이 구독하는 동안만 3초마다(길안내 아닐 땐 10초). 도우미가 없거나 예전 판(bad)이면 1분 쉬었다 다시.
     */
    private android.os.HandlerThread infoThread;
    private Handler infoWorker;
    private int infoGen;

    private void startInfoPoll() {
        if (infoThread != null) return;
        infoThread = new android.os.HandlerThread("k8-navinfo");
        infoThread.start();
        infoWorker = new Handler(infoThread.getLooper());
        final int gen = ++infoGen;
        infoWorker.post(new Runnable() {
            @Override public void run() {
                final String reply = MediaKeys.queryNaviInfo();
                final int[] v = parseNaviInfo(reply);
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (gen == infoGen) applyNaviInfo(v);
                    }
                });
                Handler w = infoWorker;
                if (w != null && gen == infoGen) w.postDelayed(this, v == null ? 60000 : active ? 3000 : 10000);
            }
        });
    }

    private void stopInfoPoll() {
        infoGen++;
        if (infoThread != null) infoThread.quit();
        infoThread = null;
        infoWorker = null;
    }

    /** "ok <주야간> <soc> <분> <m>" → {주야간, soc, 분, m}. 다른 답이면 null. */
    static int[] parseNaviInfo(String reply) {
        if (reply == null || !reply.startsWith("ok ")) return null;
        String[] f = reply.trim().split("\\s+");
        if (f.length < 5) return null;
        int[] out = new int[4];
        try {
            for (int i = 0; i < 4; i++) out[i] = Integer.parseInt(f[i + 1]);
        } catch (NumberFormatException bad) {
            return null;
        }
        return out;
    }

    private int lastHelperNight = -1;

    private void applyNaviInfo(int[] v) {
        if (v == null) return;
        // 1.0.250: 도우미 navinfo 3초 폴링이 변하지 않은 옛 값으로 방금 받은 실시간 DAYNIGHT_CHANGED 방송을
        // 덮어쓰지 않게 한다(최초 미수신 시 또는 도우미 값이 실제로 바뀐 순간에만 반영).
        if (v[0] == 0 || v[0] == 1) {
            boolean firstBeforeBroadcast = lastHelperNight < 0 && naviNight < 0;
            boolean changedInHelper = lastHelperNight >= 0 && v[0] != lastHelperNight;
            lastHelperNight = v[0];
            if (firstBeforeBroadcast || changedInHelper) naviMapNight(v[0], "helper");
        }
        int soc = v[1] >= 0 && v[1] <= 100 ? v[1] : -1;
        if (soc != evSoc) {
            if ((soc < 0) != (evSoc < 0)) Log.i(TAG, "ev destination soc " + soc);
            evSoc = soc;
            if (active) notifyListeners(false);
        }
    }

    // 길안내 시작 직후 0.7·1.8·4초에 목적지를 다시 묻는다(이름·남은 시간이 다 차면 멈춤).
    private static final long[] BURST_MS = {700, 1800, 4000};
    private int burstStep = -1;
    private final Runnable burst = new Runnable() {
        @Override public void run() {
            if (!active || burstStep < 0 || (listeners.isEmpty() && passive.isEmpty())) { burstStep = -1; return; }
            boolean complete = (!name.isEmpty() || !address.isEmpty()) && (!duration.isEmpty() || !eta.isEmpty());
            if (complete) { burstStep = -1; return; }
            refresh(true);
            burstStep++;
            if (burstStep < BURST_MS.length) handler.postDelayed(this, BURST_MS[burstStep] - BURST_MS[burstStep - 1]);
            else burstStep = -1;
        }
    };

    /** "0"·"0.0"·빈 값이 아닌 숫자/글자(길안내 중 GPS 방송에만 남은 시간이 들어 있다). */
    private static boolean positive(String value) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\s*(\\d+(?:[.,]\\d+)?)").matcher(value);
        if (!m.find()) return false;   // "-1"·"null"·글자는 아님
        try {
            return Double.parseDouble(m.group(1).replace(',', '.')) > 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private void startBurst() {
        handler.removeCallbacks(burst);
        burstStep = 0;
        handler.postDelayed(burst, BURST_MS[0]);
    }

    private void activate() {
        known = active = true;
        endedAt = 0;
        validatedAt = SystemClock.elapsedRealtime();
    }

    private void markEnded() {
        handler.removeCallbacks(burst);
        burstStep = -1;
        if (known && !active) return;
        known = true;
        active = false;
        endedAt = SystemClock.elapsedRealtime();
        validatedAt = 0;
        clearDetails();
        StockCenterRoute.onGuidanceEnded();
        notifyListeners(false);
    }

    private boolean update(String poi, String location, String measuredDistance, String remain, String arrival) {
        boolean newDestination = !poi.isEmpty() && !poi.equals(name)
            || !location.isEmpty() && !address.isEmpty() && !location.equals(address);
        if (newDestination) clearDetails();
        if (!poi.isEmpty()) name = poi;
        if (!location.isEmpty()) address = location;
        String formattedDistance = RouteMetrics.distance(measuredDistance);
        if (!formattedDistance.isEmpty()) distance = formattedDistance;
        int parsedM = parseMeters(measuredDistance);
        if (parsedM > 0) remainMeters = parsedM;
        String formattedDuration = RouteMetrics.duration(remain);
        if (!formattedDuration.isEmpty()) duration = formattedDuration;
        boolean hasArrival = RouteMetrics.minuteOfDay(arrival) >= 0;
        if (hasArrival) {
            eta = arrival;
            if (formattedDuration.isEmpty()) duration = "";
        }
        boolean hasData = !poi.isEmpty() || !location.isEmpty() || !formattedDistance.isEmpty()
            || !formattedDuration.isEmpty() || hasArrival;
        if (hasData) validatedAt = detailsAt = SystemClock.elapsedRealtime();
        return hasData;
    }

    private static int parseMeters(String raw) {
        if (raw == null) return -1;
        String s = raw.trim().toLowerCase(java.util.Locale.US);
        if (s.isEmpty()) return -1;
        try {
            if (s.endsWith("km")) {
                double v = Double.parseDouble(s.substring(0, s.length() - 2).trim());
                return v > 0 && v < 2000 ? (int) Math.round(v * 1000.0) : -1;
            }
            if (s.endsWith("m")) {
                double v = Double.parseDouble(s.substring(0, s.length() - 1).trim());
                return v > 0 && v < 2000000 ? (int) Math.round(v) : -1;
            }
            double v = Double.parseDouble(s);
            return v > 0 && v < 2000000 ? (int) Math.round(v) : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private void clearDetails() {
        evSoc = -1;
        remainMeters = -1;
        name = address = distance = duration = eta = "";
        destLat = destLon = registPoint = "";
        detailsAt = 0;
    }

    private void notifyListeners(boolean guidanceStarted) {
        for (Listener listener : new ArrayList<>(listeners)) listener.routeChanged(guidanceStarted);
        for (Listener listener : new ArrayList<>(passive)) listener.routeChanged(guidanceStarted);
    }

    private static String text(Object value) {
        if (!(value instanceof CharSequence) && !(value instanceof Number) && !(value instanceof Boolean)) return "";
        String text = value.toString().trim();
        return text.substring(0, Math.min(160, text.length()));
    }
}

