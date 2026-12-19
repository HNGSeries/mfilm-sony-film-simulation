# Third-party credits

No third-party code is bundled in the APK. The APK bundles these third-party assets: the fonts (built from
Barlow, Sofia Sans, Prompt and Noto Sans CJK) and the film colour tables. The other projects below were used as references.

## The film colour tables (CC BY-SA 4.0)

`app/assets/looks/<key>.lut` are the colour tables of M-Film for Canon, release v0.2.6 (`LOOKnn.LUT` in
`mfilm-canon-film-simulation`), copied byte for byte by `tools/gen_looks.py`, which checks each one against the
SHA-256 in `app/assets/looks/TABLES.txt`. That file says where every table comes from:

- `lut`: adapted from a film emulation table by **Pat David** (https://patdavid.net), CC BY-SA 4.0. M-Film's
  Canon build resampled each one to 33 points a side over Cineon code and gave its input the tone curve of a
  finished photo.
- `spektrafilm`: derived from **spektrafilm** by **Andrea Volpato** (https://github.com/andreavolpato/spektrafilm),
  CC BY-SA 4.0; rendered and changed by M-Film as `app/assets/looks/SPEKTRAFILM_CHANGELOG.txt` says. Licence and
  preamble: `app/assets/looks/SPEKTRAFILM_LICENSE.txt`.
- `look` and `reference`: M-Film's own.

The `lut` and `spektrafilm` tables are licensed under Creative Commons Attribution-ShareAlike 4.0 International
(https://creativecommons.org/licenses/by-sa/4.0/), not under this repository's GPL. They are data the app reads,
kept apart from it. They are looks, not measurements of the films they are named after.

## The cartridge pictures and the icon

`app/assets/cans/*.png`, `art/canisters/masters/*.png` and the launcher icon are drawn by `art/canisters/render.py`
from the descriptions in `art/canisters/liveries.py`. Each livery was drawn after a photograph of the real
cartridge (colours and layout), or for the eleven spektrafilm stocks after the label M-Film paints for them, not
copied from its artwork: the type is set in Barlow and Liberation Serif, and
no maker's logo is reproduced. Film and maker names are descriptive; this project is not affiliated with or
endorsed by Kodak, Fujifilm, Ilford, Agfa, CineStill, Lomography, Rollei or others.

## Liberation Serif (SIL Open Font License 1.1)

Used only by the drawing tool (`art/canisters/fonts/LiberationSerif-*.ttf`, licence `LIBERATION-OFL.txt`) for the
serif words on some cartridges. Not bundled in the APK as a font.

## The fonts (SIL Open Font License 1.1)

`app/assets/fonts/MFilm-*.ttf` (family name "MFilm Sans") are built by `tools/i18n/build_fonts.py` from these
typefaces, each under the SIL Open Font License 1.1:

- **Barlow** and **Barlow Condensed** (Medium, SemiBold, Condensed SemiBold), the face of every Latin-script
  text, kept as it is. Copyright 2017 The Barlow Project Authors (https://github.com/jpt/barlow). The same
  face is in `mfilm-canon-film-simulation` (`ml-dev/filmos/fonts`).
- **Sofia Sans** and **Sofia Sans Condensed**, for the Cyrillic (in its international forms) and Greek
  letters. Copyright 2019 The Sofia Sans Project Authors (https://github.com/lettersoup/Sofia-Sans).
- **Prompt**, for the Thai letters. Copyright (c) 2015, Cadson Demak (info@cadsondemak.com).
- **Noto Sans JP / SC / TC / KR**, for the Japanese, Chinese and Korean characters the translations use
  (`MFilm-ja-*`, `MFilm-sc-*`, `MFilm-tc-*`, `MFilm-kr-*`). (c) 2014-2021 Adobe (http://www.adobe.com/), with
  Reserved Font Name 'Source'.

The added letters are scaled to stand beside Barlow's, the layout tables are dropped (Android 2.3 does not
use them) and some Thai mark forms are given private-use codes. The built fonts are modified versions under
the same licence and use none of the original font names. Licence text and the notices:
`app/assets/fonts/OFL.txt`.

## PMCADemo and OpenMemories-Framework (MIT)

Copyright (c) 2015-2016 ma1co. https://github.com/ma1co/PMCADemo, https://github.com/ma1co/OpenMemories-Framework

Used for: the camera broadcast actions and extras (`AppInfoReceive`, `apo`/`apo_info`, `ExitCompleted`),
the pattern of killing the process on `ExitCompleted`, and Sony key scancodes.

> Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
> documentation files (the "Software"), to deal in the Software without restriction, including without limitation
> the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to
> permit persons to whom the Software is furnished to do so, subject to the following conditions: The above copyright
> notice and this permission notice shall be included in all copies or substantial portions of the Software.
> THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND.

## Sony-PMCA-RE (MIT, ma1co)

Not bundled. The tool used to install the probe on the camera over USB. https://github.com/ma1co/Sony-PMCA-RE

## dcraw (Dave Coffin) and LibRaw

Not bundled. `Arw2Decoder`, `SonyDecrypt`, the tone-curve expansion in `ArwParser` and `CameraColor.rgbCam` are
Java ports of the dcraw functions `sony_arw2_load_raw`, `sony_decrypt`, the Sony curve code (tag 0x7010) in
`parse_tiff_ifd` and `cam_xyz_coeff` by Dave Coffin (https://dechifro.org/dcraw/). These functions are not among
dcraw's RESTRICTED (Foveon) functions, which the dcraw licence leaves "free for all uses".

The ILCE-5000 matrix {5991,-1456,-455,-4764,12135,2980,-707,1425,6701} is the "Sony ILCE" entry of dcraw's
`adobe_coeff` table (also in LibRaw `colordata.cpp`, LGPL-2.1/CDDL-1.0).

LibRaw (through `rawpy`) is used only on the PC as the test reference; it is not part of the app.

## Made for this app (0.1.2), nothing borrowed

- The sounds (`app/assets/sounds/*.wav`) are synthesised by `art/sounds/make_sounds.py`; no recording is used.
- The date stamp's seven-bar figures are drawn by `FilmDeveloper` itself; no LCD typeface is bundled.
- The donate QR code is drawn by the app from `DonateCode.java`, which `tools/gen_donate.py` writes with the
  `segno` Python package (BSD 3-Clause; used on the PC only, not bundled).
- The screen-off call (`com.sony.scalar.hardware.avio.DisplayManager`) was learnt from
  https://github.com/jonasjuffinger/TimeLapse and https://github.com/ma1co/OpenMemories-Framework; the app calls
  it by reflection and carries none of their code.

## The installer (Sony-PMCA-RE, MIT)

The desktop installer in `installer/` (not the APK) bundles **Sony-PMCA-RE** by **ma1co**
(https://github.com/ma1co/Sony-PMCA-RE), MIT licence, and its Python dependencies (pyusb, libusb on macOS as a separate LGPL-2.1 library,
tlslite-ng, pycryptodomex, asn1crypto, certifi, PyYAML, comtypes and pywin32 on Windows). The MIT licence text
ships inside the program as `PMCA-RE-LICENSE.txt`.
