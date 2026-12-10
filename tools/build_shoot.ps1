# Builds the M-Film Sony shoot probe APK (phase 1b) for PlayMemories Camera Apps bodies (Android 2.3 / API 10).
# No Gradle: javac -> d8 -> aapt2 link -> add classes.dex -> zipalign -> apksigner.
# shoot\stubs holds compile-only stand-ins for Sony classes that exist in the camera firmware.
# They are compiled to a separate folder, used only as a classpath, and never put into the APK.
# Usage: tools\build_shoot.ps1 [-Keystore path] [-Jdk path] [-Sdk path]
param(
    [string]$Jdk = "D:\Claude\_tools\jdk17\jdk-17.0.21.1+2",
    [string]$Sdk = "D:\Claude\_tools\android-sdk",
    [string]$BuildTools = "35.0.0",
    [string]$Keystore = "$env:USERPROFILE\.mfilm-sony\probe-debug.keystore",
    [string]$Version = "0.2.2",
    [int]$VersionCode = 5
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$bt = Join-Path $Sdk "build-tools\$BuildTools"
$androidJar = Join-Path $Sdk "platforms\android-10\android.jar"
$out = Join-Path $root "build\shoot"
$env:JAVA_HOME = $Jdk
$env:PATH = "$Jdk\bin;$env:PATH"
$apkName = "mfilm-sony-probe-$Version.apk"

function Invoke-Checked([string]$what, [scriptblock]$cmd) {
    & $cmd
    if ($LASTEXITCODE -ne 0) { throw "$what failed (exit $LASTEXITCODE)" }
}

if (Test-Path $out) { Remove-Item -Recurse -Force $out }
New-Item -ItemType Directory -Force "$out\stubs", "$out\classes", "$out\dex" | Out-Null

# 1. Compile the stubs (classpath only).
$stubSrcs = @(Get-ChildItem -Recurse -Filter *.java (Join-Path $root "shoot\stubs") | ForEach-Object { $_.FullName })
Invoke-Checked "javac stubs" { & "$Jdk\bin\javac.exe" -encoding UTF-8 -source 8 -target 8 -Xlint:-options -bootclasspath $androidJar -d "$out\stubs" @stubSrcs }

# 2. Compile the app against Android 2.3 + stubs.
$srcs = @(Get-ChildItem -Recurse -Filter *.java (Join-Path $root "shoot\src") | ForEach-Object { $_.FullName })
Invoke-Checked "javac" { & "$Jdk\bin\javac.exe" -encoding UTF-8 -source 8 -target 8 -Xlint:-options -bootclasspath $androidJar -classpath "$out\stubs" -d "$out\classes" @srcs }

# 3. Dex only the app classes for API 10. Stubs are a library, not part of the program.
$classFiles = @(Get-ChildItem -Recurse -Filter *.class "$out\classes" | ForEach-Object { $_.FullName })
$stubJar = Join-Path $out "stubs.jar"
Invoke-Checked "jar stubs" { & "$Jdk\bin\jar.exe" cf $stubJar -C "$out\stubs" . }
Invoke-Checked "d8" { & "$bt\d8.bat" --release --min-api 10 --lib $androidJar --classpath $stubJar --output "$out\dex" @classFiles }

# 4. Make sure no Sony class ended up in the dex.
$dexBytes = [System.IO.File]::ReadAllBytes("$out\dex\classes.dex")
$dexText = [System.Text.Encoding]::ASCII.GetString($dexBytes)
$defined = [regex]::Matches($dexText, "Lcom/sony/[A-Za-z0-9_/$]+;") | ForEach-Object { $_.Value } | Sort-Object -Unique
Write-Output "Sony types referenced by the dex (must come from the camera): $($defined -join ', ')"
foreach ($c in $classFiles) { if ($c -match "\\com\\sony\\") { throw "Sony class compiled into the app: $c" } }

# 5. Manifest-only resource package.
Invoke-Checked "aapt2 link" { & "$bt\aapt2.exe" link -o "$out\unsigned.apk" -I $androidJar --manifest (Join-Path $root "shoot\AndroidManifest.xml") --min-sdk-version 10 --target-sdk-version 10 --version-code $VersionCode --version-name $Version }

# 6. Add classes.dex.
$py = @'
import sys, zipfile
apk, dex = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk, "a", zipfile.ZIP_DEFLATED) as z:
    z.write(dex, "classes.dex")
'@
$pyFile = Join-Path $out "add_dex.py"
Set-Content -Path $pyFile -Value $py -Encoding ascii
Invoke-Checked "add dex" { python -I $pyFile "$out\unsigned.apk" "$out\dex\classes.dex" }

# 7. Align.
Invoke-Checked "zipalign" { & "$bt\zipalign.exe" -f 4 "$out\unsigned.apk" "$out\aligned.apk" }

# 8. Sign with the same local test key as 0.1.x so the camera installs it over the old probe.
if (-not (Test-Path $Keystore)) { throw "Keystore not found: $Keystore (it must be the 0.1.x key, or the camera will refuse the update)" }
$final = Join-Path (Join-Path $root "build") $apkName
Invoke-Checked "apksigner" { & "$bt\apksigner.bat" sign --ks $Keystore --ks-pass pass:android --key-pass pass:android --ks-key-alias mfilmprobe --min-sdk-version 10 --out $final "$out\aligned.apk" }
Invoke-Checked "apksigner verify" { & "$bt\apksigner.bat" verify --min-sdk-version 10 --print-certs $final }
$hash = (Get-FileHash -Algorithm SHA256 $final).Hash
Write-Output "APK: $final ($([math]::Round((Get-Item $final).Length / 1KB, 1)) KB) SHA256=$hash"
