@echo off
setlocal
cd /d "%~dp0"

where java >nul 2>nul
if errorlevel 1 (
    echo [ERROR] Java 25 not found. Install JDK 25 and add it to PATH.
    exit /b 1
)

java --enable-native-access=ALL-UNNAMED -jar "musicplayer-server.jar" %*
exit /b %ERRORLEVEL%
