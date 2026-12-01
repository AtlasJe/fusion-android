#!/usr/bin/env bash
set -Eeuo pipefail

APK_PATH="${1:-app/build/outputs/apk/smoke/debug/app-smoke-debug.apk}"
APP_ID="dev.fusion.local"
ACTIVITY="$APP_ID/.MainActivity"

if [[ ! -f "$APK_PATH" ]]; then
  echo "APK not found: $APK_PATH" >&2
  exit 1
fi

adb wait-for-device
adb install -r "$APK_PATH"
adb shell am force-stop "$APP_ID"
adb logcat -c

START_OUTPUT="$(adb shell am start -W -n "$ACTIVITY" 2>&1 || true)"
printf '%s\n' "$START_OUTPUT"
if ! grep -q 'Status: ok' <<<"$START_OUTPUT"; then
  echo "Android did not report a successful activity launch." >&2
  adb logcat -d -b crash -b main -v threadtime | tail -n 250 >&2 || true
  exit 1
fi

APP_PID_AFTER_START="$(adb shell pidof "$APP_ID" | tr -d '\r' || true)"
sleep 5
APP_PID="$(adb shell pidof "$APP_ID" | tr -d '\r' || true)"
if [[ -z "$APP_PID" ]]; then
  echo "Fusion exited after launch (PID immediately after launch: ${APP_PID_AFTER_START:-none}); diagnostics follow:" >&2
  echo "--- Android crash buffer ---" >&2
  adb logcat -d -b crash -v threadtime >&2 || true
  echo "--- App and process lifecycle logs ---" >&2
  adb logcat -d -b main -b system -v threadtime \
    | grep -E 'dev\.fusion\.local|AndroidRuntime|ActivityTaskManager|ActivityManager|lmkd|low memory|Killing|Force finishing|has died|ANR' \
    | tail -n 250 >&2 || true
  echo "--- Resumed activity ---" >&2
  adb shell dumpsys activity activities \
    | grep -E 'mResumedActivity|topResumedActivity|dev\.fusion\.local' \
    | tail -n 30 >&2 || true
  exit 1
fi

dump_ui() {
  adb shell uiautomator dump /sdcard/fusion-window.xml >/dev/null 2>&1
  adb exec-out cat /sdcard/fusion-window.xml 2>/dev/null | tr -d '\r'
}

HOME_UI="$(dump_ui || true)"
AGENTS_CENTER="$(python3 -c '
import re, sys, xml.etree.ElementTree as ET
try:
    root = ET.fromstring(sys.stdin.read())
except ET.ParseError:
    sys.exit(0)
for node in root.iter("node"):
    if node.attrib.get("text") == "Agents" or node.attrib.get("content-desc") == "Agents":
        bounds = [int(n) for n in re.findall(r"\d+", node.attrib.get("bounds", ""))]
        if len(bounds) == 4:
            print((bounds[0] + bounds[2]) // 2, (bounds[1] + bounds[3]) // 2)
            break
' <<<"$HOME_UI")"
if [[ -z "$AGENTS_CENTER" ]]; then
  echo "Could not locate the Agents navigation item in the Android UI." >&2
  printf '%s\n' "$HOME_UI" >&2
  exit 1
fi

read -r AGENTS_X AGENTS_Y <<<"$AGENTS_CENTER"
adb shell input tap "$AGENTS_X" "$AGENTS_Y"
sleep 3
AGENTS_UI="$(dump_ui || true)"
APP_PID_AFTER_AGENTS="$(adb shell pidof "$APP_ID" | tr -d '\r' || true)"
if [[ -z "$APP_PID_AFTER_AGENTS" ]] || ! grep -Fq 'Specialists' <<<"$AGENTS_UI" \
    || ! grep -Fq 'Separate local model formats' <<<"$AGENTS_UI" \
    || ! grep -Fq 'Add .litertlm Vision model' <<<"$AGENTS_UI"; then
  echo "Fusion did not remain on the Agents screen or its expected content was missing." >&2
  printf '%s\n' "$AGENTS_UI" >&2
  echo "--- Android crash buffer ---" >&2
  adb logcat -d -b crash -v threadtime >&2 || true
  echo "--- App and process lifecycle logs ---" >&2
  adb logcat -d -b main -b system -v threadtime \
    | grep -E "$APP_ID|AndroidRuntime|ActivityTaskManager|ActivityManager|lmkd" \
    | tail -n 200 >&2 || true
  exit 1
fi

CRASH_LOG="$(adb logcat -d -b crash -v threadtime | grep -F "$APP_ID" || true)"
if [[ -n "$CRASH_LOG" ]]; then
  echo "A crash was logged for $APP_ID:" >&2
  printf '%s\n' "$CRASH_LOG" >&2
  exit 1
fi

echo "Fusion launched, stayed running, and rendered the Agents screen on the emulator (PID $APP_PID_AFTER_AGENTS)."
