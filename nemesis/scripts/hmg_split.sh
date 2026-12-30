#!/system/bin/sh
# 1.0.155: the HMG split widgets travel inside the theme package (hmg/split.zip, signed as before).
# On a car that already has HMG-API this installs them with HMG-API's own engine, so an HMG owner
# only installs the theme. Called by postinstall.sh / preuninstall.sh with cwd = the package folder.
#
# Never fails: NEMESIS rolls the whole theme update back when a hook fails, and the theme works
# without this. Never forces anything: no --force, no "Try unchecked maps". Only hook maps that pass
# HMG-API's own check (engine verify-map, the app's "Check the map on this car") turn the hooks on.
#
#   hmg_split.sh install     install or update, then make the hook map usable if it isn't yet
#   hmg_split.sh uninstall   take out what this script put in
R=${ROOT:-}
H=$R/system/bin/hmgapid
ID=custom-split-main
M=$R/data/hmgapi/mods/$ID
J=$R/data/hmgapi/state/journal.json
# "<new|had> <version applied, or -> [theme version]". new: this script installed it, had: it was there before.
# Kept across theme updates, so a module the owner removed in the HMG-API app isn't put back by the next one.
# Installing the same theme again isn't an update: the owner wants it back (1.0.159). Until 1.0.155 the theme
# version wasn't kept, so "155, remove split, 141, 155" left the car without the widgets and without a word.
# "-" is written before anything changes: a run cut short (ignition off) is finished by the next one.
MARK=$R/data/nemesis/logs/k8home.hmg-split

say() { echo "K8 HMG split: $1"; nemesis ui status "$1" >/dev/null 2>&1; }
toast() {
    am broadcast -a com.hkmc.intent.action.TOAST -e com.hkmc.intent.extra.TOAST_MESSAGE "$1" --ez com.hkmc.intent.extra.TOAST_POPUPSHOWING true >/dev/null 2>&1
}
done_with() { say "$1"; toast "$1"; exit 0; }

have_hmg() { [ -x "$H" ] && [ -f "$R/data/hmgapi/uninstall.sh" ]; }
# 1.0.181 (NEMESIS 1.17.4 -> 1.18 업그레이드 시 HMG-API stop 고정 복구):
# 1) 업그레이드로 /system/etc/install-recovery.sh 의 HMG-API 부트 훅이 빠졌다면 HMG-API 공식 hook-check.sh 로 복구한다.
# 2) hmgapid ping 실패 시 daemon 단독 호출 대신 공식 부트 엔트리(hmgapid boot)로 데몬·boot.sh 를 함께 기동하고 최대 5초 대기한다.
repair_hmg_boot() {
    [ -f "$R/data/hmgapi/hook-check.sh" ] && [ -f "$R/system/etc/install-recovery.sh" ] || return 0
    grep -q '^# HMGAPI_HOOK begin' "$R/system/etc/install-recovery.sh" 2>/dev/null && return 0
    echo "K8 HMG split: HMG-API boot hook missing from install-recovery.sh, running hook-check.sh"
    sh "$R/data/hmgapi/hook-check.sh" >/dev/null 2>&1 || true
}
wake() {
    "$H" ping >/dev/null 2>&1 && return 0
    "$H" boot >/dev/null 2>&1 || "$H" daemon >/dev/null 2>&1
    _w=0
    while [ $_w -lt 5 ]; do
        "$H" ping >/dev/null 2>&1 && return 0
        _w=$((_w + 1))
        sleep 1
    done
    "$H" daemon >/dev/null 2>&1
    "$H" ping >/dev/null 2>&1
}
# 1.0.231 / 1.0.240: 이전 적용 중단(시동 OFF·v040 펌웨어 업데이트 등)으로 state/journal.json 이 남아 있으면
# HMG-API 엔진이 install·remove·apply 를 모두 거부한다.
# 주의: hmgapid.c 의 ENGINE_OPS[] 에는 "firmware-reset" 이 없어 `hmgapid engine firmware-reset` 은 실차에서
# 항상 exit 2(usage) 로 거절된다. recover -> keep(trial) -> hmgapid sh 로 HMG-API 공식 install.sh 와 동일하게
# `app_process ... hmgapi.engine.Engine firmware-reset` 을 실행해 미완료 저널과 구버전 백업만 안전하게 정리한다.
clear_stale_journal() {
    [ -f "$J" ] || return 0
    echo "K8 HMG split: unfinished journal.json found, running engine recover"
    "$H" engine recover 2>&1 || true
    [ -f "$J" ] || return 0
    echo "K8 HMG split: engine recover left journal.json, trying engine keep"
    "$H" engine keep 2>&1 || true
    [ -f "$J" ] || return 0
    echo "K8 HMG split: running Engine firmware-reset via hmgapid sh"
    "$H" sh 'CLASSPATH=/system/framework/hmgapi-hook.jar ANDROID_ROOT=/system ANDROID_DATA=/data /system/bin/app_process /system/bin hmgapi.engine.Engine firmware-reset' 2>&1 || true
    [ -f "$J" ] || return 0
    if [ -z "$R" ] && [ -f /system/framework/hmgapi-hook.jar ]; then
        echo "K8 HMG split: trying direct Engine firmware-reset"
        CLASSPATH=/system/framework/hmgapi-hook.jar ANDROID_ROOT=/system ANDROID_DATA=/data /system/bin/app_process /system/bin hmgapi.engine.Engine firmware-reset 2>&1 || true
        [ -f "$J" ] || return 0
    fi
    echo "K8 HMG split: journal.json still present after recovery"
    return 1
}

if [ "$1" = uninstall ]; then
    if ! have_hmg || [ ! -d "$M" ]; then
        rm -f "$MARK"
        exit 0
    fi
    # Never touch the original (non-K8) custom-split-main module.
    if ! grep -q '"name": "K8 ccNC ' "$M/mod.json" 2>/dev/null; then
        echo "K8 HMG split: non-K8 split module kept"
        rm -f "$MARK"
        exit 0
    fi
    # 1.0.239: Remove our K8 ccNC split module even if MARK was lost by an earlier failed
    # uninstall or marked "had" from a separate pre-1.0.155 install, and only clear MARK
    # after engine remove actually succeeds.
    repair_hmg_boot
    if ! wake; then
        done_with "HMG-API가 중지(stop) 상태라 분할화면을 삭제하지 못했습니다. 재부팅 후 HMG-API 앱에서 삭제해 주세요."
    fi
    if [ -f "$J" ] && ! clear_stale_journal; then
        done_with "HMG-API 적용 기록 정리에 실패해 분할화면을 삭제하지 못했습니다. 재부팅 후 HMG-API 앱에서 삭제해 주세요."
    fi
    r=$("$H" engine remove "$ID" --from-nemesis 2>&1)
    rc=$?
    echo "$r"
    if [ $rc != 0 ]; then
        done_with "HMG 분할화면을 삭제하지 못했습니다. 재부팅 후 HMG-API 앱에서 제거해 주세요."
    fi
    rm -f "$MARK"
    ar=$("$H" engine apply 2>&1)
    arc=$?
    echo "$ar"
    if [ "$(getprop sys.boot_completed)" = 1 ]; then
        "$H" engine apps >/dev/null 2>&1 || true
    fi
    # Unlist hmgapi.custom-split-main from NEMESIS Manager shortly after this uninstall finishes
    # (never invoke nemesis synchronously from inside a NEMESIS hook).
    if [ -z "$R" ] && [ -d "/data/nemesis/apps/hmgapi.$ID" ]; then
        (sleep 5; "$H" engine nemesis-sync >/dev/null 2>&1) </dev/null >/dev/null 2>&1 &
    fi
    if [ $arc != 0 ]; then
        done_with "HMG 분할화면 모듈을 제거했으나 적용에 실패했습니다. HMG-API 앱에서 Apply changes를 눌러 주세요."
    fi
    done_with "HMG 분할화면을 삭제했습니다. 시동을 껐다가 다시 켜 주세요."
fi
[ "$1" = install ] || exit 0

have_hmg || exit 0                      # no HMG-API: the theme's own split panel is used
[ -f hmg/split.zip ] && [ -f hmg/version ] || exit 0
# NEMESIS clears sys.boot_completed for a moment around the APK install just before this.
n=0
until [ "$(getprop sys.boot_completed)" = 1 ]; do
    [ $n = 10 ] && { echo "K8 HMG split: Android isn't up, skipped"; exit 0; }
    n=$((n + 1)); sleep 1
done

# The split panel only draws on 1920x720 / 240 dpi (guarded inside PanelHeightLease),
# while VoiceSkin / VolumePanelHook / K8NoticeBridge also work on 8-inch 1280x720 screens (1.0.174, #26/#27).
case "$(wm size 2>/dev/null)" in
    *1920x720*|*1280x720*) ;;
    *size:*) echo "K8 HMG split: unsupported screen size, skipped"; exit 0 ;;
esac

ver=$(cat hmg/version)
theme=$(sed -n 's/^package-version=//p' NEMESIS.data 2>/dev/null)
mark=$(cat "$MARK" 2>/dev/null)
by=${mark#* }; case "$by" in *" "*) by=${by#* } ;; *) by= ;; esac   # the theme that wrote it, empty before 1.0.159
[ -n "$by" ] && mark=${mark% *}
save() { echo "$1${theme:+ $theme}" > "$MARK"; }
if [ -d "$M" ]; then
    # The original module (another author key) has the same id. HMG-API would refuse ours, rightly.
    grep -q '"name": "K8 ccNC ' "$M/mod.json" 2>/dev/null ||
        done_with "원작 분할화면 모듈이 있어 그대로 두었습니다. K8용을 쓰려면 HMG-API 앱에서 원작을 제거한 뒤 테마를 다시 설치하세요."
    [ -n "$mark" ] || mark="had -"
else
    case "$mark" in
        ""|"new -") mark="new -" ;;
        *)  [ -n "$by" ] && [ "$by" != "$theme" ] &&
                done_with "HMG 분할 위젯은 지우신 상태라 넣지 않았습니다. 다시 쓰려면 테마를 한 번 지운 뒤 설치하세요."
            mark="new -" ;;
    esac
fi
who=${mark%% *}

repair_hmg_boot
if ! wake; then
    done_with "HMG-API가 중지(stop) 상태라 분할화면을 적용하지 못했습니다. 네메시스 1.18 업그레이드 후에는 HMG-API를 재설치한 뒤 재부팅해 주세요."
fi
recovered_journal=no
if [ -f "$J" ]; then
    if ! clear_stale_journal; then
        done_with "HMG-API에 끝나지 않은 적용 기록이 남아 있습니다. 차량을 완전 재부팅한 뒤 테마를 다시 설치해 주세요."
    fi
    recovered_journal=yes
fi
need_state_apply=no
if [ ! -f "$M/.disabled" ]; then
    if [ "$recovered_journal" = yes ] || [ ! -s "$R/data/hmgapi/public/state.json" ] || ! grep -q "\"$ID\"" "$R/data/hmgapi/public/state.json" 2>/dev/null; then
        need_state_apply=yes
    fi
fi
if [ "$mark" != "$who $ver" ] || ! grep -q "\"version\": \"$ver\"" "$M/mod.json" 2>/dev/null; then
    say "HMG 분할화면을 설치하는 중입니다"
    new=yes
    [ "$who" = new ] && [ "$mark" != "new -" ] && new=no
    [ "$who" = had ] && new=no
    save "$who -"
    r=$("$H" engine install "$PWD/hmg/split.zip" --from-nemesis 2>&1)
    rc=$?
    echo "$r"
    # A module put in by this very run goes out again when a step fails, so nothing is left half done.
    back() {
        if [ $new = yes ]; then
            [ -d "$M" ] && "$H" engine remove "$ID" --from-nemesis >/dev/null 2>&1
            rm -f "$MARK"
        else
            echo "$mark${by:+ $by}" > "$MARK"
        fi
    }
    if [ $rc != 0 ]; then
        case "$r" in
            *"is older than the installed"*) ;;
            *"needs HMG-API"*) back; done_with "HMG-API가 오래되어 분할화면을 넣지 못했습니다. HMG-API를 업데이트한 뒤 테마를 다시 설치하세요." ;;
            *) back; done_with "HMG 분할화면을 넣지 못했습니다. 테마는 정상 설치되었습니다." ;;
        esac
    fi
    if ! "$H" engine apply 2>&1; then
        back
        [ $new = yes ] && done_with "HMG 분할화면을 적용하지 못해 되돌렸습니다. 테마는 정상 설치되었습니다."
        done_with "HMG 분할화면 업데이트를 적용하지 못했습니다. HMG-API 앱에서 Apply changes를 눌러 주세요."
    fi
elif [ "$need_state_apply" = yes ]; then
    # 1.0.181: 분할 모듈 버전은 같지만 state.json 이 비었거나 누락된 상태(업그레이드·초기화 직후)라면 apply 로 상태를 복구한다.
    echo "K8 HMG split: state.json missing $ID, re-applying"
    "$H" engine apply 2>&1 || true
fi
save "$who $ver"
[ -f "$M/.disabled" ] && { echo "K8 HMG split: turned off by the owner, left off"; exit 0; }

# HMG-API runs hooks only with a map that fits this car and was checked on it. Most Korean cars ship with
# an unchecked map, and the K8 (GL3) with none: its map is made from the car's own files.
map=$("$H" engine map 2>&1)
echo "$map"
case "$map" in
    *", hooks on"*) done_with "HMG 분할화면 준비가 끝났습니다. 시동을 껐다가 다시 켜 주세요." ;;
    "hook map: none"*|"hook map: mismatch"*)
        # Only for the firmware the module was made on. On another one (261103) the hooks stay off and the
        # theme's own split panel is used, as before.
        product=$(getprop ro.build.product)
        case "$product" in
            *.260902) ;;
            *) done_with "이 차 소프트웨어는 HMG 분할화면을 아직 지원하지 않아 테마 분할화면을 씁니다." ;;
        esac
        say "이 차에 맞는 HMG 지도를 만드는 중입니다 (약 1분). 시동을 끄지 마세요"
        "$H" engine map-car --write 2>&1 ;;
esac
say "HMG 지도가 이 차에 맞는지 확인하는 중입니다. 시동을 끄지 마세요"
if "$H" engine verify-map 2>&1; then
    done_with "HMG 분할화면 준비가 끝났습니다. 시동을 껐다가 다시 켜 주세요."
fi
done_with "HMG 지도가 이 차와 맞지 않아 테마 분할화면을 씁니다."
