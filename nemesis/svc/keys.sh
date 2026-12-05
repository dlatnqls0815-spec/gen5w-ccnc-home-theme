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

# Tester log to USB (test149). The helper (uid system, gid log) cannot write to the USB stick: vold mounts it for
# the media_rw group only and Android 4.4 cannot add a supplementary group. This root loop copies only finished
# K8-ccNC-log-*.txt files the helper put in usb-out (regular file owned by system, with a ".ready" marker)
# to the top of the first mounted USB stick, then answers in "<name>.result" ("usbN" or "fail").
# One copier per boot (pid file); it never reads anything else and never runs other commands.
# Runs as "keys.sh usb-copier" (started by start_usb_copier from the root step below).
outbox="$data/usb-out"
copier_pid="$data/boot/usb-copier.pid"   # root-only folder, checked before start_usb_copier runs
copy_one() {
    f=$1
    set -- $(ls -l "$f" 2>/dev/null)
    case "$1" in -*) ;; *) return 1 ;; esac      # regular file only (no symlink, no folder)
    [ "$2" = system ] || return 1                # written by the helper (a hard link to a root file shows root)
    answer=fail
    while read -r dev mnt rest; do
        case "$mnt" in
            /mnt/media_rw/usb[0-9]|/storage/usb[0-9]) ;;
            *) continue ;;
        esac
        if cat "$f" > "$mnt/${f##*/}" 2>/dev/null; then
            sync
            answer=${mnt##*/}
            break
        fi
        rm -f "$mnt/${f##*/}" 2>/dev/null
    done < /proc/mounts
    rm -f "$f.result"
    echo "$answer" > "$f.result"
    return 0
}
start_usb_copier() {
    if [ -f "$copier_pid" ] && kill -0 "$(cat "$copier_pid" 2>/dev/null)" 2>/dev/null; then
        return 0
    fi
    # $data is world-writable: anything already at usb-out that is not our own folder (a link, a file, someone
    # else's folder) is moved away before root touches it.
    if [ -e "$outbox" ] || [ -L "$outbox" ]; then
        set -- $(ls -ld "$outbox" 2>/dev/null)
        case "$1" in d*) ;; *) mv "$outbox" "$outbox.bad.$$" ;; esac
        [ -d "$outbox" ] && [ "$2" != system ] && [ "$2" != root ] && mv "$outbox" "$outbox.bad.$$"
    fi
    mkdir -p "$outbox" 2>/dev/null
    set -- $(ls -ld "$outbox" 2>/dev/null)
    case "$1" in d*) ;; *) return 1 ;; esac
    chown system:system "$outbox" 2>/dev/null
    chmod 700 "$outbox" 2>/dev/null
    # A fresh shell, not a subshell: a subshell keeps the parent shell's tty/pipe descriptors open
    # (seen on the emulator: the adb session never ended), so whoever started keys.sh would wait on it.
    sh "$pkg_dir/svc/keys.sh" usb-copier </dev/null >/dev/null 2>&1 &
    echo $! > "$copier_pid"
}

if [ "$1" = usb-copier ]; then
    trap '' HUP
    exec 3>&- 4>&- 5>&- 6>&- 7>&- 9>&-
    while :; do
        for ready in "$outbox"/K8-ccNC-log-*.txt.ready; do
            [ -f "$ready" ] || continue
            f=${ready%.ready}
            if ! copy_one "$f"; then
                rm -f "$f.result"
                echo fail > "$f.result"
            fi
            chown system:system "$f.result" 2>/dev/null
            rm -f "$f" "$ready"
        done
        sleep 2
    done
fi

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
        K8_HELPER_DATA="$priv" ANDROID_DATA="$boot" CLASSPATH="$dex" exec app_process /system/bin $main
        ;;
esac

# Registered as uid=system by an older package: run as before (other apps' log lines stay hidden then).
mkdir -p "$priv/dalvik-cache" 2>/dev/null
chmod 700 "$priv" 2>/dev/null
[ -w "$priv" ] || { echo "private dir not writable: $priv"; sleep 60; exit 1; }

ANDROID_DATA="$priv" CLASSPATH="$dex" exec app_process /system/bin $main
