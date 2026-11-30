# PhoneBox OS for the Nexus 7 (2012) Wi-Fi, codename grouper.
# Build: lunch lineage_phonebox_grouper-userdebug && mka bacon
#
# LineageOS 14.1 finds a lineage_<name> product only as device/*/<name>/lineage.mk, so scripts/build.sh copies
# this folder to device/phonebox/phonebox_grouper in the source tree.

# Listed first so these settings win over the inherited ones.
$(call inherit-product, vendor/phonebox/products/phonebox_common.mk)

# "mini" instead of "full": LineageOS without its extra apps.
$(call inherit-product, vendor/cm/config/common_mini_tablet_wifionly.mk)
$(call inherit-product, device/asus/grouper/full_grouper.mk)

PRODUCT_RELEASE_NAME := Nexus7
TARGET_SCREEN_HEIGHT := 1280
TARGET_SCREEN_WIDTH := 800

PRODUCT_DEVICE := grouper
PRODUCT_NAME := lineage_phonebox_grouper
PRODUCT_BRAND := google
PRODUCT_MODEL := Nexus 7 (PhoneBox OS)
PRODUCT_MANUFACTURER := asus

PRODUCT_BUILD_PROP_OVERRIDES += PRODUCT_NAME=nakasi \
    BUILD_FINGERPRINT="google/nakasi/grouper:5.1/LMY47D/1743759:user/release-keys" \
    PRIVATE_BUILD_DESC="nakasi-user 5.1 LMY47D 1743759 release-keys"
