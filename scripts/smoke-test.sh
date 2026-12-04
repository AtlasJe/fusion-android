#!/usr/bin/env bash
set -Eeuo pipefail

APK_PATH="${1:-app/build/outputs/apk/smoke/debug/app-smoke-debug.apk}"
APP_ID="dev.fusion.local"
ACTIVITY="$APP_ID/.MainActivity"

adb_timeout() {
  local seconds="$1"
  shift
  timeout --foreground "${seconds}s" adb "$@"
}

if [[ ! -f "$APK_PATH" ]]; then
  echo "APK not found: $APK_PATH" >&2
  exit 1
fi

adb_timeout 90 wait-for-device
adb_timeout 180 install -r "$APK_PATH"
adb_timeout 20 shell am force-stop "$APP_ID"
adb_timeout 20 logcat -c

START_OUTPUT="$(adb_timeout 45 shell am start -W -n "$ACTIVITY" 2>&1 || true)"
printf '%s\n' "$START_OUTPUT"
if ! grep -q 'Status: ok' <<<"$START_OUTPUT"; then
  echo "Android did not report a successful activity launch." >&2
  adb_timeout 12 logcat -d -b crash -b main -v threadtime | tail -n 250 >&2 || true
  exit 1
fi

# Keep this bounded: enough time for the app to settle, but never hide a dead process.
APP_PID_AFTER_START="$(adb_timeout 10 shell pidof "$APP_ID" 2>/dev/null | tr -d '\r' || true)"
APP_PID=""
for _ in {1..10}; do
  APP_PID="$(adb_timeout 10 shell pidof "$APP_ID" 2>/dev/null | tr -d '\r' || true)"
  [[ -n "$APP_PID" ]] && break
  sleep 0.5
done

# Each UI dump gets a fresh remote path, so a failed dump cannot reuse stale XML.
dump_ui() {
  local path="/sdcard/fusion-window-${BASHPID}-${RANDOM}.xml"
  local dump_output=""
  local ui=""
  adb_timeout 5 shell rm -f "$path" >/dev/null 2>&1 || return 1
  if ! dump_output="$(adb_timeout 12 shell uiautomator dump "$path" 2>&1)"; then
    echo "UIAutomator dump failed: $dump_output" >&2
    return 1
  fi
  if ! ui="$(adb_timeout 5 exec-out cat "$path" 2>/dev/null | tr -d '\r')"; then
    echo "Could not read the fresh UI dump at $path." >&2
    return 1
  fi
  adb_timeout 5 shell rm -f "$path" >/dev/null 2>&1 || true
  if [[ -z "$ui" ]] || ! python3 -c 'import sys, xml.etree.ElementTree as ET; ET.fromstring(sys.stdin.read())' <<<"$ui"; then
    echo "Fresh UI dump is empty or malformed: $path." >&2
    return 1
  fi
  printf '%s' "$ui"
}

ui_has_labels() {
  local ui="$1"
  shift
  python3 -c '
import sys, xml.etree.ElementTree as ET
try:
    root = ET.fromstring(sys.stdin.read())
except ET.ParseError:
    raise SystemExit(2)
required = set(sys.argv[1:])
found = set()
for node in root.iter("node"):
    for key in ("text", "content-desc"):
        value = node.attrib.get(key, "").strip()
        if value in required:
            found.add(value)
raise SystemExit(0 if required.issubset(found) else 1)
' "$@" <<<"$ui"
}

ui_missing_labels() {
  local ui="$1"
  shift
  python3 -c '
import sys, xml.etree.ElementTree as ET
try:
    root = ET.fromstring(sys.stdin.read())
except ET.ParseError:
    print("fresh UI XML unavailable or invalid")
    raise SystemExit
required = set(sys.argv[1:])
found = set()
for node in root.iter("node"):
    for key in ("text", "content-desc"):
        value = node.attrib.get(key, "").strip()
        if value in required:
            found.add(value)
for value in sorted(required - found):
    print(value)
' "$@" <<<"$ui"
}

print_state() {
  local ui="${1:-}"
  if [[ -z "$ui" ]]; then
    ui="$(dump_ui 2>/dev/null || true)"
  fi
  echo "--- Device/UI state ---" >&2
  echo "PID: $(adb_timeout 10 shell pidof "$APP_ID" | tr -d '\r' || true)" >&2
  echo "wm size: $(adb_timeout 10 shell wm size 2>/dev/null | tr '\n' ' ' || true)" >&2
  echo "wm density: $(adb_timeout 10 shell wm density 2>/dev/null | tr '\n' ' ' || true)" >&2
  echo "resumed activity:" >&2
  adb_timeout 12 shell dumpsys activity activities 2>/dev/null \
    | grep -E 'mResumedActivity|topResumedActivity' | tail -n 4 >&2 || true
  echo "visible UI labels:" >&2
  python3 -c '
import sys, xml.etree.ElementTree as ET
try:
    root = ET.fromstring(sys.stdin.read())
except ET.ParseError:
    print("(fresh UI XML unavailable or invalid)")
    raise SystemExit
seen = set()
for node in root.iter("node"):
    if node.attrib.get("visible-to-user", "true").lower() != "true":
        continue
    for key in ("text", "content-desc"):
        value = node.attrib.get(key, "").strip()
        if value and value not in seen:
            seen.add(value)
            bounds = node.attrib.get("bounds", "")
            clickable = node.attrib.get("clickable", "")
            print(f"{key}={value!r} bounds={bounds} clickable={clickable}")
            if len(seen) >= 60:
                print("(label list capped at 60 unique entries)")
                raise SystemExit
' <<<"$ui" >&2 || true
  echo "--- Crash buffer (if any) ---" >&2
  adb_timeout 12 logcat -d -b crash -v threadtime 2>/dev/null | tail -n 80 >&2 || true
  echo "--- App/process lifecycle (tail) ---" >&2
  adb_timeout 12 logcat -d -b main -b system -v threadtime 2>/dev/null \
    | grep -E "$APP_ID|AndroidRuntime|ActivityTaskManager|ActivityManager|lmkd|low memory|Killing|Force finishing|has died|ANR" \
    | tail -n 120 >&2 || true
}

tap_agents_target() {
  local x="$1" y="$2" kind="$3" bounds="$4" ui="$5"
  local status=0
  if adb_timeout 30 shell input tap "$x" "$y"; then
    return 0
  else
    status=$?
  fi
  echo "Agents $kind tap failed or timed out at ($x,$y), bounds $bounds (exit $status)." >&2
  print_state "$ui"
  exit 1
}

if [[ -z "$APP_PID" ]]; then
  echo "Fusion process died or never appeared after launch (PID immediately after launch: ${APP_PID_AFTER_START:-none})." >&2
  print_state ""
  exit 1
fi

HOME_UI=""
HOME_READY=false
for _ in {1..8}; do
  APP_PID="$(adb_timeout 10 shell pidof "$APP_ID" 2>/dev/null | tr -d '\r' || true)"
  if [[ -z "$APP_PID" ]]; then
    echo "Fusion process died while waiting for the Home UI." >&2
    print_state "$HOME_UI"
    exit 1
  fi
  HOME_UI="$(dump_ui 2>/dev/null || true)"
  if [[ -n "$HOME_UI" ]] && ui_has_labels "$HOME_UI" "Agents"; then
    HOME_READY=true
    break
  fi
  sleep 0.5
done
if [[ "$HOME_READY" != true ]]; then
  echo "Home did not expose an Agents label in a fresh UI dump after the bounded wait; process is alive (PID $APP_PID)." >&2
  print_state "$HOME_UI"
  exit 1
fi

# Tap the visible text first, then retain its nearest clickable ancestor as a fallback.
AGENTS_TARGETS="$(python3 -c '
import re, sys, xml.etree.ElementTree as ET
try:
    root = ET.fromstring(sys.stdin.read())
except ET.ParseError:
    sys.exit(0)
parents = {child: parent for parent in root.iter() for child in parent}
candidates = {}
for node in root.iter("node"):
    if node.attrib.get("visible-to-user", "true").lower() != "true":
        continue
    if node.attrib.get("enabled", "true").lower() != "true":
        continue
    text = node.attrib.get("text", "")
    desc = node.attrib.get("content-desc", "")
    value = text if text == "Agents" else (desc if desc == "Agents" else "")
    if not value:
        continue
    bounds = [int(n) for n in re.findall(r"\d+", node.attrib.get("bounds", ""))]
    if len(bounds) != 4 or bounds[2] <= bounds[0] or bounds[3] <= bounds[1]:
        continue
    area = (bounds[2] - bounds[0]) * (bounds[3] - bounds[1])
    x, y = (bounds[0] + bounds[2]) // 2, (bounds[1] + bounds[3]) // 2
    candidates[(0, area, x, y, "label", tuple(bounds))] = True
    ancestor = node
    while ancestor in parents:
        ancestor = parents[ancestor]
        if ancestor.tag != "node" or ancestor.attrib.get("clickable", "false").lower() != "true":
            continue
        if ancestor.attrib.get("enabled", "true").lower() != "true":
            continue
        if ancestor.attrib.get("visible-to-user", "true").lower() != "true":
            continue
        parent_bounds = [int(n) for n in re.findall(r"\d+", ancestor.attrib.get("bounds", ""))]
        if len(parent_bounds) == 4 and parent_bounds[2] > parent_bounds[0] and parent_bounds[3] > parent_bounds[1]:
            parent_area = (parent_bounds[2] - parent_bounds[0]) * (parent_bounds[3] - parent_bounds[1])
            parent_x = (parent_bounds[0] + parent_bounds[2]) // 2
            parent_y = (parent_bounds[1] + parent_bounds[3]) // 2
            candidates[(1, parent_area, parent_x, parent_y, "parent", tuple(parent_bounds))] = True
        break
for priority, area, x, y, kind, bounds in sorted(candidates):
    print(f"{x} {y} {kind} [{bounds[0]},{bounds[1]}][{bounds[2]},{bounds[3]}]")
' <<<"$HOME_UI")"

if [[ -z "$AGENTS_TARGETS" ]]; then
  echo "Agents navigation label was not found in the Home UI; process is still running (PID $APP_PID)." >&2
  print_state "$HOME_UI"
  exit 1
fi

AGENTS_TARGET="$(head -n 1 <<<"$AGENTS_TARGETS")"
AGENTS_FALLBACK="$(grep ' parent ' <<<"$AGENTS_TARGETS" | head -n 1 || true)"
read -r AGENTS_X AGENTS_Y AGENTS_TARGET_KIND AGENTS_BOUNDS <<<"$AGENTS_TARGET"
echo "Tapping Agents $AGENTS_TARGET_KIND target at ($AGENTS_X,$AGENTS_Y), bounds $AGENTS_BOUNDS."
tap_agents_target "$AGENTS_X" "$AGENTS_Y" "$AGENTS_TARGET_KIND" "$AGENTS_BOUNDS" "$HOME_UI"

# Poll for navigation and all expected content, rather than assuming a fixed delay.
AGENTS_UI=""
NAVIGATED=false
SCREEN_REACHED=false
PROCESS_FAILURE=""
poll_agents() {
  for _ in {1..12}; do
    APP_PID_AFTER_AGENTS="$(adb_timeout 10 shell pidof "$APP_ID" 2>/dev/null | tr -d '\r' || true)"
    if [[ -z "$APP_PID_AFTER_AGENTS" ]]; then
      PROCESS_FAILURE="Fusion process died after tapping Agents."
      return 2
    fi
    if [[ "$APP_PID_AFTER_AGENTS" != "$APP_PID" ]]; then
      PROCESS_FAILURE="Fusion process restarted after tapping Agents (PID changed from $APP_PID to $APP_PID_AFTER_AGENTS)."
      return 2
    fi
    AGENTS_UI="$(dump_ui 2>/dev/null || true)"
    if [[ -n "$AGENTS_UI" ]] && ui_has_labels "$AGENTS_UI" "Specialists"; then
      SCREEN_REACHED=true
    fi
    if [[ -n "$AGENTS_UI" ]] && ui_has_labels "$AGENTS_UI" \
        "Specialists" "Separate local model formats" "Add .litertlm Vision model"; then
      NAVIGATED=true
      return 0
    fi
    sleep 0.5
  done
  return 1
}

poll_agents || true
if [[ -n "$PROCESS_FAILURE" ]]; then
  echo "$PROCESS_FAILURE Tap coordinates were ($AGENTS_X,$AGENTS_Y)." >&2
  print_state "$AGENTS_UI"
  exit 1
fi

if [[ "$SCREEN_REACHED" != true && -n "$AGENTS_FALLBACK" ]]; then
  read -r FALLBACK_X FALLBACK_Y _ FALLBACK_BOUNDS <<<"$AGENTS_FALLBACK"
  echo "Text tap did not navigate; retrying once at the clickable Agents parent ($FALLBACK_X,$FALLBACK_Y), bounds $FALLBACK_BOUNDS."
  AGENTS_UI=""
  PROCESS_FAILURE=""
  tap_agents_target "$FALLBACK_X" "$FALLBACK_Y" "fallback parent" "$FALLBACK_BOUNDS" "$AGENTS_UI"
  poll_agents || true
  if [[ -n "$PROCESS_FAILURE" ]]; then
    echo "$PROCESS_FAILURE Fallback tap coordinates were ($FALLBACK_X,$FALLBACK_Y)." >&2
    print_state "$AGENTS_UI"
    exit 1
  fi
fi

if [[ "$NAVIGATED" != true ]]; then
  if [[ "$SCREEN_REACHED" != true ]]; then
    echo "Agents tap did not navigate: Specialists was not shown and the process stayed alive (PID $APP_PID_AFTER_AGENTS)." >&2
  else
    MISSING_CONTENT="$(ui_missing_labels "$AGENTS_UI" \
      "Specialists" "Separate local model formats" "Add .litertlm Vision model")"
    echo "Agents screen opened, but model content was incomplete (PID $APP_PID_AFTER_AGENTS). Missing labels: ${MISSING_CONTENT//$'\n'/; }." >&2
  fi
  print_state "$AGENTS_UI"
  exit 1
fi

CRASH_LOG="$(adb_timeout 12 logcat -d -b crash -v threadtime 2>/dev/null || true)"
if grep -Eq "Process: $APP_ID([,[:space:]]|$)|ANR in $APP_ID" <<<"$CRASH_LOG"; then
  echo "A crash or ANR was logged for $APP_ID:" >&2
  printf '%s\n' "$CRASH_LOG" | grep -B 6 -A 30 -E "Process: $APP_ID|ANR in $APP_ID" >&2 || true
  exit 1
fi

echo "UI smoke passed: Fusion launched and rendered Specialists plus both model-format entries after Agents navigation (PID $APP_PID_AFTER_AGENTS). This smoke flavor validates navigation only; it does not exercise local inference."
