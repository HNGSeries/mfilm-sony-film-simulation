# Third-party credits

No third-party code is bundled in the APK. The APK bundles one third-party asset, the Barlow typeface; the other
projects below were used as references.

## Barlow typeface (SIL Open Font License 1.1)

Copyright 2017 The Barlow Project Authors (https://github.com/jpt/barlow). Bundled since M-Film Sony 0.3.4 as
`app/assets/fonts/Barlow-Medium.ttf`, `Barlow-SemiBold.ttf` and `BarlowCondensed-SemiBold.ttf`, subset to Latin-1
plus a few punctuation marks with fontTools `pyftsubset` (GSUB/GPOS/GDEF dropped; Android 2.3 does not use them).
The same TTFs are in `mfilm-canon-film-simulation` (`ml-dev/filmos/fonts`). Licence text: `app/assets/fonts/OFL.txt`.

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
