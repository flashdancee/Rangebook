@echo off
setlocal
cd /d "%~dp0"
set "PY=py -3"
where py >nul 2>&1 || set "PY=python"
set "VENV=%LOCALAPPDATA%\Rangebook\sim-venv"
if exist "%VENV%\Scripts\python.exe" goto install
%PY% -c "import sys;sys.exit(sys.version_info < (3,11))" >nul 2>&1
if errorlevel 1 (
  echo Install Python 3.11 or newer from python.org and start again.
  pause
  exit /b 1
)
%PY% -m venv "%VENV%" || goto fail
:install
"%VENV%\Scripts\python.exe" -c "import bleak" >nul 2>&1
if errorlevel 1 (
  "%VENV%\Scripts\python.exe" -m pip install bleak==2.0.0 || goto fail
)
"%VENV%\Scripts\python.exe" rangebook_sim.py || goto fail
exit /b 0
:fail
echo Could not start the Rangebook connector. Check the messages above.
pause
exit /b 1
