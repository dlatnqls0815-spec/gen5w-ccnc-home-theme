#!/system/bin/sh
# NEMESIS root has no CAP_CHOWN, so the helper keeps its dalvik caches in subdirectories of this
# world-writable directory: "boot" (root step, 0700 root) and "private" (after dropping to uid system, 0700).
data=/data/nemesis/logs/k8home.keys
mkdir -p "$data"
chmod 777 "$data"
# HMG-API cars only: the split widgets carried in hmg/. Its result never decides the theme install.
# Its last run is kept for the diagnostic log (why the widgets are or aren't there).
if [ -f scripts/hmg_split.sh ]; then
    sh scripts/hmg_split.sh install > "$data/hmg-split.txt" 2>&1
    cat "$data/hmg-split.txt"
    chmod 644 "$data/hmg-split.txt"
fi
# 1.0.167: 설치·업데이트 직후 실행된 프로세스가 sdcard_r(1028)·media_rw(1023) 보조 그룹 없이 떠서
# /sdcard/K8Home/map2d/k8map2d.pack 과 USB 지도를 못 읽는 Android 4.4 PMS 경합을 방지한다.
if command -v am >/dev/null 2>&1; then
    am force-stop io.github.k8home >/dev/null 2>&1 || true
fi
exit 0
