# Compiles UiEngine (who draws the shelf: C or Java, #328) and runs UiEngineTests on the PC JDK.
param(
    [string]$Jdk = "D:\Claude\_tools\jdk17\jdk-17.0.21.1+2"
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$out = Join-Path $root "build\ui-engine-test"
if (Test-Path $out) { Remove-Item -Recurse -Force $out }
New-Item -ItemType Directory -Force $out | Out-Null

$srcs = @(
    (Join-Path $root "app\src\app\mfilm\sony\app\UiEngine.java"),
    (Join-Path $root "app\test\app\mfilm\sony\app\UiEngineTests.java")
)
& "$Jdk\bin\javac.exe" -encoding UTF-8 -source 8 -target 8 -Xlint:-options -d $out @srcs
if ($LASTEXITCODE -ne 0) { throw "javac failed" }
& "$Jdk\bin\java.exe" -cp $out app.mfilm.sony.app.UiEngineTests
exit $LASTEXITCODE
