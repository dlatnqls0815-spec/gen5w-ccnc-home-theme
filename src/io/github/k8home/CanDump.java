package io.github.k8home;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;

/**
 * 1.0.196(사용자 2026-12-28): 다른 차와 비교할 CAN 기록(진단 로그의 4-can.txt).
 *
 * 진단 로그 저장을 누를 때만 한 번 돈다. 평소에는 아무 일도 하지 않는다.
 *  - once: 순정 tm_hscan_service.getOneTimeServiceData()(순정이 받아 둔 마지막 값 복사)를 처음과 끝에 두 번.
 *  - live: 순정 @hscan_mux 를 몇 초 듣고 메시지마다 횟수·처음·끝 값과 그동안 바뀐 비트.
 * 둘 다 읽기만 한다(출력 스트림을 열지 않고, 차에 요청을 보내는 메서드도 부르지 않는다).
 *
 * 개인정보: 누적 주행거리·스마트키·인증 메시지는 번호로, 자리를 모르는 누적 주행거리는 지금 값과 견줘서, 차대번호는
 * 글자 모양으로 찾아 "xx" 로 가린다. 번호 뜻은 순정 com.infobank 의 차종별 Can*Message 표(tools/can_compare.py 참고).
 */
final class CanDump {
    private static final String TAG = "K8Diag";
    static final long LIVE_MS = 6000;
    private static final int RECORD = 10, MAX_ONCE = 16 * 1024;
    private static final int ODO_OLD = 0x5b0;   // 이전 세대 CLU12, 4바이트
    /** CLU_12·CLU_11(누적 주행거리 후보), SMK_01·02(스마트키), IAU_13·16·26(본인 인증) */
    private static final int[] PRIVATE_IDS = {0x479, 0x478, 0x4e5, 0x444, 0x4e3, 0x434, 0x0d2};

    private CanDump() {}

    /** 배경 스레드에서만. 약 {@link #LIVE_MS} 걸린다. */
    static String collect() {
        StringBuilder out = new StringBuilder(48 * 1024);
        out.append("K8 ccNC CAN 1\n읽기 전용. xx = 가린 값(누적 주행거리·차대번호·열쇠).\n");
        Object service = null;
        Method once = null;
        double odo = -1;
        try {
            IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, "tm_hscan_service");
            if (binder != null) {
                String name = "com.hkmc.telematics.hscan.tm_interface.ITM_HSCANService";
                Class<?> api = Class.forName(name);
                service = Class.forName(name + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, binder);
                once = api.getMethod("getOneTimeServiceData");
                try { odo = ((Number) api.getMethod("getOdometer", byte.class).invoke(service, (byte) 0)).doubleValue(); }
                catch (Exception ignored) { }
            }
        } catch (Exception e) {
            out.append("service=").append(e.getClass().getSimpleName()).append('\n');
        }
        out.append("odoKnown=").append(odo > 0).append('\n');
        byte[] first = read(service, once);
        appendOnce(out, "once", first, null, odo);
        Live live = new Live();
        String state = listen(live, LIVE_MS);
        appendOnce(out, "once-later", read(service, once), first, odo);
        live.append(out, state, odo, first == null ? 0 : first.length % RECORD == 0 ? first.length / RECORD : -1);
        return out.toString();
    }

    private static byte[] read(Object service, Method once) {
        if (service == null || once == null) return null;
        try { return (byte[]) once.invoke(service); }
        catch (Exception e) { Log.w(TAG, "once failed: " + e.getClass().getSimpleName()); return null; }
    }

    private static String listen(Live live, long ms) {
        long began = SystemClock.elapsedRealtime(), end = began + ms;
        LocalSocket s = new LocalSocket();
        try {
            s.connect(new LocalSocketAddress("hscan_mux", LocalSocketAddress.Namespace.ABSTRACT));
            s.setSoTimeout(500);
            InputStream in = s.getInputStream();
            byte[] buf = new byte[4096];
            while (SystemClock.elapsedRealtime() < end) {
                int n;
                try { n = in.read(buf); }
                catch (IOException e) {
                    String msg = String.valueOf(e.getMessage());
                    if (msg.contains("Try again") || msg.contains("timed out") || msg.contains("EAGAIN")) continue;
                    throw e;
                }
                if (n <= 0) return "closed ms=" + (SystemClock.elapsedRealtime() - began);
                live.feed(buf, n);
            }
            return "ok ms=" + (SystemClock.elapsedRealtime() - began);
        } catch (IOException e) {
            return "unavailable";
        } finally {
            try { s.close(); } catch (IOException ignored) { }
        }
    }

    /** 순정 묶음. CAN-FD 차는 [번호 2][데이터 8] 레코드, 이전 세대는 길이가 제각각이라 통째로 쓴다. before 가 있으면 바뀐 것만. */
    static void appendOnce(StringBuilder out, String title, byte[] all, byte[] before, double odo) {
        out.append("\n[").append(title).append("] bytes=").append(all == null ? -1 : all.length);
        if (all == null || all.length == 0) { out.append('\n'); return; }
        int len = Math.min(all.length, MAX_ONCE);
        boolean[] hide = hidden(all, len, odo);
        if (all.length % RECORD != 0) {
            out.append(" format=raw\n");
            if (before != null && java.util.Arrays.equals(all, before)) { out.append("same\n"); return; }
            hex(out, all, 0, len, hide);
            out.append('\n');
            return;
        }
        out.append(" format=10 count=").append(all.length / RECORD).append('\n');
        for (int i = 0; i + RECORD <= len; i += RECORD) {
            if (before != null && before.length == all.length && same(all, before, i, RECORD)) continue;
            int id = (all[i] & 0xff) << 8 | all[i + 1] & 0xff;
            for (int p : PRIVATE_IDS) if (id == p) java.util.Arrays.fill(hide, i + 2, i + RECORD, true);
            hide[i] = hide[i + 1] = false;
            hex(out, all, i, 2, hide);
            out.append(' ');
            hex(out, all, i + 2, 8, hide);
            out.append('\n');
        }
    }

    private static boolean same(byte[] a, byte[] b, int at, int count) {
        for (int i = at; i < at + count; i++) if (a[i] != b[i]) return false;
        return true;
    }

    /** 가릴 자리: 누적 주행거리와 같은 값(km·0.1km, 3바이트, 앞뒤 순서 둘 다), 이전 세대 CLU12, 차대번호처럼 이어진 글자. */
    static boolean[] hidden(byte[] b, int len, double odo) {
        boolean[] hide = new boolean[len];
        for (int i = 0; i + 3 <= len; i++) {
            int le = b[i] & 0xff | (b[i + 1] & 0xff) << 8 | (b[i + 2] & 0xff) << 16;
            int be = (b[i] & 0xff) << 16 | (b[i + 1] & 0xff) << 8 | b[i + 2] & 0xff;
            if (isOdo(le, odo) || isOdo(be, odo)) java.util.Arrays.fill(hide, i, i + 3, true);
        }
        for (int i = 0; i + 6 <= len; i++) {
            if (((b[i] & 0xff) << 8 | b[i + 1] & 0xff) != ODO_OLD) continue;
            if (len % RECORD == 0 && i % RECORD != 0) continue;
            java.util.Arrays.fill(hide, i + 2, i + 6, true);
        }
        for (int i = 0; i < len; ) {
            int j = i, letters = 0;
            while (j < len && vinChar(b[j])) { if (b[j] > '9') letters++; j++; }
            if (j - i >= 6 && letters > 0) java.util.Arrays.fill(hide, i, j, true);
            i = j + 1;
        }
        return hide;
    }

    private static boolean isOdo(int v, double odo) {
        // 너무 작은 값은 우연히 같은 자리가 많다. 갓 출고한 차(410km 아래)는 번호로만 가린다.
        return v >= 4096 && odo > 0 && (Math.abs(v - odo) <= 3 || Math.abs(v - odo * 10) <= 30);
    }

    private static boolean vinChar(byte c) { return c >= '0' && c <= '9' || c >= 'A' && c <= 'Z'; }

    /** 진단 로그에 이전부터 남기던 짧은 묶음도 같은 규칙으로 가린다. */
    static String hexMasked(byte[] all) {
        StringBuilder sb = new StringBuilder(all.length * 2);
        hex(sb, all, 0, all.length, hidden(all, all.length, -1));
        return sb.toString();
    }

    private static void hex(StringBuilder out, byte[] b, int at, int count, boolean[] hide) {
        for (int i = at; i < at + count; i++) {
            if (hide != null && hide[i]) { out.append("xx"); continue; }
            int v = b[i] & 0xff;
            out.append(Character.forDigit(v >> 4, 16)).append(Character.forDigit(v & 15, 16));
        }
    }

    /** @hscan_mux 264바이트 프레임(StockBody.HscanLampParser 와 같은 형식)을 메시지별로 모은다. */
    static final class Live {
        private static final int FRAME = 264, HEAD = 11, REC = 11, MAX_RECS = 22, MAX_FN = 0x400, SAMPLE = 3072;
        private final byte[] acc = new byte[8192];
        private int accLen, frames;
        private long total;
        private final int[] seen = new int[MAX_FN], size = new int[MAX_FN];
        private final byte[][] first = new byte[MAX_FN][], last = new byte[MAX_FN][], flip = new byte[MAX_FN][];
        private final byte[] sample = new byte[SAMPLE];   // 형식을 모르는 차는 앞부분을 그대로 남겨 PC 에서 푼다
        private int sampleLen;

        void feed(byte[] buf, int n) {
            total += n;
            int keep = Math.min(n, SAMPLE - sampleLen);
            if (keep > 0) { System.arraycopy(buf, 0, sample, sampleLen, keep); sampleLen += keep; }
            if (accLen + n > acc.length) accLen = 0;
            System.arraycopy(buf, 0, acc, accLen, n);
            accLen += n;
            int pos = 0;
            while (accLen - pos >= FRAME) {
                if ((acc[pos] & 0xff) != 0xff || acc[pos + 1] != 0x0b || (acc[pos + 2] & 0xff) != 0x8e || acc[pos + 3] != 0x01
                        || (acc[pos + 4] & 0xff) != 0x8b || (acc[pos + 5] & 0xff) != 0xc7) { pos++; continue; }
                int count = Math.min(acc[pos + 9] & 0xff, MAX_RECS);
                for (int r = 0, off = pos + HEAD; r < count; r++, off += REC) {
                    add((acc[off] & 0xff) << 8 | acc[off + 1] & 0xff, acc[off + 2] & 0xff, off + 3);
                }
                frames++;
                pos += FRAME;
            }
            if (pos > 0) { System.arraycopy(acc, pos, acc, 0, accLen - pos); accLen -= pos; }
        }

        private void add(int fn, int dlc, int at) {
            if (fn >= MAX_FN || dlc <= 0 || dlc > 8) return;
            if (seen[fn]++ == 0) {
                size[fn] = dlc;
                first[fn] = java.util.Arrays.copyOfRange(acc, at, at + 8);
                last[fn] = first[fn].clone();
                flip[fn] = new byte[8];
                return;
            }
            for (int i = 0; i < 8; i++) {
                flip[fn][i] |= last[fn][i] ^ acc[at + i];
                last[fn][i] = acc[at + i];
            }
        }

        /** count = 순정 묶음의 레코드 수(차종별 번호표가 다르다). -1 = 이전 세대, 0 = 모름. */
        void append(StringBuilder out, String state, double odo, int count) {
            out.append("\n[live] ").append(state).append(" bytes=").append(total).append(" frames=").append(frames).append('\n');
            if (frames == 0) {
                if (sampleLen == 0) return;
                out.append("raw ");
                hex(out, sample, 0, sampleLen, hidden(sample, sampleLen, odo));
                out.append('\n');
                return;
            }
            int[] secret = secretFns(count);
            for (int fn = 0; fn < MAX_FN; fn++) {
                if (seen[fn] == 0) continue;
                int n = size[fn];
                boolean[] a = hidden(first[fn], n, odo), b = hidden(last[fn], n, odo);
                boolean all = false;
                for (int s : secret) all |= s == fn;
                for (int i = 0; i < n; i++) a[i] = all || a[i] || b[i];
                out.append(Character.forDigit(fn >> 8, 16)).append(Character.forDigit(fn >> 4 & 15, 16))
                    .append(Character.forDigit(fn & 15, 16)).append(' ').append(seen[fn]).append(' ');
                hex(out, first[fn], 0, n, a);
                out.append(' ');
                hex(out, last[fn], 0, n, a);
                out.append(' ');
                hex(out, flip[fn], 0, n, a);
                out.append('\n');
            }
        }

        private static int[] secretFns(int count) {
            switch (count) {
                case 211: return new int[] {0x32};                        // 휘발유·디젤·LPG
                case 268: return new int[] {0x4d};                        // 하이브리드
                case 303: return new int[] {0x61};                        // 플러그인 하이브리드
                case 307: return new int[] {0x69, 0x129, 0x12a, 0x12b};   // 전기차
                default: return new int[] {0x25, 0x32, 0x38, 0x4d, 0x61, 0x69, 0x9d, 0x9e, 0xb0, 0xb1, 0x129, 0x12a, 0x12b};
            }
        }
    }
}
