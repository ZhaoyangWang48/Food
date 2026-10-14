@echo off
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\start-phase2-preview.ps1" -OpenEmulator
if errorlevel 1 pause
