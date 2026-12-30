# 本地启动脚本：后台运行问答服务并写入日志
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root
if (-not (Test-Path "out")) { New-Item -ItemType Directory -Path "out" | Out-Null }

$java = "java"
$localJdk = "D:\JDK\jdk-17.0.19\bin\java.exe"
if (Test-Path $localJdk) { $java = $localJdk }

Start-Process -FilePath $java `
    -ArgumentList @("-Dfile.encoding=UTF-8", "-jar", "dist\campus-wall-qa-1.0.0-SNAPSHOT.jar", "--server", "8080") `
    -WorkingDirectory $root `
    -WindowStyle Hidden `
    -RedirectStandardOutput (Join-Path $root "out\server-8080.log") `
    -RedirectStandardError (Join-Path $root "out\server-8080.err.log") `
    -Wait
