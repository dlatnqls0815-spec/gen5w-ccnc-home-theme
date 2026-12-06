# 가사 USB 만들기 제거: 바로가기와 프로그램을 지운다. -All 이면 로그인 정보·받아 둔 가사·설정까지 지운다.
param([switch]$All, [switch]$NoShortcut)
$ErrorActionPreference = 'Stop'
$local = (Resolve-Path -LiteralPath $env:LOCALAPPDATA).ProviderPath
$toolsDir = Join-Path $local 'k8-tools'
$home2 = Join-Path $toolsDir 'lyrics-usb'
$app = Join-Path $home2 'app'
foreach ($dir in @($toolsDir, $home2, $app)) {
  if ((Test-Path -LiteralPath $dir) -and
      ((Get-Item -LiteralPath $dir -Force).Attributes -band [IO.FileAttributes]::ReparsePoint)) {
    throw "폴더가 다른 위치를 가리켜 제거를 중단합니다: $dir"
  }
}
$launcher = '"' + (Join-Path $app 'lyrics_usb_app.cjs') + '"'
$profileArgs = @(
  '--user-data-dir=' + (Join-Path $home2 'profile')
  '--user-data-dir=' + (Join-Path $home2 'ui-profile')
)
Get-CimInstance Win32_Process -Filter "Name='node.exe' OR Name='msedge.exe'" -ErrorAction SilentlyContinue |
  Where-Object {
    $line = $_.CommandLine
    if ($line) {
      if ($_.Name -eq 'node.exe') { $line.IndexOf($launcher, [StringComparison]::OrdinalIgnoreCase) -ge 0 }
      else { $profileArgs | Where-Object { $line.IndexOf($_, [StringComparison]::OrdinalIgnoreCase) -ge 0 } | Select-Object -First 1 }
    }
  } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
if (-not $NoShortcut) {
  foreach ($dir in @([Environment]::GetFolderPath('Desktop'), [Environment]::GetFolderPath('Programs'))) {
    $p = Join-Path $dir '가사 USB 만들기.lnk'
    if (Test-Path -LiteralPath $p) { Remove-Item -LiteralPath $p -Force; Write-Host "지움: $p" }
  }
}
$target = if ($All) { $home2 } else { $app }
if (Test-Path -LiteralPath $target) { Remove-Item -LiteralPath $target -Recurse -Force; Write-Host "지움: $target" }
Write-Host '제거 완료'
