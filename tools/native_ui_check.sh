#!/bin/sh
# Checks the shelf's C code (app/jni/mf_ui.c, libmfilmui) on this computer:
#  1. its dithering and fading give Dither's Java pixels exactly (400 random cases);
#  2. a shelf band at rest and mid-slide, drawn from the real canister pictures, as PNGs to look at, with the
#     time a frame takes here.
# Linux or macOS with a JDK, gcc/clang and python3 with Pillow.
#
#   tools/native_ui_check.sh [out dir, default build/native-ui-check]
set -e
cd "$(dirname "$0")/.."
OUT=${1:-build/native-ui-check}
mkdir -p "$OUT/classes" "$OUT/lib"
JHOME=$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")
CC=${CC:-cc}
$CC -O2 -fPIC -shared -Wall -Wextra -Wno-unused-parameter -Itools/uicheck/hostinc -I"$JHOME/include" -I"$JHOME/include/linux" \
    -I"$JHOME/include/darwin" app/jni/mf_ui.c app/jni/mf_ui_jni.c -o "$OUT/lib/libmfilmui.so" -lm
ANDROID_JAR=${ANDROID_JAR:-$(find "$HOME/.m2/repository/org/robolectric/android-all" -name 'android-all-*.jar' | head -1)}
javac -nowarn -cp "$ANDROID_JAR" -d "$OUT/classes" app/src/app/mfilm/sony/app/Dither.java \
    app/src/app/mfilm/sony/app/NativeUi.java tools/uicheck/DitherCheck.java
java -Djava.library.path="$OUT/lib" -cp "$OUT/classes:$ANDROID_JAR" app.mfilm.sony.app.DitherCheck

$CC -O2 -Wall -Wextra app/jni/mf_ui.c tools/uicheck/shelf_frame.c -o "$OUT/shelf_frame" -lm
python3 -I tools/uicheck/shelf_frame.py prep "$OUT/pics" portra400 hp5 gold200 portra400 trix400 ektar100 velvia50
for off in 0 0.35 0.7 -0.5; do
    "$OUT/shelf_frame" "$OUT/pics/pics.txt" "$off" "$OUT/band-$off.raw" 200
    python3 -I tools/uicheck/shelf_frame.py png "$OUT/band-$off.raw" "$OUT/band-$off.png"
done
echo "PNGs in $OUT"
