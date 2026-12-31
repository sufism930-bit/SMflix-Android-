#!/usr/bin/env bash
set -Eeuo pipefail

LOG_DIR="app/build/ci-instrumentation-diagnostics"
mkdir -p "$LOG_DIR"

wait_for_online_emulator() {
  local deadline=$((SECONDS + 180))
  while (( SECONDS < deadline )); do
    adb devices -l | tee "$LOG_DIR/adb-devices-current.txt" >&2
    local device
    device="$(adb devices | awk 'NR > 1 && $2 == "device" { print $1; exit }')"
    if [[ -n "$device" ]]; then
      local booted
      booted="$(adb -s "$device" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
      if [[ "$booted" == "1" ]] && adb -s "$device" shell cmd package list packages >/dev/null 2>&1; then
        echo "$device"
        return 0
      fi
    fi
    adb reconnect offline >/dev/null 2>&1 || true
    sleep 5
  done
  echo "No fully booted online emulator after 180 seconds" >&2
  return 1
}

assert_test_xml_count() {
  local label="$1"
  python3 - "$label" <<'PY'
import glob
import sys
import xml.etree.ElementTree as ET

label = sys.argv[1]
files = glob.glob("app/build/outputs/androidTest-results/connected/**/*.xml", recursive=True)
total = failures = errors = 0
for path in files:
    try:
        root = ET.parse(path).getroot()
    except (ET.ParseError, OSError):
        continue
    total += int(root.attrib.get("tests", 0))
    failures += int(root.attrib.get("failures", 0))
    errors += int(root.attrib.get("errors", 0))
print(f"{label}: tests={total}, failures={failures}, errors={errors}, xml_files={len(files)}")
if total < 1:
    raise SystemExit(f"{label}: instrumentation produced zero executed tests")
if failures or errors:
    raise SystemExit(f"{label}: instrumentation reported failures/errors")
PY
}

DEVICE="$(wait_for_online_emulator)"
echo "Verified online emulator: $DEVICE"
adb -s "$DEVICE" shell settings put global window_animation_scale 0
adb -s "$DEVICE" shell settings put global transition_animation_scale 0
adb -s "$DEVICE" shell settings put global animator_duration_scale 0
adb -s "$DEVICE" shell getprop ro.build.version.sdk | tee "$LOG_DIR/emulator-api-level.txt"
adb devices -l | tee "$LOG_DIR/adb-devices-before-tests.txt"

rm -rf app/build/outputs/androidTest-results/connected app/build/reports/androidTests/connected
echo "Running targeted QuickJS instrumentation smoke class first"
TARGETED_CMD='gradle :app:connectedDebugAndroidTest --info -Pandroid.testInstrumentationRunnerArguments.class=com.smflix.android.addons.QuickJsPendingJobsInstrumentedTest'
if ! timeout --signal=TERM --kill-after=30s 8m bash -o pipefail -c \
  "$TARGETED_CMD 2>&1 | tee \"app/build/ci-instrumentation-diagnostics/targeted-attempt-1.log\""; then
  if grep -Eqi 'Broken pipe|Failed to install split APK|Failed to install-write|Can.t find service: (package|activity)' "$LOG_DIR/targeted-attempt-1.log"; then
    echo "Detected emulator package/activity service failure before tests; rebooting emulator once"
    DEVICE="$(adb devices | awk 'NR > 1 && $2 == "device" { print $1; exit }')"
    if [[ -n "$DEVICE" ]]; then adb -s "$DEVICE" reboot || true; fi
    DEVICE="$(wait_for_online_emulator)"
    echo "Emulator recovered after reboot: $DEVICE"
    rm -rf app/build/outputs/androidTest-results/connected app/build/reports/androidTests/connected
    timeout --signal=TERM --kill-after=30s 8m bash -o pipefail -c \
      "$TARGETED_CMD 2>&1 | tee \"app/build/ci-instrumentation-diagnostics/targeted-attempt-2.log\""
  else
    exit 1
  fi
fi
cat "$LOG_DIR"/targeted-attempt-*.log > "$LOG_DIR/targeted.log"
assert_test_xml_count "Targeted QuickJS smoke test"

DEVICE="$(wait_for_online_emulator)"
echo "Emulator remained online after targeted tests: $DEVICE"
adb devices -l | tee "$LOG_DIR/adb-devices-before-full-suite.txt"

rm -rf app/build/outputs/androidTest-results/connected app/build/reports/androidTests/connected
echo "Running complete Android instrumentation suite"
timeout --signal=TERM --kill-after=30s 12m bash -o pipefail -c \
  'gradle :app:connectedDebugAndroidTest --info 2>&1 | tee "app/build/ci-instrumentation-diagnostics/full-suite.log"'
assert_test_xml_count "Full Android instrumentation suite"

DEVICE="$(wait_for_online_emulator)"
echo "All instrumentation tests completed; emulator still online: $DEVICE"
