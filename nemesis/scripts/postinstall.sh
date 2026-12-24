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
exit 0
