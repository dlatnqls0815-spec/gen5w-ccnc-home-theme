#!/system/bin/sh
# K8 home theme helper (NEMESIS service, uid=root, mode=restart).
# Listens on the abstract socket k8home.keys, accepts only the io.github.k8home app and only fixed commands
# (media keys, navi state, taps on stock navi buttons, cover/list reads).
#
# Started as root on purpose, but the helper never keeps root: HelperLaunch drops at once to uid system
# with gid log (1007) and re-executes itself. The Android 4.4 kernel logger shows a reader without the log
# group only the lines its own uid wrote, and the stock navi (com.mnsoft.navi, u0_a19) writes the ExSL lines
# the bar needs (route selection, map point pick, sub screens). As uid=system the helper saw none of them after
# a reboot; it only worked right after an adb install, which passed on the adb shell's log group (2026-12-04).

case "$0" in
    /*) pkg_dir=${0%/svc/*} ;;
    *) pkg_dir=/data/nemesis/apps/k8home.install ;;
esac
dex="$pkg_dir/bin/k8home-keys.dex"
data=/data/nemesis/logs/k8home.keys
main=io.github.k8home.helper.KeyHelper
[ -f "$dex" ] || { echo "dex missing"; exit 1; }

# Tester log to USB (test149, reworked test151). The helper (uid system, gid log) cannot write to the USB stick:
# vold mounts it for the media_rw group only and Android 4.4 cannot add a supplementary group. NEMESIS's root here
# cannot either: on the car it only has CAP_SETUID/CAP_SETGID (CapBnd 0xc0, no CHOWN or DAC_OVERRIDE; seen
# 2026-12-06), so a root shell copier failed. Instead the root step starts UsbCopier (same dex), which drops at once
# to uid system + gid media_rw and copies only the K8-ccNC-log-*.zip files the helper hands it (see UsbCopier.java).
copier=io.github.k8home.helper.UsbCopier
copier_pid="$data/boot/usb-copier.pid"   # root-only folder, checked before start_usb_copier runs
start_usb_copier() {
    p=$(cat "$copier_pid" 2>/dev/null)
    # kill -0 needs CAP_KILL for another uid, so look at the command line instead (tr converts NULs for Android 4.4 grep)
    if [ -n "$p" ] && [ -r "/proc/$p/cmdline" ] && tr '\0' ' ' < "/proc/$p/cmdline" 2>/dev/null | grep -q UsbCopier; then
        return 0
    fi
    # test149/150 left a root shell copier ("keys.sh usb-copier") and its root-owned folder: stop and remove them
    if [ -n "$p" ] && [ -r "/proc/$p/cmdline" ] && tr '\0' ' ' < "/proc/$p/cmdline" 2>/dev/null | grep -q usb-copier; then
        kill "$p" 2>/dev/null
    fi
    rmdir "$data/usb-out" 2>/dev/null
    # test165: KeyHelper 와 같은 ANDROID_DATA/K8_HELPER_DATA 를 동시에 쓰면 Dalvik dexopt 경합으로 UsbCopier 가 죽는다.
    # 전용 boot-copier / priv-copier 로 완전히 분리한다.
    boot_copier="$data/boot-copier"
    priv_copier="$data/priv-copier"
    if [ -d "$boot_copier" ]; then
        set -- $(ls -ld "$boot_copier")
        [ "$2" = root ] || mv "$boot_copier" "$boot_copier.bad.$$"
    fi
    mkdir -p "$boot_copier/dalvik-cache" 2>/dev/null
    chmod 700 "$boot_copier" 2>/dev/null
    K8_HELPER_DATA="$priv_copier" ANDROID_DATA="$boot_copier" CLASSPATH="$dex" app_process /system/bin $copier </dev/null >"$data/copier.err" 2>&1 &
    echo $! > "$copier_pid"
}

while [ "$(getprop sys.boot_completed)" != "1" ]; do
    sleep 5
done

# dalvik cache of the helper once it runs as uid system (same folder as before)
priv="$data/private"

# Effective uid: NEMESIS started from adb may give only an effective root (real uid shell).
euid=
while read -r key real eff rest; do
    if [ "$key" = "Uid:" ]; then
        euid=$eff
        break
    fi
done < /proc/self/status

case "$euid" in
    0)
        # root step: its dalvik cache must belong to root alone (the parent is world-writable for the
        # system-uid step). A folder someone else made is moved away, never used.
        boot="$data/boot"
        if [ -d "$boot" ]; then
            set -- $(ls -ld "$boot")
            [ "$2" = root ] || mv "$boot" "$boot.bad.$$"
        fi
        mkdir -p "$boot/dalvik-cache" 2>/dev/null
        chmod 700 "$boot" 2>/dev/null
        set -- $(ls -ld "$boot" 2>/dev/null)
        if [ "$2" != root ] || [ "$1" != drwx------ ]; then
            echo "root dalvik dir not usable: $boot"
            sleep 60
            exit 1
        fi
        start_usb_copier
        # 1.0.181: NEMESIS 업그레이드(1.17.4 -> 1.18) 뒤 HMG-API 서비스가 stop 상태로 멈춰 데몬이 안 떴다면
        # HMG-API 공식 부트 엔트리(hmgapid boot, 멱등·락 보호)를 한 번 깨워 준다.
        if [ -x /system/bin/hmgapid ] && [ -f /data/hmgapi/installed.txt ]; then
            /system/bin/hmgapid ping >/dev/null 2>&1 || /system/bin/hmgapid boot >/dev/null 2>&1 || true
        fi
        K8_HELPER_DATA="$priv" ANDROID_DATA="$boot" CLASSPATH="$dex" exec app_process /system/bin $main
        ;;
esac

# Registered as uid=system by an older package: run as before (other apps' log lines stay hidden then).
mkdir -p "$priv/dalvik-cache" 2>/dev/null
chmod 700 "$priv" 2>/dev/null
[ -w "$priv" ] || { echo "private dir not writable: $priv"; sleep 60; exit 1; }

ANDROID_DATA="$priv" CLASSPATH="$dex" exec app_process /system/bin $main
