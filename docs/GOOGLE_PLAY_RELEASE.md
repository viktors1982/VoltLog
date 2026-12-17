# VoltLog — Google Play Release & Compliance Guide

## 1. Release Signing Setup (`keystore.properties`)

Create a `keystore.properties` file in the project root (already ignored by `.gitignore`, **never commit**):

```properties
storeFile=voltlog-release.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=voltlog
keyPassword=YOUR_KEY_PASSWORD
```

Generate an upload keystore (once):
```bash
keytool -genkey -v -keystore voltlog-release.jks \
  -keyalg RSA -keysize 2048 -validity 10000 -alias voltlog
```

Build a signed Google Play App Bundle (`.aab`):
```bash
gradle bundleRelease
# Output: app/build/outputs/bundle/release/app-release.aab
```

> **In-app language switcher compliance:** `app/build.gradle.kts` disables Play App Bundle language splitting (`bundle { language { enableSplit = false } }`) so both English and Latvian resources are always bundled in every installed APK, guaranteeing instant in-app switching regardless of device system locale.

---

## 2. `FOREGROUND_SERVICE_SPECIAL_USE` Play Console Declaration

When Play Console asks for a justification for `FOREGROUND_SERVICE_SPECIAL_USE` (`BatteryMonitorService`):

- **Core functionality explanation:**
  > VoltLog is a real-time battery current (`mA`), power (`W`), charging speed, and screen-off idle drain telemetry monitor. When the user explicitly taps **Start** in the app (or toggles the Quick Settings tile), VoltLog runs a foreground service (`specialUse`) with an ongoing live telemetry notification so Android's `ACTION_BATTERY_CHANGED`, screen-on/off, and power-connection broadcasts are captured continuously to measure real charging/discharging sessions, smart temperature/charge-limit alerts, and zero-WakeLock overnight Deep Sleep efficiency. No standard FGS type covers continuous hardware battery telemetry.
- **Screen recording demo checklist (required by Google Play):**
  1. Launch VoltLog → show Live screen with monitoring stopped.
  2. Tap **Start** → grant notification permission → show persistent live telemetry notification in the status bar/shade (`mA`, `W`, `V`, `°C`) with a one-tap **Stop** action.
  3. Tap **Stop** (or notification Stop action) → show service and notification stop immediately.

---

## 3. Optional `PACKAGE_USAGE_STATS`, `SYSTEM_ALERT_WINDOW`, `POST_PROMOTED_NOTIFICATIONS` & `BATTERY_STATS` Declarations

- **`ACCESS_NETWORK_STATE`:** Normal permission; requires no runtime prompt or Play Console declaration. Used solely on-device with Android 12+ `TelephonyDisplayInfo` (without `READ_PHONE_STATE`) to aggregate Wi-Fi vs 5G vs 4G/LTE battery drain.
- **`POST_PROMOTED_NOTIFICATIONS`:** Android 16+ (API 36) Live Updates permission enabling the segmented `Notification.ProgressStyle` charging bar (`0–80%` fast charge / `80–100%` CC/CV taper) while charging. Users can enable/disable it in Settings or Android System Notification Promotion Settings.
- **`SYSTEM_ALERT_WINDOW` (Opt-in Floating Power & Temp HUD):** Strictly disabled by default. Only requested when the user explicitly toggles **Floating Power & Temp HUD** in *Settings → Status Bar & Surfaces*, opening Android's *Display over other apps* screen (`ACTION_MANAGE_OVERLAY_PERMISSION`). Displays a small translucent power & temperature pill (`W / °C`), supports click-through (`FLAG_NOT_TOUCHABLE`), hides automatically when the screen turns off, and provides a one-tap **Hide HUD** action in the ongoing notification.
  - **Screen recording demo checklist if requested by Play Console:**
    1. Open *Settings → Status Bar & Surfaces* → toggle **Floating Power & Temp HUD** → grant *Display over other apps*.
    2. Show compact translucent `W • °C` overlay updating over another app and optional click-through mode.
    3. Pull down the notification shade and tap **Hide HUD** to dismiss it immediately.
- **`PACKAGE_USAGE_STATS`:** Used **strictly on-device** and **disabled by default**. Users must explicitly tap **Enable Usage Access** inside *Analytics → App Battery Usage* to open Android System Settings (`ACTION_USAGE_ACCESS_SETTINGS`).
- **`BATTERY_STATS`:** Protected development permission (`signature|privileged|development`); never automatically granted on Google Play installs. Declared only so power users can optionally unlock Android 14+ HAL manufacturing/first-usage dates via `adb shell pm grant com.voltlog.battery android.permission.BATTERY_STATS`.
- All core features (Live Telemetry, SoT Since Last Charge, Wi-Fi vs 5G vs 4G Drain, Dual-Cell Mode, Alerts, Health & Wear, Charger Benchmark A vs B & CC/CV Curve, Shareable OLED Report Card, Widgets, Tile, Overnight Scorecard, Export) work completely without optional permissions.

---

## 4. Google Play Data Safety Form Answers

- **Does your app collect or share any of the required user data types?** → **No**
- **Reason:** VoltLog declares no `INTERNET` permission, includes zero third-party analytics/ad SDKs, and stores all telemetry locally in SQLite/DataStore on the user's device.
- **Privacy Policy URL:** Point to `https://github.com/viktors1982/VoltLog/blob/main/PRIVACY.md` (or GitHub Pages mirror). An offline copy is also accessible directly inside *Settings → About & Privacy → Privacy Policy*.

---

## 5. Store Listing Metadata & Graphics

- Ready-to-paste **English (`en-US`)** and **Latvian (`lv`)** titles, short/full descriptions, release notes, and Play Console settings: [`docs/PLAY_STORE_LISTING.md`](PLAY_STORE_LISTING.md)
- Hi-res Play Store Icon (`512×512` PNG): `docs/store-assets/play-icon-512.png`
- Play Store Feature Graphic (`1024×500` PNG): `docs/store-assets/feature-graphic-1024x500.png`

Recommended 6–8 phone screenshots (1080×2400 / Pixel 10 Pro XL):
1. **Live Telemetry Dashboard** (charging with `+mA`, `+W`, Thermal `Nominal` pill, live waveform).
2. **Smart Alerts & Protection** (80% target limit, high temp, cold charging, thermal throttling).
3. **Battery Health & Wear** (multi-session measured mAh vs design mAh, confidence badge, 30d chemical wear cycles & trend chart).
4. **Charger & Cable Benchmark** (60-second USB-PD PPS vs Wireless Qi2 saved comparison).
5. **Overnight Standby Scorecard** (`A+` grade, Deep Sleep `%`, `%/h`, 0-WakeLock).
6. **App Battery Usage** (per-app measured `mA` / `mAh` breakdown).
7. **Home Screen Material You Glance Widgets (`2×1` + `4×2`) & Quick Settings Tile**.
8. **CSV / JSON Data Export & English/Latvian Language Switcher**.
