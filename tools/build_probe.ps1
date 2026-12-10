# Builds the M-Film Sony probe APK (Android 2.3 / API 10, for PlayMemories Camera Apps bodies).
# No Gradle: javac -> d8 -> aapt2 link -> add classes.dex -> zipalign -> apksigner.
# Usage: tools\build_probe.ps1 [-Keystore path] [-Jdk path] [-Sdk path]
# The signing key is a local test key kept OUTSIDE the repo. It is created on first run.
param(
    [string]$Jdk = "D:\Claude\_tools\jdk17\jdk-17.0.21.1+2",
    [string]$Sdk = "D:\Claude\_tools\android-sdk",
    [string]$BuildTools = "35.0.0",
    [string]$Keystore = "$env:USERPROFILE\.mfilm-sony\probe-debug.keystore",
    [string]$Version = "0.1.0",
    [int]$VersionCode = 1
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$bt = Join-Path $Sdk "build-tools\$BuildTools"
$androidJar = Join-Path $Sdk "platforms\android-10\android.jar"
$out = Join-Path $root "build\probe"
$env:JAVA_HOME = $Jdk
$env:PATH = "$Jdk\bin;$env:PATH"
$apkName = "mfilm-sony-probe-$Version.apk"

function Invoke-Checked([string]$what, [scriptblock]$cmd) {
    & $cmd
    if ($LASTEXITCODE -ne 0) { throw "$what failed (exit $LASTEXITCODE)" }
}

if (Test-Path $out) { Remove-Item -Recurse -Force $out }
New-Item -ItemType Directory -Force "$out\classes", "$out\dex" | Out-Null

# 1. Compile core + probe against the Android 2.3 API so nothing newer slips in.
$srcs = @(Get-ChildItem -Recurse -Filter *.java (Join-Path $root "core\src"), (Join-Path $root "probe\src") | ForEach-Object { $_.FullName })
Invoke-Checked "javac" { & "$Jdk\bin\javac.exe" -encoding UTF-8 -source 8 -target 8 -Xlint:-options -bootclasspath $androidJar -d "$out\classes" @srcs }

# 2. Dex for API 10 (d8 desugars Java 8 syntax).
$classFiles = @(Get-ChildItem -Recurse -Filter *.class "$out\classes" | ForEach-Object { $_.FullName })
Invoke-Checked "d8" { & "$bt\d8.bat" --release --min-api 10 --lib $androidJar --output "$out\dex" @classFiles }

# 3. Manifest-only resource package.
Invoke-Checked "aapt2 link" { & "$bt\aapt2.exe" link -o "$out\unsigned.apk" -I $androidJar --manifest (Join-Path $root "probe\AndroidManifest.xml") --min-sdk-version 10 --target-sdk-version 10 --version-code $VersionCode --version-name $Version }

# 4. Add classes.dex.
$py = @'
import sys, zipfile
apk, dex = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk, "a", zipfile.ZIP_DEFLATED) as z:
    z.write(dex, "classes.dex")
'@
$pyFile = Join-Path $out "add_dex.py"
Set-Content -Path $pyFile -Value $py -Encoding ascii
Invoke-Checked "add dex" { python -I $pyFile "$out\unsigned.apk" "$out\dex\classes.dex" }

# 5. Align.
Invoke-Checked "zipalign" { & "$bt\zipalign.exe" -f 4 "$out\unsigned.apk" "$out\aligned.apk" }

# 6. Sign with a local test key (v1 signature is what Android 2.3 checks).
if (-not (Test-Path $Keystore)) {
    New-Item -ItemType Directory -Force (Split-Path -Parent $Keystore) | Out-Null
    Invoke-Checked "keytool" { & "$Jdk\bin\keytool.exe" -genkeypair -keystore $Keystore -storepass android -keypass android -alias mfilmprobe -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=M-Film Sony Probe (test key)" }
}
$final = Join-Path (Join-Path $root "build") $apkName
Invoke-Checked "apksigner" { & "$bt\apksigner.bat" sign --ks $Keystore --ks-pass pass:android --key-pass pass:android --ks-key-alias mfilmprobe --min-sdk-version 10 --out $final "$out\aligned.apk" }
Invoke-Checked "apksigner verify" { & "$bt\apksigner.bat" verify --min-sdk-version 10 --print-certs $final }
Write-Output "APK: $final ($([math]::Round((Get-Item $final).Length / 1KB, 1)) KB)"

