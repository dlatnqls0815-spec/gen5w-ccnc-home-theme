# 가사 USB 만들기 설치: 프로그램 파일을 %LOCALAPPDATA%\k8-tools\lyrics-usb\app 에 복사하고 바탕화면·시작 메뉴에 바로가기를 만든다.
#   powershell -ExecutionPolicy Bypass -File tools\lyrics_usb_install.ps1        (저장소가 바뀌어도 설치본은 그대로)
$ErrorActionPreference = 'Stop'
$src = $PSScriptRoot
$app = Join-Path $env:LOCALAPPDATA 'k8-tools\lyrics-usb\app'
New-Item -ItemType Directory -Force $app | Out-Null
foreach ($f in 'lyrics_usb.cjs','lyrics_usb_app.cjs','lyrics_usb_ui.html','lyrics_usb_app.vbs','lyrics_usb.ico') {
  Copy-Item -Force (Join-Path $src $f) (Join-Path $app $f)
}
$node = Join-Path $env:LOCALAPPDATA 'k8-tools\node\node.exe'
$pw = Join-Path $env:LOCALAPPDATA 'k8-tools\pw\node_modules\playwright-core'
if (-not (Test-Path $node)) { Write-Warning "Node 가 없습니다: $node" }
if (-not (Test-Path $pw)) { Write-Warning "playwright-core 가 없습니다: $pw" }
$sh = New-Object -ComObject WScript.Shell
$name = '가사 USB 만들기.lnk'
$places = @([Environment]::GetFolderPath('Desktop'), (Join-Path ([Environment]::GetFolderPath('Programs')) ''))
foreach ($dir in $places) {
  $lnk = $sh.CreateShortcut((Join-Path $dir $name))
  $lnk.TargetPath = Join-Path $env:WINDIR 'System32\wscript.exe'
  $lnk.Arguments = '"' + (Join-Path $app 'lyrics_usb_app.vbs') + '"'
  $lnk.WorkingDirectory = $app
  $lnk.IconLocation = (Join-Path $app 'lyrics_usb.ico') + ',0'
  $lnk.Description = '내 재생목록 가사를 USB 에 담아 차(K8 홈)로 옮기기'
  $lnk.Save()
  Write-Host "바로가기: $(Join-Path $dir $name)"
}
Write-Host "설치 완료: $app"
