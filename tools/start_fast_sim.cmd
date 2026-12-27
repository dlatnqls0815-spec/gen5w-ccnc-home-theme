@echo off
cd /d "%~dp0.."
start "K8 Fast 5W Emulator" powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0start_fast_emu.ps1"
start "" "C:\Users\dlatn\AppData\Local\Programs\Python\Python312\pythonw.exe" "%~dp0k8_fast_sim_panel.py"
