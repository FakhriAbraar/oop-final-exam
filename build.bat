@echo off
setlocal
cd /d "%~dp0"
if not exist out mkdir out
echo [BUILD] Compiling Wordle Arena Java sources...
dir /s /b src\*.java > sources.txt
javac -encoding UTF-8 -d out @sources.txt
set ERR=%ERRORLEVEL%
del sources.txt
if %ERR% NEQ 0 (
    echo [BUILD] Compilation failed!
    exit /b %ERR%
)
echo [BUILD] Compilation succeeded (output in out\).
endlocal
