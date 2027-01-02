#!/usr/bin/env bash
set -euo pipefail

readonly GRADLE_ARGS=(
  --no-daemon
  --max-workers=1
  '-Dorg.gradle.jvmargs=-Xmx1024m -XX:MaxMetaspaceSize=384m -XX:+UseSerialGC'
  :app:connectedDebugAndroidTest
  --stacktrace
)
readonly TEST_TIMEOUT_SECONDS="${INSTRUMENTATION_TEST_TIMEOUT_SECONDS:-900}"
readonly EXPECTED_API_LEVEL="${EXPECTED_API_LEVEL:-29}"

dump_diagnostics() {
  echo "===== instrumentation diagnostics =====" >&2
  adb devices -l >&2 || true
  adb shell getprop >&2 || true
  adb shell ps -A >&2 || true
  adb logcat -d -t 400 >&2 || true
}

wait_for_package_manager() {
  local attempt
  for attempt in $(seq 1 60); do
    if adb shell cmd package list packages >/dev/null 2>&1; then
      return 0
    fi
    sleep 3
  done
  echo "Android Package Manager did not become ready within 180 seconds." >&2
  return 1
}

wait_for_online_booted_device() {
  local attempt state boot_completed
  for attempt in $(seq 1 120); do
    # The emulator runner can launch the guest before its adb server is ready.
    # Restarting/reconnecting only the host transport is safe here and avoids
    # handing Gradle an `offline` device after the runner's initial race.
    adb start-server >/dev/null 2>&1 || true
    adb reconnect offline >/dev/null 2>&1 || true
    state="$(adb get-state 2>/dev/null || true)"
    if [[ "$state" == "device" ]]; then
      boot_completed="$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
      if [[ "$boot_completed" == "1" ]]; then
        return 0
      fi
    fi
    sleep 2
  done
  echo "ADB device did not become online and booted within 240 seconds." >&2
  adb devices -l >&2 || true
  return 1
}

disable_unstable_android34_peripherals() {
  # The API 34 aosp_atd image used by GitHub-hosted runners has a known
  # failure mode where droid.bluetooth aborts and restarts under load. The
  # restart blocks ActivityManager/Compose instrumentation and presents as a
  # test hang or an unexplained instrumentation process crash. AIRI's
  # instrumentation contract does not exercise Bluetooth, so remove that
  # unrelated peripheral from the test environment and verify the state
  # before starting the suite. This is intentionally not a timeout increase.
  if [[ "${EXPECTED_API_LEVEL:-}" != "34" ]]; then
    return 0
  fi

  echo "Disabling Bluetooth on API 34 test device to prevent peripheral-service restarts..."
  adb shell svc bluetooth disable >/dev/null 2>&1 ||
    adb shell cmd bluetooth_manager disable >/dev/null 2>&1 || true

  local attempt bluetooth_state
  for attempt in $(seq 1 30); do
    bluetooth_state="$(adb shell settings get global bluetooth_on 2>/dev/null | tr -d '\r' || true)"
    if [[ "$bluetooth_state" == "0" ]]; then
      echo "Bluetooth disabled before instrumentation."
      return 0
    fi
    sleep 1
  done

  echo "Bluetooth could not be disabled on the API 34 test device." >&2
  adb shell settings get global bluetooth_on >&2 || true
  return 1
}

run_tests() {
  timeout --signal=TERM --kill-after=30s "${TEST_TIMEOUT_SECONDS}s" \
    ./gradlew "${GRADLE_ARGS[@]}"
}

./gradlew --stop || true
wait_for_online_booted_device
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = "$EXPECTED_API_LEVEL"
wait_for_package_manager
disable_unstable_android34_peripherals

if run_tests; then
  exit 0
fi

# API 34 aosp_atd can lose system_server's package service during the first
# APK install while the guest is still settling. Retry only after the service
# demonstrably recovers; a real test assertion or persistent emulator failure
# still exits non-zero and is reported below.
if [[ "$EXPECTED_API_LEVEL" == "34" ]]; then
  echo "Initial instrumentation attempt failed on API 34; checking Package Manager recovery..." >&2
  if wait_for_package_manager; then
    echo "Package Manager recovered; retrying instrumentation once." >&2
    run_tests && exit 0
  fi
fi

echo "Instrumentation suite failed or timed out; collecting diagnostics and preserving the original failure." >&2
dump_diagnostics
exit 1
