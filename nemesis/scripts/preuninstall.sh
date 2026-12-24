#!/system/bin/sh
# NEMESIS also calls the old preuninstall hook on install --update.
# Only an explicit uninstall of this package owns the shared map cleanup.
# KitKat mksh can read NUL-delimited arguments without tr or xargs.
remove_map=no
while IFS= read -r -d '' arg; do
    case "$arg" in
        install|--update) exit 0 ;;
        uninstall) remove_map=pending ;;
        k8home.install) [ "$remove_map" = pending ] && remove_map=yes ;;
    esac
done < "/proc/$PPID/cmdline"
[ "$remove_map" = yes ] || exit 0

# HMG split widgets this package installed (hmg_split.sh does nothing without HMG-API).
[ -f scripts/hmg_split.sh ] && sh scripts/hmg_split.sh uninstall

# Stop an in-flight USB copy before unlinking its temporary file.
am force-stop io.github.k8home >/dev/null 2>&1
cd -P /sdcard 2>/dev/null || exit 0
[ ! -L K8Home ] && [ ! -L K8Home/map2d ] || exit 0
cd -P K8Home/map2d 2>/dev/null || exit 0
# Never remove the directory, route logs, other K8Home files or the USB source.
rm -f k8map2d.pack k8map2d.pack.tmp || echo "K8: shared map cleanup failed"
exit 0
