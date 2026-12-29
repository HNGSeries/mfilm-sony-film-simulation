<div align="center">

<img src="docs/images/icon.png" width="112" alt="M-Film">

# M-Film for Sony

**Your Sony, shot like film.**

A film camera's interface for Sony cameras that run PlayMemories Camera Apps: a5000, a6000, a5100, a6300, a6500, the a7 and a7 II families, RX100 III to V, RX10 II and III, RX1R II, NEX-5R/5T/6 and more.<br>
Load a roll from a shelf of 79 film stocks, shoot without looking back at every frame, then develop the roll: in the camera, or on your computer with **Darkrooms**.<br>
Free and open source, for everyone.

[![Download](https://img.shields.io/badge/Download-eca834?style=for-the-badge)](../../releases)
[![Try it in your browser](https://img.shields.io/badge/Try%20it%20in%20your%20browser-mfilm.app-3b352f?style=for-the-badge)](https://mfilm.app/try.html?cam=sony)
[![Buy the developer a coffee](https://img.shields.io/badge/Buy%20the%20developer%20a%20coffee-ffdd00?style=for-the-badge&logo=buymeacoffee&logoColor=black)](https://buy.stripe.com/7sY14p8d93QE5Ny5M58so02)

[![Version 0.1.4](https://img.shields.io/badge/version-0.1.4-3b352f)](../../releases)
[![License GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-3b352f)](LICENSE)
[![Cameras](https://img.shields.io/badge/cameras-24%20%C2%B7%208%20tried%20on%20a%20real%20one-3b352f)](#cameras)
[![Films](https://img.shields.io/badge/films-79-3b352f)](#79-films)

[![Instagram](https://img.shields.io/badge/Instagram-%40mfilm.official-3b352f?logo=instagram&logoColor=white)](https://www.instagram.com/mfilm.official/)
[![Threads](https://img.shields.io/badge/Threads-%40mfilm.official-3b352f?logo=threads&logoColor=white)](https://www.threads.com/@mfilm.official)
[![X](https://img.shields.io/badge/X-%40mfilm__official-3b352f?logo=x&logoColor=white)](https://x.com/mfilm_official)

**English** · [ภาษาไทย](README.th.md) · [Cameras](#cameras) · [Install](#put-it-on-the-camera) · [Films](#79-films) · [Darkrooms](#develop-on-your-computer-darkrooms) · [FAQ](#faq) · [Website](https://mfilm.app)

<br>

<img src="docs/images/shelf.jpg" alt="The film shelf in the camera" width="720">

</div>

---

> **One version for every camera below, no Beta.** People have run M-Film on the a5000, a5100, a6000, a6300, a6500,
> a7 II, NEX-5R and NEX-5T. The others are built and tested on a computer, but nobody has told us about a real one yet.
> If you have one, try it and tell us how it went.

## A film camera, inside your camera

M-Film is an app that runs on the camera itself. It replaces Sony's menus with a film camera drawn from
scratch: pick a film, count your frames, and develop the roll when it's done.

<table>
<tr>
<td width="50%"><img src="docs/images/shelf.jpg" alt="The film shelf"></td>
<td width="50%"><img src="docs/images/home.jpg" alt="Home"></td>
</tr>
<tr>
<td><b>Load a roll.</b> 79 films on five shelves: Favorites, Colour, Slide, B&amp;W and Cine. Each with its own canister, ISO and process. 12, 24 or 36 frames.</td>
<td><b>Home</b> instead of Sony's menu: the roll you have loaded, the darkroom and settings, one button away.</td>
</tr>
<tr>
<td><img src="docs/images/hud-classic.jpg" alt="The Classic viewfinder"></td>
<td><img src="docs/images/roll.jpg" alt="The roll's frame counter"></td>
</tr>
<tr>
<td><b>Shoot.</b> P, A, S or M, with shutter, aperture, ISO and exposure comp in a film camera's strip, and a red frame count.</td>
<td><b>Count your frames.</b> A film camera's frame counter, from S to the last frame of the roll.</td>
</tr>
<tr>
<td><img src="docs/images/developing.jpg" alt="Developing in the camera"></td>
<td><img src="docs/images/prints.jpg" alt="A developed print"></td>
</tr>
<tr>
<td><b>Develop in the camera.</b> The lights go red and the darkroom develops the finished roll, frame by frame, into JPEG prints on the card.</td>
<td><b>See the prints.</b> Every print full screen, and closer with zoom.</td>
</tr>
</table>

Every RAW stays on the card, so nothing is lost: you can develop the same roll again later, in the camera or
in Darkrooms.

### Make it yours

<table>
<tr>
<td width="50%"><img src="docs/images/hud-rangefinder.jpg" alt="The Rangefinder viewfinder"></td>
<td width="50%"><img src="docs/images/settings.jpg" alt="Settings"></td>
</tr>
<tr>
<td><b>Five viewfinders.</b> Classic, Minimal, Rangefinder, Clean or Off. DISP steps through them while you shoot.</td>
<td><b>Settings on one page.</b> Film mode, focusing screen, date stamp, grain, print size, sounds and more.</td>
</tr>
</table>

- **Basic or Realistic.** *Basic*: the last frame finishes the roll. *Realistic*: rewind it first, like a real film camera.
- **Your own buttons** (a5100, a6000, a6300, a6500). Choose what the extra dials and the C1, C2, C3, AEL and Fn
  buttons do while you shoot: change shutter, aperture, ISO or exposure comp, switch P/A/S/M, change the
  viewfinder, or open the roll. On the a5000 these rows are hidden, as it has no such buttons.
- **Two print sizes** in the camera: Small (1/4 of the RAW each way) or Medium (1/2, twice as long to develop): 1364 × 908 / 2728 × 1816 on the a5000, 1500 × 1000 / 3000 × 2000 on the a6000.
- **Date stamp**, film grain, and sounds when the roll rewinds.
- **Movable AF point.** *Settings › AF point › Movable*: ENTER on the viewfinder, then the arrows or the dial move it. A tap works on touch screens.
- **One frame per press.** The app sets single shooting while it runs and gives your drive mode back when you leave.

---

## Cameras

✅ **Tried**, someone has run M-Film on one and told us · ⏳ **Not tried yet**, built and tested on a computer,
waiting for someone to try it on a real camera · ❌ **Can't**, no app support

### Supported

Every camera gets the same version (no Beta). The issue says what was tried and on which version.

| Camera | Model | Tried on a real camera? | File |
|---|---|---|---|
| Sony a5000 | ILCE-5000 | ✅ our test camera, [EOS #305](https://github.com/HNGSeries/mfilm-canon-film-simulation/issues/305) | `mfilm-a5000-<version>.apk` |
| Sony a5100 | ILCE-5100 | ✅ [#11](../../issues/11) | `mfilm-a5100-<version>.apk` |
| Sony a6000 | ILCE-6000 | ✅ [EOS #285](https://github.com/HNGSeries/mfilm-canon-film-simulation/issues/285), [#16](../../issues/16) | `mfilm-a6000-<version>.apk` |
| Sony a6300 | ILCE-6300 | ✅ [EOS #332](https://github.com/HNGSeries/mfilm-canon-film-simulation/issues/332) (counter stayed at 0 on 0.1.0) | `mfilm-a6300-<version>.apk` |
| Sony a6500 | ILCE-6500 | ✅ [EOS #293](https://github.com/HNGSeries/mfilm-canon-film-simulation/issues/293) | `mfilm-a6500-<version>.apk` |
| Sony a7, a7R, a7S | ILCE-7, 7R, 7S | ⏳ Not tried yet | `mfilm-a7-<version>.apk` |
| Sony a7 II | ILCE-7M2 | ✅ [#19](../../issues/19) | `mfilm-a7-<version>.apk` |
| Sony a7R II, a7S II | ILCE-7RM2, 7SM2 | ⏳ Not tried yet | `mfilm-a7-<version>.apk` |
| Sony RX100 III, IV, V | DSC-RX100M3, M4, M5 | ⏳ Not tried yet | `mfilm-rx-<version>.apk` (not the RX100 VA) |
| Sony RX10 II, III | DSC-RX10M2, M3 | ⏳ Not tried yet | `mfilm-rx-<version>.apk` |
| Sony RX1R II | DSC-RX1RM2 | ⏳ Not tried yet | `mfilm-rx-<version>.apk` |
| Sony NEX-5R | NEX-5R | ✅ [EOS #317](https://github.com/HNGSeries/mfilm-canon-film-simulation/issues/317) | `mfilm-nex-<version>.apk` |
| Sony NEX-5T | NEX-5T | ✅ [EOS #328](https://github.com/HNGSeries/mfilm-canon-film-simulation/issues/328), [#21](../../issues/21) (shelf fixed in 0.1.4, not yet confirmed) | `mfilm-nex-<version>.apk` |
| Sony NEX-6 | NEX-6 | ⏳ Not tried yet | `mfilm-nex-<version>.apk` |
| Sony HX60, HX90, HX400, WX500 | DSC-HX60, HX90, HX400, WX500 | ⏳ Not tried yet | `mfilm-hx-wx-<version>.apk` (JPEG only) |

M-Film was made on the a5000. Every camera has its own colour and buttons. The files are the same app with your
camera's name on it, so you can tell them apart. One file works on every firmware. The HX and WX zooms shoot no RAW:
the darkroom develops their JPEGs instead. Known problems on each camera are in the
[release notes](docs/release/0.1.4.md).

**Can't run it** ❌: cameras without PlayMemories Camera Apps, or with locked firmware: a6400, a6600,
a7 III, a7R III, a7R IV, a7C, a9, a9 II, ZV-1, ZV-E10, RX100 VA, RX10 IV, NEX-7, NEX-5N, RX100 and RX100 II,
RX1 and RX1R, SLT and A-mount bodies. The QX1 can install it (**Install anyway**) but has no screen of its own.

Source for which cameras install apps: [OpenMemories](https://openmemories.readthedocs.io/devices.html).

### Help us try a camera

Have a ⏳ camera? Install M-Film, shoot a few frames and develop one, then send back the `MFILM\MFILM.LOG` file from
the card. That's how a camera moves to ✅. [Open an issue](../../issues/new) with what worked and what didn't.

---

## Put it on the camera

### The easy way: one-click installer

The same steps with pictures: [mfilm.app › Install › Sony](https://mfilm.app/install.html?cam=sony).

1. On the camera: **MENU › Setup › USB Connection › MTP**.
2. Download the installer for your computer from the [releases page](../../releases) and open it.
3. Plug the camera in with a USB cable and wait about a minute, until it says **Done!** in green.
4. Unplug. M-Film is in **MENU › Application List**.

| Your computer | File |
|---|---|
| **Windows 10 / 11** | `MFilm-Sony-Installer-Windows.exe` |
| **Mac with Apple silicon** (M1 and later) | `MFilm-Sony-Installer-Mac-Apple-Silicon.zip` |
| **Mac with Intel** | `MFilm-Sony-Installer-Mac-Intel.zip` |

**The first time it opens.** The installer isn't signed by Microsoft or Apple yet, so your computer asks first.
**Windows:** *More info* → *Run anyway*. **Mac:** *System Settings → Privacy & Security*, scroll down, *Open Anyway*.
Trouble finding the camera? See [docs/installer.md](docs/installer.md).

### Or by hand

Take the `.apk` for your camera from the [releases page](../../releases) and install it with
[pmca-console](https://github.com/ma1co/Sony-PMCA-RE):

```
pmca-console install -f mfilm-a5000-0.1.4.apk
```

### Before you shoot

- Set **File Format** to **RAW** or **RAW+JPEG**: the darkroom develops the RAWs, and a frame shot as JPEG only
  can't be developed.
- If your camera offers a **RAW file type**, keep it on **Compressed**.

### Update or remove it

- **Update:** run the installer of the new version the same way. Your rolls are on the card, so they stay.
- **Remove:** on the camera, **MENU › Application List › Application Management › Manage and Remove**, then pick M-Film.
  Only M-Film goes. Don't use a factory reset or *Application* reset for this: it removes Sony's own apps too,
  and you may not be able to get them back.

---

## 79 films

Colour negative, slide, black and white, and cine film, on four shelves, plus Favorites for the ones you use
most. Each film has its own colour, grain and ISO, the same as M-Film for Canon, so a roll looks the same
whichever camera shot it.

<table>
<tr>
<td width="50%"><img src="docs/images/shelf-cine.jpg" alt="The Cine shelf"></td>
<td width="50%"><img src="docs/images/load.jpg" alt="Loading a roll"></td>
</tr>
<tr>
<td><b>Cine film</b> like CineStill 800T and Kodak Vision3, beside Portra, Gold, Ektar, Velvia, Tri-X, HP5 and more.</td>
<td><b>Loading a roll</b> sets the camera to the film's own ISO.</td>
</tr>
</table>

The film colours are looks, not measurements of the real films. They come from film emulation tables by
[Pat David](https://patdavid.net), from [spektrafilm](https://github.com/andreavolpato/spektrafilm) by Andrea
Volpato (both CC BY-SA 4.0), and from M-Film's own film models ([THIRD_PARTY.md](THIRD_PARTY.md)).

---

## Develop on your computer: Darkrooms

The camera develops its rolls by itself, slowly. **Darkrooms** does it on your computer, fast, at full
resolution. Put the card in a reader and open Darkrooms: it reads Sony's RAW files and the rolls M-Film writes.

<p align="center"><img src="docs/images/darkroom.jpg" alt="The darkroom in the camera, with rolls to develop" width="720"><br><sub>The darkroom in the camera. Each roll you shoot is kept on the card for either one.</sub></p>

Darkrooms is a separate program for Windows and Mac: **[download it from its own page](https://github.com/HNGSeries/Darkrooms-app/releases/latest)**.

---

## FAQ

**Is it safe for my camera?**
M-Film is a camera app, installed the same way as Sony's own PlayMemories Camera Apps. It doesn't change the
camera's firmware, and you can [remove it](#update-or-remove-it) like any other app. Still, it's software on your
camera at your own risk: keep a charged battery, and don't try a new version in the middle of a shoot.

**Do I need a Sony account or the PlayMemories store?**
No. The installer talks to the camera over USB by itself, with no account (it's built on
[Sony-PMCA-RE](https://github.com/ma1co/Sony-PMCA-RE)).

**Does it work on the a6400, a6600, a7 III or ZV-E10?**
No. Those cameras don't have Sony's app system, so no app can be installed on them.
The [Cameras](#cameras) table has every model.

**Does it change my photos?**
No. Every frame is saved as Sony's own RAW, as always. Developing makes new JPEG prints in the `MFILM` folder on
the card, and the RAWs stay as they were, so you can develop the roll again later.

**Can I see it before installing?**
Yes: [try it in your browser](https://mfilm.app/try.html?cam=sony). It's the same film camera, running on a
Sony back drawn on the page.

---

## Take it further

- **Have a camera nobody has tried yet?** Try it and tell us, so it can move to ✅.
- **Something broken?** [Open an issue](../../issues/new) and attach `MFILM\MFILM.LOG` from the card.
- **Build it, read the code, or port it to another Sony:** [docs/DEVELOPING.md](docs/DEVELOPING.md).
- **Website:** [mfilm.app](https://mfilm.app), with every camera M-Film runs on.
- **M-Film for Canon** (Magic Lantern): [mfilm-canon-film-simulation](https://github.com/HNGSeries/mfilm-canon-film-simulation).

## Support

M-Film is free and stays free. If it gave you a roll you like, you can
**[buy the developer a coffee ☕](https://buy.stripe.com/7sY14p8d93QE5Ny5M58so02)**.

New versions and rolls people shoot with it are posted on
[Instagram](https://www.instagram.com/mfilm.official/), [Threads](https://www.threads.com/@mfilm.official)
and [X](https://x.com/mfilm_official). Tag your rolls **#shotonmfilm**.

## License

M-Film for Sony is made by **HNGSeries**. This repository: GPL-3.0 ([LICENSE](LICENSE)).
The film colour tables are CC BY-SA 4.0, not GPL-3.0; those, the fonts, and the tools the installer is built on
(Sony-PMCA-RE by ma1co, MIT) are listed in [THIRD_PARTY.md](THIRD_PARTY.md).
Darkrooms is a separate, closed-source program under its own licence.
Not affiliated with Sony, Kodak, Fujifilm or any film maker.
