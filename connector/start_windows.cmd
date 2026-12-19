@echo off
setlocal
title Rangebook - Square practice
cd /d "%~dp0" || goto missing
if not exist "runtime\python.exe" goto missing
if not exist "runtime\rangebook_sim.py" goto missing
echo Rangebook    /    Square practice
echo.
echo Leave this window open while you practice. You can minimize it.
echo To finish, stop the session in Live and close this window.
echo.
"runtime\python.exe" -B -X utf8 "runtime\rangebook_sim.py"
if not errorlevel 1 exit /b 0
echo.
echo Rangebook could not start. Check the error above and your connection.
pause
exit /b 1
:missing
echo Use Extract All on Rangebook-Windows.zip, then run Start Rangebook from the extracted folder.
pause
exit /b 1
