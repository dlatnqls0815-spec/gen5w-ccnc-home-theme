package io.github.k8home.helper;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * 진단 로그를 USB 로 옮기는 작은 상주 프로세스(test151).
 *
 * <p>왜: 도우미(KeyHelper)는 순정 내비 로그를 읽으려고 gid log(1007)로 돈다. 차는 USB 를 media_rw(1023) 그룹만
 * 쓰게 마운트하고, 4.4 는 보조 그룹을 못 붙여 도우미가 USB 에 못 쓴다. NEMESIS 의 root 도 CapBnd 0xc0
 * (SETUID·SETGID 만)이라 root 셸로는 USB 에 못 쓰고 폴더 주인도 못 바꾼다(2026-12-06 실차, test149·150 실패).
 * 그래서 keys.sh 의 root 단계가 이 프로세스를 따로 띄우고, 여기서 곧바로 uid system·gid media_rw 로 내려간다.
 *
 * <p>일: 도우미가 {@link KeyHelper#USB_LOG_BOX} 에 쓴 K8-ccNC-log-*.txt 와 ".ready" 표시를 2초마다 보고,
 * /proc/mounts 의 첫 USB(/mnt/media_rw/usbN → /storage/usbN) 맨 위로 복사·fsync 한 뒤 "&lt;이름&gt;.result"
 * ("usbN" / "fail")로 답한다. 그 밖의 파일은 읽지 않는다. 도우미와 같은 uid 라 넘어서는 권한은 없다(그룹만 다름).
 */
public final class UsbCopier {
    private UsbCopier() {}

    public static void main(String[] args) {
        HelperLaunch.dropRootIfNeeded(UsbCopier.class.getName(), args, HelperLaunch.AID_MEDIA_RW);
        if (HelperLaunch.euid() == HelperLaunch.AID_ROOT) {
            System.err.println("k8home usb copier: refusing to run as root");
            System.exit(1);
        }
        File box = new File(KeyHelper.USB_LOG_BOX);
        KeyHelper.log("usb copier ready: " + HelperLaunch.describeCreds() + " box " + box);
        while (true) {
            String[] names = box.list();
            if (names != null) {
                for (String name : names) {
                    if (name.startsWith("K8-ccNC-log-") && name.endsWith(".txt.ready")) handle(box, name);
                }
            }
            try { Thread.sleep(2000); } catch (InterruptedException e) { return; }
        }
    }

    static void handle(File box, String readyName) {
        File ready = new File(box, readyName);
        File log = new File(box, readyName.substring(0, readyName.length() - ".ready".length()));
        String answer = "fail";
        try {
            // 링크·폴더가 아닌 보통 파일만(정규 경로가 그대로여야 함)
            if (log.isFile() && log.getCanonicalPath().equals(log.getAbsolutePath())) {
                for (String dir : KeyHelper.usbDirs()) {
                    File out = new File(dir, log.getName());
                    try {
                        copy(log, out);
                        answer = dir.substring(dir.lastIndexOf('/') + 1);
                        KeyHelper.log("usb copier: " + log.getName() + " -> " + out + " (" + out.length() + " bytes)");
                        break;
                    } catch (IOException e) {
                        KeyHelper.log("usb copier: " + dir + ": " + e);
                        out.delete();
                    }
                }
            } else {
                KeyHelper.log("usb copier: skipped (not a plain file) " + log);
            }
        } catch (IOException e) {
            KeyHelper.log("usb copier: " + e);
        }
        File result = new File(box, log.getName() + ".result");
        try {
            result.delete();
            FileOutputStream o = new FileOutputStream(result);
            try { o.write((answer + "\n").getBytes("US-ASCII")); } finally { o.close(); }
        } catch (IOException e) {
            KeyHelper.log("usb copier: result " + e);
        }
        log.delete();
        ready.delete();
    }

    static void copy(File from, File to) throws IOException {
        InputStream in = new FileInputStream(from);
        try {
            FileOutputStream out = new FileOutputStream(to);
            try {
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                out.flush();
                out.getFD().sync();   // 바로 뽑아도 다 써져 있게
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
    }
}
