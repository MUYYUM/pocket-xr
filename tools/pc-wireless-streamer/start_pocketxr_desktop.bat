@echo off
cd /d "%~dp0"
python "%~dp0pocketxr_desktop.py"
if errorlevel 1 pause
