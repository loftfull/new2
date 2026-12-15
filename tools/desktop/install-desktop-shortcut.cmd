@echo off
REM Двойной клик по этому файлу создаёт кнопку Inspira на рабочем столе.
REM Вся работа - в install-desktop-shortcut.ps1 рядом; здесь только запуск
REM PowerShell с обходом политики выполнения для одного файла.
chcp 65001 >nul
echo ===============================================
echo  Inspira - кнопка на рабочий стол
echo ===============================================
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0install-desktop-shortcut.ps1"
if errorlevel 1 (
  echo.
  echo Не получилось. Вывод выше - целиком, с ним можно разобраться.
)
echo.
pause
