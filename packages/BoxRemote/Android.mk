# BoxRemote: remote control for Google TV / Android TV (remote protocol v2) over Wi-Fi.
LOCAL_PATH := $(call my-dir)
include $(CLEAR_VARS)

LOCAL_PACKAGE_NAME := BoxRemote
LOCAL_MODULE_TAGS := optional
LOCAL_SRC_FILES := $(call all-java-files-under, src)
LOCAL_RESOURCE_DIR := $(LOCAL_PATH)/res
LOCAL_SDK_VERSION := current
LOCAL_CERTIFICATE := platform
LOCAL_PROGUARD_ENABLED := disabled
# Java 8 rules (effectively-final captures), matching the standalone build in Checks.
LOCAL_JAVA_LANGUAGE_VERSION := 1.8

include $(BUILD_PACKAGE)
