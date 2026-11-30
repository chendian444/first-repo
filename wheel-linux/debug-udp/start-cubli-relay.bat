@echo off
cd /d "%~dp0"
call run-python.bat service.py relay --input-format cubli --origin hardware --udp-port 9010 --web-port 9031
pause
