@echo off
REM The console messages below are Russian, and this file is UTF-8 without a
REM BOM: chcp 65001 must run before the first of them or cmd renders them in
REM cp866 as mojibake. A BOM is deliberately absent - cmd echoes it as stray
REM characters on the first line.
chcp 65001 >nul
REM What the desktop button runs.
REM
REM Inspira is an Android app, so a Windows button cannot "open" it. This does
REM the three steps that actually put it on a screen:
REM   1. build the debug APK if it is not there yet
REM   2. install it on whatever device or emulator adb can see
REM   3. launch com.inspira.app/.MainActivity on that device
REM
REM With no device attached it stops after step 1 and opens the folder holding
REM the APK, so the file can be copied to a phone by hand.
REM
REM Two cmd traps this script is written around, both of which cost a working
REM script here before: `goto` out of a parenthesised block abandons the rest
REM of that block, so every branch is decided at top level; and a path with
REM spaces inside a `for /f` command string needs doubled quoting, so
REM platform-tools goes on PATH and adb is called bare instead.
setlocal enabledelayedexpansion
pushd "%~dp0..\.." || exit /b 1
set "ROOT=%CD%"
set "APK=app\build\outputs\apk\debug\app-debug.apk"
set "APKDIR=%ROOT%\app\build\outputs\apk\debug"
set "PKG=com.inspira.app"
set "ACTIVITY=%PKG%/.MainActivity"
title Inspira

echo ===============================================
echo  Inspira
echo ===============================================
echo.

set "NEEDBUILD=1"
if exist "%APK%" set "NEEDBUILD=0"
if "%NEEDBUILD%"=="0" echo [1/3] APK уже собран: %ROOT%\%APK%
REM ver сбрасывает errorlevel в 0: без этого проверка ниже при NEEDBUILD=0
REM читала бы код, оставшийся от предыдущей команды, а не от сборки.
ver >nul
if "%NEEDBUILD%"=="1" call :build
if errorlevel 1 goto :build_failed
if not exist "%APK%" goto :build_failed

echo.
echo [2/3] ищу устройство
call :find_adb
if errorlevel 1 goto :no_adb

set "DEVICES=0"
for /f "skip=1 tokens=1,2" %%a in ('adb devices 2^>nul') do (
  if "%%b"=="device" set /a DEVICES+=1
)
if "!DEVICES!"=="0" goto :no_device
echo   подключено устройств: !DEVICES!

echo.
echo [3/3] устанавливаю и запускаю
adb install -r "%APK%"
if errorlevel 1 goto :install_failed
adb shell am start -n "%ACTIVITY%"
if errorlevel 1 goto :start_failed

echo.
echo ===============================================
echo  Inspira запущена на устройстве.
echo ===============================================
popd
timeout /t 5 >nul
exit /b 0

:build
echo [1/3] APK ещё нет - запускаю сборку
echo.
call "%ROOT%\build-apk.cmd"
exit /b !errorlevel!

:find_adb
set "ADBDIR="
if defined ANDROID_HOME if exist "%ANDROID_HOME%\platform-tools\adb.exe" set "ADBDIR=%ANDROID_HOME%\platform-tools"
if not defined ADBDIR if defined ANDROID_SDK_ROOT if exist "%ANDROID_SDK_ROOT%\platform-tools\adb.exe" set "ADBDIR=%ANDROID_SDK_ROOT%\platform-tools"
if not defined ADBDIR if exist "%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe" set "ADBDIR=%LOCALAPPDATA%\Android\Sdk\platform-tools"
if defined ADBDIR set "PATH=%ADBDIR%;%PATH%"
where adb >nul 2>&1
if errorlevel 1 exit /b 1
exit /b 0

:no_adb
echo   adb не найден.
echo   Он ставится вместе с Android Studio ^(SDK Platform-Tools^).
goto :offer_folder

:no_device
echo   adb есть, но ни одного устройства не видно.
echo   Телефон: включите "Отладка по USB" в параметрах разработчика
echo            и подтвердите запрос на экране телефона.
echo   Эмулятор: запустите его в Android Studio ^(Device Manager^).
goto :offer_folder

:offer_folder
echo.
echo   APK лежит здесь, его можно скопировать на телефон вручную:
echo     %ROOT%\%APK%
start "" "%APKDIR%"
popd
pause
exit /b 1

:install_failed
echo.
echo   Установка не прошла. Частая причина - на устройстве уже стоит
echo   Inspira, подписанная другим ключом. Удалите её и повторите:
echo     adb uninstall %PKG%
popd
pause
exit /b 1

:start_failed
echo.
echo   Приложение установлено, но не запустилось.
echo   Откройте его с экрана устройства вручную и пришлите, что видно.
popd
pause
exit /b 1

:build_failed
echo.
echo ===============================================
echo  Сборка не прошла - APK нет.
echo  Пришлите вывод выше целиком: ошибку компиляции
echo  можно починить без сборки на вашей стороне.
echo ===============================================
popd
pause
exit /b 1
