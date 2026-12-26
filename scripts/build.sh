#!/usr/bin/env bash
set -euo pipefail

# ==============================================================================
# TwinSpace (双影空间) — Portable Zero-Gradle Build Script
# Compiles TwinSpace.apk + optional twinspace_helper.dex.jar using standard
# Android SDK tools (aapt2, d8, zipalign, apksigner) and JDK 17+.
#
# Environment overrides (all optional):
#   ANDROID_HOME / ANDROID_SDK_ROOT  Path to Android SDK
#   COMPILE_SDK                      Android API level (default: highest installed, e.g. 36)
#   KEYSTORE                         Path to signing keystore (default: ~/.android/debug.keystore)
#   KEYSTORE_PASS                    Keystore password (default: android)
#   KEY_ALIAS                        Key alias (default: androiddebugkey)
#   KEY_PASS                         Key password (default: android)
# ==============================================================================

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
APP_DIR="${ROOT_DIR}/app"
HELPER_DIR="${ROOT_DIR}/helper"
BUILD_DIR="${ROOT_DIR}/build"
DIST_DIR="${ROOT_DIR}/dist"

# 1. Auto-detect Android SDK
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [[ -z "${SDK}" ]]; then
  for candidate in "${HOME}/Library/Android/sdk" "${HOME}/Android/Sdk" "/opt/android-sdk" "/usr/local/lib/android/sdk"; do
    if [[ -d "${candidate}/build-tools" ]]; then
      SDK="${candidate}"
      break
    fi
  done
fi

if [[ -z "${SDK}" || ! -d "${SDK}/build-tools" ]]; then
  echo "ERROR: Android SDK not found. Set ANDROID_HOME or ANDROID_SDK_ROOT." >&2
  exit 1
fi

BT="$(ls -1d "${SDK}"/build-tools/* | sort -V | tail -n 1)"
if [[ -n "${COMPILE_SDK:-}" ]]; then
  PLATFORM="${SDK}/platforms/android-${COMPILE_SDK}/android.jar"
else
  PLATFORM="$(ls -1 "${SDK}"/platforms/android-*/android.jar | sort -V | tail -n 1)"
fi

if [[ ! -f "${PLATFORM}" ]]; then
  echo "ERROR: android.jar not found at ${PLATFORM}" >&2
  exit 1
fi

echo "==> Android SDK : ${SDK}"
echo "==> Build-Tools : ${BT}"
echo "==> Platform    : ${PLATFORM}"

rm -rf "${BUILD_DIR}"
mkdir -p "${BUILD_DIR}/app_classes" "${BUILD_DIR}/app_dex" "${BUILD_DIR}/helper_classes" "${BUILD_DIR}/helper_dex" "${BUILD_DIR}/gen" "${BUILD_DIR}/apk_assets" "${DIST_DIR}"

if [[ ! -f "${APP_DIR}/res/mipmap-xxxhdpi/ic_launcher_foreground.png" ]]; then
  echo "==> [0/6] Generating Adaptive Icon & Brand Logo assets..."
  python3 "${ROOT_DIR}/scripts/generate_icons.py"
fi

echo "==> [1/6] Compiling optional TwinSpaceHelper (uid=2000 local bridge :29528)..."
javac --release 17 \
  -classpath "${PLATFORM}" \
  -d "${BUILD_DIR}/helper_classes" \
  "${HELPER_DIR}/src/im/openx/twinspace/helper/TwinSpaceHelper.java"

"${BT}/d8" \
  --lib "${PLATFORM}" \
  --min-api 31 \
  --output "${BUILD_DIR}/helper_dex" \
  $(find "${BUILD_DIR}/helper_classes" -name "*.class")

rm -f "${DIST_DIR}/twinspace_helper.dex.jar"
(cd "${BUILD_DIR}/helper_dex" && zip -q -0 "${DIST_DIR}/twinspace_helper.dex.jar" classes.dex)
cp "${BUILD_DIR}/helper_dex/classes.dex" "${DIST_DIR}/twinspace_helper.dex"
cp "${DIST_DIR}/twinspace_helper.dex.jar" "${BUILD_DIR}/apk_assets/twinspace_helper.dex.jar"

echo "==> [2/6] Compiling Adaptive Icon, Assets & Drawable Resources via aapt2..."
"${BT}/aapt2" compile \
  --dir "${APP_DIR}/res" \
  -o "${BUILD_DIR}/compiled_res.zip"

"${BT}/aapt2" link \
  -I "${PLATFORM}" \
  --manifest "${APP_DIR}/AndroidManifest.xml" \
  -R "${BUILD_DIR}/compiled_res.zip" \
  -A "${BUILD_DIR}/apk_assets" \
  --java "${BUILD_DIR}/gen" \
  -o "${BUILD_DIR}/unaligned.apk"

echo "==> [3/6] Compiling TwinSpace Android App..."
javac --release 17 \
  -classpath "${PLATFORM}" \
  -d "${BUILD_DIR}/app_classes" \
  "${BUILD_DIR}/gen/im/openx/twinspace/R.java" \
  "${APP_DIR}"/src/im/openx/twinspace/*.java

echo "==> [4/6] Converting App classes to DEX..."
"${BT}/d8" \
  --lib "${PLATFORM}" \
  --min-api 31 \
  --output "${BUILD_DIR}/app_dex" \
  $(find "${BUILD_DIR}/app_classes" -name "*.class")

echo "==> [5/6] Packaging DEX & zipaligning APK..."
(cd "${BUILD_DIR}/app_dex" && zip -q "${BUILD_DIR}/unaligned.apk" classes.dex)
"${BT}/zipalign" -f -p 4 "${BUILD_DIR}/unaligned.apk" "${BUILD_DIR}/aligned.apk"

echo "==> [6/6] Signing TwinSpace.apk (v2/v3)..."
KEYSTORE="${KEYSTORE:-${HOME}/.android/debug.keystore}"
KEYSTORE_PASS="${KEYSTORE_PASS:-android}"
KEY_ALIAS="${KEY_ALIAS:-androiddebugkey}"
KEY_PASS="${KEY_PASS:-android}"

if [[ ! -f "${KEYSTORE}" ]]; then
  mkdir -p "$(dirname "${KEYSTORE}")"
  keytool -genkeypair -v \
    -keystore "${KEYSTORE}" \
    -storepass "${KEYSTORE_PASS}" \
    -alias "${KEY_ALIAS}" \
    -keypass "${KEY_PASS}" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=TwinSpace Debug,O=OpenX Dev,C=US"
fi

"${BT}/apksigner" sign \
  --ks "${KEYSTORE}" \
  --ks-pass "pass:${KEYSTORE_PASS}" \
  --key-pass "pass:${KEY_PASS}" \
  --ks-key-alias "${KEY_ALIAS}" \
  --out "${DIST_DIR}/TwinSpace.apk" \
  "${BUILD_DIR}/aligned.apk"

"${BT}/apksigner" verify --verbose "${DIST_DIR}/TwinSpace.apk" | head -n 6
ls -lh "${DIST_DIR}/TwinSpace.apk" "${DIST_DIR}/twinspace_helper.dex.jar"
echo "==> Build succeeded! Output: ${DIST_DIR}/TwinSpace.apk"
