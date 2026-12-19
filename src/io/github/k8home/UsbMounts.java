package io.github.k8home;

import android.util.Log;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 1.0.116 (Phase 5): /proc/mounts 기반 USB 마운트 탐색 공용 유틸리티.
 * Map2dStore·LyricsUsbImport·MediaKeys·StockApps 의 중복 파싱을 통합하고
 * tmpfs 등 의사 파일시스템(isPseudoFs) 필터 규약을 일관되게 적용한다.
 */
final class UsbMounts {
    private static final String TAG = "K8UsbMounts";

    private UsbMounts() { }

    /** tmpfs 등 실제 외장 저장장치가 아닌 의사 파일시스템 여부. */
    static boolean isPseudoFs(String fs) {
        return "tmpfs".equals(fs) || "rootfs".equals(fs) || "sysfs".equals(fs)
            || "proc".equals(fs) || "devtmpfs".equals(fs) || "cgroup".equals(fs)
            || "debugfs".equals(fs) || "usbfs".equals(fs);
    }

    /** 마운트 옵션 문자열이 읽기 전용(ro)인지 판별한다. */
    static boolean isReadOnlyMount(String opts) {
        if (opts == null) return false;
        String[] parts = opts.split(",");
        for (int i = 0; i < parts.length; i++) {
            if ("ro".equals(parts[i])) return true;
        }
        return false;
    }

    /** 읽기용 USB 루트 경로 목록(의사 파일시스템 제외 + 기본 폴백 경로 포함). */
    static Set<String> readRoots(String... fallbacks) {
        Set<String> out = new LinkedHashSet<String>();
        try {
            BufferedReader in = new BufferedReader(new FileReader("/proc/mounts"));
            try {
                for (String line; (line = in.readLine()) != null; ) {
                    String[] f = line.split(" ");
                    if (f.length < 3) continue;
                    if (isPseudoFs(f[2])) continue;
                    if (f[1].toLowerCase(Locale.ROOT).contains("usb")) out.add(f[1]);
                }
            } finally {
                in.close();
            }
        } catch (IOException ignored) { }
        if (fallbacks != null) {
            for (int i = 0; i < fallbacks.length; i++) {
                if (fallbacks[i] != null) out.add(fallbacks[i]);
            }
        }
        return out;
    }

    /** 쓰기 가능한 실제 USB 디렉터리 목록(/storage/usb* 우선, /mnt/media_rw/usb* 후순위). */
    static List<String> writableDirs() {
        List<String> storage = new ArrayList<String>();
        List<String> raw = new ArrayList<String>();
        try {
            BufferedReader r = new BufferedReader(new FileReader("/proc/mounts"));
            try {
                for (String line; (line = r.readLine()) != null; ) {
                    String[] f = line.split(" ");
                    if (f.length < 4) continue;
                    String mp = f[1], fs = f[2], opts = f[3];
                    if (isPseudoFs(fs) || isReadOnlyMount(opts)) continue;
                    if ((mp.matches("/storage/usb[0-9]+") || mp.matches("/storage/udisk[0-9]*")
                            || mp.matches("/mnt/usb[0-9]*") || mp.startsWith("/mnt/usb_storage"))
                            && !storage.contains(mp)) {
                        storage.add(mp);
                    } else if ((mp.matches("/mnt/media_rw/usb[0-9]+") || mp.matches("/mnt/media_rw/udisk[0-9]*"))
                            && !raw.contains(mp)) {
                        raw.add(mp);
                    }
                }
            } finally {
                r.close();
            }
        } catch (IOException e) {
            Log.w(TAG, "read /proc/mounts failed: " + e);
        }
        storage.addAll(raw);
        return storage;
    }

    /** 차량 USB 음악 슬롯(/storage/usb0..2 또는 /mnt/media_rw/usb0..2)이 실제 마운트됐는지 확인한다. */
    static boolean hasStandardUsb() {
        try {
            BufferedReader r = new BufferedReader(new FileReader("/proc/mounts"));
            try {
                for (String line; (line = r.readLine()) != null; ) {
                    String[] f = line.split(" ");
                    if (f.length >= 3 && !isPseudoFs(f[2])
                            && f[1].matches("/(?:storage/usb|mnt/media_rw/usb)[0-2]")) {
                        return true;
                    }
                }
            } finally {
                r.close();
            }
        } catch (IOException ignored) { }
        return false;
    }
}
