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
| a5000, a5100, a6000, a6300, a6500, a7 II, RX100 IV, NEX-5R, HX90V | Installs (tested on a real camera). |
| a7, a7R, a7S, a7R II, a7S II, RX100 III and V, RX10 II-III, RX1R II, NEX-5T/6, HX60/HX90/HX400/WX500 | Installs, and says M-Film is made for it but not yet tested on one. Please send us `MFILM/MFILM.LOG`. |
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

## Mac: "Access denied" / "the Mac won't let the installer use it"

The log says `[Errno 13] Access denied (insufficient permissions)`: the Mac sees the camera, but another
program has it open, and macOS only lets a normal program take a camera away from another one with Apple's
permission. The installer keeps stopping macOS's own camera service (`ptpcamerad`) while it works, so if this
stays for more than a few seconds it is most likely another app. Try these in order:

1. On the camera: USB Connection **MTP** (Mass Storage does not work on a Mac).
2. Quit Photos, Image Capture, Preview, Lightroom, Capture One, Android File Transfer, OpenMTP and any other
   camera or phone app. In Image Capture, pick the camera and set "Connecting this camera opens" to
   **No application**.
3. Unplug the camera, close the installer, open the installer, plug the camera in.
4. Apple chip Macs: if the Mac asks "Allow accessory to connect?", press **Allow**.
5. Still "Access denied": run it once with administrator rights.

   **Read this first.** `sudo` runs the installer with full administrator (root) rights over the whole Mac,
   not only USB, until you close it. Only do this with the copy you just unzipped from the zip you downloaded
   from the official releases page,
   [github.com/HNGSeries/mfilm-sony-film-simulation/releases](https://github.com/HNGSeries/mfilm-sony-film-simulation/releases).
   Never with a file someone sent you or got from anywhere else.

   1. Open Terminal (Applications › Utilities › Terminal).
   2. Type `cd ` (with a space after it), drag the folder that holds `M-Film Sony Installer.app` into the
      Terminal window, and press Return.
   3. Type this and press Return:

      ```
      sudo "./M-Film Sony Installer.app/Contents/MacOS/M-Film Sony Installer"
      ```

   4. Type your Mac password (nothing shows while you type) and press Return. The same window opens.

   The camera may disconnect and connect again by itself once: that is normal, don't unplug it. Close the
   window when it says **"Done!"**; the administrator rights end with it.

Under the hood it uses Sony-PMCA-RE by ma1co (MIT), the same tool as `pmca-console`.
