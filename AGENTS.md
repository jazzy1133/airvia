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
