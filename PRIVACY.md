# VoltLog Privacy Policy / Privātuma politika

**Effective Date / Spēkā no:** 2026-12-17  
**Application / Aplikācija:** VoltLog (`com.voltlog.battery`)

---

## English

### 1. Summary
**VoltLog** is a 100% offline, privacy-first Android battery telemetry application.
- **No internet permission:** VoltLog does not request `INTERNET` permission and cannot transmit data off your device.
- **No accounts, analytics, tracking, or ads:** Zero third-party SDKs, zero crash-reporting trackers, zero advertising networks.
- **Local storage only:** All battery samples, sessions, charger benchmarks, and preferences are stored strictly on your device in local Room SQLite and Android DataStore storage.

### 2. Data Stored Locally on Your Device
When you enable background monitoring or run a charger benchmark, VoltLog stores:
- Battery sensor readings: level (`%`), current (`mA`), voltage (`mV`), power (`W`), temperature (`°C`), hardware charge counter (`μAh`), cycle count, thermal status, active network radio category (`Wi-Fi` / `5G` / `4G` / `Offline`), and timestamps.
- Aggregated charging, discharging, and screen-off idle (Deep Sleep) session statistics.
- User-named charger and USB-C cable benchmark results.
- App preferences (alert thresholds, SoT reset threshold, Dual-Cell calibration, OLED theme, temperature unit °C/°F, Live Updates, Floating HUD position, sampling interval, retention window, language, status bar icon preference, banner/review prompt dismissal state).

### 3. Permissions Used and Why
- **`FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_SPECIAL_USE`**: Runs the user-initiated background battery monitoring service with a persistent live telemetry notification and 0-WakeLock screen-off idle tracking.
- **`POST_NOTIFICATIONS` & `POST_PROMOTED_NOTIFICATIONS`**: Displays the ongoing live telemetry notification, Android 16/17 Live Updates segmented charging progress bar, and optional battery alerts (charge limit, low battery, high temperature, cold charging, thermal throttling).
- **`ACCESS_NETWORK_STATE`**: Normal non-sensitive permission used strictly on-device alongside Android 12+ `TelephonyDisplayInfo` (without `READ_PHONE_STATE`) to classify active radio type (`Wi-Fi`, `5G`, `4G/LTE`, `Offline`) for radio battery drain comparison. No network traffic, SSIDs, IP addresses, or carrier identifiers are collected or transmitted.
- **`SYSTEM_ALERT_WINDOW` (Optional, disabled by default)**: Only used if you explicitly enable the *Floating Power & Temp HUD* in Settings and grant *Display over other apps* in Android System Settings. Renders a compact translucent `W / °C` indicator over games or camera and automatically detaches when the screen turns off.
- **`RECEIVE_BOOT_COMPLETED`**: Schedules periodic maintenance cleanup and restores or prompts monitoring after reboot when enabled.
- **`PACKAGE_USAGE_STATS` (Optional, disabled by default)**: Only used if you explicitly enable *Usage Access* in Android System Settings. Used exclusively on-device to correlate foreground app usage intervals with recorded battery current (`mA`) samples so you can see per-app battery drain. App usage records are never uploaded, shared, or persisted to any external server.
- **`BATTERY_STATS` (Optional ADB-only power-user permission)**: Android never grants this permission automatically on Google Play installs. Declared only so advanced users who explicitly run `adb shell pm grant com.voltlog.battery android.permission.BATTERY_STATS` can view hardware HAL State of Health, manufacture date, and first-usage date in Settings Diagnostics.

### 4. Exporting and Deleting Your Data
- **Export & Shareable Report Card:** You can export your local telemetry as Samples CSV, Sessions CSV, Charger Benchmarks CSV, Full JSON Archive, or a local OLED PNG Battery Report Card at any time. Files are generated locally in app cache and shared only to the destination you explicitly choose in Android's Sharesheet.
- **Retention & Deletion:** Data older than your configured retention window (`7`–`90` days) is pruned automatically. You can permanently delete all recorded samples and sessions at any time from *Settings → Clear All Logged Data*, or uninstall the app to remove all local data.

### 5. Contact
For privacy questions or bug reports, open an issue in the VoltLog GitHub repository:  
https://github.com/viktors1982/VoltLog/issues

---

## Latviešu

### 1. Kopsavilkums
**VoltLog** ir 100% bezsaistes, privātumu cienoša Android baterijas telemetrijas aplikācija.
- **Nav interneta piekļuves:** VoltLog nepieprasa `INTERNET` atļauju un tehniski nespēj nosūtīt datus ārpus tavas ierīces.
- **Bez kontiem, analītikas, izsekošanas vai reklāmām:** Nav trešo pušu SDK, izsekošanas rīku vai reklāmu tīklu.
- **Tikai lokāla glabāšana:** Visi baterijas mērījumi, sesijas, lādētāju testi un iestatījumi tiek glabāti tikai tavā ierīcē lokālajā Room SQLite datubāzē un Android DataStore.

### 2. Ierīcē lokāli glabātie dati
Kad ieslēdz fona monitoringu vai veic lādētāja testu, VoltLog lokāli saglabā:
- Baterijas sensoru mērījumus: līmeni (`%`), strāvu (`mA`), spriegumu (`mV`), jaudu (`W`), temperatūru (`°C`), aparatūras lādiņa skaitītāju (`μAh`), ciklu skaitu, termālo statusu, aktīvā tīkla radio veidu (`Wi-Fi` / `5G` / `4G` / `Offline`) un laika zīmogus.
- Apkopotu uzlādes, izlādes un dīkstāves (*Deep Sleep*) sesiju statistiku.
- Lietotāja nosauktus lādētāju un USB-C kabeļu testu rezultātus.
- Aplikācijas iestatījumus (brīdinājumu un SoT sliekšņus, Dual-Cell režīmu, OLED tēmu, temperatūras mērvienību °C/°F, Live Updates, Peldošā HUD pozīciju, intervālu, glabāšanas ilgumu, valodu, statusa joslas ikonu, paziņojumu joslu paslēpšanas statusu).

### 3. Izmantotās atļaujas un to mērķis
- **`FOREGROUND_SERVICE` un `FOREGROUND_SERVICE_SPECIAL_USE`**: Darbina lietotāja ieslēgtu fona monitoringa servisu ar pastāvīgu telemetrijas paziņojumu un 0-WakeLock nakts dīkstāves uzskaiti.
- **`POST_NOTIFICATIONS` un `POST_PROMOTED_NOTIFICATIONS`**: Parāda pastāvīgo monitoringa paziņojumu, Android 16/17 Live Updates segmentēto uzlādes joslu un izvēles baterijas brīdinājumus (uzlādes limits, zems līmenis, pārkaršana, auksta uzlāde, termālais *throttling*).
- **`ACCESS_NETWORK_STATE`**: Normāla sistēmas atļauja, ko kopā ar Android 12+ `TelephonyDisplayInfo` (bez `READ_PHONE_STATE`) izmanto tikai lokāli ierīcē, lai atšķirtu `Wi-Fi`, `5G`, `4G/LTE` un `Offline` radio patēriņu. Netiek vākti SSID, IP adreses vai operatoru identifikatori.
- **`SYSTEM_ALERT_WINDOW` (pēc izvēles, pēc noklusējuma izslēgta)**: Tiek izmantota tikai tad, ja lietotājs pats iestatījumos ieslēdz *Peldošo jaudas un temp. HUD* un piešķir pārklājuma atļauju sistēmas iestatījumos. Automātiski pazūd, kad ekrāns tiek izslēgts.
- **`RECEIVE_BOOT_COMPLETED`**: Atjauno periodisko datu tīrīšanu un monitoringa uzskaiti / atgādinājumu pēc ierīces pārstartēšanas.
- **`PACKAGE_USAGE_STATS` (pēc izvēles, pēc noklusējuma izslēgta)**: Tiek izmantota tikai tad, ja lietotājs pats Android sistēmas iestatījumos piešķir *Usage Access* piekļuvi. Dati tiek apstrādāti tikai pašā ierīcē, lai sasaistītu aktīvo lietotņu laiku ar VoltLog izmērīto strāvu (`mA`).
- **`BATTERY_STATS` (pēc izvēles, tikai caur ADB)**: Android nekad nepiešķir šo atļauju automātiski Google Play instalācijās. Tā deklarēta tikai tāpēc, lai pieredzējuši lietotāji ar `adb shell pm grant com.voltlog.battery android.permission.BATTERY_STATS` varētu apskatīt aparatūras HAL veselības, ražošanas un pirmās lietošanas datus sadaļā *Iestatījumi*.

### 4. Datu eksports un dzēšana
- **Eksports un atskaites kartīte:** Jebkurā brīdī vari eksportēt paraugu, sesiju vai lādētāju testu CSV, pilnu JSON arhīvu vai dalāmu OLED PNG atskaites kartīti. Faili tiek veidoti lokāli ierīcē un kopīgoti tikai uz paša izvēlēto mērķi.
- **Dzēšana:** Vecāki dati par izvēlēto glabāšanas periodu (`7`–`90` dienas) tiek dzēsti automātiski. Visu vēsturi vari neatgriezeniski dzēst sadaļā *Iestatījumi → Dzēst visus ierakstītos datus* vai atinstalējot aplikāciju.

### 5. Kontakti
Privātuma jautājumiem vai kļūdu ziņojumiem izmanto VoltLog GitHub repozitoriju:  
https://github.com/viktors1982/VoltLog/issues
