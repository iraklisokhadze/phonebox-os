# PhoneBox OS for the Nexus 7 (2012) with mobile data, codename tilapia.
# Build: lunch lineage_phonebox_tilapia-userdebug && mka bacon
#
# LineageOS 14.1 finds a lineage_<name> product only as device/*/<name>/lineage.mk, so scripts/build.sh copies
# this folder to device/phonebox/phonebox_tilapia in the source tree.

$(call inherit-product, vendor/phonebox/products/phonebox_common.mk)

$(call inherit-product, vendor/cm/config/common_mini_tablet_wifionly.mk)
$(call inherit-product, vendor/cm/config/telephony.mk)
$(call inherit-product, device/asus/tilapia/full_tilapia.mk)

PRODUCT_RELEASE_NAME := Nexus7-GSM
TARGET_SCREEN_HEIGHT := 1280
TARGET_SCREEN_WIDTH := 800

PRODUCT_DEVICE := tilapia
PRODUCT_NAME := lineage_phonebox_tilapia
PRODUCT_BRAND := Google
PRODUCT_MODEL := Nexus 7 (PhoneBox OS)
PRODUCT_MANUFACTURER := Asus

PRODUCT_BUILD_PROP_OVERRIDES += PRODUCT_NAME=nakasig \
    BUILD_FINGERPRINT="google/nakasig/tilapia:5.1/LMY47D/1743759:user/release-keys" \
    PRIVATE_BUILD_DESC="nakasig-user 5.1 LMY47D 1743759 release-keys"
