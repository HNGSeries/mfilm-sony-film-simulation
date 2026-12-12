# M-Film for Sony (PlayMemories Camera Apps bodies)

First target body: **Sony a5000 (ILCE-5000)**. Current app build: **0.1.2 beta** (see `docs/a5000-mfilm-0.1.2-beta-th.md`; 0.1.0 beta ran on a real a5000, 0.1.1 and 0.1.2 not yet).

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
| `app/assets` | Barlow fonts, the 68 film colour tables (`looks/`, CC BY-SA 4.0 in part, see `THIRD_PARTY.md`) and the cartridge pictures (`cans/`) |
| `art/canisters` | The cartridge drawings: `liveries.py` describes each stock's label after a photograph of the real one, `render.py` draws it, `gen.py` writes `masters/<key>.png` (square pixels, with the leader, for any port to use) and the Sony app's sizes |
| `art/icon` | The launcher icon and its script |
| `art/sounds` | `make_sounds.py` synthesises the film-loading and rewind sounds (no recordings) into `app/assets/sounds/*.wav` |
| `app/donate.txt`, `tools/gen_donate.py` | The donate link and the social accounts of the About page; the script turns them into `DonateCode.java` (QR code drawn by the app; needs `pip install segno`) |
| `tools/gen_looks.py` | Brings the colour tables and per-stock numbers over from the Canon repository |
| `tools/build_app.ps1` | Build and sign the M-Film app APK (`build\mfilm-sony-<version>.apk`) |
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

## Known limits

- Only ARW2 (compressed, 8 bits/pixel) is decoded. Uncompressed ARW and lossless (ARW 4/5) from newer bodies are not.
- Colour matrix and crop table only have the ILCE-5000 entry; other bodies fall back to identity colour and a generic crop.
- White level uses the camera tag (15360 on the a5000); LibRaw uses 16383. To be decided with real shots.
- Bayer handling assumes an RGGB pattern with an even crop origin.

## License

GPL-3.0. See `LICENSE`. Third-party notes are in `THIRD_PARTY.md`.
