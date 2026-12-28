package kr.blackr.split.hook;

import android.util.Log;
import hmgapi.hook.Bridge;
import hmgapi.hook.MethodHook;
import java.lang.reflect.Method;

/**
 * K8 1.0.85: 순정 분할 프로세스가 뜨자마자, 나중에 가로챌 순정 함수에 빈 후크를 먼저 건다.
 *
 * HMG-API 1.0.2 는 함수를 가로챌 때 Method 의 레지스터 수를 인자 수로 줄이지만 Dalvik JIT 이 이미 번역해 둔 코드는 비우지
 * 않는다. 음악 칸은 처음 열릴 때에야 가로채므로, 블루투스 음악으로 그 함수가 많이 불린 뒤에 분할을 열면 번역된 코드가 모자란
 * 칸으로 실행돼 프로세스가 종료된다(실차 2026-12-26 11:27:22, 재현: lab/jit/run_jit.py).
 * 한 번 걸린 함수에 후크를 더하는 것은 목록에 넣기만 하므로 안전하다. 동작은 바꾸지 않는다.
 */
final class StockHookPrimer {
    private static final String SERVICE = "com.mobis.splitscreen.right.k.w", HOME = "com.mobis.splitscreen.right.SplitScreenHome";
    /** 가로챌 곳: 클래스, 함수, 인자(com.hkmc.splitaidl). 음악·전화 칸의 Feed 들과 같아야 한다(test_primer.py). */
    static final String[][] TARGETS = {
        {SERVICE, "updateBtAudioSplitStatus", "BtAudioSplitStatus"},
        {SERVICE, "updateMusicStreamingSplitStatus", "MusicStreamingSplitStatus"},
        {SERVICE, "updateRadioSplitStatus", "RadioSplitStatus"},
        {SERVICE, "updateNatureSoundSplitStatus", "NatureSoundSplitStatus"},
        {HOME, "a", "BtPhoneSplitStatus"},
    };
    private static boolean done;

    private StockHookPrimer() {}

    static synchronized void install(ClassLoader loader) {
        if (done || loader == null) return;
        done = true;
        int ready = 0;
        for (String[] t : TARGETS) {
            try {
                Method m = Class.forName(t[0], false, loader).getDeclaredMethod(t[1], Class.forName("com.hkmc.splitaidl." + t[2], false, loader));
                m.setAccessible(true);
                Bridge.hookMethod(m, new MethodHook() { });
                ready++;
            } catch (Exception e) { Log.w("K8SplitExt", "primer " + t[1] + ": " + e);
            } catch (LinkageError e) { Log.w("K8SplitExt", "primer " + t[1] + ": " + e); }
        }
        Log.i("K8SplitExt", "primer " + ready + "/" + TARGETS.length);
    }
}
