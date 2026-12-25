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
        // 1.0.167: 저장소 보조 그룹(sdcard_r/sdcard_rw/media_rw) 판정 회귀 시험
        if (StorageGuard.hasStorageGroupIn("Name:\to.github.k8home\nUid:\t10209\nGroups:\t50209 \n")) {
            throw new AssertionError("broken groups must be detected");
        }
        if (!StorageGuard.hasStorageGroupIn("Name:\tnemesis.manager\nGroups:\t1015 1023 1028 3003 50203 \n")) {
            throw new AssertionError("healthy groups must pass");
        }
        if (!StorageGuard.hasStorageGroupIn("Groups:\t0 \n")) {
            throw new AssertionError("root group must pass");
        }
        if (!StorageGuard.hasStorageGroupIn("")) {
            throw new AssertionError("unreadable status must not false-positive");
        }
        System.out.println("MAP_STORE_OK");
    }
}
'''


def main():
    with tempfile.TemporaryDirectory() as temp:
        root = Path(temp)
        for name, code in {
            'Context': 'package android.content; public abstract class Context { public abstract java.io.File getFilesDir(); public String getPackageName(){return "";} public android.content.pm.PackageManager getPackageManager(){return null;} public Object getSystemService(String n){return null;} public SharedPreferences getSharedPreferences(String n, int m){return null;} public static final int MODE_PRIVATE = 0; public static final String ALARM_SERVICE = "alarm"; }',
            'Activity': 'package android.app; public abstract class Activity extends android.content.Context {}',
            'AlarmManager': 'package android.app; public class AlarmManager { public static final int ELAPSED_REALTIME = 3; public void set(int t, long w, PendingIntent p){} }',
            'PendingIntent': 'package android.app; public class PendingIntent { public static final int FLAG_CANCEL_CURRENT = 0; public static PendingIntent getActivity(android.content.Context c, int r, android.content.Intent i, int f){return null;} }',
            'Intent': 'package android.content; public class Intent { public static final int FLAG_ACTIVITY_NEW_TASK = 1; public static final int FLAG_ACTIVITY_CLEAR_TASK = 2; public Intent(Context c, Class<?> cls){} public Intent addFlags(int f){return this;} }',
            'SharedPreferences': 'package android.content; public interface SharedPreferences { String getString(String k, String d); Editor edit(); interface Editor { Editor putString(String k, String v); boolean commit(); } }',
            'PackageManager': 'package android.content.pm; public class PackageManager { public PackageInfo getPackageInfo(String p, int f){return new PackageInfo();} }',
            'PackageInfo': 'package android.content.pm; public class PackageInfo { public int versionCode; public long lastUpdateTime; }',
            'Handler': 'package android.os; public class Handler { public Handler(Looper l){} public boolean postDelayed(Runnable r, long d){return true;} }',
            'Looper': 'package android.os; public class Looper { public static Looper getMainLooper(){return null;} }',
            'Process': 'package android.os; public class Process { public static int myPid(){return 1;} public static void killProcess(int p){} }',
            'SystemClock': 'package android.os; public class SystemClock { public static long elapsedRealtime(){return 0;} }',
            'Launcher': 'package com.android.launcher3.view; public class Launcher {}',
            'StatFs': 'package android.os; public class StatFs { public static long space; public StatFs(String path){} public long getAvailableBytes(){return space;} }',
            'MapStoreProbe': PROBE,
        }.items():
            (root / (name + '.java')).write_text(code, encoding='utf8')
        sources = [SRC / (n + '.java') for n in ('Map2dStore', 'Map2dData', 'Map2dParking', 'UsbMounts', 'StorageGuard')]
        sources += [HERE / 'map2d_route_sim/android/util/Log.java', *root.glob('*.java')]
        subprocess.run([JAVA / 'javac', '-encoding', 'UTF-8', '-d', root, *sources], check=True)
        subprocess.run([JAVA / 'java', '-cp', root, 'io.github.k8home.MapStoreProbe'], cwd=root, check=True)


if __name__ == '__main__':
    main()
