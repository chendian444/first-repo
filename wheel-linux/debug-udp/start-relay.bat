@echo off
cd /d "%~dp0"
call run-python.bat service.py relay --udp-port 9010 --dest-host 127.0.0.1 --dest-port 9020 --web-port 9031
pause
