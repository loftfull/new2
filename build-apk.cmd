@echo off
REM One command from this branch to a debug APK.
REM
REM Needs: a JDK 21 on PATH, and an Android SDK with platform 37 and
REM build-tools 37. Installing Android Studio provides both. Gradle fetches AGP
REM and the Compose artifacts from Google Maven on the first run, so the machine
REM needs ordinary internet access.
REM
REM The APK is assembled BEFORE the tests on purpose: the visual gate is
REM designed to fail the first time it meets a real screenshot, and that must
REM not stand between you and an installable build.
setlocal enabledelayedexpansion
pushd "%~dp0" || exit /b 1

echo ===============================================
echo  INSTA / Inspira - debug APK
echo ===============================================
echo.

echo [1/5] toolchain
java -version >nul 2>&1
if errorlevel 1 (
  echo   FAIL: no java on PATH. Install a JDK 21 and reopen the terminal.
  goto :fail
)
for /f "tokens=*" %%v in ('java -version 2^>^&1 ^| findstr /i version') do echo   java: %%v

call :find_sdk
if errorlevel 1 goto :fail
echo   sdk:  !SDK!

echo.
echo [2/5] preflight - resource references and project imports
where python >nul 2>&1
if errorlevel 1 (
  echo   skipped: no python on PATH ^(optional check^)
) else (
  python tools\preflight\check.py
  if errorlevel 1 (
    echo   FAIL: preflight found a missing resource or import.
    goto :fail
  )
)

echo.
echo [3/5] assembling the debug APK
call gradlew.bat --no-daemon :app:assembleDebug
if errorlevel 1 goto :fail

set "APK=app\build\outputs\apk\debug\app-debug.apk"
if not exist "%APK%" (
  echo   gradle reported success but %APK% is missing
  goto :fail
)
for %%F in ("%APK%") do set "SIZE=%%~zF"
echo.
echo   APK:  %CD%\%APK%
echo   size: !SIZE! bytes
for /f "skip=1 tokens=*" %%h in ('certutil -hashfile "%APK%" SHA256 ^| findstr /r "^[0-9a-f]"') do (
  echo   sha256: %%h
  goto :after_hash
)
:after_hash

echo.
echo [4/5] domain checks - the product's own search, filter and sort logic
where sh >nul 2>&1
if errorlevel 1 (
  echo   skipped: no POSIX shell ^(install Git for Windows to run these^)
) else (
  sh tools/domain_check/run.sh
  echo   note: these report known product findings; they do not block the APK
)

echo.
echo [5/5] unit tests - informational, the APK above already exists
call gradlew.bat --no-daemon :app:testDebugUnitTest
if errorlevel 1 (
  echo.
  echo   tests failed. The APK is still valid and installable.
  echo   Expected on the first run: the visual gate has never met a real
  echo   screenshot and is built to fail loudly rather than pass quietly.
)

echo.
echo ===============================================
echo  Install on a connected device:
echo    adb install -r "%APK%"
echo ===============================================
popd
exit /b 0

:find_sdk
set "SDK="
if defined ANDROID_HOME if exist "%ANDROID_HOME%\platforms" set "SDK=%ANDROID_HOME%"
if not defined SDK if defined ANDROID_SDK_ROOT if exist "%ANDROID_SDK_ROOT%\platforms" set "SDK=%ANDROID_SDK_ROOT%"
if not defined SDK if exist "%LOCALAPPDATA%\Android\Sdk\platforms" set "SDK=%LOCALAPPDATA%\Android\Sdk"
if not defined SDK if exist "%USERPROFILE%\AppData\Local\Android\Sdk\platforms" set "SDK=%USERPROFILE%\AppData\Local\Android\Sdk"
if not defined SDK if exist "local.properties" (
  for /f "tokens=1,* delims==" %%a in ('findstr /b "sdk.dir" local.properties') do set "SDK=%%b"
)
if not defined SDK (
  echo   FAIL: no Android SDK found.
  echo         Install Android Studio, or set ANDROID_HOME to an SDK that has
  echo         platforms\android-37 and build-tools\37.0.0.
  exit /b 1
)
if not exist "local.properties" (
  set "ESCAPED=!SDK:\=\\!"
  echo sdk.dir=!ESCAPED!> local.properties
  echo   wrote local.properties
)
exit /b 0

:fail
echo.
echo ===============================================
echo  BUILD FAILED
echo  Send the output above - a compile error can be fixed
echo  without needing a build on the other side.
echo ===============================================
popd
exit /b 1
