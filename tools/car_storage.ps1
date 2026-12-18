# K8 ccNC — 차 /data 저장공간을 무엇이 쓰는지 읽기만 해서 보여 준다(지우지 않음).
#   powershell -ExecutionPolicy Bypass -File tools\car_storage.ps1 [-Serial ip:5555]
# 결과: private/vehicle/storage-<시각>/ (du 가 없거나 권한이 없으면 ls -lR 로 크기를 더한다)
param([string]$Serial = '')
$ErrorActionPreference = 'Continue'
$root = Split-Path -Parent $PSScriptRoot
$adb = Join-Path $env:USERPROFILE '.local\share\android-sdk\platform-tools\adb.exe'
if (-not (Test-Path $adb)) { $adb = 'adb' }
if (-not $Serial) { $Serial = $env:K8_ADDR }
$addrFile = Join-Path $root 'private\k8-addr'
if (-not $Serial -and (Test-Path $addrFile)) { $Serial = (Get-Content $addrFile -Raw).Trim() }
if ($Serial -match ':\d+$') { & $adb connect $Serial | Out-Null }
if ((& $adb -s $Serial get-state 2>$null) -ne 'device') { Write-Output "연결 실패: $Serial"; exit 3 }

$out = Join-Path $root ("private\vehicle\storage-" + (Get-Date -Format 'yyyyMMdd-HHmmss'))
New-Item -ItemType Directory -Force -Path $out | Out-Null
$utf8 = [Text.UTF8Encoding]::new($false)
function Sh([string]$cmd) { return (& $adb -s $Serial shell $cmd 2>&1 | Out-String) -replace "`r", '' }
function Save([string]$name, [string]$text) { [IO.File]::WriteAllText((Join-Path $out $name), $text, $utf8) }

Save '00-df.txt' (Sh 'id; df')
Write-Output (Sh 'df /data')

# 살펴볼 폴더(한 단계 아래 하위 폴더별 합계)
$dirs = @('/data/nemesis', '/data/nemesis/apps', '/data/nemesis/backup', '/data/nemesis/logs', '/data/nemesis/update',
          '/data/app', '/data/dalvik-cache', '/data/data', '/data/media/0', '/data/local/tmp', '/data/log', '/data/tombstones',
          '/data/anr', '/data/system/dropbox')
$rows = @()
$report = New-Object System.Collections.Generic.List[string]
foreach ($d in $dirs) {
  $ls = Sh "ls -lR $d 2>/dev/null"
  Save ('ls-' + ($d.Trim('/') -replace '/', '_') + '.txt') $ls
  $cur = $d; $sum = @{}; $total = [long]0
  foreach ($line in ($ls -split "`n")) {
    if ($line -match '^(/.*):$') { $cur = $Matches[1]; continue }
    # toolbox ls -l: perms owner group size date time name  (파일만)
    if ($line -match '^-\S+\s+\S+\s+\S+\s+(\d+)\s+\d{4}-\d\d-\d\d\s+\d\d:\d\d\s+(.+)$') {
      $size = [long]$Matches[1]; $total += $size
      $rel = $cur.Substring([Math]::Min($d.Length, $cur.Length)).TrimStart('/')
      $top = if ($rel) { ($rel -split '/')[0] + '/' } else { $Matches[2] }
      if (-not $sum.ContainsKey($top)) { $sum[$top] = [long]0 }
      $sum[$top] += $size
    }
  }
  $rows += [pscustomobject]@{ Dir = $d; MB = [math]::Round($total / 1MB, 1) }
  $top10 = $sum.GetEnumerator() | Sort-Object Value -Descending | Select-Object -First 10 |
    ForEach-Object { '    {0,8:N1} MB  {1}' -f ($_.Value / 1MB), $_.Key }
  $report.Add(("{0}  합계 {1:N1} MB (읽힌 것만)" -f $d, ($total / 1MB)))
  foreach ($t in @($top10)) { if ($t) { $report.Add($t) } }
}
Save '10-큰것.txt' ($report -join "`n")
$rows | Sort-Object MB -Descending | Format-Table -AutoSize | Out-String | Write-Output
Write-Output "자세히: $out\10-큰것.txt (읽기 권한이 없는 폴더는 0 으로 보일 수 있음)"
