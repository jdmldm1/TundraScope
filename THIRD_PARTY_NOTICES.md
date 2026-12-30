# Third-Party Notices

TundraScope's own source code is licensed under the [MIT License](LICENSE). The app uses the
libraries and data below, each under its own terms. This file does not change the license of
TundraScope's own code; follow the links for the exact terms.

## Libraries

| Library | License | Used for |
|---|---|---|
| [AndroidX Core, AppCompat, Lifecycle](https://developer.android.com/jetpack/androidx) | Apache-2.0 | Android support libraries |
| [Android for Cars App Library](https://developer.android.com/jetpack/androidx/releases/car-app) | Apache-2.0 | Android Auto screens |
| [Material Components for Android](https://github.com/material-components/material-components-android) | Apache-2.0 | UI components |
| [Kotlin coroutines](https://github.com/Kotlin/kotlinx.coroutines) | Apache-2.0 | Background work |
| [Gradle wrapper](https://github.com/gradle/gradle) | Apache-2.0 | Build only |

Tests also use JUnit 4 (EPL-1.0), Robolectric (MIT) and AndroidX Test (Apache-2.0); they are not
part of the app.

## Data

Toyota's manufacturer-specific requests and formulas are not published by Toyota. The ones used here
were written to match replies recorded from 2021 Tundras by the
[OBDb Toyota-Tundra](https://github.com/OBDb/Toyota-Tundra) project, licensed CC BY-SA 4.0. Test
fixtures in `app/src/test` reproduce some of those recorded replies.

## Artwork

The vehicle pictures in `app/src/main/res/drawable-nodpi/art_*.png` were supplied by the project
owner.

## Trademarks

Toyota and Tundra are trademarks of Toyota Motor Corporation. TundraScope is an independent project
and is not affiliated with, endorsed by or sponsored by Toyota.
