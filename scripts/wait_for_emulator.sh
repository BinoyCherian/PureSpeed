#!/bin/sh
# Waits until the emulator's framework services can take the release smoke test.
# Boot-complete alone can precede ActivityManager/PackageManager readiness.
set -eu

adb wait-for-device

framework_ready=false
for attempt in $(seq 1 90); do
  boot="$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')"
  activity="$(adb shell service check activity 2>&1 || true)"
  packages="$(adb shell service check package 2>&1 || true)"
  # Match ": found" so that ": not found" does not count.
  if [ "$boot" = "1" ] && echo "$activity" | grep -q ': found' && echo "$packages" | grep -q ': found'; then
    framework_ready=true
    break
  fi
  sleep 5
done

if [ "$framework_ready" != "true" ]; then
  adb shell service check activity || true
  adb shell service check package || true
  adb shell getprop sys.boot_completed || true
  echo "::error::Android framework services did not become ready."
  exit 1
fi

adb shell cmd package list packages >/dev/null
adb shell settings get global airplane_mode_on >/dev/null
# Let Google Play Services first-boot initialization settle before the GPS tests.
sleep 60
echo "Android framework and Google APIs warm-up complete."
