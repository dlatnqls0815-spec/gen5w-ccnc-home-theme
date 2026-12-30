#!/system/bin/sh
# NEMESIS also calls the old preuninstall hook on install --update (with the new package
# already staged in /data/local/tmp/nemesis/stage/k8home.install).
# - On an update: keep both the shared 2D map and the HMG split widgets.
# - On an uninstall: remove K8 HMG split widgets even when invoked via NEMESIS Manager
#   daemon or wrapper shell (not only direct CLI `nemesis uninstall k8home.install`).
# - Shared 2D map cleanup stays gated on an explicit uninstall of this package.
R=${ROOT:-}
STAGE=$R/data/local/tmp/nemesis/stage/k8home.install
seen_uninstall=no
seen_pkg=no
if [ -r "/proc/$PPID/cmdline" ]; then
    if [ -n "$KSH_VERSION" ] || [ -n "$BASH_VERSION" ]; then
        while IFS= read -r -d '' arg; do
            case "$arg" in
                install|--update) exit 0 ;;
                uninstall) seen_uninstall=yes ;;
                k8home.install) [ "$seen_uninstall" = yes ] && seen_pkg=yes ;;
            esac
        done < "/proc/$PPID/cmdline"
    elif command -v tr >/dev/null 2>&1; then
        _nl='
'
        _oifs=$IFS
        IFS=$_nl
        set -f
        for arg in $(tr '\0' '\n' < "/proc/$PPID/cmdline" 2>/dev/null); do
            case "$arg" in
                install|--update) set +f; IFS=$_oifs; exit 0 ;;
                uninstall) seen_uninstall=yes ;;
                k8home.install) [ "$seen_uninstall" = yes ] && seen_pkg=yes ;;
            esac
        done
        set +f
        IFS=$_oifs
    fi
fi
# Explicit uninstall of another package must never touch this package's data.
if [ "$seen_uninstall" = yes ] && [ "$seen_pkg" != yes ]; then
    exit 0
fi
# If caller wasn't an explicit CLI uninstall of k8home.install, an active stage for
# k8home.install means NEMESIS is updating this package (skip cleanup).
if [ "$seen_pkg" != yes ] && grep -q '^id=k8home\.install$' "$STAGE/NEMESIS.data" 2>/dev/null; then
    exit 0
fi

# HMG split widgets (hmg_split.sh does nothing without HMG-API and never touches non-K8 mods).
if [ -f scripts/hmg_split.sh ]; then
    _logdir=$R/data/nemesis/logs/k8home.keys
    if [ -d "$_logdir" ] || mkdir -p "$_logdir" 2>/dev/null; then
        sh scripts/hmg_split.sh uninstall > "$_logdir/hmg-split-uninstall.txt" 2>&1
        cat "$_logdir/hmg-split-uninstall.txt"
        chmod 644 "$_logdir/hmg-split-uninstall.txt" 2>/dev/null || true
    else
        sh scripts/hmg_split.sh uninstall
    fi
fi

# Only an explicit uninstall of this package owns the shared 2D map cleanup.
[ "$seen_pkg" = yes ] || exit 0

# Stop an in-flight USB copy before unlinking its temporary file.
am force-stop io.github.k8home >/dev/null 2>&1
cd -P /sdcard 2>/dev/null || exit 0
[ ! -L K8Home ] && [ ! -L K8Home/map2d ] || exit 0
cd -P K8Home/map2d 2>/dev/null || exit 0
# Never remove the directory, route logs, other K8Home files or the USB source.
rm -f k8map2d.pack k8map2d.pack.tmp || echo "K8: shared map cleanup failed"
exit 0
