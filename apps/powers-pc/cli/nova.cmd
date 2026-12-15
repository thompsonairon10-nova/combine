@echo off
setlocal EnableDelayedExpansion
title Nova Dual Supervisor ^& CLI
color 0F
cls

echo.
echo  [36m    ███╗   ██╗ ██████╗ ██╗   ██╗ █████╗ [0m
echo  [36m    ████╗  ██║██╔═══██╗██║   ██║██╔══██╗[0m
echo  [36m    ██╔██╗ ██║██║   ██║██║   ██║███████║[0m
echo  [36m    ██║╚██╗██║██║   ██║╚██╗ ██╔╝██╔══██║[0m
echo  [36m    ██║ ╚████║╚██████╔╝ ╚████╔╝ ██║  ██║[0m
echo  [36m    ╚═╝  ╚═══╝ ╚═════╝   ╚═══╝  ╚═╝  ╚═╝[0m
echo.
echo  [90m    Autonomous Dual Supervisor & Pair Engine[0m
echo  [90m    Phone Assistant Mode ^<--^> CLI Build Pipeline[0m
echo  [90m    ══════════════════════════════════════════════════════[0m
echo.

cd /d "%~dp0"
node nova-supervisor.mjs %*
