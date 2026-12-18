#!/bin/sh
# Develops sample ARW frames with the Java darkroom and with the C one (app/jni) and checks that every JPEG is
# the same file byte for byte, then prints both timings. Linux or macOS with a JDK and gcc/clang.
#
#   tools/native_check.sh path/to/folder/of/ARW [more frames are found there]
#
# The C library is built for this computer into build/native-host; the camera's ARM build is app/jni/Android.mk.
set -e
cd "$(dirname "$0")/.."
SAMPLES=${1:?folder of .ARW frames}
OUT=build/native-check
mkdir -p "$OUT" build/native-host build/native-check-classes
JHOME=$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")
CC=${CC:-cc}
$CC -O2 -fwrapv -ffp-contract=off -fPIC -shared -Wall -Wextra -I"$JHOME/include" -I"$JHOME/include/linux" \
    -I"$JHOME/include/darwin" app/jni/mf_dev.c app/jni/mf_jni.c -o build/native-host/libmfilmdev.so -lm
javac -nowarn -d build/native-check-classes $(find core/src -name '*.java') app/src/app/mfilm/sony/dark/*.java \
    app/test/app/mfilm/sony/dark/DevelopCli.java
run() {   # frame film scale grain stamp native out
    java -Djava.library.path=build/native-host -Dnative="$6" -Dgrain="$4" -Dthreads=4 \
        -cp build/native-check-classes app.mfilm.sony.dark.DevelopCli "$1" "$7" "$2" "$3" app/assets/looks $5
}
fail=0
n=0
for arw in "$SAMPLES"/*.ARW; do
    b=$(basename "$arw" .ARW)
    for case in "portra400 2 1" "portra400 4 1" "hp5 2 1" "trix400 4 1" "velvia50 2 0" "cinestill800t 2 1" \
                "vision500t 4 1" "portra400 6 1" "ektar100 2 1 2026-12-19"; do
        set -- $case
        film=$1 scale=$2 grain=$3 stamp=$4
        j="$OUT/$b-$film-$scale-$grain-java.jpg"
        c="$OUT/$b-$film-$scale-$grain-c.jpg"
        lj=$(run "$arw" "$film" "$scale" "$grain" "$stamp" 0 "$j" | tail -1)
        lc=$(run "$arw" "$film" "$scale" "$grain" "$stamp" 1 "$c" | tail -1)
        n=$((n + 1))
        if cmp -s "$j" "$c"; then
            echo "same  $b $film 1/$scale grain=$grain ${stamp:+stamp}"
        else
            echo "DIFF  $b $film 1/$scale grain=$grain ${stamp:+stamp}"
            fail=$((fail + 1))
        fi
        echo "      java: ${lj#* total=}"
        echo "      C:    ${lc#* total=}"
    done
done
echo "$((n - fail)) of $n prints the same"
[ "$fail" -eq 0 ]
