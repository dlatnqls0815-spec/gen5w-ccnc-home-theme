package io.github.k8home;

import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;
import android.view.KeyEvent;
import java.io.InputStream;
import java.lang.reflect.Method;

/**
 * Media keys for the stock players.
 *
 * Bluetooth audio only follows the steering-wheel codes (166 previous, 167 next, 91 play/pause) sent
 * through IModeManager.generateKeyEvent, and the mode manager drops those from a normal app (no
 * INJECT_EVENTS). So the key goes to the NEMESIS helper on the abstract socket "k8home.keys" (system
 * uid, helper/KeyHelper.java) when it runs; otherwise it falls back to AudioManager, which on this head
 * unit only reaches the phone app (checked in the car on 2026-11-22: 167 via generateKeyEvent skipped
 * the Bluetooth track, the AudioManager key did not).
 */
final class MediaKeys {
    static final String SOCKET = "k8home.keys";
    static final int WHEEL_PREVIOUS = 166, WHEEL_NEXT = 167, WHEEL_PLAY_PAUSE = 91;
    /** Stock split-screen panel: closes the track popup the BT app shows on a key or track change. */
    static final String SPLIT_CONTROL_ACTION = "ACTION_SPLITSCREEN_CONTROL";
    static final String EXTRA_CANCEL_OSD = "EXTRA_SPLITSCREEN_CONTROL_CANCEL_OSD";
    /**
     * 순정 팝업(RightSideOsd)은 곡/방송 전환 직후 0.1~1.5초 사이에 뜨고, 떠 있지 않을 때 받은 취소는 버린다.
     * - 블루투스 뷰(SplitScreenViewBTAudio)는 ACTION_SPLITSCREEN_CONTROL 브로드캐스트로 닫힌다.
     * - 라디오 뷰(SplitScreenViewRadioKR)는 위 브로드캐스트를 받지 않고, SplitScreenHome.cancelSSOsdByType도
     *   순정 핸들러가 빈 구현(no-op)이다. 순정 라디오 앱(RadioAppService)이 직접 쓰는
     *   SplitRadioManager.setRadioRightNotification(false)만 라디오 RightSideOsd를 닫는다.
     *   이 호출은 라디오 뷰 전용이라 공조·전화·드라이브모드 등 다른 OSD를 건드리지 않는다.
     */
    static final int OSD_TYPE_MEDIA = 1;
    static final int OSD_TYPE_RADIO = 6;
    static final int OSD_TYPE_NATURESOUND = 10;
    private static final long CANCEL_WINDOW_MS = 2500, CANCEL_EVERY_MS = 35;
    private static long cancelUntil;
    private static boolean cancelling;
    private static Handler osdHandler;
    private static volatile boolean splitInitTried;
    private static volatile Object splitManager;
    private static volatile Method isOsdShowingMethod;
    private static volatile boolean radioSplitInitTried;
    private static volatile Object splitRadioManager;
    private static volatile Method setRadioRightNotiMethod;
    // 2026-12-02(test104, 사용자 승인): 멜론·지니 순정 분할 OSD 즉시 차단용 SplitMusicStreamingManager
    private static volatile boolean streamSplitInitTried;
    private static volatile Object splitStreamManager;
    private static volatile Method setStreamOsdMethod;
    // 2026-12-05(test136, 사용자 승인): USB 음악 오른쪽 팝업(SplitScreenViewMedia) 즉시 차단용 SplitMediaManager.
    // 블루투스용 ACTION_SPLITSCREEN_CONTROL 방송은 USB 팝업이 받지 않는다(RightScreenHome 덤프). 순정 USB 앱이 쓰는
    // SplitMediaManager.setSplitOsd(false) 만 USB 팝업을 닫는다.
    private static volatile boolean usbSplitInitTried;
    private static volatile Object splitUsbManager;
    private static volatile Method setUsbOsdMethod;
    private static volatile boolean usbOsdWarned;
    private static volatile boolean quietWarned;
    private static volatile boolean streamCoverWarned;
    private static volatile boolean playlistWarned;
    private static final int STREAM_COVER_TIMEOUT_MS = 1500;
    private static final int STREAM_COVER_MAX_BYTES = 2 * 1024 * 1024;
    private static final int PLAYLIST_TIMEOUT_MS = 2500;
    private static final int PLAYLIST_MAX_BYTES = 320 * 1024;
    private static final String TAG = "K8HomeKeys";

    static final class StreamCoverReply {
        final String status;   // "ok", "url", "same", "none", ""
        final String version;
        final byte[] bytes;
        final String url;

        StreamCoverReply(String status, String version, byte[] bytes) {
            this(status, version, bytes, "");
        }

        StreamCoverReply(String status, String version, byte[] bytes, String url) {
            this.status = status;
            this.version = version;
            this.bytes = bytes;
            this.url = url == null ? "" : url;
        }
    }

    static final class PlaylistReply {
        final String status;   // "ok", "empty", "none", "busy", "timeout", "rejected", ""
        final String json;

        PlaylistReply(String status, String json) {
            this.status = status == null ? "" : status;
            this.json = json == null ? "" : json;
        }
    }

    private static final MediaWork keyWork = new MediaWork();

    private MediaKeys() {}

    /** Sends a media key; returns true when it was handed to the helper or AudioManager. */
    static boolean dispatch(final Context context, final int keyCode) {
        return dispatch(context, keyCode, "");
    }

    /** source 를 알면 그 음원 팝업에 필요한 취소만 보낸다(cancelStockPopup). */
    static boolean dispatch(final Context context, final int keyCode, final String source) {
        final int wheel = wheelCode(keyCode);
        final Context app = context.getApplicationContext();
        Runnable command = new Runnable() {
            @Override public void run() {
                if (wheel < 0 || !sendToHelper(wheel)) dispatchAudio(app, keyCode);
                if (wheel >= 0) cancelStockPopup(app, source);
            }
        };
        if (Looper.myLooper() == MediaWork.HANDLER.getLooper()) command.run();
        else keyWork.submit("key:" + keyCode, command);
        return true;
    }

    static int wheelCode(int keyCode) {
        if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) return WHEEL_NEXT;
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) return WHEEL_PREVIOUS;
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY
                || keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE) return WHEEL_PLAY_PAUSE;
        return -1;
    }

    private static boolean sendToHelper(int wheel) {
        return "ok".equals(askHelper(String.valueOf(wheel)));
    }

    /**
     * Asks the helper to tap the stock navigation's guidance-list button (hidden under the theme row).
     * Blocking: call off the main thread. Returns the helper's reply ("ok", "not-navi", ...) or "" without it.
     */
    static String toggleStockGuide(boolean split) {
        return askHelper(split ? "guide split" : "guide");
    }

    /** 1.0.13: 순정 지도 '메뉴' 단추(빠른 메뉴)를 도우미가 누른다: "ok" / "not-map" / "not-navi" / "bad"(예전 도우미) / "". 메인 스레드 밖에서. */
    static String tapNaviMenu(boolean split) {
        return askHelper(split ? "navmenu split" : "navmenu");
    }

    /** 순정 내비 하위 화면에서 뒤로가기 키를 NEMESIS 도우미로 전달한다(메인 스레드 외에서 호출). */
    static String sendBack() {
        return askHelper("back");
    }

    /** 순정 내비 ExSL 현재 상태 조회: "map" / "pick 1111" / "sub ..." / "route-sel" / "unknown" / "not-navi" / "bad" / "timeout" / "". */
    static String queryNaviState(boolean split) {
        return askHelper(split ? "navistate split" : "navistate", 800, true);
    }

    /** 1.0.7: 순정 지도 주야간·EV 도착 배터리 "ok <주야간> <soc> <분> <m>" / "bad"(예전 도우미) / ""(도우미 없음). 메인 스레드 밖에서. */
    static String queryNaviInfo() {
        return askHelper("navinfo", 800, true);
    }

    /** 1.0.43/1.0.45: 다음 회전 + 과속단속·안전운행 경고(UTF-8 한 줄) / "none" / "bad" / "". 메인 스레드 밖에서. */
    static String queryNaviTbt() {
        return askHelper("navtbt", 800, true, 1024, "UTF-8");   // 1.0.57: 회전 목록(한글 도로 이름 5개)까지
    }

    /**
     * 1.0.149: 순정 라디오가 받아 둔 지금 프로그램 "ok\t<그림 파일|->\t<제목>" / "wait" / "none …" /
     * "bad"(예전 도우미) / "timeout" / ""(도우미 없음). 메인 스레드 밖에서.
     */
    static String queryStockRadioProgram(int kHz) {
        return askHelper("radioprog " + kHz, 800, true, 1024, "UTF-8");
    }

    /** 순정 라디오가 저장한 프로그램 그림(WEBP) 바이트, 없으면 null. 메인 스레드 밖에서. */
    static byte[] queryStockRadioArt(String file) {
        try {
            String encoded = Base64.encodeToString(file.getBytes("UTF-8"), Base64.URL_SAFE | Base64.NO_WRAP);
            return queryHelperBytes("radioart " + encoded, 3500, 1024 * 1024);
        } catch (java.io.UnsupportedEncodingException never) {
            return null;
        }
    }

    static int queryBodyFuel() {
        try {
            int value = Integer.parseInt(askHelper("bodyfuel", 350, true));
            return value >= 0 && value <= 100 ? value : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    /** 순정 내비 좌표 찍기 단추 찾기: "ok 1011" / "none" / "fail" / "not-navi" / ""(도우미 없음). 몇 초 걸린다. */
    static String scanPickButtons() {
        return scanPickButtons(false);
    }

    static String scanPickButtons(boolean split) {
        return askHelper(split ? "pickscan split" : "pickscan", 8000, false);
    }

    /** 찾아 둔 좌표 찍기 단추(1~4)를 누른다: "ok" / "stale" / "not-navi" / "". */
    static String tapPickButton(int index) {
        return askHelper("pick" + index);
    }

    /** Opens the connected phone projection screen ("aa" or "carplay") through the system-uid helper; blocking. */
    static String openProjection(String which) {
        return askHelper(which);
    }

    /** 1.0.19: 순정 날씨 화면(내보내지 않은 활동)을 system uid 도우미가 연다. "ok" / "fail" / "" 도우미 없음. */
    static String openStockWeather() {
        return askHelper("weather");
    }

    /** 테스터 진단 로그를 도우미가 USB 에 쓴다("ok usb0" / "local <file> ..." / "fail ..." / "" 도우미 없음). 몇 초 걸리니 UI 스레드 밖에서. */
    /** 1.0.151: 블랙박스에 "지금 이상해요" 표시(배경 스레드에서). "ok HH:mm" / "busy" / "" */
    static String markBug(String where) { return askHelper("mark " + where, 4000); }

    /** 방금 표시한 화면 사진 저장 결과 "wait" / "ok" / "fail" / "none", 예전 도우미는 "bad", 없으면 "". */
    static String markShot() { return askHelper("markshot", 2000); }

    /** 도우미가 알아본 이상 한 건 "번호|시각|켜진 초|종류|위치,…" / "none", 예전 도우미는 "bad", 없으면 "". */
    static String nextFault(long done) { return askHelper("faults " + done, 2000, true, 2048, "US-ASCII"); }

    /** 1.0.151: 블랙박스 켜기·끄기(배경 스레드에서). "on" / "off" / "" */
    static String setBlackBox(boolean on) { return askHelper("blackbox " + (on ? "on" : "off"), 4000); }

    static String saveDiagnosticLog() {
        return saveDiagnosticLog(null);
    }

    /**
     * 테스터 진단 로그를 저장한다(UI 스레드 밖에서 호출).
     * 1차/2차로 도우미·UsbCopier 가 USB 에 직접 쓰고, 권한 문제(예: /storage/usb0 가 gid=1015 sdcard_rw 전용)로
     * 실패하면 도우미가 임시 파일("pull <name>")을 넘겨 준다. 앱 프로세스(WRITE_EXTERNAL_STORAGE, gid=1015)가
     * LocalSocket logpull 로 받아 USB 에 직접 기록하고, USB 가 없거나 못 쓰면 /sdcard/K8Home 에 백업한다(test165).
     */
    static String saveDiagnosticLog(Context context) {
        String reply = askHelper("log", 120000);
        if (reply == null || reply.isEmpty()) return "";
        if (!reply.startsWith("pull ")) return reply;
        String fileName = reply.substring(5).trim();
        if (!isSafeDiagLogName(fileName)) return "fail bad-name";
        java.io.File cacheDir = context != null ? context.getCacheDir() : null;
        if (cacheDir == null || !cacheDir.isDirectory()) {
            cacheDir = new java.io.File(android.os.Environment.getExternalStorageDirectory(), "K8Home");
            cacheDir.mkdirs();
        }
        java.io.File tmp = new java.io.File(cacheDir, fileName + ".tmp");
        try {
            long pulled = pullLogFromHelper(fileName, tmp);
            if (pulled <= 0) return "fail pull";
            java.util.List<String> usbDirs = findWritableUsbDirs();
            for (String dirPath : usbDirs) {
                java.io.File dir = new java.io.File(dirPath);
                if (!dir.isDirectory()) continue;
                java.io.File outFile = new java.io.File(dir, fileName);
                try {
                    copyFileSynced(tmp, outFile);
                    if (outFile.isFile() && outFile.length() == pulled) {
                        Log.i(TAG, "saved diagnostic log via app logpull to " + outFile + " (" + pulled + " bytes)");
                        return "ok " + dir.getName() + " " + fileName;
                    }
                    outFile.delete();
                } catch (Exception e) {
                    Log.w(TAG, "app usb log write failed at " + dirPath + ": " + e);
                    outFile.delete();
                }
            }
            java.io.File localDir = new java.io.File(android.os.Environment.getExternalStorageDirectory(), "K8Home");
            if (localDir.isDirectory() || localDir.mkdirs()) {
                java.io.File localFile = new java.io.File(localDir, fileName);
                try {
                    copyFileSynced(tmp, localFile);
                    if (localFile.isFile() && localFile.length() == pulled) {
                        pruneOldLocalLogs(localDir, 3);
                        Log.i(TAG, "saved diagnostic log fallback to " + localFile + " (" + pulled + " bytes)");
                        return "local " + fileName + (usbDirs.isEmpty() ? " no-usb" : " usb-err");
                    }
                    localFile.delete();
                } catch (Exception e) {
                    Log.w(TAG, "app local log fallback failed: " + e);
                    localFile.delete();
                }
            }
            return usbDirs.isEmpty() ? "fail no-usb" : "fail write";
        } finally {
            tmp.delete();
        }
    }

    /**
     * 1.0.182: 타차종 호환성 보고서(0-vehicle.txt 앱 측 본문)를 도우미 소켓으로 보낸다.
     * 구버전 도우미는 "vehdiag" 명령을 몰라 "bad"를 돌려주므로 조용히 무시하고 기존 로그 저장을 계속한다.
     */
    static boolean pushVehicleReport(String report) { return pushDiagText("vehdiag", report); }

    /** 1.0.196: CAN 기록(4-can.txt). 가릴 값은 {@link CanDump} 가 이미 가렸다. */
    static boolean pushCanDump(String text) { return pushDiagText("candump", text); }

    private static boolean pushDiagText(String command, String report) {
        if (report == null || report.isEmpty()) return false;
        LocalSocket socket = new LocalSocket();
        try {
            byte[] payload = report.getBytes("UTF-8");
            if (payload.length == 0 || payload.length > 128 * 1024) return false;
            socket.connect(new LocalSocketAddress(SOCKET));
            socket.setSoTimeout(5000);
            java.io.OutputStream out = socket.getOutputStream();
            out.write((command + " " + payload.length + "\n").getBytes("US-ASCII"));
            out.write(payload);
            out.flush();
            byte[] buf = new byte[64];
            int n = socket.getInputStream().read(buf);
            String reply = n > 0 ? new String(buf, 0, n, "US-ASCII").trim() : "";
            Log.i(TAG, "helper " + command + " (" + payload.length + "B) -> " + reply);
            return "ok".equals(reply);
        } catch (Exception e) {
            Log.w(TAG, "helper " + command + " failed: " + e);
            return false;
        } finally {
            try { socket.close(); } catch (Exception ignored) { }
        }
    }

    /**
     * 1.0.156: 주행 기록 zip 을 USB 에 따로 저장한다(배경 스레드에서). 도우미가 USB 에 쓰고, 안 되면 앱이 직접 쓴다.
     * 위치가 들어 있어 진단 로그와 섞지 않고, USB 가 없으면 다른 곳에 두지 않는다. "ok usb0 이름" / "none" / "fail ..."
     */
    static String saveDriveLog(Context context) {
        String name = "K8-ccNC-log-drive-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(new java.util.Date()) + ".zip";
        java.io.File file = null;
        try {
            file = DriveLog.pack(context, name);
            if (file == null) return "none";
            LocalSocket socket = new LocalSocket();
            try {
                socket.connect(new LocalSocketAddress(SOCKET));
                socket.setSoTimeout(30000);
                java.io.OutputStream out = socket.getOutputStream();
                out.write(("drivelog " + file.length() + " " + name + "\n").getBytes("US-ASCII"));
                java.io.FileInputStream in = new java.io.FileInputStream(file);
                try {
                    byte[] b = new byte[16384];
                    for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
                } finally { in.close(); }
                out.flush();
                byte[] b = new byte[128];
                int n = socket.getInputStream().read(b);
                String reply = n > 0 ? new String(b, 0, n, "US-ASCII").trim() : "";
                Log.i(TAG, "helper drivelog -> " + reply);
                if (reply.startsWith("ok ")) return reply;
            } catch (Exception e) {
                Log.w(TAG, "helper drivelog: " + e);
            } finally {
                try { socket.close(); } catch (Exception ignored) { }
            }
            java.util.List<String> usb = findWritableUsbDirs();
            for (String dir : usb) {
                java.io.File to = new java.io.File(dir, name);
                try {
                    copyFileSynced(file, to);
                    if (to.length() == file.length()) return "ok " + new java.io.File(dir).getName() + " " + name;
                } catch (Exception e) {
                    Log.w(TAG, "app drivelog write failed at " + dir + ": " + e);
                }
                to.delete();
            }
            return usb.isEmpty() ? "fail no-usb" : "fail write";
        } catch (Exception e) {
            Log.w(TAG, "drivelog: " + e);
            return "fail pack";
        } finally {
            if (file != null) file.delete();
        }
    }

    private static boolean isSafeDiagLogName(String name) {
        return name != null && name.startsWith("K8-ccNC-log-") && (name.endsWith(".zip") || name.endsWith(".txt"))
            && name.length() <= 64 && name.indexOf('/') < 0 && name.indexOf('\\') < 0 && !name.contains("..");
    }

    private static long pullLogFromHelper(String fileName, java.io.File dest) {
        LocalSocket socket = new LocalSocket();
        try {
            socket.connect(new LocalSocketAddress(SOCKET));
            socket.setSoTimeout(30000);
            socket.getOutputStream().write(("logpull " + fileName + "\n").getBytes("US-ASCII"));
            socket.getOutputStream().flush();
            InputStream in = socket.getInputStream();
            byte[] headerBuf = new byte[128];
            int hLen = 0;
            boolean sawNewline = false;
            while (hLen < headerBuf.length) {
                int b = in.read();
                if (b < 0) break;
                if (b == '\n') {
                    sawNewline = true;
                    break;
                }
                headerBuf[hLen++] = (byte) b;
            }
            if (!sawNewline) return -1L;
            String header = new String(headerBuf, 0, hLen, "US-ASCII").trim();
            if (!header.startsWith("ok ")) {
                Log.w(TAG, "helper logpull rejected: " + header);
                return -1L;
            }
            long expected;
            try {
                expected = Long.parseLong(header.substring(3).trim());
            } catch (NumberFormatException e) {
                return -1L;
            }
            if (expected <= 0L || expected > 16L * 1024L * 1024L) return -1L;
            java.io.FileOutputStream out = new java.io.FileOutputStream(dest);
            long total = 0L;
            try {
                byte[] buf = new byte[16384];
                while (total < expected) {
                    int want = (int) Math.min(buf.length, expected - total);
                    int n = in.read(buf, 0, want);
                    if (n <= 0) break;
                    out.write(buf, 0, n);
                    total += n;
                }
                out.flush();
                out.getFD().sync();
            } finally {
                out.close();
            }
            return total == expected ? total : -1L;
        } catch (Exception e) {
            Log.w(TAG, "helper logpull failed: " + e);
            return -1L;
        } finally {
            try { socket.close(); } catch (Exception ignored) { }
        }
    }

    private static java.util.List<String> findWritableUsbDirs() {
        return UsbMounts.writableDirs();
    }

    private static void copyFileSynced(java.io.File src, java.io.File dst) throws java.io.IOException {
        java.io.FileInputStream in = new java.io.FileInputStream(src);
        try {
            java.io.FileOutputStream out = new java.io.FileOutputStream(dst);
            try {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                out.flush();
                out.getFD().sync();
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
    }

    private static void pruneOldLocalLogs(java.io.File dir, int keep) {
        java.io.File[] all = dir.listFiles();
        if (all == null) return;
        java.util.List<java.io.File> logs = new java.util.ArrayList<java.io.File>();
        for (java.io.File f : all) {
            if (f != null && f.isFile() && isSafeDiagLogName(f.getName())) logs.add(f);
        }
        if (logs.size() <= keep) return;
        java.util.Collections.sort(logs, new java.util.Comparator<java.io.File>() {
            @Override public int compare(java.io.File a, java.io.File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        for (int i = keep; i < logs.size(); i++) {
            logs.get(i).delete();
        }
    }

    /**
     * Queries the system-uid helper for the newest cached album art from Melon/Genie's Glide disk cache.
     * Blocking: call off the main thread. Returns status "" when the helper is unreachable/unsupported.
     */
    /** 도우미가 제목 붙은 streamcover(4칸)를 모르면(예전 도우미) 이번 실행 동안 예전 형식만 쓴다. */
    private static volatile boolean streamCoverTitleOff;

    static StreamCoverReply queryStreamingCover(long earliestMs, String skipVersion) {
        return queryStreamingCover(earliestMs, skipVersion, "");
    }

    /**
     * 2026-12-08: 곡 제목을 같이 보내 도우미가 그 제목에 묶인 표지 주소만 돌려주게 한다
     * (다이얼로 빨리 넘길 때 이전 곡 표지가 새 곡에 뜨던 문제).
     */
    static StreamCoverReply queryStreamingCover(long earliestMs, String skipVersion, String title) {
        String t = title == null ? "" : title.trim();
        if (!t.isEmpty() && !streamCoverTitleOff) {
            String b64;
            try {
                b64 = android.util.Base64.encodeToString(t.getBytes("UTF-8"),
                    android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
            } catch (java.io.UnsupportedEncodingException e) {
                b64 = "";
            }
            if (!b64.isEmpty() && b64.length() <= 600) {
                StreamCoverReply r = queryStreamingCoverRaw(earliestMs, skipVersion, b64);
                if (r == null || !"rejected".equals(r.status)) return r;
                streamCoverTitleOff = true;
                Log.i(TAG, "helper streamcover: no title support, legacy mode");
            }
        }
        return queryStreamingCoverRaw(earliestMs, skipVersion, "");
    }

    private static StreamCoverReply queryStreamingCoverRaw(long earliestMs, String skipVersion, String titleB64) {
        String skip = skipVersion == null ? "" : skipVersion.trim();
        for (int i = 0; i < skip.length(); i++) {
            char c = skip.charAt(i);
            if (c <= ' ' || c >= 127) {
                skip = "";
                break;
            }
        }
        String command = titleB64 != null && !titleB64.isEmpty()
            ? "streamcover " + Math.max(0L, earliestMs) + " " + (skip.isEmpty() ? "-" : skip) + " " + titleB64 + "\n"
            : "streamcover " + Math.max(0L, earliestMs) + (skip.isEmpty() ? "" : " " + skip) + "\n";
        LocalSocket socket = new LocalSocket();
        try {
            socket.connect(new LocalSocketAddress(SOCKET));
            socket.setSoTimeout(STREAM_COVER_TIMEOUT_MS);
            socket.getOutputStream().write(command.getBytes("US-ASCII"));
            socket.getOutputStream().flush();
            InputStream in = socket.getInputStream();
            byte[] headerBuf = new byte[768];
            int hLen = 0;
            boolean sawNewline = false;
            while (hLen < headerBuf.length) {
                int b = in.read();
                if (b < 0) break;
                if (b == '\n') {
                    sawNewline = true;
                    break;
                }
                headerBuf[hLen++] = (byte) b;
            }
            if (!sawNewline) {
                if (hLen == 0) {
                    return new StreamCoverReply("", "", null);
                }
                return new StreamCoverReply("none", "", null);
            }
            String header = new String(headerBuf, 0, hLen, "US-ASCII").trim();
            streamCoverWarned = false;
            if ("none".equals(header)) {
                return new StreamCoverReply("none", "", null);
            }
            if (header.startsWith("same ")) {
                String ver = header.substring(5).trim();
                return new StreamCoverReply("same", ver, null);
            }
            if (header.startsWith("url ")) {
                String rest = header.substring(4).trim();
                int sp = rest.indexOf(' ');
                if (sp <= 0 || sp >= rest.length() - 1) {
                    return new StreamCoverReply("none", "", null);
                }
                String ver = rest.substring(0, sp).trim();
                String url = rest.substring(sp + 1).trim();
                if (ver.isEmpty() || (!url.startsWith("https://") && !url.startsWith("http://"))) {
                    return new StreamCoverReply("none", "", null);
                }
                return new StreamCoverReply("url", ver, null, url);
            }
            if (header.startsWith("ok ")) {
                String rest = header.substring(3).trim();
                int sp = rest.lastIndexOf(' ');
                if (sp <= 0 || sp >= rest.length() - 1) {
                    return new StreamCoverReply("none", "", null);
                }
                String ver = rest.substring(0, sp).trim();
                int len;
                try {
                    len = Integer.parseInt(rest.substring(sp + 1).trim());
                } catch (NumberFormatException e) {
                    return new StreamCoverReply("none", "", null);
                }
                if (ver.isEmpty() || len <= 0 || len > STREAM_COVER_MAX_BYTES) {
                    return new StreamCoverReply("none", "", null);
                }
                byte[] data = new byte[len];
                int off = 0;
                while (off < len) {
                    int n = in.read(data, off, len - off);
                    if (n <= 0) {
                        return new StreamCoverReply("none", "", null);
                    }
                    off += n;
                }
                return new StreamCoverReply("ok", ver, data);
            }
            if ("bad".equals(header) || "denied".equals(header)) {
                if (!streamCoverWarned) {
                    streamCoverWarned = true;
                    Log.w(TAG, "helper streamcover rejected: " + header);
                }
                return new StreamCoverReply("rejected", "", null);
            }
            return new StreamCoverReply("none", "", null);
        } catch (java.net.SocketTimeoutException timeout) {
            return new StreamCoverReply("timeout", "", null);
        } catch (Exception missing) {
            if (!streamCoverWarned) {
                streamCoverWarned = true;
                Log.w(TAG, "helper streamcover unavailable: " + missing);
            }
            return new StreamCoverReply("", "", null);
        } finally {
            try {
                socket.close();
            } catch (Exception ignored) { }
        }
    }

    /**
     * 멜론·지니 순정 DB 재생 목록을 system-uid 도우미에서 읽기 전용으로 가져온다(메인 스레드 밖에서 호출).
     */
    static PlaylistReply queryStreamingPlaylist(String source, int userType, String currentTitle) {
        if (!"melon".equals(source) && !"genie".equals(source)) {
            return new PlaylistReply("bad", "");
        }
        int u = (userType == 1 || userType == 2) ? userType : 0;
        String encodedTitle = "-";
        if (currentTitle != null) {
            String trimmed = currentTitle.trim();
            if (!trimmed.isEmpty()) {
                try {
                    byte[] utf8 = trimmed.getBytes("UTF-8");
                    if (utf8.length > 120) {
                        // UTF-8 중간 바이트를 자르지 않도록 문자 단위로 줄인다.
                        StringBuilder sb = new StringBuilder();
                        int bytes = 0;
                        for (int i = 0; i < trimmed.length(); i++) {
                            char ch = trimmed.charAt(i);
                            int add = ch < 0x80 ? 1 : (ch < 0x800 ? 2 : 3);
                            if (bytes + add > 120) break;
                            sb.append(ch);
                            bytes += add;
                        }
                        utf8 = sb.toString().getBytes("UTF-8");
                    }
                    String b64 = Base64.encodeToString(utf8, Base64.URL_SAFE | Base64.NO_WRAP);
                    if (!b64.isEmpty() && b64.length() <= 200) encodedTitle = b64;
                } catch (Exception ignored) {
                    encodedTitle = "-";
                }
            }
        }
        return queryHelperPlaylist("streamlist " + source + " " + u + " " + encodedTitle);
    }

    /** USB 오디오 파일 목록 도우미 폴백 조회(읽기 전용, 메인 스레드 밖에서 호출). */
    static PlaylistReply queryUsbPlaylistFromHelper() {
        return queryHelperPlaylist("usblist");
    }

    /** 멜론·지니 streamjump 진행 중에는 멜론 앱으로 PAGE_CHANGED 방송을 연사하지 않아 메인 스레드 경합을 막는다. */
    private static volatile boolean streamJumpBusy;

    /** 멜론·지니 곡 고속 점프(TUNE 223/224 + moveIndex 폐루프 + TUNE_ENTER 243, 메인 스레드 밖에서 호출). */
    static String jumpStreamingTrack(Context context, String source, int targetIdx, int curIdx, int listSize) {
        if ((!"melon".equals(source) && !"genie".equals(source)) || targetIdx < 0) return "bad";
        Context app = context.getApplicationContext();
        streamJumpBusy = true;
        String reply;
        try {
            cancelStockPopup(app, source);
            String cmd = "streamjump " + source + " " + targetIdx + " " + curIdx + " " + Math.max(0, listSize);
            reply = askHelper(cmd, 27000, true);
        } finally {
            streamJumpBusy = false;
        }
        if (reply != null && reply.startsWith("ok")) {
            cancelStockPopup(app, source);
            StockRadio.requestMediaRefresh(app);
            return "ok";
        }
        if (reply == null || reply.isEmpty() || "bad".equals(reply) || "denied".equals(reply)) {
            return "unsupported";
        }
        return reply;
    }

    /** 진행 중인 멜론·지니 TUNE 점프를 취소한다(메인 스레드 밖에서 호출). */
    static void cancelStreamingJump() {
        askHelper("streamjump cancel", 800, true);
    }

    /** USB 오디오 파일의 내장 ID3 앨범아트를 system-uid 도우미에서 읽기 전용으로 추출한다(메인 스레드 밖에서 호출). */
    static byte[] queryUsbArtwork(String filePath) {
        if (filePath == null || filePath.isEmpty() || filePath.length() > 512) return null;
        String encoded;
        try {
            encoded = Base64.encodeToString(filePath.getBytes("UTF-8"), Base64.URL_SAFE | Base64.NO_WRAP);
        } catch (Exception e) {
            return null;
        }
        if (encoded.isEmpty() || encoded.length() > 780) return null;
        return queryHelperBytes("usbart " + encoded, 3500, STREAM_COVER_MAX_BYTES);
    }

    /** 순정 디지털 액자 › 대기 화면 이미지(운전자 1·2) 바이트. 도우미가 순정 DigitalFrame.db 를 읽기 전용으로 연다. */
    static byte[] queryStockFrame(int user) {
        return queryHelperBytes("stockframe " + (user == 2 ? 2 : 1), 4000, 6 * 1024 * 1024);
    }

    /** "ok 길이\n"+바이트 로 답하는 도우미 명령(메인 스레드 밖에서 호출). */
    private static byte[] queryHelperBytes(String command, int timeoutMs, int maxBytes) {
        LocalSocket socket = new LocalSocket();
        try {
            socket.connect(new LocalSocketAddress(SOCKET));
            socket.setSoTimeout(timeoutMs);
            socket.getOutputStream().write((command + "\n").getBytes("US-ASCII"));
            socket.getOutputStream().flush();
            InputStream in = socket.getInputStream();
            byte[] headerBuf = new byte[128];
            int hLen = 0;
            boolean sawNewline = false;
            while (hLen < headerBuf.length) {
                int b = in.read();
                if (b < 0) break;
                if (b == '\n') {
                    sawNewline = true;
                    break;
                }
                headerBuf[hLen++] = (byte) b;
            }
            if (!sawNewline) return null;
            String header = new String(headerBuf, 0, hLen, "US-ASCII").trim();
            if (!header.startsWith("ok ")) return null;
            int len = Integer.parseInt(header.substring(3).trim());
            if (len < 32 || len > maxBytes) return null;
            byte[] data = new byte[len];
            int off = 0;
            while (off < len) {
                int n = in.read(data, off, len - off);
                if (n <= 0) return null;
                off += n;
            }
            return data;
        } catch (Exception ignored) {
            return null;
        } finally {
            try {
                socket.close();
            } catch (Exception ignored) { }
        }
    }

    private static PlaylistReply queryHelperPlaylist(String command) {
        LocalSocket socket = new LocalSocket();
        try {
            socket.connect(new LocalSocketAddress(SOCKET));
            socket.setSoTimeout(PLAYLIST_TIMEOUT_MS);
            socket.getOutputStream().write((command + "\n").getBytes("US-ASCII"));
            socket.getOutputStream().flush();
            InputStream in = socket.getInputStream();
            byte[] headerBuf = new byte[128];
            int hLen = 0;
            boolean sawNewline = false;
            while (hLen < headerBuf.length) {
                int b = in.read();
                if (b < 0) break;
                if (b == '\n') {
                    sawNewline = true;
                    break;
                }
                headerBuf[hLen++] = (byte) b;
            }
            if (!sawNewline) {
                return new PlaylistReply(hLen == 0 ? "" : "none", "");
            }
            String header = new String(headerBuf, 0, hLen, "US-ASCII").trim();
            playlistWarned = false;
            if ("empty".equals(header)) return new PlaylistReply("empty", "");
            if ("none".equals(header)) return new PlaylistReply("none", "");
            if ("busy".equals(header)) return new PlaylistReply("busy", "");
            if ("bad".equals(header) || "denied".equals(header)) {
                if (!playlistWarned) {
                    playlistWarned = true;
                    Log.w(TAG, "helper playlist rejected: " + header);
                }
                return new PlaylistReply("rejected", "");
            }
            if (header.startsWith("ok ")) {
                int len;
                try {
                    len = Integer.parseInt(header.substring(3).trim());
                } catch (NumberFormatException e) {
                    return new PlaylistReply("none", "");
                }
                if (len <= 0 || len > PLAYLIST_MAX_BYTES) {
                    return new PlaylistReply("none", "");
                }
                byte[] data = new byte[len];
                int off = 0;
                while (off < len) {
                    int n = in.read(data, off, len - off);
                    if (n <= 0) return new PlaylistReply("none", "");
                    off += n;
                }
                return new PlaylistReply("ok", new String(data, "UTF-8"));
            }
            return new PlaylistReply("none", "");
        } catch (java.net.SocketTimeoutException timeout) {
            return new PlaylistReply("timeout", "");
        } catch (Exception missing) {
            if (!playlistWarned) {
                playlistWarned = true;
                Log.w(TAG, "helper playlist unavailable: " + missing);
            }
            return new PlaylistReply("", "");
        } finally {
            try {
                socket.close();
            } catch (Exception ignored) { }
        }
    }

    private static String askHelper(String command) {
        return askHelper(command, 2000, false);
    }

    private static String askHelper(String command, int timeoutMs) {
        return askHelper(command, timeoutMs, false);
    }

    private static String askHelper(String command, int timeoutMs, boolean quiet) {
        return askHelper(command, timeoutMs, quiet, 64, "US-ASCII");
    }

    private static String askHelper(String command, int timeoutMs, boolean quiet, int maxBytes, String charset) {
        LocalSocket socket = new LocalSocket();
        try {
            socket.connect(new LocalSocketAddress(SOCKET));
            socket.setSoTimeout(timeoutMs);
            socket.getOutputStream().write((command + "\n").getBytes("US-ASCII"));
            InputStream in = socket.getInputStream();
            byte[] buf = new byte[maxBytes];
            int total = 0;
            while (total < buf.length) {
                int n = in.read(buf, total, buf.length - total);
                if (n <= 0) break;
                int end = total + n;
                int nl = -1;
                for (int i = total; i < end; i++) {
                    if (buf[i] == '\n') {
                        nl = i;
                        break;
                    }
                }
                if (nl >= 0) {
                    total = nl;
                    break;
                }
                total = end;
            }
            String reply = total > 0 ? new String(buf, 0, total, charset).trim() : "";
            if (quiet) {
                quietWarned = false;
            } else {
                Log.i(TAG, "helper " + command + " -> " + reply);
            }
            return reply;
        } catch (java.net.SocketTimeoutException slow) {
            if (!quiet || !quietWarned) {
                if (quiet) quietWarned = true;
                Log.w(TAG, "helper " + command + " timeout " + timeoutMs + "ms");
            }
            return "timeout";   // 도우미는 있는데 늦음(없을 때의 "" 와 구분, 검수)
        } catch (Exception missing) {
            if (!quiet || !quietWarned) {
                if (quiet) quietWarned = true;
                Log.w(TAG, "helper " + command + " unavailable: " + missing);
            }
            return ""; // helper not installed or not running
        } finally {
            try {
                socket.close();
            } catch (Exception ignored) { }
        }
    }

    private static boolean dispatchAudio(Context context, int keyCode) {
        AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audio == null) return false;
        long time = SystemClock.uptimeMillis();
        try {
            audio.dispatchMediaKeyEvent(new KeyEvent(time, time, KeyEvent.ACTION_DOWN, keyCode, 0));
            audio.dispatchMediaKeyEvent(new KeyEvent(time, time, KeyEvent.ACTION_UP, keyCode, 0));
            return true;
        } catch (RuntimeException failure) {
            return false;
        }
    }

    private static synchronized Handler osdWorker() {
        if (osdHandler == null) {
            HandlerThread thread = new HandlerThread("k8home-osd");
            thread.start();
            osdHandler = new Handler(thread.getLooper());
        }
        return osdHandler;
    }

    /** 순정 SplitScreenManager 인스턴스(OSD 감시용)를 1회만 준비한다. */
    static synchronized Object splitScreenManager(Context context) {
        if (splitInitTried) return splitManager;
        splitInitTried = true;
        try {
            Class<?> cls = Class.forName("com.hkmc.split.manager.SplitScreenManager");
            Object mgr = cls.getMethod("getInstance", Context.class).invoke(null, context.getApplicationContext());
            if (mgr != null) {
                isOsdShowingMethod = cls.getMethod("isSSOsdShowing", int.class);
                splitManager = mgr;
                Log.i(TAG, "SplitScreenManager ready for OSD guard");
            }
        } catch (Exception | LinkageError failure) {
            Log.w(TAG, "SplitScreenManager unavailable: " + failure);
        }
        if (splitManager == null && EmuStock.on()) {   // 1.0.27: 에뮬레이터는 가짜 순정 분할 관리자
            try {
                isOsdShowingMethod = EmuStock.SplitManager.class.getMethod("isSSOsdShowing", int.class);
                splitManager = EmuStock.SPLIT;
                Log.i(TAG, "SplitScreenManager: emulator fake");
            } catch (NoSuchMethodException ignored) { }
        }
        return splitManager;
    }

    /** 순정 SplitRadioManager를 메인 스레드에서 1회 생성·바인드(initBinding)한다. */
    static void initRadioPopupGuard(Context context) {
        final Context app = context.getApplicationContext();
        Runnable init = new Runnable() {
            @Override public void run() {
                synchronized (MediaKeys.class) {
                    if (radioSplitInitTried) return;
                    radioSplitInitTried = true;
                    try {
                        Class<?> cls = Class.forName("com.hkmc.split.radio.SplitRadioManager");
                        Object mgr = cls.getConstructor(Context.class).newInstance(app);
                        cls.getMethod("initBinding").invoke(mgr);
                        setRadioRightNotiMethod = cls.getMethod("setRadioRightNotification", boolean.class);
                        splitRadioManager = mgr;
                        Log.i(TAG, "SplitRadioManager bound for radio OSD guard");
                    } catch (Exception | LinkageError failure) {
                        Log.w(TAG, "SplitRadioManager unavailable: " + failure);
                    }
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) init.run();
        else new Handler(Looper.getMainLooper()).post(init);
    }

    /** 라디오 전용 오른쪽 팝업(SplitScreenViewRadioKR)을 즉시 닫는다. 다른 OSD는 건드리지 않는다. */
    static boolean cancelRadioOsdNow(Context context) {
        if (!radioSplitInitTried) initRadioPopupGuard(context);
        Object mgr = splitRadioManager;
        Method method = setRadioRightNotiMethod;
        if (mgr == null || method == null) return false;
        try {
            method.invoke(mgr, Boolean.FALSE);
            return true;
        } catch (Exception failure) {
            Log.w(TAG, "setRadioRightNotification(false) failed: " + failure);
            return false;
        }
    }

    /** 순정 SplitMusicStreamingManager 를 메인 스레드에서 1회 생성·바인드(initBinding)한다(사용자 승인 2026-12-02). */
    static void initStreamPopupGuard(Context context) {
        final Context app = context.getApplicationContext();
        Runnable init = new Runnable() {
            @Override public void run() {
                synchronized (MediaKeys.class) {
                    if (streamSplitInitTried) return;
                    streamSplitInitTried = true;
                    try {
                        Class<?> cls = Class.forName("com.hkmc.split.media.SplitMusicStreamingManager");
                        Object mgr = cls.getConstructor(Context.class).newInstance(app);
                        cls.getMethod("initBinding").invoke(mgr);
                        setStreamOsdMethod = cls.getMethod("setSplitMusicStreamingOsd", boolean.class);
                        splitStreamManager = mgr;
                        Log.i(TAG, "SplitMusicStreamingManager bound for stream OSD guard");
                    } catch (Exception | LinkageError failure) {
                        Log.w(TAG, "SplitMusicStreamingManager unavailable: " + failure);
                    }
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) init.run();
        else new Handler(Looper.getMainLooper()).post(init);
    }

    static void initUsbPopupGuard(Context context) {
        final Context app = context.getApplicationContext();
        Runnable init = new Runnable() {
            @Override public void run() {
                synchronized (MediaKeys.class) {
                    if (usbSplitInitTried) return;
                    usbSplitInitTried = true;
                    try {
                        Class<?> cls = Class.forName("com.hkmc.split.media.SplitMediaManager");
                        Object mgr = cls.getConstructor(Context.class).newInstance(app);
                        cls.getMethod("initBinding").invoke(mgr);
                        setUsbOsdMethod = cls.getMethod("setSplitOsd", boolean.class);
                        splitUsbManager = mgr;
                        Log.i(TAG, "SplitMediaManager bound for USB OSD guard");
                    } catch (Exception | LinkageError failure) {
                        Log.w(TAG, "SplitMediaManager unavailable: " + failure);
                    }
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) init.run();
        else new Handler(Looper.getMainLooper()).post(init);
    }

    /** USB 음악 오른쪽 팝업(SplitScreenViewMedia)을 바인더로 즉시 닫는다. 다른 음원 팝업은 건드리지 않는다. */
    static boolean cancelUsbOsdNow(Context context) {
        if (!usbSplitInitTried) initUsbPopupGuard(context);
        Object mgr = splitUsbManager;
        Method method = setUsbOsdMethod;
        if (mgr == null || method == null) return false;
        try {
            method.invoke(mgr, Boolean.FALSE);
            return true;
        } catch (Exception failure) {
            if (!usbOsdWarned) {
                usbOsdWarned = true;
                Log.w(TAG, "setSplitOsd(false) failed: " + failure);
            }
            return false;
        }
    }

    /** 멜론·지니 전용 오른쪽 팝업(SplitScreenViewMusicStreaming)을 바인더로 즉시 닫는다. */
    static boolean cancelStreamOsdNow(Context context) {
        if (!streamSplitInitTried) initStreamPopupGuard(context);
        Object mgr = splitStreamManager;
        Method method = setStreamOsdMethod;
        if (mgr == null || method == null) return false;
        try {
            method.invoke(mgr, Boolean.FALSE);
            return true;
        } catch (Exception failure) {
            Log.w(TAG, "setSplitMusicStreamingOsd(false) failed: " + failure);
            return false;
        }
    }

    /** 순정 홈이 "0쪽(미디어 위젯 쪽)을 보여 준다"는 방송. 순정 앱·SplitScreen 이 이것을 보고 미디어 팝업을 띄우지 않거나 닫는다. */
    static Intent homePageZero() {
        return new Intent("com.android.launcher3.PAGE_CHANGED").putExtra("com.android.launcher3.current_page", 0);
    }

    static final String USB_MUSIC_PACKAGE = "com.daudio.av.app.usbmusic";
    static final String AA_PACKAGE = "com.google.android.projection.sink";
    static final String CARPLAY_PACKAGE = "com.daudio.app.dipo";
    static final String SPLITSCREEN_PACKAGE = "com.mobis.splitscreen.right";

    /**
     * 순정 USB 음악 서비스는 홈 0쪽 방송(PAGE_CHANGED page 0)을 받아야 자기 곡 팝업을 지운다
     * (실차 12-06 로그 "cancelosdview true" · "Clearing OSD receving luncher page 0 without AV widget").
     * setSplitOsd(false) 만으로는 곡을 고른 뒤 팝업이 잠깐 남았다(test152) → USB 앱에만 직접 보낸다.
     */
    static void sendUsbOsdCancel(Context context) {
        context.getApplicationContext().sendBroadcast(homePageZero().setPackage(USB_MUSIC_PACKAGE));
    }

    /**
     * 1.0.160: Android Auto(GalReceiverService)·CarPlay(DipoService)·순정 분할(SplitScreen)은
     * BT용 ACTION_SPLITSCREEN_CONTROL 이 아니라 홈 0쪽 방송(PAGE_CHANGED page 0)을 받아야 오른쪽 곡 팝업을 닫는다
     * (실차 broadcasts_full.txt·2-blackbox.txt 확인). 라디오 등 다른 10여 개 앱을 깨우지 않게 대상 패키지에만 보낸다.
     */
    static void sendProjectionOsdCancel(Context context, String source) {
        Context app = context.getApplicationContext();
        if (!"carplay".equals(source)) {
            app.sendBroadcast(homePageZero().setPackage(AA_PACKAGE));
        }
        if (!"aa".equals(source)) {
            app.sendBroadcast(homePageZero().setPackage(CARPLAY_PACKAGE));
        }
        app.sendBroadcast(homePageZero().setPackage(SPLITSCREEN_PACKAGE));
    }

    /** 멜론·지니 OSD 수신자 두 곳에만 직접 홈 0쪽 방송을 보낸다(HomeSettingReceiver 75ms 지연 우회). */
    static void sendStreamOsdCancel(Context context) {
        Context app = context.getApplicationContext();
        cancelStreamOsdNow(app);
        app.sendBroadcast(homePageZero().setPackage(SPLITSCREEN_PACKAGE));
        if (!streamJumpBusy) {
            app.sendBroadcast(homePageZero().setPackage("com.daudio.app.musicstreaming"));
        }
    }

    /** 비동기 스레드에서 라디오·블루투스·스트리밍·프로젝션 팝업을 즉시 닫는다. */
    static void cancelMediaOsdAsync(Context context) {
        cancelMediaOsdAsync(context, "");
    }

    static void cancelMediaOsdAsync(Context context, final String source) {
        final Context app = context.getApplicationContext();
        final String resolved = (source == null || source.isEmpty()) ? StockMedia.modeOwner() : source;
        final boolean stream = StockMedia.isStreaming(resolved);
        final boolean usb = "usb".equals(resolved);
        final boolean projection = StockMedia.isProjection(resolved);
        if (usb && !usbSplitInitTried) initUsbPopupGuard(app);
        Runnable check = new Runnable() {
            @Override public void run() {
                boolean inCall = PopupGuardService.isCallActiveLive(app);
                boolean radioShowing = false;
                boolean mediaShowing = false;
                Object mgr = splitScreenManager(app);
                boolean canInspectOsd = mgr != null && isOsdShowingMethod != null;
                if (canInspectOsd) {
                    try {
                        radioShowing = Boolean.TRUE.equals(isOsdShowingMethod.invoke(mgr, OSD_TYPE_RADIO));
                        mediaShowing = Boolean.TRUE.equals(isOsdShowingMethod.invoke(mgr, OSD_TYPE_MEDIA));
                    } catch (Exception ignored) { }
                }
                // 통화 중에는 전화 팝업을 건드리지 않는 앱 전용 바인더 취소(라디오·USB·스트리밍)만 수행하고 광역 방송(PAGE_CHANGED/SPLIT_CONTROL)은 생략.
                // 또한 SplitScreenManager 로 확인 가능한 경우 실제 미디어/라디오 OSD 가 떠 있을 때만 호출해 순정 전화 OSD 와의 간섭을 완전히 없앤다(1.0.82).
                if (inCall) {
                    if (mediaShowing || !canInspectOsd) {
                        if (stream) cancelStreamOsdNow(app);
                        if (usb) cancelUsbOsdNow(app);
                    }
                    if (radioShowing || !canInspectOsd) {
                        cancelRadioOsdNow(app);
                    }
                    return;
                }
                // 자연의 소리는 먼저 보고 바로 닫는다(다른 확인 2~3번 뒤에 닫으면 팝업이 잠깐 보였다, 실차 2026-11-25).
                if (natureOsdShowing(mgr)) {
                    app.sendBroadcast(homePageZero());
                    Log.i(TAG, "nature OSD showing -> home page 0");
                    return;
                }
                // 1.0.82: SplitScreenManager 로 OSD 종류 확인이 가능할 때는 실제 미디어/라디오 OSD 가 뜬 경우에만 취소 방송을 보낸다.
                // (전화·공조 등 비미디어 OSD 로 onOsdShow 가 불렸을 때 PAGE_CHANGED(page=0)가 나가지 않도록 보호)
                if (stream && (mediaShowing || !canInspectOsd)) {
                    sendStreamOsdCancel(app);
                }
                if (usb && (mediaShowing || !canInspectOsd)) {
                    cancelUsbOsdNow(app);
                    sendUsbOsdCancel(app);
                }
                if (projection && (mediaShowing || !canInspectOsd)
                        && (CallPopupHost.osdGuardMask() & CallPopupHost.OSD_PROJECTION) == 0) {
                    sendProjectionOsdCancel(app, resolved);
                }
                if (radioShowing || !canInspectOsd) {
                    // setRadioRightNotification(false)는 라디오 뷰 전용이라 다른 OSD(공조·전화 등)에는 영향이 없다.
                    cancelRadioOsdNow(app);
                    if (radioShowing) {
                        Log.i(TAG, "radio OSD showing -> setRadioRightNotification(false)");
                    }
                }
                if (mediaShowing) {
                    if (!stream && !projection) {
                        app.sendBroadcast(new Intent(SPLIT_CONTROL_ACTION).putExtra(EXTRA_CANCEL_OSD, true));
                        sendStreamOsdCancel(app);
                    }
                }
                if (radioShowing || (mediaShowing && !stream && !projection)) {
                    // 순정 SplitScreen 은 홈 0쪽 방송을 받으면 떠 있는 미디어 팝업을 닫는다("current page == 0 -> SS OSD canceled",
                    // RightScreenHome, 2026-11-24 실차: 자연의 소리 팝업이 이것으로 닫힘). 자연의 소리는 다른 닫기 신호를 받지 않는다.
                    app.sendBroadcast(homePageZero());
                    Log.i(TAG, "media OSD showing (radio=" + radioShowing + ") -> home page 0");
                }
            }
        };
        osdWorker().post(check);
        // onOsdShow 가 '보이는 중' 표시보다 먼저 올 수 있어 잠시 뒤 한 번 더 본다.
        osdWorker().postDelayed(new Runnable() {
            @Override public void run() {
                Object mgr = splitScreenManager(app);
                boolean canInspectOsd = mgr != null && isOsdShowingMethod != null;
                boolean mediaShowing = false;
                boolean radioShowing = false;
                if (canInspectOsd) {
                    try {
                        mediaShowing = Boolean.TRUE.equals(isOsdShowingMethod.invoke(mgr, OSD_TYPE_MEDIA));
                        radioShowing = Boolean.TRUE.equals(isOsdShowingMethod.invoke(mgr, OSD_TYPE_RADIO));
                    } catch (Exception ignored) { }
                }
                if (PopupGuardService.isCallActiveLive(app)) {
                    if (mediaShowing) {
                        if (stream) cancelStreamOsdNow(app);
                        if (usb) cancelUsbOsdNow(app);
                    }
                    if (radioShowing) cancelRadioOsdNow(app);
                    return;
                }
                if (natureOsdShowing(mgr)) {
                    app.sendBroadcast(homePageZero());
                    Log.i(TAG, "nature OSD showing (recheck) -> home page 0");
                } else if (radioShowing) {
                    cancelRadioOsdNow(app);
                    app.sendBroadcast(homePageZero());
                } else if (mediaShowing) {
                    if (stream) {
                        sendStreamOsdCancel(app);
                    } else if (usb) {
                        cancelUsbOsdNow(app);
                        sendUsbOsdCancel(app);
                    } else if (projection) {
                        if ((CallPopupHost.osdGuardMask() & CallPopupHost.OSD_PROJECTION) == 0) {
                            sendProjectionOsdCancel(app, resolved);
                        }
                    } else {
                        app.sendBroadcast(new Intent(SPLIT_CONTROL_ACTION).putExtra(EXTRA_CANCEL_OSD, true));
                        sendStreamOsdCancel(app);
                    }
                }
            }
        }, 120);
    }

    private static boolean natureOsdShowing(Object mgr) {
        try {
            return mgr != null && isOsdShowingMethod != null
                && Boolean.TRUE.equals(isOsdShowingMethod.invoke(mgr, OSD_TYPE_NATURESOUND));
        } catch (Exception ignored) {
            return false;
        }
    }

    // 음원별로 필요한 취소만 보낸다(test88, 실차 로그: 곡 바뀜 한 번에 라디오 취소 ~70번·PAGE_CHANGED 순서 방송 10번이
    // 블루투스 곡에도 나가 순정 앱들이 매번 처리했다). 블루투스·USB·프로젝션 팝업은 분할 취소 방송으로 닫히고
    // (test31~33 실차 0.00~0.04초), 라디오는 SplitRadioManager, 자연의 소리·라디오는 홈 0쪽 방송이 필요하다. 모르면 다 보낸다.
    // 멜론·지니(test98): 순정 분할 SplitScreenViewMusicStreaming(SSMusicStreaming)은 분할 취소 방송을 받지 않고(그 방송은
    // SplitScreenViewBTAudio 만 받음, RightScreenHome 덤프) 홈 0쪽 방송에만 팝업을 닫는다(실차 로그 "current page == 0 ->
    // SS OSD canceled", 순정 멜론 서비스도 같은 방송에 clearSplitOsd). 그래서 홈 0쪽만, 처음엔 0.2초·0.6초 뒤엔 0.6초마다.
    // CANCEL_USB(test136): USB 음악 팝업은 분할 취소 방송이 아니라 SplitMediaManager.setSplitOsd(false) + USB 앱 직접 PAGE_CHANGED(0)로 닫힌다.
    // CANCEL_PROJECTION(1.0.160): Android Auto·CarPlay 곡 팝업은 BT용 ACTION_SPLITSCREEN_CONTROL 을 받지 않으므로
    // 대상 프로젝션 앱과 SplitScreen 패키지에만 직접 홈 0쪽 방송(PAGE_CHANGED page 0)을 보낸다.
    static final int CANCEL_MEDIA = 1, CANCEL_RADIO = 2, CANCEL_NATURE = 4, CANCEL_STREAM = 8, CANCEL_USB = 16,
        CANCEL_PROJECTION = 32, CANCEL_ALL = 63;
    /** 처음 0.6초는 35ms, 그 뒤는 90ms(팝업이 늦게 떠도 0.25초 안에 닫힘). */
    private static final long CANCEL_FAST_MS = 600, CANCEL_SLOW_EVERY_MS = 90;
    private static int cancelMask;        // osd 워커 스레드에서만
    private static String cancelProjSource = ""; // osd 워커 스레드에서만 ("aa", "carplay", 또는 둘 다 "")
    private static long cancelStartedAt;  // osd 워커 스레드에서만
    private static boolean cancelForceNow;   // 재요청 시 즉시 0ms 발사

    static int cancelMaskFor(String source) {
        if (source == null || source.isEmpty()) return CANCEL_ALL;
        if ("dmb".equals(source) || "usbvideo".equals(source)) return 0;
        if ("melon".equals(source) || "genie".equals(source)) return CANCEL_STREAM;
        if ("usb".equals(source)) return CANCEL_MEDIA | CANCEL_USB;
        if ("carplay".equals(source) || "aa".equals(source)) return CANCEL_MEDIA | CANCEL_PROJECTION;
        if ("bt".equals(source)) return CANCEL_MEDIA;
        if ("fm".equals(source) || "am".equals(source) || "radio".equals(source)) return CANCEL_RADIO;
        if ("nature".equals(source)) return CANCEL_NATURE;
        return CANCEL_ALL;
    }

    /** Closes the stock BT/radio popup: sends BT cancel broadcast and SplitRadioManager.setRadioRightNotification(false). */
    static void cancelStockPopup(Context context) {
        cancelStockPopup(context, "");
    }

    /** 통화·발신 시작 시 진행 중인 미디어 팝업 취소 버스트를 즉시 멈춘다(순정 통화 팝업 보호). */
    static void stopPopupCancel() {
        final Handler worker = osdWorker();
        worker.post(new Runnable() {
            @Override public void run() {
                cancelUntil = 0;
                cancelMask = 0;
                cancelProjSource = "";
                cancelling = false;
                cancelForceNow = false;
            }
        });
    }

    /**
     * 1.0.104: HMG K8 분할 모듈(1.0.57~)이 그 팝업을 순정 앱 안에서 아예 안 띄우면(CallPopupHost.osdGuardMask)
     * 뜬 뒤 닫는 취소 방송·바인더 호출을 보내지 않는다(순정 부하·깜빡임 없음). 자연의 소리 등 모듈이 안 막는 것은 그대로.
     */
    static int withoutGuarded(int mask, String source) {
        int g = CallPopupHost.osdGuardMask();
        if (g == 0 || mask == 0) return mask;
        boolean stream = (g & CallPopupHost.OSD_STREAM) != 0, usb = (g & CallPopupHost.OSD_USB) != 0,
            bt = (g & CallPopupHost.OSD_BT) != 0, radio = (g & CallPopupHost.OSD_RADIO) != 0,
            projection = (g & CallPopupHost.OSD_PROJECTION) != 0;
        if (stream) mask &= ~CANCEL_STREAM;
        if (radio) mask &= ~CANCEL_RADIO;
        if (usb) mask &= ~CANCEL_USB;
        if (projection) mask &= ~CANCEL_PROJECTION;
        // CANCEL_MEDIA(블루투스 취소 방송)는 USB·블루투스·폰 프로젝션 공용: 지금 음원이 막혀 있을 때만 뺀다.
        boolean mediaCovered = "usb".equals(source) ? usb
            : "bt".equals(source) ? bt
            : "carplay".equals(source) || "aa".equals(source) ? projection
            : (source == null || source.isEmpty()) && usb && bt && projection;
        if (mediaCovered) mask &= ~CANCEL_MEDIA;
        return mask;
    }

    /** 음원을 알면 그 음원 팝업에 필요한 취소만 보낸다. 겹친 요청은 하나의 창으로 합치고 음원은 합집합. */
    static void cancelStockPopup(Context context, String source) {
        if (PopupGuardService.isCallActive(context)) return;
        final Context app = context.getApplicationContext();
        final String reqSource = source == null ? "" : source;
        final int mask = withoutGuarded(cancelMaskFor(reqSource), reqSource);
        if (mask == 0) return;
        if ((mask & CANCEL_RADIO) != 0 && !radioSplitInitTried) initRadioPopupGuard(app);
        if ((mask & CANCEL_STREAM) != 0 && !streamSplitInitTried) initStreamPopupGuard(app);
        if ((mask & CANCEL_USB) != 0 && !usbSplitInitTried) initUsbPopupGuard(app);
        final Handler worker = osdWorker();
        worker.post(new Runnable() {
            @Override public void run() {
                if (PopupGuardService.isCallActiveLive(app)) {
                    cancelUntil = 0;
                    cancelMask = 0;
                    cancelProjSource = "";
                    cancelling = false;
                    cancelForceNow = false;
                    return;
                }
                long nowReq = SystemClock.uptimeMillis();
                cancelUntil = Math.max(cancelUntil, nowReq + CANCEL_WINDOW_MS);
                if ((mask & CANCEL_PROJECTION) != 0) {
                    if ((cancelMask & CANCEL_PROJECTION) == 0) {
                        cancelProjSource = StockMedia.isProjection(reqSource) ? reqSource : "";
                    } else if (!cancelProjSource.isEmpty() && !cancelProjSource.equals(reqSource)) {
                        cancelProjSource = "";
                    }
                }
                cancelMask |= mask;
                // 새 곡 방송이 0.8초 뒤 도착해도 느린 주기(600ms)에 갇히지 않게 즉시 고속 버스트로 되돌린다.
                cancelStartedAt = nowReq;
                cancelForceNow = true;
                if ((mask & CANCEL_STREAM) != 0) sendStreamOsdCancel(app);
                if ((mask & CANCEL_USB) != 0) {
                    cancelUsbOsdNow(app);
                    sendUsbOsdCancel(app);
                }
                if ((mask & CANCEL_PROJECTION) != 0) {
                    sendProjectionOsdCancel(app, StockMedia.isProjection(reqSource) ? reqSource : "");
                }
                if (cancelling) return;
                cancelling = true;
                worker.post(new Runnable() {
                    private long lastPageZero, lastStreamZero, lastUsbZero, lastProjZero;
                    @Override public void run() {
                        if (PopupGuardService.isCallActiveLive(app)) {
                            cancelUntil = 0;
                            cancelMask = 0;
                            cancelProjSource = "";
                            cancelling = false;
                            return;
                        }
                        int m = cancelMask;
                        long now = SystemClock.uptimeMillis();
                        boolean forced = cancelForceNow;
                        cancelForceNow = false;
                        if ((m & CANCEL_MEDIA) != 0) {
                            app.sendBroadcast(new Intent(SPLIT_CONTROL_ACTION).putExtra(EXTRA_CANCEL_OSD, true));
                        }
                        if ((m & CANCEL_RADIO) != 0) cancelRadioOsdNow(app);
                        if ((m & CANCEL_USB) != 0) {
                            cancelUsbOsdNow(app);
                            long uGap = now - cancelStartedAt < 1200 ? 40 : 150;
                            if (forced || now - lastUsbZero >= uGap) {
                                lastUsbZero = now;
                                sendUsbOsdCancel(app);
                            }
                        }
                        if ((m & CANCEL_PROJECTION) != 0) {
                            long pGap = now - cancelStartedAt < 1200 ? 60 : 180;
                            if (forced || now - lastProjZero >= pGap) {
                                lastProjZero = now;
                                sendProjectionOsdCancel(app, cancelProjSource);
                            }
                        }
                        if ((m & CANCEL_STREAM) != 0) {
                            cancelStreamOsdNow(app);
                            long sGap = now - cancelStartedAt < 1200 ? 40 : 150;
                            if (forced || now - lastStreamZero >= sGap) {
                                lastStreamZero = now;
                                app.sendBroadcast(homePageZero().setPackage(SPLITSCREEN_PACKAGE));
                                if (!streamJumpBusy) {
                                    app.sendBroadcast(homePageZero().setPackage("com.daudio.app.musicstreaming"));
                                }
                            }
                        }
                        // 자연의 소리·라디오 팝업은 홈 0쪽 방송으로만 닫힌다. 팝업 알림이 안 올 때도 있어(2026-11-24 실차)
                        // 창이 열린 동안 0.25초마다 보내 팝업이 0.25초 넘게 남지 않게 한다.
                        // 1.0.157: 새 요청이 와도 0.25초보다 자주 보내지 않는다. 받는 순정 앱이 10개가 넘는다(이슈 #21).
                        if ((m & (CANCEL_RADIO | CANCEL_NATURE)) != 0 && now - lastPageZero >= 250) {
                            lastPageZero = now;
                            app.sendBroadcast(homePageZero());
                        }
                        if (now < cancelUntil) {
                            worker.postDelayed(this, now - cancelStartedAt < CANCEL_FAST_MS ? CANCEL_EVERY_MS : CANCEL_SLOW_EVERY_MS);
                        } else {
                            cancelling = false;
                            cancelMask = 0;
                            cancelProjSource = "";
                        }
                    }
                });
            }
        });
    }
}
