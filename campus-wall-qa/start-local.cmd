@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist out mkdir out

set "JAVA_EXE=java"
if exist "D:\JDK\jdk-17.0.19\bin\java.exe" set "JAVA_EXE=D:\JDK\jdk-17.0.19\bin\java.exe"

echo Starting campus-wall-qa on http://localhost:8080/ ...
"%JAVA_EXE%" -Dfile.encoding=UTF-8 -jar "dist\campus-wall-qa-1.0.0-SNAPSHOT.jar" --server 8080 > "out\server-8080.log" 2>&1
