@echo off
setlocal EnableExtensions
cd /d "%~dp0"

if not defined ANDROID_HOME if exist "%LOCALAPPDATA%\Android\Sdk\platforms" (
    set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
)
if not defined ANDROID_SDK_ROOT set "ANDROID_SDK_ROOT=%ANDROID_HOME%"

echo Building debug APK. It installs next to the release app.
call "%~dp0gradlew.bat" :androidApp:assembleDebug
if errorlevel 1 (
    echo Build failed.
    pause
    exit /b 1
)

echo.
echo Done. Install this file. The release app stays installed.
echo   %~dp0androidApp\build\outputs\apk\debug\androidApp-debug.apk
pause
exit /b 0
