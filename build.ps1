param(
    [Parameter(Mandatory=$true)][string]$Base,
    [string]$Service = "",
    [string]$JavacPath = "javac"
)

$javac = Get-Command $JavacPath -ErrorAction SilentlyContinue
if (-not $javac) {
    $javac = Get-ChildItem "$env:LOCALAPPDATA\Microsoft\OpenJDK", "C:\Program Files\Microsoft", "C:\temp\portable-jdk" `
        -Filter javac.exe -Recurse -ErrorAction SilentlyContinue |
        Select-Object -First 1
}
if (-not $javac) {
    throw "javac not found. Install JDK 17+ or pass -JavacPath."
}
$javacExe = if ($javac -is [System.IO.FileInfo]) { $javac.FullName } else { $javac.Source }
$javaExe = Join-Path (Split-Path $javacExe) "java.exe"

$targets = if ($Service -ne "") { @($Service) } else { @("auth-service", "feed-service", "rankings-service") }
foreach ($name in $targets) {
    $dir = Join-Path $Base $name
    $out = Join-Path $dir "out"
    New-Item -ItemType Directory -Force -Path $out | Out-Null
    Write-Output "=== Building $name ==="
    & $javacExe -encoding UTF-8 -d $out (Join-Path $Base "common\Common.java") (Join-Path $dir "Main.java")
    if ($LASTEXITCODE -ne 0) {
        throw "$name compilation failed"
    }
    Write-Output "Run: & `"$javaExe`" -cp `"$out`" Main"
}
