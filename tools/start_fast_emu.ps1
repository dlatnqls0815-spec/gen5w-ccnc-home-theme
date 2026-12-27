[CmdletBinding()]
param(
    [string]$Apk = '',
    [switch]$Stop,
    [ValidateSet('host','swiftshader_indirect')]
    [string]$Gpu = 'host'
)
$ErrorActionPreference = 'Continue'
$repo = Split-Path -Parent $PSScriptRoot
$sdk = Join-Path $env:USERPROFILE '.local\share\android-sdk'
$adb = Join-Path $sdk 'platform-tools\adb.exe'
$emu = Join-Path $sdk 'emulator\emulator.exe'
$serial = 'emulator-5580'

if ($Stop) {
    & $adb -s $serial emu kill 2>$null | Out-Null
    Write-Host '고속 5W x86 에뮬레이터(k8-ccnc)를 종료했습니다.'
    return
}

function Is-Ready {
    $b = (& $adb -s $serial shell getprop sys.boot_completed 2>$null | Out-String).Trim()
    if ($b -eq '1') { return $true }
    return [bool]((& $adb -s $serial shell pm path android 2>$null | Out-String) -match 'package:')
}

# Clean stale locks if emulator-5580 is not running
$running = (& $adb devices 2>$null | Out-String) -match "$serial\s+device"
if (-not $running) {
    $avdDir = Join-Path $env:USERPROFILE '.android\avd\k8-ccnc.avd'
    if (Test-Path $avdDir) {
        Get-ChildItem $avdDir -Filter '*.lock' -ErrorAction SilentlyContinue | Remove-Item -Recurse -Force -ErrorAction SilentlyContinue
    }
    Write-Host "고속 K8 5W 에뮬레이터(x86 4코어, GPU=$Gpu) 시작 중..."
    $argsList = @('-avd','k8-ccnc','-port','5580','-no-audio','-no-boot-anim','-gpu',$Gpu,'-writable-system')
    $proc = Start-Process -PassThru -FilePath $emu -ArgumentList $argsList
    $booted = $false
    for ($i = 0; $i -lt 45; $i++) {
        Start-Sleep -Seconds 2
        if ($proc.HasExited) { break }
        if (Is-Ready) { $booted = $true; break }
    }
    if (-not $booted -and $Gpu -eq 'host') {
        Write-Host 'GPU host 모드 시작 실패 -> swiftshader_indirect로 자동 전환합니다...'
        & $adb -s $serial emu kill 2>$null | Out-Null
        Start-Sleep -Seconds 2
        $argsList = @('-avd','k8-ccnc','-port','5580','-no-audio','-no-boot-anim','-gpu','swiftshader_indirect','-writable-system')
        Start-Process -FilePath $emu -ArgumentList $argsList | Out-Null
        for ($i = 0; $i -lt 45; $i++) {
            Start-Sleep -Seconds 2
            if (Is-Ready) { $booted = $true; break }
        }
    }
    if (-not $booted) {
        Write-Host '고속 에뮬레이터 부팅 시간 초과'
        exit 1
    }
    Write-Host '고속 K8 5W 에뮬레이터 부팅 완료!'
}

# Find latest dist/k8home-*.apk automatically when -Apk is omitted
if (-not $Apk) {
    $latest = Get-ChildItem (Join-Path $repo 'dist') -Filter 'k8home-*.apk' -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if ($latest) { $Apk = $latest.FullName }
}

if ($Apk -and (Test-Path $Apk)) {
    $curVer = ((& $adb -s $serial shell dumpsys package io.github.k8home 2>$null | Out-String) -split "`n" |
        Select-String 'versionName=' | Select-Object -First 1)
    $curVerStr = ($curVer -replace '.*versionName=', '').Trim()
    $targetName = [IO.Path]::GetFileNameWithoutExtension($Apk) -replace '^k8home-', ''
    if ($curVerStr -ne $targetName) {
        Write-Host "최신 테마 설치 중: $targetName (기존: $curVerStr)..."
        $tmpApk = Join-Path $env:TEMP 'k8home_fast_install.apk'
        Copy-Item -LiteralPath $Apk -Destination $tmpApk -Force
        & $adb -s $serial push $tmpApk /data/local/tmp/k8home.apk 2>$null | Out-Null
        $inst = (& $adb -s $serial shell pm install -r /data/local/tmp/k8home.apk 2>&1 | Out-String).Trim()
        & $adb -s $serial shell rm -f /data/local/tmp/k8home.apk 2>$null | Out-Null
        Write-Host "설치 결과: $inst"
    }
}

# Disable animations for snappy response & inject initial Seoul GPS fix
& $adb -s $serial shell "settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0" 2>$null | Out-Null
& $adb -s $serial shell "am broadcast -a com.hkmc.telematics.gis.action.NAVI_GPS_CHANGED --ef com.hkmc.telematics.gis.extra.LAT 37.5665 --ef com.hkmc.telematics.gis.extra.LON 126.9780 --ei com.hkmc.telematics.gis.extra.HEADING 15 >/dev/null 2>&1" 2>$null | Out-Null
& $adb -s $serial shell am start -n io.github.k8home/com.android.launcher3.view.Launcher 2>$null | Out-Null
Write-Host 'K8 ccNC 홈 실행 완료!'
