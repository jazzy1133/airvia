# Instructions for AI coding agents

## Build and test

Use **Gradle** (the wrapper in the repo root). Do not use `build.sh`,
`build-gradle.sh` or anything under `scripts/` — those are the maintainer's
manual release-gate build, not the contributor workflow.

Requirements: JDK 17+ and the Android SDK (platform 34, build-tools 34.0.0).
Set `JAVA_HOME` and `ANDROID_HOME` if they are not already in your environment.

```sh
./gradlew assembleDebug          # debug APK (debug-signed, installable with adb)
./gradlew testDebugUnitTest      # JUnit port of the self-tests (app/src/test/kotlin/selftests/)
./gradlew lintDebug              # lint
```

Release builds (`assembleRelease`) are signed only when `AIRVIA_KEYSTORE`,
`AIRVIA_KEYSTORE_PASSWORD` and `AIRVIA_KEY_ALIAS` are set; otherwise the APK is
unsigned.

## Self-tests

New self-tests go in `app/src/test/kotlin/selftests/` (unique `package
selftests.<name>`, one call in `SelfTests.kt`). `tests/` is the maintainer's
manual harness; keep a test's copy there in sync only if you touch it.

## UI and design

Read [DESIGN.md](DESIGN.md) before changing any screen, theme, text or layout. It records the app's design system (tokens plus rationale) in the [design.md](https://github.com/google-labs-code/design.md) format.

- Use stock Material 3 components and `MaterialTheme` / `LocalStatusColors` tokens. Don't hard-code colors or add custom controls.
- Developer mode adds content only. It must not restyle screens.
- When a design decision changes, update DESIGN.md in the same change, then run `npx @google/design.md lint DESIGN.md`.
