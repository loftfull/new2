@echo off
REM Windows wrapper for tools/domain_check/run.sh. Requires curl and a JDK on PATH.
setlocal
set HERE=%~dp0
where sh >nul 2>nul && ( sh "%HERE%run.sh" %* & exit /b %errorlevel% )
echo No POSIX shell found. Install Git for Windows, or run the commands in
echo tools\domain_check\run.sh by hand.
exit /b 1
