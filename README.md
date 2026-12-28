# SMflix Android

Native Android rebuild of SMflix using Kotlin and Jetpack Compose.

## Project direction
- Preserve the supplied `SMflix-UI-` reference as the source of truth for layout, visual styling, sections, settings and interactions.
- Reimplement the UI natively; do not embed the HTML in a WebView.
- Use MVVM, lifecycle-aware state, Room, DataStore, Coil and AndroidX Media3 as features are integrated.
- Keep network and database work off the main thread and verify performance on real devices.

## Current foundation
- Android application module: `:app`
- Language: Kotlin
- UI: Jetpack Compose + Material 3
- Initial application ID: `com.smflix.android`
- Minimum Android: API 26
- Compile/target SDK: 35

## Build
Open this repository in the current stable Android Studio, allow Gradle sync, then run the `app` configuration. A GitHub Actions workflow is included to build a debug APK.

## Reference
The original UI reference is maintained separately at https://github.com/sufism930-bit/SMflix-UI- . Keep that repository unchanged.
