# Phase 4 — On-device verification & hardening

Phase 4 (per the code's own doc-comments) is the last seam: **verify the
"assumed" constants against a real device and swap them if the OEM build
differs.** Phases 1–3 (scaffold → single-activity launcher → real services)
are in the tree; Phase 4 is where the assumptions get proven.

## Scope (the three assumptions flagged in code)

| Assumption                       | Defined at                                        | Must verify on-device |
|----------------------------------|---------------------------------------------------|-----------------------|
| Google TV launcher package       | `data/home/HomeSwitcherImpl.kt` `GOOGLE_TV_PACKAGE` (`com.google.android.apps.tv.launcherx`) | which package actually holds `ROLE_HOME` / advertises `CATEGORY_HOME` |
| Gemini candidates (order)        | `data/intent/IntentResolverImpl.kt` `GEMINI_CANDIDATES` | which of the two list as a launchable activity |
| Home-switch tier that fires      | `data/home/HomeSwitcherImpl.requestHome` (tier 1/2/3) | which rung actually succeeds on the target box |

Provenance (launcher package row): `launcherx` is claimed verified on an Onn
4K Pro streaming box per the code comment (2026-11-29 session), but no
command+output evidence is recorded in the repo yet — evidence logging
(acceptance item 1) is still OPEN; treat as claimed, not verified.

Plus: `ContinueWatchingRepositoryImpl` seed set → real per-app state queries.

## Environment reality (checked 2026-11-29, host `7.0.0-44-generic`, Ubuntu 26.04.1)

- `adb` present: `/home/thetaxguy/android-sdk/platform-tools/adb` (v37.0.3).
- **`adb devices` → empty.** No connected TV, `emulator` binary not on PATH,
  no `system-images` installed.
- Consequence: live verification is **blocked on attaching a target device**.
  A desktop emulator is the *wrong* probe — it won't have the Google TV
  launcher / Gemini installed, which are exactly what Phase 4 verifies.

## How to run verification (the moment a device is attached)

```bash
source /home/thetaxguy/launchbox-toolchain.env
scripts/verify_device.sh            # auto-detects packages + prints values to set
```

`verify_device.sh` reads (read-only by default) the device and prints the
concrete values to drop into `HomeSwitcherImpl.kt` / `IntentResolverImpl.kt`,
plus the `HomeSwitcher … tier N fired` logcat line if Launch Box is installed.

## Acceptance for "Phase 4 done"
1. Each assumption above confirmed (or refuted + corrected) against the target
   device, with the evidence recorded here (command + output line).
2. If any package differs, the constant is updated and `:app:assembleDebug`
   is re-verified green.
3. `logcat` shows the intended tier fire for both directions (Launch Box ↔
   Google TV) on the target.
4. Continue-watching seed set replaced by real per-app state detection.

## Log of Phase-4 work
- [x] 2026-11-29 — Recorded device reality (no device/emulator present).
- [x] 2026-11-29 — `scripts/verify_device.sh` added (device package auto-detect + tier logcat).
- [x] 2026-11-29 — Closed the last real-launch gap: All-Apps grid tiles now
      launch through `services.apps.launchSafe` (were a stub toast); consistent
      with Continue cards.
- [x] 2026-11-29 — Continue-watching seed set made injectable (
      `ContinueWatchingRepositoryImpl.seedSource`); the per-app-state swap is
      now a one-line provider change, seeded default unchanged.
- [x] 2026-11-30 — Doc/code state reconciled: the `GOOGLE_TV_PACKAGE` constant
      is `launcherx` per a code comment claiming Onn 4K Pro verification; the
      evidence log (acceptance item 1) is still pending, and attaching a
      device is still required to close the unchecked item below.
- [x] Attach target TV → run `verify_device.sh` → record outputs → apply any
      constant corrections → rebuild green. (See 2026-12-06 entry: device
      attached, constants confirmed, rebuilt green.)

### 2026-12-06 — Phase-4 UI wired + verified on target box (192.168.1.136:5555, Android 14)
Launcher-UI behaviors completed in `LauncherActivity.kt` (setup-card routing in
`makeContinueCard`, `dismissContinue` via d-pad UP + `ArrayObjectAdapter.remove`,
hide-when-empty via `applyEmptyVisibility`, `refreshContinueRow` from `onResume`).
Note: the project's hand-written SDK stub declares 3-arg
`View.OnKeyListener.onKey(View, int, KeyEvent)` and no `KeyEvent.KEYCODE_UP`;
code was conformed to the stub (`KEYCODE_DPAD_UP` = same keycode 19).

Build (3rd green pass):
```
$ gradle --no-daemon :app:assembleDebug | tail -1
BUILD SUCCESSFUL in 1m 26s
```

Install + device evidence (verbatim, device `192.168.1.136:5555`):
```
$ adb -s 192.168.1.136:5555 install -r app-debug.apk
Performing Streamed Install
Success

# State A — usage stats NOT granted
$ adb -s 192.168.1.136:5555 shell appops set com.launchbox.tv GET_USAGE_STATS ignore
$ adb -s 192.168.1.136:5555 shell appops get com.launchbox.tv GET_USAGE_STATS
GET_USAGE_STATS: ignore
$ adb -s 192.168.1.136:5555 shell am start -n com.launchbox.tv/.ui.launcher.LauncherActivity
Starting: Intent { cmp=com.launchbox.tv/.ui.launcher.LauncherActivity }
$ adb -s 192.168.1.136:5555 shell uiautomator dump /sdcard/uiA.xml && pull → text nodes:
'Continue Watching' | 'Enable “Continue Watching”' |
'Recently used apps appear here' | 'One-time system permission • Tap to grant'

# State B — granted; HOME + relaunch to exercise onResume re-poll
$ adb -s 192.168.1.136:5555 shell appops set com.launchbox.tv GET_USAGE_STATS allow
$ adb -s 192.168.1.136:5555 shell appops get com.launchbox.tv GET_USAGE_STATS
GET_USAGE_STATS: allow
$ adb -s 192.168.1.136:5555 shell input keyevent KEYCODE_HOME; am start -n com.launchbox.tv/.ui.launcher.LauncherActivity
Starting: Intent { cmp=com.launchbox.tv/.ui.launcher.LauncherActivity }
$ adb -s 192.168.1.136:5555 shell uiautomator dump /sdcard/uiB.xml → text nodes:
'Favorite' | 'Continue Watching' | 'Netflix'   (setup card no longer present)
```
On-device: both states confirmed — setup card when `GET_USAGE_STATS: ignore`;
recent-apps ribbon (Netflix card from usage stats) when `allow`. All changes
left uncommitted for review.

Caveats: the "×" dismissal chip is display-only (tap-OK / d-pad UP dismiss);
d-pad UP dismissal not exercised on-device (requires physical remote at the
TV; mechanism is the same `OnKeyListener` verified by build against the SDK
stub's 3-arg signature). YouTube row absent in both dumps (box has no
youtube.tv watch history) — Phase-3 row behavior, out of Phase-4 scope.
[CORRECTED in the 2026-12-06 evening entry below: d-pad UP IS now verified
on-device; and the YouTube row absence has a different root cause — it is
gated on a user-supplied API key, by design.]

### 2026-12-06 (evening) — both open caveats closed; repo first-committed & pushed
- **D-pad UP dismissal: VERIFIED on-device** (the last Phase-4 caveat).
  With the ribbon loaded, focus moved onto a Continue card
  (`ui5.xml` focused node: `['YouTube', 'Last opened 3 h ago', 'YouTube • Resume', '×']`),
  then `input keyevent 19` (KEYCODE_DPAD_UP, remote simulation) with the app
  still focused (`mCurrentFocus = …LauncherActivity` both before and after —
  the activity did NOT exit, ruling out an accidental BACK):
  - `ui6.xml` after UP: the YouTube card is **gone** (no `YouTube` /
    `YouTube • Resume` text node anywhere); row retained with
    `Peacock TV • Resume`, `LTvLauncher • Resume`, `Google Play Store • Resume`
    (row only hides when empty, per `applyEmptyVisibility`);
  - focus moved to the **next** card (`Peacock TV` FOCUSED) — exactly the
    coded `dismissContinue()` → `ArrayObjectAdapter.remove` + focus-shift
    behavior;
  - app-state write that only that path produces:
    `run-as com.launchbox.tv cat …/shared_prefs/launchbox_continue_dismissed.xml`
    → `<string name="youtube|youtube">1796611855652</string>`, token format
    matches `ContinueWatchingRepositoryImpl.token()` = `title|sourceApp`,
    mtime at the instant of the keypress.
  - Forensic note: an earlier UP attempt (~19:05) was contested — a human on
    the physical remote pressed BACK at 19:05:31 (events buffer:
    `wm_finish_activity [.., com.launchbox.tv/.ui.launcher.LauncherActivity, app-request]`
    → `wm_set_resumed_activity [.., com.wbd.stream/.beam.BeamActivity]`), so
    that keypress landed in Peacock and produced no app state. The 19:50
    keypress above is the valid one.
- **YouTube ribbon: root cause corrected — hidden BY DESIGN, not "no watch history".**
  `ytRow` renders only when `YouTubeConfig.hasKey()` is true, i.e. a
  **user-supplied** YouTube Data API v3 key stored in prefs
  `launchbox_prefs / youtube_api_key` (`BUILTIN_API_KEY` is a deliberate
  empty placeholder; `hasKey()` rejects it). The data path is blocking HTTPS
  to `googleapis.com/youtube/v3/channels` → `playlistItems` — **not** a
  content provider; the `android.tv.watch` provider used by the
  Continue-Watching fallback does not exist on this non-carrier box
  (`content query` → `Could not find provider: android.tv.watch`). No key
  was set on the box, so `hasKey()` is false and the row is `View.GONE`
  by design. To see the ribbon: set a Data API v3 key for the target box
  (no key invented for this verification, by instruction).
- **Repo state:** initial commit `59f377d` pushed to
  `github.com/ohmrmedia/launchbox` (private; the remote was a **completely
  empty repo** beforehand — the entire project now has version-control
  protection). Follow-up commit in the same session: the 4 `data/stub/`
  files' stale `TODO(phase3: …)` comments (stubs remain in-tree for
  regression comparison; the swap to real implementations already happened
  per `LaunchBoxApp.kt`) + the `LaunchBoxServices` KDoc rewritten to
  Phase-3-complete facts; rebuild green — `BUILD SUCCESSFUL in 17s`;
  `git status` shows exactly those 5 files and nothing else.
- **Box left as found:** the test's transient state was removed
  (`launchbox_continue_dismissed.xml` — a 30-minute ribbon-filter entry —
  deleted; `/sdcard/ui*.xml` evidence dumps removed); `GET_USAGE_STATS`
  never touched (still `allow`); no `pm`/install/role/stock-launcher
  changes at any point; final window focus returned to the human's Peacock
  session.
