@echo off
setlocal
cd /d "%~dp0.."
if exist jdk-config.cmd call jdk-config.cmd
if exist tools\jdk21\bin\java.exe if "%JAVA_HOME%"=="" set "JAVA_HOME=%CD%\tools\jdk21"
if not "%JAVA_HOME%"=="" set "PATH=%JAVA_HOME%\bin;%PATH%"
cd backend
call "..\tools\apache-maven-3.9.9\bin\mvn.cmd" -DskipTests package %*
endlocal