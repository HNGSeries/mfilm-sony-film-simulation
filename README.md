# M-Film for Sony (PlayMemories Camera Apps bodies)

Current app build: **0.1.3 Beta** (one version number for every body; this build adds the group 1 bodies below to the first 0.1.3 Beta, which was A5000 only).

## Supported cameras

| Body | Model name | Status |
|---|---|---|
| Sony a5000 | ILCE-5000 | Runs on the real camera (beta builds) |
| Sony a5100 | ILCE-5100 | Built for it; not yet run on a real camera |
| Sony a6000 | ILCE-6000 | Built for it; not yet run on a real camera |
| Sony a6300 | ILCE-6300 | Built for it; not yet run on a real camera |
| Sony a6500 | ILCE-6500 | Built for it; not yet run on a real camera |

All five run the same APK. The four group 1 bodies are expected to share the a5000's PlayMemories Camera Apps platform, firmware calls and ARW2 raw format (not yet confirmed on a real body: the `camera:` line in `MFILM.LOG` will show it).
What differs per body is in two places: `CameraColor.camXyzFor` (colour matrix, from LibRaw) and
`app/.../CameraBody` (reads the model and the active display, logs them to `MFILM/MFILM.LOG`).
Any other PlayMemories body still starts, with an "UNTESTED CAMERA" warning. Test guide: `docs/group1-test-th.md`.

**Custom controls.** On bodies with more controls than the a5000, Settings has seven extra rows
(Second dial, Third dial, C1, C2, C3, AEL, Fn button) that set what each does on the shooting screen:
a dial turns the selected value, always one value (shutter, aperture, ISO, exp. comp) or nothing; a button
selects a value for the dials, moves to the next value, steps the shooting mode, steps the viewfinder style
or opens the roll. The rules are pure Java in `roll/KeyMap` (unit-tested); the rows are hidden on the a5000.
The scan codes of Fn/AEL/C1-C3 come from the OpenMemories ScalarInput constants and are not yet confirmed
on a real body; the first press of every key the a5000 does not have is logged as `key: extra`.

## What is here

| Path | What |
|---|---|
| `core/src` | Pure-Java ARW reader: TIFF/SR2 parse, SR2 decrypt, ARW2 decode, streaming preview developer (no Android deps, Java 6 API) |
| `core/test` | `CoreTests`: 9 unit tests + 4 tests against a real a5000 ARW and a LibRaw reference dump |
| `probe/` | "M-Film Probe" camera app (Android 2.3 / API 10): measures heap, card speed, ARW decode and develop time on the body, writes `MFILM/PROBE.TXT` + `PROBE.JPG` (1/2 size) + `PROBE_Q.JPG` (1/4 size), then runs a guided key test |
| `tools/run_core_tests.ps1` | Compile and run the core tests on the PC |
| `tools/build_probe.ps1` | Build and sign the probe APK without Gradle (javac, d8, aapt2, zipalign, apksigner) |
| `docs/a5000-probe-th.md` | Thai install and test guide for the a5000 |
| `app/` | The M-Film camera app, 0.1.0 beta: film shelf, roll logging, five viewfinder styles, boot and rewind animations, and the in-camera darkroom (`app/src/.../dark`: develops a roll's ARW files into JPEG prints in `MFILM/ROLLnnn`). Canvas UI in `MFilmOverlayView` with `HudPainter`, `ScenePainter`, `Dither`; name and icon in `app/res` |
| `app/assets` | Barlow fonts, the 79 film colour tables (`looks/`, CC BY-SA 4.0 in part, see `THIRD_PARTY.md`) and the cartridge pictures (`cans/`) |
| `art/canisters` | The cartridge drawings: `liveries.py` describes each stock's label after a photograph of the real one, `render.py` draws it, `gen.py` writes `masters/<key>.png` (square pixels, with the leader, for any port to use) and the Sony app's sizes |
| `art/icon` | The launcher icon and its script |
| `art/sounds` | `make_sounds.py` synthesises the rewind sounds (no recordings) into `app/assets/sounds/*.wav` |
| `app/donate.txt`, `tools/gen_donate.py` | The donate link and the social accounts of the About page; the script turns them into `DonateCode.java` (QR code drawn by the app; needs `pip install segno`) |
| `tools/gen_looks.py` | Brings the colour tables and per-stock numbers over from the Canon repository |
| `tools/build_app.ps1` | Build and sign the M-Film app APK, then copy it once per camera with the M-Film Canon naming: `build\mfilm-<camera>-<version>[_BETA].apk` (e.g. `mfilm-a6000-0.1.3_BETA.apk`; `_BETA` for a beta version or a camera not yet tried, `-Tested a5000` drops it; all copies are the same APK, no firmware in the name because one APK runs on every firmware) |
| `tools/ui-preview/` | PC preview of the app UI with Robolectric: renders every screen to `build/ui-preview/*.png`, checks the cached-layer drawing against drawing everything, times animation frames (`mvn test`) |
| `docs/a5000-mfilm-*-th.md` | Thai install and test guides for each app build |

## Build and test

```powershell
# core tests (sample ARW and LibRaw reference are not in the repo)
tools\run_core_tests.ps1 -Sample path\to\a5000.ARW -Ref path\to\refout\a5000

# probe APK -> build\mfilm-sony-probe-0.1.1.apk
tools\build_probe.ps1
```

Needs JDK 17 and Android SDK build-tools 35 + platform android-10 (paths are parameters of the scripts).
The signing key is a local test key created on first build in `%USERPROFILE%\.mfilm-sony\`, never in the repo.

## Status (2026-12-10)

- PC: 13/13 core tests pass; raw decode is bit-exact against LibRaw on all 20,122,624 pixels of the a5000 sample.
- Emulator (Android 14, x86_64): probe runs end to end on the sample ARW; preview and JPEG look correct.
- Real a5000, probe 0.1.0 (firmware 1.10): runs to DONE. Java heap max 24MB, card write 3.2 MB/s, raw strip read 9.7 MB/s, ARW parse OK. Every bitmap failed with OOM (no JPEG), most likely because the 14MB alloc test ran first and the heap footprint did not shrink. 0.1.1 moves that test to the end and logs the footprint to check this.
- Real a5000, probe 0.1.1: **not tested yet**. Develop time, display colour depth and named key codes are still open.
- PC, 0.1.3 Beta with group 1 bodies (2026-12-15): core tests 13/13 with the a5000 sample (9/9 without it), roll tests 27/27 + Darkrooms check pass. Six public sample ARW files from
  raw.pixls.us (a5100, a6000, two a6300, two a6500) all parse as ARW2, crop to 6000x4000 and develop through the
  in-camera darkroom with a 16 MB Java heap, with the body's own colour matrix.

## Known limits

- Only ARW2 (compressed, 8 bits/pixel) is decoded. Uncompressed ARW and lossless (ARW 4/5) from newer bodies are not:
  if a body's menu offers a RAW file type, keep it on "Compressed".
- Colour matrices: ILCE-5000/5100/6000 and ILCE-6300/6500 (LibRaw). Other bodies fall back to identity colour.
- The app draws for the 16:9 LCD. On the a6000/a6300/a6500 viewfinder the picture may look narrower; use the LCD
  until this is checked on a real body.
- White level uses the camera tag (15360 on the a5000); LibRaw uses 16383. To be decided with real shots.
- Bayer handling assumes an RGGB pattern with an even crop origin.

## License

GPL-3.0. See `LICENSE`. Third-party notes are in `THIRD_PARTY.md`.
