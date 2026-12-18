# VoltLog v4.0 — Android Battery Telemetry, Safety & Diagnostics Monitor

**18 New v4.0 Safety, Security, Advanced Electrochemistry & Pro Optimization Features (on top of v3.0's 22 Lab Modules): UL 2054 / IEC 62133 Composite Battery Safety Shield • Internal Micro-Short (ISC) & Deep-Sleep Self-Discharge Detector • Counterfeit / Faulty Charger & USB-C Cable Guard (Ripple, Over-Voltage, Brownout & Disconnect-Flap Loops + Alert) • Public USB Port "Juice-Jacking" & ChoiCeJacking HID Security Guard (+ Alert) • Deep-Discharge Copper Dissolution Voltage Guard (≤3.40 V + Alert) • Thermal Trap / Pillow-Charging ($I^2R$ Joule vs Cooling Rate) Diagnostic • Interactive Swelling ("Pillowing") Self-Check & Emergency Protocol • Self-Verifying Offline Privacy, Zero-INTERNET, SQLite `PRAGMA quick_check` & SHA-256 Tamper-Evident Redacted Reports • $dV/dQ$ Differential Voltage Analysis (DVA) & LLI vs LAM Fingerprinting • Temperature-Compensated $R_{i,25^\circ\text{C}}$ & Impedance Growth Trend • OCV Charge–Discharge Hysteresis & Post-Charge Relaxation • Cold-Weather Shutdown Margin & Peukert Effective Capacity • Week-over-Week Longitudinal Trend Comparator • Robust MAD Rogue-Session Anomaly Auditor • Daily Energy Budget & Bedtime Pace Tracker • Adaptive Smart-Charge Cap & Hot-Charging Cooling-Break Advisor • Per-Session Health Outlier Exclusion (Room v6) • Interactive Power-Saving What-If SoT Optimizer • Grid-to-Battery Wall Charging Efficiency & CO₂ Footprint Tracker**

[English](#english) · [Latviešu](#latviešu) · [Privacy Policy](PRIVACY.md) · [Google Play Release Guide](docs/GOOGLE_PLAY_RELEASE.md) · [Play Store Listing Copy](docs/PLAY_STORE_LISTING.md)

> Native Android application built with **Kotlin**, **Jetpack Compose (Material 3 + OLED Pure Black)**, **Jetpack Glance**, **Room SQLite (v6 with schema export & `1→2→3→4→5→6` migrations)**, **DataStore**, and **WorkManager**. Built for **Google Pixel 10 Pro XL** (Android 16/17, `compileSdk / targetSdk 36`) and compatible with any **Android 8.0+ (API 26+)** device including Dual-Cell (`×2`) OEMs. 100% offline with zero `INTERNET` permission, zero ads, English default UI, full Latvian localization, and a 3-step onboarding flow.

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

4. **Charger & USB-C Cable Benchmark (A vs B Comparator + Grades + CC/CV Curve)**
   - Run a **60-second benchmark** (or save early after 10s) on any USB-PD PPS brick, USB-C cable, or Qi2 wireless charger with automatic **`A+`–`D` quality grades**.
   - Select any 2 saved tests for an instant head-to-head **A vs B verdict** (`Δ W`, `% faster`, `Δ mA`, `Δ stability`, `Δ °C`) and export benchmarks directly to **CSV** (or full JSON archive).
   - Charging session details include a true **CC/CV Charging Curve (`% → W & °C`)** with an `80%` taper milestone line.

5. **SoT Since Last Charge, Wi-Fi vs 5G vs 4G Drain, Dual-Cell (`×2`) & Shareable OLED Report Card**
   - **SoT Since Last Charge:** Tracks exact Screen-On Time, Screen-Off time, active/idle `%/h`, and projected full-cycle SoT with configurable reset threshold (`70%` / `80%` / `85%` / `90%` / `95%` / `Any +10%` / manual reset) — ideal for 80% charge-limit users.
   - **Wi-Fi vs 5G vs 4G/LTE Drain:** Measures time-weighted `mA`, `W`, and `%/h` per active radio using only `ACCESS_NETWORK_STATE` + Android 12+ `TelephonyDisplayInfo` (zero `READ_PHONE_STATE` permission).
   - **Dual-Cell (`×2`) Battery Mode:** Auto-detects 2S dual-cell flagships (OnePlus, OPPO, Realme, Xiaomi Pro/Ultra, ROG Phone) with a 1-tap toggle in Settings to prevent half-current / 50%-capacity readings.
   - **Shareable OLED Report Card PNG:** 1-tap crisp `1080×1350` pure-black summary card (SoT, Overnight Grade, Health %, Wi-Fi vs 5G) shared via `FileProvider`.

6. **Ecosystem Surfaces: Android 16/17 Live Updates, Floating HUD, Glance Widgets & OLED Pure Black**
   - **Android 16/17 Live Charging Progress:** Segmented `Notification.ProgressStyle` (`0–80%` green CC fast phase + `80–100%` teal CV taper + `80%` milestone) with status bar Live Update chip (`setShortCriticalText`).
   - **Floating Power & Temp HUD (Opt-in):** Compact translucent overlay (`-5.4W • 38.2°C`) over games/camera with draggable or click-through (`FLAG_NOT_TOUCHABLE`) mode and 1-tap **Hide HUD** in the notification.
   - **3-Step Onboarding & OLED Pure Black (`#000000`) Theme:** Choose System (Material You), Dark, OLED Pure Black, or Light, plus a background interruption resume banner after OS updates/reboots.
   - **Material You Glance Widgets, Quick Settings Tile & Dynamic Status Bar Icon:** Responsive `2×1` + `4×2` widgets, 1-tap QS Tile, live `mA`/`W`/`°C` status icon, and monochrome themed app icon.

7. **Zero-WakeLock Idle, Overnight Standby Scorecard, Per-App Drain & Data Export**
   - While **Screen ON** or **Charging**, VoltLog logs samples at your chosen interval (`2s`–`60s`). When **Screen OFF & Unplugged**, VoltLog records exact transition boundaries and **stops periodic polling with 0 WakeLocks** so Android Doze / Deep Sleep runs uninterrupted.
   - **Overnight Standby Scorecard (`A+`–`D`), Opt-in Per-App Battery Usage, and Streaming CSV/JSON Export** (Samples CSV, Sessions CSV, Benchmarks CSV, Full JSON Archive).

### Tech Stack

| Layer | Technology |
|---|---|
| Language & UI | Kotlin 2.0, Jetpack Compose (Material 3, Material You + OLED Pure Black `#000000`, Edge-to-Edge) |
| Widgets & Surfaces | Android 16 `Notification.ProgressStyle` Live Updates, Floating WindowManager HUD, Jetpack Glance 1.1, `TileService`, `IconCompat` |
| Persistence | Room 2.7 (SQLite v6, `exportSchema = true`, `MIGRATION_1_2` → `2_3` → `3_4` → `4_5` → `5_6`) + Jetpack DataStore Preferences |
| Background | `LifecycleService` (`specialUse` FGS), `WorkManager` periodic retention/fallback, 0-WakeLock idle |
| CI & Testing | GitHub Actions (`android-ci.yml` using pre-installed `ubuntu-latest` Android SDK + Node 24 actions + Gradle Wrapper), JUnit 4, Kotlin Coroutines Test, real SQLite `v1→v2→v3→v4→v5→v6` migration verification |
| Compatibility | `minSdk 26` (Android 8.0) → `compileSdk / targetSdk 36` (Android 16/17 native) |

### Building & Testing

#### Android Studio (Recommended)
1. Clone this repository:
   ```bash
   git clone https://github.com/viktors1982/VoltLog.git
   ```
2. Open the `VoltLog` folder in **Android Studio** (Meerkat 2024.3.1+ with JDK 17 & Android SDK 36 / Build-Tools 35.0.0).
3. Connect your Android device via USB Debugging and press **Run ▶**, or build via `Build → Build Bundle(s) / APK(s)`.

#### Command Line (CLI) / GitHub Actions
VoltLog ships with the official Gradle 8.11.1 Wrapper (`./gradlew`):

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease bundleRelease
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

---

## Latviešu

**VoltLog v4.0** ir 100% bezsaistes, privātumu cienoša natīva Android baterijas telemetrijas, drošības un elektroķīmiskās diagnostikas aplikācija (Kotlin + Jetpack Compose Material 3 + Jetpack Glance + Room SQLite v6), īpaši pielāgota **Google Pixel 10 Pro XL** (Android 15/16/17) un saderīga ar jebkuru Android 8.0+ ierīci. Noklusējuma valoda ir **angļu**, ar pilnu **latviešu** tulkojumu, °C/°F mērvienībām un valodas pārslēgu sadaļā *Iestatījumi*.

### Jaunumi v4.0 (18 jaunas drošības, analīzes un optimizācijas funkcijas)
- **Drošības un kiberdrošības centrs (*Safety Shield*):** UL 2054 / IEC 62133 kompozītais drošības indekss (`0–100`), iekšējā mikro-īssavienojuma (ISC) un dziļā miega pašizlādes detektors, nestabila lādētāja/USB-C kabeļa sargs (CC pulsācija, pārspriegums ≥4,55 V, sprieguma kritumi, atvienošanās cilpas + brīdinājums), publisko USB portu *Juice-Jacking* un *ChoiCeJacking* HID sargs (+ brīdinājums), dziļās izlādes vara šķīšanas sargs (≤3,40 V + brīdinājums), siltuma slazda / spilvena uzlādes diagnostika ($I^2R$ pret atdzišanas ātrumu `°C/min`), interaktīvs uzbriešanas paštests ar ārkārtas protokolu, bezsaistes privātuma/Zero-INTERNET + SQLite `PRAGMA quick_check` audits un SHA-256 kontrolsumma ar ierīces modeļa slēpšanu atskaitēs.
- **Padziļinātas elektroķīmijas un sistēmas analīzes:** $dV/dQ$ diferenciālā sprieguma analīze (DVA) ar LLI pret LAM nolietojuma diagnostiku, temperatūrkompensētā iekšējā pretestība $R_{i,25^\circ\text{C}}$ un pretestības pieauguma tendence, OCV uzlādes–izlādes histerēze un pēcuzlādes sprieguma relaksācija, aukstuma izslēgšanās rezerve (`>3,30 V` pie 2,5 A pīķa) un Poikerta efektīvā ietilpība, salīdzinājums **Šī nedēļa pret iepriekšējo**, kā arī statistiskais anomālo sesiju auditors (MAD).
- **Gudrā optimizācija un uzlabojumi:** Dienas enerģijas budžets līdz vakara mērķa laikam (tiešraidē sākumekrānā), adaptīvais ikdienas uzlādes limits (`75–90%`) ar dzesēšanas pauzes padomu, manuāla kļūdainu sesiju izslēgšana no baterijas veselības aprēķina (Room v6), interaktīvais enerģijas taupīšanas *What-If* SoT optimizētājs (60 Hz, spilgtums, 4G, OLED, taupīšanas režīms, nakts modināšanas) un rozetes–baterijas uzlādes efektivitātes + CO₂ pēdas uzskaite.

### Jaunumi v3.0 (22 zinātniskās un kopienas funkcijas)
- **Elektroķīmiskā veselības laboratorija:** Arrēniusa kalendārās novecošanās un SEI indekss, dzīvā C-ātruma un litija nogulsnēšanās sargs, atlikušā resursa (RUL) un lūzuma punkta (*knee point*) prognoze, 20–80% SoC logs un DoD histogramma (BU-808), IR-kompensētā sprieguma–SoC līkne un kontroliera kalibrācijas pārbaude, `dQ/dV` pīķis un kulonu bilance.
- **Uzlādes inteliģence un aparatūra:** Vadu pret bezvadu (Qi2) efektivitāte un siltuma cena, 100% nakts turēšanas (*trickle soak*) audits un brīdinājums, tiešās barošanas (*Bypass Charging*) detektors, katras uzlādes kvalitātes atzīme (`A+`–`D`) ar CC/CV dalījumu, OS kodola ETA + USB-PD maksimālā jauda + `Wh` enerģija, Android 14–17 HAL uzlādes politika un detaļas oriģinalitāte.
- **Patēriņa diagnostika un optimizācija:** 24 stundu patēriņa/karstuma profils, ekrāna spilgtuma un 60/120 Hz enerģijas mērītājs, Doze un 7 nakšu dīkstāves tendence, Enerģijas taupīšanas režīma reālais ieguvums (ROI), temperatūras pieauguma ātrums (`°C/min`) un jaudas lēcienu detektors, personalizēts baterijas optimizācijas padomdevējs ar Rūpju vērtējumu (`0–100`), interaktīva mūža un glabāšanas laboratorija, gudrais nakts uzlādes plānotājs, bezsaistes Tasker/MacroDroid signāli viedrozetei un pilna Markdown diagnostikas atskaite (`.md`).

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

4. **Lādētāja un USB-C kabeļa tests (A pret B salīdzinātājs, atzīmes un CC/CV līkne)**
   - 60 sekunžu tests ar automātisku kvalitātes atzīmi (**`A+`–`D`**), tiešu **A pret B salīdzinājuma verdiktu** (`Δ W`, `% ātrāks`, `Δ mA`, `Δ stabilitāte`, `Δ °C`) un **CSV eksportu**.
   - Uzlādes sesiju detaļās iekļauta reāla **CC/CV uzlādes līkne (`% → W un °C`)** ar 80% pārejas atzīmi.

5. **SoT kopš pēdējās uzlādes, Wi-Fi pret 5G/4G, Dual-Cell (`×2`) un dalāmā OLED kartīte**
   - **SoT kopš pēdējās uzlādes:** Precīzs ekrāna laiks, dīkstāve un prognozētais cikla SoT ar pielāgojamu atiestatīšanas slieksni (`70%`–`95%`, `Jebkura +10%` vai manuāli).
   - **Wi-Fi pret 5G un 4G/LTE patēriņš:** Mēra reālo `mA`, `W` un `%/h` starpību starp tīkliem (tikai `ACCESS_NETWORK_STATE`, bez `READ_PHONE_STATE`).
   - **Dual-Cell (`×2`) bateriju režīms:** Automātiski atpazīst populārākos 2S dual-cell telefonus (OnePlus, OPPO, Realme, Xiaomi Pro/Ultra, ROG Phone) + 1-slēdža pārslēgs iestatījumos.
   - **Dalāmā OLED atskaites kartīte (PNG):** 1-pieskāriena `1080×1350` melna PNG kartīte dalīšanai Reddit / X / Telegram.

6. **Android 16/17 Live Updates, Peldošais HUD, OLED Pure Black un 3 soļu Onboarding**
   - **Android 16/17 Live Charging Progress:** Segmentēta `Notification.ProgressStyle` uzlādes josla (`0–80%` zaļa / `80–100%` zila) uz bloķēšanas ekrāna un statusa joslas čipā.
   - **Peldošais jaudas un temp. HUD (pēc izvēles):** Kompakts caurspīdīgs indikators (`W • °C`) virs spēlēm vai kameras (pārvietojams vai caurklikšķināms `FLAG_NOT_TOUCHABLE`, ar 1-pieskāriena izslēgšanu paziņojumā).
   - **3 soļu Onboarding, OLED Pure Black (`#000000`) tēma** un fona darbības pārtraukuma brīdinājums pēc ierīces pārstartēšanas.

7. **Glance logrīki, Quick Settings flīze, 0-WakeLock nakts novērtējums un datu eksports**
   - Materiālie `2×1` un `4×2` logrīki, QS flīze, dinamiskā statusa joslas ikona, nakts dīkstāves novērtējums (`A+`–`D`), brīvprātīgs patēriņš pa aplikācijām un straumējošs **CSV** / **JSON** eksports.
