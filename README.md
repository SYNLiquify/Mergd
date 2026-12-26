# M3 Home × RELaunch (Merged Edition)

A clean, lightweight Material 3 Expressive home screen launcher for Android TV and Google TV, combining [`saranshma/m3-home`](https://github.com/saranshma/m3-home) and [`SYNLiquify/RELaunch`](https://github.com/SYNLiquify/RELaunch).

> [!WARNING]
> **Run/uninstall `cleanyourtv` first before installing this launcher.**
> The old `cleanyourtv` launcher leaves a HOME app registered and runs a home-button accessibility service, so if both are installed at the same time they fight over the HOME intent and Home button presses.

## What it does on your TV

- **Ad-free home screen** with two layouts: **M3 Expressive** (tabbed For you / Movies / Shows / Live / Apps) or **RELaunch** (big clock + weather header, frosted bottom dock, Continue watching, and All apps grid).
- **Continue watching & rotating suggestions** with full-bleed backdrops, configurable backdrop quality (`Sharp`, `Balanced`, `Data saver`), transparent WebP title logos, adaptive thumbnail colors, and immediate thumbnail eviction when an item is removed from Continue Watching.
- **Quick Settings panel** reachable from the dedicated Quick Settings button in the top bar or the remote's Settings button, with Volume, Screen Dimmer, Now Playing, captions, sleep timer, and up to 6 pinned app shortcuts.
- **Two-pane live-preview Settings** with language-aware Settings search, Material 3 Theme Studio (with custom saved themes), Clock screensaver, and a Storage & Cache cleaner.
- **31 language packs** (with Japanese bundled and English built in), full-screen translation parity across every setting and dialog, and localized Settings search.

## Install

1. **Run/uninstall `cleanyourtv` first** if you previously installed it (so it is no longer registered as a HOME app or running its home-button service).
2. Download the release APK from the [Releases](https://github.com/SYNLiquify/m3-home/releases) page.
3. On your TV, enable **Install unknown apps** for your file manager or downloader (or install over ADB with `adb install -r <apk>`).
4. Sideload and install the APK.
5. Open **M3 Home** and set it as your default **HOME** app (via the built-in setup flow, the TV's **Settings → Apps → Default apps → Home app**, or `adb shell cmd package set-home-activity com.gathin.tvhome/.m3.M3Home`).

## Building from source

Requires JDK 17–22 and Android SDK platform 34 with build-tools 34:

```bash
cd launcher
./gradlew assembleRelease
```

See [FORK.md](FORK.md) for the full feature breakdown and upstream credits (`saranshma/m3-home`, `SYNLiquify/RELaunch`, and `Gathin23/cleanyourtv`).

## License

MIT — see [LICENSE](LICENSE). The Outfit typeface is under the SIL Open Font License (`launcher/FONT-LICENSE-OFL.txt`).
