# Sony PMCA cameras run Android 2.3.7 (API 10) on ARM Cortex-A5 cores.
# - armeabi-v7a with NDK r16b's default -mfpu=vfpv3-d16: never NEON (on the a6500 a NEON instruction reboots
#   the camera; the A5000 has not been checked). Do not set LOCAL_ARM_NEON or APP_ABI armeabi-v7a-hard.
# - armeabi (ARMv5) as well, in case a body reports that ABI.
# - android-14 is r16b's lowest platform; its libraries still load on 2.3.7 (A6000 Doom port, Recipe Lab).
# - GCC 4.9, the last GCC in an NDK, as those two projects use.
APP_ABI := armeabi-v7a armeabi
APP_PLATFORM := android-14
APP_OPTIM := release
NDK_TOOLCHAIN_VERSION := 4.9
