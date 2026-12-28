# K8 ccNC 홈 테마 — 차 방문 한 번에 돌리기 (PC PowerShell, 묻지 않고 끝까지 진행).
#
#   1) 연결·지금 설치된 테마 버전
#   2) 겹침 확인: Now Playing 오버레이 앱, ccNC 오버레이(서개모) 모듈 — 경고만 하고 끄지 않는다
#   3) 최신 테마 NEMESIS 묶음 설치(adb push → nemesis install --update, 사용자 승인 2026-11-23)
#      이미 같은 버전이고 도우미 소켓이 살아 있으면 건너뛴다(-Force 로 다시 설치)
#   4) 도우미 소켓(k8home.keys) 확인 + 도우미 권한(순정 내비 로그를 읽을 수 있는 gid/그룹인지, test130)
#   5) 읽기만: 순정 글꼴(이름·위치), 고음/중음/저음 순정 키, 테마 화면 사진 1장
#   6) 손으로 볼 항목 목록을 출력
#   -Watch: 위 다음에 테마 로그(곡 넘기기·팝업·사운드)를 화면과 파일에 계속 남긴다(Ctrl+C 로 끝).
#
# 하지 않는 것: setprop(특히 persist.service.adb.tcp.enable), 설정 값 쓰기, 사운드 쓰기, 모듈 끄기/지우기.
# 결과: private/vehicle/visit-<시각>/ (커밋하지 않는 폴더). 차 주소는 여기에 적지 않는다.
# 주소: -Serial ip:5555 / 환경변수 K8_ADDR / private/k8-addr / 연결된 기기 하나 자동 선택.
param(
  [string]$Serial = '',
  [string]$Version = '',
  # -Package: 설치할 묶음을 직접 지정(내 차 전용 진단 묶음 private/drive-reports/owner-car 용)
  [string]$Package = '',
  [switch]$Force,
  [switch]$Watch,
  # -Collect: 시스템 파일·설정·상태 전체를 읽어 온다(tools/car_collect.ps1, 읽기 전용, 수 분~수십 분)
  [switch]$Collect,
  # -States: -Collect 때 화면 상태별(테마 홈·내비·분할·5W 홈) 기록을 Enter 로 하나씩 남긴다
  [switch]$States,
  # -Record 초: 차 데이터 녹화(tools/k8_replay.cjs, 테마가 받는 값만 읽음) → private/replay/visit-<시각>.json, 에뮬레이터에서 재생
  [int]$Record = 0,
  # -NaviEngine: 순정 내비 지도 엔진·스타일 파일 읽기 전용 수집(tools/car_navi_engine.ps1, 홈 지도 2D 연구용)
  [switch]$NaviEngine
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
  if (@($devs).Count -ne 1) { Write-Output "기기를 하나로 정할 수 없음: $($devs -join ', ')  (-Serial ip:5555 지정)"; exit 2 }
  $Serial = @($devs)[0]
}
if ((& $adb -s $Serial get-state 2>$null) -ne 'device') { Write-Output "연결 실패: $Serial (차 시동·무선 adb 확인)"; exit 3 }

# 설치할 버전: -Version 또는 tools/build_nemesis.py 의 HOME_PACKAGE_VERSION
if (-not $Version) {
  $m = Select-String -Path (Join-Path $PSScriptRoot 'build_nemesis.py') -Pattern 'HOME_PACKAGE_VERSION = "([^"]+)"' | Select-Object -First 1
  if ($m) { $Version = $m.Matches[0].Groups[1].Value }
}
# 묶음 위치: 저장소 deliverables\검수전(1.0.5x~) 또는 네메시스\deliverables\검수전, 이름 Gen5W-/K8- 둘 다
$usbZip = $null
foreach ($d in @((Join-Path $root 'deliverables\검수전'), (Join-Path (Split-Path -Parent (Split-Path -Parent $root)) 'deliverables\검수전'))) {
  foreach ($n in @("Gen5W-ccNC-Home-NEMESIS-$Version-USB.zip", "K8-ccNC-Home-NEMESIS-$Version-USB.zip")) {
    if (-not $usbZip -and (Test-Path -LiteralPath (Join-Path $d $n))) { $usbZip = Join-Path $d $n }
  }
}
if (-not $usbZip) { $usbZip = Join-Path $root "deliverables\검수전\Gen5W-ccNC-Home-NEMESIS-$Version-USB.zip" }

if ($Package) { $usbZip = (Resolve-Path -LiteralPath $Package -ErrorAction Stop).Path }

$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$out = Join-Path $root "private\vehicle\visit-$stamp"
New-Item -ItemType Directory -Force -Path $out | Out-Null
function Sh([string]$cmd) { return (& $adb -s $Serial shell $cmd 2>&1 | Out-String) -replace "`r", '' }
function Save([string]$name, [string]$cmd) {
  $text = Sh $cmd
  [IO.File]::WriteAllText((Join-Path $out $name), $text, [Text.UTF8Encoding]::new($false))
  return $text
}
function Say([string]$t) { Write-Output $t; Add-Content -Path (Join-Path $out '00-요약.txt') -Value $t -Encoding UTF8 }
function Installed() {
  $v = (Sh 'dumpsys package io.github.k8home') -split "`n" | Select-String 'versionName=' | Select-Object -First 1
  if ($v) { return ($v.ToString() -replace '.*versionName=', '').Trim() } return ''
}
function SocketUp() { return [bool]((Sh 'cat /proc/net/unix') -match 'k8home\.keys') }

Say "차 방문 시작 $stamp  설치할 버전 $Version"

# 1) 지금 상태
$before = Installed
Say ("1) 지금 테마: " + ($(if ($before) { $before } else { '설치 안 됨' })) + " · 도우미 소켓: " + ($(if (SocketUp) { '있음' } else { '없음' })))

# 2) 겹침 확인(경고만)
$pk = Save '20-packages.txt' 'pm list packages'
$np = ($pk -split "`n") | Where-Object { $_ -match 'nowplaying|k8np' }
$mods = Save '21-nemesis-apps.txt' 'ls /data/nemesis/apps 2>&1; ls /data/nemesis 2>&1'
Say ("2) Now Playing 앱: " + ($(if ($np) { ($np -join ', ').Trim() + '  ← 켜져 있으면 하단바가 겹칠 수 있음' } else { '없음' })))
$seo = ($mods -split "`n") | Where-Object { $_ -match 'ccnc|seogaemo|overlay|k8np' }
Say ("   NEMESIS 모듈(오버레이 후보): " + ($(if ($seo) { ($seo -join ', ').Trim() + '  ← 같은 기능이면 겹침 확인' } else { '안 보임(읽기 권한이 없을 수도 있음)' })))

# 3) 설치
if (-not $Force -and $before -eq $Version -and (SocketUp)) {
  Say "3) 이미 $Version 이고 도우미도 살아 있어 설치를 건너뜀(-Force 로 다시)"
} elseif (-not (Test-Path $usbZip)) {
  Say "3) 설치 묶음이 없음: $usbZip  → 설치 건너뜀"
} else {
  Add-Type -AssemblyName System.IO.Compression.FileSystem
  $inner = "k8home.install-$Version.zip"
  $tmp = Join-Path $env:TEMP $inner
  $zip = [IO.Compression.ZipFile]::OpenRead($usbZip)
  try {
    $entry = $zip.Entries | Where-Object { $_.FullName -eq "packages/$inner" } | Select-Object -First 1
    if ($entry) { [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $tmp, $true) }
  } finally { $zip.Dispose() }
  if (-not (Test-Path $tmp)) { Say "3) 묶음 안에 packages/$inner 가 없음 → 설치 건너뜀" }
  else {
    & $adb -s $Serial push $tmp "/data/local/tmp/$inner" 2>&1 | Out-Null
    $res = Save '30-install.txt' "nemesis install --update /data/local/tmp/$inner; echo exit=`$?; rm /data/local/tmp/$inner"
    Remove-Item $tmp -Force
    Start-Sleep -Seconds 3
    $after = Installed
    Say ("3) 설치: " + ($(if ($after -eq $Version) { "성공 → $after" } else { "확인 필요(지금 $after) · 30-install.txt 참고" })))
  }
}

# 4) 도우미 소켓
$up = $false
for ($i = 0; $i -lt 10 -and -not $up; $i++) { if (SocketUp) { $up = $true } else { Start-Sleep -Seconds 2 } }
Say ("4) 도우미 소켓 k8home.keys: " + ($(if ($up) { '있음(곡 넘기기 준비됨)' } else { '없음 → 재시동 후 다시 확인, 30-install.txt·logcat 확인' })))
# 4-1) 도우미 권한(test130): 순정 내비(u0_a19)의 ExSL 로그를 읽어야 경로 선택·좌표 찍기·하위 화면을 안다.
#      커널 로거는 gid 나 보조 그룹에 log(1007)가 없으면 남의 로그를 숨긴다. adb 로 설치한 직후엔 adb 셸의 log 그룹을
#      물려받아 늘 "가능"으로 나오므로(예전 버그가 숨던 이유), 시동을 껐다 켠 뒤 다시 돌려 확인한다.
Start-Sleep -Seconds 4   # 업데이트 직후 앞 도우미가 스스로 끝나고 새 도우미가 다시 실행될 때까지
$hp = [regex]::Matches((Sh "grep -l 'io.github.k8home.helper.KeyHelpe[r]' /proc/[0-9]*/cmdline 2>/dev/null"), '/proc/(\d+)/cmdline') | ForEach-Object { $_.Groups[1].Value }
if (-not $hp) { Say '   도우미 권한: 도우미 프로세스를 못 찾음' }
foreach ($p in $hp) {
  $st = Sh "cat /proc/$p/status"
  $uid = (([regex]::Match($st, 'Uid:\s+(\d+)\s+(\d+)')).Groups[2].Value)
  $gid = (([regex]::Match($st, 'Gid:\s+(\d+)\s+(\d+)')).Groups[2].Value)
  $groups = (([regex]::Match($st, 'Groups:[ \t]*([^\n]*)')).Groups[1].Value).Trim()
  $ok = ($gid -eq '1007') -or ((' ' + $groups + ' ') -match ' 1007 ')
  Say ("   도우미 권한(pid $p): uid=$uid gid=$gid groups=" + ($(if ($groups) { $groups } else { '-' })) + ' → ' +
    ($(if ($ok) { '순정 내비 로그 읽기 가능(경로 선택·좌표 찍기 됨)' } else { '순정 내비 로그 못 읽음 → 경로 선택·좌표 찍기 안 나옴(test130 이상 필요)' })))
}
Save '40-helper-creds.txt' "logcat -d -v time -s K8KeyHelper" | Out-Null

# 5) 읽기만
Save '50-fonts-dir.txt' 'ls -l /system/fonts' | Out-Null
Save '51-fonts-xml.txt' 'cat /system/etc/system_fonts.xml; echo ===; cat /system/etc/fallback_fonts.xml; echo ===; cat /system/etc/fonts.xml 2>/dev/null' | Out-Null
$ff = Save '52-fonts-elsewhere.txt' 'ls -lR /system/app /system/priv-app /system/vendor 2>/dev/null | grep -iE "\.(ttf|otf|ttc)$"'
$fd = Sh 'ls /system/fonts'
$kor = ($fd -split "`n") | Where-Object { $_ -match '(?i)kr|ko|hyundai|kia|hmg|nanum|sandoll|yoon|cjk|harmony|signature' }
Say ("5) 글꼴: /system/fonts 에 한글 후보 " + ($(if ($kor) { ($kor -join ', ').Trim() } else { '없음' })) + " · 앱 안 글꼴 파일 " + (@(($ff -split "`n") | Where-Object { $_.Trim() }).Count) + "개(52-fonts-elsewhere.txt)")
$tone = Save '53-sound-keys.txt' 'for k in treble middle bass; do for u in _USER_1 _USER_2 _GUEST; do for ns in system global secure; do v=$(settings get $ns hkmc_sndset_$k$u 2>/dev/null); [ "$v" != "null" ] && [ -n "$v" ] && echo "$ns hkmc_sndset_$k$u=$v"; done; done; done'
Say ("   고음/중음/저음 순정 키: " + (($tone -split "`n" | Where-Object { $_.Trim() }) -join ' · '))
& $adb -s $Serial shell 'am start -W -n io.github.k8home/.HomeActivity' | Out-Null
Start-Sleep -Seconds 3
& $adb -s $Serial shell 'screencap -p /sdcard/k8visit.png' | Out-Null
& $adb -s $Serial pull /sdcard/k8visit.png (Join-Path $out '55-theme-home.png') 2>&1 | Out-Null
& $adb -s $Serial shell 'rm /sdcard/k8visit.png' | Out-Null

if ($Record -gt 0) {
  $node = Join-Path $env:LOCALAPPDATA 'k8-tools\node\node.exe'
  if (-not (Test-Path $node)) { $node = 'node' }
  Say "   차 데이터 녹화 $Record 초(그동안 음악·내비·USB 화면을 평소처럼 쓰면 같이 담김)…"
  & $node (Join-Path $PSScriptRoot 'k8_replay.cjs') record --serial $Serial --seconds $Record --name ("visit-" + $stamp) 2>&1 | ForEach-Object { Say ("   " + $_) }
}
if ($NaviEngine) {
  Say '   순정 내비 지도 엔진·스타일 수집(읽기 전용) → navi-engine 폴더'
  & (Join-Path $PSScriptRoot 'car_navi_engine.ps1') -Serial $Serial -Out (Join-Path $out 'navi-engine') 2>&1 | ForEach-Object { Say ("   " + $_) }
}

$sec = [int]((Get-Date) - $started).TotalSeconds
Say "자동 단계 끝($sec 초). 결과: $out"
Say ''
Say '손으로 볼 것(test81 분할 칸 → test78~80 → test70·71, docs/AI_HANDOFF.md 맨 위). -Watch 로 로그를 켜 두고 하면 원인이 같이 남는다:'
@(
  'R1. 경로 선택(test130): 반드시 시동을 껐다 켠 뒤(설치 직후 말고) 목적지 검색 → 경로 선택 화면에서 하단바 가운데',
  '    안내 시작·경유지 추가·경로 탐색 옵션 3버튼 → 안내 시작 눌러 동작 (로그 K8HomeNavBar "navi state -> route-sel",',
  '    K8KeyHelper "creds ... otherAppLogs=yes"; "exsl BLIND" 가 보이면 도우미가 내비 로그를 못 읽는 것). 지도 한 점 눌러 좌표 찍기 4버튼도 같이',
  'S1. 분할: 내비 지도에서 분할 열기(오른쪽 손잡이) → 우리 하단바가 내려가지 않고 그대로 있는지',
  'S2. 분할: 오른쪽(1280~1920)에 우리 분할 칸(앨범, 불투명)이 순정 분할 칸을 덮는지 — 순정 칸이 위에 보이면 실패, 사진',
  'S3. 분할: 칸을 위로 밀면 가사, 아래로 밀면 앨범 (오른쪽 끝 세로 점이 따라 바뀜, 진행선에 동그라미 없음)',
  'S4. 분할: 이전·재생/일시정지·다음 누름 → 곡·표지·진행선 바뀜',
  'S5. 분할: 블루투스 / 멜론 / 지니 각각 위 왼쪽 음원 이름(블루투스 오디오·멜론·지니 뮤직)',
  'S6. 분할 닫기(순정 ▶) → 우리 칸 사라지고 지도 전체·하단바 정상',
  'S7. 분할 중 하위 화면(검색) 들어갔다 오기 → 들어가면 칸·하단바가 검색을 가리지 않고, 돌아오면 다시 붙는지',
  '    (로그 K8HomeNavBar 의 split 줄, split-ready / split-page:<n>)',
  'T80. 미디어 하단 가운데 꾹 → 5칸 편집(멜론·지니·유튜브) 재시작 뒤 유지 / 멜론·지니 곡 정보·표지',
  'T79. 내비·음악에서 홈 키 → 지도가 카드보다 먼저 보이지 않음, 페이드 뒤 지도 움직임',
  'T78. 길안내 중 지도 터치 20번 하단바 유지 / 목적지 설정 직후 1~2초 안에 남은 시간 / 음성 명령 뒤 하단바 (K8StockRoute)',
  ' 1. 하단바: 음성 명령으로 목적지 → 하단바 있음 / 순정 5W 홈에서 내비 → 하단바 있음 / MAP 버튼 → 하단바 있음',
  ' 2. 하단바: 길안내 중 지도 이동·확대 → 하단바 그대로 (사라지면 로그 "end session at line N")',
  ' 3. 좌표 찍기: 지도 한 점 누름 → 1~3초 뒤 하단바 가운데에 목적지 설정·위치 저장 등 → 목적지 설정 눌러 동작',
  '    (로그 "pick scan -> ...", 도우미 keys.log 의 "texts 0" 이면 순정 단추가 그림이라 이 방식 불가)',
  ' 4. 검색: 하단바 "목적지 검색" → 검색 → 길안내 없이 뒤로 → 하단바 다시 붙음',
  ' 5. 표지: 곡 넘김 5번·같은 앨범 연속·테마 재시작 직후 (로그 "cover ... after Nms", "no cover after 60s")',
  ' 6. 로딩 표시: 홈 복귀 때 지도 칸, 곡 넘길 때 앨범 칸 띠가 표지 오면 사라짐',
  ' 7. CarPlay(아이폰 있을 때만): 연결 → Android Auto 타일이 Apple CarPlay 로 → 눌러 CarPlay 화면 (로그 "projection status")',
  ' 8. 랙: 곡 넘김·홈 복귀·지도 누름 때 버벅임 (top -t 로 k8-album-art·k8-cover-save)',
  ' 9. 끝나기 전: 테마 설정 › 진단 로그 USB 저장 한 번 (아래 70-helper-keys.log 도 자동으로 받음)',
  '10. 홈 지도 색: 낮이면 테마 홈 지도 카드가 흰 지도인지 검은 지도인지 (-Collect -States 의 6번 사진으로 남음)'
) | ForEach-Object { Say $_ }
if ($Collect) {
  Say ''
  Say '데이터 전체 수집(읽기 전용) 시작 → collect 폴더'
  $collectArgs = @{ Serial = $Serial; Out = (Join-Path $out 'collect') }
  if ($States) { $collectArgs.States = $true }
  & (Join-Path $PSScriptRoot 'car_collect.ps1') @collectArgs
}
# 도우미 로그(좌표 찍기 스캔·CarPlay 실행 결과). system 소유라 못 읽으면 건너뛴다. 차 sh 엔 tail 이 없어 PC 에서 자른다.
function SaveTail([string]$name, [string]$cmd, [int]$last = 400) {
  $lines = (Sh $cmd) -split "`n"
  if ($lines.Count -gt $last) { $lines = $lines[($lines.Count - $last)..($lines.Count - 1)] }
  [IO.File]::WriteAllText((Join-Path $out $name), ($lines -join "`n"), [Text.UTF8Encoding]::new($false))
}
SaveTail '70-helper-keys-before.log' 'cat /data/nemesis/logs/k8home.keys/keys.log 2>&1' 400

if ($Watch) {
  $log = Join-Path $out '60-logcat.txt'
  Say ''
  Say "로그 보는 중(Ctrl+C 로 끝): $log"
  try {
    & $adb -s $Serial logcat -v time -s K8KeyHelper:* K8HomeKeys:* K8HomePopup:* K8Sound:* K8Settings:* K8HomeNavBar:* K8HomeBoot:* K8HomeCover:* K8HomeCorners:* K8HomeMap:* K8Map2d:* K8Home:* K8StockRoute:* K8Lyrics:* K8Radio:* ActivityManager:W AndroidRuntime:E 2>&1 |
      ForEach-Object { $_; Add-Content -Path $log -Value $_ -Encoding UTF8 }
  } finally {
    # Ctrl+C 로 끝낼 때 이번 시험의 도우미 기록(좌표 찍기 스캔·CarPlay 실행)을 받는다.
    SaveTail '70-helper-keys-after.log' 'cat /data/nemesis/logs/k8home.keys/keys.log 2>&1' 400
    Write-Output "도우미 로그: $(Join-Path $out '70-helper-keys-after.log')"
  }
}
