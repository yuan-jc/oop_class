@echo off
setlocal
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\start-demo.ps1" %*
if errorlevel 1 (
  echo Ripple demo failed. See the message above and .ripple-demo\logs.
  if "%~1"=="" pause
  exit /b 1
)
