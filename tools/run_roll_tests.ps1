# Compiles and runs M-Film 0.3 roll unit tests on PC JDK, then verifies generated roll logs
# against Darkrooms' real rolls.py (read-only, python -I -B so zero __pycache__ is written to darkrooms).
param(
    [string]$Jdk = "D:\Claude\_tools\jdk17\jdk-17.0.21.1+2",
    [string]$DarkroomsRepo = "D:\Claude\darkrooms"
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$out = Join-Path $root "build\roll-test"
$fixture = Join-Path $root "build\darkrooms-fixture"
$jpgFixture = "$fixture-jpgonly"
if (Test-Path $out) { Remove-Item -Recurse -Force $out }
if (Test-Path $fixture) { Remove-Item -Recurse -Force $fixture }
if (Test-Path $jpgFixture) { Remove-Item -Recurse -Force $jpgFixture }
New-Item -ItemType Directory -Force $out | Out-Null

$srcs = @(
    Get-ChildItem -Recurse -Filter *.java (Join-Path $root "app\src\app\mfilm\sony\roll") | ForEach-Object { $_.FullName }
) + @(
    Get-ChildItem -Recurse -Filter *.java (Join-Path $root "app\test\app\mfilm\sony\roll") | ForEach-Object { $_.FullName }
)

Write-Output "=== 1. Compiling & running RollTests (Java) ==="
& "$Jdk\bin\javac.exe" -encoding UTF-8 -source 8 -target 8 -Xlint:-options -d $out @srcs
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

& "$Jdk\bin\java.exe" -Xmx256m -cp $out app.mfilm.sony.roll.RollTests $fixture
if ($LASTEXITCODE -ne 0) { throw "RollTests failed" }

Write-Output ""
Write-Output "=== 2. Verifying generated MFILM/ROLL_nnn.TXT with Darkrooms rolls.py (read-only, python -I -B) ==="
$pyScript = @"
import sys
from pathlib import Path
assert sys.dont_write_bytecode, "Expected python -B (dont_write_bytecode)"
sys.path.insert(0, r'$DarkroomsRepo\app')
from darkrooms import rolls

fixture = Path(r'$fixture')
p1 = rolls.parse_log(fixture / 'MFILM' / 'ROLL_001.TXT')
assert p1['number'] == '001', p1
assert p1['film_raw'] == 'portra400', p1
assert p1['exposures'] == 36, p1
assert p1['rewound'] == '2026-12-11 22:05:00', p1
assert len(p1['frames']) == 3, p1
assert [f['name'] for f in p1['frames']] == ['DSC05542.ARW', 'DSC05543.ARW', '_DSC5544.ARW'], p1
assert p1['frames'][0]['fstop'] == 4.0, p1
assert p1['frames'][1]['fstop'] == 5.6, p1
assert p1['frames'][2]['fstop'] is None, p1
print('  PASS  rolls.parse_log(ROLL_001.TXT): 3 frames, rewound, f-stops & comment skip OK')

p2 = rolls.parse_log(fixture / 'MFILM' / 'ROLL_002.TXT')
assert p2['number'] == '002', p2
assert p2['film_raw'] == 'hp5', p2
assert p2['exposures'] == 24, p2
assert p2['rewound'] is None, p2
assert len(p2['frames']) == 2, p2
print('  PASS  rolls.parse_log(ROLL_002.TXT): 2 frames, open roll OK')

res = rolls.scan(fixture)
assert res['notes'] == [], f"Unexpected scan notes: {res['notes']}"
assert len(res['rolls']) == 2, f"Expected 2 rolls, got {len(res['rolls'])}"
by_num = {r['number']: r for r in res['rolls']}
assert by_num['001']['film'] == 'portra400' and by_num['001']['present'] == 3 and by_num['001']['shot'] == 3, by_num['001']
assert by_num['002']['film'] == 'hp5' and by_num['002']['present'] == 2 and by_num['002']['shot'] == 2, by_num['002']
print('  PASS  rolls.scan(fixture): 2 rolls matched to DCIM/100MSDCF/*.ARW, 5/5 frames present, 0 warnings')

jpg_fixture = Path(r'$jpgFixture')
res_jpg = rolls.scan(jpg_fixture)
assert len(res_jpg['rolls']) == 1, res_jpg
r_jpg = res_jpg['rolls'][0]
assert r_jpg['shot'] == 1 and r_jpg['present'] == 0, r_jpg
assert any('missing' in str(n).lower() for n in res_jpg['notes']), res_jpg['notes']
print('  PASS  rolls.scan(jpg-only fixture): confirmed JPEG-only frame reported as missing in Darkrooms')
"@
$pyFile = Join-Path $out "verify_darkrooms.py"
Set-Content -Path $pyFile -Value $pyScript -Encoding utf8
python -I -B $pyFile
if ($LASTEXITCODE -ne 0) { throw "Darkrooms rolls.py verification failed" }

# Clean up temporary fixtures after verification
Remove-Item -Recurse -Force $fixture -ErrorAction SilentlyContinue
Remove-Item -Recurse -Force $jpgFixture -ErrorAction SilentlyContinue
Write-Output "ALL ROLL + DARKROOMS TESTS PASSED"
