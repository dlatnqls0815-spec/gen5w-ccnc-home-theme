"""1.0.142 분할 칸·하단바·공조바 통합 전환(ChromeTransition) + 분할 모듈 음성 게이트(VoiceSplitGate) PC 시험.

실제 소스(src/io/github/k8home/ChromeTransition.java, tools/k8_split/VoiceSplitGate.java)를 그대로 컴파일해 돌린다.
  - 분할 열림 신호가 겹쳐 올 때 하단바 창 폭이 애니메이션 도중 바뀌는 횟수: 예전 알고리즘(1.0.141 syncNavBarSideClimate 이식) vs 새 계획
  - 음성 세션(VoiceHold): 듣는 화면 유지 · 순정 결과 화면 숨김 · 끝난 뒤 복원 유예 · 음성 화면을 보기 전 지도 샘플로 끝내지 않음
  - VoiceSplitGate: VR_START 뒤 VR_ACTIVITY_BEGIN 을 버리지 않고 순서대로 넘김, 장면 신호가 먼저 와도 다음 시작 신호 통과
사용: python tools/test_chrome_transition.py   (JAVA_HOME 또는 기본 Temurin 17)
"""
import os
import subprocess
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
JAVA = Path(os.environ.get('JAVA_HOME', r'C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot')) / 'bin'

CHROME_PROBE = r'''
package io.github.k8home;

public class ChromeProbe {
    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        System.out.println("  ok  " + what);
    }

    /** 1.0.141 syncNavBarSideClimate 의 창 폭 처리 그대로(바뀐 것: 창 폭 변경 시각을 기록). */
    static final class OldBar {
        int width = 1920, lastRef = -1; boolean lastOn; long shrinkAt = -1; int jumps; long animStart = -1;
        void sync(int ref, boolean animate, long now) {
            boolean on = ref > 0;
            int target = ref > 0 ? 1920 - ref : 1920;
            boolean changed = on != lastOn || ref != lastRef;
            boolean shouldAnimate = animate && changed && lastRef >= 0;
            lastOn = on; lastRef = ref;
            shrinkAt = -1;   // handler.removeCallbacks(shrinkNavBarForRail)
            if (target >= width) { width = target; }
            else if (shouldAnimate) { shrinkAt = now + 170; animStart = now; }
            else { if (animStart >= 0 && now - animStart < 160) jumps++; width = target; }
        }
        void tick(long now) { if (shrinkAt >= 0 && now >= shrinkAt) { width = 1920 - lastRef; shrinkAt = -1; } }
    }

    static final class NewBar {
        final ChromeTransition t = new ChromeTransition();
        int width = 1920; long shrinkAt = -1; int jumps; long animStart = -1;
        void sync(int ref, boolean animate, long now) {
            int target = ref > 0 ? 1920 - ref : 1920;
            int plan = t.plan(ref, animate, now);
            if (plan == ChromeTransition.NONE) {
                if (t.inFlight(now)) return;
                if (width != target) width = target;
                return;
            }
            shrinkAt = -1;
            if (plan == ChromeTransition.START && target < width) { shrinkAt = now + t.settleDelay(now); animStart = now; return; }
            if (width != target && animStart >= 0 && now - animStart < ChromeTransition.MS) jumps++;
            width = target;
        }
        void tick(long now) { if (shrinkAt >= 0 && now >= shrinkAt) { width = 1920 - t.target(); shrinkAt = -1; t.settled(); } }
    }

    public static void main(String[] a) {
        System.out.println("[ChromeTransition]");
        ChromeTransition t = new ChromeTransition();
        check(t.plan(0, true, 0) == ChromeTransition.SNAP, "첫 부착은 바로 맞춤(SNAP)");
        check(t.plan(0, true, 10) == ChromeTransition.NONE, "같은 목표 신호는 무시(NONE)");
        check(t.plan(94, true, 100) == ChromeTransition.START, "분할 열림 → 전환 시작(START)");
        check(t.shrinking(), "공조바 들어옴 = 하단바 줄어듦");
        check(t.settleDelay(100) == ChromeTransition.SETTLE_MS, "창 폭 맞춤은 시작 +" + ChromeTransition.SETTLE_MS + "ms");
        check(t.plan(94, true, 120) == ChromeTransition.NONE && t.plan(94, true, 140) == ChromeTransition.NONE
            && t.plan(94, false, 150) == ChromeTransition.NONE, "진행 중 중복 신호 3번(리스너·관찰자·폴링) 모두 무시");
        check(t.inFlight(200) && t.settleDelay(200) == 76, "중복 신호 뒤에도 끝 시각 그대로(+176ms)");
        check(t.plan(0, true, 210) == ChromeTransition.START && !t.shrinking(), "도중에 닫힘 → 반대 방향 전환");
        t.settled();
        check(!t.inFlight(300), "끝난 뒤 진행 중 아님");
        check(t.starts() == 2 && t.snaps() == 1 && t.ignored() == 4, "시작 2 · 바로 맞춤 1 · 무시 4");

        // 분할 열림 신호 중복 재현: 우리 손잡이(0ms) → 순정 리스너(20ms) → split_screen_status 관찰자(35ms) → 폴링(80ms)
        long[] signals = {0, 20, 35, 80};
        OldBar old = new OldBar(); NewBar nw = new NewBar();
        old.sync(0, false, -1000); nw.sync(0, false, -1000);
        java.util.List<String> oldTrace = new java.util.ArrayList<String>(), newTrace = new java.util.ArrayList<String>();
        int oldW = old.width, newW = nw.width;
        for (long now = 0; now <= 400; now++) {
            for (long s : signals) if (s == now) { old.sync(94, true, now); nw.sync(94, true, now); }
            old.tick(now); nw.tick(now);
            if (old.width != oldW) { oldTrace.add(now + "ms:" + old.width); oldW = old.width; }
            if (nw.width != newW) { newTrace.add(now + "ms:" + nw.width); newW = nw.width; }
        }
        System.out.println("  1.0.141 창 폭 변경: " + oldTrace + " (애니메이션 도중 " + old.jumps + "번)");
        System.out.println("  1.0.142 창 폭 변경: " + newTrace + " (애니메이션 도중 " + nw.jumps + "번)");
        check(old.jumps >= 1 && oldTrace.size() == 1 && oldTrace.get(0).startsWith("20ms"), "예전: 두 번째 신호(20ms)에 폭이 바로 바뀜(재현)");
        check(nw.jumps == 0 && newTrace.size() == 1 && newTrace.get(0).equals("176ms:1826"), "새 계획: 애니메이션 끝(176ms)에 한 번만 1826");

        System.out.println("[VoiceHold]");
        ChromeTransition.VoiceHold v = new ChromeTransition.VoiceHold();
        check(v.phase(true, false, 0) == ChromeTransition.VoiceHold.OFF, "VR_START 없고 HMG 없으면 음성 아님(기존 처리)");
        v.start(1000);
        check(!v.backToMap(1010), "VR_START 직후(음성 화면 뜨기 전) 지도 샘플로는 끝내지 않음");
        check(v.phase(false, true, 1100) == ChromeTransition.VoiceHold.KEEP, "음성 화면이 뜨기 전 다른 앱이 잠깐 앞으로 읽혀도 유지(1.0.151)");
        check(v.phase(false, true, 1000 + ChromeTransition.VoiceHold.ENTER_MS) == ChromeTransition.VoiceHold.OFF, "2초가 지나도 음성 화면이 없으면 기존 처리");
        check(v.phase(true, true, 1200) == ChromeTransition.VoiceHold.KEEP, "듣는 화면: 하단바·공조바·분할 유지");
        check(v.holdsSplit(1200), "음성 중 순정 분할 꺼짐 신호는 사용자 닫기 아님");
        v.stockScene(3000);
        check(v.phase(true, true, 3100) == ChromeTransition.VoiceHold.HIDE, "순정 결과 화면(장소 선택): 숨김(세션 유지)");
        check(v.phase(false, true, 3200) == ChromeTransition.VoiceHold.OFF, "음성 앱이 앞이 아니면 음성 처리 안 함");
        check(v.backToMap(5000) && !v.active(5000), "지도 복귀(음성 화면 본 뒤) → 음성 끝");
        check(v.holdsSplit(6900) && !v.holdsSplit(7100), "끝난 뒤 2초 동안만 순정 분할 복귀를 기다림");
        v.stockScene(10000);
        check(v.phase(true, true, 10100) == ChromeTransition.VoiceHold.HIDE, "VR_START 없이 HMG 장면 신호만 와도 숨김");
        check(!v.active(10000 + ChromeTransition.VoiceHold.MAX_MS + 1), "끝 방송이 안 와도 45초 뒤 풀림");
        v.start(100000); v.end(100500);
        check(v.phase(true, false, 100600) == ChromeTransition.VoiceHold.OFF, "VR_FINISH 뒤에는 음성 아님");
        System.out.println("CHROME_TRANSITION_OK");
    }
}
'''

GATE_STUBS = {
    'android/content/Context.java': 'package android.content; public class Context { }',
    'android/content/ContextWrapper.java': 'package android.content; public class ContextWrapper extends Context {'
        ' public Intent registerReceiver(BroadcastReceiver r, IntentFilter f) { return null; }'
        ' public Intent registerReceiver(BroadcastReceiver r, IntentFilter f, String p, android.os.Handler h) { return null; }'
        ' public void unregisterReceiver(BroadcastReceiver r) { } }',
    'android/os/Handler.java': 'package android.os; public class Handler { }',
    'android/content/Intent.java': 'package android.content; public class Intent { private final String a;'
        ' public Intent(String a) { this.a = a; } public String getAction() { return a; } }',
    'android/content/IntentFilter.java': 'package android.content; public class IntentFilter {'
        ' public boolean hasAction(String a) { return false; } }',
    'android/content/BroadcastReceiver.java': 'package android.content; public abstract class BroadcastReceiver {'
        ' public abstract void onReceive(Context c, Intent i); }',
    'android/util/Log.java': 'package android.util; public class Log { public static int i(String t, String m) { return 0; } }',
    'hmgapi/hook/ModContext.java': 'package hmgapi.hook; public class ModContext { public void log(String s) { } }',
    'hmgapi/hook/MethodHook.java': 'package hmgapi.hook; public abstract class MethodHook {'
        ' public static class Param { public Object[] args; public Object thisObject; }'
        ' protected void beforeHookedMethod(Param p) { } protected void afterHookedMethod(Param p) { } }',
    'hmgapi/hook/Bridge.java': 'package hmgapi.hook; public class Bridge {'
        ' public static void hookMethod(java.lang.reflect.Method m, MethodHook h) { } }',
}

GATE_PROBE = r'''
package kr.blackr.split.hook;

import android.content.*;
import java.util.*;

public class GateProbe {
    static final List<String> got = new ArrayList<String>();
    static final BroadcastReceiver stock = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) { got.add(i.getAction().replace("com.mobis.intent.action.", "").replace("com.hkmc.intent.action.", "")); }
    };
    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what + " got=" + got);
        System.out.println("  ok  " + what);
    }
    public static void main(String[] a) {
        System.out.println("[VoiceSplitGate]");
        VoiceSplitGate.Gate g = new VoiceSplitGate.Gate(stock);
        Context c = new Context();
        g.onReceive(c, new Intent(VoiceSplitGate.START));
        g.onReceive(c, new Intent(VoiceSplitGate.BEGIN));
        g.onReceive(c, new Intent(VoiceSplitGate.DIALOG_START));
        g.onReceive(c, new Intent(VoiceSplitGate.CMD));
        check(got.equals(Arrays.asList("VR_CMD")), "듣는 동안 시작 신호 3개를 붙잡음(순정 분할 그대로), 명령은 통과");
        check(g.held != null, "holding() 참");
        g.release();
        check(got.equals(Arrays.asList("VR_CMD", "VR_START", "VR_ACTIVITY_BEGIN", "start_dialog_vr")),
            "순정 결과 화면: 붙잡은 신호를 도착 순서대로 모두 넘김(VR_ACTIVITY_BEGIN 포함 → 순정 분할 비킴)");
        g.onReceive(c, new Intent(VoiceSplitGate.BEGIN));
        check(got.get(got.size() - 1).equals("VR_ACTIVITY_BEGIN"), "넘긴 뒤 같은 세션의 시작 신호는 바로 통과");
        g.onReceive(c, new Intent(VoiceSplitGate.FINISH));
        check(got.get(got.size() - 1).equals("VR_FINISH") && g.held == null, "끝 신호 전달·초기화(순정 분할 복귀)");
        got.clear();
        g.onReceive(c, new Intent(VoiceSplitGate.START));
        g.onReceive(c, new Intent(VoiceSplitGate.FINISH));
        check(got.isEmpty(), "결과 화면 없이 끝난 세션: 시작·끝 모두 순정에 안 감(분할 유지, 기존과 같음)");
        g.release();   // 장면 신호가 VR_START 보다 먼저 도착
        g.onReceive(c, new Intent(VoiceSplitGate.START));
        g.onReceive(c, new Intent(VoiceSplitGate.BEGIN));
        check(got.equals(Arrays.asList("VR_START", "VR_ACTIVITY_BEGIN")), "장면 신호가 먼저 와도 뒤이은 시작 신호가 순정에 감");
        g.onReceive(c, new Intent(VoiceSplitGate.FINISH));
        got.clear();
        g.onReceive(c, new Intent(VoiceSplitGate.START));
        g.onReceive(c, new Intent(VoiceSplitGate.START));
        g.release();
        check(got.equals(Arrays.asList("VR_START")), "같은 신호가 두 번 와도 한 번만 넘김");
        System.out.println("VOICE_GATE_OK");
    }
}
'''


def run(cmd, cwd):
    r = subprocess.run(cmd, cwd=cwd, capture_output=True, text=True, encoding='utf-8', errors='replace')
    sys.stdout.write(r.stdout)
    if r.returncode:
        sys.stdout.write(r.stderr)
        raise SystemExit(r.returncode)


def main():
    with tempfile.TemporaryDirectory() as tmp:
        t = Path(tmp)
        a = t / 'chrome'
        (a / 'io/github/k8home').mkdir(parents=True)
        (a / 'io/github/k8home/ChromeProbe.java').write_text(CHROME_PROBE, encoding='utf-8')
        run([str(JAVA / 'javac'), '-encoding', 'UTF-8', '-d', str(a / 'out'),
             str(ROOT / 'src/io/github/k8home/ChromeTransition.java'), str(a / 'io/github/k8home/ChromeProbe.java')], a)
        run([str(JAVA / 'java'), '-Dsun.stdout.encoding=UTF-8', '-Dfile.encoding=UTF-8', '-cp', str(a / 'out'), 'io.github.k8home.ChromeProbe'], a)

        b = t / 'gate'
        for rel, body in GATE_STUBS.items():
            f = b / 'src' / rel
            f.parent.mkdir(parents=True, exist_ok=True)
            f.write_text(body, encoding='utf-8')
        probe = b / 'src/kr/blackr/split/hook/GateProbe.java'
        probe.parent.mkdir(parents=True, exist_ok=True)
        probe.write_text(GATE_PROBE, encoding='utf-8')
        srcs = [str(p) for p in (b / 'src').rglob('*.java')] + [str(ROOT / 'tools/k8_split/VoiceSplitGate.java')]
        run([str(JAVA / 'javac'), '-encoding', 'UTF-8', '-d', str(b / 'out')] + srcs, b)
        run([str(JAVA / 'java'), '-Dsun.stdout.encoding=UTF-8', '-Dfile.encoding=UTF-8', '-cp', str(b / 'out'), 'kr.blackr.split.hook.GateProbe'], b)
    print('TEST_CHROME_TRANSITION_OK')


if __name__ == '__main__':
    main()
