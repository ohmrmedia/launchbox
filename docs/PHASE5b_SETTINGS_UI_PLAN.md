# Phase 5b — Google-TV-style Settings page (redesign + "All Apps not selectable" fix)

## Problem (user report 2026-12-11)
> "al apps is not a selectable choice in the settings page. lets take this opportuni
ty to tweak the ui of the settigns page. can we adopt the same ui that the default
settings page uses? font, colors, page style and splitscreen navigation/"

### Root cause of "not selectable" (VERIFIED by code read)
`activity_settings.xml` hard-codes the section labels / info rows to
`android:clickable="false" android:focusable="false"`:
- `settings_section_allapps` (lines 102-116) — the "All Apps layout" label
- `settings_section_youtube` (lines 166-178)
- `settings_section_about` (lines 189-198)
On a D-pad/remote, a `focusable="false"` view **can never receive focus → can never
be selected**. Also the Matrix/Single rows are plain `TextView`s styled as a flat
list with no selection affordance — on a TV they read as non-interactive labels.
Combined with "flat single sheet" styling (no left-right navigation), the page does
not match the Google TV default settings experience.

### Goal
Rebuild `SettingsActivity` to match the **Google TV default settings page**:
- **Two-pane "splitscreen" navigation** — left **category rail** + right **detail pane**.
- **Google TV palette** (reuse the approved 8-color brand palette already in colors.xml)
  and **Google Sans** typeface (already the app default — keep/verify).
- Every category and every option is a **first-class focusable + selectable** target.
- **All Apps layout** becomes a proper category whose detail pane lists **Matrix** and
  **Single row** as **selectable option cards** with a clear selected-state indicator.
- Preserve all Phase-5 home-switch + All-Apps behavior + YouTube ribbon + About.

## Design

### Layout (`activity_settings.xml`) — two-pane
Horizontal root on a Google-TV dark surface:
- **Left rail** (`settings_rail`, fixed width ~300dp): vertical column of **category
  cards**, each `focusable` + `clickable`, focus highlight = solid white fill +
  inverted text (existing `row_focus` / `lb_row_text` brand focus model). Categories:
  1. **Home screen**  (icon_home)
  2. **All Apps layout**  (grid/app icon)
  3. **Clock & Time**  (clock icon)
  4. **YouTube**  (play icon)
  5. **About**  (info icon)
- **Right detail pane** (`detail_container`, fills remaining width): a `FrameLayout`
  with one **detail panel** per category. Only the panel matching the focused rail
  category is `VISIBLE`; the rest `GONE`. Focus moves left/right between rail and the
  active panel; up/down within the rail; up/down within the panel.

### Detail panels
- **panel_home**: status info row (current = LaunchBox/GoogleTV) + selectable options:
  "Make Launch Box the home screen", "Revert to Google TV", "Open Google Settings".
- **panel_allapps** (THE FIX): two **option cards**:
  - **Matrix — 6 per row** (subtitle "6 tiles per row")
  - **Single row — bottom shelf** (subtitle "One shelf along the bottom")
  - The active mode shows a filled **radio dot** + bold label + white stroke card.
  - Selecting one writes `AllAppsMode` pref + `refreshModeRows()` + `finish()`.
- **panel_clock**: info row showing current **12h / 24h** (from
  `DateFormat.is24HourFormat(this)`) + "Change in system settings" option (opens
  system date/time settings).
- **panel_youtube**: ribbon status row (On / Off / No key yet) + paste-key hint.
- **panel_about**: version + package + build rows (informational).

### Focus / traversal model (robust, deterministic)
- `settings_rail` cards: each has `setOnFocusChangeListener`; when a card gains
  focus, show its panel, hide the others, and `requestFocus()` the panel's anchor
  option (for All Apps, the currently-selected option).
- Option cards: when focused, ensure their panel is visible.
- Left/right traversal via `android:nextFocusLeft`/`nextFocusRight` wiring in code
  (rail card N ↔ panel N anchor), with up/down staying inside a pane.
- This gives the classic leanback/Google-TV splitscreen: remote LEFT/RIGHT switches
  pane, UP/DOWN scrolls within.

### Resources to add
- **colors**: `settings_rail_bg`, `settings_detail_bg`, `settings_card`,
  `settings_card_focus`, `settings_card_selected`, `settings_selected_dot`.
  (Derive from the approved `gtv_*` palette; no new brand colors.)
- **dimens**: `settings_rail_w`, `settings_rail_row_h`, `settings_rail_pad`,
  `settings_rail_icon`, `settings_rail_text`, `settings_detail_pad`,
  `settings_detail_label`, `settings_option_sub`, `settings_panel_gap`,
  `settings_option_min`, `settings_radio`.
- **strings**: category labels (`settings_cat_*`), option subtitles
  (`settings_mode_*_sub`), `settings_selected`, clock rows, rail hints.
- **drawables**: `settings_card_default.xml` (translucent fill + 2px grey stroke),
  `settings_card_focus.xml` (white fill), `settings_card_selected.xml` (fill + white
  stroke), `settings_card_selector.xml` (focused→white, selected→stroke, else
  default), `ic_settings_radio_dot.xml` (filled circle), rail category icon vector
  reuses existing `ic_*` where present.
- **theme**: `Theme.LaunchBox` already sets Google Sans + dark `lb_bg`; verify the
  settings window inherits it and add `windowBackground` = `settings_detail_bg`.

## Behavior contract (must not regress)
- Home-switch rows + system-settings intent **unchanged** (Phase-4/5).
- All Apps: `AllAppsMode.KEY` pref written on selection; `refreshModeRows()` keeps
  the selected-state indicator in sync.
- YouTube ribbon + About text **unchanged** (Phase-4/5).
- Clock info reflects system 12/24h (Phase-5 R5).

## Verification
- `gradle :app:assembleDebug` → **BUILD SUCCESSFUL**.
- `adb install -r app-debug.apk` → Success; sha1 LOCAL == INSTALLED.
- Launch app; open settings via D-pad (UP → RIGHT → gear → OK) **or** have the user
  (remote) open it and confirm:
  1. Left rail present with 5 categories, focus + white-fill highlight.
  2. All Apps layout → **Matrix** and **Single row** are **both focusable and
     selectable**; selected one shows radio dot + bold + white stroke.
  3. Selecting Single row changes the launcher to the bottom shelf (recency order).
  4. Home screen / Clock / YouTube / About panels render + select.
  5. Google-TV look: dark surface, Google Sans, white-fill focus, left/right traversal.

## Non-goals / constraints
- No new runtime dependencies; no fragments (AppCompat leanback only).
- No secrets; no `keyevent 23`; HOME-role switch is a firmware-locked box caveat
  (unchanged — surfaced honestly to the user).
- Leave changes uncommitted for user REVIEW.
