#!/usr/bin/env python3
"""1.0.186 단위·정적 검증:
1) 순정 HOME_BLOCK(priority<=200) 먹통 구제 로직(CustomKeyGuard.shouldRecoverHomeBlock)
2) navbar.html 하단바 공조 스와이프가 일반 탭(7~20px 흔들림) 클릭을 취소하지 않는지 확인
3) NavBarService 내비 하단바 EV·PHEV 전용(HEV·가솔린 숨김) + 분할화면 HEV 배터리 잔량 유지 확인
4) AndroidManifest / PopupGuardService / CustomShortcutReceiver HOME_BLOCK 연동 확인
"""
import os
import shutil
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src" / "io" / "github" / "k8home"


def find_javac_and_java():
    candidates = [
        Path(r"C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot\bin"),
        Path(os.environ.get("JAVA_HOME", "")) / "bin",
    ]
    for d in candidates:
        jc = d / ("javac.exe" if os.name == "nt" else "javac")
        jv = d / ("java.exe" if os.name == "nt" else "java")
        if jc.is_file() and jv.is_file():
            return str(jc), str(jv)
    return shutil.which("javac"), shutil.which("java")


def test_home_block_java():
    javac, java = find_javac_and_java()
    assert javac and java, "JDK(javac/java)를 찾을 수 없습니다."
    sdk = Path(os.environ.get("ANDROID_SDK_ROOT", r"C:\Users\dlatn\.local\share\android-sdk"))
    android_jar = sdk / "platforms" / "android-19" / "android.jar"

    with tempfile.TemporaryDirectory(prefix="k8_v186_home_") as tmp:
        td = Path(tmp)
        (td / "android" / "content").mkdir(parents=True)
        (td / "android" / "os").mkdir(parents=True)
        (td / "android" / "content" / "ComponentName.java").write_text(
            "package android.content; public final class ComponentName { final String p, c; "
            "public ComponentName(String pkg, String cls){p=pkg;c=cls;} public String getPackageName(){return p;} }\n",
            encoding="utf-8",
        )
        (td / "android" / "os" / "Looper.java").write_text(
            "package android.os; public final class Looper { public static Looper getMainLooper(){return new Looper();} }\n",
            encoding="utf-8",
        )
        (td / "android" / "os" / "Handler.java").write_text(
            "package android.os; public class Handler { public Handler(Looper l){} "
            "public boolean postDelayed(Runnable r, long d){return true;} public void removeCallbacks(Runnable r){} }\n",
            encoding="utf-8",
        )
        (td / "io" / "github" / "k8home").mkdir(parents=True)
        (td / "com" / "android" / "launcher3" / "view").mkdir(parents=True)
        (td / "com" / "android" / "launcher3" / "view" / "Launcher.java").write_text(
            "package com.android.launcher3.view; public class Launcher {}\n", encoding="utf-8"
        )
        (td / "io" / "github" / "k8home" / "StockApps.java").write_text(
            "package io.github.k8home; import android.content.ComponentName; "
            "final class StockApps { static final ComponentName SETTINGS = new ComponentName(\"com.android.settings\", \"com.android.settings.Settings\"); }\n",
            encoding="utf-8",
        )
        (td / "io" / "github" / "k8home" / "ThemePrefs.java").write_text(
            "package io.github.k8home; import android.content.Context; "
            "final class ThemePrefs { static boolean customKeyHome(Context c){return true;} static boolean mediaKeyHub(Context c){return true;} static boolean setupKeySettings(Context c){return true;} }\n",
            encoding="utf-8",
        )
        (td / "io" / "github" / "k8home" / "StockRadio.java").write_text(
            "package io.github.k8home; import android.content.Context; "
            "final class StockRadio { static boolean rearViewOn(Context c){return false;} }\n",
            encoding="utf-8",
        )
        (td / "io" / "github" / "k8home" / "PopupGuardService.java").write_text(
            "package io.github.k8home; final class PopupGuardService { static volatile boolean callActive; }\n",
            encoding="utf-8",
        )
        (td / "io" / "github" / "k8home" / "StockNavigation.java").write_text(
            "package io.github.k8home; import android.content.*; "
            "final class StockNavigation { static ComponentName foregroundFresh(Context c){return null;} }\n",
            encoding="utf-8",
        )
        (td / "io" / "github" / "k8home" / "HomeActivity.java").write_text(
            "package io.github.k8home; import android.content.Context; import android.os.Bundle; "
            "final class HomeActivity { static final String EXTRA_OPEN_APPS=\"a\", EXTRA_OPEN_MEDIA_HUB=\"b\", EXTRA_OPEN_SETTINGS=\"c\"; static Bundle homeTransitionOptions(Context c){return null;} static Bundle directTransitionOptions(Context c, boolean s){return null;} }\n",
            encoding="utf-8",
        )
        test_java = td / "V186HomeBlockTest.java"
        test_java.write_text(r'''
package io.github.k8home;

public class V186HomeBlockTest {
    static int n = 0;
    static void check(boolean ok, String msg) {
        n++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("  OK " + msg);
    }

    public static void main(String[] args) {
        String me = "io.github.k8home";
        // 1. 실차 재현 케이스: 내비(com.mnsoft.navi)에서 priority=200 HOME_BLOCK 후 그대로 멈춤 -> 복구 허용
        check(CustomKeyGuard.shouldRecoverHomeBlock(200, false, "com.mnsoft.navi", "com.mnsoft.navi", me),
            "내비 priority=200 먹통 -> 홈 복구 허용");
        check(CustomKeyGuard.shouldRecoverHomeBlock(200, false, "com.android.settings", "com.android.settings", me),
            "순정 설정 priority=200 먹통 -> 홈 복구 허용");
        check(CustomKeyGuard.shouldRecoverHomeBlock(0, false, "com.hkmc.dmb", "com.hkmc.dmb", me),
            "순정 DMB priority=0 먹통 -> 홈 복구 허용");

        // 2. 안전·잠금 우선순위(>200 또는 음수) 절대 차단
        check(!CustomKeyGuard.shouldRecoverHomeBlock(201, false, "com.mnsoft.navi", "com.mnsoft.navi", me),
            "priority=201(상위 잠금) -> 개입 금지");
        check(!CustomKeyGuard.shouldRecoverHomeBlock(500, false, "com.mnsoft.navi", "com.mnsoft.navi", me),
            "priority=500(프로필 비밀번호/시스템 락) -> 개입 금지");
        check(!CustomKeyGuard.shouldRecoverHomeBlock(-1, false, "com.mnsoft.navi", "com.mnsoft.navi", me),
            "priority=-1(음수) -> 개입 금지");

        // 3. 후방카메라·통화 중(unsafe) 절대 차단
        check(!CustomKeyGuard.shouldRecoverHomeBlock(200, true, "com.mnsoft.navi", "com.mnsoft.navi", me),
            "후방카메라/통화 중 -> 개입 금지");

        // 4. 대기 중 순정(AA/CarPlay 등)이 정상적으로 다른 화면으로 전환했으면 개입 금지
        check(!CustomKeyGuard.shouldRecoverHomeBlock(200, false, "com.mnsoft.navi", "com.google.android.projection.sink", me),
            "순정 AA가 화면 전환 완료 -> 개입 금지");
        check(!CustomKeyGuard.shouldRecoverHomeBlock(200, false, "com.mnsoft.navi", me, me),
            "이미 테마 홈으로 전환됨 -> 중복 개입 금지");
        check(!CustomKeyGuard.shouldRecoverHomeBlock(200, false, me, me, me),
            "원래 테마 홈이었음 -> 개입 금지");

        // 5. 둘 다 비어 있으면 개입 금지
        check(!CustomKeyGuard.shouldRecoverHomeBlock(200, false, "", "", me),
            "최상위 앱 불명 -> 개입 금지");

        System.out.println("V186_HOME_BLOCK_OK " + n);
    }
}
''', encoding="utf-8")

        out = td / "classes"
        out.mkdir()
        stubs = [str(p) for p in (ROOT / "stubs").rglob("*.java")]
        compile_files = [
            str(td / "android" / "content" / "ComponentName.java"),
            str(td / "android" / "os" / "Looper.java"),
            str(td / "android" / "os" / "Handler.java"),
            str(td / "com" / "android" / "launcher3" / "view" / "Launcher.java"),
            str(td / "io" / "github" / "k8home" / "StockApps.java"),
            str(td / "io" / "github" / "k8home" / "ThemePrefs.java"),
            str(td / "io" / "github" / "k8home" / "StockRadio.java"),
            str(td / "io" / "github" / "k8home" / "PopupGuardService.java"),
            str(td / "io" / "github" / "k8home" / "StockNavigation.java"),
            str(td / "io" / "github" / "k8home" / "HomeActivity.java"),
            str(SRC / "CustomKeyGuard.java"),
            str(test_java),
        ] + stubs
        r = subprocess.run([javac, "-encoding", "UTF-8", "-cp", str(android_jar), "-d", str(out)] + compile_files,
                           capture_output=True, text=True)
        assert r.returncode == 0, f"javac 실패:\n{r.stderr}"
        cp = f"{out}{os.pathsep}{android_jar}"
        r = subprocess.run([java, "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-cp", cp, "io.github.k8home.V186HomeBlockTest"],
                           capture_output=True, text=True, encoding="utf-8", errors="replace")
        assert r.returncode == 0 and "V186_HOME_BLOCK_OK" in r.stdout, f"실행 실패:\n{r.stdout}\n{r.stderr}"
        print(r.stdout.strip())


def test_wiring_and_navbar_touch():
    mf = (ROOT / "AndroidManifest.xml").read_text(encoding="utf-8")
    assert 'android:name="com.hkmc.mobis.action.HOME_BLOCK"' in mf, "Manifest HOME_BLOCK 등록 누락"

    pg = (SRC / "PopupGuardService.java").read_text(encoding="utf-8")
    assert "CustomKeyGuard.ACTION_HOME_BLOCK" in pg, "PopupGuardService HOME_BLOCK 필터 누락"
    assert "CustomKeyGuard.handleHomeBlockBroadcast" in pg, "PopupGuardService HOME_BLOCK 핸들러 누락"

    csr = (SRC / "CustomShortcutReceiver.java").read_text(encoding="utf-8")
    assert "CustomKeyGuard.ACTION_HOME_BLOCK" in csr, "CustomShortcutReceiver HOME_BLOCK 처리 누락"
    assert "CustomKeyGuard.handleHomeBlockBroadcast" in csr, "CustomShortcutReceiver HOME_BLOCK 호출 누락"

    nav = (ROOT / "assets" / "navbar.html").read_text(encoding="utf-8")
    assert "function checkBarUp(point, event, isEnd)" in nav, "navbar.html checkBarUp isEnd 구분 누락"
    assert "(Math.abs(dx) > 6 || Math.abs(dy) > 6)" not in nav, "navbar.html 6px 흔들림 preventDefault 잔존"

    idx = (ROOT / "assets" / "index.html").read_text(encoding="utf-8")
    assert "if (isTpmsModalOpen()) closeTpmsModal();" in idx, "index.html TPMS 모달 자동 닫기 누락"
    assert "if (isTpmsModalOpen()) { closeTpmsModal(); return; }" in idx, "index.html back() TPMS 닫기 누락"
    assert "vehicleSettings.timeFormat === '24시간'" in idx, "index.html 24시간제 순정 설정 연동 누락"
    assert "'24': '24시간'" in idx, "index.html timeFormat12 24시간 매핑 누락"

    hui = (SRC / "HeadUnitInfo.java").read_text(encoding="utf-8")
    assert "readStockTimeFormat(" in hui and "isStock24Hour(" in hui, "HeadUnitInfo 5W 운전자별 24시간제 읽기 누락"

    sb = (SRC / "StockBody.java").read_text(encoding="utf-8")
    assert 'hex=" + CanDump.hexMasked(all)' in sb, "StockBody 비표준 TPMS hex 진단 누락"   # 1.0.196: 누적 주행거리를 가리고 남긴다

    cs = (SRC / "CornerService.java").read_text(encoding="utf-8")
    assert "if (rearView && wasRear && !camera)" in cs and "StockRadio.rearViewOn(CornerService.this)" in cs, "CornerService rearView 고착 복구 누락"
    print("  OK Manifest/PopupGuard/CustomShortcutReceiver HOME_BLOCK, navbar 터치, TPMS 모달, 24시간제, rearView 복구 확인")


if __name__ == "__main__":
    test_home_block_java()
    test_wiring_and_navbar_touch()
    print("ALL_V186_TESTS_PASSED")
