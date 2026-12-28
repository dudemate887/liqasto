# Liqasto

Android app: a compass whose needle (a bottle) points to the nearest liquor store, with the distance.

- Store data: OpenStreetMap, via the free Overpass API. No account or API key.
- Your coordinates are sent to that API to find stores. Nothing else is sent or stored.

## Build and install

Needs Java 21 and the Android SDK (in `~/Android/Sdk`; its path is in `local.properties`).

    ./gradlew assembleDebug        # makes app/build/outputs/apk/debug/app-debug.apk
    ./gradlew installDebug         # builds and installs on a phone connected by USB
    ./gradlew testDebugUnitTest    # runs the tests

## Code (`app/src/main/java/com/liqasto/app`)

- `MainActivity.kt`: permission, location, sensors, and what the screen shows
- `StoreFinder.kt`: downloads stores; change `FILTER` to alter what counts as one
- `OpeningHours.kt`: works out whether a store is open
- `CompassView.kt`: draws the dial and bottle
- `Geo.kt`: compass and distance maths
