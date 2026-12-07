package io.github.k8home.helper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileReader;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 도우미 시작 때 권한 정리: root 로 시작하면 gid=log(1007)·uid=system(1000) 으로 내려가 같은 프로그램을 다시 실행한다.
 *
 * <p>왜(2026-12-04 원인 확정): Android 4.4 커널 로거는 log 그룹도 CAP_SYSLOG 도 없는 프로세스에게 자기 uid 가 쓴 줄만
 * 보여 준다. 경로 선택·좌표 찍기·내비 하위 화면은 순정 내비(com.mnsoft.navi, uid u0_a19)의 ExSL 줄로 아는데,
 * NEMESIS 가 부팅 때 uid=system 서비스로 띄운 도우미는 uid/gid 1000 에 보조 그룹이 없어 ExSL 을 한 줄도 못 받았다.
 * 실차 2026-12-03: 재부팅 뒤 14:51 "unknown", 16:51~17:04 "map" 고정(내비는 그동안 1초마다 ExSL 을 찍음).
 * adb 로 설치하면 NEMESIS 가 adb 셸의 보조 그룹(log 포함)을 물려준 채 띄워 그때만 됐다(14:56·15:07·17:08 정상) —
 * 그래서 설치 직후 시험은 늘 통과하고 다음 시동부터 다시 안 됐다. 에뮬레이터(4.4)에서 같은 프로세스가
 * uid 1000·gid 1000·그룹 없음이면 다른 uid 의 ExSL 0줄, gid 1007 이면 보임으로 재현했다.
 * (uid=system 인 마이드라이브·이지억세스 모듈은 system uid 가 쓰는 SystemService 로그만 읽어 문제가 없었고,
 * uid=root 인 앰비언트 중계는 부팅 뒤에도 다른 uid 로그를 읽었다.)
 *
 * <p>어떻게: NEMESIS 서비스를 uid=root 로 등록하고(svc/keys.sh), 여기서 곧바로 내려간다. 4.4 에는 보조 그룹을
 * 붙이는 API 가 없어(setgroups 는 Zygote 전용) 주 gid 를 log 로 둔다. uid 는 그대로 system 이라 도우미가 여는
 * 파일(모두 uid 1000 소유)·바인더 권한은 예전과 같고, 새로 만드는 파일의 그룹만 log 가 된다.
 * 4.4 bionic 의 setuid 는 부른 스레드만 바꾸므로(바인더·GC 스레드는 root 로 남음) 내려간 뒤 execve 로 자신을 다시
 * 실행해 모든 스레드를 uid 1000 으로 만든다. 다시 실행을 못 하면 이 프로세스로 계속한다(메인 스레드와 그 뒤에 만든
 * 스레드·자식 프로세스는 이미 uid 1000·gid 1007).
 */
final class HelperLaunch {
    static final int AID_ROOT = 0, AID_SYSTEM = 1000, AID_LOG = 1007, AID_MEDIA_RW = 1023;
    static final int CAP_SYSLOG = 34;
    /** keys.sh 가 넘기는 uid system 용 dalvik-cache 폴더(다시 실행할 때 ANDROID_DATA). */
    static final String ENV_DATA = "K8_HELPER_DATA";
    /** 다시 실행한 쪽 표시: 여기서도 root 면 내려가기가 안 먹은 것이라 root 로는 돌지 않는다. */
    static final String ENV_STAGE = "K8_HELPER_STAGE";
    static final String APP_PROCESS = "/system/bin/app_process";

    private HelperLaunch() {}

    /**
     * root(실제 또는 유효 uid 0)로 시작했으면 내려가고 mainClass 를 다시 실행한다(성공하면 돌아오지 않는다).
     * 돌아오면 이 프로세스로 그대로 계속한다: 처음부터 root 가 아니었거나, 다시 실행을 못 했을 때.
     * system 으로 못 내려가면 root 로 돌지 않고 끝낸다(NEMESIS 가 다시 띄운다).
     */
    static void dropRootIfNeeded(String mainClass, String[] args) {
        dropRootIfNeeded(mainClass, args, AID_LOG);
    }

    /**
     * gid 를 고를 수 있는 판(test151): USB 복사기(UsbCopier)는 media_rw(1023)로 내려가 USB 에 쓴다.
     * 차의 NEMESIS root 는 CapBnd 0xc0(SETUID·SETGID 만, CHOWN·DAC_OVERRIDE 없음)이라 root 로는 USB 에 못 쓰고,
     * gid 바꾸기만 된다(2026-12-06 실차 /proc/<pid>/status).
     */
    static void dropRootIfNeeded(String mainClass, String[] args, int gid) {
        if (euid() != AID_ROOT && android.os.Process.myUid() != AID_ROOT) return;
        if ("2".equals(System.getenv(ENV_STAGE))) {
            System.err.println("k8home helper: still root after re-exec, refusing to run as root");
            System.exit(1);
        }
        // gid 를 먼저 바꾼다(uid 를 내리면 gid 를 못 바꾼다). 안 되면 system 으로라도(그룹 root 로 남지 않게).
        boolean logGroup = setId("setGid", gid);
        if (!logGroup && !setId("setGid", AID_SYSTEM)) {
            System.err.println("k8home helper: setgid failed, refusing to run as root");
            System.exit(1);
        }
        if (!setId("setUid", AID_SYSTEM) || euid() != AID_SYSTEM || android.os.Process.myUid() != AID_SYSTEM) {
            System.err.println("k8home helper: setuid(system) failed, refusing to run as root");
            System.exit(1);
        }
        // 여기부터 uid 1000: 파일(keys.log 등)을 써도 예전과 같은 주인으로 생긴다.
        KeyHelper.log(shortName(mainClass) + " started as root: now uid " + AID_SYSTEM + " gid "
            + (logGroup ? gid + (gid == AID_LOG ? " (log)" : gid == AID_MEDIA_RW ? " (media_rw)" : "") : AID_SYSTEM + " (gid " + gid + " refused)"));
        String data = System.getenv(ENV_DATA);
        if (data == null || data.length() == 0 || !prepareDalvikData(new File(data))) {
            KeyHelper.log("re-exec skipped (dalvik data " + data + " not usable): continue in this process");
            return;
        }
        try {
            reexec(mainClass, args, data);
        } catch (Throwable t) {
            KeyHelper.log("re-exec failed: " + t + ": continue in this process");
        }
    }

    /** android.os.Process.setGid/setUid(숨은 API, errno 를 돌려줌). 안 되면 libcore 로. 성공이면 true. */
    static boolean setId(String name, int id) {
        try {
            Method m = android.os.Process.class.getMethod(name, int.class);
            Object err = m.invoke(null, id);
            return err instanceof Integer && (Integer) err == 0;
        } catch (Throwable ignored) {
        }
        try {
            Object os = libcoreOs();
            os.getClass().getMethod("setUid".equals(name) ? "setuid" : "setgid", int.class).invoke(os, id);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static String shortName(String cls) {
        return cls.substring(cls.lastIndexOf('.') + 1);
    }

    /** 유효 uid(libcore geteuid). 못 읽으면 실제 uid. */
    static int euid() {
        try {
            Object os = libcoreOs();
            return (Integer) os.getClass().getMethod("geteuid").invoke(os);
        } catch (Throwable t) {
            return android.os.Process.myUid();
        }
    }

    static Object libcoreOs() throws Exception {
        return Class.forName("libcore.io.Libcore").getField("os").get(null);
    }

    /**
     * 다시 실행할 dalvik-cache 폴더를 uid 1000 으로 준비한다(예전 keys.sh 의 private 폴더와 같음).
     * 다른 앱이 미리 만든 폴더(주인이 내가 아님)는 쓰지 않는다: 남이 바꾼 odex 를 system 권한으로 읽지 않게.
     */
    static boolean prepareDalvikData(File dir) {
        try {
            File cache = new File(dir, "dalvik-cache");
            if (!cache.isDirectory()) cache.mkdirs();
            if (!cache.isDirectory() || ownerOf(dir) != AID_SYSTEM || ownerOf(cache) != AID_SYSTEM) return false;
            Object os = libcoreOs();
            os.getClass().getMethod("chmod", String.class, int.class).invoke(os, dir.getPath(), 0700);
            File probe = new File(cache, ".k8-write-test-" + android.os.Process.myPid());
            probe.delete();
            if (!probe.createNewFile()) return false;
            probe.delete();
            return true;
        } catch (Throwable t) {
            KeyHelper.log("dalvik data " + dir + ": " + t);
            return false;
        }
    }

    static int ownerOf(File f) throws Exception {
        Object os = libcoreOs();
        Object st = os.getClass().getMethod("stat", String.class).invoke(os, f.getPath());
        return st.getClass().getField("st_uid").getInt(st);
    }

    /** 같은 main 을 app_process 로 다시 실행한다. ANDROID_DATA 만 uid 1000 폴더로 바꾸고 나머지 환경은 그대로. */
    static void reexec(String mainClass, String[] args, String data) throws Exception {
        List<String> env = new ArrayList<String>();
        for (Map.Entry<String, String> e : System.getenv().entrySet()) {
            String k = e.getKey();
            if ("ANDROID_DATA".equals(k) || ENV_STAGE.equals(k) || ENV_DATA.equals(k)) continue;
            env.add(k + "=" + e.getValue());
        }
        env.add("ANDROID_DATA=" + data);
        env.add(ENV_STAGE + "=2");
        String[] argv = new String[3 + args.length];
        argv[0] = "app_process";
        argv[1] = "/system/bin";
        argv[2] = mainClass;
        System.arraycopy(args, 0, argv, 3, args.length);
        markCloseOnExec();
        KeyHelper.log("re-exec as uid " + AID_SYSTEM + ": " + mainClass);
        Object os = libcoreOs();
        os.getClass().getMethod("execve", String.class, String[].class, String[].class)
            .invoke(os, APP_PROCESS, argv, env.toArray(new String[env.size()]));
    }

    /** root 때 열린 파일 핸들(0~2 빼고)이 다시 실행한 쪽으로 넘어가지 않게 닫힘 표시를 단다(실패해도 계속). */
    static void markCloseOnExec() {
        String[] names = new File("/proc/self/fd").list();
        if (names == null) return;
        try {
            Object os = libcoreOs();
            Method fcntl = os.getClass().getMethod("fcntlLong", FileDescriptor.class, int.class, long.class);
            Method setInt = FileDescriptor.class.getMethod("setInt$", int.class);
            for (String name : names) {
                int n;
                try { n = Integer.parseInt(name); } catch (NumberFormatException e) { continue; }
                if (n <= 2) continue;
                FileDescriptor fd = new FileDescriptor();
                setInt.invoke(fd, n);
                try { fcntl.invoke(os, fd, 2 /* F_SETFD */, 1L /* FD_CLOEXEC */); } catch (Throwable ignored) { }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * /proc/self/status 로 지금 권한과 "다른 앱(순정 내비) 로그를 읽을 수 있나"를 적는다.
     * 커널 로거는 유효 gid 나 보조 그룹에 log(1007)가 있거나 CAP_SYSLOG 가 있어야 남의 줄을 보여 준다.
     */
    static String describeCreds() {
        String uid = "?", gid = "?", groups = "", capEff = "";
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader("/proc/self/status"));
            for (String line; (line = r.readLine()) != null; ) {
                if (line.startsWith("Uid:")) uid = field(line, 2);
                else if (line.startsWith("Gid:")) gid = field(line, 2);
                else if (line.startsWith("Groups:")) groups = line.substring(7).trim();
                else if (line.startsWith("CapEff:")) capEff = line.substring(7).trim();
            }
        } catch (IOException e) {
            return "creds unreadable: " + e;
        } finally {
            if (r != null) {
                try { r.close(); } catch (IOException ignored) { }
            }
        }
        return "uid=" + uid + " gid=" + gid + " groups=" + (groups.length() == 0 ? "-" : groups.replace(' ', ','))
            + " capEff=" + capEff + " otherAppLogs=" + (canReadOtherLogs(gid, groups, capEff) ? "yes" : "NO(own uid only)");
    }

    static boolean canReadOtherLogs(String gid, String groups, String capEff) {
        if (String.valueOf(AID_LOG).equals(gid)) return true;
        for (String g : groups.trim().split("\\s+")) if (String.valueOf(AID_LOG).equals(g)) return true;
        try {
            return capEff.length() > 0 && ((Long.parseLong(capEff, 16) >>> CAP_SYSLOG) & 1L) != 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** "Uid:\t실제\t유효\t저장\tfs" 의 index 번째 칸(1 = 실제, 2 = 유효). */
    static String field(String line, int index) {
        String[] f = line.trim().split("\\s+");
        return f.length > index ? f[index] : "?";
    }
}
