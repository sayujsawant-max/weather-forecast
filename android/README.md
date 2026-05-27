# Weather Diorama — Android

A weather visualizer whose **background is a 3D miniature low-poly diorama** of a
city's landmarks and buildings, sitting on a little floating island that reacts to
live weather: sun and shadows by day, lit windows and stars by night, plus rain,
snow, fog, drifting clouds, and lightning. A native search box and a glassy
readout (temperature, condition, hi/lo, wind, humidity, feels-like) float on top.

On launch it **auto-detects your location** (a coarse, city-level fix) and opens on
your own city and weather; deny the permission and it falls back to **Mumbai**. It
ships with hand-built landmarks for Mumbai (Gateway of India), Agra (Taj Mahal),
Delhi (India Gate), Hyderabad (Charminar), Paris, London, Tokyo, New York,
San Francisco, Sydney, Dubai, Rio de Janeiro, Rome (Colosseum), Seattle (Space
Needle), and Singapore (Marina Bay Sands). Any other city falls back to a
deterministic generated skyline so it always shows *something* sensible. The glassy
readout also includes a **next-12-hour strip**, a **7-day forecast**, and a
**°C/°F · km/h/mph** toggle, plus type-ahead **city autocomplete**.

Weather is rendered with care: rain leaves the ground **wet and faintly reflective**
for a while, snow **accumulates** on the island and rooftops, trees **sway with the
real wind**, lit windows get a soft night **bloom**, birds drift across fair skies,
and a **rainbow** appears briefly when a shower clears into sun.

## Architecture

The 3D scene is built once in Three.js and reused two ways:

- **`app/src/main/assets/weather-diorama.html`** — a single, fully self-contained
  file (Three.js r128 + scene code + styles, no network needed to load). Open it in
  any browser to see exactly what the app renders. This is the same file the app
  uses as its background.
- **`MainActivity.kt`** — a Jetpack Compose `ComponentActivity` that draws the
  scene full-bleed in a `WebView` and overlays **native** Compose UI (search pill
  on top, weather readout on the bottom). The two layers talk over a small bridge.

```
┌─────────────────────────────┐
│  Compose overlay (native)   │  search box + weather card
│ ───────────────────────────│
│  WebView  (background)      │  Three.js diorama, ?ui=off
└─────────────────────────────┘
```

### Why a WebView background instead of file://

The page is served through `WebViewAssetLoader` at
`https://appassets.androidplatform.net/assets/weather-diorama.html`, giving it a
real `https` origin. That lets the page call the public **Open-Meteo** API
(geocoding + forecast, no API key) without being blocked by the stricter CORS
rules that apply to `file://` pages. If the network is unavailable, the scene
generates a plausible synthetic forecast so it never looks broken.

### The bridge

- **App → scene:** when the user submits a city, the activity calls
  `webView.evaluateJavascript("window.WX.setLocation(<city>)")`. `window.WX` also
  exposes `rebuildWorld(city)` to swap landmarks without refetching.
- **Scene → app:** whenever weather updates, the page calls
  `AndroidWX.onWeather(json)`; the activity parses it (`org.json`) and pushes the
  values into Compose state on the UI thread, so the native card stays in sync with
  what's on screen (including the day/night theme switch).

## Build & run

1. Open the `android/` folder in **Android Studio** (Giraffe or newer).
2. Let it sync. Toolchain targets: AGP 8.5.2, Kotlin 1.9.24, compileSdk 34,
   minSdk 24. (If you build from the command line, run `gradle wrapper` once to
   generate the wrapper JAR, then `./gradlew assembleDebug`.)
3. Run on an emulator or device with Google APIs. The only required permission is
   `INTERNET` (live weather). On first launch it also asks for **coarse location** to
   open on your city — deny it and it just starts on Mumbai.

## Using it

- It opens on your current location. Or type a city in the search box and submit —
  try `Paris`, `Tokyo`, `New York`, `Sydney`, `Dubai`, `Rio`, `Mumbai`, or anything else.
- Tap **°C / °F** (top-right) to switch units; wind switches between km/h and mph too.
- Scroll the hourly strip; the 7-day panel shows each day's hi/lo at a glance.
- Drag to orbit the island; pinch / scroll to zoom. The camera also slowly
  auto-rotates when idle.
- Leave it running across the day to watch the lighting move from day to dusk to a
  starlit night based on the location's real sunrise/sunset.

## Live wallpaper

Tap the **wallpaper icon** (top bar) to set the diorama as your home-screen live
wallpaper. Swiping between home screens gently pans the camera, and it tracks the
day's weather and lighting like the app does.

`DioramaWallpaperService` reuses the *same* `weather-diorama.html`. Because WebGL is
hardware-accelerated and renders blank to a `WallpaperService` software `Canvas`, the
service instead builds a **`VirtualDisplay` backed by the engine's `Surface`** and
shows a **`Presentation`** (a real hardware-accelerated window) hosting the WebView on
it — the Presentation composites correctly onto the wallpaper. The loop pauses in
`onVisibilityChanged(false)` to save battery, and the wallpaper mirrors your location
only if you already granted it to the app (a wallpaper can't prompt).

> Note: the VirtualDisplay + Presentation path is the pragmatic way to reuse the
> verified scene, but WebGL-through-a-virtual-display can be flaky on some OEM GPUs.
> The robust long-term option is the native OpenGL ES / Filament port below.

## Files

```
android/
├─ app/
│  ├─ build.gradle.kts
│  ├─ proguard-rules.pro
│  └─ src/main/
│     ├─ AndroidManifest.xml
│     ├─ assets/weather-diorama.html      ← the 3D diorama (also a standalone page)
│     ├─ java/com/example/weatherdiorama/
│     │  ├─ MainActivity.kt               ← Compose overlay + WebView background
│     │  ├─ DioramaWallpaperService.kt    ← live wallpaper (VirtualDisplay + Presentation)
│     │  └─ LocationUtil.kt               ← shared coarse-location helper
│     └─ res/…                            ← theme, colors, icons, strings, xml/wallpaper
├─ build.gradle.kts
├─ settings.gradle.kts
└─ gradle.properties
```

## Alternative: fully native 3D

This build deliberately reuses the verified Three.js scene as the background, which
is the fastest path to a rich, identical-everywhere result. If you'd rather render
natively (e.g. to drop the WebView), the same geometry and weather-state model port
cleanly to **SceneView/Filament** or raw **OpenGL ES** — the landmark builders,
particle fields, and day/night palette logic are all plain procedural code with no
web-specific dependencies.

## Changelog

Built on top of the original current-conditions diorama:

- **Location & data:** auto-detects your city on launch (coarse location, web
  `geolocation` / native `LocationManager`); next-12-hour strip and 7-day forecast;
  °C/°F · km/h/mph toggle; type-ahead city autocomplete; remembers the last city,
  auto-refreshes every ~20 min, and caches the last forecast for a clean offline open.
- **Live wallpaper:** `DioramaWallpaperService` renders the same scene via a
  `VirtualDisplay` + `Presentation`; swipe-to-pan parallax; pauses when hidden.
- **Realism:** wet/reflective ground after rain; snow accumulation on island + roofs;
  wind-driven tree sway; night window bloom + daytime sun-glint; drifting birds;
  post-shower rainbow. Optional real `UnrealBloomPass` (inlined, gated to capable
  devices — `?bloom=on|off` or `WX.setBloom()`).
- **Performance:** the building ring is instanced (≈3 draw calls vs. ~48); the WebGL
  loop pauses on `visibilitychange` / `onPause`; honors `prefers-reduced-motion`.
- **Landmarks added:** Taj Mahal (Agra), India Gate (Delhi), Charminar (Hyderabad),
  Colosseum (Rome), Space Needle (Seattle), Marina Bay Sands (Singapore).
