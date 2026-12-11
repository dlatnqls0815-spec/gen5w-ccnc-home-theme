# 가사 USB 만들기 설치: 프로그램을 %LOCALAPPDATA%\k8-tools\lyrics-usb\app 에 복사하고 바탕화면·시작 메뉴에 바로가기를 만든다.
#   배포 묶음: 설치.cmd 가 이 스크립트를 부른다(같은 폴더에 node\node.exe, node_modules\playwright-core 포함).
#   개발 PC : powershell -ExecutionPolicy Bypass -File tools\lyrics_usb_install.ps1  (Node·playwright 는 k8-tools 것을 씀)
param([switch]$NoShortcut, [string]$Target = '')
$ErrorActionPreference = 'Stop'
$src = $PSScriptRoot
$app = [IO.Path]::GetFullPath($(if ($Target) { $Target } else { Join-Path $env:LOCALAPPDATA 'k8-tools\lyrics-usb\app' }))
$launcher = Join-Path $app 'lyrics_usb_app.cjs'

# 떠 있는 프로그램이 있으면 끈다(파일을 바꿔야 하므로)
Get-CimInstance Win32_Process -Filter "Name='node.exe'" -ErrorAction SilentlyContinue |
  Where-Object { $_.CommandLine -and $_.CommandLine.IndexOf('"' + $launcher + '"', [StringComparison]::OrdinalIgnoreCase) -ge 0 } |
  ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }

New-Item -ItemType Directory -Force $app | Out-Null
# 설치된 폴더 안의 이 스크립트를 다시 실행하면(바로가기만 다시 만들기) 자기 자신에게 복사하지 않는다
$sameDir = [IO.Path]::GetFullPath($src).TrimEnd([char]92) -ieq $app.TrimEnd([char]92)
if (-not $sameDir) {
foreach ($f in 'lyrics_usb.cjs','lyrics_usb_app.cjs','lyrics_usb_ui.html','lyrics_usb_app.vbs','lyrics_usb.ico','lyrics_usb_install.ps1','lyrics_usb_uninstall.ps1') {
  $p = Join-Path $src $f
  if (Test-Path $p) { Copy-Item -Force $p (Join-Path $app $f) }
}
foreach ($d in 'node','node_modules') {
  $p = Join-Path $src $d
  if (Test-Path $p) {
    $dst = Join-Path $app $d
    New-Item -ItemType Directory -Force -Path $dst | Out-Null
    Get-ChildItem -LiteralPath $p -Force |
      Copy-Item -Destination $dst -Recurse -Force
  }
}
}

$node = @((Join-Path $app 'node\node.exe'), (Join-Path $env:LOCALAPPDATA 'k8-tools\node\node.exe')) | Where-Object { Test-Path $_ } | Select-Object -First 1
$pw = @((Join-Path $app 'node_modules\playwright-core'), (Join-Path $env:LOCALAPPDATA 'k8-tools\pw\node_modules\playwright-core')) | Where-Object { Test-Path $_ } | Select-Object -First 1
$edge = @("${env:ProgramFiles(x86)}\Microsoft\Edge\Application\msedge.exe", "$env:ProgramFiles\Microsoft\Edge\Application\msedge.exe") | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $node) { Write-Warning 'Node 를 찾지 못했습니다(배포 묶음의 node 폴더가 빠졌을 수 있음).' }
if (-not $pw) { Write-Warning 'playwright-core 를 찾지 못했습니다(배포 묶음의 node_modules 폴더가 빠졌을 수 있음).' }
if (-not $edge) { Write-Warning 'Microsoft Edge 가 없습니다. Edge 를 설치해 주세요.' }

if (-not $NoShortcut) {
  $sh = New-Object -ComObject WScript.Shell
  $name = '가사 USB 만들기.lnk'
  foreach ($dir in @([Environment]::GetFolderPath('Desktop'), [Environment]::GetFolderPath('Programs'))) {
    $lnk = $sh.CreateShortcut((Join-Path $dir $name))
    $lnk.TargetPath = Join-Path $env:WINDIR 'System32\wscript.exe'
    $lnk.Arguments = '"' + (Join-Path $app 'lyrics_usb_app.vbs') + '"'
    $lnk.WorkingDirectory = $app
    $lnk.IconLocation = (Join-Path $app 'lyrics_usb.ico') + ',0'
    $lnk.Description = '내 재생목록 가사를 USB 에 담아 차(Gen5W ccNC 홈 테마)로 옮기기'
    $lnk.Save()
    Write-Host "바로가기: $(Join-Path $dir $name)"
  }
}
Write-Host "설치 완료: $app"
