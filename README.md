# Weather Forecast — Diorama

A weather app whose background is a **3D miniature low-poly diorama** of a city's
landmarks on a floating island that reacts to live weather: sun and shadows by day,
lit windows and stars by night, plus rain, snow, fog, drifting clouds, lightning,
wind-swayed trees, and a rainbow after showers. Live data comes from the public
**Open-Meteo** API (no key required), with a deterministic synthetic fallback so it
never looks broken offline.

This repo has two parts that share the **same** scene:

- **[`index.html`](index.html)** — the self-contained web app (Three.js r128 + scene +
  postprocessing, all inlined; no build step, no network needed to load). Open it in a
  browser, or host it as a static site (it's a single file).
- **[`android/`](android/)** — an Android Studio project that draws the same scene
  full-bleed in a `WebView` with a native Jetpack Compose overlay (search, units,
  forecast), and also ships it as a home-screen **live wallpaper**. See
  [`android/README.md`](android/README.md) for build details.

## Features

- **Auto-detects your location** (coarse) and opens on your city; or search any city
  with type-ahead autocomplete.
- **Current conditions + next-12-hour strip + 7-day forecast** (tap a day to preview it).
- **°C/°F · km/h/mph** toggle; remembers your last city; caches the last forecast.
- Hand-built landmarks for Mumbai, Agra (Taj Mahal), Delhi (India Gate), Hyderabad
  (Charminar), Paris, London, Tokyo, New York, San Francisco, Sydney, Dubai, Rio,
  Rome (Colosseum), Seattle (Space Needle), and Singapore (Marina Bay Sands); any other
  city gets a deterministic generated skyline.
- The sun's arc follows the location's real sunrise/sunset; optional real bloom on
  capable devices (`?bloom=on`).
- Pauses its WebGL loop when hidden (battery) and respects `prefers-reduced-motion`.

## Run the web app

It's a single static file — just open `index.html`. For geolocation (which browsers
only allow over `https`/`localhost`), serve it locally:

```bash
# from the repo root
python -m http.server 8000
# then open http://localhost:8000/
```

Or deploy `index.html` to any static host (GitHub Pages, Netlify, etc.).

## Build the Android app

Open the `android/` folder in Android Studio (Giraffe or newer), let it sync, and run.
Toolchain: AGP 8.5.2, Kotlin 1.9.24, compileSdk 34, minSdk 24. Permissions: `INTERNET`
(weather) and optional coarse `LOCATION`. See [`android/README.md`](android/README.md).
