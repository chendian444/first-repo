@echo off
setlocal
pushd "%~dp0"
set "PYTHONUTF8=1"
set "PYTHONUNBUFFERED=1"
set "WHEEL_PY_TAG="
if exist ".venv\Scripts\python.exe" (
  ".venv\Scripts\python.exe" -c "import sys; sys.exit(0 if sys.version_info >= (3,10) else 1)" >nul 2>&1
  if not errorlevel 1 goto local_python
)
call :probe_py -3
if defined WHEEL_PY_TAG goto launcher_python
for %%V in (-3.14 -3.13 -3.12 -3.11 -3.10) do call :probe_py %%V
if defined WHEEL_PY_TAG goto launcher_python
python -c "import sys; sys.exit(0 if sys.version_info >= (3,10) else 1)" >nul 2>&1
if not errorlevel 1 goto path_python
python3 -c "import sys; sys.exit(0 if sys.version_info >= (3,10) else 1)" >nul 2>&1
if not errorlevel 1 goto path_python3
echo [ERROR] No compatible Python found. Python 3.10 or newer is required.
echo Install Python 3.11 from https://www.python.org/downloads/windows/
echo Enable the Python launcher during installation, then reopen this BAT.
echo You can keep older Python installations for your other projects.
echo To list installed interpreters, run: py -0p
set "WHEEL_EXIT=1"
goto finished

:probe_py
if defined WHEEL_PY_TAG exit /b 0
py %1 -c "import sys; sys.exit(0 if sys.version_info >= (3,10) else 1)" >nul 2>&1
if not errorlevel 1 set "WHEEL_PY_TAG=%1"
exit /b 0

:local_python
".venv\Scripts\python.exe" -c "import sys; print('Python executable: '+sys.executable); print(sys.version)"
".venv\Scripts\python.exe" %*
set "WHEEL_EXIT=%errorlevel%"
goto finished

:launcher_python
py %WHEEL_PY_TAG% -c "import sys; print('Python executable: '+sys.executable); print(sys.version)"
py %WHEEL_PY_TAG% %*
set "WHEEL_EXIT=%errorlevel%"
goto finished

:path_python
python -c "import sys; print('Python executable: '+sys.executable); print(sys.version)"
python %*
set "WHEEL_EXIT=%errorlevel%"
goto finished

:path_python3
python3 -c "import sys; print('Python executable: '+sys.executable); print(sys.version)"
python3 %*
set "WHEEL_EXIT=%errorlevel%"

:finished
if not "%WHEEL_EXIT%"=="0" echo [ERROR] Process exited with code %WHEEL_EXIT%. Read the error above.
popd
exit /b %WHEEL_EXIT%
