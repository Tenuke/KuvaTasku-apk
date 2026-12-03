@echo off
rem KuvaTasku keeps every cache outside the source tree. Requires PowerShell 7.
pwsh -NoProfile -ExecutionPolicy Bypass -File "%~dp0tools\gradle.ps1" %*
exit /b %ERRORLEVEL%
