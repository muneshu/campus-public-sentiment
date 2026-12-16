@echo off
chcp 65001 >nul
setlocal

if not exist "%~dp0bin" mkdir "%~dp0bin"

where g++ >nul 2>nul
if not errorlevel 1 (
  g++ -std=c++17 -O2 -Wall -Wextra -static -static-libgcc -static-libstdc++ -o "%~dp0bin\rules-engine.exe" "%~dp0src\main.cpp" -lws2_32
  if errorlevel 1 (
    echo [build] g++ 编译失败
    exit /b 1
  )
  echo [build] 编译成功（g++）：engine\bin\rules-engine.exe
  exit /b 0
)

set "VSWHERE=%ProgramFiles(x86)%\Microsoft Visual Studio\Installer\vswhere.exe"
if not exist "%VSWHERE%" (
  echo [build] 未找到 g++，也未找到 Visual Studio 安装器，请安装 MinGW-w64 或 VS C++ 生成工具
  exit /b 1
)

set "VSPATH="
for /f "usebackq tokens=*" %%i in (`"%VSWHERE%" -latest -products * -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath`) do set "VSPATH=%%i"
if not defined VSPATH (
  echo [build] 未找到 Visual Studio C++ 生成工具
  exit /b 1
)

call "%VSPATH%\VC\Auxiliary\Build\vcvars64.bat" >nul
if errorlevel 1 (
  echo [build] vcvars64 初始化失败
  exit /b 1
)

pushd "%~dp0"
cl /nologo /utf-8 /std:c++17 /O2 /EHsc /MT /Fe:bin\rules-engine.exe src\main.cpp /link ws2_32.lib
if errorlevel 1 (
  popd
  echo [build] MSVC 编译失败
  exit /b 1
)
popd

echo [build] 编译成功（MSVC）：engine\bin\rules-engine.exe
