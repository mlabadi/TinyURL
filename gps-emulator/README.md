# GPS Emulator (Android mock location)

An Android app that feeds a fake location to every other app on the device. It does this through
Android's mock location API, so it needs no root.

## Features

- **Fixed position**: holds the device at a chosen latitude, longitude, altitude and accuracy.
- **Route playback**: moves along a list of waypoints at a chosen speed, with correct speed and
  bearing. It can loop, driving back to the start and repeating.
- **Background updates**: a foreground service sends one fix per second, so it keeps working while
  the app you are testing is in front. The notification has a Stop button.
- **Feeds every common provider**: `gps`, `network`, the platform `fused` provider (Android 12+), and
  Google Play services' fused provider (`FusedLocationProviderClient`), which most apps use.

## Requirements

- Android 8.0 (API 26) or later. Built for API 35.
- Android Studio Ladybug (2024.2) or newer, or JDK 17+ and the Android SDK for command-line builds.

## Build and install

```bash
cd gps-emulator
./gradlew assembleDebug                      # APK: app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest                  # route math and parser unit tests
```

Or open the `gps-emulator` folder in Android Studio and press Run.

## One-time device setup

1. Enable **Developer options**: Settings > About phone > tap **Build number** 7 times.
2. Settings > System > Developer options > **Select mock location app** > **GPS Emulator**.
   The app's "Open Developer options" button takes you there.
3. The first time you press Start, allow **location** permission (the foreground service needs it)
   and **notifications** (for the Stop control).

You can do step 2 over adb instead:

```bash
adb shell appops set dev.gpsemulator android:mock_location allow
```

## Route format

One point per line, as `lat,lon` or `lat,lon,alt`. Semicolons also work as separators, and lines
starting with `#` are ignored.

```
# Downtown loop
25.197197,55.274376
25.194800,55.279600,12
25.191300,55.282100
```

The device moves between points at constant speed. Without looping, it stops at the last point
with speed 0 and keeps reporting that position until you press Stop.

## Limitations

- **Apps can tell the location is fake.** Each fix is flagged as mock: `Location.isMock()` on API 31+
  and `isFromMockProvider()` on older versions. Apps that check this flag, such as some banking,
  ride-hailing and games apps, will reject it. Only a rooted device or a modified system can avoid
  this; this app does not try to.
- **Real GPS can still leak through.** On some devices the real GNSS provider still produces fixes,
  so an app may see real and fake positions mixed. For clean tests, set Location mode to
  device-only or test on an emulator.
- **Fused provider depends on Play services.** Without Play services, for example on Huawei or AOSP
  builds, only the platform providers are mocked.
- **Very long route segments.** Points between waypoints are interpolated linearly in lat/lon. Over a
  few km the error is well under a metre, but for segments hundreds of km long, add intermediate
  points.
- **Large routes.** The route is passed to the service in an Intent, so keep it under a few thousand
  points.

## Project layout

| File | Purpose |
|---|---|
| `Route.kt` | Pure Kotlin route logic: distance, bearing, interpolation, playback, parsing. Unit-tested. |
| `MockLocationInjector.kt` | Registers test providers and pushes `Location` objects to them and to Play services. |
| `MockLocationService.kt` | Foreground service with a 1 Hz update loop, a notification, and status published as a `StateFlow`. |
| `MainActivity.kt` | Input screen, validation, permission requests, saved inputs. |

## Possible next steps

- Map picker (osmdroid or Google Maps SDK) to tap a point or draw a route.
- GPX/KML import.
- Configurable position noise for more realistic jitter.
- Quick Settings tile to start and stop.
