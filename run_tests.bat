@echo off
setlocal
cd /d "%~dp0"
call build.bat
if %ERRORLEVEL% NEQ 0 exit /b %ERRORLEVEL%

echo.
java -cp out wordle.test.WordleTestSuite
if %ERRORLEVEL% NEQ 0 (
    echo [TEST] Automated test suite failed!
    pause
    exit /b %ERRORLEVEL%
)

echo.
java -cp out wordle.test.PerformanceBenchmark
echo.
pause
endlocal
