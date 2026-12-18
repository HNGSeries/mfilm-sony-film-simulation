# The C darkroom (libmfilmdev.so). Built by tools/build_app.ps1 with NDK r16b:
#   ndk-build NDK_PROJECT_PATH=app APP_BUILD_SCRIPT=app/jni/Android.mk NDK_APPLICATION_MK=app/jni/Application.mk
LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)
LOCAL_MODULE := mfilmdev
LOCAL_SRC_FILES := mf_dev.c mf_jni.c
# -fwrapv: integers wrap round as Java's do, so the prints match the Java darkroom byte for byte
LOCAL_CFLAGS := -std=gnu99 -O2 -fwrapv -ffp-contract=off -Wall
LOCAL_ARM_MODE := arm
LOCAL_LDLIBS := -lm
include $(BUILD_SHARED_LIBRARY)
