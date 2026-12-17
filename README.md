# VoltLog — Android baterijas monitors (Izlāde • Uzlāde • Dīkstāve)

**VoltLog** ir natīva Android aplikācija (Kotlin + Jetpack Compose + Material 3 + Room SQLite), kas paredzēta reāllaika baterijas strāvas (`mA`), jaudas (`W`), sprieguma (`V`), temperatūras (`°C`), uzlādes, aktīvās izlādes un dīkstāves (*Idle / Deep Sleep*) uzraudzībai un datu logošanai tālākai analīzei.

Īpaši pielāgota **Google Pixel 10 Pro XL** (Android 15/16) un saderīga ar jebkuru Android 8.0+ (API 26+) telefonu.

---

## Galvenās iespējas

1. **Šobrīd (Live Monitors)**
   - Reāllaika strāva (`+mA` uzlādē, `-mA` izlādē), jauda (`W`), vidējā strāva, spriegums (`V` / `mV`), temperatūra (`°C`), atlikušais lādiņš (`mAh`), baterijas veselība un ciklu skaits (`EXTRA_CYCLE_COUNT` Android 14+).
   - Automātiska strāvas zīmes kalibrēšana: Pixel un citiem OEM draiveriem bieži ir invertēta `BATTERY_PROPERTY_CURRENT_NOW` zīme — VoltLog to nosaka automātiski no atvienotas izlādes mērījumiem (un ļauj manuāli pārslēgt iestatījumos).
   - Prognozētais laiks līdz **80%** un **100%** (ar CC/CV palēninājuma korekciju) uzlādē un atlikušais darbības laiks izlādē.
   - Reāllaika strāvas līknes grafiks.

2. **Dīkstāves (Idle / Deep Sleep) uzraudzība bez baterijas tērēšanas**
   - Izmanto Android 14/15/16 `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` fona servisu.
   - Kad ekrāns izslēdzas un lādētājs nav pieslēgts, VoltLog ieraksta precīzu pārejas robežpunktu un **aptur aktīvo taimeri (0 WakeLock)**, ļaujot telefonam netraucēti ieiet Android Doze / Deep Sleep režīmā.
   - Ekrānam ieslēdzoties, tiek aprēķināts patiesais dīkstāves patēriņš (`%/h`, `mA`, `mAh`) no aparatūras kulona skaitītāja (`BATTERY_PROPERTY_CHARGE_COUNTER`) un precīzs **Deep Sleep %** no `elapsedRealtime()` un `uptimeMillis()` starpības.

3. **Analītika un Sesijas**
   - Atsevišķi kopsavilkumi **Aktīvajai izlādei**, **Dīkstāvei (ar Deep Sleep %)** un **Uzlādei (ar pīķa mA, pīķa W un maks. temperatūru)** par 6h / 24h / 7d / 30d.
   - Laika grafiki: baterijas līmenis (%), strāva (`mA`) / jauda (`W`), temperatūra (`°C`) un laika sadalījums pa režīmiem.
   - Automātiska sesiju klasifikācija (t.sk. Pixel 80% uzlādes limita *bypass* režīms kā `FULL_PLUGGED`).

4. **Datu eksports analīzei**
   - **Paraugi (CSV)** — pilna laika rinda ar `Locale.US` decimālpunktiem (gatavs Excel, Google Sheets, Python/Pandas).
   - **Sesiju kopsavilkums (CSV)** — apkopotas uzlādes, izlādes un dīkstāves sesijas ar Deep Sleep %.
   - **JSON arhīvs** — strukturēts eksports ar ierīces metadatiem.

---

## Kā uzbūvēt un uzstādīt uz telefona (Pixel 10 Pro XL)

### Prasības
- **Android Studio** Ladybug (2024.2) vai jaunāks (ar iebūvēto JDK 17+)
- **Android SDK 35** (Android 15 — pilnībā saderīgs ar Android 16 uz Pixel 10 Pro XL)

### 1. variants — Android Studio (ieteicams)
1. Atver Android Studio → **File → Open** un izvēlies šo `VoltLog` mapi.
2. Android Studio automātiski nolasīs `gradle/wrapper/gradle-wrapper.properties` un lejupielādēs Gradle 8.9.
3. Pieslēdz Pixel 10 Pro XL ar USB (ieslēdzot *Developer Options → USB Debugging*) un spied **Run ▶**, vai uzbūvē APK caur **Build → Build Bundle(s) / APK(s) → Build APK(s)**.

### 2. variants — Komandrinda (CLI)
> Piezīme: Šajā repozitorijā nav iekļauts binārais `gradle-wrapper.jar`. Ja būvē no termināļa ar lokāli instalētu Gradle 8.9+, vispirms ģenerē wrapper vai palaid tieši `gradle`:

```bash
gradle wrapper --gradle-version 8.9
./gradlew testDebugUnitTest
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

---

## Piezīmes par Pixel 10 Pro XL mērījumiem

- **Nominālā ietilpība**: Aplikācija automātiski atpazīst `Pixel 10 Pro XL` kā **5 200 mAh** (rediģējams sadaļā *Iestatījumi*).
- **Uzlādes jauda (W)**: Android `BatteryManager` ziņo baterijas šūnas spriegumu (~3.7–4.5 V) un šūnā ieplūstošo strāvu (līdz ~6–9 A). Tāpēc `V × I` atspoguļo reālo jaudu, kas nonāk pašā akumulatorā (ņemot vērā USB-PD PPS konversijas zudumus lādētāja pusē).
- **Fona darbība naktī**: Lai Android nepārtrauktu fona servisu nakts dīkstāves mērīšanas laikā, aplikācijā nospiediet brīdinājuma pogu *Neierobežota darbība fonā* (vai sistēmas iestatījumos: *Apps → VoltLog → App battery usage → Unrestricted*).
