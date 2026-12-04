package io.github.k8home.helper;

import android.os.SystemClock;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;

/**
 * 에뮬레이터 시험용(tools/helper_exsl_emu.py). 차 묶음에는 들어가지 않는다(build_nemesis 는 helper/src 만 컴파일).
 *
 * 도우미의 ExSL 워처를 차와 같은 권한으로 띄우고, 테마의 navistate 조회처럼 0.35초마다 상태를 읽어 바뀔 때 찍는다.
 *   old-system : root 에서 uid·gid 1000(보조 그룹 없음)으로만 내려간다 = 예전 NEMESIS uid=system 서비스의 부팅 상태
 *   launch(기본): 실제 도우미와 같은 HelperLaunch.dropRootIfNeeded (svc/keys.sh 로 띄운다)
 */
public final class ExslAccessProbe {
    private static final long T0 = SystemClock.elapsedRealtime();

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : "launch";
        long runMs = args.length > 1 ? Long.parseLong(args[1]) : 16000;
        if ("old-system".equals(mode)) {
            HelperLaunch.setId("setGid", HelperLaunch.AID_SYSTEM);
            HelperLaunch.setId("setUid", HelperLaunch.AID_SYSTEM);
        } else {
            HelperLaunch.dropRootIfNeeded(ExslAccessProbe.class.getName(), args);
        }
        out("mode " + mode + " pid " + android.os.Process.myPid() + " stage " + System.getenv(HelperLaunch.ENV_STAGE)
            + " ANDROID_DATA " + System.getenv("ANDROID_DATA"));
        out("creds " + HelperLaunch.describeCreds());
        out("threads " + threadUids());
        KeyHelper.loadExslSeenMark();
        KeyHelper.ensureExslWatcher();
        out("ready");
        long end = SystemClock.elapsedRealtime() + runMs;
        String last = "";
        while (SystemClock.elapsedRealtime() < end) {
            KeyHelper.ensureExslWatcher();   // 테마처럼 계속 묻는다(유휴 정지·멈춤 감시·못 읽음 판정 기준)
            String s = KeyHelper.readNaviState(false);
            if (!s.equals(last)) {
                out("state " + s);
                last = s;
            }
            Thread.sleep(350);
        }
        out("result lines=" + KeyHelper.exslLinesSeen() + " blind=" + KeyHelper.exslBlindNow());
        System.exit(0);
    }

    /** 스레드별 유효 uid: "root 3 / all 12" (다시 실행했으면 root 0). */
    static String threadUids() {
        String[] tids = new File("/proc/self/task").list();
        if (tids == null) return "?";
        int root = 0, all = 0;
        for (String tid : tids) {
            try {
                BufferedReader r = new BufferedReader(new FileReader("/proc/self/task/" + tid + "/status"));
                try {
                    for (String line; (line = r.readLine()) != null; ) {
                        if (line.startsWith("Uid:")) {
                            all++;
                            if ("0".equals(HelperLaunch.field(line, 2))) root++;
                            break;
                        }
                    }
                } finally {
                    r.close();
                }
            } catch (Exception ignored) {
            }
        }
        return "root " + root + " / all " + all;
    }

    static void out(String msg) {
        System.out.println(String.format("%6.2f %s", (SystemClock.elapsedRealtime() - T0) / 1000.0, msg));
        System.out.flush();
    }
}
