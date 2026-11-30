# K8 ccNC 홈 테마 — 차 데이터 한 번에 가져오기 (읽기 전용, PC PowerShell)
#
# 목적: 차에 다시 가지 않고 PC 에서 분석할 수 있게 시스템 파일·상태·설정을 통째로 가져온다.
#   A) 시스템 파일: /system 목록, build.prop, framework, app, priv-app, etc, lib, vendor, fonts, usr
#   B) 설정·속성: getprop, settings(system/secure/global) 전체, 패키지·기능·서비스 목록
#   C) 상태: 전체 dumpsys, 창·액티비티·SurfaceFlinger, logcat 전체 버퍼
#   D) 화면 상태별 기록(-States): 테마 홈 / 순정 내비 / 순정 분할 열림 / 순정 5W 홈 — 각 상태마다 사용자가
#      화면을 맞추고 Enter, 그때 창·액티비티·SurfaceFlinger·화면 사진을 남긴다(분할 폭·내비 창 크기 확인용).
#
# 하지 않는 것: setprop, settings put, am broadcast, 설치·삭제, 파일 쓰기(임시 화면 사진 1장 /sdcard 에 썼다 지움 제외).
# 결과: private/vehicle/collect-<시각>/ (커밋 안 함). VIN·MAC·IP 가 들어 있을 수 있으니 밖으로 보내지 않는다.
# 쓰는 법:
#   powershell -ExecutionPolicy Bypass -File tools\car_collect.ps1              (A·B·C, 묻지 않음)
#   powershell -ExecutionPolicy Bypass -File tools\car_collect.ps1 -States      (D 도: 화면 맞추고 Enter)
#   -SkipSystem: A(큰 파일 복사) 건너뜀 · -Serial ip:5555 · -Out 폴더 지정(car_visit.ps1 이 넘김)
param(
  [string]$Serial = '',
  [string]$Out = '',
  [switch]$States,
  [switch]$SkipSystem
)
$ErrorActionPreference = 'Continue'
$root = Split-Path -Parent $PSScriptRoot
$adb = Join-Path $env:USERPROFILE '.local\share\android-sdk\platform-tools\adb.exe'
if (-not (Test-Path $adb)) { $adb = 'adb' }
$started = Get-Date

if (-not $Serial) { $Serial = $env:K8_ADDR }
$addrFile = Join-Path $root 'private\k8-addr'
if (-not $Serial -and (Test-Path $addrFile)) { $Serial = (Get-Content $addrFile -Raw).Trim() }
if ($Serial -match ':\d+$') { & $adb connect $Serial | Out-Null }
if (-not $Serial) {
  $devs = & $adb devices | Select-String '\tdevice$' | ForEach-Object { ($_ -split "`t")[0] }
  if (@($devs).Count -ne 1) { Write-Output "기기를 하나로 정할 수 없음: $($devs -join ', ')  (-Serial 지정)"; exit 2 }
  $Serial = @($devs)[0]
}
if ((& $adb -s $Serial get-state 2>$null) -ne 'device') { Write-Output "연결 실패: $Serial"; exit 3 }

if (-not $Out) { $Out = Join-Path $root ("private\vehicle\collect-" + (Get-Date -Format 'yyyyMMdd-HHmmss')) }
New-Item -ItemType Directory -Force -Path $Out | Out-Null
$utf8 = [Text.UTF8Encoding]::new($false)
function Sh([string]$cmd) { return (& $adb -s $Serial shell $cmd 2>&1 | Out-String) -replace "`r", '' }
function Save([string]$name, [string]$cmd) {
  $path = Join-Path $Out $name
  New-Item -ItemType Directory -Force -Path (Split-Path -Parent $path) | Out-Null
  $text = Sh $cmd
  [IO.File]::WriteAllText($path, $text, $utf8)
  return $text
}
function Say([string]$t) { Write-Output $t; Add-Content -Path (Join-Path $Out '00-수집요약.txt') -Value $t -Encoding UTF8 }
function Elapsed() { return [int]((Get-Date) - $started).TotalSeconds }

Say "데이터 수집 시작 $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss') → $Out"

# ---- B) 설정·속성·목록 (작고 빠른 것부터: 중간에 끊겨도 핵심은 남게) ----
Save 'B/getprop.txt' 'getprop' | Out-Null
Save 'B/build.prop' 'cat /system/build.prop' | Out-Null
Save 'B/uname.txt' 'uname -a; cat /proc/version; cat /proc/cpuinfo; cat /proc/meminfo; df' | Out-Null
foreach ($ns in 'system', 'secure', 'global') {
  # 4.4 의 settings 명령엔 list 가 없을 수 있어 content query 를 같이 쓴다
  Save "B/settings-$ns.txt" "content query --uri content://settings/$ns 2>&1; echo ===list===; settings list $ns 2>&1" | Out-Null
}
Save 'B/packages-f.txt' 'pm list packages -f -i -u 2>&1 || pm list packages -f' | Out-Null
Save 'B/packages-disabled.txt' 'pm list packages -d' | Out-Null
Save 'B/features.txt' 'pm list features' | Out-Null
Save 'B/libraries.txt' 'pm list libraries' | Out-Null
Save 'B/permissions.txt' 'pm list permissions -g -f' | Out-Null
Save 'B/instrumentation.txt' 'pm list instrumentation' | Out-Null
Save 'B/service-list.txt' 'service list' | Out-Null
Save 'B/ps.txt' 'ps; echo ===; ps -t' | Out-Null
Save 'B/mounts.txt' 'cat /proc/mounts; echo ===; ls -l /dev/block/platform/*/by-name 2>&1' | Out-Null
Save 'B/data-readable.txt' 'ls -l /data 2>&1; ls -l /data/nemesis 2>&1; ls -l /data/system 2>&1; ls -l /mnt 2>&1; ls -l /mnt/bt_cover_art/0 2>&1' | Out-Null
Say "B) 설정·속성·목록 완료 ($(Elapsed)초)"

# ---- C) 지금 상태 ----
Save 'C/dumpsys-window.txt' 'dumpsys window' | Out-Null
Save 'C/dumpsys-window-windows.txt' 'dumpsys window windows' | Out-Null
Save 'C/dumpsys-window-policy.txt' 'dumpsys window policy' | Out-Null
Save 'C/dumpsys-activity.txt' 'dumpsys activity' | Out-Null
Save 'C/dumpsys-surfaceflinger.txt' 'dumpsys SurfaceFlinger' | Out-Null
Save 'C/dumpsys-package.txt' 'dumpsys package' | Out-Null
Save 'C/dumpsys-display.txt' 'dumpsys display' | Out-Null
Save 'C/dumpsys-uimode.txt' 'dumpsys uimode' | Out-Null
Save 'C/dumpsys-media.txt' 'dumpsys media.audio_flinger; dumpsys audio' | Out-Null
Save 'C/dumpsys-input.txt' 'dumpsys input' | Out-Null
Save 'C/dumpsys-gfxinfo-theme.txt' 'dumpsys gfxinfo io.github.k8home' | Out-Null
Say "C) 주요 상태 완료 ($(Elapsed)초) — 전체 dumpsys 받는 중(1~3분)"
Save 'C/dumpsys-all.txt' 'dumpsys' | Out-Null
Save 'C/logcat-main.txt' 'logcat -d -v time' | Out-Null
Save 'C/logcat-events.txt' 'logcat -d -v time -b events' | Out-Null
Save 'C/logcat-system.txt' 'logcat -d -v time -b system 2>&1' | Out-Null
Save 'C/logcat-radio.txt' 'logcat -d -v time -b radio 2>&1' | Out-Null
Say "C) 상태 완료 ($(Elapsed)초)"

# ---- A) 시스템 파일 ----
if ($SkipSystem) {
  Say 'A) 시스템 파일 복사 건너뜀(-SkipSystem)'
} else {
  Save 'A/system-ls-lR.txt' 'ls -lR /system 2>&1' | Out-Null
  $sysDir = Join-Path $Out 'A\system'
  New-Item -ItemType Directory -Force -Path $sysDir | Out-Null
  # 작은 것 → 큰 것 순서. Windows adb pull 은 한글 절대경로에서 디렉터리 생성이 깨져 상대경로로 받는다.
  # 디렉터리 안에 읽기 불가 파일이 하나라도 있으면 adb pull 이 중단되므로 그 경우엔 읽을 수 있는 파일만 개별 복사한다.
  $lsText = [IO.File]::ReadAllText((Join-Path $Out 'A\system-ls-lR.txt'), $utf8)
  function PullReadable([string]$sub) {
    $cur = ''
    $ok = 0; $skip = 0
    foreach ($ln in ($lsText -split "`n")) {
      $line = $ln.TrimEnd("`r")
      if ($line -match '^(/system.+):$') { $cur = $Matches[1]; continue }
      if (-not $cur.StartsWith("/system/$sub")) { continue }
      if ($cur.Length -gt ("/system/$sub").Length -and $cur[("/system/$sub").Length] -ne '/') { continue }
      if ($line -match '^-([rwxstST-]{9})\s+\S+\s+\S+\s+\d+\s+\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}\s+(.+)$') {
        $perm = $Matches[1]; $name = $Matches[2]
        if ($perm[6] -ne 'r') { $skip++; continue }
        $remote = "$cur/$name"
        $rel = $remote.Substring(8).Replace('/', '\') # strip /system/
        $dst = Join-Path $sysDir $rel
        if (Test-Path $dst) { $ok++; continue }
        $dstParent = Split-Path -Parent $dst
        New-Item -ItemType Directory -Force -Path $dstParent | Out-Null
        Push-Location $dstParent
        try {
          & $adb -s $Serial pull $remote (Split-Path -Leaf $dst) 2>&1 | Out-Null
          if (Test-Path $dst) { $ok++ }
        } finally { Pop-Location }
      }
    }
    return "fallback ok=$ok skip=$skip"
  }
  foreach ($d in 'xbin', 'etc', 'bin', 'priv-app', 'vendor', 'fonts', 'usr', 'framework', 'lib', 'app') {
    $exists = Sh "ls -d /system/$d 2>/dev/null"
    if (-not $exists.Trim()) { Say "   /system/$d 없음"; continue }
    $t0 = Get-Date
    Push-Location $sysDir
    try {
      $log = (& $adb -s $Serial pull "/system/$d" $d 2>&1 | Out-String)
    } finally {
      Pop-Location
    }
    if ($log -match 'Permission denied') {
      $fb = PullReadable $d
      $log += "`n$fb`n"
    }
    [IO.File]::WriteAllText((Join-Path $Out "A\pull-$d.log"), $log, $utf8)
    $n = @(Get-ChildItem -Recurse -File (Join-Path $sysDir $d) -ErrorAction SilentlyContinue).Count
    $mb = [math]::Round(((Get-ChildItem -Recurse -File (Join-Path $sysDir $d) -ErrorAction SilentlyContinue | Measure-Object Length -Sum).Sum) / 1MB, 1)
    $err = @(($log -split "`n") | Where-Object { $_ -match 'Permission denied|failed|error' }).Count
    Say ("A) /system/$d : 파일 $n 개, $mb MB, 오류 $err 줄, " + [int]((Get-Date) - $t0).TotalSeconds + "초")
  }
  Copy-Item (Join-Path $Out 'B\build.prop') (Join-Path $sysDir 'build.prop') -ErrorAction SilentlyContinue
}

# ---- D) 화면 상태별 기록 ----
function Snap([string]$tag) {
  $dir = "D/$tag"
  Save "$dir/window-windows.txt" 'dumpsys window windows' | Out-Null
  Save "$dir/window-policy.txt" 'dumpsys window policy' | Out-Null
  Save "$dir/activity-top.txt" 'dumpsys activity activities; dumpsys activity top' | Out-Null
  Save "$dir/surfaceflinger.txt" 'dumpsys SurfaceFlinger' | Out-Null
  Save "$dir/uimode.txt" 'dumpsys uimode' | Out-Null
  & $adb -s $Serial shell 'screencap -p /sdcard/k8collect.png' | Out-Null
  $snapDir = Join-Path $Out $dir
  New-Item -ItemType Directory -Force -Path $snapDir | Out-Null
  Push-Location $snapDir
  try {
    & $adb -s $Serial pull /sdcard/k8collect.png screen.png 2>&1 | Out-Null
  } finally {
    Pop-Location
  }
  & $adb -s $Serial shell 'rm /sdcard/k8collect.png' | Out-Null
  Say "D) $tag 기록함"
}
if ($States) {
  $steps = @(
    @('1-theme-home', '테마 홈 화면(지도 카드 보이게)'),
    @('2-navi-full', '순정 내비 전체 화면(분할 닫힘)'),
    @('3-navi-split', '순정 내비 + 순정 분할 열림(하단바 손잡이로 열기)'),
    @('4-navi-split-media', '분할 열린 채로 곡 넘기기 직후(순정 곡 알림 창이 보일 때)'),
    @('5-stock-5w-home', '순정 5W 홈 화면'),
    @('6-day-or-night', '지금 주간/야간 상태 그대로 테마 홈(낮에 한 번, 밤에 한 번이면 가장 좋음)')
  )
  foreach ($s in $steps) {
    $ans = Read-Host ("화면을 [" + $s[1] + "] 로 맞추고 Enter (건너뛰려면 s)")
    if ($ans -eq 's') { Say "D) $($s[0]) 건너뜀"; continue }
    Snap $s[0]
  }
} else {
  Snap '0-now'
}

Save 'C/logcat-after.txt' 'logcat -d -v time' | Out-Null
$mbAll = [math]::Round(((Get-ChildItem -Recurse -File $Out | Measure-Object Length -Sum).Sum) / 1MB, 1)
Say "수집 끝: $(Elapsed)초, 전체 $mbAll MB → $Out"
Say '다음: PC 에서 tools/odex_unquick.py + dexdump 로 분석(docs/AI_HANDOFF.md 맨 위 방법).'
