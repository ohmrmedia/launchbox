# Phase 5 — Home layout rework (Google-home style)

Status: **plan** → executed by 3 fan-out subagents. Baseline build GREEN
(`gradle --no-daemon :app:assembleDebug` → BUILD SUCCESSFUL in 15s).

## Requirements (verbatim from user)
1. Keep the ability to switch startup home app between **Launch Box** and Google TV,
   from the Launch Box settings page. *(already implemented — preserve, don't break)*
2. **Remove the Favorites ribbon.**
3. **Move the Continue Watching ribbon to beneath the "All Apps" section.**
4. Add a settings mode to "save the All Apps set up" and choose **Matrix** or
   **Single Row**:
   - Matrix = the current 6-per-row matrix.
   - Single Row = all apps in ONE horizontal row, **most-recently-opened apps on the
     left, least-recently-opened on the right**, pinned to the BOTTOM of the TV (like
     the Google home app's shelf).
5. Show the top-corner clock using the **device 12h/24h setting** (follow Google's
   default settings page 24-hour / 12-hour choice) rather than a hardcoded format.

## Architecture facts (verified)
- Leanback launcher, Kotlin, AppCompat, **no fragments**. `com.launchbox.tv`.
- Only two activities: `LauncherActivity` (`com/launchbox/ui/launcher/`) and
  `SettingsActivity` (`com/launchbox/tv/ui/settings/`).
- Two layouts: `activity_launcher.xml`, `activity_settings.xml`.
- Content area = `content_frame` (FrameLayout, `match_parent` width, height weight 1,
  below the top strip). Launcher builds rows programmatically in `buildRows()`
  (`LauncherActivity.kt:849`), inside a vertical `contentColumn` added with
  `Gravity.TOP`.
- Current `buildRows()` order: **Favorites → Continue Watching → YouTube → All-Apps
  matrix** (6-per-row via `chunked(6)`, each chunk a single-row `HorizontalGridView`).
- `AppPresenter(itemW, itemH, iconPx, launch:(AppEntry)->Unit)` — icon + caption tile;
  reused for the matrix. `RibbonPresenter` / `ContinuePresenter` / `YouTubePresenter`
  are separate presenters.
- All apps currently: `services.apps.loadApps().sortedBy { it.displayName }`
  (alphabetical, no recency). `AppEntry = (packageName, displayName, icon, source)`.
- Recency source of truth: usage stats (`android.app.usage.UsageStats.lastTimeUsed`,
  `PACKAGE_USAGE_STATS`), already read by `continuewatching/RecentAppsSource.kt`.
- Prefs: `getSharedPreferences("launchbox", MODE_PRIVATE)`.
  Existing key: `KEY_HOME_CHOICE="home_choice"` (1=LaunchBox, 0=GoogleTV).
- Clock: `updateClock()` `LauncherActivity.kt:1356`, today `SimpleDateFormat("HH:mm",
  Locale.US)`; ticks via `clockHandler`/`clockTick` (`CLOCK_INTERVAL_MS`); view `R.id.clock`.
- Settings strings already present: `settings_home_current`, `settings_home_value_lb`,
  `settings_home_value_gtv`, `settings_make_home`, `settings_revert`, `settings_launch_system`.
- New section strings present: `section_all_apps`, `section_continue`.
- Matrix dims (verified 6/row @912dp budget): `tile_app_w=124dp`, `tile_app_h=140dp`,
  `tile_app_icon=92dp`, `tile_gutter=24dp`. (Reuse for the shelf — no new dims.)
- Home-switcher: `HomeSwitcherImpl` (3-tier ladder) — **do not modify**.
- Device verify: `scripts/verify_device.sh` (read-only / `--install`),
  `scripts/restore-google-home.sh` (reversal). Toolchain:
  `source /home/thetaxguy/launchbox-toolchain.env`.

## Shared seam (created up-front by parent — do NOT re-create)
`app/src/main/java/com/launchbox/tv/ui/AllAppsMode.kt` — single source of truth for the
mode pref key/values:
```
object AllAppsMode { KEY="mode_all_apps"; MATRIX="matrix"; SINGLE="single"; DEFAULT=MATRIX;
                     fun isSingle(name:String?); fun fromPref(name:String?):String }
```
Both `LauncherActivity` and `SettingsActivity` import `com.launchbox.tv.ui.AllAppsMode`.

## New strings (added once, by SubAgent-2 into `strings.xml`)
```
<string name="settings_all_apps">All Apps layout</string>
<string name="settings_mode_matrix">Matrix — 6 per row</string>
<string name="settings_mode_single">Single row — bottom shelf</string>
```

## Task split (disjoint file ownership → safe to run in parallel)

### SubAgent-1 — DATA: recency ordering (`LOAD` lane)
Files it MAY touch: `tv/data/Repositories.kt`, `tv/data/apps/AppsRepositoryImpl.kt`. MUST
NOT touch UI/launcher/settings.
- In `AppsRepository` interface add, with a DEFAULT impl (keeps Phase-2 stubs
  compiling): `fun loadAppsByRecency(): List<AppEntry> = loadApps()`.
- In `AppsRepositoryImpl` override `loadAppsByRecency()`:
  - start from `loadApps()` (alphabetical, icons ready).
  - query `getSystemService(USAGE_STATS_SERVICE) as? UsageStatsManager`
    `.queryUsageStats(UsageStatsManager.INTERVAL_TOTAL, 0, now)` → map
    `packageName -> lastTimeUsed` for entries with `lastTimeUsed > 0`.
  - If the map is empty (no `PACKAGE_USAGE_STATS`, or 32-bit/no API) → return the
    alphabetical list unchanged (graceful fallback).
  - Else sort: opened apps by `lastTimeUsed` DESC (most recent first / left),
    never-opened apps after them (alphabetical, least recent / right).
  - Wrap in try/catch → fallback to `loadApps()`.
- Keep it seam-clean: no UI, no package-manager coupling beyond the existing
  `appsRepository` already in this file. Must compile.

### SubAgent-2 — SETTINGS: layout-mode toggle (`LOAD`/`WRITE` lane)
Files it MAY touch: `res/values/strings.xml`, `res/layout/activity_settings.xml`,
`ui/settings/SettingsActivity.kt`. MUST NOT touch `LauncherActivity.kt`.
- Add the three new strings above (exact keys).
- In `activity_settings.xml`, insert an "All Apps layout" block AFTER the home rows and
  BEFORE the system-settings row (or wherever it reads best): a non-focusable label row
  (`settings_all_apps`) + two focusable rows `settings_row_mode_matrix`
  (`settings_mode_matrix`) and `settings_row_mode_single` (`settings_mode_single`) styled
  like the existing `settings_row_*` rows.
- In `SettingsActivity`:
  - import `com.launchbox.tv.ui.AllAppsMode`.
  - read current mode from prefs key `AllAppsMode.KEY` (default `AllAppsMode.DEFAULT`).
  - click listener on each mode row: write `putString(AllAppsMode.KEY, MATRIX|SINGLE)`
    then re-assert the visual selection.
  - reflect the current selection on the two rows (bold / tint the selected one, or a
    trailing "•" / checkmark). Keep it leanback-consistent (reuse `settings_row_bg`,
    `wireFocusScale`).
  - do NOT disturb the existing home-switch rows or their behaviour.

### SubAgent-3 — LAUNCHER: clock + ribbon rework + single-row shelf (`WRITE` lane)
Files it MAY touch: `ui/launcher/LauncherActivity.kt` (and only that .kt + optionally a
new small presenter .kt in the same package). MUST NOT touch settings/data/strings/dimens.
- **Clock (req 5):** in `updateClock()`, pick format from
  `android.text.format.DateFormat.is24HourFormat(this)` → `"HH:mm"` (24h) else `"hh:mm a"`
  (12h), `Locale.getDefault()`. Add the `android.text.format.DateFormat` import. No new
  pref — follow the device/Google setting so it tracks a live change on the next tick.
- **Remove Favorites ribbon (req 2):** delete the Favorites block in `buildRows()`
  (`val favs = services.favorites...`, the `section_favorites` header, the `favRow`
  grid, and the two appended fixed tiles Play Store + Launch Box Settings). Keep the
  `openPlayStore` / `openSettings` helper functions intact (unused-after is fine, or keep
  wired to other entry points). Do not delete the `FavoritesRepository` data seam.
- **Reorder (req 3):** Matrix mode content order = **All-Apps matrix → Continue Watching
  → YouTube** (Continue now beneath All Apps).
- **Single-row mode (req 4):** read `AllAppsMode.fromPref(
   prefs.getString(AllAppsMode.KEY, AllAppsMode.DEFAULT))`.
  - If MATRIX → build as in the current structure (contentColumn: All Apps matrix,
    Continue, YouTube), Gravity.TOP.
  - If SINGLE → build two children of `content_frame`:
      * top column (Gravity.TOP, vertical LinearLayout): Continue Watching row (+header),
        YouTube row (+header) — same presenters/coders as today.
      * bottom shelf (Gravity.BOTTOM, horizontal): a `HorizontalGridView`/
        `RecyclerView` with `LinearSM` `LinearLayoutManager(HORIZONTAL)`,
        `canFocusForward=true`, adapter over `services.apps.loadAppsByRecency()`
        (most-recent left → least-recent right), items via the existing `AppPresenter`
        with `tile_app_w/tile_app_h/tile_app_icon`, launch handled by
        `openApp`/`services.apps` as today. Bottom margin via `R.dimen.screen_pad_v`.
      * Both children added to the same `content_frame` FrameLayout so the shelf pins to
        the bottom of the TV like the Google home app.
  - Keep the splash→main transition, D-pad focus routing, `onWindowFocusChanged`,
    `onNewIntent`, and the not-home banner working in BOTH modes.
- Must compile + pass `gradle --no-daemon :app:assembleDebug`.

## Acceptance gates (parent verifies after fan-out)
- `git diff --stat` shows only the expected files touched.
- Baseline build stays GREEN after all three (parent re-runs the gradle build).
- Settings still exposes Make-Home / Revert / Open-System-Settings AND the new
  Matrix/Single-Row rows; home-switch rows unchanged.
- Continue Watching sits beneath All Apps in matrix mode.
- Single-row mode renders a bottom-pinned, recency-sorted app shelf.
- Clock shows 12h or 24h per the device setting.
- No changes to `HomeSwitcherImpl`, `BootReceiver`, `AndroidManifest.xml`.

## Rollback
`git status` / `git diff` → revert the four touched files + delete new files; re-run the
build. Device lockout (if any) → `scripts/restore-google-home.sh`.
