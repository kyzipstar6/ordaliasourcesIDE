@echo off
setlocal EnableDelayedExpansion

rem Change to the common java dir like run.bat does
cd /d C:\Users\Public\Documents\java

set APP_DIR=ordaliasourcesIDE
set SRC=%APP_DIR%\src\main\java
set BIN=%APP_DIR%\bin
set BUILD=%APP_DIR%\build
set DIST=%APP_DIR%\dist
set APP_NAME=OrdaliaCodespace
set APP_VERSION=1.0.0
set MAIN_CLASS=app.Code
set MAIN_JAR=%BUILD%\%APP_NAME%.jar

rem Adjust if your JavaFX SDK lives elsewhere
set JFX_LIB=dataplotter\lib\javafx-sdk-23.0.2\lib

et JFX_SDK_LIB=dataplotter\lib\javafx-sdk-23.0.2\lib
rem JavaFX JMODs (needed so jpackage/jlink can bundle native libs)
rem Example: dataplotter\lib\javafx-jmods-23.0.2
set JFX_JMODS=dataplotter\lib\javafx-jmods-23.0.2

if not exist "%JFX_SDK_LIB%" (
  echo [ERROR] JavaFX SDK lib not found at "%JFX_SDK_LIB%".
  echo Update JFX_SDK_LIB in package.bat to your JavaFX SDK path.
  exit /b 1
)

if not exist "%JFX_JMODS%" (
  echo [ERROR] JavaFX JMODs not found at "%JFX_JMODS%".
  echo Download the JavaFX jmods (matching your SDK version) and set JFX_JMODS.

  exit /b 1
)

where jpackage >nul 2>nul
if errorlevel 1 (
  echo [ERROR] jpackage not found on PATH. Use JDK 14+ (e.g., JDK 23) and ensure %JAVA_HOME%\bin is on PATH.
  exit /b 1
)

echo [1/4] Cleaning output dirs
if not exist "%BIN%" mkdir "%BIN%"
if not exist "%BUILD%" mkdir "%BUILD%"
if not exist "%DIST%" mkdir "%DIST%"
del /q "%BIN%\*" 2>nul
del /q "%BUILD%\*" 2>nul

echo [2/4] Compiling sources
javac ^
  --module-path "%JFX_SDK_LIB%" ^
  --add-modules javafx.controls,javafx.fxml,javafx.graphics,javafx.base,javafx.swing ^
  -d "%BIN%" ^
  "%APP_DIR%/src/main/java/app/Code.java"
if errorlevel 1 (
  echo [ERROR] Compilation failed
  exit /b 1
)

echo [3/4] Creating jar: %MAIN_JAR%
jar --create --file "%MAIN_JAR%" ^
  -C "%BIN%" .
if errorlevel 1 (
  echo [ERROR] JAR creation failed
  exit /b 1
)

echo [4/4] Packaging with jpackage (type exe, win-console)
jpackage ^
  --type exe ^
  --name "%APP_NAME%" ^
  --app-version %APP_VERSION% ^
  --vendor "Ordalia" ^
  --dest "%DIST%" ^
  --input "%BUILD%" ^
  --main-jar "%APP_NAME%.jar" ^
  --main-class %MAIN_CLASS% ^
  --win-console ^
  --win-dir-chooser ^
  --icon "%APP_DIR%\code.ico" ^
  --module-path "%JFX_LIB%" ^
  --add-modules javafx.controls,javafx.fxml,javafx.graphics,javafx.base,javafx.swing
jpackage ^
  --type exe ^
  --name "%APP_NAME%" ^
  --app-version %APP_VERSION% ^
  --vendor "Ordalia" ^
  --dest "%DIST%" ^
  --input "%BUILD%" ^
  --main-jar "%APP_NAME%.jar" ^
  --main-class %MAIN_CLASS% ^
  --win-console ^
  --win-dir-chooser ^
  --icon "%APP_DIR%\code.ico" ^
  --module-path "%JFX_LIB%" ^
  --add-modules javafx.controls,javafx.fxml,javafx.graphics,javafx.base,javafx.swing
  --module-path "%JFX_JMODS%" ^
  --add-modules javafx.controls,javafx.fxml,javafx.graphics,javafx.base,javafx.swing ^
  --java-options "-Dprism.order=sw" "-Dprism.forceGPU=false"
if errorlevel 1 (
  echo [ERROR] jpackage failed
  exit /b 1
)

echo Done. Installer output in %DIST%
exit /b 0

