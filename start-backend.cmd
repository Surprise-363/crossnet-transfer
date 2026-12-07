@echo off
setlocal
cd /d "%~dp0"

if exist "db-config.cmd" call "db-config.cmd"
if exist "jdk-config.cmd" call "jdk-config.cmd"
if exist "tools\jdk21\bin\java.exe" (
  if "%JAVA_HOME%"=="" set "JAVA_HOME=%~dp0tools\jdk21"
)
if not "%JAVA_HOME%"=="" (
  set "PATH=%JAVA_HOME%\bin;%PATH%"
  echo JDK: %JAVA_HOME%
)

if "%SERVER_PORT%"=="" set SERVER_PORT=8080
if "%DB_HOST%"=="" set DB_HOST=127.0.0.1
if "%DB_PORT%"=="" set DB_PORT=3306
if "%DB_NAME%"=="" set DB_NAME=crossnet_transfer
if "%DB_USER%"=="" set DB_USER=root
if "%DB_PASSWORD%"=="" set DB_PASSWORD=root

echo ==========================================
echo  跨网文件传输系统 - 后端
echo  MySQL: %DB_HOST%:%DB_PORT% / %DB_NAME%
echo  端口:   %SERVER_PORT%
echo ==========================================

cd backend

if /I not "%~1"=="nobuild" (
  echo 正在构建后端...
  call "..\tools\apache-maven-3.9.9\bin\mvn.cmd" -q -DskipTests package
  if errorlevel 1 (
    echo 后端构建失败，请检查上方日志。
    pause
    exit /b 1
  )
)

if not exist "run" mkdir "run"
copy /Y "target\crossnet-transfer-1.0.0.jar" "run\crossnet-transfer.jar" >nul
if errorlevel 1 (
  echo 复制运行包失败，可能已有后端实例在运行，请先停止旧进程。
  pause
  exit /b 1
)

java -jar "run\crossnet-transfer.jar"
endlocal
pause