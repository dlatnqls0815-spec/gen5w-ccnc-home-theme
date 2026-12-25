package io.github.k8home;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.util.Log;

/**
 * 1.0.27: 에뮬레이터에서만 쓰는 가짜 순정(내비 지도 화면 + 분할 화면 관리자). 차에서는 on() 이 거짓이라 아무것도 안 바뀐다.
 * - 지도를 누르면 EmuNaviActivity(가짜 지도)를 열고, 그 화면을 순정 지도(StockNavigation.MAP)로 여긴다.
 * - SPLIT: 순정 SplitScreenManager 대신. 반사로 부르는 이름·인자를 그대로 갖고, 켬/끔을 바꾸면 하단바 서비스에
 *   순정 onChangeOnOff 와 같은 알림을 보낸다.
 */
final class EmuStock {
    private static final String TAG = "K8Emu";
    static final ComponentName NAVI = new ComponentName("io.github.k8home", "io.github.k8home.EmuNaviActivity");

    static boolean on() {
        return NavBarService.isEmulator();
    }

    /** 에뮬레이터이고 진짜 순정 내비가 없을 때만 가짜를 쓴다. */
    static boolean useFakeNavi(Context context) {
        if (!on()) return false;
        try {
            context.getPackageManager().getPackageInfo(StockNavigation.PACKAGE, 0);
            return false;
        } catch (PackageManager.NameNotFoundException missing) {
            return true;
        }
    }

    static boolean openNavi(Context context) {
        try {
            context.startActivity(new Intent().setComponent(NAVI)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
            Log.i(TAG, "fake navi opened");
            return true;
        } catch (RuntimeException failure) {
            Log.w(TAG, "fake navi open failed", failure);
            return false;
        }
    }

    static final SplitManager SPLIT = new SplitManager();

    /** 순정 com.hkmc.split.manager.SplitScreenManager 흉내. 이름·인자 모양만 같다(반사 getMethod 용). */
    static final class SplitManager {
        private volatile boolean userOn;
        private volatile boolean buttonOn = true;

        public boolean isSplitScreenOn(boolean ignoreVr) { return userOn; }
        public boolean isSSUserOn() { return userOn; }
        public boolean isSSUserOn(boolean a, boolean b) { return userOn; }
        public boolean requestSplitScreenOn(boolean on, boolean isUser) { return change(on); }
        public boolean requestSplitScreenOn(boolean on, boolean isUser, boolean extra) { return change(on); }
        public boolean requestSplitButton(boolean show) { buttonOn = show; Log.i(TAG, "fake stock splitBtn " + show); return true; }
        public boolean isSplitButtonOn() { return buttonOn; }
        public boolean addBtnOffScreen(String name) { Log.i(TAG, "fake stock addBtnOff " + name); return true; }
        public boolean removeBtnOffScreen(String name) { Log.i(TAG, "fake stock removeBtnOff " + name); return true; }
        public boolean removeBtnOffScreen(String name, boolean a, boolean b) { return true; }
        public boolean isSSOsdShowing(int type) { return false; }

        /** 1.0.142 시험: 알림 없이 상태만 바꾼다(알림은 시험이 따로 겹쳐 보냄). */
        void setQuiet(boolean on) { userOn = on; }

        private boolean change(boolean on) {
            boolean was = userOn;
            userOn = on;
            Log.i(TAG, "fake stock split " + on);
            if (was != on) NavBarService.emuStockSplitChanged(on);
            return true;
        }
    }

    private EmuStock() { }
}
