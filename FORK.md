# M3 Home × RELaunch (Merged Edition)

A fork of [`saranshma/m3-home`](https://github.com/saranshma/m3-home) that merges the power-user features, settings organization, and live previews from [`SYNLiquify/RELaunch`](https://github.com/SYNLiquify/RELaunch) directly into M3 Home's **Material 3 Expressive** Android TV launcher — plus new features and performance optimizations built on top.

## What's Merged & Added

### Home & Discovery
- **Rotating Cinemeta / Nuvio Suggestions Hero** (`M3Data.cinemetaSuggestions`, `M3Home`) — Daily deduplicated popular movie & series suggestions from Cinemeta with full-bleed backdrops, transparent Metahub logos, ratings, genres, and `Play` buttons opening Nuvio, automatically excluding titles you're already watching.
- **Compact Continue Watching Row Underneath "Your apps"** (`M3Home`) — Sleek 16:9 full-bleed thumbnail cards with subtle bottom gradient scrim, episode & time-remaining line, live `ContentObserver` refresh, and zero bulky bottom boxes.
- **Animated Material 3 Expressive Wavy Progress Bar** (`M3Home.WaveProgress`) — Flat rounded pill when unfocused; smoothly blooms into a high-res anti-aliased flowing sine wave on hover/focus with tapered caps and an M3E trailing stop dot.
- **Adaptive Thumbnail Colors** (`M3Home`, `M3Data`) — Hovering across Continue Watching extracts and caches each thumbnail's prominent hue (`M3Style.hueOf`) and dynamically shifts the focus ring, wiggling progress wave, and Material 3 palette (debounced for locked 60fps scrolling).
- **Google Sans Flex Default Typography** (`M3Style`) — Material 3 Expressive's rounded variable font enabled by default across Home, Quick Settings, Settings, and the Screensaver.
- **Automatic Live Weather** (`M3Weather`) — Auto-locates via `ipwho.is` and pulls live Open-Meteo weather right next to the clock and Settings cog with zero setup (manual town search & °F/°C still supported).

### Quick Settings (`M3Panel`)
- **Screen Dimmer Slider Underneath Volume** (`ScreenDim`, `M3Panel`) — Material 3 Expressive thick slider (0–80%) using `HomeKeyService` / `InputKeyService` (`TYPE_ACCESSIBILITY_OVERLAY`, zero extra permissions), persisting across app switches, standby, and reboots. Left/Right adjusts smoothly; OK toggles Off ↔ last level.
- **Pinned App Shortcuts** (`PanelButtons`, `M3Panel`) — Pin up to 6 favorite apps directly inside Quick Settings as native M3 tiles.

### Two-Pane Live-Preview Launcher Settings (`M3Settings`)
- **Persistent Left Sidebar** with instant live-switching categories (`Search settings`, `Home`, `Look`, `Clock & Weather`, `Screensaver`, `Quick settings`, `Sources & Live TV`, `Storage`, `System`) and locked D-pad focus boundaries.
- **Settings Search** — Filter all settings across every category in real time and jump straight to any option.
- **Interactive Quick Settings Live Preview** — Navigate directly onto the Dimmer slider or any tile in the preview card to Hide/Show, Move earlier/later, or Remove pinned apps with an inline M3 action bar.
- **Material 3 Expressive Clock Screensaver & Live Preview** (`ClockScene`, `M3Settings`) — Google Sans Flex typography, live weather, radial ambient glow, and full customization (Drifting or 9 fixed spots, S/M/L/XL size, Date & weather toggle, Cycling / Match accent / OLED Off glow, plus one-click system activation).
- **RELaunch-Style Storage Breakdown Page** (`M3Settings`, `M3Images`) — Shows TV free storage, M3 Home total size, a color-coded segmented bar (App, Image cache, Catalogs & suggestions, Settings & runtime), granular clean-up buttons, and Android TV storage settings.
- **Clock Format** (`12-hour` / `24-hour` / `System`) in `Clock & Weather`.

### Performance Optimizations
- Raised shared `RecyclerView.RecycledViewPool` capacity to `16` per card type + `setItemViewCacheSize(6)` + `setInitialPrefetchItemCount(6)` for stutter-free horizontal and vertical scrolling.
- Debounced adaptive palette updates (`75ms`, skipping `< 8°` hue deltas) so rapid D-pad navigation stays locked at 60fps.
- Gated `WaveProgress` frame scheduling to attached/visible windows only and optimized path sampling.
- Dynamic `M3Images` RAM cache scaling up to `24 MB` on 2GB+ streaming boxes.
