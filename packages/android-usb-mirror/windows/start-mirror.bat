@echo off
setlocal
cd /d "%~dp0"

if not exist "tools\platform-tools\adb.exe" (
  echo Ferramentas ausentes. Execute setup-windows.ps1 no PowerShell primeiro.
  pause
  exit /b 1
)
if not exist "tools\ffmpeg\bin\ffplay.exe" (
  echo ffplay ausente. Execute setup-windows.ps1 no PowerShell primeiro.
  pause
  exit /b 1
)

set "ADB=%CD%\tools\platform-tools\adb.exe"
set "FFPLAY=%CD%\tools\ffmpeg\bin\ffplay.exe"

"%ADB%" start-server >nul
if exist "%SystemRoot%\py.exe" (
  py -3 receiver.py --adb "%ADB%" --ffplay "%FFPLAY%" %*
) else (
  python receiver.py --adb "%ADB%" --ffplay "%FFPLAY%" %*
)
set "EXITCODE=%ERRORLEVEL%"
if not "%EXITCODE%"=="0" pause
exit /b %EXITCODE%
