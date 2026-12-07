@echo off
setlocal EnableExtensions
cd /d "%~dp0"

if not defined ANDROID_HOME if exist "%LOCALAPPDATA%\Android\Sdk\platforms" (
    set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
)
if not defined ANDROID_SDK_ROOT set "ANDROID_SDK_ROOT=%ANDROID_HOME%"

echo Building localRelease APK ^(not debuggable, R8, debug keystore for local install^)...
call "%~dp0gradlew.bat" :androidApp:nonDebugApk
if errorlevel 1 (
    echo Build failed.
    exit /b 1
)

echo.
echo Done. Install this file on the phone:
echo   %~dp0androidApp\build\outputs\apk\localRelease\androidApp-localRelease.apk
exit /b 0
