@echo off
rem 가사 USB 만들기 (더블클릭). 로그인만 다시: lyrics_usb.cmd login
chcp 65001 >nul
set "PATH=%LOCALAPPDATA%\k8-tools\node;%PATH%"
if not defined K8_PLAYWRIGHT set "K8_PLAYWRIGHT=%LOCALAPPDATA%\k8-tools\pw\node_modules\playwright-core"
node "%~dp0lyrics_usb.cjs" %*
echo.
pause
