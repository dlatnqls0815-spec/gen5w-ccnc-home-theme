"""홈 지도 이전 및 업데이트 시험. 실제 Map2dStore와 Map2dData를 PC 임시 폴더에서 실행한다."""
import os
from pathlib import Path
import subprocess
import tempfile

HERE = Path(__file__).resolve().parent
SRC = HERE.parent / 'src/io/github/k8home'
JAVA = Path(os.environ.get('JAVA_HOME', r'C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot')) / 'bin'
PROBE = r'''
package io.github.k8home;
import android.os.StatFs;
import java.io.*;
import java.nio.file.*;
import java.util.Arrays;

class MapStoreProbe {
    static File shared = new File("sd/map2d/k8map2d.pack");
    static File old = new File("old.pack"), usb = new File("usb.pack");

    static byte[] pack(File target, String date, int bytes) throws IOException {
        byte[] meta = ("{\"built\":\"" + date + "\"}").getBytes("UTF-8");
        try (DataOutputStream d = new DataOutputStream(new FileOutputStream(target))) {
            d.writeBytes("K8M2"); d.writeShort(1); d.writeByte(15); d.writeByte(31);
            d.writeInt(1); d.writeShort(meta.length); d.write(meta);
            d.writeInt(1); d.writeInt(1); d.writeLong(34 + meta.length); d.writeInt(bytes);
            d.write(new byte[bytes]);
        }
        return Files.readAllBytes(target.toPath());
    }

    static void expect(File source, File expected, byte[] contents) throws Exception {
        Map2dData d = Map2dStore.open(shared, old, source);
        if (d == null || !expected.equals(d.file)) throw new AssertionError("expected " + expected);
        d.close();
        if (!Arrays.equals(contents, Files.readAllBytes(expected.toPath()))) throw new AssertionError("contents");
    }

    public static void main(String[] args) throws Exception {
        byte[] original = pack(old, "2026-12-18", 100);
        StatFs.space = 1;
        expect(null, old, original);
        StatFs.space = 1000000000L;
        expect(null, shared, original);
        if (old.exists()) throw new AssertionError("duplicate");
        expect(null, shared, original);
        pack(usb, "2026-12-17", 120);
        expect(usb, shared, original);
        byte[] next = pack(usb, "2026-12-21", 200);
        Files.write(usb.toPath(), Arrays.copyOf(next, next.length - 1));
        expect(usb, shared, original);
        Files.write(usb.toPath(), next);
        StatFs.space = 200L * 1024 * 1024 + 100;
        expect(usb, shared, original);
        StatFs.space = 1000000000L;
        // Windows File.renameTo는 기존 파일 교체를 거부한다. 실패해도 기존 지도는 남아야 한다.
        expect(usb, shared, File.separatorChar == '/' ? next : original);
        Files.delete(shared.toPath());
        StatFs.space = 1;
        expect(usb, usb, next);
        StatFs.space = 1000000000L;
        expect(usb, shared, next);
        expect(null, shared, next);
        System.out.println("MAP_STORE_OK");
    }
}
'''


def main():
    with tempfile.TemporaryDirectory() as temp:
        root = Path(temp)
        for name, code in {
            'Context': 'package android.content; public abstract class Context { public abstract java.io.File getFilesDir(); }',
            'StatFs': 'package android.os; public class StatFs { public static long space; public StatFs(String path){} public long getAvailableBytes(){return space;} }',
            'MapStoreProbe': PROBE,
        }.items():
            (root / (name + '.java')).write_text(code, encoding='utf8')
        sources = [SRC / (n + '.java') for n in ('Map2dStore', 'Map2dData', 'Map2dParking', 'UsbMounts')]
        sources += [HERE / 'map2d_route_sim/android/util/Log.java', *root.glob('*.java')]
        subprocess.run([JAVA / 'javac', '-encoding', 'UTF-8', '-d', root, *sources], check=True)
        subprocess.run([JAVA / 'java', '-cp', root, 'io.github.k8home.MapStoreProbe'], cwd=root, check=True)


if __name__ == '__main__':
    main()
