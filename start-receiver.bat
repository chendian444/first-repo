@echo off
cd /d "%~dp0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0start-system.ps1" -Role receiver -UiPort 18090 -ApiPort 18092 -ReceivePort 19031
if errorlevel 1 pause
