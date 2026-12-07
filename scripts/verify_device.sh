#!/usr/bin/env bash
# Phase 4 — on-device verification helper for Launch Box (com.launchbox.tv).
#
# READ-ONLY by default. Detects the real packages that two "assumed" constants
# depend on and prints the values to set:
#   - GOOGLE_TV_PACKAGE          (data/home/HomeSwitcherImpl.kt)
#   - GEMINI_CANDIDATES order    (data/intent/IntentResolverImpl.kt)
#   - HomeSwitcher tier that fires (logcat 'HomeSwitcher … tier N fired')
#
# Usage:
#   src/launchbox-toolchain.env already sourced (adb on PATH); then:
#     scripts/verify_device.sh                 # read-only report
#     scripts/verify_device.sh --install       # also install the debug APK + capture tier log
#
# Exit codes:
#   0  report produced (device attached)
#   2  no device attached  -> attach the target TV box and re-run
set -u

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
INSTALL=0
for a in "$@"; do case "$a" in --install) INSTALL=1;; esac; done

if ! command -v adb >/dev/null 2>&1; then
  echo "ERROR: adb not on PATH. Run: source /home/thetaxguy/launchbox-toolchain.env" >&2
  exit 2
fi

DEVICES="$(adb devices | awk 'NR>1 && $2=="device"{print $1}')"
if [ -z "$DEVICES" ]; then
  echo "NO DEVICE ATTACHED (adb devices is empty)." >&2
  echo "Attach the target TV box (adb connect <ip>:<port> for network ADB), then re-run." >&2
  exit 2
fi
D="$(echo "$DEVICES" | head -1)"
echo "Target device: $D"
echo

echo "### 1) Installed packages matching 'tv' / 'tv*' launcher-ish names ###"
adb -s "$D" shell pm list packages | grep -iE 'android\.tv|\.tv|tvbox|tv_' | sort
echo
echo "### 2) Gemini / Assistant candidates (order matters) ###"
adb -s "$D" shell pm list packages | grep -iE 'gemini|googleassistant|assistant' | sort
echo
echo "### 3) Current HOME role holder (API 29+ devices) ###"
adb -s "$D" shell dumpsys role 2>/dev/null | grep -iA2 -E 'ROLE_HOME' || echo "(dumpsys role not available on this build)"
echo
echo "### 4) Activities that resolve ACTION_MAIN/CATEGORY_HOME (candidate launchers) ###"
adb -s "$D" shell dumpsys package 2>/dev/null | grep -iE "filter" >/dev/null  # keep adb warm
adb -s "$D" shell cmd package query-activities --brief -a android.intent.action.MAIN --category android.intent.category.HOME 2>/dev/null \
  || adb -s "$D" shell pm resolve-activity --brief 2>/dev/null \
  || echo "(use: adb shell pm resolve-activity -c android.intent.category.HOME --brief)"
echo
echo "### 5) Launch Box install status ###"
adb -s "$D" shell pm list packages | grep -E '^package:com\.launchbox\.tv' \
  && echo "com.launchbox.tv IS installed" \
  || echo "com.launchbox.tv NOT installed"

if [ "$INSTALL" -eq 1 ]; then
  echo
  echo "### --install: deploying debug APK and capturing HomeSwitcher tier log ###"
  if [ ! -f "$APK" ]; then
    echo "APK not found at $APK — build first:"
    echo "  source /home/thetaxguy/launchbox-toolchain.env && gradle --no-daemon :app:assembleDebug"
    exit 2
  fi
  adb -s "$D" install -r "$APK" || { echo "install failed"; exit 2; }
  adb -s "$D" logcat -c
  echo "App installed. On the box: open Launch Box -> Settings -> Make home / Revert to Google TV."
  echo "Capture (run next, then stop):"
  echo "  adb -s $D logcat -s HomeSwitcher | grep -i tier"
fi

echo
echo "=========================== REPORT DONE ==========================="
echo "Cross-check the outputs above against:"
echo "  GOOGLE_TV_PACKAGE  -> app/src/main/java/com/launchbox/tv/data/home/HomeSwitcherImpl.kt"
echo "  GEMINI_CANDIDATES  -> app/src/main/java/com/launchbox/tv/data/intent/IntentResolverImpl.kt"
echo "Record the real values + the 'tier N fired' log line in PHASE_4.md."
