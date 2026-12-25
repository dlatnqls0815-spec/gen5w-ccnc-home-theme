package io.github.k8home;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;

/**
 * 1.0.167: Android 4.4(Gen5W)에서 NEMESIS 설치·업데이트 직후 뜬 프로세스가
 * sdcard_r(1028)·sdcard_rw(1015)·media_rw(1023) 보조 그룹 없이(예: Groups: 50209)
 * 실행되어 /sdcard/K8Home/map2d/k8map2d.pack 과 USB 지도를 못 읽는 문제를 감지·복구한다.
 *
 * - 정상 프로세스에서는 /proc/self/status 의 Groups 줄만 읽어 즉시 통과한다(지연 < 1ms).
 * - 보조 그룹이 빠지고 /sdcard 읽기가 막힌 경우, 설치별 1회만 깨끗이 재시작해
 *   zygote 로부터 정상 보조 그룹(1015/1023/1028/3002/3003)을 다시 받도록 한다.
 */
final class StorageGuard {
    private static final String TAG = "K8Map2d";
    private static final String PREFS = "storage_guard";
    private static final String KEY_STAMP = "recovered_stamp";
    private static final long RELAUNCH_DELAY_MS = 350L;

    private StorageGuard() { }

    /** /proc/self/status 의 Groups 줄 값(예: "1015 1023 1028 50209"). 못 읽으면 "". */
    static String readProcessGroups() {
        BufferedReader br = null;
        try {
            br = new BufferedReader(new InputStreamReader(new FileInputStream("/proc/self/status"), "UTF-8"));
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("Groups:")) {
                    return line.substring(7).trim();
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (br != null) {
                try { br.close(); } catch (Throwable ignored) { }
            }
        }
        return "";
    }

    /** PC 단위 시험용: /proc/self/status 전문 또는 Groups 값에 저장소 GID(0/1015/1023/1028)가 있는지 판정. */
    static boolean hasStorageGroupIn(String text) {
        if (text == null || text.isEmpty()) return true;   // 판독 불가 환경에서는 오탐 방지
        String groupsLine = text;
        int idx = text.indexOf("Groups:");
        if (idx >= 0) {
            int end = text.indexOf('\n', idx);
            groupsLine = (end >= 0 ? text.substring(idx + 7, end) : text.substring(idx + 7)).trim();
        } else {
            groupsLine = text.trim();
        }
        if (groupsLine.isEmpty()) return false;
        String[] parts = groupsLine.split("\\s+");
        for (String p : parts) {
            if ("1028".equals(p) || "1015".equals(p) || "1023".equals(p) || "0".equals(p)) {
                return true;
            }
        }
        return false;
    }

    /** 현재 프로세스가 저장소 보조 그룹을 빠뜨린 채 /sdcard 접근이 막혔는지 반환한다. */
    static boolean isStorageBlocked() {
        String groups = readProcessGroups();
        if (groups.isEmpty() || hasStorageGroupIn(groups)) return false;
        File sd = new File("/sdcard");
        File legacy = new File("/mnt/shell/emulated/0");
        boolean mountExists = sd.exists() || legacy.exists();
        if (!mountExists) return false;
        // 실제 /sdcard 또는 하위 K8Home 읽기가 거부되는지 확인(에뮬레이터·FUSE 없는 환경 오탐 방지)
        if (sd.canRead()) {
            File kh = new File(sd, "K8Home");
            if (!kh.exists() || kh.canRead()) return false;
        }
        return true;
    }

    private static String installStamp(Context context) {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return pi.versionCode + ":" + pi.lastUpdateTime;
        } catch (Throwable ignored) {
            return "0:0";
        }
    }

    /**
     * 보조 그룹 누락이 감지되면 현재 설치(versionCode:lastUpdateTime)당 최대 1회만
     * 알람으로 홈 재실행을 예약하고 프로세스를 종료해 zygote 에서 정상 그룹을 다시 받는다.
     * 재시작을 예약했으면 true 반환.
     */
    static boolean tryRecoverOnce(Activity activity) {
        if (activity == null || !isStorageBlocked()) return false;
        String stamp = installStamp(activity);
        SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (stamp.equals(prefs.getString(KEY_STAMP, ""))) {
            Log.w(TAG, "storage gids still missing after recovery (groups=" + readProcessGroups() + ")");
            return false;
        }
        prefs.edit().putString(KEY_STAMP, stamp).commit();
        Log.w(TAG, "storage gids missing (groups=" + readProcessGroups() + "); scheduling one-time clean restart");
        try {
            AlarmManager alarm = (AlarmManager) activity.getSystemService(Context.ALARM_SERVICE);
            Intent relaunch = new Intent(activity, com.android.launcher3.view.Launcher.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            PendingIntent pi = PendingIntent.getActivity(activity, 9167, relaunch, PendingIntent.FLAG_CANCEL_CURRENT);
            if (alarm != null) {
                alarm.set(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + RELAUNCH_DELAY_MS, pi);
            }
        } catch (Throwable failure) {
            Log.w(TAG, "relaunch alarm failed", failure);
            return false;
        }
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() {
                Process.killProcess(Process.myPid());
            }
        }, 60L);
        return true;
    }
}
