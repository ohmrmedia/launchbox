# Phase 6 — Per-app settings, row visibility, boot-home, layout gravity

Status: **implemented** (compile-green `:app:assembleDebug`). Baseline: branch
`phase5-settings-ui` @ `d32180f`. Rebuild:

```
source /home/thetaxguy/launchbox-toolchain.env
gradle --no-daemon :app:assembleDebug
```

## Requirements (verbatim, restated as contract)

1. **Confirm `HomeSwitcherImpl` and make boot follow Settings → Home screen.**
   The app that loads when the box powers on is the choice on the Home screen
   pane (Launch Box vs Google TV).
2. **All Apps in Settings becomes an app inspector.** Left: every launchable
   app (Play / cloud-style YouTube Music & YouTube TV if installed, newly
   downloaded, sideloaded, other loadable apps). Selecting one shows it on
   the right with per-app options:
   - Mark as a Favorite
   - Remove from Display
   - Delete App
   - Add to Continue Watching
3. **All Apps layout pane (right side, after Matrix / Single row):**
   - ☐ Show Favorites Row  *(restores the Phase-5 leftover Favorites seam)*
   - ☐ Show Continue Watching Row
   - ☐ Show YouTube Recently Uploaded
4. **Fix `YouTubeConfig`** as part of the Recently Uploaded ribbon **and**
   the YouTube app's Continue Watching per-app toggle (two different surfaces,
   one config).
5. **Continue Watching ribbon** stays; it is driven by the per-app
   "Add to Continue Watching" toggle. Newest on the left. Every opted-in
   app with recent use appears. Each card gets a **small circular app-logo
   badge** in the bottom-right of the thumbnail.
6. **Gravity.** Settings is currently bottom-justified — wrong; it must
   start from the **top**. The **home** screen is the opposite: top strip
   (wordmark + clock) stays at the top; All Apps (single row, or the
   matrix's first row) and Continue Watching sit on the **bottom** of the
   screen / background. They currently load under the banner.

---

## Current-state facts (verified in tree)

### Home / boot (the actual gap)

`HomeSwitcherImpl` is **complete and wired**. Three-tier ladder
(`RoleManager.ROLE_HOME` → default-apps Settings → `CATEGORY_HOME` chooser)
is real. Settings Home pane already writes `launchbox` prefs
`home_choice` (`1` = Launch Box, `0` = Google TV) and calls
`setHomeToLaunchBox()` / `setHomeToGoogleTv()`.

What does **not** follow that choice:

- `BootReceiver` **always** starts `LauncherActivity` on `BOOT_COMPLETED`
  / `MY_PACKAGE_REPLACED`, ignoring `home_choice`.
- The manifest does **not** register `CATEGORY_HOME` (deliberate: Onn
  firmware pins the physical HOME button to Google TV). So "home" in this
  app currently means "what opens on power-on", not "what the HOME key
  does".
- `HomeSwitcherImpl` KDoc still says the `launcherx` package is "claimed,
  not yet verified". Phase 4 recorded on-device evidence; the comment is
  stale.

**Contract for Phase 6:** Settings → Home screen is the source of truth
for **boot**. `BootReceiver` must honor `home_choice`. RoleManager stays
as the optional "true HOME" path (unchanged ladder, still never
`pm disable-user` the stock launcher — see `docs/DEVICE_RECOVERY.md`).

### All Apps settings

`panel_apps` is Matrix vs Single-row cards only. No app list, no per-app
options, no row-visibility checkboxes. Rail + detail both use
`android:gravity="bottom"` in `activity_settings.xml` (this is why
Settings hugs the bottom of the TV).

### Home rows

Phase 5 **removed** the Favorites ribbon from `buildRows()` but left
`FavoritesRepositoryImpl` wired. Continue Watching always builds; YouTube
builds only when `YouTubeConfig.hasKey()`. Matrix content is inside a
`ScrollView` added with `Gravity.TOP` and a `WRAP_CONTENT` child, so
`fillViewport` never expands and the page sits under the banner. Single-row
mode already uses `Gravity.BOTTOM` for its cluster.

### Continue Watching

`RecentAppsSource` already sorts newest-first and caps at 8. There is
**no per-app allowlist**. Cards use a two-stop gradient; `thumbnailUrl`
is usually null on this box (`android.tv.watch` is absent). No app-logo
badge. `ContinueItem` has no `packageName` / icon field.

### YouTubeConfig (known defects)

| Defect | Where |
|--------|--------|
| Settings reads `launchbox` / `youtube_api_key`; loader reads `launchbox_prefs` | `SettingsActivity.refreshYouTube` vs `YouTubeConfig.PREFS` |
| `setApiKey()` has no Settings UI ("call this later") | `YouTubeConfig.kt` |
| Empty channels: KDoc says trending; impl returns empty and hides the row | `YouTubeRepositoryImpl.loadVideos` |
| `videoId` read at playlist-item top level (API nests it under `contentDetails` / `snippet.resourceId`) | `YouTubeRepositoryImpl` |
| Thumbnails: `optString("high")` on a JSON **object** that has `url` | `YouTubeRepositoryImpl.thumbnailUrl` |
| No `INTERNET` permission | `AndroidManifest.xml` |
| `youtube_enabled` is read, never written | Settings |
| Leftover `Bundle.dummy()` | `YouTubeConfig.kt` |

---

## Architecture

### New shared seams (create once, both Activities import)

`app/src/main/java/com/launchbox/tv/ui/HomeRows.kt` — visibility prefs,
same pattern as `AllAppsMode`:

```
object HomeRows {
  const val PREFS = "launchbox"           // ONE prefs file for the whole app
  const val KEY_FAVORITES  = "row_favorites"     // default false (matches Phase 5)
  const val KEY_CONTINUE   = "row_continue"      // default true
  const val KEY_YOUTUBE    = "row_youtube"       // default true (row still needs a key)
  fun showFavorites(p: SharedPreferences): Boolean
  fun showContinue(p: SharedPreferences): Boolean
  fun showYouTube(p: SharedPreferences): Boolean
}
```

`app/src/main/java/com/launchbox/tv/data/appsettings/AppSettingsRepository.kt`
— per-package flags, one prefs file `launchbox_app_settings`:

```
interface AppSettingsRepository {
  fun isFavorite(pkg): Boolean          // delegates to FavoritesRepository
  fun setFavorite(pkg, on)
  fun isHidden(pkg): Boolean            // "Remove from Display"
  fun setHidden(pkg, on)
  fun isContinueEnabled(pkg): Boolean   // "Add to Continue Watching" — OPT-IN, default false
  fun setContinueEnabled(pkg, on)
  fun canUninstall(pkg): Boolean        // false for system / updated-system
  fun uninstall(activity, pkg): Boolean // ACTION_DELETE; no-op + toast if !canUninstall
}
```

Hidden packages are filtered in `AppsRepositoryImpl.loadApps()` /
`loadAppsByRecency()` so the **home** grid/shelf never shows them.
Settings' app list shows them anyway (greyed / tagged "Hidden") so the
user can un-hide.

Continue Watching **allowlist** (opt-in): `ContinueWatchingRepositoryImpl`
keeps the existing source ladder (TV provider → recent apps → setup card)
then **drops any item whose `packageName` is not continue-enabled**.
Newest-left sort stays (`lastForeground` DESC). Drop the `RIBBON_MAX_ITEMS = 8`
cap so every opted-in app with a recency timestamp appears.

### App enumeration for Settings

New `AppsRepository.loadAppsForSettings(): List<AppEntry>` (default =
`loadApps()` so stubs keep compiling):

- Union of `CATEGORY_LAUNCHER` + `CATEGORY_LEANBACK_LAUNCHER` (same as
  today) **plus** `getInstalledApplications()` entries that have a
  resolvable launch intent — this is how sideload and "only leanback"
  apps both show up.
- Do **not** exclude YouTube TV / YouTube Music / Play Store.
- Still exclude `com.launchbox.tv` itself and the stock launcher
  (`launcherx`) from the *home* grid; Settings list may show Play Store
  but not Launch Box.
- Refresh on `SettingsActivity.onResume` so a just-installed / sideloaded
  app appears without restarting.

Cloud-not-installed titles (Play "watch from cloud" that are not on disk)
cannot be listed without a Play API. Out of scope: if YouTube Music /
YouTube TV **are installed**, they appear like any other app.

### YouTubeConfig (single source of truth)

- Prefs file **must** be `launchbox` (same as Home / AllAppsMode), keys
  `youtube_api_key` and `youtube_channels`. Delete the `launchbox_prefs`
  split. Settings and the ribbon both go through `YouTubeConfig`.
- Add `INTERNET` to the manifest.
- Parse `contentDetails.videoId` (fallback `snippet.resourceId.videoId`).
- Parse `thumbnails.high.url` (then medium, then default).
- Empty channel list: **trending fallback** via
  `videos?chart=mostPopular&regionCode=` from `Locale`, as the KDoc already
  promised. Any HTTP/JSON miss → empty list (row stays hidden).
- Settings YouTube pane: status + paste-key field (leanback `EditText`,
  D-pad, no mouse) + optional channels field + the same
  "Show YouTube Recently Uploaded" checkbox is **not** duplicated here
  (it lives under All Apps). YouTube pane is config; All Apps pane is
  visibility.
- Remove `Bundle.dummy()`.
- YouTube **the app** (`com.google.android.youtube.tv` /
  `com.google.android.youtube.tvmusic` etc.) is a normal Settings-list
  entry with its own "Add to Continue Watching" flag. That flag does
  **not** replace the Recently Uploaded ribbon.

### Continue card badge

Extend `ContinueItem` with `packageName: String?` and keep
`thumbnailUrl`. `ContinuePresenter`:

- Child `[1]` stays the screenshot (URL, else app banner/icon rasterized
  as a wide crop, else today's gradient).
- New child: circular `ImageView` (≈32 dp), `Gravity.BOTTOM|END`,
  8 dp inset, white 1 dp ring, app icon from `PackageManager`.
- Index-based `getChildAt(n)` in bind/unbind **must** be updated for the
  extra child (today `[0]` glow, `[1]` thumb, `[2]` info, `[3]` × chip).

### Layout gravity

**Settings (`activity_settings.xml`):** change both the rail column and
the detail column from `android:gravity="bottom"` to
`android:gravity="top"`. Title + first rail row start at the top safe
area. Do not change rail width or focus model.

**Launcher home:**

```
┌─────────────────────────────────────────┐
│  Launch Box          ⚙  👤  Gemini  3:41 │  ← top strip (unchanged)
│                                         │
│           (background / empty)          │
│                                         │
│  [Favorites row, if enabled]            │
│  [YouTube Recently Uploaded, if on+key] │
│  [Continue Watching, if enabled]        │
│  [All Apps: shelf OR matrix first row]  │  ← bottom of screen
└─────────────────────────────────────────┘
```

- `content_frame` cluster: `Gravity.BOTTOM`, bottom margin =
  `screen_pad_v`.
- Vertical order **inside the cluster, top → bottom of TV:** Favorites
  (optional) → YouTube (optional) → Continue Watching (optional) →
  **All Apps last** (closest to the bezel).
- **Single-row mode:** one recency shelf, that last row.
- **Matrix mode:** the matrix is built so its **first** 6-tile row is
  the bottom-most All Apps row (the dock). Extra chunks stack **upward**
  (chunk 2 above chunk 1). If the cluster is taller than the viewport,
  wrap in a `ScrollView` whose child is `MATCH_PARENT` height with
  `Gravity.BOTTOM` (today's bug is `WRAP_CONTENT`, which pins to the
  top). Initial focus: first tile of that bottom All Apps row.
- Top strip + not-home banner stay `Gravity.TOP`. They never share the
  bottom cluster.

---

## Settings UI (All Apps category)

When the All Apps rail row is focused / selected, the detail pane is a
**nested two-pane** (still inside the existing right column — do not
steal the category rail):

```
 category rail (unchanged) │  app list (A→Z)     │  inspector
 Home                      │  Netflix            │  Matrix — 6 per row
 All Apps  ◀ focused       │  Peacock     ◀      │  Single row — bottom shelf
 Clock                     │  YouTube            │  ☐ Show Favorites Row
 YouTube                   │  YouTube Music      │  ☐ Show Continue Watching Row
 About                     │  YouTube TV         │  ☐ Show YouTube Recently Uploaded
                           │  …sideload…         │  ────────────────────────────
                           │                     │  [Peacock icon]  Peacock
                           │                     │  ☐ Mark as a Favorite
                           │                     │  ☐ Remove from Display
                           │                     │    Delete App          (row)
                           │                     │  ☐ Add to Continue Watching
```

- App list: `VerticalGridView` or a focusable `LinearLayout` in a
  `ScrollView` (match existing settings rows: white-fill focus, Google
  Sans). Include hidden apps with a trailing "Hidden" tag.
- Inspector **always** shows layout + the three row checkboxes at the
  top (requirement 3). Per-app block appears when an app list row has
  focus / is selected.
- Checkboxes are leanback option rows with a check indicator (reuse
  `settings_selected_tag` / a check drawable) — not `android.widget.CheckBox`.
- **Delete App:** `ACTION_DELETE` / `package:` URI. If `canUninstall` is
  false (system app), the row is visible but disabled with subtitle
  "System app". Success returns to Settings on resume; list refreshes.
- **Remove from Display:** hides from home only; does not uninstall.
- Selecting Matrix / Single still writes `AllAppsMode.KEY`. Launcher
  already rebuilds in `onResume` when the mode changes — keep that.

Focus: D-pad LEFT from the inspector returns to the app list; LEFT from
the app list returns to the category rail. UP/DOWN stay inside the
current column. Wire `nextFocusLeft` / `nextFocusRight` in code (the
Phase 5b leftover).

---

## Task split (disjoint file ownership)

### Workstream A — DATA

Files: `Repositories.kt`, `Models.kt` (`ContinueItem.packageName`),
`apps/AppsRepositoryImpl.kt`, `continuewatching/ContinueWatchingRepositoryImpl.kt`,
`continuewatching/RecentAppsSource.kt`, `favorites/FavoritesRepositoryImpl.kt`
(reuse, don't fork), **new** `appsettings/AppSettingsRepository.kt` + impl,
`youtube/YouTubeConfig.kt`, `youtube/YouTubeRepositoryImpl.kt`,
`LaunchBoxApp.kt` (wire the new repo), `AndroidManifest.xml` (`INTERNET`
only).

Must not touch launcher/settings layouts.

### Workstream B — SETTINGS UI

Files: `res/layout/activity_settings.xml`, `ui/settings/SettingsActivity.kt`,
`res/values/strings.xml`, `res/values/dimens.xml` (new inspector dims only),
**new** `ui/HomeRows.kt`, drawables for check indicator if needed.

- Flip settings gravity to **top**.
- Nested All Apps inspector as specified.
- Home pane: keep Make / Revert; add a one-line status
  "On boot: Launch Box | Google TV" driven by `home_choice` **and**
  `isLaunchBoxHome()` so the user can see both boot-choice and role.
- YouTube pane: bind to `YouTubeConfig` (paste key + channels).
- Must not touch `LauncherActivity.kt`.

### Workstream C — LAUNCHER + BOOT + CARDS

Files: `ui/launcher/LauncherActivity.kt` (`buildRows`, `buildMatrix`,
`addShelf`, `addContinueBlock`, `addYouTubeBlock`, `ContinuePresenter`),
`BootReceiver.kt`, `home/HomeSwitcherImpl.kt` (KDoc only — no ladder
change).

- `BootReceiver`: if `home_choice != 1`, return without starting
  Launch Box. (Google TV then remains whatever the system shows at
  boot / HOME.)
- Rebuild home cluster `Gravity.BOTTOM` with the row-order and matrix
  first-row-at-bottom rules above. Honor `HomeRows` + hidden apps +
  continue allowlist.
- Restore Favorites ribbon **only** when `HomeRows.showFavorites`.
- Continue badge + newest-left (already sorted; verify after allowlist
  filter).
- Must not touch settings XML.

---

## HomeSwitcher confirmation (Workstream C, first commit)

Record in this file after device probe (do not guess):

```
adb -s <D> shell dumpsys role | grep -iA2 ROLE_HOME
adb -s <D> logcat -d | grep 'HomeSwitcher'
```

Expected: `GOOGLE_TV_PACKAGE` stays `com.google.android.apps.tv.launcherx`;
rewrite the "not yet verified" KDoc to the Phase-4 evidence date. No
constant change unless the probe disagrees.

Boot test plan:

1. Settings → Home → Make Launch Box → reboot → Launch Box is first
   foreground activity.
2. Settings → Home → Revert to Google TV → reboot → Launch Box does
   **not** auto-start (BootReceiver no-op). Google TV / OEM home is
   what the user sees.
3. Never `pm disable-user` launcherx.

---

## Acceptance

- `gradle --no-daemon :app:assembleDebug` GREEN.
- Settings opens from the **top**; category rail and Home pane are
  immediately visible without scrolling up.
- Home screen: top strip at top; All Apps (shelf or matrix first row)
  and Continue Watching sit on the bottom edge; upper area is empty
  (ready for a later background asset).
- All Apps settings lists sideload + YouTube Music/TV if installed;
  per-app Favorite / Hide / Delete / Continue persist across process
  death.
- Favorites row appears on home iff the new checkbox is on; Continue
  and YouTube rows likewise.
- Continue row: only opted-in apps, newest left, circular app logo
  badge on each card.
- YouTube ribbon: one prefs file, real `videoId` + thumbnail URL,
  `INTERNET` declared, trending fallback when no channels.
- Boot follows Home screen choice (both directions).

## Rollback

`git checkout --` the touched files + delete `HomeRows.kt` /
`appsettings/*`. Device lockout → `scripts/restore-google-home.sh`.

## Non-goals

- Background video (`assets/BGD-*`) — collected, not in this phase.
- Play Store "cloud not installed" catalog.
- Making Launch Box a `CATEGORY_HOME` handler (firmware-pinned HOME
  button stays Google TV).
- Fragments, new Gradle deps, Glide/Coil.
