@echo off
setlocal

where py >nul 2>nul
if %ERRORLEVEL% EQU 0 (
    py -3 -m tools.visual_qa.local_phase1 --repo-root . %*
    exit /b %ERRORLEVEL%
)

python -m tools.visual_qa.local_phase1 --repo-root . %*
exit /b %ERRORLEVEL%
