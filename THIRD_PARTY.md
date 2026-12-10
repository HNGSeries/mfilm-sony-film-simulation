# Third-party credits

No third-party code is bundled in the APK. The following projects were used as references.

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

Not bundled. The ARW2 block layout, the Sony tone-curve expansion, the SR2 decryption algorithm and the
camera-to-sRGB matrix method follow the public descriptions in dcraw (`sony_arw2_load_raw`, `sony_decrypt`,
`cam_xyz_coeff`). The Java code is an independent implementation. The ILCE-5000 colour matrix values are the
Adobe DNG matrix as published in dcraw/LibRaw tables. LibRaw (through `rawpy`) is used only on the PC as the
test reference; it is not part of the app. Coco should confirm the licence position of the matrix table before release.
