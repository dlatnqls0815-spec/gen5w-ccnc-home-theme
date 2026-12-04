#!/system/bin/sh
# NEMESIS root has no CAP_CHOWN, so the helper keeps its dalvik caches in subdirectories of this
# world-writable directory: "boot" (root step, 0700 root) and "private" (after dropping to uid system, 0700).
data=/data/nemesis/logs/k8home.keys
mkdir -p "$data"
chmod 777 "$data"
exit 0
