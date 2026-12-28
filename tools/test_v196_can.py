#!/usr/bin/env python3
"""v1.0.196 회귀 테스트: CAN 기록(가림·형식·비교 도구)과 회전 안내 글자 흐름 규칙."""
import importlib.util
import os
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src/io/github/k8home"
JAR = Path.home() / ".local/share/android-sdk/platforms/android-19/android.jar"
JDK = Path(os.environ.get("JAVA_HOME", r"C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot")) / "bin"

TEST = r'''
package io.github.k8home;
public final class CanDumpTest {
    static byte[] h(String s) { s = s.replace(" ", ""); byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16); return b; }
    static void ok(boolean v, String what) { if (!v) throw new AssertionError(what); }
    static byte[] frame(int count, String... recs) {
        byte[] f = new byte[264]; System.arraycopy(h("ff0b8e018bc7000000"), 0, f, 0, 9); f[9] = (byte) count;
        for (int i = 0; i < recs.length; i++) System.arraycopy(h(recs[i]), 0, f, 11 + 11 * i, 11); return f; }
    public static void main(String[] a) throws Exception {
        // 베뉴 형식(시험 값): 누적 주행거리 05b0 만 가리고 나머지는 그대로
        byte[] venue = h("038d0000080 0f07ffea4 05b012345600 050cc01300e604100082".replace(" ", ""));
        String old = CanDump.hexMasked(venue);
        ok(old.equals("038d00000800f07ffea405b0xxxxxxxx050cc01300e604100082"), old);
        // CAN-FD: 98194.3km → 981943 = 0x0EFBB7, 앞뒤 순서 모두 / 스마트키·CLU_12 는 번호로 / 공기압은 그대로
        byte[] fd = h("03a1 dcf76d0025252424 0226 00b7fb0e00000000 0227 000efbb700000000 0479 0102030405060708 04e5 1111111111111111 0410 4b4e4147313233ff");
        StringBuilder sb = new StringBuilder(); CanDump.appendOnce(sb, "once", fd, null, 98194.3); String t = sb.toString();
        ok(t.contains("format=10 count=6") && t.contains("03a1 dcf76d0025252424"), t);
        ok(t.contains("0226 00xxxxxx00000000") && t.contains("0227 00xxxxxx00000000"), "odo " + t);
        ok(t.contains("0479 xxxxxxxxxxxxxxxx") && t.contains("04e5 xxxxxxxxxxxxxxxx"), "ids " + t);
        ok(t.contains("0410 xxxxxxxxxxxxxxff"), "vin " + t);
        byte[] later = fd.clone(); later[6] = 0x26; sb.setLength(0); CanDump.appendOnce(sb, "once-later", later, fd, 98194.3);
        ok(sb.toString().contains("03a1 ") && !sb.toString().contains("0226 "), "later " + sb);
        // 실시간: 조각나서 와도 모이고, 바뀐 비트만 표시
        CanDump.Live live = new CanDump.Live();
        byte[] f1 = frame(2, "0022080000000000000000", "004d080102030405060708"), f2 = frame(1, "0022080000000040000000");
        byte[] all = new byte[3 + 528]; System.arraycopy(f1, 0, all, 3, 264); System.arraycopy(f2, 0, all, 267, 264);
        for (int i = 0; i < all.length; i += 100) { int n = Math.min(100, all.length - i); live.feed(java.util.Arrays.copyOfRange(all, i, i + n), n); }
        sb.setLength(0); live.append(sb, "ok", 98194.3, 268); t = sb.toString();
        ok(t.contains("frames=2") && t.contains("022 2 0000000000000000 0000000040000000 0000000040000000"), t);
        ok(t.contains("04d 1 xxxxxxxxxxxxxxxx"), t);
        // 형식을 모르는 차: 앞부분 원본(누적 주행거리는 값으로 가림)
        live = new CanDump.Live(); byte[] raw = h("aa55b7fb0e001d25252424"); live.feed(raw, raw.length);
        sb.setLength(0); live.append(sb, "ok", 98194.3, -1); ok(sb.toString().contains("raw aa55xxxxxx001d25252424"), sb.toString());
        System.out.println("CanDump OK");
    }
}
'''


def main():
    with tempfile.TemporaryDirectory() as tmp:
        t = Path(tmp) / "CanDumpTest.java"
        t.write_text(TEST, encoding="utf-8")
        subprocess.run([str(JDK / "javac"), "-encoding", "UTF-8", "-nowarn", "-cp", str(JAR), "-d", tmp, str(SRC / "CanDump.java"), str(t)], check=True)
        subprocess.run([str(JDK / "java"), "-cp", tmp + os.pathsep + str(JAR), "io.github.k8home.CanDumpTest"], check=True)

    dump = (SRC / "CanDump.java").read_text(encoding="utf-8")
    assert "getOutputStream" not in dump and "transact(" not in dump      # 읽기만
    helper = (ROOT / "helper/src/io/github/k8home/helper/KeyHelper.java").read_text(encoding="utf-8")
    assert 'ZipEntry("4-can.txt")' in helper and 'startsWith("candump ")' in helper
    assert "HscanLampParser.hex(all, 0, all.length)" not in (SRC / "StockBody.java").read_text(encoding="utf-8")

    motion = (SRC / "MapMotionView.java").read_text(encoding="utf-8")
    assert "if (!marqMoving && ++marqLoops >= MARQ_LOOPS)" in motion
    assert "kmh >= MARQ_GO_KMH || marqMoving && kmh > 0" in motion and "cutName(name, avail)" in motion

    spec = importlib.util.spec_from_file_location("can_compare", ROOT / "tools/can_compare.py")
    cc = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(cc)
    tables = {"CanGEN3Hev": [[0x3a1, "TPMS", 8, 0xfc], [0x41a, "BCM_07", 8, 0x22]], "Can2B": [[0x38d, "A", 8, 1], [0x5b0, "CLU12", 4, 2], [0x50c, "CLU13", 8, 3]]}
    mine = cc.parse("[once] bytes=2680 format=10 count=268\n03a1 0000000025252424\n\n[live] ok\n022 2 00 40 40\n", tables)
    other = cc.parse("[once] bytes=26 format=raw\n038d00000800f07ffea405b0xxxxxxxx050cc01300e604100082\n", tables)
    left, right, rows = cc.compare(mine, other, tables)
    assert left[0x41a] == ("BCM_07", "40", "40") and set(right) == {0x38d, 0x5b0, 0x50c}
    assert (0x3a1, "TPMS", "첫번째만", "0000000025252424", "-") in rows
    print("v1.0.196 can OK")


if __name__ == "__main__":
    main()
