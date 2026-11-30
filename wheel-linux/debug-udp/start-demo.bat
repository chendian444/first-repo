@echo off
cd /d "%~dp0"
call run-python.bat source.py demo --hz 30 --seconds 10
pause
