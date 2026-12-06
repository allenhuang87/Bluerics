# Contributing to Bluerics

Thank you for your interest in contributing to **Bluerics**!

## Development Setup

- **JDK:** 17
- **Android SDK:** Compile & Target SDK 35 (`platforms;android-35`, `build-tools;35.0.0`), Min SDK 26 (Android 8.0)
- **Gradle:** Use the bundled `./gradlew` wrapper (Gradle 8.14.3)

## Running Tests & Builds

```bash
# Run JVM unit tests (parsers, track matcher, AVRCP formatter, mock-server provider tests)
./gradlew testDebugUnitTest

# Build debug APK
./gradlew assembleDebug

# Build release APK
./gradlew assembleRelease
```

## Adding a New Lyrics Provider

1. Add a new entry to `LyricsProviderId` in `app/src/main/java/com/bluerics/app/model/Models.kt`.
2. Implement `LyricsProvider` (`fetchLyrics`, `search`, `fetchCandidate`) under `app/src/main/java/com/bluerics/app/provider/`.
3. Register the provider in `BluericsApplication.kt`.
4. Add unit tests using `MockWebServer` in `app/src/test/java/com/bluerics/app/ProvidersTest.kt`.

## Pull Requests

- Keep commits focused and descriptive.
- Ensure `./gradlew testDebugUnitTest assembleDebug` passes with zero errors or warnings.
- Respect upstream lyrics provider terms of use (identifying `User-Agent` and UI attribution where required).
