@echo off
setlocal
cd /d "%~dp0"

if not exist "tools\platform-tools\adb.exe" (
  echo Ferramentas ausentes. Execute setup-windows.ps1 no PowerShell primeiro.
  pause
  exit /b 1
)
set "ADB=%CD%\tools\platform-tools\adb.exe"
set "APK=%CD%\..\android\app\build\outputs\apk\debug\app-debug.apk"
if not exist "%APK%" (
  echo APK nao encontrado.
  echo Compile o projeto Android com Gradle ou use o APK entregue junto deste pacote.
  pause
  exit /b 1
)

"%ADB%" start-server
"%ADB%" devices
 echo.
 echo Se o estado acima for device, a instalacao sera iniciada.
 pause
"%ADB%" install -r "%APK%"
if not "%ERRORLEVEL%"=="0" pause
