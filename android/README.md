# Print Customizer (Android)

A native Android app (Kotlin + Jetpack Compose) that designs 3D-printable parts
from a text prompt. Describe what you want ("a wall hook for a 30 mm garden
hose with two M4 screw holes"), and Claude designs it as a parametric model.
The app shows it in 3D, gives you a slider for every dimension, and exports an
STL for your slicer (Bambu Studio, ElegooSlicer, OrcaSlicer…) or OpenSCAD
source for this repo's `models/` folder.

## How it works

1. **Prompt → design.** The app sends your prompt to the Claude API
   (`claude-opus-5-5`, adaptive thinking at high effort, streamed). Structured
   outputs constrain the reply to a JSON design format
   (`design/DesignGenerator.kt` holds the schema and the system prompt):
   - named **parameters** with ranges (the sliders),
   - **derived** values and **checks** (e.g. "the opening must be narrower than
     the cable"),
   - a flat list of CSG **nodes**: `cube`, `rounded_cube`, `cylinder`,
     `sphere`, `extrude` (a 2D outline), `union`, `difference`,
     `intersection`, `translate`, `rotate`, `scale`, `mirror`. Every size is an
     expression over the parameters, like `hose_d / 2 + wall`.
2. **Design → mesh.** The app evaluates the expressions and runs the CSG on
   the phone (`geometry/Csg.kt`, a BSP-tree engine), so moving a slider
   rebuilds the part without calling Claude again.
3. **Check and repair.** If the design doesn't build (a bad expression, an
   empty result), the app sends the error back to Claude once to fix it.
4. **Change it.** "Change this one" sends the current design and your slider
   values with a new instruction ("make it 10 mm taller and add a third
   hook"), and keeps your settings where they still apply.

Designs are saved on the phone. A built-in cable clip is included as an
example that needs no API key.

### API key

Designs are generated with your own Claude API key, billed to your Anthropic
account. Create one at [platform.claude.com](https://platform.claude.com)
(API keys), then tap **API key** in the app. The key is stored in the app's
private storage, and requests go straight from the phone to the Claude API.

A design typically takes one to three minutes.

### Exports

- **STL**: open in your slicer and print.
- **OpenSCAD**: a `.scad` file with the parameters at the top, matching
  the repo's conventions. Put it in `models/<name>/<name>.scad` and
  `make` builds it. The app's mesh and OpenSCAD's render of the export match
  (checked in the tests).

The CSG output can contain tiny T-junctions where faces meet. Slicers repair
these automatically, but a strict mesh checker may flag them.

## Build

Needs JDK 17+ and the Android SDK (platform 35, build-tools 35.0.0). Android
Studio installs both; open this `android/` folder in it and press Run.

From the command line:

```sh
cd android
echo "sdk.dir=/path/to/Android/sdk" > local.properties   # skip if ANDROID_HOME is set
./gradlew testDebugUnitTest     # expression, CSG and design tests
./gradlew assembleDebug         # → app/build/outputs/apk/debug/app-debug.apk
```

Install the APK with `adb install app/build/outputs/apk/debug/app-debug.apk`, or
copy it to the phone and open it (allow installs from that source when asked).
Requires Android 8.0 or newer.

### Trying the generator without a phone

`LiveGenerationTest` calls the real API (it costs money), so it's skipped unless
a key is set:

```sh
ANTHROPIC_API_KEY=sk-ant-... DESIGN_PROMPT="a bracket for a 25 mm pipe" \
  ./gradlew testDebugUnitTest --tests '*LiveGenerationTest*'
```

It writes `design.json`, `design.scad` and `design.stl` to
`app/build/test-output/live/`.

## Code map

| Path | What |
|---|---|
| `design/DesignGenerator.kt` | Claude API call, JSON schema, system prompt, repair retry |
| `design/Design.kt` | Design format: parsing, building, checks, OpenSCAD export |
| `design/Expr.kt` | Expression evaluator (OpenSCAD-like, degrees) |
| `design/DesignStore.kt` | Saved designs and the API key |
| `geometry/Csg.kt` | CSG engine and primitives |
| `models/CableClip.kt` | Built-in example, a port of `models/example/example.scad` |
| `render/ModelView.kt` | OpenGL preview |
| `ui/CustomizerScreen.kt` | The screen |
