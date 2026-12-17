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
- Battery sensor readings: level (`%`), current (`mA`), voltage (`mV`), power (`W`), temperature (`°C`), hardware charge counter (`μAh`), cycle count, thermal status, and timestamps.
- Aggregated charging, discharging, and screen-off idle (Deep Sleep) session statistics.
- User-named charger and USB-C cable benchmark results.
- App preferences (alert thresholds, sampling interval, retention window, language, status bar icon preference).

### 3. Permissions Used and Why
- **`FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_SPECIAL_USE`**: Runs the user-initiated background battery monitoring service with a persistent live telemetry notification and 0-WakeLock screen-off idle tracking.
- **`POST_NOTIFICATIONS`**: Displays the ongoing live telemetry notification and optional battery alerts (charge limit, low battery, high temperature, cold charging, thermal throttling).
- **`RECEIVE_BOOT_COMPLETED`**: Schedules periodic maintenance cleanup and restores monitoring after reboot when enabled.
- **`PACKAGE_USAGE_STATS` (Optional, disabled by default)**: Only used if you explicitly enable *Usage Access* in Android System Settings. Used exclusively on-device to correlate foreground app usage intervals with recorded battery current (`mA`) samples so you can see per-app battery drain. App usage records are never uploaded, shared, or persisted to any external server.
- **`BATTERY_STATS` (Optional ADB-only power-user permission)**: Android never grants this permission automatically on Google Play installs. Declared only so advanced users who explicitly run `adb shell pm grant com.voltlog.battery android.permission.BATTERY_STATS` can view hardware HAL State of Health, manufacture date, and first-usage date in Settings Diagnostics.

### 4. Exporting and Deleting Your Data
- **Export:** You can export your local telemetry as CSV or JSON at any time from *Settings → Export Data for Analysis*. Files are shared only to the destination you explicitly choose in Android's Sharesheet.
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
- Baterijas sensoru mērījumus: līmeni (`%`), strāvu (`mA`), spriegumu (`mV`), jaudu (`W`), temperatūru (`°C`), aparatūras lādiņa skaitītāju (`μAh`), ciklu skaitu, termālo statusu un laika zīmogus.
- Apkopotu uzlādes, izlādes un dīkstāves (*Deep Sleep*) sesiju statistiku.
- Lietotāja nosauktus lādētāju un USB-C kabeļu testu rezultātus.
- Aplikācijas iestatījumus (brīdinājumu sliekšņus, intervālu, glabāšanas ilgumu, valodu, statusa joslas ikonu).

### 3. Izmantotās atļaujas un to mērķis
- **`FOREGROUND_SERVICE` un `FOREGROUND_SERVICE_SPECIAL_USE`**: Darbina lietotāja ieslēgtu fona monitoringa servisu ar pastāvīgu telemetrijas paziņojumu un 0-WakeLock nakts dīkstāves uzskaiti.
- **`POST_NOTIFICATIONS`**: Parāda pastāvīgo monitoringa paziņojumu un izvēles baterijas brīdinājumus (uzlādes limits, zems līmenis, pārkaršana, auksta uzlāde, termālais *throttling*).
- **`RECEIVE_BOOT_COMPLETED`**: Atjauno periodisko datu tīrīšanu un monitoringa uzskaiti pēc ierīces pārstartēšanas.
- **`PACKAGE_USAGE_STATS` (pēc izvēles, pēc noklusējuma izslēgta)**: Tiek izmantota tikai tad, ja lietotājs pats Android sistēmas iestatījumos piešķir *Usage Access* piekļuvi. Dati tiek apstrādāti tikai pašā ierīcē, lai sasaistītu aktīvo lietotņu laiku ar VoltLog izmērīto strāvu (`mA`).
- **`BATTERY_STATS` (pēc izvēles, tikai caur ADB)**: Android nekad nepiešķir šo atļauju automātiski Google Play instalācijās. Tā deklarēta tikai tāpēc, lai pieredzējuši lietotāji ar `adb shell pm grant com.voltlog.battery android.permission.BATTERY_STATS` varētu apskatīt aparatūras HAL veselības, ražošanas un pirmās lietošanas datus sadaļā *Iestatījumi*.

### 4. Datu eksports un dzēšana
- **Eksports:** Jebkurā brīdī vari eksportēt datus CSV vai JSON formātā sadaļā *Iestatījumi → Datu eksports analīzei*. Faili tiek kopīgoti tikai uz paša izvēlēto mērķi.
- **Dzēšana:** Vecāki dati par izvēlēto glabāšanas periodu (`7`–`90` dienas) tiek dzēsti automātiski. Visu vēsturi vari neatgriezeniski dzēst sadaļā *Iestatījumi → Dzēst visus ierakstītos datus* vai atinstalējot aplikāciju.

### 5. Kontakti
Privātuma jautājumiem vai kļūdu ziņojumiem izmanto VoltLog GitHub repozitoriju:  
https://github.com/viktors1982/VoltLog/issues
