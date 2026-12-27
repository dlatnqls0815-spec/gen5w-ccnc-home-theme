@echo off
chcp 65001 >nul
cd /d "D:\AI 통합\네메시스\research\wt\integrate-151"
start "K8 Fast 5W Emulator" powershell -NoProfile -ExecutionPolicy Bypass -File "D:\AI 통합\네메시스\research\wt\integrate-151\tools\start_fast_emu.ps1"
start "" pythonw "D:\AI 통합\네메시스\research\wt\integrate-151\tools\k8_fast_sim_panel.py"
