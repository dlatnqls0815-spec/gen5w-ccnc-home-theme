package io.github.k8home;

import android.content.Context;
import android.os.StatFs;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.zip.CRC32;

/** 테마 앱이 교체돼도 남는 공용 지도. 파일 작업은 k8-map2d-open 스레드에서만 한다. */
final class Map2dStore {
    private static final String TAG = "K8Map2d";
    static final String NAME = "k8map2d.pack";
    private static final File SHARED = new File("/sdcard/K8Home/map2d", NAME);
    private static final String[] USB = {
        "/storage/usb0", "/storage/usb1", "/storage/usb2",
        "/mnt/media_rw/usb0", "/mnt/media_rw/usb1", "/mnt/media_rw/usb2",
    };
    private static final long KEEP_FREE = 200L * 1024 * 1024;

    private Map2dStore() { }

    private static File legacy(Context context) {
        return new File(new File(context.getFilesDir(), "map2d"), NAME);
    }

    private static File onUsb() {
        for (String root : UsbMounts.readRoots(USB)) {
            File f = new File(root, "K8Home/map2d/" + NAME);
            if (f.isFile() && f.length() > 64) return f;
        }
        return null;
    }

    static String location(Context context, File file) {
        if (SHARED.equals(file)) return "공용 저장 완료";
        if (legacy(context).equals(file)) return "앱 내부 · 공용 저장 실패";
        return "USB에서 읽는 중 · 공용 저장 실패";
    }

    // 액티비티가 다시 만들어져도 동시에 같은 임시 파일을 쓰지 않는다.
    static synchronized Map2dData open(Context context) {
        Map2dData result = open(SHARED, legacy(context), onUsb());
        if (result == null && StorageGuard.isStorageBlocked()) {
            Log.w(TAG, "map open blocked: missing storage gids (groups=" + StorageGuard.readProcessGroups() + ")");
        }
        return result;
    }

    // 설정을 꺼 둔 채 업데이트해도 이전 앱에 남은 지도는 홈 첫 실행 때 옮긴다.
    static synchronized void migrateLegacy(Context context) {
        File old = legacy(context);
        if (!old.isFile()) return;
        Map2dData data = open(SHARED, old, null);
        if (data != null) data.close();
    }

    static Map2dData open(File shared, File old, File usb) {
        Map2dData local = shared.isFile() ? Map2dData.open(shared) : null;
        if (old.isFile()) {
            Map2dData previous = Map2dData.open(old);
            if (previous != null) {
                if (local == null || newer(previous, local)) {
                    if (local != null) local.close();
                    local = previous;
                } else previous.close();
            }
        }
        if (usb != null && (local == null || usb.length() != local.file.length()
                || usb.lastModified() > local.file.lastModified())) {
            Map2dData incoming = Map2dData.open(usb);
            if (incoming != null) {
                if (local == null || newer(incoming, local)) {
                    Map2dData saved = copy(incoming.file, shared);
                    if (saved != null) {
                        incoming.close();
                        if (local != null) local.close();
                        return saved;
                    }
                    if (local == null) return incoming;
                }
                incoming.close();
            }
        }
        if (local != null && old.equals(local.file)) {
            Map2dData saved = copy(old, shared);
            if (saved != null) {
                local.close();
                // 원본은 복사본을 다시 읽어 검증한 뒤에만 정리한다.
                if (!old.delete()) Log.w(TAG, "legacy map retained");
                return saved;
            }
        }
        return local;
    }

    // USB 압축 해제 시각은 제작일과 다를 수 있다. 예전 USB로 새 지도를 되돌리지 않는다.
    private static String built(String meta) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "\"built\"\\s*:\\s*\"(\\d{4}-\\d{2}-\\d{2})").matcher(meta);
        return m.find() ? m.group(1) : "";
    }

    private static boolean newer(Map2dData incoming, Map2dData local) {
        String a = built(incoming.meta), b = built(local.meta);
        if (!a.isEmpty() && !b.isEmpty() && !a.equals(b)) return a.compareTo(b) > 0;
        // 같은 판의 USB가 계속 꽂혀 있어도 매번 전국 지도를 복사하지 않는다.
        if (incoming.file.length() == local.file.length() && incoming.meta.equals(local.meta)) return false;
        return incoming.file.lastModified() >= local.file.lastModified()
                || (a.equals(b) && incoming.file.length() != local.file.length());
    }

    private static Map2dData copy(File src, File dst) {
        File dir = dst.getParentFile();
        File tmp = new File(dir, NAME + ".tmp");
        try {
            // 일부 기기는 공용 저장소에도 앱별 소유권을 남긴다. 재설치로 UID가
            // 바뀌어도 공개 지도를 읽도록, 설정 백업이 먼저 만든 K8Home을 포함해
            // 두 폴더는 경로 통과만 허용한다. 목록 보기나 쓰기 권한은 추가하지 않는다.
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("shared directory unavailable");
            File root = dir.getParentFile();
            if (root != null) root.setExecutable(true, false);
            dir.setExecutable(true, false);
            long size = src.length();
            // 교체 전까지 기존 파일과 임시 파일 양쪽이 모두 들어갈 공간이 필요하다.
            if (tmp.exists() && !tmp.delete()) throw new IOException("stale temporary map");
            if (new StatFs(dir.getPath()).getAvailableBytes() - size < KEEP_FREE)
                throw new IOException("not enough free space");
            byte[] buf = new byte[128 * 1024];
            CRC32 crc = new CRC32();
            try (FileInputStream in = new FileInputStream(src);
                 FileOutputStream out = new FileOutputStream(tmp)) {
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    crc.update(buf, 0, n);
                }
                out.getFD().sync();
            }
            long expected = crc.getValue();
            crc.reset();
            try (FileInputStream in = new FileInputStream(tmp)) {
                for (int n; (n = in.read(buf)) > 0; ) crc.update(buf, 0, n);
            }
            if (tmp.length() != size || crc.getValue() != expected) throw new IOException("copy incomplete");
            tmp.setReadable(true, false);
            tmp.setLastModified(src.lastModified());
            if (!tmp.renameTo(dst)) throw new IOException("cannot publish map");
            Log.i(TAG, "shared map saved " + size);
            return Map2dData.open(dst);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "shared map copy failed: " + e);
            return null;
        } finally {
            if (tmp.exists()) tmp.delete();
        }
    }
}
