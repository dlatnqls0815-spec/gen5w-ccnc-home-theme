@echo off
rem K8 ccNC one-shot USB maker. Double-click: runs the PowerShell part below (UTF-8).
powershell -NoProfile -ExecutionPolicy Bypass -Command "$env:K8_BAT='%~f0'; $s=[IO.File]::ReadAllText($env:K8_BAT,[Text.Encoding]::UTF8); iex $s.Substring($s.IndexOf('#PS'+'START'))"
echo.
pause
exit /b
#PSSTART
# ---- 여기부터 PowerShell ----
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$Version = '1.0.167'
$ZipName = "Gen5W-ccNC-AllInOne-NEMESIS-$Version-USB.zip"
$Url = "https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v$Version/$ZipName"
$Here = Split-Path -Parent $env:K8_BAT

function Say($t, $c = 'White') { Write-Host $t -ForegroundColor $c }
function Fail($t) { Say ''; Say "  [멈춤] $t" 'Red'; Say '  아무것도 바꾸지 않았어요. 창을 닫고 다시 해 보세요.' 'Red'; return }

Say ''
Say '  =============================================' 'Cyan'
Say "   K8 ccNC 홈 테마 한방 USB 만들기 ($Version)" 'Cyan'
Say '   테마 + 분할 + 홈 지도를 USB 하나에 넣어요' 'Cyan'
Say '   (NEMESIS 설치 차량 전용 · Windows PC용)' 'DarkCyan'
Say '  =============================================' 'Cyan'
Say ''

try {
  # 1) 한방 zip 찾기(없으면 받기)
  $zip = Get-ChildItem -Path $Here -Filter $ZipName -ErrorAction SilentlyContinue |
         Sort-Object LastWriteTime -Descending | Select-Object -First 1
  if ($zip) {
    Say "  1/4  같은 폴더의 파일을 써요: $($zip.Name)" 'Green'
    $zipPath = $zip.FullName
  } else {
    Say '  1/4  한방 파일을 인터넷에서 받는 중이에요 (약 179MB, 진행률이 표시돼요)...' 'Yellow'
    $zipPath = Join-Path $env:TEMP $ZipName
    $curl = Get-Command curl.exe -ErrorAction SilentlyContinue
    if ($curl) {
      & $curl.Source -L --fail --progress-bar -o $zipPath $Url
      if ($LASTEXITCODE -ne 0) { throw '다운로드에 실패했어요. 인터넷 연결을 확인한 뒤 다시 실행해 주세요.' }
    } else {
      [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
      Invoke-WebRequest -Uri $Url -OutFile $zipPath -UseBasicParsing
    }
    Say '       받기 끝!' 'Green'
  }

  # 2) USB 고르기
  if ($env:K8_USB_TEST_DIR) {
    $root = $env:K8_USB_TEST_DIR; $fs = 'FAT32'; $free = 1TB
    Say "  2/4  (시험) 폴더에 만들어요: $root" 'Yellow'
  } else {
    $disks = @(Get-WmiObject Win32_LogicalDisk -Filter 'DriveType=2')
    if ($disks.Count -eq 0) { Fail 'USB 가 안 보여요. USB 를 PC 에 꽂고 다시 실행하세요.'; return }
    if ($disks.Count -eq 1) { $d = $disks[0] } else {
      Say '  2/4  USB 가 여러 개예요. 쓸 USB 의 글자를 고르세요:' 'Yellow'
      foreach ($x in $disks) { Say ("       {0}  {1}  {2}  남은 공간 {3:N0}MB" -f $x.DeviceID, $x.VolumeName, $x.FileSystem, ($x.FreeSpace / 1MB)) }
      $pick = (Read-Host '       글자 입력 (예: E)').Trim().TrimEnd(':').ToUpper()
      $d = $disks | Where-Object { $_.DeviceID -eq "${pick}:" } | Select-Object -First 1
      if (-not $d) { Fail "$pick 드라이브를 못 찾았어요."; return }
    }
    $root = $d.DeviceID + '\'; $fs = $d.FileSystem; $free = [double]$d.FreeSpace
    Say ("  2/4  USB: {0}  {1}  {2}  남은 공간 {3:N0}MB" -f $d.DeviceID, $d.VolumeName, $fs, ($free / 1MB)) 'Green'
  }
  if ($fs -ne 'FAT32') {
    Fail "이 USB 는 $fs 형식이에요. 차는 FAT32 만 읽어요. 32GB 이하 USB 를 쓰시거나(64GB 이상은 Windows 기본 포맷에 FAT32 가 안 떠요), 탐색기 포맷 또는 Rufus 같은 FAT32 포맷 도구로 포맷한 뒤 다시 실행하세요. (포맷하면 USB 안의 파일이 지워져요)"
    return
  }
  if ($free -lt 400MB) { Fail 'USB 남은 공간이 400MB 보다 적어요. 공간을 비우고 다시 실행하세요.'; return }

  $ok = Read-Host "  $root 에 테마 파일을 넣을까요? (Y = 예)"
  if ($ok -notmatch '^[Yy예]') { Say '  취소했어요.' 'Yellow'; return }

  # 3) 원래 NEMESIS.data 는 백업 후 풀기
  $data = Join-Path $root 'NEMESIS.data'
  if (Test-Path $data) {
    $bak = Join-Path $root ('NEMESIS.data.bak-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
    Copy-Item $data $bak
    Say "  3/4  원래 있던 NEMESIS.data 는 $(Split-Path -Leaf $bak) 로 보관했어요." 'Yellow'
  }
  Say '  3/4  USB 에 넣는 중이에요 (1~3분)... USB 를 빼지 마세요.' 'Yellow'
  Add-Type -AssemblyName System.IO.Compression.FileSystem
  $z = [IO.Compression.ZipFile]::OpenRead($zipPath)
  try {
    foreach ($e in $z.Entries) {
      if (-not $e.Name) { continue }
      $dest = Join-Path $root ($e.FullName -replace '/', '\')
      $dir = Split-Path -Parent $dest
      if (-not (Test-Path $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
      [IO.Compression.ZipFileExtensions]::ExtractToFile($e, $dest, $true)
    }
  } finally { $z.Dispose() }

  # 4) 확인
  $txt = [IO.File]::ReadAllText($data)
  $need = @([regex]::Matches($txt, '(?m)^path=(.+)$') | ForEach-Object { $_.Groups[1].Value.Trim() })
  $miss = @($need | Where-Object { -not (Test-Path (Join-Path $root ($_ -replace '/', '\'))) })
  $map = Join-Path $root 'K8Home\map2d\k8map2d.pack'
  if ($need.Count -lt 1 -or $miss.Count -gt 0 -or -not (Test-Path $map)) { Fail ('확인 실패: ' + ($miss -join ', ')); return }
  Say "  4/4  확인 끝! 설치 목록 $($need.Count)개 + 홈 지도 자료가 들어갔어요." 'Green'
  Say ''
  Say '  ---------------- 이제 차에서 ----------------' 'Cyan'
  Say '   1. 차를 P 단에 두고 USB 를 꽂아요'
  Say '   2. NEMESIS → Package Store → USB'
  Say '   3. 88_ccNC_Theme 하나만 설치 (HMG-API 있는 차는 분할 위젯까지 자동, 1~2분)'
  Say '   4. [USB 꽂은 채로] 시동을 껐다가 완전히 꺼진 뒤 다시 켜요' 'Yellow'
  Say '   5. 설정 → ccNC 테마 설정 → 홈·대기 화면 → 홈 카드 → 홈 지도 직접 그리기 켜기'
  Say '   ★ "공용 저장 완료"가 뜰 때까지 USB 를 빼지 마세요! 완료 후 빼면 돼요.' 'Yellow'
  Say '  ---------------------------------------------' 'Cyan'
  Say '  PC 에서 USB 를 "안전하게 제거" 한 뒤 빼세요.' 'Yellow'
} catch {
  Fail $_.Exception.Message
}
