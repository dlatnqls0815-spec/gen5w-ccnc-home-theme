package io.github.k8home;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 1.0.145: 정적 고우선순위(999) CUSTOM_SHORTCUT 리시버.
 * 안드로이드 오토 장시간 실행 등으로 메모리 부족(LMK)이 발생해 PopupGuardService가 잠시 종료된 상태에서
 * 즐겨찾기(☆) 물리 버튼을 눌러도, 순정 ButtonSettings.HardKeyReceiver(priority 0)보다 먼저 깨어나
 * abortBroadcast()로 버튼 설정 화면 실행을 막고 서비스와 ccNC 테마 홈을 즉시 복구한다.
 * 평소(PopupGuardService 실행 중)에는 동적 리시버(priority 999)가 먼저 처리·차단하므로 중복 실행되지 않는다.
 */
public final class CustomShortcutReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        if (CustomKeyGuard.ACTION_HOME_BLOCK.equals(action)) {
            if (CustomKeyGuard.isUnsafeToInterrupt(context)) return;
            PopupGuardService.start(context);
            CustomKeyGuard.handleHomeBlockBroadcast(context, intent);
            return;
        }
        if (!CustomKeyGuard.ACTION_CUSTOM_SHORTCUT.equals(action)) return;
        if (!ThemePrefs.customKeyHome(context) || CustomKeyGuard.isUnsafeToInterrupt(context)) return;
        PopupGuardService.start(context);
        CustomKeyGuard.handleCustomShortcutBroadcast(context, intent, this);
    }
}
