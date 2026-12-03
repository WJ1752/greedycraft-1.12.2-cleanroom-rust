@echo off
setlocal
chcp 65001 >nul
title GreedyCraft 1.12.2 Cleanroom (low graphics, 60 FPS limit)
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\launch-greedycraft-112.ps1" -Profile low60 %*
set "launchResult=%errorlevel%"
if errorlevel 1 pause
exit /b %launchResult%
