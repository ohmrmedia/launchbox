#!/usr/bin/env bash
# One-shot REVERSAL of the 2026-11-30 / 2026-12-05 lockout state:
# re-enables the stock launchers we disabled with `pm disable-user` and
# restores the Google TV launcher as the default HOME role holder.
#
# WHY THIS EXISTS (see docs/DEVICE_RECOVERY.md):
#   com.google.android.apps.tv.launcherx   was set to disabled-user
#   com.google.android.tungsten.setupwraith was set to disabled-user
#   ROLE_HOME holder   -> com.launchbox.tv
# Together that left zero other home candidates and no ADB path while
# Wi-Fi was down (box unreachable). This script undoes ALL of it.
#
# Usage:
#   src/launchbox-toolchain.env   # adb on PATH
#     scripts/restore-google-home.sh                 # auto-detect device
#     scripts/restore-google-home.sh <serial>        # force a specific serial
#
# NOTE: it does NOT uninstall Launch Box and does NOT clear its data —
# the app remains installed so its in-app Revert row keeps working too.
#
# Exit codes:
#   0  all steps ran (check the echoed per-step results on the box)
#   2  no device attached / adb missing
set -u

# --- device selection -------------------------------------------------------
if ! command -v adb >/dev/null 2>&1; then
  echo "ERROR: adb not on PATH. Run: source /home/thetaxguy/launchbox-toolchain.env" >&2
  exit 2
fi

if [ $# -ge 1 ]; then
  D="$1"
else
  DEVICES="$(adb devices | awk 'NR>1 && $2=="device"{print $1}')"
  if [ -z "$DEVICES" ]; then
    echo "NO DEVICE ATTACHED (adb devices is empty)." >&2
    echo "The box must be back on the network (Wi-Fi restored) first." >&2
    exit 2
  fi
  D="$(echo "$DEVICES" | head -1)"
fi

echo "Target device: $D"
echo

run() { echo "### $*" ; adb -s "$D" shell "$*" ; echo; }

# 1) Re-enable the stock home launcher (the actual lockout cause).
run "pm enable-user com.google.android.apps.tv.launcherx"

# 2) Re-enable the setup wizard (was also disabled during the experiment).
run "pm enable-user com.google.android.tungsten.setupwraith"

# 3) Restore the HOME role holder to the stock launcher.
#    `cmd role add-role-holder`: shell user is granted MANAGE_ROLE_HOLDERS
#    on TV builds; if this one line errors, fall back to the in-UI picker
#    (Settings -> Home app, or Launch Box Settings -> Revert to Google TV).
run "cmd role add-role-holder --user 0 android.app.role.HOME com.google.android.apps.tv.launcherx"

# 4) Verify: role holder + launcher enabled state.
run "dumpsys role 2>/dev/null | grep -iA2 ROLE_HOME"
run "pm list packages -d | grep -E 'launcherx|setupwraith' || echo '(no disabled stock launchers — clean)'"

echo "=========================== RESTORE DONE ==========================="
echo "On the box, press HOME. You should land on Google TV with no chooser."
echo "If a chooser still appears once, pick Google TV — that choice persists."
echo "Wi-Fi: Settings -> Network & internet (only if it still needs a network)."
