# Developing M-Film for Sony

Notes for people who want to build the app, read the code or port it to another body.
The user-facing README is [../README.md](../README.md).

## What is here

| Path | What |
|---|---|
| `core/src` | Pure-Java ARW reader: TIFF/SR2 parse, SR2 decrypt, ARW2 decode, streaming preview developer (no Android deps, Java 6 API) |
| `core/test` | `CoreTests`: 9 unit tests + 4 tests against a real a5000 ARW and a LibRaw reference dump |
| `probe/` | "M-Film Probe" camera app (Android 2.3 / API 10): measures heap, card speed, ARW decode and develop time on the body, writes `MFILM/PROBE.TXT` + `PROBE.JPG` (1/2 size) + `PROBE_Q.JPG` (1/4 size), then runs a guided key test |
| `app/` | The M-Film camera app: film shelf, roll logging, five viewfinder styles, boot and rewind animations, and the in-camera darkroom (`app/src/.../dark`: develops a roll's ARW files into JPEG prints in `MFILM/ROLLnnn`). Canvas UI in `MFilmOverlayView` with `HudPainter`, `ScenePainter`, `Dither`; name and icon in `app/res` |
| `app/assets` | The fonts (`fonts/`, Barlow with Cyrillic, Greek, Thai and CJK added, see `THIRD_PARTY.md`), the translations (`lang/<code>.txt`, one file per language, see [../tools/i18n/README.md](../tools/i18n/README.md)), the 79 film colour tables (`looks/`, CC BY-SA 4.0 in part, see `THIRD_PARTY.md`) and the cartridge pictures (`cans/`) |
| `art/canisters` | The cartridge drawings: `liveries.py` describes each stock's label after a photograph of the real one, `render.py` draws it, `gen.py` writes `masters/<key>.png` (square pixels, with the leader, for any port to use) and the Sony app's sizes |
| `art/icon` | The launcher icon and its script |
| `art/sounds` | `make_sounds.py` synthesises the rewind sounds (no recordings) into `app/assets/sounds/*.wav` |
| `app/donate.txt`, `tools/gen_donate.py` | The donate link and the social accounts of the About page; the script turns them into `DonateCode.java` (QR code drawn by the app; needs `pip install segno`) |
| `installer/` | The one-click desktop installer (Windows, macOS), built on Sony-PMCA-RE. User guide: [installer.md](installer.md) |
| `tools/gen_looks.py` | Brings the colour tables and per-stock numbers over from the Canon repository |
| `tools/i18n/` | `check.py` checks the translation files against the texts in the code; `build_fonts.py` builds the fonts in `app/assets/fonts` |
| `tools/build_app.ps1` | Build and sign the M-Film app APK, then copy it once per camera with the M-Film Canon naming: `build\mfilm-<camera>-<version>[_BETA].apk` (e.g. `mfilm-a6000-0.1.3_BETA.apk`; `_BETA` for a beta version or a camera not yet tried, `-Tested a5000` drops it; all copies are the same APK, no firmware in the name because one APK runs on every firmware) |
| `tools/run_core_tests.ps1` | Compile and run the core tests on the PC |
| `tools/build_probe.ps1` | Build and sign the probe APK without Gradle (javac, d8, aapt2, zipalign, apksigner) |
| `tools/ui-preview/` | PC preview of the app UI with Robolectric: renders every screen to `build/ui-preview/*.png`, checks the cached-layer drawing against drawing everything, times animation frames (`mvn test`) |
| `docs/a5000-*-th.md`, `docs/group1-test-th.md` | Thai install and test guides for each build |

## Per-body code

All supported bodies run the same APK. What differs per body is in two places: `CameraColor.camXyzFor`
(colour matrix, from LibRaw) and `app/.../CameraBody` (reads the model and the active display, logs them to
`MFILM/MFILM.LOG`). Any other PlayMemories body still starts, with an "UNTESTED CAMERA" warning.

**Custom controls.** On bodies with more controls than the a5000, Settings has seven extra rows
(Second dial, Third dial, C1, C2, C3, AEL, Fn button). The rules are pure Java in `roll/KeyMap` (unit-tested);
the rows are hidden on the a5000. The scan codes of Fn/AEL/C1-C3 come from the OpenMemories ScalarInput
constants and are not yet confirmed on a real body; the first press of every key the a5000 does not have is
logged as `key: extra`.

## Build and test

```powershell
# core tests (sample ARW and LibRaw reference are not in the repo)
tools\run_core_tests.ps1 -Sample path\to\a5000.ARW -Ref path\to\refout\a5000

# the app -> build\mfilm-<camera>-<version>_BETA.apk
tools\build_app.ps1

# probe APK -> build\mfilm-sony-probe-0.1.1.apk
tools\build_probe.ps1
```

Needs JDK 17 and Android SDK build-tools 35 + platform android-10 (paths are parameters of the scripts).
The signing key is a local key created on first build in `%USERPROFILE%\.mfilm-sony\`, never in the repo.

## Known limits

- Only ARW2 (compressed) is decoded. Uncompressed ARW and lossless (ARW 4/5) from newer bodies are not:
  if a body's menu offers a RAW file type, keep it on "Compressed".
- Colour matrices (LibRaw colordata): ILCE-5000/5100/6000, 6300/6500, a7 and a7 II families, RX100 III-V, RX10 II-III,
  RX1R II, NEX-5R/5T/6. Other bodies fall back to identity colour. HX/WX bodies shoot JPEG only: the darkroom
  develops the JPEG (FilmDeveloper.developJpeg, sRGB to linear ^0.72).
- Screens are 854 units wide and as high as the display's shape asks for (`DisplayShape.layoutHeight`): 480 on a 16:9 LCD
  (NEX, a5000, a6000 class), 640 on a 4:3 one (a7, RX, HX/WX, every EVF), 569 on 3:2. DisplayWatch follows the camera's
  own report (`DisplayManager`), `CameraBody.panelAspect` is used until it speaks. Preview a shape with
  `mvn -o test -Dtest='RenderTest#render' -Daspect=1.3333` in `tools/ui-preview`. The place of the live view
  comes from the firmware (`DisplayManager.getDisplayedVideoRect`, checked against the picture's shape; the log has
  `live view:` lines). Without a believable answer it is worked out: at the top of a 4:3 rear LCD, as an a7 II user saw
  it (#19), centred in a finder (an assumption). The firmware's answer has not been seen from a real camera yet.
- The card can be mounted seconds after the app opens (#11, a5100). Until it is readable the state is
  `RollStore.State.provisional`: nothing is saved from it, no roll can be loaded and no picture taken with M-Film; then
  `MFilmActivity.loadCardStateLate` reads STATE.TXT and resumes the open roll.
- White level uses the camera tag (15360 on the a5000); LibRaw uses 16383. To be decided with real shots.
- Bayer handling assumes an RGGB pattern with an even crop origin.

## Test results so far

- PC: core tests 13/13 with the a5000 sample (9/9 without it); raw decode is bit-exact against LibRaw on all
  20,122,624 pixels of the a5000 sample. Roll tests 37/37 and the Darkrooms roll-file check pass.
- PC, group 1 bodies: six public sample ARW files from raw.pixls.us (a5100, a6000, two a6300, two a6500) all parse
  as ARW2, crop to 6000x4000 and develop through the in-camera darkroom with a 16 MB Java heap, with the body's
  own colour matrix.
- Real a5000 (firmware 1.10): the probe and earlier app builds ran on the camera (Java heap max 24 MB, card write
  3.2 MB/s, raw strip read 9.7 MB/s). 0.1.3 Beta has not been run on a real camera yet.
