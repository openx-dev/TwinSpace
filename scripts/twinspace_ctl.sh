#!/usr/bin/env bash
set -euo pipefail

# ==============================================================================
# twinspace_ctl.sh — Optional ADB Power-User Controller for TwinSpace
# Note: TwinSpace v3.0.0 works 100% standalone WITHOUT this script (2-open via
# Android Managed Profile Owner). Use this script ONLY if you want optional
# 3-open / 4-open multi-space orchestration via uid=2000 TwinSpaceHelper (:29528).
#
# Usage:
#   ./scripts/twinspace_ctl.sh install [ADB_SERIAL]
#   ./scripts/twinspace_ctl.sh start-helper [ADB_SERIAL]
#   ./scripts/twinspace_ctl.sh status [ADB_SERIAL]
#   ./scripts/twinspace_ctl.sh clone <PKG> [clone|managed|private] [ADB_SERIAL]
#   ./scripts/twinspace_ctl.sh purge-system [ADB_SERIAL]
# ==============================================================================

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DIST_DIR="${ROOT_DIR}/dist"
CMD="${1:-help}"

pick_serial() {
  if [[ -n "${1:-}" ]]; then
    echo "$1"
    return
  fi
  local dev
  dev="$(adb devices | awk 'NR>1 && $2=="device"{print $1; exit}')"
  if [[ -z "${dev}" ]]; then
    echo "ERROR: No online ADB device found. Connect USB or Wireless ADB first." >&2
    exit 1
  fi
  echo "${dev}"
}

ensure_built() {
  if [[ ! -f "${DIST_DIR}/TwinSpace.apk" || ! -f "${DIST_DIR}/twinspace_helper.dex.jar" ]]; then
    echo "==> dist/ artifacts missing, running scripts/build.sh..."
    bash "${ROOT_DIR}/scripts/build.sh"
  fi
}

start_helper_daemon() {
  local s="$1"
  adb -s "${s}" push "${DIST_DIR}/twinspace_helper.dex.jar" /data/local/tmp/twinspace_helper.jar >/dev/null
  adb -s "${s}" shell "pkill -f TwinSpaceHelper" >/dev/null 2>&1 || true
  adb -s "${s}" shell '
    dumpsys deviceidle whitelist +im.openx.twinspace >/dev/null 2>&1 || true
    setsid sh -c "while true; do CLASSPATH=/data/local/tmp/twinspace_helper.jar /system/bin/app_process /system/bin im.openx.twinspace.helper.TwinSpaceHelper >>/data/local/tmp/twinspace_helper.log 2>&1; sleep 1; done" </dev/null >/dev/null 2>&1 &
  '
  sleep 1
  adb -s "${s}" shell "curl -s http://127.0.0.1:29528/ping || true"
  echo ""
}

case "${CMD}" in
  install)
    ensure_built
    SERIAL="$(pick_serial "${2:-}")"
    echo "==> Installing TwinSpace.apk to ${SERIAL} (User 0)..."
    adb -s "${SERIAL}" install -r --user 0 "${DIST_DIR}/TwinSpace.apk"
    adb -s "${SERIAL}" shell am start -n im.openx.twinspace/.MainActivity
    ;;
  start-helper)
    ensure_built
    SERIAL="$(pick_serial "${2:-}")"
    echo "==> Starting optional TwinSpaceHelper (:29528) on ${SERIAL}..."
    start_helper_daemon "${SERIAL}"
    ;;
  status)
    ensure_built
    SERIAL="$(pick_serial "${2:-}")"
    adb -s "${SERIAL}" push "${DIST_DIR}/twinspace_helper.dex.jar" /data/local/tmp/twinspace_helper.jar >/dev/null
    adb -s "${SERIAL}" shell "CLASSPATH=/data/local/tmp/twinspace_helper.jar app_process / im.openx.twinspace.helper.TwinSpaceHelper cli status"
    ;;
  clone)
    ensure_built
    PKG="${2:?Usage: ./scripts/twinspace_ctl.sh clone <PACKAGE_NAME> [clone|managed|private] [ADB_SERIAL]}"
    SPACE="${3:-managed}"
    SERIAL="$(pick_serial "${4:-}")"
    adb -s "${SERIAL}" push "${DIST_DIR}/twinspace_helper.dex.jar" /data/local/tmp/twinspace_helper.jar >/dev/null
    adb -s "${SERIAL}" shell "CLASSPATH=/data/local/tmp/twinspace_helper.jar app_process / im.openx.twinspace.helper.TwinSpaceHelper cli clone ${PKG} ${SPACE}"
    ;;
  purge-system)
    ensure_built
    SERIAL="$(pick_serial "${2:-}")"
    adb -s "${SERIAL}" push "${DIST_DIR}/twinspace_helper.dex.jar" /data/local/tmp/twinspace_helper.jar >/dev/null
    adb -s "${SERIAL}" shell "CLASSPATH=/data/local/tmp/twinspace_helper.jar app_process / im.openx.twinspace.helper.TwinSpaceHelper cli purge-system"
    ;;
  *)
    cat <<EOF
TwinSpace (双影空间) Optional ADB Controller

Usage:
  ./scripts/twinspace_ctl.sh install [ADB_SERIAL]
  ./scripts/twinspace_ctl.sh start-helper [ADB_SERIAL]
  ./scripts/twinspace_ctl.sh status [ADB_SERIAL]
  ./scripts/twinspace_ctl.sh clone <PKG> [clone|managed|private] [ADB_SERIAL]
  ./scripts/twinspace_ctl.sh purge-system [ADB_SERIAL]
EOF
    ;;
esac
