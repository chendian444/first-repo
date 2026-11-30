@echo off
cd /d "%~dp0"
echo If Flask is missing, run install-console-deps.bat in the parent folder.
call ..\run-python.bat console\app.py
pause
