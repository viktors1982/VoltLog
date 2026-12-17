# VoltLog — Android Battery Telemetry Monitor

**Live Discharge • Charging Current & Power • Smart Alerts • Battery Health & Wear • Charger Benchmark • Material You Widgets • Overnight Deep Sleep • Per-App Drain • CSV / JSON Logging**

[English](#english) · [Latviešu](#latviešu) · [Privacy Policy](PRIVACY.md) · [Google Play Release Guide](docs/GOOGLE_PLAY_RELEASE.md)

> Native Android application built with **Kotlin**, **Jetpack Compose (Material 3)**, **Jetpack Glance**, **Room SQLite (v2 with schema export & migration)**, **DataStore**, and **WorkManager**. Designed for **Google Pixel 10 Pro XL** (Android 15/16/17) and compatible with any **Android 8.0+ (API 26+)** device. 100% offline with zero ads, zero cloud tracking, English default UI, full Latvian localization, and an in-app Language Switcher.

---

## English

### Key Features

1. **Live Battery Monitor & Thermal Status**
   - Real-time instantaneous current (`+mA` charging, `-mA` discharging), power (`W`), live drain/charge rate (`%/h`), rolling average current, voltage (`V` / `mV`), temperature (`°C`), remaining charge (`mAh`), estimated capacity, battery health, and cycle count (`EXTRA_CYCLE_COUNT` on Android 14+).
   - **Live Thermal Monitor (Android 10+):** Displays `PowerManager` thermal status (`Nominal` / `Warm` / `Throttling` / `Critical`) and forecast thermal headroom `%` with zero extra permissions.
   - **Automatic Current Polarity Calibration:** Google Pixel and several OEM fuel gauges invert `BATTERY_PROPERTY_CURRENT_NOW` sign conventions. VoltLog auto-detects the true polarity from unplugged discharging readings and lets you override sign (`Auto` / `Standard` / `Inverted`), unit scale (`μA` / `mA`), and design capacity (`mAh`) in Settings.
   - **Smart ETA Estimates:** Time to **80%** and **100%** (with CC/CV taper modeling above 80%) while charging, and estimated remaining runtime while discharging.
   - **Live Current Waveform:** Color-coded real-time chart (green above `0 mA`, coral below `0 mA`).

2. **Smart Alerts & Protection**
   - Dedicated high-importance alert channel separated from the silent monitoring notification.
   - Configurable **Charge Target Alarm** (75%–95%), **Low Battery Alarm** (10%–25%), **High Temperature Alarm** (38–45 °C), **Cold Charging Warning** (≤ 5 °C lithium-plating risk), and **Thermal Throttling Alert** (`SEVERE+`).
   - Built-in hysteresis and cooldown prevent repeat notification spam around boundary fluctuations (e.g. `79% ↔ 80%`).

3. **Multi-Session Battery Health & Chemical Wear**
   - Aggregates all completed charging sessions with `≥ 15%` gain and valid Coulomb counter deltas into a weighted full-charge capacity estimate (`measuredFullMah` vs design capacity) with confidence levels (`Low` / `Medium` / `High`) and a historical capacity trend chart.
   - Tracks 30-day **Li-ion chemical wear cycles** using a non-linear voltage-stress curve (`20% → 80%` ≈ `0.20` cycles vs `20% → 100%` ≈ `0.85` cycles).
   - **Optional ADB HAL Diagnostics (Android 14+):** Displays hardware State of Health (`%`), manufacture date, and first-usage date when power users grant `android.permission.BATTERY_STATS` via ADB.

4. **Charger & USB-C Cable Benchmark**
   - Run a **60-second benchmark** (or save early after 10s) on any USB-PD PPS brick, USB-C cable, or Qi2 wireless charger.
   - Measures average & peak `W` / `mA`, voltage range, temperature rise (`Δ°C`), and current stability (`%`), saving results in Room DB v2 for side-by-side comparison.

5. **Ecosystem Surfaces: Glance Widgets, Quick Settings Tile & Status Bar Icon**
   - **Material You Glance Widgets:** Responsive `2×1` compact pill (`%`, `mA`, `W`, `°C`) and `4×2` expanded telemetry widget (adding live ETA, latest overnight `Deep Sleep %`, and a one-tap refresh action) with zero WakeLocks.
   - **Quick Settings Tile (`VoltLogTileService`):** Shows live telemetry (`+4.2 A • 18W` / `-380 mA • 30°C` / `Paused`) and starts/stops monitoring with one tap.
   - **Dynamic Status Bar Icon:** Switch the live notification icon in Settings between standard Battery icon, live Current (`mA`/`A`), Power (`W`), or Temperature (`°C`).
   - **Pixel Themed Icon:** Full adaptive `<monochrome>` launcher layer for Android 13+ Material You themed icons.

6. **Zero-WakeLock Idle, Overnight Standby Scorecard & Per-App Drain**
   - While **Screen ON** or **Charging**, VoltLog logs samples at your chosen interval (`2s`–`60s`). When **Screen OFF & Unplugged**, VoltLog records exact transition boundaries and **stops periodic polling with 0 WakeLocks** so Android Doze / Deep Sleep runs uninterrupted.
   - **Overnight Standby Scorecard:** Automatically grades your latest long standby session (`≥ 3h`) from **`A+` to `D`** based on `%/h` drain rate, `Deep Sleep %`, average `mA`, total lost `mAh`, and wakelock warnings (`Deep Sleep < 75%`).
   - **Per-App Battery Usage (Opt-in):** Optionally grant Android *Usage Access* (`PACKAGE_USAGE_STATS`) to correlate foreground app windows on-device with recorded discharging `mA` samples (`mA`, `mAh`, `%` per app).

7. **Data Export for External Analysis**
   - **Samples CSV**, **Sessions Summary CSV**, and **Full JSON Archive** using keyset-paged streaming writes and `Locale.US` decimal dots, shared via `FileProvider`.

### Tech Stack

| Layer | Technology |
|---|---|
| Language & UI | Kotlin 2.0, Jetpack Compose (Material 3, Dynamic Color / Material You, Edge-to-Edge) |
| Widgets & Surfaces | Jetpack Glance 1.1 (`glance-appwidget` + `glance-material3`), `TileService`, `IconCompat` |
| Persistence | Room 2.7 (SQLite v2, `exportSchema = true`, `MIGRATION_1_2`) + Jetpack DataStore Preferences |
| Background | `LifecycleService` (`specialUse` FGS), `WorkManager` periodic retention/fallback |
| CI & Testing | GitHub Actions (`android-ci.yml`), JUnit 4, Kotlin Coroutines Test, real SQLite migration verification |
| Compatibility | `minSdk 26` (Android 8.0) → `compileSdk / targetSdk 35` (Android 15/16/17 ready) |

### Building & Testing

#### Android Studio (Recommended)
1. Clone this repository:
   ```bash
   git clone https://github.com/viktors1982/VoltLog.git
   ```
2. Open the `VoltLog` folder in **Android Studio** (Ladybug 2024.2+ with JDK 17 & Android SDK 35).
3. Connect your Android device via USB Debugging and press **Run ▶**, or build via `Build → Build Bundle(s) / APK(s)`.

#### Command Line (CLI) / GitHub Actions
> Note: The binary `gradle-wrapper.jar` is omitted from source control. With Gradle 8.9+ installed (or automatically via GitHub Actions `.github/workflows/android-ci.yml`):

```bash
gradle testDebugUnitTest lintDebug assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

---

## Latviešu

**VoltLog** ir 100% bezsaistes, privātumu cienoša natīva Android baterijas telemetrijas aplikācija (Kotlin + Jetpack Compose Material 3 + Jetpack Glance + Room SQLite v2), īpaši pielāgota **Google Pixel 10 Pro XL** (Android 15/16/17) un saderīga ar jebkuru Android 8.0+ ierīci. Noklusējuma valoda ir **angļu**, ar pilnu **latviešu** tulkojumu un valodas pārslēgu sadaļā *Iestatījumi*.

### Galvenās iespējas

1. **Šobrīd (Reāllaika monitors un termālais statuss)**
   - Reāllaika strāva (`+mA` uzlādē, `-mA` izlādē), jauda (`W`), ātrums (`%/h`), slīdošā vidējā strāva, spriegums (`V` / `mV`), temperatūra (`°C`), atlikušais lādiņš (`mAh`), ciklu skaits, ETA līdz 80% / 100% / 0% un reāllaika strāvas līkne.
   - **Termālais monitors (Android 10+):** Reāllaika `PowerManager` statuss (`Normāla` / `Silta` / `Throttling` / `Kritiska`) un termālā rezerve (`%`) bez papildu atļaujām.
   - **Automātiska Pixel polaritātes kalibrēšana** ar manuālu pārslēgšanu un nominālās ietilpības iestatījumu (automātiski atpazīst `Pixel 10 Pro XL` kā `5 200 mAh`).

2. **Gudrie brīdinājumi un aizsardzība**
   - Atsevišķs augstas prioritātes brīdinājumu kanāls ar histerēzi un *cooldown* (bez atkārtota spama pie `79% ↔ 80%`).
   - Uzlādes mērķa signāls (`75%–95%`), zema baterijas līmeņa brīdinājums, pārkaršanas brīdinājums (`38–45 °C`), aukstas uzlādes brīdinājums (`≤ 5 °C`) un termālā *throttling* brīdinājums.

3. **Daudzu sesiju baterijas veselība un nolietojums**
   - Analizē pabeigtās uzlādes sesijas (`≥ 15%`) ar derīgu kulona skaitītāju, aprēķinot svērto pilno ietilpību (`mAh` un `%`), ticamības līmeni un ietilpības tendences grafiku.
   - Rēķina pēdējo 30 dienu **ķīmiskā nolietojuma ciklus** (`20% → 80%` ≈ `0.20` cikli pret `20% → 100%` ≈ `0.85` cikli).
   - **Pēc izvēles ADB HAL diagnostika (Android 14+):** Parāda aparatūras `State of Health %`, ražošanas un pirmās lietošanas datumu, ja lietotājs piešķīris `BATTERY_STATS` caur ADB.

4. **Lādētāja un USB-C kabeļa tests (*Benchmark*)**
   - 60 sekunžu tests USB-PD PPS, USB-C kabeļu un Qi2 bezvadu lādētāju salīdzināšanai: vidējā un pīķa jauda (`W`) / strāva (`mA`), sprieguma diapazons, temperatūras pieaugums (`Δ°C`) un stabilitāte (`%`), saglabājot rezultātus Room DB v2.

5. **Sākuma ekrāna logrīki, Quick Settings flīze un statusa joslas ikona**
   - **Jetpack Glance Material You logrīki:** Kompaktais `2×1` un paplašinātais `4×2` telemetrijas logrīks (ar ETA, pēdējo nakts *Deep Sleep %* un atjaunošanas pogu) bez WakeLock.
   - **Quick Settings flīze:** Rāda reāllaika statusu un ar 1 pieskārienu ieslēdz/aptur logošanu.
   - **Dinamiskā statusa joslas ikona:** Izvēlies baterijas ikonu, `mA`, `W` vai `°C` tieši statusa joslā, kā arī pilns Pixel Material You `<monochrome>` aplikācijas ikonas atbalsts.

6. **0-WakeLock dīkstāve, Nakts dīkstāves novērtējums un patēriņš pa aplikācijām**
   - **Nakts dīkstāves novērtējums (*Overnight Scorecard*):** Automātiski piešķir atzīmi **`A+`–`D`** garākām dīkstāves sesijām (`≥ 3h`) pēc `%/h`, `Deep Sleep %`, vid. `mA`, zaudētā `mAh` un *wakelock* brīdinājuma (`< 75%`).
   - **Patēriņš pa aplikācijām (pēc izvēles):** Ar brīvprātīgu *Usage Access* atļauju lokāli ierīcē sasaista aktīvās lietotnes ar izmērīto strāvu (`mA` un `mAh`).

7. **Datu eksports un CI/CD**
   - Straumējošs **CSV** un **JSON** eksports analīzei (Excel / Google Sheets / Python), GitHub Actions automātiskie testi + Lint + debug `.apk` (`.github/workflows/android-ci.yml`) un Google Play publicēšanas gatavība (`PRIVACY.md`, `docs/GOOGLE_PLAY_RELEASE.md`).
