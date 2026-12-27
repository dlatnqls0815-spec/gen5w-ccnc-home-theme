package io.github.k8home.helper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;

/**
 * 1.0.182: 타차종 호환성 진단 보고서(0-vehicle.txt) 생성기(읽기 전용 · 개인정보 0%).
 *
 * - 허용된 화이트리스트 getprop 키만 개별 조회한다(getprop 전체 덤프 금지).
 * - 외부 명령마다 짧은 타임아웃(1.5초)을 걸어 Android 4.4 저사양 기기에서 행 걸림을 막는다.
 * - 모든 출력은 LogMask.mask() 로 이중 마스킹한다.
 * - 안드로이드 전용 API 의존성을 배제해 PC JVM 단위 테스트에서 직접 검증 가능하다.
 */
final class HelperDiag {
    private HelperDiag() {}

    static final long CMD_TIMEOUT_MS = 1500L;
    private static final int MAX_KEYLAYOUT_BYTES = 16 * 1024;
    private static final int MAX_APP_REPORT_CHARS = 96 * 1024;

    /** 개인정보(시리얼·MAC·IP·VIN·전화·BT 이름)가 없는 검증된 화이트리스트 속성만 개별 조회한다. */
    static final String[] SAFE_PROPS = {
        // 차종·버전
        "ro.product.vehicleinfo",
        "ro.product.vcrm.model",
        "ro.build.product",
        "ro.build.product2",
        "ro.build.product3",
        "ro.build.swversion.display",
        "ro.mobis.onebindir",
        "ro.product.sop_year",
        "ro.build.version.sdk",
        "ro.build.version.release",
        "ro.product.cpu.abi",
        "ro.config.low_ram",
        // 화면·등급
        "ro.sf.lcd_density",
        "ro.product.opt.lcdsize",
        "ro.product.opt.stepofspec",
        "ro.product.opt.vehicletype",
        "ro.product.opt.vehiclesegment",
        // 공조 사양
        "persist.sys.climate.type2",
        "persist.sys.climate.variant",
        "persist.sys.climate.option1",
        "persist.sys.climate.option2",
        "persist.sys.climate.option3",
        "persist.sys.climate.option4",
        "persist.sys.climate.option5",
        "persist.sys.climate.rearmtc",
        "persist.sys.climate.rhd",
        "persist.sys.climate.support",
        "persist.sys.hvactype",
        // 시트·앰프·물리 버튼
        "persist.sys.seatWheelHeat",
        "persist.sys.showSeatMemoryt",
        "persist.sys.showSWRCFrontSeat",
        "persist.sys.amptype",
        "persist.sys.key.custom",
        "persist.sys.key.swrccustom",
        "persist.sys.key.mode",
        // K8ECS 등 호환성
        "sys.k8ecs.alive"
    };

    static final String[] SERVICE_KEYWORDS = {
        "hkmc", "mobis", "hscan", "gpm", "daudio", "datc", "bcm", "hev", "tmu", "usm", "tpms", "climate", "car"
    };

    static void write(OutputStream out, String stamp, String appReport, long appReportAgeMs) throws IOException {
        writeln(out, "Gen5W 타차종 호환성 진단 보고서 (0-vehicle.txt) " + stamp);
        writeln(out, "※ 읽기 전용 · 개인정보 0%(화이트리스트 조회 + LogMask 이중 적용)");

        // 1) 앱이 전달한 차량 호환성 보고서(요약·화면·차량·공조·시트·차체·TPMS·동력·앱·버튼·함수지원표)를 맨 위에 배치
        writeln(out, "\n===== [앱 차량 호환성 보고서] =====");
        if (appReport == null || appReport.trim().isEmpty()) {
            writeln(out, "(앱 스냅샷 없음 — 구버전 앱이거나 소켓 전달 전 저장됨)");
        } else {
            writeln(out, "snapshotAgeMs=" + Math.max(0L, appReportAgeMs));
            String clipped = appReport.length() > MAX_APP_REPORT_CHARS
                ? appReport.substring(0, MAX_APP_REPORT_CHARS) + "\n...(truncated)" : appReport;
            writeMaskedLines(out, clipped);
        }

        // 2) 도우미 화이트리스트 시스템 속성
        writeln(out, "\n===== [도우미 시스템 속성 (화이트리스트)] =====");
        writeSafeProps(out);

        // 3) 메모리·CPU 요약
        writeln(out, "\n===== [메모리 · CPU] =====");
        writeMemCpu(out);

        // 4) 차량 관련 시스템 서비스 목록 (이름만)
        writeln(out, "\n===== [차량 시스템 서비스 목록] =====");
        writeFilteredCommand(out, new String[] {"service", "list"}, SERVICE_KEYWORDS, CMD_TIMEOUT_MS, 200);

        // 5) 물리 버튼 키배치표 & 입력 장치
        writeln(out, "\n===== [입력 장치 · 키배치표] =====");
        writeFilteredCommand(out, new String[] {"dumpsys", "input"},
            new String[] {"Device:", "KeyLayoutFile:", "Identifier:", "Classes:"}, CMD_TIMEOUT_MS, 120);
        writeKeyLayouts(out, new File("/system/usr/keylayout"));

        // 6) 내비·분할·테마 창 배치
        writeln(out, "\n===== [창 배치 (내비·분할·테마)] =====");
        writeFilteredCommand(out, new String[] {"dumpsys", "window", "windows"},
            new String[] {"mCurrentFocus", "mFocusedApp", "io.github.k8home", "com.mnsoft.navi",
                "com.mobis.splitscreen", "kr.blackr.customsplit", "NavigationBar", "StatusBar", "mFrame="},
            CMD_TIMEOUT_MS, 120);

        // 7) 내비·연료 로그 수신 통계 (원문·좌표 없음)
        writeln(out, "\n===== [도우미 내비·연료 로그 수신 통계] =====");
        writeMaskedLines(out, NaviInfoWatch.diagSummary(System.currentTimeMillis()));

        // 8) 커버·USB 폴더 유무·개수만 (파일명 제외)
        writeln(out, "\n===== [폴더 상태 (파일명 제외)] =====");
        writeDirCount(out, "/mnt/bt_cover_art/0");
        writeDirCount(out, "/mnt/bt_cover_art/1");
        writeDirCount(out, "/data/nemesis/logs/k8home.keys/stream-covers");
        writeDirCount(out, "/securedata/com.daudio.app.musicstreaming");
        writeDirCount(out, "/storage/usb0");
        writeDirCount(out, "/mnt/media_rw/usb0");
    }

    /** 화이트리스트 getprop 을 단일 sh 명령으로 1회 일괄 조회(프로세스 1개만 띄워 0.1초 이내 완료). */
    private static void writeSafeProps(OutputStream out) throws IOException {
        StringBuilder script = new StringBuilder();
        for (String key : SAFE_PROPS) {
            script.append("v=$(getprop ").append(key).append("); [ -n \"$v\" ] && echo \"").append(key).append("=$v\"; ");
        }
        String res = runCommandWithTimeout(new String[] {"/system/bin/sh", "-c", script.toString()}, CMD_TIMEOUT_MS, 8192);
        if (res == null || res.trim().isEmpty()) {
            writeln(out, "(조회 결과 없음 또는 실행 불가)");
        } else {
            writeMaskedLines(out, res);
        }
    }

    private static void writeMemCpu(OutputStream out) throws IOException {
        File mem = new File("/proc/meminfo");
        if (mem.isFile() && mem.canRead()) {
            BufferedReader r = new BufferedReader(new FileReader(mem));
            try {
                for (String line; (line = r.readLine()) != null; ) {
                    if (line.startsWith("MemTotal:") || line.startsWith("MemFree:") || line.startsWith("Cached:")) {
                        writeln(out, line.trim());
                    }
                }
            } finally { r.close(); }
        } else {
            writeln(out, "meminfo=UNREADABLE");
        }
        File cpu = new File("/sys/devices/system/cpu/present");
        if (cpu.isFile() && cpu.canRead()) {
            BufferedReader r = new BufferedReader(new FileReader(cpu));
            try {
                String v = r.readLine();
                writeln(out, "cpu.present=" + (v == null ? "" : v.trim()));
            } finally { r.close(); }
        }
    }

    static void writeKeyLayouts(OutputStream out, File dir) throws IOException {
        if (dir == null || !dir.isDirectory()) {
            writeln(out, "keylayout_dir=MISSING");
            return;
        }
        File[] files = dir.listFiles();
        if (files == null) {
            writeln(out, "keylayout_dir=DENIED");
            return;
        }
        java.util.Arrays.sort(files);
        int written = 0;
        int matched = 0;
        for (File f : files) {
            String n = f.getName().toLowerCase(java.util.Locale.US);
            if (!n.endsWith(".kl")) continue;
            if (!n.contains("daudio") && !n.contains("hkmc") && !n.contains("mobis") && !n.contains("gpio") && !n.contains("steering")) {
                continue;
            }
            matched++;
            writeln(out, "--- keylayout: " + f.getName() + " (" + f.length() + "B) ---");
            if (written >= MAX_KEYLAYOUT_BYTES) {
                writeln(out, "(상한 도달로 생략)");
                continue;
            }
            if (!f.canRead()) {
                writeln(out, "DENIED");
                continue;
            }
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            try {
                for (String line; (line = r.readLine()) != null; ) {
                    String t = line.trim();
                    if (t.isEmpty() || t.startsWith("#")) continue;
                    String safe = LogMask.mask(t);
                    written += safe.length() + 1;
                    if (written > MAX_KEYLAYOUT_BYTES) {
                        writeln(out, "...(truncated)");
                        break;
                    }
                    writeln(out, safe);
                }
            } finally { r.close(); }
        }
        if (matched == 0) writeln(out, "keylayout_daudio=NONE");
    }

    private static void writeDirCount(OutputStream out, String path) throws IOException {
        File d = new File(path);
        if (!d.exists()) {
            writeln(out, path + ": MISSING");
            return;
        }
        if (!d.isDirectory()) {
            writeln(out, path + ": NOT_DIR");
            return;
        }
        File[] list = d.listFiles();
        if (list == null) {
            writeln(out, path + ": DENIED");
            return;
        }
        long totalBytes = 0L;
        for (File f : list) {
            if (f.isFile()) totalBytes += f.length();
        }
        writeln(out, path + ": OK count=" + list.length + " bytes=" + totalBytes);
    }

    private static void writeFilteredCommand(OutputStream out, String[] cmd, String[] keywords,
            long timeoutMs, int maxLines) throws IOException {
        String raw = runCommandWithTimeout(cmd, timeoutMs, 65536);
        if (raw == null) {
            writeln(out, "(실행 실패 또는 시간 초과: " + cmd[0] + ")");
            return;
        }
        int kept = 0;
        for (String line : raw.split("\n")) {
            String lower = line.toLowerCase(java.util.Locale.US);
            boolean hit = keywords == null || keywords.length == 0;
            if (!hit) {
                for (String kw : keywords) {
                    if (lower.contains(kw.toLowerCase(java.util.Locale.US))) { hit = true; break; }
                }
            }
            if (!hit) continue;
            writeln(out, LogMask.mask(line.trim()));
            if (++kept >= maxLines) {
                writeln(out, "...(max " + maxLines + " lines)");
                break;
            }
        }
        if (kept == 0) writeln(out, "(일치 항목 없음)");
    }

    /** Android 4.4 안전 타임아웃 명령 실행기. 제한시간을 넘으면 프로세스를 강제 종료한다. */
    static String runCommandWithTimeout(String[] cmd, final long timeoutMs, final int maxBytes) {
        Process p = null;
        try {
            p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            try { p.getOutputStream().close(); } catch (IOException ignored) { }
            final Process fp = p;
            final boolean[] timedOut = new boolean[1];
            final StringBuilder sb = new StringBuilder();
            Thread reader = new Thread(new Runnable() {
                @Override public void run() {
                    InputStream in = fp.getInputStream();
                    try {
                        byte[] buf = new byte[4096];
                        int total = 0;
                        for (int n; (n = in.read(buf)) > 0; ) {
                            int take = Math.min(n, maxBytes - total);
                            if (take > 0) {
                                sb.append(new String(buf, 0, take, "UTF-8"));
                                total += take;
                            }
                            if (total >= maxBytes) break;
                        }
                    } catch (IOException ignored) {
                    } finally {
                        try { in.close(); } catch (IOException ignored) { }
                    }
                }
            }, "k8home-diag-cmd");
            reader.setDaemon(true);
            reader.start();
            reader.join(timeoutMs);
            if (reader.isAlive()) {
                timedOut[0] = true;
                KeyHelper.closeProcess(p);
                reader.join(300L);
            } else {
                KeyHelper.closeProcess(p);
            }
            p = null;
            if (timedOut[0] && sb.length() == 0) return null;
            if (timedOut[0]) sb.append("\n(시간 초과: ").append(timeoutMs).append("ms)");
            return sb.toString();
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (p != null) KeyHelper.closeProcess(p);
        }
    }

    static void writeMaskedLines(OutputStream out, String text) throws IOException {
        if (text == null || text.isEmpty()) return;
        int start = 0, len = text.length();
        while (start <= len) {
            int nl = text.indexOf('\n', start);
            String line = nl < 0 ? text.substring(start) : text.substring(start, nl);
            if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
            writeln(out, LogMask.mask(line));
            if (nl < 0) break;
            start = nl + 1;
        }
    }

    private static void writeln(OutputStream out, String s) throws IOException {
        out.write(s.getBytes("UTF-8"));
        out.write('\n');
    }
}
