@echo off
setlocal
chcp 65001 >nul
title GreedyCraft 1.12.2 Cleanroom (6-chunk standard + Rust Preflight)
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\launch-greedycraft-112.ps1" %*
set "launchResult=%errorlevel%"
if errorlevel 1 pause
exit /b %launchResult%
