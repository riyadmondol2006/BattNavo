<p align="center"><img src="docs/logo.svg" width="112" alt=""></p>
<h1 align="center">BattNavo</h1>
<p align="center">Know what your battery really does. Free, no ads, no account.</p>

<p align="center">
  <img src="docs/screenshots/now.webp" width="19%" alt="Live dial with level, current, power and temperature">
  <img src="docs/screenshots/health.webp" width="19%" alt="Battery health with a confidence range">
  <img src="docs/screenshots/history.webp" width="19%" alt="Battery level over 24 hours">
  <img src="docs/screenshots/usage.webp" width="19%" alt="Drain, deep sleep and app usage">
  <img src="docs/screenshots/dark.webp" width="19%" alt="Black theme">
</p>
<p align="center"><sub>Screenshots show demo data.</sub></p>

## Install

Download the APK from the [latest release](https://github.com/riyadmondol2006/BattNavo/releases/latest). Android 8 or newer. BattNavo then checks for new versions by itself and installs them when you agree.

Google Play Protect may offer to scan BattNavo first. It does that for apps it has not seen before, and every new version is new to it.

## What it does

**Measure**
- Live current, power, voltage and temperature, with graphs
- Real capacity in mAh and battery health with a confidence range, trend and forecast
- Wear and efficiency of every charge
- Drain with the screen on, screen off and in deep sleep, per app, and since you last charged up
- Night report, and a comparison of the weeks before and after a system update
- Background activity and wakelocks from Android's own statistics (needs a one-time adb command)

**Protect**
- Charge alarm at any level, with snooze, repeat, loud and spoken modes and quiet hours
- Really stops charging at your limit by switching off a smart plug (Shelly, Tasmota, Home Assistant or any other address)
- Alerts for heat, cold, low battery, unusual idle drain and a truly full battery

**Compare and keep**
- One-minute charger and cable test, and a ranking of your chargers
- Full history with daily, weekly and monthly charts
- CSV export, backup and restore, automatic backup to a place you pick
- "I replaced the battery" starts health over and keeps the history

**See it anywhere**
- Status bar icon with level, mA, W, temperature or time left
- Three widgets, two quick settings tiles, a floating meter, a battery line and a charging screen saver
- Battery level of connected earbuds and watches
- Light, dark, black and wallpaper colors, phones to tablets, 40 languages

## How health is measured

The percentage on a phone is not the true charge. A Pixel 6 showed 75% while its fuel gauge said 71%, and dividing mAh by a bent percentage is up to 16% off. BattNavo therefore

- records the charge behind every single percent and learns what each one is worth on your phone,
- reads the charge counter directly when the battery is really full, if the phone has a precise one,
- weighs every measurement by how exact it is and how old, and keeps odd ones from pulling the result,
- shows a range instead of a bare number, and a trend only when the loss is larger than the noise.

In a simulation of 45 combinations of phones and habits, the average error is 1.0%, down from 2.2% in version 1.0.3, and the true value was inside the shown range in all 270 runs. You can run it yourself: `./gradlew testDebugUnitTest --tests '*HealthSimulationTest*'`.

Charge cycles come from the phone where it reports them. Elsewhere BattNavo counts full-battery equivalents of charge and estimates the time before it was installed from your habits.

## Privacy

Everything is measured and stored on your phone. BattNavo goes online for two things only: asking GitHub for a new version, which you can turn off, and calling your smart plug, if you set one up.

## Good to know

- An app cannot stop charging by itself on Android. That is why BattNavo reminds you, or switches off a smart plug.
- Accuracy depends on the sensor in your phone. BattNavo detects its unit and direction, and you can correct both by hand under **Settings → Sensor check**.
- When a phone stops at its own limit, such as 80%, BattNavo says so and does not count the wait as charging time.
- Some phone makers stop background apps. BattNavo tells you when that happened and how to prevent it.
- Translations were made by machine and have not been checked by native speakers. Corrections are welcome.

## Build

Needs JDK 21 and the Android SDK (platform 37.2).

```bash
./gradlew assembleDebug            # app/build/outputs/apk/debug
./gradlew testDebugUnitTest lintDebug
```

Debug builds can fill themselves with demo data:

```bash
adb shell am broadcast -n com.riyadm.BattNavo.debug/com.riyadm.BattNavo.SeedReceiver --ez seed true
```

### Releases

Every push to `main` is tested, built, signed and published as `v1.0.<run number>`. Add `[skip ci]` to a commit message to push without a release.

This needs a signing key in the repository secrets. Either set the four secrets below by hand, or run this once to create a key and set them:

```bash
./scripts/setup-signing.sh
```

It creates the key in `~/.battnavo-signing` and sets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`. Whichever way you choose, back the key up: Android accepts updates only when they are signed with the same one.

## How it is built

Kotlin, Jetpack Compose, Room, DataStore, Glance and WorkManager. The measuring logic in [`core`](app/src/main/java/com/riyadm/BattNavo/core) is plain Kotlin without Android classes, and that is where most tests are. Figures are set in [Barlow](https://github.com/jpt/barlow) (SIL Open Font License, see [docs/Barlow-OFL.txt](docs/Barlow-OFL.txt)).
