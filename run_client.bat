@echo off
setlocal
cd /d "%~dp0"
if not exist out\wordle\gui\WordleClientMain.class call build.bat
java -cp out wordle.gui.WordleClientMain %*
endlocal
