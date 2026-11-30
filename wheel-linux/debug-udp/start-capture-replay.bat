@echo off
cd /d "%~dp0"
call run-python.bat start_stack.py replay
pause
