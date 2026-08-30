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
 echo.
 echo Aparelhos detectados pelo ADB:
"%ADB%" devices
 echo.
 echo O receptor aguardara a autorizacao RSA e a captura de tela por ate 2 minutos.
 echo Nao feche esta janela. No celular, aceite a autorizacao e toque em Iniciar captura.
 echo.
if exist "%SystemRoot%\py.exe" (
  py -3 receiver.py --adb "%ADB%" --ffplay "%FFPLAY%" %*
) else (
  python receiver.py --adb "%ADB%" --ffplay "%FFPLAY%" %*
)
set "EXITCODE=%ERRORLEVEL%"
 echo.
if "%EXITCODE%"=="0" (
  echo Sessao encerrada normalmente.
) else (
  echo O receptor terminou com erro %EXITCODE%. Leia a mensagem acima.
)
pause
exit /b %EXITCODE%
