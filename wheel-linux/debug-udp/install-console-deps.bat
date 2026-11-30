@echo off
cd /d "%~dp0"
call run-python.bat -m pip install -r console\requirements.txt
pause
