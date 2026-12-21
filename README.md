# Vitals

**Live and recorded statistics for a rooted Android phone.**

> [!IMPORTANT]
> **Root required for the full picture.** Without root (Magisk) the app still opens, but several figures are missing, among them temperatures, the busiest programs, per-app battery use and the Services tab.

Vitals shows what a phone is doing right now and over the last day: processor, memory, battery, per-app battery use, network, temperatures, and which programs are listening for connections.

**[Try the live demo](https://offport.github.io/Vitals/)** (the app's real screen in your browser, with sample data).

![Vitals: CPU, battery and app use](screenshots/vitals-1.png)

![Vitals: network, heat and services](screenshots/vitals-2.png)

## The seven tabs

| Tab | What it shows |
|---|---|
| **CPU** | Processor and graphics chip in use, load, each core with its speed, the busiest programs |
| **Memory** | Memory in use and free, swap, storage, the programs using the most memory |
| **Battery** | Charge, power draw, current, voltage, temperature, capacity left compared with new, time left |
| **App use** | Battery used by each app since the last full charge (Android's own estimate) |
| **Network** | Download and upload speed, totals since restart, mobile data share |
| **Heat** | Processor, graphics chip, battery and case temperatures |
| **Services** | Programs listening for connections, split into "open to the network" and "this phone only" |

Every tab has a live chart of the last 5 minutes. Most also have history charts for 1, 6 or 24 hours; touch a chart to read a value.

## How it records

A small foreground service saves **one reading a minute**, also while the app is closed, and starts again after a restart of the phone. It keeps the last 26 hours in a file in the app's own storage. Breaks in a chart line are times the phone was off.

## What it needs

- Android 8 or newer.
- **Root** (Magisk) for the full picture. Without it the app still runs and says "No root access: some figures missing".

## What it does on the phone

- **No network access.** Nothing leaves the phone.
- Permissions: foreground service and notification (for the recorder), start at boot, and the list of installed apps (to show app names instead of numbers).
- Root is used to read system files and tools: `/proc`, `/sys` (thermal zones, battery), `ss`, `dumpsys batterystats`. It changes nothing.
- The Services tab also shows SELinux mode, whether USB debugging is on, and whether a Kali NetHunter system is mounted.

## Status

Written for and used on one phone (LineageOS with Magisk). Sensor names differ between phones, so some temperatures or the graphics chip figure may be missing on other models.

## Build

No Gradle and no Android Studio: one script compiles, packs and signs the app.

You need a JDK (17 or newer), and from the Android SDK the build tools (35) and the `android.jar` of platform 35.

```sh
ANDROID_JAR=/path/to/platforms/android-35/android.jar \
BUILD_TOOLS=/path/to/build-tools/35.0.0 \
./build.sh
```

The APK lands in `out/`. It is signed with a debug key that the script creates on first use; to use your own, set `KEYSTORE` and `KEYSTORE_PASS`.

The script also runs inside Termux on the phone itself (install a JDK plus the `d8`, `aapt`, `aapt2` and `apksigner` packages): leave `BUILD_TOOLS` unset there.

No APK is published here. Build it yourself and install it with `adb install out/vitals.apk`.

## Layout

| Path | What it is |
|---|---|
| `src/` | `Sampler.java` (recorder service), `Queries.java` (slower look-ups), `Store.java` (history), `MainActivity.java` (wrapper) |
| `assets/index.html` | The whole interface; opens in a desktop browser with sample data |
| `index.html` | The demo page served by GitHub Pages |
| `build.sh` | Build script |

The bundled font is IBM Plex Mono, under the SIL Open Font License (`assets/fonts/IBMPlex-OFL.txt`).
