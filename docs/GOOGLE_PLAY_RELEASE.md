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

## 3. Optional `PACKAGE_USAGE_STATS` & `BATTERY_STATS` Declarations

- **`PACKAGE_USAGE_STATS`:** Used **strictly on-device** and **disabled by default**. Users must explicitly tap **Enable Usage Access** inside *Analytics → App Battery Usage* to open Android System Settings (`ACTION_USAGE_ACCESS_SETTINGS`).
- **`BATTERY_STATS`:** Protected development permission (`signature|privileged|development`); never automatically granted on Google Play installs. Declared only so power users can optionally unlock Android 14+ HAL manufacturing/first-usage dates via `adb shell pm grant com.voltlog.battery android.permission.BATTERY_STATS`.
- All core features (Live Telemetry, Alerts, Health & Wear, Charger Benchmark, Widgets, Tile, Overnight Scorecard, Export) work completely without either permission.

---

## 4. Google Play Data Safety Form Answers

- **Does your app collect or share any of the required user data types?** → **No**
- **Reason:** VoltLog declares no `INTERNET` permission, includes zero third-party analytics/ad SDKs, and stores all telemetry locally in SQLite/DataStore on the user's device.
- **Privacy Policy URL:** Point to `https://github.com/viktors1982/VoltLog/blob/main/PRIVACY.md` (or GitHub Pages mirror).

---

## 5. Play Store Listing Screenshots Checklist

Recommended 6–8 phone screenshots (1080×2400 / Pixel 10 Pro XL):
1. **Live Telemetry Dashboard** (charging with `+mA`, `+W`, Thermal `Nominal` pill, live waveform).
2. **Smart Alerts & Protection** (80% target limit, high temp, cold charging, thermal throttling).
3. **Battery Health & Wear** (multi-session measured mAh vs design mAh, confidence badge, 30d chemical wear cycles & trend chart).
4. **Charger & Cable Benchmark** (60-second USB-PD PPS vs Wireless Qi2 saved comparison).
5. **Overnight Standby Scorecard** (`A+` grade, Deep Sleep `%`, `%/h`, 0-WakeLock).
6. **App Battery Usage** (per-app measured `mA` / `mAh` breakdown).
7. **Home Screen Material You Glance Widgets (`2×1` + `4×2`) & Quick Settings Tile**.
8. **CSV / JSON Data Export & English/Latvian Language Switcher**.
