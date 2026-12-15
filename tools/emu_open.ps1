# 차와 같은 화면의 에뮬레이터(AVD k8-ccnc, Android 4.4 / Chrome 30 / 1920x720)를 창으로 띄우고 테마를 연다.
# 마우스 클릭 = 터치, 끌기 = 밀기. 창 크기는 모서리를 끌어 줄일 수 있다.
#   사용: powershell -ExecutionPolicy Bypass -File tools\emu_open.ps1 [-Apk <k8home.apk>]
#   -Apk 를 주면 그 APK 로 바꿔 깐 뒤 연다. 창 없이 돌던 에뮬레이터는 끄고 창으로 다시 켠다.
# -SplitPreview 는 에뮬레이터 전용 지도 1920 위에 오른쪽 위젯 476을 띄운다.
param([string]$Apk = '', [switch]$SplitPreview)
$ErrorActionPreference = 'Continue'
$sdk = Join-Path $env:USERPROFILE '.local\share\android-sdk'
$adb = Join-Path $sdk 'platform-tools\adb.exe'
$emu = Join-Path $sdk 'emulator\emulator.exe'
$serial = 'emulator-5580'

function Ready { $b = (& $adb -s $serial shell getprop sys.boot_completed 2>$null | Out-String).Trim()
  if ($b -eq '1') { return $true }
  return [bool]((& $adb -s $serial shell pm path android 2>$null | Out-String) -match 'package:') }

# 창 없이 켜진 에뮬레이터가 있으면 끈다(창 모드로 다시)
$running = (& $adb devices | Out-String) -match "$serial\s+device"
$windowed = Get-Process -Name 'qemu-system-x86_64*','qemu-system-i386*' -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowHandle -ne 0 -and $_.MainWindowTitle -match 'k8-ccnc|5580' }
if ($running -and -not $windowed) {
  Write-Output '창 없이 돌던 에뮬레이터를 끄고 창으로 다시 켭니다…'
  & $adb -s $serial emu kill | Out-Null
  Start-Sleep -Seconds 4
  $running = $false
}
if (-not $running) {
  Start-Process -FilePath $emu -ArgumentList '-avd','k8-ccnc','-no-audio','-no-boot-anim','-no-snapshot','-writable-system','-gpu','swiftshader_indirect','-port','5580'
  Write-Output '에뮬레이터 켜는 중…'
  for ($i = 0; $i -lt 90 -and -not (Ready); $i++) { Start-Sleep -Seconds 2 }
}
if (-not (Ready)) { Write-Output '에뮬레이터가 켜지지 않았습니다.'; exit 1 }
& $adb -s $serial root | Out-Null
Start-Sleep -Seconds 2
if ($Apk) {
  & $adb -s $serial push $Apk /data/local/tmp/k8home.apk | Out-Null
  Write-Output ('설치: ' + ((& $adb -s $serial shell pm install -r /data/local/tmp/k8home.apk 2>$null | Out-String).Trim() -split "`n" | Select-Object -Last 1))
}
if ($SplitPreview) {
  & python (Join-Path $PSScriptRoot 'widget_test\check.py') --preview
  exit $LASTEXITCODE
}
& $adb -s $serial shell am start -n io.github.k8home/.HomeActivity | Out-Null
$ver = ((& $adb -s $serial shell dumpsys package io.github.k8home 2>$null | Out-String) -split "`n" | Select-String 'versionName=' | Select-Object -First 1)
Write-Output ("테마 실행: " + ($ver -replace '.*versionName=', '').Trim())
