# Builds the M-Film APK for Sony PMCA cameras (Android 2.3 / API 10).
# No Gradle: ndk-build (the C darkroom, app\jni) -> javac -> d8 -> aapt2 compile + link -> add classes.dex and
# lib\<abi>\libmfilmdev.so + libmfilmui.so -> zipalign -> apksigner.
# The C part needs Android NDK r16b (the last NDK with GCC and android-14, which still runs on Android 2.3.7):
# https://dl.google.com/android/repository/android-ndk-r16b-windows-x86_64.zip unpacked to -Ndk.
# -NoNative builds without it (the darkroom then runs its slower Java bands).
# app\stubs holds compile-only stand-ins for Sony firmware classes (never put into classes.dex).
param(
    [string]$Jdk = "D:\Claude\_tools\jdk17\jdk-17.0.21.1+2",
    [string]$Sdk = "D:\Claude\_tools\android-sdk",
    [string]$BuildTools = "35.0.0",
    [string]$Keystore = "$env:USERPROFILE\.mfilm-sony\probe-debug.keystore",
    [string]$Ndk = "D:\Claude\_tools\android-ndk-r16b",
    [switch]$NoNative,
    [string]$Version = "0.1.5",
    [int]$VersionCode = 134,
    # One file per camera, named as M-Film Canon names its zips: mfilm-<camera>-<version>.apk, with _BETA
    # on a beta version and on cameras nobody has confirmed on a real one yet (all the same APK inside).
    # Canon's names also carry the firmware, because Magic Lantern is built per firmware; this APK is not.
    # The a7, RX, NEX and HX/WX bodies get one file a family (the same APK again): a7 = a7, a7R, a7S,
    # a7R II, a7S II; rx = RX100 III, V, RX10 II-III, RX1R II; nex = NEX-5T, 6; hx-wx = HX60, HX90, HX400, WX500.
    # A body that left beta before its family has its own file: a7-ii, rx100-iv, nex-5r, hx90v.
    [string[]]$Cameras = @("a5000", "a5100", "a6000", "a6300", "a6500", "a7-ii", "a7", "rx100-iv", "rx",
                          "nex-5r", "nex", "hx90v", "hx-wx"),
    [string[]]$Tested = @("a5000", "a5100", "a6000", "a6300", "a6500", "a7-ii", "rx100-iv", "nex-5r", "hx90v")   # same list as CameraBody.TESTED in the app
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$bt = Join-Path $Sdk "build-tools\$BuildTools"
$androidJar = Join-Path $Sdk "platforms\android-10\android.jar"
$out = Join-Path $root "build\app"
$env:JAVA_HOME = $Jdk
$env:PATH = "$Jdk\bin;$env:PATH"
$apkName = "mfilm-sony-$Version.apk"      # the signed APK, kept in build\app; copied out once per camera
$fileVersion = $Version -replace '(?i)-beta$', ''
$isBeta = $fileVersion -ne $Version

function Invoke-Checked([string]$what, [scriptblock]$cmd) {
    & $cmd
    if ($LASTEXITCODE -ne 0) { throw "$what failed (exit $LASTEXITCODE)" }
}

if (Test-Path $out) { Remove-Item -Recurse -Force $out }
New-Item -ItemType Directory -Force "$out\stubs", "$out\classes", "$out\dex" | Out-Null

# 0. The C darkroom and shelf: lib\armeabi-v7a and lib\armeabi\libmfilmdev.so + libmfilmui.so, checked for NEON (it reboots a camera).
$libDir = Join-Path $out "ndk\libs"
if (-not $NoNative) {
    $ndkBuild = Join-Path $Ndk "ndk-build.cmd"
    if (-not (Test-Path $ndkBuild)) { throw "NDK r16b not found at $Ndk (download it, or pass -NoNative)" }
    Invoke-Checked "ndk-build" { & $ndkBuild -C (Join-Path $root "app") NDK_PROJECT_PATH=. APP_BUILD_SCRIPT=jni\Android.mk NDK_APPLICATION_MK=jni\Application.mk NDK_OUT="$out\ndk\obj" NDK_LIBS_OUT=$libDir }
    $objdump = Get-ChildItem -Recurse -Filter "arm-linux-androideabi-objdump.exe" (Join-Path $Ndk "toolchains") | Select-Object -First 1
    foreach ($so in Get-ChildItem -Recurse -Filter "libmfilm*.so" $libDir) {
        if ($objdump) {
            $dis = & $objdump.FullName -d $so.FullName
            $neon = @($dis | Select-String -Pattern '\sv(ld|st)[1-4]\.|\sq[0-9]+\b|\bvmov\.i|\.(i8|i16|i32|i64)\s' )
            if ($neon.Count -gt 0) { throw "NEON instruction in $($so.FullName): $($neon[0])" }
        }
        Write-Output "Native: $($so.FullName) ($($so.Length) bytes, no NEON)"
    }
}

# 1. Compile compile-only Sony stubs.
$stubSrcs = @(Get-ChildItem -Recurse -Filter *.java (Join-Path $root "app\stubs") | ForEach-Object { $_.FullName })
Invoke-Checked "javac stubs" { & "$Jdk\bin\javac.exe" -encoding UTF-8 -source 8 -target 8 -Xlint:-options -bootclasspath $androidJar -d "$out\stubs" @stubSrcs }

# 2. Compile the app and the RAW core (core\src: the ARW reader the darkroom develops from) against Android API 10 + stubs.
$srcs = @(Get-ChildItem -Recurse -Filter *.java (Join-Path $root "app\src"), (Join-Path $root "core\src") | ForEach-Object { $_.FullName })
Invoke-Checked "javac app" { & "$Jdk\bin\javac.exe" -encoding UTF-8 -source 8 -target 8 -Xlint:-options -bootclasspath $androidJar -classpath "$out\stubs" -d "$out\classes" @srcs }

# 3. Dex app classes ONLY for min-api 10 (stubs on classpath only).
$classFiles = @(Get-ChildItem -Recurse -Filter *.class "$out\classes" | ForEach-Object { $_.FullName })
$stubJar = Join-Path $out "stubs.jar"
Invoke-Checked "jar stubs" { & "$Jdk\bin\jar.exe" cf $stubJar -C "$out\stubs" . }
# d8.bat runs through cmd.exe, whose command line stops at 8,191 characters: hand it one jar, not every class file.
$classJar = Join-Path $out "classes.jar"
Invoke-Checked "jar classes" { & "$Jdk\bin\jar.exe" cf $classJar -C "$out\classes" . }
Invoke-Checked "d8" { & "$bt\d8.bat" --release --min-api 10 --lib $androidJar --classpath $stubJar --output "$out\dex" $classJar }

# 4. Safety check: zero com/sony/ classes compiled into app classes.
foreach ($c in $classFiles) {
    if ($c -match "\\com\\sony\\") { throw "Sony stub class leaked into app classes: $c" }
}
$dexBytes = [System.IO.File]::ReadAllBytes("$out\dex\classes.dex")
$dexText = [System.Text.Encoding]::ASCII.GetString($dexBytes)
$refs = [regex]::Matches($dexText, "Lcom/sony/[A-Za-z0-9_/$]+;") | ForEach-Object { $_.Value } | Sort-Object -Unique
Write-Output "Sony types referenced by DEX (provided by camera firmware): $($refs -join ', ')"

# 5. Package manifest (API 10), resources (the name and icon the camera's application list shows) and assets.
#    Fonts, cartridge pictures and film looks are stored uncompressed: Typeface.createFromAsset maps the fonts,
#    and Android 2.3 cannot open a compressed asset larger than 1 MB.
Invoke-Checked "aapt2 compile" { & "$bt\aapt2.exe" compile --dir (Join-Path $root "app\res") -o "$out\res.zip" }
Invoke-Checked "aapt2 link" { & "$bt\aapt2.exe" link -o "$out\unsigned.apk" -I $androidJar --manifest (Join-Path $root "app\AndroidManifest.xml") -A (Join-Path $root "app\assets") -0 ttf -0 lut -0 png -0 wav --min-sdk-version 10 --target-sdk-version 10 --version-code $VersionCode --version-name $Version --replace-version "$out\res.zip" }

# 6. Insert classes.dex.
$py = @'
import sys, zipfile
apk, dex = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk, "a", zipfile.ZIP_DEFLATED) as z:
    z.write(dex, "classes.dex")
'@
$pyFile = Join-Path $out "add_dex.py"
Set-Content -Path $pyFile -Value $py -Encoding ascii
Invoke-Checked "add dex" { python -I $pyFile "$out\unsigned.apk" "$out\dex\classes.dex" }
if (-not $NoNative) {
    $pyLib = @'
import os, sys, zipfile
apk, libs = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk, "a", zipfile.ZIP_DEFLATED) as z:
    for abi in sorted(os.listdir(libs)):
        for name in ("libmfilmdev.so", "libmfilmui.so"):
            so = os.path.join(libs, abi, name)
            if os.path.isfile(so):
                z.write(so, "lib/%s/%s" % (abi, name))
'@
    $pyLibFile = Join-Path $out "add_lib.py"
    Set-Content -Path $pyLibFile -Value $pyLib -Encoding ascii
    Invoke-Checked "add native lib" { python -I $pyLibFile "$out\unsigned.apk" $libDir }
}

# 7. Align & sign.
Invoke-Checked "zipalign" { & "$bt\zipalign.exe" -f 4 "$out\unsigned.apk" "$out\aligned.apk" }
if (-not (Test-Path $Keystore)) { throw "Keystore not found: $Keystore" }
$final = Join-Path $out $apkName
Invoke-Checked "apksigner sign" { & "$bt\apksigner.bat" sign --ks $Keystore --ks-pass pass:android --key-pass pass:android --ks-key-alias mfilmprobe --min-sdk-version 10 --out $final "$out\aligned.apk" }
Invoke-Checked "apksigner verify" { & "$bt\apksigner.bat" verify --min-sdk-version 10 --print-certs $final }

$hash = (Get-FileHash -Algorithm SHA256 $final).Hash
$bytes = (Get-Item $final).Length
Write-Output "APK: $final ($bytes bytes) SHA256=$hash"

# 8. One copy per camera, Canon style: build\mfilm-a6000-0.1.5.apk, mfilm-nex-0.1.5_BETA.apk ...
foreach ($cam in $Cameras) {
    $beta = $isBeta -or -not ($Tested -contains $cam)
    $name = "mfilm-$cam-$fileVersion" + $(if ($beta) { "_BETA" } else { "" }) + ".apk"
    $dest = Join-Path (Join-Path $root "build") $name
    Copy-Item $final $dest -Force
    Write-Output "Camera file: $dest"
}
