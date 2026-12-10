# Compiles the Sony core and runs CoreTests on the PC JDK.
# Usage: tools\run_core_tests.ps1 [-Sample path\to\a5000.ARW -Ref path\to\refprefix]
param(
    [string]$Sample = "",
    [string]$Ref = "",
    [string]$Jdk = "D:\Claude\_tools\jdk17\jdk-17.0.21.1+2"
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$out = Join-Path $root "build\core-test"
if (Test-Path $out) { Remove-Item -Recurse -Force $out }
New-Item -ItemType Directory -Force $out | Out-Null

$srcs = @(Get-ChildItem -Recurse -Filter *.java (Join-Path $root "core\src"), (Join-Path $root "core\test") | ForEach-Object { $_.FullName })
& "$Jdk\bin\javac.exe" -encoding UTF-8 -d $out @srcs
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

$testArgs = @()
if ($Sample -and $Ref) { $testArgs = @($Sample, $Ref, (Join-Path $root "build\preview")) }
& "$Jdk\bin\java.exe" -Xmx512m -cp $out app.mfilm.sony.core.CoreTests @testArgs
exit $LASTEXITCODE
