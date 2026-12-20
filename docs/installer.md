# M-Film Sony Installer (one click)

A portable program: nothing to install. Open it, plug in the camera, and it puts M-Film on the camera by
itself. The newest M-Film app is built in.

| Computer | File |
|---|---|
| Windows 10/11 | `MFilm-Sony-Installer-Windows.exe` |
| Mac with Apple chip (M1, M2, M3, M4) | `MFilm-Sony-Installer-Mac-Apple-Silicon.zip` |
| Mac with Intel chip | `MFilm-Sony-Installer-Mac-Intel.zip` |

## Cameras

One installer for every camera: there is no separate download per model. When the camera is plugged in,
the installer says which one it is.

| Camera | What the installer does |
|---|---|
| a5000, a6000 | Installs (tested on a real camera). |
| a5100, a6300, a6500, a7 and a7 II families, RX100 III-V, RX10 II-III, RX1R II, NEX-5R/5T/6, HX60/HX90/HX400/WX500 | Installs, and says M-Film is made for it but not yet tested on one. Please send us `MFILM/MFILM.LOG`. |
| Other PlayMemories cameras (QX1, …) | Stops and shows **"Install anyway"**: M-Film isn't made for them and darkroom colours will be off. |

An app file too old for the camera is not installed (one that only knows the a5000 on the a5100 to a6500, or one older than 0.1.0 Full on the a7, RX, NEX and HX/WX bodies); the installer says to use a newer one.

## How to use it

1. On the camera: **MENU › Setup › USB Connection › MTP**
2. Double-click the installer.
3. Connect the camera with a USB cable and wait about a minute, until it says **"Done!"** in green.
4. Unplug the camera. M-Film is in **MENU › Application List**.

You can open the installer first or plug in the camera first: it looks for the camera every 2 seconds.

## The first time you open it (once)

The installer isn't signed by Microsoft or Apple, so the computer asks first.

- **Windows:** if you see "Windows protected your PC", press **More info › Run anyway**.
- **Mac:** unzip it and double-click `M-Film Sony Installer`. If the Mac says it can't be opened, go to
  **System Settings › Privacy & Security**, scroll down, press **Open Anyway**, and open it again.

## A newer M-Film, same installer

Put the new `mfilm-<camera>-<version>.apk` (e.g. `mfilm-a6000-0.1.3_BETA.apk`) in the same folder as the installer: it picks the newer one by itself.
Or press **"Choose APK…"**. The line under the title says which version it will install.

## If it doesn't find the camera

- Check that the camera is on and USB Connection is **MTP** (on Windows, Mass Storage works too).
- Use a cable that carries data (some only charge), plugged straight into the computer, not through a hub.
- Mac: quit Photos and Image Capture first.
- If the install doesn't finish: unplug, plug back in, press **"Try again"**. Still stuck? Press **"Copy log"** and send it to us.

Under the hood it uses Sony-PMCA-RE by ma1co (MIT), the same tool as `pmca-console`.
