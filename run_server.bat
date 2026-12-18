@echo off
setlocal
cd /d "%~dp0"
call build.bat
if %ERRORLEVEL% NEQ 0 exit /b %ERRORLEVEL%
echo [SERVER] Starting Wordle Arena Server...
java -cp out wordle.server.WordleServerMain %*
endlocal
