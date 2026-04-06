@echo off
cd /d %~dp0
gradlew.bat run --args="--mode=scalp"
pause
