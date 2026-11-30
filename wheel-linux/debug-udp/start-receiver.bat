@echo off
cd /d "%~dp0"
call run-python.bat service.py receive --udp-port 9020 --web-port 9030
pause
