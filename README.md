<p align="center">
  <img src="assets/wolfrium-banner.png" alt="Wolfrium, WOLF RPG player for Android" width="100%">
</p>

<p align="center">
  <img src="assets/wolfrium-logo.png" alt="Wolfrium logo" width="120">
</p>

<h1 align="center">Wolfrium: WOLF RPG player for Android</h1>

<p align="center">
  Play <b>WOLF RPG Editor</b> (Woditor, ウディタ) games natively on your phone. Free and open source.<br>
  No Windows emulation, no containers, no setup.
</p>

<p align="center">
  <a href="https://github.com/JeremyDaaxel/wolfrium/releases/latest"><b>Download the APK</b></a> ·
  <a href="https://jeremydaaxel.github.io/wolfrium/">Website</a> ·
  <a href="https://jeremydaaxel.github.io/wolfrium/es/">Español</a> ·
  <a href="https://jeremydaaxel.github.io/wolfrium/ja/">日本語</a>
</p>

<p align="center">
  <a href="https://github.com/JeremyDaaxel/wolfrium/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/JeremyDaaxel/wolfrium?label=download&color=orange"></a>
  <a href="LICENSE"><img alt="License: MIT" src="https://img.shields.io/badge/license-MIT-blue"></a>
  <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white">
  <img alt="WOLF 1, 2 and 3" src="https://img.shields.io/badge/WOLF%20RPG-1%20%C2%B7%202%20%C2%B7%203%20%C2%B7%20Pro-green">
</p>

---

## What is it?

Looking for a WOLF RPG emulator for Android? Wolfrium does that job without emulating Windows: it is a WOLF RPG engine written in Java for Android. It reads a game's own data (maps, databases, common events, pictures, sound) and runs it directly on your phone. Add the game's folder, its `.zip`, `.rar` or `.7z`, or a game packed in a single `.exe`, and play.

Kirikiri (`.xp3`) games are supported too, as an early beta.

## Download

Get the APK from [**Releases**](https://github.com/JeremyDaaxel/wolfrium/releases/latest). Install it over your current version: your games and saves are kept.

## Screenshots

In a game: touch controls, the settings panel (speed, display, controls) and cheats.

<p align="center">
  <img src="assets/wolfrium-gameplay.jpg" alt="A WOLF RPG game running on Android with Wolfrium: touch gamepad, in-game settings and cheats" width="100%">
</p>

The app: start screen, game library, game page and settings.

<p align="center">
  <img src="assets/wolfrium-screenshots.jpg" alt="Wolfrium on Android: start screen, game library, game page with its saves, and settings" width="100%">
</p>

## WOLF RPG support

| WOLF RPG Editor version | Status |
|---|---|
| **WOLF 1.x / 2.x** | 🟢 Very good |
| **WOLF 3.x** | 🟢 Very good, on par with WOLF 1 and 2 |
| **WOLF RPG Pro** | 🟢 Good: encrypted Pro games open directly. Pro's own map filters are not supported yet |

What the engine covers:

- **Events:** map and common events, conditions, loops, parallel and automatic events, calls by name, reserved events, waits and timers.
- **Characters:** movement, custom routes, collisions, followers, path finding, shadows, height and animation patterns.
- **Text:** message windows, choices, faces, text codes, outlines, ruby, automatic line breaks and the game's own fonts.
- **Pictures:** images, videos (MP4, AVI, MPG and OGV), windows and text as pictures, zoom, rotation, free transform, blending, colour, masks, shapes and effects.
- **Screen:** tiles and autotiles, scrolling, zoom, shake, flashes, transitions, fog and parallax backgrounds.
- **Databases:** user, changeable and system databases, CSV import and export, strings and numbers with the editor's rules.
- **Sound:** music, ambience and effects with loops, fades, pitch and several channels. OGG, MP3 and WAV.
- **Input:** touch, keyboard, mouse and gamepad, with the key codes games expect.
- **Saves:** the game's own save system. Saves made on PC open in WOLF 2 games and in several WOLF 3 versions.
- **Archives:** `.wolf` files of WOLF 1, 2, 3 and Pro.

Different versions of the player behave differently, and Wolfrium follows the version each game was made with. Its behaviour is checked against the original PC player with small test projects.

Known gap: the map filters of WOLF RPG Pro. Some games may still show differences: if one behaves differently than on PC, please [open an issue](https://github.com/JeremyDaaxel/wolfrium/issues).

## Features

- **Fully native for Android.** Games do not run in a browser or a web view: the engine draws directly on your phone, so they run at a high, smooth frame rate.
- **Tested with more than 100 games.**
- Game library with covers, favorites, list or grid view, search and sorting.
- Add games from a folder, a `.zip`, `.rar` or `.7z`, or a single `.exe`. The saves in the game's folder come along.
- Touch gamepad you can move, resize or hide. Keyboard and gamepad support.
- Speed 1x / 2x / 4x, screenshots, cheats and an optional FPS counter.
- Unlock FPS: smoother movement on screens faster than 60 Hz. The game keeps its own speed.
- Keep a finger still on the screen for 2 seconds to fast-forward text.
- Back up, delete or import saves for each game, one by one or a whole folder.
- Several color themes.
- 12 languages: English, Spanish, Portuguese, French, German, Italian, Russian, Japanese, Korean, Chinese, Vietnamese and Indonesian.
- Games run offline.

## Why not Winlator?

Winlator runs the Windows `Game.exe` inside an emulated Windows. Wolfrium runs the game's data directly.

| | **Wolfrium** | **Winlator** |
|---|---|---|
| Setup | Add the game and play | Drivers, containers, control profiles |
| Controls | Touch buttons designed for WOLF | The screen acts as a mouse |
| Memory | A regular app | A whole emulated Windows |
| Japanese file names | Read directly | Need extra setup |

## Requirements

- Android 8.0 or newer. Kirikiri games need Android 10 or newer (64-bit).
- The game files. Wolfrium does not include any games.

## Use the code in your own app

The code is [MIT](LICENSE): you can use it, change it and publish it, also in commercial or closed apps. The one condition is to **give credit**: keep the copyright notice and the license text with your copy. A visible line in your credits screen is appreciated:

> Based on Wolfrium by JeremyDaaxel — https://github.com/JeremyDaaxel/wolfrium

If you publish your own app, please give it another name, icon and package id (`applicationId` in `android/launcher/build.gradle`).

**Nothing in this repository is connected to a server.** The "Check for updates" and "Report" buttons are there, but they have no address: updates say so, and reports open Android's share menu. To use your own server, set `server` in `android/app/src/main/java/org/wolfnative/sample/ErrorLog.java`. The APK in Releases uses its author's address, and only when you tap those buttons.

### Building

You need JDK 17, Node.js, Gradle 8.14 and the Android SDK. From the `android/` folder:

```sh
gradle :launcher:assembleRelease
```

The APK ends up in `android/launcher/build/outputs/apk/release/`. Without a signing key of your own it is signed with the debug key. Add `-PskipUi` to use the interface already built, without Node.js.

### Project layout

| Folder | Contents |
|---|---|
| `android/app` | The WOLF RPG engine: events, maps, characters, pictures, text, audio, archives |
| `android/launcher` | The app: library, import and settings |
| `android/ui-web` | Menus (React) |
| `android/engine-assets` | Fonts, translations and the built menus |
| `android/kirikiri` | Kirikiri: Java side, scripts and prebuilt native libraries |
| `kirikiri` | Changes made to Kirikiri Z ([wamsoft/krkrz_dev](https://github.com/wamsoft/krkrz_dev), `59fd084`), the native plugin and the script that builds FFmpeg |

Where to start in the engine: `Interpreter.java` (event commands), `MainActivity.java` (game loop, maps and characters), `Pictures.java`, `WolfText.java`, `WolfConverter.java` (reads the game's files) and `WolfCompatibility.java` (differences between player versions).

## FAQ

**Can I play WOLF RPG games on Android?**
Yes. Install the [Wolfrium APK](https://github.com/JeremyDaaxel/wolfrium/releases/latest), copy your game to your phone, tap "Add game" and choose its folder or archive. You do not need Winlator or a PC.

**How do I know if my game was made with WOLF RPG Editor?**
Its folder has a `Game.exe` next to a `Data` folder or a `Data.wolf` file, and often a `Config.exe`.

**Is Wolfrium a WOLF RPG emulator?**
Not exactly. It does not emulate Windows: it is a native player that reads the game's data and runs it.

**Does it work with WOLF RPG Editor 3 and WOLF RPG Pro games?**
Yes. WOLF 3 is supported as well as WOLF 1 and 2, and encrypted Pro games open directly. As with any version, some games may still show differences.

**Does it work with RPG Maker games?**
No. Only WOLF RPG Editor (ウディタ / WOLF RPGエディター) and Kirikiri games.

**Can I use my PC saves?**
Yes in WOLF 2 games and in several WOLF 3 versions, from the game's page.

## Contributing

Tell us about a game that behaves differently than on PC, improve a translation, or send a fix: see [CONTRIBUTING.md](CONTRIBUTING.md). If Wolfrium is useful to you, a ⭐ helps other players find it.

## License

Wolfrium's own code is released under the [MIT License](LICENSE). © 2026 JeremyDaaxel.

Fonts, icons and libraries keep their own licenses, listed in [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md). The archive reader is based on [UberWolf](https://github.com/Sinflower/UberWolf) (MIT) and the DX Library archiver.

WOLF RPG Editor belongs to SilverSecond / SmokingWOLF. Wolfrium is not affiliated with them and does not distribute any game.
