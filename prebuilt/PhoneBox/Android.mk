# The PhoneBox desk panel app, installed as a system app.
# scripts/fetch-phonebox.sh downloads PhoneBox.apk from the PhoneBox GitHub release and checks its SHA-256.
# It stays signed with the release key (PRESIGNED), so updates from later releases install over it.
LOCAL_PATH := $(call my-dir)

ifneq ($(wildcard $(LOCAL_PATH)/PhoneBox.apk),)
include $(CLEAR_VARS)
LOCAL_MODULE := PhoneBox
LOCAL_MODULE_CLASS := APPS
LOCAL_MODULE_TAGS := optional
LOCAL_SRC_FILES := PhoneBox.apk
LOCAL_MODULE_SUFFIX := $(COMMON_ANDROID_PACKAGE_SUFFIX)
LOCAL_CERTIFICATE := PRESIGNED
LOCAL_DEX_PREOPT := false
include $(BUILD_PREBUILT)
else
$(error vendor/phonebox/prebuilt/PhoneBox/PhoneBox.apk is missing: run vendor/phonebox/scripts/fetch-phonebox.sh)
endif
