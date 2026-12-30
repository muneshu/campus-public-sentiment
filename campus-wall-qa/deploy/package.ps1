# 本地打包：编译源码并生成可上传到华为云的一键部署包
# 用法：powershell -NoProfile -ExecutionPolicy Bypass -File deploy\package.ps1
$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$OutputEncoding = [System.Text.Encoding]::UTF8
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

$classes = Join-Path $root "out\main"
$stageName = ".stage-" + [guid]::NewGuid().ToString("N")
$stage = Join-Path $root ("dist\" + $stageName)
$distDir = Join-Path $root "dist\deploy"
$archive = Join-Path $distDir "campus-wall-qa-deploy.tar.gz"

Write-Host "[1/4] Compiling sources ..."
if (Test-Path $classes) { Remove-Item -Recurse -Force $classes }
New-Item -ItemType Directory -Path $classes -Force | Out-Null
$sources = Get-ChildItem -Path (Join-Path $root "src\main\java") -Recurse -Filter *.java |
    ForEach-Object { $_.FullName }
& javac -encoding UTF-8 --release 17 -d $classes @sources
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "[2/4] Building app.jar ..."
$jar = Join-Path $stage "app.jar"
New-Item -ItemType Directory -Path $stage -Force | Out-Null
& jar --create --file $jar --main-class com.campuswall.qa.QaApplication -C $classes .
if ($LASTEXITCODE -ne 0) { throw "jar failed" }

Write-Host "[3/4] Collecting config and installer ..."
$configStage = Join-Path $stage "config"
New-Item -ItemType Directory -Path $configStage -Force | Out-Null
foreach ($name in @("banned-words.txt", "knowledge-docs.txt", "qa-config.txt", "qa-rules.txt", "crawl-sources.txt")) {
    $src = Join-Path $root "config\$name"
    if (Test-Path $src) { Copy-Item $src $configStage }
}
Copy-Item (Join-Path $root "deploy\install.sh") $stage

Write-Host "[4/4] Creating deployment package ..."
New-Item -ItemType Directory -Path $distDir -Force | Out-Null
if (Test-Path $archive) { Remove-Item -Force $archive }
# 用相对路径调用 tar，避免 Windows 盘符路径在 GNU tar 下被误解析
Push-Location $root
try {
    & tar.exe -czf "dist/deploy/campus-wall-qa-deploy.tar.gz" -C ("dist/" + $stageName) .
    if ($LASTEXITCODE -ne 0) { throw "tar failed" }
} finally {
    Pop-Location
}
Remove-Item -Recurse -Force $stage

$size = [math]::Round((Get-Item $archive).Length / 1MB, 2)
Write-Host ""
Write-Host "Package created: $archive ($size MB)"
Write-Host "Upload with: scp `"$archive`" ubuntu@<server-public-ip>:/tmp/"
