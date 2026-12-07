# Launch Box

Android TV launchbox (package `com.launchbox.tv`). Phase 1: compile-green scaffold
with the HOME intent-filter; Phase 3 adds the HomeSwitcher code path
(RoleManager → Settings fallback → HOME chooser).

> **Every shell on this machine MUST source the toolchain env first:**
>
> ```bash
> source /home/thetaxguy/launchbox-toolchain.env
> ```
>
> That file exports `JAVA_HOME`, `ANDROID_HOME`/`ANDROID_SDK_ROOT`, and a `PATH`
> that prepends JDK 17, Gradle 8.7, platform-tools and build-tools.
> `local.properties` (machine-specific `sdk.dir`) lives in the repo root and is
> intentionally gitignored — do not commit it.

## Rebuild (one-liner)

```bash
source /home/thetaxguy/launchbox-toolchain.env && cd /home/thetaxguy/projects/launchbox && gradle --no-daemon :app:assembleDebug
```

APK lands at `app/build/outputs/apk/debug/app-debug.apk`.

See `BUILD_NOTES.md` for exact tool paths, warnings, and verification evidence.
