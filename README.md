# Local Extended build

This checkout builds **OBD Dash Extended** (`com.obddash.extended`, version 1.15-extended).
It can coexist with the original signed upstream app. It logs all detected standard
Mode 01 readings (decoded values plus raw payloads and sample ages) to the trip CSV,
and offers every decoded/detected raw field as an Android Auto tile. Original CSV
column positions remain compatible. See `../releases/2026-12-09-extended/README.txt`
for installation, sampling semantics, validation and limitations.

In **Profile → Android Auto connection**, **Suspend background OBD outside Android Auto**
defaults to on. On Android 12 or later, choose **Link car stereo**, select the
paired head unit that automatically connects to your phone, and approve the Android
prompt. Save your OBD adapter by connecting successfully once. Android then wakes
the process on stereo presence. OBD Dash waits for confirmed Android Auto projection
before contacting the adapter, including when projection was already active at wake.
Projection ending
finishes the current recording and stops Bluetooth retries. You can connect manually
while using the phone screen. Turn the setting off to keep recording phone-only
drives with the screen locked.

**Diag → Ranger fault reports** saves a dated text report on the first eligible
Ranger connection after updating, after three successful telemetry cycles.
Both module status lists are read first. Automatic scans run once per upgrade
to this version, even if the link drops. Tap **Scan PCM and TCM** to repeat. Open a
dated entry to read it offline or share the file. The scan requests stored,
pending, permanent and module-specific DTC records, UDS snapshots and supported
Mode 02 freeze-frame fields. Each report includes raw responses and distinguishes
unavailable data from an explicit empty list. Interrupted scans retain the
responses already written. Vehicle-specific snapshot fields may require later
decoding.

Under **Diag → Parked module scan**, enter a physical socket label and confirm
Park with the ignition on. The app queries PCM, TCM, ABS, 4WD, gateway and BCM
once on 11-bit 500 kbit/s CAN. It can use the saved adapter directly if that
socket does not answer standard emissions requests. Each module has an explicit
response-address filter. A dated report retains the request/reply addresses,
raw replies, DTCs and status bytes. The comparison shows the latest result for
each label, including negative replies, silence and unfinished rows. Tap an
older entry to inspect or share it offline.

**Trips → Upload trips and diagnostics to Nextcloud** includes finished CSVs,
saved fault and socket reports, and closed connection logs. Existing content is
checked by SHA-256. Connection logs are also available in Diag.

On the Ranger, one of the three background slots rotates through supported
exhaust temperature, DPF state and pressure requests. The other slots cover
the remaining sensors. Select DPF tiles under Profile. CSV dpf_regen values
are 0 off, 1 passive, 2 active, 3 running with type unknown. The mean interval
and distance are ECU figures. Missing or stale fields stay blank. The trigger
percentage is the normalized regeneration trigger, distinct from soot mass.

The original upstream documentation follows.

<p align="center">
  <img src="screenshots/banner.png" alt="OBD Dash: live engine data from any ELM327 adapter, on your phone and your car's screen. Shows the Android Auto dashboard, the phone dashboard, and a trip page with its route on a map and a driving score.">
</p>

# OBD Dash

An Android dashboard for Bluetooth ELM327 OBD-II adapters, built with Kotlin and Jetpack Compose.

<details>
<summary><b>Screenshots</b> (phone and Android Auto)</summary>

### Phone
<p>
  <img src="screenshots/mockups/phone_dashboard_demo.png" width="260" alt="Live dashboard with RPM and speed gauges and sensor tiles">
  <img src="screenshots/mockups/phone_home.png" width="260" alt="Start screen with connect card and paired adapters">
  <img src="screenshots/mockups/phone_profile_theme_setting.png" width="260" alt="Profile settings with units and Android Auto theme">
  <img src="screenshots/mockups/phone_profile_car_tiles.png" width="260" alt="Android Auto tiles picker with six numbered tiles, including trip fuel average">
</p>

### Trips
<p>
  <img src="screenshots/mockups/phone_trip_history.png" width="260" alt="Trips tab with monthly history: distance per day chart, totals for distance, fuel, cost, economy and average driving score">
  <img src="screenshots/mockups/phone_trip_map_score.png" width="260" alt="Trip page with the route on a dark map coloured by speed, and a driving score of 76 with hard braking and acceleration counts">
  <img src="screenshots/mockups/phone_trip_graphs.png" width="260" alt="Trip speed and RPM graphs with a marker at 10:47 and hard braking and acceleration events marked as dots">
</p>

### Light theme
Pick **Profile → App theme → Light** (or System to follow the phone).
<p>
  <img src="screenshots/mockups/phone_dashboard_demo_light.png" width="260" alt="Live dashboard in the light theme with RPM and speed gauges and sensor tiles">
  <img src="screenshots/mockups/phone_home_light.png" width="260" alt="Start screen in the light theme with connect card and paired adapters">
  <img src="screenshots/mockups/phone_profile_theme_setting_light.png" width="260" alt="Profile settings in the light theme with the App theme set to Light">
  <img src="screenshots/mockups/phone_profile_car_tiles_light.png" width="260" alt="Android Auto tiles picker in the light theme with six numbered tiles">
</p>
<p>
  <img src="screenshots/mockups/phone_trip_history_light.png" width="260" alt="Trips overview in the light theme for November 2026: distance per day chart and totals for fuel, cost, economy and average score">
  <img src="screenshots/mockups/phone_trip_map_score_light.png" width="260" alt="Trip page in the light theme with the route on a standard map coloured by speed, and a driving score of 76">
  <img src="screenshots/mockups/phone_trip_graphs_light.png" width="260" alt="Trip speed, RPM and throttle graphs in the light theme with a marker at 12:31">
</p>

### Android Auto
The tiles shown here were picked under **Profile → Android Auto tiles**, with the trip fuel average in place of intake air.

**Night**

![Android Auto dashboard, night theme](screenshots/mockups/android_auto_night.png)

**Day**

![Android Auto dashboard, day theme](screenshots/mockups/android_auto_day.png)

*Screenshots are from the emulator in Demo mode; the trip screenshots use sample trips. The Android Auto images show the dashboard drawn by the car renderer, without Android Auto's own frame and buttons.*

</details>

## Features
- Connects to **paired** Bluetooth Classic (SPP) ELM327 adapters, including cheap clones (it falls back to RFCOMM channel 1)
- Large animated arc gauges for **RPM** (red zone from 6500) and **Speed**
- Tiles for battery voltage, throttle, engine load, coolant, intake air, manifold pressure, MAF, timing advance and fuel level, each with a range bar and warning colours, plus **instant fuel economy** and a live **trip fuel average** (L/100 km or mpg, with L/h or gal/h at standstill for the instantaneous reading. The average appears after 0.5 km of paired speed and fuel readings)
- Asks the car which PIDs it supports and hides the tiles it doesn't support
- Switches between km/h and °C or mph and °F (the choice is saved)
- Reconnects automatically to the last adapter you used
- **Trouble codes** tab: shows whether the check-engine light is on, lists stored (mode 03) and pending (mode 07) codes with descriptions, and can clear codes (mode 04) after asking you to confirm
- **Emissions readiness** on the Trouble codes tab: shows which of the car's emissions self-tests (catalyst, evap, O2 sensors, EGR and so on, or the diesel set) have finished since codes were last cleared, so you can tell whether the car is ready for an inspection. Also shown on the car screen's Codes list
- **Trips** tab: a trip is recorded automatically each time you connect, with distance, duration, average and max speed, max RPM, and fuel used and economy from ECU fuel rate with a MAF fallback. Tap a trip for its detail page: extra stats (idle time, average RPM, max coolant, fuel level), a time-by-speed breakdown, and full-trip graphs of speed, RPM, throttle, load, fuel rate, temperatures, fuel level and battery that you can drag across to read every value at one moment. Each trip keeps a once-a-second CSV log (including GPS position) you can export through the share sheet. The current trip is saved every 30 s so a crash doesn't lose it
- **Trip map:** with location allowed, each trip's route is recorded from the phone's GPS and drawn on an OpenStreetMap map on the trip's page, coloured by speed, with the graph cursor shown on the map. Optional: without location access, trips record as before
- **Driving score:** each trip gets a 0–100 score. Hard braking and hard acceleration cost the most and are marked on the speed graph; time above 75% of the redline and idling beyond 20% of the trip cost a little. Trips recorded before this version are scored from their logs
- **Trip history:** totals for this week, month, year or all time (trips, distance, driving time, fuel, cost, economy, average score, longest trip), with a distance chart, and arrows to step back through earlier weeks, months and years. Demo trips aren't counted
- **Fuel cost:** set a fuel price (per litre or gallon) and currency under **Profile → Fuel price**, and each trip and the history show what the fuel cost. Each trip keeps the price set when it was recorded
- Demo mode with a simulated drive (plus sample trouble codes), so you can try it without a car
- Layouts for portrait and landscape, dark and light themes (or follow the phone's setting, under **Profile → App theme**), and the screen stays on while the app is open

## Install
Download `OBD-Dash.apk` from the [latest release](https://github.com/bilalhq/OBD-Dash/releases/latest) and install it with **[KingInstaller](https://github.com/fcaronte/KingInstaller)**. Android 8.0 or later.

> [!IMPORTANT]
> Install the APK with **KingInstaller**, not by opening it from your file manager or browser. Otherwise **Android Auto won't show OBD Dash** on the car screen. The phone app works either way.

## Build & run
1. Install **Android Studio** (any recent version).
2. Choose **File → Open** and select this folder. Let Gradle sync; it downloads Gradle 8.11.1, AGP 8.7.3 and the SDK 35 platform the first time.
3. Turn on USB debugging on your phone, plug it in and press **Run ▶**.
   Or use **Build → Build App Bundle(s)/APK(s) → Build APK(s)** to get an APK you can sideload.
   Installing from Android Studio is fine for the phone app, but for Android Auto install the built APK with **KingInstaller** (see [Install](#install)).

Minimum Android version: 8.0 (API 26).

## Using it
1. Plug the adapter into the car's OBD-II port and turn the ignition on.
2. Pair the adapter in Android **Settings → Bluetooth**. The PIN is usually `1234` or `0000`.
3. Open OBD Dash, allow the Nearby devices permission, and tap your adapter. Allowing location too (optional) records each trip's route for the trip map.

## Android Auto
The car screen shows the RPM and speed gauges plus six sensor tiles with running graphs. Its buttons are Codes (read-only), Connect, Demo, units and theme.

**Tiles:** under **Profile → Android Auto tiles** on the phone, choose up to six tiles (battery voltage, coolant, throttle, load, intake air, manifold pressure, MAF, timing advance, fuel level, instant fuel economy, trip fuel average) and their order. Tiles the car doesn't report are skipped. With fewer tiles, each one gets bigger, and with none the gauges fill the screen. **Reset** goes back to the default six.

**Day/night theme:** in **Auto** (the default), the car screen switches between light and dark colours when your headlights come on, following the car's own day/night signal. You can also force **Day** or **Night**, either with the theme button on the car screen or under **Profile → Android Auto theme** on the phone.

It's registered as a *navigation* app because that's the only kind of Android Auto app allowed to draw its own screen. Two consequences:
- Opening it on the car screen replaces Google Maps, since only one navigation app can be active at a time.
- It can't be published on the Play Store; it's for sideloading only.

To enable it:
1. Make sure OBD Dash was installed with **KingInstaller** (see [Install](#install)). If it wasn't, uninstall it and install the APK again with KingInstaller.
2. On the phone, open **Android Auto settings**, scroll down and tap **Version** 10 times to unlock developer settings.
3. Open the **⋮ menu → Developer settings** and turn on **Unknown sources**.
4. Connect to the car. OBD Dash appears in the app launcher.

Before the first drive, open the phone app once and connect to your adapter. After that, the car screen connects to it automatically.

The phone app and the car share a single connection (`ObdController`, owned by `ObdApp`).

## Project layout
```
app/src/main/java/com/obddash/
  MainActivity.kt        entry point (keeps the screen on)
  ObdApp.kt              Application; owns the shared ObdController
  ObdController.kt       connection lifecycle, polling loop, demo simulator, codes, trips
  car/                   Android Auto: service, gauge screen (Canvas renderer), codes list
  obd/Elm327.kt          Bluetooth socket and ELM327 command I/O, init sequence
  obd/ObdParser.kt       response parsing (PIDs, supported-PID bitmasks, ATRV)
  obd/Pid.kt             PID definitions and decoders (add new PIDs here)
  obd/Dtc.kt             trouble-code parsing (CAN and non-CAN) and descriptions
  trips/Trips.kt         Trip model, JSON store, recorder, CSV logger and log reader
  trips/DrivingScore.kt  driving score and hard braking / acceleration detection
  trips/LocationTracker.kt  GPS for trip routes
  ui/App.kt              permissions, navigation, top bar, connect screen
  ui/CodesScreen.kt      trouble codes tab
  ui/TripsScreen.kt      trip history tab
  ui/TripDetail.kt       trip detail page with stats, score and graphs
  ui/TripMap.kt          trip route on an OpenStreetMap map (osmdroid)
  ui/TripHistory.kt      weekly / monthly / yearly trip totals
  ui/Common.kt           shared cards and unit formatting
  ui/Dashboard.kt        dashboard layout and stat tiles
  ui/Gauge.kt            arc gauge drawn on a Canvas
```

To add a new reading, add an entry to `Pid` with its mode-01 code, range and decode formula. It appears as a tile automatically.

## Limitations
- Trips use fresh ECU fuel rate (Mode 01 PID 5E) first, including a reported zero. When needed, the app estimates fuel rate from fresh MAF using the trip’s fuel type. The fixed air–fuel ratio can overestimate diesel consumption. Economy uses litres and distance from intervals with both signals, including fuel burned at zero speed. Opening the updated app recalculates earlier summaries from their local CSVs when usable fuel data exists.
- If the Bluetooth connection drops in the middle of a drive, the trip is split into two.
- Code descriptions cover common generic codes. Manufacturer-specific codes only show their category.
- Adapters that only support BLE (some Vgate iCar Pro BLE or OBDLink CX models) need a separate BLE transport. Classic and "dual mode" adapters work.
- Polling speed depends on the adapter. Cheap clones manage about 5–10 readings per second, so RPM, speed and throttle are polled every cycle and the other readings take turns.
