# BUILD_NOTES — Launch Box (Phase 1)

Date: 2026-11-26 (America/Los_Angeles). Build host: Ubuntu 26.04.1, 16 cores,
~2.3 GiB free RAM → all Gradle memory capped in `gradle.properties`
(`-Xmx1280m -XX:MaxMetaspaceSize=512m`, `org.gradle.workers.max=4`,
`org.gradle.daemon=false`, `org.gradle.parallel=true`).

## Toolchain (all under /home/thetaxguy, no sudo)

| Component      | Version                | Path |
|----------------|------------------------|------|
| JDK 17 Temurin | 17.0.21.1 (2026-11-17) | `/home/thetaxguy/.local/jdk17` |
| Gradle         | 8.7                    | `/home/thetaxguy/.local/gradle-8.7/bin/gradle` |
| Android SDK    | cmdline-tools `latest` | `/home/thetaxguy/android-sdk/cmdline-tools/latest/bin/sdkmanager` |
| platform       | android-34             | `/home/thetaxguy/android-sdk/platforms/android-34/android.jar` |
| build-tools    | 34.0.0 (aapt/aapt2 v0.2-10229193) | `/home/thetaxguy/android-sdk/build-tools/34.0.0` |
| platform-tools | current                | `/home/thetaxguy/android-sdk/platform-tools` |
| AGP / Kotlin   | 8.4.2 / 1.9.24         | resolved from plugins.gradle.org / Maven Central |

Env file: `/home/thetaxguy/launchbox-toolchain.env` (exports `JAVA_HOME`,
`ANDROID_HOME`, `ANDROID_SDK_ROOT`, prepends `PATH` with jdk17/bin,
gradle-8.7/bin, platform-tools, build-tools/34.0.0).

## Rebuild (one-liner)

```bash
source /home/thetaxguy/launchbox-toolchain.env && cd /home/thetaxguy/projects/launchbox && gradle --no-daemon :app:assembleDebug
```

APK lands at `app/build/outputs/apk/debug/app-debug.apk` (verified 2026-11-26:
4,323,241 bytes / ~4.1 MiB, 4 dex files,
sha256 `3eba44bc7e11ebce09de574f11ae8c754eda07d5e9afd0973e4993d37ddee864`,
`platformBuildVersionCode='34'`, `application-debuggable`).

## Verified gates (2026-11-26)

1. `gradle --no-daemon :app:assembleDebug` → `BUILD SUCCESSFUL in 22s`
   (log `/tmp/launchbox-build8.log`).
2. APK exists: `app/build/outputs/apk/debug/app-debug.apk`.
3. aapt: `package: name='com.launchbox.tv'`; binary manifest
   (strings of in-APK `AndroidManifest.xml`) contains
   `com.launchbox.tv.ui.launcher.LauncherActivity` + `android.intent.action.MAIN`
   + `android.intent.category.HOME` + `android.intent.category.DEFAULT`.
   badging shows the AOSP TV-launcher signature
   `provides-component:'launcher'` / `main` (identical pattern to the AOSP
   `com.android.tv.settings` badging output) — see deviation note below.
4. `java -version` → 17; android.jar + aapt present at the paths above.
5. Env file present with correct export lines.
6. Git tree dirty, NO commits/branches/stages created.

## Workarounds / deviations from spec (deliberate, recorded)

- **leanback version:** spec said `androidx.leanback:leanback:2.1.0`, but no
  2.x exists on Google Maven (latest stable 1.2.0). leanback **1.2.0's** AAR
  metadata requires compileSdk 35 / AGP ≥ 8.6, so with the pinned
  AGP 8.4.2 + compileSdk 34 it fails `checkDebugAarMetadata`.
  **Used `1.1.0-rc02`** — highest leanback without aar-metadata constraints,
  old metadata-free transitive deps. If Phase 2/3 needs a 1.2.0+ API, bump
  compileSdk to 35 + AGP 8.6+ instead.
- **`android:leanback="true"` removed from the activity.** Verified it is not
  a framework attribute: zero matches in android-34 `attrs.xml` /
  `attrs_manifest.xml` and in the leanback AAR values, so aapt2 hard-errors on
  it (this is a relic of old blog posts, not a real framework attr).
  Leanback is declared the supported way: `uses-feature
  android.software.leanback` (required=true) + the androidx.leanback library.
  (Attempted `aaptOptions.additionalParameters("--warn-manifest-validation")`
  first — AGP 8.4.2 forwards that flag to aapt2 **compile** only, not link, so
  it couldn't demote the link-time error; reverted.)
- **`android:leanback` badging wording:** aapt1 (`aapt dump badging`) prints
  `launchable-activity:` only for desktop LAUNCHER-category apps. For HOME TVs
  it prints `provides-component:'launcher'` + `main` — exactly matching the
  real AOSP TV Settings launcher, which is what our APK shows.
- `android.useAndroidX=true` required in gradle.properties (AndroidX deps).

## Phase 3 note — HomeSwitcher (NOT yet implemented)

Three-tier code path planned:
1. API 29+ (`Build.VERSION.SDK_INT >= Q`): `RoleManager.requestRole` for
   `ROLE_HOME` (needs no runtime permission).
2. Fallback: `Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS` to let the user
   pick the default Home app.
3. Last resort: launch `new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)`
   and let the system resolve/choose.

Phase 1 scope intentionally stops at the stub screen (centered "Launch Box"
placeholder on a black background) — no rows, welcome screen, or clock yet.
