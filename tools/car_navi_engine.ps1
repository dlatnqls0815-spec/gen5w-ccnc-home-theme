# K8 ccNC 홈 테마 — 순정 내비 지도 엔진·스타일 파일 가져오기 (읽기 전용, PC PowerShell)
#
# 목적: 홈 지도 2D·건물명·ccNC 경로선 연구(docs/홈지도-2D-연구.md).
#   홈 지도 칸(Front_Widget)은 늘 BIRDVIEW·200m·경로 스타일 home_kia 로 그려지는데, 이걸 정하는
#   엔진(libExSLNavi.so·libExSLAndroidJNI.so)과 스킨·스타일 파일이 PC 에 없다.
#   순정 내비(d/f.smali NaviLoading)는 <내비 폴더>/BIN/G40/ 에서 엔진을 불러오고,
#   스킨·스타일은 DATA/NATION/KOR/SKIN · GOOGLESDKNAVI_RES(STYLE_KEY_ID.db 등)에 있다(실차 로그 경로).
# 하는 것: ls 와 adb pull 만. /storage/navi 는 읽기 전용(ro) 파티션이라 차에 쓰는 것이 없다.
# 안 가져오는 것: 지도 본 데이터(수 GB), DEM.BIN(지형), 음성(SOUND) — 목록(navi-ls-lR.txt)에만 남긴다.
# 결과: private/vehicle/navi-engine-<시각>/ (커밋 안 함). 끝에 home_kia 등 단어가 든 파일을 요약에 적는다.
# 쓰는 법:
#   powershell -ExecutionPolicy Bypass -File tools\car_navi_engine.ps1          (단독)
#   powershell -ExecutionPolicy Bypass -File tools\car_visit.ps1 -NaviEngine    (차 방문 때 같이)
#   -Serial ip:5555 · -Out 폴더 · -MaxMB 파일 하나 최대 크기(기본 300) · -NaviRoot 시험용 경로
param(
  [string]$Serial = '',
  [string]$Out = '',
  [string]$NaviRoot = '/storage/navi/navi',
  [int]$MaxMB = 300,
  # -DecodedOnly: 0) 내비 앱이 풀어 둔 엔진(/data/data/com.mnsoft.navi/BIN)만 보고 끝낸다(1~2분)
  [switch]$DecodedOnly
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

if (-not $Out) { $Out = Join-Path $root ("private\vehicle\navi-engine-" + (Get-Date -Format 'yyyyMMdd-HHmmss')) }
New-Item -ItemType Directory -Force -Path $Out | Out-Null
$utf8 = [Text.UTF8Encoding]::new($false)
function Sh([string]$cmd) { return (& $adb -s $Serial shell $cmd 2>&1 | Out-String) -replace "`r", '' }
function Say([string]$t) { Write-Output $t; Add-Content -Path (Join-Path $Out '00-요약.txt') -Value $t -Encoding UTF8 }

Say "순정 내비 엔진·스타일 수집 시작 $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss') ($NaviRoot) → $Out"

# 0) 풀린 엔진. /storage/navi 의 enc_*.so 는 암호화(2026-12-17 확인)이고, 내비 앱이 켜질 때
#    decodeNaviBinary()(b/i.smali fK, libUSBEncdecjni checktccAES128)가 /data/data/com.mnsoft.navi/BIN/ 에 풀어 두고 그걸 불러온다.
#    adb 셸이 그 폴더를 읽을 수 있으면 받는다(읽기만). 못 읽으면 권한 정보만 남긴다.
$decDir = '/data/data/com.mnsoft.navi/BIN'
$decInfo = Sh "id; echo ---; cat /oem_data/map_index.cfg 2>&1; echo ---; ls -ld /data/data/com.mnsoft.navi $decDir 2>&1; ls -lR $decDir 2>&1"
[IO.File]::WriteAllText((Join-Path $Out 'decoded-ls.txt'), $decInfo, $utf8)
$decSo = @((Sh "ls $decDir/G40/*.so $decDir/G45/*.so $decDir/*.so 2>/dev/null") -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -like '*.so' })
if ($decSo.Count -eq 0) {
  Say "   풀린 엔진: 못 봄(권한 없음 또는 없음) → decoded-ls.txt 확인"
} else {
  $decOut = Join-Path $Out 'decoded'
  New-Item -ItemType Directory -Force -Path $decOut | Out-Null
  foreach ($r in $decSo) {
    $leaf = ($r -replace '^.*/BIN/', '') -replace '/', '_'
    Push-Location $decOut
    try { & $adb -s $Serial pull $r $leaf 2>&1 | Out-Null } finally { Pop-Location }
    $p = Join-Path $decOut $leaf
    if ((Test-Path $p) -and (Get-Item $p).Length -gt 0) {
      $head = [IO.File]::ReadAllBytes($p)[0..3]
      $elf = ($head[0] -eq 0x7f -and $head[1] -eq 0x45 -and $head[2] -eq 0x4c -and $head[3] -eq 0x46)
      Say ("   풀린 엔진 받음: $leaf " + [math]::Round((Get-Item $p).Length / 1MB, 1) + " MB · " + ($(if ($elf) { 'ELF(풀림)' } else { '여전히 암호?' })))
    } else { Say "   풀린 엔진 못 받음(권한?): $r" }
  }
}
if ($DecodedOnly) { Say ("끝(" + [int]((Get-Date) - $started).TotalSeconds + "초)."); exit 0 }

if (-not (Sh "ls -d $NaviRoot 2>/dev/null").Trim()) {
  Say "   $NaviRoot 이 없거나 읽을 수 없음 → 건너뜀(에뮬레이터·다른 기기면 정상)"
  exit 0
}

# 1) 전체 목록(텍스트). 지도 데이터는 받지 않아도 어떤 파일이 있는지는 PC 에서 볼 수 있게.
$lsText = Sh "ls -lR $NaviRoot 2>&1"
[IO.File]::WriteAllText((Join-Path $Out 'navi-ls-lR.txt'), $lsText, $utf8)
[IO.File]::WriteAllText((Join-Path $Out 'navi-mount.txt'), (Sh 'cat /proc/mounts | grep navi; df 2>/dev/null | grep navi'), $utf8)

# 2) 받을 곳: 폴더, 하위 폴더 포함 여부, 파일 하나 최대 MB
$rules = @(
  @{ Dir = "$NaviRoot/BIN"; Sub = $true; Max = $MaxMB },                              # 엔진 .so·설정
  @{ Dir = "$NaviRoot/DATA/NATION/KOR/SKIN"; Sub = $false; Max = $MaxMB },             # 테마 스킨(.skn·THEME_IMAGE.bin)
  @{ Dir = "$NaviRoot/DATA/NATION/KOR/GOOGLESDKNAVI_RES"; Sub = $false; Max = $MaxMB }, # STYLE_KEY_ID.db·SYMBOL_CODE.db
  @{ Dir = "$NaviRoot"; Sub = $false; Max = $MaxMB },                                  # HKMC_Navi.apk 등 맨 위 파일
  @{ Dir = "$NaviRoot/DATA/NATION/KOR"; Sub = $false; Max = 50 }                       # VDEMODULE.bin 등 작은 설정
)
$files = New-Object System.Collections.ArrayList
$cur = ''
foreach ($ln in ($lsText -split "`n")) {
  $line = $ln.TrimEnd("`r")
  if ($line -match '^(/.+):$') { $cur = $Matches[1]; continue }
  if ($line -notmatch '^-[rwxstST-]{9}\s+\S+\s+\S+\s+(\d+)\s+\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}\s+(.+)$') { continue }
  $size = [long]$Matches[1]; $name = $Matches[2]
  foreach ($r in $rules) {
    $hit = ($cur -eq $r.Dir) -or ($r.Sub -and $cur.StartsWith($r.Dir + '/'))
    if (-not $hit) { continue }
    if ($size -gt ([long]$r.Max * 1MB)) { Say ("   크기 초과로 건너뜀: $cur/$name (" + [math]::Round($size / 1MB, 1) + ' MB)'); break }
    [void]$files.Add(@{ Remote = "$cur/$name"; Size = $size })
    break
  }
}
$totalMB = [math]::Round((($files | ForEach-Object { $_.Size } | Measure-Object -Sum).Sum) / 1MB, 1)
Say ("   받을 파일 " + $files.Count + "개, 약 $totalMB MB")

# 3) 받기. Windows adb pull 은 한글 절대경로에서 디렉터리 생성이 깨져 폴더에 들어가 파일 이름으로 받는다.
$filesDir = Join-Path $Out 'files'
$ok = 0; $fail = 0
foreach ($f in $files) {
  $rel = $f.Remote.Substring($NaviRoot.Length).TrimStart('/').Replace('/', '\')
  $dst = Join-Path $filesDir $rel
  $parent = Split-Path -Parent $dst
  New-Item -ItemType Directory -Force -Path $parent | Out-Null
  Push-Location $parent
  try { & $adb -s $Serial pull $f.Remote (Split-Path -Leaf $dst) 2>&1 | Out-Null } finally { Pop-Location }
  if ((Test-Path $dst) -and ((Get-Item $dst).Length -eq $f.Size)) { $ok++ } else { $fail++; Say "   못 받음(권한?): $($f.Remote)" }
}
Say "   받기: 성공 $ok · 실패 $fail"

# 4) 엔진 지문(버전 비교용)과 단어 찾기(100MB 이하 파일만, 바이트 그대로)
$words = @('home_kia', 'Front_Widget', 'BIRDVIEW', 'RouteStyle', 'traffic')
$latin1 = [Text.Encoding]::GetEncoding(28591)
$hits = @()
if (Test-Path $filesDir) {
  foreach ($item in (Get-ChildItem -Path $filesDir -Recurse -File)) {
    $rel = $item.FullName.Substring($filesDir.Length + 1)
    if ($item.Name -like '*.so') { Say ("   엔진 " + $rel + " md5 " + (Get-FileHash -Algorithm MD5 $item.FullName).Hash.ToLower()) }
    if ($item.Length -gt 100MB) { continue }
    $text = $latin1.GetString([IO.File]::ReadAllBytes($item.FullName))
    $found = @($words | Where-Object { $text.IndexOf($_, [StringComparison]::OrdinalIgnoreCase) -ge 0 })
    if ($found.Count) { $hits += ("   " + $rel + " : " + ($found -join ', ')) }
  }
}
Say ("   단어가 든 파일 " + $hits.Count + "개 (" + ($words -join ', ') + ")")
$hits | ForEach-Object { Say $_ }
Say ("끝(" + [int]((Get-Date) - $started).TotalSeconds + "초). 다음: docs/홈지도-2D-연구.md 의 'PC 에서 할 일'")
