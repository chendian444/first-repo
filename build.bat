@echo off
cd /d "%~dp0"
call mvn -f backend/pom.xml clean package -DskipTests
if errorlevel 1 goto failed
call npm --prefix frontend ci
if errorlevel 1 goto failed
call npm --prefix frontend run build
if errorlevel 1 goto failed
call npm --prefix bridge ci --omit=dev
if errorlevel 1 goto failed
if not exist runtime mkdir runtime
copy /Y backend\target\data-compress-control-system-v5-5.0.0.jar runtime\wheel-replay-system.jar
if errorlevel 1 goto failed
echo Build complete. Run start-receiver.bat, then start-system.bat.
exit /b 0
:failed
echo Build failed. Read the error above.
pause
exit /b 1
