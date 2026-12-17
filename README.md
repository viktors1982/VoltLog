# VoltLog — Android Battery Telemetry Monitor

**Live Discharge • Charging Current & Power • Screen-Off Idle (Deep Sleep) • CSV / JSON Logging**

[English](#english) · [Latviešu](#latviešu)

> Native Android application built with **Kotlin**, **Jetpack Compose (Material 3)**, **Room SQLite**, **DataStore**, and **WorkManager**. Designed for **Google Pixel 10 Pro XL** (Android 15/16/17) and compatible with any **Android 8.0+ (API 26+)** device. Default UI is **English** with built-in **Latvian** localization and an in-app Language Switcher (plus Android 13+ Per-App Language support).

---

## English

### Key Features

1. **Live Battery Monitor**
   - Real-time instantaneous current (`+mA` charging, `-mA` discharging), power (`W`), live drain/charge rate (`%/h`), rolling average current, voltage (`V` / `mV`), temperature (`°C`), remaining charge (`mAh`), estimated capacity, battery health, and cycle count (`EXTRA_CYCLE_COUNT` on Android 14+).
   - **Automatic Current Polarity Calibration:** Google Pixel and several OEM fuel gauges invert `BATTERY_PROPERTY_CURRENT_NOW` sign conventions. VoltLog auto-detects the true polarity from unplugged discharging readings and also lets you override sign (`Auto` / `Standard` / `Inverted`), unit scale (`μA` / `mA`), and design capacity (`mAh`) in Settings.
   - **Smart ETA Estimates:** Time to **80%** and **100%** (with CC/CV taper modeling above 80%) while charging, and estimated remaining runtime while discharging.
   - **Live Current Waveform:** Color-coded real-time chart (green above `0 mA`, coral below `0 mA`).

2. **Zero-WakeLock Idle / Deep Sleep Monitoring**
   - Uses an Android 14/15/16 `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` foreground service with a silent persistent notification showing live telemetry.
   - While **Screen ON** or **Charging**, VoltLog logs samples at your chosen interval (`2s` / `5s` / `10s` / `30s` / `60s`).
   - When **Screen OFF & Unplugged (Idle)**, VoltLog records the exact transition boundary and **stops periodic polling with 0 WakeLocks**, allowing the phone to enter Android Doze / Deep Sleep uninterrupted.
   - True idle drain (`%/h`, `mA`, `W`, `mAh`) is computed from the hardware Coulomb counter (`BATTERY_PROPERTY_CHARGE_COUNTER`), and exact **Deep Sleep %** is derived from `SystemClock.elapsedRealtime()` vs `SystemClock.uptimeMillis()`.

3. **Analytics & Session History**
   - Time-weighted analytics over **6h / 24h / 7d / 30d** split cleanly into **Active Discharge**, **Idle (with Deep Sleep %)**, **Charging (with Peak mA, Peak W, Max °C)**, and **Plugged / Full** (including Pixel's 80% Charge Limit bypass hold).
   - Historical charts for **Battery Level (%)**, **Current (`mA`) / Power (`W`)**, **Temperature (`°C`)**, and **Mode Time Breakdown** backed by SQLite-side downsampling for smooth performance on multi-week logs.
   - Filterable session history with per-session detail graphs and recorded sample timeline.

4. **Data Export for External Analysis**
   - **Samples CSV** — full time-series log with `Locale.US` decimal dots (ready for Excel, Google Sheets, Python/Pandas).
   - **Sessions Summary CSV** — aggregated charging, discharging, and idle sessions with Deep Sleep %.
   - **Full JSON Archive** — structured export with device metadata, sessions, and samples.
   - Uses keyset-paged streaming writes for low memory usage even on large multi-week databases, shared via Android `FileProvider`.

### Tech Stack

| Layer | Technology |
|---|---|
| Language & UI | Kotlin 2.0, Jetpack Compose (Material 3, Dynamic Color / Material You, Edge-to-Edge) |
| Persistence | Room 2.7 (SQLite) + Jetpack DataStore Preferences |
| Background | `LifecycleService` (`specialUse` FGS), `WorkManager` periodic retention/fallback |
| Compatibility | `minSdk 26` (Android 8.0) → `compileSdk / targetSdk 35` (Android 15/16 ready) |

### Building & Installing

#### Requirements
- **Android Studio** Ladybug (2024.2) or newer (bundled JDK 17+)
- **Android SDK 35**

#### Option 1 — Android Studio (Recommended)
1. Clone this repository:
   ```bash
   git clone https://github.com/viktors1982/VoltLog.git
   ```
2. Open the `VoltLog` folder in **Android Studio** (`File → Open`). Gradle 8.9 will be downloaded automatically via `gradle/wrapper/gradle-wrapper.properties`.
3. Enable **Developer Options → USB Debugging** on your Android phone, connect via USB, and press **Run ▶** (or build an APK via `Build → Build Bundle(s) / APK(s) → Build APK(s)`).

#### Option 2 — Command Line (CLI)
> Note: The binary `gradle-wrapper.jar` is omitted from source control. With Gradle 8.9+ installed locally, generate the wrapper first:

```bash
gradle wrapper --gradle-version 8.9
./gradlew testDebugUnitTest lintDebug assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Notes for Google Pixel 10 Pro XL (Android 15/16)
- **Design Capacity:** Auto-detects `Pixel 10 Pro XL` as **5,200 mAh** (editable in *Settings*).
- **Charging Power (`W`):** Android's `BatteryManager` reports battery-cell voltage (~3.7–4.5 V) and cell current. Therefore `V × I` reflects the actual net power entering the battery cell (after USB-PD PPS charger conversion losses).
- **Overnight Background Reliability:** Tap the in-app *Unrestricted background activity* banner (or set *Apps → VoltLog → App battery usage → Unrestricted*) so Android does not terminate overnight idle tracking.

---

## Latviešu

**VoltLog** ir natīva Android aplikācija (Kotlin + Jetpack Compose + Material 3 + Room SQLite), kas paredzēta reāllaika baterijas strāvas (`mA`), jaudas (`W`), sprieguma (`V`), temperatūras (`°C`), uzlādes, aktīvās izlādes un dīkstāves (*Idle / Deep Sleep*) uzraudzībai un datu logošanai tālākai analīzei.

Īpaši pielāgota **Google Pixel 10 Pro XL** (Android 15/16/17) un saderīga ar jebkuru Android 8.0+ (API 26+) telefonu. Noklusējuma valoda globālajam tirgum ir **angļu**, ar pilnu **latviešu** tulkojumu un iebūvētu valodas pārslēgu sadaļā *Iestatījumi* (kā arī Android 13+ *App Languages* atbalstu).

### Galvenās iespējas

1. **Šobrīd (Reāllaika monitors)**
   - Reāllaika strāva (`+mA` uzlādē, `-mA` izlādē), jauda (`W`), pašreizējais ātrums (`%/h`), slīdošā vidējā strāva, spriegums (`V` / `mV`), temperatūra (`°C`), atlikušais lādiņš (`mAh`), novērtētā ietilpība, baterijas veselība un ciklu skaits (`EXTRA_CYCLE_COUNT` Android 14+).
   - **Automātiska strāvas zīmes kalibrēšana:** Pixel un citiem OEM draiveriem bieži ir invertēta `BATTERY_PROPERTY_CURRENT_NOW` zīme — VoltLog to nosaka automātiski no atvienotas izlādes mērījumiem (un ļauj manuāli pārslēgt iestatījumos).
   - **Uzlādes un izlādes prognozes:** Prognozētais laiks līdz **80%** un **100%** (ar CC/CV palēninājuma korekciju virs 80%) uzlādē un atlikušais darbības laiks izlādē.
   - **Reāllaika strāvas līknes grafiks** (zaļš virs `0 mA`, oranžs zem `0 mA`).

2. **Dīkstāves (*Idle / Deep Sleep*) uzraudzība bez baterijas tērēšanas**
   - Izmanto Android 14/15/16 `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` fona servisu ar klusu informatīvu paziņojumu.
   - Kad ekrāns ir **ieslēgts** vai telefons **lādējas**, paraugi tiek ierakstīti izvēlētajā intervālā (`2` / `5` / `10` / `30` / `60` sek.).
   - Kad ekrāns **izslēdzas un lādētājs nav pieslēgts**, VoltLog ieraksta precīzu pārejas robežpunktu un **aptur aktīvo taimeri (0 WakeLock)**, ļaujot telefonam netraucēti ieiet Android Doze / Deep Sleep režīmā.
   - Ekrānam ieslēdzoties, tiek aprēķināts patiesais dīkstāves patēriņš (`%/h`, `mA`, `W`, `mAh`) no aparatūras kulona skaitītāja (`BATTERY_PROPERTY_CHARGE_COUNTER`) un precīzs **Deep Sleep %** no `elapsedRealtime()` un `uptimeMillis()` starpības.

3. **Analītika un Sesijas**
   - Atsevišķi laika svērti kopsavilkumi **Aktīvajai izlādei**, **Dīkstāvei (ar Deep Sleep %)** un **Uzlādei (ar pīķa mA, pīķa W un maks. temperatūru)** par **6h / 24h / 7d / 30d**.
   - Laika grafiki: baterijas līmenis (`%`), strāva (`mA`) / jauda (`W`), temperatūra (`°C`) un laika sadalījums pa režīmiem (ar SQLite puses datu retināšanu ātrai darbībai lielos logos).
   - Automātiska sesiju klasifikācija (t.sk. Pixel 80% uzlādes limita *bypass* režīms kā `FULL_PLUGGED`).

4. **Datu eksports analīzei**
   - **Paraugi (CSV)** — pilna laika rinda ar `Locale.US` decimālpunktiem (gatavs Excel, Google Sheets, Python/Pandas).
   - **Sesiju kopsavilkums (CSV)** — apkopotas uzlādes, izlādes un dīkstāves sesijas ar Deep Sleep %.
   - **JSON arhīvs** — strukturēts eksports ar ierīces metadatiem, sesijām un paraugiem.
   - Straumējošs eksports ar zemu atmiņas patēriņu pat pie vairāku nedēļu datiem.

### Kā uzbūvēt un uzstādīt uz telefona (Pixel 10 Pro XL)

#### Prasības
- **Android Studio** Ladybug (2024.2) vai jaunāks (ar iebūvēto JDK 17+)
- **Android SDK 35** (pilnībā saderīgs ar Android 15/16)

#### 1. variants — Android Studio (ieteicams)
1. Klonē repozitoriju:
   ```bash
   git clone https://github.com/viktors1982/VoltLog.git
   ```
2. Atver Android Studio → **File → Open** un izvēlies `VoltLog` mapi. Android Studio automātiski lejupielādēs Gradle 8.9.
3. Pieslēdz Pixel 10 Pro XL ar USB (ieslēdzot *Developer Options → USB Debugging*) un spied **Run ▶**, vai uzbūvē APK caur **Build → Build Bundle(s) / APK(s) → Build APK(s)**.

#### 2. variants — Komandrinda (CLI)
> Piezīme: Repozitorijā nav iekļauts binārais `gradle-wrapper.jar`. Ja būvē no termināļa ar lokāli instalētu Gradle 8.9+, vispirms ģenerē wrapper:

```bash
gradle wrapper --gradle-version 8.9
./gradlew testDebugUnitTest lintDebug assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Piezīmes par Pixel 10 Pro XL mērījumiem
- **Nominālā ietilpība:** Aplikācija automātiski atpazīst `Pixel 10 Pro XL` kā **5 200 mAh** (rediģējams sadaļā *Iestatījumi*).
- **Uzlādes jauda (`W`):** Android `BatteryManager` ziņo baterijas šūnas spriegumu (~3.7–4.5 V) un šūnā ieplūstošo strāvu. Tāpēc `V × I` atspoguļo reālo jaudu, kas nonāk pašā akumulatorā (ņemot vērā USB-PD PPS konversijas zudumus lādētāja pusē).
- **Fona darbība naktī:** Lai Android nepārtrauktu fona servisu nakts dīkstāves mērīšanas laikā, aplikācijā nospiediet brīdinājuma pogu *Neierobežota darbība fonā* (vai sistēmas iestatījumos: *Apps → VoltLog → App battery usage → Unrestricted*).
