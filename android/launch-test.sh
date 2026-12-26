#!/usr/bin/env bash
# Installs SONORA on an emulator and verifies that its page loads after native startup.
set -euo pipefail
apk="$1"
pkg=io.github.raviprakash26.sonora
activity="$pkg/.MainActivity"

adb install -r "$apk"

# Android 13+ requires an explicit runtime notification permission. Grant it in CI
# so the system permission dialog does not obscure the foreground-activity assertion.
api_level="$(adb shell getprop ro.build.version.sdk | tr -d '\\r')"
if [ "$api_level" -ge 33 ]; then
  adb shell pm grant "$pkg" android.permission.POST_NOTIFICATIONS
fi

adb logcat -c
echo "--- opening SONORA"
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$activity"

ready=false
for _ in $(seq 1 90); do
  adguard_line="$(adb logcat -d -s SONORA:I | grep 'SONORA_ADGUARD_INSTALLED:' | tail -1 || true)"
  page_line="$(adb logcat -d -s SONORA:I | grep 'SONORA_PAGE_LOADED' | tail -1 || true)"
  background_line="$(adb logcat -d -s SONORA:I | grep 'SONORA_BACKGROUND_PLAYBACK_READY:' | tail -1 || true)"
  media_controls_line="$(adb logcat -d -s SONORA:I | grep 'SONORA_MEDIA_CONTROLS_READY' | tail -1 || true)"
  if [ -n "$adguard_line" ] && [ -n "$page_line" ] && [ -n "$background_line" ] && [ -n "$media_controls_line" ]; then
    ready=true
    break
  fi

  errors="$(adb logcat -d -s SONORA:E GeckoConsole:E)"
  if echo "$errors" | grep -Eq "SONORA_ADGUARD_FAILED|SONORA_BACKGROUND_PLAYBACK_FAILED|SONORA_MEDIA_CONTROLS_FAILED|SONORA_PAGE_LOAD_FAILED"; then
    echo "::error::SONORA could not initialize or load its app page."
    echo "$errors" | tail -160
    exit 1
  fi

  if adb logcat -d | grep -q "FATAL EXCEPTION"; then
    adb logcat -d | grep -A50 "FATAL EXCEPTION" | tail -80
    exit 1
  fi
  sleep 2
done

if [ "$ready" != true ]; then
  echo "::error::SONORA did not finish loading its app page and native extensions within 180 seconds."
  adb logcat -d | grep -E "SONORA|Gecko|FATAL EXCEPTION" | tail -220
  exit 1
fi

front="$(adb shell dumpsys activity activities | grep -E "ResumedActivity" | head -3)"
echo "--- resumed activity"; echo "$front"
if ! echo "$front" | grep -q "$pkg"; then
  echo "::error::SONORA is not the foreground activity."
  exit 1
fi

echo "$adguard_line"
echo "$background_line"
echo "$media_controls_line"
echo "$page_line"
echo "SONORA app page loaded and native extensions installed."
