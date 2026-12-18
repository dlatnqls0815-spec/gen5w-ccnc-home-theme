#!/system/bin/sh
# Shows the last lines of the Net Keep log (NEMESIS Manager shows script output as a toast).
log=/data/nemesis/logs/k8net.keep/keep.log
a=; b=; c=
if [ -f "$log" ]; then
    while read -r line; do
        a="$b"; b="$c"; c="$line"
    done < "$log"
fi
echo "wifi driver: $(getprop wlan.driver.status)"
echo "adb port: $(getprop service.adb.tcp.port)"
[ -f /data/nemesis/logs/k8net.keep/off ] && echo "OFF (off file)"
echo "${a}"; echo "${b}"; echo "${c:-no log yet}"
