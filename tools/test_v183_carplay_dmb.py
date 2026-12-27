#!/usr/bin/env python3
"""1.0.183 단위·정적 검증: AA↔Apple CarPlay 전환/진입 + DMB 방송국 로고/하단 바로가기/독립 타일."""
import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
JAVA_SRC = ROOT / "src" / "io" / "github" / "k8home"
INDEX_HTML = ROOT / "assets" / "index.html"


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


def test_projection_state_java():
    javac, java = find_javac_and_java()
    assert javac and java, "JDK(javac/java)를 찾을 수 없습니다."
    with tempfile.TemporaryDirectory(prefix="k8_v183_proj_") as tmp:
        tdir = Path(tmp)
        # 최소 Android 스텁 (SharedPreferences, Context, SystemClock)
        (tdir / "android" / "content").mkdir(parents=True)
        (tdir / "android" / "os").mkdir(parents=True)
        (tdir / "android" / "content" / "Context.java").write_text(
            "package android.content;\n"
            "public class Context {\n"
            "  public static final int MODE_PRIVATE = 0;\n"
            "  public SharedPreferences getSharedPreferences(String n, int m) { return null; }\n"
            "  public Context getApplicationContext() { return this; }\n"
            "  public Object getSystemService(String n) { return null; }\n"
            "}\n", encoding="utf-8"
        )
        (tdir / "android" / "content" / "SharedPreferences.java").write_text(
            "package android.content;\n"
            "public interface SharedPreferences {\n"
            "  boolean contains(String k);\n"
            "  String getString(String k, String d);\n"
            "  boolean getBoolean(String k, boolean d);\n"
            "  long getLong(String k, long d);\n"
            "  Editor edit();\n"
            "  interface Editor {\n"
            "    Editor putString(String k, String v);\n"
            "    Editor putBoolean(String k, boolean v);\n"
            "    Editor putLong(String k, long v);\n"
            "    void apply();\n"
            "  }\n"
            "}\n", encoding="utf-8"
        )
        (tdir / "android" / "os" / "SystemClock.java").write_text(
            "package android.os;\n"
            "public class SystemClock { public static long elapsedRealtime() { return 1000L; } }\n",
            encoding="utf-8"
        )
        pkg_dir = tdir / "io" / "github" / "k8home"
        pkg_dir.mkdir(parents=True)
        shutil.copy(JAVA_SRC / "ProjectionState.java", pkg_dir / "ProjectionState.java")
        (pkg_dir / "ProjectionStateTest.java").write_text(r'''
package io.github.k8home;

import android.content.SharedPreferences;
import java.util.HashMap;
import java.util.Map;

public class ProjectionStateTest {
    static class MemPrefs implements SharedPreferences {
        final Map<String, Object> m = new HashMap<String, Object>();
        public boolean contains(String k) { return m.containsKey(k); }
        public String getString(String k, String d) { Object v = m.get(k); return v instanceof String ? (String) v : d; }
        public boolean getBoolean(String k, boolean d) { Object v = m.get(k); return v instanceof Boolean ? (Boolean) v : d; }
        public long getLong(String k, long d) { Object v = m.get(k); return v instanceof Long ? (Long) v : d; }
        public Editor edit() {
            return new Editor() {
                public Editor putString(String k, String v) { m.put(k, v); return this; }
                public Editor putBoolean(String k, boolean v) { m.put(k, v); return this; }
                public Editor putLong(String k, long v) { m.put(k, v); return this; }
                public void apply() {}
            };
        }
    }

    static void eq(Object a, Object b, String msg) {
        if (a == null ? b != null : !a.equals(b)) {
            throw new AssertionError(msg + ": expected=" + b + " actual=" + a);
        }
    }

    public static void main(String[] args) {
        ProjectionState.Snapshot s = new ProjectionState.Snapshot(false, false, 0, 0, "", "");
        eq(s.displayKind(""), "aa", "initial default is aa");
        eq(s.isConnected(), false, "initial disconnected");

        // 1. CarPlay 연결 → carplay 전환
        s = ProjectionState.applyConnectionEvent(s, "carplay", true, 100L);
        eq(s.displayKind(""), "carplay", "carplay connected -> carplay");
        eq(s.isConnected(), true, "carplay connected flag");
        eq(s.activePackage(), ProjectionState.PKG_CARPLAY, "carplay active package");

        // 2. CarPlay 해제 → 기본 aa 로 원복
        s = ProjectionState.applyConnectionEvent(s, "carplay", false, 200L);
        eq(s.displayKind(""), "aa", "carplay detached -> revert aa");
        eq(s.isConnected(), false, "carplay detached -> disconnected");

        // 3. AA 연결 후 동시에 CarPlay 연결 → 최신(CarPlay) 우선
        s = ProjectionState.applyConnectionEvent(s, "aa", true, 300L);
        eq(s.displayKind(""), "aa", "aa connected");
        s = ProjectionState.applyConnectionEvent(s, "carplay", true, 400L);
        eq(s.displayKind(""), "carplay", "dual connected -> latest carplay");
        eq(s.aaConnected, true, "aa still connected");
        eq(s.carplayConnected, true, "carplay connected");

        // 4. 동시 연결 중 CarPlay만 해제 → 남아 있는 AA로 자연 전환
        s = ProjectionState.applyConnectionEvent(s, "carplay", false, 500L);
        eq(s.displayKind(""), "aa", "carplay detached while aa connected -> aa");
        eq(s.isConnected(), true, "still connected via aa");

        // 5. 순정 status_change 빈 패키지 → 모두 해제 & 원복
        s = ProjectionState.applyStatusBroadcast(s, "", 600L);
        eq(s.isConnected(), false, "empty status broadcast clears all");
        eq(s.displayKind(""), "aa", "empty status -> revert aa");

        // 6. 순정 status_change CarPlay 패키지 → CarPlay 전환
        s = ProjectionState.applyStatusBroadcast(s, ProjectionState.PKG_CARPLAY, 700L);
        eq(s.displayKind(""), "carplay", "status broadcast carplay");
        eq(s.isConnected(), true, "status broadcast connected");

        // 7. 미디어 소스가 carplay면 연결/종류 보조 반영
        ProjectionState.Snapshot empty = new ProjectionState.Snapshot(false, false, 0, 0, "", "");
        eq(empty.displayKind("carplay"), "carplay", "media source carplay override");
        eq(empty.isConnectedWithMedia("carplay"), true, "media source carplay connected");

        // 8. 구버전 SharedPreferences(package만 존재) 하위호환 + 저장/복원
        MemPrefs legacy = new MemPrefs();
        legacy.m.put("package", ProjectionState.PKG_CARPLAY);
        ProjectionState.Snapshot ls = ProjectionState.read(legacy);
        eq(ls.carplayConnected, true, "legacy carplay package recognized");
        eq(ls.displayKind(""), "carplay", "legacy carplay displayKind");
        ProjectionState.write(legacy, ProjectionState.applyConnectionEvent(ls, "carplay", false, 800L));
        ProjectionState.Snapshot after = ProjectionState.read(legacy);
        eq(after.isConnected(), false, "written disconnect persists");
        eq(after.displayKind(""), "aa", "written disconnect reverts to aa");

        System.out.println("PROJECTION_STATE_TEST_OK");
    }
}
''', encoding="utf-8")
        files = [
            str(tdir / "android" / "content" / "Context.java"),
            str(tdir / "android" / "content" / "SharedPreferences.java"),
            str(tdir / "android" / "os" / "SystemClock.java"),
            str(pkg_dir / "ProjectionState.java"),
            str(pkg_dir / "ProjectionStateTest.java"),
        ]
        r = subprocess.run([javac, "-encoding", "UTF-8", "-d", str(tdir)] + files, capture_output=True, text=True)
        assert r.returncode == 0, f"javac 실패:\n{r.stderr}"
        r = subprocess.run([java, "-cp", str(tdir), "io.github.k8home.ProjectionStateTest"], capture_output=True, text=True)
        assert r.returncode == 0 and "PROJECTION_STATE_TEST_OK" in r.stdout, f"실행 실패:\n{r.stdout}\n{r.stderr}"
    print("[PASS] ProjectionState Java 단위 테스트")


def test_dmb_and_carplay_static():
    # 1. PopupGuardService CarPlay 방송 6종 수신 등록 및 처리
    pg = (JAVA_SRC / "PopupGuardService.java").read_text(encoding="utf-8")
    for act in [
        "ACTION_CARPLAY_USB_ATTACHED",
        "ACTION_CARPLAY_USB_DETACHED",
        "ACTION_CARPLAY_BT_ATTACHED",
        "ACTION_CARPLAY_BT_DETACHED",
        "ACTION_DIPO_START",
        "ACTION_DIPO_CLOSE",
    ]:
        assert pg.count(act) >= 2, f"PopupGuardService에 {act} 필터+핸들러 누락"

    # 2. HomeActivity CarPlay 라우팅 + media-player carplay 분기
    ha = (JAVA_SRC / "HomeActivity.java").read_text(encoding="utf-8")
    assert '"carplay".equals(media.source)' in ha and 'openProjectionScreen("carplay")' in ha, \
        "HomeActivity media-player carplay 분기 누락"
    assert "ProjectionState.read" in ha, "HomeActivity ProjectionState 미연동"
    assert ha.count("probeStockCarPlayAsync()") == 2, \
        f"probeStockCarPlayAsync() 선언 1 + pushAllToPage 호출 1이어야 함 (현재 {ha.count('probeStockCarPlayAsync()')})"

    # 3. StationArt + MediaCoverController DMB 로고 연동
    sa = (JAVA_SRC / "StationArt.java").read_text(encoding="utf-8")
    assert "static boolean isDmb(" in sa and "static boolean isStationSource(" in sa, \
        "StationArt DMB 지원 메서드 누락"
    assert "radio.dmbLogo(name)" in sa, "StationArt가 StockRadio.dmbLogo를 호출해야 함"

    mcc = (JAVA_SRC / "MediaCoverController.java").read_text(encoding="utf-8")
    assert "StationArt.isStationSource(source)" in mcc, "MediaCoverController가 DMB를 StationArt 대상으로 처리해야 함"

    # 4. SplitMediaBridge DMB 모드 22/23 매핑
    smb = (JAVA_SRC / "SplitMediaBridge.java").read_text(encoding="utf-8")
    assert 'case 22: case 23: return "dmb";' in smb, "SplitMediaBridge DMB 모드 매핑 누락"

    # 5. StockRadio DMB 방송국 매핑
    sr = (JAVA_SRC / "StockRadio.java").read_text(encoding="utf-8")
    for st, code in [("TBC", "0x14"), ("KBS", "0x04"), ("MBC", "0x09"), ("SBS", "0x0d"), ("YTN", "0x22"), ("OBS", "0x26")]:
        assert f'{{"{st}", "img_radio_logo_{code}"}}' in sr, f"StockRadio DMB 매핑 누락: {st}"

    # 6. index.html 확인
    html = INDEX_HTML.read_text(encoding="utf-8")
    assert "file:///android_asset/k8radio/" in html, "isValidCoverUri에 k8radio/ 누락"
    assert re.search(r"id:\s*'dmb',\s*label:\s*'DMB'", html), "MEDIA_SRC_LIST에 dmb 항목 누락"
    assert "var col = j % 5;" in html and "148 + col * 328" in html, "미디어 바로가기 편집기 5열 레이아웃 누락"
    m_hidden = re.search(r"var hiddenTiles = \[([^\]]+)\];", html)
    assert m_hidden and "'dmb'" not in m_hidden.group(1), "hiddenTiles 기본값에 'dmb'가 남아 있음"
    assert "tiles183: true" in html and "if (!data.tiles183)" in html, "tiles183 1회성 마이그레이션 누락"
    assert "tileId === 'aa' ? ':' + state.projection : ''" in html, "drawPhoneCardCanvas fastKey에 state.projection 누락"
    assert "var connChanged = state.projectionConnected !== nextConn;" in html, "projectionChanged 연결상태 변경 감지 누락"
    print("[PASS] CarPlay & DMB 정적/구조 검증")


if __name__ == "__main__":
    test_projection_state_java()
    test_dmb_and_carplay_static()
    print("ALL_V183_TESTS_PASSED")
