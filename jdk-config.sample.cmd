@echo off
rem 复制为 jdk-config.cmd 并填写本机 JDK21 路径（项目本地生效，不改系统全局）
set "JAVA_HOME=C:\path\to\jdk-21"
set "PATH=%JAVA_HOME%\bin;%PATH%"