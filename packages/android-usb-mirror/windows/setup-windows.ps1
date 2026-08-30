$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
$Tools = Join-Path $Root "tools"
$PlatformTools = Join-Path $Tools "platform-tools"
$FfmpegRoot = Join-Path $Tools "ffmpeg"
$Temp = Join-Path $env:TEMP "omin-usb-mirror"

New-Item -ItemType Directory -Force -Path $Tools, $Temp | Out-Null

if (-not (Test-Path (Join-Path $PlatformTools "adb.exe"))) {
    $platformZip = Join-Path $Temp "platform-tools.zip"
    Write-Host "Baixando Android Platform-Tools..."
    Invoke-WebRequest -UseBasicParsing `
        -Uri "https://dl.google.com/android/repository/platform-tools-latest-windows.zip" `
        -OutFile $platformZip
    $extract = Join-Path $Temp "platform-tools-extract"
    Remove-Item -Recurse -Force -ErrorAction SilentlyContinue $extract
    Expand-Archive -Path $platformZip -DestinationPath $Temp -Force
    Remove-Item -Recurse -Force -ErrorAction SilentlyContinue $PlatformTools
    Move-Item (Join-Path $Temp "platform-tools") $PlatformTools
}

if (-not (Test-Path (Join-Path $FfmpegRoot "bin\ffplay.exe"))) {
    $ffmpegZip = Join-Path $Temp "ffmpeg-release-essentials.zip"
    Write-Host "Baixando ffplay/FFmpeg Essentials..."
    Invoke-WebRequest -UseBasicParsing `
        -Uri "https://www.gyan.dev/ffmpeg/builds/ffmpeg-release-essentials.zip" `
        -OutFile $ffmpegZip
    $ffmpegExtract = Join-Path $Temp "ffmpeg-extract"
    Remove-Item -Recurse -Force -ErrorAction SilentlyContinue $ffmpegExtract
    New-Item -ItemType Directory -Force -Path $ffmpegExtract | Out-Null
    Expand-Archive -Path $ffmpegZip -DestinationPath $ffmpegExtract -Force
    $inner = Get-ChildItem -Path $ffmpegExtract -Directory | Select-Object -First 1
    Remove-Item -Recurse -Force -ErrorAction SilentlyContinue $FfmpegRoot
    Move-Item $inner.FullName $FfmpegRoot
}

Write-Host "Ferramentas prontas. Agora conecte o celular e execute start-mirror.bat."
