#!/system/bin/sh
# K8 Net Keep (NEMESIS service, uid=root, mode=restart).
# After a head unit boot: make sure Wi-Fi is on and actually working, and keep wireless adb (port 5555) listening,
# so the PC can reconnect without anyone touching the car.
#
# Why (relay.log 2026-12-11~13): after a cold start Wi-Fi comes up off, or comes up "on" with an empty network
# list until someone switches it off and on again in the Wi-Fi settings.
#
# 0.1.1 (2026-12-13): 0.1.0 called "svc wifi enable" from 2 s after boot, while the stock boot was still
# switching Wi-Fi off, and judged "off" from wlan.driver.status (stuck at "unloading"), so it kept enabling
# 15 times while Wi-Fi was already on and the list stayed empty. Now:
#   - nothing happens before sys.boot_completed + 20 s,
#   - the state comes from "dumpsys wifi" ("Wi-Fi is enabled/disabled", supplicant state, scan result count),
#   - off      -> "svc wifi enable", then wait 20 s (at most 4 times per boot),
#   - on but stuck (not connected AND empty scan list for 45 s) -> off, 3 s, on (at most 2 times per boot).
# Only for the first 8 minutes after boot; afterwards Wi-Fi is left to the ambient relay (ignition off also
# switches Wi-Fi off and we must not fight the power-down).
#
# 0.1.2 (2026-12-28): only hostapd_running() changed (ps is read to the end, no more SIGPIPE dumps every 5 s).
# The Wi-Fi on/off decisions are the same as 0.1.1.
#
# Never touches persist.service.adb.tcp.enable (wireless Android Auto clash). Only the per-boot
# service.adb.tcp.port is set, and adbd is restarted only when nothing listens on 5555.
# Yields to wireless AA: no Wi-Fi action while hostapd runs.
# Off switch: create /data/nemesis/logs/k8net.keep/off

dir=/data/nemesis/logs/k8net.keep
log=$dir/keep.log
mkdir -p "$dir"

say() {
    if [ -f "$log" ]; then
        set -- $(ls -l "$log") "$@"
        [ "$4" -gt 200000 ] 2>/dev/null && mv "$log" "$log.1"
        shift 7
    fi
    echo "$(date '+%m-%d %H:%M:%S') $*" >> "$log"
}

uptime_s() {
    read up rest < /proc/uptime
    echo "${up%%.*}"
}

adb_listening() {
    grep -q -E ':15B3 [0-9A-F]+:0000 0A' /proc/net/tcp /proc/net/tcp6 2>/dev/null
}

hostapd_running() {
    # Read ps to the end: "grep -q" quits early and Android 4.4 ps then dies with SIGPIPE, which debuggerd dumps
    # (~50 log lines every 5 s while the hotspot is up; seen on the car 2026-12-26/27).
    hp=$(ps | grep '[h]ostapd')
    [ -n "$hp" ]
}

# Sets W_ON (enabled|disabled|enabling|disabling|unknown), W_SUP (COMPLETED|...), W_SCAN (result count)
wifi_state() {
    W_ON=unknown; W_SUP=none; W_SCAN=0
    in_scan=0
    dumpsys wifi 2>/dev/null > "$dir/dump.tmp"
    while read -r line; do
        case "$line" in
            "Wi-Fi is "*) set -- $line; W_ON=$3 ;;
            "Latest scan results:"*) in_scan=1; continue ;;
            "mWifiInfo:"*)
                case "$line" in
                    *"Supplicant state: COMPLETED"*) W_SUP=COMPLETED ;;
                    *) W_SUP=other ;;
                esac ;;
        esac
        if [ $in_scan = 1 ]; then
            case "$line" in
                "") in_scan=0 ;;
                BSSID*) ;;
                *) W_SCAN=$((W_SCAN + 1)) ;;
            esac
        fi
    done < "$dir/dump.tmp"
    rm -f "$dir/dump.tmp"
}

WINDOW=480
enables=0
toggles=0
adb_restarts=0
stuck_since=0
last=
say "start 0.1.2 uptime=$(uptime_s)s"

while [ "$(getprop sys.boot_completed)" != 1 ]; do
    sleep 2
done
sleep 20
say "boot completed, checking uptime=$(uptime_s)s"

while true; do
    up=$(uptime_s)
    if [ -f "$dir/off" ]; then
        sleep 30
        continue
    fi

    if [ "$up" -lt "$WINDOW" ] && ! hostapd_running; then
        wifi_state
        now="$W_ON $W_SUP scan=$W_SCAN"
        if [ "$now" != "$last" ]; then
            say "wifi $now uptime=${up}s"
            last=$now
        fi
        case "$W_ON" in
            disabled)
                stuck_since=0
                if [ $enables -lt 4 ]; then
                    enables=$((enables + 1))
                    svc wifi enable
                    say "svc wifi enable #$enables uptime=${up}s"
                    sleep 20
                    continue
                fi ;;
            enabled)
                if [ "$W_SUP" = COMPLETED ] || [ "$W_SCAN" -gt 0 ]; then
                    stuck_since=0
                elif [ $stuck_since = 0 ]; then
                    stuck_since=$up
                elif [ $((up - stuck_since)) -ge 45 ] && [ $toggles -lt 2 ]; then
                    toggles=$((toggles + 1))
                    say "wifi on but empty list for $((up - stuck_since))s: off/on #$toggles"
                    svc wifi disable
                    sleep 3
                    svc wifi enable
                    stuck_since=0
                    sleep 20
                    continue
                fi ;;
            *) stuck_since=0 ;;
        esac
    fi

    # wireless adb: something must listen on 5555
    if ! adb_listening; then
        if [ "$(getprop service.adb.tcp.port)" != 5555 ]; then
            setprop service.adb.tcp.port 5555
            say "set service.adb.tcp.port=5555"
        fi
        sleep 5
        if ! adb_listening && [ $adb_restarts -lt 5 ]; then
            adb_restarts=$((adb_restarts + 1))
            stop adbd
            sleep 1
            start adbd
            say "adbd restart #$adb_restarts (5555 not listening) uptime=${up}s"
            sleep 5
            adb_listening && say "adb 5555 listening"
        fi
    fi

    if [ "$up" -lt "$WINDOW" ]; then
        sleep 5
    else
        sleep 30
    fi
done
