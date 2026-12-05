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
        K8_HELPER_DATA="$priv" ANDROID_DATA="$boot" CLASSPATH="$dex" exec app_process /system/bin $main
        ;;
esac

# Registered as uid=system by an older package: run as before (other apps' log lines stay hidden then).
mkdir -p "$priv/dalvik-cache" 2>/dev/null
chmod 700 "$priv" 2>/dev/null
[ -w "$priv" ] || { echo "private dir not writable: $priv"; sleep 60; exit 1; }

ANDROID_DATA="$priv" CLASSPATH="$dex" exec app_process /system/bin $main
