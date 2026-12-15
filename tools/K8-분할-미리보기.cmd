@echo off
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0emu_open.ps1" -SplitPreview
if errorlevel 1 pause
