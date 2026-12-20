@echo off
setlocal
cd /d "%~dp0"
call gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
if errorlevel 1 exit /b %ERRORLEVEL%
if not exist app\build\outputs\apk\debug\app-debug.apk exit /b 1
echo %CD%\app\build\outputs\apk\debug\app-debug.apk
