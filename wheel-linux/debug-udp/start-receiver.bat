@echo off
cd /d "%~dp0"
python service.py receive --udp-port 9020 --web-port 9030
pause
