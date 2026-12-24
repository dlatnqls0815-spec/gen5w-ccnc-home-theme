#!/system/bin/sh
# NEMESIS root has no CAP_CHOWN, so the helper keeps its dalvik caches in subdirectories of this
# world-writable directory: "boot" (root step, 0700 root) and "private" (after dropping to uid system, 0700).
data=/data/nemesis/logs/k8home.keys
mkdir -p "$data"
chmod 777 "$data"
# HMG-API cars only: the split widgets carried in hmg/. Its result never decides the theme install.
[ -f scripts/hmg_split.sh ] && sh scripts/hmg_split.sh install
exit 0
