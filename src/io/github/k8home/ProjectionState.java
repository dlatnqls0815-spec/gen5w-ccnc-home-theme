package io.github.k8home;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

/**
 * 1.0.183: Android Auto / Apple CarPlay 연결 상태 및 우선순위 단일 관리.
 * - 순정 com_phoneprojection_status_change 뿐 아니라 유선/무선 CarPlay 전용 방송
 *   (CARPLAY_DEVICE_ATTACHED/DETACHED, CARPLAY_CLIENT_DEVICE_ATTACHED/DETACHED,
 *   com.daudio.app.dipo.start/close)을 함께 추적한다.
 * - AA·CarPlay가 번갈아/동시에 연결될 때 가장 최근에 활성화된 연결을 우선 표시하고,
 *   한쪽이 해제되면 연결이 남아 있는 다른 쪽으로 전환하며, 모두 해제되면 기본 "aa"(미연결)로 원복한다.
 */
final class ProjectionState {
    static final String PREFS = "projection";
    static final String PKG_AA = "com.google.android.projection.sink";
    static final String PKG_CARPLAY = "com.daudio.app.dipo";

    static final String KIND_AA = "aa";
    static final String KIND_CARPLAY = "carplay";

    static final String ACTION_CARPLAY_USB_ATTACHED = "android.hardware.usb.action.CARPLAY_DEVICE_ATTACHED";
    static final String ACTION_CARPLAY_USB_DETACHED = "android.hardware.usb.action.CARPLAY_DEVICE_DETACHED";
    static final String ACTION_CARPLAY_BT_ATTACHED = "android.hardware.bt.action.CARPLAY_CLIENT_DEVICE_ATTACHED";
    static final String ACTION_CARPLAY_BT_DETACHED = "android.hardware.bt.action.CARPLAY_CLIENT_DEVICE_DETACHED";
    static final String ACTION_DIPO_START = "com.daudio.app.dipo.start";
    static final String ACTION_DIPO_CLOSE = "com.daudio.app.dipo.close";

    static final String KEY_PACKAGE = "package";
    static final String KEY_LAST = "last";
    static final String KEY_AA_CONNECTED = "aa_connected";
    static final String KEY_CARPLAY_CONNECTED = "carplay_connected";
    static final String KEY_AA_AT = "aa_at";
    static final String KEY_CARPLAY_AT = "carplay_at";
    static final String KEY_ACTIVE_KIND = "active_kind";

    private ProjectionState() {}

    static final class Snapshot {
        final boolean aaConnected;
        final boolean carplayConnected;
        final long aaAt;
        final long carplayAt;
        final String activeKind;   // "carplay", "aa", or ""
        final String lastKind;     // "carplay", "aa", or ""

        Snapshot(boolean aaConnected, boolean carplayConnected, long aaAt, long carplayAt,
                String activeKind, String lastKind) {
            this.aaConnected = aaConnected;
            this.carplayConnected = carplayConnected;
            this.aaAt = aaAt;
            this.carplayAt = carplayAt;
            this.activeKind = activeKind == null ? "" : activeKind;
            this.lastKind = lastKind == null ? "" : lastKind;
        }

        boolean isConnected() {
            return aaConnected || carplayConnected;
        }

        /** 홈/앱스 카드 표시 종류: 연결된 대상 우선, 미연결이면 기본 "aa" 원복. */
        String displayKind(String mediaSource) {
            if (KIND_CARPLAY.equals(mediaSource)) return KIND_CARPLAY;
            if (KIND_AA.equals(mediaSource)) return KIND_AA;
            if (KIND_CARPLAY.equals(activeKind) && carplayConnected) return KIND_CARPLAY;
            if (KIND_AA.equals(activeKind) && aaConnected) return KIND_AA;
            if (carplayConnected && !aaConnected) return KIND_CARPLAY;
            if (aaConnected && !carplayConnected) return KIND_AA;
            if (carplayConnected && aaConnected) {
                return carplayAt >= aaAt ? KIND_CARPLAY : KIND_AA;
            }
            return KIND_AA;
        }

        boolean isConnectedWithMedia(String mediaSource) {
            return isConnected() || KIND_CARPLAY.equals(mediaSource) || KIND_AA.equals(mediaSource);
        }

        String activePackage() {
            String k = resolveActive(aaConnected, carplayConnected, aaAt, carplayAt, activeKind);
            return packageForKind(k);
        }
    }

    static String kindForPackage(String pkg) {
        if (PKG_CARPLAY.equals(pkg)) return KIND_CARPLAY;
        if (PKG_AA.equals(pkg)) return KIND_AA;
        return "";
    }

    static String packageForKind(String kind) {
        if (KIND_CARPLAY.equals(kind)) return PKG_CARPLAY;
        if (KIND_AA.equals(kind)) return PKG_AA;
        return "";
    }

    static String resolveActive(boolean aaOn, boolean cpOn, long aaAt, long cpAt, String preferred) {
        if (KIND_CARPLAY.equals(preferred) && cpOn) return KIND_CARPLAY;
        if (KIND_AA.equals(preferred) && aaOn) return KIND_AA;
        if (cpOn && !aaOn) return KIND_CARPLAY;
        if (aaOn && !cpOn) return KIND_AA;
        if (cpOn && aaOn) return cpAt >= aaAt ? KIND_CARPLAY : KIND_AA;
        return "";
    }

    /** 순정 com_phoneprojection_status_change 방송 반영(순수 함수, 단위 테스트 공용). */
    static Snapshot applyStatusBroadcast(Snapshot cur, String pkg, long now) {
        String kind = kindForPackage(pkg);
        if (KIND_CARPLAY.equals(kind)) {
            return new Snapshot(cur.aaConnected, true, cur.aaAt, now, KIND_CARPLAY, KIND_CARPLAY);
        }
        if (KIND_AA.equals(kind)) {
            return new Snapshot(true, cur.carplayConnected, now, cur.carplayAt, KIND_AA, KIND_AA);
        }
        // 빈 패키지: 순정 PhoneProjection 서비스가 활성 프로젝션이 없음을 통지 → 모두 해제하고 원복.
        return new Snapshot(false, false, cur.aaAt, cur.carplayAt, "", cur.lastKind);
    }

    /** CarPlay 또는 AA 개별 연결/해제 이벤트 반영(동시/교차 연결 및 한쪽 해제 시 남은 쪽 유지). */
    static Snapshot applyConnectionEvent(Snapshot cur, String kind, boolean connected, long now) {
        boolean aaOn = cur.aaConnected;
        boolean cpOn = cur.carplayConnected;
        long aaAt = cur.aaAt;
        long cpAt = cur.carplayAt;
        String pref = cur.activeKind;
        String last = cur.lastKind;
        if (KIND_CARPLAY.equals(kind)) {
            cpOn = connected;
            if (connected) {
                cpAt = now;
                pref = KIND_CARPLAY;
                last = KIND_CARPLAY;
            } else if (KIND_CARPLAY.equals(pref)) {
                pref = aaOn ? KIND_AA : "";
            }
        } else if (KIND_AA.equals(kind)) {
            aaOn = connected;
            if (connected) {
                aaAt = now;
                pref = KIND_AA;
                last = KIND_AA;
            } else if (KIND_AA.equals(pref)) {
                pref = cpOn ? KIND_CARPLAY : "";
            }
        }
        String active = resolveActive(aaOn, cpOn, aaAt, cpAt, pref);
        return new Snapshot(aaOn, cpOn, aaAt, cpAt, active, last);
    }

    static Snapshot read(SharedPreferences prefs) {
        if (prefs == null) return new Snapshot(false, false, 0L, 0L, "", "");
        boolean hasFlags = prefs.contains(KEY_AA_CONNECTED) || prefs.contains(KEY_CARPLAY_CONNECTED);
        String pkg = prefs.getString(KEY_PACKAGE, "");
        String lastPkg = prefs.getString(KEY_LAST, "");
        if (!hasFlags) {
            String k = kindForPackage(pkg);
            boolean aaOn = KIND_AA.equals(k);
            boolean cpOn = KIND_CARPLAY.equals(k);
            return new Snapshot(aaOn, cpOn, aaOn ? 1L : 0L, cpOn ? 1L : 0L, k, kindForPackage(lastPkg));
        }
        boolean aaOn = prefs.getBoolean(KEY_AA_CONNECTED, false);
        boolean cpOn = prefs.getBoolean(KEY_CARPLAY_CONNECTED, false);
        long aaAt = prefs.getLong(KEY_AA_AT, 0L);
        long cpAt = prefs.getLong(KEY_CARPLAY_AT, 0L);
        String active = resolveActive(aaOn, cpOn, aaAt, cpAt, prefs.getString(KEY_ACTIVE_KIND, ""));
        return new Snapshot(aaOn, cpOn, aaAt, cpAt, active, kindForPackage(lastPkg));
    }

    static void write(SharedPreferences prefs, Snapshot s) {
        if (prefs == null || s == null) return;
        String activePkg = s.activePackage();
        String lastPkg = packageForKind(s.lastKind);
        if (lastPkg.isEmpty()) lastPkg = prefs.getString(KEY_LAST, "");
        if (!activePkg.isEmpty()) lastPkg = activePkg;
        prefs.edit()
            .putString(KEY_PACKAGE, activePkg)
            .putString(KEY_LAST, lastPkg)
            .putBoolean(KEY_AA_CONNECTED, s.aaConnected)
            .putBoolean(KEY_CARPLAY_CONNECTED, s.carplayConnected)
            .putLong(KEY_AA_AT, s.aaAt)
            .putLong(KEY_CARPLAY_AT, s.carplayAt)
            .putString(KEY_ACTIVE_KIND, s.activeKind)
            .apply();
    }

    static Snapshot recordStatusBroadcast(Context context, String pkg) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Snapshot next = applyStatusBroadcast(read(prefs), pkg, SystemClock.elapsedRealtime());
        write(prefs, next);
        return next;
    }

    static Snapshot recordConnectionEvent(Context context, String kind, boolean connected) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Snapshot next = applyConnectionEvent(read(prefs), kind, connected, SystemClock.elapsedRealtime());
        write(prefs, next);
        return next;
    }

    /** 순정 5W DiPOManager.isDiPOActivated() 보조 확인(부팅 전 이미 연결된 CarPlay 감지용). 실패 시 null. */
    static Boolean queryStockCarPlayActivated(Context context) {
        if (context == null) return null;
        try {
            Class<?> cls = Class.forName("com.hkmc.dipo.DiPOManager");
            Object mgr = null;
            try {
                mgr = cls.getMethod("getInstance", Context.class).invoke(null, context.getApplicationContext());
            } catch (NoSuchMethodException ignored) {
                try {
                    mgr = cls.getMethod("getInstance").invoke(null);
                } catch (NoSuchMethodException ignored2) {
                    mgr = context.getSystemService("dipo");
                }
            }
            if (mgr == null) return null;
            Object res = mgr.getClass().getMethod("isDiPOActivated").invoke(mgr);
            if (res instanceof Boolean) return (Boolean) res;
        } catch (Exception | LinkageError ignored) { }
        return null;
    }
}
