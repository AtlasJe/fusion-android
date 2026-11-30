#!/usr/bin/env bash
set -Eeuo pipefail

APK_PATH="${1:-app/build/outputs/apk/debug/app-debug.apk}"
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

sleep 5
APP_PID="$(adb shell pidof "$APP_ID" | tr -d '\r' || true)"
if [[ -z "$APP_PID" ]]; then
  echo "Fusion exited after launch; crash log follows:" >&2
  adb logcat -d -b crash -b main -v threadtime | tail -n 300 >&2 || true
  exit 1
fi

CRASH_LOG="$(adb logcat -d -b crash -v threadtime | grep -F "$APP_ID" || true)"
if [[ -n "$CRASH_LOG" ]]; then
  echo "A crash was logged for $APP_ID:" >&2
  printf '%s\n' "$CRASH_LOG" >&2
  exit 1
fi

echo "Fusion launched and stayed running on the emulator (PID $APP_PID)."
