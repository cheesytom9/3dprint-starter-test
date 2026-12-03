# Print Customizer (Android)

A native Android app (Kotlin + Jetpack Compose) for customizing this repo's
models on your phone: pick a model, adjust its measurements with sliders,
turn the 3D preview with your finger, and export an STL to open in your slicer
(Bambu Studio, ElegooSlicer, OrcaSlicer…).

Everything runs on the phone; no OpenSCAD or network needed.

## Models

| App model | Source in this repo |
|---|---|
| Cable clip | [`models/example/example.scad`](../models/example/example.scad) |

The app doesn't run OpenSCAD. Each model is **ported to Kotlin** in
`app/src/main/java/com/printstarter/customizer/models/`, built as a stack of
horizontal slices joined into a closed mesh (`geometry/Loft.kt`). When you change
a `.scad` model, update its Kotlin port too, and vice versa.

To add a model: implement `ParametricModel`, add it to `ModelCatalog.all`, and
add a test like `CableClipTest` that checks the mesh is watertight. A model
picker appears automatically once there's more than one.

## Build

Needs JDK 17+ and the Android SDK (platform 35, build-tools 35.0.0). Android
Studio installs both; open this `android/` folder in it and press Run.

From the command line:

```sh
cd android
echo "sdk.dir=/path/to/Android/sdk" > local.properties   # skip if ANDROID_HOME is set
./gradlew testDebugUnitTest     # geometry tests: watertight mesh, dimensions
./gradlew assembleDebug         # → app/build/outputs/apk/debug/app-debug.apk
```

Install the APK with `adb install app/build/outputs/apk/debug/app-debug.apk`, or
copy it to the phone and open it (allow installs from that source when asked).

Requires Android 8.0 or newer.
