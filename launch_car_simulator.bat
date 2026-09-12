@echo off
title Android Auto Desktop Head Unit Simulator
echo [1/2] Forwarding Android Auto connection port (tcp:5277)...
"%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe" forward tcp:5277 tcp:5277
echo [2/2] Launching Desktop Head Unit in 720p Touch Mode...
cd /d "%LOCALAPPDATA%\Android\Sdk\extras\google\auto"
start desktop-head-unit.exe -c config\default_720p.ini
exit
