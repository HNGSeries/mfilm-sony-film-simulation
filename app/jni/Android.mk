# The C darkroom (libmfilmdev.so) and the shelf in C (libmfilmui.so). Built by tools/build_app.ps1 with NDK r16b:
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

# The shelf drawn in C (libmfilmui.so): its own library, as it needs jnigraphics and the darkroom must not.
include $(CLEAR_VARS)
LOCAL_MODULE := mfilmui
LOCAL_SRC_FILES := mf_ui.c mf_ui_jni.c
LOCAL_CFLAGS := -std=gnu99 -O2 -Wall
LOCAL_ARM_MODE := arm
LOCAL_LDLIBS := -lm -ljnigraphics
include $(BUILD_SHARED_LIBRARY)
