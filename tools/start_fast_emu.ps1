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

# Ensure 2D map pack (k8map2d.pack) is installed in emulator app storage so Home 2D map renders immediately
$hasPack = (& $adb -s $serial shell "ls /data/data/io.github.k8home/files/map2d/k8map2d.pack 2>/dev/null" 2>$null | Out-String).Trim()
if (-not ($hasPack -match 'k8map2d\.pack')) {
    $packCandidates = @(
        'D:\AI 통합\네메시스\research\k8-ccnc-home-theme\deliverables\검수전\지도자료-USB\K8Home\map2d\k8map2d.pack',
        'E:\K8Home\map2d\k8map2d.pack',
        'D:\AI 통합\네메시스\research\k8-ccnc-home-theme\private\map4\k8map2d.pack'
    )
    $srcPack = $packCandidates | Where-Object { Test-Path $_ } | Select-Object -First 1
    if ($srcPack) {
        Write-Host "2D 지도 팩(172MB) 복사 중: $srcPack ..."
        & $adb -s $serial root 2>$null | Out-Null
        Start-Sleep -Seconds 1
        $tmpPack = Join-Path $env:TEMP 'k8map2d_fast.pack'
        if (-not (Test-Path $tmpPack) -or (Get-Item $tmpPack).Length -ne (Get-Item $srcPack).Length) {
            Copy-Item -LiteralPath $srcPack -Destination $tmpPack -Force
        }
        & $adb -s $serial push $tmpPack /data/local/tmp/k8map2d.pack 2>$null | Out-Null
        $uidLine = (& $adb -s $serial shell "dumpsys package io.github.k8home" 2>$null | Out-String)
        $uid = if ($uidLine -match 'userId=(\d+)') { $Matches[1] } else { '' }
        $copyCmd = "mkdir -p /data/data/io.github.k8home/files/map2d && mv /data/local/tmp/k8map2d.pack /data/data/io.github.k8home/files/map2d/k8map2d.pack && chmod 755 /data/data/io.github.k8home/files /data/data/io.github.k8home/files/map2d && chmod 644 /data/data/io.github.k8home/files/map2d/k8map2d.pack"
        if ($uid) { $copyCmd += " && chown ${uid}.${uid} /data/data/io.github.k8home/files /data/data/io.github.k8home/files/map2d /data/data/io.github.k8home/files/map2d/k8map2d.pack" }
        & $adb -s $serial shell $copyCmd 2>$null | Out-Null
        Write-Host '2D 지도 팩 설치 완료!'
    }
}

# Ensure theme.xml enables home_map_2d=true when k8map2d.pack is present
$hasPackNow = (& $adb -s $serial shell "ls /data/data/io.github.k8home/files/map2d/k8map2d.pack 2>/dev/null" 2>$null | Out-String).Trim()
if ($hasPackNow -match 'k8map2d\.pack') {
    $themeXml = (& $adb -s $serial shell "cat /data/data/io.github.k8home/shared_prefs/theme.xml 2>/dev/null" 2>$null | Out-String)
    if ($themeXml -notmatch 'name="home_map_2d"\s+value="true"') {
        & $adb -s $serial root 2>$null | Out-Null
        $uidLine2 = (& $adb -s $serial shell "dumpsys package io.github.k8home" 2>$null | Out-String)
        $uid2 = if ($uidLine2 -match 'userId=(\d+)') { $Matches[1] } else { '' }
        & $adb -s $serial shell "am force-stop io.github.k8home" 2>$null | Out-Null
        if ($themeXml -match '</map>') {
            $newXml = $themeXml -replace '<boolean name="home_map_2d"[^/]*/>', ''
            $newXml = $newXml -replace '</map>', '    <boolean name="home_map_2d" value="true" /></map>'
        } else {
            $newXml = '<?xml version="1.0" encoding="utf-8" standalone="yes" ?><map><boolean name="home_map_2d" value="true" /></map>'
        }
        $tmpXml = Join-Path $env:TEMP 'k8_theme_map2d.xml'
        [IO.File]::WriteAllText($tmpXml, $newXml.Trim(), [Text.Encoding]::UTF8)
        & $adb -s $serial push $tmpXml /data/local/tmp/theme.xml 2>$null | Out-Null
        $xmlCmd = "mkdir -p /data/data/io.github.k8home/shared_prefs && mv /data/local/tmp/theme.xml /data/data/io.github.k8home/shared_prefs/theme.xml && chmod 660 /data/data/io.github.k8home/shared_prefs/theme.xml"
        if ($uid2) { $xmlCmd += " && chown ${uid2}.${uid2} /data/data/io.github.k8home/shared_prefs /data/data/io.github.k8home/shared_prefs/theme.xml" }
        & $adb -s $serial shell $xmlCmd 2>$null | Out-Null
    }
}

# Disable animations for snappy response & inject initial Seoul Sejong-daero GPS fix
& $adb -s $serial shell "settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0" 2>$null | Out-Null
& $adb -s $serial shell "am start -n io.github.k8home/com.android.launcher3.view.Launcher" 2>$null | Out-Null
Start-Sleep -Seconds 1
& $adb -s $serial shell "am broadcast -a com.hkmc.telematics.gis.action.NAVI_GPS_CHANGED --es com.hkmc.telematics.gis.extra.LAT 37.564930 --es com.hkmc.telematics.gis.extra.LON 126.977210 --ei com.hkmc.telematics.gis.extra.HEADING 0 >/dev/null 2>&1" 2>$null | Out-Null

# Ensure always-on Bluetooth phone <-> emulator bridge is running (single-instance mutex inside)
$btBridge = Join-Path $PSScriptRoot 'bt_car_bridge.py'
if (Test-Path $btBridge) {
    $pyw = (Get-Command pythonw.exe -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source -First 1)
    if (-not $pyw) { $pyw = (Get-Command python.exe -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source -First 1) }
    if ($pyw) {
        Start-Process -FilePath $pyw -ArgumentList "`"$btBridge`" --serial $serial --target auto" -WorkingDirectory $repo -WindowStyle Hidden
        Write-Host '스마트폰 ↔ 에뮬레이터 블루투스 브리지 자동 기동 완료!'
    }
}
Write-Host 'K8 ccNC 홈 실행 완료!'
