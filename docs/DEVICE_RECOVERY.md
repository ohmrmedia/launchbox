# Device Recovery Runbook — Launch Box lockout (2026-12-05)

## The incident

While making Launch Box (`com.launchbox.tv`) the default home on box
`JUSA2637002565` (Google TV), the stock launchers were disabled to remove
competing HOME candidates:

| Package | State imposed | Effect |
|---|---|---|
| `com.google.android.apps.tv.launcherx` | `disabled-user` | Google TV home gone from HOME resolution |
| `com.google.android.tungsten.setupwraith` | `disabled-user` | Setup/recovery intercept gone |

Plus the HOME role holder was set to `com.launchbox.tv`. **While the box's
Wi-Fi was down this left zero fallbacks and no ADB path — total lockout.**

**Lesson: never `pm disable-user` the stock launcher to "win" the HOME role.
The role system (`RoleManager.ROLE_HOME`) is designed for exactly this — an
app can be the default home while the stock launcher stays enabled and
re-selectable. The in-app flow (`HomeSwitcherImpl`, tier-1 role request) is
the only sanctioned path.**

## Recovery ladder (cheapest first)

### Ladder 1 — Remote only (box on, Wi-Fi state irrelevant for UI)

From any Launch Box screen:

1. D-pad to the **gear icon** (settings) → OK.
2. **Revert to Google TV** row → OK. Launch Box drops its HOME alias and Google TV comes to the front. Do not use the system Home-app settings screen on this box — it is a black screen.

If the picker does not list the stock launcher (it was disabled):

1. "All Apps" row → open the **Settings** app.
2. **Apps → See all apps → Google Home / launcher** → **Enable**.
3. Press HOME → pick **Google TV** → OK.

### Ladder 2 — ADB (box must be back on the network)

```sh
source /home/thetaxguy/launchbox-toolchain.env
scripts/restore-google-home.sh          # auto-detects the attached box
```

What it does, in order (all reversible, none uninstall Launch Box):

```sh
adb -s <D> shell pm enable-user com.google.android.apps.tv.launcherx
adb -s <D> shell pm enable-user com.google.android.tungsten.setupwraith
adb -s <D> shell cmd role add-role-holder --user 0 android.app.role.HOME com.google.android.apps.tv.launcherx
```

If `cmd role add-role-holder` errors (role permission not granted to shell on
that build), use Ladder 1 step 2–3 on the box — the pickers work again once
the launcher is re-enabled.

### Ladder 3 — Hardware (UI dead / bricked state)

1. Power-cycle with the remote's power button (off ~10s, on).
2. Box will boot back into Launch Box (it is the installed HOME candidate) —
   re-try Ladder 1.
3. Factory reset (last resort; wipes the Launch Box install + data):
   Settings → System → About → **Reset to factory settings**.
   Re-install afterwards: `scripts/verify_device.sh --install`
   (APK: `app/build/outputs/apk/debug/app-debug.apk`).

## State audit one-liners (post-recovery)

```sh
adb -s <D> shell dumpsys role | grep -iA2 ROLE_HOME
adb -s <D> shell pm list packages -d | grep -E 'launcherx|setupwraith'
```

Expected after restore: ROLE_HOME held by `com.google.android.apps.tv.launcherx`,
second line empty (no disabled stock launchers). Launch Box stays installed
and its Revert row keeps working for switching back.

## Prevention

- `setHomeToLaunchBox()` (HomeSwitcherImpl tier-1) already uses the role
  request intent — that path is safe and reversible by design. Keep it as
  the ONLY home-switch path.
- Any future "remove competing launcher" experiment must be preceded by
  verifying an escape route (this document) AND leaving the box reachable
  (Wi-Fi/Ethernet up or USB ADB attached) before disabling anything.
